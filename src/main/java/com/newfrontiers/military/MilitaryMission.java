// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Persistent military mission. Supply quantities are reserved against the existing settlement
 * {@code StockLedger} and consumed on dispatch; no parallel inventory or currency is created.
 */
public record MilitaryMission(
        UUID id,
        UUID organizationId,
        UUID settlementId,
        String type,
        ResourceKey<Level> dimension,
        BlockPos area,
        int radius,
        UUID targetSettlementId,
        Map<ItemResource, Long> supplies,
        boolean suppliesReserved,
        boolean suppliesConsumed,
        MilitaryMissionStatus status,
        List<UUID> observedHostileIds,
        int hostilesSeen,
        int shots,
        int hits,
        int kills,
        long createdGameTime,
        long updatedGameTime,
        long startedGameTime,
        long completedGameTime,
        String message) {

    public static final int MAX_OBSERVED_HOSTILES = 32;

    public MilitaryMission {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(settlementId, "settlementId");
        type = type == null || type.isBlank() ? "DEFENSE" : type.trim().toUpperCase(java.util.Locale.ROOT);
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(status, "status");
        if (radius <= 0 || radius > 128) {
            throw new IllegalArgumentException("mission radius must be between 1 and 128");
        }
        supplies = copy(supplies);
        observedHostileIds = observedHostileIds == null ? List.of()
                : List.copyOf(observedHostileIds.subList(0, Math.min(observedHostileIds.size(),
                        MAX_OBSERVED_HOSTILES)));
        if (hostilesSeen < 0 || shots < 0 || hits < 0 || kills < 0 || createdGameTime < 0L
                || updatedGameTime < 0L || startedGameTime < 0L || completedGameTime < 0L) {
            throw new IllegalArgumentException("mission counters must not be negative");
        }
        message = message == null ? "" : message;
    }

    private static Map<ItemResource, Long> copy(Map<ItemResource, Long> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                throw new IllegalArgumentException("mission supply quantities must be positive");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return Map.copyOf(copy);
    }

    public MilitaryMission transition(MilitaryMissionStatus next, long gameTime, String nextMessage) {
        return transition(next, gameTime, nextMessage, false);
    }

    public MilitaryMission transition(MilitaryMissionStatus next, long gameTime, String nextMessage,
            boolean allowSame) {
        if (next != status && !status.canTransitionTo(next)) {
            throw new IllegalStateException("mission " + id + " cannot transition from " + status
                    + " to " + next);
        }
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, suppliesReserved, suppliesConsumed, next, observedHostileIds,
                hostilesSeen, shots, hits, kills, createdGameTime, Math.max(gameTime, updatedGameTime),
                startedGameTime, next.isTerminal() ? Math.max(gameTime, createdGameTime) : completedGameTime,
                nextMessage);
    }

    public MilitaryMission withReservation(boolean reserved, MilitaryMissionStatus next,
            long gameTime, String nextMessage) {
        if (next != status && !status.canTransitionTo(next)) {
            throw new IllegalStateException("mission " + id + " cannot transition from " + status
                    + " to " + next);
        }
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, reserved, suppliesConsumed, next, observedHostileIds,
                hostilesSeen, shots, hits, kills, createdGameTime, Math.max(gameTime, updatedGameTime),
                startedGameTime, completedGameTime, nextMessage);
    }

    public MilitaryMission withConsumption(boolean consumed, MilitaryMissionStatus next, long gameTime,
            long started, String nextMessage) {
        if (next != status && !status.canTransitionTo(next)) {
            throw new IllegalStateException("mission " + id + " cannot transition from " + status
                    + " to " + next);
        }
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, suppliesReserved, consumed, next, observedHostileIds,
                hostilesSeen, shots, hits, kills, createdGameTime, Math.max(gameTime, updatedGameTime),
                started > 0L ? started : startedGameTime, completedGameTime, nextMessage);
    }

    public MilitaryMission withSupplyFlags(boolean reserved, boolean consumed,
            MilitaryMissionStatus next, long gameTime, String nextMessage) {
        if (next != status && !status.canTransitionTo(next)) {
            throw new IllegalStateException("mission " + id + " cannot transition from " + status
                    + " to " + next);
        }
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, reserved, consumed, next, observedHostileIds,
                hostilesSeen, shots, hits, kills, createdGameTime, Math.max(gameTime, updatedGameTime),
                startedGameTime, completedGameTime, nextMessage);
    }

    public MilitaryMission withObservation(List<UUID> hostileIds, int seenCount, long gameTime,
            String nextMessage) {
        List<UUID> merged = new ArrayList<>(observedHostileIds);
        for (UUID hostile : hostileIds) {
            if (!merged.contains(hostile) && merged.size() < MAX_OBSERVED_HOSTILES) {
                merged.add(hostile);
            }
        }
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, suppliesReserved, suppliesConsumed, status, merged,
                Math.max(hostilesSeen, seenCount), shots, hits, kills, createdGameTime,
                Math.max(gameTime, updatedGameTime), startedGameTime, completedGameTime, nextMessage);
    }

    public MilitaryMission withCounters(int nextShots, int nextHits, int nextKills, long gameTime) {
        return new MilitaryMission(id, organizationId, settlementId, type, dimension, area, radius,
                targetSettlementId, supplies, suppliesReserved, suppliesConsumed, status,
                observedHostileIds, hostilesSeen, Math.max(shots, nextShots), Math.max(hits, nextHits),
                Math.max(kills, nextKills), createdGameTime, Math.max(gameTime, updatedGameTime),
                startedGameTime, completedGameTime, message);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("organizationId", organizationId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("type", type);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("area", area.asLong());
        tag.putInt("radius", radius);
        if (targetSettlementId != null) {
            tag.putUUID("targetSettlementId", targetSettlementId);
        }
        ListTag supplyList = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : supplies.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.put("resource", entry.getKey().toTag());
            item.putLong("amount", entry.getValue());
            supplyList.add(item);
        }
        tag.put("supplies", supplyList);
        tag.putBoolean("suppliesReserved", suppliesReserved);
        tag.putBoolean("suppliesConsumed", suppliesConsumed);
        tag.putString("status", status.name());
        ListTag hostileList = new ListTag();
        for (UUID hostile : observedHostileIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", hostile);
            hostileList.add(entry);
        }
        tag.put("observedHostiles", hostileList);
        tag.putInt("hostilesSeen", hostilesSeen);
        tag.putInt("shots", shots);
        tag.putInt("hits", hits);
        tag.putInt("kills", kills);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putLong("startedGameTime", startedGameTime);
        tag.putLong("completedGameTime", completedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static MilitaryMission fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("military mission identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("military mission dimension is invalid");
            }
            Map<ItemResource, Long> supplies = new LinkedHashMap<>();
            ListTag supplyList = tag.getList("supplies", 10);
            for (int index = 0; index < supplyList.size(); index++) {
                CompoundTag item = supplyList.getCompound(index);
                ItemResource resource = ItemResource.fromTag(item.getCompound("resource"));
                long amount = item.getLong("amount");
                if (supplies.putIfAbsent(resource, amount) != null) {
                    throw new SettlementDataException("duplicate mission supply resource: " + resource);
                }
            }
            List<UUID> hostiles = new ArrayList<>();
            ListTag hostileList = tag.getList("observedHostiles", 10);
            for (int index = 0; index < hostileList.size(); index++) {
                CompoundTag entry = hostileList.getCompound(index);
                if (entry.hasUUID("id")) {
                    hostiles.add(entry.getUUID("id"));
                }
            }
            return new MilitaryMission(tag.getUUID("id"), tag.getUUID("organizationId"),
                    tag.getUUID("settlementId"), tag.getString("type"),
                    ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(tag.getLong("area")),
                    tag.getInt("radius"),
                    tag.hasUUID("targetSettlementId") ? tag.getUUID("targetSettlementId") : null,
                    supplies, tag.getBoolean("suppliesReserved"), tag.getBoolean("suppliesConsumed"),
                    MilitaryMissionStatus.valueOf(tag.getString("status")), hostiles,
                    tag.getInt("hostilesSeen"), tag.getInt("shots"), tag.getInt("hits"),
                    tag.getInt("kills"), tag.getLong("createdGameTime"), tag.getLong("updatedGameTime"),
                    tag.getLong("startedGameTime"), tag.getLong("completedGameTime"),
                    tag.getString("message"));
        } catch (EconomyDataException e) {
            throw new SettlementDataException("malformed military mission resource: " + e.getMessage(), e);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed military mission: " + e.getMessage(), e);
        }
    }
}
