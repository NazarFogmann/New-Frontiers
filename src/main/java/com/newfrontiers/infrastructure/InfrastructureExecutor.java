// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded, idempotent infrastructure block executor.
 *
 * <p>Reuses the Phase 4 {@link ConstructionWorld} boundary and material-store contract, but keeps
 * infrastructure projects in their own lifecycle. Every material-bearing placement has a persisted
 * pending-operation journal entry: material is extracted, the intent is saved, the block is placed,
 * and the progress/consumption is saved. Recovery never extracts the same item twice for a block
 * that already matches.</p>
 */
public final class InfrastructureExecutor {
    private static final System.Logger LOGGER = System.getLogger(InfrastructureExecutor.class.getName());

    public record StepResult(
            InfrastructureProject project,
            int placed,
            boolean readyForValidation,
            boolean blocked,
            boolean waitingForMaterials,
            boolean waitingForChunk,
            boolean failed,
            String message) {
    }

    public StepResult step(NewFrontiersWorldData data, ConstructionWorld world,
            InfrastructureRegistry registry, InfrastructureProject input, long tick, int maxBlocks)
            throws SettlementDataException {
        InfrastructureProject project = input;
        InfrastructureDefinition definition = registry == null ? null
                : registry.get(input.definitionId()).orElse(null);
        if (definition == null) {
            String message = "infrastructure definition unavailable: " + input.definitionId();
            project = input.withMessage(message, tick);
            data.updateInfrastructureProject(project);
            return blocked(project, true, false, false, message);
        }
        if (project.status().isTerminal()) {
            return new StepResult(project, 0, false, false, false, false, false,
                    "project is " + project.status());
        }
        if (project.status() == InfrastructureProjectStatus.PAUSED) {
            return new StepResult(project, 0, false, false, false, false, false, "project is paused");
        }
        SettlementRecord settlement = data.get(project.settlementId()).orElse(null);
        if (settlement == null) {
            String message = "settlement no longer exists";
            project = project.withMessage(message, tick);
            data.updateInfrastructureProject(project);
            return blocked(project, true, false, false, message);
        }
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (!definition.isCompatible(culture, bloc)
                || definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
            String message = "infrastructure is no longer compatible with the settlement identity or stage";
            project = project.withMessage(message, tick);
            data.updateInfrastructureProject(project);
            return blocked(project, true, false, false, message);
        }
        if (project.origin() == null) {
            return blocked(project, false, false, false, "no site has been selected");
        }
        if (!world.isChunkLoaded(project.dimension(), project.origin())
                || (project.storagePos() != null
                        && !world.isChunkLoaded(project.dimension(), project.storagePos()))) {
            project = transition(project, InfrastructureProjectStatus.WAITING_FOR_CHUNK, tick,
                    "required chunk is not loaded; infrastructure waits without force-loading");
            data.updateInfrastructureProject(project);
            return blocked(project, false, false, true, project.message());
        }
        if (project.status() == InfrastructureProjectStatus.WAITING_FOR_CHUNK) {
            project = transition(project, InfrastructureProjectStatus.READY, tick, "required chunk loaded");
        }
        if (project.status() == InfrastructureProjectStatus.READY) {
            project = transition(project, InfrastructureProjectStatus.IN_PROGRESS, tick,
                    "infrastructure construction started");
            data.updateInfrastructureProject(project);
        }
        if (project.status() != InfrastructureProjectStatus.IN_PROGRESS) {
            return blocked(project, false, false, false, "project is not ready for physical construction");
        }

        MaterialStore store = null;
        if (!definition.materials().isEmpty()) {
            if (project.storagePos() == null) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                        "no material container has been selected");
                data.updateInfrastructureProject(project);
                return blocked(project, false, true, false, project.message());
            }
            store = world.materialStore(project.dimension(), project.storagePos());
            if (store == null || !store.accessible()) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                        "material container is unavailable at " + project.storagePos().toShortString());
                data.updateInfrastructureProject(project);
                return blocked(project, false, true, false, project.message());
            }
        }

        List<StructureBlueprint.BlockPlacement> blocks = definition.structure().blocks();
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>(project.consumedMaterials());

        // Recover a crash between extraction/persistence and placement/progress persistence.
        if (project.pendingIndex() >= 0) {
            if (project.pendingIndex() >= blocks.size()) {
                project = project.withClearedPending(project.blockIndex(), project.placedBlocks(), consumed,
                        tick, "pending operation referred to a removed structure block; cleared");
                data.updateInfrastructureProject(project);
            } else {
                StructureBlueprint.BlockPlacement pending = blocks.get(project.pendingIndex());
                BlockPos position = project.origin().offset(pending.x(), pending.y(), pending.z());
                if (world.matchesState(project.dimension(), position, pending.blockState())) {
                    if (project.pendingResource() != null
                            && project.requiredMaterials().containsKey(project.pendingResource())) {
                        consumed.merge(project.pendingResource(), 1, Integer::sum);
                    }
                    project = project.withClearedPending(project.blockIndex() + 1,
                            project.placedBlocks() + 1, consumed, tick,
                            "recovered pending block placement without re-consuming material");
                } else {
                    project = project.withClearedPending(project.blockIndex(), project.placedBlocks(), consumed,
                            tick, "pending block placement did not complete; at most one item may have been lost");
                }
                data.updateInfrastructureProject(project);
            }
        }

        int index = project.blockIndex();
        int placed = 0;
        int budget = Math.max(1, maxBlocks);
        while (index < blocks.size() && placed < budget) {
            StructureBlueprint.BlockPlacement placement = blocks.get(index);
            BlockPos position = project.origin().offset(placement.x(), placement.y(), placement.z());
            if (!world.isChunkLoaded(project.dimension(), position)) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_CHUNK, tick,
                        "required chunk unloaded at " + position.toShortString() + "; waiting");
                data.updateInfrastructureProject(project);
                return blocked(project, false, false, true, project.message());
            }
            if (world.matchesState(project.dimension(), position, placement.blockState())) {
                index++;
                project = project.withProgress(index, project.placedBlocks(), consumed, tick,
                        "constructing " + index + "/" + blocks.size());
                data.updateInfrastructureProject(project);
                continue;
            }
            BlockKind kind = world.kindAt(project.dimension(), position);
            if (!definition.placementPolicy().allows(kind)) {
                project = transition(project, InfrastructureProjectStatus.PAUSED, tick,
                        "blocked by existing block " + kind + " at " + position.toShortString());
                data.updateInfrastructureProject(project);
                return blocked(project, false, false, false, project.message());
            }
            if (StructureBlueprint.isFluidState(placement.blockState())) {
                project = transition(project, InfrastructureProjectStatus.PAUSED, tick,
                        "fluid placement is not supported by staged infrastructure construction");
                data.updateInfrastructureProject(project);
                return blocked(project, false, false, false, project.message());
            }

            ItemResource resource = null;
            if (!StructureBlueprint.isAirState(placement.blockState())) {
                ResourceLocation itemId = ResourceLocation.tryParse(
                        StructureBlueprint.itemIdFor(placement.blockState()));
                if (itemId == null) {
                    project = transition(project, InfrastructureProjectStatus.PAUSED, tick,
                            "invalid block id " + placement.blockState());
                    data.updateInfrastructureProject(project);
                    return blocked(project, false, false, false, project.message());
                }
                resource = ItemResource.of(itemId);
                int taken = store == null ? 0 : store.extract(resource, 1);
                if (taken != 1) {
                    if (taken > 0 && store != null) {
                        store.insert(resource, taken);
                    }
                    project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                            "missing material " + resource);
                    data.updateInfrastructureProject(project);
                    return blocked(project, false, true, false, project.message());
                }
                project = project.withPending(index, resource, tick,
                        "placing " + placement.blockState() + " at " + position.toShortString());
                data.updateInfrastructureProject(project);
            }

            if (!world.place(project.dimension(), position, placement.blockState())) {
                if (resource != null && store != null) {
                    int refunded = store.insert(resource, 1);
                    if (refunded != 1) {
                        LOGGER.log(System.Logger.Level.ERROR,
                                "Infrastructure material refund failed for {0} at {1}", resource, position);
                    }
                }
                project = project.withClearedPending(project.blockIndex(), project.placedBlocks(), consumed,
                        tick, "block placement failed at " + position.toShortString());
                project = transition(project, InfrastructureProjectStatus.PAUSED, tick, project.message());
                data.updateInfrastructureProject(project);
                return blocked(project, false, false, false, project.message());
            }

            if (resource != null) {
                consumed.merge(resource, 1, Integer::sum);
            }
            index++;
            placed++;
            project = project.withClearedPending(index, project.placedBlocks() + 1, consumed, tick,
                    "constructing " + index + "/" + blocks.size());
            data.updateInfrastructureProject(project);
        }

        if (index >= blocks.size()) {
            project = transition(project, InfrastructureProjectStatus.VALIDATING_COMPLETION, tick,
                    "all blocks placed; awaiting full physical validation");
            data.updateInfrastructureProject(project);
            return new StepResult(project, placed, true, false, false, false, false, project.message());
        }

        project = project.withMessage("constructing " + index + "/" + blocks.size(), tick);
        data.updateInfrastructureProject(project);
        return new StepResult(project, placed, false, false, false, false, false, project.message());
    }

    private static StepResult blocked(InfrastructureProject project, boolean failed,
            boolean waitingForMaterials, boolean waitingForChunk, String message) {
        return new StepResult(project, 0, false, true, waitingForMaterials, waitingForChunk, failed, message);
    }

   private static InfrastructureProject transition(InfrastructureProject project,
            InfrastructureProjectStatus status, long tick, String message) {
        if (project.status() == status) {
            return project.withMessage(message, tick);
        }
        if (!project.status().canTransitionTo(status)) {
            return project.withMessage(message, tick);
        }
        return project.withStatus(status, tick, message);
    }
}
