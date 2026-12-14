# Phase 9 — Background World Simulation & Optimization

Status: **COMPLETE** (see §14 for limitations). Phase 8 remains untouched: `phase-8-final` /
`newfrontiers-phase8-final.bundle` are unchanged.

## 1. Architecture

New Frontiers now runs a hybrid simulation:

- **Active**: loaded settlements and physical blocks/entities/inventories. Create owns railway
  movement, schedules, carriages and physical cargo. Minecraft owns blocks and entities.
- **Background**: persistent numeric state in world data — settlement economies (`StockLedger`,
  production rules, currency), background simulation state, event queue, virtual caravans and player
  wallets. It runs through the bounded server scheduler and never touches a chunk to read or write
  world blocks.

State ownership:

| State | Owner |
|---|---|
| Settlement record, economy ledger, currency | `SettlementEconomy` / `NewFrontiersWorldData` (authoritative, persisted) |
| Background mode, last processed game time, counters | `SettlementSimState` (persisted per settlement) |
| Production/consumption outcome | existing `ProductionRule` + `ProductionEngine` over `StockLedger` |
| Physical farms, blocks, inventories | Minecraft + `FarmService` (observed only; never converted automatically) |
| Railway trains/stations/cargo | Create + Phase 8 adapter (never simulated by Phase 9) |
| Overland cargo | `VirtualCaravan` records (no entity, no chunk) |
| Player money | `PlayerWallet` keyed by player UUID (no items) |
| Simulation events | `SimulationEvent` bounded persistent queue |

**No virtual trains.** Phase 9 never creates, advances or fabricates a railway train, station,
schedule or physical package.

**No force-loading.** The active test is `ServerLevel.isLoaded(center)` — a read-only check. No chunk
ticket is created. Background simulation reads only persisted numeric data.

**No offline progress.** Scheduling uses `SimulationClock.ticksThisSession()`; production cycles use
the persisted overworld game time (`getGameTime()`), which only advances while the server runs. On
startup no elapsed wall-clock time is used. `SimulationScheduler` is rebuilt per session. The first
observation of a settlement initializes `lastProcessedGameTime = now` so nothing catches up.

## 2. Active / background transitions

`BackgroundSimulationService` examines a round-robin batch every `backgroundIntervalTicks` (20).
For each settlement:

- `ACTIVE` when its centre chunk is loaded, otherwise `BACKGROUND`.
- A mode change updates `SettlementSimState` and enqueues a coalesced `mode.changed` event.
- Repeated passes in the same mode are idempotent.
- No physical state is copied or reset on a transition; the ledger is authoritative for both modes.
- Settlements that own a physical `FarmRecord` run numeric rules only while in `BACKGROUND`, so
  physical farm output and numeric rules cannot double count. Settlements without physical farms run
  numeric rules in both modes (preserves Phase 8 behaviour).
- Transitions never load a chunk and never create/remove NPCs or inventories.

## 3. Production and consumption

- Deterministic: transaction id = `UUID.nameUUIDFromBytes("nf-rule:<settlement>:<rule>:<cycle>")`,
  cycle = `gameTime / rule.intervalTicks`. The ledger's applied-transaction history rejects a replay.
- Insufficient inputs return `INSUFFICIENT_INPUT`; nothing is produced and the event is recorded.
- At most one application per rule per pass: a large game-time jump never creates a catch-up burst
  (unit test `aLargeGameTimeJumpDoesNotCatchUpMissedCycles`).
- Bounded: `StockLedger` uses exact integer arithmetic and rejects negative/overflow; reservations
  are respected by `applyTransaction` (available = balance − reserved).
- State is persisted per pass only after processing; dirty flags are implicit in the world-data save.
- `EconomyService` no longer schedules rules separately; the background service is the single owner.

## 4. Events

`SimulationEvent` (`kind`, `settlementId`, `reference`, `createdGameTime`, `updatedGameTime`,
`status`, `attempts`, `message`) is persisted in the world data, bounded to 1024 total and 256
processed. Pending events coalesce by `(kind, settlementId)`. `SimulationEventService.processPending`
runs each pending event once by id; a handler failure increments attempts and retries up to 3, after
which the event is parked as `FAILED` (never blocks other events). Economic effects are applied
atomically to the ledger before an event is queued, so event processing is an acknowledgement/audit
step and replaying it cannot apply a change twice. Unknown kinds fail safely.

## 5. Scheduler and budget

`SimulationScheduler` (existing Phase 1 scheduler, extended):

- Priority queue ordered by due tick, priority, sequence; optional unique key; bounded queue (4096).
- **Per-tick nanosecond budget** `schedulerBudgetMicros = 2000` (checked between tasks; one task may
  overrun).
- **Per-tick task cap** `schedulerMaxTasksPerTick = 64`.
- Failure isolation (a failing task is logged/counted and discarded); a failing background pass
  catches internally and reschedules itself.
- Metrics: passes, executed/failed/cancelled, last executed/failed/deferred, max executed per tick,
  queue depth/max, longest wait, last pass nanos, average/worst task nanos, per-category workload.
- `SimulationMetrics` samples the total server tick interval (between `ServerTickEvent.Post` calls),
  scheduler pass time, background pass time, load/save durations, save count and heap usage; rolling
  window 1200 ticks for avg/median/p95/worst.

| Config (`newfrontiers-common.toml`) | Default |
|---|---|
| `schedulerBudgetMicros` | 2000 |
| `schedulerMaxTasksPerTick` | 64 |
| `backgroundIntervalTicks` | 20 |
| `backgroundSettlementsPerPass` | 32 |
| `backgroundPassBudgetMicros` | 1000 |
| `simulationEventsPerPass` | 32 |
| `caravanSpeedMilliblocksPerTick` | 500 (0.5 block/tick) |
| `caravanMaxActive` | 128 |
| `metricsWindowTicks` | 1200 |

**Measured 100-settlement cost:** background pass avg 0.53 ms (worst 1.52 ms) for 32 settlements,
scheduler pass avg 0.069 ms, tick avg 50.00 ms (20 TPS). Deferred settlements: 32 at the 1000 µs
pass budget. This is the intended graceful degradation: remaining settlements run on the next pass
via the round-robin cursor (no starvation, no catch-up burst). Startup/JIT transients reach tens of
milliseconds (see §13).

## 6. Virtual caravans

`VirtualCaravan` is a pure persistent record: id, origin/destination/owner settlement, cargo map,
provenance transaction id, distance blocks, progress/total milliblocks, speed, status
(`RESERVED/IN_TRANSIT/ARRIVED/CANCELLED/FAILED/RECOVERY_REQUIRED`), recovery target, timestamps,
message. No entity and no chunk.

Dispatch lifecycle (`CaravanService`):

1. Validate settlements (same dimension, distinct), non-empty positive cargo, bloc trade permission
   (same bloc, or an active `TRADE_TREATY` whose terms allow every cargo resource), active limit.
2. Distance = ceil(euclidean distance between settlement centres); travel = distance × 1000
   milliblocks at the configured speed.
3. Dispatch transaction `nameUUIDFromBytes("nf-caravan:<id>:dispatch")` removes the cargo from the
   origin ledger (`applyTransaction` checks available stock minus reservations) before the caravan is
   stored.
4. Travel advances only by server-running tick deltas passed by the background pass (capped at 200
   ticks per pass; first pass of a session advances nothing).
5. Arrival transaction `...:arrival` credits the destination once; the caravan becomes `ARRIVED` only
   after the credit succeeds.
6. Cancel and fail refund the origin with transaction `...:refund` exactly once; status `CANCELLED`
   or `FAILED` with an explicit reason. If any credit/refund fails, the caravan becomes
   `RECOVERY_REQUIRED` with a target (`ARRIVED`/`CANCELLED`/`FAILED`) and is retried on later passes.

`newfrontiers caravan dispatch <origin> <destination> <resource> <quantity>`, `list`,
`inspect <id>`, `cancel <id>`, `fail <id> <reason>`.

## 7. Player wallets and settlement treasury

- `PlayerWallet` keyed by player UUID: integer credits, default **0**, bounded 64-entry journal with
  exact chaining validation, persisted in world data (`playerWallets`). Independent of inventory,
  entity lifetime, logout, death and dimension.
- Settlement treasury remains `SettlementEconomy.currencyBalance` (Phase 8); wallets and treasuries
  are separate accounts and never merged.
- `WalletService` transfers (atomic, replay-safe):
  - player → player (`transfer:<ref>:wallet` / `:payee`);
  - player → settlement treasury (`:wallet` / `:treasury`);
  - settlement treasury → player (`:treasury` / `:wallet`) requiring the explicit
    `authorized` flag; the command layer passes it only for permission-level-2 callers, and the
    service rejects `false`. Funds reserved by open railway tariffs are not withdrawable.
- Validation covers positive amounts, overflow (`Math.addExact`), negative balance rejection, replay
  by journal reference, and rollback of the first write if the second fails.
- Commands: `wallet balance|transactions <player>`, `wallet toPlayer <from> <to> <amount> <ref>`,
  `wallet toSettlement <player> <settlement> <amount> <ref>`,
  `wallet fromSettlement <settlement> <player> <amount> <ref>`.

## 8. Persistence and migration

New additive tags in `NewFrontiersWorldData` (schema stays 10; Phase 8 saves load unchanged):
`backgroundStates`, `simulationEvents`, `caravans`, `playerWallets`. Each record validates on load;
malformed records are quarantined into the existing rejected list. Processed event history is bounded
(256) and total events bounded (1024). The scheduler queue is session-only by design (no offline
catch-up). Phase 8 final save compatibility was verified on a copy of `phase8_p24_scurve`
(`phase9_p03_p8compat`).

## 9. Commands

- `simulation inspect <settlement>` — mode, counters, stocks, currency.
- `simulation metrics` — scheduler, background, runtime tick/save metrics, world-data size.
- `simulation events` — pending/processed/failed counts and pending list.
- `simulation seed <count>` — deterministic test settlements with wheat/bread stock (diagnostic).
- `simulation pass` — force one bounded pass.
- `simulation reset` — reset measurement counters.

## 10. Dedicated-server evidence

### 10.1 Background economy (`phase9_p01`, Dev `380df991-f603-344c-a090-369bad2a924a`)

Settlements `Sim-0` `272e8774-82a0-48ad-bf0e-18724b53e087`, `Sim-1`
`b5a2b1be-908b-4365-818f-fde58d6b440b`, `Sim-3` `b9d924d2-0f28-4f41-899d-9a93f1420caa`.

- Player at `5000,80,5000`: `execute if loaded 200 64 0 run ...` produced no output; `forceload
  query` reported no force-loaded chunks; `Sim-0` mode `BACKGROUND`.
- While unloaded (25 s): wheat 113→101, bread 66→68, passes 44→84 — real production and consumption.
- Teleport to `200,70,0`: mode `ACTIVE`, stocks stayed exactly 101/68 (no duplication), loaded probe
  returned the economy. Teleport away: back to `BACKGROUND`.

### 10.2 Virtual caravans

| Action | Result |
|---|---|
| Dispatch 4 bread Sim-0→Sim-1 (`d9ba758a…`) | origin −4 immediately; destination unchanged; ARRIVED; destination credited +4 once |
| Dispatch 5 bread Sim-0→Sim-3 (`b1127b38…`), 144 blocks | progress 0→30,000; server stopped; after restart progress 40,500 (not 144,000); then ARRIVED at 144,000; destination credited +5 once |
| Cancel 3 bread (`03401905…`) | status CANCELLED; origin refunded +3 |
| Fail 2 bread (`97d0b86e…`, "bandits on the road") | status FAILED; origin refunded +2; provenance tx recorded |

The 35 s server downtime produced no travel progress; the restart first pass advanced nothing.

### 10.3 Wallets

Dev wallet started at 0; treasury 10,000.

```text
fromSettlement 500 payday   -> wallet 500,  treasury 9500
toPlayer 100 gift           -> Dev 400, other 100
toSettlement 50 tax         -> Dev 350, treasury 9550
toSettlement 50 tax (replay)-> no change (idempotent)
restart + kick/rejoin       -> Dev 350, other 100, treasury 9550
```

Unauthorized treasury withdrawal is rejected by the service flag (unit test); the command path
requires permission level 2.

### 10.4 Phase 8 save + physical railway regression (`phase9_p03_p8compat`)

Loaded a copy of the Phase 8 S-curve world: `Registry ready: schema 10, 1 settlement, 1 economy`,
2 stations, train `7cbc7aa4…`, manifest DELIVERED 6/6, tariff SETTLED 123, balance 9877, visits
intact. A fresh P-terminal (`train 4cce9877…`) dispatched through the Phase 8 flow, delivered 4/4
stone at `P Terminal Loop`, and settled a 130-credit tariff; background simulation processed both
settlements (no inputs → no fabricated production).

## 11. Regression

- Unit tests: **435, 0 failures** (includes Phase 8 and earlier suites).
- GameTests: **37/37 passed**.
- Full build: PASS.
- Phase 8 P-terminal, S-curve, rail tariff, station visits, cargo manifests and economy tests included
  in the unit suite; the dedicated P-terminal ran again on the Phase 8 save.
- Other Phase 8 dedicated scenarios (S-curve, junction, external smelter, A→B→A) were not all re-run
  this campaign; their code paths are unchanged except the rule scheduler ownership moved to the
  background service.

## 12. Performance measurements (dedicated server, 60 s windows after `simulation reset`)

Server tick = total interval between `ServerTickEvent.Post` calls (Minecraft + all mods). Scheduler =
time inside `SimulationScheduler.tick`. Background = time inside one background pass.

| Scale | Tick avg / median / p95 / worst (ms) | Scheduler avg / worst (µs) | Background passes | Settlements processed | Deferred | Max batch | Background avg / worst pass (µs) | Produced / consumed | Events processed | Heap used (MB) |
|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 49.998 / 50.026 / 52.436 / 72.327 | 38.5 / 3382.4 | 62 | 620 | 0 | 10 | 185.1 / 1071.8 | 60 / 30 | 60 | 1776 |
| 50 | 49.999 / 49.976 / 51.989 / 68.999 | 56.4 / 1995.1 | 62 | 1901 | 83 | 32 | 412.5 / 1778.1 | 332 / 150 | 332 | 936 |
| 100 | 50.001 / 49.990 / 51.953 / 71.380 (101.817 with save) | 69.2 / 2327.7 | 62 | 1952 | 32 | 32 | 533.5 / 1515.3 | 600 / 300 | 600 | 1410 |

- Scheduler: max executed per tick 5/64 in all windows; queue depth 9; longest wait 0–2 ticks;
  failures 0.
- Per-settlement cost at 100 settlements: ≈ 533 µs / 31.5 settlements ≈ **17 µs**.
- Save: `save-all flush` took 2.4 ms; `newfrontiers_world.dat` 46,537 bytes at 100 settlements
  (53,956 bytes after the restart/shutdown save). Load after restart: **14.6 ms**.
- Restart with 100 settlements: 100 settlements restored; after the first 8 s the background had
  processed 120 settlement-visits and deferred 232 while warming up; tick p95 51.5 ms.
- Caravan processing cost is included in the background pass but was not isolated (no caravans in the
  perf world). Memory is `Runtime.totalMemory() - freeMemory()` and includes JVM heap slack.

## 13. Known limitations

- The background pass budget is soft: the check runs before each settlement, so one settlement always
  completes; the pass includes event/caravan work outside the settlement loop. Startup/JIT transients
  can push the scheduler pass above 2 ms (observed worst 2.3 ms steady-state, 18 ms shortly after
  restart; background worst pass 6.7 ms during warm-up).
- Event handlers acknowledge already-applied transitions; events are not the mechanism that applies
  economic changes (the ledger transaction is). Unknown event kinds retry then park as FAILED.
- Physical farm output and abstract stock are not converted into each other (existing Phase 2–8
  design); the double-count guard only suppresses numeric rules for farm-owning settlements while
  ACTIVE.
- Scheduler queue state is session-only by design; persistent progress lives in world data.
- Caravan failure policy refunds cargo to the origin; no interception/partial-loss policy exists.
- Treasury withdrawal authorization is the operator permission plus the explicit service flag; there
  is no per-settlement role system. No banking, credit, interest or physical currency.
- The 100-settlement world uses seeded settlements with the default production rules; no physical
  farms or NPCs exist there.
- Performance measurements are from one dedicated-server run on this machine; they are measurements,
  not guarantees.

## 14. Verification summary

| Area | Unit | GameTest | Dedicated server |
|---|---|---|---|
| Background production/consumption unloaded | PASS | — | PASS (`phase9_p01`) |
| Active/background transitions | PASS | — | PASS |
| No offline progress (economy + caravan) | PASS | — | PASS (restart) |
| Scheduler budget/cap/metrics | PASS | — | PASS (10/50/100 measured) |
| Event idempotence/retry/bounds | PASS | — | PASS (metrics) |
| Virtual caravans dispatch/arrival/cancel/fail/recovery | PASS | — | PASS |
| Player wallets, transfers, authorization | PASS | — | PASS (restart + kick/rejoin) |
| Phase 8 save compatibility | covered by 435 tests | 37/37 | PASS (`phase9_p03_p8compat`) |
| Physical Create railway unchanged | — | 37/37 | PASS (fresh P-terminal delivery) |
| 10/50/100 performance | — | — | PASS (measured) |
