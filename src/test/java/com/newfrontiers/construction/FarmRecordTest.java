// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.newfrontiers.economy.ItemResource;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FarmRecordTest {
    @Test
    void outputPositionAndObservationRoundTrip() throws Exception {
        FarmRecord record = new FarmRecord(UUID.randomUUID(), UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:nwu_frontier_farm"), Level.OVERWORLD,
                new BlockPos(10, 64, 10), new BlockPos(11, 66, 12),
                FarmRecord.FarmStatus.OPERATIONAL,
                Map.of(ItemResource.of(ResourceLocation.parse("minecraft:wheat")), 5L), 1234L);

        FarmRecord loaded = FarmRecord.fromTag(record.toTag());

        assertEquals(record, loaded);
        assertEquals(new BlockPos(11, 66, 12), loaded.outputPos());
        assertEquals(5L, loaded.lastObservedOutput().values().iterator().next());
        assertEquals(0, loaded.rotation());
    }

    @Test
    void rotationRoundTripsAndLegacyTagDefaultsToZero() throws Exception {
        FarmRecord rotated = new FarmRecord(UUID.randomUUID(), UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:nwu_frontier_clay_works"), Level.OVERWORLD,
                new BlockPos(10, 64, 10), new BlockPos(13, 67, 18),
                FarmRecord.FarmStatus.OPERATIONAL, Map.of(), 77L, 2);
        assertEquals(rotated, FarmRecord.fromTag(rotated.toTag()));
        assertEquals(2, rotated.withObservation(FarmRecord.FarmStatus.POWERED, Map.of(), 78L).rotation());
        assertEquals(2, rotated.withOutputPos(new BlockPos(1, 2, 3)).rotation());

        var legacyTag = rotated.toTag();
        legacyTag.remove("rotation");
        assertEquals(0, FarmRecord.fromTag(legacyTag).rotation());
    }
}
