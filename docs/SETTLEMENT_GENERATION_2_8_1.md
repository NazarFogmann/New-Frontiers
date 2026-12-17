# Settlement Generation 2.8.1 — Reliability & Accounting Hardening

**Status:** COMPLETE for the Generation 2.8.1 mission scope (reliability, persistence,
transaction and accounting hardening only; no Generation 2.9/3.0/3.1 features added).
**Baseline:** `9e60d7e14ee71e2b8565c7bedf0e28e6e27d9454` (Generation 2.8).
**Persistence schema:** 18 (`migrateV17ToV18`: additive `operationReceipts`,
`economyQuarantines`, `settlementDeletionAudits`; all prior data preserved, backup-before-write
unchanged).
**Platform:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0,
Superb Warfare 0.8.9.2 mandatory/unbundled, Java 21.

## 1. Core model changes

- **Durable operation identity (`operationReceipts`):** critical financial/item operation keys are
  stored in a new schema-18 store independent of bounded diagnostic journals (32/64/256/512-entry
  currency, wallet, purse, stock-ledger and market histories). Receipts are recorded only after the
  corresponding mutation commits and are not evicted by journal pruning; replayed operations remain
  exactly-once after journal eviction and restart. Existing journals stay as bounded audit history.
- **Reservation-aware treasury:** `NewFrontiersWorldData.availableCurrency(settlementId)` computes
  balance minus open railway tariff reservations (overflow/negative checked). All currency spending
  paths (caravan escrow, armory procurement/purse funding, market purchases/offers, wallet
  withdrawals, railway tariffs, legacy virtual caravans) consume the central
  `TreasuryOperations` helper and refuse to spend reserved funds. Reports show balance, reserved
  and available amounts.
- **Quarantine without minting:** a malformed persisted economy is quarantined by persisted
  `economyQuarantines` marker; `ensureEconomy`/`updateEconomy`/repair refuse to create a funded
  default for it. Only a genuinely new/legacy-missing economy gets the deterministic 10,000 start
  balance once (new settlements persist it explicitly at creation). Mistyped `currencyBalance` is
  corrupt, never defaulted. Corrupt lifecycle records use a durable
  `lifecycle-quarantine:<settlementId>` marker and are never silently repaired to `ACTIVE`.
- **Fail-closed store loading:** wrong-type persisted store tags make the registry read-only while
  preserving the original NBT; non-compound list entries are quarantined with raw tags preserved;
  existing valid siblings still load.
- **Settlement deletion transaction:** administrative deletion resolves active trade escrow to the
  surviving settlement (or records explicit forfeiture), records an auditable
  `SettlementDeletionAudit` (currency forfeited/transferred/refunded including treasury, NPC purses
  and pending money loot; cargo/loadout/recovery item counts; released tariff reservations;
  removed stale records), converts surviving-settlement escorts to dead identities with durable
  armory recovery escrow, credits escort purses, releases surviving settlements' ledger reservations
  for removed railway funding/military missions, and is idempotent. Destruction finalization
  releases open tariff reservations where the destroyed settlement is payer **or** payee.
- **Bounded retention:** trade incidents (4096, evict oldest instead of throwing), terminal trade
  shipments (1024, only when payment fully settled, refund/drop receipts complete and every escort
  dismissed), completed armory procurements/recoveries (1024; escrow weapons/ammo/pending loot are
  never evicted), picked-up money loot (1024), terminal finished purchases (1024). Retention scans
  were removed from the carrier hot-path shipment update.
- **Fairness:** round-robin cursors/windows for lifecycle settlements and pending destruction
  transactions, life/armory/market/caravan/trade-terminal/bed-reservation/railway-assignment
  reconciliation, faction target validation, railway tariff reconciliation (with per-reservation
  error isolation), daily-life worksite capacity, and pending-request preservation without drops.

## 2. Defect register resolution

| ID | Finding | Resolution |
|---|---|---|
| P0.1 | Corrupt economy recreated with default 10,000 | `SettlementEconomy.fromTag` rejects mistyped values; persisted `economyQuarantines`; repair/ensure refuse quarantined settlements; new settlements persist explicit initial treasury; tests cover missing/corrupt/negative/journal-chain/restart/idempotent recovery. |
| P0.2 | Settlement deletion destroys active cargo/escrow | Escrow transfer/refund to surviving settlement with deterministic receipt; explicit audited forfeiture when counterpart unavailable; deletion audit; idempotent deletion; tests across active stages and NBT reload. |
| P0.3 | Escort dispatch rollback leaks equipment/money | Keyed idempotent dispatch (`dispatch(..., idempotencyKey)`); actual extracted stacks tracked/restored with checked reinsertion; escorts created as temporary via `NpcService.createEscort`, rollback reclaims loadouts to origin/faction warehouses and drops deterministic remainder; deletion cascade removes linked records; tests. |
| P0.4 | Armory recovery item duplication / ammo loss | Exact-count insertion helpers with remainder tracking; durable recovery stages/receipts; pending weapon escrow preserved; ammo drops only marked released when all deterministic drops exist/loaded, otherwise retried; money-loot purse reference/idempotency guard; tests for partial/multiwarehouse/restart/duplicate. |
| P0.5 | Journal eviction breaks idempotency | Durable `operationReceipts` integrated across treasury, wallet, armory, market, caravans, railway tariffs/funding, and lifecycle destruction transfers; replay-after-eviction tests. |
| P0.6 | Multi-record operations non-atomic | Recoverable protocols: persisted pending-transfer slot journal for caravan delivery/return (pre/post comparison, rollback, mismatch -> recovery required without duplication); single-method in-memory rollback + fail-closed legacy pending handling for market/armory; terminal-first caravan destruction with retry receipts; railway dispatch compensation/orphan train release; lifecycle receipts. Cross-store container-vs-SavedData crash windows are documented residuals, not claimed as database atomicity. |
| P0.7 | Treasury reservations ignored | Central `TreasuryOperations` available-balance checks wired through all spending paths; tariff reservation settlement/release idempotent; reports distinguish balance/reserved/available; tests for competing expenditures. |
| P0.8 | Faction combat target validation | Central target classification preserves valid hostile mobs/players/hostile physical caravans, clears invalid/friendly/removed targets, fail-closed player-asset relation, stationary/armed NPC armory threat handling for hostile caravans, goal fixes and bounded fair validation window; GameTests cover target categories. |
| P0.9 | Recovery/cancellation edge cases | Missing purse reconstruction (`ensurePurse`); empty-manifest recovery refunds/forfeits with receipts and incident; repeated cancel during RETURNING/finalizing is a safe no-op; deterministic replacement carrier UUID with duplicate check; explicit resume stage field; missing-carrier detection uses persisted last carrier position and defers unloaded chunks; tests. |
| P1.1 | Escorts counted as residents | Temporary escort profession marker; excluded from population/lifecycle/worksite/bed/schedule/worker/residency counts; deterministic dismissal on terminal transitions with durable receipts; origin-settlement loadout reclaim. |
| P1.2 | NPC/settlement deletion cleanup gaps | `WorldData.remove` cleans all settlement/NPC-linked stores, releases surviving ledger reservations, audits value; `NpcService.delete` reclaims loadout/recovery gear and credits purse/pending loot; command path no longer pre-deletes NPC records before accounting. |
| P1.3 | Quarantine false positives / trade mismatch | Fail-closed wrong-type handling; non-compound entries quarantined with raw preservation; NPC quarantine match requires NPC-shaped record; corrupt lifecycle quarantine; caravan pending-transfer state machine avoids cross-record quarantine; tests. |
| P1.4 | Reconciliation starvation | Round-robin cursors/windows and per-record error isolation across lifecycle, trade caravans, armory, market purchases, daily-life beds/worksites, faction validation, railway assignments/tariffs; tests >budget. |
| P1.5 | Escort AI scan complexity | Transient escort→shipment index (O(1) lookup), terminal cleanup bounded/fair, incident scans replaced by durable receipts. |
| P1.6 | Missing-carrier detection | Persisted last carrier position updated on movement/reconcile; unloaded chunk defers without false recovery; loaded absence marks recovery once; recovery anchor/3×3 loaded check and duplicate UUID guard. |
| P1.7 | Building rotation functional positions | `BuildingInstance.rotation` additive persistence; `ProjectExecutor` stores project rotation; rotated worksite/bed footprint/market container offsets; legacy tags default 0; tests. |
| P1.8 | Worksite capacity drift | Capacity checked at assignment and during reconciliation; deterministic excess release; tests. |
| P1.9 | Bed reservation cleanup cap | Fair round-robin cleanup over all reservations + bounded released history (256); stale dead/missing-owner reservations released; tests >256. |
| P1.10 | NPC creation validation | `NpcService.create`/`createEscort` require active settlement, matching dimension, valid home, writable data; record added atomically with rollback on population-sync failure; tests. |
| P1.11 | Monetary reporting inconsistency | Canonical `MonetaryReport` includes treasuries, wallets, estates, NPC purses, caravan escrow, pending money loot; separates reserved/available and pending in-flight debits; market report and command breakdown delegate to it. |
| P1.12 | Railway selection/dispatch ordering | Candidate train selection prefers available unassigned train physically at source; revalidation before side effects; `applyDestination` guards ownership/schedule restore; dispatch compensation; cancel/orphan reconciliation; destroyed/missing payer/payee tariff release; tests. |
| P1.13 | Construction reservations bypass | New dimension-aware `WarehouseReservations` consulted by mod-controlled extraction paths (armory, caravan, market); manual player container withdrawal remains a documented architectural limit. |
| P1.14 | Persistence growth | Retention caps listed in §1; operation receipts intentionally durable/unbounded; `rejected` quarantine preserved unbounded for operator handling; railway terminal reservation stores remain uncapped and documented. |
| P1.15 | Map synchronization reliability | Protocol v2 client ACK after APPLIED; ACKed vs pending revision tracking with bounded retry/cooldown; encode failures never advance published revision and retained previous snapshot is still served; stale/forced requests target requester; client resync persists until APPLIED; bounded fair sends; tests. |
| P1.16 | Cross-reference/load validation | Fail-closed wrong-type tags, raw quarantine preservation, corrupt lifecycle/economy markers, orphan cleanup, deletion audits. |

## 3. Verification evidence

Commands and observed results on final integrated `main` (production worlds untouched; GameTests
ran in a fresh disposable OpenCode worktree with its own `run/` and copied dependency mods only):

- `.\gradlew.bat test --console=plain`: **731/731 JUnit tests passed**, 0 failures/errors/skipped
  (112 suites), including replay-after-journal-eviction, deletion accounting/escort recovery,
  pending-transfer pre/post recovery, retention safety, migration 17→18, fail-closed loading,
  treasury reservation competition, target validation, daily-life/lifecycle fairness and map-sync
  state tests.
- Isolated GameTestServer (`runGameTestServer` in disposable worktree): **64/64 GameTests passed**,
  0 failures (`All 64 required tests passed`), including new `Generation281NpcCombatGameTests` and
  `Generation281EconomyGameTests` plus existing 59 required GameTests.
- `.\gradlew.bat build validateReleaseLicensing`: BUILD SUCCESSFUL; dev licensing
  `errors=0 warnings=0`, release licensing `errors=0 warnings=0`. Final JAR: 2,572,384 bytes,
  838 entries, SHA-256 `4BFDE8EC6197106C00447C9AA618BB7AFF4DAB9B362D32A7B518D45E8E27A212`.
- Unit/NBT tests cover migration and restart persistence; the disposable GameTestServer exercises
  fresh-world server runtime startup, data loading, caravans, armory, NPC combat/lifecycle,
  railway and map plumbing. No long-running dedicated-server/client session, multi-client map
  session or production-world schema-17→18 runtime migration was performed; those remain
  NOT VERIFIED as runtime scenarios.

## 4. Known limitations and residuals

- Multi-store writes across chunk/entity saves and SavedData are atomic only at SavedData-save
  granularity; caravan delivery/return uses a persisted pre/post slot journal, while armory
  weapon recovery insertion vs receipt ordering, market/armory procurement/trade rollback, and
  rare destruction persistence failures remain checked/logged best-effort residual windows.
  Process-kill crash injection mid-save was not runtime-reproduced.
- Manual player container withdrawals cannot be blocked by soft construction reservations; only
  mod-controlled extraction paths honor them.
- Map snapshots exceeding the 1 MiB codec/bounds remain unpublished until the world map snapshot
  shrinks; the last published snapshot continues to be served to behind/new clients. Live
  multi-client/Xaero runtime behavior is not verified.
- `operationReceipts` and preserved `rejected` quarantine records are intentionally unbounded
  durable/operator data; railway terminal tariff/funding reservation stores remain uncapped;
  hot-path scans in large entity/schedule populations were not stress-profiled at 1,000 NPCs.
- Escort dismissal remainder when an anchor chunk is unloaded is logged but not placed in a durable
  remainder store; armory recovery escrow is preferred.
- Generation 2.9 railway maintenance/patrols, Generation 3.0 living-settlement needs/professions
  and Generation 3.1 military campaigns were not started.
