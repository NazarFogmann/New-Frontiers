// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.economy.catalog.CatalogueEntry;
import com.newfrontiers.economy.catalog.CatalogueReport;
import com.newfrontiers.economy.catalog.CatalogueStatus;
import com.newfrontiers.economy.catalog.ItemCatalogue;
import com.newfrontiers.economy.catalog.ItemCatalogueService;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.9.1 GameTest: real registry coverage for minecraft/create/superbwarfare. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Generation29CatalogueGameTests {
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
        if (report.recipePricedCount() <= 0) {
            helper.fail("real vanilla recipe extraction produced no recipe-priced items");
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
}
