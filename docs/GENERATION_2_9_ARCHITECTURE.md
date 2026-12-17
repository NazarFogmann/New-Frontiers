# Generation 2.9 — Industrial & Agricultural Production Economy: Architecture and Research Baseline

**Status:** Phase 2.9.0 architecture/audit baseline (read-only discovery complete; implementation subphases tracked separately below).
**Baseline:** `f3e40b292dcff2c808744602ecf29130bf1b097b` (Generation 2.8.1, schema 18).
**Platform:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10,
Superb Warfare 0.8.9.2 (verified mod id/namespace `superbwarfare`), Kotlin for Forge 5.13.0.

## 1. Current architecture map

- **Entry/registration:** `NewFrontiers` registers `NpcRegistry`/`TradeCaravanRegistry` entity
  types, network payloads, config, server lifecycle events and reload listeners. No items, blocks,
  fluids or recipes are currently registered by New Frontiers. Create/Superb Warfare are mandatory
  runtime dependencies but **not compile dependencies** (`build.gradle` has only JUnit in
  `dependencies`); all Create/SW access is isolated behind reflection adapters
  (`railway/create`, `armory/SuperbWarfareGunBridge`, `military`).
- **Persistent authority:** overworld `SavedData` `newfrontiers_world`
  (`NewFrontiersWorldData`, schema 18) with additive tag stores, per-record validation/quarantine,
  fail-closed wrong-type loading, backup-before-write migration and durable `OperationReceipt`
  keys (`isOperationApplied`/`recordOperationApplied`). Settlement deletion
  (`WorldData.remove`) resolves trade escrow/climate audits and removes dependents; lifecycle
  destruction (`SettlementLifecycleService`) persists `ELIGIBLE -> ... -> COMPLETED` transfer
  transactions.
- **Simulation:** `SimulationScheduler` (bounded per-tick nano budget/cap, `scheduleUnique` keyed
  tasks, service rescheduling in `finally`), `SimulationClock` session ticks, and
  `BackgroundSimulationService` round-robin settlement pass using overworld `getGameTime()`.
  Current `ProductionRule`/`ProductionEngine` numeric rules use `StockLedger` transactions keyed
  `nf-rule:<settlement>:<rule>:<cycle>`. **Known debt:** `SettlementEconomy.ledger()` is mutable
  and shared across economy copies; new production code must use a transactional
  prepare/commit/rollback helper, never mutate a stored ledger in place before commit.
  Background passes currently apply only the current cycle and can silently skip cycles if a
  settlement waits >1 interval; new production must persist and process missed days fairly.
- **Territory/faction:** `FactionTerritory` records are UUID-keyed dimension-scoped chunk-cell
  sets with owner faction, revision, active flag/source; `TerritoryBoundary` derives owner maps.
  `CartographyService.transferTerritory` is the only owner-change path today; territory is
  independent from settlement faction and is not auto-transferred on destruction. Capture/reassign
  for production sites will poll authoritative persisted territory owner maps at bounded cadence
  and persist explicit ownership revisions/receipts.
- **Settlements/buildings:** `SettlementRecord` (id/name/culture/faction/dimension/center/stage/
  population/foundedTick), `TerritoryPlan`, `SettlementPlanner`, `CityPlanner`/`CityPlanService`,
  `ConstructionProject`/`ProjectExecutor` (real material ledger/reservations, rotations, unloaded
  chunk pause), `BuildingRegistry`/`BuildingDefinition` loaded from
  `data/newfrontiers/buildings/*.json` (operation blueprints with materials derived from blocks,
  cultures/blocs, entrance/functional offsets, workplace jobs/residential capacity, optional farm
  metadata, central warehouse containers, decorative tank specs). 26 existing building JSONs;
  cultures `newfrontiers:{north_american,south_american,european,chinese,soviet}` map to three
  blocs (`new_world_union`, `european_colonial_league`, `eastern_pact`). No architecture-style
  registry exists; cultural variants are per-building `cultures`/`blocs` metadata.
- **Economy:** `ItemResource` (registry item id + `DataComponentPatch`), mutable `StockLedger`
  balances/reservations with atomic working-copy `applyTransaction` (bounded 256 diagnostic
  transaction IDs), `SettlementEconomy` (currency long + fixed 64 journal, stock ledger, rules),
  `TreasuryOperations` + durable receipts + `availableCurrency` reservation enforcement,
  `MonetaryReport` canonical currency buckets. Existing prices are split:
  `MarketPricing.RAW_BASE` (12 hardcoded vanilla items), `FinishedItemCatalog` (6 JSON entries),
  `ArmoryCatalog` (15 JSON entries) with overlapping inconsistent prices; no live recipe-manager
  pricing and no central component valuation policy. Physical containers vs abstract ledger have
  no generic bridge; `WarehouseReservations` and `PhysicalInventoryAdapter` provide read-only
  reservation/measurement hooks.
- **NPC/workforce:** `NpcRecord` owns persistent identity (id/settlement/culture/faction/
  profession/dimension/home/workplace/needs/lifeState/entityUuid/createdTick; arbitrary
  normalized profession id accepted; temporary escort profession marker excluded from residency).
  `NpcEntity` is an optional projection linked by UUID; `NpcService` links/spawns only on command
  or entity join (no automatic respawn), discards missing/dead projections every 10 ticks, cleans
  linked records/reclaims equipment/currency on delete. `DailyLifeService` assigns schedules,
  worksites (`BuildingDefinition.workplaceJobs`, role/category policy) and real bed reservations;
  `UrbanService` occupancy and `RegionalService` growth/migration/founding use population/housing
  counts. No site workforce/dormitory model exists yet. Existing workers (`WorkerAssignment`) are
  construction/infrastructure records without global one-job-per-NPC enforcement in construction.
- **Map/network:** protocol v2 paged map snapshot/delta with CRC, client ACK and retained snapshot
  fallback (`MapSyncTracker`, `CartographyService`, `MapNetwork`); map snapshot currently derived
  from settlements + faction territories. No production-site map layer yet.
- **Licensing/build:** `tools/validate_licensing.py` enforces SPDX headers, classified resource
  prefixes (`REUSE.toml`, `functional_prefixes`) and building JSON attribution rules; new data
  directories must be deliberately classified. Code GPL-3.0-or-later; original JSON assets
  CC-BY-SA-4.0; no third-party Create/SW assets/code may be copied.

## 2. Proposed data model (schema 19, extended additively to schema 20 in Phase 2.9.7)

All new persistent stores are owned by `NewFrontiersWorldData` with `migrateV18ToV19`, backup
preservation, per-record validation/quarantine, bounded lists/maps and settlement deletion/
destruction cleanup.

- **`productionSites`** (`ProductionSiteRecord`), keyed by stable UUID:
  - `id`, `typeId` (data-driven definition id), `dimension`, `position`/footprint, `buildingId`
    and `origin`/`rotation` for the physical external facility;
  - `factionId` (administrative owner faction), `ownerSettlementId` (nullable while pending
    reassignment), `cultureId`, `status` (`ACTIVE`, `INACTIVE`, `PENDING_REASSIGNMENT`,
    `QUARANTINED`, `DAMAGED`), `siteRevision`, `ownershipRevision`, `lastTransferRecord`;
  - `workerNpcIds` (bounded), `dormitoryCapacity`, `workplaceJobs` (bounded by definition);
  - `storageCapacity` (bounded total units/slots), `inventory` `Map<ItemResource,Long>`
    (sorted bounded entries, positive amounts), `copperRemainder`/production accumulator state,
    `lastProcessedDay`, `lastTransferDay`, `pendingTransferDay`, `createdTick`, `updatedTick`,
    `seed` derived from id for deterministic by-product rolls;
  - schema 20 adds `productionRemainder` (exact fixed-point/3:2 accumulator for Lava Lake),
    `receiptsCompactedThroughDay` (durable compaction watermark), persisted scheduler cursor
    `productionSchedulerCursor`, and `legacyFuelRecords` audit entries. Legacy deposit fields are
    retained verbatim on disabled legacy records only; no active deposit simulation/regeneration exists.
- **`productionOwnershipTransfers`** bounded audit list: deterministic id, siteId, fromFaction/
  toFaction, fromSettlement/toSettlement, territoryRevision/ownershipRevision, tick, source,
  inventory summary/outcome.
- **Idempotency:** reuse existing `OperationReceipt` keys:
  `production:<siteId>:day:<dayIndex>:process`,
  `production:<siteId>:day:<dayIndex>:transfer:<ownerRevision>`,
  `production:<siteId>:capture:<ownershipRevision>` (bounded key lengths via
  `TreasuryOperations.boundedKey`), plus `StockLedger.applyTransaction` deterministic transaction
  UUID derived from the transfer key. Receipts are recorded only after the site inventory/ledger
  mutation commits in the same SavedData write path; retries skip completed days/transfers.
- **Production definitions:** classpath JSON under a licensing-classified resource prefix
  (`data/newfrontiers/production/*.json`) loaded by a validated `ProductionRegistry` (fallback
  to previous valid registry on error, like `BuildingRegistry`): type, category, outputs/by-products
  (ItemResource ids, per-worker/day rates/counts), workforce jobs, dormitory capacity, storage
  capacity, geography requirement (`FOREST`, `MINING`, `FARMLAND`, `PASTURE`, `RIVER`, `OCEAN`),
  culture-compatible building ids, exact rational `production_multiplier` (3/2 for Lava Lake),
  special rules (copper 1:5 ratio, gem probabilities and seeds). All generated values are
  deterministic and validated positive/bounded. The only fuel commodity is ordinary `minecraft:coal`.

### Production-site state machine

`CREATED -> ACTIVE` (owner active, workforce/housing valid, territory matches) `->`
`INACTIVE` (no workers/unloaded independent) or `PENDING_REASSIGNMENT` (territory owner changed
with no eligible city in new faction) `-> ACTIVE` (eligible city found, ownership revision
bumped, durable transfer audit) or `DAMAGED` (loaded structure validation fails only when
chunk is loaded) or `QUARANTINED` (corrupt persisted record fails load validation; no
production/transfer until operator repair). Workers are reconciled against alive resident
NPC identities; dead/missing workers are removed from the roster and vacancies refilled within
job/dormitory capacity. No state change deletes stored goods except explicit guarded transfer.

### Daily production and delivery transaction

- Canonical game day = `Math.floorDiv(overworld.getGameTime(), 24000L)` (overworld monotonic game
  time; documented; no offline catch-up: a newly loaded/restored service never invents days
  before the server session, and missed days while the server was running are processed in
  bounded order, at most a configurable small batch per pass, carrying a persistent cursor).
- Scheduler task `production:tick` (bounded interval config, default 200 ticks) processes a
  round-robin window of sites; no chunk load is performed. For each site:
  1. Validate record; resolve authoritative territory owner map for site dimension/chunk.
  2. Perform capture/reassignment if territory owner differs (see policy below).
  3. For each new day `lastProcessedDay+1 .. currentDay` (bounded, deterministic): compute
     workforce-scaled output from definition, apply storage cap, add to site inventory,
     accumulate copper remainder `(rem + ironOutput) -> copper=floor(rem/5), rem%=5`, roll
     deterministic by-products from hash(siteId, day, outputKey) using persisted/config
     probabilities, update `lastProcessedDay` and record receipt. Site chunks remain unloaded-
     safe because all state is in SavedData.
  4. Once per day when `lastTransferDay < currentDay` and site active/owner eligible: transfer
     accumulated inventory to owning settlement's `SettlementEconomy.ledger()` via one atomic
     working-copy `StockLedger.applyTransaction(transactionId, emptyInputs, outputs)`, then
     decrement site inventory and record receipt/`lastTransferDay`/`lastTransferRecord` in the
     same SavedData mutation. If owner is missing/inactive/quarantined, leave inventory and
     `lastTransferDay` pending; no item deletion. Partial delivery is never persisted without
     matching ledger credit.
- Settlement deletion/destruction: production-site records owned by the removed settlement are
  resolved explicitly—pending inventory is audited/forfeited or transferred to the new owner per
  capture policy, site ownership set pending/reassigned; no silent inventory loss. Sites in
  destroyed-settlement territory follow territory ownership and explicit pending state.

### Territory capture and reassignment policy

- Authoritative detection uses `TerritoryBoundary.ownershipMap(data.factionTerritories(),
  dimension)` for the site's chunk; no nearest-city fallback. If territory cell becomes owned by
  a different faction than `site.factionId`:
  - Choose eligible owner city: active settlement in the new faction, same dimension preferred,
    deterministic nearest to site position then UUID sort.
  - If none: set `status=PENDING_REASSIGNMENT`, set `factionId` to the new territory faction,
    clear `ownerSettlementId` (old owner can never receive future transfers), preserve inventory,
    production state, and worker roster; stop delivery; retry bounded on later passes.
  - If found: atomically update `factionId`, `ownerSettlementId`, `ownershipRevision+1`,
    `status=ACTIVE` (if previously pending), preserve inventory/accumulators/last days and
    workers; record one `ProductionOwnershipTransfer` audit event with deterministic id/receipt.
  - Worker policy: workers stay attached to the site and transfer with it; their `NpcRecord`
    settlementId/culture/faction are updated to the new owner settlement while preserving NPC
    UUID, name, profession, needs, entity link and history. Old settlement population decreases
    and new increases via one shared resident-count helper; no NPC is duplicated or deleted.
  - Stored goods remain with the site (capture rule documented; durable audit records the
    transfer); old owner receives no future production or transfers.

### Workforce/housing/profession policy

- New profession ids (normalized content ids): `newfrontiers:lumberjack`, `newfrontiers:miner`,
  `newfrontiers:farmer`, `newfrontiers:rancher`,
  `newfrontiers:fisher` (optionally `newfrontiers:mill_worker`). Combat/armory `NpcRole` remains
  separate from civilian profession.
- Production workers remain parent-settlement residents (`NpcRecord.settlementId = owner`),
  registered in the site roster and assigned a dormitory/home position at the site building;
  housing capacity = site `dormitoryCapacity` bounded by definition, and city housing counts use
  a shared `HousingCapacityService` including actual bed sites (no fabricated beds/capacity).
- Recruitment reconciles bounded fair passes: remove dead/missing/duplicate site workers;
  fill vacancies from existing living residents of the owner settlement not already assigned to
  a production site/worker role (deterministic UUID order), otherwise create a new resident NPC
  only when settlement population/housing capacity and site dormitory capacity permit and the
  owner settlement is active. No free NPCs on unloaded site calculations; no resurrection of dead
  NPCs. Daily-life and occupancy paths exclude/recognize production workers through the shared
  assignment predicate (follow-up extends `DailyLifeService`/`UrbanService`).

## 3. Pricing model (Phase 2.9.1)

- One versioned `ItemCatalogue` runtime service (`economy/catalog`) enumerates
  `BuiltInRegistries.ITEM` for namespaces `minecraft`, `create`, `superbwarfare` (verified
  mod id/namespace `superbwarfare`; Create namespace `create`). No creative-tab sampling, no
  manually copied counts, no display-name identity. Stable identity = registry id
  (`namespace:path`); catalogue entries record category, `long` unit price (existing currency
  credit, no floating point), tradeability/status+reason, pricing source (`OVERRIDE`, `RECIPE`,
  `FORMULA`, `DEFAULT`), rationale, schema/catalogue version, optional component policy.
- Every in-scope registered item receives exactly one classification. Tradeable entries require
  positive bounded prices; non-tradeable entries require explicit reasons (spawn eggs, technical/
  command/barrier/debug/creative-only items, non-obtainable items, etc.). Unknown items fail
  validation/report, never silently get zero.
- Pricing precedence: explicit reviewed override JSON > recipe-aware derived value (where
  recipe data is safely accessible at runtime for vanilla/crafting/smelting/stonecutting/smithing
  and mod recipe classes via reflection; fixed-point with cycle detection and bounded iterations)
  > deterministic category formula anchor fallback. Overrides are mandatory curated anchors for
  weapons, rare resources, precious materials and special equipment; generated formula cannot
  override them. Recipe valuation detects cycles, zero/near-zero loops, multiple outputs,
  by-products, unavailable ingredients and widely divergent alternatives; unsafe/cyclic recipes
  are excluded from derivation and reported. No runtime raw→finished conversion or currency
  minting; existing market raw/finished semantics remain compatible.
- Category anchors (integer credits): raw common materials (wood/stone/coal/iron/copper/food)
  low single digits-to-teens; agricultural goods 2–8; processed industrial intermediates 2–10×
  input value; Create components/machinery 10–500; tools/equipment 5–200; weapons/ammunition
  curated (e.g., existing armory anchors handgun ammo 6–8, rifle ammo 10–14, guns 280–2600,
  shells 24–48, armor plate 90); precious materials/diamonds/gold/lapis bounded rare multipliers;
  explicit non-tradeable list. The catalogue service exposes compatibility adapters for
  `FinishedItemCatalog`/`ArmoryCatalog`/`MarketPricing` lookups without breaking existing market
  behavior.
- Component valuation policy (whitelist only): base item price + bounded modifiers for
  durability/condition fraction, Superb Warfare `minecraft:custom_data` gun state (loaded ammo/
  magazine count capped), and explicit bounded custom component rules; unknown/malicious
  components ignored/capped; container contents are **not** included in base container price
  (contents valued separately when extracted/valued, preventing double counting); component
  matching in physical transfer paths updated where needed for priced stacks. `ItemResource`
  remains id + `DataComponentPatch`.
- Verification: repeatable runtime validation/dump (`/newfrontiers economy catalogue validate|dump`
  or service report) reporting per-namespace totals, priced, non-tradeable, unresolved, duplicate,
  invalid price, unknown category, missing override ids; deterministic across restarts; unit
  tests use bootstrap registries, runtime GameTest covers real modded registry coverage.

## 4. External production industries (Phases 2.9.3–2.9.5)

One generic `ProductionSiteService`/definition framework implements all industries; industry
data lives in `ProductionRegistry` JSON definitions:
- **Sawmill/forestry:** outputs primary wood materials (`minecraft:oak_log`, `spruce_log`,
  `oak_planks` as basic lumber depending on definition), forest geography, lumberjack workers.
- **Coal mine:** `minecraft:coal` + rare lapis/gold/diamond by-products (configurable
  probabilities; e.g. lapis 2%, gold 1%, diamond 0.25% per production day when output/site
  active, deterministic persisted seed); miner workers.
- **Iron mine:** `minecraft:raw_iron` + copper by-product exact cumulative 20% (integer
  remainder accumulator; 100 iron => 20 copper regardless of batch size) + rare lapis/gold/
  diamond probabilities (e.g. lapis 1%, gold 1.5%, diamond 0.5%); miner workers.
- **Lava Lake:** normal coal-producing industrial facility (`newfrontiers:lava_lake`) with three
  original cultural building assets (`lava_lake_nwu/european/eastern`) containing contained
  glowing visual basins (magma blocks/concrete/shroomlight; no actual lava fluid placement, no
  fluid subsystem, no buckets consumed). It produces ordinary `minecraft:coal` at exactly 1.5?
  the regular coal mine rate through a persisted exact 3/2 remainder accumulator
  (`produced = floor((base*3 + remainder)/2)`, `remainder = (base*3 + remainder) % 2`), equivalent
  workforce/geography/storage/scheduling/delivery semantics, no secondary resource. The old
  liquid-fuel/fuel-deposit concept is removed from active gameplay; schema-19 legacy fuel payloads
  are preserved disabled/quarantined with audit records and never converted to coal.
- **Wheat farm:** `minecraft:wheat`, farmland geography, farmer workers.
- **Dairy:** `minecraft:milk_bucket` (fluid-backed output commodity), pasture/dairy geography,
  rancher workers.
- **Meat ranch:** `minecraft:beef`/`porkchop`/`chicken` bounded product mix, pasture,
  rancher workers; livestock simulated abstractly/rate-capped (no unlimited animal spawning).
- **River fishery:** `minecraft:cod`/`salmon` near validated river water; fisher workers.
- **Coastal/ocean fishery:** `minecraft:cod`/`salmon` near ocean/coast water; fisher workers.
- Geography/placement validation checks loaded terrain/biome/water at placement (for site
  creation), site within faction territory, outside ordinary settlement footprint/protection
  and non-overlapping; production simulation itself never force-loads/needs loaded chunks.

## 5. Building assets and generation (Phase 2.9.6)

- Original building JSON definitions under `data/newfrontiers/buildings` for each production
  family plus worker dormitory, with cultural comprehensibility for North American/NWU, European
  and USSR/China (Chinese/Soviet) families: timber-rural sawmills/barns/grain facilities, stone/
  brick European mills/farms/masonries, utilitarian concrete/brick Soviet/Chinese collective
  complexes, industrial steel headframes/mine buildings, contained-visual Lava Lake coal works, coastal/river
  fishery factories and worker dormitories. Shared functional building IDs may serve cultures
  only when visually/architecturally justified; otherwise explicit cultural variants.
- Definition metadata: culture/bloc compatibility, `workplace_jobs`, `residential_capacity` with
  real bed blocks in structures, functional offsets, warehouse/container offsets for storage,
  optional `requires_create`/farm metadata only where a real Create contraption is intended;
  production-site buildings are placed externally through `ProductionSiteService` placement,
  outside city plots/protected city footprint and inside territory, with terrain/water checks and
  no overlap with towns/sites/other projects. Existing settlement generation and buildings are
  preserved.
- Licensing: assets original operation blueprints (CC-BY-SA-4.0), attribution in
  `docs/licensing/ASSET_ATTRIBUTION.md`, no Create/SW copied assets/models/textures/structures.

### External building reference source log

Network research tools were available during initial research for NeoForge/Create API docs; later
building-reference fetches were unavailable in this session. The following reference classes
informed original New Frontiers designs (concepts only; no assets copied):

| Reference | URL | Relevant feature | License/usage | How used |
|---|---|---|---|---|
| Sawmill / lumber camp architecture (Wikipedia) | https://en.wikipedia.org/wiki/Sawmill | Linear log deck, open-sided cutting shed, yard/stacked timber, rail/road access | Encyclopedia reference only; original work | Sawmill layout, timber stacks, entrance/yard offsets |
| Headframe / mine winding tower (Wikipedia) | https://en.wikipedia.org/wiki/Headframe | Vertical shaft tower, sheave/hoist silhouette, ore bunker | Encyclopedia reference only | Coal/iron mine industrial silhouettes and shafts |
| Barn / dairy farm architecture (Wikipedia) | https://en.wikipedia.org/wiki/Barn | Large gable roof, central aisle, loft/silo massing, livestock/dairy separation | Encyclopedia reference only | NWU/EU barns, dairy/meat ranch footprints |
| Fishing village / cannery (Wikipedia) | https://en.wikipedia.org/wiki/Fishing_village | Waterfront pier/ice house, processing shed near water | Encyclopedia reference only | River/coastal fishery placement and pier/shed forms |
| Create wiki (Creators of Create) | https://wiki.createmod.net/ | Create-compatible fluid tank/pipe/kinetic visuals and industrial block palette | Reference only; Create assets All Rights Reserved, not copied | Decorative/functional Create block composition in production structures |
| NeoForge docs — Fluids | https://docs.neoforged.net/docs/fluids | 1.21.1 fluid registration requirements | Documentation reference | Confirms custom fluid risk; chose fluid-backed commodity |
| NeoForge docs — Data Components | https://docs.neoforged.net/docs/1.21.1/items/datacomponents | ItemStack component identity/valuation | Documentation reference | Component whitelist policy |
| Create AllFluids / AllRecipeTypes (mc1.21.1/dev) | https://github.com/Creators-of-Create/Create/blob/mc1.21.1/dev/src/main/java/com/simibubi/create/AllFluids.java — and `AllRecipeTypes.java` | Tanks/pipes via `Capabilities.FluidHandler.BLOCK`; multiple recipe types | Reference only; MIT code/assets ARR | Fluid compatibility design and recipe-type coverage |

## 6. Risks and mitigations

- **Ledger mutation aliasing:** `SettlementEconomy.ledger()` mutable; production transfers will
  use a new safe prepare/commit helper that works on a copied/rolled-back ledger state and only
  commits after receipt/validation; tests for failure rollback.
- **Cycle loss/fairness:** persist per-site day progress and process bounded missed days with
  round-robin cursor; no silent starvation; scheduler metrics tests.
- **Capture idempotency/ownership races:** territory polling + revision/receipt keys; pending
  reassignment when no eligible city; no old-owner credit after capture; explicit audit.
- **Workforce duplicates/population drift:** parent-settlement residency, one global site
  assignment per NPC, alive/resident validation, deterministic recruitment, capture update
  preserving UUID; fixes existing construction worker checks in integration.
- **Catalogue maintainability/exploits:** explicit overrides for rare/military items; recipe
  cycle/exploit detector; component whitelist with bounds; runtime validation report;
  deterministic sorted output.
- **Chunk-loading/no force-load:** all simulation in SavedData/scheduler; only placement/damage
  checks read loaded chunks and defer/report UNKNOWN when unloaded.
- **Licensing:** new data resource directories added to validator `functional_prefixes` and
  `REUSE.toml`; all Java files SPDX GPL header; building JSON attribution updated.
- **Migration:** additive schema 19 via `migrateV18ToV19`, extended by schema 20 `migrateV19ToV20` (scheduler cursor, legacy fuel audit, production remainder/compaction watermark); preserve schema-18/19 data;
  quarantine malformed production records; never mint defaults; test fixture migration/reload.

## 7. Phased implementation plan

- 2.9.0 Audit/design (this document) — COMPLETE.
- 2.9.1 Full item catalogue/pricing + validation/report + component policy + tests.
- 2.9.2 Schema 19/20 + generic production site records/definitions/inventory/scheduler/daily
  production/delivery/receipts/capture/reassignment/workforce/dormitory + commands/tests.
- 2.9.3 Mining (coal/iron, copper exact remainder, gems) and Lava Lake exact ?1.5 coal facility (liquid-fuel concept removed).
- 2.9.4 Forestry/sawmill and wheat/dairy/meat agriculture definitions + integration.
- 2.9.5 River/coastal fishery definitions + water/biome placement validation.
- 2.9.6 Original cultural building assets JSON + external placement/generation integration.
- 2.9.7 Integration, balance, performance, persistence/crash tests, full regression, GameTests,
  independent QA, docs, backup bundle.

## 8. Explicitly deferred / known limitations

- No custom world fluid registration in 2.9; the liquid-fuel concept was removed (only ordinary coal is a fuel; legacy liquid-fuel payloads preserve disabled audit records without conversion). Legacy note:
  Create tank visual composition; no verified Create machine fuel-burning compatibility claimed).
- No physical livestock entities for ranch simulation (bounded abstract production; no unlimited
  spawning).
- No rework of existing map UI beyond required production-site persistence/ownership records;
  live multi-client/Xaero validation remains unverified unless separately tested.
- Existing technical debt noted above (mutable ledger aliasing in legacy services, cursor
  starvation in construction/farm/regional passes, map ACK trust) is tracked for reliability
  follow-up; new production paths must not replicate it.
- No Generation 3.0/3.1 content.
