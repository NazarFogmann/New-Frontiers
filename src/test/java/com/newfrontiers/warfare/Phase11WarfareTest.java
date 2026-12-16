// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class Phase11WarfareTest {
    private static final ResourceLocation BLOC_A = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation BLOC_B = ResourceLocation.parse("newfrontiers:european_colonial_league");
    private static final ResourceLocation BLOC_C = ResourceLocation.parse("newfrontiers:eastern_pact");

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc,
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.VILLAGE, 4, 0L));
        return id;
    }

    @Test
    void diplomacyControlsHostilityAndCeasefireClearsIt() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        assertEquals(FactionDiplomacy.Relation.UNKNOWN,
                FactionDiplomacy.classify(data, "", BLOC_B.toString()));
        assertEquals(FactionDiplomacy.Relation.SAME,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_A.toString()));
        assertEquals(FactionDiplomacy.Relation.NEUTRAL,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_B.toString()));
        UUID conflictId = UUID.randomUUID();
        DiplomaticConflict conflict = new DiplomaticConflict(conflictId, ConflictType.DIPLOMATIC_TENSION,
                ConflictStatus.ACTIVE, BLOC_A, Set.of(BLOC_A, BLOC_B), 1, 1, 0, "war");
        data.addConflict(conflict);
        assertEquals(FactionDiplomacy.Relation.AT_WAR,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_B.toString()));
        assertEquals(FactionDiplomacy.Relation.NEUTRAL,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_C.toString()));
        data.updateConflict(conflict.withStatus(ConflictStatus.CEASEFIRE, 2, "truce"));
        assertEquals(FactionDiplomacy.Relation.CEASEFIRE,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_B.toString()));
        assertFalse(FactionDiplomacy.isHostile(data, BLOC_A.toString(), BLOC_B.toString()));
        DiplomaticAgreement alliance = new DiplomaticAgreement(UUID.randomUUID(), AgreementType.ALLIANCE,
                Set.of(BLOC_A, BLOC_C), AgreementStatus.ACTIVE, AgreementTerms.alliance(false), 1, 1, 0, 0, "ally");
        data.addAgreement(alliance);
        assertEquals(FactionDiplomacy.Relation.ALLIED,
                FactionDiplomacy.classify(data, BLOC_A.toString(), BLOC_C.toString()));
    }

    @Test
    void onlyHostileFactionNpcPairsAreValidCombatTargets() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID a = settlement(data, "A", BLOC_A.toString());
        UUID b = settlement(data, "B", BLOC_B.toString());
        UUID c = settlement(data, "C", BLOC_C.toString());
        NpcRecord npcA = new NpcRecord(UUID.randomUUID(), a, "A1", "newfrontiers:north_american",
                BLOC_A.toString(), "", Level.OVERWORLD, new BlockPos(0, 64, 0), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L);
        NpcRecord npcB = new NpcRecord(UUID.randomUUID(), b, "B1", "newfrontiers:european",
                BLOC_B.toString(), "", Level.OVERWORLD, new BlockPos(2, 64, 0), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L);
        NpcRecord npcC = new NpcRecord(UUID.randomUUID(), c, "C1", "newfrontiers:chinese",
                BLOC_C.toString(), "", Level.OVERWORLD, new BlockPos(4, 64, 0), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L);
        data.addNpc(npcA);
        data.addNpc(npcB);
        data.addNpc(npcC);
        FactionCombatRuntime.start(data);
        try {
            // Same/neutral/unknown never hostile without active conflict
            assertFalse(FactionCombatRuntime.isHostileBlocs(BLOC_A.toString(), BLOC_B.toString()));
            data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.DIPLOMATIC_TENSION,
                    ConflictStatus.ACTIVE, BLOC_A, Set.of(BLOC_A, BLOC_B), 1, 1, 0, "war"));
            assertFalse(FactionCombatRuntime.isValidTargetForPlayerAsset(UUID.randomUUID(), "",
                    null));
            assertTrue(FactionCombatRuntime.isHostileBlocs(BLOC_A.toString(), BLOC_B.toString()));
            assertFalse(FactionCombatRuntime.isHostileBlocs(BLOC_A.toString(), BLOC_C.toString()));
        } finally {
            FactionCombatRuntime.clear();
        }
    }

    @Test
    void observedAmmoDecreaseIsRecordedAsBoundedEngagementAndRegionalEvent() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        FactionCombatService service = new FactionCombatService(data, null, null).withClock(() -> 42L);
        service.recordAmmoConsumption(0, "no-op");
        assertEquals(0, data.factionEngagements().size());
        service.recordAmmoConsumption(2, "asset=a entity=e previous=32 remaining=30");
        assertEquals(1, data.factionEngagements().size());
        FactionEngagementRecord record = data.factionEngagements().getFirst();
        assertEquals("AMMO_CONSUMED", record.type());
        assertEquals(2.0, record.amount());
        assertEquals("superbwarfare:small_shell_ap", record.weapon());
        assertEquals("asset=a entity=e previous=32 remaining=30", record.detail());
        assertEquals(42L, record.tick());
        assertEquals(1, data.regionalEvents().size());
        assertEquals("AMMUNITION_CONSUMED", data.regionalEvents().getFirst().type());
    }

    @Test
    void engagementRecordsAreBoundedAndValidateIdentity() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (int i = 0; i < NewFrontiersWorldData.MAX_FACTION_ENGAGEMENTS + 20; i++) {
            data.addFactionEngagement(new FactionEngagementRecord(UUID.randomUUID(), "NPC_ATTACK",
                    UUID.randomUUID(), BLOC_A.toString(), UUID.randomUUID(), BLOC_B.toString(),
                    4.0, "minecraft:player_attack", "test", i));
        }
        assertEquals(NewFrontiersWorldData.MAX_FACTION_ENGAGEMENTS, data.factionEngagements().size());
        assertEquals(20L, data.factionEngagements().getFirst().tick());
        FactionEngagementRecord record = new FactionEngagementRecord(UUID.randomUUID(), "KILL",
                UUID.randomUUID(), BLOC_A.toString(), UUID.randomUUID(), BLOC_B.toString(),
                0.0, "test", "detail", 5L);
        assertEquals(record, FactionEngagementRecord.fromTag(record.toTag()));
        assertThrows(IllegalArgumentException.class, () -> FactionEngagementRecord.fromTag(new CompoundTag()));
        assertThrows(IllegalArgumentException.class, () -> new FactionEngagementRecord(UUID.randomUUID(),
                "ATTACK", null, null, null, null, -1.0, null, null, 0L));
    }
}
