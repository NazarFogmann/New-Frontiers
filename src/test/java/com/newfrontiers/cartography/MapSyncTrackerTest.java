// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.network.MapNetwork;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MapSyncTrackerTest {
    private static final String FACTION_A = "newfrontiers:new_world_union";

    @Test
    void queuedTransferIsNotAcknowledgedAndRetriesAfterBoundedDelay() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(1L);
        UUID player = UUID.randomUUID();
        UUID transfer = UUID.randomUUID();

        assertTrue(tracker.shouldSend(player, 0L, false));
        tracker.recordSendAttempt(player, MapSyncTracker.TransferKind.SNAPSHOT, 1L, transfer, 0L);
        assertNotNull(tracker.pending(player), "queued transfer must stay pending until ACK");
        assertEquals(-1L, tracker.ackedRevision(player));
        assertFalse(tracker.shouldSend(player, 5L, false), "must not spam retries inside retry cooldown");
        assertFalse(tracker.shouldSend(player, 19L, false));
        assertTrue(tracker.shouldSend(player, MapSyncTracker.TRANSFER_RETRY_TICKS, false),
                "unacknowledged transfer must become retryable after the bounded delay");

        assertTrue(tracker.recordAck(player, 1L, transfer));
        assertEquals(1L, tracker.ackedRevision(player));
        assertNull(tracker.pending(player));
        assertFalse(tracker.shouldSend(player, 100L, false), "ACKed player must not be resent");
    }

    @Test
    void failedSendZeroPagesStaysPendingAndRetryable() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(1L);
        UUID player = UUID.randomUUID();
        UUID transfer = UUID.randomUUID();
        tracker.recordSendAttempt(player, MapSyncTracker.TransferKind.SNAPSHOT, 1L, transfer, 0L);
        assertNotNull(tracker.pending(player), "a 0-page send failure still records a retryable attempt");
        assertEquals(-1L, tracker.ackedRevision(player));
        assertTrue(tracker.shouldSend(player, MapSyncTracker.TRANSFER_RETRY_TICKS, false));
    }

    @Test
    void staleAckDoesNotClearNewerPendingTransfer() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(2L);
        UUID player = UUID.randomUUID();
        UUID newerTransfer = UUID.randomUUID();
        tracker.recordSendAttempt(player, MapSyncTracker.TransferKind.SNAPSHOT, 2L, newerTransfer, 0L);

        assertTrue(tracker.recordAck(player, 1L, UUID.randomUUID()));
        assertEquals(1L, tracker.ackedRevision(player));
        assertNotNull(tracker.pending(player), "ACK for an older revision must not clear newer pending transfer");
        assertFalse(tracker.isUpToDate(player));

        long capped = tracker.ackedRevision(player);
        tracker.recordAck(player, 99L, newerTransfer);
        assertTrue(tracker.ackedRevision(player) > capped);
        assertEquals(2L, tracker.ackedRevision(player), "ACK revision must be clamped to published revision");
        assertNull(tracker.pending(player));
        assertTrue(tracker.isUpToDate(player));
    }

    @Test
    void deltaRequiresAcknowledgedBaseRevision() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(1L);
        UUID freshPlayer = UUID.randomUUID();
        UUID basePlayer = UUID.randomUUID();
        assertFalse(tracker.hasAckedRevision(freshPlayer, 0L));
        tracker.recordAck(basePlayer, 1L, UUID.randomUUID());
        assertTrue(tracker.hasAckedRevision(basePlayer, 1L));
        assertFalse(tracker.hasAckedRevision(freshPlayer, 1L));

        tracker.recordPublished(2L);
        assertTrue(tracker.hasAckedRevision(basePlayer, 1L), "base revision was acknowledged");
        assertFalse(tracker.hasAckedRevision(freshPlayer, 1L), "fresh player has no acknowledged delta base");
    }

    @Test
    void syncRequestIsNoOpWhenUpToDateAndCooldownDropIsQueuedForRetry() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(2L);
        UUID upToDate = UUID.randomUUID();
        tracker.recordAck(upToDate, 2L, UUID.randomUUID());

        assertEquals(MapSyncTracker.SyncRequestAction.UP_TO_DATE,
                tracker.handleSyncRequest(upToDate, 1L, 0L));
        assertNull(tracker.pending(upToDate));
        assertEquals(2L, tracker.ackedRevision(upToDate), "stale client report must not lower ack");

        UUID requestOnly = UUID.randomUUID();
        assertEquals(MapSyncTracker.SyncRequestAction.UP_TO_DATE,
                tracker.handleSyncRequest(requestOnly, 2L, 0L),
                "current client revision is honored without an extra full snapshot");
        assertEquals(2L, tracker.ackedRevision(requestOnly));

        UUID resetClient = UUID.randomUUID();
        tracker.recordAck(resetClient, 2L, UUID.randomUUID());
        assertTrue(tracker.isUpToDate(resetClient));
        assertEquals(MapSyncTracker.SyncRequestAction.SEND,
                tracker.handleSyncRequest(resetClient, -1L, 0L),
                "a client with unknown revision (-1) must receive a fresh snapshot after reconnect/reset");
        assertEquals(-1L, tracker.ackedRevision(resetClient));
        assertNull(tracker.pending(resetClient));

        UUID stale = UUID.randomUUID();
        assertEquals(MapSyncTracker.SyncRequestAction.UP_TO_DATE,
                tracker.handleSyncRequest(stale, 2L, 0L));
        assertEquals(2L, tracker.ackedRevision(stale));
        UUID newPlayer = UUID.randomUUID();
        assertEquals(MapSyncTracker.SyncRequestAction.SEND,
                tracker.handleSyncRequest(newPlayer, -1L, 0L));
        tracker.recordSendAttempt(newPlayer, MapSyncTracker.TransferKind.SNAPSHOT, 2L, UUID.randomUUID(), 0L);

        assertEquals(MapSyncTracker.SyncRequestAction.DEFERRED_COOLDOWN,
                tracker.handleSyncRequest(newPlayer, -1L, 3L));
        assertTrue(tracker.retryRequested(newPlayer), "cooldown-dropped request must be queued");
        assertTrue(tracker.shouldSend(newPlayer, 3L, false),
                "queued retry bypasses the pending retry cooldown on the next pass");
        tracker.recordSendAttempt(newPlayer, MapSyncTracker.TransferKind.SNAPSHOT, 2L, UUID.randomUUID(), 3L);
        assertFalse(tracker.retryRequested(newPlayer));
    }

    @Test
    void encodeFailureDoesNotAdvancePublishedRevisionAndRetriesAtBoundedCadence() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.initializePublished(1L);
        assertEquals(1L, tracker.publishedRevision());
        assertTrue(tracker.canAttemptEncode(2L, 0L));
        assertTrue(tracker.recordEncodeFailure(2L, 0L), "first failure for a revision is logged/counted");
        assertEquals(1L, tracker.publishedRevision(), "failed encode must not advance published revision");
        assertEquals(1L, tracker.encodeFailures());
        assertFalse(tracker.canAttemptEncode(2L, 5L));
        assertFalse(tracker.canAttemptEncode(2L, MapSyncTracker.ENCODE_RETRY_TICKS - 1L));
        assertTrue(tracker.canAttemptEncode(2L, MapSyncTracker.ENCODE_RETRY_TICKS));
        assertTrue(tracker.recordEncodeFailure(2L, MapSyncTracker.ENCODE_RETRY_TICKS),
                "retry after cooldown reports one bounded failure");
        assertEquals(2L, tracker.encodeFailures());
        assertTrue(tracker.canAttemptEncode(3L, MapSyncTracker.ENCODE_RETRY_TICKS + 1L),
                "a newer revision is attempted independently");
        tracker.recordEncodeSuccess(2L);
        assertTrue(tracker.canAttemptEncode(2L, MapSyncTracker.ENCODE_RETRY_TICKS + 1L));
        tracker.recordPublished(2L);
        assertEquals(2L, tracker.publishedRevision());
        assertEquals(2L, tracker.encodeFailures(), "successful publish does not create new failure counts");
    }

    @Test
    void retainedPublishedRevisionIsServedAndAckClampedWhileNewerRevisionUnencodable() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(5L);
        UUID current = UUID.randomUUID();
        tracker.recordAck(current, 5L, UUID.randomUUID());
        UUID behind = UUID.randomUUID();
        tracker.recordAck(behind, 4L, UUID.randomUUID());
        UUID fresh = UUID.randomUUID();

        assertTrue(tracker.recordEncodeFailure(6L, 0L));
        assertEquals(5L, tracker.publishedRevision(),
                "unencodable world revision must not advance the published revision");
        assertFalse(tracker.shouldSend(current, 0L, false), "acked published client receives nothing");
        assertTrue(tracker.shouldSend(behind, 0L, false), "behind client is served retained published revision");
        assertTrue(tracker.shouldSend(fresh, 0L, false), "new client is served retained published revision");
        assertEquals(MapSyncTracker.SyncRequestAction.SEND,
                tracker.handleSyncRequest(behind, 4L, 0L));
        assertEquals(MapSyncTracker.SyncRequestAction.UP_TO_DATE,
                tracker.handleSyncRequest(current, 4L, 0L));
        assertEquals(5L, tracker.ackedRevision(current), "stale client report must not lower acked revision");

        UUID transfer = UUID.randomUUID();
        tracker.recordSendAttempt(fresh, MapSyncTracker.TransferKind.SNAPSHOT, 5L, transfer, 0L);
        tracker.recordAck(fresh, 6L, transfer);
        assertEquals(5L, tracker.ackedRevision(fresh),
                "ACK for the unpublished revision clamps to the published revision");
        assertFalse(tracker.shouldSend(fresh, 100L, false));

        assertFalse(tracker.canAttemptEncode(6L, 5L), "encode retry remains bounded");
        assertTrue(tracker.canAttemptEncode(6L, MapSyncTracker.ENCODE_RETRY_TICKS));
        tracker.recordEncodeSuccess(6L);
        tracker.recordPublished(6L);
        assertEquals(6L, tracker.publishedRevision());
        assertTrue(tracker.shouldSend(current, MapSyncTracker.ENCODE_RETRY_TICKS, false),
                "once a later revision encodes and publishes, clients receive it normally");
    }

    @Test
    void cartographyCanServeRetainedSnapshotWhenWorldRevisionIsUnpublished() {
        MapSnapshot retained = new MapSnapshot(5L, List.of(), List.of(), Map.of());
        assertTrue(CartographyService.canServePublishedState(5L, 6L, retained));
        assertFalse(CartographyService.canServePublishedState(5L, 6L, null));
        assertFalse(CartographyService.canServePublishedState(-1L, 6L, retained));
        assertFalse(CartographyService.canServePublishedState(5L, -1L, retained));

        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(5L);
        UUID player = UUID.randomUUID();
        assertTrue(tracker.shouldSend(player, 0L, false));
        tracker.recordSendAttempt(player, MapSyncTracker.TransferKind.SNAPSHOT, 5L, UUID.randomUUID(), 0L);
        assertTrue(tracker.recordAck(player, 5L, UUID.randomUUID()));
        assertFalse(tracker.shouldSend(player, 100L, false));
        tracker.recordPublished(6L);
        assertTrue(tracker.shouldSend(player, 100L, false));
    }

    @Test
    void encodeFailureCadenceIsBoundedPerRevision() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(5L);
        assertTrue(tracker.recordEncodeFailure(5L, 0L));
        assertTrue(tracker.recordEncodeFailure(6L, 0L));
        assertEquals(2L, tracker.encodeFailures());
        assertFalse(tracker.canAttemptEncode(5L, 5L));
        assertFalse(tracker.canAttemptEncode(6L, 5L));
        assertTrue(tracker.canAttemptEncode(5L, MapSyncTracker.ENCODE_RETRY_TICKS));
        assertTrue(tracker.canAttemptEncode(6L, MapSyncTracker.ENCODE_RETRY_TICKS));
        assertTrue(tracker.recordEncodeFailure(5L, MapSyncTracker.ENCODE_RETRY_TICKS));
        assertTrue(tracker.recordEncodeFailure(6L, MapSyncTracker.ENCODE_RETRY_TICKS));
        assertEquals(4L, tracker.encodeFailures());
        tracker.recordEncodeSuccess(5L);
        assertTrue(tracker.canAttemptEncode(5L, MapSyncTracker.ENCODE_RETRY_TICKS + 1L));
        assertFalse(tracker.canAttemptEncode(6L, MapSyncTracker.ENCODE_RETRY_TICKS + 1L));
    }

    @Test
    void disconnectedPlayersArePrunedFromTrackerState() {
        MapSyncTracker tracker = new MapSyncTracker();
        tracker.recordPublished(1L);
        UUID online = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        tracker.recordSendAttempt(offline, MapSyncTracker.TransferKind.SNAPSHOT, 1L, UUID.randomUUID(), 0L);
        tracker.recordAck(online, 1L, UUID.randomUUID());
        tracker.retainPlayers(Set.of(online));
        assertEquals(-1L, tracker.ackedRevision(offline));
        assertNull(tracker.pending(offline));
        assertEquals(1L, tracker.ackedRevision(online));
        assertEquals(Map.of(online, 1L), tracker.ackedRevisions());
    }

    @Test
    void clientResyncFlagRemainsUntilTransferIsApplied() throws Exception {
        ClientMapCache.reset();
        assertEquals(ClientMapCache.Result.REJECTED_RESYNC,
                ClientMapCache.acceptTransfer(0, null, 2L, 0, 1, 1, 0, new byte[] {1}));
        assertTrue(ClientMapCache.resyncNeeded());

        List<MapMarker> markers = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            markers.add(new MapMarker(UUID.randomUUID(), "minecraft:overworld", i, 64, i,
                    "SettlementMarkerLongName" + i, FACTION_A, "New World Union", "SETTLEMENT", "town",
                    "ACTIVE", 0x3B82F6, "NW", 30L));
        }
        MapSnapshot snapshot = new MapSnapshot(2L, markers, List.of(), Map.of(FACTION_A, "New World Union"));
        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        List<byte[]> pages = pages(encoded);
        assertTrue(pages.size() >= 2);
        UUID transfer = UUID.randomUUID();
        int crc = ClientMapCache.crc32(encoded);
        for (int i = 0; i < pages.size() - 1; i++) {
            ClientMapCache.Result result = ClientMapCache.acceptTransfer(0, transfer, 2L, i, pages.size(),
                    encoded.length, crc, pages.get(i));
            assertEquals(ClientMapCache.Result.ACCEPTED, result);
            assertTrue(ClientMapCache.resyncNeeded(), "resync flag must survive partial transfer acceptance");
        }
        ClientMapCache.Result applied = ClientMapCache.acceptTransfer(0, transfer, 2L, pages.size() - 1,
                pages.size(), encoded.length, crc, pages.get(pages.size() - 1));
        assertEquals(ClientMapCache.Result.APPLIED, applied);
        assertFalse(ClientMapCache.resyncNeeded(), "only APPLIED clears the resync flag");
        assertEquals(2L, ClientMapCache.revision());
    }

    @Test
    void ackPayloadValidatesBoundsAndProtocolVersionBumped() {
        assertEquals("2", MapNetwork.PROTOCOL_VERSION);
        UUID transfer = UUID.randomUUID();
        MapNetwork.ClientAckPayload ack = new MapNetwork.ClientAckPayload(7L, transfer);
        assertEquals(7L, ack.revision());
        assertEquals(transfer, ack.transferId());
        assertEquals(MapNetwork.CLIENT_ACK_TYPE, ack.type());
        assertThrows(IllegalArgumentException.class, () -> new MapNetwork.ClientAckPayload(-1L, transfer));
        assertThrows(IllegalArgumentException.class, () -> new MapNetwork.ClientAckPayload(1L, null));
        assertFalse(MapNetwork.sendClientAck(-1L, transfer));
        assertFalse(MapNetwork.sendClientAck(1L, null));
    }

    private static List<byte[]> pages(byte[] data) {
        List<byte[]> pages = new ArrayList<>();
        int offset = 0;
        while (offset < data.length) {
            int length = Math.min(ClientMapCache.MAX_PAGE_BYTES, data.length - offset);
            byte[] chunk = new byte[length];
            System.arraycopy(data, offset, chunk, 0, length);
            offset += length;
            pages.add(chunk);
        }
        return pages;
    }
}
