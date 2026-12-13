# Phase 7 Report — Autonomous Infrastructure

**Date:** 2026-12-14
**Starting HEAD:** `dd637838ffa19b85038079a346eb5335a73f9bd8`
**Overall status:** **COMPLETE** (Phase 7 scope)

Phase 7 adds autonomous, physically verified infrastructure development: data-driven definitions,
deterministic need evaluation, deduplicated project generation, bounded site selection, real local
material accounting, administrative workers, real block placement, full post-construction validation,
persistent infrastructure records, and waypoint/network integration.

No remote cargo, Create train, fake transport adapter or NPC physical builder was introduced. The
workshop is physically real; its production behaviour is not simulated.

## 1. Repository

| Item | Value |
|---|---|
| Starting HEAD | `dd637838ffa19b85038079a346eb5335a73f9bd8` |
| Phase 7 implementation commit | `7c7288c1dfec405fc9d712830a513dac0fd2cd64` |
| Documentation/evidence commit | final commit tagged `phase-7-final` |
| Final HEAD | the commit tagged `phase-7-final` |
| Tag | `phase-7-final` (annotated) |
| Annotated tag object | recorded after release tagging |
| Working tree | clean |

## 2. Implementation

### 2.1 Infrastructure model

- `InfrastructureDefinition` — data-driven category, stage, structure, materials, placement policy,
  rotation, waypoint/network/container/functional offsets, workers, version and priority.
- `InfrastructureDefinitionLoader` and `InfrastructureRegistry` — validated publication with
  diagnostics, duplicate rejection, fallback and reload listener.
- `InfrastructureProject` — persistent lifecycle, site/storage, progress, consumed materials,
  pending operation journal, workers and timestamps.
- `InfrastructureRecord` — persistent physically validated object with waypoint/connection links.
- `InfrastructureNeed`/`InfrastructureNeeds` — deterministic derived needs.
- `InfrastructureValidator` — full block-state/container/functional validation.
- `InfrastructureExecutor` — bounded real block placement with material extraction/refund and crash
  journal.
- `InfrastructureService` — generation, site/material/worker preparation, bounded processing,
  registration, validation, decommission and commands facade.

### 2.2 Initial catalog

| Definition | Category | Materials | Workers | Integration |
|---|---|---|---:|---|
| `newfrontiers:packed_road` | ROAD | 21 gravel | 0 | 2 waypoints + bidirectional road connection |
| `newfrontiers:storage_depot` | STORAGE | 25 oak planks + barrel | 1 | STORAGE waypoint at real barrel |
| `newfrontiers:workshop` | PRODUCTION | 24 stone bricks + crafting table + furnace | 1 | PRODUCTION waypoint; furnace validation |

Bridges, multi-segment roads, stations and production simulation are deferred.

### 2.3 Need evaluation

Policy:

- every settlement needs a road;
- outposts or population ≥ 2 need storage;
- villages or population ≥ 4 need production.

Need statuses: `AVAILABLE`, `PROJECT_ACTIVE`, `RETRY_REQUIRED`, `SATISFIED`,
`MISSING_DEFINITION`, `BLOCKED_PROJECT_CAP`. Needs are derived from durable records/projects, not
persisted separately. Evaluation is deterministic and bounded.

### 2.4 Site selection

Reuses Phase 4 `SiteSelector` and `ConstructionWorld`:

- bounded radius/step/candidate count;
- flat supported footprint and placement policy;
- occupied-position clearance;
- build-height bounds;
- unloaded chunks are never treated as empty;
- no force-loading, no player-block replacement.

Fixed `NONE` rotation only.

### 2.5 Lifecycle

`PROPOSED → WAITING_FOR_SITE / MATERIALS / WORKERS / CHUNK → READY → IN_PROGRESS →
VALIDATING_COMPLETION → COMPLETED`, with `PAUSED`, `FAILED`, `CANCELLED`. Transitions and terminal
states are explicit. Terminal retry creates a new project.

### 2.6 Materials and crash journal

Only a real local container within 8 blocks of the settlement centre is used. Each material-bearing
block follows extract → persist pending intent → place → persist progress/consumption → clear
pending. Placed blocks never consume again. At most one item may be lost in a crash between
extraction and placement; duplication is prevented. Abstract stock is never mutated.

### 2.7 Workers

Administrative only. Alive same-settlement NPCs; dead NPCs rejected and never respawned; unloaded
entities are not dead; one active project per NPC; assignments released on pause/cancel/fail/complete.
No NPC movement or animation claim.

### 2.8 Completion and registration

Full block-state validation plus storage container and functional block-entity checks. On success:
create/reuse waypoints, create a verified bidirectional road connection, create one
`InfrastructureRecord`, complete project, release workers. Validation command marks damaged records;
decommission disables logical links and leaves blocks.

### 2.9 Persistence

Schema **7** adds `infrastructureProjects` and `infrastructureRecords`. Real 6 → 7 migration adds
empty lists and preserves all Phase 3/4/5/6 state. Malformed/unknown-settlement records quarantine.
Future schemas read-only. Migration backup before first save.

Verified backups:

- `run/phase4c/data/newfrontiers_world.dat.schema-6.bak-1797198425311` (dedicated server);
- `run/saves/phase7-client-migrate/data/newfrontiers_world.dat.schema-6.bak-1797198681528` (client).

### 2.10 Commands

`/newfrontiers infrastructure …` record list/inspect/validate/decommission/status; definition
list/inspect; need list/inspect/evaluate; project list/inspect/create/approve/pause/resume/cancel/
retry/advance; worker list/assign/release. All permission level 2.

## 3. Verification

| Category | Result | Evidence |
|---|---|---|
| Unit tests | **PASS — 277 tests, 0 failures** | `docs/evidence/phase7_test.log` |
| GameTests | **PASS — 26/26** | `docs/evidence/phase7_gametest.log` |
| Full build | **PASS** | `docs/evidence/phase7_build.log` |
| Dedicated server, mandatory deps | **PASS** | `phase7_server1.log` |
| Schema 6 → 7 migration | **PASS** | server + client logs |
| Need evaluation / autonomous generation | **PASS** | `phase7_runtime.log` |
| Road real construction | **PASS** | runtime |
| Storage depot real construction | **PASS** | runtime |
| Workshop real construction | **PASS** | runtime |
| Worker assignment/release | **PASS** | runtime |
| Exact material consumption | **PASS** | runtime |
| Completion validation | **PASS** | runtime |
| Infrastructure records | **PASS** | runtime |
| Waypoint/network integration | **PASS** | runtime |
| Restart persistence | **PASS** | `phase7_restart.log` |
| Phase 4 construction/farm preservation | **PASS** | restart |
| Phase 5 diplomacy preservation | **PASS** | restart |
| Client 6 → 7 migration | **PASS** | `phase7_client_migrate.log` |
| Client schema 7 load with Phase 7 data | **PASS** | `phase7_client_current.log` |
| 100-settlement need evaluation | **PASS — 6 ms** | synthetic test |
| 50 site searches | **PASS — 26 ms** | synthetic test |
| 100 block placements | **PASS — 5 ms** | synthetic test |

Runtime identifiers:

- settlement `b6748b38-dba9-49b7-9cda-5c726c65d43d` (`P7Test`)
- road project `54fa2b1e-5a68-4dab-8fac-f22111f494cc`, record
  `ed3302ae-05bb-4124-9dc1-946d7ffca63e`
- storage project `6cddcf3d-832b-4386-8a76-51d35154370d`, record
  `13939e8f-9689-43df-a1fe-e985f2d0f885`
- workshop project `e883b460-4f24-44be-88d9-da3c5359d8a0`, record
  `c7ab613f-ac76-42dc-b162-7bca55c64653`
- road connection `3d0a895c-a83b-477f-97bd-8cf98c744532`
- worker NPC `70e02b4c-98ca-44ec-865a-ea2b58250283`

## 4. Release

| Item | Value |
|---|---|
| Bundle | `E:\New Frontiers Backups\phase7\newfrontiers-phase7.bundle` |
| Size | recorded in the final release response |
| SHA-256 | recorded in the final release response |
| Clean clone/tag/fsck | verified after this commit |
| Phase 0–6 bundles | untouched |

## 5. Limitations

- Bridges, tunnels, multi-segment roads, stations, railways and utilities are not implemented.
- Workshop production behaviour is not simulated.
- Workers are administrative; no visible NPC building.
- No remote material delivery or caravans.
- No automatic repair or continuous damage scan.
- Site selection is flat/air-only, fixed rotation; no terrain flattening or slope adaptation.
- At most one item may be lost in a crash between extraction and placement; duplication is prevented.
- Auto-generation can fill the active-project cap with waiting projects.
- Needs are derived, not persisted as independent records.
- No infrastructure upgrades.
- No logistics route treated as physical delivery.
- No Create railway integration.
- No GUI.
- Synthetic performance is not a soak test.

## 6. Final status

**Phase 7: COMPLETE**

All mandatory acceptance criteria were implemented and verified. Phase 8 is permitted to begin; it
has not been started.
