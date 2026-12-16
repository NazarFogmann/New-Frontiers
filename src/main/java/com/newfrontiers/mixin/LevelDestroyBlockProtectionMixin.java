// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.mixin;

import com.newfrontiers.protection.SuperbWarfareExplosionProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards direct Level.destroyBlock mutations (including Superb Warfare projectile impact paths)
 * before block state, block entities or drops are changed. The check delegates exclusively to the
 * active ProtectionService and does nothing outside protected claims.
 */
@Mixin(Level.class)
public abstract class LevelDestroyBlockProtectionMixin {
    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"), cancellable = true)
    private void newfrontiers$protectDestroyBlock(BlockPos pos, boolean dropBlock, Entity entity, int recursion,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (SuperbWarfareExplosionProtection.shouldBlockDirectDestroyBlock(
                (Level) (Object) this, pos, entity)) {
            cir.setReturnValue(false);
        }
    }
}
