// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.production.ProductionRegistry;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ProductionMapMarkerTest {
    private static final ResourceLocation LAVA_LAKE = ResourceLocation.parse("newfrontiers:lava_lake");
    private static final ResourceLocation BUILDING = ResourceLocation.parse("newfrontiers:lava_lake_nwu");

    private static ProductionSiteRecord site(UUID id, UUID owner, ProductionSiteRecord.Status status,
            String faction, BlockPos pos, Map<String, Long> ignored) {
        return new ProductionSiteRecord(id, LAVA_LAKE, Level.OVERWORLD.location().toString(), pos,
                BUILDING, 0, faction, owner, "newfrontiers:north_american", status, 1, 1, "",
                List.of(), 4, 4, 512L, Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "test");
    }

    @Test
    void productionSitesAppearInAuthoritativeMapSnapshotWithTypeOwnerAndStatus() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        data.add(new SettlementRecord(settlementId, "Map Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(100, 64, 100),
                SettlementStage.VILLAGE, 3, 1L));
        UUID activeId = UUID.randomUUID();
        UUID damagedId = UUID.randomUUID();
        UUID hiddenId = UUID.randomUUID();
        UUID legacyId = UUID.randomUUID();
        data.addProductionSite(site(activeId, settlementId, ProductionSiteRecord.Status.ACTIVE,
                "newfrontiers:new_world_union", new BlockPos(200, 64, 200), Map.of()));
        data.addProductionSite(site(damagedId, settlementId, ProductionSiteRecord.Status.DAMAGED,
                "newfrontiers:new_world_union", new BlockPos(220, 64, 220), Map.of()));
        data.addProductionSite(site(hiddenId, settlementId, ProductionSiteRecord.Status.QUARANTINED,
                "newfrontiers:new_world_union", new BlockPos(240, 64, 240), Map.of()));
        data.addProductionSite(site(legacyId, settlementId, ProductionSiteRecord.Status.LEGACY_DISABLED,
                "newfrontiers:new_world_union", new BlockPos(260, 64, 260), Map.of()));
        long revisionBefore = data.mapRevision();
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        List<MapMarker> production = snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_PRODUCTION.equals(marker.category())).toList();
        assertEquals(2, production.size(), "quarantined/legacy records are never exposed as active facilities");
        MapMarker active = production.stream().filter(m -> m.x() == 200).findFirst().orElseThrow();
        assertEquals("newfrontiers:new_world_union", active.factionId());
        assertFalse(active.factionName().isBlank());
        assertEquals(LAVA_LAKE.toString(), active.stage());
        assertEquals("ACTIVE", active.lifecycleState());
        assertTrue(active.name().toLowerCase().contains("lava lake"));
        assertTrue(active.tooltip().contains("type=" + LAVA_LAKE));
        assertTrue(active.tooltip().contains("status=ACTIVE"));
        MapMarker damaged = production.stream().filter(m -> m.x() == 220).findFirst().orElseThrow();
        assertEquals("DAMAGED", damaged.lifecycleState());
        assertTrue(snapshot.markers().stream().anyMatch(m -> m.settlementId().equals(settlementId)));

        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        MapSnapshot decoded = MapCodec.decodeSnapshot(encoded);
        assertEquals(snapshot.markers().size(), decoded.markers().size());
        assertEquals(2, decoded.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_PRODUCTION.equals(marker.category())).count());
        assertEquals(active, decoded.markers().stream()
                .filter(marker -> marker.settlementId().equals(active.settlementId())).findFirst().orElseThrow());

        // Capture/reassignment updates the marker and bumps the map revision.
        data.updateProductionSite(site(activeId, settlementId, ProductionSiteRecord.Status.ACTIVE,
                "newfrontiers:eastern_pact", new BlockPos(200, 64, 200), Map.of()));
        assertTrue(data.mapRevision() > revisionBefore);
        MapSnapshot captured = MapSnapshotBuilder.build(data);
        MapMarker capturedMarker = captured.markers().stream()
                .filter(m -> m.settlementId().equals(active.settlementId())).findFirst().orElseThrow();
        assertEquals("newfrontiers:eastern_pact", capturedMarker.factionId());
        MapDelta delta = MapCodec.diff(snapshot, captured);
        assertTrue(delta.changedMarkers().stream()
                .anyMatch(marker -> marker.settlementId().equals(active.settlementId())));

        // Deletion removes the marker from subsequent snapshots.
        data.removeProductionSite(activeId);
        MapSnapshot afterDelete = MapSnapshotBuilder.build(data);
        assertTrue(afterDelete.markers().stream()
                .noneMatch(marker -> marker.settlementId().equals(active.settlementId())));
        assertNotNull(ProductionRegistry.current());
    }
}
