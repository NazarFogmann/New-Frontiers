# Technical Research — Method, Environment and Sources

**Date:** 2026-12-13
**Phase:** 0

## 1. Evidence taxonomy

Every important claim in this documentation set carries one of these levels:

| Level | Meaning |
|---|---|
| **VERIFIED** | Confirmed by inspecting actual source code, class files or by executing a test in this environment. |
| **DOCUMENTED** | Stated by an authoritative source (official documentation, mod README, release metadata) but not independently exercised. |
| **INFERRED** | A reasoned architectural conclusion that still requires validation. |
| **UNKNOWN** | Insufficient evidence. |
| **BLOCKED** | Verification is impossible in the available environment. |

Source inspection used the actual repositories and release jars listed below. Runtime claims refer
only to the commands actually executed and logged in `PHASE_0_REPORT.md`.

## 2. Machine and toolchain (inspected)

| Item | Result | Evidence |
|---|---|---|
| OS | Windows 10 (build 19045), AMD64, 12 logical processors, 63.9 GB RAM | `OSVersion`, `Win32_ComputerSystem` |
| Java on PATH | Eclipse Temurin **21.0.12.1+1 (LTS)** | `java -version` |
| `JAVA_HOME` | `C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\` | environment |
| Gradle (global) | Not installed; not needed | `Get-Command gradle` failed |
| Gradle Wrapper | **9.2.1** downloaded and used by the build | `gradle/wrapper/gradle-wrapper.properties` |
| Git | 2.56.1.windows.1 | `git --version` |
| IDE | VS Code installed; no IntelliJ IDEA found | filesystem inspection |
| Minecraft launcher | Prism Launcher installed at `%APPDATA%\PrismLauncher` with a **1.21.1** instance on NeoForge **21.1.267** and a Java 21 runtime | `instances\1.21.1\mmc-pack.json` |
| Disk | `E:` 111.2 GB free at inspection | `Get-PSDrive` |
| Network | Maven, GitHub API and Gradle distributions reachable (HTTP 200) | `Invoke-WebRequest` |
| Existing project | Only `Designbible.md`; no source tree, no Git repository | directory listing |

No destructive system changes were made. Gradle was not installed globally; the wrapper is the
project's build entry point. No Java installation was necessary because JDK 21 was already present.

## 3. Sources inspected

| Source | Exact version / commit | URL | Licence | Use |
|---|---|---|---|---|
| NeoForge MDK (ModDevGradle) | `6440947d1b46d8eab8a29258ab3be4d3bbf43caf` | https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle | MIT template (`TEMPLATE_LICENSE.txt`) | Project skeleton, build configuration |
| NeoForge | **21.1.268** (1.21.1 line) | https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.268/ | LGPL-2.1 (NeoForge code) | API source inspection |
| Minecraft | **1.21.1** (NeoForm decompiled sources) | via ModDevGradle artifact `neoforge-21.1.268-sources.jar` | Mojang EULA / proprietary | API source inspection |
| Create | release **6.0.10**; dev branch `mc1.21.1/dev` at `1526635fb69afb525577c13479fd3a4ca90032fb` (mod_version 6.0.11) | https://github.com/Creators-of-Create/Create | Code MIT; assets All Rights Reserved | Train/railway research |
| Superb Warfare | release **0.8.9.2** (hotfix jar); branch `0.8.9.2-1.21` at `e0c2b27fb8bac4d6ae0708b1f0740ee5bf8dab10` | https://github.com/Mercurows/SuperbWarfare | README: code GPL-3.0, assets ARR (repository also contains LGPL text; see licensing doc) | Military integration research |
| Millénaire | `9b9607e87c37fd798680176beaadf76e251e6b58`, version 6.0.1, MC 1.7.10-era Forge source | https://github.com/Kinniken/Millenaire | **No licence file or headers found** | Design reference only |
| Modrinth API | live metadata, 2026-12-13 | https://api.modrinth.com/v2/ | API terms | Version/compatibility/licence data |

Create's `gradle.properties` on `mc1.21.1/dev` declares `minecraft_version=1.21.1`,
`neo_version=21.1.219`, `mod_version=6.0.11`. The published 6.0.10 jar was inspected directly with
`javap` to confirm the public members used in the integration design exist in the release.

## 4. Research findings (summary)

Detailed findings are in the specialised documents:

- `NEOFORGE_API_RESEARCH.md` — lifecycle, registries, events, SavedData, attachments, networking,
  configuration, reload listeners, structures, chunk tickets, game tests.
- `CREATE_INTEGRATION_RESEARCH.md` — the twelve required railway questions, with source evidence.
- `SUPERB_WARFARE_RESEARCH.md` — entities, weapons, vehicles, damage, teams, AI, public events,
  licensing.
- `MILLENAIRE_RESEARCH.md` — settlement progression, building plans, NPC records, trade and the
  chunk-loading anti-pattern.

Highest-impact conclusions:

1. **NeoForge 21.1.268 + Java 21 + Gradle 9.2.1 + ModDevGradle 2.0.150 is a working combination**
   (build PASS in this environment).
2. **SavedData is suitable as the authoritative settlement registry**, saved with NBT data version
   and (in NeoForge 21.1) atomic file replacement; it must be complemented by our own schema version
   and migrations.
3. **Create trains are persistent logical objects**, not entities, stored in the overworld
   `create_tracks` SavedData. They tick from the overworld level tick and continue when chunks are
   unloaded. Carriage *entities* are removed in inactive chunks. There is **no chunk loading along a
   route** in Create's train code.
4. **Create has no formal train API and no delivery events.** Integration must use public classes and
   poll state, and must verify physical cargo movement.
5. **Create station cargo handling is not a generic freight API.** Package ports provide automatic
   package transfer (with offline buffers), while bulk cargo relies on physical contraption
   inventories and logistics blocks.
6. **Superb Warfare is technically compatible with 1.21.1 NeoForge** (requires Kotlin for Forge and
   jarJars GeckoLib/Curios/SimpleBedrockModel), but its licence makes direct code reuse or bundling
   unsafe for an All-Rights-Reserved core.
7. **Millénaire force-loads village chunks** through Forge chunk tickets. This is explicitly an
   anti-pattern for New Frontiers and will not be reproduced.

## 5. Compatibility and test results observed in Phase 0

| Check | Result | Evidence location |
|---|---|---|
| `gradlew build` | **PASS** — BUILD SUCCESSFUL in 5m 30s | `docs/PHASE_0_REPORT.md`, build log |
| Dedicated server, no optional mods | **PASS** — `Done (4.760s)`, graceful stop, exit 0 | `logs/runserver.out` (see report) |
| Client launch, no optional mods | **PASS** — LWJGL + main menu, graceful window close, exit 0 | `logs/runclient.out` |
| Dedicated server with Create 6.0.10 | **PASS** — Create initialised, integration detected, graceful stop | `logs/runserver_create.out` |
| Dedicated server with Superb Warfare 0.8.9.2 + KotlinForForge 5.13.0 | see `PHASE_0_REPORT.md` | `logs/runserver_sw.out` |
| Physical Create train trip / cargo delivery | **NOT VERIFIED** — no world with assembled train and route was built in Phase 0 | — |
| Server restart with a Create train | **NOT VERIFIED** | — |

## 6. Open technical unknowns

| Unknown | Status | Planned resolution |
|---|---|---|
| Exact Create behaviour for a train crossing an unloaded station with a schedule condition | INFERRED from source; `StationUnloadedCondition` exists and waits for loading | Phase 8 controlled test |
| Bulk cargo loading/unloading automation without player-placed logistics | UNKNOWN | Phase 8 prototype and documentation |
| Whether `TrainCargoManager.getAllItems()` is initialized for a train whose carriage entity is unloaded | Source suggests it can throw `IllegalStateException` | Phase 8 test |
| Save size and load time at 10/50/100 settlements | UNKNOWN | Phase 9 profiling |
| Superb Warfare AI/vehicle control from a non-player faction | UNKNOWN | Phase 10 research |
| Long-term Create version drift (6.0.x → later) | RISK | Adapter isolation and version matrix |
