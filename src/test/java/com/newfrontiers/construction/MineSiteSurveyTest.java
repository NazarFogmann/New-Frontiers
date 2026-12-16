// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MineSiteSurveyTest {
    private static MineSiteSurvey.BlockReader reader(Map<String, String> blocks, boolean unloaded) {
        return (x, y, z) -> {
            if (unloaded && x == 0 && z == 0) return null;
            return blocks.getOrDefault(x + "|" + y + "|" + z, "minecraft:stone");
        };
    }

    @Test
    void acceptsRealIronAndCoalOreOnlyForMatchingResource() {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("1|40|1", "minecraft:iron_ore");
        blocks.put("2|30|2", "minecraft:deepslate_coal_ore");
        MineSiteSurvey.BlockReader terrain = reader(blocks, false);
        MineSiteSurvey.Result iron = MineSiteSurvey.survey(terrain, 0, 3, 0, 3, 20, 50, "iron");
        assertTrue(iron.present(), iron.reason());
        assertEquals(1, iron.matchingBlocks());
        MineSiteSurvey.Result coal = MineSiteSurvey.survey(terrain, 0, 3, 0, 3, 20, 50, "coal");
        assertTrue(coal.present());
        assertEquals(1, coal.matchingBlocks());
        assertTrue(iron.targetBlocks().contains("minecraft:iron_ore"));
        assertFalse(iron.targetBlocks().contains("minecraft:coal_ore"));
    }

    @Test
    void rejectsMissingOreAndUnloadedSearchWithoutImaginaryDeposits() {
        Map<String, String> noOre = Map.of("1|40|1", "minecraft:stone");
        MineSiteSurvey.Result absent = MineSiteSurvey.survey(reader(noOre, false), 0, 3, 0, 3, 20, 50, "iron");
        assertFalse(absent.present());
        assertTrue(absent.reason().contains("lacks actual iron ore"));

        // Unloaded terrain is never treated as empty or as containing an imagined deposit.
        MineSiteSurvey.Result unloaded = MineSiteSurvey.survey(reader(noOre, true), 0, 3, 0, 3, 20, 50, "coal");
        assertFalse(unloaded.present());
        assertTrue(unloaded.unloadedColumns() > 0);
        assertTrue(unloaded.reason().contains("unloaded"));
    }

    @Test
    void rejectsUnknownResourceOrInvalidBounds() {
        MineSiteSurvey.Result unknown = MineSiteSurvey.survey(reader(Map.of(), false),
                0, 2, 0, 2, 20, 30, "diamond");
        assertFalse(unknown.present());
        assertTrue(unknown.reason().contains("invalid"));
        assertTrue(MineSiteSurvey.targetBlocks("iron").contains("minecraft:deepslate_iron_ore"));
        assertTrue(MineSiteSurvey.targetBlocks("coal").contains("minecraft:deepslate_coal_ore"));
    }
}
