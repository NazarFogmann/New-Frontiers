# Create Railway Integration Research

**Create version inspected:** 6.0.10 (published jar) and `mc1.21.1/dev` at
`1526635fb69afb525577c13479fd3a4ca90032fb` (declares 6.0.11)
**Minecraft:** 1.21.1
**NeoForge:** Create declares `[21.1.219,)`; tested here on 21.1.268
**Source:** https://github.com/Creators-of-Create/Create
**Licence:** code MIT; assets All Rights Reserved (`LICENSE.md`)

This document answers the twelve mandatory railway questions with evidence, then defines the
integration boundary. Claims marked **VERIFIED** were checked in Create source and/or the released
6.0.10 bytecode (`javap`). No train was assembled or driven in Phase 0, so behavioural claims that
require an actual trip are marked accordingly.

## 1. How Create represents trains (foundation)

| Fact | Evidence | Status |
|---|---|---|
| A train is a plain Java object, not an entity | `com.simibubi.create.content.trains.entity.Train` is a class with no `Entity` superclass | VERIFIED |
| All trains live in a global manager | `Create.RAILWAYS` is a `GlobalRailwayManager`; `public Map<UUID, Train> trains` | VERIFIED (source + `javap`) |
| Trains are persisted in a `SavedData` | `RailwaySavedData extends SavedData`, stored as `create_tracks` in the **overworld** data storage | VERIFIED |
| Saved train data includes schedule runtime and navigation | `Train.write(...)` puts `Runtime` and `Navigation`; `Train.read(...)` restores them | VERIFIED |
| Train identity is a UUID | `public UUID id`, written as `Id` and used as the map key | VERIFIED |
| Trains tick once per server tick from the overworld | `CommonEvents.onServerWorldTick` calls `Create.RAILWAYS.tick(world)`; `GlobalRailwayManager.tick` returns immediately for non-overworld levels | VERIFIED |
| Carriages are also logical objects | `Carriage` holds `TravellingPoint`s and a `TrainCargoManager`; physical `CarriageContraptionEntity` instances are created only when needed | VERIFIED |
| There is no formal train API | No `create.api` train package; train classes are public implementation classes | VERIFIED |

Consequence: New Frontiers can observe and drive trains **without** loading chunks, but it must not
assume entities exist for them.

## 2. The twelve required questions

### Q1. Can New Frontiers detect existing Create trains?

**YES — VERIFIED.**

- `Create.RAILWAYS.trains` is a public `Map<UUID, Train>` (`GlobalRailwayManager.java`).
- `RailwaySavedData.load(server)` returns the persisted data with `getTrains()`.
- Each train has a stable `UUID id` and a display `Component name`, owner UUID, carriage list and
  graph reference.

Detection can be done entirely on the server thread from the overworld tick. No entity scan is
needed.

### Q2. Can it inspect schedules and destinations?

**YES, at implementation-class level — VERIFIED.**

- `Train.runtime` is a `ScheduleRuntime` with public fields:
  `schedule`, `isAutoSchedule`, `paused`, `completed`, `currentEntry`, `state`, `currentTitle`,
  `ticksInTransit`.
- `Schedule.entries` is a public `List<ScheduleEntry>`; each entry has an `instruction` and
  condition columns.
- The destination instruction (`DestinationInstruction`) exposes `getFilter()`; the resolved
  destination is also visible as `Train.navigation.destination` (`GlobalStation`).
- `Train.currentStation` is the UUID of the station the train is currently at, and
  `getCurrentStation()` resolves it through the graph.

Limitations: the schedule model is implementation data, not a read-only API; conditions are
arbitrary objects and their meaning must be interpreted by the integration. `Navigation.destination`
is only meaningful while a route is active.

### Q3. Can it determine whether a train is currently operational?

**PARTIAL — fields are verified; the interpretation is inferred.**

Useful public state:

- `train.invalid` — the train is removed from `RAILWAYS.trains` when set.
- `train.derailed`
- `train.speed`, `targetSpeed`, `throttle`
- `train.navigation.waitingForSignal`, `ticksWaitingForSignal`
- `train.runtime.paused`, `completed`, `currentEntry`, `state`
- `train.status.navigation`, `status.track`, `status.conductor` (flags backing status messages)
- `train.carriageWaitingForChunks` (non-negative while a carriage waits for chunks)
- `TrainStatus` methods are transient UI messages (`endOfTrack`, `highStress`, `crash`,
  `failedNavigation`), not a persistent failure log.

There is no single `isOperational()` API. New Frontiers must derive a health state from these fields
and define its own semantics (e.g. "idle at station", "in transit", "waiting for signal",
"derailed", "stuck"), with timeouts.

### Q4. Can it create or modify schedules through supported APIs?

**YES at public-class level; no official API contract — VERIFIED.**

- `ScheduleRuntime#setSchedule(Schedule schedule, boolean auto)` is public.
- `Schedule` has a public constructor `Schedule(List<ScheduleEntry>, boolean cyclic, int savedProgress)`.
- `ScheduleEntry` has a public constructor taking an instruction and condition columns.
- `DestinationInstruction` is public and its label/filter can be set through the text instruction
  API; `ScheduleInstruction` has `write/read` and type registration.
- `StationBlockEntity.applyAutoSchedule()` is a working in-mod example:
  `imminentTrain.runtime.setSchedule(schedule, true)` after reading a schedule item from the station
  depot.

Caveats:

- Create's UI sends `ScheduleEditPacket`; that packet is a client→server editing path, not a
  server-side automation API.
- Schedules are normally created from a `ScheduleItem`; constructing them in code is possible but
  must round-trip through `write/read` to prove validity.
- Doing this is not guaranteed stable across Create versions; the adapter must be version-pinned and
  tested.

### Q5. Can cargo contracts be associated with actual trains?

**YES, as New Frontiers bookkeeping — VERIFIED concept.**

- Create has no contract concept; New Frontiers stores `train UUID ↔ contract ID`.
- Train UUIDs are persisted and stable across save/load (`Id` in `Train.write`).
- If a train disappears, it is either absent from `RAILWAYS.trains` or `invalid`; the contract must
  enter a failure/reconciliation state, never "delivered".

This association is only a correlation key. It does not prove cargo moved.

### Q6. Can it load and unload physical cargo at stations?

**PARTIAL — no generic cargo API; several verified mechanisms exist.**

Verified facts:

1. **Bulk cargo lives in carriage contraption inventories**, exposed as
   `Carriage.storage` (`TrainCargoManager extends MountedStorageManager`).
   `storage.getAllItems()` returns a combined item handler, but
   `MountedStorageManager.getAllItems()` calls `assertInitialized()` and throws
   `IllegalStateException("MountedStorageManager is uninitialized")` if the carriage storage has not
   been initialized.
2. **Stations do not expose a general cargo inventory.** `StationBlockEntity` has a
   `DepotBehaviour` restricted to schedule items (`onlyAccepts(AllItems.SCHEDULE::isIn)`), not a
   freight buffer.
3. **Package ports provide automated package transfer.** `GlobalStation.runMailTransfer()` iterates
   `connectedPorts` (`BlockPos → GlobalPackagePort`) and moves packages between postbox inventories
   and carriage inventories. If a postbox chunk is unloaded, it uses
   `GlobalPackagePort.offlineBuffer` (an 18-slot `ItemStackHandler`) instead. This is a supported
   Create mechanism and can transfer real package items while the station block entity is not
   loaded.
4. **Bulk loading/unloading is physical logistics**: funnels, chutes, arms, portable storage
   interfaces, contraption-mounted inventories, etc. Create does not provide a "load 64 iron into
   train X" API.
5. **Physical station interaction requires the station chunk to be loaded** for block entities and
   logistics blocks to tick. `StationUnloadedCondition` explicitly tests
   `ServerLevel.isPositionEntityTicking(stationPos)` and waits while it is false.

Implication: New Frontiers must either

- use Create's package system for freight (packaged goods) — real items, real train, automated at
  stations, with offline buffers; or
- build physical loading infrastructure at stations and load chunks in a bounded window while
  loading/unloading; or
- require stations to be in normally loaded areas.

The choice is a Phase 8 design decision and must be tested. Bulk cargo cannot be teleported into a
train; that would violate the physical-transport rule.

### Q7. Can it detect successful physical delivery?

**PARTIAL — possible only by observation, not by event.**

There is no delivery event and no "contract complete" signal in Create. Observable facts:

- arrival: `train.getCurrentStation()` becomes the destination station; `runtime.destinationReached()`
  is invoked by `Train.arriveAt(station)`; `runtime.currentEntry` advances; `runtime.completed` may
  become true at the end of a schedule.
- cargo delta: compare carriage storage snapshots before/after, and destination storage contents.
- station presence: `GlobalStation.getPresentTrain()` returns a train whose `currentStation` is that
  station; the block-entity `trainPresent` flag is only refreshed while the station chunk ticks.

Therefore New Frontiers can verify a delivery only if it:

1. records the cargo manifest at loading;
2. observes the train's arrival at the destination (and that it is the same train UUID);
3. observes the cargo leaving the train and/or arriving in a destination inventory;
4. requires the station chunk to be loaded for physical inventory interactions (or uses package
   offline buffers, which are observable).

If any step cannot be observed, the contract is `UNCONFIRMED`, not `DELIVERED`.

### Q8. Can it detect failed or interrupted delivery?

**PARTIAL — state flags, no event.**

Detectable signals:

- train removed (`invalid`, absent from `RAILWAYS.trains`);
- `derailed`;
- `status.track` / `status.navigation` flags and `TrainStatus` messages;
- `navigation.waitingForSignal` for a long time;
- `runtime.paused` / no progress;
- `carriageWaitingForChunks` stuck;
- schedule completion without cargo delta;
- server restart (all trains stop; contract must be re-evaluated after load);
- manual interference (train disassembled, schedule replaced, cargo removed).

New Frontiers must implement explicit timeouts and a cargo reconciliation policy (return to origin,
mark lost, or keep reserved) — never silently mark delivered.

### Q9. Can it determine whether a station or route is unavailable?

**PARTIAL — station identity persists; live availability does not.**

- Stations are `GlobalStation` edge points inside a persisted `TrackGraph`; they survive chunk
  unload and restart, with `name`, dimension, block-entity position and `assembling` state.
- `GlobalStation.canNavigateVia(node)` returns false while `assembling`.
- Route existence can be tested with `Navigation.findPathTo(station, maxCost)` / `findPathTo(list,
  maxCost)`, which returns a `DiscoveredPath` or `null`.
- `StationUnloadedCondition` is the canonical way to detect that a station's block entity is not
  entity-ticking.
- Live station state such as `trainPresent` is a block-entity field and is not queryable while the
  chunk is unloaded.

So "station exists" and "station is currently usable" are distinct. A station is usable for
physical work only when its chunk is loaded; path availability can be computed from the graph
without chunk loading.

### Q10. What happens when a route passes through unloaded chunks?

**VERIFIED from source: the train keeps moving logically; carriage entities disappear; no chunks are
ticketed.**

- `GlobalRailwayManager.tick(level)` ticks trains every server tick (overworld), independent of the
  train's chunk state.
- `Carriage.manageEntities` removes carriage entities when their chunk is not active
  (`CarriageEntityHandler.isActiveChunk`), and `CarriageContraptionEntity` sets `leftTickingChunks`
  when it leaves a ticking chunk.
- A grep of the entire `content/trains` package found **no** `ChunkTicket`, `forceLoad`,
  `setChunkForced` or chunk-loading calls.
- `Train.tick` keeps advancing the logical position; `carriageWaitingForChunks` only pauses movement
  when a carriage entity's look-ahead chunk is inactive for a player-passenger case.
- `StationUnloadedCondition` exists precisely because stations can be unloaded while a train is
  travelling.

Implication for the strict project rule: a Create train crossing unloaded chunks is **Create's real
physical train simulation**, not a virtual New Frontiers train. It is acceptable. What is not
acceptable is New Frontiers inventing movement without Create. Physical loading/unloading still
requires a loaded station environment (or package offline buffers).

### Q11. Can Create trains operate without a player nearby?

**YES — VERIFIED from source; no runtime trip test was performed.**

There is no player-proximity check in `Train.tick` or `Navigation.tick`. Trains tick globally on the
server. Carriage entities are created only in active chunks, so a train far from players exists as
logical train + saved carriage data until a chunk becomes active again.

This is exactly the behaviour New Frontiers needs for autonomous freight: the train runs while the
server runs, without a player escort.

### Q12. What happens to trains during server shutdown and restart?

**VERIFIED from source: trains are saved and restored, including schedule progress and navigation;
they do not advance while the server is down.**

- `RailwaySavedData.save` writes graphs, signal blocks, trains and a dimension palette.
- `Train.write` persists carriages, spacing, speed, throttle, fuel, name, current station, signals,
  runtime (`ScheduleRuntime.write`) and navigation.
- `Train.read` restores them and re-reserves the current station.
- The data is stored in the overworld `create_tracks` `SavedData`; Minecraft saves it on world save
  and on server stop (observed in the Phase 0 server logs: "Saving worlds/chunks").
- Trains resume ticking after load. No offline travel occurs because no ticks elapse while the
  server is stopped.

Not tested in Phase 0: an actual train + schedule surviving a restart. Source evidence is strong,
but this remains **NOT VERIFIED** behaviourally until Phase 8.

## 3. Cargo, stations and the physical-transport rule

Create distinguishes:

- **Package logistics** — addressable `PackageItem`s, postboxes, package ports, train mail transfer.
  This is automated and can use offline buffers when a postbox chunk is unloaded.
- **Bulk logistics** — items in contraption inventories, moved by funnels/chutes/arms or player
  interaction. There is no station-level bulk API.

For New Frontiers this yields two compliant freight models:

| Model | Physical proof | Automation | Risk |
|---|---|---|---|
| Packaged freight | Package items in carriage storage, moved by `runMailTransfer` | High (offline buffers) | Package size limits; not all goods are packages; still must verify item counts |
| Bulk freight | Items in carriage inventories, loaded by physical logistics | Requires station infrastructure and loaded chunks | Complex automation; chunk windows; inventory access caveats |

Neither model may complete a contract by timer. Delivery must be evidenced by inventory state and
train position.

## 4. Integration architecture (isolation)

The core must not link against Create classes. Proposed boundary:

```
com.newfrontiers.integration.railway
  RailwayService            (core interface: stations, trains, contracts, health)
  RailwaySnapshot           (plain records: train IDs, positions, states, cargo)
  RailwayUnavailable        (null-object implementation used when Create is absent)

com.newfrontiers.integration.create
  CreateRailwayService      (only loaded when Create is present)
  CreateRailwayBootstrap    (reflection/ServiceLoader entry point)
```

Rules:

1. Detect presence with `ModList.get().isLoaded("create")` only.
2. Load `CreateRailwayService` reflectively (or through a separate source set/jar) **after** the
   check; never mention Create types in the core.
3. Pin the supported Create version range in `neoforge.mods.toml` (`[6.0.0,7.0.0)` for now) and in
   the adapter.
4. If Create is absent or fails to initialise, `RailwayService` is the `RailwayUnavailable`
   implementation. Rail contracts are rejected; road caravans remain available.
5. Poll train state from the server tick at a bounded interval (not every tick for every train);
   cache snapshots per settlement.
6. No mixins/reflection into private train internals by default. If a required operation has no
   public path, document the exact field/method, why it is needed, the risk, and request approval.

## 5. Proposed Phase 8 freight flow

1. Settlement creates a rail cargo request with origin/destination stations, item manifest, mass,
   deadline.
2. Origin reserves the physical items in real storage (or a package buffer).
3. The adapter selects an existing assembled train with a compatible station route, or reports that
   none exists (no train creation in the first iteration).
4. A schedule is built with destination instructions (origin → destination) and set via
   `ScheduleRuntime.setSchedule`.
5. Loading is performed physically:
   - package model: place packages in the station's connected postbox/port and let mail transfer run;
   - bulk model: station logistics loads the carriage inventories; chunk window if required.
6. On departure, the contract becomes `IN_TRANSIT` with a manifest snapshot and train UUID.
7. On arrival, the adapter verifies station + train UUID + cargo delta + destination inventory.
8. On success, the contract becomes `DELIVERED` and the destination stock is credited.
9. On timeout/failure/restart, the contract becomes `FAILED`/`UNCONFIRMED` and cargo is reconciled.

Every transition is logged with evidence (train UUID, station UUID, tick timestamps, item counts).

## 6. Verification plan for Phase 8

| Test | Method | Success criterion |
|---|---|---|
| Discover an assembled train | Build a small track + station + train in a test world; list `RAILWAYS.trains` | Train UUID and name observed |
| Read schedule | Read `runtime.getSchedule()` and destination filter | Matches the in-game schedule |
| Set schedule | Build a two-station schedule and set it | Train departs and arrives |
| Unloaded route | Send a train through chunks with no player | Train position advances; carriage entities absent |
| Station unloaded | Observe a station with no player | `StationUnloadedCondition` behaves as expected; no crash |
| Package delivery | Two stations with postboxes/ports | Package items leave origin, appear at destination; counts conserved |
| Bulk delivery | Funnels/arms at both stations | Items move only with a real train; counts conserved |
| Failure | Remove track / block signal / disassemble train | Contract becomes FAILED/UNCONFIRMED, not DELIVERED |
| Restart | Save with a train in transit, restart | Train resumes; no offline distance; contract state consistent |
| No Create | Remove Create | Railway service unavailable; no virtual train; core loads |

None of these were executed in Phase 0; they are the acceptance tests for Phase 8.

## 7. Limitations and risks

- **No official API.** Public classes can change between minor Create versions. Pin and test.
- **No delivery events.** Polling and inventory evidence are mandatory.
- **Cargo inventory access may throw** when storage is uninitialized; guard and treat as
  "unobservable", not "empty".
- **Station liveness requires a loaded chunk**; package offline buffers are the exception, not a
  general solution.
- **Train movement through unloaded chunks is Create's own behaviour**, but physical loading and
  unloading are not automatic for bulk goods.
- **Schedule construction in code is untested**; validate via write/read and a real trip.
- **Create assets are All Rights Reserved**; do not copy models/textures/sounds. Code is MIT, but
  the integration should still be independent.
- **Create is optional**: the core must compile and run without it. In Phase 0 no Create classes are
  referenced at all.
