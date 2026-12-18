// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletTransaction;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoritative settlement lifecycle, extinction detection, territory release and exact-once
 * conquest transfer. All decisions are derived from persisted NpcRecords/WorldData; loaded entity
 * absence never means death.
 */
public final class SettlementLifecycleService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettlementLifecycleService.class);
    public static final String TASK_KEY = "lifecycle:reconcile";
    private static SettlementLifecycleService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private final Set<UUID> pendingSettlements = new LinkedHashSet<>();
    private final java.util.Map<UUID, DestructionCauseHint> causeHints = new java.util.HashMap<>();

    private record DestructionCauseHint(DestructionCause cause, String attackerFactionId) {
    }
    private UUID settlementCursor;
    private UUID transactionCursor;
    private boolean active = true;

    public SettlementLifecycleService(NewFrontiersWorldData data, MinecraftServer server,
                                      SimulationScheduler scheduler) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
    }

    public static SettlementLifecycleService start(SettlementService settlements, MinecraftServer server,
                                                   SimulationScheduler scheduler) {
        SettlementLifecycleService service = new SettlementLifecycleService(
                settlements.worldData(), server, scheduler);
        current = service;
        if (server != null && scheduler != null) service.schedule();
        LOGGER.info("Settlement lifecycle service ready: {} lifecycle record(s)",
                service.data.lifecycles().size());
        return service;
    }

    public static Optional<SettlementLifecycleService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(20, 24, TASK_KEY, "lifecycle", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            reconcileAll(24, 12);
        } catch (RuntimeException e) {
            LOGGER.error("Lifecycle reconciliation pass failed", e);
        } finally {
            schedule();
        }
    }

    public void requestReconcile(UUID settlementId) {
        if (settlementId == null) return;
        synchronized (pendingSettlements) {
            if (pendingSettlements.size() < 256) pendingSettlements.add(settlementId);
        }
    }

    public long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public record ReconcileResult(UUID settlementId, SettlementLifecycleState state, int living,
                                  int dead, int unresolved, UUID transactionId, String message) {
    }

    public int reconcileAll(int maxSettlements, int maxTransactions) {
        List<UUID> pending;
        synchronized (pendingSettlements) {
            pending = new ArrayList<>(pendingSettlements);
        }
        int processed = 0;
        int budget = Math.max(1, maxSettlements);
        java.util.TreeSet<UUID> candidateSet =
                new java.util.TreeSet<>(Comparator.comparing((UUID id) -> id.toString()));
        for (SettlementRecord settlement : data.settlements()) candidateSet.add(settlement.id());
        for (UUID id : pending) {
            if (data.get(id).isPresent()) candidateSet.add(id);
        }
        List<UUID> sorted = new ArrayList<>(candidateSet);
        if (!sorted.isEmpty()) {
            int start = nextIndex(sorted, settlementCursor);
            int limit = Math.min(sorted.size(), budget);
            for (int offset = 0; offset < limit; offset++) {
                UUID id = sorted.get((start + offset) % sorted.size());
                settlementCursor = id;
                try {
                    reconcile(id);
                    processed++;
                    synchronized (pendingSettlements) {
                        pendingSettlements.remove(id);
                    }
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.warn("Lifecycle reconcile failed for {}: {}", id, e.getMessage());
                }
            }
        }
        processPendingTransactions(maxTransactions);
        return processed;
    }

    private static int nextIndex(List<UUID> sorted, UUID cursor) {
        if (cursor == null) return 0;
        String key = cursor.toString();
        int low = 0;
        int high = sorted.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (sorted.get(mid).toString().compareTo(key) <= 0) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low >= sorted.size() ? 0 : low;
    }

    private static boolean isResident(NpcRecord npc) {
        return !NewFrontiersWorldData.TEMPORARY_ESCORT_PROFESSION.equals(npc.professionId());
    }

    public ReconcileResult reconcile(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        long tick = now();
        SettlementLifecycleRecord existingLifecycle = data.lifecycle(settlementId).orElse(null);
        if (existingLifecycle == null
                && data.isOperationApplied(NewFrontiersWorldData.LIFECYCLE_QUARANTINE_PREFIX + settlementId)) {
            int living = lifeCount(settlementId, true);
            int dead = lifeCount(settlementId, false);
            String message = "extinction blocked: quarantined/corrupt lifecycle record preserved";
            LOGGER.warn("Settlement {} reconcile blocked: corrupt lifecycle record is quarantined and "
                    + "preserved (marker {}); refusing to create or overwrite an ACTIVE lifecycle",
                    settlementId, NewFrontiersWorldData.LIFECYCLE_QUARANTINE_PREFIX + settlementId);
            return new ReconcileResult(settlementId, SettlementLifecycleState.ACTIVE, living, dead, 1,
                    null, message);
        }
        SettlementLifecycleRecord lifecycle = existingLifecycle == null
                ? SettlementLifecycleRecord.initial(settlementId, tick) : existingLifecycle;
        if (lifecycle.state() == SettlementLifecycleState.DESTROYED) {
            if (data.destructionHistory(settlementId).isEmpty()) {
                ensureHistoryForDestroyed(settlement, lifecycle, tick);
            }
            if (data.liquidationRecord(settlementId).isEmpty()) {
                SettlementLiquidationService.ensureLegacyRequested(data, settlementId, tick,
                        "migrated destroyed settlement without liquidation metadata");
            }
            SettlementLiquidationService.current().ifPresent(service -> service.liquidate(settlementId, tick));
            return new ReconcileResult(settlementId, lifecycle.state(), lifeCount(settlementId, true),
                    lifeCount(settlementId, false), 0, lifecycle.destructionTransactionId(), lifecycle.message());
        }
        int living = lifeCount(settlementId, true);
        int dead = lifeCount(settlementId, false);
        int totalIdentities = living + dead;
        int quarantined = data.hasQuarantinedNpcForSettlement(settlementId) ? 1 : 0;
        int unresolved = quarantined;
        if (totalIdentities == 0 && settlement.population() > 0) unresolved += 1;
        if (totalIdentities == 0 && settlement.population() == 0) unresolved += 1;
        if (totalIdentities > 0 && settlement.population() != living) {
            // Persisted identities are authoritative; keep the aggregate field aligned.
            data.update(new SettlementRecord(settlement.id(), settlement.name(), settlement.cultureId(),
                    settlement.factionId(), settlement.dimension(), settlement.center(), settlement.stage(),
                    living, settlement.foundedTick()));
            settlement = data.get(settlementId).orElse(settlement);
        }
        if (unresolved > 0) {
            SettlementLifecycleRecord updated = lifecycle.withCounts(living, dead, unresolved, tick)
                    .withState(SettlementLifecycleState.ACTIVE, lifecycle.destructionTransactionId(),
                            "extinction blocked: unresolved/quarantined population records=" + unresolved, tick);
            data.putLifecycle(updated);
            return new ReconcileResult(settlementId, updated.state(), living, dead, unresolved, null,
                    updated.message());
        }
        if (living > 0) {
            SettlementLifecycleState next = lifecycle.state() == SettlementLifecycleState.UNDER_ATTACK
                    ? SettlementLifecycleState.UNDER_ATTACK : SettlementLifecycleState.ACTIVE;
            SettlementLifecycleRecord updated = lifecycle.withCounts(living, dead, 0, tick)
                    .withState(next, lifecycle.destructionTransactionId(),
                            "active settlement: authoritative living population=" + living, tick);
            data.putLifecycle(updated);
            return new ReconcileResult(settlementId, updated.state(), living, dead, 0, null, updated.message());
        }
        // living == 0, at least one durable identity existed, no unresolved records.
        if (totalIdentities == 0) {
            SettlementLifecycleRecord updated = lifecycle.withCounts(0, 0, 1, tick)
                    .withState(SettlementLifecycleState.ACTIVE, null,
                            "extinction blocked: no durable population identities established", tick);
            data.putLifecycle(updated);
            return new ReconcileResult(settlementId, updated.state(), 0, 0, 1, null, updated.message());
        }
        Optional<DestructionTransaction> existing = data.nonTerminalDestructionFor(settlementId);
        if (existing.isPresent()) {
            return new ReconcileResult(settlementId, lifecycle.state(), 0, dead, 0,
                    existing.get().id(), "pending destruction transaction " + existing.get().id());
        }
        if (data.destructionHistory(settlementId).isPresent()) {
            SettlementLifecycleRecord updated = lifecycle.withCounts(0, dead, 0, tick)
                    .withState(SettlementLifecycleState.DESTROYED, lifecycle.destructionTransactionId(),
                            "already destroyed; duplicate extinction ignored", tick);
            data.putLifecycle(updated);
            return new ReconcileResult(settlementId, updated.state(), 0, dead, 0,
                    updated.destructionTransactionId(), updated.message());
        }
        DestructionCauseHint causeHint = resolveDestructionCause(settlement);
        SettlementLiquidationRecord liquidationRecord =
                SettlementLiquidationService.ensureRequested(data, settlementId, tick, "settlement extinction",
                        causeHint.cause(), causeHint.attackerFactionId());
        if (liquidationRecord == null) {
            return new ReconcileResult(settlementId, lifecycle.state(), 0, dead, 1, null,
                    "destruction deferred: liquidation snapshot could not be persisted");
        }
        DestructionTransaction transaction = createTransaction(settlement, tick);
        data.putDestructionTransaction(transaction);
        SettlementLifecycleRecord updated = lifecycle.withCounts(0, dead, 0, tick)
                .withState(SettlementLifecycleState.UNDER_ATTACK, transaction.id(),
                        "authoritative extinction established; transaction " + transaction.id() + " ELIGIBLE", tick);
        data.putLifecycle(updated);
        return new ReconcileResult(settlementId, updated.state(), 0, dead, 0, transaction.id(),
                updated.message());
    }

    private int lifeCount(UUID settlementId, boolean alive) {
        int count = 0;
        for (NpcRecord npc : data.npcsForSettlement(settlementId)) {
            if (!isResident(npc)) continue;
            if (npc.isAlive() == alive) count++;
        }
        return count;
    }

    private void ensureHistoryForDestroyed(SettlementRecord settlement, SettlementLifecycleRecord lifecycle,
                                           long tick) throws SettlementDataException {
        DestructionTransaction tx = lifecycle.destructionTransactionId() == null ? null
                : data.destructionTransaction(lifecycle.destructionTransactionId()).orElse(null);
        if (tx == null) return;
        SettlementDestructionHistory history = new SettlementDestructionHistory(settlement.id(), settlement.name(),
                settlement.cultureId(), settlement.blocId(), settlement.dimension().location().toString(),
                settlement.center(), settlement.population(), 0, tx.attackerPlayerId(), tx.attackerFactionId(),
                tx.recipientKind(), tx.recipientKey(), tx.amount(), tx.id(), tick,
                "recovered durable destruction history from transaction " + tx.id());
        data.putDestructionHistory(history);
    }

    private DestructionCauseHint resolveDestructionCause(SettlementRecord settlement) {
        DestructionCauseHint hint = causeHints.get(settlement.id());
        if (hint != null) {
            return hint;
        }
        Set<String> hostileFactions = new LinkedHashSet<>();
        for (AttackContribution contribution : data.attackContributionsForSettlement(settlement.id())) {
            String faction = contribution.factionId() == null ? "" : contribution.factionId().trim();
            if (!faction.isBlank() && !faction.equals(settlement.factionId())) {
                hostileFactions.add(faction);
            }
        }
        if (hostileFactions.size() == 1) {
            return new DestructionCauseHint(DestructionCause.HOSTILE_FACTION, hostileFactions.iterator().next());
        }
        return new DestructionCauseHint(DestructionCause.POPULATION_EXTINCTION, "");
    }

    private DestructionTransaction createTransaction(SettlementRecord settlement, long tick) {
        Attribution attribution = resolveAttribution(settlement);
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:destruction:" + settlement.id())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new DestructionTransaction(txId, settlement.id(), DestructionState.ELIGIBLE,
                attribution.playerId(), attribution.factionId(), attribution.kind(), attribution.key(), 0L,
                DestructionTransaction.CURRENCY_DOMAIN, tick, tick, "destruction:" + settlement.id(),
                "authoritative living population zero", "extinction eligible; transaction created", "", 0);
    }

    private record Attribution(UUID playerId, String factionId, DestructionRecipientKind kind, String key) {
    }

    private Attribution resolveAttribution(SettlementRecord settlement) {
        DestructionCauseHint explicitHint = causeHints.get(settlement.id());
        if (explicitHint != null && explicitHint.cause() == DestructionCause.HOSTILE_FACTION
                && !explicitHint.attackerFactionId().isBlank()) {
            String attackerFaction = explicitHint.attackerFactionId();
            return new Attribution(null, attackerFaction, DestructionRecipientKind.FACTION_ESTATE,
                    "faction:" + attackerFaction);
        }
        List<AttackContribution> contributions = data.attackContributionsForSettlement(settlement.id());
        Set<UUID> players = new LinkedHashSet<>();
        Set<String> factions = new LinkedHashSet<>();
        UUID playerFactionOwner = null;
        for (AttackContribution contribution : contributions) {
            if (contribution.playerId() != null) {
                players.add(contribution.playerId());
                if (!contribution.factionId().isBlank()) playerFactionOwner = contribution.playerId();
            }
            if (!contribution.factionId().isBlank()) factions.add(contribution.factionId());
        }
        if (players.size() == 1) {
            UUID player = players.iterator().next();
            String faction = "";
            for (AttackContribution contribution : contributions) {
                if (player.equals(contribution.playerId()) && !contribution.factionId().isBlank()) {
                    faction = contribution.factionId();
                    break;
                }
            }
            if (faction.isBlank()) faction = FactionCombatRuntime.blocOfPlayerAssetOwner(player);
            return new Attribution(player, faction, DestructionRecipientKind.PLAYER, "player:" + player);
        }
        if (players.size() > 1 && factions.size() == 1) {
            String faction = factions.iterator().next();
            return new Attribution(null, faction, DestructionRecipientKind.FACTION_ESTATE, "faction:" + faction);
        }
        if (players.isEmpty() && factions.size() == 1) {
            String faction = factions.iterator().next();
            return new Attribution(null, faction, DestructionRecipientKind.FACTION_ESTATE, "faction:" + faction);
        }
        return new Attribution(null, "", DestructionRecipientKind.NEUTRAL_ESTATE,
                "neutral:unattributed");
    }

    /** Records a verified lethal attacker event for deterministic attribution at extinction. */
    public void recordAttack(NpcRecord victim, DamageSource source) {
        if (victim == null || source == null || data == null) return;
        UUID playerId = null;
        String factionId = "";
        Entity attacker = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (attacker instanceof Player player) {
            playerId = player.getUUID();
            factionId = FactionCombatRuntime.blocOfPlayerAssetOwner(playerId);
        } else if (direct instanceof Player player) {
            playerId = player.getUUID();
            factionId = FactionCombatRuntime.blocOfPlayerAssetOwner(playerId);
        } else if (attacker instanceof com.newfrontiers.npc.NpcEntity npc && npc.getNpcId() != null) {
            NpcRecord attackerRecord = data.npc(npc.getNpcId()).orElse(null);
            if (attackerRecord != null && !attackerRecord.settlementId().equals(victim.settlementId())) {
                factionId = attackerRecord.blocId();
            }
        }
        if (playerId == null && factionId.isBlank()) return;
        try {
            data.addAttackContribution(new AttackContribution(victim.settlementId(), victim.id(), playerId,
                    factionId, source.getMsgId(), now()));
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not record attack attribution: {}", e.getMessage());
        }
        markUnderAttack(victim.settlementId(), now());
    }

    public void markUnderAttack(UUID settlementId, long tick) {
        if (settlementId == null) return;
        try {
            SettlementLifecycleRecord lifecycle = data.lifecycle(settlementId).orElse(null);
            if (lifecycle == null || !lifecycle.state().isActive()) return;
            if (lifecycle.state() != SettlementLifecycleState.UNDER_ATTACK || tick - lifecycle.lastTransitionTick() > 40L) {
                data.putLifecycle(lifecycle.withState(SettlementLifecycleState.UNDER_ATTACK,
                        lifecycle.destructionTransactionId(), "under hostile attack observed", tick));
            }
        } catch (SettlementDataException e) {
            LOGGER.debug("Could not mark settlement under attack: {}", e.getMessage());
        }
    }

    public List<DestructionTransaction> pendingTransactions() {
        return data.destructionTransactions().stream()
                .filter(tx -> !tx.state().terminal())
                .sorted(Comparator.comparing((DestructionTransaction tx) -> tx.id().toString()))
                .toList();
    }

    public int processPendingTransactions(int maxTransactions) {
        List<UUID> pending = new ArrayList<>();
        for (DestructionTransaction transaction : data.destructionTransactions()) {
            if (!transaction.state().terminal()) pending.add(transaction.id());
        }
        pending.sort(Comparator.comparing((UUID id) -> id.toString()));
        int processed = 0;
        if (!pending.isEmpty()) {
            int start = nextIndex(pending, transactionCursor);
            int limit = Math.min(pending.size(), Math.max(1, maxTransactions));
            for (int offset = 0; offset < limit; offset++) {
                UUID id = pending.get((start + offset) % pending.size());
                transactionCursor = id;
                try {
                    advanceTransaction(id, 8);
                    processed++;
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Destruction transaction {} failed: {}", id, e.getMessage());
                }
            }
        }
        return processed;
    }

    public int advanceTransaction(UUID transactionId, int maxSteps) throws SettlementDataException {
        DestructionTransaction tx = data.destructionTransaction(transactionId)
                .orElseThrow(() -> new SettlementDataException("unknown destruction transaction: " + transactionId));
        int steps = 0;
        while (!tx.state().terminal() && steps < Math.max(1, maxSteps)) {
            if (!tx.pauseAfterState().isBlank() && tx.pauseAfterState().equals(tx.state().name())) {
                break;
            }
            long tick = now();
            DestructionTransaction next = switch (tx.state()) {
                case ELIGIBLE -> prepare(tx, tick);
                case PREPARED -> finalizeSettlement(tx, tick);
                case SETTLEMENT_FINALIZED -> releaseTerritory(tx, tick);
                case TERRITORY_RELEASED -> transferBalance(tx, tick);
                case BALANCE_TRANSFERRED -> complete(tx, tick);
                case COMPLETED -> tx;
            };
            if (next.equals(tx)) break;
            data.updateDestructionTransaction(next);
            tx = next;
            steps++;
        }
        return steps;
    }

    private DestructionTransaction prepare(DestructionTransaction tx, long tick) throws SettlementDataException {
        SettlementRecord settlement = data.get(tx.settlementId())
                .orElseThrow(() -> new SettlementDataException("settlement disappeared during destruction: "
                        + tx.settlementId()));
        if (data.isSettlementDestroyed(settlement.id())) {
            return tx.withState(DestructionState.PREPARED, tick, "already finalized; continuing idempotently");
        }
        int living = lifeCount(settlement.id(), true);
        int total = living + lifeCount(settlement.id(), false);
        int unresolved = data.hasQuarantinedNpcForSettlement(settlement.id()) ? 1 : 0;
        if (living != 0 || total == 0 || unresolved > 0 || settlement.population() != 0) {
            return tx.withState(tx.state(), tick, "not eligible: living=" + living + " identities=" + total
                    + " unresolved=" + unresolved + " aggregatePopulation=" + settlement.population());
        }
        return tx.withState(DestructionState.PREPARED, tick, "population extinction verified");
    }

    private DestructionTransaction finalizeSettlement(DestructionTransaction tx, long tick)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(tx.settlementId()).orElseThrow();
        if (data.isSettlementDestroyed(settlement.id())) {
            return tx.withState(DestructionState.SETTLEMENT_FINALIZED, tick, "settlement already finalized");
        }
        int living = lifeCount(settlement.id(), true);
        int total = living + lifeCount(settlement.id(), false);
        if (living != 0 || total == 0 || data.hasQuarantinedNpcForSettlement(settlement.id())
                || settlement.population() != 0) {
            return tx.withState(DestructionState.PREPARED, tick,
                    "finalization blocked: extinction not conclusively established");
        }
        int cancelled = 0;
        for (RailwayTariffReservation reservation : new ArrayList<>(data.railwayTariffReservations())) {
            if (!reservation.status().isOpen()) continue;
            if (!settlement.id().equals(reservation.payerSettlementId())
                    && !settlement.id().equals(reservation.payeeSettlementId())) continue;
            data.updateRailwayTariffReservation(reservation.released(tick,
                    "settlement " + settlement.id() + " destroyed; open tariff reservation released"));
            cancelled++;
        }
        SettlementEconomy economy = data.ensureEconomy(settlement.id());
        long amount = economy.currencyBalance();
        SettlementLifecycleRecord lifecycle = data.lifecycle(settlement.id())
                .orElseGet(() -> SettlementLifecycleRecord.initial(settlement.id(), tick));
        data.putLifecycle(lifecycle.withCounts(0, lifeCount(settlement.id(), false), 0, tick)
                .withState(SettlementLifecycleState.DESTROYED, tx.id(),
                        "settlement finalized destroyed by transaction " + tx.id(), tick));
        SettlementDestructionHistory history = new SettlementDestructionHistory(settlement.id(), settlement.name(),
                settlement.cultureId(), settlement.blocId(), settlement.dimension().location().toString(),
                settlement.center(), settlement.population(), 0, tx.attackerPlayerId(), tx.attackerFactionId(),
                tx.recipientKind(), tx.recipientKey(), amount, tx.id(), tick,
                "settlement finalized; awaiting territory release and exact-once transfer");
        data.putDestructionHistory(history);
        // Population aggregate was already zeroed by authoritative death/listener sync; keep it zero.
        if (settlement.population() != 0) {
            data.update(new SettlementRecord(settlement.id(), settlement.name(), settlement.cultureId(),
                    settlement.factionId(), settlement.dimension(), settlement.center(), settlement.stage(),
                    0, settlement.foundedTick()));
        }
        DestructionTransaction updated = tx.withReservationsCancelled(cancelled, tick)
                .withAmount(amount, tick)
                .withState(DestructionState.SETTLEMENT_FINALIZED, tick,
                        "settlement finalized; transferable balance=" + amount
                                + "; tariff reservations released=" + cancelled);
        return updated;
    }

    private DestructionTransaction releaseTerritory(DestructionTransaction tx, long tick)
            throws SettlementDataException {
        int released = data.releaseSettlementTerritory(tx.settlementId());
        return tx.withState(DestructionState.TERRITORY_RELEASED, tick,
                "territory/protection claims released: removed=" + released + " records");
    }

    private DestructionTransaction transferBalance(DestructionTransaction tx, long tick)
            throws SettlementDataException {
        long amount = tx.amount();
        if (amount <= 0L) {
            return tx.withState(DestructionState.BALANCE_TRANSFERRED, tick,
                    "zero eligible balance transferred; no currency movement needed");
        }
        String debitRef = "destruction:" + tx.id() + ":debit";
        String creditRef = "destruction:" + tx.id() + ":credit";
        String debitKey = "currency:" + tx.settlementId() + ":" + debitRef;
        SettlementEconomy economy = data.ensureEconomy(tx.settlementId());
        boolean debited = data.isOperationApplied(debitKey);
        if (!debited) {
            debited = hasCurrencyReference(economy, debitRef);
            if (debited) {
                // Legacy save: the journal already proves the debit applied; backfill receipt.
                data.recordOperationApplied(debitKey, "currency", tick);
            } else {
                if (economy.currencyBalance() != amount) {
                    amount = economy.currencyBalance();
                    tx = tx.withAmount(amount, tick);
                    data.updateDestructionTransaction(tx);
                    Optional<SettlementDestructionHistory> history = data.destructionHistory(tx.settlementId());
                    if (history.isPresent()) {
                        data.putDestructionHistory(history.get().withTransfer(amount,
                                "balance re-evaluated at transfer time; exact remaining balance", tick));
                    }
                }
                if (amount > 0L) {
                    long after;
                    try {
                        after = Math.subtractExact(economy.currencyBalance(), amount);
                    } catch (ArithmeticException e) {
                        throw new SettlementDataException("conquest debit overflow", e);
                    }
                    if (after < 0L) throw new SettlementDataException("conquest debit would make balance negative");
                    SettlementEconomy debitedEconomy = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                            tx.settlementId(), -amount, "conquest destruction debit " + tx.id(), debitRef, tick,
                            after));
                    data.updateEconomyDuringLiquidation(debitedEconomy);
                    data.recordOperationApplied(debitKey, "currency", tick);
                    economy = debitedEconomy;
                }
            }
        }
        if (tx.amount() == 0L) {
            return tx.withState(DestructionState.BALANCE_TRANSFERRED, tick, "zero balance after re-evaluation");
        }
        if (tx.recipientKind() == DestructionRecipientKind.PLAYER) {
            UUID playerId = tx.attackerPlayerId();
            if (playerId == null) throw new SettlementDataException("player recipient missing attacker UUID");
            PlayerWallet wallet = data.playerWallet(playerId).orElseGet(() -> PlayerWallet.empty(playerId));
            String walletKey = "wallet:" + playerId + ":" + creditRef;
            boolean credited = data.isOperationApplied(walletKey);
            if (!credited) {
                credited = wallet.hasReference(creditRef);
                if (credited) {
                    data.recordOperationApplied(walletKey, "wallet", tick);
                } else {
                    long next;
                    try {
                        next = Math.addExact(wallet.balance(), tx.amount());
                    } catch (ArithmeticException e) {
                        throw new SettlementDataException("player wallet credit overflow", e);
                    }
                    PlayerWallet updated = wallet.withTransaction(new WalletTransaction(UUID.randomUUID(), playerId,
                            tx.amount(), "conquest settlement " + tx.settlementId(), creditRef, tick, next));
                    if (data.playerWallet(playerId).isEmpty()) data.ensurePlayerWallet(playerId);
                    data.updatePlayerWallet(updated);
                    data.recordOperationApplied(walletKey, "wallet", tick);
                }
            }
        } else {
            String key = tx.recipientKey();
            ConquestEstateAccount account = data.conquestEstate(key)
                    .orElseGet(() -> ConquestEstateAccount.empty(key));
            String estateKey = "estate:" + key + ":" + creditRef;
            boolean credited = data.isOperationApplied(estateKey);
            if (!credited) {
                credited = account.hasReference(creditRef);
                if (credited) {
                    data.recordOperationApplied(estateKey, "estate", tick);
                } else {
                    long next;
                    try {
                        next = Math.addExact(account.balance(), tx.amount());
                    } catch (ArithmeticException e) {
                        throw new SettlementDataException("estate balance credit overflow", e);
                    }
                    ConquestEstateAccount updated = account.withTransaction(new EstateTransaction(UUID.randomUUID(),
                            key, tx.amount(), "conquest settlement " + tx.settlementId(), creditRef, tick, next));
                    data.putConquestEstate(updated);
                    data.recordOperationApplied(estateKey, "estate", tick);
                }
            }
        }
        Optional<SettlementDestructionHistory> history = data.destructionHistory(tx.settlementId());
        if (history.isPresent()) {
            data.putDestructionHistory(history.get().withTransfer(tx.amount(),
                    "exact-once conquest transfer completed to " + tx.recipientKey(), tick));
        }
        return tx.withState(DestructionState.BALANCE_TRANSFERRED, tick,
                "balance " + tx.amount() + " transferred exact-once to " + tx.recipientKind()
                        + " key=" + tx.recipientKey());
    }

    private DestructionTransaction complete(DestructionTransaction tx, long tick) throws SettlementDataException {
        Optional<SettlementDestructionHistory> history = data.destructionHistory(tx.settlementId());
        if (history.isPresent()) {
            data.putDestructionHistory(history.get().withTransfer(history.get().transferredAmount(),
                    "destruction transaction completed; historical settlement archived", tick));
        }
        return tx.withState(DestructionState.COMPLETED, tick, "destruction transaction completed");
    }

    public long totalCurrencySupply() {
        return com.newfrontiers.economy.MonetaryReport.from(data).totalSupply();
    }

    public void setPauseAfter(UUID transactionId, String stateName) throws SettlementDataException {
        DestructionTransaction tx = data.destructionTransaction(transactionId)
                .orElseThrow(() -> new SettlementDataException("unknown destruction transaction: " + transactionId));
        if (stateName != null && !stateName.isBlank()) DestructionState.require(stateName);
        data.updateDestructionTransaction(tx.withPauseAfter(stateName, now()));
    }

    /** Explicit admin operation: marks every durable living record DEAD, then uses normal transaction. */
    public int forceExtinguish(UUID settlementId, UUID adminAttackerPlayerId, String factionId)
            throws SettlementDataException {
        return forceExtinguish(settlementId, adminAttackerPlayerId, factionId, "");
    }

    /**
     * Explicit administrative entry point with an explicit cause/attacker faction for runtime
     * diagnostics and deterministic destruction scenarios. Validates cause/faction combinations
     * through the liquidation journal.
     */
    public int forceDestroy(UUID settlementId, DestructionCause cause, String attackerFactionId,
                            String pauseAfterState) throws SettlementDataException {
        if (cause == null || cause == DestructionCause.UNRECORDED_LEGACY) {
            throw new SettlementDataException("destruction cause is required");
        }
        SettlementRecord settlement = data.get(settlementId).orElseThrow();
        String owner = settlement.factionId() == null ? "" : settlement.factionId().trim();
        String attacker = normalizeFactionOrThrow(attackerFactionId);
        if (cause == DestructionCause.HOSTILE_FACTION) {
            if (attacker.isBlank() || attacker.equals(owner)) {
                throw new SettlementDataException("hostile destruction requires an attacking faction distinct from owner");
            }
        } else if (!attacker.isBlank()) {
            throw new SettlementDataException("non-hostile destruction must not specify attacker faction");
        }
        causeHints.put(settlementId, new DestructionCauseHint(cause, attacker));
        try {
            return forceExtinguishInternal(settlementId, null, attacker, pauseAfterState);
        } finally {
            causeHints.remove(settlementId);
        }
    }

    public int forceExtinguish(UUID settlementId, UUID adminAttackerPlayerId, String factionId,
                               String pauseAfterState) throws SettlementDataException {
        SettlementRecord existingSettlement = data.get(settlementId).orElseThrow();
        String requestedFaction = normalizeFactionOrThrow(factionId);
        String ownerFaction = existingSettlement.factionId() == null ? "" : existingSettlement.factionId().trim();
        if (!requestedFaction.isBlank()) {
            if (requestedFaction.equals(ownerFaction)) {
                throw new SettlementDataException("attacking faction must differ from settlement owner faction");
            }
            causeHints.put(settlementId, new DestructionCauseHint(DestructionCause.HOSTILE_FACTION, requestedFaction));
        } else {
            String playerFaction = adminAttackerPlayerId == null ? ""
                    : FactionCombatRuntime.blocOfPlayerAssetOwner(adminAttackerPlayerId);
            if (playerFaction != null && !playerFaction.isBlank() && !playerFaction.equals(ownerFaction)) {
                causeHints.put(settlementId, new DestructionCauseHint(DestructionCause.HOSTILE_FACTION,
                        normalizeFactionOrThrow(playerFaction)));
            } else {
                causeHints.put(settlementId, new DestructionCauseHint(DestructionCause.ADMINISTRATIVE, ""));
            }
        }
        try {
            return forceExtinguishInternal(settlementId, adminAttackerPlayerId, requestedFaction, pauseAfterState);
        } finally {
            causeHints.remove(settlementId);
        }
    }

    private static String normalizeFactionOrThrow(String factionId) throws SettlementDataException {
        if (factionId == null || factionId.isBlank()) return "";
        try {
            return com.newfrontiers.settlement.ContentIds.normalize(factionId);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid faction id: " + factionId, e);
        }
    }

    private int forceExtinguishInternal(UUID settlementId, UUID adminAttackerPlayerId, String factionId,
                                        String pauseAfterState) throws SettlementDataException {
        List<NpcRecord> living = data.npcsForSettlement(settlementId).stream()
                .filter(SettlementLifecycleService::isResident)
                .filter(NpcRecord::isAlive).toList();
        for (NpcRecord npc : living) {
            data.updateNpc(npc.withLifeState(NpcLifeState.DEAD).withEntityUuid(null));
            if (adminAttackerPlayerId != null || (factionId != null && !factionId.isBlank())) {
                data.addAttackContribution(new AttackContribution(settlementId, npc.id(), adminAttackerPlayerId,
                        factionId == null ? "" : factionId, "admin_force_extinct", now()));
            }
        }
        SettlementRecord settlement = data.get(settlementId).orElseThrow();
        int livingNow = lifeCount(settlementId, true);
        if (settlement.population() != livingNow) {
            data.update(new SettlementRecord(settlement.id(), settlement.name(), settlement.cultureId(),
                    settlement.factionId(), settlement.dimension(), settlement.center(), settlement.stage(),
                    livingNow, settlement.foundedTick()));
        }
        reconcile(settlementId);
        Optional<DestructionTransaction> pending = data.nonTerminalDestructionFor(settlementId);
        if (pending.isPresent() && pauseAfterState != null && !pauseAfterState.isBlank()) {
            DestructionState.require(pauseAfterState);
            data.updateDestructionTransaction(pending.get().withPauseAfter(pauseAfterState, now()));
        }
        return living.size();
    }

    private static boolean hasCurrencyReference(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction transaction : economy.currencyTransactions()) {
            if (transaction.reference().equals(reference)) return true;
        }
        return false;
    }
}
