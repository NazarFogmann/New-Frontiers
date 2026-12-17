// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Gradient-aware bounded road route planner with explicit obstacle classification.
 *
 * <p>Moves with more than one block of height change per horizontal step exceed a 45-degree
 * gradient and are rejected; the planner searches the wider bounded area for a gentler detour.
 * Shallow water obstacles (depth <= 5) are filled; deeper water is crossed with a bridge action.
 * The result records the direct-route rejection reasons and the chosen path actions.</p>
 */
public final class RoadRoutePlanner {
    public static final int MAX_GRADIENT_RISE = 1;
    public static final int BRIDGE_DEPTH_THRESHOLD = 5;
    public static final int MAX_NODES = 24_000;
    public static final int INTER_SETTLEMENT_MAX_NODES = 128_000;
    public static final double RAMP_COST = 2.0;
    public static final double FILL_COST = 6.0;
    public static final double BRIDGE_COST = 24.0;
    public static final int MIN_SUSPENSION_SPAN = 3;
    public static final int MAX_SUSPENSION_SPAN = 48;
    public static final double SUSPENSION_COST_FACTOR = 2.5;

    private RoadRoutePlanner() {
    }

    public enum Action {
        FLAT, RAMP_UP, RAMP_DOWN, FILL_SHALLOW_WATER, BRIDGE_DEEP_WATER, BRIDGE_SUSPENSION
    }

    public record Cell(
            int x,
            int z,
            int surfaceY,
            boolean loaded,
            boolean water,
            int waterDepth,
            boolean largeWaterBody,
            boolean protectedArea) {
        public static Cell unloaded(int x, int z) {
            return new Cell(x, z, 0, false, false, 0, false, true);
        }
    }

    public interface Terrain {
        Cell sample(int x, int z);

        /** Optional full-footprint checks for high-bank suspension bridgeheads. */
        default boolean suspensionBridgeheadAllowed(int x, int z, int dirX, int dirZ) {
            return true;
        }
    }

    public record Step(
            int x,
            int z,
            int surfaceY,
            Action action,
            int waterDepth,
            int slopePercent,
            double cumulativeCost) {
        /** 45 degrees corresponds to 100 percent grade (1 block rise per 1 horizontal). */
        public int slopeDegrees() {
            if (slopePercent <= 0) return 0;
            return Math.min(90, (int) Math.round(Math.toDegrees(Math.atan(slopePercent / 100.0))));
        }
    }

    public record DirectRejection(int x, int z, String reason) {
    }

    public record Plan(
            boolean feasible,
            int startX,
            int startZ,
            int endX,
            int endZ,
            List<Step> path,
            int lengthSteps,
            int maxGradientPercent,
            int bridgeCells,
            int fillCells,
            int rampCells,
            List<DirectRejection> directRejections,
            boolean directRouteFeasible,
            String reason,
            int expandedNodes,
            int rejectedSlopeMoves,
            int blockedUnloadedOrProtectedMoves,
            int bridgeActionMoves) {
        public Plan {
            path = path == null ? List.of() : List.copyOf(path);
            directRejections = directRejections == null ? List.of() : List.copyOf(directRejections);
            reason = reason == null ? "" : reason;
        }

        public int maxSlopeDegrees() {
            int max = 0;
            for (Step step : path) max = Math.max(max, step.slopeDegrees());
            return max;
        }

        public int suspensionBridgeCells() {
            int count = 0;
            for (Step step : path) if (step.action() == Action.BRIDGE_SUSPENSION) count++;
            return count;
        }

        public int suspensionSpans() {
            int spans = 0;
            Action previous = null;
            for (Step step : path) {
                if (step.action() == Action.BRIDGE_SUSPENSION && previous != Action.BRIDGE_SUSPENSION) spans++;
                previous = step.action();
            }
            return spans;
        }
    }

    public static Plan plan(Terrain terrain, int startX, int startZ, int endX, int endZ, int radius) {
        return plan(terrain, startX, startZ, endX, endZ, radius, MAX_NODES);
    }

    public static Plan plan(Terrain terrain, int startX, int startZ, int endX, int endZ, int radius,
                            int maxNodes) {
        int bounded = Math.max(4, Math.min(radius, 96));
        int nodeLimit = Math.max(1, Math.min(maxNodes, 250_000));
        Cell start = terrain.sample(startX, startZ);
        Cell end = terrain.sample(endX, endZ);
        if (!start.loaded() || !end.loaded()) {
            return new Plan(false, startX, startZ, endX, endZ, List.of(), 0, 0, 0, 0, 0,
                    List.of(), false, "start or destination chunk is unloaded; no terrain was treated as empty", 0, 0, 0, 0);
        }
        List<DirectRejection> directRejections = assessDirect(terrain, start, end);
        Map<Long, Double> best = new HashMap<>();
        Map<Long, Node> nodes = new HashMap<>();
        // Admissible A* heuristic (Manhattan) keeps long inter-settlement routes inside MAX_NODES.
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator
                .comparingDouble((Node n) -> n.cost() + Math.abs(n.x() - endX) + Math.abs(n.z() - endZ))
                .thenComparingDouble(Node::cost)
                .thenComparingLong(Node::key));
        long startKey = key(startX, startZ);
        Node startNode = new Node(startKey, startX, startZ, 0.0, 0, null, null);
        best.put(startKey, 0.0);
        nodes.put(startKey, startNode);
        queue.add(startNode);
        int visited = 0;
        int rejectedSlopeMoves = 0;
        int blockedMoves = 0;
        Node goal = null;
        int minX = Math.min(startX, endX) - bounded;
        int maxX = Math.max(startX, endX) + bounded;
        int minZ = Math.min(startZ, endZ) - bounded;
        int maxZ = Math.max(startZ, endZ) + bounded;
        int[][] directions = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        while (!queue.isEmpty() && visited < nodeLimit) {
            Node current = queue.poll();
            if (current.cost() > best.getOrDefault(current.key(), Double.MAX_VALUE) + 1e-9) {
                continue;
            }
            visited++;
            if (current.x() == endX && current.z() == endZ) {
                goal = current;
                break;
            }
            Cell currentCell = terrain.sample(current.x(), current.z());
            for (int[] direction : directions) {
                int nx = current.x() + direction[0];
                int nz = current.z() + direction[1];
                if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) {
                    continue;
                }
                Cell next = terrain.sample(nx, nz);
                if (!next.loaded() || next.protectedArea()) {
                    blockedMoves++;
                    continue;
                }
                Move move = evaluateMove(currentCell, next);
                if (move == null) {
                    rejectedSlopeMoves++;
                    // A steep/void drop or high-bank cliff may be crossed by a real suspension bridge
                    // asset when both bridgeheads and the deck profile validate.
                    for (SuspensionJump jump : findSuspensionJumps(terrain, currentCell, direction[0], direction[1],
                            minX, maxX, minZ, maxZ)) {
                        double jumpCost = current.cost() + jump.move().cost();
                        long jumpKey = key(jump.x(), jump.z());
                        if (jumpCost + 1e-9 < best.getOrDefault(jumpKey, Double.MAX_VALUE)) {
                            best.put(jumpKey, jumpCost);
                            Node jumpNode = new Node(jumpKey, jump.x(), jump.z(), jumpCost, current.steps() + 1,
                                    current, jump.move());
                            nodes.put(jumpKey, jumpNode);
                            queue.add(jumpNode);
                        }
                    }
                    continue;
                }
                double nextCost = current.cost() + move.cost();
                long nextKey = key(nx, nz);
                if (nextCost + 1e-9 < best.getOrDefault(nextKey, Double.MAX_VALUE)) {
                    best.put(nextKey, nextCost);
                    Node nextNode = new Node(nextKey, nx, nz, nextCost, current.steps() + 1, current, move);
                    nodes.put(nextKey, nextNode);
                    queue.add(nextNode);
                }
            }
        }
        if (goal == null) {
            return new Plan(false, startX, startZ, endX, endZ, List.of(), 0, 0, 0, 0, 0,
                    directRejections, directRejections.isEmpty(),
                    "no traversable route within radius " + bounded + " (gradient <=45 degrees enforced; visited="
                            + visited + "; rejectedSlopeMoves=" + rejectedSlopeMoves + "; blockedMoves=" + blockedMoves
                            + ")", visited, rejectedSlopeMoves, blockedMoves, 0);
        }
        List<Step> reversed = new ArrayList<>();
        Node cursor = goal;
        while (cursor.previous() != null) {
            Move cursorMove = cursor.move();
            if (cursorMove.action() == Action.BRIDGE_SUSPENSION) {
                reversed.add(new Step(cursor.x(), cursor.z(), cursor.cellY(), cursorMove.landingAction(),
                        cursorMove.waterDepth(), cursorMove.slopePercent(), cursor.cost()));
                List<BridgePart> parts = cursorMove.parts();
                for (int pi = parts.size() - 1; pi >= 0; pi--) {
                    BridgePart part = parts.get(pi);
                    reversed.add(new Step(part.x(), part.z(), part.surfaceY(), Action.BRIDGE_SUSPENSION,
                            part.waterDepth(), part.slopePercent(), cursor.cost()));
                }
            } else {
                reversed.add(new Step(cursor.x(), cursor.z(), cursor.cellY(), cursorMove.action(),
                        cursorMove.waterDepth(), cursorMove.slopePercent(), cursor.cost()));
            }
            cursor = cursor.previous();
        }
        reversed.add(new Step(start.x(), start.z(), start.surfaceY(), Action.FLAT, 0, 0, 0.0));
        Collections.reverse(reversed);
        int maxGradient = 0;
        int bridges = 0;
        int fills = 0;
        int ramps = 0;
        int bridgeMoves = 0;
        Action previousAction = null;
        for (Step step : reversed) {
            maxGradient = Math.max(maxGradient, step.slopePercent());
            if (step.action() == Action.BRIDGE_DEEP_WATER) {
                bridges++;
                bridgeMoves++;
            } else if (step.action() == Action.BRIDGE_SUSPENSION) {
                bridges++;
                if (previousAction != Action.BRIDGE_SUSPENSION) bridgeMoves++;
            } else if (step.action() == Action.FILL_SHALLOW_WATER) {
                fills++;
            } else if (step.action() == Action.RAMP_UP || step.action() == Action.RAMP_DOWN) {
                ramps++;
            }
            previousAction = step.action();
        }
        boolean directFeasible = directRejections.isEmpty() && isDirectPath(terrain, start, end);
        return new Plan(true, startX, startZ, endX, endZ, reversed, reversed.size() - 1,
                maxGradient, bridges, fills, ramps, directRejections, directFeasible,
                "route found length=" + (reversed.size() - 1)
                        + (directFeasible ? " direct" : " detour around gradient/obstacle")
                        + "; maxGradientPercent=" + maxGradient + " (100% = 45 degrees); maxSlopeDegrees="
                        + new Plan(true, startX, startZ, endX, endZ, reversed, reversed.size() - 1,
                        maxGradient, bridges, fills, ramps, directRejections, directFeasible, "", visited,
                        rejectedSlopeMoves, blockedMoves, bridgeMoves).maxSlopeDegrees(),
                visited, rejectedSlopeMoves, blockedMoves, bridgeMoves);
    }

    private record Move(Action action, int waterDepth, int slopePercent, double cost, int destinationY,
                        List<BridgePart> parts, Action landingAction) {
        Move(Action action, int waterDepth, int slopePercent, double cost, int destinationY) {
            this(action, waterDepth, slopePercent, cost, destinationY, List.of(), null);
        }
    }

    private record BridgePart(int x, int z, int surfaceY, int waterDepth, int slopePercent) {
    }

    private record SuspensionJump(int x, int z, Move move) {
    }

    private static List<SuspensionJump> findSuspensionJumps(Terrain terrain, Cell bank, int dirX, int dirZ,
                                                             int minX, int maxX, int minZ, int maxZ) {
        List<SuspensionJump> jumps = new ArrayList<>();
        if (bank.water() || bank.protectedArea()) return jumps;
        if (!terrain.suspensionBridgeheadAllowed(bank.x(), bank.z(), dirX, dirZ)) return jumps;
        int startPathY = bank.surfaceY() + 1;
        for (int distance = MIN_SUSPENSION_SPAN; distance <= MAX_SUSPENSION_SPAN; distance++) {
            int tx = bank.x() + dirX * distance;
            int tz = bank.z() + dirZ * distance;
            if (tx < minX || tx > maxX || tz < minZ || tz > maxZ) break;
            Cell landing = terrain.sample(tx, tz);
            if (!landing.loaded() || landing.protectedArea()) break;
            if (landing.water()) continue;
            int endPathY = landing.surfaceY() + 1;
            int diff = endPathY - startPathY;
            if (Math.abs(diff) > distance) continue;
            boolean valid = true;
            boolean gap = false;
            int previousPathY = startPathY;
            List<BridgePart> parts = new ArrayList<>();
            for (int t = 1; t < distance; t++) {
                int px = bank.x() + dirX * t;
                int pz = bank.z() + dirZ * t;
                Cell middle = terrain.sample(px, pz);
                if (!middle.loaded() || middle.protectedArea()) {
                    valid = false;
                    break;
                }
                int pathY = startPathY + (int) Math.round((double) diff * t / distance);
                if (pathY <= middle.surfaceY()) {
                    valid = false;
                    break;
                }
                if (middle.water() || middle.surfaceY() <= pathY - 2) gap = true;
                int slopePercent = Math.abs(pathY - previousPathY) * 100;
                if (slopePercent > 100) {
                    valid = false;
                    break;
                }
                parts.add(new BridgePart(px, pz, pathY - 1, middle.waterDepth(), slopePercent));
                previousPathY = pathY;
            }
            if (!valid) {
                if (!gap) break;
                continue;
            }
            if (!gap) continue;
            if (!terrain.suspensionBridgeheadAllowed(tx, tz, -dirX, -dirZ)) continue;
            int landingSlope = Math.abs(endPathY - previousPathY) * 100;
            if (landingSlope > 100) continue;
            Action landingAction = endPathY > previousPathY ? Action.RAMP_UP
                    : endPathY < previousPathY ? Action.RAMP_DOWN : Action.FLAT;
            double cost = BRIDGE_COST * SUSPENSION_COST_FACTOR * distance + Math.abs(diff) * 1.5 + 10.0;
            Move move = new Move(Action.BRIDGE_SUSPENSION, 0, landingSlope, cost, landing.surfaceY(),
                    List.copyOf(parts), landingAction);
            jumps.add(new SuspensionJump(tx, tz, move));
        }
        return jumps;
    }

    private static Move evaluateMove(Cell from, Cell to) {
        int delta = to.surfaceY() - from.surfaceY();
        if (Math.abs(delta) > MAX_GRADIENT_RISE) {
            return null;
        }
        int slopePercent = Math.abs(delta) * 100;
        if (to.water()) {
            Action action = to.waterDepth() > BRIDGE_DEPTH_THRESHOLD
                    ? Action.BRIDGE_DEEP_WATER : Action.FILL_SHALLOW_WATER;
            double cost = 1.0 + Math.abs(delta) * 3.0
                    + (action == Action.BRIDGE_DEEP_WATER ? BRIDGE_COST : FILL_COST);
            return new Move(action, to.waterDepth(), slopePercent, cost, to.surfaceY());
        }
        Action action = delta > 0 ? Action.RAMP_UP : delta < 0 ? Action.RAMP_DOWN : Action.FLAT;
        double cost = 1.0 + Math.abs(delta) * 3.0 + (action == Action.FLAT ? 0.0 : RAMP_COST);
        return new Move(action, 0, slopePercent, cost, to.surfaceY());
    }

    private static boolean isDirectPath(Terrain terrain, Cell start, Cell end) {
        int dx = end.x() - start.x();
        int dz = end.z() - start.z();
        int steps = Math.max(Math.abs(dx), Math.abs(dz));
        if (steps <= 0 || (dx != 0 && dz != 0)) {
            return false;
        }
        Cell previous = start;
        for (int i = 1; i <= steps; i++) {
            int x = start.x() + (dx == 0 ? 0 : Integer.signum(dx) * i);
            int z = start.z() + (dz == 0 ? 0 : Integer.signum(dz) * i);
            Cell cell = terrain.sample(x, z);
            if (!cell.loaded() || cell.protectedArea() || evaluateMove(previous, cell) == null) {
                return false;
            }
            previous = cell;
        }
        return true;
    }

    private static List<DirectRejection> assessDirect(Terrain terrain, Cell start, Cell end) {
        List<DirectRejection> rejections = new ArrayList<>();
        int dx = end.x() - start.x();
        int dz = end.z() - start.z();
        int steps = Math.max(Math.abs(dx), Math.abs(dz));
        if (steps == 0) {
            return rejections;
        }
        Cell previous = start;
        for (int i = 1; i <= steps; i++) {
            int x = start.x() + (dx == 0 ? 0 : (int) Math.round((double) dx * i / steps));
            int z = start.z() + (dz == 0 ? 0 : (int) Math.round((double) dz * i / steps));
            Cell cell = terrain.sample(x, z);
            if (!cell.loaded()) {
                rejections.add(new DirectRejection(x, z, "unloaded chunk on direct corridor"));
                break;
            }
            if (cell.protectedArea()) {
                rejections.add(new DirectRejection(x, z, "protected terrain on direct corridor"));
                break;
            }
            Move move = evaluateMove(previous, cell);
            if (move == null) {
                int delta = cell.surfaceY() - previous.surfaceY();
                rejections.add(new DirectRejection(x, z, "gradient exceeds 45 degrees (deltaY=" + delta
                        + ", slopePercent=" + Math.abs(delta) * 100 + "); detour required"));
                break;
            }
            previous = cell;
            if (Math.abs(x - end.x()) <= 1 && Math.abs(z - end.z()) <= 1) {
                break;
            }
        }
        return rejections;
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private record Node(
            long key,
            int x,
            int z,
            double cost,
            int steps,
            Node previous,
            Move move) {
        int cellY() {
            return previous == null ? 0 : previous.cellYForMove(move);
        }

        int cellYForMove(Move move) {
            return move == null ? 0 : move.destinationY();
        }
    }
}
