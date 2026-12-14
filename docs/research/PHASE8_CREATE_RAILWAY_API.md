# Phase 8 — Create 6.0.10 Railway API Research

**Artifact:** `run/mods/create-1.21.1-6.0.10.jar`
**Inspection:** `jar tf`, `javap -p/-c/-l`, Create source review, and live GameTest execution.
**Status:** real station, train assembly, schedule, physical cargo transfer and delivery **VERIFIED** in a Minecraft GameTest server world.

## 1. Integration boundary

Create is a runtime-only mandatory dependency and is not on the New Frontiers compile classpath. Every
Create class, field and method is accessed through
`com.newfrontiers.railway.create.CreateRailwayAdapterImpl` using centralized cached reflection. Missing
symbols fail closed. No other package imports Create.

## 2. Track and graph API

| Concern | Create 6.0.10 symbol |
|---|---|
| Railway manager | `Create.RAILWAYS` (`GlobalRailwayManager`) |
| Live trains | `GlobalRailwayManager.trains : Map<UUID, Train>` |
| Track graphs | `GlobalRailwayManager.trackNetworks : Map<UUID, TrackGraph>` |
| Graph nodes | `TrackGraph.getNodes()` → `Set<TrackNodeLocation>` |
| Node position | `TrackNodeLocation.getLocation()` → `Vec3` |
| Graph stations | `TrackGraph.getPoints(EdgePointType.STATION)` |
| Track block | `create:track[shape=xo|zo,waterlogged=false]` |
| Track graph update | `TrackPropagator.onRailAdded(LevelAccessor, BlockPos, BlockState)` |

A straight east-west track is placed as `create:track[shape=xo,waterlogged=false]`; north-south is
`shape=zo`. The track block schedules a server tick which propagates the graph. The adapter verifies a
real graph node near a position using `TrackGraph.getNodes()` and `TrackNodeLocation.getLocation()`
(not the raw doubled coordinates of the `Vec3i` base class).

## 3. Stations

| Concern | Symbol |
|---|---|
| Station block | `create:track_station` |
| Station block entity | `StationBlockEntity` |
| Station edge point | `GlobalStation` (from `StationBlockEntity.getStation()`) |
| Track target | `TrackTargetingBehaviour.targetTrack` (a **relative** offset from the station block) |
| Primary direction | `TrackTargetingBehaviour.targetDirection` (`POSITIVE` / `NEGATIVE`) |
| Edge point creation | `StationBlockEntity.tick()` → `edgePoint.tick()` → `createEdgePoint()` |
| Station name | `StationBlockEntity.updateName(String)` |
| Assembly info | `StationBlockEntity.refreshAssemblyInfo()` |
| Real assembly | `StationBlockEntity.assemble(UUID)` |

A station is only registered when its `edgePoint` has a valid track target and a server tick creates
the `GlobalStation` edge point. The target track is stored as `trackPosition - stationPosition`; setting
it to an absolute position silently points the station at the wrong place. The station edge point's
primary direction determines which graph node is considered the approach side; a station at a
dead-end can therefore be non-approachable from one direction. The working test uses a station block
adjacent to the track, `POSITIVE` for the source and `NEGATIVE` for a destination approached from the
west.

## 4. Train assembly

| Concern | Symbol |
|---|---|
| Carriage contraption | `CarriageContraption(Direction)` |
| Carriage assembly | `CarriageContraption.assemble(Level, BlockPos)` |
| Bogeys | `create:small_bogey[axis=x|z,waterlogged=false]` |
| Carriage body | `create:railway_casing` (Train Casing) or any glued blocks |
| Cargo container | `minecraft:barrel` / chest mounted in the carriage |
| Train controls | `create:controls[facing=...,open=false,virtual=false,waterlogged=false]` |
| Conductor | `create:blaze_burner[facing=...,blaze=kindled]` |
| Carriage glue | `SuperGlueEntity` spanning the carriage blocks |
| Train object | `Train(UUID, UUID, TrackGraph, List<Carriage>, List<Integer>, boolean, int)` |
| Train registration | `GlobalRailwayManager.addTrain(Train)` |

Critical findings from live assembly:

1. **The frontmost bogey must be at the station.** `StationBlockEntity.assemble` refuses with
   `train_assembly.frontmost_bogey_at_station` unless `bogeyLocations[0] == 0`. The first bogey is
   therefore placed at the first track position beyond the station, and the second bogey at least three
   positions later.
2. **A multi-block carriage needs real glue.** Create's contraption search only propagates through a
   bogey's sticky surfaces, explicit attachment checks, or Super Glue. Without a glue entity the search
   captures only the first adjacent block. A real `SuperGlueEntity` covering the carriage body makes the
   complete carriage assemble.
3. **Conductors are real block conductors.** A lit `create:blaze_burner` (`blaze=kindled`) is a valid
   conductor. `CarriageContraption.inControl` checks the block in front of the blaze for a Train Controls
   block facing back toward the conductor. A blaze between a forward-facing and a backward-facing
   controls block yields both forward and backward conductors and a double-ended train.
4. **The train must be able to face the destination.** A single-ended train whose leading point faces
   away from the destination cannot path to it. The working preset includes controls facing both
   directions, making `Train.doubleEnded` true and allowing navigation in either direction.
5. **A cargo container is required for package cargo.** `GlobalStation.runMailTransfer` inserts packages
   into `Carriage.storage.getAllItems()`. A carriage without a mounted container has no cargo slots, so
   the insertion fails silently. A barrel in the glued carriage provides real cargo capacity.

## 5. Schedules

| Concern | Symbol |
|---|---|
| Runtime | `Train.runtime` (`ScheduleRuntime`) |
| Install | `ScheduleRuntime.setSchedule(Schedule, boolean)` |
| Start instruction | `ScheduleRuntime.startCurrentInstruction(Level)` |
| Navigation start | `Navigation.startNavigation(DiscoveredPath)` |
| Serialization | `Schedule.write(Provider)` / `Schedule.fromTag(Provider, CompoundTag)` |
| Destination instruction | `DestinationInstruction`, text key `Text` |
| Matching | `GlobalStation.name.matches(filter)` on the train's graph |

Installing a schedule is not enough. The working flow calls `startCurrentInstruction(level)` and then
`Navigation.startNavigation(path)`. If the train cannot path to the destination, the path is null and
New Frontiers refuses to report the assignment as in transit.

## 6. Package ports

| Concern | Symbol |
|---|---|
| Station ports | `GlobalStation.connectedPorts : Map<BlockPos, GlobalPackagePort>` |
| Port block | `create:white_postbox` (or another package port) |
| Port address | `PackagePortBlockEntity.addressFilter` / `GlobalPackagePort.address` |
| Port inventory | `PackagePortBlockEntity.inventory` |
| Attach | `StationBlockEntity.attachPackagePort(PackagePortBlockEntity)` |
| Transfer | `GlobalStation.runMailTransfer()` |
| Package | `PackageItem.containing/addAddress/setOrder/getAddress/getOrderId/getContents` |

`runMailTransfer` is real physical transport:

- packages in a station port whose address does **not** match the port address are inserted into the
  train cargo;
- packages in train cargo whose address matches a connected port are inserted into that port's
  inventory.

The delivery test stages a real package of 4 stone into a source postbox, transfers it to the train,
runs the schedule, arrives at the destination, and verifies the destination postbox contains the same
package order and contents.

## 7. Version-specific risks

- Create exposes no stable public railway API; all access is internal and version-pinned to 6.0.10.
- The adapter validates symbols but must be revalidated against a different Create jar.
- Reflection is centralized and fail-closed.
- Automatic curve placement is not implemented; the physical builder supports straight axis-aligned
  track. Terrain planning still evaluates detours and reports them, but a diagonal detour is not
  physically buildable by the current builder.
- Chunk loading is never forced; unloaded construction stops and is retried.

## 8. Curved track placement (added after live verification)

Create's real curve flow is accessible without simulating a click:

1. TrackBlockItem.select(LevelAccessor, BlockPos start, Vec3 look, ItemStack) stores a TrackPlacement.ConnectingFrom data component on the track item.
2. TrackPlacement.tryConnect(Level, Player, BlockPos end, BlockState endState, ItemStack, boolean girder, boolean maximiseTurn) computes the curve from the stored start and places it.
3. The physical curve is a BezierConnection stored on the endpoint TrackBlockEntity objects, not a row of intermediate straight blocks.

A server-side ServerPlayer with creative abilities supplies the end look direction. The adapter calls the real methods and returns success only when PlacementInfo.valid is true. A required GameTest places a 90-degree curve and verifies both endpoint connection maps.

## 9. Multi-carriage assembly

Create assembles one carriage per pair of bogeys. Multiple glued carriage bodies along the station assembly track produce multiple Carriage objects in one genuine Train. The working 2-carriage test uses bogeys at local positions 1/6 (locomotive) and 9/14 (freight wagon), with a gap between the glue regions. Create reports both carriages and the train moves and carries cargo normally.

