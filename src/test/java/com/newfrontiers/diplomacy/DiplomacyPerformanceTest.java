// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.politics.DiplomacyService;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/** Small synthetic load check; not a large-scale performance guarantee. */
class DiplomacyPerformanceTest {
    private static final ResourceLocation NWU = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation ECL = ResourceLocation.parse("newfrontiers:european_colonial_league");

    @Test
    void boundedHistoryAndRepeatedAgreementChurnStayBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        DiplomacyService diplomacy = DiplomacyService.forData(data).withClock(() -> 1L);
        diplomacy.set(NWU, ECL, 30);
        diplomacy.reputation().set(NWU, ECL, 60);
        diplomacy.reputation().set(ECL, NWU, 60);

        long start = System.nanoTime();
        for (int i = 0; i < 500; i++) {
            diplomacy.reputation().set(NWU, ECL, 40 + (i % 40));
            DiplomaticAgreement agreement = diplomacy.agreements().proposeTrade(
                    NWU, ECL, AgreementTerms.tradeAll(), 0L);
            diplomacy.agreements().terminate(agreement.id(), "synthetic");
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertTrue(diplomacy.history().all().size() <= DiplomaticHistoryService.MAX_EVENTS);
        assertEquals(500, data.agreements().size());
        System.out.println("diplomacy synthetic: 500 agreement cycles, "
                + diplomacy.history().all().size() + " retained events, " + elapsedMs + " ms");
    }
}
