// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Atomic, replay-safe transfers between player wallets and settlement treasuries.
 *
 * <p>Player wallets and settlement treasuries are separate accounts. Every transfer carries a caller
 * supplied reference; each side is journaled with {@code transfer:<reference>:wallet} or
 * {@code transfer:<reference>:treasury} and additionally guarded by a durable operation receipt, so
 * a retry or replay after journal eviction or restart cannot move credits twice. Both accounts are
 * validated first and written together; if the second write fails the first is rolled back.
 * Treasury withdrawals require an explicit authorization boundary and respect open tariff
 * reservations through {@link NewFrontiersWorldData#availableCurrency(UUID)}.</p>
 */
public final class WalletService {
    private final NewFrontiersWorldData data;

    public WalletService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public PlayerWallet wallet(UUID playerId) {
        return data.playerWallet(playerId).orElseGet(() -> PlayerWallet.empty(playerId));
    }

    /** Creates the zero-balance wallet record on first access. */
    public PlayerWallet ensureWallet(UUID playerId) throws SettlementDataException {
        return data.ensurePlayerWallet(playerId);
    }

    public long balance(UUID playerId) {
        return wallet(playerId).balance();
    }

    public List<WalletTransaction> history(UUID playerId) {
        return wallet(playerId).transactions();
    }

    public PlayerWallet transferPlayerToPlayer(UUID fromPlayer, UUID toPlayer, long amount,
            String reference, long tick) throws SettlementDataException {
        requireIdentity(fromPlayer, "from player");
        requireIdentity(toPlayer, "to player");
        requireAmount(amount);
        String ref = requireReference(reference);
        if (fromPlayer.equals(toPlayer)) {
            throw new SettlementDataException("source and destination player are the same");
        }
        String fromRef = "transfer:" + ref + ":wallet";
        String toRef = "transfer:" + ref + ":payee";
        PlayerWallet from = ensureWallet(fromPlayer);
        PlayerWallet to = ensureWallet(toPlayer);
        if (TreasuryOperations.isWalletApplied(data, from, fromPlayer, fromRef)
                || TreasuryOperations.isWalletApplied(data, to, toPlayer, toRef)) {
            return from;
        }
        PlayerWallet nextFrom = TreasuryOperations.prepareWallet(from, fromPlayer, -amount,
                "wallet transfer to " + toPlayer, fromRef, tick);
        PlayerWallet nextTo = TreasuryOperations.prepareWallet(to, toPlayer, amount,
                "wallet transfer from " + fromPlayer, toRef, tick);
        persistBothWallets(nextFrom, from, nextTo, to, tick);
        return nextFrom;
    }

    public PlayerWallet transferPlayerToSettlement(UUID playerId, UUID settlementId, long amount,
            String reference, long tick) throws SettlementDataException {
        requireIdentity(playerId, "player");
        requireIdentity(settlementId, "settlement");
        requireAmount(amount);
        String ref = requireReference(reference);
        String walletRef = "transfer:" + ref + ":wallet";
        String treasuryRef = "transfer:" + ref + ":treasury";
        PlayerWallet wallet = ensureWallet(playerId);
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (TreasuryOperations.isWalletApplied(data, wallet, playerId, walletRef)
                || TreasuryOperations.isCurrencyApplied(data, economy, settlementId, treasuryRef)) {
            return wallet;
        }
        PlayerWallet nextWallet = TreasuryOperations.prepareWallet(wallet, playerId, -amount,
                "deposit to settlement " + settlementId, walletRef, tick);
        SettlementEconomy nextEconomy = TreasuryOperations.prepareCurrency(data, economy, settlementId,
                amount, treasuryRef, "player deposit from " + playerId, tick, false);
        persistWalletAndEconomy(nextWallet, wallet, nextEconomy, economy,
                playerId, walletRef, settlementId, treasuryRef, tick);
        return nextWallet;
    }

    /**
     * Withdraws from a settlement treasury into a player wallet. The caller must have checked its
     * authorization boundary; an unauthorized call is rejected. Funds reserved by open railway
     * tariffs are not withdrawable.
     */
    public PlayerWallet transferSettlementToPlayer(UUID settlementId, UUID playerId, long amount,
            String reference, long tick, boolean authorized) throws SettlementDataException {
        if (!authorized) {
            throw new SettlementDataException("treasury withdrawal is not authorized");
        }
        requireIdentity(settlementId, "settlement");
        requireIdentity(playerId, "player");
        requireAmount(amount);
        String ref = requireReference(reference);
        String treasuryRef = "transfer:" + ref + ":treasury";
        String walletRef = "transfer:" + ref + ":wallet";
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        PlayerWallet wallet = ensureWallet(playerId);
        if (TreasuryOperations.isCurrencyApplied(data, economy, settlementId, treasuryRef)
                || TreasuryOperations.isWalletApplied(data, wallet, playerId, walletRef)) {
            return wallet;
        }
        SettlementEconomy nextEconomy = TreasuryOperations.prepareCurrency(data, economy, settlementId,
                -amount, treasuryRef, "treasury withdrawal to player " + playerId, tick, true);
        PlayerWallet nextWallet = TreasuryOperations.prepareWallet(wallet, playerId, amount,
                "withdrawal from settlement " + settlementId, walletRef, tick);
        persistWalletAndEconomy(nextWallet, wallet, nextEconomy, economy,
                playerId, walletRef, settlementId, treasuryRef, tick);
        return nextWallet;
    }

    private void persistBothWallets(PlayerWallet nextA, PlayerWallet previousA, PlayerWallet nextB,
            PlayerWallet previousB, long tick) throws SettlementDataException {
        data.updatePlayerWallet(nextA);
        try {
            data.updatePlayerWallet(nextB);
        } catch (SettlementDataException | RuntimeException e) {
            data.updatePlayerWallet(previousA);
            throw TreasuryOperations.asSettlementException(e, "wallet transfer failed");
        }
        try {
            TreasuryOperations.recordReceipt(data,
                    TreasuryOperations.walletKey(nextA.playerId(),
                            nextA.transactions().getLast().reference()), "wallet", tick);
            TreasuryOperations.recordReceipt(data,
                    TreasuryOperations.walletKey(nextB.playerId(),
                            nextB.transactions().getLast().reference()), "wallet", tick);
        } catch (SettlementDataException | RuntimeException e) {
            data.updatePlayerWallet(previousA);
            data.updatePlayerWallet(previousB);
            throw TreasuryOperations.asSettlementException(e, "wallet receipt failed");
        }
    }

    private void persistWalletAndEconomy(PlayerWallet nextWallet, PlayerWallet previousWallet,
            SettlementEconomy nextEconomy, SettlementEconomy previousEconomy,
            UUID playerId, String walletRef, UUID settlementId, String treasuryRef, long tick)
            throws SettlementDataException {
        data.updateEconomy(nextEconomy);
        try {
            data.updatePlayerWallet(nextWallet);
        } catch (SettlementDataException | RuntimeException e) {
            data.updateEconomy(previousEconomy);
            throw TreasuryOperations.asSettlementException(e, "wallet/treasury transfer failed");
        }
        try {
            TreasuryOperations.recordReceipt(data,
                    TreasuryOperations.currencyKey(settlementId, treasuryRef), "currency", tick);
            TreasuryOperations.recordReceipt(data,
                    TreasuryOperations.walletKey(playerId, walletRef), "wallet", tick);
        } catch (SettlementDataException | RuntimeException e) {
            data.updatePlayerWallet(previousWallet);
            data.updateEconomy(previousEconomy);
            throw TreasuryOperations.asSettlementException(e, "wallet/treasury receipt failed");
        }
    }

    private static void requireIdentity(UUID value, String label) throws SettlementDataException {
        if (value == null) {
            throw new SettlementDataException(label + " id is required");
        }
    }

    private static void requireAmount(long amount) throws SettlementDataException {
        if (amount <= 0L) {
            throw new SettlementDataException("transfer amount must be positive");
        }
    }

    private static String requireReference(String reference) throws SettlementDataException {
        String trimmed = reference == null ? "" : reference.trim();
        if (trimmed.isEmpty() || trimmed.length() > 96) {
            throw new SettlementDataException("transfer reference is required (max 96 characters)");
        }
        return trimmed;
    }
}
