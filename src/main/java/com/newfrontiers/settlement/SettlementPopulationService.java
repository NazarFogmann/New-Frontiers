// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementPopulationState;
import com.newfrontiers.npc.NpcDataException;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.production.ProductionSiteService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.slf4j.LoggerFactory;

/**
 * Derives and persists {@link SettlementPopulationState} from authoritative living resident
 * {@link NpcRecord}s and the current housing/workforce accounting. All population mutations should
 * call {@link #syncPopulation(NewFrontiersWorldData, UUID, long)} so the aggregate settlement
 * population and the population state stay aligned.
 */
public class SettlementPopulationService {
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger(SettlementPopulationService.class);

    private final NewFrontiersWorldData data;
    private static volatile SettlementPopulationService current;

    public SettlementPopulationService(NewFrontiersWorldData data) {
        this.data = data;
    }

    public SettlementPopulationService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData());
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public static Optional<SettlementPopulationService> current() {
        return Optional.ofNullable(current);
    }

    public static void setCurrent(SettlementPopulationService service) {
        current = service;
    }

    public static SettlementPopulationService load(SettlementService settlements) {
        SettlementPopulationService service = new SettlementPopulationService(settlements);
        current = service;
        return service;
    }

    public static void clear() {
        current = null;
    }

    public static SettlementPopulationService forData(NewFrontiersWorldData data) {
        return new SettlementPopulationService(data);
    }

    public static SettlementPopulationService forSettlements(SettlementService settlements) {
        return new SettlementPopulationService(settlements);
    }

    // --- derivation ---------------------------------------------------------------

    public SettlementPopulationState deriveState(UUID settlementId, long tick) {
        return derive(settlementId, tick);
    }

    public SettlementPopulationState derive(UUID settlementId, long tick) {
        return calculate(settlementId, tick);
    }

    public SettlementPopulationState calculate(UUID settlementId, long tick) {
        return recompute(settlementId, tick);
    }

    public SettlementPopulationState recompute(UUID settlementId, long tick) {
        int total = totalPopulation(settlementId);
        int housingCapacity = housingCapacity(settlementId);
        int occupiedHousing = housingCapacity == 0 ? total : Math.min(total, housingCapacity);
        int populationCapacity = housingCapacity;
        int assigned = assignedWorkforce(settlementId);
        int unavailable = unavailableWorkforce(settlementId, total, housingCapacity);
        int available = Math.max(0, total - assigned - unavailable);
        if (available + assigned + unavailable != total) {
            available = Math.max(0, total - assigned - unavailable);
        }
        long safeTick = Math.max(0L, tick);
        return new SettlementPopulationState(settlementId, total, available, assigned, unavailable,
                housingCapacity, occupiedHousing, populationCapacity, safeTick);
    }

    public SettlementPopulationState state(UUID settlementId, long tick) {
        return deriveState(settlementId, tick);
    }

    public SettlementPopulationState get(UUID settlementId, long tick) {
        return deriveState(settlementId, tick);
    }

    public SettlementPopulationState populationState(UUID settlementId, long tick) {
        return deriveState(settlementId, tick);
    }

    public SettlementPopulationState forSettlement(UUID settlementId, long tick) {
        return deriveState(settlementId, tick);
    }

    // --- counts -------------------------------------------------------------------

    public List<NpcRecord> residents(UUID settlementId) {
        List<NpcRecord> result = new ArrayList<>();
        if (data == null || settlementId == null) return result;
        for (NpcRecord record : data.npcsForSettlement(settlementId)) {
            if (record.isAlive() && record.isResident()) result.add(record);
        }
        return result;
    }

    public int totalPopulation(UUID settlementId) {
        return residents(settlementId).size();
    }

    public int livingResidentCount(UUID settlementId) {
        return totalPopulation(settlementId);
    }

    public int population(UUID settlementId) {
        return totalPopulation(settlementId);
    }

    public static int housingCapacity(NewFrontiersWorldData data, UUID settlementId) {
        if (data == null || settlementId == null) return 0;
        return new SettlementPopulationService(data).housingCapacity(settlementId);
    }

    public int housingCapacity(UUID settlementId) {
        if (data == null || settlementId == null) return 0;
        int capacity = 0;
        BuildingRegistry registry = safeRegistry();
        if (registry != null) {
            for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
                BuildingDefinition definition = registry.get(building.buildingId()).orElse(null);
                if (definition != null && definition.category() == BuildingCategory.HOUSING) {
                    capacity = (int) Math.min(Integer.MAX_VALUE, (long) capacity + definition.residentialCapacity());
                }
            }
        }
        // Production-site dormitories also house workers.
        try {
            for (Object site : data.productionSites()) {
                // reflection-free: ProductionSiteService state is not needed here; use data only.
            }
        } catch (RuntimeException ignored) {
        }
        // Best-effort: include active production-site dormitories when accessible.
        try {
            Class<?> siteClass = Class.forName("com.newfrontiers.production.ProductionSiteRecord");
            for (Object site : data.productionSites()) {
                java.lang.reflect.Method owner = siteClass.getMethod("ownerSettlementId");
                Object ownerId = owner.invoke(site);
                if (!settlementId.equals(ownerId)) continue;
                java.lang.reflect.Method status = siteClass.getMethod("status");
                Object st = status.invoke(site);
                if (!"ACTIVE".equals(String.valueOf(st))) continue;
                java.lang.reflect.Method dorm = siteClass.getMethod("dormitoryCapacity");
                int value = ((Number) dorm.invoke(site)).intValue();
                capacity = (int) Math.min(Integer.MAX_VALUE, (long) capacity + value);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return Math.max(0, capacity);
    }

    private static BuildingRegistry safeRegistry() {
        try {
            return BuildingRegistry.current();
        } catch (RuntimeException e) {
            return null;
        }
    }

    public int assignedWorkforce(UUID settlementId) {
        if (data == null || settlementId == null) return 0;
        java.util.Set<UUID> assigned = new java.util.LinkedHashSet<>();
        // Worker assignments
        try {
            for (Object worker : data.workers()) {
                // WorkerAssignment record
                java.lang.reflect.Method npc = worker.getClass().getMethod("npcId");
                UUID npcId = (UUID) npc.invoke(worker);
                java.lang.reflect.Method status = worker.getClass().getMethod("status");
                Object st = status.invoke(worker);
                String statusName = String.valueOf(st);
                if ("RELEASED".equals(statusName)) continue;
                NpcRecord owner = data.npc(npcId).orElse(null);
                if (owner == null || !owner.isAlive() || !owner.isResident()
                        || !settlementId.equals(owner.settlementId())) continue;
                assigned.add(npcId);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        // Daily-life worksite assignments
        try {
            for (Object schedule : data.dailySchedules()) {
                Class<?> cls = schedule.getClass();
                java.lang.reflect.Method npc = cls.getMethod("npcId");
                UUID npcId = (UUID) npc.invoke(schedule);
                java.lang.reflect.Method worksite = cls.getMethod("worksiteId");
                Object ws = worksite.invoke(schedule);
                if (ws == null) continue;
                NpcRecord owner = data.npc(npcId).orElse(null);
                if (owner == null || !owner.isAlive() || !owner.isResident()
                        || !settlementId.equals(owner.settlementId())) continue;
                assigned.add(npcId);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        java.util.Set<UUID> mobilized = com.newfrontiers.warfare.FactionWarfareService.current()
                .map(service -> service.mobilizedNpcIds(settlementId))
                .orElse(java.util.Set.of());
        assigned.removeAll(mobilized);
        return assigned.size();
    }

    public int unavailableWorkforce(UUID settlementId) {
        return unavailableWorkforce(settlementId, totalPopulation(settlementId), housingCapacity(settlementId));
    }

    public int unavailableWorkforce(UUID settlementId, int total, int housingCapacity) {
        if (total <= 0) return 0;
        // Residents beyond housing capacity are temporarily unavailable.
        int housingShortfall = housingCapacity > 0 ? Math.max(0, total - housingCapacity) : 0;
        return Math.min(total, housingShortfall);
    }

    public int availableWorkforce(UUID settlementId) {
        int total = totalPopulation(settlementId);
        int assigned = assignedWorkforce(settlementId);
        int unavailable = unavailableWorkforce(settlementId);
        int mobilized = com.newfrontiers.warfare.FactionWarfareService.current()
                .map(service -> service.mobilizedNpcIds(settlementId))
                .orElse(java.util.Set.of()).stream()
                .filter(id -> data.npc(id).map(NpcRecord::isAlive).orElse(false)).mapToInt(id -> 1).sum();
        return Math.max(0, total - assigned - unavailable - mobilized);
    }

    public int occupiedHousing(UUID settlementId) {
        return Math.min(totalPopulation(settlementId),
                housingCapacity(settlementId) == 0 ? totalPopulation(settlementId) : housingCapacity(settlementId));
    }

    public int populationCapacity(UUID settlementId) {
        return housingCapacity(settlementId);
    }

    // --- mutation -----------------------------------------------------------------

    public void update(UUID settlementId, long tick) throws SettlementDataException {
        sync(settlementId, tick);
    }

    public void sync(UUID settlementId, long tick) throws SettlementDataException {
        reconcile(settlementId, tick);
    }

    public void reconcile(UUID settlementId, long tick) throws SettlementDataException {
        if (data == null) throw new SettlementDataException("world data is required");
        if (settlementId == null) throw new SettlementDataException("settlement id is required");
        if (!data.settlements().stream().anyMatch(s -> s.id().equals(settlementId))) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        // Keep the aggregate settlement population aligned with durable identities.
        int alive = totalPopulation(settlementId);
        SettlementRecord currentSettlement = data.get(settlementId).orElse(null);
        if (currentSettlement != null && currentSettlement.population() != alive) {
            SettlementRecord updated = new SettlementRecord(currentSettlement.id(), currentSettlement.name(),
                    currentSettlement.cultureId(), currentSettlement.factionId(), currentSettlement.dimension(),
                    currentSettlement.center(), currentSettlement.stage(), alive, currentSettlement.foundedTick());
            data.update(updated);
        }
        SettlementPopulationState state = deriveState(settlementId, tick);
        Optional<SettlementPopulationState> existing = data.populationState(settlementId);
        if (existing.isPresent()) {
            data.updatePopulationState(state);
        } else {
            data.addPopulationState(state);
        }
    }

    public void updateState(UUID settlementId, long tick) throws SettlementDataException {
        update(settlementId, tick);
    }

    public void syncPopulation(UUID settlementId, long tick) throws SettlementDataException {
        update(settlementId, tick);
    }

    public void reconcilePopulation(UUID settlementId, long tick) throws SettlementDataException {
        update(settlementId, tick);
    }

    public void upsert(UUID settlementId, long tick) throws SettlementDataException {
        update(settlementId, tick);
    }

    public static void syncPopulation(NewFrontiersWorldData data, UUID settlementId, long tick) {
        if (data == null || settlementId == null) return;
        try {
            new SettlementPopulationService(data).update(settlementId, tick);
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not sync population state for {}: {}", settlementId, e.getMessage());
        }
    }

    // --- transactional helper for resident creation ------------------------------

    public static NpcRecord createResident(NewFrontiersWorldData data, UUID settlementId, String name,
            ResourceKey<Level> dimension, BlockPos homePosition, long createdTick, String profession)
            throws SettlementDataException, NpcDataException {
        if (data == null) throw new SettlementDataException("world data is required");
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new NpcDataException("unknown settlement: " + settlementId));
        if (!data.isSettlementActive(settlementId)) {
            throw new NpcDataException("settlement is not active: " + settlementId);
        }
        if (dimension == null || !dimension.equals(settlement.dimension())) {
            throw new NpcDataException("NPC dimension does not match settlement");
        }
        if (homePosition == null) throw new NpcDataException("home position is required");
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name == null || name.isBlank()
                ? "Resident" : name, settlement.cultureId(), settlement.blocId(),
                profession == null ? "" : profession, dimension, homePosition, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, Math.max(0L, createdTick));
        data.addNpc(record);
        syncPopulation(data, settlementId, Math.max(0L, createdTick));
        return record;
    }

    // Need imports for SettlementRecord, SettlementDataException, NpcDataException, NpcNeeds, NpcLifeState
}
