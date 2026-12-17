// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.OperationReceipt;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Central treasury and wallet movement helper.
 *
 * <p>Every critical currency or wallet movement checks the durable operation receipt and the
 * legacy bounded journal before applying, enforces exact overflow-checked arithmetic, and records a
 * durable receipt only after the mutation committed. Debits require unreserved available currency
 * from {@link NewFrontiersWorldData#availableCurrency(UUID)} so open tariff reservations can never
 * be spent.</p>
 */
public final class TreasuryOperations {
    private TreasuryOperations() {
    }

    /** Deterministic durable operation key bounded to {@link OperationReceipt#MAX_OPERATION_KEY_LENGTH}. */
    public static String boundedKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.trim();
        if (key.isEmpty()) {
            throw new IllegalArgumentException("operation key must not be blank");
        }
        if (key.length() <= OperationReceipt.MAX_OPERATION_KEY_LENGTH) {
            return key;
        }
        return "h:" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    public static String currencyKey(UUID settlementId, String reference) {
        return boundedKey("currency:" + settlementId + ":" + reference);
    }

    public static String walletKey(UUID playerId, String reference) {
        return boundedKey("wallet:" + playerId + ":" + reference);
    }

    public static boolean hasCurrencyReference(SettlementEconomy economy, String reference) {
        for (CurrencyTransaction transaction : economy.currencyTransactions()) {
            if (transaction.reference().equals(reference)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isCurrencyApplied(NewFrontiersWorldData data, SettlementEconomy economy,
            UUID settlementId, String reference) {
        return data.isOperationApplied(currencyKey(settlementId, reference))
                || hasCurrencyReference(economy, reference);
    }

    public static boolean isWalletApplied(NewFrontiersWorldData data, PlayerWallet wallet,
            UUID playerId, String reference) {
        return data.isOperationApplied(walletKey(playerId, reference))
                || wallet.hasReference(reference);
    }

    /** Builds the next economy for one movement without persisting it or recording a receipt. */
    public static SettlementEconomy prepareCurrency(NewFrontiersWorldData data, SettlementEconomy economy,
            UUID settlementId, long amount, String reference, String reason, long tick,
            boolean requireAvailable) throws SettlementDataException {
        Objects.requireNonNull(economy, "economy");
        if (amount == 0L) {
            return economy;
        }
        if (reference == null || reference.isBlank()) {
            throw new SettlementDataException("currency reference is required");
        }
        long safeTick = Math.max(0L, tick);
        long next;
        if (amount < 0L) {
            long debit;
            try {
                debit = Math.negateExact(amount);
            } catch (ArithmeticException e) {
                throw new SettlementDataException("treasury debit overflow", e);
            }
            if (requireAvailable) {
                long available = data.availableCurrency(settlementId);
                if (available < debit) {
                    throw new SettlementDataException("insufficient available treasury funds: available "
                            + available + ", required " + debit + " (balance "
                            + economy.currencyBalance() + ")");
                }
            } else if (economy.currencyBalance() < debit) {
                throw new SettlementDataException("insufficient settlement treasury funds: balance "
                        + economy.currencyBalance() + ", required " + debit);
            }
            try {
                next = Math.subtractExact(economy.currencyBalance(), debit);
            } catch (ArithmeticException e) {
                throw new SettlementDataException("treasury debit overflow", e);
            }
        } else {
            try {
                next = Math.addExact(economy.currencyBalance(), amount);
            } catch (ArithmeticException e) {
                throw new SettlementDataException("treasury credit overflow", e);
            }
        }
        if (next < 0L) {
            throw new SettlementDataException("currency balance would become negative");
        }
        CurrencyTransaction transaction = new CurrencyTransaction(
                UUID.nameUUIDFromBytes((settlementId + ":" + reference).getBytes(StandardCharsets.UTF_8)),
                settlementId, amount, reason == null ? "" : reason, reference, safeTick, next);
        try {
            return economy.withCurrency(transaction);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException(e.getMessage(), e);
        }
    }

    public static void commitCurrency(NewFrontiersWorldData data, SettlementEconomy previous,
            SettlementEconomy next, UUID settlementId, String reference, long tick)
            throws SettlementDataException {
        if (previous == next) {
            return;
        }
        data.updateEconomy(next);
        try {
            recordReceipt(data, currencyKey(settlementId, reference), "currency", tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updateEconomy(previous);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw asSettlementException(e, "currency receipt failed");
        }
    }

    public static void recordReceipt(NewFrontiersWorldData data, String key, String kind, long tick)
            throws SettlementDataException {
        data.recordOperationApplied(boundedKey(key), kind, Math.max(0L, tick));
    }

    /** Reservation-aware debit: fails when available currency (balance minus open reservations) is short. */
    public static SettlementEconomy debit(NewFrontiersWorldData data, UUID settlementId, long amount,
            String reference, String reason, long tick) throws SettlementDataException {
        if (amount <= 0L) {
            throw new SettlementDataException("treasury debit amount must be positive");
        }
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (isCurrencyApplied(data, economy, settlementId, reference)) {
            return economy;
        }
        SettlementEconomy next = prepareCurrency(data, economy, settlementId, -amount, reference, reason,
                tick, true);
        commitCurrency(data, economy, next, settlementId, reference, tick);
        return next;
    }

    public static SettlementEconomy credit(NewFrontiersWorldData data, UUID settlementId, long amount,
            String reference, String reason, long tick) throws SettlementDataException {
        if (amount <= 0L) {
            throw new SettlementDataException("treasury credit amount must be positive");
        }
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (isCurrencyApplied(data, economy, settlementId, reference)) {
            return economy;
        }
        SettlementEconomy next = prepareCurrency(data, economy, settlementId, amount, reference, reason,
                tick, false);
        commitCurrency(data, economy, next, settlementId, reference, tick);
        return next;
    }

    public static PlayerWallet prepareWallet(PlayerWallet wallet, UUID playerId, long amount,
            String reason, String reference, long tick) throws SettlementDataException {
        Objects.requireNonNull(wallet, "wallet");
        if (amount == 0L) {
            return wallet;
        }
        if (reference == null || reference.isBlank()) {
            throw new SettlementDataException("wallet reference is required");
        }
        long next;
        try {
            next = Math.addExact(wallet.balance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("wallet balance overflow", e);
        }
        if (next < 0L) {
            throw new SettlementDataException("insufficient wallet funds: balance " + wallet.balance()
                    + ", required " + (-amount));
        }
        WalletTransaction transaction = new WalletTransaction(
                UUID.nameUUIDFromBytes((playerId + ":" + reference).getBytes(StandardCharsets.UTF_8)),
                playerId, amount, reason == null ? "" : reason, reference, Math.max(0L, tick), next);
        try {
            return wallet.withTransaction(transaction);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException(e.getMessage(), e);
        }
    }

    public static void commitWallet(NewFrontiersWorldData data, PlayerWallet previous,
            PlayerWallet next, UUID playerId, String reference, long tick) throws SettlementDataException {
        if (previous == next) {
            return;
        }
        data.updatePlayerWallet(next);
        try {
            recordReceipt(data, walletKey(playerId, reference), "wallet", tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.updatePlayerWallet(previous);
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw asSettlementException(e, "wallet receipt failed");
        }
    }

    public static SettlementDataException asSettlementException(Throwable error, String context) {
        if (error instanceof SettlementDataException sde) {
            return sde;
        }
        return new SettlementDataException(context + ": " + error.getMessage(), error);
    }
}
