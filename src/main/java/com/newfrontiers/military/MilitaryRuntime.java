// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import java.util.Optional;

/** Session-scoped handle to the active military service. */
public final class MilitaryRuntime {
    private static MilitaryService current;

    private MilitaryRuntime() {
    }

    public static void set(MilitaryService service) {
        current = service;
    }

    public static void clear() {
        current = null;
    }

    public static Optional<MilitaryService> current() {
        return Optional.ofNullable(current);
    }
}
