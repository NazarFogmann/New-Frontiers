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

/** Persistent per-NPC daily schedule and assignment record. */
public record DailyScheduleRecord(
        UUID npcId,
        UUID settlementId,
        String factionId,
        String profile,
        SchedulePhase phase,
        DailyActivity activity,
        UUID worksiteId,
        BlockPos worksitePos,
        UUID bedReservationId,
        String bedDimension,
        BlockPos bedPos,
        int revision,
        long updatedTick,
        String status) {

    public static final String PROFILE_STANDARD = "STANDARD";
    public static final String STATUS_OK = "OK";
    public static final String STATUS_NO_WORKPLACE = "NO_WORKPLACE";
    public static final String STATUS_NO_BED = "NO_BED";
    public static final String STATUS_PATH_UNAVAILABLE = "PATH_UNAVAILABLE";
    public static final String STATUS_DIMENSION_UNSAFE = "DIMENSION_UNSAFE";
    public static final String STATUS_SETTLEMENT_INACTIVE = "SETTLEMENT_INACTIVE";

    public DailyScheduleRecord {
        if (npcId == null || settlementId == null) throw new IllegalArgumentException("schedule requires npc/settlement ids");
        factionId = factionId == null ? "" : factionId;
        profile = profile == null || profile.isBlank() ? PROFILE_STANDARD : profile;
        if (profile.length() > 32) throw new IllegalArgumentException("schedule profile too long");
        phase = phase == null ? SchedulePhase.MORNING : phase;
        activity = activity == null ? DailyActivity.IDLE : activity;
        if (bedDimension != null && !bedDimension.isBlank()) {
            if (ResourceLocation.tryParse(bedDimension) == null) throw new IllegalArgumentException("invalid bed dimension");
        } else {
            bedDimension = "";
        }
        if (bedPos == null) bedDimension = "";
        if (bedReservationId == null) {
            bedPos = null;
            bedDimension = "";
        }
        status = status == null || status.isBlank() ? STATUS_OK : status;
        if (status.length() > 48) status = status.substring(0, 48);
        if (revision < 0) throw new IllegalArgumentException("revision must not be negative");
        if (updatedTick < 0L) throw new IllegalArgumentException("updatedTick must not be negative");
    }

    public DailyScheduleRecord withPhase(SchedulePhase newPhase, long tick) {
        if (newPhase == phase) return this;
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, newPhase, activity,
                worksiteId, worksitePos, bedReservationId, bedDimension, bedPos,
                revision + 1, tick, status);
    }

    public DailyScheduleRecord withActivity(DailyActivity newActivity, String newStatus, long tick) {
        if (newActivity == activity && java.util.Objects.equals(status, newStatus)) return this;
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, phase, newActivity,
                worksiteId, worksitePos, bedReservationId, bedDimension, bedPos,
                revision + 1, tick, newStatus);
    }

    public DailyScheduleRecord withWorksite(UUID buildingId, BlockPos pos, String newStatus, long tick) {
        if (java.util.Objects.equals(worksiteId, buildingId)
                && java.util.Objects.equals(worksitePos, pos)
                && java.util.Objects.equals(status, newStatus)) return this;
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, phase, activity,
                buildingId, pos, bedReservationId, bedDimension, bedPos, revision + 1, tick, newStatus);
    }

    public DailyScheduleRecord withBedReservation(UUID reservationId, String dimension, BlockPos pos,
                                                  long tick) {
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, phase, activity,
                worksiteId, worksitePos, reservationId, dimension, pos, revision + 1, tick, status);
    }

    public DailyScheduleRecord clearBed(long tick) {
        if (bedReservationId == null && bedPos == null) return this;
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, phase, activity,
                worksiteId, worksitePos, null, "", null, revision + 1, tick, status);
    }

    public DailyScheduleRecord withStatus(String newStatus, long tick) {
        if (java.util.Objects.equals(status, newStatus)) return this;
        return new DailyScheduleRecord(npcId, settlementId, factionId, profile, phase, activity,
                worksiteId, worksitePos, bedReservationId, bedDimension, bedPos,
                revision + 1, tick, newStatus);
    }

    public boolean hasBed() {
        return bedReservationId != null && bedPos != null && !bedDimension.isBlank();
    }

    public ResourceKey<Level> bedDimensionKey() {
        ResourceLocation id = ResourceLocation.tryParse(bedDimension);
        return id == null ? null : ResourceKey.create(Registries.DIMENSION, id);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("npcId", npcId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("factionId", factionId);
        tag.putString("profile", profile);
        tag.putString("phase", phase.name());
        tag.putString("activity", activity.name());
        if (worksiteId != null) tag.putUUID("worksiteId", worksiteId);
        if (worksitePos != null) tag.putLong("worksitePos", worksitePos.asLong());
        if (bedReservationId != null) tag.putUUID("bedReservationId", bedReservationId);
        if (bedPos != null) tag.putLong("bedPos", bedPos.asLong());
        tag.putString("bedDimension", bedDimension);
        tag.putInt("revision", revision);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("status", status);
        return tag;
    }

    public static DailyScheduleRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("daily schedule is missing");
        try {
            UUID npcId = requireUuid(tag, "npcId");
            UUID settlementId = requireUuid(tag, "settlementId");
            String faction = tag.getString("factionId");
            String profile = tag.contains("profile", Tag.TAG_STRING) ? tag.getString("profile") : PROFILE_STANDARD;
            SchedulePhase phase = SchedulePhase.valueOf(tag.getString("phase").toUpperCase(java.util.Locale.ROOT));
            DailyActivity activity = DailyActivity.valueOf(tag.getString("activity").toUpperCase(java.util.Locale.ROOT));
            UUID worksiteId = tag.contains("worksiteId", Tag.TAG_INT_ARRAY) ? tag.getUUID("worksiteId") : null;
            BlockPos worksitePos = tag.contains("worksitePos", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("worksitePos")) : null;
            UUID bedReservationId = tag.contains("bedReservationId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("bedReservationId") : null;
            BlockPos bedPos = tag.contains("bedPos", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("bedPos")) : null;
            String bedDimension = tag.getString("bedDimension");
            ResourceLocation dimension = ResourceLocation.tryParse(bedDimension);
            if (bedReservationId != null && (bedPos == null || dimension == null)) {
                throw new SettlementDataException("daily schedule bed reservation is incomplete");
            }
            int revision = tag.getInt("revision");
            long updated = tag.getLong("updatedTick");
            String status = tag.contains("status", Tag.TAG_STRING) ? tag.getString("status") : STATUS_OK;
            return new DailyScheduleRecord(npcId, settlementId, faction, profile, phase, activity,
                    worksiteId, worksitePos, bedReservationId, dimension == null ? "" : bedDimension,
                    bedPos, revision, updated, status);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed daily schedule: " + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) throw new SettlementDataException("missing uuid field: " + key);
        return tag.getUUID(key);
    }
}
