// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inspectable, auditable railway construction cost model.
 *
 * <p>All quantities are expressed in real New Frontiers {@link ItemResource} identities. A rule has
 * a unit size and integer quantities per unit; linear categories are charged per {@code unitSize}
 * blocks, structures per structure. The model never invents resources: funding must find every
 * required resource in the settlement's real production outputs or current stock.</p>
 *
 * <p><strong>Short bridge policy:</strong> a bridge shorter than {@link #SHORT_BRIDGE_LIMIT} blocks
 * has zero abstract standard cost. This is implemented explicitly by {@link #bridgeCost(int)}, not
 * as a side effect. Longer bridges use the configured bridge rule for their full length.</p>
 */
public final class RailwayCostModel {
    public static final int SHORT_BRIDGE_LIMIT = 100;
    public static final int VERSION = 1;

    private final Map<RailwayCostCategory, Rule> rules;

    public RailwayCostModel(Map<RailwayCostCategory, Rule> rules) {
        if (rules == null || rules.isEmpty()) {
            throw new IllegalArgumentException("a cost model needs at least one rule");
        }
        Map<RailwayCostCategory, Rule> copy = new LinkedHashMap<>();
        for (Map.Entry<RailwayCostCategory, Rule> entry : rules.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("invalid railway cost rule");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        this.rules = Map.copyOf(copy);
    }

    public static RailwayCostModel defaults() {
        ItemResource iron = ItemResource.parse("minecraft:iron_ingot");
        ItemResource andesite = ItemResource.parse("minecraft:andesite");
        ItemResource stone = ItemResource.parse("minecraft:stone");
        ItemResource stoneBricks = ItemResource.parse("minecraft:stone_bricks");
        ItemResource planks = ItemResource.parse("minecraft:oak_planks");
        ItemResource redstone = ItemResource.parse("minecraft:redstone");
        ItemResource copper = ItemResource.parse("minecraft:copper_ingot");

        Map<RailwayCostCategory, Rule> rules = new LinkedHashMap<>();
        rules.put(RailwayCostCategory.TRACK, new Rule(16, Map.of(iron, 1L, andesite, 2L)));
        rules.put(RailwayCostCategory.BRIDGE, new Rule(8,
                Map.of(iron, 2L, stoneBricks, 3L, planks, 2L)));
        rules.put(RailwayCostCategory.TUNNEL, new Rule(8,
                Map.of(iron, 2L, stone, 4L)));
        rules.put(RailwayCostCategory.STATION, new Rule(1,
                Map.of(iron, 8L, stoneBricks, 16L, planks, 8L)));
        rules.put(RailwayCostCategory.JUNCTION, new Rule(1, Map.of(iron, 4L, andesite, 4L)));
        rules.put(RailwayCostCategory.LOCOMOTIVE, new Rule(1,
                Map.of(iron, 12L, andesite, 8L, redstone, 4L, copper, 4L)));
        rules.put(RailwayCostCategory.WAGON, new Rule(1,
                Map.of(iron, 6L, planks, 8L, andesite, 4L)));
        return new RailwayCostModel(rules);
    }

    public Map<RailwayCostCategory, Rule> rules() {
        return rules;
    }

    public Rule rule(RailwayCostCategory category) {
        return rules.get(category);
    }

    /** Cost of {@code length} blocks of a linear category, scaled by its unit size. */
    public Map<ItemResource, Long> linearCost(RailwayCostCategory category, int length) {
        if (length <= 0) {
            return Map.of();
        }
        Rule rule = rules.get(category);
        if (rule == null) {
            throw new IllegalArgumentException("missing railway cost rule: " + category);
        }
        return rule.cost(length);
    }

    /**
     * Explicit short-bridge policy. A bridge shorter than 100 blocks normally costs zero. The
     * non-zero threshold is inclusive at exactly 100 blocks.
     */
    public Map<ItemResource, Long> bridgeCost(int bridgeLength) {
        if (bridgeLength <= 0) {
            return Map.of();
        }
        if (bridgeLength < SHORT_BRIDGE_LIMIT) {
            return Map.of();
        }
        return linearCost(RailwayCostCategory.BRIDGE, bridgeLength);
    }

    /** Full route cost. Track length excludes bridge and tunnel spans. */
    public Map<ItemResource, Long> routeCost(int length, int bridgeLength, int tunnelLength,
            int stations, int junctions) {
        Map<ItemResource, Long> result = new LinkedHashMap<>();
        int trackLength = Math.max(0, length - Math.max(0, bridgeLength) - Math.max(0, tunnelLength));
        add(result, linearCost(RailwayCostCategory.TRACK, trackLength));
        add(result, bridgeCost(bridgeLength));
        add(result, linearCost(RailwayCostCategory.TUNNEL, tunnelLength));
        if (stations > 0) {
            add(result, scaled(RailwayCostCategory.STATION, stations));
        }
        if (junctions > 0) {
            add(result, scaled(RailwayCostCategory.JUNCTION, junctions));
        }
        return Map.copyOf(result);
    }

    public Map<ItemResource, Long> structureCost(RailwayCostCategory category, int count) {
        return count <= 0 ? Map.of() : scaled(category, count);
    }

    private Map<ItemResource, Long> scaled(RailwayCostCategory category, int count) {
        Rule rule = rules.get(category);
        if (rule == null) {
            throw new IllegalArgumentException("missing railway cost rule: " + category);
        }
        return rule.cost(count);
    }

    private static void add(Map<ItemResource, Long> target, Map<ItemResource, Long> values) {
        for (Map.Entry<ItemResource, Long> entry : values.entrySet()) {
            target.merge(entry.getKey(), entry.getValue(), Math::addExact);
        }
    }

    /**
     * Checks that every required resource has a real provenance. Returns a report listing missing
     * resources and the source of each satisfied resource.
     */
    public Provenance provenance(Map<ItemResource, Long> cost, Set<ItemResource> producible,
            Map<ItemResource, String> stockSource) {
        Set<ItemResource> available = producible == null ? Set.of() : Set.copyOf(producible);
        Map<ItemResource, String> stock = stockSource == null ? Map.of() : Map.copyOf(stockSource);
        Map<ItemResource, String> sources = new LinkedHashMap<>();
        List<ItemResource> missing = new ArrayList<>();
        for (ItemResource resource : cost.keySet()) {
            if (available.contains(resource)) {
                sources.put(resource, "production");
            } else if (stock.containsKey(resource)) {
                sources.put(resource, stock.get(resource));
            } else {
                missing.add(resource);
            }
        }
        return new Provenance(Map.copyOf(sources), List.copyOf(missing));
    }

    /** One cost rule. */
    public record Rule(int unitSize, Map<ItemResource, Long> perUnit) {
        public Rule {
            if (unitSize <= 0) {
                throw new IllegalArgumentException("railway cost unit size must be positive");
            }
            Map<ItemResource, Long> copy = new LinkedHashMap<>();
            if (perUnit != null) {
                for (Map.Entry<ItemResource, Long> entry : perUnit.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                        throw new IllegalArgumentException("invalid railway unit cost");
                    }
                    copy.put(entry.getKey(), entry.getValue());
                }
            }
            if (copy.isEmpty()) {
                throw new IllegalArgumentException("railway cost rule needs at least one resource");
            }
            perUnit = Map.copyOf(copy);
        }

        public Map<ItemResource, Long> cost(int amount) {
            if (amount <= 0) {
                return Map.of();
            }
            long units = (amount + (long) unitSize - 1L) / unitSize;
            Map<ItemResource, Long> result = new LinkedHashMap<>();
            for (Map.Entry<ItemResource, Long> entry : perUnit.entrySet()) {
                result.put(entry.getKey(), Math.multiplyExact(entry.getValue(), units));
            }
            return Map.copyOf(result);
        }
    }

    /** Resource provenance result. */
    public record Provenance(Map<ItemResource, String> sources, List<ItemResource> missing) {
        public Provenance {
            sources = sources == null ? Map.of() : Map.copyOf(sources);
            missing = missing == null ? List.of() : List.copyOf(missing);
        }

        public boolean satisfied() {
            return missing.isEmpty();
        }

        public Set<ItemResource> required() {
            Set<ItemResource> required = new LinkedHashSet<>(sources.keySet());
            required.addAll(missing);
            return Set.copyOf(required);
        }
    }
}
