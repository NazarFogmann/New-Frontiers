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
 * Durable journal record for one destroyed settlement's liquidation. It owns the immutable resource
 * snapshot, deterministic materialization manifest batches, persisted destination coordinates and
 * progress counters.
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
        String message) {

    public static final int MAX_SNAPSHOT_ENTRIES = 4096;
    public static final int MAX_BATCHES = 1024;
    public static final int MAX_STACKS_PER_BATCH = 27;
    public static final int MAX_MESSAGE_LENGTH = 240;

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

    public SettlementLiquidationRecord {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(state, "state");
        reason = reason == null ? "" : truncate(reason.trim(), 200);
        message = message == null ? "" : truncate(message.trim(), MAX_MESSAGE_LENGTH);
        if (createdTick < 0L || updatedTick < 0L || finalizedTick < 0L) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        Map<ResourceLocation, Long> sorted = new TreeMap<>((a, b) -> a.toString().compareTo(b.toString()));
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
        if (state.ordinal() >= SettlementLiquidationState.DESTINATION_RESERVED.ordinal()) {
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
                && state != SettlementLiquidationState.RECOVERY_REQUIRED) {
            throw new IllegalArgumentException("non-empty snapshot without manifest batches is invalid in state " + state);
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
                ? (finalizedTick > 0L ? finalizedTick : Math.max(safeTick, createdTick)) : finalizedTick;
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                safeTick, snapshot, snapshotChecksum, batches, materializedBatches, finalized, nextMessage);
    }

    public SettlementLiquidationRecord withMessage(long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, state, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, batches, materializedBatches,
                finalizedTick, nextMessage);
    }

    public SettlementLiquidationRecord withBatches(List<Batch> nextBatches, SettlementLiquidationState next,
            long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, nextBatches, materializedBatches,
                finalizedTick, nextMessage);
    }

    public SettlementLiquidationRecord withMaterialized(int count, SettlementLiquidationState next,
            long tick, String nextMessage) {
        return new SettlementLiquidationRecord(settlementId, operationId, next, reason, createdTick,
                Math.max(tick, updatedTick), snapshot, snapshotChecksum, batches, count, finalizedTick,
                nextMessage);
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
            if (tag.contains("snapshot")) {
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
            SettlementLiquidationRecord record = new SettlementLiquidationRecord(
                    tag.getUUID("settlementId"), tag.getUUID("operationId"), state,
                    tag.contains("reason", Tag.TAG_STRING) ? tag.getString("reason") : "",
                    tag.contains("createdTick", Tag.TAG_LONG) ? tag.getLong("createdTick") : 0L,
                    tag.contains("updatedTick", Tag.TAG_LONG) ? tag.getLong("updatedTick") : 0L,
                    snapshot, expectedChecksum, batches,
                    tag.contains("materializedBatches", Tag.TAG_INT) ? tag.getInt("materializedBatches") : 0,
                    tag.contains("finalizedTick", Tag.TAG_LONG) ? tag.getLong("finalizedTick") : 0L,
                    tag.contains("message", Tag.TAG_STRING) ? tag.getString("message") : "");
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