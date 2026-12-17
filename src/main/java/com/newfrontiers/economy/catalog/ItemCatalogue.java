// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.resources.ResourceLocation;

/** Immutable sorted item catalogue with deterministic lookup and validation report. */
public final class ItemCatalogue {
    private final int version;
    private final String catalogueId;
    private final NavigableMap<ResourceLocation, CatalogueEntry> entries;
    private final CatalogueReport report;

    ItemCatalogue(int version, String catalogueId, Collection<CatalogueEntry> entries,
            CatalogueReport report) {
        this.version = version;
        this.catalogueId = catalogueId == null ? "newfrontiers:item_catalogue" : catalogueId;
        TreeMap<ResourceLocation, CatalogueEntry> sorted =
                new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (entries != null) {
            for (CatalogueEntry entry : entries) {
                if (entry != null) {
                    if (sorted.putIfAbsent(entry.itemId(), entry) != null) {
                        throw new IllegalArgumentException("duplicate catalogue entry: " + entry.itemId());
                    }
                }
            }
        }
        this.entries = Collections.unmodifiableNavigableMap(sorted);
        this.report = report;
    }

    public int version() {
        return version;
    }

    public String catalogueId() {
        return catalogueId;
    }

    public int size() {
        return entries.size();
    }

    public Optional<CatalogueEntry> find(ResourceLocation itemId) {
        return itemId == null ? Optional.empty() : Optional.ofNullable(entries.get(itemId));
    }

    public Optional<CatalogueEntry> find(String itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId.trim());
        return id == null ? Optional.empty() : find(id);
    }

    public CatalogueEntry require(ResourceLocation itemId) {
        return find(itemId).orElseThrow(() ->
                new IllegalArgumentException("item is not in the catalogue: " + itemId));
    }

    public List<CatalogueEntry> entries() {
        return List.copyOf(entries.values());
    }

    public List<ResourceLocation> ids() {
        return List.copyOf(entries.keySet());
    }

    public CatalogueReport report() {
        return report;
    }

    public boolean valid() {
        return report != null && report.valid();
    }

    public List<String> dumpLines() {
        List<String> lines = new ArrayList<>();
        for (CatalogueEntry entry : entries.values()) {
            lines.add(entry.itemId() + " price=" + entry.unitPrice()
                    + " status=" + entry.status()
                    + " category=" + entry.category()
                    + " source=" + entry.source()
                    + " rationale=" + entry.rationale());
        }
        return List.copyOf(lines);
    }
}
