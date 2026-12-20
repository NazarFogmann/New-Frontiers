// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.OperationReceipt;
import com.newfrontiers.core.persistence.SettlementNeedsState;
import com.newfrontiers.economy.catalog.CatalogueCategory;
import com.newfrontiers.economy.catalog.ItemCatalogue;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementNeedsService {
    private static SettlementNeedsService current;

    private final NewFrontiersWorldData data;
    private final ItemCatalogue catalogue;

    public SettlementNeedsService(NewFrontiersWorldData data) {
        this(data, null);
    }

    public SettlementNeedsService(NewFrontiersWorldData data, ItemCatalogue catalogue) {
        this.data = Objects.requireNonNull(data, "data");
        this.catalogue = catalogue;
    }

    public SettlementNeedsService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData(), null);
    }

    public SettlementNeedsService(SettlementService settlements, ItemCatalogue catalogue) {
        this(settlements == null ? null : settlements.worldData(), catalogue);
    }

    public static SettlementNeedsService start(SettlementService settlements) {
        SettlementNeedsService s = new SettlementNeedsService(settlements);
        current = s;
        return s;
    }

    public static SettlementNeedsService start(SettlementService settlements, ItemCatalogue catalogue) {
        SettlementNeedsService s = new SettlementNeedsService(settlements, catalogue);
        current = s;
        return s;
    }

    public static Optional<SettlementNeedsService> current() {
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

    public ItemCatalogue catalogue() {
        return catalogue;
    }

    public List<ItemResource> foodItems() {
        List<ItemResource> out = new ArrayList<>();
        if (catalogue == null) {
            return out;
        }
        for (var entry : catalogue.entries()) {
            if (entry.category() == CatalogueCategory.FOOD && entry.isTradeable()) {
                try {
                    out.add(ItemResource.parse(entry.itemId().toString()));
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    public boolean isFood(ItemResource resource) {
        if (resource == null || catalogue == null) {
            return false;
        }
        var entry = catalogue.find(resource.itemId());
        return entry.isPresent() && entry.get().category() == CatalogueCategory.FOOD;
    }

    public boolean isFood(String itemId) {
        if (itemId == null) {
            return false;
        }
        try {
            return isFood(ItemResource.parse(itemId));
        } catch (Exception e) {
            return false;
        }
    }

    private int population(UUID settlementId) {
        return data.get(settlementId).map(SettlementRecord::population).orElse(0);
    }

    public SettlementNeedsState needs(UUID settlementId) {
        return data.needsState(settlementId).orElse(null);
    }

    public Optional<SettlementNeedsState> needsState(UUID settlementId) {
        return data.needsState(settlementId);
    }

    public SettlementNeedsState ensureNeeds(UUID settlementId, long tick) {
        return ensure(settlementId, tick);
    }

    public SettlementNeedsState ensure(UUID settlementId, long tick) {
        Optional<SettlementNeedsState> existing = data.needsState(settlementId);
        if (existing.isPresent()) {
            return existing.get();
        }
        int pop = population(settlementId);
        SettlementNeedsState state = new SettlementNeedsState(settlementId, pop, Math.max(1, pop),
                Math.max(0, pop / 2), (long) Math.max(1, pop) * 2L, 0, 0, tick, tick, tick);
        try {
            data.addNeedsState(state);
        } catch (SettlementDataException e) {
            try {
                data.updateNeedsState(state);
            } catch (SettlementDataException ignored) {
            }
        }
        return data.needsState(settlementId).orElse(state);
    }

    public SettlementNeedsState compute(UUID settlementId, long tick) {
        return computeNeeds(settlementId, tick);
    }

    public SettlementNeedsState computeNeeds(UUID settlementId, long tick) {
        int pop = population(settlementId);
        int foodDemand = Math.max(0, pop);
        int essentialDemand = Math.max(0, pop / 2);
        long reserveTarget = (long) (foodDemand + essentialDemand) * 2L;
        SettlementNeedsState previous = data.needsState(settlementId).orElse(null);
        int shortage = previous == null ? 0 : previous.shortage();
        int surplus = previous == null ? 0 : previous.surplus();
        SettlementNeedsState state = new SettlementNeedsState(settlementId, pop, foodDemand, essentialDemand,
                reserveTarget, shortage, surplus, previous == null ? tick : previous.lastConsumptionTick(),
                tick, tick);
        try {
            persist(state);
        } catch (RuntimeException e) {
            // Needs computation is advisory; do not abort the scheduler tick.
        }
        return state;
    }

    public SettlementNeedsState computeNeeds(UUID settlementId, int population, long reserveTarget, long tick) {
        int pop = Math.max(0, population);
        int foodDemand = Math.max(0, pop);
        int essentialDemand = Math.max(0, pop / 2);
        long rt = Math.max(0L, reserveTarget);
        SettlementNeedsState state = new SettlementNeedsState(settlementId, pop, foodDemand, essentialDemand,
                rt, 0, 0, tick, tick, tick);
        try {
            persist(state);
        } catch (RuntimeException e) {
            // Needs computation is advisory; do not abort the scheduler tick.
        }
        return state;
    }

    private void persist(SettlementNeedsState state) {
        try {
            if (data.needsState(state.settlementId()).isPresent()) {
                data.updateNeedsState(state);
            } else {
                data.addNeedsState(state);
            }
        } catch (SettlementDataException e) {
            throw new RuntimeException("settlement-needs persist failed for " + state.settlementId(), e);
        }
        data.markDirty();
    }

    public SettlementNeedsState updateNeeds(UUID settlementId, SettlementNeedsState state) {
        persist(state);
        return state;
    }

    public SettlementNeedsState updateNeedsState(SettlementNeedsState state) {
        persist(state);
        return state;
    }

    public SettlementNeedsState consume(UUID settlementId, long tick) {
        return consumeFood(settlementId, tick);
    }

    public SettlementNeedsState consumeFood(UUID settlementId, long tick) {
        if (data.isSettlementLiquidating(settlementId)) {
            return needsState(settlementId).orElse(ensure(settlementId, tick));
        }
        String key = "settlement-needs:consume:" + settlementId + ":" + tick;
        if (data.isOperationApplied(key)) {
            return needsState(settlementId).orElse(ensure(settlementId, tick));
        }
        SettlementNeedsState needs = ensure(settlementId, tick);
        int demand = needs.foodDemand();
        SettlementEconomy economy;
        try {
            economy = data.ensureEconomy(settlementId);
        } catch (SettlementDataException e) {
            return needs;
        }
        long removed = 0L;
        for (ItemResource resource : foodItems()) {
            if (removed >= demand) {
                break;
            }
            long balance = economy.ledger().balance(resource);
            if (balance <= 0L) {
                continue;
            }
            long take = Math.min(balance, (long) demand - removed);
            if (take <= 0L) {
                continue;
            }
            try {
                economy.ledger().remove(resource, take);
                removed += take;
            } catch (EconomyDataException e) {
                // Insufficient/unavailable stock for this resource; skip it rather than aborting.
            }
        }
        int shortage = (int) Math.max(0L, (long) demand - removed);
        int surplus = 0;
        SettlementNeedsState updated = new SettlementNeedsState(settlementId, needs.population(), needs.foodDemand(),
                needs.essentialDemand(), needs.reserveTarget(), shortage, surplus, tick, needs.lastDemandTick(),
                tick);
        try {
            data.updateEconomy(economy);
        } catch (SettlementDataException e) {
            throw new RuntimeException("settlement-needs consume: failed to update economy for " + settlementId, e);
        }
        persist(updated);
        try {
            data.recordOperationApplied(key, "settlement-needs-consume", tick);
        } catch (SettlementDataException e) {
            throw new RuntimeException("settlement-needs consume: failed to record operation receipt for " + settlementId, e);
        }
        return updated;
    }

    public boolean isOperationApplied(UUID settlementId, long tick) {
        return data.isOperationApplied("settlement-needs:consume:" + settlementId + ":" + tick);
    }
}
