# Generation 2.10 — Railway Security & Maintenance: Stage A Audit

**Status:** Stage A audit complete (historical baseline record; Stage B implementation status is
tracked in `docs/GENERATION_2_10_RAILWAY_SECURITY_MAINTENANCE.md`).

**Audited baseline:** branch `main`, HEAD `38824978576786d0ceedd72888dad9bceed2e786`
(Generation 2.9.7 COMPLETE), schema `20` (`NewFrontiersWorldData.CURRENT_SCHEMA_VERSION = 20`).
Verified locally on 2026-12-18: clean working tree; `gradlew test` **815/815 tests, 127 suites,
0 failures/errors/skipped**; isolated `runGameTestServer` **69/69 required GameTests**; runtime
catalogue 2,400 entries (1,333 minecraft / 699 create / 368 superbwarfare); `gradlew build
validateReleaseLicensing` dev/release 0 errors/0 warnings; JAR `newfrontiers-0.1.0.jar`
2,845,817 bytes / 942 entries, SHA-256 `00B72412376AD0B8C3CAF93E1EEE02479A6DC65769955D0C6C8315BB0C81B7CC`.
Pre-mission local bundle:
`E:\New Frontiers Backups\generation_2_10\20261218-015214-pre\newfrontiers-pre-2.10.bundle`
(`git bundle verify`: complete history, refs/heads/main at `3882497`).

This audit was produced from independent read-only inspections (Create 6.0.10 API research,
architecture/persistence/reliability, NPC/security, economic/material accounting and
maintenance/gameplay/building/map/commands), consolidated and cross-checked against source.

---

## 1. Existing architecture inventory

All New Frontiers railway domain state lives in the overworld `NewFrontiersWorldData` SavedData
(`core/persistence/NewFrontiersWorldData.java`). Create 6.0.10 railway state lives separately in
Create's own `create_tracks` `SavedData` and the live server-side `Create.RAILWAYS` manager.

### 1.1 Persisted railway stores (schema 20)

| Store | NBT tag | Record | Accessors |
|---|---|---|---|
| Stations | `railwayStations` | `RailwayStation` (`railway/RailwayStation.java:17-51`) | `NewFrontiersWorldData.java:3005-3051` |
| Trains | `railwayTrains` | `RailwayTrain` (schedule ownership + original/installed Create NBT) | `3053-3091` |
| Assignments | `railwayAssignments` | `RailwayAssignment` | `3140-3182` |
| Cargo manifests | `cargoManifests` | `CargoManifest` | `3093-3138` |
| Route decisions | `railwayRoutes` | `RailwayRouteDecision` | `3192-3233` |
| Segments | `railwaySegments` | `RailwaySegment` (path/lengths/status) | `3235-3279` |
| Funding reservations | `railwayFunding` | `RailwayFundingReservation` | `3291-3334` |
| Crews | `railwayCrews` | `RailwayCrew` | `3340-3378` |
| Construction projects | `railwayConstruction` | `RailwayConstructionProject` (cursor/pending) | `3384-3427` |
| Station surveys | `railwayStationSurveys` | `RailwayStationSurvey` | `3698-3736` |
| Station visits | `railwayStationVisits` | `RailwayStationVisitRecorder.Visit` (keyed by Create station UUID) | `3437-3457` |
| Tariff reservations | `railwayTariffs` | `RailwayTariffReservation` | `3459-3487` |

Migrations: v7→v8 stations/trains/assignments/manifests; v8→v9 routes/segments/funding/crews/
construction; v9→v10 surveys (`NewFrontiersWorldData.java:1580-1628`). Visits/tariffs are optional
additive tags with fail-closed wrong-type handling (`optionalList`). No railway store has a
retention cap (`trimRetentionStores` covers only trade/armory/money/purchases at `4691-4705`).

### 1.2 Services and scheduling

`RailwayService.start` (`railway/RailwayService.java:68-109`) constructs and schedules:

- `CreateRailwayAdapter` / `CreateRailwayAdapterImpl` (`railway/create/`, ~87 KB reflection boundary).
- `RailwayStationService` — register/validate/unregister station↔waypoint associations.
- `RailwayTrainService` — register/discover/validate/applyDestination/release; captures and guards
  original/installed Create schedule NBT.
- `RailwayRouteService` — route assessment, live station graph equality, port presence, trade
  permission, train availability at source.
- `RailwayCargoService` — real container extraction, real Create package creation/port insertion,
  package polling, destination verification.
- `RailwayDeliveryVerifier` — destination verification → logistics request/assignment updates.
- `RailwayDispatchService` — tariff reservation, mail transfer, schedule install, assignment/
  manifest state transitions, compensation, cancel, orphan train reconcile.
- `RailwayTariffService` — settlement currency reservation/settlement/release/reconcile with
  durable operation receipts (`tariff:<id>:payer|payee`).
- `RailwayFundingService`, `RailwayConstructionService`, `RailwayTrackBuilder`,
  `RailwayRoutePlanner`/`RailwayGeometryPlanner` — abstract ledger funding and progressive physical
  track/bridge/tunnel construction (`RailwayConstructionService.java:277-481`).
- `RailwayRollingStockService` — station/postbox placement and real Create train assembly.
- `RailwayStationSurveyService` — bounded station candidate surveys/build.
- `RailwayStationVisitService` / `RailwayStationVisitRecorder` — real Create arrival/departure
  observation (chunk-loaded gated, never infers absence).
- Scheduler tasks (`RailwayService.java:124-131`): `railway:poll` every 40 ticks (priority 14,
  ≤4 active assignments per pass + orphan train reconcile + tariff reconcile), `railway:visits`
  every 10 ticks (14), `railway:construction` every 60 ticks (≤1 construction step/validation, 15).

### 1.3 Commands, map and diagnostics

- `/newfrontiers railway ...` (`core/commands/NewFrontiersCommands.java:2256-2514`, handlers
  `7234-8573`, permission level 2): train/station/route/construction/crew/rollingstock/scenario/
  dispatch/cargo/visits/gate/tariff/reconcile.
- Diagnostics: only `operations settlement` counts `railStations` and `pendingRailCargo` plus a
  blocker line for manifest `RECOVERY_REQUIRED` (`CivilizationOperationsService.java:484-509`).
- Map: `MapSnapshotBuilder.build` emits settlement + production markers only
  (`cartography/MapSnapshotBuilder.java:28-94`); `MapMarker` has `NEUTRAL/SETTLEMENT/PRODUCTION`
  (`MapMarker.java:26-28`); `MapCodec.VERSION = 1`; no railway revision bumps.

### 1.4 Data-flow diagram

```
              Create 6.0.10 (server thread, reflection adapter boundary)
  ┌─────────────────────────────────────────────────────────────────────────────┐
  │ Create.RAILWAYS: TrackGraph/TrackNode/TrackEdge, GlobalStation/Ports,       │
  │ Train (Navigation, ScheduleRuntime, Carriages, status flags), Signals       │
  └───────────────▲───────────────────────────────────────────────┬─────────────┘
                  │ explicit mutations only                        │ read-only snapshots
                  │ (schedule install/restore, station build,      │ (stations/trains/graphs/
                  │  mail transfer, package insert, glue/assemble) │  packages/ports/approach)
  ┌───────────────┴───────────────────────────────────────────────▼─────────────┐
  │ CreateRailwayAdapter / CreateRailwayAdapterImpl (narrow NF boundary)        │
  └───────────────▲───────────────────────────────────────────────┬─────────────┘
                  │                                               │
  ┌───────────────┴───────────────────────────────────────────────▼─────────────┐
  │ Railway domain services (server only)                                       │
  │  RouteService → DispatchService → TrainService (schedule ownership)         │
  │      │              │  │ → CargoService (physical packages) → DeliveryVerifier│
  │      │              │  └ → TariffService (receipts)                        │
  │      │              └ → Assignment/Manifest/Train state                    │
  │  ConstructionService → FundingService/StockLedger, TrackBuilder (blocks)    │
  │  StationService, StationSurveyService, RollingStockService, VisitService   │
  │  [Gen 2.10] InfrastructureService → Monitoring/Incidents/Maintenance       │
  │  [Gen 2.10] SecurityService → PatrolGoal → existing NpcEntity/Armory       │
  └───────────────┬───────────────────────────────────────────────┬─────────────┘
                  │ persisted domain records                      │ map projection
  ┌───────────────▼───────────────────────────────────────────────▼─────────────┐
  │ NewFrontiersWorldData (overworld SavedData, schema 20 → 21 additive)        │
  │ stations/trains/assignments/manifests/segments/visits/tariffs/...           │
  │ [2.10] infrastructures/incidents/maintenances/patrols + retention + cleanup │
  └───────────────┬───────────────────────────────────────────────┬─────────────┘
                  │                                               │
        Settlement lifecycle/economy/treasury       MapSnapshotBuilder → MapCodec → MapNetwork
        Logistics requests/waypoints/warehouses                   → ClientMapCache/Xaero optional
```

Boundary note: `RailwayRollingStockService.buildTrain` directly reflects
`com.simibubi.create.Create` to set the train display name
(`RailwayRollingStockService.java:181-193`), the only Create reference outside the adapter package.

---

## 2. Create 6.0.10 API compatibility findings

Verified against upstream tag `mc1.21.1-6.0.10` commit
`ac0c444d9828da3453ae8cc65338e8de063286fb` (matches installed runtime log
`docs/evidence/generation_2_9_7/scale_soak_server.log.txt:82-83,738`) and local research notes
`docs/CREATE_INTEGRATION_RESEARCH.md`, `docs/research/PHASE8_CREATE_RAILWAY_API.md`. Local jar
`run/mods/create-1.21.1-6.0.10.jar`; project does not compile against Create (reflection only).

| Capability | Create 6.0.10 reality | Supported API? | Used / runtime-exercised |
|---|---|---|---|
| Manager | `Create.RAILWAYS` (`GlobalRailwayManager`), server-side; trains tick only from overworld `ServerLevel` tick; `trains`, `trackNetworks`, `signalEdgeGroups` public maps | Internal implementation class; no official railway API | Yes (`CreateRailwayAdapterImpl`) + GameTests |
| Train identity/lifecycle | `Train.id` UUID persisted in `create_tracks`; plain Java object; `invalid`/`derailed`/`graph`/`status`; removed on disassembly/crash invalid path | Internal | Read snapshots yes; health flags not exposed yet |
| Train status/health | `derailed`, `graph==null` after crash/detach, `status.track/navigation/conductor`, `Carriage.blocked`, `carriageWaitingForChunks`; no HP/damage model | Internal fields | Not exposed; 2.10 read-only snapshot extension |
| Schedule | `Schedule`/`ScheduleEntry`/`DestinationInstruction`; `ScheduleRuntime` with state/currentEntry/paused/completed; `Navigation.findPathTo/startNavigation/cancelNavigation`; navigation gate `TrackEdge.canTravelTo` dot > 7/8; destination gate `GlobalStation.canApproachFrom` (primary side, !assembling) | Internal | Yes: schedule NBT install/restore, start navigation, live approach/distance |
| Station | `GlobalStation` graph edge point persists across chunk unload; `blockEntityDimension/Pos`, `name`, `assembling`, `connectedPorts`; physical `StationBlockEntity`; destroying/replacing station block creates new edge point UUID; runtime retargeting fragile/unsupported | Internal | Yes: discovery, register/validate, configure/name/attach port, build |
| Ports/cargo | `GlobalStation.connectedPorts`, `GlobalPackagePort.offlineBuffer` (18 slots), `PostboxBlockEntity` inventory; `GlobalStation.runMailTransfer()` is `void`; package transfer observes address/order | Internal | Yes: ports/packages/insert/mail transfer/delivery verification |
| Track graph | `TrackBlock` (`shape` values `xo`/`zo`/curves, `turn`/waterlogged), `TrackBlockEntity.connections` (Bezier), `TrackGraph` nodes/directed `TrackEdge`; removal triggers `TrackPropagator` split/remove and `Train.detachFromTracks`; missing track causes migration/derail | Internal | Yes: trackGraphAt/nodes/report, curve connection checks, autonomous construction validation |
| Junctions/curves | Junction = track block with multiple Bezier connections; curves are not contiguous `create:track` blocks (`fake_track` rasterization along Bezier); in-place wrong-shape replacement may skip `onRemove`/`onPlace` propagation | Internal | Curve construction GameTests exist; wrong-shape repair needs break/replace + verification |
| Signals | `SignalBoundary.cachedStates`, `SignalEdgeGroup.trains/reserved`, `SignalBlockEntity.getState`; occupancy updated each overworld tick; block entity stale while unloaded | Internal | Not exposed; 2.10 read-only snapshot optional/deferred for control |
| Collision/derail events | No NeoForge train/station/collision/derail events; only `TrackGraphMergeEvent` (graph merge) and ComputerCraft peripheral events when CC attached | Only graph merge is public API event | Not subscribed; detect via snapshots/flags |
| Block/state observation | `ServerRailwayWorld.blockIdAt` strips blockstate properties (`ServerRailwayWorld.java:113-122`); `RailwayWorld` has no state query | NF boundary | 2.10 adds loaded-only authored-state query |
| Unloaded chunks | Trains tick logically through unloaded chunks; carriage entities/station BE/ports absent when unloaded; graph/offline buffers persist | — | Existing code defers arrivals/visits when unloaded; 2.10 must treat unloaded as UNKNOWN |

**Reflection failure posture:** `CreateRailwayAdapterImpl` caches public fields/methods and private
field access; wrappers mostly swallow `Throwable` returning null/false (`1821-1874`); `available()`
checks manager presence only, not symbol completeness; `runMailTransfer` treats null invocation
result as success (`675-683`); `rawStation`/`stations` perform full graph scans (`1661-1694`);
`canApproachStation`/`routeDistanceBlocks` traverse graph without node cap. Adapter diagnostics
should expose missing symbols and snapshot health flags in 2.10 (read-only).

---

## 3. Existing gameplay capabilities

| Area | Current state | Evidence |
|---|---|---|
| Real Create stations/trains/track/cargo | Implemented and runtime-tested (GameTests assemble real trains, construct real track/stations, deliver real packages) | `Railway*GameTests.java` |
| Schedule ownership | Implemented: captures original schedule, detects external edits, restores safely | `RailwayTrainService.java:58-185` |
| Tariff accounting | Implemented with receipts/reservation-aware treasury; edge gaps below | `RailwayTariffService.java` |
| Station/waypoint ownership | Partially implemented: station stores settlementId; registration does not require waypoint settlement ownership; segments have no owner field | `RailwayStationService.java:33-58`, `RailwaySegment.java` |
| Railway infrastructure ownership/protection | Missing: `ProtectionService.refreshClaims` does not index railway stations/segments/infrastructure (`ProtectionService.java:167-233`) | Confirmed |
| Infrastructure monitoring/condition | Missing: station only VALID/INVALID via manual validate; no scheduled station/track scan, no DMG/UNAVAILABLE/UNKNOWN state | Confirmed |
| Security patrols/guards for railway | Missing: generic `NpcRole.GUARD` + armory combat + trade-caravan escorts only; no railway duty/patrol route/assignment | Confirmed |
| Incidents | Missing for railway; trade-caravan incident model exists as prior art | Confirmed |
| Maintenance/repair | Missing for railway; production-site material-backed diagnose/planRepair/repairSite exists (`ProductionSiteService.java:1451-1570`, `ProductionStructureValidator.java`, `ProjectExecutor.java`) | Confirmed |
| Dispatch restrictions for unsafe infrastructure | Missing; no infrastructure state integrated with dispatch | Confirmed |
| Railway maintenance/security facilities | Existing buildings provide functional spaces (`garrison_barracks`, `artisan_workshop`, `outpost_*`, `observation_tower_*`); no dedicated railway facility assets | Confirmed; Stage B adds a small dedicated cultural set |
| Map railway markers | Missing; only settlements/production | Confirmed |
| Commands/diagnostics | Rich phase-8 debug/scenario surface; no health/incident/patrol/maintenance diagnostics | `NewFrontiersCommands.java:2256-2514` |
| Player-directed construction | Railway construction plan/approve/fund/start commands exist; no material-backed track maintenance | Confirmed |

---

## 4. Missing gameplay functionality and decisions

Essential for Generation 2.10 (implemented in Stage B):

1. Loaded-chunk-only infrastructure monitoring state machine (`UNKNOWN`, `OPERATIONAL`,
   `DAMAGED`, `UNAVAILABLE`) with persisted conditions, fair bounded scanning, ownership.
2. Structured railway incidents with stable IDs, dedupe, lifecycle, operator diagnostics,
   bounded retention (never trim open).
3. Material-backed railway maintenance lifecycle using real warehouse items/reservations,
   `ConstructionProject`/`ProjectExecutor` repair mode, verification against actual world state,
   cancellation/release, restart recovery.
4. Railway security patrols using existing `NpcEntity` real pathfinding, existing armory/guard
   combat, faction hostility validation, durable assignments, lifecycle cleanup.
5. Dispatch gating for damaged/unavailable/incident infrastructure with immediate release of
   reservations on refused dispatch; unloaded/unknown not treated as destroyed.
6. Map markers for railway infrastructure/facilities/incidents/repairs/patrol areas using the
   existing snapshot/delta protocol (wire-compatible fields).
7. Commands and bounded diagnostics for infrastructure, incidents, patrols, maintenance.
8. Small cohesive dedicated facility set: two buildings × three culture variants
   (`railway_maintenance_depot_*`, `railway_security_post_*`) with real material accounting,
   worksite jobs, orientation, and cultural styling.

Explicitly deferred / technically constrained (documented honestly):

- Automated station block rebuild/re-association: replacing `create:track_station` creates a new
  Create edge-point UUID and runtime retargeting relies on private fields; station damage is
  reported and maintenance records `MANUAL_REQUIRED`; operator repairs/rebuilds and validates.
- Automated curve/Bezier endpoint repair with real materials: reusable material-backed curve
  placement without creative fake player is not proven; curve damage is detected via graph/node
  checks; maintenance targets straight track positions/decks/facilities; curve repair documented
  deferred/manual.
- Bridge/tunnel full structural blueprint reconstruction: monitor track at path positions; bridge
  deck repair only where deterministic expected blocks are derived; tunnel carving is not automatic
  maintenance (risk to terrain/player structure).
- Train HP/attack/damage model does not exist in Create; security protects loaded infrastructure and
  patrols, not train entities; train disappearance/derail detected from actual Create flags.
- Theft/unauthorized-access incidents and sabotage attribution: no reliable Create/entity
  interaction attribution; damage/missing blocks are observed as physical damage/missing incident
  types; no abstract loss minting/debiting.
- Automated signal/turnout control: no supported Create API; signals are read-only observation only.
- Xaero rendering of new railway markers is NOT VERIFIED in this environment (Xaero absent), though
  adapter/key handling is updated to be category-compatible; no-Xaero map path is verified.

---

## 5. Confirmed defects and reproducible scenarios

The following defects were confirmed against source and are in scope for Generation 2.10 hardening.

### F1 — Railway scheduler starvation (P0)
`RailwayService.schedule()` schedules poll(+40), visits(+10), construction(+60). `poll()` calls
`schedule()` in `finally` (`RailwayService.java:216-217`), which replaces the pending
`railway:construction` task (+60 becomes +40 from now) and visits task. Every 40-tick poll pushes
construction due further; under normal cadence `railway:construction` never executes.
**Reproduce:** tick a `SimulationScheduler` with RailwayService for 200+ ticks; construction
advance/validate never run. **Fix:** each recurring task reschedules only its own key; test cadence.

### F2 — Tariff settlement receipt rollback can mint (P0)
`RailwayTariffService.settle` writes economies/reservation then receipts payer→payee
(`177-184`); catch rolls back economies/reservation (`186-190`) but not recorded receipts. If payee
receipt write throws, retry sees payer receipt applied (skips debit) while payee applied (credits).
**Reproduce:** fault-inject payee `recordReceipt` throw; retry settle; currency supply grows.

### F3 — Partial delivery settles terminally; cancel/terminal paths release too much (P0/P1)
`reconcileReservation` settles `PARTIALLY_DELIVERED` (`286-288`), making reservation terminal so
later full delivery never charges remaining tariff. `RailwayDispatchService.cancel` for
`PARTIALLY_DELIVERED` transitions to FAILED then releases the entire tariff (`342-349`) despite
physically delivered items. Manifest/request remain non-terminal after cancel (no automatic polling
once assignment terminal). **Reproduce:** partial package at destination → reconcile/cancel →
complete package / inspect request/manifest/tariff.

### F4 — Recovery/verifier state hazards (P0/P1)
- `reconcileReservation` releases tariff for `RECOVERY_REQUIRED` (`289-290`) while train may
  reappear and arrive.
- `RailwayDispatchService.poll` transitions `RECOVERY_REQUIRED` again on each missing train
  (`canTransitionTo` returns true for same status), rewriting data forever; missing train frees
  tariff but assignment non-terminal.
- When train reappears at destination from `RECOVERY_REQUIRED`, verifier calls
  `logistics.recordPhysicalDelivery` before illegal assignment transition (`RECOVERY_REQUIRED ->
  DELIVERED` not allowed), stranding request terminal while assignment non-terminal; subsequent
  polls throw "already DELIVERED".
- `poll` ignores manifest `RECOVERY_REQUIRED` result, leaving assignment/train/reservation stuck.
- `RailwayDeliveryVerifier.verify` non-idempotent across request+assignment writes; partial and
  full paths can throw before assignment update.
**Fix:** legal recovery transition or explicit terminalization, no tariff release before terminal,
idempotent verifier ordering, manifest recovery propagation, cancel settles delivered quantity and
terminalizes manifest/request coherently, release failure remains retryable.

### F5 — Cargo staging/polling integrity (P1)
- `stage` allows multiple non-terminal manifests per request (double physical extraction) and has
  no rollback after package insertion if manifest persistence fails; no positive quantity guard in
  service; 31-bit orderId collision unchecked; no manifest/request quantity consistency.
- `poll` throws manifest invariant when package observed at destination with `loadedQuantity` 0
  (`delivered > loaded` CargoManifest invariant); only inspects `ports.getFirst()`; unloaded source
  port can read empty offline buffer and transition to RECOVERY_REQUIRED.
**Fix:** reject duplicate staging/quantities, collision-free order id, manifest-first/rollback,
all-port observation, defer unloaded ports, normalize loaded>=delivered observation.

### F6 — Physical overwrite / free railway build risk (P1)
- `RailwayTrackBuilder.placeStraight`: accepts any `create:track` as `ALREADY_PRESENT` without
  shape check; does not reject non-replaceable block at rail cell before eventual `setBlock`.
- `RailwayRollingStockService.buildStation/buildTrain`: places blocks via `ServerRailwayWorld.place`
  (`setBlock UPDATE_ALL` unconditional) without preflight replaceable/block-entity checks or
  rollback; free materials vs abstract funding; station port set-address after attach may leave
  GlobalPackagePort address stale.
- `RailwayConstructionService.plan` leaves orphan segment on geometry error; `reconcile` lacks
  terminal/paused status guard; `lastProcessedTick` never updated so multi-project construction
  starves; `fund` reserve write failure leaks reservation; crew assign/release invariants holes;
  blocked Create validation not auto-retried.
**Fix:** obstruction guards/preflight/rollback for placements, rollback funding/segment cleanup,
status/cursor invariants; document abstract-ledger construction policy; maintenance uses real
physical warehouse materials.

### F7 — Ownership/protection/conflict gaps (P1)
- `ProtectionService` claims omit stations/segments/facilities.
- `RailwayStationService.register` does not require waypoint settlement ownership; segments have no
  owner field; `unregister` blocks on any historical terminal reference.
- `RailwayRouteService.tradeAllowed` ignores active diplomatic hostility (`FactionDiplomacy`),
  destroyed/quarantined settlements; dispatch gating has no infrastructure condition.

### F8 — Persistence/cleanup/bounds (P1/P2)
- Settlement deletion removes station visits by association id while visits store Create station
  id (orphans persist forever); no cleanup for future railway stores; railway stores uncapped;
  station visits unbounded O(N) rewrite; tariff load validation missing refs/formula/uniqueness;
  several status parsers fail open; route planner allocates unbounded path before max length;
  `sameTag` uses NBT `toString`; visit deletion/no cap.
**Fix:** schema 21 additive stores with caps/validation/cleanup/visits key+cap/retention.

### F9 — NPC lifecycle conflicts relevant to security (P1)
- Production recruitment overwrites arbitrary resident professions (including guards);
  infrastructure recruitment ignores production workers; armory auto-arms all NPCs incl civilians;
  bed reservation leak on production conversion; spawn/reconcile remote patrol identity hazard
  (home-chunk loaded clears link while remote entity unloaded → duplicate spawn risk); guard mob
  detection radius 8 vs role 12; no railway duty release on death/removal unless hooked.
**Fix for 2.10:** railway duty assignment service enforces one active duty, excludes/refuses
conflicting production/worker assignments, releases on death/reassignment/settlement capture/
deletion via hooks/reconcile, uses explicit professions (`newfrontiers:railway_guard` →
`NpcRole.GUARD`, `newfrontiers:railway_maintainer` → civilian non-combat policy/worksite), and
does not rely on home-chunk stale-link clearing for active patrols (goal only active when entity
loaded; service spawn/reconcile guarded). Production/infrastructure conflict hardening included in
bounded scope (exclude active railway duty NPCs from recruitment; fix release statuses).

---

## 6. Persistence and transaction risks

- **Two-store boundary:** `newfrontiers_world` and Create `create_tracks` are separate SavedData;
  no cross-store transaction. Existing compensating paths are in-memory; process-kill windows are
  not crash-journaled (documented Gen 2.9 limitation). 2.10 must persist only durable domain state
  and re-resolve Create runtime objects after load.
- **Schema 21 additive migration required** for new stores; pure NBT migration map entry at 20,
  backup-before-write preserved by existing migration path; strict parsers + quarantine; no
  silent deletion of historical records; retention must preserve open incidents and active
  maintenance/patrols.
- **Reservations coupling:** `MaterialSupply.activeReservations` and
  `WarehouseReservations.snapshot` read only `data.projects()`. Railway maintenance therefore
  persists repair work as ordinary `ConstructionProject` records (multi-source) with a linked
  `RailwayMaintenanceRecord`, so warehouse reservation protection is inherited automatically. Fix
  dimension-less keying in `MaterialSupply.activeReservations` in shared hardening.
- **ProjectExecutor repair extension:** `ProjectExecutor` currently requires a
  `BuildingDefinition` and detects production repair by database inference. Extend it minimally to
  recognize linked railway maintenance projects (`data.railwayMaintenanceByProject(id)`): bypass
  building definition/culture/stage/cap/water/completion-building logic, use authored-state
  comparison, and refuse overwriting unrelated foreign non-replaceable blocks (only allow air/
  replaceable or same-block wrong-state replacement). Per-block extraction/placement/persist order
  remains; restart after partial progress is idempotent (already matching blocks skipped without
  re-consuming); process-kill between extract and progress persists remains a documented residual
  window (same as production repair), to be tested as far as feasible.
- **Idempotent completion/resolution:** incident open dedupe by `(infrastructureId, type,
  referenceId)`; maintenance dedupe by active request per infrastructure; resolution status guard;
  dispatch/cargo/tariff receipts; map revision bump on map-visible fields only.

---

## 7. NPC integration assessment

Existing NPC architecture can support railway security and maintenance without a new entity
framework:

- Physical `NpcEntity` (`PathfinderMob`) with real `PathNavigation`; daily routine goal priority 6
  below combat/melee; real door pathing flags (`canOpenDoors/canPassDoors`), no teleport.
- Canonical `BedReservationRecord` bed reservations and `DailyScheduleRecord` worksite/bed/shift
  phases; combat override/wake behavior.
- Armory (`NpcRole` derived from profession string or loadout role; SW weapons/ammo hydration;
  `NpcFactionTargetGoal` + `FactionCombatRuntime` target validation + `FactionCombatService`).
- Profession is `NpcRecord.professionId` plus daily-life worksite and production `workerNpcIds`;
  trade-caravan temporary escorts show a bounded duty precedent.
- Existing buildings `garrison_barracks` (MILITARY) and `artisan_workshop` (WORKSHOP) are compatible
  with GUARD and CIVILIAN daily-life role compatibility; new railway facilities will use MILITARY
  (security post) and WORKSHOP (maintenance depot) categories with 2 workplace jobs, no beds (staff
  house in settlement housing).

Minimum additions:
- Professions `newfrontiers:railway_guard` (explicit `NpcRole.GUARD` mapping) and
  `newfrontiers:railway_maintainer` (explicit non-combat maintainer handling; does not receive
  military role or unrestricted guard combat behavior).
- Durable `RailwayPatrolRecord` (route ≤32 anchors, cursor, status) plus
  `RailwayMaintenanceRecord.workerNpcId` for maintenance worker duty.
- `RailwayPatrolGoal` on `NpcEntity` (priority 5, below combat/escort, above daily routine) using
  real `PathNavigation` toward current route anchor; arrival radius advances route index via
  service; path failures bounded backoff; unloaded target/start defers without force-load/teleport;
  yields while `DailyLifeService.isEmergency`/combat active. For maintenance workers, the goal
  moves them to the maintenance anchor; maintenance advancement requires the assigned worker alive,
  loaded and within bounded distance of the loaded target (or operator command).
- `RailwaySecurityService` scheduled bounded pass: validates active patrols (living resident,
  settlement active/ownership/profession, dimension, route anchors valid), releases on death/
  reassignment/capture/removal/invalid settlement, detects loaded hostile entities near patrol
  guards/infrastructure using existing `FactionCombatRuntime.isValidCombatTarget` (never unloaded/
  omniscient), creates/dedupes/resolves `HOSTILE_PRESENCE` incidents, never fabricates kills/theft.
- Production/infrastructure recruitment excludes NPCs with active railway duty; `NpcService`
  death/removal hooks release railway assignments; `NewFrontiersWorldData` deletion cleanup removes
  patrols/assignments for deleted settlements. Existing guard target/armory behavior is used
  unchanged except explicit role/profession handling and non-combat maintainer exclusion.

---

## 8. Performance and scalability concerns

- Adapter `stations()/train()`/`rawStation`/`trackGraphAt`/approach/distance scan global graphs and
  all nodes; `RailwayStationSurveyService` evaluates up to 128 candidates.
- `RailwayStationVisitService` polls every 10 ticks, copies all visits twice, persists full list on
  change; visits unbounded.
- `RailwayService.poll` handles ≤4 assignments/40 ticks; orphan reconcile scans all trains/
  assignments; tariff reconcile 64/pass with in-memory cursor; `railway:construction` one step/60
  ticks (and currently starved).
- Daily life worksite/bed scans O(NPC×schedules/buildings) bounded per pass; adding many facility
  buildings increases bed scans; production scale test measured p50 5.194 ms / p95 48.001 ms /
  p99 125.066 ms / heap delta 31 MB at 64 sites/1000 NPC (one run).
- Map: `CartographyService` rebuilds full snapshot+delta on revision change; protocol caps 1024
  markers / 1 MiB / 256-byte strings; railway markers must be bounded/prioritized and avoid
  revision churn from non-map-visible updates (e.g., patrol progress, messages).
- 2.10 design bounds: monitoring pass ≤4 infrastructure assets/80 ticks with persisted fair cursor
  and per-asset path cap (existing ≤1024); patrol security pass ≤8 assignments/40 ticks; maintenance
  advance ≤1 project × bounded blocks/60 ticks; incidents/maintenances/patrols/infrastructures/
  visits capped with retention; map railway markers capped/prioritized; no per-tick full scans;
  no forced chunks. Large-network/1000-NPC measurements required and reported; no invented claims.

---

## 9. Recommended Generation 2.10 architecture

### 9.1 Persistence (schema 21, additive)

New records in `com.newfrontiers.railway` persisted by `NewFrontiersWorldData`:

- `RailwayInfrastructureRecord`: id, kind (`TRACK_SECTION`, `BRIDGE`, `JUNCTION`, `STATION`,
  `DEPOT`, `SECURITY_POST`), settlementId, factionId, dimension, anchor, sourceId (segment/station/
  building/waypoint association), status (`UNKNOWN`, `OPERATIONAL`, `DAMAGED`, `UNAVAILABLE`),
  lastCheckedTick, lastChangedTick, createdTick, updatedTick, message.
- `RailwayIncidentRecord`: id, type (`TRACK_DAMAGE`, `MISSING_TRACK`, `STATION_UNAVAILABLE`,
  `INFRASTRUCTURE_DAMAGE`, `HOSTILE_PRESENCE`, `TRAIN_DISRUPTION`, `MAINTENANCE_FAILURE`,
  `BLOCKED_SECTION`), severity (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`), source (`INFRASTRUCTURE_SCAN`,
  `PATROL_OBSERVATION`, `TRAIN_OBSERVATION`, `MAINTENANCE`, `OPERATOR`), status (`OPEN`, `RESOLVED`),
  infrastructureId, referenceId, settlementId, factionId, dimension, position, detectedTick,
  resolvedTick, createdTick, updatedTick, message, resolution.
- `RailwayMaintenanceRecord`: id, infrastructureId, incidentId, settlementId, dimension, anchor,
  status (`OPEN`, `AWAITING_MATERIALS`, `IN_PROGRESS`, `BLOCKED`, `VALIDATING`, `COMPLETED`,
  `CANCELLED`, `MANUAL_REQUIRED`; terminal = COMPLETED/CANCELLED/MANUAL_REQUIRED), projectId,
  workerNpcId, priority, createdTick, updatedTick, completedTick, message.
- `RailwayPatrolRecord`: id, npcId, settlementId, factionId, dimension, route (1..32 BlockPos),
  routeIndex, status (`ACTIVE`, `RELEASED`), createdTick, updatedTick, lastProgressTick, message.

WorldData: `railwayInfrastructureCursor` persisted int; strict readers/quarantine; caps/retention
(infrastructures ≤2048; incidents ≤1024 trim oldest RESOLVED only; maintenances ≤512 trim oldest
terminal; patrols ≤512 trim oldest RELEASED; station visits ≤4096 trim oldest DEPARTED, keep open);
settlement deletion cleanup removes owned infrastructures/incidents/maintenances/patrols and visits
by association AND Create station UUID; map revision bumps only on map-visible changes; add/update/
remove validation (foreign settlement/npc refs where applicable, route bounds, tick/message bounds).

### 9.2 Services

- `RailwayInfrastructureService`: sync/derive records from operational segments, stations, junctions
  (multi-segment waypoint), completed `railway_maintenance_depot_*`/`railway_security_post_*`
  buildings, and designated bridges; loaded-only scan (`ServerRailwayWorld`/adapter state) with
  expected states:
  - TRACK_SECTION/BRIDGE/JUNCTION: `create:track` (authored shape `xo`/`zo` from path axis) at
    segment path positions; bridge deck `minecraft:stone_bricks` below rail where bridge kind;
  - STATION: `create:track_station` at station position and live Create station snapshot exists
    matching id/dimension/position (loaded only);
  - DEPOT/SECURITY_POST: completed building blueprint mismatch check (rotated authored states).
  Scan marks `UNKNOWN` when any required chunk unloaded and no loaded mismatch; `DAMAGED` on
  confirmed loaded mismatch; `UNAVAILABLE` when station association invalid/station gone; creates/
  dedupes incidents (`MISSING_TRACK` if missing/air, `TRACK_DAMAGE`/`INFRASTRUCTURE_DAMAGE` wrong
  block, `STATION_UNAVAILABLE`); auto-resolves incident only when scan confirms OPERATIONAL or
  operator resolves after re-scan validation. Monitoring auto-creates maintenance requests for
  owned assets (station → MANUAL_REQUIRED; track/bridge/junction/facility → material-backed).
- `RailwayMaintenanceService`: request/dedupe/plan repair into `ConstructionProject` (buildingId
  `newfrontiers:railway_repair`, multi-source reservations from owner central warehouse via
  `MaterialSupply.initialReservation`, required materials from actual expected block states via
  `StructureBlueprint.itemIdFor`/`ProductionStructureValidator.materialRequirements`), advance via
  `ProjectExecutor` railway-repair mode, verify completion against actual world state, restore
  infrastructure status/incidents only after validation, cancel releases reservations via project
  cancellation and keeps placed blocks (no refund), reconcile/worker advance bounded, manual station
  disposition recorded. `MANUAL_REQUIRED` never fabricates blocks.
- `RailwaySecurityService`: patrol assign/release/status/reconcile, profession/role updates,
  NPC goal integration, loaded-only hostile observation via actual entities and existing faction
  target validation, incident dedupe/resolution, death/capture/removal cleanup.
- `RailwayDispatchGate` integration in `RailwayDispatchService`: refuse dispatch before tariff/
  schedule when source/destination station or matching persisted operational route segments have
  DAMAGED/UNAVAILABLE state or open incident or active maintenance; UNKNOWN does not block;
  revalidate immediately before mail transfer/schedule install; failures release reservations and
  never modify Create schedules. Active diplomatic hostility and inactive/quarantined settlements
  are also denied by route assessment.
- Map: `MapMarker.CATEGORY_RAILWAY` encoded through existing 14 fields; markers for stations,
  facilities/damaged infrastructure, open incidents, active maintenance/repairs, active patrol
  areas; deterministic UUIDs; tooltip support; bounded marker priority; no hidden hostile details
  (type/severity/status only); client/Xaero category handling; two-client verification.
- Commands (permission level 2, bounded output): `railway infrastructure list/inspect/scan`,
  `railway incident list/inspect/resolve`, `railway maintenance list/inspect/request/assign/step/
  repair/cancel`, `railway patrol list/assign/release` (exact names finalized in implementation).
- Facilities: `railway_maintenance_depot_{nwu,european,eastern}` (WORKSHOP, purpose
  `railway_maintenance`, 2 jobs, 0 residential) and `railway_security_post_{nwu,european,eastern}`
  (MILITARY, purpose `railway_security`, 2 jobs, 0 residential), each cultural sets matching
  Lava Lake variants, authored original materials/door/functional offsets, material-derived costs,
  no production/fuel additions.

### 9.3 Reliability fixes included

F1–F9 fixes listed in §5: scheduler key isolation; tariff rollback/partial/recovery/cancel;
verifier idempotency; cargo duplicate/rollback/all-port/unloaded; dispatch manifest coupling;
train release retryable; station ownership/duplicate/unregister terminal policy; trade conflict
denial; protection claims for railway assets; construction funding/crew/plan/reconcile/cursor fixes;
track/building placement obstruction guards/preflight/rollback; MaterialSupply dimension-aware
active reservation keys; visit cleanup/cap; strict new-record parsing; planner allocation bound.

---

## 10. Prioritized implementation backlog

| Priority | Item | Owner (worktree) |
|---|---|---|
| P0 | Schema 21 records/stores/migration/caps/cleanup/visits fix/tests | impl-persistence (`g2-10-persistence`) |
| P0 | Scheduler starvation fix + cadence test | orchestrator (`RailwayService`) |
| P0 | Tariff/dispatch/cargo/verifier/train release/funding/crew/physical safety/protection conflict fixes and tests | impl-economy (`g2-10-economy`) |
| P0 | Adapter read-only health/state/site probes + `RailwayWorld` authored state query | orchestrator |
| P1 | Infrastructure monitoring + incident lifecycle + dispatch gate | orchestrator |
| P1 | Material-backed railway maintenance + ProjectExecutor repair mode | orchestrator |
| P1 | Security patrols/assignments/NPC goal/professions/protection claims | impl-npc-combat (`g2-10-npc`) |
| P1 | Map markers/client/logging + map tests | impl-scheduler-net (`g2-10-net`) |
| P1 | Dedicated railway facility building assets + tests | orchestrator |
| P1 | Commands/diagnostics + docs | orchestrator |
| P1 | Runtime GameTests (real Create track/station/train, real NPC patrol, material repair) | orchestrator + agents |
| P1 | Dedicated-server + two-client + scale/soak evidence | orchestrator |
| P2 | Adapter cache/scan optimizations, extra retention/parser hardening, station direction fix | bounded in above workstreams where safe; remainder documented |

---

## 11. Test and runtime acceptance plan

- Unit: schema 20→21 migration/fixtures/quarantine/caps/deletion cleanup; scheduler cadence;
  tariff receipt failure/partial/cancel/recovery; cargo duplicate/stage rollback/order/destination
  first/multi-port/unloaded defer; verifier idempotency; station ownership/conflict/active policy;
  protection claims; monitoring state machine/loaded defer/dedupe/resolution; maintenance planning/
  materials/shortage/cancel/restart/idempotent verify/manual station; patrol assign/conflict/
  lifecycle/hostile observation dedupe; map markers/codec/delta/revision; facilities asset
  validation; scale/workload bounds.
- Isolated `runGameTestServer` (disposable worktree): real Create track + station + train tests:
  infrastructure scan OK/damaged/missing/wrong-state; material-backed repair consumes real
  warehouse item and restores Create track graph/station; dispatch gate blocks damaged/incident
  before schedule and restores after repair/resolve; cancel/partial/recovery real or fake adapter
  paths; real NPC patrol movement over terrain (no teleport), hostile detection incident, death
  release; facility worksite integration; map marker production/railway unit/GameTest.
- Dedicated server disposable world: restart/persistence of schema21 stores/patrols/repair partial;
  real Create station/track/train scenario with monitoring/damage/repair/dispatch/delivery;
  two real clients map revision snapshot/delta add/remove/restart; large-network performance
  (many infrastructure/incidents/patrols/maintenances, 1000 NPCs if feasible) measured with
  `/tick query`/simulation metrics; evidence saved under `docs/evidence/generation_2_10/`.
- Independent QA (`impl-qa`) read-only review of final integrated tree; P0/P1 resolved.
- Licensing/build/JAR final verification; local bundle backup + SHA-256; protected worlds untouched
  confirmation.

---

## 12. Explicitly deferred functionality

- Automated station block rebuild/reassociation (Create UUID semantics), curve/Bezier material
  repair, tunnel reconstruction, full bridge blueprint repair, train repair/rebuild automation,
  signal/turnout control, theft/unauthorized access mechanics, sabotage attribution, live train
  escort patrols, Xaero rendering verification (absent runtime), process-kill crash injection.

---

## 13. Dependencies and blockers

- Create 6.0.10 is reflection-only and runtime-mandatory; all railway runtime tests require the
  isolated runtime worktree and Create mod jar.
- No official Create railway API; any new adapter probe must be narrow, read-only, fail-closed,
  and exercised by real GameTests; avoid private field mutation for new features.
- Schema 21 must land before services consume new stores; other workstreams work on existing files
  in parallel where possible.
- `ProjectExecutor` shared file edited only by orchestrator after persistence API lands; agents
  must not edit shared persistence files, `RailwayService`, map protocol, or each other's files.
- Protected production worlds `run/world`, `run/saves`, `run/world.phase0.bak`,
  `run/world.phase1.bak` must never be used; all runtime tests in disposable worktrees/dirs.
- Xaero mods absent (environment-limited, NOT VERIFIED); SW weapon runtime present (mandatory).

---

## 14. Stage B implementation status log

The Stage A audit above remains the historical baseline record. Stage B implementation and final
verification are recorded in `docs/GENERATION_2_10_RAILWAY_SECURITY_MAINTENANCE.md` and
`docs/evidence/generation_2_10/`.

Implemented/resolved from this audit:

- F1 scheduler starvation fixed (`railway:poll` only reschedules itself; independent
  poll/visits/construction/infrastructure/maintenance/security tasks; cadence regression test).
- F2–F5 tariff receipt rollback, partial/recovery/cancel settlement, verifier idempotency, cargo
  duplicate/rollback/all-port/unloaded deferral/destination invariant, recovery convergence.
- F6 physical safety (rail/station/train obstruction preflight/rollback, funding/crew/plan/
  reconcile/cursor hardening, natural tunnel excavation preserved) and dimension-aware material
  reservation keys.
- F7 station/waypoint ownership validation, terminal-only unregister references, active-conflict
  route denial, infrastructure dispatch safety gate + revalidation.
- F8 schema 21 additive stores/migration/caps/retention/cleanup/strict parsers; station-visit
  deletion key fix/cap; scenario debug strip clearing; map revision/protection revision triggers.
- F9 railway guard/maintainer professions, real PathNavigation patrol goal, durable patrol/duty
  lifecycle, loaded-only hostile observation incidents, non-combat maintainer armory policy,
  production/infrastructure recruitment conflict exclusions, railway protection claims.
- New monitoring/incident/maintenance/map/commands/facilities/scale workload capabilities.

Deferred/unverified items are listed in §12 and in the final implementation document (automated
station rebuild/reassociation, material-backed curve/tunnel repair, train HP/attack model,
signal/turnout control, theft/unauthorized-access or sabotage attribution mechanics, Xaero
rendering absent in runtime, pre-2.10 protected production-world copy migration not performed,
mid-write process-kill crash injection residual).
