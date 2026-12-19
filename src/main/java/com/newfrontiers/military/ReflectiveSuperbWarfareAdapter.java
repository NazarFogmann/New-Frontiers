// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.integration.IntegrationRegistry;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reflective Superb Warfare 0.8.9.2 adapter. No Superb Warfare type appears in its signatures, so
 * the class loads safely even when the mod is absent; {@link #available()} then returns false and
 * every operation degrades to empty.
 *
 * <p>Verified against the installed jar: auto-aim vehicles ({@code hpj_11}, {@code laser_tower},
 * {@code waveforce_tower}) extend {@code AutoAimableEntity} with public
 * {@code setActive/setOwnerUUID/getOwnerUUID/getMaxEnergy/setEnergy}; the owner is resolved through
 * {@code OwnableEntity.getOwner()} which looks up an online player by UUID; the tower AI engages
 * hostile entities in {@code baseTick} when there is no passenger, {@code Active} is true and the
 * energy pool is sufficient.</p>
 */
public final class ReflectiveSuperbWarfareAdapter implements SuperbWarfareAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ReflectiveSuperbWarfareAdapter.class);
    private static final List<String> TOWER_TYPES = List.of("hpj_11", "laser_tower", "waveforce_tower");
    private static final String SW_PACKAGE_PREFIX = "com.atsuishio.superbwarfare";
    private static final String VEHICLE_BASE = "com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity";
    private static final String MORTAR_CLASS = "com.atsuishio.superbwarfare.entity.vehicle.MortarEntity";
    private static final String MORTAR_SHELL_ITEM = "com.atsuishio.superbwarfare.item.projectile.MortarShellItem";
    private static final Set<String> SW_AMMUNITION_IDS = SuperbWarfareAdapter.VERIFIED_AMMUNITION_IDS;

    private final boolean available;

    public ReflectiveSuperbWarfareAdapter() {
        boolean loaded;
        try {
            loaded = IntegrationRegistry.isLoaded(IntegrationRegistry.SUPERB_WARFARE)
                    && Class.forName("com.atsuishio.superbwarfare.init.ModEntities") != null;
        } catch (Throwable e) {
            loaded = false;
        }
        this.available = loaded;
    }

    @Override
    public boolean available() {
        return available;
    }

    @Override
    public List<String> autoAimTowerTypes() {
        return TOWER_TYPES;
    }

    private Optional<EntityType<?>> entityType(String path) {
        try {
            return BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.fromNamespaceAndPath("superbwarfare", path));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<AssetSnapshot> spawnAutoAimTower(ServerLevel level, BlockPos pos, UUID ownerPlayerId,
            String preferredType) {
        if (!available || level == null || pos == null || ownerPlayerId == null) {
            return Optional.empty();
        }
        if (!level.isLoaded(pos)) {
            return Optional.empty();
        }
        List<String> candidates = preferredType == null || preferredType.isBlank()
                ? TOWER_TYPES : List.of(preferredType);
        for (String typeId : candidates) {
            Optional<EntityType<?>> type = entityType(typeId);
            if (type.isEmpty()) {
                continue;
            }
            try {
                Object created = create(type.get(), level);
                if (!(created instanceof Entity entity)) {
                    continue;
                }
                Method setActive = method(entity.getClass(), "setActive", boolean.class);
                Method setOwner = method(entity.getClass(), "setOwnerUUID", UUID.class);
                Method getMaxEnergy = method(entity.getClass(), "getMaxEnergy");
                Method setEnergy = method(entity.getClass(), "setEnergy", int.class);
                if (setActive == null || setOwner == null || getMaxEnergy == null || setEnergy == null) {
                    LOGGER.warn("Superb Warfare type {} lacks verified turret control methods; skipped", typeId);
                    continue;
                }
                entity.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);
                setOwner.invoke(entity, ownerPlayerId);
                setActive.invoke(entity, true);
                Object maxEnergy = getMaxEnergy.invoke(entity);
                int energy = maxEnergy instanceof Number number ? number.intValue() : 0;
                setEnergy.invoke(entity, energy);
                if (!level.addFreshEntity(entity)) {
                    LOGGER.warn("Superb Warfare turret {} was rejected by the level", typeId);
                    continue;
                }
                Optional<AssetSnapshot> snapshot = inspectEntity(entity);
                if (snapshot.isPresent()) {
                    LOGGER.info("Spawned Superb Warfare turret {} at {} owned by player {}",
                            snapshot.get().entityTypeId(), pos.toShortString(), ownerPlayerId);
                    return snapshot;
                }
            } catch (Throwable e) {
                LOGGER.warn("Could not spawn Superb Warfare turret {}: {}", typeId, e.getMessage());
            }
        }
        return Optional.empty();
    }

    private Object create(EntityType<?> type, Level level) throws Exception {
        Method create = method(type.getClass(), "create", Level.class);
        if (create == null) {
            create = method(EntityType.class, "create", Level.class);
        }
        if (create == null) {
            return null;
        }
        return create.invoke(type, level);
    }

    @Override
    public Optional<AssetSnapshot> inspect(ServerLevel level, UUID entityId) {
        if (!available || level == null || entityId == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !entity.isAlive()) {
                return Optional.empty();
            }
            return inspectEntity(entity);
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<AssetSnapshot> inspectEntity(Entity entity) {
        if (entity == null) {
            return Optional.empty();
        }
        try {
            String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            float health = readFloat(entity, "getHealth", 0.0f);
            float maxHealth = readFloat(entity, "getMaxHealth", 0.0f);
            Method hasEnergyMethod = method(entity.getClass(), "hasEnergyStorage");
            boolean energySupported = hasEnergyMethod == null
                    || Boolean.TRUE.equals(hasEnergyMethod.invoke(entity));
            // VehicleEntity.getEnergy/getMaxEnergy log warnings when no storage exists.
            int energy = energySupported ? readInt(entity, "getEnergy", 0) : 0;
            int maxEnergy = energySupported ? readInt(entity, "getMaxEnergy", 0) : 0;
            boolean active = Boolean.TRUE.equals(invokeOptional(entity, "getActive"));
            boolean wreck = Boolean.TRUE.equals(invokeOptional(entity, "isWreck"));
            boolean hasPassenger = entity.getFirstPassenger() != null;
            UUID ownerId = null;
            Object owner = invokeOptional(entity, "getOwnerUUID");
            if (owner instanceof UUID uuid) {
                ownerId = uuid;
            }
            String weaponSummary = summarizeWeapon(entity);
            int ammoCount = readInventoryCount(entity);
            return Optional.of(new AssetSnapshot(entity.getUUID(), typeId, entity.blockPosition(),
                    health, maxHealth, energy, maxEnergy, active, wreck, hasPassenger, ownerId,
                    weaponSummary, ammoCount));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    /** Reads the verified "Main" GunData summary without linking against Superb Warfare types. */
    private String summarizeWeapon(Entity entity) {
        try {
            Method getGunData = method(entity.getClass(), "getGunData", String.class);
            if (getGunData == null) {
                return "";
            }
            Object gunData = getGunData.invoke(entity, "Main");
            if (gunData == null) {
                return "";
            }
            Object damage = gunProp(gunData, "DAMAGE");
            Object ammoCost = gunProp(gunData, "AMMO_COST_PER_SHOOT");
            Object projectile = gunProp(gunData, "PROJECTILE");
            String projectileId = "";
            if (projectile != null) {
                Method itemId = method(projectile.getClass(), "getItemId");
                if (itemId != null) {
                    Object id = itemId.invoke(projectile);
                    projectileId = id == null ? "" : id.toString();
                }
            }
            return "damage=" + damage + " ammoCost=" + ammoCost + " projectile=" + projectileId;
        } catch (Throwable e) {
            return "";
        }
    }

    /** Observes the real vehicle container item count (ammunition and other carried items). */
    private int readInventoryCount(Entity entity) {
        try {
            Method sizeMethod = method(entity.getClass(), "getContainerSize");
            Method itemMethod = method(entity.getClass(), "getItem", int.class);
            if (sizeMethod == null || itemMethod == null) {
                return 0;
            }
            Object sizeValue = sizeMethod.invoke(entity);
            int size = sizeValue instanceof Number number ? Math.max(0, Math.min(256, number.intValue())) : 0;
            int total = 0;
            for (int slot = 0; slot < size; slot++) {
                Object stack = itemMethod.invoke(entity, slot);
                if (stack instanceof net.minecraft.world.item.ItemStack itemStack && !itemStack.isEmpty()) {
                    total += itemStack.getCount();
                }
            }
            return total;
        } catch (Throwable e) {
            return 0;
        }
    }

    private Object gunProp(Object gunData, String propName) {
        try {
            Class<?> gunPropClass = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
            Field propField = gunPropClass.getField(propName);
            Object prop = propField.get(null);
            Method get = gunData.getClass().getMethod("get", gunPropClass);
            return get.invoke(gunData, prop);
        } catch (Throwable e) {
            return null;
        }
    }

    @Override
    public Optional<VehicleSnapshot> inspectVehicle(ServerLevel level, UUID entityId) {
        if (!available || level == null || entityId == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved()) {
                return Optional.empty();
            }
            return inspectVehicleEntity(entity);
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<VehicleSnapshot> inspectVehicleEntity(Entity entity) {
        if (!available || entity == null || entity.isRemoved() || !isVehicleEntity(entity)) {
            return Optional.empty();
        }
        try {
            String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            boolean mortar = isMortar(entity);
            boolean hasEnergy = Boolean.TRUE.equals(invokeOptional(entity, "hasEnergyStorage"));
            float health = readFloat(entity, "getHealth", 0.0f);
            float maxHealth = readFloat(entity, "getMaxHealth", 0.0f);
            int energy = hasEnergy ? readInt(entity, "getEnergy", 0) : 0;
            int maxEnergy = hasEnergy ? readInt(entity, "getMaxEnergy", 0) : 0;
            boolean wreck = Boolean.TRUE.equals(invokeOptional(entity, "isWreck"));
            int seats = mortar ? 1 : Math.max(0, Math.min(64, readInt(entity, "getMaxPassengers", 0)));
            List<String> roles = seatRoles(entity, mortar, seats);
            int ammo = mortar ? mortarAmmoCount(entity) : readInventoryCount(entity);
            return Optional.of(new VehicleSnapshot(entity.getUUID(), typeId, entity.blockPosition(),
                    health, maxHealth, energy, maxEnergy, hasEnergy, wreck, mortar, seats,
                    roles, ammo));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<VehicleSnapshot> spawnVehicle(ServerLevel level, String vehicleTypeId, BlockPos pos) {
        if (!available || level == null || pos == null || vehicleTypeId == null
                || !vehicleTypeId.startsWith("superbwarfare:")) {
            return Optional.empty();
        }
        if (!level.isLoaded(pos)) {
            return Optional.empty();
        }
        try {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.parse(vehicleTypeId)).orElse(null);
            if (type == null) {
                return Optional.empty();
            }
            Object created = create(type, level);
            if (!(created instanceof Entity entity) || !isVehicleEntity(entity)) {
                return Optional.empty();
            }
            entity.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);
            if (!level.addFreshEntity(entity)) {
                return Optional.empty();
            }
            return inspectVehicleEntity(entity);
        } catch (Throwable e) {
            LOGGER.warn("Could not spawn Superb Warfare vehicle {}: {}", vehicleTypeId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public int replenishAmmo(ServerLevel level, UUID entityId, String ammoId, int requested) {
        if (!available || level == null || entityId == null || ammoId == null || requested <= 0) {
            return 0;
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)
                    || Boolean.TRUE.equals(invokeOptional(entity, "isWreck"))) {
                return 0;
            }
            ResourceLocation id = ResourceLocation.tryParse(ammoId);
            if (id == null || !"superbwarfare".equals(id.getNamespace())
                    || !SW_AMMUNITION_IDS.contains(id.toString())) {
                return 0;
            }
            Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
            if (item == null) {
                return 0;
            }
            boolean mortar = isMortar(entity);
            if (mortar && !isInstanceOf(item, MORTAR_SHELL_ITEM)) {
                return 0;
            }
            ItemStack probe = new ItemStack(item, 1);
            if (!mortar && !vehicleWeaponAcceptsAmmo(entity, probe)) {
                return 0;
            }
            int slots = Math.max(0, Math.min(256, readInt(entity, "getContainerSize", 0)));
            if (slots <= 0) {
                return 0;
            }
            Method getItem = method(entity.getClass(), "getItem", int.class);
            Method canPlace = method(entity.getClass(), "canPlaceItem", int.class, ItemStack.class);
            Object rawItems = invokeOptional(entity, "getItems");
            if (getItem == null || canPlace == null || !(rawItems instanceof NonNullList<?> items)) {
                return 0;
            }
            int itemMax = probe.getMaxStackSize();
            int entityMax = readInt(entity, "getMaxStackSize", itemMax);
            int slotLimit = Math.max(1, Math.min(entityMax <= 0 ? itemMax : entityMax, itemMax));
            int remaining = requested;
            int accepted = 0;
            int firstSlot = mortar ? 0 : 0;
            int lastSlot = mortar ? 1 : slots;
            for (int slot = firstSlot; slot < lastSlot && remaining > 0; slot++) {
                Object currentValue = getItem.invoke(entity, slot);
                ItemStack current = currentValue instanceof ItemStack stack ? stack : ItemStack.EMPTY;
                if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, probe)) {
                    continue;
                }
                int have = current.getCount();
                int add = Math.min(remaining, Math.max(0, slotLimit - have));
                if (add <= 0) {
                    continue;
                }
                // VehicleEntity.canPlaceItem adds the existing slot count to the passed stack
                // count, so validate with the increment only, then store the combined stack.
                ItemStack validationStack = current.isEmpty() ? new ItemStack(item, add)
                        : current.copyWithCount(add);
                Object allowed = canPlace.invoke(entity, slot, validationStack);
                if (!Boolean.TRUE.equals(allowed)) {
                    continue;
                }
                ItemStack candidate = current.isEmpty() ? validationStack
                        : current.copyWithCount(have + add);
                @SuppressWarnings("unchecked")
                NonNullList<ItemStack> mutable = (NonNullList<ItemStack>) items;
                mutable.set(slot, candidate);
                accepted += add;
                remaining -= add;
                if (mortar) {
                    // Mirror MortarEntity.interact: mutate the real slot without calling
                    // setChanged(), because setChanged() auto-fires non-intelligent mortars.
                    break;
                }
            }
            if (accepted > 0 && !mortar) {
                Method setChanged = method(entity.getClass(), "setChanged");
                if (setChanged != null) setChanged.invoke(entity);
            }
            return accepted;
        } catch (Throwable e) {
            LOGGER.warn("Could not replenish Superb Warfare ammo {}: {}", ammoId, e.getMessage());
            return 0;
        }
    }

    @Override
    public Optional<VehicleSnapshot> raiseCondition(ServerLevel level, UUID entityId, float targetHealth,
            int targetEnergy) {
        if (!available || level == null || entityId == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)
                    || Boolean.TRUE.equals(invokeOptional(entity, "isWreck"))) {
                return Optional.empty();
            }
            float currentHealth = readFloat(entity, "getHealth", 0.0f);
            if (currentHealth > 0.0f && targetHealth > currentHealth) {
                Method setHealth = method(entity.getClass(), "setHealth", float.class);
                if (setHealth != null) setHealth.invoke(entity, targetHealth);
            }
            if (Boolean.TRUE.equals(invokeOptional(entity, "hasEnergyStorage"))) {
                int currentEnergy = readInt(entity, "getEnergy", 0);
                if (targetEnergy > currentEnergy) {
                    Method setEnergy = method(entity.getClass(), "setEnergy", int.class);
                    if (setEnergy != null) setEnergy.invoke(entity, targetEnergy);
                }
            }
            return inspectVehicleEntity(entity);
        } catch (Throwable e) {
            LOGGER.warn("Could not adjust Superb Warfare vehicle condition: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<VehicleSnapshot> setCondition(ServerLevel level, UUID entityId, float health,
            int energy) {
        if (!available || level == null || entityId == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)
                    || Boolean.TRUE.equals(invokeOptional(entity, "isWreck"))) {
                return Optional.empty();
            }
            if (health > 0.0f) {
                Method setHealth = method(entity.getClass(), "setHealth", float.class);
                if (setHealth == null) return Optional.empty();
                setHealth.invoke(entity, health);
            }
            if (Boolean.TRUE.equals(invokeOptional(entity, "hasEnergyStorage"))) {
                Method setEnergy = method(entity.getClass(), "setEnergy", int.class);
                if (setEnergy == null) return Optional.empty();
                setEnergy.invoke(entity, Math.max(0, energy));
            }
            return inspectVehicleEntity(entity);
        } catch (Throwable e) {
            LOGGER.warn("Could not set diagnostic vehicle condition: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public FireResult fireMortar(ServerLevel level, UUID entityId, BlockPos target) {
        if (!available || level == null || entityId == null || target == null) {
            return new FireResult(false, false, "mortar integration unavailable or missing arguments");
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isMortar(entity)) {
                return new FireResult(true, false, "entity is not a loaded Superb Warfare mortar");
            }
            if (Boolean.TRUE.equals(invokeOptional(entity, "isWreck"))) {
                return new FireResult(true, false, "mortar is wrecked");
            }
            if (!level.isLoaded(entity.blockPosition())) {
                return new FireResult(true, false, "mortar chunk is not loaded");
            }
            Object items = invokeOptional(entity, "getItems");
            if (!(items instanceof NonNullList<?> stacks) || stacks.isEmpty()) {
                return new FireResult(true, false, "mortar container unavailable");
            }
            Object first = stacks.getFirst();
            if (!(first instanceof ItemStack shell) || shell.isEmpty()
                    || !isInstanceOf(shell.getItem(), MORTAR_SHELL_ITEM)) {
                return new FireResult(true, false, "no mortar shell loaded in native slot");
            }
            Class<?> mortarClass = Class.forName(MORTAR_CLASS);
            Field fireTimeField = mortarClass.getField("FIRE_TIME");
            Object accessor = fireTimeField.get(null);
            Object entityData = invokeOptional(entity, "getEntityData");
            if (entityData == null) {
                return new FireResult(true, false, "mortar entity data unavailable");
            }
            Method getData = method(entityData.getClass(), "get",
                    Class.forName("net.minecraft.network.syncher.EntityDataAccessor"));
            Object fireTime = getData == null ? null : getData.invoke(entityData, accessor);
            if (fireTime instanceof Number number && number.intValue() > 0) {
                return new FireResult(true, false, "mortar is already cycling a shot");
            }
            Method setTargetPos = method(entity.getClass(), "setTargetPos", BlockPos.class);
            Method resetTarget = method(entity.getClass(), "resetTarget", String.class);
            Method vehicleShoot = method(entity.getClass(), "vehicleShoot",
                    net.minecraft.world.entity.LivingEntity.class, String.class,
                    net.minecraft.world.phys.Vec3.class);
            if (setTargetPos == null || resetTarget == null || vehicleShoot == null) {
                return new FireResult(false, false, "verified mortar firing methods are unavailable");
            }
            setTargetPos.invoke(entity, target);
            resetTarget.invoke(entity, "Main");
            vehicleShoot.invoke(entity, null, "Main", target.getCenter());
            return new FireResult(true, true,
                    "native mortar cycle started for target " + target.toShortString());
        } catch (Throwable e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return new FireResult(false, false, "native mortar firing failed: " + cause.getClass().getSimpleName()
                    + ": " + cause.getMessage());
        }
    }

    @Override
    public int aiGunnerSeatIndex(ServerLevel level, UUID entityId) {
        if (!available || level == null || entityId == null) return -1;
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return -1;
            int turret = readInt(entity, "getTurretControllerIndex", -1);
            int passenger = readInt(entity, "getPassengerWeaponStationControllerIndex", -1);
            int seats = Math.max(0, Math.min(64, readInt(entity, "getMaxPassengers", 0)));
            for (int candidate : new int[] {passenger, turret}) {
                if (candidate > 0 && candidate < seats && seatHasWeapon(entity, candidate)) return candidate;
            }
            return -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    private boolean seatHasWeapon(Entity entity, int seatIndex) {
        try {
            Method getSeat = method(entity.getClass(), "getSeat", int.class);
            if (getSeat == null) return false;
            Object seat = getSeat.invoke(entity, seatIndex);
            if (seat == null) return false;
            Object weapons = invokeOptional(seat, "weapons");
            return weapons instanceof List<?> list && !list.isEmpty();
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public Optional<String> seatWeaponName(ServerLevel level, UUID entityId, int seatIndex) {
        if (!available || level == null || entityId == null) return Optional.empty();
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return Optional.empty();
            Method getSeat = method(entity.getClass(), "getSeat", int.class);
            if (getSeat == null) return Optional.empty();
            Object seat = getSeat.invoke(entity, seatIndex);
            Object weapons = seat == null ? null : invokeOptional(seat, "weapons");
            if (weapons instanceof List<?> list && !list.isEmpty() && list.getFirst() != null) {
                return Optional.of(list.getFirst().toString());
            }
            return Optional.empty();
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public boolean setAiGunnerTarget(ServerLevel level, UUID entityId, int seatIndex, String targetUuid) {
        if (!available || level == null || entityId == null) return false;
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return false;
            int turret = readInt(entity, "getTurretControllerIndex", -1);
            int passenger = readInt(entity, "getPassengerWeaponStationControllerIndex", -1);
            String value = targetUuid == null || targetUuid.isBlank() ? "undefined" : targetUuid;
            boolean applied = false;
            if (seatIndex == passenger) {
                Method set = method(entity.getClass(), "setAiPassengerWeaponTargetUUID", String.class);
                if (set != null) {
                    set.invoke(entity, value);
                    applied = true;
                }
            }
            if (seatIndex == turret && (seatIndex != passenger || !applied)) {
                Method set = method(entity.getClass(), "setAiTurretTargetUUID", String.class);
                if (set != null) {
                    set.invoke(entity, value);
                    applied = true;
                }
            }
            return applied;
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public Optional<net.minecraft.world.phys.Vec3> stationShootPos(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity gunner, String weaponName) {
        if (!available || level == null || entityId == null || weaponName == null) return Optional.empty();
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return Optional.empty();
            Method getShootPos = method(entity.getClass(), "getShootPos", String.class, float.class);
            if (getShootPos == null) return Optional.empty();
            Object value = getShootPos.invoke(entity, weaponName, 1.0F);
            return value instanceof net.minecraft.world.phys.Vec3 vec ? Optional.of(vec) : Optional.empty();
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<net.minecraft.world.phys.Vec3> stationShootVec(ServerLevel level, UUID entityId,
            String weaponName) {
        if (!available || level == null || entityId == null || weaponName == null) return Optional.empty();
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return Optional.empty();
            Method getShootVec = method(entity.getClass(), "getShootVec", String.class, float.class);
            if (getShootVec == null) return Optional.empty();
            Object value = getShootVec.invoke(entity, weaponName, 1.0F);
            return value instanceof net.minecraft.world.phys.Vec3 vec ? Optional.of(vec) : Optional.empty();
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Double> gunnerAimDot(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity gunner, net.minecraft.world.phys.Vec3 aimPoint) {
        if (!available || level == null || entityId == null || gunner == null || aimPoint == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return Optional.empty();
            Method getPos = method(entity.getClass(), "getShootPos",
                    net.minecraft.world.entity.Entity.class, float.class);
            Method getDir = method(entity.getClass(), "getShootDirectionForHud",
                    net.minecraft.world.entity.Entity.class, float.class);
            if (getPos == null || getDir == null) return Optional.empty();
            Object posObj = getPos.invoke(entity, gunner, 1.0F);
            Object dirObj = getDir.invoke(entity, gunner, 1.0F);
            if (!(posObj instanceof net.minecraft.world.phys.Vec3 pos)
                    || !(dirObj instanceof net.minecraft.world.phys.Vec3 dir)) return Optional.empty();
            net.minecraft.world.phys.Vec3 toTarget = aimPoint.subtract(pos);
            if (toTarget.lengthSqr() < 1.0E-8D) return Optional.of(1.0D);
            if (dir.lengthSqr() < 1.0E-8D) return Optional.of(-1.0D);
            return Optional.of(dir.normalize().dot(toTarget.normalize()));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public StationState stationState(ServerLevel level, UUID entityId, String weaponName) {
        if (!available || level == null || entityId == null || weaponName == null) return StationState.UNAVAILABLE;
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) return StationState.UNAVAILABLE;
            Method getGunData = method(entity.getClass(), "getGunData", String.class);
            if (getGunData == null) return StationState.UNAVAILABLE;
            Object gunData = getGunData.invoke(entity, weaponName);
            if (gunData == null) return StationState.UNAVAILABLE;
            Object supplier = invokeOptional(entity, "getAmmoSupplier");
            Entity ammoSupplier = supplier instanceof Entity e ? e : entity;
            Method canShoot = method(gunData.getClass(), "canShoot", Entity.class);
            boolean can = canShoot != null && Boolean.TRUE.equals(canShoot.invoke(gunData, ammoSupplier));
            Method reloading = method(gunData.getClass(), "reloading");
            boolean reload = reloading != null && Boolean.TRUE.equals(reloading.invoke(gunData));
            int loaded = com.newfrontiers.armory.SuperbWarfareGunBridge.loadedAmmo(gunData);
            int backup = com.newfrontiers.armory.SuperbWarfareGunBridge.backupAmmo(gunData, ammoSupplier);
            return new StationState(true, can, reload, loaded, backup, "weapon=" + weaponName);
        } catch (Throwable e) {
            return StationState.UNAVAILABLE;
        }
    }

    @Override
    public FireResult fireStation(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity shooter, String weaponName,
            net.minecraft.world.phys.Vec3 aimPoint) {
        if (!available || level == null || entityId == null || weaponName == null || aimPoint == null) {
            return new FireResult(false, false, "vehicle station firing unavailable or missing arguments");
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !isVehicleEntity(entity)) {
                return new FireResult(true, false, "vehicle entity is missing");
            }
            if (Boolean.TRUE.equals(invokeOptional(entity, "isWreck"))) {
                return new FireResult(true, false, "vehicle is wrecked");
            }
            if (!level.isLoaded(entity.blockPosition())) {
                return new FireResult(true, false, "vehicle chunk is not loaded");
            }
            Method shoot = method(entity.getClass(), "vehicleShoot",
                    net.minecraft.world.entity.LivingEntity.class, String.class,
                    net.minecraft.world.phys.Vec3.class);
            if (shoot == null) {
                return new FireResult(false, false, "verified vehicleShoot API is unavailable");
            }
            shoot.invoke(entity, shooter, weaponName, aimPoint);
            return new FireResult(true, true, "native vehicleShoot requested " + weaponName);
        } catch (Throwable e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return new FireResult(true, false,
                    "native vehicleShoot failed: " + cause.getClass().getSimpleName() + ": " + cause.getMessage());
        }
    }

    @Override
    public boolean isAmmunitionItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return "superbwarfare".equals(id.getNamespace()) && SW_AMMUNITION_IDS.contains(id.toString());
    }

    private static boolean isVehicleEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        return isInstanceOf(entity, VEHICLE_BASE);
    }

    private static boolean isMortar(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (isInstanceOf(entity, MORTAR_CLASS)) {
            return true;
        }
        for (Class<?> type = entity.getClass(); type != null; type = type.getSuperclass()) {
            if ("com.atsuishio.superbwarfare.entity.vehicle.MortarEntity".equals(type.getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInstanceOf(Object value, String className) {
        if (value == null) {
            return false;
        }
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            if (className.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }

    private int mortarAmmoCount(Entity entity) {
        try {
            Object raw = invokeOptional(entity, "getItems");
            if (raw instanceof NonNullList<?> stacks && !stacks.isEmpty()
                    && stacks.getFirst() instanceof ItemStack stack && !stack.isEmpty()) {
                return stack.getCount();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private List<String> seatRoles(Entity entity, boolean mortar, int seats) {
        if (seats <= 0) {
            return List.of();
        }
        if (mortar) {
            return List.of("GUNNER");
        }
        boolean fixed = isFixedEngine(entity);
        List<String> roles = new ArrayList<>();
        Method getSeat = method(entity.getClass(), "getSeat", int.class);
        for (int index = 0; index < seats; index++) {
            boolean armed = false;
            if (getSeat != null) {
                try {
                    Object seat = getSeat.invoke(entity, index);
                    if (seat != null) {
                        Object weapons = invokeOptional(seat, "weapons");
                        if (weapons instanceof List<?> list) {
                            armed = !list.isEmpty();
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (index == 0) {
                roles.add(armed ? (fixed ? "GUNNER" : "DRIVER_GUNNER") : (fixed ? "CREW" : "DRIVER"));
            } else {
                roles.add(armed ? "GUNNER" : "CREW");
            }
        }
        return List.copyOf(roles);
    }

    private boolean isFixedEngine(Entity entity) {
        try {
            Class<?> vehicleDataClass = Class.forName(
                    "com.atsuishio.superbwarfare.data.vehicle.VehicleData");
            Class<?> vehicleBase = Class.forName(VEHICLE_BASE);
            Method from = vehicleDataClass.getMethod("from", vehicleBase);
            Object vehicleData = from.invoke(null, entity);
            Object defaults = vehicleDataClass.getMethod("getDefault").invoke(vehicleData);
            Object engine = defaults.getClass().getMethod("getEngineType").invoke(defaults);
            if (engine == null) {
                return true;
            }
            String name = engine.toString();
            return name.equalsIgnoreCase("Fixed") || name.equalsIgnoreCase("None");
        } catch (Throwable e) {
            return false;
        }
    }

    private boolean vehicleWeaponAcceptsAmmo(Entity entity, ItemStack probe) {
        try {
            Object map = invokeOptional(entity, "getGunDataMap");
            if (map instanceof Map<?, ?> gunDataMap) {
                for (Object value : gunDataMap.values()) {
                    if (gunDataAccepts(value, probe)) {
                        return true;
                    }
                }
            }
            Method mainMethod = method(entity.getClass(), "getGunData", String.class);
            if (mainMethod != null) {
                return gunDataAccepts(mainMethod.invoke(entity, "Main"), probe);
            }
            return false;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean gunDataAccepts(Object gunData, ItemStack probe) {
        if (gunData == null) {
            return false;
        }
        try {
            Method selected = method(gunData.getClass(), "selectedAmmoConsumer");
            if (selected == null) {
                return false;
            }
            Object consumer = selected.invoke(gunData);
            if (consumer == null) {
                return false;
            }
            Method isAmmoItem = method(consumer.getClass(), "isAmmoItem", ItemStack.class);
            return isAmmoItem != null && Boolean.TRUE.equals(isAmmoItem.invoke(consumer, probe));
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public boolean isSuperbWarfareEntity(Entity entity) {
        return entity != null && entity.getClass().getName().startsWith(SW_PACKAGE_PREFIX);
    }

    private static float readFloat(Object target, String methodName, float fallback) {
        Object value = invokeOptional(target, methodName);
        return value instanceof Number number ? number.floatValue() : fallback;
    }

    private static int readInt(Object target, String methodName, int fallback) {
        Object value = invokeOptional(target, methodName);
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static Object invokeOptional(Object target, String methodName) {
        try {
            Method method = method(target.getClass(), methodName);
            return method == null ? null : method.invoke(target);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return null;
        }
        try {
            Method method = owner.getMethod(name, parameters);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
