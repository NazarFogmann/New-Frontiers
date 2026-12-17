// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyLifeService;
import com.newfrontiers.dailylife.DailyScheduleRecord;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTests for Generation 2.7 worksite assignment, bed reservations and sleep fallback. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class DailyLifeGameTests {
    private DailyLifeGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 100, required = true)
    public static void dailyLifeWorksiteBedSleepAndDestroyedBedFallback(GameTestHelper helper) throws Exception {
        DailyLifeService service = DailyLifeService.current().orElseThrow();
        NewFrontiersWorldData data = service.data();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        long oldDayTime = level.getDayTime();
        UUID townId = UUID.randomUUID();
        UUID buildingId = null;
        UUID npcId = null;
        NpcEntity entity = null;
        BlockPos base = helper.absolutePos(new BlockPos(2, 2, 2));
        int baseX = base.getX();
        int baseY = base.getY();
        int baseZ = base.getZ();
        try {
            for (int x = -2; x <= 14; x++) {
                for (int z = -2; z <= 12; z++) {
                    level.setBlockAndUpdate(new BlockPos(baseX + x, baseY, baseZ + z),
                            Blocks.STONE.defaultBlockState());
                    for (int y = 1; y <= 8; y++) {
                        level.setBlockAndUpdate(new BlockPos(baseX + x, baseY + y, baseZ + z),
                                Blocks.AIR.defaultBlockState());
                    }
                }
            }
            SettlementRecord town = new SettlementRecord(townId, "GT_DailyLife", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", level.dimension(), new BlockPos(baseX, baseY, baseZ),
                    SettlementStage.CAMP, 1, 0L);
            data.add(town);
            buildingId = UUID.randomUUID();
            data.addBuilding(new com.newfrontiers.construction.BuildingInstance(buildingId, townId,
                    ResourceLocation.parse("newfrontiers:market_stall"), level.dimension(),
                    new BlockPos(baseX, baseY, baseZ), 1L));
            BlockPos home = new BlockPos(baseX + 6, baseY + 1, baseZ + 3);
            NpcRecord created = npcService.create(townId, "GT_DailyWorker", level, home, 1L);
            npcId = created.id();
            NpcService.ActionResult spawned = npcService.spawn(level.getServer(), npcId);
            if (!spawned.success()) {
                helper.fail("NPC spawn failed: " + spawned.message());
                return;
            }
            NpcRecord record = data.npc(npcId).orElseThrow();
            if (!(level.getEntity(record.entityUuid()) instanceof NpcEntity loaded)) {
                helper.fail("spawned NPC entity missing");
                return;
            }
            entity = loaded;

            level.setDayTime(1000L);
            service.reconcilePass();
            DailyScheduleRecord work = data.dailySchedule(npcId).orElse(null);
            if (work == null || !buildingId.equals(work.worksiteId()) || work.worksitePos() == null
                    || work.activity() == DailyActivity.WORK_UNAVAILABLE) {
                helper.fail("daytime work assignment failed: " + work);
                return;
            }

            BlockPos head = new BlockPos(baseX + 9, baseY + 1, baseZ + 4);
            BlockPos foot = head.south();
            level.setBlockAndUpdate(head, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.PART, BedPart.HEAD).setValue(BedBlock.FACING, Direction.NORTH));
            level.setBlockAndUpdate(foot, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.PART, BedPart.FOOT).setValue(BedBlock.FACING, Direction.NORTH));
            entity.moveTo(head.getX() + 0.5D, head.getY(), head.getZ() + 0.5D, 0.0F, 0.0F);
            level.setDayTime(18000L);
            service.reconcilePass();
            service.reconcilePass();
            DailyScheduleRecord night = data.dailySchedule(npcId).orElse(null);
            if (night == null || !night.hasBed() || !head.equals(night.bedPos())
                    || night.activity() != DailyActivity.SLEEPING || !entity.isSleeping()
                    || entity.getPose() != net.minecraft.world.entity.Pose.SLEEPING) {
                helper.fail("night bed allocation/sleep failed: " + night + " sleeping=" + entity.isSleeping());
                return;
            }
            BedReservationRecord reservation = data.bedReservation(BedReservationRecord.key(
                    level.dimension().location().toString(), head)).orElse(null);
            if (reservation == null || !reservation.active() || !npcId.equals(reservation.npcId())) {
                helper.fail("active bed reservation missing");
                return;
            }

            level.setBlockAndUpdate(head, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(foot, Blocks.AIR.defaultBlockState());
            service.reconcilePass();
            DailyScheduleRecord afterBreak = data.dailySchedule(npcId).orElse(null);
            BedReservationRecord released = data.bedReservation(BedReservationRecord.key(
                    level.dimension().location().toString(), head)).orElse(null);
            if (afterBreak == null || afterBreak.hasBed() || afterBreak.activity() != DailyActivity.SLEEP_UNAVAILABLE
                    || afterBreak.status().equals(DailyScheduleRecord.STATUS_OK)
                    || entity.isSleeping() || released == null || released.active()) {
                helper.fail("bed destruction fallback failed: " + afterBreak + " released=" + released
                        + " sleeping=" + entity.isSleeping());
                return;
            }
            helper.succeed();
        } finally {
            level.setDayTime(oldDayTime);
            if (entity != null && entity.isAlive()) entity.discard();
            try {
                data.removeDailySchedule(npcId);
            } catch (Exception ignored) {
            }
            for (BedReservationRecord reservation : data.bedReservations()) {
                if (npcId != null && npcId.equals(reservation.npcId())) {
                    data.removeBedReservation(reservation.key());
                }
            }
            if (npcId != null) {
                try {
                    data.removeNpc(npcId);
                } catch (Exception ignored) {
                }
            }
            if (buildingId != null) {
                try {
                    data.removeBuilding(buildingId);
                } catch (Exception ignored) {
                }
            }
            try {
                data.remove(townId);
            } catch (Exception ignored) {
            }
        }
    }
}
