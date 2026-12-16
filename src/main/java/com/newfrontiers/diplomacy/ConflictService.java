// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Diplomatic conflict lifecycle. A conflict is a political state only; it never spawns units,
 * consumes weapons, or invokes Superb Warfare.
 */
public final class ConflictService {
    public static final int PARTICIPANT_LIMIT = 8;

    private final NewFrontiersWorldData data;
    private final DiplomacyService diplomacy;
    private final AgreementService agreements;
    private final DiplomaticHistoryService history;

    public ConflictService(NewFrontiersWorldData data, DiplomacyService diplomacy,
            AgreementService agreements, DiplomaticHistoryService history) {
        this.data = data;
        this.diplomacy = diplomacy;
        this.agreements = agreements;
        this.history = history;
    }

    public DiplomaticConflict create(ConflictType type, ResourceLocation initiator,
            Set<ResourceLocation> participants, String cause) throws SettlementDataException {
        validateParticipants(initiator, participants);
        for (DiplomaticConflict existing : data.conflicts()) {
            if (!existing.status().isTerminal() && existing.participants().equals(participants)) {
                throw new SettlementDataException("an equivalent conflict already exists: " + existing.id());
            }
        }
        long now = diplomacy.now();
        DiplomaticConflict conflict = new DiplomaticConflict(UUID.randomUUID(), type,
                ConflictStatus.PROPOSED, initiator, participants, now, 0L, 0L,
                cause == null ? "" : cause);
        data.addConflict(conflict);
        history.record(DiplomaticEventType.CONFLICT_CREATED, conflict.id().toString(), participants,
                now, "", ConflictStatus.PROPOSED.name(), type.name());
        return conflict;
    }

    public DiplomaticConflict activate(UUID id) throws SettlementDataException {
        DiplomaticConflict conflict = require(id);
        if (conflict.status() != ConflictStatus.PROPOSED) {
            throw new SettlementDataException("conflict is " + conflict.status() + ", not proposed");
        }
        validateNoSharedAlliance(conflict.participants());
        DiplomaticConflict active = conflict.withStatus(ConflictStatus.ACTIVE, diplomacy.now(),
                "conflict activated");
        data.updateConflict(active);
        history.record(DiplomaticEventType.CONFLICT_ACTIVATED, id.toString(), active.participants(),
                diplomacy.now(), ConflictStatus.PROPOSED.name(), ConflictStatus.ACTIVE.name(),
                active.type().name());
        // Documented effect: activation applies a one-time diplomatic penalty of -10 to every pair.
        List<ResourceLocation> list = active.participants().stream().sorted().toList();
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                diplomacy.adjust(list.get(i), list.get(j), -10);
            }
        }
        return active;
    }

    public DiplomaticConflict ceasefire(UUID id, String reason) throws SettlementDataException {
        DiplomaticConflict conflict = require(id);
        if (conflict.status() != ConflictStatus.ACTIVE) {
            throw new SettlementDataException("conflict is " + conflict.status() + ", not active");
        }
        DiplomaticConflict updated = conflict.withStatus(ConflictStatus.CEASEFIRE, diplomacy.now(),
                reason == null || reason.isBlank() ? "ceasefire" : reason);
        data.updateConflict(updated);
        history.record(DiplomaticEventType.CONFLICT_CEASEFIRE, id.toString(), updated.participants(),
                diplomacy.now(), ConflictStatus.ACTIVE.name(), ConflictStatus.CEASEFIRE.name(),
                updated.note());
        return updated;
    }

    public DiplomaticConflict resolve(UUID id, String reason) throws SettlementDataException {
        DiplomaticConflict conflict = require(id);
        if (conflict.status() != ConflictStatus.ACTIVE
                && conflict.status() != ConflictStatus.CEASEFIRE) {
            throw new SettlementDataException("conflict cannot be resolved from " + conflict.status());
        }
        DiplomaticConflict updated = conflict.withStatus(ConflictStatus.RESOLVED, diplomacy.now(),
                reason == null || reason.isBlank() ? "resolved" : reason);
        data.updateConflict(updated);
        history.record(DiplomaticEventType.CONFLICT_RESOLVED, id.toString(), updated.participants(),
                diplomacy.now(), conflict.status().name(), ConflictStatus.RESOLVED.name(),
                updated.note());
        return updated;
    }

    public DiplomaticConflict terminate(UUID id, String reason) throws SettlementDataException {
        DiplomaticConflict conflict = require(id);
        if (conflict.status().isTerminal()) {
            throw new SettlementDataException("conflict is already " + conflict.status());
        }
        DiplomaticConflict updated = conflict.withStatus(ConflictStatus.TERMINATED, diplomacy.now(),
                reason == null || reason.isBlank() ? "terminated" : reason);
        data.updateConflict(updated);
        history.record(DiplomaticEventType.CONFLICT_TERMINATED, id.toString(), updated.participants(),
                diplomacy.now(), conflict.status().name(), ConflictStatus.TERMINATED.name(),
                updated.note());
        return updated;
    }

    public Optional<DiplomaticConflict> conflict(UUID id) {
        return data.conflict(id);
    }

    public List<DiplomaticConflict> conflicts() {
        return data.conflicts().stream()
                .sorted(Comparator.comparing(conflict -> conflict.id().toString()))
                .toList();
    }

    public List<DiplomaticConflict> conflictsFor(ResourceLocation bloc) {
        return data.conflicts().stream().filter(conflict -> conflict.includes(bloc))
                .sorted(Comparator.comparing(conflict -> conflict.id().toString())).toList();
    }

    public Optional<DiplomaticConflict> ongoingBetween(ResourceLocation a, ResourceLocation b) {
        return data.conflicts().stream()
                .filter(conflict -> conflict.status().isOngoing() && conflict.involves(a, b))
                .findFirst();
    }

    public boolean hasOngoingConflict(ResourceLocation a, ResourceLocation b) {
        return ongoingBetween(a, b).isPresent();
    }

    private DiplomaticConflict require(UUID id) throws SettlementDataException {
        return data.conflict(id).orElseThrow(() -> new SettlementDataException("unknown conflict: " + id));
    }

    private void validateParticipants(ResourceLocation initiator, Set<ResourceLocation> participants)
            throws SettlementDataException {
        if (initiator == null || participants == null) {
            throw new SettlementDataException("initiator and participants are required");
        }
        if (participants.size() < 2 || participants.size() > PARTICIPANT_LIMIT) {
            throw new SettlementDataException("conflict needs 2.." + PARTICIPANT_LIMIT + " participants");
        }
        if (!participants.contains(initiator)) {
            throw new SettlementDataException("initiator must be a participant");
        }
        for (ResourceLocation participant : participants) {
            if (participant == null || PoliticalRegistry.current().bloc(participant).isEmpty()) {
                throw new SettlementDataException("unknown bloc: " + participant);
            }
        }
    }

    private void validateNoSharedAlliance(Set<ResourceLocation> participants)
            throws SettlementDataException {
        for (DiplomaticAgreement alliance : agreements.activeAlliances()) {
            long shared = participants.stream().filter(alliance::includes).count();
            if (shared >= 2) {
                throw new SettlementDataException("cannot activate a conflict between members of active alliance "
                        + alliance.id());
            }
        }
    }
}
