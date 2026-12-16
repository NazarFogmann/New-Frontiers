// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * Built-in logical transport-mode identifiers.
 *
 * <p>Modes are labels used for filtering and for matching future transport adapters. Declaring a
 * mode does not create a road, railway, water route, air route or any other physical capability.
 * Additional namespaced modes may be used; syntax validation is performed by
 * {@link ResourceLocation#tryParse(String)} at the call site.</p>
 */
public final class TransportModes {
    public static final ResourceLocation ROAD = ResourceLocation.parse("newfrontiers:road");
    public static final ResourceLocation RAIL = ResourceLocation.parse("newfrontiers:rail");
    public static final ResourceLocation RIVER = ResourceLocation.parse("newfrontiers:river");
    public static final ResourceLocation AIR = ResourceLocation.parse("newfrontiers:air");
    public static final ResourceLocation ABSTRACT = ResourceLocation.parse("newfrontiers:abstract");

    private static final List<ResourceLocation> KNOWN = List.of(ROAD, RAIL, RIVER, AIR, ABSTRACT);

    private TransportModes() {
    }

    public static List<ResourceLocation> known() {
        return KNOWN;
    }

    public static ResourceLocation require(ResourceLocation mode) {
        if (mode == null) {
            throw new IllegalArgumentException("transport mode is required");
        }
        return mode;
    }
}
