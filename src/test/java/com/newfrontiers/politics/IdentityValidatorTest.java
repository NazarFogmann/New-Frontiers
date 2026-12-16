// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class IdentityValidatorTest {
    @Test
    void reportsLegacyAliasContradictoryNpcAndUnknownDiplomacyReference() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord legacy = new SettlementRecord(
                UUID.randomUUID(), "Legacy", "newfrontiers:european_colonial",
                "newfrontiers:european_colonial_league", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.CAMP, 1, 1L);
        data.add(legacy);

        SettlementRecord north = new SettlementRecord(
                UUID.randomUUID(), "North", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.CAMP, 1, 1L);
        data.add(north);
        NpcRecord contradictory = new NpcRecord(
                UUID.randomUUID(), north.id(), "Wrong", "newfrontiers:chinese",
                "newfrontiers:eastern_pact", null, Level.OVERWORLD, BlockPos.ZERO,
                null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(contradictory);

        data.setRelation(DiplomacyKey.of(
                ResourceLocation.parse("newfrontiers:new_world_union"),
                ResourceLocation.parse("newfrontiers:missing_bloc")), -5);

        var diagnostics = IdentityValidator.inspect(data, PoliticalRegistry.builtInDefaults());
        assertTrue(diagnostics.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.INFO
                && d.message().contains("legacy culture alias")));
        assertTrue(diagnostics.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR
                && d.message().contains("contradicts its settlement")));
        assertTrue(diagnostics.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.WARNING
                && d.message().contains("unknown bloc")));
    }
}
