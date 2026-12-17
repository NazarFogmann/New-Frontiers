# New Frontiers — Project Overview

**Document status:** includes Settlement Generation 2.2 production/operational/reliability closure (local mission evidence under `run/asset_pipeline/settlement_generation_2_2/`), Settlement Generation 2.3 bridge correction, four-preset/facility expansion and persistent inter-settlement footpaths (`run/asset_pipeline/settlement_generation_2_3/`), Settlement Generation 2.4 protection, extinction lifecycle, conquest transfer and optional WorldEdit adapter (`run/asset_pipeline/settlement_generation_2_4/`), and Settlement Generation 2.5 authoritative faction territory, settlement markers and optional Xaero World Map/Minimap integration (`run/asset_pipeline/settlement_generation_2_5/`).
**Date:** 2026-12-16
**Target:** Minecraft Java Edition 1.21.1, NeoForge 21.1.x (verified 21.1.268), Java 21
**Current world schema:** 14 (Phase 8–11 and Generation 2.1–2.5 state additive; malformed records quarantined; schema 12 migrates to 13 via `migrateV12ToV13`, schema 13 migrates to 14 via `migrateV13ToV14`)

## 1. What New Frontiers is

New Frontiers is an independent Minecraft mod about colonisation, autonomous settlement growth,
urban development, physical construction, production, trade, diplomacy, logistics and faction
warfare in an alternative-history frontier world inspired by the late nineteenth and early
twentieth centuries.

The world contains **three political blocs** and **five cultural branches**. Settlements are
founded, grow, specialise, plan and physically build streets/buildings/infrastructure, trade over
a waypoint/railway network, and can cooperate or fight. The player can act as explorer, trader,
industrialist, diplomat, mercenary or founder, while the simulation remains server-authoritative
and does not require the player to be present in every settlement.

The mod is not a fork of Millénaire, does not depend on Millénaire at runtime, and does not copy
its code or assets; Millénaire is a design reference only.

## 2. Design pillars

| Pillar | Meaning |
|---|---|
| Autonomous settlements | Settlements survey terrain, choose needs/projects and build without per-project player approval. |
| Persistent population | NPC records have stable UUID identities independent of current entity representation; unloaded entities are unresolved, not dead. |
| Living economy | Vanilla production, abstract stock ledger, physical containers/inventories, settlement treasuries, player wallets, bounded markets and real physical item delivery are explicit and separate. |
| Real logistics | Waypoints/network routing, logistics requests, virtual overland caravans and real Create railway freight are distinct; only verified physical deliveries count as rail cargo deliveries. |
| Hybrid simulation | Loaded areas can be physical; distant settlements use compact bounded background simulation without chunk force-loading or offline progress. |
| Server authority | Logical server owns simulation state and world mutation; world blocks/containers/entities/combat are authoritative. |
| Integration policy | Create, Kotlin for Forge and Superb Warfare 0.8.9.2 are required runtime dependencies for the Generation 2.6 profile; Superb Warfare access stays behind runtime APIs and an isolated reflective bridge, is never copied/bundled, and missing/unsupported versions are rejected or fail closed with diagnostics. |
| Honest engineering | No virtual trains, no free items/fabricated combat/offline progress, bounded work, additive persistence, documented limitations. |

## 3. Political blocs and cultural branches

| Political bloc | Cultural branch | Design direction |
|---|---|---|
| New World Union | North American frontier | Frontier towns, ranches, lumber, mines, workshops, railway depots |
| New World Union | South American frontier | River ports, plantations, tropical goods, mining, regional trade |
| European Colonial League | European colonial | Fortified ports, trading companies, metallurgy, textiles, glass, ceramics, arms |
| Eastern Pact | Chinese | Dense settlements, markets, rice, tea, silk, porcelain, paper, canals |
| Eastern Pact | Soviet | Industrial towns, mines, factories, rail hubs, central planning, defence |

Definitions use actual vanilla items/resources; goods without vanilla items were not invented as
fake registry entries.

## 4. Delivered scope (Phases 0–11 COMPLETE)

- **Phases 0–5:** foundation/build/persistence/scheduler, settlements, durable NPCs, stock ledger/
  production, cultures/blocs, physical construction/Create farms, diplomacy (relations,
  reputation, treaties, alliances, conflicts/ceasefires, history).
- **Phases 6–7:** waypoint/logistics core and autonomous infrastructure definitions/projects/
  validation/records.
- **Phase 8:** real Create railway integration (trains, stations, schedules, physical packages,
  construction, cargo, persistent visits, live dispatch gate, restart recovery, settlement
  currency and live-graph operating tariffs).
- **Phase 9:** bounded background simulation for loaded/unloaded settlements, persistent event
  queue, provenance-safe virtual caravans, UUID-keyed player wallets separate from treasuries, and
  10/50/100-settlement measurements.
- **Phase 10:** optional Superb Warfare 0.8.9.2 reflective integration: military organizations,
  real-entity assets with active/unloaded/dead reconciliation, supply-backed defense missions using
  existing stock, diplomacy-restricted planning-only strikes, real hit/kill observation, schema-10
  additive tags and no-SW fallback.
- **Phase 11:** world simulation and expansion: bounded chunk-safe urban survey/streets/parcels/
  physical walkable access/occupancy/jobs; explicit six-item finished Superb Warfare catalog,
  bounded physical market offers/raw trades/replay-safe treasury-financed purchases with physical
  delivery/refunds/monetary sinks/wallet-treasury separation/monetary report; grounded regional
  growth/stages/specialization, idempotent migration, physical oak+campfire founding camps, bounded
  events; diplomacy-driven NPC-vs-NPC melee, friendly-fire prevention, observed damage/kill/
  casualty/ammo records, Superb Warfare turret team bridge, ceasefire handling; external building
  asset pipeline/converter for three locally verified sourced schematics with unclear-license
  assets not bundled and external datapack import.

## 5. Explicit non-goals and limitations

- **Phase 12 is COMPLETE for approved scope with explicit deferred/nonblocking limitations.**
  Settlement Generation 2.1 is implemented as the default new-settlement path (see `docs/SETTLEMENT_GENERATION_2_1.md`); Phase 13 roadmap work is not separately started. Delivered bounded operations coordinator/diagnostics, conflict-safe
  caravans, urban planning bounds, economic profile tests, clean-copy verification and dedicated
  background/small-loaded profiling; physical multimodal/Create automation, full active-workload
  profiling and long-run failure matrix remain documented limitations (local reports under ignored
  `docs/phases/PHASE_12_*`).
- No offline progress, settlement chunk force-loading, virtual trains, timer-based rail delivery,
  fabricated combat/damage/loot/ammo or free items.
- External sourced schematics cover only two house definitions and one small workshop/residence;
  storage, commercial, civic and military categories use original custom fallback definitions.
- External assets are not bundled because redistribution permission is unclear; several
  Bloxelizer exports did not complete. Detailed research is in local ignored
  `docs/assets/BUILDING_ASSET_CATALOG.md` / `BLOXELIZER_SCHEMATIC_CATALOG.md`.
- Phase 11 final-version physical `AMMO_CONSUMED` capture is unit-tested only; Superb Warfare
  turret AI still prioritizes vanilla hostile mobs over NPC targets; performance testing at
  10/50/100 settlements is synthetic bounded-pass overhead, not normal-tick world profiling.
- No complete economic equilibrium/anti-inflation guarantee, GUI, banking, NPC gun/vehicle AI or
  generic physical↔abstract stock bridge is implemented.

## 6. Current verification baseline

- **491 unit tests passed, 0 failed**; **46/46 required GameTests passed** on final code (construction-readiness follow-up); earlier clean
  clone (with local Create/KFF/SW jars supplied in `run/mods/`).
- Dedicated-server verification covered sourced external builds/material consumption/block states/
  restart persistence, market trades/purchases/replay/monetary sinks, growth/migration/founding,
  real NPC combat, real Superb Warfare turret combat and ceasefire cleanup, and no-SW fallback.
- Phase 11 reports/evidence/asset catalogs remain locally under ignored `docs/phases/PHASE_11_*`,
  `docs/evidence/phase11_*`, `docs/assets/` for manual handling; public tracked docs summarize the
  verified behavior and limitations. Historical phase reports remain tracked under `docs/`.

## 7. Primary requirements and sources

1. `Designbible.md` (New Frontiers Design Bible v0.1, 2026-12-13, Russian) — project-specific
   design authority, preserved unmodified.
2. Phase briefs and corrective addenda supplied during development.
3. Verified NeoForge/Minecraft/Create/Superb Warfare findings in tracked documentation and local
   Phase 10/11 research/evidence logs.


## Settlement Generation 2.1 default path

Normal `newfrontiers settlement create` now uses `CityPlanService.createDefaultSettlement` (Generation 2), generating a full configured 30+3 (+central barn/warehouse anchor) organic terrain-aware blueprint before any block changes. `settlement createlegacy` is the explicit administrative compatibility path; persisted Gen2 settlements block legacy layout generators to prevent duplicate planners. World schema remains 12 with additive gzip-compressed `settlementBlueprints`. Known blocked/unverified scope (two production plots lacking compatible unique Create farm definitions, GameTest baseline failures, full real stony-peaks build) is documented in `docs/SETTLEMENT_GENERATION_2_1.md`.

## Settlement Generation 2.2 production and reliability closure

Generation 2 remains the default path. Normal `newfrontiers settlement create` still persists a full 30+3 + barn/warehouse Generation 2 blueprint first; `settlement createlegacy` remains the explicit compatibility path and Gen2 settlements reject legacy layout generators. Generation 2.2 adds three unique authoritative Create production facilities for the NWU culture/bloc (`nwu_frontier_farm` v2, `nwu_frontier_aggregate_mill`, `nwu_frontier_clay_works`), all physically built and operationally verified with real inputs/outputs (`cobblestone -> gravel`, `clay -> clay balls`, `wheat -> wheat flour/seeds`), explicit `farm collect` transfer into the physical warehouse container, and clean-restart no-duplication verification. The shipped catalogue now includes the project-generated original `gen_shared_port_warehouse` (an original project creative/building asset licensed CC-BY-SA-4.0 under current policy) central-warehouse definition so a normal fresh installation can build the single barn/warehouse without an external datapack. Production validation rejects decorative-only/invalid/duplicate production asset definitions. Farm rotation and collection persistence are fixed (contained water basins prevent downhill leakage). Credential-free running remains bounded; schema is unchanged at 12. Both legacy GameTests are fixed (JUnit 541/541, GameTests 46/46), stony-peaks and rolling-meadow settlements were physically built completely (0 block/road/wall mismatches each), and eight profiling scenarios were measured. Physical output remains separate from the virtual stock ledger. See `docs/SETTLEMENT_GENERATION_2_2.md`.

## Settlement Generation 2.3 bridge, facility and footpath extension

Generation 2.3 (2026-12-16) builds on 2.2 without changing the default 34-structure catalogue/capacity contract. It corrects road/bridge deck elevation and support generation (all deck columns share one dry height, every deck cell has direct support, piers at endpoints/every third row; `RoadWalkabilityValidator` regression coverage and saved-Anvil Gen2.2 defect audit), and adds three extra optional NWU Create production definitions (`nwu_frontier_flint_works` 13×6×11 gravel->flint, `nwu_frontier_sand_mill` 11×6×13 sandstone->sand, `nwu_frontier_terracotta_mill` 13×6×13 terracotta->red_sand) physically built and operationally verified with exact physical input/output, collection, single-copy restart and physical residual audit. It adds four mine structural/site presets (iron/coal × preindustrial/industrial) whose placement gate requires an actual loaded-chunk `MineSiteSurvey` target ore and whose structures contain no ore/extraction features, plus two observation towers and two outposts as structural presets only. It adds persistent `minecraft:dirt_path` inter-settlement footpaths: stable deterministic route IDs, deterministic per-dimension MST network planning, one-wide paths with oak stair elevation transitions, dry supported deep-water dirt-path bridges with piers, obstruction clearance, additive schema-12 `footpaths` persistence, normal central-warehouse material flow, and idempotent build/reconcile/restart behavior. Acceptance covered a fresh uneven-terrain world (`NF_Settlement_Gen23_Uneven`) and two fresh water-crossing worlds (`NF_Settlement_Gen23_Water` and `NF_Settlement_Gen23_Bridge`), with saved-Anvil audits, 11 screenshots of all new structures plus footpaths/bridge/overview, and 570/570 JUnit + 46/46 GameTests. Optional external-mod research (WorldEdit, Xaero World Map/Minimap) documented without adding dependencies/bundling third-party material; Gen 2.4/2.5 boundaries are planning notes only. See `docs/SETTLEMENT_GENERATION_2_3.md` and `docs/research/SETTLEMENT_GENERATION_2_3_EXTERNAL_RESEARCH.md`.

## Settlement Generation 2.4 protection, extinction lifecycle and optional WorldEdit adapter

Generation 2.4 (2026-12-16) builds on 2.3 without changing default generation, the 34-structure
capacity contract or material accounting. It adds native server-authoritative chunk-indexed
settlement protection (active settlement/territory/blueprint envelope/building/project/farm/
warehouse/footpath claims; owner/faction/explicit persisted admin bypass authorization; guards for
break/place/interact/explosion/piston/lava/trample/tool/commands; failed-placement refund and
resync; unprotected terrain remains editable), authoritative persisted-NPC population extinction
with quarantine/unloaded safety, durable `ELIGIBLE -> ... -> COMPLETED` destruction transactions
with tariff reservation release, exact-once player/faction/neutral estate conquest transfer and
bounded estate supply accounting, additive schema-13 persistence with schema-12 migration, and an
absent-safe reflection-only optional WorldEdit 7.3.8 `EditSessionEvent`/`Extent` adapter (no bundled
dependency). Acceptance evidence includes Scenarios A-G, dedicated-server restart at every
transaction boundary, saved-Anvil audits, 579/579 JUnit and 46/46 GameTests; local artifacts under
ignored `run/asset_pipeline/settlement_generation_2_4/`. High-bank cliff-height bridge hardening
remains deferred/NOT VERIFIED. See `docs/SETTLEMENT_GENERATION_2_4.md` and
`docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`.

## Settlement Generation 2.5 authoritative territory, markers and optional Xaero integration

Generation 2.5 (2026-12-16) builds additively without changing default generation, the 34-structure
capacity contract, protection/lifecycle/conquest semantics or 2.3/2.4 behavior. It adds:
authoritative persistent UUID-keyed dimension-scoped global faction territory represented as
bounded chunk cells (max 4,096/record; bounded 64x64 admin rectangles; overlap-safe/quarantined;
explicit admin commands only; political territory remains separate from protection claims) with
deterministic boundary extraction; active-settlement map markers (persisted center/name/faction/
category/stage; destroyed settlements excluded; rename/faction updates; neutral unaffiliated
support); a versioned server-to-client snapshot/delta protocol with dimension-aware maps, paged
CRC32 transfers, revision ordering, stale/duplicate/partial rejection and reconnect/resync
recovery; additive schema-14 persistence (`factionTerritories`, `mapRevision`, real
`migrateV13ToV14`); and optional client-only Xaero World Map 1.47.0 borders/tooltips and Minimap
26.6.0 third-party waypoint markers behind exact version gates, with no compile/runtime dependency
and no bundled All Rights Reserved code/assets. Acceptance evidence covers isolated Scenarios A-H,
no-Xaero/Minimap-only/World Map-only/both client profiles, live updates, preserved personal
waypoints, Nether separation, reconnect/clean restart and bounded 4,096-chunk pagination with
590/590 JUnit, 48/48 GameTests and 0-error/0-warning license validation; local evidence under
ignored `run/asset_pipeline/settlement_generation_2_5/`. See `docs/SETTLEMENT_GENERATION_2_5.md`
and `docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`. High-bank bridge hardening
remains NOT VERIFIED/deferred; Xaero support is exact-version and may need adapter updates for
future Xaero releases.

## Licensing policy (2026-12-16 migration)

Original New Frontiers source code and project software materials are licensed under
**GPL-3.0-or-later** (`LICENSE`, `LICENSES/GPL-3.0-or-later.txt`). Original project-owned creative
assets (including original building schematics/structure templates and original artwork if added)
are licensed under **CC-BY-SA-4.0** (`LICENSE-ASSETS`, `LICENSES/CC-BY-SA-4.0.txt`,
`docs/licensing/ASSET_ATTRIBUTION.md`). Distributed forks/derivative modifications must comply with
the applicable copyleft license and preserve notices/source/ShareAlike obligations; private
undistributed modifications do not trigger GPL source-distribution duties; commercial
redistribution is permitted under the applicable license conditions; the project owner does not
endorse unofficial forks/builds. Third-party dependencies/assets retain their own licenses
(`THIRD_PARTY_NOTICES.md`, `NOTICE`); unresolved-redistribution materials are quarantined outside
public distributions. See `docs/LICENSING_AND_PROVENANCE.md` and `docs/audits/LICENSE_MIGRATION_AUDIT.md`.


## Settlement Generation 2.6 faction armories and armed NPC combat

Generation 2.6 (2026-12-16) builds additively without changing the 2.5 cartography, 2.4
protection/lifecycle/conquest/economy, 2.3 construction/footpaths or default 34-structure
behaviour. Superb Warfare 0.8.9.2 is now a mandatory runtime dependency declared in NeoForge
metadata; it remains unbundled and uncopied. New code (`com.newfrontiers.armory`) provides physical
warehouse-backed faction stocks, 15-entry recipe-cost procurement debiting faction treasuries,
era/role loadouts with finite ammunition, reflective native SW gun control for `NpcEntity` using
its real `Capabilities.ItemHandler.ENTITY` armory inventory, hostile-mob NPC targeting, exact-once
territory-based weapon recovery with full-stack escrow, physical ammunition drops and deterministic
bounded personal-purse loot, plus schema-15 additive persistence. Acceptance: 596/596 JUnit,
52/52 GameTests, isolated fresh client/server scenarios, 5 screenshots, negative missing/unsupported/
API-missing dependency tests and 24,908-credit conserved supply audit. High-bank cliff bridge
hardening remains NOT VERIFIED/deferred. See `docs/SETTLEMENT_GENERATION_2_6.md` and
`docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md`.

## Settlement Generation 2.7 - NPC Daily Life & Work Schedules

Generation 2.7 adds server-authoritative NPC daily routines without changing 2.6.1 protection,
2.6 armories/firearms/combat, 2.5 cartography, 2.4 lifecycle/protection/economy, 2.3 construction/
footpaths or default 34-structure behavior. World day time drives morning/work/evening/night phases;
NPCs pathfind to legitimate completed settlement worksites within role/category capacity, return
to real reserved physical beds, and sleep via real bed blocks (`SLEEPING` pose, synced entity
data); no beds/buildings are fabricated and no chunks are force-loaded. Combat/emergency wakes or
interrupts routines immediately and resumes afterward; unsafe dimensions and bed shortages fall
back safely with persisted statuses. Schema 16 adds `npcSchedules` and `bedReservations`
additively with `migrateV15ToV16`, validation/quarantine and restart persistence. Diagnostics:
`/newfrontiers dailylife status|reconcile|inspect|reservations`; scheduler `dailylife:tick` is
bounded/configurable. Verification: 602/602 JUnit tests, 55/55 required GameTests, isolated fresh
runtime scenarios (day/work/evening/night, capacity, fewer/no beds, bed destruction/restore,
worksite destroy/unreachable/restore, combat interrupt/restoration, unsafe Nether fallback,
sleep/work/combat restart, real client + player bed occupancy, performance), 0-error/0-warning
license validation and JAR inspection. Local evidence under
`run/asset_pipeline/settlement_generation_2_7/`; details/limitations in
`docs/SETTLEMENT_GENERATION_2_7.md`. High-bank cliff bridge hardening remains NOT VERIFIED/deferred.

## Pre-Generation 2.8 Bridge Engineering Hardening

Completed the previously deferred high-bank/cliff bridge work without inventing a new numbered
generation: real original suspension bridge assets (timber/masonry/iron) loaded through the data
pack pipeline, terrain-aware bounded planning for steep/high-bank/ravine crossings integrated with
the existing footpath/road sitework pipeline, both-bank founded portal bridgeheads/anchors,
stiffened walkable deck with stairs for elevation changes, railings, cables and hangers, clean
rejection with no partial structures, and real NPC PathNavigation traversal. 616/616 JUnit,
56/56 required GameTests, licensing/build validation, fresh isolated-world real-client screenshots
and restart persistence verified. Details/limitations: `docs/PRE_2_8_BRIDGE_HARDENING.md`.
