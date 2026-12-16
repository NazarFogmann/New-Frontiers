// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable persisted logical connection between two waypoints.
 *
 * <p>An edge expresses graph connectivity only. It never creates a road, railway, bridge, station
 * or vehicle, and it does not prove that any physical transport can traverse the route. Phase 6
 * deliberately rejects cross-dimension connections: the logical model can represent them later, but
 * no current transport integration can service them.</p>
 */
public record NetworkConnection(
        UUID id,
        UUID source,
        UUID destination,
        ResourceLocation mode,
        boolean bidirectional,
        boolean enabled,
        double cost,
        int capacity,
        long travelTimeTicks,
        String restrictions,
        long createdTick) {

    public static final int MAX_RESTRICTIONS_LENGTH = 256;

    public NetworkConnection {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(mode, "mode");
        if (source.equals(destination)) {
            throw new IllegalArgumentException("a connection must not be a self-connection");
        }
        if (!Double.isFinite(cost) || cost <= 0.0) {
            throw new IllegalArgumentException("connection cost must be finite and greater than zero");
        }
        if (capacity < 0) {
            throw new IllegalArgumentException("connection capacity must not be negative");
        }
        if (travelTimeTicks < 0) {
            throw new IllegalArgumentException("connection travel time must not be negative");
        }
        if (createdTick < 0) {
            throw new IllegalArgumentException("connection tick must not be negative");
        }
        restrictions = restrictions == null ? "" : restrictions;
        if (restrictions.length() > MAX_RESTRICTIONS_LENGTH) {
            throw new IllegalArgumentException("connection restrictions exceed " + MAX_RESTRICTIONS_LENGTH
                    + " characters");
        }
        if (restrictions.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("connection restrictions must not contain control characters");
        }
    }

    /** A canonical duplicate key independent of insertion order for bidirectional edges. */
    public String connectionKey() {
        String a = source.toString();
        String b = destination.toString();
        if (bidirectional && a.compareTo(b) > 0) {
            String swap = a;
            a = b;
            b = swap;
        }
        return (bidirectional ? "both|" : "directed|") + a + "|" + b + "|" + mode;
    }

    public boolean connects(UUID from, UUID to) {
        if (from == null || to == null) {
            return false;
        }
        if (from.equals(source) && to.equals(destination)) {
            return true;
        }
        return bidirectional && from.equals(destination) && to.equals(source);
    }

    public NetworkConnection withEnabled(boolean nextEnabled) {
        return new NetworkConnection(id, source, destination, mode, bidirectional, nextEnabled, cost,
                capacity, travelTimeTicks, restrictions, createdTick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("source", source);
        tag.putUUID("destination", destination);
        tag.putString("mode", mode.toString());
        tag.putBoolean("bidirectional", bidirectional);
        tag.putBoolean("enabled", enabled);
        tag.putDouble("cost", cost);
        tag.putInt("capacity", capacity);
        tag.putLong("travelTimeTicks", travelTimeTicks);
        tag.putString("restrictions", restrictions);
        tag.putLong("createdTick", createdTick);
        return tag;
    }

    public static NetworkConnection fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("network connection tag is missing");
        }
        try {
            ResourceLocation mode = ResourceLocation.tryParse(tag.getString("mode"));
            if (mode == null) {
                throw new SettlementDataException("invalid transport mode id");
            }
            return new NetworkConnection(
                    tag.getUUID("id"),
                    tag.getUUID("source"),
                    tag.getUUID("destination"),
                    mode,
                    tag.getBoolean("bidirectional"),
                    tag.getBoolean("enabled"),
                    tag.getDouble("cost"),
                    tag.getInt("capacity"),
                    tag.getLong("travelTimeTicks"),
                    tag.getString("restrictions"),
                    tag.getLong("createdTick"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed network connection: " + e.getMessage(), e);
        }
    }
}
