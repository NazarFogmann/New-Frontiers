# Settlement Generation 2.1 — Production Integration & Verified Scope

> **Historical note:** this document records the 2.1 mission snapshot. Generation 2.2
> (`docs/SETTLEMENT_GENERATION_2_2.md`) closes the documented production-2/3 blocks, live Create
> output verification, the two legacy GameTest failures, and the real stony-peaks/rolling-meadow
> physical builds, and fixes farm rotation/persistence, contained basins, apron/sitework ordering and
> profiling gaps.

**Status:** implemented and integrated as the default new-settlement generation path; local mission
evidence retained under ignored `run/asset_pipeline/settlement_generation_2_1/`.

## What is implemented and verified

- **Default routing:** `newfrontiers settlement create` invokes `CityPlanService.createDefaultSettlement`
  and persists a full-capacity Generation 2 blueprint before any world block is changed. It logs
  `generationPath=GEN2_DEFAULT`, the fixed anchor, capacity, validation result and production inventory,
  and never silently falls back to legacy feasibility/territory planning or a reduced capacity.
- **Legacy compatibility:** existing settlements without a blueprint continue to load and use legacy
  workflows. `newfrontiers settlement createlegacy` is the explicit administrative compatibility path
  for deliberately creating a legacy settlement. On a settlement with a persisted Gen2 blueprint,
  legacy layout-generation commands (`territory plan/prepare`, `settlement plan`, `construction
  smooth/perimeter plan/road plan/footprintprep`, and related legacy generators) are blocked with an
  explicit diagnostic, preventing a second conflicting layout.
- **Terrain hardening:** default creation searches a bounded loaded-chunk anchor grid for a usable
  central-warehouse footprint (relief-limited for pre-prep foundation safety, not over the settlement
  centre), reports explicit infeasibility when no full 30+3 plan is possible, and never force-loads
  chunks. The planner distinguishes feasible, adapted, bridged/fill, infeasible and unloaded terrain;
  measured vegetation/tree obstruction height is cleared in sitework operations for pads, roads and
  walls; explicit `maxSiteworkOps` budget replaces the old hard 19,000-op cap.
- **Full construction:** all 30 main plots, the central barn/warehouse and the single compatible real
  Create production facility (`newfrontiers:nwu_frontier_farm`) were physically built in an isolated
  acceptance world using `ConstructionService`/`ProjectExecutor`, real warehouse containers and exact
  material consumption. The saved-Anvil audit matched 21,290 building block IDs with 0 mismatches,
  all 2,864 road block operations with 0 mismatches, and all 1,568 perimeter wall block operations
  with 0 mismatches. Road slope transitions emit stair states (252 cells in acceptance world).
- **Organic perimeter:** wall palette extraction now keeps a coherent solid body/foundation/cap palette
  (`packed_mud` body/cap, solid foundation set) rather than mixing fence/log/decorative blocks into
  wall bodies. Gates/passages/natural openings retain explicit semantics; physical wall columns are
  stepped from exposed terrain upward with no floating or missing planned wall columns in the audit.
- **Progressive population/restart:** preparation was interrupted after partial material delivery and
  again mid-progress, restarted, reconciled with identical progress/consumption (no duplicates), and
  completed with exact accounting (9,208 prep items; barn 2,689; 30 main plots + 1 production plot
  exact). A further restart mid-population (after barn + 15 main + production-1) preserved all
  completed projects/buildings and allowed the remaining 15 main plots to complete. Final restart
  retained `33 completed projects`, `33 building instances` and the active warehouse.
- **Material accounting:** total physical required = delivered = consumed = 30,486 items across
  sitework, barn and 31 plots; reserved/missing/available/remaining warehouse stock all zero; no
  virtual inventory was used.

## Blocked / not verified

- **2 of 3 production plots are BLOCKED, not completed.** For `north_american` + `new_world_union`
  only one compatible non-duplicate Create farm definition exists (`newfrontiers:nwu_frontier_farm`,
  unique). The other two plots remain explicitly documented reserved/blocked capacity plots with no
  fabricated substitute; `cityplan buildplot` refuses them with a clear diagnostic. Production-1's
  Create components (`water_wheel`, `shaft`, `gearbox`, `millstone`) are physically present; live
  production output/kinetic operation was not verified.
- **GameTests:** dedicated-server GameTest execution completed 46 tests in ~1.9 s with 2 required
  failures (`multisourcerealchestsbuildslot...heavystructure`-style multi-source bed/heavy-structure
  and competing-projects-no-double-claim tests); this is recorded separately from the green JUnit
  suite (537/537) and was not caused by Gen2.1-specific changes (legacy behavior unchanged when no
  blueprint exists), but the suite is not claimed green.
- **Difficult mountain matrix:** deterministic synthetic terrain matrix covers all 12 required
  scenarios (flat, rolling, steep hills, constrained river bank, lakeside, mountain foothills, rocky
  obstacles, shallow depressions, deep holes/ravines, irregular vegetation, combined water/slope/
  obstacles, insufficient capacity), with feasible scenarios reaching full 30+3 and constrained/
  insufficient scenarios reporting explicit infeasibility without shrinking. Real acceptance-world
  validation covered flat lakeside full build and river-constrained preview rejection; a full real
  `stony_peaks` build was not performed.
- **Rolling physical preparation:** rolling full 30+3 planning is covered by the synthetic matrix and
  prior Gen2.0 real evidence; the 48k sitework budget now accommodates plans above 19k, but rolling
  physical preparation was not re-executed in the 2.1 acceptance world.
- **Road/wall aesthetics:** block-level surface, curb/edge blending, stair slope cells, bridge deck/
  rail/pillar generation and coherent wall body palette are implemented; curved road centerlines are
  block-rasterized and deep bridges remain synthetic-test verified rather than observed in the flat
  acceptance plan (0 deep bridge cells). Ground-level visual inspection confirmed coherent built
  streets, buildings, farm and wall/gate but not every wall segment from every angle.

## Commands

`newfrontiers settlement create ...` (default Gen2), `newfrontiers settlement createlegacy ...`
(explicit compatibility), `newfrontiers cityplan ...` (analyze/generate/generatewith/previewat/
inspect/show/compare/validate/export/plots/roads/perimeter/terrain/status/prepare/reconcile/planbarn/
buildplot/config show).

## Persistence

World schema remains **12**. Blueprint archives remain an optional additive `settlementBlueprints`
tag with gzip-compressed JSON byte arrays; malformed archive records are quarantined per record.
Legacy schema-12 records without an archive are unchanged. Gen2 settlements enforce persisted
capacity (default 30 main + 1 barn + 3 production = 34 reserved) in `SettlementBuildingCap`;
legacy settlements retain the hard 30 cap.

## Generation 2.3 terrain/bridge correction note

The Gen2.2 road bridge defect (submerged deck edge cells and missing deck support on a stony-bridge
span) is corrected in `CityPlanner`: water columns are raised above the water surface, each bridge
span shares a single maximum deck elevation across its full width, every bridge deck cell receives
direct support below, and piers are placed at endpoint/every-third span rows. `RoadWalkabilityValidator`
now physically audits dry decks/approaches, waterlogging, continuity, walkable stair-resolved steps,
direct support and endpoint road/network connections in both directions. Regression tests and fresh
water-crossing footpath/bridge acceptance are documented in `docs/SETTLEMENT_GENERATION_2_3.md`.
