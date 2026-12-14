# New Frontiers

An independent Minecraft mod for autonomous settlements, economy, diplomacy, infrastructure and
world simulation.

**Target platform:** Minecraft Java Edition 1.21.1 · NeoForge 21.1.x · Java 21

> **Phase 8 status (PARTIALLY COMPLETE):** terrain-aware route planning, abstract construction funding,
> progressive real Create track construction, real station/rolling-stock assembly, real schedule
> execution, verified physical package delivery, real 90-degree Bezier curves, a two-carriage
> locomotive + freight wagon train, physical bridge/tunnel construction, bounded automatic station
> surveying, a versioned data-driven rolling-stock catalog, real Create schedule-conflict preservation,
> dedicated-server end-to-end delivery, restart-during-transit recovery, and curved route geometry/
> construction are implemented and verified. Remaining gaps: dedicated-server traversal of an
> automatically planned curved route and a P-shaped turnaround/return loop.
> Schema 10 is migrated and verified.
>
> **Phase 7 status (COMPLETE):** data-driven autonomous infrastructure with deterministic needs,
> deduplicated projects, bounded site selection, real local-container material accounting,
> conflict-safe administrative workers, physically placed road/storage/workshop structures, full
> post-construction validation and persistent operational records with verified waypoint/network
> integration. Schema 7 is migrated and verified. Bridges, railways, remote cargo, visible NPC
> builders and workshop production simulation are not implemented.
>
> **Phase 6 status (COMPLETE):** persistent transport-independent waypoints, directed/bidirectional
> network connections, deterministic Dijkstra route planning, logistics requests with a validated
> lifecycle and bounded expiry, and an empty transport-adapter boundary. Schema 6 is migrated and
> verified. Physical cargo, Create railway integration, caravans and NPC logistics are not
> implemented.
>
> **Phase 5 status (COMPLETE):** persistent diplomacy with symmetric relations, directional bloc
> reputation, structured agreements, trade-treaty permissions, diplomatic conflicts, multilateral
> alliances and bounded history. Schema 5 is live-migrated and verified. Physical trade delivery and
> military combat are not implemented.
>
> **Phase 4 status (COMPLETE):** data-driven building definitions, bounded site selection,
> needs-driven planning, persistent construction projects, staged physical construction from real
> containers, schema 4, and four live-verified Create faction farms (NWU, European, Chinese, Soviet)
> under the required Create + Superb Warfare + KFF profile. See
> `docs/PHASE4_COMPLETION_REPORT.md`.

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

Phase 4 adds:

```text
/newfrontiers building list
/newfrontiers building inspect <building-id>
/newfrontiers building validate <building-id>
/newfrontiers building place <building-id> <settlement-uuid>

/newfrontiers settlement plan <settlement-uuid> [building-id]
/newfrontiers settlement projects <settlement-uuid>

/newfrontiers construction status
/newfrontiers construction inspect <project-uuid>
/newfrontiers construction pause <project-uuid>
/newfrontiers construction resume <project-uuid>
/newfrontiers construction cancel <project-uuid>
/newfrontiers construction advance
/newfrontiers construction assign <project-uuid> <npc-uuid> [role]
/newfrontiers construction workers <project-uuid>
/newfrontiers construction release <assignment-uuid>

/newfrontiers farm list
/newfrontiers farm inspect <farm-uuid>
/newfrontiers farm collect <farm-uuid>
/newfrontiers farm monitor
```

`construction advance` and `stock add/remove` are explicitly debug commands. Construction consumes
real items from a container near the settlement centre; it never debits the abstract ledger or
fabricates items. Farms only report production when real output inventory grows.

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

Phase 5 adds:

```text
/newfrontiers diplomacy reputation list|inspect|set|adjust ...
/newfrontiers diplomacy agreement list|inspect|propose trade|propose alliance|accept|reject|terminate ...
/newfrontiers diplomacy trade inspect|check ...
/newfrontiers diplomacy conflict list|inspect|create|activate|ceasefire|resolve|terminate ...
/newfrontiers diplomacy alliance list|inspect|join|leave|dissolve ...
/newfrontiers diplomacy history [limit]
```

These are administrative diplomacy commands. Trade treaties are permission records only; no physical
goods are moved. Conflicts are diplomatic states, not combat. See `docs/PHASE5_DIPLOMACY.md`.

Phase 6 adds:

```text
/newfrontiers waypoint create|list|inspect|update|enable|disable|remove ...
/newfrontiers network connect|disconnect|list|inspect|enable|disable ...
/newfrontiers route find|inspect <source> <destination> [mode]
/newfrontiers logistics create|list|inspect|plan|cancel ...
```

These commands operate on logical records only. A planned route is not a shipment and is never
reported as a delivery. No cargo is moved and no Create train is involved. See
`docs/PHASE6_LOGISTICS.md`.

Phase 7 adds:

```text
/newfrontiers infrastructure list|inspect|validate|decommission|status
/newfrontiers infrastructure definition list|inspect <id>
/newfrontiers infrastructure need list|inspect <settlement> <category>|evaluate [limit]
/newfrontiers infrastructure project list|inspect|create|approve|pause|resume|cancel|retry|advance ...
/newfrontiers infrastructure worker list|assign|release ...
```

These commands operate on real project/material/block validation. A project is not marked complete
until its physical structure, required container and functional blocks have been validated. Workers
are administrative assignments; no visible NPC builder is simulated. See
`docs/PHASE7_INFRASTRUCTURE.md`.

Phase 8 adds:

```text
/newfrontiers railway train list|discover|inspect|register|release|validate ...
/newfrontiers railway station list|discover|inspect|register|unregister|validate|build ...
/newfrontiers railway route inspect <request>
/newfrontiers railway route plan <settlement> <source> <destination>
/newfrontiers railway route decision <decision>
/newfrontiers railway construction list|inspect|approve|fund|start|advance|validate|pause|resume|cancel|estimate ...
/newfrontiers railway crew list|create|assign|release ...
/newfrontiers railway rollingstock build <segment> <fromStart> <settlement> <name>
/newfrontiers railway rollingstock build-preset <segment> <fromStart> <settlement> <preset> <name>
/newfrontiers railway rollingstock presets
/newfrontiers railway station survey <settlement> <waypoint> <segment> <fromStart> <radius>
/newfrontiers railway station survey-build <survey> <name>
/newfrontiers railway station survey-list|survey-inspect ...
/newfrontiers railway scenario prepare|status|trackcheck|nodes ...
/newfrontiers railway dispatch list|inspect|create|poll|cancel ...
/newfrontiers railway cargo list|inspect|stage|poll ...
/newfrontiers railway reconcile <manifest>
```

Railway integration uses real Create trains/stations and real Create packages. A route or schedule is
not a delivery; destination package contents are verified. Required GameTests demonstrate a complete
real train delivery and autonomous construction of real track. See `docs/PHASE8_ARCHITECTURE.md`.

## Required dependencies

New Frontiers is **not supported as a standalone mod**. The supported profile requires:

- **Create 6.0.10** for physical construction machinery and Create-powered faction farms.
- **Superb Warfare 0.8.9.2** (`superbwarfare`) as a required project dependency. Phase 4 does not yet
  implement Superb Warfare gameplay mechanics.
- **Kotlin for Forge 5.13.0** (`kotlinforforge`) as the Kotlin language/runtime provider required by
  the profile and by Superb Warfare. It is not a gameplay-content mod.

Place all three jars in `run/mods/` for local testing. Do not commit mod jars. NeoForge will refuse to
load New Frontiers with a clear missing/unsupported mandatory dependency error if any is absent.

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
- [`docs/PHASE5_DIPLOMACY.md`](docs/PHASE5_DIPLOMACY.md)
- [`docs/PHASE6_LOGISTICS.md`](docs/PHASE6_LOGISTICS.md)
- [`docs/PHASE6_TEST_MATRIX.md`](docs/PHASE6_TEST_MATRIX.md)
- [`docs/PHASE6_REPORT.md`](docs/PHASE6_REPORT.md)
- [`docs/PHASE7_INFRASTRUCTURE.md`](docs/PHASE7_INFRASTRUCTURE.md)
- [`docs/PHASE7_TEST_MATRIX.md`](docs/PHASE7_TEST_MATRIX.md)
- [`docs/PHASE7_REPORT.md`](docs/PHASE7_REPORT.md)
- [`docs/research/PHASE8_CREATE_RAILWAY_API.md`](docs/research/PHASE8_CREATE_RAILWAY_API.md)
- [`docs/PHASE8_ARCHITECTURE.md`](docs/PHASE8_ARCHITECTURE.md)
- [`docs/PHASE8_PERSISTENCE.md`](docs/PHASE8_PERSISTENCE.md)
- [`docs/PHASE8_TEST_PLAN.md`](docs/PHASE8_TEST_PLAN.md)
- [`docs/PHASE8_FINAL_REPORT.md`](docs/PHASE8_FINAL_REPORT.md)

The project-specific Design Bible is [`Designbible.md`](Designbible.md) (v0.1, Russian). It was read
in full and is preserved unmodified.

## Licence

All Rights Reserved (placeholder). A final licence must be chosen before public distribution. See
[`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md).
