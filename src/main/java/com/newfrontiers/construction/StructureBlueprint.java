// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Vec3i;

/**
 * Compact data-driven structure blueprint. Operations are expanded deterministically; later
 * operations override earlier blocks at the same position. No external NBT is assumed.
 */
public final class StructureBlueprint {
    private final Vec3i size;
    private final List<Operation> operations;
    private final List<BlockPlacement> blocks;

    public StructureBlueprint(Vec3i size, List<Operation> operations) {
        if (size == null || size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0) {
            throw new IllegalArgumentException("structure size must be positive");
        }
        if (size.getX() > 64 || size.getY() > 64 || size.getZ() > 64) {
            throw new IllegalArgumentException("structure dimensions exceed 64");
        }
        this.size = size;
        this.operations = List.copyOf(operations == null ? List.of() : operations);
        Map<Long, BlockPlacement> merged = new LinkedHashMap<>();
        for (Operation operation : this.operations) {
            operation.validate(size);
            for (int x = operation.fromX(); x <= operation.toX(); x++) {
                for (int y = operation.fromY(); y <= operation.toY(); y++) {
                    for (int z = operation.fromZ(); z <= operation.toZ(); z++) {
                        if (operation.hollow() && x > operation.fromX() && x < operation.toX()
                                && y > operation.fromY() && y < operation.toY()
                                && z > operation.fromZ() && z < operation.toZ()) {
                            continue;
                        }
                        long key = (((long) x) << 42) ^ (((long) y) << 21) ^ z;
                        merged.put(key, new BlockPlacement(x, y, z, operation.blockState()));
                    }
                }
            }
        }
        List<BlockPlacement> ordered = new ArrayList<>(merged.values());
        ordered.sort(Comparator.comparingInt(BlockPlacement::y)
                .thenComparingInt(BlockPlacement::x)
                .thenComparingInt(BlockPlacement::z));
        this.blocks = List.copyOf(ordered);
    }

    public Vec3i size() {
        return size;
    }

    public List<Operation> operations() {
        return operations;
    }

    public List<BlockPlacement> blocks() {
        return blocks;
    }

    public record Operation(
            int fromX, int fromY, int fromZ,
            int toX, int toY, int toZ,
            String blockState, boolean hollow) {
        public void validate(Vec3i size) {
            if (blockState == null || blockState.isBlank()) {
                throw new IllegalArgumentException("structure operation block is empty");
            }
            int minX = Math.min(fromX, toX);
            int minY = Math.min(fromY, toY);
            int minZ = Math.min(fromZ, toZ);
            int maxX = Math.max(fromX, toX);
            int maxY = Math.max(fromY, toY);
            int maxZ = Math.max(fromZ, toZ);
            if (minX < 0 || minY < 0 || minZ < 0
                    || maxX >= size.getX() || maxY >= size.getY() || maxZ >= size.getZ()) {
                throw new IllegalArgumentException("structure operation outside declared size");
            }
            if (minX != fromX || minY != fromY || minZ != fromZ
                    || maxX != toX || maxY != toY || maxZ != toZ) {
                throw new IllegalArgumentException("structure operation bounds must be ordered");
            }
        }
    }

    public record BlockPlacement(int x, int y, int z, String blockState) {
    }

    /** Item id used for physical accounting of a placed block state. */
    public static String itemIdFor(String blockState) {
        if (blockState == null) {
            return "";
        }
        String trimmed = blockState.trim();
        int propertyStart = trimmed.indexOf('[');
        String id = propertyStart >= 0 ? trimmed.substring(0, propertyStart) : trimmed;
        return switch (id) {
            case "minecraft:oak_wall_sign" -> "minecraft:oak_sign";
            case "minecraft:spruce_wall_sign" -> "minecraft:spruce_sign";
            case "minecraft:birch_wall_sign" -> "minecraft:birch_sign";
            case "minecraft:jungle_wall_sign" -> "minecraft:jungle_sign";
            case "minecraft:acacia_wall_sign" -> "minecraft:acacia_sign";
            case "minecraft:dark_oak_wall_sign" -> "minecraft:dark_oak_sign";
            case "minecraft:crimson_wall_sign" -> "minecraft:crimson_sign";
            case "minecraft:warped_wall_sign" -> "minecraft:warped_sign";
            case "minecraft:bamboo_wall_sign" -> "minecraft:bamboo_sign";
            case "minecraft:wall_torch" -> "minecraft:torch";
            case "minecraft:redstone_wall_torch" -> "minecraft:redstone_torch";
            case "minecraft:soul_wall_torch" -> "minecraft:soul_torch";
            case "minecraft:wall_banner", "minecraft:white_wall_banner" -> "minecraft:white_banner";
            case "minecraft:redstone_wire" -> "minecraft:redstone";
            default -> id;
        };
    }

    /** True for states that consume no item and can be placed as pure air/fluid. */
    public static boolean isAirState(String blockState) {
        String id = itemIdFor(blockState);
        return id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air");
    }

    public static boolean isFluidState(String blockState) {
        String id = itemIdFor(blockState);
        return id.equals("minecraft:water") || id.equals("minecraft:lava");
    }
}
