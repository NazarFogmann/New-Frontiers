// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.economy.catalog.CataloguePricing;
import com.newfrontiers.market.MarketPricing;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.ContentIds;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Crash-safe, resumable liquidation of a destroyed settlement's virtual StockLedger resources into
 * real tagged Minecraft chests at its center or a persisted deterministic fallback.
 *
 * <p>Every stage is persisted before the next one is relied upon. Batches are written to chests
 * carrying a persistent custom-name identity derived from the liquidation operation and batch id.
 * On recovery the journal and chest contents are reconciled before any further write; unknown,
 * conflicting or partially inconsistent containers enter {@code RECOVERY_REQUIRED} rather than
 * risking duplication or loss.</p>
 */
public final class SettlementLiquidationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettlementLiquidationService.class);
    public static final String CONTAINER_NAME_PREFIX = "NF-LIQUIDATION:";
    private static final int MAX_BATCHES_PER_PASS = 4;
    private static final int MAX_DEST_SEARCH_RADIUS = 8;
    private static SettlementLiquidationService current;

    private final SettlementService settlements;
    private final MinecraftServer server;

    public SettlementLiquidationService(SettlementService settlements, MinecraftServer server) {
        this.settlements = Objects.requireNonNull(settlements, "settlements");
        this.server = server;
    }

    public static SettlementLiquidationService start(SettlementService settlements, MinecraftServer server) {
        SettlementLiquidationService service = new SettlementLiquidationService(settlements, server);
        current = service;
        return service;
    }

    public static Optional<SettlementLiquidationService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return settlements == null ? null : settlements.worldData();
    }

    /**
     * Persists the destruction boundary: locks the settlement's StockLedger immediately and creates
     * an immutable snapshot record once. Safe to call repeatedly.
     */
    public static SettlementLiquidationRecord ensureRequested(NewFrontiersWorldData data, UUID settlementId,
            long tick, String reason) {
        return ensureRequested(data, settlementId, tick, reason, DestructionCause.ADMINISTRATIVE, "");
    }

    public static SettlementLiquidationRecord ensureRequested(NewFrontiersWorldData data, UUID settlementId,
            long tick, String reason, DestructionCause cause, String attackerFactionId) {
        if (data == null || settlementId == null || !data.isWritable()) return null;
        synchronized (data) {
            Optional<SettlementLiquidationRecord> existing = data.liquidationRecord(settlementId);
            if (existing.isPresent()) {
                lockLedger(data, settlementId);
                return existing.get();
            }
            SettlementRecord settlement = data.get(settlementId).orElse(null);
            if (settlement == null || cause == null || cause == DestructionCause.UNRECORDED_LEGACY) {
                LOGGER.warn("Liquidation request rejected for {}: missing settlement or invalid cause", settlementId);
                return null;
            }
            String previousOwner = settlement.factionId() == null ? "" : settlement.factionId().trim();
            String attacker = "";
            if (attackerFactionId != null && !attackerFactionId.isBlank()) {
                try {
                    attacker = ContentIds.normalize(attackerFactionId);
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Liquidation request rejected for {}: invalid attacker faction {}", settlementId,
                            attackerFactionId);
                    return null;
                }
            }
            String beneficiary;
            try {
                if (cause == DestructionCause.HOSTILE_FACTION) {
                    if (previousOwner.isBlank() || attacker.isBlank() || attacker.equals(previousOwner)
                            || ResourceLocation.tryParse(attacker) == null) {
                        throw new IllegalArgumentException("invalid hostile attacker/owner faction combination");
                    }
                    beneficiary = attacker;
                } else {
                    if (!attacker.isBlank()) {
                        throw new IllegalArgumentException("non-hostile destruction must not specify attacker faction");
                    }
                    boolean previousExists = false;
                    if (!previousOwner.isBlank()) {
                        ResourceLocation previousId = ResourceLocation.tryParse(previousOwner);
                        previousExists = previousId != null
                                && PoliticalRegistry.current().bloc(previousId).isPresent();
                    }
                    beneficiary = previousExists ? previousOwner
                            : SettlementLiquidationRecord.FALLBACK_BENEFICIARY;
                }
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Liquidation request rejected for {}: {}", settlementId, e.getMessage());
                return null;
            }
            // Destruction boundary: cancel any active virtual development construction and release
            // reservations before locking the settlement ledger/snapshot.
            com.newfrontiers.construction.SettlementDevelopmentConstructionService.cancelActiveForSettlement(
                    data, settlementId, tick, "settlement destruction");
            SettlementEconomy economy;
            try {
                economy = data.ensureEconomy(settlementId);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Liquidation request skipped for {}: {}", settlementId, e.getMessage());
                return null;
            }
            economy.ledger().lock();
            boolean persisted = false;
            try {
                Map<ResourceLocation, Long> snapshot = new TreeMap<>(
                        Comparator.comparing(ResourceLocation::toString));
                for (Map.Entry<ItemResource, Long> entry : economy.ledger().balances().entrySet()) {
                    if (entry.getValue() == null || entry.getValue() <= 0L) continue;
                    snapshot.put(entry.getKey().itemId(), entry.getValue());
                }
                long safeTick = Math.max(0L, tick);
                UUID operationId = UUID.nameUUIDFromBytes(
                        ("newfrontiers:settlement-liquidation:" + settlementId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                List<SettlementLiquidationRecord.Batch> batches;
                String message;
                try {
                    batches = manifestBatches(snapshot, operationId);
                    message = "snapshot persisted; " + batches.size() + " manifest batch(es)";
                } catch (IllegalArgumentException | IllegalStateException e) {
                    batches = List.of();
                    message = "unsupported/unmaterializable resource: " + e.getMessage();
                }
                SettlementLiquidationRecord record = new SettlementLiquidationRecord(settlementId, operationId,
                        SettlementLiquidationState.SNAPSHOT_SAVED, reason == null ? "" : reason,
                        safeTick, safeTick, snapshot, null, batches, 0, 0L, message,
                        cause, previousOwner, attacker, beneficiary,
                        SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0L, 0L, List.of());
                data.addLiquidationRecord(record);
                persisted = true;
                return record;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not persist liquidation snapshot for {}: {}", settlementId, e.getMessage());
                return null;
            } finally {
                if (!persisted) economy.ledger().unlockAfterFailedLiquidationRequest();
            }
        }
    }

    /**
     * Conservative migration path for pre-schema-23 destroyed settlements that have no liquidation
     * journal record: locks the ledger, preserves a snapshot, and creates an UNRECORDED_LEGACY
     * no-payout record that never auto-pays.
     */
    public static SettlementLiquidationRecord ensureLegacyRequested(NewFrontiersWorldData data,
            UUID settlementId, long tick, String reason) {
        if (data == null || settlementId == null || !data.isWritable()) return null;
        synchronized (data) {
            Optional<SettlementLiquidationRecord> existing = data.liquidationRecord(settlementId);
            if (existing.isPresent()) {
                lockLedger(data, settlementId);
                return existing.get();
            }
            SettlementEconomy economy;
            try {
                economy = data.ensureEconomy(settlementId);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Legacy liquidation request skipped for {}: {}", settlementId, e.getMessage());
                return null;
            }
            economy.ledger().lock();
            boolean persisted = false;
            try {
                Map<ResourceLocation, Long> snapshot = new TreeMap<>(
                        Comparator.comparing(ResourceLocation::toString));
                for (Map.Entry<ItemResource, Long> entry : economy.ledger().balances().entrySet()) {
                    if (entry.getValue() == null || entry.getValue() <= 0L) continue;
                    snapshot.put(entry.getKey().itemId(), entry.getValue());
                }
                long safeTick = Math.max(0L, tick);
                UUID operationId = UUID.nameUUIDFromBytes(
                        ("newfrontiers:settlement-liquidation:" + settlementId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                List<SettlementLiquidationRecord.Batch> batches;
                String message;
                try {
                    batches = manifestBatches(snapshot, operationId);
                    message = "legacy snapshot preserved; no automatic payout; awaiting operator review";
                } catch (IllegalArgumentException | IllegalStateException e) {
                    batches = List.of();
                    message = "legacy snapshot preserved; unsupported resource: " + e.getMessage();
                }
                SettlementLiquidationRecord record = new SettlementLiquidationRecord(settlementId, operationId,
                        SettlementLiquidationState.SNAPSHOT_SAVED, reason == null ? "" : reason,
                        safeTick, safeTick, snapshot, null, batches, 0, 0L, message);
                data.addLiquidationRecord(record);
                persisted = true;
                return record;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not persist legacy liquidation snapshot for {}: {}", settlementId, e.getMessage());
                return null;
            } finally {
                if (!persisted) economy.ledger().unlockAfterFailedLiquidationRequest();
            }
        }
    }

    public static boolean isLocked(NewFrontiersWorldData data, UUID settlementId) {
        return data != null && settlementId != null && data.hasLiquidationRecord(settlementId);
    }

    private static void lockLedger(NewFrontiersWorldData data, UUID settlementId) {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy != null) economy.ledger().lock();
    }

    public void liquidate(UUID settlementId, long tick) {
        if (settlements == null || settlementId == null) return;
        NewFrontiersWorldData data = settlements.worldData();
        if (data == null || !data.isWritable()) return;
        SettlementLiquidationRecord record = data.liquidationRecord(settlementId).orElse(null);
        if (record == null) {
            record = data.isSettlementDestroyed(settlementId)
                    ? ensureLegacyRequested(data, settlementId, tick,
                            "migrated destroyed settlement without liquidation metadata")
                    : ensureRequested(data, settlementId, tick, "settlement destroyed");
        }
        if (record == null) return;
        process(data, record.settlementId(), tick);
    }

    /** Bounded scheduled recovery/progress pass for all unfinished liquidation records. */
    public int processPending(long tick) {
        if (settlements == null) return 0;
        NewFrontiersWorldData data = settlements.worldData();
        if (data == null || !data.isWritable()) return 0;
        int work = 0;
        List<UUID> ids = data.liquidationRecords().stream()
                .filter(record -> record.state() != SettlementLiquidationState.FINALIZED
                        && record.state() != SettlementLiquidationState.FINALIZED_MONETARILY)
                .filter(record -> !(record.state() == SettlementLiquidationState.RECOVERY_REQUIRED
                        && record.cause() == DestructionCause.UNRECORDED_LEGACY))
                .map(SettlementLiquidationRecord::settlementId)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        for (UUID id : ids) {
            int before = data.liquidationRecord(id).map(r -> r.materializedBatches()).orElse(0);
            process(data, id, tick);
            int after = data.liquidationRecord(id).map(r -> r.materializedBatches()).orElse(0);
            work += Math.max(1, after - before);
        }
        return work;
    }

    /** Processes at most {@link #MAX_BATCHES_PER_PASS} manifest batches plus one state transition. */
    public void process(NewFrontiersWorldData data, UUID settlementId, long tick) {
        SettlementLiquidationRecord record = data.liquidationRecord(settlementId).orElse(null);
        if (record == null) return;
        lockLedger(data, settlementId);
        long safeTick = Math.max(0L, tick);
        if (record.state() == SettlementLiquidationState.FINALIZED
                || record.state() == SettlementLiquidationState.FINALIZED_MONETARILY) {
            // Crash after terminal persistence but before receipt persistence: backfill idempotently.
            String key = "settlement-liquidation:" + settlementId;
            if (!data.isOperationApplied(key)) {
                try {
                    data.recordOperationApplied(key, "settlement-liquidation", safeTick);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.warn("Could not backfill liquidation receipt for {}: {}", settlementId, e.getMessage());
                }
            }
            return;
        }
        if (record.state() == SettlementLiquidationState.RECOVERY_REQUIRED) {
            try {
                processMonetaryRecovery(data, record, safeTick);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Monetary recovery failed for {}: {}", settlementId, e.getMessage());
                try {
                    SettlementLiquidationRecord currentRecord = data.liquidationRecord(settlementId).orElse(record);
                    update(data, currentRecord.withMessage(safeTick, "monetary recovery pending: " + e.getMessage()));
                } catch (SettlementDataException | RuntimeException ignored) {
                }
            }
            return;
        }
        try {
            switch (record.state()) {
                case DESTRUCTION_REQUESTED, SNAPSHOT_SAVED -> {
                    if (record.batches().isEmpty() && !record.snapshot().isEmpty()) {
                        // Unsupported resource or manifest too large: snapshot preserved, pending.
                        if (!record.message().startsWith("unsupported/")) {
                            update(data, record.withMessage(safeTick,
                                    "manifest empty for non-empty snapshot; awaiting manual recovery"));
                        }
                        return;
                    }
                    if (record.batches().isEmpty()) {
                        update(data, record.withState(SettlementLiquidationState.MATERIALIZED, safeTick,
                                "empty snapshot; no chests required"));
                        return;
                    }
                    SettlementRecord settlement = data.get(settlementId).orElse(null);
                    ServerLevel level = settlement == null || server == null ? null
                            : server.getLevel(settlement.dimension());
                    if (level == null) {
                        update(data, record.withMessage(safeTick, "destination dimension unavailable"));
                        return;
                    }
                    List<BlockPos> positions = findSafePositions(level, settlement.center(), record.batches().size());
                    if (positions.size() < record.batches().size()) {
                        update(data, record.withMessage(safeTick,
                                "awaiting " + record.batches().size() + " safe destination positions; found "
                                        + positions.size()));
                        return;
                    }
                    List<SettlementLiquidationRecord.Batch> placed = new ArrayList<>();
                    for (int i = 0; i < record.batches().size(); i++) {
                        SettlementLiquidationRecord.Batch batch = record.batches().get(i);
                        placed.add(new SettlementLiquidationRecord.Batch(batch.id(), positions.get(i), batch.stacks()));
                    }
                    update(data, record.withBatches(placed, SettlementLiquidationState.DESTINATION_RESERVED,
                            safeTick, "deterministic destination positions persisted; starting materialization"));
                    return;
                }
                case DESTINATION_RESERVED, MATERIALIZING, MATERIALIZED -> {
                    SettlementRecord settlement = data.get(settlementId).orElse(null);
                    ServerLevel level = settlement == null || server == null ? null
                            : server.getLevel(settlement.dimension());
                    if (record.batches().isEmpty()) {
                        materializeFinalize(data, record, level, safeTick);
                        return;
                    }
                    if (level == null) {
                        if (record.state() != SettlementLiquidationState.MATERIALIZED) {
                            update(data, record.withMessage(safeTick, "destination dimension unavailable"));
                        }
                        return;
                    }
                    // Verify every already-materialized batch still matches the journal before writing.
                    for (int i = 0; i < record.materializedBatches(); i++) {
                        SettlementLiquidationRecord.Batch completed = record.batches().get(i);
                        if (completed.position() == null || !level.isLoaded(completed.position())) {
                            update(data, record.withMessage(safeTick,
                                    "awaiting loaded destination for completed batch " + i));
                            return;
                        }
                        String problem = inspectCompletedBatch(level, record, completed);
                        if (problem != null) {
                            markRecoveryRequired(data, record, safeTick, "completed batch " + i
                                    + " mismatch: " + problem);
                            return;
                        }
                    }
                    int processed = 0;
                    while (record.materializedBatches() < record.batches().size()
                            && processed < MAX_BATCHES_PER_PASS) {
                        SettlementLiquidationRecord.Batch batch = record.batches().get(record.materializedBatches());
                        BlockPos pos = batch.position();
                        if (pos == null) {
                            markRecoveryRequired(data, record, safeTick, "batch has no persisted destination");
                            return;
                        }
                        if (!level.isLoaded(pos)) {
                            update(data, record.withMessage(safeTick,
                                    "awaiting loaded destination " + pos.toShortString()
                                            + " for batch " + record.materializedBatches()));
                            return;
                        }
                        List<ItemStack> expected = expectedStacks(batch);
                        String identity = containerName(record, batch);
                        BlockEntity be = level.getBlockEntity(pos);
                        if (be instanceof ChestBlockEntity chest) {
                            String name = chest.getCustomName() == null ? "" : chest.getCustomName().getString();
                            if (!identity.equals(name)) {
                                markRecoveryRequired(data, record, safeTick,
                                        "container at " + pos.toShortString() + " lacks matching liquidation identity");
                                return;
                            }
                            String reconcile = reconcileChest(chest, expected);
                            if (reconcile != null) {
                                markRecoveryRequired(data, record, safeTick, reconcile);
                                return;
                            }
                        } else {
                            var state = level.getBlockState(pos);
                            if (!state.isAir() && !state.canBeReplaced()) {
                                markRecoveryRequired(data, record, safeTick,
                                        "reserved destination " + pos.toShortString() + " is obstructed by "
                                                + BuildIn(state));
                                return;
                            }
                            if (be != null) {
                                markRecoveryRequired(data, record, safeTick,
                                        "reserved destination " + pos.toShortString()
                                                + " contains an unrelated block entity");
                                return;
                            }
                            if (!level.setBlock(pos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL)) {
                                update(data, record.withMessage(safeTick,
                                        "could not place liquidation chest at " + pos.toShortString()));
                                return;
                            }
                            BlockEntity placedBe = level.getBlockEntity(pos);
                            if (!(placedBe instanceof ChestBlockEntity placedChest)) {
                                markRecoveryRequired(data, record, safeTick,
                                        "placed liquidation chest block entity missing at " + pos.toShortString());
                                return;
                            }
                            setContainerIdentity(placedChest, identity);
                            populateChest(placedChest, expected);
                        }
                        int next = record.materializedBatches() + 1;
                        SettlementLiquidationState nextState = next >= record.batches().size()
                                ? SettlementLiquidationState.MATERIALIZED : SettlementLiquidationState.MATERIALIZING;
                        record = record.withMaterialized(next, nextState, safeTick,
                                "materialized batch " + next + "/" + record.batches().size());
                        data.updateLiquidationRecord(record);
                        processed++;
                    }
                    if (record.state() == SettlementLiquidationState.MATERIALIZED
                            && record.materializedBatches() >= record.batches().size()) {
                        materializeFinalize(data, record, level, safeTick);
                    }
                    return;
                }
                case RECOVERY_REQUIRED, FINALIZED, FINALIZED_MONETARILY -> { }
            }
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Liquidation processing failed for {}: {}", settlementId, e.getMessage());
            try {
                SettlementLiquidationRecord currentRecord = data.liquidationRecord(settlementId).orElse(record);
                markRecoveryRequired(data, currentRecord, safeTick, "processing error: " + e.getMessage());
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void materializeFinalize(NewFrontiersWorldData data, SettlementLiquidationRecord record,
            ServerLevel level, long tick) throws SettlementDataException {
        if (record.batches().isEmpty() && !record.snapshot().isEmpty()) {
            markRecoveryRequired(data, record, tick,
                    "non-empty snapshot has no manifest batches; refusing to finalize without materialization");
            return;
        }
        // Verify every batch, including the final one just written. Unloaded chunks stay pending.
        for (int i = 0; i < record.batches().size(); i++) {
            SettlementLiquidationRecord.Batch batch = record.batches().get(i);
            if (batch.position() == null || level == null || !level.isLoaded(batch.position())) {
                update(data, record.withMessage(tick,
                        "awaiting loaded destination for final verification batch " + i));
                return;
            }
            String problem = inspectCompletedBatch(level, record, batch);
            if (problem != null) {
                markRecoveryRequired(data, record, tick, "final materialization verification failed: " + problem);
                return;
            }
        }
        if (record.cause() == DestructionCause.UNRECORDED_LEGACY) {
            // Legacy records must never auto-payout; finalize physical materialization only.
            closeLedger(data, record.settlementId());
            SettlementLiquidationRecord finalized = record.withState(SettlementLiquidationState.FINALIZED, tick,
                    "materialization verified; legacy record finalized without financial payout");
            data.updateLiquidationRecord(finalized);
            recordBaseReceipt(data, record, tick);
            return;
        }
        SettlementLiquidationRecord valued = ensureValuation(data, record, tick);
        if (valued == null) return;
        if (!payBeneficiary(data, valued, tick)) return;
        String payoutReceipt = payoutReceiptKey(valued);
        SettlementLiquidationRecord paid = valued.withPayout(SettlementLiquidationRecord.PayoutStatus.PAID,
                payoutReceipt, valued.payoutAmount(), tick, SettlementLiquidationState.MATERIALIZED,
                "materialization verified; payout credited exact-once");
        data.updateLiquidationRecord(paid);
        closeLedger(data, record.settlementId());
        SettlementLiquidationRecord finalized = paid.withPayout(SettlementLiquidationRecord.PayoutStatus.PAID,
                payoutReceipt, paid.payoutAmount(), tick, SettlementLiquidationState.FINALIZED,
                "materialization verified; payout credited exact-once; ledger finalized");
        data.updateLiquidationRecord(finalized);
        recordBaseReceipt(data, record, tick);
    }

    private void processMonetaryRecovery(NewFrontiersWorldData data, SettlementLiquidationRecord record, long tick)
            throws SettlementDataException {
        if (record.cause() == DestructionCause.UNRECORDED_LEGACY) {
            update(data, record.withMessage(tick,
                    "legacy liquidation lacks destruction ownership metadata; manual review required"));
            return;
        }
        SettlementLiquidationRecord valued = ensureValuation(data, record, tick);
        if (valued == null) return;
        if (!payBeneficiary(data, valued, tick)) return;
        String payoutReceipt = payoutReceiptKey(valued);
        SettlementLiquidationRecord paid = valued.withPayout(SettlementLiquidationRecord.PayoutStatus.PAID,
                payoutReceipt, valued.payoutAmount(), tick, SettlementLiquidationState.RECOVERY_REQUIRED,
                "monetary recovery credited; original snapshot preserved");
        data.updateLiquidationRecord(paid);
        closeLedger(data, record.settlementId());
        SettlementLiquidationRecord finalized = paid.withPayout(SettlementLiquidationRecord.PayoutStatus.PAID,
                payoutReceipt, paid.payoutAmount(), tick, SettlementLiquidationState.FINALIZED_MONETARILY,
                "finalized through monetary recovery; original snapshot preserved; exact-once payout completed");
        data.updateLiquidationRecord(finalized);
        recordBaseReceipt(data, record, tick);
    }

    private static SettlementLiquidationRecord ensureValuation(NewFrontiersWorldData data,
            SettlementLiquidationRecord record, long tick) throws SettlementDataException {
        if (record.snapshot().isEmpty()) {
            return record;
        }
        if (!record.valuation().isEmpty()) {
            return record;
        }
        Optional<Valuation> valuation = valuate(record.snapshot());
        if (valuation.isEmpty()) {
            update(data, record.withMessage(tick, "awaiting authoritative price for one or more liquidation resources"));
            return null;
        }
        SettlementLiquidationRecord valued = record.withValuation(valuation.get().entries(),
                valuation.get().total(), tick, "valuation persisted total=" + valuation.get().total());
        data.updateLiquidationRecord(valued);
        return valued;
    }

    private static boolean payBeneficiary(NewFrontiersWorldData data, SettlementLiquidationRecord record, long tick)
            throws SettlementDataException {
        if (record.cause() == DestructionCause.UNRECORDED_LEGACY) return false;
        String receiptKey = payoutReceiptKey(record);
        if (data.isOperationApplied(receiptKey)) return true;
        if (record.beneficiaryFactionId().isBlank()) {
            throw new SettlementDataException("liquidation beneficiary missing; refusing arbitrary credit");
        }
        long amount = record.payoutAmount();
        String beneficiary = record.beneficiaryFactionId();
        if (amount > 0L) {
            String accountKey = SettlementLiquidationRecord.FALLBACK_BENEFICIARY.equals(beneficiary)
                    ? beneficiary : "faction:" + beneficiary;
            String reference = "liquidation-payout:" + record.operationId();
            ConquestEstateAccount account = data.conquestEstate(accountKey)
                    .orElseGet(() -> ConquestEstateAccount.empty(accountKey));
            if (!account.hasReference(reference)) {
                long next;
                try {
                    next = Math.addExact(account.balance(), amount);
                } catch (ArithmeticException e) {
                    throw new SettlementDataException("liquidation payout overflow for " + beneficiary, e);
                }
                UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:liquidation-payout:" + record.operationId())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ConquestEstateAccount updated = account.withTransaction(new EstateTransaction(txId, accountKey,
                        amount, "settlement destruction payout " + record.settlementId(), reference, tick, next));
                data.putConquestEstate(updated);
            }
        }
        data.recordOperationApplied(receiptKey, "liquidation-payout", tick);
        return true;
    }

    private static String payoutReceiptKey(SettlementLiquidationRecord record) {
        return "liquidation-payout:" + record.operationId();
    }

    private static void closeLedger(NewFrontiersWorldData data, UUID settlementId) throws SettlementDataException {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy != null && !economy.ledger().balances().isEmpty()) {
            StockLedger zero = new StockLedger();
            zero.lock();
            SettlementEconomy closed = new SettlementEconomy(settlementId, zero, economy.rules(),
                    economy.currencyBalance(), economy.currencyTransactions());
            data.updateEconomyDuringLiquidation(closed);
        }
    }

    private static void recordBaseReceipt(NewFrontiersWorldData data, SettlementLiquidationRecord record, long tick) {
        String key = "settlement-liquidation:" + record.settlementId();
        if (!data.isOperationApplied(key)) {
            try {
                data.recordOperationApplied(key, "settlement-liquidation", tick);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not persist liquidation receipt for {}: {}",
                        record.settlementId(), e.getMessage());
            }
        }
    }

    public record Valuation(List<SettlementLiquidationRecord.ValuationEntry> entries, long total) {
        public Valuation {
            entries = entries == null ? List.of() : List.copyOf(entries);
            if (total < 0L) throw new IllegalArgumentException("valuation total must not be negative");
        }
    }

    /**
     * Deterministic integer valuation from the authoritative item catalogue pricing (with the
     * existing market fallback table when no runtime catalogue is initialized). Returns empty if
     * any resource has no positive authoritative price; never substitutes zero or arbitrary values.
     */
    public static Optional<Valuation> valuate(Map<ResourceLocation, Long> snapshot) {
        TreeMap<ResourceLocation, Long> sorted = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (snapshot != null) {
            for (Map.Entry<ResourceLocation, Long> entry : snapshot.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                if (entry.getValue() <= 0L) continue;
                sorted.put(entry.getKey(), entry.getValue());
            }
        }
        if (sorted.isEmpty()) {
            return Optional.of(new Valuation(List.of(), 0L));
        }
        List<SettlementLiquidationRecord.ValuationEntry> entries = new ArrayList<>();
        long total = 0L;
        for (Map.Entry<ResourceLocation, Long> entry : sorted.entrySet()) {
            java.util.OptionalLong unitPrice = CataloguePricing.unitPrice(entry.getKey(),
                    () -> MarketPricing.rawBasePrice(entry.getKey()));
            if (unitPrice.isEmpty() || unitPrice.getAsLong() <= 0L) {
                return Optional.empty();
            }
            long value;
            try {
                value = Math.multiplyExact(entry.getValue(), unitPrice.getAsLong());
                total = Math.addExact(total, value);
            } catch (ArithmeticException e) {
                return Optional.empty();
            }
            if (value <= 0L) return Optional.empty();
            entries.add(new SettlementLiquidationRecord.ValuationEntry(entry.getKey(), entry.getValue(),
                    unitPrice.getAsLong(), value));
        }
        return Optional.of(new Valuation(entries, total));
    }

    private static void update(NewFrontiersWorldData data, SettlementLiquidationRecord record)
            throws SettlementDataException {
        data.updateLiquidationRecord(record);
    }

    private void markRecoveryRequired(NewFrontiersWorldData data, SettlementLiquidationRecord record,
            long tick, String message) {
        if (record.state() == SettlementLiquidationState.RECOVERY_REQUIRED || record.state().isTerminal()) return;
        try {
            data.updateLiquidationRecord(record.withState(SettlementLiquidationState.RECOVERY_REQUIRED,
                    tick, message));
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.error("Could not persist RECOVERY_REQUIRED for {}: {}", record.settlementId(), e.getMessage());
        }
    }

    public static String containerName(SettlementLiquidationRecord record, SettlementLiquidationRecord.Batch batch) {
        return CONTAINER_NAME_PREFIX + record.operationId() + ":" + batch.id();
    }

    public static List<SettlementLiquidationRecord.Batch> manifestBatches(Map<ResourceLocation, Long> snapshot,
            UUID operationId) {
        TreeMap<ResourceLocation, Long> sorted = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (snapshot != null) {
            for (Map.Entry<ResourceLocation, Long> entry : snapshot.entrySet()) {
                if (entry.getKey() == null) throw new IllegalArgumentException("null resource id");
                if (entry.getValue() == null || entry.getValue() <= 0L) continue;
                sorted.put(entry.getKey(), entry.getValue());
            }
        }
        List<SettlementLiquidationRecord.StackSpec> stacks = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Long> entry : sorted.entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey());
            if (item == null || item == Items.AIR) {
                throw new IllegalArgumentException("unsupported liquidation item for resource " + entry.getKey());
            }
            int max = item.getDefaultMaxStackSize();
            if (max <= 0) max = 64;
            long remaining = entry.getValue();
            while (remaining > 0L) {
                int take = (int) Math.min((long) max, remaining);
                stacks.add(new SettlementLiquidationRecord.StackSpec(entry.getKey(), take));
                remaining -= take;
                if (stacks.size() > SettlementLiquidationRecord.MAX_BATCHES
                        * SettlementLiquidationRecord.MAX_STACKS_PER_BATCH) {
                    throw new IllegalStateException("liquidation manifest exceeds bounded capacity");
                }
            }
        }
        List<SettlementLiquidationRecord.Batch> batches = new ArrayList<>();
        int batchIndex = 0;
        for (int i = 0; i < stacks.size(); i += SettlementLiquidationRecord.MAX_STACKS_PER_BATCH) {
            List<SettlementLiquidationRecord.StackSpec> slice = stacks.subList(i,
                    Math.min(stacks.size(), i + SettlementLiquidationRecord.MAX_STACKS_PER_BATCH));
            UUID batchId = UUID.nameUUIDFromBytes(("newfrontiers:liquidation-batch:" + operationId
                    + ":" + batchIndex).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            batches.add(new SettlementLiquidationRecord.Batch(batchId, null, new ArrayList<>(slice)));
            batchIndex++;
        }
        return List.copyOf(batches);
    }

    public static List<ItemStack> toStacks(Map<ItemResource, Long> balances) {
        TreeMap<ResourceLocation, Long> snapshot = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        for (Map.Entry<ItemResource, Long> entry : balances.entrySet()) {
            if (entry.getKey() == null) throw new IllegalArgumentException("null resource");
            if (entry.getValue() == null || entry.getValue() < 0L) {
                throw new IllegalArgumentException("negative resource quantity");
            }
            if (entry.getValue() > 0L) snapshot.put(entry.getKey().itemId(), entry.getValue());
        }
        List<ItemStack> result = new ArrayList<>();
        for (SettlementLiquidationRecord.Batch batch : manifestBatches(snapshot, UUID.randomUUID())) {
            for (SettlementLiquidationRecord.StackSpec spec : batch.stacks()) {
                result.add(new ItemStack(BuiltInRegistries.ITEM.get(spec.itemId()), spec.count()));
            }
        }
        return result;
    }

    public static List<ItemStack> expectedStacks(SettlementLiquidationRecord.Batch batch) {
        List<ItemStack> result = new ArrayList<>();
        for (SettlementLiquidationRecord.StackSpec spec : batch.stacks()) {
            Item item = BuiltInRegistries.ITEM.get(spec.itemId());
            if (item == Items.AIR) {
                throw new IllegalStateException("unknown manifest item " + spec.itemId());
            }
            result.add(new ItemStack(item, spec.count()));
        }
        return result;
    }

    private static String reconcileChest(ChestBlockEntity chest, List<ItemStack> expected) {
        Map<ResourceLocation, Long> expectedCounts = counts(expected);
        Map<ResourceLocation, Long> actualCounts = new LinkedHashMap<>();
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack stack = chest.getItem(slot);
            if (stack == null || stack.isEmpty()) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            actualCounts.merge(id, (long) stack.getCount(), Math::addExact);
        }
        if (actualCounts.equals(expectedCounts)) {
            return null;
        }
        for (Map.Entry<ResourceLocation, Long> entry : actualCounts.entrySet()) {
            if (entry.getValue() > expectedCounts.getOrDefault(entry.getKey(), 0L)) {
                return "container has unexpected/duplicate items for " + entry.getKey();
            }
        }
        // A named chest whose contents differ from the exact immutable manifest is ambiguous
        // (external looting, partial save, or interference): never auto-refill and risk duplication.
        if (actualCounts.isEmpty()) {
            return "named liquidation container is empty before journal completion; manual recovery required";
        }
        return "named liquidation container contents differ from expected batch; manual recovery required";
    }

    private static String inspectCompletedBatch(ServerLevel level, SettlementLiquidationRecord record,
            SettlementLiquidationRecord.Batch batch) {
        BlockPos pos = batch.position();
        if (pos == null) return "no persisted position";
        if (!level.isLoaded(pos)) return "destination chunk unloaded at " + pos.toShortString();
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof ChestBlockEntity chest)) {
            return "completed liquidation container missing or wrong type at " + pos.toShortString();
        }
        String name = chest.getCustomName() == null ? "" : chest.getCustomName().getString();
        if (!containerName(record, batch).equals(name)) {
            return "liquidation container identity mismatch at " + pos.toShortString();
        }
        Map<ResourceLocation, Long> expectedCounts = counts(expectedStacks(batch));
        Map<ResourceLocation, Long> actualCounts = new LinkedHashMap<>();
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack stack = chest.getItem(slot);
            if (stack == null || stack.isEmpty()) continue;
            actualCounts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()), (long) stack.getCount(), Math::addExact);
        }
        if (!actualCounts.equals(expectedCounts)) {
            return "materialized contents differ from immutable manifest at " + pos.toShortString();
        }
        return null;
    }

    private static Map<ResourceLocation, Long> counts(List<ItemStack> stacks) {
        Map<ResourceLocation, Long> result = new LinkedHashMap<>();
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            result.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()), (long) stack.getCount(), Math::addExact);
        }
        return result;
    }

    private static void setContainerIdentity(ChestBlockEntity chest, String identity) {
        DataComponentMap.Builder builder = DataComponentMap.builder().addAll(chest.components());
        builder.set(DataComponents.CUSTOM_NAME, Component.literal(identity));
        chest.applyComponents(builder.build(), DataComponentPatch.EMPTY);
    }

    private static void populateChest(ChestBlockEntity chest, List<ItemStack> expected) {
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            chest.setItem(slot, ItemStack.EMPTY);
        }
        if (expected.size() > chest.getContainerSize()) {
            throw new IllegalStateException("batch exceeds chest slot capacity");
        }
        for (int slot = 0; slot < expected.size(); slot++) {
            chest.setItem(slot, expected.get(slot).copy());
        }
        chest.setChanged();
    }

    private static String BuildIn(net.minecraft.world.level.block.state.BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id == null ? String.valueOf(state) : id.toString();
    }

    /**
     * Bounded deterministic destination search: settlement center first, then loaded replaceable
     * positions sorted by distance from center, y, x and z. No chunk is force-loaded and block
     * entities are never overwritten.
     */
    public static List<BlockPos> findSafePositions(ServerLevel level, BlockPos center, int count) {
        List<BlockPos> result = new ArrayList<>();
        if (level == null || center == null || count <= 0) return result;
        List<BlockPos> candidates = new ArrayList<>();
        for (int radius = 0; radius <= MAX_DEST_SEARCH_RADIUS && candidates.size() < count * 4 + 64; radius++) {
            for (int dy = 3; dy >= -2; dy--) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) continue;
                        BlockPos pos = center.offset(dx, dy, dz);
                        if (!level.isLoaded(pos)) continue;
                        if (level.getBlockEntity(pos) != null) continue;
                        var state = level.getBlockState(pos);
                        if (!state.isAir() && !state.canBeReplaced()) continue;
                        candidates.add(pos);
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(center))
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ));
        for (BlockPos pos : candidates) {
            if (result.size() >= count) break;
            if (!result.contains(pos)) result.add(pos);
        }
        return List.copyOf(result);
    }
}