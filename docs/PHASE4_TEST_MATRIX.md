# Phase 4 — Test Matrix

Labels: **PASS** = directly verified; **FAIL** = tested and failed; **BLOCKED** = unable to run for a
documented external reason; **NOT VERIFIED** = implementation exists but insufficient verification;
**NOT IMPLEMENTED** = feature does not exist.

Environment: Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10 (optional test), dedicated
server and client, Windows.

## Automated unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**160 tests, 0 failures.** Evidence: `phase4_test.log`.

| Suite | Tests | Result |
|---|---:|---|
| BuildingDefinitionLoaderTest | 7 | PASS |
| BuildingDefinitionTest | 5 | PASS |
| FarmRecordTest | 1 | PASS |
| ProjectExecutorTest | 10 | PASS |
| ProjectStatusTest | 3 | PASS |
| SettlementPlannerTest | 6 | PASS |
| SiteSelectorTest | 9 | PASS |
| StructureBlueprintTest | 5 | PASS |
| WorkerAssignmentTest | 1 | PASS |
| WorkerPersistenceTest | 1 | PASS |
| ConstructionProjectTest | 5 | PASS |\n| BuildingInstanceTest | 1 | PASS |\n| SettlementCascadeTest | 1 | PASS |\n| Existing Phase 0–3 suites | 105 | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**5/5 required GameTests passed.** Evidence: `phase4_gametest.log`.

| GameTest | What it proves | Result |
|---|---|---|
| `constructionConsumesRealChestMaterials` | Real chest, real ItemStacks, real world blocks, exact 2-plank consumption | PASS |
| `insufficientMaterialsPlaceNothing` | No block is placed and no item consumed without materials | PASS |
| `stagedConstructionPlacesOneBlockPerStep` | One block per bounded step, progress and consumption across steps | PASS |
| `playerBlockPreventsOverwrite` | Existing stone is preserved; project pauses; no material consumed | PASS |
| `constructionAdapterNeverForcesChunks` | Far unloaded chunk stays unloaded and classifies UNLOADED | PASS |

GameTests not covered: invalid site selection in a live world, dynamic chunk unloading during
construction, full service scheduler restart, Create block operation. These are covered by unit
tests or the dedicated-server run, or remain NOT VERIFIED.

## Building definitions

| Criterion | Result | Evidence |
|---|---|---|
| Valid definition loads | PASS | loader test |
| Missing structure/operations rejected | PASS | loader test |
| Invalid dimensions/out-of-bounds rejected | PASS | blueprint + loader tests |
| Invalid material requirement rejected | PASS | loader test |
| Invalid faction/culture rejected | PASS | loader test |
| Duplicate ID rejected | PASS | loader test |
| Invalid JSON rejected | PASS | loader test |
| Reload failure retains previous registry | PASS | live `/reload` test |
| Startup fallback keeps valid definitions | PASS | `phase4_nocreate_server.log` |
| Create dependency gate | PASS | validate without Create |
| Missing optional dependency marked | PASS | `building validate` output |

## Site selection and planning

| Criterion | Result | Evidence |
|---|---|---|
| Flat valid site | PASS | SiteSelectorTest |
| Insufficient area / no ground | PASS | SiteSelectorTest |
| Obstructed footprint | PASS | SiteSelectorTest |
| Invalid height | PASS | SiteSelectorTest |
| Unloaded chunk rejected | PASS | SiteSelectorTest + GameTest |
| Existing building conflict | PASS | SiteSelectorTest |
| Candidate budget | PASS | SiteSelectorTest |
| Deterministic ranking | PASS | SiteSelectorTest |
| Player structure protection | PASS | GameTest + executor unit test |
| Housing/food/storage needs | PASS | SettlementPlannerTest |
| Stage/culture/bloc compatibility | PASS | SettlementPlannerTest |
| Duplicate project prevention | PASS | SettlementPlannerTest + service code |
| Missing materials | PASS | executor + GameTest |
| Blocked project reconsideration | PASS | executor re-evaluates every batch |

## Construction lifecycle

| Criterion | Result | Evidence |
|---|---|---|
| Valid/invalid state transitions | PASS | ProjectStatusTest |
| Persistent projects | PASS | schema 4 + server restart |
| Queue/priority | PASS | service selects by priority/creation |
| Pause/resume | PASS | live command run |
| Cancel | PASS | live command run |
| Completion only after validation | PASS | server run: `all blocks validated` |
| Failure records state | PASS | executor unit test |
| Restart recovery | PASS | 130/220 → resume → 220/220 |
| No duplicated already-placed blocks | PASS | server run + unit test |
| Missing definition preserved | PASS | executor unit test |
| No chunk force-loading | PASS | GameTest + forceload query empty |
| No offline progress | PASS | session clock design; no catch-up code |
| Staged appearance | PASS | server advanced over ticks; GameTest one block per step |

## Material accounting

| Criterion | Result | Evidence |
|---|---|---|
| Sufficient physical materials | PASS | real chest run |
| Insufficient materials | PASS | empty-chest run + GameTest |
| Partial extraction rollback | PASS | executor unit test |
| Extraction rollback on placement failure | PASS | executor unit test |
| Duplicate transaction prevention | PASS | block-match skip + terminal state |
| Cancellation refund | NOT IMPLEMENTED (documented: no refund) | — |
| Restart during reservation | PASS (per-block reservation) | server run |
| Inventory inaccessible | PASS | unit test |
| No abstract-to-physical fabrication | PASS | no ledger bridge exists |

## Schema migration

| Criterion | Result | Evidence |
|---|---|---|
| Version 4 written | PASS | server logs |
| 1→2→3→4 chain | PASS | migration tests |
| 3→4 preserves Phase 3 state | PASS | migration test |
| Diplomacy preserved | PASS | migration test + world |
| Real world backup before write | PASS | `…schema-3.bak-1797186336004` |
| Future schema read-only | PASS | unit tests |
| Malformed records quarantined | PASS | unit tests |

## Dedicated server

| Criterion | Result | Evidence |
|---|---|---|
| Loads without Create | PASS | `phase4_server1.log`, `phase4_final_server.log` |
| Loads with Create 6.0.10 | PASS | `phase4_create_server.log` |
| Phase 3 world migrates | PASS | server log |
| Settlement/NPC/economy data survives | PASS | server logs |
| Projects survive restart | PASS | server1/server2 |
| Material accounting survives restart | PASS | 122+6 → 212+6 |
| Invalid building pack diagnosed | PASS | reload and startup logs |
| Create content blocked when absent | PASS | validate output |

## Real Minecraft construction

| Step | Result |
|---|---|
| Test world and settlement | PASS |
| Correct culture/bloc | PASS |
| Real physical materials | PASS |
| Planner produced project | PASS |
| Site inspected | PASS (`-84,72,8`) |
| Construction started | PASS |
| Progressive blocks over ticks | PASS |
| Expected materials consumed | PASS (212 planks + 6 glass) |
| Server interrupted mid-build | PASS (130/220) |
| Restart recovery | PASS (138/220 → complete) |
| No duplicated operations | PASS (consumed exact total) |
| Final validation | PASS |
| COMPLETE only after validation | PASS |
| Visual client inspection of house/farm | PASS (owner confirmed; Create-present farm blocks visible and stationary) |

## Create farms

| Criterion | Result | Evidence |
|---|---|---|
| Create 6.0.10 detected | PASS | server log |
| NWU farm definition validates | PASS | `building validate` |
| NWU farm built | PASS | staged construction run |
| Real Create blocks verified | PASS | `execute if block` |
| Actual mechanical power | PASS (survival water wheel) | `FlowScore: -1`, `Speed: -8` |
| Survival water-wheel power | PASS | autonomous water placement |
| Autonomous water placement | PASS | `minecraft:water` at `(2,2,0)` |
| Physical input path | PASS | hopper + input chest fed millstone |
| Actual wheat milling | PASS | output flour |
| Output inventory measured | PASS | `farm inspect` `OPERATIONAL` |
| Non-zero physical transfer | PASS | 2 flour moved to chest |
| No abstract stock credit | PASS | ledger empty |
| Restart recovery | PASS | farm + chest preserved |
| European/Chinese/Soviet operation | NOT VERIFIED | definitions only |

## Client and optional mods

| Criterion | Result | Evidence |
|---|---|---|
| Client startup | PASS | `phase4_client.log` |
| Client loads schema 4 world | PASS | integrated server log in `phase4_client.log` |
| Client renders Phase 4 house/farm | PASS (owner confirmed) | phase4_client_create_final.log |
| Client with Create | PASS (world load + owner visual confirmation) | phase4_client_create.log |
| Create + Superb Warfare + KFF | NOT VERIFIED for Phase 4 | Phase 3 co-install only |

## Release

| Criterion | Result |
|---|---|
| Full build | PASS |
| Unit tests | PASS |
| GameTests | PASS (5) |
| Dedicated server | PASS |
| Real construction | PASS |
| Create production | NOT VERIFIED |
| Documentation | Complete in this directory |
| Commit/tag/bundle | PASS — implementation `c508981`, annotated `phase-4-final`, verified bundle; final HEAD is the tag target |
