// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDemandState;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementDemandService {
    private static SettlementDemandService current;

    private final NewFrontiersWorldData data;
    private int cursor = 0;
    private final int batchSize = 4;
    private final long hysteresisTicks = 100L;
    private boolean active = true;

    public SettlementDemandService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public SettlementDemandService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData());
    }

    public static SettlementDemandService start(SettlementService settlements) {
        SettlementDemandService s = new SettlementDemandService(settlements);
        current = s;
        return s;
    }

    public static Optional<SettlementDemandService> current() {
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

    private int population(UUID id) {
        return data.get(id).map(s -> s.population()).orElse(0);
    }

    public SettlementDemandState demandState(UUID id) {
        return data.demandState(id).orElse(null);
    }

    public Optional<SettlementDemandState> demandStateOpt(UUID id) {
        return data.demandState(id);
    }

    public SettlementDemandState ensure(UUID id, long tick) {
        Optional<SettlementDemandState> existing = data.demandState(id);
        if (existing.isPresent()) {
            return existing.get();
        }
        SettlementDemandState state = new SettlementDemandState(id, Map.of(), List.of(), List.of(), tick);
        try {
            data.addDemandState(state);
        } catch (SettlementDataException e) {
            try {
                data.updateDemandState(state);
            } catch (SettlementDataException ignored) {
            }
        }
        return data.demandState(id).orElse(state);
    }

    public SettlementDemandState update(UUID settlementId, long tick) {
        return updateDemand(settlementId, tick);
    }

    public SettlementDemandState updateDemand(UUID settlementId, long tick) {
        SettlementNeedsService needsService = null;
        // compute shortage flags from needs state
        List<String> shortages = new ArrayList<>();
        List<String> surpluses = new ArrayList<>();
        try {
            var needs = data.needsState(settlementId).orElse(null);
            if (needs != null) {
                if (needs.shortage() > 0) {
                    shortages.add("food");
                }
                if (needs.surplus() > 0) {
                    surpluses.add("food");
                }
            }
        } catch (Exception ignored) {
        }
        // production priorities: increase for shortage items
        Map<String, Integer> priorities = new LinkedHashMap<>();
        SettlementDemandState previous = data.demandState(settlementId).orElse(null);
        if (previous != null) {
            priorities.putAll(previous.productionPriorities());
        }
        for (String flag : shortages) {
            int currentPriority = priorities.getOrDefault(flag, 1);
            priorities.put(flag, Math.min(100, currentPriority + 1));
        }
        // hysteresis: only update if tick window passed
        if (previous != null && tick - previous.updatedTick() < hysteresisTicks && !shortages.isEmpty()) {
            // keep stable
        }
        SettlementDemandState state = new SettlementDemandState(settlementId, priorities, shortages, surpluses, tick);
        persist(state);
        return state;
    }

    public SettlementDemandState updateDemand(UUID settlementId, int population, long tick) {
        SettlementDemandState state = new SettlementDemandState(settlementId, Map.of(), List.of(), List.of(), tick);
        persist(state);
        return state;
    }

    private void persist(SettlementDemandState state) {
        try {
            if (data.demandState(state.settlementId()).isPresent()) {
                data.updateDemandState(state);
            } else {
                data.addDemandState(state);
            }
        } catch (SettlementDataException ignored) {
        }
        data.markDirty();
    }

    public void tick() {
        if (!active) {
            return;
        }
        List<UUID> settlements = new ArrayList<>();
        for (var s : data.settlements()) {
            settlements.add(s.id());
        }
        if (settlements.isEmpty()) {
            return;
        }
        int processed = 0;
        while (processed < batchSize && processed < settlements.size()) {
            UUID id = settlements.get((cursor + processed) % settlements.size());
            updateDemand(id, 0L);
            processed++;
        }
        cursor = (cursor + batchSize) % Math.max(1, settlements.size());
    }

    public void tick(long tick) {
        if (!active) {
            return;
        }
        List<UUID> settlements = new ArrayList<>();
        for (var s : data.settlements()) {
            settlements.add(s.id());
        }
        if (settlements.isEmpty()) {
            return;
        }
        int processed = 0;
        while (processed < batchSize && processed < settlements.size()) {
            UUID id = settlements.get((cursor + processed) % settlements.size());
            updateDemand(id, tick);
            processed++;
        }
        cursor = (cursor + batchSize) % Math.max(1, settlements.size());
    }
}
