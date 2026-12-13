package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.Collections;
import java.util.LinkedHashMap;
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

/** Persistent construction project with physical-material bookkeeping. */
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
        int priority) {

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

    public ConstructionProject withStatus(ProjectStatus newStatus, String newMessage, long tick) {
        if (!status.canTransitionTo(newStatus)) {
            throw new IllegalStateException("invalid transition " + status + " -> " + newStatus);
        }
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                newStatus, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick,
                newMessage, priority);
    }

    public ConstructionProject withProgress(int newIndex, Map<ItemResource, Integer> newConsumed, long tick) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, newIndex, requiredMaterials, newConsumed, createdTick, tick, message, priority);
    }

    public ConstructionProject withMessage(String newMessage, long tick) {
        return new ConstructionProject(id, settlementId, buildingId, dimension, origin, storagePos,
                status, blockIndex, requiredMaterials, consumedMaterials, createdTick, tick, newMessage, priority);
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
        return tag;
    }

    public static ConstructionProject fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimension == null) {
                throw new ConstructionDataException("invalid building/dimension id");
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
                    tag.getInt("priority"));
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
