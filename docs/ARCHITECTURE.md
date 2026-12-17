# Architecture

**Status:** Phases 0–12 are COMPLETE for their documented/approved scopes (Phase 12 has explicit
deferred/nonblocking limitations); Phase 13 has not started.
**Target:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21.
**World schema:** 15 (Phase 8-11 and Settlement Generation 2.1-2.6 state is additive tags; malformed records quarantined; schema-12->13 creates durable legacy NPC/lifecycle identities, schema-13->14 adds `factionTerritories`/`mapRevision`, and schema-14->15 adds empty `armoryProcurements`/`npcLoadouts`/`npcPurses`/`moneyLoot`/`deathRecoveries` without fabricating items, purses or territory).

## 1. Architectural principles

1. Server is authoritative; clients display and request.
2. Minecraft world state is authoritative for blocks, containers, inventories, entities and
   combat. New Frontiers never fabricates physical resources, damage, loot or free items.
3. Physical and abstract state are explicit and separate.
4. Settlement/domain state never depends on loaded chunks. Unloaded chunks/entities are unknown or
   unresolved, never implicitly dead or empty; no settlement chunk force-loading and no offline
   progress.
5. Long-running work is bounded, cursor-fair, resumable and cancellable through the scheduler.
6. Create owns real railway/kinetic behavior; Superb Warfare owns its real weapons/vehicles.
   New Frontiers plans, supplies and verifies through isolated adapters without copying/bundling
   third-party code/assets.
7. Persistence is versioned, additive and migration-aware; malformed records are quarantined
   rather than silently discarded or guessed.
8. No silent duplication at active/background transitions or UUID-keyed replay operations.

## 2. Build and package boundaries

One Gradle module (`com.newfrontiers`) with package-level domain boundaries:

```text
com.newfrontiers
  NewFrontiers                 mod entry point and registration
  core
    config                     ModConfigSpec settings and bounds
    server                     ServerLifecycle attach/detach and runtime wiring
    simulation                 session clock, bounded SimulationScheduler, metrics
    persistence                NewFrontiersWorldData (SavedData schema 10), additive stores
    commands                   /newfrontiers command tree
  settlement                  SettlementRecord, stages, identity, service facade
  npc                         NpcRecord, NpcEntity, NpcService (identity/projection/melee)
  culture                     blocs, cultural branches, reloadable content definitions
  economy                     StockLedger, production, currency journal, wallets
  construction                building definitions/loader, planner, ProjectExecutor, farms
  logistics                   waypoint graph, connections, routing, logistics requests
  infrastructure              data-driven infrastructure projects and validation
  politics / diplomacy        relations, reputation, agreements, conflicts, history
  railway                     stations/trains/routes/construction/cargo/tariffs + Create adapter
  background                  Phase 9 active/background simulation and event queue
  caravan                     Phase 9 virtual overland numeric caravans
  military                    Phase 10 organizations, assets, missions, reflective SW adapter
  urban                       Phase 11 survey, streets, parcels, access BFS, occupancy/jobs
  market                      Phase 11 catalog, offers, physical trades, finished purchases
  regional                    Phase 11 growth/stages/specialization, migration, founding, events
  warfare                     Phase 11 diplomacy filtering, combat events, target goal, teams, ammo
  integration                 Create/Superb Warfare presence detection and isolated adapters
  world                       GameTest suites (including Phase 11 GameTests)
```

Superb Warfare 0.8.9.2 is a mandatory runtime dependency as of Generation 2.6; integration access is
isolated behind reflective adapters and real runtime capability APIs. No Superb Warfare type appears
in core domain signatures or compile-time imports, and the SW jar is never linked or bundled.

## 3. Runtime lifecycle and scheduling

`ServerLifecycle` starts services on server start and stops/clears them on server stop. All world
mutation and registry access occurs on the server thread. Periodic work is registered through
`SimulationScheduler` with keys preventing duplicate pending tasks and categories for metrics:

| Service | Task | Bounded pass |
|---|---|---|
| Construction | `construction:tick` | configurable interval, projects/block budgets |
| Background simulation | scheduled batch | interval/budget; max settlement slice per pass |
| Infrastructure | scheduled pass | bounded need/project/block batches |
| Military | `military:tick` (default 20 ticks) | asset reconciliation/mission observation |
| Urban | `urban:tick` (every 20 ticks) | 2 settlements / 1 parcel, 32 survey samples, 4 street blocks |
| Market | `market:tick` (every 60 ticks) | 4 settlements / 6 trades, cursor-fair offers/procurement |
| Regional | `regional:tick` (every 60 ticks) | 4 settlements, ≤4 migrations, ≤2 foundings, cooldown guard |
| Warfare | `warfare:tick` (every 20 ticks) | team/target refresh and metrics |

The scheduler uses session/game ticks for due times; `System.nanoTime()` only measures execution
budget. On restart a fresh scheduler starts; no offline catch-up is applied.

## 4. Core domain and persistence interactions

- `NewFrontiersWorldData` is the overworld `SavedData` authority. `SettlementRecord`,
  `NpcRecord`, economy, diplomacy, construction, logistics, infrastructure, railway, background,
  military and Phase 11 records are immutable validated records with explicit NBT serialization.
- `NpcRecord` identity is separate from `NpcEntity` entity UUID. Entity unload preserves the
  record; duplicate/unlinked entities are reconciled in loaded chunks only. Generic peaceful NPCs
  have no wandering goal; Phase 11 registers `NpcFactionTargetGoal` and vanilla `MeleeAttackGoal`
  for conditional faction combat.
- `SettlementEconomy` holds the abstract `StockLedger` and currency journal; physical containers
  are measured/extracted directly and never duplicated into hidden item stacks. `WalletService`
  owns UUID-keyed player wallets separate from settlement treasuries.
- `StructureBlueprint`/`BuildingDefinitionLoader` validate data-driven definitions and optional
  `max_stage`; `ProjectExecutor` places blueprint blocks one by one, extracting real items and
  refunding a failed placement. `ConstructionWorld`/`MaterialStore` abstract real world/container
  access for tests and server use.
- Multi-source supply (`MaterialSupply`): bounded scan of up to 64 candidate containers within 12
  blocks (vertical ±3), max 4 sources per project, max 64 slots per source. All-or-nothing deterministic
  reservation across real containers owned by the nearest settlement; persisted soft claims
  (`MaterialReservation`) on `ConstructionProject` are decremented on consumption, released on
  pause/cancel/completion, and preserved for legacy single-container projects. No virtual inventory,
  no force-loading, no double reservation; retry scans are bounded by a 20-tick interval.

## 5. Phase 11 urban architecture

`com.newfrontiers.urban` owns `UrbanPlan`, `UrbanCell`, `StreetSegment`, `ParcelRecord` and
`UrbanService`:

- Survey samples bounded radius/step cells and explicitly distinguishes unloaded/unknown cells
  from buildable ground/water/slope; cells persist in the plan with a survey cursor.
- `planStreet` chooses horizontal 16-block gravel street segments on z-offsets
  `{0, ±20, ±40, ±60, 80}`, skips positions crossing existing parcels/buildings/projects, checks
  loaded terrain/ground/air, then places real gravel extracted from the settlement storage
  container one block at a time with refund on failed placement.
- Parcel planning validates site air policy, solid ground under every footprint cell, road
  adjacency, and a blueprint walkable BFS from the building entrance (at entrance foot level with
  floor support) to the north boundary face. Any reachable boundary exit (porch/garden path) can
  anchor to a street anchor, allowing sourced buildings whose door is not on `z=0`.
- Completion revalidates a real-world BFS path from entrance to a boundary cell adjacent to a
  real gravel street block with at most a one-block step to street level. Failed/blocked material
  or chunks pause without force-loading.
- Occupancy assigns unique unlinked resident records/jobs to completed housing/workplaces.
- Building selection prefers lower priority definitions; phase 11 sourced unique definitions use
  priorities 10/20 (housing) and 15 (workshop) ahead of custom fallback definitions.

## 6. Phase 11 market and economy architecture

- `FinishedItemCatalog` loads `data/newfrontiers/market/finished_items.json` (six verified Superb
  Warfare 0.8.9.2 registry ids with explicit base/min/max prices).
- `MarketService` resolves a loaded commercial building's `functional_offsets` to a real
  `Container`; without a physical container, no offers are refreshed.
- Bounded offers track type (`SETTLEMENT_BUYS_RAW`, `SELLS_RAW`, `RAW_FOR_FINISHED`), item/unit
  counts, credit budget, bounded demand/stock, store position, tick lifetime and status.
- Raw-for-credits trades transfer existing settlement treasury credits to the player wallet via
  `WalletService` and place real raw goods into the market container.
- Raw-for-finished barter consumes real raw goods from player inventory/container, stores them
  physically, removes the finished item from physical market stock and delivers it to the player.
- Finished purchases (`purchaseFinished`/`completePurchase`) use UUID idempotence, check catalog
  and bounds, debit treasury currency as a tracked monetary sink, deliver real item stacks to a
  loaded physical container, verify delivery, and refund once on failure. Raw crafting materials
  are never consumed for these purchases.
- `MarketService` also performs bounded military auto-procurement and `monetaryReport()` totals.
  It does not claim complete economic equilibrium or an anti-inflation guarantee.

## 7. Phase 11 regional architecture

`RegionalService` computes persisted specialization profiles and grounded growth/stage decisions
from food stock, housing capacity, jobs, completed buildings, market/workshop presence, treasury,
active conflict and transport links. It advances idempotent abstract migrations (no entity
teleportation; existing unlinked NPC identities are transferred/reused or unique residents
created), plans/constructs physical 3×3 oak-plank + campfire founding camps from real source
container materials with physical block verification, records bounded regional events and applies
restricted auto-settlement conditions/cooldown. Auto-settlement requires population ≥18, stage
≥TOWN, market presence, no active conflict and a long cooldown.

## 8. Phase 11 warfare and Superb Warfare architecture

- `FactionDiplomacy` derives `SAME`/`ALLIED`/`AT_WAR`/`CEASEFIRE`/`NEUTRAL`/`UNKNOWN` solely from
  persisted Phase 5 diplomacy/conflict state. Only active conflict between different blocs is
  hostile.
- `NpcFactionTargetGoal` selects nearby `NpcEntity` targets only when `FactionCombatRuntime`
  validates hostility; `NpcEntity` uses vanilla `MeleeAttackGoal` with 4 damage attributes.
  `FactionCombatRuntime`/`FactionCombatEvents` cancel non-hostile incoming damage, record observed
  damage/kills/casualties from real vanilla events and update population/relations/engagement
  records without fabricating damage.
- `FactionCombatService` synchronizes scoreboard teams for active conflict blocs and turret owners
  from persisted data so Superb Warfare's targeting can distinguish own/allied/neutral/hostile
  entities; ceasefire removes teams. It validates loaded targets and records metrics.
- `MilitaryService.reconcileAssets` observes real SW vehicle inventories via
  `AssetSnapshot.ammoCount`; observed decreases write bounded `AMMO_CONSUMED` engagements and
  `AMMUNITION_CONSUMED` regional events. No ammo is spawned or minted.
- Persisted conflict/ceasefire state and team rebuild provide restart recovery. Verified
  limitation: SW turret AI still prioritizes vanilla hostile mobs over NPC targets.

## 9. External building assets and datapack path

`BuildingDefinitionLoader` scans `data/newfrontiers/buildings/*.json` from the mod and enabled
resource packs/datapacks. Definitions support compact `operations` and explicit `structure.blocks`
(≤20,000 entries), optional `entrance_offset`, `functional_offsets`, `residential_capacity`,
`workplace_jobs`, `zone` and provenance metadata. `StructureBlueprint.itemIdFor` maps wall
signs/torches/banners/redstone wire to canonical item ids so derived material accounting matches
real items.

`tools/schematic_convert.py` passively parses gzipped Litematica `.litematic`, Sponge `.schem` and
vanilla structure `.nbt`, reports palette/dimensions/prefilled inventories, supports clockwise
rotation and half-open crop, refuses prefilled inventories, and writes building JSON. Three
externally sourced schematics (Bloxelizer, PhantomMarket, Planet Minecraft) were converted into a
local external datapack and physically verified on a dedicated server. Because redistribution
permission is unclear, raw and converted assets remain local under ignored
`run/external_schematics/` and are not bundled. Sourced assets cover two house definitions and one
small workshop/residence; other categories remain original custom fallback definitions.

## 10. Integration boundaries

- **Create 6.0.10** is required (`type="required"` in `neoforge.mods.toml`, range
  `[6.0.10,6.1.0)`). Create owns real trains/stations/schedules/packages and kinetic machinery.
  New Frontiers plans routes/tariffs and verifies physical cargo through isolated adapters.
- **Superb Warfare 0.8.9.2** is required (`type="required"`, range `[0.8.9.2,0.9.0)`) for the
  Generation 2.6 profile; the isolated reflective bridge fails closed with `INIT_FAILED` if the
  version is present without its expected API classes and NeoForge rejects absence/other versions.
  `SuperbWarfareAdapter`/`ReflectiveSuperbWarfareAdapter`/`SuperbWarfareEventBridge` use reflection
  only, no compile-time SW imports or code/assets. With SW absent the server boots, the bridge
  stays inactive and SW-requiring actions report an unavailable diagnostic.
- **Kotlin for Forge 5.13.0** is required (`type="required"`, range `[5.13.0,6.0.0)`) as Kotlin
  runtime/provider; it has no gameplay content.
- Datapack definitions (cultures/blocs/buildings/market catalog/infrastructure) are validated on
  reload and never overwrite persisted world state.

## 11. Threading and testing

Registry/world mutation, saved-data serialization snapshots, scheduler passes and adapter world
access run on the server thread. Datapack parsing runs on the reload executor then applies on the
main thread. No `Level`/entity/block-entity access occurs off-thread.

Testing layers:
- **Unit (JUnit, 491 tests):** pure record/ledger/pricing/planner/combat-filter/persistence tests,
  multi-source reservation/rollback/restart/cancellation/competition tests and max-stage planner tests;
  plus Phase 12 operations coordinator and economic profile tests.
- **GameTests (44 required, NeoForge):** real block placement/materials/access, interrupted
  construction recovery, physical market/finished delivery, occupancy/growth/target filtering,
  logistics/infrastructure/railway/diplomacy/background/military regressions.
- **Dedicated server:** real p01 market/regional/warfare scenarios, clean p03 sourced-schematic
  build/state/access/material/restart checks, no-SW fallback boot.
- **Performance:** Phase 11 synthetic bounded-pass smoke check; Phase 12 (partial) real
  dedicated-server normal-tick profiling at 10/50/100 seeded background settlements (mostly
  unloaded, 25 s windows, not full active-workload profiling); Phase 9/10 measurements documented
  in their phase reports.

## 12. Known technical risks and limitations

| Risk | Mitigation / disclosure |
|---|---|
| Create internal API changes | Version range pinned; isolated reflective probes/adapters; fail closed |
| SW GPL/ARR licensing ambiguity | Reflective boundary only, no linking/copy/bundling; permissions required for redistribution |
| SW turret targeting priority | SW AI prioritizes vanilla hostile mobs; New Frontiers supplies teams/guards/target validation only |
| Unloaded chunks/entities | Explicit unknown/unresolved handling; never treated as dead/empty; no force-loading |
| Save growth | Bounded histories (offers/transactions/events/engagements), compact records |
| Duplicate physical/abstract state | Explicit ledgers, real container extraction/verification, UUID idempotence |
| External schematic licensing | Local-only raw/converted files, external datapack path, not in mod jar |
| Phase 11 coverage gaps | Only two houses + one small workshop sourced; other categories use original definitions |

## 13. Phase 12 partial operations coordinator

`com.newfrontiers.operations.CivilizationOperationsService` (Phase 12 complete for approved scope,
with documented deferred/nonblocking limitations) is a bounded scheduler task (`operations:pass`, every 100 ticks, category
`operations`, max 2 settlements/1 dispatch) wired in `ServerLifecycle`. It connects bread deficits
with settled stock surplus/reserve, same-dimension enabled waypoint routes restricted to
`road`/`abstract` logical modes, Phase 5 trade treaties and active-conflict blocking, and existing
`CaravanService` ledger dispatch. It writes bounded `OPERATIONS_DISPATCH`/`OPERATIONS_BLOCKED`
records into existing regional event history and uses persisted caravan timestamps for a 2400-tick
duplicate-supply cooldown. `/newfrontiers operations status|settlement|pass|decisions` and
`/newfrontiers diagnostics operations` expose read-only blocker diagnostics. `CaravanService`
blocks hostile trade and fails/refunds in-transit caravans once when war starts. Phase 12 adds no
new persistence store/schema change and does not yet implement physical multimodal cargo transfer
or automated Create railway dispatch; detailed local-only reports are under
`docs/phases/PHASE_12_*` (ignored by Git).


## Settlement Generation 2.1 architecture addition

`com.newfrontiers.planning` is the default new-settlement generator: `CityPlanService` adapts loaded server terrain and authoritative installed definitions into `CityPlanner`, persists immutable `CityBlueprint` revisions in compressed world-data archives, manages explicit preparation/plot lifecycle through `ConstructionService`/`ProjectExecutor`, and reconciles restart/partial progress. `settlement create` calls `createDefaultSettlement`; `settlement createlegacy` is explicit compatibility. `SettlementBuildingCap.limitFor` enforces persisted Gen2 capacity (34 default reserved) while legacy settlements remain capped at 30. Legacy layout commands refuse settlements with active Gen2 archives. `docs/SETTLEMENT_GENERATION_2_1.md` records exact verified scope and blocked/partial criteria.


## Settlement Generation 2.2 architecture and reliability additions

`BuildingDefinitionLoader` now enforces production metadata integrity (farm offsets within structure bounds, required blocks physically present, expected outputs non-empty, output block required, duplicate production asset rejection by structure signature). `CityPlanService.selectProductionCatalog` defensively excludes decorative-only, mismatched and duplicate production assets and exposes real-vs-blocked production inventory. `ProjectExecutor` rotates farm water-source/output/kinetic offsets and persists `FarmRecord.rotation` as an additive optional NBT tag (schema 12 unchanged); `FarmService.observe/collect` honor rotation and mark both source (Create capability) and destination inventories/chunks dirty after collection so collected output cannot reappear after save/restart. NWU production definitions use contained water basins (v2 farm + new aggregate mill/clay works) with explicit entrance openings. `CityPlanner` prepares reserved entrance apron cells (skipping road-owned cells); `TerrainAdaptation` keeps center-door headroom strict while tolerating one-block-higher lateral road edges; `ConstructionService.createSiteworkProject` sorts clear/air ops before fills so block updates (e.g. dirt path under uncleared foliage) cannot cause final-validation mismatches. `SimulationMetrics` adds true server-tick work duration and scheduler task-count sampling between `ServerTickEvent.Pre` and `Post` while retaining the existing tick-period ring; `SimulationMetrics.describe()`/`newfrontiers simulation metrics` report both. Tests: 541 JUnit, 46/46 dedicated GameTests. Details and measurements are in `docs/SETTLEMENT_GENERATION_2_2.md`.

## Settlement Generation 2.3 architecture additions

- **Bridge/walkability correction (`CityPlanner`, `RoadWalkabilityValidator`):** `CityPlanner.roadSurfaceY` raises water columns above the water top and bridge width columns share the maximum deck Y; every bridge deck cell is emitted with a direct support block below (`deep bridge deck support`), with piers at component endpoints and every third span row (`bridgeSupportSlices`). `RoadWalkabilityValidator` physically validates dry surface/no waterlogging, deck support, continuity, stair-resolved vertical steps, endpoint network connection and bidirectional traversal; regression tests cover submerged endpoints, waterlogged decks/approaches, one-sided endpoints, vertical discontinuity/full-block steps, missing supports and gaps.
- **Building metadata and placement gate (`BuildingDefinition`, `BuildingDefinitionLoader`, `ConstructionService`, `MineSiteSurvey`):** optional farm `expected_inputs` is required non-empty for all farm definitions; mine/tower/outpost role names are validated via `isMine()/mineResource()/isObservationTower()/isOutpost()/presetEra()`. `CityPlanService.selectMainCatalog` explicitly excludes strategic preset roles so the default 30+3 plot sequence is unchanged. `ConstructionService.plan`/`planAtRotated` calls bounded loaded-chunk `MineSiteSurvey.survey(...)` for mine roles and rejects placement unless actual target ore blocks are found in loaded columns (unloaded terrain is never treated as empty). `building minesurvey <x> <z> <resource> [radius]` exposes the same check.
- **Persistent inter-settlement footpaths (`com.newfrontiers.footpath`):** `FootpathRoute` stable IDs (`FootpathRoute.stableId(a,b,dimension)`), `FootpathNetworkPlanner` deterministic per-dimension MST ordering, `FootpathRouteBuilder` one-wide `minecraft:dirt_path`/oak-stair plans with obstruction clearing, existing road-surface reuse, water depth bridge detection, direct deck support + periodic piers, and `RoadWalkabilityValidator` validation; `FootpathService` plans network edges, builds sitework through the normal `ConstructionService.planCityBlueprintSiteworkJob` central-warehouse flow, reconciles route status from project state, retries/updates BLOCKED/PLANNED routes idempotently by stable ID, and never force-loads chunks. `RoadRoutePlanner` keeps the default 24,000-node bound for existing callers and exposes a bounded 128,000-node inter-settlement limit for footpaths; its priority queue uses an admissible Manhattan A* heuristic for deterministic long-corridor search. Additive schema-12 `footpaths` NBT persistence is handled by `NewFrontiersWorldData` with malformed-record quarantine and settlement-deletion cleanup. Server lifecycle starts/stops the service; commands: `newfrontiers footpath plan|list|inspect <route>|build <route>|reconcile`.
- **Tests/evidence:** 570 JUnit tests, 46/46 required GameTests; Scenario A/B/C saved-Anvil audits, restart/idempotency evidence, screenshot manifests and profiling under ignored `run/asset_pipeline/settlement_generation_2_3/`. Detailed behavior, acceptance disclosures and limitations are in `docs/SETTLEMENT_GENERATION_2_3.md`.

## Settlement Generation 2.4 architecture additions

- **Native server-authoritative protection (`com.newfrontiers.protection.ProtectionService`, `ProtectionEvents`):** chunk-indexed claims derived from active lifecycle settlements, territory polygons, persisted blueprint envelopes, building/project/farm/warehouse/container bounds and footpath points, refreshed by `NewFrontiersWorldData.protectionRevision()`. `claimAt(Level/ResourceKey, BlockPos)` is bounded to the interaction chunk. Authorization grants lifecycle owner and known same-bloc faction members; administrators require Minecraft permission level >=2 plus explicit persisted `protectionBypasses` entry; console actors with administrative permission are allowed as administrative. `ProtectionEvents` guards break/place/right-click/container/entity interactions, explosions, pistons, lava fluid placement, farmland trample, tool modifications and mutating commands; failed placement resyncs inventory and resets interaction result.
- **Population extinction lifecycle (`com.newfrontiers.lifecycle`):** `NpcRecord` identities are authoritative population; `SettlementLifecycleRecord` (`ACTIVE`/`UNDER_ATTACK`/`DESTROYED`) is reconciled by bounded `SettlementLifecycleService` scheduler pass (`lifecycle:reconcile` every 20 ticks, max 24 settlements/12 transactions). New settlements persist a Founder identity; schema-12->13 migration creates deterministic legacy identities. Quarantined/malformed NPC records matching a settlement block extinction; zero living without complete reconciliation does not release claims.
- **Destruction/conquest transaction engine (`SettlementLifecycleService`):** deterministic tx ID/references, durable state sequence `ELIGIBLE -> PREPARED -> SETTLEMENT_FINALIZED -> TERRITORY_RELEASED -> BALANCE_TRANSFERRED -> COMPLETED`, tariff reservation release, exact-once debit/credit, historical archives, `ConquestEstateAccount` (bounded 64 transactions) and `totalCurrencySupply()` conservation across treasuries/wallets/estates. Active settlement listings/claims exclude destroyed records while historical records/buildings remain.
- **Optional WorldEdit adapter (`WorldEditAdapter`):** reflection-only registration on WorldEdit 7.3.8 `EditSessionEvent`/`Extent` with version gate/absent/unsupported/init-failed statuses; `Proxy` extent guard at `BEFORE_CHANGE` rejects unauthorized protected mutations with default false before dispatch and audits authorized admin/console mutations; actor resolution uses public `Actor`/`Identifiable`/`Subject` interface methods to cross module boundaries safely; no compile/runtime dependency on external jars.
- **Tests/evidence:** 579 JUnit tests (9 new lifecycle/protection/adapter tests), 46/46 required GameTests; isolated Scenario A protection/saved-Anvil evidence, Scenario B/C/D/F lifecycle/quarantine evidence, Scenario E shutdown/restart at all five transaction boundaries, Scenario G WorldEdit runtime matrix under `run/asset_pipeline/settlement_generation_2_4/`. Details in `docs/SETTLEMENT_GENERATION_2_4.md`.

## Settlement Generation 2.5 architecture additions

- **Authoritative territory (`com.newfrontiers.cartography.FactionTerritory`, `TerritoryBoundary`, `CartographyService`):** persistent UUID-keyed dimension-scoped bounded chunk cells (max 4,096/record); bounded 64x64 admin rectangles; `NewFrontiersWorldData` overlap validation/quarantine and `mapRevision`; boundary extraction merges same-owner edges and distinguishes different owners, holes/unclaimed edges and islands; territory is independent from protection claims and is never auto-fabricated.
- **Settlement markers (`MapSnapshotBuilder`, `MapMarker`, `FactionVisuals`):** derived from persisted active settlement/lifecycle records with persisted center/name/faction/category/stage; destroyed records excluded; explicit rename/faction commands (including `newfrontiers:unaffiliated`) update markers; population-only updates do not bump mapRevision; deterministic ARGB colors/symbols feed both protocol and Xaero rendering.
- **Map sync protocol (`com.newfrontiers.network.MapNetwork`, `MapCodec`, `ClientMapCache`, `CartographyService`):** versioned custom payloads, dimension-aware snapshots/deltas bounded to a 1 MiB encoded cap, paged 12,000-byte transfers with CRC32, strict revision/page ordering and stale/duplicate/partial rejection with resync; scheduled 5-tick sync, join snapshots, delta publication and rate-limited resync requests. Diagnostic `snapshot()` is side-effect free with respect to publication state.
- **Optional client-only Xaero adapters (`com.newfrontiers.client.map`):** physical-client Dist.CLIENT event subscriber, `ModList` detection with exact version gates (Minimap 26.6.0 / World Map 1.47.0), independent `ABSENT`/`ACTIVE`/`UNSUPPORTED_VERSION`/`INIT_FAILED` statuses; World Map runtime ASM-generated `ChunkHighlighter` subclass registered through public registry with verified registry list workaround, revision invalidation by `clearAllCachedHighlightHashes` + `prepare(region,false)` + `requestHighlightOnlyUpload`; Minimap third-party waypoint group origin `newfrontiers:settlement_markers` preserving personal waypoints; no compile-time Xaero references and no bundled Xaero code/assets.
- **Tests/evidence:** 590 JUnit tests (11 `CartographyTest` tests), 48/48 required GameTests (2 cartography tests), isolated Scenarios A-H under `run/asset_pipeline/settlement_generation_2_5/`; details/limitations in `docs/SETTLEMENT_GENERATION_2_5.md` and `docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`.

## Licensing policy (2026-12-16 migration)

Original New Frontiers source code and project software materials are licensed under
**GPL-3.0-or-later** (`LICENSE`, `LICENSES/GPL-3.0-or-later.txt`). Original project-owned creative
assets (including original building schematics/structure templates and original artwork if added)
are licensed under **CC-BY-SA-4.0** (`LICENSE-ASSETS`, `LICENSES/CC-BY-SA-4.0.txt`,
`docs/licensing/ASSET_ATTRIBUTION.md`). Distributed forks/derivative modifications must comply with
the applicable copyleft license and preserve notices/source/ShareAlike obligations; private
undistributed modifications do not trigger GPL source-distribution duties; commercial
redistribution is permitted under the applicable license conditions; the project owner does not
endorse unofficial forks/builds. Third-party dependencies/assets retain their own licenses
(`THIRD_PARTY_NOTICES.md`, `NOTICE`); unresolved-redistribution materials are quarantined outside
public distributions. See `docs/LICENSING_AND_PROVENANCE.md` and `docs/audits/LICENSE_MIGRATION_AUDIT.md`.


## 12. Generation 2.6 armory and armed NPC architecture

`com.newfrontiers.armory.ArmoryService` runs on the server lifecycle and bounded scheduler
(`armory:reconcile`, configurable interval/max loadouts per pass). It derives physical stock from
existing loaded `CentralWarehouse` containers, executes idempotent procurement/loadout/death/escrow/
loot transactions on `NewFrontiersWorldData` schema-15 stores, and hydrates `NpcEntity` from the
authoritative `LoadoutRecord`. `NpcRegistry` exposes `Capabilities.ItemHandler.ENTITY` over the
NPC's real 27-slot armory inventory. `SuperbWarfareGunBridge` is the only version-sensitive layer:
it validates Superb Warfare 0.8.9.2's `GunData`/`GunProp` API at initialization and invokes the
native tick/reload/shoot methods on real registered weapons, so projectiles, damage, magazines and
reload consumption remain owned by SW. `ArmoryLoadoutPolicy` maps existing settlement stage and
NPC role to deterministic era/role plans; `ArmoryCatalog` maintains the 15-entry recipe-cost price
table. `HostileMobNpcTargetGoal` attaches only to hostile `Enemy` mobs at entity join (no duplicate
goals) using vanilla target selection. `ProtectionService`/`ProtectionEvents` keep 2.4 behavior
except for a scoped authorization for explosions from an NPC of the protected settlement's own
faction against non-NPC entities so RPG specialists can defend their territory. Combat never
changes territory ownership, and Xaero/map protocol code stays isolated from military logic.

## 13. Generation 2.7 daily-life architecture

`com.newfrontiers.dailylife` adds a server-authoritative routine layer over existing persisted
NPC/armory/building/settlement/protection services. `DailyLifeService` (scheduler key
`dailylife:tick`, round-robin max-NPC pass) evaluates `SchedulePhase` from world day time, validates
completed loaded settlement buildings as worksites by role/category/capacity/standing position,
discovers real loaded bed blocks in building footprints plus bounded home radius, owns canonical
bed reservations (dimension+head key, retention/release rules), performs vanilla
`startSleeping`/`stopSleeping` with `OCCUPIED`/pose/sync updates, and applies combat hold/resume.
`NpcDailyRoutineGoal` (priority 6 below melee priority 2) uses real PathNavigation with bounded
retry/backoff; `NpcEntity` runs `DailyLifeService.onNpcTick` before `super.tick` for immediate
emergency override and publishes synced routine fields. Schema 16 adds `npcSchedules` and
`bedReservations` additively (`migrateV15ToV16`). No new third-party code/assets and no changes to
2.6.1 protection/2.6 armory/2.5 cartography/2.4 lifecycle logic; high-bank cliff bridge remains
NOT VERIFIED/deferred. Evidence: `docs/SETTLEMENT_GENERATION_2_7.md`.

## 15. Generation 2.8 physical trade caravan architecture

`com.newfrontiers.tradecaravan` adds a physical server-authoritative carrier (`TradeCaravanEntity`
with real `SimpleContainer` cargo, synced entity fields, normal `PathNavigation` travel goal and
client renderer), persistent records (`TradeCaravanRecords` shipment/purse/incident) and bounded
`TradeCaravanService` reconciliation (`tradecaravan:tick`). Routes prefer completed
`FootpathRoute` points (including Stage A suspension bridges) with a bounded `RoadRoutePlanner`
fallback. Cargo is extracted/inserted only from loaded active/relocated `CentralWarehouse`
containers; command dispatch validates capacity, destination space and stock atomically. Source
treasury payment is debited into persisted escrow and credited/refunded exactly once using
idempotent currency references; robbery transfers canonical money to the hostile NPC purse and
drops/holds physical stolen cargo; destruction/cancel/recovery reconcile cargo, escrow and
stale carrier copies. `SettlementLifecycleService.totalCurrencySupply()` includes caravan escrow.
Escorts are real `NpcRecord`/`NpcEntity` residents issued through `ArmoryService.ensureLoadout`
(no free gear) with a follow goal yielding to existing combat/routines; hostile NPCs acquire and
physically pursue caravans through a target goal using existing diplomacy hostility and melee/SW
firearm combat. Additive schema 17 adds `tradeShipments`, `tradeCaravanPurses`, `tradeIncidents`
and `migrateV16ToV17`; malformed/orphan records quarantine, settlement removal cleans trade
stores, and no chunks are force-loaded. See `docs/SETTLEMENT_GENERATION_2_8.md`.

## 14. Pre-2.8 bridge engineering architecture

`com.newfrontiers.bridge` adds original data-driven `BridgeAssetDefinition`/`BridgeAssetRegistry`/
`BridgeAssetLoader` JSON assets (`data/newfrontiers/bridges/suspension_{timber,masonry,iron}.json`)
and `SuspensionBridgePlanner`. `RoadRoutePlanner` gains bounded `BRIDGE_SUSPENSION` spans for
steep/high-bank gaps; `FootpathRouteBuilder`/`FootpathService` integrate asset placement into the
existing footpath route/sitework/material pipeline and additive optional `suspension` NBT flag,
with full bridgehead footprint validation and `RoadWalkabilityValidator` checks. Both banks get
portal towers, crossbeams, anchor buttresses and terrain-connected foundations; spans get
stiffened deck beams, stairs for 1-block steps, railings, continuous sagging cables and periodic
hangers. Existing ordinary/deep-water bridges are unchanged; rejected candidates return no
operations. See `docs/PRE_2_8_BRIDGE_HARDENING.md`.
