// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.regional.RegionalService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionCombatService;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Synthetic bounded-pass measurements at 10/50/100 settlements (not a server tick soak test). */
class Phase11PerformanceTest {
    private static long measure(int settlements, long[] out) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (int i = 0; i < settlements; i++) {
            UUID id = UUID.randomUUID();
            data.add(new SettlementRecord(id, "S" + i, "newfrontiers:north_american",
                    "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(i * 64, 64, 0),
                    SettlementStage.CAMP, 4, 0L));
            data.ensureEconomy(id);
            for (int n = 0; n < 4; n++) {
                data.addNpc(new NpcRecord(UUID.randomUUID(), id, "R" + i + "-" + n,
                        "newfrontiers:north_american", "newfrontiers:new_world_union", "", Level.OVERWORLD,
                        new BlockPos(i * 64, 64, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L));
            }
        }
        long start = System.nanoTime();
        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(),
                new WalletService(data), null, null).withClock(() -> 100L);
        market.processOnce(settlements, 8);
        long marketMs = (System.nanoTime() - start) / 1_000_000L;

        start = System.nanoTime();
        RegionalService regional = new RegionalService(data, null, null, null).withClock(() -> 100L);
        regional.processOnce(settlements, 20);
        long regionalMs = (System.nanoTime() - start) / 1_000_000L;

        start = System.nanoTime();
        UrbanService urban = new UrbanService(data, null, null, null).withClock(() -> 100L);
        urban.processOnce(settlements, 1);
        long urbanMs = (System.nanoTime() - start) / 1_000_000L;

        start = System.nanoTime();
        FactionCombatService warfare = new FactionCombatService(data, null, null).withClock(() -> 100L);
        warfare.processOnce();
        long warfareMs = (System.nanoTime() - start) / 1_000_000L;

        out[0] = marketMs;
        out[1] = regionalMs;
        out[2] = urbanMs;
        out[3] = warfareMs;
        return marketMs + regionalMs + urbanMs + warfareMs;
    }

    @Test
    void boundedPhase11PassesScaleAcrossTenFiftyAndHundredSettlements() throws Exception {
        long[] m = new long[4];
        long total10 = measure(10, m);
        System.out.println("phase11 synthetic 10 settlements: market=" + m[0] + "ms regional=" + m[1]
                + "ms urban=" + m[2] + "ms warfare=" + m[3] + "ms total=" + total10 + "ms");
        long total50 = measure(50, m);
        System.out.println("phase11 synthetic 50 settlements: market=" + m[0] + "ms regional=" + m[1]
                + "ms urban=" + m[2] + "ms warfare=" + m[3] + "ms total=" + total50 + "ms");
        long total100 = measure(100, m);
        System.out.println("phase11 synthetic 100 settlements: market=" + m[0] + "ms regional=" + m[1]
                + "ms urban=" + m[2] + "ms warfare=" + m[3] + "ms total=" + total100 + "ms");
        // Deliberately generous JVM smoke bounds; actual timings are reported in evidence/docs.
        assertTrue(total10 < 5000L, "10-settlement bounded passes exceeded 5s smoke bound");
        assertTrue(total50 < 5000L, "50-settlement bounded passes exceeded 5s smoke bound");
        assertTrue(total100 < 8000L, "100-settlement bounded passes exceeded 8s smoke bound");
    }
}
