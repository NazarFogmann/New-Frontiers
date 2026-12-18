// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.construction.AdaptationOperation;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialSupply;
import com.newfrontiers.construction.ProjectExecutor;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Material-backed railway maintenance lifecycle.
 *
 * <p>Repair work is represented as an ordinary persisted {@link ConstructionProject} linked from a
 * {@link RailwayMaintenanceRecord}; physical materials therefore flow through the existing
 * {@link MaterialSupply} central-warehouse reservation protocol and {@link ProjectExecutor}. No
 * blocks are fabricated and foreign player constructions are never overwritten. Station block
 * rebuilds are recorded as MANUAL_REQUIRED because replacing a Create station block creates a new
 * edge-point UUID that must be deliberately re-registered by an operator.</p>
 */
public final class RailwayMaintenanceService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayMaintenanceService.class);
    public static final String RAILWAY_MAINTAINER_PROFESSION = "newfrontiers:railway_maintainer";
    public static final int MAX_REPAIR_TARGETS = 2048;
    public static final double WORKER_RANGE = 24.0D;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final RailwayInfrastructureService infrastructure;
    private final ConstructionWorld world;
    private int advanceCursor;

    public RailwayMaintenanceService(NewFrontiersWorldData data, MinecraftServer server,
            RailwayInfrastructureService infrastructure) {
        this(data, server, infrastructure, server == null ? null : new ServerConstructionWorld(server));
    }

    public RailwayMaintenanceService(NewFrontiersWorldData data, MinecraftServer server,
            RailwayInfrastructureService infrastructure, ConstructionWorld world) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.infrastructure = Objects.requireNonNull(infrastructure, "infrastructure");
        this.world = world;
    }

    /** Called by monitoring for confirmed damaged/unavailable owned infrastructure. */
    public Optional<RailwayMaintenanceRecord> autoRequest(RailwayInfrastructureRecord infra, long tick) {
        if (infra == null || infra.settlementId() == null) return Optional.empty();
        if (infra.status() != RailwayInfrastructureStatus.DAMAGED
                && infra.status() != RailwayInfrastructureStatus.UNAVAILABLE) {
            return Optional.empty();
        }
        Optional<RailwayMaintenanceRecord> existing = existingRequest(infra.id());
        if (existing.isPresent()) return existing;
        RailwayMaintenanceRecord latest = latestForInfrastructure(infra.id());
        if (latest != null && latest.updatedTick() >= infra.lastChangedTick()
                && (latest.status() == RailwayMaintenanceStatus.CANCELLED
                        || latest.status() == RailwayMaintenanceStatus.MANUAL_REQUIRED)) {
            // Do not recreate a manual/cancelled disposition automatically every scan pass.
            return Optional.of(latest);
        }
        try {
            RailwayMaintenanceRecord created = requestRepair(infra.id(), tick, 0);
            return Optional.ofNullable(created);
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Automatic maintenance request for {} failed: {}", infra.id(), e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<RailwayMaintenanceRecord> existingRequest(UUID infrastructureId) {
        return data.railwayMaintenancesForInfrastructure(infrastructureId).stream()
                .filter(record -> record.status().isActive())
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .findFirst();
    }

    private RailwayMaintenanceRecord latestForInfrastructure(UUID infrastructureId) {
        return data.railwayMaintenancesForInfrastructure(infrastructureId).stream()
                .max(Comparator.comparingLong(RailwayMaintenanceRecord::updatedTick)
                        .thenComparing(record -> record.id().toString()))
                .orElse(null);
    }

    /**
     * Requests a material-backed repair. Returns an existing active maintenance record on duplicate
     * requests, null when the loaded asset is already intact, or a persisted MANUAL_REQUIRED record
     * when automated repair is not possible (station rebuild or blocking foreign blocks).
     */
    public RailwayMaintenanceRecord requestRepair(UUID infrastructureId, long tick, int priority)
            throws SettlementDataException {
        RailwayInfrastructureRecord infra = infrastructureId == null ? null
                : data.railwayInfrastructure(infrastructureId).orElse(null);
        if (infra == null) {
            throw new SettlementDataException("unknown railway infrastructure: " + infrastructureId);
        }
        Optional<RailwayMaintenanceRecord> active = existingRequest(infrastructureId);
        if (active.isPresent()) {
            RailwayMaintenanceRecord existing = active.get();
            if (existing.status() != RailwayMaintenanceStatus.BLOCKED) return existing;
            // A BLOCKED request needs a fresh repair plan; supersede it atomically before planning.
            cancel(existing.id(), tick, "superseded by new repair request");
        }
        SettlementRecord owner = infra.settlementId() == null ? null
                : data.get(infra.settlementId()).orElse(null);
        if (owner == null || !data.isSettlementActive(owner.id())) {
            throw new SettlementDataException("infrastructure owner settlement is unavailable; repair refused");
        }
        if (server == null || world == null) {
            throw new SettlementDataException("world unavailable for railway maintenance");
        }
        UUID incidentId = data.railwayIncidents().stream()
                .filter(incident -> incident.status() == RailwayIncidentStatus.OPEN)
                .filter(incident -> infrastructureId.equals(incident.infrastructureId()))
                .map(RailwayIncidentRecord::id)
                .findFirst().orElse(null);
        long safeTick = Math.max(0L, tick);
        if (infra.kind() == RailwayInfrastructureKind.STATION) {
            RailwayMaintenanceRecord manual = new RailwayMaintenanceRecord(UUID.randomUUID(),
                    infrastructureId, incidentId, infra.settlementId(), infra.dimension(), infra.anchor(),
                    RailwayMaintenanceStatus.MANUAL_REQUIRED, null, null, clampPriority(priority),
                    safeTick, safeTick, safeTick,
                    "station repair requires operator rebuild and re-registration; Create station "
                            + "block replacement creates a new edge-point UUID");
            data.addRailwayMaintenance(manual);
            return manual;
        }
        List<RailwayMaintenanceServiceTargets.Target> targets = repairTargets(infra);
        if (targets.isEmpty()) {
            RailwayInfrastructureService.AssetInspection inspection = infrastructure.inspect(infra, safeTick);
            if (inspection.status() == RailwayInfrastructureStatus.OPERATIONAL) {
                infrastructure.refresh(infra.id(), safeTick);
                return null;
            }
            throw new SettlementDataException(
                    "no loaded repairable mismatches observed; repair deferred without force-loading");
        }
        for (RailwayMaintenanceServiceTargets.Target target : targets) {
            if (target.obstructed()) {
                RailwayMaintenanceRecord manual = new RailwayMaintenanceRecord(UUID.randomUUID(),
                        infrastructureId, incidentId, infra.settlementId(), infra.dimension(), infra.anchor(),
                        RailwayMaintenanceStatus.MANUAL_REQUIRED, null, null, clampPriority(priority),
                        safeTick, safeTick, safeTick,
                        bound("repair blocked by unrelated block at " + target.position().toShortString()
                                + "; clear obstruction and request repair again", 240));
                data.addRailwayMaintenance(manual);
                return manual;
            }
        }
        List<AdaptationOperation> operations = new ArrayList<>();
        Map<ItemResource, Integer> required = new LinkedHashMap<>();
        for (RailwayMaintenanceServiceTargets.Target target : targets) {
            BlockPos local = target.position().subtract(infra.anchor());
            operations.add(new AdaptationOperation(local.getX(), local.getY(), local.getZ(),
                    target.expectedState()));
            String itemId = StructureBlueprint.itemIdFor(target.expectedState());
            ResourceLocation id = ResourceLocation.tryParse(itemId);
            if (id == null) {
                throw new SettlementDataException("invalid expected repair block " + target.expectedState());
            }
            if (!StructureBlueprint.isAirState(itemId)) {
                required.merge(ItemResource.of(id), 1, Integer::sum);
            }
        }
        var warehouse = data.centralWarehouse(owner.id()).orElse(null);
        BlockPos storagePos = warehouse == null || warehouse.containers().isEmpty()
                ? infra.anchor() : warehouse.containers().getFirst();
        UUID projectId = UUID.randomUUID();
        String message = bound("railway repair " + infra.kind() + " " + infra.id() + ": "
                + operations.size() + " target block(s)", 240);
        ConstructionProject project = new ConstructionProject(projectId, owner.id(),
                ResourceLocation.parse(RailwayInfrastructureService.REPAIR_BUILDING_ID),
                infra.dimension(), infra.anchor(), storagePos, ProjectStatus.PLANNED, 0, required,
                Map.of(), safeTick, safeTick, message, clampPriority(priority), true, List.of(), 0,
                operations);
        if (warehouse != null && !warehouse.containers().isEmpty()) {
            project = MaterialSupply.initialReservation(data, world, BuildingRegistry.current(), project,
                    safeTick);
        } else {
            project = project.withStatus(ProjectStatus.WAITING_FOR_MATERIALS,
                    "owner settlement has no central warehouse material source", safeTick);
        }
        data.addProject(project);
        RailwayMaintenanceStatus status = project.status() == ProjectStatus.WAITING_FOR_MATERIALS
                ? RailwayMaintenanceStatus.AWAITING_MATERIALS : RailwayMaintenanceStatus.OPEN;
        RailwayMaintenanceRecord record = new RailwayMaintenanceRecord(UUID.randomUUID(),
                infrastructureId, incidentId, infra.settlementId(), infra.dimension(), infra.anchor(),
                status, projectId, null, clampPriority(priority), safeTick, safeTick, 0L,
                bound(project.message(), 240));
        try {
            data.addRailwayMaintenance(record);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updateProject(project.withStatusAndReservations(ProjectStatus.CANCELLED,
                        List.of(), "railway maintenance record persistence failed", safeTick));
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
        LOGGER.info("Planned railway maintenance {} for {} ({} target(s), {} material type(s), status {})",
                record.id(), infrastructureId, operations.size(), required.size(), status);
        return record;
    }

    private List<RailwayMaintenanceServiceTargets.Target> repairTargets(RailwayInfrastructureRecord infra) {
        List<RailwayInfrastructureService.RepairTarget> raw = infrastructure.repairTargets(infra);
        List<RailwayMaintenanceServiceTargets.Target> targets = new ArrayList<>();
        for (RailwayInfrastructureService.RepairTarget target : raw) {
            if (targets.size() >= MAX_REPAIR_TARGETS) break;
            targets.add(new RailwayMaintenanceServiceTargets.Target(target.position(),
                    target.expectedState(), target.obstructed()));
        }
        return List.copyOf(targets);
    }

    /** Advances one repair project with a bounded block budget. */
    public RailwayMaintenanceRecord advance(UUID maintenanceId, int maxBlocks, long tick,
            boolean requireWorker) throws SettlementDataException {
        RailwayMaintenanceRecord record = maintenanceId == null ? null
                : data.railwayMaintenance(maintenanceId).orElse(null);
        if (record == null) {
            throw new SettlementDataException("unknown railway maintenance: " + maintenanceId);
        }
        if (record.status().isTerminal()) return record;
        if (record.projectId() == null) {
            return updateIfChanged(record, RailwayMaintenanceStatus.MANUAL_REQUIRED, tick,
                    "maintenance has no repair project; manual disposition required");
        }
        if (requireWorker && (record.workerNpcId() == null || !workerPresent(record))) {
            return record;
        }
        ConstructionProject project = data.project(record.projectId()).orElse(null);
        if (project == null) {
            return updateIfChanged(record, RailwayMaintenanceStatus.BLOCKED, tick,
                    "repair project is missing from persistence");
        }
        long safeTick = Math.max(0L, tick);
        if (project.status() == ProjectStatus.COMPLETED) {
            return validateCompletion(record, safeTick);
        }
        if (project.status() == ProjectStatus.CANCELLED || project.status() == ProjectStatus.FAILED) {
            return updateIfChanged(record, RailwayMaintenanceStatus.CANCELLED, safeTick,
                    bound("repair project ended " + project.status() + ": " + project.message(), 240));
        }
        if (project.status() == ProjectStatus.PAUSED) {
            // A later unloaded target or temporary obstruction must not permanently strand the
            // request: retry from IN_PROGRESS so the executor can revalidate/block with current state.
            project = project.withStatus(ProjectStatus.IN_PROGRESS,
                    "railway maintenance retry after blocked state", safeTick);
            data.updateProject(project);
        }
        int budget = Math.max(1, Math.min(maxBlocks, 256));
        long stepTick = project.status() == ProjectStatus.WAITING_FOR_MATERIALS
                && project.reservations().isEmpty()
                ? Math.max(safeTick, project.updatedTick() + MaterialSupply.RETRY_INTERVAL_TICKS)
                : safeTick;
        ProjectExecutor.StepResult result;
        try {
            result = new ProjectExecutor().step(data, world, BuildingRegistry.current(), project,
                    stepTick, budget);
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Railway maintenance {} step failed: {}", record.id(), e.getMessage());
            return updateIfChanged(record, RailwayMaintenanceStatus.BLOCKED, safeTick,
                    bound("repair step failed: " + e.getMessage(), 240));
        }
        ConstructionProject updated = result.project();
        if (result.completed() || updated.status() == ProjectStatus.COMPLETED) {
            return validateCompletion(record, safeTick);
        }
        if (updated.status() == ProjectStatus.WAITING_FOR_MATERIALS) {
            return updateIfChanged(record, RailwayMaintenanceStatus.AWAITING_MATERIALS, safeTick,
                    bound(updated.message(), 240));
        }
        if (updated.status() == ProjectStatus.PAUSED) {
            return updateIfChanged(record, RailwayMaintenanceStatus.BLOCKED, safeTick,
                    bound(updated.message(), 240));
        }
        if (updated.status() == ProjectStatus.CANCELLED || updated.status() == ProjectStatus.FAILED) {
            return updateIfChanged(record, RailwayMaintenanceStatus.CANCELLED, safeTick,
                    bound("repair project ended " + updated.status() + ": " + updated.message(), 240));
        }
        return updateIfChanged(record, RailwayMaintenanceStatus.IN_PROGRESS, safeTick,
                bound(updated.message(), 240));
    }

    private RailwayMaintenanceRecord validateCompletion(RailwayMaintenanceRecord record, long tick)
            throws SettlementDataException {
        if (data.railwayInfrastructure(record.infrastructureId()).isEmpty()) {
            return updateIfChanged(record, RailwayMaintenanceStatus.CANCELLED, tick,
                    "infrastructure record is missing; repair cannot be verified");
        }
        RailwayInfrastructureService.AssetInspection inspection =
                infrastructure.refresh(record.infrastructureId(), tick);
        if (inspection.status() == RailwayInfrastructureStatus.OPERATIONAL) {
            return updateIfChanged(record, RailwayMaintenanceStatus.COMPLETED, tick,
                    bound("repair targets validated; infrastructure OPERATIONAL", 240));
        }
        if (inspection.status() == RailwayInfrastructureStatus.UNKNOWN) {
            return updateIfChanged(record, RailwayMaintenanceStatus.VALIDATING, tick,
                    bound("repair targets validated but infrastructure has unloaded positions ("
                            + inspection.unloadedBlocks()
                            + "); awaiting loaded verification", 240));
        }
        return updateIfChanged(record, RailwayMaintenanceStatus.BLOCKED, tick,
                bound("repair project completed but infrastructure is " + inspection.status()
                        + " with " + inspection.mismatches().size()
                        + " remaining mismatch(es); another repair request is required", 240));
    }

    /** Bounded scheduled pass: reconciles dead/moved workers and advances at most one staffed repair. */
    public int scheduledPass(long tick) {
        reconcileWorkers(tick);
        List<RailwayMaintenanceRecord> active = data.railwayMaintenances().stream()
                .filter(record -> record.status().isActive())
                .filter(record -> record.projectId() != null)
                .filter(record -> record.workerNpcId() != null)
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        if (active.isEmpty()) {
            advanceCursor = 0;
            return 0;
        }
        int start = Math.max(0, advanceCursor) % active.size();
        for (int step = 0; step < active.size(); step++) {
            RailwayMaintenanceRecord record = active.get((start + step) % active.size());
            if (!workerPresent(record)) continue;
            advanceCursor = (start + step + 1) % active.size();
            try {
                advance(record.id(), 2, tick, true);
                return 1;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Scheduled railway maintenance {} failed: {}", record.id(), e.getMessage());
            }
        }
        return 0;
    }

    private boolean workerInvalid(RailwayMaintenanceRecord record, NpcRecord npc) {
        if (npc == null || !npc.isAlive() || !npc.isResident()) return true;
        if (!Objects.equals(npc.settlementId(), record.settlementId())) return true;
        if (!Objects.equals(npc.dimension(), record.dimension())) return true;
        SettlementRecord settlement = data.get(record.settlementId()).orElse(null);
        if (settlement == null || !data.isSettlementActive(record.settlementId())) return true;
        if (!settlement.dimension().equals(record.dimension())) return true;
        if (!Objects.equals(npc.factionId(), settlement.blocId())) return true;
        if (!RAILWAY_MAINTAINER_PROFESSION.equals(npc.professionId())) return true;
        return false;
    }

    public void reconcileWorkers(long tick) {
        long safeTick = Math.max(0L, tick);
        for (RailwayMaintenanceRecord record : List.copyOf(data.railwayMaintenances())) {
            if (!record.status().isActive() || record.workerNpcId() == null) continue;
            NpcRecord npc = data.npc(record.workerNpcId()).orElse(null);
            if (!workerInvalid(record, npc)) continue;
            UUID clearedNpc = record.workerNpcId();
            RailwayMaintenanceRecord cleared = new RailwayMaintenanceRecord(record.id(),
                    record.infrastructureId(), record.incidentId(), record.settlementId(),
                    record.dimension(), record.anchor(), record.status(), record.projectId(), null,
                    record.priority(), record.createdTick(), Math.max(safeTick, record.updatedTick()),
                    record.completedTick(), bound("maintenance worker unavailable; reassignment required", 240));
            try {
                data.updateRailwayMaintenance(cleared);
                restoreMaintainerIfOffDuty(data, clearedNpc);
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not clear railway worker for {}: {}", record.id(), e.getMessage());
            }
        }
    }

    static void restoreMaintainerIfOffDuty(NewFrontiersWorldData data, UUID npcId) {
        if (data == null || npcId == null || RailwaySecurityService.hasActiveDuty(data, npcId)) return;
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || !npc.isAlive() || !npc.isResident()) return;
        if (!RAILWAY_MAINTAINER_PROFESSION.equals(npc.professionId())) return;
        try {
            data.updateNpc(npc.withProfession(NpcRecord.NO_PROFESSION));
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not clear railway maintainer profession for {}: {}", npcId, e.getMessage());
        }
    }

    private BlockPos currentRepairTarget(RailwayMaintenanceRecord record) {
        if (record.projectId() != null) {
            ConstructionProject project = data.project(record.projectId()).orElse(null);
            if (project != null && !project.adaptationOperations().isEmpty()) {
                int index = Math.max(0, Math.min(project.blockIndex(),
                        project.adaptationOperations().size() - 1));
                AdaptationOperation operation = project.adaptationOperations().get(index);
                return project.origin().offset(operation.x(), operation.y(), operation.z());
            }
        }
        return record.anchor();
    }

    public boolean workerPresent(RailwayMaintenanceRecord record) {
        if (record == null || record.workerNpcId() == null) return false;
        NpcRecord npc = data.npc(record.workerNpcId()).orElse(null);
        if (workerInvalid(record, npc)) return false;
        if (server == null) return true;
        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) return false;
        if (npc.entityUuid() == null) return false;
        var entity = level.getEntity(npc.entityUuid());
        if (!(entity instanceof NpcEntity npcEntity) || !npcEntity.isAlive()) return false;
        if (!level.isLoaded(npcEntity.blockPosition())) return false;
        BlockPos target = currentRepairTarget(record);
        if (!level.isLoaded(target)) return false;
        double rangeSqr = WORKER_RANGE * WORKER_RANGE;
        return npcEntity.distanceToSqr(target.getX() + 0.5, target.getY() + 0.5,
                target.getZ() + 0.5) <= rangeSqr;
    }

    public RailwayMaintenanceRecord assignWorker(UUID maintenanceId, UUID npcId, long tick)
            throws SettlementDataException {
        RailwayMaintenanceRecord record = maintenanceId == null ? null
                : data.railwayMaintenance(maintenanceId).orElse(null);
        if (record == null) throw new SettlementDataException("unknown railway maintenance: " + maintenanceId);
        if (record.status().isTerminal()) {
            throw new SettlementDataException("maintenance is already " + record.status());
        }
        SettlementRecord settlement = data.get(record.settlementId()).orElse(null);
        if (settlement == null || !data.isSettlementActive(record.settlementId())) {
            throw new SettlementDataException("maintenance settlement is not active");
        }
        NpcRecord npc = npcId == null ? null : data.npc(npcId).orElse(null);
        if (npc == null || !npc.isAlive() || !npc.isResident()) {
            throw new SettlementDataException("maintenance worker must be a living resident NPC");
        }
        if (!Objects.equals(npc.settlementId(), record.settlementId())) {
            throw new SettlementDataException("maintenance worker belongs to another settlement");
        }
        if (!Objects.equals(npc.dimension(), record.dimension())
                || !settlement.dimension().equals(record.dimension())) {
            throw new SettlementDataException("maintenance worker is in another dimension");
        }
        if (!Objects.equals(npc.factionId(), settlement.blocId())) {
            throw new SettlementDataException("maintenance worker faction does not match the settlement");
        }
        if (NpcRecord.CARAVAN_ESCORT_PROFESSION.equals(npc.professionId()) || npc.isTemporaryEscort()) {
            throw new SettlementDataException("NPC is busy with a trade caravan escort");
        }
        if (com.newfrontiers.production.ProductionSiteService.isProductionWorker(data, npcId)) {
            throw new SettlementDataException("NPC is assigned to a production site");
        }
        for (com.newfrontiers.construction.WorkerAssignment assignment : data.workers()) {
            if (npcId.equals(assignment.npcId())
                    && assignment.status() != com.newfrontiers.construction.WorkerAssignment.Status.RELEASED) {
                throw new SettlementDataException("NPC holds an active construction worker assignment");
            }
        }
        if (data.isSettlementActive(record.settlementId())
                && data.railwayPatrolForNpc(npcId)
                        .filter(patrol -> patrol.status() == RailwayPatrolStatus.ACTIVE).isPresent()) {
            throw new SettlementDataException("NPC already has an active railway patrol assignment");
        }
        boolean otherMaintenance = data.railwayMaintenances().stream()
                .filter(other -> !other.id().equals(record.id()))
                .filter(other -> other.status().isActive())
                .anyMatch(other -> npcId.equals(other.workerNpcId()));
        if (otherMaintenance) {
            throw new SettlementDataException("NPC is already assigned to another railway maintenance");
        }
        boolean professionChanged = !RAILWAY_MAINTAINER_PROFESSION.equals(npc.professionId());
        if (professionChanged) {
            data.updateNpc(npc.withProfession(RAILWAY_MAINTAINER_PROFESSION));
        }
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (armory != null) {
            try {
                armory.ensureLoadout(npcId, null);
            } catch (SettlementDataException | RuntimeException e) {
                if (professionChanged) {
                    try {
                        NpcRecord latest = data.npc(npcId).orElse(npc);
                        data.updateNpc(latest.withProfession(npc.professionId()));
                    } catch (SettlementDataException | RuntimeException restore) {
                        e.addSuppressed(restore);
                    }
                }
                if (e instanceof SettlementDataException sde) throw sde;
                throw new SettlementDataException("could not disarm railway maintainer: "
                        + e.getMessage(), e);
            }
        }
        long safeTick = Math.max(0L, tick);
        RailwayMaintenanceRecord updated = new RailwayMaintenanceRecord(record.id(),
                record.infrastructureId(), record.incidentId(), record.settlementId(), record.dimension(),
                record.anchor(), record.status(), record.projectId(), npcId, record.priority(),
                record.createdTick(), Math.max(safeTick, record.updatedTick()), record.completedTick(),
                bound("railway maintainer " + npcId + " assigned", 240));
        data.updateRailwayMaintenance(updated);
        return updated;
    }

    /** Cancels a repair, releasing unconsumed soft reservations; placed blocks are not removed. */
    public RailwayMaintenanceRecord cancel(UUID maintenanceId, long tick, String reason)
            throws SettlementDataException {
        RailwayMaintenanceRecord record = maintenanceId == null ? null
                : data.railwayMaintenance(maintenanceId).orElse(null);
        if (record == null) throw new SettlementDataException("unknown railway maintenance: " + maintenanceId);
        if (record.status().isTerminal()) return record;
        long safeTick = Math.max(0L, tick);
        if (record.projectId() != null) {
            ConstructionProject project = data.project(record.projectId()).orElse(null);
            if (project != null && !project.status().isTerminal()) {
                ProjectStatus next = project.status().canTransitionTo(ProjectStatus.CANCELLED)
                        ? ProjectStatus.CANCELLED : ProjectStatus.FAILED;
                data.updateProject(project.withStatusAndReservations(next, List.of(),
                        bound(reason == null ? "railway maintenance cancelled" : reason, 240), safeTick));
            }
        }
        RailwayMaintenanceRecord cancelled = updateIfChanged(record, RailwayMaintenanceStatus.CANCELLED,
                safeTick, bound(reason == null ? "railway maintenance cancelled" : reason, 240));
        return cancelled;
    }

    private RailwayMaintenanceRecord updateIfChanged(RailwayMaintenanceRecord record,
            RailwayMaintenanceStatus status, long tick, String message) throws SettlementDataException {
        long safeTick = Math.max(0L, tick);
        if (record.status() == status && record.message().equals(message)) return record;
        long updatedTick = Math.max(safeTick, record.updatedTick());
        long completed = status.isTerminal() ? Math.max(updatedTick, record.completedTick()) : 0L;
        RailwayMaintenanceRecord updated = new RailwayMaintenanceRecord(record.id(),
                record.infrastructureId(), record.incidentId(), record.settlementId(), record.dimension(),
                record.anchor(), status, record.projectId(), record.workerNpcId(), record.priority(),
                record.createdTick(), updatedTick, completed, bound(message, 240));
        data.updateRailwayMaintenance(updated);
        if (status.isTerminal() && record.workerNpcId() != null) {
            restoreMaintainerIfOffDuty(data, record.workerNpcId());
        }
        return updated;
    }

    private static int clampPriority(int priority) {
        return Math.max(-100, Math.min(100, priority));
    }

    public Optional<RailwayMaintenanceRecord> get(UUID id) {
        return id == null ? Optional.empty() : data.railwayMaintenance(id);
    }

    public List<RailwayMaintenanceRecord> list() {
        return data.railwayMaintenances().stream()
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public RailwayInfrastructureService infrastructure() {
        return infrastructure;
    }

    public String metricsSummary() {
        long active = data.railwayMaintenances().stream()
                .filter(record -> record.status().isActive()).count();
        long awaiting = data.railwayMaintenances().stream()
                .filter(record -> record.status() == RailwayMaintenanceStatus.AWAITING_MATERIALS).count();
        return "maintenances=" + data.railwayMaintenances().size() + " active=" + active
                + " awaitingMaterials=" + awaiting + " projects=" + data.projects().size();
    }

    private static String bound(String text, int max) {
        return RailwayInfrastructureService.bound(text, max);
    }

    /** Small holder type kept package-visible for tests. */
    static final class RailwayMaintenanceServiceTargets {
        private RailwayMaintenanceServiceTargets() {
        }

        record Target(BlockPos position, String expectedState, boolean obstructed) {
        }
    }
}
