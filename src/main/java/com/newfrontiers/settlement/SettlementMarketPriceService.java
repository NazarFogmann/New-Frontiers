// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementMarketPriceState;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementMarketPriceService {
    private static SettlementMarketPriceService current;

    private final NewFrontiersWorldData data;
    private final double floor = 0.5;
    private final double ceiling = 3.0;
    private final double maxChangePerCycle = 0.1;

    public SettlementMarketPriceService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public SettlementMarketPriceService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData());
    }

    public static SettlementMarketPriceService start(SettlementService settlements) {
        SettlementMarketPriceService s = new SettlementMarketPriceService(settlements);
        current = s;
        return s;
    }

    public static Optional<SettlementMarketPriceService> current() {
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

    public double floor() {
        return floor;
    }

    public double ceiling() {
        return ceiling;
    }

    public double maxChangePerCycle() {
        return maxChangePerCycle;
    }

    public SettlementMarketPriceState state(UUID id) {
        return data.marketPriceState(id).orElse(null);
    }

    public Optional<SettlementMarketPriceState> priceState(UUID id) {
        return data.marketPriceState(id);
    }

    public double adjustment(UUID settlementId, String itemId) {
        SettlementMarketPriceState st = data.marketPriceState(settlementId).orElse(null);
        if (st == null) {
            return 1.0;
        }
        Double v = st.priceAdjustments().get(itemId);
        return v == null ? 1.0 : v;
    }

    public SettlementMarketPriceState update(UUID settlementId, long tick) {
        return updatePrices(settlementId, tick);
    }

    public SettlementMarketPriceState updatePrices(UUID settlementId, long tick) {
        SettlementMarketPriceState previous = data.marketPriceState(settlementId).orElse(null);
        Map<String, Double> adjustments = new LinkedHashMap<>();
        if (previous != null) {
            adjustments.putAll(previous.priceAdjustments());
        }
        // Example: adjust based on stock? Keep bounded.
        Map<String, Double> bounded = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : adjustments.entrySet()) {
            double newVal = clampChange(e.getValue(), 1.0);
            bounded.put(e.getKey(), Math.max(floor, Math.min(ceiling, newVal)));
        }
        SettlementMarketPriceState state = new SettlementMarketPriceState(settlementId, bounded, tick);
        persist(state);
        return state;
    }

    public SettlementMarketPriceState updatePrices(UUID settlementId, String itemId, double desired, long tick) {
        SettlementMarketPriceState previous = data.marketPriceState(settlementId).orElse(null);
        Map<String, Double> adjustments = new LinkedHashMap<>();
        if (previous != null) {
            adjustments.putAll(previous.priceAdjustments());
        }
        double previousVal = adjustments.getOrDefault(itemId, 1.0);
        double delta = desired - previousVal;
        if (Math.abs(delta) > maxChangePerCycle) {
            delta = Math.signum(delta) * maxChangePerCycle;
        }
        double newVal = previousVal + delta;
        newVal = Math.max(floor, Math.min(ceiling, newVal));
        adjustments.put(itemId, newVal);
        SettlementMarketPriceState state = new SettlementMarketPriceState(settlementId, adjustments, tick);
        persist(state);
        return state;
    }

    private double clampChange(double current, double target) {
        double delta = target - current;
        if (Math.abs(delta) > maxChangePerCycle) {
            delta = Math.signum(delta) * maxChangePerCycle;
        }
        double newVal = current + delta;
        return Math.max(floor, Math.min(ceiling, newVal));
    }

    private void persist(SettlementMarketPriceState state) {
        try {
            if (data.marketPriceState(state.settlementId()).isPresent()) {
                data.updateMarketPriceState(state);
            } else {
                data.addMarketPriceState(state);
            }
        } catch (SettlementDataException ignored) {
        }
        data.markDirty();
    }

    // do not override base valuation: provide helper to apply adjustment to base price
    public double marketPrice(double basePrice, double adjustment) {
        if (basePrice < 0) {
            basePrice = 0;
        }
        double adj = Math.max(floor, Math.min(ceiling, adjustment));
        return basePrice * adj;
    }
}
