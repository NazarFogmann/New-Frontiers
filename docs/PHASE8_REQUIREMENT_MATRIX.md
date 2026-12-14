# Phase 8 ??? Requirement Matrix (continuation audit)

Audited at HEAD `86f189b2dfce57d67187952fd0efc82281898951` plus this increment.
Statuses: **PASS**, **PARTIAL**, **NOT IMPLEMENTED**, **NOT VERIFIED**, **BLOCKED**, **FAIL**.

| # | Requirement | Status | Evidence / note |
|---|---|---|---|
| 1 | Create train and station discovery | **PASS** | `CreateRailwayAdapterImpl` reflection; `railway train discover/list`, `station list` on dedicated server |
| 2 | Station ??? waypoint association | **PASS** | association records; `station inspect` shows createStationId/waypoint |
| 3 | Schedule ownership and player-conflict protection | **PASS** | `PLAYER SCHEDULE: ??? preserved=true` GameTest; `scheduleOwned` flag |
| 4 | Railway route planning | **PASS** | `RailwayRoutePlanner` flat/valley/mountain/detour cases in `RailwayPlannerTest` |
| 5 | Terrain sampling and alternative routes | **PASS** | planner tests: bridge 0/99/100/101, obstruction detour, determinism |
| 6 | Straight and curved track construction | **PASS** | curve GameTest; dedicated-server oval (4 quarter circles) |
| 7 | Physical P-shaped terminal | **PASS (physical)** | mirrored terminal built; real train entered, serviced the internal station exactly once, continued around the balloon and exited north on the outgoing stem; both cargo legs delivered (4/4 and 2/2). Outgoing leg uses a dedicated exit station because the approach station must keep its assembly-side marker. Evidence: phase8_p14_pterm2_server.log |
| 8 | S-curves | **PARTIAL** | `RailwaySCurveGeometry` (two opposite quarter arcs, tangent-continuous, heading preserved) with unit tests; not built or traversed |
| 9 | Junctions and branch lines | **PARTIAL** | `RailwayJunction` reachability model reproduces the measured turnout (stem???branch traversable, branch???branch refused) and the ???29?? branch limit; no physical branch traversal |
| 10 | Directed graph reachability | **PARTIAL** | `RailwayRouteTraversal` gate enforced in the loop scenario; `canApproachStation` now gates production dispatch against the live graph (rejection demonstrated on a dedicated server, acceptance not yet re-demonstrated) |
| 11 | Station approach and departure orientation | **PASS** | `configureStationAt` target direction + edge-point relocation; loop run required the destination marker against travel |
| 12 | Rolling-stock preset catalog | **PASS** | versioned JSON catalog, one-way preset, catalog tests |
| 13 | Physical locomotive/carriage assembly | **PASS** | 3-carriage catalog GameTest; 2-carriage loop train assembled and moved |
| 14 | Autonomous construction projects and NPC crews | **PASS** | `RailwayConstructionTest` full plan/fund/crew/start/advance/validate |
| 15 | Economic funding and resource provenance | **PASS** | reservation/consumption/double-spend tests |
| 16 | Construction journals and restart recovery | **PASS** | pending-operation recovery, unloaded-chunk stop, restart reconcile |
| 17 | Physical cargo staging and Create package transfer | **PASS** | packages created, loaded, transported, unloaded |
| 18 | Destination cargo verification | **PASS** | postbox contents inspected: address + 4?? stone |
| 19 | Restart during transit | **PASS** | same train/schedule/cargo, exactly-once delivery (partial-5, unchanged) |
| 20 | Restart during construction | **PASS** | construction recovery tests |
| 21 | Multi-settlement routes | **PARTIAL** | settlement/waypoint model supports it; no dedicated-server multi-settlement run |
| 22 | Branch lines to external production sites | **NOT IMPLEMENTED** | depends on junctions (#9) |
| 23 | Phase 5 trade permission integration | **PASS** | request validation path unchanged and exercised by delivery flow |
| 24 | Phase 6 logistics integration | **PASS** | logistics request ??? staging ??? dispatch ??? delivery verified |
| 25 | Phase 7 infrastructure/waypoint integration | **PASS** | waypoints drive stations, ports and requests |
| 26 | Commands and diagnostics | **PARTIAL** | `scenario graph/nodes/approach/trackcheck`, `station direction/inspect`, `cargo list`; no P-terminal or station-visit diagnostics |
| 27 | Persistence migration and recovery | **PASS** | schema 10, 7???8???9???10 migrations, quarantine, future-schema read-only |
| 28 | Dedicated-server behavior | **PASS** for delivery + curved loop; **NOT VERIFIED** for P-terminal/S/junction |
| 29 | Client compatibility | **PASS** | every dedicated-server run used a real client join |
| 30 | Bounded execution and performance | **PASS** | bounded radius scans, no force-loading, no offline progress; no soak benchmark |

## Central Phase 8 acceptance criteria

| Criterion | Status |
|---|---|
| Autonomous railway construction | **PASS** |
| Exact P-shaped terminal topology (Section 2) | **NOT IMPLEMENTED** |
| Station served exactly once per terminal visit | **NOT VERIFIED** (model-verified only) |
| Train completes the P-turn and exits on the return route | **NOT VERIFIED** |
| No reverse movement in normal operation | **PASS** for verified routes (one-way train never reversed) |
| A???B???A two-terminal route | **NOT VERIFIED** |
| Physical cargo delivery across the route | **PASS** on the curved loop |
| S-curves | **NOT IMPLEMENTED** |
| Junctions / branches | **NOT IMPLEMENTED** |
| Construction, funding, recovery persistent and safe | **PASS** |
| Real rolling stock and schedule ownership | **PASS** |
| Phase 5/6/7 integration | **PASS** |
| Central behavior verified on a real dedicated server | **PARTIAL** ??? loop yes, P-terminal no |
| No unresolved critical regressions | **PASS** |
| Build, tests, migrations, clean-clone, preservation | **PASS** |

## Smallest concrete next steps

1. Build the `J1` throat turnout as two shallow Beziers from one junction block (both within 29?? of
   the incoming direction) and confirm `placeCurve` accepts it.
2. Construct the throat-and-balloon terminal with `S` on the balloon; run `scenario approach` to
   confirm every joint dot is above `7/8` and `canApproachFrom` succeeds for `S`.
3. Dispatch a real train through it; record the station-visit count and the exit heading.
4. Add S-curve and junction segments to `RailwayRouteTraversal` fixtures and to the planner.
5. Only then wire `RailwayRouteTraversal` into `RailwayRoutePlanner` as a pre-construction gate.





