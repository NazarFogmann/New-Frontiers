// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Lifecycle, physical-container resolution and invariant diagnostics for the one logical warehouse. */
public final class WarehouseSupport {
    private static final Logger LOGGER = LoggerFactory.getLogger(WarehouseSupport.class);

    private WarehouseSupport() {
    }

    public record Diagnostics(
            UUID settlementId,
            boolean present,
            int recordCount,
            boolean atMostOneRecord,
            String invariant,
            boolean invariantOk,
            String status,
            ResourceLocation buildingId,
            UUID buildingInstanceId,
            BlockPos origin,
            int containerCount,
            int loadedContainers,
            int accessibleContainers,
            int totalSlots,
            List<BlockPos> unavailableContainers,
            String message) {
        public Diagnostics {
            unavailableContainers = unavailableContainers == null ? List.of() : List.copyOf(unavailableContainers);
            message = message == null ? "" : message;
        }
    }

    public static List<BlockPos> resolveContainers(BuildingDefinition definition, BlockPos origin, int rotation) {
        if (definition == null || origin == null) {
            return List.of();
        }
        Vec3i size = definition.structure().size();
        List<BlockPos> result = new ArrayList<>();
        for (BlockPos local : definition.warehouseContainers()) {
            BlockPos rotated = BlueprintRotation.rotateOffset(local, size.getX(), size.getZ(), rotation);
            result.add(origin.offset(rotated));
        }
        return List.copyOf(result);
    }

    /**
     * Creates or refreshes the staged warehouse record for the first warehouse build. Staging
     * containers are real loaded physical containers; no virtual inventory is created.
     */
    public static CentralWarehouse ensureStaging(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            SettlementRecord settlement,
            BuildingDefinition definition,
            BlockPos targetOrigin,
            int rotation,
            BlockPos explicitStorage,
            long tick) throws SettlementDataException {
        if (definition == null || !definition.isCentralWarehouse() || world == null) {
            return data.centralWarehouse(settlement.id()).orElse(null);
        }
        CentralWarehouse existing = data.centralWarehouse(settlement.id()).orElse(null);
        if (existing != null && (existing.status() == CentralWarehouse.Status.ACTIVE
                || existing.status() == CentralWarehouse.Status.RELOCATED)) {
            throw new SettlementDataException("settlement already has a central warehouse at "
                    + existing.origin().toShortString() + " (" + existing.buildingId() + ")");
        }
        if (existing != null && existing.status() == CentralWarehouse.Status.STAGED) {
            if (!existing.containers().isEmpty()) {
                return existing;
            }
            List<BlockPos> refreshed = discoverStagingContainers(data, world, registry, settlement,
                    targetOrigin, definition.structure().size(), explicitStorage);
            if (!refreshed.isEmpty()) {
                CentralWarehouse updated = new CentralWarehouse(settlement.id(), definition.id(), null,
                        settlement.dimension(), targetOrigin, refreshed, CentralWarehouse.Status.STAGED,
                        "staged first warehouse build using " + refreshed.size() + " real staging container(s)",
                        tick);
                data.putCentralWarehouse(updated);
                return updated;
            }
            return existing;
        }
        List<BlockPos> staging = discoverStagingContainers(data, world, registry, settlement,
                targetOrigin, definition.structure().size(), explicitStorage);
        CentralWarehouse staged = new CentralWarehouse(settlement.id(), definition.id(), null,
                settlement.dimension(), targetOrigin, staging, CentralWarehouse.Status.STAGED,
                staging.isEmpty()
                        ? "staged warehouse has no loaded physical staging containers; waiting for materials"
                        : "staged first warehouse build using " + staging.size() + " real staging container(s)",
                tick);
        data.putCentralWarehouse(staged);
        return staged;
    }

    public static List<BlockPos> discoverStagingContainers(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            SettlementRecord settlement,
            BlockPos targetOrigin,
            Vec3i targetSize,
            BlockPos explicitStorage) {
        List<BlockPos> candidates = new ArrayList<>();
        if (explicitStorage != null && world.isChunkLoaded(settlement.dimension(), explicitStorage)) {
            candidates.add(explicitStorage);
        }
        for (BlockPos pos : world.supplyContainers(settlement.dimension(), settlement.center(),
                MaterialSupply.SUPPLY_RADIUS, MaterialSupply.MAX_CANDIDATE_CONTAINERS)) {
            if (!candidates.contains(pos)) {
                candidates.add(pos);
            }
        }
        List<BlockPos> eligible = new ArrayList<>();
        for (BlockPos pos : candidates) {
            if (pos == null || !world.isChunkLoaded(settlement.dimension(), pos)) {
                continue;
            }
            if (targetOrigin != null && targetSize != null && MaterialSupply.inside(targetOrigin, targetSize, pos)) {
                continue;
            }
            if (!MaterialSupply.ownedBySettlement(data, settlement.id(), settlement.dimension(), pos)) {
                continue;
            }
            if (MaterialSupply.insideKnownStructure(data, registry, settlement.dimension(), pos)) {
                continue;
            }
            MaterialStore store = world.materialStore(settlement.dimension(), pos);
            if (store == null || !store.accessible()
                    || store.slotCount() > MaterialSupply.MAX_SOURCE_SLOTS) {
                continue;
            }
            if (!eligible.contains(pos)) {
                eligible.add(pos);
            }
        }
        eligible.sort(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(settlement.center()))
                .thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        if (eligible.size() > CentralWarehouse.MAX_CONTAINERS) {
            return List.copyOf(eligible.subList(0, CentralWarehouse.MAX_CONTAINERS));
        }
        return List.copyOf(eligible);
    }

    /** Activates the warehouse record after the physical warehouse structure has been validated. */
    public static void activate(NewFrontiersWorldData data, ConstructionProject project,
            BuildingDefinition definition, ConstructionWorld world, long tick) {
        if (definition == null || !definition.isCentralWarehouse()) {
            return;
        }
        List<BlockPos> containers = resolveContainers(definition, project.origin(), project.rotation());
        int accessible = 0;
        for (BlockPos pos : containers) {
            if (world != null && world.isChunkLoaded(project.dimension(), pos)) {
                MaterialStore store = world.materialStore(project.dimension(), pos);
                if (store != null && store.accessible()) {
                    accessible++;
                }
            }
        }
        CentralWarehouse active = new CentralWarehouse(project.settlementId(), definition.id(), project.id(),
                project.dimension(), project.origin(), containers, CentralWarehouse.Status.ACTIVE,
                "warehouse active; physical containers=" + containers.size() + ", accessible=" + accessible,
                tick);
        try {
            data.putCentralWarehouse(active);
        } catch (SettlementDataException e) {
            LOGGER.error("Could not activate warehouse for settlement {}", project.settlementId(), e);
        }
    }

    public static Diagnostics diagnostics(NewFrontiersWorldData data, ConstructionWorld world,
            BuildingRegistry registry, UUID settlementId) {
        List<CentralWarehouse> matching = data.centralWarehouses().stream()
                .filter(w -> w.settlementId().equals(settlementId)).toList();
        CentralWarehouse warehouse = data.centralWarehouse(settlementId).orElse(null);
        int recordCount = matching.size();
        boolean atMostOne = recordCount <= 1;
        String invariant = recordCount == 1 ? "exactly_one_logical_warehouse"
                : recordCount == 0 ? "missing_logical_warehouse" : "duplicate_logical_warehouse";
        if (warehouse == null) {
            return new Diagnostics(settlementId, false, recordCount, atMostOne, invariant, false,
                    "MISSING", null, null, null, 0, 0, 0, 0, List.of(),
                    "no central warehouse record for settlement");
        }
        int loaded = 0;
        int accessible = 0;
        int slots = 0;
        List<BlockPos> unavailable = new ArrayList<>();
        for (BlockPos pos : warehouse.containers()) {
            if (world == null || !world.isChunkLoaded(warehouse.dimension(), pos)) {
                unavailable.add(pos);
                continue;
            }
            loaded++;
            MaterialStore store = world.materialStore(warehouse.dimension(), pos);
            if (store == null || !store.accessible()) {
                unavailable.add(pos);
                continue;
            }
            accessible++;
            slots += store.slotCount();
        }
        String state = warehouse.status().name();
        if (warehouse.status() == CentralWarehouse.Status.ACTIVE
                || warehouse.status() == CentralWarehouse.Status.RELOCATED) {
            if (warehouse.containers().isEmpty() || loaded == 0) {
                state = "UNLOADED";
            } else if (accessible == 0) {
                state = "DESTROYED";
            } else if (accessible < warehouse.containers().size()) {
                state = "PARTIAL";
            } else {
                state = "ACTIVE";
            }
        }
        String message = warehouse.message();
        if (state.equals("DESTROYED")) {
            message = "warehouse containers are missing or no longer physical inventories";
        } else if (state.equals("UNLOADED")) {
            message = "warehouse containers are in unloaded chunks; waiting without force-loading";
        }
        return new Diagnostics(settlementId, true, recordCount, atMostOne, invariant, recordCount == 1,
                state, warehouse.buildingId(), warehouse.buildingInstanceId(), warehouse.origin(),
                warehouse.containers().size(), loaded, accessible, slots, unavailable, message);
    }
}
