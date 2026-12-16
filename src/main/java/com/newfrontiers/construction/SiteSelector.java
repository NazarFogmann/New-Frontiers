// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

/**
 * Bounded, deterministic building-site search.
 *
 * <p>The selector only reads blocks through {@link SiteWorld}; it never loads a chunk. Candidate
 * offsets are generated inside a fixed radius, sorted deterministically and capped by
 * {@link Constraints#maxCandidates()}. Each candidate is evaluated top-down for a flat, supported
 * footprint. The best score wins; ties resolve by the deterministic candidate order.</p>
 */
public final class SiteSelector {
    private SiteSelector() {
    }

    public record Constraints(
            int radius,
            int step,
            int maxCandidates,
            int occupiedRadius,
            int searchAboveCenter,
            int searchBelowCenter) {
        public Constraints {
            if (radius < 1 || radius > 128) {
                throw new IllegalArgumentException("site radius must be in [1, 128]");
            }
            if (step < 1 || step > 32) {
                throw new IllegalArgumentException("site step must be in [1, 32]");
            }
            if (maxCandidates < 1 || maxCandidates > 4096) {
                throw new IllegalArgumentException("maxCandidates must be in [1, 4096]");
            }
            if (occupiedRadius < 0) {
                throw new IllegalArgumentException("occupiedRadius must not be negative");
            }
        }

        public static Constraints defaults() {
            return new Constraints(24, 4, 256, 6, 8, 16);
        }
    }

    public record Candidate(BlockPos origin, int score, int distanceSquared, int heightDelta) {
    }

    public static Optional<Candidate> select(
            BlockPos center,
            Vec3i size,
            PlacementPolicy policy,
            Constraints constraints,
            SiteWorld world) {
        if (center == null || size == null || policy == null || constraints == null || world == null) {
            return Optional.empty();
        }
        Candidate best = null;
        int evaluated = 0;
        for (int[] offset : offsets(constraints)) {
            if (evaluated >= constraints.maxCandidates()) {
                break;
            }
            evaluated++;
            int x = center.getX() + offset[0];
            int z = center.getZ() + offset[1];
            int distanceSquared = offset[0] * offset[0] + offset[1] * offset[1];

            int highest = Math.min(center.getY() + constraints.searchAboveCenter(),
                    world.maxBuildHeight() - size.getY());
            int lowest = Math.max(world.minBuildHeight() + 1,
                    center.getY() - constraints.searchBelowCenter());
            for (int y = highest; y >= lowest; y--) {
                BlockPos origin = new BlockPos(x, y, z);
                if (overlaps(origin, size, world.occupiedPositions(), constraints.occupiedRadius())) {
                    continue;
                }
                if (!fits(origin, size, policy, world)) {
                    continue;
                }
                int heightDelta = Math.abs(y - center.getY());
                int score = distanceSquared * 100 + heightDelta * heightDelta * 10;
                Candidate candidate = new Candidate(origin, score, distanceSquared, heightDelta);
                if (best == null || candidate.score() < best.score()) {
                    best = candidate;
                }
                break;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Re-validates a previously selected site before construction touches the world. */
    public static boolean validate(
            BlockPos origin, Vec3i size, PlacementPolicy policy, SiteWorld world) {
        return origin != null && size != null && policy != null && world != null
                && fits(origin, size, policy, world);
    }

    private static boolean fits(BlockPos origin, Vec3i size, PlacementPolicy policy, SiteWorld world) {
        if (origin.getY() < world.minBuildHeight() + 1
                || origin.getY() + size.getY() > world.maxBuildHeight()) {
            return false;
        }
        for (int x = 0; x < size.getX(); x++) {
            for (int z = 0; z < size.getZ(); z++) {
                BlockPos ground = origin.offset(x, -1, z);
                BlockKind groundKind = world.kindAt(ground);
                if (groundKind != BlockKind.SOLID && groundKind != BlockKind.SOFT_NATURAL) {
                    return false;
                }
                for (int y = 0; y < size.getY(); y++) {
                    BlockKind kind = world.kindAt(origin.offset(x, y, z));
                    if (!policy.allows(kind)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean overlaps(
            BlockPos origin, Vec3i size, List<BlockPos> occupied, int radius) {
        if (occupied == null || occupied.isEmpty()) {
            return false;
        }
        int maxX = origin.getX() + size.getX();
        int maxZ = origin.getZ() + size.getZ();
        for (BlockPos other : occupied) {
            int dx = Math.max(0, Math.max(origin.getX() - other.getX(), other.getX() - maxX));
            int dz = Math.max(0, Math.max(origin.getZ() - other.getZ(), other.getZ() - maxZ));
            if (dx * dx + dz * dz < radius * radius) {
                return true;
            }
        }
        return false;
    }

    private static List<int[]> offsets(Constraints constraints) {
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -constraints.radius(); dx <= constraints.radius(); dx += constraints.step()) {
            for (int dz = -constraints.radius(); dz <= constraints.radius(); dz += constraints.step()) {
                offsets.add(new int[] {dx, dz});
            }
        }
        offsets.sort(Comparator
                .comparingInt((int[] offset) -> offset[0] * offset[0] + offset[1] * offset[1])
                .thenComparingInt(offset -> Math.abs(offset[0]))
                .thenComparingInt(offset -> Math.abs(offset[1]))
                .thenComparingInt(offset -> offset[0])
                .thenComparingInt(offset -> offset[1]));
        return offsets;
    }
}
