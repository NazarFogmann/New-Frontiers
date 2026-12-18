// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.protection.ProtectionService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementPopulationService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-authoritative daily-life schedules, bounded worksite/bed assignment, reservations,
 * sleeping and client sync. Phase and assignment state is persisted in schema 16; movement is
 * performed by {@link NpcDailyRoutineGoal} using real PathNavigation, never teleportation.
 */
public final class DailyLifeService {
    private static final Logger LOGGER = LoggerFactory.getLogger(DailyLifeService.class);
    public static final String TASK_KEY = "dailylife:tick";
    public static final double WORK_ARRIVAL_DISTANCE_SQR = 2.25D;
    public static final double BED_ARRIVAL_DISTANCE_SQR = 6.25D;
    private static final int BED_CACHE_TICKS = 100;
    private static final int RESERVATION_CLEANUP_LIMIT = 256;
    private static final int MAX_RELEASED_BED_RESERVATIONS = 256;

    private static DailyLifeService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private boolean active = true;
    private int cursor;
    private int reservationCursor;
    private long lastPassNanos;
    private int lastPassWork;
    private long passes;
    private long workTransitions;
    private long sleepTransitions;
    private long bedDiscoveries;
    private long bedAttempts;
    private long pathFailures;
    private long noWorkAssignments;
    private long noBedAssignments;
    private final Map<String, BedCache> bedCache = new LinkedHashMap<>();
    // Transient path-failure backoff so an unreachable destination is not recomputed every pass.
    private final Map<String, Long> failedWorksitesUntil = new LinkedHashMap<>();
    private final Map<String, Long> failedBedsUntil = new LinkedHashMap<>();
    private final Map<UUID, Long> combatHoldUntil = new LinkedHashMap<>();

    private record BedCache(long expiresAtTick, List<BlockPos> beds) {
    }

    private DailyLifeService(SettlementService settlements, MinecraftServer server,
                             SimulationScheduler scheduler) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.server = server;
        this.scheduler = scheduler;
    }

    public static DailyLifeService start(SettlementService settlements, MinecraftServer server,
                                         SimulationScheduler scheduler) {
        DailyLifeService service = new DailyLifeService(settlements, server, scheduler);
        current = service;
        if (scheduler != null) service.schedule();
        LOGGER.info("Daily life service ready: schedules={}, reservations={}",
                service.data.dailySchedules().size(), service.data.bedReservations().size());
        return service;
    }

    public static Optional<DailyLifeService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public long sessionTick() {
        return server == null ? 0L : server.getTickCount();
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(Math.max(5, NewFrontiersConfig.SCHEDULE_INTERVAL_TICKS.get()), 8,
                TASK_KEY, "dailylife", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            reconcilePass();
        } catch (RuntimeException e) {
            LOGGER.error("Daily life reconciliation pass failed", e);
        } finally {
            schedule();
        }
    }

    public synchronized void reconcilePass() {
        long start = System.nanoTime();
        int work = 0;
        try {
            work = reconcilePassInternal();
            passes++;
        } finally {
            lastPassWork = work;
            lastPassNanos = Math.max(0L, System.nanoTime() - start);
        }
    }

    private int reconcilePassInternal() {
        long tick = now();
        cleanupReservations(tick);
        enforceWorksiteCapacity(tick);
        enforceHousingCapacity(tick);
        List<NpcRecord> npcs = new ArrayList<>(data.npcs());
        npcs.sort(Comparator.comparing(record -> record.id().toString()));
        if (npcs.isEmpty()) return 0;
        int limit = Math.min(npcs.size(), Math.max(1, NewFrontiersConfig.SCHEDULE_MAX_NPCS_PER_PASS.get()));
        int first = cursor % npcs.size();
        int work = 0;
        for (int i = 0; i < limit; i++) {
            NpcRecord npc = npcs.get((first + i) % npcs.size());
            reconcileNpc(npc, tick);
            work++;
        }
        cursor = (first + limit) % npcs.size();
        return work;
    }

    record ReservationCleanupResult(int nextCursor, int checked, int released) {
    }

    /** Fair bounded reservation cleanup: round-robin over sorted keys, pruning released history. */
    static ReservationCleanupResult cleanupReservations(NewFrontiersWorldData data, int cursor, int limit,
            long tick) {
        List<BedReservationRecord> reservations = new ArrayList<>(data.bedReservations());
        reservations.sort(Comparator.comparing(BedReservationRecord::key));
        int total = reservations.size();
        if (total == 0) {
            pruneReleasedReservations(data);
            return new ReservationCleanupResult(0, 0, 0);
        }
        int perPass = Math.min(total, Math.max(1, limit));
        int start = Math.floorMod(cursor, total);
        int checked = 0;
        int released = 0;
        for (int i = 0; i < perPass; i++) {
            BedReservationRecord reservation = reservations.get((start + i) % total);
            checked++;
            if (!reservation.active()) continue;
            NpcRecord npc = data.npc(reservation.npcId()).orElse(null);
            if (npc == null || !npc.isAlive()) {
                releaseReservation(data, reservation, "npc_dead_or_removed", tick);
                released++;
            }
        }
        pruneReleasedReservations(data);
        return new ReservationCleanupResult((start + perPass) % total, checked, released);
    }

    static void pruneReleasedReservations(NewFrontiersWorldData data) {
        List<BedReservationRecord> released = new ArrayList<>();
        for (BedReservationRecord reservation : data.bedReservations()) {
            if (!reservation.active()) released.add(reservation);
        }
        if (released.size() <= MAX_RELEASED_BED_RESERVATIONS) return;
        released.sort(Comparator.comparingLong(BedReservationRecord::updatedTick).reversed()
                .thenComparing((BedReservationRecord reservation) -> reservation.key()));
        for (int i = MAX_RELEASED_BED_RESERVATIONS; i < released.size(); i++) {
            data.removeBedReservation(released.get(i).key());
        }
    }

    static void releaseReservation(NewFrontiersWorldData data, BedReservationRecord reservation, String reason,
            long tick) {
        if (reservation == null || !reservation.active()) return;
        if (data.npc(reservation.npcId()).isEmpty()) {
            // A reservation whose owning NPC no longer exists cannot be re-persisted under the
            // existing putBedReservation validation; remove the stale record directly.
            data.removeBedReservation(reservation.key());
            return;
        }
        try {
            data.putBedReservation(reservation.released(tick));
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not release bed reservation {}: {}", reservation.id(), e.getMessage());
        }
    }

    private void cleanupReservations(long tick) {
        ReservationCleanupResult result = cleanupReservations(data, reservationCursor,
                RESERVATION_CLEANUP_LIMIT, tick);
        reservationCursor = result.nextCursor();
        if (failedWorksitesUntil.size() > 512) {
            failedWorksitesUntil.entrySet().removeIf(e -> e.getValue() <= tick);
        }
        if (failedBedsUntil.size() > 512) {
            failedBedsUntil.entrySet().removeIf(e -> e.getValue() <= tick);
        }
        if (combatHoldUntil.size() > 512) {
            combatHoldUntil.entrySet().removeIf(e -> e.getValue() <= tick);
        }
    }

    private void reconcileNpc(NpcRecord npc, long tick) {
        if (!npc.isAlive()) {
            releaseBedForNpc(npc.id(), tick, false);
            return;
        }
        if (!npc.isResident()) {
            // Temporary escorts have no settlement routine, worksite or bed assignment.
            releaseBedForNpc(npc.id(), tick, false);
            data.removeDailySchedule(npc.id());
            return;
        }
        if (com.newfrontiers.production.ProductionSiteService.isProductionWorker(data, npc.id())) {
            // External production-site workers keep their canonical site bed reservations and do
            // not consume city worksite or daily schedules.
            data.removeDailySchedule(npc.id());
            return;
        }
        boolean railwayDuty = com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, npc.id());
        SettlementRecord settlement = data.get(npc.settlementId()).orElse(null);
        if (settlement == null) {
            releaseBedForNpc(npc.id(), tick, false);
            data.removeDailySchedule(npc.id());
            return;
        }
        if (!data.isSettlementActive(npc.settlementId())) {
            releaseBedForNpc(npc.id(), tick, false);
            DailyScheduleRecord existing = data.dailySchedule(npc.id()).orElse(null);
            if (existing != null) save(existing.withActivity(DailyActivity.IDLE,
                    DailyScheduleRecord.STATUS_SETTLEMENT_INACTIVE, tick));
            return;
        }
        ServerLevel level = server == null ? null : server.getLevel(npc.dimension());
        if (level == null) return;
        NpcEntity entity = loadedEntity(npc, level);
        SchedulePhase phase = SchedulePhase.fromDayTime(level.getDayTime());
        DailyScheduleRecord schedule = data.dailySchedule(npc.id()).orElse(null);
        if (schedule == null) {
            schedule = new DailyScheduleRecord(npc.id(), npc.settlementId(), settlement.blocId(),
                    DailyScheduleRecord.PROFILE_STANDARD, phase, DailyActivity.IDLE, null, null,
                    null, "", null, 1, tick, DailyScheduleRecord.STATUS_OK);
            save(schedule);
        } else {
            if (!npc.settlementId().equals(schedule.settlementId())
                    || !settlement.blocId().equals(schedule.factionId())) {
                schedule = new DailyScheduleRecord(npc.id(), npc.settlementId(), settlement.blocId(),
                        schedule.profile(), schedule.phase(), schedule.activity(), schedule.worksiteId(),
                        schedule.worksitePos(), schedule.bedReservationId(), schedule.bedDimension(),
                        schedule.bedPos(), schedule.revision() + 1, tick, schedule.status());
            }
            if (phase != schedule.phase()) {
                schedule = schedule.withPhase(phase, tick);
            }
            save(schedule);
        }
        // Validate the persisted bed even when the entity is unloaded, only if its chunk is loaded.
        if (schedule.hasBed()) {
            if (!validateBedReservation(npc, schedule, tick, entity)) {
                schedule = data.dailySchedule(npc.id()).orElse(schedule);
            }
        }
        if (entity == null) {
            syncNoEntity(npc, schedule);
            return;
        }
        syncEntityHydration(npc, schedule, entity);
        if (isCombatOverrideActive(entity, schedule, tick)) {
            if (entity.isSleeping()) {
                // Keep the active reservation so the NPC returns to its own bed after combat.
                entity.stopSleeping();
            }
            DailyScheduleRecord combat = schedule.withActivity(DailyActivity.COMBAT, schedule.status(), tick);
            save(combat);
            if (schedule.activity() != DailyActivity.COMBAT || entity.routineActivity() != DailyActivity.COMBAT) {
                applyDirective(entity, combat, null, null);
            }
            return;
        }
        if (railwayDuty) {
            // Active railway patrol/maintenance duty replaces building worksite assignment while
            // leaving home and bed routines intact.
            if (schedule.worksiteId() != null || schedule.worksitePos() != null) {
                schedule = schedule.withWorksite(null, null, DailyScheduleRecord.STATUS_OK, tick);
                save(schedule);
            }
        } else {
            NpcRole role = resolveRole(npc);
            // Worksite validation/reassignment is bounded to loaded buildings of the NPC's settlement.
            boolean worksiteValid = schedule.worksiteId() != null
                    && validateWorksite(npc, settlement, role, level, schedule, tick);
            if (!worksiteValid && schedule.worksiteId() != null) {
                schedule = schedule.withWorksite(null, null, DailyScheduleRecord.STATUS_OK, tick);
                save(schedule);
            }
            if (schedule.worksiteId() == null) {
                WorksiteAssignment assigned = findWorksite(npc, settlement, role, level, tick);
                if (assigned != null) {
                    schedule = schedule.withWorksite(assigned.buildingId(), assigned.position(),
                            DailyScheduleRecord.STATUS_OK, tick);
                    save(schedule);
                } else {
                    String unavailable = schedule.status().equals(DailyScheduleRecord.STATUS_PATH_UNAVAILABLE)
                            ? DailyScheduleRecord.STATUS_PATH_UNAVAILABLE : DailyScheduleRecord.STATUS_NO_WORKPLACE;
                    schedule = schedule.withWorksite(null, null, unavailable, tick);
                    save(schedule);
                }
            }
        }
        if (phase == SchedulePhase.NIGHT || phase == SchedulePhase.EVENING) {
            if (!schedule.hasBed()) {
                BedAssignment bed = findBed(npc, settlement, level, tick);
                if (bed != null) {
                    schedule = schedule.withBedReservation(bed.reservationId(), bed.dimensionId(),
                            bed.bedPos(), tick);
                    save(schedule);
                } else if (phase == SchedulePhase.NIGHT) {
                    String status = BedBlock.canSetSpawn(level)
                            ? DailyScheduleRecord.STATUS_NO_BED : DailyScheduleRecord.STATUS_DIMENSION_UNSAFE;
                    schedule = schedule.withStatus(status, tick);
                    save(schedule);
                }
            }
        }
        // Phase/activity and movement target selection.
        DailyActivity desired;
        BlockPos travelTarget = null;
        BlockPos bedTarget = null;
        String status = schedule.status();
        if (phase == SchedulePhase.MORNING || phase == SchedulePhase.WORK) {
            if (entity.isSleeping()) wake(entity);
            if (railwayDuty) {
                desired = DailyActivity.IDLE;
                status = DailyScheduleRecord.STATUS_OK;
            } else if (schedule.worksitePos() != null) {
                if (atPosition(entity, schedule.worksitePos(), WORK_ARRIVAL_DISTANCE_SQR)) {
                    desired = DailyActivity.WORKING;
                } else {
                    desired = DailyActivity.TRAVEL_TO_WORK;
                    travelTarget = schedule.worksitePos();
                }
                status = DailyScheduleRecord.STATUS_OK;
            } else {
                desired = DailyActivity.WORK_UNAVAILABLE;
                status = schedule.status().equals(DailyScheduleRecord.STATUS_PATH_UNAVAILABLE)
                        ? schedule.status() : DailyScheduleRecord.STATUS_NO_WORKPLACE;
            }
        } else if (phase == SchedulePhase.EVENING) {
            if (entity.isSleeping()) wake(entity);
            if (schedule.hasBed()) {
                bedTarget = schedule.bedPos();
                status = DailyScheduleRecord.STATUS_OK;
                if (atPosition(entity, bedTarget, BED_ARRIVAL_DISTANCE_SQR)) {
                    desired = DailyActivity.RESTING;
                } else {
                    desired = DailyActivity.TRAVEL_TO_BED;
                    travelTarget = bedStandTarget(level, bedTarget);
                    if (travelTarget == null) travelTarget = bedTarget;
                }
            } else {
                desired = DailyActivity.RESTING;
                travelTarget = safeHomeTarget(entity, npc, level);
                status = schedule.status().equals(DailyScheduleRecord.STATUS_DIMENSION_UNSAFE)
                        || schedule.status().equals(DailyScheduleRecord.STATUS_PATH_UNAVAILABLE)
                        ? schedule.status() : DailyScheduleRecord.STATUS_NO_BED;
            }
        } else { // NIGHT
            if (schedule.hasBed()) {
                bedTarget = schedule.bedPos();
                final BlockPos scheduledBed = bedTarget;
                if (entity.isSleeping() && entity.getSleepingPos().map(p -> p.equals(scheduledBed)).orElse(false)) {
                    desired = DailyActivity.SLEEPING;
                    status = DailyScheduleRecord.STATUS_OK;
                    if (!entity.isSleeping()) entity.startSleeping(bedTarget);
                } else if (atPosition(entity, bedTarget, BED_ARRIVAL_DISTANCE_SQR)) {
                    if (tryStartSleeping(entity, level, schedule, tick)) {
                        desired = DailyActivity.SLEEPING;
                        status = DailyScheduleRecord.STATUS_OK;
                    } else {
                        releaseBedForNpc(npc.id(), tick, true);
                        schedule = data.dailySchedule(npc.id()).orElse(schedule);
                        desired = DailyActivity.SLEEP_UNAVAILABLE;
                        status = DailyScheduleRecord.STATUS_NO_BED;
                    }
                } else {
                    if (entity.isSleeping()) wake(entity);
                    desired = DailyActivity.TRAVEL_TO_BED;
                    status = DailyScheduleRecord.STATUS_OK;
                    travelTarget = bedStandTarget(level, bedTarget);
                    if (travelTarget == null) travelTarget = bedTarget;
                }
            } else {
                if (entity.isSleeping()) wake(entity);
                desired = DailyActivity.SLEEP_UNAVAILABLE;
                travelTarget = safeHomeTarget(entity, npc, level);
                if (status.equals(DailyScheduleRecord.STATUS_OK)) {
                    status = BedBlock.canSetSpawn(level)
                            ? DailyScheduleRecord.STATUS_NO_BED : DailyScheduleRecord.STATUS_DIMENSION_UNSAFE;
                }
            }
        }
        if (desired == DailyActivity.SLEEP_UNAVAILABLE && schedule.activity() != DailyActivity.SLEEP_UNAVAILABLE) {
            noBedAssignments++;
        }
        if (desired == DailyActivity.WORK_UNAVAILABLE && schedule.activity() != DailyActivity.WORK_UNAVAILABLE) {
            noWorkAssignments++;
        }
        schedule = schedule.withActivity(desired, status, tick);
        save(schedule);
        applyDirective(entity, schedule, travelTarget, bedTarget);
    }

    private boolean atPosition(NpcEntity entity, BlockPos target, double distanceSqr) {
        if (target == null) return false;
        return entity.distanceToSqr(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5) <= distanceSqr;
    }

    private void wake(NpcEntity entity) {
        if (entity.isSleeping()) entity.stopSleeping();
        entity.getNavigation().stop();
    }

    private NpcRole resolveRole(NpcRecord npc) {
        ArmoryRecords.LoadoutRecord loadout = data.loadout(npc.id()).orElse(null);
        if (loadout != null && loadout.role() != null && !loadout.role().isBlank()) {
            return NpcRole.parse(loadout.role());
        }
        return NpcRole.fromProfession(npc.professionId());
    }

    // ---------------------------------------------------------------- worksite

    private record WorksiteAssignment(UUID buildingId, BlockPos position) {
    }

    private boolean validateWorksite(NpcRecord npc, SettlementRecord settlement, NpcRole role,
                                     ServerLevel level, DailyScheduleRecord schedule, long tick) {
        if (schedule.worksiteId() == null || schedule.worksitePos() == null
                || !npc.dimension().equals(level.dimension())) return false;
        BuildingInstance building = data.buildingsForSettlement(settlement.id()).stream()
                .filter(b -> b.id().equals(schedule.worksiteId())).findFirst().orElse(null);
        if (building == null) return false;
        BuildingDefinition def = BuildingRegistry.current().get(building.buildingId()).orElse(null);
        if (def == null || !roleCompatible(role, def) || def.workplaceJobs() <= 0) return false;
        if (!building.dimension().equals(npc.dimension())) return false;
        if (!withinWorksiteCapacity(npc.id(), building.id(), def.workplaceJobs())) return false;
        if (!level.isLoaded(schedule.worksitePos())) return true; // unloaded: do not discard
        return validStandingPosition(level, schedule.worksitePos());
    }

    private boolean withinWorksiteCapacity(UUID npcId, UUID worksiteId, int capacity) {
        List<UUID> holders = new ArrayList<>();
        for (DailyScheduleRecord other : data.dailySchedules()) {
            if (!worksiteId.equals(other.worksiteId())) continue;
            NpcRecord owner = data.npc(other.npcId()).orElse(null);
            if (owner == null || !owner.isAlive() || !owner.isResident()) continue;
            if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, other.npcId())) continue;
            holders.add(other.npcId());
        }
        return holdsWorksiteSlot(npcId, holders, capacity);
    }

    private WorksiteAssignment findWorksite(NpcRecord npc, SettlementRecord settlement, NpcRole role,
                                            ServerLevel level, long tick) {
        List<BuildingInstance> buildings = new ArrayList<>(data.buildingsForSettlement(settlement.id()));
        buildings.sort(Comparator.comparing(b -> b.id().toString()));
        Map<UUID, Integer> occupancy = new LinkedHashMap<>();
        for (DailyScheduleRecord other : data.dailySchedules()) {
            if (other.worksiteId() == null || other.npcId().equals(npc.id())) continue;
            if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, other.npcId())) continue;
            if (data.npc(other.npcId()).map(record -> record.isAlive() && record.isResident()).orElse(false)) {
                occupancy.merge(other.worksiteId(), 1, Integer::sum);
            }
        }
        record Candidate(BuildingInstance building, BuildingDefinition definition, int occupied, BlockPos pos) {
        }
        List<Candidate> candidates = new ArrayList<>();
        for (BuildingInstance building : buildings) {
            if (!building.dimension().equals(npc.dimension())) continue;
            if (!level.isLoaded(building.origin())) continue;
            BuildingDefinition def = BuildingRegistry.current().get(building.buildingId()).orElse(null);
            if (def == null || !roleCompatible(role, def) || def.workplaceJobs() <= 0) continue;
            int occupied = occupancy.getOrDefault(building.id(), 0);
            if (occupied >= def.workplaceJobs()) continue;
            String failedKey = npc.id() + "|" + building.id();
            Long retry = failedWorksitesUntil.get(failedKey);
            if (retry != null && retry > tick) continue;
            BlockPos pos = resolveWorkPosition(level, building, def);
            if (pos == null) continue;
            if (!ownedByOrValidForNpc(level, pos, settlement)) continue;
            candidates.add(new Candidate(building, def, occupied, pos));
        }
        candidates.sort(Comparator.comparingInt(Candidate::occupied)
                .thenComparing(c -> c.building().id().toString()));
        if (candidates.isEmpty()) {
            return null;
        }
        Candidate chosen = candidates.getFirst();
        return new WorksiteAssignment(chosen.building().id(), chosen.pos());
    }

    public static boolean roleCompatible(NpcRole role, BuildingDefinition def) {
        if (role == null) role = NpcRole.CIVILIAN;
        if (def == null || def.workplaceJobs() <= 0) return false;
        BuildingCategory category = def.category();
        String buildingRole = def.role() == null ? "" : def.role();
        return switch (role) {
            case CIVILIAN -> category == BuildingCategory.AGRICULTURE
                    || category == BuildingCategory.FOOD_PRODUCTION
                    || category == BuildingCategory.WORKSHOP
                    || category == BuildingCategory.STORAGE
                    || category == BuildingCategory.COMMERCIAL
                    || (category == BuildingCategory.PUBLIC && !buildingRole.startsWith("observation_tower_"));
            case GUARD -> category == BuildingCategory.MILITARY || buildingRole.startsWith("observation_tower_")
                    || "civic_hall".equals(def.id().getPath());
            case RIFLEMAN -> category == BuildingCategory.MILITARY || buildingRole.startsWith("observation_tower_");
            case SNIPER -> buildingRole.startsWith("observation_tower_") || category == BuildingCategory.MILITARY;
            case ANTI_ARMOR -> category == BuildingCategory.MILITARY;
        };
    }

    /** Rotates a blueprint-local offset using the instance rotation and structure footprint. */
    public static BlockPos rotateLocalOffset(BuildingInstance building, BuildingDefinition def,
            BlockPos localOffset) {
        return BlueprintRotation.rotateOffset(localOffset, def.structure().size().getX(),
                def.structure().size().getZ(), building.rotation());
    }

    /** Clamped rotated footprint extents (width, height, depth) for scanning a built structure. */
    public static Vec3i rotatedFootprintExtents(BuildingInstance building, BuildingDefinition def) {
        int width = def.structure().size().getX();
        int depth = def.structure().size().getZ();
        int rotation = building.rotation();
        return new Vec3i(
                Math.min(32, BlueprintRotation.rotatedWidth(width, depth, rotation)),
                Math.min(64, def.structure().size().getY()),
                Math.min(32, BlueprintRotation.rotatedDepth(width, depth, rotation)));
    }

    private BlockPos resolveWorkPosition(ServerLevel level, BuildingInstance building, BuildingDefinition def) {
        List<BlockPos> keyOffsets = new ArrayList<>();
        keyOffsets.addAll(def.functionalOffsets());
        keyOffsets.add(def.entranceOffset());
        for (BlockPos offset : keyOffsets) {
            BlockPos anchor = building.origin().offset(rotateLocalOffset(building, def, offset));
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    for (int sx : dx == 0 ? new int[]{0} : new int[]{-1, 1}) {
                        for (int sz : dz == 0 ? new int[]{0} : new int[]{-1, 1}) {
                            BlockPos candidate = anchor.offset(sx, 0, sz);
                            if (level.isLoaded(candidate) && validStandingPosition(level, candidate)) {
                                return candidate.immutable();
                            }
                        }
                    }
                }
            }
        }
        // Bounded footprint fallback for structures whose functional offsets are containers.
        Vec3i extents = rotatedFootprintExtents(building, def);
        int sizeX = extents.getX();
        int sizeY = extents.getY();
        int sizeZ = extents.getZ();
        for (int y = 1; y < sizeY; y++) {
            for (int x = 0; x < sizeX; x++) {
                for (int z = 0; z < sizeZ; z++) {
                    BlockPos candidate = building.origin().offset(x, y, z);
                    if (level.isLoaded(candidate) && validStandingPosition(level, candidate)
                            && isOwnSettlementArea(level, candidate, building.settlementId())) {
                        return candidate.immutable();
                    }
                }
            }
        }
        return null;
    }

    private boolean isOwnSettlementArea(ServerLevel level, BlockPos pos, UUID settlementId) {
        ProtectionService protection = ProtectionService.current().orElse(null);
        if (protection == null) return true; // tests/no protection service
        return protection.claimAt(level, pos).map(hit -> settlementId.equals(hit.settlementId())).orElse(true);
    }

    private boolean ownedByOrValidForNpc(ServerLevel level, BlockPos pos, SettlementRecord settlement) {
        ProtectionService protection = ProtectionService.current().orElse(null);
        if (protection == null) return true;
        return protection.claimAt(level, pos).map(hit -> settlement.id().equals(hit.settlementId())).orElse(true);
    }

    public static boolean validStandingPosition(ServerLevel level, BlockPos pos) {
        if (pos == null || !level.isLoaded(pos) || !level.isInWorldBounds(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!state.getCollisionShape(level, pos).isEmpty()) return false;
        BlockState below = level.getBlockState(pos.below());
        return !below.getCollisionShape(level, pos.below()).isEmpty();
    }

    // ---------------------------------------------------------------- beds

    private record BedAssignment(UUID reservationId, String dimensionId, BlockPos bedPos) {
    }

    private BlockPos normalizeBedHead(ServerLevel level, BlockPos pos) {
        if (pos == null || !level.isLoaded(pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BedBlock)) return null;
        BlockPos head = state.getValue(BedBlock.PART) == BedPart.HEAD
                ? pos : pos.relative(state.getValue(BedBlock.FACING));
        if (!level.isLoaded(head)) return null;
        BlockState headState = level.getBlockState(head);
        if (!(headState.getBlock() instanceof BedBlock)
                || headState.getValue(BedBlock.PART) != BedPart.HEAD) return null;
        return head.immutable();
    }

    private BlockPos bedStandTarget(ServerLevel level, BlockPos bedPos) {
        BlockPos head = normalizeBedHead(level, bedPos);
        if (head == null) return null;
        BlockState state = level.getBlockState(head);
        Direction facing = state.getValue(BedBlock.FACING);
        return BedBlock.findStandUpPosition(NpcRegistry.NPC.get(), level, head, facing, 0.0F)
                .map(v -> BlockPos.containing(v.x, v.y, v.z)).orElse(null);
    }

    private boolean bedAvailable(ServerLevel level, BlockPos head, UUID npcId, UUID reservationId, long tick) {
        if (head == null || !level.isLoaded(head)) return false;
        if (!BedBlock.canSetSpawn(level)) return false;
        BlockState state = level.getBlockState(head);
        if (!(state.getBlock() instanceof BedBlock)) return false;
        boolean occupied = state.getValue(BedBlock.OCCUPIED);
        boolean selfSleeping = false;
        for (LivingEntity sleeper : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(head).inflate(0.6D), e -> e.isSleeping()
                        && e.getSleepingPos().map(p -> p.equals(head)).orElse(false))) {
            if (!(sleeper instanceof NpcEntity npc && npcId.equals(npc.getNpcId()))) {
                return false;
            }
            selfSleeping = true;
        }
        for (var player : level.players()) {
            if (player.getSleepingPos().map(p -> p.equals(head)).orElse(false)) return false;
        }
        if (occupied && !selfSleeping) return false;
        String key = BedReservationRecord.key(level.dimension().location().toString(), head);
        BedReservationRecord existing = data.bedReservation(key).orElse(null);
        if (activeReservationBlocks(existing, npcId, tick)) return false;
        existing = data.bedReservation(key).orElse(null);
        return reservationId == null || existing == null || !existing.active()
                || existing.npcId().equals(npcId);
    }

    /** Active reservations only block when their owner still exists and is alive. */
    private boolean activeReservationBlocks(BedReservationRecord existing, UUID npcId, long tick) {
        if (existing == null || !existing.active() || existing.npcId().equals(npcId)) return false;
        NpcRecord owner = data.npc(existing.npcId()).orElse(null);
        if (owner != null && owner.isAlive()) return true;
        releaseReservation(existing, "npc_dead_or_removed", tick);
        return false;
    }

    private boolean validateBedReservation(NpcRecord npc, DailyScheduleRecord schedule, long tick, NpcEntity entity) {
        if (!schedule.hasBed()) return false;
        ServerLevel bedLevel = server == null ? null : server.getLevel(schedule.bedDimensionKey());
        if (bedLevel == null) return false;
        if (!bedLevel.isLoaded(schedule.bedPos())) return true; // chunk unload never implies death
        BlockPos head = normalizeBedHead(bedLevel, schedule.bedPos());
        if (head == null || !head.equals(schedule.bedPos())) {
            releaseBedForNpc(npc.id(), tick, true);
            return false;
        }
        BedReservationRecord reservation = data.bedReservation(BedReservationRecord.key(
                schedule.bedDimension(), head)).orElse(null);
        if (reservation == null || !reservation.active() || !reservation.npcId().equals(npc.id())) {
            releaseBedForNpc(npc.id(), tick, true);
            return false;
        }
        boolean selfSleeping = entity != null && entity.isSleeping()
                && entity.getSleepingPos().map(p -> p.equals(head)).orElse(false);
        // Occupancy by another entity invalidates the assignment; own sleeping keeps it.
        if (!selfSleeping) {
            BlockState state = bedLevel.getBlockState(head);
            boolean occupied = state.getBlock() instanceof BedBlock && state.getValue(BedBlock.OCCUPIED);
            boolean otherSleeper = false;
            for (var player : bedLevel.players()) {
                if (player.getSleepingPos().map(p -> p.equals(head)).orElse(false)) otherSleeper = true;
            }
            if (!otherSleeper) {
                for (LivingEntity sleeper : bedLevel.getEntitiesOfClass(LivingEntity.class,
                        new AABB(head).inflate(0.6D), e -> e.isSleeping()
                                && e.getSleepingPos().map(p -> p.equals(head)).orElse(false))) {
                    if (!(sleeper instanceof NpcEntity other) || !npc.id().equals(other.getNpcId())) {
                        otherSleeper = true;
                    }
                }
            }
            if (otherSleeper) {
                releaseBedForNpc(npc.id(), tick, true);
                return false;
            }
            if (occupied) {
                // Stale OCCUPIED bit from an NPC whose sleeping flag was not restored after restart.
                bedLevel.setBlock(head, state.setValue(BedBlock.OCCUPIED, false), 3);
            }
        }
        if (!BedBlock.canSetSpawn(bedLevel)) {
            releaseBedForNpc(npc.id(), tick, true);
            return false;
        }
        return true;
    }

    private BedAssignment findBed(NpcRecord npc, SettlementRecord settlement, ServerLevel level, long tick) {
        bedAttempts++;
        if (!BedBlock.canSetSpawn(level)) {
            return null;
        }
        List<BlockPos> candidates = candidateBeds(npc, settlement, level, tick);
        final UUID npcId = npc.id();
        candidates.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(npc.homePosition()))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ));
        for (BlockPos candidate : candidates) {
            BlockPos head = normalizeBedHead(level, candidate);
            if (head == null) continue;
            String failedKey = npcId + "|" + BedReservationRecord.key(
                    level.dimension().location().toString(), head);
            Long retry = failedBedsUntil.get(failedKey);
            if (retry != null && retry > tick) continue;
            if (!bedAvailable(level, head, npcId, null, tick)) continue;
            if (!ownedByOrValidForNpc(level, head, settlement)) continue;
            Direction bedFacing = level.getBlockState(head).getValue(BedBlock.FACING);
            BlockPos foot = head.relative(bedFacing.getOpposite());
            if (!ownedByOrValidForNpc(level, foot, settlement)) continue;
            String dimensionId = level.dimension().location().toString();
            String key = BedReservationRecord.key(dimensionId, head);
            BedReservationRecord existing = data.bedReservation(key).orElse(null);
            if (activeReservationBlocks(existing, npcId, tick)) continue;
            existing = data.bedReservation(key).orElse(null);
            UUID reservationId = UUID.randomUUID();
            BedReservationRecord reservation = new BedReservationRecord(reservationId, npcId,
                    settlement.id(), dimensionId, head, existing == null ? 1 : existing.revision() + 1,
                    true, tick);
            try {
                data.putBedReservation(reservation);
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not persist bed reservation for {}: {}", npcId, e.getMessage());
                continue;
            }
            return new BedAssignment(reservationId, dimensionId, head);
        }
        return null;
    }

    private List<BlockPos> candidateBeds(NpcRecord npc, SettlementRecord settlement, ServerLevel level, long tick) {
        String cacheKey = settlement.id() + "|" + level.dimension().location();
        BedCache cached = bedCache.get(cacheKey);
        if (cached != null && cached.expiresAtTick() > tick) return new ArrayList<>(cached.beds());
        LinkedHashSet<BlockPos> found = new LinkedHashSet<>();
        int scanLimit = 0;
        // Prefer actual completed settlement structures; scan only loaded footprints.
        List<BuildingInstance> buildings = new ArrayList<>(data.buildingsForSettlement(settlement.id()));
        buildings.sort(Comparator.comparing(b -> b.id().toString()));
        for (BuildingInstance building : buildings) {
            if (!building.dimension().equals(level.dimension())) continue;
            if (!level.isLoaded(building.origin())) continue;
            BuildingDefinition def = BuildingRegistry.current().get(building.buildingId()).orElse(null);
            if (def == null) continue;
            Vec3i extents = rotatedFootprintExtents(building, def);
            int sx = extents.getX();
            int sy = extents.getY();
            int sz = extents.getZ();
            for (int y = 0; y < sy && scanLimit < 60_000; y++) {
                for (int x = 0; x < sx && scanLimit < 60_000; x++) {
                    for (int z = 0; z < sz && scanLimit < 60_000; z++) {
                        BlockPos pos = building.origin().offset(x, y, z);
                        scanLimit++;
                        if (!level.isLoaded(pos)) continue;
                        BlockState state = level.getBlockState(pos);
                        if (state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD) {
                            found.add(pos.immutable());
                        }
                    }
                }
            }
        }
        // Bounded loaded-area fallback around home for physical beds in existing houses without metadata.
        int radius = Math.max(2, NewFrontiersConfig.SCHEDULE_BED_SEARCH_RADIUS.get());
        int vertical = Math.max(1, Math.min(32, NewFrontiersConfig.SCHEDULE_BED_SEARCH_VERTICAL.get()));
        BlockPos home = npc.homePosition();
        int minY = Math.max(level.getMinBuildHeight(), home.getY() - vertical);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, home.getY() + vertical);
        for (int x = home.getX() - radius; x <= home.getX() + radius && scanLimit < 90_000; x++) {
            for (int z = home.getZ() - radius; z <= home.getZ() + radius && scanLimit < 90_000; z++) {
                if (!level.isLoaded(new BlockPos(x, home.getY(), z))) continue;
                for (int y = minY; y <= maxY && scanLimit < 90_000; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    scanLimit++;
                    BlockState state = level.getBlockState(pos);
                    if (state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD) {
                        found.add(pos.immutable());
                    }
                }
            }
        }
        List<BlockPos> result = new ArrayList<>(found);
        result.sort(Comparator.comparingInt((BlockPos p) -> p.getX())
                .thenComparingInt(p -> p.getY()).thenComparingInt(p -> p.getZ()));
        bedCache.put(cacheKey, new BedCache(tick + BED_CACHE_TICKS, List.copyOf(result)));
        if (bedCache.size() > 128) bedCache.remove(bedCache.keySet().iterator().next());
        if (!result.isEmpty()) bedDiscoveries++;
        return result;
    }

    private boolean tryStartSleeping(NpcEntity entity, ServerLevel level, DailyScheduleRecord schedule, long tick) {
        if (!schedule.hasBed() || schedule.bedPos() == null) return false;
        if (!level.dimension().equals(schedule.bedDimensionKey())) return false;
        BlockPos bedPos = schedule.bedPos();
        ServerLevel bedLevel = server.getLevel(schedule.bedDimensionKey());
        if (bedLevel == null || !bedLevel.isLoaded(bedPos)) return false;
        if (!BedBlock.canSetSpawn(bedLevel)) return false;
        if (!bedAvailable(bedLevel, bedPos, entity.getNpcId(), schedule.bedReservationId(), tick)) return false;
        BlockState state = bedLevel.getBlockState(bedPos);
        if (!(state.getBlock() instanceof BedBlock)) return false;
        try {
            entity.getNavigation().stop();
            entity.startSleeping(bedPos);
            return entity.isSleeping();
        } catch (RuntimeException e) {
            LOGGER.warn("Could not start sleeping for NPC {}: {}", entity.getNpcId(), e.getMessage());
            return false;
        }
    }

    private BlockPos safeHomeTarget(NpcEntity entity, NpcRecord npc, ServerLevel level) {
        BlockPos home = npc.homePosition();
        if (home == null || !level.isLoaded(home) || !level.isInWorldBounds(home)) return null;
        BlockPos candidate = validStandingPosition(level, home) ? home
                : validStandingPosition(level, home.above()) ? home.above() : null;
        if (candidate == null) return null;
        SettlementRecord settlement = data.get(npc.settlementId()).orElse(null);
        if (settlement == null || !ownedByOrValidForNpc(level, candidate, settlement)) return null;
        return candidate.immutable();
    }

    public boolean isEmergency(NpcEntity npc) {
        if (npc == null || !npc.isAlive()) return false;
        LivingEntity target = npc.getTarget();
        if (target != null && target.isAlive()) return true;
        if (npc.hurtTime > 0) return true;
        LivingEntity hurtBy = npc.getLastHurtByMob();
        if (hurtBy != null && hurtBy.isAlive()
                && npc.tickCount - npc.getLastHurtByMobTimestamp() < 100
                && npc.distanceToSqr(hurtBy) < 400.0D) return true;
        return false;
    }

    private void releaseReservation(BedReservationRecord reservation, String reason, long tick) {
        releaseReservation(data, reservation, reason, tick);
    }

    private void enforceWorksiteCapacity(long tick) {
        Map<UUID, List<UUID>> holdersByWorksite = new LinkedHashMap<>();
        for (DailyScheduleRecord schedule : data.dailySchedules()) {
            if (schedule.worksiteId() == null) continue;
            NpcRecord owner = data.npc(schedule.npcId()).orElse(null);
            if (owner == null || !owner.isAlive() || !owner.isResident()) continue;
            if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, schedule.npcId())) continue;
            holdersByWorksite.computeIfAbsent(schedule.worksiteId(), key -> new ArrayList<>())
                    .add(schedule.npcId());
        }
        if (holdersByWorksite.isEmpty()) return;
        Map<UUID, Integer> capacityByWorksite = new LinkedHashMap<>();
        for (UUID buildingId : holdersByWorksite.keySet()) {
            BuildingInstance building = data.building(buildingId).orElse(null);
            BuildingDefinition def = building == null ? null
                    : BuildingRegistry.current().get(building.buildingId()).orElse(null);
            capacityByWorksite.put(buildingId, def == null ? 0 : Math.max(0, def.workplaceJobs()));
        }
        Map<UUID, List<UUID>> excess = excessWorksiteHolders(holdersByWorksite, capacityByWorksite);
        for (Map.Entry<UUID, List<UUID>> entry : excess.entrySet()) {
            for (UUID npcId : entry.getValue()) {
                DailyScheduleRecord schedule = data.dailySchedule(npcId).orElse(null);
                if (schedule == null || !entry.getKey().equals(schedule.worksiteId())) continue;
                save(schedule.withWorksite(null, null, DailyScheduleRecord.STATUS_NO_WORKPLACE, tick));
            }
        }
    }

    private void enforceHousingCapacity(long tick) {
        Map<UUID, List<BedReservationRecord>> reservationsBySettlement = new LinkedHashMap<>();
        for (BedReservationRecord reservation : data.bedReservations()) {
            if (!reservation.active()) continue;
            reservationsBySettlement.computeIfAbsent(reservation.settlementId(), key -> new ArrayList<>())
                    .add(reservation);
        }
        if (reservationsBySettlement.isEmpty()) return;
        for (Map.Entry<UUID, List<BedReservationRecord>> entry : reservationsBySettlement.entrySet()) {
            UUID settlementId = entry.getKey();
            int capacity = SettlementPopulationService.housingCapacity(data, settlementId);
            List<BedReservationRecord> reservations = new ArrayList<>(entry.getValue());
            reservations.sort(Comparator.comparing(r -> r.npcId().toString()));
            if (capacity < 0) capacity = 0;
            if (reservations.size() <= capacity) continue;
            for (int i = capacity; i < reservations.size(); i++) {
                releaseReservation(reservations.get(i), "housing_capacity", tick);
            }
        }
    }

    /** Deterministic excess holders per worksite: sorted by NPC UUID string, lower UUIDs keep slots. */
    static Map<UUID, List<UUID>> excessWorksiteHolders(Map<UUID, List<UUID>> holdersByWorksite,
            Map<UUID, Integer> capacityByWorksite) {
        Map<UUID, List<UUID>> excess = new LinkedHashMap<>();
        for (Map.Entry<UUID, List<UUID>> entry : holdersByWorksite.entrySet()) {
            int capacity = Math.max(0, capacityByWorksite.getOrDefault(entry.getKey(), 0));
            List<UUID> holders = new ArrayList<>();
            for (UUID holder : entry.getValue()) {
                if (holder != null) holders.add(holder);
            }
            holders.sort(Comparator.comparing(UUID::toString));
            if (holders.size() > capacity) {
                excess.put(entry.getKey(), List.copyOf(holders.subList(capacity, holders.size())));
            }
        }
        return excess;
    }

    static boolean holdsWorksiteSlot(UUID npcId, List<UUID> holderIds, int capacity) {
        if (npcId == null) return false;
        List<String> sorted = new ArrayList<>();
        boolean present = false;
        if (holderIds != null) {
            for (UUID holder : holderIds) {
                if (holder == null) continue;
                sorted.add(holder.toString());
                if (holder.equals(npcId)) present = true;
            }
        }
        if (!present) sorted.add(npcId.toString());
        java.util.Collections.sort(sorted);
        int rank = sorted.indexOf(npcId.toString());
        return rank >= 0 && rank < Math.max(0, capacity);
    }

    public void releaseBedForNpc(UUID npcId, long tick, boolean clearSchedule) {
        if (npcId == null) return;
        for (BedReservationRecord reservation : List.copyOf(data.bedReservations())) {
            if (reservation.active() && reservation.npcId().equals(npcId)) {
                releaseReservation(reservation, "released", tick);
            }
        }
        if (clearSchedule) {
            DailyScheduleRecord schedule = data.dailySchedule(npcId).orElse(null);
            if (schedule != null && schedule.hasBed()) {
                save(schedule.clearBed(tick));
            }
        }
    }

    // ---------------------------------------------------------------- runtime hooks

    private static NpcEntity loadedEntity(NpcRecord npc, ServerLevel level) {
        if (npc.entityUuid() == null) return null;
        var entity = level.getEntity(npc.entityUuid());
        return entity instanceof NpcEntity npcEntity && npc.id().equals(npcEntity.getNpcId()) ? npcEntity : null;
    }

    private void save(DailyScheduleRecord record) {
        if (data.dailySchedule(record.npcId()).map(record::equals).orElse(false)) return;
        try {
            data.putDailySchedule(record);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not persist daily schedule for {}: {}", record.npcId(), e.getMessage());
        }
    }

    private void applyDirective(NpcEntity entity, DailyScheduleRecord schedule,
                                BlockPos travelTarget, BlockPos bedTarget) {
        String previous = entity.syncedActivity();
        entity.setRoutineDirective(schedule.activity(), schedule.phase(), schedule.revision(),
                schedule.status(), travelTarget, bedTarget);
        if (!schedule.activity().name().equals(previous)) {
            if (schedule.activity() == DailyActivity.SLEEPING) sleepTransitions++;
            if (schedule.activity() == DailyActivity.WORKING) workTransitions++;
        }
    }

    private void syncNoEntity(NpcRecord npc, DailyScheduleRecord schedule) {
        // No physical projection; persistent schedule remains authoritative for later join/restart.
    }

    private void syncEntityHydration(NpcRecord npc, DailyScheduleRecord schedule, NpcEntity entity) {
        // Entity synced data is updated at the end of reconcileNpc through applyDirective.
    }

    /** Called every server tick by NpcEntity before goals: immediate combat wake/interrupt. */
    public static void onNpcTick(NpcEntity npc) {
        DailyLifeService service = current;
        if (service != null) service.tickNpc(npc);
    }

    private void tickNpc(NpcEntity npc) {
        if (!active || npc == null || npc.getNpcId() == null || npc.level().isClientSide) return;
        UUID npcId = npc.getNpcId();
        DailyScheduleRecord schedule = data.dailySchedule(npcId).orElse(null);
        if (schedule == null) return;
        long tick = now();
        boolean emergency = isEmergency(npc);
        if (emergency) combatHoldUntil.put(npcId, tick + 60L);
        if (emergency) {
            if (npc.isSleeping()) {
                // Wake immediately but retain the reservation for post-combat return.
                npc.stopSleeping();
            }
            if (schedule.activity() != DailyActivity.COMBAT) {
                DailyScheduleRecord updated = schedule.withActivity(DailyActivity.COMBAT, schedule.status(), tick);
                save(updated);
                applyDirective(npc, updated, null, null);
            } else if (!DailyActivity.COMBAT.name().equals(npc.syncedActivity())) {
                applyDirective(npc, schedule, null, null);
            }
            return;
        }
        if (schedule.activity() == DailyActivity.COMBAT) {
            Long hold = combatHoldUntil.get(npcId);
            if (hold != null && hold > tick) return;
            combatHoldUntil.remove(npcId);
            resumeAfterCombat(npc, schedule);
        }
    }

    private boolean isCombatOverrideActive(NpcEntity npc, DailyScheduleRecord schedule, long tick) {
        if (isEmergency(npc)) {
            combatHoldUntil.put(npc.getNpcId(), tick + 60L);
            return true;
        }
        Long hold = combatHoldUntil.get(npc.getNpcId());
        return hold != null && hold > tick && schedule.activity() == DailyActivity.COMBAT;
    }

    private void resumeAfterCombat(NpcEntity npc, DailyScheduleRecord schedule) {
        long tick = now();
        SchedulePhase phase = SchedulePhase.fromDayTime(npc.level().getDayTime());
        DailyActivity activity;
        BlockPos target = null;
        BlockPos bedTarget = null;
        String status = DailyScheduleRecord.STATUS_OK;
        if (phase == SchedulePhase.MORNING || phase == SchedulePhase.WORK) {
            if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, npc.getNpcId())) {
                activity = DailyActivity.IDLE;
                status = DailyScheduleRecord.STATUS_OK;
            } else if (schedule.worksitePos() != null) {
                activity = atPosition(npc, schedule.worksitePos(), WORK_ARRIVAL_DISTANCE_SQR)
                        ? DailyActivity.WORKING : DailyActivity.TRAVEL_TO_WORK;
                target = activity == DailyActivity.TRAVEL_TO_WORK ? schedule.worksitePos() : null;
            } else {
                activity = DailyActivity.WORK_UNAVAILABLE;
                status = DailyScheduleRecord.STATUS_NO_WORKPLACE;
            }
        } else {
            if (schedule.hasBed()) {
                bedTarget = schedule.bedPos();
                boolean atBed = atPosition(npc, bedTarget, BED_ARRIVAL_DISTANCE_SQR);
                if (phase == SchedulePhase.NIGHT) {
                    activity = DailyActivity.TRAVEL_TO_BED;
                    ServerLevel level = (ServerLevel) npc.level();
                    target = bedStandTarget(level, bedTarget);
                    if (target == null) target = bedTarget;
                    status = DailyScheduleRecord.STATUS_OK;
                } else {
                    activity = atBed ? DailyActivity.RESTING : DailyActivity.TRAVEL_TO_BED;
                    target = atBed ? null : bedTarget;
                }
            } else {
                activity = phase == SchedulePhase.NIGHT ? DailyActivity.SLEEP_UNAVAILABLE : DailyActivity.RESTING;
                NpcRecord record = data.npc(npc.getNpcId()).orElse(null);
                target = record == null ? null : safeHomeTarget(npc, record, (ServerLevel) npc.level());
            }
        }
        DailyScheduleRecord updated = schedule.withActivity(activity, status, tick);
        save(updated);
        applyDirective(npc, updated, target, bedTarget);
    }

    public void onArrival(NpcEntity npc) {
        if (npc == null || npc.getNpcId() == null) return;
        DailyScheduleRecord schedule = data.dailySchedule(npc.getNpcId()).orElse(null);
        if (schedule == null) return;
        long tick = now();
        ServerLevel level = (ServerLevel) npc.level();
        SchedulePhase phase = SchedulePhase.fromDayTime(level.getDayTime());
        DailyActivity activity = schedule.activity();
        if (activity == DailyActivity.TRAVEL_TO_WORK) {
            if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, npc.getNpcId())) {
                return;
            }
            if (phase == SchedulePhase.MORNING || phase == SchedulePhase.WORK) {
                DailyScheduleRecord updated = schedule.withActivity(DailyActivity.WORKING,
                        DailyScheduleRecord.STATUS_OK, tick);
                save(updated);
                applyDirective(npc, updated, null, null);
                npc.getNavigation().stop();
            }
        } else if (activity == DailyActivity.TRAVEL_TO_BED) {
            if (phase == SchedulePhase.NIGHT) {
                if (tryStartSleeping(npc, level, schedule, tick)) {
                    DailyScheduleRecord updated = schedule.withActivity(DailyActivity.SLEEPING,
                            DailyScheduleRecord.STATUS_OK, tick);
                    save(updated);
                    applyDirective(npc, updated, null, schedule.bedPos());
                } else {
                    releaseBedForNpc(npc.getNpcId(), tick, true);
                    DailyScheduleRecord updated = data.dailySchedule(npc.getNpcId())
                            .orElse(schedule).withActivity(DailyActivity.SLEEP_UNAVAILABLE,
                                    DailyScheduleRecord.STATUS_NO_BED, tick);
                    save(updated);
                    applyDirective(npc, updated, null, null);
                }
            } else if (phase == SchedulePhase.EVENING) {
                DailyScheduleRecord updated = schedule.withActivity(DailyActivity.RESTING,
                        DailyScheduleRecord.STATUS_OK, tick);
                save(updated);
                applyDirective(npc, updated, null, schedule.bedPos());
                npc.getNavigation().stop();
            }
        }
    }

    public void onPathFailure(NpcEntity npc, int failureCount) {
        if (npc == null || npc.getNpcId() == null) return;
        pathFailures++;
        DailyScheduleRecord schedule = data.dailySchedule(npc.getNpcId()).orElse(null);
        if (schedule == null) return;
        long tick = now();
        DailyActivity activity = schedule.activity();
        int max = Math.max(1, NewFrontiersConfig.SCHEDULE_MAX_PATH_FAILURES.get());
        int retry = NewFrontiersConfig.SCHEDULE_PATH_RETRY_COOLDOWN_TICKS.get();
        if (failureCount < max) {
            DailyScheduleRecord updated = schedule.withStatus(DailyScheduleRecord.STATUS_PATH_UNAVAILABLE, tick);
            save(updated);
            applyDirective(npc, updated, npc.routineTravelTarget(), npc.routineBedPos());
            return;
        }
        if ((activity == DailyActivity.TRAVEL_TO_WORK || activity == DailyActivity.WORKING)
                && schedule.worksiteId() != null) {
            failedWorksitesUntil.put(npc.getNpcId() + "|" + schedule.worksiteId(), tick + retry * 2L);
            DailyScheduleRecord updated = schedule.withWorksite(null, null,
                    DailyScheduleRecord.STATUS_PATH_UNAVAILABLE, tick)
                    .withActivity(DailyActivity.WORK_UNAVAILABLE,
                            DailyScheduleRecord.STATUS_PATH_UNAVAILABLE, tick);
            save(updated);
            applyDirective(npc, updated, null, null);
        } else if ((activity == DailyActivity.TRAVEL_TO_BED || activity == DailyActivity.RESTING)
                && schedule.hasBed()) {
            String bedKey = BedReservationRecord.key(schedule.bedDimension(), schedule.bedPos());
            failedBedsUntil.put(npc.getNpcId() + "|" + bedKey, tick + retry * 2L);
            releaseBedForNpc(npc.getNpcId(), tick, true);
            DailyScheduleRecord updated = data.dailySchedule(npc.getNpcId()).orElse(schedule)
                    .withActivity(DailyActivity.SLEEP_UNAVAILABLE,
                            DailyScheduleRecord.STATUS_PATH_UNAVAILABLE, tick);
            save(updated);
            applyDirective(npc, updated, null, null);
        }
        npc.getNavigation().stop();
    }

    /** Called when an NPC is permanently removed; releases its reservation and removes its schedule. */
    public static void onNpcRemoved(UUID npcId) {
        DailyLifeService service = current;
        if (service == null || npcId == null) return;
        service.releaseBedForNpc(npcId, service.now(), false);
        service.data.removeDailySchedule(npcId);
    }

    /** Called when an NPC dies; releases bed reservation and clears bed identity. */
    public static void onNpcDeath(UUID npcId) {
        DailyLifeService service = current;
        if (service == null || npcId == null) return;
        service.releaseBedForNpc(npcId, service.now(), true);
        service.data.dailySchedule(npcId).ifPresent(schedule -> {
            DailyScheduleRecord updated = schedule.withActivity(DailyActivity.IDLE, "DEAD", service.now());
            service.save(updated);
        });
    }

    /** Called on entity join to hydrate persisted schedule/activity immediately. */
    public static void onEntityJoin(NpcEntity entity) {
        DailyLifeService service = current;
        if (service == null || entity == null || entity.getNpcId() == null) return;
        DailyScheduleRecord schedule = service.data.dailySchedule(entity.getNpcId()).orElse(null);
        if (schedule == null) return;
        BlockPos target = null;
        if (schedule.activity() == DailyActivity.TRAVEL_TO_WORK) target = schedule.worksitePos();
        else if (schedule.activity() == DailyActivity.TRAVEL_TO_BED) target = schedule.bedPos();
        service.applyDirective(entity, schedule, target, schedule.bedPos());
    }

    // ---------------------------------------------------------------- diagnostics

    public String metricsSummary() {
        return "passes=" + passes + " lastPassMs="
                + String.format(java.util.Locale.ROOT, "%.3f", lastPassNanos / 1_000_000.0)
                + " lastPassWork=" + lastPassWork + " schedules=" + data.dailySchedules().size()
                + " reservations=" + data.bedReservations().stream().filter(BedReservationRecord::active).count()
                + " activeBeds=" + data.bedReservations().stream().filter(BedReservationRecord::active).count()
                + " bedDiscoveries=" + bedDiscoveries + " bedAttempts=" + bedAttempts
                + " pathFailures=" + pathFailures + " workTransitions=" + workTransitions
                + " sleepTransitions=" + sleepTransitions + " noWork=" + noWorkAssignments
                + " noBed=" + noBedAssignments;
    }

    public int activeReservations() {
        return (int) data.bedReservations().stream().filter(BedReservationRecord::active).count();
    }

    public int scheduleCount() {
        return data.dailySchedules().size();
    }

    public String inspect(UUID npcId) {
        DailyScheduleRecord schedule = data.dailySchedule(npcId).orElse(null);
        NpcRecord record = data.npc(npcId).orElse(null);
        if (record == null) return "unknown NPC " + npcId;
        StringBuilder out = new StringBuilder();
        out.append("npc=").append(record.name()).append(" id=").append(npcId)
                .append(" state=").append(record.lifeState()).append('\n');
        if (schedule == null) {
            out.append("  schedule=<none>\n");
        } else {
            out.append("  schedule profile=").append(schedule.profile())
                    .append(" phase=").append(schedule.phase())
                    .append(" activity=").append(schedule.activity())
                    .append(" status=").append(schedule.status())
                    .append(" revision=").append(schedule.revision())
                    .append(" updatedTick=").append(schedule.updatedTick()).append('\n');
            out.append("  worksite=").append(schedule.worksiteId() == null ? "-" : schedule.worksiteId())
                    .append(" pos=").append(schedule.worksitePos() == null ? "-" : schedule.worksitePos().toShortString())
                    .append(" bed=").append(schedule.hasBed() ? schedule.bedDimension() + "@" + schedule.bedPos().toShortString()
                            + " reservation=" + schedule.bedReservationId() : "-").append('\n');
        }
        ServerLevel level = server == null ? null : server.getLevel(record.dimension());
        NpcEntity entity = level == null ? null : loadedEntity(record, level);
        if (entity == null) {
            out.append("  entity=unloaded").append('\n');
        } else {
            out.append("  entity position=").append(entity.blockPosition().toShortString())
                    .append(" sleeping=").append(entity.isSleeping())
                    .append(" sleepPos=").append(entity.getSleepingPos().map(BlockPos::toShortString).orElse("-"))
                    .append(" pose=").append(entity.getPose())
                    .append(" syncedActivity=").append(entity.syncedActivity())
                    .append(" syncedPhase=").append(entity.syncedPhase())
                    .append(" syncedRevision=").append(entity.syncedScheduleRevision())
                    .append(" target=").append(entity.getTarget() == null ? "null" : entity.getTarget().getName().getString())
                    .append(" emergency=").append(isEmergency(entity)).append('\n');
        }
        return out.toString();
    }
}
