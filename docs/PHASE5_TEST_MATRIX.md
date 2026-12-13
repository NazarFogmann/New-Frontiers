# Phase 5 — Test Matrix

**Date:** 2026-12-13
**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare
0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT IMPLEMENTED**, **NOT APPLICABLE**.

## Unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**174 tests, 0 failures.** Evidence: `docs/evidence/phase5_test.log`.

| Suite | Result |
|---|---|
| Existing Phase 0–4 suites | PASS |
| `DiplomacyDomainTest` — relations, reputation, agreements, trade, conflicts, alliances, history, save/load | PASS |
| `DiplomacyPerformanceTest` — 500 agreement cycles / bounded history | PASS |
| `NewFrontiersWorldDataMigrationTest` — schema 4 → 5 preservation | PASS |
| `NewFrontiersWorldDataTest` — backup-failure write blocking | PASS |
| `DependencyMetadataTest` | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**11/11 required GameTests passed.** Evidence: `docs/evidence/phase5_gametest.log`.

| GameTest | Result |
|---|---|
| Phase 4 construction GameTests (7) | PASS |
| `relationAndReputationSurviveSaveLoad` | PASS |
| `tradeTreatyLifecycleAndQuery` | PASS |
| `conflictAndAllianceLifecycle` | PASS |
| `diplomaticStateDoesNotAlterConstructionRecords` | PASS |

## Relations

| Criterion | Result | Evidence |
|---|---|---|
| Existing Phase 3 relations compatible | PASS | unit + live |
| Default / symmetry / same-bloc implicit +100 | PASS | unit |
| Range validation `[-100,100]` | PASS | unit + commands |
| Named threshold categories | PASS | `DiplomacyScale` |
| Mutable set/adjust persist | PASS | live + restart |
| Reload does not overwrite world state | PASS | Phase 3 regression + persisted value |
| Relation history event | PASS | unit/live history |

## Reputation

| Criterion | Result |
|---|---|
| Distinct from bilateral relation | PASS |
| Directional bloc-to-bloc ownership documented | PASS |
| Default 50, self 100 | PASS |
| `0..100` validation / clamp | PASS |
| Categories / threshold query | PASS |
| Persistence and restart | PASS |
| Independent from relation | PASS |

## Agreements

| Criterion | Result |
|---|---|
| Structured agreement model | PASS |
| Trade/alliance types | PASS |
| Propose, accept, reject, activate, expire, terminate | PASS |
| Invalid transitions rejected | PASS |
| Participant validation | PASS |
| Threshold validation | PASS |
| Duplicate prevention | PASS |
| Persistence | PASS |
| History | PASS |

## Trade treaties

| Criterion | Result |
|---|---|
| Active treaty query | PASS |
| General resource permission | PASS |
| Allow/deny resource terms | PASS (unit) |
| Expiration | PASS (unit) |
| Termination | PASS (unit/live) |
| No physical item transfer | PASS — no such API |
| No stock ledger modification | PASS — live ledger untouched |

## Conflicts

| Criterion | Result |
|---|---|
| Persistent conflict record | PASS |
| Create/activate/ceasefire/resolve/terminate | PASS |
| Invalid transitions rejected | PASS |
| Alliance interaction | PASS (unit + GameTest) |
| Relation penalty on activation | PASS (`-10`) |
| Restart persistence | PASS |
| No combat / units / weapons | PASS — not implemented |

## Alliances

| Criterion | Result |
|---|---|
| Canonical agreement representation | PASS |
| Creation / proposal / acceptance | PASS |
| Multilateral join | PASS (unit + live) |
| Leave / dissolution | PASS (unit + live) |
| Closed/open membership | PASS |
| Conflict rejection for shared alliance | PASS |
| Bloc identity unchanged | PASS |
| Persistence | PASS |

## History

| Criterion | Result |
|---|---|
| Stable event IDs / type / tick / before-after | PASS |
| Relation, reputation, agreement, trade, conflict, alliance events | PASS |
| No duplicate events on no-op/reload | PASS |
| Bounded retention at 512 | PASS |
| Active state survives pruning | PASS |

## Persistence and migration

| Criterion | Result | Evidence |
|---|---|---|
| Schema 4 → 5 migration | PASS | live server + unit |
| Phase 3/4 settlements, NPCs, economies, stock, reservations, transactions, rules | PASS | migration test/live |
| Phase 4 projects/buildings/farms/workers preserved | PASS | unit test + live |
| Real `.schema-4.bak-*` backup exists | PASS | `run/phase4c/data` |
| Backup failure blocks writes | PASS | unit test |
| Future schemas read-only | PASS | unit test (schema 6) |
| Malformed diplomacy records quarantined | PASS | loader unit paths |
| Restart persistence | PASS | dedicated server |

## Dedicated server

Command: Gradle `runServer` with all mandatory dependencies.

| Criterion | Result | Evidence |
|---|---|---|
| Startup with mandatory deps | PASS | `phase5_server1.log` |
| Schema 5 load/migration | PASS | server log |
| Relation set/adjust | PASS | `phase5_runtime.log` |
| Reputation set/adjust/direction | PASS | `phase5_runtime.log` |
| Trade proposal/accept/query | PASS | `phase5_runtime.log` |
| Conflict create/activate/ceasefire/resolve | PASS | `phase5_runtime.log` |
| Alliance propose/accept/join/leave/dissolve | PASS | `phase5_runtime.log` |
| History query | PASS | `phase5_runtime.log` |
| Restart persistence | PASS | `phase5_restart.log` |
| Phase 4 construction/farm records intact | PASS | `phase5_restart.log` |

## Client

Command: Gradle `runClient` with all mandatory dependencies, schema 5 copy of the test world.

| Criterion | Result | Evidence |
|---|---|---|
| Client startup | PASS | `phase5_client.log` |
| Schema 5 world load | PASS | integrated server log |
| Existing 4 projects / 4 farms load | PASS | service logs |
| Missing-class / serialization errors | PASS — none observed |
| Diplomacy GUI | NOT IMPLEMENTED | commands only |

## Synthetic performance

`DiplomacyPerformanceTest`:

- 500 trade proposal/termination cycles;
- 500 reputation changes;
- retained history **512** (bound honoured);
- processing time **58 ms**;
- no unbounded per-tick scan.

This is not a large-scale profiling or soak-test claim.

## Manual/live checks not claimed

- No client GUI diplomacy verification.
- No physical trade delivery or combat.
- No long-duration soak test.
- No large-scale multi-thousand-bloc simulation (three blocs exist in the current registry).

## Existing Phase 4 regression

| Criterion | Result |
|---|---|
| Settlement creation/inspection | PASS (live list/inspect) |
| NPC data remains intact | PASS (0 NPCs in the test world; loader preserved) |
| Economy data intact | PASS (4 economies) |
| Construction projects intact | PASS (4 completed) |
| Farm definitions intact | PASS (5 definitions, 4 farms) |
| Create farm operation not regressed | PASS (farm records/status retained; Phase 4 evidence remains) |
| Mandatory dependencies load | PASS |

## Release

| Criterion | Result |
|---|---|
| Full build | PASS |
| Unit tests | PASS (174) |
| GameTests | PASS (11) |
| Dedicated server | PASS |
| Client | PASS |
| Migration | PASS |
| Documentation | Complete |
| Commit/tag/bundle | PASS — annotated phase-5-final, verified bundle; final HEAD is the tag target |
