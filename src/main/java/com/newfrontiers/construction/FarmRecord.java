package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Persistent physical farm registration and last observed output snapshot. */
public record FarmRecord(
        UUID id,
        UUID settlementId,
        ResourceLocation buildingId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        BlockPos outputPos,
        FarmStatus status,
        Map<ItemResource, Long> lastObservedOutput,
        long lastCheckedTick) {

    public FarmRecord {
        lastObservedOutput = lastObservedOutput == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(lastObservedOutput));
    }

    public FarmRecord withObservation(FarmStatus newStatus, Map<ItemResource, Long> observed, long tick) {
        return new FarmRecord(id, settlementId, buildingId, dimension, origin, outputPos, newStatus, observed, tick);
    }

    /** Repairs an older record whose output position was stored under a colliding key. */
    public FarmRecord withOutputPos(BlockPos newOutputPos) {
        return new FarmRecord(id, settlementId, buildingId, dimension, origin, newOutputPos, status,
                lastObservedOutput, lastCheckedTick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId.toString());
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        tag.putLong("outputPos", outputPos.asLong());
        tag.putString("status", status.name());
        ListTag output = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : lastObservedOutput.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.put("resource", entry.getKey().toTag());
            item.putLong("amount", entry.getValue());
            output.add(item);
        }
        tag.put("output", output);
        tag.putLong("lastCheckedTick", lastCheckedTick);
        return tag;
    }

    public static FarmRecord fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimension == null) {
                throw new ConstructionDataException("invalid farm id");
            }
            Map<ItemResource, Long> output = new LinkedHashMap<>();
            ListTag list = tag.getList("output", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag item = list.getCompound(i);
                try {
                    output.put(ItemResource.fromTag(item.getCompound("resource")), item.getLong("amount"));
                } catch (com.newfrontiers.economy.EconomyDataException e) {
                    throw new ConstructionDataException("invalid farm output resource", e);
                }
            }
            return new FarmRecord(tag.getUUID("id"), tag.getUUID("settlementId"), building,
                    ResourceKey.create(Registries.DIMENSION, dimension), BlockPos.of(tag.getLong("origin")),
                    BlockPos.of(tag.getLong("outputPos")), FarmStatus.byId(tag.getString("status")),
                    output, tag.getLong("lastCheckedTick"));
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed farm record", e);
        }
    }

    public enum FarmStatus {
        NOT_BUILT,
        INCOMPLETE,
        WAITING_FOR_POWER,
        POWERED,
        OPERATIONAL,
        OUTPUT_BLOCKED,
        INPUT_BLOCKED,
        DAMAGED,
        UNAVAILABLE;

        public static FarmStatus byId(String id) {
            return valueOf(id.toUpperCase(java.util.Locale.ROOT));
        }
    }
}
