// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.caravan;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.warfare.FactionDiplomacy;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Transactional virtual overland caravans between settlements.
 *
 * <p>Dispatch removes the cargo from the origin's abstract stock ledger with a deterministic
 * dispatch transaction id; arrival credits the destination with a deterministic arrival id; cancel
 * and failure refund the origin with a deterministic refund id. The ledger's applied-transaction
 * history makes every step idempotent across retries and restarts. No entity is spawned, no chunk
 * is loaded and no railway train is represented by this system.</p>
 */
public final class CaravanService {
    /** Maximum ticks advanced in one pass; prevents catch-up bursts after a stall. */
    public static final long MAX_ADVANCE_TICKS = 200L;
    private static final Logger LOGGER = LoggerFactory.getLogger(CaravanService.class);

    private final NewFrontiersWorldData data;
    private final SimulationEventService events;
    private long lastAdvanceGameTime = -1L;
    private long totalAdvanceMilliblocks;

    public CaravanService(NewFrontiersWorldData data, SimulationEventService events) {
        this.data = Objects.requireNonNull(data, "data");
        this.events = Objects.requireNonNull(events, "events");
    }

    private static UUID txId(UUID caravanId, String phase) {
        return UUID.nameUUIDFromBytes(("nf-caravan:" + caravanId + ":" + phase)
                .getBytes(StandardCharsets.UTF_8));
    }

    public int activeCount() {
        return (int) data.caravans().stream().filter(VirtualCaravan::active).count();
    }

    /**
     * Validates, reserves and persists one caravan. The origin's cargo is debited in the same call,
     * before the caravan is stored, so a rejected dispatch changes nothing.
     */
    public VirtualCaravan dispatch(UUID originId, UUID destinationId, UUID ownerId,
            Map<ItemResource, Long> cargo, long gameTime) throws SettlementDataException {
        if (originId == null || destinationId == null) {
            throw new SettlementDataException("caravan origin and destination are required");
        }
        if (originId.equals(destinationId)) {
            throw new SettlementDataException("caravan origin and destination must differ");
        }
        SettlementRecord origin = data.get(originId)
                .orElseThrow(() -> new SettlementDataException("unknown origin settlement: " + originId));
        SettlementRecord destination = data.get(destinationId)
                .orElseThrow(() -> new SettlementDataException("unknown destination settlement: " + destinationId));
        if (!origin.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("virtual caravans require origin and destination in the same dimension");
        }
        if (cargo == null || cargo.isEmpty()) {
            throw new SettlementDataException("caravan cargo must not be empty");
        }
        Map<ItemResource, Long> checked = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : cargo.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                throw new SettlementDataException("caravan cargo quantities must be positive");
            }
            checked.put(entry.getKey(), entry.getValue());
        }
        requireTradeAllowed(origin, destination, checked.keySet());
        if (activeCount() >= com.newfrontiers.background.SimulationConfig.caravanMaxActive()) {
            throw new SettlementDataException("caravan limit reached ("
                    + com.newfrontiers.background.SimulationConfig.caravanMaxActive() + " active)");
        }
        double distance = Math.sqrt(origin.center().distSqr(destination.center()));
        int distanceBlocks = Math.max(1, (int) Math.ceil(distance));
        long totalMilliblocks = Math.multiplyExact((long) distanceBlocks, 1000L);
        int speed = com.newfrontiers.background.SimulationConfig.caravanSpeedMilliblocksPerTick();

        UUID caravanId = UUID.randomUUID();
        UUID dispatchTx = txId(caravanId, "dispatch");
        SettlementEconomy originEconomy = data.ensureEconomy(originId);
        StockLedger.TransactionResult result;
        try {
            result = originEconomy.ledger().applyTransaction(dispatchTx, checked, Map.of());
        } catch (EconomyDataException e) {
            throw new SettlementDataException("caravan dispatch failed: " + e.getMessage(), e);
        }
        if (result == StockLedger.TransactionResult.INSUFFICIENT_STOCK) {
            throw new SettlementDataException("origin settlement has insufficient available stock for the caravan");
        }
        if (result == StockLedger.TransactionResult.DUPLICATE) {
            throw new SettlementDataException("caravan dispatch transaction was already applied");
        }
        VirtualCaravan caravan = new VirtualCaravan(caravanId, originId, destinationId,
                ownerId == null ? originId : ownerId, checked, dispatchTx, distanceBlocks, 0L,
                totalMilliblocks, speed, CaravanStatus.IN_TRANSIT, "", gameTime, gameTime, 0L,
                "dispatched " + checked + " over " + distanceBlocks + " block(s)");
        try {
            data.updateEconomy(originEconomy);
            data.addCaravan(caravan);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                originEconomy.ledger().applyTransaction(txId(caravanId, "dispatch-rollback"),
                        Map.of(), checked);
                data.updateEconomy(originEconomy);
            } catch (Exception rollback) {
                e.addSuppressed(rollback);
            }
            throw e instanceof SettlementDataException sde ? sde
                    : new SettlementDataException("caravan dispatch persistence failed: "
                            + e.getMessage(), e);
        }
        data.recordOperationApplied(dispatchReceiptKey(caravanId), "caravan", Math.max(0L, gameTime));
        events.enqueue("caravan.dispatched", originId, caravanId.toString(), gameTime, false);
        return caravan;
    }

    private static String dispatchReceiptKey(UUID caravanId) {
        return com.newfrontiers.economy.TreasuryOperations.boundedKey("caravan:" + caravanId + ":dispatch");
    }

    private static String arrivalReceiptKey(UUID caravanId) {
        return com.newfrontiers.economy.TreasuryOperations.boundedKey("caravan:" + caravanId + ":arrival");
    }

    private static String refundReceiptKey(UUID caravanId) {
        return com.newfrontiers.economy.TreasuryOperations.boundedKey("caravan:" + caravanId + ":refund");
    }

    private void requireTradeAllowed(SettlementRecord origin, SettlementRecord destination,
            java.util.Set<ItemResource> resources) throws SettlementDataException {
        if (FactionDiplomacy.isHostile(data, origin.blocId(), destination.blocId())) {
            throw new SettlementDataException("active diplomatic conflict blocks trade route between "
                    + origin.blocId() + " and " + destination.blocId());
        }
        if (origin.blocId().equals(destination.blocId())) {
            return;
        }
        var originBloc = net.minecraft.resources.ResourceLocation.tryParse(origin.blocId());
        var destinationBloc = net.minecraft.resources.ResourceLocation.tryParse(destination.blocId());
        if (originBloc == null || destinationBloc == null) {
            throw new SettlementDataException("settlements have invalid bloc ids for trade");
        }
        List<DiplomaticAgreement> treaties = data.agreements().stream()
                .filter(agreement -> agreement.type() == AgreementType.TRADE_TREATY)
                .filter(agreement -> agreement.status() == AgreementStatus.ACTIVE)
                .filter(agreement -> agreement.participants().size() == 2)
                .filter(agreement -> agreement.includes(originBloc) && agreement.includes(destinationBloc))
                .toList();
        for (ItemResource resource : resources) {
            boolean allowed = treaties.stream().anyMatch(treaty -> treaty.terms().allows(resource));
            if (!allowed) {
                throw new SettlementDataException("no active trade treaty permits " + resource
                        + " between the settlement blocs");
            }
        }
    }

    /**
     * Advances all active caravans by the server-running ticks since the previous call. The first
     * call of a session advances nothing, so a restart never converts offline time into progress.
     */
    public int advance(long gameTime, long deltaTicks) throws SettlementDataException {
        if (lastAdvanceGameTime < 0L) {
            lastAdvanceGameTime = gameTime;
            return 0;
        }
        lastAdvanceGameTime = Math.max(gameTime, lastAdvanceGameTime);
        long delta = Math.max(0L, Math.min(deltaTicks, MAX_ADVANCE_TICKS));
        if (delta == 0L) {
            return 0;
        }
        int processed = 0;
        for (VirtualCaravan caravan : data.caravans()) {
            if (!caravan.active()) {
                continue;
            }
            processed++;
            try {
                if (caravan.status() == CaravanStatus.RECOVERY_REQUIRED) {
                    resolveRecovery(caravan, gameTime);
                    continue;
                }
                if (caravan.status() == CaravanStatus.IN_TRANSIT && routeNowHostile(caravan)) {
                    completeRefund(caravan, CaravanStatus.FAILED, gameTime,
                            "route blocked by active diplomatic conflict");
                    continue;
                }
                long step;
                try {
                    step = Math.multiplyExact(delta, (long) caravan.speedMilliblocksPerTick());
                } catch (ArithmeticException e) {
                    throw new SettlementDataException("caravan travel overflow", e);
                }
                long nextProgress;
                try {
                    nextProgress = Math.addExact(caravan.progressMilliblocks(), step);
                } catch (ArithmeticException e) {
                    nextProgress = caravan.totalMilliblocks();
                }
                totalAdvanceMilliblocks += step;
                if (nextProgress >= caravan.totalMilliblocks()) {
                    completeArrival(caravan, gameTime);
                } else {
                    data.updateCaravan(caravan.advanced(nextProgress, gameTime));
                }
            } catch (SettlementDataException e) {
                // One unavailable settlement must not abort the whole advance pass for other caravans.
                LOGGER.warn("Virtual caravan {} advance deferred: {}", caravan.id(), e.getMessage());
            }
        }
        return processed;
    }

    private boolean routeNowHostile(VirtualCaravan caravan) {
        SettlementRecord origin = data.get(caravan.originSettlementId()).orElse(null);
        SettlementRecord destination = data.get(caravan.destinationSettlementId()).orElse(null);
        if (origin == null || destination == null) {
            return false;
        }
        return FactionDiplomacy.isHostile(data, origin.blocId(), destination.blocId());
    }

    private void completeArrival(VirtualCaravan caravan, long gameTime)
            throws SettlementDataException {
        try {
            String receiptKey = arrivalReceiptKey(caravan.id());
            if (!data.isOperationApplied(receiptKey)) {
                SettlementEconomy destination = data.ensureEconomy(caravan.destinationSettlementId());
                StockLedger.TransactionResult result = destination.ledger().applyTransaction(
                        txId(caravan.id(), "arrival"), Map.of(), caravan.cargo());
                if (result == StockLedger.TransactionResult.INSUFFICIENT_STOCK) {
                    throw new SettlementDataException("destination rejected caravan cargo");
                }
                data.updateEconomy(destination);
                data.recordOperationApplied(receiptKey, "caravan", Math.max(0L, gameTime));
            }
            VirtualCaravan arrived = caravan.advanced(caravan.totalMilliblocks(), gameTime)
                    .withStatus(CaravanStatus.ARRIVED, gameTime,
                            "arrived at destination; cargo credited once");
            data.updateCaravan(arrived);
            events.enqueue("caravan.arrived", caravan.destinationSettlementId(),
                    caravan.id().toString(), gameTime, false);
        } catch (EconomyDataException | SettlementDataException | RuntimeException e) {
            VirtualCaravan recovery = caravan.recovery("ARRIVED", gameTime,
                    "arrival credit pending: " + e.getMessage());
            data.updateCaravan(recovery);
            throw new SettlementDataException("caravan arrival could not be credited: "
                    + e.getMessage(), e);
        }
    }

    private void completeRefund(VirtualCaravan caravan, CaravanStatus target, long gameTime,
            String reason) throws SettlementDataException {
        try {
            String receiptKey = refundReceiptKey(caravan.id());
            if (!data.isOperationApplied(receiptKey)) {
                SettlementEconomy origin = data.ensureEconomy(caravan.originSettlementId());
                StockLedger.TransactionResult result = origin.ledger().applyTransaction(
                        txId(caravan.id(), "refund"), Map.of(), caravan.cargo());
                if (result == StockLedger.TransactionResult.INSUFFICIENT_STOCK) {
                    throw new SettlementDataException("origin rejected refunded cargo");
                }
                data.updateEconomy(origin);
                data.recordOperationApplied(receiptKey, "caravan", Math.max(0L, gameTime));
            }
            VirtualCaravan finished = caravan.withStatus(target, gameTime,
                    reason + "; cargo refunded to origin");
            data.updateCaravan(finished);
            events.enqueue(target == CaravanStatus.CANCELLED ? "caravan.cancelled" : "caravan.failed",
                    caravan.originSettlementId(), caravan.id().toString(), gameTime, false);
        } catch (EconomyDataException | SettlementDataException | RuntimeException e) {
            VirtualCaravan recovery = caravan.recovery(target.name(), gameTime,
                    "refund pending: " + e.getMessage());
            data.updateCaravan(recovery);
            throw new SettlementDataException("caravan refund could not be applied: "
                    + e.getMessage(), e);
        }
    }

    private void resolveRecovery(VirtualCaravan caravan, long gameTime)
            throws SettlementDataException {
        if ("ARRIVED".equals(caravan.recoveryTarget())) {
            completeArrival(caravan, gameTime);
        } else if ("CANCELLED".equals(caravan.recoveryTarget())) {
            completeRefund(caravan, CaravanStatus.CANCELLED, gameTime, "cancelled");
        } else if ("FAILED".equals(caravan.recoveryTarget())) {
            completeRefund(caravan, CaravanStatus.FAILED, gameTime, "failed");
        } else {
            throw new SettlementDataException("caravan recovery target is unknown: "
                    + caravan.recoveryTarget());
        }
    }

    /** Cancels an active caravan; the cargo is refunded to the origin exactly once. */
    public VirtualCaravan cancel(UUID caravanId, long gameTime) throws SettlementDataException {
        VirtualCaravan caravan = data.caravan(caravanId)
                .orElseThrow(() -> new SettlementDataException("unknown caravan: " + caravanId));
        if (!caravan.active()) {
            throw new SettlementDataException("caravan is already " + caravan.status());
        }
        completeRefund(caravan, CaravanStatus.CANCELLED, gameTime, "cancelled by command");
        return data.caravan(caravanId).orElse(caravan);
    }

    /** Fails an active caravan explicitly; the cargo is refunded to the origin exactly once. */
    public VirtualCaravan fail(UUID caravanId, long gameTime, String reason)
            throws SettlementDataException {
        VirtualCaravan caravan = data.caravan(caravanId)
                .orElseThrow(() -> new SettlementDataException("unknown caravan: " + caravanId));
        if (!caravan.active()) {
            throw new SettlementDataException("caravan is already " + caravan.status());
        }
        completeRefund(caravan, CaravanStatus.FAILED, gameTime,
                "failed: " + (reason == null ? "unspecified" : reason));
        return data.caravan(caravanId).orElse(caravan);
    }

    public Optional<VirtualCaravan> get(UUID caravanId) {
        return data.caravan(caravanId);
    }

    public List<VirtualCaravan> list() {
        return data.caravans();
    }

    public long totalAdvanceMilliblocks() {
        return totalAdvanceMilliblocks;
    }
}

