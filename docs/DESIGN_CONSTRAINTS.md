# Design Constraints (Normative)

These constraints are **normative**. They may not be reinterpreted, weakened or silently replaced.
Changing any of them requires an explicit decision by the project owner and a new Design Bible
revision or ADR.

## 1. Platform

1. Minecraft Java Edition **1.21.1**.
2. **NeoForge 21.1.x**.
3. **Java 21**.
4. Gradle Wrapper (no reliance on a globally installed Gradle).
5. Must work on a dedicated server and in single-player (integrated server).

## 2. Independence

6. New Frontiers is an independent mod, not a fork of Millénaire.
7. No runtime or build dependency on Millénaire.
8. Create 6.0.10 is a **required** dependency of the supported project profile.
9. Kotlin for Forge 5.13.0 is **required** by the supported profile. Superb Warfare 0.8.9.2 is an
   **optional** Phase 10 military integration (safe absence fallback verified) and requires an online
   owner player when deployed. (Historical Phase 0-9 text describing SW as mandatory is superseded
   by Phase 10.)
10. New Frontiers is not supported as a standalone mod. Missing mandatory dependencies must produce a
    normal NeoForge dependency/loading error.

## 3. Autonomous infrastructure

11. Settlements autonomously evaluate needs, select projects, reserve resources, schedule work and
    build.
12. The player is **not** asked to approve ordinary or large construction projects.
13. Player influence is indirect (trade, supply, diplomacy, territory, conflict), not a permit gate.
14. Infrastructure includes buildings, roads, bridges, tunnels, stations and railway lines.

## 4. Railway transport is physical

15. Railway freight is carried **only by real Create trains**.
16. New Frontiers may plan networks, routes, stations, schedules, cargo requests and contracts.
17. New Frontiers may **not**:
    - create virtual or fake trains;
    - move rail cargo through simulation data without a Create train;
    - complete a freight contract because a calculated travel time elapsed;
    - treat an unloaded route as physically traversed.
18. If Create is absent, railway transport is unavailable. It is not replaced by an abstraction.
19. Railway cargo is considered delivered only after physical arrival and cargo transfer are observed.
20. Road caravans may be abstract while distant. Railway trains may not.

## 5. Simulation time

21. Simulation advances only while the Minecraft server is running and ticking.
22. On server stop: production, consumption, population change, trade, construction scheduling and
    transport simulation stop.
23. On restart there is **no offline progress and no catch-up** for the time the server was down.
24. Simulation intervals derive from in-game/server ticks, never from wall-clock time.

## 6. Hybrid simulation

25. A distinction is maintained between:
    - **active/physical simulation** (entities, block placement, combat, caravans, Create trains);
    - **background simulation** (population, balances, production, economy, diplomacy, planning,
      virtual road caravans).
26. Background simulation must never claim that a physical action happened when it did not.
27. Distant settlements do not require their chunks to be loaded.
28. Permanent chunk loading for settlements, NPCs, caravans or background economy is prohibited.
29. Chunk tickets are allowed only for bounded, short-lived, documented operations (for example a
    controlled construction site or a station interaction), and must be released.

## 7. Settlements and population

30. Every settlement has a stable persistent identifier, culture, political affiliation, population,
    economy, territory, buildings, infrastructure and event history.
31. Settlement state does not depend on a chunk being loaded.
32. An NPC has a stable identity; the Minecraft entity is a representation, not the storage of record.
33. Switching active/background modes must not duplicate or lose NPCs, items, cargo or construction
    work.
34. Not every resident runs full entity AI at all times.

## 8. Economy

35. The economy combines real Minecraft items with abstract accounting for distant settlements.
36. The model explicitly distinguishes:
    - physical stock in loaded storage;
    - reserved cargo;
    - virtual accounting stock of a distant settlement;
    - cargo in transit;
    - lost or inaccessible cargo.
37. Transfers between physical and abstract representations must be conservation-safe.
38. Production, consumption and price formulas are deterministic and testable.

## 9. Logistics

39. One universal waypoint network underlies roads and railways.
40. Waypoints store position, dimension, type, connections, allowed transport types, infrastructure
    state, owner and access restrictions.
41. Roads and railways are separate transport systems even though they share the graph.
42. Route planning is budgeted, incremental and cancellable; it must not stall the server tick.
43. Distant road caravans may be virtual and must reconcile without duplication when a player nears.

## 10. Diplomacy

44. Relations use the scale **-100 to +100**, with configurable thresholds.
45. Relations exist between player/settlement, settlement/settlement and bloc/bloc; cultural-branch
    relations may be added.
46. War requires defined causes, conditions, events and consequences. A random threshold crossing
    alone must not declare war.

## 11. Persistence and integrity

47. World state survives server restart, world save, chunk unload and player absence.
48. Save formats are versioned; migrations are explicit.
49. Partial writes must not corrupt the only copy of state.
50. Freight contracts and stock must remain consistent across restarts.
51. Active/background transitions must be idempotent with respect to items and NPCs.

## 12. Performance and scheduling

52. No per-tick update of every settlement.
53. No unbounded task queues.
54. No unlimited chunk loading.
55. No expensive world scans on the server thread.
56. No uncontrolled background threads touching Minecraft world state.
57. All world mutation occurs on the server thread.
58. Long operations are split into budgeted slices that can resume between ticks.
59. Performance targets are established by profiling, not asserted.

## 13. Integrations

60. Create, Kotlin for Forge and Superb Warfare 0.8.9.2 are required runtime dependencies for the
    Generation 2.6 profile (see updated dependency matrix), accessed through isolated runtime or
    reflection boundaries; missing or unsupported mandatory mods are rejected by NeoForge and the
    reflective Superb Warfare bridge fails closed with a diagnostic if its API is absent.
61. Integration boundaries remain isolated so version-specific adapter code can be replaced without
    contaminating generic construction or production code.
62. Missing mandatory mods produce a NeoForge dependency error; the mod does not provide an
    unsupported standalone fallback.
63. Integration capabilities are based on verified source/API evidence; no invented identifiers or
    methods.

## 14. Content and licensing

64. Content is data-driven where practical (JSON metadata plus `.nbt` structures).
65. Content formats are validated with clear diagnostics; invalid content must not silently corrupt
    the world.
66. No copied code, assets, structures, textures, models or sounds without a compatible licence.
67. Every third-party reference records its exact repository, version and licence.

## 15. Honesty

68. A feature is not "done" until the relevant behaviour has been tested.
69. Compilation is not a gameplay test.
70. Tests are reported as PASS, FAIL, BLOCKED or NOT VERIFIED, with the actual procedure and result.
