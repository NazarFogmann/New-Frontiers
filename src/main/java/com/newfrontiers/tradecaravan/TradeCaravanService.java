// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.WarehouseReservations;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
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
import java.util.HashMap;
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
import net.minecraft.world.level.block.entity.BlockEntity;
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
    private int shipmentCursor;
    private int terminalCursor;
    private long passes;
    private long lastPassNanos;
    private int lastPassWork;
    private long deliveredCount;
    private long robberyCount;
    private long recoveryCount;
    private final Map<UUID, UUID> escortShipmentIndex = new HashMap<>();
    private boolean escortIndexBuilt;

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
        service.rebuildEscortIndex();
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
        int start = activeShipments.isEmpty() ? 0 : Math.floorMod(shipmentCursor, activeShipments.size());
        int count = Math.min(limit, activeShipments.size());
        int work = 0;
        for (int i = 0; i < count; i++) {
            TradeCaravanRecords.TradeShipmentRecord shipment =
                    activeShipments.get((start + i) % activeShipments.size());
            work++;
            try {
                reconcileShipment(shipment, tick);
            } catch (Exception e) {
                LOGGER.warn("Trade caravan shipment {} reconcile failed: {}", shipment.id(), e.getMessage());
            }
        }
        shipmentCursor = activeShipments.isEmpty() ? 0 : (start + count) % activeShipments.size();
        try {
            cleanupTerminalShipments(tick);
        } catch (Exception e) {
            LOGGER.warn("Trade caravan terminal cleanup failed: {}", e.getMessage());
        }
        return work;
    }

    private void cleanupTerminalShipments(long tick) {
        int processed = 0;
        List<TradeCaravanRecords.TradeShipmentRecord> terminal = data.tradeShipments().stream()
                .filter(record -> record.stage().terminal())
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        int start = terminal.isEmpty() ? 0 : Math.floorMod(terminalCursor, terminal.size());
        for (int i = 0; i < terminal.size(); i++) {
            TradeCaravanRecords.TradeShipmentRecord shipment = terminal.get((start + i) % terminal.size());
            terminalCursor = (start + i + 1) % terminal.size();
            if (processed >= 4) break;
            boolean needsEscortDismiss = false;
            for (UUID escortId : shipment.escortNpcIds()) {
                String key = TreasuryOperations.boundedKey(
                        "tradecaravan:" + shipment.id() + ":escort-dismiss:" + escortId);
                if (!data.isOperationApplied(key)) {
                    needsEscortDismiss = true;
                    break;
                }
            }
            boolean purseMismatch = shipment.paymentAmount() > 0L
                    && data.tradeCaravanPurse(shipment.id())
                    .map(purse -> purse.initialAmount() != shipment.paymentAmount()
                            || purse.remaining() != shipment.remainingPayment()
                            || purse.delivered() != shipment.paymentDelivered()
                            || purse.refunded() != shipment.paymentRefunded()
                            || purse.stolen() != shipment.paymentStolen())
                    .orElse(true);
            boolean refundPending = shipment.paymentRefunded() > 0L && !isTerminalRefundApplied(shipment);
            boolean dropPending = !shipment.droppedCargo().isEmpty()
                    && shipment.lastCarrierPos() != null
                    && !data.isOperationApplied(TreasuryOperations.boundedKey(
                            "tradecaravan:" + shipment.id() + ":cargo-dropped"));
            if (!needsEscortDismiss && !purseMismatch && !refundPending && !dropPending) continue;
            processed++;
            if (needsEscortDismiss) dismissEscorts(shipment, tick);
            if (purseMismatch) {
                try {
                    data.putTradeCaravanPurse(canonicalPurse(shipment, tick));
                } catch (SettlementDataException e) {
                    LOGGER.warn("Could not reconcile terminal purse for {}: {}", shipment.id(), e.getMessage());
                }
            }
            if (refundPending) {
                UUID sourceId = shipment.sourceSettlementId();
                if (canCreditSettlement(sourceId)) {
                    try {
                        TreasuryOperations.credit(data, sourceId, shipment.paymentRefunded(),
                                "tradecaravan:" + shipment.id() + ":payment-refund",
                                "terminal caravan settlement refund retry", tick);
                    } catch (SettlementDataException | RuntimeException e) {
                        LOGGER.warn("Terminal refund retry pending for shipment {}: {}",
                                shipment.id(), e.getMessage());
                    }
                } else {
                    String forfeitKey = "tradecaravan:" + shipment.id() + ":refund-forfeited";
                    if (!data.isOperationApplied(TreasuryOperations.boundedKey(forfeitKey))) {
                        recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE,
                                null, null, List.of(), shipment.paymentRefunded(),
                                "terminal refund forfeited: source settlement unavailable", tick,
                                "tradecaravan:" + shipment.id() + ":incident:refund-forfeited",
                                UUID.nameUUIDFromBytes((shipment.id() + ":refund-forfeited")
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                        try {
                            TreasuryOperations.recordReceipt(data, forfeitKey,
                                    "trade-caravan-refund-forfeit", tick);
                        } catch (SettlementDataException | RuntimeException e) {
                            LOGGER.warn("Could not record refund forfeiture for shipment {}: {}",
                                    shipment.id(), e.getMessage());
                        }
                    }
                }
            }
            if (dropPending) {
                ServerLevel level = server == null ? null : server.getLevel(shipment.dimensionKey());
                BlockPos anchor = shipment.lastCarrierPos();
                if (level != null && anchor != null && level.isLoaded(anchor)) {
                    UUID incidentId = UUID.nameUUIDFromBytes((shipment.id() + ":destruction")
                            .getBytes(StandardCharsets.UTF_8));
                    boolean dropped = dropStacks(level, anchor, shipment.droppedCargo(), incidentId, "destroyed");
                    if (dropped) {
                        try {
                            TreasuryOperations.recordReceipt(data,
                                    "tradecaravan:" + shipment.id() + ":cargo-dropped",
                                    "trade-caravan-destruction-drop", tick);
                        } catch (SettlementDataException e) {
                            LOGGER.warn("Could not record dropped-cargo receipt for {}: {}",
                                    shipment.id(), e.getMessage());
                        }
                    } else {
                        LOGGER.warn("Terminal cargo drop retry pending for shipment {} at {}",
                                shipment.id(), anchor.toShortString());
                    }
                }
            }
        }
    }

    private boolean isTerminalRefundApplied(TradeCaravanRecords.TradeShipmentRecord shipment) {
        String reference = "tradecaravan:" + shipment.id() + ":payment-refund";
        if (data.isOperationApplied(TreasuryOperations.boundedKey(
                "tradecaravan:" + shipment.id() + ":refund-forfeited"))) {
            return true;
        }
        if (data.isOperationApplied(TreasuryOperations.currencyKey(shipment.sourceSettlementId(), reference))) {
            return true;
        }
        return data.economy(shipment.sourceSettlementId())
                .map(economy -> TreasuryOperations.hasCurrencyReference(economy, reference))
                .orElse(false);
    }

    private boolean canCreditSettlement(UUID settlementId) {
        return settlementId != null && data.get(settlementId).isPresent()
                && data.isSettlementActive(settlementId) && !data.isEconomyQuarantined(settlementId);
    }

    // ---------------------------------------------------------------- dispatch

    public synchronized TradeCaravanRecords.TradeShipmentRecord dispatch(
            UUID sourceId, UUID destinationId, ResourceLocation itemId, int quantity, long payment,
            int requestedEscorts) throws SettlementDataException {
        return dispatch(sourceId, destinationId, itemId, quantity, payment, requestedEscorts,
                UUID.randomUUID().toString());
    }

    /** Idempotent keyed dispatch: identical replay returns the existing shipment, differing params conflict. */
    public synchronized TradeCaravanRecords.TradeShipmentRecord dispatch(
            UUID sourceId, UUID destinationId, ResourceLocation itemId, int quantity, long payment,
            int requestedEscorts, String idempotencyKey) throws SettlementDataException {
        if (sourceId == null || destinationId == null || itemId == null) {
            throw new SettlementDataException("caravan source, destination and item are required");
        }
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty()) {
            throw new SettlementDataException("caravan dispatch idempotency key is required");
        }
        if (sourceId.equals(destinationId)) {
            throw new SettlementDataException("caravan source and destination must differ");
        }
        if (quantity <= 0 || quantity > NewFrontiersConfig.TRADE_CARAVAN_MAX_SHIPMENT_ITEMS.get()) {
            throw new SettlementDataException("invalid caravan shipment quantity: " + quantity);
        }
        if (payment < 0L) throw new SettlementDataException("caravan payment must not be negative");
        int escorts = requestedEscorts < 0
                ? NewFrontiersConfig.TRADE_CARAVAN_ESCORTS_PER_CARAVAN.get() : requestedEscorts;
        if (escorts > 6) throw new SettlementDataException("escort count exceeds bounded maximum 6");
        UUID shipmentId = UUID.nameUUIDFromBytes(
                ("newfrontiers:tradecaravan:dispatch:" + key).getBytes(StandardCharsets.UTF_8));
        String dispatchReceipt = TreasuryOperations.boundedKey("tradecaravan:dispatch:" + key);
        TradeCaravanRecords.TradeShipmentRecord existing = data.tradeShipment(shipmentId).orElse(null);
        if (existing != null) {
            if (!dispatchMatches(existing, sourceId, destinationId, itemId, quantity, payment, escorts)) {
                throw new SettlementDataException("caravan dispatch idempotency key conflict for " + key);
            }
            return existing;
        }
        if (data.isOperationApplied(dispatchReceipt)) {
            throw new SettlementDataException("caravan dispatch already applied but shipment record is missing: "
                    + key);
        }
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
        data.ensureEconomy(sourceId);
        long available = data.availableCurrency(sourceId);
        if (payment > available) {
            throw new SettlementDataException("source settlement treasury cannot fund payment " + payment
                    + " (available " + available + ")");
        }
        long tick = now();
        UUID entityId = UUID.nameUUIDFromBytes(("newfrontiers:tradecaravan:" + shipmentId)
                .getBytes(StandardCharsets.UTF_8));
        TradeCaravanEntity entity = null;
        List<UUID> createdEscorts = new ArrayList<>();
        List<ItemStack> extractedActual = new ArrayList<>();
        TradeCaravanRecords.TradeShipmentRecord shipment = null;
        boolean paymentDebited = false;
        boolean shipmentStored = false;
        boolean purseStored = false;
        boolean cargoWithdrawn = false;
        try {
            extractStacks(sourceContainers, item, quantity, extractedActual);
            cargoWithdrawn = true;
            if (payment > 0L) {
                TreasuryOperations.debit(data, sourceId, payment, "tradecaravan:" + shipmentId + ":escrow",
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
            entity.setCargoStacks(extractedActual);
            entity.moveTo(start.getX() + 0.5D, start.getY(), start.getZ() + 0.5D, 0.0F, 0.0F);
            if (!level.addFreshEntity(entity)) throw new SettlementDataException("level rejected physical caravan entity");
            shipment = new TradeCaravanRecords.TradeShipmentRecord(shipmentId, sourceId, destinationId,
                    source.factionId(), destination.factionId(), source.dimension().location().toString(),
                    extractedActual, List.of(), List.of(), List.of(), payment, 0L, 0L, 0L, route, 0,
                    entityId, List.of(), TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
                    "dispatched with physical cargo and escorts", 0, 0L, tick, tick,
                    start, null, null);
            TradeCaravanRecords.TradeCaravanPurseRecord purse =
                    TradeCaravanRecords.TradeCaravanPurseRecord.escrow(shipmentId, sourceId, destinationId,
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
            data.recordOperationApplied(dispatchReceipt, "trade-caravan-dispatch", Math.max(0L, tick));
            indexShipment(shipment);
            return shipment;
        } catch (SettlementDataException | RuntimeException e) {
            if (shipmentStored) {
                try {
                    data.removeTradeShipment(shipmentId);
                } catch (RuntimeException rollback) {
                    LOGGER.error("Caravan dispatch rollback could not remove shipment {}: {}",
                            shipmentId, rollback.getMessage());
                    e.addSuppressed(rollback);
                }
            }
            if (purseStored) {
                try {
                    data.removeTradeCaravanPurse(shipmentId);
                } catch (RuntimeException rollback) {
                    LOGGER.error("Caravan dispatch rollback could not remove purse {}: {}",
                            shipmentId, rollback.getMessage());
                    e.addSuppressed(rollback);
                }
            }
            if (paymentDebited) {
                try {
                    TreasuryOperations.credit(data, sourceId, payment,
                            "tradecaravan:" + shipmentId + ":dispatch-rollback",
                            "caravan dispatch rollback", now());
                } catch (Exception rollback) {
                    LOGGER.error("CARAVAN DISPATCH ROLLBACK REFUND FAILED shipment={} source={} amount={}: {}",
                            shipmentId, sourceId, payment, rollback.getMessage(), rollback);
                    e.addSuppressed(rollback);
                }
            }
            if (cargoWithdrawn) {
                rollbackExtractedCargo(sourceContainers, extractedActual, level, start, shipmentId);
            }
            cleanupCreatedEscorts(createdEscorts, level, start, shipmentId);
            if (shipment != null) unindexShipment(shipment);
            if (entity != null && entity.isAlive()) entity.discard();
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("caravan dispatch failed: " + e.getMessage(), e);
        }
    }

    private static boolean dispatchMatches(TradeCaravanRecords.TradeShipmentRecord existing,
            UUID sourceId, UUID destinationId, ResourceLocation itemId, int quantity, long payment,
            int escorts) {
        if (!existing.sourceSettlementId().equals(sourceId)
                || !existing.destinationSettlementId().equals(destinationId)
                || existing.paymentAmount() != payment) {
            return false;
        }
        long total = 0L;
        for (ItemStack stack : existing.manifestCargo()) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (!itemId.equals(id)) return false;
            total += stack.getCount();
        }
        if (total != quantity) return false;
        return escorts <= 0 || existing.escortNpcIds().size() == escorts;
    }

    private void rollbackExtractedCargo(List<ContainerRef> containers, List<ItemStack> extracted,
            ServerLevel level, BlockPos start, UUID shipmentId) {
        if (extracted.isEmpty()) return;
        try {
            List<ItemStack> remainder = insertStacksExact(containers, extracted);
            if (!remainder.isEmpty()) {
                int count = remainder.stream().mapToInt(ItemStack::getCount).sum();
                LOGGER.error("CARAVAN DISPATCH ROLLBACK could not reinsert {} item(s) for shipment {}; "
                        + "dropping remainder physically at {}", count, shipmentId, start.toShortString());
                if (level.isLoaded(start)) {
                    dropStacks(level, start, remainder,
                            UUID.nameUUIDFromBytes((shipmentId + ":dispatch-rollback").getBytes(
                                    StandardCharsets.UTF_8)), "rollback-remainder");
                } else {
                    LOGGER.error("CARAVAN DISPATCH ROLLBACK remainder at unloaded start {} for shipment {} "
                            + "could not be dropped", start.toShortString(), shipmentId);
                }
            }
        } catch (Exception rollback) {
            LOGGER.error("CARAVAN DISPATCH ROLLBACK cargo restore failed for shipment {}: {}",
                    shipmentId, rollback.getMessage(), rollback);
        }
    }

    private void cleanupCreatedEscorts(List<UUID> escortIds, ServerLevel level, BlockPos start,
            UUID shipmentId) {
        if (escortIds.isEmpty()) return;
        NpcService npcService = NpcService.current().orElse(null);
        ArmoryService armory = ArmoryService.current().orElse(null);
        for (UUID escortId : escortIds) {
            if (armory != null) {
                try {
                    List<ItemStack> remainder = armory.reclaimIssuedLoadout(escortId);
                    if (!remainder.isEmpty()) {
                        if (level.isLoaded(start)) {
                            dropStacks(level, start, remainder,
                                    UUID.nameUUIDFromBytes((shipmentId + ":escort-rollback:" + escortId)
                                            .getBytes(StandardCharsets.UTF_8)), "escort-remainder");
                        } else {
                            LOGGER.error("Escort rollback remainder for {} at unloaded {} not dropped",
                                    escortId, start.toShortString());
                        }
                    }
                } catch (Exception rollback) {
                    LOGGER.error("Could not reclaim loadout of rollback escort {}: {}",
                            escortId, rollback.getMessage());
                }
            }
            if (npcService != null) {
                try {
                    npcService.delete(escortId, server);
                } catch (Exception rollback) {
                    LOGGER.error("Could not delete rollback escort {}: {}", escortId, rollback.getMessage());
                }
            } else {
                LOGGER.error("Could not delete rollback escort {}: NpcService unavailable", escortId);
            }
        }
    }

    private void spawnEscorts(SettlementRecord source, ServerLevel level, BlockPos start, int count,
                              long tick, List<UUID> ids) throws SettlementDataException {
        NpcService npcService = NpcService.current().orElse(null);
        if (npcService == null) return;
        for (int i = 0; i < count; i++) {
            NpcRecord record;
            try {
                record = npcService.createEscort(source.id(), "Caravan Escort " + (i + 1), level, start, tick);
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

    private long reservedAt(ServerLevel level, BlockPos pos, ResourceLocation itemId) {
        String dimension = level == null ? "" : level.dimension().location().toString();
        return WarehouseReservations.reservedForItem(data, dimension, pos, itemId);
    }

    private List<ItemStack> simulateExtract(List<ContainerRef> containers, Item item, int quantity) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        List<ItemStack> cargo = new ArrayList<>();
        int remaining = quantity;
        for (ContainerRef ref : containers) {
            if (remaining <= 0) break;
            int physical = 0;
            for (int slot = 0; slot < ref.container().getContainerSize(); slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (!stack.isEmpty() && stack.is(item)) physical += stack.getCount();
            }
            long reserved = reservedAt(ref.level(), ref.pos(), itemId);
            int allowed = (int) Math.min(remaining, WarehouseReservations.available(physical, reserved));
            int taken = 0;
            for (int slot = 0; slot < ref.container().getContainerSize() && taken < allowed; slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(allowed - taken, stack.getCount());
                cargo.add(stack.copyWithCount(take));
                taken += take;
                remaining -= take;
            }
        }
        return remaining == 0 ? List.copyOf(cargo) : List.of();
    }

    private void extractStacks(List<ContainerRef> containers, Item item, int quantity,
            List<ItemStack> out) throws SettlementDataException {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        int remaining = quantity;
        for (ContainerRef ref : containers) {
            if (remaining <= 0) break;
            int physical = 0;
            for (int slot = 0; slot < ref.container().getContainerSize(); slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (!stack.isEmpty() && stack.is(item)) physical += stack.getCount();
            }
            long reserved = reservedAt(ref.level(), ref.pos(), itemId);
            int allowed = (int) Math.min(remaining, WarehouseReservations.available(physical, reserved));
            int taken = 0;
            boolean changed = false;
            for (int slot = 0; slot < ref.container().getContainerSize() && taken < allowed; slot++) {
                ItemStack stack = ref.container().getItem(slot);
                if (stack.isEmpty() || !stack.is(item)) continue;
                int take = Math.min(allowed - taken, stack.getCount());
                ItemStack moved = stack.copyWithCount(take);
                if (take == stack.getCount()) {
                    ref.container().setItem(slot, ItemStack.EMPTY);
                } else {
                    ref.container().setItem(slot, stack.copyWithCount(stack.getCount() - take));
                }
                out.add(moved);
                taken += take;
                remaining -= take;
                changed = true;
            }
            if (changed) ref.container().setChanged();
        }
        if (remaining > 0) {
            throw new SettlementDataException("source warehouse stock changed during extraction (unreserved stock missing)");
        }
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
                container.setChanged();
            }
        }
        return inserted;
    }

    /** Inserts each stack exactly across containers and returns any uninserted remainder stacks. */
    private static List<ItemStack> insertStacksExact(List<ContainerRef> containers, List<ItemStack> stacks) {
        List<ItemStack> remainder = new ArrayList<>();
        for (ItemStack incoming : stacks) {
            if (incoming == null || incoming.isEmpty()) continue;
            int remaining = incoming.getCount();
            for (ContainerRef ref : containers) {
                if (remaining <= 0) break;
                Container container = ref.container();
                boolean changed = false;
                for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                    ItemStack existing = container.getItem(slot);
                    if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, incoming)) {
                        int space = Math.max(0, existing.getMaxStackSize() - existing.getCount());
                        int move = Math.min(space, remaining);
                        if (move > 0) {
                            ItemStack merged = existing.copyWithCount(existing.getCount() + move);
                            if (!container.canPlaceItem(slot, merged)) continue;
                            container.setItem(slot, merged);
                            remaining -= move;
                            changed = true;
                        }
                    }
                }
                for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                    if (!container.getItem(slot).isEmpty()) continue;
                    if (!container.canPlaceItem(slot, incoming.copyWithCount(1))) continue;
                    int move = Math.min(incoming.getMaxStackSize(), remaining);
                    container.setItem(slot, incoming.copyWithCount(move));
                    remaining -= move;
                    changed = true;
                }
                if (changed) container.setChanged();
            }
            if (remaining > 0) remainder.add(incoming.copyWithCount(remaining));
        }
        return List.copyOf(remainder);
    }

    // ---------------------------------------------------------------- pending transfers (P0.6)

    private static final class SimSlot {
        final ContainerRef ref;
        final int slot;
        final ItemStack pre;
        ItemStack post;

        SimSlot(ContainerRef ref, int slot, ItemStack pre) {
            this.ref = ref;
            this.slot = slot;
            this.pre = pre;
            this.post = pre.copy();
        }
    }

    private List<TradeCaravanRecords.SlotSnapshot> planInsertion(List<ContainerRef> containers,
            List<ItemStack> cargo) {
        List<SimSlot> slots = new ArrayList<>();
        for (ContainerRef ref : containers) {
            for (int slot = 0; slot < ref.container().getContainerSize(); slot++) {
                ItemStack existing = ref.container().getItem(slot).copy();
                slots.add(new SimSlot(ref, slot, existing));
            }
        }
        for (ItemStack incoming : cargo) {
            if (incoming == null || incoming.isEmpty()) continue;
            int remaining = incoming.getCount();
            for (SimSlot slot : slots) {
                if (remaining <= 0) break;
                if (!slot.post.isEmpty() && ItemStack.isSameItemSameComponents(slot.post, incoming)) {
                    int space = Math.max(0, slot.post.getMaxStackSize() - slot.post.getCount());
                    int move = Math.min(space, remaining);
                    if (move > 0) {
                        slot.post = slot.post.copyWithCount(slot.post.getCount() + move);
                        remaining -= move;
                    }
                }
            }
            for (SimSlot slot : slots) {
                if (remaining <= 0) break;
                if (!slot.post.isEmpty()) continue;
                if (!slot.ref.container().canPlaceItem(slot.slot, incoming.copyWithCount(1))) continue;
                int move = Math.min(incoming.getMaxStackSize(), remaining);
                slot.post = incoming.copyWithCount(move);
                remaining -= move;
            }
            if (remaining > 0) return null;
        }
        List<TradeCaravanRecords.SlotSnapshot> snapshots = new ArrayList<>();
        for (SimSlot slot : slots) {
            if (!sameStack(slot.pre, slot.post)) {
                snapshots.add(new TradeCaravanRecords.SlotSnapshot(slot.ref.pos(), slot.slot,
                        slot.pre.copy(), slot.post.copy()));
            }
        }
        return List.copyOf(snapshots);
    }

    private static boolean sameStack(ItemStack a, ItemStack b) {
        boolean emptyA = a == null || a.isEmpty();
        boolean emptyB = b == null || b.isEmpty();
        if (emptyA || emptyB) return emptyA && emptyB;
        return ItemStack.isSameItemSameComponents(a, b) && a.getCount() == b.getCount();
    }

    private Map<BlockPos, Container> resolvePendingContainers(ServerLevel level,
            TradeCaravanRecords.PendingTransfer pending) {
        Map<BlockPos, Container> containers = new LinkedHashMap<>();
        for (TradeCaravanRecords.SlotSnapshot snapshot : pending.slots()) {
            BlockPos pos = snapshot.pos();
            Container container = containers.get(pos);
            if (container == null) {
                if (!level.isLoaded(pos)) return null;
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof Container found)) return null;
                containers.put(pos, found);
                container = found;
            }
            if (snapshot.slot() >= container.getContainerSize()) return null;
        }
        return containers;
    }

    private boolean pendingAllMatch(ServerLevel level, TradeCaravanRecords.PendingTransfer pending,
            boolean post) {
        Map<BlockPos, Container> containers = resolvePendingContainers(level, pending);
        if (containers == null) return false;
        for (TradeCaravanRecords.SlotSnapshot snapshot : pending.slots()) {
            Container container = containers.get(snapshot.pos());
            ItemStack live = container.getItem(snapshot.slot());
            ItemStack expected = post ? snapshot.post() : snapshot.pre();
            if (!sameStack(live, expected)) return false;
        }
        return true;
    }

    private boolean applyPendingSlots(ServerLevel level, TradeCaravanRecords.PendingTransfer pending,
            boolean post) {
        Map<BlockPos, Container> containers = resolvePendingContainers(level, pending);
        if (containers == null) return false;
        Map<Container, Boolean> changed = new LinkedHashMap<>();
        for (TradeCaravanRecords.SlotSnapshot snapshot : pending.slots()) {
            Container container = containers.get(snapshot.pos());
            ItemStack target = post ? snapshot.post() : snapshot.pre();
            container.setItem(snapshot.slot(), target.copy());
            changed.put(container, true);
        }
        for (Container container : changed.keySet()) container.setChanged();
        return true;
    }

    private void resumePendingTransfer(TradeCaravanRecords.TradeShipmentRecord shipment, long tick) {
        TradeCaravanRecords.PendingTransfer pending = shipment.pendingTransfer();
        if (pending == null) return;
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) return;
        if (resolvePendingContainers(level, pending) == null) return; // wait without force-loading
        boolean allPost = pendingAllMatch(level, pending, true);
        boolean allPre = pendingAllMatch(level, pending, false);
        try {
            if (allPost) {
                finalizePendingTransfer(shipment, pending, level, tick);
                return;
            }
            if (allPre) {
                if (!applyPendingSlots(level, pending, true)) {
                    LOGGER.warn("Pending transfer for {} could not be applied", shipment.id());
                    return;
                }
                finalizePendingTransfer(shipment, pending, level, tick);
                return;
            }
            String key = "tradecaravan:" + shipment.id() + ":pending-mismatch";
            if (!data.isOperationApplied(TreasuryOperations.boundedKey(key))) {
                recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.RECOVERY, null, null,
                        List.of(), 0L, "pending container transfer slots mismatch; recovery required",
                        tick, key, null);
            }
            TradeCaravanRecords.TradeShipmentRecord flagged = shipment.withLifecycle(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    "pending transfer slot mismatch; operator recovery required", tick);
            data.updateTradeShipment(flagged);
            LOGGER.error("Pending transfer for shipment {} does not match pre or post slot state; "
                    + "marked RECOVERY_REQUIRED without duplicating items", shipment.id());
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.error("Pending transfer resume failed for {}: {}", shipment.id(), e.getMessage());
        }
    }

    private void finalizePendingTransfer(TradeCaravanRecords.TradeShipmentRecord shipment,
            TradeCaravanRecords.PendingTransfer pending, ServerLevel level, long tick)
            throws SettlementDataException {
        boolean deliver = TradeCaravanRecords.PendingTransfer.KIND_DELIVER.equals(pending.kind());
        UUID settlementId = deliver ? shipment.destinationSettlementId() : shipment.sourceSettlementId();
        long due = Math.min(pending.moneyAmount(), shipment.remainingPayment());
        String reference = deliver
                ? "tradecaravan:" + shipment.id() + ":payment-delivery"
                : "tradecaravan:" + shipment.id() + ":payment-refund";
        if (due > 0L) {
            TreasuryOperations.credit(data, settlementId, due, reference,
                    deliver ? "trade caravan delivered payment"
                            : "trade caravan returned/cancelled; escrow refunded", tick);
        }
        TradeCaravanRecords.TradeShipmentRecord finalized;
        if (deliver) {
            finalized = shipment.withDelivery(pending.cargo(), due,
                            "delivered cargo and settled payment exactly once", tick)
                    .withPendingTransfer(null, TradeCaravanRecords.ShipmentStage.DELIVERED,
                            "delivered cargo and settled payment exactly once", tick)
                    .withResume(null, tick);
        } else {
            finalized = shipment.withLoss(List.of(), List.of(), 0L, 0L, due, shipment.nextRobberyTick(),
                            "caravan returned to source; remaining escrow refunded", tick)
                    .withPendingTransfer(null, TradeCaravanRecords.ShipmentStage.CANCELLED,
                            "caravan returned to source; remaining escrow refunded", tick)
                    .withResume(null, tick);
        }
        data.updateTradeShipment(finalized);
        try {
            if (finalized.paymentAmount() > 0L) {
                data.putTradeCaravanPurse(canonicalPurse(finalized, tick));
            }
        } catch (SettlementDataException | RuntimeException purseError) {
            LOGGER.error("FINALIZE PURSE PERSIST FAILED shipment={} terminal state retained; "
                    + "terminal cleanup will reconcile purse: {}", finalized.id(), purseError.getMessage());
        }
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c ? c : null);
        if (entity != null) {
            entity.setCargoStacks(List.of());
            removeCaravanEntity(entity);
        }
        if (deliver) deliveredCount++;
        indexShipment(finalized);
        dismissEscorts(finalized, tick);
    }

    private void tryStartPendingTransfer(TradeCaravanRecords.TradeShipmentRecord shipment,
            TradeCaravanEntity entity, ServerLevel level, long tick, boolean deliver,
            List<ContainerRef> containers, List<ItemStack> cargo,
            TradeCaravanRecords.TradeCaravanPurseRecord purse, String originalStageNote)
            throws SettlementDataException {
        List<TradeCaravanRecords.SlotSnapshot> plan = planInsertion(containers, cargo);
        if (plan == null) {
            throw new SettlementDataException("destination insertion plan exceeded capacity");
        }
        long money = purse == null ? 0L : purse.remaining();
        String kind = deliver ? TradeCaravanRecords.PendingTransfer.KIND_DELIVER
                : TradeCaravanRecords.PendingTransfer.KIND_RETURN;
        TradeCaravanRecords.PendingTransfer pending = new TradeCaravanRecords.PendingTransfer(
                kind, plan, cargo, money, tick);
        TradeCaravanRecords.ShipmentStage finalizingStage = deliver
                ? TradeCaravanRecords.ShipmentStage.DELIVERING
                : TradeCaravanRecords.ShipmentStage.RETURNING_FINALIZE;
        TradeCaravanRecords.TradeShipmentRecord original = shipment;
        TradeCaravanRecords.TradeShipmentRecord withPending = shipment.withPendingTransfer(pending,
                finalizingStage, deliver ? "delivery finalization in progress"
                        : "return finalization in progress", tick);
        boolean persisted = false;
        try {
            data.updateTradeShipment(withPending);
            persisted = true;
            if (!applyPendingSlots(level, pending, true)) {
                throw new SettlementDataException("physical container unavailable during finalization");
            }
            if (!pendingAllMatch(level, pending, true)) {
                throw new SettlementDataException("container slot post-verification mismatch");
            }
            finalizePendingTransfer(withPending, pending, level, tick);
        } catch (SettlementDataException | RuntimeException e) {
            TradeCaravanRecords.TradeShipmentRecord latest = data.tradeShipment(shipment.id()).orElse(null);
            boolean finalized = latest != null && latest.stage().terminal();
            if (finalized) {
                TradeCaravanEntity staleCarrier = latest.caravanEntityId() == null ? null
                        : (level.getEntity(latest.caravanEntityId()) instanceof TradeCaravanEntity c ? c : null);
                if (staleCarrier != null) {
                    staleCarrier.setCargoStacks(List.of());
                    removeCaravanEntity(staleCarrier);
                }
                throw e instanceof SettlementDataException sde ? sde
                        : new SettlementDataException("finalization failed: " + e.getMessage(), e);
            }
            if (persisted) {
                boolean rolledBack = applyPendingSlots(level, pending, false);
                if (!rolledBack) {
                    LOGGER.error("CARAVAN FINALIZATION ROLLBACK SLOTS FAILED shipment={} pending kept for recovery",
                            shipment.id());
                    throw e instanceof SettlementDataException sde ? sde
                            : new SettlementDataException("finalization failed: " + e.getMessage(), e);
                }
                try {
                    data.updateTradeShipment(original);
                } catch (SettlementDataException | RuntimeException rollback) {
                    LOGGER.error("CARAVAN FINALIZATION ROLLBACK SHIPMENT FAILED shipment={}: {}",
                            shipment.id(), rollback.getMessage());
                    e.addSuppressed(rollback);
                }
            }
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("finalization failed: " + e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------- reconciliation

    private void reconcileShipment(TradeCaravanRecords.TradeShipmentRecord shipment, long tick)
            throws SettlementDataException {
        if (shipment.stage().terminal()) return;
        if (shipment.pendingTransfer() != null) {
            resumePendingTransfer(shipment, tick);
            return;
        }
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) return;
        SettlementRecord destination = data.get(shipment.destinationSettlementId()).orElse(null);
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        boolean destinationActive = destination != null && data.isSettlementActive(destination.id());
        boolean sourceActive = source != null && data.isSettlementActive(source.id());
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c && c.isAlive() ? c : null);
        if (entity == null) {
            if (shipment.caravanEntityId() != null) {
                BlockPos anchor = shipment.lastCarrierPos();
                if (anchor == null) {
                    anchor = shipment.waypointIndex() < shipment.route().size()
                            ? shipment.route().get(shipment.waypointIndex())
                            : (shipment.route().isEmpty() ? null : shipment.route().getLast());
                }
                boolean loaded = anchor == null || level.isLoaded(anchor);
                if (anchor == null || loaded) {
                    if (!shipment.stage().equals(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED)) {
                        recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.RECOVERY, null, null,
                                List.of(), 0L, "physical carrier missing in loaded chunk; recovery required",
                                tick, "tradecaravan:" + shipment.id() + ":incident:carrier-missing", null);
                        TradeCaravanRecords.ShipmentStage resume = shipment.stage().active()
                                ? shipment.stage() : TradeCaravanRecords.ShipmentStage.IN_TRANSIT;
                        data.updateTradeShipment(shipment.withLifecycleAndResume(
                                TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED, resume,
                                "physical carrier missing; use caravan recover after inspecting", tick));
                    }
                }
                // unloaded lastCarrierPos: defer without false recovery/incident
            }
            return;
        }
        if (!destinationActive && shipment.stage() == TradeCaravanRecords.ShipmentStage.IN_TRANSIT) {
            recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE, null, null,
                    List.of(), 0L, "destination settlement unavailable; returning caravan", tick,
                    "tradecaravan:" + shipment.id() + ":incident:destination-unavailable", null);
            initiateReturn(shipment, entity, level, tick, "destination unavailable; returning to source");
            return;
        }
        TradeCaravanRecords.TradeCaravanPurseRecord purse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        BlockPos carrierPos = entity.blockPosition();
        if (!carrierPos.equals(shipment.lastCarrierPos())) {
            shipment = shipment.withCarrierPos(carrierPos, tick);
            data.updateTradeShipment(shipment);
        }
        if (shipment.waypointIndex() != entity.waypointIndex()) {
            shipment = shipment.withProgress(entity.waypointIndex(), tick);
            data.updateTradeShipment(shipment);
        }
        syncEntity(entity, shipment, purse, level);
        if (!sourceActive && !data.isOperationApplied(
                TreasuryOperations.boundedKey("tradecaravan:" + shipment.id() + ":incident:source-unavailable"))) {
            recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE, null, null,
                    List.of(), 0L, "source settlement became unavailable during shipment", tick,
                    "tradecaravan:" + shipment.id() + ":incident:source-unavailable", null);
            shipment = shipment.withLifecycle(shipment.stage(),
                    shipment.message() + "; source settlement unavailable during shipment", tick);
            data.updateTradeShipment(shipment);
        }
        if (entity.isStuck()) {
            boolean returning = shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                    || shipment.resumeStage() == TradeCaravanRecords.ShipmentStage.RETURNING;
            List<BlockPos> newRoute = reroute(shipment, entity, level, returning ? source : destination);
            if (!newRoute.isEmpty()) {
                entity.setRoute(newRoute, 0);
                shipment = shipment.withRoute(newRoute, 0, tick).withLifecycleAndResume(
                        returning ? TradeCaravanRecords.ShipmentStage.RETURNING
                                : TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
                        null, "rerouted after path failure", tick);
                data.updateTradeShipment(shipment);
                recordIncident(shipment, TradeCaravanRecords.IncidentType.ROUTE_BLOCKED, entity, null,
                        List.of(), 0L, "caravan rerouted after path failure", tick);
                return;
            }
            recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.ROUTE_BLOCKED, entity, null,
                    List.of(), 0L, "route unavailable/stuck; recovery required", tick,
                    "tradecaravan:" + shipment.id() + ":incident:stuck:" + shipment.updatedTick(), null);
            entity.getNavigation().stop();
            shipment = shipment.withLifecycleAndResume(TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    returning ? TradeCaravanRecords.ShipmentStage.RETURNING
                            : TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
                    "route unavailable/stuck during " + (returning ? "return" : "delivery")
                            + "; recovery required", tick);
            data.updateTradeShipment(shipment);
            return;
        }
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
        TradeCaravanRecords.ShipmentStage resume = shipment.resumeStage();
        boolean legacyDestFull = shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && resume == null && shipment.message().contains("destination warehouse full");
        boolean legacySourceFull = shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && resume == null && shipment.message().contains("source warehouse full");
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.ARRIVED
                || (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && (resume == TradeCaravanRecords.ShipmentStage.ARRIVED || legacyDestFull))) {
            attemptDeliver(shipment, entity, level, tick);
        } else if (entity.isRouteComplete()
                && (shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                || (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED
                && (resume == TradeCaravanRecords.ShipmentStage.RETURNING || legacySourceFull)))) {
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
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING) return;
        try {
            if (shipment.paymentAmount() > 0L) ensurePurse(shipment, tick);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not ensure purse for returning shipment {}: {}", shipment.id(), e.getMessage());
        }
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        if (source == null || entity == null) {
            data.updateTradeShipment(shipment.withLifecycleAndResume(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    TradeCaravanRecords.ShipmentStage.RETURNING,
                    "return requested without loaded carrier/source; recovery required", tick));
            return;
        }
        List<BlockPos> returnRoute;
        if (shipment.route().isEmpty()) {
            returnRoute = planRouteToBlock(level, entity.blockPosition(), source.center());
        } else {
            int idx = Math.max(0, Math.min(shipment.waypointIndex(), shipment.route().size() - 1));
            List<BlockPos> back = new ArrayList<>(shipment.route().subList(0, idx + 1));
            java.util.Collections.reverse(back);
            returnRoute = List.copyOf(back);
        }
        if (returnRoute.isEmpty()) {
            data.updateTradeShipment(shipment.withLifecycleAndResume(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    TradeCaravanRecords.ShipmentStage.RETURNING,
                    "no return route available; recovery required", tick));
            return;
        }
        entity.setRoute(returnRoute, 0);
        TradeCaravanRecords.TradeShipmentRecord returning = shipment.withRoute(returnRoute, 0, tick)
                .withLifecycleAndResume(TradeCaravanRecords.ShipmentStage.RETURNING, null, message, tick);
        data.updateTradeShipment(returning);
        syncEntity(entity, returning, data.tradeCaravanPurse(shipment.id()).orElse(null), level);
    }

    // ---------------------------------------------------------------- robbery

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
        int sequence = shipment.robberyCount() + 1;
        String receiptKey = "tradecaravan:" + shipment.id() + ":robbery:" + sequence;
        if (data.isOperationApplied(TreasuryOperations.boundedKey(receiptKey))) {
            return false;
        }
        final UUID robberNpcId = robber.getNpcId();
        final int percent = Math.max(1, Math.min(100, NewFrontiersConfig.TRADE_CARAVAN_ROBBERY_PERCENT.get()));
        List<ItemStack> cargoSnapshot = entity.cargoStacks();
        List<ItemStack> stolen = new ArrayList<>();
        TradeCaravanRecords.TradeCaravanPurseRecord previousPurse = data.tradeCaravanPurse(shipment.id()).orElse(null);
        ArmoryRecords.PurseRecord previousRobberPurse = data.npcPurse(robberNpcId).orElse(null);
        ArmoryRecords.LoadoutRecord previousLoadout = data.loadout(robberNpcId).orElse(null);
        UUID incidentId = UUID.nameUUIDFromBytes(
                (shipment.id() + ":robbery:" + sequence).getBytes(StandardCharsets.UTF_8));
        TradeCaravanRecords.TradeIncidentRecord forfeitureIncident = null;
        try {
            int totalCargoBefore = cargoSnapshot.stream().mapToInt(ItemStack::getCount).sum();
            for (int i = 0; i < entity.usableSlots(); i++) {
                ItemStack stack = entity.cargoInventory().getItem(i);
                if (stack.isEmpty()) continue;
                int take = percent >= 100 ? stack.getCount()
                        : Math.min(stack.getCount(), Math.max(1,
                        (int) Math.floor(stack.getCount() * percent / 100.0D)));
                if (take <= 0) continue;
                stolen.add(stack.copyWithCount(take));
                if (take >= stack.getCount()) entity.cargoInventory().setItem(i, ItemStack.EMPTY);
                else entity.cargoInventory().setItem(i, stack.copyWithCount(stack.getCount() - take));
            }
            TradeCaravanRecords.TradeCaravanPurseRecord purse = shipment.paymentAmount() > 0L
                    ? ensurePurse(shipment, tick) : previousPurse;
            long stolenMoney = 0L;
            long remaining = purse == null ? 0L : purse.remaining();
            if (remaining > 0L) {
                stolenMoney = percent >= 100 ? remaining
                        : Math.min(remaining, Math.max(1L, (long) Math.floor(remaining * percent / 100.0D)));
            }
            long cooldown = NewFrontiersConfig.TRADE_CARAVAN_ROBBERY_COOLDOWN_TICKS.get();
            String robberFaction = data.npc(robberNpcId).map(NpcRecord::blocId).orElse("");
            TradeCaravanRecords.TradeIncidentRecord incident = new TradeCaravanRecords.TradeIncidentRecord(
                    incidentId, shipment.id(), TradeCaravanRecords.IncidentType.ROBBERY,
                    robber.getUUID(), robberNpcId, robberFaction, stolen, stolenMoney,
                    "hostile NPC robbery", tick);
            TradeCaravanRecords.TradeShipmentRecord updated = shipment
                    .withLoss(stolen, List.of(), stolenMoney, 0L, 0L, tick + cooldown,
                            "robbed by hostile NPC for " + stolen.size() + " stack(s) and " + stolenMoney
                                    + " credit(s)", tick)
                    .withRobbery(1, entity.waypointIndex(), tick);
            boolean emptyCargo = totalCargoBefore - stolen.stream().mapToInt(ItemStack::getCount).sum() <= 0;
            if (emptyCargo) {
                TradeCaravanRecords.TradeCaravanPurseRecord afterSteal = purse == null ? null
                        : purse.steal(stolenMoney, tick);
                long stillRemaining = afterSteal == null ? 0L : afterSteal.remaining();
                if (stillRemaining > 0L) {
                    String forfeitReason = null;
                    if (canCreditSettlement(shipment.sourceSettlementId())) {
                        try {
                            TreasuryOperations.credit(data, shipment.sourceSettlementId(), stillRemaining,
                                    "tradecaravan:" + shipment.id() + ":payment-refund",
                                    "caravan robbed; remaining payment returned", tick);
                            updated = updated.withLoss(List.of(), List.of(), 0L, 0L, stillRemaining,
                                    tick + cooldown, "all cargo stolen; remaining payment refunded to source",
                                    tick);
                        } catch (SettlementDataException refundError) {
                            forfeitReason = refundError.getMessage();
                        }
                    } else {
                        forfeitReason = "source settlement unavailable";
                    }
                    if (forfeitReason != null) {
                        LOGGER.error("Robbed-empty caravan {} could not refund {} to source {} ({}); "
                                        + "recording explicit forfeiture", shipment.id(), stillRemaining,
                                shipment.sourceSettlementId(), forfeitReason);
                        updated = updated.withLoss(List.of(), List.of(), stillRemaining, 0L, 0L, tick + cooldown,
                                "all cargo stolen; escrow forfeited: " + forfeitReason, tick);
                        forfeitureIncident = new TradeCaravanRecords.TradeIncidentRecord(
                                UUID.nameUUIDFromBytes((shipment.id() + ":robbery-forfeit:" + sequence)
                                        .getBytes(StandardCharsets.UTF_8)),
                                shipment.id(), TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE,
                                null, null, "", List.of(), stillRemaining,
                                "escrow forfeited; source economy unavailable", tick);
                    }
                }
                updated = updated.withPendingTransfer(null, TradeCaravanRecords.ShipmentStage.ROBBED,
                        emptyCargoMessage(updated), tick).withResume(null, tick);
            }
            if (stolenMoney > 0L) {
                ArmoryRecords.PurseRecord npcPurse = previousRobberPurse != null ? previousRobberPurse
                        : ArmoryRecords.PurseRecord.empty(robberNpcId);
                data.putNpcPurse(npcPurse.withTxn(stolenMoney,
                        "tradecaravan-robbery:" + incidentId, tick));
            }
            data.addTradeIncident(incident);
            if (forfeitureIncident != null) data.addTradeIncident(forfeitureIncident);
            data.updateTradeShipment(updated);
            if (updated.paymentAmount() > 0L) {
                data.putTradeCaravanPurse(canonicalPurse(updated, tick));
            }
            deliverStolenCargo(robber, stolen, level, incidentId);
            if (emptyCargo) {
                removeCaravanEntity(entity);
                indexShipment(updated);
                dismissEscorts(updated, tick);
            } else {
                syncEntity(entity, updated, data.tradeCaravanPurse(shipment.id()).orElse(null), level);
            }
            data.recordOperationApplied(TreasuryOperations.boundedKey(receiptKey), "trade-caravan-robbery",
                    Math.max(0L, tick));
            robberyCount++;
            return true;
        } catch (SettlementDataException | RuntimeException e) {
            entity.setCargoStacks(cargoSnapshot);
            try {
                if (previousRobberPurse != null) data.putNpcPurse(previousRobberPurse);
                else data.removeNpcPurse(robberNpcId);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            try {
                if (previousPurse != null) data.putTradeCaravanPurse(previousPurse);
                else data.removeTradeCaravanPurse(shipment.id());
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            try {
                if (previousLoadout != null) data.putLoadout(previousLoadout);
                else data.removeLoadout(robberNpcId);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            data.removeTradeIncident(incidentId);
            if (forfeitureIncident != null) data.removeTradeIncident(forfeitureIncident.id());
            try {
                data.updateTradeShipment(shipment);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            LOGGER.error("Caravan robbery persistence failed for shipment {}: {}", shipment.id(), e.getMessage());
            throw TreasuryOperations.asSettlementException(e, "caravan robbery failed");
        }
    }

    private String emptyCargoMessage(TradeCaravanRecords.TradeShipmentRecord shipment) {
        return shipment.message().contains("forfeited")
                ? "robbery emptied caravan cargo; escrow forfeited"
                : "robbery emptied caravan cargo";
    }

    private void deliverStolenCargo(NpcEntity robber, List<ItemStack> stolen, ServerLevel level, UUID incidentId) {
        if (stolen.isEmpty()) return;
        List<ItemStack> remaining = new ArrayList<>();
        ArmoryRecords.LoadoutRecord loadout = data.loadout(robber.getNpcId()).orElse(null);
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
                            robber.armoryInventory().setItem(slot,
                                    existing.copyWithCount(existing.getCount() + move));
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

    private boolean dropStacks(ServerLevel level, BlockPos pos, List<ItemStack> stacks, UUID idSeed,
            String phase) {
        if (stacks == null || stacks.isEmpty()) return true;
        if (level == null || pos == null || !level.isLoaded(pos)) return false;
        int index = 0;
        boolean allPresent = true;
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            UUID dropId = UUID.nameUUIDFromBytes((idSeed + ":" + phase + ":drop:" + index++)
                    .getBytes(StandardCharsets.UTF_8));
            if (level.getEntity(dropId) != null) continue;
            ItemEntity item = new ItemEntity(level, pos.getX() + 0.5D, pos.getY() + 0.25D,
                    pos.getZ() + 0.5D, stack.copy());
            item.setUUID(dropId);
            item.setPickUpDelay(0);
            if (!level.addFreshEntity(item) && level.getEntity(dropId) == null) allPresent = false;
        }
        return allPresent;
    }

    // ---------------------------------------------------------------- delivery / return

    private TradeCaravanRecords.TradeCaravanPurseRecord ensurePurse(
            TradeCaravanRecords.TradeShipmentRecord shipment, long tick) throws SettlementDataException {
        TradeCaravanRecords.TradeCaravanPurseRecord existing = data.tradeCaravanPurse(shipment.id()).orElse(null);
        if (existing != null) return existing;
        long remaining = shipment.remainingPayment();
        TradeCaravanRecords.TradeCaravanPurseRecord reconstructed = new TradeCaravanRecords.TradeCaravanPurseRecord(
                shipment.id(), shipment.sourceSettlementId(), shipment.destinationSettlementId(),
                shipment.paymentAmount(), remaining, shipment.paymentDelivered(), shipment.paymentRefunded(),
                shipment.paymentStolen(),
                TradeCaravanRecords.TradeCaravanPurseRecord.statusFor(remaining, shipment.paymentDelivered(),
                        shipment.paymentRefunded(), shipment.paymentStolen()),
                shipment.caravanEntityId(), 1, tick);
        data.putTradeCaravanPurse(reconstructed);
        return reconstructed;
    }

    private TradeCaravanRecords.TradeCaravanPurseRecord canonicalPurse(
            TradeCaravanRecords.TradeShipmentRecord shipment, long tick) {
        long remaining = shipment.remainingPayment();
        int revision = data.tradeCaravanPurse(shipment.id()).map(p -> p.revision() + 1).orElse(1);
        return new TradeCaravanRecords.TradeCaravanPurseRecord(shipment.id(),
                shipment.sourceSettlementId(), shipment.destinationSettlementId(), shipment.paymentAmount(),
                remaining, shipment.paymentDelivered(), shipment.paymentRefunded(), shipment.paymentStolen(),
                TradeCaravanRecords.TradeCaravanPurseRecord.statusFor(remaining, shipment.paymentDelivered(),
                        shipment.paymentRefunded(), shipment.paymentStolen()),
                shipment.caravanEntityId(), revision, tick);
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
                data.updateTradeShipment(shipment.withLifecycleAndResume(
                        TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                        TradeCaravanRecords.ShipmentStage.ARRIVED,
                        "destination warehouse full; cargo remains on physical caravan", tick));
            }
            return;
        }
        TradeCaravanRecords.TradeCaravanPurseRecord purse = shipment.paymentAmount() > 0L
                ? ensurePurse(shipment, tick) : data.tradeCaravanPurse(shipment.id()).orElse(null);
        tryStartPendingTransfer(shipment, entity, level, tick, true, containers, cargo, purse, "arrived");
    }

    private void attemptReturn(TradeCaravanRecords.TradeShipmentRecord shipment, TradeCaravanEntity entity,
                               ServerLevel level, long tick) throws SettlementDataException {
        SettlementRecord source = data.get(shipment.sourceSettlementId()).orElse(null);
        if (source == null || !data.isSettlementActive(source.id())) {
            data.updateTradeShipment(shipment.withLifecycleAndResume(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    TradeCaravanRecords.ShipmentStage.RETURNING,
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
            data.updateTradeShipment(shipment.withLifecycleAndResume(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    TradeCaravanRecords.ShipmentStage.RETURNING,
                    "source warehouse full for return; cargo remains on physical caravan", tick));
            return;
        }
        TradeCaravanRecords.TradeCaravanPurseRecord purse = shipment.paymentAmount() > 0L
                ? ensurePurse(shipment, tick) : data.tradeCaravanPurse(shipment.id()).orElse(null);
        tryStartPendingTransfer(shipment, entity, level, tick, false, containers, cargo, purse, "returning");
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

    // ---------------------------------------------------------------- cancel / recover

    public void cancel(UUID shipmentId) throws SettlementDataException {
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(shipmentId)
                .orElseThrow(() -> new SettlementDataException("unknown physical trade shipment: " + shipmentId));
        if (shipment.stage().terminal()) {
            throw new SettlementDataException("shipment is already terminal: " + shipment.stage());
        }
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                || shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING_FINALIZE
                || shipment.stage() == TradeCaravanRecords.ShipmentStage.DELIVERING) {
            return; // repeated cancel while returning/finalizing is a safe no-op
        }
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) throw new SettlementDataException("shipment dimension not loaded");
        long tick = now();
        if (shipment.paymentAmount() > 0L) ensurePurse(shipment, tick);
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c ? c : null);
        if (entity == null) {
            data.updateTradeShipment(shipment.withLifecycleAndResume(
                    TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED,
                    TradeCaravanRecords.ShipmentStage.RETURNING,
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
        if (shipment.pendingTransfer() != null) {
            resumePendingTransfer(shipment, tick);
            return;
        }
        if (shipment.paymentAmount() > 0L) ensurePurse(shipment, tick);
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c && c.isAlive() ? c : null);
        if (entity == null) {
            BlockPos anchor = shipment.lastCarrierPos();
            if (anchor == null) {
                if (shipment.route().isEmpty()) {
                    throw new SettlementDataException("shipment has no route for recovery");
                }
                anchor = shipment.route().get(Math.min(shipment.waypointIndex(), shipment.route().size() - 1));
            }
            if (!level.isLoaded(anchor)) {
                throw new SettlementDataException("carrier chunk unloaded; wait for normal loading (no force-loading)");
            }
            // Only reconstruct in a fully loaded local chunk neighborhood so an unloaded original cannot duplicate.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (!level.isLoaded(new BlockPos(anchor.getX() + dx * 16, anchor.getY(),
                            anchor.getZ() + dz * 16))) {
                        throw new SettlementDataException("adjacent carrier chunk unloaded; wait for normal loading");
                    }
                }
            }
            List<ItemStack> remaining = shipment.remainingManifestCargo();
            if (remaining.isEmpty()) {
                recoverEmptyManifest(shipment, level, tick);
                return;
            }
            UUID newEntityId = UUID.nameUUIDFromBytes(("newfrontiers:tradecaravan:recovery:" + shipment.id())
                    .getBytes(StandardCharsets.UTF_8));
            TradeCaravanEntity replacement;
            Entity existing = level.getEntity(newEntityId);
            if (existing != null) {
                if (!(existing instanceof TradeCaravanEntity caravan) || !caravan.isAlive()) {
                    throw new SettlementDataException("recovery carrier UUID collision: " + newEntityId);
                }
                replacement = caravan;
            } else {
                replacement = TradeCaravanRegistry.CARAVAN.get().create(level);
                if (replacement == null) {
                    throw new SettlementDataException("could not create recovery caravan entity");
                }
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
                if (!level.addFreshEntity(replacement)) {
                    throw new SettlementDataException("level rejected recovery caravan");
                }
            }
            TradeCaravanRecords.TradeCaravanPurseRecord purse = shipment.paymentAmount() > 0L
                    ? ensurePurse(shipment, tick).withCaravan(newEntityId, tick) : null;
            if (purse != null) data.putTradeCaravanPurse(purse);
            TradeCaravanRecords.ShipmentStage desired = shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING
                    || shipment.stage() == TradeCaravanRecords.ShipmentStage.RETURNING_FINALIZE
                    || shipment.resumeStage() == TradeCaravanRecords.ShipmentStage.RETURNING
                    ? TradeCaravanRecords.ShipmentStage.RETURNING : TradeCaravanRecords.ShipmentStage.IN_TRANSIT;
            shipment = shipment.withCaravan(newEntityId, shipment.escortNpcIds(), tick)
                    .withLifecycleAndResume(desired, null, "physical caravan recovered from persistent escrow", tick);
            data.updateTradeShipment(shipment);
            recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.RECOVERY, null, null, remaining, 0L,
                    "physical caravan recovered", tick,
                    "tradecaravan:" + shipment.id() + ":recovery:replacement", null);
            recoveryCount++;
            indexShipment(shipment);
            syncEntity(replacement, shipment, purse, level);
            return;
        }
        entity.clearStuck();
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED) {
            String key = "tradecaravan:" + shipment.id() + ":recovery:existing";
            if (!data.isOperationApplied(TreasuryOperations.boundedKey(key))) {
                recordIncidentOnce(shipment, TradeCaravanRecords.IncidentType.RECOVERY, entity, null,
                        List.of(), 0L, "existing physical carrier recovered/resumed by operator", tick,
                        key, null);
            }
            TradeCaravanRecords.ShipmentStage resumed;
            if (shipment.resumeStage() != null) {
                resumed = shipment.resumeStage();
            } else {
                resumed = shipment.message().contains("return") || shipment.message().contains("source warehouse")
                        ? TradeCaravanRecords.ShipmentStage.RETURNING
                        : (entity.isRouteComplete() ? TradeCaravanRecords.ShipmentStage.ARRIVED
                        : TradeCaravanRecords.ShipmentStage.IN_TRANSIT);
            }
            shipment = shipment.withLifecycleAndResume(resumed, null, "recovery requested; resuming route", tick);
            data.updateTradeShipment(shipment);
            recoveryCount++;
        }
        reconcileShipment(shipment, tick);
    }

    private void recoverEmptyManifest(TradeCaravanRecords.TradeShipmentRecord shipment, ServerLevel level,
            long tick) throws SettlementDataException {
        TradeCaravanRecords.TradeCaravanPurseRecord purse = shipment.paymentAmount() > 0L
                ? ensurePurse(shipment, tick) : data.tradeCaravanPurse(shipment.id()).orElse(null);
        long remaining = shipment.remainingPayment();
        long refunded = 0L;
        long forfeited = 0L;
        String note;
        if (remaining > 0L) {
            if (canCreditSettlement(shipment.sourceSettlementId())) {
                try {
                    TreasuryOperations.credit(data, shipment.sourceSettlementId(), remaining,
                            "tradecaravan:" + shipment.id() + ":payment-refund",
                            "caravan recovery: no recoverable cargo; escrow refunded", tick);
                    refunded = remaining;
                    note = "no recoverable cargo remains; remaining escrow refunded";
                } catch (SettlementDataException refundError) {
                    LOGGER.error("Empty-manifest recovery for {} could not refund {} to source {}: {}",
                            shipment.id(), remaining, shipment.sourceSettlementId(), refundError.getMessage());
                    forfeited = remaining;
                    note = "no recoverable cargo remains; escrow forfeited (source unavailable): "
                            + refundError.getMessage();
                }
            } else {
                LOGGER.error("Empty-manifest recovery for {} could not refund {}: source {} unavailable; "
                                + "recording explicit forfeiture", shipment.id(), remaining,
                        shipment.sourceSettlementId());
                forfeited = remaining;
                note = "no recoverable cargo remains; escrow forfeited (source unavailable)";
            }
        } else {
            note = "no recoverable cargo remains";
        }
        TradeCaravanRecords.TradeShipmentRecord updated = shipment
                .withLoss(List.of(), List.of(), forfeited, 0L, refunded, shipment.nextRobberyTick(), note, tick)
                .withPendingTransfer(null, TradeCaravanRecords.ShipmentStage.LOST, note, tick)
                .withResume(null, tick);
        data.updateTradeShipment(updated);
        if (updated.paymentAmount() > 0L) data.putTradeCaravanPurse(canonicalPurse(updated, tick));
        recordIncidentOnce(updated, TradeCaravanRecords.IncidentType.RECOVERY, null, null, List.of(),
                refunded + forfeited,
                forfeited > 0L ? "no recoverable cargo remains; escrow forfeited; source unavailable"
                        : "no recoverable cargo remains; escrow settled", tick,
                "tradecaravan:" + shipment.id() + ":recovery:empty",
                UUID.nameUUIDFromBytes((shipment.id() + ":recovery-empty").getBytes(StandardCharsets.UTF_8)));
        TradeCaravanEntity entity = shipment.caravanEntityId() == null ? null
                : (level.getEntity(shipment.caravanEntityId()) instanceof TradeCaravanEntity c ? c : null);
        if (entity != null) removeCaravanEntity(entity);
        indexShipment(updated);
        dismissEscorts(updated, tick);
    }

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

    // ---------------------------------------------------------------- incidents / escorts / death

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

    private void recordIncidentOnce(TradeCaravanRecords.TradeShipmentRecord shipment,
                                    TradeCaravanRecords.IncidentType type, LivingEntity attackerEntity,
                                    UUID attackerNpcId, List<ItemStack> cargo, long money,
                                    String message, long tick, String receiptKey, UUID fixedIncidentId) {
        String key = TreasuryOperations.boundedKey(receiptKey);
        if (data.isOperationApplied(key)) return;
        UUID entityId = attackerEntity == null ? null : attackerEntity.getUUID();
        UUID npcId = attackerNpcId;
        String attackerFaction = "";
        if (attackerEntity instanceof NpcEntity npc && npc.getNpcId() != null) {
            npcId = npc.getNpcId();
            attackerFaction = data.npc(npcId).map(NpcRecord::blocId).orElse("");
        }
        UUID incidentId = fixedIncidentId != null ? fixedIncidentId
                : UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        try {
            data.addTradeIncident(new TradeCaravanRecords.TradeIncidentRecord(incidentId, shipment.id(),
                    type, entityId, npcId, attackerFaction, cargo, money, message, tick));
            TreasuryOperations.recordReceipt(data, key, "trade-incident", tick);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not persist trade incident for {}: {}", shipment.id(), e.getMessage());
        }
    }

    private void recordIncidentObject(TradeCaravanRecords.TradeIncidentRecord incident) {
        try {
            data.addTradeIncident(incident);
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not persist trade incident for {}: {}", incident.shipmentId(), e.getMessage());
        }
    }

    private void dismissEscorts(TradeCaravanRecords.TradeShipmentRecord shipment, long tick) {
        if (shipment.escortNpcIds().isEmpty()) return;
        NpcService npcService = NpcService.current().orElse(null);
        if (npcService == null) {
            return; // skip without marking receipts so a later startup retries dismissal
        }
        for (UUID escortId : shipment.escortNpcIds()) {
            String key = TreasuryOperations.boundedKey(
                    "tradecaravan:" + shipment.id() + ":escort-dismiss:" + escortId);
            if (data.isOperationApplied(key)) {
                escortShipmentIndex.remove(escortId);
                continue;
            }
            try {
                ArmoryService armory = ArmoryService.current().orElse(null);
                if (armory != null) {
                    List<ItemStack> remainder = armory.reclaimIssuedLoadout(escortId);
                    if (!remainder.isEmpty()) {
                        ServerLevel level = server == null ? null
                                : server.getLevel(shipment.dimensionKey());
                        BlockPos pos = dismissalDropPos(shipment, level);
                        boolean dropped = dropStacks(level, pos, remainder,
                                UUID.nameUUIDFromBytes((shipment.id() + ":escort-dismiss:" + escortId)
                                        .getBytes(StandardCharsets.UTF_8)), "escort-dismiss");
                        if (!dropped) {
                            LOGGER.error("Escort dismissal remainder for {} shipment {} not dropped at loaded pos",
                                    escortId, shipment.id());
                        }
                    }
                }
                npcService.delete(escortId, server);
                data.recordOperationApplied(key, "trade-caravan-escort-dismiss", Math.max(0L, tick));
                escortShipmentIndex.remove(escortId);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Could not dismiss escort {} for shipment {}: {}",
                        escortId, shipment.id(), e.getMessage());
            }
        }
        if (!shipment.stage().active()) rebuildEscortIndex();
    }

    private BlockPos dismissalDropPos(TradeCaravanRecords.TradeShipmentRecord shipment, ServerLevel level) {
        if (level == null) return null;
        BlockPos anchor = shipment.lastCarrierPos();
        if (anchor != null && level.isLoaded(anchor)) return anchor;
        if (!shipment.route().isEmpty()) {
            BlockPos start = shipment.route().getFirst();
            if (level.isLoaded(start)) return start;
        }
        return null;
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
        String receiptKey = TreasuryOperations.boundedKey("tradecaravan:" + shipment.id() + ":destruction");
        if (data.isOperationApplied(receiptKey)) {
            entity.setCargoStacks(List.of());
            return;
        }
        long tick = now();
        ServerLevel level = entity.level() instanceof ServerLevel sl ? sl : null;
        List<ItemStack> remaining = entity.cargoStacks();
        BlockPos deathPos = entity.blockPosition();
        UUID incidentId = UUID.nameUUIDFromBytes((shipment.id() + ":destruction")
                .getBytes(StandardCharsets.UTF_8));
        long remainingEscrow = shipment.remainingPayment();
        String note = remainingEscrow > 0L
                ? "physical caravan destroyed; remaining cargo dropped and escrow refund pending"
                : "physical caravan destroyed; remaining cargo dropped";
        TradeCaravanRecords.TradeShipmentRecord updated = shipment
                .withLoss(List.of(), remaining, 0L, 0L, remainingEscrow, shipment.nextRobberyTick(), note, tick)
                .withCarrierPos(deathPos, tick)
                .withPendingTransfer(null, TradeCaravanRecords.ShipmentStage.LOST, note, tick)
                .withResume(null, tick);
        String attackerFaction = "";
        UUID attackerNpc = null;
        Entity attackerEntity = source == null ? null : source.getEntity();
        if (attackerEntity instanceof NpcEntity npc && npc.getNpcId() != null) {
            attackerNpc = npc.getNpcId();
            attackerFaction = data.npc(attackerNpc).map(NpcRecord::blocId).orElse("");
        }
        TradeCaravanRecords.TradeIncidentRecord incident = new TradeCaravanRecords.TradeIncidentRecord(incidentId,
                shipment.id(), TradeCaravanRecords.IncidentType.DESTRUCTION,
                attackerEntity == null ? null : attackerEntity.getUUID(), attackerNpc, attackerFaction,
                remaining, remainingEscrow, "caravan destroyed; physical cargo dropped at "
                + deathPos.toShortString(), tick);
        TradeCaravanRecords.TradeCaravanPurseRecord previousPurse =
                data.tradeCaravanPurse(shipment.id()).orElse(null);
        try {
            data.addTradeIncident(incident);
            data.updateTradeShipment(updated);
            if (updated.paymentAmount() > 0L) data.putTradeCaravanPurse(canonicalPurse(updated, tick));
        } catch (SettlementDataException | RuntimeException persistError) {
            LOGGER.error("Could not persist destroyed caravan shipment {}; no refund or cargo drop performed: {}",
                    shipment.id(), persistError.getMessage(), persistError);
            try {
                data.removeTradeIncident(incidentId);
            } catch (RuntimeException rollback) {
                persistError.addSuppressed(rollback);
            }
            try {
                if (previousPurse != null) data.putTradeCaravanPurse(previousPurse);
                else data.removeTradeCaravanPurse(shipment.id());
            } catch (SettlementDataException | RuntimeException rollback) {
                persistError.addSuppressed(rollback);
            }
            try {
                data.updateTradeShipment(shipment);
            } catch (SettlementDataException | RuntimeException rollback) {
                persistError.addSuppressed(rollback);
            }
            return;
        }
        try {
            TreasuryOperations.recordReceipt(data, receiptKey, "trade-caravan-destruction", tick);
        } catch (SettlementDataException | RuntimeException receiptError) {
            LOGGER.error("Destroyed caravan {} terminal state persisted but destruction receipt failed: {}",
                    shipment.id(), receiptError.getMessage());
        }
        if (remainingEscrow > 0L) {
            if (!canCreditSettlement(shipment.sourceSettlementId())) {
                LOGGER.error("Destroyed caravan {} terminal state persisted; source {} unavailable, "
                        + "escrow refund {} deferred to explicit terminal forfeiture cleanup",
                        shipment.id(), shipment.sourceSettlementId(), remainingEscrow);
            } else {
                try {
                    TreasuryOperations.credit(data, shipment.sourceSettlementId(), remainingEscrow,
                            "tradecaravan:" + shipment.id() + ":payment-refund",
                            "caravan destroyed; remaining escrow refunded", tick);
                } catch (SettlementDataException | RuntimeException refundError) {
                    LOGGER.error("Destroyed caravan {} terminal state persisted; escrow refund {} pending retry: {}",
                            shipment.id(), remainingEscrow, refundError.getMessage());
                    recordIncidentOnce(updated, TradeCaravanRecords.IncidentType.SETTLEMENT_UNAVAILABLE,
                            null, null, List.of(), remainingEscrow,
                            "escrow refund pending; source economy unavailable: " + refundError.getMessage(),
                            tick, "tradecaravan:" + shipment.id() + ":incident:destruction-refund-pending",
                            UUID.nameUUIDFromBytes((shipment.id() + ":destruction-refund-pending")
                                    .getBytes(StandardCharsets.UTF_8)));
                }
            }
        }
        boolean dropped = false;
        if (level != null) {
            dropped = dropStacks(level, deathPos, remaining, incidentId, "destroyed");
            if (!dropped) {
                LOGGER.error("Destroyed caravan {} could not drop all physical cargo at {}; terminal cleanup "
                        + "will retry deterministic drops", shipment.id(), deathPos.toShortString());
            }
        } else {
            LOGGER.error("Destroyed caravan {} had no server level; terminal cleanup will retry cargo drops",
                    shipment.id());
        }
        if (dropped) {
            try {
                TreasuryOperations.recordReceipt(data,
                        "tradecaravan:" + shipment.id() + ":cargo-dropped",
                        "trade-caravan-destruction-drop", tick);
            } catch (SettlementDataException | RuntimeException ignored) {
            }
        }
        entity.setCargoStacks(List.of());
        indexShipment(updated);
        dismissEscorts(updated, tick);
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
            return;
        }
        BlockPos pos = entity.blockPosition();
        if (!pos.equals(shipment.lastCarrierPos())) {
            try {
                service.data.updateTradeShipment(shipment.withCarrierPos(pos, service.now()));
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not persist carrier position for {}: {}", shipment.id(), e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- escort index

    private void rebuildEscortIndex() {
        escortShipmentIndex.clear();
        for (TradeCaravanRecords.TradeShipmentRecord shipment : data.tradeShipments()) {
            if (!shipment.stage().active()) continue;
            for (UUID escortId : shipment.escortNpcIds()) {
                escortShipmentIndex.put(escortId, shipment.id());
            }
        }
        escortIndexBuilt = true;
    }

    private void indexShipment(TradeCaravanRecords.TradeShipmentRecord shipment) {
        for (UUID escortId : shipment.escortNpcIds()) {
            if (shipment.stage().active()) escortShipmentIndex.put(escortId, shipment.id());
            else if (shipment.id().equals(escortShipmentIndex.get(escortId))) escortShipmentIndex.remove(escortId);
        }
    }

    private void unindexShipment(TradeCaravanRecords.TradeShipmentRecord shipment) {
        for (UUID escortId : shipment.escortNpcIds()) {
            if (shipment.id().equals(escortShipmentIndex.get(escortId))) escortShipmentIndex.remove(escortId);
        }
    }

    /** Loaded caravan entity for an active escort NPC, used by TradeCaravanEscortGoal. */
    public TradeCaravanEntity escortCaravan(UUID npcId) {
        if (npcId == null || server == null) return null;
        if (!escortIndexBuilt) rebuildEscortIndex();
        UUID shipmentId = escortShipmentIndex.get(npcId);
        TradeCaravanRecords.TradeShipmentRecord shipment = shipmentId == null ? null
                : data.tradeShipment(shipmentId).orElse(null);
        if (shipment == null || !shipment.stage().active() || !shipment.escortNpcIds().contains(npcId)
                || shipment.caravanEntityId() == null) {
            escortShipmentIndex.remove(npcId);
            shipment = null;
            for (TradeCaravanRecords.TradeShipmentRecord candidate : data.tradeShipments()) {
                if (candidate.stage().active() && candidate.escortNpcIds().contains(npcId)
                        && candidate.caravanEntityId() != null) {
                    shipment = candidate;
                    escortShipmentIndex.put(npcId, candidate.id());
                    break;
                }
            }
            if (shipment == null) return null;
        }
        ServerLevel level = server.getLevel(shipment.dimensionKey());
        if (level == null) return null;
        Entity entity = level.getEntity(shipment.caravanEntityId());
        if (entity instanceof TradeCaravanEntity caravan && caravan.isAlive()) return caravan;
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
