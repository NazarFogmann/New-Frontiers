// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import com.newfrontiers.construction.WarehouseReservations;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.MonetaryReport;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.economy.catalog.CataloguePricing;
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
    private int purchaseCursor;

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
            long treasury;
            try {
                data.ensureEconomy(settlement.id());
                treasury = data.availableCurrency(settlement.id());
            } catch (SettlementDataException unavailable) {
                continue; // quarantined or unavailable economy cannot back new offers
            }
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
                java.util.OptionalLong authoritativePrice = CataloguePricing.unitPrice(entry.itemId(),
                        () -> java.util.OptionalLong.of(entry.basePrice()));
                if (authoritativePrice.isEmpty()) {
                    continue;
                }
                int physicalStock = container.count(entry.itemId());
                if (physicalStock <= 0 || finishedOffers >= 4) {
                    continue;
                }
                ResourceLocation raw = chooseRequestedRaw(settlement, specialization, rawItems, container);
                if (raw == null || !MarketPricing.isSupportedRawItem(raw)) {
                    continue;
                }
                int desired = desiredStock(settlement, raw, specialization);
                int stock = container.count(raw);
                int rawQty = MarketPricing.finishedExchangeRawQuantity(entry, raw, desired, stock);
                int maxUnits = Math.min(8, physicalStock);
                UUID id = stableOfferId(settlement.id(), OfferType.RAW_FOR_FINISHED, entry.itemId());
                upsertOffer(new MarketOffer(id, settlement.id(), OfferType.RAW_FOR_FINISHED, raw, rawQty,
                        entry.itemId(), 1, 0L, 0L, maxUnits, maxUnits, 3, storage, OfferStatus.OPEN,
                        now, now, now + OFFER_LIFETIME_TICKS,
                        "physical market stock=" + physicalStock + "; catalogue price="
                                + authoritativePrice.getAsLong()), now);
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
                BlockPos rotated = com.newfrontiers.construction.BlueprintRotation.rotateOffset(offset,
                        definition.structure().size().getX(), definition.structure().size().getZ(),
                        building.rotation());
                BlockPos pos = building.origin().offset(rotated);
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
        if (hasAnyPurchaseReceipt(purchaseId, settlementId)) {
            throw new SettlementDataException("purchase transaction already applied and audit record evicted; "
                    + "refusing replay: " + purchaseId);
        }
        FinishedItemCatalog.Entry entry = catalog.find(itemId).orElseThrow(() ->
                new SettlementDataException("unknown or unsupported finished item (no explicit price): " + itemId));
        long unitPrice = CataloguePricing.unitPrice(itemId,
                () -> java.util.OptionalLong.of(entry.basePrice())).orElseThrow(() ->
                new SettlementDataException("finished item is not tradeable in the item catalogue: " + itemId));
        validateQuantity(quantity);
        if (server != null && !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(itemId)) {
            throw new SettlementDataException("catalogued finished item is not installed in this runtime: " + itemId);
        }
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        long total = Math.multiplyExact(unitPrice, (long) quantity);
        FinishedPurchase pending = new FinishedPurchase(purchaseId, settlementId, itemId, quantity,
                unitPrice, total, destinationPos, false, FinishedPurchase.PurchaseStatus.PENDING,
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

    private boolean hasAnyPurchaseReceipt(UUID purchaseId, UUID settlementId) {
        if (purchaseId == null) return false;
        String id = purchaseId.toString();
        if (data.isOperationApplied("market-purchase:" + id + ":delivered")) return true;
        if (data.isOperationApplied(TreasuryOperations.currencyKey(settlementId,
                "finished-purchase:" + id))) return true;
        if (data.isOperationApplied(TreasuryOperations.currencyKey(settlementId,
                "finished-purchase-refund:" + id))) return true;
        for (var receipt : data.operationReceipts()) {
            String key = receipt.operationKey();
            if (key.endsWith(":finished-purchase:" + id)
                    || key.endsWith(":finished-purchase-refund:" + id)) {
                return true;
            }
        }
        return false;
    }

    /** Core completion path shared by command, scheduler and tests. Idempotent by purchase id. */
    public FinishedPurchase completePurchase(FinishedPurchase input, ItemContainer container, long tick)
            throws SettlementDataException {
        Optional<FinishedPurchase> existing = data.finishedPurchase(input.id());
        FinishedPurchase purchase = existing.orElse(input);
        if (purchase.status() == FinishedPurchase.PurchaseStatus.COMPLETED) {
            return purchase;
        }
        String deliveredReceipt = "market-purchase:" + purchase.id() + ":delivered";
        if (data.isOperationApplied(deliveredReceipt)) {
            if (existing.isEmpty()) {
                throw new SettlementDataException("purchase transaction already applied and audit record missing; "
                        + "refusing replay: " + purchase.id());
            }
            if (purchase.status() == FinishedPurchase.PurchaseStatus.PENDING) {
                FinishedPurchase completed = purchase.withState(true,
                        FinishedPurchase.PurchaseStatus.COMPLETED, tick,
                        "delivery receipt verified; completed without reinserting items");
                data.putFinishedPurchase(completed);
                purchasesCompleted++;
                return completed;
            }
        }
        if (existing.isEmpty() && hasAnyPurchaseReceipt(purchase.id(), purchase.settlementId())) {
            throw new SettlementDataException("purchase transaction already applied and audit record evicted; "
                    + "refusing replay: " + purchase.id());
        }
        if (purchase.status() == FinishedPurchase.PurchaseStatus.REFUNDED
                || purchase.status() == FinishedPurchase.PurchaseStatus.FAILED) {
            return purchase;
        }
        FinishedItemCatalog.Entry entry = catalog.require(purchase.itemId());
        long authoritativePrice = CataloguePricing.unitPrice(purchase.itemId(),
                () -> java.util.OptionalLong.of(entry.basePrice())).orElseThrow(() ->
                new SettlementDataException("finished item is no longer tradeable in the item catalogue: "
                        + purchase.itemId()));
        if (authoritativePrice != purchase.unitPrice()) {
            throw new SettlementDataException("catalogue price changed for pending purchase " + purchase.id());
        }
        if (purchase.debited()) {
            // Legacy persisted PENDING debited purchase without durable delivery proof: refund once
            // instead of blindly reinserting items that may already have been delivered.
            LOGGER.warn("Finished purchase {} was debited without delivery receipt; refunding idempotently",
                    purchase.id());
            FinishedPurchase refunded = refundPurchase(purchase, tick,
                    "legacy debited pending without delivery receipt; treasury refunded idempotently");
            data.putFinishedPurchase(refunded);
            return refunded;
        }
        data.ensureEconomy(purchase.settlementId());
        long available = data.availableCurrency(purchase.settlementId());
        if (available < purchase.totalCost()) {
            FinishedPurchase failed = purchase.withState(false, FinishedPurchase.PurchaseStatus.FAILED,
                    tick, "insufficient treasury funds: available " + available + ", required "
                            + purchase.totalCost());
            data.putFinishedPurchase(failed);
            throw new SettlementDataException(failed.message());
        }
        if (container == null || !container.valid()
                || !container.canInsert(purchase.itemId(), purchase.quantity())) {
            FinishedPurchase waiting = purchase.withState(false, FinishedPurchase.PurchaseStatus.PENDING,
                    tick, "destination container has no capacity for " + purchase.quantity() + " "
                            + purchase.itemId());
            data.putFinishedPurchase(waiting);
            return waiting;
        }
        String debitRef = "finished-purchase:" + purchase.id();
        TreasuryOperations.debit(data, purchase.settlementId(), purchase.totalCost(), debitRef,
                "finished item purchase " + purchase.itemId() + " x" + purchase.quantity(), tick);
        FinishedPurchase debitedPurchase = purchase.withState(true, FinishedPurchase.PurchaseStatus.PENDING,
                tick, "treasury debited; awaiting physical delivery");
        int inserted = 0;
        try {
            data.putFinishedPurchase(debitedPurchase);
            if (container.valid() && container.canInsert(debitedPurchase.itemId(), debitedPurchase.quantity())) {
                inserted = container.insert(debitedPurchase.itemId(), debitedPurchase.quantity());
            }
            if (inserted == debitedPurchase.quantity()) {
                TreasuryOperations.recordReceipt(data, deliveredReceipt, "market-purchase", tick);
                FinishedPurchase completed = debitedPurchase.withState(true,
                        FinishedPurchase.PurchaseStatus.COMPLETED, tick,
                        "physical delivery verified: " + debitedPurchase.quantity() + " x "
                                + debitedPurchase.itemId());
                data.putFinishedPurchase(completed);
                purchasesCompleted++;
                return completed;
            }
            if (inserted > 0) {
                checkRollbackExtract(container, debitedPurchase.itemId(), inserted,
                        "finished purchase " + purchase.id() + " delivery");
                inserted = 0;
            }
            FinishedPurchase refunded = refundPurchase(debitedPurchase, tick,
                    "physical delivery failed after debit; treasury refunded idempotently");
            data.putFinishedPurchase(refunded);
            return refunded;
        } catch (SettlementDataException | RuntimeException e) {
            if (data.isOperationApplied(deliveredReceipt)) {
                LOGGER.error("Finished purchase {} delivered with receipt but completion persistence failed: {}",
                        purchase.id(), e.getMessage());
                return debitedPurchase;
            }
            if (inserted > 0) {
                checkRollbackExtract(container, debitedPurchase.itemId(), inserted,
                        "finished purchase " + purchase.id() + " catch");
            }
            LOGGER.warn("Finished purchase {} delivery failed after debit; refunding: {}",
                    purchase.id(), e.getMessage());
            FinishedPurchase refunded = refundPurchase(debitedPurchase, tick,
                    "physical delivery failed after debit; treasury refunded idempotently");
            data.putFinishedPurchase(refunded);
            return refunded;
        }
    }

    private static void checkRollbackExtract(ItemContainer container, ResourceLocation itemId, int expected,
            String context) {
        try {
            int extracted = container.extract(itemId, expected);
            if (extracted != expected) {
                LOGGER.error("MARKET ROLLBACK INCOMPLETE ({}): extracted {}/{} of {}; remainder remains in container",
                        context, extracted, expected, itemId);
            }
        } catch (RuntimeException e) {
            LOGGER.error("MARKET ROLLBACK FAILED ({}): extracting {}x{} failed: {}",
                    context, expected, itemId, e.getMessage());
        }
    }

    private static void checkRollbackInsert(ItemContainer container, ResourceLocation itemId, int expected,
            String context) {
        try {
            int inserted = container.insert(itemId, expected);
            if (inserted != expected) {
                LOGGER.error("MARKET ROLLBACK INCOMPLETE ({}): inserted {}/{} of {}; remainder not restored",
                        context, inserted, expected, itemId);
            }
        } catch (RuntimeException e) {
            LOGGER.error("MARKET ROLLBACK FAILED ({}): restoring {}x{} failed: {}",
                    context, expected, itemId, e.getMessage());
        }
    }

    private FinishedPurchase refundPurchase(FinishedPurchase purchase, long tick, String reason)
            throws SettlementDataException {
        String refundRef = "finished-purchase-refund:" + purchase.id();
        TreasuryOperations.credit(data, purchase.settlementId(), purchase.totalCost(), refundRef,
                "refund of finished purchase " + purchase.id(), tick);
        return purchase.withState(false, FinishedPurchase.PurchaseStatus.REFUNDED, tick, reason);
    }

    public int reconcilePurchases(long now, int maxPurchases) throws SettlementDataException {
        int completed = 0;
        List<FinishedPurchase> pending = data.finishedPurchases().stream()
                .filter(p -> p.status() == FinishedPurchase.PurchaseStatus.PENDING)
                .sorted(java.util.Comparator.comparing(p -> p.id().toString()))
                .toList();
        if (pending.isEmpty()) {
            purchaseCursor = 0;
            return 0;
        }
        int limit = Math.max(1, maxPurchases);
        int start = Math.floorMod(purchaseCursor, pending.size());
        int count = Math.min(limit, pending.size());
        purchaseCursor = (start + count) % pending.size();
        List<FinishedPurchase> window = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) window.add(pending.get((start + i) % pending.size()));
        for (FinishedPurchase purchase : window) {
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

    private void validateQuantity(int quantity) throws SettlementDataException {
        if (quantity <= 0 || quantity > 4096) {
            throw new SettlementDataException("finished purchase quantity must be in [1,4096]");
        }
    }

    // --- physical player market trade --------------------------------------------------------

    public MarketTransaction trade(UUID transactionId, UUID offerId, UUID playerId, int units,
            PlayerInventoryAccess playerInventory, long tick) throws SettlementDataException {
        if (transactionId == null) {
            throw new SettlementDataException("market transaction id is required");
        }
        if (data.marketTransaction(transactionId).isPresent()) {
            return data.marketTransaction(transactionId).get();
        }
        if (data.isOperationApplied(TradeCaravanServiceKeys.marketTrade(transactionId))) {
            throw new SettlementDataException("market trade already applied and audit record evicted");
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
        String receiptKey = TradeCaravanServiceKeys.marketTrade(transactionId);
        if (data.isOperationApplied(receiptKey)) {
            Optional<MarketTransaction> recorded = data.marketTransaction(transactionId);
            if (recorded.isPresent()) {
                return recorded.get();
            }
            throw new SettlementDataException("market trade already applied and audit record evicted");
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
        int totalRaw = offer.totalRequestedQuantity(units);
        long credits = offer.creditCost(units);
        String reference = "market:" + transactionId;
        MarketTransaction txn;
        switch (offer.type()) {
            case SETTLEMENT_BUYS_RAW -> {
                if (credits > offer.budgetRemaining()) {
                    throw new SettlementDataException("offer budget exhausted; required " + credits);
                }
                data.ensureEconomy(offer.settlementId());
                long available = data.availableCurrency(offer.settlementId());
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
                    checkRollbackInsert(playerInventory, offer.requestItem(), totalRaw,
                            "market buys-raw settlement insert");
                    throw new SettlementDataException("could not store raw goods in settlement container");
                }
                try {
                    wallets.transferSettlementToPlayer(offer.settlementId(), playerId, credits, reference, tick, true);
                } catch (SettlementDataException e) {
                    checkRollbackExtract(settlementContainer, offer.requestItem(), totalRaw,
                            "market buys-raw wallet failure");
                    checkRollbackInsert(playerInventory, offer.requestItem(), totalRaw,
                            "market buys-raw wallet failure");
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
                ensureUnreservedStock(settlementContainer, offer.storagePos(),
                        settlementDimension(offer.settlementId()), offer.requestItem(), totalRaw);
                if (!settlementContainer.canExtract(offer.requestItem(), totalRaw)
                        || !playerInventory.canInsert(offer.requestItem(), totalRaw)) {
                    throw new SettlementDataException("settlement stock or player capacity unavailable");
                }
                if (settlementContainer.extract(offer.requestItem(), totalRaw) != totalRaw) {
                    throw new SettlementDataException("could not remove raw goods from settlement container");
                }
                if (playerInventory.insert(offer.requestItem(), totalRaw) != totalRaw) {
                    checkRollbackInsert(settlementContainer, offer.requestItem(), totalRaw,
                            "market sells-raw player insert");
                    throw new SettlementDataException("could not deliver raw goods into player inventory");
                }
                try {
                    wallets.transferPlayerToSettlement(playerId, offer.settlementId(), credits, reference, tick);
                } catch (SettlementDataException e) {
                    checkRollbackExtract(playerInventory, offer.requestItem(), totalRaw,
                            "market sells-raw wallet failure");
                    checkRollbackInsert(settlementContainer, offer.requestItem(), totalRaw,
                            "market sells-raw wallet failure");
                    throw e;
                }
                txn = new MarketTransaction(transactionId, offer.id(), offer.settlementId(), playerId,
                        offer.type(), offer.requestItem(), totalRaw, null, 0, credits, tick,
                        "raw goods delivered from market container; credits paid to treasury");
            }
            case RAW_FOR_FINISHED -> {
                ResourceLocation reward = offer.rewardItem();
                int rewardCount = offer.rewardItemCount() * units;
                FinishedItemCatalog.Entry rewardEntry = reward == null ? null : catalog.find(reward).orElse(null);
                if (rewardEntry == null) {
                    throw new SettlementDataException("finished market reward is not catalogued");
                }
                if (CataloguePricing.unitPrice(reward,
                        () -> java.util.OptionalLong.of(rewardEntry.basePrice())).isEmpty()) {
                    throw new SettlementDataException("finished market reward is not tradeable: " + reward);
                }
                ensureUnreservedStock(settlementContainer, offer.storagePos(),
                        settlementDimension(offer.settlementId()), reward, rewardCount);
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
                    checkRollbackInsert(playerInventory, offer.requestItem(), totalRaw,
                            "market barter settlement insert");
                    throw new SettlementDataException("could not store raw goods in settlement market");
                }
                if (settlementContainer.extract(reward, rewardCount) != rewardCount) {
                    checkRollbackExtract(settlementContainer, offer.requestItem(), totalRaw,
                            "market barter reward extract");
                    checkRollbackInsert(playerInventory, offer.requestItem(), totalRaw,
                            "market barter reward extract");
                    throw new SettlementDataException("could not take finished item from market stock");
                }
                if (playerInventory.insert(reward, rewardCount) != rewardCount) {
                    checkRollbackInsert(settlementContainer, reward, rewardCount,
                            "market barter player reward");
                    checkRollbackExtract(settlementContainer, offer.requestItem(), totalRaw,
                            "market barter player reward");
                    checkRollbackInsert(playerInventory, offer.requestItem(), totalRaw,
                            "market barter player reward");
                    throw new SettlementDataException("could not deliver finished item to player");
                }
                txn = new MarketTransaction(transactionId, offer.id(), offer.settlementId(), playerId,
                        offer.type(), offer.requestItem(), totalRaw, reward, rewardCount, 0L, tick,
                        "raw goods exchanged for physical finished item " + reward);
            }
            default -> throw new SettlementDataException("unsupported offer type");
        }
        if (!data.addMarketTransaction(txn)) {
            TreasuryOperations.recordReceipt(data, receiptKey, "market-trade", tick);
            return data.marketTransaction(transactionId).orElse(txn);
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
        TreasuryOperations.recordReceipt(data, receiptKey, "market-trade", tick);
        trades++;
        return txn;
    }

    private String settlementDimension(UUID settlementId) {
        return data.get(settlementId).map(SettlementRecord::dimension)
                .map(key -> key.location().toString()).orElse("");
    }

    private void ensureUnreservedStock(ItemContainer container, BlockPos storagePos, String dimension,
            ResourceLocation itemId, int required) throws SettlementDataException {
        if (storagePos == null || required <= 0) {
            return;
        }
        long reserved = WarehouseReservations.reservedForItem(data, dimension, storagePos, itemId);
        if (reserved <= 0L) {
            return;
        }
        long physical = container.count(itemId);
        if (WarehouseReservations.available(physical, reserved) < required) {
            throw new SettlementDataException("market storage stock of " + itemId
                    + " is reserved for construction (" + reserved + " reserved)");
        }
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
            FinishedItemCatalog.Entry ammoEntry = catalog.find(ammo).orElse(null);
            if (ammoEntry == null || container.count(ammo) >= 16) {
                continue;
            }
            long unitPrice = CataloguePricing.unitPrice(ammo,
                    () -> java.util.OptionalLong.of(ammoEntry.basePrice())).orElse(0L);
            if (unitPrice <= 0L) {
                continue;
            }
            boolean recent = data.finishedPurchases().stream()
                    .anyMatch(p -> p.settlementId().equals(settlement.id()) && p.itemId().equals(ammo)
                            && (p.status() == FinishedPurchase.PurchaseStatus.PENDING
                            || now - p.updatedTick() < 1200L));
            if (recent) {
                continue;
            }
            long cost;
            try {
                cost = Math.multiplyExact(unitPrice, 8L);
            } catch (ArithmeticException overflow) {
                continue;
            }
            long available;
            try {
                available = data.availableCurrency(settlement.id());
            } catch (SettlementDataException unavailable) {
                continue;
            }
            if (available < cost) {
                continue;
            }
            try {
                UUID purchaseId = UUID.randomUUID();
                FinishedPurchase purchase = new FinishedPurchase(purchaseId, settlement.id(), ammo, 8,
                        unitPrice, cost, storage, false,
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
        return new MonetaryReport(com.newfrontiers.economy.MonetaryReport.from(data));
    }

    public record PassResult(int settlementsRefreshed, int purchasesReconciled, int procurements) {
    }

    /** Compatibility view over the canonical economy report; all buckets live in the canonical type. */
    public static final class MonetaryReport extends com.newfrontiers.economy.MonetaryReport {
        public MonetaryReport(com.newfrontiers.economy.MonetaryReport source) {
            super(source);
        }
    }

    /** Bounded operation receipt keys used by market trades. */
    private static final class TradeCaravanServiceKeys {
        static String marketTrade(UUID transactionId) {
            return TreasuryOperations.boundedKey("market-trade:" + transactionId);
        }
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
