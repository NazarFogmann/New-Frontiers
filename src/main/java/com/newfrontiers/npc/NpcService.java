// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.politics.CultureProfile;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import com.newfrontiers.warfare.HostileMobNpcTargetGoal;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-thread NPC registry and physical-representation reconciliation.
 *
 * <p>The record is authoritative. This service only links, spawns or removes entities when
 * explicitly commanded or when an entity joins a loaded level. It never scans unloaded chunks and
 * never force-loads a chunk. Absence of a loaded entity is never interpreted as death.</p>
 */
public final class NpcService {
    private static final Logger LOGGER = LoggerFactory.getLogger(NpcService.class);
    private static final Comparator<NpcRecord> DISPLAY_ORDER =
            Comparator.comparing(NpcRecord::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(record -> record.id().toString());

    private static NpcService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;

    private NpcService(SettlementService settlements) {
        this.settlements = settlements;
        this.data = settlements.worldData();
    }

    public static NpcService load(SettlementService settlements, MinecraftServer server) {
        NpcService service = new NpcService(settlements);
        current = service;
        if (settlements.isWritable()) {
            service.reconcileLoadedEntities(server);
        } else {
            LOGGER.warn("NPC reconciliation skipped because the registry is read-only");
        }
        LOGGER.info("NPC service ready: {} record(s), {} physical entity link(s)",
                service.data.npcCount(),
                service.data.npcs().stream().filter(NpcRecord::hasEntityLink).count());
        return service;
    }

    public static Optional<NpcService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public NpcRecord create(
            UUID settlementId,
            String name,
            Level level,
            BlockPos homePosition,
            long createdTick) throws NpcDataException, SettlementDataException {
        return createRecord(settlementId, name, level, homePosition, createdTick, NpcRecord.NO_PROFESSION);
    }

    /** Creates a temporary caravan escort that does not count as a settlement resident. */
    public NpcRecord createEscort(
            UUID settlementId,
            String name,
            Level level,
            BlockPos homePosition,
            long createdTick) throws NpcDataException, SettlementDataException {
        return createRecord(settlementId, name, level, homePosition, createdTick,
                NpcRecord.CARAVAN_ESCORT_PROFESSION);
    }

    private NpcRecord createRecord(UUID settlementId, String name, Level level, BlockPos homePosition,
            long createdTick, String profession) throws NpcDataException, SettlementDataException {
        if (level == null) {
            throw new NpcDataException("level is required");
        }
        SettlementRecord settlement = validateCreation(data, settlementId, level.dimension(), homePosition);
        ResourceLocation cultureId = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation blocId = ResourceLocation.tryParse(settlement.blocId());
        if (cultureId == null || blocId == null) {
            throw new NpcDataException("settlement has invalid culture/bloc identifiers");
        }
        CultureProfile profile = PoliticalRegistry.current().culture(cultureId)
                .orElseThrow(() -> new NpcDataException("settlement culture is not defined: " + cultureId));
        PoliticalRegistry.IdentityResult identity = PoliticalRegistry.current().validateIdentity(
                profile.id(), blocId);
        if (!identity.isValid()) {
            throw new NpcDataException("settlement identity is unresolved: " + identity.message());
        }
        NpcRecord record = new NpcRecord(
                UUID.randomUUID(),
                settlementId,
                name,
                profile.id().toString(),
                blocId.toString(),
                profession,
                level.dimension(),
                homePosition,
                null,
                NpcNeeds.initial(),
                NpcLifeState.ALIVE,
                null,
                createdTick);
        data.addNpc(record);
        try {
            if (record.isResident()) syncSettlementPopulation(settlementId, createdTick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                data.removeNpc(record.id());
            } catch (SettlementDataException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        return record;
    }

    static SettlementRecord validateCreation(NewFrontiersWorldData data, UUID settlementId,
            ResourceKey<Level> dimension, BlockPos homePosition)
            throws NpcDataException, SettlementDataException {
        if (dimension == null) {
            throw new NpcDataException("level is required");
        }
        if (homePosition == null) {
            throw new NpcDataException("home position is required");
        }
        if (!data.isWritable()) {
            throw new SettlementDataException("NPC registry is read-only");
        }
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new NpcDataException("unknown settlement: " + settlementId));
        if (!data.isSettlementActive(settlementId)) {
            throw new NpcDataException("settlement is not active: " + settlementId);
        }
        if (!dimension.equals(settlement.dimension())) {
            throw new NpcDataException("NPC dimension " + dimension.location() + " does not match settlement "
                    + settlement.dimension().location());
        }
        return settlement;
    }

    static int residentPopulation(NewFrontiersWorldData data, UUID settlementId) {
        int alive = 0;
        for (NpcRecord record : data.npcsForSettlement(settlementId)) {
            if (record.isAlive() && record.isResident()) {
                alive++;
            }
        }
        return alive;
    }

    private void syncSettlementPopulation(UUID settlementId, long tick) throws SettlementDataException {
        int alive = residentPopulation(data, settlementId);
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement != null && settlement.population() != alive) {
            data.update(new SettlementRecord(settlement.id(), settlement.name(), settlement.cultureId(),
                    settlement.factionId(), settlement.dimension(), settlement.center(), settlement.stage(),
                    alive, settlement.foundedTick()));
        }
        com.newfrontiers.lifecycle.SettlementLifecycleService.current()
                .ifPresent(service -> service.requestReconcile(settlementId));
    }

    public List<NpcRecord> list(UUID settlementId) {
        return data.npcsForSettlement(settlementId).stream().sorted(DISPLAY_ORDER).toList();
    }

    public Optional<NpcRecord> get(UUID npcId) {
        return data.npc(npcId);
    }

    public Optional<NpcRecord> delete(UUID npcId, MinecraftServer server) throws SettlementDataException {
        Optional<NpcRecord> record = data.npc(npcId);
        if (record.isEmpty()) {
            return Optional.empty();
        }
        discardLoadedEntities(server, npcId);
        com.newfrontiers.dailylife.DailyLifeService.onNpcRemoved(npcId);
        cleanupNpcRecords(data, npcId);
        data.removeNpc(npcId);
        if (record.get().isResident()) {
            syncSettlementPopulation(record.get().settlementId(), server == null ? 0L : server.getTickCount());
        }
        return record;
    }

    public void deleteForSettlement(UUID settlementId, MinecraftServer server) throws SettlementDataException {
        List<NpcRecord> records = data.npcsForSettlement(settlementId);
        Set<UUID> npcIds = new HashSet<>();
        for (NpcRecord record : records) {
            npcIds.add(record.id());
        }
        if (!npcIds.isEmpty() && server != null) {
            // Batch entity lookup: one pass across loaded levels instead of one scan per record.
            for (ServerLevel level : server.getAllLevels()) {
                for (Entity entity : level.getEntities().getAll()) {
                    if (entity instanceof NpcEntity npc && npc.getNpcId() != null
                            && npcIds.contains(npc.getNpcId())) {
                        npc.discard();
                    }
                }
            }
        }
        for (NpcRecord record : records) {
            com.newfrontiers.dailylife.DailyLifeService.onNpcRemoved(record.id());
            cleanupNpcRecords(data, record.id());
            data.removeNpc(record.id());
        }
        syncSettlementPopulation(settlementId, server == null ? 0L : server.getTickCount());
    }

    /** Removes all persisted records linked to an NPC using existing WorldData APIs. */
    static void cleanupNpcRecords(NewFrontiersWorldData data, UUID npcId) throws SettlementDataException {
        if (data == null || npcId == null) {
            return;
        }
        data.removeLoadout(npcId);
        data.removeNpcPurse(npcId);
        data.removeDailySchedule(npcId);
        for (BedReservationRecord reservation : data.bedReservations()) {
            if (npcId.equals(reservation.npcId())) {
                data.removeBedReservation(reservation.key());
            }
        }
        for (ArmoryRecords.DeathRecoveryRecord recovery : data.deathRecoveries()) {
            if (npcId.equals(recovery.npcId())) {
                data.removeDeathRecovery(recovery.id());
            }
        }
        for (ArmoryRecords.MoneyLootRecord loot : data.moneyLoot()) {
            if (npcId.equals(loot.npcId())) {
                data.removeMoneyLoot(loot.id());
            }
        }
        for (WorkerAssignment worker : data.workers()) {
            if (npcId.equals(worker.npcId())) {
                data.removeWorker(worker.id());
            }
        }
    }

    public ActionResult spawn(MinecraftServer server, UUID npcId) {
        Optional<NpcRecord> found = data.npc(npcId);
        if (found.isEmpty()) {
            return ActionResult.failure("No NPC with id " + npcId);
        }
        NpcRecord record = found.get();
        if (!record.isAlive()) {
            return ActionResult.failure("NPC is dead and will not be respawned");
        }
        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) {
            return ActionResult.failure("Dimension is not loaded: " + record.dimension().location());
        }

        ActionResult reconciled = reconcile(server, npcId);
        record = data.npc(npcId).orElseThrow();
        if (record.hasEntityLink()) {
            Entity linked = level.getEntity(record.entityUuid());
            if (linked instanceof NpcEntity npc && npcId.equals(npc.getNpcId())) {
                return ActionResult.success("NPC already represented by entity " + linked.getUUID()
                        + " (" + reconciled.message() + ")");
            }
            if (!level.isLoaded(record.homePosition())) {
                return ActionResult.failure(
                        "NPC has a linked entity that is not loaded; refusing to spawn a duplicate");
            }
            // The home chunk is loaded, so reconcile has already cleared a stale link. Reaching here
            // means another entity still owns the link; do not duplicate it.
            return ActionResult.failure("NPC entity link is still active; reconcile after its chunk loads");
        }
        if (!level.isLoaded(record.homePosition())) {
            return ActionResult.failure("Home chunk is not loaded; spawning would force-load a chunk");
        }

        NpcEntity entity = NpcRegistry.NPC.get().create(level);
        if (entity == null) {
            return ActionResult.failure("Entity type is not enabled in this level");
        }
        entity.setNpcId(record.id());
        entity.moveTo(record.homePosition().getX() + 0.5D,
                record.homePosition().getY(),
                record.homePosition().getZ() + 0.5D,
                0.0F,
                0.0F);
        // Phase 11: AI is enabled so faction-hostile residents can pathfind and fight with real
        // melee attacks; no random wandering goal is registered, so peaceful NPCs remain idle.
        configureNavigation(entity);
        entity.setNoAi(false);
        entity.setPersistenceRequired();
        entity.setCustomName(Component.literal(record.name()));
        entity.setCustomNameVisible(true);
        if (!level.addFreshEntity(entity)) {
            return ActionResult.failure("Level rejected the NPC entity");
        }

        NpcRecord afterSpawn = data.npc(npcId).orElseThrow();
        if (!afterSpawn.hasEntityLink()) {
            try {
                data.updateNpc(afterSpawn.withEntityUuid(entity.getUUID()));
            } catch (SettlementDataException e) {
                return ActionResult.failure("NPC spawned but link could not be persisted: " + e.getMessage());
            }
        }
        return ActionResult.success("Spawned NPC entity " + entity.getUUID());
    }

    public ActionResult reconcile(MinecraftServer server, UUID npcId) {
        Optional<NpcRecord> found = data.npc(npcId);
        if (found.isEmpty()) {
            return ActionResult.failure("No NPC with id " + npcId);
        }
        NpcRecord record = found.get();
        List<NpcEntity> loaded = findLoadedEntities(server, npcId);

        if (!record.isAlive()) {
            for (NpcEntity entity : loaded) {
                entity.discard();
            }
            if (record.hasEntityLink()) {
                try {
                    data.updateNpc(record.withEntityUuid(null));
                } catch (SettlementDataException e) {
                    return ActionResult.failure("Dead NPC cleanup could not be saved: " + e.getMessage());
                }
            }
            return new ActionResult(true, "Dead NPC is not respawned; removed " + loaded.size()
                    + " loaded representation(s)", loaded.size());
        }

        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) {
            return ActionResult.failure("Dimension is not loaded: " + record.dimension().location());
        }

        if (loaded.isEmpty()) {
            if (record.hasEntityLink() && level.isLoaded(record.homePosition())) {
                try {
                    data.updateNpc(record.withEntityUuid(null));
                } catch (SettlementDataException e) {
                    return ActionResult.failure("Stale link could not be cleared: " + e.getMessage());
                }
                return ActionResult.success("Cleared stale entity link; no live entity in loaded chunks");
            }
            return ActionResult.success(record.hasEntityLink()
                    ? "Linked entity's chunk is not loaded; reconciliation deferred"
                    : "No physical representation; no action");
        }

        NpcEntity preferred = loaded.stream()
                .filter(entity -> record.entityUuid() != null && record.entityUuid().equals(entity.getUUID()))
                .findFirst()
                .orElse(loaded.getFirst());
        int duplicates = 0;
        for (NpcEntity entity : loaded) {
            if (entity != preferred) {
                entity.discard();
                duplicates++;
            }
        }
        if (!preferred.getUUID().equals(record.entityUuid())) {
            try {
                data.updateNpc(record.withEntityUuid(preferred.getUUID()));
            } catch (SettlementDataException e) {
                return ActionResult.failure("Entity link could not be saved: " + e.getMessage());
            }
        }
        return new ActionResult(true, "NPC linked to entity " + preferred.getUUID()
                + (duplicates > 0 ? "; removed " + duplicates + " duplicate(s)" : ""), duplicates);
    }

    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel)) {
            return;
        }
        if (event.getEntity() instanceof Mob mob && mob instanceof Enemy) {
            for (WrappedGoal wrapped : mob.targetSelector.getAvailableGoals()) {
                if (wrapped.getGoal() instanceof HostileMobNpcTargetGoal) {
                    return;
                }
            }
            mob.targetSelector.addGoal(2, new HostileMobNpcTargetGoal(mob));
            return;
        }
        if (!(event.getEntity() instanceof NpcEntity entity)) {
            return;
        }
        NpcService service = current;
        if (service == null) {
            return;
        }
        if (!service.acceptEntity(entity)) {
            event.setCanceled(true);
            return;
        }
        configureNavigation(entity);
        com.newfrontiers.dailylife.DailyLifeService.onEntityJoin(entity);
    }

    private static void configureNavigation(NpcEntity entity) {
        if (entity.getNavigation() instanceof GroundPathNavigation ground) {
            ground.setCanOpenDoors(true);
            ground.setCanPassDoors(true);
        }
    }

    public static void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof NpcEntity entity)) {
            return;
        }
        NpcService service = current;
        if (service == null || entity.getNpcId() == null) {
            return;
        }
        // Generation 2.6: capture actual armory equipment/ammunition and personal purse proceeds
        // through the persistent exactly-once death transaction before the NPC becomes DEAD.
        com.newfrontiers.armory.ArmoryService.onNpcDeath(entity);
        com.newfrontiers.dailylife.DailyLifeService.onNpcDeath(entity.getNpcId());
        service.markDead(entity.getNpcId());
    }

    private boolean acceptEntity(NpcEntity entity) {
        if (!data.isWritable()) {
            // In read-only recovery mode we must not delete world entities while the NPC registry
            // cannot be interpreted or repaired.
            return true;
        }
        UUID npcId = entity.getNpcId();
        if (npcId == null) {
            LOGGER.warn("Discarding NPC entity {} without an NPC id", entity.getUUID());
            entity.discard();
            return false;
        }
        Optional<NpcRecord> found = data.npc(npcId);
        if (found.isEmpty() || !found.get().isAlive()) {
            LOGGER.warn("Discarding NPC entity {} for missing/dead record {}", entity.getUUID(), npcId);
            entity.discard();
            return false;
        }
        NpcRecord record = found.get();
        if (record.entityUuid() == null) {
            try {
                data.updateNpc(record.withEntityUuid(entity.getUUID()));
            } catch (SettlementDataException e) {
                LOGGER.error("Could not link NPC entity {} to record {}", entity.getUUID(), npcId, e);
                entity.discard();
                return false;
            }
            return true;
        }
        if (!record.entityUuid().equals(entity.getUUID())) {
            LOGGER.warn("Discarding duplicate NPC entity {} for record {} (linked={})",
                    entity.getUUID(), npcId, record.entityUuid());
            entity.discard();
            return false;
        }
        return true;
    }

    private void markDead(UUID npcId) {
        data.npc(npcId).ifPresent(record -> {
            if (!record.isAlive()) {
                return;
            }
            try {
                data.updateNpc(record.withLifeState(NpcLifeState.DEAD).withEntityUuid(null));
                LOGGER.info("NPC {} marked dead", npcId);
                syncSettlementPopulation(record.settlementId(), record.createdTick());
            } catch (SettlementDataException e) {
                LOGGER.error("Could not persist death state for NPC {}", npcId, e);
            }
        });
    }

    private void reconcileLoadedEntities(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getEntities().getAll()) {
                if (entity instanceof NpcEntity npc) {
                    acceptEntity(npc);
                }
            }
        }
    }

    private List<NpcEntity> findLoadedEntities(MinecraftServer server, UUID npcId) {
        List<NpcEntity> result = new ArrayList<>();
        if (server == null) {
            return result;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getEntities().getAll()) {
                if (entity instanceof NpcEntity npc && npcId.equals(npc.getNpcId())) {
                    result.add(npc);
                }
            }
        }
        return result;
    }

    private void discardLoadedEntities(MinecraftServer server, UUID npcId) {
        for (NpcEntity entity : findLoadedEntities(server, npcId)) {
            entity.discard();
        }
    }

    /** Result of a physical representation operation. */
    public record ActionResult(boolean success, String message, int duplicatesRemoved) {
        public static ActionResult success(String message) {
            return new ActionResult(true, message, 0);
        }

        public static ActionResult failure(String message) {
            return new ActionResult(false, message, 0);
        }
    }
}
