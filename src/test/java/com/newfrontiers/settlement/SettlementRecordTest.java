// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementRecordTest {
    private static SettlementRecord record() {
        return new SettlementRecord(
                UUID.randomUUID(),
                "Frontier Test",
                "north_american",
                "new_world_union",
                Level.OVERWORLD,
                new BlockPos(12, 64, -35),
                SettlementStage.CAMP,
                3,
                1200L);
    }

    @Test
    void createsValidRecordAndNormalisesIds() {
        SettlementRecord record = record();
        assertEquals("Frontier Test", record.name());
        assertEquals("newfrontiers:north_american", record.cultureId());
        assertEquals("newfrontiers:new_world_union", record.factionId());
        assertEquals(SettlementStage.CAMP, record.stage());
        assertEquals(3, record.population());
        assertEquals(1200L, record.foundedTick());
    }

    @Test
    void generatesDistinctUuids() {
        assertNotEquals(record().id(), record().id());
    }

    @Test
    void rejectsBlankOrNullName() {
        assertThrows(IllegalArgumentException.class, () -> withName(""));
        assertThrows(IllegalArgumentException.class, () -> withName("   "));
        assertThrows(IllegalArgumentException.class, () -> withName(null));
    }

    @Test
    void rejectsOverlongName() {
        assertThrows(IllegalArgumentException.class,
                () -> withName("x".repeat(SettlementRecord.MAX_NAME_LENGTH + 1)));
    }

    @Test
    void rejectsControlCharactersInName() {
        assertThrows(IllegalArgumentException.class, () -> withName("bad\u0000name"));
    }

    @Test
    void trimsName() {
        assertEquals("Trimmed", withName("  Trimmed  ").name());
    }

    @Test
    void rejectsNegativePopulation() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementRecord(
                UUID.randomUUID(), "Negative", "north_american", "new_world_union",
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, -1, 0L));
    }

    @Test
    void rejectsNegativeFoundedTick() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementRecord(
                UUID.randomUUID(), "Negative tick", "north_american", "new_world_union",
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, -1L));
    }

    @Test
    void rejectsInvalidContentIds() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementRecord(
                UUID.randomUUID(), "Bad culture", "not a valid id!", "new_world_union",
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        assertThrows(IllegalArgumentException.class, () -> new SettlementRecord(
                UUID.randomUUID(), "Bad faction", "north_american", "",
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
    }

    @Test
    void supportsExplicitUnassignedPlaceholder() {
        SettlementRecord record = new SettlementRecord(
                UUID.randomUUID(), "Unassigned", ContentIds.UNASSIGNED, ContentIds.UNASSIGNED,
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 0, 0L);
        assertEquals(ContentIds.UNASSIGNED, record.cultureId());
        assertEquals(ContentIds.UNASSIGNED, record.factionId());
    }

    @Test
    void stageUsesStableStringIdsAndRejectsUnknownValues() throws Exception {
        for (SettlementStage stage : SettlementStage.values()) {
            CompoundTag tag = recordWithStage(stage).toTag();
            assertEquals(stage.id(), tag.getString("stage"));
            assertEquals(stage, SettlementRecord.fromTag(tag).stage());
        }

        CompoundTag tag = record().toTag();
        tag.putString("stage", "future_stage");
        assertThrows(SettlementDataException.class, () -> SettlementRecord.fromTag(tag));
    }

    @Test
    void dimensionRoundTrips() throws Exception {
        ResourceKey<Level> nether = ResourceKey.create(
                Registries.DIMENSION, ResourceLocation.parse("minecraft:the_nether"));
        SettlementRecord record = new SettlementRecord(
                UUID.randomUUID(), "Nether", "soviet", "eastern_pact",
                nether, BlockPos.ZERO, SettlementStage.OUTPOST, 2, 50L);

        SettlementRecord loaded = SettlementRecord.fromTag(record.toTag());
        assertEquals(nether, loaded.dimension());
        assertEquals("minecraft:the_nether", loaded.toTag().getString("dimension"));
    }

    @Test
    void blockPositionRoundTripsExactly() throws Exception {
        BlockPos[] positions = {
                new BlockPos(0, -64, 0),
                new BlockPos(-30000000, 320, 29999999),
                new BlockPos(-1, 0, 1)
        };
        for (BlockPos pos : positions) {
            SettlementRecord record = new SettlementRecord(
                    UUID.randomUUID(), "Position", "chinese", "eastern_pact",
                    Level.OVERWORLD, pos, SettlementStage.TOWN, 10, 1L);
            assertEquals(pos, SettlementRecord.fromTag(record.toTag()).center());
        }
    }

    @Test
    void missingFieldIsRejected() {
        CompoundTag tag = record().toTag();
        tag.remove("population");
        assertThrows(SettlementDataException.class, () -> SettlementRecord.fromTag(tag));
    }

    @Test
    void malformedFieldTypeIsRejected() {
        CompoundTag tag = record().toTag();
        tag.putString("population", "not an int");
        assertThrows(SettlementDataException.class, () -> SettlementRecord.fromTag(tag));
    }

    @Test
    void copyRetainsValuesAndIdentity() {
        SettlementRecord record = record();
        SettlementRecord copy = record.copy();
        assertEquals(record, copy);
        assertTrue(record.sameIdentity(copy));
        assertEquals(record.factionId(), record.blocId());
    }

    private static SettlementRecord withName(String name) {
        return new SettlementRecord(
                UUID.randomUUID(), name, "north_american", "new_world_union",
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L);
    }

    private static SettlementRecord recordWithStage(SettlementStage stage) {
        return new SettlementRecord(
                UUID.randomUUID(), "Stage test", "north_american", "new_world_union",
                Level.OVERWORLD, BlockPos.ZERO, stage, 1, 0L);
    }
}
