// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.protection.SuperbWarfareExplosionProtection;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.TerritoryPlan;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Runtime GameTests for Superb Warfare custom-explosion and direct block protection. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class SuperbWarfareExplosionGameTests {
    private SuperbWarfareExplosionGameTests() {
    }

    private static TerritoryPlan plan(UUID id, Level level, BlockPos center, int minX, int minZ, int maxX, int maxZ) {
        return new TerritoryPlan(id, level.dimension().location().toString(), center, minX, minZ, maxX, maxZ,
                List.of(new TerritoryPlan.Vertex(minX, minZ), new TerritoryPlan.Vertex(maxX, minZ),
                        new TerritoryPlan.Vertex(maxX, maxZ), new TerritoryPlan.Vertex(minX, maxZ)),
                60, 70, 64, 100, 10, 0, 0, 0, 30, 30, "", "", 0, 0, 0, true, "test claim", 1L);
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, ServerLevel level,
                                               BlockPos center) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", level.dimension(), center, SettlementStage.TOWN, 1, 1L);
        data.add(record);
        return record;
    }

    private static Container chestWithDiamonds(GameTestHelper helper, BlockPos rel) {
        helper.setBlock(rel, Blocks.CHEST);
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(rel));
        container.setItem(0, new ItemStack(Items.DIAMOND, 3));
        container.setChanged();
        return container;
    }

    private static void invokeCustomExplosion(ServerLevel level, double x, double y, double z, float radius)
            throws Exception {
        Class<?> clazz = Class.forName("com.atsuishio.superbwarfare.tools.CustomExplosion");
        Constructor<?> constructor = clazz.getConstructor(Level.class, net.minecraft.world.entity.Entity.class,
                net.minecraft.world.damagesource.DamageSource.class,
                net.minecraft.world.level.ExplosionDamageCalculator.class, float.class,
                double.class, double.class, double.class, float.class, Explosion.BlockInteraction.class);
        Object explosion = constructor.newInstance(level, null, null, null, 200.0f, x, y, z, radius,
                Explosion.BlockInteraction.DESTROY);
        Method explode = clazz.getMethod("explode");
        explode.invoke(explosion);
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void superbWarfareCustomExplosionRespectsClaimPerBlock(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        BlockPos centerAbs = helper.absolutePos(new BlockPos(4, 3, 4));
        SettlementRecord town = settlement(data, "GT_SW_Explosion", level, centerAbs);
        data.putTerritoryPlan(plan(town.id(), level, centerAbs, centerAbs.getX() - 3, centerAbs.getZ() - 3,
                centerAbs.getX(), centerAbs.getZ() + 3));
        BlockPos protectedStone = helper.absolutePos(new BlockPos(2, 3, 4));
        BlockPos protectedWater = helper.absolutePos(new BlockPos(2, 4, 4));
        BlockPos protectedChest = helper.absolutePos(new BlockPos(3, 3, 4));
        BlockPos outsideStone = helper.absolutePos(new BlockPos(6, 3, 4));
        helper.setBlock(new BlockPos(2, 3, 4), Blocks.STONE);
        helper.setBlock(new BlockPos(2, 4, 4), Blocks.WATER);
        Container chest = chestWithDiamonds(helper, new BlockPos(3, 3, 4));
        helper.setBlock(new BlockPos(6, 3, 4), Blocks.STONE);
        try {
            invokeCustomExplosion(level, centerAbs.getX() + 0.5, centerAbs.getY() + 0.5,
                    centerAbs.getZ() + 0.5, 10.0f);
            if (!level.getBlockState(protectedStone).is(Blocks.STONE)) {
                helper.fail("protected stone was modified by Superb Warfare CustomExplosion");
                return;
            }
            if (!level.getBlockState(protectedWater).is(Blocks.WATER)) {
                helper.fail("protected fluid was modified by Superb Warfare CustomExplosion");
                return;
            }
            if (!level.getBlockState(protectedChest).is(Blocks.CHEST)) {
                helper.fail("protected chest block entity was destroyed by Superb Warfare CustomExplosion");
                return;
            }
            if (chest.getItem(0).getCount() != 3 || !chest.getItem(0).is(Items.DIAMOND)) {
                helper.fail("protected chest inventory was modified by Superb Warfare CustomExplosion");
                return;
            }
            if (level.getBlockState(outsideStone).is(Blocks.STONE)) {
                helper.fail("unprotected stone was not destroyed; per-block filtering is not functioning");
                return;
            }
            if (SuperbWarfareExplosionProtection.status() != SuperbWarfareExplosionProtection.Status.ACTIVE) {
                helper.fail("Superb Warfare explosion protection bridge is not active: "
                        + SuperbWarfareExplosionProtection.statusLine());
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(town.id());
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void vanillaExplosionAndDirectDestroyRespectClaim(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        BlockPos centerAbs = helper.absolutePos(new BlockPos(4, 3, 4));
        SettlementRecord town = settlement(data, "GT_Vanilla_Explosion", level, centerAbs);
        data.putTerritoryPlan(plan(town.id(), level, centerAbs, centerAbs.getX() - 3, centerAbs.getZ() - 3,
                centerAbs.getX(), centerAbs.getZ() + 3));
        BlockPos protectedStone = helper.absolutePos(new BlockPos(2, 3, 4));
        BlockPos protectedChest = helper.absolutePos(new BlockPos(3, 3, 4));
        BlockPos outsideStone = helper.absolutePos(new BlockPos(6, 3, 4));
        helper.setBlock(new BlockPos(2, 3, 4), Blocks.STONE);
        Container chest = chestWithDiamonds(helper, new BlockPos(3, 3, 4));
        helper.setBlock(new BlockPos(6, 3, 4), Blocks.STONE);
        try {
            if (level.destroyBlock(protectedStone, true)) {
                helper.fail("direct Level.destroyBlock modified a protected block");
                return;
            }
            if (!level.destroyBlock(outsideStone, true)) {
                helper.fail("direct Level.destroyBlock failed outside protected claims");
                return;
            }
            helper.setBlock(new BlockPos(6, 3, 4), Blocks.STONE);
            level.explode(null, centerAbs.getX() + 0.5, centerAbs.getY() + 0.5,
                    centerAbs.getZ() + 0.5, 3.5f, Level.ExplosionInteraction.TNT);
            if (!level.getBlockState(protectedStone).is(Blocks.STONE)) {
                helper.fail("vanilla explosion modified protected stone");
                return;
            }
            if (!level.getBlockState(protectedChest).is(Blocks.CHEST)
                    || chest.getItem(0).getCount() != 3 || !chest.getItem(0).is(Items.DIAMOND)) {
                helper.fail("vanilla explosion modified protected chest inventory");
                return;
            }
            if (level.getBlockState(outsideStone).is(Blocks.STONE)) {
                helper.fail("vanilla explosion did not destroy unprotected stone");
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(town.id());
            } catch (Exception ignored) {
            }
        }
    }
}
