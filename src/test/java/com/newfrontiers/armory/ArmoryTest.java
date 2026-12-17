// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ArmoryTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, String faction,
                                               SettlementStage stage, BlockPos center) throws Exception {
        UUID id = UUID.randomUUID();
        SettlementRecord record = new SettlementRecord(id, name, "newfrontiers:north_american", faction,
                Level.OVERWORLD, center, stage, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, UUID settlementId, String name, String profession)
            throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                FACTION.toString(), profession, Level.OVERWORLD, new BlockPos(64, 70, 80), null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(record);
        return record;
    }

    @Test
    void procurementCatalogueUsesVerifiedRegisteredIdsAndPositiveRecipeCosts() {
        ArmoryCatalog catalog = ArmoryCatalog.defaultCatalog();
        assertTrue(catalog.version() >= 1);
        for (ArmoryCatalog.Entry entry : catalog.entries()) {
            assertTrue(entry.unitPrice() > 0L, entry.itemId().toString());
            assertTrue(entry.materialCost() + entry.processingCost() + entry.procurementOverhead() > 0L);
            assertFalse(entry.recipeSource().isBlank(), entry.itemId().toString());
        }
        assertEquals(ArmoryCatalog.Kind.WEAPON, catalog.require(ArmoryLoadoutPolicy.GLOCK).kind());
        assertEquals(ArmoryLoadoutPolicy.HANDGUN_AMMO.toString(),
                catalog.require(ArmoryLoadoutPolicy.GLOCK).ammoId());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.MP443).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.AK47).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.M4).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.SVD).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.AWM).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.RPG).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.RPG_AMMO).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.SNIPER_AMMO).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.RIFLE_AMMO).isPresent());
        assertTrue(catalog.find(ArmoryLoadoutPolicy.HANDGUN_AMMO).isPresent());
    }

    @Test
    void eraRolePolicyIsDeterministicBoundedAndNeverEquipsModernMilitaryInPreindustrialEra() {
        Map<ResourceLocation, Integer> stock = new java.util.HashMap<>();
        stock.put(ArmoryLoadoutPolicy.GLOCK, 4);
        stock.put(ArmoryLoadoutPolicy.MP443, 4);
        stock.put(ArmoryLoadoutPolicy.AK47, 4);
        stock.put(ArmoryLoadoutPolicy.M4, 4);
        stock.put(ArmoryLoadoutPolicy.SVD, 4);
        stock.put(ArmoryLoadoutPolicy.AWM, 4);
        stock.put(ArmoryLoadoutPolicy.RPG, 4);
        stock.put(ArmoryLoadoutPolicy.HANDGUN_AMMO, 200);
        stock.put(ArmoryLoadoutPolicy.RIFLE_AMMO, 200);
        stock.put(ArmoryLoadoutPolicy.SNIPER_AMMO, 200);
        stock.put(ArmoryLoadoutPolicy.RPG_AMMO, 20);
        stock.put(ArmoryLoadoutPolicy.CROSSBOW, 10);
        stock.put(ArmoryLoadoutPolicy.IRON_SWORD, 10);
        stock.put(ArmoryLoadoutPolicy.ARROW, 200);
        ArmoryLoadoutPolicy.StockLookup lookup = id -> stock.getOrDefault(id, 0);
        // Fixed UUID keeps the 5% preindustrial pistol roll deterministic (bucket >= 5) for the
        // preindustrial melee assertion below.
        UUID npcId = UUID.fromString("00000000-0000-0000-0000-000000000005");
        ArmoryLoadoutPolicy.Plan civilian = ArmoryLoadoutPolicy.plan(npcId, NpcRole.CIVILIAN, true,
                FACTION.toString(), lookup);
        assertTrue(civilian.armed());
        assertTrue(civilian.weaponId().equals(ArmoryLoadoutPolicy.GLOCK)
                || civilian.weaponId().equals(ArmoryLoadoutPolicy.MP443));
        assertEquals(ArmoryLoadoutPolicy.HANDGUN_ROUNDS, civilian.ammoCount());
        assertEquals(civilian.weaponId(), ArmoryLoadoutPolicy.plan(npcId, NpcRole.CIVILIAN, true,
                FACTION.toString(), lookup).weaponId());

        ArmoryLoadoutPolicy.Plan rifleman = ArmoryLoadoutPolicy.plan(npcId, NpcRole.RIFLEMAN, true,
                "newfrontiers:eastern_pact", lookup);
        assertEquals(ArmoryLoadoutPolicy.AK47, rifleman.weaponId());
        assertEquals(ArmoryLoadoutPolicy.RIFLE_AMMO, rifleman.ammoId());
        ArmoryLoadoutPolicy.Plan sniper = ArmoryLoadoutPolicy.plan(npcId, NpcRole.SNIPER, true,
                FACTION.toString(), lookup);
        assertEquals(ArmoryLoadoutPolicy.SVD, sniper.weaponId());
        ArmoryLoadoutPolicy.Plan antiArmor = ArmoryLoadoutPolicy.plan(npcId, NpcRole.ANTI_ARMOR, true,
                FACTION.toString(), lookup);
        assertEquals(ArmoryLoadoutPolicy.RPG, antiArmor.weaponId());
        assertEquals(2, antiArmor.ammoCount());

        ArmoryLoadoutPolicy.StockLookup noModernMilitary = id -> {
            if (id.equals(ArmoryLoadoutPolicy.AK47) || id.equals(ArmoryLoadoutPolicy.M4)
                    || id.equals(ArmoryLoadoutPolicy.SVD) || id.equals(ArmoryLoadoutPolicy.AWM)
                    || id.equals(ArmoryLoadoutPolicy.RPG)) return 0;
            return stock.getOrDefault(id, 0);
        };
        ArmoryLoadoutPolicy.Plan preindustrialRifle = ArmoryLoadoutPolicy.plan(npcId, NpcRole.RIFLEMAN,
                false, FACTION.toString(), noModernMilitary);
        assertTrue(preindustrialRifle.armed());
        assertFalse(preindustrialRifle.modernEra());
        assertTrue(preindustrialRifle.weaponId().equals(ArmoryLoadoutPolicy.CROSSBOW)
                || preindustrialRifle.weaponId().equals(ArmoryLoadoutPolicy.IRON_SWORD));
        assertEquals(0, ArmoryLoadoutPolicy.plan(npcId, NpcRole.CIVILIAN, true, FACTION.toString(),
                id -> 0).weaponCount());
        assertTrue(ArmoryLoadoutPolicy.isModernEra(new SettlementRecord(UUID.randomUUID(), "M",
                "newfrontiers:north_american", FACTION.toString(), Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.TOWN, 1, 0L)));
        assertFalse(ArmoryLoadoutPolicy.isModernEra(new SettlementRecord(UUID.randomUUID(), "P",
                "newfrontiers:north_american", FACTION.toString(), Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.VILLAGE, 1, 0L)));

        UUID eligible = null;
        for (int i = 0; i < 5000 && eligible == null; i++) {
            UUID candidate = new UUID(i, i * 31L);
            if (ArmoryLoadoutPolicy.preindustrialPistolEligible(candidate)) eligible = candidate;
        }
        assertNotNull(eligible);
        ArmoryLoadoutPolicy.Plan pistolException = ArmoryLoadoutPolicy.plan(eligible, NpcRole.CIVILIAN,
                false, FACTION.toString(), noModernMilitary);
        assertTrue(pistolException.armed());
        assertFalse(pistolException.modernEra());
        assertTrue(pistolException.weaponId().equals(ArmoryLoadoutPolicy.GLOCK)
                || pistolException.weaponId().equals(ArmoryLoadoutPolicy.MP443));
        assertEquals(17, pistolException.ammoCount());
    }

    @Test
    void recordPurseProcurementAndMoneyLootRoundTripRejectMalformedBounds() {
        UUID npcId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        ArmoryRecords.PurseRecord purse = ArmoryRecords.PurseRecord.empty(npcId)
                .withTxn(100L, "fund:1", 1L).withTxn(-25L, "loot:1", 2L);
        assertEquals(75L, purse.balance());
        assertTrue(purse.hasReference("fund:1"));
        assertEquals(75L, ArmoryRecords.PurseRecord.fromTag(purse.toTag()).balance());
        assertThrows(IllegalArgumentException.class, () -> purse.withTxn(-76L, "too-much", 3L));

        ArmoryRecords.ProcurementRecord procurement = new ArmoryRecords.ProcurementRecord(UUID.randomUUID(),
                settlementId, ResourceLocation.parse("superbwarfare:glock_17"), 2, 280L, 560L,
                new BlockPos(1, 2, 3), false, ArmoryRecords.ProcurementRecord.Status.PENDING, 1L, 1L, "pending");
        assertEquals(procurement.id(), ArmoryRecords.ProcurementRecord.fromTag(procurement.toTag()).id());
        assertThrows(IllegalArgumentException.class, () -> new ArmoryRecords.ProcurementRecord(UUID.randomUUID(),
                settlementId, ResourceLocation.parse("superbwarfare:glock_17"), 2, 280L, 1L,
                new BlockPos(1, 2, 3), false, ArmoryRecords.ProcurementRecord.Status.PENDING, 1L, 1L, "bad"));

        ArmoryRecords.MoneyLootRecord loot = new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), npcId,
                Level.OVERWORLD, new BlockPos(4, 5, 6), 33L, 7L, ArmoryRecords.MoneyLootRecord.Status.PENDING,
                null, 1L, 1L);
        assertEquals(33L, ArmoryRecords.MoneyLootRecord.fromTag(loot.toTag()).amount());
        ArmoryRecords.MoneyLootRecord picked = loot.pickedUp(UUID.randomUUID(), 9L);
        assertEquals(ArmoryRecords.MoneyLootRecord.Status.PICKED_UP,
                ArmoryRecords.MoneyLootRecord.fromTag(picked.toTag()).status());
    }

    @Test
    void schema14MigratesAdditivelyToCurrentSchemaAndArmoryStoresPersistAndQuarantine() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement(data, "ArmoryTown", FACTION.toString(), SettlementStage.TOWN,
                new BlockPos(64, 70, 80));
        NpcRecord npc = npc(data, settlement.id(), "Guard", "guard");
        UUID commerceSettlement = settlement.id();
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(UUID.randomUUID(), commerceSettlement,
                ResourceLocation.parse("superbwarfare:glock_17"), 1, 280L, 280L, new BlockPos(1, 2, 3), true,
                ArmoryRecords.ProcurementRecord.Status.COMPLETED, 1L, 2L, "delivered"));
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(npc.id()).withTxn(500L, "fund", 1L));
        ArmoryRecords.MoneyLootRecord loot = new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), npc.id(),
                Level.OVERWORLD, new BlockPos(8, 9, 10), 0L, 11L, ArmoryRecords.MoneyLootRecord.Status.PENDING,
                null, 1L, 1L);
        data.putMoneyLoot(loot);

        CompoundTag saved = data.save(new CompoundTag(), RegistryAccess.EMPTY);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, RegistryAccess.EMPTY);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(1, loaded.armoryProcurements().size());
        assertEquals(1, loaded.npcPurses().size());
        assertEquals(1, loaded.moneyLoot().size());
        assertTrue(loaded.deathRecoveries().isEmpty());

        CompoundTag v14 = saved.copy();
        v14.putInt("schemaVersion", 14);
        for (String tag : List.of("armoryProcurements", "npcLoadouts", "npcPurses", "moneyLoot",
                "deathRecoveries")) {
            v14.remove(tag);
        }
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(v14, RegistryAccess.EMPTY);
        assertTrue(migrated.wasMigrated());
        assertEquals(14, migrated.migratedFromVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertTrue(migrated.armoryProcurements().isEmpty());
        assertTrue(migrated.npcLoadouts().isEmpty());
        assertTrue(migrated.npcPurses().isEmpty());
        assertTrue(migrated.moneyLoot().isEmpty());
        assertTrue(migrated.deathRecoveries().isEmpty());
        assertTrue(migrated.npc(npc.id()).isPresent());
        assertEquals(0, migrated.rejectedCount());

        CompoundTag corrupt = saved.copy();
        var loadouts = corrupt.getList("npcLoadouts", Tag.TAG_COMPOUND);
        CompoundTag malformed = new CompoundTag();
        malformed.putString("npcId", "not-a-uuid");
        loadouts.add(malformed);
        corrupt.put("npcLoadouts", loadouts);
        NewFrontiersWorldData withMalformed = NewFrontiersWorldData.load(corrupt, RegistryAccess.EMPTY);
        assertTrue(withMalformed.npcLoadouts().isEmpty());
        assertTrue(withMalformed.rejectedCount() >= 1);
    }

    @Test
    void deterministicLootAmountIsBoundedAndStablePerDeathIdentity() {
        for (long balance : new long[] {0L, 1L, 7L, 400L, 10_000L}) {
            for (long seed = -5L; seed <= 5L; seed++) {
                long amount = ArmoryService.deterministicLootAmount(balance, seed);
                assertEquals(amount, ArmoryService.deterministicLootAmount(balance, seed));
                assertTrue(amount >= 0L && amount <= balance, "out of bounds: " + amount + " / " + balance);
                if (balance > 0L) assertTrue(amount >= 1L);
            }
        }
        assertEquals(0L, ArmoryService.deterministicLootAmount(0L, 99L));
        assertEquals(1L, ArmoryService.deterministicLootAmount(1L, 99L));
        long a = ArmoryService.deterministicLootAmount(400L, 0L);
        long b = ArmoryService.deterministicLootAmount(400L, 1L);
        assertTrue(a >= 100L && a <= 400L);
        assertTrue(b >= 100L && b <= 400L);
    }

    @Test
    void superbWarfareBridgeVersionGateIsExact() {
        assertTrue(SuperbWarfareGunBridge.supportedVersion("0.8.9.2"));
        assertTrue(SuperbWarfareGunBridge.supportedVersion("v0.8.9.2-hotfix"));
        assertFalse(SuperbWarfareGunBridge.supportedVersion("0.8.9.20"));
        assertFalse(SuperbWarfareGunBridge.supportedVersion("0.8.9.1"));
        assertFalse(SuperbWarfareGunBridge.supportedVersion("0.9.0"));
        assertFalse(SuperbWarfareGunBridge.supportedVersion(null));
        assertNotNull(SuperbWarfareGunBridge.status());
    }
}
