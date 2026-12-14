# Licensing and Provenance

**Status:** synchronized 2026-12-15 with MIT License adoption for New Frontiers original materials.
**Project license:** MIT (`SPDX: MIT`) for original New Frontiers project materials only.
**Official binaries:** the project owner does not plan to publish official compiled `.jar` releases
or maintain an official binary distribution channel. The source repository remains public for
inspection, modification, forks and redistribution under the MIT License.

This document is a provenance and policy record, not legal advice. Third-party components and
external assets retain their own terms; upstream license texts should be consulted directly.

## A. Original New Frontiers materials — MIT License

The standard, unmodified MIT License text is in the repository root `LICENSE` file:

```text
Copyright (c) 2026 New Frontiers contributors
```

Copyright attribution uses the project's established contributor identity from
`src/main/templates/META-INF/neoforge.mods.toml` (`authors="New Frontiers contributors"`). No
individual legal name is invented or asserted, and no ownership is claimed over third-party
contributions.

MIT applies to original project-owned materials, including:

- original New Frontiers Java source code under `src/main/java/com/newfrontiers`;
- original project-authored resources and data definitions (e.g. original building JSONs,
  market catalog, diplomacy/culture definitions, model/texture/data files created for the project);
- original project-authored documentation and tests/test utilities;
- original build scripts and supporting tools owned by the project (e.g.
  `tools/schematic_convert.py`).

NeoForge MDK template files (`gradlew`, Gradle wrapper, template build scaffolding) carry the
NeoForged MIT template notice retained in `TEMPLATE_LICENSE.txt`. That upstream template notice is
preserved separately.

The MIT License does **not** impose non-commercial-only, no-redistribution, no-fork,
no-modification or mandatory-source-publication restrictions. It permits use, copying,
modification, merging, publication, distribution, sublicensing and/or selling under its notice
and warranty conditions.

## B. Third-party dependencies — respective licenses retained

The project's actual runtime/profile dependencies and versions (matching `gradle.properties`,
`build.gradle` and `neoforge.mods.toml`) are:

| Component | Version / range | Observed upstream license metadata | How it is used / redistributed |
|---|---|---|---|
| Minecraft Java Edition | 1.21.1 | Mojang proprietary terms / EULA | Required game platform; game client/server files are not redistributed by this repository |
| NeoForge | 21.1.268 (`[21.1.268,)` in metadata) | NeoForge project license terms (LGPL-2.1 recorded in project research) | Required loader/API dependency; not bundled; upstream notices remain with NeoForge |
| Create | 6.0.10 (`[6.0.10,6.1.0)`) | Upstream records code as MIT and assets as All Rights Reserved | Required runtime dependency for real trains/stations/packages and kinetic farms; not bundled or copied into New Frontiers |
| Superb Warfare | 0.8.9.2 (`[0.8.9.2,0.9.0)`) | Upstream records conflict: GPL-3.0 in README/metadata, LGPL text also present, assets All Rights Reserved | **Optional** military integration accessed only through reflective adapter/events; no compile-time linking, no code or asset copying, not bundled |
| Kotlin for Forge | 5.13.0 (`[5.13.0,6.0.0)`) | LGPL-2.1-only recorded in project research | Required Kotlin language/runtime provider for the supported profile and Superb Warfare; no gameplay content; not bundled |

Additional build/research/transitive items observed in the project:

| Component | Version | Observed terms / role |
|---|---|---|
| ModDevGradle / NeoForge MDK | 2.0.150 / template files | Build tooling/template; NeoForged template MIT notice retained in `TEMPLATE_LICENSE.txt` |
| Parchment mappings | 2024.11.17 (MC 1.21.1) | Development mappings only; upstream terms not reassessed here; not shipped at runtime |
| JUnit Jupiter | 5.10.2 BOM | Test-only dependency; own upstream license; not redistributed |
| Create transitive libraries (Flywheel, Ponder, Registrate) | As bundled by Create 6.0.10 | Provided by Create at runtime; not redistributed by this repository |
| Superb Warfare transitive libraries (GeckoLib 4.7.5, Curios 9.2.0, SimpleBedrockModel 2.5.1.1, etc.) | As bundled by Superb Warfare 0.8.9.2 | Provided by Superb Warfare at runtime; not redistributed by this repository |
| Millénaire | v6.0.1 / `9b9607e8` | No license file found in inspected repository; design reference only — no code/assets/data reuse |

Important caveats:

- MIT licensing of New Frontiers **does not relicense or grant rights to any third-party
  dependency**. Each dependency retains its own upstream terms.
- No legal conclusion about license compatibility between dependencies and New Frontiers is made
  here; such questions require direct inspection of each upstream license and, if needed,
  appropriate professional advice.
- Superb Warfare license signals are ambiguous upstream. The project therefore keeps the
  reflective boundary described above (`SuperbWarfareAdapter`, `ReflectiveSuperbWarfareAdapter`,
  `SuperbWarfareEventBridge`): no SW classes are imported/linked at compile time, no SW code or
  assets are copied, and the SW jar is not bundled. Upstream clarification remains advisable.
- Create's code/assets distinction is preserved: do not copy Create models/textures/sounds/
  structures; Create is a required runtime dependency, not bundled.
- Minecraft/NeoForge decompiled or mapping sources used during development are not committed or
  redistributed; Mojang game files are not redistributed.

## C. External building assets — local-only unless permission is established

Phase 11 researched **Bloxelizer**, **Planet Minecraft NBT projects** and **PhantomMarket**
through the user's Chrome browser/Chrome MCP. Terms observed (recorded in local catalogs):

- Bloxelizer: creators retain build rights; no explicit redistribution grant into third-party mods
  was found.
- Planet Minecraft: creators retain copyright; site content may not be redistributed outside the
  site without permission; individual submissions may add terms. The selected
  `Simple House (.nbt)` did not include an explicit mod-redistribution grant.
- PhantomMarket: creators retain IP; use without explicit permission is prohibited.

Preserved rule:

1. **Assets with unclear redistribution permissions must not be included in the repository or in
   any distributable mod artifact.**
2. Downloading or converting an asset for local testing does not grant redistribution rights.
3. Local raw downloads, converted JSON definitions, local external datapacks, hashes/catalogs and
   raw evidence remain local-only and excluded from Git by `.gitignore` (`run/`,
   `docs/assets/`, `docs/evidence/phase11_*`, `docs/phases/PHASE_11_*`, etc.).
4. **MIT licensing of New Frontiers is never permission to redistribute externally sourced
   schematics.** Those files retain their authors'/sites' terms.
5. The `tools/schematic_convert.py` converter and external datapack building loader exist so a user
   can import locally obtained/permitted assets without bundling them in the mod.
6. The three verified sourced builds used for Phase 11 local testing cover two house definitions
   and one small workshop/residence. Storage, commercial, civic and military definitions are
   original New Frontiers custom definitions, not third-party assets.

Detailed per-entry provenance, decisions, hashes, conversion commands and rejections are retained
locally (ignored by Git for manual handling) in `docs/assets/BUILDING_ASSET_CATALOG.md` and
`docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md`. Existing original Phase 4 research provenance is in
`docs/phase4/THIRD_PARTY_CREDITS.md` and `docs/PHASE4_SCHEMATIC_PROVENANCE.md`.

## D. Community modifications, forks and builds

Community members may create, inspect, modify and distribute modified New Frontiers versions under
the permissions and conditions of the MIT License (including retaining the copyright and
permission notice in copies/substantial portions).

- Modified versions, forks and community-maintained builds are **not** official New Frontiers
  releases and should not be represented as endorsed or published by the project owner.
- The project owner does not plan to publish official compiled `.jar` releases or maintain an
  official binary distribution channel.
- Community redistribution is **not prohibited** by the project under the MIT License for original
  New Frontiers materials. Community forks/builds remain responsible for their own compliance with
  third-party dependency terms, mod distribution rules and any external assets they choose to use.
- External assets with unclear permissions remain excluded from this repository regardless of the
  project's MIT license.

## Provenance of research

| Item | Provenance |
|---|---|
| NeoForge API facts | `neoforge-21.1.268-sources.jar`, official MDK, NeoForge Git repository |
| Minecraft API facts | NeoForm decompiled sources produced by ModDevGradle for 1.21.1 (dev only) |
| Create facts | GitHub `mc1.21.1/dev` source at `1526635f` plus published 6.0.10 jar inspected with `javap` |
| Superb Warfare facts | GitHub `0.8.9.2-1.21` source at `e0c2b27f`, release jar metadata, Modrinth API |
| Millénaire facts | GitHub `Kinniken/Millenaire` at `9b9607e8` (v6.0.1, 1.7.10-era) |
| Version/license metadata | Modrinth API, GitHub API, Maven metadata (queried 2026-12-13) |

No source file from Create, Superb Warfare or Millénaire was copied into New Frontiers. Original
code in `src/main/java/com/newfrontiers` was written for this project.

## Content provenance rules

1. Every third-party asset (texture, model, sound, structure, font, schematic) must have a recorded
   source and license before inclusion in the repository or a distributable artifact.
2. Original/generated assets should be identifiable as project-authored.
3. Assets from Create/Superb Warfare/Millénaire are not used without upstream permission/
   compatible terms; external schematics with unclear permission stay local-only.
4. Community content packs and forks remain the responsibility of their authors; the building
   loader validates format, not license or ownership.
5. Third-party libraries added to the build must be listed here with license and purpose.
6. Phase 4 `Bread Farm (.nbt)` research download remains unshipped/unredistributed due to unclear
   permission; see `docs/PHASE4_SCHEMATIC_PROVENANCE.md`.

## Release/distribution checklist

- [x] Project license chosen: MIT License for original New Frontiers materials (`LICENSE`,
      `mod_license=MIT`).
- [x] README licensing section and this document state the same MIT model and no-official-binaries
      policy.
- [x] No Mojang game files or assets redistributed.
- [x] No Create/Superb Warfare/Kotlin for Forge/Millénaire jars, code or assets bundled/copied.
- [x] Create and Kotlin for Forge declared required; Superb Warfare declared optional (no jar
      bundled).
- [x] No third-party schematic with unclear permission included in the repository/mod; local-only
      assets excluded from Git.
- [x] Source and license links present in README.
- [ ] If community members choose to build/distribute binaries, they must independently review
      third-party notices and any external assets they add; no official binary release is planned
      by the project owner.
