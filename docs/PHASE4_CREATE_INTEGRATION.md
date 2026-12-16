# Phase 4 — Create Integration

## Target

- Minecraft 1.21.1
- NeoForge 21.1.268
- Create **6.0.10**, required by the supported profile (`[6.0.10,6.1.0)`)
- Superb Warfare **0.8.9.2** and Kotlin for Forge **5.13.0** are also required by the profile
- Tested jar: `create-1.21.1-6.0.10.jar` (19,123,767 bytes)

Create is **required**. NeoForge refuses to load New Frontiers if it is missing. No Create class is a
compile-time dependency of the core; construction uses registry ids and isolated adapters.

## Isolation

- Core code checks `IntegrationRegistry.isLoaded("create")`; this only reads the mod list.
- Building construction places blocks by registry id strings. It does not link against Create
  classes.
- Farm output inspection uses the NeoForge `Capabilities.ItemHandler.BLOCK` and vanilla
  `Container` APIs.
- Kinetic speed is read by `CreateKineticProbe` with one documented reflective call to
  `getSpeed()` on a block entity whose class is in `com.simibubi.create`. Failure returns
  `Float.NaN` and is reported as unknown power.
- No Create addon is required.

If Create is absent (unsupported profile):

- NeoForge aborts loading with a mandatory dependency error before the world starts;
- the dependency gate is verified in `docs/evidence/phase4c_missing_create.log`;
- there is no supported standalone fallback and no fake Create implementation.

## Create APIs inspected

The Create 6.0.10 source was inspected for:

- `WaterWheelBlock` / `WaterWheelBlockEntity` — water flow score, generated speed, axis;
- `MillstoneBlock` / `MillstoneBlockEntity` — rotation axis Y, `getSpeed()`, `inputInv`,
  `outputInv`, `MillstoneInventoryHandler` (input accepted, output extractable), `process()` and
  milling recipes;
- `Gearbox` / `Shaft` transmission;
- `AllBlocks` / `AllItems` ids, including `create:water_wheel`, `create:shaft`, `create:gearbox`,
  `create:millstone`, `create:wheat_flour`;
- `HarvesterBlock` in `content.contraptions.actors.harvester` — a contraption actor, not a
  stationary block; it was not used because it requires an assembled moving contraption and a
  larger verification rig.

Create does not publish a stable public integration API for kinetic speed. The reflective probe is
therefore a version-specific adapter, not a substitute for a supported API. It is isolated in one
class and fails closed.

## Farm state model

`FarmRecord.FarmStatus`:

```
NOT_BUILT, INCOMPLETE, WAITING_FOR_POWER, POWERED,
OPERATIONAL, OUTPUT_BLOCKED, INPUT_BLOCKED, DAMAGED, UNAVAILABLE
```

`FarmService.observe`:

1. Resolve the building definition. Missing → `UNAVAILABLE`.
2. If `requires_create` and Create is absent → `UNAVAILABLE`.
3. If the farm chunk or output chunk is unloaded → `UNAVAILABLE`.
4. Resolve the actual millstone position from the definition/output offset.
5. Verify every blueprint position of a required Create block still matches → otherwise
   `INCOMPLETE`.
6. Probe the **millstone itself**. Non-zero millstone speed → `POWERED`; zero speed →
   `WAITING_FOR_POWER`; no kinetic block entity → `UNAVAILABLE`/fallback probe.
7. Resolve the output `IItemHandler`. Missing → `UNAVAILABLE`/`OUTPUT_BLOCKED`.
8. Compare **extractable** output contents with the previous observation:
   - output increased → `OPERATIONAL`;
   - powered but unchanged → `POWERED`;
   - output full → `OUTPUT_BLOCKED`.

No elapsed time, fuel, or “should be running” heuristic is used. Input-only slots of a combined
handler (e.g. Create millstone input + output) are excluded by simulating extraction; they are not
counted as farm output.

## Stale kinetic-network finding

During verification, a creative motor used as a test power source was removed with `/setblock air`.
Create left the kinetic network carrying its previous speed (16) even though the water wheel had
flow score 0 and no generator remained. The millstone continued to run until the kinetic chain was
rebuilt (all kinetic blocks removed and replaced). New Frontiers reported `POWERED`/`OPERATIONAL`
because the millstone really was rotating and really was producing; it did not fabricate output.

Consequences:

- `POWERED` means the millstone has non-zero kinetic speed, not that a valid water/fuel source
  exists.
- `OPERATIONAL` still requires observed output growth, so stale speed cannot by itself create stock.
- A player removing a generator may need to break/replace the kinetic chain to clear Create's cached
  network speed.

## Collection

`/newfrontiers farm collect <uuid>`:

1. Reads the real farm output inventory through `IItemHandler`.
2. Reads the designated settlement container persisted on the matching construction project.
3. Simulates insertion, extracts exactly the accepted amount, inserts it, and returns any leftover
   to the source.
4. Records the moved quantity in the command result and log; it does **not** credit any abstract
   ledger.

If the destination is unavailable, the command fails and the source inventory is preserved.

## Verification performed

On a clean dedicated server with **Create 6.0.10 + Superb Warfare 0.8.9.2 + Kotlin for Forge
5.13.0**, all four faction farms were built, powered, operated and collected:

| Farm | Build | Power | Production | Collect | Restart |
|---|---|---|---|---|---|
| NWU `nwu_frontier_farm` | PASS — 124 blocks | water wheel/millstone | 2 flour + 1 seed | 3 items | PASS |
| European `european_estate_farm` | PASS — 172 blocks | water wheel/millstone | 1 flour | 1 item | PASS |
| Chinese `chinese_collective_farm` | PASS — 124 blocks | water wheel/millstone | 1 flour | 1 item | PASS |
| Soviet `soviet_collective_farm` | PASS — 124 blocks | water wheel/millstone | 2 flour | 2 items | PASS |

Each farm:

- consumed exactly the material map from its physical storage chest;
- received its executable water source and hopper/input chest from the blueprint;
- reported `POWERED`, then `OPERATIONAL` when real output grew;
- moved real items through `farm collect` into the settlement chest;
- left the abstract stock ledger empty (no duplicate virtual credit);
- survived a full server restart with the same output/input and no duplication.

**Earlier test-rig evidence:** a creative motor drove the NWU millstone at speed 16 and produced
flour/seeds before the water-source step was added. The creative motor is not part of any farm
definition and is not a survival claim.

Not verified:

- a complete crop planting/growth/harvest cycle around the input chest (farm processes supplied
  wheat);
- client operation beyond world load and visual confirmation;
- Superb Warfare gameplay integration (none exists in Phase 4).

These are recorded as limitations, not PASS.

## Generation 2.2 Create operational verification note

Verified against installed Create 6.0.10. All three NWU facilities (`nwu_frontier_farm` v2, `nwu_frontier_aggregate_mill`, `nwu_frontier_clay_works`) were built through the normal Generation 2 construction pipeline, then physically supplied with controlled inputs. Real Create millstones on water-wheel-driven kinetic networks (observed `Speed` non-zero, stress/network data present) produced exact expected outputs (`gravel`, `clay_ball`, `create:wheat_flour`/`wheat_seeds`), `farm collect` moved them into the physical warehouse container, and a clean restart left millstones empty with one output copy (chunk persistence fix). No undocumented Create APIs, fake trains/contraptions/inventories or test shortcuts were used; output is not silently credited to the virtual stock ledger.

## Generation 2.3 additional Create production verification

Three additional unique NWU production facilities were added for verified Create 6.0.10 millstone 1:1 recipes with vanilla outputs: `nwu_frontier_flint_works` (`minecraft:gravel` -> `minecraft:flint`, 8/8 observed), `nwu_frontier_sand_mill` (`minecraft:sandstone` -> `minecraft:sand`, 8/8 observed) and `nwu_frontier_terracotta_mill` (`minecraft:terracotta` -> `minecraft:red_sand`, 8/8 observed). All three were physically planned/built in the fresh Scenario A world with exact material consumption (205/205, 203/203, 237/237), observed `POWERED` with real Create millstone inventories, collected with `newfrontiers farm collect` into physical warehouse chest `870,74,699`, and verified after clean restart with empty millstone inventories and exactly one copy of each 8-item stack in that chest; the saved-Anvil whole-world inventory scan counts total flint=8, sand=8, red_sand=8. Full details and isolated-world disclosures are in `docs/SETTLEMENT_GENERATION_2_3.md`.
