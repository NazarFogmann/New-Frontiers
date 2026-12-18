// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * Persistent virtual crew record bound to a vehicle/mortar record. It has no entity, job or
 * independent lifecycle and maps to one of the vehicle's actual SW seat slots.
 */
public record VirtualCrewMember(UUID id, int seatIndex, String role) {
    public VirtualCrewMember {
        Objects.requireNonNull(id, "id");
        if (seatIndex < 0 || seatIndex > 63) {
            throw new IllegalArgumentException("crew seat index must be in [0, 63]");
        }
        role = normalizeRole(role);
        if (role.isEmpty()) {
            throw new IllegalArgumentException("crew role is required");
        }
    }

    public static String normalizeRole(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putInt("seatIndex", seatIndex);
        tag.putString("role", role);
        return tag;
    }

    public static VirtualCrewMember fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("virtual crew member identity is missing");
        }
        try {
            return new VirtualCrewMember(tag.getUUID("id"), tag.getInt("seatIndex"),
                    tag.getString("role"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed virtual crew member: " + e.getMessage(), e);
        }
    }
}
