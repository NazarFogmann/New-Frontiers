// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

public record FactionDoctrineRecord(
        UUID id,
        ResourceLocation factionId,
        Doctrine doctrine,
        long updatedTick,
        String message) {

    public enum Doctrine {
        DEFENSIVE,
        BALANCED,
        AGGRESSIVE
    }

    public FactionDoctrineRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(factionId, "factionId");
        Objects.requireNonNull(doctrine, "doctrine");
        if (updatedTick < 0L) throw new IllegalArgumentException("updatedTick must not be negative");
        message = message == null ? "" : message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("factionId", factionId.toString());
        tag.putString("doctrine", doctrine.name());
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static FactionDoctrineRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("faction doctrine identity is missing");
        }
        try {
            ResourceLocation faction = ResourceLocation.tryParse(tag.getString("factionId"));
            if (faction == null) throw new SettlementDataException("faction doctrine faction is invalid");
            return new FactionDoctrineRecord(tag.getUUID("id"), faction,
                    Doctrine.valueOf(tag.getString("doctrine")), tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed faction doctrine: " + e.getMessage(), e);
        }
    }
}
