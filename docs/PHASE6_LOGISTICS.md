# Phase 6 — Waypoint & Logistics Core

**Status:** COMPLETE for the Phase 6 scope.
**Schema:** 6 (`5 → 6` migration).
**Dependencies:** Create 6.0.10, Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0 (all required).

Phase 6 implements a persistent, transport-independent logical logistics foundation: waypoints,
network connections, deterministic route planning, logistics requests with an explicit state
machine, and an adapter boundary for future physical transport.

It does **not** move cargo, reserve physical inventory, spawn vehicles, create roads or railways,
call Create, run NPC logistics AI, or build infrastructure.

---

## 1. Scope and non-goals

Implemented:

- persistent waypoint registry;
- persistent transport-independent network graph with directed and bidirectional edges;
- deterministic Dijkstra route planning with mode filtering and bounded search;
- persistent logistics requests with requested/reserved/dispatched/delivered/remaining quantities;
- validated logistics lifecycle and bounded expiry;
- explicit transport adapter boundary with no default adapter;
- schema 6 with a real 5 → 6 migration and backup;
- administrative commands with permission level 2;
- unit tests, GameTests, dedicated-server and client verification.

Not implemented in Phase 6:

| Exclusion | Planned phase |
|---|---|
| Physical cargo transfer, caravans | Phase 7 / later |
| Autonomous road/bridge/station construction | Phase 7 |
| Create railway adapter, real trains | Phase 8 |
| Background optimisation of the graph | Phase 9 |
| Superb Warfare combat interaction | Phase 10 |
| NPC logistics AI, world expansion | Phase 11 |
| Player-facing logistics GUI | Not scheduled |
| Cross-dimension physical routing | Not scheduled |
| Automatic waypoints for existing settlements | Not scheduled; explicit command only |

---

## 2. Waypoint model

`com.newfrontiers.logistics.Waypoint` is an immutable persisted record:

| Field | Meaning |
|---|---|
| `id` | stable UUID |
| `name` | human-readable name, 1–64 characters, no control characters or edge whitespace |
| `dimension` | `ResourceKey<Level>` |
| `position` | `BlockPos` with logical sanity bounds (Y −2048..2048, horizontal ±30,000,000) |
| `settlementId` | optional existing settlement UUID |
| `category` | logical role |
| `enabled` | enable/disable flag |
| `createdTick`, `modifiedTick` | server game ticks |
| `note` | optional text, at most 256 characters |

Categories are intent labels only:

```
SETTLEMENT_CENTER, STORAGE, PRODUCTION, CONSTRUCTION_SITE, TRANSPORT_INTERCHANGE, GENERIC
```

A waypoint never creates blocks, block entities, inventories, stations, roads, railways, vehicles or
chunk tickets. A `STORAGE` waypoint does not prove that a chest exists, and a
`TRANSPORT_INTERCHANGE` waypoint does not prove that a station exists.

### Validation and duplicates

- identifiers and names are validated before acceptance;
- a non-null settlement reference must resolve in the current world data;
- a duplicate logical identity is rejected: same dimension, position, category and settlement
  reference (including “no settlement”);
- the same position with a different category or settlement is allowed;
- malformed persisted records are quarantined, never silently repaired;
- a waypoint referencing an unknown settlement on load is quarantined.

### Removal and dependent records

Removal is rejected while any of the following still references the waypoint:

- any network connection (enabled or disabled);
- any non-terminal logistics request.

Terminal logistics requests (delivered, cancelled, failed) are historical. They are removed with the
waypoint so that a later reload cannot quarantine them as broken references. Deleting a settlement
cascades to its waypoints, then to connections that used them and to requests that referenced them.

No automatic waypoints are created for existing settlements; operators create them explicitly.

---

## 3. Network graph

`com.newfrontiers.logistics.NetworkConnection` is an immutable persisted edge:

| Field | Meaning |
|---|---|
| `id` | stable UUID |
| `source`, `destination` | existing waypoint UUIDs |
| `mode` | namespaced logical transport mode, e.g. `newfrontiers:road` |
| `bidirectional` | explicit direction model |
| `enabled` | enable/disable flag |
| `cost` | finite, > 0, used by route planning |
| `capacity` | optional, 0 means unspecified |
| `travelTimeTicks` | optional, 0 means unknown |
| `restrictions` | optional text metadata |
| `createdTick` | server game tick |

Built-in mode labels are `newfrontiers:road`, `newfrontiers:rail`, `newfrontiers:river`,
`newfrontiers:air` and `newfrontiers:abstract`. Any syntactically valid namespaced identifier is
accepted; labels do not imply physical capability.

### Direction

- `bidirectional=true`: the same edge UUID traverses `source → destination` and
  `destination → source`;
- `bidirectional=false`: only `source → destination` traverses;
- opposite directed edges are distinct and allowed.

### Validation

- both endpoints exist and differ;
- no self-connections;
- mode is non-null;
- cost is finite and strictly positive;
- capacity and travel time are non-negative;
- restrictions are bounded and contain no control characters;
- duplicate identity is rejected: same canonical endpoints, direction semantics and mode;
- cross-dimension connections are rejected in Phase 6 because no current transport integration can
  service them;
- endpoints need not be enabled at registration time; planning filters disabled endpoints.

Registering an edge never creates a road, railway, bridge, station or vehicle.

### Removal

Disconnecting is rejected while a non-terminal logistics request holds a route snapshot that
traverses the connection. Cancel or replan the request first. Historical/terminal snapshots do not
block removal.

---

## 4. Route planning

`RoutePlanner` implements Dijkstra over the persisted graph.

- Non-negative edge costs only.
- `RouteOptions` filters allowed modes; an empty mode set means all modes.
- Disabled waypoints and connections are excluded by default.
- `maxHops` defaults to 1024 and is capped at 100,000.
- Cycles are handled by distance relaxation and a reconstruction cycle guard.
- Equal-cost paths are deterministic: queue order uses `(cost, hop count, waypoint UUID, edge UUID)`
  and adjacency lists are sorted by `(edge cost, destination UUID, edge UUID)`.
- Planning is read-only: no chunk load, entity creation/movement, item teleport, inventory change,
  capacity reservation, chunk ticket or force-load.

`RoutePlan` statuses:

```
FOUND, UNREACHABLE, INVALID_ENDPOINT, DISABLED_ENDPOINT
```

A found plan contains ordered waypoint UUIDs, ordered connection UUIDs, total cost, modes used and
restrictions. Travel time is reported only when every traversed edge supplied a positive estimate;
otherwise `estimatedTravelTime()` is empty. A zero-edge same-origin plan is complete with 0 travel
time.

Logical cost is not Minecraft travel time. Physical travel time requires a future adapter.

---

## 5. Logistics requests

`LogisticsRequest` fields:

| Field | Meaning |
|---|---|
| `id` | stable UUID |
| `sourceWaypoint`, `destinationWaypoint` | existing, distinct waypoints |
| `resource` | existing `ItemResource` (item id + DataComponentPatch) |
| `requestedQuantity` | desired quantity, > 0 |
| `reservedQuantity` | logical reservation only |
| `dispatchedQuantity` | logical dispatched count |
| `deliveredQuantity` | verified delivered count |
| `requesterId` | settlement/system identity string |
| `createdTick`, `updatedTick` | server game ticks |
| `status` | explicit lifecycle |
| `priority` | −1000..1000 |
| `expiresTick` | 0 = never |
| `route` | optional `RouteSnapshot` |
| `note` | optional text |

Quantities are validated: `0 ≤ reserved ≤ requested`, `0 ≤ dispatched ≤ requested`,
`0 ≤ delivered ≤ dispatched`, and `remaining = requested − delivered`.

### State machine

```
PENDING ─────────────► ROUTE_AVAILABLE ─────► WAITING_FOR_CAPACITY
   │                        │                          │
   │                        ├──────────────► IN_TRANSIT ◄──┐
   │                        │                    │          │
   │                        │                    ▼          │
   │                        │             PARTIALLY_DELIVERED
   │                        │                    │          │
   │                        │                    ▼          │
   │                        └──────────────► DELIVERED ◄────┘
   │
   ├──────────────► CANCELLED
   └──────────────► FAILED
```

- Terminal: `DELIVERED`, `CANCELLED`, `FAILED`.
- `ROUTE_AVAILABLE`, `WAITING_FOR_CAPACITY`, `IN_TRANSIT`, `PARTIALLY_DELIVERED` and `DELIVERED`
  require a route snapshot.
- `DELIVERED` requires `delivered == requested`.
- `PARTIALLY_DELIVERED` requires `0 < delivered < requested`.
- Invalid transitions throw.
- `withProgress` derives `IN_TRANSIT` / `PARTIALLY_DELIVERED` / `DELIVERED` from actual counts; it is
  for a future transport adapter, not for commands.

### Planning behaviour

`LogisticsService.plan`:

- validates the request and endpoints;
- runs the deterministic planner;
- on success stores a `RouteSnapshot` and moves to `ROUTE_AVAILABLE`;
- on unreachable/invalid/disabled endpoints leaves the request in its current state and returns a
  failed `PlanResult` so it can be retried;
- repeated identical planning is idempotent and does not create new records;
- never changes stock, inventory, reservations or delivery counts.

A route is not a shipment. A shipment is not a delivery. A logical reservation is not a physical
inventory reservation. Phase 6 never reports delivery.

### Expiry

Non-terminal requests with a due `expiresTick` become `FAILED` in a bounded scheduler pass
(every 200 ticks, at most 32 per pass, scheduled uniquely).

---

## 6. Transport adapter boundary

`com.newfrontiers.logistics.transport.TransportAdapter` defines the only extension point:

| Method | Purpose |
|---|---|
| `adapterId()` | stable adapter id |
| `supportedModes()` | modes the adapter can genuinely service |
| `validate(RoutePlan)` | physical serviceability check |
| `capacity(mode, source, destination)` | capacity only when genuinely known |
| `submit(Operation)` | submit a physical operation (default: unsupported) |
| `progress(operationId)` | report progress (default: unknown) |
| `evidence(operationId)` | verified delivery evidence (default: none) |

`TransportAdapterRegistry` is empty at startup. There is no fake Create adapter, no virtual train and
no simulated cargo movement. Create railway integration belongs to Phase 8.

The core imports no Create, Superb Warfare or transport implementation classes.

---

## 7. Persistence and schema 6

Schema 6 adds three lists to the overworld `newfrontiers_world` SavedData:

```
waypoints:          Map<UUID, Waypoint>
networkConnections: Map<UUID, NetworkConnection>
logisticsRequests:  Map<UUID, LogisticsRequest>
```

Migration `5 → 6` is a pure NBT transform that adds empty lists and preserves every earlier record:

- settlements, NPCs, economies, stock, reservations, transactions, production rules;
- bloc/culture references and diplomacy relations;
- reputation, agreements, trade treaties, conflicts, alliances, diplomatic history;
- construction projects, buildings, farms, workers;
- quarantine records.

Load behaviour:

1. Future schemas remain read-only and are never downgraded.
2. Missing phase-specific lists are tolerated for older accepted schemas via migration.
3. Malformed waypoint/connection/request records are quarantined individually.
4. Duplicate IDs and duplicate logical identities are quarantined.
5. Connections with unknown endpoints or cross-dimension endpoints are quarantined.
6. Requests with unknown endpoints are quarantined.
7. A migrated registry writes a timestamped `.schema-5.bak-*` backup before the first save; backup
   failure blocks writes.
8. Migration is idempotent and safe against repeated loading.

Verified migration backups:

- `run/phase4c/data/newfrontiers_world.dat.schema-5.bak-1797195903371` (real Phase 5 world, 4
  settlements and 4 Phase 4 farms preserved);
- `run/saves/phase6-client-migrate/data/newfrontiers_world.dat.schema-5.bak-1797196081895`
  (client migration).

---

## 8. Commands

All commands require permission level 2.

```
/newfrontiers waypoint create <name> <category> [settlement]
/newfrontiers waypoint list
/newfrontiers waypoint inspect <id>
/newfrontiers waypoint update <id> <name> <category>
/newfrontiers waypoint enable <id>
/newfrontiers waypoint disable <id>
/newfrontiers waypoint remove <id>

/newfrontiers network connect <source> <destination> <mode> <cost> [bidirectional]
/newfrontiers network disconnect <id>
/newfrontiers network list
/newfrontiers network inspect <id>
/newfrontiers network enable <id>
/newfrontiers network disable <id>

/newfrontiers route find <source> <destination> [mode]
/newfrontiers route inspect <source> <destination> [mode]

/newfrontiers logistics create <source> <destination> <item> <quantity> [priority]
/newfrontiers logistics list
/newfrontiers logistics inspect <id>
/newfrontiers logistics plan <id> [mode]
/newfrontiers logistics cancel <id>
```

`waypoint create` uses the command source's dimension and position; use vanilla
`/execute positioned <x> <y> <z> run ...` to place it explicitly.

The command tree deliberately has no `dispatch`, `deliver` or `complete` operation. Only a future
adapter can report verified delivery.

---

## 9. Integration boundaries

- **Settlements:** waypoints may reference an existing settlement UUID; settlement identity is never
  changed. Deleting a settlement cascades its logical waypoints.
- **Economy:** requests use `ItemResource`; no ledger or inventory is touched.
- **Diplomacy:** no relation, reputation, agreement or conflict controls physical transport in
  Phase 6. There is no automatic diplomacy gate on the logical graph.
- **Scheduler:** only the bounded expiry pass is scheduled; route planning is never run per tick.
- **Construction / farms:** untouched; schema 6 preserves their records.
- **Create / Superb Warfare:** classes are not referenced by this core.

---

## 10. Performance observations

Synthetic tests (Windows, this machine, test JVM):

- 2,000 waypoints / 1,999-edge chain: shortest route **11 ms**;
- 100 planned requests over that 2,000-waypoint graph: **131 ms**;
- 1,500-waypoint chain: **1 ms**;
- 500 expiring requests: at most **32** processed per pass, 16 passes.

These are functional scale observations, not a soak test, not a server-tick profiling claim and not
evidence of readiness for very large networks. Planning recomputes adjacency per call by design; no
cache invalidation risk is introduced.

---

## 11. Testing

- Unit tests: **232 tests, 0 failures** (57 new Phase 6 tests).
- GameTests: **17/17 required tests passed** (6 new Phase 6 tests).
- Dedicated server: schema 6 startup, commands, restart persistence.
- Client: schema 5 → 6 migration and schema 6 load with phase 6 data.
- Regression: settlements, construction, farms, diplomacy preserved.

See `PHASE6_TEST_MATRIX.md` and `docs/evidence/phase6_*.log`.

---

## 12. API usage

```java
NewFrontiersWorldData data = settlements.worldData();
WaypointService waypoints = WaypointService.load(settlements);
NetworkService network = NetworkService.load(settlements);
RouteService routes = RouteService.load(settlements);
LogisticsService logistics = LogisticsService.load(settlements)
        .withClock(() -> server.overworld().getGameTime());

Waypoint storage = waypoints.create("Granary", Level.OVERWORLD, pos, settlementId,
        WaypointCategory.STORAGE, tick);
Waypoint factory = waypoints.create("Workshop", Level.OVERWORLD, otherPos, settlementId,
        WaypointCategory.PRODUCTION, tick);

network.connect(storage.id(), factory.id(), TransportModes.ROAD, 10.0, 0, 0L, true, "", tick);

RoutePlan plan = routes.plan(storage.id(), factory.id(), RouteOptions.all());
if (plan.isFound()) {
    long estimate = plan.estimatedTravelTime().orElse(-1L); // -1 = unavailable, not fabricated
}

LogisticsRequest request = logistics.create(storage.id(), factory.id(),
        ItemResource.of(ResourceLocation.parse("minecraft:wheat")), 24,
        "settlement:" + settlementId);
logistics.plan(request.id()); // ROUTE_AVAILABLE only
```

A future adapter registers through `TransportAdapterRegistry` and is the only component allowed to
submit operations or return verified delivery evidence.

---

## 13. Known limitations

- No physical cargo transport, inventory movement, stock transfer, caravan, train or vehicle.
- No Create railway integration or Create class reference.
- No NPC logistics AI.
- No autonomous infrastructure construction.
- No capacity reservation or delivery confirmation.
- No diplomacy-driven transport gating.
- No player-facing GUI.
- Cross-dimension connections are rejected rather than modelled as unsupported edges.
- Waypoint position cannot be edited after creation; create a new waypoint and migrate dependants
  explicitly.
- Capacity and travel-time metadata can be set through the API but not through commands.
- Route snapshots become stale when the network changes; replanning is explicit.
- Expiry runs only while the server is active.
- Default hop limit is 1024; larger paths require explicit `RouteOptions`.
- Settlement deletion cascades logical records; it does not preserve orphan waypoints.
- No soak test or large-scale profiling claim.

Physical transport is explicitly outside Phase 6.
