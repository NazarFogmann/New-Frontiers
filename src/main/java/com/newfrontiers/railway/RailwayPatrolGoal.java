// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyLifeService;
import com.newfrontiers.npc.NpcEntity;
import java.util.EnumSet;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import org.jetbrains.annotations.Nullable;

/**
 * Real path-navigation goal for railway patrols and maintenance duty. Priority 5 sits below combat
 * and caravan escort goals and above the daily routine, yielding for combat emergencies and bed or
 * sleep routine travel. No teleportation or chunk force-loading is performed.
 */
public final class RailwayPatrolGoal extends Goal {
    private static final int PATH_RETRY_COOLDOWN_TICKS = 40;
    private final NpcEntity npc;
    @Nullable private BlockPos navigationTarget;
    @Nullable private BlockPos settledTarget;
    private boolean navigating;
    private int repathCooldown;
    private int failureCount;

    public RailwayPatrolGoal(NpcEntity npc) {
        this.npc = npc;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    private static boolean active(NpcEntity npc) {
        RailwaySecurityService service = RailwaySecurityService.current().orElse(null);
        if (service == null || npc == null || npc.getNpcId() == null || npc.level() == null
                || npc.level().isClientSide) {
            return false;
        }
        if (!npc.isAlive() || npc.isSleeping() || npc.getTarget() != null) {
            return false;
        }
        DailyActivity activity = npc.routineActivity();
        if (activity == DailyActivity.COMBAT
                || activity == DailyActivity.TRAVEL_TO_BED
                || activity == DailyActivity.SLEEPING
                || activity == DailyActivity.RESTING
                || activity == DailyActivity.SLEEP_UNAVAILABLE) {
            return false;
        }
        DailyLifeService life = DailyLifeService.current().orElse(null);
        if (life != null && life.isEmergency(npc)) {
            return false;
        }
        if (!service.hasActiveDuty(npc.getNpcId())) {
            return false;
        }
        return service.dutyTarget(npc).isPresent();
    }

    @Override
    public boolean canUse() {
        return active(npc);
    }

    @Override
    public boolean canContinueToUse() {
        return active(npc);
    }

    @Override
    public void start() {
        navigationTarget = null;
        settledTarget = null;
        navigating = false;
        repathCooldown = 0;
        failureCount = 0;
    }

    @Override
    public void stop() {
        navigating = false;
        navigationTarget = null;
        settledTarget = null;
        failureCount = 0;
        if (npc.getTarget() == null && !npc.isSleeping()) {
            npc.getNavigation().stop();
        }
    }

    @Override
    public void tick() {
        RailwaySecurityService service = RailwaySecurityService.current().orElse(null);
        if (service == null || !active(npc)) {
            return;
        }
        Optional<BlockPos> targetOptional = service.dutyTarget(npc);
        if (targetOptional.isEmpty()) {
            return;
        }
        BlockPos target = targetOptional.get();
        if (!npc.level().isLoaded(target) || !npc.level().isLoaded(npc.blockPosition())) {
            // Never force-load chunks; defer until the patrol area is loaded.
            if (navigating) {
                npc.getNavigation().stop();
            }
            navigating = false;
            navigationTarget = null;
            return;
        }
        if (settledTarget != null && !settledTarget.equals(target)) {
            settledTarget = null;
        }
        if (npc.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D,
                target.getZ() + 0.5D) <= RailwaySecurityService.ARRIVAL_DISTANCE_SQR) {
            if (!target.equals(settledTarget)) {
                service.onGoalArrival(npc, npc.level().getGameTime());
                settledTarget = target;
            }
            npc.getNavigation().stop();
            navigating = false;
            navigationTarget = null;
            failureCount = 0;
            repathCooldown = 0;
            return;
        }
        if (navigationTarget == null || !navigationTarget.equals(target)) {
            navigationTarget = target;
            navigating = false;
            failureCount = 0;
            repathCooldown = 0;
            npc.getNavigation().stop();
        }
        if (navigating) {
            if (!npc.getNavigation().isDone()) {
                return;
            }
            navigating = false;
            failureCount++;
            repathCooldown = PATH_RETRY_COOLDOWN_TICKS;
            return;
        }
        if (repathCooldown > 0) {
            repathCooldown--;
            return;
        }
        Path path = npc.getNavigation().createPath(target, 1);
        if (path == null || !npc.getNavigation().moveTo(path, 1.0D)) {
            failureCount++;
            repathCooldown = PATH_RETRY_COOLDOWN_TICKS;
            return;
        }
        navigating = true;
        failureCount = 0;
        repathCooldown = 0;
    }
}
