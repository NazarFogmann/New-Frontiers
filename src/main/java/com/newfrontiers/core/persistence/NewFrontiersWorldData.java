package com.newfrontiers.core.persistence;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcDataException;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.politics.DiplomacyKey;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoritative world registry, stored as a single {@link SavedData} in the overworld.
 *
 * <p>Phase 3 schema 3 adds persistent diplomacy state on top of Phase 2 NPCs and economies. The schema is
 * application-owned. A newer schema is never parsed, downgraded or overwritten; the data object
 * becomes read-only and preserves the original NBT. Individual malformed records are quarantined.
 * Version 1 data is migrated by a real deterministic transform, not by changing the version
 * number.</p>
 */
public final class NewFrontiersWorldData extends SavedData {
    public static final String DATA_NAME = "newfrontiers_world";
    public static final int CURRENT_SCHEMA_VERSION = 3;

    private static final String TAG_SCHEMA_VERSION = "schemaVersion";
    private static final String TAG_SETTLEMENTS = "settlements";
    private static final String TAG_NPCS = "npcs";
    private static final String TAG_ECONOMIES = "economies";
    private static final String TAG_DIPLOMACY = "diplomacy";
    private static final String TAG_REJECTED = "rejected";
    private static final String TAG_REJECTED_RECORD = "record";
    private static final String TAG_REJECTED_REASON = "reason";

    /**
     * Application migrations keyed by the schema version they upgrade FROM. The migration is a pure
     * NBT transform and is applied before any schema-2 record is parsed.
     */
    private static final Map<Integer, UnaryOperator<CompoundTag>> MIGRATIONS = Map.of(
            1, NewFrontiersWorldData::migrateV1ToV2,
            2, NewFrontiersWorldData::migrateV2ToV3);

    private static final Logger LOGGER = LoggerFactory.getLogger(NewFrontiersWorldData.class);

    private final Map<UUID, SettlementRecord> settlements = new LinkedHashMap<>();
    private final Map<UUID, NpcRecord> npcs = new LinkedHashMap<>();
    private final Map<UUID, SettlementEconomy> economies = new LinkedHashMap<>();
    private final Map<DiplomacyKey, Integer> diplomacy = new LinkedHashMap<>();
    private final List<RejectedRecord> rejected = new ArrayList<>();

    private int schemaVersion = CURRENT_SCHEMA_VERSION;
    private boolean readOnly;
    private boolean migrated;
    private int migratedFromVersion;
    private String loadError = "";
    private CompoundTag preservedTag;
    private CompoundTag originalTag;

    private NewFrontiersWorldData() {
    }

    public static NewFrontiersWorldData empty() {
        return new NewFrontiersWorldData();
    }

    public static SavedData.Factory<NewFrontiersWorldData> factory() {
        return new SavedData.Factory<>(NewFrontiersWorldData::new, NewFrontiersWorldData::load);
    }

    /**
     * SavedData deserialiser. Never throws: an unreadable file becomes a read-only object that
     * preserves the original tag.
     */
    public static NewFrontiersWorldData load(CompoundTag tag, HolderLookup.Provider registries) {
        try {
            NewFrontiersWorldData data = new NewFrontiersWorldData();
            data.read(tag);
            return data;
        } catch (UnsupportedSchemaException e) {
            return readOnly(tag, e.getMessage(), null);
        } catch (SettlementDataException | NpcDataException | EconomyDataException e) {
            return readOnly(tag, e.getMessage(), e);
        } catch (RuntimeException e) {
            return readOnly(tag, "malformed world data: " + e.getMessage(), e);
        }
    }

    private void read(CompoundTag tag) throws SettlementDataException, NpcDataException, EconomyDataException {
        if (tag == null) {
            throw new SettlementDataException("world data tag is missing");
        }
        if (!tag.contains(TAG_SCHEMA_VERSION, Tag.TAG_INT)) {
            throw new SettlementDataException("missing or invalid schemaVersion");
        }

        int version = tag.getInt(TAG_SCHEMA_VERSION);
        if (version > CURRENT_SCHEMA_VERSION) {
            throw new UnsupportedSchemaException(
                    "unsupported future schema version " + version + " (supported: " + CURRENT_SCHEMA_VERSION + ")");
        }
        if (version < CURRENT_SCHEMA_VERSION) {
            originalTag = tag.copy();
            migratedFromVersion = version;
            tag = migrate(tag, version);
            migrated = true;
        }

        if (!(tag.get(TAG_SETTLEMENTS) instanceof ListTag settlementList)) {
            throw new SettlementDataException("settlements list is missing or has the wrong type");
        }
        for (int index = 0; index < settlementList.size(); index++) {
            CompoundTag recordTag = compoundAt(settlementList, index, "settlements");
            try {
                SettlementRecord record = SettlementRecord.fromTag(recordTag);
                if (settlements.containsKey(record.id())) {
                    rejected.add(new RejectedRecord(recordTag, "duplicate settlement id " + record.id()));
                    continue;
                }
                settlements.put(record.id(), record);
            } catch (SettlementDataException | RuntimeException e) {
                rejected.add(new RejectedRecord(recordTag, e.getMessage()));
            }
        }

        readNpcs(tag);
        readEconomies(tag);
        readDiplomacy(tag);
        boolean repaired = repairMissingEconomies();
        readRejected(tag.get(TAG_REJECTED));

        this.schemaVersion = CURRENT_SCHEMA_VERSION;
        this.readOnly = false;
        this.loadError = "";
        this.preservedTag = null;
        setDirty(migrated || repaired);
        LOGGER.info(
                "Loaded New Frontiers world data: schema {}, {} settlement(s), {} NPC(s), {} economies, "
                        + "{} quarantined record(s){}",
                schemaVersion,
                settlements.size(),
                npcs.size(),
                economies.size(),
                rejected.size(),
                migrated ? " (migrated from schema " + migratedFromVersion + ")" : "");
    }

    private static CompoundTag compoundAt(ListTag list, int index, String listName) throws SettlementDataException {
        if (!(list.get(index) instanceof CompoundTag compound)) {
            throw new SettlementDataException(listName + "[" + index + "] is not a compound");
        }
        return compound;
    }

    private void readNpcs(CompoundTag tag) throws SettlementDataException {
        if (!(tag.get(TAG_NPCS) instanceof ListTag npcList)) {
            throw new SettlementDataException("npcs list is missing or has the wrong type");
        }
        for (int index = 0; index < npcList.size(); index++) {
            if (!(npcList.get(index) instanceof CompoundTag recordTag)) {
                rejected.add(new RejectedRecord(new CompoundTag(), "npcs[" + index + "] is not a compound"));
                continue;
            }
            try {
                NpcRecord record = NpcRecord.fromTag(recordTag);
                if (!settlements.containsKey(record.settlementId())) {
                    rejected.add(new RejectedRecord(recordTag,
                            "NPC references unknown settlement " + record.settlementId()));
                    continue;
                }
                if (npcs.containsKey(record.id())) {
                    rejected.add(new RejectedRecord(recordTag, "duplicate NPC id " + record.id()));
                    continue;
                }
                npcs.put(record.id(), record);
            } catch (NpcDataException | RuntimeException e) {
                rejected.add(new RejectedRecord(recordTag, e.getMessage()));
            }
        }
    }

    private void readEconomies(CompoundTag tag) throws SettlementDataException {
        if (!(tag.get(TAG_ECONOMIES) instanceof ListTag economyList)) {
            throw new SettlementDataException("economies list is missing or has the wrong type");
        }
        for (int index = 0; index < economyList.size(); index++) {
            if (!(economyList.get(index) instanceof CompoundTag economyTag)) {
                rejected.add(new RejectedRecord(new CompoundTag(), "economies[" + index + "] is not a compound"));
                continue;
            }
            try {
                UUID expected = economyTag.contains("settlementId", Tag.TAG_INT_ARRAY)
                        ? economyTag.getUUID("settlementId")
                        : null;
                SettlementEconomy economy = SettlementEconomy.fromTag(economyTag, expected);
                if (!settlements.containsKey(economy.settlementId())) {
                    rejected.add(new RejectedRecord(economyTag,
                            "economy references unknown settlement " + economy.settlementId()));
                    continue;
                }
                if (economies.putIfAbsent(economy.settlementId(), economy) != null) {
                    rejected.add(new RejectedRecord(economyTag,
                            "duplicate economy for settlement " + economy.settlementId()));
                }
            } catch (EconomyDataException | RuntimeException e) {
                rejected.add(new RejectedRecord(economyTag, e.getMessage()));
            }
        }
    }

    private void readDiplomacy(CompoundTag tag) throws SettlementDataException {
        if (!(tag.get(TAG_DIPLOMACY) instanceof ListTag relations)) {
            throw new SettlementDataException("diplomacy list is missing or has the wrong type");
        }
        for (int index = 0; index < relations.size(); index++) {
            if (!(relations.get(index) instanceof CompoundTag relation)) {
                rejected.add(new RejectedRecord(new CompoundTag(), "diplomacy[" + index + "] is not a compound"));
                continue;
            }
            try {
                ResourceLocation a = ResourceLocation.tryParse(relation.getString("a"));
                ResourceLocation b = ResourceLocation.tryParse(relation.getString("b"));
                if (a == null || b == null) {
                    throw new SettlementDataException("invalid diplomacy bloc id");
                }
                int value = relation.getInt("value");
                if (value < -100 || value > 100) {
                    throw new SettlementDataException("diplomacy value outside -100..100");
                }
                DiplomacyKey key = DiplomacyKey.of(a, b);
                if (key.isSelfPair()) {
                    throw new SettlementDataException("self-pair diplomacy relation is not stored");
                }
                if (diplomacy.putIfAbsent(key, value) != null) {
                    rejected.add(new RejectedRecord(relation, "duplicate diplomacy pair " + key.display()));
                }
            } catch (RuntimeException | SettlementDataException e) {
                rejected.add(new RejectedRecord(relation, e.getMessage()));
            }
        }
    }

    private boolean repairMissingEconomies() {
        boolean repaired = false;
        for (UUID settlementId : settlements.keySet()) {
            if (!economies.containsKey(settlementId)) {
                economies.put(settlementId, SettlementEconomy.createDefault(settlementId));
                repaired = true;
                LOGGER.warn("Created missing default economy for settlement {}", settlementId);
            }
        }
        return repaired;
    }

    private static CompoundTag migrate(CompoundTag tag, int fromVersion) throws SettlementDataException {
        int version = fromVersion;
        CompoundTag migrated = tag;
        while (version < CURRENT_SCHEMA_VERSION) {
            UnaryOperator<CompoundTag> migration = MIGRATIONS.get(version);
            if (migration == null) {
                throw new SettlementDataException(
                        "no migration path from schema " + version + " to " + (version + 1));
            }
            migrated = migration.apply(migrated);
            version++;
        }
        migrated.putInt(TAG_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION);
        return migrated;
    }

    /** Real 1→2 migration: keep all Phase 1 data and add empty NPC/economy structures. */
    private static CompoundTag migrateV1ToV2(CompoundTag tag) {
        CompoundTag migrated = tag.copy();
        if (!migrated.contains(TAG_NPCS, Tag.TAG_LIST)) {
            migrated.put(TAG_NPCS, new ListTag());
        }
        if (!migrated.contains(TAG_ECONOMIES, Tag.TAG_LIST)) {
            ListTag economies = new ListTag();
            if (migrated.get(TAG_SETTLEMENTS) instanceof ListTag settlements) {
                for (int index = 0; index < settlements.size(); index++) {
                    if (settlements.get(index) instanceof CompoundTag settlement
                            && settlement.contains("id", Tag.TAG_INT_ARRAY)) {
                        try {
                            // Only create an economy for a settlement that is itself valid. Invalid
                            // settlements stay quarantined and must not gain derived records.
                            SettlementRecord.fromTag(settlement);
                            UUID id = settlement.getUUID("id");
                            if (id != null) {
                                economies.add(SettlementEconomy.createDefault(id).toTag());
                            }
                        } catch (SettlementDataException | RuntimeException ignored) {
                            // The settlement parser will quarantine it; no economy is derived.
                        }
                    }
                }
            }
            migrated.put(TAG_ECONOMIES, economies);
        }
        migrated.putInt(TAG_SCHEMA_VERSION, 2);
        return migrated;
    }

    /** Real 2→3 migration: preserve NPC/economy/stock state and add empty diplomacy state. */
    private static CompoundTag migrateV2ToV3(CompoundTag tag) {
        CompoundTag migrated = tag.copy();
        if (!migrated.contains(TAG_DIPLOMACY, Tag.TAG_LIST)) {
            migrated.put(TAG_DIPLOMACY, new ListTag());
        }
        migrated.putInt(TAG_SCHEMA_VERSION, 3);
        return migrated;
    }

    private void readRejected(Tag rejectedTag) {
        if (!(rejectedTag instanceof ListTag list)) {
            return;
        }
        for (int index = 0; index < list.size(); index++) {
            if (!(list.get(index) instanceof CompoundTag wrapper)) {
                continue;
            }
            CompoundTag record = wrapper.contains(TAG_REJECTED_RECORD, Tag.TAG_COMPOUND)
                    ? wrapper.getCompound(TAG_REJECTED_RECORD)
                    : wrapper.copy();
            String reason = wrapper.getString(TAG_REJECTED_REASON);
            if (reason.isBlank()) {
                reason = "record was already quarantined";
            }
            rejected.add(new RejectedRecord(record, reason));
        }
    }

    private static NewFrontiersWorldData readOnly(CompoundTag source, String reason, Throwable cause) {
        NewFrontiersWorldData data = new NewFrontiersWorldData();
        data.readOnly = true;
        data.loadError = reason == null || reason.isBlank() ? "unreadable world data" : reason;
        data.preservedTag = source == null ? new CompoundTag() : source.copy();
        data.originalTag = data.preservedTag.copy();
        data.schemaVersion = source != null && source.contains(TAG_SCHEMA_VERSION, Tag.TAG_INT)
                ? source.getInt(TAG_SCHEMA_VERSION)
                : -1;
        if (cause == null) {
            LOGGER.error("New Frontiers world data is read-only: {}", data.loadError);
        } else {
            LOGGER.error("New Frontiers world data is read-only: {}", data.loadError, cause);
        }
        return data;
    }

    /** Called when a migration backup cannot be written; subsequent saves are blocked. */
    public void blockWrites(String reason) {
        readOnly = true;
        loadError = reason == null || reason.isBlank() ? "writes blocked" : reason;
        preservedTag = originalTag == null ? new CompoundTag() : originalTag.copy();
        setDirty(false);
        LOGGER.error("New Frontiers world data writes blocked: {}", loadError);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (readOnly) {
            return preservedTag == null ? new CompoundTag() : preservedTag.copy();
        }

        CompoundTag root = new CompoundTag();
        root.putInt(TAG_SCHEMA_VERSION, schemaVersion);

        ListTag settlementList = new ListTag();
        for (SettlementRecord record : settlements.values()) {
            settlementList.add(record.toTag());
        }
        root.put(TAG_SETTLEMENTS, settlementList);

        ListTag npcList = new ListTag();
        for (NpcRecord record : npcs.values()) {
            npcList.add(record.toTag());
        }
        root.put(TAG_NPCS, npcList);

        ListTag economyList = new ListTag();
        for (SettlementEconomy economy : economies.values()) {
            economyList.add(economy.toTag());
        }
        root.put(TAG_ECONOMIES, economyList);

        ListTag diplomacyList = new ListTag();
        for (Map.Entry<DiplomacyKey, Integer> entry : diplomacy.entrySet()) {
            CompoundTag relation = new CompoundTag();
            relation.putString("a", entry.getKey().first().toString());
            relation.putString("b", entry.getKey().second().toString());
            relation.putInt("value", entry.getValue());
            diplomacyList.add(relation);
        }
        root.put(TAG_DIPLOMACY, diplomacyList);

        ListTag rejectedList = new ListTag();
        for (RejectedRecord rejectedRecord : rejected) {
            CompoundTag wrapper = new CompoundTag();
            wrapper.put(TAG_REJECTED_RECORD, rejectedRecord.tag());
            wrapper.putString(TAG_REJECTED_REASON, rejectedRecord.reason());
            rejectedList.add(wrapper);
        }
        root.put(TAG_REJECTED, rejectedList);
        return root;
    }

    @Override
    public void setDirty(boolean dirty) {
        if (dirty && readOnly) {
            return;
        }
        super.setDirty(dirty);
    }

    public void markDirty() {
        setDirty(true);
    }

    public void add(SettlementRecord record) throws SettlementDataException {
        ensureWritable();
        Objects.requireNonNull(record, "record");
        if (settlements.containsKey(record.id())) {
            throw new SettlementDataException("settlement already exists: " + record.id());
        }
        settlements.put(record.id(), record);
        economies.putIfAbsent(record.id(), SettlementEconomy.createDefault(record.id()));
        markDirty();
    }

    public void update(SettlementRecord record) throws SettlementDataException {
        ensureWritable();
        Objects.requireNonNull(record, "record");
        if (!settlements.containsKey(record.id())) {
            throw new SettlementDataException("settlement does not exist: " + record.id());
        }
        settlements.put(record.id(), record);
        markDirty();
    }

    public Optional<Integer> storedRelation(DiplomacyKey key) {
        return key == null ? Optional.empty() : Optional.ofNullable(diplomacy.get(key));
    }

    public Map<DiplomacyKey, Integer> diplomacyRelations() {
        return Map.copyOf(diplomacy);
    }

    public void setRelation(DiplomacyKey key, int value) throws SettlementDataException {
        ensureWritable();
        if (key == null || key.isSelfPair()) {
            throw new SettlementDataException("invalid diplomacy pair");
        }
        if (value < -100 || value > 100) {
            throw new SettlementDataException("diplomacy value must be in [-100, 100]");
        }
        diplomacy.put(key, value);
        markDirty();
    }

    public Optional<SettlementRecord> remove(UUID id) throws SettlementDataException {
        ensureWritable();
        if (id == null) {
            return Optional.empty();
        }
        SettlementRecord removed = settlements.remove(id);
        if (removed != null) {
            npcs.values().removeIf(npc -> npc.settlementId().equals(id));
            economies.remove(id);
            markDirty();
        }
        return Optional.ofNullable(removed);
    }

    public void addNpc(NpcRecord record) throws SettlementDataException {
        ensureWritable();
        Objects.requireNonNull(record, "record");
        if (!settlements.containsKey(record.settlementId())) {
            throw new SettlementDataException("NPC references unknown settlement " + record.settlementId());
        }
        if (npcs.containsKey(record.id())) {
            throw new SettlementDataException("NPC already exists: " + record.id());
        }
        npcs.put(record.id(), record);
        markDirty();
    }

    public void updateNpc(NpcRecord record) throws SettlementDataException {
        ensureWritable();
        Objects.requireNonNull(record, "record");
        if (!npcs.containsKey(record.id())) {
            throw new SettlementDataException("NPC does not exist: " + record.id());
        }
        npcs.put(record.id(), record);
        markDirty();
    }

    public Optional<NpcRecord> removeNpc(UUID id) throws SettlementDataException {
        ensureWritable();
        if (id == null) {
            return Optional.empty();
        }
        NpcRecord removed = npcs.remove(id);
        if (removed != null) {
            markDirty();
        }
        return Optional.ofNullable(removed);
    }

    public List<NpcRecord> npcs() {
        return List.copyOf(npcs.values());
    }

    public List<NpcRecord> npcsForSettlement(UUID settlementId) {
        return npcs.values().stream()
                .filter(npc -> npc.settlementId().equals(settlementId))
                .toList();
    }

    public Optional<NpcRecord> npc(UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(npcs.get(id));
    }

    public Optional<SettlementEconomy> economy(UUID settlementId) {
        return settlementId == null ? Optional.empty() : Optional.ofNullable(economies.get(settlementId));
    }

    public SettlementEconomy ensureEconomy(UUID settlementId) throws SettlementDataException {
        ensureWritable();
        if (!settlements.containsKey(settlementId)) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        SettlementEconomy existing = economies.get(settlementId);
        if (existing != null) {
            return existing;
        }
        SettlementEconomy created = SettlementEconomy.createDefault(settlementId);
        economies.put(settlementId, created);
        markDirty();
        return created;
    }

    public void updateEconomy(SettlementEconomy economy) throws SettlementDataException {
        ensureWritable();
        if (economy == null || !settlements.containsKey(economy.settlementId())) {
            throw new SettlementDataException("economy references unknown settlement");
        }
        economies.put(economy.settlementId(), economy);
        markDirty();
    }

    public List<SettlementEconomy> economies() {
        return List.copyOf(economies.values());
    }

    private void ensureWritable() throws SettlementDataException {
        if (readOnly) {
            throw new SettlementDataException("world data is read-only: " + loadError);
        }
    }

    public Optional<SettlementRecord> get(UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(settlements.get(id));
    }

    public List<SettlementRecord> settlements() {
        return List.copyOf(settlements.values());
    }

    public int settlementCount() {
        return settlements.size();
    }

    public int npcCount() {
        return npcs.size();
    }

    public int rejectedCount() {
        return rejected.size();
    }

    public List<RejectedRecord> rejectedRecords() {
        return List.copyOf(rejected);
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public boolean isWritable() {
        return !readOnly;
    }

    public boolean wasMigrated() {
        return migrated;
    }

    public int migratedFromVersion() {
        return migratedFromVersion;
    }

    public String loadError() {
        return loadError;
    }

    /** A quarantined record plus the reason it was not accepted. */
    public record RejectedRecord(CompoundTag tag, String reason) {
        public RejectedRecord {
            tag = tag == null ? new CompoundTag() : tag.copy();
            reason = reason == null || reason.isBlank() ? "unknown validation failure" : reason;
        }

        @Override
        public CompoundTag tag() {
            return tag.copy();
        }
    }

    private static final class UnsupportedSchemaException extends SettlementDataException {
        private UnsupportedSchemaException(String message) {
            super(message);
        }
    }
}
