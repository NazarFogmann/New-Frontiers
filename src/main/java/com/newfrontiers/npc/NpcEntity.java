package com.newfrontiers.npc;

import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.Level;

/**
 * Minimal physical representation of a persistent NPC.
 *
 * <p>The NPC UUID is stored in the entity's saved data. Entity UUID and NPC UUID are different
 * concepts: the entity UUID may change if the entity is replaced, while the NPC UUID is permanent.
 * The entity is intentionally passive in Phase 2; no pathfinding or combat goals are registered.</p>
 */
public class NpcEntity extends PathfinderMob {
    private static final String TAG_NPC_ID = "NpcId";

    @Nullable
    private UUID npcId;

    public NpcEntity(EntityType<? extends NpcEntity> type, Level level) {
        super(type, level);
    }

    public Optional<UUID> npcId() {
        return Optional.ofNullable(npcId);
    }

    @Nullable
    public UUID getNpcId() {
        return npcId;
    }

    public void setNpcId(@Nullable UUID npcId) {
        this.npcId = npcId;
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (npcId != null) {
            tag.putUUID(TAG_NPC_ID, npcId);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        npcId = tag.contains(TAG_NPC_ID, Tag.TAG_INT_ARRAY) ? tag.getUUID(TAG_NPC_ID) : null;
    }

    @Override
    protected void registerGoals() {
        // Phase 2 representation is intentionally passive.
    }
}
