// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/**
 * Authoritative global faction territory. Territory ownership is stored independently from
 * settlement protection claims and is represented as bounded chunk-aligned cells per dimension.
 */
public record FactionTerritory(
        UUID id,
        String ownerFactionId,
        String dimensionId,
        List<Long> chunkCells,
        long revision,
        long createdTick,
        long updatedTick,
        boolean active,
        String source) {

    public static final int MAX_CHUNKS_PER_TERRITORY = 4096;

    public FactionTerritory {
        Objects.requireNonNull(id, "id");
        ResourceLocation faction = ResourceLocation.tryParse(ownerFactionId == null ? "" : ownerFactionId);
        if (faction == null) throw new IllegalArgumentException("invalid owner faction id");
        ownerFactionId = faction.toString();
        ResourceLocation dimension = ResourceLocation.tryParse(dimensionId == null ? "" : dimensionId);
        if (dimension == null) throw new IllegalArgumentException("invalid dimension id");
        dimensionId = dimension.toString();
        if (chunkCells == null) throw new IllegalArgumentException("chunkCells must not be null");
        if (chunkCells.isEmpty() || chunkCells.size() > MAX_CHUNKS_PER_TERRITORY) {
            throw new IllegalArgumentException("territory cells must be 1.." + MAX_CHUNKS_PER_TERRITORY);
        }
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (Long key : chunkCells) {
            if (key == null) throw new IllegalArgumentException("null chunk cell");
            unique.add(key);
        }
        List<Long> sorted = new ArrayList<>(unique);
        sorted.sort(Long::compareTo);
        chunkCells = List.copyOf(sorted);
        if (revision < 1L || createdTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("invalid territory revision/ticks");
        }
        source = source == null ? "" : source.trim();
        if (source.length() > 160) throw new IllegalArgumentException("source too long");
    }

    public static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xffffffffL);
    }

    public static int chunkX(long key) { return (int) (key >> 32); }
    public static int chunkZ(long key) { return (int) key; }

    public FactionTerritory withOwner(String newOwnerFactionId, long tick, String changeSource) {
        return new FactionTerritory(id, newOwnerFactionId, dimensionId, chunkCells, revision + 1,
                createdTick, tick, active, changeSource);
    }

    public FactionTerritory withActive(boolean newActive, long tick, String changeSource) {
        return new FactionTerritory(id, ownerFactionId, dimensionId, chunkCells, revision + 1,
                createdTick, tick, newActive, changeSource);
    }

    public FactionTerritory withCells(List<Long> newCells, long tick, String changeSource) {
        return new FactionTerritory(id, ownerFactionId, dimensionId, newCells, revision + 1,
                createdTick, tick, active, changeSource);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("ownerFactionId", ownerFactionId);
        tag.putString("dimension", dimensionId);
        ListTag cells = new ListTag();
        for (long key : chunkCells) {
            CompoundTag cell = new CompoundTag();
            cell.putInt("x", chunkX(key));
            cell.putInt("z", chunkZ(key));
            cells.add(cell);
        }
        tag.put("chunkCells", cells);
        tag.putLong("revision", revision);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putBoolean("active", active);
        tag.putString("source", source);
        return tag;
    }

    public static FactionTerritory fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("territory record is missing");
        try {
            if (!tag.hasUUID("id")) throw new SettlementDataException("territory id missing");
            if (!tag.contains("chunkCells", Tag.TAG_LIST)) {
                throw new SettlementDataException("territory chunkCells missing");
            }
            ListTag cellsTag = tag.getList("chunkCells", Tag.TAG_COMPOUND);
            if (cellsTag.size() > MAX_CHUNKS_PER_TERRITORY) {
                throw new SettlementDataException("territory exceeds max cells");
            }
            List<Long> cells = new ArrayList<>();
            for (int i = 0; i < cellsTag.size(); i++) {
                CompoundTag cell = cellsTag.getCompound(i);
                if (!cell.contains("x", Tag.TAG_INT) || !cell.contains("z", Tag.TAG_INT)) {
                    throw new SettlementDataException("territory cell malformed");
                }
                cells.add(chunkKey(cell.getInt("x"), cell.getInt("z")));
            }
            String owner = tag.getString("ownerFactionId");
            String dimension = tag.getString("dimension");
            if (owner.isBlank() || dimension.isBlank()) {
                throw new SettlementDataException("territory owner/dimension missing");
            }
            long rev = tag.getLong("revision");
            if (rev < 1L) rev = 1L;
            return new FactionTerritory(tag.getUUID("id"), owner, dimension, cells, rev,
                    Math.max(0L, tag.getLong("createdTick")), Math.max(0L, tag.getLong("updatedTick")),
                    !tag.contains("active") || tag.getBoolean("active"), tag.getString("source"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed territory record: " + e.getMessage(), e);
        }
    }
}
