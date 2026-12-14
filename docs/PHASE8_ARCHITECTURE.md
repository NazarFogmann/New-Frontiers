# Phase 8 — Autonomous Railway Architecture

## Status

**Verified scope:** real Create station construction, real train assembly, real schedule execution,
real physical package cargo, verified destination delivery, autonomous progressive construction of
real track, automatic bounded station surveying, and a data-driven rolling-stock catalog are
implemented and verified in required Minecraft GameTests. Terrain planning, abstract funding and
persistence are implemented. A single Bezier curve primitive and its endpoint connections are verified;
the planner/builder still do not emit automatic curved multi-segment routes.

## 1. Layering

```
Phase 6 logistics request
  └─ Phase 8 railway network / route decision
       ├─ terrain planner (bounded samples, alternatives, costs)
       ├─ economic funding (real production/stock, reservations, atomic payment)
       ├─ progressive track construction (NPC crew cursor, physical blocks)
       ├─ station + package-port construction (real Create station/postbox)
       ├─ rolling stock assembly (real Create bogeys/controls/conductor/glue)
       ├─ schedule ownership (real Create schedule NBT)
       └─ physical cargo + destination verification
```

Phase 5 diplomacy/trade permissions and Phase 6 waypoints/requests remain authoritative. Phase 7
infrastructure remains the settlement need/project foundation.

## 2. Terrain planner

`RailwayRoutePlanner` samples real terrain through `RailwayWorld` with a hard sample budget. It never
treats an unloaded sample as empty. Alternatives:

- direct surface route;
- perpendicular detours on both sides at configured offsets;
- high viaduct profile (`maxSurface + 1`);
- low tunnel profile (`minSurface + 1`);
- mixed/median profile.

For each candidate the planner chooses a rail elevation, counts bridge and tunnel spans from the
actual surface, computes the maximum gradient, rejects unloaded/obstructed samples, and prices the
route with `RailwayCostModel`. Candidate selection is deterministic: feasible first, then total
resource cost, engineering kind, length and stable id.

The **short-bridge policy** is explicit: `RailwayCostModel.bridgeCost(length)` returns zero for
`0 < length < 100` and the configured bridge rule for `length >= 100`. Boundary tests cover 0, 99, 100,
101 and scaling beyond 100.

The physical builder places straight axis-aligned track only. A diagonal candidate is reported by the
planner but cannot be built by the current track builder; this is a documented limitation, not a
silent fallback.

## 3. Economic model

`RailwayCostModel` prices track, bridge, tunnel, station, junction, locomotive and wagon work in real
New Frontiers `ItemResource` identities. Default prices are inspectable rules with a unit size and
per-unit quantities:

- track: iron ingots + andesite per 16 blocks;
- short bridges: zero standard cost under 100 blocks;
- long bridges: iron + stone bricks + planks per 8 blocks;
- tunnels: iron + stone per 8 blocks;
- stations, junctions, locomotives and wagons: fixed per-structure rules.

`RailwayFundingService`:

- derives producible resources from the settlement's enabled production rules;
- treats current positive ledger balances as legitimate stock provenance;
- refuses a cost if any required resource has no provenance;
- reserves the full cost atomically in the existing `StockLedger`;
- consumes reservations through `StockLedger.consumeReserved`, which reduces balance and reservation
  together;
- releases an open reservation on cancellation;
- never invents stock or permits a negative balance.

`RailwayFundingReservation` persists the reserved and consumed quantities and its status.

## 4. Route decisions and segments

`RailwayRouteDecision` persists every candidate, the selected candidate, the selected cost, planner
version, timestamp, status and message. `RailwaySegment` persists the selected physical path, kind,
bridge/tunnel lengths, status, physical progress and timestamps. A planned segment is never
operational. `RailwayConstructionProject` and `RailwayCrew` persist the construction lifecycle and
cursor.

## 5. Progressive construction

`RailwayTrackBuilder` places at most one planned position per call:

1. verifies the chunk is loaded;
2. verifies the geometry is straight and axis-aligned;
3. refuses block entities or non-natural structures;
4. prepares the surface base, bridge deck/supports or tunnel clearance;
5. places a real `create:track` block with the correct shape;
6. verifies the track block exists.

`RailwayConstructionService` persists a pending operation before placement, clears it only after
success, advances the project cursor and crew, and never advances past a failed block. The server
scheduler advances at most one project by one block every 60 ticks and validates a completed project
after a short delay. Unloaded chunks block the cursor; nothing is force-loaded.

## 6. Station and rolling stock construction

`RailwayRollingStockService.buildStation` places a real `create:track_station`, configures its target
track and primary direction, names it, places a real postbox package port, sets the port address,
attaches the port to the station, and registers the station-to-waypoint association.

`buildTrain` selects a versioned train preset from `RailwayRollingStockCatalog`:

- the bundled catalog resource is the source of truth; a validated built-in copy is the fallback;
- a carriage preset defines relative block placements, heights, carriage length, gap and Super Glue
  spans;
- preset states are authored east-west and rotated for north-south track;
- the default preset remains the original single locomotive;
- `newfrontiers:standard_freight` composes locomotive + boxcar + tanker (three real carriages).

Each carriage gets its own real Super Glue span. The service then calls Create's genuine station
assembly, discovers the new train UUID, and registers schedule ownership.

## 7. Schedule ownership

`RailwayTrainService` captures the original Create schedule NBT on registration, persists the installed
schedule, refuses to overwrite an externally changed schedule, and restores the original only when it
is safe. `RailwayTrainService.applyDestination` installs a destination schedule and immediately calls
`startCurrentInstruction` + `startNavigation`; a schedule that cannot path is rejected instead of being
reported as in transit.

## 8. Physical cargo

Existing Phase 8 package staging is retained:

1. extract real items from a real source `Container`;
2. create a real Create package with destination address and order id;
3. insert it into a real station package port;
4. Create mail transfer moves it to real train cargo;
5. the train moves on real Create track;
6. destination mail transfer moves it into the real destination package port;
7. destination package contents and quantity are verified before
   `LogisticsService.recordPhysicalDelivery`.

A schedule, arrival, or route is never delivery evidence by itself.

## 9. Bounded operation

- no permanent chunk tickets or force-loading;
- no offline progress;
- bounded terrain samples, candidates, construction steps, train polling and package polling;
- one construction step per scheduler cycle;
- no virtual trains or fabricated cargo;
- reflection centralized and fail-closed.

## 10. Automatic station surveying (new)

`RailwayStationSurveyService` generates a bounded candidate list along an existing planned/constructed
segment on both perpendicular sides, within a radius of 1–64. Each candidate checks loaded chunks, real
`create:track`, a real Create graph, replaceable station/port space, no block entities, and terrain that
is level with the rail. Candidates are scored deterministically and rejection reasons are persisted.
`RailwayStationSurvey` stores every candidate, the selected feasible index, planner version and built
association.

`railway station survey`, `survey-build`, `survey-list` and `survey-inspect` expose the lifecycle. The
required GameTest `automaticStationSurveyBuildsRegisteredStation` generates a site, builds a real
station, and verifies Create registration and persistence.

## 11. Explicit limitations

- Automatic curved/Bezier track placement exists as a verified primitive, but the planner/builder do
  not emit curved multi-segment routes.
- Rolling stock is now a validated data-driven catalog, but only the built-in locomotive/boxcar/tanker
  presets have physical tests.
- A dedicated-server manual player delivery remains unverified.
- Restart during real transit remains unverified; artificial floating-track harnesses were not
  accepted as evidence.
- NPC construction crews are persistent administrative/visible identities; they do not physically
  carry every rail or place blocks through visible pathing.

## 11. Curved track (new)

CreateRailwayAdapter.placeCurve uses Create's actual placement path: TrackBlockItem.select stores the start ConnectingFrom data component, then TrackPlacement.tryConnect computes and places a real BezierConnection between two existing track endpoints. A server-side fake player supplies the end-axis look direction; the operation is creative and does not simulate a player click. The adapter validates the endpoint blocks, calls the real Create placement code and returns true only when Create reports the connection valid.

The required RailwayCurveGameTests builds an east-west straight, a north-south straight and a 90-degree curve, then verifies both endpoint TrackBlockEntity connection maps contain each other. Create stores the curve as a Bezier connection on the endpoint block entities; there are no intermediate straight blocks along the arc.

## 12. Multi-carriage rolling stock (new)

The physical delivery test now assembles a two-carriage train: a locomotive with bogeys, casing, barrel, forward/backward controls and a lit Blaze Burner conductor, plus a freight wagon with its own bogeys, two cargo barrels and casing. Each carriage has its own real Super Glue region. Create reports two carriages, and the train moves and delivers the same physical package.

## 13. Bridge and tunnel physical verification (new)

RailwayEngineeringGameTests constructs a real valley and a real ridge on the test platform. The bridge test uses the production planner/funding/crew/construction workflow, selects a short BRIDGE candidate, verifies zero bridge cost, places a real deck and supports, and validates the Create graph. The tunnel test drives RailwayTrackBuilder with a TUNNEL segment, carves a real 3x3 tunnel through stone, places real track and validates the Create graph.

## 14. Remaining Phase 8 gaps

A dedicated-server manual player delivery, restart during real transit, and automatic curved
multi-segment construction remain incomplete/unverified. Live player schedule modification is verified
at the real Create schedule level by a required GameTest. See the final report.

