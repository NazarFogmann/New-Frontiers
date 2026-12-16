// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.NewFrontiers;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** GameTests for the Phase 10 military domain against a real server level. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class MilitaryGameTests {
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");

    private MilitaryGameTests() {
    }

    /** Non-Superb Warfare test adapter that observes real loaded entities through the level. */
    private static final class TestAdapter implements SuperbWarfareAdapter {
        @Override
        public boolean available() {
            return true;
        }

        @Override
        public List<String> autoAimTowerTypes() {
            return List.of();
        }

        @Override
        public Optional<AssetSnapshot> spawnAutoAimTower(ServerLevel level, BlockPos pos,
                UUID ownerPlayerId, String preferredType) {
            return Optional.empty();
        }

        @Override
        public Optional<AssetSnapshot> inspect(ServerLevel level, UUID entityId) {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !entity.isAlive()) {
                return Optional.empty();
            }
            return inspectEntity(entity);
        }

        @Override
        public Optional<AssetSnapshot> inspectEntity(Entity entity) {
            try {
                String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
                float health = entity instanceof net.minecraft.world.entity.LivingEntity living
                        ? living.getHealth() : 1.0f;
                return Optional.of(new AssetSnapshot(entity.getUUID(), typeId, entity.blockPosition(),
                        health, 20.0f, 0, 0, false, false,
                        entity.getFirstPassenger() != null, null, "test"));
            } catch (Throwable e) {
                return Optional.empty();
            }
        }

        @Override
        public boolean isSuperbWarfareEntity(Entity entity) {
            return false;
        }
    }

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc, BlockPos center,
            long bread) throws Exception {
        return settlement(data, name, bloc, center, bread,
                net.minecraft.world.level.Level.OVERWORLD);
    }

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc, BlockPos center,
            long bread, net.minecraft.resources.ResourceKey<Level> dimension) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, dimension,
                center, SettlementStage.VILLAGE, 20, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (bread > 0) {
            economy.ledger().add(BREAD, bread);
        }
        data.updateEconomy(economy);
        return id;
    }

    private static Entity spawn(ServerLevel level, EntityType<?> type, BlockPos pos) {
        Entity entity = type.create(level);
        if (entity == null) {
            return null;
        }
        entity.moveTo(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 0.0f, 0.0f);
        level.addFreshEntity(entity);
        return entity;
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void militaryOrganizationSupplyMissionAndAssetLifecycle(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(1, 1, 1));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlement = settlement(data, "Fort", "newfrontiers:new_world_union", center, 10, level.dimension());
        MilitaryService service = new MilitaryService(data, level.getServer(), new TestAdapter(), null);

        MilitaryOrganization org = service.createOrganization(settlement, "Fort Militia", "GARRISON");
        if (!org.settlementId().equals(settlement)) {
            helper.fail("organization ownership mismatch");
            return;
        }

        MilitaryMission mission = service.createDefenseMission(org.id(), center, 16, BREAD, 4);
        if (mission.status() != MilitaryMissionStatus.READY
                || data.ensureEconomy(settlement).ledger().reserved(BREAD) != 4L) {
            helper.fail("supply reservation failed: " + mission.status() + " " + mission.message());
            return;
        }
        service.cancelMission(mission.id());
        if (data.ensureEconomy(settlement).ledger().reserved(BREAD) != 0L) {
            helper.fail("cancel did not release the reservation");
            return;
        }

        Entity unit = spawn(level, EntityType.ARMOR_STAND, center);
        if (unit == null) {
            helper.fail("could not spawn test entity");
            return;
        }
        MilitaryAsset asset = service.associateEntity(org.id(), unit.getUUID());
        if (asset.status() != MilitaryAssetStatus.ACTIVE) {
            helper.fail("associated entity was not observed ACTIVE");
            return;
        }

        MilitaryMission defence = service.createDefenseMission(org.id(), center, 16, BREAD, 1);
        MilitaryMission active = service.dispatchMission(defence.id());
        if (active.status() != MilitaryMissionStatus.ACTIVE || !active.suppliesConsumed()) {
            helper.fail("dispatch did not activate the mission: " + active.status());
            return;
        }
        if (data.ensureEconomy(settlement).ledger().balance(BREAD) != 9L
                || data.ensureEconomy(settlement).ledger().reserved(BREAD) != 0L) {
            helper.fail("dispatch did not consume the reserved supply");
            return;
        }
        MilitaryMission cancelled = service.cancelMission(defence.id());
        if (data.ensureEconomy(settlement).ledger().balance(BREAD) != 9L) {
            helper.fail("cancel refunded already consumed supplies");
            return;
        }
        if (cancelled.status() != MilitaryMissionStatus.CANCELLED) {
            helper.fail("mission did not become CANCELLED");
            return;
        }

        unit.discard();
        service.reconcileAssets(level.getGameTime());
        MilitaryAsset dead = data.militaryAsset(asset.id()).orElseThrow();
        if (dead.status() != MilitaryAssetStatus.DEAD) {
            helper.fail("entity absent from a loaded chunk was not marked DEAD: " + dead.status());
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void militaryUnloadedIsNotDeadAndThreatIsObserved(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(1, 1, 1));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID local = settlement(data, "Local", "newfrontiers:new_world_union", center, 0, level.dimension());
        UUID far = settlement(data, "Far", "newfrontiers:new_world_union",
                new BlockPos(1_000_000, 64, 1_000_000), 0, level.dimension());
        MilitaryService service = new MilitaryService(data, level.getServer(), new TestAdapter(), null);

        MilitaryService.ThreatAssessment unloaded = service.assessThreat(far, 32);
        if (unloaded.status() != MilitaryService.ThreatStatus.UNKNOWN_UNLOADED) {
            helper.fail("unloaded settlement threat was not UNKNOWN_UNLOADED: " + unloaded.status());
            return;
        }
        MilitaryService.ThreatAssessment clear = service.assessThreat(local, 24);
        if (clear.status() != MilitaryService.ThreatStatus.NO_CONFIRMED_THREAT) {
            helper.fail("empty loaded area was not NO_CONFIRMED_THREAT: " + clear.status());
            return;
        }
        Entity hostile = spawn(level, EntityType.ZOMBIE, center);
        if (hostile == null) {
            helper.fail("could not spawn hostile test entity");
            return;
        }
        MilitaryService.ThreatAssessment confirmed = service.assessThreat(local, 24);
        if (confirmed.status() != MilitaryService.ThreatStatus.CONFIRMED_HOSTILE_ENTITY
                || confirmed.hostileCount() < 1 || !confirmed.hostileIds().contains(hostile.getUUID())) {
            helper.fail("loaded hostile entity was not observed: " + confirmed.status() + " "
                    + confirmed.message());
            return;
        }
        hostile.discard();

        MilitaryOrganization org = service.createOrganization(local, "Local Guard", "GARRISON");
        Entity unit = spawn(level, EntityType.ARMOR_STAND, center);
        MilitaryAsset activeAsset = service.associateEntity(org.id(), unit.getUUID());
        MilitaryAsset farCopy = new MilitaryAsset(UUID.randomUUID(), org.id(), local, unit.getUUID(),
                activeAsset.entityTypeId(), level.dimension(), new BlockPos(1_000_000, 64, 1_000_000),
                MilitaryAssetStatus.ACTIVE, 20f, 20f, 0, null, 0L, 0L, 0L, "moved far away");
        data.addMilitaryAsset(farCopy);
        MilitaryAsset missingCopy = new MilitaryAsset(UUID.randomUUID(), org.id(), local, UUID.randomUUID(),
                "minecraft:armor_stand", level.dimension(), center, MilitaryAssetStatus.ACTIVE, 20f, 20f, 0,
                null, 0L, 0L, 0L, "never observed");
        data.addMilitaryAsset(missingCopy);
        service.reconcileAssets(level.getGameTime());
        if (data.militaryAsset(farCopy.id()).orElseThrow().status() != MilitaryAssetStatus.UNLOADED) {
            helper.fail("unloaded asset was not UNLOADED (never dead)");
            return;
        }
        if (data.militaryAsset(missingCopy.id()).orElseThrow().status() != MilitaryAssetStatus.DEAD) {
            helper.fail("absent entity in a loaded chunk was not DEAD");
            return;
        }
        unit.discard();
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void militaryDiplomacyAndInsufficientSupplyGates(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(1, 1, 1));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID own = settlement(data, "Own", "newfrontiers:new_world_union", center, 2, level.dimension());
        UUID other = settlement(data, "Other", "newfrontiers:european_colonial_league",
                center.offset(20, 0, 0), 2, level.dimension());
        MilitaryService service = new MilitaryService(data, level.getServer(), new TestAdapter(), null);
        MilitaryOrganization org = service.createOrganization(own, "Guard", "GARRISON");

        MilitaryMission poor = service.createDefenseMission(org.id(), center, 16, BREAD, 5);
        if (poor.status() != MilitaryMissionStatus.WAITING_FOR_SUPPLIES) {
            helper.fail("insufficient supply mission was not WAITING_FOR_SUPPLIES");
            return;
        }
        try {
            service.dispatchMission(poor.id());
            helper.fail("mission with insufficient supplies was dispatched");
            return;
        } catch (SettlementDataException expected) {
            // correct
        }
        try {
            service.createStrikePlan(org.id(), other, BREAD, 1);
            helper.fail("strike plan without a diplomatic conflict was accepted");
            return;
        } catch (SettlementDataException expected) {
            if (!expected.getMessage().contains("diplomatic restrictions")) {
                helper.fail("unexpected rejection message: " + expected.getMessage());
                return;
            }
        }
        data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.TERRITORIAL_DISPUTE,
                ConflictStatus.ACTIVE, ResourceLocation.parse("newfrontiers:new_world_union"),
                Set.of(ResourceLocation.parse("newfrontiers:new_world_union"),
                        ResourceLocation.parse("newfrontiers:european_colonial_league")),
                0L, 0L, 0L, "gametest conflict"));
        MilitaryMission plan = service.createStrikePlan(org.id(), other, BREAD, 1);
        if (!"STRIKE".equals(plan.type()) || plan.status() != MilitaryMissionStatus.READY) {
            helper.fail("strike plan with active conflict was not planned: " + plan.status());
            return;
        }
        try {
            service.dispatchMission(plan.id());
            helper.fail("offensive strike execution should not be implemented");
            return;
        } catch (SettlementDataException expected) {
            // offensive execution is intentionally unavailable
        }
        service.cancelMission(poor.id());
        service.cancelMission(plan.id());
        if (data.ensureEconomy(own).ledger().reserved(BREAD) != 0L) {
            helper.fail("cancelled missions leaked reservations");
            return;
        }
        helper.succeed();
    }
}
