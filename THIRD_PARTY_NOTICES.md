# Third-Party Notices — New Frontiers

New Frontiers original source code is licensed under `GPL-3.0-or-later`, and
original project creative assets under `CC-BY-SA-4.0`. Those licenses do **not**
relicense, supersede or grant rights to independent third-party components.
The third-party components below retain their own upstream licenses; consult
upstream distributions for complete license texts and notices.

This file is a provenance and notices record, not legal advice. No third-party
code, mod JAR, executable library, or external asset is copied into the New
Frontiers source tree or final mod JAR unless explicitly stated.

## Runtime and mod dependencies

| Component | Version / range | Upstream license signal / notices | Distribution boundary |
|---|---|---|---|
| Minecraft Java Edition | 1.21.1 | Mojang/Microsoft proprietary terms and EULA | Required game platform; not redistributed by this project |
| NeoForge | 21.1.268 (`[21.1.268,)` in metadata) | NeoForge project terms; project research records LGPL-2.1. Upstream copyright/license notices remain with NeoForge | Required loader/API; not bundled in the New Frontiers JAR |
| Create | 6.0.10 (`[6.0.10,6.1.0)`) | Jar metadata: `license = "Read attached LICENSE.md"`; project research records code MIT and assets All Rights Reserved (simibubi/Creators of Create) | Required runtime mod; not bundled, copied or relicensed; only block/item registry ids and a narrow reflective kinetic probe are used |
| Kotlin for Forge | 5.13.0 (`[5.13.0,6.0.0)`) | Project research records LGPL-2.1-only | Required Kotlin runtime provider; not bundled or relicensed |
| Superb Warfare | 0.8.9.2 (`[0.8.9.2,0.9.0)`) | Jar metadata declares `GNU General Public License v3.0`; project research also records LGPL text and All Rights Reserved assets; upstream ambiguity retained | **Required runtime dependency** (Generation 2.6) accessed via runtime registries/capabilities and isolated reflection/events; no compile-time classes, code, assets or JAR bundled; not relicensed |

## Build, test and template tooling

| Component | Version / files | License / notice | Distribution boundary |
|---|---|---|---|
| NeoForge MDK / ModDevGradle | template files; plugin 2.0.150 | NeoForged MDK template MIT notice preserved unchanged in `TEMPLATE_LICENSE.txt` (`Copyright (c) 2023 NeoForged project`); build plugin terms belong to upstream | Build-time tooling/template; not bundled in mod JAR |
| Gradle wrapper | 9.2.1 (`gradlew`, `gradlew.bat`, `gradle/wrapper/*`) | Apache License 2.0; upstream SPDX/header notices preserved; full text in `LICENSES/Apache-2.0.txt` | Build tooling; not bundled in mod JAR |
| Parchment mappings | 2024.11.17 (MC 1.21.1) | Development mappings only; upstream terms not reassessed by this project | Not shipped |
| JUnit Jupiter / Platform | 5.10.2 BOM | Upstream Eclipse Public License 2.0 (test-only dependency); not redistributed | Test classpath only; not bundled |
| Gradle / JDK | Gradle 9.2.1; Java 21 toolchain | Upstream toolchain licenses apply; not redistributed | Build/runtime environment only |

## Transitive libraries supplied by external mods

- Create 6.0.10's runtime/transitive libraries (for example Flywheel, Ponder,
  Registrate, as packaged by Create) are supplied by the user's Create
  installation and are not redistributed or bundled by New Frontiers.
- Superb Warfare's runtime/transitive libraries (for example GeckoLib, Curios,
  SimpleBedrockModel, and others packaged by Superb Warfare) are supplied by
  the user's Superb Warfare installation and are not redistributed or bundled
  by New Frontiers.

## External schematics and research-only assets (not shipped)

The following were researched locally for design/provenance purposes and are
**quarantined from the repository and public distributions**:

| Asset / source | Author | Source | License / permission | Included in public builds? |
|---|---|---|---|---|
| Bread Farm (`bread_farm.nbt`) | Utterlydisappointed | https://createmod.com/schematics/bread-farm-z | Not stated; CreateMod.com ToS says user content remains creator's property; redistribution NOT PERMITTED/UNKNOWN | NO — local-only research download, excluded from Git/JAR |
| Bloxelizer-sourced building schematics | UNKNOWN | Bloxelizer (local catalog in ignored `docs/assets/`) | UNKNOWN / no redistribution grant found; creators retain build rights | NO — local-only, excluded from Git/JAR |
| Planet Minecraft `Simple House (.nbt)` / local NBT research | UNKNOWN | Planet Minecraft (local catalog in ignored `docs/assets/`) | UNKNOWN / site terms restrict redistribution outside site without permission | NO — local-only, excluded from Git/JAR |
| PhantomMarket schematics | UNKNOWN | PhantomMarket | UNKNOWN / site terms prohibit use without explicit permission | NO — local-only, excluded from Git/JAR |
| Millénaire | Kinniken / contributors | https://github.com/Kinniken/Millenaire (v6.0.1, `9b9607e8`) | No license file or headers found in inspected repository | NO — design reference only; no code/assets/data included |

No external creator is credited as the author of a shipped New Frontiers
structure because no external schematic is shipped. Detailed local provenance
records remain in ignored local-only `docs/assets/` catalogs and the tracked
Phase 4 research records.

## Attribution and redistribution policy

- Preserve this file, `NOTICE`, `LICENSE`, `LICENSE-ASSETS`, `LICENSES/`, and
  upstream copyright/license notices when distributing New Frontiers or a
  derivative build.
- The project owner does not endorse unofficial forks or third-party builds.
- Distributed forks and derivative modifications must comply with
  `GPL-3.0-or-later` for original source and `CC-BY-SA-4.0` for covered original
  creative assets, and must preserve third-party license terms.
- Private modifications that are not distributed do not trigger GPL source
  distribution obligations.
- Commercial redistribution is permitted under the applicable license
  conditions; GPL-3.0-or-later is not a non-commercial license.
- Materials with unresolved redistribution rights are excluded from public
  distributions.
