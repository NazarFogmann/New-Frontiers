# Generation 2.10 — Railway Security & Maintenance: Implementation, Gameplay & Verification

**Status:** **COMPLETE** for the Generation 2.10 acceptance scope after independent QA review and
P1/P2 fixes; final verification/evidence summary below and in `docs/evidence/generation_2_10/`.
Historical baseline audit remains in `docs/GENERATION_2_10_RAILWAY_AUDIT.md`.

This document records what already existed, what was defective, what was added, what is
intentionally deferred, what was verified against real Create 6.0.10 runtime behavior, and what
remains unverified.

---

## 1. Scope and architecture

Generation 2.10 builds directly on the real Create railway integration and the Generation 2.9
accounting/persistence guarantees. It does not introduce virtual trains, a parallel railway
simulation, a new NPC entity framework, or new fuel/production chains.

### 1.1 Boundaries

```
Create 6.0.10 runtime (real trains, schedules, stations, track graphs, ports, signals)
        │  reflection-backed narrow snapshots/explicit operations ONLY
        ▼
CreateRailwayAdapter / CreateRailwayAdapterImpl
        │
        ▼
New Frontiers railway domain services (server thread only)
  RailwayRouteService / RailwayDispatchService / RailwayCargoService / DeliveryVerifier
  RailwayTrainService / RailwayTariffService / RailwayFundingService / ConstructionService
  [2.10] RailwayInfrastructureService  — monitoring, condition, incidents, ownership
  [2.10] RailwayMaintenanceService     — material-backed repair lifecycle
  [2.10] RailwaySecurityService        — patrol duties, hostile observation, lifecycle
  RailwayPatrolGoal on existing NpcEntity (real PathNavigation; no teleport)
        │
        ▼
NewFrontiersWorldData schema 21 (additive railway stores, receipts/reservations, map revision)
        │
        ▼
MapSnapshotBuilder / MapCodec / ClientMapCache / optional Xaero adapter; commands/diagnostics
```

- No live Create runtime object is serialized. Only stable domain identities (segment/station/
  train UUIDs as existing) and monitoring/incident/maintenance/patrol records are persisted.
- No chunk is force-loaded. Loaded-only inspection distinguishes `UNKNOWN` (unloaded/no data)
  from confirmed `DAMAGED`/`UNAVAILABLE`.
- Create train schedules are never overwritten except through the existing guarded
  `RailwayTrainService` ownership flow; dispatch refusal does not touch Create schedules.

### 1.2 Persistence schema 21 (additive)

`CURRENT_SCHEMA_VERSION = 21`; `migrateV20ToV21` preserves every existing record verbatim and
adds empty new stores/cursor. New strict NBT records in `com.newfrontiers.railway`:

| Record | Purpose | Key rules |
|---|---|---|
| `RailwayInfrastructureRecord` | monitored station/track section/bridge/junction/depot/security post | kind, owner settlement/faction, dimension/anchor, source asset UUID, state (`UNKNOWN`, `OPERATIONAL`, `DAMAGED`, `UNAVAILABLE`), checked/changed ticks, bounded message |
| `RailwayIncidentRecord` | structured durable incident | type (`TRACK_DAMAGE`, `MISSING_TRACK`, `STATION_UNAVAILABLE`, `INFRASTRUCTURE_DAMAGE`, `HOSTILE_PRESENCE`, `TRAIN_DISRUPTION`, `MAINTENANCE_FAILURE`, `BLOCKED_SECTION`), severity, source, status OPEN/RESOLVED, infrastructure/reference/settlement/dimension/position, timestamps, message/resolution |
| `RailwayMaintenanceRecord` | maintenance disposition/lifecycle linked to `ConstructionProject` | infrastructure/incident/settlement/dimension/anchor, status (`OPEN`, `AWAITING_MATERIALS`, `IN_PROGRESS`, `BLOCKED`, `VALIDATING`, `COMPLETED`, `CANCELLED`, `MANUAL_REQUIRED`), projectId, workerNpcId, priority |
| `RailwayPatrolRecord` | durable NPC railway security patrol assignment | npc/settlement/faction, dimension, ordered route 1..32 unique anchors, routeIndex, status ACTIVE/RELEASED, progress timestamps |

Caps/retention: infrastructures ≤2048; incidents ≤1024 trimming only oldest RESOLVED (never
OPEN); maintenances ≤512 trimming only terminal; patrols ≤512 trimming only RELEASED; station
visits ≤4096 trimming only oldest DEPARTED. Settlement deletion cleanup removes new records and
station visits keyed by both association UUID and Create station UUID. Map revision advances only
on map-visible field changes (not messages/cursor/progress).

### 1.3 Create 6.0.10 integration facts verified

- Installed runtime Create `6.0.10` commit `ac0c444d9828da3453ae8cc65338e8de063286fb`; there is no
  official railway API for trains/stations/schedules/signals; the adapter remains the only
  reflection boundary and new 2.10 features only read snapshots/world blockstates and place
  ordinary blocks through the existing material-backed executor.
- Real Create track blocks use serialized enum properties (e.g. `shape=xo`) whose `toString()`
  differs from the serialized value; authored-property comparison now compares
  `Property.getName(value)` serialization. Real GameTest proves intact `create:track` validates
  OPERATIONAL and missing track repairs to the exact authored state.
- Station block destruction/replacement creates a new Create edge-point UUID; station rebuild is
  therefore recorded as `MANUAL_REQUIRED` maintenance (operator rebuild/re-register flow) rather
  than automatically fabricating a station and corrupting the association.
- Unloaded chunks are UNKNOWN; Create train logical state is never simulated.

---

## 2. Railway infrastructure monitoring

Implemented in `RailwayInfrastructureService`:

- `syncAssets`: derives records from operational/completed `RailwaySegment` paths
  (`TRACK_SECTION`/`BRIDGE`), registered `RailwayStation` associations (`STATION`),
  multi-segment waypoint junctions (`JUNCTION`), and completed `railway_maintenance_depot_*` /
  `railway_security_post_*` buildings (`DEPOT`/`SECURITY_POST`). Ownership derives from station/
  building settlement, linked `RailwayConstructionProject.settlementId`, or waypoint settlement.
- `scanBatch(tick, maxAssets)`: bounded fair persisted-cursor pass; never scans whole network per
  tick; no forced chunk loading.
  - Track/bridge expected states: authored `create:track[shape=xo|zo,waterlogged=false]` on
    contiguous straight path cells; bridge deck `minecraft:stone_bricks` below; pure curves are
    not misinterpreted as missing track.
  - Station: loaded `create:track_station` block + live Create adapter station matching
    association id/location; `UNAVAILABLE` when association/Create station is missing.
  - Facilities: authored rotated blueprint blocks of the completed building.
- Condition states: loaded mismatch -> `DAMAGED` (`MISSING_TRACK` air/replaceable, `TRACK_DAMAGE`
  wrong track shape, `BLOCKED_SECTION` foreign non-track obstruction, `STATION_UNAVAILABLE`,
  `INFRASTRUCTURE_DAMAGE`); no mismatch with unloaded required positions -> `UNKNOWN`; all loaded
  verified -> `OPERATIONAL`.
- Incidents: open incident dedupe by infrastructure + type + source; severity HIGH for stations/
  track, MEDIUM for facility; resolution idempotent when scan confirms `OPERATIONAL` or operator
  resolves after confirming health. Never deletes OPEN incidents by retention.
- Maintenance auto-request on damaged/unavailable owned assets; dispatch restriction API returns
  reason for confirmed damage/unavailability, any OPEN incident, or active maintenance. UNKNOWN/
  unloaded never restricts.

### 2.1 Infrastructure commands

Under `/newfrontiers railway` (permission level 2, bounded output):

- `infrastructure list`
- `infrastructure inspect <id>` (live loaded-only inspection + mismatch listing)
- `infrastructure scan [assets 1..512]`
- `incident list|open|inspect <id>|resolve <id> [note]` (resolution re-checks live health and
  refuses while loaded infrastructure remains DAMAGED/UNAVAILABLE; already-resolved is idempotent)
- `maintenance list|inspect <id>|request <infra> [priority]|assign <id> <npc>|step <id> [blocks]|
  repair <infra> [blocks]|cancel <id>`
- `patrol list|inspect <id>|assign <settlement> <npc>|assign-post <settlement> <npc> <x> <y> <z>|
  release <id>`

---

## 3. Material-backed maintenance & repair

Implemented in `RailwayMaintenanceService` + `ProjectExecutor` railway repair mode:

- Repair request dedupes active maintenance per infrastructure and builds exact loaded mismatches
  (track/bridge/junction/facility; station recorded `MANUAL_REQUIRED`).
- Foreign non-air non-replaceable blocks at target positions produce `MANUAL_REQUIRED`/obstruction
  and are never overwritten; same-block wrong-state replacement is allowed.
- Repair work is a real persisted `ConstructionProject` (`multiSourceSupply=true`, synthetic
  `newfrontiers:railway_repair` definition recognized via the linked maintenance record) with
  exact target states in adaptation operations and required materials derived from actual block
  items (`StructureBlueprint.itemIdFor`). Physical items come only from the owner settlement's
  active central warehouse (`MaterialSupply` soft reservations, `WarehouseReservations`
  visibility, `ProjectExecutor` one-item-per-block extraction/refund/persist).
- Missing materials -> `AWAITING_MATERIALS`, no claims/fabrication; restocking allows bounded retry
  (immediate operator retry bypasses material retry cooldown). Cancel releases unconsumed soft
  reservations via project cancellation, retains placed blocks, no refund of consumed items.
- Completion validates targets and re-scans infrastructure; local repair restores actual block
  state, resolves scan incidents only when `OPERATIONAL`, and restores dispatch eligibility.
- Assigned `newfrontiers:railway_maintainer` NPC duty uses real path navigation to the repair
  anchor; scheduled pass advances at most one staffed repair. Worker death/removal/move/death
  clears the worker assignment; operator `step`/`repair` commands remain legitimate player-
  directed maintenance. `railway_maintainer` is non-combat in armory policy; guards keep existing
  GUARD loadout/targeting.

---

## 4. Security patrols, incidents and NPC integration

Implemented in `RailwaySecurityService`, `RailwayPatrolGoal` and bounded NPC/production/daily-life
hardening:

- Professions: `newfrontiers:railway_guard` (explicit GUARD role, existing SW armory/guard target
  behavior) and `newfrontiers:railway_maintainer` (explicit non-combat policy).
- `assignPatrol(settlement, npc, route)`: living resident same settlement/dimension, route 1..32
  unique anchors; rejects existing active patrol, active maintenance worker role, production
  worker, non-released WorkerAssignment, caravan escort; sets guard profession; persists record.
- `RailwayPatrolGoal` priority 5 (below melee/escort combat, above daily routine): real
  `PathNavigation` createPath/moveTo only, arrival radius, bounded path retry/backoff, yields to
  combat/emergency and bed/sleep routine, defers unloaded targets/current chunks, never teleports
  or force-loads.
- `poll(tick)` bounded fair pass (≤8 active patrols/pass): validates living resident settlement/
  dimension/faction ownership; releases on death/removal/settlement inactive/faction capture
  change; stops navigation; clears maintenance worker assignment on death/removal.
- Hostile observation: only loaded `NpcEntity` position + loaded `LivingEntity` query within 16
  blocks using existing `FactionCombatRuntime.isValidCombatTarget`; creates/dedupes OPEN
  `HOSTILE_PRESENCE` incident (no entity UUID/count/player identity in message) near nearest
  infrastructure (within 48 blocks) or patrol reference; resolves when loaded scan observes no
  hostile target. Never scans unloaded areas; no invented train HP/attack events.
- Daily life: active railway duty NPCs skip competing building worksite movement while retaining
  home/bed/sleep routine; combat override preserved. Production/infrastructure recruitment skips
  active railway duty NPCs and ignores RELEASED WorkerAssignment conflicts.
- Protection: `ProtectionService` indexes owned railway station and track claims; railway station
  and segment add/update/remove mutations trigger protection revision refresh (facility buildings
  are already indexed as completed buildings).

---

## 5. Safe railway operations & reliability hardening

Fixed defects (see audit §5 for baseline evidence):

- **Scheduler starvation (F1):** `railway:poll` reschedules only itself; poll/visits/construction/
  infrastructure/maintenance/security each self-schedule independently. Regression test
  `RailwaySchedulerCadenceTest` proves poll does not move/cancel construction and construction
  executes at tick 60/next at 120.
- **Tariff settlement/partial/recovery/cancel (F2–F4):** receipt rollback removes partial
  receipts (no minting on retry); `PARTIALLY_DELIVERED`/`RECOVERY_REQUIRED` no longer terminate
  tariff incorrectly; terminal/cancel settles physically delivered quantity or releases only zero
  delivery; missing-train recovery transition writes once; recovered train at destination verifies;
  verifier request/assignment writes idempotent; manifest recovery propagates and can converge to
  delivered; cancel terminalizes manifest/logistics request coherently.
- **Cargo integrity (F5):** duplicate non-terminal staging rejected; exact request quantity
  enforced; collision-safe order id; manifest persisted before package insertion with extraction/
  manifest rollback; all ports inspected; unloaded source/dest ports defer instead of false loss;
  destination observation normalizes loaded>=delivered invariant.
- **Physical safety (F6):** track builder rejects foreign non-replaceable rail-cell obstruction;
  station/train build preflight rejects obstruction/inactive settlement/block entities and rolls
  back newly placed blocks on failure; funding reserve write failure releases reservation;
  geo plan failure cleanup; crew assign/release invariants; reconcile terminal/paused guard;
  lastProcessedTick fairness update; MaterialSupply dimension-aware active reservation keys.
- **Ownership/route (F7):** station registration requires waypoint belongs to settlement and
  rejects duplicate waypoint association; unregister allows historical terminal references;
  trade route denies active diplomatic hostility and inactive/quarantined settlements; dispatch
  gate refuses before tariff/schedule on unsafe infrastructure and revalidates before install.
- **Persistence/cleanup (F8):** schema 21 additive migration/tests; visit deletion by Create
  station id; visit cap; rail store caps/retention; strict new-record parsers.

---

## 6. Map and client integration

- `MapMarker.CATEGORY_RAILWAY` uses existing wire fields/`MapCodec.VERSION = 1` unchanged;
  deterministic UUIDs; tooltip `type=... | status=...`.
- `MapSnapshotBuilder` adds bounded prioritized markers: open incidents, active/manual
  maintenance, active patrol areas (stable route first point; no progress churn), stations,
  depots/security posts, damaged infrastructure, then healthy infrastructure (160 railway marker
  cap within global 1024 cap); strings sanitized/UTF-8 bounded; no hidden hostile entity data.
- Map revision bumps on station/infrastructure/incident/maintenance/patrol map-visible changes;
  patrol progress does not churn revision.
- `ClientMapIntegration` logs `railwayMarkers=` alongside existing counts; optional Xaero bridge
  handles RAILWAY key prefix/tooltip. Xaero mods absent in runtime -> rendering NOT VERIFIED;
  no-Xaero sync is verified with two real clients.

---

## 7. Facilities

Added original material-accounted facilities with cultural variants:

- `newfrontiers:railway_maintenance_depot_{nwu,european,eastern}` — WORKSHOP, purpose
  `railway_maintenance`, 2 jobs, 0 residential capacity, storage/worksite blocks, real derived
  material costs, AIR_ONLY placement, open ground-level entrance.
- `newfrontiers:railway_security_post_{nwu,european,eastern}` — MILITARY, purpose
  `railway_security`, 2 jobs, 0 residential capacity, chests/worksite, same validation.
- Completed facilities register as monitored `DEPOT`/`SECURITY_POST` infrastructure; daily-life
  GUARD/CIVILIAN role compatibility matches category/workplace jobs; existing settlement building
  cap/planner rules apply. No new production chains or fuel categories.

---

## 8. Verification and evidence

### 8.1 Automated suites

- Full JUnit (`gradlew test --console=plain --no-configuration-cache`): **874/874 tests passed,
  135 suites, 0 failures/errors/skipped**. Includes:
  - schema 20→21 migration/fixtures/quarantine/retention/deletion (`RailwayPersistenceSchema21Test`),
  - building assets (`Generation210RailwayAssetsTest`),
  - map markers/codec/delta/cache (`RailwayMapMarkerTest`),
  - economy/dispatch/cargo/verifier/tariff/funding/construction/physical safety
    (`RailwayReliabilityHardeningTest` plus existing railway suites),
  - security patrols/lifecycle/protection/armory/recruitment (`RailwaySecurityPatrolTest`),
  - scheduler cadence regression (`RailwaySchedulerCadenceTest`),
  - large railway network workload (`RailwayScalePerformanceTest`: 64 stations/64 segments/144
    infrastructure/512 incidents/256 maintenances/64 patrols; latest observed map build+roundtrip
    3 ms / snapshot 30,416 bytes, save 1 ms, load 4 ms, 100 gate scans 16 ms, 160 capped railway
    markers).
- Isolated GameTestServer in disposable worktrees:
  - `RailwayMaintenanceGameTests` (3 required): real `create:track` monitoring/repair with real
    warehouse material consumption/insufficient-material refusal, foreign-block no-overwrite,
    station damage MANUAL_REQUIRED without fabrication, unloaded infrastructure UNKNOWN not
    damaged.
  - `RailwaySecurityGameTests` (3 required): real spawned NPC patrol movement with actual
    PathNavigation/no teleport, loaded hostile detection incident/dedupe/resolution, death/release.
  - `RailwayMaintenanceGameTests` now also covers a new damage remaining after project completion
    (maintenance stays BLOCKED, never falsely COMPLETED).
  - Existing 69 required railway/Create/station/train/physical-cargo GameTests remain green:
    final run **76/76 required GameTests passed** in a fresh disposable runtime worktree
    (`docs/evidence/generation_2_10/gametest_final_summary.txt`).
- Build/licensing: final `gradlew build validateReleaseLicensing` passed; JAR `newfrontiers-0.1.0.jar`, 3,011,042 bytes, 984 entries, SHA-256 `32400C20F770A2B26A2BF4F3D2EC34F273F5A51E05AA8091046FF39EEDAEB074` (dev/release license validation errors=0 warnings=0).

### 8.2 Isolated dedicated-server + two real clients

Evidence: `docs/evidence/generation_2_10/dedicated_server_summary.txt`,
`dedicated_server_run1.log.txt`, `dedicated_server_restart.log.txt`,
`client1_run1.log.txt`, `client2_run1.log.txt`, `client*_restart.log.txt` and
`client*_map_revisions.txt`.

- Real Create scenario: 2 real Create stations + 1 real assembled Create train (2 carriages,
  conductor present) on a real 80-block `create:track` line; monitoring verified both stations
  (live Create edge point + station block) and operational track section.
- Damage a real track block with `/setblock` -> monitoring DAMAGED + MISSING_TRACK incident +
  maintenance AWAITING_MATERIALS (no warehouse) with no fabricated block; restore block -> scan
  OPERATIONAL and open scan incidents auto-resolved; cancel maintenance releases reservations.
- Security patrol: real spawned NPC assigned 3-anchor route; active patrol marker; loaded hostile
  `HOSTILE_PRESENCE` incident created once and later resolved by loaded patrol observation;
  command release persisted RELEASED and removed patrol marker.
- Two clients (`Dev`, `TesterTwo`) received identical map revisions from snapshot/delta protocol:
  17 markers7 railway5 -> 18/6 -> 19/7 -> 24/10 -> 25/9 -> 29/7 -> 30/6 -> 31/5 -> 32/4 after
  patrol release; server onlineClients=2, 0 encode failures.
- Server restart on same disposable world: schema 21 loaded 2 stations/1 train/4 infrastructure/
  2 maintenance/4 incidents/1 patrol; unloaded infrastructure became UNKNOWN (not damaged);
  maintenance/incidents/patrol persisted; both clients reconnected and received revision 38
  snapshot markers6 railway4 (`onlineClients=2`, encodeFailures=0).
- Note: scenario preparation initially hit a tree/leaf obstruction under the new physical-safety
  preflight; operator cleared the strip and re-ran; that aborted attempt left one retained legacy
  segment record, so the world showed 2 segment infrastructure records (both real and
  OPERATIONAL). Follow-up commit fccfc60 clears the scenario ground strip automatically.

### 8.3 Dedicated-server large railway workload

Evidence: `docs/evidence/generation_2_10/scale_soak_summary.txt`,
`scale_server_metrics.txt`, `scale_server.log.txt`.

Disposable world loaded a 98 KB schema-21 fixture: 4 settlements, 1000 NPCs, 64 stations,
64 operational segments, 512 incidents (256 open), 320 maintenance records (64 active), 64
active patrols; 176 infrastructure records (128 explicit + 48 auto junctions). ~4 min real run:
- `tick query`: average **0.2 ms**, P50 0.2 / P95 0.2 / P99 0.3 ms (sample 100, target 50 ms).
- scheduler: passes 5245, executed 4944, failed 0, cancelled 0, queue 25, longest wait 5 ticks,
  avg task 180.9 µs, worst task 14.9 ms; category general 1548 executed 0 failed.
- map: revision 1268, markers 164 (4 settlements + 160 capped railway), snapshots 45, deltas 45,
  encodeFailures 0, snapshot 30,426 bytes.
- infrastructure scans bounded: 4 assets per pass, 176 records -> 264 scanned, open incidents 256,
  damaged observed 0; unloaded assets UNKNOWN (not damaged); no forced chunk load.
- fixture saved world data 98 KB; heapUsedMB 882 (1000 NPC identities/schedules).

### 8.4 Independent QA findings and closure

`impl-qa` read-only review of the integrated tree found **P0 none**, five P1 release-blocking
findings and P2/P3 gaps; all P1 and actionable P2/P3 items were fixed with regression coverage:

- **P1-1 station construction rollback:** `buildStation` captures original full block states
  (`RailwayWorld.blockStateAt`) and rolls back station/port blocks on any failure after preflight
  (configure/name/registry/port attach/association failures); test covers configure, port-attach
  and full-state restore.
- **P1-2 station/port overwriting stone/dirt structures:** removed the natural-ground exemption;
  station/port placement requires replaceable/air or matching expected full state; existing block
  entities are always refused (no mutation of existing stations/postboxes); debug scenario clears
  the ground strip explicitly (fccfc60); rollback restores originals; tests assert dirt and a
  wrong-facing postbox are not replaced.
- **P1-3 wrong-shape existing track accepted:** `RailwayTrackBuilder` compares full expected track
  shape/state through `RailwayWorld.matchesState` (real server full-state parse comparison) and
  rejects wrong-orientation existing track as obstruction without cursor advance; test added.
- **P1-4 maintenance falsely completed while damaged/unloaded:** `validateCompletion` marks
  COMPLETED only when loaded inspection is OPERATIONAL; UNKNOWN -> VALIDATING (retry after load);
  missing infrastructure -> CANCELLED (terminal transition allowed without the missing reference),
  while DAMAGED/UNAVAILABLE stay BLOCKED; project PAUSED (unloaded/obstruction) now retries from IN_PROGRESS;
  repair target caps are aligned at 2048 in both infrastructure and maintenance services; a new
  explicit request supersedes a BLOCKED request (releasing stale reservations) before planning;
  GameTest damages a second block after project planning and asserts maintenance stays BLOCKED.
- **P1-5 armed NPC bypassed maintainer non-combat:** maintainer branch precedes armed-loadout
  return; existing issued gear is reclaimed to warehouses, otherwise conserved as a
  PENDING_DISCREPANCY record with weapon cleared; loaded entity armory/main hand cleared;
  `assignWorker` enforces the disarm immediately (reverting the profession on armory failure),
  and maintainer tick/reconcile paths clear any stale armed record/entity; test added for the real
  assignment path plus armory role recovery.
- **P2 fixes:** all destination ports must be loaded before cargo can infer loss; maintenance
  worker presence checks current repair target (not only anchor), settlement active/faction/
  resident/profession and production/construction/escort/patrol conflicts; patrol incident stores
  patrol reference, resolves on release, and guard profession is restored on release; stale
  infrastructure retirement cascades to open incidents/active maintenance/project cancellation,
  restores an off-duty maintainer profession and allows terminal maintenance updates after
  infrastructure removal; patrol release works when the former NPC/settlement is already missing;
  route coordinate bounds validated (including X/Z); station visit recorder prunes deleted
  associations/trimmed closed history and ignores unregistered live stations; scheduler tasks
  guard `active` on reschedule; docs/evidence aligned with final counts.
- **Accepted residual / deferred:** `RailwayTrackBuilder` natural terrain carving (stone/dirt/
  deepslate) remains based on block nature rather than player-provenance (existing mechanics
  contract; debug scenario strip is operator-only); load-time cross-reference validation for
  historical railway incident/maintenance references is intentionally lenient where historical
  targets may have been removed, while active write paths validate live references (terminal
  transitions and RELEASED patrols remain permitted after source/reference removal). These are
  documented limitations rather than unresolved release blockers.

### 8.5 Environment-limited / NOT VERIFIED

- Xaero rendering (mods absent; no-Xaero two-client map path verified).
- Real pre-2.10 protected production-world copy migration (representative fixtures verified only).
- Live organic creation event on tested terrain (deterministic need/criteria tests; bounded path).
- Process-kill mid-write crash injection (normal restart/retry/idempotency verified).
- Automated station rebuild/reassociation and material-backed curve/tunnel repair (deferred;
  station shows MANUAL_REQUIRED).
- Dedicated-server/two-client logs were captured at `e29a94f` (before final QA hardening commits);
  final QA fixes were verified by full JUnit 874/135, fresh isolated GameTests 76/76 and a final
  dedicated-server scenario smoke check (see `docs/evidence/generation_2_10/`), while the full
  two-client map run was not repeated on the final commit.
