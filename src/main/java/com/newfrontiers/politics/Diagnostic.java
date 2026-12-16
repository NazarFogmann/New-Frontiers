// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import java.util.Objects;

/** A single actionable validation/diagnostic message. */
public record Diagnostic(DiagnosticSeverity severity, String subject, String message) {
    public Diagnostic {
        Objects.requireNonNull(severity, "severity");
        subject = subject == null ? "" : subject;
        message = message == null ? "" : message;
    }

    @Override
    public String toString() {
        return "[" + severity + "] " + (subject.isBlank() ? "" : subject + ": ") + message;
    }
}
