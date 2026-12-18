// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.WarehouseReservations;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Read-only projection of authoritative physical warehouse inventory for a settlement.
 *
 * <p>The warehouse containers are the source of truth for physical goods. Abstract ledger stock is
 * never added to this projection; reserved quantities are reported separately and available is
 * physical minus reserved.</p>
 */
public final class SettlementInventoryService {
    private SettlementInventoryService() {
    }

    public record Projection(Map<ItemResource, Long> physical, Map<ItemResource, Long> reserved,
            Map<ItemResource, Long> available, int containersMeasured, int containersUnavailable) {
        public Projection {
            physical = Map.copyOf(physical);
            reserved = Map.copyOf(reserved);
            available = Map.copyOf(available);
        }

        public long physical(ItemResource resource) {
            return physical.getOrDefault(resource, 0L);
        }

        public long reserved(ItemResource resource) {
            return reserved.getOrDefault(resource, 0L);
        }

        public long available(ItemResource resource) {
            return available.getOrDefault(resource, 0L);
        }
    }

    public static Projection project(MinecraftServer server, NewFrontiersWorldData data, UUID settlementId) {
        Map<ItemResource, Long> physical = new LinkedHashMap<>();
        Map<ItemResource, Long> reserved = new LinkedHashMap<>();
        int measured = 0;
        int unavailable = 0;
        if (server == null || data == null || settlementId == null) {
            return new Projection(physical, reserved, physical, measured, unavailable);
        }
        CentralWarehouse warehouse = data.centralWarehouse(settlementId).orElse(null);
        if (warehouse == null) {
            return new Projection(physical, reserved, physical, measured, unavailable);
        }
        ServerLevel level = server.getLevel(warehouse.dimension());
        if (level == null) {
            return new Projection(physical, reserved, physical, measured, unavailable);
        }
        Map<WarehouseReservations.Key, Long> reservationSnapshot = WarehouseReservations.snapshot(data);
        String dimensionId = warehouse.dimension().location().toString();
        for (BlockPos pos : warehouse.containers()) {
            if (!level.isLoaded(pos)) {
                unavailable++;
                continue;
            }
            BlockEntity blockEntity = level.getBlockEntity(pos);
            if (!(blockEntity instanceof Container container)) {
                unavailable++;
                continue;
            }
            measured++;
            Map<ItemResource, Long> measuredStacks = measure(container);
            for (Map.Entry<ItemResource, Long> entry : measuredStacks.entrySet()) {
                physical.merge(entry.getKey(), entry.getValue(), Math::addExact);
                long reservedForResource = WarehouseReservations.reservedForItem(
                        reservationSnapshot, dimensionId, pos, entry.getKey().itemId());
                reserved.merge(entry.getKey(), reservedForResource, Math::addExact);
            }
        }
        Map<ItemResource, Long> available = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : physical.entrySet()) {
            long held = reserved.getOrDefault(entry.getKey(), 0L);
            available.put(entry.getKey(), Math.max(0L, entry.getValue() - held));
        }
        return new Projection(physical, reserved, available, measured, unavailable);
    }

    public static Map<ItemResource, Long> measure(Container container) {
        Map<ItemResource, Long> quantities = new LinkedHashMap<>();
        if (container == null) {
            return quantities;
        }
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            quantities.merge(ItemResource.fromStack(stack), (long) stack.getCount(), Math::addExact);
        }
        return quantities;
    }
}