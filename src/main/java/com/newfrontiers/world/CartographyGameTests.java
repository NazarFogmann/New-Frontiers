// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.cartography.MapCodec;
import com.newfrontiers.cartography.MapMarker;
import com.newfrontiers.cartography.MapSnapshot;
import com.newfrontiers.cartography.MapSnapshotBuilder;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTests for Generation 2.5 authoritative cartography. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class CartographyGameTests {
    private CartographyGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void cartographyTerritorySnapshotAndBoundaryRoundTrip(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        FactionTerritory a = new FactionTerritory(idA, "newfrontiers:new_world_union", "minecraft:overworld",
                List.of(FactionTerritory.chunkKey(0, 0), FactionTerritory.chunkKey(1, 0)),
                1L, 0L, 0L, true, "gametest");
        FactionTerritory b = new FactionTerritory(idB, "newfrontiers:eastern_pact", "minecraft:overworld",
                List.of(FactionTerritory.chunkKey(2, 0)), 1L, 0L, 0L, true, "gametest");
        data.putFactionTerritory(a);
        data.putFactionTerritory(b);
        Map<Long, String> owners = TerritoryBoundary.ownershipMap(data.factionTerritories(), "minecraft:overworld");
        List<TerritoryBoundary.Segment> segments = TerritoryBoundary.boundarySegments(owners);
        if (segments.stream().anyMatch(s -> s.ownerFactionId().equals(a.ownerFactionId())
                && s.minBlockX() == 16 && s.maxBlockX() == 16)) {
            helper.fail("same-faction internal boundary was emitted");
            return;
        }
        if (segments.stream().noneMatch(s -> s.minBlockX() == 32 && s.maxBlockX() == 32
                && b.ownerFactionId().equals(s.ownerFactionId())
                && a.ownerFactionId().equals(s.neighborFactionId()))) {
            helper.fail("inter-faction boundary missing between adjacent territories");
            return;
        }
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        MapSnapshot decoded = MapCodec.decodeSnapshot(encoded);
        if (decoded.territories().size() != 2 || decoded.revision() != data.mapRevision()) {
            helper.fail("snapshot did not round-trip authoritative territory and revision");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void cartographyMarkerLifecycleAndSchemaPersistence(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID activeId = UUID.randomUUID();
        UUID destroyedId = UUID.randomUUID();
        data.add(new SettlementRecord(activeId, "MapActive", "newfrontiers:north_american",
                "newfrontiers:new_world_union", net.minecraft.world.level.Level.OVERWORLD,
                new BlockPos(64, 70, 80), SettlementStage.TOWN, 1, 0L));
        data.add(new SettlementRecord(destroyedId, "MapDestroyed", "newfrontiers:north_american",
                "newfrontiers:new_world_union", net.minecraft.world.level.Level.OVERWORLD,
                new BlockPos(128, 70, 160), SettlementStage.CAMP, 1, 0L));
        data.putLifecycle(new SettlementLifecycleRecord(destroyedId, SettlementLifecycleState.DESTROYED,
                0, 1, 0, null, UUID.randomUUID(), 10L, 10L, "destroyed in test"));
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        if (snapshot.markers().size() != 1) {
            helper.fail("destroyed settlement marker remained active: " + snapshot.markers().size());
            return;
        }
        MapMarker marker = snapshot.markers().get(0);
        if (!marker.settlementId().equals(activeId) || !marker.name().equals("MapActive")) {
            helper.fail("active marker metadata mismatch");
            return;
        }
        CompoundTag root = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        if (loaded.schemaVersion() != NewFrontiersWorldData.CURRENT_SCHEMA_VERSION || !loaded.isSettlementActive(activeId)
                || loaded.isSettlementActive(destroyedId) || loaded.mapRevision() != data.mapRevision()) {
            helper.fail("current schema cartography persistence failed: " + loaded.schemaVersion());
            return;
        }
        helper.succeed();
    }
}
