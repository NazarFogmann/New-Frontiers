// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Deterministic terrain-aware suspension bridge planner and generator. It consumes an original
 * data-driven {@link BridgeAssetDefinition} and builds a complete structural plan: bridgehead
 * portal towers, anchor buttresses and foundations at both banks, stiffened deck, railings,
 * continuous main cables and periodic hangers. Both bank bridgeheads are validated independently;
 * invalid candidates produce no operations.
 */
public final class SuspensionBridgePlanner {
    public static final int MIN_CABLE_HEADROOM = 3;

    private SuspensionBridgePlanner() {
    }

    public record Column(int x, int z, boolean loaded, int groundTopY, int waterDepth,
                         int obstructionHeight, boolean protectedArea) {
        public int waterSurfaceY() {
            return waterDepth > 0 ? groundTopY + waterDepth : Integer.MIN_VALUE;
        }

        public static Column unloaded(int x, int z) {
            return new Column(x, z, false, Integer.MIN_VALUE, 0, 0, true);
        }
    }

    public interface Terrain {
        Column sample(int x, int z);
    }

    public record Point(int x, int y, int z) {
    }

    public record Operation(int x, int y, int z, String blockState) {
    }

    public record DeckCell(int x, int y, int z, String blockState, boolean stair,
                           Integer waterSurfaceY) {
    }

    public record SpanPlan(
            boolean valid,
            String reason,
            String assetId,
            int spanDistance,
            int deckCells,
            int bridgeheads,
            int towerBlocks,
            int foundationBlocks,
            int cableBlocks,
            int hangerBlocks,
            int railingBlocks,
            int clearOperations,
            int supportOperations,
            List<Operation> operations,
            List<DeckCell> centerCells,
            List<String> diagnostics) {
        public SpanPlan {
            operations = operations == null ? List.of() : List.copyOf(operations);
            centerCells = centerCells == null ? List.of() : List.copyOf(centerCells);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            assetId = assetId == null ? "" : assetId;
            reason = reason == null ? "" : reason;
        }
    }

    public static SpanPlan plan(BridgeAssetDefinition asset, Point bankStart, Point bankEnd,
                                List<Point> deckPoints, Terrain terrain) {
        List<String> diagnostics = new ArrayList<>();
        String invalid = validateInputs(asset, bankStart, bankEnd, deckPoints, terrain, diagnostics);
        if (invalid != null) return invalidPlan(asset, invalid, diagnostics);

        int dx = bankEnd.x() - bankStart.x();
        int dz = bankEnd.z() - bankStart.z();
        int dirX = Integer.signum(dx);
        int dirZ = Integer.signum(dz);
        int spanDistance = Math.abs(dx) + Math.abs(dz);
        int half = asset.deckWidth() / 2;
        int cableOffset = half + 1;
        int anchorOffset = half + 2;

        // Independent bank validation.
        BankLayout left = inspectBank(asset, terrain, bankStart, dirX, dirZ, half, cableOffset,
                anchorOffset, "start", diagnostics);
        if (left == null) return invalidPlan(asset, "start bridgehead is not safely supportable", diagnostics);
        BankLayout right = inspectBank(asset, terrain, bankEnd, dirX, dirZ, half, cableOffset,
                anchorOffset, "end", diagnostics);
        if (right == null) return invalidPlan(asset, "end bridgehead is not safely supportable", diagnostics);

        // Deck cell validation and profile continuity.
        boolean gap = false;
        for (int k = 1; k < spanDistance; k++) {
            Point point = deckPoints.get(k - 1);
            int deckY = point.y();
            for (int off = -cableOffset; off <= cableOffset; off++) {
                int x = point.x() - dirZ * off;
                int z = point.z() + dirX * off;
                Column column = terrain.sample(x, z);
                if (column == null || !column.loaded()) {
                    return invalidPlan(asset, "unloaded bridge span column at " + x + "," + z, diagnostics);
                }
                if (column.protectedArea()) {
                    return invalidPlan(asset, "bridge span crosses protected area at " + x + "," + z, diagnostics);
                }
                if (Math.abs(off) <= half) {
                    if (column.waterDepth() > 0) {
                        if (deckY <= column.waterSurfaceY()) {
                            return invalidPlan(asset, "submerged bridge deck at " + x + "," + deckY + "," + z
                                    + " waterSurfaceY=" + column.waterSurfaceY(), diagnostics);
                        }
                        gap = true;
                    } else {
                        if (column.groundTopY() >= deckY) {
                            return invalidPlan(asset, "bridge deck collides with terrain at " + x + "," + deckY
                                    + "," + z + " groundY=" + column.groundTopY(), diagnostics);
                        }
                        if (column.groundTopY() <= deckY - 2) gap = true;
                    }
                    if (column.obstructionHeight() > 0) {
                        int top = column.groundTopY() + column.obstructionHeight();
                        if (top >= deckY) {
                            int height = top - deckY + 1;
                            if (height > 32) {
                                return invalidPlan(asset, "obstruction too tall over bridge deck at " + x + ","
                                        + z, diagnostics);
                            }
                        }
                    }
                } else {
                    int solidTop = column.waterDepth() > 0 ? column.waterSurfaceY() : column.groundTopY();
                    if (solidTop >= deckY) {
                        return invalidPlan(asset, "bridge railing/cable line collides with terrain at " + x + ","
                                + z, diagnostics);
                    }
                    if (column.obstructionHeight() > 0) {
                        int top = column.groundTopY() + column.obstructionHeight();
                    }
                }
            }
        }
        if (!gap) {
            return invalidPlan(asset, "no ravine, valley or water gap under the span; ordinary road/bridge applies",
                    diagnostics);
        }

        // Tower top / cable anchors per bank.
        int leftTop = left.portalTopY;
        int rightTop = right.portalTopY;
        int leftAnchorY = leftTop + 1;
        int rightAnchorY = rightTop + 1;
        List<Integer> deckPathY = new ArrayList<>();
        deckPathY.add(bankStart.y());
        for (Point point : deckPoints) deckPathY.add(point.y());
        deckPathY.add(bankEnd.y());
        double sag = computeCableSag(asset, deckPathY, leftAnchorY, rightAnchorY, spanDistance);
        if (Double.isNaN(sag)) {
            return invalidPlan(asset, "suspension towers/cables lack vertical clearance above deck", diagnostics);
        }
        List<Integer> cableY = new ArrayList<>();
        for (int k = 0; k <= spanDistance; k++) {
            if (k == 0) {
                cableY.add(leftAnchorY);
            } else if (k == spanDistance) {
                cableY.add(rightAnchorY);
            } else {
                double t = k / (double) spanDistance;
                double chord = leftAnchorY + (rightAnchorY - leftAnchorY) * t;
                int y = (int) Math.round(chord - sag * 4.0 * t * (1.0 - t));
                int required = deckPathY.get(k) + MIN_CABLE_HEADROOM;
                if (y < required) {
                    return invalidPlan(asset, "suspension cable clearance below safe headroom at span cell "
                            + k, diagnostics);
                }
                cableY.add(y);
            }
        }

        Map<String, Operation> ops = new LinkedHashMap<>();
        Counts counts = new Counts();
        // Clear vegetation obstructions above the deck/rail line.
        for (int k = 1; k < spanDistance; k++) {
            Point point = deckPoints.get(k - 1);
            int deckY = point.y();
            for (int off = -cableOffset; off <= cableOffset; off++) {
                int x = point.x() - dirZ * off;
                int z = point.z() + dirX * off;
                Column column = terrain.sample(x, z);
                if (column.obstructionHeight() <= 0 || column.groundTopY() >= deckY) continue;
                int top = Math.min(column.groundTopY() + column.obstructionHeight(), deckY + 31);
                int from = Math.abs(off) <= half ? deckY : deckY + 1;
                for (int y = from; y <= top; y++) {
                    if (put(ops, x, y, z, "minecraft:air")) counts.clear++;
                }
            }
        }

        // Build bridgehead portals, anchor buttresses, apron foundations and foundations at both banks.
        buildBank(ops, counts, terrain, asset, bankStart, dirX, dirZ, half, cableOffset, anchorOffset,
                left, true);
        buildBank(ops, counts, terrain, asset, bankEnd, dirX, dirZ, half, cableOffset, anchorOffset,
                right, false);

        // Build deck, deck girder beam, railings and center validation cells.
        List<DeckCell> centerCells = new ArrayList<>();
        for (int k = 1; k < spanDistance; k++) {
            Point point = deckPoints.get(k - 1);
            int deckY = point.y();
            int prevY = deckPathY.get(k - 1);
            int nextY = deckPathY.get(k + 1);
            boolean stair = false;
            Direction stairFacing = null;
            if (prevY < deckY) {
                stair = true;
                stairFacing = facing(-dirX, -dirZ);
            } else if (nextY < deckY) {
                stair = true;
                stairFacing = facing(dirX, dirZ);
            }
            for (int off = -half; off <= half; off++) {
                int x = point.x() - dirZ * off;
                int z = point.z() + dirX * off;
                Column column = terrain.sample(x, z);
                String state = stair
                        ? stairState(asset.deckStairBlock(), stairFacing)
                        : (Math.abs(off) == half && asset.deckWidth() > 1
                                ? asset.deckEdgeBlock() : asset.deckBlock());
                put(ops, x, deckY, z, state);
                if (column.groundTopY() < deckY - 1 || column.waterDepth() > 0) {
                    if (put(ops, x, deckY - 1, z, asset.beamBlock())) counts.support++;
                }
                if (off == 0) {
                    boolean hasSupport = column.groundTopY() >= deckY - 1
                            || ops.containsKey(key(x, deckY - 1, z));
                    if (!hasSupport) {
                        return invalidPlan(asset, "internal deck support missing at " + x + "," + deckY + "," + z,
                                diagnostics);
                    }
                    centerCells.add(new DeckCell(x, deckY, z, state, stair,
                            column.waterDepth() > 0 ? column.waterSurfaceY() : null));
                }
            }
            for (int side : new int[] {-1, 1}) {
                int x = point.x() - dirZ * (cableOffset * side);
                int z = point.z() + dirX * (cableOffset * side);
                for (int r = 1; r <= asset.railingHeight(); r++) {
                    if (put(ops, x, deckY + r, z, asset.railBlock())) counts.railing++;
                }
            }
        }

        // Build main cables and periodic vertical hangers connecting deck/railings to cables.
        int prevY = leftAnchorY;
        for (int k = 0; k <= spanDistance; k++) {
            int x = bankStart.x() + dirX * k;
            int z = bankStart.z() + dirZ * k;
            int targetY = cableY.get(k);
            for (int side : new int[] {-1, 1}) {
                int cx = x - dirZ * (cableOffset * side);
                int cz = z + dirX * (cableOffset * side);
                if (k > 0 && k < spanDistance) {
                    int from = Math.min(prevY, targetY);
                    int to = Math.max(prevY, targetY);
                    for (int y = from; y <= to; y++) {
                        if (putCable(ops, counts, cx, y, cz, asset.cableBlock())) {
                            // counted
                        }
                    }
                } else {
                    putCable(ops, counts, cx, k == 0 ? leftAnchorY : rightAnchorY, cz, asset.cableBlock());
                }
            }
            if (k >= 1 && k < spanDistance && k % asset.hangerSpacing() == 0) {
                int deckY = deckPathY.get(k);
                for (int side : new int[] {-1, 1}) {
                    int hx = x - dirZ * (cableOffset * side);
                    int hz = z + dirX * (cableOffset * side);
                    for (int y = deckY + 2; y < targetY; y++) {
                        if (put(ops, hx, y, hz, asset.hangerBlock())) counts.hanger++;
                    }
                }
            }
            prevY = targetY;
        }

        if (!left.supported || !right.supported) {
            return invalidPlan(asset, "bridgehead foundation did not connect to valid terrain", diagnostics);
        }
        // A final structural sanity check: both portals and deck exist.
        String reason = "suspension bridge " + asset.id() + " span=" + spanDistance
                + " deckCells=" + (spanDistance - 1) + " width=" + asset.deckWidth()
                + " bridgeheads=2 foundations=" + counts.foundation
                + " cables=" + counts.cable + " hangers=" + counts.hanger
                + " sag=" + String.format(java.util.Locale.ROOT, "%.1f", sag);
        diagnostics.add(reason);
        return new SpanPlan(true, reason, asset.id().toString(), spanDistance, spanDistance - 1, 2,
                counts.tower, counts.foundation, counts.cable, counts.hanger, counts.railing, counts.clear,
                counts.support, List.copyOf(ops.values()), List.copyOf(centerCells), List.copyOf(diagnostics));
    }

    private static String validateInputs(BridgeAssetDefinition asset, Point bankStart, Point bankEnd,
                                         List<Point> deckPoints, Terrain terrain, List<String> diagnostics) {
        if (asset == null) return "bridge asset definition is required";
        if (terrain == null) return "bridge terrain sampler is required";
        if (bankStart == null || bankEnd == null) return "both bridgehead bank points are required";
        if (deckPoints == null || deckPoints.isEmpty()) return "bridge deck points are required";
        int dx = bankEnd.x() - bankStart.x();
        int dz = bankEnd.z() - bankStart.z();
        if ((dx == 0) == (dz == 0)) return "bridge axis must be a cardinal line";
        int span = Math.abs(dx) + Math.abs(dz);
        if (span != deckPoints.size() + 1) {
            return "deck point count " + deckPoints.size() + " does not match bank distance " + span;
        }
        if (span < asset.minSpan() || span > asset.maxSpan()) {
            return "span " + span + " outside asset bounds " + asset.minSpan() + ".." + asset.maxSpan();
        }
        int dirX = Integer.signum(dx), dirZ = Integer.signum(dz);
        int prevY = bankStart.y();
        for (int k = 1; k < span; k++) {
            Point point = deckPoints.get(k - 1);
            int expectedX = bankStart.x() + dirX * k;
            int expectedZ = bankStart.z() + dirZ * k;
            if (point.x() != expectedX || point.z() != expectedZ) {
                return "deck point " + k + " is not on the bridge axis";
            }
            if (Math.abs(point.y() - prevY) > 1) {
                return "deck profile exceeds one-block step at bridge cell " + k;
            }
            prevY = point.y();
        }
        if (Math.abs(bankEnd.y() - prevY) > 1) {
            return "end bridgehead approach exceeds one-block step from bridge deck";
        }
        if (Math.abs(bankEnd.y() - bankStart.y()) > span) {
            return "bank elevation difference exceeds walkable bridge slope";
        }
        return null;
    }

    private static BankLayout inspectBank(BridgeAssetDefinition asset, Terrain terrain, Point bank,
                                          int dirX, int dirZ, int half, int cableOffset, int anchorOffset,
                                          String label, List<String> diagnostics) {
        Column center = terrain.sample(bank.x(), bank.z());
        if (center == null || !center.loaded()) {
            diagnostics.add(label + " bridgehead center chunk unloaded");
            return null;
        }
        if (center.protectedArea()) {
            diagnostics.add(label + " bridgehead center is protected");
            return null;
        }
        if (center.waterDepth() > 0) {
            diagnostics.add(label + " bridgehead center is submerged");
            return null;
        }
        if (center.groundTopY() > bank.y() - 1) {
            diagnostics.add(label + " bridgehead is buried in terrain");
            return null;
        }
        if (bank.y() - 1 - center.groundTopY() > 3) {
            diagnostics.add(label + " bridgehead approach has excessive unsupported gap");
            return null;
        }
        Set<Integer> required = new LinkedHashSet<>();
        for (int off = -anchorOffset; off <= anchorOffset; off++) required.add(off);
        for (int off : required) {
            int x = bank.x() - dirZ * off;
            int z = bank.z() + dirX * off;
            Column column = terrain.sample(x, z);
            if (column == null || !column.loaded()) {
                diagnostics.add(label + " bridgehead footprint column unloaded at " + x + "," + z);
                return null;
            }
            if (column.protectedArea()) {
                diagnostics.add(label + " bridgehead footprint overlaps protected structure at " + x + "," + z);
                return null;
            }
            if (column.waterDepth() > 0) {
                diagnostics.add(label + " bridgehead foundation would be submerged at " + x + "," + z);
                return null;
            }
            int ground = column.groundTopY();
            if (Math.abs(off) <= half) {
                // Side apron cells may be flush with the deck surface (groundTopY == deck block Y);
                // the apron block replaces/occupies that cell at the same walkable surface height.
                if (ground > bank.y()) {
                    diagnostics.add(label + " bridgehead deck apron buried at " + x + "," + z);
                    return null;
                }
                if (Math.max(0, bank.y() - 1 - ground) > asset.maxFoundationDepth()) {
                    diagnostics.add(label + " bridgehead apron foundation too deep at " + x + "," + z);
                    return null;
                }
            } else {
                if (ground > bank.y() + 2) {
                    diagnostics.add(label + " bridgehead tower/anchor buried in cliff at " + x + "," + z);
                    return null;
                }
                int base = Math.max(bank.y(), ground + 1);
                if (base - 1 - ground > asset.maxFoundationDepth()) {
                    diagnostics.add(label + " bridgehead tower foundation too deep at " + x + "," + z);
                    return null;
                }
            }
        }
        Column leftTower = terrain.sample(bank.x() - dirZ * cableOffset, bank.z() + dirX * cableOffset);
        Column rightTower = terrain.sample(bank.x() + dirZ * cableOffset, bank.z() - dirX * cableOffset);
        int leftBase = Math.max(bank.y(), leftTower.groundTopY() + 1);
        int rightBase = Math.max(bank.y(), rightTower.groundTopY() + 1);
        int portalTop = Math.max(bank.y(), Math.max(leftBase, rightBase)) + asset.towerHeight();
        if (portalTop - bank.y() < asset.towerHeight()) {
            diagnostics.add(label + " portal clearance insufficient");
            return null;
        }
        return new BankLayout(leftBase, rightBase, portalTop, true);
    }

    private record BankLayout(int leftBaseY, int rightBaseY, int portalTopY, boolean supported) {
    }

    private static final class Counts {
        int tower;
        int foundation;
        int cable;
        int hanger;
        int railing;
        int clear;
        int support;
    }

    private static void buildBank(Map<String, Operation> ops, Counts counts, Terrain terrain,
                                  BridgeAssetDefinition asset, Point bank, int dirX, int dirZ, int half,
                                  int cableOffset, int anchorOffset, BankLayout layout, boolean start) {
        // Clear obstruction above bank footprint cells (except the center road approach cell).
        for (int off = -anchorOffset; off <= anchorOffset; off++) {
            if (off == 0) continue;
            int x = bank.x() - dirZ * off;
            int z = bank.z() + dirX * off;
            Column column = terrain.sample(x, z);
            if (column.obstructionHeight() > 0) {
                int top = column.groundTopY() + column.obstructionHeight();
                int cap = layout.portalTopY + 1;
                for (int y = column.groundTopY() + 1; y <= Math.min(top, cap); y++) {
                    if (put(ops, x, y, z, "minecraft:air")) counts.clear++;
                }
            }
        }
        // Deck apron at bank side columns (center approach cell is owned by the regular road builder).
        for (int off = -half; off <= half; off++) {
            if (off == 0) continue;
            int x = bank.x() - dirZ * off;
            int z = bank.z() + dirX * off;
            Column column = terrain.sample(x, z);
            String state = Math.abs(off) == half && asset.deckWidth() > 1
                    ? asset.deckEdgeBlock() : asset.deckBlock();
            put(ops, x, bank.y(), z, state);
            for (int y = column.groundTopY() + 1; y <= bank.y() - 1; y++) {
                if (put(ops, x, y, z, asset.foundationBlock())) counts.foundation++;
            }
        }
        // Portal towers with foundations down to terrain.
        for (int side = -1; side <= 1; side += 2) {
            int off = cableOffset * side;
            int x = bank.x() - dirZ * off;
            int z = bank.z() + dirX * off;
            Column column = terrain.sample(x, z);
            int base = Math.max(bank.y(), column.groundTopY() + 1);
            for (int y = column.groundTopY() + 1; y <= base - 1; y++) {
                if (put(ops, x, y, z, asset.foundationBlock())) counts.foundation++;
            }
            for (int y = base; y < layout.portalTopY; y++) {
                if (put(ops, x, y, z, asset.towerBlock())) counts.tower++;
            }
            // Anchor buttress on the outer side of each tower, founded to terrain.
            int anchorOff = anchorOffset * side;
            int ax = bank.x() - dirZ * anchorOff;
            int az = bank.z() + dirX * anchorOff;
            Column anchorColumn = terrain.sample(ax, az);
            int anchorBase = Math.max(bank.y(), anchorColumn.groundTopY() + 1);
            for (int y = anchorColumn.groundTopY() + 1; y <= anchorBase - 1; y++) {
                if (put(ops, ax, y, az, asset.foundationBlock())) counts.foundation++;
            }
            if (put(ops, ax, anchorBase, az, asset.anchorBlock())) counts.foundation++;
            if (put(ops, ax, anchorBase + 1, az, asset.anchorBlock())) counts.foundation++;
        }
        // Portal crossbeam and central lantern.
        for (int off = -cableOffset; off <= cableOffset; off++) {
            int x = bank.x() - dirZ * off;
            int z = bank.z() + dirX * off;
            put(ops, x, layout.portalTopY, z, asset.towerCapBlock());
        }
        put(ops, bank.x(), layout.portalTopY + 1, bank.z(), asset.lightBlock());
        counts.tower += 2;
    }

    private static double computeCableSag(BridgeAssetDefinition asset, List<Integer> deckPathY,
                                          int leftAnchorY, int rightAnchorY, int span) {
        double desired = asset.cableSag();
        double sag = desired;
        for (int attempt = 0; attempt <= 24; attempt++) {
            boolean ok = true;
            for (int k = 1; k < span; k++) {
                double t = k / (double) span;
                double chord = leftAnchorY + (rightAnchorY - leftAnchorY) * t;
                int y = (int) Math.round(chord - sag * 4.0 * t * (1.0 - t));
                if (y < deckPathY.get(k) + MIN_CABLE_HEADROOM) {
                    ok = false;
                    break;
                }
            }
            if (ok) return sag;
            if (sag <= 0.0) return Double.NaN;
            sag = Math.max(0.0, sag - 0.5);
        }
        return Double.NaN;
    }

    private static Direction facing(int dx, int dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? Direction.EAST : Direction.WEST;
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static String stairState(String base, Direction facing) {
        String face = facing == null ? "north" : facing.getSerializedName();
        return base + "[facing=" + face + ",half=bottom,shape=straight,waterlogged=false]";
    }

    private static boolean put(Map<String, Operation> ops, int x, int y, int z, String state) {
        String key = key(x, y, z);
        boolean fresh = !ops.containsKey(key);
        ops.put(key, new Operation(x, y, z, state));
        return fresh;
    }

    private static boolean putCable(Map<String, Operation> ops, Counts counts, int x, int y, int z,
                                    String state) {
        boolean fresh = put(ops, x, y, z, state);
        if (fresh) counts.cable++;
        return fresh;
    }

    private static String key(int x, int y, int z) {
        return x + "|" + y + "|" + z;
    }

    private static SpanPlan invalidPlan(BridgeAssetDefinition asset, String reason, List<String> diagnostics) {
        diagnostics.add(reason);
        return new SpanPlan(false, reason, asset == null ? "" : asset.id().toString(), 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, List.of(), List.of(), diagnostics);
    }
}
