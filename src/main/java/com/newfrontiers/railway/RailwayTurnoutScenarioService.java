// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.settlement.SettlementDataException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Stage 1 experiment: can one Create turnout block own two Bezier connections?
 *
 * <p>Builds a vertical stem into a single junction block {@code J1}, then places two shallow curves
 * from {@code J1} to two separate stubs. The runtime report records how many Bezier connections the
 * junction block entity actually stores and what degree the resulting Create node has.</p>
 */
public final class RailwayTurnoutScenarioService {
    private static final int X_OFFSET = 16;
    private static final int Z_OFFSET = 96;
    private static final int STEM = 6;
    private static final int SPLAY = 8;

    private static volatile String lastReport;

    private RailwayTurnoutScenarioService() {
    }

    public static String prepare(MinecraftServer server, RailwayService railway)
            throws SettlementDataException {
        ServerLevel level = server.overworld();
        BlockPos spawn = level.getSharedSpawnPos();
        int x = spawn.getX() + X_OFFSET;
        int z = spawn.getZ() + Z_OFFSET;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.isLoaded(base.offset(0, 0, -STEM))
                || !level.isLoaded(base.offset(SPLAY, 0, SPLAY))
                || !level.isLoaded(base.offset(-SPLAY, 0, SPLAY))) {
            throw new SettlementDataException("turnout scenario chunks are not loaded");
        }

        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState zTrack = state(level, "create:track[shape=zo,waterlogged=false]");
        BlockState xTrack = state(level, "create:track[shape=xo,waterlogged=false]");

        // Stem: single track running north into J1.
        for (int dz = -STEM; dz <= 0; dz++) {
            place(level, base.offset(0, 0, dz), zTrack, stone, air);
        }
        // East stub: the east curve lands here and continues east.
        for (int dx = SPLAY; dx <= SPLAY + 4; dx++) {
            place(level, base.offset(dx, 0, SPLAY), xTrack, stone, air);
        }
        // West stub.
        for (int dx = -SPLAY - 4; dx <= -SPLAY; dx++) {
            place(level, base.offset(dx, 0, SPLAY), xTrack, stone, air);
        }

        CreateRailwayAdapter adapter = railway.adapter();
        boolean east = adapter.placeCurve(level.dimension(), base, base.offset(SPLAY, 0, SPLAY),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(1, 0, 0));
        boolean west = adapter.placeCurve(level.dimension(), base, base.offset(-SPLAY, 0, SPLAY),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(-1, 0, 0));

        int connections = adapter.curveConnectionCount(level.dimension(), base);
        String report = "turnout base=" + base.toShortString()
                + " eastPlaced=" + east + " westPlaced=" + west
                + " j1BezierConnections=" + connections;
        lastReport = report;
        NewFrontiers.LOGGER.info("TURNOUT SCENARIO: {}", report);
        return report;
    }

    public static String describe() {
        String report = lastReport;
        return report == null ? "no turnout scenario" : report;
    }

    private static void place(ServerLevel level, BlockPos rail, BlockState track, BlockState stone,
            BlockState air) {
        for (int dy = 1; dy <= 4; dy++) {
            level.setBlockAndUpdate(rail.above(dy), air);
        }
        for (int depth = 0; depth <= 7; depth++) {
            level.setBlockAndUpdate(rail.below(depth), stone);
        }
        level.setBlockAndUpdate(rail, track);
    }

    private static BlockState state(ServerLevel level, String value) {
        try {
            return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), value, false)
                    .blockState();
        } catch (CommandSyntaxException | RuntimeException e) {
            throw new IllegalStateException("cannot parse " + value, e);
        }
    }
}

