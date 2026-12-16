// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/**
 * Ordered directional reputation key: the standing {@code from} holds toward {@code to}.
 *
 * <p>Unlike bilateral diplomatic relations, reputation is directional and is not symmetric by
 * construction. Self-standing is implicit and is never stored.</p>
 */
public record ReputationKey(ResourceLocation from, ResourceLocation to) implements Comparable<ReputationKey> {
    public ReputationKey {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
    }

    public static ReputationKey of(ResourceLocation from, ResourceLocation to) {
        return new ReputationKey(from, to);
    }

    public boolean isSelf() {
        return from.equals(to);
    }

    @Override
    public int compareTo(ReputationKey other) {
        int result = from.toString().compareTo(other.from.toString());
        return result != 0 ? result : to.toString().compareTo(other.to.toString());
    }

    public String display() {
        return from + " -> " + to;
    }
}
