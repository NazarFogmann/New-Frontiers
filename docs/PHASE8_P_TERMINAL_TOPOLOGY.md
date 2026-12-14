# Phase 8 — P-Shaped Terminal Topology Specification

Status of this document: **topology decided and model-verified; physical construction not yet implemented.**
Every rule below is derived from Create 6.0.10 source plus the dedicated-server evidence recorded in
`docs/research/PHASE_8_CREATE_6_0_10_PATHFINDING_ANALYSIS.md`.

## 1. Required operational semantics

| # | Requirement |
|---|---|
| 1 | The train approaches along the incoming route (`IN`) and never reverses. |
| 2 | It enters the terminal and services the single station `S` exactly once. |
| 3 | It continues forward beyond `S` into the turnaround. |
| 4 | It follows a smooth P-shaped path and exits on the return route (`OUT`) facing the same way it is moving. |
| 5 | It never passes `S` a second time — not even without stopping. |
| 6 | No schedule reversal, control reversal, reassembly, teleport, or logical direction flip is permitted. |

Requirement 5 is the hard one: it forbids `S` from sitting on any track that the turnaround reuses.

## 2. Why a *tangent* single-junction P is impossible

> **Scope correction (attempt 11).** This proof applies to a loop that is **tangent-continuous** at
> the junction, whose two loop arms therefore leave in opposite directions. A **shallow Y** whose
> arms leave in the *same* direction (measured at `0.980` on the J1 turnout) is a valid
> single-junction realization: the train enters on one arm and returns on the other, arriving at the
> junction heading back toward the stem. §3.4 records that variant.

A "P" that hangs a closed loop off one junction and puts `S` on the loop is the natural first idea. It
cannot work in Create **when the loop leaves the junction tangentially**. Let the loop be
tangent-continuous at the junction `J`; its two outgoing edges therefore leave `J` in **opposite**
directions, `t` and `t+180°`. Let the stem leave `J` at `m`.

`Navigation.search` accepts a transition only when the dot product of the incoming travel direction
and the next edge's departure direction exceeds `7/8` (≈29°).

- **Entry** (train arrives from the stem, travel direction `m+180°`, next edge along `t`):
  `cos(angle(m, t) + 180°) > 7/8` ⟹ `cos(angle(m, t)) < −7/8`.
- **Exit** (train arrives along the loop at `t+180°`, so travel direction `t`; next edge is the stem
  at `m`): `cos(angle(t, m)) > 7/8`.

Both cannot hold. A single junction requires the stem to be both more than 157° away from the loop
tangent (to enter) and less than 29° away (to leave). This is the algebraic form of "the train would
have to reverse".

The previously measured oval evidence matches: a loop attached at one junction reports a blocked
joint of about `−0.98`, and Create returns `no path`.

## 3. Chosen topology — throat plus balloon

The terminal therefore has **two junctions**, `J1` (throat entry) and `J2` (balloon rejoin), and a
short **throat** between them. The balloon is traversed once; the throat carries the train in on one
edge and out on the other; the station sits on the balloon.

```text
                          P3
                    ┌─────●─────┐            balloon = P1..P5
                 P2 ●           ● P4         (one smooth 180°-plus arc)
                    │           │
                    ●───────────●
          J2 ───────┘           └─────── J1 ──────── OUT
           ▲  throat (chord)     balloon entry          ▲
           │                                             │
           └──────────── IN (stem, shared) ──────────────┘

  S = station, located on the balloon between J2 and P1 (drawn as P2 above)
```

- `IN`: single-track stem arriving from the south, heading north.
- `J1`: three-way junction — stem, balloon entry, throat chord.
- Throat: the short chord `J1 ↔ J2`; it is the track used to *leave*.
- Balloon: `J1 → P1 → P2(S) → P3 → P4 → P5 → J2`, a smooth arc that turns the train through 180°.
- `OUT`: the same stem, traversed in the opposite direction.

### 3.1 Traversal

```text
IN ─► J1 ─► balloon arc (passes S once) ─► J2 ─► throat chord ─► J1 ─► OUT
```

| Joint | Incoming travel | Next edge departure | Dot | Verdict |
|---|---|---|---|---|
| IN → balloon at `J1` | north | north (balloon entry tangent) | 1.00 | accepted |
| balloon internal joints | tangent | tangent | ≈1.00 | accepted |
| balloon → chord at `J2` | south | south | 1.00 | accepted |
| chord → OUT at `J1` | south | south | 1.00 | accepted |

The train enters heading north and leaves heading south, having physically turned through the
balloon. It is forward-facing throughout: the 180° change of direction is produced by the track,
not by a control change.

### 3.2 Why `S` is visited exactly once

`S` is on the balloon. The balloon is traversed once and is never re-entered: after `J2` the train
takes the chord, and at `J1` the balloon entry is a 180° turn away from the outbound direction, so
`canTravelTo` rejects it. `S` therefore appears exactly once in the traversed edge sequence, and the
stem (which is traversed twice, in opposite directions) carries no station.

Conversely, putting `S` on the stem is **invalid**: the stem is traversed in both directions, so the
train would pass `S` twice. This is enforced, not merely documented — see §5.

### 3.3 Directed-edge accounting

`Navigation.search` never reuses a directed edge. The traversal uses:

1. `IN` stem edge (northbound),
2. each balloon edge once,
3. the throat chord (southbound),
4. the `OUT` stem edge — the *reverse* directed object of (1), which is a distinct edge.

No directed edge is reused, so the search can complete the terminal in one pass.

## 3.4 Shallow-Y realisation (buildable variant)

The measured J1 turnout is a shallow Y: the stem and both branches leave the junction node in the
same direction (`stem -> branch 0.980`, `branch -> other branch -0.922`). That makes a simpler
terminal possible:

```text
              balloon (E -> ... -> W, 180 degrees)
          E ●───────────────────────────────● W
             \                             /
              \  east arm       west arm  /
               \                       /
            J1 ●─────── stem ────────● IN / OUT
```

- `IN`: stem, arriving north.
- `J1`: the proven three-way turnout.
- east arm: `J1 -> E`, departing north, arriving east.
- balloon: `E -> ... -> W`, arriving at `W` heading east.
- west arm: `W -> J1`, departing `W` heading east, arriving `J1` heading south.
- `OUT`: the same stem, southbound.

Joints: `stem -> east arm 0.980`, balloon joints `~1.00`, `balloon -> west arm 1.00`,
`west arm -> stem 0.980`. The train enters north, turns through the balloon, leaves south, and passes
the station once. `W` is a degree-2 node, not a second junction, so the topology is "one turnout plus
a balloon" rather than "two junctions plus a chord".

`RailwayPTerminalGeometry` models this generically: `stem.in`, `balloon.1..n`, `chord` (the return
throat arm), `stem.out`. The `chord` segment is the return arm whenever the realisation has no
separate J2.

## 4. Geometry constraints for construction

| Constraint | Value | Source |
|---|---|---|
| Joint threshold | `dot > 7/8` | `TrackEdge.canTravelTo` |
| Corner shape | quarter circle, end = `start + r·perp + r·t` | validated 48×32 oval, radius 8 |
| Balloon total turn | 180° | turnaround requirement |
| Station edge orientation | primary side = the end opposite the marker direction | `GlobalStation.canApproachFrom` |
| Station placement | on the balloon only | requirement 5 |
| Validated corner radius | 8 | dedicated-server evidence |
| Minimum radius | **not established** | do not hardcode |

The throat split angle at `J1` must keep both the balloon entry and the chord within 29° of the
incoming direction. Because both leave northbound, the physical realization is a shallow turnout:
two Beziers sharing the junction block and diverging, which is the remaining construction problem —
see `docs/PHASE8_REQUIREMENT_MATRIX.md`, row "Physical P-terminal".

## 5. Executable acceptance rules

`RailwayRouteTraversal` implements the acceptance test for any planned terminal route:

1. every joint satisfies `dot > 7/8`;
2. no directed segment is reused;
3. a station identifier appears on at most one traversed segment;
4. the arrival heading at the end of the terminal is the opposite of the departure heading at the
   start (a real 180° turnaround);
5. the route is a single forward sequence — there is no point at which a segment is traversed against
   its own departure/arrival tangents.

`RailwayRouteTraversalTest` proves the model on three fixtures:

| Fixture | Expected |
|---|---|
| Throat-and-balloon, station on the balloon | feasible, 1 station visit, turnaround |
| Same terminal, station on the stem | rejected — station traversed twice |
| Single-junction ring (the impossible P) | rejected — blocked joint |

## 6. What remains

The physical realization of the `J1` turnout (two Beziers diverging from one junction block within the
29° limit) has not been constructed or traversed on a dedicated server. Until it is, the P-terminal is
**model-verified, not physically verified**, and Phase 8 stays partial.

## 7. Attempt 12: physical construction result

The terminal was built on a dedicated server (world `phase8_p12_pterm3`, base `16,-60,96`).

Verified physically:

- stem `z=-32..0` into J1;
- J1 shallow-Y turnout: east arm to `(8,8)`, west arm to `(-8,8)`, both placed;
- balloon: straights `(8,8)-(16,8)`, `(24,16)-(24,24)`, `(-16,32)-(16,32)`,
  `(-24,16)-(24,24)`, `(-16,8)-(-8,8)` and corners
  `(16,8)->(24,16)`, `(24,24)->(16,32)`, `(-16,32)->(-24,24)`, `(-24,16)->(-16,8)`;
- Create graph: 17 nodes, one component, 2 stations;
- all measured joints `0.980` (quarter circle) or `1.000` (straight);
- cross-branch transitions `-0.922` correctly refused;
- a real 2-wagon one-way Create train assembled on the terminal (`13e42fac-7506-4f2b-bab2-a028e219efba`);
- live station edge relocation verified (Loop station edge changed from `16,128 -> 32,128` to
  `32,128 -> 16,128`).

**Blocker (traversal not achieved):** the assembled train's leading point faces **south**, away from
the terminal, because Create assembles opposite the station marker's target direction. Flipping the
approach station's marker makes Create refuse assembly entirely (`Create did not assemble train
preset`). The two-leg service (approach -> loop -> approach) therefore cannot start until the
geometry is mirrored so the assembly direction points into the terminal.

**Next experiment:** mirror the terminal in z (J1 at the south end, balloon south of the stem) and
place the approach station north of J1, keeping the marker that assembles successfully. No other
change is required; all measured joint values carry over by symmetry.

Evidence: `phase8_p12_pterm3_server.log`, `phase8_p12_pterm3_approach.log`,
`phase8_p12_pterm4_server.log`.

## 8. Attempt 13: Z-mirrored terminal and the first physical traversal

Mirror transformation: every layout coordinate is the attempt-12 layout reflected through `z = 0`
at J1 (`z -> -z`, x unchanged, every direction's z component negated). The stem now runs north of
J1 to the approach station at `z = +16` and the balloon extends south (`z` down to `-32`).

Why this works: Create assembles a train opposite the station marker's target direction. With the
marker that Create accepts for assembly, the train faces south, so the terminal must be south of the
assembly point.

Physical result (world `phase8_p13_pterm`, base `16,-60,96`):

`	ext
P-TERMINAL BUILD: mirrored=true east=true west=true c2=true c4=true c6=true c8=true j1Connections=2
Create graph: 19 nodes, 2 stations
Train: d8636aec-9c10-41e9-93c3-9a58385e01d9, 2 wagons, forward-only
`

Traversal leg 1 (approach -> loop station), real server movement:

`	ext
dispatch: Created railway assignment status=IN_TRANSIT
t=6s   near [-8,-59,77]   (inside the balloon, west side)
t=12s  near [15,-59,64]   Waiting at: P Terminal Loop
cargo:  DELIVERED loaded=4/4 delivered=4   (4x stone)
`

The station inside the P was serviced exactly once, the train stopped there without re-entering, and
the staged cargo was physically delivered. No teleportation, no reverse, no reassembly.

Not verified: the outgoing leg. After delivery the train remains `ASSIGNED`; `railway train
release` unregisters it and `railway train discover` reports it but does not re-register it, so the
return dispatch cannot select a train. The lifecycle fix (allow an idle train that finished an
assignment to be reassigned, and make discover re-register) is the next step.

Station visit count in this campaign: **1** arrival at `P Terminal Loop` (observed stop), 0 re-entries.

## 9. Attempt 14: train lifecycle fixed; outgoing leg blocked by station approach

Train lifecycle defect (root cause): `RailwayTrainService.release` ended with
`data.removeRailwayTrain(trainId)`, deleting the New Frontiers registration, and the
`railway train discover` command only printed Create trains without registering them. A released
train was therefore permanently unusable.

Fix (verified on the dedicated server):

- `release` now keeps the registration, clears schedule ownership and restores the original
  schedule, and sets the status to AVAILABLE (or UNAVAILABLE when there is no conductor). It removes
  the registration only when the real Create train no longer exists.
- `RailwayTrainService.discoverAndRegister` registers every Create train that is not yet known,
  idempotently, keyed by the stable Create UUID. The discover command reports
  `registered / already / failed`.

Evidence (world `phase8_p13_pterm`):

`	ext
train discover: Discovered Create trains (3): registered=3 already=0 failed=0
P Terminal Train [d8636aec...] AVAILABLE scheduleOwned=false
dispatch 391ca5e8 (Loop -> Approach): loaded 2/2 cargo, then "Create could not start the installed
schedule; the train may lack a valid path"
`

So the lifecycle fix works: the return dispatch now finds the train and loads its cargo. The
remaining failure is station approach orientation, not registration.

Diagnosed geometry (`newfrontiers railway scenario approach 16 -60 96`):

`	ext
P Terminal Approach  edge=16,128 -> 16,112   primary=16,112  (south end)
P Terminal Loop      edge=16,64  -> 32,64    primary=32,64   (east end)
`

The return journey arrives at the approach station travelling north (from J1 up the stem), so it
would exit the station edge at `16,128`, but the station's primary side is `16,112`. Create
therefore refuses the destination. The earlier leg-1 success is consistent: the loop station's
primary is the east end, which is exactly where an eastbound train exits.

Attempting to correct this at runtime with `railway station direction` proved unsafe: repeated
relocations left the station snapshot stale (`a real Create station is missing or stale`) and the
edge point no longer matched the registered station. The correction must be made at construction
time.

Next step: build the approach station with the marker that puts its primary at the north end (the
mirror of the value that works for the loop station), then dispatch the return leg without any
runtime relocation.

## 10. Attempt 15: complete P-terminal turnaround verified

Station primary sides at construction (world `phase8_p14_pterm2`, base `16,-60,96`):

`	ext
P Terminal Approach  edge=16,128 -> 16,112   primary=16,112  (assembles the south-facing train)
P Terminal Loop      edge=16,64  -> 32,64    primary=32,64   (eastbound arrival)
P Terminal Exit      edge=16,112 -> 16,128   primary=16,128  (northbound arrival)
`

The approach station must keep the marker that Create accepts for assembly, which puts its primary at
the south end. A northbound return therefore cannot use it as a destination; a small adjustment sets
the station's marker before assembly and Create refuses the train. The working solution is a
dedicated outgoing-leg station (`P Terminal Exit`) placed north of the approach station on the same
stem segment, built with the marker that puts its primary at the north end. The train stops there
after coming back up the stem, which is the outgoing leg.

Physical evidence, one continuous train (`7e7d13bc-0a15-4f2f-ad5b-bf53ceaefd44`, 2 wagons,
forward-only):

`	ext
Leg 1 approach -> loop : IN_TRANSIT, moved through J1 and the west balloon
                          t=12s  Waiting at: P Terminal Loop   (internal station, visit 1)
                          cargo  4/4 stone DELIVERED
release + reassign     : train released, registration kept, AVAILABLE
Leg 2 loop -> exit     : IN_TRANSIT
                          t=6s   near [29,-59,88]  (east balloon, continuing forward)
                          t=12s  Waiting at: P Terminal Exit  (north of J1, outgoing stem)
                          cargo  2/2 stone DELIVERED
`

So the train entered the terminal, serviced the internal station exactly once, continued around the
remaining balloon and the east arm, passed J1 and exited north onto the outgoing stem � a real
forward-only 180-degree turnaround with no reversal, no teleport and no second visit to the internal
station.

Not done: restart during transit, a server-side visit recorder, and the live dispatch gate.

## 11. Attempt 16: live dispatch gate

RailwayDispatchService.create now asks Create, before installing any schedule, whether the selected
train's real leading point can reach the destination station's edge in the direction that ends at the
station's primary side (CreateRailwayAdapter.canApproachStation). The check uses the same
canTravelTo expansion as Navigation.search, fails closed when the train, graph or station is
unavailable, and runs before unMailTransfer, cargo state changes or schedule installation.

Dedicated-server rejection evidence (world `phase8_p14_pterm2`, train
`7e7d13bc-0a15-4f2f-ad5b-bf53ceaefd44` at `P Terminal Exit`):

`	ext
newfrontiers railway dispatch create 5c76cb53 (Exit -> Approach)
live Create graph: the selected train cannot reach P Terminal Approach through its approach side;
dispatch refused
`

That is correct behaviour: the train faces north on the outgoing stem and the approach station's
primary side is its south end, so the destination is genuinely unreachable without reversing. No
schedule was installed and no cargo state changed.

Not yet demonstrated with the gate in place: an accepted dispatch on a dedicated server. The two
verified P-terminal legs were dispatched before this gate existed; the gate's reachability
computation is the same one the `scenario approach` diagnostic has been exercising successfully.

## 12. Attempt 17: accepted gate dispatch, restart during transit, visit recorder

**Accepted dispatch with the live gate active.** Fresh mirrored terminal (world `phase8_p16_pterm`,
train `2a87b27a-1901-4d87-9817-ceb0d404cfef`): staging 4 stone and dispatching the approach -> loop
request returned `Created railway assignment status=IN_TRANSIT` through the new
`canApproachStation` gate.

**Restart during transit.** Two seconds after dispatch the train was at `[16,-59,106]`, already
moving south from the approach station. The dedicated server was stopped gracefully, then the same
world was started again and a client joined.

`	ext
after restart: train [2a87b27a-...] ASSIGNED scheduleOwned=true
               manifest 22e41306 DELIVERED loaded=4/4 delivered=4
               train near [15,-59,64] Waiting at: P Terminal Loop, Schedule Entry 0 POST TRANSIT
`

Registration, assignment, schedule ownership, manifest identity and delivery state all survived the
restart with no duplicate delivery. Caveat: the server may have continued ticking briefly during the
graceful shutdown, so the *post-restart completion* of the final stretch is not isolated from
shutdown-time movement; what is proven is full state persistence and exactly-once delivery across a
real stop/start.

**Station visit recorder.** `RailwayStationVisitRecorder` records arrivals and departures keyed by
`(trainId, stationId, journeyId)`, tolerates repeated events, measures dwell, detects a second visit
within one journey, and can forget a released train without inventing a departure. Eight unit tests
cover arrival/departure, duplicate events, dwell, re-entry, two trains, departure without arrival,
separate journeys and release. Persistence is **not implemented** yet: the recorder is in-memory, and
storing the closed visit list in `NewFrontiersWorldData` as an additive tag is the next step.

## 13. Attempt 18: P-terminal with the recorder wired and a restart mid-journey

World `phase8_p19_pterm`, base `16,-60,96`, train `b1cd3ba7-04da-493a-a5a1-2a4ab8b256b1`.
Create station ids: approach `1f4368c7-628d-4bc6-8b9d-37a2e32ca15f`, loop
`c23ab3eb-276c-4869-961e-3cb2bd878f75`, exit `158dc35d-1b4f-4707-a3b3-20369ea3994a`.

Leg 1 (approach > loop) accepted by the live gate and delivered 4/4 stone. The recorder holds exactly
one arrival at the loop for that journey, then closes it when the train moves on:

`	ext
P Terminal Loop  ARRIVED 871  DEPARTED 1971  dwell 1100
                 departurePos=16,-59,64  nextEdge=16,-60,64 -> 32,-60,64
P Terminal Approach DEPARTED 231 -> 671  nextEdge=16,-60,128 -> 16,-60,112
`

Leg 2 (loop > exit) delivered 2/2 stone. The server was stopped 3 s after dispatch, while the train
was at `[30,-59,64]` on the balloon, then restarted on the same world. The journey completed after
the restart and the exit station recorded the arrival:

`	ext
after restart: 3 stations, 1 train, 2 assignments, 2 manifests, 2 visits loaded from NBT
P Terminal Exit  ARRIVED 2524
train AVAILABLE after release, scheduleOwned=false
`

No duplicate delivery, no duplicate loop visit. The loop was never serviced a second time. From the
exit station the live gate correctly refused both `P Terminal Approach` and `P Terminal Loop`
(the train faces the dead end), with no schedule installed.

## 14. Attempt 19: physical S-curve

World `phase8_p20_scurve`, base `16,-60,160`, train
`40c4e2b9-1fd9-4333-b8d0-4dd205e8343c`. The line is two opposite quarter-circle Bezier arcs separated
by a real 24-block straight, built with the same quarter-circle pattern as the verified oval:

`	ext
16,-60,160 -> 8,-60,152   (west -> north)
8,-60,152  -> 8,-60,128   (24-block middle straight)
8,-60,128  -> 0,-60,120   (north -> west)
`

Every joint dot is ? 0.980 and none is blocked. The live gate accepted the destination; the train ran
the whole S and delivered 6/6 stone to `S Destination` at `[-15,-59,120]`. An earlier 8-block
middle was rejected because the two arcs read as a hairpin; the 24-block separation removes that.

## 15. Attempt 20: multi-settlement network, branch, external site and A>B>A

World `phase8_p21_network`, base `96,-60,192`, train
`c7e05c9f-83f9-4ba9-accf-218d1b0fd613`. A real oval (64?48) has a through-branch chord at x=144
(J1/J2) and a dead-end spur at x=128 (J3); `curveConnectionCount` is 1 at each junction block.
Settlements: A `f3560533-c0f0-45f1-b314-64c470dc226d`, B
`302303c4-f483-4d66-8dc0-59161558d82e`, C (mine) `63c2fdfe-34f7-40d3-b64c-9c153e072b9a`.
Stations: A `05825688-15b8-4cc7-971a-fe0e3b22f7c6`, B `e3274b60-746b-4f55-ab2d-0ba70adfac6a`,
C `6acd898a-e32b-45c6-a9b3-1cf06a0cddea`, D `bdd57364-27a3-4c87-aa56-efc1cd77c293`.

Physical deliveries (all destination postboxes verified):

`	ext
A -> B   4 stone   DELIVERED 4/4
B -> A   2 stone   DELIVERED 2/2      (same train, A -> B -> A)
A -> C   3 stone   DELIVERED 3/3
C -> A   5 iron    DELIVERED 5/5      (site smelter output)
A -> D   1 stone   DELIVERED 1/1      server stopped 3 s after departure, restarted, then completed
`

The external site is a working furnace smelter: raw iron and coal in, iron ingots out, hopper into the
site chest. The chest held 5 iron ingots when the train called at C; all 5 were loaded and delivered to
A. Nothing is credited without a real item.

The dead-end spur is the invalid branch test. From D the live gate returns:

`	ext
D -> Network A: REJECT  trainPosition=BlockPos{x=128, y=-59, z=256}
D -> Network B: REJECT
dispatch refused: the selected train cannot reach Network A through its approach side
cargo manifest stayed RESERVED (0/1), train stayed AVAILABLE
`

Recorder visits show the branch selections by edge: B departure `128,-60,240 -> 137,-60,240` (north
straight eastbound), C departure `144,-60,224 -> 144,-60,208` (chord northbound), A departure
`128,-60,192 -> 112,-60,192` (south straight westbound).

## 16. Attempt 21: settlement currency and live railway tariff

Each settlement now owns a persistent credit balance in its existing economy, with a bounded audit
journal. The railway tariff is `20 + 1*distanceBlocks + 2*quantity` credits, where the distance is
the shortest directed **live Create graph** path from the train's leading point to the destination
station's primary edge (real `TrackEdge` lengths, the same `canTravelTo` transitions as
`Navigation`). A dispatch reserves the quote before any mail transfer or schedule; verified delivery
settles the delivered quantity and releases the rest; cancellation or failure releases the whole
reservation. Journal references `tariff:<id>:payer` and `:payee` make replay idempotent.

World `phase8_p22_network`, train `2e60d06b-2159-4c33-95b4-58d92811357c`:

`	ext
A -> B  distance 91  qty 4  tariff 119  A 10000 -> 9881   B 10000 -> 10119
B -> C  distance 46  qty 3  tariff  72  B 10119 -> 10047  C 10000 -> 10072
C -> A  distance 54  qty 1  tariff  76  C 10072 -> 9996   A  9881 ->  9957
`

All three reservations reached `SETTLED`; no duplicate debit or credit appeared. The P-terminal
regression charged 130 + 126 credits (self-settlement fee) and the S-curve regression 123 credits.

## 17. Attempt 22: direct B -> C physical delivery

Using the same network and the train already positioned at Network B, a direct B -> C request was
created, cargo was staged from B's real chest, and the live gate accepted:

`	ext
gate: Network B -> Network C Mine  ACCEPT   trainPosition=128,-59,240
dispatch: assignment 60c225ab-b31a-4a13-a6b1-7fd04cee2f31 IN_TRANSIT
tariff 70b986d8: distance 46, qty 3, 72 credits reserved
after delivery: manifest d8923e2a DELIVERED 3/3 in the C postbox
               B 10,119 -> 10,047; C 10,000 -> 10,072
visits: B DEPARTED nextEdge=128,-60,240->137,-60,240 (north straight eastbound)
        C ARRIVED 3251
`

The route used the north straight eastbound and the chord at J2; A was not involved in this delivery.

## 18. Attempt 23: unloaded-site deferral, restart and reload

From Network C the train was loaded with 1 egg from the site chest and dispatched C -> A
(distance 54, tariff 76, payer C, payee A). Four seconds later the player was teleported to
`4000,80,4000`. The site and route chunks unloaded:

`	ext
execute if loaded 153 -60 216 ...      -> no output (unloaded)
forceload query                        -> no force loaded chunks
manifest 01797e52                     -> IN_TRANSIT loaded=1/1 delivered=0
tariff 4c368149                        -> RESERVED 76
train                                  -> ASSIGNED
`

The server was stopped and restarted in that state. Before the player returned, the manifest was
still `IN_TRANSIT` and the tariff still `RESERVED`: no offline progress, no false-empty, no
recovery transition. The player returned to the network, the chunks reloaded, and the train resumed:

`	ext
manifest 01797e52 -> DELIVERED 1/1
tariff 4c368149   -> SETTLED 76
C 10,072 -> 9,996; A 9,881 -> 9,957
`

This also exercises `RailwayCargoService`'s new unloaded deferral: an empty port list is only a
recovery error when the station chunk is actually loaded.

A final dedicated check repeated the gate rejection with currency active: from Network D Spur the
"dispatch refused: the selected train cannot reach Network A through its approach side" left the
tariff list at four reservations, the A balance at 9,840 and the staged cargo RESERVED 0/1. A rejected
route consumes no money.
