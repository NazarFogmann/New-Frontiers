// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Required GameTest: genuine Create 90-degree Bezier track between two straight tracks. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayCurveGameTests {
    private RailwayCurveGameTests() {
    }

    @GameTest(template = "railway_platform", timeoutTicks = 300, required = true)
    public static void placesRealCurvedTrackAndConnectsStraights(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try {
            Class<?> trackShape = Class.forName(
                    "com.simibubi.create.content.trains.track.TrackShape");
            Class<?> trackBlock = Class.forName("com.simibubi.create.content.trains.track.TrackBlock");
            Object xo = Enum.valueOf((Class) trackShape, "XO");
            Object zo = Enum.valueOf((Class) trackShape, "ZO");
            var shapeProperty = (net.minecraft.world.level.block.state.properties.EnumProperty<?>)
                    trackBlock.getField("SHAPE").get(null);
            var track = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:track"));
            BlockState startState = track.defaultBlockState().setValue(
                    (net.minecraft.world.level.block.state.properties.EnumProperty) shapeProperty,
                    (Comparable) xo);
            BlockState endState = track.defaultBlockState().setValue(
                    (net.minecraft.world.level.block.state.properties.EnumProperty) shapeProperty,
                    (Comparable) zo);
            for (int x = 0; x <= 8; x++) {
                helper.setBlock(new BlockPos(x, 2, 0), startState);
            }
            for (int z = 8; z <= 15; z++) {
                helper.setBlock(new BlockPos(0, 2, z), endState);
            }
            CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
            boolean placed = adapter.placeCurve(level.dimension(),
                    helper.absolutePos(new BlockPos(8, 2, 0)),
                    helper.absolutePos(new BlockPos(0, 2, 8)),
                    new Vec3(-1, 0, 0), new Vec3(0, 0, -1));
            if (!placed) {
                helper.fail("Create rejected the real curved connection");
                return;
            }
            helper.runAfterDelay(5, () -> {
                boolean start = adapter.trackGraphAt(level.dimension(),
                        helper.absolutePos(new BlockPos(0, 2, 0)));
                boolean end = adapter.trackGraphAt(level.dimension(),
                        helper.absolutePos(new BlockPos(0, 2, 15)));
                boolean corner = adapter.trackGraphAt(level.dimension(),
                        helper.absolutePos(new BlockPos(4, 2, 4)));
                int curveBlocks = 0;
                for (int x = 1; x <= 7; x++) {
                    for (int z = 1; z <= 7; z++) {
                        if (level.getBlockState(helper.absolutePos(new BlockPos(x, 2, z)))
                                .is(track)) {
                            curveBlocks++;
                        }
                    }
                }
                boolean connected = false;
                try {
                    BlockPos startAbs = helper.absolutePos(new BlockPos(8, 2, 0));
                    BlockPos endAbs = helper.absolutePos(new BlockPos(0, 2, 8));
                    Object startEntity = level.getBlockEntity(startAbs);
                    Object endEntity = level.getBlockEntity(endAbs);
                    Object startConnections = startEntity.getClass().getMethod("getConnections")
                            .invoke(startEntity);
                    Object endConnections = endEntity.getClass().getMethod("getConnections")
                            .invoke(endEntity);
                    connected = startConnections instanceof java.util.Map<?, ?> map
                            && map.containsKey(endAbs)
                            && endConnections instanceof java.util.Map<?, ?> map2
                            && map2.containsKey(startAbs);
                } catch (ReflectiveOperationException e) {
                    helper.fail("could not inspect Create curve connections: " + e);
                    return;
                }
                NewFrontiers.LOGGER.info(
                        "CURVE TEST: start={} end={} corner={} curveBlocks={} connected={}",
                        start, end, corner, curveBlocks, connected);
                if (!start || !end || !corner || !connected) {
                    helper.fail("Create curve was not recognized as a connected track graph");
                    return;
                }
                helper.succeed();
            });
        } catch (ReflectiveOperationException e) {
            helper.fail("curve test reflection failed: " + e);
        }
    }
}
