# Settlement Generation 2.3 — Authorized External Mod Research

**Status:** research only; no external mod was added as a build/runtime dependency, loaded in an
acceptance server, or bundled in the New Frontiers JAR. Downloaded artifacts are isolated under the
ignored local sandbox `run/asset_pipeline/settlement_generation_2_3/external_research/downloads/`.
Machine-readable evidence (URLs, sizes, SHA-512/SHA-256/SHA-1, JAR entry counts, mod metadata
excerpts) is in `research_manifest.json` in that sandbox directory.

## 1. Research method and isolation constraints

- Queried Modrinth's public API at `https://api.modrinth.com/v2/project/<slug>/version` filtered to
  `game_versions=["1.21.1"]` and `loaders=["neoforge"]` on 2026-12-16.
- Downloaded the selected NeoForge 1.21.1 files into the ignored sandbox and verified each full
  SHA-512 against Modrinth's published hash before inspecting the local JAR.
- Inspection was read-only: ZIP entry listing, class-package presence, and embedded mod metadata.
  No external class was loaded, called, or added to `build.gradle`, `gradle.properties`, the mod JAR,
  or any acceptance world. No third-party code or assets were copied.
- Exact upstream behaviour beyond the inspected metadata and class/package names is **NOT VERIFIED**;
  no API signatures/edge-case semantics are claimed without a separate approved mission.

## 2. WorldEdit (NeoForge, Minecraft 1.21.1)

| Field | Recorded value |
|---|---|
| Modrinth slug | `worldedit` |
| Version | `7.3.8` (release, version ID `WTAFvuRx`) |
| Minecraft / loader | 1.21–1.21.1 / Fabric + NeoForge |
| Environment | Server-side (singleplayer also works) |
| Published | 2024-10-21 |
| License | `GPL-3.0-only` (project metadata) |
| Source | `https://github.com/EngineHub/WorldEdit` |
| File | `worldedit-mod-7.3.8.jar`, 6,222,854 bytes |
| SHA-512 | `e039492df0b486e7ce76d0eaf8cb11eadad2e78220600b8498ab8eef4642a29e310a6bcb4378257553b3639c6d0bc1ebf0f73df3a7a677c6af6baf86716b0bc7` |

Findings:
- Modrinth lists newer 7.4.x releases for newer Minecraft lines (for example 7.4.1 for 1.21.11), but
  the 1.21.1/NeoForge line in scope is 7.3.8. Beta/older 7.3.x builds exist; they were not selected.
- The 7.3.8 JAR contains 2,336 classes, including `com.sk89q.worldedit.EditSession` and 84 classes
  under `com.sk89q.worldedit.extent` (`Extent`, `AbstractDelegateExtent`, `ChangeSetExtent`, etc.),
  plus command registration classes. This confirms the presence of a substantial editing API, but
  the exact API contract, threading rules, and NeoForge integration points have not been exercised.
- Licensing boundary: WorldEdit is GPL-3.0-only and is not bundled/relicensed. New Frontiers remains
  GPL-3.0-or-later; any future optional adapter must be separately reviewed for distribution and
  compatibility. It must never become a mandatory dependency or replace New Frontiers' own
  validated construction/material ledger.

## 3. Xaero's World Map (NeoForge, Minecraft 1.21.1)

| Field | Recorded value |
|---|---|
| Modrinth slug | `xaeros-world-map` |
| Version | `neoforge-1.21.1-1.47.0` (release, version ID `SnQ4SoDe`) |
| Published | 2026-10-05 |
| License | `LicenseRef-All-Rights-Reserved` (All Rights Reserved) |
| Developer Maven | `https://chocolateminecraft.com/maven` (`xaero.map:xaeroworldmap-neoforge-<mc>:<version>`) |
| File | `xaeroworldmap-neoforge-1.21.1-1.47.0.jar`, 1,427,078 bytes |
| SHA-512 | `4d2d78bc85afa002f682ef344b7284cf1baa4903cc5a11cd1d7bd260ac63952580ae717bab47079540ead633cdd5d8e4fdf230dc99a68bcb7a269500e7dada13` |

Findings:
- Client-side/client-and-server map mod; source/API is not open-source licensed. The 1.47.0 JAR has
  373 classes all under `xaero.map` (for example `MapProcessor`, `MapWriter`, `WaypointReader`, and
  dedicated `xaero.map.events.*`/NeoForge event classes). No public, documented stable server-side
  waypoint API was identified in this research pass.
- The developer Maven coordinate is documented by the author for compile-time integration, but
  using it would add an All-Rights-Reserved optional client dependency. Existing project policy
  requires zero bundled ARR code/assets and no assumed stable internals.

## 4. Xaero's Minimap (NeoForge, Minecraft 1.21.1)

| Field | Recorded value |
|---|---|
| Modrinth slug | `xaeros-minimap` |
| Version | `neoforge-1.21.1-26.6.0` (release, version ID `irjR7dHk`) |
| Published | 2026-10-05 |
| License | `LicenseRef-All-Rights-Reserved` (All Rights Reserved) |
| Developer Maven | `https://chocolateminecraft.com/maven` (`xaero.minimap:xaerominimap-neoforge-<mc>:<version>`) |
| File | `xaerominimap-neoforge-1.21.1-26.6.0.jar`, 2,186,351 bytes |
| SHA-512 | `d56b93ddb921285624b491d6a85aba23748bec9974867399c881c257eb25a746df92a735473adf3a6875e0928a56ff78245d5238eb9207b0e45c3fec20c896dc` |

Findings:
- The mod has full and fair-play editions; it can run client-side with optional server-side
  features. Its JAR contains 692 classes, including `xaero.common.*` (waypoint classes such as
  `WaypointSet`, `WaypointWorld`, `WaypointWorldConnectionManager`, event classes) and
  `xaero.minimap.*`. These are internal/common packages, not a documented stable integration API.
- All-Rights-Reserved; no code/assets will be copied or bundled. Any future integration must remain
  optional, client-only, and absent-safe, with no reliance on internal Mixin class names unless the
  author publishes a supported API or permission is obtained.

## 5. Generation 2.4 / 2.5 architecture boundaries

- **Generation 2.4 (NOT STARTED; separate mission required) — optional WorldEdit interoperability
  and terrain-editing hardening.** Candidate scope: an optional, absent-safe adapter around a
  supported WorldEdit API for operator-driven region/schematic inspection or export, plus further
  own-code terrain/bridge generalization. Hard boundaries: New Frontiers remains authoritative for
  settlements/footpaths/material accounting; no mandatory WorldEdit dependency; no WorldEdit code
  bundled into the New Frontiers JAR; no silent block mutation outside the validated construction
  and material ledger; license/redistribution review required before any adapter ships. Current
  2.3 already preserves the core bridge/walkability rules; high-bank cliff-height footpath bridge
  adaptation remains outside the verified 2.3 acceptance scope.
- **Generation 2.5 (NOT STARTED; separate mission required) — optional Xaero map/minimap
  waypoint/route visibility.** Candidate scope: a read-only, server-sourced projection of durable
  settlement/footpath records to an optional client companion, if a supported API or permission
  becomes available. Hard boundaries: Xaero mods are ARR, optional, client-side, never bundled or
  required; no protocol hacks or Mixin assumptions; if absent, New Frontiers behaves identically.
  Any waypoint/marker data must be derived from persisted records, deterministically bounded, and
  must never mutate authoritative state or reveal unloaded terrain.
- Both boundaries are planning notes only. Phase 13 and these generation missions are **NOT
  STARTED**; no external mod dependency was added in 2.3.
