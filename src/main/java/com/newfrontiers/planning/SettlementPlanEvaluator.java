// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import java.util.List;
import java.util.Objects;

/**
 * Authoritative evaluator for a proposed settlement plan.
 *
 * <p>This component is the sole final authority for deciding whether a CityBlueprint
 * produced by CityPlanner may be committed. It does not generate or repair plans.
 */
public final class SettlementPlanEvaluator {

    public enum Status { ACCEPTED, REJECTED, INDETERMINATE }

    public enum Reason {
        INSUFFICIENT_MAIN_PLOTS,
        INSUFFICIENT_PRODUCTION_PLOTS,
        BARN_FOOTPRINT_INVALID,
        FOOTPRINT_COLLISION,
        TERRAIN_UNSUITABLE,
        ACCESS_INVALID,
        TERRAIN_DATA_INCOMPLETE,
        SEARCH_BUDGET_EXHAUSTED,
        PLANNER_FAILURE,
        INVALID_INPUT,
        FULL_CAPACITY_OK
    }

    public record Result(Status status, Reason reason, String message,
                         int achievedMain, int requiredMain,
                         int achievedProduction, int requiredProduction) {
        public boolean accepted() { return status == Status.ACCEPTED; }
    }

    private final PlannerConfig config;

    public SettlementPlanEvaluator(PlannerConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public Result evaluate(CityPlanner.Outcome outcome) {
        if (outcome == null || outcome.blueprint() == null) {
            return new Result(Status.REJECTED, Reason.INVALID_INPUT,
                    "planner outcome or blueprint is null", 0, config.mainBuildingPlots, 0, config.productionPlots);
        }
        CityBlueprint bp = outcome.blueprint();
        int am = bp.capacity().achievedMain();
        int ap = bp.capacity().achievedProduction();
        int rm = config.mainBuildingPlots;
        int rp = config.productionPlots;

        if (!outcome.feasible()) {
            // Distinguish search exhaustion / incomplete data from true infeasibility.
            String diag = String.join("; ", outcome.diagnostics());
            if (diag.contains("SEARCH_EXHAUSTED") || diag.contains("search budget")) {
                return new Result(Status.INDETERMINATE, Reason.SEARCH_BUDGET_EXHAUSTED,
                        "planner search budget exhausted before feasibility could be established: " + diag,
                        am, rm, ap, rp);
            }
            if (diag.contains("INSUFFICIENT_TERRAIN_DATA") || diag.contains("terrain data")) {
                return new Result(Status.INDETERMINATE, Reason.TERRAIN_DATA_INCOMPLETE,
                        "terrain data incomplete: " + diag, am, rm, ap, rp);
            }
            // Capacity check
            if (am < rm) {
                return new Result(Status.REJECTED, Reason.INSUFFICIENT_MAIN_PLOTS,
                        "only " + am + "/" + rm + " main plots placed", am, rm, ap, rp);
            }
            if (ap < rp) {
                return new Result(Status.REJECTED, Reason.INSUFFICIENT_PRODUCTION_PLOTS,
                        "only " + ap + "/" + rp + " production plots placed", am, rm, ap, rp);
            }
            return new Result(Status.REJECTED, Reason.PLANNER_FAILURE,
                    "planner reported infeasible: " + bp.infeasibilityReason(), am, rm, ap, rp);
        }

        // Feasible outcome: validate capacity strictly.
        if (am != rm) {
            return new Result(Status.REJECTED, Reason.INSUFFICIENT_MAIN_PLOTS,
                    "achieved " + am + " main plots, required " + rm, am, rm, ap, rp);
        }
        if (ap != rp) {
            return new Result(Status.REJECTED, Reason.INSUFFICIENT_PRODUCTION_PLOTS,
                    "achieved " + ap + " production plots, required " + rp, am, rm, ap, rp);
        }
        // Validation must pass.
        if (bp.validation() == null || !bp.validation().valid()) {
            List<String> errs = bp.validation() == null ? List.of() : bp.validation().errors();
            return new Result(Status.REJECTED, Reason.FOOTPRINT_COLLISION,
                    "plan validation failed: " + String.join("; ", errs), am, rm, ap, rp);
        }
        return new Result(Status.ACCEPTED, Reason.FULL_CAPACITY_OK,
                "full " + rm + "+" + rp + " plan accepted", am, rm, ap, rp);
    }
}
