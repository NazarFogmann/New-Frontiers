// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Central agreement/treaty domain service. All lifecycle transitions and validation live here; command
 * handlers only translate user input.
 */
public final class AgreementService {
    public static final int MIN_PARTICIPANTS = 2;
    public static final int MAX_PARTICIPANTS = 8;
    public static final int TRADE_MIN_RELATION = 0;
    public static final int TRADE_MIN_REPUTATION = 25;
    public static final int ALLIANCE_MIN_RELATION = 25;
    public static final int ALLIANCE_MIN_REPUTATION = 50;

    private final NewFrontiersWorldData data;
    private final DiplomacyService diplomacy;
    private final DiplomaticHistoryService history;

    public AgreementService(NewFrontiersWorldData data, DiplomacyService diplomacy,
            DiplomaticHistoryService history) {
        this.data = data;
        this.diplomacy = diplomacy;
        this.history = history;
    }

    public DiplomaticAgreement proposeTrade(
            ResourceLocation a, ResourceLocation b, AgreementTerms terms, long expiresAtTick)
            throws SettlementDataException {
        return propose(AgreementType.TRADE_TREATY, Set.of(a, b), terms, expiresAtTick);
    }

    public DiplomaticAgreement proposeAlliance(
            Set<ResourceLocation> participants, boolean open, long expiresAtTick)
            throws SettlementDataException {
        return propose(AgreementType.ALLIANCE, participants,
                AgreementTerms.alliance(open), expiresAtTick);
    }

    public DiplomaticAgreement propose(AgreementType type, Set<ResourceLocation> participants,
            AgreementTerms terms, long expiresAtTick) throws SettlementDataException {
        long now = diplomacy.now();
        validateParticipants(participants);
        validateTerms(type, terms);
        if (expiresAtTick < 0 || (expiresAtTick > 0 && expiresAtTick <= now)) {
            throw new SettlementDataException("expiration must be in the future or zero");
        }
        validateThresholds(type, participants);
        validateNoConflict(participants);
        validateNoDuplicate(type, participants, null);

        DiplomaticAgreement agreement = new DiplomaticAgreement(UUID.randomUUID(), type, participants,
                AgreementStatus.PROPOSED, terms, now, 0L, expiresAtTick, 0L, "proposed");
        data.addAgreement(agreement);
        history.record(DiplomaticEventType.AGREEMENT_PROPOSED, agreement.id().toString(),
                participants, now, "", AgreementStatus.PROPOSED.name(), type.name());
        return agreement;
    }

    public DiplomaticAgreement accept(UUID id) throws SettlementDataException {
        DiplomaticAgreement agreement = require(id);
        if (agreement.status() != AgreementStatus.PROPOSED) {
            throw new SettlementDataException("agreement is " + agreement.status() + ", not proposed");
        }
        long now = diplomacy.now();
        validateThresholds(agreement.type(), agreement.participants());
        validateNoConflict(agreement.participants());
        validateNoDuplicate(agreement.type(), agreement.participants(), agreement.id());
        DiplomaticAgreement active = agreement.withStatus(AgreementStatus.ACTIVE, now, "accepted");
        data.updateAgreement(active);
        history.record(DiplomaticEventType.AGREEMENT_ACCEPTED, id.toString(),
                active.participants(), now, AgreementStatus.PROPOSED.name(),
                AgreementStatus.ACTIVE.name(), active.type().name());
        history.record(DiplomaticEventType.AGREEMENT_ACTIVATED, id.toString(),
                active.participants(), now, AgreementStatus.PROPOSED.name(),
                AgreementStatus.ACTIVE.name(), active.type().name());
        if (active.type() == AgreementType.TRADE_TREATY) {
            history.record(DiplomaticEventType.TRADE_TREATY_ACTIVE, id.toString(),
                    active.participants(), now, "", "ACTIVE", "trade permissions available");
        } else {
            history.record(DiplomaticEventType.ALLIANCE_CREATED, id.toString(),
                    active.participants(), now, "", "ACTIVE", "alliance agreement activated");
        }
        return active;
    }

    public DiplomaticAgreement reject(UUID id, String reason) throws SettlementDataException {
        DiplomaticAgreement agreement = require(id);
        long now = diplomacy.now();
        DiplomaticAgreement rejected = agreement.withStatus(AgreementStatus.REJECTED, now,
                reason == null || reason.isBlank() ? "rejected" : reason);
        data.updateAgreement(rejected);
        history.record(DiplomaticEventType.AGREEMENT_REJECTED, id.toString(),
                agreement.participants(), now, agreement.status().name(),
                AgreementStatus.REJECTED.name(), rejected.note());
        return rejected;
    }

    public DiplomaticAgreement terminate(UUID id, String reason) throws SettlementDataException {
        DiplomaticAgreement agreement = require(id);
        if (agreement.status().isTerminal()) {
            throw new SettlementDataException("agreement is already " + agreement.status());
        }
        long now = diplomacy.now();
        DiplomaticAgreement terminated = agreement.withStatus(AgreementStatus.TERMINATED, now,
                reason == null || reason.isBlank() ? "terminated" : reason);
        data.updateAgreement(terminated);
        history.record(DiplomaticEventType.AGREEMENT_TERMINATED, id.toString(),
                agreement.participants(), now, agreement.status().name(),
                AgreementStatus.TERMINATED.name(), terminated.note());
        return terminated;
    }

    /** Bounded due-time processing; returns the number expired. */
    public int expireDue(long now, int maxToProcess) throws SettlementDataException {
        int expired = 0;
        for (DiplomaticAgreement agreement : data.agreements()) {
            if (expired >= Math.max(1, maxToProcess)) {
                break;
            }
            if (!agreement.isExpired(now)) {
                continue;
            }
            DiplomaticAgreement updated = agreement.withStatus(AgreementStatus.EXPIRED, now, "expired");
            data.updateAgreement(updated);
            history.record(DiplomaticEventType.AGREEMENT_EXPIRED, agreement.id().toString(),
                    agreement.participants(), now, AgreementStatus.ACTIVE.name(),
                    AgreementStatus.EXPIRED.name(), "expiry reached");
            expired++;
        }
        return expired;
    }

    public Optional<DiplomaticAgreement> agreement(UUID id) {
        return data.agreement(id);
    }

    public List<DiplomaticAgreement> agreements() {
        return data.agreements().stream()
                .sorted(Comparator.comparing(agreement -> agreement.id().toString()))
                .toList();
    }

    public List<DiplomaticAgreement> agreementsFor(ResourceLocation bloc) {
        return data.agreements().stream().filter(agreement -> agreement.includes(bloc))
                .sorted(Comparator.comparing(agreement -> agreement.id().toString())).toList();
    }

    public List<DiplomaticAgreement> activeAlliances() {
        return data.agreements().stream()
                .filter(agreement -> agreement.type() == AgreementType.ALLIANCE
                        && agreement.status() == AgreementStatus.ACTIVE)
                .toList();
    }

    public Optional<DiplomaticAgreement> activeTradeBetween(ResourceLocation a, ResourceLocation b) {
        return data.agreements().stream()
                .filter(agreement -> agreement.type() == AgreementType.TRADE_TREATY
                        && agreement.status() == AgreementStatus.ACTIVE
                        && agreement.participants().size() == 2
                        && agreement.includes(a) && agreement.includes(b))
                .findFirst();
    }

    public boolean hasActiveTrade(ResourceLocation a, ResourceLocation b) {
        return activeTradeBetween(a, b).isPresent();
    }

    public boolean tradeAllows(ResourceLocation a, ResourceLocation b, ItemResource resource) {
        Optional<DiplomaticAgreement> treaty = activeTradeBetween(a, b);
        return treaty.isPresent() && (resource == null || treaty.get().terms().allows(resource));
    }

    public DiplomaticAgreement addParticipant(UUID id, ResourceLocation bloc, String reason)
            throws SettlementDataException {
        DiplomaticAgreement agreement = requireActiveAlliance(id);
        if (!agreement.terms().openToNewMembers()) {
            throw new SettlementDataException("alliance is closed to new members");
        }
        if (agreement.includes(bloc)) {
            throw new SettlementDataException("bloc is already a member");
        }
        validateParticipant(bloc);
        Set<ResourceLocation> participants = new LinkedHashSet<>(agreement.participants());
        participants.add(bloc);
        validateParticipantCount(participants);
        for (ResourceLocation member : agreement.participants()) {
            if (data.conflicts().stream().anyMatch(conflict -> conflict.status().isOngoing()
                    && conflict.involves(member, bloc))) {
                throw new SettlementDataException("new member is in an ongoing conflict with " + member);
            }
            validatePairThresholds(AgreementType.ALLIANCE, member, bloc);
        }
        DiplomaticAgreement updated = agreement.withParticipants(participants, diplomacy.now(),
                reason == null ? "member joined" : reason);
        data.updateAgreement(updated);
        history.record(DiplomaticEventType.ALLIANCE_MEMBER_JOINED, id.toString(), participants,
                diplomacy.now(), "", bloc.toString(), updated.note());
        return updated;
    }

    public DiplomaticAgreement removeParticipant(UUID id, ResourceLocation bloc, String reason)
            throws SettlementDataException {
        DiplomaticAgreement agreement = requireActiveAlliance(id);
        if (!agreement.includes(bloc)) {
            throw new SettlementDataException("bloc is not a member");
        }
        Set<ResourceLocation> participants = new LinkedHashSet<>(agreement.participants());
        participants.remove(bloc);
        long now = diplomacy.now();
        if (participants.size() < MIN_PARTICIPANTS) {
            DiplomaticAgreement dissolved = agreement.withStatus(AgreementStatus.TERMINATED, now,
                    "alliance dissolved after member left");
            data.updateAgreement(dissolved);
            history.record(DiplomaticEventType.ALLIANCE_MEMBER_LEFT, id.toString(),
                    agreement.participants(), now, bloc.toString(), "", reason == null ? "left" : reason);
            history.record(DiplomaticEventType.ALLIANCE_DISSOLVED, id.toString(),
                    participants, now, AgreementStatus.ACTIVE.name(), AgreementStatus.TERMINATED.name(),
                    dissolved.note());
            return dissolved;
        }
        DiplomaticAgreement updated = agreement.withParticipants(participants, now,
                reason == null ? "member left" : reason);
        data.updateAgreement(updated);
        history.record(DiplomaticEventType.ALLIANCE_MEMBER_LEFT, id.toString(), participants,
                now, bloc.toString(), "", updated.note());
        return updated;
    }

    private DiplomaticAgreement require(UUID id) throws SettlementDataException {
        return data.agreement(id).orElseThrow(() -> new SettlementDataException("unknown agreement: " + id));
    }

    private DiplomaticAgreement requireActiveAlliance(UUID id) throws SettlementDataException {
        DiplomaticAgreement agreement = require(id);
        if (agreement.type() != AgreementType.ALLIANCE
                || agreement.status() != AgreementStatus.ACTIVE) {
            throw new SettlementDataException("agreement is not an active alliance");
        }
        return agreement;
    }

    private void validateParticipants(Set<ResourceLocation> participants) throws SettlementDataException {
        if (participants == null) {
            throw new SettlementDataException("participants are required");
        }
        validateParticipantCount(participants);
        for (ResourceLocation participant : participants) {
            validateParticipant(participant);
        }
    }

    private void validateParticipantCount(Set<ResourceLocation> participants)
            throws SettlementDataException {
        if (participants.size() < MIN_PARTICIPANTS || participants.size() > MAX_PARTICIPANTS) {
            throw new SettlementDataException("agreement needs " + MIN_PARTICIPANTS + ".."
                    + MAX_PARTICIPANTS + " distinct participants");
        }
    }

    private void validateParticipant(ResourceLocation bloc) throws SettlementDataException {
        if (bloc == null || PoliticalRegistry.current().bloc(bloc).isEmpty()) {
            throw new SettlementDataException("unknown bloc: " + bloc);
        }
    }

    private void validateTerms(AgreementType type, AgreementTerms terms) throws SettlementDataException {
        Objects.requireNonNull(type, "type");
        if (terms == null) {
            throw new SettlementDataException("agreement terms are required");
        }
        if (type == AgreementType.TRADE_TREATY) {
            if (terms.openToNewMembers()) {
                throw new SettlementDataException("trade treaties cannot be open to new members");
            }
        } else if (!terms.allowedResources().isEmpty() || !terms.deniedResources().isEmpty()) {
            throw new SettlementDataException("alliance terms must not define trade resources");
        }
    }

    private void validateThresholds(AgreementType type, Set<ResourceLocation> participants)
            throws SettlementDataException {
        int minRelation = type == AgreementType.TRADE_TREATY
                ? TRADE_MIN_RELATION : ALLIANCE_MIN_RELATION;
        int minReputation = type == AgreementType.TRADE_TREATY
                ? TRADE_MIN_REPUTATION : ALLIANCE_MIN_REPUTATION;
        List<ResourceLocation> list = participants.stream().sorted().toList();
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                validatePairThresholds(type, list.get(i), list.get(j));
            }
        }
    }

    private void validatePairThresholds(AgreementType type, ResourceLocation a, ResourceLocation b)
            throws SettlementDataException {
        int minRelation = type == AgreementType.TRADE_TREATY
                ? TRADE_MIN_RELATION : ALLIANCE_MIN_RELATION;
        int minReputation = type == AgreementType.TRADE_TREATY
                ? TRADE_MIN_REPUTATION : ALLIANCE_MIN_REPUTATION;
        if (diplomacy.relation(a, b) < minRelation) {
            throw new SettlementDataException("relation " + a + " <-> " + b
                    + " is below " + minRelation);
        }
        if (!diplomacy.reputationMeets(a, b, minReputation)
                || !diplomacy.reputationMeets(b, a, minReputation)) {
            throw new SettlementDataException("reputation between " + a + " and " + b
                    + " is below " + minReputation);
        }
    }

    private void validateNoConflict(Set<ResourceLocation> participants) throws SettlementDataException {
        for (DiplomaticConflict conflict : data.conflicts()) {
            if (!conflict.status().isOngoing() && conflict.status() != ConflictStatus.PROPOSED) {
                continue;
            }
            long count = participants.stream().filter(conflict::includes).count();
            if (count >= 2) {
                throw new SettlementDataException("participants are involved in conflict "
                        + conflict.id());
            }
        }
    }

    private void validateNoDuplicate(AgreementType type, Set<ResourceLocation> participants,
            UUID exceptId) throws SettlementDataException {
        for (DiplomaticAgreement agreement : data.agreements()) {
            if (exceptId != null && agreement.id().equals(exceptId)) {
                continue;
            }
            if (agreement.type() != type || agreement.status().isTerminal()) {
                continue;
            }
            if (agreement.participants().equals(participants)) {
                throw new SettlementDataException("an equivalent " + type
                        + " agreement already exists: " + agreement.id());
            }
        }
    }
}
