// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import java.util.List;

/** Confirms physical destination cargo before advancing a logistics request to a delivered state. */
public final class RailwayDeliveryVerifier {
    private final NewFrontiersWorldData data;
    private final RailwayCargoService cargo;
    private final LogisticsService logistics;

    public RailwayDeliveryVerifier(NewFrontiersWorldData data, RailwayCargoService cargo,
            LogisticsService logistics) {
        this.data = Objects.requireNonNull(data, "data");
        this.cargo = Objects.requireNonNull(cargo, "cargo");
        this.logistics = Objects.requireNonNull(logistics, "logistics");
    }

    public Result verify(UUID assignmentId, long tick) throws SettlementDataException {
        RailwayAssignment assignment = data.railwayAssignment(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway assignment: " + assignmentId));
        CargoManifest manifest = data.cargoManifest(assignment.manifestId())
                .orElseThrow(() -> new SettlementDataException("assignment manifest is missing"));
        if (!cargo.verifyDestination(manifest.id())) {
            return new Result(false, manifest.deliveredQuantity(),
                    "destination package and physical contents are not verified");
        }
        CargoManifest polled = cargo.poll(manifest.id(), tick);
        int delivered = polled.deliveredQuantity();
        RailwayAssignment ready = advance(assignment,
                RailwayAssignmentStatus.DELIVERY_VERIFICATION, tick);
        if (delivered != manifest.requestedQuantity()) {
            logistics.recordPhysicalDelivery(manifest.requestId(), polled.loadedQuantity(), delivered, tick,
                    "railway manifest " + manifest.id() + " partial physical delivery");
            RailwayAssignment partial = ready.status().canTransitionTo(
                    RailwayAssignmentStatus.PARTIALLY_DELIVERED)
                    ? ready.withStatus(RailwayAssignmentStatus.PARTIALLY_DELIVERED, tick,
                            "destination package contains a partial physical quantity")
                    : ready.withStatus(RailwayAssignmentStatus.FAILED, tick,
                            "partial delivery could not be represented in the assignment state");
            data.updateRailwayAssignment(partial);
            return new Result(false, delivered, "partial physical delivery");
        }
        logistics.recordPhysicalDelivery(manifest.requestId(), polled.loadedQuantity(), delivered, tick,
                "railway manifest " + manifest.id() + " verified physical delivery");
        RailwayAssignment deliveredAssignment = ready.withStatus(RailwayAssignmentStatus.DELIVERED,
                tick, "physical destination package verified");
        data.updateRailwayAssignment(deliveredAssignment);
        return new Result(true, delivered, "physical delivery verified");
    }

    private RailwayAssignment advance(RailwayAssignment assignment, RailwayAssignmentStatus target,
            long tick) throws SettlementDataException {
        RailwayAssignment current = assignment;
        for (RailwayAssignmentStatus step : List.of(
                RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION,
                RailwayAssignmentStatus.UNLOADING,
                RailwayAssignmentStatus.DELIVERY_VERIFICATION,
                target)) {
            if (current.status() == target) {
                break;
            }
            if (current.status().canTransitionTo(step)) {
                current = current.withStatus(step, tick, "railway physical verification step " + step);
                data.updateRailwayAssignment(current);
            }
        }
        return current;
    }

    public record Result(boolean delivered, int deliveredQuantity, String message) {
        public Result {
            message = message == null ? "" : message;
        }
    }
}
