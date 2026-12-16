// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.politics.DiplomacyKey;
import com.newfrontiers.politics.PoliticalRegistry;
import net.minecraft.resources.ResourceLocation;

/** Maps existing Phase 5 diplomacy state to Phase 11 faction target eligibility. */
public final class FactionDiplomacy {
    public enum Relation {
        UNKNOWN,
        SAME,
        ALLIED,
        FRIENDLY,
        NEUTRAL,
        CEASEFIRE,
        AT_WAR
    }

    private FactionDiplomacy() {
    }

    public static Relation classify(NewFrontiersWorldData data, String blocA, String blocB) {
        if (data == null || blocA == null || blocB == null || blocA.isBlank() || blocB.isBlank()) {
            return Relation.UNKNOWN;
        }
        ResourceLocation a = ResourceLocation.tryParse(blocA);
        ResourceLocation b = ResourceLocation.tryParse(blocB);
        if (a == null || b == null) {
            return Relation.UNKNOWN;
        }
        if (a.equals(b)) {
            return Relation.SAME;
        }
        for (DiplomaticConflict conflict : data.conflicts()) {
            if (!conflict.involves(a, b)) {
                continue;
            }
            if (conflict.status() == ConflictStatus.ACTIVE) {
                return Relation.AT_WAR;
            }
            if (conflict.status() == ConflictStatus.CEASEFIRE) {
                return Relation.CEASEFIRE;
            }
        }
        for (DiplomaticAgreement agreement : data.agreements()) {
            if (agreement.type() == AgreementType.ALLIANCE && agreement.status() == AgreementStatus.ACTIVE
                    && agreement.includes(a) && agreement.includes(b)) {
                return Relation.ALLIED;
            }
        }
        int relation = data.storedRelation(DiplomacyKey.of(a, b)).orElseGet(() -> {
            try {
                return PoliticalRegistry.current().defaultRelation(a, b);
            } catch (RuntimeException e) {
                return 0;
            }
        });
        if (relation >= 40) {
            return Relation.FRIENDLY;
        }
        return Relation.NEUTRAL;
    }

    public static boolean isHostile(NewFrontiersWorldData data, String blocA, String blocB) {
        return classify(data, blocA, blocB) == Relation.AT_WAR;
    }
}
