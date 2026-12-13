# Phase 7 — Test Matrix

**Date:** 2026-12-14
**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare
0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT IMPLEMENTED**, **NOT APPLICABLE**.

## Unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**277 tests, 0 failures.** Evidence: `docs/evidence/phase7_test.log`.

Phase 7 added 43 tests:

| Suite | Result |
|---|---|
| `InfrastructureDefinitionLoaderTest` | PASS |
| `InfrastructureNeedsTest` | PASS |
| `InfrastructureProjectTest` | PASS |
| `InfrastructureExecutorTest` | PASS |
| `InfrastructureServiceTest` | PASS |
| `InfrastructurePerformanceTest` | PASS |
| Existing Phase 0–6 suites | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**26/26 required GameTests passed.** Evidence: `docs/evidence/phase7_gametest.log`.

| GameTest | Result |
|---|---|
| Existing Phase 4 construction GameTests (7) | PASS |
| Existing Phase 5 diplomacy GameTests (4) | PASS |
| Existing Phase 6 logistics GameTests (6) | PASS |
| `shippedInfrastructureDefinitionsAreLoaded` | PASS |
| `realRoadBuildsFromChestAndRegistersVerifiedLinks` | PASS |
| `insufficientMaterialsPlaceNothing` | PASS |
| `partialConstructionResumesAfterSaveLoad` | PASS |
| `playerBlockPreventsOverwrite` | PASS |
| `unloadedChunkWaitsWithoutForceLoading` | PASS |
| `storageDepotRequiresARealContainer` | PASS |
| `siteSelectionUsesRealTerrain` | PASS |
| `infrastructureCommandsCreateAndCancelAProject` | PASS |

## Infrastructure definitions

| Criterion | Result | Evidence |
|---|---|---|
| Three shipped definitions load | PASS | loader test + GameTest |
| Valid ID/name/category/stage | PASS | loader test |
| Material derivation from structure | PASS | loader + runtime |
| Declared-material mismatch rejected | PASS | unit |
| Structure size/operations validated | PASS | unit |
| Waypoint offsets bounded and counted | PASS | unit |
| Road requires network mode/cost | PASS | unit |
| Storage requires container offset | PASS | unit |
| Container offset contains a structure block | PASS | loader validation |
| Functional offsets bounded | PASS | unit |
| Culture/bloc references validated | PASS | unit |
| Unsupported rotation rejected | PASS | unit |
| Upgrades rejected (deferred) | PASS | unit |
| Duplicate definitions rejected | PASS | unit |
| Version positive | PASS | unit |

## Need evaluation

| Criterion | Result | Evidence |
|---|---|---|
| Road need for every settlement | PASS | unit |
| Storage need at outpost/population 2 | PASS | unit |
| Production need at village/population 4 | PASS | unit |
| Record suppresses need | PASS | unit |
| Active project status | PASS | unit + runtime |
| Terminal project status/retry-required | PASS | unit + runtime |
| Missing definition visible | PASS | unit |
| Active-project cap visible | PASS | unit |
| Deterministic repeated evaluation | PASS | unit |
| No need-side project generation | PASS | unit |

## Project lifecycle

| Criterion | Result | Evidence |
|---|---|---|
| Explicit validated transitions | PASS | unit |
| Invalid transitions rejected | PASS | unit |
| Ready/completed require site | PASS | unit |
| Progress and pending invariants | PASS | unit |
| Consumed cannot exceed required | PASS | unit |
| Serialization round-trip | PASS | unit |
| Duplicate project generation prevented | PASS | unit + runtime |
| Terminal retry creates new project | PASS | runtime (retry path covered by service) |
| Pause/resume/cancel | PASS | commands + service |
| Restart recovery | PASS | GameTest + dedicated server |

## Site selection

| Criterion | Result | Evidence |
|---|---|---|
| Flat supported site | PASS | Phase 4 unit + GameTest |
| No ground support rejected | PASS | Phase 4 unit |
| Obstructed footprint rejected | PASS | Phase 4 unit |
| Height limits | PASS | Phase 4 unit |
| Occupied/protected position clearance | PASS | Phase 4 unit + service |
| Unloaded chunk unavailable | PASS | unit + GameTest |
| Deterministic selection | PASS | Phase 4 unit |
| Candidate budget bounded | PASS | Phase 4 unit + performance |
| Real-terrain site selection | PASS | GameTest |
| No chunk force-loading | PASS | GameTest + runtime |

## Material accounting

| Criterion | Result | Evidence |
|---|---|---|
| Exact consumption from real container | PASS | execution tests + runtime |
| Insufficient inventory places nothing | PASS | unit + GameTest |
| Partial construction | PASS | unit + GameTest |
| Restart does not duplicate consumption | PASS | unit + GameTest + runtime |
| Already-placed block does not consume again | PASS | unit |
| Placement failure refunds item | PASS | unit |
| Pending journal recovery | PASS | unit |
| No abstract stock mutation | PASS | unit |
| No remote delivery/fabrication | PASS | by design + local-container tests |

## Workers

| Criterion | Result | Evidence |
|---|---|---|
| Alive NPC assignment | PASS | unit + runtime |
| Required-worker gate | PASS | unit + runtime |
| Dead NPC rejected, not respawned | PASS | unit |
| Unloaded NPC entity not treated as dead | PASS | unit (record-only NPC) |
| Conflicting assignment rejected | PASS | unit |
| Release on completion | PASS | unit + runtime |
| Release on pause/cancel/failure | PASS | service logic |
| No physical builder claim | PASS | documentation + no NPC movement code |

## Physical construction

| Criterion | Result | Evidence |
|---|---|---|
| Real blocks placed | PASS | GameTest + runtime |
| Per-tick/project block budget | PASS | unit + GameTest |
| Partial progress persisted | PASS | unit + GameTest |
| Restart resume | PASS | GameTest + dedicated server |
| Player block not overwritten | PASS | unit + GameTest |
| Unloaded chunk waits | PASS | unit + GameTest |
| Failed placement safe | PASS | unit |
| Material conservation | PASS | unit + runtime |

## Registration and validation

| Criterion | Result | Evidence |
|---|---|---|
| Full-structure block validation | PASS | unit + runtime |
| Container requirement for storage | PASS | GameTest + runtime |
| Functional block-entity requirement | PASS | runtime (workshop) |
| No record before validation | PASS | unit + GameTest |
| Duplicate record prevented | PASS | unit |
| Waypoint creation after validation | PASS | unit + runtime |
| Road connection after validation | PASS | unit + runtime |
| Storage/production waypoint | PASS | runtime |
| Damaged record detection | PASS | unit + GameTest |
| Decommission disables logical links | PASS | unit |
| No continuous scan | PASS | by design |

## Phase 6 integration

| Criterion | Result | Evidence |
|---|---|---|
| Waypoint integration | PASS | runtime |
| Network integration | PASS | runtime |
| Route usable after road registration | PASS | runtime (cost 8) |
| No logistics-to-infrastructure dependency | PASS | package direction |
| No fake transport adapter | PASS | code |
| No physical delivery claim | PASS | documentation + tests |

## Persistence and migration

| Criterion | Result | Evidence |
|---|---|---|
| Schema 7 | PASS | server/client logs |
| Real schema 6 → 7 migration | PASS | dedicated server + client |
| Phase 6 data preserved | PASS | migration unit + runtime |
| Phase 4/5 data preserved | PASS | runtime restart |
| Infrastructure project/record round-trip | PASS | unit |
| Malformed infrastructure quarantine | PASS | unit |
| Duplicate infrastructure ID quarantine | PASS | unit |
| Unknown-settlement quarantine | PASS | unit |
| Backup written before migration | PASS | `run/phase4c/data/newfrontiers_world.dat.schema-6.bak-1797198425311`; `run/saves/phase7-client-migrate/data/newfrontiers_world.dat.schema-6.bak-1797198681528` |
| Backup failure blocks writes | PASS | existing Phase 5 unit test |
| Future schema read-only | PASS | unit (schema 8) |

## Dedicated server

Evidence: `docs/evidence/phase7_server1.log`, `phase7_runtime.log`, `phase7_server2.log`,
`phase7_restart.log`.

| Criterion | Result |
|---|---|
| Startup with mandatory dependencies | PASS |
| Schema 6 → 7 migration | PASS |
| Definition registration (3) | PASS |
| Need evaluation | PASS |
| Autonomous project generation | PASS |
| Road project real construction | PASS |
| Storage depot real construction | PASS |
| Workshop real construction | PASS |
| Worker assignment and release | PASS |
| Exact material consumption | PASS (21 gravel; 25 planks + barrel; 24 bricks + table + furnace) |
| Completion validation | PASS |
| Persistent infrastructure records | PASS |
| Waypoint/network integration | PASS |
| Restart persistence | PASS |
| Phase 4 construction/farm preservation | PASS |
| Phase 5 diplomacy preservation | PASS |
| No crashes | PASS |

Runtime identifiers:

- settlement `b6748b38-dba9-49b7-9cda-5c726c65d43d` (`P7Test`)
- road project `54fa2b1e-5a68-4dab-8fac-f22111f494cc`
- road record `ed3302ae-05bb-4124-9dc1-946d7ffca63e`
- storage project `6cddcf3d-832b-4386-8a76-51d35154370d`
- storage record `13939e8f-9689-43df-a1fe-e985f2d0f885`
- workshop project `e883b460-4f24-44be-88d9-da3c5359d8a0`
- workshop record `c7ab613f-ac76-42dc-b162-7bca55c64653`
- road waypoints `eba2cb5c-30be-4d33-acda-7c53cc38d77b`,
  `2b342515-d366-42b0-b771-6712ee4ddc37`
- road connection `3d0a895c-a83b-477f-97bd-8cf98c744532`
- worker NPC `70e02b4c-98ca-44ec-865a-ea2b58250283`

## Client

| Criterion | Result | Evidence |
|---|---|---|
| Schema 6 → 7 migration | PASS | `phase7_client_migrate.log` |
| Client migration backup | PASS | client log |
| Schema 7 world loads | PASS | `phase7_client_current.log` |
| 5 settlements / 7 waypoints / 2 connections / 15 projects / 3 records | PASS | client current log |
| Phase 4/5/6 data loads | PASS | client logs |
| Mandatory dependencies detected | PASS | client logs |
| Missing-class/serialization errors | PASS — none observed | client logs |
| Visual inspection | NOT APPLICABLE — log-based verification only | — |

## Performance

Synthetic `InfrastructurePerformanceTest`:

| Observation | Result |
|---|---|
| 100 settlements need evaluation | PASS — 6 ms |
| 50 bounded site searches | PASS — 26 ms |
| 100 block placements | PASS — 5 ms |

Not a soak test or large-scale readiness claim.

## Explicitly not implemented / not verified

| Item | Status |
|---|---|
| Bridges, tunnels, waterways | NOT IMPLEMENTED |
| Multi-segment roads / corridor search | NOT IMPLEMENTED |
| Stations / railways / Create trains | NOT IMPLEMENTED |
| Workshop production simulation | NOT IMPLEMENTED |
| Visible NPC construction animation/movement | NOT IMPLEMENTED |
| Remote material delivery / caravans | NOT IMPLEMENTED |
| Automatic damaged-structure repair | NOT IMPLEMENTED |
| Continuous damage scanning | NOT IMPLEMENTED |
| Infrastructure upgrades/extensions | NOT IMPLEMENTED |
| Terrain flattening / slope adaptation | NOT IMPLEMENTED |
| Player-facing GUI | NOT IMPLEMENTED |
| Long-duration soak test | NOT VERIFIED |
| Large multi-thousand-settlement profiling | NOT VERIFIED |
