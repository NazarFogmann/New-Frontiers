// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Immutable, extensible NPC need values.
 *
 * <p>All known needs are always present. Missing values on load use the need's initial value for
 * forward/backward compatibility; unknown need ids in stored data are ignored rather than treated
 * as corruption. Values are clamped to the declared range by construction helpers; direct record
 * construction rejects out-of-range values.</p>
 */
public record NpcNeeds(Map<NpcNeed, Integer> values) {
    public NpcNeeds {
        EnumMap<NpcNeed, Integer> copy = new EnumMap<>(NpcNeed.class);
        for (NpcNeed need : NpcNeed.values()) {
            Integer value = values == null ? null : values.get(need);
            int resolved = value == null ? need.initial() : value;
            if (resolved < need.min() || resolved > need.max()) {
                throw new IllegalArgumentException(
                        "need " + need.id() + " must be in [" + need.min() + ", " + need.max() + "]");
            }
            copy.put(need, resolved);
        }
        values = Collections.unmodifiableMap(copy);
    }

    public static NpcNeeds initial() {
        EnumMap<NpcNeed, Integer> values = new EnumMap<>(NpcNeed.class);
        for (NpcNeed need : NpcNeed.values()) {
            values.put(need, need.initial());
        }
        return new NpcNeeds(values);
    }

    public int get(NpcNeed need) {
        Integer value = values.get(need);
        return value == null ? need.initial() : value;
    }

    public NpcNeeds with(NpcNeed need, int value) {
        EnumMap<NpcNeed, Integer> copy = new EnumMap<>(values);
        copy.put(need, need.clamp(value));
        return new NpcNeeds(copy);
    }

    /** Applies the configured per-day decay over the given number of ticks. */
    public NpcNeeds decayOver(long ticks) {
        if (ticks <= 0L) {
            return this;
        }
        EnumMap<NpcNeed, Integer> copy = new EnumMap<>(values);
        for (NpcNeed need : NpcNeed.values()) {
            long loss;
            try {
                loss = Math.multiplyExact(ticks, (long) need.decayPerDay()) / NpcNeed.TICKS_PER_DAY;
            } catch (ArithmeticException e) {
                loss = need.max();
            }
            copy.put(need, need.clamp((int) Math.max(need.min(), get(need) - loss)));
        }
        return new NpcNeeds(copy);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        for (NpcNeed need : NpcNeed.values()) {
            tag.putInt(need.id(), get(need));
        }
        return tag;
    }

    public static NpcNeeds fromTag(CompoundTag tag) throws NpcDataException {
        EnumMap<NpcNeed, Integer> values = new EnumMap<>(NpcNeed.class);
        for (NpcNeed need : NpcNeed.values()) {
            int value = need.initial();
            if (tag != null && tag.contains(need.id())) {
                if (!tag.contains(need.id(), Tag.TAG_INT)) {
                    throw new NpcDataException("need " + need.id() + " is not an integer");
                }
                value = tag.getInt(need.id());
            }
            if (value < need.min() || value > need.max()) {
                throw new NpcDataException("need " + need.id() + " is out of range: " + value);
            }
            values.put(need, value);
        }
        return new NpcNeeds(values);
    }
}
