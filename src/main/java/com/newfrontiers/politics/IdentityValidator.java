// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

/** Read-only identity and diplomacy diagnostics. Never rewrites persistent data. */
public final class IdentityValidator {
    private IdentityValidator() {
    }

    public static List<Diagnostic> inspect(NewFrontiersWorldData data, PoliticalRegistry registry) {
        List<Diagnostic> diagnostics = new ArrayList<>(registry.diagnostics());
        if (data == null) {
            return diagnostics;
        }

        for (SettlementRecord settlement : data.settlements()) {
            ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
            ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
            PoliticalRegistry.IdentityResult identity = registry.validateIdentity(culture, bloc);
            if (!identity.isValid()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.WARNING, settlement.id().toString(),
                        "settlement identity " + identity.status() + ": " + identity.message()));
            } else if (identity.status() == PoliticalRegistry.IdentityStatus.LEGACY_RESOLVED) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.INFO, settlement.id().toString(),
                        "legacy culture alias " + settlement.cultureId() + " resolves to "
                                + identity.resolvedCulture()));
            }
        }

        for (NpcRecord npc : data.npcs()) {
            ResourceLocation culture = ResourceLocation.tryParse(npc.cultureId());
            ResourceLocation bloc = ResourceLocation.tryParse(npc.blocId());
            PoliticalRegistry.IdentityResult identity = registry.validateIdentity(culture, bloc);
            if (!identity.isValid()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.WARNING, npc.id().toString(),
                        "NPC identity " + identity.status() + ": " + identity.message()));
            }
            data.get(npc.settlementId()).ifPresent(settlement -> {
                ResourceLocation expectedCulture = ResourceLocation.tryParse(settlement.cultureId());
                ResourceLocation expectedBloc = ResourceLocation.tryParse(settlement.blocId());
                PoliticalRegistry.IdentityResult settlementIdentity =
                        registry.validateIdentity(expectedCulture, expectedBloc);
                ResourceLocation resolvedNpcCulture = registry.resolveCultureId(culture);
                ResourceLocation resolvedSettlementCulture = registry.resolveCultureId(expectedCulture);
                if (settlementIdentity.isValid()
                        && ((resolvedNpcCulture == null || !resolvedNpcCulture.equals(resolvedSettlementCulture))
                        || !npc.blocId().equals(settlement.blocId()))) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, npc.id().toString(),
                            "NPC identity contradicts its settlement"));
                }
            });
        }

        for (Map.Entry<DiplomacyKey, Integer> entry : data.diplomacyRelations().entrySet()) {
            if (registry.bloc(entry.getKey().first()).isEmpty()
                    || registry.bloc(entry.getKey().second()).isEmpty()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.WARNING, entry.getKey().display(),
                        "persisted relation references an unknown bloc; value preserved"));
            }
            if (entry.getValue() < -100 || entry.getValue() > 100) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, entry.getKey().display(),
                        "persisted relation outside -100..100"));
            }
        }
        return diagnostics;
    }

    public static List<Diagnostic> inspectDefinitions(PoliticalRegistry registry) {
        return registry.diagnostics();
    }

    public static long count(List<Diagnostic> diagnostics, DiagnosticSeverity severity) {
        return diagnostics.stream().filter(diagnostic -> diagnostic.severity() == severity).count();
    }
}
