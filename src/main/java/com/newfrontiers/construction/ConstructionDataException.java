// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

/** Raised when construction data is malformed or an operation cannot be represented safely. */
public class ConstructionDataException extends Exception {
    public ConstructionDataException(String message) {
        super(message);
    }

    public ConstructionDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
