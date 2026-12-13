# Phase 2 Report — NPC Identity, Population Records & Economic Foundation

**Date:** 2026-12-13
**Overall status:** **COMPLETE** (the physical↔abstract transfer bridge is intentionally **not
implemented**; the physical adapter is **NOT VERIFIED** at runtime)

## 1. Summary

Phase 2 adds:

- persistent NPC identity independent of the Minecraft entity;
- explicit `alive`/`dead` life state and a validated needs model;
- a registered passive `newfrontiers:npc` physical entity with NPC UUID persistence;
- idempotent spawn/reconcile, duplicate cancellation and chunk-unload safety;
- a real schema 1 → 2 migration with a pre-save backup;
- an integer abstract stock ledger with reservations, atomic transactions and conservation tests;
- scheduler-driven production/consumption using the existing bounded scheduler;
- NPC, stock and economy debug commands.

No Phase 3 content was added.

## 2. Repository baseline

| Item | Value |
|---|---|
| Starting HEAD | `1cf2acb3ea7bedab848fc9e5360e4f811be027a1` |
| Branch | `main` |
| Working tree at start | clean |
| Phase 1 tag | `phase-1-final` |
| Phase 0 tag | `phase-0-final` |

The Phase 1 report did not contain a final hash; the actual repository hash was used, not invented.

## 3. Implementation

### 3.1 Classes and packages

```
com.newfrontiers.npc
  NpcRecord                 immutable persistent identity/state
  NpcLifeState              ALIVE / DEAD, stable ids
  NpcNeed / NpcNeeds        validated need values and pure decay
  NpcDataException
  NpcEntity                 passive PathfinderMob representation
  NpcRegistry               entity type + attributes
  NpcClientSetup/NpcRenderer  client-only vanilla-villager renderer
  NpcService                registry + physical reconciliation

com.newfrontiers.economy
  ItemResource              item id + component patch identity
  StorageRef / StockEntry   representation and physical snapshot records
  PhysicalInventoryAdapter  read-only Container measurement
  StockLedger               atomic abstract ledger, reservations, transaction history
  ProductionRule            stable rule id, inputs/outputs/interval/enabled
  ProductionEngine          pure rule application
  SettlementEconomy         ledger + rules per settlement
  EconomyService            scheduler integration and stock commands facade
  EconomyDataException

com.newfrontiers.core.persistence
  NewFrontiersWorldData     schema 2 registry, migration, quarantine, read-only safety

com.newfrontiers.settlement
  SettlementService         adds world-data accessor and migration backup

com.newfrontiers.core.commands
  NewFrontiersCommands      settlement/NPC/stock/economy commands
```

### 3.2 NPC identity/state

`NpcRecord` fields: NPC UUID, settlement UUID, name, culture, faction, profession placeholder,
dimension, home position, optional workplace, needs, life state, optional entity UUID, creation
session tick. Entity UUID and NPC UUID are distinct.

- An unloaded entity never changes life state.
- Death is explicit via `LivingDeathEvent`; spawn/reconcile refuse dead records.
- Unknown life states are rejected during load.
- Needs: `food` and `rest`, 0–100, initial 100, decay rule 20 per in-game day, pure `decayOver`;
  no automatic decay in Phase 2.

### 3.3 Physical representation/reconciliation

- `newfrontiers:npc` is registered with attributes and a passive villager-model renderer.
- NPC UUID is stored in entity NBT.
- Entity join guard: unknown/dead/duplicate NPC entities are cancelled/discarded; one record links to
  one entity.
- Reconciliation scans loaded entities only; no chunk loading.
- Dedicated `npc spawn` path requires the home chunk to be loaded.
- Death clears the link and marks the record dead.

### 3.4 Schema 2 and migration

Root gains `npcs` and `economies`. Version 1 → 2:

- preserves settlements, UUIDs, fields and quarantined records;
- creates an empty NPC list;
- creates one default economy and rule set per valid settlement;
- does not create derived economies for invalid settlements;
- sets schema 2 and marks data dirty;
- is idempotent when an `npcs`/`economies` list already exists.

Before saving, `SettlementService` copies the existing `.dat` to
`newfrontiers_world.dat.schema-1.bak-<timestamp>`. If the backup fails, writes are blocked.

### 3.5 Stock ledger

- Abstract balances and reservations are integer-only.
- `available = balance - reserved`.
- Atomic `applyTransaction(id, inputs, outputs)` checks a working copy and commits only on success.
- Duplicate transaction ids → `DUPLICATE`, no mutation.
- Insufficient inputs → `INSUFFICIENT_STOCK`, no mutation.
- Transaction id history is bounded to 256 entries.
- Physical stock is measured read-only by `PhysicalInventoryAdapter`; there is **no** automatic
  physical↔abstract bridge in Phase 2.

### 3.6 Production/consumption

Default demonstration rules per settlement:

- `newfrontiers:grain_to_bread`: 3 wheat → 1 bread, every 200 ticks;
- `newfrontiers:bread_consumption`: 1 bread → nothing, every 400 ticks.

`EconomyService` schedules enabled rules via `SimulationScheduler.scheduleUnique` with key
`economy:<settlement>:<rule>`. First run is one interval after session start; each run reschedules
itself. No persisted absolute tick or offline catch-up is used.

### 3.7 Commands

Permission level 2:

```text
/newfrontiers npc create|list|inspect|spawn|reconcile|delete ...
/newfrontiers stock list|inspect|add|remove ...
/newfrontiers economy inspect ...
```

`stock add/remove` are documented DEBUG operations on abstract stock only; they never create or
destroy physical items.

## 4. Verification

### 4.1 Automated tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

Result: **PASS — 90 tests, 0 failures.**

| Suite | Tests |
|---|---:|
| `SettlementRecordTest` | 16 |
| `NewFrontiersWorldDataTest` | 21 |
| `NewFrontiersWorldDataMigrationTest` | 9 |
| `SimulationSchedulerTest` | 13 |
| `NpcRecordTest` | 11 |
| `StockLedgerTest` | 10 |
| `ProductionRuleTest` | 10 |

Coverage includes NPC creation/validation/round-trip, life state, needs, UUID distinction, v1→v2
migration and retry, settlement field preservation, quarantine preservation, stock conservation,
reservations, duplicate transaction ids, partial/insufficient transactions, serialization, rule
validation and production/consumption.

Log: `docs/evidence/phase2_test.log`.

### 4.2 Build/client

| Test | Command | Result | Evidence |
|---|---|---|---|
| Build | `gradlew.bat build --console=plain` | **PASS**, jar 106,412 bytes | `docs/evidence/phase2_build.log` |
| Client | `gradlew.bat runClient --console=plain`, normal window close | **PASS**, menu reached, `Stopping!`, exit 0 | `docs/evidence/phase2_client.log` |

### 4.3 Real migration

The Phase 1 world (schema 1, two settlements) was copied to `run/world.phase1.bak` and used as the
runtime input.

Observed:

- `Loaded ... schema 2, 2 settlement(s), 0 NPC(s), 2 economies ... (migrated from schema 1)`;
- backup `newfrontiers_world.dat.schema-1.bak-1797181668006` (343 bytes);
- both settlement UUIDs/fields preserved;
- two default economies and four rule tasks created.

Evidence: `docs/evidence/phase2_server1.log`.

### 4.4 NPC lifecycle

Commands and observed results:

| Procedure | Result | Status |
|---|---|---|
| Create `Worker One` in Alpha settlement | UUID `8e6f26d0-…`, alive, home `-80,80,-16`, needs 100/100 | **PASS** |
| Spawn | entity `02b1fc6a-…`; `execute if entity` count 1 | **PASS** |
| Spawn again | “already represented”, no second entity | **PASS** |
| Restart | NPC UUID/link restored; same entity | **PASS** |
| Same-ID duplicate summon | entity count stayed 1 | **PASS** |
| Orphan NPC summon without NPC id | discarded; count unchanged | **PASS** |
| Kill NPC | `lifeState: dead`, link cleared; spawn refused; reconcile removed representation | **PASS** |
| Restart after death | still `dead`, spawn refused | **PASS** |

Evidence: `phase2_runtime1.log`, `phase2_restart.log`, `phase2_death_duplicate.log`,
`phase2_dead_restart.log`.

### 4.5 Chunk unload/reload

1. `Far Worker` home at `5000,100,5000`.
2. `forceload add 5000 5000` (block coordinates) for the controlled test window.
3. Spawn → entity count 2.
4. `forceload remove 5000 5000`; after unload count 1.
5. Record remained `alive` with the entity UUID link.
6. `npc reconcile` → “Linked entity's chunk is not loaded; reconciliation deferred”.
7. Re-adding the force-load made the entity rejoin; count 2, same entity UUID; reconcile linked it.

**PASS.** No duplicate and no death inference. No permanent chunk ticket remains; the test used a
temporary vanilla force-load only as a fixture.

Evidence: `phase2_remaining.log`, `phase2_reload.log`.

### 4.6 Economy

| Procedure | Result | Status |
|---|---|---|
| Add 12 wheat (abstract) | balance 12 | **PASS** |
| Wait one 200-tick interval | 9 wheat, 1 bread | **PASS** |
| Continue normal intervals | later 0 wheat, 2 bread | **PASS** |
| Failed/insufficient rules | no mutation (unit tests) | **PASS** |
| Restart after real downtime | 0 wheat / 2 bread unchanged until a new interval | **PASS** |
| No offline catch-up | no production during downtime | **PASS** |

Evidence: `phase2_remaining.log`, `phase2_offline.log`.

### 4.7 Optional mods

With Create 6.0.10 + Superb Warfare 0.8.9.2 + KotlinForForge 5.13.0, the server started, both
integrations were detected, NPC/stock/economy commands worked, and the server stopped cleanly.
**PASS (load + commands), gameplay not exercised.**

Evidence: `phase2_optional_server.log`, `phase2_optional.log`.

### 4.8 Not implemented / not verified

| Item | Status | Reason |
|---|---|---|
| Physical↔abstract stock transfer | **NOT IMPLEMENTED** | Correct transactional bridge was out of scope; adding a fake one would risk duplication |
| Physical inventory adapter with real stacks | **NOT VERIFIED** | Plain unit JVM cannot bootstrap NeoForge registries; no runtime inventory fixture was built |
| NPC work/profession behaviour | **NOT IMPLEMENTED** | Explicitly out of Phase 2 scope |
| Auto activation/population spawning | **NOT IMPLEMENTED** | Explicitly avoided by the brief |
| Same-ID duplicate runtime | **PASS** (final test) | Injected NpcId duplicate was discarded |
| Physical inventory command/UI | **NOT IMPLEMENTED** | No GUI/scope |

## 5. Data safety

- Migration backup verified on disk; original v1 tag preserved if backup fails.
- Settlement UUIDs and fields preserved in runtime and tests.
- Future schema remains read-only and is not downgraded/overwritten.
- Quarantined records survive migration and re-save.
- NPC records survive restart and chunk unload; no duplicate entity in tested paths.
- Dead NPC is not resurrected by spawn/reconcile/restart.
- Stock balances/reservations/transaction ids survive restart.
- No offline production: before stop 0 wheat/2 bread; after 12 s downtime and restart the same values
  were observed.

## 6. Known limitations

1. No physical↔abstract transfer bridge; physical adapter is read-only and untested with real stacks.
2. No NPC AI, pathfinding, work, trading, combat, reproduction or migration.
3. No automatic population activation; spawning is a debug command.
4. Needs are stored/validated but are not consumed by production or AI.
5. Profession is an identifier placeholder; no registry or assignment UI.
6. Default production rules are centrally defined, not datapack-driven.
7. Transaction history is bounded to 256 ids.
8. Reconciliation scans loaded entities on demand; it is not a per-tick global scan.
9. No pricing, trade contracts, budgets, money or physical storage discovery.
10. No scale/performance profiling; do not claim 50/100-settlement support.
11. `NpcEntity` uses a vanilla villager model/texture placeholder.
12. A bare orphan summon was tested; same-ID duplicate was tested successfully in the final run.
13. The client was tested to the main menu, not connected to a world with a visible NPC.

## 7. Git and backup

| Item | Value |
|---|---|
| Starting HEAD | `1cf2acb3ea7bedab848fc9e5360e4f811be027a1` |
| Phase 2 implementation commit | `f396988827a75910d40f4bd57b67f133bf4f39b9` |
| Final HEAD | commit tagged `phase-2-final` (exact hash in the final message) |
| Tag | `phase-2-final` |
| Bundle | `E:\New Frontiers Backups\phase2\newfrontiers-phase2.bundle` |
| Bundle verification | `git bundle verify` + clone checks; results in final message |
| Clone build | verified from the bundle clone; result in final message |
| Working tree | clean at phase end |

Phase 0 and Phase 1 backups remain intact.

## 8. Next phase recommendation

Phase 3 should implement the culture/faction data layer and connect it to settlement identity:

1. Three blocs and five cultural branches as data profiles.
2. Culture-aware settlement creation (replace command-provided placeholders).
3. Culture production profiles and goods preferences, using the existing ledger.
4. Initial diplomatic relationship matrix between blocs/cultures.
5. Validation/diagnostics for content packs.
6. No construction, roads, trains or warfare yet.

Phase 3 must not begin until explicitly requested.
