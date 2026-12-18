// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.production.ProductionSiteService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generation 2.10 railway security patrols and maintenance-worker duty. Assignments are durable
 * domain records; physical NPCs move only through their real path navigation goal and hostile
 * observation is limited to loaded entities around loaded patrol guards.
 */
public final class RailwaySecurityService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwaySecurityService.class);
    public static final double ARRIVAL_DISTANCE_SQR = 2.25D;
    public static final int MAX_PATROLS_PER_PASS = 8;
    public static final double HOSTILE_OBSERVATION_RADIUS = 16.0D;
    public static final double INFRASTRUCTURE_MATCH_RADIUS = 48.0D;
    public static final String HOSTILE_RESOLUTION =
            "no hostile presence observed in loaded patrol scan";
    private static final int MAX_ROUTE_COORDINATE = 30_000_000;
    private static final int MIN_ROUTE_Y = -2048;
    private static final int MAX_ROUTE_Y = 2048;
    private static RailwaySecurityService current;

    private final MinecraftServer server;
    private final NewFrontiersWorldData data;
    private boolean active = true;
    private String pollCursor = "";
    private long passes;
    private int lastPassWork;
    private long lastPassNanos;
    private long patrolsAssigned;
    private long patrolsReleased;
    private long maintenanceWorkersCleared;
    private long incidentsCreated;
    private long incidentsResolved;

    public RailwaySecurityService(MinecraftServer server, NewFrontiersWorldData data) {
        this.server = server;
        this.data = Objects.requireNonNull(data, "data");
    }

    public static Optional<RailwaySecurityService> current() {
        return Optional.ofNullable(current);
    }

    public void start() {
        active = true;
        current = this;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public static boolean hasActiveDuty(NewFrontiersWorldData data, UUID npcId) {
        if (data == null || npcId == null) {
            return false;
        }
        for (RailwayPatrolRecord patrol : data.railwayPatrols()) {
            if (patrol.status() == RailwayPatrolStatus.ACTIVE && npcId.equals(patrol.npcId())) {
                return true;
            }
        }
        for (RailwayMaintenanceRecord maintenance : data.railwayMaintenances()) {
            if (maintenance.status().isActive() && npcId.equals(maintenance.workerNpcId())) {
                return true;
            }
        }
        return false;
    }

    public boolean hasActiveDuty(UUID npcId) {
        return hasActiveDuty(data, npcId);
    }

    public RailwayPatrolRecord assignPatrol(UUID settlementId, UUID npcId, List<BlockPos> route,
            long tick) throws SettlementDataException {
        if (!data.isWritable()) {
            throw new SettlementDataException("railway data is read-only");
        }
        if (tick < 0L) {
            throw new SettlementDataException("railway patrol tick must not be negative");
        }
        if (settlementId == null) {
            throw new SettlementDataException("railway patrol settlement is required");
        }
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (!data.isSettlementActive(settlementId)) {
            throw new SettlementDataException("settlement is not active: " + settlementId);
        }
        if (npcId == null) {
            throw new SettlementDataException("railway patrol NPC is required");
        }
        NpcRecord npc = data.npc(npcId)
                .orElseThrow(() -> new SettlementDataException("unknown NPC: " + npcId));
        if (!npc.isAlive()) {
            throw new SettlementDataException("NPC is dead: " + npcId);
        }
        if (!npc.isResident()) {
            throw new SettlementDataException("temporary escort cannot be assigned to railway patrol");
        }
        if (!settlementId.equals(npc.settlementId())) {
            throw new SettlementDataException("NPC is not a resident of the settlement");
        }
        if (!npc.dimension().equals(settlement.dimension())) {
            throw new SettlementDataException("NPC dimension does not match the settlement");
        }
        if (NpcRecord.CARAVAN_ESCORT_PROFESSION.equals(npc.professionId())
                || npc.isTemporaryEscort()) {
            throw new SettlementDataException("NPC is busy with a trade caravan escort");
        }
        List<BlockPos> validatedRoute = validateRoute(route);
        if (hasActivePatrol(npcId)) {
            throw new SettlementDataException("NPC already has an active railway patrol");
        }
        if (isActiveMaintenanceWorker(npcId)) {
            throw new SettlementDataException("NPC is assigned to active railway maintenance");
        }
        if (ProductionSiteService.isProductionWorker(data, npcId)) {
            throw new SettlementDataException("NPC is assigned to a production site");
        }
        for (WorkerAssignment assignment : data.workers()) {
            if (npcId.equals(assignment.npcId())
                    && assignment.status() != WorkerAssignment.Status.RELEASED) {
                throw new SettlementDataException(
                        "NPC holds an active construction worker assignment");
            }
        }

        String previousProfession = npc.professionId();
        data.updateNpc(npc.withProfession(NpcRole.RAILWAY_GUARD_PROFESSION));
        RailwayPatrolRecord record = new RailwayPatrolRecord(
                UUID.randomUUID(),
                npcId,
                settlementId,
                settlement.blocId(),
                npc.dimension(),
                validatedRoute,
                0,
                RailwayPatrolStatus.ACTIVE,
                tick,
                tick,
                tick,
                "railway patrol assigned");
        try {
            data.addRailwayPatrol(record);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                NpcRecord latest = data.npc(npcId).orElse(npc);
                data.updateNpc(latest.withProfession(previousProfession));
            } catch (SettlementDataException | RuntimeException restoreError) {
                e.addSuppressed(restoreError);
            }
            if (e instanceof SettlementDataException sde) {
                throw sde;
            }
            throw new SettlementDataException("could not persist railway patrol: " + e.getMessage(), e);
        }
        patrolsAssigned++;
        return record;
    }

    private static List<BlockPos> validateRoute(List<BlockPos> route) throws SettlementDataException {
        if (route == null || route.isEmpty()) {
            throw new SettlementDataException("railway patrol route must not be empty");
        }
        if (route.size() > RailwayPatrolRecord.MAX_ROUTE_POINTS) {
            throw new SettlementDataException("railway patrol route exceeds "
                    + RailwayPatrolRecord.MAX_ROUTE_POINTS + " points");
        }
        List<BlockPos> copy = new ArrayList<>(route.size());
        Set<BlockPos> unique = new HashSet<>();
        for (BlockPos point : route) {
            if (point == null) {
                throw new SettlementDataException("railway patrol route position is required");
            }
            if (!unique.add(point)) {
                throw new SettlementDataException("railway patrol route positions must be unique");
            }
            if (Math.abs((long) point.getX()) > MAX_ROUTE_COORDINATE
                    || Math.abs((long) point.getZ()) > MAX_ROUTE_COORDINATE
                    || point.getY() < MIN_ROUTE_Y || point.getY() > MAX_ROUTE_Y) {
                throw new SettlementDataException("railway patrol route position is out of bounds");
            }
            copy.add(point.immutable());
        }
        return List.copyOf(copy);
    }

    private boolean hasActivePatrol(UUID npcId) {
        for (RailwayPatrolRecord patrol : data.railwayPatrols()) {
            if (patrol.status() == RailwayPatrolStatus.ACTIVE && npcId.equals(patrol.npcId())) {
                return true;
            }
        }
        return false;
    }

    private boolean isActiveMaintenanceWorker(UUID npcId) {
        for (RailwayMaintenanceRecord maintenance : data.railwayMaintenances()) {
            if (maintenance.status().isActive() && npcId.equals(maintenance.workerNpcId())) {
                return true;
            }
        }
        return false;
    }

    public RailwayPatrolRecord releasePatrol(UUID patrolId, long tick, String reason)
            throws SettlementDataException {
        RailwayPatrolRecord record = data.railwayPatrol(patrolId)
                .orElseThrow(() -> new SettlementDataException("unknown railway patrol: " + patrolId));
        if (record.status() == RailwayPatrolStatus.RELEASED) {
            return record;
        }
        RailwayPatrolRecord released = record.released(Math.max(0L, tick),
                boundedMessage(reason, "released"));
        data.updateRailwayPatrol(released);
        stopNavigation(record.npcId(), record.dimension());
        restoreGuardProfession(record.npcId());
        resolveOpenHostileIncidentsForPatrol(record.id(), Math.max(0L, tick),
                "railway patrol released; hostile presence requires re-observation");
        patrolsReleased++;
        return released;
    }

    private void restoreGuardProfession(UUID npcId) {
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || !npc.isAlive() || !npc.isResident()) {
            return;
        }
        if (!NpcRole.RAILWAY_GUARD_PROFESSION.equals(npc.professionId())) {
            return;
        }
        try {
            data.updateNpc(npc.withProfession(NpcRecord.NO_PROFESSION));
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not clear railway guard profession for {}: {}", npcId, e.getMessage());
        }
    }

    private void resolveOpenHostileIncidentsForPatrol(UUID patrolId, long tick, String resolution) {
        if (patrolId == null) {
            return;
        }
        for (RailwayIncidentRecord incident : List.copyOf(data.railwayIncidents())) {
            if (incident.status() != RailwayIncidentStatus.OPEN
                    || incident.type() != RailwayIncidentType.HOSTILE_PRESENCE
                    || incident.source() != RailwayIncidentSource.PATROL_OBSERVATION) {
                continue;
            }
            if (!patrolId.equals(incident.referenceId())) {
                continue;
            }
            try {
                data.updateRailwayIncident(incident.resolved(Math.max(tick, incident.detectedTick()),
                        resolution));
                incidentsResolved++;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not resolve patrol incident {} after patrol release: {}",
                        incident.id(), e.getMessage());
            }
        }
    }

    private static String boundedMessage(String value, String fallback) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            text = fallback;
        }
        if (text.length() > RailwayPatrolRecord.MAX_MESSAGE_LENGTH) {
            text = text.substring(0, RailwayPatrolRecord.MAX_MESSAGE_LENGTH);
        }
        return text;
    }

    public Optional<RailwayPatrolRecord> assignmentForNpc(UUID npcId) {
        if (npcId == null) {
            return Optional.empty();
        }
        return data.railwayPatrolForNpc(npcId)
                .filter(record -> record.status() == RailwayPatrolStatus.ACTIVE);
    }

    public List<RailwayPatrolRecord> list() {
        return data.railwayPatrols();
    }

    public void poll(long tick) {
        if (!active) {
            return;
        }
        long start = System.nanoTime();
        long safeTick = Math.max(0L, tick);
        int work = 0;
        try {
            List<UUID> activeIds = data.railwayPatrols().stream()
                    .filter(record -> record.status() == RailwayPatrolStatus.ACTIVE)
                    .map(RailwayPatrolRecord::id)
                    .sorted(Comparator.comparing(UUID::toString))
                    .toList();
            List<UUID> batch = nextFairBatch(activeIds, pollCursor, MAX_PATROLS_PER_PASS);
            if (!batch.isEmpty()) {
                pollCursor = batch.getLast().toString();
            }
            for (UUID id : batch) {
                work++;
                try {
                    processPatrol(id, safeTick);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Railway patrol security poll failed for {}", id, e);
                }
            }
        } finally {
            passes++;
            lastPassWork = work;
            lastPassNanos = Math.max(0L, System.nanoTime() - start);
        }
    }

    private static List<UUID> nextFairBatch(Collection<UUID> ids, String cursor, int limit) {
        if (ids == null || ids.isEmpty() || limit <= 0) {
            return List.of();
        }
        String after = cursor == null ? "" : cursor;
        List<UUID> sorted = ids.stream()
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        List<UUID> batch = new ArrayList<>(Math.min(limit, sorted.size()));
        for (UUID id : sorted) {
            if (batch.size() >= limit) break;
            if (id.toString().compareTo(after) > 0) batch.add(id);
        }
        if (batch.size() < limit) {
            for (UUID id : sorted) {
                if (batch.size() >= limit) break;
                if (!batch.contains(id)) batch.add(id);
            }
        }
        return List.copyOf(batch);
    }

    private void processPatrol(UUID patrolId, long tick) throws SettlementDataException {
        RailwayPatrolRecord patrol = data.railwayPatrol(patrolId).orElse(null);
        if (patrol == null || patrol.status() != RailwayPatrolStatus.ACTIVE) {
            return;
        }
        String invalid = invalidReason(patrol);
        if (invalid != null) {
            releasePatrol(patrol.id(), tick, invalid);
            return;
        }
        NpcRecord npc = data.npc(patrol.npcId()).orElse(null);
        if (npc == null) {
            return;
        }
        if (server == null) {
            return;
        }
        ServerLevel level = server.getLevel(patrol.dimension());
        if (level == null) {
            return;
        }
        NpcEntity entity = loadedNpcEntity(level, npc);
        if (entity == null || !entity.isAlive() || !level.isLoaded(entity.blockPosition())) {
            // Unloaded or absent physical projections are unknown, never resolved/observed.
            return;
        }
        BlockPos entityPos = entity.blockPosition();
        AABB area = new AABB(entityPos).inflate(HOSTILE_OBSERVATION_RADIUS);
        List<LivingEntity> hostiles = level.getEntitiesOfClass(LivingEntity.class, area,
                candidate -> candidate != entity
                        && candidate.isAlive()
                        && !candidate.isSpectator()
                        && FactionCombatRuntime.isValidCombatTarget(entity, candidate));
        RailwayInfrastructureRecord infrastructure = nearestInfrastructure(patrol, entityPos);
        if (!hostiles.isEmpty()) {
            boolean existing = false;
            for (RailwayIncidentRecord incident : data.railwayIncidents()) {
                if (incident.status() != RailwayIncidentStatus.OPEN
                        || incident.type() != RailwayIncidentType.HOSTILE_PRESENCE
                        || incident.source() != RailwayIncidentSource.PATROL_OBSERVATION) {
                    continue;
                }
                if (infrastructure != null) {
                    existing = infrastructure.id().equals(incident.infrastructureId());
                } else {
                    existing = incident.infrastructureId() == null
                            && patrol.id().equals(incident.referenceId());
                }
                if (existing) {
                    break;
                }
            }
            if (!existing) {
                String message = infrastructure == null
                        ? "hostile presence observed by railway patrol near patrol route"
                        : "hostile presence observed by railway patrol near "
                                + infrastructure.kind().name().toLowerCase(Locale.ROOT);
                RailwayIncidentRecord incident = new RailwayIncidentRecord(
                        UUID.randomUUID(),
                        RailwayIncidentType.HOSTILE_PRESENCE,
                        RailwayIncidentSeverity.HIGH,
                        RailwayIncidentSource.PATROL_OBSERVATION,
                        RailwayIncidentStatus.OPEN,
                        infrastructure == null ? null : infrastructure.id(),
                        patrol.id(),
                        patrol.settlementId(),
                        patrol.factionId(),
                        patrol.dimension(),
                        entityPos,
                        tick,
                        0L,
                        tick,
                        tick,
                        message,
                        "");
                data.addRailwayIncident(incident);
                incidentsCreated++;
            }
            return;
        }
        for (RailwayIncidentRecord incident : data.railwayIncidents()) {
            if (incident.status() != RailwayIncidentStatus.OPEN
                    || incident.type() != RailwayIncidentType.HOSTILE_PRESENCE
                    || incident.source() != RailwayIncidentSource.PATROL_OBSERVATION) {
                continue;
            }
            boolean matches;
            if (infrastructure != null) {
                matches = infrastructure.id().equals(incident.infrastructureId());
            } else {
                matches = incident.infrastructureId() == null
                        && patrol.id().equals(incident.referenceId());
            }
            if (!matches) {
                continue;
            }
            long resolvedTick = Math.max(tick, incident.detectedTick());
            data.updateRailwayIncident(incident.resolved(resolvedTick, HOSTILE_RESOLUTION));
            incidentsResolved++;
        }
    }

    private String invalidReason(RailwayPatrolRecord patrol) {
        NpcRecord npc = data.npc(patrol.npcId()).orElse(null);
        if (npc == null) {
            return "npc missing";
        }
        if (!npc.isAlive()) {
            return "npc dead";
        }
        if (!npc.isResident()) {
            return "npc is not a resident";
        }
        if (!patrol.settlementId().equals(npc.settlementId())) {
            return "npc settlement changed";
        }
        if (!patrol.dimension().equals(npc.dimension())) {
            return "npc dimension changed";
        }
        SettlementRecord settlement = data.get(patrol.settlementId()).orElse(null);
        if (settlement == null) {
            return "settlement missing";
        }
        if (!data.isSettlementActive(patrol.settlementId())) {
            return "settlement inactive";
        }
        if (!patrol.factionId().equals(settlement.blocId())) {
            return "settlement ownership changed";
        }
        if (!NpcRole.RAILWAY_GUARD_PROFESSION.equals(npc.professionId())) {
            return "npc profession changed";
        }
        return null;
    }

    @Nullable
    private RailwayInfrastructureRecord nearestInfrastructure(RailwayPatrolRecord patrol,
            BlockPos entityPos) {
        double limitSqr = INFRASTRUCTURE_MATCH_RADIUS * INFRASTRUCTURE_MATCH_RADIUS;
        RailwayInfrastructureRecord best = null;
        double bestDistance = Double.MAX_VALUE;
        for (RailwayInfrastructureRecord infrastructure : data.railwayInfrastructures()) {
            if (!patrol.dimension().equals(infrastructure.dimension())) {
                continue;
            }
            double distance = entityPos.distSqr(infrastructure.anchor());
            if (distance > limitSqr) {
                continue;
            }
            if (best == null || distance < bestDistance
                    || (distance == bestDistance
                            && infrastructure.id().toString().compareTo(best.id().toString()) < 0)) {
                best = infrastructure;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static NpcEntity loadedNpcEntity(ServerLevel level, NpcRecord npc) {
        if (npc == null || npc.entityUuid() == null) {
            return null;
        }
        Entity entity = level.getEntity(npc.entityUuid());
        if (entity instanceof NpcEntity npcEntity && npc.id().equals(npcEntity.getNpcId())) {
            return npcEntity;
        }
        return null;
    }

    public void onNpcDeath(UUID npcId, long tick) {
        releaseDuty(npcId, tick, "npc died");
    }

    public void onNpcRemoved(UUID npcId, long tick) {
        releaseDuty(npcId, tick, "npc removed");
    }

    private void releaseDuty(UUID npcId, long tick, String reason) {
        if (npcId == null) {
            return;
        }
        long safeTick = Math.max(0L, tick);
        for (RailwayPatrolRecord patrol : List.copyOf(data.railwayPatrols())) {
            if (patrol.status() == RailwayPatrolStatus.ACTIVE && npcId.equals(patrol.npcId())) {
                try {
                    releasePatrol(patrol.id(), safeTick, reason);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Could not release railway patrol {} for {}", patrol.id(), npcId, e);
                }
            }
        }
        for (RailwayMaintenanceRecord maintenance : List.copyOf(data.railwayMaintenances())) {
            if (maintenance.status().isActive() && npcId.equals(maintenance.workerNpcId())) {
                try {
                    data.updateRailwayMaintenance(
                            maintenance.withWorkerNpcId(null, safeTick, maintenance.message()));
                    maintenanceWorkersCleared++;
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Could not clear railway maintenance worker for {} on {}",
                            npcId, maintenance.id(), e);
                }
            }
        }
        stopNavigation(npcId, null);
    }

    private void stopNavigation(UUID npcId, @Nullable ResourceKey<Level> dimension) {
        if (server == null || npcId == null) {
            return;
        }
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || npc.entityUuid() == null) {
            return;
        }
        ServerLevel level = server.getLevel(dimension == null ? npc.dimension() : dimension);
        if (level == null) {
            return;
        }
        Entity entity = level.getEntity(npc.entityUuid());
        if (entity instanceof NpcEntity npcEntity && npcId.equals(npcEntity.getNpcId())) {
            npcEntity.getNavigation().stop();
        }
    }

    public Optional<BlockPos> dutyTarget(NpcEntity npc) {
        if (npc == null || npc.getNpcId() == null) {
            return Optional.empty();
        }
        UUID npcId = npc.getNpcId();
        ResourceKey<Level> dimension = npc.level() == null ? null : npc.level().dimension();
        Optional<RailwayPatrolRecord> patrol = assignmentForNpc(npcId);
        if (patrol.isPresent()) {
            RailwayPatrolRecord record = patrol.get();
            if (dimension != null && !record.dimension().equals(dimension)) {
                return Optional.empty();
            }
            if (record.routeIndex() < 0 || record.routeIndex() >= record.route().size()) {
                return Optional.empty();
            }
            return Optional.of(record.route().get(record.routeIndex()));
        }
        return data.railwayMaintenances().stream()
                .filter(maintenance -> maintenance.status().isActive()
                        && npcId.equals(maintenance.workerNpcId())
                        && (dimension == null || maintenance.dimension().equals(dimension)))
                .sorted(Comparator.comparing(maintenance -> maintenance.id().toString()))
                .map(RailwayMaintenanceRecord::anchor)
                .findFirst();
    }

    public void onGoalArrival(NpcEntity npc, long tick) {
        if (npc == null || npc.getNpcId() == null || npc.level() == null) {
            return;
        }
        Optional<RailwayPatrolRecord> found = assignmentForNpc(npc.getNpcId());
        if (found.isEmpty()) {
            // Maintenance workers stand at their anchor; advancement is owned elsewhere.
            return;
        }
        RailwayPatrolRecord patrol = found.get();
        if (!patrol.dimension().equals(npc.level().dimension())) {
            return;
        }
        if (patrol.routeIndex() < 0 || patrol.routeIndex() >= patrol.route().size()) {
            return;
        }
        BlockPos target = patrol.route().get(patrol.routeIndex());
        double distance = npc.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D,
                target.getZ() + 0.5D);
        if (distance > ARRIVAL_DISTANCE_SQR) {
            return;
        }
        int nextIndex = (patrol.routeIndex() + 1) % patrol.route().size();
        RailwayPatrolRecord updated = patrol.withRouteIndex(nextIndex, Math.max(0L, tick),
                patrol.message());
        try {
            data.updateRailwayPatrol(updated);
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not advance railway patrol {}: {}", patrol.id(), e.getMessage());
        }
    }

    public boolean isOnPatrol(NpcEntity npc) {
        return npc != null && npc.getNpcId() != null && assignmentForNpc(npc.getNpcId()).isPresent();
    }

    public String metricsSummary() {
        return "passes=" + passes
                + " lastPassMs=" + String.format(Locale.ROOT, "%.3f", lastPassNanos / 1_000_000.0)
                + " lastPassWork=" + lastPassWork
                + " patrols=" + data.railwayPatrols().size()
                + " activePatrols=" + data.railwayPatrols().stream()
                        .filter(record -> record.status() == RailwayPatrolStatus.ACTIVE).count()
                + " assigned=" + patrolsAssigned
                + " released=" + patrolsReleased
                + " maintenanceWorkersCleared=" + maintenanceWorkersCleared
                + " incidentsCreated=" + incidentsCreated
                + " incidentsResolved=" + incidentsResolved;
    }
}
