# Phase 8 Final Report — Autonomous Railway and Real Create Delivery

## A. Status

**PARTIALLY COMPLETE**

The central real-gameplay requirement is now **verified**: a genuine Create train was assembled from
real bogeys, train casing, controls, a lit Blaze Burner conductor, a cargo barrel and a real Super Glue
carriage; it was recognised by Create; it accepted a real destination schedule; it moved on real
Create track; a real package containing 4 stone (order 42) was loaded from a source postbox, carried
by the train, unloaded into a destination postbox, and verified by contents and order id.

A second required GameTest demonstrates autonomous terrain planning, funding, NPC crew assignment and
progressive placement of real `create:track` blocks with real Create graph verification.

Phase 8 remains PARTIALLY COMPLETE because these expansion criteria are still not satisfied:

- automatic curved/Bezier track placement (the physical builder is straight axis-aligned only);
- a full locomotive/wagon preset catalog (initial locomotive preset only);
- automatic station surveying from terrain (station positions are command-supplied);
- a dedicated-server manual delivery (the required GameTest is the real-world delivery evidence);
- restart-during-transit and live player schedule modification scenarios.

`phase-8-final` is therefore **not created**. A new partial checkpoint `phase-8-partial-2` is created
without moving or deleting the original `phase-8-partial`.

## B. Repository

| Item | Value |
|---|---|
| Starting HEAD | `2d235635b782566b21e5add8e8894b01f8746cee` |
| Branch | `main` |
| Starting tag | `phase-8-partial` (object `ed152482946516aac0ff794e02a9cb6442ee30c7`) |
| Final implementation commit | recorded below after commit |
| Final tag | `phase-8-partial-2` (annotated) |
| Bundle | `E:\New Frontiers Backups\phase8\newfrontiers-phase8-partial2.bundle` |
| Original Phase 8 bundle | untouched at `E:\New Frontiers Backups\phase8\newfrontiers-phase8.bundle` |
| Phase 0–7 bundles/tags | untouched |

## C. Implementation

### Terrain planning

- `RailwayRoutePlanner` evaluates direct surface, perpendicular detour, high bridge/viaduct, low tunnel
  and mixed/median alternatives.
- Real bounded terrain sampling through `RailwayWorld`/`ServerRailwayWorld`; unloaded chunks are never
  treated as empty; technical GameTest barriers are ignored.
- Gradient, bridge span, tunnel span, build-height and obstruction checks.
- Deterministic selection by feasibility, total resource cost, engineering kind, length and id.

### Economic model

- `RailwayCostModel` prices track, bridge, tunnel, station, junction, locomotive and wagon work in real
  `ItemResource` identities.
- Explicit short-bridge policy: zero standard cost below 100 blocks; configured rule at 100+.
- `RailwayFundingService` derives provenance from enabled production rules and current stock, reserves
  atomically, consumes through `StockLedger.consumeReserved`, releases on cancellation, and refuses
  missing resources.
- No fabricated balances, no negative balances.

### Persistent network and construction

- Schema 9 adds `railwayRoutes`, `railwaySegments`, `railwayConstruction`, `railwayFunding` and
  `railwayCrews`.
- `RailwayConstructionService` lifecycle: route alternatives → approval → funding → crew → progressive
  placement → Create validation.
- Pending-operation journal and restart reconciliation.
- The server scheduler advances one project by one block every 60 ticks and validates after a delay.
- No force-loading; unloaded chunks block the cursor.

### Station and rolling stock

- `RailwayRollingStockService` places real `create:track_station`, configures the relative track target
  and primary direction, names the station, places a real postbox, sets its address, attaches it to the
  station and registers the waypoint association.
- Locomotive preset: two small bogeys, barrel cargo container, forward and backward Train Controls, lit
  Blaze Burner conductor, real Super Glue carriage.
- Genuine Create station assembly; real train UUID discovered and registered with schedule ownership.

### Schedule and cargo

- Original/installed schedule NBT persisted; external schedule changes are preserved.
- Destination schedule installation starts `startCurrentInstruction` and `startNavigation`.
- Real mail transfer loads packages from a source postbox to real train cargo.
- Real train movement on real track; destination mail transfer unloads into the real destination
  postbox.
- Delivery is recorded only after destination contents and order id are verified.

### Commands

Added `railway route plan/decision`, `railway construction list/inspect/approve/fund/start/advance/
validate/pause/resume/cancel/estimate`, `railway crew list/create/assign/release`, `railway station
build` and `railway rollingstock build`.

## D. Economic verification

- Resource provenance is derived from enabled settlement production rules and positive stock.
- Unit tests cover reservation, consumption, double-spend prevention, unavailable resources, release
  and persistence.
- Bridge boundary tests: 0 and 99 blocks cost zero; 100 and 101 are non-zero; 108 is larger than 100.
- Costs use real item identities, not display names or arbitrary numbers.

## E. Physical verification

| Requirement | Result |
|---|---|
| Real Create track placement | **PASS** — autonomous GameTest |
| Create track graph recognition | **PASS** |
| Autonomous construction workflow | **PASS** — required GameTest |
| Real station construction/registration | **PASS** |
| Real package-port attachment | **PASS** |
| Real carriage assembly (bogeys/controls/conductor/glue) | **PASS** |
| Real Create train recognition | **PASS** — 1 carriage, conductor present |
| Real schedule installation/start | **PASS** |
| Real train movement | **PASS** |
| Real source package loading | **PASS** |
| Real destination package unloading | **PASS** |
| Destination content/order verification | **PASS** — 4 stone, order 42 |
| Complete end-to-end physical delivery | **PASS** |
| Bridge/tunnel physical placement | **NOT VERIFIED** in a real GameTest (unit-tested builder) |
| Curved/Bezier track | **NOT IMPLEMENTED** |
| Dedicated-server manual delivery | **NOT VERIFIED** |
| Restart during transit | **NOT VERIFIED** |

GameTest evidence:

```text
ASSEMBLY EXP: arrived train=...
currentStation=...
destPackages=[PackageSnapshot[address=Destination, orderId=42, contents=[4 minecraft:stone]]]
delivered=true
========= 31 GAME TESTS COMPLETE =========
All 31 required tests passed :)
```

## F. Testing

| Category | Result |
|---|---|
| Unit tests | **317, 0 failures** |
| GameTests | **31 required, all passed** |
| Physical delivery GameTest | **PASS** |
| Autonomous construction GameTest | **PASS** |
| Dedicated server schema 9 load | **PASS** |
| Client schema 9 load | **PASS** |
| Mandatory dependencies | **PASS** (Create 6.0.10, Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0) |
| Schema 7→8 and 8→9 migrations | **PASS** (unit tests) |
| Clean clone build/tests/GameTests | recorded after release |
| `git fsck` | recorded after release |

## G. Limitations

- Physical builder is straight east-west/north-south only; detour candidates are planned but not
  physically buildable.
- No Bezier/curved track placement.
- Initial rolling-stock preset is a single-carriage east-west locomotive; no wagon catalog.
- Station positions are supplied by command, not automatically surveyed.
- NPC crews are persistent administrative/visible identities; they do not carry every rail or place
  blocks through visible pathfinding.
- No dedicated-server manual delivery; the required GameTest is the real-world evidence.
- No restart-during-transit or live player schedule modification test.
- The GameTest world contains accumulated test stations/trains from repeated runs.
- Create reflection is version-pinned to 6.0.10.

## H. Release

- Final code commit/tag/bundle metadata is recorded in the final response because the bundle hash is
  computed after the tagged commit.
- `phase-8-partial-2` is the new preservation tag; the original `phase-8-partial` and all Phase 0–7 tags
  and bundles are untouched.
- The release bundle is `E:\New Frontiers Backups\phase8\newfrontiers-phase8-partial2.bundle`.
- Clean-clone build, unit tests, GameTests and `git fsck` are performed from the final bundle and
  reported in the final response.

## I. Next step

Phase 8 remains open. The exact remaining work is: real curved/Bezier track placement, a broader
rolling-stock/wagon preset catalog, automatic station site surveying, dedicated-server manual delivery
evidence, and restart/player-schedule scenarios. **Phase 9 must not begin.**
