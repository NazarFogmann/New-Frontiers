# New Frontiers — Project Overview

**Document status:** Phase 10 completion baseline
**Date:** 2026-12-14
**Target:** Minecraft Java Edition 1.21.1, NeoForge 21.1.x, Java 21

## 1. What New Frontiers is

New Frontiers is an independent Minecraft mod about colonisation, settlement growth, production,
trade, diplomacy and warfare in an alternative-history frontier world inspired by the late
nineteenth and early twentieth centuries.

The world contains **three political blocs** and **five cultural branches**. Settlements are
founded, grow, specialise, build their own infrastructure, trade over a waypoint network, and can
cooperate or fight. The player can act as explorer, trader, industrialist, diplomat, mercenary or
founder, but the world must not depend on the player being present.

The mod is *not* a fork of Millénaire, does not depend on Millénaire at runtime, and does not copy
its code or assets. Millénaire is a design reference only.

## 2. Design pillars

| Pillar | Meaning |
|---|---|
| Autonomous settlements | Settlements evaluate needs, choose projects and build without per-project player approval. |
| Persistent population | Residents have stable identities independent of their current entity representation. |
| Living economy | Physical items, storage, production, consumption, prices, contracts and transport are linked. |
| Real logistics | A single waypoint graph covers roads, railways and stations; railway freight uses real Create trains only. |
| Hybrid simulation | Loaded areas can be physical; distant settlements use compact background simulation without chunk force-loading. |
| Server authority | The logical server owns all simulation state and all world mutation. |
| Integration policy | Create and Kotlin for Forge are required by the supported profile; Superb Warfare is an optional military integration with a safe absent fallback. |
| Honest engineering | No virtual trains, no offline progress, no fabricated test results. |

## 3. Political blocs and cultural branches

| Political bloc | Cultural branch | Design direction |
|---|---|---|
| New World Union | North American frontier | Frontier towns, ranches, lumber, mines, workshops, railway depots |
| New World Union | South American frontier | River ports, plantations, tropical goods, mining, regional trade |
| European Colonial League | European colonial | Fortified ports, trading companies, metallurgy, textiles, glass, ceramics, arms |
| Eastern Pact | Chinese | Dense settlements, markets, rice, tea, silk, porcelain, paper, canals |
| Eastern Pact | Soviet | Industrial towns, mines, factories, rail hubs, central planning, defence |

The Chinese and Soviet branches share a bloc but are distinct cultures with separate architecture,
goods, NPC identities and production chains.

## 4. Scope of the target experience

Eventually the mod should provide:

- autonomous settlement foundation, growth and specialisation;
- persistent NPC populations with professions, needs and employment;
- cultural building sets and production profiles;
- physical and abstract economy with contracts and freight;
- player-independent construction of buildings, roads, bridges, tunnels and stations;
- diplomacy from trade agreements to declared war;
- road caravans (physical nearby, abstract distant);
- railway planning and freight executed by real Create trains;
- optional military integration with Superb Warfare (Phase 10 complete: organizations, real entity
  assets, supply-backed missions, diplomacy-restricted strike planning, reflective combat
  observation, no-SW fallback);
- long-running world simulation that advances only while the server runs;
- data-driven content packs.

## 5. Explicit non-goals for Phase 0

Phase 0 delivers none of the gameplay systems above. It delivers:

- a verified build and launch foundation;
- documented, sourced technical research;
- architecture, persistence and simulation designs;
- a dependency and licensing matrix;
- a phased roadmap;
- a clean Git repository and recoverable backup.

## 6. Primary sources of requirements

1. `Designbible.md` (New Frontiers Design Bible v0.1, 2026-12-13, Russian) — the project-specific
   design authority. It was read in full before any architectural decision.
2. The Phase 0 brief supplied with the project.
3. Verified NeoForge, Minecraft and Create source code (see `TECHNICAL_RESEARCH.md`).

Where the brief and the Design Bible overlap, both are preserved. No established requirement was
weakened or silently replaced.

## 7. Current status

**Phases 0-10 are COMPLETE for their defined scopes. Phase 11 (World Simulation & Expansion) has not
started.** Current world-data schema is 10; later phase additions are additive and Phase 8 saves load
unchanged.

- **Phase 10 (Superb Warfare Integration):** persistent military organizations/assets/missions,
  real Superb Warfare 0.8.9.2 turret deployment and observed projectile hit/kill attribution,
  existing-StockLedger supply reservations/consumption (no new economic systems), diplomacy-restricted
  strike planning, additive schema-10 tags, bounded scheduler pass, safe no-SW fallback, dedicated
  server and physical combat verification. See `docs/phases/PHASE_10_TEST_EVIDENCE.md` and
  `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`.
- **Phase 9 (Background World Simulation & Optimization):** unloaded settlements run deterministic
  numeric production/consumption through the existing economy; active/background transitions are
  observed without loading chunks; the bounded scheduler has a per-tick budget, task cap, categories
  and workload metrics; a persistent coalescing event queue; provenance-safe virtual overland
  caravans; UUID-keyed player wallets with atomic treasury transfers; 10/50/100-settlement
  measurements and dedicated-server verification. See `PHASE9_BACKGROUND_SIMULATION.md`.
- **Phase 8 (Create Railway Integration):** real Create trains/stations/schedules/packages, physical
  P-terminal turnaround with a single internal station service, physical S-curve, junction/branch
  network, external production-site and multi-settlement logistics, persistent station visits, live
  dispatch gate, restart recovery, settlement currency and live-graph operating tariffs. See
  `PHASE8_FINAL_REPORT.md` and `PHASE8_REQUIREMENT_MATRIX.md`.
- **Phases 0–7:** research/foundation, settlements, NPCs/economy, factions/cultures, autonomous
  construction/farms, diplomacy, waypoint/logistics core and autonomous infrastructure — all complete
  for their documented scopes; see the phase reports and `ROADMAP.md`.

Verification baseline: 435 unit tests (0 failures), 37 required GameTests, full build pass, clean
clones verified from the release bundles (`phase-8-final`, `phase-9-final`).


## Phase 11 status

Phase 11 (World Simulation & Expansion) is complete: urban planning and physical construction (including external sourced schematics), bounded physical markets/finished-item purchases, regional growth/migration/founding, diplomacy-driven faction warfare, additive schema-10 persistence, tests and documentation. See `docs/phases/PHASE_11_REPORT.md` and `docs/assets/BUILDING_ASSET_CATALOG.md`. Phase 12 has not started.
