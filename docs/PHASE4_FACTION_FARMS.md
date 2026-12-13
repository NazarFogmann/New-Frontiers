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

- All three bloc farm definitions load and validate with Create 6.0.10.
- Without Create they are dependency-blocked and the planner skips them.
- The NWU farm was planned, built in staged steps, completed and persisted on a real dedicated
  server; all Create blocks were present and exact materials were consumed.
- **Autonomous survival power was verified.** The executor placed the water source; the water wheel
  reported FlowScore `-1` and speed `-8`, and the millstone had speed `-8`.
- **Physical input was verified.** The blueprint placed the hopper and input chest; filling the
  input chest with 16 wheat caused the hopper to feed the millstone, which produced real
  `create:wheat_flour`.
- `farm inspect` reported `OPERATIONAL` and measured the actual output inventory.
- `farm collect` transferred exactly 2 real flour items to the settlement chest, emptied the
  millstone output and left the abstract stock ledger empty.
- The farm record and monitoring survived restart.
- A creative-motor test rig also proved the kinetic path before the water source was added.

## What was not verified

- Construction and operation of the European, Chinese and Soviet farms in a live world.
- South American/Chinese/Soviet cosmetic variants beyond the documented material palettes.
- A full survival chain from planting/harvesting crops to filling the input chest; the input chest
  is filled by the player/admin and the millstone performs the processing step.

These remain acceptance gaps and are labelled NOT VERIFIED in the test matrix.
