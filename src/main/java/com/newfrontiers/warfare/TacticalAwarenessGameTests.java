// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-authoritative visual detection and line-of-sight GameTests. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class TacticalAwarenessGameTests {
    private TacticalAwarenessGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 40, required = true)
    public static void visualDetectionRespectsWallsOpeningsAndRadius(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(8, 3, 8));
        for (int dx = -1; dx <= 12; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlockAndUpdate(base.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        NpcEntity observer = NpcRegistry.NPC.get().create(level);
        ArmorStand target = net.minecraft.world.entity.EntityType.ARMOR_STAND.create(level);
        if (observer == null || target == null) {
            helper.fail("could not create visibility test entities");
            return;
        }
        observer.moveTo(base.getX() + 0.5, base.getY(), base.getZ() + 0.5, 0F, 0F);
        target.moveTo(base.getX() + 10.5, base.getY(), base.getZ() + 0.5, 0F, 0F);
        if (!FactionWarfareService.withinDetectionRadiusAndVisible(observer, target, 50.0)) {
            helper.fail("visible target within 50 blocks was not detected");
            return;
        }
        // Solid wall at target torso/head height blocks detection completely.
        level.setBlockAndUpdate(base.offset(5, 0, 0), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(base.offset(5, 1, 0), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(base.offset(5, 2, 0), Blocks.STONE.defaultBlockState());
        if (FactionWarfareService.withinDetectionRadiusAndVisible(observer, target, 50.0)) {
            helper.fail("target behind solid wall was detected");
            return;
        }
        // Removing torso block but leaving head-level opening leaves target head visible.
        level.setBlockAndUpdate(base.offset(5, 1, 0), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(base.offset(5, 2, 0), Blocks.AIR.defaultBlockState());
        if (!FactionWarfareService.withinDetectionRadiusAndVisible(observer, target, 50.0)) {
            helper.fail("target visible through opening was not detected");
            return;
        }
        // Detection radius is 50 blocks, independent of weapon range.
        target.moveTo(base.getX() + 49.5, base.getY(), base.getZ() + 0.5, 0F, 0F);
        level.getChunkAt(target.blockPosition()); // GameTest harness chunk preparation only
        target.moveTo(base.getX() + 50.5, base.getY(), base.getZ() + 0.5, 0F, 0F);
        if (FactionWarfareService.withinDetectionRadiusAndVisible(observer, target, 50.0)) {
            helper.fail("target beyond 50-block detection radius was detected");
            return;
        }
        target.moveTo(base.getX() + 49.5, base.getY(), base.getZ() + 0.5, 0F, 0F);
        if (!FactionWarfareService.withinDetectionRadiusAndVisible(observer, target, 50.0)) {
            helper.fail("target at 49.5 blocks was not detected");
            return;
        }
        helper.succeed();
    }
}
