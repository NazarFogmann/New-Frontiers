# Economy and Stock Ledger (Phase 2)

**Status:** Implemented. Abstract stock and production are runtime-verified. The physical↔abstract
transfer bridge is intentionally **not implemented**.

## 1. Resource identity

`ItemResource`:

``
ResourceLocation itemId
DataComponentPatch components
``

- Identity is the item registry id plus the component patch, not a display name.
- `ItemResource.of(ResourceLocation)` creates a plain variant.
- `ItemResource.fromStack(ItemStack)` captures actual components.
- `ItemResource.toTag/fromTag` persists the id and, when present, the encoded component patch.
- Commands accept a namespaced item id (`minecraft:wheat`) and create a plain variant.

Variants with different relevant data are different resources. Component-bearing command input is
not exposed in Phase 2; the data model and persistence support it.

## 2. Stock representations

| Representation | Truth | Storage |
|---|---|---|
| Abstract | Numeric ledger balance | `StockLedger` in the settlement economy |
| Physical | Actual `ItemStack`s | Real `Container`/inventory measured by `PhysicalInventoryAdapter` |
| Reserved | Abstract quantity promised but not available for spending | `StockLedger.reservations` |

`StockEntry` records resource, quantity, representation type and (for physical entries) a
`StorageRef` (dimension, position, label). No live inventory object is persisted.

### 2.1 One source of truth

- Abstract balances are not backed by hidden ItemStacks.
- Physical measurements do not automatically credit the abstract ledger.
- No code creates abstract stock because an inventory is expected to contain items.
- No code creates ItemStacks because the ledger contains stock.

### 2.2 Physical inventory adapter

`PhysicalInventoryAdapter.measure(StorageRef, Container)` returns an immutable
`StockEntry.PhysicalSnapshot` counting actual non-empty stacks. It is read-only.

A write bridge was deliberately not implemented. A correct bridge needs extraction/insertion
confirmation, partial-transfer handling, reservations and transaction IDs; guessing one would risk
duplication. The missing bridge is documented rather than faked.

## 3. Ledger

`StockLedger` is per settlement:

``
balances: Map<ItemResource, Long>
reservations: Map<ItemResource, Long>
appliedTransactions: bounded LinkedHashSet<UUID> (256)
``

Operations:

- `add` — positive quantity only, overflow checked;
- `remove` — only unreserved available quantity; insufficient fails without mutation;
- `reserve` — cannot exceed available;
- `release` — cannot exceed reserved;
- `applyTransaction(id, inputs, outputs)` — checks a working copy, then commits atomically;
- `available = balance - reserved`.

### 3.1 Transaction semantics

- Duplicate transaction id → `DUPLICATE`, no mutation.
- Any insufficient input → `INSUFFICIENT_STOCK`, no mutation.
- Inputs may overlap outputs; a working copy handles the net result.
- Outputs are credited only after every input check succeeds.
- Negative/zero quantities are rejected.
- Balances never go negative.
- Transaction ids and balances are persisted. History is bounded to 256 recent ids, so an extremely
  old retry outside the window is not protected; this is documented.

### 3.2 Conservation invariants (tested)

- failed transfer changes neither source nor destination;
- successful transfer moves no more than available;
- repeated transaction id does not double-apply;
- reservations cannot exceed available;
- reserved stock cannot be spent by a production transaction;
- serialization preserves balances, reservations and recent transaction ids;
- no negative balances.

## 4. Production and consumption

`ProductionRule`:

``
UUID settlementId
String id                     stable, namespaced
Map<ItemResource,Long> inputs
Map<ItemResource,Long> outputs
int intervalTicks
boolean enabled
``

Default rules created for each settlement (including migrated Phase 1 settlements):

| Rule | Inputs | Outputs | Interval |
|---|---|---|---|
| `newfrontiers:grain_to_bread` | 3 × `minecraft:wheat` | 1 × `minecraft:bread` | 200 ticks (10 s) |
| `newfrontiers:bread_consumption` | 1 × `minecraft:bread` | — | 400 ticks (20 s) |

These are demonstration rules, not a crafting or industry system.

`ProductionEngine.apply` is pure and delegates to the ledger transaction. Disabled rules,
insufficient inputs and duplicate transaction ids do not mutate stock.

## 5. Scheduler integration and timing

- `EconomyService.start` schedules every enabled rule with the existing `SimulationScheduler`.
- Key: `economy:<settlement-uuid>:<rule-id>` via `scheduleUnique`, preventing duplicate pending
  tasks.
- First run in a session is scheduled one interval after startup.
- Each successful/failed run reschedules itself one interval later.
- Tasks run within the configured per-tick scheduler budget.
- On server stop the scheduler is cleared; on restart a fresh scheduler schedules the first run
  again one interval later.
- No elapsed real time or persisted absolute tick is used for catch-up.
- Runtime evidence: adding 12 wheat produced 9 wheat + 1 bread after one interval, then continued
  normally. Restarting after real downtime kept 0 wheat + 2 bread until a new interval elapsed.

## 6. Commands

Permission level 2, debug-only:

``text
/newfrontiers stock list <settlement-uuid>
/newfrontiers stock inspect <settlement-uuid> <resource-id>
/newfrontiers stock add <settlement-uuid> <resource-id> <amount>
/newfrontiers stock remove <settlement-uuid> <resource-id> <amount>
/newfrontiers economy inspect <settlement-uuid>
``

`stock add/remove` modify only abstract accounting and are clearly labelled DEBUG. They still use
the ledger validation (positive quantity, no negative balance); they do not create physical items.

## 7. Persistence

Schema 2 `economies` list contains, per settlement:

- `settlementId`;
- `stock`: balances, reservations, recent transaction ids;
- `rules`: inputs/outputs/interval/enabled.

Missing economy entries are repaired with defaults and marked dirty; they are not silently ignored.
Malformed economy records are quarantined.

## 8. Culture preference metadata (Phase 3)

`CultureProfile` exposes integer preference weights in `[-100, 100]` for resource ids. They are
metadata queried by future systems; Phase 3 does not use them in stock operations or production.

``java
int w = PoliticalRegistry.current().preferenceWeight(cultureId, resourceId); // 0 fallback
boolean preferred = PoliticalRegistry.current().isPreferred(cultureId, resourceId);
double normalized = PoliticalRegistry.current().normalizedPreference(cultureId, resourceId);
``

No preference changes production outcomes, creates ItemStacks, or alters balances. Definitions use
actual vanilla item ids only; the current project has no custom goods registry. See
`docs/CULTURAL_PROFILES.md` for the initial profiles and gaps (for example, rice/tea/silk/porcelain
have no vanilla items and were not invented).

## 9. Known limitations

- No transactional physical↔abstract bridge.
- No physical inventory command, UI or storage discovery.
- No prices, market, trade contracts, budgets or money.
- No population-driven consumption; the bread-consumption rule is a scheduler demonstration.
- Default rules are centrally defined, not datapack-driven yet.
- Only 256 recent transaction ids are persisted.
- No profiling at scale.
- The unit test covers an empty physical snapshot; actual item-stack measurement was not unit-tested
  because the plain test JVM cannot bootstrap NeoForge registries. The adapter compiles and uses
  real `Container`/`ItemStack` APIs but is **NOT VERIFIED** at runtime in Phase 2.

## 10. Later additions (Phases 8-9)

- **Settlement currency (Phase 8):** SettlementEconomy.currencyBalance is a whole-credit long
  with a bounded CurrencyTransaction audit journal. Pre-currency saves receive a deterministic
  10,000-credit starting balance once; balances persist and are validated on load (non-negative,
  exact journal chain ending at the stored balance). See `PHASE8_CURRENCY.md`.
- **Railway operating tariffs (Phase 8):** RailwayTariffService reserves
  `20 + 1*liveDistanceBlocks + 2*quantity` credits before any cargo/schedule change, settles the
  delivered quantity on verified delivery, releases the remainder on cancellation/failure, and uses
  `tariff:<id>:payer/:payee` journal references for idempotence. Open reservations reduce available
  funds.
- **Production scheduling (Phase 9):** rules are executed by `BackgroundSimulationService` with
  deterministic per-cycle transaction ids; `EconomyService` no longer schedules rules separately.
  Stock reservations are respected by `StockLedger.applyTransaction` (available = balance ?
  reserved).
- **Player wallets (Phase 9):** `PlayerWallet` accounts are separate from settlement treasuries,
  keyed by player UUID, stored in world data with a chained journal; `WalletService` performs
  atomic, replay-safe transfers between wallets and treasuries. See
  `PHASE9_BACKGROUND_SIMULATION.md`.
- **Scale measurements (Phase 9):** 10/50/100-settlement workloads measured and documented; player
  wallets, pricing markets and banking are not part of Phase 9.


## Phase 11 operative markets and monetary controls (COMPLETE)

Phase 11 adds only explicitly allowed economic mechanisms; vanilla production chains remain the source
of basic goods and no new currencies are minted.

- **Finished-item catalog:** `src/main/resources/data/newfrontiers/market/finished_items.json`
  lists only verified Superb Warfare 0.8.9.2 items with explicit base/min/max prices:
  `small_shell_ap` 24 (12-60), `small_shell_he` 30 (15-75), `medium_shell_ap` 48 (24-120),
  `handgun_ammo` 8 (4-20), `rifle_ammo` 14 (7-35), `armor_plate` 90 (45-225). Prices clamp within
  bounds; settlement-specific demand/stock adjustments are bounded.
- **Finished purchases:** treasury currency is debited as a monetary sink (tracked in monetary
  report), real physical items are delivered to a loaded physical container, and no raw crafting
  materials are consumed. Purchase UUIDs are replay-safe; failed delivery refunds exactly once.
- **Raw-for-credits offers:** existing settlement treasury credits transfer to a player wallet via
  `WalletService`; real raw goods are removed from the player's inventory and placed in the
  settlement market container. Wallets remain separate from treasuries.
- **Raw-for-finished barter:** raw goods are consumed from real player inventory/container and stored
  physically; the finished item is removed from real physical settlement market stock before
  delivery. No unlimited demand or arbitrage loop: offer units, budgets, lifetime and per-settlement
  demand are bounded, physical stock must exist, and transaction UUIDs are replay-safe.
- **Monetary report:** `/newfrontiers market monetary` reports treasury total, wallet total, total
  supply, pending debits, completed purchase sinks and transaction count.
- **Auto-procurement:** bounded only for military organizations with settlement treasury budget;
  still debits existing currency and delivers real physical items to real containers.

Dedicated evidence in `docs/phases/PHASE_11_TEST_EVIDENCE.md` and `phase11_p01_market*.txt`.
