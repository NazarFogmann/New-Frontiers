// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 11 autonomous urban planning, bounded terrain survey, physical street construction and
 * road-connected parcel planning. It reuses the Phase 4 construction executor for actual building
 * placement and the existing material-store contract for real item consumption; unloaded chunks
 * are never force-loaded or assumed free.
 */
public final class UrbanService {
    private static final Logger LOGGER = LoggerFactory.getLogger(UrbanService.class);
    private static final int STORAGE_RADIUS = 8;

    private static UrbanService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private final ConstructionService construction;
    private final ServerConstructionWorld world;
    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private int boundaryRadius = 32;
    private int surveyRadius = 24;
    private int surveyStep = 4;
    private int maxSurveySamples = 32;
    private int maxStreetBlocks = 4;
    private int settlementCursor;

    public UrbanService(NewFrontiersWorldData data, MinecraftServer server, SimulationScheduler scheduler,
            ConstructionService construction) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
        this.construction = construction;
        this.world = server == null ? null : new ServerConstructionWorld(server);
    }

    public static UrbanService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server, ConstructionService construction) {
        UrbanService service = new UrbanService(settlements.worldData(), server, scheduler, construction)
                .withClock(() -> com.newfrontiers.core.simulation.SimulationClock.ticksThisSession())
                .withLimits(32, 24, 4, 32, 4);
        current = service;
        service.schedule();
        LOGGER.info("Urban service ready: {} plan(s), {} parcel(s)",
                service.data.urbanPlans().size(),
                service.data.urbanPlans().stream().mapToInt(p -> p.parcels().size()).sum());
        return service;
    }

    public static Optional<UrbanService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public UrbanService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? () -> 0L : supplier;
        return this;
    }

    public UrbanService withLimits(int boundaryRadius, int surveyRadius, int surveyStep,
            int maxSurveySamples, int maxStreetBlocks) {
        this.boundaryRadius = Math.max(8, Math.min(128, boundaryRadius));
        this.surveyRadius = Math.max(4, Math.min(128, surveyRadius));
        this.surveyStep = Math.max(1, Math.min(16, surveyStep));
        this.maxSurveySamples = Math.max(1, Math.min(512, maxSurveySamples));
        this.maxStreetBlocks = Math.max(1, Math.min(64, maxStreetBlocks));
        return this;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(20, 18, "urban:tick", "urban", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(2, 1);
        } catch (RuntimeException e) {
            LOGGER.error("Urban pass failed", e);
        } finally {
            schedule();
        }
    }

    public PassResult processOnce(int maxSettlements, int maxParcels) {
        int surveyed = 0;
        int streets = 0;
        int parcels = 0;
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList();
        int processed = 0;
        int total = settlements.size();
        int start = total == 0 ? 0 : Math.floorMod(settlementCursor, total);
        for (int k = 0; k < Math.min(Math.max(1, maxSettlements), total); k++) {
            SettlementRecord settlement = settlements.get((start + k) % total);
            UrbanPlan plan = data.urbanPlan(settlement.id()).orElseGet(() ->
                    UrbanPlan.initial(settlement.id(), boundaryRadius, surveyRadius, surveyStep, now()));
            boolean changed = false;
            int surveyedNow = 0;
            if (!plan.surveyComplete()) {
                SurveyStep step = surveyIncrement(settlement, plan);
                plan = step.plan();
                surveyed += step.newSamples();
                surveyedNow = step.newSamples();
                changed = true;
            }
            if (plan.cells().stream().filter(c -> c.flatEnough(3)).count() >= 4) {
                StreetStep streetStep = advanceStreets(settlement, plan, now());
                plan = streetStep.plan();
                streets += streetStep.placed();
                changed = true;
                if (plan.streets().stream().noneMatch(s -> !s.status().isTerminal())) {
                    ParcelStep parcelStep = tryPlanParcel(settlement, plan, now(), maxParcels);
                    plan = parcelStep.plan();
                    parcels += parcelStep.planned();
                    changed = true;
                }
            }
            parcelStepSync:
            {
                ParcelSync sync = synchronizeParcels(settlement, plan, now());
                plan = sync.plan();
                parcels += sync.completed();
                if (surveyedNow > 0 || streets > 0 || parcels > 0 || !plan.equals(data.urbanPlan(settlement.id()).orElse(null))) {
                    changed = true;
                }
            }
            if (changed) {
                try {
                    data.putUrbanPlan(plan);
                } catch (SettlementDataException e) {
                    LOGGER.warn("Could not persist urban plan for {}: {}", settlement.id(), e.getMessage());
                }
            }
            processed++;
        }
        if (total > 0) {
            settlementCursor = (start + processed) % total;
        }
        return new PassResult(surveyed, streets, parcels);
    }

    public UrbanPlan planFor(SettlementRecord settlement) {
        return data.urbanPlan(settlement.id()).orElseGet(() ->
                UrbanPlan.initial(settlement.id(), boundaryRadius, surveyRadius, surveyStep, now()));
    }

    public UrbanPlan forceSurvey(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        UrbanPlan plan = planFor(settlement);
        int guard = 0;
        while (!plan.surveyComplete() && guard++ < 64) {
            plan = surveyIncrement(settlement, plan).plan();
        }
        data.putUrbanPlan(plan);
        return plan;
    }

    private SurveyStep surveyIncrement(SettlementRecord settlement, UrbanPlan plan) {
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null) {
            return new SurveyStep(plan.withSurvey(plan.surveyCursor(), false, plan.cells(), now(),
                    "settlement dimension unavailable"), 0);
        }
        int span = (plan.surveyRadius() * 2 / plan.surveyStep()) + 1;
        int total = span * span;
        int cursor = Math.min(plan.surveyCursor(), total);
        List<UrbanCell> cells = new ArrayList<>(plan.cells());
        int samples = 0;
        while (cursor < total && samples < maxSurveySamples) {
            int ix = cursor % span;
            int iz = cursor / span;
            int dx = -plan.surveyRadius() + ix * plan.surveyStep();
            int dz = -plan.surveyRadius() + iz * plan.surveyStep();
            int x = settlement.center().getX() + dx;
            int z = settlement.center().getZ() + dz;
            cells.removeIf(c -> c.x() == x && c.z() == z);
            cells.add(sampleCell(level, settlement, x, z));
            cursor++;
            samples++;
        }
        if (cells.size() > UrbanPlan.MAX_CELLS) {
            cells.subList(UrbanPlan.MAX_CELLS, cells.size()).clear();
        }
        boolean complete = cursor >= total;
        UrbanPlan updated = plan.withSurvey(cursor, complete, cells, now(),
                complete ? "terrain survey complete (" + cells.size() + " samples)" : "surveying " + cursor + "/" + total);
        return new SurveyStep(updated, samples);
    }

    private UrbanCell sampleCell(ServerLevel level, SettlementRecord settlement, int x, int z) {
        BlockPos probe = new BlockPos(x, settlement.center().getY(), z);
        if (!level.isLoaded(probe)) {
            return new UrbanCell(x, z, 0, false, false, false, 0);
        }
        int height = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (height <= level.getMinBuildHeight() + 1 || height >= level.getMaxBuildHeight() - 1) {
            return new UrbanCell(x, z, height, true, false, false, 0);
        }
        BlockState ground = level.getBlockState(new BlockPos(x, height - 1, z));
        BlockState air = level.getBlockState(new BlockPos(x, height, z));
        BlockState air2 = level.getBlockState(new BlockPos(x, height + 1, z));
        boolean water = !ground.getFluidState().isEmpty() || ground.is(net.minecraft.world.level.block.Blocks.WATER);
        boolean solid = !ground.isAir() && ground.getFluidState().isEmpty() && !ground.canBeReplaced();
        boolean clear = air.isAir() && air2.isAir();
        int slope = 0;
        for (int[] d : new int[][] {{surveyStep, 0}, {-surveyStep, 0}, {0, surveyStep}, {0, -surveyStep}}) {
            BlockPos neighbour = new BlockPos(x + d[0], settlement.center().getY(), z + d[1]);
            if (level.isLoaded(neighbour)) {
                slope = Math.max(slope, Math.abs(level.getHeight(
                        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + d[0], z + d[1]) - height));
            }
        }
        return new UrbanCell(x, z, height, true, solid && clear && !water, water, slope);
    }

    private StreetStep advanceStreets(SettlementRecord settlement, UrbanPlan plan, long now) {
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null) {
            return new StreetStep(plan, 0);
        }
        List<StreetSegment> streets = new ArrayList<>(plan.streets());
        boolean hasActive = streets.stream().anyMatch(s -> !s.status().isTerminal() && s.status() != StreetStatus.PAUSED);
        if (!hasActive && streets.stream().noneMatch(s -> s.status() == StreetStatus.PAUSED)) {
            if (streets.size() < 6) {
                Optional<StreetSegment> candidate = planStreet(settlement, level, streets, plan.parcels());
                if (candidate.isPresent()) {
                    streets.add(candidate.get());
                }
            }
        }
        int placedTotal = 0;
        BlockPos storagePos = findContainer(level, settlement.center(), STORAGE_RADIUS);
        MaterialStore store = storagePos == null ? null
                : world.materialStore(settlement.dimension(), storagePos);
        for (int i = 0; i < streets.size(); i++) {
            StreetSegment segment = streets.get(i);
            if (segment.status() == StreetStatus.CONSTRUCTED || segment.status() == StreetStatus.FAILED) {
                continue;
            }
            if (!level.isLoaded(segment.positionAt(0))) {
                streets.set(i, segment.withProgress(segment.placed(), StreetStatus.PAUSED, now,
                        "street chunk is unloaded; waiting"));
                continue;
            }
            int index = segment.placed();
            int placed = 0;
            while (index < segment.total() && placed < maxStreetBlocks) {
                BlockPos pos = segment.positionAt(index);
                if (!level.isLoaded(pos)) {
                    streets.set(i, segment.withProgress(index, StreetStatus.PAUSED, now,
                            "street position chunk unloaded; waiting"));
                    segment = streets.get(i);
                    break;
                }
                if (world.matchesState(settlement.dimension(), pos, StreetSegment.BLOCK_STATE)) {
                    index++;
                    continue;
                }
                BlockKind kind = world.kindAt(settlement.dimension(), pos);
                if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
                    streets.set(i, segment.withProgress(index, StreetStatus.PAUSED, now,
                            "street blocked by " + kind + " at " + pos.toShortString()));
                    segment = streets.get(i);
                    break;
                }
                if (store == null || !store.accessible()) {
                    streets.set(i, segment.withProgress(index, StreetStatus.PAUSED, now,
                            "waiting for loaded material container with gravel"));
                    segment = streets.get(i);
                    break;
                }
                ItemResource gravel = ItemResource.of(StreetSegment.MATERIAL);
                if (store.extract(gravel, 1) != 1) {
                    streets.set(i, segment.withProgress(index, StreetStatus.PAUSED, now,
                            "waiting for real gravel in material container"));
                    segment = streets.get(i);
                    break;
                }
                if (!world.place(settlement.dimension(), pos, StreetSegment.BLOCK_STATE)) {
                    store.insert(gravel, 1);
                    streets.set(i, segment.withProgress(index, StreetStatus.PAUSED, now,
                            "could not place street block at " + pos.toShortString()));
                    segment = streets.get(i);
                    break;
                }
                index++;
                placed++;
                placedTotal++;
            }
            StreetStatus next = segment.status();
            if (index >= segment.total()) {
                boolean valid = true;
                for (int k = 0; k < segment.total(); k++) {
                    if (!world.matchesState(settlement.dimension(), segment.positionAt(k), StreetSegment.BLOCK_STATE)) {
                        valid = false;
                        break;
                    }
                }
                next = valid ? StreetStatus.CONSTRUCTED : StreetStatus.PAUSED;
                if (valid) {
                    segment = segment.withProgress(index, next, now, "street physically verified");
                } else {
                    segment = segment.withProgress(index, next, now, "street verification mismatch");
                }
            } else if (index > segment.placed()) {
                segment = segment.withProgress(index, StreetStatus.BUILDING, now,
                        "street constructing " + index + "/" + segment.total());
            }
            streets.set(i, segment);
        }
        return new StreetStep(plan.withStreets(streets, now, "street graph updated"), placedTotal);
    }

    private Optional<StreetSegment> planStreet(SettlementRecord settlement, ServerLevel level,
            List<StreetSegment> existing, List<ParcelRecord> parcels) {
        // 20-block spacing leaves room for the deepest supported building footprint on one side
        // without the next street cutting through a parcel.
        int[] zOffsets = {0, 20, -20, 40, -40, 60, -60, 80};
        int startX = settlement.center().getX() + 2;
        // Sixteen blocks accommodate sourced schematics (up to 16 wide) while staying within the
        // bounded per-tick construction budget.
        int length = 16;
        for (int dz : zOffsets) {
            int baseZ = settlement.center().getZ() + dz;
            boolean already = existing.stream().anyMatch(s -> s.startX() == startX && s.startZ() == baseZ);
            if (already) {
                continue;
            }
            List<BlockPos> positions = new ArrayList<>();
            int y = -1;
            boolean valid = true;
            for (int i = 0; i < length && valid; i++) {
                int x = startX + i;
                BlockPos loadedProbe = new BlockPos(x, settlement.center().getY(), baseZ);
                if (!level.isLoaded(loadedProbe)) {
                    valid = false;
                    break;
                }
                int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, baseZ);
                if (Math.abs(surface - settlement.center().getY()) > 8) {
                    valid = false;
                    break;
                }
                if (y < 0) {
                    y = surface;
                } else if (surface != y) {
                    valid = false;
                    break;
                }
                BlockPos pos = new BlockPos(x, y, baseZ);
                if (streetCrossesReserved(settlement, parcels, pos)) {
                    valid = false;
                    break;
                }
                BlockKind kind = world.kindAt(settlement.dimension(), pos);
                BlockKind below = world.kindAt(settlement.dimension(), pos.below());
                if ((kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE)
                        || (below != BlockKind.SOLID && below != BlockKind.SOFT_NATURAL)) {
                    valid = false;
                    break;
                }
                positions.add(pos);
            }
            if (!valid || positions.isEmpty()) {
                continue;
            }
            return Optional.of(new StreetSegment(UUID.randomUUID(), startX, baseZ, startX + length - 1, baseZ,
                    y, 0, length, StreetStatus.PLANNED, now(), now(),
                    "planned horizontal street from surveyed terrain"));
        }
        return Optional.empty();
    }

    private boolean streetCrossesReserved(SettlementRecord settlement, List<ParcelRecord> parcels, BlockPos pos) {
        for (ParcelRecord parcel : parcels) {
            if (pos.getX() >= parcel.origin().getX() && pos.getX() < parcel.origin().getX() + parcel.sizeX()
                    && pos.getZ() >= parcel.origin().getZ() && pos.getZ() < parcel.origin().getZ() + parcel.sizeZ()) {
                return true;
            }
        }
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildingsForSettlement(settlement.id())) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null && containsReserved(building.origin(), def, pos)) {
                return true;
            }
        }
        for (ConstructionProject project : data.projectsForSettlement(settlement.id())) {
            if (project.status().isTerminal()) {
                continue;
            }
            BuildingDefinition def = registry.get(project.buildingId()).orElse(null);
            if (def != null && containsReserved(project.origin(), def, pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsReserved(BlockPos origin, BuildingDefinition definition, BlockPos pos) {
        return pos.getX() >= origin.getX() && pos.getX() < origin.getX() + definition.structure().size().getX()
                && pos.getZ() >= origin.getZ() && pos.getZ() < origin.getZ() + definition.structure().size().getZ();
    }

    private ParcelStep tryPlanParcel(SettlementRecord settlement, UrbanPlan plan, long now, int maxParcels) {
        if (construction == null || maxParcels <= 0) {
            return new ParcelStep(plan, 0);
        }
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null) {
            return new ParcelStep(plan, 0);
        }
        List<StreetSegment> constructed = plan.streets().stream()
                .filter(s -> s.status() == StreetStatus.CONSTRUCTED && s.horizontal()).toList();
        if (constructed.isEmpty()) {
            return new ParcelStep(plan, 0);
        }
        Optional<BuildingDefinition> need = chooseNeed(settlement, plan);
        if (need.isEmpty()) {
            return new ParcelStep(plan, 0);
        }
        BuildingDefinition definition = need.get();
        ZoneType zone = zoneFor(definition);
        List<ParcelRecord> parcels = new ArrayList<>(plan.parcels());
        long activeForBuilding = parcels.stream()
                .filter(p -> p.buildingId().equals(definition.id())
                        && (p.status() == ParcelStatus.PLANNED || p.status() == ParcelStatus.RESERVED
                        || p.status() == ParcelStatus.BUILDING))
                .count();
        if (activeForBuilding > 0) {
            return new ParcelStep(plan, 0);
        }
        long activeParcels = parcels.stream()
                .filter(p -> p.status() == ParcelStatus.PLANNED || p.status() == ParcelStatus.RESERVED
                        || p.status() == ParcelStatus.BUILDING)
                .count();
        if (activeParcels >= 2) {
            return new ParcelStep(plan, 0);
        }
        boolean recentFailure = parcels.stream()
                .anyMatch(p -> p.buildingId().equals(definition.id())
                        && p.status() == ParcelStatus.FAILED
                        && now - p.updatedTick() < 1200L);
        if (recentFailure) {
            return new ParcelStep(plan, 0);
        }
        BlockPos storagePos = findContainer(level, settlement.center(), STORAGE_RADIUS);
        int planned = 0;
        List<Integer> exitXs = blueprintAccessExits(definition);
        if (exitXs.isEmpty()) {
            LOGGER.debug("Building {} has no walkable blueprint path from entrance to the street face",
                    definition.id());
            return new ParcelStep(plan, 0);
        }
        for (StreetSegment street : constructed) {
            if (planned >= maxParcels) {
                break;
            }
            boolean placedOnStreet = false;
            for (int offset = 0; offset < street.total() && !placedOnStreet; offset += 2) {
                BlockPos roadAnchor = street.positionAt(offset);
                if (roadAnchor == null || !world.matchesState(settlement.dimension(), roadAnchor,
                        StreetSegment.BLOCK_STATE)) {
                    continue;
                }
                for (int exitX : exitXs) {
                    BlockPos origin = new BlockPos(roadAnchor.getX() - exitX, street.y(),
                            street.z() + 1);
                    BlockPos entrance = origin.offset(definition.entranceOffset());
                    BlockPos boundaryCell = origin.offset(exitX, definition.entranceOffset().getY(), 0);
                    BlockPos roadCell = new BlockPos(roadAnchor.getX(), origin.getY(), street.z());
                    if (!level.isLoaded(origin) || !level.isLoaded(entrance) || !level.isLoaded(boundaryCell)) {
                        continue;
                    }
                    if (!validateParcelSite(level, settlement, origin, definition, entrance, boundaryCell,
                            roadCell, exitX)) {
                        continue;
                    }
                    boolean occupied = parcels.stream().anyMatch(p -> overlaps(p.origin(), p.sizeX(), p.sizeZ(),
                            origin, definition.structure().size().getX(), definition.structure().size().getZ()));
                    if (occupied) {
                        continue;
                    }
                    try {
                        ConstructionProject project = construction.planAt(settlement.id(), definition.id(),
                                origin, storagePos);
                        ParcelRecord parcel = new ParcelRecord(UUID.randomUUID(), origin,
                                definition.structure().size().getX(), definition.structure().size().getY(),
                                definition.structure().size().getZ(), entrance, street.id(), zone,
                                definition.id(), project.id(), ParcelStatus.RESERVED, now, now,
                                "parcel physically validated with walkable road access (" + exitX
                                        + "); construction project " + project.id());
                        parcels.add(parcel);
                        planned++;
                        placedOnStreet = true;
                        break;
                    } catch (SettlementDataException e) {
                        LOGGER.debug("Parcel candidate rejected for {}: {}", settlement.id(), e.getMessage());
                    }
                }
            }
        }
        return new ParcelStep(plan.withParcels(parcels, now, "parcels=" + parcels.size()), planned);
    }

    /**
     * Walkable exits on the north wall face (relative z=0) reachable from the entrance inside the
     * blueprint at the entrance's foot level. A sourced building may have a porch or garden path
     * several blocks deep before reaching the street; the planner anchors any such exit to a road.
     */
    private static List<Integer> blueprintAccessExits(BuildingDefinition definition) {
        int sx = definition.structure().size().getX();
        int sz = definition.structure().size().getZ();
        BlockPos entrance = definition.entranceOffset();
        int ey = entrance.getY();
        if (ey > 2 || entrance.getX() < 0 || entrance.getX() >= sx
                || entrance.getZ() < 0 || entrance.getZ() >= sz) {
            return List.of();
        }
        Map<Long, String> states = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            states.put(key(block.x(), block.y(), block.z()), block.blockState());
        }
        if (!blueprintWalkable(states.get(key(entrance.getX(), ey, entrance.getZ())))) {
            return List.of();
        }
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(new int[] {entrance.getX(), entrance.getZ()});
        seen.add(key(entrance.getX(), 0, entrance.getZ()));
        Set<Integer> exits = new java.util.TreeSet<>();
        while (!queue.isEmpty()) {
            int[] cell = queue.poll();
            int x = cell[0];
            int z = cell[1];
            if (z == 0) {
                exits.add(x);
            }
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0];
                int nz = z + d[1];
                if (nx < 0 || nx >= sx || nz < 0 || nz >= sz) {
                    continue;
                }
                long k = key(nx, 0, nz);
                if (!seen.add(k)) {
                    continue;
                }
                if (!blueprintWalkable(states.get(key(nx, ey, nz)))) {
                    continue;
                }
                if (!blueprintFloorSupported(states, nx, ey, nz)) {
                    continue;
                }
                queue.add(new int[] {nx, nz});
            }
        }
        return List.copyOf(exits);
    }

    private static boolean blueprintFloorSupported(Map<Long, String> states, int x, int y, int z) {
        if (y == 0) {
            return true; // site validation requires solid ground directly below the origin plane
        }
        String below = states.get(key(x, y - 1, z));
        return below != null && !isAirLike(below);
    }

    private static boolean blueprintWalkable(String state) {
        return state == null || isAirLike(state);
    }

    private static boolean isAirLike(String state) {
        String id = StructureBlueprint.itemIdFor(state);
        return id.equals("minecraft:air") || id.equals("minecraft:cave_air")
                || id.equals("minecraft:void_air") || id.endsWith("_air");
    }

    private static long key(int x, int y, int z) {
        return (((long) x) & 0x1FFFFF) | ((((long) z) & 0x1FFFFF) << 21) | ((((long) y) & 0x3FF) << 42);
    }

    private boolean validateParcelSite(ServerLevel level, SettlementRecord settlement, BlockPos origin,
            BuildingDefinition definition, BlockPos entrance, BlockPos boundaryCell, BlockPos roadCell,
            int exitX) {
        int sx = definition.structure().size().getX();
        int sy = definition.structure().size().getY();
        int sz = definition.structure().size().getZ();
        if (!level.isLoaded(origin) || !level.isLoaded(origin.offset(sx - 1, sy - 1, sz - 1))) {
            return false;
        }
        if (!world.matchesState(settlement.dimension(), roadCell, StreetSegment.BLOCK_STATE)) {
            return false;
        }
        if (!blueprintAccessExits(definition).contains(exitX)) {
            return false;
        }
        BlockKind boundaryKind = world.kindAt(settlement.dimension(), boundaryCell);
        if (boundaryKind != BlockKind.AIR && boundaryKind != BlockKind.REPLACEABLE) {
            return false;
        }
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                BlockPos ground = origin.offset(x, -1, z);
                BlockKind groundKind = world.kindAt(settlement.dimension(), ground);
                if (groundKind != BlockKind.SOLID && groundKind != BlockKind.SOFT_NATURAL) {
                    return false;
                }
                for (int y = 0; y < sy; y++) {
                    BlockPos pos = origin.offset(x, y, z);
                    BlockKind kind = world.kindAt(settlement.dimension(), pos);
                    if (!definition.placementPolicy().allows(kind)) {
                        return false;
                    }
                }
            }
        }
        BlockKind entranceKind = world.kindAt(settlement.dimension(), entrance);
        return entranceKind == BlockKind.AIR || entranceKind == BlockKind.REPLACEABLE;
    }

    private ParcelSync synchronizeParcels(SettlementRecord settlement, UrbanPlan plan, long now) {
        List<ParcelRecord> parcels = new ArrayList<>(plan.parcels());
        boolean changed = false;
        int completed = 0;
        for (int i = 0; i < parcels.size(); i++) {
            ParcelRecord parcel = parcels.get(i);
            if (parcel.projectId() == null) {
                continue;
            }
            Optional<ConstructionProject> project = data.project(parcel.projectId());
            if (project.isEmpty()) {
                parcels.set(i, parcel.withStatus(ParcelStatus.FAILED, null, now, "construction project disappeared"));
                changed = true;
                continue;
            }
            ConstructionProject p = project.get();
            boolean built = data.buildings().stream().anyMatch(b -> b.id().equals(p.id()));
            if (built && p.status() == ProjectStatus.COMPLETED) {
                if (parcel.status() != ParcelStatus.COMPLETED) {
                    if (validateCompletedParcel(settlement, parcel)) {
                        parcels.set(i, parcel.withStatus(ParcelStatus.COMPLETED, p.id(), now,
                                "physical building verified with road access"));
                        completed++;
                        changed = true;
                    } else if (parcel.status() != ParcelStatus.BUILDING) {
                        parcels.set(i, parcel.withStatus(ParcelStatus.BUILDING, p.id(), now,
                                "waiting for final physical access verification"));
                        changed = true;
                    }
                }
            } else if (p.status() == ProjectStatus.CANCELLED || p.status() == ProjectStatus.FAILED) {
                parcels.set(i, parcel.withStatus(ParcelStatus.FAILED, p.id(), now,
                        "construction ended: " + p.status()));
                changed = true;
            } else if (parcel.status() == ParcelStatus.RESERVED && p.status() != ProjectStatus.WAITING_FOR_MATERIALS) {
                parcels.set(i, parcel.withStatus(ParcelStatus.BUILDING, p.id(), now,
                        "construction " + p.status()));
                changed = true;
            }
        }
        if (changed) {
            assignOccupancy(settlement, now);
        }
        return new ParcelSync(plan.withParcels(parcels, now, plan.message()), completed);
    }

    private boolean validateCompletedParcel(SettlementRecord settlement, ParcelRecord parcel) {
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null || !level.isLoaded(parcel.origin())) {
            return false;
        }
        BuildingDefinition def = BuildingRegistry.current().get(parcel.buildingId()).orElse(null);
        if (def == null) {
            return false;
        }
        if (!level.isLoaded(parcel.entrance())) {
            return false;
        }
        int sx = def.structure().size().getX();
        int sz = def.structure().size().getZ();
        int exitY = def.entranceOffset().getY();
        int feetY = parcel.origin().getY() + exitY;
        if (Math.abs(feetY - (parcel.origin().getY() + 1)) > 1) {
            return false; // more than a one-block step to the street surface
        }
        BlockKind entranceKind = world.kindAt(settlement.dimension(), parcel.entrance());
        if (entranceKind != BlockKind.AIR && entranceKind != BlockKind.REPLACEABLE) {
            return false;
        }
        int localEntranceX = def.entranceOffset().getX();
        int localEntranceZ = def.entranceOffset().getZ();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(new int[] {localEntranceX, localEntranceZ});
        seen.add(key(localEntranceX, 0, localEntranceZ));
        while (!queue.isEmpty()) {
            int[] cell = queue.poll();
            int lx = cell[0];
            int lz = cell[1];
            if (lz == 0) {
                BlockPos roadCell = new BlockPos(parcel.origin().getX() + lx, parcel.origin().getY(),
                        parcel.origin().getZ() - 1);
                if (world.matchesState(settlement.dimension(), roadCell, StreetSegment.BLOCK_STATE)) {
                    return true;
                }
            }
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = lx + d[0];
                int nz = lz + d[1];
                if (nx < 0 || nx >= sx || nz < 0 || nz >= sz) {
                    continue;
                }
                long k = key(nx, 0, nz);
                if (!seen.add(k)) {
                    continue;
                }
                BlockPos worldCell = new BlockPos(parcel.origin().getX() + nx, feetY,
                        parcel.origin().getZ() + nz);
                BlockKind kind = world.kindAt(settlement.dimension(), worldCell);
                if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
                    continue;
                }
                BlockKind floor = world.kindAt(settlement.dimension(), worldCell.below());
                if (floor != BlockKind.SOLID && floor != BlockKind.SOFT_NATURAL
                        && floor != BlockKind.BLOCK_ENTITY) {
                    continue;
                }
                queue.add(new int[] {nx, nz});
            }
        }
        return false;
    }

    private Optional<BuildingDefinition> chooseNeed(SettlementRecord settlement, UrbanPlan plan) {
        BuildingRegistry registry = BuildingRegistry.current();
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        List<BuildingDefinition> compatible = registry.compatible(culture, bloc, settlement.stage());
        if (compatible.isEmpty()) {
            return Optional.empty();
        }
        List<BuildingInstance> buildings = data.buildingsForSettlement(settlement.id());
        List<ConstructionProject> active = data.projectsForSettlement(settlement.id()).stream()
                .filter(p -> !p.status().isTerminal()).toList();
        List<ResourceLocation> present = new ArrayList<>();
        buildings.forEach(b -> present.add(b.buildingId()));
        active.forEach(p -> present.add(p.buildingId()));

        int residentialCapacity = 0;
        for (BuildingInstance b : buildings) {
            var def = registry.get(b.buildingId()).orElse(null);
            if (def != null && def.category() == BuildingCategory.HOUSING) {
                residentialCapacity += def.residentialCapacity();
            }
        }
        for (ConstructionProject project : active) {
            var def = registry.get(project.buildingId()).orElse(null);
            if (def != null && def.category() == BuildingCategory.HOUSING) {
                residentialCapacity += def.residentialCapacity();
            }
        }
        if (residentialCapacity < Math.max(1, settlement.population())) {
            Optional<BuildingDefinition> house = pick(compatible, present, d -> d.category() == BuildingCategory.HOUSING);
            if (house.isPresent()) {
                return house;
            }
        }
        boolean hasStorage = present.stream().anyMatch(id -> registry.get(id)
                .map(d -> d.category() == BuildingCategory.STORAGE).orElse(false));
        if (!hasStorage) {
            Optional<BuildingDefinition> storage = pick(compatible, present, d -> d.category() == BuildingCategory.STORAGE);
            if (storage.isPresent()) {
                return storage;
            }
        }
        boolean hasMarket = present.stream().anyMatch(id -> registry.get(id)
                .map(d -> d.category() == BuildingCategory.COMMERCIAL).orElse(false));
        if (!hasMarket) {
            Optional<BuildingDefinition> market = pick(compatible, present, d -> d.category() == BuildingCategory.COMMERCIAL);
            if (market.isPresent()) {
                return market;
            }
        }
        boolean hasWorkshop = present.stream().anyMatch(id -> registry.get(id)
                .map(d -> d.category() == BuildingCategory.WORKSHOP).orElse(false));
        if (!hasWorkshop) {
            Optional<BuildingDefinition> workshop = pick(compatible, present, d -> d.category() == BuildingCategory.WORKSHOP);
            if (workshop.isPresent()) {
                return workshop;
            }
        }
        boolean hasPublic = present.stream().anyMatch(id -> registry.get(id)
                .map(d -> d.category() == BuildingCategory.PUBLIC).orElse(false));
        if (!hasPublic && (settlement.stage().ordinal() >= 1 || settlement.population() >= 4)) {
            Optional<BuildingDefinition> civic = pick(compatible, present, d -> d.category() == BuildingCategory.PUBLIC);
            if (civic.isPresent()) {
                return civic;
            }
        }
        boolean hasMilitary = present.stream().anyMatch(id -> registry.get(id)
                .map(d -> d.category() == BuildingCategory.MILITARY).orElse(false));
        boolean militaryNeeded = data.militaryOrganizations().stream()
                .anyMatch(org -> org.settlementId().equals(settlement.id()));
        if (!hasMilitary && militaryNeeded) {
            Optional<BuildingDefinition> barracks = pick(compatible, present, d -> d.category() == BuildingCategory.MILITARY);
            if (barracks.isPresent()) {
                return barracks;
            }
        }
        if (residentialCapacity < Math.max(1, settlement.population()) + 4) {
            Optional<BuildingDefinition> house = pick(compatible, present, d -> d.category() == BuildingCategory.HOUSING);
            if (house.isPresent()) {
                return house;
            }
        }
        return Optional.empty();
    }

    private static Optional<BuildingDefinition> pick(List<BuildingDefinition> compatible,
            List<ResourceLocation> present, java.util.function.Predicate<BuildingDefinition> filter) {
        return compatible.stream()
                .filter(filter)
                .filter(d -> !present.contains(d.id()) || !d.unique())
                .min(Comparator.comparingInt(BuildingDefinition::priority)
                        .thenComparing(d -> d.id().toString()));
    }

    private static ZoneType zoneFor(BuildingDefinition definition) {
        if (!definition.zone().isEmpty()) {
            return ZoneType.parse(definition.zone());
        }
        return switch (definition.category()) {
            case HOUSING -> ZoneType.RESIDENTIAL;
            case FOOD_PRODUCTION, AGRICULTURE -> ZoneType.AGRICULTURAL;
            case STORAGE -> ZoneType.STORAGE;
            case WORKSHOP -> ZoneType.INDUSTRIAL;
            case COMMERCIAL -> ZoneType.COMMERCIAL;
            case PUBLIC -> ZoneType.PUBLIC;
            case MILITARY -> ZoneType.MILITARY;
            case INFRASTRUCTURE -> ZoneType.INFRASTRUCTURE;
        };
    }

    private static boolean overlaps(BlockPos a, int ax, int az, BlockPos b, int bx, int bz) {
        return a.getX() < b.getX() + bx && a.getX() + ax > b.getX()
                && a.getZ() < b.getZ() + bz && a.getZ() + az > b.getZ();
    }

    public static BlockPos findContainer(ServerLevel level, BlockPos center, int radius) {
        if (level == null || center == null) {
            return null;
        }
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -3, -radius),
                center.offset(radius, 3, radius))) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof Container) {
                return pos.immutable();
            }
        }
        return null;
    }

    /** Assigns existing alive NPC records to completed residential/workplace buildings; never fabricates NPCs. */
    public int assignOccupancy(SettlementRecord settlement, long now) {
        BuildingRegistry registry = BuildingRegistry.current();
        List<BuildingInstance> buildings = data.buildingsForSettlement(settlement.id());
        List<BuildingInstance> homes = buildings.stream()
                .filter(b -> registry.get(b.buildingId()).map(d -> d.category() == BuildingCategory.HOUSING)
                        .orElse(false)).toList();
        List<NpcRecord> npcs = data.npcsForSettlement(settlement.id()).stream()
                .filter(npc -> npc.isAlive() && npc.isResident()
                        && !com.newfrontiers.production.ProductionSiteService.isProductionWorker(data, npc.id()))
                .sorted(Comparator.comparing(NpcRecord::createdTick).thenComparing(n -> n.id().toString()))
                .toList();
        Map<UUID, Integer> homeLoad = new LinkedHashMap<>();
        for (BuildingInstance home : homes) {
            homeLoad.put(home.id(), 0);
        }
        int assignments = 0;
        for (NpcRecord npc : npcs) {
            Optional<BuildingInstance> currentHome = homes.stream()
                    .filter(h -> contains(h, registry.get(h.buildingId()).orElse(null), npc.homePosition()))
                    .findFirst();
            if (currentHome.isPresent()) {
                homeLoad.merge(currentHome.get().id(), 1, Integer::sum);
                continue;
            }
            for (BuildingInstance home : homes) {
                BuildingDefinition def = registry.get(home.buildingId()).orElse(null);
                if (def == null || def.residentialCapacity() <= 0) {
                    continue;
                }
                if (homeLoad.getOrDefault(home.id(), 0) < def.residentialCapacity()) {
                    try {
                        data.updateNpc(npc.withHomePosition(home.origin()));
                        homeLoad.merge(home.id(), 1, Integer::sum);
                        assignments++;
                    } catch (SettlementDataException e) {
                        LOGGER.warn("Could not assign home occupancy: {}", e.getMessage());
                    }
                    break;
                }
            }
        }
        List<BuildingInstance> workplaces = buildings.stream()
                .filter(b -> registry.get(b.buildingId()).map(d -> d.workplaceJobs() > 0).orElse(false)).toList();
        Map<UUID, Integer> jobLoad = new LinkedHashMap<>();
        for (BuildingInstance workplace : workplaces) {
            jobLoad.put(workplace.id(), 0);
        }
        for (NpcRecord npc : data.npcsForSettlement(settlement.id()).stream()
                .filter(npc -> npc.isAlive() && npc.isResident()
                        && !com.newfrontiers.production.ProductionSiteService.isProductionWorker(data, npc.id()))
                .toList()) {
            Optional<BuildingInstance> currentJob = workplaces.stream()
                    .filter(w -> npc.workplacePosition() != null && contains(w,
                            registry.get(w.buildingId()).orElse(null), npc.workplacePosition()))
                    .findFirst();
            if (currentJob.isPresent()) {
                jobLoad.merge(currentJob.get().id(), 1, Integer::sum);
                continue;
            }
            if (npc.workplacePosition() != null) {
                continue;
            }
            for (BuildingInstance workplace : workplaces) {
                BuildingDefinition def = registry.get(workplace.buildingId()).orElse(null);
                if (def == null || def.workplaceJobs() <= 0) {
                    continue;
                }
                if (jobLoad.getOrDefault(workplace.id(), 0) < def.workplaceJobs()) {
                    try {
                        NpcRecord updated = new NpcRecord(npc.id(), npc.settlementId(), npc.name(),
                                npc.cultureId(), npc.factionId(),
                                npc.professionId().isEmpty() ? "newfrontiers:worker" : npc.professionId(),
                                npc.dimension(), npc.homePosition(), workplace.origin(), npc.needs(),
                                npc.lifeState(), npc.entityUuid(), npc.createdTick());
                        data.updateNpc(updated);
                        jobLoad.merge(workplace.id(), 1, Integer::sum);
                        assignments++;
                    } catch (SettlementDataException e) {
                        LOGGER.warn("Could not assign workplace occupancy: {}", e.getMessage());
                    }
                    break;
                }
            }
        }
        return assignments;
    }

    private static boolean contains(BuildingInstance building, BuildingDefinition definition, BlockPos pos) {
        if (definition == null || pos == null) {
            return false;
        }
        return pos.getX() >= building.origin().getX()
                && pos.getX() < building.origin().getX() + definition.structure().size().getX()
                && pos.getY() >= building.origin().getY()
                && pos.getY() < building.origin().getY() + definition.structure().size().getY()
                && pos.getZ() >= building.origin().getZ()
                && pos.getZ() < building.origin().getZ() + definition.structure().size().getZ();
    }

    public int residentialCapacity(UUID settlementId) {
        BuildingRegistry registry = BuildingRegistry.current();
        int capacity = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null && def.category() == BuildingCategory.HOUSING) {
                capacity += def.residentialCapacity();
            }
        }
        return capacity;
    }

    public int workplaceCapacity(UUID settlementId) {
        BuildingRegistry registry = BuildingRegistry.current();
        int jobs = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null) {
                jobs += def.workplaceJobs();
            }
        }
        return jobs;
    }

    public int militaryBuildingCount(UUID settlementId) {
        BuildingRegistry registry = BuildingRegistry.current();
        int count = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            if (registry.get(building.buildingId()).map(d -> d.category() == BuildingCategory.MILITARY)
                    .orElse(false)) {
                count++;
            }
        }
        return count;
    }

    public record PassResult(int surveyedSamples, int streetBlocksPlaced, int parcelsCompleted) {
    }

    private record SurveyStep(UrbanPlan plan, int newSamples) {
    }

    private record StreetStep(UrbanPlan plan, int placed) {
    }

    private record ParcelStep(UrbanPlan plan, int planned) {
    }

    private record ParcelSync(UrbanPlan plan, int completed) {
    }
}
