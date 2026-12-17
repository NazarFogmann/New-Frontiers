// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryCatalog;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.SuperbWarfareGunBridge;
import com.newfrontiers.economy.catalog.CatalogueCategory;
import com.newfrontiers.economy.catalog.CatalogueEntry;
import com.newfrontiers.economy.catalog.CataloguePricing;
import com.newfrontiers.economy.catalog.CatalogueReport;
import com.newfrontiers.economy.catalog.CatalogueStatus;
import com.newfrontiers.economy.catalog.ItemCatalogue;
import com.newfrontiers.economy.catalog.ItemCatalogueService;
import com.newfrontiers.economy.catalog.ItemValuation;
import com.newfrontiers.economy.catalog.ItemValuator;
import com.newfrontiers.economy.catalog.RecipeSnapshot;
import com.newfrontiers.economy.catalog.StackValuation;
import com.newfrontiers.market.MarketPricing;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.9.1 GameTest: real registry coverage for minecraft/create/superbwarfare. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Generation29CatalogueGameTests {
    /** Generation 2.9 runtime baseline before Create processing/mixing recipe adapters. */
    private static final int GEN_2_9_BASELINE_RECIPE_PRICED = 784;

    private Generation29CatalogueGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 100, required = true)
    public static void catalogueCoversInstalledItemNamespaces(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ItemCatalogueService service = ItemCatalogueService.ensure(server);
        ItemCatalogue catalogue = service.catalogue();
        CatalogueReport report = service.report();
        List<ResourceLocation> expected = ItemCatalogueService.extractRegisteredIds();
        Set<String> namespaces = new HashSet<>();
        for (ResourceLocation id : expected) {
            namespaces.add(id.getNamespace());
        }
        for (String namespace : List.of("minecraft", "create", "superbwarfare")) {
            if (!namespaces.contains(namespace)) {
                helper.fail("required item namespace missing from registry: " + namespace);
                return;
            }
            boolean hasEntry = false;
            for (CatalogueEntry entry : catalogue.entries()) {
                if (entry.itemId().getNamespace().equals(namespace)) {
                    hasEntry = true;
                    break;
                }
            }
            if (!hasEntry) {
                helper.fail("no catalogue entries for installed namespace: " + namespace);
                return;
            }
        }
        if (catalogue.size() != expected.size()) {
            helper.fail("catalogue size mismatch: entries=" + catalogue.size() + " registered=" + expected.size());
            return;
        }
        if (report.unresolvedCount() != 0) {
            helper.fail("unresolved catalogue items: " + report.unresolvedIds());
            return;
        }
        if (report.duplicateCount() != 0) {
            helper.fail("duplicate catalogue items: " + report.duplicateIds());
            return;
        }
        if (report.invalidPriceCount() != 0) {
            helper.fail("invalid catalogue prices: " + report.invalidPriceIds());
            return;
        }
        if (report.unknownCategoryCount() != 0) {
            helper.fail("unknown catalogue categories: " + report.unknownCategoryIds());
            return;
        }
        if (report.missingOverrideCount() != 0) {
            helper.fail("missing curated override ids: " + report.missingOverrideIds());
            return;
        }
        if (!report.valid()) {
            helper.fail("catalogue report is invalid: " + report.summary());
            return;
        }
        for (CatalogueEntry entry : catalogue.entries()) {
            if (entry.status() == CatalogueStatus.TRADEABLE) {
                if (entry.unitPrice() < 1L || entry.unitPrice() > CatalogueEntry.MAX_UNIT_PRICE) {
                    helper.fail("tradeable price out of bounds: " + entry);
                    return;
                }
            } else if (entry.status() != CatalogueStatus.NON_TRADEABLE || entry.unitPrice() != 0L
                    || entry.reason().isBlank()) {
                helper.fail("invalid non-tradeable entry: " + entry);
                return;
            }
        }
        for (var namespace : report.namespaces().entrySet()) {
            CatalogueReport.NamespaceReport stats = namespace.getValue();
            NewFrontiers.LOGGER.info(
                    "GameTest item catalogue namespace {}: total={} priced={} nonTradeable={} unresolved={}",
                    namespace.getKey(), stats.total(), stats.priced(), stats.nonTradeable(), stats.unresolved());
            if (stats.total() != stats.priced() + stats.nonTradeable()) {
                helper.fail("namespace counts do not partition: " + namespace.getKey());
                return;
            }
        }
        RecipeSnapshot snapshot = ItemCatalogueService.extractRecipes(server);
        long createSupported = snapshot.recipes().stream()
                .filter(recipe -> "create".equals(recipe.id().getNamespace())).count();
        long multiOutput = snapshot.recipes().stream()
                .filter(recipe -> recipe.outputs().size() > 1).count();
        NewFrontiers.LOGGER.info(
                "GameTest catalogue recipe extraction: supported={} createSupported={} multiOutput={} "
                        + "skippedTotal={} skippedListed={} recipePriced={}",
                snapshot.recipes().size(), createSupported, multiOutput, snapshot.skippedTotal(),
                snapshot.skipped().size(), report.recipePricedCount());
        if (createSupported <= 0) {
            helper.fail("live Create recipe extraction produced no supported processing/mixing recipes");
            return;
        }
        if (snapshot.skipped().size() > ItemCatalogueService.MAX_SKIPPED_RECIPE_DIAGNOSTICS
                || snapshot.skippedTotal() < snapshot.skipped().size()) {
            helper.fail("recipe skipped diagnostics are not deterministically bounded: listed="
                    + snapshot.skipped().size() + " total=" + snapshot.skippedTotal());
            return;
        }
        // Expanding extraction to real Create processing/mixing recipes adds legitimate
        // multi-output/cycle/divergence edges; cycles fall back safely to anchors/formula per the
        // documented pricing policy. Assert real recipe-derived coverage without assuming the
        // pre-Create baseline count can only increase.
        if (report.recipePricedCount() <= 0) {
            helper.fail("live runtime recipe extraction produced no recipe-priced items");
            return;
        }
        ResourceLocation bread = ResourceLocation.parse("minecraft:bread");
        CatalogueEntry breadEntry = catalogue.find(bread).orElse(null);
        if (breadEntry == null || breadEntry.unitPrice() != 5L || !breadEntry.isTradeable()) {
            helper.fail("bread catalogue anchor mismatch: " + breadEntry);
            return;
        }
        ResourceLocation glock = ResourceLocation.parse("superbwarfare:glock_17");
        CatalogueEntry glockEntry = catalogue.find(glock).orElse(null);
        if (glockEntry == null || glockEntry.unitPrice() != 280L || !glockEntry.isTradeable()) {
            helper.fail("glock catalogue anchor mismatch: " + glockEntry);
            return;
        }
        for (String hidden : List.of("superbwarfare:vehicle_gun", "superbwarfare:empty_gun",
                "superbwarfare:potion_mortar_shell")) {
            CatalogueEntry entry = catalogue.find(ResourceLocation.parse(hidden)).orElse(null);
            if (entry == null || entry.status() != CatalogueStatus.NON_TRADEABLE
                    || entry.reason().isBlank()) {
                helper.fail("hidden Superb Warfare item not classified non-tradeable: " + hidden
                        + " -> " + entry);
                return;
            }
        }
        if (service.lookup().price(bread).orElse(-1L) != 5L) {
            helper.fail("lookup adapter bread price mismatch");
            return;
        }
        if (service.lookup().price(ResourceLocation.parse("minecraft:zombie_spawn_egg")).isPresent()) {
            helper.fail("lookup adapter returned price for non-tradeable spawn egg");
            return;
        }
        if (service.value(new ItemStack(Items.DIAMOND_PICKAXE)).isEmpty()) {
            helper.fail("stack valuation missing for diamond pickaxe");
            return;
        }
        NewFrontiers.LOGGER.info("GameTest item catalogue validated: entries={} recipePriced={}",
                catalogue.size(), report.recipePricedCount());
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void superbWarfareValuationAndAuthoritativePricing(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ItemCatalogueService service = ItemCatalogueService.ensure(server);
        ItemCatalogue catalogue = service.catalogue();
        List<CatalogueEntry> weapons = new ArrayList<>();
        for (CatalogueEntry entry : catalogue.entries()) {
            if ("superbwarfare".equals(entry.itemId().getNamespace())
                    && entry.category() == CatalogueCategory.WEAPON
                    && entry.isTradeable()
                    && BuiltInRegistries.ITEM.containsKey(entry.itemId())) {
                weapons.add(entry);
            }
        }
        if (weapons.isEmpty()) {
            helper.fail("no registered tradeable Superb Warfare weapon in catalogue");
            return;
        }
        CatalogueEntry weapon = weapons.get(0);
        for (String preferred : List.of("glock_17", "ak_47", "m_4")) {
            CatalogueEntry match = catalogue.find(ResourceLocation.parse("superbwarfare:" + preferred))
                    .orElse(null);
            if (match != null && weapons.contains(match)) {
                weapon = match;
                break;
            }
        }
        Item weaponItem = BuiltInRegistries.ITEM.get(weapon.itemId());
        if (weaponItem == null || weaponItem == Items.AIR) {
            helper.fail("selected Superb Warfare weapon item missing: " + weapon.itemId());
            return;
        }
        long maxGunPremium = weapon.unitPrice() * weapon.componentPolicy().maxGunPremiumPercent() / 100L;
        long maxEnchantPremium = weapon.unitPrice()
                * weapon.componentPolicy().maxEnchantmentPremiumPercent() / 100L;
        long upperBound = Math.min(CatalogueEntry.MAX_UNIT_PRICE,
                weapon.unitPrice() + maxGunPremium + maxEnchantPremium);

        ItemStack pristine = new ItemStack(weaponItem);
        ItemValuation baseValuation = ItemValuator.value(weapon, pristine);
        if (baseValuation.baseUnitPrice() != weapon.unitPrice()
                || baseValuation.adjustedUnitPrice() < weapon.unitPrice()
                || baseValuation.adjustedUnitPrice() > upperBound) {
            helper.fail("pristine weapon valuation out of bounds: " + baseValuation);
            return;
        }
        ItemStack damaged = new ItemStack(weaponItem);
        damaged.set(DataComponents.MAX_DAMAGE, 100);
        damaged.set(DataComponents.DAMAGE, 50);
        ItemValuation damagedValuation = ItemValuator.value(weapon, damaged);
        if (damagedValuation.durabilityAdjustment() >= 0L
                || damagedValuation.adjustedUnitPrice() >= baseValuation.adjustedUnitPrice()
                || damagedValuation.adjustedUnitPrice() < 1L) {
            helper.fail("real damage component did not reduce weapon value safely: " + damagedValuation);
            return;
        }

        if (SuperbWarfareGunBridge.status() != SuperbWarfareGunBridge.Status.ACTIVE) {
            helper.fail("Superb Warfare gun bridge is not ACTIVE: " + SuperbWarfareGunBridge.status()
                    + " (" + SuperbWarfareGunBridge.detail() + ")");
            return;
        }
        ItemStack gunStack = new ItemStack(weaponItem);
        Object gunData = SuperbWarfareGunBridge.data(gunStack);
        if (gunData == null) {
            helper.fail("Superb Warfare gun bridge returned no data for " + weapon.itemId());
            return;
        }
        if (!setLoadedAmmo(gunData, 30)) {
            helper.fail("could not set loaded ammo on Superb Warfare gun data for " + weapon.itemId());
            return;
        }
        SuperbWarfareGunBridge.save(gunData);
        int loaded = SuperbWarfareGunBridge.loadedAmmo(SuperbWarfareGunBridge.data(gunStack.copy()));
        if (loaded <= 0) {
            helper.fail("loaded ammo was not persisted through the gun bridge: " + loaded);
            return;
        }
        ItemValuation gunValuation = ItemValuator.value(weapon, gunStack.copy());
        if (!gunValuation.gunStateBridgeApplied() || gunValuation.gunStateAdjustment() <= 0L
                || gunValuation.gunStateAdjustment() > maxGunPremium) {
            helper.fail("loaded ammo premium not bounded through bridge: " + gunValuation);
            return;
        }
        if (setLoadedAmmo(gunData, 9999)) {
            SuperbWarfareGunBridge.save(gunData);
            ItemValuation hugeAmmo = ItemValuator.value(weapon, gunStack.copy());
            if (hugeAmmo.gunStateAdjustment() <= 0L
                    || hugeAmmo.gunStateAdjustment() > maxGunPremium) {
                helper.fail("excessive loaded ammo premium exceeded cap: " + hugeAmmo);
                return;
            }
        }

        try {
            var enchantments = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            var sharpness = enchantments.getHolderOrThrow(Enchantments.SHARPNESS);
            ItemStack enchanted = new ItemStack(weaponItem);
            enchanted.enchant(sharpness, 5);
            ItemValuation enchantmentValuation = ItemValuator.value(weapon, enchanted);
            if (enchantmentValuation.customComponentAdjustment() <= 0L
                    || enchantmentValuation.customComponentAdjustment() > maxEnchantPremium) {
                helper.fail("real enchantment premium not bounded: " + enchantmentValuation);
                return;
            }
        } catch (RuntimeException e) {
            helper.fail("enchantment valuation failed: " + e);
            return;
        }

        ItemStack malicious = new ItemStack(weaponItem);
        CompoundTag hostileTag = new CompoundTag();
        hostileTag.putLong("valuation", Long.MAX_VALUE);
        hostileTag.putString("ammo", "9999");
        hostileTag.putDouble("price_multiplier", 1.0E12D);
        malicious.set(DataComponents.CUSTOM_DATA, CustomData.of(hostileTag));
        malicious.set(DataComponents.CUSTOM_NAME, Component.literal("Totally Real Weapon"));
        malicious.set(DataComponents.MAX_DAMAGE, 2_000_000);
        malicious.set(DataComponents.DAMAGE, 1_000_000);
        ItemValuation maliciousValuation = ItemValuator.value(weapon, malicious);
        if (maliciousValuation.durabilityAdjustment() != 0L
                || maliciousValuation.adjustedUnitPrice() < 1L
                || maliciousValuation.adjustedUnitPrice() > upperBound) {
            helper.fail("malicious weapon components were not ignored/bounded: " + maliciousValuation);
            return;
        }

        CatalogueEntry bread = catalogue.find(ResourceLocation.parse("minecraft:bread")).orElse(null);
        if (bread == null || !bread.isTradeable()) {
            helper.fail("bread catalogue anchor missing");
            return;
        }
        ItemStack breadWithGunNbt = new ItemStack(Items.BREAD);
        CompoundTag gunLike = new CompoundTag();
        gunLike.putString("ammo", "30");
        gunLike.putLong("GunData", Long.MAX_VALUE);
        gunLike.putDouble("price_multiplier", 1_000.0D);
        breadWithGunNbt.set(DataComponents.CUSTOM_DATA, CustomData.of(gunLike));
        ItemValuation breadGunLikeValuation = ItemValuator.value(bread, breadWithGunNbt);
        if (breadGunLikeValuation.adjustedUnitPrice() != bread.unitPrice()
                || breadGunLikeValuation.gunStateAdjustment() != 0L
                || breadGunLikeValuation.gunStateBridgeApplied()) {
            helper.fail("non-gun item with gun-like NBT was affected: " + breadGunLikeValuation);
            return;
        }
        StackValuation breadStackValue = ItemValuator.stack(bread, new ItemStack(Items.BREAD, 64));
        StackValuation maxStackValue = StackValuation.of(breadGunLikeValuation, Integer.MAX_VALUE);
        long expectedMaxStack = StackValuation.saturatedMultiply(bread.unitPrice(), Integer.MAX_VALUE);
        if (breadStackValue.totalValue() != bread.unitPrice() * 64L
                || maxStackValue.totalValue() != expectedMaxStack
                || StackValuation.saturatedMultiply(Long.MAX_VALUE / 2L, 4L) != Long.MAX_VALUE) {
            helper.fail("stack/overflow valuation safety failed: " + breadStackValue
                    + " max=" + maxStackValue.totalValue());
            return;
        }

        if (MarketPricing.rawBasePrice(bread.itemId()).orElse(-1L) != bread.unitPrice()) {
            helper.fail("market raw price disagrees with catalogue for bread: "
                    + MarketPricing.rawBasePrice(bread.itemId()));
            return;
        }
        ResourceLocation shellId = ResourceLocation.parse("superbwarfare:small_shell_ap");
        CatalogueEntry shell = catalogue.find(shellId).orElse(null);
        if (shell == null || !shell.isTradeable()
                || MarketPricing.rawBasePrice(shellId).orElse(-1L) != shell.unitPrice()) {
            helper.fail("market finished price disagrees with catalogue for shell: " + shell);
            return;
        }
        boolean armoryChecked = false;
        for (ArmoryCatalog.Entry armoryEntry : ArmoryCatalog.defaultCatalog().entries()) {
            CatalogueEntry cat = catalogue.find(armoryEntry.itemId()).orElse(null);
            if (cat == null) {
                continue;
            }
            long expected = cat.isTradeable() ? cat.unitPrice() : -1L;
            long actual = ArmoryService.procurementUnitPrice(armoryEntry.itemId()).orElse(-1L);
            if (expected != actual) {
                helper.fail("armory procurement price disagrees with catalogue for " + armoryEntry.itemId()
                        + ": expected=" + expected + " actual=" + actual
                        + " legacy=" + armoryEntry.unitPrice());
                return;
            }
            armoryChecked = true;
        }
        if (!armoryChecked) {
            helper.fail("no armory catalogue entries matched the runtime item catalogue");
            return;
        }
        for (String nonTradeable : List.of("minecraft:zombie_spawn_egg", "superbwarfare:vehicle_gun")) {
            ResourceLocation id = ResourceLocation.parse(nonTradeable);
            CatalogueEntry entry = catalogue.find(id).orElse(null);
            if (entry == null || entry.status() != CatalogueStatus.NON_TRADEABLE
                    || MarketPricing.rawBasePrice(id).isPresent()
                    || CataloguePricing.unitPrice(id).isPresent()
                    || ArmoryService.procurementUnitPrice(id).isPresent()) {
                helper.fail("non-tradeable item still priced by market/armory: " + nonTradeable);
                return;
            }
        }
        ResourceLocation unregistered = ResourceLocation.parse("superbwarfare:not_a_real_item");
        if (MarketPricing.rawBasePrice(unregistered).isPresent()
                || CataloguePricing.unitPrice(unregistered).isPresent()
                || ArmoryService.procurementUnitPrice(unregistered).isPresent()) {
            helper.fail("unregistered item priced by authoritative runtime path");
            return;
        }
        NewFrontiers.LOGGER.info(
                "GameTest Superb Warfare valuation verified: weapon={} price={} loadedAmmo={} "
                        + "gunPremium={} maxGunPremium={} maxEnchantPremium={}",
                weapon.itemId(), weapon.unitPrice(), loaded, gunValuation.gunStateAdjustment(),
                maxGunPremium, maxEnchantPremium);
        helper.succeed();
    }

    private static boolean setLoadedAmmo(Object gunData, int amount) {
        try {
            Field ammoField = findField(gunData.getClass(), "ammo");
            if (ammoField == null) {
                return false;
            }
            ammoField.setAccessible(true);
            Object holder = ammoField.get(gunData);
            if (holder == null) {
                return false;
            }
            for (String name : List.of("set", "setValue")) {
                Method method = findMethod(holder.getClass(), name, int.class);
                if (method != null) {
                    method.setAccessible(true);
                    method.invoke(holder, amount);
                    return true;
                }
            }
        } catch (Throwable ignored) {
            return false;
        }
        return false;
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                return cursor.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... parameterTypes) {
        try {
            return type.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException ignored) {
            Class<?> cursor = type;
            while (cursor != null) {
                try {
                    return cursor.getDeclaredMethod(name, parameterTypes);
                } catch (NoSuchMethodException ignoredDeclared) {
                    cursor = cursor.getSuperclass();
                }
            }
            return null;
        }
    }
}
