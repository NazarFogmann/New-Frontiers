// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DiplomacyDomainTest {
    private static final ResourceLocation NWU = id("newfrontiers:new_world_union");
    private static final ResourceLocation ECL = id("newfrontiers:european_colonial_league");
    private static final ResourceLocation EP = id("newfrontiers:eastern_pact");
    private static final ItemResource WHEAT = ItemResource.of(id("minecraft:wheat"));

    private NewFrontiersWorldData data;
    private DiplomacyService diplomacy;

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    @BeforeEach
    void setUp() {
        data = NewFrontiersWorldData.empty();
        diplomacy = DiplomacyService.forData(data).withClock(() -> 1000L);
    }

    private void friendlyPair(ResourceLocation a, ResourceLocation b, int relation, int reputation)
            throws Exception {
        diplomacy.set(a, b, relation);
        diplomacy.reputation().set(a, b, reputation);
        diplomacy.reputation().set(b, a, reputation);
    }

    @Test
    void relationCategoriesAndSymmetry() throws Exception {
        assertEquals(0, diplomacy.relation(NWU, ECL));
        assertEquals(DiplomacyScale.RelationCategory.NEUTRAL, diplomacy.category(NWU, ECL));
        diplomacy.set(NWU, ECL, 60);
        assertEquals(60, diplomacy.relation(ECL, NWU));
        assertEquals(DiplomacyScale.RelationCategory.ALLIED, diplomacy.category(NWU, ECL));
        assertEquals(100, diplomacy.relation(NWU, NWU));
        assertThrows(SettlementDataException.class, () -> diplomacy.set(NWU, NWU, 10));
        assertThrows(SettlementDataException.class, () -> diplomacy.set(NWU, ECL, 101));
        assertEquals(DiplomacyScale.RelationCategory.HOSTILE, DiplomacyScale.category(-50));
    }

    @Test
    void relationAdjustClampsAndRecordsHistory() throws Exception {
        diplomacy.set(NWU, ECL, 95);
        DiplomacyService.RelationChange change = diplomacy.adjust(NWU, ECL, 20);
        assertEquals(95, change.oldValue());
        assertEquals(100, change.newValue());
        assertEquals(5, change.appliedDelta());
        assertTrue(diplomacy.history().all().stream()
                .anyMatch(event -> event.type() == DiplomaticEventType.RELATION_CHANGED));
    }

    @Test
    void reputationIsDirectionalAndIndependent() throws Exception {
        assertEquals(ReputationScale.DEFAULT, diplomacy.reputation().reputation(NWU, ECL));
        assertEquals(ReputationScale.SELF, diplomacy.reputation().reputation(NWU, NWU));
        diplomacy.reputation().set(NWU, ECL, 75);
        diplomacy.reputation().set(ECL, NWU, 20);
        assertEquals(75, diplomacy.reputation().reputation(NWU, ECL));
        assertEquals(20, diplomacy.reputation().reputation(ECL, NWU));
        assertEquals(ReputationScale.ReputationCategory.TRUSTED,
                diplomacy.reputation().category(NWU, ECL));
        assertEquals(ReputationScale.ReputationCategory.DISTRUSTED,
                diplomacy.reputation().category(ECL, NWU));
        assertEquals(0, diplomacy.relation(NWU, ECL), "reputation must not change bilateral relation");
        assertThrows(SettlementDataException.class,
                () -> diplomacy.reputation().set(NWU, ECL, 101));
        assertThrows(SettlementDataException.class,
                () -> diplomacy.reputation().set(NWU, NWU, 80));
    }

    @Test
    void tradeTreatyLifecycleAndResourcePermission() throws Exception {
        friendlyPair(NWU, ECL, 10, 30);
        DiplomaticAgreement proposed = diplomacy.agreements().proposeTrade(NWU, ECL,
                new AgreementTerms(Set.of(WHEAT), Set.of(), false), 0L);
        assertEquals(AgreementStatus.PROPOSED, proposed.status());
        assertFalse(diplomacy.agreements().hasActiveTrade(NWU, ECL));
        DiplomaticAgreement active = diplomacy.agreements().accept(proposed.id());
        assertEquals(AgreementStatus.ACTIVE, active.status());
        assertTrue(diplomacy.agreements().hasActiveTrade(NWU, ECL));
        assertTrue(diplomacy.agreements().tradeAllows(NWU, ECL, WHEAT));
        assertFalse(diplomacy.agreements().tradeAllows(NWU, ECL,
                ItemResource.of(id("minecraft:iron_ingot"))));
        diplomacy.agreements().terminate(active.id(), "test");
        assertFalse(diplomacy.agreements().hasActiveTrade(NWU, ECL));
        assertThrows(SettlementDataException.class, () -> diplomacy.agreements().accept(active.id()));
    }

    @Test
    void agreementThresholdsParticipantsAndDuplicatePrevention() throws Exception {
        diplomacy.set(NWU, ECL, -10);
        assertThrows(SettlementDataException.class, () -> diplomacy.agreements()
                .proposeTrade(NWU, ECL, AgreementTerms.tradeAll(), 0L));
        friendlyPair(NWU, ECL, 10, 30);
        diplomacy.agreements().proposeTrade(NWU, ECL, AgreementTerms.tradeAll(), 0L);
        assertThrows(SettlementDataException.class, () -> diplomacy.agreements()
                .proposeTrade(NWU, ECL, AgreementTerms.tradeAll(), 0L));
        assertThrows(SettlementDataException.class, () -> diplomacy.agreements()
                .proposeTrade(NWU, id("newfrontiers:unknown"), AgreementTerms.tradeAll(), 0L));
    }

    @Test
    void agreementExpiryIsBoundedAndPersisted() throws Exception {
        friendlyPair(NWU, ECL, 10, 30);
        DiplomaticAgreement agreement = diplomacy.agreements().proposeTrade(NWU, ECL,
                AgreementTerms.tradeAll(), 5000L);
        diplomacy.agreements().accept(agreement.id());
        assertEquals(0, diplomacy.agreements().expireDue(4000L, 32));
        assertEquals(1, diplomacy.agreements().expireDue(5000L, 32));
        assertEquals(AgreementStatus.EXPIRED,
                diplomacy.agreements().agreement(agreement.id()).orElseThrow().status());
    }

    @Test
    void multilateralAllianceJoinLeaveAndDissolution() throws Exception {
        friendlyPair(NWU, ECL, 30, 60);
        friendlyPair(NWU, EP, 30, 60);
        friendlyPair(ECL, EP, 30, 60);
        DiplomaticAgreement proposed = diplomacy.alliances().propose(Set.of(NWU, ECL), true, 0L);
        DiplomaticAgreement alliance = diplomacy.agreements().accept(proposed.id());
        assertEquals(2, alliance.participants().size());
        DiplomaticAgreement joined = diplomacy.alliances().join(alliance.id(), EP, "test");
        assertEquals(3, joined.participants().size());
        DiplomaticAgreement left = diplomacy.alliances().leave(alliance.id(), EP, "test");
        assertEquals(2, left.participants().size());
        DiplomaticAgreement dissolved = diplomacy.alliances().leave(alliance.id(), ECL, "test");
        assertEquals(AgreementStatus.TERMINATED, dissolved.status());
        assertTrue(diplomacy.alliances().alliances().isEmpty());
        assertEquals(100, diplomacy.relation(NWU, NWU));
        assertTrue(diplomacy.reputation().isStored(NWU, ECL));
    }

    @Test
    void conflictLifecycleAndAllianceInteraction() throws Exception {
        friendlyPair(NWU, ECL, 30, 60);
        DiplomaticAgreement alliance = diplomacy.agreements().accept(
                diplomacy.alliances().propose(Set.of(NWU, ECL), true, 0L).id());
        DiplomaticConflict blocked = diplomacy.conflicts().create(ConflictType.TRADE_DISPUTE,
                NWU, Set.of(NWU, ECL), "test");
        assertThrows(SettlementDataException.class,
                () -> diplomacy.conflicts().activate(blocked.id()));
        diplomacy.alliances().dissolve(alliance.id(), "test");
        DiplomaticConflict active = diplomacy.conflicts().activate(blocked.id());
        assertEquals(ConflictStatus.ACTIVE, active.status());
        assertEquals(20, diplomacy.relation(NWU, ECL));
        DiplomaticConflict ceasefire = diplomacy.conflicts().ceasefire(active.id(), "test");
        assertEquals(ConflictStatus.CEASEFIRE, ceasefire.status());
        DiplomaticConflict resolved = diplomacy.conflicts().resolve(ceasefire.id(), "test");
        assertEquals(ConflictStatus.RESOLVED, resolved.status());
        assertThrows(SettlementDataException.class,
                () -> diplomacy.conflicts().resolve(resolved.id(), "again"));
    }

    @Test
    void fullDiplomaticStateSurvivesSaveAndLoad() throws Exception {
        friendlyPair(NWU, ECL, 25, 55);
        diplomacy.reputation().set(NWU, ECL, 70);
        DiplomaticAgreement agreement = diplomacy.agreements().accept(
                diplomacy.agreements().proposeTrade(NWU, ECL, AgreementTerms.tradeAll(), 0L).id());
        diplomacy.conflicts().create(ConflictType.DIPLOMATIC_TENSION, ECL, Set.of(ECL, EP), "test");

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        DiplomacyService restored = DiplomacyService.forData(loaded).withClock(() -> 2000L);

        assertEquals(25, restored.relation(NWU, ECL));
        assertEquals(70, restored.reputation().reputation(NWU, ECL));
        assertTrue(restored.agreements().hasActiveTrade(NWU, ECL));
        assertEquals(agreement.id(), restored.agreements().activeTradeBetween(NWU, ECL).orElseThrow().id());
        assertEquals(1, restored.conflicts().conflicts().size());
        assertFalse(restored.history().all().isEmpty());
    }

    @Test
    void historyIsBoundedAndDoesNotDeleteActiveState() throws Exception {
        for (int i = 0; i < 620; i++) {
            diplomacy.reputation().set(NWU, ECL, i % 100);
        }
        assertTrue(diplomacy.history().all().size() <= DiplomaticHistoryService.MAX_EVENTS);
        assertEquals(19, diplomacy.reputation().reputation(NWU, ECL));
        assertTrue(data.isWritable());
    }
}
