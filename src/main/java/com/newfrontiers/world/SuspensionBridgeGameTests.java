// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.bridge.BridgeAssetDefinition;
import com.newfrontiers.bridge.BridgeAssetRegistry;
import com.newfrontiers.bridge.SuspensionBridgePlanner;
import com.newfrontiers.dailylife.DailyLifeService;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTest building a real suspension bridge and walking an NPC across it. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class SuspensionBridgeGameTests {
    private SuspensionBridgeGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 300, required = true)
    public static void suspensionBridgeBuildsAndNpcNavigatesAcross(GameTestHelper helper) throws Exception {
        BridgeAssetDefinition asset = BridgeAssetRegistry.current()
                .get("newfrontiers:suspension_timber").orElseThrow();
        ServerLevel level = helper.getLevel();
        int bankStartX = 4;
        int bankEndX = 10;
        int centerZ = 8;
        int pathY = 1;
        int groundY = 0;
        SuspensionBridgePlanner.Terrain terrain = (x, z) -> {
            int off = z - centerZ;
            if (x == bankStartX || x == bankEndX) {
                if (off >= -3 && off <= 3) {
                    return new SuspensionBridgePlanner.Column(x, z, true, groundY, 0, 0, false);
                }
            }
            if (x > bankStartX && x < bankEndX && off >= -3 && off <= 3) {
                return new SuspensionBridgePlanner.Column(x, z, true, -8, 0, 0, false);
            }
            return SuspensionBridgePlanner.Column.unloaded(x, z);
        };
        List<Integer> deckYs = List.of(pathY, pathY, pathY, pathY, pathY);
        List<SuspensionBridgePlanner.Point> deckPoints = new java.util.ArrayList<>();
        for (int x = bankStartX + 1; x < bankEndX; x++) {
            deckPoints.add(new SuspensionBridgePlanner.Point(x, pathY, centerZ));
        }
        SuspensionBridgePlanner.SpanPlan plan = SuspensionBridgePlanner.plan(asset,
                new SuspensionBridgePlanner.Point(bankStartX, pathY, centerZ),
                new SuspensionBridgePlanner.Point(bankEndX, pathY, centerZ), deckPoints, terrain);
        if (!plan.valid() || plan.bridgeheads() != 2) {
            helper.fail("suspension bridge plan invalid: " + plan.reason());
            return;
        }
        // Solid bridgehead ground/approaches and floor blocks under both bridgehead footprints.
        for (int x : new int[] {3, 4, 10, 11}) {
            for (int z = centerZ - 3; z <= centerZ + 3; z++) {
                helper.setBlock(new BlockPos(x, groundY, z), Blocks.STONE);
            }
        }
        for (int x = 3; x <= 11; x++) {
            helper.setBlock(new BlockPos(x, pathY, centerZ), Blocks.DIRT_PATH);
        }
        for (SuspensionBridgePlanner.Operation op : plan.operations()) {
            BlockPos rel = new BlockPos(op.x(), op.y(), op.z());
            BlockState state = BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK),
                    op.blockState(), false).blockState();
            helper.setBlock(rel, state);
        }
        BlockPos relTower = new BlockPos(bankStartX, pathY, centerZ - (asset.deckWidth() / 2 + 1));
        if (!helper.getBlockState(relTower).is(Blocks.STRIPPED_SPRUCE_LOG)) {
            helper.fail("start bridgehead tower block missing at " + relTower);
            return;
        }
        BlockPos relEndTower = new BlockPos(bankEndX, pathY, centerZ + (asset.deckWidth() / 2 + 1));
        if (!helper.getBlockState(relEndTower).is(Blocks.STRIPPED_SPRUCE_LOG)) {
            helper.fail("end bridgehead tower block missing at " + relEndTower);
            return;
        }
        if (!helper.getBlockState(new BlockPos(bankStartX, pathY, centerZ - 3)).is(Blocks.STONE_BRICKS)) {
            helper.fail("start anchor buttress missing");
            return;
        }
        BlockPos startRel = new BlockPos(3, pathY + 1, centerZ);
        BlockPos targetRel = new BlockPos(11, pathY + 1, centerZ);
        NpcService npcService = NpcService.current().orElseThrow();
        var data = DailyLifeService.current().orElseThrow().data();
        UUID townId = UUID.randomUUID();
        SettlementRecord town = new SettlementRecord(townId, "GT_BridgeWalkers",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                helper.absolutePos(new BlockPos(4, pathY, centerZ)), SettlementStage.CAMP, 1, 0L);
        data.add(town);
        BlockPos startAbs = helper.absolutePos(startRel);
        NpcRecord record = npcService.create(townId, "GT_BridgeWalker", level, startAbs, 1L);
        NpcService.ActionResult spawned = npcService.spawn(level.getServer(), record.id());
        if (!spawned.success()) {
            helper.fail("could not spawn NPC: " + spawned.message());
            return;
        }
        NpcEntity npc = (NpcEntity) level.getEntity(data.npc(record.id()).orElseThrow().entityUuid());
        if (npc == null) {
            helper.fail("could not create NPC entity");
            return;
        }
        BlockPos targetAbs = helper.absolutePos(targetRel);
        helper.runAfterDelay(2, () -> startCrossing(helper, npc.getUUID(), targetAbs, record.id(), townId, 0, 0));
    }

    private static void startCrossing(GameTestHelper helper, java.util.UUID npcUuid, BlockPos targetAbs,
                                      UUID npcRecordId, UUID townId, int attempt, int replans) {
        Entity entity = helper.getLevel().getEntity(npcUuid);
        if (!(entity instanceof NpcEntity npc)) {
            helper.fail("NPC entity missing before crossing");
            return;
        }
        var path = npc.getNavigation().createPath(targetAbs, 1);
        if (path == null || !npc.getNavigation().moveTo(path, 1.0D)) {
            helper.fail("NPC could not path onto suspension bridge from " + npc.blockPosition());
            return;
        }
        helper.runAfterDelay(5, () -> pollCrossing(helper, npcUuid, targetAbs, npcRecordId, townId,
                attempt + 1, replans));
    }

    private static void pollCrossing(GameTestHelper helper, java.util.UUID npcUuid, BlockPos targetAbs,
                                     UUID npcRecordId, UUID townId, int attempt, int replans) {
        if (attempt > 40) {
            helper.fail("NPC did not complete suspension bridge crossing in bounds");
            return;
        }
        Entity entity = helper.getLevel().getEntity(npcUuid);
        if (!(entity instanceof NpcEntity npc)) {
            helper.fail("NPC entity missing during crossing");
            return;
        }
        double dx = npc.getX() - (targetAbs.getX() + 0.5);
        double dz = npc.getZ() - (targetAbs.getZ() + 0.5);
        if (dx * dx + dz * dz <= 2.25D && Math.abs(npc.getY() - targetAbs.getY()) <= 1.5D) {
            npc.discard();
            try {
                NpcService service = NpcService.current().orElseThrow();
                DailyLifeService.current().orElseThrow().data().removeNpc(npcRecordId);
                DailyLifeService.current().orElseThrow().data().remove(townId);
            } catch (Exception ignored) {
            }
            helper.succeed();
            return;
        }
        if (npc.getNavigation().isDone()) {
            if (replans < 3) {
                helper.runAfterDelay(3, () -> startCrossing(helper, npcUuid, targetAbs, npcRecordId, townId,
                        attempt, replans + 1));
            } else {
                helper.fail("NPC pathfinding stalled across suspension bridge at " + npc.blockPosition());
            }
            return;
        }
        helper.runAfterDelay(5, () -> pollCrossing(helper, npcUuid, targetAbs, npcRecordId, townId,
                attempt + 1, replans));
    }
}
