// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic path-based classification fallback. Curated overrides always take precedence over
 * these heuristics; unknown namespaces/items fall back to {@link CatalogueCategory#OTHER}.
 */
final class CategoryClassifier {
    record NonTradeableRule(CatalogueCategory category, String reason) {
    }

    private static final Set<String> TECHNICAL_IDS = Set.of(
            "minecraft:air",
            "minecraft:command_block",
            "minecraft:chain_command_block",
            "minecraft:repeating_command_block",
            "minecraft:command_block_minecart",
            "minecraft:barrier",
            "minecraft:light",
            "minecraft:structure_block",
            "minecraft:structure_void",
            "minecraft:jigsaw",
            "minecraft:debug_stick",
            "minecraft:knowledge_book",
            "minecraft:bedrock",
            "minecraft:end_portal_frame",
            "minecraft:reinforced_deepslate",
            "minecraft:moving_piston");

    private static final Set<String> UNOBTAINABLE_IDS = Set.of(
            "minecraft:budding_amethyst",
            "minecraft:petrified_oak_slab");

    private static final Set<String> HIDDEN_SW_IDS = Set.of(
            "superbwarfare:vehicle_gun",
            "superbwarfare:empty_gun",
            "superbwarfare:potion_mortar_shell");

    private static final Set<String> FOOD_IDS = Set.of(
            "minecraft:bread", "minecraft:apple", "minecraft:golden_apple", "minecraft:enchanted_golden_apple",
            "minecraft:golden_carrot", "minecraft:beef", "minecraft:cooked_beef", "minecraft:porkchop",
            "minecraft:cooked_porkchop", "minecraft:chicken", "minecraft:cooked_chicken", "minecraft:mutton",
            "minecraft:cooked_mutton", "minecraft:rabbit", "minecraft:cooked_rabbit", "minecraft:cod",
            "minecraft:cooked_cod", "minecraft:salmon", "minecraft:cooked_salmon", "minecraft:tropical_fish",
            "minecraft:pufferfish", "minecraft:cookie", "minecraft:cake", "minecraft:pumpkin_pie",
            "minecraft:mushroom_stew", "minecraft:beetroot_soup", "minecraft:rabbit_stew", "minecraft:rotten_flesh",
            "minecraft:spider_eye", "minecraft:dried_kelp", "minecraft:melon_slice", "minecraft:glow_berries",
            "minecraft:sweet_berries", "minecraft:honey_bottle", "minecraft:milk_bucket", "minecraft:sugar");

    private static final Set<String> AGRICULTURE_IDS = Set.of(
            "minecraft:wheat", "minecraft:wheat_seeds", "minecraft:carrot", "minecraft:potato", "minecraft:baked_potato",
            "minecraft:poisonous_potato", "minecraft:beetroot", "minecraft:beetroot_seeds", "minecraft:sugar_cane",
            "minecraft:melon", "minecraft:pumpkin", "minecraft:melon_seeds", "minecraft:pumpkin_seeds",
            "minecraft:cocoa_beans", "minecraft:nether_wart", "minecraft:kelp", "minecraft:brown_mushroom",
            "minecraft:red_mushroom", "minecraft:bone_meal", "minecraft:bamboo", "minecraft:torchflower_seeds",
            "minecraft:pitcher_pod");

    private static final Set<String> RARE_IDS = Set.of(
            "minecraft:ancient_debris", "minecraft:netherite_scrap", "minecraft:nether_star", "minecraft:ender_pearl",
            "minecraft:ender_eye", "minecraft:blaze_rod", "minecraft:blaze_powder", "minecraft:ghast_tear",
            "minecraft:phantom_membrane", "minecraft:shulker_shell", "minecraft:heart_of_the_sea",
            "minecraft:nautilus_shell", "minecraft:totem_of_undying", "minecraft:elytra", "minecraft:echo_shard",
            "minecraft:dragon_breath", "minecraft:dragon_egg", "minecraft:heavy_core");

    private static final Set<String> RAW_IDS = Set.of(
            "minecraft:cobblestone", "minecraft:stone", "minecraft:gravel", "minecraft:sand", "minecraft:red_sand",
            "minecraft:dirt", "minecraft:coarse_dirt", "minecraft:clay", "minecraft:clay_ball", "minecraft:coal",
            "minecraft:charcoal", "minecraft:flint", "minecraft:stick", "minecraft:leather", "minecraft:string",
            "minecraft:feather", "minecraft:bone", "minecraft:gunpowder", "minecraft:glowstone_dust",
            "minecraft:redstone", "minecraft:paper", "minecraft:egg", "minecraft:snowball",
            "minecraft:slime_ball", "minecraft:magma_cream", "minecraft:fermented_spider_eye", "minecraft:glass_bottle");

    private static final Set<String> TOOL_IDS = Set.of(
            "minecraft:shears", "minecraft:flint_and_steel", "minecraft:fishing_rod", "minecraft:compass",
            "minecraft:clock", "minecraft:spyglass", "minecraft:lead", "minecraft:name_tag", "minecraft:saddle",
            "minecraft:brush", "minecraft:goat_horn", "minecraft:firework_rocket", "minecraft:bucket",
            "minecraft:water_bucket", "minecraft:lava_bucket", "minecraft:powder_snow_bucket", "minecraft:fish_bucket",
            "minecraft:axolotl_bucket", "minecraft:pufferfish_bucket", "minecraft:salmon_bucket", "minecraft:cod_bucket",
            "minecraft:tropical_fish_bucket", "minecraft:tadpole_bucket", "minecraft:book", "minecraft:writable_book",
            "minecraft:written_book", "minecraft:map", "minecraft:filled_map", "minecraft:ender_eye");

    private static final Set<String> MACHINERY_IDS = Set.of(
            "minecraft:piston", "minecraft:sticky_piston", "minecraft:observer", "minecraft:dispenser",
            "minecraft:dropper", "minecraft:hopper", "minecraft:brewing_stand", "minecraft:enchanting_table",
            "minecraft:anvil", "minecraft:grindstone", "minecraft:smithing_table", "minecraft:stonecutter",
            "minecraft:loom", "minecraft:cartography_table", "minecraft:fletching_table", "minecraft:composter",
            "minecraft:cauldron", "minecraft:beacon", "minecraft:conduit");

    private static final Set<String> INDUSTRIAL_IDS = Set.of(
            "minecraft:redstone_torch", "minecraft:redstone_lamp", "minecraft:repeater", "minecraft:comparator",
            "minecraft:lever", "minecraft:tripwire_hook", "minecraft:daylight_detector", "minecraft:target",
            "minecraft:rail", "minecraft:powered_rail", "minecraft:detector_rail", "minecraft:activator_rail",
            "minecraft:minecart", "minecraft:chest_minecart", "minecraft:furnace_minecart", "minecraft:hopper_minecart",
            "minecraft:tnt_minecart", "minecraft:redstone_block", "minecraft:note_block", "minecraft:jukebox",
            "minecraft:iron_door", "minecraft:iron_trapdoor", "minecraft:lightning_rod", "minecraft:bell",
            "minecraft:flower_pot", "minecraft:campfire", "minecraft:soul_campfire");

    private static final Set<String> CONSUMABLE_IDS = Set.of(
            "minecraft:potion", "minecraft:splash_potion", "minecraft:lingering_potion", "minecraft:experience_bottle",
            "minecraft:ender_eye", "minecraft:firework_star", "minecraft:ominous_bottle", "minecraft:enchanted_book");

    private CategoryClassifier() {
    }

    static NonTradeableRule nonTradeableRule(ResourceLocation id) {
        String path = id.getPath();
        if (path.endsWith("_spawn_egg")) {
            return new NonTradeableRule(CatalogueCategory.SPAWN_EGG,
                    "spawn egg is a creative-only mob spawn item");
        }
        if (TECHNICAL_IDS.contains(id.toString())
                || (id.getNamespace().equals("minecraft") && (path.startsWith("infested_")
                        || path.startsWith("command_block")))
                || HIDDEN_SW_IDS.contains(id.toString())) {
            String reason = HIDDEN_SW_IDS.contains(id.toString())
                    ? "hidden Superb Warfare technical item, not a tradeable commodity"
                    : "technical/command/creative-only item";
            return new NonTradeableRule(CatalogueCategory.TECHNICAL_NON_TRADEABLE, reason);
        }
        if (UNOBTAINABLE_IDS.contains(id.toString())) {
            return new NonTradeableRule(CatalogueCategory.SPECIAL_NON_TRADEABLE,
                    "unobtainable item without commands or creative mode");
        }
        return null;
    }

    static CatalogueCategory classify(ResourceLocation id) {
        NonTradeableRule rule = nonTradeableRule(id);
        if (rule != null) {
            return rule.category();
        }
        String namespace = id.getNamespace();
        String path = id.getPath();
        if ("create".equals(namespace)) {
            return classifyCreate(path);
        }
        if ("superbwarfare".equals(namespace)) {
            return classifySuperbWarfare(path);
        }
        if (!"minecraft".equals(namespace)) {
            return CatalogueCategory.OTHER;
        }
        return classifyMinecraft(id.toString(), path);
    }

    private static CatalogueCategory classifyCreate(String path) {
        if (path.startsWith("crushed_") || path.contains("crushed_raw")) {
            return CatalogueCategory.INDUSTRIAL_INTERMEDIATE;
        }
        if (path.endsWith("_ingot") || path.endsWith("_nugget") || path.endsWith("_ore")
                || path.startsWith("raw_")) {
            return CatalogueCategory.ORE_AND_INGOT;
        }
        if (path.endsWith("_planks") || path.endsWith("_log") || path.endsWith("_wood")) {
            return CatalogueCategory.TIMBER;
        }
        if (containsAny(path, "press", "mixer", "mill", "saw", "drill", "deployer", "funnel", "chute",
                "conveyor", "crusher", "fan", "pump", "motor", "engine", "boiler", "whistle", "bearing",
                "pulley", "gantry", "train", "track", "station", "seat", "contraption")) {
            return CatalogueCategory.MACHINERY;
        }
        return CatalogueCategory.CREATE_COMPONENT;
    }

    private static CatalogueCategory classifySuperbWarfare(String path) {
        if (containsAny(path, "ammo", "shell", "rocket", "grenade", "missile", "bullet", "mortar")) {
            return CatalogueCategory.AMMUNITION;
        }
        if (containsAny(path, "armor", "vest", "helmet", "plate")) {
            return CatalogueCategory.ARMOR;
        }
        if (containsAny(path, "attachment", "scope", "sight", "grip", "laser", "barrel", "magazine", "suppressor")) {
            return CatalogueCategory.ATTACHMENT;
        }
        if (containsAny(path, "gun", "rifle", "pistol", "sniper", "shotgun", "launcher", "rpg", "_ak", "_m4")) {
            return CatalogueCategory.WEAPON;
        }
        return CatalogueCategory.MILITARY;
    }

    private static CatalogueCategory classifyMinecraft(String fullId, String path) {
        if (FOOD_IDS.contains(fullId) || path.contains("cooked_") || path.endsWith("_stew")
                || path.endsWith("_soup") || path.endsWith("_pie")) {
            return CatalogueCategory.FOOD;
        }
        if (AGRICULTURE_IDS.contains(fullId) || path.endsWith("_seeds")) {
            return CatalogueCategory.AGRICULTURE;
        }
        if (path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_planks")
                || path.endsWith("_stem") || path.endsWith("_hyphae") || path.endsWith("_leaves")
                || path.endsWith("_sapling") || path.endsWith("_fence") || path.endsWith("_fence_gate")
                || path.endsWith("_door") || path.endsWith("_trapdoor") || path.endsWith("_sign")
                || path.endsWith("_hanging_sign") || path.endsWith("_boat") || path.endsWith("_chest_boat")) {
            return CatalogueCategory.TIMBER;
        }
        if (RARE_IDS.contains(fullId) || containsAny(path, "echo_shard", "nether_star", "ancient_debris")) {
            return CatalogueCategory.RARE_RESOURCE;
        }
        if (CONSUMABLE_IDS.contains(fullId) || path.contains("potion") || path.equals("minecraft:experience_bottle")) {
            return CatalogueCategory.CONSUMABLE;
        }
        if (path.endsWith("_helmet") || path.endsWith("_chestplate") || path.endsWith("_leggings")
                || path.endsWith("_boots") || fullId.equals("minecraft:shield") || fullId.equals("minecraft:turtle_helmet")) {
            return CatalogueCategory.ARMOR;
        }
        if (path.endsWith("_sword") || fullId.equals("minecraft:bow") || fullId.equals("minecraft:crossbow")
                || fullId.equals("minecraft:trident")) {
            return CatalogueCategory.WEAPON;
        }
        if (fullId.equals("minecraft:arrow") || fullId.equals("minecraft:spectral_arrow")
                || fullId.equals("minecraft:tipped_arrow") || fullId.equals("minecraft:firework_rocket")) {
            return CatalogueCategory.AMMUNITION;
        }
        if (TOOL_IDS.contains(fullId) || path.endsWith("_pickaxe") || path.endsWith("_axe")
                || path.endsWith("_shovel") || path.endsWith("_hoe") || path.endsWith("_bucket")
                || path.endsWith("_horse_armor") || path.endsWith("_wolf_armor")) {
            return CatalogueCategory.TOOL_EQUIPMENT;
        }
        if (containsAny(path, "diamond", "emerald", "gold", "lapis", "netherite", "amethyst", "quartz")) {
            return CatalogueCategory.PRECIOUS;
        }
        if (path.contains("_ore") || path.startsWith("raw_") || path.endsWith("_ingot") || path.endsWith("_nugget")
                || (path.endsWith("_block") && containsAny(path, "iron", "copper", "coal", "redstone"))
                || fullId.equals("minecraft:copper_ingot")) {
            return CatalogueCategory.ORE_AND_INGOT;
        }
        if (MACHINERY_IDS.contains(fullId)) {
            return CatalogueCategory.MACHINERY;
        }
        if (INDUSTRIAL_IDS.contains(fullId) || path.endsWith("_rail") || path.endsWith("_minecart")) {
            return CatalogueCategory.INDUSTRIAL_INTERMEDIATE;
        }
        if (RAW_IDS.contains(fullId)) {
            return CatalogueCategory.RAW_MATERIAL;
        }
        if (path.endsWith("_slab") || path.endsWith("_stairs") || path.endsWith("_wall")
                || path.endsWith("_glass") || path.endsWith("_glass_pane") || path.endsWith("_bricks")
                || path.endsWith("_brick") || path.endsWith("_block") || path.endsWith("_terracotta")
                || path.endsWith("_wool") || path.endsWith("_concrete") || path.endsWith("_carpet")
                || fullId.equals("minecraft:glass") || fullId.equals("minecraft:bricks")) {
            return CatalogueCategory.CONSTRUCTION;
        }
        if (fullId.startsWith("minecraft:music_disc_") || fullId.equals("minecraft:disc_fragment_5")) {
            return CatalogueCategory.CONSUMABLE;
        }
        return CatalogueCategory.OTHER;
    }

    private static boolean containsAny(String path, String... parts) {
        for (String part : parts) {
            if (path.contains(part)) {
                return true;
            }
        }
        return false;
    }
}
