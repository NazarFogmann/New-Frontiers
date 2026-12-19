// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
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
        NewFrontiersWorldData data = warfare.data();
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
