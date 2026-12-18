// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementEconomicHealthState;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementEconomicHealthService {
    private static SettlementEconomicHealthService current;

    private final NewFrontiersWorldData data;
    private final double hysteresis = 0.05;

    public SettlementEconomicHealthService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public SettlementEconomicHealthService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData());
    }

    public static SettlementEconomicHealthService start(SettlementService settlements) {
        SettlementEconomicHealthService s = new SettlementEconomicHealthService(settlements);
        current = s;
        return s;
    }

    public static Optional<SettlementEconomicHealthService> current() {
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

    public SettlementEconomicHealthState state(UUID id) {
        return data.economicHealthState(id).orElse(null);
    }

    public Optional<SettlementEconomicHealthState> healthState(UUID id) {
        return data.economicHealthState(id);
    }

    public SettlementEconomicHealthState evaluate(UUID settlementId, long tick) {
        return evaluateHealth(settlementId, tick);
    }

    public SettlementEconomicHealthState evaluateHealth(UUID settlementId, long tick) {
        int pop = data.get(settlementId).map(s -> s.population()).orElse(0);
        double score = 1.0;
        List<String> reasons = new ArrayList<>();
        // food reserves
        try {
            var needs = data.needsState(settlementId).orElse(null);
            if (needs != null) {
                if (needs.shortage() > 0) {
                    score -= 0.3;
                    reasons.add("food shortage");
                }
                if (needs.foodDemand() > 0 && needs.shortage() == 0) {
                    score += 0.0; // ok
                }
            } else {
                score -= 0.1;
                reasons.add("no needs state");
            }
        } catch (Exception ignored) {
        }
        // treasury
        try {
            SettlementEconomy economy = data.ensureEconomy(settlementId);
            if (economy.currencyBalance() < 1000L) {
                score -= 0.2;
                reasons.add("low treasury");
            }
        } catch (Exception ignored) {
        }
        score = Math.max(0.0, Math.min(1.0, score));
        // hysteresis: if previous state exists and score within hysteresis, keep previous health state
        SettlementEconomicHealthState previous = data.economicHealthState(settlementId).orElse(null);
        SettlementEconomicHealthState.HealthState healthState = toState(score);
        if (previous != null && Math.abs(previous.score() - score) < hysteresis) {
            healthState = previous.healthState();
        }
        SettlementEconomicHealthState state = new SettlementEconomicHealthState(settlementId, healthState,
                score, tick, reasons);
        persist(state);
        return state;
    }

    private SettlementEconomicHealthState.HealthState toState(double score) {
        if (score >= 0.9) return SettlementEconomicHealthState.HealthState.EXCELLENT;
        if (score >= 0.75) return SettlementEconomicHealthState.HealthState.HEALTHY;
        if (score >= 0.6) return SettlementEconomicHealthState.HealthState.STABLE;
        if (score >= 0.45) return SettlementEconomicHealthState.HealthState.WARNING;
        if (score >= 0.3) return SettlementEconomicHealthState.HealthState.POOR;
        if (score >= 0.15) return SettlementEconomicHealthState.HealthState.CRITICAL;
        return SettlementEconomicHealthState.HealthState.COLLAPSED;
    }

    private void persist(SettlementEconomicHealthState state) {
        try {
            if (data.economicHealthState(state.settlementId()).isPresent()) {
                data.updateEconomicHealthState(state);
            } else {
                data.addEconomicHealthState(state);
            }
        } catch (SettlementDataException ignored) {
        }
        data.markDirty();
    }
}
