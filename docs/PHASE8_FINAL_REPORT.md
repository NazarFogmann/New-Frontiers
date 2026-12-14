# Phase 8 Final Report — Finalization Attempt 7

## A. Status

# **PARTIALLY COMPLETE**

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
- A required GameTest constructs a real straight→Bezier→straight route and verifies both endpoint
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

## C. Dedicated-server physical delivery — PASS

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

## D. Restart during real transit — PASS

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

- `RailwayGeometryTest` — decomposition, tangents, endpoint looks, NBT round-trip, U-shaped multiple
  curves, bridge/tunnel/approach classification, invalid geometry.
- `RailwayPlannerTest` — a diagonal route selects axis-aligned curve-compatible geometry.
- Required GameTest `curvedGeometryConstructsAndVerifiesRealBezier` builds a real straight→curve→
  straight route through the production construction cursor and verifies Create's endpoint connection
  maps.

Evidence: `phase8_curve_construction_test.log`:

```text
CURVE BUILD TEST: status=COMPLETED curves=1 connected=true cursor=41 total=41
All 37 required tests passed :)
```

## F. Dedicated-server curved traversal and turnaround

**BLOCKED / NOT VERIFIED.** Attempt 7 built a minimal ground-level straight-curve-straight route and
tested station directions, edge-point recreation, train capability, and graph connectivity.

Graph diagnostic from the L route:

```text
16,16=1(32,16)  32,16=2(16,16 40,16)  40,16=3(32,16 41,16 32,24)
32,24=2(40,16 32,32)  32,32=2(32,24 32,33)  32,33=1(32,32)
```

Both stations were `VALID` on the same graph UUID, the train was `AVAILABLE` with a conductor, and
both forward and backward capability were present. `startSchedule` nevertheless returned no path.
The station edge point was invalidated and recreated before retest; both primary directions were
tested. The rejection condition was not resolved.

Evidence: `phase8_p7_curve_diagnostics.log`, `phase8_p7_curve_server.log`,
`phase8_p6_loop_status4.log`, `phase8_p6_loop_server5.log`.

No loop or curved-route traversal is claimed.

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
| Exact source/destination inventory delta | **PASS** — 4 stone extracted, 4 delivered |
| Negative shipment (insufficient cargo) | **PASS** — rejected, no manifest/delivery |
| Restart during real transit | **PASS** — same train, cargo, schedule and exactly-once delivery |
| Station surveying | **PASS** |
| Data-driven rolling-stock catalog / 3 carriages | **PASS** |
| External schedule preservation | **PASS** |
| Bridge/tunnel physical construction/traversal | **PASS** |
| Curved geometry model/planner/construction cursor | **PASS** — unit + required GameTest |
| Dedicated-server curved route construction/traversal | **BLOCKED / NOT VERIFIED** - loop train had no Create path |
| P-shaped turnaround/return loop | **IMPLEMENTED, TRAVERSAL BLOCKED / NOT VERIFIED** |

## I. Testing

| Category | Result |
|---|---|
| Unit tests | **331, 0 failures** |
| Required GameTests | **37/37 passed** |
| Full build | **PASS** |
| Dedicated-server startup | **PASS** |
| Client load/join | **PASS** |
| Clean clone | recorded in final response |

## J. Remaining limitations

- Dedicated-server curved route construction/traversal is not executed; the return-loop scenario
  assembled a real train on a four-curve graph but Create returned no forward path.
- No verified P-shaped turnaround; the verified dedicated-server delivery is one-way and never reverses.
- Create reflection remains version-pinned to 6.0.10.
- NPC crews remain administrative/visible identities, not visible pathfinding block carriers.

## K. Release

- `phase-8-partial-7` is the new preservation tag.
- Bundle path: `E:\New Frontiers Backups\phase8\newfrontiers-phase8-partial7.bundle`.
- Commit, tag object, bundle size/SHA-256 and clean-clone verification are recorded in the final
  response.

## Next step

Phase 8 remains open: dedicated-server curved route construction and real train traversal, plus a
turnaround loop if return trips are required. **Phase 9 must not begin.**
