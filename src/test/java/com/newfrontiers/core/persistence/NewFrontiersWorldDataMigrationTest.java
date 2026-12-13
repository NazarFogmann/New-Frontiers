package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Real fixture tests for the Phase 1 (schema 1) -> Phase 2 (schema 2) migration. */
class NewFrontiersWorldDataMigrationTest {
    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(
                UUID.randomUUID(), name, "north_american", "new_world_union",
                Level.OVERWORLD, new BlockPos(100, 64, -200), SettlementStage.VILLAGE, 12, 4200L);
    }

    private static CompoundTag v1Root(SettlementRecord... settlements) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 1);
        ListTag list = new ListTag();
        for (SettlementRecord settlement : settlements) {
            list.add(settlement.toTag());
        }
        root.put("settlements", list);
        root.put("rejected", new ListTag());
        return root;
    }

    private static CompoundTag quarantinedSettlementTag() {
        CompoundTag bad = settlement("Quarantined").toTag();
        bad.putString("stage", "future_stage");
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("record", bad);
        wrapper.putString("reason", "unknown stage");
        return wrapper;
    }

    @Test
    void emptyV1MigratesToWritableV2WithEmptyRegistries() {
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(), null);

        assertTrue(loaded.isWritable());
        assertEquals(2, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(1, loaded.migratedFromVersion());
        assertEquals(0, loaded.settlementCount());
        assertEquals(0, loaded.npcCount());
        assertEquals(0, loaded.economies().size());
        assertTrue(loaded.isDirty(), "migration must persist the new representation");
    }

    @Test
    void oneSettlementMigratesWithoutChangingFields() {
        SettlementRecord original = settlement("Alpha");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(original), null);

        assertEquals(1, loaded.settlementCount());
        assertEquals(original, loaded.get(original.id()).orElseThrow());
        assertEquals(1, loaded.economies().size());
        assertNotNull(loaded.economy(original.id()).orElseThrow().ledger());
        assertEquals(2, loaded.economy(original.id()).orElseThrow().rules().size());
        assertTrue(loaded.isDirty());
    }

    @Test
    void multipleSettlementsKeepIdentityAndGetDefaultEconomies() {
        SettlementRecord first = settlement("Alpha");
        SettlementRecord second = settlement("Beta");
        SettlementRecord third = settlement("Gamma");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(first, second, third), null);

        assertEquals(3, loaded.settlementCount());
        assertEquals(first, loaded.get(first.id()).orElseThrow());
        assertEquals(second, loaded.get(second.id()).orElseThrow());
        assertEquals(third, loaded.get(third.id()).orElseThrow());
        assertEquals(3, loaded.economies().size());
        assertEquals(3, loaded.economies().stream().map(e -> e.settlementId()).distinct().count());
    }

    @Test
    void quarantineIsPreservedByMigration() {
        SettlementRecord valid = settlement("Valid");
        CompoundTag root = v1Root(valid);
        ((ListTag) root.get("rejected")).add(quarantinedSettlementTag());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertEquals("unknown stage", loaded.rejectedRecords().getFirst().reason());
        assertEquals("future_stage",
                loaded.rejectedRecords().getFirst().tag().getString("stage"));
    }

    @Test
    void invalidSettlementBecomesQuarantinedDuringMigration() {
        SettlementRecord valid = settlement("Valid");
        CompoundTag bad = settlement("Bad").toTag();
        bad.putString("stage", "not_a_stage");
        CompoundTag root = v1Root(valid);
        ((ListTag) root.get("settlements")).add(bad);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().getFirst().reason().contains("stage"));
    }

    @Test
    void migratedV2RoundTripsWithoutRepeatingMigration() {
        SettlementRecord original = settlement("Stable");
        NewFrontiersWorldData first = NewFrontiersWorldData.load(v1Root(original), null);
        CompoundTag saved = first.save(new CompoundTag(), null);
        assertEquals(2, saved.getInt("schemaVersion"));

        NewFrontiersWorldData second = NewFrontiersWorldData.load(saved, null);
        assertFalse(second.wasMigrated());
        assertEquals(2, second.schemaVersion());
        assertEquals(1, second.settlementCount());
        assertEquals(original, second.get(original.id()).orElseThrow());
        assertEquals(1, second.economies().size());

        CompoundTag savedAgain = second.save(new CompoundTag(), null);
        NewFrontiersWorldData third = NewFrontiersWorldData.load(savedAgain, null);
        assertFalse(third.wasMigrated());
        assertEquals(1, third.settlementCount());
        assertEquals(1, third.economies().size());
    }

    @Test
    void migrationIsIdempotentForExistingEconomyList() {
        SettlementRecord original = settlement("Stable");
        CompoundTag v1 = v1Root(original);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1, null);
        CompoundTag v2 = loaded.save(new CompoundTag(), null);
        v2.putInt("schemaVersion", 1); // simulate a retry of the migration transform
        NewFrontiersWorldData retried = NewFrontiersWorldData.load(v2, null);

        assertEquals(1, retried.settlementCount());
        assertEquals(1, retried.economies().size());
        assertEquals(original.id(), retried.economies().getFirst().settlementId());
    }

    @Test
    void futureSchemaStillWinsOverMigration() {
        CompoundTag root = v1Root(settlement("Future"));
        root.putInt("schemaVersion", 3);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);

        assertFalse(loaded.isWritable());
        assertFalse(loaded.wasMigrated());
        assertTrue(loaded.loadError().contains("future schema"));
    }

    @Test
    void malformedV1DoesNotBecomeAnEmptyV2World() {
        CompoundTag root = v1Root(settlement("Broken"));
        root.putString("settlements", "not a list");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertEquals(1, loaded.schemaVersion()); // original version preserved
        assertEquals(0, loaded.settlementCount());
        assertEquals(1, loaded.save(new CompoundTag(), null).getInt("schemaVersion"));
    }
}
