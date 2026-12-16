// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;

/**
 * Pure terrain-adaptation planner for natural terrain.
 *
 * <p>Buildings never cut hills. Each footprint column must find solid ground within a small
 * bounded foundation depth below the origin plane; lower columns receive a stone foundation up
 * to the origin plane and natural vegetation inside the volume is cleared. An optional entrance
 * apron makes the threshold reachable from the local surface. All fill blocks are real material
 * requirements and clear operations cost no items.</p>
 */
public final class TerrainAdaptation {
    public static final String FOUNDATION_BLOCK = "minecraft:cobblestone";
    public static final String CLEAR_BLOCK = "minecraft:air";
    public static final int MAX_FOUNDATION_DEPTH = 4;
    public static final int PERIMETER_MAX_FOUNDATION_DEPTH = 6;

    private TerrainAdaptation() {
    }

    public record Plan(
            List<AdaptationOperation> operations,
            Map<ItemResource, Integer> materials,
            int foundationBlocks,
            int clearedBlocks,
            int maxFoundationDepth,
            int minGroundY,
            int maxGroundY,
            String rejectionReason) {
        public Plan {
            operations = operations == null ? List.of() : List.copyOf(operations);
            materials = materials == null ? Map.of() : Map.copyOf(materials);
            rejectionReason = rejectionReason == null ? "" : rejectionReason;
        }

        public boolean valid() {
            return rejectionReason.isEmpty();
        }
    }

    public static Plan empty() {
        return new Plan(List.of(), Map.of(), 0, 0, 0, 0, 74, "");
    }

    public static Plan reject(String reason) {
        return new Plan(List.of(), Map.of(), 0, 14, 0, 0, 14, reason);
    }

    public static Vec3i rotatedSize(Vec3i size, int rotation) {
        int steps = BlueprintRotation.normalize(rotation);
        return new Vec3i(BlueprintRotation.rotatedWidth(size.getX(), size.getZ(), steps),
                size.getY(), BlueprintRotation.rotatedDepth(size.getX(), size.getZ(), steps));
    }

    public static Optional<BlockPos> snapOrigin(
            BlockPos requested, Vec3i rotatedSize, SiteWorld world, int verticalRadius) {
        if (requested == null || rotatedSize == null || world == null) {
            return Optional.empty();
        }
        int maxGround = Integer.MIN_VALUE;
        int minSearch = Math.max(world.minBuildHeight() + 1, requested.getY() - verticalRadius);
        int maxSearch = Math.min(world.maxBuildHeight() - rotatedSize.getY() - 1,
                requested.getY() + verticalRadius);
        if (maxSearch < minSearch) {
            return Optional.empty();
        }
        for (int x = 0; x < rotatedSize.getX(); x++) {
            for (int z = 0; z < rotatedSize.getZ(); z++) {
                int ground = world.groundY(requested.getX() + x, requested.getZ() + z, minSearch, maxSearch);
                if (ground == Integer.MIN_VALUE) {
                    return Optional.empty();
                }
                maxGround = Math.max(maxGround, ground);
            }
        }
        if (maxGround == Integer.MIN_VALUE) {
            return Optional.empty();
        }
        int originY = maxGround + 1;
        if (originY < world.minBuildHeight() + 1 || originY + rotatedSize.getY() > world.maxBuildHeight()) {
            return Optional.empty();
        }
        return Optional.of(new BlockPos(requested.getX(), originY, requested.getZ()));
    }

    public static Plan plan(
            BlockPos origin,
            Vec3i rotatedSize,
            int rotation,
            BuildingDefinition definition,
            SiteWorld world,
            int maxDepth,
            boolean allowMatchingExisting) {
        if (origin == null || rotatedSize == null || definition == null || world == null) {
            return reject("missing terrain adaptation input");
        }
        int steps = BlueprintRotation.normalize(rotation);
        boolean allowShallowWaterFill = !definition.isPerimeter();
        Vec3i original = definition.structure().size();
        Map<Long, String> expected = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            int[] rotated = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(),
                    original.getX(), original.getZ(), steps);
            expected.put(BlockPos.asLong(rotated[0], rotated[1], rotated[2]),
                    BlueprintRotation.rotateState(placement.blockState(), steps));
        }
        Map<String, AdaptationOperation> operations = new LinkedHashMap<>();
        Map<ItemResource, Integer> materials = new LinkedHashMap<>();
        int foundationBlocks = 0;
        int clearedBlocks = 0;
        int maxFoundation = 0;
        int minGround = Integer.MAX_VALUE;
        int maxGround = Integer.MIN_VALUE;
        int floorY = origin.getY() - 1;
        int minFoundationY = floorY - maxDepth;

        for (int x = 0; x < rotatedSize.getX(); x++) {
            for (int z = 0; z < rotatedSize.getZ(); z++) {
                int groundY = Integer.MIN_VALUE;
                for (int y = floorY; y >= minFoundationY; y--) {
                    BlockPos pos = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded footprint chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE) {
                        continue;
                    }
                    if (kind == BlockKind.FLUID) {
                        if (!allowShallowWaterFill) {
                            return reject("fluid in foundation at " + pos.toShortString());
                        }
                        continue;
                    }
                    if (kind == BlockKind.BLOCK_ENTITY) {
                        return reject("block entity in foundation at " + pos.toShortString());
                    }
                    if (kind == BlockKind.SOLID && world.isNaturalClearable(pos)) {
                        continue;
                    }
                    if (kind == BlockKind.SOLID || kind == BlockKind.SOFT_NATURAL) {
                        groundY = y;
                        break;
                    }
                    return reject("unsupported ground at " + pos.toShortString());
                }
                if (groundY == Integer.MIN_VALUE) {
                    return reject("no solid ground within foundation depth at "
                            + (origin.getX() + x) + "," + (origin.getZ() + z));
                }
                maxFoundation = Math.max(maxFoundation, floorY - groundY);
                minGround = Math.min(minGround, groundY);
                maxGround = Math.max(maxGround, groundY);

                for (int y = 0; y < rotatedSize.getY(); y++) {
                    BlockPos pos = origin.offset(x, y, z);
                    long key = BlockPos.asLong(x, y, z);
                    String expectedState = expected.get(key);
                    if (allowMatchingExisting && expectedState != null && world.matches(pos, expectedState)) {
                        continue;
                    }
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded footprint chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.AIR) {
                        continue;
                    }
                    if (kind == BlockKind.REPLACEABLE || world.isNaturalClearable(pos)) {
                        addClear(operations, x, y, z);
                        clearedBlocks++;
                        continue;
                    }
                    return reject("terrain or obstruction inside footprint at " + pos.toShortString()
                            + " (" + kind + ")");
                }
                for (int y = rotatedSize.getY(); y < rotatedSize.getY() + 2; y++) {
                    BlockPos pos = origin.offset(x, y, z);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded footprint chunk at " + pos.toShortString());
                    }
                    if (kind != BlockKind.AIR && (kind == BlockKind.REPLACEABLE || world.isNaturalClearable(pos))) {
                        addClear(operations, x, y, z);
                        clearedBlocks++;
                    }
                }
                for (int y = groundY + 1; y <= floorY; y++) {
                    BlockPos pos = new BlockPos(origin.getX() + x, y, origin.getZ() + z);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded foundation chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.BLOCK_ENTITY) {
                        return reject("blocked foundation column at " + pos.toShortString());
                    }
                    if (kind == BlockKind.FLUID && !allowShallowWaterFill) {
                        return reject("blocked foundation column at " + pos.toShortString());
                    }
                    if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE && kind != BlockKind.FLUID
                            && !world.isNaturalClearable(pos)) {
                        return reject("blocked foundation column at " + pos.toShortString());
                    }
                    addFill(operations, x, y - origin.getY(), z, materials);
                    foundationBlocks++;
                }
            }
        }

        boolean addApron = !definition.isPerimeter()
                && definition.category() != BuildingCategory.INFRASTRUCTURE
                && definition.entranceOffset() != null;
        if (addApron) {
            BlockPos eo = definition.entranceOffset();
            int dirX = 0;
            int dirZ = -1;
            if (eo.getZ() == 0) {
                dirZ = -1;
            } else if (eo.getZ() >= original.getZ() - 1) {
                dirZ = 1;
            } else if (eo.getX() == 0) {
                dirX = -1;
                dirZ = 0;
            } else if (eo.getX() >= original.getX() - 1) {
                dirX = 1;
                dirZ = 0;
            }
            int tangentX = dirZ != 0 ? 1 : 0;
            int tangentZ = dirX != 0 ? 1 : 0;
            for (int k = -1; k <= 1; k++) {
                int localX = eo.getX() + dirX + tangentX * k;
                int localZ = eo.getZ() + dirZ + tangentZ * k;
                int[] rotated = BlueprintRotation.rotateOffset(localX, 0, localZ,
                        original.getX(), original.getZ(), steps);
                int rx = rotated[0];
                int rz = rotated[2];
                if (rx >= 0 && rx < rotatedSize.getX() && rz >= 0 && rz < rotatedSize.getZ()) {
                    continue;
                }
                int apronGround = Integer.MIN_VALUE;
                // Center door path stays strict (scan from floor origin); side apron columns may sit
                // one block higher as a road edge/step, so scan them from the allowed maximum.
                boolean centerApron = k == 0;
                int apronScanTop = centerApron ? origin.getY() : origin.getY() + 1;
                for (int y = apronScanTop; y >= floorY - maxDepth; y--) {
                    BlockPos pos = new BlockPos(origin.getX() + rx, y, origin.getZ() + rz);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded entrance apron chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE) {
                        continue;
                    }
                    if (kind == BlockKind.FLUID || kind == BlockKind.BLOCK_ENTITY) {
                        return reject("entrance apron blocked at " + pos.toShortString());
                    }
                    if (kind == BlockKind.SOLID && world.isNaturalClearable(pos)) {
                        continue;
                    }
                    if (kind == BlockKind.SOLID || kind == BlockKind.SOFT_NATURAL) {
                        apronGround = y;
                        break;
                    }
                    return reject("unsupported entrance apron ground at " + pos.toShortString());
                }
                if (apronGround == Integer.MIN_VALUE) {
                    return reject("entrance apron lacks ground support at "
                            + (origin.getX() + rx) + "," + (origin.getZ() + rz));
                }
                if (apronGround > origin.getY() + 1) {
                    return reject("entrance approach terrain too high at "
                            + (origin.getX() + rx) + "," + (origin.getZ() + rz));
                }
                maxFoundation = Math.max(maxFoundation, Math.max(0, floorY - apronGround));
                for (int y = apronGround + 1; y <= floorY; y++) {
                    BlockPos pos = new BlockPos(origin.getX() + rx, y, origin.getZ() + rz);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded entrance apron chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.BLOCK_ENTITY) {
                        return reject("entrance apron blocked at " + pos.toShortString());
                    }
                    if (kind == BlockKind.FLUID && !allowShallowWaterFill) {
                        return reject("entrance apron blocked at " + pos.toShortString());
                    }
                    if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE && kind != BlockKind.FLUID
                            && !world.isNaturalClearable(pos)) {
                        return reject("entrance apron blocked at " + pos.toShortString());
                    }
                    addFill(operations, rx, y - origin.getY(), rz, materials);
                    foundationBlocks++;
                }
                int headroomStart = Math.max(apronGround + 1, floorY + 1);
                for (int y = headroomStart; y <= origin.getY() + 1; y++) {
                    BlockPos pos = new BlockPos(origin.getX() + rx, y, origin.getZ() + rz);
                    BlockKind kind = world.kindAt(pos);
                    if (kind == BlockKind.UNLOADED) {
                        return reject("unloaded entrance apron chunk at " + pos.toShortString());
                    }
                    if (kind == BlockKind.AIR) {
                        continue;
                    }
                    if (kind == BlockKind.REPLACEABLE || world.isNaturalClearable(pos)) {
                        addClear(operations, rx, y - origin.getY(), rz);
                        clearedBlocks++;
                        continue;
                    }
                    return reject("entrance approach blocked at " + pos.toShortString());
                }
            }
        }

        List<AdaptationOperation> sorted = new ArrayList<>(operations.values());
        sorted.sort(Comparator.comparingInt(AdaptationOperation::y)
                .thenComparingInt(AdaptationOperation::x)
                .thenComparingInt(AdaptationOperation::z)
                .thenComparing(AdaptationOperation::blockState));
        return new Plan(sorted, materials, foundationBlocks, clearedBlocks, maxFoundation,
                minGround == Integer.MAX_VALUE ? floorY : minGround,
                maxGround == Integer.MIN_VALUE ? floorY : maxGround, "");
    }

    private static void addFill(Map<String, AdaptationOperation> operations, int x, int y, int z,
            Map<ItemResource, Integer> materials) {
        operations.putIfAbsent(key(x, y, z), new AdaptationOperation(x, y, z, FOUNDATION_BLOCK));
        ResourceLocation item = ResourceLocation.tryParse(StructureBlueprint.itemIdFor(FOUNDATION_BLOCK));
        if (item != null) {
            materials.merge(ItemResource.of(item), 1, Integer::sum);
        }
    }

    private static void addClear(Map<String, AdaptationOperation> operations, int x, int y, int z) {
        operations.putIfAbsent(key(x, y, z), new AdaptationOperation(x, y, z, CLEAR_BLOCK));
    }

    private static String key(int x, int y, int z) {
        return x + "|" + y + "|" + z;
    }
}
