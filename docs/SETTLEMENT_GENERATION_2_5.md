# Settlement Generation 2.5 - Authoritative Global Faction Territory, Settlement Markers & Optional Xaero Map/Minimap Integration

**Status:** COMPLETE for the 2.5 mission scope, with explicit limitations/disclosures below.
Detailed local evidence (isolated worlds, logs, reports, screenshots and external research
sandbox) is retained under ignored `run/asset_pipeline/settlement_generation_2_5/`.
Generation 2 default creation, the 34-structure footprint/capacity contract, 2.3 bridge/footpath
behavior, and 2.4 protection/extinction/conquest behavior are unchanged. World persistence
advances additively from schema 13 to **schema 14** with a real `migrateV13ToV14` migration.
Xaero's Minimap and World Map are optional client-only display adapters: no Xaero code or assets
are bundled, no Xaero type is referenced by common/server code, and New Frontiers is fully
functional without either mod.

## 1. Authoritative global faction territory

New package `com.newfrontiers.cartography`:

- `FactionTerritory` is a persistent UUID-keyed, dimension-scoped, bounded record. Territory is
  represented as chunk-aligned cells (max 4,096 chunks/record); numeric chunk keys are normalized,
  de-duplicated and sorted for deterministic comparison/persistence; `active`, `revision`,
  creation/update ticks and source are persisted. **Political territory is separate from
  settlement protection claims in `ProtectionService`** and does not grant or replace protection.
- `NewFrontiersWorldData` adds additive tags `factionTerritories` and `mapRevision` (schema 14).
  Active territory cells in the same dimension may not overlap: create/update/load rejects or
  quarantines conflicting records deterministically while preserving valid records. Inactive
  records do not claim cells and are excluded from snapshots. Malformed records (missing ids,
  invalid resource locations, empty/oversized lists, malformed cell tags) are quarantined in the
  existing `rejected` store with reasons.
- `CartographyService` is the server-authoritative mutation/sync service. Territory creation is
  bounded to at most 64x64 chunks per rectangle and explicit admin command use only; no automatic
  territory is fabricated on settlement creation and no nearest-settlement ownership is assumed.
  Settlement/territory mutations bump `mapRevision`; population-only settlement updates do not.
- `TerritoryBoundary` derives deterministic ownership maps and boundary segments per dimension,
  merging same-owner internal edges and distinguishing different-owner adjacency, unclaimed outer
  edges/holes and disconnected islands. Same chunk coordinates in different dimensions remain
  independent.

## 2. Settlement markers derived from persisted authoritative state

- `MapSnapshotBuilder` builds the marker set exclusively from persisted settlement records whose
  lifecycle state is active (`ACTIVE`/`UNDER_ATTACK`); `DESTROYED`/destroyed records are excluded.
  Markers use the persisted settlement center, dimension, name, faction/culture-derived category
  and stage. `newfrontiers:unaffiliated` (or the legacy neutral alias accepted by `setfaction`)
  produces `NEUTRAL`/gray `N` visuals and `Unaffiliated` naming.
- `FactionVisuals` maps known blocs deterministically to distinct ARGB fills/borders/symbols and
  stable palette styles (NWU blue `NW`/`NWU`, ECL red `EC`, EP green `EP`, neutral gray `N`);
  unknown faction ids derive a deterministic fallback. ARGB colors are converted to Xaero's
  little-endian pixel layout by the client bridge.
- Rename, faction change, dimension/center/stage change, destruction and deletion update the
  marker snapshot and emit a bounded delta. `NewFrontiersWorldData` bumping is centralized so
  population-only updates do not spam map revisions.
- Explicit `settlement rename <id> <name>` and `settlement setfaction <id> <faction>` commands
  (including explicit `"newfrontiers:unaffiliated"`) update both persisted state and live markers.

## 3. Server-to-client synchronization protocol

- `com.newfrontiers.network.MapNetwork` registers versioned NeoForge custom payloads:
  `newfrontiers:map_transfer` (snapshot/delta), `newfrontiers:map_sync_request` and
  `newfrontiers:map_client_status`. Protocol version is `1`.
- `MapCodec` encodes a complete dimension-aware `MapSnapshot` and incremental `MapDelta`
  (`baseRevision -> revision`, changed/removed markers and territories, faction names), with
  bounded marker/territory/cell counts and a hard 1 MiB encoded-byte limit.
- Transfers are paged into payloads of at most 12,000 bytes (max 256 pages) and carry transfer id,
  kind, revision, page index/count, total bytes and CRC32. `ClientMapCache` is a common, testable
  client store with no Xaero/Minecraft-client references: it enforces page order, rejects
  stale/duplicate revisions/pages, rejects partial/corrupt/oversized transfers with a resync
  request, and applies snapshot/delta atomically at the authoritative revision.
- Synchronization behavior: the server pushes an initial snapshot to joining clients, publishes a
  delta on `mapRevision` changes to clients at the previous revision (falling back to a snapshot
  when needed), sends initial snapshots to new players, and rate-limits client resync requests to
  one per 10 ticks. `CartographyService` runs `cartography:sync` every 5 ticks (priority 8) and
  provides one-shot reconcile/resync diagnostics; diagnostic snapshot queries never mark an
  unpublished revision as published.
- Commands: `/newfrontiers map status`, `markers`, `reconcile`, `clients`, `resync <player>`,
  `territory list|validate|inspect <id>|create <faction> <x1> <z1> <x2> <z2> [dimension]|
  transfer <id> <faction>|setactive <id> <true|false>|delete <id>` (permission level 2).
  `map status` reports revision, published revision, marker/territory counts, online clients,
  sync-pass timing, snapshot/delta byte sizes and totals.

## 4. Optional Xaero World Map and Minimap integration (client-only)

`com.newfrontiers.client.map` is loaded only on the physical client, behind Dist.CLIENT event
subscribers. No common/server class imports Xaero types, and no Xaero code/assets are bundled.

- **Detection/version gates (`XaeroMapBridge`):** uses `ModList` to detect `xaerominimap` and
  `xaeroworldmap`; supported versions are exactly Minimap **26.6.0** and World Map **1.47.0**
  (with `+`/`-` build suffixes accepted only for the same base version). Each side reports
  `ABSENT`, `ACTIVE`, `UNSUPPORTED_VERSION` or `INIT_FAILED` and fails closed independently.
  Client capabilities are sent to the server and shown by `map clients`.
- **World Map borders:** a runtime-generated ASM subclass of Xaero's abstract
  `ChunkHighlighter` is registered through the public `MapProcessor.getHighlighterRegistry()
  .register(AbstractHighlighter)` API (no compile dependency; a verified version-specific
  workaround makes the registry list modifiable after Xaero's `HighlighterRegistry.end()`).
  `XaeroBorderHighlighter` supplies per-chunk fill (faction tint, same-owner adjacency merged)
  and bright border colors on unclaimed/different-faction edges, subtle/blunt/minimap tooltips,
  region highlight checks and revision hashes. On revision change the bridge clears cached
  highlight hashes, re-prepares loaded regions (`MapRegionHighlightsPreparer.prepare(region,
  false)`) and requests highlight-only leaf texture uploads
  (`LeafRegionTexture.requestHighlightOnlyUpload()`), which was verified to update already-open
  maps and reconnect/disk-cached regions without a map reload.
- **Minimap markers:** `XaeroMapBridge.syncWaypoints` uses the public third-party waypoint manager
  under origin `newfrontiers:settlement_markers`, stable ids `settlement:<settlement-uuid>`,
  `GLOBAL` visibility and palette color indices. It clears only its own origin group before
  re-adding the current dimension's markers, so personal waypoints are untouched. Markers use
  element symbols/names and update/remove with snapshot/delta revisions; logout clears the
  adapter group and resets client state.
- **Rendering paths:** both Xaero mods together show border fills/outlines on the fullscreen map
  and minimap plus waypoint markers; Minimap-only shows waypoint markers and minimap territory
  highlights; World Map-only shows borders/tooltips without waypoints; neither installed is a
  supported no-op path. Dimension changes re-sync the new dimension's markers and the map renders
  only that dimension's authoritative territories.

## 5. Schema 14 persistence and migration

- `NewFrontiersWorldData` advances to **schema 14**. `migrateV13ToV14` additively creates an empty
  `factionTerritories` list and `mapRevision=0` when absent; existing settlements, lifecycles,
  protections and other stores are preserved, and migration does not fabricate territory. The
  standard backup-before-write path applies to migrated saves.
- `factionTerritories` stores each record's id, owner faction, dimension, chunk cells, revision,
  ticks, active flag and source; `mapRevision` is persisted alongside. Homogeneous/schema-14 loads
  quarantine malformed/conflicting territory records without losing valid records.
- Final acceptance NBT (`reports/validation/persistence_audit.json`): schema 14, mapRevision 45,
  8 settlement records (7 active + `Destroyed_Town` lifecycle `DESTROYED`), 10 active territory
  records (9 Overworld = 50 cells, 1 Nether = 4 cells), 0 rejected records.

## 6. Acceptance and verification

- **Build/tests/licensing:** **590/590 JUnit tests** (including 11 new `CartographyTest` tests:
  schema 13->14 migration, territory validation/persistence/overlap/quarantine, boundary
  extraction incl. same-owner merge/holes/islands/dimension separation, transfer/deactivate/delete
  revisions and deltas, marker lifecycle/exclusion/faction update/population no-op, codec/page/
  cache stale/duplicate/partial/oversize handling, visual identity, Xaero version gates, large
  4,096-chunk bounded roundtrip, and diagnostic snapshot publication safety), **48/48 required
  GameTests** (2 added: server-side territory/boundary/snapshot roundtrip and marker lifecycle +
  schema-14 persistence), dev/release license validation **0 errors / 0 warnings**, JAR
  inspection **2,125,440 bytes / 722 entries** with no third-party classes or nested jars. See
  `logs/tests_full_final.log`, `logs/build_final.log`, `reports/validation/jar_inspection.json`.
- **Isolated sandbox:** `run/asset_pipeline/settlement_generation_2_5/` uses server+client mods
  copied without WorldEdit/Xaero; Xaero jars exist only under ignored `external_research/downloads`.
  Fresh world `NF_Settlement_Gen25_Cartography` has 7 active acceptance settlements (incl.
  `Neutral_Village` unaffiliated), 1 destroyed excluded settlement, 9 Overworld territory records
  (NWU main/ring holes/island, ECL main, EP main, transferred March, etc.) and 1 Nether territory.
  Territory validation reports Overworld `cells=50 boundarySegments=72 unclaimedBorders=54
  interFactionBorders=18 valid=true` and Nether `cells=4 boundarySegments=8 valid=true`.
- **Scenario A (no Xaero):** real client joins with `minimap=ABSENT worldMap=ABSENT`, server records
  `minimap=absent(ABSENT) worldmap=absent(ABSENT)`, markers/territories/validate commands and map
  sync remain operational; screenshot `reports/screenshots/a_no_xaero_ingame.png`; report
  `reports/validation/scenario_a_no_xaero.json`.
- **Scenario B (Minimap-only 26.6.0):** detection `minimap=26.6.0(ACTIVE) worldMap=ABSENT`, 7
  markers synced, HUD minimap shows faction markers/territory borders; personal waypoint
  `PersonalTest` created via Xaero UI persisted byte-identically through rename/update/re-sync
  (only origin `newfrontiers:settlement_markers` entries change); report
  `reports/validation/scenario_b_minimap_only.json`, screenshots `b_*.png`, preserved personal
  waypoint snapshot `reports/logs/scenario_b_personal_waypoint.txt`.
- **Scenario C (World Map-only 1.47.0):** detection `minimap=ABSENT worldMap=1.47.0(ACTIVE)`,
  highlighter registered, colored borders/tooltip rendered for Overworld without waypoint sync;
  report `reports/validation/scenario_c_worldmap_only.json`, screenshot
  `reports/screenshots/c_worldmap_only_borders.png`. Xaero's own background version check logs a
  `BadPaddingException`/timeout (`xaeroworldmap ... Internet.checkModVersion`) unrelated to New
  Frontiers; no New Frontiers error/crash occurs.
- **Scenario D (both Xaero mods):** initial snapshot revision 29 (8 markers including temporary
  settlement) -> rename revision 30 delta 450 bytes -> faction change revision 31 -> deletion
  revision 32 delta 298 bytes; client logs show 8/8/8/7 synced markers. Live territory transfer
  NWU->ECL (revision 36, 537-byte delta) changed sampled map pixels from 0/1201 blue/red border
  pixels to blue = 0/red = 1201, and transfer back (revision 37) restored blue pixel count 1391
  with live texture refresh. Reports `reports/validation/scenario_d_both_xaero.json`, screenshots
  `d_both_*.png`.
- **Scenario E (sequential client configurations):** same server/world exercised in order
  both -> no-Xaero -> Minimap-only -> World Map-only -> both -> Nether; each joined cleanly with
  its reported capabilities and no New Frontiers client exception; report
  `reports/validation/scenario_e_sequential_configurations.json`.
- **Scenario F (reconnect/restart recovery):** client disconnected, `ecl_main` transferred offline
  to NWU at revision 38; rejoin received a full snapshot at revision 38 and map pixels showed the
  old red box becoming blue (blue=891/red=0). After clean `save-all flush` + `stop`, server
  restarted from persisted schema-14 NBT (`Cartography service ready: revision=41, 7 markers, 10
  territories`); client rejoin synced 7 markers at revision 41, with borders/markers restored.
  Report `reports/validation/scenario_f_restart_recovery.json`, screenshots `f_*.png`.
- **Scenario G (bounds/performance/pagination):** creating a maximum 64x64 = 4,096-chunk End
  territory produced a bounded 33,164-byte delta across 3 protocol pages (12,000-byte page limit),
  validation `the_end cells=4096 boundarySegments=256 valid=true`, and deletion restored 10
  territories with a 298-byte delta; oversize 65x65 and overlapping creates were rejected;
  deletion command dispatch measured 2.64 ms RCON round trip. Report
  `reports/validation/scenario_g_performance.json`.
- **Scenario H (dimension separation):** teleport to Nether `176,70,176` synced 0 Nether
  settlement markers at revision 37; World Map showed only the Nether 2x2-chunk NWU territory
  (tooltip `chunk 11,11`) with no Overworld territories/markers, and minimap showed the Nether
  territory box with zero Overworld waypoints. Report
  `reports/validation/scenario_h_dimension_separation.json`, screenshots `h_both_nether_*.png`.

## 7. Explicit limitations and deferred scope

- **High-bank cliff-height bridge hardening remains NOT VERIFIED / deferred** from 2.4; no
  bridge/walkability code or tests were changed in 2.5.
- **Xaero support is exact-version and reflection/ASM-based:** runtime acceptance verified exactly
  Minimap 26.6.0 and World Map 1.47.0 (latest 1.21.1 NeoForge releases checked on Modrinth
  2026-12-16). Other versions report `UNSUPPORTED_VERSION` without loading adapter internals;
  absent/unsupported/init-failure paths are unit-tested, while absence and both single-mod
  configurations were runtime-verified. Future Xaero changes require re-verification/updating the
  version gates and adapter; no support commitment or permission from Xaero is implied.
- **Licensing:** both Xaero jars are All Rights Reserved; they remain only in ignored local
  research/acceptance sandboxes and are never copied into the repository, JAR, required runtime
  dependency, or bundle. No Xaero code/assets are bundled/copied. World Map highlighter subclass
  bytecode is generated at runtime by New Frontiers' own ASM generator referencing Xaero's
  optional API only when present.
- **Display scope:** markers are display-only waypoints for active settlements in the currently
  loaded client dimension; no automatic travel/teleport, footpath/route overlay, territorial
  gameplay effect, or client-side gameplay authority is added. World Map border rendering is
  independent of Minimap; World Map-only does not show settlement waypoints (waypoints are the
  Minimap integration path). Personal waypoints are untouched by New Frontiers by construction
  and verified in Scenario B; multi-account concurrent client interactions were not separately
  profiled.
- **Acceptance scope:** sequential single-account client configurations were verified; no
  long-duration stress/memory profiler trace was recorded. Large-territory scenario measured the
  bounded protocol/delta/page behavior rather than rendering a 64x64 End region. Existing 2.4
  and earlier deferred limitations remain unchanged. `dist`/release binaries and version
  publishing are out of scope.
