# Settlement Generation 2.8 - Physical Caravan & Trade Security

**Status:** COMPLETE for the Generation 2.8 mission scope. Physical trade caravans are real
in-world server-authoritative carriers with real `ItemStack` cargo, normal `PathNavigation`
movement over completed roads/bridges, persistent trade shipments/routes, canonical
treasury/purse money accounting, real armory-issued NPC escorts, hostile-NPC robbery with
physical cargo/money loss, exact-once lifecycle reconciliation, destruction/cancellation/recovery
and additive schema-17 persistence.

**Baseline:** Pre-2.8 bridge hardening commit `a899ac80adcdf5aa70cce72d69280e6d4aa32f7d`.
**Platform/dependencies:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge
5.13.0, Superb Warfare 0.8.9.2 (mandatory, unbundled; 2.6.1 explosion protection unchanged).

## 1. Delivered model

- **Physical carrier (`TradeCaravanEntity`):** registered entity type
  `newfrontiers:trade_caravan` (visible vanilla-model carrier renderer, custom name, synced
  status/origin/destination/waypoint/cargo/money/escort fields). It owns a real 27-slot
  `SimpleContainer` cargo inventory (bounded usable slots), persists its route, waypoint, path
  failures and cargo stacks in NBT, and is never removed when far away.
- **Real movement:** `TradeCaravanTravelGoal` uses normal `GroundPathNavigation` to waypoints on
  a persisted route. No teleporting, no virtual-only carrier, and no chunk force-loading:
  unloaded waypoints/current chunks pause the carrier, repeated path failures mark it stuck and
  trigger bounded reroute or `RECOVERY_REQUIRED`.
- **Real trade routes:** completed `FootpathRoute` records for the settlement pair/dimension are
  preferred (including Stage A suspension bridges), oriented to the source endpoint. Routes are
  bounded by `caravanMaxRoutePoints`; missing footpaths fall back to the existing bounded
  `RoadRoutePlanner` with a fixed server terrain probe. Routes/cargo/payment are persisted in
  `TradeShipmentRecord`.
- **Real cargo inventory:** dispatch extracts exact item stacks (preserving stack components/NBT)
  from loaded active/relocated `CentralWarehouse` containers only when the full quantity and
  destination capacity validate. Delivery inserts the exact physical stacks into loaded
  destination warehouse containers at physical arrival; unloading/missing containers wait
  without force-loading or loss.
- **Canonical money accounting:** there is no money item. Escrow is debited from the source
  treasury with an idempotent `CurrencyTransaction` reference and persisted in a
  `TradeCaravanPurseRecord`; delivery credits destination treasury exactly once; return/cancel/
  destruction refunds remaining escrow to source; robbery transfers stolen money to the robbing
  NPC's canonical purse. `SettlementLifecycleService.totalCurrencySupply()` includes remaining
  caravan escrow alongside treasuries, wallets, estates, NPC purses and pending money loot.
- **Real NPC escorts:** dispatch optionally creates real `NpcRecord`/`NpcEntity` escorts from the
  source settlement and issues loadouts through `ArmoryService.ensureLoadout(..., GUARD)`, which
  consumes actual faction warehouse weapons/ammunition. No free gear exists; if stock is absent
  the existing armory policy applies. `TradeCaravanEscortGoal` follows the carrier via normal
  navigation (priority below combat/daily goals); hostile targeting/melee/firearm combat uses
  the existing Generation 2.6/11 NPC systems and routines remain active after terminal shipments.
- **Hostile robbery:** `TradeCaravanHostileTargetGoal` lets an NPC from an actively hostile
  faction physically target/attack a caravan. `TradeCaravanService` applies bounded robbery when
  a loaded hostile NPC is within physical range and cooldown: it removes a bounded percentage of
  remaining cargo stacks and escrow, drops stolen cargo as physical item entities (or an armed
  robber's persisted loadout when safe), credits stolen money to the robber NPC purse, persists a
  `ROBBERY` incident and decrements remaining manifest. Robbery repeats only after the configured
  cooldown and stops when the shipment is terminal; a robbery that empties cargo marks `ROBBED`,
  refunds any remaining escrow and removes the carrier.
- **Destruction/loss/cancellation/recovery:** `die` handles destruction exactly once, drops
  remaining physical cargo, refunds remaining escrow, records `DESTRUCTION` and marks `LOST`.
  Cancel initiates physical return when needed; on arrival physical cargo returns to source
  containers and escrow refunds exactly once (`CANCELLED`). Missing loaded carriers mark
  `RECOVERY_REQUIRED`; `recover` reconstructs a replacement at the loaded route anchor from the
  remaining manifest only when the local 3x3 chunk neighborhood is loaded (no force-loading),
  and stale non-authoritative carrier copies are cleared/discarded without duplicating cargo.
- **Lifecycle/stores:** additive schema 17 stores `tradeShipments`, `tradeCaravanPurses` and
  `tradeIncidents`, validated/quarantined on load, cross-checked for purse-shipment amount
  consistency, and cleaned up when a settlement is removed. Restart persists active shipments,
  carrier entity/route/cargo, purse escrow and incident history; reconciliation resumes from
  persisted state without duplicate delivery or payment.
- **Bounded scheduler/config/commands:** `TradeCaravanService` runs scheduler task
  `tradecaravan:tick` with bounded per-pass work and synchronized reconciliation. Commands:
  `/newfrontiers tradecaravan list|inspect <id>|dispatch <origin> <destination> <item> <quantity>
  <payment> <escorts>|cancel <id>|recover <id>|incidents <limit>|metrics|pass`.
  Existing virtual `caravan` commands/records remain backward-compatible and separate.
- **Networking:** no new custom payloads were added; the physical carrier uses vanilla entity
  tracking/synced entity data and client-only renderer registration.
- **Protection/dependency preservation:** 2.6.1 explosion protection mixins/events and SW 0.8.9.2
  mandatory/unbundled dependency semantics are unchanged; no third-party code/assets are bundled.

### Configuration (`NewFrontiersConfig` server config)

| Key | Default | Range |
|---|---|---|
| `tradeCaravanMaxActive` | 4 | 1..32 |
| `caravanEscortsPerCaravan` | 2 | 0..6 |
| `caravanCargoCapacitySlots` | 18 | 1..27 |
| `caravanMaxShipmentItems` | 2048 | 1..16384 |
| `caravanMaxRoutePoints` | 512 | 16..4096 |
| `caravanTickIntervalTicks` | 20 | 5..200 |
| `caravanMaxPerPass` | 8 | 1..32 |
| `caravanWaypointRadius` | 3.0 | 1.0..8.0 |
| `caravanPathRetryTicks` | 40 | 5..400 |
| `caravanMaxPathFailures` | 5 | 1..20 |
| `caravanEscortFollowDistance` | 5.0 | 2.0..16.0 |
| `caravanHostileRadius` | 16.0 | 4.0..32.0 |
| `caravanRobberyRange` | 4.0 | 1.5..12.0 |
| `caravanRobberyPercent` | 50 | 1..100 |
| `caravanRobberyCooldownTicks` | 100 | 20..1200 |
| `caravanMaxHealth` | 60.0 | 10.0..500.0 |

## 2. Automated verification

- **JUnit (PASS): 623/623 tests, 0 failures/errors/skipped** (`run/trade_caravan_full_build.log`;
  suites summary 91). New `TradeCaravanTest` (7 tests): empty-manifest/bounds/domain validation,
  purse escrow conservation and statuses, NBT roundtrip, incident roundtrip/quarantine, schema
  16->17 additive migration, empty schema-17 roundtrip, malformed/orphan trade store quarantine.
- **GameTests (PASS): 59/59 required tests** (`run/tradecaravan_gametest_final.log`). Three new
  `TradeCaravanGameTests`:
  1. physical delivery over a real completed road route with real warehouse cargo/payment,
     observed stepwise movement (no teleport), exact treasury settlement, local supply
     conservation, replay idempotency, and an escort receiving a real armory-issued
     glock/ammo from physical warehouse stock;
  2. hostile NPC robbery scenario with physical cargo/money loss, incident records, robber NPC
     purse credit, physical stolen cargo drop/hold, delivery/robbed-out reconciliation and
     local money conservation;
  3. carrier destruction dropping exact cargo/refunding escrow/incident + terminal recovery
     rejection, followed by explicit cancel returning physical cargo/refunding escrow.
- **Licensing/build (PASS):** dev/release validation `errors=0 warnings=0`; JAR 2,438,005 bytes,
  814 entries, SHA-256 `CADAC4AC7923BDA4154AA243669537EB49BDBC332B676DAEC6942FD2652165F2`;
  all tradecaravan classes packaged, no nested/third-party JARs, 2.6.1 mixin metadata
  preserved.

## 3. Isolated dedicated-server + real-client runtime evidence

Sandbox/evidence: ignored `run/asset_pipeline/trade_caravan_2_8/` (copied isolated world
`NF_Trade_Caravan_2_8` derived from the completed Stage A bridge world so the real suspension
bridge is available; prior Stage A world itself untouched). Server loaded the schema-16 save,
performed real schema 16->17 migration with `newfrontiers_world.dat.schema-16.bak-*` and loaded 0
quarantined records.

- **Bridge delivery with escorts:** shipment `9041766a-32b4-48ea-9812-5778abef24b2` dispatched
  32 bread + 250 credits with 2 escorts. Physical carrier moved stepwise from West settlement
  across the suspension bridge (observed X=68.95 -> bridge X=92.45..101.64 -> destination
  X=116.11 via normal navigation, ~12s) and delivered exactly 32 bread to the destination
  warehouse chest `(160,80,-12)`; destination treasury +250, source treasury -250, escrow 0,
  total supply 30,000 conserved. Both escorts issued real `superbwarfare:glock_17` (loaded 17)
  and `handgun_ammo x17` from physical source warehouse stock; screenshots
  `screenshots/tradecaravan_bridge_crossing_1.png` and `_2.png` show the physical carrier and
  two escorts on the suspension bridge in the real client. Evidence:
  `reports/delivery_bridge_travel.txt`, `logs/setup_delivery.out.txt`,
  `reports/final_runtime_state.txt`.
- **Restart persistence + hostile robbery:** shipment `e9440c36-828b-47ba-b565-20e51b667edc`
  (32 bread, 200 credits) was dispatched, server clean restart performed mid-transit (carrier
  and 4 prior robberies/stolen 187 escrow 13 persisted), then resumed to `ROBBED` with 6
  cooldown-bounded robberies, 32 bread stolen, 196 credits stolen to robber purse and 4
  credits refunded to source. Total supply remained 30,000 across treasuries + NPC purse +
  persisted escrow. Evidence: `reports/robbery_restart_travel.txt`,
  `reports/robbery_scenario.txt`, `reports/robbery_incidents.txt`.
- **Clean physical robbery under patched code:** shipment
  `1fdb4ba2-bc8c-4ad0-93ec-f872a23f259c` (32 bread, 200 credits, no escorts) was robbed once
  by hostile `Raider_Robber` (`eastern_pact`): 16 bread stolen as one physical dropped item
  entity near the robber, 16 bread delivered to destination warehouse; 100 credits moved to
  robber purse (balance 296 total including earlier), 100 delivered to destination treasury;
  incidents and local supply conservation (30,000 = 29,704 treasuries + 296 NPC purses)
  verified.
- **Missing-carrier recovery:** shipment `3196f9bb-3b9a-4708-9ffe-2798b245a18b` (32 bread, 175
  credits) had its live carrier moved far outside loaded chunks; scheduler marked
  `RECOVERY_REQUIRED` with incident, `newfrontiers tradecaravan recover` reconstructed
  replacement carrier `0f809c98-f648-3472-8322-edef678d5397` from persistent manifest/escrow
  at the loaded route anchor, resumed physical travel over the bridge and delivered exact
  cargo/payment; recovery incidents and supply conservation recorded (`reports/
  recovery_scenario.txt`).
- **Final screenshot/escort shipment:** shipment `ce312d28-b9b9-47ff-a8e6-ac2e4ae75bd8` (32
  bread, 300 credits, 2 escorts) crossed the bridge (recorded stepwise 56.50 -> 91.44 X during
  screenshot capture) and delivered exactly; screenshots captured; final supply 30,000.

## 4. Limitations and non-claims

- Physical caravan movement requires normal server chunk loading; unloaded routes/carriers
  pause or require explicit loaded-neighborhood recovery and never force-load chunks.
- Robbery is proximity+cooldown bounded by loaded hostile NPCs of an actively hostile faction;
  it is not a full ammunition/ballistics simulation of NPC-versus-caravan damage, and escort
  combat uses existing NPC target/melee/SW firearm systems rather than a new tactical AI.
- Hostile escort-versus-robber combat was not separately stress-tested as a dedicated runtime
  scenario; existing 2.6/2.11 NPC combat code paths and goal priority integration are used.
- Caravans only dispatch between active same-dimension settlements with loaded source and
  destination warehouses and an existing COMPLETED footpath or feasible bounded road route.
- `tradecaravan` shipments are an additive store; the legacy virtual background `caravan`
  service and records are preserved unchanged.
- Multi-client/large-NPC stress, other Superb Warfare versions and non-tested Xaero profiles
  remain NOT VERIFIED (unchanged scope).
