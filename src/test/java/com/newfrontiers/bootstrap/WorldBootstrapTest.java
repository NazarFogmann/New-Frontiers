// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementPreparationLedger;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorldBootstrapTest {
    @Test
    void ledgerIdentityRoundTripsAndBlocksSatisfiedRepeats() throws Exception {
        SettlementPreparationLedger ledger = new SettlementPreparationLedger();
        String fill = SettlementPreparationLedger.key(10, 64, -20, "minecraft:cobblestone");
        String clear = SettlementPreparationLedger.key(10, 65, -20, "minecraft:air");
        assertTrue(ledger.put(fill, SettlementPreparationLedger.Status.COMPLETED, "project-a", 1));
        assertTrue(ledger.put(clear, SettlementPreparationLedger.Status.SUPERSEDED, "", 2));
        assertTrue(ledger.isSatisfied(fill));
        assertTrue(ledger.blocksRepeat(fill));
        assertTrue(ledger.isSuperseded(clear));
        assertTrue(ledger.blocksRepeat(clear));
        assertFalse(ledger.put(fill, SettlementPreparationLedger.Status.COMPLETED, "project-a", 1),
                "identical entry must be idempotent");
        assertTrue(ledger.hasCapacityFor(1));
        assertTrue(ledger.approximateJsonLength() > fill.length());

        SettlementPreparationLedger restored = SettlementPreparationLedger.fromJson(ledger.toJsonString());
        assertEquals(ledger.size(), restored.size());
        assertEquals(SettlementPreparationLedger.Status.COMPLETED, restored.status(fill));
        assertEquals("project-a", restored.entry(fill).projectId());
        assertEquals(1, restored.entry(fill).revision());
        assertEquals(SettlementPreparationLedger.Status.SUPERSEDED, restored.status(clear));
    }

    @Test
    void ledgerRejectsMalformedAndDuplicateRows() {
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson("not json"));
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson("{\"e\":{}}"));
        String duplicate = "{\"v\":1,\"e\":[[\"1|2|3|minecraft:air\",\"COMPLETED\",\"\",1],"
                + "[\"1|2|3|minecraft:air\",\"COMPLETED\",\"\",1]]}";
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson(duplicate));
        String badStatus = "{\"v\":1,\"e\":[[\"1|2|3|minecraft:air\",\"UNKNOWN\",\"\",1]]}";
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson(badStatus));
        String malformedRow = "{\"v\":1,\"e\":[42]}";
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson(malformedRow));
        String wrongVersion = "{\"v\":2,\"e\":[]}";
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson(wrongVersion));
        String missingVersion = "{\"e\":[]}";
        assertThrows(SettlementDataException.class, () -> SettlementPreparationLedger.fromJson(missingVersion));
    }

    @Test
    void ledgerProjectOutcomeUpdatesOnlyMatchingProjectAndKeepsTerminalSatisfied() {
        SettlementPreparationLedger ledger = new SettlementPreparationLedger();
        String a = SettlementPreparationLedger.key(1, 2, 3, "minecraft:cobblestone");
        String b = SettlementPreparationLedger.key(2, 2, 3, "minecraft:cobblestone");
        ledger.put(a, SettlementPreparationLedger.Status.PENDING, "p1", 1);
        ledger.put(b, SettlementPreparationLedger.Status.APPLIED, "", 1);
        assertTrue(ledger.recordProjectOutcome("p1", SettlementPreparationLedger.Status.COMPLETED));
        assertEquals(SettlementPreparationLedger.Status.COMPLETED, ledger.status(a));
        assertEquals(SettlementPreparationLedger.Status.APPLIED, ledger.status(b));
        assertFalse(ledger.recordProjectOutcome("p1", SettlementPreparationLedger.Status.COMPLETED));
    }

    @Test
    void globalPlanHasNineSlotsThreePerCanonicalFactionAndLatinRowsColumns() {
        WorldBootstrapJob job = WorldBootstrapJob.newJob(12345L, 5000, 750, 0, 0, 350, 10L);
        assertEquals(9, job.slots.size());
        Map<String, Integer> counts = new HashMap<>();
        for (WorldBootstrapJob.Slot slot : job.slots) {
            counts.merge(slot.factionId, 1, Integer::sum);
            assertNotNull(WorldBootstrapJob.CANONICAL_CULTURES.get(slot.factionId));
            assertEquals(WorldBootstrapJob.CANONICAL_CULTURES.get(slot.factionId), slot.cultureId);
            assertFalse(slot.name.isBlank());
        }
        assertEquals(3, counts.size());
        for (String faction : WorldBootstrapJob.CANONICAL_FACTIONS) {
            assertEquals(3, counts.get(faction));
        }
        for (int row = 0; row < 3; row++) {
            Set<String> rowFactions = new HashSet<>();
            for (WorldBootstrapJob.Slot slot : job.slots) if (slot.row == row) rowFactions.add(slot.factionId);
            assertEquals(3, rowFactions.size(), "each grid row must have each faction once");
        }
        for (int col = 0; col < 3; col++) {
            Set<String> colFactions = new HashSet<>();
            for (WorldBootstrapJob.Slot slot : job.slots) if (slot.col == col) colFactions.add(slot.factionId);
            assertEquals(3, colFactions.size(), "each grid column must have each faction once");
        }
        assertEquals(0, job.countPlanned());
        assertEquals(0, job.countCreated());
    }

    @Test
    void jobJsonRoundTripsAndRejectsOversizedOrWrongVersion() {
        WorldBootstrapJob job = WorldBootstrapJob.newJob(99L, 5000, 750, 10, -20, 350, 5L);
        job.slots.get(0).planned = true;
        job.slots.get(0).accepted = true;
        job.slots.get(0).centerX = -100;
        job.slots.get(0).centerZ = 200;
        job.slots.get(0).anchorX = -110;
        job.slots.get(0).anchorY = 64;
        job.slots.get(0).anchorZ = 210;
        job.slots.get(0).envelopeMinX = -200;
        job.slots.get(0).envelopeMaxX = -50;
        job.slots.get(0).envelopeMinZ = 100;
        job.slots.get(0).envelopeMaxZ = 300;
        job.slots.get(0).planHash = "abc";
        job.phase = WorldBootstrapJob.Phase.PLANNING;
        job.currentSlot = 0;
        String json = job.toJsonString();
        WorldBootstrapJob restored = WorldBootstrapJob.fromJson(json);
        assertEquals(WorldBootstrapJob.Phase.PLANNING, restored.phase);
        assertEquals(job.slots.get(0).anchorX, restored.slots.get(0).anchorX);
        assertEquals(job.slots.get(0).planHash, restored.slots.get(0).planHash);
        assertEquals(json, restored.toJsonString());

        assertThrows(IllegalArgumentException.class,
                () -> WorldBootstrapJob.fromJson(json.replace("\"version\":1", "\"version\":2")));
        String tooMany = "{\"version\":1,\"phase\":\"PREFLIGHT\",\"worldSeed\":1,\"slots\":["
                + "{\"index\":0},{\"index\":1},{\"index\":2},{\"index\":3},{\"index\":4},{\"index\":5},"
                + "{\"index\":6},{\"index\":7},{\"index\":8},{\"index\":9}]}";
        assertThrows(IllegalArgumentException.class, () -> WorldBootstrapJob.fromJson(tooMany));

        job.message = "m".repeat(5000);
        job.slots.get(0).error = "e".repeat(5000);
        String boundedJson = job.toJsonString();
        WorldBootstrapJob bounded = WorldBootstrapJob.fromJson(boundedJson);
        assertEquals(1024, bounded.message.length());
        assertEquals(512, bounded.slots.get(0).error.length());
    }

    @Test
    void worldDataPersistsBootstrapJobAndLedgerAndMigratesV27Additively() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WorldBootstrapJob job = WorldBootstrapJob.newJob(7L, 5000, 750, 0, 0, 350, 1L);
        job.slots.get(0).planned = true;
        job.slots.get(0).accepted = true;
        data.putWorldBootstrapJobJson(job.toJsonString());
        SettlementPreparationLedger ledger = new SettlementPreparationLedger();
        ledger.put(SettlementPreparationLedger.key(1, 2, 3, "minecraft:air"),
                SettlementPreparationLedger.Status.APPLIED, "", 1);
        // Ledger records require a known settlement.
        java.util.UUID id = java.util.UUID.randomUUID();
        data.add(new com.newfrontiers.settlement.SettlementRecord(id, "BootstrapTest",
                "newfrontiers:north_american", "newfrontiers:new_world_union",
                net.minecraft.world.level.Level.OVERWORLD, net.minecraft.core.BlockPos.ZERO,
                com.newfrontiers.settlement.SettlementStage.CAMP, 1, 0L));
        data.putSettlementPreparationLedgerJson(id, ledger.toJsonString());
        data.recordProtectedPlayerBlock(net.minecraft.world.level.Level.OVERWORLD,
                new net.minecraft.core.BlockPos(1, 2, 3));
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(job.toJsonString(), loaded.worldBootstrapJobJson());
        assertEquals(ledger.toJsonString(), loaded.settlementPreparationLedgerJson(id).orElse(""));
        assertTrue(loaded.protectedPlayerBlocks().stream().anyMatch(k -> k.endsWith("|1|2|3")));

        CompoundTag legacy = saved.copy();
        legacy.putInt("schemaVersion", 27);
        legacy.remove("worldBootstrapJob");
        legacy.remove("settlementPreparationLedgers");
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(legacy, null);
        assertEquals(28, migrated.schemaVersion());
        assertTrue(migrated.wasMigrated());
        assertEquals("", migrated.worldBootstrapJobJson());
        assertTrue(migrated.settlementPreparationLedgerSettlementIds().isEmpty());
        assertEquals(1, migrated.settlementCount());
        assertEquals(1, migrated.economies().size());
    }

    @Test
    void malformedBootstrapJobIsQuarantinedOnLoad() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        CompoundTag saved = data.save(new CompoundTag(), null);
        net.minecraft.nbt.CompoundTag bad = new net.minecraft.nbt.CompoundTag();
        bad.putString("json", "{\"version\":999,\"phase\":\"PLANNING\"}");
        saved.put("worldBootstrapJob", bad);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals("", loaded.worldBootstrapJobJson());
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(r -> r.reason().contains("world bootstrap job")));
    }

    @Test
    void regionCoverageDetectsMissingChunksAndPassesCompleteHeader(@TempDir Path tempDir) throws Exception {
        RegionCoverage.Result missingDir = RegionCoverage.verify(tempDir.resolve("absent"), 0, 1, 0, 1);
        assertFalse(missingDir.covered());

        byte[] header = new byte[4096];
        int[][] present = {{0, 0}, {1, 0}, {0, 1}};
        for (int[] c : present) {
            int idx = (c[0] + c[1] * 32) * 4;
            header[idx] = 0;
            header[idx + 1] = 0;
            header[idx + 2] = 1;
            header[idx + 3] = 1;
        }
        Files.write(tempDir.resolve("r.0.0.mca"), header);
        RegionCoverage.Result incomplete = RegionCoverage.verify(tempDir, 0, 1, 0, 1);
        assertFalse(incomplete.covered());
        assertEquals(4, incomplete.checkedChunks());
        assertEquals(1, incomplete.missingChunks());
        assertEquals("1,1", incomplete.firstMissing());

        int idx = (1 + 1 * 32) * 4;
        header[idx + 2] = 1;
        header[idx + 3] = 1;
        Files.write(tempDir.resolve("r.0.0.mca"), header);
        RegionCoverage.Result complete = RegionCoverage.verify(tempDir, 0, 1, 0, 1);
        assertTrue(complete.covered());
        assertEquals(0, complete.missingChunks());
    }

    @Test
    void canonicalFactionConstantsMatchRegistryIds() {
        assertEquals(3, WorldBootstrapJob.CANONICAL_FACTIONS.size());
        assertEquals(WorldBootstrapJob.NEW_WORLD_UNION,
                com.newfrontiers.politics.PoliticalRegistry.NEW_WORLD_UNION.toString());
        assertEquals(WorldBootstrapJob.EUROPEAN_COLONIAL_LEAGUE,
                com.newfrontiers.politics.PoliticalRegistry.EUROPEAN_COLONIAL_LEAGUE.toString());
        assertEquals(WorldBootstrapJob.EASTERN_PACT,
                com.newfrontiers.politics.PoliticalRegistry.EASTERN_PACT.toString());
        assertEquals("newfrontiers:north_american", WorldBootstrapJob.CANONICAL_CULTURES.get(
                WorldBootstrapJob.NEW_WORLD_UNION));
        assertEquals("newfrontiers:european", WorldBootstrapJob.CANONICAL_CULTURES.get(
                WorldBootstrapJob.EUROPEAN_COLONIAL_LEAGUE));
        assertEquals("newfrontiers:chinese", WorldBootstrapJob.CANONICAL_CULTURES.get(
                WorldBootstrapJob.EASTERN_PACT));
    }
}
