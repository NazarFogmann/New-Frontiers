// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.economy.WalletService;
import java.util.Optional;

/** Session-scoped handles to the Phase 9 services, set and cleared by the server lifecycle. */
public final class SimulationRuntime {
    private static BackgroundSimulationService background;
    private static SimulationEventService events;
    private static CaravanService caravans;
    private static WalletService wallets;

    private SimulationRuntime() {
    }

    public static void set(BackgroundSimulationService backgroundService,
            SimulationEventService eventService, CaravanService caravanService,
            WalletService walletService) {
        background = backgroundService;
        events = eventService;
        caravans = caravanService;
        wallets = walletService;
    }

    public static void clear() {
        background = null;
        events = null;
        caravans = null;
        wallets = null;
    }

    public static Optional<BackgroundSimulationService> background() {
        return Optional.ofNullable(background);
    }

    public static Optional<SimulationEventService> events() {
        return Optional.ofNullable(events);
    }

    public static Optional<CaravanService> caravans() {
        return Optional.ofNullable(caravans);
    }

    public static Optional<WalletService> wallets() {
        return Optional.ofNullable(wallets);
    }
}
