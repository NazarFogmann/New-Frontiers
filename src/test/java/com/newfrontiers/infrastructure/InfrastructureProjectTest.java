// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.TransportModes;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class InfrastructureProjectTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    private static InfrastructureProject project(InfrastructureProjectStatus status, BlockPos origin,
            int blockIndex, int placed, Map<ItemResource, Integer> consumed, int pendingIndex,
            ItemResource pendingResource) {
        return new InfrastructureProject(UUID.randomUUID(), UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:packed_road"), 1, InfrastructureCategory.ROAD,
                Level.OVERWORLD, origin, new BlockPos(0, 64, 0), status, blockIndex, placed,
                Map.of(STONE, 4), consumed, 0, pendingIndex, pendingResource, 1L, 2L, 1L, "", 50);
    }

    @Test
    void validTransitionsAreAcceptedAndInvalidTransitionsRejected() {
        InfrastructureProject proposed = project(InfrastructureProjectStatus.PROPOSED,
                new BlockPos(10, 64, 10), 0, 0, Map.of(), -1, null);
        InfrastructureProject waiting = proposed.withStatus(
                InfrastructureProjectStatus.WAITING_FOR_SITE, 3L, "waiting");
        InfrastructureProject ready = waiting.withStatus(InfrastructureProjectStatus.READY, 4L, "ready");
        InfrastructureProject inProgress = ready.withStatus(InfrastructureProjectStatus.IN_PROGRESS,
                5L, "started");
        InfrastructureProject validating = inProgress.withStatus(
                InfrastructureProjectStatus.VALIDATING_COMPLETION, 6L, "validating");
        InfrastructureProject completed = validating.withStatus(InfrastructureProjectStatus.COMPLETED,
                7L, "done");
        assertEquals(InfrastructureProjectStatus.COMPLETED, completed.status());
        assertThrows(IllegalStateException.class, () -> completed.withStatus(
                InfrastructureProjectStatus.IN_PROGRESS, 8L, "backwards"));
        assertThrows(IllegalStateException.class, () -> proposed.withStatus(
                InfrastructureProjectStatus.COMPLETED, 8L, "skipped"));
    }

    @Test
    void readyAndCompletedStatusesRequireASelectedSite() {
        assertThrows(IllegalArgumentException.class, () -> project(
                InfrastructureProjectStatus.READY, null, 0, 0, Map.of(), -1, null));
        assertThrows(IllegalArgumentException.class, () -> project(
                InfrastructureProjectStatus.COMPLETED, null, 0, 0, Map.of(), -1, null));
    }

    @Test
    void progressAndPendingJournalAreValidated() {
        InfrastructureProject project = project(InfrastructureProjectStatus.IN_PROGRESS,
                new BlockPos(10, 64, 10), 1, 1, Map.of(STONE, 1), -1, null);
        InfrastructureProject pending = project.withPending(1, STONE, 3L, "placing");
        assertEquals(1, pending.pendingIndex());
        assertEquals(STONE, pending.pendingResource());
        InfrastructureProject cleared = pending.withClearedPending(2, 2, Map.of(STONE, 2), 4L, "placed");
        assertEquals(-1, cleared.pendingIndex());
        assertThrows(IllegalArgumentException.class,
                () -> project.withPending(2, STONE, 3L, "wrong index"));
        assertThrows(IllegalArgumentException.class,
                () -> project.withProgress(0, 1, Map.of(STONE, 1), 3L, "bad progress"));
    }

    @Test
    void consumedMaterialCannotExceedRequired() {
        assertThrows(IllegalArgumentException.class, () -> project(
                InfrastructureProjectStatus.IN_PROGRESS, new BlockPos(1, 64, 1), 4, 4,
                Map.of(STONE, 5), -1, null));
    }

    @Test
    void projectRoundTripsThroughTag() throws Exception {
        InfrastructureProject original = project(InfrastructureProjectStatus.IN_PROGRESS,
                new BlockPos(10, 64, 10), 1, 1, Map.of(STONE, 1), -1, null)
                .withPending(1, STONE, 3L, "placing");
        InfrastructureProject restored = InfrastructureProject.fromTag(original.toTag());
        assertEquals(original, restored);

        CompoundTag malformed = original.toTag();
        malformed.putString("status", "NOT_A_STATUS");
        assertThrows(com.newfrontiers.settlement.SettlementDataException.class,
                () -> InfrastructureProject.fromTag(malformed));
    }
}
