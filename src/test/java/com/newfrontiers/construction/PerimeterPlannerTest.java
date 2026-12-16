// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;

class PerimeterPlannerTest {
    private static final BlockPos CENTER = new BlockPos(0, 64, 0);

    private static PerimeterPlanner.Plan plan(PerimeterPlanner.WorldProbe probe, PerimeterPlanner.Options options,
            PerimeterPlanner.Footprint... footprints) {
        return PerimeterPlanner.plan(CENTER, List.of(footprints), options, probe);
    }

    private static PerimeterPlanner.WorldProbe flat() {
        return new PerimeterPlanner.WorldProbe() {
            @Override
            public PerimeterPlanner.Inspection inspect(int centerX, int centerZ) {
                return new PerimeterPlanner.Inspection(true, 65, 64, 64, false, "");
            }

            @Override
            public PerimeterPlanner.Safety validate(BlockPos origin, Vec3i rotatedSize, String layout, int rotation) {
                return PerimeterPlanner.Safety.ok();
            }
        };
    }

    @Test
    void boundaryFollowsActualBuildingUnionShapeAtRoughly20BlockOffset() {
        PerimeterPlanner.Footprint west = new PerimeterPlanner.Footprint(-30, -12, -10, 10);
        PerimeterPlanner.Footprint east = new PerimeterPlanner.Footprint(14, 34, -26, 2);
        PerimeterPlanner.Plan plan = plan(flat(), new PerimeterPlanner.Options(20, "earthwork", List.of(), List.of(), true),
                west, east);
        assertFalse(plan.segments().isEmpty());
        assertEquals(0, plan.deferredCount());
        // Grid-quantised 20-block margin with 9-block modules yields 11..20 offset from a footprint.
        for (PerimeterPlanner.Segment segment : plan.segments()) {
            assertTrue(segment.distanceToFootprint() >= 11 && segment.distanceToFootprint() <= 20,
                    "unexpected offset " + segment.distanceToFootprint() + " at " + segment.origin());
        }
        // Not a rectangle centered on the settlement: varying distances and both lobes represented.
        Set<Integer> shapes = plan.segments().stream().map(s -> s.centerX() < 0 ? 0 : 1)
                .collect(Collectors.toSet());
        assertEquals(Set.of(0, 1), shapes);
        Set<String> layouts = plan.segments().stream().map(PerimeterPlanner.Segment::layout)
                .collect(Collectors.toSet());
        assertTrue(layouts.contains("straight"));
        assertTrue(layouts.contains("corner"));
        assertTrue(layouts.contains("pedestrian_gate"), "auto pedestrian gate must be placed");
        long distinctDistances = plan.segments().stream().map(PerimeterPlanner.Segment::distanceToFootprint)
                .distinct().count();
        assertTrue(distinctDistances >= 2, "shape-following boundary must not have one constant radius");
    }

    @Test
    void generatesGateRailwayPassageTerrainTransitionAndTowerOverrides() {
        PerimeterPlanner.Footprint footprint = new PerimeterPlanner.Footprint(-20, 20, -20, 20);
        PerimeterPlanner.WorldProbe probe = new PerimeterPlanner.WorldProbe() {
            @Override
            public PerimeterPlanner.Inspection inspect(int centerX, int centerZ) {
                boolean rail = centerZ < -30;
                int variation = (centerX > 30 || centerZ > 30) ? 3 : 0;
                return new PerimeterPlanner.Inspection(true, 65, 64, 64 + variation, rail, "");
            }

            @Override
            public PerimeterPlanner.Safety validate(BlockPos origin, Vec3i rotatedSize, String layout, int rotation) {
                return PerimeterPlanner.Safety.ok();
            }
        };
        PerimeterPlanner.Plan plan = plan(probe, new PerimeterPlanner.Options(25, "stone",
                        List.of(new BlockPos(50, 0, 0)), List.of(new BlockPos(-50, 0, 0)), false),
                footprint);
        Set<String> layouts = plan.segments().stream().map(PerimeterPlanner.Segment::layout)
                .collect(Collectors.toSet());
        assertTrue(layouts.contains("pedestrian_gate"), layouts.toString());
        assertTrue(layouts.contains("railway_passage"), layouts.toString());
        assertTrue(layouts.contains("terrain_transition"), layouts.toString());
        assertTrue(layouts.contains("tower"), layouts.toString());
        assertTrue(layouts.contains("corner"), layouts.toString());
        assertTrue(layouts.contains("straight"), layouts.toString());
    }

    @Test
    void unloadedAndUnsafeSegmentsAreDeferredWithoutInventingPlacement() {
        PerimeterPlanner.Footprint footprint = new PerimeterPlanner.Footprint(-8, 8, -8, 8);
        PerimeterPlanner.WorldProbe probe = new PerimeterPlanner.WorldProbe() {
            @Override
            public PerimeterPlanner.Inspection inspect(int centerX, int centerZ) {
                if (centerX > 20) {
                    return new PerimeterPlanner.Inspection(false, 0, 0, 0, false, "chunk unloaded");
                }
                return new PerimeterPlanner.Inspection(true, 65, 64, 64, false, "");
            }

            @Override
            public PerimeterPlanner.Safety validate(BlockPos origin, Vec3i rotatedSize, String layout, int rotation) {
                if (origin.getZ() < -20) {
                    return PerimeterPlanner.Safety.unsafe("foreign solid/structure");
                }
                return PerimeterPlanner.Safety.ok();
            }
        };
        PerimeterPlanner.Plan plan = plan(probe, PerimeterPlanner.Options.defaults("earthwork"), footprint);
        assertTrue(plan.plannedCount() > 0);
        assertTrue(plan.deferredCount() > 0);
        for (PerimeterPlanner.Segment segment : plan.deferred()) {
            assertTrue(segment.reason().contains("chunk") || segment.reason().contains("foreign")
                    || segment.reason().contains("unsafe"), segment.reason());
        }
        assertTrue(plan.deferred().stream().anyMatch(s -> s.reason().contains("chunk_unloaded")));
        assertTrue(plan.deferred().stream().anyMatch(s -> s.reason().contains("foreign solid")));
    }

    @Test
    void emptyFootprintsProduceNoSpeculativePerimeter() {
        PerimeterPlanner.Plan plan = plan(flat(), PerimeterPlanner.Options.defaults("stone"));
        assertTrue(plan.segments().isEmpty());
        assertEquals(0, plan.plannedCount());
    }
}
