// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.footpath.FootpathRoute;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.territory.RoadRoutePlanner;
import com.newfrontiers.territory.ServerRoadTerrainProbe;
import com.newfrontiers.warfare.FactionDiplomacy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-authoritative physical trade caravans: real ItemStack cargo, persistent physical carrier
 * entity, real NPC escorts, physical hostile robbery, exact-once treasury/payment settlement,
 * deterministic destruction/recovery and bounded scheduled reconciliation. No virtual-only travel
 * and no chunk force-loading are used.
 */
public final class TradeCaravanService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TradeCaravanService.class);
    public static final String TASK_KEY = "tradecaravan:tick";
    private static TradeCaravanService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private boolean active = true;
    private long passes;
    private long lastPassNanos;
    private int lastPassWork;
    private long deliveredCount;
    private long robberyCount;
    private long recoveryCount;

    private TradeCaravanService(SettlementService settlements, MinecraftServer server,
                                SimulationScheduler scheduler) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.server = server;
        this.scheduler = scheduler;
    }

    public static TradeCaravanService start(SettlementService settlements, MinecraftServer server,
                                            SimulationScheduler scheduler) {
        TradeCaravanService service = new TradeCaravanService(settlements, server, scheduler);
        current = service;
        if (scheduler != null) service.schedule();
        LOGGER.info("Physical trade caravan service ready: shipments={}, purses={}, incidents={}",
                service.data.tradeShipments().size(), service.data.tradeCaravanPurses().size(),
                service.data.tradeIncidents().size());
        return service;
    }

    public static Optional<TradeCaravanService> current() {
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

    private void schedule() {
        if (!active || scheduler == null) return;
        int interval;
        try {
            interval = Math.max(5, NewFrontiersConfig.TRADE_CARAVAN_TICK_INTERVAL_TICKS.get());
        } catch (RuntimeException e) {
            interval = 20;
        }
        scheduler.scheduleUnique(interval, 16, TASK_KEY, "tradecaravan", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            reconcilePass();
        } catch (RuntimeException e) {
            LOGGER.error("Trade caravan reconciliation pass failed", e);
        } finally {
            schedule();
        }
    }

    public synchronized void reconcilePass() {
        long start = System.nanoTime();
        int work = 0;
        try {
            work = reconcilePassInternal();
            passes++;
        } finally {
            lastPassWork = work;
            lastPassNanos = Math.max(0L, System.nanoTime() - start);
        }
    }

    public synchronized void reconcileNow() {
        reconcilePass();
    }

    private int reconcilePassInternal() {
        long tick = now();
        int limit;
        try {
            limit = Math.max(1, NewFrontiersConfig.TRADE_CARAVAN_MAX_PER_PASS.get());
        } catch (RuntimeException e) {
            limit = 8;
        }
        List<TradeCaravanRecords.TradeShipmentRecord> activeShipments = data.tradeShipments().stream()
                .filter(record -> record.stage().active())
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        int work = 0;
        for (TradeCaravanRecords.TradeShipmentRecord shipment : activeShipments) {
            if (work >= limit) break;
            work++;
            try {
                reconcileShipment(shipment, tick);
            } catch (Exception e) {
                LOGGER.warn("Trade caravan shipment {} reconcile failed: {}", shipment.id(), e.getMessage());
            }
        }
        return work;
    }

    public synchronized TradeCaravanRecords.TradeShipmentRecord dispatch(
            UUID sourceId, UUID destinationId, ResourceLocation itemId, int quantity, long payment,
            int requestedEscorts) throws SettlementDataException {
        if (sourceId == null || destinationId == null || itemId == null) {
            throw new SettlementDataException("caravan source, destination and item are required");
        }
        if (sourceId.equals(destinationId)) {
            throw new SettlementDataException("caravan source and destination must differ");
        }
        if (quantity <= 0 || quantity > NewFrontiersConfig.TRADE_CARAVAN_MAX_SHIPMENT_ITEMS.get()) {
            throw new SettlementDataException("invalid caravan shipment quantity: " + quantity);
        }
        if (payment < 0L) throw new SettlementDataException("caravan payment must not be negative");
        SettlementRecord source = data.get(sourceId)
                .orElseThrow(() -> new SettlementDataException("unknown source settlement: " + sourceId));
        SettlementRecord destination = data.get(destinationId)
                .orElseThrow(() -> new SettlementDataException("unknown destination settlement: " + destinationId));
        if (!data.isSettlementActive(sourceId)) {
            throw new SettlementDataException("source settlement is not active: " + sourceId);
        }
        if (!data.isSettlementActive(destinationId)) {
            throw new SettlementDataException("destination settlement is not active: " + destinationId);
        }
        if (!source.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("physical trade caravans require same-dimension settlements");
        }
        int maxActive = NewFrontiersConfig.TRADE_CARAVAN_MAX_ACTIVE.get();
        long activeCount = data.tradeShipments().stream().filter(s -> s.stage().active()).count();
        if (activeCount >= maxActive) {
            throw new SettlementDataException("active physical caravan limit reached (" + maxActive + ")");
        }
        Item item = BuiltInRegistries.ITEM.get(itemId);
        if (item == null || item == Items.AIR) {
            throw new SettlementDataException("unknown caravan cargo item: " + itemId);
        }
        requireTradeAllowed(source, destination, itemId);
        int escorts = requestedEscorts < 0 ? NewFrontiersConfig.TRADE_CARAVAN_ESCORTS_PER_CARAVAN.get() : requestedEscorts;
        if (escorts > 6) throw new SettlementDataException("escort count exceeds bounded maximum 6");
        ServerLevel level = server.getLevel(source.dimension());
        if (level == null) throw new SettlementDataException("source caravan dimension is not loaded");
        List<BlockPos> route = resolveRoute(level, source, destination);
        if (route.isEmpty()) throw new SettlementDataException("caravan route is empty");
        BlockPos start = route.getFirst();
        if (!level.isLoaded(start)) {
            throw new SettlementDataException("caravan route start chunk is not loaded; no force-loading");
        }
        List<ContainerRef> sourceContainers = warehouseContainers(source, true);
        List<ContainerRef> destinationContainers = warehouseContainers(destination, true);
        List<ItemStack> plannedCargo = simulateExtract(sourceContainers, item, quantity);
        if (plannedCargo.isEmpty()) {
            throw new SettlementDataException("source warehouse has insufficient real stock of " + itemId
                    + " (requested " + quantity + ")");
        }
        int usableSlots = Math.max(1, Math.min(TradeCaravanEntity.INVENTORY_SLOTS,
                NewFrontiersConfig.TRADE_CARAVAN_CARGO_CAPACITY_SLOTS.get()));
        if (plannedCargo.size() > usableSlots) {
            throw new SettlementDataException("cargo requires " + plannedCargo.size()
                    + " stacks, exceeding carrier capacity " + usableSlots + " slots");
        }
        if (!canInsertAll(destinationContainers, plannedCargo)) {
            throw new SettlementDataException("destination warehouse cannot receive the full shipment");
        }
        SettlementEconomy sourceEconomy = data.ensureEconomy(sourceId);
        if (payment > sourceEconomy.currencyBalance()) {
            throw new SettlementDataException("source settlement treasury cannot fund payment " + payment
                    + " (balance " + sourceEconomy.currencyBalance() + ")");
        }
        long tick = now();
        UUID shipmentId = UUID.randomUUID();
        UUID entityId = UUID.nameUUIDFromBytes(("newfrontiers:tradecaravan:" + shipmentId)
                .getBytes(StandardCharsets.UTF_8));
        TradeCaravanEntity entity = null;
        List<UUID> createdEscorts = new ArrayList<>();
        TradeCaravanRecords.TradeShipmentRecord shipment = null;
        TradeCaravanRecords.TradeCaravanPurseRecord purse = null;
        boolean cargoWithdrawn = false;
        boolean paymentDebited = false;
        boolean shipmentStored = false;
        boolean purseStored = false;
        try {
            List<ItemStack> extracted = extractStacks(sourceContainers, item, quantity);
            cargoWithdrawn = true;
            if (payment > 0L) {
                debit(sourceId, payment, "tradecaravan:" + shipmentId + ":escrow",
                        "trade caravan escrow payment", tick);
                paymentDebited = true;
            }
            entity = TradeCaravanRegistry.CARAVAN.get().create(level);
            if (entity == null) throw new SettlementDataException("could not create physical caravan entity");
            entity.setUUID(entityId);
            if (level.getEntity(entityId) != null) {
                throw new SettlementDataException("duplicate physical caravan entity UUID");
            }
            double maxHealth = NewFrontiersConfig.TRADE_CARAVAN_MAX_HEALTH.get();
            if (entity.getAttribute(Attributes.MAX_HEALTH) != null) {
                entity.getAttribute(Attributes.MAX_HEALTH).setBaseValue(maxHealth);
            }
            entity.setHealth((float) maxHealth);
            entity.configure(shipmentId, source.factionId(), source.name(), destination.name(), route, 0);
            entity.setCargoStacks(extracted);
            entity.moveTo(start.getX() + 0.5D, start.getY(), start.getZ() + 0.5D, 0.0F, 0.0F);
            if (!level.addFreshEntity(entity)) throw new SettlementDataException("level rejected physical caravan entity");
            shipment = new TradeCaravanRecords.TradeShipmentRecord(shipmentId, sourceId, destinationId,
                    source.factionId(), destination.factionId(), source.dimension().location().toString(),
                    extracted, List.of(), List.of(), List.of(), payment, 0L, 0L, 0L, route, 0,
                    entityId, List.of(), TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
                    "dispatched with physical cargo and escorts", 0, 0L, tick, tick);
            purse = TradeCaravanRecords.TradeCaravanPurseRecord.escrow(shipmentId, sourceId, destinationId,
                    payment, entityId, tick);
            data.addTradeShipment(shipment);
            shipmentStored = true;
            data.putTradeCaravanPurse(purse);
            purseStored = true;
            if (escorts > 0) spawnEscorts(source, level, start, escorts, tick, createdEscorts);
            if (!createdEscorts.isEmpty()) {
                shipment = shipment.withCaravan(entityId, List.copyOf(createdEscorts), tick);
                data.updateTradeShipment(shipment);
            }
            syncEntity(entity, shipment, purse, level);
            return shipment;
        } catch (SettlementDataException | RuntimeException e) {
            if (shipmentStored) data.removeTradeShipment(shipmentId);
            if (purseStored) data.removeTradeCaravanPurse(shipmentId);
            if (paymentDebited) {
                try {
                    credit(sourceId, payment, "tradecaravan:" + shipmentId + ":dispatch-rollback",
                            "caravan dispatch rollback", now());
                } catch (Exception ignored) {
                }
            }
            if (cargoWithdrawn) {
                try {
                    insertStacks(sourceContainers, plannedCargo);
                } catch (Exception ignored) {
                }
            }
            for (UUID escortId : createdEscorts) {
                NpcService npcService = NpcService.current().orElse(null);
                if (npcService != null) {
                    try {
                        npcService.delete(escortId, server);
                    } catch (Exception ignored) {
                    }
                }
            }
            if (entity != null && entity.isAlive()) entity.discard();
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("caravan dispatch failed: " + e.getMessage(), e);
        }
    }

    private void spawnEscorts(SettlementRecord source, ServerLevel level, BlockPos start, int count,
                              long tick, List<UUID> ids) throws SettlementDataException {
        NpcService npcService = NpcService.current().orElse(null);
        if (npcService == null) return;
        for (int i = 0; i < count; i++) {
            NpcRecord record;
            try {
                record = npcService.create(source.id(), "Caravan Escort " + (i + 1), level, start, tick);
            } catch (com.newfrontiers.npc.NpcDataException e) {
                throw new SettlementDataException("escort creation failed: " + e.getMessage(), e);
            }
            ids.add(record.id());
            NpcService.ActionResult spawned = npcService.spawn(server, record.id());
            if (!spawned.success()) {
                throw new SettlementDataException("escort spawn failed: " + spawned.message());
            }
            NpcEntity escort = findNpcEntity(record.id(), level);
            if (escort != null) {
                double ox = (i % 2 == 0 ? 1.5D : -1.5D);
                double oz = (i / 2 % 2 == 0 ? 1.0D : -1.0D);
                escort.moveTo(start.getX() + 0.5D + ox, start.getY(), start.getZ() + 0.5D + oz, 0.0F, 0.0F);
            }
            ArmoryService armory = ArmoryService.current().orElse(null);
            if (armory != null) {
                try {
                    armory.ensureLoadout(record.id(), NpcRole.GUARD);
                } catch (SettlementDataException e) {
                    LOGGER.warn("Caravan escort {} loadout unavailable (remains unarmed): {}",
                            record.id(), e.getMessage());
                }
            }
        }
    }

    private void requireTradeAllowed(SettlementRecord source, SettlementRecord destination,
                                     ResourceLocation itemId) throws SettlementDataException {
        if (FactionDiplomacy.isHostile(data, source.factionId(), destination.factionId())) {
            throw new SettlementDataException("active diplomatic conflict blocks trade caravan route");
        }
        if (source.factionId().equals(destination.factionId())) return;
        ResourceLocation a = ResourceLocation.tryParse(source.factionId());
        ResourceLocation b = ResourceLocation.tryParse(destination.factionId());
        if (a == null || b == null) throw new SettlementDataException("invalid settlement bloc identity");
        ItemResource resource = ItemResource.of(itemId);
        for (DiplomaticAgreement agreement : data.agreements()) {
            if (agreement.type() == AgreementType.TRADE_TREATY
                    && agreement.status() == AgreementStatus.ACTIVE
                    && agreement.includes(a) && agreement.includes(b)
                    && agreement.terms().allows(resource)) {
                return;
            }
        }
        throw new SettlementDataException("no active trade treaty permits " + itemId
                + " between " + source.factionId() + " and " + destination.factionId());
    }

    private List<BlockPos> resolveRoute(ServerLevel level, SettlementRecord source,
                                        SettlementRecord destination) throws SettlementDataException {
        int maxPoints = Math.max(16, Math.min(TradeCaravanRecords.MAX_ROUTE_POINTS,
                NewFrontiersConfig.TRADE_CARAVAN_MAX_ROUTE_POINTS.get()));
        String dimension = source.dimension().location().toString();
        FootpathRoute footpath = data.footpath(FootpathRoute.stableId(source.id(), destination.id(), dimension))
                .orElse(null);
        if (footpath != null) {
            if (footpath.status() != FootpathRoute.Status.COMPLETED) {
                throw new SettlementDataException("footpath route " + footpath.id() + " status="
                        + footpath.status() + "; build/complete the road or bridge before dispatch");
            }
            if (footpath.points().isEmpty()) throw new SettlementDataException("footpath route has no physical points");
            List<BlockPos> points = new ArrayList<>();
            for (FootpathRoute.PathPoint point : footpath.points()) {
                points.add(new BlockPos(point.x(), point.y(), point.z()));
            }
            if (points.size() > maxPoints) {
                throw new SettlementDataException("footpath route exceeds bounded caravan max route points " + maxPoints);
            }
            double firstToSource = points.getFirst().distSqr(source.center());
            double firstToDest = points.getFirst().distSqr(destination.center());
            double lastToSource = points.getLast().distSqr(source.center());
            double lastToDest = points.getLast().distSqr(destination.center());
            if (firstToSource + lastToDest > firstToDest + lastToSource) {
                java.util.Collections.reverse(points);
            }
            return List.copyOf(points);
        }
        RoadRoutePlanner.Terrain terrain = new ServerRoadTerrainProbe(level,
                Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1,
                        Math.max(source.center().getY(), destination.center().getY()))));
        RoadRoutePlanner.Plan route = RoadRoutePlanner.plan(terrain, source.center().getX(), source.center().getZ(),
                destination.center().getX(), destination.center().getZ(), 64,
                RoadRoutePlanner.INTER_SETTLEMENT_MAX_NODES);
        if (!route.feasible()) {
            throw new SettlementDataException("caravan route cannot be calculated: " + route.reason());
        }
        if (route.path().size() > maxPoints) {
            throw new SettlementDataException("caravan route length " + route.path().size()
                    + " exceeds bounded max route points " + maxPoints);
        }
        List<BlockPos> points = new ArrayList<>();
        for (RoadRoutePlanner.Step step : route.path()) {
            points.add(new BlockPos(step.x(), step.surfaceY() + 1, step.z()));
        }
        return List.copyOf(points);
    }

    private List<BlockPos> planRouteToBlock(ServerLevel level, BlockPos from, BlockPos to) {
        int probeY = Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1, from.getY()));
        ServerRoadTerrainProbe probe = new ServerRoadTerrainProbe(level, probeY);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(probe, from.getX(), from.getZ(), to.getX(), to.getZ(),
                64, RoadRoutePlanner.INTER_SETTLEMENT_MAX_NODES);
        if (!plan.feasible()) return List.of();
        List<BlockPos> points = new ArrayList<>();
        for (RoadRoutePlanner.Step step : plan.path()) {
            points.add(new BlockPos(step.x(), step.surfaceY() + 1, step.z()));
        }
        return List.copyOf(points);
    }

    private record ContainerRef(ServerLevel level, BlockPos pos, Container container) {
    }

    private List<ContainerRef> warehouseContainers(SettlementRecord settlement, boolean requireLoaded)
            throws SettlementDataException {
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension not loaded: " + settlement.id());
        CentralWarehouse warehouse = data.centralWarehouse(settlement.id())
                .orElseThrow(() -> new SettlementDataException("settlement has no central warehouse: " + settlement.id()));
        if (warehouse.status() != CentralWarehouse.Status.ACTIVE
                && warehouse.status() != CentralWarehouse.Status.RELOCATED) {
            throw new SettlementDataException("central warehouse is not active: " + warehouse.status());
        }
        if (warehouse.containers().isEmpty()) {
            throw new SettlementDataException("central warehouse has no physical containers");
        }
        List<ContainerRef> result = new ArrayList<>();
        for (BlockPos pos : warehouse.containers()) {
            if (!level.isLoaded(pos)) {
                if (requireLoaded) {
                    throw new SettlementDataException("warehouse container chunk unloaded at " + pos.toShortString()
                            + "; no force-loading");
                }
                continue;
            }
            if (level.getBlockEntity(pos) instanceof Container container) {
                result.add(new ContainerRef(level, pos, container));
            } else if (requireLoaded) {
                throw new SettlementDataException("warehouse container missing at " + pos.toShortString());
            }
        }
        if (requireLoaded && result.isEmpty()) {
            throw new SettlementDataException("no loaded physical warehouse containers available");
        }
        return result;
    }

    private List<ContainerRef> tryWarehouseContainers(SettlementRecord settlement) {
        try {
            return warehouseContainers(settlement, true);
        } catch (SettlementDataException e) {
            return null;
        }
    }

    private static List<ItemStack> simulateExtract(List<ContainerRef> containers, Item item, int quantity) {
        List<ItemStack> cargo = new ArrayList<>();
        int remaining = quantity;
        for (ContainerRef ref : containers) {
            for (int slot = 0; slot < ref.container().getContainerSize() && remaining > 0; slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(remaining, stack.getCount());
                cargo.add(stack.copyWithCount(take));
                remaining -= take;
            }
        }
        return remaining == 0 ? List.copyOf(cargo) : List.of();
    }

    private static List<ItemStack> extractStacks(List<ContainerRef> containers, Item item, int quantity)
            throws SettlementDataException {
        List<ItemStack> cargo = new ArrayList<>();
        int remaining = quantity;
        for (ContainerRef ref : containers) {
            for (int slot = 0; slot < ref.container().getContainerSize() && remaining > 0; slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(remaining, stack.getCount());
                cargo.add(stack.copyWithCount(take));
                remaining -= take;
                if (take == stack.getCount()) {
                    ref.container().setItem(slot, ItemStack.EMPTY);
                } else {
                    ref.container().setItem(slot, stack.copyWithCount(stack.getCount() - take));
                }
            }
        }
        if (remaining > 0) throw new SettlementDataException("source warehouse stock changed during extraction");
        return cargo;
    }

    private static boolean canInsertAll(List<ContainerRef> containers, List<ItemStack> stacks) {
        List<List<ItemStack>> simulated = new ArrayList<>();
        for (ContainerRef ref : containers) {
            List<ItemStack> slots = new ArrayList<>();
            for (int i = 0; i < ref.container().getContainerSize(); i++) {
                slots.add(ref.container().getItem(i).copy());
            }
            simulated.add(slots);
        }
        for (ItemStack incoming : stacks) {
            if (incoming == null || incoming.isEmpty()) continue;
            int remaining = incoming.getCount();
            for (int ci = 0; ci < containers.size() && remaining > 0; ci++) {
                List<ItemStack> slots = simulated.get(ci);
                Container real = containers.get(ci).container();
                for (int slot = 0; slot < slots.size() && remaining > 0; slot++) {
                    ItemStack existing = slots.get(slot);
                    if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, incoming)) {
                        int space = Math.max(0, existing.getMaxStackSize() - existing.getCount());
                        int move = Math.min(space, remaining);
                        if (move > 0) {
                            existing.setCount(existing.getCount() + move);
                            remaining -= move;
                        }
                    }
                }
                for (int slot = 0; slot < slots.size() && remaining > 0; slot++) {
                    if (!slots.get(slot).isEmpty()) continue;
                    if (!real.canPlaceItem(slot, incoming.copyWithCount(1))) continue;
                    int move = Math.min(incoming.getMaxStackSize(), remaining);
                    slots.set(slot, incoming.copyWithCount(move));
                    remaining -= move;
                }
            }
            if (remaining > 0) return false;
        }
        return true;
    }

    private static int insertStacks(List<ContainerRef> containers, List<ItemStack> stacks) {
        int inserted = 0;
        for (ItemStack incoming : stacks) {
            if (incoming == null || incoming.isEmpty()) continue;
            int remaining = incoming.getCount();
            for (ContainerRef ref : containers) {
                Container container = ref.container();
                for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                    ItemStack existing = container.getItem(slot);
                    if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, incoming)) {
                        int space = Math.max(0, existing.getMaxStackSize() - existing.getCount());
                        int move = Math.min(space, remaining);
                        if (move > 0) {
                            existing.setCount(existing.getCount() + move);
                            container.setItem(slot, existing);
                            remaining -= move;
                            inserted += move;
                        }
                    }
                }
                for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                    if (!container.getItem(slot).isEmpty()) continue;
                    if (!container.canPlaceItem(slot, incoming.copyWithCount(1))) continue;
                    int move = Math.min(incoming.getMaxStackSize(), remaining);
                    container.setItem(slot, incoming.copyWithCount(move));
                    remaining -= move;
                    inserted += move;
                }
            }
        }
        return inserted;
    }

    private static boolean hasCurrencyRef(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction tx : economy.currencyTransactions()) {
            if (tx.reference().equals(reference)) return true;
        }
        return false;
    }

    private void debit(UUID settlementId, long amount, String reference, String reason, long tick)
            throws SettlementDataException {
        if (amount <= 0L) return;
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (hasCurrencyRef(economy, reference)) return;
        if (economy.currencyBalance() < amount) {
            throw new SettlementDataException("insufficient settlement treasury balance");
        }
        long after;
        try {
            after = Math.subtractExact(economy.currencyBalance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("treasury debit overflow", e);
        }
        UUID txId = UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8));
        CurrencyTransaction tx = new CurrencyTransaction(txId, settlementId, -amount, reason, reference, tick, after);
        data.updateEconomy(economy.withCurrency(tx));
    }

    private void credit(UUID settlementId, long amount, String reference, String reason, long tick)
            throws SettlementDataException {
        if (amount <= 0L) return;
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (hasCurrencyRef(economy, reference)) return;
        long after;
        try {
            after = Math.addExact(economy.currencyBalance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("treasury credit overflow", e);
        }
        UUID txId = UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8));
        CurrencyTransaction tx = new CurrencyTransaction(txId, settlementId, amount, reason, reference, tick, after);
        data.updateEconomy(economy.withCurrency(tx));
    }

    private void reconcileShipment(TradeCaravanRecords.TradeShipmentRecord shipment, long tick)
            throws SettlementDataException {
        if (shipment.stage().terminal()) return;
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) return;
        SettlementRecord destination = data.get(shipment.destinationSettlementId()).orElse(null);
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        boolean destinationActive = destination != null && data.isSettlementActive(destination.id());
        boolean sourceActive = source != null && data.isSettlementActive(source.id());
        if (!destinationActive && shipment.stage() == TradeCaravanRecords.ShipmentStage.IN_TRANSIT
                && shipment.stage() != TradeCaravanRecords.ShipmentStage.RETURNING) {
            recordIncident(shipment, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE, null, null,
                    List.of(), 0L, "destination settlement unavailable; returning caravan", tick);
            initiateReturn(shipment, null, level, tick, "destination unavailable; returning to source");
            return;
        }
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c && c.isAlive() ? c : null);
        if (entity == null) {
            if (shipment.caravanEntityId() != null) {
                BlockPos pos = shipment.waypointIndex() < shipment.route().size()
                        ? shipment.route().get(shipment.waypointIndex())
                        : (shipment.route().isEmpty() ? null : shipment.route().getLast());
                if (pos != null && level.isLoaded(pos)) {
                    if (!shipment.stage().equals(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED)) {
                        recordIncident(shipment, TradeCaravanRecords.IncidentType.RECOVERY, null, null,
                                List.of(), 0L, "physical carrier missing in loaded chunk; recovery required", tick);
                        data.updateTradeShipment(shipment.withLifecycle(
                                TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                                "physical carrier missing; use caravan recover after inspecting", tick));
                    }
                }
            }
            return;
        }
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        if (shipment.waypointIndex() != entity.waypointIndex()) {
            shipment = shipment.withProgress(entity.waypointIndex(), tick);
            data.updateTradeShipment(shipment);
        }
        syncEntity(entity, shipment, purse, level);
        final UUID currentShipmentId = shipment.id();
        if (!sourceActive && data.tradeIncidents().stream().noneMatch(i -> i.shipmentId().equals(currentShipmentId)
                && i.type() == TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE)) {
            recordIncident(shipment, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE, null, null,
                    List.of(), 0L, "source settlement became unavailable during shipment", tick);
            shipment = shipment.withLifecycle(shipment.stage(),
                    shipment.message() + "; source settlement unavailable during shipment", tick);
            data.updateTradeShipment(shipment);
        }
        if (entity.isStuck()) {
            boolean returning = shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING;
            List<BlockPos> newRoute = reroute(shipment, entity, level, returning ? source : destination);
            if (!newRoute.isEmpty()) {
                entity.setRoute(newRoute, 0);
                shipment = shipment.withRoute(newRoute, 0, tick).withLifecycle(
                        returning ? TradeCaravanRecords.ShipmentStage.RETURNING
                                : TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
                        "rerouted after path failure", tick);
                data.updateTradeShipment(shipment);
                recordIncident(shipment, TradeCaravanRecords.IncidentType.ROUTE_BLOCKED, entity, null,
                        List.of(), 0L, "caravan rerouted after path failure", tick);
                return;
            }
            recordIncident(shipment, TradeCaravanRecords.IncidentType.ROUTE_BLOCKED, entity, null,
                    List.of(), 0L, "route unavailable/stuck; recovery required", tick);
            entity.getNavigation().stop();
            data.updateTradeShipment(shipment.withLifecycle(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "route unavailable/stuck during " + (returning ? "return" : "delivery") + "; recovery required",
                    tick));
            return;
        }
        // Hostile physical robbery check (only while caravan still active).
        if (processRobbery(shipment, entity, level, tick)) {
            TradeCaravanRecords.TradeShipmentRecord latest = data.tradeShipment(shipment.id()).orElse(shipment);
            if (latest.stage().terminal()) return;
            shipment = latest;
            purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
            syncEntity(entity, shipment, purse, level);
        }
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.IN_TRANSIT && entity.isRouteComplete()) {
            entity.getNavigation().stop();
            shipment = shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.ARRIVED,
                    "arrived at destination road endpoint", tick);
            data.updateTradeShipment(shipment);
            syncEntity(entity, shipment, purse, level);
        }
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.ARRIVED
                || (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && shipment.message().contains("destination warehouse full"))) {
            attemptDeliver(shipment, entity, level, tick);
        } else if (entity.isRouteComplete() && (shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                || (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && shipment.message().contains("source warehouse full")))) {
            attemptReturn(shipment, entity, level, tick);
        }
    }

    private List<BlockPos> reroute(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                                   ServerLevel level, SettlementRecord target) {
        if (target == null) return List.of();
        BlockPos from = entity.blockPosition();
        List<BlockPos> planned = planRouteToBlock(level, from, target.center());
        if (!planned.isEmpty()) {
            int maxPoints = Math.max(16, Math.min(TradeCaravanRecords.MAX_ROUTE_POINTS,
                    NewFrontiersConfig.TRADE_CARAVAN_MAX_ROUTE_POINTS.get()));
            if (planned.size() <= maxPoints) return planned;
        }
        return List.of();
    }

    private void initiateReturn(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                                ServerLevel level, long tick, String message) throws SettlementDataException {
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        if (source == null || entity == null) {
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "return requested without loaded carrier/source; recovery required", tick));
            return;
        }
        List<BlockPos> returnRoute = List.of();
        if (shipment.route().isEmpty()) {
            returnRoute = planRouteToBlock(level, entity.blockPosition(), source.center());
        } else {
            int idx = Math.max(0, Math.min(shipment.waypointIndex(), shipment.route().size() - 1));
            List<BlockPos> back = new ArrayList<>(shipment.route().subList(0, idx + 1));
            java.util.Collections.reverse(back);
            returnRoute = List.copyOf(back);
        }
        if (returnRoute.isEmpty()) {
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "no return route available; recovery required", tick));
            return;
        }
        entity.setRoute(returnRoute, 0);
        TradeCaravanRecords.TradeShipmentRecord returning = shipment.withRoute(returnRoute, 0, tick).withLifecycle(
                TradeCaravanRecords.ShipmentStage.RETURNING, message, tick);
        data.updateTradeShipment(returning);
        syncEntity(entity, returning, data.tradeCaravanPurse(shipment.id()).orElse(null), level);
    }

    private boolean processRobbery(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                                   ServerLevel level, long tick) throws SettlementDataException {
        if (tick < shipment.nextRobberyTick()) return false;
        double radius = NewFrontiersConfig.TRADE_CARAVAN_HOSTILE_RADIUS.get();
        double range = NewFrontiersConfig.TRADE_CARAVAN_ROBBERY_RANGE.get();
        String sourceFaction = shipment.sourceFaction();
        List<NpcEntity> hostiles = level.getEntitiesOfClass(NpcEntity.class,
                entity.getBoundingBox().inflate(radius), npc -> npc.isAlive() && npc.getNpcId() != null
                        && FactionDiplomacy.isHostile(data, sourceFaction,
                        data.npc(npc.getNpcId()).map(NpcRecord::blocId).orElse("")));
        if (hostiles.isEmpty()) return false;
        hostiles.sort(Comparator.comparingDouble(entity::distanceToSqr));
        NpcEntity robber = null;
        for (NpcEntity candidate : hostiles) {
            if (entity.distanceToSqr(candidate) <= range * range) {
                robber = candidate;
                break;
            }
        }
        if (robber == null) return false;
        final NpcEntity robberNpc = robber;
        final UUID robberNpcId = robber.getNpcId();
        int percent = Math.max(1, Math.min(100, NewFrontiersConfig.TRADE_CARAVAN_ROBBERY_PERCENT.get()));
        List<ItemStack> stolen = new ArrayList<>();
        for (int i = 0; i < entity.usableSlots(); i++) {
            ItemStack stack = entity.cargoInventory().getItem(i);
            if (stack.isEmpty()) continue;
            int take = percent >= 100 ? stack.getCount()
                    : Math.min(stack.getCount(), Math.max(1, (int) Math.floor(stack.getCount() * percent / 100.0D)));
            if (take <= 0) continue;
            stolen.add(stack.copyWithCount(take));
            if (take >= stack.getCount()) entity.cargoInventory().setItem(i, ItemStack.EMPTY);
            else entity.cargoInventory().setItem(i, stack.copyWithCount(stack.getCount() - take));
        }
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        long stolenMoney = 0L;
        long remaining = purse == null ? 0L : purse.remaining();
        if (remaining > 0L) {
            stolenMoney = percent >= 100 ? remaining
                    : Math.min(remaining, Math.max(1L, (long) Math.floor(remaining * percent / 100.0D)));
        }
        long cooldown = NewFrontiersConfig.TRADE_CARAVAN_ROBBERY_COOLDOWN_TICKS.get();
        TradeCaravanRecords.TradeIncidentRecord incident = new TradeCaravanRecords.TradeIncidentRecord(
                UUID.randomUUID(), shipment.id(), TradeCaravanRecords.IncidentType.ROBBERY,
                robber.getUUID(), robber.getNpcId(), data.npc(robber.getNpcId()).map(NpcRecord::blocId).orElse(""),
                stolen, stolenMoney, "hostile NPC robbery", tick);
        // Apply monetary theft to canonical NPC purse (supply-conserving), then persist caravan purse.
        if (stolenMoney > 0L) {
            ArmoryRecords.PurseRecord npcPurse = data.npcPurse(robberNpcId)
                    .orElseGet(() -> ArmoryRecords.PurseRecord.empty(robberNpcId));
            data.putNpcPurse(npcPurse.withTxn(stolenMoney, "tradecaravan-robbery:" + incident.id(), tick));
            purse = purse.steal(stolenMoney, tick);
            data.putTradeCaravanPurse(purse);
        } else if (purse != null && !stolen.isEmpty()) {
            data.putTradeCaravanPurse(purse);
        }
        deliverStolenCargo(robber, stolen, level, incident.id());
        recordIncidentObject(incident);
        robberyCount++;
        shipment = shipment.withLoss(stolen, List.of(), stolenMoney, 0L, 0L, tick + cooldown,
                "robbed by hostile NPC for " + stolen.size() + " stack(s) and " + stolenMoney + " credit(s)", tick)
                .withRobbery(1, entity.waypointIndex(), tick);
        data.updateTradeShipment(shipment);
        boolean noCargo = entity.cargoStacks().isEmpty();
        long remainingPayment = purse == null ? 0L : purse.remaining();
        if (noCargo) {
            if (remainingPayment > 0L) {
                SettlementEconomy sourceEconomy = data.economy(shipment.sourceSettlementId()).orElse(null);
                if (sourceEconomy != null) {
                    credit(shipment.sourceSettlementId(), remainingPayment,
                            "tradecaravan:" + shipment.id() + ":payment-refund",
                            "caravan robbed; remaining payment returned", tick);
                    data.putTradeCaravanPurse(purse.refund(remainingPayment, tick));
                    shipment = shipment.withLoss(List.of(), List.of(), 0L, 0L, remainingPayment,
                            tick + cooldown, "all cargo stolen; remaining payment refunded to source", tick);
                }
            }
            shipment = shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.ROBBED,
                    "robbery emptied caravan cargo", tick);
            data.updateTradeShipment(shipment);
            removeCaravanEntity(entity);
        } else {
            syncEntity(entity, shipment, purse, level);
        }
        return true;
    }

    private void deliverStolenCargo(NpcEntity robber, List<ItemStack> stolen, ServerLevel level, UUID incidentId) {
        if (stolen.isEmpty()) return;
        List<ItemStack> remaining = new ArrayList<>();
        ArmoryRecords.LoadoutRecord loadout = data.loadout(robber.getNpcId()).orElse(null);
        // Only put stolen cargo into an already-armed loadout; an unarmed loadout is re-evaluated by the
        // armory tick and would overwrite carried stacks. Otherwise stolen cargo drops physically.
        boolean canCarry = loadout != null && !loadout.weapon().isEmpty()
                && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(loadout.status());
        if (canCarry) {
            for (ItemStack stack : stolen) {
                ItemStack copy = stack.copy();
                int left = copy.getCount();
                for (int slot = 0; slot < robber.armoryInventory().getContainerSize() && left > 0; slot++) {
                    ItemStack existing = robber.armoryInventory().getItem(slot);
                    if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, copy)) {
                        int space = Math.max(0, existing.getMaxStackSize() - existing.getCount());
                        int move = Math.min(space, left);
                        if (move > 0) {
                            existing.setCount(existing.getCount() + move);
                            robber.armoryInventory().setItem(slot, existing);
                            left -= move;
                        }
                    }
                }
                for (int slot = 0; slot < robber.armoryInventory().getContainerSize() && left > 0; slot++) {
                    if (!robber.armoryInventory().getItem(slot).isEmpty()) continue;
                    int move = Math.min(copy.getMaxStackSize(), left);
                    robber.armoryInventory().setItem(slot, copy.copyWithCount(move));
                    left -= move;
                }
                if (left > 0) remaining.add(copy.copyWithCount(left));
            }
            try {
                List<ItemStack> carried = new ArrayList<>();
                for (int i = 0; i < robber.armoryInventory().getContainerSize(); i++) {
                    if (!robber.armoryInventory().getItem(i).isEmpty()) {
                        carried.add(robber.armoryInventory().getItem(i).copy());
                    }
                }
                ItemStack weapon = robber.getMainHandItem().isEmpty() ? loadout.weapon().copy()
                        : robber.getMainHandItem().copy();
                data.putLoadout(loadout.withStacks(weapon, carried, now(), "carried stolen caravan cargo"));
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not persist robber cargo for {}: {}", robber.getNpcId(), e.getMessage());
                remaining.addAll(stolen);
                robber.armoryInventory().clearContent();
            }
        } else {
            remaining.addAll(stolen);
        }
        dropStacks(level, robber.blockPosition(), remaining, incidentId, "stolen");
    }

    private void dropStacks(ServerLevel level, BlockPos pos, List<ItemStack> stacks, UUID idSeed, String phase) {
        if (stacks == null || stacks.isEmpty()) return;
        if (!level.isLoaded(pos)) return;
        int index = 0;
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            UUID dropId = UUID.nameUUIDFromBytes((idSeed + ":" + phase + ":drop:" + index++)
                    .getBytes(StandardCharsets.UTF_8));
            if (level.getEntity(dropId) != null) continue;
            ItemEntity item = new ItemEntity(level, pos.getX() + 0.5D, pos.getY() + 0.25D,
                    pos.getZ() + 0.5D, stack.copy());
            item.setUUID(dropId);
            item.setPickUpDelay(0);
            level.addFreshEntity(item);
        }
    }

    private void attemptDeliver(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                                ServerLevel level, long tick) throws SettlementDataException {
        SettlementRecord destination = data.get(shipment.destinationSettlementId()).orElse(null);
        if (destination == null || !data.isSettlementActive(destination.id())) {
            initiateReturn(shipment, entity, level, tick, "destination unavailable at delivery; returning");
            return;
        }
        if (entity.blockPosition().distSqr(destination.center()) > 32.0D * 32.0D) {
            return; // physical carrier has not reached the destination settlement yet
        }
        List<ItemStack> cargo = entity.cargoStacks();
        List<ContainerRef> containers = tryWarehouseContainers(destination);
        if (containers == null) return; // unloaded/missing warehouse: wait without force-loading/loss
        if (!canInsertAll(containers, cargo)) {
            if (!shipment.stage().equals(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED)) {
                data.updateTradeShipment(shipment.withLifecycle(
                        TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                        "destination warehouse full; cargo remains on physical caravan", tick));
            }
            return;
        }
        int expected = cargo.stream().mapToInt(ItemStack::getCount).sum();
        int inserted = insertStacks(containers, cargo);
        if (inserted != expected) {
            throw new SettlementDataException("destination insertion count mismatch inserted=" + inserted
                    + " expected=" + expected);
        }
        entity.setCargoStacks(List.of());
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        long deliveredMoney = 0L;
        if (purse != null && purse.remaining() > 0L) {
            deliveredMoney = purse.remaining();
            credit(destination.id(), deliveredMoney, "tradecaravan:" + shipment.id() + ":payment-delivery",
                    "trade caravan delivered payment", tick);
            purse = purse.deliver(deliveredMoney, tick);
            data.putTradeCaravanPurse(purse);
        }
        TradeCaravanRecords.TradeShipmentRecord delivered = shipment.withDelivery(cargo, deliveredMoney,
                "delivered cargo and settled payment exactly once", tick).withLifecycle(
                TradeCaravanRecords.ShipmentStage.DELIVERED,
                "delivered cargo and settled payment exactly once", tick);
        data.updateTradeShipment(delivered);
        syncEntity(entity, delivered, purse, level);
        deliveredCount++;
        removeCaravanEntity(entity);
    }

    private void attemptReturn(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                               ServerLevel level, long tick) throws SettlementDataException {
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        if (source == null || !data.isSettlementActive(source.id())) {
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "source settlement unavailable for return; recovery required", tick));
            return;
        }
        if (entity.blockPosition().distSqr(source.center()) > 32.0D * 32.0D) {
            return; // physical carrier has not physically returned to the source settlement
        }
        List<ItemStack> cargo = entity.cargoStacks();
        List<ContainerRef> containers = tryWarehouseContainers(source);
        if (containers == null) return;
        if (!canInsertAll(containers, cargo)) {
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "source warehouse full for return; cargo remains on physical caravan", tick));
            return;
        }
        int expected = cargo.stream().mapToInt(ItemStack::getCount).sum();
        int inserted = insertStacks(containers, cargo);
        if (inserted != expected) throw new SettlementDataException("source return insertion mismatch");
        entity.setCargoStacks(List.of());
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        long refunded = 0L;
        if (purse != null && purse.remaining() > 0L) {
            refunded = purse.remaining();
            credit(source.id(), refunded, "tradecaravan:" + shipment.id() + ":payment-refund",
                    "trade caravan cancelled; escrow refunded", tick);
            purse = purse.refund(refunded, tick);
            data.putTradeCaravanPurse(purse);
        }
        TradeCaravanRecords.TradeShipmentRecord updated = shipment.withLoss(List.of(), List.of(), 0L, 0L,
                refunded, shipment.nextRobberyTick(), "caravan returned to source; remaining escrow refunded", tick)
                .withLifecycle(TradeCaravanRecords.ShipmentStage.CANCELLED,
                        "caravan returned to source; remaining escrow refunded", tick);
        data.updateTradeShipment(updated);
        removeCaravanEntity(entity);
    }

    private void syncEntity(TradeCaravanEntity entity, TradeCaravanRecords.TradeShipmentRecord shipment,
                            TradeCaravanRecords.TradeCaravanPurseRecord purse, ServerLevel level) {
        if (entity == null) return;
        if (!entity.route().equals(shipment.route()) && !shipment.route().isEmpty()
                && entity.isRouteComplete()) {
            entity.setRoute(shipment.route(), Math.min(shipment.waypointIndex(), shipment.route().size() - 1));
        }
        int aliveEscorts = 0;
        for (UUID escortId : shipment.escortNpcIds()) {
            if (data.npc(escortId).map(NpcRecord::isAlive).orElse(false)) aliveEscorts++;
        }
        entity.syncTradeData(shipment.stage().name(), purse == null ? 0L : purse.remaining(),
                aliveEscorts, entity.cargoItemCount());
    }

    public void cancel(UUID shipmentId) throws SettlementDataException {
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(shipmentId)
                .orElseThrow(() -> new SettlementDataException("unknown physical trade shipment: " + shipmentId));
        if (shipment.stage().terminal()) throw new SettlementDataException("shipment is already terminal: " + shipment.stage());
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) throw new SettlementDataException("shipment dimension not loaded");
        long tick = now();
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c ? c : null);
        if (entity == null) {
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "carrier not loaded; cancel requested recovery required", tick));
            return;
        }
        if (shipment.route().isEmpty()) {
            attemptReturn(shipment, entity, level, tick);
            return;
        }
        BlockPos sourceStart = shipment.route().getFirst();
        if (entity.blockPosition().distSqr(sourceStart) <= 64.0D && entity.waypointIndex() == 0) {
            attemptReturn(shipment, entity, level, tick);
            return;
        }
        initiateReturn(shipment, entity, level, tick, "cancelled; returning to source");
    }

    public void recover(UUID shipmentId) throws SettlementDataException {
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(shipmentId)
                .orElseThrow(() -> new SettlementDataException("unknown physical trade shipment: " + shipmentId));
        if (shipment.stage().terminal()) {
            throw new SettlementDataException("shipment is terminal: " + shipment.stage());
        }
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) throw new SettlementDataException("shipment dimension not loaded");
        long tick = now();
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c && c.isAlive() ? c : null);
        if (entity == null) {
            if (shipment.route().isEmpty()) {
                throw new SettlementDataException("shipment has no route for recovery");
            }
            BlockPos anchor = shipment.route().get(Math.min(shipment.waypointIndex(), shipment.route().size() - 1));
            if (!level.isLoaded(anchor)) {
                throw new SettlementDataException("carrier chunk unloaded; wait for normal loading (no force-loading)");
            }
            // Only reconstruct in a fully loaded local chunk neighborhood so an unloaded original cannot duplicate.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (!level.isLoaded(new BlockPos(anchor.getX() + dx * 16, anchor.getY(), anchor.getZ() + dz * 16))) {
                        throw new SettlementDataException("adjacent carrier chunk unloaded; wait for normal loading");
                    }
                }
            }
            List<ItemStack> remaining = shipment.remainingManifestCargo();
            if (remaining.isEmpty()) {
                data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.LOST,
                        "no recoverable cargo remains", tick));
                return;
            }
            UUID newEntityId = UUID.nameUUIDFromBytes(("newfrontiers:tradecaravan:recovery:" + shipment.id()
                    + ":" + shipment.updatedTick()).getBytes(StandardCharsets.UTF_8));
            TradeCaravanEntity replacement = TradeCaravanRegistry.CARAVAN.get().create(level);
            if (replacement == null) throw new SettlementDataException("could not create recovery caravan entity");
            replacement.setUUID(newEntityId);
            double maxHealth = NewFrontiersConfig.TRADE_CARAVAN_MAX_HEALTH.get();
            if (replacement.getAttribute(Attributes.MAX_HEALTH) != null) {
                replacement.getAttribute(Attributes.MAX_HEALTH).setBaseValue(maxHealth);
            }
            replacement.setHealth((float) maxHealth);
            replacement.configure(shipment.id(), shipment.sourceFaction(), "recovered", "destination",
                    shipment.route(), shipment.waypointIndex());
            replacement.setCargoStacks(remaining);
            replacement.moveTo(anchor.getX() + 0.5D, anchor.getY(), anchor.getZ() + 0.5D, 0.0F, 0.0F);
            if (!level.addFreshEntity(replacement)) throw new SettlementDataException("level rejected recovery caravan");
            TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id())
                    .map(p -> p.withCaravan(newEntityId, tick)).orElse(null);
            if (purse != null) data.putTradeCaravanPurse(purse);
            TradeCaravanRecords.ShipmentStage nextStage = shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                    ? TradeCaravanRecords.ShipmentStage.RETURNING : TradeCaravanRecords.ShipmentStage.IN_TRANSIT;
            shipment = shipment.withCaravan(newEntityId, shipment.escortNpcIds(), tick)
                    .withLifecycle(nextStage, "physical caravan recovered from persistent escrow", tick);
            data.updateTradeShipment(shipment);
            recordIncident(shipment, TradeCaravanRecords.IncidentType.RECOVERY, null, null, remaining, 0L,
                    "physical caravan recovered", tick);
            recoveryCount++;
            syncEntity(replacement, shipment, purse, level);
            return;
        }
        entity.clearStuck();
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED) {
            recordIncident(shipment, TradeCaravanRecords.IncidentType.RECOVERY, entity, null, List.of(), 0L,
                    "existing physical carrier recovered/resumed by operator", tick);
            TradeCaravanRecords.ShipmentStage resumed = shipment.message().contains("return")
                    || shipment.message().contains("source warehouse") ? TradeCaravanRecords.ShipmentStage.RETURNING
                    : (entity.isRouteComplete() ? TradeCaravanRecords.ShipmentStage.ARRIVED
                    : TradeCaravanRecords.ShipmentStage.IN_TRANSIT);
            shipment = shipment.withLifecycle(resumed, "recovery requested; resuming route", tick);
            data.updateTradeShipment(shipment);
            recoveryCount++;
        }
        reconcileShipment(shipment, tick);
    }

    /** Physical hostile targeting guard used by NPC caravan target goal. */
    public boolean isHostileToCaravan(NpcEntity attacker, TradeCaravanEntity caravan) {
        if (attacker == null || caravan == null || attacker.getNpcId() == null || caravan.shipmentId() == null) {
            return false;
        }
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(caravan.shipmentId()).orElse(null);
        if (shipment == null || !shipment.stage().active() || !caravan.isAlive()) return false;
        NpcRecord record = data.npc(attacker.getNpcId()).orElse(null);
        if (record == null || record.blocId() == null || record.blocId().isBlank()) return false;
        return FactionDiplomacy.isHostile(data, record.blocId(), shipment.sourceFaction());
    }

    private void recordIncident(TradeCaravanRecords.TradeShipmentRecord shipment,
                                TradeCaravanRecords.IncidentType type, LivingEntity attackerEntity,
                                UUID attackerNpcId, List<ItemStack> cargo, long money,
                                String message, long tick) {
        UUID entityId = attackerEntity == null ? null : attackerEntity.getUUID();
        UUID npcId = attackerNpcId;
        String attackerFaction = "";
        if (attackerEntity instanceof NpcEntity npc && npc.getNpcId() != null) {
            npcId = npc.getNpcId();
            attackerFaction = data.npc(npcId).map(NpcRecord::blocId).orElse("");
        }
        recordIncidentObject(new TradeCaravanRecords.TradeIncidentRecord(UUID.randomUUID(), shipment.id(),
                type, entityId, npcId, attackerFaction, cargo, money, message, tick));
    }

    private void recordIncidentObject(TradeCaravanRecords.TradeIncidentRecord incident) {
        try {
            data.addTradeIncident(incident);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not persist trade incident for {}: {}", incident.shipmentId(), e.getMessage());
        }
    }

    private void removeCaravanEntity(TradeCaravanEntity entity) {
        if (entity == null) return;
        entity.setCargoStacks(List.of());
        entity.getNavigation().stop();
        if (entity.isAlive()) entity.discard();
    }

    private NpcEntity findNpcEntity(UUID npcId, ServerLevel level) {
        NpcRecord record = data.npc(npcId).orElse(null);
        if (record == null || record.entityUuid() == null) return null;
        Entity entity = level.getEntity(record.entityUuid());
        return entity instanceof NpcEntity npc && npc.isAlive() ? npc : null;
    }

    private void handleCaravanDeath(TradeCaravanEntity entity, net.minecraft.world.damagesource.DamageSource source) {
        if (entity == null || entity.shipmentId() == null) return;
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(entity.shipmentId()).orElse(null);
        if (shipment == null || shipment.stage().terminal()) {
            entity.setCargoStacks(List.of());
            return;
        }
        if (shipment.caravanEntityId() != null && !shipment.caravanEntityId().equals(entity.getUUID())) {
            entity.setCargoStacks(List.of()); // stale non-authoritative carrier; authoritative carrier owns cargo
            return;
        }
        long tick = now();
        ServerLevel level = entity.level() instanceof ServerLevel sl ? sl : null;
        List<ItemStack> remaining = entity.cargoStacks();
        entity.setCargoStacks(List.of());
        UUID incidentId = UUID.randomUUID();
        if (level != null) dropStacks(level, entity.blockPosition(), remaining, incidentId, "destroyed");
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        long refunded = 0L;
        if (purse != null && purse.remaining() > 0L) {
            SettlementEconomy sourceEconomy = data.economy(shipment.sourceSettlementId()).orElse(null);
            if (sourceEconomy != null) {
                try {
                    credit(shipment.sourceSettlementId(), purse.remaining(),
                            "tradecaravan:" + shipment.id() + ":payment-refund",
                            "caravan destroyed; remaining escrow refunded", tick);
                    refunded = purse.remaining();
                    purse = purse.refund(refunded, tick);
                    data.putTradeCaravanPurse(purse);
                } catch (SettlementDataException e) {
                    LOGGER.warn("Could not refund destroyed caravan {}: {}", shipment.id(), e.getMessage());
                }
            }
        }
        TradeCaravanRecords.TradeShipmentRecord updated = shipment
                .withLoss(List.of(), remaining, 0L, 0L, refunded, shipment.nextRobberyTick(),
                        "physical caravan destroyed; remaining cargo dropped and escrow refunded", tick)
                .withLifecycle(TradeCaravanRecords.ShipmentStage.LOST,
                        "physical caravan destroyed; remaining cargo dropped and escrow refunded", tick);
        try {
            data.updateTradeShipment(updated);
        } catch (SettlementDataException e) {
            LOGGER.error("Could not persist destroyed caravan shipment {}: {}", shipment.id(), e.getMessage());
        }
        String attackerFaction = "";
        UUID attackerNpc = null;
        Entity attackerEntity = source == null ? null : source.getEntity();
        if (attackerEntity instanceof NpcEntity npc && npc.getNpcId() != null) {
            attackerNpc = npc.getNpcId();
            attackerFaction = data.npc(attackerNpc).map(NpcRecord::blocId).orElse("");
        }
        recordIncidentObject(new TradeCaravanRecords.TradeIncidentRecord(incidentId, shipment.id(),
                TradeCaravanRecords.IncidentType.DESTRUCTION,
                attackerEntity == null ? null : attackerEntity.getUUID(), attackerNpc, attackerFaction,
                remaining, refunded, "caravan destroyed; physical cargo dropped at "
                + entity.blockPosition().toShortString(), tick));
    }

    public static void onCaravanEntityDeath(TradeCaravanEntity entity,
                                            net.minecraft.world.damagesource.DamageSource source) {
        TradeCaravanService service = current;
        if (service != null && entity != null) service.handleCaravanDeath(entity, source);
    }

    /** Discards stale/duplicate carrier projections before they can duplicate cargo or delivery. */
    public static void onCaravanEntityTick(TradeCaravanEntity entity) {
        TradeCaravanService service = current;
        if (service == null || entity == null || entity.shipmentId() == null) return;
        if (entity.tickCount % 10 != 0) return;
        TradeCaravanRecords.TradeShipmentRecord shipment = service.data.tradeShipment(entity.shipmentId()).orElse(null);
        if (shipment == null || !shipment.stage().active()
                || shipment.caravanEntityId() == null
                || !shipment.caravanEntityId().equals(entity.getUUID())) {
            entity.setCargoStacks(List.of());
            entity.getNavigation().stop();
            entity.discard();
        }
    }

    /** Loaded caravan entity for an active escort NPC, used by TradeCaravanEscortGoal. */
    public TradeCaravanEntity escortCaravan(UUID npcId) {
        if (npcId == null || server == null) return null;
        for (TradeCaravanRecords.TradeShipmentRecord shipment : data.tradeShipments()) {
            if (!shipment.stage().active() || !shipment.escortNpcIds().contains(npcId)) continue;
            if (shipment.caravanEntityId() == null) continue;
            ServerLevel level = server.getLevel(shipment.dimensionKey());
            if (level == null) continue;
            Entity entity = level.getEntity(shipment.caravanEntityId());
            if (entity instanceof TradeCaravanEntity caravan && caravan.isAlive()) return caravan;
        }
        return null;
    }

    public boolean isActiveEscort(UUID npcId) {
        return escortCaravan(npcId) != null;
    }

    private long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public String metricsSummary() {
        return "passes=" + passes + " lastPassMs="
                + String.format(java.util.Locale.ROOT, "%.3f", lastPassNanos / 1_000_000.0)
                + " lastPassWork=" + lastPassWork
                + " shipments=" + data.tradeShipments().size()
                + " active=" + data.tradeShipments().stream().filter(s -> s.stage().active()).count()
                + " delivered=" + deliveredCount + " robberies=" + robberyCount
                + " recoveries=" + recoveryCount
                + " purses=" + data.tradeCaravanPurses().size()
                + " incidents=" + data.tradeIncidents().size();
    }
}
