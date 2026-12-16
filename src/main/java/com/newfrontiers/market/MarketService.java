// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.regional.Specialization;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 11 physical market and finished-item procurement service.
 *
 * <p>No new money is minted: credit offers transfer existing credits between settlement treasuries
 * and player wallets through {@link WalletService}; finished-item purchases debit the treasury into
 * no account (an explicit monetary sink) and deliver a real {@link ItemStack} to a loaded physical
 * container. Raw crafting materials are never consumed for finished-item purchases. All mutating
 * operations are keyed by a caller-supplied transaction/purchase id and are replay-safe.</p>
 */
public final class MarketService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MarketService.class);
    private static final int STORAGE_RADIUS = 8;
    private static final long OFFER_LIFETIME_TICKS = 2400L;

    private static MarketService current;

    private final NewFrontiersWorldData data;
    private final FinishedItemCatalog catalog;
    private final WalletService wallets;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private long offerPasses;
    private long trades;
    private long purchasesCompleted;
    private int settlementCursor;

    public MarketService(NewFrontiersWorldData data, FinishedItemCatalog catalog, WalletService wallets,
            MinecraftServer server, SimulationScheduler scheduler) {
        this.data = data;
        this.catalog = catalog == null ? FinishedItemCatalog.defaultCatalog() : catalog;
        this.wallets = wallets == null ? new WalletService(data) : wallets;
        this.server = server;
        this.scheduler = scheduler;
    }

    public static MarketService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server, WalletService wallets) {
        MarketService service = new MarketService(settlements.worldData(),
                FinishedItemCatalog.defaultCatalog(), wallets, server, scheduler)
                .withClock(() -> com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        current = service;
        service.schedule();
        LOGGER.info("Market service ready: catalogue v{} with {} finished item(s), {} offer(s)",
                service.catalog.version(), service.catalog.entries().size(), service.data.marketOffers().size());
        return service;
    }

    public static Optional<MarketService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public MarketService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? () -> 0L : supplier;
        return this;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public FinishedItemCatalog catalog() {
        return catalog;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(60, 20, "market:tick", "market", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(4, 6);
        } catch (Exception e) {
            LOGGER.error("Market pass failed", e);
        } finally {
            schedule();
        }
    }

    public PassResult processOnce(int maxSettlements, int maxTrades) throws SettlementDataException {
        long now = Math.max(0L, clock.getAsLong());
        int refreshed = refreshOffers(now, maxSettlements);
        int reconciled = reconcilePurchases(now, maxTrades);
        int procured = autoProcure(now, Math.max(1, maxTrades / 2));
        offerPasses++;
        return new PassResult(refreshed, reconciled, procured);
    }

    public int refreshOffers(long now, int maxSettlements) throws SettlementDataException {
        int count = 0;
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString()))
                .toList();
        int totalSettlements = settlements.size();
        int start = totalSettlements == 0 ? 0 : Math.floorMod(settlementCursor, totalSettlements);
        int visited = 0;
        for (int k = 0; k < Math.min(Math.max(1, maxSettlements), totalSettlements); k++) {
            SettlementRecord settlement = settlements.get((start + k) % totalSettlements);
            visited++;
            if (count >= Math.max(1, maxSettlements)) {
                break;
            }
            Optional<BlockPos> marketPos = marketContainerPos(settlement);
            if (marketPos.isEmpty()) {
                continue;
            }
            BlockPos storage = marketPos.get();
            ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
            if (level == null || !level.isLoaded(storage)) {
                continue;
            }
            ItemContainer container = containerAt(level, storage);
            if (container == null || !container.valid()) {
                continue;
            }
            SettlementEconomy economy = data.economy(settlement.id()).orElseGet(
                    () -> SettlementEconomy.createDefault(settlement.id()));
            long treasury = economy.currencyBalance();
            Specialization specialization = data.settlementProfile(settlement.id())
                    .map(p -> p.specialization()).orElse(Specialization.MIXED);
            List<ResourceLocation> rawItems = new ArrayList<>();
            rawItems.add(ResourceLocation.fromNamespaceAndPath("minecraft", "bread"));
            rawItems.add(ResourceLocation.fromNamespaceAndPath("minecraft", "oak_planks"));
            rawItems.add(ResourceLocation.fromNamespaceAndPath("minecraft", "cobblestone"));
            rawItems.add(ResourceLocation.fromNamespaceAndPath("minecraft", "gravel"));
            if (specialization == Specialization.INDUSTRIAL || specialization == Specialization.MILITARY) {
                rawItems.add(ResourceLocation.fromNamespaceAndPath("minecraft", "coal"));
            }
            int generated = 0;
            for (ResourceLocation raw : rawItems) {
                if (!MarketPricing.isSupportedRawItem(raw)) {
                    continue;
                }
                int desired = desiredStock(settlement, raw, specialization);
                int stock = container.count(raw);
                long base = MarketPricing.rawBasePrice(raw).orElse(2L);
                int demand = MarketPricing.demandLevel(stock, desired, 0);
                long unitPrice = MarketPricing.rawUnitPrice(raw, demand, stock, desired);
                if (stock < desired && treasury > 0L) {
                    UUID id = stableOfferId(settlement.id(), OfferType.SETTLEMENT_BUYS_RAW, raw);
                    int maxUnits = Math.min(32, desired - stock);
                    maxUnits = Math.max(1, maxUnits);
                    long budget = MarketPricing.boundedOfferBudget(treasury, maxUnits, unitPrice);
                    int remaining = (int) Math.min(maxUnits, budget / Math.max(1L, unitPrice));
                    if (remaining > 0) {
                        upsertOffer(new MarketOffer(id, settlement.id(), OfferType.SETTLEMENT_BUYS_RAW,
                                raw, 1, null, 0, unitPrice, budget, maxUnits, remaining, demand,
                                storage, OfferStatus.OPEN, now, now, now + OFFER_LIFETIME_TICKS,
                                "settlement demand: " + (desired - stock) + " deficit"), now);
                        generated++;
                    }
                } else if (stock > desired * 2) {
                    UUID id = stableOfferId(settlement.id(), OfferType.SETTLEMENT_SELLS_RAW, raw);
                    int maxUnits = Math.min(16, stock - desired);
                    long price = Math.max(1L, base + Math.max(0L, base / 2L));
                    upsertOffer(new MarketOffer(id, settlement.id(), OfferType.SETTLEMENT_SELLS_RAW,
                            raw, 1, null, 0, price, 0L, maxUnits, maxUnits,
                            MarketPricing.demandLevel(stock, desired, 0), storage, OfferStatus.OPEN,
                            now, now, now + OFFER_LIFETIME_TICKS, "surplus market stock"), now);
                    generated++;
                }
            }
            int finishedOffers = 0;
            for (FinishedItemCatalog.Entry entry : catalog.entries()) {
                if (server != null && !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(entry.itemId())) {
                    continue;
                }
                int physicalStock = container.count(entry.itemId());
                if (physicalStock <= 0 || finishedOffers >= 4) {
                    continue;
                }
                ResourceLocation raw = chooseRequestedRaw(settlement, specialization, rawItems, container);
                int desired = desiredStock(settlement, raw, specialization);
                int stock = container.count(raw);
                int rawQty = MarketPricing.finishedExchangeRawQuantity(entry, raw, desired, stock);
                int maxUnits = Math.min(8, physicalStock);
                UUID id = stableOfferId(settlement.id(), OfferType.RAW_FOR_FINISHED, entry.itemId());
                upsertOffer(new MarketOffer(id, settlement.id(), OfferType.RAW_FOR_FINISHED, raw, rawQty,
                        entry.itemId(), 1, 0L, 0L, maxUnits, maxUnits, 3, storage, OfferStatus.OPEN,
                        now, now, now + OFFER_LIFETIME_TICKS,
                        "physical market stock=" + physicalStock + "; explicit price=" + entry.basePrice()), now);
                finishedOffers++;
                generated++;
            }
            if (generated > 0) {
                count++;
            }
        }
        if (totalSettlements > 0) {
            settlementCursor = (start + visited) % totalSettlements;
        }
        return count;
    }

    private ResourceLocation chooseRequestedRaw(SettlementRecord settlement, Specialization specialization,
            List<ResourceLocation> candidates, ItemContainer container) {
        if (specialization == Specialization.INDUSTRIAL || specialization == Specialization.MILITARY) {
            return ResourceLocation.fromNamespaceAndPath("minecraft", "bread");
        }
        for (ResourceLocation candidate : candidates) {
            int desired = desiredStock(settlement, candidate, specialization);
            if (container.count(candidate) < desired) {
                return candidate;
            }
        }
        return ResourceLocation.fromNamespaceAndPath("minecraft", "bread");
    }

    private int desiredStock(SettlementRecord settlement, ResourceLocation raw, Specialization specialization) {
        int pop = Math.max(1, settlement.population());
        if (raw.getPath().equals("bread")) {
            return Math.max(4, pop * 2);
        }
        if (raw.getPath().equals("coal")) {
            return Math.max(2, pop / 2);
        }
        if (raw.getPath().equals("gravel")) {
            return specialization == Specialization.INDUSTRIAL ? 24 : 12;
        }
        return Math.max(8, pop * 2);
    }

    private void upsertOffer(MarketOffer candidate, long now) throws SettlementDataException {
        Optional<MarketOffer> existing = data.marketOffer(candidate.id());
        if (existing.isPresent()) {
            MarketOffer old = existing.get();
            boolean expired = old.isExpired(now) || old.expiresTick() == 0L;
            boolean exhaustedRefresh = old.status() == OfferStatus.EXHAUSTED
                    && now >= old.updatedTick() + 400L;
            if (!expired && !exhaustedRefresh) {
                int remaining = old.status() == OfferStatus.OPEN
                        ? Math.min(old.remainingUnits(), candidate.maxUnits()) : old.remainingUnits();
                MarketOffer updated = old.withState(old.status(), remaining, candidate.budgetRemaining(),
                        candidate.creditPrice(), candidate.demandLevel(), candidate.expiresTick(), now,
                        candidate.message());
                if (!updated.equals(old)) {
                    data.putMarketOffer(updated);
                }
                return;
            }
        }
        data.putMarketOffer(candidate);
    }

    public static UUID stableOfferId(UUID settlementId, OfferType type, ResourceLocation item) {
        return UUID.nameUUIDFromBytes(("market-offer:" + settlementId + ":" + type.name() + ":" + item)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public Optional<BlockPos> marketContainerPos(SettlementRecord settlement) {
        List<com.newfrontiers.construction.BuildingInstance> buildings =
                data.buildingsForSettlement(settlement.id());
        if (server == null) {
            return Optional.empty();
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) {
            return Optional.empty();
        }
        for (com.newfrontiers.construction.BuildingInstance building : buildings) {
            var definition = com.newfrontiers.construction.BuildingRegistry.current()
                    .get(building.buildingId()).orElse(null);
            if (definition == null || definition.category() != com.newfrontiers.construction.BuildingCategory.COMMERCIAL) {
                continue;
            }
            for (BlockPos offset : definition.functionalOffsets()) {
                BlockPos pos = building.origin().offset(offset);
                if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof Container) {
                    return Optional.of(pos);
                }
            }
        }
        return Optional.empty();
    }

    public static BlockPos findNearbyContainer(ServerLevel level, BlockPos center, int radius) {
        if (level == null || center == null) {
            return null;
        }
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -3, -radius),
                center.offset(radius, 3, radius))) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof Container) {
                return pos.immutable();
            }
        }
        return null;
    }

    private ItemContainer containerAt(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            return new MinecraftContainerAccess(container);
        }
        return null;
    }

    // --- finished-item purchases -------------------------------------------------------------

    public FinishedPurchase purchaseFinished(UUID purchaseId, UUID settlementId, ResourceLocation itemId,
            int quantity, BlockPos destinationPos, long tick) throws SettlementDataException {
        if (data.finishedPurchase(purchaseId).isPresent()) {
            return data.finishedPurchase(purchaseId).get();
        }
        FinishedItemCatalog.Entry entry = catalog.find(itemId).orElseThrow(() ->
                new SettlementDataException("unknown or unsupported finished item (no explicit price): " + itemId));
        validateQuantity(quantity);
        if (server != null && !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(itemId)) {
            throw new SettlementDataException("catalogued finished item is not installed in this runtime: " + itemId);
        }
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        long total = Math.multiplyExact(entry.basePrice(), (long) quantity);
        FinishedPurchase pending = new FinishedPurchase(purchaseId, settlementId, itemId, quantity,
                entry.basePrice(), total, destinationPos, false, FinishedPurchase.PurchaseStatus.PENDING,
                tick, tick, "purchase planned; destination resolved before debit");
        ServerLevel level = server == null || data.get(settlementId).isEmpty() ? null
                : server.getLevel(data.get(settlementId).get().dimension());
        if (level == null || destinationPos == null || !level.isLoaded(destinationPos)) {
            data.putFinishedPurchase(pending.withState(false, FinishedPurchase.PurchaseStatus.PENDING,
                    tick, "destination container chunk is unloaded; delivery deferred without debit"));
            return data.finishedPurchase(purchaseId).orElseThrow();
        }
        ItemContainer container = containerAt(level, destinationPos);
        if (container == null) {
            throw new SettlementDataException("finished item destination is not a container: " + destinationPos);
        }
        return completePurchase(pending, container, tick);
    }

    /** Core completion path shared by command, scheduler and tests. Idempotent by purchase id. */
    public FinishedPurchase completePurchase(FinishedPurchase input, ItemContainer container, long tick)
            throws SettlementDataException {
        Optional<FinishedPurchase> existing = data.finishedPurchase(input.id());
        FinishedPurchase purchase = existing.orElse(input);
        if (purchase.status() == FinishedPurchase.PurchaseStatus.COMPLETED
                || purchase.status() == FinishedPurchase.PurchaseStatus.REFUNDED) {
            return purchase;
        }
        FinishedItemCatalog.Entry entry = catalog.require(purchase.itemId());
        if (entry.basePrice() != purchase.unitPrice()) {
            throw new SettlementDataException("catalogue price changed for pending purchase " + purchase.id());
        }
        if (!purchase.debited()) {
            SettlementEconomy economy = data.ensureEconomy(purchase.settlementId());
            long available = availableTreasury(purchase.settlementId(), economy);
            if (available < purchase.totalCost()) {
                FinishedPurchase failed = purchase.withState(false, FinishedPurchase.PurchaseStatus.FAILED,
                        tick, "insufficient treasury funds: available " + available + ", required "
                                + purchase.totalCost());
                data.putFinishedPurchase(failed);
                throw new SettlementDataException(failed.message());
            }
            if (!container.valid() || !container.canInsert(purchase.itemId(), purchase.quantity())) {
                FinishedPurchase waiting = purchase.withState(false, FinishedPurchase.PurchaseStatus.PENDING,
                        tick, "destination container has no capacity for " + purchase.quantity() + " "
                                + purchase.itemId());
                data.putFinishedPurchase(waiting);
                return waiting;
            }
            String debitRef = "finished-purchase:" + purchase.id();
            if (!hasCurrencyReference(economy, debitRef)) {
                long next = economy.currencyBalance() - purchase.totalCost();
                SettlementEconomy updated = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                        purchase.settlementId(), -purchase.totalCost(), "finished item purchase "
                        + purchase.itemId() + " x" + purchase.quantity(), debitRef, tick, next));
                data.updateEconomy(updated);
            }
            purchase = purchase.withState(true, FinishedPurchase.PurchaseStatus.PENDING, tick,
                    "treasury debited; awaiting physical delivery");
            data.putFinishedPurchase(purchase);
        }
        if (container.valid() && container.canInsert(purchase.itemId(), purchase.quantity())) {
            int inserted = container.insert(purchase.itemId(), purchase.quantity());
            if (inserted == purchase.quantity()) {
                FinishedPurchase completed = purchase.withState(true, FinishedPurchase.PurchaseStatus.COMPLETED,
                        tick, "physical delivery verified: " + purchase.quantity() + " x " + purchase.itemId());
                data.putFinishedPurchase(completed);
                purchasesCompleted++;
                return completed;
            }
            if (inserted > 0) {
                container.extract(purchase.itemId(), inserted);
            }
        }
        FinishedPurchase refunded = refundPurchase(purchase, tick,
                "physical delivery failed after debit; treasury refunded idempotently");
        data.putFinishedPurchase(refunded);
        return refunded;
    }

    private FinishedPurchase refundPurchase(FinishedPurchase purchase, long tick, String reason)
            throws SettlementDataException {
        SettlementEconomy economy = data.ensureEconomy(purchase.settlementId());
        String refundRef = "finished-purchase-refund:" + purchase.id();
        if (!hasCurrencyReference(economy, refundRef)) {
            long next = Math.addExact(economy.currencyBalance(), purchase.totalCost());
            SettlementEconomy updated = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                    purchase.settlementId(), purchase.totalCost(), "refund of finished purchase "
                    + purchase.id(), refundRef, tick, next));
            data.updateEconomy(updated);
        }
        return purchase.withState(false, FinishedPurchase.PurchaseStatus.REFUNDED, tick, reason);
    }

    public int reconcilePurchases(long now, int maxPurchases) throws SettlementDataException {
        int completed = 0;
        List<FinishedPurchase> pending = data.finishedPurchases().stream()
                .filter(p -> p.status() == FinishedPurchase.PurchaseStatus.PENDING)
                .sorted(Comparator.comparingLong(FinishedPurchase::createdTick))
                .limit(Math.max(1, maxPurchases))
                .toList();
        for (FinishedPurchase purchase : pending) {
            SettlementRecord settlement = data.get(purchase.settlementId()).orElse(null);
            if (settlement == null || server == null) {
                continue;
            }
            ServerLevel level = server.getLevel(settlement.dimension());
            if (level == null || !level.isLoaded(purchase.destinationPos())) {
                continue;
            }
            ItemContainer container = containerAt(level, purchase.destinationPos());
            if (container == null) {
                continue;
            }
            try {
                FinishedPurchase result = completePurchase(purchase, container, now);
                if (result.status() == FinishedPurchase.PurchaseStatus.COMPLETED) {
                    completed++;
                }
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not reconcile finished purchase {}: {}", purchase.id(), e.getMessage());
            }
        }
        return completed;
    }

    private static boolean hasCurrencyReference(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction txn : economy.currencyTransactions()) {
            if (txn.reference().equals(reference)) {
                return true;
            }
        }
        return false;
    }

    private long availableTreasury(UUID settlementId, SettlementEconomy economy) {
        // WalletService reserves open tariff funds; mirror the same ceiling for market spending.
        long reserved = 0L;
        for (RailwayTariffReservation reservation : data.railwayTariffReservations()) {
            if (reservation.status().isOpen() && settlementId.equals(reservation.payerSettlementId())) {
                try {
                    reserved = Math.addExact(reserved, reservation.reservedAmount());
                } catch (ArithmeticException e) {
                    reserved = Long.MAX_VALUE / 2L;
                }
            }
        }
        return Math.max(0L, economy.currencyBalance() - reserved);
    }

    private void validateQuantity(int quantity) throws SettlementDataException {
        if (quantity <= 0 || quantity > 4096) {
            throw new SettlementDataException("finished purchase quantity must be in [1,4096]");
        }
    }

    // --- physical player market trade --------------------------------------------------------

    public MarketTransaction trade(UUID transactionId, UUID offerId, UUID playerId, int units,
            PlayerInventoryAccess playerInventory, long tick) throws SettlementDataException {
        if (data.marketTransaction(transactionId).isPresent()) {
            return data.marketTransaction(transactionId).get();
        }
        MarketOffer offer = data.marketOffer(offerId)
                .orElseThrow(() -> new SettlementDataException("unknown market offer: " + offerId));
        if (playerInventory == null || !playerInventory.valid()) {
            throw new SettlementDataException("player inventory is unavailable");
        }
        if (server == null) {
            throw new SettlementDataException("server is unavailable");
        }
        SettlementRecord settlement = data.get(offer.settlementId())
                .orElseThrow(() -> new SettlementDataException("offer settlement is missing"));
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null || !level.isLoaded(offer.storagePos())) {
            throw new SettlementDataException("market storage chunk is unloaded; trade deferred");
        }
        ItemContainer storage = containerAt(level, offer.storagePos());
        if (storage == null) {
            throw new SettlementDataException("market storage container is missing at " + offer.storagePos());
        }
        return tradeWithContainers(transactionId, offerId, playerId, units, playerInventory, storage, tick);
    }

    /** Container-injected core used by commands, GameTests and unit tests. */
    public MarketTransaction tradeWithContainers(UUID transactionId, UUID offerId, UUID playerId, int units,
            ItemContainer playerInventory, ItemContainer settlementContainer, long tick)
            throws SettlementDataException {
        if (transactionId == null) {
            throw new SettlementDataException("market transaction id is required");
        }
        if (data.marketTransaction(transactionId).isPresent()) {
            return data.marketTransaction(transactionId).get();
        }
        MarketOffer offer = data.marketOffer(offerId)
                .orElseThrow(() -> new SettlementDataException("unknown market offer: " + offerId));
        if (units <= 0 || units > offer.remainingUnits() || offer.status() != OfferStatus.OPEN || offer.isExpired(tick)) {
            throw new SettlementDataException("market offer is not open for " + units + " unit(s)");
        }
        if (playerInventory == null || !playerInventory.valid() || settlementContainer == null
                || !settlementContainer.valid()) {
            throw new SettlementDataException("market inventory is unavailable");
        }
        if (data.marketTransaction(transactionId).isPresent()) {
            return data.marketTransaction(transactionId).get();
        }
        int totalRaw = offer.totalRequestedQuantity(units);
        long credits = offer.creditCost(units);
        String reference = "market:" + transactionId;
        MarketTransaction txn;
        switch (offer.type()) {
            case SETTLEMENT_BUYS_RAW -> {
                if (credits > offer.budgetRemaining()) {
                    throw new SettlementDataException("offer budget exhausted; required " + credits);
                }
                SettlementEconomy economy = data.ensureEconomy(offer.settlementId());
                long available = availableTreasury(offer.settlementId(), economy);
                if (!settlementContainer.canInsert(offer.requestItem(), totalRaw)
                        || !playerInventory.canExtract(offer.requestItem(), totalRaw)) {
                    throw new SettlementDataException("physical goods/container capacity unavailable for raw delivery");
                }
                if (available < credits) {
                    throw new SettlementDataException("insufficient settlement treasury for market offer");
                }
                if (playerInventory.extract(offer.requestItem(), totalRaw) != totalRaw) {
                    throw new SettlementDataException("could not consume raw goods from player inventory");
                }
                if (settlementContainer.insert(offer.requestItem(), totalRaw) != totalRaw) {
                    playerInventory.insert(offer.requestItem(), totalRaw);
                    throw new SettlementDataException("could not store raw goods in settlement container");
                }
                try {
                    wallets.transferSettlementToPlayer(offer.settlementId(), playerId, credits, reference, tick, true);
                } catch (SettlementDataException e) {
                    settlementContainer.extract(offer.requestItem(), totalRaw);
                    playerInventory.insert(offer.requestItem(), totalRaw);
                    throw e;
                }
                txn = new MarketTransaction(transactionId, offer.id(), offer.settlementId(), playerId,
                        offer.type(), offer.requestItem(), totalRaw, null, 0, credits, tick,
                        "raw goods delivered to market container; credits paid from treasury");
            }
            case SETTLEMENT_SELLS_RAW -> {
                if (playerInventory.count(offer.requestItem()) >= 0) {
                    long walletBalance = wallets.balance(playerId);
                    if (walletBalance < credits) {
                        throw new SettlementDataException("insufficient player wallet funds: balance "
                                + walletBalance + ", required " + credits);
                    }
                }
                if (!settlementContainer.canExtract(offer.requestItem(), totalRaw)
                        || !playerInventory.canInsert(offer.requestItem(), totalRaw)) {
                    throw new SettlementDataException("settlement stock or player capacity unavailable");
                }
                if (settlementContainer.extract(offer.requestItem(), totalRaw) != totalRaw) {
                    throw new SettlementDataException("could not remove raw goods from settlement container");
                }
                if (playerInventory.insert(offer.requestItem(), totalRaw) != totalRaw) {
                    settlementContainer.insert(offer.requestItem(), totalRaw);
                    throw new SettlementDataException("could not deliver raw goods into player inventory");
                }
                try {
                    wallets.transferPlayerToSettlement(playerId, offer.settlementId(), credits, reference, tick);
                } catch (SettlementDataException e) {
                    playerInventory.extract(offer.requestItem(), totalRaw);
                    settlementContainer.insert(offer.requestItem(), totalRaw);
                    throw e;
                }
                txn = new MarketTransaction(transactionId, offer.id(), offer.settlementId(), playerId,
                        offer.type(), offer.requestItem(), totalRaw, null, 0, credits, tick,
                        "raw goods delivered from market container; credits paid to treasury");
            }
            case RAW_FOR_FINISHED -> {
                ResourceLocation reward = offer.rewardItem();
                int rewardCount = offer.rewardItemCount() * units;
                if (reward == null || !catalog.find(reward).isPresent()) {
                    throw new SettlementDataException("finished market reward is not catalogued");
                }
                if (!playerInventory.canExtract(offer.requestItem(), totalRaw)
                        || !settlementContainer.canInsert(offer.requestItem(), totalRaw)
                        || !settlementContainer.canExtract(reward, rewardCount)
                        || !playerInventory.canInsert(reward, rewardCount)) {
                    throw new SettlementDataException("physical barter stock/capacity unavailable");
                }
                if (playerInventory.extract(offer.requestItem(), totalRaw) != totalRaw) {
                    throw new SettlementDataException("could not take raw goods from player");
                }
                if (settlementContainer.insert(offer.requestItem(), totalRaw) != totalRaw) {
                    playerInventory.insert(offer.requestItem(), totalRaw);
                    throw new SettlementDataException("could not store raw goods in settlement market");
                }
                if (settlementContainer.extract(reward, rewardCount) != rewardCount) {
                    settlementContainer.extract(offer.requestItem(), totalRaw);
                    playerInventory.insert(offer.requestItem(), totalRaw);
                    throw new SettlementDataException("could not take finished item from market stock");
                }
                if (playerInventory.insert(reward, rewardCount) != rewardCount) {
                    settlementContainer.insert(reward, rewardCount);
                    settlementContainer.extract(offer.requestItem(), totalRaw);
                    playerInventory.insert(offer.requestItem(), totalRaw);
                    throw new SettlementDataException("could not deliver finished item to player");
                }
                txn = new MarketTransaction(transactionId, offer.id(), offer.settlementId(), playerId,
                        offer.type(), offer.requestItem(), totalRaw, reward, rewardCount, 0L, tick,
                        "raw goods exchanged for physical finished item " + reward);
            }
            default -> throw new SettlementDataException("unsupported offer type");
        }
        if (!data.addMarketTransaction(txn)) {
            return data.marketTransaction(transactionId).orElseThrow();
        }
        MarketOffer updated = offer.afterTrade(units, tick, txn.detail());
        if (offer.type() == OfferType.RAW_FOR_FINISHED) {
            int remainingPhysical = settlementContainer.count(offer.rewardItem());
            if (remainingPhysical < updated.remainingUnits()) {
                updated = updated.withState(remainingPhysical <= 0 ? OfferStatus.EXHAUSTED : OfferStatus.OPEN,
                        remainingPhysical, updated.budgetRemaining(), updated.creditPrice(),
                        updated.demandLevel(), updated.expiresTick(), tick, updated.message());
            }
        }
        if (offer.type() == OfferType.SETTLEMENT_SELLS_RAW) {
            int remainingPhysical = settlementContainer.count(offer.requestItem());
            if (remainingPhysical < updated.remainingUnits()) {
                updated = updated.withState(remainingPhysical <= 0 ? OfferStatus.EXHAUSTED : OfferStatus.OPEN,
                        remainingPhysical, updated.budgetRemaining(), updated.creditPrice(),
                        updated.demandLevel(), updated.expiresTick(), tick, updated.message());
            }
        }
        data.putMarketOffer(updated);
        trades++;
        return txn;
    }

    // --- autonomous procurement --------------------------------------------------------------

    private int autoProcure(long now, int maxPurchases) {
        if (server == null) {
            return 0;
        }
        int done = 0;
        for (SettlementRecord settlement : data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList()) {
            if (done >= maxPurchases) {
                break;
            }
            boolean hasMilitary = data.militaryOrganizations().stream()
                    .anyMatch(org -> org.settlementId().equals(settlement.id()));
            if (!hasMilitary) {
                continue;
            }
            ServerLevel level = server.getLevel(settlement.dimension());
            if (level == null) {
                continue;
            }
            BlockPos storage = marketContainerPos(settlement).orElse(null);
            if (storage == null) {
                storage = findNearbyContainer(level, settlement.center(), STORAGE_RADIUS);
            }
            if (storage == null || !level.isLoaded(storage)) {
                continue;
            }
            ItemContainer container = containerAt(level, storage);
            if (container == null) {
                continue;
            }
            ResourceLocation ammo = ResourceLocation.fromNamespaceAndPath("superbwarfare", "small_shell_ap");
            if (!catalog.find(ammo).isPresent() || container.count(ammo) >= 16) {
                continue;
            }
            boolean recent = data.finishedPurchases().stream()
                    .anyMatch(p -> p.settlementId().equals(settlement.id()) && p.itemId().equals(ammo)
                            && (p.status() == FinishedPurchase.PurchaseStatus.PENDING
                            || now - p.updatedTick() < 1200L));
            if (recent) {
                continue;
            }
            SettlementEconomy economy = data.economy(settlement.id()).orElse(null);
            long cost = catalog.require(ammo).basePrice() * 8L;
            if (economy == null || economy.currencyBalance() < cost) {
                continue;
            }
            try {
                UUID purchaseId = UUID.randomUUID();
                FinishedPurchase purchase = new FinishedPurchase(purchaseId, settlement.id(), ammo, 8,
                        catalog.require(ammo).basePrice(), cost, storage, false,
                        FinishedPurchase.PurchaseStatus.PENDING, now, now, "autonomous military procurement");
                data.putFinishedPurchase(purchase);
                FinishedPurchase result = completePurchase(purchase, container, now);
                if (result.status() == FinishedPurchase.PurchaseStatus.COMPLETED) {
                    done++;
                }
            } catch (Exception e) {
                LOGGER.debug("Autonomous procurement skipped for {}: {}", settlement.id(), e.getMessage());
            }
        }
        return done;
    }

    public MonetaryReport monetaryReport() {
        long treasury = 0L;
        for (SettlementEconomy economy : data.economies()) {
            treasury = Math.addExact(treasury, economy.currencyBalance());
        }
        long wallets = 0L;
        for (com.newfrontiers.economy.PlayerWallet wallet : data.playerWallets()) {
            wallets = Math.addExact(wallets, wallet.balance());
        }
        long pendingDebits = 0L;
        long completedSinks = 0L;
        for (FinishedPurchase purchase : data.finishedPurchases()) {
            if (purchase.status() == FinishedPurchase.PurchaseStatus.PENDING && purchase.debited()) {
                pendingDebits = Math.addExact(pendingDebits, purchase.totalCost());
            } else if (purchase.status() == FinishedPurchase.PurchaseStatus.COMPLETED) {
                completedSinks = Math.addExact(completedSinks, purchase.totalCost());
            }
        }
        long estates = 0L;
        for (com.newfrontiers.lifecycle.ConquestEstateAccount account : data.conquestEstates()) {
            estates = Math.addExact(estates, account.balance());
        }
        long purses = 0L;
        for (com.newfrontiers.armory.ArmoryRecords.PurseRecord purse : data.npcPurses()) {
            purses = Math.addExact(purses, purse.balance());
        }
        long pendingLoot = 0L;
        for (com.newfrontiers.armory.ArmoryRecords.MoneyLootRecord loot : data.moneyLoot()) {
            if (loot.status() == com.newfrontiers.armory.ArmoryRecords.MoneyLootRecord.Status.PENDING) {
                pendingLoot = Math.addExact(pendingLoot, loot.amount());
            }
        }
        return new MonetaryReport(data.settlements().size(), treasury, wallets,
                treasury + wallets + estates + purses + pendingLoot,
                pendingDebits, completedSinks, data.marketTransactions().size(),
                data.marketOffers().stream().filter(o -> o.status().isOpen()).count());
    }

    public record PassResult(int settlementsRefreshed, int purchasesReconciled, int procurements) {
    }

    public record MonetaryReport(int settlements, long treasuryTotal, long walletTotal, long totalSupply,
            long pendingDebits, long completedPurchaseSinks, int transactions, long openOffers) {
    }

    public long offerPasses() {
        return offerPasses;
    }

    public long trades() {
        return trades;
    }

    public long purchasesCompleted() {
        return purchasesCompleted;
    }
}
