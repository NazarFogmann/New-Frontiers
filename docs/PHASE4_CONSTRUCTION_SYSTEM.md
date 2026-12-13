# Phase 4 — Construction System

## Overview

The construction system turns a settlement need into a persisted project, selects a bounded site,
extracts real materials from a real container and places blocks over multiple server ticks.

It reuses the Phase 0 `SimulationScheduler` and Phase 2 `SavedData`; it does **not** start another
ticking loop.

```
SettlementPlanner  →  ConstructionService.plan()
                         ├─ SiteSelector (loaded chunks only)
                         ├─ find real container near settlement centre
                         └─ persist ConstructionProject (schema 4)
ProjectExecutor.step() ← scheduled batch every 20 ticks
                         ├─ validate definition / identity / stage
                         ├─ check chunk loaded (never force-load)
                         ├─ check placement policy per target block
                         ├─ extract 1 real item per non-air block
                         ├─ place block
                         ├─ persist progress after every block
                         └─ validate final structure → COMPLETED
```

## Site selection

`SiteSelector` is pure and registry-free. The production adapter classifies blocks through
`ServerConstructionWorld`.

- Search centre: settlement centre.
- Horizontal radius: configurable, default 24 blocks.
- Grid step: default 4.
- Candidate budget: default 256 candidate columns.
- Vertical search: 8 above to 16 below the settlement centre.
- Only already-loaded chunks are read. `BlockKind.UNLOADED` immediately fails a candidate.
- Footprint must be fully air/replaceable for `AIR_ONLY`.
- Every footprint column must have solid or soft-natural ground directly below.
- World min/max build height is respected.
- Existing building/project/settlement positions are avoided with a configurable radius.
- Ranking: `distance² × 100 + heightDelta² × 10`; ties resolve by deterministic offset order.

No whole-world scan, no chunk ticket, no force-load.

## Planner

The planner is deliberately small and deterministic. Assumptions are explicit:

- A settlement needs housing first.
- After housing it needs food/agriculture, then storage, workshops and infrastructure.
- A category is capped at 3 present buildings/projects.
- A building is skipped if it is unique and already completed.
- A building is skipped if an active project already builds it.
- A `requires_create` building is skipped when Create is absent.
- The settlement's stage, culture and bloc must pass the definition's compatibility filters.
- The settlement may have at most 3 active projects.

These are Phase 4 heuristics, not a full economic model. They are documented so they can be tuned
without pretending to be lore or measured population demand.

## Project model

`ConstructionProject` persists:

- project UUID and settlement UUID
- building definition id
- dimension, origin, storage container position
- status
- block progress index
- required materials and consumed materials
- creation/update tick, message and priority

`ProjectStatus` states:

```
PLANNED, WAITING_FOR_SITE, WAITING_FOR_MATERIALS, READY,
IN_PROGRESS, PAUSED, COMPLETED, FAILED, CANCELLED
```

Valid transitions are defined in `ProjectStatus.canTransitionTo`. Invalid transitions are rejected
by `ConstructionProject.withStatus` and never persisted through the normal API.

## Staged execution and recovery

`ProjectExecutor.step` processes at most `maxBlocks` operations:

1. Check definition availability. If missing, preserve the project and report
   `building definition unavailable`.
2. Check settlement identity and stage compatibility.
3. Check that origin and storage chunks are loaded. If not, leave progress untouched and report
   `required chunk is not loaded`.
4. Resolve a real `MaterialStore` at the persisted storage position.
5. For each target block:
   - if the world already matches the block id, advance progress **without consuming material**
     (crash/interruption idempotency);
   - if the placement policy rejects the current block, pause;
   - extract exactly one real item; a short extraction pauses with `WAITING_FOR_MATERIALS`;
   - place the block; a failed placement re-inserts the item and pauses;
   - persist progress after every successful placement.
6. When the index reaches the end, validate every block again. Only then mark `COMPLETED` and add a
   `BuildingInstance` (and a `FarmRecord` for a farm). A mismatch pauses the project.

A project is never marked complete merely because the executor reached the last index; final block
validation must pass.

## Scheduler budget

Configuration (`NewFrontiersConfig`):

| Key | Default | Purpose |
|---|---:|---|
| `constructionIntervalTicks` | 20 | Batch interval |
| `constructionBlocksPerBatch` | 8 | Block operations per batch |
| `constructionProjectsPerBatch` | 4 | Projects advanced per batch |
| `constructionMaxActiveProjects` | 16 | World-wide active cap |
| `siteSearchRadius` | 24 | Site search radius |
| `siteSearchStep` | 4 | Candidate grid step |
| `siteMaxCandidates` | 256 | Candidate budget |
| `buildingMaxDefinitions` | 256 | Registry cap |

The existing `schedulerBudgetMicros` still bounds the whole scheduler pass.

## Commands

```
/newfrontiers settlement plan <settlement_uuid> [building_id]
/newfrontiers settlement projects <settlement_uuid>
/newfrontiers construction status
/newfrontiers construction inspect <project_uuid>
/newfrontiers construction pause <project_uuid>
/newfrontiers construction resume <project_uuid>
/newfrontiers construction cancel <project_uuid>
/newfrontiers construction advance
```

`construction advance` is an explicitly labelled **DEBUG** command. It runs one bounded batch
immediately (1 project, 8 blocks) and still uses the normal executor and material extraction.

Cancellation marks the project `CANCELLED`; already placed blocks remain and already consumed
materials are not duplicated or refunded. This is deliberate: the blocks exist in the world and
their materials are accounted for in `consumedMaterials`.

## Protection of existing content

`AIR_ONLY` accepts only air and replaceable ground cover. `NATURAL_REPLACEABLE` additionally accepts
soft natural terrain but still rejects block entities, fluids, logs, leaves and arbitrary solid
structures. No definition currently uses `NATURAL_REPLACEABLE`.

The executor never clears terrain, never removes trees, never replaces chests/machines and never
rolls back player changes. If a player places a block in the footprint after planning, the block
does not match the blueprint and the project pauses rather than overwriting it.
