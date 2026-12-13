# Phase 8 Final Report — Create Railway Integration

## Status

**PARTIALLY COMPLETE**

The railway integration boundary, persistence, station/train association, schedule ownership,
dispatcher state machine, physical package staging from real containers, Create mail-transfer polling
and destination-content delivery verification are implemented. A complete real Create train cargo
delivery was **not** demonstrated in this environment.

## Starting repository state

- Repository: `E:\New Frontiers`
- Branch: `main`
- Starting HEAD: `d0cdd576a46c3e16c065a68b73956be85af1ee0c`
- Starting tag: `phase-7-final` → `d0cdd57`
- Working tree: clean
- Phase 7 bundle SHA-256: `EE672653A66E1B28CCE7E83A618A8B3D9CFBF184A8D5DFEDDF995C21BB99B8AF`

## Implementation

### Create adapter

`CreateRailwayAdapterImpl` is the only package that touches Create 6.0.10. Because Create is a
runtime-only dependency and not on the compile classpath, all class/field/method access is centralized
reflection with fail-closed behavior. It resolves:

- `Create.RAILWAYS.trains` and `trackNetworks`;
- `TrackGraph.getPoints(EdgePointType.STATION)`;
- real station UUID/name/dimension/position and connected package ports;
- train id/name/current station/navigation/graph/carriages/status/conductor;
- `ScheduleRuntime` schedule NBT and install/restore operations;
- `GlobalStation.runMailTransfer` and package items/inventories.

### Persistent model

Schema 8 adds:

- `RailwayStation`: settlement/waypoint ↔ real Create station association.
- `RailwayTrain`: real train UUID, schedule ownership and original/installed schedule NBT.
- `CargoManifest`: item identity, requested/reserved/loaded/delivered quantities, package address/order.
- `RailwayAssignment`: request/train/stations/manifest dispatcher state.

### Services

- `RailwayStationService`: register/validate/unregister real station associations.
- `RailwayTrainService`: register/release/validate trains and protect player schedules.
- `RailwayRouteService`: real graph/ports/trade/train readiness.
- `RailwayCargoService`: extract real items from a source `Container`, create a real Create package,
  insert it into a real station package port, poll package location and verify destination contents.
- `RailwayDeliveryVerifier`: only verified destination package contents update the Phase 6 request.
- `RailwayDispatchService`: bounded assignment lifecycle and cancellation.
- `RailwayService`: lifecycle facade and bounded polling.

### Commands

`/newfrontiers railway train|station|route|dispatch|cargo|reconcile …` with permission level 2.
Unknown objects, stale Create identities, schedule conflicts and missing physical evidence are
rejected.

## Create API research

See `docs/research/PHASE8_CREATE_RAILWAY_API.md`. Key findings:

- Create has no stable public railway API; the adapter is version-pinned and isolated.
- Trains are logical persisted objects; carriage entities may be absent in unloaded areas.
- Schedules are persisted NBT and can be captured/restored.
- Normal schedule execution requires a present conductor; the integration refuses otherwise.
- Stations are track-graph edge points with package-port associations.
- `GlobalStation.runMailTransfer` genuinely moves packages between station ports and train cargo.
- Create train/track/station creation is not a supported public operation.

## Physical railway verification

**NOT VERIFIED / BLOCKED.**

The available test world has no player-built Create track, station, assembled train or package ports.
The integration deliberately does not fabricate or auto-assemble a train/track. Therefore the required
real scenario could not be executed:

- no real source/destination station;
- no real connected track;
- no real train or conductor;
- no real schedule execution;
- no real Create mail transfer;
- no real destination package/inventory evidence.

A fake adapter GameTest validates the container/cargo/state-machine boundary only and is not evidence
of real train movement or delivery.

## Cargo accounting

The code distinguishes requested, reserved, physically loaded and verified delivered quantities. The
manifest state machine is persistent and explicit. No abstract stock is mutated and no item is
fabricated. Final delivery requires matching destination package contents and quantity.

## Persistence and recovery

Schema 7 → 8 migration is implemented with backup, preservation of all previous records, quarantine
for malformed/unknown records and future-schema read-only behavior. Real migration was exercised on
the Phase 7 world and client copy.

Known crash-window limitations are documented in `docs/PHASE8_PERSISTENCE.md`; unrecoverable source
extraction/package-insertion windows are represented as recovery limitations, never as delivery.

## Verification matrix

| Category | Result | Evidence |
|---|---|---|
| Build | PASS | `phase8_build.log` |
| Unit tests | PASS — 294, 0 failures | `phase8_test.log` |
| GameTests | PASS — 29/29 | `phase8_gametest.log` |
| Dedicated server startup | PASS | `phase8_server.log` |
| Schema 7 → 8 migration | PASS | server/client logs |
| Create train discovery | PASS — zero in test world | `phase8_railway_runtime.log` |
| Create station discovery | PASS — zero in test world | runtime log |
| Unknown train/station rejection | PASS | runtime log |
| Station/waypoint association | PASS — unit with fake adapter | unit tests |
| Schedule ownership/restore | PASS — unit with fake adapter | unit tests |
| Physical container extraction | PASS — GameTest with real chest + fake port | GameTest |
| Real Create package creation | PASS | GameTest bridge |
| Real train movement | NOT VERIFIED | no train |
| Real physical loading/unloading | NOT VERIFIED | no train |
| End-to-end physical delivery | NOT VERIFIED | no train |
| Restart persistence | PASS for schema/load; NOT VERIFIED during real transit | server/client |
| Client startup | PASS | `phase8_client.log`, `phase8_client_current.log` |
| Phase 0–7 regression | PASS | full unit/GameTests, server logs |
| Clean clone | verified after this commit | — |

## Known limitations

- No complete real train cargo delivery; Phase 8 remains open.
- No automatic track/station/train construction.
- No NPC conductor or visible railway worker.
- No virtual train or simulated arrival.
- No live player schedule modification scenario.
- No restart-during-transit scenario.
- Create reflection is version-specific to 6.0.10.
- Package transfer is polled, not event-driven.
- Unrecoverable source extraction/package insertion crash windows can lose items; they are never
  reported as delivered.

## Release metadata

- Starting HEAD: `d0cdd576a46c3e16c065a68b73956be85af1ee0c`
- Implementation/evidence commit: `fa6cff5d8ba4f256a9cc9d5712216158bb625c95` plus documentation/evidence commit
- Final tag: **`phase-8-partial`** (annotated preservation tag). **`phase-8-final` is withheld**
  because the phase is not COMPLETE.
- Bundle: `E:\New Frontiers Backups\phase8\newfrontiers-phase8.bundle` (partial preservation bundle;
  exact size/SHA-256 recorded in the final response).
- Clean clone: verified after this commit.

## Next phase

**Phase 9 must not begin.** A real player-built Create railway/train must be supplied and the complete
physical package delivery scenario executed before Phase 8 can be marked COMPLETE.
