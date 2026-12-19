// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.WarehouseReservations;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.economy.WalletTransaction;
import com.newfrontiers.economy.catalog.CataloguePricing;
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
    private int procurementCursor;
    private int moneyLootCursor;
    private int deathCursor;
    private int npcCursor;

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

    public synchronized CentralWarehouse registerDiagnosticWarehouse(UUID settlementId, BlockPos pos)
            throws SettlementDataException {
        if (server == null || settlementId == null || pos == null) {
            throw new SettlementDataException("diagnostic warehouse registration requires server, settlement and position");
        }
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.isSettlementDestroyed(settlementId) || data.isSettlementLiquidating(settlementId)) {
            throw new SettlementDataException("cannot register diagnostic warehouse for destroyed/liquidating settlement");
        }
        if (data.centralWarehouse(settlementId).isPresent()) {
            throw new SettlementDataException("settlement already has a central warehouse; diagnostic registration refuses to overwrite it");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null || !level.isLoaded(pos)) {
            throw new SettlementDataException("warehouse position chunk is not loaded: " + pos.toShortString());
        }
        if (!(level.getBlockEntity(pos) instanceof Container)) {
            throw new SettlementDataException("no physical container block entity at " + pos.toShortString());
        }
        CentralWarehouse warehouse = new CentralWarehouse(settlement.id(),
                ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                level.dimension(), pos.immutable(), List.of(pos.immutable()), CentralWarehouse.Status.ACTIVE,
                "diagnostic physical military-equipment warehouse container", now());
        data.putCentralWarehouse(warehouse);
        return warehouse;
    }

    public int countStock(String factionId, ResourceKey<Level> preferredDimension, ResourceLocation itemId) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR) return 0;
        Map<WarehouseReservations.Key, Long> reservations = WarehouseReservations.snapshot(data);
        int total = 0;
        for (Warehouse warehouse : warehouses(factionId, preferredDimension)) {
            int physical = 0;
            for (int slot = 0; slot < warehouse.container().getContainerSize(); slot++) {
                ItemStack stack = warehouse.container().getItem(slot);
                if (!stack.isEmpty() && stack.is(item)) physical += stack.getCount();
            }
            String dimension = warehouse.level().dimension().location().toString();
            long reserved = WarehouseReservations.reservedForItem(reservations, dimension, warehouse.pos(), itemId);
            total += (int) WarehouseReservations.available(physical, reserved);
        }
        return total;
    }

    private List<ItemStack> extractStock(String factionId, ResourceKey<Level> preferredDimension,
                                          ResourceLocation itemId, int requested) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR || requested <= 0) return List.of();
        Map<WarehouseReservations.Key, Long> reservations = WarehouseReservations.snapshot(data);
        List<ItemStack> extracted = new ArrayList<>();
        int remaining = requested;
        for (Warehouse warehouse : warehouses(factionId, preferredDimension)) {
            if (remaining <= 0) break;
            Container container = warehouse.container();
            int physical = 0;
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty() && stack.is(item)) physical += stack.getCount();
            }
            String dimension = warehouse.level().dimension().location().toString();
            long reserved = WarehouseReservations.reservedForItem(reservations, dimension, warehouse.pos(), itemId);
            int allowed = (int) Math.min(remaining, WarehouseReservations.available(physical, reserved));
            if (allowed <= 0) continue;
            int takenHere = 0;
            for (int slot = 0; slot < container.getContainerSize() && takenHere < allowed; slot++) {
                ItemStack stack = container.getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(allowed - takenHere, stack.getCount());
                ItemStack moved = stack.copyWithCount(take);
                if (take >= stack.getCount()) container.setItem(slot, ItemStack.EMPTY);
                else container.setItem(slot, stack.copyWithCount(stack.getCount() - take));
                extracted.add(moved);
                takenHere += take;
                remaining -= take;
            }
            container.setChanged();
        }
        return extracted;
    }

    private int insertStackCount(Warehouse warehouse, ItemStack original) {
        if (warehouse == null || original == null || original.isEmpty()) return 0;
        Container container = warehouse.container();
        int remaining = original.getCount();
        int inserted = 0;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack existing = container.getItem(slot);
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, original)
                    && existing.getCount() < existing.getMaxStackSize()) {
                int move = Math.min(remaining, existing.getMaxStackSize() - existing.getCount());
                if (move <= 0) continue;
                ItemStack merged = existing.copyWithCount(existing.getCount() + move);
                if (!container.canPlaceItem(slot, merged)) continue;
                container.setItem(slot, merged);
                remaining -= move;
                inserted += move;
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
            inserted += placed.getCount();
        }
        if (inserted > 0) container.setChanged();
        return inserted;
    }

    private boolean insertStack(Warehouse warehouse, ItemStack original) {
        if (warehouse == null || original == null || original.isEmpty()) return false;
        return insertStackCount(warehouse, original) == original.getCount();
    }

    /** Inserts as much as possible into one settlement's loaded warehouse containers. */
    private ItemStack insertIntoWarehouses(UUID settlementId, ResourceKey<Level> dimension, ItemStack stack) {
        if (stack == null || stack.isEmpty() || settlementId == null) return stack == null ? ItemStack.EMPTY : stack;
        List<Warehouse> targets = new ArrayList<>();
        SettlementRecord settlement = settlements.get(settlementId).orElse(null);
        CentralWarehouse warehouse = data.centralWarehouse(settlementId).orElse(null);
        if (settlement != null && dimension != null && dimension.equals(settlement.dimension())
                && warehouse != null
                && (warehouse.status() == CentralWarehouse.Status.ACTIVE
                        || warehouse.status() == CentralWarehouse.Status.RELOCATED)
                && warehouse.dimension().equals(settlement.dimension())) {
            ServerLevel level = server == null ? null : server.getLevel(warehouse.dimension());
            if (level != null) {
                int limit = Math.min(MAX_CONTAINERS_PER_WAREHOUSE, warehouse.containers().size());
                for (int i = 0; i < limit; i++) {
                    BlockPos pos = warehouse.containers().get(i);
                    if (!level.isLoaded(pos)) continue;
                    if (level.getBlockEntity(pos) instanceof Container container) {
                        targets.add(new Warehouse(level, settlement, pos.immutable(), container));
                    }
                }
            }
        }
        int remaining = stack.getCount();
        for (Warehouse target : targets) {
            if (remaining <= 0) break;
            remaining -= insertStackCount(target, stack.copyWithCount(remaining));
        }
        return remaining <= 0 ? ItemStack.EMPTY : stack.copyWithCount(remaining);
    }

    /** Inserts as much as possible across faction warehouses and returns the uninserted remainder. */
    private ItemStack insertIntoWarehouses(String factionId, ResourceKey<Level> dimension, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
        int remaining = stack.getCount();
        for (Warehouse warehouse : warehouses(factionId, dimension)) {
            if (remaining <= 0) break;
            int inserted = insertStackCount(warehouse, stack.copyWithCount(remaining));
            remaining -= inserted;
        }
        return remaining <= 0 ? ItemStack.EMPTY : stack.copyWithCount(remaining);
    }

    /** Inserts each stack exactly; returns the list of uninserted remainder stacks and logs loss risk. */
    private List<ItemStack> reinsertBestEffort(String factionId, ResourceKey<Level> dimension,
            List<ItemStack> stacks) {
        List<ItemStack> remainder = new ArrayList<>();
        if (stacks == null) return remainder;
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            ItemStack left = insertIntoWarehouses(factionId, dimension, stack);
            if (!left.isEmpty()) {
                LOGGER.error("Armory rollback could not reinsert {} x{}; remainder preserved for caller",
                        left.getItem(), left.getCount());
                remainder.add(left);
            }
        }
        return remainder;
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
        if (NpcRole.isRailwayMaintainer(npc.professionId())) {
            if (existing != null && existing.weapon().isEmpty()
                    && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(existing.status())
                    && NpcRole.CIVILIAN.name().equals(existing.role())) {
                clearHydratedEntity(npcId);
                return existing;
            }
            List<ItemStack> remainder = List.of();
            if (existing != null && (!existing.weapon().isEmpty() || !existing.carried().isEmpty())) {
                remainder = reclaimIssuedLoadout(npcId);
            }
            clearHydratedEntity(npcId);
            ArmoryRecords.LoadoutRecord unarmed;
            if (remainder.isEmpty()) {
                unarmed = new ArmoryRecords.LoadoutRecord(npcId,
                        settlement.id(), settlement.factionId(), NpcRole.CIVILIAN.name(), ItemStack.EMPTY,
                        List.of(), null, ArmoryRecords.LoadoutRecord.STATUS_ISSUED, now(),
                        "railway maintainer is non-combat; no loadout issued");
            } else {
                // Never discard gear that could not be returned to a warehouse; retain it as
                // recorded carried remainder without arming the maintainer's main hand.
                unarmed = new ArmoryRecords.LoadoutRecord(npcId,
                        settlement.id(), settlement.factionId(), NpcRole.CIVILIAN.name(), ItemStack.EMPTY,
                        remainder, null, ArmoryRecords.LoadoutRecord.STATUS_PENDING_DISCREPANCY, now(),
                        "railway maintainer converted to non-combat; unreturned gear retained for recovery");
            }
            data.putLoadout(unarmed);
            return unarmed;
        }
        if (existing != null && !existing.weapon().isEmpty() && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(existing.status())) {
            hydrateIfLoaded(npcId, existing);
            return existing;
        }
        NpcRole professionRole = NpcRole.fromProfession(npc.professionId());
        NpcRole role = roleOverride != null ? roleOverride
                : existing != null
                        ? (existing.weapon().isEmpty() && !NpcRole.parse(existing.role()).equals(professionRole)
                                ? professionRole : NpcRole.parse(existing.role()))
                        : professionRole;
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
            // Exact rollback preserves real items if issue persistence fails.
            List<ItemStack> toReturn = new ArrayList<>();
            if (weapon != null && !weapon.isEmpty()) toReturn.add(weapon);
            for (ItemStack stack : carried) if (stack != null && !stack.isEmpty()) toReturn.add(stack);
            List<ItemStack> remainder = reinsertBestEffort(factionId, dimension, toReturn);
            if (!remainder.isEmpty()) {
                try {
                    ArmoryRecords.LoadoutRecord pending = new ArmoryRecords.LoadoutRecord(npcId,
                            settlement.id(), factionId, role.name(), ItemStack.EMPTY, remainder, issueTx,
                            ArmoryRecords.LoadoutRecord.STATUS_PENDING_DISCREPANCY, now(),
                            "loadout rollback remainder retained for recovery");
                    data.putLoadout(pending);
                } catch (SettlementDataException | RuntimeException persistError) {
                    LOGGER.error("Could not persist armory rollback discrepancy for {}: {}", npcId,
                            persistError.getMessage());
                    e.addSuppressed(persistError);
                }
            }
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("loadout issue failed: " + e.getMessage(), e);
        }
    }

    /**
     * Removes a loadout record after returning its weapon and carried stacks to faction warehouses.
     * Returns any unreturned remainder stacks so the caller can drop/persist them deterministically.
     */
    public synchronized List<ItemStack> reclaimIssuedLoadout(UUID npcId) {
        if (npcId == null) return List.of();
        ArmoryRecords.LoadoutRecord loadout = data.loadout(npcId).orElse(null);
        if (loadout == null) return List.of();
        NpcRecord npc = data.npc(npcId).orElse(null);
        ResourceKey<Level> dimension = npc == null ? null : npc.dimension();
        List<ItemStack> stacks = new ArrayList<>();
        if (!loadout.weapon().isEmpty()) stacks.add(loadout.weapon().copy());
        for (ItemStack stack : loadout.carried()) {
            if (stack != null && !stack.isEmpty()) stacks.add(stack.copy());
        }
        List<ItemStack> remainingStacks = new ArrayList<>();
        // Prefer returning issued equipment to the settlement that issued it, then other faction stock.
        for (ItemStack stack : stacks) {
            ItemStack left = insertIntoWarehouses(loadout.settlementId(), dimension, stack);
            if (!left.isEmpty()) remainingStacks.add(left);
        }
        List<ItemStack> remainder = reinsertBestEffort(loadout.factionId(), dimension, remainingStacks);
        data.removeLoadout(npcId);
        return List.copyOf(remainder);
    }

    /**
     * Reclaims any pending weapon/ammunition from a death-recovery record before its owning NPC is
     * administratively deleted, returning unplaceable remainder stacks to the caller.
     */
    public synchronized List<ItemStack> reclaimRecoveryForDeletion(UUID recoveryId, long tick) {
        if (recoveryId == null) return List.of();
        ArmoryRecords.DeathRecoveryRecord record = data.deathRecovery(recoveryId).orElse(null);
        if (record == null) return List.of();
        List<ItemStack> stacks = new ArrayList<>();
        if (!record.pendingWeapon().isEmpty()) stacks.add(record.pendingWeapon().copy());
        for (ItemStack stack : record.ammoStacks()) {
            if (stack != null && !stack.isEmpty()) stacks.add(stack.copy());
        }
        List<ItemStack> remainder = new ArrayList<>();
        for (ItemStack stack : stacks) {
            ItemStack left = stack;
            if (!record.controllingFaction().isBlank()) {
                left = insertIntoWarehouses(record.controllingFaction(), record.dimension(), left);
            }
            if (!left.isEmpty() && record.settlementId() != null) {
                left = insertIntoWarehouses(record.settlementId(), record.dimension(), left);
            }
            if (!left.isEmpty()) remainder.add(left);
        }
        data.removeDeathRecovery(recoveryId);
        return List.copyOf(remainder);
    }

    private void clearHydratedEntity(UUID npcId) {
        if (server == null) return;
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null || npc.entityUuid() == null) return;
        ServerLevel level = server.getLevel(npc.dimension());
        if (level == null) return;
        Entity entity = level.getEntity(npc.entityUuid());
        if (entity instanceof NpcEntity npcEntity) {
            for (int i = 0; i < npcEntity.armoryInventory().getContainerSize(); i++) {
                npcEntity.armoryInventory().setItem(i, ItemStack.EMPTY);
            }
            npcEntity.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            npcEntity.setArmoryHydrated(true);
        }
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
        if (entity.isPassenger()) return; // seated vehicle driver: native vehicle control owns behavior
        if (NpcRole.isRailwayMaintainer(npc.professionId())) {
            ArmoryRecords.LoadoutRecord record = data.loadout(npcId).orElse(null);
            boolean compliant = record != null && record.weapon().isEmpty()
                    && NpcRole.CIVILIAN.name().equals(record.role())
                    && (record.carried().isEmpty()
                            ? ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(record.status())
                            : ArmoryRecords.LoadoutRecord.STATUS_PENDING_DISCREPANCY.equals(record.status()));
            boolean dirtyEntity = !entity.getMainHandItem().isEmpty() || !entity.armoryInventory().isEmpty();
            if (!compliant || dirtyEntity) {
                try {
                    ensureLoadout(npcId, null);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.debug("Railway maintainer disarm skipped for {}: {}", npcId, e.getMessage());
                }
            }
            return;
        }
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
        if (npc.armoryFireCooldown() > 0) npc.setArmoryFireCooldown(npc.armoryFireCooldown() - 1);
        NpcRole role = NpcRole.parse(record.role());
        ItemStack weapon = npc.getMainHandItem();
        if (npc.armoryScanCooldown() > 0) {
            npc.setArmoryScanCooldown(npc.armoryScanCooldown() - 1);
        } else {
            // All target acquisition goes through the single bounded visibility scheduler.
            TargetAcquisition acquisition = acquireTarget(npc, role);
            npc.setArmoryScanCooldown(acquisition.deferred() ? 1 : 20);
            if (acquisition.target() != null) {
                npc.setTarget(acquisition.target());
                npc.setArmoryLastTarget(acquisition.target().getUUID(),
                        "eligible:" + acquisition.target().getType().toShortString());
            } else if (!acquisition.deferred()) {
                LivingEntity current = npc.getTarget();
                if (!(current instanceof LivingEntity living) || !isValidThreat(npc, living, role)) {
                    npc.setTarget(null);
                    npc.setArmoryLastTarget(null, "no eligible threat");
                }
            }
        }
        LivingEntity target = npc.getTarget();
        if (!(target instanceof LivingEntity living) || !living.isAlive()
                || !isValidThreat(npc, living, role)) {
            if (target != null) npc.setTarget(null);
            investigateSharedContact(npc);
            return;
        }
        if (!com.newfrontiers.warfare.WeaponRangeRegistry.withinEngagementRange(npc, living, weapon)) {
            npc.getNavigation().moveTo(living, 1.0D);
            npc.setArmoryLastFireResult("out_of_range", now());
            return;
        }
        if (!com.newfrontiers.warfare.FactionWarfareService.hasVisualLineOfSight(npc, living)) {
            npc.getNavigation().moveTo(living, 1.0D);
            npc.setArmoryLastFireResult("no line of sight / moving", now());
            return;
        }
        // Native SW state advances only with a valid in-range, visible target, so rejected
        // out-of-range shots cannot reload, bolt, consume reserve ammunition or spawn projectiles.
        SuperbWarfareGunBridge.tick(gunData, npc, true);
        if (SuperbWarfareGunBridge.shouldStartReloading(gunData, npc)) SuperbWarfareGunBridge.startReload(gunData);
        if (SuperbWarfareGunBridge.shouldStartBolt(gunData)) SuperbWarfareGunBridge.startBolt(gunData);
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

    private record TargetAcquisition(LivingEntity target, boolean deferred) {
    }

    private void investigateSharedContact(NpcEntity npc) {
        com.newfrontiers.warfare.FactionWarfareService.current()
                .flatMap(service -> service.contactForNpc(npc))
                .ifPresent(contact -> {
                    BlockPos pos = contact.lastKnownPosition();
                    if (npc.level().isLoaded(pos) && npc.distanceToSqr(pos.getX() + 0.5, pos.getY(),
                            pos.getZ() + 0.5) > 4.0) {
                        npc.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.0D);
                        npc.setArmoryLastFireResult("investigating shared contact", now());
                    }
                });
    }

    /** Target acquisition through the single bounded visibility scheduler; no independent scans. */
    private TargetAcquisition acquireTarget(NpcEntity npc, NpcRole role) {
        LivingEntity existing = npc.getTarget();
        if (existing != null && existing.isAlive() && isValidThreat(npc, existing, role)) {
            return new TargetAcquisition(existing, false);
        }
        com.newfrontiers.warfare.FactionWarfareService service =
                com.newfrontiers.warfare.FactionWarfareService.current().orElse(null);
        if (service == null) return new TargetAcquisition(null, false);
        var result = service.scanForHostile(npc);
        if (result.visible()) return new TargetAcquisition(result.target(), false);
        if (result.deferred()) return new TargetAcquisition(null, true);
        // Non-NPC threats (players, hostile mobs, hostile caravans) stay centrally budgeted/cached.
        var nonNpc = service.scanForNonNpcThreat(npc,
                candidate -> isValidThreat(npc, candidate, role),
                com.newfrontiers.warfare.FactionWarfareService.DETECTION_RADIUS);
        if (nonNpc.visible()) return new TargetAcquisition(nonNpc.target(), false);
        if (nonNpc.deferred()) return new TargetAcquisition(null, true);
        var shared = service.contactForNpc(npc);
        if (shared.isPresent() && npc.level() instanceof ServerLevel serverLevel) {
            Entity resolved = serverLevel.getEntity(shared.get().targetEntityId());
            if (resolved instanceof LivingEntity living && living.isAlive() && isValidThreat(npc, living, role)
                    && com.newfrontiers.warfare.FactionWarfareService.hasVisualLineOfSight(npc, living)) {
                return new TargetAcquisition(living, false);
            }
        }
        return new TargetAcquisition(null, false);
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
            TargetAcquisition acquisition = acquireTarget(npc, role);
            npc.setArmoryScanCooldown(acquisition.deferred() ? 1 : 20);
            if (acquisition.target() != null) {
                npc.setTarget(acquisition.target());
                npc.setArmoryLastTarget(acquisition.target().getUUID(), "melee eligible");
            }
        }
        LivingEntity target = npc.getTarget();
        if (!(target instanceof LivingEntity living) || !living.isAlive()
                || !isValidThreat(npc, living, role)) {
            if (target != null) npc.setTarget(null);
            return;
        }
        ItemStack weapon = npc.getMainHandItem();
        boolean crossbow = weapon.is(Items.CROSSBOW);
        boolean bow = weapon.is(Items.BOW);
        if (!com.newfrontiers.warfare.WeaponRangeRegistry.withinEngagementRange(npc, living, weapon)) {
            npc.getNavigation().moveTo(living, 1.0D);
            npc.setArmoryLastFireResult("out_of_range", now());
            return;
        }
        if (!com.newfrontiers.warfare.FactionWarfareService.hasVisualLineOfSight(npc, living)) {
            npc.getNavigation().moveTo(living, 1.0D);
            return;
        }
        npc.getNavigation().stop();
        npc.lookAt(living, 30.0F, 30.0F);
        if (crossbow || bow) {
            int arrows = consumeAmmoItem(npc, Items.ARROW);
            if (arrows <= 0) {
                npc.setArmoryLastFireResult(crossbow ? "crossbow_out_of_ammo" : "bow_out_of_ammo", now());
                return;
            }
            try {
                Arrow arrow = new Arrow(npc.level(), npc, new ItemStack(Items.ARROW), weapon.copy());
                arrow.setBaseDamage(6.0D);
                arrow.pickup = net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
                arrow.shootFromRotation(npc, npc.getXRot(), npc.getYRot(), 0.0F, 2.4F, 1.0F);
                npc.level().addFreshEntity(arrow);
                npc.setArmoryLastFireResult(crossbow ? "crossbow_fired" : "bow_fired", now());
            } catch (Throwable e) {
                npc.setArmoryLastFireResult("ranged_failed:" + e.getMessage(), now());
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

    /** Threat validity only; engagement range is checked separately so far targets are kept and pursued. */
    private boolean isValidThreat(NpcEntity npc, LivingEntity target, NpcRole role) {
        if (target == null || target == npc || !target.isAlive() || target.isRemoved()) return false;
        if (target instanceof Player) {
            return npc.getLastHurtByMob() == target;
        }
        if (target instanceof NpcEntity otherNpc) {
            return com.newfrontiers.warfare.FactionCombatRuntime.isValidNpcTarget(npc, otherNpc);
        }
        if (target instanceof com.newfrontiers.tradecaravan.TradeCaravanEntity caravan) {
            if (role == NpcRole.CIVILIAN) return false;
            return com.newfrontiers.tradecaravan.TradeCaravanService.current()
                    .map(service -> service.isHostileToCaravan(npc, caravan)).orElse(false);
        }
        boolean hostileMob = target instanceof Enemy || npc.getLastHurtByMob() == target
                || (target instanceof Mob mob && mob.getTarget() == npc);
        if (!hostileMob) return false;
        if (role == NpcRole.CIVILIAN || role == NpcRole.GUARD) {
            return npc.distanceToSqr(target) <= 64.0 || npc.getLastHurtByMob() == target;
        }
        return true;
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

    private boolean hasAnyProcurementReceipt(UUID transactionId, UUID settlementId) {
        if (transactionId == null) return false;
        String id = transactionId.toString();
        if (data.isOperationApplied("armory-procurement:" + id + ":delivered")) return true;
        if (data.isOperationApplied(TreasuryOperations.currencyKey(settlementId,
                "armory-procurement:" + id + ":debit"))) return true;
        if (data.isOperationApplied(TreasuryOperations.currencyKey(settlementId,
                "armory-procurement-refund:" + id))) return true;
        for (var receipt : data.operationReceipts()) {
            String key = receipt.operationKey();
            if (key.endsWith(":armory-procurement:" + id + ":debit")
                    || key.endsWith(":armory-procurement-refund:" + id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Authoritative procurement unit price: ArmoryCatalog remains the eligibility table, while the
     * active item catalogue supplies the price. The ArmoryCatalog unit price is only a fallback when
     * no catalogue service is initialized (static unit tests).
     */
    public static java.util.OptionalLong procurementUnitPrice(ResourceLocation itemId) {
        if (itemId == null) {
            return java.util.OptionalLong.empty();
        }
        ArmoryCatalog.Entry entry = ArmoryCatalog.defaultCatalog().find(itemId).orElse(null);
        if (entry == null) {
            return java.util.OptionalLong.empty();
        }
        return CataloguePricing.unitPrice(itemId, () -> java.util.OptionalLong.of(entry.unitPrice()));
    }

    public synchronized ArmoryRecords.ProcurementRecord procure(UUID transactionId, UUID settlementId,
                                                               ResourceLocation itemId, int quantity, long tick) {
        if (transactionId == null) throw new IllegalArgumentException("procurement transaction id is required");
        Optional<ArmoryRecords.ProcurementRecord> existing = data.armoryProcurement(transactionId);
        if (existing.isPresent()) return existing.get();
        if (hasAnyProcurementReceipt(transactionId, settlementId)) {
            throw new IllegalArgumentException("procurement transaction already applied and audit record "
                    + "evicted; refusing replay: " + transactionId);
        }
        SettlementRecord payer = settlements.get(settlementId).orElse(null);
        if (payer == null) throw new IllegalArgumentException("unknown payer settlement: " + settlementId);
        ArmoryCatalog.Entry entry;
        try {
            entry = ArmoryCatalog.defaultCatalog().require(itemId);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        long unitPrice = procurementUnitPrice(entry.itemId()).orElseThrow(() ->
                new IllegalArgumentException("armory item is not tradeable in the item catalogue: " + itemId));
        if (quantity <= 0 || quantity > 4096) throw new IllegalArgumentException("invalid quantity");
        if (!BuiltInRegistries.ITEM.containsKey(itemId)) {
            throw new IllegalArgumentException("catalogue item is not installed: " + itemId);
        }
        long totalCost;
        try {
            totalCost = Math.multiplyExact(unitPrice, (long) quantity);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("procurement cost overflow");
        }
        Warehouse destination = findProcurementDestination(payer, itemId, quantity);
        if (destination == null) {
            throw new IllegalArgumentException("no loaded eligible faction warehouse container for delivery");
        }
        ArmoryRecords.ProcurementRecord pending = new ArmoryRecords.ProcurementRecord(transactionId, settlementId,
                itemId, quantity, unitPrice, totalCost, destination.pos(), false,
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
        Optional<ArmoryRecords.ProcurementRecord> live = data.armoryProcurement(input.id());
        ArmoryRecords.ProcurementRecord record = live.orElse(input);
        if (record.status() != ArmoryRecords.ProcurementRecord.Status.PENDING) return record;
        String deliveredReceipt = "armory-procurement:" + record.id() + ":delivered";
        String debitRef = "armory-procurement:" + record.id() + ":debit";
        String refundRef = "armory-procurement-refund:" + record.id();
        if (data.isOperationApplied(deliveredReceipt)) {
            if (live.isEmpty()) {
                LOGGER.error("Procurement {} delivered receipt exists but audit record is missing; refusing replay",
                        input.id());
                return record;
            }
            ArmoryRecords.ProcurementRecord completed = record.withState(true,
                    ArmoryRecords.ProcurementRecord.Status.COMPLETED, tick,
                    "delivery receipt verified; completed without reinserting items");
            try {
                data.putArmoryProcurement(completed);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Procurement {} delivered with receipt but completion persist failed: {}",
                        record.id(), e.getMessage());
                return record;
            }
            return completed;
        }
        if (record.debited()) {
            LOGGER.warn("Armory procurement {} was debited without delivery receipt; refunding idempotently",
                    record.id());
            return refundProcurement(record, tick,
                    "legacy debited pending without delivery receipt; treasury refunded idempotently", refundRef);
        }
        if (destination == null) return record;
        try {
            data.ensureEconomy(record.settlementId());
            long available = data.availableCurrency(record.settlementId());
            if (available < record.totalCost()) {
                ArmoryRecords.ProcurementRecord failed = record.withState(false,
                        ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                        "insufficient treasury funds: available " + available + ", required "
                                + record.totalCost());
                data.putArmoryProcurement(failed);
                return failed;
            }
            Item item = BuiltInRegistries.ITEM.get(record.itemId());
            MinecraftContainerAccess access = new MinecraftContainerAccess(destination.container());
            if (item == null || item == Items.AIR || !access.valid()
                    || !access.canInsert(record.itemId(), record.quantity())) {
                ArmoryRecords.ProcurementRecord failed = record.withState(false,
                        ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                        "destination warehouse has insufficient capacity");
                data.putArmoryProcurement(failed);
                return failed;
            }
            TreasuryOperations.debit(data, record.settlementId(), record.totalCost(), debitRef,
                    "armory procurement " + record.itemId() + " x" + record.quantity(), tick);
            ArmoryRecords.ProcurementRecord debited = record.withState(true,
                    ArmoryRecords.ProcurementRecord.Status.PENDING, tick,
                    "treasury debited; awaiting physical delivery");
            data.putArmoryProcurement(debited);
            int inserted = 0;
            try {
                inserted = access.insert(record.itemId(), record.quantity());
                if (inserted == record.quantity()) {
                    data.recordOperationApplied(deliveredReceipt, "armory-procurement", Math.max(0L, tick));
                    ArmoryRecords.ProcurementRecord completed = debited.withState(true,
                            ArmoryRecords.ProcurementRecord.Status.COMPLETED, tick,
                            "physical delivery verified: paid " + record.totalCost() + ", "
                                    + record.quantity() + " x " + record.itemId());
                    try {
                        data.putArmoryProcurement(completed);
                    } catch (SettlementDataException | RuntimeException persistError) {
                        LOGGER.error("Procurement {} delivered with receipt but completion persist failed: {}",
                                record.id(), persistError.getMessage());
                        return debited;
                    }
                    return completed;
                }
                if (inserted > 0) {
                    checkProcurementRollbackExtract(access, record.itemId(), inserted,
                            "procurement " + record.id() + " delivery");
                    inserted = 0;
                }
            } catch (SettlementDataException | RuntimeException deliveryError) {
                if (data.isOperationApplied(deliveredReceipt)) {
                    LOGGER.error("Procurement {} delivered with receipt but persistence failed: {}",
                            record.id(), deliveryError.getMessage());
                    return debited;
                }
                if (inserted > 0) {
                    checkProcurementRollbackExtract(access, record.itemId(), inserted,
                            "procurement " + record.id() + " catch");
                }
                LOGGER.warn("Procurement {} physical delivery failed after debit: {}",
                        record.id(), deliveryError.getMessage());
            }
            return refundProcurement(debited, tick, "physical delivery failed; treasury refunded", refundRef);
        } catch (SettlementDataException | RuntimeException e) {
            SettlementEconomy economy = data.economy(record.settlementId()).orElse(null);
            boolean debitedNow = economy != null
                    && TreasuryOperations.isCurrencyApplied(data, economy, record.settlementId(), debitRef);
            if (debitedNow) {
                return refundProcurement(record.withState(true, ArmoryRecords.ProcurementRecord.Status.PENDING,
                        tick, "recovering failed procurement"), tick,
                        "procurement failed; treasury refunded: " + e.getMessage(), refundRef);
            }
            try {
                ArmoryRecords.ProcurementRecord failed = record.withState(false,
                        ArmoryRecords.ProcurementRecord.Status.FAILED, tick,
                        "procurement failed: " + e.getMessage());
                data.putArmoryProcurement(failed);
                return failed;
            } catch (SettlementDataException ignored) {
                return record;
            }
        }
    }

    private static void checkProcurementRollbackExtract(MinecraftContainerAccess access,
            ResourceLocation itemId, int expected, String context) {
        try {
            int extracted = access.extract(itemId, expected);
            if (extracted != expected) {
                LOGGER.error("ARMORY ROLLBACK INCOMPLETE ({}): extracted {}/{} of {} from destination",
                        context, extracted, expected, itemId);
            }
        } catch (RuntimeException e) {
            LOGGER.error("ARMORY ROLLBACK FAILED ({}): extracting {}x{} failed: {}",
                    context, expected, itemId, e.getMessage());
        }
    }

    private ArmoryRecords.ProcurementRecord refundProcurement(ArmoryRecords.ProcurementRecord record, long tick,
            String note, String refundRef) {
        try {
            TreasuryOperations.credit(data, record.settlementId(), record.totalCost(), refundRef,
                    "refund armory procurement " + record.id(), tick);
            ArmoryRecords.ProcurementRecord refunded = record.withState(false,
                    ArmoryRecords.ProcurementRecord.Status.REFUNDED, tick, note);
            data.putArmoryProcurement(refunded);
            return refunded;
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.error("Could not refund armory procurement {}: {}", record.id(), e.getMessage());
            try {
                ArmoryRecords.ProcurementRecord waiting = record.withState(record.debited(),
                        ArmoryRecords.ProcurementRecord.Status.PENDING, tick,
                        "refund pending: " + e.getMessage());
                data.putArmoryProcurement(waiting);
                return waiting;
            } catch (SettlementDataException ignored) {
                return record;
            }
        }
    }

    private int reconcileProcurements() {
        List<ArmoryRecords.ProcurementRecord> pending = data.armoryProcurements().stream()
                .filter(record -> record.status() == ArmoryRecords.ProcurementRecord.Status.PENDING)
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        List<ArmoryRecords.ProcurementRecord> window = roundRobinWindow(pending, procurementCursor, 16);
        procurementCursor = advanceCursor(procurementCursor, window.size(), pending.size());
        for (ArmoryRecords.ProcurementRecord record : window) {
            Warehouse destination = warehousesForFactionById(record.settlementId(), record);
            if (destination != null) completeProcurement(record, destination, now());
        }
        return window.size();
    }

    /** Pure bounded round-robin window over a deterministically sorted list. */
    static <T> List<T> roundRobinWindow(List<T> sorted, int cursor, int limit) {
        if (sorted == null || sorted.isEmpty() || limit <= 0) return List.of();
        int total = sorted.size();
        int start = Math.floorMod(cursor, total);
        int count = Math.min(limit, total);
        List<T> window = new ArrayList<>(count);
        for (int i = 0; i < count; i++) window.add(sorted.get((start + i) % total));
        return List.copyOf(window);
    }

    static int advanceCursor(int cursor, int windowSize, int total) {
        if (total <= 0) return 0;
        return Math.floorMod(cursor + Math.max(0, windowSize), total);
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
        String currencyReceipt = TreasuryOperations.currencyKey(settlementId, treasuryRef);
        String purseReceipt = TreasuryOperations.boundedKey("armory-purse:" + npcId + ":" + purseRef);
        if (data.isOperationApplied(currencyReceipt)
                || TreasuryOperations.hasCurrencyReference(economy, treasuryRef)
                || data.isOperationApplied(purseReceipt) || purse.hasReference(purseRef)) {
            return purse;
        }
        SettlementEconomy nextEconomy = TreasuryOperations.prepareCurrency(data, economy, settlementId,
                -amount, treasuryRef, "NPC purse funding " + npcId + " ref " + ref, tick, true);
        ArmoryRecords.PurseRecord nextPurse;
        try {
            nextPurse = purse.withTxn(amount, purseRef, tick);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException(e.getMessage(), e);
        }
        data.putNpcPurse(nextPurse);
        try {
            data.updateEconomy(nextEconomy);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.putNpcPurse(purse);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw TreasuryOperations.asSettlementException(e, "purse funding failed");
        }
        try {
            TreasuryOperations.recordReceipt(data, currencyReceipt, "currency", tick);
            TreasuryOperations.recordReceipt(data, purseReceipt, "armory-purse", tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updateEconomy(economy);
                data.putNpcPurse(purse);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw TreasuryOperations.asSettlementException(e, "purse funding receipt failed");
        }
        return nextPurse;
    }

    public synchronized ArmoryRecords.MoneyLootRecord pickupLoot(UUID lootId, UUID playerId, long tick)
            throws SettlementDataException {
        if (lootId == null || playerId == null) {
            throw new SettlementDataException("loot id and player id are required");
        }
        ArmoryRecords.MoneyLootRecord loot = data.moneyLoot(lootId)
                .orElseThrow(() -> new SettlementDataException("unknown money loot: " + lootId));
        if (loot.status() == ArmoryRecords.MoneyLootRecord.Status.PICKED_UP) return loot;
        if (loot.amount() <= 0L) {
            ArmoryRecords.MoneyLootRecord picked = loot.pickedUp(playerId, tick);
            data.putMoneyLoot(picked);
            return picked;
        }
        String ref = "npc-loot:" + loot.id();
        String receiptKey = "armory-loot:" + loot.id() + ":pickup";
        ArmoryRecords.MoneyLootRecord picked = loot.pickedUp(playerId, tick);
        PlayerWallet previous = data.playerWallet(playerId).orElse(null);
        PlayerWallet wallet = previous == null ? PlayerWallet.empty(playerId) : previous;
        if (data.isOperationApplied(receiptKey)
                || data.isOperationApplied(TreasuryOperations.walletKey(playerId, ref))
                || wallet.hasReference(ref)) {
            data.putMoneyLoot(picked);
            if (!data.isOperationApplied(receiptKey)) {
                TreasuryOperations.recordReceipt(data, receiptKey, "armory-loot", tick);
            }
            return picked;
        }
        PlayerWallet nextWallet = TreasuryOperations.prepareWallet(wallet, playerId, loot.amount(),
                "NPC personal purse loot " + loot.npcId(), ref, tick);
        data.updatePlayerWallet(nextWallet);
        try {
            data.putMoneyLoot(picked);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updatePlayerWallet(previous == null ? PlayerWallet.empty(playerId) : previous);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw TreasuryOperations.asSettlementException(e, "loot pickup persistence failed");
        }
        try {
            TreasuryOperations.recordReceipt(data, receiptKey, "armory-loot", tick);
            TreasuryOperations.recordReceipt(data, TreasuryOperations.walletKey(playerId, ref), "wallet", tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updatePlayerWallet(previous == null ? PlayerWallet.empty(playerId) : previous);
                data.putMoneyLoot(loot);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw TreasuryOperations.asSettlementException(e, "loot pickup receipt failed");
        }
        return picked;
    }

    private int reconcileMoneyLoot() {
        List<ArmoryRecords.MoneyLootRecord> pending = data.moneyLoot().stream()
                .filter(loot -> loot.status() == ArmoryRecords.MoneyLootRecord.Status.PENDING)
                .sorted(Comparator.comparing(loot -> loot.id().toString()))
                .toList();
        List<ArmoryRecords.MoneyLootRecord> window = roundRobinWindow(pending, moneyLootCursor, 16);
        moneyLootCursor = advanceCursor(moneyLootCursor, window.size(), pending.size());
        for (ArmoryRecords.MoneyLootRecord loot : window) {
            String ref = "npc-loot:" + loot.id();
            String receiptKey = "armory-loot:" + loot.id() + ":pickup";
            for (PlayerWallet wallet : data.playerWallets()) {
                boolean applied = data.isOperationApplied(receiptKey)
                        || data.isOperationApplied(TreasuryOperations.walletKey(wallet.playerId(), ref))
                        || wallet.hasReference(ref);
                if (applied) {
                    try {
                        data.putMoneyLoot(loot.pickedUp(wallet.playerId(), now()));
                        if (!data.isOperationApplied(receiptKey)) {
                            TreasuryOperations.recordReceipt(data, receiptKey, "armory-loot", now());
                        }
                    } catch (SettlementDataException | RuntimeException ignored) {
                    }
                    break;
                }
            }
        }
        return window.size();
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
        ArmoryRecords.DeathRecoveryRecord existing = data.deathRecovery(txId).orElse(null);
        if (existing == null) {
            // A recovery for this NPC may already hold gear from administrative escort cleanup;
            // never create a second recovery that duplicates the same physical equipment.
            ArmoryRecords.DeathRecoveryRecord otherGear = null;
            for (ArmoryRecords.DeathRecoveryRecord candidate : data.deathRecoveries()) {
                if (!npcId.equals(candidate.npcId())) continue;
                if (!candidate.pendingWeapon().isEmpty() || !candidate.ammoStacks().isEmpty()) {
                    otherGear = candidate;
                    break;
                }
            }
            if (otherGear != null) {
                claimEntityAndLoadoutSafe(entity, npcId, data.loadout(npcId).orElse(null), tick);
                return;
            }
        }
        if (existing != null) {
            if (existing.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED) return;
            if (existing.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED) {
                ArmoryRecords.LoadoutRecord loadout = data.loadout(npcId).orElse(null);
                try {
                    ArmoryRecords.DeathRecoveryRecord captured = captureDeathStacks(entity, loadout, existing, tick);
                    data.putDeathRecovery(captured);
                    claimEntityAndLoadout(entity, npcId, tick, loadout);
                    releaseRecovery(captured, tick);
                } catch (SettlementDataException e) {
                    LOGGER.error("Could not resume captured NPC death transaction for {}", npcId, e);
                }
                return;
            }
            // LOOT_CAPTURED or later: only resume release without recapturing from cleared entity.
            if (existing.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED) {
                try {
                    claimEntityAndLoadout(entity, npcId, tick, data.loadout(npcId).orElse(null));
                } catch (SettlementDataException e) {
                    LOGGER.warn("Could not clear live copies during death recovery resume for {}: {}",
                            npcId, e.getMessage());
                }
            }
            try {
                releaseRecovery(existing, tick);
            } catch (SettlementDataException e) {
                LOGGER.error("Could not resume NPC death recovery for {}: {}", npcId, e);
            }
            return;
        }
        NpcRecord npc = data.npc(npcId).orElse(null);
        if (npc == null) return;
        ArmoryRecords.LoadoutRecord loadout = data.loadout(npcId).orElse(null);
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
            ArmoryRecords.DeathRecoveryRecord captured = captureDeathStacks(entity, loadout, tx, tick);
            data.putDeathRecovery(captured);
            claimEntityAndLoadout(entity, npcId, tick, loadout);
            releaseRecovery(captured, tick);
        } catch (SettlementDataException e) {
            LOGGER.error("Could not persist NPC death recovery transaction for {}", npcId, e);
        }
    }

    private ArmoryRecords.DeathRecoveryRecord captureDeathStacks(NpcEntity entity,
            ArmoryRecords.LoadoutRecord loadout, ArmoryRecords.DeathRecoveryRecord base, long tick) {
        ItemStack weapon = entity != null && !entity.getMainHandItem().isEmpty()
                ? entity.getMainHandItem().copy()
                : (loadout == null ? ItemStack.EMPTY : loadout.weapon().copy());
        List<ItemStack> carried = new ArrayList<>();
        if (entity != null) {
            for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
                ItemStack stack = entity.armoryInventory().getItem(i);
                if (!stack.isEmpty()) carried.add(stack.copy());
            }
        }
        if (carried.isEmpty() && loadout != null) {
            for (ItemStack stack : loadout.carried()) if (!stack.isEmpty()) carried.add(stack.copy());
        }
        return new ArmoryRecords.DeathRecoveryRecord(base.id(), base.npcId(), base.settlementId(),
                base.originalFaction(), base.controllingFaction(), base.dimension(), base.deathPos(),
                ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED, weapon, null, null, carried,
                false, null, base.createdTick(), tick, "captured actual weapon/ammunition stacks");
    }

    private void claimEntityAndLoadoutSafe(NpcEntity entity, UUID npcId,
            ArmoryRecords.LoadoutRecord loadout, long tick) {
        try {
            claimEntityAndLoadout(entity, npcId, tick, loadout);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not clear duplicate death equipment for {}: {}", npcId, e.getMessage());
        }
    }

    private void claimEntityAndLoadout(NpcEntity entity, UUID npcId, long tick,
            ArmoryRecords.LoadoutRecord loadout) throws SettlementDataException {
        if (loadout != null && !ArmoryRecords.LoadoutRecord.STATUS_RECOVERED.equals(loadout.status())) {
            data.putLoadout(loadout.withStacks(ItemStack.EMPTY, List.of(), tick,
                            "recovered by death transaction")
                    .withStatus(ArmoryRecords.LoadoutRecord.STATUS_RECOVERED, tick,
                            "recovered by death transaction"));
        }
        entity.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        for (int i = 0; i < entity.armoryInventory().getContainerSize(); i++) {
            entity.armoryInventory().setItem(i, ItemStack.EMPTY);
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
            String receiptKey = "armory-recovery:" + record.id() + ":weapon-stored";
            if (data.isOperationApplied(receiptKey)) {
                record = record.withWeaponStoredAt(ItemStack.EMPTY, record.warehouseSettlementId(),
                        record.warehousePos(), tick, "weapon delivery confirmed by durable receipt");
                data.putDeathRecovery(record);
            } else {
                if (record.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.WEAPON_RECOVERY_PREPARED) {
                    record = record.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.WEAPON_RECOVERY_PREPARED,
                            tick, "weapon recovery prepared");
                    data.putDeathRecovery(record);
                }
                String controlling = record.controllingFaction();
                if (!controlling.isBlank()) {
                    Warehouse destination = null;
                    for (Warehouse warehouse : warehouses(controlling, record.dimension())) {
                        if (canInsertStack(warehouse, record.pendingWeapon())) {
                            destination = warehouse;
                            break;
                        }
                    }
                    if (destination != null) {
                        if (record.warehouseSettlementId() == null || record.warehousePos() == null
                                || !destination.pos().equals(record.warehousePos())
                                || !destination.settlement().id().equals(record.warehouseSettlementId())) {
                            record = record.withWarehouseTarget(destination.settlement().id(), destination.pos(),
                                    tick, "weapon recovery target recorded before insert");
                            data.putDeathRecovery(record);
                        }
                        int expected = record.pendingWeapon().getCount();
                        int inserted = insertStackCount(destination, record.pendingWeapon());
                        if (inserted == expected) {
                            TreasuryOperations.recordReceipt(data, receiptKey, "armory-recovery", tick);
                            record = record.withWeaponStoredAt(ItemStack.EMPTY, destination.settlement().id(),
                                    destination.pos(), tick, "weapon delivered to faction warehouse");
                            data.putDeathRecovery(record);
                        } else if (inserted > 0) {
                            ItemStack remainder = record.pendingWeapon().copyWithCount(expected - inserted);
                            record = record.withPendingWeapon(remainder, tick,
                                    "partial weapon insertion; remainder held in durable escrow");
                            data.putDeathRecovery(record);
                            LOGGER.warn("Armory recovery {} partially inserted weapon; remainder {} retained",
                                    record.id(), remainder.getCount());
                        }
                    }
                }
                if (!record.pendingWeapon().isEmpty()
                        && record.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.WEAPON_RECOVERY_PREPARED) {
                    // Durable escrow retains the actual full ItemStack/NBT; never delete because storage is unavailable.
                    LOGGER.warn("Armory recovery {} holding weapon in durable escrow (controllingFaction='{}', pos={})",
                            record.id(), controlling, record.deathPos().toShortString());
                }
            }
        }
        if (!record.ammoReleased()) {
            String ammoKey = "armory-recovery:" + record.id() + ":ammo";
            if (record.ammoStacks().isEmpty()) {
                record = record.withAmmoReleased(tick);
                data.putDeathRecovery(record);
                TreasuryOperations.recordReceipt(data, ammoKey, "armory-recovery", tick);
            } else if (data.isOperationApplied(ammoKey) || spawnAmmoDrops(record)) {
                record = record.withAmmoReleased(tick);
                data.putDeathRecovery(record);
                TreasuryOperations.recordReceipt(data, ammoKey, "armory-recovery", tick);
            } else {
                LOGGER.warn("Armory recovery {} ammunition drops deferred until death chunk is loaded",
                        record.id());
            }
        }
        if (record.moneyLootId() == null) {
            String moneyKey = "armory-death:" + record.id() + ":money";
            UUID lootId = UUID.nameUUIDFromBytes(
                    (record.id() + ":money-loot").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (data.isOperationApplied(moneyKey)) {
                if (data.moneyLoot(lootId).isPresent()) {
                    record = record.withMoneyLoot(lootId, tick);
                    data.putDeathRecovery(record);
                } else {
                    LOGGER.error("Armory recovery {} has money receipt but loot {} is missing; refusing to debit again",
                            record.id(), lootId);
                }
            } else {
                ArmoryRecords.MoneyLootRecord existingLoot = data.moneyLoot(lootId).orElse(null);
                if (existingLoot != null) {
                    TreasuryOperations.recordReceipt(data, moneyKey, "armory-death", tick);
                    record = record.withMoneyLoot(lootId, tick);
                    data.putDeathRecovery(record);
                } else {
                    ArmoryRecords.PurseRecord previousPurse = data.npcPurse(record.npcId()).orElse(null);
                    ArmoryRecords.MoneyLootRecord previousLoot = data.moneyLoot(lootId).orElse(null);
                    ArmoryRecords.DeathRecoveryRecord previousRecord = record;
                    String deathPurseRef = "npc-death-loot:" + record.id() + ":purse";
                    long seed = record.id().getMostSignificantBits() ^ record.id().getLeastSignificantBits()
                            ^ record.npcId().getMostSignificantBits()
                            ^ record.npcId().getLeastSignificantBits();
                    boolean alreadyDebited = previousPurse != null
                            && previousPurse.hasReference(deathPurseRef);
                    long amount;
                    if (alreadyDebited) {
                        long recovered = -1L;
                        for (ArmoryRecords.PurseTxn purseTxn : previousPurse.transactions()) {
                            if (deathPurseRef.equals(purseTxn.reference())) {
                                recovered = Math.max(0L, -purseTxn.amount());
                                break;
                            }
                        }
                        if (recovered < 0L) {
                            LOGGER.error("Armory recovery {} purse reference {} exists without journal amount; "
                                    + "refusing to debit again", record.id(), deathPurseRef);
                            recovered = 0L;
                        }
                        amount = recovered;
                    } else {
                        long balance = previousPurse != null && previousPurse.balance() > 0L
                                ? previousPurse.balance() : 0L;
                        amount = deterministicLootAmount(balance, seed);
                    }
                    try {
                        if (!alreadyDebited && amount > 0L && previousPurse != null) {
                            data.putNpcPurse(previousPurse.withTxn(-amount, deathPurseRef, tick));
                        }
                        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(lootId, record.npcId(),
                                record.dimension(), record.deathPos(), amount, seed,
                                ArmoryRecords.MoneyLootRecord.Status.PENDING, null, tick, tick));
                        record = record.withMoneyLoot(lootId, tick);
                        data.putDeathRecovery(record);
                        TreasuryOperations.recordReceipt(data, moneyKey, "armory-death", tick);
                    } catch (SettlementDataException | RuntimeException e) {
                        if (!alreadyDebited) {
                            try {
                                if (previousPurse != null) data.putNpcPurse(previousPurse);
                                else data.removeNpcPurse(record.npcId());
                            } catch (SettlementDataException | RuntimeException rollback) {
                                e.addSuppressed(rollback);
                            }
                        }
                        try {
                            if (previousLoot != null) data.putMoneyLoot(previousLoot);
                            else data.removeMoneyLoot(lootId);
                        } catch (SettlementDataException | RuntimeException rollback) {
                            e.addSuppressed(rollback);
                        }
                        try {
                            data.putDeathRecovery(previousRecord);
                        } catch (SettlementDataException | RuntimeException rollback) {
                            e.addSuppressed(rollback);
                        }
                        throw TreasuryOperations.asSettlementException(e, "death money loot failed");
                    }
                }
            }
        }
        if (record.ammoReleased() && record.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED) {
            record = record.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, tick,
                    record.pendingWeapon().isEmpty() ? "completed; weapon stored"
                            : "completed; weapon retained in durable pending recovery");
            data.putDeathRecovery(record);
        }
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

    private boolean spawnAmmoDrops(ArmoryRecords.DeathRecoveryRecord tx) {
        if (server == null) return false;
        ServerLevel level = server.getLevel(tx.dimension());
        if (level == null || !level.isLoaded(tx.deathPos())) return false;
        int index = 0;
        for (ItemStack stack : tx.ammoStacks()) {
            UUID dropId = UUID.nameUUIDFromBytes((tx.id() + ":ammo:" + index++).getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
            if (level.getEntity(dropId) != null) continue;
            ItemEntity item = new ItemEntity(level, tx.deathPos().getX() + 0.5D,
                    tx.deathPos().getY() + 0.25D, tx.deathPos().getZ() + 0.5D, stack.copy());
            item.setUUID(dropId);
            item.setPickUpDelay(0);
            if (!level.addFreshEntity(item) && level.getEntity(dropId) == null) {
                return false;
            }
        }
        return true;
    }

    private int reconcileDeaths() {
        List<ArmoryRecords.DeathRecoveryRecord> pending = data.deathRecoveries().stream()
                .filter(record -> record.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED)
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        List<ArmoryRecords.DeathRecoveryRecord> window = roundRobinWindow(pending, deathCursor, 16);
        deathCursor = advanceCursor(deathCursor, window.size(), pending.size());
        for (ArmoryRecords.DeathRecoveryRecord record : window) {
            try {
                releaseRecovery(record, now());
            } catch (SettlementDataException e) {
                LOGGER.warn("Armory death reconcile failed for {}: {}", record.id(), e.getMessage());
            }
        }
        return window.size();
    }

    private int reconcileLoadedNpcs() {
        if (server == null) return 0;
        int limit = Math.max(1, NewFrontiersConfig.ARMORY_MAX_LOADOUTS_PER_PASS.get());
        List<NpcRecord> candidates = data.npcs().stream()
                .filter(npc -> npc.isAlive() && npc.entityUuid() != null)
                .sorted(Comparator.comparing(npc -> npc.id().toString()))
                .toList();
        List<NpcRecord> window = roundRobinWindow(candidates, npcCursor, limit);
        npcCursor = advanceCursor(npcCursor, window.size(), candidates.size());
        int work = 0;
        for (NpcRecord npc : window) {
            ServerLevel level = server.getLevel(npc.dimension());
            if (level == null) continue;
            Entity entity = level.getEntity(npc.entityUuid());
            if (!(entity instanceof NpcEntity npcEntity)) continue;
            work++;
            try {
                ArmoryRecords.LoadoutRecord record = data.loadout(npc.id()).orElse(null);
                if (record == null || NpcRole.isRailwayMaintainer(npc.professionId())) {
                    record = ensureLoadout(npc.id(), null);
                }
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
        String receiptKey = "armory-recovery:" + record.id() + ":weapon-stored";
        if (data.isOperationApplied(receiptKey)) {
            ArmoryRecords.DeathRecoveryRecord cleared = record.withWeaponStoredAt(ItemStack.EMPTY,
                    record.warehouseSettlementId(), record.warehousePos(), tick,
                    "weapon delivery confirmed by durable receipt");
            if (cleared.ammoReleased() && cleared.moneyLootId() != null) {
                cleared = cleared.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, tick,
                        "completed; weapon delivered from durable receipt");
            }
            data.putDeathRecovery(cleared);
            return true;
        }
        if (record.controllingFaction().isBlank()) {
            throw new SettlementDataException("no controlling faction at death location; weapon remains an escrow drop");
        }
        for (Warehouse warehouse : warehouses(record.controllingFaction(), record.dimension())) {
            if (!canInsertStack(warehouse, record.pendingWeapon())) continue;
            int expected = record.pendingWeapon().getCount();
            int inserted = insertStackCount(warehouse, record.pendingWeapon());
            if (inserted == expected) {
                TreasuryOperations.recordReceipt(data, receiptKey, "armory-recovery", tick);
                ArmoryRecords.DeathRecoveryRecord stored = record.withWeaponStoredAt(ItemStack.EMPTY,
                        warehouse.settlement().id(), warehouse.pos(), tick,
                        "weapon delivered from durable escrow");
                if (stored.ammoReleased() && stored.moneyLootId() != null) {
                    stored = stored.withStage(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, tick,
                            "completed; weapon delivered from durable escrow");
                }
                data.putDeathRecovery(stored);
                return true;
            }
            if (inserted > 0) {
                ItemStack remainder = record.pendingWeapon().copyWithCount(expected - inserted);
                data.putDeathRecovery(record.withPendingWeapon(remainder, tick,
                        "partial weapon delivery; remainder pending"));
                return false;
            }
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
