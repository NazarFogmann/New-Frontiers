// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Persistent Generation 2.6 armory, equipment, purse, loot and recovery records. */
public final class ArmoryRecords {
    private ArmoryRecords() {
    }

    public static CompoundTag putStack(CompoundTag owner, String key, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return owner;
        Tag saved = stack.save(RegistryAccess.EMPTY);
        if (saved instanceof CompoundTag compound && !compound.isEmpty()) owner.put(key, compound);
        return owner;
    }

    public static ItemStack getStack(CompoundTag owner, String key) {
        if (owner == null || !owner.contains(key, Tag.TAG_COMPOUND)) return ItemStack.EMPTY;
        try {
            return ItemStack.parse(RegistryAccess.EMPTY, owner.getCompound(key)).orElse(ItemStack.EMPTY);
        } catch (RuntimeException e) {
            return ItemStack.EMPTY;
        }
    }

    public static ListTag stacksToTag(List<ItemStack> stacks) {
        ListTag list = new ListTag();
        if (stacks != null) {
            for (ItemStack stack : stacks) {
                if (stack == null || stack.isEmpty()) continue;
                CompoundTag entry = new CompoundTag();
                putStack(entry, "stack", stack);
                if (entry.contains("stack", Tag.TAG_COMPOUND)) list.add(entry);
            }
        }
        return list;
    }

    public static List<ItemStack> stacksFromTag(Tag tag) {
        List<ItemStack> result = new ArrayList<>();
        if (tag instanceof ListTag list) {
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                ItemStack stack = getStack(entry, "stack");
                if (!stack.isEmpty()) result.add(stack);
            }
        }
        return result;
    }

    public record PurseTxn(long amount, String reference, long balanceAfter, long tick) {
        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("amount", amount);
            tag.putString("reference", reference);
            tag.putLong("balanceAfter", balanceAfter);
            tag.putLong("tick", tick);
            return tag;
        }

        public static PurseTxn fromTag(CompoundTag tag) {
            return new PurseTxn(tag.getLong("amount"), tag.getString("reference"),
                    tag.getLong("balanceAfter"), tag.getLong("tick"));
        }
    }

    public record PurseRecord(UUID npcId, long balance, List<PurseTxn> transactions) {
        public static final int MAX_TRANSACTIONS = 32;

        public PurseRecord {
            Objects.requireNonNull(npcId, "npcId");
            if (balance < 0L) throw new IllegalArgumentException("purse balance must not be negative");
            List<PurseTxn> copy = new ArrayList<>();
            if (transactions != null) {
                for (PurseTxn txn : transactions) if (txn != null) copy.add(txn);
            }
            if (copy.size() > MAX_TRANSACTIONS) copy = new ArrayList<>(copy.subList(copy.size() - MAX_TRANSACTIONS, copy.size()));
            transactions = List.copyOf(copy);
        }

        public static PurseRecord empty(UUID npcId) {
            return new PurseRecord(npcId, 0L, List.of());
        }

        public boolean hasReference(String reference) {
            for (PurseTxn txn : transactions) if (txn.reference().equals(reference)) return true;
            return false;
        }

        public PurseRecord withTxn(long amount, String reference, long tick) {
            long next;
            try {
                next = Math.addExact(balance, amount);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("purse balance overflow", e);
            }
            if (next < 0L) throw new IllegalArgumentException("insufficient NPC purse balance");
            List<PurseTxn> list = new ArrayList<>(transactions);
            list.add(new PurseTxn(amount, reference, next, tick));
            return new PurseRecord(npcId, next, list);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("npcId", npcId);
            tag.putLong("balance", balance);
            ListTag list = new ListTag();
            for (PurseTxn txn : transactions) list.add(txn.toTag());
            tag.put("transactions", list);
            return tag;
        }

        public static PurseRecord fromTag(CompoundTag tag) {
            UUID id = tag.getUUID("npcId");
            long balance = tag.getLong("balance");
            List<PurseTxn> list = new ArrayList<>();
            if (tag.contains("transactions", Tag.TAG_LIST)) {
                ListTag entries = tag.getList("transactions", Tag.TAG_COMPOUND);
                for (int i = 0; i < entries.size(); i++) list.add(PurseTxn.fromTag(entries.getCompound(i)));
            }
            if (!list.isEmpty() && list.get(list.size() - 1).balanceAfter() != balance) {
                throw new IllegalArgumentException("purse journal does not end at balance");
            }
            return new PurseRecord(id, balance, list);
        }
    }

    public record ProcurementRecord(UUID id, UUID settlementId, ResourceLocation itemId, int quantity,
                                    long unitPrice, long totalCost, BlockPos destinationPos, boolean debited,
                                    Status status, long createdTick, long updatedTick, String message) {
        public enum Status { PENDING, COMPLETED, FAILED, REFUNDED }

        public ProcurementRecord {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(destinationPos, "destinationPos");
            Objects.requireNonNull(status, "status");
            if (quantity <= 0 || quantity > 4096 || unitPrice <= 0L) {
                throw new IllegalArgumentException("invalid procurement quantity/price");
            }
            long expected;
            try {
                expected = Math.multiplyExact(unitPrice, (long) quantity);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("procurement total overflow", e);
            }
            if (totalCost != expected) throw new IllegalArgumentException("procurement total mismatch");
            message = message == null ? "" : message;
            createdTick = Math.max(0L, createdTick);
            updatedTick = Math.max(createdTick, updatedTick);
        }

        public ProcurementRecord withState(boolean nowDebited, Status next, long tick, String note) {
            return new ProcurementRecord(id, settlementId, itemId, quantity, unitPrice, totalCost,
                    destinationPos, nowDebited, next, createdTick, tick, note);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putUUID("settlementId", settlementId);
            tag.putString("itemId", itemId.toString());
            tag.putInt("quantity", quantity);
            tag.putLong("unitPrice", unitPrice);
            tag.putLong("totalCost", totalCost);
            tag.putLong("destinationPos", destinationPos.asLong());
            tag.putBoolean("debited", debited);
            tag.putString("status", status.name());
            tag.putLong("createdTick", createdTick);
            tag.putLong("updatedTick", updatedTick);
            tag.putString("message", message);
            return tag;
        }

        public static ProcurementRecord fromTag(CompoundTag tag) {
            ResourceLocation item = ResourceLocation.tryParse(tag.getString("itemId"));
            if (item == null) throw new IllegalArgumentException("invalid procurement item id");
            return new ProcurementRecord(tag.getUUID("id"), tag.getUUID("settlementId"), item,
                    tag.getInt("quantity"), tag.getLong("unitPrice"), tag.getLong("totalCost"),
                    BlockPos.of(tag.getLong("destinationPos")), tag.getBoolean("debited"),
                    Status.valueOf(tag.getString("status")), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        }
    }

    public record LoadoutRecord(UUID npcId, UUID settlementId, String factionId, String role,
                                ItemStack weapon, List<ItemStack> carried, UUID issueTxId,
                                String status, long updatedTick, String message) {
        public static final String STATUS_ISSUED = "ISSUED";
        public static final String STATUS_RECOVERED = "RECOVERED";
        public static final String STATUS_PENDING_DISCREPANCY = "PENDING_DISCREPANCY";

        public LoadoutRecord {
            Objects.requireNonNull(npcId, "npcId");
            Objects.requireNonNull(settlementId, "settlementId");
            factionId = factionId == null ? "" : factionId;
            role = NpcRole.parse(role).name();
            weapon = weapon == null ? ItemStack.EMPTY : weapon.copy();
            List<ItemStack> copy = new ArrayList<>();
            if (carried != null) for (ItemStack stack : carried) if (stack != null && !stack.isEmpty()) copy.add(stack.copy());
            carried = List.copyOf(copy);
            status = status == null ? STATUS_ISSUED : status;
            message = message == null ? "" : message;
        }

        public LoadoutRecord withStacks(ItemStack nextWeapon, List<ItemStack> nextCarried, long tick, String note) {
            return new LoadoutRecord(npcId, settlementId, factionId, role, nextWeapon, nextCarried,
                    issueTxId, status, tick, note);
        }

        public LoadoutRecord withStatus(String nextStatus, long tick, String note) {
            return new LoadoutRecord(npcId, settlementId, factionId, role, weapon, carried, issueTxId,
                    nextStatus, tick, note);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("npcId", npcId);
            tag.putUUID("settlementId", settlementId);
            tag.putString("factionId", factionId);
            tag.putString("role", role);
            putStack(tag, "weapon", weapon);
            tag.put("carried", stacksToTag(carried));
            if (issueTxId != null) tag.putUUID("issueTxId", issueTxId);
            tag.putString("status", status);
            tag.putLong("updatedTick", updatedTick);
            tag.putString("message", message);
            return tag;
        }

        public static LoadoutRecord fromTag(CompoundTag tag) {
            UUID tx = tag.hasUUID("issueTxId") ? tag.getUUID("issueTxId") : null;
            return new LoadoutRecord(tag.getUUID("npcId"), tag.getUUID("settlementId"),
                    tag.getString("factionId"), tag.getString("role"), getStack(tag, "weapon"),
                    stacksFromTag(tag.get("carried")), tx, tag.getString("status"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        }
    }

    public record MoneyLootRecord(UUID id, UUID npcId, ResourceKey<Level> dimension, BlockPos pos,
                                  long amount, long seed, Status status, UUID pickedBy,
                                  long createdTick, long updatedTick) {
        public enum Status { PENDING, PICKED_UP }

        public MoneyLootRecord {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(npcId, "npcId");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(status, "status");
            if (amount < 0L) throw new IllegalArgumentException("loot amount must not be negative");
            createdTick = Math.max(0L, createdTick);
            updatedTick = Math.max(createdTick, updatedTick);
        }

        public MoneyLootRecord pickedUp(UUID playerId, long tick) {
            return new MoneyLootRecord(id, npcId, dimension, pos, amount, seed, Status.PICKED_UP,
                    playerId, createdTick, tick);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putUUID("npcId", npcId);
            tag.putString("dimension", dimension.location().toString());
            tag.putLong("pos", pos.asLong());
            tag.putLong("amount", amount);
            tag.putLong("seed", seed);
            tag.putString("status", status.name());
            if (pickedBy != null) tag.putUUID("pickedBy", pickedBy);
            tag.putLong("createdTick", createdTick);
            tag.putLong("updatedTick", updatedTick);
            return tag;
        }

        public static MoneyLootRecord fromTag(CompoundTag tag) {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) throw new IllegalArgumentException("invalid loot dimension");
            UUID picked = tag.hasUUID("pickedBy") ? tag.getUUID("pickedBy") : null;
            return new MoneyLootRecord(tag.getUUID("id"), tag.getUUID("npcId"),
                    ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(tag.getLong("pos")),
                    tag.getLong("amount"), tag.getLong("seed"), Status.valueOf(tag.getString("status")),
                    picked, tag.getLong("createdTick"), tag.getLong("updatedTick"));
        }
    }

    public record DeathRecoveryRecord(UUID id, UUID npcId, UUID settlementId, String originalFaction,
                                      String controllingFaction, ResourceKey<Level> dimension, BlockPos deathPos,
                                      Stage stage, ItemStack pendingWeapon, UUID warehouseSettlementId,
                                      BlockPos warehousePos, List<ItemStack> ammoStacks,
                                      boolean ammoReleased, UUID moneyLootId, long createdTick,
                                      long updatedTick, String message) {
        public enum Stage {
            DEATH_DETECTED, LOOT_CAPTURED, WEAPON_RECOVERY_PREPARED,
            WEAPON_STORED_OR_ESCROWED, AMMUNITION_RELEASED, MONEY_LOOTED, COMPLETED
        }

        public DeathRecoveryRecord {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(npcId, "npcId");
            Objects.requireNonNull(settlementId, "settlementId");
            originalFaction = originalFaction == null ? "" : originalFaction;
            controllingFaction = controllingFaction == null ? "" : controllingFaction;
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(deathPos, "deathPos");
            Objects.requireNonNull(stage, "stage");
            pendingWeapon = pendingWeapon == null ? ItemStack.EMPTY : pendingWeapon.copy();
            List<ItemStack> copy = new ArrayList<>();
            if (ammoStacks != null) for (ItemStack stack : ammoStacks) if (stack != null && !stack.isEmpty()) copy.add(stack.copy());
            ammoStacks = List.copyOf(copy);
            message = message == null ? "" : message;
            createdTick = Math.max(0L, createdTick);
            updatedTick = Math.max(createdTick, updatedTick);
        }

        public DeathRecoveryRecord withStage(Stage next, long tick, String note) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, next, pendingWeapon, warehouseSettlementId, warehousePos,
                    ammoStacks, ammoReleased, moneyLootId, createdTick, tick, note);
        }

        public DeathRecoveryRecord withWeaponStored(UUID settlement, BlockPos pos, long tick) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, Stage.WEAPON_STORED_OR_ESCROWED, ItemStack.EMPTY,
                    settlement, pos, ammoStacks, ammoReleased, moneyLootId, createdTick, tick,
                    "weapon delivered to faction warehouse");
        }

        public DeathRecoveryRecord withPendingWeapon(ItemStack nextPending, long tick, String note) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, stage,
                    nextPending == null ? ItemStack.EMPTY : nextPending.copy(),
                    warehouseSettlementId, warehousePos, ammoStacks, ammoReleased, moneyLootId,
                    createdTick, tick, note == null ? message : note);
        }

        public DeathRecoveryRecord withWarehouseTarget(UUID settlement, BlockPos pos, long tick, String note) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, Stage.WEAPON_RECOVERY_PREPARED, pendingWeapon,
                    settlement, pos, ammoStacks, ammoReleased, moneyLootId, createdTick, tick, note);
        }

        public DeathRecoveryRecord withWeaponStoredAt(ItemStack nextPending, UUID settlement, BlockPos pos,
                long tick, String note) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, Stage.WEAPON_STORED_OR_ESCROWED,
                    nextPending == null ? ItemStack.EMPTY : nextPending.copy(),
                    settlement, pos, ammoStacks, ammoReleased, moneyLootId, createdTick, tick, note);
        }

        public DeathRecoveryRecord withAmmoReleased(long tick) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, Stage.AMMUNITION_RELEASED, pendingWeapon, warehouseSettlementId,
                    warehousePos, ammoStacks, true, moneyLootId, createdTick, tick,
                    "remaining carried ammunition released as physical drop");
        }

        public DeathRecoveryRecord withMoneyLoot(UUID lootId, long tick) {
            return new DeathRecoveryRecord(id, npcId, settlementId, originalFaction, controllingFaction,
                    dimension, deathPos, Stage.MONEY_LOOTED, pendingWeapon, warehouseSettlementId,
                    warehousePos, ammoStacks, ammoReleased, lootId, createdTick, tick,
                    "personal purse loot recorded");
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("id", id);
            tag.putUUID("npcId", npcId);
            tag.putUUID("settlementId", settlementId);
            tag.putString("originalFaction", originalFaction);
            tag.putString("controllingFaction", controllingFaction);
            tag.putString("dimension", dimension.location().toString());
            tag.putLong("deathPos", deathPos.asLong());
            tag.putString("stage", stage.name());
            putStack(tag, "pendingWeapon", pendingWeapon);
            if (warehouseSettlementId != null) tag.putUUID("warehouseSettlementId", warehouseSettlementId);
            if (warehousePos != null) tag.putLong("warehousePos", warehousePos.asLong());
            tag.put("ammoStacks", stacksToTag(ammoStacks));
            tag.putBoolean("ammoReleased", ammoReleased);
            if (moneyLootId != null) tag.putUUID("moneyLootId", moneyLootId);
            tag.putLong("createdTick", createdTick);
            tag.putLong("updatedTick", updatedTick);
            tag.putString("message", message);
            return tag;
        }

        public static DeathRecoveryRecord fromTag(CompoundTag tag) {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) throw new IllegalArgumentException("invalid recovery dimension");
            UUID ws = tag.hasUUID("warehouseSettlementId") ? tag.getUUID("warehouseSettlementId") : null;
            BlockPos wp = tag.contains("warehousePos", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("warehousePos")) : null;
            UUID ml = tag.hasUUID("moneyLootId") ? tag.getUUID("moneyLootId") : null;
            return new DeathRecoveryRecord(tag.getUUID("id"), tag.getUUID("npcId"),
                    tag.getUUID("settlementId"), tag.getString("originalFaction"),
                    tag.getString("controllingFaction"), ResourceKey.create(Registries.DIMENSION, dim),
                    BlockPos.of(tag.getLong("deathPos")), Stage.valueOf(tag.getString("stage")),
                    getStack(tag, "pendingWeapon"), ws, wp, stacksFromTag(tag.get("ammoStacks")),
                    tag.getBoolean("ammoReleased"), ml, tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        }
    }
}
