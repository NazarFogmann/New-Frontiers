# Architecture

**Status:** Phase 10 implementation (COMPLETE). Phases 0-10 are complete for their defined scopes;
Phase 11 (World Simulation & Expansion) has not started. World schema 10 covers settlements, NPCs,
diplomacy/construction/farm/infrastructure state, the Phase 8 railway/currency/tariff/visit records,
the Phase 9 additive background-simulation, caravan and wallet stores, and the Phase 10 additive
military organization/asset/mission/engagement stores. Railway discovery, station/train association,
schedule ownership, physical package staging, delivery verification, the live reachability gate,
the P-terminal turnaround, S-curve, junction/branch network, external site and multi-settlement
logistics, persistent station visits, restart recovery and live-graph operating tariffs are
implemented and verified on dedicated servers. Phase 10 adds the persistent military domain, a
reflective Superb Warfare 0.8.9.2 adapter/event bridge and supply-backed defense missions using the
existing StockLedger (no new economy). See `docs/PHASE8_FINAL_REPORT.md`,
`docs/PHASE9_BACKGROUND_SIMULATION.md`, `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md` and
`docs/phases/PHASE_10_IMPLEMENTATION.md`.

## 1. Architectural principles

1. Server is authoritative; clients display and request.
2. Physical and abstract state are explicit and separate.
3. Settlement state never depends on loaded chunks.
4. Every long operation is budgeted, resumable and cancellable.
5. Railway movement is Create's responsibility; New Frontiers plans and verifies.
6. Integration boundaries are isolated; Create and Kotlin for Forge are required by the supported
   profile, while Superb Warfare is an optional military integration with a safe absent fallback.
7. Persistence is versioned and migration-aware.
8. No silent duplication at active/background transitions.

## 2. Build structure

The project uses **one Gradle module** with **package-level domain boundaries**:

```
com.newfrontiers
├── NewFrontiers                 mod entry point
├── core
│   ├── config                   ModConfigSpec
│   ├── server                   lifecycle glue
│   ├── simulation               server-only clock, bounded scheduler, workload metrics
│   ├── persistence              SavedData (schema 10), additive Phase 8/9 stores, migrations
│   └── commands                 /newfrontiers command tree
├── settlement                   identity, stage, population
├── npc                          durable identity, role, active representation
├── culture                      blocs, branches, profiles, content keys
├── economy                      stock ledger, production, settlement currency, player wallets
├── construction                 definitions, sites, queues, staged execution, farms
├── logistics                    waypoint graph, network, routes, requests
├── infrastructure               autonomous infrastructure projects and records
├── politics / diplomacy         relations, treaties, conflicts, cultural registry
├── railway                      station/train/route/construction/cargo/tariff services + Create adapter
├── background                   Phase 9 background settlement simulation and event queue
├── caravan                      Phase 9 virtual overland caravans
├── military                   Phase 10 organizations, assets, missions, reflective SW adapter/events
└── integration                  Create/Superb Warfare detection and isolated adapters
```

Why not multi-module now: NeoForge mods ship as one jar; a multi-module build adds configuration
cost with no runtime benefit at this size. The boundaries are enforced by:

- package-private implementation classes;
- public interfaces in the domain package;
- optional adapters isolated and loaded reflectively;
- an architecture test (later) that forbids imports from `integration.*` into domain packages.

If Superb Warfare integration later requires a separately licensed artifact (GPL isolation), the
`integration/superbwarfare` package can be extracted into its own Gradle subproject without changing
the core.

## 3. Core module

| Component | Responsibility |
|---|---|
| `NewFrontiers` | Mod entry, config registration, listener wiring |
| `NewFrontiersConfig` | Diagnostics, scheduler budget/queue/task cap, Phase 9 background and caravan settings |
| `ServerLifecycle` | Attach/detach logging, clock, scheduler, registries and Phase 9/10 runtime lifecycle |
| `SimulationClock` | Session tick counter; never wall-clock; resets on start |
| `SimulationScheduler` | Bounded, deterministic, cancellable task queue; per-tick budget and task cap; categories and metrics |
| `SimulationMetrics` | Tick avg/median/p95/worst, scheduler/background/load/save timings, heap, save count |
| `NewFrontiersWorldData` | Overworld SavedData, schema 10, additive Phase 8/9/10 stores, quarantine, read-only safety |
| `SettlementService` | Server-side facade, creation/deletion, dirty tracking |

### 3.1 Implemented Phase 1 classes

```
com.newfrontiers.settlement
  SettlementRecord          immutable record + NBT serialisation
  SettlementStage           stable string ids, unknown values rejected
  ContentIds                culture/faction identifier normalisation
  SettlementDataException   checked persistence/validation failure
  SettlementService         server-thread registry facade

com.newfrontiers.core.persistence
  NewFrontiersWorldData     SavedData schema 1, quarantine, read-only safety

com.newfrontiers.core.simulation
  SimulationScheduler       due/priority/sequence ordering, budget, keys

com.newfrontiers.core.commands
  NewFrontiersCommands      /newfrontiers settlement ...
```

The settlement registry is stored in `world/data/newfrontiers_world.dat` (overworld data storage).
Records contain no live level, entity or block-entity references. Deletion removes exactly one
UUID-keyed record.

### 3.2 Scheduler semantics (implemented)

- Tasks are session-relative `(dueTick, priority, sequence)`; lower priority number runs first.
- `tick(currentTick, budgetNanos)` executes only due tasks and stops when the nanosecond budget or
  the per-tick task cap (`schedulerMaxTasksPerTick`, default 64) is reached. A zero budget or zero cap
  executes nothing. At least one due task runs when the budget is positive.
- Runtime exceptions are caught, logged, counted and discarded; they do not stop other tasks.
- The queue is bounded (`schedulerMaxQueueSize`, default 4096). Overflow throws
  `RejectedExecutionException` instead of growing.
- `scheduleUnique(..., key, ...)` replaces a pending task with the same key and removes the old
  entry immediately.
- `clear()` is called on server stop; a restart creates a fresh scheduler, so no offline catch-up.
- The scheduler does not touch the world, spawn entities, or load chunks.
- Tasks may carry a category (`background`, `general`, ...). Metrics track passes, executed/failed/
  cancelled counts, deferred due tasks, max executed per tick, queue depth, longest wait, average and
  worst task time and per-category workload. `scheduler.resetMetrics()` clears rolling counters.

Server lifecycle sequence for New Frontiers:

```
ServerStarting     -> attach, validate content, load registries into memory
ServerStarted      -> start simulation clock, schedule initial settlement work
ServerTick.Post    -> advance clock, run budgeted scheduler
ServerStopping     -> stop clock, flush pending state, release tickets
ServerStopped      -> detach
```

## 4. Settlement module

### 4.1 Identity

```text
SettlementId(UUID)          stable forever, never reused
SettlementRecord
  schemaVersion
  id, name, foundedTick
  cultureId, blocId
  dimension, center BlockPos, bounds (chunk-aligned or polygon)
  stage (CAMP, OUTPOST, VILLAGE, TOWN, INDUSTRIAL_CENTER)
  specialization (preset id)
  population (residents, workforce, garrison)
  stockLedger, reservedLedger
  budgets (construction, military, trade)
  needs (food, materials, security, housing, ...)
  activeProjects, completedBuildings
  relations summary
  eventLog (bounded ring buffer)
```

### 4.2 Development stages

Stages are not a single number. Promotion requires a set of predicates:

- population threshold;
- housing capacity;
- food security;
- production capacity;
- infrastructure (roads, storage, administration);
- political conditions (bloc, treaties, war).

Each stage unlocks building categories and infrastructure types. The exact thresholds are data, not
code constants.

### 4.3 State ownership

- `SettlementRecord` is authoritative and lives in the world `SavedData`.
- Active entities and block entities are *projections*; they may cache data but never own it.
- Terrain/buildings are physical world state; the record stores building instances and their
  definitions, not a copy of every block.

## 5. NPC module

```text
NpcId(UUID)
NpcRecord
  id, settlementId, cultureId
  name, professionId, role
  homeBuildingId, workplaceBuildingId
  needs, health, morale, equipment (abstract)
  activeEntityUuid (nullable)
  employment state, caravan/trip assignment
```

Rules:

- One `NpcRecord` ↔ at most one active entity at a time.
- Entity unload leaves the record intact and keeps the entity UUID link; it never implies death.
- Entity load is idempotent: the join guard links the existing entity or discards a duplicate.
- Dead NPCs are marked dead; IDs are never reused.
- Distant NPCs have no entity and no AI; they contribute to aggregates.

### 5.1 Phase 2 implementation

- `newfrontiers:npc` registered `NpcEntity extends PathfinderMob`.
- The entity stores the NPC UUID in NBT, separate from the Minecraft entity UUID.
- The entity is passive (no goals/combat/trading) and reuses a vanilla villager renderer placeholder.
- `EntityJoinLevelEvent` accepts, links or cancels/discards the entity.
- `LivingDeathEvent` marks the record dead and clears the link.
- `NpcService.reconcile` scans loaded entities only, removes duplicates and never force-loads a chunk.
- No automatic population activation exists in Phase 2; physical spawning is a debug command path.
- Implementation details: `docs/NPC_SYSTEM.md`.

## 6. Culture and factions

```text
BlocId: NEW_WORLD_UNION, EUROPEAN_COLONIAL_LEAGUE, EASTERN_PACT
CultureId: NORTH_AMERICAN, SOUTH_AMERICAN, EUROPEAN, CHINESE, SOVIET
```

Phase 3 implementation:

- `PoliticalRegistry` immutable registry loaded from `data/newfrontiers/blocs|cultures|diplomacy`.
- Built-in canonical definitions remain as a startup fallback.
- `CultureProfile` preferences are metadata (`[-100,100]` weights) and never mutate stock.
- `PoliticalRegistry.validateIdentity` distinguishes valid, legacy-resolved, unknown culture,
  unknown bloc, contradictory and unresolved identities.
- Phase 2 `factionId` is formally the political bloc id; `blocId()` aliases are exposed without
  changing the save key.
- Legacy `newfrontiers:european_colonial` resolves to `newfrontiers:european` via an explicit alias;
  records are not rewritten.
- Reload builds/validates a candidate and publishes it atomically; invalid candidates preserve the
  previous registry.
- Settlement creation derives bloc from culture; explicit legacy faction input is still validated.
- NPC creation inherits the settlement's resolved culture/bloc.

Documentation: `docs/POLITICAL_BLOCS.md`, `docs/CULTURAL_PROFILES.md`.

Data-driven `CultureProfile`:

- building set IDs and weights;
- production/consumption preferences;
- trade goods and price modifiers;
- NPC names, clothing/appearance variants;
- settlement name lists;
- initial relations and diplomatic modifiers.

Culture and bloc are orthogonal. A settlement has exactly one culture and one bloc; a bloc contains
multiple cultures. Relations exist at settlement, bloc and (optionally) culture level.

## 7. Economy

### 7.1 Stock categories

```text
PHYSICAL       real ItemStacks in loaded storage (inventories)
RESERVED       abstract quantity promised but unavailable for spending
ABSTRACT       numeric accounting balance of a settlement
IN_TRANSIT     future transport state; not implemented in Phase 2
LOST           future reconciliation state; not implemented in Phase 2
```

Invariants:

- Every abstract transaction is atomic.
- A failed transaction changes neither source nor destination.
- `available = balance - reserved`; spending never drives it negative.
- Physical stock is measured separately and never silently credited to the abstract ledger.
- A physical↔abstract transfer bridge is **not implemented**; no duplication is possible because no
  transfer occurs.

### 7.2 Phase 2 implementation

- `ItemResource` = item registry id + `DataComponentPatch`, serialised as NBT.
- `StockLedger` per settlement: balances, reservations, bounded transaction-id history (256).
- `StockEntry` and `PhysicalInventoryAdapter` model physical snapshots read-only.
- `ProductionRule` + `ProductionEngine` implement atomic input consumption/output production.
- Since Phase 9, `BackgroundSimulationService` executes enabled rules for loaded and unloaded
  settlements with deterministic per-cycle transaction ids (at most one cycle per rule per pass, no
  catch-up bursts). `EconomyService` owns account access and stock operations, not rule scheduling.
- Default demonstration rules: 3 wheat → 1 bread every 200 ticks; 1 bread consumed every 400 ticks.
- Phase 8 adds a persistent settlement credit balance (`SettlementEconomy.currencyBalance`) with a
  bounded `CurrencyTransaction` audit journal (default 10,000 credits for pre-currency saves); Phase 9
  adds separate UUID-keyed `PlayerWallet` accounts with chained journals. See `PHASE8_CURRENCY.md` and
  `PHASE9_BACKGROUND_SIMULATION.md`.

Implementation and limitations: `docs/ECONOMY_AND_STOCK_LEDGER.md`.

### 7.3 Future economy

- Recipes: inputs, outputs, workstation, workers, duration, conditions.
- Production integrates over elapsed **server** ticks, in bounded slices.
- Consumption (food, fuel, ammunition) drives needs and morale.
- Prices derive from stock, demand, transport cost and political restrictions; formulas are pure
  and unit-testable.

## 8. Construction

Phase 4 implementation:

```text
BuildingDefinition
  id, display name, description, category, stage
  compatible cultures/blocs
  StructureBlueprint (JSON operations, max 64^3)
  derived material map
  placement policy, unique, requires_create, farm metadata
BuildingInstance
  id, settlementId, buildingId, dimension, origin, completedTick
ConstructionProject
  id, settlementId, buildingId, dimension, origin, storagePos
  status, blockIndex, required/consumed materials
  created/updated tick, message, priority
FarmRecord
  id (matches project), settlementId, buildingId, dimension, origin, outputPos
  status, last observed real output, last checked tick
WorkerAssignment
  id, npcId, projectId, role, status, createdTick (administrative only)
```

Lifecycle actually implemented:

1. Planner detects a missing category from durable settlement state.
2. Candidate definitions filtered by stage, culture, bloc, Create availability and capacity.
3. Project created with priority.
4. Site selected by a bounded deterministic search over already-loaded chunks.
5. A real container near the settlement centre is designated as the material source.
6. Physical staged construction extracts one real item per block and places it over scheduled ticks.
7. Progress is persisted after every block; a matching world block skips consumption (idempotent
   recovery).
8. Final block validation is required before `COMPLETED`.
9. A `BuildingInstance` (and `FarmRecord` for farms) is registered.

No player approval step exists. No chunk is force-loaded. Materials are not fabricated. Workers are
not physically simulated.

Documentation: `docs/PHASE4_CONSTRUCTION_SYSTEM.md`, `docs/PHASE4_MATERIAL_ACCOUNTING.md`.

## 9. Logistics

### 9.1 Phase 6 waypoint and network core

```text
Waypoint(id, name, dimension, position, settlementId?, category, enabled, ticks, note)
NetworkConnection(id, source, destination, mode, bidirectional, enabled, cost, capacity,
                  travelTimeTicks, restrictions, tick)
RouteSnapshot(ordered waypoints, ordered connections, cost, travelTime?, modes, restrictions)
LogisticsRequest(id, source, destination, resource, requested/reserved/dispatched/delivered,
                 requester, ticks, status, priority, expiry, route?, note)
```

All records are persisted logical state. They never create blocks, entities, inventories, stations,
roads, railways, vehicles or chunk tickets, and they never move items. Categories and transport
modes are intent labels, not proof of physical infrastructure.

Route planning is Dijkstra with non-negative costs, mode filtering, disabled-node/edge filtering,
bounded hops and deterministic equal-cost ordering. It performs no chunk load, entity work or
inventory mutation and is never scheduled per tick. Travel time is reported only when every edge
supplies an estimate.

The logistics state machine distinguishes a route from a shipment and a shipment from a verified
delivery. Only a future `TransportAdapter` may submit physical work, report progress or provide
verified delivery evidence. No adapter is registered in Phase 6.

### 9.2 Future transport executors (design only)

| Type | Near player | Distant |
|---|---|---|
| Road caravan | Real entities + NPCs | Future design |
| Rail freight | **Real Create train** | **Real Create train** |
| Water (future) | Physical boats | Abstract, to be designed |

Rail has no virtual fallback. Create railway integration is Phase 8. Physical cargo delivery is not
implemented in Phase 6.

### 9.3 Future cargo contract extensions

The Phase 6 request state machine is the stable base for later physical execution. Future phases may
add adapter-specific loading/unloading stages, but no timer or route alone may produce `DELIVERED`;
verified physical evidence is required.

### 9.4 Phase 7 autonomous infrastructure

```text
InfrastructureDefinition(id, category, stage, structure, materials, placement, waypoints, network,
                         container/functional offsets, workers, version, priority)
InfrastructureProject(id, settlement, definition/version, site, storage, status, progress,
                      required/consumed materials, workers, pending operation, ticks)
InfrastructureRecord(id, settlement, definition/version, project, origin, size, status, validation,
                     waypointIds, connectionId, ticks)
```

Settlements derive deterministic needs (road, storage, production) from durable records and
projects. Generation is deduplicated and capped. Site selection reuses the Phase 4 bounded selector
and never force-loads. Materials come only from a real local container; the executor extracts one
item, persists a pending-operation journal entry, places the block, verifies it and persists
progress. Already-placed blocks never consume again.

Completion requires a full block-state validation plus container/functional checks. Only then is an
`InfrastructureRecord` created and waypoint/network integration performed. A road connection is only
created for a physically validated road. Validation is a bounded command, not a world scan;
decommissioning disables logical links and leaves blocks intact.

Workers are administrative only; no NPC movement, carrying or visible building is simulated.
Workshop production behaviour is not simulated. Bridges, tunnels, multi-segment roads, stations and
railways are deferred. See `docs/PHASE7_INFRASTRUCTURE.md`.

### 9.5 Phase 8 autonomous railway

```text
RailwayRouteDecision(decision, endpoints, candidates, selected, cost, planner version, status)
RailwaySegment(segment, decision, waypoints, dimension, kind, path, length, engineering, status,
               progress)
RailwayConstructionProject(project, segment, settlement, status, crew, cursor, cost, reservation,
                           pending journal)
RailwayCrew(crew, settlement, project, status, dimension/position, physical progress)
RailwayFundingReservation(reservation, project, settlement, reserved/consumed resources, status)
RailwayStation(association, settlement, waypoint, real Create station UUID, dimension/pos, role)
RailwayTrain(real Create train UUID, name, status, schedule ownership, original/installed NBT)
CargoManifest(manifest, request, stations, ItemResource, requested/reserved/loaded/delivered,
              physical cargo state, train, package address/order)
RailwayAssignment(assignment, request, train, stations, manifest, dispatcher state)
```

The subsystem is isolated behind `CreateRailwayAdapter`; all Create 6.0.10 access is centralized in
one reflective adapter. Terrain sampling is bounded and never treats an unloaded chunk as empty.
`RailwayRoutePlanner` evaluates direct, detour, bridge, tunnel and mixed profiles and compares real
resource costs. `RailwayCostModel` has an explicit short-bridge policy: bridges shorter than 100 blocks
normally cost zero; 100+ blocks use the configured rule. `RailwayFundingService` reserves and consumes
only legitimately produced or stocked resources through the existing `StockLedger`.

`RailwayConstructionService` advances a persistent crew cursor one verified physical block at a time.
`RailwayTrackBuilder` places real `create:track`, bridge deck/support or tunnel clearance, refuses
unloaded chunks and non-natural obstacles, and never advances after a failure. Completed track is
validated against a real Create track graph.

`RailwayRollingStockService` builds a real station and package port, and assembles genuine Create
carriages from a versioned data-driven catalog (real bogeys, train casing, controls, a lit Blaze Burner
conductor, cargo barrels/tanks and real Super Glue spans). Required GameTests verify autonomous
construction of real track, a complete physical delivery: a real package of 4 stone is loaded from a
source postbox, carried by a real Create train on a real schedule, unloaded into a destination postbox,
and verified by order id and contents. The same delivery route crosses a physical bridge span and
passes through a physical tunnel cross-section.

Phase 8 is **COMPLETE**. Later increments verified on dedicated servers: the Z-mirrored P-terminal
with one internal station service and forward exit; physical S-curve; 64×48 oval network with a
through-chord branch and dead-end spur; direct B→C and multi-settlement A→B→A logistics; external
production-site inventory loaded and delivered; persistent station visits; the live-graph dispatch
gate (accept and reject); restart during transit (including unloaded chunks); settlement currency and
live-graph operating tariffs (`20 + 1*distanceBlocks + 2*quantity` credits) with atomic reservation,
settlement and refund. No virtual train or fabricated cargo is used. Remaining limitation: runtime
station retargeting is unsupported and not required by any workflow. See
`docs/PHASE8_FINAL_REPORT.md` and `docs/PHASE8_REQUIREMENT_MATRIX.md`.

### 9.6 Phase 9 background simulation, caravans and wallets

```text
SettlementSimState(settlementId, mode ACTIVE/BACKGROUND, lastProcessedGameTime, lastModeChangeGameTime,
                   passes, productionApplied, consumptionApplied, insufficientInput, foodLowLatched)
SimulationEvent(id, kind, settlementId, reference, createdGameTime, updatedGameTime,
                status PENDING/PROCESSED/FAILED, attempts, message)
VirtualCaravan(id, origin, destination, owner, cargo, provenanceTx, distanceBlocks,
               progress/total milliblocks, speed, status, recoveryTarget, timestamps, message)
PlayerWallet(playerId, balance, bounded WalletTransaction journal)
WalletTransaction(id, playerId, amount, reason, reference, tick, balanceAfter)
```

- `BackgroundSimulationService` runs a round-robin batch of settlements every
  `backgroundIntervalTicks` (20) through the scheduler as category `background`. `ACTIVE` is observed
  with `ServerLevel.isLoaded(center)` — no chunk is loaded. Farm-owning settlements run numeric rules
  only while `BACKGROUND` to avoid double counting. Mode changes and production outcomes enqueue
  coalesced events. The pass checks `backgroundPassBudgetMicros` (1000) before each settlement and
  defers the remainder; a per-pass average of ~0.53 ms for 32 settlements was measured at 100
  settlements.
- `SimulationEventService` keeps a bounded persistent queue (1024 events, 256 processed), coalesces
  pending events by `(kind, settlementId)`, processes by id, retries failed handlers up to 3 attempts
  and then parks them `FAILED`. Economic changes are applied atomically to the ledger before an event
  is queued, so event processing is an acknowledgement/audit step.
- `CaravanService` is the only virtual overland transport. Dispatch removes cargo from the origin
  ledger with a deterministic transaction id after settlement/treaty/limit checks; arrival credits the
  destination exactly once after server-running travel; cancel/fail refund the origin once; failures
  become `RECOVERY_REQUIRED` with an explicit target. No entity, no chunk, never a railway train.
- `WalletService` implements atomic, journal-referenced transfers between player wallets and between
  wallets and settlement treasuries. Treasury withdrawals require the explicit authorization flag
  (operator permission at the command layer) and respect open railway tariff reservations. Default
  wallet balance is zero; no money is generated on login, dispatch or load.
- Persistence: `NewFrontiersWorldData` adds `backgroundStates`, `simulationEvents`, `caravans` and
  `playerWallets` (additive tags; schema stays 10; malformed records quarantined). No offline
  progress: background cycles use persisted game time, travel uses session ticks, and the scheduler is
  rebuilt per session.

## 10. Diplomacy

Relation model:

```text
DiplomacyKey(ordered blocA, blocB)
-100..100
same bloc -> implicit +100 (not stored)
stored world value wins over reloadable default
```

Phase 3 implementation:

- `DiplomacyService` reads/writes bloc relations; `NewFrontiersWorldData` persists explicit changes in
  the `diplomacy` list.
- The initial three pairs default to neutral `0` because the Design Bible supplies no numeric
  initial values. These are technical defaults in `data/newfrontiers/diplomacy/defaults.json`.
- Relations are symmetric; ordered pairs are canonicalised.
- `/reload` does not overwrite changed world relations.
- No war/peace/embargo/alliance mechanics in Phase 3.

Phase 4 implementation:

- Schema 4 adds `projects`, `buildings`, `farms` and `workers` lists alongside diplomacy.
- Migration 3→4 preserves all Phase 3 data and adds empty construction/farm lists.
- A real 3→4 migration writes a timestamped backup before the first save.
- Future schemas remain read-only and are never downgraded.

Phase 5 implementation:

- Schema 5 adds `reputation`, `agreements`, `conflicts` and bounded `diplomaticHistory`.
- Relations remain the canonical symmetric pair state; reputation is a separate directional
  `ReputationKey(from,to)` store.
- Agreements cover trade treaties and multilateral alliances; conflicts are diplomatic states.
- All transitions and thresholds are centralized in domain services.
- Expiration is a bounded scheduler pass, not a per-tick scan.
- Physical trade and military combat remain future phases.
- See `docs/PHASE5_DIPLOMACY.md`, `docs/PHASE5_REPORT.md`, and
  `docs/PERSISTENCE_AND_SIMULATION.md`.

Components (trade, security, culture, territorial) are combined into the displayed value. Events
modify components with reasons; a war declaration requires a casus belli record (for example
repeated territorial violations, an attack on an ally, an embargo, or a failed ultimatum).

Thresholds are configuration, with the Design Bible defaults:

| Range | Status |
|---|---|
| -100..-75 | War (future design; NOT Phase 5) |
| -74..-40 | Hostility |
| -39..-10 | Tension |
| -9..+9 | Neutrality |
| +10..+39 | Goodwill |
| +40..+74 | Friendship |
| +75..+100 | Alliance |

## 11. Integration strategy (Phase 10 updated)

Create 6.0.10 and Kotlin for Forge 5.13.0 are required dependencies declared in
`META-INF/neoforge.mods.toml`; NeoForge refuses to load the mod when either is absent. Superb
Warfare 0.8.9.2 is an **optional** dependency: when absent the core simulation runs normally and
military actions that require real SW entities/events report an explicit unavailable message.

The code keeps version-specific adapters isolated:

- Presence is checked with `ModList` through `IntegrationRegistry` for diagnostics.
- Create-specific kinetic access is confined to `CreateKineticProbe`; the generic construction code
  uses registry ids and `ConstructionWorld`/`MaterialStore` interfaces.
- A failure to read Create's kinetic speed returns unknown power instead of crashing.
- Phase 10 Superb Warfare access is confined to `com.newfrontiers.military.SuperbWarfareAdapter`,
  `ReflectiveSuperbWarfareAdapter` and `SuperbWarfareEventBridge`; no SW type appears in signatures
  or imports, and the SW jar is never linked or bundled.
- Version ranges are pinned in metadata; the verified SW API surface is recorded in
  `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`.
- Kotlin for Forge is the Kotlin runtime/provider required by the supported profile and by Superb
  Warfare; it is not a gameplay-content mod.
- Phase 10 military code does not force-load chunks, does not mutate treasury/wallets, and does not
  simulate combat outcomes; see `docs/phases/PHASE_10_IMPLEMENTATION.md` and
  `PHASE_10_LIMITATIONS.md`.

## 12. Threading and scheduling model

| Work | Thread |
|---|---|
| Registry/world mutation, settlement state changes | Server thread |
| SavedData serialization | Server thread (snapshot), file write on NeoForge I/O worker |
| Datapack parsing | Reload-listener background executor, apply on main thread |
| Route search, economy batches, construction planning | Server thread, sliced by budget |
| Any access to `Level`, entities, block entities | Server thread only |

The scheduler uses in-game ticks for due times. `System.nanoTime()` may measure how long a task took
for budgeting, but never decides how much game time passed.

## 13. Persistence summary

See `PERSISTENCE_AND_SIMULATION.md`. Short version:

- authoritative registry: overworld `SavedData`;
- per-entity projection data: attachments;
- schema version + migrations;
- atomic writes via NeoForge's patched `SavedData.save`;
- no off-thread world access.

## 14. Testing strategy

| Level | Tool | Examples |
|---|---|---|
| Unit | JUnit (pure Java) | price formulas, relation math, stock conservation |
| Game test | NeoForge GameTest | structure placement, SavedData round-trip, attachment persistence |
| Integration | Dedicated server scripts | mandatory-dependency load/rejection, restart persistence |
| Scenario | Test worlds | settlement growth, caravan transitions, Create freight |
| Scale | Profiling harness | 10/50/100 settlements, queue sizes, tick time |

## 15. Major technical risks

| Risk | Impact | Mitigation |
|---|---|---|
| Create changes public train classes | Rail integration breaks | Pin version, adapter, compile-time none, test matrix |
| No Create cargo API for bulk goods | Freight automation difficult | Package model and/or physical station logistics, Phase 8 prototype |
| Physical/abstract stock duplication | Economy corruption | Ledger invariants, reconciliation, tests |
| Background simulation drift | Incorrect economies | Deterministic integration over server ticks, caps, audit logs |
| Save size growth | Slow loads | Compact records, sharding, profiling at scale |
| Required-mod classloading | Startup crash | Isolated adapters; NeoForge metadata requires Create/KFF; SW optional and reflectively loaded |
| Superb Warfare GPL | Licensing conflict | No code reuse; reflective adapter, no linking/bundling |
| Superb Warfare version drift | Adapter breakage | Pin `[0.8.9.2,0.9.0)`, re-audit before upgrades, dedicated verification |
| SW vehicle chunk tickets | Live turret chunks stay loaded by SW itself | Disclosed limitation; New Frontiers calls no chunk-loading API and treats unloaded as UNLOADED |
| Player-owned world changes | Settlement damage | Revalidation and repair policies, never blind overwrite |

## 16. Phase 10 military architecture

`com.newfrontiers.military` is the persistent military domain. It owns organizations, real-entity
asset references (`ACTIVE`/`UNLOADED`/`DEAD`), supply-backed missions with validated transitions,
bounded engagement history and threat assessment. It never applies damage, spawns fabricated
enemies or creates a new economy. Supply reserves/consumes existing settlement `StockLedger` stock;
treasury/wallet are untouched. A single scheduled task (`military:tick`, category `military`,
default every 20 ticks) reconciles assets and observes active missions using loaded-chunk checks.

Superb Warfare 0.8.9.2 access is isolated in `SuperbWarfareAdapter` /
`ReflectiveSuperbWarfareAdapter` / `SuperbWarfareEventBridge`. The adapter spawns verified auto-aim
turrets (`hpj_11`, `laser_tower`, `waveforce_tower`) reflectively and observes real hits/deaths via
`ProjectileHitEvent$HitEntity` and vanilla `LivingDeathEvent`; attribution requires the asset entity
or the asset owner player firing the asset's configured SW weapon projectile. With SW absent the
adapter reports unavailable, the bridge stays inactive and commands degrade with explicit messages.
Schema stays 10 with additive tags. Details: `docs/phases/PHASE_10_IMPLEMENTATION.md`,
`docs/phases/PHASE_10_TEST_EVIDENCE.md`, `docs/phases/PHASE_10_LIMITATIONS.md`,
`docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`.

## 17. Phase 11 world simulation architecture

Four bounded server-thread domains sit beside the existing settlement/construction/economy core:

- `com.newfrontiers.urban.UrbanService` surveys settlement terrain without loading chunks, builds
  16-block gravel streets from real gravel, plans parcels only when the blueprint and physical
  world provide a walkable entrance-to-street path, and delegates actual block placement/material
  extraction to the Phase 4 construction executor. Building definitions can come from bundled JSON
  or external enabled datapacks (`structure.blocks` supports converted schematics).
- `com.newfrontiers.market.MarketService` manages explicit catalog-priced finished-item purchases
  and bounded physical market offers. Treasury debits are monetary sinks; raw-for-finished barter
  uses real stored raw goods in the settlement market chest; wallet/treasury separation is
  preserved through `WalletService`; purchases/trades are replay-safe by UUID.
- `com.newfrontiers.regional.RegionalService` evaluates grounded growth/stage/specialization
  conditions, advances idempotent migrations and physical founding camps (3x3 oak + campfire from
  real source materials), and records bounded grounded events.
- `com.newfrontiers.warfare` is split into diplomacy classification (`FactionDiplomacy`), runtime
  state (`FactionCombatRuntime`), NPC melee target goal, vanilla event observers/friendly-fire
  guard (`FactionCombatEvents`), and a scoreboard-team bridge/metrics service
  (`FactionCombatService`) for Superb Warfare turret targeting. Ammo deltas are observed from real
  vehicle inventories during military reconciliation; no ammo/damage is fabricated.

`tools/schematic_convert.py` is an offline passive converter for locally downloaded
`.litematic`, `.schem` and `.nbt` files; raw/converted external assets remain outside the mod jar
because redistribution permissions are unclear. Details: `docs/phases/PHASE_11_IMPLEMENTATION.md`
and `docs/assets/BUILDING_ASSET_CATALOG.md`.
