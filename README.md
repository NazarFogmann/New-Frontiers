# New Frontiers

An independent Minecraft mod for autonomous settlements, economy, diplomacy, infrastructure and
world simulation.

**Target platform:** Minecraft Java Edition 1.21.1 · NeoForge 21.1.x · Java 21

> **Phase 0 status:** research and foundation complete. The mod currently contains only a verified
> entry point, configuration, server lifecycle hooks, a server-only simulation clock and optional
> integration detection. No settlement, NPC, economy, construction, diplomacy or railway gameplay is
> implemented yet.

## Requirements

- JDK 21 (`JAVA_HOME` set)
- No global Gradle installation is required; use the wrapper

## Build

```powershell
.\gradlew.bat build
```

The mod jar is written to `build/libs/newfrontiers-0.1.0.jar`.

## Run

```powershell
.\gradlew.bat runClient
.\gradlew.bat runServer
```

The first server run creates `run/eula.txt`; set `eula=true` to accept Mojang's EULA. The `run/`
directory is ignored by Git.

## Optional mods

Neither Create nor Superb Warfare is required.

- **Create 6.0.10** enables physical railway freight research/integration (Phase 8). Without it,
  railway transport is unavailable by design; no virtual trains exist.
- **Superb Warfare 0.8.9.2** (plus Kotlin for Forge) enables optional military integration (Phase 10).
  Without it, all core systems continue.

Place optional jars in `run/mods/` for local testing. Do not commit mod jars.

## Documentation

Start with:

- [`docs/PROJECT_OVERVIEW.md`](docs/PROJECT_OVERVIEW.md)
- [`docs/DESIGN_CONSTRAINTS.md`](docs/DESIGN_CONSTRAINTS.md)
- [`docs/TECHNICAL_RESEARCH.md`](docs/TECHNICAL_RESEARCH.md)
- [`docs/CREATE_INTEGRATION_RESEARCH.md`](docs/CREATE_INTEGRATION_RESEARCH.md)
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- [`docs/PERSISTENCE_AND_SIMULATION.md`](docs/PERSISTENCE_AND_SIMULATION.md)
- [`docs/ROADMAP.md`](docs/ROADMAP.md)
- [`docs/PHASE_0_REPORT.md`](docs/PHASE_0_REPORT.md)

The project-specific Design Bible is [`Designbible.md`](Designbible.md) (v0.1, Russian). It was read
in full and is preserved unmodified.

## Licence

All Rights Reserved (placeholder). A final licence must be chosen before public distribution. See
[`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md).
