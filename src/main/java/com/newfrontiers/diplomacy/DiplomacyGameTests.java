// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real-world GameTests for diplomacy persistence and lifecycle behavior. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class DiplomacyGameTests {
    private static final ResourceLocation NWU = id("newfrontiers:new_world_union");
    private static final ResourceLocation ECL = id("newfrontiers:european_colonial_league");
    private static final ResourceLocation EP = id("newfrontiers:eastern_pact");
    private static final ItemResource WHEAT = ItemResource.of(id("minecraft:wheat"));

    private DiplomacyGameTests() {
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static DiplomacyService service(NewFrontiersWorldData data) {
        return DiplomacyService.forData(data).withClock(() -> 500L);
    }

    private static void friendly(DiplomacyService diplomacy, ResourceLocation a, ResourceLocation b)
            throws Exception {
        diplomacy.set(a, b, 30);
        diplomacy.reputation().set(a, b, 60);
        diplomacy.reputation().set(b, a, 60);
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void relationAndReputationSurviveSaveLoad(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        DiplomacyService diplomacy = service(data);
        diplomacy.set(NWU, ECL, 42);
        diplomacy.reputation().set(NWU, ECL, 73);
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        DiplomacyService restored = service(loaded);
        if (restored.relation(NWU, ECL) != 42
                || restored.reputation().reputation(NWU, ECL) != 73) {
            helper.fail("diplomacy state did not survive save/load");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void tradeTreatyLifecycleAndQuery(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        DiplomacyService diplomacy = service(data);
        friendly(diplomacy, NWU, ECL);
        DiplomaticAgreement agreement = diplomacy.agreements().accept(
                diplomacy.agreements().proposeTrade(NWU, ECL,
                        new AgreementTerms(Set.of(WHEAT), Set.of(), false), 0L).id());
        if (!diplomacy.agreements().hasActiveTrade(NWU, ECL)
                || !diplomacy.agreements().tradeAllows(NWU, ECL, WHEAT)) {
            helper.fail("trade treaty was not queryable");
            return;
        }
        diplomacy.agreements().terminate(agreement.id(), "test");
        if (diplomacy.agreements().hasActiveTrade(NWU, ECL)) {
            helper.fail("terminated trade treaty remained active");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void conflictAndAllianceLifecycle(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        DiplomacyService diplomacy = service(data);
        friendly(diplomacy, NWU, ECL);
        DiplomaticAgreement alliance = diplomacy.agreements().accept(
                diplomacy.alliances().propose(Set.of(NWU, ECL), true, 0L).id());
        DiplomaticConflict blocked = diplomacy.conflicts().create(ConflictType.TRADE_DISPUTE,
                NWU, Set.of(NWU, ECL), "test");
        try {
            diplomacy.conflicts().activate(blocked.id());
            helper.fail("conflict activated between active alliance members");
            return;
        } catch (SettlementDataException expected) {
            // expected
        }
        diplomacy.alliances().dissolve(alliance.id(), "test");
        diplomacy.conflicts().activate(blocked.id());
        diplomacy.conflicts().ceasefire(blocked.id(), "test");
        diplomacy.conflicts().resolve(blocked.id(), "test");
        if (diplomacy.conflicts().conflict(blocked.id()).orElseThrow().status()
                != ConflictStatus.RESOLVED) {
            helper.fail("conflict did not reach RESOLVED");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void diplomaticStateDoesNotAlterConstructionRecords(GameTestHelper helper)
            throws Exception {
        UUID settlementId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(settlementId, "Diplomacy", "newfrontiers:north_american",
                "newfrontiers:new_world_union", helper.getLevel().dimension(), BlockPos.ZERO,
                SettlementStage.CAMP, 1, 0));
        data.addProject(new ConstructionProject(projectId, settlementId,
                ResourceLocation.parse("newfrontiers:nwu_frontier_farm"),
                helper.getLevel().dimension(), BlockPos.ZERO, BlockPos.ZERO,
                ProjectStatus.COMPLETED, 124, Map.of(), Map.of(), 1L, 2L, "done", 80));
        DiplomacyService diplomacy = service(data);
        diplomacy.conflicts().create(ConflictType.DIPLOMATIC_TENSION, NWU, Set.of(NWU, EP), "test");
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        if (loaded.get(settlementId).isEmpty() || loaded.project(projectId).isEmpty()) {
            helper.fail("diplomacy save/load altered Phase 4 records");
            return;
        }
        helper.succeed();
    }
}
