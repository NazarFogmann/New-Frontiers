# Persistence and Simulation

**Status:** Phases 0–12 COMPLETE for their documented/approved scopes (Phase 12 explicit deferred/
nonblocking limitations); Phase 13 not started.
**Current world-data schema:** **17** (Generation 2.8). Phase 8-11 and Settlement Generation 2.1-2.8 state is stored in additive tags; missing tags
load empty and malformed records are quarantined per record; schema-12->13 through schema-16->17 migrations are additive with backup-before-write.

## 1. Goals and hard rules

- Settlement, NPC, economy, politics, logistics, infrastructure, railway, background, military and
  Phase 11 state survive save/restart, chunk unload and player absence.
- Simulation advances only while the server is running. **No offline catch-up/progress.**
- No permanent or implicit chunk loading for settlement simulation; `ServerLevel.isLoaded` is
  checked before world reads/writes and unloaded work pauses.
- Unloaded entities are unresolved, never interpreted as dead; loaded absent assets/dead NPCs are
  handled explicitly by the owning domain.
- Bounded, predictable server cost; bounded histories and cursor-fair passes.
- Server-thread authority for world mutation and saved-data snapshots; no off-thread `Level`
  access.
- Crash-tolerant, versioned, additive persistence with read-only protection for unknown newer
  schemas.

## 2. Authoritative store

`NewFrontiersWorldData extends SavedData` in the overworld data storage
(`world/data/newfrontiers_world.dat`), loaded/written by `SettlementService` and shared by the
domain services. Representative contents:

```text
schemaVersion: int (12); settlementBlueprints: optional List<UUID,jsonGzip byte[]>
settlements: Map<UUID, SettlementRecord>
npcs: Map<UUID, NpcRecord>
economies: Map<UUID, SettlementEconomy>   (StockLedger, production rules, currency + journal)
diplomacy: Map<DiplomacyKey, Integer>
projects / buildings / farms / workers
reputation / agreements / conflicts / diplomaticHistory
waypoints / networkConnections / logisticsRequests
infrastructureProjects / infrastructureRecords
railwayStations / railwayTrains / railwayAssignments / cargoManifests / railwayRoutes /
railwaySegments / railwayConstruction / railwayFunding / railwayCrews / railwayStationSurveys
railwayStationVisits / railwayTariffs                         (Phase 8 additive)
backgroundStates / simulationEvents / caravans / playerWallets (Phase 9 additive)
militaryOrganizations / militaryAssets / militaryMissions / militaryEngagements (Phase 10 additive)
urbanPlans / settlementProfiles / marketOffers / marketTransactions (bounded 512) /
finishedPurchases / migrations / regionalEvents (bounded 128) / foundings /
factionEngagements (bounded 256)                              (Phase 11 additive)
rejected: bounded quarantine list
```

Why overworld `SavedData`: it is always present on a dedicated server, matches Create's global
railway data dimension, and avoids duplicating global state per dimension. A single compact
registry is smaller than chunk data at current scale; sharding is deferred unless profiling shows
need.

### 2.1 Record design and validation

Explicit NBT construction (rather than Codecs) keeps schema inspection and per-field diagnostics
precise. Identities are UUIDs; live level/entity/block-entity references are never persisted.
Representative records:

- **Settlement:** id (UUID), name (trimmed, ≤64, no control chars), cultureId/factionId
  (normalized, validated), dimension, center BlockPos, stage (known id), non-negative population,
  non-negative foundedTick.
- **NPC:** id, settlementId (must exist), name, culture/faction, profession, dimension, home and
  optional workplace positions, needs, lifeState (`alive`/`dead`), optional entity UUID link,
  createdTick. Entity links are projections; unload leaves the record intact.
- **Economy:** settlementId, stock ledger balances/reservations/bounded recent transaction ids,
  production rules, currency balance and bounded currency journal. Missing economies are repaired
  with deterministic defaults; malformed records quarantined.
- **Diplomacy:** explicit changed bloc-pair relation overrides (`a`, `b`, value `-100..100`);
  same-bloc implicit +100; reloadable definitions never overwrite changed world relations.
- **Railway/background/military:** validated station/train/route/construction/visit/tariff,
  background state/event/caravan/wallet, and military organization/asset/mission/engagement
  records as documented in their phase reports.
- **Phase 11:** see §4.

### 2.2 Schema versioning and migrations

- `schemaVersion` is required as an int. Missing/invalid/unknown/version-0 data is rejected into
  read-only protection rather than guessed.
- A version **greater than 10** is never parsed or downgraded; the registry becomes read-only,
  logs the exact version and preserves the original NBT.
- Implemented real migrations: 1→2 (NPC/economy), 2→3 (diplomacy), 3→4 (construction/farms),
  4→5 (reputation/agreements/conflicts/history), 5→6 (waypoints/network/logistics), 6→7
  (infrastructure), 7→8 (railway), 8→9 (route/segment/crew/station surveys etc.), 9→10
  (railwayStationSurveys). Migrations preserve prior data and are idempotent.
- Before first save after migration, `SettlementService` writes a timestamped
  `.schema-<old>.bak-*` copy; if backup fails, writes are blocked and the original tag preserved.
- Phase 8, 9, 10 and 11 additions after schema 10 are additive tags. Missing tags load empty;
  malformed per-record entries are quarantined without discarding valid records.

## 3. Save flow, recovery and idempotence

- `SavedData` dirty tracking plus NeoForge's patched atomic save flow protects against partial
  crash writes; last autosave wins after a crash.
- Services validate record references/duplicates at load; unknown/malformed records are
  quarantined with reasons and logged.
- All bounded histories trim oldest entries on add/load (market transactions 512, regional events
  128, faction engagements 256, military engagements 256, diplomatic history 512, etc.).
- No offline progress: background simulation cycles use persisted game time but only execute while
  the server runs; the scheduler is rebuilt each session; first cycle waits a new interval rather
  than catching up downtime.
- Restart recovery is domain-specific and verified: construction/buildings/projects resume from
  persisted progress/material consumption; railway/cargo recovers actual Create state; military
  reconciles real entities without spawning replacements; Phase 11 urban parcels/streets/buildings,
  regional profiles and ceasefire/conflict team state rebuild from persisted data.

## 4. Phase 11 persistent state and behavior

Additive schema-10 stores (no schema bump):

| Tag | Bounds / validation | Meaning |
|---|---|---|
| `urbanPlans` | one validated plan per settlement | survey cursor/cells, street segments/progress, parcels/status/project links, occupancy/jobs cursor |
| `settlementProfiles` | validated specialization profile per settlement | persisted Phase 11 specialization and reason/tick |
| `marketOffers` | bounded per offer fields | type, settlement, requested/reward item, units/budget/demand, physical storage pos, expiry/status |
| `marketTransactions` | bounded 512 | UUID-keyed replay-safe physical trade audit |
| `finishedPurchases` | UUID-keyed records | catalog item/quantity/price/debit/delivery/status/refund provenance |
| `migrations` | validated records | origin/destination/population/distance/remaining/status/timestamps |
| `regionalEvents` | bounded 128 | settlement, grounded type/cause/effect/recovery, tick |
| `foundings` | validated records | source/name/culture/bloc/target/storage/progress/founding status |
| `factionEngagements` | bounded 256 | observed combat/KILL/AMMO_CONSUMED records with actors/blocs/amount/weapon/detail/tick |
| `militaryAssets.ammoCount` | non-negative int default 0 | optional backward-compatible field for observed SW turret ammo |

Behavior and recovery:

- **Urban:** persisted streets/parcels/buildings/projects reload; unloaded chunks pause survey,
  street placement, parcel validation and construction without force-loading. Completed parcel
  access is revalidated with a physical-world BFS; materials are consumed/recovered through the
  real construction container path. Dedicated p03 restart preserved 4 constructed streets,
  7 completed parcels/buildings, residential capacity 16 and jobs 7 with exact 524/533/162 item
  consumption for three external sourced builds.
- **Market:** offers/purchases/trades persist with UUID idempotence; completed purchase replays do
  not double-debit or double-deliver; physical market stock remains the source for
  raw-for-finished delivery. Treasury debit is a monetary sink; failed physical delivery refunds
  once. Bounded transaction history (512) means an extremely old retry outside the window is not
  protected (documented limitation).
- **Regional:** grounded growth/stage/specialization re-evaluate from durable conditions.
  Migration/founding receipt is idempotent and updates population/NPC records atomically; no
  entity teleportation occurs. Auto-settlement is restricted by population/stage/market/conflict
  and cooldown.
- **Warfare:** Phase 5 conflicts/ceasefires remain the persistent source of hostility; scoreboard
  teams are rebuilt from persisted diplomacy and turret ownership after restart; unloaded chunks
  never mark NPCs/assets dead. Faction engagement history is bounded. Ammo decrease records are
  observed during military reconciliation; final-version physical `AMMO_CONSUMED` capture was
  unit-tested only (disclosed limitation).

## 5. Simulation and chunk policy

- Active/background mode is observed via `ServerLevel.isLoaded(center)`; unloaded settlements use
  deterministic numeric production/consumption only through the existing StockLedger/rules.
- Phase 11 schedulers are bounded and cursor-fair as listed in `ARCHITECTURE.md`; all world reads
  are guarded by loaded checks.
- New Frontiers calls no chunk-loading/force-loading API. Superb Warfare's own live turret
  `VehicleEntity.keepChunkLoaded` behavior is a third-party limitation, still treated as
  unresolved rather than dead by New Frontiers reconciliation.
- Background event queue is coalescing/bounded with retries; caravans advance only on
  server-running travel/ticks, never offline.

## 6. Quarantine and failure modes

| Condition | Response |
|---|---|
| Corrupt settlement/NPC/economy/Phase 11 record | quarantine record with reason, log, continue with valid records |
| Unknown/future schema (>10) | refuse parse, read-only registry, preserve original NBT |
| Missing content definition | report diagnostics/unresolved; never delete world records |
| Chunk unloaded during construction/market/urban/founding/migration | pause/wait; never force-load or assume empty |
| Save failure/crash | atomic temp-file protection; original preserved where required |
| Duplicate entity/record ID | reject/quarantine duplicates; loaded entity reconciliation removes extras |
| Invalid external datapack definitions | diagnose/reject definition, retain previous valid registry |

## 7. Verification references

Source-controlled summary and local-only evidence:
- Local Phase 11 reports: `docs/phases/PHASE_11_*.md` (ignored by Git for manual handling).
- Local evidence logs: `docs/evidence/phase11_*` (ignored by Git).
- Automated final suite: 491 unit tests, 46/46 required GameTests on clean GameTest world.
- Construction readiness follow-up: multi-source reservation fields (`multiSourceSupply`,
  `reservations`) are optional additive tags on existing construction project NBT (no schema bump);
  old projects load as legacy single-container. Dedicated evidence covers three large buildings
  constructed from three physical chests each, restart persistence, 57 remaining generated assets
  placed and inspected from saved world chunk data, six physical transforms, and nine autonomous
  cultural planner scenarios.
- Dedicated p01 market/regional/warfare scenarios; dedicated p03 sourced-asset/restart check;
  dedicated no-SW boot; clean-clone build/tests/GameTests on `phase-11-final` bundle.
- Historical phase reports remain in tracked `docs/PHASE*.md` and `docs/phases/PHASE_10_*.md`.

## 8. Phase 12 partial persistence note

Phase 12 is **COMPLETE for approved scope** (explicit deferred/nonblocking limitations) and adds
**no new NBT store and no schema bump**. Its bounded
operations coordinator persists decisions by reusing existing 128-bounded `regionalEvents`
(`OPERATIONS_DISPATCH` / `OPERATIONS_BLOCKED`) and duplicate-supply cooldown by checking existing
persisted `caravans` timestamps; in-transit conflict failure uses existing deterministic caravan
refund transaction ids and `caravan.failed` event. A clean p01 restart preserved caravans, events,
ceasefire/treaty and stock with no duplicate operation; full failure-injection coverage remains
open and local-only Phase 12 reports are under `docs/phases/PHASE_12_*` (ignored by Git).


## Settlement Generation 2.1 persistence note

`NewFrontiersWorldData` keeps schema 12 and stores per-settlement blueprint archives in optional tag `settlementBlueprints` as gzip-compressed JSON byte arrays (NBT string size limit avoided). Archives hold immutable blueprint revisions, diffs and lifecycle state; malformed archive entries are quarantined. No existing schema-12 legacy records are rewritten or reset. A real acceptance world restart verified compressed archive load, preparation lifecycle `PREPARED`, progressive construction preservation and final 33 building instances / 34 completed-or-cancelled projects.

## Settlement Generation 2.2 persistence and metrics note

Schema remains **12**. `FarmRecord` gains an optional additive `rotation` int tag (legacy records default to 0 on load); blueprint archives remain optional gzip byte arrays under `settlementBlueprints` with malformed records quarantined. Production collection now marks the Create millstone inventory block entity/chunk and destination container chunk unsaved, verified by a clean restart leaving millstones empty and exactly one output stack in the warehouse container. `SimulationMetrics` now records both full tick intervals and true server-tick work duration (Pre/Post) plus scheduler task counts; `SimulationScheduler` queue/budget behavior is unchanged. Restart verification covered interrupted full-footprint preparation (rolling 5,040/17,011 operations exact progress/consumption/reservations), production collection persistence and no-duplication, and final schema-12 world state with 36 projects (35 completed, 1 cancelled pre-prep), 35 building instances, 3 farm records and active warehouse.

## Settlement Generation 2.3 persistence note

Schema remains **12** (no bump). `NewFrontiersWorldData` adds an optional additive top-level `footpaths` list of route records. Each route persists stable ID, settlement pair, dimension, endpoints, ordered path points `(x,y,z,bridge,waterDepth)`, lifecycle status (`PLANNED`/`IN_PROGRESS`/`COMPLETED`/`BLOCKED`), optional project ID, message and deterministic ticks; malformed records are rejected/quarantined; reconciliation derives COMPLETED/BLOCKED from completed/failed/cancelled sitework projects; settlement deletion removes associated routes. `MineSiteSurvey`/`BuildingDefinition` farm `expected_inputs` are loader/data validation metadata, not new world state. Restart evidence: Scenario C `footpath plan` after clean restart returned `created=0 existing=1 blocked=0`, `footpath build` returned `operations=0 reused=true route COMPLETED`, persisted project `516cabd6-9a30-4acc-8522-c93aa3f3e71d` remained COMPLETED with exact 317/317 material consumption and the 306-point route/8 bridge cells unchanged; Scenario A restart preserved 11 new COMPLETED building/site projects, six farm records, active 16-container warehouse, and single-copy outputs (`flint=8`, `sand=8`, `red_sand=8`); Scenario B restart preserved the 304-point COMPLETED route and idempotent build/reconciliation. Material residual disclosure: Scenario A barn required 3,684 but consumed 3,126 because 558 matching cobblestone cells already placed beneath the barn were skipped; the 558 leftover cobblestone remained physically in staging chest `866,150,674` and is accounted in the physical audit, not claimed as consumed. Footpath build/reconciliation never creates duplicate projects/routes for a stable ID; actual-ore mine survey results and loaded-chunk-only behavior are recorded in the 2.3 validation reports.

## Settlement Generation 2.4 persistence note

Schema advances additively to **13** with real `migrateV12ToV13` (creating deterministic durable
legacy `NpcRecord` identities for persisted population and active lifecycle records; existing data
preserved, backup-before-write). New additive tags: `settlementLifecycles`,
`destructionTransactions`, `settlementDestructionHistory`, `conquestEstates`, `protectionBypasses`
and `attackContributions`; malformed records are quarantined, unknown/future schema remains
read-only. Destruction progress persists every state transition and pause boundary; restart
acceptance at all five boundaries (`ELIGIBLE`, `PREPARED`, `SETTLEMENT_FINALIZED`,
`TERRITORY_RELEASED`, `BALANCE_TRANSFERRED`) preserved exact state and completed once after resume
with conserved total supply. Protection claims are rebuilt from persisted active settlement/asset
records via a revision counter; no claim state is storage-only. Scenario F injected malformed NPC
record into `Gen24_Corrupt` and verified restart/force-extinct stayed `ACTIVE` with `unresolved=1`
and no destruction transaction/history. **High-bank bridge hardening remains NOT VERIFIED/deferred**
and no bridge/walkability persistence changed in 2.4.

## Settlement Generation 2.5 persistence note

Schema advances additively to **14** with real `migrateV13ToV14`: existing data is preserved and
empty `factionTerritories` plus `mapRevision=0` are added when absent, without fabricating any
territory. New additive stores: `factionTerritories` (UUID id, owner faction, dimension, sorted
deduplicated chunk cells up to 4,096, revision, created/updated ticks, active flag, source) and
`mapRevision`. Malformed records and active cell overlaps in the same dimension are quarantined in
`rejected` while valid records load; unknown/future schemas remain read-only. `mapRevision` bumps
on settlement creation/deletion, visible settlement updates (name/faction/dimension/center/stage),
lifecycle state transitions and territory mutations, not population-only updates. Protocol data
is derived from persisted state on demand; no client display marker/territory is stored in world
save. Final acceptance world NBT audit (`run/asset_pipeline/settlement_generation_2_5/reports/
validation/persistence_audit.json`): schema 14, mapRevision 45, 8 settlement records (7 active,
1 destroyed), 10 active territories (Overworld 9 records/50 cells, Nether 1 record/4 cells), 0
rejected records; clean restart restored `Cartography service ready: revision=41, 7 markers, 10
territories` and final map revision 45. High-bank bridge hardening remains NOT VERIFIED/deferred.


## Settlement Generation 2.6 persistence note

Schema advances additively to **15** with a real `migrateV14ToV15` that preserves every prior tag
and creates empty `armoryProcurements`, `npcLoadouts`, `npcPurses`, `moneyLoot` and
`deathRecoveries` lists when absent; no weapons, ammunition, purses or equipment are fabricated
during migration. New records validate UUID identity, references (settlement/NPC existence),
bounded quantities, non-negative balances and referential fields; malformed records are quarantined
in `rejected`. `SettlementLifecycleService.totalCurrencySupply()` and the market monetary report
include NPC purses and pending death money loot alongside treasuries, player wallets and conquest
estates. Reconciliation is bounded and restart-safe: pending procurements complete/refund with
idempotent currency references, pending money loot is marked consumed when the player wallet
journal contains `npc-loot:<id>`, death transactions resume to completion with deterministic ammo
drop UUIDs/escrow full ItemStacks, and loaded NPCs are hydrated from authoritative loadout records
(no duplicate equipment in entity NBT). Acceptance world audit loaded schema 15 with 58 NPC records,
54 loadouts, 28 procurements, 6 death recoveries and 6 loot records (0 quarantined); clean restart
preserved every examined loadout weapon/magazine/carried reserve and stock count, and the
24,908-credit supply was conserved across funding, death, pickup, full-warehouse escrow delivery
and restart. High-bank bridge hardening remains NOT VERIFIED/deferred.

## Settlement Generation 2.7 persistence note

Schema advances additively to **16** with a real `migrateV15ToV16` that preserves every prior tag
and creates empty `npcSchedules` and `bedReservations` lists when absent; no schedules,
reservations, beds or NPCs are fabricated during migration. `npcSchedules` (`DailyScheduleRecord`,
keyed by NPC UUID) store profile, phase, activity, worksite id/position, bed reservation id/
dimension/head position, monotonic revision, updated tick and status. `bedReservations`
(`BedReservationRecord`, keyed by `dimensionId|bedHead.asLong()`) store owner NPC/settlement,
canonical bed head, revision, active/released state and tick; the latest record per bed preserves
release history semantics. Records validate UUIDs, valid dimension ids, enum phase/activity,
optional bed completeness, non-negative revision/tick and NPC/settlement references; malformed
records are quarantined per record while valid records load. Restart recomputes phase from world
day time, retains active bed reservations and sleeping NPC identity, self-heals a stale
`OCCUPIED` bit when no real sleeper/reservation occupant exists, and never force-loads chunks.
Acceptance world audit (`run/asset_pipeline/settlement_generation_2_7/`): clean restart restored
all 7 active bed reservations with identical IDs/beds and the same 7 sleeping NPCs under schema
16, with 19 schedules (15 live NPCs + 4 Founders), 0 quarantined records, and restart during work
and combat preserved worksites/routines/active target. High-bank bridge hardening remains NOT
VERIFIED/deferred.

## Settlement Generation 2.8 persistence note

Schema advances additively to **17** with real `migrateV16ToV17`: existing data is preserved and
empty `tradeShipments`, `tradeCaravanPurses` and `tradeIncidents` lists are added when absent; no
shipments, purses, incidents or cargo are fabricated. `tradeShipments` store bounded manifest/
stolen/delivered/dropped ItemStack components, payment fields, route points, waypoint index,
carrier/escort UUIDs, stage, robbery count/cooldown, message and ticks. `tradeCaravanPurses` store
escrow initial/remaining/delivered/refunded/stolen amounts, status, carrier UUID and revision;
load validates conservation (`remaining+delivered+refunded+stolen == initial`) and cross-checks
exactly against shipment payment fields. `tradeIncidents` store bounded robbery/destruction/
recovery/route/settlement-unavailable records with optional attacker UUID/faction, cargo/money
and tick. Malformed records or records referencing unknown settlements/shipments are quarantined
in `rejected`; duplicate IDs are rejected; removing a settlement cleans its trade shipments,
purses and incidents. `SettlementLifecycleService.totalCurrencySupply()` includes caravan purse
remaining escrow alongside treasuries, wallets, estates, NPC purses and pending money loot.
Isolated runtime schema 16->17 migration wrote the migration backup and loaded 0 quarantined
records; restart mid-shipment restored active shipment/purse/carrier/route and continued exact
reconciliation; final runtime evidence conserved 30,000 credits across treasuries, NPC purses and
escrow. See `docs/SETTLEMENT_GENERATION_2_8.md`.

## Pre-2.8 bridge hardening persistence note

No schema bump was introduced by the pre-2.8 bridge hardening milestone. `FootpathRoute.PathPoint`
NBT adds only an optional boolean `suspension` flag (absent/false loads as legacy non-suspension
point), preserving all existing footpath records and schema 16 compatibility. Completed suspension
bridge structures are ordinary blocks placed through the existing `ConstructionService` sitework
project and material reservation/execution pipeline; no new bridge metadata store or force-loading
was added. Restart verification in `run/asset_pipeline/bridge_hardening/reports/restart_persistence.txt`
confirmed COMPLETED route/project and physical bridge blocks persisted unchanged.

## Settlement Generation 2.8.1 persistence note

Schema advances additively to **18** with a real `migrateV17ToV18`: every existing tag and record is
preserved and empty `operationReceipts`, `economyQuarantines` and `settlementDeletionAudits` lists
are added when absent. No receipts, quarantines, APIs or audits are fabricated during migration.

* **Durable operation receipts.** `operationReceipts` stores `OperationReceipt(operationKey, kind,
  tick)` outside the bounded diagnostic journals (`MAX_TRANSACTIONS`, attack/diplomatic history,
  etc.). Keys are trimmed, non-blank and at most 192 chars; kinds are trimmed, non-blank and at most
  48 chars; ticks must be non-negative. `recordOperationApplied` is an idempotent no-op for an
  existing key and is rejected on read-only data. Receipts are **never evicted automatically** and
  have no built-in size cap, so the store grows with the number of critical financial/item
  operations; they are intended to be retained for world lifetime and only removed by an explicit
  operator repair/compaction tool. Malformed or duplicate-key records are quarantined in `rejected`.
  The existing bounded journals keep their previous sizes as diagnostic history only.
* **Economy quarantines.** `economyQuarantines` stores `EconomyQuarantine(settlementId, reason,
  tick)` (reason non-blank, at most 256 chars). A rejected serialized economy with a parseable
  settlement id matching a loaded settlement persists a quarantine marker instead of minting a
  default; an unattributed corrupt economy record conservatively quarantines every settlement that
  lacks a valid economy. `SettlementEconomy.fromTag` still defaults legacy saves whose
  `currencyBalance` key is entirely absent to 10,000, but a present key with the wrong type,
  negative balance, mistyped journal or non-chaining journal is corrupt and thrown.
  `repairMissingEconomies` only creates the legacy deterministic default for settlements with
  neither an economy nor a quarantine marker; `ensureEconomy` throws
  `SettlementDataException` for quarantined settlements and never mints. `SettlementService.create`
  explicitly calls `ensureEconomy(id)` for each genuinely new settlement so initial state is
  explicit and persisted. Repeated restarts keep the same rejected records/quarantine markers with
  no duplicate entries and no default treasury.
* **Reservation-aware treasury primitives.** `NewFrontiersWorldData.reservedCurrency(id)` sums
  exact open (`RESERVED`) tariff reservation amounts paid by the settlement (overflow rejected);
  `availableCurrency(id)` subtracts open reservations from the stored balance and throws
  `SettlementDataException` for unknown settlement, quarantined or missing economy, or a negative
  result instead of clamping. `RailwayTariffService` and `TreasuryOperations` have since been
  wired to these primitives by the 2.8.1 economy hardening (durable receipts, reservation-aware
  debits and inactive-payee settlement guards); the earlier "intentionally unchanged" note is
  obsolete. `SettlementLifecycleService.finalizeSettlement` releases **all** open tariff
  reservations where the destroyed settlement is payer **or** payee, so a destroyed payee can never
  later be credited.
* **Administrative settlement deletion.** `NewFrontiersWorldData.remove(id)` is idempotent (absent
  settlement returns empty without a new audit). Before removal it resolves every non-terminal
  `tradeShipments` record touching the settlement: remaining escrow (`purse.remaining`, capped at
  `shipment.remainingPayment()`) is transferred to a surviving active destination (reference
  `tradecaravan:<shipment>:settlement-deletion:<deleted>`), refunded to a surviving active source
  (reference `tradecaravan:<shipment>:settlement-deletion-refund:<deleted>`), or counted as
  `currencyForfeited` when the counterpart is absent/inactive/quarantined/missing an economy or the
  credit fails; deterministic transaction UUIDs, tick = max shipment/purse/tariff updated tick, and
  operation receipts `settlement-delete:<deleted>:<shipment>` guard against duplicates. Zero escrow
  never creates a zero-amount transaction. Physical cargo is explicitly forfeited and recorded in
  the audit (remaining manifest stacks/items; fallback manifest totals) with terminal stage `LOST`
  when the source is deleted and `CANCELLED` when the destination is deleted; no cargo is claimed
  delivered or returned. Deletion accounting is complete for removed value: the deleted
  settlement's valid/unquarantined treasury balance, every removed NPC purse balance (including
  surviving escorts whose purse credit fails), and `PENDING` money loot amounts are added to
  `currencyForfeited`; removed loadout weapon/carried stacks and death-recovery pending
  weapon/ammo stacks are counted in `cargoStackCountForfeited`/`cargoItemCountForfeited`; the audit
  message explicitly records the forfeited treasury/NPC purse/pending loot/other currency and
  cargo/escrow/escort counts. Temporary escorts on removed shipments that still belong to a
  surviving settlement are preserved as `DEAD` (entity link cleared), their issued loadout is
  converted into a deterministic `DeathRecoveryRecord` escrow (`LOOT_CAPTURED`,
  `"escort recovered from deleted settlement"`), their schedules/beds/workers are removed, their
  purse balance is credited to the surviving settlement economy with a deterministic reference and
  receipt (or forfeited/audited on failure), and existing death-recovery records for that escort
  are never removed. Open tariff reservations where payer or payee is deleted are removed and
  counted in `releasedTariffReservations` (terminal ones removed as stale); dangling virtual
  caravans are removed and logged; surviving-settlement railway funding reservations for removed
  projects and surviving-settlement military mission supply reservations targeting the deleted
  settlement have their reserved `StockLedger` quantities released (never throwing; failures
  logged), with the deleted settlement's own ledger left to its removed economy. Every
  settlement/NPC-owned store that would quarantine on reload (armory loadouts/purses/loot/
  recoveries/procurements, schedules/beds, trade purses/incidents, market/urban/regional/migration/
  founding/military/background/simulation records, railway assignments/manifests/construction/
  funding/crews/surveys/visits/tariffs, waypoints/logistics, projects/buildings/farms/workers, etc.)
  is cleaned and counted in `removedStaleRecords`. Destruction history remains an intentional
  archive. Each successful deletion appends one deterministic `SettlementDeletionAudit` (id =
  `nameUUIDFromBytes("newfrontiers:settlement-deletion:" + id)`, bounded to the most recent 512) and
  records the `settlement-delete:<id>:audit` receipt. Reloading after deletion produces no new
  quarantines attributable to the removed settlement.

Unit verification covers schema 17->18 fixture preservation/idempotent reload/future-schema
read-only, malformed/duplicate new records, economy quarantine persistence/no-mint/determinism
including unattributed corruption and legacy absent-currency default, receipt validation and
restart durability, reserved/available currency, and source/destination deletion across
`IN_TRANSIT`, `ARRIVED`, `RETURNING` and `RECOVERY_REQUIRED`, zero escrow, quarantined counterpart
forfeiture, idempotent repeated delete, audit persistence, tariff/caravan/NPC record cleanup with
zero reload quarantines. Runtime world restart evidence for 2.8.1 is not claimed by this
persistence worktree.

### Generation 2.8.1 follow-up: lifecycle and bounded retention hardening

* **Temporary escort residency.** `NpcRecord` escort profession
  `newfrontiers:trade_caravan_escort` is excluded from settlement resident counts in
  `NewFrontiersWorldData.refreshLifecycleNpcCounts`, `repairMissingLifecycleRecords`,
  `SettlementLifecycleService.lifeCount` and `forceExtinguish`. Alive temporary escorts never keep
  settlements alive, block extinction transactions, or inflate population counts; dead residents
  plus alive escorts still reach extinction eligibility.
* **Fair lifecycle reconciliation.** `SettlementLifecycleService.reconcileAll` and
  `processPendingTransactions` use in-memory round-robin cursors over sorted UUID strings (no
  persisted cursor required). Each pass still attempts at most `maxSettlements` /
  `maxTransactions` candidates; unprocessed `requestReconcile` IDs remain in the bounded pending
  set (up to 256) until successfully reconciled instead of being cleared/dropped, so settlements
  and pending destruction transactions beyond the first budget slice are reached in later passes
  without starvation.
* **Quarantine false positives and corrupt lifecycle records.** `hasQuarantinedNpcForSettlement`
  only matches rejected records that look like NPCs (`id` and `settlementId` UUIDs plus an NPC
  marker string such as `name`/`lifeState`/`cultureId`/`professionId`), so malformed non-NPC
  stores cannot block extinction. Rejecting a lifecycle record for a loaded settlement records the
  durable idempotent operation receipt `lifecycle-quarantine:<settlementId>` (kind
  `lifecycle-quarantine`, tick 0; constants `LIFECYCLE_QUARANTINE_PREFIX` /
  `LIFECYCLE_QUARANTINE_KIND`). `repairMissingLifecycleRecords` skips marked settlements, and
  `SettlementLifecycleService.reconcile` refuses to create an ACTIVE lifecycle, overwrite the
  corrupt record or advance destruction for them, returning `ACTIVE` with `unresolved=1` and message
  `extinction blocked: quarantined/corrupt lifecycle record preserved`; valid lifecycle records are
  unaffected and the marker persists across save/load.
* **Bounded retention caps (oldest-by-(tick,id) eviction).** `NewFrontiersWorldData` applies
  deterministic retention in mutators and load trim while never evicting active/pending/non-terminal
  records or escrow-bearing purses:
  * `MAX_TRADE_INCIDENTS = 4096`: `addTradeIncident` evicts the oldest incident on overflow instead
    of throwing; load trims to the same cap.
  * `MAX_TERMINAL_TRADE_SHIPMENTS = 1024`: terminal (`DELIVERED`/`CANCELLED`/`ROBBED`/`LOST`)
    shipments above cap are evicted oldest first on `addTradeShipment`, `putTradeCaravanPurse` and
    load trim (never from the hot `updateTradeShipment` carrier-position path), and only when
    **all** safety gates pass: `remainingPayment() == 0`, the matching purse is missing only when
    `paymentAmount == 0` or the payment is already fully settled (`remainingPayment() == 0`), any
    present purse has `remaining == 0` and matches the shipment's initial/delivered/refunded/
    stolen/remaining amounts and settlement endpoints, and every `escortNpcIds()` entry has the
    durable receipt `tradecaravan:<shipment>:escort-dismiss:<escort>` (`operationReceipts`).
    Pruned shipments remove their purses and incidents together. Non-terminal shipments, positive
    remaining payment, mismatched/missing-indicating escrow purses and undismissed escorts are
    never pruned.
  * `MAX_ARMORY_PROCUREMENTS = 1024` (terminal `COMPLETED`/`FAILED`/`REFUNDED`),
    `MAX_DEATH_RECOVERIES = 1024` (only fully released `COMPLETED` records with
    `pendingWeapon().isEmpty()`, `ammoReleased()`, and no `PENDING` linked money loot),
    `MAX_MONEY_LOOT = 1024` (`PICKED_UP`) and `MAX_FINISHED_PURCHASES = 1024` (non-`PENDING`
    statuses) prune oldest by updated tick then id from their `put*` mutators and load trim.
    Pending procurements, in-progress recoveries, completed recoveries with escrow weapons/ammo or
    pending loot, `PENDING` money loot and `PENDING` finished purchases are never pruned.
  * `operationReceipts` remain strictly append-only/durable and are **never evicted** by any of
    these caps.
* **Fail-closed store types and non-compound entries.** All `NewFrontiersWorldData` store readers
  now fail closed when an optional store tag is present with a non-list type (including list-only
  readers and migrations): load returns a read-only object preserving the original NBT, rejects
  writes, and `save` returns the original tag unchanged instead of silently dropping raw data.
  Absent optional tags remain legacy-compatible empty stores. A non-compound element inside a store
  list is quarantined in `rejected` as a wrapper compound `{raw: <original tag>}` with reason
  `store entry is not a compound`, while valid sibling records still load and the quarantine
  survives save/load. Migration `putEmptyListIfAbsent` no longer overwrites a present wrong-type
  tag.
* **Durable lifecycle transfer receipts.** `SettlementLifecycleService.transferBalance` records
  durable operation receipts for each conquest currency effect after its state mutation succeeds:
  debit key `currency:<settlementId>:destruction:<txId>:debit` (kind `currency`), player credit key
  `wallet:<playerId>:destruction:<txId>:credit` (kind `wallet`) and estate credit key
  `estate:<recipientKey>:destruction:<txId>:credit` (kind `estate`). Each effect checks the receipt
  OR the existing bounded economy/wallet/estate journal reference (legacy saves) before applying;
  legacy journal hits backfill the receipt without moving currency again. Receipts are written only
  after the economy/wallet/estate update succeeds, so failed updates never record an unapplied
  effect. Even when >64 newer journal entries evict the original references, repeated transfer,
  advance, save/load or restart attempts never double-debit or double-credit and total supply is
  conserved (PLAYER, FACTION_ESTATE and NEUTRAL_ESTATE recipients).
