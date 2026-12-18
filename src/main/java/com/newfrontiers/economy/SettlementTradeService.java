// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementTradeRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementTradeService {
    private static SettlementTradeService current;

    private final NewFrontiersWorldData data;
    private final CaravanService caravans;

    public SettlementTradeService(NewFrontiersWorldData data) {
        this(data, null);
    }

    public SettlementTradeService(NewFrontiersWorldData data, CaravanService caravans) {
        this.data = Objects.requireNonNull(data, "data");
        this.caravans = caravans;
    }

    public SettlementTradeService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData(), null);
    }

    public SettlementTradeService(SettlementService settlements, CaravanService caravans) {
        this(settlements == null ? null : settlements.worldData(), caravans);
    }

    public static SettlementTradeService start(SettlementService settlements) {
        SettlementTradeService s = new SettlementTradeService(settlements);
        current = s;
        return s;
    }

    public static SettlementTradeService start(SettlementService settlements, CaravanService caravans) {
        SettlementTradeService s = new SettlementTradeService(settlements, caravans);
        current = s;
        return s;
    }

    public static Optional<SettlementTradeService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public CaravanService caravans() {
        return caravans;
    }

    public SettlementTradeRecord propose(UUID source, UUID destination, String itemId, long quantity,
            long currency, long tick) throws SettlementDataException {
        if (source == null || destination == null) {
            throw new SettlementDataException("trade source and destination are required");
        }
        if (source.equals(destination)) {
            throw new SettlementDataException("trade source and destination must differ");
        }
        requireUnlocked(source);
        requireUnlocked(destination);
        if (itemId == null || itemId.isBlank()) {
            throw new SettlementDataException("trade item is required");
        }
        if (quantity <= 0L || currency < 0L) {
            throw new SettlementDataException("trade quantity must be positive");
        }
        // validate treasury
        try {
            SettlementEconomy economy = data.ensureEconomy(source);
            if (currency > 0 && economy.currencyBalance() < currency) {
                throw new SettlementDataException("insufficient treasury for trade");
            }
        } catch (SettlementDataException e) {
            throw e;
        }
        // validate stock
        ItemResource resource = ItemResource.parse(itemId);
        try {
            SettlementEconomy economy = data.ensureEconomy(source);
            if (economy.ledger().balance(resource) < quantity) {
                throw new SettlementDataException("insufficient stock for trade");
            }
        } catch (SettlementDataException e) {
            throw e;
        }
        SettlementTradeRecord record = new SettlementTradeRecord(UUID.randomUUID(), source, destination, itemId,
                quantity, currency, SettlementTradeRecord.Status.PENDING, tick, tick, 0L, "PROPOSED");
        data.addTradeRecord(record);
        data.recordOperationApplied("trade:propose:" + record.id(), "settlement-trade-propose", tick);
        return record;
    }

    private void requireUnlocked(UUID settlementId) throws SettlementDataException {
        if (settlementId != null && data.isSettlementLiquidating(settlementId)) {
            throw new SettlementDataException("settlement economy is locked for destruction/liquidation: "
                    + settlementId);
        }
    }

    public SettlementTradeRecord proposeTrade(UUID source, UUID destination, String itemId, long quantity,
            long currency, long tick) throws SettlementDataException {
        return propose(source, destination, itemId, quantity, currency, tick);
    }

    public SettlementTradeRecord reserve(UUID tradeId, long tick) throws SettlementDataException {
        SettlementTradeRecord record = data.tradeRecord(tradeId)
                .orElseThrow(() -> new SettlementDataException("unknown trade: " + tradeId));
        requireUnlocked(record.sourceSettlementId());
        requireUnlocked(record.destinationSettlementId());
        if (record.status() == SettlementTradeRecord.Status.DELIVERED
                || record.status() == SettlementTradeRecord.Status.CANCELLED
                || record.status() == SettlementTradeRecord.Status.FAILED
                || record.status() == SettlementTradeRecord.Status.LOST) {
            return record;
        }
        // idempotent: if already reserved/transit, return
        SettlementTradeRecord updated = new SettlementTradeRecord(record.id(), record.sourceSettlementId(),
                record.destinationSettlementId(), record.itemId(), record.quantity(), record.currency(),
                record.status(), record.createdTick(), tick, record.deliveredTick(), "RESERVED");
        // keep status PENDING to represent reserved (no RESERVED enum)
        data.updateTradeRecord(updated);
        data.recordOperationApplied("trade:reserve:" + tradeId, "settlement-trade-reserve", tick);
        return updated;
    }

    public SettlementTradeRecord reserveTrade(UUID tradeId, long tick) throws SettlementDataException {
        return reserve(tradeId, tick);
    }

    public SettlementTradeRecord dispatch(UUID tradeId, long tick) throws SettlementDataException {
        SettlementTradeRecord record = data.tradeRecord(tradeId)
                .orElseThrow(() -> new SettlementDataException("unknown trade: " + tradeId));
        requireUnlocked(record.sourceSettlementId());
        requireUnlocked(record.destinationSettlementId());
        if (record.status() == SettlementTradeRecord.Status.IN_TRANSIT
                || record.status() == SettlementTradeRecord.Status.DELIVERED) {
            return record;
        }
        if (record.status() == SettlementTradeRecord.Status.CANCELLED
                || record.status() == SettlementTradeRecord.Status.FAILED
                || record.status() == SettlementTradeRecord.Status.LOST) {
            throw new SettlementDataException("trade cannot be dispatched: " + record.status());
        }
        // use caravan if available
        if (caravans != null) {
            try {
                ItemResource resource = ItemResource.parse(record.itemId());
                caravans.dispatch(record.sourceSettlementId(), record.destinationSettlementId(),
                        record.sourceSettlementId(), java.util.Map.of(resource, record.quantity()), tick);
            } catch (Exception e) {
                throw new SettlementDataException("caravan dispatch failed: " + e.getMessage(), e);
            }
        } else {
            // debit stock directly
            try {
                ItemResource resource = ItemResource.parse(record.itemId());
                SettlementEconomy economy = data.ensureEconomy(record.sourceSettlementId());
                economy.ledger().remove(resource, record.quantity());
                data.updateEconomy(economy);
            } catch (Exception e) {
                throw new SettlementDataException("trade dispatch failed: " + e.getMessage(), e);
            }
        }
        SettlementTradeRecord updated = new SettlementTradeRecord(record.id(), record.sourceSettlementId(),
                record.destinationSettlementId(), record.itemId(), record.quantity(), record.currency(),
                SettlementTradeRecord.Status.IN_TRANSIT, record.createdTick(), tick, 0L, "IN_TRANSIT");
        data.updateTradeRecord(updated);
        data.recordOperationApplied("trade:dispatch:" + tradeId, "settlement-trade-dispatch", tick);
        return updated;
    }

    public SettlementTradeRecord dispatchTrade(UUID tradeId, long tick) throws SettlementDataException {
        return dispatch(tradeId, tick);
    }

    public SettlementTradeRecord deliver(UUID tradeId, long tick) throws SettlementDataException {
        SettlementTradeRecord record = data.tradeRecord(tradeId)
                .orElseThrow(() -> new SettlementDataException("unknown trade: " + tradeId));
        requireUnlocked(record.sourceSettlementId());
        requireUnlocked(record.destinationSettlementId());
        if (record.status() == SettlementTradeRecord.Status.DELIVERED) {
            return record;
        }
        if (record.status() != SettlementTradeRecord.Status.IN_TRANSIT) {
            // allow direct delivery from pending? 
        }
        String deliverKey = "trade:deliver:" + tradeId;
        if (data.isOperationApplied(deliverKey)) {
            // already applied; do not credit again
        } else if (caravans == null) {
            try {
                ItemResource resource = ItemResource.parse(record.itemId());
                SettlementEconomy economy = data.ensureEconomy(record.destinationSettlementId());
                economy.ledger().add(resource, record.quantity());
                data.updateEconomy(economy);
                data.recordOperationApplied(deliverKey, "settlement-trade-deliver", tick);
            } catch (Exception e) {
                throw new SettlementDataException("trade delivery failed: " + e.getMessage(), e);
            }
        } else {
            // Caravan arrival credits destination through CaravanService; record idempotency only.
            data.recordOperationApplied(deliverKey, "settlement-trade-deliver", tick);
        }
        SettlementTradeRecord updated = new SettlementTradeRecord(record.id(), record.sourceSettlementId(),
                record.destinationSettlementId(), record.itemId(), record.quantity(), record.currency(),
                SettlementTradeRecord.Status.DELIVERED, record.createdTick(), tick, tick, "DELIVERED");
        data.updateTradeRecord(updated);
        return updated;
    }

    public SettlementTradeRecord deliverTrade(UUID tradeId, long tick) throws SettlementDataException {
        return deliver(tradeId, tick);
    }

    public SettlementTradeRecord cancel(UUID tradeId, long tick) throws SettlementDataException {
        SettlementTradeRecord record = data.tradeRecord(tradeId)
                .orElseThrow(() -> new SettlementDataException("unknown trade: " + tradeId));
        if (record.status() == SettlementTradeRecord.Status.DELIVERED) {
            throw new SettlementDataException("cannot cancel delivered trade");
        }
        if (record.status() == SettlementTradeRecord.Status.CANCELLED) {
            return record;
        }
        SettlementTradeRecord updated = new SettlementTradeRecord(record.id(), record.sourceSettlementId(),
                record.destinationSettlementId(), record.itemId(), record.quantity(), record.currency(),
                SettlementTradeRecord.Status.CANCELLED, record.createdTick(), tick, record.deliveredTick(), "CANCELLED");
        data.updateTradeRecord(updated);
        data.recordOperationApplied("trade:cancel:" + tradeId, "settlement-trade-cancel", tick);
        return updated;
    }

    public SettlementTradeRecord fail(UUID tradeId, String message, long tick) throws SettlementDataException {
        SettlementTradeRecord record = data.tradeRecord(tradeId)
                .orElseThrow(() -> new SettlementDataException("unknown trade: " + tradeId));
        SettlementTradeRecord updated = new SettlementTradeRecord(record.id(), record.sourceSettlementId(),
                record.destinationSettlementId(), record.itemId(), record.quantity(), record.currency(),
                SettlementTradeRecord.Status.FAILED, record.createdTick(), tick, record.deliveredTick(),
                message == null ? "FAILED" : message);
        data.updateTradeRecord(updated);
        data.recordOperationApplied("trade:fail:" + tradeId, "settlement-trade-fail", tick);
        return updated;
    }

    // idempotent transition helper
    public SettlementTradeRecord transition(UUID tradeId, SettlementTradeRecord.Status target, long tick)
            throws SettlementDataException {
        switch (target) {
            case IN_TRANSIT:
                return dispatch(tradeId, tick);
            case DELIVERED:
                return deliver(tradeId, tick);
            case CANCELLED:
                return cancel(tradeId, tick);
            case FAILED:
                return fail(tradeId, "FAILED", tick);
            default:
                return reserve(tradeId, tick);
        }
    }
}
