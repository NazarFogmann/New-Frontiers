// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics.transport;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.RoutePlan;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Boundary between the transport-independent Phase 6 core and future physical transport.
 *
 * <p>The core never imports Create, Superb Warfare or any other transport implementation. A future
 * adapter advertises the modes it can genuinely service, may validate whether a logical route is
 * physically serviceable, may report capacity only when it is actually known, and is the only
 * component allowed to submit operations, report progress or provide verified delivery evidence.</p>
 *
 * <p>No adapter is registered by default. In particular there is no fake Create adapter, no virtual
 * train and no simulated cargo movement in Phase 6.</p>
 */
public interface TransportAdapter {
    String adapterId();

    Set<ResourceLocation> supportedModes();

    Serviceability validate(RoutePlan plan);

    CapacityReport capacity(ResourceLocation mode, UUID sourceWaypoint, UUID destinationWaypoint);

    default Submission submit(Operation operation) {
        return Submission.unsupported(operation.operationId(),
                "adapter " + adapterId() + " does not implement physical submission");
    }

    default Progress progress(UUID operationId) {
        return Progress.unknown("adapter " + adapterId() + " does not report progress");
    }

    default DeliveryEvidence evidence(UUID operationId) {
        return DeliveryEvidence.none("adapter " + adapterId() + " has no verified delivery evidence");
    }

    record Serviceability(boolean serviceable, String detail) {
        public Serviceability {
            detail = detail == null ? "" : detail;
        }

        public static Serviceability serviceable(String detail) {
            return new Serviceability(true, detail);
        }

        public static Serviceability unsupported(String detail) {
            return new Serviceability(false, detail);
        }
    }

    record CapacityReport(Status status, int capacity, String detail) {
        public enum Status {
            AVAILABLE,
            UNKNOWN,
            UNAVAILABLE
        }

        public CapacityReport {
            Objects.requireNonNull(status, "status");
            if (capacity < 0) {
                throw new IllegalArgumentException("capacity must not be negative");
            }
            detail = detail == null ? "" : detail;
        }

        public static CapacityReport available(int capacity, String detail) {
            return new CapacityReport(Status.AVAILABLE, capacity, detail);
        }

        public static CapacityReport unknown(String detail) {
            return new CapacityReport(Status.UNKNOWN, 0, detail);
        }

        public static CapacityReport unavailable(String detail) {
            return new CapacityReport(Status.UNAVAILABLE, 0, detail);
        }
    }

    /** A concrete physical transport operation submitted by a future adapter. */
    record Operation(UUID operationId, UUID requestId, RoutePlan plan, ItemResource resource,
            int quantity, long submittedTick) {
        public Operation {
            Objects.requireNonNull(operationId, "operationId");
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(resource, "resource");
            if (quantity <= 0) {
                throw new IllegalArgumentException("operation quantity must be positive");
            }
            if (submittedTick < 0) {
                throw new IllegalArgumentException("submission tick must not be negative");
            }
        }
    }

    record Submission(Status status, UUID operationId, String detail) {
        public enum Status {
            ACCEPTED,
            REJECTED,
            UNSUPPORTED
        }

        public Submission {
            Objects.requireNonNull(status, "status");
            detail = detail == null ? "" : detail;
        }

        public static Submission accepted(UUID operationId, String detail) {
            return new Submission(Status.ACCEPTED, operationId, detail);
        }

        public static Submission rejected(UUID operationId, String detail) {
            return new Submission(Status.REJECTED, operationId, detail);
        }

        public static Submission unsupported(UUID operationId, String detail) {
            return new Submission(Status.UNSUPPORTED, operationId, detail);
        }
    }

    record Progress(Status status, int dispatchedQuantity, int deliveredQuantity, String detail) {
        public enum Status {
            UNKNOWN,
            QUEUED,
            IN_TRANSIT,
            PARTIAL,
            COMPLETE,
            FAILED
        }

        public Progress {
            Objects.requireNonNull(status, "status");
            if (dispatchedQuantity < 0 || deliveredQuantity < 0
                    || deliveredQuantity > dispatchedQuantity) {
                throw new IllegalArgumentException("invalid progress quantities");
            }
            detail = detail == null ? "" : detail;
        }

        public static Progress unknown(String detail) {
            return new Progress(Status.UNKNOWN, 0, 0, detail);
        }
    }

    /** Verified delivery evidence supplied only by a physical transport implementation. */
    record DeliveryEvidence(boolean verified, int deliveredQuantity, String reference, long tick) {
        public DeliveryEvidence {
            if (deliveredQuantity < 0) {
                throw new IllegalArgumentException("delivered quantity must not be negative");
            }
            reference = reference == null ? "" : reference;
            if (tick < 0) {
                throw new IllegalArgumentException("evidence tick must not be negative");
            }
            if (verified && deliveredQuantity <= 0) {
                throw new IllegalArgumentException("verified evidence requires a positive delivery");
            }
        }

        public static DeliveryEvidence none(String detail) {
            return new DeliveryEvidence(false, 0, detail, 0L);
        }
    }
}
