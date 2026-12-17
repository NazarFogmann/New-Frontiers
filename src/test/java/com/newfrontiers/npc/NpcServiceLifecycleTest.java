// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyScheduleRecord;
import com.newfrontiers.dailylife.SchedulePhase;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class NpcServiceLifecycleTest {
    private static final String FACTION = "newfrontiers:new_world_union";

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", FACTION, Level.OVERWORLD,
                new BlockPos(10, 64, 10), SettlementStage.CAMP, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, UUID settlementId, String name,
            String profession, NpcLifeState state) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name,
                "newfrontiers:north_american", FACTION, profession, Level.OVERWORLD,
                new BlockPos(10, 64, 10), null, NpcNeeds.initial(), state, null, 0L);
        data.addNpc(record);
        return record;
    }

    @Test
    void validateCreationRejectsInactiveWrongDimensionReadOnlyAndNullInputs() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "ValidationTown");
        ResourceKey<Level> overworld = Level.OVERWORLD;
        ResourceKey<Level> nether = ResourceKey.create(Registries.DIMENSION,
                ResourceLocation.parse("minecraft:the_nether"));

        assertEquals(town, NpcService.validateCreation(data, town.id(), overworld, new BlockPos(1, 64, 1)));
        assertThrows(NpcDataException.class,
                () -> NpcService.validateCreation(data, town.id(), null, new BlockPos(1, 64, 1)));
        assertThrows(NpcDataException.class,
                () -> NpcService.validateCreation(data, town.id(), overworld, null));
        assertThrows(NpcDataException.class,
                () -> NpcService.validateCreation(data, UUID.randomUUID(), overworld, new BlockPos(1, 64, 1)));
        assertThrows(NpcDataException.class,
                () -> NpcService.validateCreation(data, town.id(), nether, new BlockPos(1, 64, 1)));

        data.putLifecycle(new SettlementLifecycleRecord(town.id(), SettlementLifecycleState.DESTROYED,
                0, 1, 0, null, UUID.randomUUID(), 1L, 1L, "destroyed"));
        assertThrows(NpcDataException.class,
                () -> NpcService.validateCreation(data, town.id(), overworld, new BlockPos(1, 64, 1)));

        NewFrontiersWorldData readOnly = NewFrontiersWorldData.empty();
        SettlementRecord roTown = settlement(readOnly, "ReadOnlyTown");
        readOnly.blockWrites("simulated read-only");
        assertThrows(SettlementDataException.class,
                () -> NpcService.validateCreation(readOnly, roTown.id(), overworld, new BlockPos(1, 64, 1)));
    }

    @Test
    void escortProfessionClassificationAndNbtRoundTripMatchNormalizedIdentifier() throws Exception {
        assertEquals(NpcRecord.CARAVAN_ESCORT_PROFESSION,
                com.newfrontiers.settlement.ContentIds.normalize(NpcRecord.CARAVAN_ESCORT_PROFESSION));
        assertEquals(NpcRecord.CARAVAN_ESCORT_PROFESSION,
                com.newfrontiers.settlement.ContentIds.normalize("trade_caravan_escort"));

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "EscortTown");
        NpcRecord plain = npc(data, town.id(), "Plain", "", NpcLifeState.ALIVE);
        assertTrue(plain.isResident());
        assertFalse(plain.isTemporaryEscort());

        NpcRecord escort = plain.withProfession(NpcRecord.CARAVAN_ESCORT_PROFESSION);
        assertTrue(escort.isTemporaryEscort());
        assertFalse(escort.isResident());
        assertEquals(NpcRecord.CARAVAN_ESCORT_PROFESSION, escort.professionId());
        assertEquals(NpcRecord.CARAVAN_ESCORT_PROFESSION,
                plain.withProfession("trade_caravan_escort").professionId());

        NpcRecord loaded = NpcRecord.fromTag(escort.toTag());
        assertEquals(escort, loaded);
        assertTrue(loaded.isTemporaryEscort());
        assertFalse(loaded.isResident());

        assertTrue(escort.withProfession("").isResident());
        assertTrue(escort.withProfession(null).isResident());
    }

    @Test
    void residentPopulationExcludesEscortsAndDeadResidents() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "PopulationTown");
        npc(data, town.id(), "ResidentOne", "", NpcLifeState.ALIVE);
        npc(data, town.id(), "ResidentDead", "", NpcLifeState.DEAD);
        npc(data, town.id(), "EscortOne", NpcRecord.CARAVAN_ESCORT_PROFESSION, NpcLifeState.ALIVE);
        npc(data, town.id(), "EscortTwo", "trade_caravan_escort", NpcLifeState.ALIVE);

        assertEquals(1, NpcService.residentPopulation(data, town.id()));
    }

    @Test
    void cleanupNpcRecordsRemovesEveryLinkedStoreAndIsIdempotent() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "CleanupTown");
        NpcRecord target = npc(data, town.id(), "Escort", NpcRecord.CARAVAN_ESCORT_PROFESSION,
                NpcLifeState.ALIVE);
        NpcRecord other = npc(data, town.id(), "Resident", "", NpcLifeState.ALIVE);

        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(target.id()));
        data.putDailySchedule(new DailyScheduleRecord(target.id(), town.id(), FACTION,
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                null, null, null, "", null, 1, 1L, DailyScheduleRecord.STATUS_OK));
        String dim = Level.OVERWORLD.location().toString();
        data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), target.id(), town.id(),
                dim, new BlockPos(1, 64, 1), 1, true, 1L));
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), target.id(),
                Level.OVERWORLD, new BlockPos(1, 64, 1), 10L, 0L,
                ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 1L, 1L));
        data.addWorker(new WorkerAssignment(UUID.randomUUID(), target.id(), UUID.randomUUID(),
                "builder", WorkerAssignment.Status.ASSIGNED, 1L));

        // Unrelated NPC records must survive cleanup.
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(other.id()));
        data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), other.id(), town.id(),
                dim, new BlockPos(2, 64, 1), 1, true, 1L));

        NpcService.cleanupNpcRecords(data, target.id());
        // Repeat call is idempotent and does not throw.
        NpcService.cleanupNpcRecords(data, target.id());

        assertTrue(data.npcPurse(target.id()).isEmpty());
        assertTrue(data.dailySchedule(target.id()).isEmpty());
        assertTrue(data.bedReservations().stream().noneMatch(r -> target.id().equals(r.npcId())));
        assertTrue(data.moneyLoot().stream().noneMatch(r -> target.id().equals(r.npcId())));
        assertTrue(data.workers().stream().noneMatch(w -> target.id().equals(w.npcId())));
        // Target record itself is removed by delete, not by the cleanup helper.
        assertTrue(data.npc(target.id()).isPresent());
        assertTrue(data.npcPurse(other.id()).isPresent());
        assertTrue(data.bedReservations().stream().anyMatch(r -> other.id().equals(r.npcId())));
    }
}
