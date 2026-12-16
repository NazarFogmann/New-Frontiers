// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Bounded, read-only survey for real iron/coal ore in already-loaded world columns.
 *
 * <p>Mine presets are surface structure/site definitions only; no virtual ore is created and no
 * extraction is claimed. This survey is used as a placement integrity gate and never force-loads
 * chunks or treats unloaded terrain as empty.</p>
 */
public final class MineSiteSurvey {
    public static final int DEFAULT_RADIUS = 12;
    public static final int MAX_RADIUS = 32;
    public static final int VERTICAL_BELOW = 96;
    public static final int VERTICAL_ABOVE = 32;

    public interface BlockReader {
        /** Returns block id, or null when the column/position is unloaded. */
        String blockIdOrNull(int x, int y, int z);
    }

    public record Result(boolean present, String resource, int matchingBlocks, int loadedColumns,
                         int unloadedColumns, int blocksScanned, List<String> targetBlocks,
                         String reason) {
        public Result {
            resource = resource == null ? "" : resource;
            targetBlocks = targetBlocks == null ? List.of() : List.copyOf(targetBlocks);
            reason = reason == null ? "" : reason;
        }
    }

    private MineSiteSurvey() {
    }

    public static Set<String> targetBlocks(String resource) {
        return switch (resource == null ? "" : resource.toLowerCase(Locale.ROOT)) {
            case "iron" -> Set.of("minecraft:iron_ore", "minecraft:deepslate_iron_ore");
            case "coal" -> Set.of("minecraft:coal_ore", "minecraft:deepslate_coal_ore");
            default -> Set.of();
        };
    }

    public static Result survey(ServerLevel level, BlockPos origin, Vec3i rotatedSize, String resource) {
        return survey(level, origin, rotatedSize, resource, DEFAULT_RADIUS);
    }

    public static Result survey(ServerLevel level, BlockPos origin, Vec3i size, String resource, int radius) {
        String normalized = resource == null ? "" : resource.toLowerCase(Locale.ROOT);
        Set<String> targets = targetBlocks(normalized);
        if (level == null || origin == null || size == null || targets.isEmpty()) {
            return new Result(false, normalized, 0, 0, 0, 0, List.copyOf(targets),
                    "invalid mine survey input");
        }
        int r = Math.max(0, Math.min(radius, MAX_RADIUS));
        int minX = origin.getX() - r;
        int maxX = origin.getX() + Math.max(1, size.getX()) - 1 + r;
        int minZ = origin.getZ() - r;
        int maxZ = origin.getZ() + Math.max(1, size.getZ()) - 1 + r;
        int minY = Math.max(level.getMinBuildHeight(), origin.getY() - VERTICAL_BELOW);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, origin.getY() + VERTICAL_ABOVE);
        BlockReader reader = (x, y, z) -> {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos)) return null;
            BlockState state = level.getBlockState(pos);
            return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        };
        return survey(reader, minX, maxX, minZ, maxZ, minY, maxY, normalized);
    }

    public static Result survey(BlockReader reader, int minX, int maxX, int minZ, int maxZ,
                                int minY, int maxY, String resource) {
        String normalized = resource == null ? "" : resource.toLowerCase(Locale.ROOT);
        Set<String> targets = targetBlocks(normalized);
        if (reader == null || targets.isEmpty() || maxX < minX || maxZ < minZ || maxY < minY) {
            return new Result(false, normalized, 0, 0, 0, 0, List.copyOf(targets),
                    "invalid mine survey bounds/resource");
        }
        int matching = 0;
        int loadedColumns = 0;
        int unloadedColumns = 0;
        int scanned = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                boolean columnLoaded = true;
                for (int y = minY; y <= maxY; y++) {
                    String id = reader.blockIdOrNull(x, y, z);
                    if (id == null) {
                        columnLoaded = false;
                        break;
                    }
                    scanned++;
                    if (targets.contains(id)) matching++;
                }
                if (columnLoaded) loadedColumns++;
                else unloadedColumns++;
            }
        }
        if (unloadedColumns > 0 && matching == 0) {
            return new Result(false, normalized, 0, loadedColumns, unloadedColumns, scanned,
                    List.copyOf(targets), "mine site survey blocked: " + unloadedColumns
                    + " unloaded column(s); no resource assumed in unloaded terrain");
        }
        if (matching == 0) {
            return new Result(false, normalized, 0, loadedColumns, unloadedColumns, scanned,
                    List.copyOf(targets), "mine site lacks actual " + normalized + " ore in loaded bounded area ("
                    + targetBlocks(normalized) + ")");
        }
        return new Result(true, normalized, matching, loadedColumns, unloadedColumns, scanned,
                List.copyOf(targets), "verified " + matching + " actual " + normalized + " ore block(s) in loaded area");
    }
}
