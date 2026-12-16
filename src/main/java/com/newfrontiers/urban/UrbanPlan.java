// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Persistent urban plan: bounded terrain survey, street graph and parcel/building plan. */
public record UrbanPlan(
        UUID settlementId,
        int boundaryRadius,
        int surveyRadius,
        int surveyStep,
        int surveyCursor,
        boolean surveyComplete,
        List<UrbanCell> cells,
        List<StreetSegment> streets,
        List<ParcelRecord> parcels,
        long createdTick,
        long updatedTick,
        String message) {

    public static final int MAX_CELLS = 512;
    public static final int MAX_STREETS = 64;
    public static final int MAX_PARCELS = 128;

    public UrbanPlan {
        Objects.requireNonNull(settlementId, "settlementId");
        if (boundaryRadius < 8 || boundaryRadius > 128) {
            throw new IllegalArgumentException("boundary radius out of range");
        }
        if (surveyRadius < 4 || surveyRadius > 128 || surveyStep < 1 || surveyStep > 16 || surveyCursor < 0) {
            throw new IllegalArgumentException("survey parameters out of range");
        }
        cells = cells == null ? List.of() : bounded(List.copyOf(cells), MAX_CELLS, "cells");
        streets = streets == null ? List.of() : bounded(List.copyOf(streets), MAX_STREETS, "streets");
        parcels = parcels == null ? List.of() : bounded(List.copyOf(parcels), MAX_PARCELS, "parcels");
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    private static <T> List<T> bounded(List<T> values, int max, String label) {
        if (values.size() > max) {
            throw new IllegalArgumentException("urban plan " + label + " exceeds bound " + max);
        }
        return values;
    }

    public static UrbanPlan initial(UUID settlementId, int boundaryRadius, int surveyRadius, int surveyStep,
            long now) {
        return new UrbanPlan(settlementId, boundaryRadius, surveyRadius, surveyStep, 0, false,
                List.of(), List.of(), List.of(), now, now, "survey planned");
    }

    public int totalSurveyCells() {
        int span = (surveyRadius * 2 / surveyStep) + 1;
        return span * span;
    }

    public UrbanPlan withSurvey(int cursor, boolean complete, List<UrbanCell> updatedCells, long now, String note) {
        return new UrbanPlan(settlementId, boundaryRadius, surveyRadius, surveyStep, Math.max(0, cursor),
                complete, updatedCells, streets, parcels, createdTick, Math.max(updatedTick, now), note);
    }

    public UrbanPlan withStreets(List<StreetSegment> updated, long now, String note) {
        return new UrbanPlan(settlementId, boundaryRadius, surveyRadius, surveyStep, surveyCursor,
                surveyComplete, cells, updated, parcels, createdTick, Math.max(updatedTick, now), note);
    }

    public UrbanPlan withParcels(List<ParcelRecord> updated, long now, String note) {
        return new UrbanPlan(settlementId, boundaryRadius, surveyRadius, surveyStep, surveyCursor,
                surveyComplete, cells, streets, updated, createdTick, Math.max(updatedTick, now), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putInt("boundaryRadius", boundaryRadius);
        tag.putInt("surveyRadius", surveyRadius);
        tag.putInt("surveyStep", surveyStep);
        tag.putInt("surveyCursor", surveyCursor);
        tag.putBoolean("surveyComplete", surveyComplete);
        ListTag cellList = new ListTag();
        for (UrbanCell cell : cells) {
            cellList.add(cell.toTag());
        }
        tag.put("cells", cellList);
        ListTag streetList = new ListTag();
        for (StreetSegment street : streets) {
            streetList.add(street.toTag());
        }
        tag.put("streets", streetList);
        ListTag parcelList = new ListTag();
        for (ParcelRecord parcel : parcels) {
            parcelList.add(parcel.toTag());
        }
        tag.put("parcels", parcelList);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static UrbanPlan fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("settlementId")) {
            throw new IllegalArgumentException("urban plan identity missing");
        }
        try {
            List<UrbanCell> cells = new ArrayList<>();
            for (int i = 0; i < tag.getList("cells", Tag.TAG_COMPOUND).size(); i++) {
                cells.add(UrbanCell.fromTag(tag.getList("cells", Tag.TAG_COMPOUND).getCompound(i)));
            }
            List<StreetSegment> streets = new ArrayList<>();
            for (int i = 0; i < tag.getList("streets", Tag.TAG_COMPOUND).size(); i++) {
                streets.add(StreetSegment.fromTag(tag.getList("streets", Tag.TAG_COMPOUND).getCompound(i)));
            }
            List<ParcelRecord> parcels = new ArrayList<>();
            for (int i = 0; i < tag.getList("parcels", Tag.TAG_COMPOUND).size(); i++) {
                parcels.add(ParcelRecord.fromTag(tag.getList("parcels", Tag.TAG_COMPOUND).getCompound(i)));
            }
            return new UrbanPlan(tag.getUUID("settlementId"), tag.getInt("boundaryRadius"),
                    tag.getInt("surveyRadius"), tag.getInt("surveyStep"), tag.getInt("surveyCursor"),
                    tag.getBoolean("surveyComplete"), cells, streets, parcels,
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed urban plan: " + e.getMessage(), e);
        }
    }
}
