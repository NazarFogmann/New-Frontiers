# Dependency Matrix

**Date:** 2026-12-13

## 1. Required dependencies

| Component | Version | Why | Status |
|---|---|---|---|
| Minecraft Java Edition | **1.21.1** | Immutable target | Fixed |
| NeoForge | **21.1.268** (`[21.1.268,)` in metadata) | Mod loader / API | VERIFIED build + client + server |
| Java | **21** (Temurin 21.0.12.1+1) | Language/runtime | VERIFIED |
| Gradle Wrapper | **9.2.1** | Build | VERIFIED (`gradlew build`) |
| ModDevGradle | **2.0.150** | NeoForge build plugin | VERIFIED |
| Parchment | **2024.11.17** (MC 1.21.1) | Parameter names | VERIFIED (build) |

No global Gradle installation is required. `JAVA_HOME` points at the JDK 21 installation.

## 2. Mandatory project dependencies

New Frontiers is not supported as a standalone mod. The NeoForge metadata declares Create, Superb
Warfare and Kotlin for Forge as **required**. Missing any of them produces a load-time mandatory
dependency error; the core does not substitute fake implementations.

### 2.1 Create

| Property | Value |
|---|---|
| Version | **6.0.10** (`create-1.21.1-6.0.10.jar`) |
| Mod ID | `create` |
| Minecraft | 1.21.1 |
| NeoForge requirement | `[21.1.219,)` (tested on 21.1.268) |
| Declared range in New Frontiers | `[6.0.10,6.1.0)` |
| Required transitively | Flywheel, Ponder, Registrate - jarJar-bundled inside Create |
| Licence | Code MIT; assets All Rights Reserved (not bundled) |
| Required? | **YES** |
| Role | Physical construction machinery, kinetic farms, millstone processing |

Verified: dedicated server and client with Create 6.0.10; missing-Create launch rejected with
`Mod ID: 'create', Expected range: '[6.0.10,6.1.0)'`, `Actual version: '[MISSING]'`.
Physical construction and four farm definitions were exercised.

### 2.2 Superb Warfare

| Property | Value |
|---|---|
| Version | **0.8.9.2** hotfix (`superbwarfare-0.8.9.2-hotfix.jar`) |
| Mod ID | `superbwarfare` |
| Minecraft | 1.21.1 |
| NeoForge requirement | `[21.1.203,)` (tested on 21.1.268) |
| Loader | `kotlinforforge`, loader `[5.8.0,)` |
| Declared range in New Frontiers | `[0.8.9.2,0.9.0)` |
| JarJar-bundled | SimpleBedrockModel 2.5.1.1, GeckoLib 4.7.5, Curios 9.2.0, Cloth Config 15.0.140, Flywheel 1.0.6, Ponder 1.0.87, Rhino 1.8.1-SNAPSHOT |
| Licence | Code GPL-3.0 per README/metadata; assets ARR; repository also contains LGPL text (ambiguity) |
| Required? | **NO** since Phase 10 - `type="optional"` military integration (Phase 4-9 metadata previously marked it required; corrected in Phase 10 for safe absence fallback) |
| Phase 4 gameplay integration | **NONE** - Phase 4 adds no weapons/vehicles/AI |
| Phase 10 gameplay integration | Reflective adapter/event bridge for verified auto-aim turrets (`hpj_11`, `laser_tower`, `waveforce_tower`), real hit/death observation, supply-backed defense missions; see `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md` |
| Role | Optional military integration; no code or asset reuse; not bundled |

Verified: dedicated server and client with Superb Warfare 0.8.9.2 + KFF + Create. Missing-SW launch
was rejected in Phase 4 because metadata then marked SW required; after the Phase 10 metadata change
a dedicated server with the SW jar removed boots successfully, logs the optional integration as
absent, keeps core systems operational and refuses SW-requiring military actions with a clear
message (`docs/evidence/phase10_p01_server9_nosw.log`).

### 2.3 Kotlin for Forge

| Property | Value |
|---|---|
| Version | **5.13.0** (`kotlinforforge-5.13.0-all.jar`) |
| Mod ID | `kotlinforforge` |
| Role | Kotlin language/runtime provider required by the supported profile and by Superb Warfare |
| Declared range in New Frontiers | `[5.13.0,6.0.0)` |
| Licence | LGPL-2.1-only (not bundled) |
| Required? | **YES** |
| Gameplay content | None |

Verified: detected as `kotlinforforge 5.13.0` in the all-mandatory server/client; missing-KFF launch
rejected (also causing Superb Warfare to be unsupported, as expected by its loader requirement).

### 2.4 Millenaire

| Property | Value |
|---|---|
| Dependency | **None** |
| Purpose | Design reference only |
| Runtime use | Forbidden |
| Code/assets reuse | Forbidden (no licence found) |

## 3. Development and test environment

| Tool | Version | Status |
|---|---|---|
| Git | 2.56.1.windows.1 | Installed, repository initialized |
| JDK | Temurin 21.0.12.1+1 | Installed, `JAVA_HOME` set |
| VS Code | installed | Available |
| IntelliJ IDEA | not found | Not required |
| Prism Launcher | installed; instance `1.21.1` on NeoForge **21.1.267** with Java 21 runtime | Available for manual play tests |
| Dedicated test server | Gradle `runServer` (NeoForge 21.1.268) | Used for Phase 0 tests |
| Dev client | Gradle `runClient` | Used for Phase 0 test |

Prism's instance is separate from the dev environment. It currently contains client-side performance
mods (Sodium, Iris, Lithium, FerriteCore, ImmediatelyFast, Distant Horizons, CreateSky) and no
Create. It was not modified.

## 4. Tested combinations (Phase 0)

| # | Environment | Result | Log |
|---|---|---|---|
| 1 | `gradlew build` | **PASS** | build/console log |
| 2 | Dedicated server, no optional mods | **PASS** | `logs/runserver.out` |
| 3 | Client, no optional mods | **PASS** | `logs/runclient.out` |
| 4 | Dedicated server + Create 6.0.10 | **PASS** (load) | `logs/runserver_create.out` |
| 5 | Dedicated server + SW 0.8.9.2 + KFF 5.13.0 | **PASS** (load) | `logs/runserver_sw.out` |
| 6 | Dedicated server + Create + SW + KFF | **PASS** (load) | `logs/runserver_all.out` |
| 7 | Client + Create/SW | **NOT VERIFIED** | — |
| 8 | Physical train / cargo | **NOT VERIFIED** | — |
| 9 | Restart persistence with a train | **NOT VERIFIED** | — |

"PASS (load)" means the game reached `Done (...)`, the mod list was correct, New Frontiers logged
the integration status, and the server stopped without a crash. It does not mean gameplay features
were exercised.

## 4.1 Tested combinations (Phase 1)

| # | Environment | Result | Log |
|---|---|---|---|
| 1 | `gradlew build` | **PASS** | `evidence/phase1_build.log` |
| 2 | `gradlew test --rerun-tasks --no-build-cache` | **PASS** — 50 tests | `evidence/phase1_test.log` |
| 3 | Client, no optional mods | **PASS** | `evidence/phase1_client_final.log` |
| 4 | Dedicated server, no optional mods, create/list/inspect/delete | **PASS** | `evidence/phase1_server1.log`, `evidence/phase1_commands_run1.log` |
| 5 | Server restart; settlements reload | **PASS** | `evidence/phase1_server2.log`, `evidence/phase1_commands_restart.log` |
| 6 | Settlement at unloaded chunk (`execute if loaded` false) | **PASS** | same logs |
| 7 | Server with Create + SW + KFF, commands | **PASS (load + commands)** | `evidence/phase1_server_optional.log` |
| 8 | Future-schema refusal runtime | **NOT VERIFIED** | automated NBT test only |
| 9 | Scheduler with real settlement tasks | **NOT VERIFIED** | Phase 1 has no settlement task |

## 4.2 Tested combinations (Phase 2)

| # | Environment | Result | Log |
|---|---|---|---|
| 1 | Build + 90 automated tests | **PASS** | `evidence/build.log`, `evidence/phase2_test.log` |
| 2 | Client launch with NPC entity/renderer | **PASS** | `evidence/phase2_client.log` |
| 3 | Schema 1 → 2 migration on real Phase 1 world | **PASS** — 2 settlements, 2 economies, backup file | `evidence/phase2_server1.log` |
| 4 | NPC create/list/inspect/spawn twice | **PASS** — one entity, idempotent spawn | `evidence/phase2_runtime1.log` |
| 5 | Restart preserves NPC identity/link | **PASS** | `evidence/phase2_restart.log`, `evidence/phase2_offline.log` |
| 6 | Far chunk unload/reload | **PASS** — entity count 2→1→2, record alive, same link | `evidence/phase2_remaining.log`, `evidence/phase2_reload.log` |
| 7 | Orphan NPC entity without ID | **PASS** — discarded, count unchanged | `evidence/phase2_remaining.log` |
| 8 | Same-ID duplicate injection | see `PHASE_2_REPORT.md` | `evidence/phase2_death_duplicate.log` |
| 9 | Death state and no respawn | see `PHASE_2_REPORT.md` | `evidence/phase2_death_duplicate.log` |
| 10 | Abstract stock + production | **PASS** — 12 wheat → 9 wheat + 1 bread | `evidence/phase2_remaining.log` |
| 11 | No offline production | **PASS** — balances unchanged after downtime | `evidence/phase2_offline.log` |
| 12 | Optional Create + SW + KFF co-install | **PASS (load + commands)** | `evidence/phase2_optional_server.log`, `evidence/phase2_optional.log` |
| 13 | Physical inventory adapter with real stacks | **NOT VERIFIED** | no runtime inventory fixture |
| 14 | Physical↔abstract transfer bridge | **NOT IMPLEMENTED** | deliberately absent |

## 4.3 Tested combinations (Phase 3)

| # | Environment | Result | Log |
|---|---|---|---|
| 1 | Build + 104 automated tests | **PASS** | `evidence/phase3_build.log`, `evidence/phase3_test.log` |
| 2 | Client launch | **PASS** | `evidence/phase3_client.log` |
| 3 | Real schema 2→3 migration | **PASS** — 2 settlements, 3 NPCs, 2 economies, backup | `evidence/phase3_server1.log` |
| 4 | Bloc/culture definitions | **PASS** — 3/5 | `evidence/phase3_runtime.log` |
| 5 | Settlement/NPC identity | **PASS** | `evidence/phase3_runtime.log`, `phase3_restart.log` |
| 6 | Diplomacy set/adjust/reload | **PASS** — -25 → -15, persists reload/restart | `evidence/phase3_runtime.log`, `phase3_restart.log` |
| 7 | Invalid data-pack reload | **PASS** — rejected, previous registry retained | `evidence/phase3_reload_invalid.log` |
| 8 | Clean data-pack reload | **PASS** — 5 cultures, -15 relation | `evidence/phase3_reload_clean.log` |
| 9 | Culture change with/without NPCs | **PASS** — rejected with NPC; succeeds without | `evidence/phase3_runtime.log`, `phase3_culture.log` |
| 10 | Optional Create + SW + KFF | **PASS (load + commands)** | `evidence/phase3_optional_server.log` |

## 4.4 Tested combinations (Phase 4 Completion Pass — required profile)

| # | Environment | Result | Log |
|---|---|---|---|
| 1 | Clean unit tests | **PASS — 161 tests** | `evidence/phase4c_test.log` |
| 2 | GameTestServer | **PASS — 7/7** | `evidence/phase4c_gametest.log` |
| 3 | Full build | **PASS** | `evidence/phase4c_build.log` |
| 4 | Dedicated server — Create 6.0.10 + SW 0.8.9.2 + KFF 5.13.0 | **PASS** | `evidence/phase4c_server1.log` |
| 5 | Four farms built/operated/collected | **PASS** | `evidence/phase4c_farms.log` |
| 6 | Four-farm restart persistence | **PASS** | `evidence/phase4c_restart.log` |
| 7 | Client — Create + SW + KFF, schema 4 world | **PASS** | `evidence/phase4c_client.log` |
| 8 | Missing Create | **PASS — load rejected** | `evidence/phase4c_missing_create.log` |
| 9 | Missing Superb Warfare (Phase 4 profile, historical) | **PASS - load rejected** (superseded in Phase 10: SW optional and server boots without it; see `phase10_p01_server9_nosw.log`) | `evidence/phase4c_missing_sw.log` |
| 10 | Missing Kotlin for Forge | **PASS — load rejected** | `evidence/phase4c_missing_kff.log` |

## 5. Version policy

- Pin exact versions in `gradle.properties` and in this matrix.
- Update NeoForge only after re-running build + client + server tests.
- Update Create only after re-running the Phase 8 integration suite.
- Update Superb Warfare only after re-running the Phase 10 suite.
- Never widen `minecraft_version_range` without re-verification.
- Keep required integration ranges narrow; reject unsupported versions at load time.
- Record every upgrade in this document and in Git.

## 6. Known conflict risks

| Risk | Detail |
|---|---|
| Flywheel/Ponder duplication | Both Create and Superb Warfare jarJar Flywheel/Ponder. The dedicated server and client co-install with Create + SW + KFF passed. |
| Kotlin for Forge version | SW requires KFF; other Kotlin mods may pin different versions. |
| Create version drift | Kinetic internals are not a stable API; the reflective speed probe fails closed. |
| Create missing on an existing world | Unsupported; NeoForge rejects the load. Create blocks can disappear if a world is loaded without Create, so do not remove Create from a preserved save. |
| Java 21 only | No Java 17/22 support; the toolchain enforces 21. |


## Phase 11 dependency note

Phase 11 reuses Create 6.0.10 and Kotlin for Forge 5.13.0 as required profile dependencies and Superb Warfare 0.8.9.2 as an optional integration (reflective finished-item catalog ids, turret team bridge, ammo observation). No new dependency was added. Bloxelizer/Planet Minecraft/PhantomMarket assets are external local data only, not dependencies; the game runs with bundled original fallback definitions when no external datapack is installed. No-SW dedicated boot remains supported.
