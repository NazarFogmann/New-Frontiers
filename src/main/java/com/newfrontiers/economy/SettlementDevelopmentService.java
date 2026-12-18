// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.SettlementDevelopmentProject;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDevelopmentRequest;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class SettlementDevelopmentService {
    private static SettlementDevelopmentService current;

    private final NewFrontiersWorldData data;
    private final ConstructionService construction;

    public SettlementDevelopmentService(NewFrontiersWorldData data) {
        this(data, null);
    }

    public SettlementDevelopmentService(NewFrontiersWorldData data, ConstructionService construction) {
        this.data = Objects.requireNonNull(data, "data");
        this.construction = construction;
    }

    public SettlementDevelopmentService(SettlementService settlements) {
        this(settlements == null ? null : settlements.worldData(), null);
    }

    public SettlementDevelopmentService(SettlementService settlements, ConstructionService construction) {
        this(settlements == null ? null : settlements.worldData(), construction);
    }

    public static SettlementDevelopmentService start(SettlementService settlements) {
        SettlementDevelopmentService s = new SettlementDevelopmentService(settlements);
        current = s;
        return s;
    }

    public static SettlementDevelopmentService start(SettlementService settlements, ConstructionService construction) {
        SettlementDevelopmentService s = new SettlementDevelopmentService(settlements, construction);
        current = s;
        return s;
    }

    public static Optional<SettlementDevelopmentService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public ConstructionService construction() {
        return construction;
    }

    public SettlementDevelopmentRequest propose(UUID settlementId, String buildingId, int priority, long tick)
            throws SettlementDataException {
        if (settlementId == null) {
            throw new SettlementDataException("settlement is required");
        }
        if (buildingId == null || buildingId.isBlank()) {
            throw new SettlementDataException("building id is required");
        }
        if (priority < 0) {
            throw new SettlementDataException("priority must not be negative");
        }
        if (data.isSettlementLiquidating(settlementId) || data.isSettlementDestroyed(settlementId)
                || data.get(settlementId).isEmpty() || !data.isSettlementActive(settlementId)) {
            throw new SettlementDataException("settlement is not eligible for development");
        }
        // no free materials: validate treasury/stock? keep request pending
        SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(UUID.randomUUID(), settlementId,
                buildingId, priority, tick, SettlementDevelopmentRequest.Status.PENDING, "PROPOSED");
        data.addDevelopmentRequest(request);
        data.recordOperationApplied("dev:propose:" + request.id(), "settlement-development-propose", tick);
        return request;
    }

    public SettlementDevelopmentRequest proposeDevelopment(UUID settlementId, String buildingId, int priority, long tick)
            throws SettlementDataException {
        return propose(settlementId, buildingId, priority, tick);
    }

    public SettlementDevelopmentRequest approve(UUID requestId, long tick) throws SettlementDataException {
        SettlementDevelopmentRequest req = data.developmentRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown development request: " + requestId));
        if (data.isSettlementLiquidating(req.settlementId())) {
            throw new SettlementDataException("settlement economy is locked for destruction/liquidation");
        }
        SettlementDevelopmentRequest updated = new SettlementDevelopmentRequest(req.id(), req.settlementId(),
                req.buildingId(), req.priority(), req.requestedTick(), SettlementDevelopmentRequest.Status.APPROVED, "APPROVED");
        data.updateDevelopmentRequest(updated);
        return updated;
    }

    public SettlementDevelopmentRequest startConstruction(UUID requestId, long tick) throws SettlementDataException {
        SettlementDevelopmentRequest req = data.developmentRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown development request: " + requestId));
        if (data.isSettlementLiquidating(req.settlementId()) || data.isSettlementDestroyed(req.settlementId())) {
            throw new SettlementDataException("settlement economy is locked for destruction/liquidation");
        }
        if (req.status() == SettlementDevelopmentRequest.Status.COMPLETED
                || req.status() == SettlementDevelopmentRequest.Status.CANCELLED
                || req.status() == SettlementDevelopmentRequest.Status.REJECTED) {
            throw new SettlementDataException("development request is already terminal: " + req.status());
        }
        Optional<com.newfrontiers.construction.SettlementDevelopmentConstructionService> executor =
                com.newfrontiers.construction.SettlementDevelopmentConstructionService.current();
        if (executor.isPresent()) {
            // Validate/create the durable project before marking the request IN_PROGRESS so a
            // failed start never strands the request without a project.
            com.newfrontiers.construction.SettlementDevelopmentProject project =
                    executor.get().createProject(req.id(), tick);
            SettlementDevelopmentRequest updated = new SettlementDevelopmentRequest(req.id(), req.settlementId(),
                    req.buildingId(), req.priority(), req.requestedTick(),
                    SettlementDevelopmentRequest.Status.IN_PROGRESS, "IN_PROGRESS");
            data.updateDevelopmentRequest(updated);
            executor.get().advanceProject(project.id(), tick);
            return updated;
        }
        throw new SettlementDataException("development construction executor is not loaded");
    }

    public SettlementDevelopmentRequest complete(UUID requestId, long tick) throws SettlementDataException {
        SettlementDevelopmentRequest req = data.developmentRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown development request: " + requestId));
        SettlementDevelopmentRequest updated = new SettlementDevelopmentRequest(req.id(), req.settlementId(),
                req.buildingId(), req.priority(), req.requestedTick(), SettlementDevelopmentRequest.Status.COMPLETED, "COMPLETED");
        data.updateDevelopmentRequest(updated);
        return updated;
    }

    public SettlementDevelopmentRequest reject(UUID requestId, String message, long tick) throws SettlementDataException {
        SettlementDevelopmentRequest req = data.developmentRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown development request: " + requestId));
        SettlementDevelopmentProject linked = data.developmentProjectForRequest(requestId).orElse(null);
        String updatedMessage = message == null ? "REJECTED" : message;
        if (linked != null && !linked.status().isTerminal()) {
            // Reject terminalizes BLOCKED projects too and releases any remaining reservations before
            // the request is marked REJECTED.
            boolean cancelled = false;
            try {
                com.newfrontiers.construction.SettlementDevelopmentConstructionService service =
                        com.newfrontiers.construction.SettlementDevelopmentConstructionService.current()
                                .orElse(null);
                if (service != null) {
                    cancelled = service.cancelProject(linked.id(), tick, "development request rejected")
                            .status() == SettlementDevelopmentProject.Status.CANCELLED;
                }
            } catch (RuntimeException | SettlementDataException ignored) {
            }
            if (!cancelled) {
                throw new SettlementDataException("cannot reject development request while linked project "
                        + linked.id() + " is " + linked.status());
            }
        }
        SettlementDevelopmentRequest updated = new SettlementDevelopmentRequest(req.id(), req.settlementId(),
                req.buildingId(), req.priority(), req.requestedTick(), SettlementDevelopmentRequest.Status.REJECTED,
                updatedMessage);
        data.updateDevelopmentRequest(updated);
        return updated;
    }
}
