# License Migration Audit — New Frontiers

**Audit date:** 2026-12-16
**Repository:** `E:\New Frontiers`
**Baseline branch / HEAD:** `main` / `26c6c17ede3ff998cca307edee2e1be6c63762a8`
**Worktree at audit start:** clean (`git status --short` empty)
**Pre-migration backup:** `E:\New Frontiers Backups\license_migration\newfrontiers-pre-license-migration-20261216-025643.bundle`

## 1. Previous licensing state

- Root `LICENSE` contained the MIT License with `Copyright (c) 2026 New Frontiers contributors`.
- `gradle.properties` declared `mod_license=MIT`; `build.gradle` substituted that value into
  `src/main/templates/META-INF/neoforge.mods.toml` (`license="${mod_license}"`).
- `README.md`, `docs/LICENSING_AND_PROVENANCE.md`, and historical phase documents described MIT for
  original New Frontiers materials.
- No root `LICENSE-ASSETS`, `NOTICE`, `THIRD_PARTY_NOTICES.md`, `LICENSES/`, or REUSE metadata
  existed. The existing mod JAR contained only classes, resources, manifest and generated
  `META-INF/neoforge.mods.toml` (which contained `license="MIT"`); it did **not** contain any
  license or notice file.
- `TEMPLATE_LICENSE.txt` is the NeoForged MDK template MIT notice (third-party template file);
  `gradlew`, `gradlew.bat` and `gradle/wrapper/*` carry upstream Apache-2.0 notices and are not
  project-owned files to relicense.
- Existing provenance records stated that no third-party code or adopted third-party assets were
  coded/bundled into the project; external schematics were researched locally and excluded from Git.
- External dependency/licensing research records existed in `docs/LICENSING_AND_PROVENANCE.md`,
  `docs/TECHNICAL_RESEARCH.md`, `docs/DEPENDENCY_MATRIX.md`, `docs/phase4/THIRD_PARTY_CREDITS.md`,
  `docs/PHASE4_SCHEMATIC_PROVENANCE.md`, `docs/PHASE4_SCHEMATIC_CANDIDATES.md` and phase reports.

## 2. New intended licensing state

| Material category | License | SPDX identifier | Scope |
|---|---|---|---|
| Original project source code | GNU General Public License v3.0 or later | `GPL-3.0-or-later` | Java sources, tests, Python tools, project build/configuration scripts |
| Original project creative assets | Creative Commons Attribution-ShareAlike 4.0 International | `CC-BY-SA-4.0` | Original building schematics (JSON building definitions) and original structure templates (`.nbt`), plus original project-owned creative documentation/assets where appropriate |
| Third-party dependencies/materials | Upstream licenses unchanged | N/A | Minecraft, NeoForge, Create, Kotlin for Forge, Superb Warfare, Gradle wrapper, MDK template, JUnit, mappings, research-only external assets |
| Materials with unresolved rights | Not placed in public distributions | N/A | Quarantined local-only research downloads and unknown-license items |

Copyright attribution for original project materials: `Copyright (c) 2026 New Frontiers contributors`
(the established contributor identity already used by the MIT `LICENSE` and mod metadata). No
individual legal name, third-party authorship, or ownership over third-party content is claimed.

## 3. Repository-wide licensing inventory

Tracked files at audit baseline: **838** (`git ls-files`).

| Category | Count | Paths / examples | Classification | Current metadata |
|---|---:|---|---|---|
| Original Java source | 302 | `src/main/java/com/newfrontiers/**/*.java` | GPL-3.0-or-later | No SPDX headers yet |
| Original Java tests | 78 | `src/test/java/com/newfrontiers/**/*.java` | GPL-3.0-or-later | No SPDX headers yet |
| Original Python tool | 1 | `tools/schematic_convert.py` | GPL-3.0-or-later | No SPDX header yet |
| Original build/config | 4 | `build.gradle`, `settings.gradle`, `gradle.properties`, `src/main/templates/META-INF/neoforge.mods.toml` | GPL-3.0-or-later | `mod_license=MIT` currently |
| Original building schematics | 15 | `src/main/resources/data/newfrontiers/buildings/*.json` | CC-BY-SA-4.0 (original creative building structure assets; metadata interleaved) | One carries stale `source_license: MIT` field |
| Original structure templates | 4 | `src/main/resources/data/newfrontiers/structure/{empty,gametest_large_empty,railway_curve_large,railway_platform}.nbt` | CC-BY-SA-4.0 (project-generated original GameTest templates) | Binary NBT; no metadata |
| Functional game data | 14 | `src/main/resources/data/newfrontiers/{blocs,cultures,diplomacy,infrastructure,market,railway}/*.json` | GPL-3.0-or-later (functional data/config, not artwork) | No headers possible in JSON |
| Documentation / policy | 65 `.md` docs | `README.md`, `Designbible.md`, `docs/**/*.md` | CC-BY-SA-4.0 for project documentation; third-party quotations/facts retain their terms | Some active docs still state MIT |
| Tracked evidence logs | 341 (`321 .log` + `20 .txt`) | `docs/evidence/**` | CC-BY-SA-4.0 project-generated evidence (not third-party assets) | No JSON comments; project test logs |
| Root project config/runtime files | 8 | `.gitattributes`, `.gitignore`, `banned-ips.json`, `banned-players.json`, `ops.json`, `server.properties`, `usercache.json`, `whitelist.json` | GPL-3.0-or-later project config/runtime files | No project SPDX metadata |
| Root license/notice file | 1 | `LICENSE` | GPL-3.0-or-later (was MIT) | Replaced by full GPL-3.0 + notice |
| Third-party wrapper/binaries | 4 | `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties` | Apache-2.0 (Gradle wrapper; upstream notices retained) | Existing upstream headers in scripts; binary has no header |
| Third-party template | 1 | `TEMPLATE_LICENSE.txt` | MIT (NeoForged MDK template, `Copyright (c) 2023 NeoForged project`) | Upstream notice preserved |
| Images / models / sounds | 0 | — | — | No tracked textures, models, illustrations or sounds in the repository at audit time |

### Original project-owned materials

- All Java source/test files under `src/main/java` and `src/test/java` were created for New
  Frontiers; prior provenance records state no third-party source code was copied into
  `src/main/java/com/newfrontiers`.
- Python schematic converter `tools/schematic_convert.py` is project-authored tooling.
- Original JSON building definitions under `data/newfrontiers/buildings/` are original project
  blueprints (including `gen_shared_port_warehouse.json`, generated by the project's own asset
  pipeline from `nf_shared_port_warehouse.nbt`; `source_license` field must be updated from old MIT
  to current CC-BY-SA-4.0 policy).
- Original NBT test templates: `empty.nbt` (Phase 4 self-generated 3×3×3 air), `gametest_large_empty.nbt`
  (16×8×16 empty), `railway_curve_large.nbt` (48×8×48 generated railway curve test terrain),
  `railway_platform.nbt` (24×8×16 generated railway test platform); commit history and provenance
  records identify them as project-generated test fixtures, not third-party schematics.
- Original project-authored documentation, evidence logs, tests, and build modifications. The
  `Designbible.md` project input is preserved unmodified as project documentation and will be
  covered by metadata without rewriting its content.

### Third-party materials and dependencies (not relicensed)

| Component | Version / range | Declared / observed license | Use and redistribution status |
|---|---|---|---|
| Minecraft Java Edition | 1.21.1 | Mojang proprietary terms / EULA | Required platform; not redistributed by repository/JAR |
| NeoForge | 21.1.268 | NeoForge project terms (LGPL-2.1 recorded in project research; verify upstream notices for any public binary distribution) | Required loader/API; not bundled in project JAR |
| Create | 6.0.10 | Jar metadata: `license = "Read attached LICENSE.md"`; project research: code MIT, assets All Rights Reserved | Required runtime mod; not bundled, no code/assets copied; only registry ids and narrow reflective speed probe |
| Kotlin for Forge | 5.13.0 | LGPL-2.1-only recorded in project research | Required Kotlin runtime provider; not bundled |
| Superb Warfare | 0.8.9.2-hotfix | Jar metadata: `GNU General Public License v3.0`; research also notes LGPL text present and assets All Rights Reserved | Optional reflective integration only; no compile-time classes, code/assets copied or bundled; ambiguity documented, not resolved by this project |
| ModDevGradle / NeoForge MDK | plugin 2.0.150 / template | Build plugin/templates; NeoForged MDK template MIT notice in `TEMPLATE_LICENSE.txt` | Build-time tooling/template; not shipped in mod JAR |
| Gradle wrapper | 9.2.1 / wrapper files | Apache-2.0 (headers in `gradlew`, `gradlew.bat`) | Build tooling; wrapper files tracked, not shipped in mod JAR |
| Parchment mappings | 2024.11.17 (MC 1.21.1) | Upstream terms not reassessed in project records | Development mappings only; not shipped |
| JUnit Jupiter / Platform | 5.10.2 BOM | Test-only dependency; own upstream license (EPL-2.0 upstream); not redistributed | Test classpath only |
| Create transitive libs (Flywheel/Ponder/Registrate) | as bundled by Create 6.0.10 | Provided by Create at runtime; not redistributed | Runtime external dependency only |
| Superb Warfare transitive libs (GeckoLib, Curios, SimpleBedrockModel, etc.) | as bundled by SW 0.8.9.2 | Provided by SW at runtime; not redistributed | Runtime external dependency only |
| CreateMod.com / Bread Farm research download | creator Utterlydisappointed | Not stated; site ToS says user content remains creator's property; redistribution unknown | Local-only research download, not in Git/JAR; quarantined |
| Phase 11 external schematics (Bloxelizer, Planet Minecraft, PhantomMarket) | local research | No explicit redistribution grant; creators retain rights; PhantomMarket prohibits use without permission | Local-only downloaded/converted files under ignored paths; **not** in Git/JAR; quarantined |
| Millénaire | v6.0.1 / `9b9607e8` | No license file/headers found in inspected repo | Design reference only; no code/assets/data reused |

### Unclear or unresolved license materials

- **Superb Warfare:** upstream license signals conflict (jar/README GPL-3.0 vs repository LGPL text)
  and assets are All Rights Reserved. Project policy remains: reflective integration only, no
  code/assets bundled or copied, no relicense. Upstream clarification is still advisable before
  redistributing any combined binary. It is not included in the project JAR.
- **External research schematics:** Bread Farm and Phase 11 sourced builds have no redistribution
  permission in project records. They remain local-only/ignored and must stay out of public
  distributions. `tools/schematic_convert.py` defaults `--license-status` to "not verified;
  external local asset only" and external datapack definitions remain excluded from the repository.
- **Parchment/ModDevGradle/NeoForge/Minecraft binary distribution terms:** not re-assessed legally
  here; project does not redistribute Minecraft/NeoForge/Create/SW/KFF jars or assets. Official
  compiled binary distribution, if any, must comply with upstream terms and notices; this audit
  does not claim legal compatibility beyond documented upstream signals.

## 4. Conflicts and compatibility concerns

1. **Active stale MIT declarations:** `LICENSE`, `README.md`, `docs/LICENSING_AND_PROVENANCE.md`,
   `gradle.properties` (`mod_license=MIT`), `docs/phase4/THIRD_PARTY_CREDITS.md`, historical
   `docs/PHASE_0_REPORT.md`, and one building JSON `source_license` field contradict the new policy
   and must be migrated or explicitly marked historical.
2. **Wrong third-party relicensing risk:** Do not add project MIT/GPL/CC headers to Gradle wrapper
   files, `TEMPLATE_LICENSE.txt`, or any copied upstream asset. Preserve `TEMPLATE_LICENSE.txt`;
   record wrapper/license/template files as third-party in metadata/notices.
3. **GPL boundary with third-party runtime mods:** GPL-3.0-or-later applies only to original New
   Frontiers source; external runtime mods/dependencies are not relicensed. The project JAR bundles
   no third-party code/jars (verified baseline jar: only project classes/resources + mods.toml;
   `jarJar` no source).
4. **Asset vs functional data:** building schematics are original creative building assets and
   will be marked CC-BY-SA-4.0; functional JSON config and build/source code remain
   GPL-3.0-or-later. This avoids incorrectly treating functional data as artwork.
5. **Packaging:** baseline JAR lacks license/third-party notices. `processResources` must package
   `LICENSE`, `LICENSE-ASSETS`, `NOTICE`, `THIRD_PARTY_NOTICES.md`, asset attribution and official
   license texts; validation must reject missing files and unknown-license assets.
6. **Historical MIT records:** old phase reports/policy references are historical; keep them for
   history only with clear superseded banners/current-policy pointers, not active contradictory policy.

## 5. Required actions

1. Install complete official GPL-3.0 text as root `LICENSE` with clear `GPL-3.0-or-later` notice;
   create `LICENSE-ASSETS` with complete CC-BY-SA-4.0 legal code and clear project asset coverage;
   add official texts under `LICENSES/`.
2. Add `SPDX-License-Identifier: GPL-3.0-or-later` + copyright headers to all original Java files
   and `tools/schematic_convert.py` (and project build/config scripts where valid);
   create REUSE-compatible `REUSE.toml` mapping for binary/JSON/docs/resources/third-party files.
3. Update `gradle.properties` (`mod_license=GPL-3.0-or-later` and comment), update template wording
   if needed, and update `README.md` licensing section with all policy points (copyleft, no trigger
   for private undistributed modifications, commercial redistribution allowed under license terms,
   no endorsement, third-party exclusions, quarantined unresolved assets).
4. Rewrite `docs/LICENSING_AND_PROVENANCE.md` for current policy; create
   `docs/licensing/ASSET_ATTRIBUTION.md` inventory; add `THIRD_PARTY_NOTICES.md` and `NOTICE`;
   update `docs/PROJECT_OVERVIEW.md`, `docs/ARCHITECTURE.md`, `docs/ROADMAP.md`, asset pipeline docs
   and historical MIT references.
5. Configure Gradle `processResources`/JAR packaging for license and notice files; add automated
   `validateLicensing` and release-mode `validateReleaseLicensing` tasks; ensure build/test/JAR
   validation runs and inspect distribution archive; ensure local-only/restricted assets are not in
   JAR and no unrelated source changes.
6. Run full build/tests/license validation, inspect JAR, review diff, local commit with clear
   message, verified backup bundle and independent clone; write `docs/reports/LICENSE_MIGRATION_REPORT.md`.

## 6. Unresolved blockers

- No repository-owned material has an identified ownership blocker after quarantine of external
  research downloads; all project-owned source/assets are covered by the migration.
- Superb Warfare's upstream license ambiguity and general legal compatibility of third-party
  dependencies remain documented uncertainties, not resolved or fabricated by this migration. They
  do not require relicensing third-party content; the project preserves upstream terms and excludes
  unresolved external assets from public distribution.
