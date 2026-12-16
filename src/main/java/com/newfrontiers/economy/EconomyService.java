// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side economy coordinator.
 *
 * <p>Production rules are scheduled with the existing bounded scheduler. The first run of a rule in
 * a server session is scheduled one interval after startup; no elapsed offline time is converted
 * into production. Each task reschedules itself with a stable key, so repeated initialization
 * cannot create duplicate pending rules.</p>
 */
public final class EconomyService {
    private static final Logger LOGGER = LoggerFactory.getLogger(EconomyService.class);

    private static EconomyService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final SimulationScheduler scheduler;
    private boolean active = true;

    private EconomyService(SettlementService settlements, SimulationScheduler scheduler) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.scheduler = scheduler;
    }

    public static EconomyService start(SettlementService settlements, SimulationScheduler scheduler) {
        EconomyService service = new EconomyService(settlements, scheduler);
        current = service;
        // Phase 9: production rules are executed by BackgroundSimulationService, which owns the
        // bounded, idempotent, no-offline-progress scheduler for both loaded and unloaded settlements.
        LOGGER.info("Economy service ready: {} account(s); production rules run through the background scheduler",
                service.data.economies().size());
        return service;
    }

    public static Optional<EconomyService> current() {
        return Optional.ofNullable(current);
    }

    public void stop() {
        active = false;
        current = null;
    }

    public SettlementEconomy economy(UUID settlementId) throws SettlementDataException {
        return data.ensureEconomy(settlementId);
    }

    public void addStock(UUID settlementId, ItemResource resource, long amount)
            throws SettlementDataException, EconomyDataException {
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        economy.ledger().add(resource, amount);
        data.markDirty();
    }

    public void removeStock(UUID settlementId, ItemResource resource, long amount)
            throws SettlementDataException, EconomyDataException {
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        economy.ledger().remove(resource, amount);
        data.markDirty();
    }

    public Optional<SettlementEconomy> findEconomy(UUID settlementId) {
        return data.economy(settlementId);
    }
}
