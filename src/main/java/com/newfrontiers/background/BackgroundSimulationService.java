// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationMetrics;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.ProductionEngine;
import com.newfrontiers.economy.ProductionRule;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded background simulation of settlements and virtual caravans.
 *
 * <p>One scheduler task per interval advances a round-robin batch of settlements. Each settlement's
 * mode (ACTIVE when its centre chunk is loaded, BACKGROUND otherwise) is observed without loading a
 * chunk. Numeric production and consumption use the existing {@link ProductionRule} /
 * {@link ProductionEngine} over the persisted {@link SettlementEconomy} ledger; the transaction id is
 * derived from (settlement, rule, cycle) so repeated processing is idempotent. Settlements that own a
 * physical farm only run numeric rules while in BACKGROUND, which prevents double counting with
 * physical production. The pass checks a per-pass time budget and carries the remaining settlements
 * to the next pass; caravans advance by server-running ticks only.</p>
 */
public final class BackgroundSimulationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackgroundSimulationService.class);
    public static final String TASK_KEY = "background:pass";
    public static final String CATEGORY = "background";

    private final NewFrontiersWorldData data;
    private final SimulationEventService events;
    private final CaravanService caravans;
    private final SimulationScheduler scheduler;
    private final LongSupplier gameTime;
    private final Predicate<SettlementRecord> activeTest;
    private boolean active = true;
    private int batchLimitOverride = -1;
    private long budgetNanosOverride = -1L;
    private int eventsLimitOverride = -1;

    /** Test/diagnostic overrides; production uses the configuration values. */
    public BackgroundSimulationService configureLimits(int batchSize, int budgetMicros, int eventsPerPass) {
        this.batchLimitOverride = batchSize;
        this.budgetNanosOverride = Math.max(0L, budgetMicros) * 1000L;
        this.eventsLimitOverride = eventsPerPass;
        return this;
    }

    private int limitSettlements(int configured) {
        return batchLimitOverride > 0 ? batchLimitOverride : configured;
    }

    private long limitBudgetNanos(long configured) {
        return budgetNanosOverride >= 0L ? budgetNanosOverride : configured;
    }

    private int limitEvents(int configured) {
        return eventsLimitOverride > 0 ? eventsLimitOverride : configured;
    }

    private int cursor;
    private long lastPassSessionTick = -1L;
    private long passes;
    private long settlementsProcessed;
    private long deferredSettlements;
    private long maxBatchProcessed;
    private long productionApplied;
    private long consumptionApplied;
    private long insufficientInput;
    private long eventsProcessed;
    private long eventsFailed;
    private long eventsDropped;
    private long caravanPasses;
    private long caravanError;
    private long worstPassNanos;

    public BackgroundSimulationService(NewFrontiersWorldData data, SimulationEventService events,
            CaravanService caravans, SimulationScheduler scheduler, LongSupplier gameTime,
            Predicate<SettlementRecord> activeTest) {
        this.data = Objects.requireNonNull(data, "data");
        this.events = Objects.requireNonNull(events, "events");
        this.caravans = Objects.requireNonNull(caravans, "caravans");
        this.scheduler = scheduler;
        this.gameTime = Objects.requireNonNull(gameTime, "gameTime");
        this.activeTest = Objects.requireNonNull(activeTest, "activeTest");
    }

    /** Schedules the repeating background pass. */
    public void start() {
        schedule();
    }

    public void stop() {
        active = false;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        int interval = SimulationConfig.backgroundIntervalTicks();
        scheduler.scheduleUnique(interval, 20, TASK_KEY, CATEGORY, () -> pass());
    }

    private void pass() {
        if (!active) {
            return;
        }
        try {
            long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
            pass(tick);
        } catch (RuntimeException e) {
            LOGGER.error("Background simulation pass failed", e);
        } finally {
            schedule();
        }
    }

    /**
     * Runs one bounded pass. Public so dedicated diagnostic scenarios and unit tests can drive it
     * deterministically with a session tick.
     */
    public void pass(long sessionTick) {
        long started = System.nanoTime();
        long now = gameTime.getAsLong();
        long deltaTicks = lastPassSessionTick < 0L ? 0L : Math.max(0L, sessionTick - lastPassSessionTick);
        lastPassSessionTick = sessionTick;
        List<SettlementRecord> settlements = new ArrayList<>(data.settlements());
        settlements.sort(Comparator.comparing(record -> record.id().toString()));
        int batchLimit = Math.min(limitSettlements(SimulationConfig.settlementsPerPass()),
                settlements.size());
        long budgetNanos = limitBudgetNanos(SimulationConfig.passBudgetMicros() * 1000L);
        int processed = 0;
        int deferred = 0;
        try {
            for (int i = 0; i < batchLimit; i++) {
                if (processed > 0 && System.nanoTime() - started >= budgetNanos) {
                    deferred = batchLimit - i;
                    break;
                }
                int index = (cursor + i) % settlements.size();
                try {
                    processSettlement(settlements.get(index), now);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Background simulation failed for settlement {}",
                            settlements.get(index).id(), e);
                }
                processed++;
            }
            if (!settlements.isEmpty()) {
                cursor = (cursor + processed) % settlements.size();
            }
            eventsProcessed += events.processPending(now,
                    limitEvents(SimulationConfig.eventsPerPass()), this::handleEvent);
            eventsFailed = events.failedCount();
            eventsDropped = Math.max(0, events.pendingCount() - SimulationEventService.MAX_EVENTS);
            try {
                caravans.advance(now, deltaTicks);
                caravanPasses++;
            } catch (SettlementDataException | RuntimeException e) {
                caravanError++;
                LOGGER.warn("Caravan advance reported a recoverable failure: {}", e.getMessage());
            }
        } catch (SettlementDataException e) {
            LOGGER.error("Background simulation event/caravan stage failed", e);
        } finally {
            long elapsed = Math.max(0L, System.nanoTime() - started);
            passes++;
            settlementsProcessed += processed;
            deferredSettlements += deferred;
            if (processed > maxBatchProcessed) {
                maxBatchProcessed = processed;
            }
            if (elapsed > worstPassNanos) {
                worstPassNanos = elapsed;
            }
            SimulationMetrics.recordBackgroundPass(elapsed);
        }
    }

    /** Event handler: events document already-applied idempotent transitions, so handling is a check. */
    private void handleEvent(SimulationEvent event) {
        switch (event.kind()) {
            case "production.applied", "production.insufficient", "threshold.food_low",
                    "mode.changed", "caravan.dispatched", "caravan.arrived", "caravan.cancelled",
                    "caravan.failed" -> {
                // The economic change was applied idempotently by its ledger transaction id before
                // the event was queued; processing only acknowledges and bounds the history.
            }
            default -> throw new IllegalArgumentException("unknown simulation event kind: "
                    + event.kind());
        }
    }

    private void processSettlement(SettlementRecord record, long now) throws SettlementDataException {
        if (data.isSettlementLiquidating(record.id())) {
            return;
        }
        boolean activeNow = activeTest.test(record);
        SettlementSimState state = data.backgroundState(record.id()).orElse(null);
        if (state == null) {
            // First observation: start from now so a new or migrated settlement never catches up.
            SettlementSimState initial = SettlementSimState.initial(record.id(), now)
                    .withMode(activeNow ? SettlementSimState.SimulationMode.ACTIVE
                            : SettlementSimState.SimulationMode.BACKGROUND, now);
            data.putBackgroundState(initial);
            return;
        }
        SettlementSimState.SimulationMode nextMode = activeNow
                ? SettlementSimState.SimulationMode.ACTIVE
                : SettlementSimState.SimulationMode.BACKGROUND;
        if (state.mode() != nextMode) {
            state = state.withMode(nextMode, now);
            events.enqueue("mode.changed", record.id(), nextMode.name(), now, true);
        }

        SettlementEconomy economy = data.ensureEconomy(record.id());
        boolean hasPhysicalFarm = data.farms().stream()
                .anyMatch(farm -> record.id().equals(farm.settlementId()));
        boolean runNumeric = nextMode == SettlementSimState.SimulationMode.BACKGROUND
                || !hasPhysicalFarm;
        long production = 0L;
        long consumption = 0L;
        long insufficient = 0L;
        boolean economyChanged = false;
        if (runNumeric) {
            for (ProductionRule rule : economy.rules()) {
                if (!rule.enabled()) {
                    continue;
                }
                long cycle = now / rule.intervalTicks();
                long lastCycle = state.lastProcessedGameTime() / rule.intervalTicks();
                if (cycle <= lastCycle) {
                    continue;
                }
                UUID txId = UUID.nameUUIDFromBytes(("nf-rule:" + record.id() + ":" + rule.id()
                        + ":" + cycle).getBytes(StandardCharsets.UTF_8));
                try {
                    ProductionEngine.Result result = ProductionEngine.apply(rule, economy.ledger(), txId);
                    if (result == ProductionEngine.Result.APPLIED) {
                        economyChanged = true;
                        if (rule.outputs().isEmpty()) {
                            consumption++;
                        } else {
                            production++;
                        }
                        events.enqueue("production.applied", record.id(), rule.id() + "@" + cycle,
                                now, true);
                    } else if (result == ProductionEngine.Result.INSUFFICIENT_INPUT) {
                        insufficient++;
                        events.enqueue("production.insufficient", record.id(), rule.id() + "@" + cycle,
                                now, true);
                    }
                } catch (EconomyDataException e) {
                    LOGGER.warn("Background rule {} failed for settlement {}: {}", rule.id(),
                            record.id(), e.getMessage());
                }
            }
        }
        if (economyChanged) {
            data.updateEconomy(economy);
        }
        long bread = economy.ledger().balance(ItemResource.parse("minecraft:bread"));
        boolean foodLow = bread <= 0L && record.population() > 0;
        if (foodLow && !state.foodLowLatched()) {
            events.enqueue("threshold.food_low", record.id(), "bread=0", now, true);
        }
        state = state.processed(now, production, consumption, insufficient, foodLow);
        data.putBackgroundState(state);
        productionApplied += production;
        consumptionApplied += consumption;
        insufficientInput += insufficient;
    }

    public Metrics metrics() {
        return new Metrics(passes, settlementsProcessed, deferredSettlements, maxBatchProcessed,
                productionApplied, consumptionApplied, insufficientInput, eventsProcessed,
                events.pendingCount(), events.failedCount(), isEmpty(), caravanPasses, caravanError,
                caravanPassFailures(), worstPassNanos / 1000.0);
    }

    /** Clears rolling workload counters for a fresh measurement window. */
    public void resetMetrics() {
        passes = 0L;
        settlementsProcessed = 0L;
        deferredSettlements = 0L;
        maxBatchProcessed = 0L;
        productionApplied = 0L;
        consumptionApplied = 0L;
        insufficientInput = 0L;
        eventsProcessed = 0L;
        eventsFailed = 0L;
        eventsDropped = 0L;
        caravanPasses = 0L;
        caravanError = 0L;
        worstPassNanos = 0L;
    }

    private boolean isEmpty() {
        return data.settlements().isEmpty();
    }

    private long caravanPassFailures() {
        return data.caravans().stream().filter(caravan -> caravan.status()
                == com.newfrontiers.caravan.CaravanStatus.RECOVERY_REQUIRED).count();
    }

    public record Metrics(long passes, long settlementsProcessed, long deferredSettlements,
            long maxBatchProcessed, long productionApplied, long consumptionApplied,
            long insufficientInput, long eventsProcessed, int eventsPending, int eventsFailed,
            boolean noSettlements, long caravanPasses, long caravanErrors, long caravansInRecovery,
            double worstPassMicros) {
    }
}

