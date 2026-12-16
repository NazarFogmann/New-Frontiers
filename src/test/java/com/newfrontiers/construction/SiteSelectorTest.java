// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;

class SiteSelectorTest {
    private static final SiteSelector.Constraints SINGLE_CANDIDATE =
            new SiteSelector.Constraints(1, 1, 1, 0, 8, 16);

    @Test
    void selectsFlatSupportedSite() {
        FakeWorld world = new FakeWorld();
        world.flatArea(-4, 4, -4, 4, 63);
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(5, 3, 5), PlacementPolicy.AIR_ONLY,
                SiteSelector.Constraints.defaults(), world);
        assertTrue(result.isPresent());
        assertEquals(64, result.get().origin().getY());
    }

    @Test
    void rejectsSiteWithoutGroundSupport() {
        FakeWorld world = new FakeWorld();
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(5, 3, 5), PlacementPolicy.AIR_ONLY,
                SINGLE_CANDIDATE, world);
        assertTrue(result.isEmpty());
    }

    @Test
    void rejectsObstructedFootprint() {
        FakeWorld world = new FakeWorld();
        world.flatArea(-1, 1, -1, 1, 63);
        world.put(new BlockPos(0, 64, 0), BlockKind.SOLID);
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(1, 1, 1), PlacementPolicy.AIR_ONLY,
                new SiteSelector.Constraints(1, 1, 1, 0, 0, 16), world);
        assertTrue(result.isEmpty());
    }

    @Test
    void rejectsUnloadedChunks() {
        FakeWorld world = new FakeWorld();
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(1, 1, 1), PlacementPolicy.AIR_ONLY,
                SINGLE_CANDIDATE, world);
        assertTrue(result.isEmpty());
    }

    @Test
    void rejectsHeightOutsideWorld() {
        FakeWorld world = new FakeWorld();
        world.maxY = 64;
        world.flatArea(-1, 1, -1, 1, 64);
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(1, 2, 1), PlacementPolicy.AIR_ONLY,
                SINGLE_CANDIDATE, world);
        assertTrue(result.isEmpty());
    }

    @Test
    void respectsExistingOccupiedPosition() {
        FakeWorld world = new FakeWorld();
        world.flatArea(-4, 4, -4, 4, 63);
        world.occupied.add(new BlockPos(0, 64, 0));
        Optional<SiteSelector.Candidate> result = SiteSelector.select(
                new BlockPos(0, 64, 0), new Vec3i(1, 1, 1), PlacementPolicy.AIR_ONLY,
                new SiteSelector.Constraints(1, 1, 1, 6, 8, 16), world);
        assertTrue(result.isEmpty());
    }

    @Test
    void candidateBudgetBoundsTheSearch() {
        FakeWorld world = new FakeWorld();
        world.flatArea(-40, 40, -40, 40, 63);
        SiteSelector.Constraints constraints = new SiteSelector.Constraints(40, 4, 5, 0, 8, 16);
        SiteSelector.select(new BlockPos(0, 64, 0), new Vec3i(1, 1, 1),
                PlacementPolicy.AIR_ONLY, constraints, world);
        assertTrue(world.kindReads <= 5 * 3 * 32, "kind reads must be bounded by candidate budget");
    }

    @Test
    void rankingIsDeterministic() {
        FakeWorld world = new FakeWorld();
        world.flatArea(-20, 20, -20, 20, 63);
        SiteSelector.Candidate first = SiteSelector.select(new BlockPos(0, 64, 0),
                new Vec3i(3, 3, 3), PlacementPolicy.AIR_ONLY,
                SiteSelector.Constraints.defaults(), world).orElseThrow();
        SiteSelector.Candidate second = SiteSelector.select(new BlockPos(0, 64, 0),
                new Vec3i(3, 3, 3), PlacementPolicy.AIR_ONLY,
                SiteSelector.Constraints.defaults(), world).orElseThrow();
        assertEquals(first.origin(), second.origin());
        assertEquals(first.score(), second.score());
    }

    @Test
    void naturalPolicyAllowsSoftTerrainButNotSolidRock() {
        assertTrue(PlacementPolicy.NATURAL_REPLACEABLE.allows(BlockKind.SOFT_NATURAL));
        assertTrue(!PlacementPolicy.NATURAL_REPLACEABLE.allows(BlockKind.SOLID));
        assertTrue(!PlacementPolicy.AIR_ONLY.allows(BlockKind.SOFT_NATURAL));
    }

    private static final class FakeWorld implements SiteWorld {
        private final Map<Long, BlockKind> kinds = new HashMap<>();
        private final List<BlockPos> occupied = new java.util.ArrayList<>();
        private int minY = -64;
        private int maxY = 320;
        private int kindReads;

        void put(BlockPos pos, BlockKind kind) {
            kinds.put(pos.asLong(), kind);
        }

        void flatArea(int minX, int maxX, int minZ, int maxZ, int groundY) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    put(new BlockPos(x, groundY, z), BlockKind.SOLID);
                    for (int y = groundY + 1; y <= groundY + 12; y++) {
                        put(new BlockPos(x, y, z), BlockKind.AIR);
                    }
                }
            }
        }

        @Override
        public BlockKind kindAt(BlockPos pos) {
            kindReads++;
            BlockKind kind = kinds.get(pos.asLong());
            if (kind == null) {
                kind = pos.getY() <= 62 ? BlockKind.SOLID : BlockKind.UNLOADED;
            }
            return kind;
        }

        @Override
        public int minBuildHeight() {
            return minY;
        }

        @Override
        public int maxBuildHeight() {
            return maxY;
        }

        @Override
        public List<BlockPos> occupiedPositions() {
            return occupied;
        }
    }
}
