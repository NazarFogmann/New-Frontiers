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

Notes:

- Timestamps are local machine time.
- Logs contain absolute local paths from the development environment.
- Mod jars are not committed; they were downloaded from Modrinth only for the tests and then removed
  from `run/mods`.
- The logs prove process startup/shutdown and mod loading. They do **not** prove physical train
  operation, cargo delivery or combat behaviour.
