## Attempt 19 (current)

**Settlement currency, live operating tariff, direct B -> C delivery and unloaded-site recovery.** The
settlement economy now carries a persistent whole-credit balance with a bounded, reference-keyed audit
journal (deterministic 10,000-credit default for pre-currency saves; schema stays 10). Dispatch
reserves a tariff of `20 + 1*liveDistance + 2*quantity` before any cargo or schedule change, settles
the delivered quantity on verification, and releases the rest on cancellation or failure. Journal
references make settlement and refund idempotent; the live gate and distance check run before the
reservation.

Dedicated-server evidence (`phase8_p22_network`, train `2e60d06b`): A->B 119 credits (A
10,000->9,881; B 10,000->10,119), **direct B->C 72 credits (B 10,119->10,047; C 10,000->10,072)** with
3/3 stone delivered, and C->A 76 credits (C 10,072->9,996; A 9,881->9,957) with 1/1 egg delivered.
The C->A leg was run while the site chunks were unloaded: the manifest stayed IN_TRANSIT and the tariff
RESERVED through a real stop/restart; after the player returned and chunks reloaded the delivery
completed exactly once. `forceload query` was empty.

P-terminal (`phase8_p23_pterm`, train `a5990e3d`) and S-curve (`phase8_p24_scurve`, train
`7cbc7aa4`) were re-run with the tariff active: 4/4 then 2/2 delivered with one loop visit and the
eastbound departure edge; 6/6 through the S. Unit tests 399, GameTests 37/37, full build PASS.

Remaining limitation: runtime station retargeting is unsupported and not required by any Phase 8
workflow; partial delivery is unit-tested rather than physically exercised.
## Attempt 18 (current)

**Physical S-curve, physical branch network, external-site smelting, A?B?A and a persistent station visit recorder.** Three dedicated-server scenarios now pass end to end, all with a real client present and all cargo verified from the destination postbox.

P-terminal (world `phase8_p19_pterm`, train `b1cd3ba7-04da-493a-a5a1-2a4ab8b256b1`): 4/4 then 2/2 stone delivered; one recorded arrival at `P Terminal Loop` and one departure with the eastbound balloon edge; server stopped 3 s into leg 2 and restarted, journey completed after restart; the live gate refused the reverse dispatch from the exit.

S-curve (world `phase8_p20_scurve`, train `40c4e2b9-1fd9-4333-b8d0-4dd205e8343c`): two opposite arcs with a real 24-block middle straight, all joints ?0.980 and none blocked, 6/6 stone delivered to the westbound destination. The first 8-block middle was rejected as hairpin-like and replaced.

Network (world `phase8_p21_network`, train `c7e05c9f-83f9-4ba9-accf-218d1b0fd613`): three settlements and four stations on one real oval with a chord branch and a dead-end spur. A?B 4/4, B?A 2/2 (A?B?A), A?C 3/3, C?A 5/5 iron ingots produced by a real furnace smelter at the site, A?D 1/1 with a restart in transit. From the dead-end spur the live gate refused both return destinations and left the cargo RESERVED and the train AVAILABLE.

`RailwayStationVisitRecorder` is now server-wired (Create `presentTrain` observed every 10 ticks), persisted as an additive `railwayStationVisits` NBT tag, and restart-tested: visits reloaded on both P-terminal and network restarts. Unit tests 374, GameTests 37/37, full build PASS.

Remaining: dispatch has no monetary charge in the current architecture (reservations only), and runtime station retargeting is still not supported (construction-time orientation only).
## Attempt 17 (current)

**Live-gate acceptance, restart-during-transit and the station visit recorder.** A fresh P-terminal dispatch passed the new live-graph gate (IN_TRANSIT). The server was stopped two seconds into that journey and restarted: train 2a87b27a-1901-4d87-9817-ceb0d404cfef, its assignment, schedule ownership and the 4/4 manifest all persisted, with exactly-once delivery and the train at P Terminal Loop. Shutdown-time movement was not isolated from post-restart movement. RailwayStationVisitRecorder was added with eight unit tests (arrival, departure, dwell, duplicate events, re-entry, release); its persistence is not implemented yet. Unit tests 371, GameTests 37/37, build PASS.

## Attempt 16 (current)

**Live dispatch gate implemented and demonstrated rejecting an invalid live-graph dispatch.** Before installing a schedule, dispatch now verifies with Create that the train's real leading point can reach the destination station's edge through its primary side. On the dedicated server a dispatch from the P-terminal exit station toward the approach station was refused with 	he selected train cannot reach P Terminal Approach through its approach side, with no schedule and no cargo change. Acceptance with the gate in place is not yet re-demonstrated, and restart-during-transit remains NOT VERIFIED. Unit tests 363, GameTests 37/37, build PASS.

## Attempt 15 (current)

**Full P-terminal turnaround physically PASS.** The Z-mirrored terminal with a dedicated outgoing-leg station (P Terminal Exit, primary at the north end) let one real two-wagon forward-only train enter, service the internal station exactly once, continue around the balloon, pass J1 and exit north onto the outgoing stem. Both cargo legs were physically delivered (4/4 stone then 2/2 stone). Train 7e7d13bc-0a15-4f2f-ad5b-bf53ceaefd44. The approach station keeps its assembly-side marker, which is why a separate exit station is used for the northbound arrival. Still open: restart during transit, server-side visit recorder, live dispatch gate, physical S-curves/branches, external sites, A-B-A, multi-settlement.

## Attempt 14 (current)

**Train lifecycle fixed and verified; P-terminal outgoing leg blocked by station approach orientation.** `release` no longer unregisters a train and `discover` now registers unregistered Create trains idempotently; the return dispatch found the train and loaded 2/2 cargo, but Create returned no path because the approach station's primary side is the south end while the return arrives northbound. Runtime `station direction` relocation proved unsafe (stale station), so the fix must be at construction time. Unit tests 363, GameTests 37/37, build PASS.

## Attempt 13 (current)

**P-terminal entry and station service PASS physically; outgoing leg BLOCKED by train lifecycle.** The terminal was mirrored in Z so Create's south-facing assembly points into it. The mirrored terminal built with 19 graph nodes; a real two-wagon train entered through the turnout, traversed the balloon, stopped exactly once at the station inside the P and delivered 4/4 physical cargo (world `phase8_p13_pterm`). The outgoing leg is not verified: after delivery the train stays ASSIGNED, and releasing it unregisters it without discover re-registering it, so the return dispatch finds no train.

# Phase 8 Final Report - Finalization Attempt 11

## A. Status

# **P-TERMINAL ROUTE MODELLED AND GATED; S-CURVE AND JUNCTION MODELS ADDED; PHYSICAL TERMINAL STILL ABSENT; PHASE 8 PARTIALLY COMPLETE**

Attempt 11 turned the P-terminal specification into executable production code and extended the
geometry layer:

- `RailwayPTerminalGeometry` generates the stem ??? balloon ??? throat ??? stem-reversed route, enforces a
  180?? net turn (`balloonSegments ??? 2 mod 4`), and rejects a station that is not on a balloon segment.
  `RailwayRouteTraversal` confirms one station visit, no directed-edge reuse and a real turnaround.
- `RailwaySCurveGeometry` produces a reusable two-arc S-curve whose entry, middle and exit joints are
  tangent-continuous by construction, with a heading-preservation invariant.
- `RailwayJunction` models junction reachability from departure headings: it reproduces the measured
  J1 turnout (stem???branch `1.00`, branch???branch `-1.00` refused) and the approximately 29?? branch
  divergence limit, so "connected" is never treated as "switchable".
- The traversal gate is now enforced in production: `RailwayLoopScenarioService.validateLoopTraversal`
  validates the oval's directed route before any block is placed.
- The topology document was corrected: the impossibility proof applies to a *tangent* single-junction
  loop. The measured shallow-Y turnout (`0.980` stem???branch) makes a one-turnout-plus-balloon
  realisation valid, and that variant is documented.

The physical terminal is still not built, so no Phase 8 traversal claim is made.

Attempt 10 outcome, retained:

# **J1 TURNOUT PROVEN; P-TERMINAL STILL INCOMPLETE; PHASE 8 PARTIALLY COMPLETE**

Attempt 10 resolved the principal construction uncertainty of the P-terminal. A dedicated-server
experiment proved that a single Create 6.0.10 track block can own **two Bezier connections**:

```text
turnout base=16,-60,96  eastPlaced=true  westPlaced=true  j1BezierConnections=2
stem -> east branch  dot=0.980 ok
stem -> west branch  dot=0.980 ok
branch -> other branch  dot=-0.922 BLOCKED
```

Both curves survive placement, both appear as distinct directed edges in the Create graph, a train
arriving on the stem can take either branch, and switching between branches at the junction is
correctly refused. The turnout geometry is therefore available for the throat-and-balloon terminal.

The full terminal (chord, balloon, station on the balloon, traversal gate against the physical route,
and a real train traversal) was **not** built. Stages 2???4 of this campaign remain open.

Attempt 9 outcome, retained:

# **CURVED TRAVERSAL PASSES; P-TERMINAL SPECIFIED BUT NOT BUILT; PHASE 8 STILL PARTIALLY COMPLETE**

Attempt 9 audited the whole remaining Phase 8 scope and worked the P-shaped terminal problem from
the topology up. Two concrete results:

1. **The single-junction P is provably impossible in Create.** With the loop tangent-continuous at
   the junction, entry requires the stem to be more than 157?? from the loop tangent while exit
   requires it to be within 29??. No geometry satisfies both, which is why every one-junction loop
   produced `no path`.
2. **The correct topology is a throat plus balloon** (`docs/PHASE8_P_TERMINAL_TOPOLOGY.md`): two
   junctions, a short throat, a 180?? balloon, and the station on the balloon only. The train enters
   on one stem edge, turns through the balloon passing `S` once, returns along the throat chord and
   leaves on the reverse stem edge ??? forward-facing throughout, with no directed edge reused.

That topology is now encoded as an executable acceptance gate, `RailwayRouteTraversal`, which
rejects sharp joints, reused directed edges, a station passed twice, and a "terminal" that does not
actually turn the train through 180??. It is unit-tested against the throat-and-balloon fixture, the
invalid station-on-stem fixture, and the impossible one-junction ring.

The physical P-terminal has **not** been built: the remaining problem is constructing the `J1`
turnout as two shallow Beziers from one junction block. Phase 8 therefore stays open.

Attempt 8 outcome, retained:

# **CURVED TRAVERSAL NOW PASSES; PHASE 8 STILL PARTIALLY COMPLETE**

Attempt 8 found and fixed the actual cause of `Create startSchedule: no path`. It was not a
pathfinding mystery but two concrete conditions in Create's own code:

1. **Joint gate** ??? `TrackEdge.canTravelTo` accepts the transition between consecutive edges only
   when the dot product of Create's quarter-edge chord directions exceeds `7/8` (about 29??). The
   original oval's corners were placed one corner radius too far out, so the arc's tangent at the
   joint pointed back down the straight. The measured joint was `-0.980` and the edge was refused
   even though the graph was fully connected.
2. **Station approach gate** ??? a station is accepted as a destination only when the train leaves the
   station's edge through `edgeLocation.getSecond()`, which is the end opposite the station marker's
   target direction. Re-targeting a placed station was also a silent no-op because Create's
   `createEdgePoint` returns the already registered point.

The oval was rebuilt as a 48 ?? 32 rounded rectangle with four true radius-8 quarter circles, and the
destination marker was oriented against the arrival direction. On the dedicated server a real one-way
Create train then started navigation, physically traversed the loop, stopped at the destination, and
delivered a real package (`4/4` stone verified in the destination postbox).

Previously verified and unchanged: dedicated-server operator-driven delivery, restart during real
transit with exactly-once delivery, insufficient-cargo rejection, required curved construction
GameTest.

Still not verified: a separate reverse cargo journey, S-curves, a P-shaped junction turnaround, and
junction branching. `phase-8-final` was not created.

Previous attempt (7) findings, retained for history:

Attempt 7 investigated the Create 6.0.10 `no path` failure in detail. A minimal dedicated-server
straight-curve-straight route and a four-curve return loop were both examined.

Findings:

- The track graph is physically connected. The minimal L route produced seven nodes with correct
  adjacency: `16->32->40->32,24->32,32->32,33`; each curve endpoint had the expected graph degree and
  the target station resolved to the same graph UUID as the source.
- Both stations were reported `VALID` and on the same live graph.
- Both train directions were available: `forward=true`, `backward=true`, `doubleEnded=true` for the
  two-way train.
- `startSchedule` still returned no path after re-creating the station edge point, and after testing
  both station primary directions.
- No train moved and no cargo was delivered on the curved or loop scenarios.

The exact Create rejection condition was **not resolved**. A user-edited ground-level P-shaped
topology was also inspected: it produced a 14-node graph with a degree-3 junction at `17,16`, both
stations on the same graph and a train waiting at the source, but `startSchedule` still returned no
path. No curved or loop traversal is claimed. The remaining blocker is recorded as
**BLOCKED / NOT VERIFIED**.

Already verified from partial-5 and unchanged:

- dedicated-server operator-driven delivery: **PASS**;
- restart during real transit with exactly-once delivery: **PASS**;
- insufficient-cargo rejection: **PASS**;
- required curved construction GameTest: **PASS**.

`phase-8-final` was not created.

Verified in this increment:

- **Dedicated-server end-to-end physical delivery** using a real world, real Create stations/track/
  train, real package cargo, the real logistics request/staging/dispatch workflow, and verified
  destination package contents.
- **Restart during real transit**: the same real Create train was rediscovered after a clean server
  stop/restart, its persisted navigation and schedule were preserved, its cargo was still physically
  accounted for, and the shipment completed exactly once after the world was loaded again.
- **Automatic curved multi-segment construction model**: ordered straight/curve/bridge/tunnel/approach
  geometry, automatic axis-aligned detour candidates, construction-cursor integration, real Bezier
  placement and endpoint verification, persistence and recovery.
- A required GameTest constructs a real straight???Bezier???straight route and verifies both endpoint
  connections and the Create graph.
- A required GameTest verifies automatic station surveying, the three-carriage catalog composition and
  external schedule preservation (from the previous increment).

Remaining central gap:

- Dedicated-server construction and **train traversal of an automatically planned curved route** has
  not been executed. The curve primitive, geometry model and physical GameTest pass, but this specific
  real-server integration remains **NOT VERIFIED**.
- A P-shaped/return-loop turnaround was not implemented or verified; the dedicated-server scenario is
  one-way and never installs a reverse schedule.

`phase-8-final` is therefore **not created**.

## B. Repository and preservation

| Item | Value |
|---|---|
| Starting HEAD | `437440b23fbdbd0cf02229c763c97ec114201774` |
| Branch | `main` |
| Final HEAD | recorded in the final response after commit |
| Working tree | clean after commit |
| New tag | `phase-8-partial-5` (annotated) |
| Existing tags | `phase-8-partial`, `phase-8-partial-2`, `phase-8-partial-3`, `phase-8-partial-4` untouched |

## C. Dedicated-server physical delivery ??? PASS

World: superflat `phase8_p5_railway7`, dedicated server, real client connected (creative/peaceful).

Workflow executed with the real commands, not a GameTest:

1. `railway scenario prepare` built a ground-level line with real `create:track`, two real Create
   stations and package postboxes, a real two-carriage catalog train and a source chest with 8 stone.
2. `logistics create` created request `d1a23da3-e676-4f36-9dbc-4f4c985e9e32` for 4 stone.
3. `railway cargo stage` extracted 4 real stone from the chest and inserted a real Create package into
   the source postbox.
4. `railway dispatch create` assessed the real stations/graph/trade/ports/train, loaded the package,
   transitioned the request to transit and installed/started the real schedule.
5. `railway dispatch poll` observed real train movement and arrival.
6. The real destination postbox contained package order `772768793` with 4 `minecraft:stone`.

Evidence:

```text
source chest after delivery: 4 stone (8 - 4)
destination postbox: package order 772768793, contents [4 minecraft:stone]
cargo 919f22da-... state=DELIVERED loaded=4/4 delivered=4
request d1a23da3-... status=DELIVERED reserved=0 dispatched=4 delivered=4
```

Files: `docs/evidence/phase8_p5_delivery_clean.log`,
`phase8_p5_dedicated_server_16.log`, `phase8_p5_client_16.log`.

Negative case: a 99-stone request against the same 4-stone source chest was rejected with
`source container has 4 matching item(s), requested 99`; no manifest and no delivery record were
created. File: `phase8_p5_negative_insufficient_cargo.log`.

## D. Restart during real transit ??? PASS

World: `phase8_p5_railway8`, same dedicated-server procedure, train `3c205dd1-41d5-42da-8d5c-ef3955677f7f`.

Before stop (navigation active, train had left the station):

```text
train 3c205dd1-... status=ASSIGNED scheduleOwned=true
currentStation=null navigationActive=true destination=de3158e2-...
installedSchedule destination="Scenario Destination"
dispatch 7783f0d2-... status=IN_TRANSIT
manifest 9d945929-... state=IN_TRANSIT loaded=4/4 delivered=0
```

The server was stopped cleanly. After restart, before any client joined:

```text
same train 3c205dd1-... status=ASSIGNED scheduleOwned=true
currentStation=null navigationActive=true destination=de3158e2-...
dispatch IN_TRANSIT
manifest IN_TRANSIT loaded=4/4 delivered=0
```

A real client then joined and the destination port was loaded. The same shipment completed:

```text
assignment 7783f0d2-... -> DELIVERED: physical destination package verified
manifest 9d945929-... state=DELIVERED loaded=4/4 delivered=4
request effd9eaa-... status=DELIVERED dispatched=4 delivered=4
source chest: 4 stone remaining
destination postbox: order 2040375561, contents [4 minecraft:stone]
```

No train/cargo teleport, no offline progress, no duplicate package, and no reinstall of a stale
schedule. Files: `phase8_p5_transit_phase1_world8.log`,
`phase8_p5_after_restart4_before_client.log`, `phase8_p5_after_restart4_delivery.log`.

## E. Curved multi-segment route geometry

Implemented:

- `RailwayGeometryKind`: station approach, straight, curve, bridge, tunnel.
- `RailwayGeometrySegment`: ordered path range, endpoints, back-looking endpoint directions and
  message.
- `RailwayRouteGeometry`: validated contiguous segment list with NBT persistence.
- `RailwayGeometryPlanner`: deterministic corner decomposition, minimum tangent validation, ordered
  straight/curve segments and terrain classification.
- Construction projects persist geometry additively (no schema bump).
- The route planner now adds axis-aligned detours and rejects paths that cannot produce a valid
  straight/curve geometry.
- Construction places straights and curve endpoints, calls the verified Create Bezier primitive,
  persists the pending operation, advances the cursor only after verification, and validates every
  curve connection and straight/engineering segment through the real Create graph.
- Recovery retries or reconciles pending straight/curve placement without duplicating track.

Tests:

- `RailwayGeometryTest` ??? decomposition, tangents, endpoint looks, NBT round-trip, U-shaped multiple
  curves, bridge/tunnel/approach classification, invalid geometry.
- `RailwayPlannerTest` ??? a diagonal route selects axis-aligned curve-compatible geometry.
- Required GameTest `curvedGeometryConstructsAndVerifiesRealBezier` builds a real straight???curve???
  straight route through the production construction cursor and verifies Create's endpoint connection
  maps.

Evidence: `phase8_curve_construction_test.log`:

```text
CURVE BUILD TEST: status=COMPLETED curves=1 connected=true cursor=41 total=41
All 37 required tests passed :)
```

## F. Dedicated-server curved traversal and return loop

**PASS.** Attempt 8 rebuilt the return loop as a rounded rectangle; a genuine one-way Create train
started navigation, traversed the loop, stopped at the destination and delivered real cargo.

### F.1 Root cause (verified against Create source and runtime)

`Navigation.search` expands only through edges accepted by `TrackEdge.canTravelTo`, which compares
quarter-edge chord directions with a `> 7/8` threshold. The original corner arcs were placed from the
outer box corner back toward the tangent point, so the arc's start tangent opposed travel:

```text
48,16 -> 64,16 -> 56,24   dot = -0.980   BLOCKED     (original oval)
48,16 -> 64,16 -> 65,16   dot =  1.000   ok          (dead-end stub)
```

The graph was connected, both stations shared one graph UUID, and the train was available ??? all of
which are insufficient. Secondary blocker: a station is only approachable when the train exits its
edge through the primary side, which is the end opposite the marker's target direction. Re-targeting
a placed station was a no-op because `createEdgePoint` returns the existing edge point; the fix
relocates the existing point (`removePoint`, `setLocation`, `addPoint`) so name and package ports
survive.

### F.2 Validated layout

48 ?? 32 rounded rectangle, corner radius 8, four left-hand quarter circles; straights stop one radius
short of the outer box.

| Element | Coordinates (base-relative) |
|---|---|
| South straight | z = 0, x = 16 ??? 40 |
| Corner 1 | (40,0) ??? (48,8), +x ??? +z |
| East straight | x = 48, z = 8 ??? 24 |
| Corner 2 | (48,24) ??? (40,32), +z ??? -x |
| North straight | z = 32, x = 16 ??? 40 |
| Corner 3 | (16,32) ??? (8,24), -x ??? -z |
| West straight | x = 8, z = 8 ??? 24 |
| Corner 4 | (8,8) ??? (16,0), -z ??? +x |

### F.3 Runtime evidence

```text
Loop Source        edge=48,16 -> 32,16   primary=32,16
Loop Destination   edge=32,48 -> 48,48   primary=48,48
joints: every transition 0.980 (quarter circle) or 1.000 (straight); no BLOCKED joint
reach: front 32,48>48,48: Loop Source=true | Loop Destination=true
```

```text
dispatch status=IN_TRANSIT, navigationActive=true, destination=<Loop Destination>
train after traversal: near [43, -59, 48], scheduleState=POST_TRANSIT
train rear point on the north-west corner arc: 24,41 > 32,48 pos=9.31
cargo manifest b782a8c2: DELIVERED loaded=4/4 delivered=4
destination postbox 44,-60,50: cardboard package, address "Loop Destination", contents 4x stone
```

The rear carriage point resting on the corner arc is independent physical evidence that the train
actually travelled through a curve rather than across a shortcut.

Evidence: `phase8_p8_loop_success_diagnostics.log`, `phase8_p8_loop9_server.log`,
`phase8_p8_return_limitation.log`, plus the original failing diagnostics
`phase8_p8_loop6_approach_flip2.log` (`-0.980` joint) and `phase8_p8_loop6_approach.log`.

### F.4 Limitations kept

- A separate **reverse cargo journey** is not verified: a request from the destination waypoint back
  to the source is rejected by our own station-role model (`source station is not registered`), not by
  Create. The reverse *path* is accepted by Create (`Loop Source=true` from the train's leading point
  at the destination), but no reverse run was physically executed.
- The earlier manually edited P-shaped topology (`phase8_p8_manual_loop_*`) still shows `no path`; it
  was not retested with the corrected corner geometry and station orientation.

### F.5 Attempt 7 history (superseded)

Attempt 7 built a minimal ground-level straight-curve-straight route and a four-curve oval. Both
reported `no path`. The L route's graph was connected:

```text
16,16=1(32,16)  32,16=2(16,16 40,16)  40,16=3(32,16 41,16 32,24)
32,24=2(40,16 32,32)  32,32=2(32,24 32,33)  32,33=1(32,32)
```

The L route's failure is now attributed to the station approach gate (its destination's primary side
pointed away from travel and the re-target was a no-op), while the oval's failure was the hairpin
joint above. No traversal was claimed at that time.

## G. Persistence and recovery

- Schema remains **10**; the geometry is an additive field on the construction project tag and old
  records load with empty geometry.
- Restart recovery reads the persisted geometry, pending index/operation and segment cursor.
- Delivery verification requires the destination package-port block entity to be **loaded**; an
  unloaded destination port is unavailable, not empty. Create's `GlobalPackagePort` offline buffer is
  explicitly restored into a loaded postbox before verification.
- Destination mail transfer is invoked explicitly on arrival before unloading/verification.
- Logistics timestamps are clamped to the persisted creation tick; command and railway poll timestamps
  now use world game time so restart does not create backwards ticks.
- A failed/cargo-recovery state never becomes a delivered record.

## H. Completion matrix

| Requirement | Result |
|---|---|
| Real Create track/station/train/package delivery | **PASS** |
| Dedicated-server end-to-end delivery (operator-driven) | **PASS** |
| Exact source/destination inventory delta | **PASS** ??? 4 stone extracted, 4 delivered |
| Negative shipment (insufficient cargo) | **PASS** ??? rejected, no manifest/delivery |
| Restart during real transit | **PASS** ??? same train, cargo, schedule and exactly-once delivery |
| Station surveying | **PASS** |
| Data-driven rolling-stock catalog / 3 carriages | **PASS** |
| External schedule preservation | **PASS** |
| Bridge/tunnel physical construction/traversal | **PASS** |
| Curved geometry model/planner/construction cursor | **PASS** ??? unit + required GameTest |
| Dedicated-server curved route construction/traversal | **PASS** ??? 4 quarter-circle corners traversed by a real train |
| Return-loop traversal (12-node ring) | **PASS** ??? navigation started, train moved, cargo delivered |
| Curved-route cargo delivery | **PASS** ??? 4/4 stone verified in the destination postbox |
| Separate reverse cargo journey | **NOT VERIFIED** ??? blocked by our station-role model, not by Create |
| P-shaped turnaround (junction) | **NOT VERIFIED** ??? earlier layout not retested |
| S-curve / junction branching | **NOT IMPLEMENTED** |
| Curated curve-geometry validation | **PASS** ??? `RailwayCurveGeometry` + 9 unit tests |

## I. Testing

| Category | Result |
|---|---|
| Unit tests | **360, 0 failures** |
| Required GameTests | **37/37 passed** |
| Full build | **PASS** |
| Dedicated-server startup | **PASS** |
| Client load/join | **PASS** |
| Clean clone | recorded in final response |

## J. Remaining limitations

- A separate reverse cargo journey is not verified; our station-role model rejects a request that
  starts at a DESTINATION station. Create's pathfinder does accept the reverse path.
- No verified P-shaped turnaround or junction branching; the earlier manual P layout was not retested
  with the corrected corner geometry and station orientation.
- Only corner radius 8 was validated. No minimum radius is asserted.
- S-curves, short intervening straights and elevated curves are not tested.
- Create reflection remains version-pinned to 6.0.10.
- NPC crews remain administrative/visible identities, not visible pathfinding block carriers.

## K. Release

- `phase-8-partial-11` is the new preservation tag.
- Bundle path: `E:\New Frontiers Backups\phase8\newfrontiers-phase8-partial11.bundle`.
- Commit, tag object, bundle size/SHA-256 and clean-clone verification are recorded in the final
  response.

## Next step

Phase 8 remains open: dedicated-server curved route construction and real train traversal, plus a
turnaround loop if return trips are required. **Phase 9 must not begin.**









