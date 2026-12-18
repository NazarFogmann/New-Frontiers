// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Materializes a destroyed settlement's remaining StockLedger resources into real Minecraft chests.
 *
 * <p>The ledger remains authoritative until a durable liquidation receipt is recorded. This first
 * implementation is best-effort and documents its crash-recovery limitations; it is not claimed to
 * provide cross-store atomicity.</p>
 */
public final class SettlementLiquidationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettlementLiquidationService.class);
    private static SettlementLiquidationService current;

    private final SettlementService settlements;
    private final MinecraftServer server;

    public SettlementLiquidationService(SettlementService settlements, MinecraftServer server) {
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.server = server;
    }

    public static SettlementLiquidationService start(SettlementService settlements, MinecraftServer server) {
        SettlementLiquidationService service = new SettlementLiquidationService(settlements, server);
        current = service;
        return service;
    }

    public static Optional<SettlementLiquidationService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return settlements == null ? null : settlements.worldData();
    }

    public void liquidate(UUID settlementId, long tick) {
        if (settlements == null || settlementId == null) return;
        NewFrontiersWorldData data = settlements.worldData();
        if (data == null || !data.isWritable()) return;
        String receiptKey = "settlement-liquidation:" + settlementId;
        if (data.isOperationApplied(receiptKey)) {
            return;
        }
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) return;
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null) return;
        SettlementEconomy economy;
        try {
            try { economy = data.ensureEconomy(settlementId); } catch (SettlementDataException e) { LOGGER.warn("Liquidation skipped for {}: {}", settlementId, e.getMessage()); return; }
        } catch (RuntimeException e) {
            LOGGER.warn("Liquidation skipped for {}: {}", settlementId, e.getMessage());
            return;
        }
        List<ItemStack> stacks = toStacks(economy.ledger().balances());
        if (stacks.isEmpty()) {
            try {
                data.recordOperationApplied(receiptKey, "settlement-liquidation", tick);
            } catch (SettlementDataException ignored) {
            }
            return;
        }
        BlockPos center = settlement.center();
        List<BlockPos> destinations = findDestinations(level, center, stacks.size());
        if (destinations.isEmpty()) {
            LOGGER.warn("No safe liquidation destination for settlement {}", settlementId);
            return;
        }
        int chestIndex = 0;
        ChestBlockEntity chest = null;
        for (ItemStack stack : stacks) {
            if (chest == null || !hasSpace(chest, stack)) {
                if (chestIndex >= destinations.size()) {
                    LOGGER.warn("Insufficient liquidation chests for settlement {}", settlementId);
                    return;
                }
                BlockPos pos = destinations.get(chestIndex++);
                if (!level.setBlock(pos, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState(),
                        net.minecraft.world.level.block.Block.UPDATE_ALL)) {
                    LOGGER.warn("Could not place liquidation chest at {}", pos);
                    return;
                }
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof ChestBlockEntity cbe)) {
                    LOGGER.warn("Liquidation chest block entity missing at {}", pos);
                    return;
                }
                chest = cbe;
            }
            addToChest(chest, stack);
        }
        // Close the ledger only after materialization has been attempted.
        try {
            SettlementEconomy closed = new SettlementEconomy(settlementId, new com.newfrontiers.economy.StockLedger(),
                    economy.rules(), economy.currencyBalance(), economy.currencyTransactions());
            data.updateEconomy(closed);
            data.recordOperationApplied(receiptKey, "settlement-liquidation", tick);
        } catch (RuntimeException | SettlementDataException e) {
            LOGGER.warn("Liquidation receipt persistence failed for {}: {}", settlementId, e.getMessage());
        }
    }

    public static List<ItemStack> toStacks(Map<ItemResource, Long> balances) {
        List<ItemStack> result = new ArrayList<>();
        for (Map.Entry<ItemResource, Long> entry : balances.entrySet()) {
            ItemResource resource = entry.getKey();
            long quantity = entry.getValue();
            if (quantity <= 0L) continue;
            Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resource.itemId());
            if (item == null || item == net.minecraft.world.item.Items.AIR) {
                throw new IllegalArgumentException("unsupported liquidation resource: " + resource.itemId());
            }
            int max = Math.max(1, item.getDefaultMaxStackSize());
            long remaining = quantity;
            while (remaining > 0L) {
                int take = (int) Math.min((long) max, remaining);
                result.add(new ItemStack(item, take));
                remaining -= take;
            }
        }
        return result;
    }

    private static boolean hasSpace(ChestBlockEntity chest, ItemStack stack) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack existing = chest.getItem(slot);
            if (existing.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(existing, stack)
                    && existing.getCount() + stack.getCount() <= existing.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    private static void addToChest(ChestBlockEntity chest, ItemStack stack) {
        for (int slot = 0; slot < chest.getContainerSize() && !stack.isEmpty(); slot++) {
            ItemStack existing = chest.getItem(slot);
            if (existing.isEmpty()) {
                chest.setItem(slot, stack.copy());
                stack.setCount(0);
            } else if (ItemStack.isSameItemSameComponents(existing, stack)
                    && existing.getCount() < existing.getMaxStackSize()) {
                int move = Math.min(stack.getCount(), existing.getMaxStackSize() - existing.getCount());
                existing.grow(move);
                chest.setItem(slot, existing);
                stack.shrink(move);
            }
        }
        if (!stack.isEmpty()) {
            // Should not happen because hasSpace was checked; leave remainder unplaced.
            throw new IllegalStateException("liquidation chest has no space");
        }
    }

    private static List<BlockPos> findDestinations(ServerLevel level, BlockPos center, int count) {
        List<BlockPos> result = new ArrayList<>();
        if (level == null || center == null) return result;
        int radius = 4;
        for (int y = center.getY(); y <= center.getY() + 2 && result.size() < count + 4; y++) {
            for (int x = center.getX() - radius; x <= center.getX() + radius && result.size() < count + 4; x++) {
                for (int z = center.getZ() - radius; z <= center.getZ() + radius && result.size() < count + 4; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.isLoaded(pos)) continue;
                    if (!level.getBlockState(pos).canBeReplaced()) continue;
                    if (level.getBlockEntity(pos) != null) continue;
                    if (!result.contains(pos)) result.add(pos);
                }
            }
        }
        return result;
    }
}