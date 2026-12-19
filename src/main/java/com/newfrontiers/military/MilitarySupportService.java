// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.SettlementDevelopmentProject;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.protection.ProtectionService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Simple Artillery &amp; Military Transport support loop: real Superb Warfare vehicle/mortar
 * associations with virtual crews, active-battle forward headquarters (ammunition only) and
 * proximity-based military outpost maintenance (repair + supported energy/fuel only).
 *
 * <p>No military trains, cargo routes, physical ammunition warehouses, crew NPC entities or
 * alternate projectile systems exist here. All chunk access is loaded-only.</p>
 */
public final class MilitarySupportService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MilitarySupportService.class);
    public static final String TASK_KEY = "military:support";
    public static final String CATEGORY = "military";
    public static final int MAX_VEHICLES_PER_PASS = 64;
    public static final int MAX_HEADQUARTERS_PER_PASS = 16;
    public static final double HEADQUARTERS_DISTANCE = 100.0;
    public static final double HEADQUARTERS_MIN_DISTANCE = 80.0;
    public static final double HEADQUARTERS_MAX_DISTANCE = 120.0;
    public static final double HEADQUARTERS_SUPPLY_RADIUS = 12.0;
    public static final String HEADQUARTERS_MARKER_BLOCK = "superbwarfare:sandbag";
    public static final int MAINTENANCE_DURATION_TICKS = MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS;
    private static final int MAX_AMMO_STOCK = 100_000;

    private static MilitarySupportService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SuperbWarfareAdapter sw;
    private final com.newfrontiers.core.simulation.SimulationScheduler scheduler;
    private boolean active = true;
    private LongSupplier clock;
    private int vehicleCursor;
    private final Map<UUID, Long> headquartersDeferredUntil = new HashMap<>();
    private long passes;
    private long vehiclesObserved;
    private long headquartersEnsured;
    private long headquartersCleaned;
    private long replenishmentOperations;
    private long replenishedItems;
    private long maintenanceCompletions;
    private long failedTicks;
    private long lastTickNanos;
    private long worstTickNanos;

    public MilitarySupportService(NewFrontiersWorldData data, MinecraftServer server,
            SuperbWarfareAdapter sw, com.newfrontiers.core.simulation.SimulationScheduler scheduler) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.sw = Objects.requireNonNull(sw, "sw");
        this.scheduler = scheduler;
    }

    public static MilitarySupportService start(SettlementService settlements,
            com.newfrontiers.core.simulation.SimulationScheduler scheduler, MinecraftServer server) {
        SuperbWarfareAdapter adapter = MilitaryRuntime.current()
                .map(MilitaryService::adapter).orElseGet(ReflectiveSuperbWarfareAdapter::new);
        MilitarySupportService service = new MilitarySupportService(settlements.worldData(), server,
                adapter, scheduler);
        current = service;
        service.schedule();
        LOGGER.info("Military support service ready: {} vehicle(s), {} forward headquarters, {} outpost(s), SW={}",
                service.data.militaryVehicles().size(), service.data.forwardHeadquarters().size(),
                service.data.militaryOutposts().size(), adapter.available());
        return service;
    }

    public static Optional<MilitarySupportService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public MilitarySupportService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? null : supplier;
        return this;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    /** Narrow Superb Warfare compatibility adapter used by the vehicle gunner controller. */
    public SuperbWarfareAdapter adapter() {
        return sw;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(20L, 27, TASK_KEY, CATEGORY, this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) {
            return;
        }
        try {
            tick();
        } catch (RuntimeException e) {
            failedTicks++;
            LOGGER.error("Military support pass failed", e);
        } finally {
            schedule();
        }
    }

    private long now() {
        if (clock != null) {
            return Math.max(0L, clock.getAsLong());
        }
        return server == null ? 0L : Math.max(0L, server.overworld().getGameTime());
    }

    public void tick() {
        long started = System.nanoTime();
        passes++;
        long now = now();
        try {
            reconcileHeadquarters(now);
            reconcileOutposts(now);
            processVehicleWindow(now);
        } catch (Exception e) {
            failedTicks++;
            LOGGER.warn("Military support tick failed: {}", e.getMessage());
        } finally {
            lastTickNanos = Math.max(0L, System.nanoTime() - started);
            if (lastTickNanos > worstTickNanos) {
                worstTickNanos = lastTickNanos;
            }
        }
    }

    // --- ownership helpers --------------------------------------------------------------------

    private record Ownership(MilitaryOrganization organization, SettlementRecord settlement,
            String faction, ServerLevel level) {
    }

    private Ownership requireOwnership(UUID organizationId) throws SettlementDataException {
        MilitaryOrganization organization = data.militaryOrganization(organizationId)
                .orElseThrow(() -> new SettlementDataException("unknown military organization: "
                        + organizationId));
        if (!"ACTIVE".equals(organization.status())) {
            throw new SettlementDataException("military organization is not active: "
                    + organization.status());
        }
        SettlementRecord settlement = data.get(organization.settlementId())
                .orElseThrow(() -> new SettlementDataException("organization settlement is missing"));
        if (data.isSettlementDestroyed(settlement.id()) || data.isSettlementLiquidating(settlement.id())
                || !data.isSettlementActive(settlement.id())) {
            throw new SettlementDataException("settlement is not active for military service: "
                    + settlement.id());
        }
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        return new Ownership(organization, settlement, settlement.blocId(), level);
    }

    private String currentFaction(UUID settlementId) {
        SettlementRecord settlement = settlementId == null ? null : data.get(settlementId).orElse(null);
        if (settlement == null || data.isSettlementDestroyed(settlementId)
                || data.isSettlementLiquidating(settlementId) || !data.isSettlementActive(settlementId)) {
            return "";
        }
        return settlement.blocId() == null ? "" : settlement.blocId();
    }

    // --- vehicles and virtual crews ------------------------------------------------------------

    public MilitaryVehicleRecord associateVehicle(UUID organizationId, UUID entityId)
            throws SettlementDataException {
        if (entityId == null) {
            throw new SettlementDataException("entity id is required");
        }
        if (server == null) {
            throw new SettlementDataException("server is not available");
        }
        Ownership ownership = requireOwnership(organizationId);
        for (MilitaryVehicleRecord existing : data.militaryVehicles()) {
            if (!existing.entityId().equals(entityId)) {
                continue;
            }
            if (!existing.organizationId().equals(organizationId)) {
                throw new SettlementDataException("entity is already associated with vehicle "
                        + existing.id() + " under organization " + existing.organizationId());
            }
            if (existing.status() == MilitaryVehicleRecord.Status.DEAD
                    || existing.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
                throw new SettlementDataException("vehicle association is terminal: " + existing.status());
            }
            return existing;
        }
        LoadedEntity loaded = findLoadedEntity(entityId);
        if (loaded == null) {
            throw new SettlementDataException("entity is not loaded in any level; association defers "
                    + "instead of force-loading");
        }
        SuperbWarfareAdapter.VehicleSnapshot snapshot = sw.inspectVehicleEntity(loaded.entity())
                .orElseThrow(() -> new SettlementDataException(
                        "entity is not a real Superb Warfare vehicle or mortar installation"));
        if (!snapshot.entityTypeId().startsWith("superbwarfare:")) {
            throw new SettlementDataException("vehicle type is not Superb Warfare: "
                    + snapshot.entityTypeId());
        }
        return createVehicleRecord(ownership, snapshot, loaded.level().dimension(), now());
    }

    public MilitaryVehicleRecord spawnVehicle(UUID organizationId, String vehicleTypeId, BlockPos pos)
            throws SettlementDataException {
        Ownership ownership = requireOwnership(organizationId);
        if (ownership.level() == null) {
            throw new SettlementDataException("organization settlement dimension is not available");
        }
        if (pos == null) {
            throw new SettlementDataException("vehicle spawn position is required");
        }
        if (!ownership.level().isLoaded(pos)) {
            throw new SettlementDataException("vehicle spawn chunk is not loaded; no force-loading");
        }
        SuperbWarfareAdapter.VehicleSnapshot snapshot = sw.spawnVehicle(ownership.level(), vehicleTypeId, pos)
                .orElseThrow(() -> new SettlementDataException(
                        "Superb Warfare did not spawn a real vehicle " + vehicleTypeId
                                + " at " + pos.toShortString()));
        if (!sw.available() || !snapshot.entityTypeId().startsWith("superbwarfare:")) {
            discardEntity(ownership.level(), snapshot.entityId());
            throw new SettlementDataException("spawned entity is not a Superb Warfare vehicle");
        }
        for (MilitaryVehicleRecord existing : data.militaryVehicles()) {
            if (existing.entityId().equals(snapshot.entityId())) {
                discardEntity(ownership.level(), snapshot.entityId());
                throw new SettlementDataException("spawned vehicle entity already has record "
                        + existing.id());
            }
        }
        try {
            return createVehicleRecord(ownership, snapshot, ownership.level().dimension(), now());
        } catch (SettlementDataException | RuntimeException e) {
            discardEntity(ownership.level(), snapshot.entityId());
            throw e;
        }
    }

    private static void discardEntity(ServerLevel level, UUID entityId) {
        if (level == null || entityId == null) return;
        Entity entity = level.getEntity(entityId);
        if (entity != null && !entity.isRemoved()) {
            entity.discard();
        }
    }

    private MilitaryVehicleRecord createVehicleRecord(Ownership ownership,
            SuperbWarfareAdapter.VehicleSnapshot snapshot, ResourceKey<Level> dimension, long now)
            throws SettlementDataException {
        MilitaryAsset existingAsset = data.militaryAssets().stream()
                .filter(asset -> asset.entityId().equals(snapshot.entityId())).findFirst().orElse(null);
        UUID assetId;
        boolean createdAsset = false;
        if (existingAsset != null) {
            if (!existingAsset.organizationId().equals(ownership.organization().id())) {
                throw new SettlementDataException("entity is already a military asset of organization "
                        + existingAsset.organizationId());
            }
            assetId = existingAsset.id();
            data.updateMilitaryAsset(existingAsset.observed(MilitaryAssetStatus.ACTIVE,
                    snapshot.position(), snapshot.health(), snapshot.maxHealth(), snapshot.energy(),
                    snapshot.ammoCount(), now, "linked to military vehicle support record"));
        } else {
            assetId = UUID.randomUUID();
            MilitaryAsset asset = new MilitaryAsset(assetId, ownership.organization().id(),
                    ownership.settlement().id(), snapshot.entityId(), snapshot.entityTypeId(), dimension,
                    snapshot.position(), MilitaryAssetStatus.ACTIVE, snapshot.health(), snapshot.maxHealth(),
                    snapshot.energy(), null, now, now, now,
                    "real Superb Warfare vehicle " + snapshot.entityTypeId() + "; virtual crew metadata",
                    snapshot.ammoCount());
            data.addMilitaryAsset(asset);
            createdAsset = true;
        }
        int capacity = snapshot.mortar() ? Math.max(1, snapshot.seatCapacity())
                : Math.max(0, snapshot.seatCapacity());
        List<String> roles = snapshot.supportedRoles();
        if (snapshot.mortar() && roles.isEmpty()) {
            roles = List.of("GUNNER");
        }
        if (roles.size() != capacity) {
            throw new SettlementDataException("vehicle seat profile mismatch: capacity=" + capacity
                    + " roles=" + roles);
        }
        String kind = snapshot.mortar() ? "MORTAR" : "VEHICLE";
        MilitaryVehicleRecord vehicle;
        try {
            vehicle = MilitaryVehicleRecord.newVehicle(UUID.randomUUID(),
                    ownership.organization().id(), ownership.settlement().id(), assetId,
                    snapshot.entityId(), snapshot.entityTypeId(), kind, dimension, ownership.faction(),
                    snapshot.position(), snapshot, now, capacity, roles);
            data.addMilitaryVehicle(vehicle);
        } catch (SettlementDataException | RuntimeException e) {
            if (createdAsset) {
                try {
                    data.removeMilitaryAsset(assetId);
                } catch (SettlementDataException ignored) {
                }
            }
            throw e;
        }
        LOGGER.info("Associated {} {} with organization {} as {} (crew capacity={})",
                snapshot.entityTypeId(), snapshot.entityId(), ownership.organization().id(),
                vehicle.id(), capacity);
        return vehicle;
    }

    private record LoadedEntity(ServerLevel level, Entity entity) {
    }

    private LoadedEntity findLoadedEntity(UUID entityId) {
        if (server == null || entityId == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(entityId);
            if (entity != null && !entity.isRemoved()) {
                return new LoadedEntity(level, entity);
            }
        }
        return null;
    }

    public MilitaryVehicleRecord assignVirtualCrew(UUID vehicleId, List<String> requestedRoles)
            throws SettlementDataException {
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        if (vehicle.status() == MilitaryVehicleRecord.Status.DEAD
                || vehicle.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
            throw new SettlementDataException("vehicle is " + vehicle.status() + "; crew cannot be assigned");
        }
        List<String> requested = requestedRoles == null ? List.of() : requestedRoles.stream()
                .map(VirtualCrewMember::normalizeRole).toList();
        if (requested.size() > vehicle.seatCapacity()) {
            throw new SettlementDataException("crew size " + requested.size()
                    + " exceeds vehicle capacity " + vehicle.seatCapacity());
        }
        boolean[] used = new boolean[vehicle.seatCapacity()];
        List<VirtualCrewMember> crew = new ArrayList<>();
        for (String role : requested) {
            if (role.isEmpty()) {
                throw new SettlementDataException("crew role is required");
            }
            int slot = -1;
            for (int seat = 0; seat < vehicle.seatCapacity(); seat++) {
                if (!used[seat] && vehicle.supportedRoles().get(seat).equals(role)) {
                    slot = seat;
                    break;
                }
            }
            if (slot < 0) {
                throw new SettlementDataException("unsupported or exhausted vehicle role '" + role
                        + "'; supported roles=" + vehicle.supportedRoles());
            }
            used[slot] = true;
            crew.add(new VirtualCrewMember(UUID.randomUUID(), slot, role));
        }
        MilitaryVehicleRecord updated = vehicle.withCrew(crew, now(),
                "virtual crew assigned: " + requested);
        data.updateMilitaryVehicle(updated);
        return updated;
    }

    public MilitaryVehicleRecord clearVirtualCrew(UUID vehicleId) throws SettlementDataException {
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        MilitaryVehicleRecord updated = vehicle.withCrew(List.of(), now(), "virtual crew cleared");
        data.updateMilitaryVehicle(updated);
        return updated;
    }

    public MilitaryVehicleRecord reassignVehicle(UUID vehicleId, UUID organizationId)
            throws SettlementDataException {
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        if (vehicle.status() == MilitaryVehicleRecord.Status.DEAD
                || vehicle.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
            throw new SettlementDataException("terminal vehicle cannot change ownership: "
                    + vehicle.status());
        }
        Ownership ownership = requireOwnership(organizationId);
        long now = now();
        MilitaryVehicleRecord updated = vehicle.withOwnership(ownership.organization().id(),
                ownership.settlement().id(), ownership.faction(), now,
                "ownership reassigned to organization " + ownership.organization().id()
                        + " faction=" + ownership.faction());
        data.updateMilitaryVehicle(updated);
        MilitaryAsset asset = data.militaryAsset(vehicle.assetId()).orElse(null);
        if (asset != null) {
            data.updateMilitaryAsset(new MilitaryAsset(asset.id(), ownership.organization().id(),
                    ownership.settlement().id(), asset.entityId(), asset.entityTypeId(),
                    asset.dimension(), asset.position(), asset.status(), asset.health(),
                    asset.maxHealth(), asset.energy(), asset.ownerPlayerId(), asset.createdGameTime(),
                    now, asset.lastObservedGameTime(), "vehicle owner reassigned to "
                            + ownership.organization().id(), asset.ammoCount()));
        }
        return updated;
    }

    /** Administrative deterministic condition fixture; clamps/validates against live limits. */
    public MilitaryVehicleRecord setVehicleConditionForDiagnostics(UUID vehicleId, float health,
            int energy) throws SettlementDataException {
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        if (vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
            throw new SettlementDataException("vehicle is not active: " + vehicle.status());
        }
        if (health <= 0.0f || health > vehicle.maxHealth()
                || Float.isNaN(health) || Float.isInfinite(health)) {
            throw new SettlementDataException("diagnostic health must be in (0, maxHealth]");
        }
        if (!vehicle.hasEnergyStorage()) {
            if (energy != 0) {
                throw new SettlementDataException("vehicle has no supported energy/fuel storage");
            }
        } else if (energy < 0 || energy > vehicle.maxEnergy()) {
            throw new SettlementDataException("diagnostic energy must be in [0, maxEnergy]");
        }
        requireOwnership(vehicle.organizationId());
        ServerLevel level = server == null ? null : server.getLevel(vehicle.dimension());
        if (level == null || !level.isLoaded(vehicle.position())) {
            throw new SettlementDataException("vehicle chunk is not loaded; no force-loading");
        }
        SuperbWarfareAdapter.VehicleSnapshot snapshot = sw.setCondition(level, vehicle.entityId(),
                health, energy).orElseThrow(() -> new SettlementDataException(
                        "Superb Warfare vehicle condition could not be set"));
        MilitaryVehicleRecord updated = vehicle.withObservation(MilitaryVehicleRecord.Status.ACTIVE,
                snapshot.position(), snapshot.health(), snapshot.maxHealth(), snapshot.energy(),
                snapshot.maxEnergy(), snapshot.hasEnergyStorage(), snapshot.ammoCount(),
                vehicle.factionId(), vehicle.seatCapacity(), vehicle.supportedRoles(), now(),
                "administrative diagnostic condition set for maintenance testing");
        data.updateMilitaryVehicle(updated);
        return updated;
    }

    public SuperbWarfareAdapter.FireResult fireMortar(UUID vehicleId, BlockPos target)
            throws SettlementDataException {
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        if (!"MORTAR".equals(vehicle.kind())) {
            throw new SettlementDataException("vehicle " + vehicleId + " is not a mortar installation");
        }
        if (vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
            throw new SettlementDataException("mortar is not active: " + vehicle.status());
        }
        if (target == null) {
            throw new SettlementDataException("mortar target position is required");
        }
        requireOwnership(vehicle.organizationId());
        ServerLevel level = server == null ? null : server.getLevel(vehicle.dimension());
        if (level == null || !level.isLoaded(vehicle.position())) {
            throw new SettlementDataException("mortar chunk is not loaded; firing rejected safely");
        }
        SuperbWarfareAdapter.FireResult result = sw.fireMortar(level, vehicle.entityId(), target);
        long now = now();
        MilitaryVehicleRecord updated = vehicle.withTacticalTarget(target, now,
                result.fired() ? result.detail() : "mortar firing rejected: " + result.detail());
        data.updateMilitaryVehicle(updated);
        return result;
    }

    public MilitaryVehicleRecord vehicleOrThrow(UUID vehicleId) throws SettlementDataException {
        return data.militaryVehicle(vehicleId)
                .orElseThrow(() -> new SettlementDataException("unknown military vehicle: " + vehicleId));
    }

    // --- forward headquarters (ammunition only) ------------------------------------------------

    public ForwardHeadquartersRecord ensureForwardHeadquarters(UUID missionId)
            throws SettlementDataException {
        MilitaryMission mission = data.militaryMission(missionId)
                .orElseThrow(() -> new SettlementDataException("unknown military mission: " + missionId));
        if (mission.status() != MilitaryMissionStatus.ACTIVE) {
            throw new SettlementDataException("forward headquarters requires an ACTIVE battle/mission: "
                    + mission.status());
        }
        Optional<ForwardHeadquartersRecord> existing = data.forwardHeadquarters().stream()
                .filter(hq -> hq.missionId().equals(missionId)).findFirst();
        if (existing.isPresent()) {
            return existing.get();
        }
        Ownership ownership = requireOwnership(mission.organizationId());
        if (ownership.level() == null) {
            throw new SettlementDataException("mission dimension is not available");
        }
        ServerLevel level = ownership.level();
        if (!level.dimension().equals(mission.dimension())) {
            throw new SettlementDataException("mission organization and mission dimension differ");
        }
        Item markerItem = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(HEADQUARTERS_MARKER_BLOCK))
                .orElse(null);
        if (markerItem == null) {
            throw new SettlementDataException("existing Superb Warfare asset " + HEADQUARTERS_MARKER_BLOCK
                    + " is unavailable");
        }
        Block markerBlock = BuiltInRegistries.BLOCK.getOptional(
                ResourceLocation.parse(HEADQUARTERS_MARKER_BLOCK)).orElse(null);
        if (markerBlock == null) {
            throw new SettlementDataException("existing Superb Warfare block " + HEADQUARTERS_MARKER_BLOCK
                    + " is unavailable");
        }
        BlockPos site = findHeadquartersSite(level, mission, ownership.settlement());
        if (site == null) {
            throw new SettlementDataException("no loaded clear site approximately "
                    + (int) HEADQUARTERS_DISTANCE + " blocks from battle area; deferred without force-loading");
        }
        List<BlockPos> markers = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                markers.add(site.offset(dx, 0, dz));
            }
        }
        List<BlockPos> placed = new ArrayList<>();
        BlockState markerState = markerBlock.defaultBlockState();
        for (BlockPos marker : markers) {
            if (!level.isLoaded(marker)) {
                rollbackMarkers(level, placed, markerBlock);
                throw new SettlementDataException("headquarters marker chunk unloaded during placement");
            }
            if (!level.setBlock(marker, markerState, Block.UPDATE_ALL)) {
                rollbackMarkers(level, placed, markerBlock);
                throw new SettlementDataException("could not place existing SW asset marker at "
                        + marker.toShortString());
            }
            placed.add(marker);
        }
        long now = now();
        ForwardHeadquartersRecord hq = new ForwardHeadquartersRecord(UUID.randomUUID(), mission.id(),
                ownership.organization().id(), ownership.settlement().id(), mission.dimension(), site,
                ownership.faction(), ForwardHeadquartersRecord.Status.ACTIVE, Map.of(),
                List.copyOf(markers), HEADQUARTERS_MARKER_BLOCK, now, now,
                "forward headquarters deployed with SW sandbag markers; ammunition service only (exhausted)");
        try {
            data.addForwardHeadquarters(hq);
        } catch (SettlementDataException | RuntimeException e) {
            rollbackMarkers(level, markers, markerBlock);
            if (e instanceof SettlementDataException dataException) {
                throw dataException;
            }
            throw new SettlementDataException("could not persist forward headquarters: " + e.getMessage(), e);
        }
        headquartersDeferredUntil.remove(mission.id());
        headquartersEnsured++;
        LOGGER.info("Forward headquarters {} deployed for mission {} at {} (markers={}, ammunition exhausted)",
                hq.id(), mission.id(), site.toShortString(), markers.size());
        return hq;
    }

    private void rollbackMarkers(ServerLevel level, List<BlockPos> placed, Block markerBlock) {
        for (BlockPos pos : placed) {
            if (level.isLoaded(pos) && level.getBlockState(pos).is(markerBlock)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
    }

    private BlockPos findHeadquartersSite(ServerLevel level, MilitaryMission mission,
            SettlementRecord ownerSettlement) {
        BlockPos area = mission.area();
        List<int[]> offsets = new ArrayList<>();
        int[] radii = {100, 96, 104};
        for (int radius : radii) {
            for (int step = 0; step < 16; step++) {
                double angle = Math.PI * 2.0 * step / 16.0;
                int dx = (int) Math.round(Math.cos(angle) * radius);
                int dz = (int) Math.round(Math.sin(angle) * radius);
                offsets.add(new int[] {dx, dz});
            }
        }
        for (int[] offset : offsets) {
            int x = area.getX() + offset[0];
            int z = area.getZ() + offset[1];
            double horizontal = Math.sqrt((double) offset[0] * offset[0] + (double) offset[1] * offset[1]);
            if (horizontal < HEADQUARTERS_MIN_DISTANCE || horizontal > HEADQUARTERS_MAX_DISTANCE) {
                continue;
            }
            for (int y = area.getY() + 8; y >= area.getY() - 16; y--) {
                BlockPos origin = new BlockPos(x, y, z);
                if (!level.isLoaded(origin)) {
                    continue;
                }
                if (headquartersSiteUsable(level, origin, ownerSettlement, mission)) {
                    return origin;
                }
            }
        }
        return null;
    }

    private boolean headquartersSiteUsable(ServerLevel level, BlockPos origin,
            SettlementRecord ownerSettlement, MilitaryMission mission) {
        ProtectionService protection = ProtectionService.current().orElse(null);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos ground = origin.offset(dx, -1, dz);
                BlockPos lower = origin.offset(dx, 0, dz);
                BlockPos upper = origin.offset(dx, 1, dz);
                if (!level.isLoaded(lower) || !level.isLoaded(ground) || !level.isLoaded(upper)) {
                    return false;
                }
                BlockState groundState = level.getBlockState(ground);
                if (!groundState.getFluidState().isEmpty() || !groundState.isSolidRender(level, ground)) {
                    return false;
                }
                BlockState lowerState = level.getBlockState(lower);
                BlockState upperState = level.getBlockState(upper);
                if (!lowerState.canBeReplaced() || !upperState.canBeReplaced()
                        || !lowerState.getFluidState().isEmpty() || !upperState.getFluidState().isEmpty()
                        || lowerState.hasBlockEntity() || upperState.hasBlockEntity()) {
                    return false;
                }
                if (protection != null && (protection.isProtected(level, ground)
                        || protection.isProtected(level, lower)
                        || protection.isProtected(level, upper))) {
                    return false;
                }
            }
        }
        ResourceKey<Level> dimension = level.dimension();
        BlockPos footprintMin = origin.offset(-1, 0, -1);
        if (siteOverlapsBuilding(dimension, footprintMin, 3, 3)
                || siteOverlapsConstruction(dimension, footprintMin, 3, 3)
                || siteOverlapsDevelopment(dimension, footprintMin, 3, 3)
                || siteNearRecord(origin, 8, dimension, ownerSettlement.id(), mission)) {
            return false;
        }
        return true;
    }

    private boolean siteNearRecord(BlockPos origin, int margin, ResourceKey<Level> dimension,
            UUID ownerSettlementId, MilitaryMission mission) {
        for (SettlementRecord settlement : data.settlements()) {
            if (!settlement.dimension().equals(dimension)) continue;
            if (horizontalNear(origin, settlement.center(), margin)) return true;
        }
        for (ForwardHeadquartersRecord other : data.forwardHeadquarters()) {
            if (!other.dimension().equals(dimension) || other.status() != ForwardHeadquartersRecord.Status.ACTIVE) {
                continue;
            }
            if (horizontalNear(origin, other.position(), margin + 1)) return true;
        }
        for (MilitaryOutpostRecord outpost : data.militaryOutposts()) {
            if (!outpost.dimension().equals(dimension) || !outpost.active()) continue;
            if (horizontalNear(origin, outpost.position(), margin + 1)) return true;
        }
        for (MilitaryMission other : data.militaryMissions()) {
            if (other.id().equals(mission.id()) || other.status() != MilitaryMissionStatus.ACTIVE
                    || !other.dimension().equals(dimension)) continue;
            if (horizontalNear(origin, other.area(), margin + 1)) return true;
        }
        return false;
    }

    private static boolean horizontalNear(BlockPos a, BlockPos b, int margin) {
        return Math.abs(a.getX() - b.getX()) <= margin && Math.abs(a.getZ() - b.getZ()) <= margin;
    }

    private boolean siteOverlapsBuilding(ResourceKey<Level> dimension, BlockPos origin, int width,
            int depth) {
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(dimension)) continue;
            int[] size = footprint(registry, building.buildingId());
            int w = blueprintRotatedWidth(size[0], size[1], building.rotation());
            int d = blueprintRotatedDepth(size[0], size[1], building.rotation());
            if (rectanglesOverlap(origin, width, depth, building.origin(), w, d)) return true;
        }
        return false;
    }

    private boolean siteOverlapsConstruction(ResourceKey<Level> dimension, BlockPos origin, int width,
            int depth) {
        BuildingRegistry registry = BuildingRegistry.current();
        for (ConstructionProject project : data.projects()) {
            if (!project.dimension().equals(dimension) || project.status().isTerminal()) continue;
            int[] size = footprint(registry, project.buildingId());
            int w = blueprintRotatedWidth(size[0], size[1], project.rotation());
            int d = blueprintRotatedDepth(size[0], size[1], project.rotation());
            if (rectanglesOverlap(origin, width, depth, project.origin(), w, d)) return true;
        }
        return false;
    }

    private boolean siteOverlapsDevelopment(ResourceKey<Level> dimension, BlockPos origin, int width,
            int depth) {
        BuildingRegistry registry = BuildingRegistry.current();
        for (SettlementDevelopmentProject project : data.developmentProjects()) {
            if (!project.dimension().equals(dimension) || project.status().isTerminal()
                    || project.origin().equals(BlockPos.ZERO)) continue;
            int[] size = footprint(registry, project.buildingId());
            int w = blueprintRotatedWidth(size[0], size[1], project.rotation());
            int d = blueprintRotatedDepth(size[0], size[1], project.rotation());
            if (rectanglesOverlap(origin, width, depth, project.origin(), w, d)) return true;
        }
        return false;
    }

    private static int[] footprint(BuildingRegistry registry, ResourceLocation id) {
        BuildingDefinition def = registry == null || id == null ? null : registry.get(id).orElse(null);
        if (def == null) return new int[] {1, 1};
        return new int[] {def.structure().size().getX(), def.structure().size().getZ()};
    }

    private static int blueprintRotatedWidth(int width, int depth, int rotation) {
        return (rotation & 1) == 0 ? width : depth;
    }

    private static int blueprintRotatedDepth(int width, int depth, int rotation) {
        return (rotation & 1) == 0 ? depth : width;
    }

    private static boolean rectanglesOverlap(BlockPos a, int aw, int ad, BlockPos b, int bw, int bd) {
        return a.getX() < b.getX() + bw && a.getX() + aw > b.getX()
                && a.getZ() < b.getZ() + bd && a.getZ() + ad > b.getZ();
    }

    public ForwardHeadquartersRecord stockForwardHeadquarters(UUID headquartersId, String ammoId,
            int quantity) throws SettlementDataException {
        ForwardHeadquartersRecord hq = headquartersOrThrow(headquartersId);
        if (hq.status() != ForwardHeadquartersRecord.Status.ACTIVE) {
            throw new SettlementDataException("headquarters is not active: " + hq.status());
        }
        if (quantity <= 0) {
            throw new SettlementDataException("ammunition quantity must be positive");
        }
        ResourceLocation id = ResourceLocation.tryParse(ammoId == null ? "" : ammoId);
        if (id == null || !id.toString().startsWith("superbwarfare:")) {
            throw new SettlementDataException("ammunition must use an actual Superb Warfare item id");
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null || !sw.isAmmunitionItem(new ItemStack(item))) {
            throw new SettlementDataException("item is not verified Superb Warfare ammunition: " + id);
        }
        int existing = hq.ammunition().getOrDefault(id.toString(), 0);
        if ((long) existing + quantity > MAX_AMMO_STOCK) {
            throw new SettlementDataException("headquarters virtual ammunition cap exceeded");
        }
        Map<String, Integer> next = new LinkedHashMap<>(hq.ammunition());
        next.put(id.toString(), existing + quantity);
        ForwardHeadquartersRecord updated = hq.withAmmunition(next, hq.status(), hq.markers(), now(),
                "virtual ammunition stocked: " + id + " +" + quantity + " (total "
                        + next.get(id.toString()) + ")");
        data.updateForwardHeadquarters(updated);
        return updated;
    }

    public ForwardHeadquartersRecord headquartersOrThrow(UUID headquartersId)
            throws SettlementDataException {
        return data.forwardHeadquartersRecord(headquartersId)
                .orElseThrow(() -> new SettlementDataException("unknown forward headquarters: "
                        + headquartersId));
    }

    public int requestReplenishment(UUID headquartersId, UUID vehicleId)
            throws SettlementDataException {
        ForwardHeadquartersRecord hq = headquartersOrThrow(headquartersId);
        MilitaryVehicleRecord vehicle = vehicleOrThrow(vehicleId);
        if (hq.status() != ForwardHeadquartersRecord.Status.ACTIVE) {
            throw new SettlementDataException("headquarters is not active: " + hq.status());
        }
        MilitaryMission mission = data.militaryMission(hq.missionId()).orElse(null);
        if (mission == null || mission.status() != MilitaryMissionStatus.ACTIVE) {
            throw new SettlementDataException("headquarters battle is not active");
        }
        if (vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
            throw new SettlementDataException("vehicle is not active: " + vehicle.status());
        }
        ServerLevel level = server == null ? null : server.getLevel(hq.dimension());
        if (level == null || !level.isLoaded(hq.position()) || !level.isLoaded(vehicle.position())) {
            throw new SettlementDataException("headquarters or vehicle chunk is not loaded; no force-loading");
        }
        if (!markerBlockPresent(level, hq)) {
            throw new SettlementDataException("headquarters markers are missing/destroyed; service unavailable");
        }
        String vehicleFaction = currentFaction(vehicle.settlementId());
        String hqFaction = currentFaction(hq.settlementId());
        if (vehicleFaction.isEmpty() || !vehicleFaction.equals(hqFaction)) {
            throw new SettlementDataException("unit and forward headquarters are not the same friendly faction");
        }
        if (vehicle.position().distSqr(hq.position()) > HEADQUARTERS_SUPPLY_RADIUS * HEADQUARTERS_SUPPLY_RADIUS) {
            throw new SettlementDataException("unit is outside forward headquarters supply radius "
                    + (int) HEADQUARTERS_SUPPLY_RADIUS);
        }
        int total = 0;
        long now = now();
        for (String ammoId : new ArrayList<>(hq.ammunition().keySet())) {
            total += replenishOne(hq.id(), vehicle.id(), ammoId, now);
        }
        return total;
    }

    private int replenishOne(UUID hqId, UUID vehicleId, String ammoId, long now)
            throws SettlementDataException {
        ForwardHeadquartersRecord hq = data.forwardHeadquartersRecord(hqId).orElse(null);
        MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
        if (hq == null || vehicle == null || hq.status() != ForwardHeadquartersRecord.Status.ACTIVE
                || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
            return 0;
        }
        int available = hq.ammunition().getOrDefault(ammoId, 0);
        if (available <= 0) {
            return 0;
        }
        ServerLevel level = server == null ? null : server.getLevel(hq.dimension());
        if (level == null || !level.isLoaded(hq.position()) || !level.isLoaded(vehicle.position())) {
            return 0;
        }
        int accepted = sw.replenishAmmo(level, vehicle.entityId(), ammoId, available);
        if (accepted <= 0) {
            return 0;
        }
        accepted = Math.min(accepted, available);
        Map<String, Integer> nextAmmo = new LinkedHashMap<>(hq.ammunition());
        int remaining = available - accepted;
        if (remaining <= 0) nextAmmo.remove(ammoId);
        else nextAmmo.put(ammoId, remaining);
        ForwardHeadquartersRecord updatedHq = hq.withAmmunition(nextAmmo, hq.status(), hq.markers(),
                now, "replenished " + accepted + " " + ammoId + " to vehicle " + vehicle.id()
                        + (nextAmmo.isEmpty() ? "; headquarters ammunition exhausted" : ""));
        data.updateForwardHeadquarters(updatedHq);
        MilitaryVehicleRecord updatedVehicle = vehicle.withObservation(vehicle.status(), vehicle.position(),
                vehicle.health(), vehicle.maxHealth(), vehicle.energy(), vehicle.maxEnergy(),
                vehicle.hasEnergyStorage(), vehicle.ammoCount() + accepted, vehicle.factionId(),
                vehicle.seatCapacity(), vehicle.supportedRoles(), now,
                "replenished " + accepted + " " + ammoId + " from headquarters " + hq.id());
        data.updateMilitaryVehicle(updatedVehicle);
        data.addMilitarySupplyReceipt(new MilitarySupplyReceipt(UUID.randomUUID(), hq.id(), hq.missionId(),
                vehicle.id(), vehicle.entityId(), vehicle.settlementId().toString(), ammoId, accepted, now,
                "real SW container slot(s) refilled from HQ virtual stock"));
        replenishmentOperations++;
        replenishedItems += accepted;
        return accepted;
    }

    private void reconcileHeadquarters(long now) throws SettlementDataException {
        if (server == null) {
            return;
        }
        int attempts = 0;
        for (MilitaryMission mission : data.militaryMissions()) {
            if (attempts >= MAX_HEADQUARTERS_PER_PASS) break;
            if (mission.status() != MilitaryMissionStatus.ACTIVE) continue;
            if (data.forwardHeadquarters().stream().anyMatch(hq -> hq.missionId().equals(mission.id()))) {
                continue;
            }
            if (headquartersDeferredUntil.getOrDefault(mission.id(), 0L) > now) continue;
            attempts++;
            try {
                ensureForwardHeadquarters(mission.id());
            } catch (SettlementDataException e) {
                headquartersDeferredUntil.put(mission.id(), now + 100L);
                LOGGER.debug("Forward headquarters for mission {} deferred: {}", mission.id(), e.getMessage());
            }
        }
        for (ForwardHeadquartersRecord hq : new ArrayList<>(data.forwardHeadquarters())) {
            MilitaryMission mission = data.militaryMission(hq.missionId()).orElse(null);
            boolean battleActive = mission != null && mission.status() == MilitaryMissionStatus.ACTIVE;
            ServerLevel level = server.getLevel(hq.dimension());
            if (!battleActive) {
                if (level == null || !level.isLoaded(hq.position())) {
                    if (hq.status() != ForwardHeadquartersRecord.Status.CLEANUP_PENDING) {
                        data.updateForwardHeadquarters(hq.withAmmunition(Map.of(),
                                ForwardHeadquartersRecord.Status.CLEANUP_PENDING, hq.markers(), now,
                                "battle ended; headquarters cleanup pending loaded chunk"));
                    }
                    continue;
                }
                if (cleanupMarkers(level, hq)) {
                    data.removeForwardHeadquarters(hq.id());
                    headquartersCleaned++;
                } else if (hq.status() != ForwardHeadquartersRecord.Status.CLEANUP_PENDING) {
                    data.updateForwardHeadquarters(hq.withAmmunition(Map.of(),
                            ForwardHeadquartersRecord.Status.CLEANUP_PENDING, hq.markers(), now,
                            "battle ended; headquarters cleanup pending loaded marker chunks"));
                }
                continue;
            }
            String faction = currentFaction(hq.settlementId());
            if (hq.status() == ForwardHeadquartersRecord.Status.CLEANUP_PENDING) {
                if (level != null && level.isLoaded(hq.position())) {
                    if (cleanupMarkers(level, hq)) {
                        data.removeForwardHeadquarters(hq.id());
                        headquartersCleaned++;
                    }
                }
                continue;
            }
            if (hq.status() == ForwardHeadquartersRecord.Status.DESTROYED) {
                if (level != null && level.isLoaded(hq.position()) && !hq.markers().isEmpty()) {
                    if (cleanupMarkers(level, hq)) {
                        data.updateForwardHeadquarters(hq.withAmmunition(Map.of(),
                                ForwardHeadquartersRecord.Status.DESTROYED, List.of(), now, hq.message()));
                    }
                }
                continue;
            }
            if (level == null || !level.isLoaded(hq.position())) {
                continue;
            }
            int integrity = markerIntegrity(level, hq);
            if (integrity < 0) {
                continue;
            }
            if (integrity == 0) {
                if (!cleanupMarkers(level, hq)) {
                    continue;
                }
                ForwardHeadquartersRecord destroyed = new ForwardHeadquartersRecord(hq.id(), hq.missionId(),
                        hq.organizationId(), hq.settlementId(), hq.dimension(), hq.position(), faction,
                        ForwardHeadquartersRecord.Status.DESTROYED, Map.of(), List.of(), hq.markerBlockId(),
                        hq.createdGameTime(), Math.max(now, hq.updatedGameTime()),
                        "headquarters markers destroyed; ammunition service stopped");
                data.updateForwardHeadquarters(destroyed);
                headquartersCleaned++;
            } else if (!faction.isEmpty() && !faction.equals(hq.factionId())) {
                data.updateForwardHeadquarters(new ForwardHeadquartersRecord(hq.id(), hq.missionId(),
                        hq.organizationId(), hq.settlementId(), hq.dimension(), hq.position(), faction,
                        hq.status(), hq.ammunition(), hq.markers(), hq.markerBlockId(),
                        hq.createdGameTime(), Math.max(now, hq.updatedGameTime()),
                        "headquarters faction updated by current settlement owner: " + faction));
            }
        }
    }

    private boolean markerBlockPresent(ServerLevel level, ForwardHeadquartersRecord hq) {
        return markerIntegrity(level, hq) == 1;
    }

    /** 1 = all markers intact and loaded; 0 = a loaded marker missing; -1 = marker chunk unloaded. */
    private int markerIntegrity(ServerLevel level, ForwardHeadquartersRecord hq) {
        Block expected = BuiltInRegistries.BLOCK.getOptional(
                ResourceLocation.tryParse(hq.markerBlockId())).orElse(null);
        if (expected == null || hq.markers().isEmpty()) {
            return 0;
        }
        for (BlockPos marker : hq.markers()) {
            if (!level.isLoaded(marker)) {
                return -1;
            }
        }
        for (BlockPos marker : hq.markers()) {
            if (!level.getBlockState(marker).is(expected)) {
                return 0;
            }
        }
        return 1;
    }

    /** Removes only NF-placed sandbag markers; returns false without mutation if any marker chunk is unloaded. */
    private boolean cleanupMarkers(ServerLevel level, ForwardHeadquartersRecord hq) {
        Block expected = BuiltInRegistries.BLOCK.getOptional(
                ResourceLocation.tryParse(hq.markerBlockId())).orElse(null);
        if (expected == null) {
            return false;
        }
        for (BlockPos marker : hq.markers()) {
            if (!level.isLoaded(marker)) {
                return false;
            }
        }
        for (BlockPos marker : hq.markers()) {
            if (level.getBlockState(marker).is(expected)) {
                level.setBlock(marker, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        return true;
    }

    /** Called by SettlementService.delete before persistent cleanup so SW sandbag markers are not leaked. */
    public void prepareSettlementDeletion(UUID settlementId) throws SettlementDataException {
        if (settlementId == null) return;
        java.util.Set<UUID> orgs = new java.util.HashSet<>();
        for (MilitaryOrganization org : data.militaryOrganizations()) {
            if (settlementId.equals(org.settlementId())) orgs.add(org.id());
        }
        List<ForwardHeadquartersRecord> relevant = new ArrayList<>();
        for (ForwardHeadquartersRecord hq : data.forwardHeadquarters()) {
            if (settlementId.equals(hq.settlementId()) || orgs.contains(hq.organizationId())) {
                relevant.add(hq);
            }
        }
        // Preflight every HQ before mutating any markers so deletion cleanup is atomic.
        for (ForwardHeadquartersRecord hq : relevant) {
            if (hq.markers().isEmpty()) continue;
            ServerLevel level = server == null ? null : server.getLevel(hq.dimension());
            if (level == null || BuiltInRegistries.BLOCK.getOptional(
                    ResourceLocation.tryParse(hq.markerBlockId())).isEmpty()
                    || hq.markers().stream().anyMatch(marker -> !level.isLoaded(marker))) {
                throw new SettlementDataException("settlement deletion deferred: forward headquarters "
                        + hq.id() + " marker chunks are not loaded/cleanable");
            }
        }
        for (ForwardHeadquartersRecord hq : relevant) {
            if (!hq.markers().isEmpty()) {
                ServerLevel level = server.getLevel(hq.dimension());
                if (!cleanupMarkers(level, hq)) {
                    throw new SettlementDataException("settlement deletion deferred: forward headquarters "
                            + hq.id() + " marker cleanup failed");
                }
            }
        }
        for (ForwardHeadquartersRecord hq : relevant) {
            data.removeForwardHeadquarters(hq.id());
        }
    }

    // --- military outpost maintenance ----------------------------------------------------------

    public MilitaryOutpostRecord registerOutpost(UUID organizationId, BlockPos position, int serviceRadius)
            throws SettlementDataException {
        Ownership ownership = requireOwnership(organizationId);
        if (position == null) {
            throw new SettlementDataException("outpost position is required");
        }
        if (serviceRadius < 1 || serviceRadius > 64) {
            throw new SettlementDataException("outpost service radius must be in [1, 64]");
        }
        if (ownership.level() == null || !ownership.level().isLoaded(position)) {
            throw new SettlementDataException("outpost chunk is not loaded; no force-loading");
        }
        if (horizontalDistance(ownership.settlement().center(), position) > 256.0) {
            throw new SettlementDataException("outpost must be within 256 blocks of its settlement");
        }
        for (MilitaryOutpostRecord existing : data.militaryOutposts()) {
            if (!existing.active() || !existing.dimension().equals(ownership.settlement().dimension())) {
                continue;
            }
            if (existing.position().distSqr(position) <= 16.0) {
                throw new SettlementDataException("an active outpost already exists near "
                        + existing.position().toShortString());
            }
        }
        long now = now();
        MilitaryOutpostRecord outpost = new MilitaryOutpostRecord(UUID.randomUUID(),
                ownership.organization().id(), ownership.settlement().id(),
                ownership.settlement().dimension(), position, serviceRadius, ownership.faction(), true,
                now, now, "proximity maintenance outpost (repair + supported energy only)");
        data.addMilitaryOutpost(outpost);
        return outpost;
    }

    public MilitaryOutpostRecord reassignOutpost(UUID outpostId, UUID organizationId)
            throws SettlementDataException {
        MilitaryOutpostRecord outpost = outpostOrThrow(outpostId);
        Ownership ownership = requireOwnership(organizationId);
        MilitaryOutpostRecord updated = outpost.withOwnership(ownership.organization().id(),
                ownership.settlement().id(), ownership.faction(), now(),
                "outpost ownership reassigned to organization " + ownership.organization().id()
                        + " faction=" + ownership.faction());
        data.updateMilitaryOutpost(updated);
        return updated;
    }

    public MilitaryOutpostRecord removeOutpost(UUID outpostId) throws SettlementDataException {
        MilitaryOutpostRecord outpost = outpostOrThrow(outpostId);
        MilitaryOutpostRecord disabled = outpost.disabled(now(), "outpost removed; service stopped");
        data.updateMilitaryOutpost(disabled);
        return disabled;
    }

    public MilitaryOutpostRecord outpostOrThrow(UUID outpostId) throws SettlementDataException {
        return data.militaryOutpost(outpostId)
                .orElseThrow(() -> new SettlementDataException("unknown military outpost: " + outpostId));
    }

    private void reconcileOutposts(long now) throws SettlementDataException {
        for (MilitaryOutpostRecord outpost : new ArrayList<>(data.militaryOutposts())) {
            if (!outpost.active()) continue;
            MilitaryOrganization org = data.militaryOrganization(outpost.organizationId()).orElse(null);
            String faction = org == null ? "" : currentFaction(org.settlementId());
            if (org == null || faction.isEmpty()) {
                data.updateMilitaryOutpost(outpost.disabled(now,
                        "outpost owner organization/settlement unavailable; service disabled"));
            } else if (!faction.equals(outpost.factionId())) {
                data.updateMilitaryOutpost(new MilitaryOutpostRecord(outpost.id(), outpost.organizationId(),
                        org.settlementId(), outpost.dimension(), outpost.position(), outpost.serviceRadius(),
                        faction, true, outpost.createdGameTime(), Math.max(now, outpost.updatedGameTime()),
                        "outpost faction updated by current settlement owner: " + faction));
            }
        }
    }

    // --- vehicle reconciliation, replenishment, maintenance ------------------------------------

    private void processVehicleWindow(long now) throws SettlementDataException {
        List<MilitaryVehicleRecord> vehicles = data.militaryVehicles();
        if (vehicles.isEmpty()) {
            vehicleCursor = 0;
            return;
        }
        int count = Math.min(MAX_VEHICLES_PER_PASS, vehicles.size());
        int start = Math.floorMod(vehicleCursor, vehicles.size());
        for (int i = 0; i < count; i++) {
            MilitaryVehicleRecord original = vehicles.get((start + i) % vehicles.size());
            if (original.status() == MilitaryVehicleRecord.Status.DEAD
                    || original.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
                continue;
            }
            try {
                MilitaryVehicleRecord record = reconcileVehicle(original, now);
                if (record == null) continue;
                vehiclesObserved++;
                persistVehicle(original, record);
                if (record.status() == MilitaryVehicleRecord.Status.ACTIVE) {
                    record = replenishFromNearestHeadquarters(record, now);
                    if (record.status() == MilitaryVehicleRecord.Status.ACTIVE) {
                        record = processMaintenance(record, now);
                    }
                    MilitaryVehicleRecord current = data.militaryVehicle(record.id()).orElse(original);
                    persistVehicle(current, record);
                }
            } catch (Exception e) {
                LOGGER.warn("Vehicle {} reconciliation failed: {}", original.id(), e.getMessage());
            }
        }
        vehicleCursor = (start + count) % vehicles.size();
    }

    private void persistVehicle(MilitaryVehicleRecord before, MilitaryVehicleRecord after)
            throws SettlementDataException {
        if (after == null || after.equals(before)) return;
        if (data.militaryVehicle(after.id()).isPresent()) {
            data.updateMilitaryVehicle(after);
        }
    }

    private MilitaryVehicleRecord reconcileVehicle(MilitaryVehicleRecord vehicle, long now) {
        MilitaryOrganization organization = data.militaryOrganization(vehicle.organizationId()).orElse(null);
        String faction = organization == null ? "" : currentFaction(organization.settlementId());
        if (organization == null || faction.isEmpty()) {
            return decommission(vehicle, now, "organization/settlement unavailable; vehicle decommissioned");
        }
        ServerLevel level = server == null ? null : server.getLevel(vehicle.dimension());
        if (level == null) {
            return vehicle;
        }
        SuperbWarfareAdapter.VehicleSnapshot snapshot = sw.inspectVehicle(level, vehicle.entityId())
                .orElse(null);
        if (snapshot == null) {
            if (!level.isLoaded(vehicle.position())) {
                if (vehicle.status() != MilitaryVehicleRecord.Status.UNLOADED) {
                    return vehicle.withObservation(MilitaryVehicleRecord.Status.UNLOADED, vehicle.position(),
                            vehicle.health(), vehicle.maxHealth(), vehicle.energy(), vehicle.maxEnergy(),
                            vehicle.hasEnergyStorage(), vehicle.ammoCount(), faction,
                            vehicle.seatCapacity(), vehicle.supportedRoles(), now,
                            "chunk not loaded; vehicle state unresolved and maintenance paused");
                }
                return vehicle;
            }
            return destroyVehicle(vehicle, now, "loaded chunk observed without vehicle entity; crew resolved");
        }
        boolean wrecked = snapshot.wreck() || snapshot.health() <= 0.0f;
        if (wrecked) {
            return destroyVehicle(vehicle, now, "vehicle wrecked/destroyed; crew resolved");
        }
        MilitaryVehicleRecord.Status nextStatus = MilitaryVehicleRecord.Status.ACTIVE;
        boolean wasUnloaded = vehicle.status() == MilitaryVehicleRecord.Status.UNLOADED;
        MilitaryVehicleRecord updated = vehicle.withObservation(nextStatus, snapshot.position(),
                snapshot.health(), snapshot.maxHealth(), snapshot.energy(), snapshot.maxEnergy(),
                snapshot.hasEnergyStorage(), snapshot.ammoCount(), faction,
                Math.max(vehicle.seatCapacity(), snapshot.seatCapacity()),
                snapshot.supportedRoles().size() == Math.max(vehicle.seatCapacity(), snapshot.seatCapacity())
                        ? snapshot.supportedRoles() : vehicle.supportedRoles(), now,
                "observed real SW " + snapshot.entityTypeId() + " at "
                        + snapshot.position().toShortString());
        // Keep stored seat profile consistent if capacity changed.
        if (updated.seatCapacity() != vehicle.seatCapacity()
                || !updated.supportedRoles().equals(vehicle.supportedRoles())) {
            if (updated.supportedRoles().size() != updated.seatCapacity()) {
                updated = vehicle.withObservation(nextStatus, snapshot.position(), snapshot.health(),
                        snapshot.maxHealth(), snapshot.energy(), snapshot.maxEnergy(),
                        snapshot.hasEnergyStorage(), snapshot.ammoCount(), faction,
                        vehicle.seatCapacity(), vehicle.supportedRoles(), now,
                        "observed real SW " + snapshot.entityTypeId());
            }
        }
        if (wasUnloaded && (updated.maintenanceOutpostId() != null
                || updated.maintenanceProgressTicks() > 0)) {
            updated = updated.withMaintenance(updated.maintenanceOutpostId(),
                    updated.maintenanceProgressTicks(), updated.maintenanceStartHealth(),
                    updated.maintenanceStartEnergy(), now, updated.maintenanceCompletedGameTime(), now,
                    "vehicle chunk reloaded; maintenance progress resumes from persisted state");
        }
        return updated;
    }

    private MilitaryVehicleRecord decommission(MilitaryVehicleRecord vehicle, long now, String message) {
        MilitaryAsset asset = data.militaryAsset(vehicle.assetId()).orElse(null);
        if (asset != null && asset.status() != MilitaryAssetStatus.DEAD) {
            try {
                data.updateMilitaryAsset(asset.observed(MilitaryAssetStatus.DEAD, asset.position(),
                        asset.health(), asset.maxHealth(), asset.energy(), now, message));
            } catch (SettlementDataException ignored) {
            }
        }
        return new MilitaryVehicleRecord(vehicle.id(), vehicle.organizationId(), vehicle.settlementId(),
                vehicle.assetId(), vehicle.entityId(), vehicle.vehicleTypeId(), vehicle.kind(),
                vehicle.dimension(), vehicle.factionId(), MilitaryVehicleRecord.Status.DECOMMISSIONED,
                List.of(), vehicle.position(), vehicle.tacticalTarget(), vehicle.health(),
                vehicle.maxHealth(), vehicle.energy(), vehicle.maxEnergy(), vehicle.hasEnergyStorage(),
                0, vehicle.seatCapacity(), vehicle.supportedRoles(), null, 0,
                vehicle.health(), vehicle.energy(), 0L, vehicle.maintenanceCompletedGameTime(),
                vehicle.createdGameTime(), Math.max(now, vehicle.updatedGameTime()), message);
    }

    private MilitaryVehicleRecord destroyVehicle(MilitaryVehicleRecord vehicle, long now, String message) {
        MilitaryAsset asset = data.militaryAsset(vehicle.assetId()).orElse(null);
        if (asset != null && asset.status() != MilitaryAssetStatus.DEAD) {
            try {
                data.updateMilitaryAsset(asset.observed(MilitaryAssetStatus.DEAD, vehicle.position(),
                        vehicle.health(), vehicle.maxHealth(), vehicle.energy(), now, message));
            } catch (SettlementDataException ignored) {
            }
        }
        return new MilitaryVehicleRecord(vehicle.id(), vehicle.organizationId(), vehicle.settlementId(),
                vehicle.assetId(), vehicle.entityId(), vehicle.vehicleTypeId(), vehicle.kind(),
                vehicle.dimension(), vehicle.factionId(), MilitaryVehicleRecord.Status.DEAD,
                List.of(), vehicle.position(), vehicle.tacticalTarget(), 0.0f, vehicle.maxHealth(), 0,
                vehicle.maxEnergy(), vehicle.hasEnergyStorage(), 0, vehicle.seatCapacity(),
                vehicle.supportedRoles(), null, 0, vehicle.health(), vehicle.energy(), 0L,
                vehicle.maintenanceCompletedGameTime(), vehicle.createdGameTime(),
                Math.max(now, vehicle.updatedGameTime()), message);
    }

    private MilitaryVehicleRecord replenishFromNearestHeadquarters(MilitaryVehicleRecord vehicle, long now)
            throws SettlementDataException {
        if (server == null) return vehicle;
        ServerLevel level = server.getLevel(vehicle.dimension());
        if (level == null || !level.isLoaded(vehicle.position())) return vehicle;
        String vehicleFaction = currentFaction(vehicle.settlementId());
        if (vehicleFaction.isEmpty()) return vehicle;
        List<ForwardHeadquartersRecord> candidates = new ArrayList<>();
        for (ForwardHeadquartersRecord hq : data.forwardHeadquarters()) {
            if (hq.status() != ForwardHeadquartersRecord.Status.ACTIVE
                    || !hq.dimension().equals(vehicle.dimension())) continue;
            if (vehicle.position().distSqr(hq.position()) > HEADQUARTERS_SUPPLY_RADIUS
                    * HEADQUARTERS_SUPPLY_RADIUS) continue;
            if (!level.isLoaded(hq.position()) || markerIntegrity(level, hq) != 1) continue;
            MilitaryMission mission = data.militaryMission(hq.missionId()).orElse(null);
            if (mission == null || mission.status() != MilitaryMissionStatus.ACTIVE) continue;
            if (!vehicleFaction.equals(currentFaction(hq.settlementId()))) continue;
            candidates.add(hq);
        }
        candidates.sort(Comparator.comparingDouble((ForwardHeadquartersRecord hq) ->
                        vehicle.position().distSqr(hq.position()))
                .thenComparing(hq -> hq.id().toString()));
        for (ForwardHeadquartersRecord hq : candidates) {
            if (hq.ammunition().isEmpty()) {
                continue;
            }
            int accepted = 0;
            for (String ammoId : new ArrayList<>(hq.ammunition().keySet())) {
                accepted += replenishOne(hq.id(), vehicle.id(), ammoId, now);
            }
            if (accepted > 0) {
                return data.militaryVehicle(vehicle.id()).orElse(vehicle);
            }
        }
        return vehicle;
    }

    private MilitaryVehicleRecord processMaintenance(MilitaryVehicleRecord vehicle, long now) {
        if (server == null || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) return vehicle;
        boolean needsHealth = vehicle.health() + 0.01f < vehicle.maxHealth();
        boolean needsEnergy = vehicle.hasEnergyStorage() && vehicle.maxEnergy() > 0
                && vehicle.energy() < vehicle.maxEnergy();
        boolean needs = needsHealth || needsEnergy;
        if (!needs) {
            if (vehicle.maintenanceProgressTicks() == MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS) {
                return vehicle;
            }
            if (vehicle.maintenanceOutpostId() != null || vehicle.maintenanceProgressTicks() > 0) {
                return vehicle.withMaintenance(null, 0, vehicle.health(), vehicle.energy(), 0L,
                        vehicle.maintenanceCompletedGameTime(), now,
                        "maintenance not needed; vehicle already operational");
            }
            return vehicle;
        }
        ServerLevel level = server.getLevel(vehicle.dimension());
        if (level == null || !level.isLoaded(vehicle.position())) {
            return vehicle;
        }
        if (vehicleInActiveCombat(vehicle)) {
            if (vehicle.maintenanceOutpostId() != null || vehicle.maintenanceProgressTicks() > 0) {
                return vehicle.withMaintenance(null, 0, vehicle.health(), vehicle.energy(), 0L,
                        vehicle.maintenanceCompletedGameTime(), now,
                        "maintenance stopped/reset: vehicle is in active combat area");
            }
            return vehicle;
        }
        MilitaryOutpostRecord outpost = nearestFriendlyOutpost(vehicle, level);
        if (outpost == null) {
            if (vehicle.maintenanceOutpostId() != null || vehicle.maintenanceProgressTicks() > 0) {
                return vehicle.withMaintenance(null, 0, vehicle.health(), vehicle.energy(), 0L,
                        vehicle.maintenanceCompletedGameTime(), now,
                        "maintenance reset: vehicle left friendly outpost service area");
            }
            return vehicle;
        }
        MilitaryVehicleRecord working;
        if (outpost.id().equals(vehicle.maintenanceOutpostId())) {
            long last = vehicle.maintenanceLastGameTime();
            long delta = last <= 0L || now < last ? 0L : Math.min(MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS,
                    now - last);
            int progress = Math.min(MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS,
                    vehicle.maintenanceProgressTicks() + (int) delta);
            working = vehicle.withMaintenance(outpost.id(), progress,
                    vehicle.maintenanceStartHealth(), vehicle.maintenanceStartEnergy(), now,
                    vehicle.maintenanceCompletedGameTime(), now,
                    "maintenance in progress at outpost " + outpost.id() + " ("
                            + progress + "/" + MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS
                            + " game ticks)");
        } else {
            working = vehicle.withMaintenance(outpost.id(), 0, vehicle.health(), vehicle.energy(), now,
                    vehicle.maintenanceCompletedGameTime(), now,
                    "maintenance started at outpost " + outpost.id() + " (required "
                            + MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS + " game ticks)");
        }
        int progress = working.maintenanceProgressTicks();
        double fraction = progress / (double) MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS;
        float targetHealth = progress >= MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS
                ? working.maxHealth()
                : working.maintenanceStartHealth()
                        + (working.maxHealth() - working.maintenanceStartHealth()) * (float) fraction;
        int targetEnergy = progress >= MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS
                ? (working.hasEnergyStorage() ? working.maxEnergy() : working.energy())
                : working.hasEnergyStorage() && working.maxEnergy() > 0
                        ? (int) Math.round(working.maintenanceStartEnergy()
                                + (working.maxEnergy() - working.maintenanceStartEnergy()) * fraction)
                        : working.energy();
        if (targetHealth > working.health() + 0.001f || targetEnergy > working.energy()) {
            Optional<SuperbWarfareAdapter.VehicleSnapshot> adjusted =
                    sw.raiseCondition(level, working.entityId(), targetHealth, targetEnergy);
            if (adjusted.isPresent()) {
                SuperbWarfareAdapter.VehicleSnapshot snapshot = adjusted.get();
                working = working.withObservation(working.status(), snapshot.position(), snapshot.health(),
                        snapshot.maxHealth(), snapshot.energy(), snapshot.maxEnergy(),
                        snapshot.hasEnergyStorage(), snapshot.ammoCount(), working.factionId(),
                        working.seatCapacity(), working.supportedRoles(), now, working.message());
            }
        }
        if (progress >= MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS) {
            maintenanceCompletions++;
            return working.withMaintenance(null, MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS,
                    working.maintenanceStartHealth(), working.maintenanceStartEnergy(), now, now, now,
                    "maintenance complete at outpost " + outpost.id()
                            + "; native repair and supported energy restored exactly once");
        }
        return working;
    }

    private boolean vehicleInActiveCombat(MilitaryVehicleRecord vehicle) {
        for (MilitaryMission mission : data.militaryMissions()) {
            if (mission.status() != MilitaryMissionStatus.ACTIVE
                    || !mission.organizationId().equals(vehicle.organizationId())
                    || !mission.dimension().equals(vehicle.dimension())) continue;
            double dx = vehicle.position().getX() - mission.area().getX();
            double dz = vehicle.position().getZ() - mission.area().getZ();
            double reach = mission.radius() + 32.0;
            if (dx * dx + dz * dz <= reach * reach) {
                return true;
            }
        }
        return false;
    }

    private MilitaryOutpostRecord nearestFriendlyOutpost(MilitaryVehicleRecord vehicle, ServerLevel level) {
        String vehicleFaction = currentFaction(vehicle.settlementId());
        if (vehicleFaction.isEmpty()) return null;
        MilitaryOutpostRecord best = null;
        double bestDistance = Double.MAX_VALUE;
        for (MilitaryOutpostRecord outpost : data.militaryOutposts()) {
            if (!outpost.active() || !outpost.dimension().equals(vehicle.dimension())) continue;
            if (!level.isLoaded(outpost.position())) continue;
            MilitaryOrganization owner = data.militaryOrganization(outpost.organizationId()).orElse(null);
            if (owner == null) continue;
            String faction = currentFaction(owner.settlementId());
            if (faction.isEmpty() || !faction.equals(vehicleFaction)) continue;
            double distance = vehicle.position().distSqr(outpost.position());
            if (distance > (double) outpost.serviceRadius() * outpost.serviceRadius()) continue;
            if (distance < bestDistance || (distance == bestDistance
                    && (best == null || outpost.id().toString().compareTo(best.id().toString()) < 0))) {
                best = outpost;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static double horizontalDistance(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    public Metrics metrics() {
        return new Metrics(passes, vehiclesObserved, headquartersEnsured, headquartersCleaned,
                replenishmentOperations, replenishedItems, maintenanceCompletions, failedTicks,
                lastTickNanos / 1000.0, worstTickNanos / 1000.0, data.militaryVehicles().size(),
                data.forwardHeadquarters().size(),
                data.militaryOutposts().stream().filter(MilitaryOutpostRecord::active).count(),
                data.militarySupplyReceipts().size(), sw.available());
    }

    public record Metrics(long passes, long vehiclesObserved, long headquartersEnsured,
            long headquartersCleaned, long replenishmentOperations, long replenishedItems,
            long maintenanceCompletions, long failedTicks, double lastTickMicros,
            double worstTickMicros, int vehicles, int headquarters, long activeOutposts,
            int supplyReceipts, boolean superbWarfareAvailable) {
    }
}
