# Generation 3.0 Transaction Recovery & Liquidation Journal

Status: implemented and unit/GameTest/runtime-restart verified for the documented scope; Generation 3.0 remains PARTIALLY COMPLETE for unrelated outstanding development construction and multiplayer/scale acceptance.

## Resource ownership

- `StockLedger` inside `SettlementEconomy` is the sole authoritative economic resource inventory for living settlements.
- Production, consumption, trade, and development accounting use virtual ledger quantities. Ordinary warehouse containers are not the economic stock source of truth.
- `SettlementInventoryService` and its physical projection test were removed.

## Liquidation journal

Schema 22 -> 23 adds the additive `settlementLiquidationRecords` store (empty-list migration, no fabricated records). `SettlementLiquidationRecord` persists:

- settlement id and stable operation id;
- lifecycle state (`SNAPSHOT_SAVED`, `DESTINATION_RESERVED`, `MATERIALIZING`, `MATERIALIZED`, `FINALIZED`, `RECOVERY_REQUIRED`);
- deterministic snapshot (`ResourceLocation -> long`), sorted by resource id, positive-only, bounded to 4096 resources;
- SHA-256 snapshot checksum validated on load and immutable across updates;
- deterministic manifest batches of up to 27 stacks, each stack split by the registered item's default max stack size, batch UUID derived from operation id + batch index;
- persisted per-batch destination positions;
- materialized batch counter, retry/error message, finalization tick.

Unsupported/unregistered resources never silently delete stock: the snapshot stays `SNAPSHOT_SAVED` with an explicit unsupported-resource message.

## Materialization protocol

1. Destruction boundary (`SettlementLifecycleService` extinction entry or forced destruction) calls `SettlementLiquidationService.ensureRequested`: StockLedger is locked immediately and the snapshot + manifest are persisted once.
2. `SNAPSHOT_SAVED` chooses deterministic safe loaded positions (settlement center first, bounded radius-8 search skipping block entities/non-replaceable blocks, no force-loading) and persists them as `DESTINATION_RESERVED`.
3. `MATERIALIZING` verifies every already-materialized batch against its named chest before processing up to 4 pending batches per pass.
4. Each chest is a vanilla chest with a persisted `DataComponents.CUSTOM_NAME` identity `NF-LIQUIDATION:<operationId>:<batchId>`. Existing untagged or unrelated containers are never adopted or overwritten; they enter `RECOVERY_REQUIRED` with snapshot preserved.
5. Chest contents are verified by item-count comparison with the immutable batch manifest. Exact match is accepted; any mismatch (including empty, partial, extra, or externally looted named chests) enters `RECOVERY_REQUIRED` with snapshot preserved; the service never auto-refills a named chest and therefore cannot duplicate externally removed items. Unloaded destination chunks keep the record pending (not `RECOVERY_REQUIRED`).
6. After all batches verify, the ledger is closed to a locked empty `StockLedger`, record becomes `FINALIZED`, and a durable operation receipt `settlement-liquidation:<settlementId>` is recorded (backfilled idempotently if a crash intervened).

## Lifecycle locking

`StockLedger.lock()` blocks `add`, `remove`, `reserve`, `release`, `consumeReserved`, and `applyTransaction`. `NewFrontiersWorldData.updateEconomy` rejects updates for settlements with a liquidation record; only the internal `updateEconomyDuringLiquidation` path (authorized lifecycle currency transfer and final closure) may update. Load relocks ledgers for persisted liquidation records. Production site days/delivery, background simulation, needs consumption, trade propose/reserve/dispatch/deliver, and development propose/approve/start reject liquidating settlements.

Pending trade cancellation/failure remains allowed because it mutates no ledger; already-dispatched caravans are independent real mechanics.

## Guarantees and limitations

Verified in unit tests, fresh 79/79 GameTests, and an isolated dedicated server run with two restarts:

- snapshot and checksum stable across repeated destruction requests/restarts;
- six materialized chests matched snapshot `{iron_ingot=10000, bread=28}` exactly after partial 4/6 progress persisted, server stop, restart, completion, and a second restart;
- ledger empty after finalization; repeated verification matched with no duplicate items.

Known limitation: Minecraft world block-entity saves and SavedData saves are not one atomic transaction. If a crash occurs in the tiny window after a physical chest is placed but before its custom-name component is durably saved, recovery finds an unidentified container and deliberately enters `RECOVERY_REQUIRED` rather than guessing (snapshot preserved; no loss/duplication). Manual operator reconciliation is then required. A mismatch between a previously recorded completed batch and its chest also enters `RECOVERY_REQUIRED`. No forced chunk loading is performed; an unavailable destination chunk leaves the record pending.

## Regression verification at tested commit

- Full JUnit: **900/900 tests, 142 suites, 0 failures/errors/skipped**.
- Fresh isolated GameTestServer: **79/79 required GameTests** (existing 76 + 3 dedicated liquidation tests).
- Build/licensing: dev and release validation **0 errors / 0 warnings**.
- Dedicated-server runtime evidence stored in `docs/evidence/generation_3_0_liquidation/`.
- Generation 3.1 and artillery/military transport have not started.
