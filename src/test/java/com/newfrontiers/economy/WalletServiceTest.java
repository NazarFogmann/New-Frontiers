// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class WalletServiceTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final WalletService wallets = new WalletService(data);

    private UUID settlement(String name) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN,
                10, 0L));
        return id;
    }

    private long treasury(UUID settlementId) throws Exception {
        return data.ensureEconomy(settlementId).currencyBalance();
    }

    @Test
    void newWalletsStartAtZeroAndPersistOnFirstUse() throws Exception {
        UUID player = UUID.randomUUID();
        assertEquals(0L, wallets.balance(player));
        assertTrue(data.playerWallet(player).isEmpty());
        wallets.ensureWallet(player);
        assertEquals(0L, data.ensurePlayerWallet(player).balance());
    }

    @Test
    void playerToPlayerTransferIsAtomicAndReplaySafe() throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID settlement = settlement("Bank");
        wallets.transferSettlementToPlayer(settlement, alice, 500L, "seed", 1L, true);
        assertEquals(500L, wallets.balance(alice));

        wallets.transferPlayerToPlayer(alice, bob, 120L, "rent", 2L);
        assertEquals(380L, wallets.balance(alice));
        assertEquals(120L, wallets.balance(bob));

        wallets.transferPlayerToPlayer(alice, bob, 120L, "rent", 3L);
        assertEquals(380L, wallets.balance(alice));
        assertEquals(120L, wallets.balance(bob));

        assertThrows(SettlementDataException.class,
                () -> wallets.transferPlayerToPlayer(alice, bob, 1000L, "huge", 4L));
        assertEquals(380L, wallets.balance(alice));
        assertEquals(120L, wallets.balance(bob));
    }

    @Test
    void playerToSettlementAndBackAreAtomicAndAuthorized() throws Exception {
        UUID player = UUID.randomUUID();
        UUID settlement = settlement("Treasury");
        long treasuryBefore = treasury(settlement);
        wallets.transferSettlementToPlayer(settlement, player, 300L, "pay", 1L, true);
        assertEquals(300L, wallets.balance(player));
        assertEquals(treasuryBefore - 300L, treasury(settlement));

        wallets.transferPlayerToSettlement(player, settlement, 100L, "tax", 2L);
        assertEquals(200L, wallets.balance(player));
        assertEquals(treasuryBefore - 200L, treasury(settlement));

        // replay of the deposit is a no-op
        wallets.transferPlayerToSettlement(player, settlement, 100L, "tax", 3L);
        assertEquals(200L, wallets.balance(player));
        assertEquals(treasuryBefore - 200L, treasury(settlement));

        // unauthorized withdrawal is rejected and changes nothing
        assertThrows(SettlementDataException.class, () -> wallets.transferSettlementToPlayer(settlement,
                player, 50L, "steal", 4L, false));
        assertEquals(200L, wallets.balance(player));
        assertEquals(treasuryBefore - 200L, treasury(settlement));
    }

    @Test
    void insufficientFundsRejectWithoutPartialCommit() throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID settlement = settlement("Treasury2");
        assertThrows(SettlementDataException.class,
                () -> wallets.transferPlayerToPlayer(alice, bob, 10L, "empty", 1L));
        assertEquals(0L, wallets.balance(alice));
        assertEquals(0L, wallets.balance(bob));
        assertThrows(SettlementDataException.class,
                () -> wallets.transferSettlementToPlayer(settlement, alice, 20_000L, "too-much", 2L, true));
        assertEquals(0L, wallets.balance(alice));
        assertEquals(SettlementEconomy.DEFAULT_CURRENCY_BALANCE, treasury(settlement));
    }

    @Test
    void settlementWithdrawalRespectsOpenRailwayReservations() throws Exception {
        UUID player = UUID.randomUUID();
        UUID settlement = settlement("Reserved");
        // Directly create an open tariff reservation consuming 9,990 of the 10,000 credits.
        var reservation = new com.newfrontiers.railway.RailwayTariffReservation(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), settlement, settlement, 10, 1, 9_990L, 0L,
                com.newfrontiers.railway.RailwayTariffStatus.RESERVED, 0L, 0L, "test");
        data.addRailwayTariffReservation(reservation);
        assertThrows(SettlementDataException.class,
                () -> wallets.transferSettlementToPlayer(settlement, player, 20L, "over", 1L, true));
        assertEquals(0L, wallets.balance(player));
        wallets.transferSettlementToPlayer(settlement, player, 10L, "within", 2L, true);
        assertEquals(10L, wallets.balance(player));
    }

    @Test
    void overflowIsRejected() throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID settlement = settlement("Overflow");
        wallets.transferSettlementToPlayer(settlement, alice, 1_000L, "seed", 1L, true);
        // A transfer larger than any wallet or treasury can produce must fail cleanly.
        assertThrows(SettlementDataException.class,
                () -> wallets.transferPlayerToPlayer(alice, bob, Long.MAX_VALUE, "overflow", 2L));
        assertEquals(1_000L, wallets.balance(alice));
        assertEquals(0L, wallets.balance(bob));
    }

    @Test
    void walletSerialisationRoundTripAndMalformedData() throws Exception {
        UUID player = UUID.randomUUID();
        UUID settlement = settlement("Persist");
        wallets.transferSettlementToPlayer(settlement, player, 50L, "seed", 1L, true);
        PlayerWallet wallet = data.playerWallet(player).orElseThrow();
        PlayerWallet restored = PlayerWallet.fromTag(wallet.toTag());
        assertEquals(wallet.balance(), restored.balance());
        assertEquals(wallet.transactions().size(), restored.transactions().size());

        net.minecraft.nbt.CompoundTag negative = wallet.toTag();
        negative.putLong("balance", -5L);
        assertThrows(SettlementDataException.class, () -> PlayerWallet.fromTag(negative));

        net.minecraft.nbt.CompoundTag brokenChain = wallet.toTag();
        var list = brokenChain.getList("transactions", 10);
        list.getCompound(0).putLong("balanceAfter", 999L);
        assertThrows(SettlementDataException.class, () -> PlayerWallet.fromTag(brokenChain));
    }

    @Test
    void playerAndSettlementBalancesAreSeparateAccounts() throws Exception {
        UUID player = UUID.randomUUID();
        UUID settlement = settlement("Separate");
        wallets.ensureWallet(player);
        assertEquals(0L, wallets.balance(player));
        assertEquals(10_000L, treasury(settlement));
        assertTrue(wallets.history(player).isEmpty());
    }
}
