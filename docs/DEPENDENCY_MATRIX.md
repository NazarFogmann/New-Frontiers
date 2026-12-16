# Dependency Matrix

**Status:** synchronized with the Settlement Generation 2.6 repository state (2026-12-16).
**Authoritative sources:** `gradle.properties`, `build.gradle`, `src/main/templates/META-INF/neoforge.mods.toml`.

## 1. Platform and build toolchain

| Component | Version | Requirement / metadata | Verified use |
|---|---|---|---|
| Minecraft Java Edition | **1.21.1** | `minecraft_version_range=[1.21.1]` (required `BOTH`) | Fixed target |
| NeoForge | **21.1.268** | `versionRange="[21.1.268,)"` (required `BOTH`) | Build, GameTests, dedicated server/client |
| Java | **21** | Gradle toolchain `VERSION_21` | Compile/runtime |
| Gradle Wrapper | **9.2.1** | Wrapper committed | Build |
| ModDevGradle | **2.0.150** | NeoForge build plugin | Build/GameTests |
| Parchment mappings | **2024.11.17** (MC 1.21.1) | Dev mappings only | Compile |
| JUnit Jupiter | 5.10.2 BOM | Test-only (`testImplementation`) | Unit tests |

No global Gradle installation is required; `JAVA_HOME` must point to JDK 21.

## 2. Runtime mod dependencies

| Component | Version / range | Metadata type | Role / New Frontiers boundary |
|---|---|---|---|
| Create | **6.0.10**; `[6.0.10,6.1.0)` | **required**, `side=BOTH`, ordering `AFTER` | Real trains/stations/schedules/packages and kinetic farms/machinery. New Frontiers plans/verifies through isolated adapters; does not bundle Create. |
| Kotlin for Forge | **5.13.0**; `[5.13.0,6.0.0)` | **required**, `side=BOTH`, ordering `AFTER` | Kotlin language/runtime provider for supported profile and Superb Warfare; no gameplay content; not bundled. |
| Superb Warfare | **0.8.9.2** hotfix; `[0.8.9.2,0.9.0)` | **required**, `side=BOTH`, ordering `AFTER` | Mandatory Generation 2.6 runtime dependency: real registered weapons/ammunition/projectiles and native firearm mechanics are used through isolated reflection/events; physical weapon/ammo IDs feed armories and NPC loadouts. No compile-time linking, no copied code/assets, not bundled. Hotfix jar SHA-256 `F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`. |

### 2.1 Superb Warfare failure / compatibility behavior

- `neoforge.mods.toml` declares `superbwarfare` with `type="required"` and range `[0.8.9.2,0.9.0)`;
  Create, Kotlin for Forge and Superb Warfare are all mandatory.
- **Without Superb Warfare or unsupported version:** NeoForge dependency sorting rejects server
  startup with `Missing or unsupported mandatory dependencies` (verified with real missing jar and
  metadata-only fake 0.8.9.1: `Actual version: [MISSING]` / `0.8.9.1`, expected `[0.8.9.2,0.9.0)`).
- **With metadata-satisfying SW 0.8.9.2 missing its API classes:** the server starts with
  `Armory compatibility disabled: ... ClassNotFoundException: com.atsuishio.superbwarfare.data.gun.GunData`
  and `armory status` reports `bridge=INIT_FAILED` (fail-closed diagnostic, no fabricated combat).
- **With actual Superb Warfare 0.8.9.2:** armory diagnostics report `bridge=ACTIVE (... firearm API
  verified)`; real native NPC Glock/AK/SVD/RPG fire, reload, physical ammo consumption, projectiles
  and damage are active; Phase 10/11 military adapters remain available.
- **Without Create or Kotlin for Forge:** NeoForge rejects loading with the mandatory dependency
  error; these are required by the supported profile and not substituted with fake implementations.

### 2.2 Superb Warfare licensing boundary

Superb Warfare code/licence signals are ambiguous (GPL-3.0 in README/metadata, LGPL text present,
assets All Rights Reserved). New Frontiers therefore uses only reflection/events:
`SuperbWarfareAdapter`, `ReflectiveSuperbWarfareAdapter`, `SuperbWarfareEventBridge` and the
Generation 2.6 armory bridge `SuperbWarfareGunBridge` (plus real runtime registry/capability
interaction). No SW classes are imported or linked at compile time, no SW jar is bundled, and no SW
code/assets are copied.
See `docs/LICENSING_AND_PROVENANCE.md` and `docs/SUPERB_WARFARE_RESEARCH.md`.

### 2.3 Optional/not runtime dependencies

- **Millénaire:** design reference only; no runtime dependency, no code/asset/data reuse.
- **Bloxelizer/Planet Minecraft/PhantomMarket schematics:** local external research data, not
  compile/runtime dependencies. The game runs with bundled original building fallback definitions
  when no external datapack is installed; external assets are not committed/bundled.
- **Prism Launcher / local client performance mods:** test environment tools only, not shipped.
- **WorldEdit 7.3.8 (optional, isolated research/adapter verification):** GPL-3.0-only upstream;
  never a build or required runtime dependency, never bundled in the New Frontiers JAR. The
  optional `WorldEditAdapter` uses reflection only and is absent-safe/version-gated/fail-safe. The
  sandbox jar and source notes remain under ignored
  `run/asset_pipeline/settlement_generation_2_4/external_research/`; see
  `docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`.
- **Xaero's Minimap 26.6.0 / World Map 1.47.0 (optional client-only display integration):**
  All Rights Reserved upstream; never build or required runtime dependencies, never bundled or
  copied. Client-only reflection/ASM adapters are exact-version gated and absent-safe; New
  Frontiers works without either mod. Local jars/notes remain under ignored
  `run/asset_pipeline/settlement_generation_2_5/external_research/`; see
  `docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`. WorldEdit 7.3.8 remains
  optional from 2.4.

## 3. Known compatibility notes and risks

| Risk | Current status / mitigation |
|---|---|
| Create internal API drift | Required range pinned `[6.0.10,6.1.0)`; reflective kinetic/rail adapters fail closed where possible; do not widen without re-verification |
| Flywheel/Ponder versions bundled by Create and SW | Co-install tested on dedicated server/client profile; monitor upgrades |
| Kotlin for Forge version mismatch | Required range `[5.13.0,6.0.0)`; SW also requires KFF |
| SW licence ambiguity | Reflective boundary only; no linking/copy/bundling; written clarification advisable before public distribution |
| SW version drift | Required range `[0.8.9.2,0.9.0)`; bridge validates exact API at init and fails closed (`INIT_FAILED`/`UNSUPPORTED_VERSION`) with diagnostic |
| SW turret AI targeting priority | SW prioritizes vanilla hostile mobs over NPC targets; New Frontiers supplies diplomacy teams/friendly-fire guards/target validation, not replacement AI |
| SW vehicle chunk keep-loaded behavior | SW itself may hold live vehicle chunks loaded; New Frontiers calls no force-loading API and treats unloaded chunks as unresolved |
| Removing Create from an existing world | Unsupported; blocks/systems requiring Create may disappear or fail; NeoForge rejects missing mandatory dependency |
| Java version | Java 21 only; toolchain enforces 21 |

## 4. Verification snapshot

- Final unit suite (Generation 2.6): **596 tests passed, 0 failed**; required GameTests **52/52
  passed** on final code; dev/release license validation **0 errors/0 warnings** and JAR
  inspection confirmed no bundled Create, Superb Warfare, Kotlin for Forge, WorldEdit, Xaero or
  other third-party classes/jars (see `docs/SETTLEMENT_GENERATION_2_6.md` and local evidence).
- Generation 2.5 optional client matrix: runtime-verified Xaero Minimap 26.6.0 markers/personal
  waypoint preservation and World Map 1.47.0 generated-border rendering/live refresh, plus
  no-Xaero, Minimap-only, World Map-only, both-mod, reconnect/restart and Nether separation; no
  Xaero/WorldEdit jars were added to the build/runtime dependency declarations.
- Clean clone from `phase-11-final` bundle: build passed, 466 unit tests passed, 44/44 GameTests
  passed after supplying local required mod jars in `run/mods/`; jar SHA-256 matched
  `9BBC6D89CB9F5536608F92A9D0E6EC82EC0EDBFE5D33298924B8B589AFF07F56`.
- Dedicated server with SW: market/regional/warfare scenarios and sourced-schematic construction
  verified (Phase 11); no-SW dedicated boot verified graceful fallback.
- Detailed local evidence/Phase 11 reports are intentionally retained locally and ignored by Git:
  `docs/evidence/phase11_*`, `docs/phases/PHASE_11_*`, `docs/assets/`.

## 5. Version policy

- Pin exact versions/ranges in `gradle.properties` and mod metadata.
- Re-run full build + unit tests + required GameTests + dedicated compatibility checks before
  widening Minecraft/NeoForge/Create/Superb Warfare/KFF ranges.
- Update this matrix and licensing/provenance documentation with any dependency change.


## 6. Generation 2.6 dependency verification snapshot

- Real profile: Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0,
  Superb Warfare 0.8.9.2 hotfix (`superbwarfare-0.8.9.2-hotfix.jar`). Dedicated server reported all
  three required dependencies detected and `Armory Super Warfare compatibility active: Superb
  Warfare 0.8.9.2 firearm API verified`; real client joined with Superb Warfare 0.8.9.2 loaded and
  no Xaero (minimap/worldmap absent).
- Negative tests in ignored sandbox: missing SW rejected, fake 0.8.9.1 rejected, fake 0.8.9.2
  without API classes started with explicit `bridge=INIT_FAILED` diagnostic. No SW jar/code/assets
  entered the New Frontiers JAR; final JAR inspection is recorded in local evidence.
