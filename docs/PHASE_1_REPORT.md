# Phase 1 Report — Settlement Prototype & Persistent World Data

**Date:** 2026-12-13
**Overall status:** **COMPLETE**

## 1. Summary

Phase 1 implements the first persistent settlement foundation:

- immutable settlement records with stable UUIDs and validated metadata;
- overworld `SavedData` registry with schema version 1;
- safe rejection of future schemas without parsing, downgrading or overwriting;
- per-record quarantine so one malformed record cannot destroy the registry;
- explicit dirty tracking for add, update and delete;
- bounded, deterministic scheduler skeleton with budget and cancellation;
- server-side debug commands for create/list/inspect/delete;
- 50 automated tests;
- fresh-world dedicated-server command and restart verification;
- persistence verified for a settlement whose chunk is not loaded;
- optional Create + Superb Warfare co-install verified.

No NPC, economy, construction, diplomacy or logistics gameplay was added.

## 2. Implementation

### 2.1 Classes and packages

```
com.newfrontiers.settlement
  SettlementRecord           immutable record, NBT serialisation, validation
  SettlementStage            stable string ids (camp, outpost, village, town, industrial_center)
  SettlementDataException    checked persistence/validation failure
  ContentIds                 culture/faction identifier normalisation
  SettlementService          server-side registry facade and creation/deletion

com.newfrontiers.core.persistence
  NewFrontiersWorldData      SavedData schema 1, quarantine, read-only protection

com.newfrontiers.core.simulation
  SimulationScheduler        bounded one-shot task queue (due, priority, sequence)

com.newfrontiers.core.commands
  NewFrontiersCommands       /newfrontiers settlement create|list|inspect|delete

com.newfrontiers.core.server
  ServerLifecycle            loads registry, starts/stops scheduler, clears service
```

### 2.2 Data model

`SettlementRecord` fields:

| Field | Type | Rules |
|---|---|---|
| `id` | UUID | required, unique, stable |
| `name` | String | trimmed, non-empty, max 64, no control characters |
| `cultureId` | String | normalised resource location; bare values get `newfrontiers:` |
| `factionId` | String | normalised resource location |
| `dimension` | `ResourceKey<Level>` | persisted as dimension location string |
| `center` | `BlockPos` | persisted as exact `asLong()` value |
| `stage` | `SettlementStage` | persisted by stable id; unknown values rejected |
| `population` | int | non-negative |
| `foundedTick` | long | non-negative |

`foundedTick` is the **server session tick** at creation (`MinecraftServer.getTickCount()`). It is
metadata, not a scheduling deadline; no simulation progress is derived from it after restart.

Culture/faction registries are intentionally not implemented. `newfrontiers:unassigned` is the
documented placeholder; bare values such as `north_american` normalise to
`newfrontiers:north_american`.

### 2.3 Persistence

- Registry: overworld `SavedData` named `newfrontiers_world`.
- File observed in the dedicated-server test: `run/world/data/newfrontiers_world.dat` (343 bytes
  with two settlements).
- Root schema: `schemaVersion`, `settlements` list, `rejected` list.
- Add/update/delete mark the data dirty; `ServerLifecycle` loads the registry on server start and
  clears the service on stop.
- No chunk is loaded by any persistence or command path.
- NeoForge's atomic SavedData write is used; no custom disk-writing thread exists.

Schema safety:

1. Missing/invalid `schemaVersion` → read-only, exact error logged.
2. Newer schema → never parsed, never downgraded; read-only and original NBT preserved.
3. Older schema → explicit migration chain; no version-0 format exists, so version 0 is rejected.
4. Malformed individual record → quarantined with reason and re-saved verbatim.
5. Root-level malformation → whole registry read-only; original tag preserved.
6. Read-only data ignores dirty requests and returns the preserved tag from `save`.

### 2.4 Scheduler

`SimulationScheduler` is a small server-side one-shot scheduler:

- ordering: due tick → priority → insertion sequence;
- `tick(currentTick, budgetNanos)` runs only due tasks and checks the nanosecond budget between
  them; zero budget executes nothing;
- runtime exceptions are logged, counted and discarded;
- bounded queue (`schedulerMaxQueueSize`, default 4096); overflow throws
  `RejectedExecutionException`;
- `scheduleUnique` replaces a pending task with the same key and removes the old entry immediately;
- `clear()` on server stop; a restart creates a fresh scheduler, so no offline catch-up;
- no thread creation and no Minecraft world access.

Server integration uses `SimulationClock.ticksThisSession()` and `schedulerBudgetMicros`
(default 2000 µs). No settlement update task is registered in Phase 1.

### 2.5 Debug commands

All require permission level 2 (console/op):

```text
/newfrontiers settlement create <name> <culture> <faction>
/newfrontiers settlement list
/newfrontiers settlement inspect <uuid>
/newfrontiers settlement delete <uuid>
```

Creation:

- generates a UUID;
- uses the command source's current dimension and block position;
- stage `camp`, population `1`;
- records `MinecraftServer.getTickCount()`;
- validates name and content identifiers; failures are returned as command errors.

Deletion is UUID-exact and removes at most one record. Unknown UUIDs, invalid names and invalid
content identifiers were exercised. Duplicate names are allowed (UUID is identity).

## 3. Verification

### 3.1 Automated tests

Command: `gradlew.bat test --console=plain`

Result: **PASS — 50 tests, 0 failures, 0 errors.**

| Suite | Tests |
|---|---:|
| `SettlementRecordTest` | 16 |
| `NewFrontiersWorldDataTest` | 21 |
| `SimulationSchedulerTest` | 13 |

Coverage includes: valid record creation, UUID distinctness, name/population/tick validation,
stable stage serialisation, unknown stage rejection, dimension and exact BlockPos round-trip,
single/multiple/deletion/update round-trip, dirty behavior, duplicate handling, malformed-record
quarantine, future-schema read-only/no-downgrade, missing/malformed root rejection, scheduler due
time, ordering, budget, zero budget, cancellation, failure isolation, keyed replacement, queue bound
and clear/no-catch-up.

### 3.2 Build

Command: `gradlew.bat build --console=plain`

Result: **PASS.** Jar: `build/libs/newfrontiers-0.1.0.jar`.

### 3.3 Client launch

Command: `gradlew.bat runClient --console=plain`; window closed normally after the main menu.

Result: **PASS.** LWJGL 3.3.3, main menu reached, `New Frontiers 0.1.0 initialising (Phase 1
settlement foundation)`, `Stopping!`, exit 0.

Log: `docs/evidence/phase1_client_final.log` (and the earlier `phase1_client.log`).

### 3.4 Dedicated server and persistence

Fresh world (`run/world` moved to `run/world.phase0.bak` before the test).

Run 1:

- `gradlew.bat runServer --console=plain`, RCON `stop`;
- registry loaded as schema 1 with 0 settlements;
- created `Alpha Settlement` at the console source position, `Far Settlement` at
  `10000 100 10000`, `Delete Me` at `-2500 70 1800`;
- `execute if loaded 10000 100 10000` returned **Test failed**, proving the far settlement's chunk
  was not loaded;
- list showed 3 settlements;
- inspect showed exact metadata;
- deleting `Delete Me` twice: first succeeded, second reported not found;
- invalid UUID reported not found;
- empty name and invalid culture were rejected with clear messages;
- stopped normally, writing `newfrontiers_world.dat`.

Run 2 (restart):

- registry loaded as schema 1 with 2 settlements, 0 quarantined;
- list and inspect returned the same UUIDs and metadata, including the far/unloaded settlement;
- `execute if loaded 10000 100 10000` again returned **Test failed**;
- stopped normally.

Result: **PASS**.

Logs: `docs/evidence/phase1_server1.log`, `docs/evidence/phase1_server2.log`,
`docs/evidence/phase1_server_final.log`.
Command evidence: `docs/evidence/phase1_commands_run1.log`,
`docs/evidence/phase1_commands_restart.log`, `docs/evidence/phase1_commands_final.log`.

### 3.5 No optional mods

The runs above used an empty `run/mods`, so the core loaded and all commands worked without Create
or Superb Warfare. Integration log lines reported both optional mods absent.

### 3.6 Optional-mod co-install

Create 6.0.10 + Superb Warfare 0.8.9.2 + Kotlin for Forge 5.13.0 were installed in `run/mods`.

Result: **PASS (load and commands).** Both integrations were detected, the existing registry loaded,
list worked, a new settlement was created and listed. No optional mod is required by the core.
Weapons/vehicles/trains were not exercised.

Log: `docs/evidence/phase1_server_optional.log`.

### 3.7 Not verified

| Item | Status | Note |
|---|---|---|
| Runtime future-schema refusal against a real save file | NOT VERIFIED at runtime | Covered by automated NBT tests; no NBT editor was used to mutate the world file |
| Chunk-load resistance measured independently of `execute if loaded` | PARTIAL | Far record created and read while the chunk reported unloaded; no direct chunk-state instrumentation |
| Scheduler with real settlement tasks | NOT VERIFIED | No settlement task exists in Phase 1; scheduler is unit-tested |
| Client with optional mods | NOT VERIFIED | Optional co-install was server-only |
| Save migration 1→2 | NOT APPLICABLE | Schema 2 does not exist yet |

## 4. Git

| Item | Value |
|---|---|
| Starting HEAD | `9233680bae3590abd87dd78a2b81ba47033c72b1` |
| Phase 1 commit | `151ec1a75c7688f044b4638aadc7d6e1cd36161a` |
| Final HEAD | commit tagged `phase-1-final` (exact hash in the Phase 1 final message) |
| Tag | `phase-1-final` |
| Bundle | `E:\New Frontiers Backups\phase1\newfrontiers-phase1.bundle` |
| Bundle verification | `git bundle verify` and clone checks performed; results in the final message |
| Clone build | verified from the bundle clone; result in the final message |
| Working tree | clean at phase end |

## 5. Known limitations

1. `foundedTick` is the server session tick, not world day/time. This is deliberate to avoid
   implying offline progression; documented in code and this report.
2. Settlement names are not unique. UUID is the identity; duplicate-name policy is deferred.
3. There is no edit command or GUI. `NewFrontiersWorldData.update` exists and is tested, but no
   command exposes it.
4. The quarantine list is not capped. A pathological save with many bad records will retain them;
   they are preserved rather than silently deleted.
5. Read-only future-schema behavior is unit-tested, not exercised against a real world file.
6. The scheduler is a skeleton: no settlement tasks, no task priorities in use, no profiling.
7. No chunk loading, NPCs, economy, construction, diplomacy, logistics, trains or GUI.
8. Optional-mod co-install was only load-tested on the dedicated server.
9. No migration exists yet; schema 2 will require both a migration and a backup step.
10. Commands are developer tools and may change without compatibility guarantees.

## 6. Next phase recommendation

Phase 2 should implement NPC identity and the first economy loop, without transport or construction:

1. `NpcRecord` with stable UUID, settlement link, profession placeholder, home/workplace references,
   needs fields and dead/alive state.
2. A registry section for NPCs, schema 2, plus a tested 1→2 migration and backup step.
3. Active entity representation with idempotent spawn/despawn and duplicate detection.
4. A physical/abstract stock ledger with conservation invariants and unit tests.
5. Production/consumption recipes integrated over server session ticks using the scheduler.
6. Player-facing inspection commands for NPCs and stock.
7. Restart and chunk-transition tests, including no duplication of NPCs or items.

Phase 2 should not begin until the user explicitly requests it.
