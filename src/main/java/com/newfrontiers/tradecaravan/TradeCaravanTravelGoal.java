// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.core.config.NewFrontiersConfig;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;

/** Real PathNavigation route-following goal for a physical trade caravan. */
public final class TradeCaravanTravelGoal extends Goal {
    private final TradeCaravanEntity caravan;

    public TradeCaravanTravelGoal(TradeCaravanEntity caravan) {
        this.caravan = caravan;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        return !caravan.route().isEmpty() && !caravan.isRouteComplete() && !caravan.isStuck();
    }

    @Override
    public boolean canContinueToUse() {
        return canUse() && caravan.isAlive();
    }

    @Override
    public void stop() {
        if (caravan.getNavigation() != null) caravan.getNavigation().stop();
    }

    @Override
    public void tick() {
        if (caravan.level().isClientSide) return;
        BlockPos target = caravan.route().get(caravan.waypointIndex());
        double arrivalRadius;
        int retryTicks;
        int maxFailures;
        try {
            arrivalRadius = NewFrontiersConfig.TRADE_CARAVAN_WAYPOINT_RADIUS.get();
            retryTicks = NewFrontiersConfig.TRADE_CARAVAN_PATH_RETRY_TICKS.get();
            maxFailures = NewFrontiersConfig.TRADE_CARAVAN_MAX_PATH_FAILURES.get();
        } catch (RuntimeException e) {
            arrivalRadius = 3.0D;
            retryTicks = 40;
            maxFailures = 5;
        }
        double distanceSqr = caravan.distanceToSqr(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D);
        if (distanceSqr <= arrivalRadius * arrivalRadius) {
            caravan.advanceWaypoint();
            caravan.getNavigation().stop();
            return;
        }
        if (!caravan.level().isLoaded(target) || !caravan.level().isLoaded(caravan.blockPosition())) {
            // Never force-load chunks; wait for normal chunk loading.
            caravan.getNavigation().stop();
            return;
        }
        caravan.tickPathRetry();
        if (!caravan.pathRetryReady()) return;
        if (!caravan.getNavigation().isDone()) return;
        Path path = caravan.getNavigation().createPath(target, 1);
        if (path == null || !caravan.getNavigation().moveTo(path, 1.0D)) {
            caravan.notePathFailure(maxFailures, retryTicks);
        }
    }
}
