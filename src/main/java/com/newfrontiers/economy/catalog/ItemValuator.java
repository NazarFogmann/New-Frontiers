// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import com.newfrontiers.armory.SuperbWarfareGunBridge;
import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * Whitelist-only component valuation.
 *
 * <p>Reads only durability (damage/max damage), Superb Warfare gun state through the existing
 * {@link SuperbWarfareGunBridge} when active, and bounded enchantment levels. Container contents
 * ({@code container}, {@code bundle_contents}, {@code charged_projectiles}) are never included in
 * the base container value; callers value extracted contents separately to avoid double counting.
 * All arithmetic is integer, non-negative and overflow-safe.</p>
 */
public final class ItemValuator {
    public static final long MAX_DAMAGE_CAP = 1_000_000L;
    public static final int MAX_GUN_ROUNDS = 64;
    public static final int MAX_ENCHANTMENT_ENTRIES = 64;
    public static final int MAX_ENCHANTMENT_LEVEL = 10;
    public static final int MAX_TOTAL_ENCHANTMENT_LEVELS = 50;

    private ItemValuator() {
    }

    public static ItemValuation value(CatalogueEntry entry, ItemStack stack) {
        if (entry == null) {
            throw new IllegalArgumentException("catalogue entry is required");
        }
        List<String> notes = new ArrayList<>();
        boolean containerExcluded = hasExcludedContainer(stack);
        if (!entry.isTradeable()) {
            if (containerExcluded) {
                notes.add("container contents valued separately; not included");
            }
            notes.add("non-tradeable: " + entry.rationale());
            return new ItemValuation(entry.itemId(), CatalogueStatus.NON_TRADEABLE, 0L, 0L, 0L, 0L,
                    0L, containerExcluded, false, notes);
        }
        long base = entry.unitPrice();
        if (stack == null || stack.isEmpty() || stack.getItem() == null
                || !entry.itemId().equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) {
            notes.add("empty or mismatched stack; base price only");
            return new ItemValuation(entry.itemId(), CatalogueStatus.TRADEABLE, base, base, 0L, 0L,
                    0L, containerExcluded, false, notes);
        }
        ComponentPolicy policy = entry.componentPolicy();
        long durabilityAdjustment = durabilityAdjustment(policy, base, stack, notes);
        GunAdjustment gun = gunAdjustment(policy, base, stack, notes);
        long customAdjustment = enchantmentAdjustment(policy, base, stack, notes);
        if (containerExcluded) {
            notes.add("container contents valued separately; not included");
        }
        long adjusted = base;
        adjusted = safeAdd(adjusted, durabilityAdjustment, notes);
        adjusted = safeAdd(adjusted, gun.adjustment(), notes);
        adjusted = safeAdd(adjusted, customAdjustment, notes);
        adjusted = Math.max(0L, Math.min(CatalogueEntry.MAX_UNIT_PRICE, adjusted));
        if (adjusted < CatalogueEntry.MIN_TRADEABLE_PRICE) {
            adjusted = CatalogueEntry.MIN_TRADEABLE_PRICE;
        }
        return new ItemValuation(entry.itemId(), CatalogueStatus.TRADEABLE, base, adjusted,
                durabilityAdjustment, gun.adjustment(), customAdjustment, containerExcluded,
                gun.applied(), notes);
    }

    public static ItemValuation value(CatalogueEntry entry, ItemResource resource) {
        if (entry == null) {
            throw new IllegalArgumentException("catalogue entry is required");
        }
        if (resource == null) {
            throw new IllegalArgumentException("item resource is required");
        }
        boolean containerExcluded = hasExcludedContainer(resource);
        if (!entry.isTradeable()) {
            List<String> notes = new ArrayList<>();
            if (containerExcluded) {
                notes.add("container contents valued separately; not included");
            }
            notes.add("non-tradeable: " + entry.rationale());
            return new ItemValuation(entry.itemId(), CatalogueStatus.NON_TRADEABLE, 0L, 0L, 0L, 0L,
                    0L, containerExcluded, false, notes);
        }
        if (!BuiltInRegistries.ITEM.containsKey(resource.itemId())) {
            List<String> notes = new ArrayList<>();
            notes.add("item not registered; components ignored");
            return new ItemValuation(entry.itemId(), CatalogueStatus.TRADEABLE, entry.unitPrice(),
                    entry.unitPrice(), 0L, 0L, 0L, containerExcluded, false, notes);
        }
        Item item = BuiltInRegistries.ITEM.get(resource.itemId());
        if (item == null) {
            List<String> notes = new ArrayList<>();
            notes.add("item not registered; components ignored");
            return new ItemValuation(entry.itemId(), CatalogueStatus.TRADEABLE, entry.unitPrice(),
                    entry.unitPrice(), 0L, 0L, 0L, containerExcluded, false, notes);
        }
        ItemStack stack = new ItemStack(item);
        try {
            stack.applyComponents(resource.components());
        } catch (Throwable ignored) {
            List<String> notes = new ArrayList<>();
            notes.add("invalid component patch ignored");
            return new ItemValuation(entry.itemId(), CatalogueStatus.TRADEABLE, entry.unitPrice(),
                    entry.unitPrice(), 0L, 0L, 0L, containerExcluded, false, notes);
        }
        return value(entry, stack);
    }

    public static StackValuation stack(CatalogueEntry entry, ItemStack stack) {
        ItemValuation valuation = value(entry, stack);
        int count = stack == null ? 0 : Math.max(0, stack.getCount());
        return StackValuation.of(valuation, count);
    }

    private static long durabilityAdjustment(ComponentPolicy policy, long base, ItemStack stack,
            List<String> notes) {
        if (!policy.durabilityAdjusted() || base <= 0L) {
            return 0L;
        }
        Integer maxDamage = stack.get(DataComponents.MAX_DAMAGE);
        if (maxDamage == null || maxDamage <= 0) {
            Integer damageOnly = stack.get(DataComponents.DAMAGE);
            if (damageOnly != null && damageOnly > 0) {
                notes.add("damage component without valid max_damage ignored");
            }
            return 0L;
        }
        if (maxDamage > MAX_DAMAGE_CAP) {
            notes.add("out-of-bounds max_damage ignored");
            return 0L;
        }
        Integer rawDamage = stack.get(DataComponents.DAMAGE);
        long damage = rawDamage == null ? 0L : rawDamage;
        if (damage < 0L) {
            notes.add("negative damage ignored");
            damage = 0L;
        }
        if (damage > maxDamage) {
            damage = maxDamage;
        }
        if (damage == 0L) {
            return 0L;
        }
        long conditionPrice = base * ((long) maxDamage - damage) / maxDamage;
        long adjusted = Math.max(CatalogueEntry.MIN_TRADEABLE_PRICE, conditionPrice);
        adjusted = Math.min(adjusted, base);
        return adjusted - base;
    }

    private static GunAdjustment gunAdjustment(ComponentPolicy policy, long base, ItemStack stack,
            List<String> notes) {
        if (!policy.gunStatePriced() || base <= 0L || policy.maxGunPremiumPercent() <= 0) {
            return GunAdjustment.NONE;
        }
        try {
            if (SuperbWarfareGunBridge.status() != SuperbWarfareGunBridge.Status.ACTIVE) {
                return GunAdjustment.NONE;
            }
            ItemStack copy = stack.copy();
            Object data = SuperbWarfareGunBridge.data(copy);
            if (data == null) {
                return GunAdjustment.NONE;
            }
            int loaded = SuperbWarfareGunBridge.loadedAmmo(data);
            if (loaded <= 0) {
                return GunAdjustment.NONE;
            }
            int capped = Math.min(MAX_GUN_ROUNDS, loaded);
            long perRound = Math.max(1L, base / 20L);
            long maxPremium = base * policy.maxGunPremiumPercent() / 100L;
            long premium = Math.min(maxPremium, RecipeValuator.saturatingMultiply(capped, perRound));
            premium = Math.min(premium, CatalogueEntry.MAX_UNIT_PRICE);
            if (premium <= 0L) {
                return GunAdjustment.NONE;
            }
            return new GunAdjustment(premium, true);
        } catch (Throwable ignored) {
            notes.add("Superb Warfare gun bridge unavailable; custom_data ignored");
            return GunAdjustment.NONE;
        }
    }

    private static long enchantmentAdjustment(ComponentPolicy policy, long base, ItemStack stack,
            List<String> notes) {
        if (policy.maxEnchantmentPremiumPercent() <= 0 || base <= 0L) {
            return 0L;
        }
        try {
            ItemEnchantments enchantments = stack.get(DataComponents.ENCHANTMENTS);
            if (enchantments == null || enchantments.isEmpty()) {
                return 0L;
            }
            long totalLevels = 0L;
            int entries = 0;
            for (var enchantment : enchantments.entrySet()) {
                entries++;
                if (entries > MAX_ENCHANTMENT_ENTRIES) {
                    notes.add("excess enchantment entries ignored");
                    break;
                }
                int level = enchantment.getIntValue();
                if (level < 0) {
                    notes.add("negative enchantment level ignored");
                    level = 0;
                }
                int cappedLevel = Math.min(MAX_ENCHANTMENT_LEVEL, level);
                totalLevels = Math.min(MAX_TOTAL_ENCHANTMENT_LEVELS, totalLevels + cappedLevel);
            }
            long percent = Math.min(policy.maxEnchantmentPremiumPercent(), totalLevels);
            long premium = base * percent / 100L;
            return Math.min(CatalogueEntry.MAX_UNIT_PRICE, Math.max(0L, premium));
        } catch (Throwable ignored) {
            notes.add("enchantment component ignored");
            return 0L;
        }
    }

    private static long safeAdd(long value, long delta, List<String> notes) {
        if (delta == 0L) {
            return value;
        }
        if (delta > 0L) {
            long sum = RecipeValuator.saturatingAdd(value, delta);
            if (sum == Long.MAX_VALUE) {
                notes.add("valuation saturated");
            }
            return sum;
        }
        return Math.max(0L, value + delta);
    }

    private static boolean hasExcludedContainer(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return stack.get(DataComponents.CONTAINER) != null
                    || stack.get(DataComponents.BUNDLE_CONTENTS) != null
                    || stack.get(DataComponents.CHARGED_PROJECTILES) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasExcludedContainer(ItemResource resource) {
        try {
            var patch = resource.components();
            return patch.get(DataComponents.CONTAINER).isPresent()
                    || patch.get(DataComponents.BUNDLE_CONTENTS).isPresent()
                    || patch.get(DataComponents.CHARGED_PROJECTILES).isPresent();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private record GunAdjustment(long adjustment, boolean applied) {
        static final GunAdjustment NONE = new GunAdjustment(0L, false);
    }
}
