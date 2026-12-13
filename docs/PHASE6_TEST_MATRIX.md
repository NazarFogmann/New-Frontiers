# Phase 6 — Test Matrix

**Date:** 2026-12-14
**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare
0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT IMPLEMENTED**, **NOT APPLICABLE**.

## Unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**232 tests, 0 failures.** Evidence: `docs/evidence/phase6_test.log`.

Phase 6 added 57 tests across:

| Suite | Result |
|---|---|
| `WaypointTest` | PASS |
| `NetworkConnectionTest` | PASS |
| `RoutePlannerTest` | PASS |
| `LogisticsRequestTest` | PASS |
| `LogisticsPerformanceTest` | PASS |
| Existing Phase 0–5 suites | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**17/17 required GameTests passed.** Evidence: `docs/evidence/phase6_gametest.log`.

| GameTest | Result |
|---|---|
| Existing Phase 4 construction GameTests (7) | PASS |
| Existing Phase 5 diplomacy GameTests (4) | PASS |
| `waypointAndNetworkPersistAcrossSaveLoad` | PASS |
| `routePlanningUsesWorldAssociatedRecords` | PASS |
| `logisticsRequestLifecyclePersistsWithoutDelivery` | PASS |
| `waypointCommandsValidateAndCreate` | PASS |
| `waypointCreationDoesNotLoadChunks` | PASS |
| `planningDoesNotMutatePhysicalInventoryOrStock` | PASS |

## Waypoints

| Criterion | Result | Evidence |
|---|---|---|
| Stable UUID identity | PASS | unit |
| Name / note validation, control characters | PASS | unit |
| Dimension and position validation | PASS | unit |
| Settlement reference validation | PASS | unit + load quarantine |
| Duplicate logical identity rejection | PASS | unit + persistence |
| Same position with different category allowed | PASS | unit |
| Lookup by UUID and settlement | PASS | unit |
| Filter by dimension/category/enabled | PASS | unit |
| Update metadata | PASS | unit + live command |
| Enable/disable | PASS | unit |
| Removal blocked by connections or active requests | PASS | unit |
| Terminal-request cleanup on removal | PASS | unit |
| Settlement deletion cascade | PASS | unit |
| No automatic waypoint creation for settlements | PASS — documented omission | docs |
| No blocks/entities/inventories/chunk loads | PASS | GameTest `waypointCreationDoesNotLoadChunks` |

## Network graph

| Criterion | Result | Evidence |
|---|---|---|
| Directed edge semantics | PASS | unit |
| Bidirectional edge semantics | PASS | unit + live |
| Duplicate directed/bidirectional rejection | PASS | unit + persistence |
| Opposite directed edges allowed | PASS | unit |
| Unknown endpoints rejected | PASS | unit + live |
| Self-connection rejected | PASS | unit |
| Cost finite and positive | PASS | unit |
| Capacity and travel-time validation | PASS | unit |
| Mode identifier validation | PASS | unit |
| Restrictions metadata | PASS | unit |
| Cross-dimension rejection | PASS | unit |
| Disabled edge filtering | PASS | route tests |
| Disconnect blocked by active route snapshot | PASS | unit |
| No physical structure created | PASS — no such code | docs/code |

## Route planning

| Criterion | Result | Evidence |
|---|---|---|
| Direct route | PASS | unit |
| Multi-hop route | PASS | unit |
| Shortest path selection | PASS | unit |
| Equal-cost determinism | PASS | unit repeated + insertion order |
| Unreachable destination | PASS | unit |
| Disabled waypoint | PASS | unit |
| Disabled edge | PASS | unit |
| Transport-mode filtering | PASS | unit + live (rail unreachable) |
| Same origin/destination | PASS | unit |
| Invalid endpoint | PASS | unit |
| Cycle handling | PASS | unit |
| Hop-limit protection | PASS | unit |
| Restrictions reported | PASS | unit |
| Travel time omitted when incomplete | PASS | unit |
| Large synthetic graph | PASS | 1,500 and 2,000-node tests |
| No chunk loading / entity movement | PASS — read-only planner | GameTest |

## Logistics requests

| Criterion | Result | Evidence |
|---|---|---|
| Request creation | PASS | unit + live |
| Quantity validation | PASS | unit |
| Explicit state machine | PASS | unit |
| Invalid transitions rejected | PASS | unit |
| Partial-delivery accounting | PASS | unit |
| Cancellation | PASS | unit + live |
| Expiry | PASS | unit + bounded pass |
| Duplicate planning prevention | PASS | unit |
| Unreachable destination leaves request pending | PASS | unit |
| Route availability without delivery | PASS | unit + live |
| No stock mutation | PASS | unit + GameTest chest |
| No physical inventory mutation | PASS | GameTest chest |
| No delivery confirmation in Phase 6 | PASS — no command/API path from core | docs/code |
| Adapter-only progress API | PASS | unit state machine |

## Persistence and migration

| Criterion | Result | Evidence |
|---|---|---|
| Waypoint serialization/restart | PASS | unit + live restart |
| Network serialization/restart | PASS | unit + live restart |
| Request serialization/restart | PASS | unit + live restart |
| Malformed waypoint quarantine | PASS | unit |
| Duplicate waypoint ID quarantine | PASS | unit |
| Duplicate connection identity quarantine | PASS | unit |
| Connection unknown endpoint quarantine | PASS | unit |
| Request unknown endpoint quarantine | PASS | unit |
| Unknown settlement reference quarantine | PASS | unit |
| Schema 5 → 6 migration | PASS | unit + real world |
| Phase 5 data preserved | PASS | migration test + live |
| Phase 4 projects/buildings/farms/workers preserved | PASS | live status |
| Phase 3/4 settlements/economies preserved | PASS | live status |
| Real `.schema-5.bak-*` backup | PASS | `run/phase4c/data`, client save |
| Backup failure blocks writes | PASS | existing Phase 5 unit test |
| Future schema read-only | PASS | unit (schema 7) |
| Migration idempotence | PASS | unit round-trip |

## Dedicated server

Command: Gradle `runServer` with the server run directory and all mandatory dependencies.

Evidence: `docs/evidence/phase6_server1.log`, `phase6_runtime.log`, `phase6_server2.log`,
`phase6_restart.log`.

| Criterion | Result | Evidence |
|---|---|---|
| Startup with mandatory dependencies | PASS | server1 |
| Schema 6 load | PASS | server1 |
| Command registration | PASS | runtime |
| Waypoint create/list/inspect | PASS | runtime |
| Settlement-linked waypoint | PASS | runtime |
| Network connect/list/inspect | PASS | runtime |
| Route find/inspect | PASS | runtime |
| Mode-filtered route | PASS | runtime (rail unreachable) |
| Logistics create/list/inspect/plan | PASS | runtime |
| Route available with 0 delivered | PASS | runtime |
| Phase 4 construction/farm records intact | PASS | runtime + restart |
| Diplomacy/reputation preserved | PASS | runtime + restart |
| Restart persistence | PASS | restart |
| No crashes or unexpected exceptions | PASS | logs inspected |

Runtime identifiers:

- waypoint `aa8ca2f7-0430-4eb8-9220-0e782952b4d3` (`NWU_Center`)
- waypoint `faf2f7f0-daf7-42cc-a71c-f5d4e149c538` (`ECL_Center`)
- connection `63b08cdf-5fb0-4397-b378-76b85c038690`
- request `637c54f5-d7f3-42d5-9f91-f9557f319b2a`

## Client

Two integrated-client runs with all mandatory dependencies.

| Criterion | Result | Evidence |
|---|---|---|
| Schema 5 world migrated 5 → 6 | PASS | `phase6_client_migrate.log` |
| Migration backup written in client save | PASS | client log |
| Schema 6 world loads | PASS | `phase6_client_current.log` |
| Existing 4 settlements / 4 projects / 4 farms load | PASS | client logs |
| Phase 6 data loads (3 waypoints, 1 connection, 1 request) | PASS | client log |
| Required dependencies detected | PASS | client logs |
| Missing-class / serialization errors | PASS — none observed | client logs |
| Visual GUI inspection | NOT APPLICABLE — no GUI | — |

## Synthetic performance

`LogisticsPerformanceTest` and `RoutePlannerTest` (functional scale observations only):

| Observation | Result |
|---|---|
| 2,000-waypoint / 1,999-edge route | PASS — 11 ms |
| 100 plans over that graph | PASS — 131 ms |
| 1,500-waypoint route | PASS — 1 ms |
| Expiry pass bound | PASS — 32 per pass, 500 requests in 16 passes |

Not a soak test, not a server-tick profile, not a large-scale readiness claim.

## Regression

| Criterion | Result |
|---|---|
| Phase 0–5 unit tests | PASS |
| Phase 4 construction GameTests | PASS |
| Phase 5 diplomacy GameTests | PASS |
| Settlement creation/list/inspect | PASS (live) |
| Economy/economy accounts | PASS (4 accounts) |
| Construction projects | PASS (4 completed) |
| Farms | PASS (4 farms, 5 definitions) |
| Diplomacy relation/reputation | PASS (live) |
| Mandatory dependencies | PASS |

## Explicitly not verified / not implemented

| Item | Status |
|---|---|
| Physical cargo movement | NOT IMPLEMENTED |
| Create railway adapter | NOT IMPLEMENTED |
| Real Create trains for cargo | NOT IMPLEMENTED |
| Caravans / vehicles | NOT IMPLEMENTED |
| NPC logistics AI | NOT IMPLEMENTED |
| Autonomous infrastructure construction | NOT IMPLEMENTED |
| Capacity reservation | NOT IMPLEMENTED |
| Delivery confirmation from a physical source | NOT IMPLEMENTED |
| Diplomacy-gated transport | NOT IMPLEMENTED |
| Player-facing GUI | NOT IMPLEMENTED |
| Cross-dimension physical routing | NOT IMPLEMENTED |
| Long-duration soak test | NOT VERIFIED |
| Large-scale multi-thousand-settlement profiling | NOT VERIFIED |
