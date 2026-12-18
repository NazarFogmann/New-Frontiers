# Generation 3.0 Development Execution — Settlement Construction Executor

Status: **IMPLEMENTED and runtime-verified for this mission scope** (Generation 3.0 overall remains PARTIALLY COMPLETE pending multiplayer validation and scale/soak acceptance).

## Architecture

- `SettlementDevelopmentRequest` (schema 22) remains the proposal record.
- New durable `SettlementDevelopmentProject` store (`settlementDevelopmentProjects`, schema 25, additive v24->v25 migration with empty list, cap 4096, deletion cleanup) tracks:
  `id`, `requestId`, `settlementId`, building template id, dimension, origin, rotation, status, blockIndex, required/reserved/consumed virtual resources, totalBlocks, timestamps, message.
- Lifecycle states: `PROPOSED -> APPROVED -> SITE_RESERVED -> MATERIALS_RESERVED -> CONSTRUCTING -> COMPLETED`, with `BLOCKED` and `CANCELLED`; validated transitions enforced by `SettlementDevelopmentProject.with*`.
- Duplicate active projects for the same development request are rejected; `createProject(requestId)` is idempotent while active.
- `SettlementDevelopmentConstructionService` is the server-thread executor, scheduled through `SimulationScheduler` (`development:construct`, every 20 ticks, priority 34), also started in `ServerLifecycle` and cleared on stop.
- Uses existing `BuildingRegistry`/`BuildingDefinition` templates, `StructureBlueprint`, `BlueprintRotation`, `SiteSelector` (with a loaded-only `SiteWorld` adapter), `ConstructionWorld`/`ServerConstructionWorld`, and registers completed `BuildingInstance` records (and `FarmRecord` for farm definitions).
- Autonomous needs generation uses existing compatible registry definitions, stage, culture/bloc, unique/project/request filtering, bounded per-pass cursor; explicit requests also flow through `POST /newfrontiers development propose|start|status|advance|cancel|retry`.

## Virtual economic accounting

- `StockLedger` remains the sole authoritative inventory. No physical containers or item stacks are used.
- Complete required manifest is calculated from the final blueprint block placements (`StructureBlueprint.itemIdFor`; air free; fluid unsupported).
- Feasibility check at APPROVED; atomic reservation at SITE_RESERVED using `StockLedger.reserve` with rollback on failure; reservation and project persisted consistently in the same SavedData.
- Each placed non-air block consumes exactly one reserved unit through `StockLedger.consumeReserved`; project progress and ledger consumption are persisted together.
- Crash recovery rule: if a world block already matches the authored target while project progress still points at it (world saved before SavedData), recovery consumes the reserved unit once and advances; no second placement or consumption. On the reverse ordering (SavedData progress persisted while an earlier block write was lost), the missing prefix block is re-placed without consuming again.
- Completion validates every blueprint block, releases any unused reservation, registers the building, and marks request/project COMPLETED.
- Insufficient resources block safely with no reservation, placement or building; invalid terrain/no valid loaded site blocks safely without force-loading or world destruction; only already-loading chunks are read/written.

## Supported building templates and limitations

- Executor supports existing catalogue definitions that are not perimeter or central-warehouse and whose blueprints contain no fluid states; rotation is supported for site placement/block state transformation. Standard rural/urban buildings such as `newfrontiers:frontier_cottage` and `newfrontiers:frontier_house` are supported.
- Perimeters, central warehouses requiring warehouse activation hooks, and definitions requiring Create when Create is absent are rejected/blocked explicitly rather than fabricated.
- Autonomous site selection uses deterministic SiteSelector ordering and tries rotations 0..3; road-adjacency orientation scoring is not implemented beyond existing site/ground/placement-policy validation.
- Capture preserves active projects and reservations under the new owner; validation continues against current settlement culture/bloc/stage. Destruction boundary and request rejection cancel all non-terminal projects (including BLOCKED) and release unused reservations before ledger lock/snapshot; blocked settlement policies refuse development proposals/approval/start.
- BLOCKED projects are non-active: they do not consume scheduler slots and do not suppress autonomous needs for other buildings (a BLOCKED-linked request still marks its own building as requested to prevent duplicate churn) and do not auto-retry every tick. Explicit `retry` resets an untouched project to PROPOSED; a partially constructed project resumes CONSTRUCTING in place keeping origin, progress, reservations and consumed accounting so nothing is charged twice or orphaned. Rejecting a request or destroying the settlement cancels BLOCKED projects too and releases remaining reservations.

## Verification evidence

- **JUnit:** 931/931 tests, 144 suites, 0 failures/errors/skipped (includes 14 focused `SettlementDevelopmentConstructionTest` cases: complete lifecycle/resource conservation/building registration, insufficient resources, invalid terrain, overlapping active sites, crash after world placement before progress save, restart resume/no duplicate consumption, capture continues vs destruction cancels and releases reservations, duplicate active request rejection, blocked retry without double charge/orphaned reservations, terminal/blocked non-revival and scheduler non-starvation, building cap rejection, v24->v25 additive migration, blocked reject/destruction cleanup releasing reservations, safe reverse recovery restoring missing blocks/refusing altered solid blocks).
- **Dedicated GameTests:** 81/81 required GameTests on fresh isolated GameTestServer (includes new `SettlementDevelopmentConstructionGameTests`: real block placement with virtual ledger consumption/building registration/persistence roundtrip; insufficient resources blocked with no placement).
- **Dedicated disposable server runtime** (`docs/evidence/generation_3_0_construction/`):
  - `runtime_completed_before_restart.txt` / `runtime_completed_after_restart.txt`: real `frontier_cottage` at `20,63,21` placed `oak_planks`/`cobblestone`/glass via virtual reservation/consumption; RCON `execute if block` tests passed; after server restart project remained `COMPLETED 100/100`, blocks present, `BuildingInstance` persisted, ledger balances exactly reduced by 70 oak planks / 24 cobblestone / 4 glass (1000→930/976/996).
  - `runtime_partial_before_restart.txt` / `runtime_partial_after_restart.txt`: project `62d31050-1a69-4b13-9d8f-3e3a698af70b` stopped at `CONSTRUCTING 64/100` with 34 oak planks/2 glass reserved and 36 oak planks/2 glass/24 cobblestone consumed; after dedicated server restart, scheduler resumed and completed `100/100`, registered building, consumed exactly 70/24/4 total, released reservations, real block test passed at `6,63,7`.
  - `runtime_capture_destroy.txt`: capture command changed owner to eastern_pact with `ledgerPreserved=true liquidation=false`; destruction command in that world with zero living NPC identities did not create a lifecycle transaction (no auto destruction without durable population identities), consistent with existing lifecycle rules; active-project capture preservation and destruction cancellation/reservation release are covered by JUnit (the dedicated test world had no durable population identities, so lifecycle destruction refused to create a transaction there).
- **Performance:** work is bounded to 64 block placements per project per scheduled pass, max 8 projects per pass, bounded site search radius 32/max candidates 256/occupied list from existing records; no unbounded work or chunk loading. No large-scale soak benchmark claimed for this mission.

## Remaining Generation 3.0 scope

Overall Generation 3.0 is not marked COMPLETE: Gen 3.0 multiplayer client/screenshot validation and 1000-NPC/multi-settlement scale/soak validation remain outstanding separate missions. Generation 3.1 and artillery/military transport have not started.
