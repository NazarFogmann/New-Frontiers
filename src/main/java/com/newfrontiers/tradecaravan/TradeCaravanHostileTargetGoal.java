// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.world.entity.ai.goal.Goal;

/** Lets a real hostile NPC acquire and physically pursue an in-world trade caravan. */
public final class TradeCaravanHostileTargetGoal extends Goal {
    private final NpcEntity mob;
    private int cooldown;

    public TradeCaravanHostileTargetGoal(NpcEntity mob) {
        this.mob = mob;
        this.setFlags(EnumSet.of(Goal.Flag.TARGET));
    }

    @Override
    public boolean canUse() {
        if (mob.getNpcId() == null || !mob.isAlive()) return false;
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        if (service == null) return false;
        var current = mob.getTarget();
        if (current instanceof TradeCaravanEntity caravan && service.isHostileToCaravan(mob, caravan)) {
            return false; // keep the physical caravan target
        }
        if (current instanceof NpcEntity npc && FactionCombatRuntime.isValidNpcTarget(mob, npc)) {
            return false; // leave faction NPC combat to the higher-priority faction goal
        }
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        cooldown = 10;
        List<TradeCaravanEntity> nearby = mob.level().getEntitiesOfClass(TradeCaravanEntity.class,
                mob.getBoundingBox().inflate(16.0D, 8.0D, 16.0D),
                candidate -> service.isHostileToCaravan(mob, candidate));
        if (nearby.isEmpty()) return false;
        nearby.sort(Comparator.comparingDouble(mob::distanceToSqr));
        mob.setTarget(nearby.getFirst());
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        var target = mob.getTarget();
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        return target instanceof TradeCaravanEntity caravan && service != null
                && service.isHostileToCaravan(mob, caravan);
    }

    @Override
    public void stop() {
        var target = mob.getTarget();
        if (!(target instanceof TradeCaravanEntity caravan)) return;
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        if (service == null || !service.isHostileToCaravan(mob, caravan)) mob.setTarget(null);
    }
}
