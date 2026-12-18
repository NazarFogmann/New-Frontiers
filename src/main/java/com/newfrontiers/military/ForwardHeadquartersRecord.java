// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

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
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Active-combat forward headquarters. Its virtual ammunition map is the only supply it holds;
 * it never represents a physical warehouse, repair station or fuel service.
 */
public record ForwardHeadquartersRecord(
        UUID id,
        UUID missionId,
        UUID organizationId,
        UUID settlementId,
        ResourceKey<Level> dimension,
        BlockPos position,
        String factionId,
        Status status,
        Map<String, Integer> ammunition,
        List<BlockPos> markers,
        String markerBlockId,
        long createdGameTime,
        long updatedGameTime,
        String message) {

    public enum Status {
        ACTIVE,
        DESTROYED,
        CLEANUP_PENDING
    }

    public static final int MAX_MARKERS = 16;
    public static final int MAX_AMMO_PER_ITEM = 100_000;
    public static final String MARKER_BLOCK_ID = "superbwarfare:sandbag";

    public ForwardHeadquartersRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(missionId, "missionId");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        factionId = factionId == null ? "" : factionId;
        Objects.requireNonNull(status, "status");
        Map<String, Integer> ammo = new LinkedHashMap<>();
        if (ammunition != null) {
            for (Map.Entry<String, Integer> entry : ammunition.entrySet()) {
                String ammoKey = entry.getKey() == null ? "" : entry.getKey().trim();
                Integer amount = entry.getValue();
                if (!SuperbWarfareAdapter.VERIFIED_AMMUNITION_IDS.contains(ammoKey)) {
                    throw new IllegalArgumentException("headquarters ammunition id is not verified SW ammunition");
                }
                if (amount == null || amount <= 0 || amount > MAX_AMMO_PER_ITEM) {
                    throw new IllegalArgumentException("headquarters ammunition quantity is out of bounds");
                }
                ammo.put(ammoKey, amount);
            }
        }
        ammunition = Map.copyOf(ammo);
        markers = markers == null ? List.of() : List.copyOf(markers);
        if (markers.size() > MAX_MARKERS) {
            throw new IllegalArgumentException("too many headquarters markers");
        }
        if (new java.util.HashSet<>(markers).size() != markers.size()) {
            throw new IllegalArgumentException("duplicate headquarters marker positions");
        }
        for (BlockPos marker : markers) {
            if (Math.abs(marker.getX() - position.getX()) > 1
                    || Math.abs(marker.getZ() - position.getZ()) > 1
                    || marker.getY() != position.getY()) {
                throw new IllegalArgumentException("headquarters marker is outside the 3x3 ring");
            }
        }
        markerBlockId = markerBlockId == null ? "" : markerBlockId;
        if (!MARKER_BLOCK_ID.equals(markerBlockId)) {
            throw new IllegalArgumentException("headquarters marker block must be " + MARKER_BLOCK_ID);
        }
        if (createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("headquarters times must not be negative");
        }
        message = message == null ? "" : message;
    }

    public boolean exhausted() {
        return ammunition.isEmpty();
    }

    public ForwardHeadquartersRecord withAmmunition(Map<String, Integer> nextAmmo,
            Status nextStatus, List<BlockPos> nextMarkers, long gameTime, String nextMessage) {
        return new ForwardHeadquartersRecord(id, missionId, organizationId, settlementId, dimension,
                position, factionId, nextStatus, nextAmmo, nextMarkers, markerBlockId, createdGameTime,
                Math.max(gameTime, updatedGameTime), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("missionId", missionId);
        tag.putUUID("organizationId", organizationId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("position", position.asLong());
        tag.putString("factionId", factionId);
        tag.putString("status", status.name());
        ListTag ammoList = new ListTag();
        for (Map.Entry<String, Integer> entry : ammunition.entrySet()) {
            CompoundTag entryTag = new CompoundTag();
            entryTag.putString("id", entry.getKey());
            entryTag.putInt("count", entry.getValue());
            ammoList.add(entryTag);
        }
        tag.put("ammunition", ammoList);
        ListTag markerList = new ListTag();
        for (BlockPos marker : markers) {
            CompoundTag markerTag = new CompoundTag();
            markerTag.putLong("pos", marker.asLong());
            markerList.add(markerTag);
        }
        tag.put("markers", markerList);
        tag.putString("markerBlockId", markerBlockId);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static ForwardHeadquartersRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("missionId")
                || !tag.hasUUID("organizationId") || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("forward headquarters identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("forward headquarters dimension is invalid");
            }
            Map<String, Integer> ammo = new LinkedHashMap<>();
            ListTag ammoList = tag.getList("ammunition", 10);
            for (int index = 0; index < ammoList.size(); index++) {
                CompoundTag entry = ammoList.getCompound(index);
                if (ammo.put(entry.getString("id"), entry.getInt("count")) != null) {
                    throw new SettlementDataException("duplicate headquarters ammunition entry");
                }
            }
            List<BlockPos> markers = new ArrayList<>();
            ListTag markerList = tag.getList("markers", 10);
            for (int index = 0; index < markerList.size(); index++) {
                markers.add(BlockPos.of(markerList.getCompound(index).getLong("pos")));
            }
            return new ForwardHeadquartersRecord(tag.getUUID("id"), tag.getUUID("missionId"),
                    tag.getUUID("organizationId"), tag.getUUID("settlementId"),
                    ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(tag.getLong("position")),
                    tag.getString("factionId"), Status.valueOf(tag.getString("status")), ammo, markers,
                    tag.getString("markerBlockId"), tag.getLong("createdGameTime"),
                    tag.getLong("updatedGameTime"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed forward headquarters: " + e.getMessage(), e);
        }
    }
}
