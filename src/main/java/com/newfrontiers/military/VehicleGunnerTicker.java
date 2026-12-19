// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.warfare.FactionWarfareService;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Bounded 5-tick server ticker for the New Frontiers autonomous vehicle gunner controller. */
@EventBusSubscriber(modid = NewFrontiers.MODID)
public final class VehicleGunnerTicker {
    private static int ticks;

    private VehicleGunnerTicker() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if ((++ticks % 5) != 0) return;
        FactionWarfareService.current().ifPresent(FactionWarfareService::vehicleGunnerTick);
    }
}
