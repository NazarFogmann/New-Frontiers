# Roadmap

**Current status (2026-12-15): Phases 0–12 are COMPLETE for their documented/approved scopes.
Phase 13 has NOT started.**
**Target:** Minecraft 1.21.1, NeoForge 21.1.268 (21.1.x line), Java 21.
**World schema:** 10; Phase 8–11 state is stored in additive tags.

The phase numbering and names below preserve the established roadmap. Completed phases are
summarized by delivered capabilities; future work is kept separate.

## Completed phases

### Phase 0 — Research, Environment Setup & Technical Foundation
**Status: COMPLETE**

Verified toolchain and build/run foundation (NeoForge 21.1.268, Gradle 9.2.1 wrapper, Java 21),
mod entry point, config, server lifecycle, server-only clock, integration detection, persistence
and simulation designs, dependency/licensing research, and Git/bundle backups.

### Phase 1 — Settlement Prototype
**Status: COMPLETE**

Authoritative overworld `SavedData` settlement records, validation/quarantine, schema handling,
bounded `SimulationScheduler`, and settlement create/list/inspect/delete commands.

### Phase 2 — NPC & Economy
**Status: COMPLETE**

Durable NPC identity separate from entity representation, active/unloaded/dead reconciliation
without force-loading, abstract stock ledger with reservations/transaction idempotence, production
rules, and inspection/debug commands.

### Phase 3 — Factions & Cultures
**Status: COMPLETE**

Three political blocs and five cultural branches as validated reloadable data, settlement/NPC
identity rules, symmetric bloc relations, and diagnostics.

### Phase 4 — Autonomous Settlements, Physical Construction & Factional Create Agriculture
**Status: COMPLETE** (documented Phase 4 scope; full autonomous crop cycle explicitly deferred)

Data-driven building definitions, planner/construction state machine, real-container material
extraction/refunds, physical block placement via staged execution, building instances, farm
monitoring and four Create-powered faction farm definitions. No free items or abstract-ledger
substitution for construction materials.

### Phase 5 — Diplomacy
**Status: COMPLETE** (documented Phase 5 scope)

Directional reputation, trade agreements, multilateral alliances, conflicts/ceasefires,
diplomatic history and reloadable defaults. Phase 5 diplomacy is the sole source of hostility for
Phase 11 warfare.

### Phase 6 — Waypoint & Logistics Core
**Status: COMPLETE** (core logical graph/request scope)

Logical waypoints, directed/bidirectional network connections, route planning, route snapshots and
logistics request state machine; a planned route is not a physical delivery.

### Phase 7 — Autonomous Infrastructure
**Status: COMPLETE** (documented Phase 7 scope)

Data-driven infrastructure definitions, need evaluation, project/material/block validation,
workers as administrative assignments and persistent infrastructure records.

### Phase 8 — Create Railway Integration
**Status: COMPLETE** (checkpoint `phase-8-final`)

Real Create trains, stations, schedules and physical packages; P-terminal turnaround,
S-curve/junction/branch networks, external production-site and multi-settlement logistics,
persistent station visits, live-graph reachability gate, restart recovery, settlement currency and
live-graph operating tariffs. No virtual trains or timer-based rail delivery.

### Phase 9 — Background World Simulation & Optimization
**Status: COMPLETE** (checkpoint `phase-9-final`)

Deterministic numeric production/consumption for unloaded settlements through the existing
ledger/production rules; active/background mode observed with `ServerLevel.isLoaded` without
loading chunks; bounded scheduler metrics/budgets; persistent coalescing event queue; provenance-
safe virtual overland caravans; UUID-keyed player wallets separated from settlement treasuries;
no offline progress. 10/50/100-settlement workloads were measured.

### Phase 10 — Superb Warfare Integration
**Status: COMPLETE** (checkpoint `phase-10-final`)

Persistent military organizations, real-entity asset references with
`ACTIVE`/`UNLOADED`/`DEAD` reconciliation, supply-backed defense missions using the existing
`StockLedger` (no new economy), diplomacy-restricted planning-only strike plans, reflective
Superb Warfare 0.8.9.2 adapter/event bridge, observed real combat, additive schema-10 tags, and
graceful fallback when Superb Warfare is absent. Real `superbwarfare:hpj_11` projectile hits/kills
were verified against a real hostile entity on a dedicated server. Offensive strike execution,
NPC arming and vehicle AI remain outside Phase 10 scope.

### Phase 11 — World Simulation & Expansion
**Status: COMPLETE** (checkpoint `phase-11-final`; detailed local reports under
`docs/phases/PHASE_11_*`, local asset catalogs under `docs/assets/`, evidence under
`docs/evidence/phase11_*` — retained locally, not committed)

Delivered capabilities:

- **Urban development (`com.newfrontiers.urban`):** bounded chunk-safe survey with unloaded/unknown
  distinction; physical 16-block horizontal gravel street segments on 20-block z-spacing avoiding
  reserved parcels/buildings/projects; parcel validation; blueprint and physical walkable
  entrance-to-street BFS; occupancy/jobs; construction via the real Phase 4 executor/material
  store.
- **Markets and monetary controls (`com.newfrontiers.market`):** explicit six-item finished Superb
  Warfare catalog with bounded price bounds; settlement-specific bounded physical offers; real
  raw-good trades from player inventory into physical market stock; replay-safe treasury-financed
  finished-item purchases that deliver real physical items without consuming raw crafting
  materials; physical delivery verification and single refund; tracked treasury monetary sinks;
  wallet/treasury separation; monetary report; bounded military auto-procurement. No complete
  economic equilibrium or anti-inflation guarantee is claimed.
- **Regional simulation (`com.newfrontiers.regional`):** grounded growth/stage/specialization
  conditions; idempotent abstract migration with no entity teleport; NPC identity transfer/unique
  naming; physical 3×3 oak-plank + campfire founding camp from real materials; bounded grounded
  events; restricted auto-settlement.
- **Faction warfare (`com.newfrontiers.warfare`):** Phase 5 diplomacy-only hostility; real
  NPC-versus-NPC melee with diplomacy-filtered targets; friendly-fire prevention; observed
  damage/kill/casualty records; Superb Warfare turret scoreboard-team bridge; ceasefire team
  cleanup; observed turret ammo decrease records; persisted restart recovery.
- **External building assets:** Chrome MCP inspection of Bloxelizer, Planet Minecraft NBT and
  PhantomMarket; passive `tools/schematic_convert.py` supporting Litematica, Sponge `.schem` and
  vanilla structure `.nbt` with rotation/crop/prefilled-inventory rejection; external datapack
  import; three actual sourced schematics converted and physically verified on a dedicated server
  (two house definitions and one small workshop/residence). Storage, commercial, civic and
  military buildings remain original custom fallback definitions. Unclear-license assets are not
  bundled.
- **Persistence/tests:** additive schema-10 stores with quarantine; 466 unit tests and 44/44
  required GameTests passed; dedicated measured scenarios for sourced assets, urban persistence,
  market trades/purchases/replay, regional growth/migration/founding, real combat and no-SW
  fallback; synthetic 10/50/100 bounded-pass smoke check (not normal-tick world profiling).

Explicit Phase 11 limitations: final-version physical `AMMO_CONSUMED` capture is unit-tested only;
Superb Warfare turret AI still prioritizes vanilla hostile mobs over NPC targets; some Bloxelizer
exports did not complete; sourced assets do not cover storage/commercial/civic/military categories;
performance measurements are synthetic bounded-pass overhead only. See local
`docs/phases/PHASE_11_LIMITATIONS.md` for the complete disclosure.

## Completed phases

### Phase 12 - Civilization Operations, System Integration & Long-Term World Reliability
**Status: COMPLETE** for approved scope (explicit deferred scope/nonblocking limitations remain;
Phase 13 not started)

Delivered:
- bounded `CivilizationOperationsService` coordinating bread shortages with real stock surplus,
  enabled waypoint road/abstract logical routes, Phase 5 diplomacy/trade treaties/active conflict
  blocking, existing virtual caravan ledger dispatch, persisted cooldown and bounded operations
  events; read-only `/newfrontiers operations|diagnostics operations` blocker diagnostics;
- `CaravanService` active-conflict dispatch denial and in-transit fail/refund-once on hostile
  routes; ceasefire reopens trade;
- bounded urban planning caps/failure cooldown; `SimulationMetrics` p99 tick metric;
- 491 unit tests (including operations coordinator, deterministic economic profile, multi-source
  reservation/rollback/restart/competition and max-stage planner tests), 46/46 required GameTests,
  clean-copy build/test/GameTests pass (Phase 12 baseline), dedicated three-settlement
  supply/war/refund/ceasefire/restart scenario, dedicated normal-tick profiling at 10/50/100
  seeded background settlements plus a small loaded active-world profile.

Explicit nonblocking limitations/deferred scope: no physical multimodal caravan↔rail/market
transfer or automated Create train/cargo dispatch (Create owns physical trains/schedules/cargo;
no safe schedule-preserving automation API assumed); no terrain/rail capacity/tariff/threat-based
mode comparison or mid-transit rerouting beyond war failure; no simultaneous active-workload
10/50/100 profiling; full economic equilibrium/anti-inflation proof not claimed; Phase 8–11
physical Create/SW scenarios not all re-executed (automated regression tests pass, integrations
unchanged); diagnostics/backoff bounded and documented. Detailed local Phase 12 reports/evidence
remain ignored by Git (`docs/phases/PHASE_12_*`, `docs/evidence/phase12_*`).

## Future work - NOT STARTED

### Phase 13
**Status: NOT STARTED**

Phase 13 has not been started. No Phase 13 implementation scope is defined here.

Potential future work may include broader sourced building-category coverage (storage, commercial,
civic, military), additional external asset imports with explicit permissions, and richer economic
balancing/measurement. These are ideas only; none are implemented.

## Cross-phase engineering rules

- Server is authoritative; world state, inventories, entities and combat are verified in the real
  world rather than fabricated.
- No offline progress, no settlement chunk force-loading, no virtual trains, no timer-based rail
  delivery, and no free items.
- Bounded scheduler work, idempotent UUID/reference-journal operations, and additive schema
  evolution with malformed-record quarantine.
- Create, Kotlin for Forge and Superb Warfare 0.8.9.2 remain required runtime dependencies in the
  2.6 profile; no Superb Warfare code/assets are copied or bundled.
- Historical phase tags and backup bundles are preserved; Phase 12 is complete for approved scope
  and no Phase 13 work begins without an explicit new mission.


## Post-Phase-12 mission ? Settlement Generation 2.1 (default generation path)
**Status: IMPLEMENTED / REAL-GAME VERIFIED for default creation, 30/30 main construction, barn/warehouse, roads, perimeter, sitework materials and restart; PARTIALLY VERIFIED / BLOCKED as documented.**

- Normal `newfrontiers settlement create` now runs Generation 2 default planning (full 30 main + barn + 3 production reserved capacity, organic terrain-aware envelope, fixed anchor search, explicit infeasibility without shrinkage). `settlement createlegacy` is the explicit compatibility path; Gen2 settlements block legacy layout generators.
- Terrain hardening: 12-scenario deterministic matrix, measured vegetation/obstruction clearing, configurable `maxSiteworkOps` (48k default), unloaded-chunk safety, fixed-anchor preflight.
- Physical acceptance world built 30/30 main buildings, barn/warehouse, roads and perimeter, plus one real compatible Create production facility (`nwu_frontier_farm`); saved-Anvil audit passed 0 mismatches for 21,290 building blocks, 2,864 road cells and 1,568 wall cells; material ledger exact 30,486 delivered/consumed.
- **Blocked/known limitations:** production plots 2 and 3 are BLOCKED (no compatible non-duplicate Create production definitions for the settlement culture/bloc; placeholders remain reserved and `buildplot` refuses them); live farm production output not verified; dedicated-server GameTests report 46 run / 2 pre-existing required failures (recorded separately from 537/537 JUnit pass); real stony-peaks full build and rolling physical preparation not re-executed in 2.1 world; deep bridges synthetic-verified only in this acceptance plan.
- Evidence and handoff: local ignored `run/asset_pipeline/settlement_generation_2_1/` reports/logs/screenshots/backups.

## Post-Phase-12 mission ? Settlement Generation 2.2 (production infrastructure & reliability closure)
**Status: COMPLETE for the 2.2 mission scope (historical 2.1 limitations superseded where listed).**

- Production catalogue: three unique authority definitions for NWU acceptance (`nwu_frontier_farm` v2, `nwu_frontier_aggregate_mill`, `nwu_frontier_clay_works`); loader validates farm offsets/required/expected metadata and rejects duplicate production structure assets; `gen_shared_port_warehouse` added to shipped source catalogue for fresh default warehouses.
- Operational verification: all three facilities physically constructed via the normal Generation 2 pipeline, powered by real water wheels/Create 6.0.10 networks, processed controlled physical inputs into exact physical outputs, collected into the physical warehouse container, and verified across clean restart with no duplication. Fixed rotated farm offsets and Create capability chunk-persistence marking; added contained water basins.
- Reliability: both 2.1 legacy GameTests fixed at fixture level without weakening assertions; final isolated fresh-world GameTest run 46/46 passed; JUnit 541/541 passed.
- Terrain: stony-peaks (anchor 2357,105,-1865) and rolling-meadow settlements physically prepared and fully built 34/34 structures each; added entrance-apron hardening, strict-center/lenient-side adaptation, clear-before-fill sitework ordering; audits 0 mismatches, 0 water leaks.
- Performance: eight bounded scenarios measured (idle, one active settlement, full-footprint preparation, progressive construction, three-settlement background simulation, radius-96 terrain analysis, restart reconciliation, fully constructed settlement), with true tick-work MSPT sampling added to `SimulationMetrics`.
- Evidence and handoff: ignored `run/asset_pipeline/settlement_generation_2_2/` reports/logs/screenshots/physical audits/material ledgers and verified backup bundle; summary in `docs/SETTLEMENT_GENERATION_2_2.md`.

## Post-Phase-12 mission — Settlement Generation 2.3 (bridge correction, facility/preset expansion & persistent footpaths)
**Status: COMPLETE for the 2.3 mission scope.**

- Bridge/walkability correction: shared bridge deck elevation, dry deck/approaches, direct support under every bridge deck cell, piers at endpoints/every third span row, `RoadWalkabilityValidator` bidirectional dry/continuous/supported checks, regression tests, and physical audit of the Gen2.2 submerged-deck defect.
- Production expansion (outside default catalogue, preserves default 30+3 main/production sequence): `nwu_frontier_flint_works` (gravel->flint), `nwu_frontier_sand_mill` (sandstone->sand), `nwu_frontier_terracotta_mill` (terracotta->red_sand), all real Create 6.0.10 millstone recipes with vanilla outputs, unique structures and required Create metadata; physically built in `NF_Settlement_Gen23_Uneven`, processed controlled physical inputs, collected into the physical warehouse chest, verified exact single-copy restart and physical leftover inventory.
- Structural/site presets: four mines (`mine_iron_preindustrial`, `mine_iron_industrial`, `mine_coal_preindustrial`, `mine_coal_industrial`), two observation towers (`observation_tower_preindustrial`, `observation_tower_industrial`) and two outposts (`outpost_preindustrial`, `outpost_industrial`). Mines require actual loaded-chunk target ore at placement (`MineSiteSurvey`/`minesurvey`) and contain no ore blocks/extraction claims; towers/outposts are structure presets only with no population/garrison/patrol claims. All eight physically built in Scenario A with 0 restricted blocks.
- Persistent inter-settlement footpaths: `newfrontiers footpath plan|list|inspect|build|reconcile`, deterministic stable route IDs, deterministic per-dimension MST network planning, compact 1-wide `minecraft:dirt_path` routes, oak-stair elevation transitions, dry supported bridge decks and pier shafts, obstruction clearing, additive schema-12 `footpaths` persistence, normal warehouse material flow, idempotent build/reconciliation/restart. Accepted in fresh water-crossing worlds: `NF_Settlement_Gen23_Water` (natural shallow water crossing) and `NF_Settlement_Gen23_Bridge` (deep-water 8-cell bridge with 4 pier shafts, dry landings and road-connected endpoints, valid saved-Anvil audit and restart/json idempotency); plus isolated-world setup disclosures in `docs/SETTLEMENT_GENERATION_2_3.md`.
- Verification: JUnit 570/570, required GameTests 46/46, saved-Anvil Scenario A physical audit (all 11 assets; 0 restricted blocks; production outputs single copy flint/sand/red_sand=8 each; leftover 558 cobble physically accounted in staging chest), route/mine surveys, screenshots under `run/asset_pipeline/settlement_generation_2_3/reports/screenshots/`, license validation and JAR inspection.
- Evidence and handoff: ignored `run/asset_pipeline/settlement_generation_2_3/` reports/logs/screenshots/physical audits/material ledgers, `docs/SETTLEMENT_GENERATION_2_3.md`, and verified local backup bundle.
- **Known limitations (NOT fixed in 2.3):** footpath deep-water bridge acceptance uses low-bank water crossing (deck at water surface-relative channel); cliff-height bank deck ramping is not generalized/verified. Scenario C deepened the isolated river channel for deep-water test coverage; isolated setup also cleared natural sweet_berry_bush flora and some stale footpath-build conflicts as disclosed in the 2.3 doc. Scenario A built the full sitework footprint, barn/warehouse, 3 existing production and all 11 new structures, but did not re-build all 30 main residential/civic plots in that world (default catalogue/capacity unchanged; 2.1/2.2 full-build evidence remains historical).

## Generation 2.4 — settlement protection, extinction lifecycle, conquest transfer and optional WorldEdit adapter (COMPLETE)
**Status: COMPLETE for the 2.4 mission scope; high-bank bridge hardening remains NOT VERIFIED/deferred.**

- Native server-authoritative chunk-indexed protection (`com.newfrontiers.protection`): claims from active settlement lifecycle, territory polygons, persisted blueprint envelopes, buildings, projects, farms, warehouse/containers and footpaths; owner/faction/explicit persisted admin bypass authorization; NeoForge guards for break/place/right-click/entity/explosion/piston/lava/trample/tool/command; failed placement refund + inventory resync; ordinary unprotected terrain remains editable.
- Authoritative population extinction (`com.newfrontiers.lifecycle`): persisted `NpcRecord` identities/lifecycles, durable founder/legacy identities, malformed/quarantined record blocking, unloaded/partial/restart safety.
- Durable destruction lifecycle: `ELIGIBLE -> PREPARED -> SETTLEMENT_FINALIZED -> TERRITORY_RELEASED -> BALANCE_TRANSFERRED -> COMPLETED`, deterministic tx IDs/references, tariff reservation release, historical record/building preservation, active claim/territory release, exact-once source debit and player/faction/neutral-estate credit, bounded conquest estate accounts and total currency supply conservation.
- Optional reflection-only WorldEdit 7.3.8 adapter: absent-safe/version-gated/fail-safe, `EditSessionEvent`/`Extent` proxy blocking unauthorized protected mutations before dispatch, authorized admin/console support, no dependency or bundled external jar.
- Schema 13 additive persistence with real schema-12->13 legacy migration and quarantine behavior.
- Verification: JUnit 579/579, GameTests 46/46, license/JAR validation, Scenario A real-client protection + saved-Anvil audit, Scenario B/C/D/F lifecycle/quarantine/quarantine-blocked extinction evidence, Scenario E dedicated-server restart at all five boundaries, Scenario G isolated WorldEdit runtime matrix; local evidence under `run/asset_pipeline/settlement_generation_2_4/`.
- Evidence and handoff: `docs/SETTLEMENT_GENERATION_2_4.md`, `docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`, ignored reports/logs/screenshots and verified local backup bundle.

## Generation 2.5 — authoritative faction territory, settlement markers and optional Xaero map/minimap integration (COMPLETE)
**Status: COMPLETE for the 2.5 mission scope; high-bank bridge hardening remains NOT VERIFIED/deferred from 2.4.**

- Authoritative global faction territory (`com.newfrontiers.cartography`): persisted UUID-keyed, dimension-scoped, chunk-aligned cells (max 4,096/record), bounded rectangle creation (max 64x64 chunks), overlap-safe create/update/load with deterministic quarantine of malformed/conflicting records; political territory is separate from 2.4 protection claims; explicit admin commands only, no automatic territory fabrication.
- Settlement markers derived exclusively from persisted active settlement/lifecycle records: persisted center/dimension/name/faction/stage, neutral `newfrontiers:unaffiliated` support, deterministic bloc colors/symbols, destroyed/deleted exclusion, rename/faction update deltas, population-only no-op.
- Versioned map protocol (`MapNetwork`, `MapCodec`, `ClientMapCache`): dimension-aware snapshots/deltas, paged max-12,000-byte transfers with CRC32 and a 1 MiB encoded cap, bounded marker/territory/cell counts, revision ordering, stale/duplicate/partial rejection and resync requests, initial join snapshots and delta publication on `mapRevision`.
- Optional client-only Xaero integration (`com.newfrontiers.client.map`): exact version gates for Minimap 26.6.0 and World Map 1.47.0, absent/unsupported/init-failed fail-safe status, World Map runtime ASM highlighter subclass for faction border fills/outlines/tooltips with live invalidation, Minimap third-party waypoint origin preserving personal waypoints, dimension re-sync, and no compile/runtime dependency or bundled All Rights Reserved code/assets.
- Schema 14 additive persistence (`factionTerritories`, `mapRevision`, real `migrateV13ToV14` with backup-before-write and no territory fabrication).
- Verification: JUnit 590/590, required GameTests 48/48, dev/release license validation 0 errors/0 warnings, JAR inspection with no bundled third-party classes/jars; isolated-node server/client acceptance Scenarios A-H covering no-Xaero, Minimap-only, World Map-only, both-mod, sequential configurations, live marker/territory updates, personal waypoint preservation, reconnect/restart persistence, large bounded territory pagination/performance and Overworld/Nether separation; local evidence under `run/asset_pipeline/settlement_generation_2_5/`.
- Evidence and handoff: `docs/SETTLEMENT_GENERATION_2_5.md`, `docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`, ignored reports/logs/screenshots and verified local backup bundle. Xaero runtime support is exact-version and may require updates for future Xaero releases; high-bank cliff bridge hardening remains NOT VERIFIED/deferred.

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


## Generation 2.6 - Faction armories, procurement and armed NPC combat (COMPLETE)
**Status: COMPLETE for the 2.6 mission scope; high-bank bridge hardening remains NOT VERIFIED/deferred from 2.4.**

- Mandatory Superb Warfare 0.8.9.2 dependency metadata/range; real registered weapon/ammo IDs and
  isolated reflective native firing bridge; `Capabilities.ItemHandler.ENTITY` registration exposes
  the NPC's real armory inventory for SW reload consumption.
- Persistent physical warehouse stocks, 15-entry maintained recipe-cost procurement catalogue,
  exact-once treasury debit/delivery/reconciliation, finite ammo loadouts by era/role, deterministic
  preindustrial pistol cap, native firing/reload/out-of-ammo behaviour, hostile mobs targeting NPCs.
- Exact-once death transaction: controlling Generation 2.5 territory faction warehouse receives the
  actual weapon ItemStack/NBT; full/absent storage or unclaimed deaths retain durable full-stack
  escrow; carried ammunition drops as real items; deterministic 25-100% personal-purse money loot
  picks up exactly once via player wallet; total currency supply includes purses/pending loot.
- Schema 15 additive migration (`migrateV14ToV15`), five new validated armory stores with quarantine,
  bounded reconciliation. Acceptance: 596/596 JUnit, 52/52 GameTests, fresh isolated dedicated
  server + real client (5 screenshots), 24,908-credit conservation and negative dependency tests.
  See `docs/SETTLEMENT_GENERATION_2_6.md` and `docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md`.

## Generation 2.7 - NPC Daily Life & Work Schedules (COMPLETE)
**Status: COMPLETE for the 2.7 mission scope; high-bank bridge hardening remains NOT VERIFIED/deferred from 2.4.**

- Server-authoritative phase schedules from world day time (configurable morning/work/evening/night
  boundaries); real PathNavigation travel to completed settlement worksites with role/category and
  `workplace_jobs` capacity; daytime work/evening bed travel/night sleep.
- Real physical bed discovery within loaded completed building footprints plus bounded loaded home
  radius; canonical head reservations retained across wake/combat and released on death/removal/
  invalid/occupied/path failure; actual vanilla bed sleep only where `BedBlock.canSetSpawn` is true;
  safe `NO_BED`/`DIMENSION_UNSAFE`/`PATH_UNAVAILABLE` fallbacks; no bed fabrication or chunk
  force-loading.
- Combat/emergency override before routine tick (wake/interrupt, bounded hold, resume routine);
  2.6 native Superb Warfare firearm behavior preserved; synced entity routine state; bounded
  scheduler `dailylife:tick`, retry/backoff and bed cache.
- Schema 16 additive migration (`migrateV15ToV16`), validated/quarantined `npcSchedules` and
  `bedReservations` stores, restart persistence. Verification: 602/602 JUnit, 55/55 required
  GameTests, isolated runtime scenarios (including real client player bed occupancy, restart during
  sleep/work/combat, unsafe dimension, performance), license/JAR validation. See
  `docs/SETTLEMENT_GENERATION_2_7.md`.

## Generation 2.8 - Physical Caravan & Trade Security (COMPLETE)
**Status:** COMPLETE for the 2.8 mission scope; 2.7/2.6.1/2.6/2.4/2.5 preservation maintained.

- Real registered physical carrier entity with real `ItemStack` cargo container and normal
  PathNavigation along completed footpath/suspension-bridge routes (bounded road fallback);
  no teleport, virtual-only movement or chunk force-loading.
- Persistent trade shipments/routes/purses/incidents; canonical treasury debit escrow and
  exact-once delivery/refund/robbery transfer; `totalCurrencySupply()` includes caravan escrow.
- Real armory-issued NPC escorts (existing loadout/combat/routine integration, no free gear),
  hostile-faction NPC physical targeting/robbery with bounded cooldown and physical cargo/money
  loss, destruction/cancellation/recovery with stale-carrier duplicate protection.
- Schema 17 additive migration (`migrateV16ToV17`), validation/quarantine and settlement-removal
  cleanup; bounded scheduler/config/commands (`newfrontiers tradecaravan ...`); legacy virtual
  `caravan` remains unchanged.
- Verification: 623/623 JUnit, 59/59 required GameTests, dev/release licensing 0/0, JAR
  2,438,005 bytes/814 entries SHA-256 `CADAC4AC7923BDA4154AA243669537EB49BDBC332B676DAEC6942FD2652165F2`,
  isolated dedicated-server + real-client runtime evidence for bridge delivery with escorts,
  restart mid-transit, hostile robbery, clean physical robbery and missing-carrier recovery.
  See `docs/SETTLEMENT_GENERATION_2_8.md`.

## Pre-Generation 2.8 Bridge Engineering Hardening (COMPLETE)
**Status:** COMPLETE for the pre-2.8 bridge hardening scope; Generation 2.7 remains COMPLETE.**
Resolved the deferred high-bank/ravine/cliff bridge gap with original CC-BY-SA-4.0 timber/masonry/
iron suspension bridge assets (`data/newfrontiers/bridges/*.json`), a terrain-aware suspension
planner/generator integrated with the existing road route planner, footpath builder and normal
construction material/sitework pipeline, founded portal bridgeheads and anchor buttresses at both
banks, stiffened decks, railings, sagging cable/hanger systems and stair-resolved elevation
transitions. Rejection returns no partial operations and no force-loaded/unbuilt spans. Verified
by 616/616 JUnit (14 new suspension bridge tests), 56/56 required GameTests (including real NPC
PathNavigation crossing) and isolated fresh world `NF_Bridge_Hardening` with real client
screenshots and restart persistence. See `docs/PRE_2_8_BRIDGE_HARDENING.md`.
