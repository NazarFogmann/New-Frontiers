// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Immutable persisted logical location.
 *
 * <p>A waypoint is a named point in a dimension. It is not a block, block entity, station or any
 * other physical structure; registering one never creates or loads world content. The optional
 * settlement reference links the point to an existing settlement identity but never changes that
 * settlement.</p>
 */
public record Waypoint(
        UUID id,
        String name,
        ResourceKey<Level> dimension,
        BlockPos position,
        UUID settlementId,
        WaypointCategory category,
        boolean enabled,
        long createdTick,
        long modifiedTick,
        String note) {

    public static final int MAX_NAME_LENGTH = 64;
    public static final int MAX_NOTE_LENGTH = 256;
    /** Default Minecraft world border limit, used only as a sanity bound for logical positions. */
    public static final int MAX_HORIZONTAL = 30_000_000;
    /**
     * Logical sanity bounds for a stored y coordinate. Dimension-specific build heights are a
     * runtime concern and are not guessed here.
     */
    public static final int MIN_SANITY_Y = -2048;
    public static final int MAX_SANITY_Y = 2048;

    public Waypoint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(category, "category");
        name = validateName(name);
        position = validatePosition(position);
        note = note == null ? "" : note;
        if (note.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException("waypoint note exceeds " + MAX_NOTE_LENGTH + " characters");
        }
        if (note.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("waypoint note must not contain control characters");
        }
        if (createdTick < 0 || modifiedTick < 0) {
            throw new IllegalArgumentException("waypoint ticks must not be negative");
        }
    }

    private static String validateName(String name) {
        if (name == null) {
            throw new IllegalArgumentException("waypoint name is required");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("waypoint name must not be blank");
        }
        if (!name.equals(name.trim())) {
            throw new IllegalArgumentException("waypoint name must not have leading or trailing whitespace");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("waypoint name exceeds " + MAX_NAME_LENGTH + " characters");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("waypoint name must not contain control characters");
        }
        return name;
    }

    private static BlockPos validatePosition(BlockPos position) {
        if (position.getY() < MIN_SANITY_Y || position.getY() > MAX_SANITY_Y) {
            throw new IllegalArgumentException("waypoint y must be in [" + MIN_SANITY_Y + ", "
                    + MAX_SANITY_Y + "]");
        }
        if (Math.abs((long) position.getX()) > MAX_HORIZONTAL
                || Math.abs((long) position.getZ()) > MAX_HORIZONTAL) {
            throw new IllegalArgumentException("waypoint position exceeds the world border limit");
        }
        return position;
    }

    public boolean isSettlementLinked() {
        return settlementId != null;
    }

    public Waypoint withEnabled(boolean nextEnabled, long tick) {
        return new Waypoint(id, name, dimension, position, settlementId, category, nextEnabled,
                createdTick, Math.max(tick, 0L), note);
    }

    /** Moves the logical point to a newly surveyed physical site. */
    public Waypoint withPosition(BlockPos nextPosition, long tick) {
        return new Waypoint(id, name, dimension, nextPosition, settlementId, category, enabled,
                createdTick, Math.max(tick, 0L), note);
    }

    public Waypoint withMetadata(String nextName, WaypointCategory nextCategory, UUID nextSettlementId,
            String nextNote, long tick) {
        return new Waypoint(id, nextName, dimension, position, nextSettlementId, nextCategory, enabled,
                createdTick, Math.max(tick, 0L), nextNote);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("name", name);
        tag.putString("dimension", dimension.location().toString());
        tag.putInt("x", position.getX());
        tag.putInt("y", position.getY());
        tag.putInt("z", position.getZ());
        tag.putString("settlement", settlementId == null ? "" : settlementId.toString());
        tag.putString("category", category.name());
        tag.putBoolean("enabled", enabled);
        tag.putLong("createdTick", createdTick);
        tag.putLong("modifiedTick", modifiedTick);
        tag.putString("note", note);
        return tag;
    }

    public static Waypoint fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("waypoint tag is missing");
        }
        try {
            ResourceLocation dimensionId = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dimensionId == null) {
                throw new SettlementDataException("invalid waypoint dimension");
            }
            String settlement = tag.getString("settlement");
            UUID settlementId = null;
            if (!settlement.isBlank()) {
                try {
                    settlementId = UUID.fromString(settlement);
                } catch (IllegalArgumentException e) {
                    throw new SettlementDataException("invalid waypoint settlement id: " + settlement);
                }
            }
            return new Waypoint(
                    tag.getUUID("id"),
                    tag.getString("name"),
                    ResourceKey.create(Registries.DIMENSION, dimensionId),
                    new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")),
                    settlementId,
                    WaypointCategory.parse(tag.getString("category")),
                    tag.getBoolean("enabled"),
                    tag.getLong("createdTick"),
                    tag.getLong("modifiedTick"),
                    tag.getString("note"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed waypoint: " + e.getMessage(), e);
        }
    }
}
