# Phase 0 Report — Research, Environment Setup & Technical Foundation

> **Historical Phase 0 report — licensing state at the time was MIT.** This historical report records the Phase 0 licensing decision (MIT) and research; MIT is superseded by the 2026-12-16 migration to GPL-3.0-or-later for original source and CC-BY-SA-4.0 for original creative assets. See `docs/LICENSING_AND_PROVENANCE.md` and `docs/audits/LICENSE_MIGRATION_AUDIT.md` for current policy. Third-party license notes here remain third-party facts, not project policy.

**Date:** 2026-12-13
**Overall status:** **COMPLETE** (with explicitly listed optional behaviours not verified)

## 1. Summary

### Accomplished

- Inspected the machine, toolchain, Prism Launcher installation and empty project directory.
- Located and read the complete Design Bible (`Designbible.md`, v0.1, 986 lines) before making
  architectural decisions. It remains unmodified.
- Verified NeoForge **21.1.268** for Minecraft **1.21.1**, Java **21**, Gradle Wrapper **9.2.1**.
- Created a minimal, buildable NeoForge mod from the official MDK: entry point, config, server
  lifecycle, server-only simulation clock, optional-integration detection, package skeleton.
- Researched NeoForge APIs from source, Create 6.0.10 from source and released bytecode, Superb
  Warfare 0.8.9.2 from source and metadata, and Millénaire from its public repository.
- Produced architecture, persistence/simulation, dependency, licensing and roadmap documentation.
- Executed and logged: clean build, client launch, dedicated server, server with Create, server with
  Superb Warfare, server with both.
- Initialised Git, created meaningful commits, tagged the phase, created and verified a Git bundle
  backup.

### Not finished / not verified

| Item | Status | Reason |
|---|---|---|
| Actual Create train trip with cargo | **NOT VERIFIED** | No test world with assembled train, stations and route was built in Phase 0 |
| Create train behaviour across server restart | **NOT VERIFIED** | Requires the above |
| Superb Warfare weapons/vehicles/AI in play | **NOT VERIFIED** | Load-time compatibility only |
| Client co-install with Create + SW | **NOT VERIFIED** | Only dedicated server co-install tested |
| Modern Millénaire source/licence | **BLOCKED** | Only the 1.7.10-era public repository was found |
| Final project licence | **RESOLVED (2026-12-15)** | MIT License adopted for original New Frontiers materials (`LICENSE`, `mod_license=MIT`); this Phase 0 report originally recorded the MDK placeholder before the decision |
| Client with optional mods | **NOT VERIFIED** | Not required for Phase 0 foundation |

## 2. Environment

| Item | Value |
|---|---|
| OS | Windows 10 build 19045, AMD64, 12 logical processors, 63.9 GB RAM |
| Java | Eclipse Temurin **21.0.12.1+1 (LTS)**, `JAVA_HOME` set |
| Gradle | Wrapper **9.2.1** (no global Gradle) |
| Git | 2.56.1.windows.1 |
| IDE | VS Code; no IntelliJ IDEA |
| Minecraft launcher | Prism Launcher, instance `1.21.1`, NeoForge **21.1.267**, Java 21 runtime |
| Disk | `E:` 111.2 GB free at inspection |
| Network | NeoForge Maven, GitHub, Modrinth, Gradle distributions reachable |
| Tooling | ModDevGradle 2.0.150, Parchment 2024.11.17 |

No destructive system changes were required. No new JDK install was needed.

## 3. Research findings

### NeoForge (verified)

- Mod entry via `@Mod` with `IEventBus`/`ModContainer` constructor injection.
- Server lifecycle events (`ServerStartingEvent`, `ServerStartedEvent`, `ServerStoppingEvent`,
  `ServerStoppedEvent`) and `ServerTickEvent.Post`.
- `DeferredRegister`, `SavedData` with atomic write support, data attachments, `RegisterPayloadHandlersEvent`,
  `AddReloadListenerEvent`, `StructureTemplate`, NeoForge `TicketController`, chunk load/unload events,
  game-test support.
- Full details and signatures: `docs/NEOFORGE_API_RESEARCH.md`.

### Create (verified)

- Trains are persistent logical objects in the overworld `create_tracks` SavedData, keyed by UUID,
  not entities.
- Trains tick once per server tick from the overworld and continue through unloaded chunks.
- Carriage entities are removed in inactive chunks; Create does **not** ticket chunks along a route.
- Schedules, navigation and current station are persisted and restored.
- Stations are persisted graph points; live block-entity state requires a loaded chunk.
- No formal train API and no delivery events. Public implementation classes can be read/driven, but
  must be isolated and version-pinned.
- Package ports can move real package items with offline buffers; bulk cargo uses contraption
  inventories and physical logistics, not a station bulk API.
- Full twelve-question analysis: `docs/CREATE_INTEGRATION_RESEARCH.md`.

### Superb Warfare (verified for load-time)

- 0.8.9.2 supports 1.21.1 NeoForge 21.1.203+ and requires Kotlin for Forge.
- JarJars GeckoLib, Curios, SimpleBedrockModel, Cloth Config, Flywheel and Ponder.
- Public event API: `ShootEvent`, `ProjectileHitEvent`, `PreKillEvent`, data load events.
- Uses vanilla scoreboard teams for friend/foe; vehicles are standard entities; AI is player-centric.
- Licence conflict: README/metadata say GPL-3.0 code with ARR assets, but the repository also
  contains LGPL text. No code reuse or bundling is permitted under the current project stance.
- Details: `docs/SUPERB_WARFARE_RESEARCH.md`.

### Millénaire (design reference)

- Public repository contains version 6.0.1 for the 1.7.10-era Forge API.
- Data-driven cultures, village types, layered building plans, weighted projects, durable villager
  records and shop-based trade.
- **Anti-pattern found:** Forge chunk tickets force-load town-hall chunks and `forcePreload()` loads
  chunks around players. New Frontiers explicitly rejects this.
- **No licence file or headers found**; parts of the source appear decompiled. No reuse.
- Details: `docs/MILLENAIRE_RESEARCH.md`.

### Licensing and provenance

- Create: code MIT, assets All Rights Reserved.
- Superb Warfare: GPL-3.0 code (ambiguous LGPL text also present), ARR assets.
- Millénaire: no licence found.
- New Frontiers: original project materials are now licensed under the MIT License (root `LICENSE`,
  `mod_license=MIT`); third-party dependencies and external assets retain their own terms. This
  Phase 0 report originally recorded the MDK placeholder before the license decision.
- No third-party code or assets were copied; mod jars are not committed or bundled.
- Details: `docs/LICENSING_AND_PROVENANCE.md`.

## 4. Architecture

- Single Gradle module with package-level domain boundaries (`core`, `settlement`, `npc`, `culture`,
  `economy`, `construction`, `logistics`, `diplomacy`, `integration`).
- Server-authoritative state; clients display only.
- Authoritative settlement/NPC/economy registry in an overworld `SavedData`, versioned and migrated.
- Per-entity projection data via data attachments; active entities never own the state.
- Server-only `SimulationClock`; no persisted absolute game time for progress; no offline catch-up.
- Hybrid tiers: ACTIVE (physical), BACKGROUND (compact), DORMANT (slower, still online-time only).
- Budgeted, event-driven scheduler with bounded queues and no permanent chunk loading.
- Optional integrations behind interfaces and null objects, loaded only when the mod is present.
- Railway freight executed only by real Create trains; road caravans may be abstract when distant.
- Full design: `docs/ARCHITECTURE.md`, `docs/PERSISTENCE_AND_SIMULATION.md`.

## 5. Verification

| # | Test | Exact procedure | Actual result | Status | Log |
|---|---|---|---|---|---|
| 1 | Clean build | `.\gradlew.bat build --stacktrace` in `E:\New Frontiers` | `BUILD SUCCESSFUL in 5m 30s`; jar produced (10,484 bytes) | **PASS** | `docs/evidence/build.log` |
| 2 | Dedicated server, no optional mods | `gradlew.bat runServer --console=plain`; stopped via RCON `stop` | `Done (4.760s)`; mod attach log; integrations absent; clean save and exit 0 | **PASS** | `docs/evidence/runserver_no_optional.log` |
| 3 | Client, no optional mods | `gradlew.bat runClient --console=plain`; window closed normally | LWJGL 3.3.3, main menu reached, `Stopping!`, exit 0 | **PASS** | `docs/evidence/runclient_no_optional.log` |
| 4 | Dedicated server + Create 6.0.10 | Place Create jar in `run/mods`; `runServer`; RCON stop | `Create 6.0.10 initializing`; `Optional integration detected: create 6.0.10`; `Done (1.103s)`; exit 0 | **PASS (load)** | `docs/evidence/runserver_create.log` |
| 5 | Dedicated server + Superb Warfare 0.8.9.2 + KFF 5.13.0 | Place SW + KFF jars; `runServer`; RCON stop | SW banner; `Optional integration detected: superbwarfare 0.8.9.2`; `Done (1.318s)`; exit 0 | **PASS (load)** | `docs/evidence/runserver_superbwarfare.log` |
| 6 | Dedicated server + Create + SW + KFF | All three jars; `runServer`; RCON stop | Both integrations detected; `Done (1.043s)`; exit 0 | **PASS (load)** | `docs/evidence/runserver_all_optional.log` |
| 7 | Physical Create train trip | Build stations/train/route in a test world | Not attempted | **NOT VERIFIED** | — |
| 8 | Cargo loading/unloading/delivery | Requires #7 | Not attempted | **NOT VERIFIED** | — |
| 9 | Train persistence across restart | Requires #7 | Not attempted | **NOT VERIFIED** | — |
| 10 | Client with Create/SW | Launch client with mods | Not attempted | **NOT VERIFIED** | — |

Notes:

- "PASS (load)" means the server started, the mod list was correct, New Frontiers logged the
  integration status, and the server stopped without a crash. It does **not** mean the mod's
  gameplay features were exercised.
- The first server run downloaded 3,890 Minecraft assets, which dominates its wall-clock time; the
  server itself reached `Done` in 4.760 s.
- RCON was used only to send a graceful `stop`. One early stop attempt used a malformed packet and
  was retried; the successful stops are visible in the logs.

## 6. Repository

| Item | Value |
|---|---|
| Repository path | `E:\New Frontiers` |
| Starting HEAD | **none** — no Git repository existed |
| Phase 0 foundation commit | `edc23f117d9922ad673463e876d9fe59399b302c` |
| Final HEAD | The commit that contains this report, tagged **`phase-0-final`** (exact hash in the Phase 0 final message and `git rev-parse HEAD`) |
| Commit description | Phase 0: verified NeoForge 1.21.1 foundation, research and documentation |
| Backup | `E:\New Frontiers Backups\phase0\newfrontiers-phase0.bundle` |
| Backup verification | `git bundle verify`, then clone to a temporary directory and compare `HEAD` with `phase-0-final` |
| Working tree | Clean at phase end; `run/`, `build/`, `.gradle/` are ignored |

User-owned file `Designbible.md` was preserved unchanged and committed as project input.
SHA-256: `A82FE27F38D61D0110FE7600369E7E81D58B842DDF2D917036DDDD034D7EC612`.

## 7. Known limitations and risks

1. Create integration relies on public implementation classes, not a stable API. Version pinning and
   an isolated adapter are mandatory.
2. There is no Create cargo API for bulk freight; Phase 8 must prototype package and physical
   logistics models.
3. Training/vehicle control by NPCs in Superb Warfare is unverified and may require custom AI.
4. Superb Warfare's GPL/A_RR licensing must be resolved before deep integration.
5. Performance at 10/50/100 settlements is designed for but not measured.
6. The project licence is undecided.
7. Modern Millénaire source/licence could not be obtained; only the older public repository was
   inspected.

## 8. Next phase plan (Phase 1 — Settlement Prototype)

Deliverables:

1. `NewFrontiersWorldData extends SavedData` with `schemaVersion = 1` in the overworld.
2. `SettlementRecord` (UUID, name, culture/bloc placeholder, dimension, center, stage, population,
   founded tick) serialized with Codecs/NBT.
3. A `PersistenceService` that loads, validates, marks dirty and refuses newer schema versions.
4. A minimal `SimulationScheduler` skeleton (budgeted, due-tick queue) used by settlement updates.
5. Debug commands: `/newfrontiers settlement create <name>`, `list`, `inspect <uuid>`, `delete`.
6. Tests: unit test for record round-trip; dedicated server test creating two settlements,
   stopping, restarting and verifying both; a test that an unknown schema version is refused.
7. Documentation update and a Phase 1 report.

Explicitly out of scope: NPC entities, economy, construction, diplomacy, roads, trains.

Acceptance:

- build and both launch tests still pass with and without optional mods;
- settlements survive restart and chunk unload;
- no world-state access off the server thread;
- no permanent chunk loading;
- honest PASS/FAIL/BLOCKED report with logs.

Phase 1 will not begin until the user explicitly requests it.
