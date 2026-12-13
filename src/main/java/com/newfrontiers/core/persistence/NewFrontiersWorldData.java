package com.newfrontiers.core.persistence;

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
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoritative Phase 1 world registry, stored as a single {@link SavedData} in the overworld.
 *
 * <p>The registry is intentionally independent of loaded chunks: it stores only compact value
 * records. The schema version is application-owned. A newer schema is never parsed, downgraded or
 * overwritten; the data object becomes read-only and preserves the original NBT for diagnostics.
 * Individual malformed records are quarantined so one bad record cannot destroy the rest.</p>
 */
public final class NewFrontiersWorldData extends SavedData {
    public static final String DATA_NAME = "newfrontiers_world";
    public static final int CURRENT_SCHEMA_VERSION = 1;

    private static final String TAG_SCHEMA_VERSION = "schemaVersion";
    private static final String TAG_SETTLEMENTS = "settlements";
    private static final String TAG_REJECTED = "rejected";
    private static final String TAG_REJECTED_RECORD = "record";
    private static final String TAG_REJECTED_REASON = "reason";

    /**
     * Future application migrations, keyed by the schema version they upgrade FROM.
     *
     * <p>Phase 1 has no earlier format. A 1→2 migration will be added here when schema 2 exists;
     * until then any older version is rejected rather than guessed.</p>
     */
    private static final Map<Integer, UnaryOperator<CompoundTag>> MIGRATIONS = Map.of();

    private static final Logger LOGGER = LoggerFactory.getLogger(NewFrontiersWorldData.class);

    private final Map<UUID, SettlementRecord> settlements = new LinkedHashMap<>();
    private final List<RejectedSettlement> rejected = new ArrayList<>();

    private int schemaVersion = CURRENT_SCHEMA_VERSION;
    private boolean readOnly;
    private String loadError = "";
    private CompoundTag preservedTag;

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
        } catch (SettlementDataException e) {
            return readOnly(tag, e.getMessage(), e);
        } catch (RuntimeException e) {
            return readOnly(tag, "malformed world data: " + e.getMessage(), e);
        }
    }

    private void read(CompoundTag tag) throws SettlementDataException {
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
            tag = migrate(tag, version);
        }

        if (!(tag.get(TAG_SETTLEMENTS) instanceof ListTag settlementList)) {
            throw new SettlementDataException("settlements list is missing or has the wrong type");
        }

        for (int index = 0; index < settlementList.size(); index++) {
            Tag element = settlementList.get(index);
            if (!(element instanceof CompoundTag recordTag)) {
                rejected.add(new RejectedSettlement(new CompoundTag(), "settlements[" + index + "] is not a compound"));
                continue;
            }
            try {
                SettlementRecord record = SettlementRecord.fromTag(recordTag);
                if (settlements.containsKey(record.id())) {
                    rejected.add(new RejectedSettlement(recordTag, "duplicate settlement id " + record.id()));
                    continue;
                }
                settlements.put(record.id(), record);
            } catch (SettlementDataException | RuntimeException e) {
                rejected.add(new RejectedSettlement(recordTag, e.getMessage()));
            }
        }

        readRejected(tag.get(TAG_REJECTED));

        this.schemaVersion = CURRENT_SCHEMA_VERSION;
        this.readOnly = false;
        this.loadError = "";
        this.preservedTag = null;
        setDirty(false);
        LOGGER.info(
                "Loaded New Frontiers world data: schema {}, {} settlement(s), {} quarantined record(s)",
                schemaVersion,
                settlements.size(),
                rejected.size());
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
            rejected.add(new RejectedSettlement(record, reason));
        }
    }

    private static NewFrontiersWorldData readOnly(CompoundTag source, String reason, Throwable cause) {
        NewFrontiersWorldData data = new NewFrontiersWorldData();
        data.readOnly = true;
        data.loadError = reason == null || reason.isBlank() ? "unreadable world data" : reason;
        data.preservedTag = source == null ? new CompoundTag() : source.copy();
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

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (readOnly) {
            // Never overwrite an unsupported or malformed file with a partial/empty registry.
            return preservedTag == null ? new CompoundTag() : preservedTag.copy();
        }

        CompoundTag root = new CompoundTag();
        root.putInt(TAG_SCHEMA_VERSION, schemaVersion);

        ListTag settlementList = new ListTag();
        for (SettlementRecord record : settlements.values()) {
            settlementList.add(record.toTag());
        }
        root.put(TAG_SETTLEMENTS, settlementList);

        ListTag rejectedList = new ListTag();
        for (RejectedSettlement rejectedRecord : rejected) {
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
        markDirty();
    }

    /**
     * Replaces an existing immutable record (for example after a name or stage change).
     *
     * @throws SettlementDataException if the registry is read-only or the id is unknown
     */
    public void update(SettlementRecord record) throws SettlementDataException {
        ensureWritable();
        Objects.requireNonNull(record, "record");
        if (!settlements.containsKey(record.id())) {
            throw new SettlementDataException("settlement does not exist: " + record.id());
        }
        settlements.put(record.id(), record);
        markDirty();
    }

    public Optional<SettlementRecord> remove(UUID id) throws SettlementDataException {
        ensureWritable();
        if (id == null) {
            return Optional.empty();
        }
        SettlementRecord removed = settlements.remove(id);
        if (removed != null) {
            markDirty();
        }
        return Optional.ofNullable(removed);
    }

    private void ensureWritable() throws SettlementDataException {
        if (readOnly) {
            throw new SettlementDataException("world data is read-only: " + loadError);
        }
    }

    public Optional<SettlementRecord> get(UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(settlements.get(id));
    }

    /** Immutable snapshot in insertion order; callers that need ordering sort the result. */
    public List<SettlementRecord> settlements() {
        return List.copyOf(settlements.values());
    }

    public int settlementCount() {
        return settlements.size();
    }

    public int rejectedCount() {
        return rejected.size();
    }

    public List<RejectedSettlement> rejectedRecords() {
        return List.copyOf(rejected);
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    /** @return {@code true} when the registry may be mutated and saved normally. */
    public boolean isWritable() {
        return !readOnly;
    }

    public String loadError() {
        return loadError;
    }

    /** A quarantined record plus the reason it was not accepted. */
    public record RejectedSettlement(CompoundTag tag, String reason) {
        public RejectedSettlement {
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
