# Phase 4 — Faction Farms

## Common design

All three blocs receive at least one original Create agricultural/processing module. Each:

- is a normal New Frontiers building definition (`requires_create: true`);
- is built by the same staged, material-consuming executor;
- uses a real `create:water_wheel` as its survival power source;
- transmits rotation through `create:shaft[axis=z]` and a `create:gearbox` to a vertical
  `create:millstone`;
- exposes the millstone's `IItemHandler` output for monitoring and collection;
- records a `FarmRecord` on completion;
- reports a physical state, never a time-based production claim.

The millstone processes wheat into `create:wheat_flour` using Create's real milling recipe. The
output is the millstone's own 9-slot output inventory, exposed through
`Capabilities.ItemHandler.BLOCK`.

A water channel is an **external site condition**. The blueprint places the water wheel, not the
water. A farm without flowing water rotates at speed 0 and is reported `WAITING_FOR_POWER`.

## New World Union — Mechanized Frontier Farm

- ID: `newfrontiers:nwu_frontier_farm`
- Cultures: North American, South American
- Bloc: New World Union
- Stage: outpost
- Size: 9×4×9
- Palette: oak planks, oak fences, oak logs, chest
- Slot: `(1,1,0)` water wheel, shafts along Z, `create:gearbox[axis=x]` at `(1,1,4)`,
  vertical `create:shaft[axis=y]` at `(1,2,4)`, millstone `(1,3,4)`
- Input: hopper `(1,4,4)` under an input chest `(1,5,4)`; the player fills the chest with wheat
- Water: the mod places a water source at `(2,2,0)` after construction; it flows past the wheel
- Output: `(1,3,4)`
- Cultural variants: the single definition is compatible with both NWU cultures. A South American
  variant is not a separate structure yet; it is represented by the culture-level compatibility and
  the culture preference metadata. This is a documented limitation, not a claim of unique art.

## European Colonial League — Colonial Estate Farm

- ID: `newfrontiers:european_estate_farm`
- Culture: European
- Bloc: European Colonial League
- Stage: village
- Size: 11×4×11
- Palette: bricks, stone brick walls, chiselled stone bricks, chest
- Slot: water wheel at `(2,1,0)`, shafts along Z, `gearbox[axis=x]` `(2,1,4)`,
  vertical shaft `(2,2,4)`, millstone `(2,3,4)`
- Input: hopper `(2,4,4)`, chest `(2,5,4)`; water source `(3,2,0)`
- Output: `(2,3,4)`
- Distinction: brick/stone enclosure and a more centralised, larger footprint.

## Eastern Pact — two collective farms

### Chinese Collective Farm

- ID: `newfrontiers:chinese_collective_farm`
- Culture: Chinese
- Bloc: Eastern Pact
- Stage: village
- Size: 9×4×9
- Palette: bamboo planks, bamboo fences, bamboo blocks, chest
- Slot: water wheel `(3,1,0)`, `gearbox[axis=x]` `(3,1,4)`, vertical shaft `(3,2,4)`,
  millstone `(3,3,4)`
- Input: hopper `(3,4,4)`, chest `(3,5,4)`; water source `(4,2,0)`
- Output: `(3,3,4)`

### Soviet Collective Farm

- ID: `newfrontiers:soviet_collective_farm`
- Culture: Soviet
- Bloc: Eastern Pact
- Stage: village
- Size: 9×4×9
- Palette: stone bricks, iron bars, iron blocks, chest
- Slot: water wheel `(5,1,0)`, `gearbox[axis=x]` `(5,1,4)`, vertical shaft `(5,2,4)`,
  millstone `(5,3,4)`
- Input: hopper `(5,4,4)`, chest `(5,5,4)`; water source `(6,2,0)`
- Output: `(5,3,4)`

The Chinese and Soviet branches are therefore visually and materially distinct, not recolours of a
single building. Both share the Eastern Pact bloc but are culture-restricted.

## Compatibility summary

| Definition | Cultures | Bloc |
|---|---|---|
| `nwu_frontier_farm` | north_american, south_american | new_world_union |
| `european_estate_farm` | european | european_colonial_league |
| `chinese_collective_farm` | chinese | eastern_pact |
| `soviet_collective_farm` | soviet | eastern_pact |

Both culture and bloc filters must pass. A settlement cannot receive a farm from another bloc.

## Physical requirements

Materials are derived from the blueprint and include every shaft, gearbox, water wheel, millstone
and structural block. No Create block is free. Example (NWU):

```
minecraft:oak_planks=81, minecraft:oak_fence=30, create:water_wheel=1,
create:shaft=4, create:gearbox=1, minecraft:oak_log=2, minecraft:chest=2,
create:millstone=1, minecraft:hopper=1
```

The water source is a fluid, not an item, and is placed by the execution step after the structure is
validated. It is never placed over an existing block and is not counted as a material.

## What was verified

On a clean dedicated server with Create 6.0.10 + Superb Warfare 0.8.9.2 + Kotlin for Forge 5.13.0:

- All four farm definitions loaded and validated.
- **New World Union** (`nwu_frontier_farm`): built at `8,100,-4`; 124 blocks; exact material
  consumption; water wheel/millstone `POWERED`; hopper/input chest produced flour; collect moved
  2 flour + 1 seeds; abstract ledger empty.
- **European Colonial League** (`european_estate_farm`): built at `108,100,-4`; 172 blocks; exact
  material consumption; water wheel/millstone `POWERED`; produced flour; collect moved 1 flour;
  ledger empty.
- **Chinese** (`chinese_collective_farm`): built at `8,100,96`; 124 blocks; exact consumption;
  `POWERED`; produced flour; collect moved 1 flour; ledger empty.
- **Soviet** (`soviet_collective_farm`): built at `108,100,96`; 124 blocks; exact consumption;
  `POWERED`; produced 2 flour; collect moved 2 flour; ledger empty.
- All four farms and their chests survived a full server restart; no duplication or loss.
- No permanent chunk force-loading remains after the test (temporary admin forceload removed).

Evidence: `docs/evidence/phase4c_farms.log`, `docs/evidence/phase4c_restart.log`,
`docs/evidence/phase4c_server1.log`, `docs/evidence/phase4c_server2.log`.

## What was not verified

- A complete crop planting/growth/harvest cycle. The farms process wheat supplied to the input chest;
  they do not plant or harvest the surrounding field automatically.
- South American/Chinese/Soviet cosmetic sub-variants beyond the documented palettes.

These are recorded as limitations, not PASS.

## Generation 2.2 production status

NWU acceptance production now has three unique authoritative Create facilities: `nwu_frontier_farm` (v2 contained basin, explicit entrance; wheat -> `create:wheat_flour` + seeds), `nwu_frontier_aggregate_mill` (cobblestone -> gravel) and `nwu_frontier_clay_works` (clay -> clay balls). All three were physically built and operationally verified in a fresh 2.2 world with real powered water-wheel/millstone networks, controlled inputs, observed physical outputs, `farm collect` transfer into a real warehouse container, and clean-restart persistence with no duplication. Water is contained in each facility's solid basin; rotation-aware farm output/kinetic offsets and chunk-dirty persistence are fixed. Physical output remains in physical inventories (not auto-converted to virtual stock).

## Generation 2.3 farm metadata and production additions

Every shipped farm JSON (including the existing six faction/NWU farms) now declares required non-empty `farm.expected_inputs` alongside `expected_outputs`/`required_blocks`/offsets; loader validation rejects missing or malformed inputs. Three additional NWU Create millstone facilities were added outside the default 34-structure capacity selection: `nwu_frontier_flint_works` (gravel -> flint), `nwu_frontier_sand_mill` (sandstone -> sand), and `nwu_frontier_terracotta_mill` (terracotta -> red_sand). Each was physically built and operatively verified in Scenario A (controlled physical input insertion, powered Create processing, `farm collect` into the physical warehouse, clean-restart single-copy persistence, whole-world Anvil item count exact 8/8/8). No virtual stock conversion was added. See `docs/SETTLEMENT_GENERATION_2_3.md`.
