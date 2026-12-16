// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic infrastructure need, derived from durable settlement/registry state.
 *
 * <p>Needs are not separately persisted: the stable key is the settlement UUID plus category, and
 * the current status is derived from infrastructure records and projects. This avoids stale need
 * records and guarantees that repeated evaluation cannot create duplicate projects.</p>
 */
public record InfrastructureNeed(
        Key key,
        UUID settlementId,
        InfrastructureCategory category,
        int priority,
        String reason,
        NeedStatus status,
        UUID projectId,
        ResourceLocation definitionId,
        String detail) {

    public InfrastructureNeed {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(status, "status");
        if (!key.settlementId().equals(settlementId) || key.category() != category) {
            throw new IllegalArgumentException("need key does not match settlement/category");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("need priority must not be negative");
        }
        reason = reason == null ? "" : reason;
        detail = detail == null ? "" : detail;
    }

    public boolean actionable() {
        return status == NeedStatus.AVAILABLE;
    }

    public record Key(UUID settlementId, InfrastructureCategory category) {
        public Key {
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(category, "category");
        }

        @Override
        public String toString() {
            return settlementId + "/" + category.id();
        }
    }
}
