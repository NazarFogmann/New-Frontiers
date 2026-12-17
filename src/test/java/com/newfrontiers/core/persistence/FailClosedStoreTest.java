// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FailClosedStoreTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L);
    }

    @Test
    void wrongTypeOptionalStoreFailsClosedAndPreservesOriginalNbt() throws Exception {
        List<String> stringKeys = List.of("footpaths", "reputation", "rejected");
        for (String key : stringKeys) {
            NewFrontiersWorldData base = NewFrontiersWorldData.empty();
            base.add(settlement("WrongTypeTown"));
            CompoundTag root = base.save(new CompoundTag(), null);
            root.put(key, StringTag.valueOf("wrong-type-sentinel"));
            assertWrongTypeFailsClosed(root, key);
        }
        List<String> intKeys = List.of("waypoints", "operationReceipts");
        for (String key : intKeys) {
            NewFrontiersWorldData base = NewFrontiersWorldData.empty();
            base.add(settlement("WrongTypeTown"));
            CompoundTag root = base.save(new CompoundTag(), null);
            root.put(key, IntTag.valueOf(7));
            assertWrongTypeFailsClosed(root, key);
        }
    }

    private static void assertWrongTypeFailsClosed(CompoundTag root, String key) {
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable(), key + " must fail closed");
        assertTrue(loaded.loadError().contains("wrong type"), loaded.loadError());
        assertThrows(SettlementDataException.class, () -> loaded.add(settlement("Blocked")));
        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(root.getInt("schemaVersion"), saved.getInt("schemaVersion"));
        assertEquals(root.get(key), saved.get(key), "original raw NBT must be preserved for " + key);
        assertEquals(root.get("settlements"), saved.get("settlements"));
    }

    @Test
    void nonCompoundStoreEntriesAreQuarantinedWithRawPreservedAndSiblingsLoad() throws Exception {
        NewFrontiersWorldData base = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("SiblingTown");
        base.add(town);
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), "ValidSibling", Level.OVERWORLD,
                new BlockPos(10, 70, -20), town.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        base.addWaypoint(waypoint);
        CompoundTag root = base.save(new CompoundTag(), null);

        ListTag footpaths = new ListTag();
        footpaths.add(StringTag.valueOf("raw-footpath-sentinel"));
        root.put("footpaths", footpaths);
        ListTag reputation = new ListTag();
        reputation.add(IntTag.valueOf(42));
        root.put("reputation", reputation);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.waypoints().size(), "valid siblings must load");
        assertEquals(waypoint, loaded.waypoint(waypoint.id()).orElseThrow());
        assertTrue(loaded.footpaths().isEmpty());
        assertTrue(loaded.reputations().isEmpty());
        assertEquals(2, loaded.rejectedCount());
        List<NewFrontiersWorldData.RejectedRecord> rejected = loaded.rejectedRecords();
        assertTrue(rejected.stream().anyMatch(r -> r.reason().contains("not a compound")
                && r.tag().contains("raw", Tag.TAG_STRING)
                && "raw-footpath-sentinel".equals(r.tag().getString("raw"))));
        assertTrue(rejected.stream().anyMatch(r -> r.reason().contains("not a compound")
                && r.tag().contains("raw", Tag.TAG_INT)
                && r.tag().getInt("raw") == 42));

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(reloaded.isWritable());
        // Existing quarantined records are persisted in rejected and carried across save/load.
        assertEquals(2, reloaded.rejectedCount());
        assertEquals(1, reloaded.waypoints().size());
        assertTrue(reloaded.footpaths().isEmpty());
        assertTrue(reloaded.reputations().isEmpty());
        assertTrue(reloaded.rejectedRecords().stream().anyMatch(r -> r.reason().contains("not a compound")
                && r.tag().contains("raw", Tag.TAG_STRING)
                && "raw-footpath-sentinel".equals(r.tag().getString("raw"))));
        assertTrue(reloaded.rejectedRecords().stream().anyMatch(r -> r.reason().contains("not a compound")
                && r.tag().contains("raw", Tag.TAG_INT) && r.tag().getInt("raw") == 42));
    }
}
