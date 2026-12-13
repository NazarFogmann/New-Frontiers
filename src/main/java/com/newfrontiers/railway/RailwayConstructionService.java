package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Persistent autonomous railway construction orchestration.
 *
 * <p>A project moves through planning, approval, funding, crew assignment, progressive physical
 * placement and Create verification. The cursor advances only after {@link RailwayTrackBuilder}
 * confirms the physical rail block. Every step is journaled before placement so a restart can
 * reconcile the actual world state without duplicating track.</p>
 */
public final class RailwayConstructionService {
    private final NewFrontiersWorldData data;
    private final RailwayWorld world;
    private final RailwayTrackBuilder builder;
    private final RailwayFundingService funding;
    private final CreateRailwayAdapter adapter;
    private final RailwayCostModel costModel;
    private final RailwayRoutePlanner.Options plannerOptions;

    public RailwayConstructionService(NewFrontiersWorldData data, RailwayWorld world,
            RailwayFundingService funding, RailwayCostModel costModel,
            RailwayRoutePlanner.Options plannerOptions, CreateRailwayAdapter adapter) {
        if (data == null || world == null || funding == null || costModel == null
                || plannerOptions == null) {
            throw new IllegalArgumentException("construction service dependencies are required");
        }
        this.data = data;
        this.world = world;
        this.builder = new RailwayTrackBuilder(world);
        this.funding = funding;
        this.costModel = costModel;
        this.plannerOptions = plannerOptions;
        this.adapter = adapter;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public RailwayFundingService funding() {
        return funding;
    }

    public RailwayCostModel costModel() {
        return costModel;
    }

    public RailwayTrackBuilder builder() {
        return builder;
    }

    public RailwayCrew createCrew(UUID settlementId, String name, ResourceKey<Level> dimension,
            BlockPos position, long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        RailwayCrew crew = RailwayCrew.create(name, settlementId, dimension, position, tick);
        data.addRailwayCrew(crew);
        return crew;
    }

    public List<RailwayCrew> crews() {
        return data.railwayCrews().stream()
                .sorted(Comparator.comparing(RailwayCrew::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(crew -> crew.id().toString()))
                .toList();
    }

    public Optional<RailwayCrew> crew(UUID crewId) {
        return data.railwayCrew(crewId);
    }

    public RailwayCrew assignCrew(UUID projectId, UUID crewId, long tick)
            throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        RailwayCrew crew = data.railwayCrew(crewId)
                .orElseThrow(() -> new SettlementDataException("unknown railway crew: " + crewId));
        if (crew.status() == RailwayCrewStatus.ASSIGNED || crew.status() == RailwayCrewStatus.CONSTRUCTING) {
            throw new SettlementDataException("railway crew is already assigned");
        }
        if (!crew.settlementId().equals(project.settlementId())) {
            throw new SettlementDataException("railway crew belongs to another settlement");
        }
        RailwayCrew updatedCrew = crew.withAssignment(projectId, RailwayCrewStatus.ASSIGNED,
                crew.position(), tick, "assigned to project " + projectId);
        data.updateRailwayCrew(updatedCrew);
        RailwayConstructionStatus next = project.status() == RailwayConstructionStatus.FUNDED
                ? RailwayConstructionStatus.READY : project.status();
        RailwayConstructionProject updatedProject = project.withCrew(crewId, next, tick,
                "crew assigned: " + updatedCrew.name());
        data.updateRailwayConstructionProject(updatedProject);
        return updatedCrew;
    }

    public RailwayCrew createAndAssignCrew(UUID projectId, String name, long tick)
            throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        RailwayCrew crew = createCrew(project.settlementId(), name, dimensionOf(project),
                pathStart(project), tick);
        return assignCrew(projectId, crew.id(), tick);
    }

    public RailwayCrew releaseCrew(UUID crewId, long tick) throws SettlementDataException {
        RailwayCrew crew = data.railwayCrew(crewId)
                .orElseThrow(() -> new SettlementDataException("unknown railway crew: " + crewId));
        if (crew.projectId() != null) {
            data.railwayConstructionProject(crew.projectId()).ifPresent(project -> {
                try {
                    data.updateRailwayConstructionProject(project.withCrew(null,
                            project.status() == RailwayConstructionStatus.IN_PROGRESS
                                    ? RailwayConstructionStatus.PAUSED : project.status(),
                            tick, "crew released"));
                } catch (SettlementDataException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
        RailwayCrew released = crew.withAssignment(null, RailwayCrewStatus.IDLE, crew.position(), tick,
                "released");
        data.updateRailwayCrew(released);
        return released;
    }

    public PlanResult plan(UUID settlementId, UUID sourceWaypointId, UUID destinationWaypointId,
            long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        Waypoint source = data.waypoint(sourceWaypointId)
                .orElseThrow(() -> new SettlementDataException("unknown source waypoint"));
        Waypoint destination = data.waypoint(destinationWaypointId)
                .orElseThrow(() -> new SettlementDataException("unknown destination waypoint"));
        if (source.id().equals(destination.id())) {
            throw new SettlementDataException("source and destination waypoints must differ");
        }
        if (!source.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("railway endpoints must share a dimension");
        }
        RailwayRoutePlanner planner = new RailwayRoutePlanner(world, costModel, plannerOptions);
        RailwayRouteDecision decision = planner.plan(UUID.randomUUID(), source, destination,
                source.id(), destination.id(), tick);
        data.addRailwayRouteDecision(decision);
        RailwayRouteCandidate selected = decision.selected().orElse(null);
        if (selected == null || !selected.isBuildable()) {
            return new PlanResult(decision, null, null);
        }
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decision.id(), source.id(),
                destination.id(), source.dimension(), selected.kind(), RailwaySegmentStatus.PLANNED,
                selected.path(), selected.length(), selected.bridgeLength(), selected.tunnelLength(),
                0, Math.max(0L, tick), Math.max(0L, tick), "planned " + selected.id());
        data.addRailwaySegment(segment);
        RailwayConstructionProject project = new RailwayConstructionProject(UUID.randomUUID(),
                segment.id(), settlementId, decision.id(), RailwayConstructionStatus.ROUTE_ALTERNATIVES_READY,
                null, 0, 0, Math.max(0, selected.path().size()), null, selected.cost(), -1, "",
                Math.max(0L, tick), Math.max(0L, tick), 0L, "route alternatives ready");
        data.addRailwayConstructionProject(project);
        return new PlanResult(decision, segment, project);
    }

    public RailwayConstructionProject approve(UUID projectId, long tick)
            throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.ROUTE_ALTERNATIVES_READY
                && project.status() != RailwayConstructionStatus.PROPOSED) {
            throw new SettlementDataException("project is not awaiting route approval: " + project.status());
        }
        RailwayRouteDecision decision = requireDecision(project);
        data.updateRailwayRouteDecision(decision.withStatus(RailwayRouteStatus.APPROVED,
                "approved for funding"));
        RailwayConstructionProject updated = project.withStatus(
                RailwayConstructionStatus.WAITING_FOR_FUNDING, tick, "route approved; awaiting funding");
        data.updateRailwayConstructionProject(updated);
        return updated;
    }

    public RailwayFundingService.Estimate estimate(UUID projectId) throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        return funding.estimate(project.settlementId(), project.estimatedCost());
    }

    public RailwayConstructionProject fund(UUID projectId, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.WAITING_FOR_FUNDING
                && project.status() != RailwayConstructionStatus.BLOCKED_BY_RESOURCES) {
            throw new SettlementDataException("project is not awaiting funding: " + project.status());
        }
        RailwayFundingService.Estimate estimate = funding.estimate(project.settlementId(),
                project.estimatedCost());
        if (!estimate.fundable()) {
            RailwayConstructionProject blocked = project.withStatus(
                    RailwayConstructionStatus.BLOCKED_BY_RESOURCES, tick,
                    "funding blocked: missing " + estimate.missing()
                            + (estimate.provenance().missing().isEmpty() ? ""
                                    : " provenance=" + estimate.provenance().missing()));
            data.updateRailwayConstructionProject(blocked);
            return blocked;
        }
        RailwayFundingReservation reservation = funding.reserve(project.id(), project.settlementId(),
                project.estimatedCost(), tick);
        RailwayConstructionProject funded = project.withReservation(reservation.id(),
                RailwayConstructionStatus.FUNDED, tick,
                "funded with reservation " + reservation.id());
        data.updateRailwayConstructionProject(funded);
        RailwaySegment segment = requireSegment(funded);
        data.updateRailwaySegment(segment.withStatus(RailwaySegmentStatus.FUNDED, tick, "funded"));
        data.updateRailwayRouteDecision(requireDecision(funded).withStatus(RailwayRouteStatus.FUNDED,
                "funded"));
        return funded;
    }

    public RailwayConstructionProject start(UUID projectId, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.FUNDED
                && project.status() != RailwayConstructionStatus.READY
                && project.status() != RailwayConstructionStatus.WAITING_FOR_CREW) {
            throw new SettlementDataException("project cannot start from " + project.status());
        }
        if (project.crewId() == null) {
            RailwayConstructionProject waiting = project.withStatus(
                    RailwayConstructionStatus.WAITING_FOR_CREW, tick, "waiting for a crew");
            data.updateRailwayConstructionProject(waiting);
            throw new SettlementDataException("project needs an assigned railway crew");
        }
        if (project.reservationId() == null) {
            throw new SettlementDataException("project has no funding reservation");
        }
        RailwayFundingReservation reservation = data.railwayFundingReservation(project.reservationId())
                .orElseThrow(() -> new SettlementDataException("funding reservation missing"));
        if (reservation.status() == RailwayFundingStatus.RESERVED) {
            funding.consume(reservation.id(), tick);
        } else if (reservation.status() != RailwayFundingStatus.CONSUMED) {
            throw new SettlementDataException("funding reservation is not payable: " + reservation.status());
        }
        RailwayConstructionProject started = project.withStatus(
                RailwayConstructionStatus.IN_PROGRESS, tick, "construction started");
        data.updateRailwayConstructionProject(started);
        data.updateRailwaySegment(requireSegment(started)
                .withStatus(RailwaySegmentStatus.CONSTRUCTING, tick, "construction started"));
        RailwayCrew crew = data.railwayCrew(project.crewId()).orElse(null);
        if (crew != null) {
            data.updateRailwayCrew(crew.withStatus(RailwayCrewStatus.CONSTRUCTING, tick,
                    "constructing project " + project.id()));
        }
        return started;
    }

    public AdvanceResult advance(UUID projectId, int maxSteps, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.IN_PROGRESS
                && project.status() != RailwayConstructionStatus.RECOVERY_REQUIRED) {
            throw new SettlementDataException("project is not under construction: " + project.status());
        }
        RailwaySegment segment = requireSegment(project);
        if (project.cursor() >= project.total()) {
            return finish(project, segment, tick, 0);
        }
        int steps = Math.max(1, maxSteps);
        int placedThisCall = 0;
        for (int step = 0; step < steps && project.cursor() < project.total(); step++) {
            int index = project.cursor();
            if (project.pendingIndex() != index) {
                project = project.withPending(index, "place track", tick,
                        "pending physical track placement at " + index);
                data.updateRailwayConstructionProject(project);
            }
            RailwayTrackBuilder.Result result = builder.place(segment.dimension(), segment.kind(),
                    segment.path(), index);
            if (!result.success()) {
                RailwayConstructionProject blocked = project.withStatus(
                        statusFor(result.outcome()), tick, result.message());
                data.updateRailwayConstructionProject(blocked);
                data.updateRailwaySegment(segment.withStatus(RailwaySegmentStatus.BLOCKED, tick,
                        result.message()));
                return new AdvanceResult(blocked, segment, placedThisCall, result.message());
            }
            int nextCursor = index + 1;
            project = project.withClearedPending(nextCursor, project.placed() + 1, tick,
                    result.message());
            data.updateRailwayConstructionProject(project);
            segment = segment.withProgress(nextCursor, tick, result.message());
            data.updateRailwaySegment(segment);
            if (project.crewId() != null) {
                final RailwaySegment currentSegment = segment;
                final int cursorForCrew = nextCursor;
                data.railwayCrew(project.crewId()).ifPresent(crew -> {
                    try {
                        int positionIndex = Math.min(cursorForCrew, currentSegment.path().size() - 1);
                        data.updateRailwayCrew(crew.withProgress(cursorForCrew,
                                currentSegment.path().get(positionIndex), tick,
                                "advanced to " + cursorForCrew));
                    } catch (SettlementDataException e) {
                        throw new IllegalStateException(e);
                    }
                });
            }
            placedThisCall++;
        }
        if (project.cursor() >= project.total()) {
            return finish(project, segment, tick, placedThisCall);
        }
        return new AdvanceResult(project, segment, placedThisCall, "advanced " + placedThisCall + " block(s)");
    }

    private AdvanceResult finish(RailwayConstructionProject project, RailwaySegment segment, long tick,
            int placedThisCall) throws SettlementDataException {
        RailwayConstructionProject validating = project.withStatus(
                RailwayConstructionStatus.VALIDATING, tick, "construction complete; awaiting Create verification");
        data.updateRailwayConstructionProject(validating);
        data.updateRailwaySegment(segment.withStatus(RailwaySegmentStatus.COMPLETED, tick,
                "physical placement complete; awaiting Create verification"));
        return new AdvanceResult(validating, segment, placedThisCall, validating.message());
    }

    public RailwayConstructionProject validate(UUID projectId, long tick) throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.cursor() < project.total()) {
            throw new SettlementDataException("construction is not physically complete");
        }
        RailwaySegment segment = requireSegment(project);
        if (adapter == null || !adapter.available()) {
            RailwayConstructionProject blocked = project.withStatus(
                    RailwayConstructionStatus.BLOCKED_BY_CREATE, tick,
                    "Create adapter unavailable; physical track cannot be verified");
            data.updateRailwayConstructionProject(blocked);
            return blocked;
        }
        List<BlockPos> path = segment.path();
        boolean verified = !path.isEmpty()
                && adapter.trackGraphAt(segment.dimension(), path.getFirst())
                && adapter.trackGraphAt(segment.dimension(), path.get(path.size() / 2))
                && adapter.trackGraphAt(segment.dimension(), path.getLast());
        if (!verified) {
            RailwayConstructionProject blocked = project.withStatus(
                    RailwayConstructionStatus.BLOCKED_BY_CREATE, tick,
                    "Create does not recognize the constructed track graph");
            data.updateRailwayConstructionProject(blocked);
            data.updateRailwaySegment(segment.withStatus(RailwaySegmentStatus.CONSTRUCTING, tick,
                    "Create track graph verification failed"));
            return blocked;
        }
        RailwayConstructionProject completed = project.withStatus(
                RailwayConstructionStatus.COMPLETED, tick, "Create verified the operational track");
        data.updateRailwayConstructionProject(completed);
        data.updateRailwaySegment(segment.withStatus(RailwaySegmentStatus.OPERATIONAL, tick,
                "Create verified the operational track"));
        if (project.crewId() != null) {
            data.railwayCrew(project.crewId()).ifPresent(crew -> {
                try {
                    data.updateRailwayCrew(crew.withAssignment(null, RailwayCrewStatus.IDLE,
                            crew.position(), tick, "construction completed"));
                } catch (SettlementDataException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
        return completed;
    }

    public RailwayConstructionProject pause(UUID projectId, long tick) throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.IN_PROGRESS) {
            throw new SettlementDataException("project is not in progress");
        }
        RailwayConstructionProject paused = project.withStatus(
                RailwayConstructionStatus.PAUSED, tick, "paused by operator");
        data.updateRailwayConstructionProject(paused);
        return paused;
    }

    public RailwayConstructionProject resume(UUID projectId, long tick) throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.status() != RailwayConstructionStatus.PAUSED
                && !project.status().isBlocked()
                && project.status() != RailwayConstructionStatus.RECOVERY_REQUIRED) {
            throw new SettlementDataException("project cannot resume from " + project.status());
        }
        RailwayConstructionProject resumed = project.withStatus(
                RailwayConstructionStatus.IN_PROGRESS, tick, "resumed");
        data.updateRailwayConstructionProject(resumed);
        data.updateRailwaySegment(requireSegment(resumed)
                .withStatus(RailwaySegmentStatus.CONSTRUCTING, tick, "resumed"));
        return resumed;
    }

    public RailwayConstructionProject cancel(UUID projectId, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.isTerminal()) {
            throw new SettlementDataException("project is already terminal");
        }
        if (project.reservationId() != null) {
            RailwayFundingReservation reservation = data.railwayFundingReservation(project.reservationId())
                    .orElse(null);
            if (reservation != null && reservation.status() == RailwayFundingStatus.RESERVED) {
                funding.release(reservation.id(), tick);
            }
        }
        RailwayConstructionProject cancelled = project.withStatus(
                RailwayConstructionStatus.CANCELLED, tick,
                "cancelled; physically placed track is retained and never destroyed automatically");
        data.updateRailwayConstructionProject(cancelled);
        data.updateRailwaySegment(requireSegment(cancelled)
                .withStatus(RailwaySegmentStatus.CANCELLED, tick, "project cancelled"));
        if (project.crewId() != null) {
            data.railwayCrew(project.crewId()).ifPresent(crew -> {
                try {
                    data.updateRailwayCrew(crew.withAssignment(null, RailwayCrewStatus.IDLE,
                            crew.position(), tick, "project cancelled"));
                } catch (SettlementDataException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
        return cancelled;
    }

    public RailwayConstructionProject reconcile(UUID projectId, long tick)
            throws SettlementDataException {
        RailwayConstructionProject project = requireProject(projectId);
        if (project.cursor() >= project.total()) {
            return project;
        }
        RailwaySegment segment = requireSegment(project);
        int index = project.cursor();
        RailwayTrackBuilder.Result result = builder.place(segment.dimension(), segment.kind(),
                segment.path(), index);
        if (result.outcome() == RailwayTrackBuilder.Outcome.ALREADY_PRESENT) {
            RailwayConstructionProject reconciled = project.withClearedPending(index + 1,
                    project.placed() + 1, tick, "reconciled existing physical track at " + index);
            data.updateRailwayConstructionProject(reconciled);
            data.updateRailwaySegment(segment.withProgress(index + 1, tick,
                    "reconciled existing physical track"));
            return reconciled;
        }
        if (result.outcome() == RailwayTrackBuilder.Outcome.PLACED) {
            RailwayConstructionProject reconciled = project.withClearedPending(index + 1,
                    project.placed() + 1, tick, "recovered pending placement at " + index);
            data.updateRailwayConstructionProject(reconciled);
            data.updateRailwaySegment(segment.withProgress(index + 1, tick,
                    "recovered pending placement"));
            return reconciled;
        }
        RailwayConstructionProject blocked = project.withStatus(
                RailwayConstructionStatus.RECOVERY_REQUIRED, tick,
                "reconciliation could not verify the cursor: " + result.message());
        data.updateRailwayConstructionProject(blocked);
        return blocked;
    }

    private static RailwayConstructionStatus statusFor(RailwayTrackBuilder.Outcome outcome) {
        return switch (outcome) {
            case BLOCKED_UNLOADED -> RailwayConstructionStatus.BLOCKED_BY_UNLOADED_CHUNK;
            case BLOCKED_OBSTRUCTION, BLOCKED_GEOMETRY -> RailwayConstructionStatus.BLOCKED_BY_TERRAIN;
            case BLOCKED_CREATE -> RailwayConstructionStatus.BLOCKED_BY_CREATE;
            case FAILED -> RailwayConstructionStatus.RECOVERY_REQUIRED;
            default -> RailwayConstructionStatus.IN_PROGRESS;
        };
    }

    public Optional<RailwayConstructionProject> project(UUID id) {
        return data.railwayConstructionProject(id);
    }

    public List<RailwayConstructionProject> projects() {
        return data.railwayConstructionProjects().stream()
                .sorted(Comparator.comparingLong(RailwayConstructionProject::createdTick)
                        .thenComparing(project -> project.id().toString()))
                .toList();
    }

    public Optional<RailwaySegment> segment(UUID id) {
        return data.railwaySegment(id);
    }

    public List<RailwaySegment> segments() {
        return data.railwaySegments().stream()
                .sorted(Comparator.comparingLong(RailwaySegment::createdTick)
                        .thenComparing(segment -> segment.id().toString()))
                .toList();
    }

    public Optional<RailwayRouteDecision> decision(UUID id) {
        return data.railwayRouteDecision(id);
    }

    public List<RailwayRouteDecision> decisions() {
        return data.railwayRouteDecisions().stream()
                .sorted(Comparator.comparingLong(RailwayRouteDecision::createdTick)
                        .thenComparing(decision -> decision.id().toString()))
                .toList();
    }

    private RailwayConstructionProject requireProject(UUID id) throws SettlementDataException {
        return data.railwayConstructionProject(id)
                .orElseThrow(() -> new SettlementDataException("unknown railway construction project: " + id));
    }

    private RailwaySegment requireSegment(RailwayConstructionProject project)
            throws SettlementDataException {
        return data.railwaySegment(project.segmentId())
                .orElseThrow(() -> new SettlementDataException("construction project has no segment"));
    }

    private RailwayRouteDecision requireDecision(RailwayConstructionProject project)
            throws SettlementDataException {
        return data.railwayRouteDecision(project.routeDecisionId())
                .orElseThrow(() -> new SettlementDataException("construction project has no route decision"));
    }

    private ResourceKey<Level> dimensionOf(RailwayConstructionProject project)
            throws SettlementDataException {
        return requireSegment(project).dimension();
    }

    private BlockPos pathStart(RailwayConstructionProject project) throws SettlementDataException {
        List<BlockPos> path = requireSegment(project).path();
        return path.isEmpty() ? BlockPos.ZERO : path.getFirst();
    }

    /** Result of creating route alternatives and a project. */
    public record PlanResult(RailwayRouteDecision decision, RailwaySegment segment,
            RailwayConstructionProject project) {
        public boolean feasible() {
            return project != null;
        }
    }

    /** Result of one bounded construction advance. */
    public record AdvanceResult(RailwayConstructionProject project, RailwaySegment segment,
            int placedThisCall, String message) {
        public boolean complete() {
            return project.cursor() >= project.total();
        }
    }
}
