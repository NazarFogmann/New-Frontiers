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
 * Bounded deterministic site search for natural terrain with real foundation adaptation.
 *
 * <p>Candidate x/z offsets follow the same bounded grid and deterministic order as
 * {@link SiteSelector}. For each candidate the vertical origin snaps to the highest footprint
 * ground top plus one, and the full adaptation plan (ground support within the depth bound,
 * vegetation clearing, obstruction checks, entrance apron) must succeed before scoring.</p>
 */
public final class TerrainSiteSelector {
    private TerrainSiteSelector() {
    }

    public record Candidate(
            BlockPos origin,
            int score,
            int distanceSquared,
            int heightDelta,
            int minGroundY,
            int maxGroundY,
            int foundationBlocks,
            int clearedBlocks,
            TerrainAdaptation.Plan adaptation) {
    }

    public static Optional<Candidate> select(
            BlockPos center,
            BuildingDefinition definition,
            int rotation,
            SiteSelector.Constraints constraints,
            SiteWorld world,
            int maxFoundationDepth) {
        if (center == null || definition == null || constraints == null || world == null) {
            return Optional.empty();
        }
        Vec3i rotatedSize = TerrainAdaptation.rotatedSize(definition.structure().size(), rotation);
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
            int minSearch = Math.max(world.minBuildHeight() + 1,
                    center.getY() - constraints.searchBelowCenter());
            int maxSearch = Math.min(world.maxBuildHeight() - rotatedSize.getY() - 1,
                    center.getY() + constraints.searchAboveCenter());
            if (maxSearch < minSearch) {
                continue;
            }
            int maxGround = Integer.MIN_VALUE;
            boolean columnFailed = false;
            for (int fx = 0; fx < rotatedSize.getX() && !columnFailed; fx++) {
                for (int fz = 0; fz < rotatedSize.getZ(); fz++) {
                    int ground = world.groundY(x + fx, z + fz, minSearch, maxSearch);
                    if (ground == Integer.MIN_VALUE) {
                        columnFailed = true;
                        break;
                    }
                    maxGround = Math.max(maxGround, ground);
                }
            }
            if (columnFailed || maxGround == Integer.MIN_VALUE) {
                continue;
            }
            BlockPos origin = new BlockPos(x, maxGround + 1, z);
            if (overlaps(origin, rotatedSize, world.occupiedPositions(), constraints.occupiedRadius())) {
                continue;
            }
            TerrainAdaptation.Plan adaptation = TerrainAdaptation.plan(origin, rotatedSize, rotation,
                    definition, world, maxFoundationDepth, false);
            if (!adaptation.valid()) {
                continue;
            }
            int heightDelta = Math.abs(origin.getY() - center.getY());
            int relief = adaptation.maxGroundY() - adaptation.minGroundY();
            int score = distanceSquared * 100 + heightDelta * heightDelta * 10
                    + relief * 20 + adaptation.foundationBlocks() * 2
                    + adaptation.clearedBlocks();
            Candidate candidate = new Candidate(origin, score, distanceSquared, heightDelta,
                    adaptation.minGroundY(), adaptation.maxGroundY(), adaptation.foundationBlocks(),
                    adaptation.clearedBlocks(), adaptation);
            if (best == null || candidate.score() < best.score()) {
                best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    public static boolean overlaps(BlockPos origin, Vec3i size, List<BlockPos> occupied, int radius) {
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

    private static List<int[]> offsets(SiteSelector.Constraints constraints) {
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
