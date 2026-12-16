// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class NpcRecordTest {
    private static NpcRecord npc() {
        return new NpcRecord(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Frontier Worker",
                "north_american",
                "new_world_union",
                NpcRecord.NO_PROFESSION,
                Level.OVERWORLD,
                new BlockPos(12, 64, -35),
                null,
                NpcNeeds.initial(),
                NpcLifeState.ALIVE,
                null,
                1200L);
    }

    @Test
    void createsValidRecordAndNormalisesFields() {
        NpcRecord record = npc();
        assertEquals("Frontier Worker", record.name());
        assertEquals("newfrontiers:north_american", record.cultureId());
        assertEquals("newfrontiers:new_world_union", record.factionId());
        assertEquals(NpcRecord.NO_PROFESSION, record.professionId());
        assertTrue(record.isAlive());
        assertFalse(record.hasEntityLink());
        assertNull(record.workplacePosition());
    }

    @Test
    void npcAndEntityIdentitiesAreDistinct() {
        UUID npcId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        NpcRecord record = new NpcRecord(npcId, settlementId, "Identity", "north_american",
                "new_world_union", null, Level.OVERWORLD, BlockPos.ZERO, null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, entityId, 10L);

        assertNotEquals(record.id(), record.entityUuid());
        assertNotEquals(record.id(), record.settlementId());
        assertTrue(record.hasEntityLink());
        assertEquals(record.factionId(), record.blocId());
    }

    @Test
    void rejectsInvalidNames() {
        assertThrows(IllegalArgumentException.class, () -> withName(""));
        assertThrows(IllegalArgumentException.class, () -> withName("   "));
        assertThrows(IllegalArgumentException.class, () -> withName(null));
        assertThrows(IllegalArgumentException.class, () -> withName("x".repeat(NpcRecord.MAX_NAME_LENGTH + 1)));
        assertThrows(IllegalArgumentException.class, () -> withName("bad\u0000name"));
        assertEquals("Trimmed", withName("  Trimmed  ").name());
    }

    @Test
    void rejectsInvalidContentIdsAndProfession() {
        assertThrows(IllegalArgumentException.class, () -> new NpcRecord(
                UUID.randomUUID(), UUID.randomUUID(), "Bad", "not valid!", "new_world_union",
                null, Level.OVERWORLD, BlockPos.ZERO, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L));
        assertThrows(IllegalArgumentException.class, () -> new NpcRecord(
                UUID.randomUUID(), UUID.randomUUID(), "Bad", "north_american", "new_world_union",
                "not valid profession!", Level.OVERWORLD, BlockPos.ZERO, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L));
    }

    @Test
    void rejectsNegativeCreatedTick() {
        assertThrows(IllegalArgumentException.class, () -> new NpcRecord(
                UUID.randomUUID(), UUID.randomUUID(), "Negative", "north_american", "new_world_union",
                null, Level.OVERWORLD, BlockPos.ZERO, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, -1L));
    }

    @Test
    void serializesAllFieldsAndRoundTrips() throws Exception {
        NpcRecord original = new NpcRecord(
                UUID.randomUUID(), UUID.randomUUID(), "Full", "chinese", "eastern_pact",
                "newfrontiers:farmer", Level.OVERWORLD, new BlockPos(-300, 70, 400),
                new BlockPos(-310, 70, 400),
                NpcNeeds.initial().with(NpcNeed.FOOD, 42).with(NpcNeed.REST, 17),
                NpcLifeState.DEAD, UUID.randomUUID(), 999L);

        NpcRecord loaded = NpcRecord.fromTag(original.toTag());
        assertEquals(original, loaded);
        assertEquals(42, loaded.needs().get(NpcNeed.FOOD));
        assertEquals(17, loaded.needs().get(NpcNeed.REST));
        assertEquals(NpcLifeState.DEAD, loaded.lifeState());
        assertEquals(original.entityUuid(), loaded.entityUuid());
    }

    @Test
    void missingProfessionSerializesAsNone() throws Exception {
        NpcRecord loaded = NpcRecord.fromTag(npc().toTag());
        assertEquals(NpcRecord.NO_PROFESSION, loaded.professionId());
    }

    @Test
    void unknownLifeStateIsRejected() {
        CompoundTag tag = npc().toTag();
        tag.putString("lifeState", "undead");
        assertThrows(NpcDataException.class, () -> NpcRecord.fromTag(tag));
    }

    @Test
    void dimensionAndPositionsRoundTripExactly() throws Exception {
        ResourceKey<Level> nether = ResourceKey.create(
                Registries.DIMENSION, ResourceLocation.parse("minecraft:the_nether"));
        NpcRecord record = new NpcRecord(UUID.randomUUID(), UUID.randomUUID(), "Nether",
                "soviet", "eastern_pact", null, nether, new BlockPos(-1, -64, 1),
                new BlockPos(2, 320, -2), NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        NpcRecord loaded = NpcRecord.fromTag(record.toTag());
        assertEquals(nether, loaded.dimension());
        assertEquals(record.homePosition(), loaded.homePosition());
        assertEquals(record.workplacePosition(), loaded.workplacePosition());
    }

    @Test
    void needsRejectOutOfRangeAndDecayWithinBounds() throws Exception {
        Map<NpcNeed, Integer> invalid = new EnumMap<>(NpcNeed.class);
        invalid.put(NpcNeed.FOOD, 101);
        assertThrows(IllegalArgumentException.class, () -> new NpcNeeds(invalid));

        CompoundTag bad = NpcNeeds.initial().toTag();
        bad.putInt("food", -1);
        assertThrows(NpcDataException.class, () -> NpcNeeds.fromTag(bad));

        NpcNeeds decayed = NpcNeeds.initial().decayOver(24_000L);
        assertEquals(80, decayed.get(NpcNeed.FOOD));
        assertEquals(80, decayed.get(NpcNeed.REST));
        NpcNeeds floor = NpcNeeds.initial().decayOver(Long.MAX_VALUE);
        assertTrue(floor.get(NpcNeed.FOOD) >= 0);
        assertTrue(floor.get(NpcNeed.REST) >= 0);
    }

    @Test
    void missingNeedsUseInitialValues() throws Exception {
        CompoundTag tag = npc().toTag();
        tag.remove("needs");
        NpcRecord loaded = NpcRecord.fromTag(tag);
        assertEquals(NpcNeeds.initial(), loaded.needs());
    }

    private static NpcRecord withName(String name) {
        return new NpcRecord(UUID.randomUUID(), UUID.randomUUID(), name, "north_american",
                "new_world_union", null, Level.OVERWORLD, BlockPos.ZERO, null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
    }
}
