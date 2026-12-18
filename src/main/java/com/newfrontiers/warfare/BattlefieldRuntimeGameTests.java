// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Battlefield runtime GameTests: real Superb Warfare firearm combat by hostile NPCs. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class BattlefieldRuntimeGameTests {
    private static final ResourceLocation BLOC_A = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation BLOC_B = ResourceLocation.parse("newfrontiers:eastern_pact");
    private static final ResourceLocation GLOCK = ResourceLocation.parse("superbwarfare:glock_17");
    private static final ResourceLocation HANDGUN_AMMO = ResourceLocation.parse("superbwarfare:handgun_ammo");

    private BattlefieldRuntimeGameTests() {
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, ResourceLocation bloc,
            ServerLevel level, BlockPos center) throws Exception {
        UUID id = UUID.randomUUID();
        SettlementRecord record = new SettlementRecord(id, name, "newfrontiers:north_american",
                bloc.toString(), level.dimension(), center, SettlementStage.TOWN, 1, 0L);
        data.add(record);
        data.ensureEconomy(id);
        return record;
    }

    private static Container armoryChest(GameTestHelper helper, BlockPos rel, SettlementRecord settlement,
            ServerLevel level) throws Exception {
        helper.setBlock(rel, Blocks.CHEST);
        BlockPos abs = helper.absolutePos(rel);
        Container container = (Container) level.getBlockEntity(abs);
        Item gun = BuiltInRegistries.ITEM.get(GLOCK);
        Item ammo = BuiltInRegistries.ITEM.get(HANDGUN_AMMO);
        container.setItem(0, new ItemStack(gun, 1));
        container.setItem(1, new ItemStack(ammo, 64));
        container.setChanged();
        SettlementService.current().orElseThrow().worldData().putCentralWarehouse(new CentralWarehouse(
                settlement.id(), ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                level.dimension(), abs, List.of(abs), CentralWarehouse.Status.ACTIVE,
                "battlefield runtime gametest warehouse", 1L));
        return container;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, SettlementRecord settlement, String name,
            String profession, BlockPos home) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlement.id(), name,
                "newfrontiers:north_american", settlement.factionId(), profession, settlement.dimension(),
                home, null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(record);
        return record;
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 220, required = true)
    public static void hostileNpcsUseRealSuperbWarfareFirearmAndDamageEnemy(GameTestHelper helper) {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (armory == null) {
            helper.fail("armory service is not loaded");
            return;
        }
        ServerLevel level = helper.getLevel();
        BlockPos centerA = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos centerB = helper.absolutePos(new BlockPos(12, 2, 4));
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        UUID conflictId = null;
        try {
            for (int dx = 2; dx <= 14; dx++) {
                helper.setBlock(new BlockPos(dx, 1, 4), Blocks.STONE);
            }
            SettlementRecord a = settlement(data, "GT_Battle_A", BLOC_A, level, centerA);
            SettlementRecord b = settlement(data, "GT_Battle_B", BLOC_B, level, centerB);
            settlements.add(a.id());
            settlements.add(b.id());
            armoryChest(helper, new BlockPos(2, 2, 2), a, level);
            armoryChest(helper, new BlockPos(14, 2, 2), b, level);
            java.util.Set<ResourceLocation> pairParticipants = new LinkedHashSet<>(List.of(BLOC_A, BLOC_B));
            DiplomaticConflict existing = DiplomacyService.current().orElseThrow().conflicts()
                    .ongoingBetween(BLOC_A, BLOC_B).orElse(null);
            if (existing == null) {
                for (DiplomaticConflict candidate : DiplomacyService.current().orElseThrow().data().conflicts()) {
                    if (!candidate.status().isTerminal() && candidate.participants().equals(pairParticipants)) {
                        existing = candidate;
                        break;
                    }
                }
            }
            UUID resolvedConflictId;
            if (existing != null) {
                if (existing.status() == com.newfrontiers.diplomacy.ConflictStatus.PROPOSED) {
                    DiplomacyService.current().orElseThrow().conflicts().activate(existing.id());
                    resolvedConflictId = existing.id();
                    conflictId = resolvedConflictId;
                } else {
                    resolvedConflictId = existing.id();
                }
            } else {
                DiplomaticConflict conflict = DiplomacyService.current().orElseThrow().conflicts().create(
                        ConflictType.DIPLOMATIC_TENSION, BLOC_A,
                        new LinkedHashSet<>(List.of(BLOC_A, BLOC_B)), "battlefield runtime gametest");
                DiplomacyService.current().orElseThrow().conflicts().activate(conflict.id());
                resolvedConflictId = conflict.id();
                conflictId = resolvedConflictId;
            }
            final UUID activeConflictId = resolvedConflictId;
            NpcRecord npcA = npc(data, a, "GT_Battle_Shooter", "guard", centerA);
            NpcRecord npcB = npc(data, b, "GT_Battle_Target", "guard", centerB);
            npcs.add(npcA.id());
            npcs.add(npcB.id());
            ArmoryRecords.LoadoutRecord loadoutA = armory.ensureLoadout(npcA.id(), null);
            ArmoryRecords.LoadoutRecord loadoutB = armory.ensureLoadout(npcB.id(), null);
            if (loadoutA.weapon().isEmpty() || loadoutB.weapon().isEmpty()) {
                helper.fail("hostile NPCs were not issued physical Superb Warfare firearms: "
                        + loadoutA.message() + " / " + loadoutB.message());
                return;
            }
            if (!npcService.spawn(level.getServer(), npcA.id()).success()
                    || !npcService.spawn(level.getServer(), npcB.id()).success()) {
                helper.fail("could not spawn hostile combat NPCs");
                return;
            }
            NpcEntity entityA = (NpcEntity) level.getEntity(data.npc(npcA.id()).orElseThrow().entityUuid());
            NpcEntity entityB = (NpcEntity) level.getEntity(data.npc(npcB.id()).orElseThrow().entityUuid());
            if (entityA == null || entityB == null) {
                helper.fail("real NPC entities are missing");
                return;
            }
            long startTick = level.getGameTime();
            UUID entityUuidA = entityA.getUUID();
            UUID entityUuidB = entityB.getUUID();
            entityA.moveTo(centerA.getX() + 0.5, centerA.getY(), centerA.getZ() + 0.5, 0F, 0F);
            entityB.moveTo(centerB.getX() + 0.5, centerB.getY(), centerB.getZ() + 0.5, 180F, 0F);
            entityA.setPersistenceRequired();
            entityB.setPersistenceRequired();
            helper.runAfterDelay(120, () -> {
                try {
                    boolean fired = "fired:native".equals(entityA.armoryLastFireResult())
                            || "fired:native".equals(entityB.armoryLastFireResult());
                    boolean damagedOrDead = entityB.getHealth() < entityB.getMaxHealth() || !entityB.isAlive()
                            || entityA.getHealth() < entityA.getMaxHealth() || !entityA.isAlive();
                    boolean engagement = data.factionEngagements().stream().anyMatch(e ->
                            e.tick() >= startTick
                                    && (entityUuidA.equals(e.actorEntityId())
                                            || entityUuidA.equals(e.targetEntityId())
                                            || entityUuidB.equals(e.actorEntityId())
                                            || entityUuidB.equals(e.targetEntityId()))
                                    && ("KILL".equals(e.type()) || "DEATH".equals(e.type())
                                            || "NPC_ATTACK".equals(e.type())));
                    NpcRecord recordA = data.npc(npcA.id()).orElse(null);
                    NpcRecord recordB = data.npc(npcB.id()).orElse(null);
                    boolean deadRecord = (recordA != null && !recordA.isAlive())
                            || (recordB != null && !recordB.isAlive());
                    if (!fired || !engagement || !damagedOrDead) {
                        helper.fail("hostile NPC combat produced no real SW firearm/damage evidence: fired=" + fired
                                + " damagedOrDead=" + damagedOrDead + " engagement=" + engagement
                                + " A=" + entityA.armoryLastFireResult() + " hp=" + entityA.getHealth()
                                + " B=" + entityB.armoryLastFireResult() + " hp=" + entityB.getHealth()
                                + " engagements=" + data.factionEngagements().size());
                        return;
                    }
                    if (!deadRecord && entityB.getHealth() >= entityB.getMaxHealth()) {
                        helper.fail("damage/death did not reach authoritative NPC record");
                        return;
                    }
                    helper.succeed();
                } catch (RuntimeException e) {
                    helper.fail("battlefield runtime check failed: " + e);
                } finally {
                    entityA.discard();
                    entityB.discard();
                    cleanup(data, settlements, npcs, activeConflictId);
                }
            });
        } catch (Exception e) {
            cleanup(data, settlements, npcs, conflictId);
            helper.fail("battlefield runtime setup failed: " + e);
        }
    }

    private static void cleanup(NewFrontiersWorldData data, List<UUID> settlementIds, List<UUID> npcIds,
            UUID conflictId) {
        try {
            for (UUID npcId : npcIds) {
                NpcRecord npc = data.npc(npcId).orElse(null);
                if (npc != null && npc.entityUuid() != null) {
                    // entities are discarded by GameTest instance cleanup
                }
                data.removeLoadout(npcId);
            }
            if (conflictId != null) {
                data.conflict(conflictId).ifPresent(conflict -> {
                    try {
                        DiplomacyService.current().ifPresent(d -> {
                            try {
                                if (conflict.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE
                                        || conflict.status() == com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE) {
                                    d.conflicts().resolve(conflictId, "gametest cleanup");
                                } else if (conflict.status() == com.newfrontiers.diplomacy.ConflictStatus.PROPOSED) {
                                    d.conflicts().terminate(conflictId, "gametest cleanup");
                                }
                            } catch (Exception ignored) {
                            }
                        });
                    } catch (RuntimeException ignored) {
                    }
                });
            }
            for (UUID npcId : npcIds) data.removeNpc(npcId);
            for (UUID settlementId : settlementIds) {
                data.centralWarehouse(settlementId).ifPresent(w -> {
                });
                data.remove(settlementId);
            }
        } catch (Exception ignored) {
        }
    }
}
