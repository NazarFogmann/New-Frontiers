// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.settlement.SettlementPopulationService;
import com.newfrontiers.settlement.SettlementService;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LivingSettlementScheduler {
    private static final Logger LOGGER = LoggerFactory.getLogger(LivingSettlementScheduler.class);
    private static final long INTERVAL_TICKS = 200L;

    private static LivingSettlementScheduler current;
    private final SettlementService settlements;
    private final SimulationScheduler scheduler;
    private final LongSupplier clock;
    private boolean active = true;

    private LivingSettlementScheduler(SettlementService settlements, SimulationScheduler scheduler, LongSupplier clock) {
        this.settlements = settlements;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    public static LivingSettlementScheduler start(SettlementService settlements, SimulationScheduler scheduler, LongSupplier clock) {
        LivingSettlementScheduler service = new LivingSettlementScheduler(settlements, scheduler, clock);
        current = service;
        service.schedule(0L);
        return service;
    }

    public static java.util.Optional<LivingSettlementScheduler> current() {
        return java.util.Optional.ofNullable(current);
    }

    public static void clear() {
        if (current != null) {
            current.active = false;
            current = null;
        }
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void schedule(long dueTick) {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(INTERVAL_TICKS, 30, "gen3:living", () -> run(dueTick));
    }

    private void run(long dueTick) {
        if (!active || settlements == null) return;
        long tick = clock == null ? dueTick : Math.max(0L, clock.getAsLong());
        NewFrontiersWorldData data = settlements.worldData();
        if (data == null) return;
        com.newfrontiers.lifecycle.SettlementLiquidationService.current()
                .ifPresent(service -> service.processPending(tick));
        for (UUID settlementId : data.settlements().stream().map(com.newfrontiers.settlement.SettlementRecord::id).toList()) {
            try {
                try { SettlementPopulationService.load(settlements).syncPopulation(settlementId, tick); }
                catch (com.newfrontiers.settlement.SettlementDataException ignored) {}
            } catch (RuntimeException e) {
                LOGGER.debug("Population sync failed for {}: {}", settlementId, e.getMessage());
            }
            try {
                SettlementNeedsService.current().ifPresent(s -> s.computeNeeds(settlementId, tick));
            } catch (RuntimeException e) {
                LOGGER.debug("Needs compute failed for {}: {}", settlementId, e.getMessage());
            }
            try {
                SettlementDemandService.current().ifPresent(s -> s.updateDemand(settlementId, tick));
            } catch (RuntimeException e) {
                LOGGER.debug("Demand update failed for {}: {}", settlementId, e.getMessage());
            }
            try {
                SettlementMarketPriceService.current().ifPresent(s -> s.updatePrices(settlementId, tick));
            } catch (RuntimeException e) {
                LOGGER.debug("Price update failed for {}: {}", settlementId, e.getMessage());
            }
            try {
                SettlementEconomicHealthService.current().ifPresent(s -> s.evaluate(settlementId, tick));
            } catch (RuntimeException e) {
                LOGGER.debug("Health evaluate failed for {}: {}", settlementId, e.getMessage());
            }
        }
        schedule(tick + INTERVAL_TICKS);
    }
}