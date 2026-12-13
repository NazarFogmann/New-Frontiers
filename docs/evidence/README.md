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

Notes:

- Timestamps are local machine time.
- Logs contain absolute local paths from the development environment.
- Mod jars are not committed; they were downloaded from Modrinth only for the tests and then removed
  from `run/mods`.
- The logs prove process startup/shutdown and mod loading. They do **not** prove physical train
  operation, cargo delivery or combat behaviour.
