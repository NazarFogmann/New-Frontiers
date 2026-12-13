# Persistence and Simulation Design

**Status:** Phase 0 design. No settlement simulation is implemented yet. The only implemented
component is the server-only `SimulationClock`.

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
schemaVersion: int
settlements:   Map<UUID, SettlementRecord>
npcs:          Map<UUID, NpcRecord>
waypoints:     WaypointGraph
stations:      Map<UUID, StationRecord>
contracts:     Map<UUID, CargoContract>
relations:     Map<RelationKey, Relation>
diplomacyLog:  bounded list
nextIds:       counters (if any non-UUID ids are used)
```

Why the overworld: it is always present on a dedicated server, it is the dimension Create uses for
its global railway data, and it avoids duplicating global state per dimension.

Why one registry initially: at 100 settlements, a compact record set is far smaller than the chunk
data Minecraft already saves. Sharding into per-settlement `SavedData` files is a later optimization
if profiling shows a load/save problem; it must not be added speculatively.

### 2.2 Record design

- Fixed, small header fields are stored directly in NBT.
- Collections are stored as lists of compounds with a `formatVersion` per record type.
- Item keys use `ResourceLocation` + data components where needed; quantities are `long`.
- Positions are stored as dimension + block coordinates, never as chunk references.
- No `ItemStack` is stored for abstract stock; abstract stock is item-id + count, materialized only
  when physical storage is available.

Consider using Minecraft `Codec`s with `NbtOps` for record serialization. Benefits: validation,
composable fields, easier tests. Costs: boilerplate. **Proposed:** Codecs for domain records,
with an explicit envelope `schemaVersion` and migration functions.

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
root.schemaVersion = 1
```

On load:

1. Read `schemaVersion`.
2. If missing, treat as 0 and run the 0→1 migration.
3. If greater than the current version, **do not load**: log an error, mark the world data
   read-only/disabled, and leave the file untouched. Downgrading is not attempted.
4. Run migrations in order, each a pure function on NBT plus a validation step.
5. Before writing a migrated file, copy the original to `newfrontiers_world.nbt.bak-<version>-<time>`.
6. Validate the migrated structure before accepting it.

Migrations are code, not datafixers: Minecraft's `DataFixTypes` does not know our schema.

### 2.5 Save flow and crash safety

- All mutations occur on the server thread and call `setDirty()`.
- NeoForge 21.1's `SavedData.save(File, Provider)` serializes on the server thread, then writes via
  `IOUtilities.withIOWorker(...)`, `writeNbtCompressed(...)`, a temporary file, `force(true)` and an
  atomic move. **VERIFIED source.**
- A crash between saves loses at most the progress since the last autosave. That is acceptable and
  is not "offline progress"; the lost interval was online but unsaved.
- On load, validate invariants. A corrupt settlement record is quarantined (kept in the file, marked
  invalid, excluded from simulation) rather than deleted.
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

### 5.1 Structure

```
SimulationScheduler
  PriorityQueue<ScheduledTask>  (dueTick, priority, settlementId, task)
  perSettlementNextTick map
  budget per server tick (nanoseconds)
  task slices
```

Priorities (from the Design Bible):

1. Active-world safety/correctness.
2. Active settlements and interactions near players.
3. Active transport and real Create freight.
4. Construction in loaded areas.
5. Economic/trade events.
6. Distant route planning.
7. Diplomacy and low-priority world events.

### 5.2 Rules

- No settlement is updated every tick by default.
- Stagger settlement updates by a deterministic phase (hash of UUID) to avoid spikes.
- Each update has a cost estimate; the scheduler stops when the budget is exhausted and resumes next
  tick.
- A task may be cancelled and rescheduled (route replanning, construction pause).
- Queue size is bounded; overflow is logged and degrades to slower cadence, never unbounded growth.
- Budgets are configuration values, set after profiling.

### 5.3 Proposed initial budget (INFERRED, not validated)

| Item | Initial target |
|---|---|
| Background simulation total | ≤ 2 ms per server tick |
| Single settlement update | ≤ 0.2 ms average |
| Route search slice | ≤ 1 ms per tick |
| Construction block placement | a few hundred blocks per tick, spread over time |
| Active entities per settlement | bounded by player proximity and config |

These are hypotheses for Phase 9 profiling. No performance claim is made in Phase 0.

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

No benchmark has been run in Phase 0. Targets and claims will be established in Phase 9 with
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
| Optional mod missing on load | integration unavailable; core continues |

## 9. What Phase 1 must implement (minimum)

1. `NewFrontiersWorldData` with `schemaVersion = 1`.
2. `SettlementRecord` with id, name, culture, bloc, dimension, center, stage, population.
3. A debug command to create/list/inspect a settlement.
4. Save/load round-trip test (game test or dedicated server restart).
5. No economy, no NPC entities, no construction.

This keeps the first playable increment small while proving the persistence foundation.
