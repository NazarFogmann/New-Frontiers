// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Dedicated Generation 3.0 runtime tests for virtual economy liquidation. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class SettlementLiquidationGameTests {
    private static final ResourceLocation IRON = ResourceLocation.withDefaultNamespace("iron_ingot");
    private static final ResourceLocation BREAD = ResourceLocation.withDefaultNamespace("bread");
    private static final ResourceLocation DIAMOND = ResourceLocation.withDefaultNamespace("diamond");

    private SettlementLiquidationGameTests() {
    }

    private static BlockPos prepareFloor(ServerLevel level, BlockPos center) {
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                BlockPos floor = center.offset(dx, -1, dz);
                level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        return center;
    }

    private static SettlementRecord createSettlement(NewFrontiersWorldData data, ServerLevel level, BlockPos center,
            long iron, long bread) throws Exception {
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "GT_LiquidationTown",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(), center,
                SettlementStage.TOWN, 0, 0L);
        data.add(settlement);
        data.ensureEconomy(settlement.id());
        if (iron > 0) data.ensureEconomy(settlement.id()).ledger().add(ItemResource.of(IRON), iron);
        if (bread > 0) data.ensureEconomy(settlement.id()).ledger().add(ItemResource.of(BREAD), bread);
        return settlement;
    }

    private static long countTagged(ServerLevel level, BlockPos center, Item item, String prefix) {
        long total = 0;
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (!(be instanceof ChestBlockEntity chest)) continue;
                    if (chest.getCustomName() == null
                            || !chest.getCustomName().getString().startsWith(prefix)) continue;
                    for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                        ItemStack stack = chest.getItem(slot);
                        if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
                    }
                }
            }
        }
        return total;
    }

    private static int countTaggedChests(ServerLevel level, BlockPos center, String prefix) {
        int count = 0;
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be instanceof ChestBlockEntity chest && chest.getCustomName() != null
                            && chest.getCustomName().getString().startsWith(prefix)) count++;
                }
            }
        }
        return count;
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 240, required = true)
    public static void destructionMaterializesVirtualStockIntoTaggedChestsExactlyOnce(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos center = prepareFloor(level, helper.absolutePos(new BlockPos(8, 4, 8)));
        // Player-owned container at the settlement center must be preserved and skipped by search.
        level.setBlockAndUpdate(center, Blocks.CHEST.defaultBlockState());
        ChestBlockEntity playerChest = (ChestBlockEntity) level.getBlockEntity(center);
        playerChest.setItem(0, new ItemStack(Items.DIAMOND, 7));
        playerChest.setChanged();
        SettlementRecord settlement = null;
        try {
            settlement = createSettlement(data, level, center, 2000L, 30L);
            UUID id = settlement.id();
            if (!data.ensureEconomy(id).ledger().isLocked()) {
                // Normal living settlement is unlocked and virtual.
                data.ensureEconomy(id).ledger().add(ItemResource.of(IRON), 1L);
            }
            // Remove extra 1 to keep exact expected 2000/30 after checking mutability.
            data.ensureEconomy(id).ledger().remove(ItemResource.of(IRON), 1L);
            assertEquals(2000L, data.ensureEconomy(id).ledger().balance(ItemResource.of(IRON)));
            assertEquals(0, countTaggedChests(level, center, SettlementLiquidationService.CONTAINER_NAME_PREFIX));
            SettlementLiquidationRecord requested = SettlementLiquidationService.ensureRequested(data, id, 5L,
                    "gametest destruction");
            if (requested == null || requested.snapshot().get(IRON) != 2000L
                    || requested.snapshot().get(BREAD) != 30L) {
                helper.fail("liquidation snapshot incorrect: " + requested);
                return;
            }
            boolean locked = data.ensureEconomy(id).ledger().isLocked();
            try {
                data.ensureEconomy(id).ledger().add(ItemResource.of(IRON), 1L);
                helper.fail("locked ledger accepted stock mutation");
                return;
            } catch (EconomyDataException expected) {
                // expected
            }
            SettlementLiquidationService service = new SettlementLiquidationService(
                    SettlementService.current().orElseThrow(), level.getServer());
            for (int i = 0; i < 8 && data.liquidationRecord(id).map(r -> r.state())
                    .orElse(SettlementLiquidationState.FINALIZED) != SettlementLiquidationState.FINALIZED; i++) {
                service.process(data, id, 10L + i);
            }
            SettlementLiquidationRecord finalized = data.liquidationRecord(id).orElseThrow();
            if (finalized.state() != SettlementLiquidationState.FINALIZED) {
                helper.fail("liquidation did not finalize: " + finalized.state() + " " + finalized.message());
                return;
            }
            if (!data.ensureEconomy(id).ledger().balances().isEmpty()) {
                helper.fail("finalized settlement ledger is not empty");
                return;
            }
            if (countTagged(level, center, Items.IRON_INGOT,
                    SettlementLiquidationService.CONTAINER_NAME_PREFIX) != 2000L
                    || countTagged(level, center, Items.BREAD,
                    SettlementLiquidationService.CONTAINER_NAME_PREFIX) != 30L) {
                helper.fail("materialized item quantities do not match snapshot");
                return;
            }
            if (countTaggedChests(level, center, SettlementLiquidationService.CONTAINER_NAME_PREFIX) < 2) {
                helper.fail("expected at least two liquidation chests for 33 stacks");
                return;
            }
            ChestBlockEntity preserved = (ChestBlockEntity) level.getBlockEntity(center);
            if (preserved.getCustomName() != null || preserved.getItem(0).getCount() != 7
                    || !preserved.getItem(0).is(Items.DIAMOND)) {
                helper.fail("player-owned center chest was overwritten or adopted");
                return;
            }
            // Repeated destruction request/process must not duplicate items.
            SettlementLiquidationService.ensureRequested(data, id, 99L, "duplicate");
            service.process(data, id, 100L);
            if (countTagged(level, center, Items.IRON_INGOT,
                    SettlementLiquidationService.CONTAINER_NAME_PREFIX) != 2000L) {
                helper.fail("repeated liquidation duplicated iron");
                return;
            }
            SettlementLiquidationRecord paid = data.liquidationRecord(id).orElseThrow();
            if (paid.payoutStatus() != SettlementLiquidationRecord.PayoutStatus.PAID
                    || paid.payoutAmount() <= 0L || paid.beneficiaryFactionId().isBlank()) {
                helper.fail("non-hostile destruction did not credit previous owner faction: " + paid);
                return;
            }
            helper.succeed();
        } finally {
            if (settlement != null) {
                try {
                    data.removeLiquidationRecord(settlement.id());
                } catch (Exception ignored) {
                }
                try {
                    data.remove(settlement.id());
                } catch (Exception ignored) {
                }
            }
            for (int dx = -9; dx <= 9; dx++) {
                for (int dz = -9; dz <= 9; dz++) {
                    for (int dy = -2; dy <= 3; dy++) {
                        level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 240, required = true)
    public static void partialMaterializationReconcilesFromChestAndDoesNotDuplicate(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos center = prepareFloor(level, helper.absolutePos(new BlockPos(8, 4, 8)));
        SettlementRecord settlement = null;
        try {
            settlement = createSettlement(data, level, center, 100L, 0L);
            UUID id = settlement.id();
            SettlementLiquidationService.ensureRequested(data, id, 1L, "gametest partial");
            SettlementLiquidationService service = new SettlementLiquidationService(
                    SettlementService.current().orElseThrow(), level.getServer());
            service.process(data, id, 2L); // reserve destination
            service.process(data, id, 3L); // materialize and finalize (one batch)
            SettlementLiquidationRecord done = data.liquidationRecord(id).orElseThrow();
            if (done.state() != SettlementLiquidationState.FINALIZED) {
                helper.fail("setup liquidation did not finalize: " + done.state());
                return;
            }
            // Simulate crash/rollback where chest contents persisted but journal progress and the
            // ledger closure did not: restore the locked ledger to snapshot stock and reset journal progress.
            com.newfrontiers.economy.StockLedger restoredLedger = new com.newfrontiers.economy.StockLedger();
            restoredLedger.add(ItemResource.of(IRON), 100L);
            restoredLedger.lock();
            var currentEconomy = data.economy(id).orElseThrow();
            data.updateEconomyDuringLiquidation(new com.newfrontiers.economy.SettlementEconomy(id,
                    restoredLedger, currentEconomy.rules(), currentEconomy.currencyBalance(),
                    currentEconomy.currencyTransactions()));
            SettlementLiquidationRecord rolledBack = done.withMaterialized(0,
                    SettlementLiquidationState.DESTINATION_RESERVED, 4L, "simulated journal rollback");
            data.updateLiquidationRecord(rolledBack);
            service.process(data, id, 4L);
            service.process(data, id, 5L);
            SettlementLiquidationRecord recovered = data.liquidationRecord(id).orElseThrow();
            if (recovered.state() != SettlementLiquidationState.FINALIZED) {
                helper.fail("recovery did not finalize: " + recovered.state() + " " + recovered.message());
                return;
            }
            if (countTagged(level, center, Items.IRON_INGOT,
                    SettlementLiquidationService.CONTAINER_NAME_PREFIX) != 100L) {
                helper.fail("recovery duplicated or lost iron");
                return;
            }
            helper.succeed();
        } finally {
            if (settlement != null) {
                try {
                    data.removeLiquidationRecord(settlement.id());
                } catch (Exception ignored) {
                }
                try {
                    data.remove(settlement.id());
                } catch (Exception ignored) {
                }
            }
            for (int dx = -9; dx <= 9; dx++) {
                for (int dz = -9; dz <= 9; dz++) {
                    for (int dy = -2; dy <= 3; dy++) {
                        level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 240, required = true)
    public static void untaggedContainerAtReservedDestinationEntersRecoveryRequired(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos center = prepareFloor(level, helper.absolutePos(new BlockPos(8, 4, 8)));
        SettlementRecord settlement = null;
        try {
            settlement = createSettlement(data, level, center, 64L, 0L);
            UUID id = settlement.id();
            SettlementLiquidationService.ensureRequested(data, id, 1L, "gametest conflict");
            SettlementLiquidationService service = new SettlementLiquidationService(
                    SettlementService.current().orElseThrow(), level.getServer());
            service.process(data, id, 2L); // assign and persist destination
            SettlementLiquidationRecord reserved = data.liquidationRecord(id).orElseThrow();
            BlockPos target = reserved.batches().getFirst().position();
            // Player places an unrelated chest at the reserved position before materialization.
            level.setBlockAndUpdate(target, Blocks.CHEST.defaultBlockState());
            ChestBlockEntity unrelated = (ChestBlockEntity) level.getBlockEntity(target);
            unrelated.setItem(0, new ItemStack(Items.DIAMOND, 3));
            service.process(data, id, 3L);
            SettlementLiquidationRecord conflict = data.liquidationRecord(id).orElseThrow();
            if (conflict.state() != SettlementLiquidationState.RECOVERY_REQUIRED) {
                helper.fail("expected RECOVERY_REQUIRED for untagged reserved container, got " + conflict.state());
                return;
            }
            if (!unrelated.getItem(0).is(Items.DIAMOND) || unrelated.getItem(0).getCount() != 3) {
                helper.fail("unrelated player chest was modified");
                return;
            }
            if (conflict.snapshot().get(IRON) != 64L) {
                helper.fail("snapshot was lost on recovery-required state");
                return;
            }
            service.process(data, id, 4L);
            SettlementLiquidationRecord recovered = data.liquidationRecord(id).orElseThrow();
            if (recovered.state() != SettlementLiquidationState.FINALIZED_MONETARILY
                    || recovered.payoutStatus() != SettlementLiquidationRecord.PayoutStatus.PAID
                    || recovered.snapshot().get(IRON) != 64L) {
                helper.fail("RECOVERY_REQUIRED did not finalize through monetary recovery: "
                        + recovered.state() + " " + recovered.payoutStatus() + " " + recovered.message());
                return;
            }
            ChestBlockEntity stillUnrelated = (ChestBlockEntity) level.getBlockEntity(target);
            if (stillUnrelated == null || !stillUnrelated.getItem(0).is(Items.DIAMOND)
                    || stillUnrelated.getItem(0).getCount() != 3) {
                helper.fail("monetary recovery modified partially materialized/unrelated chests");
                return;
            }
            helper.succeed();
        } finally {
            if (settlement != null) {
                try {
                    data.removeLiquidationRecord(settlement.id());
                } catch (Exception ignored) {
                }
                try {
                    data.remove(settlement.id());
                } catch (Exception ignored) {
                }
            }
            for (int dx = -9; dx <= 9; dx++) {
                for (int dz = -9; dz <= 9; dz++) {
                    for (int dy = -2; dy <= 3; dy++) {
                        level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
    }

    private static void assertEquals(long expected, long actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " but was " + actual);
    }
}