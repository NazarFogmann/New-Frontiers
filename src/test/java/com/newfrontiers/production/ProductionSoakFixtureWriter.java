// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Writes a disposable dedicated-server soak fixture only when explicitly requested. */
class ProductionSoakFixtureWriter {
    private static final String UNION = "newfrontiers:new_world_union";
    private static final ResourceLocation NORTH_AMERICAN =
            ResourceLocation.parse("newfrontiers:north_american");

    @Test
    void writeFixtureWhenRequested() throws Exception {
        if (!"1".equals(System.getenv("NF_WRITE_SOAK_FIXTURE"))) {
            return;
        }
        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        List<ProductionDefinition> definitions = registry.definitions();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID owner = UUID.nameUUIDFromBytes("soak-fixture-town".getBytes(StandardCharsets.UTF_8));
        data.add(new SettlementRecord(owner, "ScaleFixtureTown", NORTH_AMERICAN.toString(), UNION,
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.TOWN, 1000, 1L));
        data.ensureEconomy(owner);
        List<Long> cells = new ArrayList<>();
        for (int cx = 58; cx <= 96; cx++) {
            for (int cz = 58; cz <= 96; cz++) cells.add(FactionTerritory.chunkKey(cx, cz));
        }
        UUID territoryId = UUID.nameUUIDFromBytes("soak-fixture-territory".getBytes(StandardCharsets.UTF_8));
        data.putFactionTerritory(new FactionTerritory(territoryId, UNION,
                Level.OVERWORLD.location().toString(), cells, 1L, 0L, 0L, true, "soak-fixture"));

        int npcIndex = 0;
        int siteCount = 64;
        int workersTotal = 0;
        for (int i = 0; i < siteCount; i++) {
            ProductionDefinition def = definitions.get(i % definitions.size());
            ResourceLocation buildingId = def.allowedBuildingIds().getFirst();
            List<BlockPos> bedHeads = bedHeadOffsets(buildingId);
            BlockPos origin = new BlockPos(1000 + (i % 8) * 64, 64, 1000 + (i / 8) * 64);
            UUID siteId = UUID.nameUUIDFromBytes(("soak-site:" + i).getBytes(StandardCharsets.UTF_8));
            int desired = Math.min(4, Math.min(def.workplaceJobs(), def.dormitoryCapacity()));
            desired = Math.min(desired, bedHeads.size());
            List<UUID> workers = new ArrayList<>();
            for (int w = 0; w < desired; w++) {
                UUID npcId = UUID.nameUUIDFromBytes(("soak-npc:" + npcIndex++)
                        .getBytes(StandardCharsets.UTF_8));
                data.addNpc(new NpcRecord(npcId, owner, "Soak Worker " + npcIndex, NORTH_AMERICAN.toString(),
                        UNION, def.professionId().toString(), Level.OVERWORLD, origin, origin,
                        NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L));
                BlockPos bed = origin.offset(bedHeads.get(w).getX(), bedHeads.get(w).getY(),
                        bedHeads.get(w).getZ());
                data.putBedReservation(new BedReservationRecord(
                        UUID.nameUUIDFromBytes(("soak-bed:" + npcId).getBytes(StandardCharsets.UTF_8)),
                        npcId, owner, Level.OVERWORLD.location().toString(), bed, 1, true, 0L));
                workers.add(npcId);
                workersTotal++;
            }
            data.addProductionSite(new ProductionSiteRecord(siteId, def.id(),
                    Level.OVERWORLD.location().toString(), origin, buildingId, 0, UNION, owner,
                    NORTH_AMERICAN.toString(), ProductionSiteRecord.Status.ACTIVE, 1, 1, "",
                    workers, def.dormitoryCapacity(), def.workplaceJobs(), def.storageCapacity(),
                    Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "scale soak fixture"));
        }
        // Pad to 1000 seeded NPC identities with living settlement residents.
        while (npcIndex < 1000) {
            UUID npcId = UUID.nameUUIDFromBytes(("soak-npc:" + npcIndex++)
                    .getBytes(StandardCharsets.UTF_8));
            data.addNpc(new NpcRecord(npcId, owner, "Soak Citizen " + npcIndex,
                    NORTH_AMERICAN.toString(), UNION, "", Level.OVERWORLD, new BlockPos(0, 64, 0),
                    null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L));
        }
        Path out = Path.of("build", "soak_fixture", "newfrontiers_world.dat");
        Files.createDirectories(out.getParent());
        CompoundTag tag = data.save(new CompoundTag(), null);
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("data", tag);
        try (var stream = Files.newOutputStream(out)) {
            NbtIo.writeCompressed(wrapper, stream);
        }
        System.out.println("SOAK_FIXTURE_WRITTEN npc=" + npcIndex + " sites=" + siteCount
                + " workers=" + workersTotal + " path=" + out.toAbsolutePath());
    }

    private static List<BlockPos> bedHeadOffsets(ResourceLocation buildingId) throws Exception {
        String path = "/data/newfrontiers/buildings/" + buildingId.getPath() + ".json";
        try (InputStream stream = ProductionSoakFixtureWriter.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("missing building resource " + path);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            JsonArray operations = root.getAsJsonObject("structure").getAsJsonArray("operations");
            List<BlockPos> heads = new ArrayList<>();
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (var element : operations) {
                JsonObject op = element.getAsJsonObject();
                String block = op.get("block").getAsString();
                if (!block.contains("part=head") || !block.contains("_bed")) continue;
                JsonArray from = op.getAsJsonArray("from");
                JsonArray to = op.getAsJsonArray("to");
                for (int x = from.get(0).getAsInt(); x <= to.get(0).getAsInt(); x++) {
                    for (int y = from.get(1).getAsInt(); y <= to.get(1).getAsInt(); y++) {
                        for (int z = from.get(2).getAsInt(); z <= to.get(2).getAsInt(); z++) {
                            if (seen.add(BlockPos.asLong(x, y, z))) heads.add(new BlockPos(x, y, z));
                        }
                    }
                }
            }
            heads.sort((BlockPos a, BlockPos b) -> {
                int cmp = Integer.compare(a.getY(), b.getY());
                if (cmp != 0) return cmp;
                cmp = Integer.compare(a.getX(), b.getX());
                return cmp != 0 ? cmp : Integer.compare(a.getZ(), b.getZ());
            });
            return heads;
        }
    }
}
