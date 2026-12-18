// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/**
 * Durable journal record for one destroyed settlement's liquidation, destruction ownership metadata,
 * immutable resource snapshot, deterministic manifest batches, persisted destination coordinates,
 * itemized valuation and financial payout status.
 */
public record SettlementLiquidationRecord(
        UUID settlementId,
        UUID operationId,
        SettlementLiquidationState state,
        String reason,
        long createdTick,
        long updatedTick,
        Map<ResourceLocation, Long> snapshot,
        String snapshotChecksum,
        List<Batch> batches,
        int materializedBatches,
        long finalizedTick,
        String message,
        DestructionCause cause,
        String previousOwnerFactionId,
        String attackerFactionId,
        String beneficiaryFactionId,
        PayoutStatus payoutStatus,
        String payoutReceipt,
        long payoutAmount,
        long paidTick,
        List<ValuationEntry> valuation) {

    public static final int MAX_SNAPSHOT_ENTRIES = 4096;
    public static final int MAX_BATCHES = 1024;
    public static final int MAX_STACKS_PER_BATCH = 27;
    public static final int MAX_MESSAGE_LENGTH = 240;
    public static final int MAX_VALUATION_ENTRIES = 4096;
    /** Safe fallback beneficiary when the previous owner faction no longer exists. */
    public static final String FALLBACK_BENEFICIARY = "neutral:unattributed";

    public enum PayoutStatus {
        PENDING,
        PAID,
        NOT_DETERMINED;

        public boolean paid() {
            return this == PAID;
        }
    }

    public record StackSpec(ResourceLocation itemId, int count) {
        public StackSpec {
            Objects.requireNonNull(itemId, "itemId");
            if (count <= 0) throw new IllegalArgumentException("stack count must be positive");
        }
    }

    public record Batch(UUID id, BlockPos position, List<StackSpec> stacks) {
        public Batch {
            Objects.requireNonNull(id, "id");
            if (stacks == null || stacks.size() > MAX_STACKS_PER_BATCH) {
                throw new IllegalArgumentException("batch stacks exceed bound");
            }
            stacks = List.copyOf(stacks);
            if (stacks.isEmpty()) throw new IllegalArgumentException("batch must not be empty");
        }
    }

    /** One deterministic valuation line: quantity * unit price = total value in integer credits. */
    public record ValuationEntry(ResourceLocation resourceId, long quantity, long unitPrice, long totalValue) {
        public ValuationEntry {
            Objects.requireNonNull(resourceId, "resourceId");
            if (quantity <= 0L) throw new IllegalArgumentException("valuation quantity must be positive");
            if (unitPrice <= 0L) throw new IllegalArgumentException("valuation unit price must be positive");
            if (totalValue <= 0L) throw new IllegalArgumentException("valuation total must be positive");
            long expected;
            try {
                expected = Math.multiplyExact(quantity, unitPrice);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("valuation overflow for " + resourceId, e);
            }
            if (expected != totalValue) {
                throw new IllegalArgumentException("valuation total does not equal quantity * unitPrice for " + resourceId);
            }
        }
    }

    /** Backward-compatible constructor for pre-cause callers/tests: records legacy undetermined metadata. */
    public SettlementLiquidationRecord(UUID settlementId, UUID operationId, SettlementLiquidationState state,
            String reason, long createdTick, long updatedTick, Map<ResourceLocation, Long> snapshot,
            String snapshotChecksum, List<Batch> batches, int materializedBatches, long finalizedTick,
            String message) {
        this(settlementId, operationId, state, reason, createdTick, updatedTick, snapshot, snapshotChecksum,
                batches, materializedBatches, finalizedTick, message, DestructionCause.UNRECORDED_LEGACY,
                "", "", "", PayoutStatus.NOT_DETERMINED, "", 0L, 0L, List.of());
    }

    public SettlementLiquidationRecord {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(payoutStatus, "payoutStatus");
        reason = reason == null ? "" : truncate(reason.trim(), 200);
        message = message == null ? "" : truncate(message.trim(), MAX_MESSAGE_LENGTH);
        if (createdTick < 0L || updatedTick < 0L || finalizedTick < 0L || paidTick < 0L) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        previousOwnerFactionId = previousOwnerFactionId == null ? "" : previousOwnerFactionId.trim();
        attackerFactionId = attackerFactionId == null ? "" : attackerFactionId.trim();
        beneficiaryFactionId = beneficiaryFactionId == null ? "" : beneficiaryFactionId.trim();
        payoutReceipt = payoutReceipt == null ? "" : payoutReceipt.trim();
        validateDestructionMetadata(cause, previousOwnerFactionId, attackerFactionId, beneficiaryFactionId,
                payoutStatus, payoutReceipt);
        Map<ResourceLocation, Long> sorted = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (snapshot != null) {
            for (Map.Entry<ResourceLocation, Long> entry : snapshot.entrySet()) {
                Objects.requireNonNull(entry.getKey(), "snapshot resource");
                long quantity = entry.getValue() == null ? 0L : entry.getValue();
                if (quantity < 0L) throw new IllegalArgumentException("negative snapshot quantity");
                if (quantity > 0L) sorted.put(entry.getKey(), quantity);
            }
        }
        if (sorted.size() > MAX_SNAPSHOT_ENTRIES) {
            throw new IllegalArgumentException("snapshot exceeds " + MAX_SNAPSHOT_ENTRIES + " resources");
        }
        snapshot = Map.copyOf(sorted);
        String computedChecksum = checksum(snapshot);
        if (snapshotChecksum == null || snapshotChecksum.isBlank()) {
            snapshotChecksum = computedChecksum;
        } else if (!snapshotChecksum.equals(computedChecksum)) {
            throw new IllegalArgumentException("snapshot checksum does not match snapshot");
        }
        batches = batches == null ? List.of() : List.copyOf(batches);
        if (batches.size() > MAX_BATCHES) throw new IllegalArgumentException("too many batches");
        if (materializedBatches < 0 || materializedBatches > batches.size()) {
            throw new IllegalArgumentException("invalid materialized batch progress");
        }
        if (state.ordinal() >= SettlementLiquidationState.DESTINATION_RESERVED.ordinal()
                && state != SettlementLiquidationState.RECOVERY_REQUIRED
                && state != SettlementLiquidationState.FINALIZED_MONETARILY) {
            for (Batch batch : batches) {
                if (batch.position() == null) {
                    throw new IllegalArgumentException("materialization batch has no persisted position");
                }
            }
        }
        if (batches.isEmpty() && materializedBatches != 0) {
            throw new IllegalArgumentException("empty manifest cannot have progress");
        }
        if (batches.isEmpty() && !snapshot.isEmpty()
                && state != SettlementLiquidationState.SNAPSHOT_SAVED
                && state != SettlementLiquidationState.RECOVERY_REQUIRED
                && state != SettlementLiquidationState.FINALIZED_MONETARILY) {
            throw new IllegalArgumentException("non-empty snapshot without manifest batches is invalid in state " + state);
        }
        valuation = valuation == null ? List.of() : List.copyOf(valuation);
        if (valuation.size() > MAX_VALUATION_ENTRIES) {
            throw new IllegalArgumentException("valuation exceeds " + MAX_VALUATION_ENTRIES + " entries");
        }
        if (payoutAmount < 0L) throw new IllegalArgumentException("payout amount must not be negative");
        if (valuation.isEmpty() && payoutAmount != 0L) {
            throw new IllegalArgumentException("positive payout amount requires itemized valuation");
        }
        if (!valuation.isEmpty()) {
            long sum = 0L;
            Map<ResourceLocation, Long> valued = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
            for (ValuationEntry entry : valuation) {
                try {
                    sum = Math.addExact(sum, entry.totalValue());
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException("payout valuation overflow", e);
                }
                if (valued.put(entry.resourceId(), entry.quantity()) != null) {
                    throw new IllegalArgumentException("duplicate valuation resource " + entry.resourceId());
                }
            }
            if (sum != payoutAmount) {
                throw new IllegalArgumentException("payout amount does not equal itemized valuation total");
            }
            if (!valued.equals(snapshot)) {
                throw new IllegalArgumentException("valuation resources do not match liquidation snapshot");
            }
        }
        if (payoutStatus == PayoutStatus.PAID && payoutAmount > 0L && payoutReceipt.isBlank()) {
            throw new IllegalArgumentException("paid payout requires a durable receipt");
        }
    }

    private static void validateDestructionMetadata(DestructionCause cause, String previousOwner,
            String attacker, String beneficiary, PayoutStatus payoutStatus, String payoutReceipt) {
        if (cause == DestructionCause.UNRECORDED_LEGACY) {
            return;
        }
        if (previousOwner.isBlank()) {
            throw new IllegalArgumentException("previous owner faction is required");
        }
        if (previousOwner.length() > 200 || attacker.length() > 200 || beneficiary.length() > 200) {
            throw new IllegalArgumentException("destruction faction identifier exceeds supported length");
        }
        ResourceLocation previousId = ResourceLocation.tryParse(previousOwner);
        if (previousId == null) {
            throw new IllegalArgumentException("previous owner faction id is invalid: " + previousOwner);
        }
        if (beneficiary.isBlank()) {
            throw new IllegalArgumentException("beneficiary faction is required");
        }
        if (cause == DestructionCause.HOSTILE_FACTION) {
            if (attacker.isBlank()) {
                throw new IllegalArgumentException("hostile destruction requires an attacking faction");
            }
            ResourceLocation attackerId = ResourceLocation.tryParse(attacker);
            if (attackerId == null) {
                throw new IllegalArgumentException("attacker faction id is invalid: " + attacker);
            }
            if (attacker.equals(previousOwner)) {
                throw new IllegalArgumentException("attacking faction must differ from previous owner");
            }
            if (!beneficiary.equals(attacker)) {
                throw new IllegalArgumentException("hostile destruction beneficiary must be the attacking faction");
            }
        } else {
            if (!attacker.isBlank()) {
                throw new IllegalArgumentException("non-hostile destruction must not record an attacking faction");
            }
            if (!beneficiary.equals(previousOwner) && !beneficiary.equals(FALLBACK_BENEFICIARY)) {
                throw new IllegalArgumentException("non-hostile destruction beneficiary must be previous owner or fallback");
            }
            // The fallback is chosen only when the previous owner faction no longer exists at
            // destruction time; load validation deliberately does not consult the live registry so
            // later registry changes cannot invalidate an authoritative historical beneficiary.
        }
        if (payoutStatus == PayoutStatus.NOT_DETERMINED) {
            throw new IllegalArgumentException("non-legacy destruction must have a determined payout status");
        }
        if (payoutStatus == PayoutStatus.PAID && payoutReceipt.isBlank()) {
            throw new IllegalArgumentException("paid payout requires a durable receipt");
        }
    }

    public static String checksum(Map<ResourceLocation, Long> snapshot) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Map<ResourceLocation, Long> sorted = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
            if (snapshot != null) sorted.putAll(snapshot);
            for (Map.Entry<ResourceLocation, Long> entry : sorted.entrySet()) {
                if (entry.getValue() == null || entry.getValue() <= 0L) continue;
                digest.update((entry.getKey() + "=" + entry.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    public SettlementLiquidationRecord withState(SettlementLiquidationState next, long tick, String nextMessage) {
        long safeTick = Math.max(tick, updatedTick);
        long finalized = next == SettlementLiquidationState.FINALIZED
                || next == SettlementLiquidationState.FINALIZED_MONETARILY
                ? (finalizedTick > 0L ? finalizedTick : Math.max(safeTick, createdTick)) : finalizedTick;
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                safeTick, snapshot, snapshotChecksum, batches, materializedBatches, finalized, nextMessage,
                cause, previousOwnerFactionId, attackerFactionId, beneficiaryFactionId, payoutStatus,
                payoutReceipt, payoutAmount, paidTick, valuation);
    }

    public SettlementLiquidationRecord withMessage(long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, state, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, batches, materializedBatches,
                finalizedTick, nextMessage, cause, previousOwnerFactionId, attackerFactionId,
                beneficiaryFactionId, payoutStatus, payoutReceipt, payoutAmount, paidTick, valuation);
    }

    public SettlementLiquidationRecord withBatches(List<Batch> nextBatches, SettlementLiquidationState next,
            long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, nextBatches, materializedBatches,
                finalizedTick, nextMessage, cause, previousOwnerFactionId, attackerFactionId,
                beneficiaryFactionId, payoutStatus, payoutReceipt, payoutAmount, paidTick, valuation);
    }

    public SettlementLiquidationRecord withMaterialized(int count, SettlementLiquidationState next,
            long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, batches, count, finalizedTick,
                nextMessage, cause, previousOwnerFactionId, attackerFactionId, beneficiaryFactionId,
                payoutStatus, payoutReceipt, payoutAmount, paidTick, valuation);
    }

    public SettlementLiquidationRecord withValuation(List<ValuationEntry> nextValuation, long total,
            long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, state, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, batches, materializedBatches,
                finalizedTick, nextMessage, cause, previousOwnerFactionId, attackerFactionId,
                beneficiaryFactionId, payoutStatus, payoutReceipt, total, paidTick, nextValuation);
    }

    public SettlementLiquidationRecord withPayout(PayoutStatus nextStatus, String receipt, long amount,
            long tick, SettlementLiquidationState nextState, String nextMessage) {
        long safeTick = Math.max(tick, updatedTick);
        long finalized = nextState == SettlementLiquidationState.FINALIZED
                || nextState == SettlementLiquidationState.FINALIZED_MONETARILY
                ? (finalizedTick > 0L ? finalizedTick : Math.max(safeTick, createdTick)) : finalizedTick;
        return new SettlementLiquidationRecord(settlementId, operationId, nextState, reason, createdTick,
                safeTick, snapshot, snapshotChecksum, batches, materializedBatches, finalized, nextMessage,
                cause, previousOwnerFactionId, attackerFactionId, beneficiaryFactionId, nextStatus,
                receipt, amount, nextStatus == PayoutStatus.PAID ? safeTick : paidTick, valuation);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("operationId", operationId);
        tag.putString("state", state.name());
        tag.putString("reason", reason);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("snapshotChecksum", snapshotChecksum);
        tag.putInt("materializedBatches", materializedBatches);
        tag.putLong("finalizedTick", finalizedTick);
        tag.putString("message", message);
        tag.putString("cause", cause.name());
        tag.putString("previousOwnerFactionId", previousOwnerFactionId);
        tag.putString("attackerFactionId", attackerFactionId);
        tag.putString("beneficiaryFactionId", beneficiaryFactionId);
        tag.putString("payoutStatus", payoutStatus.name());
        tag.putString("payoutReceipt", payoutReceipt);
        tag.putLong("payoutAmount", payoutAmount);
        tag.putLong("paidTick", paidTick);
        ListTag valuationList = new ListTag();
        for (ValuationEntry entry : valuation) {
            CompoundTag e = new CompoundTag();
            e.putString("resource", entry.resourceId().toString());
            e.putLong("quantity", entry.quantity());
            e.putLong("unitPrice", entry.unitPrice());
            e.putLong("totalValue", entry.totalValue());
            valuationList.add(e);
        }
        tag.put("valuation", valuationList);
        ListTag snapshotList = new ListTag();
        for (Map.Entry<ResourceLocation, Long> entry : snapshot.entrySet()) {
            CompoundTag entryTag = new CompoundTag();
            entryTag.putString("resource", entry.getKey().toString());
            entryTag.putLong("count", entry.getValue());
            snapshotList.add(entryTag);
        }
        tag.put("snapshot", snapshotList);
        ListTag batchList = new ListTag();
        for (Batch batch : batches) {
            CompoundTag batchTag = new CompoundTag();
            batchTag.putUUID("id", batch.id());
            if (batch.position() != null) batchTag.putLong("position", batch.position().asLong());
            ListTag stackList = new ListTag();
            for (StackSpec stack : batch.stacks()) {
                CompoundTag stackTag = new CompoundTag();
                stackTag.putString("item", stack.itemId().toString());
                stackTag.putInt("count", stack.count());
                stackList.add(stackTag);
            }
            batchTag.put("stacks", stackList);
            batchList.add(batchTag);
        }
        tag.put("batches", batchList);
        return tag;
    }

    public static SettlementLiquidationRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("liquidation record missing");
        try {
            if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("liquidation settlement id missing");
            if (!tag.contains("operationId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("liquidation operation id missing");
            if (!tag.contains("state", Tag.TAG_STRING)) throw new SettlementDataException("liquidation state missing");
            SettlementLiquidationState state;
            try {
                state = SettlementLiquidationState.valueOf(tag.getString("state"));
            } catch (IllegalArgumentException e) {
                throw new SettlementDataException("unknown liquidation state");
            }
            if (!tag.contains("snapshot")) throw new SettlementDataException("liquidation snapshot missing");
            if (!tag.contains("snapshotChecksum", Tag.TAG_STRING)
                    || tag.getString("snapshotChecksum").isBlank()) {
                throw new SettlementDataException("liquidation snapshot checksum missing");
            }
            Map<ResourceLocation, Long> snapshot = new LinkedHashMap<>();
            if (!(tag.get("snapshot") instanceof ListTag snapshotList)) {
                throw new SettlementDataException("liquidation snapshot has wrong type");
            }
            for (int i = 0; i < snapshotList.size(); i++) {
                if (!(snapshotList.get(i) instanceof CompoundTag entry)) {
                    throw new SettlementDataException("liquidation snapshot entry is not compound");
                }
                if (!entry.contains("resource", Tag.TAG_STRING) || !entry.contains("count", Tag.TAG_LONG)) {
                    throw new SettlementDataException("liquidation snapshot entry incomplete");
                }
                ResourceLocation id = ResourceLocation.tryParse(entry.getString("resource"));
                if (id == null) throw new SettlementDataException("invalid snapshot resource id");
                long count = entry.getLong("count");
                if (count <= 0L) throw new SettlementDataException("snapshot quantity must be positive");
                if (snapshot.put(id, count) != null) throw new SettlementDataException("duplicate snapshot resource");
            }
            List<Batch> batches = new ArrayList<>();
            if (tag.contains("batches")) {
                if (!(tag.get("batches") instanceof ListTag batchList)) {
                    throw new SettlementDataException("liquidation batches have wrong type");
                }
                for (int i = 0; i < batchList.size(); i++) {
                    if (!(batchList.get(i) instanceof CompoundTag batchTag) || !batchTag.contains("id", Tag.TAG_INT_ARRAY)) {
                        throw new SettlementDataException("liquidation batch malformed");
                    }
                    BlockPos position = batchTag.contains("position", Tag.TAG_LONG)
                            ? BlockPos.of(batchTag.getLong("position")) : null;
                    List<StackSpec> stacks = new ArrayList<>();
                    if (!(batchTag.get("stacks") instanceof ListTag stackList)) {
                        throw new SettlementDataException("liquidation batch stacks missing");
                    }
                    for (int s = 0; s < stackList.size(); s++) {
                        if (!(stackList.get(s) instanceof CompoundTag stackTag)
                                || !stackTag.contains("item", Tag.TAG_STRING)
                                || !stackTag.contains("count", Tag.TAG_INT)) {
                            throw new SettlementDataException("liquidation stack entry malformed");
                        }
                        ResourceLocation itemId = ResourceLocation.tryParse(stackTag.getString("item"));
                        if (itemId == null) throw new SettlementDataException("invalid manifest item id");
                        int count = stackTag.getInt("count");
                        if (count <= 0) throw new SettlementDataException("manifest stack count must be positive");
                        stacks.add(new StackSpec(itemId, count));
                    }
                    batches.add(new Batch(batchTag.getUUID("id"), position, stacks));
                }
            }
            String checksum = tag.getString("snapshotChecksum");
            String expectedChecksum = checksum(snapshot);
            if (!checksum.equals(expectedChecksum)) {
                throw new SettlementDataException("liquidation snapshot checksum mismatch");
            }
            boolean legacy = !tag.contains("cause", Tag.TAG_STRING);
            DestructionCause cause = legacy ? DestructionCause.UNRECORDED_LEGACY
                    : DestructionCause.require(tag.getString("cause"));
            String previousOwner = tag.contains("previousOwnerFactionId", Tag.TAG_STRING)
                    ? tag.getString("previousOwnerFactionId") : "";
            String attacker = tag.contains("attackerFactionId", Tag.TAG_STRING)
                    ? tag.getString("attackerFactionId") : "";
            String beneficiary = tag.contains("beneficiaryFactionId", Tag.TAG_STRING)
                    ? tag.getString("beneficiaryFactionId") : "";
            PayoutStatus payoutStatus = legacy ? PayoutStatus.NOT_DETERMINED
                    : PayoutStatus.valueOf(tag.contains("payoutStatus", Tag.TAG_STRING)
                            ? tag.getString("payoutStatus") : "PENDING");
            String payoutReceipt = tag.contains("payoutReceipt", Tag.TAG_STRING)
                    ? tag.getString("payoutReceipt") : "";
            long payoutAmount = tag.contains("payoutAmount", Tag.TAG_LONG) ? tag.getLong("payoutAmount") : 0L;
            long paidTick = tag.contains("paidTick", Tag.TAG_LONG) ? tag.getLong("paidTick") : 0L;
            List<ValuationEntry> valuation = new ArrayList<>();
            if (tag.contains("valuation")) {
                if (!(tag.get("valuation") instanceof ListTag valuationList)) {
                    throw new SettlementDataException("liquidation valuation has wrong type");
                }
                for (int i = 0; i < valuationList.size(); i++) {
                    if (!(valuationList.get(i) instanceof CompoundTag e)
                            || !e.contains("resource", Tag.TAG_STRING)
                            || !e.contains("quantity", Tag.TAG_LONG)
                            || !e.contains("unitPrice", Tag.TAG_LONG)
                            || !e.contains("totalValue", Tag.TAG_LONG)) {
                        throw new SettlementDataException("liquidation valuation entry malformed");
                    }
                    ResourceLocation rid = ResourceLocation.tryParse(e.getString("resource"));
                    if (rid == null) throw new SettlementDataException("invalid valuation resource id");
                    valuation.add(new ValuationEntry(rid, e.getLong("quantity"), e.getLong("unitPrice"),
                            e.getLong("totalValue")));
                }
            }
            SettlementLiquidationRecord record = new SettlementLiquidationRecord(
                    tag.getUUID("settlementId"), tag.getUUID("operationId"), state,
                    tag.contains("reason", Tag.TAG_STRING) ? tag.getString("reason") : "",
                    tag.contains("createdTick", Tag.TAG_LONG) ? tag.getLong("createdTick") : 0L,
                    tag.contains("updatedTick", Tag.TAG_LONG) ? tag.getLong("updatedTick") : 0L,
                    snapshot, expectedChecksum, batches,
                    tag.contains("materializedBatches", Tag.TAG_INT) ? tag.getInt("materializedBatches") : 0,
                    tag.contains("finalizedTick", Tag.TAG_LONG) ? tag.getLong("finalizedTick") : 0L,
                    tag.contains("message", Tag.TAG_STRING) ? tag.getString("message") : "",
                    cause, previousOwner, attacker, beneficiary, payoutStatus, payoutReceipt,
                    payoutAmount, paidTick, valuation);
            if (!batches.isEmpty()) {
                Map<ResourceLocation, Long> manifestTotals = new LinkedHashMap<>();
                for (Batch batch : batches) {
                    for (StackSpec spec : batch.stacks()) {
                        manifestTotals.merge(spec.itemId(), (long) spec.count(), Math::addExact);
                    }
                }
                if (!manifestTotals.equals(record.snapshot())) {
                    throw new SettlementDataException("liquidation manifest does not conserve snapshot");
                }
            }
            return record;
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed liquidation record: " + e.getMessage(), e);
        }
    }
}