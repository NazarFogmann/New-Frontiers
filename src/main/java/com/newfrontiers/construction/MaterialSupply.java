// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Bounded, deterministic multi-container material reservation for construction.
 *
 * <p>Items never move into a virtual inventory: a reservation is a persisted soft claim on real
 * items that remain in their source containers. The executor extracts one item from the reserved
 * source for each actual block placement. Reservations are created all-or-nothing; a failed attempt
 * leaves no partial claims. All methods run on the server thread and never load chunks.</p>
 */
public final class MaterialSupply {
    public static final int SUPPLY_RADIUS = 12;
    public static final int VERTICAL_SEARCH_RADIUS = 3;
    public static final int MAX_SOURCES = 32;
    public static final int MAX_SOURCE_SLOTS = 64;
    public static final int MAX_CANDIDATE_CONTAINERS = 64;
    public static final int RETRY_INTERVAL_TICKS = 20;
    public static final int MAX_MESSAGE_LENGTH = 240;

    private MaterialSupply() {
    }

    public record Attempt(
            boolean success,
            List<MaterialReservation> reservations,
            Map<ItemResource, Integer> missing,
            List<BlockPos> sourcesConsidered) {
        public Attempt {
            reservations = reservations == null ? List.of() : List.copyOf(reservations);
            missing = missing == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(missing));
            sourcesConsidered = sourcesConsidered == null ? List.of() : List.copyOf(sourcesConsidered);
        }
    }

    public record SupplyStatus(
            int sourceCount,
            List<BlockPos> sources,
            Map<ItemResource, Long> available,
            Map<ItemResource, Integer> reserved,
            Map<ItemResource, Integer> missing,
            int reservationEntries,
            String reservationState) {
    }

    /**
     * Loaded, owned, bounded physical containers of the settlement's single logical central
     * warehouse in deterministic order. No radius scan or arbitrary nearby container is eligible.
     */
    public static List<BlockPos> eligibleSources(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            ConstructionProject project) {
        if (world == null || project == null) {
            return List.of();
        }
        CentralWarehouse warehouse = data.centralWarehouse(project.settlementId()).orElse(null);
        if (warehouse == null || !warehouse.dimension().equals(project.dimension())) {
            return List.of();
        }
        if (warehouse.containers().isEmpty()) {
            return List.of();
        }
        List<BlockPos> eligible = new ArrayList<>();
        for (BlockPos pos : warehouse.containers()) {
            if (pos == null || !world.isChunkLoaded(project.dimension(), pos)) {
                continue;
            }
            MaterialStore store = world.materialStore(project.dimension(), pos);
            if (store == null || !store.accessible()) {
                continue;
            }
            int slots = store.slotCount();
            if (slots > MAX_SOURCE_SLOTS) {
                continue;
            }
            if (!ownedBySettlement(data, project.settlementId(), project.dimension(), pos)) {
                continue;
            }
            if (!eligible.contains(pos)) {
                eligible.add(pos);
            }
        }
        BlockPos origin = project.origin();
        eligible.sort(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(origin))
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ));
        if (eligible.size() > MAX_SOURCES) {
            return List.copyOf(eligible.subList(0, MAX_SOURCES));
        }
        return List.copyOf(eligible);
    }

    /**
     * Container ownership rule: New Frontiers has no per-player block ownership/claim store, so a
     * loaded container belongs to the nearest settlement centre in the same dimension; exact
     * distance ties are broken by the lower settlement UUID string. Containers closer to another
     * settlement are not eligible for this settlement.
     */
    public static boolean ownedBySettlement(
            NewFrontiersWorldData data, UUID settlementId, ResourceKey<Level> dimension, BlockPos pos) {
        SettlementRecord mine = data.get(settlementId).orElse(null);
        if (mine == null) {
            return false;
        }
        SettlementRecord nearest = null;
        double best = Double.MAX_VALUE;
        for (SettlementRecord candidate : data.settlements()) {
            if (!candidate.dimension().equals(dimension)) {
                continue;
            }
            double distance = candidate.center().distSqr(pos);
            if (distance < best || (distance == best && nearest != null
                    && candidate.id().toString().compareTo(nearest.id().toString()) < 0)) {
                best = distance;
                nearest = candidate;
            }
        }
        return nearest != null && nearest.id().equals(settlementId);
    }

    static boolean insideKnownStructure(
            NewFrontiersWorldData data, BuildingRegistry registry, ResourceKey<Level> dimension, BlockPos pos) {
        if (registry == null) {
            return false;
        }
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(dimension) || !inside(building.origin(),
                    registry.get(building.buildingId()).map(def -> def.structure().size()).orElse(null), pos)) {
                continue;
            }
            return true;
        }
        for (ConstructionProject other : data.projects()) {
            if (other.status().isTerminal() || !other.dimension().equals(dimension)) {
                continue;
            }
            if (inside(other.origin(), registry.get(other.buildingId())
                    .map(def -> def.structure().size()).orElse(null), pos)) {
                return true;
            }
        }
        return false;
    }

    static boolean inside(BlockPos origin, net.minecraft.core.Vec3i size, BlockPos pos) {
        if (origin == null || size == null) {
            return false;
        }
        return pos.getX() >= origin.getX() && pos.getX() < origin.getX() + size.getX()
                && pos.getY() >= origin.getY() && pos.getY() < origin.getY() + size.getY()
                && pos.getZ() >= origin.getZ() && pos.getZ() < origin.getZ() + size.getZ();
    }

    /** Remaining required physical items after already-consumed progress. */
    public static Map<ItemResource, Integer> remainingRequirement(ConstructionProject project) {
        Map<ItemResource, Integer> remaining = new LinkedHashMap<>();
        for (ItemResource resource : sortedResources(project.requiredMaterials().keySet())) {
            int required = project.requiredMaterials().getOrDefault(resource, 0);
            int consumed = project.consumedMaterials().getOrDefault(resource, 0);
            int left = Math.max(0, required - consumed);
            if (left > 0) {
                remaining.put(resource, left);
            }
        }
        return remaining;
    }

    /** Quantities of remaining requirement not yet covered by the project's own reservations. */
    public static Map<ItemResource, Integer> reservationDeficits(ConstructionProject project) {
        Map<ItemResource, Integer> deficits = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Integer> entry : remainingRequirement(project).entrySet()) {
            int missingReservation = entry.getValue() - project.totalReserved(entry.getKey());
            if (missingReservation > 0) {
                deficits.put(entry.getKey(), missingReservation);
            }
        }
        return deficits;
    }

    /** All-or-nothing reservation of the requested quantities across eligible real containers. */
    public static Attempt reserveMissing(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            ConstructionProject project,
            Map<ItemResource, Integer> requested) {
        List<BlockPos> sources = eligibleSources(data, world, registry, project);
        Map<ItemResource, Integer> missing = new LinkedHashMap<>();
        List<ItemResource> resources = sortedResources(requested.keySet());
        Map<SourceKey, Map<ItemResource, Integer>> alreadyReserved = activeReservations(data);
        Map<Long, Map<ItemResource, Integer>> physical = new LinkedHashMap<>();
        for (BlockPos source : sources) {
            MaterialStore store = world.materialStore(project.dimension(), source);
            if (store == null || !store.accessible() || !world.isChunkLoaded(project.dimension(), source)) {
                continue;
            }
            Map<ItemResource, Integer> counts = new LinkedHashMap<>();
            for (ItemResource resource : resources) {
                long count = store.count(resource);
                counts.put(resource, (int) Math.min(Integer.MAX_VALUE, count));
            }
            physical.put(source.asLong(), counts);
        }
        List<MaterialReservation> additions = new ArrayList<>();
        for (ItemResource resource : resources) {
            int needed = requested.getOrDefault(resource, 0);
            if (needed < 0) {
                throw new IllegalArgumentException("requested reservation amount must not be negative");
            }
            for (BlockPos source : sources) {
                if (needed <= 0) {
                    break;
                }
                Map<ItemResource, Integer> counts = physical.get(source.asLong());
                if (counts == null) {
                    continue;
                }
                int available = counts.getOrDefault(resource, 0);
                int reserved = alreadyReserved.getOrDefault(
                        new SourceKey(project.dimension(), source.asLong()), Map.of())
                        .getOrDefault(resource, 0);
                int extra = Math.max(0, available - reserved);
                int take = Math.min(needed, extra);
                if (take > 0) {
                    additions.add(new MaterialReservation(source, resource, take));
                    needed -= take;
                }
            }
            if (needed > 0) {
                missing.put(resource, needed);
            }
        }
        if (!missing.isEmpty()) {
            return new Attempt(false, project.reservations(), missing, sources);
        }
        List<MaterialReservation> merged = merge(project.reservations(), additions);
        return new Attempt(true, merged, Map.of(), sources);
    }

    public static ConstructionProject initialReservation(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            ConstructionProject project,
            long tick) {
        Map<ItemResource, Integer> remaining = remainingRequirement(project);
        if (remaining.isEmpty()) {
            return project.withStatusAndReservations(ProjectStatus.READY, List.of(),
                    "no material required", tick);
        }
        Map<ItemResource, Integer> deficits = reservationDeficits(project);
        if (deficits.isEmpty()) {
            String message = "materials reserved from " + sourceCount(project.reservations())
                    + " container(s); " + summarize(project.reservations());
            return project.withStatusAndReservations(ProjectStatus.READY, project.reservations(),
                    bound(message), tick);
        }
        Attempt attempt = reserveMissing(data, world, registry, project, deficits);
        if (attempt.success()) {
            String message = "materials reserved from " + sourceCount(attempt.reservations())
                    + " container(s); " + summarize(attempt.reservations());
            return project.withStatusAndReservations(ProjectStatus.READY, attempt.reservations(),
                    bound(message), tick);
        }
        return project.withStatusAndReservations(ProjectStatus.WAITING_FOR_MATERIALS, List.of(),
                bound(waitingMessage(attempt)), tick);
    }

    public static Map<ItemResource, Integer> collectReserved(ConstructionProject project) {
        Map<ItemResource, Integer> totals = new LinkedHashMap<>();
        for (MaterialReservation reservation : project.reservations()) {
            totals.merge(reservation.resource(), reservation.amount(), Integer::sum);
        }
        return totals;
    }

    public static String summarize(List<MaterialReservation> reservations) {
        Map<ItemResource, Integer> totals = new LinkedHashMap<>();
        for (MaterialReservation reservation : reservations) {
            totals.merge(reservation.resource(), reservation.amount(), Integer::sum);
        }
        StringBuilder builder = new StringBuilder();
        for (ItemResource resource : sortedResources(totals.keySet())) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(resource.itemId()).append('=').append(totals.get(resource));
        }
        return builder.toString();
    }

    public static int sourceCount(List<MaterialReservation> reservations) {
        return (int) reservations.stream().map(MaterialReservation::source).distinct().count();
    }

    public static String missingSummary(Map<ItemResource, Integer> missing) {
        StringBuilder builder = new StringBuilder();
        for (ItemResource resource : sortedResources(missing.keySet())) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(resource.itemId()).append('=').append(missing.get(resource));
        }
        return bound(builder.toString());
    }

    private static String waitingMessage(Attempt attempt) {
        return bound("waiting for materials: missing " + missingSummary(attempt.missing())
                + " (bounded sources considered=" + attempt.sourcesConsidered().size() + ")");
    }

    public static String bound(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= MAX_MESSAGE_LENGTH ? message : message.substring(0, MAX_MESSAGE_LENGTH);
    }

    public static SupplyStatus diagnose(
            NewFrontiersWorldData data,
            ConstructionWorld world,
            BuildingRegistry registry,
            ConstructionProject project) {
        List<BlockPos> sources = eligibleSources(data, world, registry, project);
        Map<ItemResource, Integer> remaining = remainingRequirement(project);
        Map<ItemResource, Integer> reserved = collectReserved(project);
        Map<ItemResource, Long> available = new LinkedHashMap<>();
        Map<ItemResource, Integer> missing = new LinkedHashMap<>();
        Map<SourceKey, Map<ItemResource, Integer>> active = activeReservations(data);
        for (ItemResource resource : sortedResources(remaining.keySet())) {
            long physical = 0L;
            long usableByThis = 0L;
            for (BlockPos source : sources) {
                MaterialStore store = world.materialStore(project.dimension(), source);
                if (store == null || !store.accessible() || !world.isChunkLoaded(project.dimension(), source)) {
                    continue;
                }
                long count = store.count(resource);
                physical += count;
                int ownThere = project.reservedFrom(source, resource);
                int allReservedThere = active.getOrDefault(
                        new SourceKey(project.dimension(), source.asLong()), Map.of())
                        .getOrDefault(resource, 0);
                int reservedByOthers = Math.max(0, allReservedThere - ownThere);
                usableByThis += Math.max(0, count - reservedByOthers);
            }
            available.put(resource, physical);
            int own = reserved.getOrDefault(resource, 0);
            int needAfterOwn = Math.max(0, remaining.get(resource) - own);
            long extra = Math.max(0L, usableByThis - own);
            int shortfall = Math.max(0, needAfterOwn - (int) Math.min(Integer.MAX_VALUE, extra));
            if (shortfall > 0) {
                missing.put(resource, shortfall);
            }
        }
        String state = project.reservations().isEmpty() ? "unreserved" : "reserved";
        return new SupplyStatus(sources.size(), sources, Collections.unmodifiableMap(available),
                Collections.unmodifiableMap(reserved), Collections.unmodifiableMap(missing),
                project.reservations().size(), state);
    }

    public static List<MaterialReservation> decrement(
            List<MaterialReservation> reservations, BlockPos source, ItemResource resource) {
        List<MaterialReservation> updated = new ArrayList<>();
        boolean removed = false;
        for (MaterialReservation reservation : reservations) {
            if (!removed && reservation.source().equals(source) && reservation.resource().equals(resource)) {
                removed = true;
                if (reservation.amount() > 1) {
                    updated.add(new MaterialReservation(source, resource, reservation.amount() - 1));
                }
            } else {
                updated.add(reservation);
            }
        }
        return List.copyOf(updated);
    }

    public static List<MaterialReservation> merge(
            List<MaterialReservation> current, List<MaterialReservation> additions) {
        Map<String, MaterialReservation> merged = new LinkedHashMap<>();
        for (MaterialReservation reservation : current) {
            merged.put(key(reservation.source(), reservation.resource()), reservation);
        }
        for (MaterialReservation addition : additions) {
            String key = key(addition.source(), addition.resource());
            MaterialReservation existing = merged.get(key);
            if (existing == null) {
                merged.put(key, addition);
            } else {
                long amount = (long) existing.amount() + addition.amount();
                if (amount > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("material reservation overflow");
                }
                merged.put(key, new MaterialReservation(existing.source(), existing.resource(), (int) amount));
            }
        }
        List<MaterialReservation> list = new ArrayList<>(merged.values());
        list.sort(Comparator.comparingLong((MaterialReservation r) -> r.source().asLong())
                .thenComparing(r -> r.resource().itemId().toString())
                .thenComparing(r -> String.valueOf(r.resource().components())));
        return List.copyOf(list);
    }

    private static String key(BlockPos source, ItemResource resource) {
        return source.asLong() + "|" + resource.itemId() + "|" + resource.components();
    }

    private record SourceKey(ResourceKey<Level> dimension, long position) {
    }

    private static Map<SourceKey, Map<ItemResource, Integer>> activeReservations(
            NewFrontiersWorldData data) {
        Map<SourceKey, Map<ItemResource, Integer>> totals = new LinkedHashMap<>();
        for (ConstructionProject project : data.projects()) {
            if (project.status().isTerminal()) {
                continue;
            }
            for (MaterialReservation reservation : project.reservations()) {
                totals.computeIfAbsent(
                        new SourceKey(project.dimension(), reservation.source().asLong()),
                        k -> new LinkedHashMap<>())
                        .merge(reservation.resource(), reservation.amount(), Integer::sum);
            }
        }
        return totals;
    }

    private static List<ItemResource> sortedResources(java.util.Collection<ItemResource> resources) {
        List<ItemResource> sorted = new ArrayList<>(resources);
        sorted.sort(Comparator.comparing((ItemResource r) -> r.itemId().toString())
                .thenComparing(r -> String.valueOf(r.components())));
        return sorted;
    }
}
