// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkerAssignmentTest {
    @Test
    void assignmentRoundTrips() {
        WorkerAssignment assignment = new WorkerAssignment(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "builder", WorkerAssignment.Status.ASSIGNED, 42L);
        assertEquals(assignment, WorkerAssignment.fromTag(assignment.toTag()));
    }
}
