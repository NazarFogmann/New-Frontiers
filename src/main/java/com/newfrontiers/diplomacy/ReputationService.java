// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.politics.PoliticalBloc;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import net.minecraft.resources.ResourceLocation;

/**
 * Directional bloc-to-bloc reputation.
 *
 * <p>Reputation answers “how much does bloc A trust bloc B?”. It is deliberately separate from the
 * symmetric bilateral relation between the pair. Default is {@link ReputationScale#DEFAULT}; self
 * standing is implicit at {@link ReputationScale#SELF}.</p>
 */
public final class ReputationService {
    private final NewFrontiersWorldData data;
    private final DiplomaticHistoryService history;
    private final LongSupplier clock;

    public ReputationService(NewFrontiersWorldData data, DiplomaticHistoryService history, LongSupplier clock) {
        this.data = data;
        this.history = history;
        this.clock = clock;
    }

    public int reputation(ResourceLocation from, ResourceLocation to) {
        if (from == null || to == null) {
            return ReputationScale.DEFAULT;
        }
        if (from.equals(to)) {
            return ReputationScale.SELF;
        }
        return data.storedReputation(ReputationKey.of(from, to)).orElse(ReputationScale.DEFAULT);
    }

    public ReputationScale.ReputationCategory category(ResourceLocation from, ResourceLocation to) {
        return ReputationScale.category(reputation(from, to));
    }

    public boolean meets(ResourceLocation from, ResourceLocation to, int minimum) {
        return ReputationScale.meets(reputation(from, to), minimum);
    }

    public boolean isStored(ResourceLocation from, ResourceLocation to) {
        return from != null && to != null && !from.equals(to)
                && data.storedReputation(ReputationKey.of(from, to)).isPresent();
    }

    public Change set(ResourceLocation from, ResourceLocation to, int value)
            throws SettlementDataException {
        validatePair(from, to);
        if (!ReputationScale.isInRange(value)) {
            throw new SettlementDataException("reputation must be in [0, 100]");
        }
        int old = reputation(from, to);
        data.setReputation(ReputationKey.of(from, to), value);
        if (old != value) {
            history.record(DiplomaticEventType.REPUTATION_CHANGED,
                    ReputationKey.of(from, to).display(), Set.of(from, to), clock.getAsLong(),
                    Integer.toString(old), Integer.toString(value), "administrative set");
        }
        return new Change(old, value, value - old);
    }

    public Change adjust(ResourceLocation from, ResourceLocation to, int delta)
            throws SettlementDataException {
        validatePair(from, to);
        int old = reputation(from, to);
        int updated = ReputationScale.clamp(old + delta);
        data.setReputation(ReputationKey.of(from, to), updated);
        if (old != updated) {
            history.record(DiplomaticEventType.REPUTATION_CHANGED,
                    ReputationKey.of(from, to).display(), Set.of(from, to), clock.getAsLong(),
                    Integer.toString(old), Integer.toString(updated), "adjust " + delta);
        }
        return new Change(old, updated, updated - old);
    }

    public List<ReputationView> snapshot() {
        List<PoliticalBloc> blocs = PoliticalRegistry.current().blocs();
        List<ReputationView> result = new ArrayList<>();
        for (PoliticalBloc from : blocs) {
            for (PoliticalBloc to : blocs) {
                if (from.id().equals(to.id())) {
                    continue;
                }
                result.add(new ReputationView(from.id(), to.id(), reputation(from.id(), to.id()),
                        isStored(from.id(), to.id())));
            }
        }
        result.sort(Comparator.comparing(view -> view.from().toString() + "|" + view.to().toString()));
        return result;
    }

    public Optional<Integer> stored(ResourceLocation from, ResourceLocation to) {
        return data.storedReputation(ReputationKey.of(from, to));
    }

    public void validatePair(ResourceLocation from, ResourceLocation to) throws SettlementDataException {
        if (from == null || to == null) {
            throw new SettlementDataException("both bloc ids are required");
        }
        if (from.equals(to)) {
            throw new SettlementDataException("self reputation is implicit and cannot be stored");
        }
        if (PoliticalRegistry.current().bloc(from).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + from);
        }
        if (PoliticalRegistry.current().bloc(to).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + to);
        }
    }

    public record Change(int oldValue, int newValue, int appliedDelta) {
    }

    public record ReputationView(ResourceLocation from, ResourceLocation to, int value, boolean stored) {
    }
}
