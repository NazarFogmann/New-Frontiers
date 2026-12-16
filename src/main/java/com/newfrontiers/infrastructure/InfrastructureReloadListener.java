// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

/** Safe data-pack reload for infrastructure definitions. */
public final class InfrastructureReloadListener
        extends SimplePreparableReloadListener<InfrastructureRegistry> {

    private InfrastructureReloadListener() {
    }

    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new InfrastructureReloadListener());
    }

    public static void clear() {
        InfrastructureRegistry.reset();
    }

    @Override
    protected InfrastructureRegistry prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return InfrastructureDefinitionLoader.load(resourceManager);
    }

    @Override
    protected void apply(InfrastructureRegistry candidate, ResourceManager resourceManager,
            ProfilerFiller profiler) {
        if (InfrastructureRegistry.install(candidate)) {
            return;
        }
        if (InfrastructureRegistry.current().definitions().isEmpty()) {
            InfrastructureRegistry fallback = candidate.withoutErrors();
            if (!fallback.definitions().isEmpty()) {
                InfrastructureRegistry.install(fallback);
                org.slf4j.LoggerFactory.getLogger(InfrastructureReloadListener.class).warn(
                        "Rejected infrastructure candidate at startup; installed {} valid definition(s) as fallback",
                        fallback.definitions().size());
            }
        }
    }
}
