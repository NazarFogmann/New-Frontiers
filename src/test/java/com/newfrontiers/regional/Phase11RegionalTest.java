// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class Phase11RegionalTest {
    private static SettlementRecord settlement(String name, int pop, SettlementStage stage) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0), stage, pop, 0L);
    }

    @Test
    void growthAndStageRequireGroundedConditionsNotTimers() {
        SettlementRecord camp = settlement("Camp", 1, SettlementStage.CAMP);
        var noBuilding = SettlementGrowth.evaluate(camp, new SettlementGrowth.Conditions(10, 4, 0, 0,
                false, false, 1000, false, 0));
        assertFalse(noBuilding.stageChanged());
        assertFalse(noBuilding.canGrowPopulation());
        var ready = SettlementGrowth.evaluate(camp, new SettlementGrowth.Conditions(10, 4, 2, 1,
                false, false, 1000, false, 0));
        assertEquals(SettlementStage.OUTPOST, ready.nextStage());
        assertTrue(ready.stageChanged());
        var conflict = SettlementGrowth.evaluate(camp, new SettlementGrowth.Conditions(100, 20, 10, 5,
                true, true, 5000, true, 3));
        assertFalse(conflict.stageChanged());
        assertFalse(conflict.canGrowPopulation());
        assertTrue(conflict.reason().contains("conflict"));
    }

    @Test
    void migrationAndFoundingAndEventRecordsRoundTripWithValidation() {
        MigrationRecord migration = new MigrationRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                2, 40, 40, MigrationStatus.IN_PROGRESS, 1L, 2L, "in transit");
        assertEquals(migration, MigrationRecord.fromTag(migration.toTag()));
        MigrationRecord completed = migration.withProgress(0, MigrationStatus.COMPLETED, 4L, "arrived");
        assertTrue(completed.status().isTerminal());
        assertThrows(IllegalArgumentException.class, () -> new MigrationRecord(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), 0, 1, 1, MigrationStatus.PLANNED, 0, 0, ""));
        SettlementFounding founding = new SettlementFounding(UUID.randomUUID(), UUID.randomUUID(), "New Camp",
                "newfrontiers:north_american", "newfrontiers:new_world_union", "minecraft:overworld",
                new BlockPos(100, 64, 100), new BlockPos(0, 64, 0), 0, 10, FoundingStatus.PLANNED,
                0L, 0L, "planned");
        assertEquals(founding, SettlementFounding.fromTag(founding.toTag()));
        RegionalEventRecord event = new RegionalEventRecord(UUID.randomUUID(), UUID.randomUUID(),
                "FOOD_SHORTAGE", "food stock below population", "growth suspended", "produce food", 5L);
        assertEquals(event, RegionalEventRecord.fromTag(event.toTag()));
        SettlementProfile profile = new SettlementProfile(UUID.randomUUID(), Specialization.AGRICULTURAL,
                "farms observed", 9L);
        assertEquals(profile, SettlementProfile.fromTag(profile.toTag()));
        assertThrows(IllegalArgumentException.class, () -> RegionalEventRecord.fromTag(new CompoundTag()));
        assertThrows(IllegalArgumentException.class, () -> SettlementProfile.fromTag(new CompoundTag()));
    }

    @Test
    void foodClassificationCoversVerifiedVanillaFoodsOnly() {
        assertTrue(SettlementGrowth.isFoodItem("minecraft:bread"));
        assertTrue(SettlementGrowth.isFoodItem("minecraft:wheat"));
        assertFalse(SettlementGrowth.isFoodItem("minecraft:stone"));
        assertFalse(SettlementGrowth.isFoodItem(null));
    }
}
