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
- `SettlementLifecycleService.forceDestroy(settlementId, cause, attackerFactionId, ...)` / `/newfrontiers lifecycle destroy <settlement> <cause> [attackerFaction]` explicitly records cause/attacker; hostile faction attribution is also written as faction attack contributions so the existing destruction `DestructionTransaction` credits the attacking faction estate rather than neutral fallback.
- `SettlementLiquidationService.ensureRequested` overload accepts explicit cause + attacker faction.

Validation:
- `HOSTILE_FACTION` requires nonblank previous owner, nonblank valid attacker ResourceLocation normalized through `ContentIds.normalize`, distinct from previous owner, and beneficiary equal to attacker.
- Non-hostile causes require blank attacker and beneficiary equal to previous owner or the defined fallback `neutral:unattributed`.
- Faction identifiers are bounded to 200 chars; paid positive payout requires itemized valuation; contradictory/incomplete combinations are rejected by the record constructor/migration parser.
- Legacy records lack metadata, keep cause `UNRECORDED_LEGACY` and `NOT_DETERMINED` payout status, never auto-pay, and preserve snapshot/settlement state. Pre-schema-23 DESTROYED settlements that have no liquidation record receive a conservative legacy snapshot record (`ensureLegacyRequested`) with no automatic payout.
- Fallback validity is decided only at creation time from registered factions, so later registry changes cannot invalidate an authoritative historical beneficiary.

Beneficiary and payout:
- Hostile: attacking faction (`faction:<attacker>` conquest estate account). The separate existing destruction treasury transfer also credits that same faction estate.
- Non-hostile: previous owner faction if registered in `PoliticalRegistry`; otherwise `neutral:unattributed` fallback account, never arbitrary faction or silent discard.
- Payout amount is derived from the full immutable original snapshot, never from partially materialized chests.
- Account prefixing uses exact fallback equality (`FALLBACK_BENEFICIARY.equals(beneficiary)`), so namespace `neutral:*` attacker ids still map to `faction:<id>`.

## Capture

`SettlementService.capture(settlementId, capturingFactionId, tick)` (and `captureSettlement`, `/newfrontiers settlement capture <id> <faction>`) is distinct from destruction:
- rejects destroyed/liquidating settlements and same-faction capture;
- validates the capturing faction through existing faction validation;
- updates only `SettlementRecord.factionId`, keeps StockLedger balances/lock state, lifecycle ACTIVE, no liquidation record, no destruction transaction, no payout;
- records a capture operation receipt (ownership update and receipt are stored in the same `NewFrontiersWorldData` SavedData save; the receipt key includes previous/new owner so repeated historical transitions remain distinguishable);
- `setFaction` also refuses destroyed/liquidating settlements.

## Financial valuation and payout

- Uses existing authoritative `CataloguePricing.unitPrice` (with existing `MarketPricing.rawBasePrice` compatibility fallback when no runtime catalogue is initialized); no second catalogue.
- Integer credits only; `quantity * unitPrice` and totals use exact `Math.multiplyExact`/`Math.addExact`; rounding is exact integer product with no fractional rounding.
- Itemized `ValuationEntry(resourceId, quantity, unitPrice, totalValue)` persisted in the liquidation record, validated to conserve snapshot resources and total `payoutAmount`; positive payout amount without itemized valuation is rejected.
- Unknown/unpriceable or overflow resource keeps operation pending (`MATERIALIZED` awaiting valuation or `RECOVERY_REQUIRED`), never zero payout/discard.
- Payout credit uses durable `ConquestEstateAccount` `EstateTransaction` reference `liquidation-payout:<operationId>` and `OperationReceipt` key `liquidation-payout:<operationId>`; beneficiary key `faction:<id>` or `neutral:unattributed` fallback.
- Normal physical materialization path verifies all chests, persists valuation and payout, closes settled ledger to zero locked `StockLedger`, sets `FINALIZED`, records base receipt.
- `RECOVERY_REQUIRED` stops physical attempts, preserves immutable snapshot and existing chests untouched, credits full-snapshot valuation exactly once to the already-determined beneficiary, closes ledger, and transitions to terminal `FINALIZED_MONETARILY`.
- Terminal states are `FINALIZED` and `FINALIZED_MONETARILY`; both permit settlement deletion and finalized-record trimming; `liquidation verify` accepts `FINALIZED_MONETARILY` when payout is PAID.
- Retries/restarts check durable payout receipt/account reference before crediting: crash after payout before finalization completes without duplicate payment; crash before payout pays once; repeated recovery is idempotent. A recovery failure catch never reverts already-persisted PAID/valuation progress.
- Legacy `UNRECORDED_LEGACY` records never auto-pay.

## Persistence and migration

Schema 24 adds destruction metadata fields to `SettlementLiquidationRecord` NBT:
`cause`, `previousOwnerFactionId`, `attackerFactionId`, `beneficiaryFactionId`, `payoutStatus`, `payoutReceipt`, `payoutAmount`, `paidTick`, `valuation` list.
`migrateV23ToV24` is an additive pure NBT transform adding explicit legacy/undetermined defaults to existing liquidation records without inferring attacker/beneficiary or marking paid. Settlement owners/StockLedger contents are preserved; migrated liquidating economies remain locked.

## Runtime evidence (`docs/evidence/generation_3_0_destruction/`)

Disposable dedicated server evidence:
- `capture_runtime.txt` (commits `395c725`/`afe9d21`): settlement `ad67990e-15f9-4d85-83db-9ce83891de09` owned by `newfrontiers:new_world_union` with stock `{iron_ingot=2000, bread=33}`; `/newfrontiers settlement capture ... newfrontiers:eastern_pact` changed owner to eastern_pact with `ledgerPreserved=true liquidation=false`, stock unchanged, lifecycle ACTIVE, no liquidation record.
- `hostile_destroy_init.txt` / `hostile_destroy_final.txt` / `restart_verify.txt` (commit `1bec0a5`): captured owner persisted across restart; `/newfrontiers lifecycle destroy ... HOSTILE_FACTION newfrontiers:new_world_union` produced cause HOSTILE_FACTION, previousOwner eastern_pact, attacker/beneficiary new_world_union, snapshot `{bread=26, iron_ingot=2000}`, payout PAID 28130, verify chests=2 match=true, restart no duplicate payout. This pre-QA-fix run showed `estateAccounts=2` because the separate 10000 treasury destruction transfer still went neutral; that currency-attribution defect was fixed in `ab415ba`.
- `hostile_attribution_fixed_init.txt` / `hostile_attribution_fixed_final.txt` (final fixed code `ab415ba`, fresh disposable server): owner new_world_union destroyed by HOSTILE_FACTION eastern_pact with 1000 iron; record `FINALIZED cause=HOSTILE_FACTION previousOwner=newfrontiers:new_world_union attacker=newfrontiers:eastern_pact beneficiary=newfrontiers:eastern_pact payoutStatus=PAID payoutAmount=14000 receipt=liquidation-payout:df3ea0e7... materialized=1/1`; verify `state=FINALIZED payoutStatus=PAID payoutAmount=14000 chests=1 unloadedBatches=false batchMismatch=false match=true`; `lifecycle supply` after shows `total=24000 estates=24000 estateAccounts=1` (10000 treasury transfer + 14000 stock payout both credited to the single attacking faction estate), lifecycle DESTROYED, stock empty.
- GameTest evidence `gametest_final.log.txt` / `gametest_final_summary.txt`.

## Verification status

- JUnit: **917/917 tests, 143 suites**, 0 failures/errors/skipped (includes 15 focused cases in `SettlementDestructionOwnershipTest`).
- Fresh isolated GameTestServer: **79/79 required GameTests** (includes physical materialization, rollback reconciliation, untagged chest conflict → monetary recovery, evidence log committed).
- Build/licensing: dev/release 0 errors/0 warnings; final JAR hash in final report.
- Generation 3.1 not started; overall Generation 3.0 remains PARTIALLY COMPLETE because real development construction execution, Gen 3.0 multiplayer client/screenshots, and Gen 3.0 scale/soak remain outstanding.
