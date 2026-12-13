# New Frontiers — Project Overview

**Document status:** Phase 4 completion baseline
**Date:** 2026-12-13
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
| Required integrations | Create, Superb Warfare and Kotlin for Forge are required by the supported profile; the core is not supported standalone. |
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
- optional military integration with Superb Warfare (not implemented in Phase 4);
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

Phase 4 is **COMPLETE** for its defined scope: data-driven buildings, bounded site selection,
persistent queues, staged physical construction, schema 4, mandatory Create/Superb Warfare/KFF
dependencies, and four live-verified Create faction farms. The full crop planting/growth/harvest cycle
is explicitly deferred and documented; the farms process physical inputs supplied to their input
chests. See `PHASE4_IMPLEMENTATION_REPORT.md`.
