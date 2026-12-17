# Settlement Generation 2.3 — Bridge Correction, Facility/Preset Expansion & Persistent Footpaths

**Status:** COMPLETE for the 2.3 mission scope. This document is the tracked summary; detailed
local-only evidence (worlds, logs, reports, screenshots, external research sandbox) is retained
under ignored `run/asset_pipeline/settlement_generation_2_3/`.

Generation 2 default creation remains the default path (`generationPath=GEN2_DEFAULT`), the default
34-structure footprint/capacity contract is unchanged, and the default 30+3 plot sequence and
catalogue ordering are preserved. World persistence stays schema 12 with additive optional tags.

## 1. Gen2.2 submerged bridge defect — root cause and correction

Physical audit of the saved Gen2.2 stony bridge world found edge deck operations at `y=58` under
water `y=60..62` at cells `x=2216..2218, z=-1853..-1843` while the center span deck was `y=63`;
non-pillar bridge cells also lacked direct support below. Root causes in `CityPlanner` were
per-width-column road Y using shallow-water ground elevation and independent bridge deck Y, plus
no direct-support operation under every bridge deck cell.

Corrections in `CityPlanner`:
- `roadSurfaceY(cell)` raises every water column above its water top (`groundY + waterDepth + 1`).
- Each bridge span computes one maximum deck Y across all width columns and uses that same dry
  elevation for every deck cell/edge.
- Every bridge deck cell receives a direct support block below (`deep bridge deck support`); piers
  are emitted at component endpoints and every third span row (`bridgeSupportSlices`).
- `RoadWalkabilityValidator` validates actual dry surface/no waterlogging, deck support, path
  continuity, stair-resolved vertical steps, endpoint/network connection and bidirectional
  traversal. `RoadWalkabilityValidatorTest` covers submerged endpoints, waterlogged deck/approach,
  one-sided endpoint, vertical discontinuity/full-block step without stair, missing deck support and
  deck/approach gap; `CityPlannerTest` includes the planner-level water bridge dry/supported test.

## 2. New Create production facilities (outside default catalogue)

Verified against Create 6.0.10; all use real Create millstone recipes with vanilla outputs and
`requires_create=true`, unique structures, required non-empty `farm.expected_inputs`, and full
physical warehouse material flow. They are ordered after the existing three NWU definitions so the
default 30+3 selection still chooses aggregate mill, clay works and farm first.

| ID | Size | Recipe (verified Create 6.0.10) | Scenario A origin | Build ledger | Scenario A result |
|---|---|---|---:|---|---|
| `newfrontiers:nwu_frontier_flint_works` | 13×6×11 | `minecraft:gravel` -> `minecraft:flint` | `754,64,708` | 205/205 exact | COMPLETED; input chest `756,69,714`; millstone `756,67,714`; 8 gravel -> 8 flint observed `POWERED`, collected to `870,74,699` |
| `newfrontiers:nwu_frontier_sand_mill` | 11×6×13 | `minecraft:sandstone` -> `minecraft:sand` | `758,66,654` | 203/203 exact | COMPLETED; input chest `766,71,660`; millstone `766,69,660`; 8 sandstone -> 8 sand observed, collected to `870,74,699` |
| `newfrontiers:nwu_frontier_terracotta_mill` | 13×6×13 | `minecraft:terracotta` -> `minecraft:red_sand` | `742,64,688` | 237/237 exact | COMPLETED; input chest `745,69,696`; millstone `745,67,696`; 8 terracotta -> 8 red sand observed, collected to `870,74,699` |

Evidence: `production_operational.json`, `production_restart.json`, `scenario_a_physical_audit.json`.
Saved-Anvil whole-world container scan after a clean stop/restart: millstones empty, destination
chest `870,74,699` holds exactly `{flint:8, sand:8, red_sand:8}`, whole-world totals are exactly
`flint=8, sand=8, red_sand=8` (no duplication). All new facility structures had restricted-block
count 0 and one `create:millstone` each. No virtual stock ledger was credited.

## 3. Mine, tower and outpost presets (structural/site presets only)

Eleven new original CC-BY-SA-4.0 building JSON assets were generated and all are listed in
`docs/licensing/ASSET_ATTRIBUTION.md`. Roles: `mine_iron_preindustrial`, `mine_iron_industrial`,
`mine_coal_preindustrial`, `mine_coal_industrial`, `observation_tower_preindustrial`,
`observation_tower_industrial`, `outpost_preindustrial`, `outpost_industrial`.

- **Mines are site/structure presets only.** They contain no ore blocks and make no ore/extraction
  production claim. `ConstructionService.plan`/`planAtRotated` calls bounded loaded-chunk
  `MineSiteSurvey.survey(...)` and fails placement unless actual target ore blocks are found in
  loaded columns; unloaded terrain is never treated as empty. `newfrontiers building minesurvey <x>
  <z> <iron|coal> [radius]` exposes the check. Scenario A live surveys (radius 32, 4,225 loaded
  columns, 545,025 blocks scanned, 0 unloaded columns): iron-pre 1,215 iron ore blocks, iron-ind
  1,239, coal-pre 1,618 coal ore blocks, coal-ind 1,630; structure boxes contain 0 ore blocks.
- **Towers and outposts are structural presets only.** They spawn no population, garrison or
  patrols and preserve later-milestone boundaries; `isObservationTower()/isOutpost()/presetEra()`
  metadata is validated by the loader. `CityPlanService.selectMainCatalog` explicitly excludes all
  mine/tower/outpost roles so the default 30-plot main sequence is unchanged.
- All eight presets were physically built in Scenario A via `construction planat`, all COMPLETED
  with exact ledger, 0 restricted blocks, and saved-Anvil audit: iron-pre `706,64,636` 232/232;
  iron-ind `974,64,816` 411/411; coal-pre `850,64,520` 379/379; coal-ind `1020,64,766` 429/429;
  tower-pre `762,64,726` 370/370; tower-ind `740,63,712` 654/654; outpost-pre `732,71,810`
  372/372; outpost-ind `1038,64,760` 589/589. Key physical counts include ladders on towers
  (11/15), beds/chests on outposts, and rails/chests on industrial mines; mines contain 0 ore
  blocks, and no barrier/command/structure/spawner/structure-block restricted blocks were found in
  any of the 11 new structure boxes.

## 4. Persistent inter-settlement footpaths

New package `com.newfrontiers.footpath`:
- `FootpathRoute`: stable identity `FootpathRoute.stableId(a,b,dimension)` (order-independent,
  dimension-scoped); persisted points include x/y/z, bridge flag and water depth; bounded max 4,096
  points; statuses `PLANNED`, `IN_PROGRESS`, `COMPLETED`, `BLOCKED`.
- `FootpathNetworkPlanner`: deterministic per-dimension MST; route edges are compact (no duplicate
  routes for a settlement pair) and stable under ordering.
- `FootpathRouteBuilder`: one-wide `minecraft:dirt_path` path with `oak_stairs` elevation
  transitions, obstruction clearance, existing road-surface reuse (including oak stairs), dry
  bridge deck detection for water depth >5, direct support under every deck cell, periodic pier
  shafts to bed/ground, and `RoadWalkabilityValidator` validation. It rejects unloaded path columns
  without force-loading and rejects submerged decks.
- `FootpathService`: `planNetwork()` uses loaded settlement road/entrance endpoints, plans stable
  IDs, retries/updates previously `BLOCKED` or `PLANNED` routes idempotently without duplicating,
  leaves COMPLETED/IN_PROGRESS routes untouched, and reconciles route status from project status.
  `buildRoute()` creates normal `ConstructionService.planCityBlueprintSiteworkJob` sitework (normal
  central-warehouse material reservation/consumption) owned by the deterministic first settlement;
  completed routes return `reused=true, operations=0`; in-progress route IDs are reused; blocked/
  unloaded/infeasible routes are recorded as `BLOCKED` without mutation.
- `RoadRoutePlanner` remains deterministic and bounded; the default callers retain the 24,000-node
  bound, while footpaths call the overload with the 128,000-node inter-settlement bound and an
  admissible Manhattan A* heuristic (needed for ~200+ block inter-settlement routes). All reads are
  loaded-chunk-only; no force-loading is done by planner/executor.
- Persistence: additive optional top-level `footpaths` list on schema 12 via
  `NewFrontiersWorldData.footpaths()/footpath()/addFootpath()/updateFootpath()`, including
  malformed-record quarantine and settlement-deletion cleanup. `ServerLifecycle` starts/stops the
  service; commands `newfrontiers footpath plan|list|inspect <route>|build <route>|reconcile`.

### Acceptance Scenario B — fresh natural water-crossing world

`run/asset_pipeline/settlement_generation_2_3/server/NF_Settlement_Gen23_Water` (fresh seed
161803398, two dry-bank settlements `Gen23_Water_West` and `Gen23_Water_East`, both with normal
sitework roads and completed 16-container warehouses). Planned route
`5212e5e3-2440-3f33-82b7-08d5bc99dc04` start `717,71,821` -> end `861,84,672`, 304 points, crosses
the natural stream at `x=756..763,z=784` (depths 1..5; shallow-fill support, no bridge flag).
Saved-Anvil audit `footpath_scenario_b_audit.json`: **valid=true**, 0 errors; 229 dirt_path cells,
36 stair cells, 37 walkable stair steps, all supports present, natural wet cells absent, both
endpoints have adjacent real settlement road blocks (`stone_bricks/gravel/coarse_dirt/clay/
oak_stairs` at start; cobblestone at end). Build project `6c758087-b3df-40a1-a1ea-5e169563a3df`
COMPLETED with exact 281/281 materials (`cobblestone 21, dirt_path 226, oak_stairs 34`). Idempotent
`footpath plan` after build/restart returned `created=0 existing=1 blocked=0`; `footpath build`
returned `status=COMPLETED operations=0 reused=true`; clean restart kept the route and physical
path unchanged (`footpath_scenario_b_restart.json`).

### Acceptance Scenario C — fresh deep-water bridge world

`NF_Settlement_Gen23_Bridge` (fresh world, same seed; two dry-bank settlements `Gen23_Bridge_West`
and `Gen23_Bridge_East` with normal roads/warehouses). The isolated acceptance water channel was
prepared by deepening existing water columns in the test river/pool to depth ≥9 along the route
corridor so the deep-water branch of the corrected bridge code is exercised; no route blocks were
pre-built. Planned route `4cf52bda-4162-3bf7-b0d4-9c96e5864c8e` start `717,71,821` -> end
`861,84,672`, 306 points, **8 bridge cells** at `x=756..763,y=63,z=784`, `shallowFills=0`.

Saved-Anvil audit `footpath_scenario_c_bridge_audit.json`: **valid=true**, 0 errors; every route
cell is dry (`dirt_path`/`oak_stairs`/reused road surface), has a solid block below, is contiguous,
all vertical steps are stair-resolved, and endpoints are adjacent to real settlement road surfaces.
Every bridge cell has a direct cobblestone support below at `y=62`; pier shafts at indices 76, 78,
80, 82, 83 (start/end/periodic) reach the channel bed with 8 cobblestone blocks each; open water
remains visible beneath non-pier deck cells. Build project
`516cabd6-9a30-4acc-8522-c93aa3f3e71d` COMPLETED with exact 317/317 materials (`cobblestone 48,
dirt_path 233, oak_stairs 36`). Clean restart check (`footpath_scenario_c_restart.json`): route
persisted COMPLETED with 306 points; `footpath plan` `created=0 existing=1 blocked=0`;
`footpath build` `operations=0 reused=true`; project remained COMPLETED exact 317/317, 863
adaptation ops, 0 remaining reserved/missing.

### Scenario A material reconciliation disclosure

Scenario A (`NF_Settlement_Gen23_Uneven`) normal workflow: fresh world seed 161803398, settlement
`Gen23_Uneven` `79312cac-e4fa-4493-a67e-dc7e1f5707b9`, anchor `869,73,695`, `GEN2_DEFAULT`
planningVersion 2.1.0, capacity `30+3/30+3`, sitework preparation 18,055 ops / 7,104 items
COMPLETED exact, central barn/warehouse `9642aed1-1fac-4574-8770-e85aea12c160` COMPLETED with
required 3,684 but consumed 3,126 because 558 matching cobblestone cells were already matching
after preparation and skipped. The 558 leftover cobblestone items remained physically in staging
chest `866,150,674` (verified by saved-Anvil inventory scan: `8×64 + 11 + 35 = 558`); they are
reported as physical residual, not consumed. All three existing Gen2.2 production facilities and
all 11 new structures were built through the normal construction/material flow; all new project
states verified COMPLETED on final restart. The 30 main plots were planned/reserved (capacity
unchanged) and the sitework prepared their footprint, but they were not all individually built in
this 2.3 world; full 30-plot construction evidence remains the 2.1/2.2 historical acceptance.

## 5. Isolated-world setup disclosures and limitations

- Gen2.2 sitework's existing clear guard did not excavate natural `sweet_berry_bush` flora on some
  setup worlds; in isolated acceptance setups these flora blocks were cleared via admin commands
  before resuming the existing sitework project (all project operations still executed; no plan
  ops skipped). Scenario B/C footpath build also encountered pre-existing settlement road solid
  blocks at cells where the early builder had not recognized `oak_stairs` as an existing road
  surface and a flat road surface at a planned step; the builder was corrected to reuse
  `oak_stairs` and to emit climbable stair operations on allowable road surfaces, with regression
  tests. In the already-partial Scenario B project those few cells were cleared/resolved in the
  isolated world; Scenario C built cleanly with the final code without cell edits.
- Scenario C acceptance required deepening the isolated water channel so all crossing columns
  exceeded bridge depth; both landing banks remained natural low banks. High-bank cliff-height
  bridges were **not generalized** by the 2.3 footpath planner/builder and were not accepted in
  2.3; this limitation was subsequently resolved by the pre-2.8 Bridge Engineering Hardening
  milestone (`docs/PRE_2_8_BRIDGE_HARDENING.md`); the 2.3 historical result remains unchanged.
- Screenshots (`run/asset_pipeline/settlement_generation_2_3/reports/screenshots/`): 12 Scenario A
  images (overview + 11 new structures), 3 Scenario B images (route overview, crossing, west road
  connection), 4 Scenario C images (route overview, bridge side water view, oblique landing view,
  deck close-up). Desktop screenshots include the Windows window frame/taskbar; all images are
  in-game real client captures with HUD hidden.
- Client/visual inspection was spectator fly-by screenshots; no first-person walking/jumping
  traversal script was recorded. Bidirectional traverseability was verified by
  `RoadWalkabilityValidator`/unit tests and saved-Anvil cell/support checks, not by a recorded player
  WASD traversal. Performance numbers are single-run command/execution wall timings in local
  evidence (`performance_profile.json`), not a profiler trace or long-duration tick benchmark.

## 6. Verification and local evidence index

- JUnit: **570 tests, 0 failures, 0 errors, 0 skipped** (`tests_full_final.log`).
- Required GameTests: **46/46 passed** in 1.733 s (`gametest_final.log`).
- Full build + `validateLicensing` + `validateReleaseLicensing`: **BUILD SUCCESSFUL**;
  dev license validation errors=0 warnings=0; release license validation errors=0 warnings=0
  (397 source/config files checked; JAR `newfrontiers-0.1.0.jar` 1,936,304 bytes / 661 entries,
  26 building JSONs, all required license files, `license="GPL-3.0-or-later"`, 0 third-party or
  embedded-JAR entries). Evidence: `build_final.log`, `reports/validation/verification_summary.json`,
  `reports/validation/jar_inspection.json`.
- Files: `reports/validation/construction_ledger.json`, `scenario_a_physical_audit.json`,
  `production_operational.json`, `production_restart.json`, `mine_survey_live.json`,
  `uneven_project_states.json`, `footpath_scenario_b_audit.json`,
  `footpath_scenario_b_restart.json`, `footpath_scenario_c_bridge_audit.json`,
  `footpath_scenario_c_restart.json`, `performance_profile.json`,
  `reports/screenshots/*`, `reports/blueprints/*`, `external_research/*`.
- License: all new Java/Python files carry GPL-3.0-or-later SPDX + 2026 New Frontiers contributors
  copyright; new building assets are original CC-BY-SA-4.0 and listed in
  `docs/licensing/ASSET_ATTRIBUTION.md`; third-party mods were researched only in isolated sandbox
  (`docs/research/SETTLEMENT_GENERATION_2_3_EXTERNAL_RESEARCH.md`) and not bundled.

## 7. Generation 2.4 / 2.5 boundaries

See `docs/ROADMAP.md` and `docs/research/SETTLEMENT_GENERATION_2_3_EXTERNAL_RESEARCH.md`. Summary:
Generation 2.4 (NOT STARTED) covers optional absent-safe WorldEdit interoperability/terrain and
high-bank bridge generalization; Generation 2.5 (NOT STARTED) covers optional client-only,
read-only Xaero World Map/Minimap route/waypoint visibility. Neither adds a dependency or bundles
third-party code/assets in 2.3; external research artifacts remain in the ignored sandbox with
exact versions/sources/checksums recorded.
