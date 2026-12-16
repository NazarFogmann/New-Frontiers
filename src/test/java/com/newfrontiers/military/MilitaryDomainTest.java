// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class MilitaryDomainTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final ItemResource bread = ItemResource.parse("minecraft:bread");
    private final FakeAdapter adapter = new FakeAdapter();
    private final MilitaryService service = new MilitaryService(data, null, adapter, null);

    private static final class FakeAdapter implements SuperbWarfareAdapter {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public List<String> autoAimTowerTypes() {
            return List.of();
        }

        @Override
        public Optional<AssetSnapshot> spawnAutoAimTower(net.minecraft.server.level.ServerLevel level,
                BlockPos pos, UUID ownerPlayerId, String preferredType) {
            return Optional.empty();
        }

        @Override
        public Optional<AssetSnapshot> inspect(net.minecraft.server.level.ServerLevel level, UUID entityId) {
            return Optional.empty();
        }

        @Override
        public Optional<AssetSnapshot> inspectEntity(net.minecraft.world.entity.Entity entity) {
            return Optional.empty();
        }

        @Override
        public boolean isSuperbWarfareEntity(net.minecraft.world.entity.Entity entity) {
            return false;
        }
    }

    private UUID settlement(String name, String bloc, int x, long breadStock) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, Level.OVERWORLD,
                new BlockPos(x, 64, 0), SettlementStage.VILLAGE, 20, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (breadStock > 0) {
            economy.ledger().add(bread, breadStock);
        }
        data.updateEconomy(economy);
        return id;
    }

    @Test
    void organizationsAreOwnedByOneSettlementAndUniqueByName() throws Exception {
        UUID settlement = settlement("Alpha", "newfrontiers:new_world_union", 0, 0);
        MilitaryOrganization org = service.createOrganization(settlement, "First Militia", "GARRISON");
        assertEquals(settlement, org.settlementId());
        assertEquals("newfrontiers:new_world_union", org.blocId());
        assertEquals("ACTIVE", org.status());
        assertThrows(SettlementDataException.class,
                () -> service.createOrganization(settlement, "first militia", "GARRISON"));
        UUID other = settlement("Beta", "newfrontiers:european_colonial_league", 100, 0);
        MilitaryOrganization second = service.createOrganization(other, "First Militia", "GARRISON");
        assertEquals(other, second.settlementId());
    }

    @Test
    void defenseMissionReservesExistingStockAndCancelReleasesIt() throws Exception {
        UUID settlement = settlement("Supply", "newfrontiers:new_world_union", 0, 10);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        MilitaryMission mission = service.createDefenseMission(org.id(), new BlockPos(0, 64, 0), 32,
                bread, 4);
        assertEquals(MilitaryMissionStatus.READY, mission.status());
        assertTrue(mission.suppliesReserved());
        assertFalse(mission.suppliesConsumed());
        assertEquals(10L, data.ensureEconomy(settlement).ledger().balance(bread));
        assertEquals(4L, data.ensureEconomy(settlement).ledger().reserved(bread));
        assertEquals(6L, data.ensureEconomy(settlement).ledger().available(bread));

        MilitaryMission cancelled = service.cancelMission(mission.id());
        assertEquals(MilitaryMissionStatus.CANCELLED, cancelled.status());
        assertEquals(0L, data.ensureEconomy(settlement).ledger().reserved(bread));
        assertEquals(10L, data.ensureEconomy(settlement).ledger().available(bread));
        assertThrows(SettlementDataException.class, () -> service.cancelMission(mission.id()));
    }

    @Test
    void insufficientSuppliesBlockDispatchUntilStockExists() throws Exception {
        UUID settlement = settlement("Poor", "newfrontiers:new_world_union", 0, 2);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        MilitaryMission mission = service.createDefenseMission(org.id(), new BlockPos(0, 64, 0), 32,
                bread, 5);
        assertEquals(MilitaryMissionStatus.WAITING_FOR_SUPPLIES, mission.status());
        assertFalse(mission.suppliesReserved());
        assertTrue(mission.message().contains("insufficient available stock"));
        assertThrows(SettlementDataException.class, () -> service.dispatchMission(mission.id()));

        SettlementEconomy economy = data.ensureEconomy(settlement);
        economy.ledger().add(bread, 5L);
        data.updateEconomy(economy);
        MilitaryMission ready = service.tryReserveSupplies(mission.id());
        assertEquals(MilitaryMissionStatus.READY, ready.status());
        assertEquals(5L, data.ensureEconomy(settlement).ledger().reserved(bread));
        // a second reserve call is a no-op on a READY mission
        MilitaryMission again = service.tryReserveSupplies(mission.id());
        assertEquals(MilitaryMissionStatus.READY, again.status());
        assertEquals(5L, data.ensureEconomy(settlement).ledger().reserved(bread));
    }

    @Test
    void missionTransitionsAreExplicitAndTerminalMissionsCannotChange() throws Exception {
        UUID settlement = settlement("States", "newfrontiers:new_world_union", 0, 10);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        MilitaryMission mission = service.createDefenseMission(org.id(), new BlockPos(0, 64, 0), 32,
                bread, 1);
        assertTrue(MilitaryMissionStatus.READY.canTransitionTo(MilitaryMissionStatus.DISPATCHED));
        assertFalse(MilitaryMissionStatus.READY.canTransitionTo(MilitaryMissionStatus.COMPLETED));
        assertTrue(MilitaryMissionStatus.DISPATCHED.canTransitionTo(MilitaryMissionStatus.ACTIVE));
        assertTrue(MilitaryMissionStatus.ACTIVE.canTransitionTo(MilitaryMissionStatus.COMPLETED));
        assertFalse(MilitaryMissionStatus.COMPLETED.canTransitionTo(MilitaryMissionStatus.ACTIVE));
        assertFalse(MilitaryMissionStatus.ACTIVE.isTerminal());
        assertTrue(MilitaryMissionStatus.FAILED.isTerminal());

        MilitaryMission cancelled = service.cancelMission(mission.id());
        assertThrows(IllegalStateException.class,
                () -> cancelled.transition(MilitaryMissionStatus.READY, 1L, "illegal"));
    }

    @Test
    void strikePlansRequireAnActiveDiplomaticConflictBetweenDifferentBlocs() throws Exception {
        UUID a = settlement("A", "newfrontiers:new_world_union", 0, 10);
        UUID b = settlement("B", "newfrontiers:new_world_union", 100, 10);
        UUID c = settlement("C", "newfrontiers:european_colonial_league", 200, 10);
        MilitaryOrganization org = service.createOrganization(a, "Militia", "GARRISON");
        assertThrows(SettlementDataException.class,
                () -> service.createStrikePlan(org.id(), a, bread, 1));
        assertThrows(SettlementDataException.class,
                () -> service.createStrikePlan(org.id(), b, bread, 1));
        SettlementDataException noConflict = assertThrows(SettlementDataException.class,
                () -> service.createStrikePlan(org.id(), c, bread, 1));
        assertTrue(noConflict.getMessage().contains("no active diplomatic conflict"));

        data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.TERRITORIAL_DISPUTE,
                ConflictStatus.ACTIVE, ResourceLocation.parse("newfrontiers:new_world_union"),
                Set.of(ResourceLocation.parse("newfrontiers:new_world_union"),
                        ResourceLocation.parse("newfrontiers:european_colonial_league")),
                0L, 0L, 0L, "test conflict"));
        MilitaryMission plan = service.createStrikePlan(org.id(), c, bread, 2);
        assertEquals("STRIKE", plan.type());
        assertEquals(MilitaryMissionStatus.READY, plan.status());
        assertEquals(2L, data.ensureEconomy(a).ledger().reserved(bread));
        // offensive execution is not implemented: dispatch refuses and leaves the reservation for cancel
        assertThrows(SettlementDataException.class, () -> service.dispatchMission(plan.id()));
        assertEquals(2L, data.ensureEconomy(a).ledger().reserved(bread));
        service.cancelMission(plan.id());
        assertEquals(0L, data.ensureEconomy(a).ledger().reserved(bread));
    }

    @Test
    void unloadedThreatIsUnknownNotSafe() throws Exception {
        UUID settlement = settlement("Far", "newfrontiers:new_world_union", 0, 0);
        MilitaryService.ThreatAssessment assessment = service.assessThreat(settlement, 48);
        assertEquals(MilitaryService.ThreatStatus.UNKNOWN_UNLOADED, assessment.status());
        assertTrue(assessment.message().contains("not assumed safe"));
    }

    @Test
    void recordsSerializeAndMalformedRecordsAreRejected() throws Exception {
        UUID settlement = settlement("Persist", "newfrontiers:new_world_union", 0, 10);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        assertEquals(org, MilitaryOrganization.fromTag(org.toTag()));
        MilitaryMission mission = service.createDefenseMission(org.id(), new BlockPos(0, 64, 0), 32,
                bread, 2);
        MilitaryMission restored = MilitaryMission.fromTag(mission.toTag());
        assertEquals(mission.id(), restored.id());
        assertEquals(mission.supplies(), restored.supplies());
        assertEquals(mission.status(), restored.status());
        MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), org.id(), settlement, UUID.randomUUID(),
                "superbwarfare:hpj_11", Level.OVERWORLD, new BlockPos(0, 64, 0), MilitaryAssetStatus.UNLOADED,
                100f, 350f, 5000, UUID.randomUUID(), 1L, 2L, 2L, "unloaded");
        assertEquals(asset, MilitaryAsset.fromTag(asset.toTag()));
        assertThrows(SettlementDataException.class,
                () -> MilitaryOrganization.fromTag(new net.minecraft.nbt.CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> MilitaryMission.fromTag(new net.minecraft.nbt.CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> MilitaryAsset.fromTag(new net.minecraft.nbt.CompoundTag()));
    }

    @Test
    void engagementHistoryIsBounded() throws Exception {
        UUID settlement = settlement("Logs", "newfrontiers:new_world_union", 0, 0);
        for (int i = 0; i < NewFrontiersWorldData.MAX_MILITARY_ENGAGEMENTS + 40; i++) {
            data.addMilitaryEngagement(new EngagementRecord(UUID.randomUUID(), null, null, settlement,
                    "KILL", null, UUID.randomUUID(), i, "test"));
        }
        assertEquals(NewFrontiersWorldData.MAX_MILITARY_ENGAGEMENTS, data.militaryEngagements().size());
        assertEquals(40L, data.militaryEngagements().get(0).gameTime());
    }

    @Test
    void engagementsOnlyCountForAssetsObservedInTheMission() throws Exception {
        UUID settlement = settlement("Combat", "newfrontiers:new_world_union", 0, 0);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        UUID assetEntity = UUID.randomUUID();
        UUID hostile = UUID.randomUUID();
        MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), org.id(), settlement, assetEntity,
                "superbwarfare:hpj_11", Level.OVERWORLD, new BlockPos(0, 64, 0), MilitaryAssetStatus.ACTIVE,
                350f, 350f, 5000000, UUID.randomUUID(), 0L, 0L, 0L, "test");
        data.addMilitaryAsset(asset);
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), org.id(), settlement, "DEFENSE",
                Level.OVERWORLD, new BlockPos(0, 64, 0), 32, null, java.util.Map.of(), false, false,
                MilitaryMissionStatus.ACTIVE, List.of(hostile), 1, 0, 0, 0, 0L, 0L, 0L, 0L, "active");
        data.addMilitaryMission(mission);

        service.onProjectileHit(assetEntity, hostile, "superbwarfare:small_cannon_shell");
        service.onEntityDeath(hostile, assetEntity, UUID.randomUUID(), "superbwarfare:small_cannon_shell",
                "test");
        service.onEntityDeath(UUID.randomUUID(), UUID.randomUUID(), null, "none", "unrelated");
        MilitaryMission updated = data.militaryMission(mission.id()).orElseThrow();
        assertEquals(1, updated.hits());
        assertEquals(1, updated.kills());
        // Replaying the same death is recorded as another observed event only if the game posts it;
        // the service never synthesizes events on its own.
        assertEquals(2, data.militaryEngagements().size());
    }

    @Test
    void ownerAttributedProjectileKillRequiresTheConfiguredWeaponProjectile() throws Exception {
        UUID settlement = settlement("Owned", "newfrontiers:new_world_union", 0, 0);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        UUID owner = UUID.randomUUID();
        UUID hostile = UUID.randomUUID();
        MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), org.id(), settlement, UUID.randomUUID(),
                "superbwarfare:hpj_11", Level.OVERWORLD, new BlockPos(0, 64, 0), MilitaryAssetStatus.ACTIVE,
                350f, 350f, 5000000, owner, 0L, 0L, 0L,
                "observed alive; damage=32.0 ammoCost=1 projectile=superbwarfare:small_cannon_shell");
        data.addMilitaryAsset(asset);
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), org.id(), settlement, "DEFENSE",
                Level.OVERWORLD, new BlockPos(0, 64, 0), 32, null, java.util.Map.of(), false, false,
                MilitaryMissionStatus.ACTIVE, List.of(hostile), 1, 0, 0, 0, 0L, 0L, 0L, 0L, "active");
        data.addMilitaryMission(mission);

        service.onProjectileHit(owner, hostile, "superbwarfare:small_cannon_shell");
        MilitaryMission afterHit = data.militaryMission(mission.id()).orElseThrow();
        assertEquals(1, afterHit.hits());

        // A different Superb Warfare projectile from the same owner player is not attributed.
        service.onProjectileHit(owner, hostile, "superbwarfare:other_shell");
        assertEquals(1, data.militaryMission(mission.id()).orElseThrow().hits());

        // Death events from turrets carry the owner player as the killer plus the projectile type.
        service.onEntityDeath(hostile, owner, UUID.randomUUID(), "superbwarfare:small_cannon_shell",
                "projectile_hit");
        MilitaryMission afterKill = data.militaryMission(mission.id()).orElseThrow();
        assertEquals(1, afterKill.kills());
        assertEquals("KILL", data.militaryEngagements().stream()
                .filter(record -> record.type().equals("KILL")).findFirst().orElseThrow().type());
    }

    @Test
    void aHostileDyingFromAnotherCauseIsNotCountedAsACombatKill() throws Exception {
        UUID settlement = settlement("Fire", "newfrontiers:new_world_union", 0, 0);
        MilitaryOrganization org = service.createOrganization(settlement, "Militia", "GARRISON");
        UUID hostile = UUID.randomUUID();
        MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), org.id(), settlement, UUID.randomUUID(),
                "superbwarfare:hpj_11", Level.OVERWORLD, new BlockPos(0, 64, 0), MilitaryAssetStatus.ACTIVE,
                350f, 350f, 5000000, UUID.randomUUID(), 0L, 0L, 0L, "test");
        data.addMilitaryAsset(asset);
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), org.id(), settlement, "DEFENSE",
                Level.OVERWORLD, new BlockPos(0, 64, 0), 32, null, java.util.Map.of(), false, false,
                MilitaryMissionStatus.ACTIVE, List.of(hostile), 1, 0, 0, 0, 0L, 0L, 0L, 0L, "active");
        data.addMilitaryMission(mission);
        service.onEntityDeath(hostile, null, null, "none", "onFire");
        MilitaryMission updated = data.militaryMission(mission.id()).orElseThrow();
        assertEquals(0, updated.kills());
        assertEquals("HOSTILE_DIED_OTHER_CAUSE", data.militaryEngagements().get(0).type());
        assertTrue(data.militaryEngagements().get(0).detail().contains("onFire"));
    }
}
