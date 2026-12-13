# Phase 8 — Railway Persistence

**Schema:** 8 (`7 → 8` migration)

## Added persisted records

### `railwayStations`

`RailwayStation`:
- association UUID;
- settlement UUID;
- Phase 6 waypoint UUID;
- real Create station UUID;
- dimension and position;
- role (`SOURCE`, `DESTINATION`, `BOTH`);
- validation status (`VALID`, `INVALID`);
- created/updated ticks and message.

Load validation:
- settlement must exist;
- waypoint must exist;
- duplicate Create-station associations are quarantined;
- duplicate association IDs are quarantined.

### `railwayTrains`

`RailwayTrain` keyed by the real Create train UUID:
- name;
- status (`AVAILABLE`, `ASSIGNED`, `UNAVAILABLE`);
- schedule ownership flag;
- original schedule NBT snapshot;
- installed schedule NBT snapshot;
- created/updated ticks and message.

Duplicate train UUIDs are quarantined. A train UUID is never synthesized.

### `cargoManifests`

`CargoManifest`:
- manifest UUID and request UUID;
- source/destination station association UUIDs;
- `ItemResource` (item id + component patch);
- requested, reserved, loaded and delivered quantities;
- `RailwayCargoState`;
- train UUID;
- package address and package order id;
- timestamps and message.

Load validation:
- request must exist;
- both station associations must exist;
- duplicate manifest IDs are quarantined;
- quantity invariants are validated by the record constructor.

### `railwayAssignments`

`RailwayAssignment`:
- assignment UUID and request UUID;
- train UUID (may be null while waiting);
- source/destination station association UUIDs;
- manifest UUID;
- explicit assignment status;
- timestamps and message.

Load validation:
- request must exist;
- manifest must exist;
- both station associations must exist;
- duplicate assignment IDs are quarantined.

## Migration 7 → 8

The migration is a pure NBT transform:

1. copy the original root;
2. add empty `railwayStations`, `railwayTrains`, `cargoManifests` and `railwayAssignments`
   lists when absent;
3. set `schemaVersion = 8`.

It preserves every Phase 3/4/5/6/7 record, including settlements, NPCs, economies, stock,
diplomacy, construction, farms, infrastructure projects/records, waypoints, network connections and
logistics requests.

Migration is idempotent. A future schema remains read-only and is never downgraded. A migration
backup is written before the first save; failure blocks writes and preserves the original tag.

## Restart reconciliation

- Railway associations are loaded from world data and compared with live Create state.
- Missing trains/stations are marked `UNAVAILABLE`/`INVALID`, never recreated.
- A train with a New Frontiers-owned schedule is checked against its installed schedule snapshot.
  An externally changed schedule is preserved and blocks restoration.
- Pending assignments/manifests remain persistent and visible; polling requires live train/station/
  package evidence to advance.
- A manifest whose package is absent from source port, train and destination port becomes
  `RECOVERY_REQUIRED`; it is not retried by fabricating a package.

## Crash windows

- Source extraction → package creation/insertion: items are restored on a handled failure. An
  unrecoverable process crash between extraction and package insertion can lose items because the
  source container write is physical; this is explicitly a recovery limitation, not a delivery.
- Package insertion → manifest save: the manifest is created only after insertion succeeds; a crash
  between insertion and manifest save can leave an unmanifested real package. Reconciliation cannot
  identify it safely and does not fabricate a manifest.
- Train cargo ↔ station transfer is executed by Create's real mail transfer. New Frontiers polls
  state; it never duplicates package stacks.
- Destination package presence alone is not delivery; contents/quantity verification is required
  before the logistics request is advanced.

## Backup evidence

- `run/phase4c/data/newfrontiers_world.dat.schema-7.bak-1797200909831` (dedicated server)
- `run/saves/phase8-client-migrate/data/newfrontiers_world.dat.schema-7.bak-1797200984482` (client)
