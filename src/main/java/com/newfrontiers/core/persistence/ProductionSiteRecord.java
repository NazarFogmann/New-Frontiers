// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.ContentIds;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable Generation 2.9 production site record (schema 20).
 *
 * <p>All simulation state for an external production facility lives here so daily processing never
 * needs a loaded chunk. Every field is validated in the compact constructor and again on load;
 * malformed persisted records are quarantined by {@link NewFrontiersWorldData}.</p>
 */
public record ProductionSiteRecord(
        UUID id,
        ResourceLocation typeId,
        String dimension,
        BlockPos position,
        ResourceLocation buildingId,
        int rotation,
        String factionId,
        UUID ownerSettlementId,
        String cultureId,
        Status status,
        int siteRevision,
        int ownershipRevision,
        String lastTransferRecord,
        List<UUID> workerNpcIds,
        int dormitoryCapacity,
        int workplaceJobs,
        long storageCapacity,
        Map<ItemResource, Long> inventory,
        long copperRemainder,
        long depositRemaining,
        long depositCapacity,
        long lastProcessedDay,
        long lastTransferDay,
        long pendingTransferDay,
        long productionRemainder,
        long receiptsCompactedThroughDay,
        long createdTick,
        long updatedTick,
        String message) {

    public static final int MAX_WORKERS = 64;
    public static final int MAX_TEXT_LENGTH = 256;
    public static final int MAX_CAPACITY = 16;
    public static final long MAX_STORAGE_CAPACITY = 1_000_000L;
    public static final long MAX_DEPOSIT = 1_000_000L;
    public static final long MAX_COPPER_REMAINDER = 4L;
    public static final long MAX_PRODUCTION_REMAINDER = 1_000_000L;

    public enum Status {
        ACTIVE,
        INACTIVE,
        PENDING_REASSIGNMENT,
        QUARANTINED,
        DAMAGED,
        LEGACY_DISABLED
    }

    /** Backwards-compatible schema-19 constructor (zero multiplier remainder, no receipt watermark). */
    public ProductionSiteRecord(UUID id, ResourceLocation typeId, String dimension, BlockPos position,
            ResourceLocation buildingId, int rotation, String factionId, UUID ownerSettlementId,
            String cultureId, Status status, int siteRevision, int ownershipRevision,
            String lastTransferRecord, List<UUID> workerNpcIds, int dormitoryCapacity,
            int workplaceJobs, long storageCapacity, Map<ItemResource, Long> inventory,
            long copperRemainder, long depositRemaining, long depositCapacity, long lastProcessedDay,
            long lastTransferDay, long pendingTransferDay, long createdTick, long updatedTick,
            String message) {
        this(id, typeId, dimension, position, buildingId, rotation, factionId, ownerSettlementId,
                cultureId, status, siteRevision, ownershipRevision, lastTransferRecord, workerNpcIds,
                dormitoryCapacity, workplaceJobs, storageCapacity, inventory, copperRemainder,
                depositRemaining, depositCapacity, lastProcessedDay, lastTransferDay, pendingTransferDay,
                0L, -1L, createdTick, updatedTick, message);
    }

    private static final Comparator<ItemResource> RESOURCE_ORDER = Comparator
            .comparing((ItemResource resource) -> resource.itemId().toString())
            .thenComparing(resource -> resource.toTag().toString());

    public ProductionSiteRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(typeId, "typeId");
        if (dimension == null) {
            throw new IllegalArgumentException("dimension must not be null");
        }
        ResourceLocation dimensionLocation = ResourceLocation.tryParse(dimension.trim());
        if (dimensionLocation == null) {
            throw new IllegalArgumentException("invalid dimension id: '" + dimension + "'");
        }
        dimension = dimensionLocation.toString();
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(buildingId, "buildingId");
        if (rotation < 0 || rotation > 3) {
            throw new IllegalArgumentException("rotation must be 0..3");
        }
        factionId = ContentIds.normalize(factionId);
        cultureId = ContentIds.normalize(cultureId);
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
        if ((status == Status.ACTIVE || status == Status.INACTIVE) && ownerSettlementId == null) {
            throw new IllegalArgumentException("active/inactive site requires an owner settlement");
        }
        if (siteRevision < 1 || ownershipRevision < 1) {
            throw new IllegalArgumentException("site and ownership revisions must be positive");
        }
        lastTransferRecord = boundedText(lastTransferRecord, MAX_TEXT_LENGTH, "lastTransferRecord");
        workerNpcIds = validateWorkers(workerNpcIds);
        if (dormitoryCapacity < 0 || dormitoryCapacity > MAX_CAPACITY
                || workplaceJobs < 0 || workplaceJobs > MAX_CAPACITY) {
            throw new IllegalArgumentException("dormitory/workplace capacity must be 0.." + MAX_CAPACITY);
        }
        if (storageCapacity <= 0L || storageCapacity > MAX_STORAGE_CAPACITY) {
            throw new IllegalArgumentException("storage capacity must be 1.." + MAX_STORAGE_CAPACITY);
        }
        inventory = validateInventory(inventory, storageCapacity);
        if (copperRemainder < 0L || copperRemainder > MAX_COPPER_REMAINDER) {
            throw new IllegalArgumentException("copper remainder must be 0.." + MAX_COPPER_REMAINDER);
        }
        if (depositCapacity < 0L || depositCapacity > MAX_DEPOSIT) {
            throw new IllegalArgumentException("deposit capacity must be 0.." + MAX_DEPOSIT);
        }
        if (depositRemaining < 0L || depositRemaining > depositCapacity) {
            throw new IllegalArgumentException("deposit remaining must be within deposit capacity");
        }
        if (lastProcessedDay < -1L || lastTransferDay < -1L || pendingTransferDay < -1L) {
            throw new IllegalArgumentException("day fields must be >= -1");
        }
        if (productionRemainder < 0L || productionRemainder > MAX_PRODUCTION_REMAINDER) {
            throw new IllegalArgumentException("production remainder must be 0.." + MAX_PRODUCTION_REMAINDER);
        }
        if (receiptsCompactedThroughDay < -1L
                || (lastProcessedDay < 0L && receiptsCompactedThroughDay != -1L)
                || (lastProcessedDay >= 0L && receiptsCompactedThroughDay > lastProcessedDay)) {
            throw new IllegalArgumentException("receipt compaction watermark is out of bounds");
        }
        if (createdTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        message = boundedText(message, MAX_TEXT_LENGTH, "message");
    }

    private static String boundedText(String value, int max, String label) {
        String text = value == null ? "" : value.trim();
        if (text.length() > max) {
            throw new IllegalArgumentException(label + " exceeds " + max + " characters");
        }
        return text;
    }

    private static List<UUID> validateWorkers(List<UUID> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        if (source.size() > MAX_WORKERS) {
            throw new IllegalArgumentException("worker roster exceeds " + MAX_WORKERS);
        }
        Set<UUID> unique = new HashSet<>();
        List<UUID> copy = new ArrayList<>(source.size());
        for (UUID worker : source) {
            if (worker == null) {
                throw new IllegalArgumentException("worker id must not be null");
            }
            if (!unique.add(worker)) {
                throw new IllegalArgumentException("duplicate worker id " + worker);
            }
            copy.add(worker);
        }
        copy.sort(Comparator.comparing(UUID::toString));
        return List.copyOf(copy);
    }

    private static Map<ItemResource, Long> validateInventory(Map<ItemResource, Long> source,
            long storageCapacity) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        List<Map.Entry<ItemResource, Long>> entries = new ArrayList<>(source.size());
        long total = 0L;
        for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("inventory entries must not be null");
            }
            if (entry.getValue() <= 0L) {
                throw new IllegalArgumentException("inventory amounts must be positive");
            }
            try {
                total = Math.addExact(total, entry.getValue());
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("inventory total overflow");
            }
            entries.add(entry);
        }
        if (total > storageCapacity) {
            throw new IllegalArgumentException("inventory total " + total
                    + " exceeds storage capacity " + storageCapacity);
        }
        entries.sort(Map.Entry.comparingByKey(RESOURCE_ORDER));
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : entries) {
            copy.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    public String dimensionId() {
        return dimension;
    }

    public long inventoryTotal() {
        long total = 0L;
        for (long amount : inventory.values()) {
            total += amount;
        }
        return total;
    }

    public int workerCount() {
        return workerNpcIds.size();
    }

    public ProductionSiteRecord withStatus(Status replacement) {
        return withStatus(replacement, message, updatedTick);
    }

    public ProductionSiteRecord withStatus(Status replacement, String newMessage, long newUpdatedTick) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, replacement, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                inventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, newUpdatedTick, newMessage);
    }

    public ProductionSiteRecord withSiteRevision(int replacement) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation, factionId,
                ownerSettlementId, cultureId, status, replacement, ownershipRevision, lastTransferRecord,
                workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity, inventory, copperRemainder,
                depositRemaining, depositCapacity, lastProcessedDay, lastTransferDay, pendingTransferDay,
                productionRemainder, receiptsCompactedThroughDay, createdTick, updatedTick, message);
    }

    public ProductionSiteRecord withOwnership(String newFactionId, UUID newOwnerSettlementId,
            Status newStatus, int newOwnershipRevision, long newUpdatedTick, String newMessage) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                newFactionId, newOwnerSettlementId, cultureId, newStatus, siteRevision,
                newOwnershipRevision, lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs,
                storageCapacity, inventory, copperRemainder, depositRemaining, depositCapacity,
                lastProcessedDay, lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, newUpdatedTick,
                newMessage);
    }

    public ProductionSiteRecord withWorkerNpcIds(List<UUID> workers) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workers, dormitoryCapacity, workplaceJobs, storageCapacity,
                inventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, updatedTick, message);
    }

    public ProductionSiteRecord withWorkers(List<UUID> workers) {
        return withWorkerNpcIds(workers);
    }

    public ProductionSiteRecord withInventory(Map<ItemResource, Long> replacement) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                replacement, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, updatedTick, message);
    }

    public ProductionSiteRecord withProductionDay(long day, Map<ItemResource, Long> replacement,
            long newCopperRemainder, long newDepositRemaining, long newUpdatedTick, String newMessage) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                replacement, newCopperRemainder, newDepositRemaining, depositCapacity, day,
                lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, newUpdatedTick, newMessage);
    }

    public ProductionSiteRecord withProductionDay(long day, Map<ItemResource, Long> replacement,
            long newCopperRemainder, long newDepositRemaining, long newProductionRemainder,
            long newUpdatedTick, String newMessage) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                replacement, newCopperRemainder, newDepositRemaining, depositCapacity, day,
                lastTransferDay, pendingTransferDay, newProductionRemainder, receiptsCompactedThroughDay,
                createdTick, newUpdatedTick, newMessage);
    }

    public ProductionSiteRecord withCompactedThrough(long day) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                inventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                lastTransferDay, pendingTransferDay, productionRemainder, day, createdTick,
                updatedTick, message);
    }

    public ProductionSiteRecord withDelivered(Map<ItemResource, Long> remainingInventory, long day,
            String transferRecord, long newUpdatedTick, String newMessage) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                transferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                remainingInventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                day, -1L, productionRemainder, receiptsCompactedThroughDay, createdTick, newUpdatedTick, newMessage);
    }

    public ProductionSiteRecord withPendingTransfer(long day, String newMessage, long newUpdatedTick) {
        return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                lastTransferRecord, workerNpcIds, dormitoryCapacity, workplaceJobs, storageCapacity,
                inventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                lastTransferDay, day, productionRemainder, receiptsCompactedThroughDay, createdTick, newUpdatedTick, newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("typeId", typeId.toString());
        tag.putString("dimension", dimension);
        tag.putLong("position", position.asLong());
        tag.putString("buildingId", buildingId.toString());
        tag.putInt("rotation", rotation);
        tag.putString("factionId", factionId);
        if (ownerSettlementId != null) {
            tag.putUUID("ownerSettlementId", ownerSettlementId);
        }
        tag.putString("cultureId", cultureId);
        tag.putString("status", status.name());
        tag.putInt("siteRevision", siteRevision);
        tag.putInt("ownershipRevision", ownershipRevision);
        tag.putString("lastTransferRecord", lastTransferRecord);
        ListTag workers = new ListTag();
        for (UUID worker : workerNpcIds) {
            CompoundTag workerTag = new CompoundTag();
            workerTag.putUUID("id", worker);
            workers.add(workerTag);
        }
        tag.put("workerNpcIds", workers);
        tag.putInt("dormitoryCapacity", dormitoryCapacity);
        tag.putInt("workplaceJobs", workplaceJobs);
        tag.putLong("storageCapacity", storageCapacity);
        ListTag stock = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : inventory.entrySet()) {
            CompoundTag entryTag = new CompoundTag();
            entryTag.put("resource", entry.getKey().toTag());
            entryTag.putLong("amount", entry.getValue());
            stock.add(entryTag);
        }
        tag.put("inventory", stock);
        tag.putLong("copperRemainder", copperRemainder);
        tag.putLong("depositRemaining", depositRemaining);
        tag.putLong("depositCapacity", depositCapacity);
        tag.putLong("lastProcessedDay", lastProcessedDay);
        tag.putLong("lastTransferDay", lastTransferDay);
        tag.putLong("pendingTransferDay", pendingTransferDay);
        tag.putLong("productionRemainder", productionRemainder);
        tag.putLong("receiptsCompactedThroughDay", receiptsCompactedThroughDay);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static ProductionSiteRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("production site record is missing");
        }
        try {
            UUID id = requireUuid(tag, "id");
            ResourceLocation typeId = requireResource(tag, "typeId");
            String dimension = requireString(tag, "dimension");
            BlockPos position = BlockPos.of(requireLong(tag, "position"));
            ResourceLocation buildingId = requireResource(tag, "buildingId");
            int rotation = requireInt(tag, "rotation");
            String factionId = requireString(tag, "factionId");
            UUID ownerSettlementId = null;
            if (tag.contains("ownerSettlementId")) {
                if (!tag.contains("ownerSettlementId", Tag.TAG_INT_ARRAY)) {
                    throw new SettlementDataException("ownerSettlementId has the wrong type");
                }
                ownerSettlementId = tag.getUUID("ownerSettlementId");
            }
            String cultureId = requireString(tag, "cultureId");
            Status status;
            try {
                status = Status.valueOf(requireString(tag, "status").trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new SettlementDataException("unknown production status");
            }
            int siteRevision = requireInt(tag, "siteRevision");
            int ownershipRevision = requireInt(tag, "ownershipRevision");
            String lastTransferRecord = requireString(tag, "lastTransferRecord");
            List<UUID> workers = readWorkers(tag);
            int dormitoryCapacity = requireInt(tag, "dormitoryCapacity");
            int workplaceJobs = requireInt(tag, "workplaceJobs");
            long storageCapacity = requireLong(tag, "storageCapacity");
            Map<ItemResource, Long> inventory = readInventory(tag);
            long copperRemainder = requireLong(tag, "copperRemainder");
            long depositRemaining = requireLong(tag, "depositRemaining");
            long depositCapacity = requireLong(tag, "depositCapacity");
            long lastProcessedDay = requireLong(tag, "lastProcessedDay");
            long lastTransferDay = requireLong(tag, "lastTransferDay");
            long pendingTransferDay = requireLong(tag, "pendingTransferDay");
            long productionRemainder = 0L;
            if (tag.contains("productionRemainder")) {
                productionRemainder = requireLong(tag, "productionRemainder");
            }
            long receiptsCompactedThroughDay = -1L;
            if (tag.contains("receiptsCompactedThroughDay")) {
                receiptsCompactedThroughDay = requireLong(tag, "receiptsCompactedThroughDay");
            }
            long createdTick = requireLong(tag, "createdTick");
            long updatedTick = requireLong(tag, "updatedTick");
            String message = requireString(tag, "message");
            return new ProductionSiteRecord(id, typeId, dimension, position, buildingId, rotation,
                    factionId, ownerSettlementId, cultureId, status, siteRevision, ownershipRevision,
                    lastTransferRecord, workers, dormitoryCapacity, workplaceJobs, storageCapacity,
                    inventory, copperRemainder, depositRemaining, depositCapacity, lastProcessedDay,
                    lastTransferDay, pendingTransferDay, productionRemainder, receiptsCompactedThroughDay, createdTick, updatedTick, message);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed production site record: " + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("missing or invalid uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("missing uuid value: " + key);
        }
        return value;
    }

    private static String requireString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            throw new SettlementDataException("missing or invalid string field: " + key);
        }
        return tag.getString(key);
    }

    private static long requireLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) {
            throw new SettlementDataException("missing or invalid long field: " + key);
        }
        return tag.getLong(key);
    }

    private static int requireInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) {
            throw new SettlementDataException("missing or invalid int field: " + key);
        }
        return tag.getInt(key);
    }

    private static ResourceLocation requireResource(CompoundTag tag, String key)
            throws SettlementDataException {
        String value = requireString(tag, key);
        ResourceLocation id = ResourceLocation.tryParse(value);
        if (id == null) {
            throw new SettlementDataException("invalid resource location in " + key + ": '" + value + "'");
        }
        return id;
    }

    private static List<UUID> readWorkers(CompoundTag tag) throws SettlementDataException {
        if (!(tag.get("workerNpcIds") instanceof ListTag list)) {
            throw new SettlementDataException("workerNpcIds list is missing or has the wrong type");
        }
        List<UUID> workers = new ArrayList<>();
        for (int index = 0; index < list.size(); index++) {
            if (!(list.get(index) instanceof CompoundTag workerTag)
                    || !workerTag.contains("id", Tag.TAG_INT_ARRAY)) {
                throw new SettlementDataException("malformed worker entry");
            }
            UUID worker = workerTag.getUUID("id");
            if (worker == null) {
                throw new SettlementDataException("missing worker uuid");
            }
            workers.add(worker);
        }
        return workers;
    }

    private static Map<ItemResource, Long> readInventory(CompoundTag tag) throws SettlementDataException {
        if (!(tag.get("inventory") instanceof ListTag list)) {
            throw new SettlementDataException("inventory list is missing or has the wrong type");
        }
        Map<ItemResource, Long> inventory = new LinkedHashMap<>();
        for (int index = 0; index < list.size(); index++) {
            if (!(list.get(index) instanceof CompoundTag entryTag)) {
                throw new SettlementDataException("malformed inventory entry");
            }
            if (!(entryTag.get("resource") instanceof CompoundTag resourceTag)
                    || !entryTag.contains("amount", Tag.TAG_LONG)) {
                throw new SettlementDataException("malformed inventory entry fields");
            }
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(resourceTag);
            } catch (EconomyDataException e) {
                throw new SettlementDataException("malformed inventory resource: " + e.getMessage(), e);
            }
            if (inventory.putIfAbsent(resource, entryTag.getLong("amount")) != null) {
                throw new SettlementDataException("duplicate inventory resource " + resource);
            }
        }
        return inventory;
    }
}
