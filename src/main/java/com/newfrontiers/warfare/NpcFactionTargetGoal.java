// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.npc.NpcEntity;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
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
        // Seated vehicle passengers (driver/gunner) are controlled by the vehicle gunner
        // controller; autonomous target goals must not bypass its engagement gates.
        if (mob.isPassenger()) {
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
        cooldown = 20;
        LivingEntity found = null;
        boolean deferred = false;
        if (FactionWarfareService.current().isPresent()) {
            FactionWarfareService service = FactionWarfareService.current().get();
            var result = service.scanForHostile(mob);
            if (result.visible()) {
                found = result.target();
            } else if (result.deferred()) {
                deferred = true;
            } else {
                var contact = service.contactForNpc(mob).orElse(null);
                if (contact != null && mob.level() instanceof ServerLevel serverLevel) {
                    var entity = serverLevel.getEntity(contact.targetEntityId());
                    if (entity instanceof NpcEntity npc && npc.isAlive()
                            && FactionCombatRuntime.isValidNpcTarget(mob, npc)
                            && FactionWarfareService.hasVisualLineOfSight(mob, npc)) {
                        found = npc;
                    }
                }
            }
        }
        if (found == null) {
            // Deferred (budget/unknown world data) keeps the current target instead of clearing it.
            if (!deferred && current != null) mob.setTarget(null);
            return false;
        }
        mob.setTarget(found);
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (mob.isPassenger()) return false;
        var target = mob.getTarget();
        return target instanceof NpcEntity npc && FactionCombatRuntime.isValidNpcTarget(mob, npc);
    }

    @Override
    public void stop() {
        var target = mob.getTarget();
        if (mob.isPassenger()
                || (target instanceof NpcEntity npc && !FactionCombatRuntime.isValidNpcTarget(mob, npc))) {
            mob.setTarget(null);
        }
    }
}
