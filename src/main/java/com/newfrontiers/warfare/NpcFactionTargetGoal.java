// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.npc.NpcEntity;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;

/** Selects a real nearby NPC belonging to a diplomatically hostile faction. */
public final class NpcFactionTargetGoal extends Goal {
    private final NpcEntity mob;
    private int cooldown;

    public NpcFactionTargetGoal(NpcEntity mob) {
        this.mob = mob;
        this.setFlags(EnumSet.of(Goal.Flag.TARGET));
    }

    @Override
    public boolean canUse() {
        if (mob.getNpcId() == null || !mob.isAlive()) {
            return false;
        }
        LivingEntity current = mob.getTarget();
        if (current != null && !(current instanceof NpcEntity)) {
            // Never clear or override non-NPC targets (mobs, players, caravans); central validation
            // clears only truly invalid targets.
            return false;
        }
        if (current instanceof NpcEntity npc && FactionCombatRuntime.isValidNpcTarget(mob, npc)) {
            return false;
        }
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        cooldown = 10;
        if (current != null) {
            mob.setTarget(null);
        }
        List<NpcEntity> nearby = mob.level().getEntitiesOfClass(NpcEntity.class,
                mob.getBoundingBox().inflate(16.0D, 8.0D, 16.0D),
                candidate -> candidate != mob && candidate.isAlive()
                        && FactionCombatRuntime.isValidNpcTarget(mob, candidate));
        if (nearby.isEmpty()) {
            return false;
        }
        nearby.sort(Comparator.comparingDouble(mob::distanceToSqr));
        mob.setTarget(nearby.getFirst());
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        var target = mob.getTarget();
        return target instanceof NpcEntity npc && FactionCombatRuntime.isValidNpcTarget(mob, npc);
    }

    @Override
    public void stop() {
        var target = mob.getTarget();
        if (target instanceof NpcEntity npc && !FactionCombatRuntime.isValidNpcTarget(mob, npc)) {
            mob.setTarget(null);
        }
    }
}
