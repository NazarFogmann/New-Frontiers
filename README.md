# New Frontiers

An independent Minecraft mod for autonomous settlements, economy, diplomacy, infrastructure and
world simulation.

**Target platform:** Minecraft Java Edition 1.21.1 · NeoForge 21.1.x · Java 21

> **Phase 3 status:** political blocs, five cultural profiles, validated membership, data-driven
> definitions with safe reload, settlement/NPC identity validation and persistent bloc diplomacy are
> implemented. Preferences are metadata only; no trade/pricing/war mechanics exist.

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

## Debug commands

Commands require permission level 2 (console/op).

```text
/newfrontiers settlement create <name> <culture> <faction>
/newfrontiers settlement list
/newfrontiers settlement inspect <uuid>
/newfrontiers settlement delete <uuid>
```

Bare culture/faction values are normalised to the `newfrontiers` namespace, for example
`north_american` → `newfrontiers:north_american`; `newfrontiers:unassigned` is the explicit
placeholder. Creation uses the command source's dimension and block position, stage `camp` and
population `1`. Settlement data is stored in the overworld `SavedData`
`world/data/newfrontiers_world.dat`.

Phase 2 adds:

```text
/newfrontiers npc create <settlement-uuid> <name>
/newfrontiers npc list <settlement-uuid>
/newfrontiers npc inspect <npc-uuid>
/newfrontiers npc spawn <npc-uuid>
/newfrontiers npc reconcile <npc-uuid>
/newfrontiers npc delete <npc-uuid>

/newfrontiers stock list <settlement-uuid>
/newfrontiers stock inspect <settlement-uuid> <resource-id>
/newfrontiers stock add <settlement-uuid> <resource-id> <amount>
/newfrontiers stock remove <settlement-uuid> <resource-id> <amount>
/newfrontiers economy inspect <settlement-uuid>
```

`stock add/remove` are debug-only abstract-ledger operations; they never create or destroy physical
items. Spawning requires the NPC's home chunk to be loaded and never force-loads a chunk.

Phase 3 adds:

```text
/newfrontiers bloc list|inspect <bloc-id>
/newfrontiers culture list|inspect <culture-id>
/newfrontiers diplomacy list|inspect|set|adjust ...
/newfrontiers settlement identity <uuid>
/newfrontiers settlement setculture <uuid> <culture>
/newfrontiers npc identity <npc-uuid>
/newfrontiers diagnostics cultures|blocs|diplomacy|all
```

Settlement creation now accepts only a culture and derives its bloc; the legacy
`create <name> <culture> <faction>` form remains accepted but validates the explicit bloc.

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
- [`docs/PHASE_1_REPORT.md`](docs/PHASE_1_REPORT.md)
- [`docs/PHASE_2_REPORT.md`](docs/PHASE_2_REPORT.md)
- [`docs/NPC_SYSTEM.md`](docs/NPC_SYSTEM.md)
- [`docs/ECONOMY_AND_STOCK_LEDGER.md`](docs/ECONOMY_AND_STOCK_LEDGER.md)
- [`docs/POLITICAL_BLOCS.md`](docs/POLITICAL_BLOCS.md)
- [`docs/CULTURAL_PROFILES.md`](docs/CULTURAL_PROFILES.md)
- [`docs/DIPLOMACY_SYSTEM.md`](docs/DIPLOMACY_SYSTEM.md)

The project-specific Design Bible is [`Designbible.md`](Designbible.md) (v0.1, Russian). It was read
in full and is preserved unmodified.

## Licence

All Rights Reserved (placeholder). A final licence must be chosen before public distribution. See
[`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md).
