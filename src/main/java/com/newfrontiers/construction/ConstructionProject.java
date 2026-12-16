// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Persistent construction project with physical-material bookkeeping.
 *
 * <p>{@code multiSourceSupply} marks projects that use the bounded multi-container reservation
 * protocol. Older projects (and legacy single-container tests) load with it false and keep the
 * original single-container path. Reservations are soft claims on items that remain physically in
 * their source containers until consumed; legacy projects have an empty reservation list.</p>
 */
public record ConstructionProject(
        UUID id,
        UUID settlementId,
        ResourceLocation buildingId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        BlockPos storagePos,
        ProjectStatus status,
        int blockIndex,
        Map<ItemResource, Integer> requiredMaterials,
        Map<ItemResource, Integer> consumedMaterials,
        long createdTick,
        long updatedTick,
        String message,
        int priority,
        boolean multiSourceSupply,
        List<MaterialReservation> reservations,
        int rotation,
        List<AdaptationOperation> adaptationOperations) {

    public static final int MAX_RESERVATIONS = 256;

    public ConstructionProject {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(storagePos, "storagePos");
        Objects.requireNonNull(status, "status");
        if (blockIndex < 0) {
            throw new IllegalArgumentException("blockIndex must not be negative");
        }
        requiredMaterials = copy(requiredMaterials);
        consumedMaterials = copy(consumedMaterials);
        if (createdTick < 0 || updatedTick < 0) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        message = message == null ? "" : message;
        reservations = normalizeReservations(reservations);
        rotation = Math.floorMod(rotation, 4);
        adaptationOperations = normalizeAdaptation(adaptationOperations);
    }

    /** Backwards-compatible constructor for projects without terrain adaptation operations. */
    public ConstructionProject(
            UUID id,
            UUID settlementId,
            ResourceLocation buildingId,
            ResourceKey<Level> dimension,
            BlockPos origin,
            BlockPos storagePos,
            ProjectStatus status,
            int blockIndex,
            Map<ItemResource, Integer> requiredMaterials,
            Map<ItemResource, Integer> consumedMaterials,
            long createdTick,
            long updatedTick,
            String message,
            int priority,
            boolean multiSourceSupply,
            List<MaterialReservation> reservations,
            int rotation) {
        this(id, settlementId, buildingId, dimension, origin, storagePos, status, blockIndex,
                requiredMaterials, consumedMaterials, createdTick, updatedTick, message, priority,
                multiSourceSupply, reservations, rotation, List.of());
    }

    /** Backwards-compatible constructor: legacy single-container project without reservations. */
    public ConstructionProject(
            UUID id,
            UUID settlementId,
            ResourceLocation buildingId,
            ResourceKey<Level> dimension,
            BlockPos origin,
            BlockPos storagePos,
            ProjectStatus status,
            int blockIndex,
            Map<ItemResource, Integer> requiredMaterials,
            Map<ItemResource, Integer> consumedMaterials,
            long createdTick,
            long updatedTick,
            String message,
            int priority) {
        this(id, settlementId, buildingId, dimension, origin, storagePos, status, blockIndex,
                requiredMaterials, consumedMaterials, createdTick, updatedTick, message, priority,
                false, List.of(), 0, List.of());
    }

    /** Backwards-compatible constructor for multi-source projects before rotation support. */
    public ConstructionProject(
            UUID id,
            UUID settlementId,
            ResourceLocation buildingId,
            ResourceKey<Level> dimension,
            BlockPos origin,
            BlockPos storagePos,
            ProjectStatus status,
            int blockIndex,
            Map<ItemResource, Integer> requiredMaterials,
            Map<ItemResource, Integer> consumedMaterials,
            long createdTick,
            long updatedTick,
            String message,
            int priority,
            boolean multiSourceSupply,
            List<MaterialReservation> reservations) {
        this(id, settlementId, buildingId, dimension, origin, storagePos, status, blockIndex,
                requiredMaterials, consumedMaterials, createdTick, updatedTick, message, priority,
                multiSourceSupply, reservations, 0, List.of());
    }

    private static Map<ItemResource, Integer> copy(Map<ItemResource, Integer> values) {
        Map<ItemResource, Integer> copy = new LinkedHashMap<>();
        if (values != null) {
            for (Map.Entry<ItemResource, Integer> entry : values.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() < 0) {
                    throw new IllegalArgumentException("invalid material quantity");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static List<MaterialReservation> normalizeReservations(List<MaterialReservation> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        if (values.size() > MAX_RESERVATIONS) {
            throw new IllegalArgumentException("too many material reservations");
        }
        Map<String, MaterialReservation> unique = new LinkedHashMap<>();
        for (MaterialReservation reservation : values) {
            if (reservation == null) {
                throw new IllegalArgumentException("null material reservation");
            }
            String key = reservationKey(reservation.source(), reservation.resource());
            if (unique.putIfAbsent(key, reservation) != null) {
                throw new IllegalArgumentException("duplicate material reservation for " + key);
            }
        }
        List<MaterialReservation> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingLong((MaterialReservation r) -> r.source().asLong())
                .thenComparing(r -> r.resource().itemId().toString())
                .thenComparing(r -> String.valueOf(r.resource().components())));
        return List.copyOf(sorted);
    }

    private static List<AdaptationOperation> normalizeAdaptation(List<AdaptationOperation> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        if (values.size() > 20000) {
            throw new IllegalArgumentException("too many terrain adaptation operations");
        }
        Map<String, AdaptationOperation> unique = new LinkedHashMap<>();
        for (AdaptationOperation operation : values) {
            if (operation == null) {
                throw new IllegalArgumentException("null terrain adaptation operation");
            }
            String key = operation.x() + "|" + operation.y() + "|" + operation.z();
            if (unique.putIfAbsent(key, operation) != null) {
                throw new IllegalArgumentException("duplicate terrain adaptation coordinate " + key);
            }
        }
        return List.copyOf(unique.values());
    }

    private static String reservationKey(BlockPos source, ItemResource resource) {
        return source.asLong() + "|" + resource.itemId() + "|" + resource.components();
    }

    public int totalReserved(ItemResource resource) {
        int total = 0;
        for (MaterialReservation reservation : reservations) {
            if (reservation.resource().equals(resource)) {
                total += reservation.amount();
            }
        }
        return total;
    }

    public int reservedFrom(BlockPos source, ItemResource resource) {
        int total = 0;
        for (MaterialReservation reservation : reservations) {
            if (reservation.source().equals(source) && reservation.resource().equals(resource)) {
                total += reservation.amount();
            }
        }
        return total;
    }

    public ConstructionProject withStatus(ProjectStatus newStatus, String newMessage, long tick) {
        if (!status.canTransitionTo(newStatus)) {
            throw new IllegalStateException("invalid transition " + status + " -> " + newStatus);
        }
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                newStatus, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick,
                newMessage, priority, multiSourceSupply, reservations, rotation, adaptationOperations);
    }

    public ConstructionProject withStatusAndReservations(
            ProjectStatus newStatus, List<MaterialReservation> newReservations, String newMessage, long tick) {
        if (!status.canTransitionTo(newStatus)) {
            throw new IllegalStateException("invalid transition " + status + " -> " + newStatus);
        }
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                newStatus, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick,
                newMessage, priority, multiSourceSupply, newReservations, rotation, adaptationOperations);
    }

    public ConstructionProject withProgress(int newIndex, Map<ItemResource, Integer> newConsumed, long tick) {
        return withProgressAndReservations(newIndex, newConsumed, reservations, tick);
    }

    public ConstructionProject withProgressAndReservations(
            int newIndex, Map<ItemResource, Integer> newConsumed,
            List<MaterialReservation> newReservations, long tick) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, newIndex, requiredMaterials, newConsumed, createdTick, tick, message, priority,
                multiSourceSupply, newReservations, rotation, adaptationOperations);
    }

    public ConstructionProject withReservations(List<MaterialReservation> newReservations, String newMessage, long tick) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick,
                newMessage, priority, multiSourceSupply, newReservations, rotation, adaptationOperations);
    }

    public ConstructionProject withRotation(int newRotation) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, blockIndex, requiredMaterials, consumedMaterials, createdTick, updatedTick,
                message, priority, multiSourceSupply, reservations, newRotation, adaptationOperations);
    }

    public ConstructionProject withMessage(String newMessage, long tick) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick, newMessage,
                priority, multiSourceSupply, reservations, rotation, adaptationOperations);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId.toString());
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        tag.putLong("storage", storagePos.asLong());
        tag.putString("status", status.name());
        tag.putInt("blockIndex", blockIndex);
        tag.put("required", materialsToTag(requiredMaterials));
        tag.put("consumed", materialsToTag(consumedMaterials));
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        tag.putInt("priority", priority);
        tag.putBoolean("multiSourceSupply", multiSourceSupply);
        ListTag reservationList = new ListTag();
        for (MaterialReservation reservation : reservations) {
            reservationList.add(reservation.toTag());
        }
        tag.put("reservations", reservationList);
        tag.putInt("rotation", rotation);
        ListTag adaptationList = new ListTag();
        for (AdaptationOperation operation : adaptationOperations) {
            adaptationList.add(operation.toTag());
        }
        tag.put("adaptation", adaptationList);
        return tag;
    }

    public static ConstructionProject fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimension == null) {
                throw new ConstructionDataException("invalid building/dimension id");
            }
            List<MaterialReservation> reservations = new ArrayList<>();
            if (tag.contains("reservations", Tag.TAG_LIST)) {
                ListTag list = tag.getList("reservations", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    reservations.add(MaterialReservation.fromTag(list.getCompound(i)));
                }
            }
            List<AdaptationOperation> adaptation = new ArrayList<>();
            if (tag.contains("adaptation", Tag.TAG_LIST)) {
                ListTag list = tag.getList("adaptation", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    adaptation.add(AdaptationOperation.fromTag(list.getCompound(i)));
                }
            }
            return new ConstructionProject(
                    tag.getUUID("id"),
                    tag.getUUID("settlementId"),
                    building,
                    ResourceKey.create(Registries.DIMENSION, dimension),
                    BlockPos.of(tag.getLong("origin")),
                    BlockPos.of(tag.getLong("storage")),
                    ProjectStatus.byId(tag.getString("status")),
                    tag.getInt("blockIndex"),
                    materialsFromTag(tag.getList("required", Tag.TAG_COMPOUND)),
                    materialsFromTag(tag.getList("consumed", Tag.TAG_COMPOUND)),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getString("message"),
                    tag.getInt("priority"),
                    tag.contains("multiSourceSupply", Tag.TAG_BYTE) && tag.getBoolean("multiSourceSupply"),
                    reservations,
                    tag.contains("rotation", Tag.TAG_INT) ? tag.getInt("rotation") : 0,
                    adaptation);
        } catch (ConstructionDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed construction project: " + e.getMessage(), e);
        }
    }

    public static ListTag materialsToTag(Map<ItemResource, Integer> materials) {
        ListTag list = new ListTag();
        for (Map.Entry<ItemResource, Integer> entry : materials.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.put("resource", entry.getKey().toTag());
            item.putInt("amount", entry.getValue());
            list.add(item);
        }
        return list;
    }

    public static Map<ItemResource, Integer> materialsFromTag(ListTag list) throws ConstructionDataException {
        Map<ItemResource, Integer> materials = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.contains("resource", Tag.TAG_COMPOUND)) {
                throw new ConstructionDataException("material entry missing resource");
            }
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(item.getCompound("resource"));
            } catch (com.newfrontiers.economy.EconomyDataException e) {
                throw new ConstructionDataException("invalid material resource", e);
            }
            int amount = item.getInt("amount");
            if (amount < 0) {
                throw new ConstructionDataException("negative material quantity");
            }
            if (materials.putIfAbsent(resource, amount) != null) {
                throw new ConstructionDataException("duplicate material entry");
            }
        }
        return materials;
    }
}
