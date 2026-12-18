// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletTransaction;
import com.newfrontiers.lifecycle.AttackContribution;
import com.newfrontiers.lifecycle.ConquestEstateAccount;
import com.newfrontiers.lifecycle.DestructionRecipientKind;
import com.newfrontiers.lifecycle.DestructionState;
import com.newfrontiers.lifecycle.DestructionTransaction;
import com.newfrontiers.lifecycle.EstateTransaction;
import com.newfrontiers.lifecycle.SettlementLifecycleService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class LifecycleTransferReceiptTest {
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PLAYER_B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private record Fixture(NewFrontiersWorldData data, SettlementLifecycleService service,
            UUID settlementId, UUID transactionId, DestructionRecipientKind kind,
            UUID playerId, String recipientKey) {
    }

    private static Fixture prepare(DestructionRecipientKind kind) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "ReceiptTown", "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L));
        UUID npcId = UUID.randomUUID();
        data.addNpc(new NpcRecord(npcId, id, "DeadResident", "newfrontiers:north_american",
                FACTION.toString(), "", Level.OVERWORLD, new BlockPos(10, 70, -20), null, NpcNeeds.initial(),
                NpcLifeState.DEAD, null, 1L));
        if (kind == DestructionRecipientKind.PLAYER) {
            data.addAttackContribution(new AttackContribution(id, npcId, PLAYER, "", "player_attack", 1L));
        } else if (kind == DestructionRecipientKind.FACTION_ESTATE) {
            data.addAttackContribution(new AttackContribution(id, npcId, PLAYER, FACTION.toString(),
                    "player_attack", 1L));
            data.addAttackContribution(new AttackContribution(id, npcId, PLAYER_B, FACTION.toString(),
                    "player_attack", 2L));
        }
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        var reconciled = service.reconcile(id);
        assertNotNull(reconciled.transactionId());
        UUID txId = reconciled.transactionId();
        service.setPauseAfter(txId, DestructionState.TERRITORY_RELEASED.name());
        service.advanceTransaction(txId, 16);
        DestructionTransaction tx = data.destructionTransaction(txId).orElseThrow();
        assertEquals(DestructionState.TERRITORY_RELEASED, tx.state());
        assertEquals(kind, tx.recipientKind());
        assertEquals(10_000L, tx.amount());
        UUID playerId = kind == DestructionRecipientKind.PLAYER ? PLAYER : null;
        return new Fixture(data, service, id, txId, kind, playerId, tx.recipientKey());
    }

    private static void unpauseAndTransfer(Fixture f) throws Exception {
        f.service.setPauseAfter(f.transactionId, "");
        f.service.advanceTransaction(f.transactionId, 1);
        assertEquals(DestructionState.BALANCE_TRANSFERRED,
                f.data.destructionTransaction(f.transactionId).orElseThrow().state());
    }

    private static String debitKey(Fixture f) {
        return "currency:" + f.settlementId + ":destruction:" + f.transactionId + ":debit";
    }

    private static String creditKey(Fixture f) {
        String creditRef = "destruction:" + f.transactionId + ":credit";
        return f.kind == DestructionRecipientKind.PLAYER
                ? "wallet:" + f.playerId + ":" + creditRef
                : "estate:" + f.recipientKey + ":" + creditRef;
    }

    private static long recipientBalance(Fixture f) {
        if (f.kind == DestructionRecipientKind.PLAYER) {
            return f.data.playerWallet(f.playerId).orElseThrow().balance();
        }
        return f.data.conquestEstate(f.recipientKey).orElseThrow().balance();
    }

    private static void injectJournalEvictionNoise(Fixture f) throws Exception {
        String debitRef = "destruction:" + f.transactionId + ":debit";
        String creditRef = "destruction:" + f.transactionId + ":credit";
        SettlementEconomy economy = f.data.economy(f.settlementId).orElseThrow();
        for (int i = 0; i < 65; i++) {
            economy = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), f.settlementId, 1L,
                    "noise", "noise:economy:" + i, 100L + i, economy.currencyBalance() + 1L));
        }
        f.data.updateEconomyDuringLiquidation(economy);
        assertFalse(economy.currencyTransactions().stream()
                .anyMatch(t -> t.reference().equals(debitRef)), "debit reference must be evicted");

        if (f.kind == DestructionRecipientKind.PLAYER) {
            PlayerWallet wallet = f.data.playerWallet(f.playerId).orElseThrow();
            for (int i = 0; i < 65; i++) {
                wallet = wallet.withTransaction(new WalletTransaction(UUID.randomUUID(), f.playerId, 1L,
                        "noise", "noise:wallet:" + i, 100L + i, wallet.balance() + 1L));
            }
            f.data.updatePlayerWallet(wallet);
            assertFalse(wallet.hasReference(creditRef), "credit reference must be evicted");
        } else {
            ConquestEstateAccount account = f.data.conquestEstate(f.recipientKey).orElseThrow();
            for (int i = 0; i < 65; i++) {
                account = account.withTransaction(new EstateTransaction(UUID.randomUUID(), f.recipientKey,
                        1L, "noise", "noise:estate:" + i, 100L + i, account.balance() + 1L));
            }
            f.data.putConquestEstate(account);
            assertFalse(account.hasReference(creditRef), "credit reference must be evicted");
        }
    }

    private static void rewindAndRetryTransfer(Fixture f) throws Exception {
        DestructionTransaction tx = f.data.destructionTransaction(f.transactionId).orElseThrow();
        f.data.updateDestructionTransaction(tx.withState(DestructionState.TERRITORY_RELEASED, 0L,
                "simulated retry after journal eviction"));
        f.service.advanceTransaction(f.transactionId, 1);
        assertEquals(DestructionState.BALANCE_TRANSFERRED,
                f.data.destructionTransaction(f.transactionId).orElseThrow().state());
    }

    @Test
    void transferBalanceRecordsDurableReceiptsForPlayerAndEstateRecipients() throws Exception {
        for (DestructionRecipientKind kind : new DestructionRecipientKind[] {
                DestructionRecipientKind.PLAYER,
                DestructionRecipientKind.FACTION_ESTATE,
                DestructionRecipientKind.NEUTRAL_ESTATE}) {
            Fixture f = prepare(kind);
            unpauseAndTransfer(f);

            assertTrue(f.data.isOperationApplied(debitKey(f)), "debit receipt missing for " + kind);
            assertTrue(f.data.isOperationApplied(creditKey(f)), "credit receipt missing for " + kind);
            assertEquals("currency", f.data.operationReceipts().stream()
                    .filter(r -> r.operationKey().equals(debitKey(f))).findFirst().orElseThrow().kind());
            assertEquals(kind == DestructionRecipientKind.PLAYER ? "wallet" : "estate",
                    f.data.operationReceipts().stream()
                            .filter(r -> r.operationKey().equals(creditKey(f))).findFirst().orElseThrow().kind());
            assertEquals(0L, f.data.economy(f.settlementId).orElseThrow().currencyBalance());
            assertEquals(10_000L, recipientBalance(f));
            assertEquals(10_000L, f.service.totalCurrencySupply());

            injectJournalEvictionNoise(f);
            assertFalse(f.data.economy(f.settlementId).orElseThrow().currencyTransactions().stream()
                    .anyMatch(t -> t.reference().equals("destruction:" + f.transactionId + ":debit")));
            long supplyBeforeRetry = f.service.totalCurrencySupply();
            long economyBeforeRetry = f.data.economy(f.settlementId).orElseThrow().currencyBalance();
            long recipientBeforeRetry = recipientBalance(f);

            rewindAndRetryTransfer(f);

            assertEquals(economyBeforeRetry,
                    f.data.economy(f.settlementId).orElseThrow().currencyBalance(), "no second debit " + kind);
            assertEquals(recipientBeforeRetry, recipientBalance(f), "no second credit " + kind);
            assertEquals(supplyBeforeRetry, f.service.totalCurrencySupply(), "supply conserved " + kind);

            CompoundTag saved = f.data.save(new CompoundTag(), null);
            NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
            SettlementLifecycleService restarted = new SettlementLifecycleService(reloaded, null, null);
            assertTrue(reloaded.isOperationApplied(debitKey(f)), "debit receipt must persist");
            assertTrue(reloaded.isOperationApplied(creditKey(f)), "credit receipt must persist");
            Fixture reloadedFixture = new Fixture(reloaded, restarted, f.settlementId, f.transactionId,
                    f.kind, f.playerId, f.recipientKey);
            long supplyAfterReload = restarted.totalCurrencySupply();
            assertEquals(recipientBalance(f), recipientBalance(reloadedFixture));
            rewindAndRetryTransfer(reloadedFixture);
            assertEquals(recipientBalance(f), recipientBalance(reloadedFixture), "no credit after reload " + kind);
            assertEquals(supplyAfterReload, restarted.totalCurrencySupply(), "supply after reload " + kind);
            restarted.advanceTransaction(f.transactionId, 16);
            assertEquals(DestructionState.COMPLETED,
                    reloaded.destructionTransaction(f.transactionId).orElseThrow().state());
            assertEquals(recipientBalance(f), recipientBalance(reloadedFixture));
            assertEquals(supplyAfterReload, restarted.totalCurrencySupply());
        }
    }

    @Test
    void legacyJournalReferencesAreStillHonouredAndBackfillReceipts() throws Exception {
        Fixture f = prepare(DestructionRecipientKind.PLAYER);
        DestructionTransaction tx = f.data.destructionTransaction(f.transactionId).orElseThrow();
        long amount = tx.amount();
        String debitRef = "destruction:" + f.transactionId + ":debit";
        String creditRef = "destruction:" + f.transactionId + ":credit";
        SettlementEconomy economy = f.data.economy(f.settlementId).orElseThrow();
        f.data.updateEconomyDuringLiquidation(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), f.settlementId,
                -amount, "legacy debit", debitRef, 1L, economy.currencyBalance() - amount)));
        PlayerWallet wallet = f.data.ensurePlayerWallet(PLAYER);
        f.data.updatePlayerWallet(wallet.withTransaction(new WalletTransaction(UUID.randomUUID(), PLAYER,
                amount, "legacy credit", creditRef, 1L, wallet.balance() + amount)));
        assertFalse(f.data.isOperationApplied(debitKey(f)));
        assertFalse(f.data.isOperationApplied(creditKey(f)));
        long supplyBefore = f.service.totalCurrencySupply();

        unpauseAndTransfer(f);

        assertTrue(f.data.isOperationApplied(debitKey(f)), "legacy debit receipt backfilled");
        assertTrue(f.data.isOperationApplied(creditKey(f)), "legacy credit receipt backfilled");
        assertEquals(0L, f.data.economy(f.settlementId).orElseThrow().currencyBalance());
        assertEquals(10_000L, recipientBalance(f));
        assertEquals(supplyBefore, f.service.totalCurrencySupply());
    }
}
