// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.npc.NpcEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;

/** Lets an existing hostile mob acquire living New Frontiers NPCs with vanilla target selection. */
public final class HostileMobNpcTargetGoal extends NearestAttackableTargetGoal<NpcEntity> {
    public HostileMobNpcTargetGoal(Mob mob) {
        super(mob, NpcEntity.class, true,
                candidate -> candidate instanceof NpcEntity npc && npc.isAlive() && !npc.isRemoved()
                        && npc.getNpcId() != null);
    }
}
