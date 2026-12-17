// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

/** Safe data-pack reload listener for original bridge asset definitions. */
public final class BridgeAssetReloadListener extends SimplePreparableReloadListener<BridgeAssetRegistry> {
    private BridgeAssetReloadListener() {
    }

    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new BridgeAssetReloadListener());
    }

    public static void clear() {
        BridgeAssetRegistry.reset();
    }

    @Override
    protected BridgeAssetRegistry prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return BridgeAssetLoader.load(resourceManager);
    }

    @Override
    protected void apply(BridgeAssetRegistry candidate, ResourceManager resourceManager, ProfilerFiller profiler) {
        if (candidate != null && !candidate.definitions().isEmpty()) {
            BridgeAssetRegistry.install(candidate);
        }
    }
}
