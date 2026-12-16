// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Bounded, deterministic terrain-aware railway planner.
 *
 * <p>The planner does not use straight-line distance alone. It samples real terrain on a bounded
 * grid, evaluates a direct surface line, perpendicular detours, a high viaduct, a low tunnel and a
 * mixed profile, counts bridge/tunnel spans from the chosen rail elevation, and compares the
 * resulting economic cost. A candidate is only feasible when all sampled chunks are loaded, the
 * gradient/gap limits are respected, no hard obstruction is crossed and the route is within budget.</p>
 *
 * <p>Physical construction in this phase places flat track at a constant rail elevation, using
 * bridge decks over low terrain and carved tunnels through high terrain. A pure surface candidate is
 * therefore only buildable when its grade is flat. This limitation is explicit in the candidate
 * reason rather than hidden.</p>
 */
public final class RailwayRoutePlanner {
    public static final int PLANNER_VERSION = 1;

    private final RailwayWorld world;
    private final RailwayCostModel costModel;
    private final Options options;

    public RailwayRoutePlanner(RailwayWorld world, RailwayCostModel costModel, Options options) {
        if (world == null || costModel == null || options == null) {
            throw new IllegalArgumentException("planner dependencies are required");
        }
        this.world = world;
        this.costModel = costModel;
        this.options = options;
    }

    public RailwayCostModel costModel() {
        return costModel;
    }

    public Options options() {
        return options;
    }

    public RailwayRouteDecision plan(UUID decisionId, Waypoint origin, Waypoint destination,
            UUID sourceWaypointId, UUID destinationWaypointId, long tick) throws SettlementDataException {
        if (origin == null || destination == null) {
            throw new SettlementDataException("route planning requires both waypoints");
        }
        if (!origin.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("railway route endpoints must be in the same dimension");
        }
        ResourceKey<Level> dimension = origin.dimension();
        List<BlockPos> direct = line(origin.position(), destination.position());
        Map<String, PathProfile> profiles = new LinkedHashMap<>();
        profiles.put("direct", profile(dimension, direct));

        int[] offsets = options.detourOffsets();
        for (int offset : offsets) {
            addDetour(profiles, dimension, origin.position(), destination.position(), offset, 1);
            addDetour(profiles, dimension, origin.position(), destination.position(), offset, -1);
        }

        List<RailwayRouteCandidate> candidates = new ArrayList<>();
        for (Map.Entry<String, PathProfile> entry : profiles.entrySet()) {
            if (candidates.size() >= options.maxCandidates()) {
                break;
            }
            addCandidates(candidates, entry.getKey(), entry.getValue(), origin, destination);
        }

        List<RailwayRouteCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator
                .comparing((RailwayRouteCandidate candidate) -> !candidate.feasible())
                .thenComparingLong(RailwayRouteCandidate::totalCost)
                .thenComparingInt(candidate -> candidate.kind().ordinal())
                .thenComparingInt(RailwayRouteCandidate::length)
                .thenComparing(RailwayRouteCandidate::id));
        if (sorted.size() > options.maxCandidates()) {
            sorted = new ArrayList<>(sorted.subList(0, options.maxCandidates()));
        }

        RailwayRouteCandidate selected = sorted.stream().filter(RailwayRouteCandidate::feasible)
                .findFirst().orElse(null);
        String selectedId = selected == null ? "" : selected.id();
        Map<ItemResource, Long> selectedCost = selected == null ? Map.of() : selected.cost();
        String message;
        if (selected == null) {
            message = "no feasible railway route: " + rejectionSummary(candidates);
        } else {
            message = "selected " + selected.id() + " (cost " + selected.totalCost() + ")";
        }
        return new RailwayRouteDecision(
                decisionId == null ? UUID.randomUUID() : decisionId,
                sourceWaypointId,
                destinationWaypointId,
                dimension,
                origin.position(),
                destination.position(),
                candidates,
                selectedId,
                selectedCost,
                PLANNER_VERSION,
                tick,
                RailwayRouteStatus.PROPOSED,
                message);
    }

    private void addDetour(Map<String, PathProfile> profiles, ResourceKey<Level> dimension,
            BlockPos origin, BlockPos destination, int offset, int side) {
        int lane = offset * side;
        if (origin.getX() == destination.getX() && origin.getZ() == destination.getZ()) {
            return;
        }
        if (origin.getZ() == destination.getZ()) {
            addDetourPath(profiles, dimension, "detour-axis-" + (side > 0 ? "left" : "right")
                    + "-" + offset, origin, destination, List.of(
                    new BlockPos(origin.getX(), origin.getY(), origin.getZ() + lane),
                    new BlockPos(destination.getX(), origin.getY(), origin.getZ() + lane)));
            return;
        }
        if (origin.getX() == destination.getX()) {
            addDetourPath(profiles, dimension, "detour-axis-" + (side > 0 ? "left" : "right")
                    + "-" + offset, origin, destination, List.of(
                    new BlockPos(origin.getX() + lane, origin.getY(), origin.getZ()),
                    new BlockPos(origin.getX() + lane, origin.getY(), destination.getZ())));
            return;
        }
        // Diagonal endpoints: two order-preserving L corners. These are real axis-aligned routes.
        addDetourPath(profiles, dimension, "detour-axis-corner-a-" + offset, origin, destination,
                List.of(new BlockPos(origin.getX(), origin.getY(), destination.getZ())));
        addDetourPath(profiles, dimension, "detour-axis-corner-b-" + offset, origin, destination,
                List.of(new BlockPos(destination.getX(), origin.getY(), origin.getZ())));
    }

    private void addDetourPath(Map<String, PathProfile> profiles, ResourceKey<Level> dimension,
            String id, BlockPos origin, BlockPos destination, List<BlockPos> corners) {
        List<BlockPos> path = new ArrayList<>();
        path.add(origin);
        BlockPos previous = origin;
        for (BlockPos corner : corners) {
            appendAxisLine(path, previous, corner);
            previous = corner;
        }
        appendAxisLine(path, previous, destination);
        if (path.size() < 2 || !RailwayGeometryPlanner.isCurveCompatible(path,
                RailwayGeometryPlanner.DEFAULT_TANGENT)) {
            return;
        }
        profiles.putIfAbsent(id, profile(dimension, path));
    }

    private static void appendAxisLine(List<BlockPos> path, BlockPos from, BlockPos to) {
        if (from.getX() != to.getX() && from.getZ() != to.getZ()) {
            throw new IllegalArgumentException("axis line must share one horizontal coordinate");
        }
        int steps = Math.abs(to.getX() - from.getX()) + Math.abs(to.getZ() - from.getZ());
        for (int step = 1; step <= steps; step++) {
            int x = from.getX() + Integer.signum(to.getX() - from.getX()) * Math.min(step,
                    Math.abs(to.getX() - from.getX()));
            int z = from.getZ() + Integer.signum(to.getZ() - from.getZ()) * Math.min(
                    Math.max(0, step - Math.abs(to.getX() - from.getX())),
                    Math.abs(to.getZ() - from.getZ()));
            path.add(new BlockPos(x, from.getY(), z));
        }
    }

    private void addCandidates(List<RailwayRouteCandidate> candidates, String pathId,
            PathProfile profile, Waypoint origin, Waypoint destination) {
        if (profile.samples.isEmpty()) {
            return;
        }
        if (profile.hasUnloaded()) {
            candidates.add(candidate(pathId + "-surface", RailwaySegmentKind.TRACK, profile,
                    origin, destination, profile.surfaceProfile(), false,
                    "terrain sampling encountered an unloaded chunk"));
            return;
        }
        if (profile.hasObstruction()) {
            candidates.add(candidate(pathId + "-surface", RailwaySegmentKind.TRACK, profile,
                    origin, destination, profile.surfaceProfile(), false,
                    "route crosses a non-natural obstruction or block entity"));
            return;
        }

        int min = profile.minSurface();
        int max = profile.maxSurface();
        int median = profile.medianSurface();
        int minY = world.minBuildHeight(origin.dimension());
        int maxY = world.maxBuildHeight(origin.dimension()) - 4;

        addElevationCandidate(candidates, pathId + "-surface", profile, origin, destination,
                profile.surfaceProfile(), RailwaySegmentKind.TRACK, minY, maxY);
        addElevationCandidate(candidates, pathId + "-bridge", profile, origin, destination,
                constantProfile(max + 1), RailwaySegmentKind.BRIDGE, minY, maxY);
        addElevationCandidate(candidates, pathId + "-tunnel", profile, origin, destination,
                constantProfile(min + 1), RailwaySegmentKind.TUNNEL, minY, maxY);
        addElevationCandidate(candidates, pathId + "-mixed", profile, origin, destination,
                constantProfile(median + 1), RailwaySegmentKind.MIXED, minY, maxY);
    }

    private static ElevationProfile constantProfile(int railY) {
        return pathIndex -> railY;
    }

    private void addElevationCandidate(List<RailwayRouteCandidate> candidates, String id,
            PathProfile profile, Waypoint origin, Waypoint destination, ElevationProfile elevation,
            RailwaySegmentKind requestedKind, int minY, int maxY) {
        if (candidates.size() >= options.maxCandidates()) {
            return;
        }
        if (profile.path.size() - 1 > options.maxRouteLength()) {            candidates.add(candidate(id, requestedKind, profile, origin, destination, elevation,
                    false, "route length exceeds the configured maximum"));
            return;
        }
        int railY = elevation.railYAt(0);
        if (railY < minY || railY > maxY) {
            candidates.add(candidate(id, requestedKind, profile, origin, destination, elevation,
                    false, "rail elevation is outside world build limits"));
            return;
        }
        int bridgeLength = 0;
        int tunnelLength = 0;
        int maxGradient = 0;
        for (int index = 0; index < profile.path.size(); index++) {
            int surface = profile.surfaceAt(index);
            int y = elevation.railYAt(index);
            if (surface < y - 1) {
                bridgeLength++;
            } else if (surface > y + 1) {
                tunnelLength++;
            }
            if (index > 0) {
                maxGradient = Math.max(maxGradient, Math.abs(y - elevation.railYAt(index - 1)));
            }
        }
        if (requestedKind != RailwaySegmentKind.TRACK && bridgeLength == 0 && tunnelLength == 0) {
            // No engineering span: an identical flat track candidate already exists.
            return;
        }
        RailwaySegmentKind kind = classify(requestedKind, bridgeLength, tunnelLength);
        boolean feasible = true;
        StringBuilder reason = new StringBuilder();
        if (options.exactFlatConstruction() && maxGradient > 0) {
            feasible = false;
            reason.append("surface grade ").append(maxGradient)
                    .append(" requires slope track; use a flat bridge/tunnel/detour profile");
        }
        if (bridgeLength > options.maxBridgeLength()) {
            feasible = false;
            appendReason(reason, "bridge span exceeds configured maximum");
        }
        if (tunnelLength > options.maxTunnelLength()) {
            feasible = false;
            appendReason(reason, "tunnel span exceeds configured maximum");
        }
        if (bridgeLength > 0 && railY > maxY) {
            feasible = false;
            appendReason(reason, "bridge deck is above build height");
        }
        if (!RailwayGeometryPlanner.isCurveCompatible(profile.path,
                RailwayGeometryPlanner.DEFAULT_TANGENT)) {
            feasible = false;
            appendReason(reason, "route needs an axis-aligned curve-compatible geometry plan");
        }
        if (reason.length() == 0) {
            reason.append("feasible ").append(kind).append(" profile");
            if (bridgeLength > 0 && bridgeLength < RailwayCostModel.SHORT_BRIDGE_LIMIT) {
                reason.append("; short bridge zero-cost policy applies (").append(bridgeLength)
                        .append(" blocks)");
            }
        }
        candidates.add(candidate(id, kind, profile, origin, destination, elevation, feasible,
                reason.toString(), bridgeLength, tunnelLength, maxGradient));
    }

    private RailwaySegmentKind classify(RailwaySegmentKind requested, int bridgeLength, int tunnelLength) {
        if (bridgeLength > 0 && tunnelLength > 0) {
            return RailwaySegmentKind.MIXED;
        }
        if (bridgeLength > 0) {
            return RailwaySegmentKind.BRIDGE;
        }
        if (tunnelLength > 0) {
            return RailwaySegmentKind.TUNNEL;
        }
        return requested == RailwaySegmentKind.MIXED ? RailwaySegmentKind.TRACK : requested;
    }

    private RailwayRouteCandidate candidate(String id, RailwaySegmentKind kind, PathProfile profile,
            Waypoint origin, Waypoint destination, ElevationProfile elevation, boolean feasible,
            String reason) {
        int bridgeLength = 0;
        int tunnelLength = 0;
        int maxGradient = 0;
        for (int index = 0; index < profile.path.size(); index++) {
            int surface = profile.surfaceAt(index);
            int y = elevation.railYAt(index);
            if (surface < y - 1) {
                bridgeLength++;
            } else if (surface > y + 1) {
                tunnelLength++;
            }
            if (index > 0) {
                maxGradient = Math.max(maxGradient, Math.abs(y - elevation.railYAt(index - 1)));
            }
        }
        return candidate(id, kind, profile, origin, destination, elevation, feasible, reason,
                bridgeLength, tunnelLength, maxGradient);
    }

    private RailwayRouteCandidate candidate(String id, RailwaySegmentKind kind, PathProfile profile,
            Waypoint origin, Waypoint destination, ElevationProfile elevation, boolean feasible,
            String reason, int bridgeLength, int tunnelLength, int maxGradient) {
        int length = profile.geometricLength();
        Map<ItemResource, Long> cost = costModel.routeCost(length, bridgeLength, tunnelLength,
                options.stationCount(), options.junctionCount());
        List<BlockPos> railPath = new ArrayList<>(profile.path.size());
        for (int index = 0; index < profile.path.size(); index++) {
            BlockPos point = profile.path.get(index);
            railPath.add(new BlockPos(point.getX(), elevation.railYAt(index), point.getZ()));
        }
        return new RailwayRouteCandidate(id, kind, railPath, length, bridgeLength, tunnelLength,
                maxGradient, cost, feasible, reason);
    }

    private PathProfile profile(ResourceKey<Level> dimension, List<BlockPos> path) {
        if (path.size() < 2) {
            return new PathProfile(path, List.of());
        }
        int sampleCount = Math.min(options.maxSamples(),
                Math.max(2, (path.size() - 1 + options.sampleStep() - 1) / options.sampleStep() + 1));
        List<TerrainSample> samples = new ArrayList<>(sampleCount);
        for (int index = 0; index < sampleCount; index++) {
            int pathIndex = sampleCount == 1 ? 0
                    : (int) Math.round((double) index * (path.size() - 1) / (sampleCount - 1));
            BlockPos point = path.get(pathIndex);
            samples.add(world.sample(dimension, point.getX(), point.getZ()));
        }
        return new PathProfile(path, samples);
    }

    private static String rejectionSummary(List<RailwayRouteCandidate> candidates) {
        if (candidates.isEmpty()) {
            return "no candidates could be generated";
        }
        StringBuilder builder = new StringBuilder();
        int count = 0;
        for (RailwayRouteCandidate candidate : candidates) {
            if (candidate.feasible()) {
                continue;
            }
            if (count++ > 0) {
                builder.append("; ");
            }
            builder.append(candidate.id()).append(": ").append(candidate.reason());
            if (count >= 4) {
                break;
            }
        }
        return builder.length() == 0 ? "all candidates rejected" : builder.toString();
    }

    private static void appendReason(StringBuilder builder, String reason) {
        if (builder.length() > 0) {
            builder.append("; ");
        }
        builder.append(reason);
    }

    /**
     * Bresenham-like horizontal line including both endpoints. The returned positions have y=0; the
     * planner decides the rail elevation separately.
     */
    public static List<BlockPos> line(BlockPos start, BlockPos end) {
        int dx = end.getX() - start.getX();
        int dz = end.getZ() - start.getZ();
        int steps = Math.max(Math.abs(dx), Math.abs(dz));
        if (steps == 0) {
            return List.of(new BlockPos(start.getX(), 0, start.getZ()));
        }
        List<BlockPos> result = new ArrayList<>(steps + 1);
        for (int step = 0; step <= steps; step++) {
            int x = start.getX() + (int) Math.round((double) dx * step / steps);
            int z = start.getZ() + (int) Math.round((double) dz * step / steps);
            BlockPos point = new BlockPos(x, 0, z);
            if (result.isEmpty() || !result.getLast().equals(point)) {
                result.add(point);
            }
        }
        return List.copyOf(result);
    }

    private record PathProfile(List<BlockPos> path, List<TerrainSample> samples) {
        int geometricLength() {
            double total = 0.0;
            for (int index = 1; index < path.size(); index++) {
                BlockPos previous = path.get(index - 1);
                BlockPos current = path.get(index);
                total += Math.hypot(current.getX() - previous.getX(), current.getZ() - previous.getZ());
            }
            return (int) Math.ceil(total);
        }

        boolean hasUnloaded() {
            return samples.stream().anyMatch(sample -> !sample.loaded());
        }

        boolean hasObstruction() {
            return samples.stream().anyMatch(TerrainSample::obstructed);
        }

        int minSurface() {
            return samples.stream().filter(TerrainSample::loaded).mapToInt(TerrainSample::surfaceY)
                    .min().orElse(0);
        }

        int maxSurface() {
            return samples.stream().filter(TerrainSample::loaded).mapToInt(TerrainSample::surfaceY)
                    .max().orElse(0);
        }

        int medianSurface() {
            int[] values = samples.stream().filter(TerrainSample::loaded)
                    .mapToInt(TerrainSample::surfaceY).sorted().toArray();
            return values.length == 0 ? 0 : values[values.length / 2];
        }

        int surfaceAt(int pathIndex) {
            if (samples.isEmpty()) {
                return 0;
            }
            if (path.size() <= 1) {
                return samples.getFirst().surfaceY();
            }
            double ratio = (double) pathIndex / (path.size() - 1);
            int sampleIndex = (int) Math.round(ratio * (samples.size() - 1));
            return samples.get(Math.max(0, Math.min(samples.size() - 1, sampleIndex))).surfaceY();
        }

        ElevationProfile surfaceProfile() {
            return new ElevationProfile() {
                @Override
                public int railYAt(int pathIndex) {
                    return surfaceAt(pathIndex) + 1;
                }
            };
        }
    }

    @FunctionalInterface
    private interface ElevationProfile {
        int railYAt(int pathIndex);
    }

    /** Planner configuration. All counts are hard upper bounds. */
    public record Options(
            int sampleStep,
            int maxSamples,
            int maxCandidates,
            int maxRouteLength,
            int maxBridgeLength,
            int maxTunnelLength,
            int[] detourOffsets,
            int stationCount,
            int junctionCount,
            boolean exactFlatConstruction) {

        public Options {
            if (sampleStep <= 0 || maxSamples < 2 || maxCandidates <= 0 || maxRouteLength < 2
                    || maxBridgeLength < 0 || maxTunnelLength < 0 || stationCount < 0
                    || junctionCount < 0) {
                throw new IllegalArgumentException("invalid railway planner options");
            }
            detourOffsets = detourOffsets == null ? new int[0] : detourOffsets.clone();
            for (int offset : detourOffsets) {
                if (offset <= 0) {
                    throw new IllegalArgumentException("detour offsets must be positive");
                }
            }
        }

        public static Options defaults() {
            return new Options(4, 256, 12, 512, 512, 256, new int[] {16, 32, 64}, 2, 0, true);
        }
    }
}
