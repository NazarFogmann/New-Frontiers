# Phase 4 — Known Limitations

## Functional limitations

1. **Only the NWU farm was built and operated.** The European, Chinese and Soviet definitions
   validate and are constructible in principle, but were not built or operated in a live world.
2. **The full crop chain is not implemented.** The farm processes wheat supplied to its input chest;
   there is no autonomous planting, growth or harvesting of crops around it.
3. **Cultural variants are material palettes and compatibility, not unique geometry.** North/South
   American share one NWU farm definition; Chinese and Soviet each have a distinct structure but no
   additional sub-variants.
4. **Worker assignment is administrative only.** `WorkerAssignment` persists NPC/project/role, but
   no NPC carries materials, pathfinds to a site or performs construction. No such claim is made.
5. **No construction refund on cancellation.** Already placed blocks remain; consumed materials are
   accounted for and not refunded.
6. **No rollback of partially built structures.** If a project is cancelled or permanently blocked,
   the already placed blocks stay in the world. There is no ownership-aware removal.
7. **The water source is placed as a fluid, not an item.** It is a narrow farm-specific step, not a
   general terrain/fluid editor. It is only placed into air/replaceable space.
8. **The planner is a small heuristic.** Housing → food/agriculture → storage → workshop →
   infrastructure with category caps. It is not a full economic or population simulation.
9. **No player-facing GUI.** Only permission-level-2 commands.
10. **No construction worker animations or visible worker entities.**
11. **No `.nbt`/Create schematic import.** Only original JSON blueprints. See
    `PHASE4_SCHEMATIC_PROVENANCE.md`.
12. **Only one settlement storage container is used** (nearest container to the settlement centre
    at planning time). There is no multi-container material search.
13. **No material quality/variant handling** beyond `ItemResource` components; buildings consume one
    item per block regardless of properties.
14. **No abstract stock bridge.** Construction does not read or write the Phase 2 ledger.
15. **Loading a Create world without Create can delete Create blocks.** During verification, the
    dedicated server was started without Create to test dependency gating; Create blocks in loaded
    chunks disappeared. This is a Minecraft/mod-data hazard, not New Frontiers fabricating or
    deleting items, but it means a Create save must be backed up and should not be loaded without
    Create if the structures must be preserved.
16. **Create can retain stale kinetic speed after a generator is removed.** A removed test motor left
    the network at speed 16 until the kinetic chain was rebuilt. `POWERED` therefore means “the
    millstone is rotating”, not “a valid water/fuel source exists”. Production still requires real
    output growth. This is Create behaviour, not a New Frontiers power simulation.
17. **Farms only tick while their chunk is loaded.** New Frontiers never force-loads chunks, so an
    unloaded farm stops producing and is not counted. The acceptance observation used a temporary
    admin forceload to keep the test chunk ticking; that ticket was removed afterwards.

## Verification limitations

1. **GameTests cover 5 core cases**, not the full 15-item brief. Invalid-site selection, dynamic
   chunk unloading, scheduler restart and Create operation are covered by unit tests or the
   dedicated-server run, or remain unverified.
2. **Client world rendering was confirmed by the owner**, not by an automated rendering assertion. The
   client loaded the schema 4 world with Create 6.0.10; the owner confirmed the house and farm blocks
   and a stationary wheel after the network reset.
3. **No automated client + Create operation assertion.** Create production was verified on a
   dedicated server, not through the client UI.
4. **No Phase 4 verification with Create + Superb Warfare + KFF together.**
5. **No large-scale performance profiling.** Budgets are enforced by configuration, not measured
   under load.
6. **No soak test** over long server uptimes or many concurrent projects.
7. **No test of a corrupted `.dat` file during an in-progress construction project.**
8. **No test of two projects sharing one chest concurrently** beyond the single-threaded per-block
   extraction model.

## Design limitations

1. `factionId` remains the persisted bloc field for Phase 3 compatibility; `blocId()` is the
   preferred accessor.
2. Building materials are derived only from placed blocks; tools, scaffolding, fuel and worker
   sustenance are not modelled.
3. Site selection avoids all project origins, including cancelled/terminal projects, so a cancelled
   site is not automatically reused.
4. The construction material source is the nearest `Container`; other inventory capabilities are
   used for farm output but not for the source search.
5. `CreateKineticProbe` uses reflection because Create has no stable public kinetic-speed API. A
   future Create version may change `getSpeed()`; the probe then reports unknown power rather than
   crashing.
6. A bad external building pack at startup publishes the valid subset as a fallback. This is
   deliberately different from a live reload, which keeps the previous complete registry.

## Explicitly out of scope in Phase 4

- Create train routing or virtual trains.
- Superb Warfare/combat/military systems.
- Diplomacy effects and warfare.
- Full NPC pathfinding/worker AI.
- Caravan logistics, global world simulation, offline progress.
- A complete trade system.
- A general structure editor or player building GUI.
- Arbitrary player-structure removal.
- Bulk scraping of CreateMod.com.
- Phase 5.
