// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class Phase11UrbanTest {
    @Test
    void surveyCellsExplicitlyDistinguishUnloadedUnknownFromBuildable() {
        UrbanCell unknown = new UrbanCell(4, 8, 0, false, true, false, 0);
        assertFalse(unknown.loaded());
        assertFalse(unknown.buildable());
        assertFalse(unknown.flatEnough(3));
        UrbanCell buildable = new UrbanCell(4, 8, 65, true, true, false, 1);
        assertTrue(buildable.flatEnough(3));
        UrbanCell water = new UrbanCell(4, 8, 62, true, true, true, 0);
        assertFalse(water.flatEnough(3));
    }

    @Test
    void urbanPlanRoundTripsCellsStreetsAndParcelsAndRejectsMalformed() {
        UUID settlementId = UUID.randomUUID();
        UUID streetId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        StreetSegment street = new StreetSegment(streetId, 10, 20, 17, 20, 65, 8, 8,
                StreetStatus.CONSTRUCTED, 1L, 2L, "verified");
        ParcelRecord parcel = new ParcelRecord(UUID.randomUUID(), new BlockPos(10, 65, 21), 5, 4, 5,
                new BlockPos(12, 66, 21), streetId, ZoneType.RESIDENTIAL,
                net.minecraft.resources.ResourceLocation.parse("newfrontiers:frontier_cottage"),
                projectId, ParcelStatus.COMPLETED, 2L, 3L, "built");
        UrbanPlan plan = new UrbanPlan(settlementId, 32, 24, 4, 169, true,
                List.of(new UrbanCell(10, 20, 65, true, true, false, 0)), List.of(street), List.of(parcel),
                1L, 4L, "done");
        UrbanPlan restored = UrbanPlan.fromTag(plan.toTag());
        assertEquals(plan, restored);
        assertEquals(new BlockPos(17, 65, 20), restored.streets().getFirst().positionAt(7));
        assertTrue(restored.streets().getFirst().horizontal());
        assertThrows(IllegalArgumentException.class, () -> UrbanPlan.fromTag(new CompoundTag()));
        assertThrows(IllegalArgumentException.class, () -> StreetSegment.fromTag(new CompoundTag()));
        assertThrows(IllegalArgumentException.class, () -> ParcelRecord.fromTag(new CompoundTag()));
    }

    @Test
    void streetLinePlacementIsDeterministicAndBounded() {
        StreetSegment street = new StreetSegment(UUID.randomUUID(), 0, 0, 0, 3, 64, 0, 4,
                StreetStatus.PLANNED, 0L, 0L, "");
        assertEquals(4, street.total());
        assertEquals(new BlockPos(0, 64, 0), street.positionAt(0));
        assertEquals(new BlockPos(0, 64, 3), street.positionAt(3));
        assertEquals(null, street.positionAt(4));
        assertThrows(IllegalArgumentException.class, () -> new StreetSegment(UUID.randomUUID(),
                0, 0, 100, 0, 64, 0, 101, StreetStatus.PLANNED, 0, 0, ""));
    }

    @Test
    void parcelValidationRejectsInvalidSizeOrStatusIdentity() {
        assertThrows(IllegalArgumentException.class, () -> new ParcelRecord(UUID.randomUUID(),
                new BlockPos(0, 64, 0), 0, 4, 5, new BlockPos(0, 64, 0), null, ZoneType.RESIDENTIAL,
                net.minecraft.resources.ResourceLocation.parse("newfrontiers:frontier_cottage"),
                null, ParcelStatus.PLANNED, 0, 0, ""));
    }
}
