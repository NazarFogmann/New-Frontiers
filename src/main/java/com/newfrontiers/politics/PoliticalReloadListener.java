// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

/** Safe data-pack reload for political definitions; publishes only a validated candidate. */
public final class PoliticalReloadListener extends SimplePreparableReloadListener<PoliticalRegistry> {
    private PoliticalReloadListener() {
    }

    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new PoliticalReloadListener());
    }

    @Override
    protected PoliticalRegistry prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return PoliticalDefinitionLoader.load(resourceManager);
    }

    @Override
    protected void apply(PoliticalRegistry candidate, ResourceManager resourceManager, ProfilerFiller profiler) {
        if (!PoliticalRegistry.install(candidate)) {
            // install() keeps the previous valid registry on failure.
            return;
        }
    }
}
