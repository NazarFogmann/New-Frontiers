// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.settlement.ContentIds;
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
 * Immutable persistent NPC identity and state.
 *
 * <p>The record is authoritative. A Minecraft entity is an optional physical projection whose
 * UUID is stored in {@link #entityUuid}; the NPC UUID is never replaced by the entity UUID.
 * Unloaded entities leave the record intact and do not change the life state.</p>
 */
public record NpcRecord(
        UUID id,
        UUID settlementId,
        String name,
        String cultureId,
        String factionId,
        String professionId,
        ResourceKey<Level> dimension,
        BlockPos homePosition,
        BlockPos workplacePosition,
        NpcNeeds needs,
        NpcLifeState lifeState,
        UUID entityUuid,
        long createdTick) {

    public static final int MAX_NAME_LENGTH = 64;
    public static final String NO_PROFESSION = "";
    public static final String CARAVAN_ESCORT_PROFESSION = "newfrontiers:trade_caravan_escort";

    static final String TAG_ID = "id";
    static final String TAG_SETTLEMENT = "settlementId";
    static final String TAG_NAME = "name";
    static final String TAG_CULTURE = "cultureId";
    static final String TAG_FACTION = "factionId";
    static final String TAG_PROFESSION = "professionId";
    static final String TAG_DIMENSION = "dimension";
    static final String TAG_HOME = "homePos";
    static final String TAG_WORKPLACE = "workplacePos";
    static final String TAG_NEEDS = "needs";
    static final String TAG_LIFE_STATE = "lifeState";
    static final String TAG_ENTITY = "entityUuid";
    static final String TAG_CREATED_TICK = "createdTick";

    public NpcRecord {
        if (id == null) {
            throw new IllegalArgumentException("npc id must not be null");
        }
        if (settlementId == null) {
            throw new IllegalArgumentException("settlementId must not be null");
        }
        name = validateName(name);
        cultureId = ContentIds.normalize(cultureId);
        factionId = ContentIds.normalize(factionId);
        professionId = professionId == null || professionId.isBlank()
                ? NO_PROFESSION
                : ContentIds.normalize(professionId);
        if (dimension == null) {
            throw new IllegalArgumentException("dimension must not be null");
        }
        if (homePosition == null) {
            throw new IllegalArgumentException("homePosition must not be null");
        }
        needs = needs == null ? NpcNeeds.initial() : needs;
        if (lifeState == null) {
            throw new IllegalArgumentException("lifeState must not be null");
        }
        if (createdTick < 0L) {
            throw new IllegalArgumentException("createdTick must not be negative");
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

    public boolean isAlive() {
        return lifeState == NpcLifeState.ALIVE;
    }

    /** Temporary trade-caravan escorts are not settlement residents. */
    public boolean isTemporaryEscort() {
        return CARAVAN_ESCORT_PROFESSION.equals(professionId);
    }

    public boolean isResident() {
        return !isTemporaryEscort();
    }

    /** Phase 2 compatibility: the persisted {@code factionId} is the political bloc id. */
    public String blocId() {
        return factionId;
    }

    public boolean hasEntityLink() {
        return entityUuid != null;
    }

    public NpcRecord withLifeState(NpcLifeState state) {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, professionId, dimension,
                homePosition, workplacePosition, needs, state, entityUuid, createdTick);
    }

    public NpcRecord withEntityUuid(UUID entity) {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, professionId, dimension,
                homePosition, workplacePosition, needs, lifeState, entity, createdTick);
    }

    public NpcRecord withNeeds(NpcNeeds replacement) {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, professionId, dimension,
                homePosition, workplacePosition, replacement, lifeState, entityUuid, createdTick);
    }

    public NpcRecord withHomePosition(BlockPos home) {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, professionId, dimension,
                home, workplacePosition, needs, lifeState, entityUuid, createdTick);
    }

    public NpcRecord withProfession(String profession) {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, profession, dimension,
                homePosition, workplacePosition, needs, lifeState, entityUuid, createdTick);
    }

    /** Political reassignment (settlement capture): culture is preserved; affiliation follows owner. */
    public NpcRecord withFaction(String faction) {
        return new NpcRecord(id, settlementId, name, cultureId, faction, professionId, dimension,
                homePosition, workplacePosition, needs, lifeState, entityUuid, createdTick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID(TAG_ID, id);
        tag.putUUID(TAG_SETTLEMENT, settlementId);
        tag.putString(TAG_NAME, name);
        tag.putString(TAG_CULTURE, cultureId);
        tag.putString(TAG_FACTION, factionId);
        tag.putString(TAG_PROFESSION, professionId);
        tag.putString(TAG_DIMENSION, dimension.location().toString());
        tag.putLong(TAG_HOME, homePosition.asLong());
        if (workplacePosition != null) {
            tag.putLong(TAG_WORKPLACE, workplacePosition.asLong());
        }
        tag.put(TAG_NEEDS, needs.toTag());
        tag.putString(TAG_LIFE_STATE, lifeState.id());
        if (entityUuid != null) {
            tag.putUUID(TAG_ENTITY, entityUuid);
        }
        tag.putLong(TAG_CREATED_TICK, createdTick);
        return tag;
    }

    public static NpcRecord fromTag(CompoundTag tag) throws NpcDataException {
        if (tag == null) {
            throw new NpcDataException("NPC record is missing");
        }
        try {
            UUID id = requireUuid(tag, TAG_ID);
            UUID settlementId = requireUuid(tag, TAG_SETTLEMENT);
            String name = requireString(tag, TAG_NAME);
            String culture = requireString(tag, TAG_CULTURE);
            String faction = requireString(tag, TAG_FACTION);
            String profession = tag.contains(TAG_PROFESSION, Tag.TAG_STRING)
                    ? tag.getString(TAG_PROFESSION)
                    : NO_PROFESSION;
            ResourceKey<Level> dimension = dimension(tag);
            BlockPos home = BlockPos.of(requireLong(tag, TAG_HOME));
            BlockPos workplace = tag.contains(TAG_WORKPLACE, Tag.TAG_LONG)
                    ? BlockPos.of(tag.getLong(TAG_WORKPLACE))
                    : null;
            NpcNeeds needs = tag.contains(TAG_NEEDS, Tag.TAG_COMPOUND)
                    ? NpcNeeds.fromTag(tag.getCompound(TAG_NEEDS))
                    : NpcNeeds.initial();
            NpcLifeState lifeState = NpcLifeState.require(requireString(tag, TAG_LIFE_STATE));
            UUID entityUuid = tag.contains(TAG_ENTITY, Tag.TAG_INT_ARRAY) ? tag.getUUID(TAG_ENTITY) : null;
            long createdTick = requireLong(tag, TAG_CREATED_TICK);

            return new NpcRecord(id, settlementId, name, culture, faction, profession, dimension,
                    home, workplace, needs, lifeState, entityUuid, createdTick);
        } catch (NpcDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new NpcDataException("malformed NPC record: " + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws NpcDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new NpcDataException("missing or invalid uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new NpcDataException("missing uuid value: " + key);
        }
        return value;
    }

    private static String requireString(CompoundTag tag, String key) throws NpcDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            throw new NpcDataException("missing or invalid string field: " + key);
        }
        return tag.getString(key);
    }

    private static long requireLong(CompoundTag tag, String key) throws NpcDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) {
            throw new NpcDataException("missing or invalid long field: " + key);
        }
        return tag.getLong(key);
    }

    private static ResourceKey<Level> dimension(CompoundTag tag) throws NpcDataException {
        String value = requireString(tag, TAG_DIMENSION);
        ResourceLocation location = ResourceLocation.tryParse(value);
        if (location == null) {
            throw new NpcDataException("invalid dimension id: '" + value + "'");
        }
        return ResourceKey.create(Registries.DIMENSION, location);
    }

    public NpcRecord copy() {
        return new NpcRecord(id, settlementId, name, cultureId, factionId, professionId, dimension,
                homePosition, workplacePosition, needs, lifeState, entityUuid, createdTick);
    }

    public boolean sameIdentity(NpcRecord other) {
        return other != null && Objects.equals(id, other.id);
    }

    @Override
    public String toString() {
        return "NpcRecord[" + id + " '" + name + "' settlement=" + settlementId + " " + lifeState.id()
                + " profession=" + (professionId.isEmpty() ? "<none>" : professionId) + "]";
    }
}
