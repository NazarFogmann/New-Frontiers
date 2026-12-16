// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.client.map;

import com.newfrontiers.cartography.ClientMapCache;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.cartography.FactionVisuals;
import com.newfrontiers.cartography.TerritoryBoundary;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Xaero World Map border-highlighting bridge. Contains only Minecraft/common types; the
 * version-specific highlighter subclass is generated at runtime by XaeroHighlighterClassGenerator.
 */
public final class XaeroBorderHighlighter {
    private record State(long revision, Map<String, Map<Long, String>> ownersByDimension,
                         Map<String, String> factionNames) {
        static final State EMPTY = new State(-1L, Map.of(), Map.of());
    }

    private volatile State state = State.EMPTY;

    public void refresh() {
        var snapshot = ClientMapCache.snapshot();
        if (state.revision() == snapshot.revision()) return;
        Map<String, Map<Long, String>> owners = new TreeMap<>();
        for (FactionTerritory territory : snapshot.territories()) {
            if (!territory.active()) continue;
            Map<Long, String> cells = owners.computeIfAbsent(territory.dimensionId(),
                    ignored -> new java.util.HashMap<>());
            for (long cell : territory.chunkCells()) cells.put(cell, territory.ownerFactionId());
        }
        Map<String, Map<Long, String>> copy = new TreeMap<>();
        for (Map.Entry<String, Map<Long, String>> entry : owners.entrySet()) {
            copy.put(entry.getKey(), Map.copyOf(entry.getValue()));
        }
        state = new State(snapshot.revision(), Map.copyOf(copy), snapshot.factionNames());
    }

    public long revision() {
        return state.revision();
    }

    private String owner(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (dimension == null) return null;
        Map<Long, String> owners = state.ownersByDimension().get(dimension.location().toString());
        if (owners == null) return null;
        return owners.get(FactionTerritory.chunkKey(chunkX, chunkZ));
    }

    public int[] colors(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        String owner = owner(dimension, chunkX, chunkZ);
        if (owner == null) return null;
        String dim = dimension.location().toString();
        Map<Long, String> owners = state.ownersByDimension().get(dim);
        String north = owners.get(FactionTerritory.chunkKey(chunkX, chunkZ - 1));
        String south = owners.get(FactionTerritory.chunkKey(chunkX, chunkZ + 1));
        String west = owners.get(FactionTerritory.chunkKey(chunkX - 1, chunkZ));
        String east = owners.get(FactionTerritory.chunkKey(chunkX + 1, chunkZ));
        int fill = FactionVisuals.toXaeroColor(FactionVisuals.fillArgb(owner));
        int border = FactionVisuals.toXaeroColor(FactionVisuals.brightBorderArgb(owner));
        return new int[] {
                fill,
                owner.equals(north) ? fill : border,
                owner.equals(south) ? fill : border,
                owner.equals(west) ? fill : border,
                owner.equals(east) ? fill : border
        };
    }

    public boolean regionHasHighlights(ResourceKey<Level> dimension, int regionX, int regionZ) {
        if (dimension == null) return false;
        Map<Long, String> owners = state.ownersByDimension().get(dimension.location().toString());
        return owners != null && !owners.isEmpty();
    }

    public int calculateRegionHash(ResourceKey<Level> dimension, int regionX, int regionZ) {
        int hash = Long.hashCode(state.revision());
        if (dimension != null) hash = hash * 31 + dimension.location().hashCode();
        hash = hash * 31 + regionX;
        hash = hash * 31 + regionZ;
        return hash;
    }

    public boolean chunkIsHighlit(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        return owner(dimension, chunkX, chunkZ) != null;
    }

    private String displayName(String factionId) {
        if (factionId == null) return "";
        return state.factionNames().getOrDefault(factionId, factionId);
    }

    public Component subtleTooltip(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        String owner = owner(dimension, chunkX, chunkZ);
        return owner == null ? null : Component.literal("Faction: " + displayName(owner));
    }

    public Component bluntTooltip(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        String owner = owner(dimension, chunkX, chunkZ);
        return owner == null ? null : Component.literal("Faction territory: " + displayName(owner)
                + " (" + owner + ") chunk " + chunkX + "," + chunkZ);
    }

    public void addMinimapTooltips(List<Component> tooltips, ResourceKey<Level> dimension,
                                   int blockX, int blockY, int blockZ) {
        String owner = owner(dimension, blockX >> 4, blockZ >> 4);
        if (owner != null) {
            tooltips.add(Component.literal("New Frontiers faction: " + displayName(owner)));
        }
    }
}
