// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PersistencePruneSafetyTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    @BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(), Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L);
    }

    private static UUID id(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static TradeCaravanRecords.TradeShipmentRecord shipment(UUID sourceId, UUID destinationId,
            UUID shipmentId, long refunded, List<ItemStack> droppedCargo, long updatedTick) {
        return new TradeCaravanRecords.TradeShipmentRecord(shipmentId, sourceId, destinationId,
                FACTION.toString(), FACTION.toString(), "minecraft:overworld",
                List.of(new ItemStack(Items.WHEAT, 1)), List.of(), List.of(), droppedCargo, refunded,
                0L, refunded, 0L, List.of(), 0, null, List.of(),
                TradeCaravanRecords.ShipmentStage.LOST, "prune safety", 0, 0L, 0L, updatedTick);
    }

    private static void addFillers(NewFrontiersWorldData data, SettlementRecord source,
            SettlementRecord destination, int count, int startTick) throws Exception {
        for (int i = 0; i < count; i++) {
            data.addTradeShipment(shipment(source.id(), destination.id(), id("filler:" + startTick + ":" + i),
                    0L, List.of(), startTick + i));
        }
    }

    @Test
    void terminalShipmentWithPendingRefundIsNotPrunedUntilRefundOrForfeitReceipt() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("RefundSource");
        SettlementRecord destination = settlement("RefundDest");
        data.add(source);
        data.add(destination);
        UUID protectedId = id("pending-refund");
        long tick = 1_000_000L;
        data.addTradeShipment(shipment(source.id(), destination.id(), protectedId, 50L, List.of(), 0L));
        addFillers(data, source, destination, NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS, (int) tick);
        assertTrue(data.tradeShipment(protectedId).isPresent(),
                "terminal shipment with pending refund must survive cap eviction");
        data.recordOperationApplied("currency:" + source.id() + ":tradecaravan:" + protectedId
                + ":payment-refund", "currency", tick);
        addFillers(data, source, destination, 2, (int) tick + 10_000);
        assertTrue(data.tradeShipment(protectedId).isEmpty(),
                "shipment prunes only after durable refund receipt exists");
    }

    @Test
    void terminalShipmentWithPendingForfeitedRefundCanPrune() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("ForfeitSource");
        SettlementRecord destination = settlement("ForfeitDest");
        data.add(source);
        data.add(destination);
        UUID protectedId = id("forfeit-refund");
        data.addTradeShipment(shipment(source.id(), destination.id(), protectedId, 40L, List.of(), 0L));
        data.recordOperationApplied("tradecaravan:" + protectedId + ":refund-forfeited",
                "trade-caravan-refund-forfeit", 1L);
        addFillers(data, source, destination, NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS + 1,
                10_000);
        assertTrue(data.tradeShipment(protectedId).isEmpty(),
                "explicitly forfeited refund shipment is eligible for retention pruning");
    }

    @Test
    void terminalShipmentWithPendingCargoDropIsNotPrunedUntilDropReceipt() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("DropSource");
        SettlementRecord destination = settlement("DropDest");
        data.add(source);
        data.add(destination);
        UUID protectedId = id("pending-drop");
        data.addTradeShipment(shipment(source.id(), destination.id(), protectedId, 0L,
                List.of(new ItemStack(Items.WHEAT, 4)), 0L));
        addFillers(data, source, destination, NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS, 10_000);
        assertTrue(data.tradeShipment(protectedId).isPresent(),
                "terminal shipment with pending physical cargo drop must survive cap eviction");
        data.recordOperationApplied("tradecaravan:" + protectedId + ":cargo-dropped",
                "trade-caravan-destruction-drop", 1L);
        addFillers(data, source, destination, 2, 30_000);
        assertTrue(data.tradeShipment(protectedId).isEmpty(),
                "shipment prunes only after durable cargo-drop receipt exists");
    }
}
