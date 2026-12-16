// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Atomic, replay-safe transfers between player wallets and settlement treasuries.
 *
 * <p>Player wallets and settlement treasuries are separate accounts. Every transfer carries a caller
 * supplied reference; each side is journaled with {@code transfer:<reference>:wallet} or
 * {@code transfer:<reference>:treasury}. A repeated reference is a no-op, so a retry or replay after
 * a restart cannot move credits twice. Both accounts are validated first and written together; if
 * the second write fails the first is rolled back. Treasury withdrawals require an explicit
 * authorization boundary (the command layer only passes {@code true} for privileged callers).</p>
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
        if (from.hasReference(fromRef)) {
            return from;
        }
        long fromNext;
        long toNext;
        try {
            fromNext = Math.subtractExact(from.balance(), amount);
            toNext = Math.addExact(to.balance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("wallet balance overflow", e);
        }
        if (fromNext < 0L) {
            throw new SettlementDataException("insufficient wallet funds: balance " + from.balance()
                    + ", required " + amount);
        }
        PlayerWallet nextFrom = from.withTransaction(new WalletTransaction(UUID.randomUUID(),
                fromPlayer, -amount, "wallet transfer to " + toPlayer, fromRef, tick, fromNext));
        PlayerWallet nextTo = to.withTransaction(new WalletTransaction(UUID.randomUUID(), toPlayer,
                amount, "wallet transfer from " + fromPlayer, toRef, tick, toNext));
        persistBothWallets(nextFrom, from, nextTo, to);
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
        if (wallet.hasReference(walletRef) || hasCurrencyReference(economy, treasuryRef)) {
            return wallet;
        }
        long walletNext;
        long treasuryNext;
        try {
            walletNext = Math.subtractExact(wallet.balance(), amount);
            treasuryNext = Math.addExact(economy.currencyBalance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("currency overflow", e);
        }
        if (walletNext < 0L) {
            throw new SettlementDataException("insufficient wallet funds: balance " + wallet.balance()
                    + ", required " + amount);
        }
        PlayerWallet nextWallet = wallet.withTransaction(new WalletTransaction(UUID.randomUUID(),
                playerId, -amount, "deposit to settlement " + settlementId, walletRef, tick, walletNext));
        SettlementEconomy nextEconomy = economy.withCurrency(new CurrencyTransaction(
                UUID.randomUUID(), settlementId, amount, "player deposit from " + playerId,
                treasuryRef, tick, treasuryNext));
        persistWalletAndEconomy(nextWallet, wallet, nextEconomy, economy);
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
        if (hasCurrencyReference(economy, treasuryRef) || wallet.hasReference(walletRef)) {
            return wallet;
        }
        long reserved = 0L;
        for (RailwayTariffReservation reservation : data.railwayTariffReservations()) {
            if (reservation.status().isOpen() && settlementId.equals(reservation.payerSettlementId())) {
                try {
                    reserved = Math.addExact(reserved, reservation.reservedAmount());
                } catch (ArithmeticException e) {
                    throw new SettlementDataException("treasury reservation overflow", e);
                }
            }
        }
        long available = economy.currencyBalance() - reserved;
        if (available < amount) {
            throw new SettlementDataException("insufficient treasury funds: available " + available
                    + " credits, required " + amount + " (reserved " + reserved + ")");
        }
        long treasuryNext;
        long walletNext;
        try {
            treasuryNext = Math.subtractExact(economy.currencyBalance(), amount);
            walletNext = Math.addExact(wallet.balance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("currency overflow", e);
        }
        SettlementEconomy nextEconomy = economy.withCurrency(new CurrencyTransaction(
                UUID.randomUUID(), settlementId, -amount, "treasury withdrawal to player " + playerId,
                treasuryRef, tick, treasuryNext));
        PlayerWallet nextWallet = wallet.withTransaction(new WalletTransaction(UUID.randomUUID(),
                playerId, amount, "withdrawal from settlement " + settlementId, walletRef, tick,
                walletNext));
        persistWalletAndEconomy(nextWallet, wallet, nextEconomy, economy);
        return nextWallet;
    }

    private void persistBothWallets(PlayerWallet nextA, PlayerWallet previousA, PlayerWallet nextB,
            PlayerWallet previousB) throws SettlementDataException {
        data.updatePlayerWallet(nextA);
        try {
            data.updatePlayerWallet(nextB);
        } catch (SettlementDataException | RuntimeException e) {
            data.updatePlayerWallet(previousA);
            throw e;
        }
    }

    private void persistWalletAndEconomy(PlayerWallet nextWallet, PlayerWallet previousWallet,
            SettlementEconomy nextEconomy, SettlementEconomy previousEconomy)
            throws SettlementDataException {
        data.updatePlayerWallet(nextWallet);
        try {
            data.updateEconomy(nextEconomy);
        } catch (SettlementDataException | RuntimeException e) {
            data.updatePlayerWallet(previousWallet);
            data.updateEconomy(previousEconomy);
            throw e;
        }
    }

    private static boolean hasCurrencyReference(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction transaction : economy.currencyTransactions()) {
            if (transaction.reference().equals(reference)) {
                return true;
            }
        }
        return false;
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
