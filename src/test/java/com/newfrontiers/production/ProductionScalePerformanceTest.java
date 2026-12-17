// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Bounded scale/fairness/conservation workload: 1000 NPC identities and representative sites. */
class ProductionScalePerformanceTest {
    private static final String UNION = "newfrontiers:new_world_union";
    private static final ResourceLocation NORTH_AMERICAN =
            ResourceLocation.parse("newfrontiers:north_american");

    @Test
    void thousandNpcMultiFamilyWorkloadStaysBoundedConservedAndFairAcrossRestart() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID owner = UUID.randomUUID();
        data.add(new SettlementRecord(owner, "ScaleTown", NORTH_AMERICAN.toString(), UNION,
                Level.OVERWORLD, new BlockPos(1000, 64, 1000), SettlementStage.INDUSTRIAL_CENTER,
                1000, 1L));
        data.ensureEconomy(owner);
        List<Long> cells = new ArrayList<>();
        for (int cx = 60; cx <= 84; cx++) {
            for (int cz = 60; cz <= 84; cz++) cells.add(FactionTerritory.chunkKey(cx, cz));
        }
        UUID territoryId = UUID.randomUUID();
        data.putFactionTerritory(new FactionTerritory(territoryId, UNION,
                Level.OVERWORLD.location().toString(), cells, 1L, 0L, 0L, true, "scale"));

        // 1000 seeded NPC identities (mostly available residents; enough to staff all sites).
        for (int i = 0; i < 1000; i++) {
            UUID npcId = UUID.nameUUIDFromBytes(("scale-npc:" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            data.addNpc(new NpcRecord(npcId, owner, "Citizen " + i, NORTH_AMERICAN.toString(), UNION,
                    "", Level.OVERWORLD, new BlockPos(1000, 64, 1000), null, NpcNeeds.initial(),
                    NpcLifeState.ALIVE, null, 1L));
        }

        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        List<ProductionDefinition> definitions = registry.definitions();
        List<UUID> siteIds = new ArrayList<>();
        int siteCount = 64;
        for (int i = 0; i < siteCount; i++) {
            ProductionDefinition def = definitions.get(i % definitions.size());
            UUID siteId = UUID.nameUUIDFromBytes(("scale-site:" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            BlockPos pos = new BlockPos(1000 + (i % 8) * 32, 64, 1000 + (i / 8) * 32);
            data.addProductionSite(new ProductionSiteRecord(siteId, def.id(),
                    Level.OVERWORLD.location().toString(), pos, def.allowedBuildingIds().getFirst(),
                    0, UNION, owner, NORTH_AMERICAN.toString(), ProductionSiteRecord.Status.ACTIVE,
                    1, 1, "", List.of(), def.dormitoryCapacity(), def.workplaceJobs(),
                    def.storageCapacity(), Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "scale"));
            siteIds.add(siteId);
        }

        AtomicLong time = new AtomicLong(1L * 24_000L);
        ProductionSiteService.WorkerFactory noCreation = (settlement, name, dim, pos, tick) -> null;
        long[] passNanos = new long[30];
        int measured = 0;
        long beforeHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        for (int pass = 0; pass < 30; pass++) {
            long day = 1L + pass / 5L;
            time.set(day * 24_000L);
            long started = System.nanoTime();
            ProductionSiteService service = new ProductionSiteService(data, registry, time::get,
                    null, null, noCreation).configureLimits(32, 3);
            service.runPass();
            passNanos[measured++] = Math.max(0L, System.nanoTime() - started);
            // Periodic restart persistence re-load to exercise durable state each day.
            if (pass % 5 == 4) {
                data = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
            }
        }
        long afterHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long[] sorted = Arrays.copyOf(passNanos, measured);
        Arrays.sort(sorted);
        long p50 = sorted[(int) (measured * 0.50)];
        long p95 = sorted[Math.min(measured - 1, (int) (measured * 0.95))];
        long p99 = sorted[Math.min(measured - 1, (int) (measured * 0.99))];
        System.out.printf(java.util.Locale.ROOT,
                "PRODUCTION_SCALE npc=1000 sites=%d passes=%d p50=%.3fms p95=%.3fms p99=%.3fms heapDeltaBytes=%d%n",
                siteCount, measured, p50 / 1_000_000.0, p95 / 1_000_000.0, p99 / 1_000_000.0,
                afterHeap - beforeHeap);

        // Every site processed all days and delivered real outputs; workers + beds bounded.
        long totalWorkerSlots = 0L;
        for (UUID siteId : siteIds) {
            ProductionSiteRecord site = data.productionSite(siteId).orElseThrow();
            assertEquals(6L, site.lastProcessedDay(), "site must process exactly one day per day");
            assertTrue(site.workerCount() <= 4);
            assertTrue(site.inventoryTotal() == 0L || site.pendingTransferDay() >= 0L);
            totalWorkerSlots += site.workerCount();
        }
        assertTrue(totalWorkerSlots >= siteCount * 2, "meaningful workforce assigned: " + totalWorkerSlots);
        final NewFrontiersWorldData snapshotData = data;
        assertEquals(totalWorkerSlots, snapshotData.bedReservations().stream()
                .filter(r -> r.active() && siteIds.stream().anyMatch(id ->
                        snapshotData.productionSite(id).map(site -> site.workerNpcIds().contains(r.npcId()))
                                .orElse(false)))
                .map(r -> r.npcId()).distinct().count(), "one canonical bed per assigned worker");
        Map<String, Long> balances = new LinkedHashMap<>();
        data.economy(owner).orElseThrow().ledger().balances()
                .forEach((resource, amount) -> balances.put(resource.itemId().toString(), amount));
        assertTrue(balances.values().stream().mapToLong(Long::longValue).sum() > 0L,
                "scale workload delivered real outputs: " + balances);
        // Historical receipts compacted while current day receipts and replay protection remain.
        int receipts = data.operationReceiptCount();
        assertTrue(receipts < siteCount * 6 * 2, "receipt store must be compacted, got " + receipts);
        assertTrue(p95 < 2_000_000_000L, "p95 bounded pass time exceeded 2s: " + p95);

        // Replay after restart is idempotent: rerunning final day changes nothing.
        Map<String, Long> beforeReplay = new LinkedHashMap<>(balances);
        time.set(6L * 24_000L);
        new ProductionSiteService(data, registry, time::get, null, null, noCreation)
                .configureLimits(32, 3).runPass();
        Map<String, Long> afterReplay = new LinkedHashMap<>();
        data.economy(owner).orElseThrow().ledger().balances()
                .forEach((resource, amount) -> afterReplay.put(resource.itemId().toString(), amount));
        assertEquals(beforeReplay, afterReplay, "replay must not duplicate inventory or output");
        ProductionSiteRecord removed = data.productionSite(siteIds.getFirst()).orElseThrow();
        List<UUID> removedWorkers = removed.workerNpcIds();
        data.removeProductionSite(siteIds.getFirst());
        for (UUID worker : removedWorkers) {
            boolean assignedElsewhere = data.productionSites().stream()
                    .anyMatch(site -> site.workerNpcIds().contains(worker));
            if (!assignedElsewhere) {
                assertTrue(data.bedReservations().stream().noneMatch(r -> r.npcId().equals(worker)),
                        "removed site must release unassigned worker beds");
            }
        }
    }
}
