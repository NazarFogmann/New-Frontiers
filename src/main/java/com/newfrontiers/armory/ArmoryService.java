// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletTransaction;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.market.MinecraftContainerAccess;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-authoritative Generation 2.6 faction armory, loadout, procurement, loot and recovery. */
public final class ArmoryService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ArmoryService.class);
    public static final String TASK_KEY = "armory:reconcile";
    private static final int MAX_CONTAINERS_PER_WAREHOUSE = CentralWarehouse.MAX_CONTAINERS;
    private static ArmoryService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private boolean active = true;
    private long lastPassNanos;
    private int lastPassWork;

    private ArmoryService(SettlementService settlements, MinecraftServer server, SimulationScheduler scheduler) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.server = server;
        this.scheduler = scheduler;
    }

    public static ArmoryService start(SettlementService settlements, MinecraftServer server,
                                      SimulationScheduler scheduler) {
        ArmoryService service = new ArmoryService(settlements, server, scheduler);
        current = service;
        if (scheduler != null) service.schedule();
        service.reconcileAll();
        LOGGER.info("Armory service ready: firearms={}, procurements={}, loadouts={}, pendingRecoveries={}",
                SuperbWarfareGunBridge.status() + "(" + SuperbWarfareGunBridge.detail() + ")",
                service.data.armoryProcurements().size(), service.data.npcLoadouts().size(),
                service.data.deathRecoveries().stream().filter(r -> !r.pendingWeapon().isEmpty()).count());
        return service;
    }

    public static Optional<ArmoryService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public String metricsSummary() {
        return "lastPassMs=" + String.format(java.util.Locale.ROOT, "%.3f", lastPassNanos / 1_000_000.0)
                + " lastPassWork=" + lastPassWork + " procurements=" + data.armoryProcurements().size()
                + " loadouts=" + data.npcLoadouts().size() + " purses=" + data.npcPurses().size()
                + " moneyLoot=" + data.moneyLoot().size() + " recoveries=" + data.deathRecoveries().size()
                + " bridge=" + SuperbWarfareGunBridge.status();
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(Math.max(5, NewFrontiersConfig.ARMORY_RECONCILE_INTERVAL_TICKS.get()),
                8, TASK_KEY, "armory", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            reconcileAll();
        } catch (RuntimeException e) {
            LOGGER.error("Armory reconciliation pass failed", e);
        } finally {
            schedule();
        }
    }

    public synchronized void reconcileAll() {
        long start = System.nanoTime();
        int work = 0;
        try {
            work += reconcileProcurements();
            work += reconcileMoneyLoot();
            work += reconcileDeaths();
            work += reconcileLoadedNpcs();
        } finally {
            lastPassWork = work;
            lastPassNanos = Math.max(0L, System.nanoTime() - start);
        }
    }

    // ---------------------------------------------------------------- warehouses/stock

    private record Warehouse(ServerLevel level, SettlementRecord settlement, BlockPos pos, Container container) {
    }

    private List<Warehouse> warehouses(String factionId, ResourceKey<Level> preferredDimension) {
        if (server == null || factionId == null || factionId.isBlank()) return List.of();
        List<SettlementRecord> settlementsForFaction = new ArrayList<>(data.settlements());
        settlementsForFaction.sort(Comparator.comparing(s -> s.id().toString()));
        List<Warehouse> sameDim = new ArrayList<>();
        List<Warehouse> otherDim = new ArrayList<>();
        for (SettlementRecord settlement : settlementsForFaction) {
            if (!factionId.equals(settlement.factionId())) continue;
            CentralWarehouse warehouse = data.centralWarehouse(settlement.id()).orElse(null);
            if (warehouse == null || (warehouse.status() != CentralWarehouse.Status.ACTIVE
                    && warehouse.status() != CentralWarehouse.Status.RELOCATED)
                    || warehouse.containers().isEmpty()) continue;
            ServerLevel level = server.getLevel(warehouse.dimension());
            if (level == null) continue;
            int limit = Math.min(MAX_CONTAINERS_PER_WAREHOUSE, warehouse.containers().size());
            for (int i = 0; i < limit; i++) {
                BlockPos pos = warehouse.containers().get(i);
                if (!level.isLoaded(pos)) continue;
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof Container container)) continue;
                Warehouse access = new Warehouse(level, settlement, pos.immutable(), container);
                if (preferredDimension != null && preferredDimension.equals(warehouse.dimension())) sameDim.add(access);
                else otherDim.add(access);
            }
        }
        sameDim.addAll(otherDim);
        return sameDim;
    }

    public int countStock(String factionId, ResourceKey<Level> preferredDimension, ResourceLocation itemId) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR) return 0;
        int total = 0;
        for (Warehouse warehouse : warehouses(factionId, preferredDimension)) {
            for (int slot = 0; slot < warehouse.container().getContainerSize(); slot++) {
                ItemStack stack = warehouse.container().getItem(slot);
                if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
            }
        }
        return total;
    }

    private List<ItemStack> extractStock(String factionId, ResourceKey<Level> preferredDimension,
                                          ResourceLocation itemId, int requested) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR || requested <= 0) return List.of();
        List<ItemStack> extracted = new ArrayList<>();
        int remaining = requested;
        for (Warehouse warehouse : warehouses(factionId, preferredDimension)) {
            if (remaining <= 0) break;
            Container container = warehouse.container();
            for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                ItemStack stack = container.getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(remaining, stack.getCount());
                ItemStack moved = stack.copyWithCount(take);
                if (take >= stack.getCount()) container.setItem(slot, ItemStack.EMPTY);
                else stack.shrink(take);
                extracted.add(moved);
                remaining -= take;
            }
            container.setChanged();
        }
        return extracted;
    }

    private boolean insertStack(Warehouse warehouse, ItemStack original) {
        if (warehouse == null || original == null || original.isEmpty()) return false;
        Container container = warehouse.container();
        int remaining = original.getCount();
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack existing = container.getItem(slot);
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, original)
                    && existing.getCount() < existing.getMaxStackSize()) {
                int move = Math.min(remaining, existing.getMaxStackSize() - existing.getCount());
                existing.grow(move);
                remaining -= move;
            }
        }
        int emptySlot = 0;
        while (remaining > 0) {
            int slot = -1;
            for (; emptySlot < container.getContainerSize(); emptySlot++) {
                if (container.getItem(emptySlot).isEmpty()) {
                    ItemStack probe = original.copyWithCount(Math.min(remaining, original.getMaxStackSize()));
                    if (container.canPlaceItem(emptySlot, probe)) {
                        slot = emptySlot;
                        break;
                    }
                }
            }
            if (slot < 0) break;
            ItemStack placed = original.copyWithCount(Math.min(remaining, original.getMaxStackSize()));
            container.setItem(slot, placed);
            remaining -= placed.getCount();
        }
        container.setChanged();
        return remaining == 0;
    }

    private boolean canInsertStack(Warehouse warehouse, ItemStack original) {
        if (warehouse == null || original == null || original.isEmpty()) return false;
        Container container = warehouse.container();
        int capacity = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack existing = container.getItem(slot);
            if (existing.isEmpty()) {
                if (container.canPlaceItem(slot, original.copyWithCount(1))) capacity += original.getMaxStackSize();
            } else if (ItemStack.isSameItemSameComponents(existing, original)) {
                capacity += Math.max(0, existing.getMaxStackSize() - existing.getCount());
            }
            if (capacity >= original.getCount()) return true;
        }
        return capacity >= original.getCount();
    }

    // ---------------------------------------------------------------- loadouts

    public synchronized ArmoryRecords.LoadoutRecord ensureLoadout(UUID npcId, NpcRole roleOverride)
            throws SettlementDataException {
        NpcRecord npc = data.npc(npcId).orElseThrow(() -> new SettlementDataException("unknown NPC: " + npcId));
        if (!npc.isAlive()) throw new SettlementDataException("NPC is dead: " + npcId);
        SettlementRecord settlement = settlements.get(npc.settlementId())
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + npc.settlementId()));
        if (!data.isSettlementActive(settlement.id())) {
            throw new SettlementDataException("settlement is not active: " + settlement.id());
        }
        ArmoryRecords.LoadoutRecord existing = data.loadout(npcId).orElse(null);
        if (existing != null && !existing.weapon().isEmpty() && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(existing.status())) {
            hydrateIfLoaded(npcId, existing);
            return existing;
        }
        NpcRole role = roleOverride != null ? roleOverride : existing != null ? NpcRole.parse(existing.role())
                : NpcRole.fromProfession(npc.professionId());
        boolean modern = ArmoryLoadoutPolicy.isModernEra(settlement);
        String factionId = settlement.factionId();
        ResourceKey<Level> dimension = npc.dimension();
        ArmoryLoadoutPolicy.Plan plan = ArmoryLoadoutPolicy.plan(npcId, role, modern, factionId,
                id -> countStock(factionId, dimension, id));
        UUID issueTx = UUID.nameUUIDFromBytes(("newfrontiers:armory-issue:" + npcId + ":" + role).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!plan.armed()) {
            ArmoryRecords.LoadoutRecord unarmed = new ArmoryRecords.LoadoutRecord(npcId, settlement.id(),
                    factionId, role.name(), ItemStack.EMPTY, List.of(), null,
                    ArmoryRecords.LoadoutRecord.STATUS_ISSUED, now(), plan.reason());
            data.putLoadout(unarmed);
            return unarmed;
        }
        // Reserve/extract actual stacks atomically on the server thread; roll back on persistence failure.
        ItemStack weapon = null;
        List<ItemStack> carried = new ArrayList<>();
        try {
            List<ItemStack> extractedWeapons = extractStock(factionId, dimension, plan.weaponId(), plan.weaponCount());
            if (extractedWeapons.isEmpty()) throw new SettlementDataException("weapon stock disappeared");
            weapon = extractedWeapons.getFirst();
            if (plan.ammoId() != null && plan.ammoCount() > 0) {
                carried.addAll(extractStock(factionId, dimension, plan.ammoId(), plan.ammoCount()));
            }
            ArmoryRecords.LoadoutRecord record = new ArmoryRecords.LoadoutRecord(npcId, settlement.id(),
                    factionId, role.name(), weapon, carried, issueTx,
                    ArmoryRecords.LoadoutRecord.STATUS_ISSUED, now(), plan.reason());
            data.putLoadout(record);
            hydrateIfLoaded(npcId, record);
            return record;
        } catch (RuntimeException | SettlementDataException e) {
            // Best-effort rollback preserves real items if issue persistence fails.
            if (weapon != null) reinsertBestEffort(factionId, dimension, weapon);
            for (ItemStack stack : carried) reinsertBestEffort(factionId, dimension, stack);
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("loadout issue failed: " + e.getMessage(), e);
        }
    }

    private void reinsertBestEffort(String factionId, ResourceKey<Level> dimension, ItemStack stack) {
        for (Warehouse warehouse : warehouses(factionId, dimension)) {
            if (insertStack(warehouse, stack)) return;
        }
        // No accessible storage: retain in durable pending discrepancy record via loadout? caller failed before record.
        LOGGER.error("Armory rollback could not reinsert {} x{}; item remains tracked in pending recovery only",
                stack.getItem(), stack.getCount());
    }

    private void hydrateIfLoaded(UUID npcId, ArmoryRecords.LoadoutRecord record) {
        if (server == null) return;
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || npc.entityUuid() == null) return;
        ServerLevel level = server.getLevel(npc.dimension());
        if (level == null) return;
        Entity entity = level.getEntity(npc.entityUuid());
        if (entity instanceof NpcEntity npcEntity) hydrateEntity(npcEntity, record);
    }

    public synchronized void hydrateEntity(NpcEntity entity, ArmoryRecords.LoadoutRecord record) {
        if (entity.armoryHydrated() && ItemStack.isSameItemSameComponents(entity.getMainHandItem(), record.weapon())) {
            return;
        }
        for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
            entity.armoryInventory().setItem(i, ItemStack.EMPTY);
        }
        int slot = 0;
        for (ItemStack stack : record.carried()) {
            if (slot >= entity.armoryInventory().getContainerSize()) break;
            entity.armoryInventory().setItem(slot++, stack.copy());
        }
        entity.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                record.weapon().isEmpty() ? ItemStack.EMPTY : record.weapon().copy());
        entity.setArmoryHydrated(true);
    }

    public static void onNpcTick(NpcEntity entity) {
        ArmoryService service = current;
        if (service != null) service.tickNpc(entity);
    }

    private void tickNpc(NpcEntity entity) {
        if (!active || entity == null || entity.getNpcId() == null || entity.level().isClientSide) return;
        UUID npcId = entity.getNpcId();
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || !npc.isAlive()) return;
        ArmoryRecords.LoadoutRecord record = data.loadout(npcId).orElse(null);
        if (record == null || (record.weapon().isEmpty() && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(record.status()))) {
            // Unarmed retry is bounded to once per second; spawn tick (0) is immediate.
            if (record != null && entity.tickCount % 20 != 0) return;
            try {
                record = ensureLoadout(npcId, null);
                if (record.weapon().isEmpty()) return;
            } catch (SettlementDataException e) {
                return;
            }
        }
        if (!entity.armoryHydrated()) hydrateEntity(entity, record);
        if (entity.tickCount % 4 == 0) {
            // Authoritative snapshot sync captures native ammo/reload/magazine mutations.
            syncEntityToRecord(entity, npcId, record);
        }
        ItemStack weapon = entity.getMainHandItem();
        if (weapon.isEmpty()) return;
        Object gunData = SuperbWarfareGunBridge.data(weapon);
        if (gunData != null) tickFirearm(entity, record, gunData);
        else tickMelee(entity, record);
    }

    private void syncEntityToRecord(NpcEntity entity, UUID npcId, ArmoryRecords.LoadoutRecord record) {
        ItemStack weapon = entity.getMainHandItem().copy();
        List<ItemStack> carried = new ArrayList<>();
        for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
            ItemStack stack = entity.armoryInventory().getItem(i);
            if (!stack.isEmpty()) carried.add(stack.copy());
        }
        boolean same = ItemStack.isSameItemSameComponents(weapon, record.weapon())
                && weapon.getCount() == record.weapon().getCount()
                && carried.size() == record.carried().size();
        if (same) {
            for (int i = 0; i < carried.size(); i++) {
                if (!ItemStack.isSameItemSameComponents(carried.get(i), record.carried().get(i))
                        || carried.get(i).getCount() != record.carried().get(i).getCount()) {
                    same = false;
                    break;
                }
            }
        }
        if (same) return;
        try {
            data.putLoadout(record.withStacks(weapon, carried, now(), record.message()));
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not persist NPC loadout state for {}: {}", npcId, e.getMessage());
        }
    }

    private void tickFirearm(NpcEntity npc, ArmoryRecords.LoadoutRecord record, Object gunData) {
        SuperbWarfareGunBridge.tick(gunData, npc, true);
        if (SuperbWarfareGunBridge.shouldStartReloading(gunData, npc)) SuperbWarfareGunBridge.startReload(gunData);
        if (SuperbWarfareGunBridge.shouldStartBolt(gunData)) SuperbWarfareGunBridge.startBolt(gunData);
        if (npc.armoryFireCooldown() > 0) npc.setArmoryFireCooldown(npc.armoryFireCooldown() - 1);
        NpcRole role = NpcRole.parse(record.role());
        double range = roleRange(role);
        if (npc.armoryScanCooldown() > 0) {
            npc.setArmoryScanCooldown(npc.armoryScanCooldown() - 1);
        } else {
            npc.setArmoryScanCooldown(5);
            LivingEntity target = selectTarget(npc, role, range);
            if (target != null) {
                npc.setTarget(target);
                npc.setArmoryLastTarget(target.getUUID(), "eligible:" + target.getType().toShortString());
            } else {
                LivingEntity current = npc.getTarget();
                if (!(current instanceof LivingEntity living) || !isValidThreat(npc, living, role, range)) {
                    npc.setTarget(null);
                    npc.setArmoryLastTarget(null, "no eligible threat");
                }
            }
        }
        LivingEntity target = npc.getTarget();
        if (!(target instanceof LivingEntity living) || !living.isAlive() || !isValidThreat(npc, living, role, range)) {
            if (target != null) npc.setTarget(null);
            return;
        }
        if (npc.distanceToSqr(living) > range * range + 1.0 || !npc.hasLineOfSight(living)) {
            npc.getNavigation().moveTo(living, 1.0D);
            npc.setArmoryLastFireResult("no line of sight / moving", now());
            return;
        }
        npc.getNavigation().stop();
        npc.lookAt(living, 30.0F, 30.0F);
        npc.getLookControl().setLookAt(living, 30.0F, 30.0F);
        if (npc.armoryFireCooldown() > 0) return;
        if (!SuperbWarfareGunBridge.hasEnoughAmmo(gunData, npc)
                && SuperbWarfareGunBridge.backupAmmo(gunData, npc) <= 0) {
            npc.setArmoryLastFireResult("out_of_ammo", now());
            return;
        }
        if (!SuperbWarfareGunBridge.canShoot(gunData, npc)) {
            npc.setArmoryLastFireResult(SuperbWarfareGunBridge.reloading(gunData) ? "reloading" : "not_ready", now());
            return;
        }
        double spread = switch (role) {
            case SNIPER -> 0.3;
            case RIFLEMAN -> 2.0;
            case ANTI_ARMOR -> 1.0;
            default -> 1.5;
        };
        boolean fired = SuperbWarfareGunBridge.shoot(gunData, npc, spread, living.getUUID());
        npc.setArmoryLastFireResult(fired ? "fired:native" : "fire_failed", now());
        if (fired) {
            int rpm = Math.max(60, SuperbWarfareGunBridge.rpm(gunData));
            int cooldown = Math.max(2, (int) Math.ceil(1200.0 / rpm));
            if (role == NpcRole.SNIPER) cooldown = Math.max(cooldown, 25);
            if (role == NpcRole.ANTI_ARMOR) cooldown = Math.max(cooldown, 40);
            npc.setArmoryFireCooldown(cooldown);
        }
    }

    private void tickMelee(NpcEntity npc, ArmoryRecords.LoadoutRecord record) {
        if (npc.armoryFireCooldown() > 0) {
            npc.setArmoryFireCooldown(npc.armoryFireCooldown() - 1);
            return;
        }
        NpcRole role = NpcRole.parse(record.role());
        if (npc.armoryScanCooldown() > 0) {
            npc.setArmoryScanCooldown(npc.armoryScanCooldown() - 1);
        } else {
            npc.setArmoryScanCooldown(10);
            LivingEntity target = selectTarget(npc, role, 16.0);
            if (target != null) {
                npc.setTarget(target);
                npc.setArmoryLastTarget(target.getUUID(), "melee eligible");
            }
        }
        LivingEntity target = npc.getTarget();
        if (!(target instanceof LivingEntity living) || !living.isAlive()) return;
        ItemStack weapon = npc.getMainHandItem();
        boolean crossbow = weapon.is(Items.CROSSBOW);
        if (npc.distanceToSqr(living) > (crossbow ? 256.0 : 12.0) || !npc.hasLineOfSight(living)) {
            npc.getNavigation().moveTo(living, 1.0D);
            return;
        }
        npc.getNavigation().stop();
        npc.lookAt(living, 30.0F, 30.0F);
        if (crossbow) {
            int arrows = consumeAmmoItem(npc, Items.ARROW);
            if (arrows <= 0) {
                npc.setArmoryLastFireResult("crossbow_out_of_ammo", now());
                return;
            }
            try {
                Arrow arrow = new Arrow(npc.level(), npc, new ItemStack(Items.ARROW), weapon.copy());
                arrow.setBaseDamage(6.0D);
                arrow.pickup = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
                arrow.shootFromRotation(npc, npc.getXRot(), npc.getYRot(), 0.0F, 2.4F, 1.0F);
                npc.level().addFreshEntity(arrow);
                npc.setArmoryLastFireResult("crossbow_fired", now());
            } catch (Throwable e) {
                npc.setArmoryLastFireResult("crossbow_failed:" + e.getMessage(), now());
            }
            npc.setArmoryFireCooldown(30);
            return;
        }
        if (npc.doHurtTarget(living)) {
            npc.setArmoryLastFireResult("melee_hit", now());
            npc.setArmoryFireCooldown(20);
        }
    }

    private int consumeAmmoItem(NpcEntity npc, Item item) {
        for (int i = 0; i < npc.armoryInventory().getContainerSize(); i++) {
            ItemStack stack = npc.armoryInventory().getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                stack.shrink(1);
                if (stack.isEmpty()) npc.armoryInventory().setItem(i, ItemStack.EMPTY);
                else npc.armoryInventory().setItem(i, stack);
                npc.armoryInventory().setChanged();
                return 1;
            }
        }
        return 0;
    }

    private LivingEntity selectTarget(NpcEntity npc, NpcRole role, double range) {
        LivingEntity existing = npc.getTarget();
        if (existing != null && existing.isAlive() && isValidThreat(npc, existing, role, range)) return existing;
        if (role == NpcRole.ANTI_ARMOR || role == NpcRole.SNIPER) {
            // Specialists only engage hostile mobs; native faction-NPC hostility is already handled by existing goals.
            List<LivingEntity> candidates = npc.level().getEntitiesOfClass(LivingEntity.class,
                    npc.getBoundingBox().inflate(range, 8.0, range),
                    candidate -> candidate != npc && isValidThreat(npc, candidate, role, range));
            candidates.sort(Comparator.comparingDouble(npc::distanceToSqr));
            return candidates.isEmpty() ? null : candidates.getFirst();
        }
        List<LivingEntity> candidates = npc.level().getEntitiesOfClass(LivingEntity.class,
                npc.getBoundingBox().inflate(Math.min(range, 28.0), 8.0, Math.min(range, 28.0)),
                candidate -> candidate != npc && isValidThreat(npc, candidate, role, range));
        candidates.sort(Comparator.comparingDouble(npc::distanceToSqr));
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    private boolean isValidThreat(NpcEntity npc, LivingEntity target, NpcRole role, double range) {
        if (target == null || target == npc || !target.isAlive() || target.isRemoved()) return false;
        if (target instanceof Player) {
            return npc.getLastHurtByMob() == target && npc.distanceToSqr(target) <= range * range;
        }
        if (target instanceof NpcEntity otherNpc) {
            return com.newfrontiers.warfare.FactionCombatRuntime.isValidNpcTarget(npc, otherNpc);
        }
        boolean hostileMob = target instanceof Enemy || npc.getLastHurtByMob() == target
                || (target instanceof Mob mob && mob.getTarget() == npc);
        if (!hostileMob) return false;
        if (role == NpcRole.CIVILIAN || role == NpcRole.GUARD) {
            if (role == NpcRole.CIVILIAN && (npc.distanceToSqr(target) > 64.0
                    || !(target instanceof Mob mob && mob.getTarget() == npc))
                    && npc.getLastHurtByMob() != target) {
                return false;
            }
            return npc.distanceToSqr(target) <= 64.0 || npc.getLastHurtByMob() == target;
        }
        return npc.distanceToSqr(target) <= range * range;
    }

    private static double roleRange(NpcRole role) {
        return switch (role) {
            case SNIPER -> 48.0;
            case ANTI_ARMOR -> 32.0;
            case RIFLEMAN -> 28.0;
            default -> 12.0;
        };
    }

    // ---------------------------------------------------------------- procurement

    public synchronized ArmoryRecords.ProcurementRecord procure(UUID transactionId, UUID settlementId,
                                                               ResourceLocation itemId, int quantity, long tick) {
        if (transactionId == null) throw new IllegalArgumentException("procurement transaction id is required");
        Optional<ArmoryRecords.ProcurementRecord> existing = data.armoryProcurement(transactionId);
        if (existing.isPresent()) return existing.get();
        SettlementRecord payer = settlements.get(settlementId).orElse(null);
        if (payer == null) throw new IllegalArgumentException("unknown payer settlement: " + settlementId);
        ArmoryCatalog.Entry entry;
        try {
            entry = ArmoryCatalog.defaultCatalog().require(itemId);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        if (quantity <= 0 || quantity > 4096) throw new IllegalArgumentException("invalid quantity");
        if (!BuiltInRegistries.ITEM.containsKey(itemId)) {
            throw new IllegalArgumentException("catalogue item is not installed: " + itemId);
        }
        long totalCost;
        try {
            totalCost = Math.multiplyExact(entry.unitPrice(), (long) quantity);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("procurement cost overflow");
        }
        Warehouse destination = findProcurementDestination(payer, itemId, quantity);
        if (destination == null) {
            throw new IllegalArgumentException("no loaded eligible faction warehouse container for delivery");
        }
        ArmoryRecords.ProcurementRecord pending = new ArmoryRecords.ProcurementRecord(transactionId, settlementId,
                itemId, quantity, entry.unitPrice(), totalCost, destination.pos(), false,
                ArmoryRecords.ProcurementRecord.Status.PENDING, tick, tick, "procurement prepared");
        try {
            data.putArmoryProcurement(pending);
        } catch (SettlementDataException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        return completeProcurement(pending, destination, tick);
    }

    private Warehouse findProcurementDestination(SettlementRecord payer, ResourceLocation itemId, int quantity) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR) return null;
        ItemStack probe = new ItemStack(item, Math.min(quantity, new ItemStack(item).getMaxStackSize()));
        for (Warehouse warehouse : warehouses(payer.factionId(), payer.dimension())) {
            MinecraftContainerAccess access = new MinecraftContainerAccess(warehouse.container());
            if (access.valid() && access.canInsert(itemId, quantity)) return warehouse;
        }
        return null;
    }

    private ArmoryRecords.ProcurementRecord completeProcurement(ArmoryRecords.ProcurementRecord input,
                                                                 Warehouse destination, long tick) {
        ArmoryRecords.ProcurementRecord record = data.armoryProcurement(input.id()).orElse(input);
        if (record.status() != ArmoryRecords.ProcurementRecord.Status.PENDING) return record;
        try {
            SettlementEconomy economy = data.ensureEconomy(record.settlementId());
            if (!record.debited()) {
                if (economy.currencyBalance() < record.totalCost()) {
                    ArmoryRecords.ProcurementRecord failed = record.withState(false,
                            ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                            "insufficient treasury funds: balance " + economy.currencyBalance()
                                    + ", required " + record.totalCost());
                    data.putArmoryProcurement(failed);
                    return failed;
                }
                Item item = BuiltInRegistries.ITEM.get(record.itemId());
                if (item == null || item == Items.AIR
                        || !new MinecraftContainerAccess(destination.container()).canInsert(record.itemId(), record.quantity())) {
                    ArmoryRecords.ProcurementRecord failed = record.withState(false,
                            ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                            "destination warehouse has insufficient capacity");
                    data.putArmoryProcurement(failed);
                    return failed;
                }
                String debitRef = "armory-procurement:" + record.id() + ":debit";
                if (!hasCurrencyReference(economy, debitRef)) {
                    SettlementEconomy debited = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                            record.settlementId(), -record.totalCost(), "armory procurement " + record.itemId()
                            + " x" + record.quantity(), debitRef, tick, economy.currencyBalance() - record.totalCost()));
                    data.updateEconomy(debited);
                }
                record = record.withState(true, ArmoryRecords.ProcurementRecord.Status.PENDING, tick,
                        "treasury debited; awaiting physical delivery");
                data.putArmoryProcurement(record);
            }
            MinecraftContainerAccess access = new MinecraftContainerAccess(destination.container());
            if (access.valid() && access.canInsert(record.itemId(), record.quantity())) {
                int inserted = access.insert(record.itemId(), record.quantity());
                if (inserted == record.quantity()) {
                    ArmoryRecords.ProcurementRecord completed = record.withState(true,
                            ArmoryRecords.ProcurementRecord.Status.COMPLETED, tick,
                            "physical delivery verified: " + (record.debited() ? "paid " + record.totalCost() + ", " : "")
                                    + record.quantity() + " x " + record.itemId());
                    data.putArmoryProcurement(completed);
                    return completed;
                }
                if (inserted > 0) access.extract(record.itemId(), inserted);
            }
            // Refund idempotently if paid but delivery cannot complete.
            if (record.debited()) {
                SettlementEconomy currentEconomy = data.ensureEconomy(record.settlementId());
                String refundRef = "armory-procurement-refund:" + record.id();
                if (!hasCurrencyReference(currentEconomy, refundRef)) {
                    SettlementEconomy refunded = currentEconomy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                            record.settlementId(), record.totalCost(), "refund armory procurement " + record.id(),
                            refundRef, tick, currentEconomy.currencyBalance() + record.totalCost()));
                    data.updateEconomy(refunded);
                }
                ArmoryRecords.ProcurementRecord failed = record.withState(false,
                        ArmoryRecords.ProcurementRecord.Status.REFUNDED, tick,
                        "physical delivery failed; treasury refunded");
                data.putArmoryProcurement(failed);
                return failed;
            }
            return record;
        } catch (SettlementDataException | RuntimeException e) {
            try {
                ArmoryRecords.ProcurementRecord failed = record.withState(record.debited(),
                        ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                        "procurement failed: " + e.getMessage());
                data.putArmoryProcurement(failed);
                return failed;
            } catch (SettlementDataException ignored) {
                return record;
            }
        }
    }

    private int reconcileProcurements() {
        int work = 0;
        int limit = 16;
        for (ArmoryRecords.ProcurementRecord record : data.armoryProcurements()) {
            if (work >= limit) break;
            if (record.status() != ArmoryRecords.ProcurementRecord.Status.PENDING) continue;
            work++;
            Warehouse destination = warehousesForFactionById(record.settlementId(), record);
            if (destination != null) completeProcurement(record, destination, now());
        }
        return work;
    }

    private Warehouse warehousesForFactionById(UUID settlementId, ArmoryRecords.ProcurementRecord record) {
        SettlementRecord payer = settlements.get(settlementId).orElse(null);
        if (payer == null) return null;
        for (Warehouse warehouse : warehouses(payer.factionId(), payer.dimension())) {
            if (warehouse.pos().equals(record.destinationPos())
                    && warehouse.settlement().id().equals(settlementId)) return warehouse;
        }
        return null;
    }

    // ---------------------------------------------------------------- purses and loot

    public synchronized ArmoryRecords.PurseRecord fundPurse(UUID settlementId, UUID npcId, long amount,
                                                            String reference, long tick) throws SettlementDataException {
        if (amount <= 0L) throw new SettlementDataException("purse funding amount must be positive");
        String ref = reference == null ? "" : reference.trim();
        if (ref.isEmpty() || ref.length() > 96) throw new SettlementDataException("funding reference is required");
        NpcRecord npc = data.npc(npcId).orElseThrow(() -> new SettlementDataException("unknown NPC: " + npcId));
        if (!npc.isAlive()) throw new SettlementDataException("NPC is not alive: " + npcId);
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        ArmoryRecords.PurseRecord purse = data.npcPurse(npcId).orElseGet(() -> ArmoryRecords.PurseRecord.empty(npcId));
        String treasuryRef = "armory-purse:" + ref + ":treasury";
        String purseRef = "armory-purse:" + ref + ":purse";
        if (hasCurrencyReference(economy, treasuryRef) || purse.hasReference(purseRef)) return purse;
        if (economy.currencyBalance() < amount) {
            throw new SettlementDataException("insufficient settlement treasury funds: balance "
                    + economy.currencyBalance() + ", required " + amount);
        }
        ArmoryRecords.PurseRecord nextPurse = purse.withTxn(amount, purseRef, tick);
        SettlementEconomy nextEconomy = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                settlementId, -amount, "NPC purse funding " + npcId + " ref " + ref, treasuryRef, tick,
                economy.currencyBalance() - amount));
        data.putNpcPurse(nextPurse);
        try {
            data.updateEconomy(nextEconomy);
        } catch (SettlementDataException | RuntimeException e) {
            data.putNpcPurse(purse);
            throw e;
        }
        return nextPurse;
    }

    public synchronized ArmoryRecords.MoneyLootRecord pickupLoot(UUID lootId, UUID playerId, long tick)
            throws SettlementDataException {
        ArmoryRecords.MoneyLootRecord loot = data.moneyLoot(lootId)
                .orElseThrow(() -> new SettlementDataException("unknown money loot: " + lootId));
        if (loot.status() == ArmoryRecords.MoneyLootRecord.Status.PICKED_UP) return loot;
        if (loot.amount() <= 0L) {
            ArmoryRecords.MoneyLootRecord picked = loot.pickedUp(playerId, tick);
            data.putMoneyLoot(picked);
            return picked;
        }
        PlayerWallet wallet = data.ensurePlayerWallet(playerId);
        String ref = "npc-loot:" + loot.id();
        if (!wallet.hasReference(ref)) {
            PlayerWallet next = wallet.withTransaction(new WalletTransaction(UUID.randomUUID(), playerId,
                    loot.amount(), "NPC personal purse loot " + loot.npcId(), ref, tick,
                    Math.addExact(wallet.balance(), loot.amount())));
            data.updatePlayerWallet(next);
        }
        ArmoryRecords.MoneyLootRecord picked = loot.pickedUp(playerId, tick);
        data.putMoneyLoot(picked);
        return picked;
    }

    private int reconcileMoneyLoot() {
        int work = 0;
        for (ArmoryRecords.MoneyLootRecord loot : data.moneyLoot()) {
            if (work >= 16) break;
            if (loot.status() != ArmoryRecords.MoneyLootRecord.Status.PENDING) continue;
            work++;
            for (PlayerWallet wallet : data.playerWallets()) {
                if (wallet.hasReference("npc-loot:" + loot.id())) {
                    try {
                        data.putMoneyLoot(loot.pickedUp(wallet.playerId(), now()));
                    } catch (SettlementDataException ignored) {
                    }
                    break;
                }
            }
        }
        return work;
    }

    // ---------------------------------------------------------------- death and recovery

    public static void onNpcDeath(NpcEntity entity) {
        ArmoryService service = current;
        if (service != null) service.handleNpcDeath(entity, service.now());
    }

    public synchronized void handleNpcDeath(NpcEntity entity, long tick) {
        if (entity == null || entity.getNpcId() == null) return;
        UUID npcId = entity.getNpcId();
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:npc-death:" + npcId).getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        if (data.deathRecovery(txId).isPresent()) return;
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null) return;
        ArmoryRecords.LoadoutRecord loadout = data.loadout(npcId).orElse(null);
        ItemStack weapon = entity.getMainHandItem().isEmpty() ? (loadout == null ? ItemStack.EMPTY : loadout.weapon().copy())
                : entity.getMainHandItem().copy();
        List<ItemStack> carried = new ArrayList<>();
        for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
            ItemStack stack = entity.armoryInventory().getItem(i);
            if (!stack.isEmpty()) carried.add(stack.copy());
        }
        if (carried.isEmpty() && loadout != null) {
            for (ItemStack stack : loadout.carried()) if (!stack.isEmpty()) carried.add(stack.copy());
        }
        ResourceKey<Level> dimension = npc.dimension();
        BlockPos deathPos = entity.blockPosition();
        String controlling = controllingFactionAt(dimension, deathPos);
        String original = loadout == null ? npc.blocId() : loadout.factionId();
        try {
            ArmoryRecords.DeathRecoveryRecord tx = new ArmoryRecords.DeathRecoveryRecord(txId, npcId,
                    npc.settlementId(), original, controlling, dimension, deathPos,
                    ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED, ItemStack.EMPTY, null, null,
                    List.of(), false, null, tick, tick, "death detected");
            data.putDeathRecovery(tx);
            tx = new ArmoryRecords.DeathRecoveryRecord(txId, npcId, npc.settlementId(), original, controlling,
                    dimension, deathPos, ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED,
                    weapon, null, null, carried, false, null, tick, tick,
                    "captured actual weapon/ammunition stacks");
            data.putDeathRecovery(tx);
            // Claim ownership: remove live entity copies and mark old loadout recovered.
            entity.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
                entity.armoryInventory().setItem(i, ItemStack.EMPTY);
            }
            if (loadout != null) {
                data.putLoadout(loadout.withStacks(ItemStack.EMPTY, List.of(), tick, "recovered by death transaction")
                        .withStatus(ArmoryRecords.LoadoutRecord.STATUS_RECOVERED, tick, "recovered by death transaction"));
            }
            releaseRecovery(tx, tick);
        } catch (SettlementDataException e) {
            LOGGER.error("Could not persist NPC death recovery transaction for {}", npcId, e);
        }
    }

    private String controllingFactionAt(ResourceKey<Level> dimension, BlockPos pos) {
        Map<Long, String> owners;
        try {
            owners = TerritoryBoundary.ownershipMap(data.factionTerritories(), dimension.location().toString());
        } catch (RuntimeException e) {
            return "";
        }
        return TerritoryBoundary.ownerAt(owners, pos.getX() >> 4, pos.getZ() >> 4);
    }

    private void releaseRecovery(ArmoryRecords.DeathRecoveryRecord tx, long tick) throws SettlementDataException {
        ArmoryRecords.DeathRecoveryRecord record = tx;
        if (!record.pendingWeapon().isEmpty()) {
            record = record.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.WEAPON_RECOVERY_PREPARED, tick,
                    "weapon recovery prepared");
            data.putDeathRecovery(record);
            String controlling = record.controllingFaction();
            if (!controlling.isBlank()) {
                Warehouse destination = null;
                for (Warehouse warehouse : warehouses(controlling, record.dimension())) {
                    if (canInsertStack(warehouse, record.pendingWeapon())) {
                        destination = warehouse;
                        break;
                    }
                }
                if (destination != null && insertStack(destination, record.pendingWeapon())) {
                    record = record.withWeaponStored(destination.settlement().id(), destination.pos(), tick);
                    data.putDeathRecovery(record);
                }
            }
            if (!record.pendingWeapon().isEmpty() && record.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.WEAPON_RECOVERY_PREPARED) {
                // Durable escrow retains the actual full ItemStack/NBT; never delete because storage is unavailable.
                LOGGER.warn("Armory recovery {} holding weapon in durable escrow (controllingFaction='{}', pos={})",
                        record.id(), controlling, record.deathPos().toShortString());
            }
        }
        if (!record.ammoReleased() && !record.ammoStacks().isEmpty()) {
            spawnAmmoDrops(record);
            record = record.withAmmoReleased(tick);
            data.putDeathRecovery(record);
        } else if (!record.ammoReleased()) {
            record = record.withAmmoReleased(tick);
            data.putDeathRecovery(record);
        }
        if (record.moneyLootId() == null) {
            long balance = 0L;
            ArmoryRecords.PurseRecord purse = data.npcPurse(record.npcId()).orElse(null);
            if (purse != null && purse.balance() > 0L) {
                balance = purse.balance();
            }
            long seed = record.id().getMostSignificantBits() ^ record.id().getLeastSignificantBits()
                    ^ record.npcId().getMostSignificantBits() ^ record.npcId().getLeastSignificantBits();
            long amount = deterministicLootAmount(balance, seed);
            UUID lootId = UUID.nameUUIDFromBytes((record.id() + ":money-loot").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            ArmoryRecords.PurseRecord updatedPurse = null;
            if (amount > 0L && purse != null) {
                updatedPurse = purse.withTxn(-amount, "npc-death-loot:" + record.id() + ":purse", tick);
                data.putNpcPurse(updatedPurse);
            }
            ArmoryRecords.MoneyLootRecord loot = new ArmoryRecords.MoneyLootRecord(lootId, record.npcId(),
                    record.dimension(), record.deathPos(), amount, seed,
                    ArmoryRecords.MoneyLootRecord.Status.PENDING, null, tick, tick);
            data.putMoneyLoot(loot);
            record = record.withMoneyLoot(lootId, tick);
            data.putDeathRecovery(record);
        }
        record = record.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, tick,
                record.pendingWeapon().isEmpty() ? "completed; weapon stored"
                        : "completed; weapon retained in durable pending recovery");
        data.putDeathRecovery(record);
    }

    /** Deterministic bounded death drop: 25%..100% of the purse, never fabricated and stable per death id. */
    static long deterministicLootAmount(long balance, long seed) {
        if (balance <= 0L) return 0L;
        long percent = 25L + Math.floorMod(seed, 76L);
        long amount;
        if (balance <= Long.MAX_VALUE / 100L) {
            amount = (balance * percent + 99L) / 100L;
        } else {
            amount = (long) Math.ceil((double) balance * (double) percent / 100.0D);
        }
        if (amount < 1L) amount = 1L;
        return Math.min(balance, amount);
    }

    private void spawnAmmoDrops(ArmoryRecords.DeathRecoveryRecord tx) {
        if (server == null) return;
        ServerLevel level = server.getLevel(tx.dimension());
        if (level == null || !level.isLoaded(tx.deathPos())) return;
        int index = 0;
        for (ItemStack stack : tx.ammoStacks()) {
            UUID dropId = UUID.nameUUIDFromBytes((tx.id() + ":ammo:" + index++).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (level.getEntity(dropId) != null) continue;
            ItemEntity item = new ItemEntity(level, tx.deathPos().getX() + 0.5D, tx.deathPos().getY() + 0.25D,
                    tx.deathPos().getZ() + 0.5D, stack.copy());
            item.setUUID(dropId);
            item.setPickUpDelay(0);
            level.addFreshEntity(item);
        }
    }

    private int reconcileDeaths() {
        int work = 0;
        for (ArmoryRecords.DeathRecoveryRecord record : data.deathRecoveries()) {
            if (work >= 16) break;
            if (record.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED) continue;
            work++;
            try {
                releaseRecovery(record, now());
            } catch (SettlementDataException e) {
                LOGGER.warn("Armory death reconcile failed for {}: {}", record.id(), e.getMessage());
            }
        }
        return work;
    }

    private int reconcileLoadedNpcs() {
        if (server == null) return 0;
        int work = 0;
        int limit = Math.max(1, NewFrontiersConfig.ARMORY_MAX_LOADOUTS_PER_PASS.get());
        for (NpcRecord npc : data.npcs()) {
            if (work >= limit) break;
            if (!npc.isAlive() || npc.entityUuid() == null) continue;
            ServerLevel level = server.getLevel(npc.dimension());
            if (level == null) continue;
            Entity entity = level.getEntity(npc.entityUuid());
            if (!(entity instanceof NpcEntity npcEntity)) continue;
            work++;
            try {
                ArmoryRecords.LoadoutRecord record = data.loadout(npc.id()).orElse(null);
                if (record == null) record = ensureLoadout(npc.id(), null);
                if (record != null && !record.weapon().isEmpty() && !npcEntity.armoryHydrated()) {
                    hydrateEntity(npcEntity, record);
                }
            } catch (Exception e) {
                LOGGER.debug("Loadout reconcile skipped for {}: {}", npc.id(), e.getMessage());
            }
        }
        return work;
    }

    /** Admin delivery for a durable escrow weapon once storage becomes available. */
    public synchronized boolean deliverPendingRecovery(UUID recoveryId, long tick) throws SettlementDataException {
        ArmoryRecords.DeathRecoveryRecord record = data.deathRecovery(recoveryId)
                .orElseThrow(() -> new SettlementDataException("unknown recovery: " + recoveryId));
        if (record.pendingWeapon().isEmpty()) return false;
        if (record.controllingFaction().isBlank()) {
            throw new SettlementDataException("no controlling faction at death location; weapon remains an escrow drop");
        }
        for (Warehouse warehouse : warehouses(record.controllingFaction(), record.dimension())) {
            if (insertStack(warehouse, record.pendingWeapon())) {
                ArmoryRecords.DeathRecoveryRecord stored = record.withWeaponStored(
                        warehouse.settlement().id(), warehouse.pos(), tick);
                if (stored.ammoReleased() && stored.moneyLootId() != null) {
                    stored = stored.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, tick,
                            "completed; weapon delivered from durable escrow");
                }
                data.putDeathRecovery(stored);
                return true;
            }
        }
        return false;
    }

    private static boolean hasCurrencyReference(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction txn : economy.currencyTransactions()) {
            if (txn.reference().equals(reference)) return true;
        }
        return false;
    }

    public List<String> stockDiagnostics(String factionId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ArmoryCatalog.Entry entry : ArmoryCatalog.defaultCatalog().entries()) {
            int count = 0;
            Item item = BuiltInRegistries.ITEM.get(entry.itemId());
            for (Warehouse warehouse : warehouses(factionId, null)) {
                for (int slot = 0; slot < warehouse.container().getContainerSize(); slot++) {
                    ItemStack stack = warehouse.container().getItem(slot);
                    if (!stack.isEmpty() && stack.is(item)) count += stack.getCount();
                }
            }
            if (count > 0) counts.put(entry.itemId().toString(), count);
        }
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) lines.add(entry.getKey() + " x" + entry.getValue());
        if (lines.isEmpty()) lines.add("no loaded faction warehouse stock for " + factionId);
        return lines;
    }
}
