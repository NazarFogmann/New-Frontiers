// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.diplomacy.AgreementService;
import com.newfrontiers.diplomacy.AllianceService;
import com.newfrontiers.diplomacy.ConflictService;
import com.newfrontiers.diplomacy.DiplomaticHistoryService;
import com.newfrontiers.diplomacy.DiplomacyScale;
import com.newfrontiers.diplomacy.ReputationService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side diplomacy facade.
 *
 * <p>Phase 3 relations remain the canonical symmetric bloc-pair relations. Phase 5 adds directional
 * bloc reputation, agreements/trade treaties, conflicts, alliances and bounded history. Persistent
 * world state always takes precedence over reloadable datapack defaults. Same-bloc relations are
 * implicit +100 and are never stored.</p>
 */
public final class DiplomacyService {
    private static final Logger LOGGER = LoggerFactory.getLogger(DiplomacyService.class);
    private static DiplomacyService current;

    private final NewFrontiersWorldData data;
    private final DiplomaticHistoryService history;
    private final ReputationService reputation;
    private final AgreementService agreements;
    private final ConflictService conflicts;
    private final AllianceService alliances;

    private LongSupplier clock = () -> 0L;
    private boolean active = true;

    private DiplomacyService(NewFrontiersWorldData data) {
        this.data = data;
        this.history = new DiplomaticHistoryService(data);
        this.reputation = new ReputationService(data, history, this::now);
        this.agreements = new AgreementService(data, this, history);
        this.conflicts = new ConflictService(data, this, agreements, history);
        this.alliances = new AllianceService(agreements, this, history);
    }

    public static DiplomacyService load(SettlementService settlements) {
        return install(new DiplomacyService(settlements.worldData()));
    }

    /** Test/bootstrap factory over an explicit world-data object. */
    public static DiplomacyService forData(NewFrontiersWorldData data) {
        return install(new DiplomacyService(data));
    }

    private static DiplomacyService install(DiplomacyService service) {
        current = service;
        return service;
    }

    public static Optional<DiplomacyService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public DiplomacyService withClock(LongSupplier clock) {
        this.clock = clock == null ? () -> 0L : clock;
        return this;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public void stop() {
        active = false;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public ReputationService reputation() {
        return reputation;
    }

    public AgreementService agreements() {
        return agreements;
    }

    public ConflictService conflicts() {
        return conflicts;
    }

    public AllianceService alliances() {
        return alliances;
    }

    public DiplomaticHistoryService history() {
        return history;
    }

    public int relation(ResourceLocation blocA, ResourceLocation blocB) {
        if (blocA == null || blocB == null) {
            return 0;
        }
        if (blocA.equals(blocB)) {
            return DiplomacyScale.MAX;
        }
        return data.storedRelation(DiplomacyKey.of(blocA, blocB))
                .orElseGet(() -> PoliticalRegistry.current().defaultRelation(blocA, blocB));
    }

    public DiplomacyScale.RelationCategory category(ResourceLocation blocA, ResourceLocation blocB) {
        return DiplomacyScale.category(relation(blocA, blocB));
    }

    public boolean meets(ResourceLocation blocA, ResourceLocation blocB, int minimum) {
        return DiplomacyScale.atLeast(relation(blocA, blocB), minimum);
    }

    public boolean reputationMeets(ResourceLocation from, ResourceLocation to, int minimum) {
        return reputation.meets(from, to, minimum);
    }

    public boolean isStored(ResourceLocation blocA, ResourceLocation blocB) {
        return blocA != null && blocB != null && !blocA.equals(blocB)
                && data.storedRelation(DiplomacyKey.of(blocA, blocB)).isPresent();
    }

    public RelationChange set(ResourceLocation blocA, ResourceLocation blocB, int value)
            throws SettlementDataException {
        validatePair(blocA, blocB);
        if (!DiplomacyScale.isInRange(value)) {
            throw new SettlementDataException("relation must be in [-100, 100]");
        }
        int old = relation(blocA, blocB);
        data.setRelation(DiplomacyKey.of(blocA, blocB), value);
        if (old != value) {
            history.record(com.newfrontiers.diplomacy.DiplomaticEventType.RELATION_CHANGED,
                    DiplomacyKey.of(blocA, blocB).display(), Set.of(blocA, blocB), now(),
                    Integer.toString(old), Integer.toString(value), "administrative set");
        }
        return new RelationChange(old, value, value - old);
    }

    public RelationChange adjust(ResourceLocation blocA, ResourceLocation blocB, int delta)
            throws SettlementDataException {
        validatePair(blocA, blocB);
        int old = relation(blocA, blocB);
        int updated = DiplomacyScale.clamp(old + delta);
        data.setRelation(DiplomacyKey.of(blocA, blocB), updated);
        if (old != updated) {
            history.record(com.newfrontiers.diplomacy.DiplomaticEventType.RELATION_CHANGED,
                    DiplomacyKey.of(blocA, blocB).display(), Set.of(blocA, blocB), now(),
                    Integer.toString(old), Integer.toString(updated), "adjust " + delta);
        }
        return new RelationChange(old, updated, updated - old);
    }

    public List<RelationView> snapshot() {
        PoliticalRegistry registry = PoliticalRegistry.current();
        List<PoliticalBloc> blocs = registry.blocs();
        List<RelationView> result = new ArrayList<>();
        for (int i = 0; i < blocs.size(); i++) {
            for (int j = i + 1; j < blocs.size(); j++) {
                ResourceLocation a = blocs.get(i).id();
                ResourceLocation b = blocs.get(j).id();
                result.add(new RelationView(a, b, relation(a, b), isStored(a, b),
                        registry.defaultRelation(a, b)));
            }
        }
        result.sort(Comparator.comparing(view -> view.a().toString() + "|" + view.b().toString()));
        return result;
    }

    public void validatePair(ResourceLocation blocA, ResourceLocation blocB) throws SettlementDataException {
        if (blocA == null || blocB == null) {
            throw new SettlementDataException("both bloc ids are required");
        }
        if (blocA.equals(blocB)) {
            throw new SettlementDataException("same-bloc relations are implicit and cannot be stored");
        }
        if (PoliticalRegistry.current().bloc(blocA).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + blocA);
        }
        if (PoliticalRegistry.current().bloc(blocB).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + blocB);
        }
    }

    /** Bounded due-time expiration pass. */
    public int expireDueAgreements(int maxToProcess) throws SettlementDataException {
        return agreements.expireDue(now(), maxToProcess);
    }

    /** Schedules a bounded expiry pass; it does not create one task per agreement. */
    public void scheduleExpirations(SimulationScheduler scheduler) {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(200L, 15, "diplomacy:expiry", () -> {
            if (!active) {
                return;
            }
            try {
                int count = expireDueAgreements(32);
                if (count > 0) {
                    LOGGER.info("Expired {} diplomatic agreement(s)", count);
                }
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Diplomatic expiration pass failed", e);
            } finally {
                scheduleExpirations(scheduler);
            }
        });
    }

    public record RelationChange(int oldValue, int newValue, int appliedDelta) {
    }

    public record RelationView(ResourceLocation a, ResourceLocation b, int value, boolean stored, int defaultValue) {
        public DiplomacyScale.RelationCategory category() {
            return DiplomacyScale.category(value);
        }
    }
}
