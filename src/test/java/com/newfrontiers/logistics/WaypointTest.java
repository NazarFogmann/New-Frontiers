// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class WaypointTest {
    private static final ItemResource WHEAT = ItemResource.of(ResourceLocation.parse("minecraft:wheat"));

    private static Waypoint waypoint(String name, BlockPos position, WaypointCategory category) {
        return new Waypoint(UUID.randomUUID(), name, Level.OVERWORLD, position, null, category, true,
                10L, 10L, "");
    }

    private static NewFrontiersWorldData dataWithSettlement() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(UUID.randomUUID(), "Test Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        return data;
    }

    private static UUID settlementId(NewFrontiersWorldData data) {
        return data.settlements().getFirst().id();
    }

    @Test
    void validWaypointRoundTripsThroughTag() throws Exception {
        Waypoint original = new Waypoint(UUID.randomUUID(), "Granary", Level.OVERWORLD,
                new BlockPos(10, 70, -20), null, WaypointCategory.STORAGE, false, 5L, 9L, "dry storage");
        Waypoint restored = Waypoint.fromTag(original.toTag());

        assertEquals(original, restored);
        assertEquals(Level.OVERWORLD, restored.dimension());
    }

    @Test
    void invalidNamesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> waypoint(" ", BlockPos.ZERO, WaypointCategory.GENERIC));
        assertThrows(IllegalArgumentException.class,
                () -> waypoint(" leading", BlockPos.ZERO, WaypointCategory.GENERIC));
        assertThrows(IllegalArgumentException.class,
                () -> waypoint("bad\nname", BlockPos.ZERO, WaypointCategory.GENERIC));
        assertThrows(IllegalArgumentException.class,
                () -> waypoint("x".repeat(Waypoint.MAX_NAME_LENGTH + 1), BlockPos.ZERO,
                        WaypointCategory.GENERIC));
        assertThrows(NullPointerException.class,
                () -> new Waypoint(UUID.randomUUID(), "x", null, BlockPos.ZERO, null,
                        WaypointCategory.GENERIC, true, 0L, 0L, ""));
    }

    @Test
    void invalidPositionsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> waypoint("Too Low", new BlockPos(0, Waypoint.MIN_SANITY_Y - 1, 0),
                        WaypointCategory.GENERIC));
        assertThrows(IllegalArgumentException.class,
                () -> waypoint("Too High", new BlockPos(0, Waypoint.MAX_SANITY_Y + 1, 0),
                        WaypointCategory.GENERIC));
        assertThrows(IllegalArgumentException.class,
                () -> waypoint("Far", new BlockPos(Waypoint.MAX_HORIZONTAL + 1, 64, 0),
                        WaypointCategory.GENERIC));
    }

    @Test
    void unknownCategoryIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> WaypointCategory.parse("not_a_category"));
        assertEquals(WaypointCategory.STORAGE, WaypointCategory.parse("storage"));
    }

    @Test
    void fromTagRejectsMalformedRecords() {
        CompoundTag tag = waypoint("Storage", BlockPos.ZERO, WaypointCategory.STORAGE).toTag();
        tag.putString("category", "not_a_category");
        assertThrows(SettlementDataException.class, () -> Waypoint.fromTag(tag));

        CompoundTag dimensionTag = waypoint("Storage", BlockPos.ZERO, WaypointCategory.STORAGE).toTag();
        dimensionTag.putString("dimension", "not a dimension");
        assertThrows(SettlementDataException.class, () -> Waypoint.fromTag(dimensionTag));
    }

    @Test
    void serviceCreatesUpdatesEnablesDisablesAndRemoves() throws Exception {
        NewFrontiersWorldData data = dataWithSettlement();
        WaypointService service = WaypointService.forData(data);
        Waypoint created = service.create("Depot", Level.OVERWORLD, new BlockPos(4, 64, 4),
                settlementId(data), WaypointCategory.STORAGE, 20L);

        assertEquals(1, service.count());
        assertEquals(created, service.get(created.id()).orElseThrow());
        assertTrue(created.enabled());

        Waypoint renamed = service.update(created.id(), "Main Depot", WaypointCategory.TRANSPORT_INTERCHANGE,
                settlementId(data), "renamed", 30L);
        assertEquals("Main Depot", renamed.name());
        assertEquals(WaypointCategory.TRANSPORT_INTERCHANGE, renamed.category());
        assertEquals(30L, renamed.modifiedTick());

        Waypoint disabled = service.setEnabled(created.id(), false, 40L);
        assertFalse(disabled.enabled());
        Waypoint enabled = service.setEnabled(created.id(), true, 50L);
        assertTrue(enabled.enabled());

        Waypoint removed = service.remove(created.id());
        assertEquals(created.id(), removed.id());
        assertEquals(0, service.count());
    }

    @Test
    void duplicateIdentityIsRejectedButDifferentCategoriesAreAllowed() throws Exception {
        NewFrontiersWorldData data = dataWithSettlement();
        WaypointService service = WaypointService.forData(data);
        UUID settlement = settlementId(data);
        service.create("Store", Level.OVERWORLD, new BlockPos(1, 64, 1), settlement,
                WaypointCategory.STORAGE, 0L);

        assertThrows(SettlementDataException.class, () -> service.create("Store Again", Level.OVERWORLD,
                new BlockPos(1, 64, 1), settlement, WaypointCategory.STORAGE, 0L));
        Waypoint production = service.create("Workshop", Level.OVERWORLD, new BlockPos(1, 64, 1),
                settlement, WaypointCategory.PRODUCTION, 0L);
        assertTrue(service.get(production.id()).isPresent());
    }

    @Test
    void unknownSettlementReferenceIsRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService service = WaypointService.forData(data);
        assertThrows(SettlementDataException.class, () -> service.create("Orphan", Level.OVERWORLD,
                BlockPos.ZERO, UUID.randomUUID(), WaypointCategory.GENERIC, 0L));
        assertEquals(0, service.count());
    }

    @Test
    void removalIsRejectedWhileConnectionsOrRequestsReferenceTheWaypoint() throws Exception {
        NewFrontiersWorldData data = dataWithSettlement();
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 100L);

        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        NetworkConnection connection = network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L,
                true, "", 0L);

        assertThrows(SettlementDataException.class, () -> waypoints.remove(a.id()));
        network.disconnect(connection.id());
        waypoints.remove(a.id());
        assertEquals(1, waypoints.count());

        Waypoint c = waypoints.create("C", Level.OVERWORLD, new BlockPos(20, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        LogisticsRequest request = logistics.create(b.id(), c.id(), WHEAT, 4, "console");
        assertThrows(SettlementDataException.class, () -> waypoints.remove(b.id()));
        logistics.cancel(request.id(), "test");
        waypoints.remove(b.id());
        assertEquals(1, waypoints.count());
    }

    @Test
    void settlementRemovalCascadesLogisticsRecords() throws Exception {
        NewFrontiersWorldData data = dataWithSettlement();
        UUID settlement = settlementId(data);
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 1L);

        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), settlement,
                WaypointCategory.STORAGE, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(8, 64, 0), settlement,
                WaypointCategory.PRODUCTION, 0L);
        network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L);
        logistics.create(a.id(), b.id(), WHEAT, 4, "settlement:" + settlement);

        data.remove(settlement);

        assertTrue(data.waypoints().isEmpty());
        assertTrue(data.connections().isEmpty());
        assertTrue(data.logisticsRequests().isEmpty());
    }

    @Test
    void filtersByDimensionCategoryAndEnabledState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService service = WaypointService.forData(data);
        Waypoint overworld = service.create("Overworld", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        service.create("Nether", Level.NETHER, new BlockPos(0, 64, 0), null,
                WaypointCategory.STORAGE, 0L);
        service.setEnabled(overworld.id(), false, 1L);

        assertEquals(1, service.filter("minecraft:overworld", null, null).size());
        assertEquals(1, service.filter(null, WaypointCategory.STORAGE, null).size());
        assertEquals(1, service.filter(null, null, false).size());
        assertEquals(0, service.filter("minecraft:overworld", null, true).size());
    }
}
