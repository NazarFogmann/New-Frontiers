// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 3.1 autonomous vehicle gunner native station, ammo, range and lifecycle GameTests. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class VehicleGunnerGameTests {
    private static final String OWN_BLOC = "newfrontiers:new_world_union";

    private VehicleGunnerGameTests() {
    }

    private static void preparePad(ServerLevel level, BlockPos center, int minZ, int maxZ) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = minZ; dz <= maxZ; dz++) {
                level.setBlockAndUpdate(center.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 5; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static int seatOf(Entity vehicle, Entity passenger) {
        try {
            Object result = vehicle.getClass().getMethod("getSeatIndex", Entity.class).invoke(vehicle, passenger);
            return result instanceof Number n ? n.intValue() : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    private static void changeSeat(Entity vehicle, Entity passenger, int seat) throws Exception {
        Method method = vehicle.getClass().getMethod("changeSeat", Entity.class, int.class);
        method.invoke(vehicle, passenger, seat);
    }

    @GameTest(template = "gametest_large_empty", batch = "vehicle_gunner", timeoutTicks = 100, required = true)
    public static void nativeBmp2GunnerStationFireConsumesAmmoAndDamagesTarget(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, center, -3, 14);
        ReflectiveSuperbWarfareAdapter adapter = new ReflectiveSuperbWarfareAdapter();
        if (!adapter.available()) {
            helper.fail("Superb Warfare adapter unavailable in GameTest runtime");
            return;
        }
        Optional<SuperbWarfareAdapter.VehicleSnapshot> spawned =
                adapter.spawnVehicle(level, "superbwarfare:bmp_2", center);
        if (spawned.isEmpty()) {
            helper.fail("could not spawn real superbwarfare:bmp_2");
            return;
        }
        UUID vehicleId = spawned.get().entityId();
        Entity vehicle = level.getEntity(vehicleId);
        if (vehicle == null) {
            helper.fail("spawned bmp_2 entity missing");
            return;
        }
        if (adapter.replenishAmmo(level, vehicleId, "superbwarfare:rifle_ammo", 64) <= 0) {
            helper.fail("native rifle_ammo was not accepted by bmp_2");
            vehicle.discard();
            return;
        }
        int seat = adapter.aiGunnerSeatIndex(level, vehicleId);
        String weapon = seat >= 0 ? adapter.seatWeaponName(level, vehicleId, seat).orElse("") : "";
        if (seat <= 0 || weapon.isEmpty()) {
            helper.fail("bmp_2 has no native gunner station: seat=" + seat + " weapon=" + weapon);
            vehicle.discard();
            return;
        }
        ArmorStand gunner = EntityType.ARMOR_STAND.create(level);
        if (gunner == null) {
            helper.fail("could not create seat proxy");
            vehicle.discard();
            return;
        }
        gunner.setNoGravity(true);
        gunner.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(gunner);
        gunner.startRiding(vehicle, true);
        changeSeat(vehicle, gunner, seat);
        if (seatOf(vehicle, gunner) != seat) {
            helper.fail("gunner did not mount native seat " + seat + " (got " + seatOf(vehicle, gunner) + ")");
            gunner.discard();
            vehicle.discard();
            return;
        }
        Vec3 stationPos = adapter.stationShootPos(level, vehicleId, gunner, weapon).orElse(vehicle.position());
        Vec3 stationDir = adapter.stationShootVec(level, vehicleId, weapon)
                .orElse(new Vec3(0.0D, 0.0D, 1.0D)).normalize();
        Vec3 targetPos = stationPos.add(stationDir.scale(10.0D));
        net.minecraft.world.entity.monster.Zombie target = EntityType.ZOMBIE.create(level);
        if (target == null) {
            helper.fail("could not create target mob");
            gunner.discard();
            vehicle.discard();
            return;
        }
        target.setNoAi(true);
        target.setNoGravity(true);
        target.moveTo(targetPos.x, center.getY(), targetPos.z, 0.0F, 0.0F);
        level.addFreshEntity(target);
        helper.runAfterDelay(10, () -> {
            SuperbWarfareAdapter.StationState ready = adapter.stationState(level, vehicleId, weapon);
            if (!ready.available() || !ready.canShoot() || ready.backupAmmo() <= 0) {
                gunner.stopRiding();
                gunner.discard();
                target.discard();
                vehicle.discard();
                helper.fail("bmp_2 native gunner station not ready after tick: state=" + ready);
                return;
            }
            int backupBefore = ready.backupAmmo();
            int firedCount = 0;
            Vec3 aim = new Vec3(targetPos.x, target.getY() + 1.0D, targetPos.z);
            for (int i = 0; i < 3; i++) {
                SuperbWarfareAdapter.FireResult fired =
                        adapter.fireStation(level, vehicleId, gunner, weapon, aim);
                if (fired.supported() && fired.fired()) firedCount++;
            }
            final int firedCalls = firedCount;
            helper.runAfterDelay(25, () -> {
                SuperbWarfareAdapter.StationState afterStation = adapter.stationState(level, vehicleId, weapon);
                boolean ammoUsed = firedCalls > 0 && afterStation.backupAmmo() < backupBefore;
                boolean damaged = !target.isAlive() || target.getHealth() < target.getMaxHealth();
                float health = target.getHealth();
                int backupAfter = afterStation.backupAmmo();
                gunner.stopRiding();
                gunner.discard();
                target.discard();
                vehicle.discard();
                if (!ammoUsed || !damaged) {
                    helper.fail("native gunner fire did not consume ammo and damage target: fired=" + firedCalls
                            + " backup=" + backupBefore + "->" + backupAfter + " targetHealth=" + health);
                    return;
                }
                helper.succeed();
            });
        });
    }

    @GameTest(template = "gametest_large_empty", batch = "vehicle_gunner", timeoutTicks = 100, required = true)
    public static void vehicleGunnerControllerMountsCrewAndDisbandCleansUp(GameTestHelper helper)
            throws Exception {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        if (warfare == null || npcService == null || support == null) {
            helper.fail("faction warfare, npc or military support service is unavailable");
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(8, 4, 8));
        preparePad(level, center, -2, 2);
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        long tick = level.getGameTime();
        UUID settlementId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID formationId = UUID.randomUUID();
        UUID driverNpcId = UUID.randomUUID();
        UUID gunnerNpcId = UUID.randomUUID();
        UUID vehicleRecordId = null;
        Entity vehicle = null;
        NpcEntity driver = null;
        NpcEntity gunner = null;
        try {
            data.add(new SettlementRecord(settlementId, "GT_GunnerLifecycle", "newfrontiers:north_american",
                    OWN_BLOC, level.dimension(), center, SettlementStage.TOWN, 1, tick));
            data.ensureEconomy(settlementId);
            data.addMilitaryOrganization(new MilitaryOrganization(orgId, settlementId, OWN_BLOC,
                    "GT_GunnerLifecycleOrg", "GARRISON", "ACTIVE", tick, tick, "gametest gunner lifecycle"));
            MilitaryVehicleRecord vehicleRecord = support.spawnVehicle(orgId, "superbwarfare:bmp_2", center);
            vehicleRecordId = vehicleRecord.id();
            vehicle = level.getEntity(vehicleRecord.entityId());
            if (vehicle == null) throw new IllegalStateException("bmp_2 entity missing");
            NpcRecord driverRecord = npcService.create(settlementId, "GT_GunnerLifecycle Driver", level, center, tick);
            NpcRecord gunnerRecord = npcService.create(settlementId, "GT_GunnerLifecycle Gunner", level, center, tick);
            driverNpcId = driverRecord.id();
            gunnerNpcId = gunnerRecord.id();
            if (!npcService.spawn(level.getServer(), driverNpcId).success()
                    || !npcService.spawn(level.getServer(), gunnerNpcId).success()) {
                throw new IllegalStateException("could not spawn lifecycle NPCs");
            }
            driver = (NpcEntity) level.getEntity(data.npc(driverNpcId).orElseThrow().entityUuid());
            gunner = (NpcEntity) level.getEntity(data.npc(gunnerNpcId).orElseThrow().entityUuid());
            if (driver == null || gunner == null) throw new IllegalStateException("lifecycle NPC entities missing");
            driver.setNoAi(true);
            gunner.setNoAi(true);
            driver.startRiding(vehicle, true);
            changeSeat(vehicle, driver, 0);
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId, ResourceLocation.parse(OWN_BLOC),
                    settlementId, MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(driverNpcId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(gunnerNpcId, "INFANTRY", "miner", tick)),
                    List.of(vehicleRecord.id()), List.of(),
                    MilitaryFormationRecord.FormationCommand.MOVE, null, null, center, 0, 0, tick, tick,
                    "gametest gunner lifecycle formation"));
            warfare.vehicleGunnerTick();
            int driverSeat = seatOf(vehicle, driver);
            int gunnerSeat = seatOf(vehicle, gunner);
            if (driverSeat != 0 || gunnerSeat <= 0) {
                throw new IllegalStateException("controller did not mount native gunner seat: driverSeat="
                        + driverSeat + " gunnerSeat=" + gunnerSeat);
            }
            MilitaryFormationRecord formation = data.militaryFormation(formationId).orElseThrow();
            warfare.disbandPublic(formation, tick, "gametest gunner lifecycle disband");
            final NpcEntity finalDriver = driver;
            final NpcEntity finalGunner = gunner;
            final Entity finalVehicle = vehicle;
            final UUID finalVehicleRecordId = vehicleRecordId;
            final UUID finalDriverNpcId = driverNpcId;
            final UUID finalGunnerNpcId = gunnerNpcId;
            helper.runAfterDelay(10, () -> {
                boolean dismounted = finalDriver.getVehicle() == null && finalGunner.getVehicle() == null;
                boolean cleaned = warfare.vehicleGunnerDiagnostics().trackedTargets() == 0;
                cleanup(data, npcService, level, formationId, orgId, settlementId, finalDriverNpcId, finalGunnerNpcId,
                        finalVehicleRecordId, finalVehicle);
                if (!dismounted || !cleaned) {
                    helper.fail("disband did not release gunner crew/targets: dismounted=" + dismounted
                            + " trackedTargets=" + warfare.vehicleGunnerDiagnostics().trackedTargets());
                    return;
                }
                helper.succeed();
            });
        } catch (Throwable e) {
            cleanup(data, npcService, level, formationId, orgId, settlementId, driverNpcId, gunnerNpcId,
                    vehicleRecordId, vehicle);
            helper.fail("gunner lifecycle GameTest failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    @GameTest(template = "gametest_large_empty", batch = "vehicle_gunner_gate", timeoutTicks = 100, required = true)
    public static void controllerTargetGateIsRevalidatedAtReadAndClearsOnDeath(GameTestHelper helper)
            throws Exception {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        if (warfare == null || npcService == null || support == null) {
            helper.fail("faction warfare, npc or military support service is unavailable");
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(8, 4, 8));
        for (int x = -3; x <= 24; x++) {
            for (int z = -3; z <= 6; z++) {
                level.setBlockAndUpdate(center.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 5; y++) {
                    level.setBlockAndUpdate(center.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        com.newfrontiers.warfare.FactionCombatRuntime.start(data);
        long tick = level.getGameTime();
        UUID ownSettlement = UUID.randomUUID();
        UUID enemySettlement = UUID.randomUUID();
        UUID conflictId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID formationId = UUID.randomUUID();
        UUID vehicleRecordId = null;
        Entity vehicle = null;
        List<UUID> npcIds = new ArrayList<>();
        try {
            data.add(new SettlementRecord(ownSettlement, "GT_GunnerGateOwn", "newfrontiers:north_american",
                    OWN_BLOC, level.dimension(), center, SettlementStage.TOWN, 1, tick));
            data.ensureEconomy(ownSettlement);
            data.add(new SettlementRecord(enemySettlement, "GT_GunnerGateEnemy", "newfrontiers:soviet",
                    "newfrontiers:eastern_pact", level.dimension(), center, SettlementStage.TOWN, 1, tick));
            data.ensureEconomy(enemySettlement);
            data.addConflict(new DiplomaticConflict(conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse("newfrontiers:eastern_pact")),
                    tick, tick, 0L, "gametest gunner dynamic gate"));
            data.addMilitaryOrganization(new MilitaryOrganization(orgId, ownSettlement, OWN_BLOC,
                    "GT_GunnerGateOrg", "GARRISON", "ACTIVE", tick, tick, "gametest gunner dynamic gate"));
            MilitaryVehicleRecord vehicleRecord = support.spawnVehicle(orgId, "superbwarfare:bmp_2", center);
            vehicleRecordId = vehicleRecord.id();
            vehicle = level.getEntity(vehicleRecord.entityId());
            if (vehicle == null) throw new IllegalStateException("bmp_2 entity missing");
            if (new ReflectiveSuperbWarfareAdapter().replenishAmmo(level, vehicleRecord.entityId(),
                    "superbwarfare:rifle_ammo", 64) <= 0) {
                throw new IllegalStateException("rifle_ammo rejected by bmp_2");
            }
            NpcRecord driverRec = npcService.create(ownSettlement, "GT_GunnerGate Driver", level, center, tick);
            NpcRecord gunnerRec = npcService.create(ownSettlement, "GT_GunnerGate Gunner", level, center, tick);
            NpcRecord observerRec = npcService.create(ownSettlement, "GT_GunnerGate Observer", level,
                    center.offset(12, 0, 4), tick);
            NpcRecord targetRec = npcService.create(enemySettlement, "GT_GunnerGate Target", level,
                    center.offset(20, 0, 0), tick);
            UUID driverId = driverRec.id();
            UUID gunnerId = gunnerRec.id();
            UUID observerId = observerRec.id();
            UUID targetId = targetRec.id();
            npcIds.addAll(List.of(driverId, gunnerId, observerId, targetId));
            for (UUID id : npcIds) {
                if (!npcService.spawn(level.getServer(), id).success()) {
                    throw new IllegalStateException("could not spawn dynamic gate NPC " + id);
                }
            }
            NpcEntity driver = (NpcEntity) level.getEntity(data.npc(driverId).orElseThrow().entityUuid());
            NpcEntity gunner = (NpcEntity) level.getEntity(data.npc(gunnerId).orElseThrow().entityUuid());
            NpcEntity observer = (NpcEntity) level.getEntity(data.npc(observerId).orElseThrow().entityUuid());
            NpcEntity target = (NpcEntity) level.getEntity(data.npc(targetId).orElseThrow().entityUuid());
            if (driver == null || gunner == null || observer == null || target == null) {
                throw new IllegalStateException("dynamic gate NPC entities missing");
            }
            for (NpcEntity npc : new NpcEntity[] {driver, gunner, observer, target}) {
                npc.setNoAi(true);
                if (npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH) != null) {
                    npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH)
                            .setBaseValue(1024.0D);
                    npc.setHealth(1024.0F);
                }
            }
            driver.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 0F, 0F);
            observer.moveTo(center.getX() + 12.5, center.getY(), center.getZ() + 4.5, 0F, 0F);
            target.moveTo(center.getX() + 20.5, center.getY(), center.getZ() + 0.5, 0F, 0F);
            driver.startRiding(vehicle, true);
            changeSeat(vehicle, driver, 0);
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId, ResourceLocation.parse(OWN_BLOC),
                    ownSettlement, MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(driverId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(gunnerId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(observerId, "INFANTRY", "miner", tick)),
                    List.of(vehicleRecordId), List.of(),
                    MilitaryFormationRecord.FormationCommand.MOVE, null, null, center, 0, 0, tick, tick,
                    "gametest gunner dynamic gate formation"));
            final UUID finalOwn = ownSettlement;
            final UUID finalEnemy = enemySettlement;
            final UUID finalConflict = conflictId;
            final UUID finalFormation = formationId;
            final UUID finalVehicleRecord = vehicleRecordId;
            final UUID finalGunnerId = gunnerId;
            final UUID finalObserverId = observerId;
            final UUID finalTargetId = targetId;
            final Entity finalVehicle = vehicle;
            final List<UUID> finalNpcIds = new ArrayList<>(npcIds);
            helper.runAfterDelay(12, () -> {
                try {
                    NpcEntity g = (NpcEntity) level.getEntity(data.npc(finalGunnerId).orElseThrow().entityUuid());
                    NpcEntity o = (NpcEntity) level.getEntity(data.npc(finalObserverId).orElseThrow().entityUuid());
                    NpcEntity t = (NpcEntity) level.getEntity(data.npc(finalTargetId).orElseThrow().entityUuid());
                    if (g == null || o == null || t == null) {
                        throw new IllegalStateException("dynamic gate entities unloaded");
                    }
                    o.moveTo(center.getX() + 12.5, center.getY(), center.getZ() + 4.5, 0F, 0F);
                    t.moveTo(center.getX() + 20.5, center.getY(), center.getZ() + 0.5, 0F, 0F);
                    var scan = warfare.scanForHostile(o);
                    if (!scan.visible() || scan.target() != t) {
                        throw new IllegalStateException("observer did not detect target: " + scan
                                + " oPos=" + o.position() + " tPos=" + t.position()
                                + " oBloc=" + com.newfrontiers.warfare.FactionCombatRuntime.blocOf(o)
                                + " tBloc=" + com.newfrontiers.warfare.FactionCombatRuntime.blocOf(t)
                                + " tAlive=" + t.isAlive()
                                + " valid=" + com.newfrontiers.warfare.FactionCombatRuntime.isValidNpcTarget(o, t)
                                + " distSq=" + o.distanceToSqr(t)
                                + " oNpcId=" + o.getNpcId()
                                + " tNpcId=" + t.getNpcId()
                                + " oRecord=" + data.npc(o.getNpcId()).isPresent()
                                + " runtimeDataNull=" + (com.newfrontiers.warfare.FactionCombatRuntime.data() == null)
                                + " sameData=" + (com.newfrontiers.warfare.FactionCombatRuntime.data() == data));
                    }
                    warfare.vehicleGunnerTick();
                    if (g.getTarget() != t) {
                        throw new IllegalStateException("controller did not authorize target: "
                                + warfare.vehicleGunnerDiagnostics());
                    }
                    // Literal pre-fire read must revalidate range at NpcEntity.getTarget() immediately.
                    t.moveTo(center.getX() + 101.5, center.getY(), center.getZ() + 0.5, 0F, 0F);
                    if (g.getTarget() != null) {
                        throw new IllegalStateException("out-of-range target remained readable via getTarget()");
                    }
                    t.moveTo(center.getX() + 20.5, center.getY(), center.getZ() + 0.5, 0F, 0F);
                    warfare.vehicleGunnerTick();
                    if (g.getTarget() != t) {
                        throw new IllegalStateException("controller did not reauthorize in-range target: "
                                + warfare.vehicleGunnerDiagnostics());
                    }
                    t.hurt(level.damageSources().generic(), 100000.0F);
                    if (t.isAlive() || g.getTarget() != null) {
                        throw new IllegalStateException("dead target remained readable on managed gunner: alive="
                                + t.isAlive() + " target=" + g.getTarget());
                    }
                    // Simulate a native SW wreck ejection: crew is on foot before cleanup runs, yet
                    // vehicle-keyed managed/auth state must still be cleared by disband/cleanup.
                    g.stopRiding();
                    if (!FactionWarfareService.isManagedVehicleGunner(g)) {
                        throw new IllegalStateException("managed-gunner state lost before cleanup");
                    }
                    MilitaryFormationRecord formation = data.militaryFormation(finalFormation).orElseThrow();
                    warfare.disbandPublic(formation, level.getGameTime(), "gametest gunner dynamic gate disband");
                    if (FactionWarfareService.isManagedVehicleGunner(g) || g.getTarget() != null) {
                        throw new IllegalStateException("ejected gunner retained managed/auth state after cleanup: managed="
                                + FactionWarfareService.isManagedVehicleGunner(g) + " target=" + g.getTarget());
                    }
                    helper.runAfterDelay(10, () -> {
                        try {
                            if (FactionWarfareService.isManagedVehicleGunner(g) || g.getTarget() != null) {
                                helper.fail("ejected gunner cleanup state reappeared");
                                return;
                            }
                            cleanupDynamic(data, npcService, level, finalFormation, finalOwn, finalEnemy,
                                    finalConflict, finalVehicleRecord, finalVehicle, finalNpcIds);
                            helper.succeed();
                        } catch (Throwable cleanupError) {
                            helper.fail("dynamic gate cleanup failed: " + cleanupError);
                        }
                    });
                } catch (Throwable e) {
                    cleanupDynamic(data, npcService, level, finalFormation, finalOwn, finalEnemy, finalConflict,
                            finalVehicleRecord, finalVehicle, finalNpcIds);
                    helper.fail("dynamic pre-fire gate test failed: " + e);
                }
            });
        } catch (Throwable e) {
            cleanupDynamic(data, npcService, level, formationId, ownSettlement, enemySettlement, conflictId,
                    vehicleRecordId, vehicle, npcIds);
            helper.fail("dynamic pre-fire gate setup failed: " + e);
        }
    }

    private static void cleanupDynamic(NewFrontiersWorldData data, NpcService npcService, ServerLevel level,
            UUID formationId, UUID ownSettlement, UUID enemySettlement, UUID conflictId, UUID vehicleRecordId,
            Entity vehicle, List<UUID> npcIds) {
        try {
            data.removeMilitaryFormation(formationId);
        } catch (Exception ignored) {
        }
        for (UUID id : npcIds) {
            try {
                npcService.delete(id, level.getServer());
            } catch (Exception ignored) {
            }
        }
        try {
            if (vehicleRecordId != null) data.removeMilitaryVehicle(vehicleRecordId);
        } catch (Exception ignored) {
        }
        try {
            if (vehicle != null && !vehicle.isRemoved()) vehicle.discard();
        } catch (Exception ignored) {
        }
        try {
            data.removeConflict(conflictId);
        } catch (Exception ignored) {
        }
        try {
            data.remove(ownSettlement);
        } catch (Exception ignored) {
        }
        try {
            data.remove(enemySettlement);
        } catch (Exception ignored) {
        }
    }

    private static void cleanup(NewFrontiersWorldData data, NpcService npcService, ServerLevel level,
            UUID formationId, UUID orgId, UUID settlementId, UUID driverNpcId, UUID gunnerNpcId,
            UUID vehicleRecordId, Entity vehicle) {
        try {
            data.removeMilitaryFormation(formationId);
        } catch (Exception ignored) {
        }
        try {
            if (driverNpcId != null) npcService.delete(driverNpcId, level.getServer());
        } catch (Exception ignored) {
        }
        try {
            if (gunnerNpcId != null) npcService.delete(gunnerNpcId, level.getServer());
        } catch (Exception ignored) {
        }
        try {
            if (vehicleRecordId != null) data.removeMilitaryVehicle(vehicleRecordId);
        } catch (Exception ignored) {
        }
        try {
            if (vehicle != null && !vehicle.isRemoved()) vehicle.discard();
        } catch (Exception ignored) {
        }
        try {
            data.remove(settlementId);
        } catch (Exception ignored) {
        }
    }
}
