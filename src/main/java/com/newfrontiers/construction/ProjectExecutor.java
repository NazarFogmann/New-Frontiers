// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Executes a bounded number of construction operations for one project.
 *
 * <p>The executor is deterministic, server-thread only and idempotent. A block that already matches
 * the blueprint is treated as completed progress and does not consume material again. Materials are
 * extracted one block at a time from the project's real storage container; a failed placement is
 * compensated by re-inserting the same item. Progress is persisted after every successful
 * operation.</p>
 */
public final class ProjectExecutor {
    private static final System.Logger LOGGER = System.getLogger(ProjectExecutor.class.getName());

    public record StepResult(
            ConstructionProject project,
            int placed,
            boolean completed,
            boolean blocked,
            boolean waitingForMaterials,
            String message) {
    }

    public StepResult step(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            ConstructionProject input,
            long tick,
            int maxBlocks) throws SettlementDataException {
        ConstructionProject project = input;
        boolean railwayRepair = isRailwayRepairProject(data, input);
        BuildingDefinition definition = registry == null ? null : registry.get(input.buildingId()).orElse(null);
        if (definition == null && !railwayRepair) {
            String message = "building definition unavailable: " + input.buildingId();
            project = project.withMessage(message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, false, message);
        }
        if (project.status().isTerminal()) {
            return new StepResult(project, 0, project.status() == ProjectStatus.COMPLETED, false, false,
                    "project is " + project.status());
        }
        if (project.status() == ProjectStatus.PAUSED) {
            return new StepResult(project, 0, false, false, false, "project is paused");
        }

        SettlementRecord settlement = data.get(project.settlementId()).orElse(null);
        if (settlement == null) {
            String message = "settlement no longer exists";
            project = project.withMessage(message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, false, message);
        }
        if (definition != null) {
            ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
            ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
            if (!definition.isCompatible(culture, bloc)
                    || definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
                String message = "building is no longer compatible with the settlement identity or stage";
                project = project.withMessage(message, tick);
                data.updateProject(project);
                return new StepResult(project, 0, false, true, false, message);
            }
        }

        if (project.multiSourceSupply()) {
            return stepMultiSource(data, world, registry, definition, project, tick, maxBlocks);
        }

        if (!world.isChunkLoaded(project.dimension(), project.origin())
                || !world.isChunkLoaded(project.dimension(), project.storagePos())) {
            String message = "required chunk is not loaded; construction waits without force-loading";
            project = project.withMessage(message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, false, message);
        }

        MaterialStore store = world.materialStore(project.dimension(), project.storagePos());
        if (store == null || !store.accessible()) {
            String message = "material container is unavailable at " + project.storagePos().toShortString();
            project = transition(project, ProjectStatus.WAITING_FOR_MATERIALS, message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, true, message);
        }

        if (project.status() == ProjectStatus.PLANNED || project.status() == ProjectStatus.WAITING_FOR_SITE) {
            project = transition(project, ProjectStatus.READY, "definition and site available", tick);
        }
        if (project.status() == ProjectStatus.WAITING_FOR_MATERIALS) {
            project = transition(project, ProjectStatus.READY, "material source available", tick);
        }
        if (project.status() == ProjectStatus.READY) {
            project = transition(project, ProjectStatus.IN_PROGRESS, "construction started", tick);
        }

        List<StructureBlueprint.BlockPlacement> blocks = definition == null ? List.of() : definition.structure().blocks();
        int totalOperations = project.adaptationOperations().size() + blocks.size();
        int index = project.blockIndex();
        int placed = 0;
        int budget = Math.max(1, maxBlocks);
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>(project.consumedMaterials());
        String blockedMessage = null;

        while (index < totalOperations && placed < budget) {
            ResolvedOperation operation = resolveOperation(project, definition, blocks, index);
            BlockPos position = operation.position();
            if (!world.isChunkLoaded(project.dimension(), position)) {
                blockedMessage = "required chunk unloaded at " + position.toShortString() + "; waiting";
                break;
            }
            boolean repairProject = railwayRepair || isProductionRepairProject(data, project);
            if (matchesProjectState(world, project.dimension(), position, operation.targetState(), repairProject)
                    || (operation.adaptation() && operation.clear()
                            && world.kindAt(project.dimension(), position) == BlockKind.AIR)) {
                // Idempotent recovery: the block already exists, so it is progress, not a new
                // placement, and no material is consumed again.
                index++;
                project = project.withProgress(index, consumed, tick);
                data.updateProject(project);
                continue;
            }
            BlockKind kind = world.kindAt(project.dimension(), position);
            if (operation.adaptation()) {
                String adaptationProblem = railwayRepair
                        ? railwayRepairProblem(world, project, operation, kind, position)
                        : repairProject ? (kind == BlockKind.UNLOADED
                                ? "required chunk unloaded at " + position.toShortString() + "; waiting" : null)
                                : adaptationProblem(world, project, operation, kind, position);
                if (adaptationProblem != null) {
                    blockedMessage = adaptationProblem;
                    break;
                }
            } else if (definition == null || !definition.placementPolicy().allows(kind)) {
                blockedMessage = "blocked by existing block " + kind + " at " + position.toShortString();
                break;
            }
            if (StructureBlueprint.isFluidState(operation.targetState())) {
                blockedMessage = "fluid placement is not supported by staged construction";
                break;
            }

            ItemResource resource = null;
            if (!StructureBlueprint.isAirState(operation.targetState())) {
                ResourceLocation itemId = ResourceLocation.tryParse(
                        StructureBlueprint.itemIdFor(operation.targetState()));
                if (itemId == null) {
                    blockedMessage = "invalid block id " + operation.targetState();
                    break;
                }
                resource = ItemResource.of(itemId);
                int taken = store.extract(resource, 1);
                if (taken != 1) {
                    if (taken > 0) {
                        store.insert(resource, taken);
                    }
                    blockedMessage = "missing material " + resource + " (have " + store.count(resource) + ")";
                    break;
                }
            }

            if (!world.place(project.dimension(), position, operation.targetState())) {
                if (resource != null) {
                    int refunded = store.insert(resource, 1);
                    if (refunded != 1) {
                        LOGGER.log(System.Logger.Level.ERROR,
                                "Material refund failed for {0} at {1}", resource, position);
                    }
                }
                blockedMessage = "block placement failed at " + position.toShortString();
                break;
            }

            if (resource != null) {
                consumed.merge(resource, 1, Integer::sum);
            }
            index++;
            placed++;
            project = project.withProgress(index, consumed, tick);
            data.updateProject(project);
        }

        if (blockedMessage != null) {
            ProjectStatus next = blockedMessage.contains("missing material")
                    ? ProjectStatus.WAITING_FOR_MATERIALS : ProjectStatus.PAUSED;
            project = transition(project, next, blockedMessage, tick);
            data.updateProject(project);
            boolean waiting = next == ProjectStatus.WAITING_FOR_MATERIALS;
            return new StepResult(project, placed, false, true, waiting, blockedMessage);
        }

        if (index >= totalOperations) {
            boolean repairProject = isRailwayRepairProject(data, project)
                    || isProductionRepairProject(data, project);
            int mismatches = countMismatches(world, project, blocks, definition, repairProject);
            if (mismatches == 0) {
                if (!repairProject && definition != null && definition.countsTowardSettlementBuildingCap()
                        && SettlementBuildingCap.usage(data, registry, project.settlementId()).used()
                                > SettlementBuildingCap.limitFor(data, project.settlementId())) {
                    String message = "settlement building cap exceeded at completion; project paused";
                    project = transition(project, ProjectStatus.PAUSED, message, tick);
                    data.updateProject(project);
                    return new StepResult(project, placed, false, true, false, message);
                }
                if (!repairProject && definition != null) placeWaterSource(world, project, definition);
                project = transition(project, ProjectStatus.COMPLETED,
                        repairProject ? "repair validated" : "all blocks validated", tick);
                data.updateProject(project);
                if (!repairProject && definition != null) recordCompletion(data, world, project, definition, input.id(), tick);
                if (!repairProject && definition != null && definition.isFarm()
                        && data.farms().stream().noneMatch(farm -> farm.id().equals(input.id()))) {
                    BlockPos output = project.origin().offset(rotatedOffset(definition,
                            definition.farmSpec().outputOffset(), project.rotation()));
                    data.addFarm(new FarmRecord(project.id(), project.settlementId(), project.buildingId(),
                            project.dimension(), project.origin(), output, FarmRecord.FarmStatus.INCOMPLETE,
                            Map.of(), tick, project.rotation()));
                }
                return new StepResult(project, placed, true, false, false, "completed");
            }
            String message = "final validation failed: " + mismatches + " block(s) do not match" + firstMismatchDetail(world, project, blocks, definition, repairProject);
            project = transition(project, ProjectStatus.PAUSED, message, tick);
            data.updateProject(project);
            return new StepResult(project, placed, false, true, false, message);
        }

        project = project.withMessage("constructing " + index + "/" + totalOperations, tick);
        data.updateProject(project);
        return new StepResult(project, placed, false, false, false, "progress");
    }

    /**
     * Multi-container reservation path. Reservations cover the remaining required items; each
     * successful block placement extracts from a reserved real container and atomically persists
     * progress plus the decremented reservation. Failures release claims rather than fabricating
     * items or consuming twice.
     */
    private StepResult stepMultiSource(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            BuildingDefinition definition,
            ConstructionProject input,
            long tick,
            int maxBlocks) throws SettlementDataException {
        ConstructionProject project = input;
        if (!world.isChunkLoaded(project.dimension(), project.origin())) {
            String message = "required chunk is not loaded; construction waits without force-loading";
            project = project.withMessage(message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, true, message);
        }

        Map<ItemResource, Integer> deficits = MaterialSupply.reservationDeficits(project);
        if (!deficits.isEmpty()) {
            boolean unreservedWaiting = project.reservations().isEmpty()
                    && project.status() == ProjectStatus.WAITING_FOR_MATERIALS;
            if (unreservedWaiting && tick >= project.updatedTick()
                    && tick - project.updatedTick() < MaterialSupply.RETRY_INTERVAL_TICKS) {
                return new StepResult(project, 0, false, true, true, project.message());
            }
            MaterialSupply.Attempt attempt = MaterialSupply.reserveMissing(data, world, registry, project, deficits);
            if (attempt.success()) {
                String message = MaterialSupply.bound("materials reserved from "
                        + MaterialSupply.sourceCount(attempt.reservations()) + " container(s); "
                        + MaterialSupply.summarize(attempt.reservations()));
                project = project.withReservations(attempt.reservations(), message, tick);
                data.updateProject(project);
            } else {
                String message = MaterialSupply.bound("waiting for materials: missing "
                        + MaterialSupply.missingSummary(attempt.missing())
                        + " (bounded sources considered=" + attempt.sourcesConsidered().size() + ")");
                project = project.withStatusAndReservations(ProjectStatus.WAITING_FOR_MATERIALS,
                        List.of(), message, tick);
                data.updateProject(project);
                return new StepResult(project, 0, false, true, true, message);
            }
        }

        if (project.status() == ProjectStatus.PLANNED || project.status() == ProjectStatus.WAITING_FOR_SITE) {
            project = transition(project, ProjectStatus.READY, "definition and site available", tick);
        }
        if (project.status() == ProjectStatus.WAITING_FOR_MATERIALS) {
            project = transition(project, ProjectStatus.READY, "materials reserved", tick);
        }
        if (project.status() == ProjectStatus.READY) {
            project = transition(project, ProjectStatus.IN_PROGRESS, "construction started", tick);
        }
        data.updateProject(project);

        List<StructureBlueprint.BlockPlacement> blocks = definition == null ? List.of() : definition.structure().blocks();
        int totalOperations = project.adaptationOperations().size() + blocks.size();
        int index = project.blockIndex();
        int placed = 0;
        int budget = Math.max(1, maxBlocks);
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>(project.consumedMaterials());
        String blockedMessage = null;
        boolean waitingForMaterials = false;

        while (index < totalOperations && placed < budget) {
            ResolvedOperation operation = resolveOperation(project, definition, blocks, index);
            BlockPos position = operation.position();
            if (!world.isChunkLoaded(project.dimension(), position)) {
                blockedMessage = "required chunk unloaded at " + position.toShortString() + "; waiting";
                break;
            }
            boolean railwayRepair = isRailwayRepairProject(data, project);
            boolean repairProject = railwayRepair || isProductionRepairProject(data, project);
            if (matchesProjectState(world, project.dimension(), position, operation.targetState(), repairProject)
                    || (operation.adaptation() && operation.clear()
                            && world.kindAt(project.dimension(), position) == BlockKind.AIR)) {
                index++;
                project = project.withProgress(index, consumed, tick);
                data.updateProject(project);
                continue;
            }
            BlockKind kind = world.kindAt(project.dimension(), position);
            if (operation.adaptation()) {
                String adaptationProblem = railwayRepair
                        ? railwayRepairProblem(world, project, operation, kind, position)
                        : repairProject ? (kind == BlockKind.UNLOADED
                                ? "required chunk unloaded at " + position.toShortString() + "; waiting" : null)
                                : adaptationProblem(world, project, operation, kind, position);
                if (adaptationProblem != null) {
                    blockedMessage = adaptationProblem;
                    break;
                }
            } else if (definition == null || !definition.placementPolicy().allows(kind)) {
                blockedMessage = "blocked by existing block " + kind + " at " + position.toShortString();
                break;
            }
            if (StructureBlueprint.isFluidState(operation.targetState())) {
                blockedMessage = "fluid placement is not supported by staged construction";
                break;
            }

            List<MaterialReservation> reservations = project.reservations();
            ItemResource resource = null;
            BlockPos chosenSource = null;
            MaterialStore chosenStore = null;
            boolean materialFreeSitework = project.buildingId().getPath().equals("terrain_works")
                    && project.requiredMaterials().isEmpty();
            if (!materialFreeSitework && !StructureBlueprint.isAirState(operation.targetState())) {
                ResourceLocation itemId = ResourceLocation.tryParse(
                        StructureBlueprint.itemIdFor(operation.targetState()));
                if (itemId == null) {
                    blockedMessage = "invalid block id " + operation.targetState();
                    break;
                }
                resource = ItemResource.of(itemId);
                boolean sourceUnavailable = false;
                boolean sourceAccessibleButEmpty = false;
                for (MaterialReservation reservation : reservations) {
                    if (!reservation.resource().equals(resource) || reservation.amount() <= 0) {
                        continue;
                    }
                    if (!world.isChunkLoaded(project.dimension(), reservation.source())) {
                        sourceUnavailable = true;
                        continue;
                    }
                    MaterialStore candidate = world.materialStore(project.dimension(), reservation.source());
                    if (candidate == null || !candidate.accessible()) {
                        sourceUnavailable = true;
                        continue;
                    }
                    if (candidate.count(resource) <= 0) {
                        sourceAccessibleButEmpty = true;
                        continue;
                    }
                    if (candidate.extract(resource, 1) == 1) {
                        chosenSource = reservation.source();
                        chosenStore = candidate;
                        break;
                    }
                    sourceAccessibleButEmpty = true;
                }
                if (chosenStore == null) {
                    if (sourceUnavailable && !sourceAccessibleButEmpty) {
                        blockedMessage = "reserved material source unavailable or unloaded for " + resource.itemId();
                        waitingForMaterials = true;
                        break;
                    }
                    String message = MaterialSupply.bound("missing material " + resource.itemId()
                            + " (reserved=" + project.totalReserved(resource)
                            + "); released reservations to retry bounded supply");
                    project = project.withStatusAndReservations(ProjectStatus.WAITING_FOR_MATERIALS,
                            List.of(), message, tick);
                    data.updateProject(project);
                    return new StepResult(project, placed, false, true, true, message);
                }
            }

            if (!world.place(project.dimension(), position, operation.targetState())) {
                if (resource != null && chosenStore != null) {
                    int refunded = chosenStore.insert(resource, 1);
                    if (refunded != 1) {
                        LOGGER.log(System.Logger.Level.ERROR,
                                "Material refund failed for {0} at {1}", resource, position);
                    }
                }
                blockedMessage = "block placement failed at " + position.toShortString();
                break;
            }

            if (resource != null) {
                consumed.merge(resource, 1, Integer::sum);
                reservations = MaterialSupply.decrement(reservations, chosenSource, resource);
            }
            index++;
            placed++;
            project = project.withProgressAndReservations(index, consumed, reservations, tick);
            data.updateProject(project);
        }

        if (blockedMessage != null) {
            ProjectStatus next = waitingForMaterials ? ProjectStatus.WAITING_FOR_MATERIALS : ProjectStatus.PAUSED;
            project = transition(project, next, blockedMessage, tick);
            data.updateProject(project);
            return new StepResult(project, placed, false, true, next == ProjectStatus.WAITING_FOR_MATERIALS,
                    blockedMessage);
        }

        if (index >= totalOperations) {
            boolean repairProject = isRailwayRepairProject(data, project)
                    || isProductionRepairProject(data, project);
            int mismatches = countMismatches(world, project, blocks, definition, repairProject);
            if (mismatches == 0) {
                if (!repairProject && definition != null && definition.countsTowardSettlementBuildingCap()
                        && SettlementBuildingCap.usage(data, registry, project.settlementId()).used()
                                > SettlementBuildingCap.limitFor(data, project.settlementId())) {
                    String message = "settlement building cap exceeded at completion; project paused";
                    project = project.withStatusAndReservations(ProjectStatus.PAUSED, List.of(), message, tick);
                    data.updateProject(project);
                    return new StepResult(project, placed, false, true, false, message);
                }
                if (!repairProject && definition != null) placeWaterSource(world, project, definition);
                project = project.withStatusAndReservations(ProjectStatus.COMPLETED, List.of(),
                        repairProject ? "repair validated" : "all blocks validated", tick);
                data.updateProject(project);
                if (!repairProject && definition != null) recordCompletion(data, world, project, definition, input.id(), tick);
                if (!repairProject && definition != null && definition.isFarm()
                        && data.farms().stream().noneMatch(farm -> farm.id().equals(input.id()))) {
                    BlockPos output = project.origin().offset(rotatedOffset(definition,
                            definition.farmSpec().outputOffset(), project.rotation()));
                    data.addFarm(new FarmRecord(project.id(), project.settlementId(), project.buildingId(),
                            project.dimension(), project.origin(), output, FarmRecord.FarmStatus.INCOMPLETE,
                            Map.of(), tick, project.rotation()));
                }
                return new StepResult(project, placed, true, false, false, "completed");
            }
            String message = "final validation failed: " + mismatches + " block(s) do not match" + firstMismatchDetail(world, project, blocks, definition, repairProject);
            project = project.withStatusAndReservations(ProjectStatus.PAUSED, List.of(), message, tick);
            data.updateProject(project);
            return new StepResult(project, placed, false, true, false, message);
        }

        project = project.withMessage("constructing " + index + "/" + totalOperations, tick);
        data.updateProject(project);
        return new StepResult(project, placed, false, false, false, "progress");
    }

    /**
     * Places the narrow, farm-specific water source after the structure is complete. Water is a
     * fluid, not an item, and is intentionally not part of material accounting. It is only placed
     * into air/replaceable space and never overwrites existing blocks.
     */
    private static void placeWaterSource(
            ConstructionWorld world, ConstructionProject project, BuildingDefinition definition) {
        if (!definition.isFarm() || !definition.farmSpec().hasWaterSource()) {
            return;
        }
        BlockPos pos = project.origin().offset(rotatedOffset(definition,
                definition.farmSpec().waterSourceOffset(), project.rotation()));
        if (!world.isChunkLoaded(project.dimension(), pos)) {
            return;
        }
        BlockKind kind = world.kindAt(project.dimension(), pos);
        if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
            return;
        }
        if (!world.place(project.dimension(), pos, "minecraft:water")) {
            LOGGER.log(System.Logger.Level.WARNING,
                    "Could not place farm water source at {0}", pos);
        }
    }

    private static String firstMismatchDetail(
            ConstructionWorld world, ConstructionProject project, List<StructureBlueprint.BlockPlacement> blocks,
            BuildingDefinition definition, boolean repairProject) {
        for (AdaptationOperation operation : project.adaptationOperations()) {
            BlockPos position = operation.offset(project.origin());
            if (operation.isClear() && world.kindAt(project.dimension(), position) == BlockKind.AIR) continue;
            if (!matchesProjectState(world, project.dimension(), position, operation.blockState(), repairProject)) {
                return " (first at " + position.toShortString() + " expected=" + operation.blockState()
                        + " actual=" + world.blockIdAt(project.dimension(), position) + ")";
            }
        }
        for (StructureBlueprint.BlockPlacement raw : blocks) {
            StructureBlueprint.BlockPlacement placement = rotatedPlacement(raw, definition, project.rotation());
            BlockPos position = project.origin().offset(placement.x(), placement.y(), placement.z());
            if (!matchesProjectState(world, project.dimension(), position, placement.blockState(), repairProject)) {
                return " (first at " + position.toShortString() + " expected=" + placement.blockState()
                        + " actual=" + world.blockIdAt(project.dimension(), position) + ")";
            }
        }
        return "";
    }
    private static int countMismatches(
            ConstructionWorld world, ConstructionProject project,
            List<StructureBlueprint.BlockPlacement> blocks, BuildingDefinition definition,
            boolean repairProject) {
        int mismatches = 0;
        java.util.Set<Long> blueprintPositions = new java.util.HashSet<>();
        for (StructureBlueprint.BlockPlacement raw : blocks) {
            StructureBlueprint.BlockPlacement placement = rotatedPlacement(
                    raw, definition, project.rotation());
            blueprintPositions.add(BlockPos.asLong(placement.x(), placement.y(), placement.z()));
        }
        for (AdaptationOperation operation : project.adaptationOperations()) {
            if (operation.isClear()
                    && blueprintPositions.contains(BlockPos.asLong(operation.x(), operation.y(), operation.z()))) {
                continue; // the later blueprint placement legitimately occupies this cleared cell
            }
            BlockPos position = operation.offset(project.origin());
            if (!matchesProjectState(world, project.dimension(), position, operation.blockState(), repairProject)
                    && !(operation.isClear()
                            && world.kindAt(project.dimension(), position) == BlockKind.AIR)) {
                mismatches++;
            }
        }
        for (StructureBlueprint.BlockPlacement raw : blocks) {
            StructureBlueprint.BlockPlacement placement = rotatedPlacement(
                    raw, definition, project.rotation());
            BlockPos position = project.origin().offset(placement.x(), placement.y(), placement.z());
            if (!matchesProjectState(world, project.dimension(), position, placement.blockState(), repairProject)) {
                mismatches++;
            }
        }
        return mismatches;
    }

    private static StructureBlueprint.BlockPlacement rotatedPlacement(
            StructureBlueprint.BlockPlacement placement, BuildingDefinition definition, int rotation) {
        int steps = BlueprintRotation.normalize(rotation);
        if (steps == 0) {
            return placement;
        }
        var size = definition.structure().size();
        int[] rotated = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(),
                size.getX(), size.getZ(), steps);
        return new StructureBlueprint.BlockPlacement(rotated[0], rotated[1], rotated[2],
                BlueprintRotation.rotateState(placement.blockState(), steps));
    }

    private static BlockPos rotatedOffset(BuildingDefinition definition, BlockPos localOffset, int rotation) {
        return BlueprintRotation.rotateOffset(localOffset, definition.structure().size().getX(),
                definition.structure().size().getZ(), rotation);
    }

    private static void recordCompletion(NewFrontiersWorldData data, ConstructionWorld world, ConstructionProject project,
            BuildingDefinition definition, UUID projectId, long tick) {
        if (definition.isPerimeter()) {
            PerimeterSegment.Status status = PerimeterSegment.Status.COMPLETED;
            PerimeterSegment segment = data.perimeterSegment(project.id())
                    .map(existing -> new PerimeterSegment(existing.id(), existing.settlementId(),
                            existing.definitionId(), existing.dimension(), existing.origin(), existing.rotation(),
                            existing.family(), existing.layout(), status, "all perimeter blocks validated", tick))
                    .orElseGet(() -> new PerimeterSegment(project.id(), project.settlementId(),
                            definition.id(), project.dimension(), project.origin(), project.rotation(),
                            definition.role().contains("stone") ? "stone_wall" : "earthwork_rampart",
                            definition.perimeterLayout(), status, "all perimeter blocks validated", tick));
            try {
                data.putPerimeterSegment(segment);
            } catch (SettlementDataException e) {
                LOGGER.log(System.Logger.Level.ERROR, "Could not record perimeter completion", e);
            }
            return;
        }
        if (data.buildings().stream().noneMatch(building -> building.id().equals(projectId))) {
            try {
                data.addBuilding(new BuildingInstance(project.id(), project.settlementId(),
                        project.buildingId(), project.dimension(), project.origin(), tick, project.rotation()));
            } catch (SettlementDataException e) {
                LOGGER.log(System.Logger.Level.ERROR, "Could not record building completion", e);
            }
        }
        if (definition.isCentralWarehouse()) {
            WarehouseSupport.activate(data, project, definition, world, tick);
        }
    }


    private record ResolvedOperation(
            int structureIndex,
            BlockPos position,
            String targetState,
            boolean adaptation,
            boolean clear) {
    }

    private static ResolvedOperation resolveOperation(
            ConstructionProject project, BuildingDefinition definition,
            List<StructureBlueprint.BlockPlacement> blocks, int index) {
        int adaptationSize = project.adaptationOperations().size();
        if (index < adaptationSize) {
            AdaptationOperation adaptation = project.adaptationOperations().get(index);
            return new ResolvedOperation(-1, adaptation.offset(project.origin()), adaptation.blockState(),
                    true, adaptation.isClear());
        }
        int structureIndex = index - adaptationSize;
        StructureBlueprint.BlockPlacement placement = rotatedPlacement(
                blocks.get(structureIndex), definition, project.rotation());
        return new ResolvedOperation(structureIndex,
                project.origin().offset(placement.x(), placement.y(), placement.z()),
                placement.blockState(), false, false);
    }

    private static boolean matchesProjectState(ConstructionWorld world, ResourceKey<Level> dimension,
            BlockPos pos, String expectedState, boolean repairProject) {
        return repairProject
                ? world.matchesAuthoredState(dimension, pos, expectedState)
                : world.matches(dimension, pos, expectedState);
    }

    /** Railway maintenance repair projects are linked from the persisted maintenance store. */
    private static boolean isRailwayRepairProject(NewFrontiersWorldData data, ConstructionProject project) {
        if (data == null || project == null) return false;
        try {
            return data.railwayMaintenanceByProject(project.id()).isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Railway repair may replace only air/replaceable cells or the same expected block in a wrong
     * state; foreign constructions are never overwritten.
     */
    private static String railwayRepairProblem(ConstructionWorld world, ConstructionProject project,
            ResolvedOperation operation, BlockKind kind, BlockPos position) {
        if (kind == BlockKind.UNLOADED) {
            return "required chunk unloaded at " + position.toShortString() + "; waiting";
        }
        if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE || kind == BlockKind.FLUID) {
            return null;
        }
        if (world.matches(project.dimension(), position, operation.targetState())) {
            return null;
        }
        return "railway repair obstruction at " + position.toShortString() + ": existing " + kind
                + "; refusing to overwrite unrelated block";
    }

    /** A project targeting an already-completed production building repairs only required offsets. */
    private static boolean isProductionRepairProject(NewFrontiersWorldData data, ConstructionProject project) {
        if (data == null || project == null) return false;
        String projectDimension = project.dimension().location().toString();
        boolean completedProductionBuilding = data.productionSites().stream().anyMatch(site ->
                site.position().equals(project.origin()) && site.buildingId().equals(project.buildingId())
                        && site.dimension().equals(projectDimension))
                && data.buildings().stream().anyMatch(building ->
                building.origin().equals(project.origin()) && building.buildingId().equals(project.buildingId())
                        && building.settlementId().equals(project.settlementId())
                        && building.dimension().location().toString().equals(projectDimension));
        return completedProductionBuilding && !project.adaptationOperations().isEmpty()
                && project.adaptationOperations().size() <= 4096;
    }

    private static String adaptationProblem(
            ConstructionWorld world, ConstructionProject project, ResolvedOperation operation,
            BlockKind kind, BlockPos position) {
        if (kind == BlockKind.UNLOADED) {
            return "required chunk unloaded at " + position.toShortString() + "; waiting";
        }
        if (kind == BlockKind.BLOCK_ENTITY) {
            return "terrain adaptation blocked by " + kind + " at " + position.toShortString();
        }
        if (operation.clear()) {
            if (kind == BlockKind.FLUID) {
                return "terrain adaptation clear blocked by FLUID at " + position.toShortString();
            }
            if (kind == BlockKind.AIR || world.isNaturalClearable(project.dimension(), position)
                    || world.isExcavatableNatural(project.dimension(), position)) {
                return null;
            }
            return "terrain adaptation clear blocked by " + kind + " at " + position.toShortString();
        }
        if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE || kind == BlockKind.FLUID
                || kind == BlockKind.SOFT_NATURAL
                || world.isNaturalClearable(project.dimension(), position)
                || (project.buildingId().getPath().equals("terrain_works")
                        && world.isExcavatableNatural(project.dimension(), position))) {
            return null;
        }
        return "terrain adaptation fill blocked by " + kind + " at " + position.toShortString();
    }

    private static ConstructionProject transition(
            ConstructionProject project, ProjectStatus status, String message, long tick) {
        if (project.status() == status) {
            return project.withMessage(message, tick);
        }
        if (!project.status().canTransitionTo(status)) {
            return project.withMessage(message, tick);
        }
        return project.withStatus(status, message, tick);
    }
}
