// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Validated persistent Generation 2.8 physical trade caravan records. */
public final class TradeCaravanRecords {
    public static final int MAX_CARGO_STACKS = 128;
    public static final int MAX_ROUTE_POINTS = 4096;
    public static final int MAX_ESCORTS = 16;
    public static final int MAX_INCIDENTS = 256;
    public static final int MAX_PENDING_SLOTS = 2048;

    private TradeCaravanRecords() {
    }

    public enum ShipmentStage {
        IN_TRANSIT,
        ARRIVED,
        RETURNING,
        RECOVERY_REQUIRED,
        DELIVERING,
        RETURNING_FINALIZE,
        DELIVERED,
        CANCELLED,
        ROBBED,
        LOST;

        public boolean terminal() {
            return this == DELIVERED || this == CANCELLED || this == ROBBED || this == LOST;
        }

        public boolean active() {
            return !terminal();
        }
    }

    public enum IncidentType {
        ROBBERY,
        DESTRUCTION,
        RECOVERY,
        ROUTE_BLOCKED,
        SETTLEMENT_UNAVAILABLE
    }

    public enum PurseStatus {
        HELD,
        SETTLED,
        REFUNDED,
        STOLEN
    }

    private static List<ItemStack> copyStacks(List<ItemStack> stacks, String field) {
        if (stacks == null) return List.of();
        if (stacks.size() > MAX_CARGO_STACKS) {
            throw new IllegalArgumentException(field + " exceeds bounded stack count");
        }
        List<ItemStack> copy = new ArrayList<>();
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            if (stack.getCount() <= 0 || stack.getCount() > stack.getMaxStackSize()) {
                throw new IllegalArgumentException(field + " has invalid stack count");
            }
            copy.add(stack.copy());
        }
        return List.copyOf(copy);
    }

    private static ListTag stacksTag(List<ItemStack> stacks) {
        return ArmoryRecords.stacksToTag(stacks);
    }

    private static ListTag blockPosTag(List<BlockPos> positions) {
        ListTag list = new ListTag();
        for (BlockPos pos : positions) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", pos.asLong());
            list.add(entry);
        }
        return list;
    }

    private static List<BlockPos> blockPosFromTag(Tag tag) throws SettlementDataException {
        List<BlockPos> result = new ArrayList<>();
        if (!(tag instanceof ListTag list)) return result;
        if (list.size() > MAX_ROUTE_POINTS) throw new SettlementDataException("caravan route exceeds bounded points");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (!entry.contains("pos", Tag.TAG_LONG)) throw new SettlementDataException("malformed caravan route point");
            result.add(BlockPos.of(entry.getLong("pos")));
        }
        return result;
    }

    /** One touched physical container slot captured before a delivery/return transfer. */
    public record SlotSnapshot(BlockPos pos, int slot, ItemStack pre, ItemStack post) {
        public SlotSnapshot {
            Objects.requireNonNull(pos, "slot pos");
            if (slot < 0) throw new IllegalArgumentException("slot index must not be negative");
            pre = pre == null ? ItemStack.EMPTY : pre.copy();
            post = post == null ? ItemStack.EMPTY : post.copy();
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("pos", pos.asLong());
            tag.putInt("slot", slot);
            ArmoryRecords.putStack(tag, "pre", pre);
            ArmoryRecords.putStack(tag, "post", post);
            return tag;
        }

        public static SlotSnapshot fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null || !tag.contains("pos", Tag.TAG_LONG) || !tag.contains("slot", Tag.TAG_INT)) {
                throw new SettlementDataException("malformed pending transfer slot");
            }
            return new SlotSnapshot(BlockPos.of(tag.getLong("pos")), tag.getInt("slot"),
                    ArmoryRecords.getStack(tag, "pre"), ArmoryRecords.getStack(tag, "post"));
        }
    }

    /**
     * Persisted intent written before touching destination/source containers, capturing exact
     * touched-slot pre/post stacks, cargo and money so a restart can verify or roll back without
     * duplicating or losing items/credits.
     */
    public record PendingTransfer(String kind, List<SlotSnapshot> slots, List<ItemStack> cargo,
                                  long moneyAmount, long tick) {
        public static final String KIND_DELIVER = "DELIVER";
        public static final String KIND_RETURN = "RETURN";

        public PendingTransfer {
            kind = kind == null ? "" : kind;
            if (!KIND_DELIVER.equals(kind) && !KIND_RETURN.equals(kind)) {
                throw new IllegalArgumentException("pending transfer kind must be DELIVER or RETURN");
            }
            slots = slots == null ? List.of() : List.copyOf(slots);
            if (slots.size() > MAX_PENDING_SLOTS) {
                throw new IllegalArgumentException("pending transfer exceeds bounded slot count");
            }
            cargo = copyStacks(cargo, "pendingTransferCargo");
            if (moneyAmount < 0L) throw new IllegalArgumentException("pending money must not be negative");
            tick = Math.max(0L, tick);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("kind", kind);
            ListTag slotList = new ListTag();
            for (SlotSnapshot snapshot : slots) slotList.add(snapshot.toTag());
            tag.put("slots", slotList);
            tag.put("cargo", stacksTag(cargo));
            tag.putLong("moneyAmount", moneyAmount);
            tag.putLong("tick", tick);
            return tag;
        }

        public static PendingTransfer fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null) throw new SettlementDataException("pending transfer is missing");
            try {
                List<SlotSnapshot> slots = new ArrayList<>();
                if (tag.get("slots") instanceof ListTag list) {
                    if (list.size() > MAX_PENDING_SLOTS) {
                        throw new SettlementDataException("pending transfer exceeds bounded slot count");
                    }
                    for (int i = 0; i < list.size(); i++) {
                        slots.add(SlotSnapshot.fromTag(list.getCompound(i)));
                    }
                }
                return new PendingTransfer(tag.getString("kind"), slots,
                        ArmoryRecords.stacksFromTag(tag.get("cargo")), tag.getLong("moneyAmount"),
                        tag.getLong("tick"));
            } catch (SettlementDataException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new SettlementDataException("malformed pending transfer: " + e.getMessage(), e);
            }
        }
    }

    public record TradeShipmentRecord(
            UUID id,
            UUID sourceSettlementId,
            UUID destinationSettlementId,
            String sourceFaction,
            String destinationFaction,
            String dimension,
            List<ItemStack> manifestCargo,
            List<ItemStack> stolenCargo,
            List<ItemStack> deliveredCargo,
            List<ItemStack> droppedCargo,
            long paymentAmount,
            long paymentDelivered,
            long paymentRefunded,
            long paymentStolen,
            List<BlockPos> route,
            int waypointIndex,
            UUID caravanEntityId,
            List<UUID> escortNpcIds,
            ShipmentStage stage,
            String message,
            int robberyCount,
            long nextRobberyTick,
            long createdTick,
            long updatedTick,
            BlockPos lastCarrierPos,
            ShipmentStage resumeStage,
            PendingTransfer pendingTransfer) {

        /** Backwards-compatible 24-argument constructor from before carrier/resume/pending fields. */
        public TradeShipmentRecord(UUID id, UUID sourceSettlementId, UUID destinationSettlementId,
                String sourceFaction, String destinationFaction, String dimension,
                List<ItemStack> manifestCargo, List<ItemStack> stolenCargo, List<ItemStack> deliveredCargo,
                List<ItemStack> droppedCargo, long paymentAmount, long paymentDelivered,
                long paymentRefunded, long paymentStolen, List<BlockPos> route, int waypointIndex,
                UUID caravanEntityId, List<UUID> escortNpcIds, ShipmentStage stage, String message,
                int robberyCount, long nextRobberyTick, long createdTick, long updatedTick) {
            this(id, sourceSettlementId, destinationSettlementId, sourceFaction, destinationFaction,
                    dimension, manifestCargo, stolenCargo, deliveredCargo, droppedCargo, paymentAmount,
                    paymentDelivered, paymentRefunded, paymentStolen, route, waypointIndex,
                    caravanEntityId, escortNpcIds, stage, message, robberyCount, nextRobberyTick,
                    createdTick, updatedTick, null, null, null);
        }

        public TradeShipmentRecord {
            Objects.requireNonNull(id, "shipment id");
            Objects.requireNonNull(sourceSettlementId, "source settlement");
            Objects.requireNonNull(destinationSettlementId, "destination settlement");
            if (sourceSettlementId.equals(destinationSettlementId)) {
                throw new IllegalArgumentException("shipment source and destination must differ");
            }
            sourceFaction = sourceFaction == null ? "" : sourceFaction;
            destinationFaction = destinationFaction == null ? "" : destinationFaction;
            if (ResourceLocation.tryParse(dimension == null ? "" : dimension) == null) {
                throw new IllegalArgumentException("invalid shipment dimension");
            }
            manifestCargo = copyStacks(manifestCargo, "manifestCargo");
            stolenCargo = copyStacks(stolenCargo, "stolenCargo");
            deliveredCargo = copyStacks(deliveredCargo, "deliveredCargo");
            droppedCargo = copyStacks(droppedCargo, "droppedCargo");
            if (routineTotal(manifestCargo) <= 0) {
                throw new IllegalArgumentException("manifest cargo must not be empty");
            }
            if (paymentAmount < 0 || paymentDelivered < 0 || paymentRefunded < 0 || paymentStolen < 0) {
                throw new IllegalArgumentException("shipment monetary amounts must not be negative");
            }
            long accountedPayments;
            try {
                accountedPayments = Math.addExact(Math.addExact(paymentDelivered, paymentRefunded),
                        paymentStolen);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("shipment monetary settlement overflow", e);
            }
            if (accountedPayments > paymentAmount) {
                throw new IllegalArgumentException("shipment monetary settlement exceeds escrow amount");
            }
            route = route == null ? List.of() : List.copyOf(route);
            if (route.size() > MAX_ROUTE_POINTS) {
                throw new IllegalArgumentException("shipment route exceeds bounded " + MAX_ROUTE_POINTS + " points");
            }
            waypointIndex = Math.max(0, Math.min(waypointIndex, route.size()));
            escortNpcIds = escortNpcIds == null ? List.of() : List.copyOf(new LinkedHashSet<>(escortNpcIds));
            if (escortNpcIds.size() > MAX_ESCORTS) {
                throw new IllegalArgumentException("shipment escort list exceeds bounded " + MAX_ESCORTS);
            }
            stage = stage == null ? ShipmentStage.IN_TRANSIT : stage;
            message = message == null ? "" : (message.length() > 256 ? message.substring(0, 256) : message);
            robberyCount = Math.max(0, robberyCount);
            nextRobberyTick = Math.max(0L, nextRobberyTick);
            createdTick = Math.max(0L, createdTick);
            updatedTick = Math.max(createdTick, updatedTick);
            lastCarrierPos = lastCarrierPos == null ? null : lastCarrierPos.immutable();
        }

        private static long routineTotal(List<ItemStack> stacks) {
            long total = 0L;
            for (ItemStack stack : stacks) total += stack.getCount();
            return total;
        }

        public ResourceKey<Level> dimensionKey() {
            return ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dimension));
        }

        public long remainingPayment() {
            return Math.max(0L, paymentAmount - paymentDelivered - paymentRefunded - paymentStolen);
        }

        private TradeShipmentRecord next(ShipmentStage nextStage, String note, long tick,
                List<ItemStack> nextManifest, List<ItemStack> nextStolen, List<ItemStack> nextDelivered,
                List<ItemStack> nextDropped, long deliveredMoney, long refundedMoney, long stolenMoney,
                List<BlockPos> nextRoute, int nextWaypoint, UUID nextEntity, List<UUID> nextEscorts,
                int nextRobberyCount, long nextRobberyTick, BlockPos carrierPos, ShipmentStage nextResume,
                PendingTransfer nextPending) {
            return new TradeShipmentRecord(id, sourceSettlementId, destinationSettlementId, sourceFaction,
                    destinationFaction, dimension, nextManifest, nextStolen, nextDelivered, nextDropped,
                    paymentAmount, Math.addExact(paymentDelivered, deliveredMoney),
                    Math.addExact(paymentRefunded, refundedMoney),
                    Math.addExact(paymentStolen, stolenMoney), nextRoute, nextWaypoint, nextEntity,
                    nextEscorts, nextStage, note, nextRobberyCount, nextRobberyTick, createdTick, tick,
                    carrierPos, nextResume, nextPending);
        }

        public TradeShipmentRecord withLifecycle(ShipmentStage nextStage, String note, long tick) {
            return next(nextStage, note, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withLifecycleAndResume(ShipmentStage nextStage,
                ShipmentStage nextResume, String note, long tick) {
            return next(nextStage, note, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, nextResume, pendingTransfer);
        }

        public TradeShipmentRecord withResume(ShipmentStage nextResume, long tick) {
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, nextResume, pendingTransfer);
        }

        public TradeShipmentRecord withCarrierPos(BlockPos pos, long tick) {
            if (pos == null || pos.equals(lastCarrierPos)) return this;
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, pos.immutable(), resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withPendingTransfer(PendingTransfer pending, ShipmentStage nextStage,
                String note, long tick) {
            return next(nextStage, note, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, resumeStage, pending);
        }

        public TradeShipmentRecord withCaravan(UUID entityId, List<UUID> escorts, long tick) {
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, waypointIndex, entityId, escorts, robberyCount, nextRobberyTick,
                    lastCarrierPos, resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withRoute(List<BlockPos> nextRoute, int nextIndex, long tick) {
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, nextRoute, nextIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withProgress(int nextWaypointIndex, long tick) {
            if (nextWaypointIndex == waypointIndex) return this;
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, nextWaypointIndex, caravanEntityId, escortNpcIds, robberyCount,
                    nextRobberyTick, lastCarrierPos, resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withLoss(List<ItemStack> newlyStolen, List<ItemStack> newlyDropped,
                                            long stolenMoney, long deliveredMoney, long refundedMoney,
                                            long nextRobberyTick, String note, long tick) {
            List<ItemStack> stolen = new ArrayList<>(stolenCargo);
            if (newlyStolen != null) stolen.addAll(newlyStolen);
            List<ItemStack> dropped = new ArrayList<>(droppedCargo);
            if (newlyDropped != null) dropped.addAll(newlyDropped);
            return next(stage, note, tick, manifestCargo, stolen, deliveredCargo, dropped, deliveredMoney,
                    refundedMoney, stolenMoney, route, waypointIndex, caravanEntityId, escortNpcIds,
                    robberyCount, nextRobberyTick, lastCarrierPos, resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withRobbery(int countIncrement, int nextWaypoint, long tick) {
            return next(stage, message, tick, manifestCargo, stolenCargo, deliveredCargo, droppedCargo,
                    0L, 0L, 0L, route, nextWaypoint, caravanEntityId, escortNpcIds,
                    robberyCount + Math.max(0, countIncrement), nextRobberyTick, lastCarrierPos,
                    resumeStage, pendingTransfer);
        }

        public TradeShipmentRecord withDelivery(List<ItemStack> deliveredStacks, long deliveredMoney,
                                                String note, long tick) {
            List<ItemStack> delivered = new ArrayList<>(deliveredCargo);
            if (deliveredStacks != null) delivered.addAll(deliveredStacks);
            return next(stage, note, tick, manifestCargo, stolenCargo, delivered, droppedCargo,
                    deliveredMoney, 0L, 0L, route, waypointIndex, caravanEntityId, escortNpcIds,
                    robberyCount, nextRobberyTick, lastCarrierPos, resumeStage, pendingTransfer);
        }

        public List<ItemStack> remainingManifestCargo() {
            Map<String, Integer> subtract = new LinkedHashMap<>();
            for (ItemStack s : stolenCargo) subtract.merge(stackKey(s), s.getCount(), Integer::sum);
            for (ItemStack s : droppedCargo) subtract.merge(stackKey(s), s.getCount(), Integer::sum);
            for (ItemStack s : deliveredCargo) subtract.merge(stackKey(s), s.getCount(), Integer::sum);
            List<ItemStack> remaining = new ArrayList<>();
            for (ItemStack source : manifestCargo) {
                int count = source.getCount();
                String key = stackKey(source);
                int remove = Math.min(count, subtract.getOrDefault(key, 0));
                if (remove > 0) subtract.put(key, subtract.get(key) - remove);
                count -= remove;
                if (count > 0) remaining.add(source.copyWithCount(count));
            }
            return List.copyOf(remaining);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putUUID("sourceSettlementId", sourceSettlementId);
            tag.putUUID("destinationSettlementId", destinationSettlementId);
            tag.putString("sourceFaction", sourceFaction);
            tag.putString("destinationFaction", destinationFaction);
            tag.putString("dimension", dimension);
            tag.put("manifestCargo", stacksTag(manifestCargo));
            tag.put("stolenCargo", stacksTag(stolenCargo));
            tag.put("deliveredCargo", stacksTag(deliveredCargo));
            tag.put("droppedCargo", stacksTag(droppedCargo));
            tag.putLong("paymentAmount", paymentAmount);
            tag.putLong("paymentDelivered", paymentDelivered);
            tag.putLong("paymentRefunded", paymentRefunded);
            tag.putLong("paymentStolen", paymentStolen);
            tag.put("route", blockPosTag(route));
            tag.putInt("waypointIndex", waypointIndex);
            if (caravanEntityId != null) tag.putUUID("caravanEntityId", caravanEntityId);
            ListTag escorts = new ListTag();
            for (UUID npcId : escortNpcIds) {
                CompoundTag entry = new CompoundTag();
                entry.putUUID("npcId", npcId);
                escorts.add(entry);
            }
            tag.put("escortNpcIds", escorts);
            tag.putString("stage", stage.name());
            tag.putString("message", message);
            tag.putInt("robberyCount", robberyCount);
            tag.putLong("nextRobberyTick", nextRobberyTick);
            tag.putLong("createdTick", createdTick);
            tag.putLong("updatedTick", updatedTick);
            if (lastCarrierPos != null) tag.putLong("lastCarrierPos", lastCarrierPos.asLong());
            if (resumeStage != null) tag.putString("resumeStage", resumeStage.name());
            if (pendingTransfer != null) tag.put("pendingTransfer", pendingTransfer.toTag());
            return tag;
        }

        public static TradeShipmentRecord fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null) throw new SettlementDataException("shipment record is missing");
            try {
                List<UUID> escorts = new ArrayList<>();
                if (tag.get("escortNpcIds") instanceof ListTag list) {
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag entry = list.getCompound(i);
                        if (!entry.hasUUID("npcId")) throw new SettlementDataException("malformed escort id");
                        escorts.add(entry.getUUID("npcId"));
                    }
                }
                BlockPos lastCarrierPos = tag.contains("lastCarrierPos", Tag.TAG_LONG)
                        ? BlockPos.of(tag.getLong("lastCarrierPos")) : null;
                ShipmentStage resumeStage = tag.contains("resumeStage", Tag.TAG_STRING)
                        && !tag.getString("resumeStage").isEmpty()
                        ? ShipmentStage.valueOf(tag.getString("resumeStage")) : null;
                PendingTransfer pendingTransfer = tag.contains("pendingTransfer", Tag.TAG_COMPOUND)
                        ? PendingTransfer.fromTag(tag.getCompound("pendingTransfer")) : null;
                return new TradeShipmentRecord(
                        requireUuid(tag, "id"),
                        requireUuid(tag, "sourceSettlementId"),
                        requireUuid(tag, "destinationSettlementId"),
                        tag.getString("sourceFaction"),
                        tag.getString("destinationFaction"),
                        tag.getString("dimension"),
                        ArmoryRecords.stacksFromTag(tag.get("manifestCargo")),
                        ArmoryRecords.stacksFromTag(tag.get("stolenCargo")),
                        ArmoryRecords.stacksFromTag(tag.get("deliveredCargo")),
                        ArmoryRecords.stacksFromTag(tag.get("droppedCargo")),
                        tag.getLong("paymentAmount"),
                        tag.getLong("paymentDelivered"),
                        tag.getLong("paymentRefunded"),
                        tag.getLong("paymentStolen"),
                        blockPosFromTag(tag.get("route")),
                        tag.getInt("waypointIndex"),
                        tag.hasUUID("caravanEntityId") ? tag.getUUID("caravanEntityId") : null,
                        escorts,
                        ShipmentStage.valueOf(tag.getString("stage")),
                        tag.getString("message"),
                        tag.getInt("robberyCount"),
                        tag.getLong("nextRobberyTick"),
                        tag.getLong("createdTick"),
                        tag.getLong("updatedTick"),
                        lastCarrierPos, resumeStage, pendingTransfer);
            } catch (SettlementDataException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new SettlementDataException("malformed trade shipment: " + e.getMessage(), e);
            }
        }
    }

    public record TradeCaravanPurseRecord(
            UUID shipmentId,
            UUID sourceSettlementId,
            UUID destinationSettlementId,
            long initialAmount,
            long remaining,
            long delivered,
            long refunded,
            long stolen,
            PurseStatus status,
            UUID caravanEntityId,
            int revision,
            long updatedTick) {

        public TradeCaravanPurseRecord {
            Objects.requireNonNull(shipmentId, "shipment id");
            Objects.requireNonNull(sourceSettlementId, "source settlement");
            Objects.requireNonNull(destinationSettlementId, "destination settlement");
            if (initialAmount < 0 || remaining < 0 || delivered < 0 || refunded < 0 || stolen < 0) {
                throw new IllegalArgumentException("caravan purse amounts must not be negative");
            }
            long accounted;
            try {
                accounted = Math.addExact(Math.addExact(remaining, delivered),
                        Math.addExact(refunded, stolen));
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("caravan purse amount overflow", e);
            }
            if (accounted != initialAmount) {
                throw new IllegalArgumentException("caravan purse amounts do not conserve initial escrow");
            }
            status = status == null ? PurseStatus.HELD : status;
            revision = Math.max(0, revision);
            updatedTick = Math.max(0L, updatedTick);
        }

        public static TradeCaravanPurseRecord escrow(UUID shipmentId, UUID sourceId, UUID destinationId,
                                                    long amount, UUID entityId, long tick) {
            return new TradeCaravanPurseRecord(shipmentId, sourceId, destinationId, amount, amount,
                    0L, 0L, 0L, amount == 0L ? PurseStatus.SETTLED : PurseStatus.HELD, entityId, 1, tick);
        }

        public TradeCaravanPurseRecord withCaravan(UUID entityId, long tick) {
            return new TradeCaravanPurseRecord(shipmentId, sourceSettlementId, destinationSettlementId,
                    initialAmount, remaining, delivered, refunded, stolen, status, entityId, revision + 1, tick);
        }

        public TradeCaravanPurseRecord deliver(long amount, long tick) {
            if (amount < 0 || amount > remaining) throw new IllegalArgumentException("invalid delivery amount");
            return new TradeCaravanPurseRecord(shipmentId, sourceSettlementId, destinationSettlementId,
                    initialAmount, remaining - amount, delivered + amount, refunded, stolen,
                    statusFor(remaining - amount, delivered + amount, refunded, stolen), caravanEntityId,
                    revision + 1, tick);
        }

        public TradeCaravanPurseRecord refund(long amount, long tick) {
            if (amount < 0 || amount > remaining) throw new IllegalArgumentException("invalid refund amount");
            return new TradeCaravanPurseRecord(shipmentId, sourceSettlementId, destinationSettlementId,
                    initialAmount, remaining - amount, delivered, refunded + amount, stolen,
                    statusFor(remaining - amount, delivered, refunded + amount, stolen), caravanEntityId,
                    revision + 1, tick);
        }

        public TradeCaravanPurseRecord steal(long amount, long tick) {
            if (amount < 0 || amount > remaining) throw new IllegalArgumentException("invalid theft amount");
            return new TradeCaravanPurseRecord(shipmentId, sourceSettlementId, destinationSettlementId,
                    initialAmount, remaining - amount, delivered, refunded, stolen + amount,
                    statusFor(remaining - amount, delivered, refunded, stolen + amount), caravanEntityId,
                    revision + 1, tick);
        }

        public static PurseStatus statusFor(long remaining, long delivered, long refunded, long stolen) {
            if (remaining > 0) return PurseStatus.HELD;
            if (delivered > 0) return PurseStatus.SETTLED;
            if (refunded > 0) return PurseStatus.REFUNDED;
            if (stolen > 0) return PurseStatus.STOLEN;
            return PurseStatus.SETTLED;
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("shipmentId", shipmentId);
            tag.putUUID("sourceSettlementId", sourceSettlementId);
            tag.putUUID("destinationSettlementId", destinationSettlementId);
            tag.putLong("initialAmount", initialAmount);
            tag.putLong("remaining", remaining);
            tag.putLong("delivered", delivered);
            tag.putLong("refunded", refunded);
            tag.putLong("stolen", stolen);
            tag.putString("status", status.name());
            if (caravanEntityId != null) tag.putUUID("caravanEntityId", caravanEntityId);
            tag.putInt("revision", revision);
            tag.putLong("updatedTick", updatedTick);
            return tag;
        }

        public static TradeCaravanPurseRecord fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null) throw new SettlementDataException("caravan purse record is missing");
            try {
                return new TradeCaravanPurseRecord(
                        requireUuid(tag, "shipmentId"),
                        requireUuid(tag, "sourceSettlementId"),
                        requireUuid(tag, "destinationSettlementId"),
                        tag.getLong("initialAmount"),
                        tag.getLong("remaining"),
                        tag.getLong("delivered"),
                        tag.getLong("refunded"),
                        tag.getLong("stolen"),
                        PurseStatus.valueOf(tag.getString("status")),
                        tag.hasUUID("caravanEntityId") ? tag.getUUID("caravanEntityId") : null,
                        tag.getInt("revision"),
                        tag.getLong("updatedTick"));
            } catch (SettlementDataException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new SettlementDataException("malformed caravan purse: " + e.getMessage(), e);
            }
        }
    }

    public record TradeIncidentRecord(
            UUID id,
            UUID shipmentId,
            IncidentType type,
            UUID attackerEntityId,
            UUID attackerNpcId,
            String attackerFaction,
            List<ItemStack> cargo,
            long money,
            String message,
            long tick) {

        public TradeIncidentRecord {
            Objects.requireNonNull(id, "incident id");
            Objects.requireNonNull(shipmentId, "shipment id");
            type = type == null ? IncidentType.ROBBERY : type;
            attackerFaction = attackerFaction == null ? "" : attackerFaction;
            cargo = copyStacks(cargo, "incidentCargo");
            if (money < 0L) throw new IllegalArgumentException("incident money must not be negative");
            message = message == null ? "" : (message.length() > 256 ? message.substring(0, 256) : message);
            tick = Math.max(0L, tick);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putUUID("shipmentId", shipmentId);
            tag.putString("type", type.name());
            if (attackerEntityId != null) tag.putUUID("attackerEntityId", attackerEntityId);
            if (attackerNpcId != null) tag.putUUID("attackerNpcId", attackerNpcId);
            tag.putString("attackerFaction", attackerFaction);
            tag.put("cargo", stacksTag(cargo));
            tag.putLong("money", money);
            tag.putString("message", message);
            tag.putLong("tick", tick);
            return tag;
        }

        public static TradeIncidentRecord fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null) throw new SettlementDataException("trade incident is missing");
            try {
                return new TradeIncidentRecord(
                        requireUuid(tag, "id"),
                        requireUuid(tag, "shipmentId"),
                        IncidentType.valueOf(tag.getString("type")),
                        tag.hasUUID("attackerEntityId") ? tag.getUUID("attackerEntityId") : null,
                        tag.hasUUID("attackerNpcId") ? tag.getUUID("attackerNpcId") : null,
                        tag.getString("attackerFaction"),
                        ArmoryRecords.stacksFromTag(tag.get("cargo")),
                        tag.getLong("money"),
                        tag.getString("message"),
                        tag.getLong("tick"));
            } catch (SettlementDataException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new SettlementDataException("malformed trade incident: " + e.getMessage(), e);
            }
        }
    }

    public static String stackKey(ItemStack stack) {
        return stack.getItem().toString() + "|" + stack.getComponentsPatch();
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("missing UUID field: " + key);
        }
        return tag.getUUID(key);
    }
}
