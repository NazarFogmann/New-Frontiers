// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Alliance facade. Alliances are multilateral {@link AgreementType#ALLIANCE} agreements; there is no
 * second alliance store. Membership never changes bloc identity or merges settlements.
 */
public final class AllianceService {
    private final AgreementService agreements;
    private final DiplomacyService diplomacy;
    private final DiplomaticHistoryService history;

    public AllianceService(AgreementService agreements, DiplomacyService diplomacy,
            DiplomaticHistoryService history) {
        this.agreements = agreements;
        this.diplomacy = diplomacy;
        this.history = history;
    }

    public List<DiplomaticAgreement> alliances() {
        return agreements.activeAlliances();
    }

    public Optional<DiplomaticAgreement> alliance(UUID id) {
        return agreements.agreement(id).filter(agreement ->
                agreement.type() == AgreementType.ALLIANCE);
    }

    public DiplomaticAgreement propose(Set<ResourceLocation> participants, boolean open,
            long expiresAtTick) throws SettlementDataException {
        return agreements.proposeAlliance(participants, open, expiresAtTick);
    }

    public DiplomaticAgreement join(UUID id, ResourceLocation bloc, String reason)
            throws SettlementDataException {
        return agreements.addParticipant(id, bloc, reason == null ? "alliance join" : reason);
    }

    public DiplomaticAgreement leave(UUID id, ResourceLocation bloc, String reason)
            throws SettlementDataException {
        return agreements.removeParticipant(id, bloc, reason == null ? "alliance leave" : reason);
    }

    public DiplomaticAgreement dissolve(UUID id, String reason) throws SettlementDataException {
        DiplomaticAgreement agreement = agreements.agreement(id)
                .orElseThrow(() -> new SettlementDataException("unknown agreement: " + id));
        if (agreement.type() != AgreementType.ALLIANCE
                || agreement.status() != AgreementStatus.ACTIVE) {
            throw new SettlementDataException("agreement is not an active alliance");
        }
        DiplomaticAgreement dissolved = agreements.terminate(id,
                reason == null || reason.isBlank() ? "alliance dissolved" : reason);
        history.record(DiplomaticEventType.ALLIANCE_DISSOLVED, id.toString(),
                agreement.participants(), diplomacy.now(), AgreementStatus.ACTIVE.name(),
                AgreementStatus.TERMINATED.name(), dissolved.note());
        return dissolved;
    }

    public Optional<DiplomaticAgreement> between(ResourceLocation a, ResourceLocation b) {
        return agreements.activeAlliances().stream()
                .filter(alliance -> alliance.includes(a) && alliance.includes(b))
                .findFirst();
    }
}
