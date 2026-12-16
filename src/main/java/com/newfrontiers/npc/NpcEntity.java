// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.warfare.FactionCombatRuntime;
import com.newfrontiers.warfare.NpcFactionTargetGoal;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Minimal physical representation of a persistent NPC.
 *
 * <p>The NPC UUID is stored in the entity's saved data. Entity UUID and NPC UUID are different
 * concepts: the entity UUID may change if the entity is replaced, while the NPC UUID is permanent.
 * The entity is intentionally passive in Phase 2; no pathfinding or combat goals are registered.</p>
 */
public class NpcEntity extends PathfinderMob {
    private static final String TAG_NPC_ID = "NpcId";

    @Nullable
    private UUID npcId;
    private final SimpleContainer armoryInventory = new SimpleContainer(27);
    private boolean armoryHydrated;
    private int armoryFireCooldown;
    private int armoryScanCooldown;
    @Nullable private UUID armoryLastTargetId;
    private String armoryLastTargetReason = "";
    private String armoryLastFireResult = "none";
    private long armoryLastFireTick = -1L;

    public NpcEntity(EntityType<? extends NpcEntity> type, Level level) {
        super(type, level);
    }

    public Optional<UUID> npcId() {
        return Optional.ofNullable(npcId);
    }

    @Nullable
    public UUID getNpcId() {
        return npcId;
    }

    public void setNpcId(@Nullable UUID npcId) {
        this.npcId = npcId;
    }

    public SimpleContainer armoryInventory() { return armoryInventory; }
    public boolean armoryHydrated() { return armoryHydrated; }
    public void setArmoryHydrated(boolean value) { this.armoryHydrated = value; }
    public int armoryFireCooldown() { return armoryFireCooldown; }
    public void setArmoryFireCooldown(int ticks) { this.armoryFireCooldown = Math.max(0, ticks); }
    public int armoryScanCooldown() { return armoryScanCooldown; }
    public void setArmoryScanCooldown(int ticks) { this.armoryScanCooldown = Math.max(0, ticks); }
    public @Nullable UUID armoryLastTargetId() { return armoryLastTargetId; }
    public void setArmoryLastTarget(@Nullable UUID id, String reason) { this.armoryLastTargetId = id; this.armoryLastTargetReason = reason == null ? "" : reason; }
    public String armoryLastTargetReason() { return armoryLastTargetReason; }
    public String armoryLastFireResult() { return armoryLastFireResult; }
    public void setArmoryLastFireResult(String value, long tick) { this.armoryLastFireResult = value == null ? "" : value; this.armoryLastFireTick = tick; }
    public long armoryLastFireTick() { return armoryLastFireTick; }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        // Armory equipment is authoritative in NewFrontiersWorldData; never duplicate it in entity NBT.
        tag.remove("HandItems");
        tag.remove("ArmorItems");
        tag.remove("Inventory");
        if (npcId != null) {
            tag.putUUID(TAG_NPC_ID, npcId);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        npcId = tag.contains(TAG_NPC_ID, Tag.TAG_INT_ARRAY) ? tag.getUUID(TAG_NPC_ID) : null;
    }

    @Override
    protected void registerGoals() {
        // Phase 11: faction-aware target selection and real vanilla melee pathfinding combat.
        // Friendly/neutral/unknown targets are rejected before target assignment and damage.
        this.goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.0D, true));
        this.targetSelector.addGoal(1, new NpcFactionTargetGoal(this));
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level() != null && !this.level().isClientSide) {
            com.newfrontiers.armory.ArmoryService.onNpcTick(this);
            if (this.tickCount % 5 == 0) {
                LivingEntity target = this.getTarget();
                if (target != null && target instanceof NpcEntity && !FactionCombatRuntime.isValidNpcTarget(this, target)) {
                    this.setTarget(null);
                    this.getNavigation().stop();
                }
            }
        }
    }

    @Override
    protected void dropEquipment() {
        // Generation 2.6 death transactions own physical weapon/ammunition recovery exactly once.
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean hitByPlayer) {
        // Generation 2.6 death transactions own physical equipment/ammunition drops.
    }
}
