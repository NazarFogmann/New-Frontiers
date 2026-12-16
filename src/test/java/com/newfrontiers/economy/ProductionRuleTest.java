// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class ProductionRuleTest {
    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");

    @Test
    void defaultRulesAreStableAndBoundToSettlement() {
        UUID settlement = UUID.randomUUID();
        List<ProductionRule> rules = ProductionRule.defaultsFor(settlement);
        assertEquals(2, rules.size());
        assertEquals("newfrontiers:grain_to_bread", rules.getFirst().id());
        assertEquals(200, rules.getFirst().intervalTicks());
        assertEquals(3L, rules.getFirst().inputs().get(WHEAT));
        assertEquals(1L, rules.getFirst().outputs().get(BREAD));
        assertEquals("newfrontiers:bread_consumption", rules.get(1).id());
        assertTrue(rules.get(1).outputs().isEmpty());
        assertTrue(rules.stream().allMatch(rule -> rule.settlementId().equals(settlement)));
    }

    @Test
    void ruleSerializationRoundTrips() throws Exception {
        ProductionRule rule = new ProductionRule(UUID.randomUUID(), "newfrontiers:test",
                Map.of(WHEAT, 2L), Map.of(BREAD, 1L), 100, true);
        ProductionRule loaded = ProductionRule.fromTag(rule.toTag());
        assertEquals(rule, loaded);

        CompoundTag disabled = rule.toTag();
        disabled.putBoolean("enabled", false);
        assertFalse(ProductionRule.fromTag(disabled).enabled());
    }

    @Test
    void invalidRulesAreRejected() {
        UUID settlement = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new ProductionRule(
                settlement, "x", Map.of(), Map.of(), 100, true));
        assertThrows(IllegalArgumentException.class, () -> new ProductionRule(
                settlement, "x", Map.of(WHEAT, 0L), Map.of(BREAD, 1L), 100, true));
        assertThrows(IllegalArgumentException.class, () -> new ProductionRule(
                settlement, "x", Map.of(WHEAT, 1L), Map.of(), 0, true));
        assertThrows(IllegalArgumentException.class, () -> new ProductionRule(
                settlement, "not valid!", Map.of(WHEAT, 1L), Map.of(), 100, true));
    }

    @Test
    void engineConsumesInputsAndProducesOutputs() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 5);
        ProductionRule rule = new ProductionRule(UUID.randomUUID(), "newfrontiers:mill",
                Map.of(WHEAT, 3L), Map.of(BREAD, 1L), 200, true);

        assertEquals(ProductionEngine.Result.APPLIED,
                ProductionEngine.apply(rule, ledger, UUID.randomUUID()));
        assertEquals(2, ledger.balance(WHEAT));
        assertEquals(1, ledger.balance(BREAD));
    }

    @Test
    void engineDoesNotMutateOnInsufficientInput() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 1);
        ProductionRule rule = new ProductionRule(UUID.randomUUID(), "newfrontiers:mill",
                Map.of(WHEAT, 3L), Map.of(BREAD, 1L), 200, true);

        assertEquals(ProductionEngine.Result.INSUFFICIENT_INPUT,
                ProductionEngine.apply(rule, ledger, UUID.randomUUID()));
        assertEquals(1, ledger.balance(WHEAT));
        assertEquals(0, ledger.balance(BREAD));
    }

    @Test
    void disabledRuleDoesNothing() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 5);
        ProductionRule rule = new ProductionRule(UUID.randomUUID(), "newfrontiers:mill",
                Map.of(WHEAT, 3L), Map.of(BREAD, 1L), 200, false);

        assertEquals(ProductionEngine.Result.DISABLED, ProductionEngine.apply(rule, ledger, UUID.randomUUID()));
        assertEquals(5, ledger.balance(WHEAT));
        assertEquals(0, ledger.balance(BREAD));
    }

    @Test
    void duplicateTransactionDoesNotDoubleProduce() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 5);
        UUID transaction = UUID.randomUUID();
        ProductionRule rule = new ProductionRule(UUID.randomUUID(), "newfrontiers:mill",
                Map.of(WHEAT, 3L), Map.of(BREAD, 1L), 200, true);

        assertEquals(ProductionEngine.Result.APPLIED, ProductionEngine.apply(rule, ledger, transaction));
        assertEquals(ProductionEngine.Result.DUPLICATE, ProductionEngine.apply(rule, ledger, transaction));
        assertEquals(2, ledger.balance(WHEAT));
        assertEquals(1, ledger.balance(BREAD));
    }

    @Test
    void consumptionCannotBecomeNegative() throws Exception {
        StockLedger ledger = new StockLedger();
        ProductionRule consumption = new ProductionRule(UUID.randomUUID(), "newfrontiers:consume",
                Map.of(BREAD, 1L), Map.of(), 400, true);
        assertEquals(ProductionEngine.Result.INSUFFICIENT_INPUT,
                ProductionEngine.apply(consumption, ledger, UUID.randomUUID()));
        assertEquals(0, ledger.balance(BREAD));

        ledger.add(BREAD, 1);
        assertEquals(ProductionEngine.Result.APPLIED,
                ProductionEngine.apply(consumption, ledger, UUID.randomUUID()));
        assertEquals(0, ledger.balance(BREAD));
    }

    @Test
    void economySerializationRoundTripsRulesAndLedger() throws Exception {
        UUID settlement = UUID.randomUUID();
        SettlementEconomy economy = new SettlementEconomy(
                settlement, new StockLedger(), ProductionRule.defaultsFor(settlement));
        economy.ledger().add(WHEAT, 9);
        economy.ledger().reserve(WHEAT, 2);

        SettlementEconomy loaded = SettlementEconomy.fromTag(economy.toTag(), settlement);
        assertEquals(9, loaded.ledger().balance(WHEAT));
        assertEquals(2, loaded.ledger().reserved(WHEAT));
        assertEquals(2, loaded.rules().size());
        assertEquals(economy.rules(), loaded.rules());
    }

    @Test
    void itemResourceIdentityIncludesComponentsAndSerialization() throws Exception {
        ItemResource plain = ItemResource.parse("minecraft:wheat");
        CompoundTag tag = plain.toTag();
        assertEquals(plain, ItemResource.fromTag(tag));
        assertFalse(plain.hasComponents());
        assertThrows(IllegalArgumentException.class, () -> ItemResource.parse("not a id!"));
    }
}
