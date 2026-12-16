// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FootpathPersistenceTest {
    private static SettlementRecord settlement(String name, int x) {
        return new SettlementRecord(UUID.randomUUID(), name, "north_american", "new_world_union",
                Level.OVERWORLD, new BlockPos(x, 64, 0), SettlementStage.TOWN, 8, 100L);
    }

    @Test
    void routeNbtRoundTripsAndStableIdIsOrderIndependent() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID id = FootpathRoute.stableId(a, b, "minecraft:overworld");
        FootpathRoute route = new FootpathRoute(id, a, b, "minecraft:overworld",
                new FootpathRoute.Point(1, 64, 2), new FootpathRoute.Point(8, 65, 9),
                List.of(new FootpathRoute.PathPoint(1, 64, 2, false, 0),
                        new FootpathRoute.PathPoint(2, 65, 2, true, 7)),
                FootpathRoute.Status.IN_PROGRESS, UUID.randomUUID(), "planned", 10L, 20L);
        FootpathRoute loaded = FootpathRoute.fromTag(route.toTag());
        assertEquals(route, loaded);
        assertEquals(id, FootpathRoute.stableId(b, a, "minecraft:overworld"));
    }

    @Test
    void worldDataPersistsRoutesAndReconcilesDuplicatePlanningIdempotently() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord a = settlement("Alpha", 0);
        SettlementRecord b = settlement("Beta", 60);
        data.add(a);
        data.add(b);
        UUID id = FootpathRoute.stableId(a.id(), b.id(), "minecraft:overworld");
        FootpathRoute route = new FootpathRoute(id, a.id(), b.id(), "minecraft:overworld",
                new FootpathRoute.Point(0, 64, 0), new FootpathRoute.Point(60, 64, 0),
                List.of(new FootpathRoute.PathPoint(0, 64, 0, false, 0),
                        new FootpathRoute.PathPoint(1, 64, 0, false, 0)),
                FootpathRoute.Status.PLANNED, null, "planned", 1L, 1L);
        data.addFootpath(route);
        assertThrows(SettlementDataException.class, () -> data.addFootpath(route),
                "same stable route id must not duplicate records");

        FootpathRoute updated = route.withProject(UUID.randomUUID(), FootpathRoute.Status.IN_PROGRESS, "building", 2L);
        data.updateFootpath(updated);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(1, loaded.footpaths().size());
        assertEquals(updated, loaded.footpath(id).orElseThrow());

        // Deleting a settlement removes its routes so no stale links survive.
        loaded.remove(a.id());
        assertTrue(loaded.footpaths().isEmpty());
    }

    @Test
    void malformedRouteRecordIsQuarantinedNotInterpreted() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord a = settlement("Alpha", 0);
        SettlementRecord b = settlement("Beta", 60);
        try { data.add(a); data.add(b); } catch (Exception e) { throw new AssertionError(e); }
        CompoundTag saved = data.save(new CompoundTag(), null);
        CompoundTag bad = new CompoundTag();
        bad.putString("status", "PLANNED");
        var list = new net.minecraft.nbt.ListTag();
        list.add(bad);
        saved.put("footpaths", list);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(loaded.footpaths().isEmpty());
        assertEquals(1, loaded.rejectedCount());
        assertFalse(loaded.rejectedRecords().isEmpty());
    }
}
