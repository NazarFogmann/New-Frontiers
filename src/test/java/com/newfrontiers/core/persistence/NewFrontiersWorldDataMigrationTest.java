// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.FarmRecord;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.diplomacy.DiplomaticEvent;
import com.newfrontiers.diplomacy.DiplomaticEventType;
import com.newfrontiers.diplomacy.ReputationKey;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.infrastructure.InfrastructureCategory;
import com.newfrontiers.infrastructure.InfrastructureProject;
import com.newfrontiers.infrastructure.InfrastructureProjectStatus;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Real fixture tests for the Phase 1 (schema 1) -> Phase 2 (schema 2) migration. */
class NewFrontiersWorldDataMigrationTest {
    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(
                UUID.randomUUID(), name, "north_american", "new_world_union",
                Level.OVERWORLD, new BlockPos(100, 64, -200), SettlementStage.VILLAGE, 12, 4200L);
    }

    private static CompoundTag v1Root(SettlementRecord... settlements) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 1);
        ListTag list = new ListTag();
        for (SettlementRecord settlement : settlements) {
            list.add(settlement.toTag());
        }
        root.put("settlements", list);
        root.put("rejected", new ListTag());
        return root;
    }

    private static CompoundTag quarantinedSettlementTag() {
        CompoundTag bad = settlement("Quarantined").toTag();
        bad.putString("stage", "future_stage");
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("record", bad);
        wrapper.putString("reason", "unknown stage");
        return wrapper;
    }

    @Test
    void emptyV1MigratesToCurrentSchemaWithEmptyRegistries() {
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(), null);

        assertTrue(loaded.isWritable());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(1, loaded.migratedFromVersion());
        assertEquals(0, loaded.settlementCount());
        assertEquals(0, loaded.npcCount());
        assertEquals(0, loaded.economies().size());
        assertTrue(loaded.isDirty(), "migration must persist the new representation");
    }

    @Test
    void oneSettlementMigratesWithoutChangingFields() {
        SettlementRecord original = settlement("Alpha");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(original), null);

        assertEquals(1, loaded.settlementCount());
        assertEquals(original, loaded.get(original.id()).orElseThrow());
        assertEquals(1, loaded.economies().size());
        assertNotNull(loaded.economy(original.id()).orElseThrow().ledger());
        assertEquals(2, loaded.economy(original.id()).orElseThrow().rules().size());
        assertTrue(loaded.isDirty());
    }

    @Test
    void multipleSettlementsKeepIdentityAndGetDefaultEconomies() {
        SettlementRecord first = settlement("Alpha");
        SettlementRecord second = settlement("Beta");
        SettlementRecord third = settlement("Gamma");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1Root(first, second, third), null);

        assertEquals(3, loaded.settlementCount());
        assertEquals(first, loaded.get(first.id()).orElseThrow());
        assertEquals(second, loaded.get(second.id()).orElseThrow());
        assertEquals(third, loaded.get(third.id()).orElseThrow());
        assertEquals(3, loaded.economies().size());
        assertEquals(3, loaded.economies().stream().map(e -> e.settlementId()).distinct().count());
    }

    @Test
    void quarantineIsPreservedByMigration() {
        SettlementRecord valid = settlement("Valid");
        CompoundTag root = v1Root(valid);
        ((ListTag) root.get("rejected")).add(quarantinedSettlementTag());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertEquals("unknown stage", loaded.rejectedRecords().getFirst().reason());
        assertEquals("future_stage",
                loaded.rejectedRecords().getFirst().tag().getString("stage"));
    }

    @Test
    void invalidSettlementBecomesQuarantinedDuringMigration() {
        SettlementRecord valid = settlement("Valid");
        CompoundTag bad = settlement("Bad").toTag();
        bad.putString("stage", "not_a_stage");
        CompoundTag root = v1Root(valid);
        ((ListTag) root.get("settlements")).add(bad);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().getFirst().reason().contains("stage"));
    }

    @Test
    void migratedV2RoundTripsWithoutRepeatingMigration() {
        SettlementRecord original = settlement("Stable");
        NewFrontiersWorldData first = NewFrontiersWorldData.load(v1Root(original), null);
        CompoundTag saved = first.save(new CompoundTag(), null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));

        NewFrontiersWorldData second = NewFrontiersWorldData.load(saved, null);
        assertFalse(second.wasMigrated());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, second.schemaVersion());
        assertEquals(1, second.settlementCount());
        assertEquals(original, second.get(original.id()).orElseThrow());
        assertEquals(1, second.economies().size());

        CompoundTag savedAgain = second.save(new CompoundTag(), null);
        NewFrontiersWorldData third = NewFrontiersWorldData.load(savedAgain, null);
        assertFalse(third.wasMigrated());
        assertEquals(1, third.settlementCount());
        assertEquals(1, third.economies().size());
    }

    @Test
    void migrationIsIdempotentForExistingEconomyList() {
        SettlementRecord original = settlement("Stable");
        CompoundTag v1 = v1Root(original);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v1, null);
        CompoundTag v2 = loaded.save(new CompoundTag(), null);
        v2.putInt("schemaVersion", 1); // simulate a retry of the migration transform
        NewFrontiersWorldData retried = NewFrontiersWorldData.load(v2, null);

        assertEquals(1, retried.settlementCount());
        assertEquals(1, retried.economies().size());
        assertEquals(original.id(), retried.economies().getFirst().settlementId());
    }

    @Test
    void schema8MigratesTo9PreservingRailwayStateAndAddingEmptyExpansionStores() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Phase Eight");
        data.add(settlement);
        Waypoint a = new Waypoint(java.util.UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(1, 64, 1),
                settlement.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint b = new Waypoint(java.util.UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(9, 64, 1),
                settlement.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        data.addRailwayStation(new com.newfrontiers.railway.RailwayStation(java.util.UUID.randomUUID(),
                settlement.id(), a.id(), java.util.UUID.randomUUID(), Level.OVERWORLD, a.position(),
                com.newfrontiers.railway.RailwayStationRole.SOURCE,
                com.newfrontiers.railway.RailwayStationStatus.VALID, 1L, 1L, "test"));
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 8);
        root.remove("railwayRoutes");
        root.remove("railwaySegments");
        root.remove("railwayFunding");
        root.remove("railwayCrews");
        root.remove("railwayConstruction");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(8, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlement.id()).orElseThrow());
        assertEquals(1, loaded.railwayStations().size());
        assertTrue(loaded.railwayRouteDecisions().isEmpty());
        assertTrue(loaded.railwaySegments().isEmpty());
        assertTrue(loaded.railwayFundingReservations().isEmpty());
        assertTrue(loaded.railwayCrews().isEmpty());
        assertTrue(loaded.railwayConstructionProjects().isEmpty());
    }

    @Test
    void schema9MigratesTo10PreservingRailwayStateAndAddingSurveyStore() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Phase Nine");
        data.add(settlement);
        Waypoint a = new Waypoint(java.util.UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(1, 64, 1),
                settlement.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint b = new Waypoint(java.util.UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(9, 64, 1),
                settlement.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        java.util.UUID decisionId = java.util.UUID.randomUUID();
        data.addRailwayRouteDecision(new com.newfrontiers.railway.RailwayRouteDecision(decisionId, a.id(), b.id(),
                Level.OVERWORLD, a.position(), b.position(), java.util.List.of(), "", java.util.Map.of(), 1, 1L,
                com.newfrontiers.railway.RailwayRouteStatus.APPROVED, "test"));
        data.addRailwaySegment(new com.newfrontiers.railway.RailwaySegment(java.util.UUID.randomUUID(), decisionId,
                a.id(), b.id(), Level.OVERWORLD, com.newfrontiers.railway.RailwaySegmentKind.TRACK,
                com.newfrontiers.railway.RailwaySegmentStatus.PLANNED,
                java.util.List.of(a.position(), b.position()), 8, 0, 0, 0, 1L, 1L, "test"));
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 9);
        root.remove("railwayStationSurveys");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(9, loaded.migratedFromVersion());
        assertEquals(1, loaded.railwayRouteDecisions().size());
        assertEquals(1, loaded.railwaySegments().size());
        assertTrue(loaded.railwayStationSurveys().isEmpty());
    }

    @Test
    void futureSchemaStillWinsOverMigration() {
        CompoundTag root = v1Root(settlement("Future"));
        root.putInt("schemaVersion", NewFrontiersWorldData.CURRENT_SCHEMA_VERSION + 1);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);

        assertFalse(loaded.isWritable());
        assertFalse(loaded.wasMigrated());
        assertTrue(loaded.loadError().contains("future schema"));
    }

    @Test
    void schema2MigratesThrough3ToCurrentPreservingState() throws Exception {
        SettlementRecord settlement = settlement("Economy Town");
        UUID settlementId = settlement.id();
        NpcRecord npc = new NpcRecord(
                UUID.randomUUID(), settlementId, "Worker", "north_american", "new_world_union",
                "newfrontiers:farmer", Level.OVERWORLD, new BlockPos(1, 64, 2), null,
                NpcNeeds.initial().with(com.newfrontiers.npc.NpcNeed.FOOD, 55),
                NpcLifeState.ALIVE, UUID.randomUUID(), 777L);
        SettlementEconomy economy = SettlementEconomy.createDefault(settlementId);
        ItemResource wheat = ItemResource.parse("minecraft:wheat");
        economy.ledger().add(wheat, 12);
        economy.ledger().reserve(wheat, 3);
        UUID transactionId = UUID.randomUUID();
        economy.ledger().applyTransaction(transactionId,
                java.util.Map.of(wheat, 2L),
                java.util.Map.of(ItemResource.parse("minecraft:bread"), 1L));

        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 2);
        ListTag settlements = new ListTag();
        settlements.add(settlement.toTag());
        root.put("settlements", settlements);
        ListTag npcs = new ListTag();
        npcs.add(npc.toTag());
        root.put("npcs", npcs);
        ListTag economies = new ListTag();
        economies.add(economy.toTag());
        root.put("economies", economies);
        root.put("rejected", new ListTag());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(2, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlementId).orElseThrow());
        assertEquals(npc, loaded.npc(npc.id()).orElseThrow());
        SettlementEconomy loadedEconomy = loaded.economy(settlementId).orElseThrow();
        assertEquals(10, loadedEconomy.ledger().balance(wheat));
        assertEquals(3, loadedEconomy.ledger().reserved(wheat));
        assertEquals(1, loadedEconomy.ledger().balance(ItemResource.parse("minecraft:bread")));
        assertEquals(0, loaded.diplomacyRelations().size());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema3MigratesTo4PreservingDiplomacyAndAddingEmptyConstructionState() {
        SettlementRecord settlement = settlement("Diplomatic Town");
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 3);
        ListTag settlements = new ListTag();
        settlements.add(settlement.toTag());
        root.put("settlements", settlements);
        root.put("npcs", new ListTag());
        root.put("economies", new ListTag());
        ListTag diplomacy = new ListTag();
        CompoundTag relation = new CompoundTag();
        relation.putString("a", "newfrontiers:new_world_union");
        relation.putString("b", "newfrontiers:eastern_pact");
        relation.putInt("value", -25);
        diplomacy.add(relation);
        root.put("diplomacy", diplomacy);
        root.put("rejected", new ListTag());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(3, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlement.id()).orElseThrow());
        assertEquals(1, loaded.diplomacyRelations().size());
        assertEquals(-25, loaded.diplomacyRelations().values().iterator().next());
        assertTrue(loaded.projects().isEmpty());
        assertTrue(loaded.buildings().isEmpty());
        assertTrue(loaded.farms().isEmpty());
        assertTrue(loaded.workers().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema4MigratesTo5PreservingPhase4RecordsAndAddingDiplomacyState() throws Exception {
        SettlementRecord settlement = settlement("Phase Four");
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlement.id(), "Worker",
                "newfrontiers:north_american", "newfrontiers:new_world_union",
                "newfrontiers:builder", Level.OVERWORLD, new BlockPos(1, 64, 2), null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 5L);
        ResourceLocation buildingId = ResourceLocation.parse("newfrontiers:nwu_frontier_farm");
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlement.id(),
                buildingId, Level.OVERWORLD, new BlockPos(8, 100, -4), new BlockPos(0, 100, -8),
                ProjectStatus.COMPLETED, 124, Map.of(), Map.of(), 10L, 20L, "done", 80);
        BuildingInstance building = new BuildingInstance(project.id(), settlement.id(), buildingId,
                Level.OVERWORLD, project.origin(), 20L);
        FarmRecord farm = new FarmRecord(project.id(), settlement.id(), buildingId,
                Level.OVERWORLD, project.origin(), new BlockPos(9, 103, 0),
                FarmRecord.FarmStatus.POWERED, Map.of(), 20L);
        WorkerAssignment worker = new WorkerAssignment(UUID.randomUUID(), npc.id(), project.id(),
                "builder", WorkerAssignment.Status.ASSIGNED, 20L);

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(settlement);
        data.addNpc(npc);
        data.setRelation(com.newfrontiers.politics.DiplomacyKey.of(
                ResourceLocation.parse("newfrontiers:new_world_union"),
                ResourceLocation.parse("newfrontiers:eastern_pact")), -15);
        data.addProject(project);
        data.addBuilding(building);
        data.addFarm(farm);
        data.addWorker(worker);
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 4);
        root.remove("reputation");
        root.remove("agreements");
        root.remove("conflicts");
        root.remove("diplomaticHistory");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(4, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlement.id()).orElseThrow());
        assertEquals(npc, loaded.npc(npc.id()).orElseThrow());
        assertEquals(project, loaded.project(project.id()).orElseThrow());
        assertEquals(1, loaded.buildings().size());
        assertEquals(1, loaded.farms().size());
        assertEquals(1, loaded.workers().size());
        assertEquals(1, loaded.diplomacyRelations().size());
        assertTrue(loaded.reputations().isEmpty());
        assertTrue(loaded.agreements().isEmpty());
        assertTrue(loaded.conflicts().isEmpty());
        assertTrue(loaded.diplomaticHistory().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema5MigratesTo6PreservingPhase5StateAndAddingEmptyLogisticsState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Phase Five");
        data.add(settlement);
        ResourceLocation nwu = ResourceLocation.parse("newfrontiers:new_world_union");
        ResourceLocation ecl = ResourceLocation.parse("newfrontiers:european_colonial_league");
        data.setRelation(com.newfrontiers.politics.DiplomacyKey.of(nwu, ecl), 30);
        data.setReputation(ReputationKey.of(nwu, ecl), 60);
        data.addAgreement(new DiplomaticAgreement(UUID.randomUUID(), AgreementType.TRADE_TREATY,
                Set.of(nwu, ecl), AgreementStatus.ACTIVE, AgreementTerms.tradeAll(), 1L, 2L, 0L, 0L, ""));
        data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.TRADE_DISPUTE,
                ConflictStatus.RESOLVED, nwu, Set.of(nwu, ecl), 1L, 2L, 3L, ""));
        data.addDiplomaticEvent(new DiplomaticEvent(UUID.randomUUID(),
                DiplomaticEventType.RELATION_CHANGED, "subject", Set.of(nwu, ecl), 5L, "0", "30", "test"),
                512);

        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 5);
        root.remove("waypoints");
        root.remove("networkConnections");
        root.remove("logisticsRequests");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(5, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlement.id()).orElseThrow());
        assertEquals(30, loaded.storedRelation(com.newfrontiers.politics.DiplomacyKey.of(nwu, ecl))
                .orElseThrow());
        assertEquals(60, loaded.storedReputation(ReputationKey.of(nwu, ecl)).orElseThrow());
        assertEquals(1, loaded.agreements().size());
        assertEquals(1, loaded.conflicts().size());
        assertEquals(1, loaded.diplomaticHistory().size());
        assertTrue(loaded.waypoints().isEmpty());
        assertTrue(loaded.connections().isEmpty());
        assertTrue(loaded.logisticsRequests().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema6MigratesTo7PreservingPhase6StateAndAddingEmptyInfrastructureState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Phase Six");
        data.add(settlement);
        Waypoint a = new Waypoint(java.util.UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(1, 64, 1),
                settlement.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint b = new Waypoint(java.util.UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(9, 64, 1),
                settlement.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        NetworkConnection connection = new NetworkConnection(java.util.UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, true, true, 4.0, 0, 0L, "", 2L);
        data.addConnection(connection);
        LogisticsRequest request = new LogisticsRequest(java.util.UUID.randomUUID(), a.id(), b.id(),
                ItemResource.parse("minecraft:wheat"), 4, 0, 0, 0, "console", 2L, 2L,
                LogisticsStatus.PENDING, 0, 0L, null, "");
        data.addLogisticsRequest(request);

        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 6);
        root.remove("infrastructureProjects");
        root.remove("infrastructureRecords");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(6, loaded.migratedFromVersion());
        assertEquals(a, loaded.waypoint(a.id()).orElseThrow());
        assertEquals(b, loaded.waypoint(b.id()).orElseThrow());
        assertEquals(connection, loaded.connection(connection.id()).orElseThrow());
        assertEquals(request, loaded.logisticsRequest(request.id()).orElseThrow());
        assertTrue(loaded.infrastructureProjects().isEmpty());
        assertTrue(loaded.infrastructureRecords().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema7MigratesTo8PreservingPhase7StateAndAddingEmptyRailwayState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Phase Seven");
        data.add(settlement);
        Waypoint a = new Waypoint(java.util.UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(1, 64, 1),
                settlement.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint b = new Waypoint(java.util.UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(9, 64, 1),
                settlement.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        data.addConnection(new NetworkConnection(java.util.UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, true, true, 1.0, 0, 0L, "", 1L));
        data.addLogisticsRequest(new LogisticsRequest(java.util.UUID.randomUUID(), a.id(), b.id(),
                ItemResource.parse("minecraft:wheat"), 2, 0, 0, 0, "console", 1L, 1L,
                LogisticsStatus.PENDING, 0, 0L, null, ""));
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 7);
        root.remove("railwayStations");
        root.remove("railwayTrains");
        root.remove("railwayAssignments");
        root.remove("cargoManifests");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(7, loaded.migratedFromVersion());
        assertEquals(settlement, loaded.get(settlement.id()).orElseThrow());
        assertEquals(a, loaded.waypoint(a.id()).orElseThrow());
        assertEquals(1, loaded.connections().size());
        assertEquals(1, loaded.logisticsRequests().size());
        assertTrue(loaded.railwayStations().isEmpty());
        assertTrue(loaded.railwayTrains().isEmpty());
        assertTrue(loaded.railwayAssignments().isEmpty());
        assertTrue(loaded.cargoManifests().isEmpty());
    }

    @Test
    void schema21MigratesTo22AddingEmptyLivingSettlementStores() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 21);
        for (String key : new String[] {"settlementPopulationStates", "settlementNeedsStates",
                "settlementDemandStates", "settlementMarketPriceStates", "settlementTradeRecords",
                "settlementDevelopmentRequests", "settlementEconomicHealthStates"}) {
            root.remove(key);
        }

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.wasMigrated());
        assertEquals(21, loaded.migratedFromVersion());
        assertTrue(loaded.populationStates().isEmpty());
        assertTrue(loaded.needsStates().isEmpty());
        assertTrue(loaded.demandStates().isEmpty());
        assertTrue(loaded.marketPriceStates().isEmpty());
        assertTrue(loaded.tradeRecords().isEmpty());
        assertTrue(loaded.developmentRequests().isEmpty());
        assertTrue(loaded.economicHealthStates().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void malformedV1DoesNotBecomeAnEmptyV2World() {
        CompoundTag root = v1Root(settlement("Broken"));
        root.putString("settlements", "not a list");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertEquals(1, loaded.schemaVersion()); // original version preserved
        assertEquals(0, loaded.settlementCount());
        assertEquals(1, loaded.save(new CompoundTag(), null).getInt("schemaVersion"));
    }
}
