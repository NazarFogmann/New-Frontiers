// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Monitors physical farm state and moves real items from a farm output to a settlement container.
 *
 * <p>Production is never inferred from elapsed time. A farm is reported OPERATIONAL only when its
 * real output inventory grew since the previous observation. No abstract stock is credited:
 * collection moves actual {@link ItemStack}s between two real inventories.</p>
 */
public final class FarmService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FarmService.class);
    private static final float MIN_ABS_SPEED = 1.0e-3f;

    private static FarmService current;

    private final NewFrontiersWorldData data;
    private final SimulationScheduler scheduler;
    private final MinecraftServer server;
    private boolean active = true;

    private FarmService(SettlementService settlements, SimulationScheduler scheduler, MinecraftServer server) {
        this.data = settlements.worldData();
        this.scheduler = scheduler;
        this.server = server;
    }

    public static FarmService start(
            SettlementService settlements, SimulationScheduler scheduler, MinecraftServer server) {
        FarmService service = new FarmService(settlements, scheduler, server);
        current = service;
        service.schedule();
        LOGGER.info("Farm monitor ready: {} farm(s)", service.data.farms().size());
        return service;
    }

    public static Optional<FarmService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void schedule() {
        if (!active) {
            return;
        }
        int interval = NewFrontiersConfig.FARM_MONITOR_INTERVAL_TICKS.get();
        scheduler.scheduleUnique(Math.max(20, interval), 12, "farms:monitor", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            monitorOnce(NewFrontiersConfig.FARM_MONITOR_MAX_PER_PASS.get());
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.error("Farm monitoring pass failed", e);
        } finally {
            schedule();
        }
    }

    public void monitorOnce(int maxFarms) throws SettlementDataException {
        List<FarmRecord> farms = data.farms().stream().limit(Math.max(1, maxFarms)).toList();
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        for (FarmRecord farm : farms) {
            data.updateFarm(observe(farm, tick));
        }
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public void persist(FarmRecord farm) throws SettlementDataException {
        data.updateFarm(farm);
    }

    public FarmRecord observe(FarmRecord farm, long tick) {
        BuildingDefinition definition = BuildingRegistry.current().get(farm.buildingId()).orElse(null);
        if (definition == null || definition.farmSpec() == null) {
            return farm.withObservation(FarmRecord.FarmStatus.UNAVAILABLE,
                    farm.lastObservedOutput(), tick);
        }
        if (farm.outputPos().equals(BlockPos.ZERO)) {
            farm = farm.withOutputPos(farm.origin().offset(rotatedOffset(definition,
                    definition.farmSpec().outputOffset(), farm.rotation())));
        }
        if (definition.requiresCreate() && !IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)) {
            return farm.withObservation(FarmRecord.FarmStatus.UNAVAILABLE,
                    farm.lastObservedOutput(), tick);
        }
        ServerLevel level = server.getLevel(farm.dimension());
        if (level == null || !level.isLoaded(farm.origin()) || !level.isLoaded(farm.outputPos())) {
            return farm.withObservation(FarmRecord.FarmStatus.UNAVAILABLE,
                    farm.lastObservedOutput(), tick);
        }
        BlockPos resolvedOutput = resolveOutput(level, farm, definition);
        if (!resolvedOutput.equals(farm.outputPos())) {
            farm = farm.withOutputPos(resolvedOutput);
        }
        if (!structurePresent(level, farm, definition)) {
            return farm.withObservation(FarmRecord.FarmStatus.INCOMPLETE,
                    farm.lastObservedOutput(), tick);
        }

        FarmRecord.FarmStatus powerStatus = powerStatus(level, farm, definition);
        IItemHandler output = handlerAt(level, farm.outputPos());
        if (output == null) {
            return farm.withObservation(output == null && powerStatus == FarmRecord.FarmStatus.POWERED
                    ? FarmRecord.FarmStatus.OUTPUT_BLOCKED : FarmRecord.FarmStatus.UNAVAILABLE,
                    farm.lastObservedOutput(), tick);
        }
        Map<ItemResource, Long> contents = outputContents(output);
        long previous = total(farm.lastObservedOutput());
        long now = total(contents);
        FarmRecord.FarmStatus status;
        if (powerStatus != FarmRecord.FarmStatus.POWERED) {
            status = powerStatus;
        } else if (isFull(output)) {
            status = FarmRecord.FarmStatus.OUTPUT_BLOCKED;
        } else if (now > previous) {
            status = FarmRecord.FarmStatus.OPERATIONAL;
        } else {
            status = FarmRecord.FarmStatus.POWERED;
        }
        return farm.withObservation(status, contents, tick);
    }

    private FarmRecord.FarmStatus powerStatus(
            ServerLevel level, FarmRecord farm, BuildingDefinition definition) {
        float outputSpeed = CreateKineticProbe.speedAt(level, farm.outputPos());
        if (!Float.isNaN(outputSpeed)) {
            return Math.abs(outputSpeed) >= MIN_ABS_SPEED
                    ? FarmRecord.FarmStatus.POWERED : FarmRecord.FarmStatus.WAITING_FOR_POWER;
        }
        if (definition.farmSpec().kineticOffsets().isEmpty()) {
            return FarmRecord.FarmStatus.POWERED;
        }
        boolean sawKinetic = false;
        for (BlockPos offset : definition.farmSpec().kineticOffsets()) {
            BlockPos pos = farm.origin().offset(rotatedOffset(definition, offset, farm.rotation()));
            float speed = CreateKineticProbe.speedAt(level, pos);
            if (!Float.isNaN(speed)) {
                sawKinetic = true;
                if (Math.abs(speed) >= MIN_ABS_SPEED) {
                    return FarmRecord.FarmStatus.WAITING_FOR_POWER;
                }
            }
        }
        return sawKinetic ? FarmRecord.FarmStatus.WAITING_FOR_POWER : FarmRecord.FarmStatus.UNAVAILABLE;
    }

    private boolean structurePresent(ServerLevel level, FarmRecord farm, BuildingDefinition definition) {
        boolean sawRequired = false;
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            String itemId = StructureBlueprint.itemIdFor(placement.blockState());
            ResourceLocation id = ResourceLocation.tryParse(itemId);
            if (id == null || !definition.farmSpec().requiredBlocks().contains(id)) {
                continue;
            }
            sawRequired = true;
            BlockPos pos = farm.origin().offset(rotatedOffset(definition,
                    new BlockPos(placement.x(), placement.y(), placement.z()), farm.rotation()));
            if (!level.isLoaded(pos) || !matches(level, pos, placement.blockState())) {
                return false;
            }
        }
        return sawRequired;
    }

    private static boolean matches(ServerLevel level, BlockPos pos, String state) {
        ResourceLocation id = ResourceLocation.tryParse(StructureBlueprint.itemIdFor(state));
        if (id == null) {
            return false;
        }
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).equals(id);
    }

    private static IItemHandler handlerAt(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        IItemHandler capability = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        if (capability != null) {
            return capability;
        }
        if (level.getBlockEntity(pos) instanceof Container container) {
            return new InvWrapper(container);
        }
        return null;
    }

    private static Map<ItemResource, Long> outputContents(IItemHandler handler) {
        Map<ItemResource, Long> result = new LinkedHashMap<>();
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            // A combined input/output handler (e.g. Create millstone) exposes input slots too.
            // Only slots that allow extraction are real farm output.
            ItemStack extractable = handler.extractItem(slot, stack.getCount(), true);
            if (!extractable.isEmpty()) {
                result.merge(ItemResource.fromStack(extractable), (long) extractable.getCount(), Math::addExact);
            }
        }
        return result;
    }

    private static BlockPos rotatedOffset(BuildingDefinition definition, BlockPos localOffset, int rotation) {
        return BlueprintRotation.rotateOffset(localOffset, definition.structure().size().getX(),
                definition.structure().size().getZ(), rotation);
    }

    private static BlockPos resolveOutput(ServerLevel level, FarmRecord farm, BuildingDefinition definition) {
        BlockPos expected = farm.origin().offset(rotatedOffset(definition,
                definition.farmSpec().outputOffset(), farm.rotation()));
        if (isMillstoneAt(level, expected)) {
            return expected;
        }
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            if (!StructureBlueprint.itemIdFor(placement.blockState()).equals("create:millstone")) {
                continue;
            }
            BlockPos candidate = farm.origin().offset(rotatedOffset(definition,
                    new BlockPos(placement.x(), placement.y(), placement.z()), farm.rotation()));
            if (isMillstoneAt(level, candidate)) {
                return candidate;
            }
        }
        return farm.outputPos();
    }

    private static boolean isMillstoneAt(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos)
                && BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock())
                        .toString().equals("create:millstone");
    }

    private static boolean isFull(IItemHandler handler) {
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (stack.isEmpty() || stack.getCount() < Math.min(stack.getMaxStackSize(), handler.getSlotLimit(slot))) {
                return false;
            }
        }
        return handler.getSlots() > 0;
    }

    private static long total(Map<ItemResource, Long> contents) {
        return contents.values().stream().mapToLong(Long::longValue).sum();
    }

    /**
     * Moves real items from the farm output inventory to the settlement construction container.
     * Returns a summary. If insertion fails after extraction, the extracted stack is returned to the
     * source, so no item is lost or duplicated.
     */
    public TransferResult collect(UUID farmId, int maxPerStack) throws SettlementDataException {
        FarmRecord farm = data.farm(farmId)
                .orElseThrow(() -> new SettlementDataException("unknown farm: " + farmId));
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        farm = observe(farm, tick);
        data.updateFarm(farm);
        ConstructionProject project = data.project(farmId).orElse(null);
        if (project == null) {
            throw new SettlementDataException("farm has no construction project/storage designation");
        }
        ServerLevel level = server.getLevel(farm.dimension());
        if (level == null || !level.isLoaded(farm.outputPos()) || !level.isLoaded(project.storagePos())) {
            throw new SettlementDataException("farm or destination inventory chunk is not loaded");
        }
        IItemHandler source = handlerAt(level, farm.outputPos());
        IItemHandler destination = handlerAt(level, project.storagePos());
        if (source == null || destination == null) {
            throw new SettlementDataException("farm output or destination inventory is unavailable");
        }
        int moved = 0;
        Map<ItemResource, Integer> movedByResource = new LinkedHashMap<>();
        int limit = Math.max(1, maxPerStack);
        for (int slot = 0; slot < source.getSlots(); slot++) {
            ItemStack stack = source.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            ItemStack offered = stack.copy();
            offered.setCount(Math.min(stack.getCount(), limit));
            ItemStack simulated = ItemHandlerHelper.insertItemStacked(destination, offered.copy(), true);
            int accepted = offered.getCount() - simulated.getCount();
            if (accepted <= 0) {
                continue;
            }
            ItemStack extracted = source.extractItem(slot, accepted, false);
            if (extracted.isEmpty()) {
                continue;
            }
            ItemStack leftover = ItemHandlerHelper.insertItemStacked(destination, extracted, false);
            int inserted = extracted.getCount() - leftover.getCount();
            if (inserted < extracted.getCount()) {
                ItemStack notInserted = extracted.copy();
                notInserted.setCount(extracted.getCount() - inserted);
                ItemHandlerHelper.insertItemStacked(source, notInserted, false);
            }
            if (inserted > 0) {
                moved += inserted;
                movedByResource.merge(ItemResource.fromStack(extracted), inserted, Integer::sum);
            }
        }
        if (moved > 0) {
            markInventoryChanged(level, farm.outputPos());
            markInventoryChanged(level, project.storagePos());
            data.updateFarm(farm.withObservation(
                    FarmRecord.FarmStatus.POWERED, outputContents(source), com.newfrontiers.core.simulation.SimulationClock.ticksThisSession()));
            LOGGER.info("Transferred {} item(s) from farm {} to {}", moved, farmId, project.storagePos());
        }
        return new TransferResult(farmId, moved, movedByResource);
    }

    /** Create's item capability mutates slots without marking the chunk for save; force persistence. */
    private static void markInventoryChanged(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof BlockEntity blockEntity) {
            blockEntity.setChanged();
        }
        level.getChunkAt(pos).setUnsaved(true);
    }

    public record TransferResult(UUID farmId, int moved, Map<ItemResource, Integer> byResource) {
    }
}
