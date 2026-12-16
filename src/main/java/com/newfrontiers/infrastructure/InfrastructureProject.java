// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.construction.ConstructionDataException;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Immutable persisted infrastructure project.
 *
 * <p>Site and storage positions may be null while the project is waiting for a site or a material
 * container. The pending-operation fields form the one-block transaction journal used by the
 * executor: an operation is persisted before material extraction and cleared after placement.</p>
 */
public record InfrastructureProject(
        UUID id,
        UUID settlementId,
        ResourceLocation definitionId,
        int definitionVersion,
        InfrastructureCategory category,
        ResourceKey<Level> dimension,
        BlockPos origin,
        BlockPos storagePos,
        InfrastructureProjectStatus status,
        int blockIndex,
        int placedBlocks,
        Map<ItemResource, Integer> requiredMaterials,
        Map<ItemResource, Integer> consumedMaterials,
        int requiredWorkers,
        int pendingIndex,
        ItemResource pendingResource,
        long createdTick,
        long updatedTick,
        long lastProcessedTick,
        String message,
        int priority) {

    public InfrastructureProject {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(definitionId, "definitionId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(status, "status");
        if (definitionVersion <= 0) {
            throw new IllegalArgumentException("definition version must be positive");
        }
        if (blockIndex < 0 || placedBlocks < 0 || placedBlocks > blockIndex) {
            throw new IllegalArgumentException("invalid infrastructure block progress");
        }
        requiredMaterials = copyMaterials(requiredMaterials);
        consumedMaterials = copyMaterials(consumedMaterials);
        for (Map.Entry<ItemResource, Integer> entry : consumedMaterials.entrySet()) {
            Integer required = requiredMaterials.get(entry.getKey());
            if (required == null || entry.getValue() > required) {
                throw new IllegalArgumentException("consumed material exceeds required material: "
                        + entry.getKey());
            }
        }
        if (requiredWorkers < 0 || requiredWorkers > InfrastructureDefinition.MAX_WORKERS) {
            throw new IllegalArgumentException("required workers outside supported range");
        }
        if (pendingIndex < -1) {
            throw new IllegalArgumentException("pending index must be -1 or non-negative");
        }
        if (pendingIndex >= 0) {
            if (pendingIndex != blockIndex) {
                throw new IllegalArgumentException("pending index must equal the current block index");
            }
            if (pendingResource == null) {
                throw new IllegalArgumentException("pending operation requires a resource");
            }
        } else if (pendingResource != null) {
            throw new IllegalArgumentException("pending resource requires a pending index");
        }
        if (createdTick < 0 || updatedTick < createdTick || lastProcessedTick < 0) {
            throw new IllegalArgumentException("invalid infrastructure ticks");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("infrastructure priority must not be negative");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("infrastructure message is too long");
        }
        if (message.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("infrastructure message must not contain control characters");
        }
        if (requiresOrigin(status) && origin == null) {
            throw new IllegalArgumentException("status " + status + " requires a selected site");
        }
    }

    private static Map<ItemResource, Integer> copyMaterials(Map<ItemResource, Integer> values) {
        Map<ItemResource, Integer> copy = new LinkedHashMap<>();
        if (values != null) {
            for (Map.Entry<ItemResource, Integer> entry : values.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) {
                    throw new IllegalArgumentException("invalid infrastructure material quantity");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    public static boolean requiresOrigin(InfrastructureProjectStatus status) {
        return status == InfrastructureProjectStatus.WAITING_FOR_CHUNK
                || status == InfrastructureProjectStatus.READY
                || status == InfrastructureProjectStatus.IN_PROGRESS
                || status == InfrastructureProjectStatus.VALIDATING_COMPLETION
                || status == InfrastructureProjectStatus.COMPLETED;
    }

    public InfrastructureProject withStatus(InfrastructureProjectStatus next, long tick, String newMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid infrastructure transition " + status + " -> " + next);
        }
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, storagePos, next, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, pendingIndex, pendingResource, createdTick, Math.max(tick, updatedTick),
                lastProcessedTick, newMessage, priority);
    }

    public InfrastructureProject withMessage(String newMessage, long tick) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, storagePos, status, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, pendingIndex, pendingResource, createdTick, Math.max(tick, updatedTick),
                lastProcessedTick, newMessage, priority);
    }

    public InfrastructureProject withSite(BlockPos newOrigin, BlockPos newStorage, long tick, String newMessage) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                newOrigin, newStorage, status, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, pendingIndex, pendingResource, createdTick, Math.max(tick, updatedTick),
                lastProcessedTick, newMessage, priority);
    }

    public InfrastructureProject withStorage(BlockPos newStorage, long tick, String newMessage) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, newStorage, status, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, pendingIndex, pendingResource, createdTick, Math.max(tick, updatedTick),
                lastProcessedTick, newMessage, priority);
    }

    public InfrastructureProject withProgress(int newIndex, int newPlaced,
            Map<ItemResource, Integer> newConsumed, long tick, String newMessage) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, storagePos, status, newIndex, newPlaced, requiredMaterials, newConsumed,
                requiredWorkers, -1, null, createdTick, Math.max(tick, updatedTick), lastProcessedTick,
                newMessage, priority);
    }

    public InfrastructureProject withPending(int index, ItemResource resource, long tick, String newMessage) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, storagePos, status, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, index, resource, createdTick, Math.max(tick, updatedTick), lastProcessedTick,
                newMessage, priority);
    }

    public InfrastructureProject withClearedPending(int newIndex, int newPlaced,
            Map<ItemResource, Integer> newConsumed, long tick, String newMessage) {
        return withProgress(newIndex, newPlaced, newConsumed, tick, newMessage);
    }

    public InfrastructureProject withLastProcessed(long tick) {
        return new InfrastructureProject(id, settlementId, definitionId, definitionVersion, category, dimension,
                origin, storagePos, status, blockIndex, placedBlocks, requiredMaterials, consumedMaterials,
                requiredWorkers, pendingIndex, pendingResource, createdTick, updatedTick, Math.max(0, tick),
                message, priority);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("definitionId", definitionId.toString());
        tag.putInt("definitionVersion", definitionVersion);
        tag.putString("category", category.name());
        tag.putString("dimension", dimension.location().toString());
        if (origin != null) {
            tag.putLong("origin", origin.asLong());
        }
        if (storagePos != null) {
            tag.putLong("storage", storagePos.asLong());
        }
        tag.putString("status", status.name());
        tag.putInt("blockIndex", blockIndex);
        tag.putInt("placedBlocks", placedBlocks);
        tag.put("required", ConstructionProject.materialsToTag(requiredMaterials));
        tag.put("consumed", ConstructionProject.materialsToTag(consumedMaterials));
        tag.putInt("requiredWorkers", requiredWorkers);
        tag.putInt("pendingIndex", pendingIndex);
        if (pendingResource != null) {
            tag.put("pendingResource", pendingResource.toTag());
        }
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("lastProcessedTick", lastProcessedTick);
        tag.putString("message", message);
        tag.putInt("priority", priority);
        return tag;
    }

    public static InfrastructureProject fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("infrastructure project tag is missing");
        }
        try {
            ResourceLocation definition = ResourceLocation.tryParse(tag.getString("definitionId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (definition == null || dimension == null) {
                throw new SettlementDataException("invalid infrastructure definition/dimension id");
            }
            BlockPos origin = tag.contains("origin", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("origin")) : null;
            BlockPos storage = tag.contains("storage", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("storage")) : null;
            ItemResource pendingResource = null;
            if (tag.contains("pendingResource", Tag.TAG_COMPOUND)) {
                try {
                    pendingResource = ItemResource.fromTag(tag.getCompound("pendingResource"));
                } catch (EconomyDataException e) {
                    throw new SettlementDataException("invalid pending infrastructure resource", e);
                }
            }
            return new InfrastructureProject(
                    tag.getUUID("id"),
                    tag.getUUID("settlementId"),
                    definition,
                    tag.getInt("definitionVersion"),
                    InfrastructureCategory.parse(tag.getString("category")),
                    ResourceKey.create(Registries.DIMENSION, dimension),
                    origin,
                    storage,
                    InfrastructureProjectStatus.parse(tag.getString("status")),
                    tag.getInt("blockIndex"),
                    tag.getInt("placedBlocks"),
                    ConstructionProject.materialsFromTag(tag.getList("required", Tag.TAG_COMPOUND)),
                    ConstructionProject.materialsFromTag(tag.getList("consumed", Tag.TAG_COMPOUND)),
                    tag.getInt("requiredWorkers"),
                    tag.getInt("pendingIndex"),
                    pendingResource,
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getLong("lastProcessedTick"),
                    tag.getString("message"),
                    tag.getInt("priority"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (ConstructionDataException e) {
            throw new SettlementDataException("malformed infrastructure materials: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed infrastructure project: " + e.getMessage(), e);
        }
    }
}
