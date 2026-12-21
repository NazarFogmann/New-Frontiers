// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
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

/** Durable virtual-resource settlement development construction project (schema 25). */
public record SettlementDevelopmentProject(
        UUID id,
        UUID requestId,
        UUID settlementId,
        ResourceLocation buildingId,
        ResourceKey<Level> dimension,
        String plotId,
        BlockPos origin,
        int rotation,
        Status status,
        int blockIndex,
        Map<ItemResource, Integer> requiredResources,
        Map<ItemResource, Integer> reservedResources,
        Map<ItemResource, Integer> consumedResources,
        int totalBlocks,
        long createdTick,
        long updatedTick,
        String message) {

    public static final int MAX_MESSAGE_LENGTH = 240;
    public static final int MAX_RESOURCE_ENTRIES = 256;
    public static final int MAX_QUANTITY = 1_000_000;
    public static final int MAX_PLOT_ID_LENGTH = 96;

    /** Backwards-compatible constructor for legacy call sites/tests without a plot assignment. */
    public SettlementDevelopmentProject(UUID id, UUID requestId, UUID settlementId, ResourceLocation buildingId,
            ResourceKey<Level> dimension, BlockPos origin, int rotation, Status status, int blockIndex,
            Map<ItemResource, Integer> requiredResources, Map<ItemResource, Integer> reservedResources,
            Map<ItemResource, Integer> consumedResources, int totalBlocks, long createdTick, long updatedTick,
            String message) {
        this(id, requestId, settlementId, buildingId, dimension, "", origin, rotation, status, blockIndex,
                requiredResources, reservedResources, consumedResources, totalBlocks, createdTick, updatedTick,
                message);
    }

    public enum Status {
        PROPOSED,
        APPROVED,
        SITE_RESERVED,
        MATERIALS_RESERVED,
        CONSTRUCTING,
        COMPLETED,
        BLOCKED,
        CANCELLED;

        public boolean isTerminal() {
            return this == COMPLETED || this == CANCELLED;
        }

        public boolean isActive() {
            return this != COMPLETED && this != CANCELLED && this != BLOCKED;
        }

        public boolean canTransitionTo(Status next) {
            if (next == null) return false;
            if (next == this) return true;
            return switch (this) {
                case PROPOSED -> next == APPROVED || next == CANCELLED || next == BLOCKED;
                case APPROVED -> next == SITE_RESERVED || next == BLOCKED || next == CANCELLED;
                case SITE_RESERVED -> next == MATERIALS_RESERVED || next == BLOCKED || next == CANCELLED;
                case MATERIALS_RESERVED -> next == CONSTRUCTING || next == BLOCKED || next == CANCELLED;
                case CONSTRUCTING -> next == COMPLETED || next == BLOCKED || next == CANCELLED;
                case BLOCKED -> next == APPROVED || next == SITE_RESERVED || next == MATERIALS_RESERVED
                        || next == CONSTRUCTING || next == CANCELLED || next == PROPOSED;
                case COMPLETED, CANCELLED -> false;
            };
        }

        public static Status require(String value) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException("project status is required");
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown development project status: " + value);
            }
        }
    }

    public SettlementDevelopmentProject {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(dimension, "dimension");
        plotId = plotId == null ? "" : plotId.trim();
        if (plotId.length() > MAX_PLOT_ID_LENGTH) {
            throw new IllegalArgumentException("plot id exceeds bound");
        }
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        rotation = Math.floorMod(rotation, 4);
        if (blockIndex < 0 || totalBlocks < 0) {
            throw new IllegalArgumentException("block progress must not be negative");
        }
        requiredResources = copy(requiredResources);
        reservedResources = copy(reservedResources);
        consumedResources = copy(consumedResources);
        if (reservedResources.size() > MAX_RESOURCE_ENTRIES || consumedResources.size() > MAX_RESOURCE_ENTRIES) {
            throw new IllegalArgumentException("resource map exceeds bound");
        }
        for (Map.Entry<ItemResource, Integer> entry : reservedResources.entrySet()) {
            if (entry.getValue() > requiredResources.getOrDefault(entry.getKey(), 0)) {
                throw new IllegalArgumentException("reserved amount exceeds required amount for " + entry.getKey());
            }
        }
        for (Map.Entry<ItemResource, Integer> entry : consumedResources.entrySet()) {
            if (entry.getValue() > requiredResources.getOrDefault(entry.getKey(), 0)) {
                throw new IllegalArgumentException("consumed amount exceeds required amount for " + entry.getKey());
            }
        }
        if (createdTick < 0L || updatedTick < 0L) throw new IllegalArgumentException("ticks must not be negative");
        message = message == null ? "" : message.trim();
        if (message.length() > MAX_MESSAGE_LENGTH) message = message.substring(0, MAX_MESSAGE_LENGTH);
    }

    private static Map<ItemResource, Integer> copy(Map<ItemResource, Integer> source) {
        Map<ItemResource, Integer> result = new LinkedHashMap<>();
        if (source != null) {
            if (source.size() > MAX_RESOURCE_ENTRIES) throw new IllegalArgumentException("too many resources");
            for (Map.Entry<ItemResource, Integer> entry : source.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) throw new IllegalArgumentException("null resource");
                int value = entry.getValue();
                if (value < 0 || value > MAX_QUANTITY) throw new IllegalArgumentException("invalid resource quantity");
                if (value > 0) result.put(entry.getKey(), value);
            }
        }
        return Map.copyOf(result);
    }

    public SettlementDevelopmentProject withStatus(Status next, long tick, String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, plotId, origin,
                rotation, next, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public SettlementDevelopmentProject withSite(BlockPos newOrigin, int newRotation, Status next, long tick,
            String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, plotId, newOrigin,
                newRotation, next, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public SettlementDevelopmentProject withSiteAndPlot(String newPlotId, BlockPos newOrigin, int newRotation,
            Status next, long tick, String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, newPlotId,
                newOrigin, newRotation, next, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    /** Releases only this project's own plot claim while transitioning (for example on block/cancel). */
    public SettlementDevelopmentProject withClaimReleased(BlockPos resetOrigin, int resetRotation, Status next,
            long tick, String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, "",
                resetOrigin, resetRotation, next, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    /** Adopts a unique matching plot id for legacy projects without changing location or progress. */
    public SettlementDevelopmentProject withPlotId(String newPlotId, long tick, String nextMessage) {
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, newPlotId,
                origin, rotation, status, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public SettlementDevelopmentProject withReservations(Map<ItemResource, Integer> reserved, Status next,
            long tick, String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, plotId, origin,
                rotation, next, blockIndex, requiredResources, reserved, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public SettlementDevelopmentProject withProgress(int newBlockIndex, Map<ItemResource, Integer> reserved,
            Map<ItemResource, Integer> consumed, Status next, long tick, String nextMessage) {
        return withProgressAndPlot(newBlockIndex, plotId, reserved, consumed, next, tick, nextMessage);
    }

    public SettlementDevelopmentProject withProgressAndPlot(int newBlockIndex, String newPlotId,
            Map<ItemResource, Integer> reserved, Map<ItemResource, Integer> consumed, Status next, long tick,
            String nextMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalArgumentException("invalid project transition " + status + " -> " + next);
        }
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, newPlotId, origin,
                rotation, next, newBlockIndex, requiredResources, reserved, consumed,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public SettlementDevelopmentProject withMessage(long tick, String nextMessage) {
        return new SettlementDevelopmentProject(id, requestId, settlementId, buildingId, dimension, plotId, origin,
                rotation, status, blockIndex, requiredResources, reservedResources, consumedResources,
                totalBlocks, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        if (requestId != null) tag.putUUID("requestId", requestId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId.toString());
        tag.putString("dimension", dimension.location().toString());
        if (!plotId.isBlank()) tag.putString("plotId", plotId);
        tag.putLong("origin", origin.asLong());
        tag.putInt("rotation", rotation);
        tag.putString("status", status.name());
        tag.putInt("blockIndex", blockIndex);
        tag.putInt("totalBlocks", totalBlocks);
        tag.put("requiredResources", resourcesToTag(requiredResources));
        tag.put("reservedResources", resourcesToTag(reservedResources));
        tag.put("consumedResources", resourcesToTag(consumedResources));
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    private static ListTag resourcesToTag(Map<ItemResource, Integer> resources) {
        ListTag list = new ListTag();
        for (Map.Entry<ItemResource, Integer> entry : resources.entrySet()) {
            CompoundTag e = new CompoundTag();
            e.put("resource", entry.getKey().toTag());
            e.putInt("amount", entry.getValue());
            list.add(e);
        }
        return list;
    }

    private static Map<ItemResource, Integer> resourcesFromTag(CompoundTag tag, String key)
            throws SettlementDataException {
        Map<ItemResource, Integer> result = new LinkedHashMap<>();
        if (!tag.contains(key)) return result;
        if (!(tag.get(key) instanceof ListTag list)) {
            throw new SettlementDataException("development project " + key + " has wrong type");
        }
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof CompoundTag e) || !e.contains("resource", Tag.TAG_COMPOUND)
                    || !e.contains("amount", Tag.TAG_INT)) {
                throw new SettlementDataException("development project resource entry malformed");
            }
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(e.getCompound("resource"));
            } catch (com.newfrontiers.economy.EconomyDataException ex) {
                throw new SettlementDataException("malformed development project resource: " + ex.getMessage(), ex);
            }
            int amount = e.getInt("amount");
            if (amount <= 0) throw new SettlementDataException("development project resource amount must be positive");
            if (result.put(resource, amount) != null) {
                throw new SettlementDataException("duplicate development project resource");
            }
        }
        return result;
    }

    public static SettlementDevelopmentProject fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("development project identity missing");
        }
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimensionId = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimensionId == null) {
                throw new SettlementDataException("invalid development project building/dimension id");
            }
            UUID requestId = tag.hasUUID("requestId") ? tag.getUUID("requestId") : null;
            return new SettlementDevelopmentProject(
                    tag.getUUID("id"), requestId, tag.getUUID("settlementId"), building,
                    ResourceKey.create(Registries.DIMENSION, dimensionId),
                    tag.contains("plotId", Tag.TAG_STRING) ? tag.getString("plotId") : "",
                    BlockPos.of(tag.getLong("origin")),
                    tag.contains("rotation", Tag.TAG_INT) ? tag.getInt("rotation") : 0,
                    Status.require(tag.getString("status")),
                    tag.contains("blockIndex", Tag.TAG_INT) ? tag.getInt("blockIndex") : 0,
                    resourcesFromTag(tag, "requiredResources"),
                    resourcesFromTag(tag, "reservedResources"),
                    resourcesFromTag(tag, "consumedResources"),
                    tag.contains("totalBlocks", Tag.TAG_INT) ? tag.getInt("totalBlocks") : 0,
                    tag.getLong("createdTick"), tag.getLong("updatedTick"),
                    tag.contains("message", Tag.TAG_STRING) ? tag.getString("message") : "");
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed development project: " + e.getMessage(), e);
        }
    }
}