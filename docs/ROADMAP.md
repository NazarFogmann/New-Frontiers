# Roadmap

**Baseline:** Phase 0 complete (foundation only)
**Target:** Minecraft 1.21.1, NeoForge 21.1.x, Java 21

The phase order below preserves every established requirement. Two sequencing recommendations are
explained in section 3; they change *when work starts*, not *what is delivered*.

## Phase 0 — Research, Environment Setup & Technical Foundation

**Status: COMPLETE**

Delivered:

- environment inspection and verified toolchain;
- NeoForge 21.1.268 project, Gradle 9.2.1 wrapper, Java 21;
- minimal mod entry point, config, server lifecycle, server-only clock, integration detection;
- build, client, dedicated server, Create-present, SW-present and co-install load tests;
- architecture, persistence, simulation, dependency and licensing documentation;
- Git repository and verified bundle backup.

Exit criteria: build and launch foundation verified; optional mods not required; all research
questions answered or explicitly blocked.

## Phase 1 — Settlement Prototype

**Status: COMPLETE**

Delivered:

- `NewFrontiersWorldData` (`SavedData`, schema 1) in the overworld;
- immutable `SettlementRecord` with UUID, name, culture, faction, dimension, exact centre, stage,
  population and founded tick;
- schema validation, per-record quarantine and read-only protection for future/malformed data;
- debug commands: create, list, inspect, delete;
- bounded `SimulationScheduler` skeleton with deterministic ordering, budget, cancellation and
  keyed duplicate control;
- automated record/persistence/scheduler tests;
- dedicated-server restart and unloaded-chunk persistence verification.

Exit criteria were met. See `docs/PHASE_1_REPORT.md`.

## Phase 2 — NPC & Economy

**Status: COMPLETE (Phase 2 brief scope)**

Delivered:

- persistent `NpcRecord` identity, settlement association, life state, needs and profession placeholder;
- `newfrontiers:npc` physical representation with NPC UUID link, idempotent spawn/reconcile and
  duplicate handling;
- schema 2 with a tested 1→2 migration and pre-save backup;
- abstract stock ledger with reservations, atomic transactions and conservation tests;
- read-only physical inventory adapter; no physical↔abstract bridge;
- scheduler-driven production/consumption with no offline catch-up;
- NPC/stock/economy commands;
- restart, chunk-unload/reload, duplicate-spawn, orphan-entity, production and offline tests.

Deferred from the original roadmap sketch: supply/demand pricing, trade requests, and NPC work
behaviour. These require the profession/employment systems and belong to a later increment; they were
not part of the Phase 2 brief. See `docs/PHASE_2_REPORT.md`.
## Phase 3 — Factions & Cultures

**Status: COMPLETE**

Delivered:

- three political blocs and five distinct cultural profiles;
- data-driven bloc/culture/diplomacy definitions with validated atomic reload;
- explicit culture/bloc separation with Phase 2 `factionId` treated as the bloc id;
- settlement creation derives bloc from culture; explicit legacy faction validated;
- NPC creation inherits settlement culture/bloc;
- identity validation and diagnostics (valid, legacy-resolved, unknown, contradictory, unresolved);
- culture preference metadata and lookup API, without changing production/stock;
- persistent bloc diplomacy with schema 3, symmetric relations and safe reload precedence;
- administrative bloc/culture/diplomacy/identity/diagnostics commands;
- real schema 2 → 3 migration with backup and Phase 2 data preservation.

Explicitly out of Phase 3: trade/pricing, war/peace mechanics, alliances with effects, culture
conversion, immigration, construction, roads, railways, warfare. See `docs/PHASE_3_REPORT.md`.

## Phase 4 — Autonomous Settlements, Physical Construction & Factional Create Agriculture

**Status: COMPLETE** (Phase 4 scope; full autonomous crop cycle explicitly deferred)

Delivered:

- data-driven building definitions with validated reload and startup fallback;
- original deterministic JSON structure blueprints (no third-party NBT);
- bounded site selection over already-loaded chunks only;
- needs-driven settlement planner;
- persistent construction projects, queue, states, pause/resume/cancel and restart recovery;
- real physical staged construction from a real container, one block at a time;
- exact material accounting, failed-placement refunds and idempotent restart handling;
- schema 4 with real 3→4 migration and backup;
- three-bloc Create agricultural definitions (NWU, European, Chinese, Soviet) with real Create
  blocks and an isolated kinetic probe;
- farm state monitoring, physical output inspection and a safe collection path;
- 5 Minecraft GameTests and 152 unit tests;
- dedicated-server construction acceptance run and client schema-4 world load.

All four faction farms (NWU, European, Chinese, Soviet) were built, powered, operated, collected and
restart-tested live under the required Create + Superb Warfare + KFF profile. See
`docs/PHASE4_COMPLETION_REPORT.md`.

Remaining limitations (not Phase 4 acceptance failures):
## Phase 4 — Dynamic Settlements

Goals:

- needs model (food, housing, materials, security, infrastructure);
- project scoring and selection;
- building definitions: `.nbt` structure + JSON metadata (costs, jobs, capacity, constraints);
- site selection and terrain validation;
- autonomous construction queue with material reservation and worker assignment;
- staged block placement in bounded slices, with verification;
- settlement stage promotion rules.

Exit criteria:

- a settlement selects and builds a building without player approval;
- construction pauses/resumes safely across restarts;
- no unbounded block placement in a single tick;
- building definition validation covers missing files, bad NBT, impossible sites.

## Phase 5 — Diplomacy

**Status: COMPLETE** (Phase 5 scope; physical trade and military combat excluded)

Delivered:

- symmetric bloc relations preserved from Phase 3, with documented categories and event history;
- directional bloc-to-bloc reputation, independent from relations;
- structured agreements: trade treaties and alliances, with explicit lifecycle and centralized validation;
- trade-treaty resource permissions, expiry and termination, without physical trade;
- persistent diplomatic conflicts with ceasefire/resolution and a documented -10 activation penalty;
- multilateral alliances as the canonical agreement type, with join/leave/dissolution;
- bounded diplomatic history (512 events);
- schema 5 with real 4→5 migration and backup;
- administrative commands for all Phase 5 objects;
- unit tests, GameTests, dedicated-server and client verification.

Explicitly not delivered in Phase 5: physical trade delivery, caravans, railway cargo, war
simulation, troops, weapons, Superb Warfare combat integration, and player-facing diplomacy GUI.
See `PHASE5_DIPLOMACY.md` and `PHASE5_TEST_MATRIX.md`.

## Phase 6 — Waypoint & Logistics Core

**Status: COMPLETE** (Phase 6 scope; physical transport excluded)

Delivered:

- persistent logical waypoint registry with validation, duplicate detection, settlement references,
  enable/disable and dependency-safe removal;
- transport-independent network graph with explicit directed/bidirectional edges, logical modes,
  cost, optional capacity/travel-time/restriction metadata, duplicate detection and cross-dimension
  rejection;
- deterministic Dijkstra route planning with mode filtering, disabled-node/edge filtering, bounded
  hops, cycle handling, unreachable results and no chunk/entity/inventory work;
- persistent logistics requests with separate requested/reserved/dispatched/delivered/remaining
  quantities and an explicit validated state machine;
- bounded logistics planning against the network and bounded expiry;
- a documented transport adapter boundary with no default adapter and no Create dependency;
- schema 6 with real 5 → 6 migration and backup;
- administrative commands, unit tests, GameTests, dedicated-server and client verification.

Explicitly not delivered in Phase 6: physical cargo transport, inventory or stock movement, capacity
reservation, delivery confirmation, caravans, Create railway integration, stations, autonomous
infrastructure, NPC logistics AI, diplomacy-gated transport and a GUI.

Deferred to Phase 7: physical road/corridor construction and road caravan behaviour.
Deferred to Phase 8: Create station/train integration and the Create read-only spike.
Deferred to Phase 9: background optimisation and large-scale graph performance work.

Exit criteria met:

- a logical route can be found, filtered, blocked by disabled nodes/edges, and replanned;
- directed and bidirectional connections are represented and tested;
- requests remain undelivered until a future adapter provides verified evidence;
- schema 5 data survives migration and restart.

## Phase 7 — Autonomous Infrastructure

**Status: COMPLETE** (Phase 7 scope; advanced terrain/infrastructure deferred)

Delivered:

- data-driven infrastructure definitions with validation, material derivation, waypoint/network/
  container/functional metadata and safe reload;
- deterministic need evaluation for road, storage and production categories;
- deduplicated autonomous project generation with active-project caps and visible blocked/retry states;
- bounded, deterministic site selection reusing the Phase 4 selector with no chunk force-loading and
  no player-block replacement;
- explicit persisted project lifecycle with pending-operation crash journal;
- real local-container material accounting with exact extraction, refund and no abstract stock mutation;
- persist/conflict-safe administrative worker assignment and release;
- real block placement for packed roads, storage depots and workshops;
- full post-construction block-state, container and functional validation before registration;
- persistent operational/damaged/decommissioned infrastructure records;
- waypoint registration and verified road connection creation only after physical validation;
- schema 7 with real 6 → 7 migration and backup;
- administrative commands, unit tests, GameTests, dedicated-server and client verification.

Explicitly not delivered in Phase 7: bridges, tunnels, multi-segment roads, stations, railways,
Create integration, road caravans, visible NPC builders, terrain flattening, automatic repair,
continuous damage scans, infrastructure upgrades, workshop production simulation and a GUI.

Deferred to Phase 8: Create station/train integration and the Create read-only spike.
Deferred to Phase 9: background optimisation and large-scale infrastructure performance work.

Exit criteria met for the scoped catalog:

- a settlement autonomously produces a physically validated road segment with verified waypoints and
  a road connection;
- storage and production structures are physically constructed and validated before registration;
- projects remain visible and retryable when sites, materials or workers are unavailable;
- completed records persist across restart and can be revalidated or decommissioned;
- schema 6 data survives migration and restart.

## Phase 8 — Create Railway Integration

**Status: COMPLETE** (final checkpoint `phase-8-final`, bundle `newfrontiers-phase8-final.bundle`)

Delivered:

- bounded terrain-aware route planning with direct, detour, bridge, tunnel and mixed alternatives;
- explicit short-bridge zero-cost policy and inspectable resource cost model with provenance checks;
- atomic funding reservations/consumption through the real stock ledger;
- persistent route decisions, segments, construction projects, crews and funding reservations;
- progressive real Create track placement with pending-operation recovery and graph verification;
- real station and package-port construction;
- real rolling-stock assembly from a versioned data-driven catalog;
- a physically assembled three-carriage locomotive + boxcar + tanker composition;
- real Create schedule installation/start, train movement, physical package loading/unloading and
  verified destination delivery;
- real Create 90-degree Bezier curve placement and endpoint connection verification;
- two-carriage locomotive + freight wagon assembly and physical delivery;
- physical short-bridge and tunnel construction GameTests, with the delivery train physically crossing
  the bridge and passing through the tunnel;
- bounded automatic station-site surveying with persisted candidates, scoring and rejection reasons;
- real Create schedule-conflict detection that preserves a player-modified schedule;
- ordered curved route geometry, automatic axis-aligned curve-compatible detours and a curved
  construction cursor with endpoint verification and recovery;
- dedicated-server operator-driven end-to-end physical delivery with exact inventory verification;
- restart during real transit with the same train, cargo, schedule and exactly-once delivery;
- schema 10 with real 7→8, 8→9 and 9→10 migrations and backups;
- commands, 331 unit tests and 37 required GameTests.

Verified by required Minecraft GameTests:

- autonomous construction of a real track segment;
- a complete physical delivery of 4 stone (order 42) from a source postbox to a destination postbox by
  a genuine Create train;
- automatic surveying and physical registration of a station;
- a three-carriage catalog composition;
- external Create schedule modification being detected and preserved;
- a real straight-curve-straight construction through the production cursor.

Verified on a real dedicated server:

- an operator-driven request -> stage -> dispatch -> physical arrival -> destination package
  verification workflow;
- a clean server stop while navigation was active and a restart that rediscovered the same train and
  completed exactly one physical delivery;
- a negative insufficient-cargo shipment that created no manifest or delivery record.

Later increments completed the remaining criteria on real dedicated servers:

- physical P-shaped terminal (Z-mirrored) with exactly one internal station service, forward balloon
  traversal and exit onto the outgoing leg using a dedicated exit station; both cargo legs verified;
- persistent server-wired station visit recorder (arrival, departure, real Create departure edge,
  idempotent polling, restart-safe);
- live-graph dispatch gate (`canApproachStation`): accepted and rejected dispatches on real servers;
- physical S-curve (two opposite quarter-circle arcs, 24-block middle straight, all joints valid) with
  cargo delivery;
- physical 64×48 oval network with a through-chord branch and a dead-end spur; direct B→C delivery,
  branch selection, and gate rejection of the invalid return from the spur;
- external production site (real furnace smelter and farm inventory) loaded and delivered by rail;
- genuine A→B→A and multi-settlement logistics across three settlements;
- restart during transit (including while chunks are unloaded) with exactly-once delivery;
- persistent settlement currency and deterministic live-graph operating tariffs
  (`20 + 1*distanceBlocks + 2*quantity` credits) with atomic, replay-safe reservation/settlement/refund;
- 435 unit tests (including later Phase 9 tests), 37 required GameTests, schema 10, clean-clone and
  bundle verification.

Runtime station retargeting is explicitly unsupported and not required by any Phase 8 workflow;
construction-time orientation is the supported path. Phase 9 started after `phase-8-final`.

## Phase 9 — Background World Simulation & Optimization

**Status: COMPLETE** (final checkpoint `phase-9-final`, bundle `newfrontiers-phase9-final.bundle`)

Delivered:

- `SettlementSimState` + `BackgroundSimulationService`: deterministic numeric production/consumption
  for unloaded settlements through the existing `StockLedger`/`ProductionRule`/`ProductionEngine`;
  round-robin batches, per-cycle transaction ids, no catch-up bursts, one-rule-per-pass limit;
- active/background mode from `ServerLevel.isLoaded` without loading chunks; transitions recorded and
  idempotent; farm-owning settlements suppress numeric rules while active;
- bounded `SimulationScheduler` with per-tick time budget, task cap, categories, failure isolation and
  workload metrics; `SimulationMetrics` for total tick avg/median/p95/worst, scheduler/background pass
  time, load/save and heap;
- persistent coalescing event queue with idempotent processing, bounded retries and `FAILED` parking;
- persistent virtual overland caravans with deterministic dispatch/arrival/refund transaction ids,
  trade-treaty checks, explicit cancel/fail and `RECOVERY_REQUIRED` retry; no entities, no chunks, no
  virtual trains;
- UUID-keyed non-physical player wallets (zero default, chained journals, persisted in world data)
  and atomic, replay-safe, authorization-gated transfers with settlement treasuries;
- additive world-data tags (`backgroundStates`, `simulationEvents`, `caravans`, `playerWallets`);
  Phase 8 saves load unchanged;
- dedicated-server evidence for unloaded production/consumption, transitions, caravan restart without
  offline progress, cancellation/failure refunds, wallet restart and kick/rejoin persistence, Phase 8
  save compatibility with a fresh P-terminal delivery, and 10/50/100-settlement measurements.

Exit criteria met: measured tick time, queue sizes, memory, save/load times and 10/50/100 workloads are
reported in `docs/PHASE9_BACKGROUND_SIMULATION.md`; no offline progress after restart; no permanent
chunk loading; no duplication in transitions; numeric budgets documented from measurements.
Remaining limitations are listed in that document (soft pass budget granularity, event handlers as
audit acknowledgements, no physical/abstract stock conversion, operator-level treasury authorization,
no banking/credit).

## Phase 10 - Superb Warfare Integration (COMPLETE)

Status: **COMPLETE (2026-12-14)**. See `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md` and
`docs/phases/PHASE_10_PLAN.md`, `PHASE_10_IMPLEMENTATION.md`, `PHASE_10_TEST_EVIDENCE.md`,
`PHASE_10_LIMITATIONS.md`.

Delivered goals:

- optional `MilitaryService` adapter (`SuperbWarfareAdapter` / `ReflectiveSuperbWarfareAdapter`);
- persistent organizations, real entity assets (ACTIVE/UNLOADED/DEAD), defense missions backed by
  existing `StockLedger` reservations/consumption, and bounded engagement history;
- real damage/kill observation through `ProjectileHitEvent$HitEntity` and `LivingDeathEvent`
  (with owner+configured-projectile attribution verified for SW 0.8.9.2);
- diplomacy-restricted strike planning (different blocs + active conflict; offensive execution
  explicitly refused);
- bounded scheduler integration (20-tick interval, military category) and metrics;
- licensing decision recorded before code: GPL/ARR SW handled via a reflective, no-link boundary;
- **phase addendum:** no new economic systems in Phase 10 (no production chains, price catalogs,
  marketplaces, procurement, new money or treasury charge). Supply uses existing settlement stock;
- safe fallback when Superb Warfare is absent (dependency metadata optional; dedicated-server
  verified with the SW jar removed).

Exit criteria met:

- core works with SW absent (dedicated server: SW optional, bridge inactive, clear unavailable
  messages, settlement/economy/mission persistence intact);
- SW present loads and military features activate (real `superbwarfare:hpj_11` spawned, fired real
  `small_cannon_shell` projectiles and killed a real creeper; mission completed with observed
  hit/kill counters);
- combat tests pass within budget (446 unit tests, 40 required GameTests, dedicated runs;
  military pass typical 0.14-0.6 ms, worst 3.3-4.0 ms during startup/chunk activity);
- licence position explicit and compliant (no SW code/assets linked or bundled).

Remaining explicit limitations are in `docs/phases/PHASE_10_LIMITATIONS.md` (online owner required by
SW; SW vehicle self chunk-loading ticket; `ShootEvent` not posted by turrets; strike execution
planning-only; no NPC arming/ammo procurement).

### Future economic/military-market requirements (Phase 11+ input)

Phase 10 creates no new economy. A later phase that introduces military procurement must:

- keep vanilla production chains as the source of physical items;
- sell finished Superb Warfare items for existing virtual currency at explicit, data-driven prices,
  delivering real physical items/entities with provenance and recorded deductions;
- derive demand from settlement-specific needs/organizations rather than a global flat catalog;
- enforce bounded budgets and non-negative balances;
- maintain monetary stability, auditable replay-safe journals, and bounded sinks/faucets;
- avoid double-counting between virtual stock ledgers and physical deliveries.

## Phase 11 - World Simulation & Expansion (COMPLETE)

Status: **COMPLETE (2026-12-14)**. See `docs/phases/PHASE_11_PLAN.md`,
`PHASE_11_IMPLEMENTATION.md`, `PHASE_11_TEST_EVIDENCE.md`, `PHASE_11_LIMITATIONS.md`,
`PHASE_11_REPORT.md`, `docs/assets/BUILDING_ASSET_CATALOG.md` and
`docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md`.

Delivered:

- `com.newfrontiers.urban`: bounded terrain survey with unloaded-cell unknowns, 16-block physical
  gravel streets avoiding reserved parcels, parcel validation, blueprint + physical walkable road
  access BFS, occupancy/jobs, sourced and fallback definitions, real-material construction reuse;
- `com.newfrontiers.market`: explicit finished-items catalog (6 verified Superb Warfare ids),
  settlement-specific bounded offers, real physical raw-good trades, replay-safe finished-item
  purchases as treasury monetary sinks with real physical delivery/refund, wallet/treasury
  separation, monetary report, bounded auto-procurement;
- `com.newfrontiers.regional`: grounded growth/stages/specialization, idempotent abstract migration
  with resident identity transfer/unique naming, physical 3x3 oak + campfire founding camp with
  real materials, bounded grounded events and restricted auto-settlement;
- `com.newfrontiers.warfare`: Phase 5 diplomacy-only hostility, real NPC-vs-NPC melee, friendly-fire
  guard, observed damage/kill/casualty records, SW turret scoreboard-team target bridge, observed
  turret ammo decrease records, ceasefire handling and restart persistence;
- external building asset pipeline: Chrome MCP research of Bloxelizer + Planet Minecraft NBT +
  PhantomMarket, passive NBT/Litematica/Sponge converter with rotation/crop/prefilled checks,
  external datapack import (unclear-license assets not bundled), dedicated physical build/state/
  access/material/restart verification of three actual sourced schematics;
- additive schema-10 persistence and quarantine, 466 unit tests, 44/44 required GameTests,
  dedicated market/regional/warfare and sourced-asset scenarios, no-SW dedicated fallback,
  10/50/100 synthetic bounded-pass measurements, docs and clean-clone/backup bundle.

Exit criteria:

- a long-running world remains stable and performant (bounded passes; synthetic 10/50/100 checks
  documented with world-null caveats in `PHASE_11_LIMITATIONS.md`);
- external/datapack content can add building definitions without Java changes;
- additive schema-10 saves load unchanged and restart persistence verified.

Phase 12 has not been started.

## 3. Recommended sequencing changes

### 3.1 Start the scheduler in Phase 1, finish it in Phase 9

**Recommendation:** implement a minimal `SimulationScheduler` in Phase 1 and use it for every
periodic system from then on. Keep Phase 9 as hardening, scale and optimization.

**Reason:** retrofitting event-driven scheduling after NPCs, economy, construction and logistics
exist would require rewriting all update loops. The Design Bible explicitly requires bounded
updates; starting with the scheduler avoids accumulating per-tick code.

### 3.2 Add a read-only Create spike to Phase 6

**Recommendation:** at the end of Phase 6, detect trains/stations and read schedules in a test world.
Do not implement freight yet.

**Reason:** Create has no formal API and no delivery events. Discovering a blocker early (for example
cargo inventory initialisation) allows the logistics design to adapt before Phase 7/8 construction
work depends on it.

### 3.3 Keep Phase 9 after Phase 8 but design for scale from Phase 1

**Recommendation:** do not defer the tier model and ledger invariants; they are architectural, not
optimizations. Phase 9 measures and tunes them.

**Reason:** 100-settlement support cannot be bolted on after the fact, but premature optimization is
also harmful. The middle path is correct-by-design data structures plus measurement later.

## 4. Cross-phase quality gates

Every phase must produce:

- a phase report with environment, commits, tests and honest PASS/FAIL/BLOCKED/NOT VERIFIED;
- build + dedicated server + client verification where applicable;
- updated documentation and dependency matrix;
- a Git commit and backup;
- no regression in optional-mod absence tests;
- no unverified claim of gameplay success.

## 5. Major dependencies between phases

```
1 Settlement
  ├── 2 NPC & Economy
  │     ├── 3 Cultures
  │     │     └── 4 Dynamic Settlements
  │     └── 5 Diplomacy
  ├── 6 Waypoint & Logistics ── 7 Infrastructure ── 8 Create Rail
  └── 9 Background Simulation (hardening) ── 10 Military ── 11 Expansion
```

Phase 4 depends on building definitions and economy; Phase 8 depends on stations from Phase 6/7 and
on the Create spike. Phase 10 depends on the licensing decision.

## 6. Not planned for any phase without explicit approval

- virtual trains or timer-based rail delivery;
- permanent chunk loading for settlements;
- offline simulation;
- mandatory Create or Superb Warfare;
- copying Millénaire code/assets;
- weakening the five-culture/three-bloc model.
