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
            boolean mixedCulture = isMixedCultureIdentity(registry, culture, bloc);
            if (mixedCulture) {
                // Captured/mixed-culture settlements: culture is historical identity, ownership is current.
                diagnostics.add(new Diagnostic(DiagnosticSeverity.INFO, settlement.id().toString(),
                        "mixed-culture settlement: culture " + culture + " originates in "
                                + registry.culture(culture).map(profile -> profile.blocId().toString()).orElse("?")
                                + "; current owner " + bloc));
            } else if (!identity.isValid()) {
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
            boolean mixedAffiliation = isMixedCultureIdentity(registry, culture, bloc);
            if (!mixedAffiliation && !identity.isValid()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.WARNING, npc.id().toString(),
                        "NPC identity " + identity.status() + ": " + identity.message()));
            }
            if (!npc.isResident()) {
                continue;
            }
            data.get(npc.settlementId()).ifPresent(settlement -> {
                ResourceLocation expectedCulture = ResourceLocation.tryParse(settlement.cultureId());
                ResourceLocation expectedBloc = ResourceLocation.tryParse(settlement.blocId());
                PoliticalRegistry.IdentityResult settlementIdentity =
                        registry.validateIdentity(expectedCulture, expectedBloc);
                boolean settlementMixed = isMixedCultureIdentity(registry, expectedCulture, expectedBloc);
                ResourceLocation resolvedNpcCulture = registry.resolveCultureId(culture);
                ResourceLocation resolvedSettlementCulture = registry.resolveCultureId(expectedCulture);
                if ((settlementIdentity.isValid() || settlementMixed)
                        && !npc.blocId().equals(settlement.blocId())) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, npc.id().toString(),
                            "NPC identity contradicts its settlement: faction " + npc.blocId()
                                    + ", settlement owner " + settlement.blocId()));
                } else if ((settlementIdentity.isValid() || settlementMixed)
                        && resolvedNpcCulture == null) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, npc.id().toString(),
                            "NPC identity contradicts its settlement: unknown culture " + npc.cultureId()));
                } else if ((settlementIdentity.isValid() || settlementMixed)
                        && resolvedSettlementCulture != null
                        && !resolvedNpcCulture.equals(resolvedSettlementCulture)) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.INFO, npc.id().toString(),
                            "mixed-culture resident: culture " + resolvedNpcCulture
                                    + "; settlement culture " + resolvedSettlementCulture));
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

    /**
     * Current political affiliation may differ from a known culture's historical origin bloc after
     * capture or political reassignment. Legacy aliases keep their established validation path.
     */
    private static boolean isMixedCultureIdentity(PoliticalRegistry registry, ResourceLocation culture,
            ResourceLocation bloc) {
        if (culture == null || bloc == null || registry.isLegacyCultureAlias(culture)) {
            return false;
        }
        CultureProfile profile = registry.culture(culture).orElse(null);
        return profile != null && registry.bloc(bloc).isPresent() && !profile.blocId().equals(bloc);
    }

    public static long count(List<Diagnostic> diagnostics, DiagnosticSeverity severity) {
        return diagnostics.stream().filter(diagnostic -> diagnostic.severity() == severity).count();
    }
}
