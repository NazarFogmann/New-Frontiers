# Phase 8 — Railway Persistence (Schema 9)

**Schema:** `9` (`8 → 9` migration)
**Preserves:** all Phase 3–8 settlement, economy, diplomacy, construction, farm, waypoint, network,
logistics, infrastructure, railway station/train/assignment/cargo state.

## Added stores

### `railwayRoutes`

`RailwayRouteDecision`:

- decision UUID, origin/destination waypoint UUIDs;
- dimension and endpoint positions;
- every evaluated candidate (kind, path, length, bridge/tunnel length, gradient, cost, feasibility,
  reason);
- selected candidate id and selected cost;
- planner version, created tick, status and message.

Validation: origin/destination waypoints must exist; duplicate decision ids are quarantined.

### `railwaySegments`

`RailwaySegment`:

- segment UUID, route decision UUID, source/destination waypoint UUIDs;
- dimension, kind (`TRACK`, `BRIDGE`, `TUNNEL`, `MIXED`);
- physical path, geometric length, bridge/tunnel lengths;
- status, physical progress, timestamps and message.

Validation: route decision and both waypoints must exist; malformed paths/negative progress are
quarantined.

### `railwayConstruction`

`RailwayConstructionProject`:

- project UUID, segment/decision/settlement UUIDs;
- explicit lifecycle status;
- crew UUID, cursor, placed count, total physical positions;
- reservation UUID, estimated cost;
- pending index and pending operation (crash journal);
- timestamps and message.

Validation: segment, settlement and route decision must exist; cursor/placed/pending invariants are
enforced by the record constructor.

### `railwayFunding`

`RailwayFundingReservation`:

- reservation UUID, project UUID, settlement UUID;
- reserved and consumed `ItemResource` quantities;
- status, timestamps and message.

Validation: settlement and project must exist; consumed quantity never exceeds reserved; a `CONSUMED`
reservation must equal the reserved amounts.

### `railwayCrews`

`RailwayCrew`:

- crew UUID, name, settlement UUID, optional project UUID;
- status, dimension, position, physical progress;
- timestamps and message.

Validation: settlement must exist; a non-null project reference must exist; duplicate ids are
quarantined.

## Migration 8 → 9

Pure NBT transform:

1. copy the original root;
2. add empty `railwayRoutes`, `railwaySegments`, `railwayFunding`, `railwayCrews` and
   `railwayConstruction` lists if absent;
3. set `schemaVersion = 9`.

The migration is idempotent. Existing Phase 8 station/train/assignment/manifest records and all earlier
phase data are preserved. A migration backup is written before the first save; failure blocks writes
and preserves the original tag.

## Restart and recovery

- Route decisions, segments, projects, crews and reservations reload with the world.
- A construction project's `pendingIndex`/`pendingOperation` is the journal. On restart,
  `reconcile` inspects the physical track at the cursor: an existing track advances exactly once; a
  missing track is retried; a mismatch marks `RECOVERY_REQUIRED`.
- The crew cursor is never advanced beyond physically verified track.
- A lost train/station is marked unavailable/invalid; it is never recreated as a virtual object.
- A funding reservation remains open until consumed or released. A crash before payment leaves it
  `RESERVED`; a crash during payment is detected by the ledger pre-check.
- A package that is absent from source, train and destination becomes `RECOVERY_REQUIRED`; it is never
  regenerated.

## Quarantine

Malformed records are rejected individually and preserved in the bounded rejected-record list. A
future schema remains read-only and is never downgraded. Schema 0 remains unsupported.

## Evidence

- Unit tests: 317 tests, 0 failures.
- GameTests: 30 required tests, including a real physical Create delivery.
- Dedicated/server migration evidence is recorded under `docs/evidence/phase8_*`.
