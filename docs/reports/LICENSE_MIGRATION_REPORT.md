# License Migration Report — New Frontiers

**Status:** **COMPLETE**
**Date:** 2026-12-16
**Baseline HEAD:** `26c6c17ede3ff998cca307edee2e1be6c63762a8` (`main`, clean worktree at audit start)
**Pre-migration backup:** `E:\New Frontiers Backups\license_migration\newfrontiers-pre-license-migration-20261216-025643.bundle` (verified before changes)
**Post-migration backup (planned, created after final commit):** `E:\New Frontiers Backups\license_migration\newfrontiers-post-license-migration-20261216-032907.bundle`
**Local migration commit:** `chore(licensing): migrate project to GPL-3.0-or-later` (this commit; see `git log -1 --format=%H`)

## 1. Result

The repository was migrated from MIT to a split copyleft policy for original project
materials, with third-party rights preserved and unresolved assets quarantined:

| Material | Resulting license | SPDX identifier | Coverage / boundary |
|---|---|---|---|
| Original project source code, tests, tools, build scripts and functional data | GNU General Public License v3.0 or later | `GPL-3.0-or-later` | Java sources/tests, `tools/schematic_convert.py`, `tools/validate_licensing.py`, project Gradle/config scripts, functional JSON data |
| Original project creative assets | Creative Commons Attribution-ShareAlike 4.0 International | `CC-BY-SA-4.0` | Original building JSON definitions and original structure NBT templates; future original artwork/models/textures if added |
| Third-party dependencies, wrapper, template and external research assets | Upstream licenses unchanged | per upstream | Minecraft, NeoForge, Create, Kotlin for Forge, Superb Warfare, Gradle wrapper, NeoForged MDK template, JUnit, Parchment, external research items |

Copyright attribution for original project materials: `Copyright (c) 2026 New Frontiers contributors`.

## 2. Completed work

1. **Root licensing texts**
   - Replaced root `LICENSE` with the project GPL-3.0-or-later notice plus the complete,
     unmodified official GNU GPL v3 text. The official text is also stored at
     `LICENSES/GPL-3.0-or-later.txt` (SHA-256 verified).
   - Added `LICENSE-ASSETS` with the CC-BY-SA-4.0 coverage notice, attribution/ShareAlike
     explanation, explicit exclusion of Java source code/build scripts/functional data/third-party
     assets, and the complete unmodified CC BY-SA 4.0 legal code; official copy at
     `LICENSES/CC-BY-SA-4.0.txt`.
   - Added `LICENSES/Apache-2.0.txt` (Gradle wrapper text) and `LICENSES/MIT.txt` (third-party MIT
     text for the preserved MDK template notice). Checksums/sources are in
     `docs/audits/license_text_checksums.json`.
   - Added `NOTICE` and `THIRD_PARTY_NOTICES.md`; preserved `TEMPLATE_LICENSE.txt` and Gradle wrapper
     files unchanged.

2. **Metadata and policy updates**
   - Added `SPDX-License-Identifier: GPL-3.0-or-later` and
     `Copyright (c) 2026 New Frontiers contributors` headers to all 380 original Java files,
     `tools/schematic_convert.py`, `tools/validate_licensing.py`, `build.gradle`, `settings.gradle`,
     `gradle.properties`, and the `neoforge.mods.toml` template.
   - Added REUSE-compatible `REUSE.toml` covering JSON/NBT, documentation, tracked evidence logs,
     functional data, root config/runtime files, and third-party wrapper/template files.
   - Updated `gradle.properties` to `mod_license=GPL-3.0-or-later`; the generated mod metadata now
     declares `license="GPL-3.0-or-later"`.
   - Updated `README.md` (split GPL/CC policy, distributed vs private modifications, commercial
     redistribution, no endorsement, third-party boundary, quarantine), `docs/LICENSING_AND_PROVENANCE.md`,
     `docs/PROJECT_OVERVIEW.md`, `docs/ARCHITECTURE.md`, `docs/ROADMAP.md`,
     `docs/PHASE4_BUILDING_DEFINITIONS.md`, `docs/SETTLEMENT_GENERATION_2_2.md`, and historical
     MIT references in `docs/PHASE_0_REPORT.md` / `docs/phase4/THIRD_PARTY_CREDITS.md` (marked
     historical/superseded rather than silently rewriting history).
   - Added `docs/licensing/ASSET_ATTRIBUTION.md` with known/UNKNOWN fields, source/permission/
     public-build-inclusion status for original, external quarantine and third-party materials.
   - Added `docs/audits/LICENSE_MIGRATION_AUDIT.md` with the pre-migration inventory, conflicts,
     dependencies, unresolved rights notes and required actions.
   - Updated `src/main/resources/data/newfrontiers/buildings/gen_shared_port_warehouse.json`
     `source_license` from stale MIT to `CC-BY-SA-4.0 (original project-generated asset)`.
   - No standalone `CONTRIBUTING.md` existed at baseline; contributor/modification policy is covered
     by the updated `README.md` and `docs/LICENSING_AND_PROVENANCE.md` section E.

3. **Build, packaging and validation safeguards**
   - `build.gradle` `processResources` packages `LICENSE`, `LICENSE-ASSETS`, `NOTICE`,
     `THIRD_PARTY_NOTICES.md`, `TEMPLATE_LICENSE.txt`, `ASSET_ATTRIBUTION.md` and `LICENSES/**`
     into the mod JAR.
   - `sourceSets.main.resources` explicitly excludes `.bbmodel`, `.litematic`, `.schem`,
     `bread_farm*` and `external_schematics/**` so restricted/local-only external assets cannot be
     packaged.
   - Added `tools/validate_licensing.py` and Gradle tasks:
     - `validateLicensing` (dev mode, wired into `check`): verifies required files, official text
       hashes/completeness, SPDX headers, policy consistency, metadata, resource classification,
       forbidden tracked/resource paths and attribution inventory. Warnings are reserved for
       non-blocking dev gaps.
     - `validateReleaseLicensing` (release gate): runs the same checks and inspects the built JAR;
       warnings become release-blocking in release mode, and missing/foreign license or notice
       entries, wrong mod metadata, bundled third-party jars/classes, restricted assets or source/
       evidence entries fail the build.

4. **Third-party and unresolved-rights handling**
   - Third-party dependencies/materials retain their own upstream terms and were not relicensed:
     Minecraft (proprietary/EULA), NeoForge (project terms; LGPL-2.1 recorded in research), Create
     6.0.10 (upstream metadata `Read attached LICENSE.md`; research records code MIT/assets ARR),
     Kotlin for Forge 5.13.0 (LGPL-2.1-only recorded), Superb Warfare 0.8.9.2 (upstream GPL-3.0
     metadata with documented LGPL/ARR ambiguity; optional reflective integration only), Gradle
     wrapper 9.2.1 (Apache-2.0), NeoForged MDK template (MIT notice preserved), JUnit 5.10.2
     (test-only), Parchment mappings (dev-only).
   - No third-party code, mod JAR, external schematic or unresolved asset is bundled in the mod JAR.
   - Bread Farm research download and Phase 11 Bloxelizer/Planet Minecraft/PhantomMarket sourced
     schematics remain quarantined/local-only (no repository/JAR inclusion); Millénaire remains a
     design reference only with no code/assets reused. Unknown permissions are not claimed as
     compatible or relicensed.

## 3. Verification evidence

All commands were run from `E:\New Frontiers` on 2026-12-16.

### 3.1 Gradle build and unit tests

- Command: `.\gradlew.bat --no-daemon build --console=plain`
- Result: **BUILD SUCCESSFUL** (full output: `docs/evidence/license_migration_build.log`)
- Gradle test XML totals: **541 tests, 0 failures, 0 errors, 0 skipped** (`build/test-results/test/*.xml`).
- Dev license validation during `check`: **errors=0, warnings=0** after this report was added.

### 3.2 Full GameTest run

- Command: `.\gradlew.bat --no-daemon runGameTestServer --console=plain`
- Result: **BUILD SUCCESSFUL in 30s**; **46/46 required GameTests passed** (`46 GAME TESTS COMPLETE`,
  `All 46 required tests passed :)`).
- Evidence summary: `docs/evidence/license_migration_gametest_summary.log` (raw log retained in
  ignored local `run/license_migration_gametest.log`).

### 3.3 License validation and release gate

- Dev mode: `python tools/validate_licensing.py --mode dev` → **errors=0 warnings=0**.
- Release mode: `.\gradlew.bat --no-daemon validateReleaseLicensing --console=plain` → **errors=0
  warnings=0** (log: `docs/evidence/license_migration_license_validation.log`).
- Checked: required files, official license hashes, no active contradictory MIT declarations,
  385 source/config SPDX header checks, 33 resource classification checks, and final JAR inspection.

### 3.4 Final JAR inspection

- Artifact: `build/libs/newfrontiers-0.1.0.jar` — **1,864,279 bytes**, **628 ZIP entries**,
  **SHA-256 `1e38b5dc304fe92cbbda999d2aba66e008810e15c2876411957503a771e39c53`**.
- Verified entries include: `LICENSE`, `LICENSE-ASSETS`, `NOTICE`, `THIRD_PARTY_NOTICES.md`,
  `TEMPLATE_LICENSE.txt`, `ASSET_ATTRIBUTION.md`, `LICENSES/GPL-3.0-or-later.txt`,
  `LICENSES/CC-BY-SA-4.0.txt`, `LICENSES/Apache-2.0.txt`, `LICENSES/MIT.txt`.
- Verified `META-INF/neoforge.mods.toml` declares `license="GPL-3.0-or-later"` (and no MIT
  declaration), and `LICENSE` / `LICENSE-ASSETS` contain the complete official GPL-3.0 and
  CC-BY-SA-4.0 texts with matching official hashes.
- Verified 540 class entries, 88 non-class resource entries, zero classes outside
  `com/newfrontiers/`, zero nested `.jar` entries, zero restricted/external asset entries, zero
  source/evidence/local-only entries, ZIP integrity `testzip() = None`, and only the four approved
  original structure NBT templates (`empty.nbt`, `gametest_large_empty.nbt`,
  `railway_curve_large.nbt`, `railway_platform.nbt`).
- Full inspection evidence: `docs/evidence/license_migration_jar_inspection.log`.

## 4. Residual notes and honest limits

- Technical migration is complete; this report does not provide legal advice and does not adjudicate
  compatibility between third-party dependency licenses and New Frontiers. Upstream terms remain
  controlling for third-party components.
- Superb Warfare upstream license signals remain ambiguous (GPL metadata vs LGPL text noted in
  research; ARR assets). New Frontiers keeps its optional reflective/no-link/no-bundling boundary;
  upstream clarification is advisable before distributing combined binaries.
- External assets with unclear redistribution permission are not included in Git or the JAR and
  remain excluded from public distributions.
- The project owner does not publish official compiled `.jar` releases and does not endorse
  unofficial forks or third-party builds. Distributed forks must comply with GPL-3.0-or-later,
  CC-BY-SA-4.0 and preserved third-party notices.
- Pre-existing Gradle `build/moddev` file locks from earlier local test servers prevented
  `gradlew clean` in this session; the full `build` task re-executed compilation, resources, tests
  and JAR assembly and passed. This does not affect repository contents or the committed artifact
  definition.

## 5. Git and backup handoff

- Branch: `main`; no push, tag creation, force-push, history rewrite or remote change performed.
- Historical tags/branches preserved.
- Local commit message: `chore(licensing): migrate project to GPL-3.0-or-later`.
- Post-migration independent-clone backup bundle path:
  `E:\New Frontiers Backups\license_migration\newfrontiers-post-license-migration-20261216-032907.bundle`
  (created and `git bundle verify` + independent clone verified after the final local commit; exact
  bundle SHA-256 is reported in the final handoff output).
