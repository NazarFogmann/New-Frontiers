// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure server-side map synchronization state machine: acknowledged revisions, pending transfers,
 * bounded retries, sync-request cooldowns and publication encode-retry cadence.
 *
 * <p>Contains no Minecraft types so every decision can be unit-tested.</p>
 */
public final class MapSyncTracker {
    public static final long TRANSFER_RETRY_TICKS = 20L;
    public static final long REQUEST_COOLDOWN_TICKS = 10L;
    public static final long ENCODE_RETRY_TICKS = 40L;
    public static final int MAX_SENDS_PER_PASS = 8;

    public enum TransferKind { SNAPSHOT, DELTA }

    public enum SyncRequestAction { UP_TO_DATE, DEFERRED_COOLDOWN, SEND }

    public record Transfer(TransferKind kind, long revision, UUID transferId, long lastAttemptTick,
                           int attempts) {
        public Transfer {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(transferId, "transferId");
        }
    }

    private static final class PlayerState {
        long ackedRevision = -1L;
        Transfer pending;
        long lastRequestTick = Long.MIN_VALUE;
        boolean retryRequested;
    }

    private static final int MAX_TRACKED_ENCODE_FAILURES = 16;

    private final Map<UUID, PlayerState> players = new LinkedHashMap<>();
    private final Map<Long, Long> encodeFailureTicks = new LinkedHashMap<>();
    private long publishedRevision = -1L;
    private long encodeFailures;
    private int cursor;

    public long publishedRevision() {
        return publishedRevision;
    }

    public void initializePublished(long revision) {
        if (publishedRevision < 0L && revision >= 0L) {
            publishedRevision = revision;
        }
    }

    public void recordPublished(long revision) {
        if (revision < 0L) {
            throw new IllegalArgumentException("published revision must not be negative");
        }
        publishedRevision = revision;
        encodeFailureTicks.keySet().removeIf(failedRevision -> failedRevision <= revision);
    }

    /** True when a previous encode failure for this revision has cooled down enough to retry. */
    public boolean canAttemptEncode(long revision, long tick) {
        Long failedTick = encodeFailureTicks.get(revision);
        return failedTick == null || failedTick < 0L
                || tick < failedTick || tick - failedTick >= ENCODE_RETRY_TICKS;
    }

    /** Records an encode failure; returns true when the failure should be logged/metric-counted. */
    public boolean recordEncodeFailure(long revision, long tick) {
        Long previous = encodeFailureTicks.get(revision);
        boolean log = previous == null || previous < 0L
                || tick < previous || tick - previous >= ENCODE_RETRY_TICKS;
        encodeFailureTicks.put(revision, tick);
        if (encodeFailureTicks.size() > MAX_TRACKED_ENCODE_FAILURES) {
            java.util.Iterator<Map.Entry<Long, Long>> entries = encodeFailureTicks.entrySet().iterator();
            while (encodeFailureTicks.size() > MAX_TRACKED_ENCODE_FAILURES && entries.hasNext()) {
                Map.Entry<Long, Long> entry = entries.next();
                if (entry.getKey() == publishedRevision || entry.getKey() == revision) {
                    continue;
                }
                entries.remove();
            }
        }
        if (log) {
            encodeFailures++;
        }
        return log;
    }

    public void recordEncodeSuccess(long revision) {
        encodeFailureTicks.remove(revision);
    }

    public long encodeFailures() {
        return encodeFailures;
    }

    public long ackedRevision(UUID playerId) {
        PlayerState state = playerId == null ? null : players.get(playerId);
        return state == null ? -1L : state.ackedRevision;
    }

    public boolean hasAckedRevision(UUID playerId, long revision) {
        return revision >= 0L && ackedRevision(playerId) == revision;
    }

    public boolean isUpToDate(UUID playerId) {
        return publishedRevision >= 0L && ackedRevision(playerId) >= publishedRevision;
    }

    public Transfer pending(UUID playerId) {
        PlayerState state = playerId == null ? null : players.get(playerId);
        return state == null ? null : state.pending;
    }

    public Map<UUID, Long> ackedRevisions() {
        Map<UUID, Long> result = new LinkedHashMap<>();
        for (Map.Entry<UUID, PlayerState> entry : players.entrySet()) {
            if (entry.getValue().ackedRevision >= 0L) {
                result.put(entry.getKey(), entry.getValue().ackedRevision);
            }
        }
        return Map.copyOf(result);
    }

    public boolean recordAck(UUID playerId, long revision, UUID transferId) {
        if (playerId == null || transferId == null || revision < 0L) {
            return false;
        }
        long capped = publishedRevision >= 0L ? Math.min(revision, publishedRevision) : revision;
        if (capped < 0L) {
            return false;
        }
        PlayerState state = state(playerId);
        boolean changed = capped > state.ackedRevision;
        if (changed) {
            state.ackedRevision = capped;
        }
        if (state.pending != null && state.pending.revision() <= capped) {
            state.pending = null;
            changed = true;
        }
        if (state.ackedRevision >= publishedRevision) {
            state.retryRequested = false;
        }
        return changed;
    }

    /**
     * Confirms the applied revision a client reports in a sync request. A current report can clear a
     * pending transfer whose ACK was lost; stale reports never lower the acknowledged revision.
     */
    public void noteClientRevision(UUID playerId, long revision) {
        if (playerId == null || revision < 0L) {
            return;
        }
        long capped = publishedRevision >= 0L ? Math.min(revision, publishedRevision) : revision;
        if (capped < 0L) {
            return;
        }
        PlayerState state = state(playerId);
        if (capped > state.ackedRevision) {
            state.ackedRevision = capped;
        }
        if (state.pending != null && state.pending.revision() <= capped) {
            state.pending = null;
        }
        if (state.ackedRevision >= publishedRevision) {
            state.retryRequested = false;
        }
    }

    public boolean shouldSend(UUID playerId, long tick, boolean force) {
        if (playerId == null) {
            return false;
        }
        PlayerState state = players.get(playerId);
        long acked = state == null ? -1L : state.ackedRevision;
        if (publishedRevision >= 0L && acked >= publishedRevision) {
            return false;
        }
        if (force) {
            return true;
        }
        if (state == null || state.retryRequested) {
            return true;
        }
        Transfer pending = state.pending;
        if (pending == null) {
            return true;
        }
        if (pending.revision() != publishedRevision) {
            return true;
        }
        return tick < pending.lastAttemptTick()
                || tick - pending.lastAttemptTick() >= TRANSFER_RETRY_TICKS;
    }

    public void recordSendAttempt(UUID playerId, TransferKind kind, long revision, UUID transferId,
            long tick) {
        if (playerId == null || kind == null || transferId == null) {
            return;
        }
        PlayerState state = state(playerId);
        int attempts = 1;
        if (state.pending != null && state.pending.revision() == revision
                && state.pending.kind() == kind) {
            attempts = state.pending.attempts() + 1;
        }
        state.pending = new Transfer(kind, revision, transferId, tick, attempts);
        state.retryRequested = false;
    }

    public SyncRequestAction handleSyncRequest(UUID playerId, long clientRevision, long tick) {
        if (playerId == null) {
            return SyncRequestAction.UP_TO_DATE;
        }
        if (clientRevision < 0L) {
            // A client with no map state (fresh/reconnected cache) must get a fresh snapshot even
            // when this UUID was previously acknowledged in the same server session.
            PlayerState state = state(playerId);
            state.ackedRevision = -1L;
            state.pending = null;
        } else {
            noteClientRevision(playerId, clientRevision);
        }
        if (isUpToDate(playerId)) {
            return SyncRequestAction.UP_TO_DATE;
        }
        PlayerState state = state(playerId);
        if (state.lastRequestTick != Long.MIN_VALUE && tick >= state.lastRequestTick
                && tick - state.lastRequestTick < REQUEST_COOLDOWN_TICKS) {
            state.retryRequested = true;
            return SyncRequestAction.DEFERRED_COOLDOWN;
        }
        state.lastRequestTick = tick;
        return SyncRequestAction.SEND;
    }

    public boolean retryRequested(UUID playerId) {
        PlayerState state = playerId == null ? null : players.get(playerId);
        return state != null && state.retryRequested;
    }

    public void requestRetry(UUID playerId) {
        if (playerId != null) {
            state(playerId).retryRequested = true;
        }
    }

    public void retainPlayers(Collection<UUID> online) {
        Set<UUID> kept = online == null ? Set.of() : Set.copyOf(online);
        players.keySet().retainAll(kept);
    }

    public int startIndex(int size) {
        return size <= 0 ? 0 : Math.floorMod(cursor, size);
    }

    public void advanceCursor(int examined, int size) {
        if (size <= 0) {
            cursor = 0;
            return;
        }
        cursor = Math.floorMod(cursor + Math.max(0, examined), size);
    }

    private PlayerState state(UUID playerId) {
        return players.computeIfAbsent(playerId, ignored -> new PlayerState());
    }
}
