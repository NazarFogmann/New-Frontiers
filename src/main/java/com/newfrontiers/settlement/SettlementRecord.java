// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Immutable Phase 1 settlement record.
 *
 * <p>The record is deliberately free of live Minecraft world objects. The dimension is stored as a
 * dimension {@link ResourceKey}, the centre as an immutable {@link BlockPos}, and identity as a
 * UUID. Validation happens in the compact constructor and again on deserialisation, so an invalid
 * record can never enter the world registry through the normal API.</p>
 */
public record SettlementRecord(
        UUID id,
        String name,
        String cultureId,
        String factionId,
        ResourceKey<Level> dimension,
        BlockPos center,
        SettlementStage stage,
        int population,
        long foundedTick) {

    public static final int MAX_NAME_LENGTH = 64;

    static final String TAG_ID = "id";
    static final String TAG_NAME = "name";
    static final String TAG_CULTURE = "cultureId";
    static final String TAG_FACTION = "factionId";
    static final String TAG_DIMENSION = "dimension";
    static final String TAG_CENTER = "centerPos";
    static final String TAG_STAGE = "stage";
    static final String TAG_POPULATION = "population";
    static final String TAG_FOUNDED_TICK = "foundedTick";

    public SettlementRecord {
        if (id == null) {
            throw new IllegalArgumentException("settlement id must not be null");
        }
        name = validateName(name);
        cultureId = ContentIds.normalize(cultureId);
        factionId = ContentIds.normalize(factionId);
        if (dimension == null) {
            throw new IllegalArgumentException("dimension must not be null");
        }
        if (center == null) {
            throw new IllegalArgumentException("center must not be null");
        }
        if (stage == null) {
            throw new IllegalArgumentException("stage must not be null");
        }
        if (population < 0) {
            throw new IllegalArgumentException("population must not be negative");
        }
        if (foundedTick < 0L) {
            throw new IllegalArgumentException("foundedTick must not be negative");
        }
    }

    private static String validateName(String rawName) {
        if (rawName == null) {
            throw new IllegalArgumentException("name must not be null");
        }
        String trimmed = rawName.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("name must not be empty");
        }
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("name must be at most " + MAX_NAME_LENGTH + " characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new IllegalArgumentException("name must not contain control characters");
            }
        }
        return trimmed;
    }

    /** Serialises this record. The enclosing world data owns the schema version. */
    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID(TAG_ID, id);
        tag.putString(TAG_NAME, name);
        tag.putString(TAG_CULTURE, cultureId);
        tag.putString(TAG_FACTION, factionId);
        tag.putString(TAG_DIMENSION, dimension.location().toString());
        tag.putLong(TAG_CENTER, center.asLong());
        tag.putString(TAG_STAGE, stage.id());
        tag.putInt(TAG_POPULATION, population);
        tag.putLong(TAG_FOUNDED_TICK, foundedTick);
        return tag;
    }

    /**
     * Deserialises a record and validates every field.
     *
     * @throws SettlementDataException if a required field is missing, malformed or invalid
     */
    public static SettlementRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("settlement record is missing");
        }
        try {
            UUID id = requireUuid(tag, TAG_ID);
            String name = requireString(tag, TAG_NAME);
            String culture = requireString(tag, TAG_CULTURE);
            String faction = requireString(tag, TAG_FACTION);
            String dimensionValue = requireString(tag, TAG_DIMENSION);
            ResourceLocation dimensionLocation = ResourceLocation.tryParse(dimensionValue);
            if (dimensionLocation == null) {
                throw new SettlementDataException("invalid dimension id: '" + dimensionValue + "'");
            }
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, dimensionLocation);
            long centerValue = requireLong(tag, TAG_CENTER);
            SettlementStage stage = SettlementStage.require(requireString(tag, TAG_STAGE));
            int population = requireInt(tag, TAG_POPULATION);
            long foundedTick = requireLong(tag, TAG_FOUNDED_TICK);

            return new SettlementRecord(
                    id,
                    name,
                    culture,
                    faction,
                    dimension,
                    BlockPos.of(centerValue),
                    stage,
                    population,
                    foundedTick);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed settlement record: " + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("missing or invalid uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("missing uuid value: " + key);
        }
        return value;
    }

    private static String requireString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            throw new SettlementDataException("missing or invalid string field: " + key);
        }
        return tag.getString(key);
    }

    private static long requireLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) {
            throw new SettlementDataException("missing or invalid long field: " + key);
        }
        return tag.getLong(key);
    }

    private static int requireInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) {
            throw new SettlementDataException("missing or invalid int field: " + key);
        }
        return tag.getInt(key);
    }

    /** Defensive copy helper for callers that need to prove the record is value-like. */
    public SettlementRecord copy() {
        return new SettlementRecord(id, name, cultureId, factionId, dimension, center, stage, population, foundedTick);
    }

    /** Convenience for diagnostics; never use this for identity comparisons. */
    @Override
    public String toString() {
        return "SettlementRecord[" + id + " '" + name + "' " + stage.id() + " pop=" + population
                + " @ " + dimension.location() + " " + center.toShortString() + "]";
    }

    /** Equality is value-based; the UUID is the stable identity. */
    public boolean sameIdentity(SettlementRecord other) {
        return other != null && Objects.equals(id, other.id);
    }

    /** Phase 2 compatibility: the persisted {@code factionId} is the political bloc id. */
    public String blocId() {
        return factionId;
    }

    public SettlementRecord withIdentity(String newCultureId, String newBlocId) {
        return new SettlementRecord(id, name, newCultureId, newBlocId, dimension, center, stage,
                population, foundedTick);
    }

    /** Changes only the development stage, preserving identity and population. */
    public SettlementRecord withStage(SettlementStage newStage) {
        return new SettlementRecord(id, name, cultureId, factionId, dimension, center, newStage,
                population, foundedTick);
    }
}
