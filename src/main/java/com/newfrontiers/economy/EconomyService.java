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
        service.scheduleAllRules();
        LOGGER.info("Economy service ready: {} account(s), {} rule task(s)",
                service.data.economies().size(), scheduler.pendingCount());
        return service;
    }

    public static Optional<EconomyService> current() {
        return Optional.ofNullable(current);
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void scheduleAllRules() {
        for (SettlementEconomy economy : data.economies()) {
            for (ProductionRule rule : economy.rules()) {
                if (rule.enabled()) {
                    scheduleRule(economy.settlementId(), rule.id(), rule.intervalTicks());
                }
            }
        }
    }

    private void scheduleRule(UUID settlementId, String ruleId, int intervalTicks) {
        if (!active) {
            return;
        }
        String key = "economy:" + settlementId + ":" + ruleId;
        scheduler.scheduleUnique(Math.max(1, intervalTicks), 5, key,
                () -> tickRule(settlementId, ruleId, intervalTicks));
    }

    private void tickRule(UUID settlementId, String ruleId, int intervalTicks) {
        if (!active) {
            return;
        }
        try {
            SettlementEconomy economy = data.economy(settlementId).orElse(null);
            if (economy == null) {
                return;
            }
            ProductionRule rule = economy.rule(ruleId).orElse(null);
            if (rule == null || !rule.enabled()) {
                return;
            }
            ProductionEngine.Result result = ProductionEngine.apply(rule, economy.ledger(), UUID.randomUUID());
            if (result == ProductionEngine.Result.APPLIED) {
                data.markDirty();
                LOGGER.debug("Applied production rule {} for settlement {}", ruleId, settlementId);
            } else if (result == ProductionEngine.Result.INSUFFICIENT_INPUT) {
                LOGGER.debug("Rule {} skipped for settlement {}: insufficient input", ruleId, settlementId);
            }
        } catch (EconomyDataException | RuntimeException e) {
            LOGGER.error("Production rule {} failed for settlement {}", ruleId, settlementId, e);
        } finally {
            scheduleRule(settlementId, ruleId, intervalTicks);
        }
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
