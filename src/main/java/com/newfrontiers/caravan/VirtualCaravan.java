// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.caravan;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/**
 * Persistent virtual overland caravan.
 *
 * <p>A caravan is a pure simulation record. It never spawns an entity, never loads a chunk and is
 * never used for railway traffic. Cargo is removed from the origin ledger by the dispatch
 * transaction (whose id is stored as provenance) and credited to the destination by a deterministic
 * arrival transaction id, so replaying dispatch, arrival, refund or recovery cannot duplicate cargo.</p>
 */
public record VirtualCaravan(
        UUID id,
        UUID originSettlementId,
        UUID destinationSettlementId,
        UUID ownerSettlementId,
        Map<ItemResource, Long> cargo,
        UUID provenanceTransactionId,
        int distanceBlocks,
        long progressMilliblocks,
        long totalMilliblocks,
        int speedMilliblocksPerTick,
        CaravanStatus status,
        String recoveryTarget,
        long createdGameTime,
        long updatedGameTime,
        long completedGameTime,
        String message) {

    public VirtualCaravan {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(originSettlementId, "originSettlementId");
        Objects.requireNonNull(destinationSettlementId, "destinationSettlementId");
        Objects.requireNonNull(ownerSettlementId, "ownerSettlementId");
        Objects.requireNonNull(provenanceTransactionId, "provenanceTransactionId");
        Objects.requireNonNull(status, "status");
        cargo = copy(cargo);
        if (cargo.isEmpty()) {
            throw new IllegalArgumentException("caravan cargo must not be empty");
        }
        if (distanceBlocks <= 0 || totalMilliblocks < 0L || progressMilliblocks < 0L
                || speedMilliblocksPerTick <= 0 || createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("invalid caravan travel parameters");
        }
        if (progressMilliblocks > totalMilliblocks) {
            progressMilliblocks = totalMilliblocks;
        }
        if (completedGameTime < 0L) {
            throw new IllegalArgumentException("caravan completion time must not be negative");
        }
        recoveryTarget = recoveryTarget == null ? "" : recoveryTarget;
        message = message == null ? "" : message;
    }

    private static Map<ItemResource, Long> copy(Map<ItemResource, Long> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                throw new IllegalArgumentException("invalid caravan cargo quantity");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return Map.copyOf(copy);
    }

    public boolean active() {
        return status == CaravanStatus.IN_TRANSIT || status == CaravanStatus.RECOVERY_REQUIRED;
    }

    public VirtualCaravan advanced(long progress, long gameTime) {
        long clamped = Math.max(0L, Math.min(progress, totalMilliblocks));
        return new VirtualCaravan(id, originSettlementId, destinationSettlementId, ownerSettlementId,
                cargo, provenanceTransactionId, distanceBlocks, clamped, totalMilliblocks,
                speedMilliblocksPerTick, status, recoveryTarget, createdGameTime,
                Math.max(gameTime, updatedGameTime), completedGameTime, message);
    }

    public VirtualCaravan withStatus(CaravanStatus next, long gameTime, String nextMessage) {
        boolean terminal = !next.active();
        return new VirtualCaravan(id, originSettlementId, destinationSettlementId, ownerSettlementId,
                cargo, provenanceTransactionId, distanceBlocks, progressMilliblocks, totalMilliblocks,
                speedMilliblocksPerTick, next, "", createdGameTime, Math.max(gameTime, updatedGameTime),
                terminal ? Math.max(gameTime, createdGameTime) : completedGameTime, nextMessage);
    }

    public VirtualCaravan recovery(String target, long gameTime, String nextMessage) {
        return new VirtualCaravan(id, originSettlementId, destinationSettlementId, ownerSettlementId,
                cargo, provenanceTransactionId, distanceBlocks, progressMilliblocks, totalMilliblocks,
                speedMilliblocksPerTick, CaravanStatus.RECOVERY_REQUIRED, target, createdGameTime,
                Math.max(gameTime, updatedGameTime), completedGameTime, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("origin", originSettlementId);
        tag.putUUID("destination", destinationSettlementId);
        tag.putUUID("owner", ownerSettlementId);
        ListTag cargoList = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : cargo.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.put("resource", entry.getKey().toTag());
            item.putLong("amount", entry.getValue());
            cargoList.add(item);
        }
        tag.put("cargo", cargoList);
        tag.putUUID("provenanceTransaction", provenanceTransactionId);
        tag.putInt("distanceBlocks", distanceBlocks);
        tag.putLong("progressMilliblocks", progressMilliblocks);
        tag.putLong("totalMilliblocks", totalMilliblocks);
        tag.putInt("speedMilliblocksPerTick", speedMilliblocksPerTick);
        tag.putString("status", status.name());
        tag.putString("recoveryTarget", recoveryTarget);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putLong("completedGameTime", completedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static VirtualCaravan fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("caravan tag is missing its id");
        }
        try {
            Map<ItemResource, Long> cargo = new LinkedHashMap<>();
            ListTag list = tag.getList("cargo", 10);
            for (int index = 0; index < list.size(); index++) {
                CompoundTag item = list.getCompound(index);
                ItemResource resource = ItemResource.fromTag(item.getCompound("resource"));
                long amount = item.getLong("amount");
                if (cargo.putIfAbsent(resource, amount) != null) {
                    throw new SettlementDataException("duplicate caravan cargo resource: " + resource);
                }
            }
            return new VirtualCaravan(tag.getUUID("id"), tag.getUUID("origin"),
                    tag.getUUID("destination"), tag.getUUID("owner"), cargo,
                    tag.getUUID("provenanceTransaction"), tag.getInt("distanceBlocks"),
                    tag.getLong("progressMilliblocks"), tag.getLong("totalMilliblocks"),
                    tag.getInt("speedMilliblocksPerTick"),
                    CaravanStatus.valueOf(tag.getString("status")), tag.getString("recoveryTarget"),
                    tag.getLong("createdGameTime"), tag.getLong("updatedGameTime"),
                    tag.getLong("completedGameTime"), tag.getString("message"));
        } catch (EconomyDataException e) {
            throw new SettlementDataException("malformed caravan resource: " + e.getMessage(), e);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed caravan: " + e.getMessage(), e);
        }
    }
}
