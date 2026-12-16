// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

/** Safe data-pack reload for building definitions. */
public final class BuildingReloadListener extends SimplePreparableReloadListener<BuildingRegistry> {
    private BuildingReloadListener() {
    }

    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new BuildingReloadListener());
    }

    public static void clear() {
        BuildingRegistry.reset();
    }

    @Override
    protected BuildingRegistry prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return BuildingDefinitionLoader.load(resourceManager);
    }

    @Override
    protected void apply(BuildingRegistry candidate, ResourceManager resourceManager, ProfilerFiller profiler) {
        if (BuildingRegistry.install(candidate)) {
            return;
        }
        if (BuildingRegistry.current().definitions().isEmpty()) {
            BuildingRegistry fallback = candidate.withoutErrors();
            if (!fallback.definitions().isEmpty()) {
                BuildingRegistry.install(fallback);
                org.slf4j.LoggerFactory.getLogger(BuildingReloadListener.class).warn(
                        "Rejected building candidate at startup; installed {} valid definition(s) as fallback",
                        fallback.definitions().size());
            }
        }
    }
}
