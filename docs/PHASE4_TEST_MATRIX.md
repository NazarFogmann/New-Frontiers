# Phase 4 — Test Matrix

**Date:** 2026-12-13
**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare
0.8.9.2, Kotlin for Forge 5.13.0, Windows, dedicated server + development client.

Labels: **PASS** = directly verified; **FAIL** = tested and failed; **BLOCKED** = unable to run for a
documented external reason; **NOT VERIFIED** = implementation exists but sufficient verification was
not performed; **NOT IMPLEMENTED** = feature does not exist.

## Automated unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**161 tests, 0 failures.** Evidence: `phase4c_test.log`.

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
| ConstructionProjectTest | 5 | PASS |
| BuildingInstanceTest | 1 | PASS |
| SettlementCascadeTest | 1 | PASS |
| DependencyMetadataTest | 1 | PASS |
| Existing Phase 0–3 suites | 105 | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**7/7 required GameTests passed.** Evidence: `phase4c_gametest.log`.

| GameTest | What it proves | Result |
|---|---|---|
| `constructionConsumesRealChestMaterials` | Real chest, real ItemStacks, real blocks, exact 2-plank consumption | PASS |
| `insufficientMaterialsPlaceNothing` | No block/craft result without materials | PASS |
| `stagedConstructionPlacesOneBlockPerStep` | One block per bounded step, progress/consumption across steps | PASS |
| `playerBlockPreventsOverwrite` | Existing player stone is preserved; project pauses; no material consumed | PASS |
| `invalidSiteIsRejectedBySiteSelector` | Live obstructed site is rejected by the real block classifier | PASS |
| `farProjectDoesNotLoadChunk` | A project at an unloaded far chunk is blocked and the chunk stays unloaded | PASS |
| `constructionAdapterNeverForcesChunks` | Far chunk classifies UNLOADED and is not loaded | PASS |

Not covered by GameTests: full Minecraft server restart (verified on a dedicated server), and
Create block operation (verified live on dedicated servers).

## Dependency profile

| Criterion | Result | Evidence |
|---|---|---|
| Create required in metadata | PASS | `neoforge.mods.toml`; missing-Create launch rejected |
| Superb Warfare required in metadata | PASS | metadata; missing-SW launch rejected |
| Kotlin for Forge required in metadata | PASS | metadata; missing-KFF launch rejected |
| Correct mod IDs | PASS | `create`, `superbwarfare`, `kotlinforforge` |
| Verified version ranges | PASS | `[6.0.10,6.1.0)`, `[0.8.9.2,0.9.0)`, `[5.13.0,6.0.0)` |
| Dedicated server with all three | PASS | `phase4c_server1.log` |
| Client with all three | PASS | `phase4c_client.log` |
| Missing-dependency error is normal NeoForge error | PASS | `phase4c_missing_create.log`, `phase4c_missing_sw.log`, `phase4c_missing_kff.log` |
| No fake optional fallback advertised | PASS | README/docs updated; no standalone support claim |
| Superb Warfare gameplay integration | NOT IMPLEMENTED | Phase 4 has none; dependency is product-mandated |
| KFF runtime use | REQUIRED / PASS | Loaded and detected; provides Kotlin runtime |

## Building definitions and reload

| Criterion | Result | Evidence |
|---|---|---|
| Valid definitions load | PASS | loader tests |
| Missing structure/operations rejected | PASS | loader tests |
| Invalid dimensions/out-of-bounds rejected | PASS | blueprint + loader tests |
| Invalid materials rejected | PASS | loader test |
| Invalid culture/bloc rejected | PASS | loader test |
| Duplicate ID rejected | PASS | loader test |
| Invalid JSON rejected | PASS | loader test |
| Reload failure retains previous registry | PASS | Phase 4 `/reload` evidence |
| Startup fallback keeps valid definitions | PASS | Phase 4 no-Create evidence (historical) |
| Five shipped definitions load | PASS | `phase4c_server1.log` |

## Site selection and planning

| Criterion | Result | Evidence |
|---|---|---|
| Flat valid site | PASS | SiteSelectorTest + four live farms |
| Insufficient area / no ground | PASS | SiteSelectorTest |
| Obstructed footprint | PASS | SiteSelectorTest + GameTest |
| Invalid height | PASS | SiteSelectorTest |
| Unloaded chunk rejected | PASS | SiteSelectorTest + GameTest |
| Existing building conflict | PASS | SiteSelectorTest |
| Candidate budget | PASS | SiteSelectorTest |
| Deterministic ranking | PASS | SiteSelectorTest |
| Player structure protection | PASS | GameTest |
| Housing/food/storage needs | PASS | SettlementPlannerTest |
| Stage/culture/bloc compatibility | PASS | SettlementPlannerTest + live farms |
| Duplicate project prevention | PASS | planner tests + four projects |
| Missing materials | PASS | executor + GameTest |
| Blocked project reconsideration | PASS | executor re-evaluates each batch |

## Construction lifecycle

| Criterion | Result | Evidence |
|---|---|---|
| Valid/invalid transitions | PASS | ProjectStatusTest |
| Persistent projects | PASS | schema 4 + four live projects |
| Queue/priority | PASS | service ordering |
| Pause/resume | PASS | Phase 4 live run |
| Cancel | PASS | Phase 4 live run |
| Completion after final validation | PASS | four farms `all blocks validated` |
| Failure records state | PASS | ProjectExecutorTest |
| Restart recovery | PASS | Phase 4 construction + four farm restart |
| No duplicate placed blocks | PASS | exact totals + restart |
| Missing definition preserved | PASS | ProjectExecutorTest |
| No chunk force-loading | PASS | GameTests + `forceload query` empty |
| No offline progress | PASS | session clock design |
| Staged appearance | PASS | live ticks + one-block GameTest |

## Material accounting

| Criterion | Result | Evidence |
|---|---|---|
| Sufficient physical materials | PASS | real chests/four farms |
| Insufficient materials | PASS | empty-chest run + GameTest |
| Partial extraction rollback | PASS | ProjectExecutorTest |
| Placement failure refund | PASS | ProjectExecutorTest |
| Duplicate transaction prevention | PASS | matching block skip + terminal state |
| Cancellation refund | NOT IMPLEMENTED (documented) | already placed blocks remain |
| Restart during reservation | PASS | per-block reservation + restart |
| Inventory inaccessible | PASS | ProjectExecutorTest |
| No abstract-to-physical fabrication | PASS | no ledger bridge; ledger empty after collection |

## Persistence and migration

| Criterion | Result | Evidence |
|---|---|---|
| Schema 4 written | PASS | server logs |
| 1→2→3→4 chain | PASS | migration tests |
| 3→4 preserves Phase 3 state | PASS | migration test + world |
| Diplomacy preserved | PASS | migration test + world |
| Real-world backup before write | PASS | Phase 4 backup log |
| Future schema read-only | PASS | unit tests |
| Malformed records quarantined | PASS | unit tests |

## Dedicated server

| Criterion | Result | Evidence |
|---|---|---|
| Loads with all mandatory dependencies | PASS | `phase4c_server1.log` |
| Rejects missing Create/SW/KFF | PASS | `phase4c_missing_*.log` |
| Phase 3/4 world migrates | PASS | Phase 4 migration log |
| Settlement/NPC/economy data survives | PASS | server logs |
| Four construction projects survive restart | PASS | `phase4c_restart.log` |
| Four farm records survive restart | PASS | `phase4c_restart.log` |
| Material accounting survives restart | PASS | exact totals |
| No permanent force-loading | PASS | `forceload query` empty after tests |

## Real Minecraft construction

| Step | Result |
|---|---|
| Test world and settlements | PASS |
| Correct culture/bloc | PASS |
| Real physical materials | PASS |
| Planner produced projects | PASS |
| Valid sites | PASS (four pads) |
| Progressive construction over ticks | PASS |
| Exact material consumption | PASS |
| Insufficient materials no blocks | PASS |
| Pause/resume/cancel | PASS |
| Interruption/restart recovery | PASS |
| Final block validation | PASS |
| COMPLETE only after validation | PASS |
| Player structure protection | PASS |
| No chunk force-loading | PASS |

## Four faction farms

| Criterion | NWU | European | Chinese | Soviet |
|---|---|---|---|---|
| Definition exists | PASS | PASS | PASS | PASS |
| Culture/bloc compatibility | PASS | PASS | PASS | PASS |
| Validates with Create 6.0.10 | PASS | PASS | PASS | PASS |
| Built live | PASS | PASS | PASS | PASS |
| Real Create blocks | PASS | PASS | PASS | PASS |
| Physical staged construction | PASS | PASS | PASS | PASS |
| Exact material consumption | PASS | PASS | PASS | PASS |
| Autonomous water placement | PASS | PASS | PASS | PASS |
| Water-wheel/millstone power | PASS | PASS | PASS | PASS |
| Hopper + input chest | PASS | PASS | PASS | PASS |
| Actual flour production | PASS | PASS | PASS | PASS |
| Physical `farm collect` | PASS (2 flour + 1 seed) | PASS (1 flour) | PASS (1 flour) | PASS (2 flour) |
| Abstract ledger empty | PASS | PASS | PASS | PASS |
| Restart recovery | PASS | PASS | PASS | PASS |
| Full crop planting/harvest cycle | NOT IMPLEMENTED | NOT IMPLEMENTED | NOT IMPLEMENTED | NOT IMPLEMENTED |

Evidence: `phase4c_farms.log`, `phase4c_restart.log`, `phase4c_server1.log`,
`phase4c_server2.log`.

## Client

| Criterion | Result | Evidence |
|---|---|---|
| Client startup | PASS | `phase4c_client.log` |
| Client with Create + SW + KFF | PASS | `phase4c_client.log` |
| Client loads schema 4 world | PASS | integrated server log |
| Four projects/farms loaded | PASS | Construction service + Farm monitor logs |
| Client render/visual inspection | PASS (owner-confirmed Phase 4 visual; no automated render assertion) | Phase 4 client evidence |

## CreateMod.com research and assets

| Criterion | Result | Evidence |
|---|---|---|
| Filtered listing opened | PASS | `docs/phase4/PHASE4_SCHEMATIC_CANDIDATES.md` |
| Candidates compared | PASS (11 inspected) | same |
| Required-mod filter applied | PASS | only-Create candidates identified |
| Individual file download only | PASS | Bread Farm downloaded once |
| File exists/readable/parses | PASS | 3,751 bytes, parsed |
| Adopted third-party structure | NONE | no external structure shipped |
| Licence/permission documented | PASS | `docs/phase4/THIRD_PARTY_CREDITS.md` |
| Bulk scraping avoided | PASS | individual pages only |

## Release

| Criterion | Result |
|---|---|
| Full build | PASS |
| Unit tests | PASS (161) |
| GameTests | PASS (7) |
| Dedicated server all mandatory deps | PASS |
| Client all mandatory deps | PASS |
| Real construction | PASS |
| Four farm production/collection | PASS |
| Documentation | Complete |
| Commit/tag/bundle | PASS — implementation ef0751f, annotated phase-4-final, verified bundle; final HEAD is the tag target |

## Remaining limitations

- Full autonomous crop planting/growth/harvest cycle is **NOT IMPLEMENTED**. Farms process wheat
  supplied to the input chest.
- No automated client rendering assertion; visual confirmation is manual/historical.
- No large-scale profiling/soak test.
- Superb Warfare gameplay integration is absent by scope, despite the required dependency.
- Farms only tick while their chunk is loaded; no force-loading.
