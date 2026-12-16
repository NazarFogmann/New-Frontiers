// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Persistent physical cargo manifest for one railway assignment.
 *
 * <p>No quantity is considered delivered without physical destination evidence. Requested, reserved,
 * physically loaded, and physically unloaded quantities are distinct.</p>
 */
public record CargoManifest(
        UUID id,
        UUID requestId,
        UUID sourceStationId,
        UUID destinationStationId,
        ItemResource resource,
        int requestedQuantity,
        int reservedQuantity,
        int loadedQuantity,
        int deliveredQuantity,
        RailwayCargoState state,
        UUID trainId,
        String packageAddress,
        int packageOrderId,
        long createdTick,
        long updatedTick,
        String message) {

    public CargoManifest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(sourceStationId, "sourceStationId");
        Objects.requireNonNull(destinationStationId, "destinationStationId");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(state, "state");
        if (requestedQuantity <= 0) {
            throw new IllegalArgumentException("manifest requested quantity must be positive");
        }
        if (reservedQuantity < 0 || loadedQuantity < 0 || deliveredQuantity < 0) {
            throw new IllegalArgumentException("manifest quantities must not be negative");
        }
        if (reservedQuantity > requestedQuantity || loadedQuantity > requestedQuantity
                || deliveredQuantity > loadedQuantity || deliveredQuantity > requestedQuantity) {
            throw new IllegalArgumentException("manifest quantity invariant violated");
        }
        if (state == RailwayCargoState.DELIVERED && deliveredQuantity != requestedQuantity) {
            throw new IllegalArgumentException("a delivered manifest must deliver the full quantity");
        }
        if (state == RailwayCargoState.PARTIALLY_DELIVERED
                && (deliveredQuantity <= 0 || deliveredQuantity >= requestedQuantity)) {
            throw new IllegalArgumentException("partial delivery must be between one and requested-1");
        }
        if (packageAddress == null || packageAddress.isBlank()) {
            throw new IllegalArgumentException("manifest package address is required");
        }
        if (packageOrderId < 0) {
            throw new IllegalArgumentException("manifest package order id must not be negative");
        }
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid manifest ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("manifest message is too long");
        }
    }

    public int remaining() {
        return Math.max(0, requestedQuantity - deliveredQuantity);
    }

    public CargoManifest withState(RailwayCargoState next, long tick, String newMessage) {
        if (!state.canTransitionTo(next)) {
            throw new IllegalStateException("invalid cargo transition " + state + " -> " + next);
        }
        return new CargoManifest(id, requestId, sourceStationId, destinationStationId, resource,
                requestedQuantity, reservedQuantity, loadedQuantity, deliveredQuantity, next, trainId,
                packageAddress, packageOrderId, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public CargoManifest withQuantities(int reserved, int loaded, int delivered, long tick,
            String newMessage) {
        return new CargoManifest(id, requestId, sourceStationId, destinationStationId, resource,
                requestedQuantity, reserved, loaded, delivered, state, trainId, packageAddress,
                packageOrderId, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public CargoManifest withTrain(UUID nextTrainId, long tick, String newMessage) {
        return new CargoManifest(id, requestId, sourceStationId, destinationStationId, resource,
                requestedQuantity, reservedQuantity, loadedQuantity, deliveredQuantity, state, nextTrainId,
                packageAddress, packageOrderId, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("requestId", requestId);
        tag.putUUID("sourceStationId", sourceStationId);
        tag.putUUID("destinationStationId", destinationStationId);
        tag.put("resource", resource.toTag());
        tag.putInt("requested", requestedQuantity);
        tag.putInt("reserved", reservedQuantity);
        tag.putInt("loaded", loadedQuantity);
        tag.putInt("delivered", deliveredQuantity);
        tag.putString("state", state.name());
        if (trainId != null) {
            tag.putUUID("trainId", trainId);
        }
        tag.putString("packageAddress", packageAddress);
        tag.putInt("packageOrderId", packageOrderId);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static CargoManifest fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("cargo manifest tag is missing");
        }
        try {
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(tag.getCompound("resource"));
            } catch (EconomyDataException e) {
                throw new SettlementDataException("invalid manifest resource", e);
            }
            UUID trainId = tag.contains("trainId", Tag.TAG_INT_ARRAY) ? tag.getUUID("trainId") : null;
            return new CargoManifest(tag.getUUID("id"), tag.getUUID("requestId"),
                    tag.getUUID("sourceStationId"), tag.getUUID("destinationStationId"), resource,
                    tag.getInt("requested"), tag.getInt("reserved"), tag.getInt("loaded"),
                    tag.getInt("delivered"), RailwayCargoState.parse(tag.getString("state")), trainId,
                    tag.getString("packageAddress"), tag.getInt("packageOrderId"),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed cargo manifest: " + e.getMessage(), e);
        }
    }
}
