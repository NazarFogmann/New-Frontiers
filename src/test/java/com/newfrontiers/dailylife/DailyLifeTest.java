// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class DailyLifeTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", FACTION.toString(), Level.OVERWORLD,
                new BlockPos(64, 70, 80), SettlementStage.TOWN, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, UUID settlementId, String name) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name,
                "newfrontiers:north_american", FACTION.toString(), "", Level.OVERWORLD,
                new BlockPos(64, 70, 80), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(record);
        return record;
    }

    @Test
    void schedulePhasesUseWorldTimeBoundariesWrapAndStoppedTime() {
        assertEquals(SchedulePhase.NIGHT, SchedulePhase.fromDayTime(13000L));
        assertEquals(SchedulePhase.NIGHT, SchedulePhase.fromDayTime(22999L));
        assertEquals(SchedulePhase.MORNING, SchedulePhase.fromDayTime(23000L));
        assertEquals(SchedulePhase.MORNING, SchedulePhase.fromDayTime(0L));
        assertEquals(SchedulePhase.MORNING, SchedulePhase.fromDayTime(999L));
        assertEquals(SchedulePhase.WORK, SchedulePhase.fromDayTime(1000L));
        assertEquals(SchedulePhase.WORK, SchedulePhase.fromDayTime(10999L));
        assertEquals(SchedulePhase.EVENING, SchedulePhase.fromDayTime(11000L));
        assertEquals(SchedulePhase.EVENING, SchedulePhase.fromDayTime(12999L));
        assertEquals(SchedulePhase.NIGHT, SchedulePhase.fromDayTime(13000L));
        assertEquals(SchedulePhase.MORNING, SchedulePhase.fromDayTime(23000L + 24000L * 4L));
        // stopped daylight cycle: same world time always yields the same phase.
        long frozen = 6000L;
        assertEquals(SchedulePhase.fromDayTime(frozen), SchedulePhase.fromDayTime(frozen));
        // custom boundaries remain deterministic.
        assertEquals(SchedulePhase.WORK, SchedulePhase.fromDayTime(200L, 23000, 100, 900, 1000));
        assertEquals(SchedulePhase.EVENING, SchedulePhase.fromDayTime(950L, 23000, 100, 900, 1000));
    }

    @Test
    void scheduleAndBedRecordsRoundTripValidateAndRejectMalformed() throws Exception {
        UUID npc = UUID.randomUUID(), settlement = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        DailyScheduleRecord schedule = new DailyScheduleRecord(npc, settlement, FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.NIGHT, DailyActivity.SLEEPING,
                UUID.randomUUID(), new BlockPos(1, 2, 3), reservation,
                Level.OVERWORLD.location().toString(), new BlockPos(4, 5, 6), 2, 9L,
                DailyScheduleRecord.STATUS_OK);
        DailyScheduleRecord loaded = DailyScheduleRecord.fromTag(schedule.toTag());
        assertEquals(schedule, loaded);
        DailyScheduleRecord changed = schedule.withPhase(SchedulePhase.MORNING, 10L);
        assertNotEquals(schedule.revision(), changed.revision());
        assertEquals(SchedulePhase.MORNING, changed.phase());
        assertTrue(changed.clearBed(11L).revision() > changed.revision());

        BedReservationRecord bed = new BedReservationRecord(reservation, npc, settlement,
                Level.OVERWORLD.location().toString(), new BlockPos(4, 5, 6), 1, true, 9L);
        BedReservationRecord loadedBed = BedReservationRecord.fromTag(bed.toTag());
        assertEquals(bed, loadedBed);
        assertEquals(BedReservationRecord.key(bed.dimensionId(), bed.bedPos()), loadedBed.key());
        assertFalse(loadedBed.released(10L).active());
        assertEquals(2, loadedBed.released(10L).revision());

        CompoundTag bad = schedule.toTag();
        bad.putString("phase", "NO_SUCH_PHASE");
        assertThrows(SettlementDataException.class, () -> DailyScheduleRecord.fromTag(bad));
        CompoundTag badBed = bed.toTag();
        badBed.putString("dimensionId", "not a dimension");
        assertThrows(SettlementDataException.class, () -> BedReservationRecord.fromTag(badBed));
    }

    @Test
    void schema15MigratesAdditivelyTo16AndDailyLifeStoresPersistQuarantine() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "DailyTown");
        NpcRecord resident = npc(data, town.id(), "Resident");
        UUID worksite = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        data.putDailySchedule(new DailyScheduleRecord(resident.id(), town.id(), FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                worksite, new BlockPos(10, 71, 12), reservation, Level.OVERWORLD.location().toString(),
                new BlockPos(20, 71, 22), 3, 44L, DailyScheduleRecord.STATUS_OK));
        data.putBedReservation(new BedReservationRecord(reservation, resident.id(), town.id(),
                Level.OVERWORLD.location().toString(), new BlockPos(20, 71, 22), 1, true, 44L));

        CompoundTag saved = data.save(new CompoundTag(), RegistryAccess.EMPTY);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, RegistryAccess.EMPTY);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, reloaded.schemaVersion());
        assertEquals(1, reloaded.dailySchedules().size());
        assertEquals(1, reloaded.bedReservations().size());
        assertEquals(worksite, reloaded.dailySchedule(resident.id()).orElseThrow().worksiteId());
        assertTrue(reloaded.bedReservation(BedReservationRecord.key(
                Level.OVERWORLD.location().toString(), new BlockPos(20, 71, 22))).orElseThrow().active());
        assertEquals(0, reloaded.rejectedCount());

        CompoundTag v15 = saved.copy();
        v15.putInt("schemaVersion", 15);
        v15.remove("npcSchedules");
        v15.remove("bedReservations");
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(v15, RegistryAccess.EMPTY);
        assertTrue(migrated.wasMigrated());
        assertEquals(15, migrated.migratedFromVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertTrue(migrated.dailySchedules().isEmpty());
        assertTrue(migrated.bedReservations().isEmpty());
        assertTrue(migrated.npc(resident.id()).isPresent());
        assertEquals(0, migrated.rejectedCount());

        CompoundTag corrupt = saved.copy();
        ListTag schedules = corrupt.getList("npcSchedules", Tag.TAG_COMPOUND);
        CompoundTag badSchedule = new CompoundTag();
        badSchedule.putString("npcId", "not-a-uuid");
        schedules.add(badSchedule);
        corrupt.put("npcSchedules", schedules);
        ListTag beds = corrupt.getList("bedReservations", Tag.TAG_COMPOUND);
        CompoundTag badBed = new CompoundTag();
        badBed.putString("id", "not-a-uuid");
        beds.add(badBed);
        corrupt.put("bedReservations", beds);
        NewFrontiersWorldData quarantined = NewFrontiersWorldData.load(corrupt, RegistryAccess.EMPTY);
        assertEquals(1, quarantined.dailySchedules().size());
        assertEquals(1, quarantined.bedReservations().size());
        assertTrue(quarantined.rejectedCount() >= 2);
    }

    private static BuildingDefinition buildingDef(BuildingCategory category, String role, int jobs) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(ResourceLocation.parse("newfrontiers:" + ("civic_hall".equals(role) ? "civic_hall" : "test_" + (role.isBlank() ? category.name() : role).toLowerCase())),
                "Test " + category, "desc", SettlementStage.CAMP, Set.of(), Set.of(), structure,
                Map.of(ItemResource.of(ResourceLocation.parse("minecraft:oak_planks")), 1),
                category, PlacementPolicy.AIR_ONLY, "test", false, false, null, "test", 1, 100,
                new BlockPos(0, 0, 0), List.of(), 0, jobs, "test", null, role, List.of(), List.of(), "");
    }

    @Test
    void roleCompatibilityMatrixMatchesWorkplaceCategories() {
        BuildingDefinition military = buildingDef(BuildingCategory.MILITARY, "garrison", 2);
        BuildingDefinition civic = buildingDef(BuildingCategory.PUBLIC, "civic_hall", 2);
        BuildingDefinition tower = buildingDef(BuildingCategory.PUBLIC, "observation_tower_preindustrial", 1);
        BuildingDefinition workshop = buildingDef(BuildingCategory.WORKSHOP, "artisan", 3);
        BuildingDefinition housing = buildingDef(BuildingCategory.HOUSING, "house", 2);
        BuildingDefinition noJobs = buildingDef(BuildingCategory.WORKSHOP, "closed", 0);

        assertTrue(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, civic));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, workshop));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, military));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, tower));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, housing));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.CIVILIAN, noJobs));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.GUARD, military));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.GUARD, civic));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.GUARD, tower));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.GUARD, workshop));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.RIFLEMAN, military));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.RIFLEMAN, tower));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.RIFLEMAN, civic));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.SNIPER, tower));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.SNIPER, military));
        assertTrue(DailyLifeService.roleCompatible(NpcRole.ANTI_ARMOR, military));
        assertFalse(DailyLifeService.roleCompatible(NpcRole.ANTI_ARMOR, tower));
    }

    @Test
    void recordTransitionsAreMonotonicAndStoresRejectUnknownReferences() throws Exception {
        UUID npc = UUID.randomUUID(), town = UUID.randomUUID(), reservation = UUID.randomUUID();
        DailyScheduleRecord schedule = new DailyScheduleRecord(npc, town, FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                UUID.randomUUID(), new BlockPos(1, 2, 3), null, "", null, 1, 5L,
                DailyScheduleRecord.STATUS_OK);
        assertEquals(schedule, schedule.withActivity(DailyActivity.WORKING, DailyScheduleRecord.STATUS_OK, 9L));
        assertEquals(schedule, schedule.withPhase(SchedulePhase.WORK, 9L));
        assertEquals(schedule, schedule.clearBed(9L));
        DailyScheduleRecord unavailable = schedule.withActivity(DailyActivity.SLEEP_UNAVAILABLE,
                DailyScheduleRecord.STATUS_NO_BED, 9L);
        assertEquals(2, unavailable.revision());
        DailyScheduleRecord cleared = unavailable.withWorksite(null, null, DailyScheduleRecord.STATUS_NO_BED, 10L);
        assertTrue(cleared.worksiteId() == null && cleared.worksitePos() == null);
        assertEquals(unavailable.revision() + 1, cleared.revision());
        assertEquals(cleared, cleared.withWorksite(null, null, DailyScheduleRecord.STATUS_NO_BED, 11L));
        BedReservationRecord bed = new BedReservationRecord(reservation, npc, town,
                Level.OVERWORLD.location().toString(), new BlockPos(4, 5, 6), 1, true, 9L);
        BedReservationRecord renewed = bed.renewed(UUID.randomUUID(), town, 10L);
        assertTrue(renewed.active());
        assertEquals(2, renewed.revision());
        assertEquals(bed.key(), renewed.key());
        assertFalse(bed.released(11L).active());
        assertEquals(2, bed.released(11L).revision());
        assertThrows(IllegalArgumentException.class, () -> new BedReservationRecord(reservation, npc, town,
                Level.OVERWORLD.location().toString(), new BlockPos(4, 5, 6), -1, true, 9L));
        assertThrows(IllegalArgumentException.class, () -> new BedReservationRecord(reservation, npc, town,
                "not a dimension", new BlockPos(4, 5, 6), 1, true, 9L));

        CompoundTag incomplete = schedule.toTag();
        incomplete.putUUID("bedReservationId", reservation);
        assertThrows(SettlementDataException.class, () -> DailyScheduleRecord.fromTag(incomplete));
        CompoundTag negative = schedule.toTag();
        negative.putInt("revision", -1);
        assertThrows(SettlementDataException.class, () -> DailyScheduleRecord.fromTag(negative));
        CompoundTag missing = bed.toTag();
        missing.remove("bedPos");
        assertThrows(SettlementDataException.class, () -> BedReservationRecord.fromTag(missing));

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        assertThrows(SettlementDataException.class, () -> data.putDailySchedule(schedule));
        assertThrows(SettlementDataException.class, () -> data.putBedReservation(bed));
        SettlementRecord s = settlement(data, "RefTown");
        NpcRecord n = npc(data, s.id(), "RefNpc");
        data.putDailySchedule(new DailyScheduleRecord(n.id(), s.id(), FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                null, null, null, "", null, 1, 5L, DailyScheduleRecord.STATUS_OK));
        BedReservationRecord storedBed = new BedReservationRecord(UUID.randomUUID(), n.id(), s.id(),
                Level.OVERWORLD.location().toString(), new BlockPos(4, 5, 6), 1, true, 9L);
        data.putBedReservation(storedBed);
        assertTrue(data.removeDailySchedule(n.id()).isPresent());
        assertTrue(data.removeBedReservation(storedBed.key()).isPresent());
    }
}
