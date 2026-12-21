// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FactionWarfareDomainTest {
    private static final String NWU = "newfrontiers:new_world_union";
    private static final String ECL = "newfrontiers:european_colonial_league";

    @Test
    void factionRelationCanonicalKeyAndValidation() throws SettlementDataException {
        ResourceLocation a = ResourceLocation.parse(NWU);
        ResourceLocation b = ResourceLocation.parse(ECL);
        assertEquals(ECL + "|" + NWU, FactionRelationRecord.canonicalKey(a, b));
        assertEquals(ECL + "|" + NWU, FactionRelationRecord.canonicalKey(b, a));
        assertThrows(IllegalArgumentException.class,
                () -> new FactionRelationRecord(UUID.randomUUID(), a, a, FactionRelationRecord.RelationState.NEUTRAL,
                        0, null, 0L, "self"));
        FactionRelationRecord record = new FactionRelationRecord(UUID.randomUUID(), a, b,
                FactionRelationRecord.RelationState.HOSTILE, -40, null, 10L, "hostile");
        assertEquals(record, FactionRelationRecord.fromTag(record.toTag()));
    }

    @Test
    void warCampaignFormationAndBattleRoundTrip() throws SettlementDataException {
        UUID warId = UUID.randomUUID();
        WarRecord war = new WarRecord(warId, ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                WarRecord.WarCause.TERRITORIAL_CLAIM, WarRecord.WarStatus.ACTIVE, 1L, 2L,
                List.of(), "ACTIVE", 0L, "test war");
        assertEquals(war, WarRecord.fromTag(war.toTag()));
        MilitaryFormationRecord.FormationMember member = new MilitaryFormationRecord.FormationMember(
                UUID.randomUUID(), "INFANTRY", "miner", 3L);
        assertEquals(member, MilitaryFormationRecord.FormationMember.fromTag(member.toTag()));
        MilitaryFormationRecord formation = new MilitaryFormationRecord(UUID.randomUUID(),
                ResourceLocation.parse(NWU), UUID.randomUUID(), MilitaryFormationRecord.FormationType.INFANTRY,
                MilitaryFormationRecord.FormationStatus.MOBILIZED, List.of(member), List.of(), List.of(),
                MilitaryFormationRecord.FormationCommand.MOVE, warId, null, new BlockPos(1, 64, 1),
                0, 0, 1L, 2L, "formation");
        assertEquals(formation, MilitaryFormationRecord.fromTag(formation.toTag()));
        CampaignRecord campaign = new CampaignRecord(UUID.randomUUID(), warId,
                ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                CampaignRecord.CampaignType.CAPTURE_SETTLEMENT, CampaignRecord.CampaignStatus.MARCHING,
                UUID.randomUUID(), null, null, Level.OVERWORLD, new BlockPos(2, 64, 2),
                List.of(formation.id()), 0, 0L, 10L, 1200L, 1L, 2L, 0L, "", "campaign");
        assertEquals(campaign, CampaignRecord.fromTag(campaign.toTag()));
        BattleRecord battle = new BattleRecord(UUID.randomUUID(), campaign.id(),
                ResourceLocation.parse(NWU), ResourceLocation.parse(ECL), BattleRecord.BattleStatus.ACTIVE,
                Level.OVERWORLD, new BlockPos(2, 64, 2), 32, List.of(formation.id()), null, 1L, 2L, 0L,
                "", "battle");
        assertEquals(battle, BattleRecord.fromTag(battle.toTag()));
        FactionDoctrineRecord doctrine = new FactionDoctrineRecord(UUID.randomUUID(),
                ResourceLocation.parse(NWU), FactionDoctrineRecord.Doctrine.BALANCED, 5L, "doctrine");
        assertEquals(doctrine, FactionDoctrineRecord.fromTag(doctrine.toTag()));
    }

    @Test
    void schema26MigratesAdditivelyTo27WithEmptyWarfareStores() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "Migrate", "newfrontiers:north_american",
                NWU, Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.TOWN, 1, 0L);
        data.add(town);
        CompoundTag tag = data.save(new CompoundTag(), null);
        tag.putInt("schemaVersion", 26);
        tag.remove("factionRelations");
        tag.remove("wars");
        tag.remove("militaryFormations");
        tag.remove("campaigns");
        tag.remove("battles");
        tag.remove("factionDoctrines");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(tag, null);
        assertEquals(28, loaded.schemaVersion());
        assertTrue(loaded.factionRelations().isEmpty());
        assertTrue(loaded.wars().isEmpty());
        assertTrue(loaded.militaryFormations().isEmpty());
        assertTrue(loaded.campaigns().isEmpty());
        assertTrue(loaded.battles().isEmpty());
        assertTrue(loaded.factionDoctrines().isEmpty());
        assertTrue(loaded.get(town.id()).isPresent());
        assertEquals(28, loaded.save(new CompoundTag(), null).getInt("schemaVersion"));
    }

    @Test
    void warAndCampaignStateRejectMalformedIdentity() {
        assertThrows(SettlementDataException.class,
                () -> WarRecord.fromTag(new CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> CampaignRecord.fromTag(new CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> BattleRecord.fromTag(new CompoundTag()));
    }

    @Test
    void duplicateAdminWarDeclarationIsRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(UUID.randomUUID(), "A", "newfrontiers:north_american", NWU,
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 1L));
        data.add(new SettlementRecord(UUID.randomUUID(), "B", "newfrontiers:chinese", ECL,
                Level.OVERWORLD, new BlockPos(60, 64, 0), SettlementStage.CAMP, 1, 1L));
        FactionWarfareService service = new FactionWarfareService(data, null, null).withClock(() -> 10L);
        service.declareWarAdmin(ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                WarRecord.WarCause.ADMINISTRATIVE, 10L);
        assertEquals(1, data.wars().size());
        assertEquals(1, data.campaigns().size());
        assertThrows(SettlementDataException.class, () -> service.declareWarAdmin(
                ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                WarRecord.WarCause.ADMINISTRATIVE, 11L));
        assertEquals(1, data.wars().size(), "duplicate admin war must not create a second active war");
    }

    @Test
    void sharedConflictPreservationDetectsOtherActiveWar() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        data.addWar(new WarRecord(a, ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                WarRecord.WarCause.ADMINISTRATIVE, WarRecord.WarStatus.ACTIVE, 1L, 1L, List.of(), "", 0L, ""));
        data.addWar(new WarRecord(b, ResourceLocation.parse(ECL), ResourceLocation.parse(NWU),
                WarRecord.WarCause.RETALIATION, WarRecord.WarStatus.ACTIVE, 1L, 1L, List.of(), "", 0L, ""));
        data.addWar(new WarRecord(c, ResourceLocation.parse(NWU), ResourceLocation.parse(ECL),
                WarRecord.WarCause.OTHER, WarRecord.WarStatus.ENDED, 1L, 1L, List.of(), "PEACE", 2L, ""));
        FactionWarfareService service = new FactionWarfareService(data, null, null);
        assertTrue(service.hasOtherActiveWar(ResourceLocation.parse(NWU), ResourceLocation.parse(ECL), a),
                "second active war keeps shared diplomatic conflict open");
        assertTrue(service.hasOtherActiveWar(ResourceLocation.parse(NWU), ResourceLocation.parse(ECL), b));
        data.updateWar(new WarRecord(b, ResourceLocation.parse(ECL), ResourceLocation.parse(NWU),
                WarRecord.WarCause.RETALIATION, WarRecord.WarStatus.CEASEFIRE, 1L, 2L, List.of(), "", 0L, ""));
        assertFalse(service.hasOtherActiveWar(ResourceLocation.parse(NWU), ResourceLocation.parse(ECL), a),
                "ceasefire and ended wars no longer hold the conflict open");
    }

    @Test
    void battleEvidenceRequiresAttributedCrossFactionCombat() {
        String a = NWU;
        String b = ECL;
        FactionEngagementRecord crossAttack = new FactionEngagementRecord(UUID.randomUUID(), "NPC_ATTACK",
                UUID.randomUUID(), a, UUID.randomUUID(), b, 4.0, "newfrontiers:npc", "melee", 10L);
        FactionEngagementRecord crossKill = new FactionEngagementRecord(UUID.randomUUID(), "KILL",
                UUID.randomUUID(), b, UUID.randomUUID(), a, 0.0, "newfrontiers:npc", "melee", 11L);
        FactionEngagementRecord unattributedArrow = new FactionEngagementRecord(UUID.randomUUID(), "DEATH",
                null, "", UUID.randomUUID(), a, 0.0, "minecraft:arrow", "arrow", 12L);
        FactionEngagementRecord ammo = new FactionEngagementRecord(UUID.randomUUID(), "AMMO_CONSUMED",
                null, "", null, "", 1.0, "superbwarfare:ammunition", "ammo", 13L);
        FactionEngagementRecord sameFaction = new FactionEngagementRecord(UUID.randomUUID(), "NPC_ATTACK",
                UUID.randomUUID(), a, UUID.randomUUID(), a, 4.0, "newfrontiers:npc", "friendly", 14L);
        assertTrue(FactionWarfareService.isAttributedCrossFactionCombat(crossAttack, a, b));
        assertTrue(FactionWarfareService.isAttributedCrossFactionCombat(crossKill, a, b));
        assertFalse(FactionWarfareService.isAttributedCrossFactionCombat(unattributedArrow, a, b));
        assertFalse(FactionWarfareService.isAttributedCrossFactionCombat(ammo, a, b));
        assertFalse(FactionWarfareService.isAttributedCrossFactionCombat(sameFaction, a, b));
    }
}
