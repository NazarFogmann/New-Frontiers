# Licensing and Provenance

**Date:** 2026-12-15 (Phase 11 documentation synchronization; original research 2026-12-13)

## 1. New Frontiers' own licence

`gradle.properties` currently declares **All Rights Reserved**, the NeoForge MDK default. This is a
placeholder, not a final decision. The project owner must choose a distribution licence before any
public release. Until then:

- no third-party code may be copied into the project;
- no GPL-licensed code may be linked or adapted;
- assets may not be taken from other mods.

The MDK template files (`gradlew`, wrapper, build scripts, example sources) are MIT-licensed by
NeoForged; the template notice is retained in `TEMPLATE_LICENSE.txt`. Files written for New
Frontiers are not automatically covered by that template licence.

## 2. Third-party components

| Component | Version/commit | Licence | Used how | Obligations / notes |
|---|---|---|---|---|
| Minecraft 1.21.1 | 1.21.1 | Mojang proprietary / EULA | Runtime platform | Do not redistribute game files |
| NeoForge | 21.1.268 | LGPL-2.1 (NeoForge code) | Build/runtime API | Dynamic linking; licence notice retained by NeoForge |
| ModDevGradle / MDK | 2.0.150 / `6440947d` | MIT (template) | Build tooling | Template notice retained |
| Parchment mappings | 2024.11.17 | Parchment project licence (verify before redistribution) | Development parameter names | Not shipped at runtime |
| Create | 6.0.10 / `1526635f` | **Code MIT; assets All Rights Reserved** | Required runtime mod, source research | Do not copy assets; code reuse must retain MIT notice; not bundled |
| Superb Warfare | 0.8.9.2 / `e0c2b27f` | **Code GPL-3.0 (README/metadata); assets ARR; LGPL text also present** | Optional Phase 10 military integration via reflective adapter/events only; no compile-time linking, no copied code/assets | **Reflective boundary only**; not bundled; no code reuse or linking |
| Kotlin for Forge | 5.13.0 | LGPL-2.1-only | Required Kotlin runtime/provider for the supported profile and SW | Not bundled |
| GeckoLib | 4.7.5 | (bundled inside SW) | Transitive via SW | Not separately distributed by us |
| Curios | 9.2.0 | (bundled inside SW) | Transitive via SW | Not separately distributed by us |
| SimpleBedrockModel | 2.5.1.1 | (bundled inside SW) | Transitive via SW | Not separately distributed by us |
| Millénaire | `9b9607e8`, v6.0.1 | **No licence found** | Design reference only | **No code/assets/data reuse** |
| Prism Launcher | installed | GPL-3.0 (application) | Test environment | Not part of the project |

Jars downloaded for research and testing live outside the repository (temporary directories) and
are **not committed**.

## 3. Provenance of research

| Item | Provenance |
|---|---|
| NeoForge API facts | `neoforge-21.1.268-sources.jar`, official MDK, NeoForge Git repository |
| Minecraft API facts | NeoForm decompiled sources produced by ModDevGradle for 1.21.1 |
| Create facts | GitHub `mc1.21.1/dev` source at `1526635f` plus the published 6.0.10 jar inspected with `javap` |
| Superb Warfare facts | GitHub `0.8.9.2-1.21` source at `e0c2b27f`, release jar metadata, Modrinth API |
| Millénaire facts | GitHub `Kinniken/Millenaire` at `9b9607e8` (v6.0.1, 1.7.10-era) |
| Version/licence metadata | Modrinth API, GitHub API, Maven metadata (queried 2026-12-13) |

No source file from Create, Superb Warfare or Millénaire was copied into New Frontiers. All code in
`src/main/java/com/newfrontiers` was written for this project.

## 4. Specific licensing concerns

### 4.1 Superb Warfare

The signals conflict:

- README: code GPL-3.0, assets All Rights Reserved.
- `gradle.properties` and `neoforge.mods.toml`: GNU General Public License v3.0.
- Repository contains both `COPYING` (GPL-3.0) and `COPYING.LESSER` (LGPL-3.0).
- GitHub licence detection: LGPL-3.0.

Policy until clarified:

1. Do not copy SW code or assets.
2. Do not compile against SW classes in the core.
3. Do not bundle the SW jar.
4. Integrate only through isolated, version-specific adapters where actual code integration exists.
5. Phase 10 project-licensing decision: implement the Superb Warfare boundary as an isolated
   **reflective** adapter/bridge (`com.newfrontiers.military.SuperbWarfareAdapter`,
   `ReflectiveSuperbWarfareAdapter`, `SuperbWarfareEventBridge`) with no compile-time SW imports,
   no linking and no copied code/assets; keep SW optional and not bundled. If stricter GPL isolation
   is required before public distribution, extract `com.newfrontiers.military`'s SW adapter/bridge
   into a separate optional artifact without changing the core domain. Written clarification from
   the author remains advisable before distribution.

### 4.2 Create

- Code is MIT; assets are All Rights Reserved.
- We may reference public classes and call public methods; we may not copy models, textures, sounds
  or structure files.
- If any Create code were copied (it is not), the MIT notice would have to be retained.
- Create is a required runtime dependency, not bundled.

### 4.3 Millénaire

- No licence file or headers in the inspected repository.
- Parts of the source appear decompiled.
- Treat as all rights reserved. Use only observable mechanics and general concepts.
- Do not copy building plans, textures, language files or code.

### 4.4 Minecraft and mappings

- Minecraft client/server files are not redistributed.
- Decompiled sources are used for development only and are not committed.
- Parchment mapping licence must be confirmed before any redistribution of mapping files.

## 5. Content provenance rules for future phases

1. Every asset (texture, model, sound, structure, font) must have a recorded source and licence.
2. Generated or original assets must be marked as such.
3. Assets from Create/SW/Millénaire are not used, even under "fair use" assumptions, without an
   explicit compatible licence.
4. Community content packs remain the responsibility of their authors; the loader validates format,
   not licence.
5. A `docs/ASSET_PROVENANCE.md` register will be added when the first assets are created.
6. Third-party libraries added to the build must be listed here with their licence and purpose.

## 6. Distribution checklist

- [ ] Final project licence chosen.
- [ ] All third-party notices included in the jar or distribution.
- [ ] No Mojang assets redistributed.
- [ ] No Create/SW/Millénaire assets or code bundled.
- [ ] Create and Kotlin for Forge declared as required dependencies; Superb Warfare declared as an optional integration (no jar bundled).
- [ ] No third-party schematic included in the release; research-only file excluded.
- [ ] Source and licence links present in the mod description/README.


## 7. Phase 11 external building assets (COMPLETE, local-only)

Phase 11 inspected **Bloxelizer** (`bloxelizer.com/schematics`), **Planet Minecraft NBT projects**
(`planetminecraft.com/projects/tag/nbt/`) and **PhantomMarket**
(`market.phantom-node.com/explore`) through Chrome MCP. Terms inspected:

- Bloxelizer terms: creators retain build rights; no explicit redistribution grant into
  third-party mods was found.
- Planet Minecraft terms: creators retain copyright; site content may not be redistributed outside
  the site without permission; individual submissions may add terms. Selected
  `Simple House (.nbt)` had no explicit mod-redistribution grant.
- PhantomMarket terms: creators retain IP; use without explicit permission is prohibited.

Selected sourced schematics were converted only for local dedicated verification and remain under
the ignored local directory `run/external_schematics/` plus a local external datapack. No sourced
raw or converted asset is bundled in the mod jar or repository because redistribution permission
is unclear. The `tools/schematic_convert.py` converter and external datapack loader path allow a
user to import locally obtained/permitted assets without Java changes. The three verified sourced
builds cover two house definitions and one small workshop/residence; storage, commercial, civic
and military categories use original custom definitions, not third-party assets.

Detailed per-entry provenance, terms, hashes, conversion commands and rejections are retained
locally (ignored by Git for manual handling) in `docs/assets/BUILDING_ASSET_CATALOG.md` and
`docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md`.
