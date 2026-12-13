# Phase 4 — Create Integration

## Target

- Minecraft 1.21.1
- NeoForge 21.1.268
- Create **6.0.10**
- Tested jar: `create-1.21.1-6.0.10.jar` (19,123,767 bytes), located in the local test cache and
  removed from `run/mods` after verification.

Create is optional. No Create class is a compile-time or runtime dependency of the core mod.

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

If Create is absent:

- the mod loads normally;
- ordinary (non-Create) buildings still plan, build and persist;
- Create definitions remain in the registry but are **dependency-blocked**:
  `building validate` reports every unregistered Create block/item;
- the planner skips `requires_create` definitions;
- explicit planning of a Create building is rejected with “requires Create, which is not installed”;
- existing farm records report `UNAVAILABLE`, and no production is invented.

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

With Create 6.0.10 installed:

- the mod detected `create 6.0.10`;
- `building validate newfrontiers:nwu_frontier_farm` → PASS;
- the NWU farm was planned, built in staged steps and completed with exact material consumption;
- real Create blocks were present;
- the farm record was created and survived restart;
- **autonomous survival power was verified**: the executor placed the `minecraft:water` source at the
  farm's `water_source_offset`; the water wheel reported FlowScore `-1` and speed `-8`, and the
  millstone reported speed `-8` — no creative motor;
- **physical input was verified**: the blueprint placed the hopper and input chest; 16 wheat in the
  input chest was moved by the hopper into the millstone, producing real `create:wheat_flour`;
- `farm inspect` reported `OPERATIONAL` and measured `{create:wheat_flour=2}`;
- `farm collect` moved exactly 2 real flour items into the settlement chest; the millstone output
  became empty and the abstract stock ledger remained empty;
- the farm record and monitoring recovered after restart.

**Additional test-rig evidence:** before the water source was implemented, a creative motor drove the
same millstone at speed 16 and produced flour/seeds. That proved the kinetic and monitoring path
independently. The creative motor is not part of the farm definition and is not a survival claim.

Not verified:

- construction and operation of the European, Chinese and Soviet farms in a live world;
- a full crop-planting/harvesting chain around the input chest;
- client + Create operation beyond world load and the owner's visual check.

These are recorded as NOT VERIFIED, not PASS.
