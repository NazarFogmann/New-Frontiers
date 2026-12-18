// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MilitarySupportTest {
    private static final String FACTION_A = "newfrontiers:new_world_union";
    private static final String FACTION_B = "newfrontiers:eastern_pact";

    @BeforeAll
    static void bootstrap() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class, List.class,
                        Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(), Map.of()));
            }
            SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final class FakeAdapter implements SuperbWarfareAdapter {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public List<String> autoAimTowerTypes() {
            return List.of();
        }

        @Override
        public Optional<AssetSnapshot> spawnAutoAimTower(net.minecraft.server.level.ServerLevel level,
                BlockPos pos, UUID ownerPlayerId, String preferredType) {
            return Optional.empty();
        }

        @Override
        public Optional<AssetSnapshot> inspect(net.minecraft.server.level.ServerLevel level,
                UUID entityId) {
            return Optional.empty();
        }

        @Override
        public Optional<AssetSnapshot> inspectEntity(Entity entity) {
            return Optional.empty();
        }

        @Override
        public boolean isSuperbWarfareEntity(Entity entity) {
            return false;
        }

        @Override
        public boolean isAmmunitionItem(ItemStack stack) {
            return false;
        }
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, String faction,
            int x) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", faction, Level.OVERWORLD, new BlockPos(x, 64, 0),
                SettlementStage.TOWN, 1, 0L);
        data.add(record);
        data.ensureEconomy(record.id());
        return record;
    }

    private static MilitaryOrganization org(NewFrontiersWorldData data, SettlementRecord settlement,
            String name) throws Exception {
        MilitaryOrganization org = new MilitaryOrganization(UUID.randomUUID(), settlement.id(),
                settlement.blocId(), name, "GARRISON", "ACTIVE", 0L, 0L, "test");
        data.addMilitaryOrganization(org);
        return org;
    }

    private static MilitaryVehicleRecord vehicle(NewFrontiersWorldData data, MilitaryOrganization org,
            SettlementRecord settlement, UUID entityId, String type, String kind,
            List<String> supportedRoles, List<VirtualCrewMember> crew) throws Exception {
        UUID assetId = UUID.randomUUID();
        data.addMilitaryAsset(new MilitaryAsset(assetId, org.id(), settlement.id(), entityId, type,
                Level.OVERWORLD, new BlockPos(1, 64, 1), MilitaryAssetStatus.ACTIVE, 300f, 300f,
                5000000, null, 0L, 0L, 0L, "test vehicle", 0));
        MilitaryVehicleRecord record = new MilitaryVehicleRecord(UUID.randomUUID(), org.id(),
                settlement.id(), assetId, entityId, type, kind, Level.OVERWORLD, settlement.blocId(),
                MilitaryVehicleRecord.Status.ACTIVE, crew, new BlockPos(1, 64, 1), BlockPos.ZERO,
                250f, 300f, 4000, 5000000, true, 0, supportedRoles.size(), supportedRoles,
                null, 0, 250f, 4000, 0L, 0L, 0L, 0L, "test vehicle");
        data.addMilitaryVehicle(record);
        return record;
    }

    @Test
    void vehicleCrewAndMaintenanceRecordRoundTrip() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Town", FACTION_A, 0);
        MilitaryOrganization org = org(data, town, "Guard");
        List<VirtualCrewMember> crew = List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "DRIVER_GUNNER"),
                new VirtualCrewMember(UUID.randomUUID(), 1, "GUNNER"));
        MilitaryVehicleRecord record = vehicle(data, org, town, UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", List.of("DRIVER_GUNNER", "GUNNER"), crew);
        MilitaryVehicleRecord maintained = record.withMaintenance(UUID.randomUUID(), 4800, 250f, 4000,
                123L, 0L, 130L, "maintenance in progress");
        MilitaryVehicleRecord restored = MilitaryVehicleRecord.fromTag(maintained.toTag());
        assertEquals(maintained, restored);
        assertEquals(2, restored.crew().size());
        assertEquals("DRIVER_GUNNER", restored.crew().getFirst().role());
        assertEquals(4800, restored.maintenanceProgressTicks());
        assertEquals(24000, MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS);
        assertEquals(24000, MilitarySupportService.MAINTENANCE_DURATION_TICKS);
    }

    @Test
    void headquartersOutpostAndReceiptRoundTrip() throws Exception {
        Map<String, Integer> ammo = new LinkedHashMap<>();
        ammo.put("superbwarfare:mortar_shell", 2);
        ammo.put("superbwarfare:small_shell_ap", 8);
        ForwardHeadquartersRecord hq = new ForwardHeadquartersRecord(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), Level.OVERWORLD, new BlockPos(100, 64, 0),
                FACTION_A, ForwardHeadquartersRecord.Status.ACTIVE, ammo,
                List.of(new BlockPos(101, 64, 0), new BlockPos(99, 64, 0)), "superbwarfare:sandbag",
                1L, 2L, "test hq");
        assertEquals(hq, ForwardHeadquartersRecord.fromTag(hq.toTag()));
        assertFalse(hq.exhausted());
        MilitaryOutpostRecord outpost = new MilitaryOutpostRecord(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), Level.OVERWORLD, new BlockPos(0, 64, 0), 16, FACTION_A, true,
                1L, 2L, "test outpost");
        assertEquals(outpost, MilitaryOutpostRecord.fromTag(outpost.toTag()));
        MilitarySupplyReceipt receipt = new MilitarySupplyReceipt(UUID.randomUUID(), hq.id(),
                hq.missionId(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID().toString(),
                "superbwarfare:mortar_shell", 1, 10L, "test");
        assertEquals(receipt, MilitarySupplyReceipt.fromTag(receipt.toTag()));
        assertThrows(SettlementDataException.class,
                () -> ForwardHeadquartersRecord.fromTag(new CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> MilitaryOutpostRecord.fromTag(new CompoundTag()));
        assertThrows(SettlementDataException.class,
                () -> MilitarySupplyReceipt.fromTag(new CompoundTag()));
    }

    @Test
    void schema25MigratesAdditivelyTo26WithEmptySupportStores() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Migrate", FACTION_A, 0);
        CompoundTag tag = data.save(new CompoundTag(), null);
        tag.putInt("schemaVersion", 25);
        tag.remove("militaryVehicles");
        tag.remove("militaryForwardHeadquarters");
        tag.remove("militaryOutposts");
        tag.remove("militarySupplyReceipts");
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(tag, null);
        assertEquals(26, loaded.schemaVersion());
        assertTrue(loaded.militaryVehicles().isEmpty());
        assertTrue(loaded.forwardHeadquarters().isEmpty());
        assertTrue(loaded.militaryOutposts().isEmpty());
        assertTrue(loaded.militarySupplyReceipts().isEmpty());
        assertTrue(loaded.get(town.id()).isPresent());
        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(26, saved.getInt("schemaVersion"));
        assertTrue(saved.getList("militaryVehicles", 10).isEmpty());
        assertTrue(saved.getList("militaryForwardHeadquarters", 10).isEmpty());
    }

    @Test
    void virtualCrewIsValidatedAgainstSeatProfileAndNeverCreatesNpcRecords() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "CrewTown", FACTION_A, 0);
        MilitaryOrganization org = org(data, town, "CrewGuard");
        MilitaryVehicleRecord record = vehicle(data, org, town, UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", List.of("DRIVER_GUNNER", "GUNNER", "CREW"), List.of());
        MilitarySupportService service = new MilitarySupportService(data, null, new FakeAdapter(), null);
        MilitaryVehicleRecord crewed = service.assignVirtualCrew(record.id(),
                List.of("DRIVER_GUNNER", "GUNNER", "CREW"));
        assertEquals(3, crewed.crew().size());
        assertEquals(3, crewed.crew().stream().map(VirtualCrewMember::id).distinct().count());
        assertEquals(List.of(0, 1, 2), crewed.crew().stream().map(VirtualCrewMember::seatIndex).toList());
        assertTrue(data.npcs().isEmpty(), "virtual crew must not create NPC records");
        for (VirtualCrewMember member : crewed.crew()) {
            assertTrue(data.npc(member.id()).isEmpty(), "crew id must not resolve to an NPC");
        }
        assertThrows(SettlementDataException.class,
                () -> service.assignVirtualCrew(record.id(), List.of("DRIVER_GUNNER", "DRIVER_GUNNER")));
        assertThrows(SettlementDataException.class,
                () -> service.assignVirtualCrew(record.id(), List.of("A", "B", "C", "D")));
        assertThrows(SettlementDataException.class,
                () -> service.assignVirtualCrew(record.id(), List.of("COMMANDER")));
        MilitaryVehicleRecord cleared = service.clearVirtualCrew(record.id());
        assertTrue(cleared.crew().isEmpty());
        assertTrue(data.npcs().isEmpty());
    }

    @Test
    void vehicleOwnershipChangeUpdatesFactionPreservesCrewAndResetsMaintenance() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord townA = settlement(data, "A", FACTION_A, 0);
        SettlementRecord townB = settlement(data, "B", FACTION_B, 100);
        MilitaryOrganization orgA = org(data, townA, "Guard A");
        MilitaryOrganization orgB = org(data, townB, "Guard B");
        List<VirtualCrewMember> crew = List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "DRIVER_GUNNER"));
        MilitaryVehicleRecord record = vehicle(data, orgA, townA, UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", List.of("DRIVER_GUNNER"), crew);
        MilitaryVehicleRecord servicing = record.withMaintenance(UUID.randomUUID(), 1200, 200f, 1000,
                10L, 0L, 20L, "servicing");
        data.updateMilitaryVehicle(servicing);
        MilitarySupportService service = new MilitarySupportService(data, null, new FakeAdapter(), null);
        MilitaryVehicleRecord moved = service.reassignVehicle(record.id(), orgB.id());
        assertEquals(orgB.id(), moved.organizationId());
        assertEquals(townB.id(), moved.settlementId());
        assertEquals(FACTION_B, moved.factionId());
        assertEquals(1, moved.crew().size(), "crew remains with vehicle across ownership change");
        assertEquals(0, moved.maintenanceProgressTicks());
        assertEquals(null, moved.maintenanceOutpostId());
        assertEquals(orgB.id(), data.militaryAsset(record.assetId()).orElseThrow().organizationId());
    }

    @Test
    void outpostOwnershipChangeAndRemovalAreValidated() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord townA = settlement(data, "OutA", FACTION_A, 0);
        SettlementRecord townB = settlement(data, "OutB", FACTION_B, 100);
        MilitaryOrganization orgA = org(data, townA, "OutGuard A");
        MilitaryOrganization orgB = org(data, townB, "OutGuard B");
        MilitaryOutpostRecord outpost = new MilitaryOutpostRecord(UUID.randomUUID(), orgA.id(),
                townA.id(), Level.OVERWORLD, new BlockPos(4, 64, 4), 16, FACTION_A, true, 1L, 1L,
                "test outpost");
        data.addMilitaryOutpost(outpost);
        MilitarySupportService service = new MilitarySupportService(data, null, new FakeAdapter(), null);
        MilitaryOutpostRecord moved = service.reassignOutpost(outpost.id(), orgB.id());
        assertEquals(orgB.id(), moved.organizationId());
        assertEquals(FACTION_B, moved.factionId());
        assertTrue(moved.active());
        MilitaryOutpostRecord removed = service.removeOutpost(outpost.id());
        assertFalse(removed.active());
        assertThrows(SettlementDataException.class,
                () -> service.outpostOrThrow(UUID.randomUUID()));
    }

    @Test
    void duplicateHeadquartersPerBattleAndInvalidAmmoAreRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "HQ", FACTION_A, 0);
        MilitaryOrganization org = org(data, town, "HQGuard");
        UUID missionId = UUID.randomUUID();
        ForwardHeadquartersRecord hq = new ForwardHeadquartersRecord(UUID.randomUUID(), missionId,
                org.id(), town.id(), Level.OVERWORLD, new BlockPos(100, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), List.of(), "superbwarfare:sandbag",
                1L, 1L, "test HQ");
        data.addForwardHeadquarters(hq);
        ForwardHeadquartersRecord duplicate = new ForwardHeadquartersRecord(UUID.randomUUID(), missionId,
                org.id(), town.id(), Level.OVERWORLD, new BlockPos(102, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), List.of(), "superbwarfare:sandbag",
                2L, 2L, "duplicate HQ");
        assertThrows(SettlementDataException.class, () -> data.addForwardHeadquarters(duplicate));
        MilitarySupportService service = new MilitarySupportService(data, null, new FakeAdapter(), null);
        assertThrows(SettlementDataException.class,
                () -> service.stockForwardHeadquarters(hq.id(), "minecraft:dirt", 1));
        assertThrows(SettlementDataException.class,
                () -> service.stockForwardHeadquarters(hq.id(), "superbwarfare:mortar_shell", 0));
        assertThrows(SettlementDataException.class,
                () -> service.requestReplenishment(hq.id(), UUID.randomUUID()));
        ForwardHeadquartersRecord destroyed = hq.withAmmunition(Map.of(),
                ForwardHeadquartersRecord.Status.DESTROYED, List.of(), 4L, "destroyed");
        data.updateForwardHeadquarters(destroyed);
        SettlementDataException error = assertThrows(SettlementDataException.class,
                () -> service.stockForwardHeadquarters(hq.id(), "superbwarfare:mortar_shell", 1));
        assertTrue(error.getMessage().contains("not active"));
    }

    @Test
    void settlementDeletionCleansVehiclesCrewsHeadquartersOutpostsAndReceipts() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Cleanup", FACTION_A, 0);
        MilitaryOrganization org = org(data, town, "CleanupGuard");
        UUID missionId = UUID.randomUUID();
        data.addMilitaryMission(new MilitaryMission(missionId, org.id(), town.id(), "DEFENSE",
                Level.OVERWORLD, new BlockPos(0, 64, 0), 16, null, Map.of(), false, false,
                MilitaryMissionStatus.ACTIVE, List.of(), 0, 0, 0, 0, 0L, 0L, 0L, 0L, "cleanup"));
        MilitaryVehicleRecord vehicle = vehicle(data, org, town, UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", List.of("DRIVER_GUNNER"),
                List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "DRIVER_GUNNER")));
        ForwardHeadquartersRecord hq = new ForwardHeadquartersRecord(UUID.randomUUID(), missionId,
                org.id(), town.id(), Level.OVERWORLD, new BlockPos(100, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of("superbwarfare:mortar_shell", 1),
                List.of(new BlockPos(101, 64, 0)), "superbwarfare:sandbag", 1L, 1L, "cleanup");
        data.addForwardHeadquarters(hq);
        MilitaryOutpostRecord outpost = new MilitaryOutpostRecord(UUID.randomUUID(), org.id(), town.id(),
                Level.OVERWORLD, new BlockPos(2, 64, 2), 8, FACTION_A, true, 1L, 1L, "cleanup");
        data.addMilitaryOutpost(outpost);
        data.addMilitarySupplyReceipt(new MilitarySupplyReceipt(UUID.randomUUID(), hq.id(), missionId,
                vehicle.id(), vehicle.entityId(), town.id().toString(), "superbwarfare:mortar_shell", 1,
                1L, "cleanup"));
        assertEquals(1, data.militaryVehicles().size());
        assertEquals(1, data.forwardHeadquarters().size());
        assertEquals(1, data.militaryOutposts().size());
        assertEquals(1, data.militarySupplyReceipts().size());
        data.remove(town.id());
        assertTrue(data.militaryVehicles().isEmpty(), "vehicle/crew records cleaned on settlement deletion");
        assertTrue(data.forwardHeadquarters().isEmpty(), "forward HQ cleaned on settlement deletion");
        assertTrue(data.militaryOutposts().isEmpty(), "outpost cleaned on settlement deletion");
        assertTrue(data.militarySupplyReceipts().isEmpty(), "receipt cleaned on settlement deletion");
        assertTrue(data.militaryOrganizations().isEmpty());
        assertTrue(data.npcs().isEmpty());
    }

    @Test
    void recordInvariantsRejectDuplicateCrewInvalidRolesAndUnsafeHeadquartersStock() {
        List<String> roles = List.of("DRIVER_GUNNER", "GUNNER");
        UUID dupCrew = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new MilitaryVehicleRecord(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", Level.OVERWORLD, FACTION_A,
                MilitaryVehicleRecord.Status.ACTIVE,
                List.of(new VirtualCrewMember(dupCrew, 0, "DRIVER_GUNNER"),
                        new VirtualCrewMember(dupCrew, 1, "GUNNER")), BlockPos.ZERO, BlockPos.ZERO,
                100f, 300f, 1000, 5000000, true, 0, 2, roles, null, 0, 100f, 1000, 0L, 0L,
                0L, 0L, "bad crew"));
        assertThrows(IllegalArgumentException.class, () -> new MilitaryVehicleRecord(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", Level.OVERWORLD, FACTION_A,
                MilitaryVehicleRecord.Status.ACTIVE,
                List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "DRIVER_GUNNER"),
                        new VirtualCrewMember(UUID.randomUUID(), 1, "DRIVER_GUNNER")), BlockPos.ZERO,
                BlockPos.ZERO, 100f, 300f, 1000, 5000000, true, 0, 2, roles, null, 0, 100f, 1000,
                0L, 0L, 0L, 0L, "bad role"));
        assertThrows(IllegalArgumentException.class, () -> new MilitaryVehicleRecord(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "superbwarfare:lav_25", "VEHICLE", Level.OVERWORLD, FACTION_A,
                MilitaryVehicleRecord.Status.ACTIVE,
                List.of(new VirtualCrewMember(UUID.randomUUID(), 0, "DRIVER_GUNNER"),
                        new VirtualCrewMember(UUID.randomUUID(), 0, "GUNNER")), BlockPos.ZERO,
                BlockPos.ZERO, 100f, 300f, 1000, 5000000, true, 0, 2, roles, null, 0, 100f, 1000,
                0L, 0L, 0L, 0L, "duplicate seat"));
        var base = new ForwardHeadquartersRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), Level.OVERWORLD, new BlockPos(100, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), List.of(), "superbwarfare:sandbag",
                1L, 1L, "hq");
        assertThrows(IllegalArgumentException.class, () -> base.withAmmunition(
                Map.of("minecraft:dirt", 1), base.status(), List.of(), 2L, "bad ammo"));
        assertThrows(IllegalArgumentException.class, () -> base.withAmmunition(
                Map.of("superbwarfare:mortar_shell", ForwardHeadquartersRecord.MAX_AMMO_PER_ITEM + 1),
                base.status(), List.of(), 2L, "too much ammo"));
        assertThrows(IllegalArgumentException.class, () -> new ForwardHeadquartersRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Level.OVERWORLD, new BlockPos(100, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(), List.of(), "minecraft:stone",
                1L, 1L, "bad marker"));
        assertThrows(IllegalArgumentException.class, () -> new ForwardHeadquartersRecord(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Level.OVERWORLD, new BlockPos(100, 64, 0), FACTION_A,
                ForwardHeadquartersRecord.Status.ACTIVE, Map.of(),
                List.of(new BlockPos(105, 64, 0)), "superbwarfare:sandbag", 1L, 1L, "far marker"));
        assertThrows(IllegalArgumentException.class, () -> new MilitarySupplyReceipt(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID().toString(), "minecraft:dirt", 1, 1L, "bad receipt ammo"));
    }

    @Test
    void duplicateEntityAssociationAndSupplyReceiptRetentionAreBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Bound", FACTION_A, 0);
        MilitaryOrganization org = org(data, town, "BoundGuard");
        UUID entityId = UUID.randomUUID();
        MilitaryVehicleRecord vehicle = vehicle(data, org, town, entityId, "superbwarfare:lav_25",
                "VEHICLE", List.of("DRIVER_GUNNER"), List.of());
        MilitaryVehicleRecord duplicate = new MilitaryVehicleRecord(UUID.randomUUID(), org.id(),
                town.id(), UUID.randomUUID(), entityId, "superbwarfare:lav_25", "VEHICLE",
                Level.OVERWORLD, FACTION_A, MilitaryVehicleRecord.Status.ACTIVE, List.of(),
                new BlockPos(1, 64, 1), BlockPos.ZERO, 1f, 1f, 0, 0, false, 0, 1,
                List.of("DRIVER_GUNNER"), null, 0, 0f, 0, 0L, 0L, 0L, 0L, "duplicate");
        assertThrows(SettlementDataException.class, () -> data.addMilitaryVehicle(duplicate));
        assertEquals(vehicle.id(), data.militaryVehicle(vehicle.id()).orElseThrow().id());
        for (int i = 0; i < NewFrontiersWorldData.MAX_MILITARY_SUPPLY_RECEIPTS + 20; i++) {
            data.addMilitarySupplyReceipt(new MilitarySupplyReceipt(UUID.randomUUID(), UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), town.id().toString(),
                    "superbwarfare:mortar_shell", 1, i, "receipt " + i));
        }
        assertEquals(NewFrontiersWorldData.MAX_MILITARY_SUPPLY_RECEIPTS,
                data.militarySupplyReceipts().size());
        assertEquals(20L, data.militarySupplyReceipts().getFirst().gameTime());
        assertNotEquals(vehicle.crew(), null);
        assertNotNull(vehicle.kind());
    }
}
