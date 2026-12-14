# Persistence and Simulation Design

**Status:** Phase 9 implementation. Schema 10 is the current world-data schema: it adds Phase 8
railway/currency/tariff/visit records on top of the Phase 0–7 stores, plus the additive Phase 9
`backgroundStates`, `simulationEvents`, `caravans` and `playerWallets` tags. Political and cultural
definitions are reloadable data and are not stored per record. Phases 0–9 are complete for their
defined scopes; see `PHASE8_FINAL_REPORT.md` and `PHASE9_BACKGROUND_SIMULATION.md`.

## 1. Goals

- Settlement and NPC state survives restarts, saves, chunk unload and player absence.
- No duplication or loss when switching between active and background representation.
- Simulation advances only while the server runs.
- No permanent chunk loading.
- Bounded, predictable server cost at 10, 50 and 100 settlements.
- Crash-tolerant, versioned, migratable data.

## 2. Persistence strategy

### 2.1 Authoritative store: overworld `SavedData`

A single world registry:

```
name:  newfrontiers_world
type:  NewFrontiersWorldData extends SavedData
home:  server.overworld().getDataStorage()
```

Contents (conceptual):

```
schemaVersion: int (10)
settlements:   Map<UUID, SettlementRecord>
npcs:          Map<UUID, NpcRecord>
economies:     Map<UUID, SettlementEconomy>  (abstract ledger + rules + currency balance/journal)
diplomacy:     Map<DiplomacyKey, Integer>    (explicit world overrides only)
projects:      Map<UUID, ConstructionProject>
buildings:     Map<UUID, BuildingInstance>
farms:         Map<UUID, FarmRecord>
workers:       Map<UUID, WorkerAssignment>    (administrative only)
reputation:    Map<ReputationKey, Integer>   (directional bloc-to-bloc)
agreements:    Map<UUID, DiplomaticAgreement>
conflicts:     Map<UUID, DiplomaticConflict>
diplomaticHistory: bounded list (max 512)
waypoints:         Map<UUID, Waypoint>
networkConnections: Map<UUID, NetworkConnection>
logisticsRequests:  Map<UUID, LogisticsRequest>
infrastructureProjects: Map<UUID, InfrastructureProject>
infrastructureRecords:  Map<UUID, InfrastructureRecord>
railwayStations: Map<UUID, RailwayStation>
railwayTrains:   Map<UUID, RailwayTrain>
railwayAssignments: Map<UUID, RailwayAssignment>
cargoManifests:  Map<UUID, CargoManifest>
railwayRoutes:   Map<UUID, RailwayRouteDecision>
railwaySegments: Map<UUID, RailwaySegment>
railwayConstruction: Map<UUID, RailwayConstructionProject>
railwayFunding: Map<UUID, RailwayFundingReservation>
railwayCrews:    Map<UUID, RailwayCrew>
railwayStationSurveys: Map<UUID, RailwayStationSurvey>   (schema 10)
railwayStationVisits:  bounded visit list                (Phase 8, additive)
railwayTariffs:        Map<UUID, RailwayTariffReservation> (Phase 8, additive)
backgroundStates:      Map<UUID, SettlementSimState>      (Phase 9, additive)
simulationEvents:      bounded event queue (1024/256)     (Phase 9, additive)
caravans:              Map<UUID, VirtualCaravan>          (Phase 9, additive)
playerWallets:         Map<UUID, PlayerWallet>            (Phase 9, additive)
rejected:              bounded quarantine list
```

Why the overworld: it is always present on a dedicated server, it is the dimension Create uses for
its global railway data, and it avoids duplicating global state per dimension.

Why one registry initially: at 100 settlements, a compact record set is far smaller than the chunk
data Minecraft already saves. Sharding into per-settlement `SavedData` files is a later optimization
if profiling shows a load/save problem; it must not be added speculatively.

### 2.2 Record design (implemented)

Phase 1 uses explicit NBT construction rather than Codecs. This keeps the schema easy to inspect and
makes malformed-field diagnostics precise.

| NBT key | Type | Meaning |
|---|---|---|
| `schemaVersion` | int | root schema, currently 5 |
| `settlements` | list of compounds | accepted settlement records |
| `rejected` | list of compounds | quarantined raw records + reason |

Settlement record keys:

| Key | Type | Validation |
|---|---|---|
| `id` | int array (UUID) | required, unique |
| `name` | string | trimmed, non-empty, max 64, no control characters |
| `cultureId` | string | normalised resource location |
| `factionId` | string | normalised resource location |
| `dimension` | string | parseable resource location → dimension key |
| `centerPos` | long | exact `BlockPos.asLong()` round-trip |
| `stage` | string | explicit stage id; unknown rejected |
| `population` | int | non-negative |
| `foundedTick` | long | non-negative, session server tick at creation |

Records are immutable. The UUID is the stable identity; names are not unique. No live level, entity
or block-entity reference is stored.

### 2.2.1 NPC record (schema 2)

| Key | Type | Validation |
|---|---|---|
| `id` | UUID | required, unique |
| `settlementId` | UUID | required, settlement must exist |
| `name` | string | trimmed, non-empty, max 64, no control chars |
| `cultureId`, `factionId` | string | normalised resource locations |
| `professionId` | string | empty = none; otherwise valid identifier |
| `dimension` | string | dimension key |
| `homePos`, `workplacePos` | long | exact BlockPos; workplace optional |
| `needs` | compound | known need ids, integer ranges |
| `lifeState` | string | `alive` / `dead`; unknown rejected |
| `entityUuid` | UUID | optional physical link |
| `createdTick` | long | non-negative session tick |

Malformed NPCs and NPCs referencing an unknown settlement are quarantined.

### 2.2.2 Settlement economy (schema 2)

| Key | Type | Content |
|---|---|---|
| `settlementId` | UUID | owner |
| `stock` | compound | abstract balances, reservations, bounded transaction ids |
| `rules` | list | production/consumption rules |

Missing economies are repaired with defaults and marked dirty. Malformed economies are quarantined.
Physical stock is not persisted as a duplicate ledger; it is measured from real containers.

### 2.2.3 Diplomacy state (schema 3)

`diplomacy` is a list of explicit world overrides:

| Key | Type | Meaning |
|---|---|---|
| `a`, `b` | string | canonical bloc id pair |
| `value` | int | `-100..100` |

Only changed pairs are stored. Same-bloc relations are implicit `+100` and self-pairs are rejected.
Data defaults live in reloadable definitions, not in world data. A reload therefore cannot overwrite
changed world relations. Unknown bloc references and out-of-range values are quarantined/diagnosed
without deleting the record.

### 2.3 Identifiers

| Entity | Identifier | Rules |
|---|---|---|
| Settlement | UUID | generated at founding; never reused |
| NPC | UUID | generated at creation; never reused; persists after death as a dead record |
| Building instance | UUID | generated at project creation; stable across rebuilds? No — rebuild creates a new instance |
| Waypoint / station | UUID | stable; station may reference a Create station UUID |
| Contract | UUID | stable; state machine |

Create train UUIDs are stored as foreign keys only; New Frontiers never invents them.

### 2.4 Schema versioning and migration

```
root.schemaVersion = 5
```

Implemented load behaviour:

1. Read `schemaVersion`; a missing or non-int value is malformed and makes the registry read-only.
2. A version greater than the current version is **never parsed or downgraded**. The registry becomes
   read-only, logs the exact version, and preserves the original NBT.
3. Version 1 → 2 adds NPC/economy structures and preserves Phase 1 data.
4. Version 2 → 3 adds an empty `diplomacy` list and preserves every settlement, NPC, economy, stock
   balance, reservation, transaction id, production rule and quarantined record.
5. Version 3 → 4 adds empty `projects`, `buildings`, `farms` and `workers` lists and preserves all
   Phase 3 state, including diplomacy. Existing Phase 4 lists are accepted if present and validated
   per record.
6. Version 4 → 5 adds empty `reputation`, `agreements`, `conflicts` and `diplomaticHistory` lists and
   preserves all Phase 3/4 state. Phase 5 records are validated per record.
7. Version 5 → 6 adds empty `waypoints`, `networkConnections` and `logisticsRequests` lists and
   preserves all Phase 3/4/5 state. Phase 6 records are validated per record.
8. Version 6 → 7 adds empty `infrastructureProjects` and `infrastructureRecords` lists and preserves
   all Phase 3/4/5/6 state. Phase 7 records are validated per record.
9. Version 7 → 8 adds empty `railwayStations`, `railwayTrains`, `railwayAssignments` and
   `cargoManifests` lists and preserves all Phase 3/4/5/6/7 state. Phase 8 records are validated per
   record.
10. Version 8 → 9 adds empty `railwayRoutes`, `railwaySegments`, `railwayConstruction`,
    `railwayFunding` and `railwayCrews` lists and preserves all Phase 3–8 state. Phase 8 expansion
    records are validated per record.
Current schema and additive Phase 8/9 stores:

- **Schema 10** adds `railwayStationSurveys` (real 9→10 migration, backup written by
  `SettlementService` before the first save).
- **Additive Phase 8 tags (schema stays 10):** `railwayStationVisits` (bounded visit history) and
  `railwayTariffs` (operating-cost reservations); `SettlementEconomy` gains `currencyBalance` and a
  bounded `currencyTransactions` journal. Saves without these tags load with a deterministic
  10,000-credit balance and empty journals.
- **Additive Phase 9 tags (schema stays 10):** `backgroundStates`, `simulationEvents`, `caravans` and
  `playerWallets`. Malformed records are quarantined; processed-event history is bounded to 256 and
  the total queue to 1024. A Phase 8 final save loads unchanged and was verified on a dedicated
  server.
- **Additive Phase 10 tags (schema stays 10):** `militaryOrganizations`, `militaryAssets`,
  `militaryMissions` and `militaryEngagements`. Missing tags load empty; malformed records are
  quarantined per record; engagement history is bounded to `MAX_MILITARY_ENGAGEMENTS = 256`
  (oldest trimmed). No schema migration is needed for Phase 10 and Phase 9 saves load unchanged
  (verified on a dedicated server). Military records are validated (unique IDs, organization
  settlement/bloc linkage, mission transition validity, asset status/position bounds).
- The scheduler queue is intentionally session-only; persistent progress is the background state,
  event queue, caravans, wallets, ledgers and Phase 10 military organizations/assets/missions/
  engagements. No offline catch-up is ever applied.

11. Version 0 has no migration path and is rejected rather than guessed.
12. `MIGRATIONS` is an explicit map of pure NBT transforms: 1→2, 2→3, 3→4, 4→5, 5→6, 6→7, 7→8 and 8→9.
12. Before a migrated registry can be saved, `SettlementService` copies the original
    `newfrontiers_world.dat` to a timestamped `.schema-<old>.bak-*` file. If the backup fails, writes
    are blocked and the original tag is preserved.
13. The migrated structure is validated before acceptance. Migration is idempotent.

Migrations are code, not datafixers: Minecraft's `DataFixTypes` does not know our schema.

### 2.5 Save flow and crash safety (implemented)

- All mutations occur on the server thread and mark the SavedData dirty.
- NeoForge 21.1's `SavedData.save(File, Provider)` serializes on the server thread, then writes via
  `IOUtilities.withIOWorker(...)`, `writeNbtCompressed(...)`, a temporary file, `force(true)` and an
  atomic move. **VERIFIED source.**
- A crash between saves loses at most the progress since the last autosave. That is acceptable and
  is not "offline progress"; the lost interval was online but unsaved.
- Read-only data ignores dirty requests and returns the preserved original tag from `save`, so an
  unsupported future file is not replaced with an empty registry.
- A malformed individual record is quarantined and re-saved verbatim (with its reason) so it is not
  silently deleted. Other valid settlements remain available.
- Never write world state from a non-server thread.

### 2.6 Data attachments

Use `AttachmentType` for data that belongs to a live object:

- NPC entity: `NpcId` link, plus optional cached display data.
- Vehicle/entity owned by a settlement: owner settlement ID, role.
- Block entity: station/building instance reference.
- Level: only small global flags; the main registry stays in `SavedData`.

Serializers must be registered on the mod bus before use; unserialized attachments vanish on save.
Entity attachments that must survive death can use `copyOnDeath()`, but the authoritative NPC
record remains in the registry.

### 2.7 Client data

- The client never owns settlement state.
- Read-only views are sent through `CustomPacketPayload` messages on demand or on change.
- The client may cache views for UI; it must not persist them as truth.
- No client-side simulation of production or diplomacy.

## 3. Simulation time

### 3.1 The rule

Simulation advances only while the server ticks. There is no offline progression and no catch-up
after restart.

### 3.2 The trap: persisted absolute game time

Minecraft's `ServerLevel.getGameTime()` continues across restarts. If a record stores
`lastUpdatedGameTime` and the loader computes `now - lastUpdated`, a restart would credit all
downtime. **This must never be used for simulation progress.**

Correct approaches:

- Use the in-memory `SimulationClock` (session ticks) for scheduling and integration.
- Persist the *result* of simulation at save time, not a deadline that spans sessions.
- On load, rebase all due times to the current session (with a staggered offset); do not integrate
  the gap.

`SimulationClock` already resets to zero on every `ServerStartedEvent` and stops on
`ServerStoppingEvent`. It is deliberately not persisted. **VERIFIED by implementation and the
server run.**

### 3.3 Integration over elapsed ticks

Within a session:

- Each simulation tick or scheduled update integrates production/consumption over the number of
  server ticks since that settlement's last update.
- Linear processes use closed-form integration (quantity = rate × ticks), which is O(1).
- Nonlinear processes (thresholds, shortages, price updates) are evaluated in bounded slices.
- If a settlement has been skipped for a long online period, its accumulated ticks are processed in
  bounded batches across several scheduler passes; the total integrated time must equal the elapsed
  online time, but CPU work per tick is capped.
- If the server is stopped, no ticks accumulate.

## 4. Hybrid simulation

### 4.1 Tiers

| Tier | Trigger | Representation |
|---|---|---|
| ACTIVE | Settlement chunks loaded / players nearby | Real NPC entities, block entities, physical construction, physical caravans |
| BACKGROUND | Chunks unloaded, settlement known | Compact records; aggregate production; virtual road caravans; no entities |
| DORMANT | Far, low activity, or explicitly deprioritised | Reduced update cadence; still economically integrated over online time; no entities |

DORMANT is an optimization, not a rule change: a dormant settlement still advances while the server
runs, just less often.

### 4.2 Active/background transitions

Activation:

1. Detect that the settlement area is loaded (chunk load event or player proximity query).
2. Ensure the settlement's pending background updates are applied up to the current session tick.
3. Reconcile physical storage against the ledger.
4. Spawn only the NPCs needed for the active area, idempotently.
5. Restore building/construction state.
6. Mark ACTIVE.

Deactivation:

1. Finish or suspend current construction slices safely.
2. Serialize active NPC state into records.
3. Remove/deserialize entities without dropping items; any carried item is returned to the record.
4. Reconcile physical storage into the ledger.
5. Mark BACKGROUND.
6. Release any chunk tickets owned by the settlement.

Idempotency keys:

- `NpcRecord.activeEntityUuid` is set exactly once; if an entity with that UUID already exists, it is
  reused.
- On load, a duplicate scan removes extra entities with the same `NpcId`, keeping the oldest valid.
- Cargo transfers use a transaction ID recorded in the contract; replaying a transfer is a no-op.

### 4.3 Physical vs abstract stock reconciliation

At every transition:

```
physicalCount(item)  from loaded containers
ledgerCount(item)    virtual/physical accounting
delta = physical - ledger
```

- `delta == 0`: consistent.
- `delta > 0`: unexplained surplus → log, add to physical ledger as `UNACCOUNTED` (do not delete).
- `delta < 0`: missing stock → log, mark `LOST`, reduce virtual ledger only if the loss is
  confirmed.

Never silently adjust one side. The contract state machine references the ledger, so a missing
delivery cannot become "delivered".

## 5. Scheduler and budgets

### 5.1 Implemented structure

```
SimulationScheduler
  PriorityQueue<ScheduledTask>  (dueTick, priority, sequence)
  Map<String, ScheduledTask>    optional duplicate-control keys
  currentTick                   session-relative, supplied by SimulationClock
  budget per server tick        nanoseconds, supplied by config
```

Tasks are one-shot in Phase 1. Future settlement updates will schedule themselves again after a
successful run, using `scheduleUnique` with a stable key (for example a settlement UUID) so a
settlement cannot accumulate duplicate pending updates.

Priority numbers follow the Design Bible (lower runs first):

1. Active-world safety/correctness.
2. Active settlements and interactions near players.
3. Active transport and real Create freight.
4. Construction in loaded areas.
5. Economic/trade events.
6. Distant route planning.
7. Diplomacy and low-priority world events.

### 5.2 Implemented rules

- Ordering is deterministic: due tick, then priority, then insertion sequence.
- Due tasks run only when `currentTick >= dueTick`.
- The loop checks the nanosecond budget between tasks; zero budget executes nothing.
- Runtime failures are logged, counted and discarded; other tasks still run.
- A task may be cancelled before execution; cancellation is lazy except for keyed replacement,
  which removes the pending entry immediately.
- `scheduleUnique` replaces a pending task with the same key, providing duplicate control.
- The queue is bounded by `schedulerMaxQueueSize`; overflow throws instead of growing.
- `clear()` runs at server stop; a restart creates a new scheduler and loses pending tasks (no
  offline catch-up).

### 5.3 Proposed initial budget (INFERRED, not validated)

| Item | Initial target |
|---|---|
| Background simulation total | ≤ 2 ms per server tick |
| Single settlement update | ≤ 0.2 ms average |
| Route search slice | ≤ 1 ms per tick |
| Construction block placement | a few hundred blocks per tick, spread over time |
| Active entities per settlement | bounded by player proximity and config |

These are hypotheses for Phase 9 profiling. No performance claim is made in Phase 1.

## 6. Chunk loading policy

- Permanent tickets for settlements, NPCs, caravans or background economy: **forbidden**.
- Active areas rely on normal player chunk loading.
- Temporary tickets are allowed only for:
  - a construction site that must be physically modified;
  - loading/unloading at a station that is otherwise unloaded, if Phase 8 proves it necessary.
- Use NeoForge `TicketController` with a validation callback; bound radius, count and duration;
  release on completion, cancellation, or server stop.
- Do not use `ServerLevel.setChunkForced` for temporary work: it persists in `chunks` SavedData.

## 7. Scale considerations (10 / 50 / 100 settlements)

Design measures:

- O(1) work per settlement per scheduled update; no global all-settlements scan per tick.
- Spatial index (grid or chunk-keyed buckets) for proximity, territory and route neighbors.
- Compact records; avoid storing block-by-block data.
- Batch updates of the same type (economy, diplomacy) into a single pass.
- No entity creation for background settlements.
- Route search bounded by node/distance budget; cached until conditions change.
- Save size and load time measured at each scale; shard only if needed.
- Test scenarios must include many contracts and routes, not only settlements.

No benchmark has been run in Phase 1. Targets and claims will be established in Phase 9 with
measured tick times, queue sizes, entity counts, memory and save/load duration.

## 8. Failure modes and responses

| Failure | Response |
|---|---|
| Corrupt settlement record | quarantine record, log, continue with others |
| Unknown newer schema | refuse to load registry, disable simulation, preserve file |
| Missing content definition (building/goods) | mark instances unresolved, log; do not delete |
| Duplicate NPC entity | keep one, remove extras, log |
| Cargo ledger mismatch | record discrepancy, do not duplicate items |
| Create train disappears | contract `FAILED`/`UNCONFIRMED`, reconcile cargo |
| Chunk ticket leak | validation callback on load; release stale tickets |
| Server crash mid-save | atomic temp-file write prevents partial file; last autosave wins |
| Required mod missing on load | load rejected; unsupported profile | NeoForge mandatory dependency error; no fallback |

## 9. Phase 3 implementation status

Implemented and verified:

1. Schema 3 with explicit diplomacy world state; schema 2 → 3 migration preserving all Phase 2 data.
2. Data-driven political blocs, cultural profiles and diplomacy defaults with validated atomic reload.
3. Three blocs / five cultures with membership validation and legacy culture alias resolution.
4. Settlement culture + bloc identity validation; creation derives bloc; NPC inheritance validated.
5. Identity diagnostics and bloc/culture/diplomacy/identity commands.
6. Culture preference metadata and safe lookup API; production behavior unchanged.
7. Persistent symmetric bloc relations with defaults separate from world state.
8. 104 automated tests (Phase 3 additions included) and real server migration/command/reload tests.

Not implemented by design: trade/pricing, war/peace, treaties with effects, culture conversion,
construction, roads, logistics, warfare, optional-mod gameplay integrations.

## 10. Phase 4 implementation status

Implemented and verified:

1. Schema 4 with construction projects, building instances, farms and worker assignments; real
   schema 3 → 4 migration with backup and Phase 3 data preservation.
2. Persistent project state machine, queue, pause/resume/cancel and restart recovery.
3. Per-block physical material extraction from a real container, exact consumption and refund on
   failed placement.
4. Staged construction through the existing scheduler with no chunk force-loading and no offline
   progress.
5. Building/farm/worker records are validated on load and malformed records are quarantined.
6. 161 unit tests and 7 Minecraft GameTests; real dedicated-server construction acceptance run.

Not implemented by design: construction material refund on cancellation, NPC physical work,
automatic water-channel construction, full economic planning, Create production claims without
measured output.

## 11. Phase 5 implementation status

Implemented and verified:

1. Schema 5 with directional reputation, agreements/trade terms, conflicts and bounded diplomatic history; real schema 4 → 5 migration with backup and Phase 3/4 data preservation.
2. Relations remain the Phase 3 canonical symmetric bloc-pair state and are never duplicated by the reputation store.
3. Agreement/conflict/alliance transitions are explicit and validated centrally; malformed records are quarantined.
4. History is bounded to 512 events; active diplomacy state is stored separately and survives pruning.
5. Expiration is a bounded scheduler pass, not a per-tick scan.
6. 175 unit tests and 11 Minecraft GameTests; dedicated-server migration/commands/restart and client schema-5 load verified.

Not implemented by design: physical trade delivery, stock transfers, caravans, railway cargo, war combat, troops, weapons, Superb Warfare combat integration, player-facing diplomacy GUI.


## 12. Phase 6 implementation status

Implemented and verified:

1. Schema 6 with logical waypoints, transport-independent network connections, route snapshots and logistics requests; real schema 5 → 6 migration with backup and Phase 3/4/5 data preservation.
2. Route planning is read-only Dijkstra over persisted records; it never loads chunks, moves entities or mutates inventories.
3. Logistics requests have an explicit state machine separating route availability, dispatch and verified delivery.
4. No transport adapter is registered; physical cargo, Create railway integration, caravans and NPC logistics are deferred.
5. Expiry is a bounded scheduler pass (max 32 requests per pass); planning is never per-tick.
6. 232 unit tests and 17 Minecraft GameTests; dedicated-server commands/restart and two client runs (schema 5→6 migration and schema 6 load) verified.

Not implemented by design: physical cargo transport, stock transfer, capacity reservation, caravans, Create trains, delivery confirmation, autonomous infrastructure, NPC logistics AI, diplomacy-gated transport and a logistics GUI.


## 13. Phase 7 implementation status

Implemented and verified:

1. Schema 7 with infrastructure projects/records; real schema 6 → 7 migration with backup and Phase 3/4/5/6 data preservation.
2. Infrastructure definitions are data-driven and validated; malformed definitions never become available.
3. Needs are deterministic and derived from durable records/projects; duplicate project generation is prevented.
4. Site selection reuses the bounded Phase 4 selector and never treats unloaded chunks as empty or force-loads them.
5. Materials come only from a real local container; a pending-operation journal prevents duplicate consumption and placement.
6. Workers are administrative, conflict-safe, persisted and released on pause/cancel/fail/complete; dead NPCs are never respawned.
7. Completion requires full physical block-state validation plus container/functional checks before an infrastructure record or waypoint/network link is created.
8. 277 unit tests and 26 Minecraft GameTests; dedicated-server real construction of road/storage/workshop, restart persistence, and two client runs verified.

Not implemented by design: bridges, tunnels, multi-segment roads, stations, railways, Create trains, physical remote material delivery, visible NPC builders, automatic repair, continuous damage scanning, upgrades, terrain flattening and a GUI.


## 14. Phase 8 implementation status (COMPLETE)

Implemented:

1. Schema 10 with route decisions, segments, construction projects, crews, funding reservations, station surveys and all earlier railway/cargo records; real 7→8, 8→9 and 9→10 migrations with backups.
2. Bounded terrain-aware route planning (surface, detour, bridge, tunnel, mixed), explicit short-bridge zero-cost policy, inspectable resource cost model and provenance checks.
3. Atomic funding reservations and consumption through the existing stock ledger; no fabricated balances.
4. Persistent NPC construction crews and progressive real Create track placement with pending-operation recovery and track-graph verification.
5. Real station/package-port construction with the isolated reflective adapter.
6. Real rolling-stock assembly from a versioned data-driven catalog, including a three-carriage locomotive + boxcar + tanker composition.
7. Real Create schedule installation/start, real train movement, real package loading/unloading and verified destination delivery.
8. Bounded automatic station-site surveying with persisted candidates, scoring and rejection reasons.
9. Real Create schedule-conflict detection that preserves a player-modified schedule.
10. 331 unit tests and 37 required GameTests. Required GameTests verify autonomous construction of real track, a complete physical 4-stone delivery, curves, bridge/tunnel construction, station surveying, the catalog composition and a curved construction cursor.

Later increments completed the remaining criteria on dedicated servers: the Z-mirrored P-terminal with one internal station service and forward exit, physical S-curve, physical junction/branch network with a through chord and dead-end spur, direct B→C and multi-settlement A→B→A logistics, external production-site delivery, persistent station visits, the live reachability dispatch gate, restart during transit (including unloaded chunks), and settlement currency with live-graph operating tariffs. Phase 8 is **COMPLETE**; see `PHASE8_FINAL_REPORT.md` and `PHASE8_REQUIREMENT_MATRIX.md`. Runtime station retargeting remains unsupported and is not required.

Not implemented by design: virtual trains, fabricated cargo, offline progress or simulated arrivals.

## 15. Phase 9 implementation status (COMPLETE)

1. Persistent `SettlementSimState` per settlement (mode, last processed game time, counters, food-low latch); `BackgroundSimulationService` runs deterministic production/consumption for loaded and unloaded settlements through the existing `StockLedger`/`ProductionRule`/`ProductionEngine` with per-cycle transaction ids and at most one cycle per rule per pass (no catch-up bursts).
2. Active/background mode is observed with `ServerLevel.isLoaded(center)` without loading chunks; transitions are recorded as coalesced events and are idempotent; farm-owning settlements suppress numeric rules while active.
3. Bounded scheduler with per-tick time budget (2000 µs), task cap (64), categories, failure isolation and workload metrics; `SimulationMetrics` samples tick avg/median/p95/worst, scheduler/background pass time, load/save timings, save count and heap.
4. Persistent bounded event queue (`simulationEvents`) with coalescing, idempotent processing by id, bounded retries and `FAILED` parking.
5. Persistent virtual overland caravans (`caravans`) with deterministic dispatch/arrival/refund transaction ids, provenance, trade-treaty validation, explicit cancel/fail refunds and `RECOVERY_REQUIRED` retry; no entities, no chunks, no railway trains.
6. UUID-keyed non-physical player wallets (`playerWallets`) with zero default balances, chained journals and atomic, replay-safe, authorization-gated transfers with settlement treasuries.
7. Schema 10 plus additive Phase 9 tags; Phase 8 final saves load unchanged and were verified on a dedicated server.
8. 435 unit tests and 37 required GameTests; dedicated-server evidence for unloaded production/consumption, transitions, caravan arrival/cancel/fail and restart without offline progress, wallet restart and kick/rejoin persistence, and measured 10/50/100-settlement workloads.

Details and measurements: `PHASE9_BACKGROUND_SIMULATION.md`.

## 17. Phase 10 implementation status (COMPLETE)

1. Additive schema-10 stores `militaryOrganizations`, `militaryAssets`, `militaryMissions` and
   `militaryEngagements` (malformed records quarantined; engagement history bounded to 256; no
   schema migration required).
2. Persistent organizations owned by a settlement/bloc, real entity asset references with
   `ACTIVE`/`UNLOADED`/`DEAD` reconciliation (unloaded never treated as dead; dead never respawned),
   and supply-backed defense missions using the existing `StockLedger` reserve/consume/release.
3. Diplomacy-restricted strike plans (different blocs + active conflict; offensive dispatch refused).
4. Reflective Superb Warfare 0.8.9.2 adapter/event bridge; real combat hits/kills observed from
   `ProjectileHitEvent$HitEntity` and vanilla `LivingDeathEvent` with owner+configured-projectile
   attribution. No new economic system, treasury/wallet mutation, force-loading API in New Frontiers
   military code, simulated damage or offline progress.
5. Safe absence fallback: Superb Warfare is optional in `neoforge.mods.toml`; without it the server
   boots, the bridge stays inactive, persisted records remain readable and SW-requiring actions
   report an explicit unavailable diagnostic.
6. 446 unit tests (11 military domain tests) and 40 required GameTests (3 military) pass; dedicated
   server verified real `hpj_11` combat, supply, diplomacy, unloaded/dead asset handling, restart
   persistence, Phase 8/9 regression smoke and no-SW fallback; military pass typically 0.14-0.6 ms
   with observed worst 3.3-4.0 ms during startup/chunk activity.
7. Explicit limitations documented in `docs/phases/PHASE_10_LIMITATIONS.md`: Superb Warfare requires
   an online owner player; SW's own `VehicleEntity.keepChunkLoaded` holds its vehicle chunk loaded;
   `ShootEvent$Post` is not emitted by turrets; strike execution is planning-only; no ammo/NPC
   procurement in Phase 10.

Details: `docs/phases/PHASE_10_IMPLEMENTATION.md`, `PHASE_10_TEST_EVIDENCE.md`,
`docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`.



## 18. Phase 11 implementation status (COMPLETE)

1. Additive schema-10 stores (no schema bump, missing tags load empty, malformed records quarantined):
   `urbanPlans`, `settlementProfiles`, `marketOffers`, `marketTransactions` (bounded 512),
   `finishedPurchases`, `migrations`, `regionalEvents` (bounded 128), `foundings`,
   `factionEngagements` (bounded 256); `militaryAssets` also persists optional `ammoCount`
   (backward-compatible default 0). Phase 9/10 saves load unchanged; Phase 11 p03 save was restarted
   on a dedicated server with 4 streets, 7 completed parcels/buildings, capacities/jobs and
   regional profile preserved.
2. Urban plans persist survey cells/cursor, streets, parcels, occupancy/jobs and project links.
   Construction still uses persisted projects/buildings; unloaded chunks pause work.
3. Markets/trades/finished purchases are UUID-keyed replay-safe; `marketTransactions` is bounded,
   `finishedPurchases` retains purchase status/delivery/debit provenance and `offer` records keep
   physical storage positions and bounded demand/units/budget.
4. Regional profiles, migrations, foundings and bounded grounded events persist; migration/founding
   receipt is idempotent and abstracts population/NPC identity without teleporting entities.
5. Faction engagements are bounded; conflict/ceasefire state remains in Phase 5 diplomacy records;
   scoreboard teams are rebuilt from persisted state after restart; unloaded NPCs/entities are not
   treated as dead.
6. Performance: synthetic bounded-pass harness measures 10/50/100 settlements; dedicated p03
   verifies sourced assets and persistence. Caveats are documented in `PHASE_11_LIMITATIONS.md`.

Details: `docs/phases/PHASE_11_IMPLEMENTATION.md`, `PHASE_11_TEST_EVIDENCE.md`,
`PHASE_11_LIMITATIONS.md`, `docs/assets/BUILDING_ASSET_CATALOG.md`.
