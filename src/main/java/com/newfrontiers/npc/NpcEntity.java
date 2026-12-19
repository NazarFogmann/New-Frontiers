// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyLifeService;
import com.newfrontiers.dailylife.NpcDailyRoutineGoal;
import com.newfrontiers.dailylife.SchedulePhase;
import com.newfrontiers.warfare.FactionCombatRuntime;
import com.newfrontiers.warfare.NpcFactionTargetGoal;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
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
    private static final EntityDataAccessor<String> DATA_ACTIVITY =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_PHASE =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_STATUS =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_SCHEDULE_REVISION =
            SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.INT);

    @Nullable
    private UUID npcId;
    private DailyActivity routineActivity = DailyActivity.IDLE;
    private SchedulePhase routinePhase = SchedulePhase.MORNING;
    private String routineStatus = "OK";
    private int routineRevision;
    @Nullable private BlockPos routineTravelTarget;
    @Nullable private BlockPos routineBedPos;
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

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_ACTIVITY, DailyActivity.IDLE.name());
        builder.define(DATA_PHASE, SchedulePhase.MORNING.name());
        builder.define(DATA_STATUS, "OK");
        builder.define(DATA_SCHEDULE_REVISION, 0);
    }

    public String syncedActivity() { return this.entityData.get(DATA_ACTIVITY); }
    public String syncedPhase() { return this.entityData.get(DATA_PHASE); }
    public String syncedStatus() { return this.entityData.get(DATA_STATUS); }
    public int syncedScheduleRevision() { return this.entityData.get(DATA_SCHEDULE_REVISION); }
    public DailyActivity routineActivity() { return routineActivity; }
    public SchedulePhase routinePhase() { return routinePhase; }
    public String routineStatus() { return routineStatus; }
    public int routineRevision() { return routineRevision; }
    public @Nullable BlockPos routineTravelTarget() { return routineTravelTarget; }
    public @Nullable BlockPos routineBedPos() { return routineBedPos; }

    public void setRoutineDirective(DailyActivity activity, SchedulePhase phase, int revision,
                                    String status, @Nullable BlockPos travelTarget,
                                    @Nullable BlockPos bedPos) {
        this.routineActivity = activity == null ? DailyActivity.IDLE : activity;
        this.routinePhase = phase == null ? SchedulePhase.MORNING : phase;
        this.routineStatus = status == null ? "OK" : status;
        this.routineRevision = Math.max(0, revision);
        this.routineTravelTarget = travelTarget == null ? null : travelTarget.immutable();
        this.routineBedPos = bedPos == null ? null : bedPos.immutable();
        String activityName = this.routineActivity.name();
        String phaseName = this.routinePhase.name();
        String statusName = this.routineStatus;
        if (!activityName.equals(this.entityData.get(DATA_ACTIVITY))) {
            this.entityData.set(DATA_ACTIVITY, activityName);
        }
        if (!phaseName.equals(this.entityData.get(DATA_PHASE))) {
            this.entityData.set(DATA_PHASE, phaseName);
        }
        if (!statusName.equals(this.entityData.get(DATA_STATUS))) {
            this.entityData.set(DATA_STATUS, statusName);
        }
        if (this.routineRevision != this.entityData.get(DATA_SCHEDULE_REVISION)) {
            this.entityData.set(DATA_SCHEDULE_REVISION, this.routineRevision);
        }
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
        // Generation 2.8: physical caravan escorts follow their carrier unless fighting.
        this.goalSelector.addGoal(4, new com.newfrontiers.tradecaravan.TradeCaravanEscortGoal(this));
        // Generation 2.10: railway patrol/maintenance duty uses real path navigation below combat.
        this.goalSelector.addGoal(5, new com.newfrontiers.railway.RailwayPatrolGoal(this));
        // Generation 2.7: daily routine movement yields to combat/emergency goals above.
        this.goalSelector.addGoal(6, new NpcDailyRoutineGoal(this));
        this.targetSelector.addGoal(1, new NpcFactionTargetGoal(this));
        this.targetSelector.addGoal(2, new com.newfrontiers.tradecaravan.TradeCaravanHostileTargetGoal(this));
    }

    @Override
    public LivingEntity getTarget() {
        LivingEntity target = super.getTarget();
        if (target == null || this.level() == null || this.level().isClientSide) {
            return target;
        }
        // Literal pre-fire gate for managed AI vehicle gunners: Superb Warfare's native Mob AI
        // loop reads getTarget() every tick before its own canShoot/aim/vehicleShoot checks.
        if (com.newfrontiers.warfare.FactionWarfareService.isManagedVehicleGunner(this)
                && !com.newfrontiers.warfare.FactionWarfareService.isVehicleGunnerTargetValid(this, target)) {
            super.setTarget(null);
            return null;
        }
        return target;
    }

    @Override
    public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
        // Seated NPCs use native vehicle stations; they must not also perform melee attacks.
        if (this.isPassenger()) return false;
        return super.doHurtTarget(target);
    }

    @Override
    public void tick() {
        if (this.level() != null && !this.level().isClientSide) {
            NpcService.onNpcEntityTick(this);
            DailyLifeService.onNpcTick(this);
        }
        super.tick();
        if (this.level() != null && !this.level().isClientSide) {
            com.newfrontiers.armory.ArmoryService.onNpcTick(this);
            if (this.tickCount % 5 == 0) {
                LivingEntity target = this.getTarget();
                if (target != null && !FactionCombatRuntime.isValidCombatTarget(this, target)) {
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
