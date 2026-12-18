# Generation 3.0 Settlement Destruction Ownership, Causes & Financial Recovery

Baseline: `main` at `c9878bb77222297dad5001e0f1d4cbbf5032016e` (schema 23).
Final schema: **24** (additive v23->v24 liquidation ownership/payout metadata migration).

## Resource ownership

- `StockLedger` remains the sole authoritative economic resource inventory for living settlements. Normal production, consumption, trade, needs, and development operations use virtual quantities only and never inspect warehouse containers.
- `SettlementInventoryService` projection remains removed; no physical warehouse synchronization was reintroduced.

## Destruction cause model

`DestructionCause`: `HOSTILE_FACTION`, `ECONOMIC_COLLAPSE`, `POPULATION_EXTINCTION`, `ADMINISTRATIVE`, `OTHER`, and migration-only `UNRECORDED_LEGACY`.

Entry points:
- `SettlementLifecycleService.reconcile` infers hostile cause when attack contributions contain exactly one non-owner faction; otherwise `POPULATION_EXTINCTION`.
- `SettlementLifecycleService.forceExtinguish` (admin command) records `ADMINISTRATIVE` when no attacking faction/player faction is supplied, or `HOSTILE_FACTION` when a distinct faction is supplied/derived.
- `SettlementLifecycleService.forceDestroy(settlementId, cause, attackerFactionId, ...)` / `/newfrontiers lifecycle destroy <settlement> <cause> [attackerFaction]` explicitly records cause/attacker for deterministic diagnostics.
- `SettlementLiquidationService.ensureRequested` overload accepts explicit cause + attacker faction.

Validation:
- `HOSTILE_FACTION` requires nonblank previous owner, nonblank valid attacker ResourceLocation distinct from previous owner, and beneficiary equal to attacker.
- Non-hostile causes require blank attacker and beneficiary equal to previous owner or the defined fallback `neutral:unattributed`.
- Paid records require a durable payout receipt; contradictory/incomplete combinations are rejected by the record constructor/migration parser.
- Legacy records lack metadata, keep cause `UNRECORDED_LEGACY` and `NOT_DETERMINED` payout status, never auto-pay, and preserve snapshot/settlement state.

Beneficiary:
- Hostile: attacking faction (`faction:<attacker>` conquest estate account).
- Non-hostile: previous owner faction if registered in `PoliticalRegistry`; otherwise `neutral:unattributed` fallback account, never arbitrary faction or silent discard.
- Payout amount is derived from the full immutable original snapshot, never from partially materialized chests.

## Capture

`SettlementService.capture(settlementId, capturingFactionId, tick)` (and `captureSettlement`, `/newfrontiers settlement capture <id> <faction>`) is distinct from destruction:
- rejects destroyed/liquidating settlements and same-faction capture;
- validates the capturing faction through existing faction validation;
- updates only `SettlementRecord.factionId`, keeps StockLedger balances/lock state, lifecycle ACTIVE, no liquidation record, no destruction transaction, no payout;
- records an idempotent capture operation receipt;
- `setFaction` also refuses destroyed/liquidating settlements.

## Financial valuation and payout

- Uses existing authoritative `CataloguePricing.unitPrice` (with existing `MarketPricing.rawBasePrice` compatibility fallback when no runtime catalogue is initialized); no second catalogue.
- Integer credits only; `quantity * unitPrice` and totals use exact `Math.multiplyExact`/`Math.addExact`; rounding is exact integer product with no fractional rounding.
- Itemized `ValuationEntry(resourceId, quantity, unitPrice, totalValue)` persisted in the liquidation record, validated to conserve snapshot resources and total `payoutAmount`.
- Unknown/unpriceable or overflow resource keeps operation pending (`MATERIALIZED` awaiting valuation or `RECOVERY_REQUIRED`), never zero payout/discard.
- Payout credit uses durable `ConquestEstateAccount` `EstateTransaction` reference `liquidation-payout:<operationId>` and `OperationReceipt` key `liquidation-payout:<operationId>`; beneficiary key `faction:<id>` or `neutral:unattributed`.
- Normal physical materialization path verifies all chests, persists valuation and payout, closes settled ledger to zero locked `StockLedger`, sets `FINALIZED`, records base receipt.
- `RECOVERY_REQUIRED` stops physical attempts, preserves immutable snapshot and existing chests untouched, credits full-snapshot valuation exactly once to the already-determined beneficiary, closes ledger, and transitions to terminal `FINALIZED_MONETARILY`.
- Retries/restarts check durable payout receipt/account reference before crediting: crash after payout before finalization completes without duplicate payment; crash before payout pays once; repeated recovery is idempotent.
- Legacy `UNRECORDED_LEGACY` records never auto-pay.

## Persistence and migration

Schema 24 adds destruction metadata fields to `SettlementLiquidationRecord` NBT:
`cause`, `previousOwnerFactionId`, `attackerFactionId`, `beneficiaryFactionId`, `payoutStatus`, `payoutReceipt`, `payoutAmount`, `paidTick`, `valuation` list.
`migrateV23ToV24` is an additive pure NBT transform adding explicit legacy/undetermined defaults to existing liquidation records without inferring attacker/beneficiary or marking paid. Settlement owners/StockLedger contents are preserved; migrated liquidating economies remain locked.

## Runtime evidence (`docs/evidence/generation_3_0_destruction/`)

Disposable dedicated server at code commits `395c725`/`afe9d21`/`1bec0a5`:
- `capture_runtime.txt`: settlement `ad67990e-15f9-4d85-83db-9ce83891de09` was owned by `newfrontiers:new_world_union` with stock `{iron_ingot=2000, bread=33}`; `/newfrontiers settlement capture ... newfrontiers:eastern_pact` changed owner to eastern_pact with `ledgerPreserved=true liquidation=false`, stock unchanged, lifecycle ACTIVE, no liquidation record.
- `hostile_destroy_init.txt`: after restart persisted capture owner eastern_pact; `/newfrontiers lifecycle destroy ... HOSTILE_FACTION newfrontiers:new_world_union` produced record cause HOSTILE_FACTION, previousOwner eastern_pact, attacker/beneficiary new_world_union, snapshot `{bread=26, iron_ingot=2000}` checksum `39834b...`.
- `hostile_destroy_final.txt`: final record `FINALIZED cause=HOSTILE_FACTION ... payoutStatus=PAID payoutAmount=28130 payoutReceipt=liquidation-payout:a36beeca-... materialized=2/2`; `liquidation verify ... chests=2 unloadedBatches=false batchMismatch=false ... match=true`; stock empty; lifecycle supply estates increased by 28130 (in addition to the existing separate currency destruction transfer); lifecycle DESTROYED.
- `restart_verify.txt` / `scenario_restart.log.txt`: after server restart, record remained `FINALIZED payoutStatus=PAID payoutAmount=28130`, verify `match=true`, estate supply unchanged (no duplicate payout), captured ownership persisted, settlement DESTROYED.

## Verification status

- JUnit: 914/914 tests, 143 suites, 0 failures/errors/skipped (includes `SettlementDestructionOwnershipTest` 13 focused cases: hostile/non-hostile/fallback, capture, recovery full snapshot, repeated/restart idempotency, unknown price pending, legacy no-pay, invalid combos, duplicate requests, legacy schema23->24 migration, destroyed economic/capture rejection, partial chest preservation GameTest).
- Fresh isolated GameTestServer at `395c725`: 79/79 required GameTests; final commit rerun pending/final report.
- Build/licensing: dev/release 0 errors/0 warnings; final JAR hash in final report.
- Generation 3.1 not started; overall Generation 3.0 remains PARTIALLY COMPLETE because real development construction execution, Gen 3.0 multiplayer client/screenshots, and Gen 3.0 scale/soak remain outstanding.
