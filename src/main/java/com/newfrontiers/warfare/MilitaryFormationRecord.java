// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.settlement.SettlementDataException;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;

public record MilitaryFormationRecord(
        UUID id,
        ResourceLocation factionId,
        UUID homeSettlementId,
        FormationType type,
        FormationStatus status,
        List<FormationMember> members,
        List<UUID> vehicleIds,
        List<UUID> artilleryIds,
        FormationCommand currentCommand,
        UUID currentCampaignId,
        UUID targetSettlementId,
        BlockPos targetPosition,
        int casualties,
        int lostVehicles,
        long createdTick,
        long updatedTick,
        String message) {

    public enum FormationType {
        INFANTRY,
        MECHANIZED,
        ARMOR,
        ARTILLERY,
        GARRISON,
        MIXED
    }

    public enum FormationStatus {
        FORMING,
        ACTIVE,
        MOBILIZED,
        ENGAGED,
        RETREATING,
        DISBANDED,
        DESTROYED
    }

    public enum FormationCommand {
        NONE,
        MOVE,
        ATTACK,
        DEFEND,
        HOLD,
        CAPTURE,
        RETREAT,
        RESUPPLY,
        MAINTAIN
    }

    public record FormationMember(UUID npcId, String role, String originalProfession, long joinedTick) {
        public FormationMember {
            Objects.requireNonNull(npcId, "npcId");
            role = role == null || role.isBlank() ? "INFANTRY" : role.trim().toUpperCase(java.util.Locale.ROOT);
            originalProfession = originalProfession == null ? "" : originalProfession;
            if (joinedTick < 0L) {
                throw new IllegalArgumentException("joinedTick must not be negative");
            }
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("npcId", npcId);
            tag.putString("role", role);
            tag.putString("originalProfession", originalProfession);
            tag.putLong("joinedTick", joinedTick);
            return tag;
        }

        public static FormationMember fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null || !tag.hasUUID("npcId")) {
                throw new SettlementDataException("formation member identity is missing");
            }
            try {
                return new FormationMember(tag.getUUID("npcId"), tag.getString("role"),
                        tag.getString("originalProfession"), tag.getLong("joinedTick"));
            } catch (RuntimeException e) {
                throw new SettlementDataException("malformed formation member: " + e.getMessage(), e);
            }
        }
    }

    public MilitaryFormationRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(factionId, "factionId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(currentCommand, "currentCommand");
        members = members == null ? List.of() : List.copyOf(members);
        vehicleIds = vehicleIds == null ? List.of() : List.copyOf(vehicleIds);
        artilleryIds = artilleryIds == null ? List.of() : List.copyOf(artilleryIds);
        if (homeSettlementId == null) {
            throw new IllegalArgumentException("homeSettlementId is required");
        }
        if (targetPosition == null) {
            throw new IllegalArgumentException("targetPosition is required");
        }
        if (casualties < 0 || lostVehicles < 0 || createdTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("formation counters/ticks must not be negative");
        }
        message = message == null ? "" : message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("factionId", factionId.toString());
        tag.putUUID("homeSettlementId", homeSettlementId);
        tag.putString("type", type.name());
        tag.putString("status", status.name());
        ListTag memberList = new ListTag();
        for (FormationMember member : members) {
            memberList.add(member.toTag());
        }
        tag.put("members", memberList);
        ListTag vehicles = new ListTag();
        for (UUID id : vehicleIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", id);
            vehicles.add(entry);
        }
        tag.put("vehicles", vehicles);
        ListTag artillery = new ListTag();
        for (UUID id : artilleryIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", id);
            artillery.add(entry);
        }
        tag.put("artillery", artillery);
        tag.putString("currentCommand", currentCommand.name());
        if (currentCampaignId != null) {
            tag.putUUID("currentCampaignId", currentCampaignId);
        }
        if (targetSettlementId != null) {
            tag.putUUID("targetSettlementId", targetSettlementId);
        }
        tag.putLong("targetPosition", targetPosition.asLong());
        tag.putInt("casualties", casualties);
        tag.putInt("lostVehicles", lostVehicles);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static MilitaryFormationRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("homeSettlementId")) {
            throw new SettlementDataException("military formation identity is missing");
        }
        try {
            List<FormationMember> members = new ArrayList<>();
            for (int i = 0; i < tag.getList("members", 10).size(); i++) {
                members.add(FormationMember.fromTag(tag.getList("members", 10).getCompound(i)));
            }
            List<UUID> vehicles = new ArrayList<>();
            for (int i = 0; i < tag.getList("vehicles", 10).size(); i++) {
                vehicles.add(tag.getList("vehicles", 10).getCompound(i).getUUID("id"));
            }
            List<UUID> artillery = new ArrayList<>();
            for (int i = 0; i < tag.getList("artillery", 10).size(); i++) {
                artillery.add(tag.getList("artillery", 10).getCompound(i).getUUID("id"));
            }
            ResourceLocation faction = ResourceLocation.tryParse(tag.getString("factionId"));
            if (faction == null) {
                throw new SettlementDataException("military formation faction is invalid");
            }
            return new MilitaryFormationRecord(tag.getUUID("id"), faction,
                    tag.getUUID("homeSettlementId"),
                    FormationType.valueOf(tag.getString("type")),
                    FormationStatus.valueOf(tag.getString("status")), members, vehicles, artillery,
                    FormationCommand.valueOf(tag.getString("currentCommand")),
                    tag.hasUUID("currentCampaignId") ? tag.getUUID("currentCampaignId") : null,
                    tag.hasUUID("targetSettlementId") ? tag.getUUID("targetSettlementId") : null,
                    BlockPos.of(tag.getLong("targetPosition")), tag.getInt("casualties"),
                    tag.getInt("lostVehicles"), tag.getLong("createdTick"), tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed military formation: " + e.getMessage(), e);
        }
    }
}
