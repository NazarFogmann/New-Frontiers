// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ProjectStatusTest {
    @Test
    void acceptsLifecycleTransitions() {
        assertTrue(ProjectStatus.PLANNED.canTransitionTo(ProjectStatus.READY));
        assertTrue(ProjectStatus.READY.canTransitionTo(ProjectStatus.IN_PROGRESS));
        assertTrue(ProjectStatus.IN_PROGRESS.canTransitionTo(ProjectStatus.COMPLETED));
        assertTrue(ProjectStatus.IN_PROGRESS.canTransitionTo(ProjectStatus.WAITING_FOR_MATERIALS));
        assertTrue(ProjectStatus.PAUSED.canTransitionTo(ProjectStatus.READY));
        assertTrue(ProjectStatus.IN_PROGRESS.canTransitionTo(ProjectStatus.CANCELLED));
    }

    @Test
    void rejectsInvalidTransitions() {
        assertFalse(ProjectStatus.COMPLETED.canTransitionTo(ProjectStatus.IN_PROGRESS));
        assertFalse(ProjectStatus.CANCELLED.canTransitionTo(ProjectStatus.READY));
        assertFalse(ProjectStatus.PLANNED.canTransitionTo(ProjectStatus.COMPLETED));
        assertFalse(ProjectStatus.WAITING_FOR_SITE.canTransitionTo(ProjectStatus.IN_PROGRESS));
    }

    @Test
    void terminalStatesAreRecognised() {
        assertTrue(ProjectStatus.COMPLETED.isTerminal());
        assertTrue(ProjectStatus.FAILED.isTerminal());
        assertTrue(ProjectStatus.CANCELLED.isTerminal());
        assertFalse(ProjectStatus.PAUSED.isTerminal());
    }
}
