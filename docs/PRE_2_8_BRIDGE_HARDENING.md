# Pre-Generation 2.8 Engineering Milestone - Bridge Engineering Hardening

**Status:** COMPLETE for the pre-2.8 bridge engineering hardening scope. Generation 2.7 remains
COMPLETE and unchanged; this milestone resolves the previously deferred high-bank, ravine and
cliff-height bridge limitation with a real data-driven suspension bridge generator and both-bank
bridgehead support structures. No new numbered settlement generation was invented.

**Baseline:** Generation 2.7 commit `a2e5c6558b1d7aa16f0f9a2eb289678dd4abf058`.
**Platform/dependencies:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge
5.13.0, Superb Warfare 0.8.9.2 (mandatory, unbundled; 2.6.1 explosion protection unchanged).

## 1. Architecture and integration

The existing bridge/road architecture was extended rather than duplicated:

- `com.newfrontiers.territory.RoadRoutePlanner` now has `Action.BRIDGE_SUSPENSION`. When a normal
  cardinal move is blocked by a steep cliff/void/high-bank drop, the bounded A* search may consider
  a suspension span of 3..48 bank-to-bank cells. Candidate spans require loaded, unprotected
  intermediate columns, a real gap under the deck (ravine/valley/deep water), a walkable 1-block-
  per-step deck profile, non-water landing, and optional full-footprint bridgehead approval.
  Normal routes and existing `BRIDGE_DEEP_WATER`/`FILL_SHALLOW_WATER` behavior remain unchanged
  and are preferred by cost for ordinary water crossings.
- `com.newfrontiers.footpath.FootpathRouteBuilder` recognizes consecutive `suspension` path points
  and delegates them to the suspension engine while preserving the legacy dirt-path deck/piers
  for ordinary deep-water spans. Final cells are validated by `RoadWalkabilityValidator` with
  real dry/support/stair/continuity rules. Invalid spans return no operations.
- `com.newfrontiers.footpath.FootpathService` persists the additive optional `suspension` flag on
  `FootpathRoute.PathPoint` NBT (legacy 5-field points load as non-suspension; no schema bump).
  Route planning/validation selects a cultural/era asset deterministically and validates full
  bridgehead footprints against loaded/water/protected terrain. Builds use the normal
  `ConstructionService` sitework project and real central-warehouse material reservation/consumption.
- `com.newfrontiers.bridge` contains the reusable engine: `BridgeAssetDefinition`,
  `BridgeAssetLoader`, `BridgeAssetRegistry`, `BridgeAssetReloadListener` (registered in
  `NewFrontiers`) and `SuspensionBridgePlanner`. `NewFrontiers` reload listener loads
  `data/newfrontiers/bridges/*.json` through the real data-pack resource pipeline; bundled
  fallback assets are loaded from the classpath for unit tests/pre-reload use.

## 2. Original bridge assets (CC-BY-SA-4.0, tracked and packaged)

All assets are original New Frontiers project designs; no external structures, schematics or
assets were copied. Each JSON asset defines palettes and structural parameters consumed by the
placement engine (not decorative unused data):

| Asset | Deck width | Tower height | Span bounds | Foundation limit | Palette intent |
|---|---:|---:|---:|---:|---|
| `newfrontiers:suspension_timber` | 3 | 5 | 3..32 | 32 | Spruce/dark-oak timber deck, timber portal, chains, iron bars, cobble/stone foundations |
| `newfrontiers:suspension_masonry` | 3 | 6 | 3..40 | 48 | Stone-brick deck/stairs/walls, chiselled masonry towers, chain cables |
| `newfrontiers:suspension_iron` | 5 | 6 | 3..48 | 64 | Wide deepslate industrial deck, iron-block towers, polished deepslate caps |

Selection: industrial-center settlements use the iron asset; European culture uses masonry;
otherwise timber. Assets are listed in `docs/licensing/ASSET_ATTRIBUTION.md`, and
`tools/validate_licensing.py` classifies `data/newfrontiers/bridges/` functional JSON.

## 3. Suspension bridge structural composition

For every accepted span the planner builds deterministic operations containing:

- **Two independent bridgeheads**: at both bank approach cells, a portal frame with two tower
  columns (vertical tower blocks), a crossbeam/portal cap across the deck, a lantern, and anchor
  buttresses outside both towers.
- **Terrain-connected foundations**: tower and anchor columns are individually validated for
  loaded/non-water/non-protected footprint columns and are filled with foundation blocks from
  local solid terrain up to the tower/anchor base; foundation depth is bounded by the asset's
  `max_foundation_depth`. Near-vertical bank side footings with a large drop are supported when
  within bounds, and rejected cleanly when beyond bounds. Banks whose apron is buried, whose
  footprint is submerged/protected/unloaded, or whose terrain is too uneven/high are rejected.
- **Deck**: width `deck_width` (3 or 5) with edge material, one-block step limits enforced and
  stair blocks generated for vertical transitions; a continuous structural beam runs below every
  deck cell (or existing terrain directly below) giving direct physical support.
- **Side protection**: railing walls/fences at both deck edges along every span cell.
- **Suspension elements**: continuous main cable blocks at both deck edges between tower-top
  anchors, with a bounded parabolic sag computed so cable headroom stays at least 3 blocks above
  the deck; periodic vertical hangers descend from cables to the deck rail line.
- **Approach transitions**: center bridgehead road cell is preserved/reused by the ordinary
  footpath builder; side apron deck cells and foundations are generated so the structure visibly
  joins each bank approach. Bridges never place perimeter walls or force-load chunks.

The planner rejects with explicit reasons and zero operations when: span outside asset bounds,
non-cardinal/non-adjacent deck, elevation difference or step >1, deck collides with terrain,
deck/rail line collision, no real gap (ordinary road/bridge applies instead), submerged deck,
unloaded/protected interior or footprint, missing terrain support, insufficient cable headroom,
or an unsafe/too-deep/water-submerged/unloaded/protected bridgehead. No partial operations are
returned for a rejected span; `FootpathService` marks the route BLOCKED without creating a
construction project.

## 4. Automated verification

- **JUnit (PASS): 616/616 tests, 0 failures/errors/skipped** (`run/asset_pipeline/bridge_hardening/
  logs/tests_full.log`). New `SuspensionBridgeTest` (14 tests) covers:
  1. ordinary river crossing legacy supported deck;
  2. deep-water dry supported crossing;
  3. two high banks with deep valley (both towers/anchors/foundations, bridgeheads=2, deck/rail/
     cable/hanger operations);
  4. high bank opposite low bank (sloped stairs deck, both bridgeheads);
  5. steep cliff edges + too-steep/short span rejection with zero operations;
  6. near-vertical bank with deep side footing foundations and impossible-depth rejection;
  7. uneven bridgehead ground tower base adjustment and buried-bank rejection;
  8. ravine span near asset maximum + beyond-max rejection;
  9. no safe bridgehead (water/protected/unloaded) clean rejection;
  10. direct approach too steep rerouted or rejected by `RoadRoutePlanner`;
  11. high-bank `RoadRoutePlanner` -> footpath suspension builder integration, dry/walkability
      validation, additive suspension NBT persistence and legacy point compatibility;
  12. bridgehead approval hook rejection and loaded/protected interior/tree-clear checks;
  13. asset loader/registry/cultural selection and bounds validation.
- **GameTests (PASS): 56/56 required tests** (`logs/gametest_full.log`). New
  `SuspensionBridgeGameTests.suspensionBridgeBuildsAndNpcNavigatesAcross` constructs a real
  suspension bridge from operations in the GameTest world (verified tower/beam blocks, both
  bridgeheads and anchors), spawns a real `NpcEntity` at the first bank and verifies normal
  `PathNavigation` traverses the complete deck to the opposite bank.
- **Licensing/build (PASS):** dev/release validation `errors=0 warnings=0`; Stage A checkpoint JAR
  2,347,737 bytes, 795 entries, SHA-256
  `ccf49c4a016dd1ddc5a8047698e39ff02dd5686df2a0255d6c56c3d1ab879a22`; no nested JARs/third-party
  classes; all three bridge JSON assets and bridge classes packaged; 2.6.1 mixin metadata
  preserved. Final Stage B regression refresh: 623/623 JUnit, 59/59 required GameTests, dev/release
  licensing 0/0, JAR 2,438,005 bytes/814 entries SHA-256
  `CADAC4AC7923BDA4154AA243669537EB49BDBC332B676DAEC6942FD2652165F2` with all bridge assets and
  classes still packaged unchanged.

## 5. Real isolated-world verification (fresh world `NF_Bridge_Hardening`)

Setup scripts/evidence: ignored `run/asset_pipeline/bridge_hardening/`. Fresh isolated world with
forceloaded test terrain: two high stone plateau banks (top solid Y=79) at X=4..74 and X=100..170
separated by a cleared 25-block-wide deep ravine (natural valley floor ~Y=63), two settlements
`Bridge_West` and `Bridge_East`, gravel road strips leading to each cliff edge, and 16-chest
central warehouses filled with real bridge materials. Normal `newfrontiers footpath plan` planned
route `738f0a6f-ae7a-39fb-b6eb-a0246a418688` with `suspensionSpans=1 suspensionCells=25
bridges=25`; normal `newfrontiers footpath build` created sitework project
`b0218de6-a66e-47b1-8c65-5239fd141b49` (350 operations) completed by normal warehouse materials
and `construction advanceall`.

Verified physical blocks include both bank portal beams at `(100,85,0)` / `(74,85,0)`, tower
columns at `(100,80,±2)` / `(74,80,±2)`, anchor stone bricks at `(100,80,3)` and both edges,
spruce/dark-oak deck at Y=80, stripped-oak girder at Y=79, railings at Y=81, iron-bar hangers and
sagging chain cable at midspan, bank foundations, and the preserved gravel road approaches. A
left-settlement market-stall worksite was built on the opposite bank with normal `construction
planat`; real `Bridge_Walker2` NPC traveled from home X=58 across the physical bridge
(stepwise inspected positions X=58..74→75..99→101→109, 30.2 s, normal PathNavigation, one
temporary PATH_UNAVAILABLE retry near worksite entrance then OK) and reached `WORKING` at the
opposite-bank worksite. Clean save/stop/relaunch preserved COMPLETED footpath route,
construction project, bridge blocks and NPC schedule. Real NeoForge 1.21.1 client `Dev` joined
the isolated server; HUD-hidden screenshots in `reports/screenshots/` show the full crossing with
both portal bridgeheads/cables/hangers, each bridgehead, and the NPC physically on the bridge
(`bridge_full_crossing.png`, `bridge_bridgehead_west.png`, `bridge_bridgehead_east.png`,
`bridge_npc_crossing.png`). Evidence log `reports/npc_crossing.txt` and
`reports/restart_persistence.txt`. Client was closed after capture; server left in isolated
sandbox only.

## 6. Limitations and non-claims

- Suspension spans are cardinal-axis straight crossings; non-cardinal geometry routes/orients via
  cardinal bank-to-bank spans. Span limits are asset-bounded (32/40/48 bank-to-bank blocks).
- The planner validates bridgehead footprints and a water/ravine gap; it does not model
  structural load physics, cable tension, or dynamic destruction of individual bridge blocks.
  If a road/bridge is later physically broken by gameplay, footpaths are not automatically
  rebuilt until re-planned/reconciled; caravan runtime (Generation 2.8) re-evaluates route
  availability rather than assuming it.
- The real-world isolated acceptance world uses synthetic plateau/ravine terrain prepared by
  admin fill commands; natural uneven terrain cases are covered by unit/GameTest synthetic
  models and existing 2.3 terrain tests. No exhaustive real-world sweep of every natural biome
  cliff was performed.
- Xaero/optional integrations and Superb Warfare exact-version coupling are unchanged.
- High-bank bridge hardening for the separate settlement internal procedural road generator
  (`CityPlanner` internal town roads) was not rewritten; the new suspension engine integrates with
  the inter-settlement footpath/road route pipeline that carried the documented high-bank
  limitation, while existing settlement internal river bridges keep their supported deck/piers.
