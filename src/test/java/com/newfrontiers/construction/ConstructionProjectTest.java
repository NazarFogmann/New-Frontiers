// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ConstructionProjectTest {
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));

    private static ConstructionProject project() {
        return new ConstructionProject(UUID.randomUUID(), UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:frontier_house"), Level.OVERWORLD,
                new BlockPos(10, 64, 10), new BlockPos(0, 64, 0), ProjectStatus.IN_PROGRESS,
                7, Map.of(PLANKS, 212), Map.of(PLANKS, 6), 100L, 200L, "building", 50);
    }

    @Test
    void roundTripPreservesProjectState() throws Exception {
        ConstructionProject original = project();
        assertEquals(original, ConstructionProject.fromTag(original.toTag()));
    }

    @Test
    void invalidTransitionIsRejected() {
        ConstructionProject completed = project().withStatus(ProjectStatus.COMPLETED, "done", 2L);
        assertThrows(IllegalStateException.class,
                () -> completed.withStatus(ProjectStatus.IN_PROGRESS, "resume", 3L));
    }

    @Test
    void duplicateMaterialEntriesAreRejected() {
        CompoundTag tag = project().toTag();
        ListTag required = tag.getList("required", 10);
        required.add(required.getCompound(0).copy());
        tag.put("required", required);
        assertThrows(ConstructionDataException.class, () -> ConstructionProject.fromTag(tag));
    }

    @Test
    void negativeMaterialQuantityIsRejected() {
        ConstructionProject original = project();
        CompoundTag tag = original.toTag();
        ListTag required = tag.getList("required", 10);
        required.getCompound(0).putInt("amount", -1);
        tag.put("required", required);
        assertThrows(ConstructionDataException.class, () -> ConstructionProject.fromTag(tag));
    }

    @Test
    void progressUpdateKeepsStatusAndMaterials() {
        ConstructionProject original = project();
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>();
        consumed.put(PLANKS, 8);
        ConstructionProject updated = original.withProgress(8, consumed, 300L);
        assertEquals(ProjectStatus.IN_PROGRESS, updated.status());
        assertEquals(8, updated.blockIndex());
        assertEquals(8, updated.consumedMaterials().get(PLANKS));
        assertEquals(212, updated.requiredMaterials().get(PLANKS));
        assertTrue(updated.updatedTick() > original.updatedTick());
    }
}
