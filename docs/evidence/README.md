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

Notes:

- Timestamps are local machine time.
- Logs contain absolute local paths from the development environment.
- Mod jars are not committed; they were downloaded from Modrinth only for the tests and then removed
  from `run/mods`.
- The logs prove process startup/shutdown and mod loading. They do **not** prove physical train
  operation, cargo delivery or combat behaviour.
