# Phase 8 — Create 6.0.10 Railway API Research

**Artifact:** `run/mods/create-1.21.1-6.0.10.jar` (Create 6.0.10 for Minecraft 1.21.1)
**Inspection method:** `jar tf` + `javap` against the installed jar.
**Status:** integration boundary implemented; real end-to-end train delivery **NOT VERIFIED**.

## 1. API surface actually used

All Create references are confined to `com.newfrontiers.railway.create.CreateRailwayAdapterImpl`.
Create is a runtime-only dependency and is not on the project compile classpath, so the adapter uses
centralized reflection with explicit class/field/method names. Missing classes or methods fail closed;
no Create class is loaded from the core package.

| Concern | Create 6.0.10 symbol | Classification |
|---|---|---|
| Railway manager | `com.simibubi.create.Create.RAILWAYS` (`GlobalRailwayManager`) | internal/stable-enough singleton |
| Trains | `GlobalRailwayManager.trains : Map<UUID, Train>` | internal |
| Track graphs | `GlobalRailwayManager.trackNetworks : Map<UUID, TrackGraph>` | internal |
| Stations | `TrackGraph.getPoints(EdgePointType.STATION)` → `Collection<GlobalStation>` | internal |
| Station identity | `GlobalStation.id`, `name`, `blockEntityDimension`, `blockEntityPos` | internal persisted edge-point fields |
| Station ports | `GlobalStation.connectedPorts : Map<BlockPos, GlobalPackagePort>` | internal |
| Train identity | `Train.id`, `name` | internal persisted fields |
| Train graph | `Train.graph` / `TrackGraph.id` | internal |
| Train position/route | `Train.getCurrentStation()`, `Train.navigation.destination`, `Navigation.isActive()` | internal |
| Train schedule | `Train.runtime`, `ScheduleRuntime.getSchedule/setSchedule/discardSchedule` | internal |
| Schedule serialization | `Schedule.write(HolderLookup.Provider)`, `Schedule.fromTag(provider, tag)` | internal but durable NBT |
| Destination instruction | `DestinationInstruction` + inherited `ScheduleDataEntry.setData(provider, tag)` | internal; text key `Text` |
| Schedule entry | `ScheduleEntry(ScheduleInstruction, List<List<ScheduleWaitCondition>>)` | internal |
| Schedule | `Schedule(List<ScheduleEntry>, boolean cyclic, int savedProgress)` | internal |
| Conductor state | `Train.hasForwardConductor()`, `hasBackwardConductor()` | internal |
| Package item | `PackageItem.containing(List<ItemStack>)`, `addAddress`, `setOrder`, `getAddress`, `getOrderId`, `getContents`, `isPackage` | internal |
| Package port | `GlobalStation.connectedPorts`, `GlobalPackagePort.offlineBuffer`, `PackagePortBlockEntity.inventory` | internal |
| Package transfer | `GlobalStation.runMailTransfer()` | internal |
| Station assembly | `StationBlockEntity.assemble(UUID)` | internal, not used |

## 2. Important observed behavior

- Trains are logical objects in `Create.RAILWAYS.trains`; carriage entities may be absent in unloaded
  areas. The logical Train and graph persist independently.
- `ScheduleRuntime.setSchedule` installs a schedule. `Schedule` is persisted as NBT via
  `write(Provider)`. Ownership restoration is possible using a stored NBT snapshot.
- A train schedule requires a present conductor in the normal Create flow
  (`DestinationInstruction.start` reports a missing conductor and stops). New Frontiers therefore
  refuses to install a schedule on a train without a present conductor; it does not fake one.
- Stations are edge points inside track graphs, not a separate station registry. A station's real
  identity is `GlobalStation.id`; its physical block position/dimension are persisted on the
  edge point.
- `GlobalStation.connectedPorts` contains the real package ports attached to a station. Each
  `GlobalPackagePort` has an address and an offline buffer; a live Postbox/Frogport has a real
  inventory.
- `GlobalStation.runMailTransfer` is Create's real package transfer:
  - packages in a connected port whose address does **not** match the port are inserted into the
    train's carriage cargo;
  - packages in the train cargo whose address matches a connected port are inserted into that
    port's inventory.
  This is a genuine physical-item transfer mechanism, not an abstract stock operation.
- Package identity is preserved by `PackageItem` contents and order data. `PackageItem.setOrder`
  can attach a stable order id for manifest matching.

## 3. Selected integration strategy

1. Discover real trains/stations from live Create state, never invent IDs.
2. Associate real station UUIDs with New Frontiers waypoints and validate station position/dimension.
3. Register real train UUIDs and snapshot their original schedule before any modification.
4. Use Create's package ports and `runMailTransfer` for physical cargo; create packages from real
   source `Container` contents.
5. Install a Create destination schedule only when a real train has a present conductor and the
   source/destination stations are on the same track graph.
6. Poll actual train/station/package state on a bounded server scheduler. Only verified destination
   package contents advance the logistics request.
7. Fail closed if a train/station/schedule/port disappears or a player changes a New Frontiers-owned
   schedule.

## 4. Version-specific risks and limitations

- Create exposes no stable public railway API; all access is internal and version-pinned to 6.0.10.
- The reflection adapter validates symbols but cannot guarantee future Create versions. It is
  centralized and must be revalidated against a new Create jar.
- The adapter requires a present conductor for schedules. New Frontiers does not create or control a
  conductor entity.
- Automatic station/track/train construction is not implemented. A player or external setup must
  provide genuine Create track, stations, train and package ports.
- Package transfer is polled/bounded; it is not an event stream.
- The real end-to-end gameplay scenario was not completed in this environment because the test
  world contains no player-built Create train/station/track. Unit/GameTests use a fake adapter only
  for isolated state-machine coverage; they are not evidence of real train movement or delivery.

## 5. Persistence implication

Real train/station UUIDs and schedule snapshots are persisted by New Frontiers in schema 8. On
restart, the association is reconciled against live Create state; a missing train/station is marked
invalid/unavailable rather than recreated. No fabricated train is ever saved or restored.
