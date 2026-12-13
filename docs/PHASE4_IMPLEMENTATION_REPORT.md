# Phase 4 Implementation Report — Autonomous Settlements, Physical Construction & Factional Create Agriculture

> **Historical baseline report.** It records the earlier Phase 4 stopping point. The completed,
> verified Phase 4 release is documented in `docs/PHASE4_COMPLETION_REPORT.md`.

**Date:** 2026-12-13
**Starting HEAD:** `e6d462d19795902fca24e7fb6a7334038482094a`
**Starting tag:** `phase-3-final`
**Overall status:** **PARTIALLY COMPLETE**

Phase 4 delivers a working, persisted, resource-consuming construction pipeline and three
faction-specific Create agricultural definitions. The NWU farm was physically built on a real
dedicated server and monitored. Actual Create production and physical farm-to-storage transfer were
**not** achieved in the test window because the water-wheel power channel was not completed; the
monitor correctly reported `WAITING_FOR_POWER` rather than fabricating production. Minecraft
GameTests were **not** added. See §11 and `PHASE4_KNOWN_LIMITATIONS.md`.

## 1. Summary of implemented behaviour

| Area | Status |
|---|---|
| Data-driven building registry + JSON metadata | Implemented, unit-tested |
| Structure blueprints (JSON operations, deterministic expansion) | Implemented, unit-tested |
| Safe reload + previous registry retained | Implemented, verified in session |
| Culture/bloc compatibility from Phase 3 registries | Implemented, unit-tested |
| Bounded deterministic site selection (loaded chunks only) | Implemented, unit-tested |
| Player/structure protection (`AIR_ONLY`) | Implemented, unit-tested |
| Needs-driven planner | Implemented, unit-tested |
| Persistent projects, states, queue, restart recovery | Implemented, verified on server |
| Physical staged construction from a real chest | Implemented, verified on server |
| Material accounting (extract per block, refund on failure) | Implemented, unit-tested + server-verified |
| Schema 3 → 4 migration + backup | Implemented, verified on real Phase 3 world |
| Create 6.0.10 detection and block/item validation | Verified with Create 6.0.10 |
| Create farm structures for all three blocs | Defined and constructible |
| Farm state model + physical output inspection/transfer | Implemented, production and transfer verified |
| Worker assignment records + commands | Implemented, administrative only |
| Actual Create farm production | **PASS (survival water power)** |
| Survival water-wheel power | **PASS (autonomous water placement)** |
| Autonomous physical input path | **PASS (hopper + input chest)** |
| GameTests | **5/5 PASS** |
| Client loading schema 4 construction world | **PASS** |
| Client with Create 6.0.10 | **PASS (world load + owner visual confirmation)** |

## 2. Starting state verification

- Branch `main`, clean tree, HEAD `e6d462d…`, tag `phase-3-final` at the same commit.
- Java 21 (Temurin 21.0.12.1), Gradle 9.2.1 wrapper.
- NeoForge 21.1.268, Minecraft 1.21.1.
- Create resolved for verification as **6.0.10** (`create-1.21.1-6.0.10.jar`, 19,123,767 bytes) from
  the local test cache; the jar was removed from `run/mods` after testing.
- Phase 3 world contained 4 settlements, 4 NPCs, 4 economies, schema 3.

## 3. Architecture added

New package `com.newfrontiers.construction`:

- `BuildingDefinition`, `BuildingRegistry`, `BuildingDefinitionLoader`, `BuildingReloadListener`
- `StructureBlueprint` (deterministic JSON block operations)
- `PlacementPolicy`, `BlockKind`, `SiteWorld`, `SiteSelector`
- `SettlementPlanner`
- `ConstructionProject`, `ProjectStatus`, `ProjectExecutor`, `ConstructionService`
- `MaterialStore`, `ContainerMaterialStore`, `ItemHandlerMaterialStore`, `InMemoryMaterialStore`
- `BuildingInstance`, `FarmRecord`, `FarmService`, `WorkerAssignment`
- `CreateKineticProbe` (isolated reflective speed probe)

`NewFrontiersWorldData` now owns schema 4 and persists projects, building instances, farms, worker
assignments and existing Phase 3 state.

## 4. Data-driven definitions

Shipped under `data/newfrontiers/buildings/`:

| Definition | Category | Stage | Compatibility | Create |
|---|---|---|---|---|
| `newfrontiers:frontier_house` | HOUSING | camp | universal | no |
| `newfrontiers:nwu_frontier_farm` | AGRICULTURE | outpost | NWU / North American + South American | yes |
| `newfrontiers:european_estate_farm` | AGRICULTURE | village | European Colonial League / European | yes |
| `newfrontiers:chinese_collective_farm` | AGRICULTURE | village | Eastern Pact / Chinese | yes |
| `newfrontiers:soviet_collective_farm` | AGRICULTURE | village | Eastern Pact / Soviet | yes |

Materials are **always derived from the blueprint**, block by block. Declared `materials` are only
accepted when they exactly equal the derived map, preventing free blocks.

## 5. Real server construction acceptance run

World: existing Phase 3 world copied to schema 4 by a real migration with backup
`world/data/newfrontiers_world.dat.schema-3.bak-1797186336004`.

Scenario (dedicated server, no Create):

1. Settlement `Alpha Settlement`, outpost, NWU/North American.
2. Chest at `-82, 80, -16` filled via server commands with exactly 212 oak planks and 6 glass.
3. `/newfrontiers settlement plan … newfrontiers:frontier_house`.
4. Site selected at `-84, 72, 8`.
5. Construction advanced over live server ticks (not one paste).
6. Server stopped at **130/220** blocks; consumed `122 oak_planks + 6 glass`.
7. Restarted; progress resumed at 138/220 and completed.
8. Final: `COMPLETED`, `all blocks validated`, consumed exactly `212 oak_planks + 6 glass`, chest
   empty (`Items: []`), building instance recorded.
9. Block checks passed for floor, glass window, door air and roof.
10. Second project with an empty chest → `WAITING_FOR_MATERIALS` at 0 progress; pause/resume/cancel
    all worked.
11. Create farm planned on an outpost NWU settlement, built with real Create blocks, completed with
    exact material consumption; the executor placed the water source, the blueprint placed the input
    chest/hopper, and real water-wheel power drove the millstone at speed -8. Feeding the input chest
    produced real flour; `farm collect` moved 2 flour to the settlement chest with the abstract
    ledger empty. The farm recovered across restart with the same output and input.

Evidence: `phase4_server1.log`, `phase4_server2.log`, `phase4_runtime.log`,
`phase4_create_server.log`, `phase4_nocreate_server.log`, `phase4_final_server.log`.

## 6. Create verification

- Without Create: core loads, 5 definitions remain but all Create definitions are
  dependency-blocked; `building validate` reports every unregistered Create block/item.
- With Create 6.0.10: `building validate newfrontiers:nwu_frontier_farm` → **PASS**.
- NWU farm constructed at `-64, 80, -28`; water wheel, shafts, vertical shaft, gearbox and millstone
  present.
- Farm record survived restart; output position was repaired after a serialization-key defect found
  during verification.
- Monitor states observed: `WAITING_FOR_POWER` (no rotation), `POWERED`, `OPERATIONAL`, and
  `UNAVAILABLE` (Create absent).
- **Production was verified with survival power.** The executor placed a real `minecraft:water`
  source at the farm's water offset. The water wheel reported FlowScore `-1` and speed `-8`, and the
  millstone had speed `-8`. The blueprint placed a hopper and input chest; 16 wheat in the chest was
  fed into the millstone and produced real `create:wheat_flour`.
- **Physical transfer was verified.** `farm collect` moved exactly 2 real flour items to the
  settlement chest; the millstone output emptied and the abstract stock ledger remained empty.
- Restart preserved the farm record, output monitoring and chest contents.

A creative motor test rig was also used earlier to prove the kinetic and monitoring path; it is not
part of the farm definition and is not a survival claim.

## 6.1 Design defect found and fixed

The first farm layout drove a horizontal shaft network directly into a default `create:gearbox`
(axis Y), which does not connect a vertical millstone. The millstone stayed at speed 0. The shipped
definitions now use `create:gearbox[axis=x]` plus a vertical `create:shaft[axis=y]` and place the
millstone one block higher. This was verified at speed 16. The bug was found only by inspecting real
kinetic state, not by assuming the structure worked.

## 7. Schema migration

Schema 4 adds `projects`, `buildings`, `farms`, `workers`. The 3→4 migration adds empty lists and
preserves settlements, NPCs, economies, stock balances, reservations, transaction IDs, production
rules, diplomacy and quarantine. Future schemas remain read-only and are never rewritten.

Real migration result: schema 3 → 4, 4 settlements / 4 NPCs / 4 economies / 0 quarantined,
backup written before the first save.

## 8. Tests

`gradlew.bat cleanTest test --rerun-tasks --no-build-cache`: **160 tests, 0 failures** (104 prior
tests + 56 new Phase 4 and migration tests).

`gradlew.bat runGameTestServer`: **5/5 required GameTests passed**:

1. real chest/ItemStack consumption and real block placement;
2. insufficient materials place nothing;
3. staged one-block-per-step construction;
4. player block prevents overwrite;
5. far unloaded chunk is never force-loaded.

The executable construction acceptance path is also the dedicated-server run in §5.

## 9. Performance and safety

All Phase 4 work is bounded:

- 8 block placements per construction batch, 20-tick interval, 4 projects per batch.
- 16 active projects world-wide; 3 active per settlement; 3 buildings per category.
- Site search: radius 24, step 4, max 256 candidates; loaded chunks only.
- Farm monitor: every 100 ticks, max 8 farms per pass.
- Registry: max 256 definitions; structures max 64×64×64.
- No chunk tickets, no force-loading, no off-thread world access, no second ticking loop.

## 10. Git, tag and bundle

| Item | Value |
|---|---|
| Phase 4 implementation commit | `c508981d90dd55d02f39721f7f41364cfae1e11c` |
| Final HEAD | tag target of `phase-4-final` (`git rev-list -n 1 phase-4-final`) |
| Tag | `phase-4-final` (annotated) |
| Bundle | `E:\New Frontiers Backups\phase4\newfrontiers-phase4.bundle` |
| Bundle verification | complete history; `git bundle verify` ok; fresh clone HEAD/tag match; clone `gradlew build` PASS with 160 tests; clone `runGameTestServer` 5/5 |
| Working tree | clean after the final documentation commit |

Phase 0–3 backups were not modified.

## 10.1 Client

The client was launched with `--quickPlaySingleplayer phase4-test` against a copy of the Phase 4
dedicated-server world. The integrated server logged:

- schema 4, 4 settlements, 4 NPCs, 4 economies, 0 quarantined;
- 3 persisted projects, 5 building definitions, 1 farm;
- no startup exception.

The owner then loaded the world with Create 6.0.10, confirmed the completed Frontier House, confirmed
the Create farm blocks (water wheel, shafts, gearbox, millstone) were visible, and confirmed the wheel
was stationary after the stale kinetic network was reset. No client-render assertion is automated.

## 11. Status rationale

`PARTIALLY COMPLETE` is used because:

1. Only the NWU farm was built/operated in a live world; the European, Chinese and Soviet farms
   remain definition-level.
2. The full settlement→crop→input chain is not implemented: the input chest is filled by a
   player/admin; there is no autonomous crop planting/harvesting.
3. Worker assignment is only a persisted administrative record; no NPC assignment AI or physical
   worker behaviour is claimed.
4. Some brief-required GameTest cases (invalid live site, dynamic chunk unload, full scheduler
   restart) are not expressed as GameTests.
5. The water wheel only ticks while its chunk is loaded; no chunk is force-loaded by the mod, so an
   unloaded farm stops and reports accordingly. The acceptance run used a temporary admin forceload
   to keep the chunk ticking during observation.

No acceptance criterion was downgraded or relabelled to force `COMPLETE`.
