# Settlement Generation 2.5 - Authorized External Mod Research (Xaero World Map & Minimap)

**Status:** research and isolated optional-adapter verification; no external mod is a build or
required runtime dependency and no external code or assets are bundled in the New Frontiers JAR.
Xaero's mods are distributed under `LicenseRef-All-Rights-Reserved`; they were used only inside
the ignored local sandbox for optional reflection-based compatibility testing.

## 1. Artifacts and provenance

Verified latest 1.21.1 NeoForge releases through the Modrinth public API on 2026-12-16 and
recorded in `run/asset_pipeline/settlement_generation_2_5/external_research/research_manifest.json`:

| Mod | Version | File | Size | License | SHA-256 | SHA-512 |
|---|---|---|---:|---|---|---|
| Xaero's Minimap | `26.6.0` | `xaerominimap-neoforge-1.21.1-26.6.0.jar` | 2,186,351 | `LicenseRef-All-Rights-Reserved` | `d3398221b2262abfe2d394b588122e5b3fd2e4d8c4bf66a5fd357352fcf51b2e` | `d56b93ddb921285624b491d6a85aba23748bec9974867399c881c257eb25a746df92a735473adf3a6875e0928a56ff78245d5238eb9207b0e45c3fec20c896dc` |
| Xaero's World Map | `1.47.0` | `xaeroworldmap-neoforge-1.21.1-1.47.0.jar` | 1,427,078 | `LicenseRef-All-Rights-Reserved` | `6a42b6f01bd96b496e5fcc07d4541bad1a699d9ec8ad58ad40d5dcfe23a7d4c7` | `4d2d78bc85afa002f682ef344b7284cf1baa4903cc5a11cd1d7bd260ac63952580ae717bab47079540ead633cdd5d8e4fdf230dc99a68bcb7a269500e7dada13` |

The jars are retained only under ignored
`run/asset_pipeline/settlement_generation_2_5/external_research/downloads/` (and in isolated
runtime sandboxes); they are not referenced by `build.gradle`, `gradle.properties`,
`neoforge.mods.toml`, or packaged in the New Frontiers JAR. The only New Frontiers-owned bytecode
generated at runtime is an ASM subclass referencing the optional Xaero API when Xaero is present
on the client; no Xaero source or assets were copied.

## 2. Verified API shape used by the optional client adapters

All calls are made from `com.newfrontiers.client.map` through reflection and the optional mods'
public classes; common/server code contains no Xaero references. Exact supported versions are
gated in `XaeroMapBridge` (`SUPPORTED_MINIMAP_VERSION = "26.6.0"`,
`SUPPORTED_WORLDMAP_VERSION = "1.47.0"`).

### 2.1 Minimap third-party waypoints

- `xaero.hud.minimap.BuiltInHudModules.MINIMAP` -> `HudModule.getCurrentSession()` ->
  `MinimapSession.getWorldManager()` -> `MinimapWorldManager.getCurrentWorld()` ->
  `MinimapWorld.getContainer()` -> `MinimapWorldContainer.getThirdPartyWaypointManager()`.
- `ThirdPartyWaypointManager.get(ResourceLocation)` returns a `ThirdPartyWaypoints` group keyed
  by mod origin `newfrontiers:settlement_markers`. New Frontiers calls `clear()` only on this
  group and `add(String, Waypoint)` with stable id `settlement:<settlement-uuid>`.
- `xaero.common.minimap.waypoints.Waypoint(int x, int y, int z, String name, String symbol,
  int colorIndex)` with `setVisibilityType(int)` set to the ordinal of
  `WaypointVisibilityType.GLOBAL`. The constructor's six-argument form and visibility enum were
  verified before use.
- Personal waypoints live outside third-party origin groups; a real client-created personal
  waypoint (`PersonalTest`) remained byte-identical across repeated sync/update/re-sync and
  rename tests (Scenario B evidence).

### 2.2 World Map border highlighters

- `xaero.map.WorldMapSession.getCurrentSession()` -> `getMapProcessor()` ->
  `MapProcessor.getHighlighterRegistry()`, `getMapWorld()`, `getMapRegionHighlightsPreparer()`.
- `HighlighterRegistry.register(AbstractHighlighter)` expects a subclass of
  `xaero.map.highlight.ChunkHighlighter` (abstract). Because New Frontiers must not link Xaero at
  compile time, `XaeroHighlighterClassGenerator` generates a tiny subclass at runtime with ASM and
  defines it through `MethodHandles.lookup().defineClass(...)`. The subclass forwards:
  `getColors(ResourceKey,int,int)`, `regionHasHighlights`, `calculateRegionHash`,
  `chunkIsHighlit`, `getChunkHighlightSubtleTooltip`, `getChunkHighlightBluntTooltip` and
  `addMinimapBlockHighlightTooltips` to `XaeroBorderHighlighter`.
- Xaero calls `HighlighterRegistry.end()` during session creation, making the visible list
  unmodifiable. The verified workaround attempts `register(...)`; on
  `UnsupportedOperationException` it reflects the registry's private `highlighters` field,
  installs a modifiable `ArrayList` copy containing the existing entries plus New Frontiers'
  highlighter, and verifies the registered list contains it. This is version-specific reflection
  covered by the exact version gate and re-verified at runtime; future Xaero versions are
  rejected as unsupported rather than assumed compatible.
- Color values are supplied in Xaero's little-endian `0xBBGGRRAA` pixel layout via
  `FactionVisuals.toXaeroColor(argb)`. Colors per known bloc use the deterministic author palette
  (NWU blue, ECL red, EP green, neutral gray) with light border accent and translucent fill;
  same-owner internal chunk edges use fill color and unclaimed/different-faction edges use border
  color.
- **Invalidation:** `MapWorld.clearAllCachedHighlightHashes()` clears cached highlighter hashes
  and secondary caches, but updating `MapRegion` target hashes alone is not enough for an
  already-rendered map. The verified live refresh path iterates all loaded `MapDimension` region
  managers, calls `MapRegionHighlightsPreparer.prepare(region, false)` to recalculate target
  hashes/flags, then calls `LeafRegionTexture.requestHighlightOnlyUpload()` for each tile chunk
  that has had terrain or undiscovered highlights. This was validated both on an open map
  (NWU->ECL->NWU transfer pixel checks) and after reconnect/disk cache load.
- World Map tooltips are supplied through the highlighter's subtle/blunt/minimap tooltip methods;
  runtime screenshots show the faction territory tooltip (`Faction territory: ... chunk x,z`) and
  dimension separation.

## 3. Runtime acceptance summary

See `run/asset_pipeline/settlement_generation_2_5/reports/validation/` and screenshots under
`reports/screenshots/`:

- Scenario A: New Frontiers client without either Xaero jar joins and operates normally; server
  reports `minimap=absent(ABSENT) worldmap=absent(ABSENT)`.
- Scenario B: Minimap-only 26.6.0 shows settlement markers/territory boundaries, personal
  waypoint preserved, rename updates markers.
- Scenario C: World Map-only 1.47.0 registers the generated border highlighter and renders
  borders/tooltips without Minimap waypoint markers.
- Scenario D/E/F/H: both mods show markers and colored borders in Overworld and Nether, live
  updates/removals, reconnect snapshot recovery, clean server-restart persistence with schema 14,
  and dimension separation. Xaero emits its own background version-check log noise
  (`io exception while checking versions: Read timed out` / `BadPaddingException` from
  `xaero.map.misc.Internet.checkModVersion`) during offline/local runs; no New Frontiers error or
  crash occurs.

## 4. Boundaries and limitations

- Xaero jars are All Rights Reserved; no code/assets are copied or redistributed and no
  permission/endorsement from Xaero is claimed. Support is limited to the exact verified versions.
- Reflection/ASM adapter code may need revision if Xaero changes API/field layout; unsupported
  versions fail closed with an explicit capability status and no New Frontiers crash.
- Client-only display integration: server remains authoritative, and New Frontiers without Xaero
  remains fully functional.
