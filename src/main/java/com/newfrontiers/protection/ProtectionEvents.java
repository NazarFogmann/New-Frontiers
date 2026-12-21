// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.protection;

import com.newfrontiers.npc.NpcEntity;
import java.util.Iterator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.entity.living.LivingDestroyBlockEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.PistonEvent;

/** NeoForge world-interaction guards for core settlement protection. */
public final class ProtectionEvents {
    private ProtectionEvents() {
    }

    private static ProtectionService service() {
        return ProtectionService.current().orElse(null);
    }

    public static void onBreak(BlockEvent.BreakEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            if (!service.canModify(event.getPlayer(), (Level) event.getLevel(), event.getPos(), "block_break")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void resyncPlayerInventory(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        MinecraftServer server = serverPlayer.getServer();
        if (server == null) return;
        server.execute(() -> {
            if (serverPlayer.isAlive()) serverPlayer.inventoryMenu.sendAllDataToRemote();
        });
    }

    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Player player = event.getEntity() instanceof Player p ? p : null;
            Level level = (Level) event.getLevel();
            if (event.getEntity() == null) return;
            if (!service.canModify(player, level, event.getPos(), "block_place")) {
                event.setCanceled(true);
                if (player != null) resyncPlayerInventory(player);
                return;
            }
            if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
                for (var snapshot : multi.getReplacedBlockSnapshots()) {
                    if (!service.canModify(player, level, snapshot.getPos(), "multi_block_place")) {
                        event.setCanceled(true);
                        if (player != null) resyncPlayerInventory(player);
                        return;
                    }
                }
            }
            if (player != null) {
                service.recordPlayerPlacement(level, event.getPos());
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Player player = event.getEntity();
            Level level = event.getLevel();
            boolean blockItem = event.getItemStack().getItem() instanceof BlockItem;
            BlockPos target = blockItem && event.getFace() != null
                    ? event.getPos().relative(event.getFace()) : event.getPos();
            String detail = blockItem ? "block_place_or_interact" : "inventory_or_block_interact";
            boolean blocked = !service.canModify(player, level, target, detail);
            if (!blocked && blockItem && !target.equals(event.getPos())) {
                blocked = !service.canModify(player, level, event.getPos(), detail);
            }
            if (blocked) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.FAIL);
                resyncPlayerInventory(player);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            if (!service.canModify(event.getEntity(), event.getLevel(), event.getPos(), "left_click_block")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (shouldCancelEntityInteract(event.getEntity(), event.getTarget(), event.getLevel())) {
            event.setCanceled(true);
        }
    }

    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (shouldCancelEntityInteract(event.getEntity(), event.getTarget(), event.getLevel())) {
            event.setCanceled(true);
        }
    }

    private static boolean shouldCancelEntityInteract(Player player, Entity target, Level level) {
        try {
            ProtectionService service = service();
            if (service == null || level.isClientSide()) return false;
            if (target instanceof NpcEntity) return false; // NPC combat/interaction is gameplay; attribution handles deaths.
            return !service.canModify(player, level, target.blockPosition(), "entity_interact");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void onAttackEntity(AttackEntityEvent event) {
        try {
            ProtectionService service = service();
            Entity target = event.getTarget();
            if (service == null || target == null || target.level().isClientSide()) return;
            if (target instanceof NpcEntity) return;
            if (!service.canModify(event.getEntity(), target.level(), target.blockPosition(), "entity_attack")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onLivingDestroyBlock(LivingDestroyBlockEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getEntity().level().isClientSide()) return;
            Player player = event.getEntity() instanceof Player p ? p : null;
            if (player == null && event.getEntity() instanceof Player) return;
            if (!service.canModify(player, event.getEntity().level(), event.getPos(), "entity_block_destroy")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onExplosionStart(ExplosionEvent.Start event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Vec3 pos = event.getExplosion().center();
            BlockPos center = BlockPos.containing(pos);
            Player source = event.getExplosion().getIndirectSourceEntity() instanceof Player p ? p : null;
            if (!service.isEnvironmentalExplosionAllowed((Level) event.getLevel(), center, source)) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Level level = (Level) event.getLevel();
            Player source = event.getExplosion().getIndirectSourceEntity() instanceof Player p ? p : null;
            if (source == null) source = event.getExplosion().getDirectSourceEntity() instanceof Player p ? p : null;
            final Player authorized = source;
            net.minecraft.world.entity.LivingEntity npcSource = null;
            Entity direct = event.getExplosion().getDirectSourceEntity();
            if (direct instanceof net.minecraft.world.entity.projectile.Projectile projectile
                    && projectile.getOwner() instanceof net.minecraft.world.entity.LivingEntity owner) {
                npcSource = owner;
            } else if (event.getExplosion().getIndirectSourceEntity() != null) {
                npcSource = event.getExplosion().getIndirectSourceEntity();
            } else if (direct instanceof net.minecraft.world.entity.LivingEntity living) {
                npcSource = living;
            }
            final net.minecraft.world.entity.LivingEntity explosionSource = npcSource;
            List<BlockPos> blocks = event.getAffectedBlocks();
            Iterator<BlockPos> it = blocks.iterator();
            while (it.hasNext()) {
                BlockPos pos = it.next();
                if (service.isProtected(level, pos)
                        && !service.isEnvironmentalExplosionAllowed(level, pos, authorized)) {
                    it.remove();
                    service.recordBlocked(level, pos, service.claimAt(level, pos).map(ProtectionService.ClaimHit::settlementId)
                            .orElse(null), "explosion_block");
                }
            }
            Iterator<Entity> entities = event.getAffectedEntities().iterator();
            while (entities.hasNext()) {
                Entity entity = entities.next();
                if (entity instanceof NpcEntity) continue;
                if (service.isProtected(level, entity.blockPosition())
                        && !service.isFactionNpcExplosionAllowed(level, entity.blockPosition(), authorized,
                                explosionSource)) {
                    entities.remove();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onPistonPre(PistonEvent.Pre event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Level level = (Level) event.getLevel();
            BlockPos face = event.getFaceOffsetPos();
            if (service.isProtected(level, event.getPos()) || service.isProtected(level, face)
                    || service.isProtected(level, face.relative(event.getDirection()))) {
                event.setCanceled(true);
                service.recordBlocked(level, face, service.claimAt(level, face)
                        .map(ProtectionService.ClaimHit::settlementId).orElse(null), "piston");
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onFluidPlace(BlockEvent.FluidPlaceBlockEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Level level = (Level) event.getLevel();
            if (service.isProtected(level, event.getPos())
                    && event.getNewState().getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onFarmlandTrample(BlockEvent.FarmlandTrampleEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.getLevel().isClientSide()) return;
            Player player = event.getEntity() instanceof Player p ? p : null;
            if (!service.canModify(player, (Level) event.getLevel(), event.getPos(), "farmland_trample")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onBlockToolModification(BlockEvent.BlockToolModificationEvent event) {
        try {
            ProtectionService service = service();
            if (service == null || event.isSimulated() || event.getLevel().isClientSide()) return;
            Player player = event.getPlayer();
            if (player != null && !service.canModify(player, (Level) event.getLevel(), event.getPos(),
                    "tool_modify")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onCommand(CommandEvent event) {
        try {
            ProtectionService service = service();
            if (service == null) return;
            var source = event.getParseResults().getContext().getSource();
            Player player = source.getEntity() instanceof Player p ? p : null;
            if (player == null) return;
            if (service.isAuthorizedAdmin(player)) {
                service.recordAdminBypass(player, null, "command_bypass");
                return;
            }
            String raw = event.getParseResults().getReader().getString();
            String trimmed = raw == null ? "" : raw.trim();
            String token = trimmed.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
            if (trimmed.startsWith("/")) token = token.substring(1);
            if (token.equals("setblock") || token.equals("fill") || token.equals("clone")
                    || token.equals("place")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
        }
    }
}
