// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.ProductionEngine;
import com.newfrontiers.economy.ProductionRule;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Atomic railway construction funding.
 *
 * <p>Only resources that are real production outputs of the funding settlement, or that already
 * exist in its ledger, can satisfy a cost. The service never invents stock and never allows a
 * negative balance. Reservations are held in the existing {@link StockLedger}; consumption uses
 * {@link StockLedger#consumeReserved(ItemResource, long)} so a payment cannot consume unreserved
 * stock.</p>
 */
public final class RailwayFundingService {
    private final NewFrontiersWorldData data;
    private final RailwayCostModel costModel;

    public RailwayFundingService(NewFrontiersWorldData data, RailwayCostModel costModel) {
        if (data == null || costModel == null) {
            throw new IllegalArgumentException("funding service dependencies are required");
        }
        this.data = data;
        this.costModel = costModel;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public RailwayCostModel costModel() {
        return costModel;
    }

    public Optional<SettlementEconomy> economy(UUID settlementId) {
        return data.economy(settlementId);
    }

    public Set<ItemResource> producibleResources(UUID settlementId) {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy == null) {
            return Set.of();
        }
        Set<ItemResource> outputs = new LinkedHashSet<>();
        for (ProductionRule rule : economy.rules()) {
            if (rule.enabled()) {
                outputs.addAll(rule.outputs().keySet());
            }
        }
        return Set.copyOf(outputs);
    }

    public Map<ItemResource, String> stockSources(UUID settlementId) {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy == null) {
            return Map.of();
        }
        Map<ItemResource, String> sources = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : economy.ledger().balances().entrySet()) {
            if (entry.getValue() > 0L) {
                sources.put(entry.getKey(), "stock");
            }
        }
        return Map.copyOf(sources);
    }

    public Estimate estimate(UUID settlementId, Map<ItemResource, Long> cost) {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy == null) {
            return new Estimate(settlementId, cost, Map.of(), Map.copyOf(cost),
                    costModel.provenance(cost, Set.of(), Map.of()), "unknown settlement economy");
        }
        StockLedger ledger = economy.ledger();
        Map<ItemResource, Long> available = new LinkedHashMap<>();
        Map<ItemResource, Long> missing = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : cost.entrySet()) {
            long availableAmount = ledger.available(entry.getKey());
            available.put(entry.getKey(), availableAmount);
            if (availableAmount < entry.getValue()) {
                missing.put(entry.getKey(), entry.getValue() - availableAmount);
            }
        }
        RailwayCostModel.Provenance provenance = costModel.provenance(cost,
                producibleResources(settlementId), stockSources(settlementId));
        return new Estimate(settlementId, cost, Map.copyOf(available), Map.copyOf(missing),
                provenance, missing.isEmpty() ? "fundable" : "insufficient available resources");
    }

    /**
     * Atomically reserves the full cost. If any resource cannot be reserved, every earlier
     * reservation is released and no record is created.
     */
    public RailwayFundingReservation reserve(UUID projectId, UUID settlementId,
            Map<ItemResource, Long> cost, long tick) throws SettlementDataException, EconomyDataException {
        if (projectId == null || settlementId == null) {
            throw new SettlementDataException("funding requires a project and settlement");
        }
        if (cost == null || cost.isEmpty()) {
            throw new SettlementDataException("funding cost must not be empty");
        }
        SettlementEconomy economy = data.economy(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement economy: " + settlementId));
        if (data.railwayFundingReservations().stream()
                .anyMatch(reservation -> reservation.projectId().equals(projectId)
                        && reservation.status().isOpen())) {
            throw new SettlementDataException("project already has an open railway funding reservation");
        }
        RailwayCostModel.Provenance provenance = costModel.provenance(cost,
                producibleResources(settlementId), stockSources(settlementId));
        if (!provenance.satisfied()) {
            throw new SettlementDataException("railway cost contains resources with no provenance: "
                    + provenance.missing());
        }
        StockLedger ledger = economy.ledger();
        List<ItemResource> reserved = new ArrayList<>();
        try {
            for (Map.Entry<ItemResource, Long> entry : cost.entrySet()) {
                ledger.reserve(entry.getKey(), entry.getValue());
                reserved.add(entry.getKey());
            }
        } catch (EconomyDataException e) {
            for (ItemResource resource : reserved) {
                try {
                    ledger.release(resource, cost.get(resource));
                } catch (EconomyDataException ignored) {
                    // The rollback failure is reported by the original exception; no record exists.
                }
            }
            data.markDirty();
            throw new SettlementDataException("railway funding reservation failed: " + e.getMessage(), e);
        }
        RailwayFundingReservation reservation = new RailwayFundingReservation(UUID.randomUUID(), projectId,
                settlementId, cost, Map.of(), RailwayFundingStatus.RESERVED, tick, tick,
                "reserved " + cost.size() + " resource(s)");
        try {
            data.addRailwayFundingReservation(reservation);
        } catch (SettlementDataException | RuntimeException e) {
            for (ItemResource resource : reserved) {
                try {
                    ledger.release(resource, cost.get(resource));
                } catch (EconomyDataException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            data.markDirty();
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("railway funding record failed: " + e.getMessage(), e);
        }
        return reservation;
    }

    /**
     * Consumes a reservation. The ledger pre-check makes the multi-resource operation atomic in
     * practice; if an unexpected failure occurs, already consumed quantities are restored.
     */
    public RailwayFundingReservation consume(UUID reservationId, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayFundingReservation reservation = data.railwayFundingReservation(reservationId)
                .orElseThrow(() -> new SettlementDataException("unknown railway funding reservation"));
        if (reservation.status() != RailwayFundingStatus.RESERVED) {
            throw new SettlementDataException("railway funding reservation is not open: "
                    + reservation.status());
        }
        SettlementEconomy economy = data.economy(reservation.settlementId())
                .orElseThrow(() -> new SettlementDataException("unknown settlement economy"));
        StockLedger ledger = economy.ledger();
        for (Map.Entry<ItemResource, Long> entry : reservation.reserved().entrySet()) {
            if (ledger.reserved(entry.getKey()) < entry.getValue()
                    || ledger.balance(entry.getKey()) < entry.getValue()) {
                throw new SettlementDataException("reserved stock is no longer available for "
                        + entry.getKey());
            }
        }
        List<ItemResource> consumed = new ArrayList<>();
        RailwayFundingReservation updated = reservation.withConsumed(tick, "consumed for construction");
        try {
            for (Map.Entry<ItemResource, Long> entry : reservation.reserved().entrySet()) {
                ledger.consumeReserved(entry.getKey(), entry.getValue());
                consumed.add(entry.getKey());
            }
            data.updateRailwayFundingReservation(updated);
            return updated;
        } catch (EconomyDataException | SettlementDataException | RuntimeException e) {
            for (ItemResource resource : consumed) {
                long amount = reservation.reserved().get(resource);
                try {
                    ledger.add(resource, amount);
                    ledger.reserve(resource, amount);
                } catch (EconomyDataException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            data.markDirty();
            if (e instanceof EconomyDataException ede) {
                throw ede;
            }
            throw TreasuryExceptionAdapter.asSettlement(e, "railway funding consume failed");
        }
    }

    /** Converts unexpected runtime failures into checked settlement errors. */
    private static final class TreasuryExceptionAdapter {
        static SettlementDataException asSettlement(Throwable error, String context) {
            if (error instanceof SettlementDataException sde) {
                return sde;
            }
            return new SettlementDataException(context + ": " + error.getMessage(), error);
        }
    }

    /** Releases an open reservation. A consumed reservation cannot be released. */
    public RailwayFundingReservation release(UUID reservationId, long tick)
            throws SettlementDataException, EconomyDataException {
        RailwayFundingReservation reservation = data.railwayFundingReservation(reservationId)
                .orElseThrow(() -> new SettlementDataException("unknown railway funding reservation"));
        if (reservation.status() == RailwayFundingStatus.RELEASED) {
            return reservation;
        }
        if (reservation.status() != RailwayFundingStatus.RESERVED) {
            throw new SettlementDataException("railway funding reservation is not open: "
                    + reservation.status());
        }
        SettlementEconomy economy = data.economy(reservation.settlementId())
                .orElseThrow(() -> new SettlementDataException("unknown settlement economy"));
        StockLedger ledger = economy.ledger();
        List<ItemResource> released = new ArrayList<>();
        RailwayFundingReservation updated = reservation.withStatus(RailwayFundingStatus.RELEASED,
                tick, "released without payment");
        try {
            for (Map.Entry<ItemResource, Long> entry : reservation.reserved().entrySet()) {
                ledger.release(entry.getKey(), entry.getValue());
                released.add(entry.getKey());
            }
            data.updateRailwayFundingReservation(updated);
            return updated;
        } catch (EconomyDataException | SettlementDataException | RuntimeException e) {
            for (ItemResource resource : released) {
                try {
                    ledger.reserve(resource, reservation.reserved().get(resource));
                } catch (EconomyDataException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            data.markDirty();
            if (e instanceof EconomyDataException ede) {
                throw ede;
            }
            throw TreasuryExceptionAdapter.asSettlement(e, "railway funding release failed");
        }
    }

    /** Adds a real production rule to the settlement economy. Duplicate ids are rejected. */
    public ProductionRule addProductionRule(UUID settlementId, String ruleId, ItemResource output,
            long amount, int intervalTicks) throws SettlementDataException, EconomyDataException {
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        String normalized = com.newfrontiers.settlement.ContentIds.normalize(ruleId);
        if (economy.rule(normalized).isPresent()) {
            throw new SettlementDataException("production rule already exists: " + normalized);
        }
        if (output == null) {
            throw new SettlementDataException("production output must not be null");
        }
        Map<ItemResource, Long> outputs = Map.of(output, amount);
        ProductionRule rule = new ProductionRule(settlementId, normalized, Map.of(), outputs,
                intervalTicks, true);
        List<ProductionRule> rules = new ArrayList<>(economy.rules());
        rules.add(rule);
        data.updateEconomy(economy.withRules(rules));
        return rule;
    }

    /** Runs one production rule once; this is real production, not fabricated stock. */
    public ProductionEngine.Result produceOnce(UUID settlementId, String ruleId)
            throws SettlementDataException, EconomyDataException {
        SettlementEconomy economy = data.economy(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement economy"));
        ProductionRule rule = economy.rule(ruleId)
                .orElseThrow(() -> new SettlementDataException("unknown production rule: " + ruleId));
        ProductionEngine.Result result = ProductionEngine.apply(rule, economy.ledger(), UUID.randomUUID());
        if (result == ProductionEngine.Result.APPLIED) {
            data.markDirty();
        }
        return result;
    }

    public Optional<RailwayFundingReservation> reservation(UUID id) {
        return data.railwayFundingReservation(id);
    }

    public List<RailwayFundingReservation> reservations() {
        return data.railwayFundingReservations().stream()
                .sorted(Comparator.comparing(RailwayFundingReservation::createdTick)
                        .thenComparing(reservation -> reservation.id().toString()))
                .toList();
    }

    public Optional<RailwayFundingReservation> openReservationForProject(UUID projectId) {
        return data.railwayFundingReservations().stream()
                .filter(reservation -> reservation.projectId().equals(projectId)
                        && reservation.status().isOpen())
                .findFirst();
    }

    /** Economic estimate for a project. */
    public record Estimate(
            UUID settlementId,
            Map<ItemResource, Long> cost,
            Map<ItemResource, Long> available,
            Map<ItemResource, Long> missing,
            RailwayCostModel.Provenance provenance,
            String message) {
        public Estimate {
            cost = cost == null ? Map.of() : Map.copyOf(cost);
            available = available == null ? Map.of() : Map.copyOf(available);
            missing = missing == null ? Map.of() : Map.copyOf(missing);
            message = message == null ? "" : message;
        }

        public boolean fundable() {
            return missing.isEmpty() && provenance.satisfied();
        }
    }
}
