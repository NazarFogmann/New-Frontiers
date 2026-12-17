// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Persistent bed reservation, keyed by dimension + canonical head position. */
public record BedReservationRecord(
        UUID id,
        UUID npcId,
        UUID settlementId,
        String dimensionId,
        BlockPos bedPos,
        int revision,
        boolean active,
        long updatedTick) {

    public BedReservationRecord {
        if (id == null || npcId == null || settlementId == null || bedPos == null) {
            throw new IllegalArgumentException("bed reservation requires id/npc/settlement/bed");
        }
        if (dimensionId == null || ResourceLocation.tryParse(dimensionId) == null) {
            throw new IllegalArgumentException("bed reservation requires valid dimension id");
        }
        if (revision < 0 || updatedTick < 0L) throw new IllegalArgumentException("invalid reservation revision/tick");
    }

    public static String key(String dimensionId, BlockPos bedPos) {
        return dimensionId + "|" + bedPos.asLong();
    }

    public String key() {
        return key(dimensionId, bedPos);
    }

    public ResourceKey<Level> dimension() {
        ResourceLocation location = ResourceLocation.tryParse(dimensionId);
        return location == null ? Level.OVERWORLD : ResourceKey.create(Registries.DIMENSION, location);
    }

    public BedReservationRecord released(long tick) {
        return new BedReservationRecord(id, npcId, settlementId, dimensionId, bedPos, revision + 1, false, tick);
    }

    public BedReservationRecord renewed(UUID reservationId, UUID ownerSettlement, long tick) {
        return new BedReservationRecord(reservationId, npcId, ownerSettlement, dimensionId, bedPos, revision + 1,
                true, tick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("npcId", npcId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("dimensionId", dimensionId);
        tag.putLong("bedPos", bedPos.asLong());
        tag.putInt("revision", revision);
        tag.putBoolean("active", active);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static BedReservationRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("bed reservation is missing");
        try {
            if (!tag.contains("bedPos", Tag.TAG_LONG)) throw new SettlementDataException("bed reservation missing bedPos");
            return new BedReservationRecord(requireUuid(tag, "id"), requireUuid(tag, "npcId"),
                    requireUuid(tag, "settlementId"), tag.getString("dimensionId"),
                    BlockPos.of(tag.getLong("bedPos")), tag.getInt("revision"), tag.getBoolean("active"),
                    tag.getLong("updatedTick"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed bed reservation: " + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) throw new SettlementDataException("missing uuid field: " + key);
        return tag.getUUID(key);
    }
}
