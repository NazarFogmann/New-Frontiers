// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * One persisted claim on physical items in a real container for a construction project.
 *
 * <p>Reservations are soft claims only: items stay in their source container until the executor
 * extracts them one at a time for an actual block placement. A reservation prevents another project
 * from reserving the same physical items until it is consumed, released or cancelled.</p>
 */
public record MaterialReservation(BlockPos source, ItemResource resource, int amount) {
    public MaterialReservation {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(resource, "resource");
        if (amount <= 0) {
            throw new IllegalArgumentException("reservation amount must be positive");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("source", source.asLong());
        tag.put("resource", resource.toTag());
        tag.putInt("amount", amount);
        return tag;
    }

    public static MaterialReservation fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            if (tag == null || !tag.contains("source", Tag.TAG_LONG)
                    || !tag.contains("resource", Tag.TAG_COMPOUND)
                    || !tag.contains("amount", Tag.TAG_INT)) {
                throw new ConstructionDataException("malformed material reservation");
            }
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(tag.getCompound("resource"));
            } catch (com.newfrontiers.economy.EconomyDataException e) {
                throw new ConstructionDataException("invalid reservation resource", e);
            }
            int amount = tag.getInt("amount");
            if (amount <= 0) {
                throw new ConstructionDataException("material reservation amount must be positive");
            }
            return new MaterialReservation(BlockPos.of(tag.getLong("source")), resource, amount);
        } catch (ConstructionDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed material reservation: " + e.getMessage(), e);
        }
    }
}
