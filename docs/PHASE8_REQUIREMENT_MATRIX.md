# Phase 8 — Requirement Matrix (continuation audit)

Audited at HEAD `1338da2` plus this increment (partial-18).
Statuses: **PASS**, **PARTIAL**, **NOT IMPLEMENTED**, **NOT VERIFIED**, **BLOCKED**, **FAIL**.

| # | Requirement | Status | Evidence / note |
|---|---|---|---|
| 1 | Create train and station discovery | **PASS** | `CreateRailwayAdapterImpl` reflection; `railway train discover/list`, `station list` on dedicated servers |
| 2 | Station ↔ waypoint association | **PASS** | association records; `station inspect` shows createStationId/waypoint |
| 3 | Schedule ownership and player-conflict protection | **PASS** | `PLAYER SCHEDULE: … preserved=true` GameTest; `scheduleOwned` flag |
| 4 | Railway route planning | **PASS** | `RailwayRoutePlanner` flat/valley/mountain/detour cases in `RailwayPlannerTest` |
| 5 | Terrain sampling and alternative routes | **PASS** | planner tests: bridge 0/99/100/101, obstruction detour, determinism |
| 6 | Straight and curved track construction | **PASS** | curve GameTest; dedicated-server ovals and P-terminal curves |
| 7 | Physical P-shaped terminal | **PASS (physical)** | world `phase8_p19_pterm`, train `b1cd3ba7-04da-493a-a5a1-2a4ab8b256b1`: entered, serviced `P Terminal Loop` exactly once (one recorder arrival), continued around the balloon eastwards, exited to `P Terminal Exit`; cargo 4/4 then 2/2 delivered; server stopped 3 s into leg 2 and restarted, journey completed after restart; gate rejected the reverse dispatch from the exit |
| 8 | S-curves | **PASS (physical)** | world `phase8_p20_scurve`, train `40c4e2b9-1fd9-4333-b8d0-4dd205e8343c`: real two-arc S with a 24-block middle straight, all joint dots ≥ 0.980 and none blocked, dispatched through the S to a westbound destination, 6/6 stone delivered; earlier 8-block middle was rejected as hairpin-like and replaced |
| 9 | Junctions and branch lines | **PASS (physical)** | world `phase8_p21_network`: chord J1/J2 on a real oval (j1Curves=1) and a dead-end spur J3; train took the chord to `Network C Mine` and the spur to `Network D Spur`; `curveConnectionCount=1` at each junction block |
| 10 | Directed graph reachability | **PASS** | `RailwayRouteTraversal` in the loop scenario; `canApproachStation` accepted P-terminal and network dispatches and refused `Network D Spur → Network A` and `Network D Spur → Network B` on the live graph |
| 11 | Station approach and departure orientation | **PASS** | `configureStationAt` target direction; empirical rule recorded: marker `true` selects the negative axis end (and is the only marker Create assembles with), `false` selects the positive end |
| 12 | Rolling-stock preset catalog | **PASS** | versioned JSON catalog, one-way preset, catalog tests |
| 13 | Physical locomotive/carriage assembly | **PASS** | 3-carriage catalog GameTest; 2-carriage P-terminal, S-curve and network trains assembled and moved |
| 14 | Autonomous construction projects and NPC crews | **PASS** | `RailwayConstructionTest` full plan/fund/crew/start/advance/validate |
| 15 | Economic funding and resource provenance | **PARTIAL** | construction funding reservations/consumption tests PASS; railway dispatch has no monetary charge in the current architecture (request/manifest reservation counts only) |
| 16 | Construction journals and restart recovery | **PASS** | pending-operation recovery, unloaded-chunk stop, restart reconcile |
| 17 | Physical cargo staging and Create package transfer | **PASS** | packages created, loaded, transported, unloaded on three scenarios |
| 18 | Destination cargo verification | **PASS** | destination postbox contents inspected: 4 stone, 2 stone, 6 stone, 5 iron ingots, 1 stone |
| 19 | Restart during transit | **PASS** | P-terminal (stopped 3 s into leg 2) and network (`Network A → Network D Spur`, stopped 3 s after departure) both completed with identical train/assignment/manifest and exactly-once delivery |
| 20 | Restart during construction | **PASS** | construction recovery tests |
| 21 | Multi-settlement routes | **PASS (physical)** | one network with settlements A, B and C: A→B 4 stone, B→A 2 stone, A→C 3 stone, C→A 5 iron ingots, all inventory-verified |
| 22 | Branch lines to external production sites | **PASS (physical)** | `Network C Mine` is a real furnace smelter (raw iron + coal → iron ingots) feeding the site chest by hopper; 5 iron ingots produced and delivered to A by rail |
| 23 | Phase 5 trade permission integration | **PASS** | request validation path unchanged and exercised by delivery flow |
| 24 | Phase 6 logistics integration | **PASS** | logistics request → staging → dispatch → delivery verified on three scenarios |
| 25 | Phase 7 infrastructure/waypoint integration | **PASS** | waypoints drive stations, ports and requests |
| 26 | Commands and diagnostics | **PASS** | `scenario scurve/network`, `railway visits [journey]`, `railway gate <train> <station>`, plus existing graph/nodes/approach diagnostics |
| 27 | Persistence migration and recovery | **PASS** | schema 10; additive `railwayStationVisits` tag read/written without a schema bump, malformed records quarantined |
| 28 | Dedicated-server behavior | **PASS** | P-terminal, S-curve and network all built, dispatched, restarted and verified on a dedicated server with a real client |
| 29 | Client compatibility | **PASS** | every dedicated-server run used a real client join |
| 30 | Bounded execution and performance | **PASS** | bounded radius scans, no force-loading, no offline progress; visit poll every 10 ticks over registered stations only |

## Station visit recorder

| Criterion | Status | Evidence |
|---|---|---|
| Arrival/departure from real server events | **PASS** | `RailwayStationVisitService` polls Create station `presentTrain` every 10 ticks; departures only when the station chunk is loaded and the real train still exists |
| Exactly one arrival per terminal stop | **PASS** | P-terminal `P Terminal Loop`: one ARRIVED visit (journey `8da33229-…`), then DEPARTED; no second arrival despite the journey becoming terminal |
| Departure associated with the next edge | **PASS** | P loop departure recorded `16,-60,64 → 32,-60,64` (eastbound balloon edge); network C departure `144,-60,224 → 144,-60,208` (chord northbound) |
| No duplicate visit from polling | **PASS** | duplicate arrivals and journey changes while stopped are idempotent (unit tests) |
| Persistence across restart | **PASS** | `railwayStationVisits` NBT tag; server restart logged 2 visits for the P world and 5 for the network, and open/closed states continued correctly |

## Central Phase 8 acceptance criteria

| Criterion | Status |
|---|---|
| Autonomous railway construction | **PASS** |
| Exact P-shaped terminal topology | **PASS (physical)** |
| Station served exactly once per terminal visit | **PASS (recorder + physical)** |
| Train completes the P-turn and exits on the return route | **PASS (physical)** |
| No reverse movement in normal operation | **PASS** for verified routes (one-way trains never reversed) |
| A→B→A two-terminal route | **PASS (physical, network A↔B)** |
| Physical cargo delivery across the route | **PASS** on P-terminal, S-curve and network |
| S-curves | **PASS (physical)** |
| Junctions / branches | **PASS (physical)** |
| External production-site logistics | **PASS (physical smelter → rail → settlement)** |
| Multi-settlement logistics | **PASS (3 settlements, 5 inventory-verified deliveries)** |
| Construction, funding, recovery persistent and safe | **PASS** |
| Real rolling stock and schedule ownership | **PASS** |
| Live-graph dispatch validation in production | **PASS (accept + reject)** |
| Persistent station visit recorder | **PASS** |
| Dispatch-time monetary charge | **NOT IMPLEMENTED** — no charge exists in the railway logistics architecture; reservations only |
| Station retarget consistency | **NOT VERIFIED** — no runtime retarget used; construction-time orientation only |
| No unresolved critical regressions | **PASS** |
| Build, tests, migrations, clean-clone, preservation | **PASS** |

## Smallest concrete remaining actions

1. Implement an explicit economic charge/reservation ledger for railway dispatch if the design requires payment (currently only construction funding).
2. Add regression coverage for repeated station retargeting if a runtime station API is ever introduced; construction-time orientation remains the supported path.
