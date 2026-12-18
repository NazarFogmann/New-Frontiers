// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Bounded audit receipt for one real ammunition item transfer from a forward headquarters. */
public record MilitarySupplyReceipt(
        UUID id,
        UUID headquartersId,
        UUID missionId,
        UUID vehicleId,
        UUID entityId,
        String settlementId,
        String ammoId,
        int quantity,
        long gameTime,
        String detail) {

    public MilitarySupplyReceipt {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(headquartersId, "headquartersId");
        Objects.requireNonNull(missionId, "missionId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(entityId, "entityId");
        settlementId = settlementId == null ? "" : settlementId;
        ammoId = ammoId == null ? "" : ammoId;
        if (!SuperbWarfareAdapter.VERIFIED_AMMUNITION_IDS.contains(ammoId)) {
            throw new IllegalArgumentException("supply receipt ammunition id is not verified SW ammunition");
        }
        if (quantity <= 0 || gameTime < 0L) {
            throw new IllegalArgumentException("supply receipt requires positive ammo quantity and time");
        }
        try {
            UUID.fromString(settlementId);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("supply receipt settlement id is invalid");
        }
        detail = detail == null ? "" : detail;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("headquartersId", headquartersId);
        tag.putUUID("missionId", missionId);
        tag.putUUID("vehicleId", vehicleId);
        tag.putUUID("entityId", entityId);
        tag.putString("settlementId", settlementId);
        tag.putString("ammoId", ammoId);
        tag.putInt("quantity", quantity);
        tag.putLong("gameTime", gameTime);
        tag.putString("detail", detail);
        return tag;
    }

    public static MilitarySupplyReceipt fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("headquartersId")
                || !tag.hasUUID("missionId") || !tag.hasUUID("vehicleId") || !tag.hasUUID("entityId")) {
            throw new SettlementDataException("supply receipt identity is missing");
        }
        try {
            return new MilitarySupplyReceipt(tag.getUUID("id"), tag.getUUID("headquartersId"),
                    tag.getUUID("missionId"), tag.getUUID("vehicleId"), tag.getUUID("entityId"),
                    tag.getString("settlementId"), tag.getString("ammoId"), tag.getInt("quantity"),
                    tag.getLong("gameTime"), tag.getString("detail"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed supply receipt: " + e.getMessage(), e);
        }
    }
}
