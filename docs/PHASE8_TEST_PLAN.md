# Phase 8 — Test Plan and Results

**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10,
Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT APPLICABLE**.

## Unit tests

Command: `gradlew.bat test --console=plain`

**323 tests, 0 failures.**

New coverage:

| Suite | Result |
|---|---|
| `RailwayPlannerTest` — flat, valley bridge, long mountain tunnel, obstruction detour, unloaded chunk, bridge 0/99/100/101, provenance, determinism, round-trip | PASS |
| `RailwayConstructionTest` — full plan/fund/crew/start/advance/validate, insufficient resources, unloaded stop, restart reconcile, cancellation, crew rules, Create verification failure, persistence | PASS |
| `RailwayFundingTest` — reservation, consumption, double-spend prevention, unavailable resource, release | PASS |
| `RailwayDomainTest`, `RailwayStationRouteTest`, `RailwayTrainServiceTest` | PASS |
| `RailwayRollingStockCatalogTest` — bundled catalog, composition lengths, axis/facing rotation, malformed catalog rejection | PASS |
| Schema 7→8, 8→9 and 9→10 migration, round-trip, quarantine, future-schema protection | PASS |
| Existing Phase 0–7 suites | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**36 required tests, all passed.**

New physical test: `RailwayPhysicalDeliveryGameTests.assembleRealCreateTrain` (required, 1200-tick
window, `railway_platform` structure):

1. build a real straight `create:track` line with stone supports;
2. place and configure a real source `create:track_station`;
3. place two small bogeys, a real barrel cargo container, forward/backward Train Controls, a lit Blaze
   Burner conductor and a real Super Glue carriage;
4. assemble through Create's genuine station assembly and verify one carriage with a conductor;
5. build and configure a real destination station;
6. attach real postboxes to both stations and set addresses;
7. create a real package containing 4 stone with order id 42 and insert it into the source port;
8. verify `runMailTransfer` loaded the package onto the train;
9. install a real Create destination schedule and start navigation;
10. wait for real train movement and arrival;
11. verify the destination postbox contains the same order and 4 stone;
12. succeed only after destination contents are verified.

Observed evidence:

```text
ASSEMBLY EXP: assembled train ... at source
ASSEMBLY EXP: package loaded and schedule installed ...
ASSEMBLY EXP: arrived train=... currentStation=...
destPackages=[PackageSnapshot[address=Destination, orderId=42, contents=[4 minecraft:stone]]]
delivered=true
========= 36 GAME TESTS COMPLETE =========
All 36 required tests passed :)
```

This is a real Minecraft server test world with real Create trains, real track, real schedules, real
mail transfer and real package inventories.

A second required GameTest, `autonomousConstructionBuildsAndVerifiesRealTrack`, exercises the
production construction service in the same real world:

1. create settlement/waypoint data and real production rules;
2. plan a flat east-west route with the terrain planner;
3. approve, fund, assign an NPC crew, start, and progressively place real `create:track` blocks;
4. verify every planned position is real track;
5. validate the real Create track graph and mark the segment operational.

Both required tests pass in the same suite.

## Dedicated server / client

Evidence: `docs/evidence/phase8_server.log`, `phase8_client*.log`, `phase8_restart*.log`.

| Criterion | Result |
|---|---|
| Client startup with mandatory dependencies | PASS (previous checkpoint; rerun if available) |
| Dedicated server startup | PASS (previous checkpoint; schema 10 migration covered by unit/migration tests) |
| Schema migration | PASS for unit/migration tests; world-file migration evidence recorded |
| Real Create bridge availability | PASS |

## Physical verification matrix

| Requirement | Result |
|---|---|
| Real Create track block construction | PASS — GameTest |
| Create recognitions of track graph | PASS — adapter graph node query |
| Real station construction and registration | PASS — GameTest |
| Real station naming and package port attachment | PASS — GameTest |
| Real bogeys/carriage/controls/conductor | PASS — GameTest |
| Real Create train assembly | PASS — 1 carriage, conductor present |
| Real Create schedule installation and start | PASS — GameTest |
| Real train movement on real track | PASS — GameTest arrival |
| Real package loading from source port | PASS — GameTest |
| Real package unloading into destination port | PASS — GameTest |
| Destination content verification | PASS — 4 stone, order 42 |
| Complete real end-to-end delivery | **PASS** |
| Autonomous terrain planning | PASS — unit tests (multiple alternatives/costs) |
| Autonomous physical straight track construction | PASS — required GameTest |
| Bridge/tunnel physical construction | PASS in builder unit tests; **not yet exercised in a real GameTest** |
| Curved/Bezier track construction | NOT VERIFIED — builder rejects diagonal geometry |
| Dedicated-server manual train delivery | NOT VERIFIED — GameTest delivery used |
| Restart during live transit | NOT VERIFIED |
| Player-modified schedule live scenario | NOT VERIFIED |

## Remaining limitations

- Physical builder is straight axis-aligned only; diagonal detours are planned but not built.
- Station positions are command-supplied, not automatically surveyed from terrain.
- The locomotive preset is a single-carriage east-west design.
- NPC crews are persistent administrative/visible identities, not block-carrying pathfinding workers.
- No dedicated-server manual delivery was performed; the required GameTest is the real-world
  delivery evidence.

## Newly verified requirements (partial-3)

| Requirement | Result |
|---|---|
| Real Create 90-degree Bezier curve placement | **PASS** — required RailwayCurveGameTests |
| Curve-to-straight connection through real TrackBlockEntity connections | **PASS** |
| Multi-carriage train assembly (locomotive + freight wagon) | **PASS** — 2 carriages |
| Multi-carriage delivery of physical cargo | **PASS** |
| Physical short bridge deck and supports | **PASS** — required GameTest |
| Short bridge under 100 blocks zero abstract cost | **PASS** |
| Physical tunnel clearance and track through a ridge | **PASS** — required GameTest |
| Create track graph recognition of bridge/tunnel | **PASS** |
| Automatic station site surveying | **NOT IMPLEMENTED** |
| Dedicated-server manual delivery | **NOT VERIFIED** |
| Restart during real transit | **NOT VERIFIED** |
| Live player schedule modification | **NOT VERIFIED** |

## Newly verified requirements (partial-4)

| Requirement | Result |
|---|---|
| Bounded automatic station surveying, persistence, scoring and rejection reasons | **PASS** — `RailwayStationSurveyService` + required GameTest |
| Automatic surveyed station physical build and Create registration | **PASS** — required GameTest |
| Versioned data-driven rolling-stock catalog with bundled JSON source of truth | **PASS** — unit tests |
| Three-carriage data-driven composition (locomotive + boxcar + tanker) physically assembled | **PASS** — required GameTest, 3 carriages |
| Axis/facing preset rotation for north-south track | **PASS** — unit tests |
| Real Create schedule changed outside New Frontiers is detected and preserved | **PASS** — required GameTest |
| Train physically traverses a constructed bridge span and tunnel cross-section | **PASS** — delivery GameTest travels x=0..20 over the x=7..8 bridge and x=17..19 tunnel |
| Dedicated-server manual delivery | **NOT VERIFIED** |
| Restart during real transit | **NOT VERIFIED** — artificial dedicated-server harnesses were not accepted |
| Automatic curved multi-segment route construction | **NOT VERIFIED** — curve primitive only |

Curve evidence:

``text
CURVE TEST: start=true end=true corner=true curveBlocks=0 connected=true
`` 

Create represents the physical curve as a real Bezier connection stored on the endpoint TrackBlockEntity objects; there are no intermediate straight track blocks. The test verifies both endpoint connections.

