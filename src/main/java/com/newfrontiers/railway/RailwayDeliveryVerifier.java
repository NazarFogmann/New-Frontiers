// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.LogisticsStatus;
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
        if (assignment.status().isTerminal()) {
            boolean delivered = assignment.status() == RailwayAssignmentStatus.DELIVERED;
            return new Result(delivered, manifest.deliveredQuantity(),
                    delivered ? "physical delivery verified" : "assignment is already " + assignment.status());
        }
        boolean destinationVerified = cargo.verifyDestination(manifest.id());
        CargoManifest polled = cargo.poll(manifest.id(), tick);
        if (!destinationVerified && polled.state() != RailwayCargoState.PARTIALLY_DELIVERED) {
            return new Result(false, polled.deliveredQuantity(),
                    "destination package and physical contents are not verified");
        }
        int delivered = polled.deliveredQuantity();
        int requested = manifest.requestedQuantity();
        LogisticsRequest request = data.logisticsRequest(manifest.requestId())
                .orElseThrow(() -> new SettlementDataException("assignment logistics request is missing"));
        if (request.isTerminal()) {
            if (request.status() == LogisticsStatus.DELIVERED && delivered == requested) {
                // The request write committed before a crash or earlier assignment failure. Never
                // double-record the delivery; finish the idempotent assignment transition.
                RailwayAssignment done = advance(assignment, RailwayAssignmentStatus.DELIVERED, tick);
                boolean completed = done.status() == RailwayAssignmentStatus.DELIVERED;
                String message = "logistics request is already DELIVERED; assignment could not advance from "
                        + assignment.status();
                if (!completed) {
                    failAssignment(done, tick, message);
                }
                return new Result(completed, delivered,
                        completed ? "physical delivery verified" : message);
            }
            String message = "logistics request is already " + request.status();
            failAssignment(assignment, tick, message);
            return new Result(false, delivered, message);
        }
        if (delivered != requested) {
            if (!(request.status() == LogisticsStatus.PARTIALLY_DELIVERED
                    && request.deliveredQuantity() == delivered)) {
                logistics.recordPhysicalDelivery(manifest.requestId(), polled.loadedQuantity(), delivered,
                        tick, "railway manifest " + manifest.id() + " partial physical delivery");
            }
            RailwayAssignment ready = advance(assignment, RailwayAssignmentStatus.DELIVERY_VERIFICATION, tick);
            if (ready.status().canTransitionTo(RailwayAssignmentStatus.PARTIALLY_DELIVERED)) {
                RailwayAssignment partial = ready.withStatus(RailwayAssignmentStatus.PARTIALLY_DELIVERED,
                        tick, "destination package contains a partial physical quantity");
                data.updateRailwayAssignment(partial);
            } else {
                failAssignment(ready, tick,
                        "partial delivery could not be represented in the assignment state");
            }
            return new Result(false, delivered, "partial physical delivery");
        }
        if (!(request.status() == LogisticsStatus.DELIVERED && request.deliveredQuantity() == delivered)) {
            logistics.recordPhysicalDelivery(manifest.requestId(), polled.loadedQuantity(), delivered, tick,
                    "railway manifest " + manifest.id() + " verified physical delivery");
        }
        RailwayAssignment deliveredAssignment = advance(assignment, RailwayAssignmentStatus.DELIVERED, tick);
        if (deliveredAssignment.status() != RailwayAssignmentStatus.DELIVERED) {
            String message = "assignment could not advance to DELIVERED from " + assignment.status();
            failAssignment(deliveredAssignment, tick, message);
            return new Result(false, delivered, message);
        }
        return new Result(true, delivered, "physical delivery verified");
    }

    private void failAssignment(RailwayAssignment assignment, long tick, String message) {
        if (assignment.status().isTerminal()
                || !assignment.status().canTransitionTo(RailwayAssignmentStatus.FAILED)) {
            return;
        }
        try {
            data.updateRailwayAssignment(assignment.withStatus(RailwayAssignmentStatus.FAILED, tick,
                    bounded(message)));
        } catch (SettlementDataException | RuntimeException e) {
            // The request remains durably recorded; a later verification retry converges the
            // assignment without re-recording the delivery.
            org.slf4j.LoggerFactory.getLogger(RailwayDeliveryVerifier.class).warn(
                    "Railway assignment {} could not be marked FAILED: {}",
                    assignment.id(), e.getMessage());
        }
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
                if (current.status() == step) {
                    continue;
                }
                current = current.withStatus(step, tick, "railway physical verification step " + step);
                data.updateRailwayAssignment(current);
            }
        }
        return current;
    }

    private static String bounded(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replaceAll("\\p{Cntrl}", " ");
        return cleaned.length() <= 512 ? cleaned : cleaned.substring(0, 512);
    }

    public record Result(boolean delivered, int deliveredQuantity, String message) {
        public Result {
            message = message == null ? "" : message;
        }
    }
}
