// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

/** Result of the last physical validation pass for an infrastructure record. */
public enum InfrastructureValidationStatus {
    UNCHECKED,
    VALID,
    INVALID
}
