# Architecture

**Status:** Phase 0 proposal. Only `core` and `integration` detection exist in code today; all
other modules are package placeholders with documented intent.

## 1. Architectural principles

1. Server is authoritative; clients display and request.
2. Physical and abstract state are explicit and separate.
3. Settlement state never depends on loaded chunks.
4. Every long operation is budgeted, resumable and cancellable.
5. Railway movement is Create's responsibility; New Frontiers plans and verifies.
6. Optional integrations are isolated behind interfaces and null objects.
7. Persistence is versioned and migration-aware.
8. No silent duplication at active/background transitions.

## 2. Build structure

Phase 0 uses **one Gradle module** with **package-level domain boundaries**:

```
com.newfrontiers
├── NewFrontiers                 mod entry point
├── core
│   ├── config                   ModConfigSpec
│   ├── server                   lifecycle glue
│   ├── simulation               server-only clock (Phase 0)
│   │   ├── scheduler            (Phase 9) budgeted world scheduler
│   │   └── budget               (Phase 9) tick budget accounting
│   ├── persistence              (Phase 1) SavedData, schema, migrations
│   ├── registry                 (later) deferred registers
│   └── util                     pure helpers
├── settlement                   identity, stage, population, needs, economy state
├── npc                          durable identity, role, active representation
├── culture                      blocs, branches, profiles, content keys
├── economy                      stock ledger, production, prices, contracts
├── construction                 definitions, sites, queues, staged execution
├── logistics                    waypoint graph, roads, rail, stations, cargo
├── diplomacy                    relations, treaties, conflict causes
└── integration
    ├── railway                  core interface + null object (Create)
    ├── create                   Create adapter (only loaded when present)
    ├── military                 core interface + null object (Superb Warfare)
    └── superbwarfare            SW adapter (only loaded when present)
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
| `NewFrontiersConfig` | Diagnostic and integration switches (Phase 0) |
| `ServerLifecycle` | Attach/detach logging, clock start/stop |
| `SimulationClock` | Session tick counter; never wall-clock; resets on start |
| `SimulationScheduler` (Phase 9) | Priority queues, due times, budgets, slices |
| `PersistenceService` (Phase 1) | Load/save `SavedData`, schema migration, dirty tracking |
| `ContentReloadListener` (Phase 3) | Parse JSON culture/building/goods definitions |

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
- Entity unload serializes any essential state back to the record and clears the link.
- Entity load is idempotent: if the record already has a live entity, reuse it.
- Dead NPCs are marked dead; IDs are never reused.
- Distant NPCs have no entity and no AI; they contribute to aggregates.

## 6. Culture and factions

```text
BlocId: NEW_WORLD_UNION, EUROPEAN_COLONIAL_LEAGUE, EASTERN_PACT
CultureId: NORTH_AMERICAN, SOUTH_AMERICAN, EUROPEAN_COLONIAL, CHINESE, SOVIET
```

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
RESERVED       physically present but promised to a project/contract
VIRTUAL        accounting stock of an unloaded settlement
IN_TRANSIT     loaded onto a physical or virtual carrier
LOST           removed from accounting pending investigation
```

Invariants:

- Every transfer is a double-entry operation with a source and destination.
- `PHYSICAL + VIRTUAL` totals are conserved except for explicit production/consumption/loss events.
- Entering/leaving active mode reconciles physical containers against the ledger; discrepancies are
  logged and resolved deterministically, never duplicated.

### 7.2 Production and consumption

- Recipes: inputs, outputs, workstation, workers, duration, conditions.
- Production integrates over elapsed **server** ticks, in bounded slices.
- Consumption (food, fuel, ammunition) drives needs and morale.
- Prices derive from stock, demand, transport cost and political restrictions; formulas are pure
  and unit-testable.

## 8. Construction

```text
BuildingDefinition
  id, culture, category
  structure (ResourceLocation of .nbt)
  size, anchor, rotation rules
  costs (item -> quantity)
  jobs, capacity, production profile
  placement constraints (biome, slope, water, roads)
  stage requirement
  connection points (road, rail, storage, entrances)

BuildingInstance
  definitionId, origin, rotation, level, state, ownerSettlement
```

Lifecycle:

1. Need detected by settlement simulation.
2. Candidate definitions filtered by culture, stage, terrain, resources.
3. Project scored (benefit, cost, urgency, political priority).
4. Site selected and validated (bounded search).
5. Materials reserved (physical or virtual).
6. Workers assigned.
7. Construction executed in slices, per chunk window.
8. Result verified (blocks, block entities).
9. Building activated and registered.

No player approval step exists anywhere in this pipeline.

## 9. Logistics

### 9.1 Waypoint graph

```text
Waypoint(id, dimension, pos, type, owner, access, state)
Connection(id, from, to, transportMask, length, cost, condition)
Route(id, ordered waypoints, transport type, cost, validUntil)
Station(id, waypointId, settlementId, createStationUuid?, storageRefs)
```

The graph is persisted in `SavedData`. Road and rail edges are distinct; a route may mix them only
if the transport type supports it (it does not, by default).

### 9.2 Transport executors

| Type | Near player | Distant |
|---|---|---|
| Road caravan | Real entities + NPCs | Virtual caravan state advanced by server ticks |
| Rail freight | **Real Create train** | **Real Create train** (Create ticks logical trains without chunks) |
| Water (future) | Physical boats | Abstract, to be designed |

Rail has no virtual fallback. If Create is absent, rail contracts are rejected.

### 9.3 Cargo contract state machine

```
DRAFT -> RESERVED -> LOADING -> IN_TRANSIT -> ARRIVED -> DELIVERED
                        |            |            |
                        v            v            v
                     CANCELLED     FAILED      UNCONFIRMED
```

`DELIVERED` requires physical evidence (train UUID + station + cargo delta). A timer can only produce
`UNCONFIRMED`/`FAILED`, never `DELIVERED`.

## 10. Diplomacy

Relation model:

```text
RelationKey(sourceType, sourceId, targetType, targetId)
Relation(value -100..100, components, lastChangeTick, treatyRefs)
```

Components (trade, security, culture, territorial) are combined into the displayed value. Events
modify components with reasons; a war declaration requires a casus belli record (for example
repeated territorial violations, an attack on an ally, an embargo, or a failed ultimatum).

Thresholds are configuration, with the Design Bible defaults:

| Range | Status |
|---|---|
| -100..-75 | War |
| -74..-40 | Hostility |
| -39..-10 | Tension |
| -9..+9 | Neutrality |
| +10..+39 | Goodwill |
| +40..+74 | Friendship |
| +75..+100 | Alliance |

## 11. Optional integration strategy

```text
core domain  --->  RailwayService (interface)
                         |
          +--------------+---------------+
          |                              |
  RailwayUnavailable            CreateRailwayService
  (no Create)                    (loaded reflectively)
```

- Presence is checked with `ModList`.
- The adapter is never referenced by the core's constant pool; it is loaded via
  `Class.forName`/`ServiceLoader` after the check.
- A failure to initialise the adapter degrades to `Unavailable` and logs the cause.
- Version ranges are pinned in `neoforge.mods.toml` and checked in the adapter.
- No Create types in the core jar's integration interface.
- Same pattern for `MilitaryService` / Superb Warfare.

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
| Integration | Dedicated server scripts | mod loads with/without optional mods, restart persistence |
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
| Optional mod classloading | Startup crash | Interface + null object + reflective adapter |
| Superb Warfare GPL | Licensing conflict | No code reuse; separate adapter or permission |
| Chunk ticket leaks | Permanent load | TicketController + deadlines + validation callback |
| Player-owned world changes | Settlement damage | Revalidation and repair policies, never blind overwrite |
