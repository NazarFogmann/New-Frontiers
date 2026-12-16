// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Unordered bilateral political-bloc pair, canonically ordered by id string. */
public record DiplomacyKey(ResourceLocation first, ResourceLocation second) implements Comparable<DiplomacyKey> {
    public DiplomacyKey {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (first.toString().compareTo(second.toString()) > 0) {
            ResourceLocation swap = first;
            first = second;
            second = swap;
        }
    }

    public static DiplomacyKey of(ResourceLocation a, ResourceLocation b) {
        return new DiplomacyKey(a, b);
    }

    public boolean isSelfPair() {
        return first.equals(second);
    }

    @Override
    public int compareTo(DiplomacyKey other) {
        int result = first.toString().compareTo(other.first.toString());
        return result != 0 ? result : second.toString().compareTo(other.second.toString());
    }

    public String display() {
        return first + " <-> " + second;
    }
}
