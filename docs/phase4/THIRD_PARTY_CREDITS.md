# Phase 4 — Third-Party Credits and Asset Restrictions

> **Historical Phase 4 credits snapshot — licensing policy superseded.** This document records third-party provenance and restrictions at the time of Phase 4. Its reference to the project's MIT policy is historical: original New Frontiers source is now GPL-3.0-or-later and original creative assets are CC-BY-SA-4.0. Third-party notices remain as recorded here; see current `docs/LICENSING_AND_PROVENANCE.md`, `THIRD_PARTY_NOTICES.md`, and `docs/audits/LICENSE_MIGRATION_AUDIT.md`.

**Project status (historical snapshot):** open-source source repository; at the time of Phase 4 original project materials were MIT-licensed. Current policy is GPL-3.0-or-later for original source and CC-BY-SA-4.0 for original creative assets; third-party terms remain unchanged.

## Adopted third-party assets

**None.** No third-party schematic, structure file, model, texture, sound or other asset is shipped in
the New Frontiers repository or Phase 4 bundle.

All five building structures are original New Frontiers JSON blueprints. The only shipped NBT file is
`data/newfrontiers/structure/empty.nbt`, a self-generated 3×3×3 air template used by GameTests. It
contains no third-party content.

## Research-only download

| Item | Value |
|---|---|
| Asset | Bread Farm (`bread_farm.nbt`) |
| Creator | Utterlydisappointed |
| Source URL | https://createmod.com/schematics/bread-farm-z |
| Download date | 2026-12-13 |
| File size | 3,751 bytes |
| SHA-256 | `51F21A54C4CCB105AD90D0CF8E1D9BC87B8CEE3EA81E8C15D0E29853CD183A56` |
| Licence | Not stated on the schematic page. CreateMod.com Terms of Service state that user-generated content remains the property of the individual user and that no ownership is claimed by the site. |
| Used elements | Research only: dimensions, palette, block entities/contraption metadata and power layout. No file or block/code content copied into the mod. |
| Modifications | None to the file. Not converted, not shipped. |
| Redistribution | Not permitted/unknown. File kept outside the repository and excluded from the bundle. |
| Attribution | None required in the release because nothing was adopted. Creator recorded here for provenance. |

The file was parsed as vanilla structure NBT. It contains a pre-assembled Create bearing contraption
entity and two creative motors. It was not placed, assembled or operated, because New Frontiers'
construction executor cannot restore contraption NBT and the design is not a survival power design
without adaptation.

## Create

- Mod: Create 6.0.10 (Minecraft 1.21.1, NeoForge).
- Code: MIT. Assets: All Rights Reserved.
- New Frontiers does **not** bundle Create or its assets.
- New Frontiers references Create block/item registry IDs in data files and uses a narrow reflective
  kinetic-speed probe because Create has no stable public speed API.
- Create is a required runtime dependency; it is not redistributed.

## Superb Warfare

- Mod: Superb Warfare 0.8.9.2-hotfix.
- Metadata: code GPL-3.0 per project metadata/README; assets All Rights Reserved; LGPL text also present.
- New Frontiers does **not** bundle or link against Superb Warfare code in Phase 4. It is a required
  project dependency by product decision, with no Phase 4 gameplay integration.
- No code or asset reuse is made.

## Kotlin for Forge

- Mod: Kotlin for Forge 5.13.0, mod id `kotlinforforge`.
- Licence: LGPL-2.1-only.
- Role: Kotlin language/runtime provider required by the supported profile and by Superb Warfare. It is
  not a gameplay-content mod.
- Not bundled.

## CreateMod.com Terms of Service

Key points read on 2026-12-13:

- The site does not claim ownership of user-uploaded content.
- Uploaded content remains the property of the individual users.
- Uploaders grant the site a non-exclusive licence to display/distribute/modify content solely to operate
  and promote the site.
- Bulk fetching/downloading, database/archive creation and mirroring are prohibited.
- The API is for individual good-faith retrieval, not systematic/bulk retrieval.

New Frontiers opened individual pages and downloaded one individually selected file for inspection. It
did not scrape, mirror or bulk-download the site.

## Attribution statement

No external creator is credited as the author of a shipped New Frontiers structure, because no external
structure is shipped. The Bread Farm creator is credited above only as a research reference.
