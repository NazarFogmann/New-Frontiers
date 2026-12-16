# Economy and Stock Ledger

**Status:** Phase 11 implementation COMPLETE. Economy spans Phase 2 stock/production, Phase 8
settlement currency/tariffs, Phase 9 player wallets/background scheduling, Phase 10 supply-only
military missions, and Phase 11 bounded operative markets/finished-item procurement. Schema 10
(Phase 11 additions are additive tags).

## 1. Core accounting principles

- **No fabricated resources.** Abstract stock, physical containers and currency are distinct.
  New Frontiers never creates `ItemStack`s from abstract balances, never credits abstract stock
  merely because an inventory is expected to contain items, and never grants free items.
- **Vanilla production chains remain the source of basic goods.** Production rules operate on
  vanilla item ids/components (or explicitly verified items); no hidden conversion from raw
  crafting materials is used to conjure finished Superb Warfare items.
- **Server authority and idempotence.** All mutations occur on the server thread; transactions,
  purchases, trades, transfers and tariffs are keyed by UUID/reference and replay-safe within
  bounded history windows.
- **No offline progress.** Production/consumption/market passes advance only while the server
  runs through the bounded scheduler.

## 2. Resource identity and stock representations

`ItemResource` identifies an item by registry id plus data component patch (not display name):
`ItemResource.of(ResourceLocation)` creates a plain variant; `ItemResource.fromStack(ItemStack)`
captures actual components; NBT persists id + optional encoded patch. Commands accept namespaced
plain item ids.

| Representation | Truth | Storage |
|---|---|---|
| Abstract | Numeric ledger balance | `StockLedger` in `SettlementEconomy` |
| Physical | Actual `ItemStack`s | Real `Container`/player inventory measured/extracted directly |
| Reserved | Abstract quantity promised but unavailable for spending | `StockLedger.reservations` |

`PhysicalInventoryAdapter.measure(...)` is read-only. A generic transactional physical→abstract
write bridge is deliberately not implemented; physical operations are explicit domain paths
(construction extraction/refund, market container delivery/trades, founding extraction) with
confirmation and idempotence. There is no command/UI that converts an inventory into abstract
stock or vice versa.

## 3. Stock ledger and production

`StockLedger` (per settlement) tracks:

```text
balances: Map<ItemResource, Long>
reservations: Map<ItemResource, Long>
appliedTransactions: bounded LinkedHashSet<UUID> (256 recent ids)
```

Operations: positive-only `add` with overflow checks; `remove` limited to unreserved available
stock; `reserve`/`release` bounded by available/reserved; atomic `applyTransaction(id, inputs,
outputs)` using a working copy; `available = balance - reserved`. Failed/insufficient/duplicate
transactions do not mutate state; balances never go negative; outputs are credited only after all
inputs succeed. History is bounded to 256 ids, so retries older than the window are not protected
(documented).

`ProductionEngine.apply` is pure and delegates to ledger transactions. Default demonstration
rules (`newfrontiers:grain_to_bread`: 3 wheat → 1 bread every 200 ticks; `bread_consumption`: 1
bread consumed every 400 ticks) are centrally defined. Since Phase 9, `BackgroundSimulationService`
executes enabled rules for loaded/unloaded settlements through the existing ledger/rules with
deterministic per-cycle transaction ids; unloaded settlements use numeric simulation without
chunk loading, while farm-owning settlements suppress numeric rules when the physical farm is
active to avoid double counting.

## 4. Settlement currency and player wallets

- **Settlement treasury (Phase 8):** `SettlementEconomy.currencyBalance` is a whole-credit long
  with a bounded `CurrencyTransaction` audit journal validated on load (non-negative, chained
  balance). Pre-currency saves receive a deterministic 10,000-credit starting balance once; no
  money is minted on load, login or routine dispatch.
- **Player wallets (Phase 9):** `PlayerWallet` accounts are keyed by player UUID, separate from
  settlement treasuries, default balance zero, with a bounded chained transaction journal.
  `WalletService` performs atomic, journal-referenced transfers between player wallets and between
  wallets and treasuries; treasury withdrawals require explicit operator authorization and respect
  open railway tariff reservations.
- **Railway tariffs (Phase 8):** before cargo/schedule changes, `RailwayTariffService` reserves
  `20 + 1*liveDistanceBlocks + 2*quantity` credits; on verified delivery it settles the delivered
  quantity and releases the remainder; cancellation/failure releases the remainder; references
  `tariff:<id>:payer/:payee` are idempotent. Open reservations reduce available funds.

## 5. Phase 11 operative markets and finished goods

### 5.1 Explicit finished-item catalog
`src/main/resources/data/newfrontiers/market/finished_items.json` (version 1, currency
`newfrontiers:credit`) lists only six verified Superb Warfare 0.8.9.2 registry ids:

| Item id | Display | Category | Base price | Min | Max |
|---|---|---|---:|---:|---:|
| `superbwarfare:small_shell_ap` | Small Caliber Armor Piercing Shells | AMMUNITION | 24 | 12 | 60 |
| `superbwarfare:small_shell_he` | Small Caliber High Explosive Shells | AMMUNITION | 30 | 15 | 75 |
| `superbwarfare:medium_shell_ap` | Medium Caliber Armor Piercing Shells | AMMUNITION | 48 | 24 | 120 |
| `superbwarfare:handgun_ammo` | Handgun Ammunition | AMMUNITION | 8 | 4 | 20 |
| `superbwarfare:rifle_ammo` | Rifle Ammunition | AMMUNITION | 14 | 7 | 35 |
| `superbwarfare:armor_plate` | Armor Plate | ARMOR | 90 | 45 | 225 |

Prices are whole credits; purchases clamp/validate against the explicit bounds. Unknown or
non-catalogued item ids are rejected.

### 5.2 Physical market offers
`MarketService` finds a loaded settlement commercial building whose `functional_offsets` resolves
to a real `Container`. Without a physical market container, no offers are created or refreshed.
`MarketPricing` supports a bounded raw-good base-price table (12 vanilla items, base 1–14 credits)
with raw prices clamped to `[1, 40]` credits and demand levels clamped to `[1, 5]`. Offers are
bounded: `maxUnits <= 64`, raw offer budget capped by `min(treasury/3, units*price, 50,000)`, and
offer lifetime 2,400 ticks. Three offer types exist:

1. **`SETTLEMENT_BUYS_RAW`** — settlement buys raw goods from a player using existing treasury
   credits. Player raw goods are extracted from real player inventory/container and inserted into
   the physical market container; treasury credits transfer to the player wallet via
   `WalletService`; offer budget/units/demand update.
2. **`SETTLEMENT_SELLS_RAW`** — player buys surplus raw goods from physical settlement market
   stock using real wallet credits; wallet credits transfer to the settlement treasury and raw
   goods transfer to the player. Only generated when physical stock exceeds desired stock.
3. **`RAW_FOR_FINISHED`** — player exchanges a bounded raw quantity (computed from catalog base
   price and raw price, clamped 1–16) for **one** catalogued finished item per unit, with **no
   credits**. The finished item must exist in physical market stock and is removed before
   delivery; raw goods are physically stored in the market container. Offer units are bounded by
   physical stock (max 8 per refresh).

All trades use caller-supplied transaction UUIDs; duplicate transaction ids return the existing
record with no duplicate extraction/delivery/transfer. Physical extraction/insertion is checked
before mutation, and quantities/units/status/expiry are validated.

### 5.3 Treasury-financed finished purchases
`MarketService.purchaseFinished` / `completePurchase`:
- Validate the catalog entry, positive quantity, catalog price/bounds and settlement.
- Use a caller-supplied purchase UUID: an existing `FinishedPurchase` is returned unchanged
  (replay-safe; no double debit/delivery).
- Debit settlement treasury currency for `unitPrice * quantity`; this is an explicit monetary
  **sink** (recorded as completed purchase sink in the monetary report).
- Deliver real physical item stacks to a loaded real destination container; verify the delivered
  quantity; if delivery fails, refund the debited currency exactly once and record failure.
- **Do not consume raw crafting materials** for finished purchases.
- Bound auto-procurement to military organizations with existing treasury budget, loaded physical
  destination and bounded purchases per pass; it uses the same catalog/debit/physical-delivery
  rules.

### 5.4 Monetary reporting and stability controls
`/newfrontiers market monetary` reports settlement count, treasury total, wallet total, total
supply (treasury + wallets), pending debits, completed purchase sinks and transaction count.
Implemented stability controls are bounded offer units/budgets/prices/lifetimes, replay-safe UUID
journals, explicit treasury debits as sinks, wallet/treasury separation, zero-default wallets,
physical-stock backing for finished barter, and no fabricated money/items. **No complete economic
equilibrium, global price stability or anti-inflation guarantee is claimed**; the system remains
a bounded game economy rather than a validated macroeconomic model.

## 6. Commands

Permission level 2 (console/operator):

```text
/newfrontiers stock list|inspect|add|remove ...
/newfrontiers economy inspect|balance|transactions ...
/newfrontiers wallet balance|transactions|toPlayer|toSettlement|fromSettlement ...
/newfrontiers market list|inspect|refresh|supply|purchase|monetary ...
```

`stock add/remove` are explicitly debug operations on abstract accounting only; they never create
physical items. Market supply/purchase commands as a player use real player inventory/containers.

## 7. Persistence and quarantine

- `economies` persist settlement stock balances/reservations/recent transaction ids, production
  rules, currency balance/journal; missing economies are repaired with defaults, malformed
  economies quarantined.
- `playerWallets` persist wallet balances/journals; `marketOffers`, `marketTransactions` (bounded
  512) and `finishedPurchases` are additive schema-10 Phase 11 tags; malformed records quarantined.
- No offline progress; restart preserves balances/offers/purchases and replay protection within
  bounded histories.

## 8. Culture preference metadata

`CultureProfile` exposes integer preference weights in `[-100, 100]` for resource ids as metadata
queried by systems; current stock operations and production do not alter outcomes from preference
alone. Definitions use actual vanilla item ids; no custom goods registry or invented rice/tea/
silk/porcelain items exists. See `docs/CULTURAL_PROFILES.md`.

## 9. Known limitations

- No generic transactional physical↔abstract stock bridge or command/UI for arbitrary container
  conversion; only explicit domain material/trade/delivery paths exist.
- No complete economic equilibrium or anti-inflation proof; no banking, loans, global auction
  house, dynamic macro model or complete price-discovery guarantee.
- Market transactions and currency journals are bounded; retries outside bounded windows are not
  replay-protected.
- Raw production rules are centrally defined, not yet fully datapack-driven; bread consumption is
  a bounded scheduler rule rather than full population-driven demand simulation.
- Only the six explicit Superb Warfare finished items are catalogued; finished-item purchases use
  treasury currency and physical delivery, not raw-material crafting shortcuts.
- Phase 12 (complete for approved scope, with explicit limitations) adds no new economic formula, currency source or market mechanism.
  Its operations coordinator only reads durable bread deficits/surplus and dispatches existing
  virtual caravans with real ledger debits/credits; Phase 5 conflict blocks trade routes and
  refunds in-transit caravans once. Dedicated p01 observed persistent bread shortage when
  consumption ran without wheat production, confirming redistribution does not fabricate food or
  guarantee equilibrium; details in local `docs/phases/PHASE_12_*` (ignored by Git).

## Generation 2.2 physical production boundary

The three verified NWU production facilities produce physical items in real Create millstone output inventories; `farm collect` moves those real ItemStacks to a real physical warehouse container. This physical flow remains distinct from the abstract settlement `StockLedger`; no automatic or hidden physical?virtual conversion, fabricated inventory, free item consumption or modded weapon/military production chain was added. Facility outputs are basic vanilla goods except the existing Create milling output `create:wheat_flour`/seeds; construction materials continue to be delivered/consumed through exact physical ledgers (acceptance 11,645 items exact; rolling 14,073; stony 13,812; zero residuals/discrepancies).


## Generation 2.6 faction procurement, NPC purses and death loot

- `ArmoryService` extends existing economy accounting rather than creating a second currency. Faction
  treasuries pay exact-once procurement costs (`unitPrice * quantity` from the maintained 15-entry
  recipe-cost catalogue) with idempotent debit/refund references; physical ItemStacks are delivered
  to loaded faction warehouse containers and verified. Failed/insufficient purchases create no
  items and never debit twice.
- NPC personal purses are real persisted balances funded only by legitimate settlement-treasury
  transfers (`armory fund`, idempotent reference); no wallet is seeded for free. Death debits a
  deterministic bounded fraction (25%-100%, seeded per death identity) into pending money loot; a
  zero-balance NPC creates no money. Pickup credits the existing player wallet exactly once via
  `npc-loot:<id>` journal reference; duplicate pickup/reconciliation cannot double-credit.
- `SettlementLifecycleService.totalCurrencySupply()` and `MarketService.monetaryReport()` include
  treasury balances, player wallets, conquest estates, NPC purses and pending money loot. Local
  acceptance verified a constant 24,908-credit total across funding, death, restart, pickup and
  delivery; procurement purchases remain documented monetary sinks. No player-facing weapon or
  ammunition production chain was introduced.
