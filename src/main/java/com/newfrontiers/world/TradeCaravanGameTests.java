// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.footpath.FootpathRoute;
import com.newfrontiers.lifecycle.SettlementLifecycleService;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanEntity;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import com.newfrontiers.tradecaravan.TradeCaravanService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTests for Generation 2.8 physical trade caravans. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class TradeCaravanGameTests {
    private static final String SOURCE_BLOC = "newfrontiers:eastern_pact";
    private static final String HOSTILE_BLOC = "newfrontiers:new_world_union";
    private static final int CARGO_ITEMS = 32;
    private static final ResourceLocation GLOCK_ID = ResourceLocation.parse("superbwarfare:glock_17");
    private static final ResourceLocation HANDGUN_AMMO_ID = ResourceLocation.parse("superbwarfare:handgun_ammo");

    private TradeCaravanGameTests() {
    }

    private static final class Fixture {
        final List<UUID> settlements = new ArrayList<>();
        final List<UUID> npcs = new ArrayList<>();
        UUID sourceId;
        UUID destinationId;
        UUID shipmentId;
        UUID carrierId;
        UUID conflictId;
        BlockPos sourceChest;
        BlockPos destinationChest;
        BlockPos start;
        BlockPos end;
        BlockPos lastCarrierPos;
        long sourceBefore;
        long destinationBefore;
        long totalSupplyBefore;
        boolean sawMovement;
    }

    private static SettlementRecord town(GameTestHelper helper, Fixture fixture, String name, String bloc,
                                         SettlementStage stage, BlockPos center) throws Exception {
        NewFrontiersWorldData data = TradeCaravanService.current().orElseThrow().data();
        UUID id = UUID.randomUUID();
        String culture = SOURCE_BLOC.equals(bloc) ? "newfrontiers:chinese"
                : HOSTILE_BLOC.equals(bloc) ? "newfrontiers:north_american" : "newfrontiers:european";
        SettlementRecord record = new SettlementRecord(id, name, culture, bloc,
                helper.getLevel().dimension(), center, stage, 1, 0L);
        data.add(record);
        data.ensureEconomy(id);
        fixture.settlements.add(id);
        return record;
    }

    private static void fund(NewFrontiersWorldData data, UUID settlementId, long target) throws Exception {
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        if (economy.currencyBalance() < target) {
            long delta = target - economy.currencyBalance();
            data.updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), settlementId,
                    delta, "gametest trade seed", "gt-trade-seed:" + settlementId, 1L,
                    economy.currencyBalance() + delta)));
        }
    }

    private static Container chest(GameTestHelper helper, BlockPos rel) {
        helper.setBlock(rel, Blocks.CHEST);
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(rel));
    }

    private static int count(Container container, net.minecraft.world.item.Item item) {
        int total = 0;
        if (container == null) return 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static int countItemsNear(ServerLevel level, BlockPos pos, net.minecraft.world.item.Item item,
                                      double radius) {
        int total = 0;
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos).inflate(radius),
                candidate -> candidate.isAlive() && candidate.getItem().is(item))) {
            total += entity.getItem().getCount();
        }
        return total;
    }

    private static Fixture setup(GameTestHelper helper, long payment, int escorts, boolean hostile)
            throws Exception {
        TradeCaravanService service = TradeCaravanService.current().orElseThrow();
        NewFrontiersWorldData data = service.data();
        ServerLevel level = helper.getLevel();
        Fixture fixture = new Fixture();
        for (int x = 0; x < 16; x++) {
            for (int z = 3; z <= 9; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                for (int y = 2; y <= 5; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
        Container sourceChest = chest(helper, new BlockPos(1, 2, 7));
        Container destinationChest = chest(helper, new BlockPos(14, 2, 7));
        if (sourceChest == null || destinationChest == null) {
            throw new IllegalStateException("physical warehouse chests missing");
        }
        sourceChest.setItem(0, new ItemStack(Items.WHEAT, CARGO_ITEMS + 8));
        if (escorts > 0) {
            var glock = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(GLOCK_ID);
            var ammo = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(HANDGUN_AMMO_ID);
            if (glock == Items.AIR || ammo == Items.AIR) {
                throw new IllegalStateException("Superb Warfare firearm/ammo items unavailable");
            }
            sourceChest.setItem(1, new ItemStack(glock));
            sourceChest.setItem(2, new ItemStack(ammo, 17));
        }
        sourceChest.setChanged();
        fixture.start = helper.absolutePos(new BlockPos(2, 2, 6));
        fixture.end = helper.absolutePos(new BlockPos(12, 2, 6));
        SettlementRecord source = town(helper, fixture, "GT_TradeSource", SOURCE_BLOC,
                SettlementStage.TOWN, fixture.start);
        SettlementRecord destination = town(helper, fixture, "GT_TradeDestination", SOURCE_BLOC,
                SettlementStage.TOWN, fixture.end);
        fixture.sourceId = source.id();
        fixture.destinationId = destination.id();
        fund(data, source.id(), 1000L);
        fixture.sourceBefore = data.ensureEconomy(source.id()).currencyBalance();
        fixture.destinationBefore = data.ensureEconomy(destination.id()).currencyBalance();
        fixture.sourceChest = helper.absolutePos(new BlockPos(1, 2, 7));
        fixture.destinationChest = helper.absolutePos(new BlockPos(14, 2, 7));
        data.putCentralWarehouse(new CentralWarehouse(source.id(),
                ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null, level.dimension(),
                fixture.sourceChest, List.of(fixture.sourceChest), CentralWarehouse.Status.ACTIVE,
                "gametest source warehouse", 1L));
        data.putCentralWarehouse(new CentralWarehouse(destination.id(),
                ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null, level.dimension(),
                fixture.destinationChest, List.of(fixture.destinationChest), CentralWarehouse.Status.ACTIVE,
                "gametest destination warehouse", 1L));
        List<FootpathRoute.PathPoint> points = new ArrayList<>();
        for (int x = 2; x <= 12; x++) {
            BlockPos point = helper.absolutePos(new BlockPos(x, 2, 6));
            points.add(new FootpathRoute.PathPoint(point.getX(), point.getY(), point.getZ(), false, 0, false));
        }
        FootpathRoute route = new FootpathRoute(
                FootpathRoute.stableId(source.id(), destination.id(), level.dimension().location().toString()),
                source.id(), destination.id(), level.dimension().location().toString(),
                new FootpathRoute.Point(fixture.start.getX(), fixture.start.getY(), fixture.start.getZ()),
                new FootpathRoute.Point(fixture.end.getX(), fixture.end.getY(), fixture.end.getZ()),
                points, FootpathRoute.Status.COMPLETED, UUID.randomUUID(), "gametest completed trade road",
                1L, 1L);
        data.addFootpath(route);
        if (hostile) {
            SettlementRecord hostileTown = town(helper, fixture, "GT_HostileRobbers", HOSTILE_BLOC,
                    SettlementStage.CAMP, helper.absolutePos(new BlockPos(8, 2, 7)));
            DiplomaticConflict conflict = new DiplomaticConflict(UUID.randomUUID(),
                    ConflictType.DIPLOMATIC_TENSION, ConflictStatus.ACTIVE,
                    ResourceLocation.parse(SOURCE_BLOC),
                    Set.of(ResourceLocation.parse(SOURCE_BLOC), ResourceLocation.parse(HOSTILE_BLOC)),
                    1L, 1L, 0L, "gametest trade hostility");
            data.addConflict(conflict);
            fixture.conflictId = conflict.id();
            NpcService npcService = NpcService.current().orElseThrow();
            NpcRecord robber = npcService.create(hostileTown.id(), "GT_Robber", level,
                    helper.absolutePos(new BlockPos(8, 2, 6)), 2L);
            fixture.npcs.add(robber.id());
            NpcService.ActionResult spawned = npcService.spawn(level.getServer(), robber.id());
            if (!spawned.success()) throw new IllegalStateException("robber spawn failed: " + spawned.message());
            // This scenario isolates proximity robbery accounting; keep the robber passive so it
            // does not destroy the carrier before cooldown-bounded robberies can complete.
            if (robber.entityUuid() != null && level.getEntity(robber.entityUuid()) instanceof NpcEntity robberEntity) {
                robberEntity.setNoAi(true);
            }
        }
        fixture.totalSupplyBefore = SettlementLifecycleService.current().orElseThrow().totalCurrencySupply();
        TradeCaravanRecords.TradeShipmentRecord shipment = service.dispatch(source.id(), destination.id(),
                ResourceLocation.parse("minecraft:wheat"), CARGO_ITEMS, payment, escorts);
        fixture.shipmentId = shipment.id();
        fixture.carrierId = shipment.caravanEntityId();
        fixture.npcs.addAll(shipment.escortNpcIds());
        Entity carrier = level.getEntity(fixture.carrierId);
        if (!(carrier instanceof TradeCaravanEntity)) {
            throw new IllegalStateException("physical caravan entity was not created");
        }
        if (hostile) {
            // Isolate proximity robbery accounting from melee destruction of the carrier.
            ((TradeCaravanEntity) carrier).setInvulnerable(true);
        }
        if (escorts > 0) {
            if (shipment.escortNpcIds().size() != escorts) {
                throw new IllegalStateException("physical escort assignment count mismatch");
            }
            var glock = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(GLOCK_ID);
            var ammo = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(HANDGUN_AMMO_ID);
            var loadout = data.loadout(shipment.escortNpcIds().getFirst()).orElse(null);
            int carriedAmmo = loadout == null ? 0 : loadout.carried().stream()
                    .filter(stack -> stack.is(ammo)).mapToInt(ItemStack::getCount).sum();
            if (loadout == null || loadout.weapon().isEmpty() || !loadout.weapon().is(glock)
                    || carriedAmmo <= 0 || count(sourceChest, glock) != 0
                    || count(sourceChest, ammo) != 0) {
                throw new IllegalStateException("escort armory loadout was not issued from real warehouse stock");
            }
        }
        fixture.lastCarrierPos = carrier.blockPosition();
        return fixture;
    }

    private static void cleanup(GameTestHelper helper, Fixture fixture) {
        TradeCaravanService service = TradeCaravanService.current().orElse(null);
        if (service == null) return;
        NewFrontiersWorldData data = service.data();
        ServerLevel level = helper.getLevel();
        try {
            for (TradeCaravanRecords.TradeShipmentRecord shipment : List.copyOf(data.tradeShipments())) {
                if (!fixture.settlements.contains(shipment.sourceSettlementId())
                        && !fixture.settlements.contains(shipment.destinationSettlementId())) continue;
                if (shipment.caravanEntityId() != null && level.getEntity(shipment.caravanEntityId()) != null) {
                    Entity carrier = level.getEntity(shipment.caravanEntityId());
                    if (carrier != null) carrier.discard();
                }
                for (TradeCaravanRecords.TradeIncidentRecord incident : List.copyOf(data.tradeIncidents())) {
                    if (incident.shipmentId().equals(shipment.id())) data.removeTradeIncident(incident.id());
                }
                data.removeTradeCaravanPurse(shipment.id());
                data.removeTradeShipment(shipment.id());
            }
            NpcService npcService = NpcService.current().orElse(null);
            List<UUID> npcIds = new ArrayList<>(fixture.npcs);
            for (UUID settlementId : fixture.settlements) {
                for (NpcRecord record : data.npcsForSettlement(settlementId)) {
                    if (!npcIds.contains(record.id())) npcIds.add(record.id());
                }
            }
            for (UUID npcId : npcIds) {
                if (npcService != null) {
                    try {
                        npcService.delete(npcId, level.getServer());
                    } catch (Exception ignored) {
                    }
                } else {
                    try {
                        data.removeNpc(npcId);
                    } catch (Exception ignored) {
                    }
                }
                if (data.npcPurse(npcId).isPresent()) data.removeNpcPurse(npcId);
                if (data.loadout(npcId).isPresent()) data.removeLoadout(npcId);
            }
            if (fixture.conflictId != null) {
                DiplomaticConflict conflict = data.conflict(fixture.conflictId).orElse(null);
                if (conflict != null && conflict.status() == ConflictStatus.ACTIVE) {
                    data.updateConflict(conflict.withStatus(ConflictStatus.RESOLVED, 99L, "gametest cleanup"));
                }
            }
            for (UUID settlementId : fixture.settlements) {
                data.removeCentralWarehouse(settlementId);
                try {
                    data.remove(settlementId);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void fail(GameTestHelper helper, Fixture fixture, String message) {
        cleanup(helper, fixture);
        helper.fail(message);
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 500, required = true)
    public static void physicalCaravanTravelsDeliversRealCargoAndSettlesPaymentExactlyOnce(
            GameTestHelper helper) throws Exception {
        Fixture fixture;
        try {
            fixture = setup(helper, 200L, 1, false);
        } catch (Exception e) {
            helper.fail("trade caravan delivery setup failed: " + e.getMessage());
            return;
        }
        helper.runAfterDelay(2, () -> pollDelivery(helper, fixture, 0));
    }

    private static void pollDelivery(GameTestHelper helper, Fixture fixture, int attempt) {
        if (attempt > 90) {
            fail(helper, fixture, "physical caravan did not deliver in bound; shipment="
                    + TradeCaravanService.current().orElseThrow().data().tradeShipment(fixture.shipmentId));
            return;
        }
        TradeCaravanService service = TradeCaravanService.current().orElseThrow();
        NewFrontiersWorldData data = service.data();
        ServerLevel level = helper.getLevel();
        TradeCaravanRecords.TradeShipmentRecord before = data.tradeShipment(fixture.shipmentId).orElse(null);
        if (before == null) {
            fail(helper, fixture, "shipment record vanished");
            return;
        }
        Entity carrierEntity = level.getEntity(fixture.carrierId);
        if (carrierEntity instanceof TradeCaravanEntity carrier) {
            if (fixture.lastCarrierPos != null
                    && carrier.blockPosition().distSqr(fixture.lastCarrierPos) > 16.0D) {
                fail(helper, fixture, "caravan moved more than 4 blocks between ticks; no teleport allowed");
                return;
            }
            if (fixture.lastCarrierPos != null
                    && !carrier.blockPosition().equals(fixture.lastCarrierPos)) {
                fixture.sawMovement = true;
            }
            fixture.lastCarrierPos = carrier.blockPosition();
            if (!carrier.cargoStacks().isEmpty()) {
                int cargo = carrier.cargoStacks().stream().mapToInt(ItemStack::getCount).sum();
                if (cargo != CARGO_ITEMS) {
                    fail(helper, fixture, "carrier physical cargo mismatch: " + cargo);
                    return;
                }
            }
        }
        service.reconcileNow();
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(fixture.shipmentId).orElseThrow();
        if (shipment.stage() == TradeCaravanRecords.ShipmentStage.DELIVERED) {
            if (!fixture.sawMovement) {
                fail(helper, fixture, "caravan delivered without physical movement");
                return;
            }
            Container source = (Container) level.getBlockEntity(fixture.sourceChest);
            Container destination = (Container) level.getBlockEntity(fixture.destinationChest);
            if (count(source, Items.WHEAT) != 8) {
                fail(helper, fixture, "source warehouse did not retain exactly the unshipped 8 wheat; got "
                        + count(source, Items.WHEAT));
                return;
            }
            if (count(destination, Items.WHEAT) != CARGO_ITEMS) {
                fail(helper, fixture, "destination warehouse did not receive exact cargo; got "
                        + count(destination, Items.WHEAT));
                return;
            }
            long sourceAfter = data.economy(fixture.sourceId).orElseThrow().currencyBalance();
            long destinationAfter = data.economy(fixture.destinationId).orElseThrow().currencyBalance();
            if (sourceAfter != fixture.sourceBefore - 200L
                    || destinationAfter != fixture.destinationBefore + 200L) {
                fail(helper, fixture, "treasury settlement mismatch: source " + sourceAfter + " dest "
                        + destinationAfter);
                return;
            }
            long localBefore = fixture.sourceBefore + fixture.destinationBefore;
            long localAfter = sourceAfter + destinationAfter
                    + data.tradeCaravanPurse(fixture.shipmentId).map(p -> p.remaining()).orElse(0L);
            if (localAfter != localBefore) {
                fail(helper, fixture, "delivery local treasury/escrow conservation mismatch: " + localBefore
                        + " -> " + localAfter);
                return;
            }
            if (shipment.deliveredCargo().isEmpty() || shipment.deliveredCargo().getFirst().getCount() != CARGO_ITEMS
                    || shipment.paymentDelivered() != 200L || shipment.remainingPayment() != 0L) {
                fail(helper, fixture, "shipment exact-once fields invalid: " + shipment);
                return;
            }
            if (shipment.escortNpcIds().size() != 1) {
                fail(helper, fixture, "requested physical escort was not assigned");
                return;
            }
            UUID escortId = shipment.escortNpcIds().getFirst();
            if (data.npc(escortId).isPresent() || data.loadout(escortId).isPresent()) {
                fail(helper, fixture, "terminal shipment did not deterministically dismiss temporary escort");
                return;
            }
            if (data.get(fixture.sourceId).map(SettlementRecord::population).orElse(-1) != 1) {
                fail(helper, fixture, "temporary escort inflated permanent settlement population");
                return;
            }
            var glock = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(GLOCK_ID);
            var ammoItem = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(HANDGUN_AMMO_ID);
            Container sourceChest = (Container) level.getBlockEntity(fixture.sourceChest);
            Container destinationChest = (Container) level.getBlockEntity(fixture.destinationChest);
            int glocks = count(sourceChest, glock) + count(destinationChest, glock);
            int looseAmmo = count(sourceChest, ammoItem) + count(destinationChest, ammoItem);
            int loadedAmmo = 0;
            for (Container container : List.of(sourceChest, destinationChest)) {
                for (int slot = 0; slot < container.getContainerSize(); slot++) {
                    ItemStack stack = container.getItem(slot);
                    if (stack.isEmpty() || !stack.is(glock)) continue;
                    Object gunData = com.newfrontiers.armory.SuperbWarfareGunBridge.data(stack);
                    if (gunData != null) {
                        int loaded = com.newfrontiers.armory.SuperbWarfareGunBridge.loadedAmmo(gunData);
                        if (loaded > 0) loadedAmmo += loaded;
                    }
                }
            }
            if (glocks != 1 || looseAmmo + loadedAmmo != 17) {
                fail(helper, fixture, "dismissed escort weapon/ammunition was not conserved back to warehouses: glocks="
                        + glocks + " looseAmmo=" + looseAmmo + " loadedAmmo=" + loadedAmmo);
                return;
            }
            // Replaying reconciliation must not duplicate cargo or payment.
            service.reconcileNow();
            service.reconcileNow();
            long localAfterReplay = data.economy(fixture.sourceId).orElseThrow().currencyBalance()
                    + data.economy(fixture.destinationId).orElseThrow().currencyBalance()
                    + data.tradeCaravanPurse(fixture.shipmentId).map(p -> p.remaining()).orElse(0L);
            if (count(destination, Items.WHEAT) != CARGO_ITEMS
                    || data.economy(fixture.sourceId).orElseThrow().currencyBalance() != sourceAfter
                    || data.economy(fixture.destinationId).orElseThrow().currencyBalance() != destinationAfter
                    || localAfterReplay != localBefore) {
                fail(helper, fixture, "reconciliation replay duplicated cargo or payment");
                return;
            }
            cleanup(helper, fixture);
            helper.succeed();
            return;
        }
        if (shipment.stage().terminal() || shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED) {
            fail(helper, fixture, "shipment failed before delivery: " + shipment.stage() + " " + shipment.message());
            return;
        }
        helper.runAfterDelay(5, () -> pollDelivery(helper, fixture, attempt + 1));
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 1000, required = true)
    public static void hostileNpcPhysicallyRobsCaravanCargoAndMoneyWithoutDuplication(GameTestHelper helper)
            throws Exception {
        Fixture fixture;
        try {
            fixture = setup(helper, 200L, 0, true);
        } catch (Exception e) {
            helper.fail("trade caravan robbery setup failed: " + e.getMessage());
            return;
        }
        helper.runAfterDelay(2, () -> pollRobbery(helper, fixture, 0));
    }

    private static void pollRobbery(GameTestHelper helper, Fixture fixture, int attempt) {
        if (attempt > 180) {
            TradeCaravanRecords.TradeShipmentRecord current = TradeCaravanService.current().orElseThrow().data()
                    .tradeShipment(fixture.shipmentId).orElse(null);
            fail(helper, fixture, "hostile caravan robbery scenario timed out: "
                    + (current == null ? "missing" : current.stage() + " robberies=" + current.robberyCount()));
            return;
        }
        TradeCaravanService service = TradeCaravanService.current().orElseThrow();
        NewFrontiersWorldData data = service.data();
        ServerLevel level = helper.getLevel();
        service.reconcileNow();
        TradeCaravanRecords.TradeShipmentRecord shipment = data.tradeShipment(fixture.shipmentId).orElseThrow();
        boolean delivered = shipment.stage() == TradeCaravanRecords.ShipmentStage.DELIVERED;
        boolean robbedOut = shipment.stage() == TradeCaravanRecords.ShipmentStage.ROBBED;
        if (delivered || robbedOut) {
            if (shipment.robberyCount() < 1 || shipment.robberyCount() > 10) {
                fail(helper, fixture, "robbery count outside bounded positive range: "
                        + shipment.robberyCount());
                return;
            }
            List<TradeCaravanRecords.TradeIncidentRecord> incidents = data.tradeIncidents().stream()
                    .filter(i -> i.shipmentId().equals(fixture.shipmentId)
                            && i.type() == TradeCaravanRecords.IncidentType.ROBBERY)
                    .toList();
            if (incidents.size() != shipment.robberyCount()) {
                fail(helper, fixture, "robbery incident count mismatch: " + incidents.size()
                        + " vs " + shipment.robberyCount());
                return;
            }
            int incidentCargo = 0;
            long incidentMoney = 0L;
            for (TradeCaravanRecords.TradeIncidentRecord incident : incidents) {
                if (incident.attackerNpcId() == null || (incident.cargo().isEmpty() && incident.money() <= 0L)) {
                    fail(helper, fixture, "malformed physical robbery incident: " + incident.type());
                    return;
                }
                incidentCargo += incident.cargo().stream().mapToInt(ItemStack::getCount).sum();
                incidentMoney += incident.money();
            }
            int stolenItems = shipment.stolenCargo().stream().mapToInt(ItemStack::getCount).sum();
            if (stolenItems <= 0 || stolenItems > CARGO_ITEMS || incidentCargo != stolenItems
                    || incidentMoney != shipment.paymentStolen() || shipment.paymentStolen() <= 0L) {
                fail(helper, fixture, "robbery loss accounting mismatch: items=" + stolenItems
                        + " incidentItems=" + incidentCargo + " money=" + shipment.paymentStolen());
                return;
            }
            if (robbedOut) {
                if (stolenItems != CARGO_ITEMS || shipment.paymentDelivered() != 0L
                        || shipment.remainingPayment() != 0L) {
                    fail(helper, fixture, "robbed-out shipment did not account all cargo/payment");
                    return;
                }
            } else if (stolenItems >= CARGO_ITEMS || shipment.remainingPayment() != 0L
                    || shipment.paymentDelivered() != 200L - shipment.paymentStolen()
                    || shipment.paymentRefunded() != 0L) {
                fail(helper, fixture, "delivered-after-robbery accounting mismatch");
                return;
            }
            Container destination = (Container) level.getBlockEntity(fixture.destinationChest);
            if (count(destination, Items.WHEAT) != CARGO_ITEMS - stolenItems) {
                fail(helper, fixture, "destination cargo after robbery mismatch: "
                        + count(destination, Items.WHEAT));
                return;
            }
            NpcRecord robber = data.npc(incidents.getFirst().attackerNpcId()).orElse(null);
            if (robber == null) {
                fail(helper, fixture, "robbery attacker NPC record missing");
                return;
            }
            long robberPurse = data.npcPurse(robber.id()).map(p -> p.balance()).orElse(0L);
            if (robberPurse != shipment.paymentStolen()) {
                fail(helper, fixture, "robber purse mismatch: " + robberPurse + " vs "
                        + shipment.paymentStolen());
                return;
            }
            int physicallyHeld = 0;
            Entity robberEntity = robber.entityUuid() == null ? null : level.getEntity(robber.entityUuid());
            if (robberEntity instanceof NpcEntity npc) {
                for (int i = 0; i < npc.armoryInventory().getContainerSize(); i++) {
                    ItemStack stack = npc.armoryInventory().getItem(i);
                    if (!stack.isEmpty() && stack.is(Items.WHEAT)) physicallyHeld += stack.getCount();
                }
            }
            BlockPos min = new BlockPos(Math.min(fixture.start.getX(), fixture.end.getX()) - 10,
                    fixture.start.getY() - 6, Math.min(fixture.start.getZ(), fixture.end.getZ()) - 10);
            BlockPos max = new BlockPos(Math.max(fixture.start.getX(), fixture.end.getX()) + 10,
                    fixture.start.getY() + 10, Math.max(fixture.start.getZ(), fixture.end.getZ()) + 10);
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class,
                    new net.minecraft.world.phys.AABB(min.getX(), min.getY(), min.getZ(),
                            max.getX() + 1, max.getY() + 1, max.getZ() + 1),
                    candidate -> candidate.isAlive() && candidate.getItem().is(Items.WHEAT))) {
                physicallyHeld += item.getItem().getCount();
            }
            if (physicallyHeld != stolenItems) {
                fail(helper, fixture, "stolen cargo not physically held/dropped: " + physicallyHeld
                        + " vs " + stolenItems);
                return;
            }
            long localBefore = fixture.sourceBefore + fixture.destinationBefore;
            long localAfter = data.economy(fixture.sourceId).orElseThrow().currencyBalance()
                    + data.economy(fixture.destinationId).orElseThrow().currencyBalance()
                    + data.tradeCaravanPurse(fixture.shipmentId).map(p -> p.remaining()).orElse(0L)
                    + robberPurse;
            if (localAfter != localBefore) {
                fail(helper, fixture, "robbery local money conservation mismatch: " + localBefore
                        + " -> " + localAfter);
                return;
            }
            if (data.economy(fixture.sourceId).orElseThrow().currencyBalance()
                    != fixture.sourceBefore - 200L + shipment.paymentRefunded()
                    || data.economy(fixture.destinationId).orElseThrow().currencyBalance()
                    != fixture.destinationBefore + shipment.paymentDelivered()) {
                fail(helper, fixture, "robbery treasury settlement mismatch");
                return;
            }
            cleanup(helper, fixture);
            helper.succeed();
            return;
        }
        if (shipment.stage().terminal() || shipment.stage() == TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED) {
            fail(helper, fixture, "robbery scenario ended unexpectedly: " + shipment.stage());
            return;
        }
        helper.runAfterDelay(5, () -> pollRobbery(helper, fixture, attempt + 1));
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 200, required = true)
    public static void destroyedCaravanDropsCargoRefundsEscrowAndCancelReturnsPhysicalCargo(
            GameTestHelper helper) throws Exception {
        Fixture fixture;
        try {
            fixture = setup(helper, 150L, 0, false);
        } catch (Exception e) {
            helper.fail("trade caravan destruction setup failed: " + e.getMessage());
            return;
        }
        try {
            TradeCaravanService service = TradeCaravanService.current().orElseThrow();
            NewFrontiersWorldData data = service.data();
            ServerLevel level = helper.getLevel();
            Entity carrier = level.getEntity(fixture.carrierId);
            if (!(carrier instanceof TradeCaravanEntity caravan)) {
                fail(helper, fixture, "carrier missing before destruction");
                return;
            }
            BlockPos deathPos = caravan.blockPosition();
            caravan.hurt(level.damageSources().generic(), 10_000.0F);
            TradeCaravanRecords.TradeShipmentRecord lost = data.tradeShipment(fixture.shipmentId).orElseThrow();
            if (lost.stage() != TradeCaravanRecords.ShipmentStage.LOST) {
                fail(helper, fixture, "destroyed caravan was not marked LOST: " + lost.stage());
                return;
            }
            long localAfterDestruction = data.economy(fixture.sourceId).orElseThrow().currencyBalance()
                    + data.economy(fixture.destinationId).orElseThrow().currencyBalance()
                    + data.tradeCaravanPurse(fixture.shipmentId).map(p -> p.remaining()).orElse(0L);
            if (data.economy(fixture.sourceId).orElseThrow().currencyBalance() != fixture.sourceBefore
                    || localAfterDestruction != fixture.sourceBefore + fixture.destinationBefore) {
                fail(helper, fixture, "destroyed caravan did not refund escrow preserving local supply");
                return;
            }
            int dropped = countItemsNear(level, deathPos, Items.WHEAT, 4.0D);
            if (dropped != CARGO_ITEMS) {
                fail(helper, fixture, "destroyed caravan did not physically drop exact cargo: " + dropped);
                return;
            }
            TradeCaravanRecords.TradeIncidentRecord destruction = data.tradeIncidents().stream()
                    .filter(i -> i.shipmentId().equals(fixture.shipmentId)
                            && i.type() == TradeCaravanRecords.IncidentType.DESTRUCTION)
                    .findFirst().orElse(null);
            if (destruction == null || destruction.cargo().isEmpty()) {
                fail(helper, fixture, "destruction incident missing physical cargo record");
                return;
            }
            boolean rejectedTerminalRecovery = false;
            try {
                service.recover(fixture.shipmentId);
            } catch (SettlementDataException expected) {
                rejectedTerminalRecovery = true;
            }
            if (!rejectedTerminalRecovery) {
                fail(helper, fixture, "terminal shipment allowed recovery");
                return;
            }

            // Second shipment: explicit cancellation while carrier is at the source start.
            Container sourceChest = (Container) level.getBlockEntity(fixture.sourceChest);
            if (sourceChest == null) {
                fail(helper, fixture, "source chest missing for cancel");
                return;
            }
            sourceChest.setItem(0, new ItemStack(Items.WHEAT, 10));
            sourceChest.setChanged();
            long sourceBeforeCancel = data.economy(fixture.sourceId).orElseThrow().currencyBalance();
            TradeCaravanRecords.TradeShipmentRecord second = service.dispatch(fixture.sourceId,
                    fixture.destinationId, ResourceLocation.parse("minecraft:wheat"), 10, 50L, 0);
            TradeCaravanRecords.TradeShipmentRecord cancelled;
            try {
                service.cancel(second.id());
                cancelled = data.tradeShipment(second.id()).orElseThrow();
            } catch (SettlementDataException e) {
                fail(helper, fixture, "cancel failed: " + e.getMessage());
                return;
            }
            if (cancelled.stage() != TradeCaravanRecords.ShipmentStage.CANCELLED) {
                fail(helper, fixture, "cancel did not cancel at source: " + cancelled.stage() + " "
                        + cancelled.message());
                return;
            }
            if (count(sourceChest, Items.WHEAT) != 10) {
                fail(helper, fixture, "cancel did not return physical cargo to source warehouse: "
                        + count(sourceChest, Items.WHEAT));
                return;
            }
            if (data.economy(fixture.sourceId).orElseThrow().currencyBalance() != sourceBeforeCancel
                    || data.economy(fixture.destinationId).orElseThrow().currencyBalance()
                    != fixture.destinationBefore) {
                fail(helper, fixture, "cancel did not refund escrow preserving local treasury balances");
                return;
            }
            if (data.tradeCaravanPurse(second.id()).orElseThrow().remaining() != 0L) {
                fail(helper, fixture, "cancel left escrow remaining");
                return;
            }
            cleanup(helper, fixture);
            helper.succeed();
        } catch (Exception e) {
            fail(helper, fixture, "destruction/cancel test failed: " + e);
        }
    }
}
