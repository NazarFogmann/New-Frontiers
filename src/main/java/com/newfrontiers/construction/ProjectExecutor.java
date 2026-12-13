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
import net.minecraft.resources.ResourceLocation;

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
        BuildingDefinition definition = registry == null ? null : registry.get(input.buildingId()).orElse(null);
        if (definition == null) {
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
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (!definition.isCompatible(culture, bloc)
                || definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
            String message = "building is no longer compatible with the settlement identity or stage";
            project = project.withMessage(message, tick);
            data.updateProject(project);
            return new StepResult(project, 0, false, true, false, message);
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

        List<StructureBlueprint.BlockPlacement> blocks = definition.structure().blocks();
        int index = project.blockIndex();
        int placed = 0;
        int budget = Math.max(1, maxBlocks);
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>(project.consumedMaterials());
        String blockedMessage = null;

        while (index < blocks.size() && placed < budget) {
            StructureBlueprint.BlockPlacement placement = blocks.get(index);
            BlockPos position = project.origin().offset(placement.x(), placement.y(), placement.z());
            if (!world.isChunkLoaded(project.dimension(), position)) {
                blockedMessage = "required chunk unloaded at " + position.toShortString() + "; waiting";
                break;
            }
            if (world.matches(project.dimension(), position, placement.blockState())) {
                // Idempotent recovery: the block already exists, so it is progress, not a new
                // placement, and no material is consumed again.
                index++;
                project = project.withProgress(index, consumed, tick);
                data.updateProject(project);
                continue;
            }
            BlockKind kind = world.kindAt(project.dimension(), position);
            if (!definition.placementPolicy().allows(kind)) {
                blockedMessage = "blocked by existing block " + kind + " at " + position.toShortString();
                break;
            }
            if (StructureBlueprint.isFluidState(placement.blockState())) {
                blockedMessage = "fluid placement is not supported by staged construction";
                break;
            }

            ItemResource resource = null;
            if (!StructureBlueprint.isAirState(placement.blockState())) {
                ResourceLocation itemId = ResourceLocation.tryParse(
                        StructureBlueprint.itemIdFor(placement.blockState()));
                if (itemId == null) {
                    blockedMessage = "invalid block id " + placement.blockState();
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

            if (!world.place(project.dimension(), position, placement.blockState())) {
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

        if (index >= blocks.size()) {
            int mismatches = countMismatches(world, project, blocks);
            if (mismatches == 0) {
                placeWaterSource(world, project, definition);
                project = transition(project, ProjectStatus.COMPLETED, "all blocks validated", tick);
                data.updateProject(project);
                if (data.buildings().stream().noneMatch(building -> building.id().equals(input.id()))) {
                    data.addBuilding(new BuildingInstance(project.id(), project.settlementId(),
                            project.buildingId(), project.dimension(), project.origin(), tick));
                }
                if (definition.isFarm()
                        && data.farms().stream().noneMatch(farm -> farm.id().equals(input.id()))) {
                    BlockPos output = project.origin().offset(definition.farmSpec().outputOffset());
                    data.addFarm(new FarmRecord(project.id(), project.settlementId(), project.buildingId(),
                            project.dimension(), project.origin(), output, FarmRecord.FarmStatus.INCOMPLETE,
                            Map.of(), tick));
                }
                return new StepResult(project, placed, true, false, false, "completed");
            }
            String message = "final validation failed: " + mismatches + " block(s) do not match";
            project = transition(project, ProjectStatus.PAUSED, message, tick);
            data.updateProject(project);
            return new StepResult(project, placed, false, true, false, message);
        }

        project = project.withMessage("constructing " + index + "/" + blocks.size(), tick);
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
        BlockPos pos = project.origin().offset(definition.farmSpec().waterSourceOffset());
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

    private static int countMismatches(
            ConstructionWorld world, ConstructionProject project,
            List<StructureBlueprint.BlockPlacement> blocks) {        int mismatches = 0;
        for (StructureBlueprint.BlockPlacement placement : blocks) {
            BlockPos position = project.origin().offset(placement.x(), placement.y(), placement.z());
            if (!world.matches(project.dimension(), position, placement.blockState())) {
                mismatches++;
            }
        }
        return mismatches;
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
