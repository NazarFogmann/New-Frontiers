// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;

/** Pure, condition-driven settlement growth and stage evaluation. */
public final class SettlementGrowth {
    private SettlementGrowth() {
    }

    public record Conditions(int foodStock, int residentialCapacity, int workplaceJobs, int completedBuildings,
            boolean hasMarket, boolean hasWorkshop, long treasury, boolean activeConflict, int transportLinks) {
        public Conditions {
            foodStock = Math.max(0, foodStock);
            residentialCapacity = Math.max(0, residentialCapacity);
            workplaceJobs = Math.max(0, workplaceJobs);
            completedBuildings = Math.max(0, completedBuildings);
            treasury = Math.max(0L, treasury);
            transportLinks = Math.max(0, transportLinks);
        }
    }

    public record Decision(SettlementStage nextStage, boolean stageChanged, boolean canGrowPopulation,
            String reason, String recovery) {
    }

    public static Decision evaluate(SettlementRecord settlement, Conditions c) {
        SettlementStage current = settlement.stage();
        SettlementStage next = current;
        String reason = "conditions do not yet justify a stage transition";
        String recovery = "continue housing, food, jobs and public/market development";
        if (!c.activeConflict()) {
            switch (current) {
                case CAMP -> {
                    if (settlement.population() >= 1 && c.completedBuildings() >= 1
                            && c.residentialCapacity() >= 1 && c.foodStock() >= Math.max(2, settlement.population())) {
                        next = SettlementStage.OUTPOST;
                        reason = "physical camp building, housing and food reserve established";
                    }
                }
                case OUTPOST -> {
                    if (settlement.population() >= 4 && c.completedBuildings() >= 2
                            && c.residentialCapacity() >= 4 && c.workplaceJobs() >= 2
                            && c.foodStock() >= settlement.population() * 2) {
                        next = SettlementStage.VILLAGE;
                        reason = "population, housing, jobs and food reserve support a village";
                    }
                }
                case VILLAGE -> {
                    if (settlement.population() >= 12 && c.completedBuildings() >= 4
                            && c.residentialCapacity() >= 12 && c.workplaceJobs() >= 8
                            && c.hasMarket() && c.foodStock() >= settlement.population() * 2
                            && c.treasury() >= 1000L) {
                        next = SettlementStage.TOWN;
                        reason = "market, population, employment, food and treasury support a town";
                    }
                }
                case TOWN -> {
                    if (settlement.population() >= 24 && c.completedBuildings() >= 6
                            && c.residentialCapacity() >= 24 && c.workplaceJobs() >= 16
                            && c.hasMarket() && c.hasWorkshop() && c.foodStock() >= settlement.population() * 2
                            && c.treasury() >= 2000L) {
                        next = SettlementStage.INDUSTRIAL_CENTER;
                        reason = "dense population, workshops, market and solvent treasury support an industrial centre";
                    }
                }
                case INDUSTRIAL_CENTER -> {
                    reason = "already at the highest defined stage";
                    recovery = "maintain food, housing, employment and treasury";
                }
            }
        } else {
            reason = "active diplomatic conflict pauses growth and stage advancement";
            recovery = "reach ceasefire/resolution and restore food/housing conditions";
        }
        boolean grows = !c.activeConflict()
                && c.foodStock() > Math.max(2, settlement.population() * 2)
                && c.residentialCapacity() > settlement.population()
                && c.workplaceJobs() > 0
                && c.treasury() >= 100L;
        if (!grows && reason.startsWith("conditions")) {
            if (c.foodStock() <= settlement.population() * 2) {
                reason = "food reserve is insufficient for population growth";
                recovery = "increase food production or acquire food through the market";
            } else if (c.residentialCapacity() <= settlement.population()) {
                reason = "no spare residential capacity";
                recovery = "construct an accessible residential building";
            } else if (c.workplaceJobs() <= 0) {
                reason = "no workplaces available for additional residents";
                recovery = "construct a workshop, market or civic building";
            } else {
                reason = "treasury reserve below growth threshold";
                recovery = "sell raw surplus or finished stock through the market";
            }
        }
        boolean changed = next != current;
        return new Decision(next, changed, grows, reason, recovery);
    }

    public static boolean isFoodItem(String itemId) {
        if (itemId == null) {
            return false;
        }
        return itemId.equals("minecraft:bread") || itemId.equals("minecraft:wheat")
                || itemId.equals("minecraft:potato") || itemId.equals("minecraft:carrot")
                || itemId.equals("minecraft:beef") || itemId.equals("minecraft:porkchop")
                || itemId.equals("minecraft:chicken") || itemId.equals("minecraft:mutton")
                || itemId.equals("minecraft:cod") || itemId.equals("minecraft:salmon")
                || itemId.equals("minecraft:apple");
    }
}
