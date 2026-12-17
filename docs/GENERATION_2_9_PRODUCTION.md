# Generation 2.9 — Production Sites Core (Phases 2.9.2–2.9.5)

Owner: `impl-persistence`. Scope: schema 20 (19->20 additive) persistence, production definitions,
generic site service, daily production/delivery, territory capture/reassignment, workforce
reconciliation, placement validation, commands, lifecycle wiring and regression tests.

## Persistent model (schema 20)

`NewFrontiersWorldData.CURRENT_SCHEMA_VERSION` is `20`. `migrateV18ToV19` preserves schema-18 data and adds empty production stores; `migrateV19ToV20` adds `productionSchedulerCursor`, `legacyFuelRecords`, and schema-20 site fields (`productionRemainder`, `receiptsCompactedThroughDay`), disabling legacy `newfrontiers:fuel_site` records while preserving their original payload. The complete schema-18->20 chain is tested. Existing backup-before-write/fail-closed load paths are unchanged:
wrong-type production store tags fail closed into read-only protection, non-compound entries are
quarantined, duplicate ids/malformed records are rejected into the bounded `rejected` store, and an
unknown owner settlement converts the loaded site into `QUARANTINED` while preserving its inventory,
accumulators, ownership ids and worker roster for operator repair.

- **`ProductionSiteRecord`** (immutable, validated): UUID id, typeId, dimension, position,
  buildingId, rotation (0..3), factionId, nullable ownerSettlementId, cultureId, status
  (`ACTIVE`, `INACTIVE`, `PENDING_REASSIGNMENT`, `QUARANTINED`, `DAMAGED`, `LEGACY_DISABLED`),
  siteRevision, ownershipRevision, bounded `lastTransferRecord`, sorted unique bounded
  `workerNpcIds` (<=64), dormitoryCapacity/workplaceJobs (0..16), storageCapacity (1..1,000,000),
  sorted positive `inventory` (`Map<ItemResource,Long>`, total <= storageCapacity), copperRemainder
  (0..4), productionRemainder (exact 3/2 Lava Lake accumulator), receiptsCompactedThroughDay
  (monotonic receipt watermark), legacy depositRemaining/depositCapacity (frozen payload only),
  lastProcessedDay/lastTransferDay/pendingTransferDay (>=-1), createdTick/updatedTick and bounded
  message. `productionSchedulerCursor` and `legacyFuelRecords` are additive root stores.
- **`ProductionOwnershipTransferRecord`**: deterministic id
  `UUID.nameUUIDFromBytes("newfrontiers:production-ownership-transfer:"+siteId+":"+newRevision)`,
  siteId, from/to faction, nullable from/to settlement, increasing from/to ownership revisions,
  tick, bounded source (<=64), inventoryUnitCount and bounded message.
- Caps: `productionSites` max 512 (API rejects overflow; load quarantines excess raw records),
  `productionOwnershipTransfers` max 512 (oldest evicted on add/load).
- Settlement administrative deletion removes sites owned by the deleted settlement and records their
  inventory entries/total units in the `SettlementDeletionAudit` cargo stack/item counts (never
  silently dropped).

## Production definitions

Classpath JSON under `data/newfrontiers/production/*.json` (`ProductionRegistry.loadClasspath()`
scans directory and JAR classpath deterministically). Invalid files are ERROR diagnostics; install
rejects a candidate with errors while retaining the previous registry. Nine shipped definitions:

| Definition | Geography | Profession | Outputs per worker/day | Jobs/Dorm | Storage | Special |
|---|---|---|---|---|---|---|
| `newfrontiers:sawmill` | FOREST | `newfrontiers:lumberjack` | oak_log 4, spruce_log 2, oak_planks 2 | 4/4 | 512 | NONE |
| `newfrontiers:coal_mine` | MINING | `newfrontiers:miner` | coal 4 | 4/4 | 512 | gems lapis 200bp, gold 100bp, diamond 25bp |
| `newfrontiers:iron_mine` | MINING | `newfrontiers:miner` | raw_iron 4 | 4/4 | 512 | copper 20% exact remainder; gems 100/150/50bp |
| `newfrontiers:lava_lake` | MINING | `newfrontiers:miner` | coal 4 ? exact 3/2 multiplier = 6 per worker/day | 4/4 | 512 | exact persisted remainder accumulator; no secondary output |
| `newfrontiers:wheat_farm` | FARMLAND | `newfrontiers:farmer` | wheat 6 | 4/4 | 512 | NONE |
| `newfrontiers:dairy_farm` | PASTURE | `newfrontiers:rancher` | milk_bucket 3 | 3/3 | 256 | NONE |
| `newfrontiers:meat_ranch` | PASTURE | `newfrontiers:rancher` | beef 2, porkchop 2, chicken 1 | 3/3 | 256 | NONE |
| `newfrontiers:river_fishery` | RIVER | `newfrontiers:fisher` | cod 3, salmon 1 | 3/3 | 256 | NONE |
| `newfrontiers:ocean_fishery` | OCEAN | `newfrontiers:fisher` | cod 4, salmon 2 | 4/4 | 384 | NONE |

All `allowed_building_ids` use the `newfrontiers:` namespace with `_nwu`, `_european`, `_eastern`
variants. `ProductionSiteService.createSite` selects the first allowed building compatible with the
owner culture (fallback first). Copper by-product is credited as `minecraft:copper_ingot`; gem
by-products as `minecraft:lapis_lazuli`, `minecraft:gold_ingot`, `minecraft:diamond`.

## `ProductionSiteService`

Static `current()/start()/stop()`; scheduler task key `production:tick` (category `production`);
configuration `PRODUCTION_INTERVAL_TICKS`, `PRODUCTION_MAX_PER_PASS`, `PRODUCTION_MAX_DAYS_PER_PASS`,
`PRODUCTION_MAX_SITES` (safe defaults 200/32/3/512 when config is unavailable). Passes sort sites by
UUID, process a bounded round-robin window with a persistent cursor and never load chunks.

Canonical day = `Math.floorDiv(overworld.getGameTime(), 24000L)`. New sites initialize
lastProcessedDay/lastTransferDay to the current day (no retroactive catch-up). Pass order per site:
capture/reassign -> workforce reconcile -> bounded missed-day production -> once-per-day delivery.

- **Production:** eligible `ACTIVE` sites with an active owner settlement, matching territory and
  known definition count alive resident roster NPCs with the matching profession. Zero workers
  still advance `lastProcessedDay` without output. Outputs are integer per-worker/day totals;
  storage cap accepts resources in deterministic sorted resource-id order and discards excess
  without crediting it. Iron copper uses `(copperRemainder + ironProduced) / 5` copper and
  `% 5` persisted remainder. Lava Lake applies its exact rational multiplier per day
  (`(base*numerator + remainder)/denominator`, remainder persisted; 4 coal per worker base ? 3/2 =
  6 coal per worker/day, identical workforce/storage/scheduling/delivery to the coal mine). Gem
  rolls use `java.util.Random` seeded by `hash(siteId, day, gemKey)` and are recorded with the day
  receipt so they never reroll. No liquid-fuel deposit simulation/regeneration exists. Each
  processed day persists the site record and `production:<siteId>:day:<day>:process` receipt
  together; reprocessing the day is skipped. After delivery commits, historical day receipts below
  the durable `lastProcessedDay`/`lastTransferDay` watermarks are compacted; watermarks permanently
  prevent compacted days from re-running and minting inventory.
- **Delivery:** after production, once per processed day when inventory is nonempty and the owner is
  active/non-quarantined/territory-matching, the ledger is cloned with
  `StockLedger.fromTag(ledger.toTag())`, one deterministic transaction UUID
  (`newfrontiers:production-transfer:<siteId>:<day>:<ownershipRevision>`) is applied to the clone,
  a new `SettlementEconomy` is built from the clone with unchanged rules/currency/journal and
  committed via `data.updateEconomy`. Only after ledger credit commits are site inventory cleared,
  `lastTransferDay`/`lastTransferRecord` updated, `pendingTransferDay` reset to -1 and receipt
  `production:<siteId>:day:<day>:transfer:<ownershipRevision>` recorded. Any exception rolls the
  site/economy back to the original objects; the stored mutable ledger is never mutated in place.
  Ledger `DUPLICATE` or an existing transfer receipt reconciles the site inventory decrement without
  a second credit. Missing/inactive/quarantined owners leave inventory and `lastTransferDay`
  unchanged and set `pendingTransferDay`/message.
- **Capture/reassignment:** authoritative owner comes from
  `TerritoryBoundary.ownershipMap(data.factionTerritories(), dimension)`. If territory is blank,
  differs from the site faction, or the owner settlement is invalid/inactive/wrong faction, the
  service searches active settlements in the target faction and same dimension sorted by nearest
  horizontal distance² then UUID. With no candidate the site becomes `PENDING_REASSIGNMENT`
  (faction updated, owner cleared, ownershipRevision bumped only if faction changed) while inventory,
  accumulators, last days and workers are preserved and no production/transfer occurs. With a
  candidate the site switches owner/faction/ownershipRevision+1 (preserving DAMAGED/INACTIVE status,
  otherwise ACTIVE; PENDING->ACTIVE advances the day watermark without retroactive output), moves worker
  `NpcRecord`s to the new settlement culture/faction preserving UUID/name/profession/positions/needs/
  life state/entity link/created tick, recomputes both settlements' resident alive population, adds
  one deterministic ownership transfer audit record and records
  `production:<siteId>:capture:<ownershipRevision>`. Matching ownership retries are no-ops.
- **Workforce/housing:** desired = min(site jobs, site dormitory capacity, definition bounds).
  Dead/missing/escort/nonresident/duplicate roster entries are removed. Vacancies are filled first
  from living residents of the owner settlement not already assigned to any site, preferring
  `NO_PROFESSION` then UUID order; remaining vacancies create new residents through
  `NpcService.current().create(...)` only when the owner is active, level exists and the bounded
  per-pass creation budget (2) allows it. New/assigned workers get the definition profession and
  site home/workplace via reconstructed `NpcRecord`s. A missing `NpcService` skips creation and
  logs; no chunk is loaded.
- **Placement/create:** `createSite(owner, type, pos)` validates active owner, definition exists,
  site cap config, faction territory at the target chunk, non-overlap with existing production
  sites, settlement building/project footprints and settlement centre exclusion boxes, then loaded
  terrain via `ServerTerrainProbe`. Pure `PlacementValidator` + `TerrainProbe` cover:
  FOREST log/leaf density in a bounded 8-block horizontal box, MINING solid non-water
  ground, FARMLAND/PASTURE solid non-water soil, RIVER/OCEAN nearby water plus river/ocean biome
  path. New sites initialize buildingId by culture, rotation 0, current days, empty roster, and
  `INACTIVE` status until real construction completion. `physicalSiteReady` gates
  production/workforce on completed linked construction project/building; structure validation
  only runs in loaded chunks and marks genuinely mismatched sites `DAMAGED`; operator
  `/newfrontiers production diagnose|repair` plans a material-backed repair project for only the
  missing/invalid required blocks using real warehouse materials/reservations and existing
  `ProjectExecutor`, resuming only after validation passes. `construct` supports player-directed
  requests (settlement owner or permission 4/admin) through the same construction pipeline;
  deterministic organic expansion (`organicProductionNeed` + bounded pass) proposes a justified
  missing-capacity facility only after real warehouse/workforce/geography checks. Worker dormitory
  beds are canonical durable `BedReservationRecord`s validated against real loaded bed blocks
  (head/foot/facing/occupancy), unique per worker, conflict-checked against ordinary residents,
  transferred on capture and released on death/removal/site deletion; `createSite` plans the real
  `ConstructionProject` and initial status is `INACTIVE` until completion.

## Commands, lifecycle, licensing

`/newfrontiers production list|inspect <id>|create|construct <settlement> <type> <x> <y> <z>|propose <settlement>|diagnose <id>|repair <id> [blocks]|reconcile|transfers|metrics`
(permission level 2). `ServerLifecycle` starts/stops the service alongside other simulation
services. `tools/validate_licensing.py` and `REUSE.toml` classify `data/newfrontiers/production/**`
as GPL functional game data.

## Verification

`ProductionPersistenceTest`, `ProductionRegistryTest`, `ProductionPlacementTest`,
`ProductionSiteServiceTest`, `FuelCorrectionMigrationTest`, `ProductionMapMarkerTest`,
`ProductionScalePerformanceTest` cover schema 18->20 chain, schema-19 legacy fuel disable/audit
without conversion, reload/quarantine/fail-closed/caps/deletion audit, definitions/multiplier
contract, placement geography/territory/overlap, Lava Lake ?1.5 vs coal mine, fractional remainder
accumulation/restart, copper remainder/gems/storage cap, delivery conservation/idempotency/pending,
capture/reassignment, canonical worker beds/restart/capture/death/resident conflict, receipt
compaction/non-replay, persisted fair scheduler cursor across restarts, organic need selection,
map marker inclusion/capture/removal, and a 1000-NPC/64-site scale workload.
`Generation29ProductionGameTests` drives a live GameTest server through worker bed validation,
Lava Lake ?1.5 production vs coal mine, material-backed structure damage/repair (missing + wrong
state + insufficient materials), delivery and replay; `Generation29CatalogueGameTests` validates
runtime catalogue/recipe/SW valuation and market/armory pricing agreement.

## Known limitations (updated at Phase 2.9.7)

- `createSite` plans the real external building project through `ConstructionService`; production/
  workforce wait for linked project completion, loaded-chunk structure validation marks genuinely
  mismatched structures `DAMAGED`, and `diagnose`/`repair` perform material-backed operator repair
  through the existing project executor/reservations (only mismatched required blocks, including
  same-block wrong properties). Models use bounded abstract stock/terrain checks and do not spawn
  livestock entities.
- Active fuel is only `minecraft:coal`; no liquid-fuel commodity, deposit/regeneration or custom
  fluid exists. Legacy schema-19 fuel payloads are preserved disabled with audit records and are
  never converted to coal. Physical Lava Lake basins use contained magma/concrete/shroomlight
  visuals (no lava fluid blocks or fluid subsystem).
- Production workers keep canonical bed reservations and are excluded from city daily-life/urban
  occupancy. Recovery of a missing bed while its chunk is unloaded is deferred (never force-loaded);
  loaded missing/occupied beds trigger reassignment/release. The three separate
  `worker_dormitory_*` assets remain optional catalogue assets; production buildings include real
  beds matching dormitory capacity.
- Production sites are in the authoritative map snapshot/delta protocol with `PRODUCTION` markers;
  Xaero sync consumes the same marker list when a compatible Xaero client is installed (absent in
  the available runtime environment, so optional Xaero rendering remains NOT VERIFIED).
- Remote production-world schema-18->20 migration was not run against protected production saves;
  representative schema-18/19 fixture migration and isolated dedicated-server startup were tested.
- See `docs/GENERATION_2_9_QA.md` for the full closure matrix, verification counts and remaining
  limitations.
