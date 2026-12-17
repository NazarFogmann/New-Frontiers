// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.network;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.CartographyService;
import com.newfrontiers.cartography.ClientMapCache;
import com.newfrontiers.cartography.MapCodec;
import io.netty.handler.codec.DecoderException;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Versioned bounded New Frontiers cartography protocol. Works with or without Xaero mods. */
public final class MapNetwork {
    public static final String PROTOCOL_VERSION = "2";
    public static final int TRANSFER_KIND_SNAPSHOT = 0;
    public static final int TRANSFER_KIND_DELTA = 1;

    public static final CustomPacketPayload.Type<TransferPayload> TRANSFER_TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NewFrontiers.MODID, "map_transfer"));
    public static final CustomPacketPayload.Type<SyncRequestPayload> SYNC_REQUEST_TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NewFrontiers.MODID, "map_sync_request"));
    public static final CustomPacketPayload.Type<ClientStatusPayload> CLIENT_STATUS_TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NewFrontiers.MODID, "map_client_status"));
    public static final CustomPacketPayload.Type<ClientAckPayload> CLIENT_ACK_TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NewFrontiers.MODID, "map_client_ack"));

    private MapNetwork() {
    }

    public record TransferPayload(int kind, UUID transferId, long revision, int pageIndex, int pageCount,
                                  int totalBytes, int crc32, byte[] data) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, TransferPayload> CODEC = StreamCodec.of(
                TransferPayload::encode, TransferPayload::decode);

        public TransferPayload {
            data = data == null ? new byte[0] : data.clone();
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TRANSFER_TYPE;
        }

        private static void encode(RegistryFriendlyByteBuf buf, TransferPayload payload) {
            buf.writeVarInt(payload.kind);
            buf.writeUUID(payload.transferId);
            buf.writeLong(payload.revision);
            buf.writeVarInt(payload.pageIndex);
            buf.writeVarInt(payload.pageCount);
            buf.writeVarInt(payload.totalBytes);
            buf.writeInt(payload.crc32);
            buf.writeVarInt(payload.data.length);
            buf.writeBytes(payload.data);
        }

        private static TransferPayload decode(RegistryFriendlyByteBuf buf) {
            try {
                int kind = buf.readVarInt();
                UUID id = buf.readUUID();
                long revision = buf.readLong();
                int pageIndex = buf.readVarInt();
                int pageCount = buf.readVarInt();
                int totalBytes = buf.readVarInt();
                int crc = buf.readInt();
                int length = buf.readVarInt();
                if (kind < 0 || kind > 1 || revision < 0 || pageIndex < 0 || pageCount < 1
                        || pageCount > ClientMapCache.MAX_PAGES || totalBytes < 1
                        || totalBytes > MapCodec.MAX_ENCODED_BYTES
                        || length < 0 || length > ClientMapCache.MAX_PAGE_BYTES || length > totalBytes) {
                    throw new DecoderException("invalid map transfer header");
                }
                byte[] data = new byte[length];
                buf.readBytes(data);
                return new TransferPayload(kind, id, revision, pageIndex, pageCount, totalBytes, crc, data);
            } catch (DecoderException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new DecoderException("invalid map transfer payload", e);
            }
        }
    }

    public record SyncRequestPayload(long revision) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncRequestPayload> CODEC = StreamCodec.of(
                (buf, payload) -> buf.writeLong(payload.revision),
                buf -> new SyncRequestPayload(buf.readLong()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return SYNC_REQUEST_TYPE;
        }
    }

    public record ClientStatusPayload(boolean minimapPresent, String minimapVersion,
                                      boolean worldMapPresent, String worldMapVersion,
                                      String minimapStatus, String worldMapStatus) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientStatusPayload> CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeBoolean(payload.minimapPresent);
                    buf.writeUtf(payload.minimapVersion == null ? "" : payload.minimapVersion, 64);
                    buf.writeBoolean(payload.worldMapPresent);
                    buf.writeUtf(payload.worldMapVersion == null ? "" : payload.worldMapVersion, 64);
                    buf.writeUtf(payload.minimapStatus == null ? "" : payload.minimapStatus, 64);
                    buf.writeUtf(payload.worldMapStatus == null ? "" : payload.worldMapStatus, 64);
                },
                buf -> new ClientStatusPayload(buf.readBoolean(), buf.readUtf(64), buf.readBoolean(),
                        buf.readUtf(64), buf.readUtf(64), buf.readUtf(64)));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return CLIENT_STATUS_TYPE;
        }
    }

    /** Client-to-server acknowledgement sent only after a transfer was actually APPLIED. */
    public record ClientAckPayload(long revision, UUID transferId) implements CustomPacketPayload {
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientAckPayload> CODEC = StreamCodec.of(
                ClientAckPayload::encode, ClientAckPayload::decode);

        public ClientAckPayload {
            if (revision < 0L) {
                throw new IllegalArgumentException("map ack revision must not be negative");
            }
            if (transferId == null) {
                throw new IllegalArgumentException("map ack transfer id is required");
            }
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return CLIENT_ACK_TYPE;
        }

        private static void encode(RegistryFriendlyByteBuf buf, ClientAckPayload payload) {
            buf.writeLong(payload.revision);
            buf.writeUUID(payload.transferId);
        }

        private static ClientAckPayload decode(RegistryFriendlyByteBuf buf) {
            try {
                long revision = buf.readLong();
                UUID transferId = buf.readUUID();
                if (revision < 0L) {
                    throw new DecoderException("invalid map ack revision");
                }
                return new ClientAckPayload(revision, transferId);
            } catch (DecoderException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new DecoderException("invalid map ack payload", e);
            }
        }
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(TRANSFER_TYPE, TransferPayload.CODEC, MapNetwork::handleTransfer);
        registrar.playToServer(SYNC_REQUEST_TYPE, SyncRequestPayload.CODEC, MapNetwork::handleSyncRequest);
        registrar.playToServer(CLIENT_STATUS_TYPE, ClientStatusPayload.CODEC, MapNetwork::handleClientStatus);
        registrar.playToServer(CLIENT_ACK_TYPE, ClientAckPayload.CODEC, MapNetwork::handleClientAck);
    }

    private static void handleTransfer(TransferPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ClientMapCache.Result result = ClientMapCache.acceptTransfer(payload.kind(),
                    payload.transferId(), payload.revision(), payload.pageIndex(), payload.pageCount(),
                    payload.totalBytes(), payload.crc32(), payload.data());
            if (result == ClientMapCache.Result.APPLIED
                    || (result == ClientMapCache.Result.IGNORED_STALE_OR_DUPLICATE
                    && payload.revision() == ClientMapCache.revision())) {
                // A duplicate transfer for the already-applied revision still confirms ownership
                // of that revision, so a lost ACK does not cause unbounded delta resends.
                sendClientAck(payload.revision(), payload.transferId());
            }
        });
    }

    private static void handleSyncRequest(SyncRequestPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                CartographyService.current().ifPresent(service -> service.handleSyncRequest(player, payload));
            }
        });
    }

    private static void handleClientStatus(ClientStatusPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                CartographyService.current().ifPresent(service -> service.handleClientStatus(player, payload));
            }
        });
    }

    private static void handleClientAck(ClientAckPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                CartographyService.current().ifPresent(service -> service.handleClientAck(player, payload));
            }
        });
    }

    public static int sendTransfer(ServerPlayer player, int kind, UUID transferId, long revision, byte[] bytes) {
        if (player == null || bytes == null || bytes.length == 0) return 0;
        if (bytes.length > MapCodec.MAX_ENCODED_BYTES) {
            NewFrontiers.LOGGER.warn("Refusing oversized map transfer {} bytes for {}", bytes.length, player.getName().getString());
            return 0;
        }
        int pageCount = (bytes.length + ClientMapCache.MAX_PAGE_BYTES - 1) / ClientMapCache.MAX_PAGE_BYTES;
        if (pageCount < 1 || pageCount > ClientMapCache.MAX_PAGES) {
            NewFrontiers.LOGGER.warn("Refusing map transfer with {} pages", pageCount);
            return 0;
        }
        int crc = ClientMapCache.crc32(bytes);
        int offset = 0;
        for (int page = 0; page < pageCount; page++) {
            int length = Math.min(ClientMapCache.MAX_PAGE_BYTES, bytes.length - offset);
            byte[] chunk = new byte[length];
            System.arraycopy(bytes, offset, chunk, 0, length);
            offset += length;
            PacketDistributor.sendToPlayer(player, new TransferPayload(kind, transferId, revision, page,
                    pageCount, bytes.length, crc, chunk));
        }
        return pageCount;
    }

    public static void sendSyncRequest(long knownRevision) {
        PacketDistributor.sendToServer(new SyncRequestPayload(Math.max(-1L, knownRevision)));
    }

    public static void sendClientStatus(ClientStatusPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    /** Sends an ACK for an applied transfer; safely ignored when no server connection is present. */
    public static boolean sendClientAck(long revision, UUID transferId) {
        if (revision < 0L || transferId == null) {
            return false;
        }
        try {
            PacketDistributor.sendToServer(new ClientAckPayload(revision, transferId));
            return true;
        } catch (RuntimeException e) {
            NewFrontiers.LOGGER.debug("Map client ACK could not be sent: {}", e.getMessage());
            return false;
        }
    }
}
