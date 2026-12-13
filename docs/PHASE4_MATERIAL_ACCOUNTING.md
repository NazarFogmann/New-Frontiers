# Phase 4 — Material Accounting

## Principle

Abstract stock is **not** physical stock. Phase 4 never debits the Phase 2 ledger and then creates
blocks, never generates `ItemStack`s from ledger quantities and never credits stock because a
building exists.

Construction consumes real items from a real inventory. The Phase 2 physical/abstract bridge remains
unimplemented and is not used here.

## Authoritative source

A project stores a `storagePos`. During planning, `ConstructionService.findStorage` performs a
bounded 17×5×17 search around the settlement centre for a loaded block entity that implements
`Container` with at least one slot. The nearest container is persisted.

If no container exists:

- the project is still created;
- its status is `WAITING_FOR_MATERIALS`;
- the message instructs the operator to place a container near the settlement centre;
- the site is not modified.

The adapter order at runtime is:

1. vanilla `Container` (`ContainerMaterialStore`);
2. NeoForge `Capabilities.ItemHandler.BLOCK` (`ItemHandlerMaterialStore`);
3. otherwise no store and the project waits.

No optional-mod class is referenced by either adapter.

## Required quantity

`BuildingDefinitionLoader` derives the required map from the blueprint:

- air and fluid operations → 0;
- every other block → 1 item of the block id (properties stripped).

A declared `materials` object is accepted only if it exactly equals the derived map. This prevents a
definition from hiding block costs.

## Extraction, placement and rollback

Per target block, on the server thread:

1. If the world already matches the block id, increment progress without extracting.
2. Resolve the material store from the persisted position.
3. `extract(item, 1)`; the return value is the number actually removed.
4. If 0 removed → `WAITING_FOR_MATERIALS`, no block placed.
5. Place the parsed block state.
6. If placement fails → `insert(item, 1)` to refund; if the refund fails the error is logged.
7. On success → add 1 to `consumedMaterials` and persist progress immediately.

There is no persisted "reserved" pool. Reservation is the single per-block extraction operation,
which is atomic on the server thread. This avoids the hard problem of persisting an in-flight
reservation across a crash.

## Duplication and loss analysis

| Scenario | Behaviour |
|---|---|
| Insufficient materials | No placement; project waits; no fabricated items |
| Extraction short | Any partial extraction is re-inserted |
| Placement fails | Extracted item is re-inserted; project pauses |
| Crash after extraction, before placement | Smallest unavoidable window; item may be lost; no duplication |
| Crash after placement, before progress save | Progress saved after every block, so window is minimal |
| Restart with block already placed | Block id match advances progress without consuming again |
| Repeated reconciliation | Completed projects are terminal and do nothing |
| Inventory disappears | Store is unavailable → project waits |
| Inventory inaccessible/unloaded | Chunk check fails → project waits |
| Cancellation | Already placed blocks remain; consumed map remains truthful |
| Duplicate task execution | Scheduler uses one unique key; terminal check prevents rework |

The acceptance run demonstrated:

- required `212 oak_planks + 6 glass`;
- at interruption: 130/220 blocks, consumed `122 oak_planks + 6 glass`;
- after restart and completion: consumed exactly `212 oak_planks + 6 glass`;
- final chest: `Items: []`.

The small difference between block count and consumed count at 130/220 is expected: door/window air
operations and already-matching blocks consume no item.

## What is not claimed

- No physical-to-abstract stock credit occurs.
- No items are returned to the Phase 2 ledger.
- No material is refunded on cancellation.
- No automatic material delivery by NPCs.
- No transaction journal for construction materials beyond the persisted required/consumed maps.

## Tests

`ProjectExecutorTest` covers:

- exact consumption to completion;
- insufficient materials;
- restart/idempotent matching;
- inaccessible store;
- failed placement refund;
- unloaded chunk;
- missing definition;
- cancelled project;
- completed project idempotency.

## Commands

`/newfrontiers construction inspect <uuid>` prints required and consumed maps. There is no command
that adds materials to a project directly; materials must exist in the real container.
