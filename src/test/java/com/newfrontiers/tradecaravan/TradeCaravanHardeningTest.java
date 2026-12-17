// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

class TradeCaravanHardeningTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, java.util.Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(),
                        java.util.Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final UUID SOURCE = UUID.randomUUID();
    private static final UUID DESTINATION = UUID.randomUUID();

    private static TradeCaravanRecords.TradeShipmentRecord baseShipment() {
        return new TradeCaravanRecords.TradeShipmentRecord(UUID.randomUUID(), SOURCE, DESTINATION,
                "newfrontiers:new_world_union", "newfrontiers:eastern_pact", "minecraft:overworld",
                List.of(new ItemStack(Items.WHEAT, 8)), List.of(), List.of(), List.of(), 100L, 0L, 0L, 0L,
                List.of(new BlockPos(1, 70, 1), new BlockPos(9, 70, 9)), 0, UUID.randomUUID(), List.of(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "dispatched", 0, 0L, 1L, 1L);
    }

    private static void assertSameStacks(List<ItemStack> expected, List<ItemStack> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            ItemStack a = expected.get(i);
            ItemStack b = actual.get(i);
            assertEquals(a.getCount(), b.getCount());
            assertTrue(ItemStack.isSameItemSameComponents(a, b));
        }
    }

    @Test
    void oldConstructorDefaultsAdditiveFieldsToNull() throws Exception {
        TradeCaravanRecords.TradeShipmentRecord shipment = baseShipment();
        assertNull(shipment.lastCarrierPos());
        assertNull(shipment.resumeStage());
        assertNull(shipment.pendingTransfer());
        TradeCaravanRecords.TradeShipmentRecord restored = TradeCaravanRecords.TradeShipmentRecord.fromTag(
                shipment.toTag());
        assertEquals(shipment.id(), restored.id());
        assertEquals(shipment.sourceSettlementId(), restored.sourceSettlementId());
        assertEquals(shipment.destinationSettlementId(), restored.destinationSettlementId());
        assertEquals(shipment.caravanEntityId(), restored.caravanEntityId());
        assertEquals(shipment.stage(), restored.stage());
        assertEquals(shipment.paymentAmount(), restored.paymentAmount());
        assertEquals(shipment.route(), restored.route());
        assertSameStacks(shipment.manifestCargo(), restored.manifestCargo());
        assertNull(restored.lastCarrierPos());
        assertNull(restored.resumeStage());
        assertNull(restored.pendingTransfer());
    }

    @Test
    void carrierPositionResumeStageAndPendingTransferRoundTripExactly() throws Exception {
        TradeCaravanRecords.SlotSnapshot snapshot = new TradeCaravanRecords.SlotSnapshot(
                new BlockPos(3, 65, 7), 4, new ItemStack(Items.STONE, 10), new ItemStack(Items.STONE, 18));
        TradeCaravanRecords.PendingTransfer pending = new TradeCaravanRecords.PendingTransfer(
                TradeCaravanRecords.PendingTransfer.KIND_DELIVER, List.of(snapshot),
                List.of(new ItemStack(Items.WHEAT, 8)), 100L, 42L);
        TradeCaravanRecords.TradeShipmentRecord shipment = baseShipment()
                .withCarrierPos(new BlockPos(5, 70, 5), 10L)
                .withResume(TradeCaravanRecords.ShipmentStage.ARRIVED, 11L)
                .withPendingTransfer(pending, TradeCaravanRecords.ShipmentStage.DELIVERING, "delivering", 12L);
        assertEquals(new BlockPos(5, 70, 5), shipment.lastCarrierPos());
        assertEquals(TradeCaravanRecords.ShipmentStage.ARRIVED, shipment.resumeStage());
        assertEquals(pending, shipment.pendingTransfer());

        TradeCaravanRecords.TradeShipmentRecord restored = TradeCaravanRecords.TradeShipmentRecord.fromTag(
                shipment.toTag());
        assertEquals(shipment.lastCarrierPos(), restored.lastCarrierPos());
        assertEquals(shipment.resumeStage(), restored.resumeStage());
        assertEquals(pending.kind(), restored.pendingTransfer().kind());
        assertEquals(pending.moneyAmount(), restored.pendingTransfer().moneyAmount());
        assertSameStacks(pending.cargo(), restored.pendingTransfer().cargo());
        assertEquals(pending.slots().size(), restored.pendingTransfer().slots().size());
        TradeCaravanRecords.SlotSnapshot restoredSlot = restored.pendingTransfer().slots().getFirst();
        assertEquals(snapshot.pos(), restoredSlot.pos());
        assertEquals(snapshot.slot(), restoredSlot.slot());
        assertTrue(ItemStack.isSameItemSameComponents(snapshot.pre(), restoredSlot.pre()));
        assertEquals(snapshot.pre().getCount(), restoredSlot.pre().getCount());
        assertTrue(ItemStack.isSameItemSameComponents(snapshot.post(), restoredSlot.post()));
        assertEquals(snapshot.post().getCount(), restoredSlot.post().getCount());
        assertEquals(TradeCaravanRecords.ShipmentStage.DELIVERING, restored.stage());
        assertTrue(restored.stage().active());
    }

    @Test
    void additiveFieldsArePreservedAcrossLifecycleHelpersAndTerminalStagesAreTerminal() {
        TradeCaravanRecords.TradeShipmentRecord shipment = baseShipment()
                .withCarrierPos(new BlockPos(2, 70, 2), 5L);
        assertEquals(new BlockPos(2, 70, 2), shipment.withProgress(1, 6L).lastCarrierPos());
        assertEquals(new BlockPos(2, 70, 2), shipment.withLoss(List.of(), List.of(), 0L, 0L, 0L,
                0L, "loss", 7L).lastCarrierPos());
        assertEquals(new BlockPos(2, 70, 2), shipment.withRobbery(1, 1, 8L).lastCarrierPos());
        assertEquals(new BlockPos(2, 70, 2), shipment.withDelivery(List.of(), 0L, "d", 9L).lastCarrierPos());
        assertTrue(TradeCaravanRecords.ShipmentStage.DELIVERED.terminal());
        assertTrue(TradeCaravanRecords.ShipmentStage.CANCELLED.terminal());
        assertTrue(TradeCaravanRecords.ShipmentStage.ROBBED.terminal());
        assertTrue(TradeCaravanRecords.ShipmentStage.LOST.terminal());
        assertTrue(!TradeCaravanRecords.ShipmentStage.DELIVERING.terminal());
        assertTrue(!TradeCaravanRecords.ShipmentStage.RETURNING_FINALIZE.terminal());
        assertTrue(!TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED.terminal());
    }
}
