// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTests for Generation 2.10 railway patrol movement and security incidents. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwaySecurityGameTests {
    private static final ResourceLocation BLOC =
            ResourceLocation.parse("newfrontiers:new_world_union");

    private RailwaySecurityGameTests() {
    }

    private static void buildFloor(ServerLevel level, BlockPos base) {
        int baseX = base.getX();
        int baseY = base.getY();
        int baseZ = base.getZ();
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= 7; z++) {
                level.setBlockAndUpdate(new BlockPos(baseX + x, baseY, baseZ + z),
                        Blocks.STONE.defaultBlockState());
                for (int y = 1; y <= 5; y++) {
                    level.setBlockAndUpdate(new BlockPos(baseX + x, baseY + y, baseZ + z),
                            Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static UUID addTown(NewFrontiersWorldData data, ServerLevel level, BlockPos center,
            String name) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", BLOC.toString(),
                level.dimension(), center, SettlementStage.CAMP, 1, 0L));
        return id;
    }

    private static RailwaySecurityService useSecurity(NewFrontiersWorldData data, ServerLevel level,
            Fixture fixture) {
        RailwaySecurityService security = RailwaySecurityService.current().orElse(null);
        if (security == null || security.data() != data) {
            security = new RailwaySecurityService(level.getServer(), data);
            security.start();
            fixture.createdSecurity = true;
        }
        fixture.security = security;
        return security;
    }

    private static final class Fixture {
        private final NewFrontiersWorldData data;
        private final NpcService npcService;
        private final UUID townId;
        private final UUID npcId;
        private RailwaySecurityService security;
        private boolean createdSecurity;
        private UUID patrolId;
        private UUID infraId;
        private UUID incidentId;
        private long oldDayTime = -1L;

        private Fixture(NewFrontiersWorldData data, NpcService npcService, UUID townId, UUID npcId) {
            this.data = data;
            this.npcService = npcService;
            this.townId = townId;
            this.npcId = npcId;
        }

        private void cleanup(ServerLevel level) {
            try {
                if (incidentId != null) data.removeRailwayIncident(incidentId);
            } catch (Exception ignored) {
            }
            try {
                if (infraId != null) data.removeRailwayInfrastructure(infraId);
            } catch (Exception ignored) {
            }
            try {
                if (patrolId != null) data.removeRailwayPatrol(patrolId);
            } catch (Exception ignored) {
            }
            try {
                if (npcId != null) npcService.delete(npcId, level.getServer());
            } catch (Exception ignored) {
            }
            try {
                if (townId != null) data.remove(townId);
            } catch (Exception ignored) {
            }
            if (oldDayTime >= 0L) {
                level.setDayTime(oldDayTime);
                oldDayTime = -1L;
            }
            if (createdSecurity && security != null) {
                security.stop();
            }
        }
    }

    private static final class TravelTracker {
        private double lastX;
        private double lastY;
        private double lastZ;
        private double maxStep;
        private boolean moved;
        private boolean progressed;

        private TravelTracker(double x, double y, double z) {
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
        }
    }

    @GameTest(template = "gametest_large_empty", batch = "z_railway", timeoutTicks = 320, required = true)
    public static void railwayPatrolNavigatesRouteWithoutTeleporting(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        long oldDayTime = level.getDayTime();
        BlockPos base = helper.absolutePos(new BlockPos(2, 2, 2));
        buildFloor(level, base);
        level.setDayTime(1000L);
        int baseX = base.getX();
        int baseY = base.getY();
        int baseZ = base.getZ();
        UUID townId = addTown(data, level, new BlockPos(baseX, baseY, baseZ), "GT_RailSecurity");
        BlockPos start = new BlockPos(baseX, baseY + 1, baseZ + 2);
        BlockPos destination = new BlockPos(baseX + 6, baseY + 1, baseZ + 2);
        NpcRecord created = npcService.create(townId, "GT_RailGuard", level, start, 1L);
        Fixture fixture = new Fixture(data, npcService, townId, created.id());
        fixture.oldDayTime = oldDayTime;
        NpcService.ActionResult spawned = npcService.spawn(level.getServer(), created.id());
        if (!spawned.success()) {
            fixture.cleanup(level);
            helper.fail("railway patrol NPC spawn failed: " + spawned.message());
            return;
        }
        NpcRecord record = data.npc(created.id()).orElseThrow();
        Entity raw = record.entityUuid() == null ? null : level.getEntity(record.entityUuid());
        if (!(raw instanceof NpcEntity entity)) {
            fixture.cleanup(level);
            helper.fail("railway patrol NPC entity was missing");
            return;
        }
        entity.moveTo(start.getX() + 0.5D, start.getY(), start.getZ() + 0.5D, 0.0F, 0.0F);
        RailwaySecurityService security = useSecurity(data, level, fixture);
        RailwayPatrolRecord patrol = security.assignPatrol(townId, created.id(),
                List.of(start, destination), level.getGameTime());
        fixture.patrolId = patrol.id();
        TravelTracker tracker = new TravelTracker(entity.getX(), entity.getY(), entity.getZ());
        UUID npcUuid = entity.getUUID();
        helper.runAfterDelay(1, () -> pollPatrolTravel(helper, fixture, npcUuid, start,
                destination, 0, tracker));
    }

    private static void pollPatrolTravel(GameTestHelper helper, Fixture fixture, UUID npcUuid,
            BlockPos start, BlockPos destination, int attempt, TravelTracker tracker) {
        ServerLevel level = helper.getLevel();
        Entity raw = level.getEntity(npcUuid);
        if (!(raw instanceof NpcEntity npc) || !npc.isAlive()) {
            fixture.cleanup(level);
            helper.fail("railway patrol NPC disappeared during movement test");
            return;
        }
        double dx = npc.getX() - tracker.lastX;
        double dy = npc.getY() - tracker.lastY;
        double dz = npc.getZ() - tracker.lastZ;
        double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
        tracker.maxStep = Math.max(tracker.maxStep, step);
        if (step > 0.0001D) tracker.moved = true;
        tracker.lastX = npc.getX();
        tracker.lastY = npc.getY();
        tracker.lastZ = npc.getZ();
        RailwayPatrolRecord current = fixture.patrolId == null ? null
                : fixture.data.railwayPatrol(fixture.patrolId).orElse(null);
        if (current == null) {
            fixture.cleanup(level);
            helper.fail("railway patrol record missing during movement test");
            return;
        }
        if (current.routeIndex() == 1) tracker.progressed = true;
        double distanceSqr = npc.distanceToSqr(destination.getX() + 0.5D,
                destination.getY() + 0.5D, destination.getZ() + 0.5D);
        if (distanceSqr <= RailwaySecurityService.ARRIVAL_DISTANCE_SQR) {
            if (!tracker.moved || !tracker.progressed
                    || npc.blockPosition().distSqr(start) < 4.0D) {
                fixture.cleanup(level);
                helper.fail("railway patrol did not progress along route: moved=" + tracker.moved
                        + " progressed=" + tracker.progressed + " pos=" + npc.blockPosition());
                return;
            }
            if (tracker.maxStep > 1.0D) {
                fixture.cleanup(level);
                helper.fail("railway patrol moved by an implausible per-tick step: "
                        + tracker.maxStep);
                return;
            }
            try {
                fixture.security.releasePatrol(fixture.patrolId, level.getGameTime(),
                        "gametest complete");
            } catch (Exception e) {
                fixture.cleanup(level);
                helper.fail("railway patrol release failed: " + e.getMessage());
                return;
            }
            RailwayPatrolRecord released = fixture.data.railwayPatrol(fixture.patrolId)
                    .orElseThrow();
            if (released.status() != RailwayPatrolStatus.RELEASED) {
                fixture.cleanup(level);
                helper.fail("railway patrol release did not persist");
                return;
            }
            fixture.cleanup(level);
            helper.succeed();
            return;
        }
        if (attempt >= 160) {
            fixture.cleanup(level);
            helper.fail("railway patrol did not arrive within bounds at "
                    + npc.blockPosition() + " maxStep=" + tracker.maxStep);
            return;
        }
        helper.runAfterDelay(1, () -> pollPatrolTravel(helper, fixture, npcUuid, start,
                destination, attempt + 1, tracker));
    }

    @GameTest(template = "gametest_large_empty", batch = "z_railway", timeoutTicks = 160, required = true)
    public static void hostileObservationCreatesDedupesAndResolvesIncident(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        long oldDayTime = level.getDayTime();
        level.setDayTime(1000L);
        BlockPos base = helper.absolutePos(new BlockPos(2, 2, 2));
        buildFloor(level, base);
        int baseX = base.getX();
        int baseY = base.getY();
        int baseZ = base.getZ();
        UUID townId = addTown(data, level, new BlockPos(baseX, baseY, baseZ), "GT_RailHostile");
        BlockPos guardPos = new BlockPos(baseX + 2, baseY + 1, baseZ + 2);
        NpcRecord created = npcService.create(townId, "GT_RailHostileGuard", level, guardPos, 1L);
        Fixture fixture = new Fixture(data, npcService, townId, created.id());
        Zombie zombie = null;
        try {
            NpcService.ActionResult spawned = npcService.spawn(level.getServer(), created.id());
            if (!spawned.success()) {
                helper.fail("hostile observation NPC spawn failed: " + spawned.message());
                return;
            }
            NpcRecord record = data.npc(created.id()).orElseThrow();
            Entity raw = record.entityUuid() == null ? null : level.getEntity(record.entityUuid());
            if (!(raw instanceof NpcEntity guard)) {
                helper.fail("hostile observation NPC entity was missing");
                return;
            }
            FactionCombatRuntime.start(data);
            RailwaySecurityService security = useSecurity(data, level, fixture);
            RailwayPatrolRecord patrol = security.assignPatrol(townId, created.id(),
                    List.of(guardPos, guardPos.offset(2, 0, 0)), level.getGameTime());
            fixture.patrolId = patrol.id();
            UUID infraId = UUID.randomUUID();
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    RailwayInfrastructureKind.TRACK_SECTION, townId, BLOC.toString(),
                    level.dimension(), guardPos.offset(1, 0, 0), null,
                    RailwayInfrastructureStatus.OPERATIONAL, 1L, 1L, 1L, 1L, "test"));
            fixture.infraId = infraId;

            zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) {
                helper.fail("could not create hostile zombie for patrol observation");
                return;
            }
            zombie.moveTo(guardPos.getX() + 4.5D, guardPos.getY(), guardPos.getZ() + 0.5D,
                    0.0F, 0.0F);
            if (!level.addFreshEntity(zombie)) {
                helper.fail("could not add hostile zombie to the level");
                return;
            }
            long tick = Math.max(10L, level.getGameTime());
            security.poll(tick);
            List<RailwayIncidentRecord> hostileIncidents = data.railwayIncidents().stream()
                    .filter(incident -> incident.type() == RailwayIncidentType.HOSTILE_PRESENCE)
                    .toList();
            if (hostileIncidents.size() != 1) {
                helper.fail("expected one HOSTILE_PRESENCE incident, found "
                        + hostileIncidents.size());
                return;
            }
            RailwayIncidentRecord incident = hostileIncidents.getFirst();
            fixture.incidentId = incident.id();
            if (incident.status() != RailwayIncidentStatus.OPEN
                    || incident.severity() != RailwayIncidentSeverity.HIGH
                    || incident.source() != RailwayIncidentSource.PATROL_OBSERVATION
                    || !infraId.equals(incident.infrastructureId())
                    || !patrol.id().equals(incident.referenceId())
                    || !townId.equals(incident.settlementId())
                    || !level.dimension().equals(incident.dimension())) {
                helper.fail("hostile incident fields are incorrect: " + incident);
                return;
            }
            if (!incident.message().contains("hostile presence observed by railway patrol")
                    || incident.message().contains(zombie.getUUID().toString())
                    || incident.message().contains(zombie.getName().getString())) {
                helper.fail("hostile incident leaked entity identity: " + incident.message());
                return;
            }
            security.poll(tick);
            if (data.railwayIncidents().stream()
                    .filter(i -> i.type() == RailwayIncidentType.HOSTILE_PRESENCE).count() != 1) {
                helper.fail("second patrol poll duplicated the hostile incident");
                return;
            }
            zombie.discard();
            security.poll(tick + 1L);
            RailwayIncidentRecord resolved = data.railwayIncident(incident.id()).orElseThrow();
            if (resolved.status() != RailwayIncidentStatus.RESOLVED
                    || !RailwaySecurityService.HOSTILE_RESOLUTION.equals(resolved.resolution())
                    || resolved.resolvedTick() < resolved.detectedTick()) {
                helper.fail("hostile incident did not resolve after hostile removal: " + resolved);
                return;
            }
            security.poll(tick + 2L);
            if (data.railwayIncidents().stream()
                    .filter(i -> i.type() == RailwayIncidentType.HOSTILE_PRESENCE).count() != 1) {
                helper.fail("resolved hostile incident was recreated or duplicated");
                return;
            }
            helper.succeed();
        } finally {
            if (zombie != null) zombie.discard();
            fixture.cleanup(level);
            level.setDayTime(oldDayTime);
        }
    }

    @GameTest(template = "gametest_large_empty", batch = "z_railway", timeoutTicks = 160, required = true)
    public static void npcDeathReleasesRailwayPatrolOnce(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        long oldDayTime = level.getDayTime();
        level.setDayTime(1000L);
        BlockPos base = helper.absolutePos(new BlockPos(2, 2, 2));
        buildFloor(level, base);
        int baseX = base.getX();
        int baseY = base.getY();
        int baseZ = base.getZ();
        UUID townId = addTown(data, level, new BlockPos(baseX, baseY, baseZ), "GT_RailDeath");
        BlockPos home = new BlockPos(baseX + 2, baseY + 1, baseZ + 2);
        NpcRecord created = npcService.create(townId, "GT_RailDeathGuard", level, home, 1L);
        Fixture fixture = new Fixture(data, npcService, townId, created.id());
        try {
            NpcService.ActionResult spawned = npcService.spawn(level.getServer(), created.id());
            if (!spawned.success()) {
                helper.fail("death release NPC spawn failed: " + spawned.message());
                return;
            }
            NpcRecord record = data.npc(created.id()).orElseThrow();
            Entity raw = record.entityUuid() == null ? null : level.getEntity(record.entityUuid());
            if (!(raw instanceof NpcEntity guard)) {
                helper.fail("death release NPC entity was missing");
                return;
            }
            RailwaySecurityService security = useSecurity(data, level, fixture);
            RailwayPatrolRecord patrol = security.assignPatrol(townId, created.id(),
                    List.of(home, home.offset(2, 0, 0)), Math.max(10L, level.getGameTime()));
            fixture.patrolId = patrol.id();
            guard.hurt(level.damageSources().genericKill(), 100000.0F);
            if (guard.isAlive()) {
                guard.kill();
            }
            RailwayPatrolRecord released = data.railwayPatrol(patrol.id()).orElseThrow();
            if (released.status() != RailwayPatrolStatus.RELEASED
                    || !"npc died".equals(released.message())) {
                helper.fail("NPC death hook did not release the railway patrol: " + released);
                return;
            }
            if (RailwaySecurityService.hasActiveDuty(data, created.id())) {
                helper.fail("dead NPC still has active railway duty");
                return;
            }
            security.poll(Math.max(11L, level.getGameTime()));
            long matching = data.railwayPatrols().stream()
                    .filter(record2 -> created.id().equals(record2.npcId())).count();
            if (matching != 1) {
                helper.fail("death release duplicated patrol records: " + matching);
                return;
            }
            if (data.railwayPatrol(patrol.id()).orElseThrow().status()
                    != RailwayPatrolStatus.RELEASED) {
                helper.fail("released patrol changed status after poll");
                return;
            }
            helper.succeed();
        } finally {
            fixture.cleanup(level);
            level.setDayTime(oldDayTime);
        }
    }
}
