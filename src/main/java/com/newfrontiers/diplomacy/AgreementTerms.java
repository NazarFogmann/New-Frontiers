// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Structured agreement terms.
 *
 * <p>{@code allowedResources} empty means all resources are permitted; a non-empty set is an
 * allow-list. {@code deniedResources} is always a deny-list and takes precedence. Alliance terms use
 * only {@code openToNewMembers}.</p>
 */
public record AgreementTerms(
        Set<ItemResource> allowedResources,
        Set<ItemResource> deniedResources,
        boolean openToNewMembers) {

    public AgreementTerms {
        allowedResources = immutableItems(allowedResources);
        deniedResources = immutableItems(deniedResources);
        for (ItemResource resource : allowedResources) {
            if (deniedResources.contains(resource)) {
                throw new IllegalArgumentException("resource cannot be both allowed and denied: " + resource);
            }
        }
    }

    private static Set<ItemResource> immutableItems(Set<ItemResource> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    public static AgreementTerms tradeAll() {
        return new AgreementTerms(Set.of(), Set.of(), false);
    }

    public static AgreementTerms trade(Set<ItemResource> allowed, Set<ItemResource> denied) {
        return new AgreementTerms(allowed, denied, false);
    }

    public static AgreementTerms alliance(boolean openToNewMembers) {
        return new AgreementTerms(Set.of(), Set.of(), openToNewMembers);
    }

    public boolean allows(ItemResource resource) {
        Objects.requireNonNull(resource, "resource");
        if (deniedResources.contains(resource)) {
            return false;
        }
        return allowedResources.isEmpty() || allowedResources.contains(resource);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.put("allowed", itemList(allowedResources));
        tag.put("denied", itemList(deniedResources));
        tag.putBoolean("open", openToNewMembers);
        return tag;
    }

    private static ListTag itemList(Set<ItemResource> values) {
        ListTag list = new ListTag();
        for (ItemResource resource : values) {
            list.add(resource.toTag());
        }
        return list;
    }

    public static AgreementTerms fromTag(CompoundTag tag) throws SettlementDataException {
        try {
            return new AgreementTerms(
                    items(tag.getList("allowed", Tag.TAG_COMPOUND)),
                    items(tag.getList("denied", Tag.TAG_COMPOUND)),
                    tag.getBoolean("open"));
        } catch (EconomyDataException | RuntimeException e) {
            throw new SettlementDataException("invalid agreement terms: " + e.getMessage(), e);
        }
    }

    private static Set<ItemResource> items(ListTag list) throws EconomyDataException {
        Set<ItemResource> result = new LinkedHashSet<>();
        for (int i = 0; i < list.size(); i++) {
            result.add(ItemResource.fromTag(list.getCompound(i)));
        }
        return result;
    }

    public List<ItemResource> allowedList() {
        return List.copyOf(allowedResources);
    }

    public List<ItemResource> deniedList() {
        return List.copyOf(deniedResources);
    }
}
