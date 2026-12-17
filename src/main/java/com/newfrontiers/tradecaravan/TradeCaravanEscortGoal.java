// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.npc.NpcEntity;
import java.util.EnumSet;
import net.minecraft.world.entity.ai.goal.Goal;

/** Real physical escort follow goal; yields to higher-priority melee combat and daily routines. */
public final class TradeCaravanEscortGoal extends Goal {
    private final NpcEntity npc;
    private int retryCooldown;

    public TradeCaravanEscortGoal(NpcEntity npc) {
        this.npc = npc;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    private static boolean active(NpcEntity npc) {
        if (npc == null || !npc.isAlive() || npc.getNpcId() == null || npc.level().isClientSide) return false;
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        return service != null && service.escortCaravan(npc.getNpcId()) != null;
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
        retryCooldown = 0;
    }

    @Override
    public void stop() {
        if (npc.getTarget() == null) npc.getNavigation().stop();
    }

    @Override
    public void tick() {
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        if (service == null || npc.getNpcId() == null) return;
        TradeCaravanEntity caravan = service.escortCaravan(npc.getNpcId());
        if (caravan == null || caravan.level() != npc.level()) return;
        if (npc.getTarget() != null) return; // combat goals take precedence
        double follow;
        try {
            follow = NewFrontiersConfig.TRADE_CARAVAN_ESCORT_FOLLOW_DISTANCE.get();
        } catch (RuntimeException e) {
            follow = 5.0D;
        }
        if (npc.distanceToSqr(caravan) <= follow * follow) return;
        if (!npc.level().isLoaded(caravan.blockPosition()) || !npc.level().isLoaded(npc.blockPosition())) {
            npc.getNavigation().stop(); // never force-load chunks
            return;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return;
        }
        if (!npc.getNavigation().isDone()) return;
        if (!npc.getNavigation().moveTo(caravan.getX(), caravan.getY(), caravan.getZ(), 1.0D)) {
            retryCooldown = 40;
        }
    }
}
