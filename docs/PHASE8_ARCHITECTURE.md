# Phase 8 — Create Railway Integration Architecture

## Status

**Implemented boundary and state machine; real train/cargo delivery NOT VERIFIED.**

The subsystem discovers real Create state, associates real stations with New Frontiers waypoints,
registers real trains with reversible schedule ownership, stages physical packages from real
containers, and verifies destination package contents. It does not simulate trains, create track or
stations, or mark a delivery complete without physical destination evidence.

## Components

### `CreateRailwayAdapter`

Narrow interface over live Create state. Snapshots:

- `TrainSnapshot`: id, name, current station, navigation destination/active, schedule presence/state,
  conductor presence, carriage count, railway graph id, status.
- `StationSnapshot`: id, name, dimension, position, graph id, connected-port count, present train.
- `PortSnapshot`: station, port position, address, slot/package counts.
- `PackageSnapshot`: address, order id, physical contents.

Operations: schedule tag read/write, install a destination schedule, restore a captured schedule,
read/insert packages into station ports, read packages from train cargo, run Create's mail transfer,
and test train-at-station. All Create imports are confined to
`com.newfrontiers.railway.create.CreateRailwayAdapterImpl`; reflection is centralized because Create
is runtime-only.

### `RailwayStationService`

Persists associations between settlement/waypoint and a real Create station UUID. Validates:

- settlement and waypoint exist;
- real Create station exists;
- station dimension/position match the waypoint;
- no duplicate Create-station association;
- revalidation marks stale/missing stations `INVALID` rather than recreating them;
- unregister refuses when assignments/manifests still reference the station.

### `RailwayTrainService`

Registers real train UUIDs and persists a schedule ownership record:

- captures the original Create schedule NBT on registration;
- installs a destination schedule only for a train with a present conductor;
- records the installed schedule NBT;
- refuses to overwrite a schedule changed externally;
- release restores the original schedule only if the live schedule still equals the installed
  snapshot, otherwise it marks the train `UNAVAILABLE` and refuses to protect player data.

### `RailwayRouteService`

Validates an eligible logistics request against:

- source/destination waypoint station associations;
- real Create station existence;
- same real railway graph;
- connected package ports at both stations;
- active trade treaty/resource permission for cross-bloc transfers;
- an available registered train with a conductor, physically at the source station.

No geometric proximity is treated as connectivity. No route is valid without real stations and a
real train graph.

### `RailwayCargoService`

Physical package staging:

1. validate request and real source/destination stations;
2. require a real source `Container`;
3. count matching `ItemStack`s by `ItemResource` identity (including components);
4. extract exactly the requested quantity into physical stacks;
5. create a real Create package with destination station address and a stable order id;
6. insert it into a real connected station package port;
7. restore the source items if creation/insertion fails.

It never mutates abstract stock and never fabricates an item. Polling observes package location:

- source port → `RESERVED`;
- real train cargo → `LOADED`;
- real destination package port with matching contents → `DELIVERED`;
- package absent from all three → `RECOVERY_REQUIRED`.

### `RailwayDeliveryVerifier`

Requires the destination package to contain the exact requested resource quantity. Only then does it
advance the assignment through arrival/unloading/verification and call
`LogisticsService.recordPhysicalDelivery`, which updates the Phase 6 request. A schedule acceptance,
route plan, train arrival or missing source package is not delivery evidence.

### `RailwayDispatchService`

Creates assignments only when route prerequisites and actually loaded packages are present:

1. route assessment ready;
2. a staged cargo manifest for the request;
3. physical package observed on the real train;
4. Create schedule installed;
5. assignment `SCHEDULE_PENDING` → `IN_TRANSIT`.

Polling checks real train presence/station arrival and delegates to the delivery verifier. Cancellation
does not duplicate packages and attempts to release the train schedule.

### Scheduler

A unique bounded task polls at most four active assignments every 40 ticks. There is no per-tick
train scan, no chunk force-loading, no offline movement and no replacement train simulator.

## Data flow

```
Phase 6 request
  → route/station/train validation
  → real source Container
  → real Create package
  → real station package port
  → Create runMailTransfer / real train cargo
  → real destination station package port
  → package contents verification
  → Phase 6 request physical delivery record
```

## Explicit non-goals

- No track, station, train or package-port construction.
- No NPC conductor or NPC railway operator.
- No virtual train movement or arrival timer.
- No abstract stock delivery.
- No permanent chunk loading.
- No Phase 9 background simulation.
