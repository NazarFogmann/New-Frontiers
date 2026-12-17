// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.core.config.NewFrontiersConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;

/** Physical server-authoritative trade caravan carrier with real cargo inventory and route traversal. */
public class TradeCaravanEntity extends PathfinderMob {
    public static final int INVENTORY_SLOTS = 27;
    private static final EntityDataAccessor<String> DATA_SHIPMENT_ID =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_STATUS =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_ORIGIN =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_DESTINATION =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Long> DATA_CARRIED_MONEY =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> DATA_ESCORTS =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_CARGO_ITEMS =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_WAYPOINT =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_STUCK =
            SynchedEntityData.defineId(TradeCaravanEntity.class, EntityDataSerializers.BOOLEAN);

    private final SimpleContainer cargo = new SimpleContainer(INVENTORY_SLOTS);
    private UUID shipmentId;
    private String factionId = "";
    private String originName = "";
    private String destinationName = "";
    private List<BlockPos> route = List.of();
    private int waypointIndex;
    private int pathRetryCooldown;
    private int pathFailures;
    private boolean stuck;
    private long nextCargoSyncTick;

    public TradeCaravanEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new TradeCaravanTravelGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_SHIPMENT_ID, "");
        builder.define(DATA_STATUS, "IN_TRANSIT");
        builder.define(DATA_ORIGIN, "");
        builder.define(DATA_DESTINATION, "");
        builder.define(DATA_CARRIED_MONEY, 0L);
        builder.define(DATA_ESCORTS, 0);
        builder.define(DATA_CARGO_ITEMS, 0);
        builder.define(DATA_WAYPOINT, 0);
        builder.define(DATA_STUCK, false);
    }

    public SimpleContainer cargoInventory() {
        return cargo;
    }

    public UUID shipmentId() {
        return shipmentId;
    }

    public String factionId() {
        return factionId;
    }

    public String originName() {
        return originName;
    }

    public String destinationName() {
        return destinationName;
    }

    public String syncedStatus() {
        return entityData.get(DATA_STATUS);
    }

    public long syncedCarriedMoney() {
        return entityData.get(DATA_CARRIED_MONEY);
    }

    public int syncedEscortCount() {
        return entityData.get(DATA_ESCORTS);
    }

    public int syncedCargoItems() {
        return entityData.get(DATA_CARGO_ITEMS);
    }

    public int syncedWaypointIndex() {
        return entityData.get(DATA_WAYPOINT);
    }

    public boolean syncedStuck() {
        return entityData.get(DATA_STUCK);
    }

    public int waypointIndex() {
        return waypointIndex;
    }

    public List<BlockPos> route() {
        return route;
    }

    public boolean isRouteComplete() {
        return route.isEmpty() || waypointIndex >= route.size();
    }

    public boolean isStuck() {
        return stuck;
    }

    public void configure(UUID shipmentId, String factionId, String originName, String destinationName,
                          List<BlockPos> route, int waypointIndex) {
        this.shipmentId = shipmentId;
        this.factionId = factionId == null ? "" : factionId;
        this.originName = originName == null ? "" : originName;
        this.destinationName = destinationName == null ? "" : destinationName;
        this.route = route == null ? List.of() : List.copyOf(route);
        this.waypointIndex = Math.max(0, Math.min(waypointIndex, this.route.size()));
        this.pathFailures = 0;
        this.pathRetryCooldown = 0;
        this.stuck = false;
        syncRouteData();
        if (!this.level().isClientSide) {
            String label = "Caravan " + this.originName + " -> " + this.destinationName;
            setCustomName(net.minecraft.network.chat.Component.literal(label));
            setCustomNameVisible(true);
        }
    }

    public void setRoute(List<BlockPos> nextRoute, int nextIndex) {
        this.route = nextRoute == null ? List.of() : List.copyOf(nextRoute);
        this.waypointIndex = Math.max(0, Math.min(nextIndex, route.size()));
        this.pathFailures = 0;
        this.pathRetryCooldown = 0;
        this.stuck = false;
        syncRouteData();
        if (getNavigation() != null) getNavigation().stop();
    }

    public void advanceWaypoint() {
        if (waypointIndex < route.size()) waypointIndex++;
        pathFailures = 0;
        pathRetryCooldown = 0;
        syncRouteData();
    }

    public void notePathFailure(int maxFailures, int retryTicks) {
        pathFailures++;
        pathRetryCooldown = Math.max(1, retryTicks);
        if (pathFailures >= Math.max(1, maxFailures)) stuck = true;
        entityData.set(DATA_STUCK, stuck);
        if (getNavigation() != null) getNavigation().stop();
    }

    public void clearStuck() {
        stuck = false;
        pathFailures = 0;
        pathRetryCooldown = 0;
        entityData.set(DATA_STUCK, false);
    }

    public void tickPathRetry() {
        if (pathRetryCooldown > 0) pathRetryCooldown--;
    }

    public boolean pathRetryReady() {
        return pathRetryCooldown <= 0 && !stuck;
    }

    public void syncRouteData() {
        entityData.set(DATA_WAYPOINT, waypointIndex);
        entityData.set(DATA_STUCK, stuck);
    }

    public void syncTradeData(String status, long carriedMoney, int aliveEscorts, int cargoItems) {
        if (shipmentId != null) entityData.set(DATA_SHIPMENT_ID, shipmentId.toString());
        entityData.set(DATA_STATUS, status == null ? "" : status);
        entityData.set(DATA_ORIGIN, originName);
        entityData.set(DATA_DESTINATION, destinationName);
        entityData.set(DATA_CARRIED_MONEY, Math.max(0L, carriedMoney));
        entityData.set(DATA_ESCORTS, Math.max(0, aliveEscorts));
        entityData.set(DATA_CARGO_ITEMS, Math.max(0, cargoItems));
    }

    public List<ItemStack> cargoStacks() {
        List<ItemStack> result = new ArrayList<>();
        int limit = usableSlots();
        for (int i = 0; i < limit; i++) {
            ItemStack stack = cargo.getItem(i);
            if (!stack.isEmpty()) result.add(stack.copy());
        }
        return result;
    }

    public void setCargoStacks(List<ItemStack> stacks) {
        for (int i = 0; i < cargo.getContainerSize(); i++) cargo.setItem(i, ItemStack.EMPTY);
        int slot = 0;
        if (stacks != null) {
            for (ItemStack stack : stacks) {
                if (stack == null || stack.isEmpty()) continue;
                if (slot >= usableSlots()) break;
                cargo.setItem(slot++, stack.copy());
            }
        }
        entityData.set(DATA_CARGO_ITEMS, cargoItemCount());
    }

    public int cargoItemCount() {
        int total = 0;
        for (int i = 0; i < cargo.getContainerSize(); i++) {
            ItemStack stack = cargo.getItem(i);
            if (!stack.isEmpty()) total += stack.getCount();
        }
        return total;
    }

    public int usableSlots() {
        int configured;
        try {
            configured = NewFrontiersConfig.TRADE_CARAVAN_CARGO_CAPACITY_SLOTS.get();
        } catch (RuntimeException e) {
            configured = 18;
        }
        return Math.max(1, Math.min(INVENTORY_SLOTS, configured));
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level() instanceof ServerLevel) {
            TradeCaravanService.onCaravanEntityTick(this);
            if (this.isRemoved()) return;
            if (this.tickCount >= nextCargoSyncTick) {
                nextCargoSyncTick = this.tickCount + 20L;
                entityData.set(DATA_CARGO_ITEMS, cargoItemCount());
            }
        }
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void die(DamageSource source) {
        if (!this.level().isClientSide) {
            TradeCaravanService.onCaravanEntityDeath(this, source);
        }
        super.die(source);
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean hitByPlayer) {
        // Physical cargo drops are owned exactly once by TradeCaravanService.onCaravanEntityDeath.
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (shipmentId != null) tag.putUUID("ShipmentId", shipmentId);
        tag.putString("FactionId", factionId);
        tag.putString("OriginName", originName);
        tag.putString("DestinationName", destinationName);
        ListTag routeList = new ListTag();
        for (BlockPos pos : route) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos.asLong());
            routeList.add(entry);
        }
        tag.put("CaravanRoute", routeList);
        tag.putInt("WaypointIndex", waypointIndex);
        tag.putInt("PathFailures", pathFailures);
        tag.putBoolean("Stuck", stuck);
        for (int i = 0; i < cargo.getContainerSize(); i++) {
            ItemStack stack = cargo.getItem(i);
            if (!stack.isEmpty()) ArmoryRecords.putStack(tag, "Cargo" + i, stack);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        shipmentId = tag.hasUUID("ShipmentId") ? tag.getUUID("ShipmentId") : null;
        factionId = tag.getString("FactionId");
        originName = tag.getString("OriginName");
        destinationName = tag.getString("DestinationName");
        List<BlockPos> parsedRoute = new ArrayList<>();
        if (tag.get("CaravanRoute") instanceof ListTag list) {
            for (int i = 0; i < list.size() && i < TradeCaravanRecords.MAX_ROUTE_POINTS; i++) {
                CompoundTag entry = list.getCompound(i);
                if (entry.contains("pos", Tag.TAG_LONG)) parsedRoute.add(BlockPos.of(entry.getLong("pos")));
            }
        }
        route = List.copyOf(parsedRoute);
        waypointIndex = Math.max(0, Math.min(tag.getInt("WaypointIndex"), route.size()));
        pathFailures = Math.max(0, tag.getInt("PathFailures"));
        stuck = tag.getBoolean("Stuck");
        for (int i = 0; i < cargo.getContainerSize(); i++) {
            cargo.setItem(i, ArmoryRecords.getStack(tag, "Cargo" + i));
        }
        syncRouteData();
        if (!level().isClientSide) {
            entityData.set(DATA_SHIPMENT_ID, shipmentId == null ? "" : shipmentId.toString());
            entityData.set(DATA_ORIGIN, originName);
            entityData.set(DATA_DESTINATION, destinationName);
            entityData.set(DATA_CARGO_ITEMS, cargoItemCount());
        }
    }
}
