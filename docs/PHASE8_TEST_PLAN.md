# Phase 8 — Test Plan and Results

**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10,
Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT APPLICABLE**.

## Unit tests

Command: `gradlew.bat test --console=plain`

**348 tests, 0 failures.**

Attempt 9 added `RailwayRouteTraversalTest` (8 tests): a throat-and-balloon terminal with the station
on the balloon is feasible, visits the station once and turns the train 180°; the same terminal with
the station on the shared stem is rejected because the station is passed twice; a single-junction ring
is rejected with `joint 5 blocked … dot=-1.000`; a 90° kink is rejected; a through route must keep its
heading; a terminal must turn 180°; a reused directed segment is rejected; an empty route is rejected.

Attempt 8 added `RailwayCurveGeometryTest` (9 tests): quarter-circle corner endpoints for the four
validated corners, right-hand mirror, perpendicular exit tangents, rejection of the backwards corner
(the original oval defect), Create's `7/8` joint threshold (90° joint and doubled-back tangent
refused), quarter-circle chord acceptance, straight→curve tangent check, and radius validation.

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

**37 required tests, all passed.**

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
All 37 required tests passed :)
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

- The dedicated-server scenario is a one-way straight route. No P-shaped turnaround or reverse
  schedule was implemented, so return trips are not verified.
- Dedicated-server construction and traversal of an automatically planned curved route remain
  unverified; curved construction itself passes a required GameTest.
- NPC crews are persistent administrative/visible identities, not block-carrying pathfinding workers.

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

## Newly verified requirements (partial-5)

| Requirement | Result |
|---|---|
| Dedicated-server operator-driven end-to-end physical delivery | **PASS** - real world, real stations/track/train, real package, request DELIVERED |
| Exact source/destination inventory deltas | **PASS** - source chest 8 -> 4 stone; destination postbox 4 stone |
| Negative insufficient-cargo shipment | **PASS** - 99 requested against 4 available rejected, no manifest/delivery |
| Restart during real transit | **PASS** - same train UUID, navigation, schedule and cargo after restart; delivered exactly once |
| Automatic curved geometry model and planner | **PASS** - unit tests and planner diagonal geometry test |
| Physical straight-curve-straight construction through cursor | **PASS** - required `RailwayCurveConstructionGameTests`, 37/37 required |
| Dedicated-server curved route construction/traversal | **NOT VERIFIED** |
| P-shaped turnaround / return loop | **NOT IMPLEMENTED / NOT VERIFIED** |

Dedicated delivery evidence (world `phase8_p5_railway7`):

```text
destination postbox: order 772768793, contents [4 minecraft:stone]
cargo 919f22da-... state=DELIVERED loaded=4/4 delivered=4
request d1a23da3-... status=DELIVERED dispatched=4 delivered=4
```

Restart evidence (world `phase8_p5_railway8`):

```text
before stop: train 3c205dd1-... currentStation=null navigationActive=true
after restart: same train, destination de3158e2-..., navigationActive=true
after load: assignment -> DELIVERED, order 2040375561, 4 stone in destination postbox
```

## Final continuation attempt 6 (return loop)

A real ground-level oval with four Create Bezier corners and a real one-way two-carriage train was
built on a dedicated server. Create recognized a 15-node, two-station graph and assembled the train
(`forward=true`, `backward=false`, `doubleEnded=false`), but `startSchedule` returned no forward path
to the north-side destination with either station primary direction. No loop traversal or cargo
delivery is claimed.

Evidence: `phase8_p6_loop_status4.log`, `phase8_p6_loop_server4.log`,
`phase8_p6_loop_server5.log`.

## Final continuation attempt 7 (pathfinding investigation)

The minimal dedicated-server straight-curve-straight route produced a connected seven-node graph on
the same graph UUID for both stations, with both train directions available, but `startSchedule`
still returned no path. Station edge points were invalidated and recreated for both primary
directions; the rejection persisted. The loop scenario also remained unreachable.

Evidence: `phase8_p7_curve_diagnostics.log`, `phase8_p7_curve_server.log`. The exact Create path
rejection condition remains unresolved; no curved or loop traversal is claimed.

A manually edited ground-level P-shaped topology produced a 14-node graph with a degree-3 junction
at `17,16`, both stations on the same graph and a valid assembled train at the source, but
`startSchedule` still returned no path. Evidence: `phase8_p8_manual_loop_state.log`,
`phase8_p8_manual_loop_graph.log`, `phase8_p8_manual_loop_server.log`.

## Final continuation attempt 8 (curved traversal and return loop)

**PASS.** The `no path` failure was traced to two Create conditions: `TrackEdge.canTravelTo` refuses
joints whose quarter-edge chord dot product is not above `7/8`, and `GlobalStation.canApproachFrom`
only accepts a station when the train exits its edge through the primary side.

Observed failing and passing gates:

| Observation | Result |
|---|---|
| Original oval corner `48,16 -> 64,16 -> 56,24` | `dot=-0.980` BLOCKED |
| Corrected oval joints | `0.980` / `1.000`, all accepted |
| `reach` from the train's real leading point to both stations | `true` |
| Dispatch | `IN_TRANSIT`, `navigationActive=true` |
| Train after traversal | `POST_TRANSIT`, near `[43,-59,48]`, rear point on corner arc |
| Cargo manifest | `DELIVERED loaded=4/4 delivered=4` |
| Destination postbox | package addressed `Loop Destination`, 4× stone |

Validated layout: 48 × 32 rounded rectangle, radius 8, four left-hand quarter circles, straights
stopping one radius short of the outer box.

Evidence: `phase8_p8_loop_success_diagnostics.log`, `phase8_p8_loop9_server.log`,
`phase8_p8_loop9_client.log`, `phase8_p8_return_limitation.log`.

Not verified: a separate reverse cargo journey (our station-role model rejects a request originating
at a DESTINATION station), the P-shaped junction turnaround (not retested), S-curves, and junctions.

## Final continuation attempt 9 (P-terminal topology)

The P-shaped terminal was specified and model-verified but not built. A single-junction P is provably impossible: entry needs the stem more than 157 degrees from the loop tangent, exit needs it within 29 degrees. The chosen topology is a throat plus balloon with two junctions and the station on the balloon. RailwayRouteTraversal now enforces the acceptance rules (joint dot above 7/8, no directed-edge reuse, station passed at most once, real 180-degree turnaround).

Status: **NOT IMPLEMENTED** physically, **NOT VERIFIED** on a dedicated server. Unit evidence: phase8_p9_test.log.
