// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.npc.NpcEntity;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import org.jetbrains.annotations.Nullable;

/**
 * Low-priority daily-routine goal (priority 6, below melee/combat priority 2). It only walks via
 * real PathNavigation toward the server-authoritative routine directive and yields whenever a
 * combat target or attack emergency exists.
 */
public final class NpcDailyRoutineGoal extends Goal {
    private final NpcEntity npc;
    @Nullable private BlockPos navigationTarget;
    @Nullable private BlockPos directiveTarget;
    private boolean navigating;
    private int repathCooldown;
    private int failureCount;

    public NpcDailyRoutineGoal(NpcEntity npc) {
        this.npc = npc;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    private static boolean routineActive(NpcEntity npc) {
        DailyLifeService service = DailyLifeService.current().orElse(null);
        if (service == null || npc == null || !npc.isAlive() || npc.getNpcId() == null) return false;
        if (service.isEmergency(npc)) return false;
        DailyActivity activity = npc.routineActivity();
        if (activity == DailyActivity.COMBAT || activity == DailyActivity.IDLE
                || activity == DailyActivity.WORK_UNAVAILABLE) {
            return false;
        }
        if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(service.data(), npc.getNpcId())
                && (activity == DailyActivity.TRAVEL_TO_WORK || activity == DailyActivity.WORKING)) {
            return false;
        }
        return true;
    }

    @Override
    public boolean canUse() {
        return routineActive(npc);
    }

    @Override
    public boolean canContinueToUse() {
        return routineActive(npc);
    }

    @Override
    public void start() {
        navigationTarget = null;
        directiveTarget = null;
        navigating = false;
        repathCooldown = 0;
        failureCount = 0;
    }

    @Override
    public void stop() {
        navigating = false;
        navigationTarget = null;
        directiveTarget = null;
        if (!npc.isSleeping()) npc.getNavigation().stop();
    }

    @Override
    public void tick() {
        DailyLifeService service = DailyLifeService.current().orElse(null);
        if (service == null || !routineActive(npc)) return;
        DailyActivity activity = npc.routineActivity();
        if (activity == DailyActivity.SLEEPING) {
            npc.getNavigation().stop();
            navigating = false;
            navigationTarget = null;
            return;
        }
        BlockPos target = npc.routineTravelTarget();
        if (target == null) {
            if (!npc.isSleeping()) npc.getNavigation().stop();
            navigating = false;
            navigationTarget = null;
            directiveTarget = null;
            failureCount = 0;
            return;
        }
        if (npc.level().isClientSide || !npc.level().isLoaded(target)
                || !npc.level().isLoaded(npc.blockPosition())) {
            // Never force-load a chunk to complete a route.
            return;
        }
        double arrivalSqr = activity == DailyActivity.TRAVEL_TO_BED && npc.routineBedPos() != null
                ? DailyLifeService.BED_ARRIVAL_DISTANCE_SQR
                : DailyLifeService.WORK_ARRIVAL_DISTANCE_SQR;
        BlockPos arrivalPos = activity == DailyActivity.TRAVEL_TO_BED && npc.routineBedPos() != null
                ? npc.routineBedPos() : target;
        if (npc.distanceToSqr(arrivalPos.getX() + 0.5, arrivalPos.getY() + 0.5,
                arrivalPos.getZ() + 0.5) <= arrivalSqr) {
            service.onArrival(npc);
            npc.getNavigation().stop();
            navigating = false;
            navigationTarget = null;
            failureCount = 0;
            return;
        }
        if (directiveTarget == null || !directiveTarget.equals(target)) {
            directiveTarget = target;
            navigationTarget = null;
            navigating = false;
            failureCount = 0;
            repathCooldown = 0;
            npc.getNavigation().stop();
        }
        if (navigationTarget == null || !navigationTarget.equals(target)) {
            navigationTarget = target;
            navigating = false;
            npc.getNavigation().stop();
        }
        if (navigating) {
            if (!npc.getNavigation().isDone()) return;
            navigating = false;
            failureCount++;
            service.onPathFailure(npc, failureCount);
            navigationTarget = null;
            repathCooldown = Math.max(5, NewFrontiersConfig.SCHEDULE_PATH_RETRY_COOLDOWN_TICKS.get());
            return;
        }
        if (repathCooldown > 0) {
            repathCooldown--;
            return;
        }
        Path path = npc.getNavigation().createPath(target, 1);
        if (path == null || !npc.getNavigation().moveTo(path, 1.0D)) {
            failureCount++;
            service.onPathFailure(npc, failureCount);
            navigationTarget = null;
            repathCooldown = Math.max(5, NewFrontiersConfig.SCHEDULE_PATH_RETRY_COOLDOWN_TICKS.get());
            return;
        }
        navigating = true;
        repathCooldown = 0;
    }
}
