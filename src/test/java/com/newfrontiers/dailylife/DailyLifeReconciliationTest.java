// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class DailyLifeReconciliationTest {
    private static final String FACTION = "newfrontiers:new_world_union";

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", FACTION, Level.OVERWORLD,
                new BlockPos(64, 70, 80), SettlementStage.CAMP, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, UUID settlementId, String name,
            NpcLifeState state) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name,
                "newfrontiers:north_american", FACTION, "", Level.OVERWORLD,
                new BlockPos(64, 70, 80), null, NpcNeeds.initial(), state, null, 0L);
        data.addNpc(record);
        return record;
    }

    @Test
    void excessWorksiteHoldersAreSelectedDeterministically() {
        UUID building = UUID.randomUUID();
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID mid = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID high = UUID.fromString("00000000-0000-0000-0000-000000000003");
        Map<UUID, List<UUID>> holders = new LinkedHashMap<>();
        holders.put(building, List.of(high, low, mid));
        Map<UUID, Integer> capacities = Map.of(building, 2);

        Map<UUID, List<UUID>> excess = DailyLifeService.excessWorksiteHolders(holders, capacities);
        assertEquals(List.of(high), excess.get(building));

        // Capacity shrink from 3 to 1 releases the two highest UUID holders deterministically.
        Map<UUID, List<UUID>> shrunk = DailyLifeService.excessWorksiteHolders(holders, Map.of(building, 1));
        assertEquals(List.of(mid, high), shrunk.get(building));

        // Zero capacity releases everyone.
        Map<UUID, List<UUID>> none = DailyLifeService.excessWorksiteHolders(holders, Map.of(building, 0));
        assertEquals(List.of(low, mid, high), none.get(building));

        assertTrue(DailyLifeService.holdsWorksiteSlot(low, List.of(high, low, mid), 2));
        assertTrue(DailyLifeService.holdsWorksiteSlot(mid, List.of(high, low, mid), 2));
        assertFalse(DailyLifeService.holdsWorksiteSlot(high, List.of(high, low, mid), 2));
        assertTrue(DailyLifeService.holdsWorksiteSlot(low, List.of(high, low, mid), 1));
        assertFalse(DailyLifeService.holdsWorksiteSlot(mid, List.of(high, low, mid), 1));
    }

    @Test
    void reservationCleanupCursorEventuallyReleasesStaleEndEntries() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "ReservationTown");
        NpcRecord aliveOwner = npc(data, town.id(), "AliveOwner", NpcLifeState.ALIVE);
        NpcRecord deadOwner = npc(data, town.id(), "DeadOwner", NpcLifeState.ALIVE);
        NpcRecord missingOwner = npc(data, town.id(), "MissingOwner", NpcLifeState.ALIVE);
        String dim = Level.OVERWORLD.location().toString();
        int total = 340;
        for (int i = 0; i < total; i++) {
            data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), aliveOwner.id(), town.id(),
                    dim, new BlockPos(i, 64, 0), 1, true, 1L));
        }
        List<BedReservationRecord> sorted = new ArrayList<>(data.bedReservations());
        sorted.sort(Comparator.comparing(BedReservationRecord::key));
        // Put stale active reservations in the last 30 sorted keys (beyond first 256-record window).
        for (int i = sorted.size() - 30; i < sorted.size(); i++) {
            BedReservationRecord original = sorted.get(i);
            UUID owner = i < sorted.size() - 15 ? deadOwner.id() : missingOwner.id();
            data.putBedReservation(new BedReservationRecord(original.id(), owner, town.id(),
                    original.dimensionId(), original.bedPos(), original.revision(), true, original.updatedTick()));
        }
        data.updateNpc(deadOwner.withLifeState(NpcLifeState.DEAD));
        data.removeNpc(missingOwner.id());

        DailyLifeService.ReservationCleanupResult first =
                DailyLifeService.cleanupReservations(data, 0, 256, 100L);
        assertEquals(0, first.released(), "first bounded window must not reach stale entries at the end");
        assertEquals(256, first.nextCursor());

        DailyLifeService.ReservationCleanupResult second =
                DailyLifeService.cleanupReservations(data, first.nextCursor(), 256, 101L);
        assertEquals(30, second.released(), "second bounded pass must cover remaining stale entries");

        for (BedReservationRecord reservation : data.bedReservations()) {
            if (aliveOwner.id().equals(reservation.npcId())) {
                assertTrue(reservation.active(), "valid owner reservation was released");
            } else {
                assertFalse(reservation.active(), "stale reservation was not released: " + reservation);
            }
        }
        assertTrue(data.bedReservations().stream()
                        .noneMatch(r -> r.active() && !aliveOwner.id().equals(r.npcId())),
                "stale active entries remain");
    }

    @Test
    void releasedReservationHistoryIsPrunedToBoundedNewestSet() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "PruneTown");
        NpcRecord owner = npc(data, town.id(), "Owner", NpcLifeState.ALIVE);
        String dim = Level.OVERWORLD.location().toString();
        for (int i = 0; i < 400; i++) {
            data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), owner.id(), town.id(),
                    dim, new BlockPos(i, 64, 0), 2, false, i + 1L));
        }
        BedReservationRecord active = new BedReservationRecord(UUID.randomUUID(), owner.id(), town.id(),
                dim, new BlockPos(999, 64, 0), 1, true, 1L);
        data.putBedReservation(active);

        DailyLifeService.pruneReleasedReservations(data);

        List<BedReservationRecord> released = data.bedReservations().stream()
                .filter(r -> !r.active()).toList();
        assertEquals(256, released.size());
        assertTrue(released.stream().noneMatch(r -> r.updatedTick() == 1L));
        assertTrue(released.stream().anyMatch(r -> r.updatedTick() == 400L));
        assertTrue(data.bedReservation(active.key()).orElseThrow().active());
    }

    private static BuildingDefinition rotationDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(3, 1, 5),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(ResourceLocation.parse("newfrontiers:test_rotation"),
                "Rotation Test", "desc", SettlementStage.CAMP, Set.of(), Set.of(), structure,
                Map.of(ItemResource.of(ResourceLocation.parse("minecraft:oak_planks")), 1),
                BuildingCategory.WORKSHOP, PlacementPolicy.AIR_ONLY, "test", false, false, null,
                "test", 1, 100, new BlockPos(0, 0, 0), List.of(new BlockPos(1, 0, 2)), 0, 2,
                "test", null, "artisan", List.of(), List.of(), "");
    }

    @Test
    void rotatedOffsetsAndFootprintUseBuildingInstanceRotation() {
        BuildingDefinition def = rotationDefinition();
        BuildingInstance building = new BuildingInstance(UUID.randomUUID(), UUID.randomUUID(), def.id(),
                Level.OVERWORLD, new BlockPos(10, 64, 20), 1L, 1);
        BlockPos local = new BlockPos(1, 0, 2);

        assertEquals(BlueprintRotation.rotateOffset(local, 3, 5, 1),
                DailyLifeService.rotateLocalOffset(building, def, local));
        assertEquals(new BlockPos(2, 0, 1), DailyLifeService.rotateLocalOffset(building, def, local));

        Vec3i rotatedExtents = DailyLifeService.rotatedFootprintExtents(building, def);
        assertEquals(5, rotatedExtents.getX());
        assertEquals(1, rotatedExtents.getY());
        assertEquals(3, rotatedExtents.getZ());

        BuildingInstance unrotated = building.withRotation(0);
        Vec3i extents = DailyLifeService.rotatedFootprintExtents(unrotated, def);
        assertEquals(3, extents.getX());
        assertEquals(5, extents.getZ());
        assertEquals(local, DailyLifeService.rotateLocalOffset(unrotated, def, local));

        BuildingInstance rotatedTwice = building.withRotation(2);
        assertEquals(new BlockPos(1, 0, 2),
                DailyLifeService.rotateLocalOffset(rotatedTwice, def, local));
        assertEquals(0, building.withRotation(4).rotation());
    }
}
