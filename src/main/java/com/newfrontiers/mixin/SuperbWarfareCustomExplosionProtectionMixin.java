// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.mixin;

import com.newfrontiers.protection.SuperbWarfareExplosionProtection;
import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Version-pinned compatibility hook for Superb Warfare 0.8.9.2's deferred custom-explosion
 * block pass. The method descriptor is validated by SuperbWarfareExplosionProtection at startup;
 * filtering here happens before any block state, block entity, inventory or block drop is mutated.
 */
@Mixin(targets = "com.atsuishio.superbwarfare.tools.CustomExplosion")
public abstract class SuperbWarfareCustomExplosionProtectionMixin {
    @Shadow
    @Final
    private Level level;

    @ModifyVariable(method = "processBlockList(Ljava/util/Collection;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private Collection<? extends BlockPos> newfrontiers$filterProtectedBlocks(
            Collection<? extends BlockPos> blocks) {
        if ((Object) this instanceof Explosion explosion) {
            return SuperbWarfareExplosionProtection.filterCustomExplosionBlocks(level, explosion, blocks);
        }
        return blocks;
    }
}
