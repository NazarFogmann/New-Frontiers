// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded history recorder. History is append-only from the domain perspective and is pruned to the
 * newest {@link #MAX_EVENTS} entries; active diplomatic state is stored separately and is never
 * pruned by this service.
 */
public final class DiplomaticHistoryService {
    public static final int MAX_EVENTS = 512;

    private final NewFrontiersWorldData data;

    public DiplomaticHistoryService(NewFrontiersWorldData data) {
        this.data = data;
    }

    public void record(
            DiplomaticEventType type,
            String subjectId,
            Set<ResourceLocation> participants,
            long tick,
            String before,
            String after,
            String detail) {
        DiplomaticEvent event = new DiplomaticEvent(UUID.randomUUID(), type, subjectId,
                participants, Math.max(0L, tick), before, after, detail);
        data.addDiplomaticEvent(event, MAX_EVENTS);
    }

    public List<DiplomaticEvent> recent(int limit) {
        int maximum = Math.max(1, Math.min(200, limit));
        List<DiplomaticEvent> all = data.diplomaticHistory();
        int from = Math.max(0, all.size() - maximum);
        return List.copyOf(all.subList(from, all.size()));
    }

    public List<DiplomaticEvent> all() {
        return data.diplomaticHistory();
    }

    public void prune() throws SettlementDataException {
        data.pruneDiplomaticHistory(MAX_EVENTS);
    }
}
