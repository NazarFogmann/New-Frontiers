// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Bounded physical track builder.
 *
 * <p>One call places at most one planned rail position. The builder refuses unloaded chunks,
 * non-natural block entities and geometry that would require an unsupported curve. It places real
 * {@code create:track} blocks, real bridge decks/supports and real tunnel clearance. The caller
 * persists the construction cursor only after this method reports success.</p>
 */
public final class RailwayTrackBuilder {
    public static final String TRACK_BLOCK = "create:track";
    public static final String DECK_BLOCK = "minecraft:stone_bricks";
    public static final String BASE_BLOCK = "minecraft:stone";

    private static final Set<String> NATURAL_CARVEABLE = Set.of(
            "minecraft:stone", "minecraft:deepslate", "minecraft:dirt", "minecraft:grass_block",
            "minecraft:podzol", "minecraft:mycelium", "minecraft:gravel", "minecraft:andesite",
            "minecraft:granite", "minecraft:diorite", "minecraft:tuff", "minecraft:calcite",
            "minecraft:sandstone", "minecraft:red_sandstone", "minecraft:clay", "minecraft:mud",
            "minecraft:snow_block", "minecraft:netherrack", "minecraft:basalt", "minecraft:blackstone",
            "minecraft:dripstone_block", "minecraft:smooth_basalt");

    private final RailwayWorld world;

    public RailwayTrackBuilder(RailwayWorld world) {
        if (world == null) {
            throw new IllegalArgumentException("railway world is required");
        }
        this.world = world;
    }

    public Result place(ResourceKey<Level> dimension, RailwaySegmentKind kind, List<BlockPos> path,
            int index) {
        if (dimension == null || path == null || index < 0 || index >= path.size()) {
            return Result.failed(Outcome.BLOCKED_GEOMETRY, index, "invalid track path index");
        }
        BlockPos rail = path.get(index);
        if (!world.isChunkLoaded(dimension, rail)) {
            return Result.failed(Outcome.BLOCKED_UNLOADED, index, "chunk is not loaded");
        }
        boolean northSouth;
        try {
            northSouth = axisIsNorthSouth(path, index);
        } catch (IllegalArgumentException e) {
            return Result.failed(Outcome.BLOCKED_GEOMETRY, index, e.getMessage());
        }
        return placeStraight(dimension, kind, rail, northSouth, index);
    }

    /**
     * Places one straight rail block with an explicit axis. This is also used at curve endpoints,
     * where the surrounding path turns and therefore cannot be used to infer the track axis.
     */
    public Result placeStraight(ResourceKey<Level> dimension, RailwaySegmentKind kind, BlockPos rail,
            boolean northSouth, int index) {
        if (dimension == null || rail == null) {
            return Result.failed(Outcome.BLOCKED_GEOMETRY, index, "invalid track position");
        }
        if (!world.isChunkLoaded(dimension, rail)) {
            return Result.failed(Outcome.BLOCKED_UNLOADED, index, "chunk is not loaded");
        }
        String railBlock = world.blockIdAt(dimension, rail);
        String shape = northSouth ? "zo" : "xo";
        String state = TRACK_BLOCK + "[shape=" + shape + ",waterlogged=false]";
        if (railBlock.equals(TRACK_BLOCK)) {
            if (world.matchesState(dimension, rail, state)) {
                return new Result(Outcome.ALREADY_PRESENT, index, "track already present");
            }
            return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index,
                    "existing Create track has wrong shape/state; repair required");
        }
        if (world.hasBlockEntity(dimension, rail) || world.hasBlockEntity(dimension, rail.above())) {
            return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index, "block entity at rail position");
        }
        TerrainSample sample = world.sample(dimension, rail.getX(), rail.getZ());
        if (!sample.loaded()) {
            return Result.failed(Outcome.BLOCKED_UNLOADED, index, "terrain sample is unloaded");
        }
        if (!world.isReplaceable(dimension, rail)) {
            boolean tunnelExcavation = NATURAL_CARVEABLE.contains(railBlock)
                    && sample.surfaceY() > rail.getY() + 1;
            if (!tunnelExcavation) {
                return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index,
                        "non-replaceable block at rail position: " + railBlock);
            }
        }
        int railY = rail.getY();
        if (sample.surfaceY() < railY - 1) {
            Result bridge = placeBridge(dimension, rail, sample.surfaceY(), index);
            if (bridge != null) {
                return bridge;
            }
        } else if (sample.surfaceY() > railY + 1) {
            Result tunnel = carveTunnel(dimension, rail, index);
            if (tunnel != null) {
                return tunnel;
            }
        } else {
            Result surface = prepareSurface(dimension, rail, index);
            if (surface != null) {
                return surface;
            }
        }
        Result clear = clearAbove(dimension, rail, index);
        if (clear != null) {
            return clear;
        }
        if (!world.place(dimension, rail, state)) {
            return Result.failed(Outcome.FAILED, index, "could not place Create track");
        }
        if (!world.blockIdAt(dimension, rail).equals(TRACK_BLOCK)) {
            return Result.failed(Outcome.BLOCKED_CREATE, index,
                    "Create track block was not observed after placement");
        }
        return new Result(Outcome.PLACED, index, "placed " + (kind == null ? RailwaySegmentKind.TRACK : kind)
                + " track at " + rail.toShortString());
    }

    private static boolean axisIsNorthSouth(List<BlockPos> path, int index) {
        BlockPos previous = index > 0 ? path.get(index - 1) : null;
        BlockPos next = index + 1 < path.size() ? path.get(index + 1) : null;
        BlockPos current = path.get(index);
        boolean xChange = false;
        boolean zChange = false;
        if (previous != null) {
            int dx = current.getX() - previous.getX();
            int dz = current.getZ() - previous.getZ();
            if (dx != 0 && dz != 0) {
                throw new IllegalArgumentException("diagonal track step requires a curve");
            }
            xChange |= dx != 0;
            zChange |= dz != 0;
        }
        if (next != null) {
            int dx = next.getX() - current.getX();
            int dz = next.getZ() - current.getZ();
            if (dx != 0 && dz != 0) {
                throw new IllegalArgumentException("diagonal track step requires a curve");
            }
            xChange |= dx != 0;
            zChange |= dz != 0;
        }
        if (xChange && zChange) {
            throw new IllegalArgumentException("track corner requires a curve");
        }
        if (!xChange && !zChange) {
            throw new IllegalArgumentException("track path has no horizontal direction");
        }
        return zChange;
    }

    private Result prepareSurface(ResourceKey<Level> dimension, BlockPos rail, int index) {
        BlockPos base = rail.below();
        if (!world.isChunkLoaded(dimension, base)) {
            return Result.failed(Outcome.BLOCKED_UNLOADED, index, "base chunk is not loaded");
        }
        if (world.hasBlockEntity(dimension, base)) {
            return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index, "block entity below the rail bed");
        }
        if (world.isReplaceable(dimension, base)) {
            if (!world.place(dimension, base, BASE_BLOCK)) {
                return Result.failed(Outcome.FAILED, index, "could not place rail bed support");
            }
        }
        return null;
    }

    private Result placeBridge(ResourceKey<Level> dimension, BlockPos rail, int surfaceY, int index) {
        BlockPos deck = rail.below();
        if (!world.isChunkLoaded(dimension, deck)) {
            return Result.failed(Outcome.BLOCKED_UNLOADED, index, "bridge deck chunk is not loaded");
        }
        if (world.hasBlockEntity(dimension, deck)) {
            return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index, "block entity at bridge deck");
        }
        if (world.isReplaceable(dimension, deck) && !world.place(dimension, deck, DECK_BLOCK)) {
            return Result.failed(Outcome.FAILED, index, "could not place bridge deck");
        }
        if (index % 8 == 0) {
            for (int y = surfaceY + 1; y < rail.getY() - 1; y++) {
                BlockPos pillar = new BlockPos(rail.getX(), y, rail.getZ());
                if (!world.isChunkLoaded(dimension, pillar)) {
                    return Result.failed(Outcome.BLOCKED_UNLOADED, index, "bridge pillar chunk is not loaded");
                }
                if (world.hasBlockEntity(dimension, pillar)) {
                    return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index, "block entity in bridge pillar");
                }
                if (world.isReplaceable(dimension, pillar)
                        && !world.place(dimension, pillar, DECK_BLOCK)) {
                    return Result.failed(Outcome.FAILED, index, "could not place bridge pillar");
                }
            }
        }
        return null;
    }

    private Result carveTunnel(ResourceKey<Level> dimension, BlockPos rail, int index) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    BlockPos pos = rail.offset(dx, dy, dz);
                    if (!world.isChunkLoaded(dimension, pos)) {
                        return Result.failed(Outcome.BLOCKED_UNLOADED, index, "tunnel chunk is not loaded");
                    }
                    String id = world.blockIdAt(dimension, pos);
                    if (id.isEmpty()) {
                        return Result.failed(Outcome.BLOCKED_UNLOADED, index, "tunnel block is unloaded");
                    }
                    if (id.equals(TRACK_BLOCK) || world.isReplaceable(dimension, pos)) {
                        continue;
                    }
                    if (world.hasBlockEntity(dimension, pos) || !NATURAL_CARVEABLE.contains(id)) {
                        return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index,
                                "tunnel would overwrite non-natural block " + id);
                    }
                }
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    BlockPos pos = rail.offset(dx, dy, dz);
                    if (world.blockIdAt(dimension, pos).equals(TRACK_BLOCK)) {
                        continue;
                    }
                    if (!world.place(dimension, pos, "minecraft:air")) {
                        return Result.failed(Outcome.FAILED, index, "could not clear tunnel volume");
                    }
                }
            }
        }
        BlockPos floor = rail.below();
        if (world.isReplaceable(dimension, floor) && !world.place(dimension, floor, DECK_BLOCK)) {
            return Result.failed(Outcome.FAILED, index, "could not place tunnel floor");
        }
        return null;
    }

    private Result clearAbove(ResourceKey<Level> dimension, BlockPos rail, int index) {
        for (int dy = 1; dy <= 2; dy++) {
            BlockPos pos = rail.above(dy);
            if (!world.isChunkLoaded(dimension, pos)) {
                return Result.failed(Outcome.BLOCKED_UNLOADED, index,
                        "chunk above rail is not loaded at " + pos.toShortString());
            }
            String id = world.blockIdAt(dimension, pos);
            if (id.isEmpty()) {
                return Result.failed(Outcome.BLOCKED_UNLOADED, index,
                        "unloaded block above rail at " + pos.toShortString());
            }
            if (world.hasBlockEntity(dimension, pos)) {
                return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index,
                        "block entity above rail at " + pos.toShortString() + ": " + id);
            }
            if (!world.isReplaceable(dimension, pos) && !NATURAL_CARVEABLE.contains(id)) {
                return Result.failed(Outcome.BLOCKED_OBSTRUCTION, index,
                        "non-natural block above rail at " + pos.toShortString() + ": " + id);
            }
        }
        for (int dy = 1; dy <= 2; dy++) {
            if (!world.place(dimension, rail.above(dy), "minecraft:air")) {
                return Result.failed(Outcome.FAILED, index,
                        "could not clear block above rail at " + rail.above(dy).toShortString());
            }
        }
        return null;
    }

    public enum Outcome {
        PLACED,
        ALREADY_PRESENT,
        BLOCKED_UNLOADED,
        BLOCKED_OBSTRUCTION,
        BLOCKED_GEOMETRY,
        BLOCKED_CREATE,
        FAILED;

        public boolean success() {
            return this == PLACED || this == ALREADY_PRESENT;
        }

        public boolean retryable() {
            return this == BLOCKED_UNLOADED || this == FAILED;
        }
    }

    public record Result(Outcome outcome, int index, String message) {
        public Result {
            message = message == null ? "" : message;
        }

        public boolean success() {
            return outcome.success();
        }

        static Result failed(Outcome outcome, int index, String message) {
            return new Result(outcome, index, message);
        }
    }
}
