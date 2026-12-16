# Settlement Generation 2.2 — Production Infrastructure, Operational Verification & Reliability Closure

**Status:** COMPLETE for the 2.2 mission scope. Normal Generation 2 default creation and schema-12
persistence are preserved; the acceptance culture/bloc has three unique, physically constructed and
operationally verified production facilities; both previously failing GameTests are fixed; stony
peaks and rolling meadow settlements were physically built completely; all eight profiling scenarios
were measured. Local evidence is retained under ignored
`run/asset_pipeline/settlement_generation_2_2/`.

## 1. Authoritative production catalogue

All production definitions are versioned building JSON definitions loaded by
`BuildingDefinitionLoader`; `requires_create=true` requires complete farm metadata. Validation now
also rejects decorative-only farm metadata (empty `required_blocks`/`expected_outputs`), offsets
outside the structure, required blocks absent from the structure, output offsets not pointing to a
required non-air block, and duplicate production structure assets under different ids (same size and
ordered block states, deterministic lowest-id retention).

| Facility | Definition ID | Unique | Compatible | Structure valid | Operational | Status |
|---|---|---|---|---|---|---|
| Mechanized Frontier Farm | `newfrontiers:nwu_frontier_farm` (v2) | yes | `north_american`, `south_american` + `new_world_union` | yes, 130 blocks | yes — wheat -> wheat flour/seeds | COMPLETE / VERIFIED |
| Frontier Aggregate Mill | `newfrontiers:nwu_frontier_aggregate_mill` | yes | `north_american`, `south_american` + `new_world_union` | yes, 178 blocks | yes — cobblestone -> gravel | COMPLETE / VERIFIED |
| Frontier Clay Works | `newfrontiers:nwu_frontier_clay_works` | yes | `north_american`, `south_american` + `new_world_union` | yes, 204 blocks | yes — clay -> clay balls | COMPLETE / VERIFIED |
| Existing Chinese / European / Soviet collective farms | `chinese_collective_farm`, `european_estate_farm`, `soviet_collective_farm` | yes | their existing cultures/blocs | yes (unchanged) | not re-run in 2.2 | existing definitions retained; only NWU acceptance culture expanded |

Why these three are distinct: the farm is food processing (wheat -> Create wheat flour, seeds);
aggregate mill is construction-material processing (cobblestone -> vanilla gravel); clay works is
construction-material processing (clay -> vanilla clay balls). Each has a distinct footprint
(9×6×9, 11×6×11, 11×6×13), palette and machine position. They use supported Create 6.0.10 block
ids/properties and real Create milling recipes only; no trains, contraptions, fake inventories or
new modded outputs are introduced. Outputs stay in physical inventories; no automatic conversion to
the virtual stock ledger was added. Existing single-definition cultures remain unchanged (no
invented duplicate assets); the NWU acceptance catalogue has exactly three unique facilities and no
reserved/blocked placeholders.

The shipped source catalogue also now includes the project-generated original
`newfrontiers:gen_shared_port_warehouse` central-warehouse definition (converted from the existing
project asset pipeline output `nf_shared_port_warehouse.nbt`), so a fresh installation without an
external datapack can build the single central barn/warehouse and its 16 physical containers. The
definition is an original project creative/building asset licensed CC-BY-SA-4.0 under the current
asset policy; it was previously only present in 2.1 acceptance-world datapack; source inventory audit found
the fallback warehouse lacked container metadata.

## 2. Create operational verification

Acceptance world `NF_Settlement_Gen22_Acceptance` (fresh seed `161803398`, settlement
`e4972f96-1be6-40da-9242-7326b6b8982a`, anchor `37,64,215`, default `settlement create`) built all 34
structures through the normal `cityplan planbarn`/`prepare`/`buildplot` + bounded executor
workflow. Controlled inputs were inserted into the real input chests above each millstone, then the
resulting real Create output inventories were observed, collected with `newfrontiers farm collect`
into the physical warehouse container, and verified across a clean stop/restart:

| Facility | Rotation | Inputs (test harness) | Processing / observed output | Collection destination | Restart result |
|---|---:|---|---|---|---|
| Aggregate Mill | 180° | cobblestone ×8 | `minecraft:gravel` ×8 | warehouse container `38,65,219` | millstone empty, destination exact, no duplicate |
| Clay Works | 180° | clay ×8 + 1 operational probe | `minecraft:clay_ball` ×36 (4 per clay) | same warehouse container | millstone empty, destination exact, no duplicate |
| Frontier Farm | 0° | wheat ×8 | `create:wheat_flour` ×12, `minecraft:wheat_seeds` ×2 (bonus/seed rolls) | same warehouse container | millstone empty, destination exact, no duplicate |

Each facility was observed in `POWERED` and `OPERATIONAL` state through `newfrontiers farm inspect`;
millstone NBT showed `InputInventory` empty and `OutputInventory` containing the exact output stack
before collection. Direct millstone/hopper/water-wheel/shaft/gearbox block ids matched the blueprint
(0 mismatches across 7,017 building block checks per world).

Fixes required for truthful operation:

- **Rotation-aware farm positions:** `ProjectExecutor` now rotates output, water-source and
  `FarmRecord` rotation metadata; `FarmService` rotates structure/kinetic/output offsets from the
  persisted farm rotation. Previously 90°/180° facilities checked/collected wrong coordinates.
- **Restart duplication fix:** Create's item capability mutated output slots without marking the
  chunk/block entity dirty, so a clean restart restored collected output. `FarmService.collect` now
  marks both inventories changed and chunks unsaved; the same restart verification now leaves
  millstones empty and exactly one output copy in the warehouse.
- **Contained water basins (v2):** each NWU facility now has a contained solid basin around the
  water-wheel column and an explicit entrance opening. This prevents flowing water leaking downhill
  into other plots (observed on stony peaks blocking `plot-11`) and preserves the working water wheel.
  Acceptance, rolling and stony audits each show exactly two contained water cells inside each
  facility box and zero water outside the facility footprints.

## 3. Reliability closure — GameTests

The two 2.1 legacy failures (`multisourcerealchestsbuildslotheavybedstructure`,
`multisourcecompetingprojectsdonotdoubleclaim`) were reproduced in a fresh isolated GameTest world
with `bounded sources considered=0` diagnostics. They were test-fixture errors: the tests created
two real chests but no central-warehouse record, while the production material path deliberately
uses only the settlement's single logical central warehouse (no arbitrary radius scan). The fixtures
now register the same two real chests as the active central warehouse; no production ownership or
material-accounting assertion was weakened. Final isolated fresh-world run: **46/46 required
GameTests passed** (1.718 s). Full JUnit: **541/541 passed**, 0 failures/errors/skipped.

## 4. Terrain and terrain-hardening closure

- **Stony peaks:** legacy feasibility at `2400,208,-1888` still rejects because no 23×19 warehouse
  footprint fits within 32 blocks at default foundation depth 4; this is correctly conservative for
  the legacy gate and is not used by Generation 2 default creation. Generation 2 preview/default
  creation with bounded loaded anchor search selected `2357,105,-1865` and produced full 30+3
  capacity (sitework 18,216 ops after apron hardening). A fresh world `NF_Settlement_Gen22_Stony`
  was physically prepared (6,857 items), built through the normal pipeline and audited:
  34/34 structures, 7,017 building blocks 0 mismatches, 3,082 road ops 0 mismatches (452 slope
  stair cells), 1,588 wall ops 0 mismatches, 0 water leaks outside facility basins.
- **Rolling meadow:** fresh `NF_Settlement_Gen22_Rolling_Final` at `864,80,672` (meadow) produced
  full 30+3, sitework 17,011 ops / 7,122 items; preparation was interrupted mid-progress (5,040
  operations) and restarted with exact progress/consumed/reservation equality and no duplicate
  work. All 34 structures completed; audit: 7,017 building blocks 0 mismatches, 2,322 road ops
  0 mismatches (426 slope stair cells), 2,379 wall ops 0 mismatches, 0 water leaks.
- **Terrain defects fixed:** sitework now prepares the three-cell entrance apron outside each plot
  footprint (skipping road-owned cells), `TerrainAdaptation` keeps the center door path strict while
  allowing a one-block-higher side apron road edge (and scans from the already-allowed maximum), and
  sitework execution clears obstructions top-down before placing fills/surfaces bottom-up so a
  `dirt_path` under an uncleared tree cannot turn back into dirt. The latter caused the single
  stony-peaks preparation final-validation mismatch before the fix.

## 5. Profiling methodology and measurements

All measurements were taken on this Windows host with the mod's existing `SimulationScheduler` and
extended `SimulationMetrics` counters via RCON `newfrontiers simulation metrics` after an explicit
`newfrontiers simulation reset`; 20 s windows (~400 ticks at 20 TPS) except preparation 25 s and
restart reconciliation 15 s. `tickAvgMs`/percentiles are full tick-to-tick periods (mostly the 50 ms
20 TPS sleep); `work*Ms` are the measured server-tick work duration between
`ServerTickEvent.Pre` and `Post` (MSPT-style work). Heap is `Runtime` used memory at window end, not
a high-water mark. Detailed raw outputs are in `run/asset_pipeline/settlement_generation_2_2/reports/performance/`.

| Scenario | Window | Tick work avg / median / p95 / p99 / worst (ms) | Task ops avg / max | Scheduler worst (µs) | Heap (MB) |
|---|---:|---|---:|---:|---:|
| 1 idle empty server, 0 settlements | 20 s | 0.888 / 0.580 / 1.267 / 7.530 / 32.360 | 0.44 / 7 | 2,723 | 752 |
| 2 one active Gen2 settlement, no prep | 20 s | 3.140 / 2.725 / 4.794 / 10.273 / 22.718 | 0.44 / 6 | 18,602 | 726 |
| 3 full-footprint terrain preparation (rolling) | 25 s | 3.201 / 2.553 / 11.027 / 14.762 / 22.821 | 0.44 / 8 | 19,562 | 1,568 |
| 4 progressive construction (33 plots, command-driven bounded advances) | 32.6 s | 3.003 / 2.714 / 4.279 / 8.808 / 19.989 | 0.44 / 6 | 16,030 | 841 |
| 5 three settlements background simulation | 20 s | 3.613 / 3.441 / 5.321 / 6.058 / 7.312 | 0.44 / 7 | 2,085 | 1,513 |
| 6 large terrain analysis (radius 96, 37,249 samples, 2 runs) | 0.152 / 0.061 s wall | analysisMillis 136 / 58; cacheHits 0, evicted 0, cacheSize 37,249 / max 131,072 | — | — | — |
| 7 restart reconciliation after interrupted preparation | 15 s + boot 15.9 s | 7.548 / 3.788 / 24.809 / 49.405 / 97.443 | 0.42 / 7 | 49,117 | 1,013 |
| 8 fully constructed settlement ordinary ticks | 20 s | 5.741 / 3.365 / 18.638 / 38.561 / 91.751 | 0.43 / 6 | 10,230 | 890 |

All ticks preserved bounded per-tick scheduler work (budget 2 ms; max 8 tasks/tick observed),
bounded queue 16, no offline progress, no chunk force-loading by planner/executor, and bounded
terrain cache 131,072. Scenario 6 shows a single full sweep (no repeated requests so 0 cache hits in
that command; the terrain analyzer unit test verifies hit accounting on repeats) with no eviction.
Large command-driven construction advances were only used as the isolated test harness to complete
physical construction; normal scheduler construction remains bounded to 4 projects × 8 blocks per
batch.

## 6. Material accounting and restart recovery

Every test world material ledger is exact (`required = delivered = consumed`, all reserved/missing/
available residual zero, no discrepancies):

- Acceptance: 11,645 total (sitework 4,694; barn 2,689; 3 production plots 512; 30 main plots 3,750), plus separate physical production outputs `gravel 8`, `clay_ball 36`, `wheat_flour 12`, `wheat_seeds 2` in the warehouse container.
- Rolling final: 14,073 total (sitework 7,122; barn 2,689; production 512; main 3,750).
- Stony final: 13,812 total (sitework 6,857; barn 2,693; production 512; main 3,750).

Restart scenarios verified: pre-preparation barn project cancelled with 0 consumed; sitework
preparation interrupted at 5,040/17,011 rolling operations (progress, consumed and reservations
identical after restart, no duplicate ops); acceptance preparation interrupted earlier in 2.2
iteration (1,103 -> continued 16 resumed operations with exactly matching consumption delta);
production output transfer persisted as exact single copy; final restart preserves 36 projects
(35 completed, 1 cancelled pre-prep), 35 building instances, 3 farm records, active warehouse and
schema 12. No virtual stock ledger was credited and no items were fabricated; controlled inputs are
recorded separately from facility output.

## 7. Compatibility and limitations

- `newfrontiers settlement create` remains the default `generationPath=GEN2_DEFAULT` path;
  `createlegacy` remains explicit compatibility and Gen2 settlements still reject legacy layout
  generators. World schema remains 12; farm rotation is an additive optional NBT tag defaulting to 0
  for legacy farm records, blueprint archives remain additive gzip byte arrays, malformed archives
  still quarantine.
- Definition versions: `nwu_frontier_farm` bumped to v2 (contained basin + explicit entrance);
  aggregate mill and clay works are new v1 definitions. Historical blueprints remain inspectable;
  definition changes are documented and do not rewrite old records.
- Create physical output requires an explicit `farm collect` action into a physical container; it is
  not silently converted into virtual settlement stock. No train/cargo automation or new economy
  formulas were added. Other cultures retain their previous single unique farm definition.
- Real full stony/rolling builds were performed on this host with isolated admin forceloaded chunks
  and item provisioning for construction/inputs; planners/executors themselves never force-load or
  fabricate items. Heap figures are used-memory samples, not high-water profiling with a profiler;
  scenario 4 was command-driven bounded advances rather than waiting real-time batches.
- The stony-peaks plan physically includes 33 deep-bridge road cells and 23 shallow road fill cells
  (audited 0 mismatches); acceptance/rolling plans have 0 deep-bridge cells. Visual inspection
  covered overviews, production facilities/basins, sloped streets/terraces, streets/entrances and
  walls; deep-bridge screenshot coverage is in the stony-peaks visual evidence.

## Post-2.2 correction note (Generation 2.3)

The saved Gen2.2 stony-peaks world was physically re-audited during Settlement Generation 2.3 and
the submerged bridge-deck defect was found at deck edge cells (x=2216..2218, z=-1853..-1843 where
edge ops were at y=58 under water y=60..62 while the deck center was y=63) with missing direct deck
support. The shared bridge logic and validation were corrected in Generation 2.3; this 2.2 record
is retained as historical evidence and is not retroactively rewritten. See
`docs/SETTLEMENT_GENERATION_2_3.md` for the root cause, fix, regression tests and new acceptance
worlds.
