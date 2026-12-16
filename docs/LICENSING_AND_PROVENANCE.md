# Licensing and Provenance

**Status:** current policy — synchronized 2026-12-16 with the GPL-3.0-or-later / CC-BY-SA-4.0
license migration.
**Project source-code license:** GNU General Public License v3.0 or later (`SPDX: GPL-3.0-or-later`)
for original New Frontiers source code and project software materials.
**Project creative-asset license:** Creative Commons Attribution-ShareAlike 4.0 International
(`SPDX: CC-BY-SA-4.0`) for original project-owned creative assets (original building schematics,
structure templates, artwork and other non-software creative materials where applicable).
**Previous policy:** original project materials were MIT-licensed until 2026-12-16. That policy is
superseded; the historical audit is recorded in `docs/audits/LICENSE_MIGRATION_AUDIT.md` and Git
history. `TEMPLATE_LICENSE.txt` remains the upstream NeoForged MDK template MIT notice and is not a
project-policy statement.

This document is a provenance and policy record, not legal advice. Third-party components and
external assets retain their own terms; upstream license texts should be consulted directly.

## A. Original New Frontiers source code — GPL-3.0-or-later

The repository root `LICENSE` contains the project notice and the complete, unmodified GNU General
Public License version 3 text; the official text is also stored at
`LICENSES/GPL-3.0-or-later.txt`:

```text
New Frontiers
Copyright (c) 2026 New Frontiers contributors
SPDX-License-Identifier: GPL-3.0-or-later
```

GPL-3.0-or-later covers original project source code and software materials, including:

- original New Frontiers Java source and tests under `src/main/java` and `src/test/java`;
- original project tooling such as `tools/schematic_convert.py` and `tools/validate_licensing.py`;
- original project-authored build/configuration scripts (`build.gradle`, `settings.gradle`,
  `gradle.properties`) and project-authored functional game data (for example culture/bloc,
  diplomacy, infrastructure, market and railway JSON definitions) where it is not creative artwork.

Copyright attribution uses the project's established contributor identity
(`New Frontiers contributors`, matching mod metadata). No individual legal name is invented or
asserted, and no ownership is claimed over third-party contributions. Source files carry
`SPDX-License-Identifier: GPL-3.0-or-later` and `Copyright (c) 2026 New Frontiers contributors`
headers; file formats that cannot carry comments are covered by `REUSE.toml` and this record.

### What GPL-3.0-or-later actually requires

- You may use, copy, modify, fork and redistribute GPL-covered source and binaries, including
  commercial redistribution, provided you comply with GPL-3.0-or-later conditions.
- **Distributed** forks and derivative source-code versions must remain under GPL-3.0-or-later (or a
  GPL-3.0-or-later-compatible copyleft license) and must make the corresponding source available
  under the GPL, preserve copyright/license notices, and clearly mark modifications.
- **Private modifications that are not distributed** do not trigger GPL source-distribution
  obligations. Merely using the project privately or modifying it internally without distributing
  it does not require publishing those private changes.
- GPL-3.0-or-later does **not** prohibit commercial use or all closed-source activity: it permits
  charging for copies/services and permits separate independent works, but distributed covered
  derivative software must satisfy the GPL's source and copyleft obligations. It is not a
  non-commercial-only license.
- The project owner does **not** endorse unofficial forks or third-party builds. Community builds
  must not be represented as official New Frontiers releases.

## B. Original New Frontiers creative assets — CC-BY-SA-4.0

Original project-owned creative assets are licensed under **CC-BY-SA-4.0**; the root
`LICENSE-ASSETS` contains the coverage notice, attribution/ShareAlike obligations and the complete,
unmodified Creative Commons Attribution-ShareAlike 4.0 International legal code (also stored at
`LICENSES/CC-BY-SA-4.0.txt`). The per-asset inventory is `docs/licensing/ASSET_ATTRIBUTION.md`.

CC-BY-SA-4.0 applies to original project-owned creative materials, including:

- original building schematics/definitions under `src/main/resources/data/newfrontiers/buildings/`;
- original structure templates under `src/main/resources/data/newfrontiers/structure/`;
- original artwork, textures, models, illustrations, visual assets and other independently
  copyrightable creative materials if added in future (none are currently tracked in the repository).

**Attribution/ShareAlike:** credit `New Frontiers contributors` with a link to
`https://creativecommons.org/licenses/by-sa/4.0/`, indicate changes, link to the license, and share
adaptations under the same license. Do not apply additional legal/technological restrictions that
prevent exercise of the licensed rights. No endorsement by the project owner is implied.

**Boundary:** `LICENSE-ASSETS` does **not** cover Java source code, build scripts, executable
resources, functional data, or any third-party material. Those are governed by GPL-3.0-or-later or
their own upstream terms respectively. Do not automatically treat functional JSON/data or code as
artwork.

## C. Third-party dependencies — respective licenses retained

The actual runtime/profile dependencies and versions (matching `gradle.properties`, `build.gradle`
and `neoforge.mods.toml`) are:

| Component | Version / range | Observed upstream license metadata | How it is used / redistributed |
|---|---|---|---|
| Minecraft Java Edition | 1.21.1 | Mojang proprietary terms / EULA | Required game platform; game client/server files are not redistributed by this repository |
| NeoForge | 21.1.268 (`[21.1.268,)` in metadata) | NeoForge project license terms (LGPL-2.1 recorded in project research; verify upstream notices for any public binary distribution) | Required loader/API dependency; not bundled in New Frontiers JAR; upstream notices remain with NeoForge |
| Create | 6.0.10 (`[6.0.10,6.1.0)`) | Jar metadata: `license = "Read attached LICENSE.md"`; project research records code MIT and assets All Rights Reserved | Required runtime dependency for trains/stations/packages and kinetic farms; not bundled or copied into New Frontiers; only registry ids and reflective speed probe used |
| Superb Warfare | 0.8.9.2 (`[0.8.9.2,0.9.0)`) | Jar metadata declares GPL-3.0; upstream ambiguity documented (LGPL text also present, assets All Rights Reserved) | **Required** runtime dependency (Generation 2.6) accessed through runtime registries/capabilities and isolated reflection/events; no compile-time linking, no code/asset copying, not bundled; not relicensed |
| Kotlin for Forge | 5.13.0 (`[5.13.0,6.0.0)`) | LGPL-2.1-only recorded in project research | Required Kotlin language/runtime provider; not bundled |

Additional build/research items:

| Component | Version | Observed terms / role |
|---|---|---|
| ModDevGradle / NeoForge MDK | 2.0.150 / template files | Build tooling/template; NeoForged MIT template notice preserved unchanged in `TEMPLATE_LICENSE.txt`; not bundled in mod JAR |
| Gradle wrapper | 9.2.1 | Apache-2.0 headers preserved in `gradlew`/`gradlew.bat`; full text `LICENSES/Apache-2.0.txt`; build-only |
| Parchment mappings | 2024.11.17 (MC 1.21.1) | Development mappings only; upstream terms not reassessed; not shipped |
| JUnit Jupiter / Platform | 5.10.2 BOM | Test-only dependency (upstream EPL-2.0); not redistributed |
| Create transitive libraries (Flywheel, Ponder, Registrate, etc.) | As bundled by Create 6.0.10 | Provided by Create at runtime; not redistributed by this repository |
| Superb Warfare transitive libraries (GeckoLib, Curios, SimpleBedrockModel, etc.) | As bundled by Superb Warfare 0.8.9.2 | Provided by Superb Warfare at runtime; not redistributed by this repository |
| Millénaire | v6.0.1 / `9b9607e8` | No license file found in inspected repository; design reference only — no code/assets/data reuse |

Important caveats:

- GPL-3.0-or-later / CC-BY-SA-4.0 licensing of New Frontiers **does not relicense or grant rights
  to any third-party dependency or external asset**. Each retains its own upstream terms.
- No legal conclusion about compatibility between third-party dependencies and New Frontiers is
  made here; such questions require direct inspection of each upstream license and, if needed,
  professional advice.
- Superb Warfare license signals remain ambiguous upstream; the reflective/no-linking/no-bundling
  boundary is preserved and its JAR is not included in the project JAR. Upstream clarification is
  advisable before publishing combined binaries.
- Create's code/assets distinction is preserved: no Create models/textures/sounds/structures or
  source are copied; Create is a required runtime dependency, not bundled.
- Minecraft/NeoForge decompiled or mapping sources used during development are not committed or
  redistributed; Mojang game files are not redistributed.
- `THIRD_PARTY_NOTICES.md` and `NOTICE` are packaged in the mod JAR alongside `LICENSE`,
  `LICENSE-ASSETS`, `ASSET_ATTRIBUTION.md`, `TEMPLATE_LICENSE.txt` and `LICENSES/`.

## D. External building assets — local-only unless permission is established

Phase 11 researched **Bloxelizer**, **Planet Minecraft NBT projects** and **PhantomMarket** through
the user's browser tooling. Terms observed (recorded in local catalogs):

- Bloxelizer: creators retain build rights; no explicit redistribution grant into third-party mods
  was found.
- Planet Minecraft: creators retain copyright; site content may not be redistributed outside the
  site without permission; individual submissions may add terms. The selected `Simple House (.nbt)`
  did not include an explicit mod-redistribution grant.
- PhantomMarket: creators retain IP; use without explicit permission is prohibited.

Preserved rule:

1. **Assets with unclear redistribution permissions must not be included in the repository or in
   any distributable mod artifact.**
2. Downloading or converting an asset for local testing does not grant redistribution rights.
3. Local raw downloads, converted JSON definitions, local external datapacks, hashes/catalogs and
   raw evidence remain local-only and excluded from Git by `.gitignore` (`run/`, `docs/assets/`,
   `docs/evidence/phase11_*`, `docs/phases/PHASE_11_*`, etc.).
4. **GPL-3.0-or-later / CC-BY-SA-4.0 licensing of New Frontiers is never permission to redistribute
   externally sourced schematics.** Those files retain their authors'/sites' terms.
5. `tools/schematic_convert.py` and the external datapack building loader exist so a user can
   import locally obtained/permitted assets without bundling them in the mod.
6. The three verified sourced builds used for Phase 11 local testing cover two house definitions
   and one small workshop/residence. Storage, commercial, civic and military definitions are
   original New Frontiers custom definitions, not third-party assets.

Per-asset attribution and quarantine status: `docs/licensing/ASSET_ATTRIBUTION.md`. Detailed
local-only provenance/hashes/conversion commands remain under ignored local `docs/assets/`.
Existing Phase 4 research provenance is in `docs/phase4/THIRD_PARTY_CREDITS.md` (historical snapshot)
and `docs/PHASE4_SCHEMATIC_PROVENANCE.md`.

## E. Community modifications, forks and builds

- Community members may inspect, modify, fork and distribute modified New Frontiers versions
  under `GPL-3.0-or-later` for source and `CC-BY-SA-4.0` for original creative assets, retaining
  notices and satisfying corresponding-source/ShareAlike obligations for **distributed** versions.
- Private internal modifications that are not distributed do not trigger GPL source-distribution
  obligations.
- Commercial redistribution is permitted under applicable license conditions; GPL is not a
  non-commercial license. Redistributors remain responsible for their own compliance with
  third-party dependency terms, mod-distribution rules, and any external assets they add.
- Modified versions, forks and community-maintained builds are **not** official New Frontiers
  releases and must not be represented as endorsed or published by the project owner. The project
  owner does not plan to publish official compiled `.jar` releases or maintain an official binary
  distribution channel.
- External assets with unclear permissions remain excluded from this repository and public
  distributions regardless of New Frontiers' GPL/CC licenses.
- Unresolved-license materials must be excluded from public distributions and kept only in
  quarantined local paths.

## Provenance of research

| Item | Provenance |
|---|---|
| NeoForge API facts | `neoforge-21.1.268-sources.jar`, official MDK, NeoForge Git repository |
| Minecraft API facts | NeoForm decompiled sources produced by ModDevGradle for 1.21.1 (dev only) |
| Create facts | GitHub `mc1.21.1/dev` source at `1526635f` plus published 6.0.10 jar inspected with `javap` |
| Superb Warfare facts | GitHub `0.8.9.2-1.21` source at `e0c2b27f`, release jar metadata, Modrinth API |
| Millénaire facts | GitHub `Kinniken/Millenaire` at `9b9607e8` (v6.0.1, 1.7.10-era) |
| Version/license metadata | Modrinth API, GitHub API, Maven metadata (queried 2026-12-13); jar metadata inspected again 2026-12-16 |

No source file from Create, Superb Warfare or Millénaire was copied into New Frontiers. Original
code in `src/main/java/com/newfrontiers` was written for this project.

## Content provenance rules

1. Every third-party asset (texture, model, sound, structure, font, schematic) must have a recorded
   source and license before inclusion in the repository or a distributable artifact.
2. Original/generated assets must be identifiable as project-authored and classified under
   `CC-BY-SA-4.0` where creative assets; functional data/code stays `GPL-3.0-or-later`.
3. Assets from Create/Superb Warfare/Millénaire are not used without upstream permission/compatible
   terms; external schematics with unclear permission stay local-only/quarantined.
4. Community content packs and forks remain the responsibility of their authors; the building
   loader validates format, not license or ownership.
5. Third-party libraries added to the build must be listed in this document and
   `THIRD_PARTY_NOTICES.md` with license and purpose.
6. Phase 4 `Bread Farm (.nbt)` research download remains unshipped/unredistributed due to unclear
   permission; see `docs/PHASE4_SCHEMATIC_PROVENANCE.md` and `docs/licensing/ASSET_ATTRIBUTION.md`.

## Settlement Generation 2.3 additions (2026-12-16)

Settlement Generation 2.3 added 11 original project-authored building definitions under
`src/main/resources/data/newfrontiers/buildings/` (three NWU production facilities, four mine
presets, two observation towers, two outposts), all licensed CC-BY-SA-4.0 and listed in
`docs/licensing/ASSET_ATTRIBUTION.md`. New Java/Python source files carry `SPDX-License-Identifier:
GPL-3.0-or-later` and the 2026 New Frontiers contributors copyright. WorldEdit and Xaero World
Map/Minimap were researched only in an ignored local sandbox with no build/runtime dependency and
no bundled code/assets; see `docs/research/SETTLEMENT_GENERATION_2_3_EXTERNAL_RESEARCH.md`.

## Settlement Generation 2.4 additions (2026-12-16)

Settlement Generation 2.4 added no new creative assets; all original building definitions remain
listed in `docs/licensing/ASSET_ATTRIBUTION.md` under their existing CC-BY-SA-4.0 terms. New Java
source/tests (`com.newfrontiers.protection`, `com.newfrontiers.lifecycle` and lifecycle tests) carry
`SPDX-License-Identifier: GPL-3.0-or-later` and the 2026 New Frontiers contributors copyright.
WorldEdit 7.3.8 (GPL-3.0-only) was downloaded and inspected only inside the ignored local sandbox
for optional reflection-only adapter verification; no WorldEdit or other third-party code/assets
were added as a build/runtime dependency or bundled into the New Frontiers JAR. See
`docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`.

## Settlement Generation 2.5 additions (2026-12-16)

Settlement Generation 2.5 added no new creative assets; all original building definitions remain
listed in `docs/licensing/ASSET_ATTRIBUTION.md` under their existing CC-BY-SA-4.0 terms. New Java
source/tests (`com.newfrontiers.cartography`, `com.newfrontiers.network`,
`com.newfrontiers.client.map`, `CartographyTest`/`CartographyGameTests`) carry
`SPDX-License-Identifier: GPL-3.0-or-later` and the 2026 New Frontiers contributors copyright.
Xaero's Minimap 26.6.0 and World Map 1.47.0 are All Rights Reserved upstream; the jars were
downloaded and inspected only inside the ignored local sandbox for optional reflection/ASM client
adapter verification and are never bundled/copied or declared as build/runtime dependencies. The
runtime-generated highlighter subclass is New Frontiers-owned bytecode that references optional
Xaero API only when present; see
`docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md` for provenance and hashes.

## Release/distribution checklist

- [x] Project source license chosen: GNU GPL v3.0 or later (`LICENSE`, `mod_license=GPL-3.0-or-later`,
      `LICENSES/GPL-3.0-or-later.txt`).
- [x] Original creative-asset license: CC-BY-SA-4.0 (`LICENSE-ASSETS`, `LICENSES/CC-BY-SA-4.0.txt`,
      `docs/licensing/ASSET_ATTRIBUTION.md`).
- [x] README and this document state the same policy: source GPL, assets CC-BY-SA, third-party terms
      retained, unresolved assets excluded, no endorsement of unofficial builds.
- [x] No Mojang game files or assets redistributed.
- [x] No Create/Superb Warfare/Kotlin for Forge/Millénaire/WorldEdit/Xaero jars, code or assets bundled/copied.
- [x] Create, Kotlin for Forge and Superb Warfare 0.8.9.2 declared required runtime dependencies (no third-party jar bundled or copied).
- [x] No third-party schematic with unclear permission included in the repository/mod; local-only
      assets excluded from Git and JAR.
- [x] JAR packaging configured to include `LICENSE`, `LICENSE-ASSETS`, `NOTICE`,
      `THIRD_PARTY_NOTICES.md`, asset attribution, `TEMPLATE_LICENSE.txt` and `LICENSES/`; automated
      `validateLicensing` / `validateReleaseLicensing` tasks added.
- [x] Source and license links present in README.
- [ ] If community members choose to build/distribute binaries, they must independently review
      third-party notices and any external assets they add; no official binary release is planned
      by the project owner.


## Settlement Generation 2.6 additions (2026-12-16)

Settlement Generation 2.6 added no new creative assets; original project assets remain under
CC-BY-SA-4.0. New Java source/tests (`com.newfrontiers.armory`, `HostileMobNpcTargetGoal`,
`ArmoryTest`, `ArmoryGameTests`, armory command/persistence changes) are project-authored under
GPL-3.0-or-later with SPDX headers. Superb Warfare 0.8.9.2 is now a **mandatory runtime dependency**
declared in `neoforge.mods.toml`; its jar and source are researched only in the ignored local
sandbox and are never copied, nested or bundled into New Frontiers. New Frontiers uses only
runtime registry/capability interaction and an isolated reflective firearm bridge
(`SuperbWarfareGunBridge`); no SW classes are imported at compile time. The maintained procurement
catalogue contains only IDs and independently authored price metadata, not SW code/assets.
See `docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md` and
`docs/SETTLEMENT_GENERATION_2_6.md`.
