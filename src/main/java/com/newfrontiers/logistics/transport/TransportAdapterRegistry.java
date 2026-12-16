// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics.transport;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;

/**
 * Registry for future transport adapters.
 *
 * <p>Intentionally empty at startup. Registering an adapter is an explicit integration step for a
 * later phase; the Phase 6 core works without one and never fabricates an adapter to create the
 * appearance of physical transport.</p>
 */
public final class TransportAdapterRegistry {
    private final Map<String, TransportAdapter> adapters = new LinkedHashMap<>();

    public void register(TransportAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        String id = adapter.adapterId();
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("transport adapter id is required");
        }
        if (adapters.putIfAbsent(id, adapter) != null) {
            throw new IllegalArgumentException("duplicate transport adapter id: " + id);
        }
    }

    public Optional<TransportAdapter> adapter(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(adapters.get(id));
    }

    /** First registered adapter advertising the mode, if any. Never invents one. */
    public Optional<TransportAdapter> forMode(ResourceLocation mode) {
        if (mode == null) {
            return Optional.empty();
        }
        return adapters.values().stream()
                .filter(adapter -> adapter.supportedModes().contains(mode))
                .findFirst();
    }

    public List<TransportAdapter> all() {
        return List.copyOf(adapters.values());
    }

    public boolean isEmpty() {
        return adapters.isEmpty();
    }

    public int count() {
        return adapters.size();
    }
}
