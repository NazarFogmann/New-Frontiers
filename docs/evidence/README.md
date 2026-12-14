# Phase 0 Evidence Logs

These logs are the raw output of the commands reported in `../PHASE_0_REPORT.md`.

| File | Command / environment |
|---|---|
| `build.log` | `gradlew.bat build --stacktrace` (clean build, NeoForge 21.1.268) |
| `runserver_no_optional.log` | `gradlew.bat runServer --console=plain`, no optional mods |
| `runclient_no_optional.log` | `gradlew.bat runClient --console=plain`, no optional mods |
| `runserver_create.log` | `runServer` with Create 6.0.10 in `run/mods` |
| `runserver_superbwarfare.log` | `runServer` with Superb Warfare 0.8.9.2 + Kotlin for Forge 5.13.0 |
| `runserver_all_optional.log` | `runServer` with Create + Superb Warfare + Kotlin for Forge |

### Phase 1

| File | Command / environment |
|---|---|
| `phase1_build.log` | `gradlew.bat build --console=plain` (Phase 1) |
| `phase1_test.log` | `gradlew.bat test --rerun-tasks --no-build-cache` (50 tests) |
| `phase1_client.log` | First Phase 1 client launch |
| `phase1_client_final.log` | Final Phase 1 client launch |
| `phase1_server1.log` | Fresh dedicated server: create/list/inspect, deletion, invalid input |
| `phase1_server2.log` | Restart: persistence and unloaded-chunk verification |
| `phase1_server_final.log` | Final-code dedicated server command run |
| `phase1_server_optional.log` | Dedicated server with Create 6.0.10 + Superb Warfare 0.8.9.2 + KFF 5.13.0 |
| `phase1_commands_run1.log` | RCON command responses for the first run |
| `phase1_commands_restart.log` | RCON responses after restart |
| `phase1_commands_final.log` | Final command responses (list/inspect/delete/invalid) |
| `phase1_commands_optional.log` | Commands with optional mods present |

### Phase 2

| File | Command / environment |
|---|---|
| `phase2_build.log` | `gradlew.bat build --console=plain` |
| `phase2_test.log` | `gradlew.bat cleanTest test --rerun-tasks --no-build-cache` (90 tests) |
| `phase2_client.log` | Client launch with NPC entity/renderer |
| `phase2_server1.log` | Real schema 1 → 2 migration of the Phase 1 world |
| `phase2_runtime1.log` | NPC create/list/inspect/spawn/spawn-again and economy inspection |
| `phase2_server2.log` | Restart with NPC/economy services |
| `phase2_restart.log` | NPC restart/duplicate/reconcile checks |
| `phase2_remaining.log` | Far-chunk spawn/unload, orphan entity, stock production |
| `phase2_reload.log` | Far-chunk reload without duplication |
| `phase2_offline.log` | Stock after real downtime and restart |
| `phase2_offline_server.log` | Server log for offline check |
| `phase2_death_duplicate.log` | Death state, no respawn, same-NPC-id duplicate injection |
| `phase2_dead_restart.log` | Dead NPC remains dead after restart |
| `phase2_server4.log` | Server log for death/duplicate test |
| `phase2_server5.log` | Server log for dead-restart test |
| `phase2_optional_server.log` | Create + Superb Warfare + KFF co-install |
| `phase2_optional.log` | Commands with optional mods present |

### Phase 3

| File | Command / environment |
|---|---|
| `phase3_build.log` | `gradlew.bat build` |
| `phase3_test.log` | `cleanTest test --rerun-tasks --no-build-cache` (104 tests) |
| `phase3_client.log` | Client launch |
| `phase3_server1.log` | Real schema 2→3 migration and definitions |
| `phase3_runtime.log` | Bloc/culture/diplomacy/identity/create commands + `/reload` |
| `phase3_restart.log` | Restart persistence |
| `phase3_server2.log` | Server log for restart/reload tests |
| `phase3_reload_invalid.log` | Invalid data pack reload rejected |
| `phase3_reload_clean.log` | Clean reload after pack removal |
| `phase3_culture.log` | Successful setculture without resident NPC |
| `phase3_optional_server.log` | Create + SW + KFF co-install |
| `phase3_optional.log` | Commands with optional mods |

### Phase 4

| File | Command / environment |
|---|---|
| `phase4_test.log` | `cleanTest test --rerun-tasks --no-build-cache` (152 tests) |
| `phase4_gametest.log` | `runGameTestServer` (5/5 required tests passed) |
| `phase4_server1.log` | Real schema 3→4 migration; staged construction started and interrupted at 130/220 |
| `phase4_server2.log` | Restart; construction resumed, completed, final validation |
| `phase4_runtime.log` | Completed project, cancelled project, farm state and validation commands |
| `phase4_create_server.log` | Create 6.0.10 present; farm validation PASS; NWU farm built; `WAITING_FOR_POWER` |
| `phase4_create_farm_op.log` | Create operation test: kinetic power, millstone wheat input, output growth |
| `phase4_create_farm_restart.log` | Create farm restart: record/output/chest recovery |
| `phase4_create_operation.log` | Command evidence: `OPERATIONAL`, real flour/seeds, 5-item physical transfer, empty abstract ledger |
| `phase4_kinetic_diagnosis.log` | Phantom-spin diagnosis and kinetic reset |
| `phase4_water_power.log` | Real water-wheel FlowScore/speed and production |
| `phase4_autonomous_farm.log` | First autonomous water placement build (old executor) |
| `phase4_autonomous_farm2.log` | Full self-feeding water-powered farm acceptance server |
| `phase4_autonomous_farm_operation.log` | Autonomous farm production/transfer commands |
| `phase4_autonomous_farm2_operation.log` | Self-feeding farm production/transfer commands |
| `phase4_nocreate_server.log` | Create absent; invalid data pack rejected; valid-subset fallback |
| `phase4_final_server.log` | Final no-Create restart; farm output position repaired; no force-loaded chunks |
| `phase4_client.log` | Client quick-play into schema 4 world; construction/farm services loaded |
| `phase4_client_create.log` | Client quick-play with Create 6.0.10; farm world loaded |

Notes:

- Timestamps are local machine time.
- Logs contain absolute local paths from the development environment.
- Mod jars are not committed; Create was downloaded only for testing and removed from `run/mods`.
- Phase 4 Create production and non-zero farm transfers are **not** in these logs because they were
  not achieved.

Notes:

- Timestamps are local machine time.
- Logs contain absolute local paths from the development environment.
- Mod jars are not committed; they were downloaded from Modrinth only for the tests and then removed
  from `run/mods`.
- The logs prove process startup/shutdown and mod loading. They do **not** prove physical train
  operation, cargo delivery or combat behaviour.

### Phase 4 Completion Pass

| File | Command / environment |
|---|---|
| `phase4c_test.log` | clean unit tests (161) |
| `phase4c_gametest.log` | GameTestServer (7/7) |
| `phase4c_build.log` | full build |
| `phase4c_server1.log` | all mandatory deps; four farms built/operated/collected |
| `phase4c_server2.log` | restart persistence |
| `phase4c_farms.log` | four-farm command evidence |
| `phase4c_restart.log` | four-farm restart evidence |
| `phase4c_missing_create.log` | missing Create rejected |
| `phase4c_missing_sw.log` | missing Superb Warfare rejected |
| `phase4c_missing_kff.log` | missing Kotlin for Forge rejected |
| `phase4c_client.log` | client with all mandatory deps; schema 4 world loaded |


### Phase 5

| File | Command / environment |
|---|---|
| `phase5_test.log` | clean unit tests (175) |
| `phase5_gametest.log` | GameTestServer (11/11) |
| `phase5_build.log` | full build |
| `phase5_server1.log` | schema 4 → 5 migration; all mandatory deps |
| `phase5_runtime.log` | relation/reputation/trade/conflict/alliance/history commands |
| `phase5_server2.log` | restart with schema 5 |
| `phase5_restart.log` | diplomacy and Phase 4 state after restart |
| `phase5_client.log` | client schema 5 load with all mandatory deps |


### Phase 6

| File | Command / environment |
|---|---|
| `phase6_test.log` | clean unit tests (232) |
| `phase6_gametest.log` | GameTestServer (17/17) |
| `phase6_build.log` | full build |
| `phase6_server1.log` | dedicated server, schema 6, all mandatory deps |
| `phase6_runtime.log` | waypoint/network/route/logistics commands |
| `phase6_server2.log` | dedicated-server restart with schema 6 |
| `phase6_restart.log` | Phase 6 and Phase 4/5 state after restart |
| `phase6_client_migrate.log` | client schema 5 → 6 migration (real save copy) |
| `phase6_client_current.log` | client schema 6 load with Phase 6 data |


### Phase 7

| File | Command / environment |
|---|---|
| `phase7_test.log` | clean unit tests (277) |
| `phase7_gametest.log` | GameTestServer (26/26) |
| `phase7_build.log` | full build |
| `phase7_server1.log` | dedicated server, schema 6 → 7 migration, all mandatory deps |
| `phase7_runtime.log` | need/project/worker/construction/registration/route commands |
| `phase7_server2.log` | dedicated-server restart with schema 7 |
| `phase7_restart.log` | infrastructure, waypoint/network and Phase 4/5 state after restart |
| `phase7_client_migrate.log` | client schema 6 → 7 migration |
| `phase7_client_current.log` | client schema 7 load with Phase 7 data |
| `phase7_server_final.log` | final-code dedicated-server startup/load |
| `phase7_final_check.log` | final-code records/projects/Phase 4/5/route check |
| `phase7_client_final.log` | final-code client schema 7 load |


### Phase 8

| File | Command / environment |
|---|---|
| `phase8_test.log` | clean unit tests (294) |
| `phase8_gametest.log` | GameTestServer (29/29) |
| `phase8_build.log` | full build |
| `phase8_server.log` | dedicated server, schema 7 → 8 migration, mandatory deps |
| `phase8_railway_runtime.log` | railway discovery/association/route/regression commands |
| `phase8_restart.log` | schema-8 restart/load persistence |
| `phase8_restart_server.log` | restart dedicated-server startup log |
| `phase8_client.log` | client schema 7 → 8 migration |
| `phase8_client_current.log` | client schema 8 load |


### Phase 8 expansion (schema 9)

| File | Command / environment |
|---|---|
| `phase8_test.log` | unit tests (317) |
| `phase8_gametest.log` | required GameTestServer (31/31), including real delivery and autonomous construction |
| `phase8_server.log` | dedicated server schema 9 load, mandatory dependencies |
| `phase8_server_commands.log` | railway discovery/construction/crew/infrastructure/diplomacy commands |
| `phase8_client_schema9.log` | client schema 9 load |
| `phase8_assembly_exp.log` | successful real Create assembly/delivery development log |
| `phase8_build.log` | full build |


### Phase 8 finalization attempt (curves, multi-carriage, engineering)

| File | Command / environment |
|---|---|
| `phase8_test.log` | unit tests (323) |
| `phase8_gametest.log` | required GameTestServer (36/36) |
| `phase8_curve_test.log` | real Bezier curve GameTest |
| `phase8_multicar_exp.log` | two-carriage delivery experiment |
| `phase8_engineering_test.log` | physical bridge/tunnel GameTests |
| `phase8_survey_test.log` | automatic station survey GameTest |
| `phase8_catalog_test.log` | three-carriage catalog and external schedule change GameTest |
| `phase8_traversal_test.log` | delivery traversal over the physical bridge and tunnel |
| `phase8_build.log` | full build |

### Phase 8 finalization attempt 5 (dedicated delivery, restart, curved construction)

| File | Command / environment |
|---|---|
| `phase8_p5_gametest.log` | required GameTestServer (37/37), including real curved construction |
| `phase8_p5_delivery_clean.log` | dedicated-server operator workflow: request -> stage -> dispatch -> DELIVERED |
| `phase8_p5_dedicated_server_16.log` | dedicated server startup and clean delivery run |
| `phase8_p5_client_16.log` | client load/join for the clean delivery |
| `phase8_p5_transit_phase1_world8.log` | pre-stop transit state (navActive, cargo loaded) |
| `phase8_p5_after_restart4_before_client.log` | same train/navigation/cargo after restart, before client join |
| `phase8_p5_after_restart4_delivery.log` | post-restart delivery, request DELIVERED, destination package verified |
| `phase8_p5_negative_insufficient_cargo.log` | negative insufficient-cargo rejection |
| `phase8_curve_construction_test.log` | required curved construction GameTest |
| `phase8_build.log` | full build |

### Phase 8 continuation attempt 6 (return loop)

| File | Command / environment |
|---|---|
| `phase8_p6_loop_status4.log` | loop scenario assembled real one-way train and 15-node graph |
| `phase8_p6_loop_server4.log` | loop assembly run |
| `phase8_p6_loop_server5.log` | no Create forward path; loop traversal not achieved |
| `phase8_p6_gametest.log` | required GameTestServer (37/37) |
| `phase8_p6_test.log` | unit tests (331) |

### Phase 8 continuation attempt 7 (pathfinding investigation)

| File | Command / environment |
|---|---|
| `phase8_p7_curve_diagnostics.log` | graph nodes, stations, train state and no-path result |
| `phase8_p7_curve_server.log` | dedicated minimal straight-curve-straight run |
| `phase8_p7_gametest.log` | required GameTestServer (37/37) |
| `phase8_p7_test.log` | unit tests (331) |

### Phase 8 manual P-shaped topology inspection

| File | Command / environment |
|---|---|
| `phase8_p8_manual_loop_state.log` | 14-node graph, two stations, one train; no path |
| `phase8_p8_manual_loop_graph.log` | degree-3 junction at 17,16 and graph adjacency |
| `phase8_p8_manual_loop_server.log` | dedicated server log for the manual P topology |

### Phase 8 attempt 8 (curved traversal and return loop)

| File | Command / environment |
|---|---|
| `phase8_p8_loop_success_diagnostics.log` | stations, joints, directed reach, train points, cargo and destination postbox after the successful run |
| `phase8_p8_loop6_approach.log` | first station/joint report (`primaryIsSecond`, initial orientations) |
| `phase8_p8_loop6_approach_flip2.log` | measured failing joint `48,16 -> 64,16 -> 56,24 dot=-0.980` on the original oval |
| `phase8_p8_loop7_server.log`, `phase8_p8_loop7_client.log` | dedicated server + client, corrected geometry build and first `IN_TRANSIT` dispatch |
| `phase8_p8_loop8_server.log`, `phase8_p8_loop8_client.log` | dedicated server + client, full traversal and cargo delivery |
| `phase8_p8_loop9_server.log`, `phase8_p8_loop9_client.log` | final-code rerun: reach `true` for both stations |
| `phase8_p8_return_limitation.log` | reverse request rejected by the station-role model (not by Create) |
| `phase8_p8_gametest.log` | required GameTestServer (37/37) |
| `phase8_p8_test.log` | unit tests (340) |


### Phase 8 attempt 9 (P-terminal topology)

| File | Command / environment |
|---|---|
| `phase8_p9_test.log` | unit tests (348) including the route-traversal acceptance tests |
| `phase8_p9_gametest.log` | required GameTestServer (37/37) |

### Phase 8 attempt 10 (J1 three-way turnout)

| File | Command / environment |
|---|---|
| `phase8_p10_turnout_server.log` | dedicated server, `scenario turnout` |
| `phase8_p10_turnout_summary.log` | placement result and `j1BezierConnections=2` |
| `phase8_p10_turnout_approach.log` | joint dot products after placement |
| `phase8_p10_turnout_graph.log` | graph adjacency around J1 |
