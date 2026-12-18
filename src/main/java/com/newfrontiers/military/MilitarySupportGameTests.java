// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Runtime GameTests for real Superb Warfare vehicle/mortar support, HQ supply and outposts. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class MilitarySupportGameTests {
    private static final String FACTION_A = "newfrontiers:new_world_union";
    private static final String FACTION_B = "newfrontiers:eastern_pact";
    private static final String MARKER_BLOCK = MilitarySupportService.HEADQUARTERS_MARKER_BLOCK;

    private MilitarySupportGameTests() {
    }

    private static ReflectiveSuperbWarfareAdapter adapter() {
        return new ReflectiveSuperbWarfareAdapter();
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, String faction,
            ServerLevel level, BlockPos center) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", faction, level.dimension(), center, SettlementStage.TOWN,
                1, 0L);
        data.add(record);
        data.ensureEconomy(record.id());
        return record;
    }

    private static MilitaryOrganization org(NewFrontiersWorldData data, SettlementRecord settlement,
            String name) throws Exception {
        MilitaryOrganization organization = new MilitaryOrganization(UUID.randomUUID(), settlement.id(),
                settlement.blocId(), name, "GARRISON", "ACTIVE", 0L, 0L, "gametest");
        data.addMilitaryOrganization(organization);
        return organization;
    }

    private static void preparePad(ServerLevel level, BlockPos center) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlockAndUpdate(center.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(center.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(center.offset(dx, 1, dz), Blocks.AIR.defaultBlockState());
            }
        }
    }

    private static void prepareHeadquartersPad(ServerLevel level, BlockPos area) {
        BlockPos target = area.offset(100, 0, 0);
        level.getChunkAt(target);
        // Test harness preload only so the real native mortar baseTick runs at the ~100-block
        // headquarters site; production service code never force-loads or forces chunks.
        level.setChunkForced(target.getX() >> 4, target.getZ() >> 4, true);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlockAndUpdate(target.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(target.offset(dx, 1, dz), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(target.offset(dx, 2, dz), Blocks.AIR.defaultBlockState());
            }
        }
    }

    private static void setNativeCondition(ServerLevel level, UUID entityId, float health, int energy)
            throws Exception {
        Entity entity = level.getEntity(entityId);
        if (entity == null) throw new IllegalStateException("missing vehicle entity " + entityId);
        entity.getClass().getMethod("setHealth", float.class).invoke(entity, health);
        entity.getClass().getMethod("setEnergy", int.class).invoke(entity, energy);
    }

    private static int nativeContainerCount(ServerLevel level, UUID entityId) throws Exception {
        Entity entity = level.getEntity(entityId);
        if (entity == null) return 0;
        return ((Integer) entity.getClass().getMethod("getContainerSize").invoke(entity));
    }

    private static ItemStack nativeSlot(ServerLevel level, UUID entityId, int slot) throws Exception {
        Entity entity = level.getEntity(entityId);
        if (entity == null) return ItemStack.EMPTY;
        return (ItemStack) entity.getClass().getMethod("getItem", int.class).invoke(entity, slot);
    }

    private static int countEntities(ServerLevel level, BlockPos center, double radius, String typeId) {
        return level.getEntitiesOfClass(Entity.class,
                new AABB(center).inflate(radius),
                e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(typeId)).size();
    }

    private static void removeHqMarkers(ServerLevel level, ForwardHeadquartersRecord hq) {
        for (BlockPos marker : hq.markers()) {
            if (level.isLoaded(marker)
                    && BuiltInRegistries.BLOCK.getKey(level.getBlockState(marker).getBlock()).toString()
                            .equals(hq.markerBlockId())) {
                level.setBlockAndUpdate(marker, Blocks.AIR.defaultBlockState());
            }
        }
    }

    private static MilitaryMission activeMission(NewFrontiersWorldData data, MilitaryOrganization org,
            SettlementRecord settlement, ServerLevel level, BlockPos area) throws Exception {
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), org.id(), settlement.id(),
                "DEFENSE", level.dimension(), area, 32, null, Map.of(), false, false,
                MilitaryMissionStatus.ACTIVE, List.of(), 0, 0, 0, 0, 0L, 0L, 0L, 0L,
                "gametest active battle");
        data.addMilitaryMission(mission);
        return mission;
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void realVehicleVirtualCrewPersistsAndRemovalResolvesCrew(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, center);
        SettlementRecord town = settlement(data, "GT Vehicle", FACTION_A, level, center);
        MilitaryOrganization org = org(data, town, "GT Vehicle Guard");
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        if (!service.metrics().superbWarfareAvailable()) {
            helper.fail("Superb Warfare adapter is unavailable in GameTest runtime");
            return;
        }
        MilitaryVehicleRecord vehicle = service.spawnVehicle(org.id(), "superbwarfare:lav_25", center);
        if (!"superbwarfare:lav_25".equals(vehicle.vehicleTypeId())
                || !"VEHICLE".equals(vehicle.kind()) || vehicle.seatCapacity() < 1
                || vehicle.supportedRoles().size() != vehicle.seatCapacity()) {
            helper.fail("unexpected real vehicle profile: " + vehicle);
            return;
        }
        MilitaryVehicleRecord crewed = service.assignVirtualCrew(vehicle.id(), vehicle.supportedRoles());
        if (crewed.crew().size() != vehicle.seatCapacity() || !data.npcs().isEmpty()) {
            helper.fail("virtual crew was not bound without NPCs: crew=" + crewed.crew()
                    + " npcs=" + data.npcs().size());
            return;
        }
        for (VirtualCrewMember member : crewed.crew()) {
            if (data.npc(member.id()).isPresent()) {
                helper.fail("virtual crew member became a persistent NPC: " + member.id());
                return;
            }
        }
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        MilitaryVehicleRecord persisted = loaded.militaryVehicle(vehicle.id()).orElse(null);
        if (persisted == null || !persisted.crew().equals(crewed.crew())
                || !persisted.entityId().equals(vehicle.entityId()) || !loaded.npcs().isEmpty()) {
            helper.fail("vehicle/virtual crew did not persist: " + persisted);
            return;
        }
        MilitarySupportService restarted = new MilitarySupportService(loaded, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        restarted.tick();
        MilitaryVehicleRecord observed = loaded.militaryVehicle(vehicle.id()).orElseThrow();
        if (observed.status() != MilitaryVehicleRecord.Status.ACTIVE
                || observed.crew().size() != crewed.crew().size()) {
            helper.fail("restart reconciliation lost crew or active status: " + observed);
            return;
        }
        Entity entity = level.getEntity(vehicle.entityId());
        if (entity == null) {
            helper.fail("real spawned vehicle entity missing");
            return;
        }
        entity.discard();
        restarted.tick();
        MilitaryVehicleRecord removed = loaded.militaryVehicle(vehicle.id()).orElseThrow();
        if (removed.status() != MilitaryVehicleRecord.Status.DEAD || !removed.crew().isEmpty()) {
            helper.fail("vehicle removal did not resolve virtual crew: " + removed);
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 280, required = true)
    public static void mortarHeadquartersReplenishesRealShellsFiresNativelyAndCleansUp(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, area);
        prepareHeadquartersPad(level, area);
        SettlementRecord town = settlement(data, "GT Mortar HQ", FACTION_A, level, area);
        MilitaryOrganization org = org(data, town, "GT Mortar Guard");
        MilitaryMission mission = activeMission(data, org, town, level, area);
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        ForwardHeadquartersRecord hq = service.ensureForwardHeadquarters(mission.id());
        if (hq.position().getX() != area.getX() + 100 || hq.position().getZ() != area.getZ()
                || hq.markers().size() != 8 || hq.status() != ForwardHeadquartersRecord.Status.ACTIVE) {
            helper.fail("forward headquarters was not placed at ~100 blocks: " + hq);
            return;
        }
        if (!service.ensureForwardHeadquarters(mission.id()).id().equals(hq.id())
                || data.forwardHeadquarters().size() != 1) {
            helper.fail("duplicate forward headquarters was created for one battle");
            return;
        }
        SlotAndCleanup holder = new SlotAndCleanup(hq);
        try {
            Block markerBlock = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(MARKER_BLOCK))
                    .orElseThrow();
            for (BlockPos marker : hq.markers()) {
                if (!level.getBlockState(marker).is(markerBlock)) {
                    helper.fail("SW sandbag HQ marker missing at " + marker.toShortString());
                    return;
                }
            }
            MilitaryVehicleRecord mortar = service.spawnVehicle(org.id(), "superbwarfare:mortar", area);
            if (!"MORTAR".equals(mortar.kind()) || !"superbwarfare:mortar".equals(mortar.vehicleTypeId())
                    || mortar.seatCapacity() != 1 || !mortar.supportedRoles().equals(List.of("GUNNER"))) {
                helper.fail("actual SW mortar profile mismatch: " + mortar);
                return;
            }
            if (countEntities(level, area, 8, "superbwarfare:mortar") != 1 || !data.npcs().isEmpty()
                    || countEntities(level, area, 8, "newfrontiers:npc") != 0) {
                helper.fail("mortar integration spawned an unnecessary visible operator NPC");
                return;
            }
            MilitaryVehicleRecord crewed = service.assignVirtualCrew(mortar.id(), List.of("GUNNER"));
            if (crewed.crew().size() != 1 || !data.npc(crewed.crew().getFirst().id()).isEmpty()
                    || !data.npcs().isEmpty()) {
                helper.fail("mortar virtual crew incorrectly created NPC state");
                return;
            }
            CompoundTag persisted = data.save(new CompoundTag(), null);
            NewFrontiersWorldData loaded = NewFrontiersWorldData.load(persisted, null);
            if (loaded.militaryVehicle(mortar.id()).isEmpty()
                    || loaded.militaryVehicle(mortar.id()).orElseThrow().crew().size() != 1
                    || loaded.forwardHeadquartersRecord(hq.id()).isEmpty()) {
                helper.fail("mortar/crew/headquarters state did not persist");
                return;
            }
            try {
                service.stockForwardHeadquarters(hq.id(), "superbwarfare:lav_25", 1);
                helper.fail("non-ammunition SW vehicle item was accepted as HQ ammunition");
                return;
            } catch (Exception expected) {
                // expected compatibility rejection
            }
            try {
                service.stockForwardHeadquarters(hq.id(), "minecraft:dirt", 1);
                helper.fail("arbitrary non-SW item was accepted as HQ ammunition");
                return;
            } catch (Exception expected) {
                // expected compatibility rejection
            }
            final ForwardHeadquartersRecord stockedHq = service.stockForwardHeadquarters(hq.id(),
                    "superbwarfare:mortar_shell", 1);
            holder.hq = stockedHq;
            if (!stockedHq.ammunition().equals(Map.of("superbwarfare:mortar_shell", 1))) {
                helper.fail("verified SW mortar ammunition was not stocked: " + stockedHq.ammunition());
                return;
            }
            Entity mortarEntity = level.getEntity(mortar.entityId());
            if (mortarEntity == null) {
                helper.fail("real mortar entity was not spawned");
                return;
            }
            BlockPos hqCenter = stockedHq.position();
            mortarEntity.moveTo(hqCenter.getX() + 0.5, hqCenter.getY(), hqCenter.getZ() + 0.5, 0f, 0f);
            service.tick();
            MilitaryVehicleRecord replenished = data.militaryVehicle(mortar.id()).orElseThrow();
            ItemStack slot0 = nativeSlot(level, mortar.entityId(), 0);
            if (replenished.ammoCount() != 1 || slot0.isEmpty()
                    || !BuiltInRegistries.ITEM.getKey(slot0.getItem()).toString()
                            .equals("superbwarfare:mortar_shell") || slot0.getCount() != 1
                    || !data.forwardHeadquartersRecord(stockedHq.id()).orElseThrow().exhausted()
                    || data.militarySupplyReceipts().size() != 1) {
                helper.fail("real mortar shell replenishment/accounting mismatch: ammo="
                        + replenished.ammoCount() + " slot=" + slot0 + " hq="
                        + data.forwardHeadquartersRecord(stockedHq.id()).orElseThrow().ammunition()
                        + " receipts=" + data.militarySupplyReceipts().size());
                return;
            }
            service.tick();
            if (data.militarySupplyReceipts().size() != 1
                    || data.militaryVehicle(mortar.id()).orElseThrow().ammoCount() != 1) {
                helper.fail("repeated HQ tick duplicated replenishment or receipt");
                return;
            }
            if (service.requestReplenishment(stockedHq.id(), mortar.id()) != 0
                    || data.militarySupplyReceipts().size() != 1) {
                helper.fail("full mortar consumed duplicate HQ supply on repeated request");
                return;
            }
            SuperbWarfareAdapter.FireResult fire = service.fireMortar(mortar.id(), hqCenter.offset(0, 0, 30));
            if (!fire.fired()) {
                helper.fail("native mortar firing integration rejected valid shot: " + fire);
                return;
            }
            helper.runAfterDelay(24, () -> {
                try {
                    ItemStack afterFire = nativeSlot(level, mortar.entityId(), 0);
                    if (!afterFire.isEmpty()) {
                        helper.fail("native mortar shell was not consumed by firing: " + afterFire);
                        return;
                    }
                    if (countEntities(level, hqCenter, 64, "superbwarfare:mortar_shell") < 1) {
                        helper.fail("native mortar firing did not spawn real superbwarfare:mortar_shell");
                        return;
                    }
                    service.tick();
                    MilitaryVehicleRecord empty = data.militaryVehicle(mortar.id()).orElseThrow();
                    if (empty.ammoCount() != 0 || !nativeSlot(level, mortar.entityId(), 0).isEmpty()
                            || !data.forwardHeadquartersRecord(stockedHq.id()).orElseThrow().exhausted()
                            || data.militarySupplyReceipts().size() != 1
                            || service.requestReplenishment(stockedHq.id(), mortar.id()) != 0) {
                        helper.fail("exhausted HQ replenished without stock or duplicated supply: " + empty);
                        return;
                    }
                    data.updateMilitaryMission(mission.transition(MilitaryMissionStatus.COMPLETED,
                            level.getGameTime(), "battle ended"));
                    service.tick();
                    if (data.forwardHeadquartersRecord(stockedHq.id()).isPresent()) {
                        helper.fail("battle end did not remove forward headquarters record");
                        return;
                    }
                    for (BlockPos marker : stockedHq.markers()) {
                        if (!level.getBlockState(marker).isAir()) {
                            helper.fail("battle end did not clean SW sandbag HQ marker at "
                                    + marker.toShortString());
                            return;
                        }
                    }
                    for (Entity shell : level.getEntitiesOfClass(Entity.class, new AABB(hqCenter).inflate(64),
                            e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString()
                                    .equals("superbwarfare:mortar_shell"))) {
                        shell.discard();
                    }
                    helper.succeed();
                } catch (Exception e) {
                    helper.fail("mortar runtime verification failed: " + e);
                }
            });
        } catch (Exception e) {
            removeHqMarkers(level, holder.hq);
            throw e;
        }
    }

    private static final class SlotAndCleanup {
        ForwardHeadquartersRecord hq;

        SlotAndCleanup(ForwardHeadquartersRecord hq) {
            this.hq = hq;
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 160, required = true)
    public static void outpostMaintenanceFriendlyEnemyDurationRestartLeavingAndDestruction(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        BlockPos away = area.offset(20, 0, 0);
        preparePad(level, area);
        preparePad(level, away);
        SettlementRecord townA = settlement(data, "GT Outpost A", FACTION_A, level, area);
        SettlementRecord townB = settlement(data, "GT Outpost B", FACTION_B, level, area.offset(100, 0, 0));
        MilitaryOrganization orgA = org(data, townA, "GT Guard A");
        MilitaryOrganization orgB = org(data, townB, "GT Guard B");
        AtomicLong clock = new AtomicLong(1000L);
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(clock::get);
        MilitaryVehicleRecord vehicle = service.spawnVehicle(orgA.id(), "superbwarfare:lav_25", area);
        MilitaryVehicleRecord crewed = service.assignVirtualCrew(vehicle.id(), List.of("DRIVER_GUNNER"));
        setNativeCondition(level, vehicle.entityId(), 100.0f, 1_000_000);
        MilitaryOutpostRecord friendly = service.registerOutpost(orgA.id(), area, 8);
        service.tick();
        MilitaryVehicleRecord started = data.militaryVehicle(vehicle.id()).orElseThrow();
        if (!friendly.id().equals(started.maintenanceOutpostId()) || started.maintenanceProgressTicks() != 0) {
            helper.fail("friendly outpost did not start persistence-backed maintenance: " + started);
            return;
        }
        clock.set(13_000L);
        service.tick();
        MilitaryVehicleRecord halfway = data.militaryVehicle(vehicle.id()).orElseThrow();
        SuperbWarfareAdapter.VehicleSnapshot halfwaySnapshot =
                adapter().inspectVehicle(level, vehicle.entityId()).orElseThrow();
        if (halfway.maintenanceProgressTicks() != 12_000 || halfwaySnapshot.health() < 190f
                || halfwaySnapshot.health() > 210f || halfwaySnapshot.energy() < 2_900_000
                || halfwaySnapshot.energy() > 3_100_000) {
            helper.fail("half-day maintenance progress/repair/fuel mismatch: " + halfway
                    + " snapshot=" + halfwaySnapshot);
            return;
        }
        CompoundTag savedMid = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loadedMid = NewFrontiersWorldData.load(savedMid, null);
        MilitarySupportService restartedMid = new MilitarySupportService(loadedMid, level.getServer(),
                adapter(), null).withClock(clock::get);
        clock.set(13_000L);
        restartedMid.tick();
        MilitaryVehicleRecord resumed = loadedMid.militaryVehicle(vehicle.id()).orElseThrow();
        if (resumed.maintenanceProgressTicks() != 12_000
                || !resumed.crew().equals(crewed.crew())) {
            helper.fail("restart during maintenance reset progress or crew: " + resumed);
            return;
        }
        clock.set(25_000L);
        restartedMid.tick();
        MilitaryVehicleRecord completed = loadedMid.militaryVehicle(vehicle.id()).orElseThrow();
        SuperbWarfareAdapter.VehicleSnapshot completedSnapshot =
                adapter().inspectVehicle(level, vehicle.entityId()).orElseThrow();
        if (completed.maintenanceProgressTicks() != MilitarySupportService.MAINTENANCE_DURATION_TICKS
                || completed.maintenanceOutpostId() != null
                || completed.maintenanceCompletedGameTime() != 25_000L
                || completedSnapshot.health() != completedSnapshot.maxHealth()
                || completedSnapshot.energy() != completedSnapshot.maxEnergy()) {
            helper.fail("one in-game day maintenance completion mismatch: " + completed
                    + " snapshot=" + completedSnapshot);
            return;
        }
        CompoundTag savedDone = loadedMid.save(new CompoundTag(), null);
        NewFrontiersWorldData loadedDone = NewFrontiersWorldData.load(savedDone, null);
        MilitarySupportService restartedDone = new MilitarySupportService(loadedDone, level.getServer(),
                adapter(), null).withClock(clock::get);
        clock.set(26_000L);
        restartedDone.tick();
        MilitaryVehicleRecord afterDone = loadedDone.militaryVehicle(vehicle.id()).orElseThrow();
        if (afterDone.maintenanceCompletedGameTime() != 25_000L
                || afterDone.maintenanceProgressTicks() != MilitarySupportService.MAINTENANCE_DURATION_TICKS) {
            helper.fail("completed maintenance duplicated/reset on restart: " + afterDone);
            return;
        }
        // Active combat blocks/reset maintenance even inside the friendly outpost.
        service.setVehicleConditionForDiagnostics(vehicle.id(), 200.0f, 2_000_000);
        MilitaryMission combat = activeMission(data, orgA, townA, level, area);
        clock.set(26_500L);
        service.tick();
        MilitaryVehicleRecord combatBlocked = data.militaryVehicle(vehicle.id()).orElseThrow();
        SuperbWarfareAdapter.VehicleSnapshot combatSnapshot =
                adapter().inspectVehicle(level, vehicle.entityId()).orElseThrow();
        if (combatBlocked.maintenanceOutpostId() != null
                || combatBlocked.maintenanceProgressTicks() != 0
                || combatSnapshot.health() > 200.1f || combatSnapshot.energy() > 2_000_000) {
            helper.fail("maintenance occurred during active combat: " + combatBlocked
                    + " snapshot=" + combatSnapshot);
            return;
        }
        data.updateMilitaryMission(combat.transition(MilitaryMissionStatus.CANCELLED,
                26_500L, "combat maintenance test done"));
        // Enemy outpost must not maintain a friendly vehicle.
        setNativeCondition(level, vehicle.entityId(), 200.0f, 2_000_000);
        MilitaryOutpostRecord enemy = service.reassignOutpost(friendly.id(), orgB.id());
        service.tick();
        MilitaryVehicleRecord afterEnemy = data.militaryVehicle(vehicle.id()).orElseThrow();
        SuperbWarfareAdapter.VehicleSnapshot enemySnapshot =
                adapter().inspectVehicle(level, vehicle.entityId()).orElseThrow();
        if (enemySnapshot.health() > 200.1f || enemySnapshot.energy() > 2_000_000
                || afterEnemy.maintenanceOutpostId() != null) {
            helper.fail("enemy outpost provided maintenance: " + afterEnemy + " snapshot=" + enemySnapshot);
            return;
        }
        // Friendly reassign starts progress; leaving the radius resets it.
        service.reassignOutpost(friendly.id(), orgA.id());
        clock.set(30_000L);
        service.tick();
        clock.set(30_500L);
        service.tick();
        MilitaryVehicleRecord inService = data.militaryVehicle(vehicle.id()).orElseThrow();
        if (inService.maintenanceProgressTicks() != 500
                || !friendly.id().equals(inService.maintenanceOutpostId())) {
            helper.fail("friendly outpost did not accumulate progress: " + inService);
            return;
        }
        Entity entity = level.getEntity(vehicle.entityId());
        entity.moveTo(away.getX() + 0.5, away.getY(), away.getZ() + 0.5, 0f, 0f);
        clock.set(31_000L);
        service.tick();
        MilitaryVehicleRecord left = data.militaryVehicle(vehicle.id()).orElseThrow();
        if (left.maintenanceProgressTicks() != 0 || left.maintenanceOutpostId() != null) {
            helper.fail("maintenance continued after vehicle left service area: " + left);
            return;
        }
        // Vehicle destruction during maintenance resolves crew/progress safely.
        entity.moveTo(area.getX() + 0.5, area.getY(), area.getZ() + 0.5, 0f, 0f);
        clock.set(32_000L);
        service.tick();
        clock.set(33_000L);
        service.tick();
        if (data.militaryVehicle(vehicle.id()).orElseThrow().maintenanceProgressTicks() != 1000) {
            helper.fail("maintenance did not restart before destruction test: "
                    + data.militaryVehicle(vehicle.id()).orElseThrow());
            return;
        }
        entity.discard();
        service.tick();
        MilitaryVehicleRecord destroyed = data.militaryVehicle(vehicle.id()).orElseThrow();
        if (destroyed.status() != MilitaryVehicleRecord.Status.DEAD || !destroyed.crew().isEmpty()
                || destroyed.maintenanceProgressTicks() != 0 || destroyed.maintenanceOutpostId() != null) {
            helper.fail("vehicle destruction during maintenance left stale crew/job: " + destroyed);
            return;
        }
        NewFrontiersWorldData reloadedDestroyed = NewFrontiersWorldData.load(
                data.save(new CompoundTag(), null), null);
        MilitaryVehicleRecord deadReload = reloadedDestroyed.militaryVehicle(vehicle.id()).orElseThrow();
        if (deadReload.status() != MilitaryVehicleRecord.Status.DEAD || !deadReload.crew().isEmpty()) {
            helper.fail("destroyed vehicle cleanup did not persist: " + deadReload);
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 160, required = true)
    public static void vehicleAmmoTopUpFillsPartialNativeStackWithoutSpill(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, area);
        prepareHeadquartersPad(level, area);
        SettlementRecord town = settlement(data, "GT TopUp", FACTION_A, level, area);
        MilitaryOrganization org = org(data, town, "GT TopUp Guard");
        MilitaryMission mission = activeMission(data, org, town, level, area);
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        ForwardHeadquartersRecord hq = service.ensureForwardHeadquarters(mission.id());
        try {
            MilitaryVehicleRecord vehicle = service.spawnVehicle(org.id(), "superbwarfare:lav_25",
                    hq.position());
            service.assignVirtualCrew(vehicle.id(), List.of("DRIVER_GUNNER"));
            String ammoId = "superbwarfare:small_shell_ap";
            Entity entity = level.getEntity(vehicle.entityId());
            if (entity == null) {
                helper.fail("lav_25 entity missing for top-up test");
                return;
            }
            ItemStack probe = new ItemStack(BuiltInRegistries.ITEM
                    .getOptional(ResourceLocation.parse(ammoId)).orElseThrow());
            int entityMax = ((Integer) entity.getClass().getMethod("getMaxStackSize").invoke(entity));
            int slotLimit = Math.min(entityMax <= 0 ? probe.getMaxStackSize() : entityMax,
                    probe.getMaxStackSize());
            if (slotLimit < 8) {
                helper.fail("unexpectedly small native slot limit: " + slotLimit);
                return;
            }
            int initial = slotLimit - 4;
            service.stockForwardHeadquarters(hq.id(), ammoId, initial);
            service.tick();
            MilitaryVehicleRecord first = data.militaryVehicle(vehicle.id()).orElseThrow();
            if (first.ammoCount() != initial
                    || nativeSlot(level, vehicle.entityId(), 0).getCount() != initial
                    || !nativeSlot(level, vehicle.entityId(), 1).isEmpty()
                    || !data.forwardHeadquartersRecord(hq.id()).orElseThrow().exhausted()) {
                helper.fail("initial native ammo load mismatch: " + first + " slot0="
                        + nativeSlot(level, vehicle.entityId(), 0));
                return;
            }
            service.stockForwardHeadquarters(hq.id(), ammoId, 4);
            service.tick();
            MilitaryVehicleRecord topped = data.militaryVehicle(vehicle.id()).orElseThrow();
            ItemStack slot0 = nativeSlot(level, vehicle.entityId(), 0);
            if (topped.ammoCount() != slotLimit || slot0.getCount() != slotLimit
                    || !nativeSlot(level, vehicle.entityId(), 1).isEmpty()
                    || data.militarySupplyReceipts().size() != 2) {
                helper.fail("partial native stack top-up failed or spilled: ammo=" + topped.ammoCount()
                        + " slot0=" + slot0.getCount() + " slot1="
                        + nativeSlot(level, vehicle.entityId(), 1) + " receipts="
                        + data.militarySupplyReceipts().size());
                return;
            }
            data.updateMilitaryMission(mission.transition(MilitaryMissionStatus.CANCELLED,
                    level.getGameTime(), "top-up test done"));
            service.tick();
            if (data.forwardHeadquartersRecord(hq.id()).isPresent()) {
                helper.fail("HQ cleanup failed after top-up test");
                return;
            }
            for (BlockPos marker : hq.markers()) {
                if (!level.getBlockState(marker).isAir()) {
                    helper.fail("HQ marker not cleaned after top-up test");
                    return;
                }
            }
            entity.discard();
            helper.succeed();
        } catch (Exception e) {
            helper.fail("vehicle partial ammo top-up test failed: " + e);
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 160, required = true)
    public static void unloadedHeadquartersChunkDefersCleanupWithoutForceLoading(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, area);
        SettlementRecord town = settlement(data, "GT EdgeHQ", FACTION_A, level, area);
        MilitaryOrganization org = org(data, town, "GT Edge Guard");
        MilitaryMission mission = activeMission(data, org, town, level, area);
        BlockPos origin = new BlockPos(2_000_000, 100, 2_000_000);
        int cx = origin.getX() >> 4;
        int cz = origin.getZ() >> 4;
        if (level.getChunkSource().hasChunk(cx, cz)) {
            helper.fail("far headquarters chunk unexpectedly loaded before unloaded test");
            return;
        }
        List<BlockPos> markers = new java.util.ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                markers.add(origin.offset(dx, 0, dz));
            }
        }
        ForwardHeadquartersRecord hq = new ForwardHeadquartersRecord(UUID.randomUUID(), mission.id(),
                org.id(), town.id(), level.dimension(), origin, FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), markers, MARKER_BLOCK,
                1L, 1L, "unloaded hq");
        data.addForwardHeadquarters(hq);
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        try {
            service.tick();
            ForwardHeadquartersRecord active = data.forwardHeadquartersRecord(hq.id()).orElseThrow();
            if (active.status() != ForwardHeadquartersRecord.Status.ACTIVE
                    || active.markers().size() != 8
                    || level.getChunkSource().hasChunk(cx, cz)) {
                helper.fail("unloaded headquarters chunk falsely destroyed HQ or was force-loaded: "
                        + active);
                return;
            }
            data.updateMilitaryMission(mission.transition(MilitaryMissionStatus.CANCELLED,
                    level.getGameTime(), "unloaded battle end"));
            service.tick();
            ForwardHeadquartersRecord pending = data.forwardHeadquartersRecord(hq.id()).orElse(null);
            if (pending == null || pending.status() != ForwardHeadquartersRecord.Status.CLEANUP_PENDING
                    || pending.markers().size() != 8
                    || level.getChunkSource().hasChunk(cx, cz)) {
                helper.fail("battle-end cleanup dropped unloaded markers/record or force-loaded: " + pending);
                return;
            }
        } finally {
            try {
                data.removeForwardHeadquarters(hq.id());
            } catch (Exception ignored) {
            }
        }
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 160, required = true)
    public static void settlementDeletionHookCleansLoadedMarkersAndPreflightsUnloadedAtomically(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, area);
        prepareHeadquartersPad(level, area);
        SettlementRecord town = settlement(data, "GT DeleteHook", FACTION_A, level, area);
        MilitaryOrganization org = org(data, town, "GT Delete Guard");
        MilitaryMission mission = activeMission(data, org, town, level, area);
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        ForwardHeadquartersRecord loadedHq = service.ensureForwardHeadquarters(mission.id());
        Block sandbag = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(MARKER_BLOCK))
                .orElseThrow();
        if (!level.getBlockState(loadedHq.markers().getFirst()).is(sandbag)) {
            helper.fail("loaded HQ markers were not placed for deletion hook test");
            return;
        }
        MilitaryMission secondMission = activeMission(data, org, town, level, area);
        BlockPos far = new BlockPos(2_000_000, 100, 2_000_000);
        List<BlockPos> farMarkers = new java.util.ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                farMarkers.add(far.offset(dx, 0, dz));
            }
        }
        ForwardHeadquartersRecord unloadedHq = new ForwardHeadquartersRecord(UUID.randomUUID(),
                secondMission.id(), org.id(), town.id(), level.dimension(), far, FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), farMarkers, MARKER_BLOCK,
                1L, 1L, "unloaded deletion hook hq");
        data.addForwardHeadquarters(unloadedHq);
        try {
            boolean deferred = false;
            try {
                service.prepareSettlementDeletion(town.id());
            } catch (com.newfrontiers.settlement.SettlementDataException expected) {
                deferred = expected.getMessage().contains("deferred");
            }
            if (!deferred
                    || data.forwardHeadquartersRecord(loadedHq.id()).isEmpty()
                    || data.forwardHeadquartersRecord(unloadedHq.id()).isEmpty()
                    || !level.getBlockState(loadedHq.markers().getFirst()).is(sandbag)
                    || level.getChunkSource().hasChunk(far.getX() >> 4, far.getZ() >> 4)) {
                helper.fail("unloaded HQ preflight was not atomic: deferred=" + deferred);
                return;
            }
            data.removeForwardHeadquarters(unloadedHq.id());
            service.prepareSettlementDeletion(town.id());
            if (data.forwardHeadquartersRecord(loadedHq.id()).isPresent()) {
                helper.fail("settlement deletion hook did not remove cleaned loaded HQ");
                return;
            }
            for (BlockPos marker : loadedHq.markers()) {
                if (!level.getBlockState(marker).isAir()) {
                    helper.fail("settlement deletion hook leaked loaded HQ marker at "
                            + marker.toShortString());
                    return;
                }
            }
        } finally {
            if (data.forwardHeadquartersRecord(loadedHq.id()).isPresent()) {
                removeHqMarkers(level, loadedHq);
                try {
                    data.removeForwardHeadquarters(loadedHq.id());
                } catch (Exception ignored) {
                }
            }
            try {
                data.removeForwardHeadquarters(unloadedHq.id());
            } catch (Exception ignored) {
            }
        }
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void unloadedSafetyFactionOwnershipAndHeadquartersDestruction(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ServerLevel level = helper.getLevel();
        BlockPos area = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, area);
        prepareHeadquartersPad(level, area);
        SettlementRecord town = settlement(data, "GT Ownership", FACTION_A, level, area);
        MilitaryOrganization org = org(data, town, "GT Ownership Guard");
        MilitarySupportService service = new MilitarySupportService(data, level.getServer(),
                adapter(), null).withClock(() -> level.getGameTime());
        // Real loaded vehicle: capture/faction change is reflected without losing virtual crew.
        MilitaryVehicleRecord vehicle = service.spawnVehicle(org.id(), "superbwarfare:lav_25", area);
        service.assignVirtualCrew(vehicle.id(), List.of("DRIVER_GUNNER"));
        data.update(new SettlementRecord(town.id(), town.name(), town.cultureId(), FACTION_B,
                town.dimension(), town.center(), town.stage(), town.population(), town.foundedTick()));
        service.tick();
        MilitaryVehicleRecord captured = data.militaryVehicle(vehicle.id()).orElseThrow();
        if (!FACTION_B.equals(captured.factionId()) || captured.crew().size() != 1) {
            helper.fail("current faction change/capture did not propagate while preserving crew: " + captured);
            return;
        }
        // Far unloaded record and mission: tick attempts settle/ensure without loading chunks.
        BlockPos far = new BlockPos(2_000_000, 80, 2_000_000);
        MilitaryVehicleRecord unloadedRecord = new MilitaryVehicleRecord(UUID.randomUUID(), org.id(),
                town.id(), UUID.randomUUID(), UUID.randomUUID(), "superbwarfare:mortar", "MORTAR",
                level.dimension(), FACTION_B, MilitaryVehicleRecord.Status.ACTIVE,
                List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "GUNNER")), far, BlockPos.ZERO,
                40f, 40f, 0, 0, false, 1, 1, List.of("GUNNER"), null, 0, 40f, 0, 0L, 0L, 0L, 0L,
                "unloaded test");
        data.addMilitaryVehicle(unloadedRecord);
        if (level.getChunkSource().hasChunk(far.getX() >> 4, far.getZ() >> 4)) {
            helper.fail("far chunk unexpectedly loaded before unloaded-safety test");
            return;
        }
        try {
            service.registerOutpost(org.id(), far, 8);
            helper.fail("outpost registration succeeded in an unloaded chunk");
            return;
        } catch (Exception expected) {
            // expected no force loading
        }
        try {
            service.ensureForwardHeadquarters(activeMission(data, org, town, level, far).id());
            helper.fail("HQ deployed in unloaded chunks");
            return;
        } catch (Exception expected) {
            // expected deferred without force loading
        }
        service.tick();
        MilitaryVehicleRecord unloaded = data.militaryVehicle(unloadedRecord.id()).orElseThrow();
        if (unloaded.status() != MilitaryVehicleRecord.Status.UNLOADED
                || unloaded.crew().size() != 1
                || level.getChunkSource().hasChunk(far.getX() >> 4, far.getZ() >> 4)) {
            helper.fail("unloaded vehicle was force-loaded, marked dead, or lost crew: " + unloaded);
            return;
        }
        // Headquarters destruction during active battle is detected, cleaned and not duplicated.
        MilitaryMission mission = activeMission(data, org, town, level, area);
        ForwardHeadquartersRecord hq = service.ensureForwardHeadquarters(mission.id());
        BlockPos broken = hq.markers().getFirst();
        level.setBlockAndUpdate(broken, Blocks.AIR.defaultBlockState());
        service.tick();
        ForwardHeadquartersRecord destroyed = data.forwardHeadquartersRecord(hq.id()).orElseThrow();
        if (destroyed.status() != ForwardHeadquartersRecord.Status.DESTROYED
                || destroyed.status() == ForwardHeadquartersRecord.Status.ACTIVE
                || !service.ensureForwardHeadquarters(mission.id()).id().equals(hq.id())
                || data.forwardHeadquarters().size() != 1) {
            helper.fail("destroyed HQ was not handled or was duplicated: " + destroyed);
            return;
        }
        for (BlockPos marker : hq.markers()) {
            if (!level.getBlockState(marker).isAir()) {
                helper.fail("destroyed HQ left sandbag marker at " + marker.toShortString());
                return;
            }
        }
        try {
            service.stockForwardHeadquarters(hq.id(), "superbwarfare:mortar_shell", 1);
            helper.fail("destroyed HQ accepted new ammunition");
            return;
        } catch (Exception expected) {
            // expected
        }
        data.updateMilitaryMission(mission.transition(MilitaryMissionStatus.COMPLETED,
                level.getGameTime(), "battle ended"));
        service.tick();
        if (data.forwardHeadquartersRecord(hq.id()).isPresent()) {
            helper.fail("destroyed HQ record was not cleaned after battle ended");
            return;
        }
        // Active mission at far unloaded area remains auto-deferred without loading chunks.
        service.tick();
        if (level.getChunkSource().hasChunk(far.getX() >> 4, far.getZ() >> 4)) {
            helper.fail("service loaded far build/mission chunk");
            return;
        }
        helper.succeed();
    }
}

