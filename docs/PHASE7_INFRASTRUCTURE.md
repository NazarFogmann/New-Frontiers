# Phase 7 — Autonomous Infrastructure

**Status:** COMPLETE for the Phase 7 scope.
**Schema:** 7 (`6 → 7` migration).
**Dependencies:** Create 6.0.10, Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0 (all required).

Phase 7 adds a persistent, autonomous infrastructure-development system on top of the Phase 4
physical construction primitives and the Phase 6 waypoint/logistics core. Settlements derive
durable needs, create deduplicated projects, select bounded sites, acquire real local materials,
assign administrative workers, place real blocks, validate the finished structure, and only then
register an operational infrastructure record with waypoint/network integration.

No cargo is moved, no remote warehouse is simulated, no Create train or vehicle is created, no NPC
physically carries or places blocks, and no structure is reported complete without physical
validation.

---

## 1. Implemented infrastructure catalog

Three complete data-driven definitions ship in `data/newfrontiers/infrastructure/`:

| ID | Category | Size | Materials | Worker gate | Integration |
|---|---|---|---|---|---|
| `newfrontiers:packed_road` | ROAD | 3×1×7 | 21 gravel | 0 | two `TRANSPORT_INTERCHANGE` waypoints + verified bidirectional road connection |
| `newfrontiers:storage_depot` | STORAGE | 3×3×3 | 25 oak planks + 1 barrel | 1 | `STORAGE` waypoint at a real barrel container |
| `newfrontiers:workshop` | PRODUCTION | 3×3×3 | 24 stone bricks + crafting table + furnace | 1 | `PRODUCTION` waypoint; furnace block-entity validation |

The workshop is physically constructed and validated, but **production behaviour is not simulated**
in Phase 7. Its record states physical validation, not a production capability claim.

Bridges, multi-segment roads, stations, railways and utilities are **not implemented**.

---

## 2. Definition model

`InfrastructureDefinition` contains:

- namespaced ID, display name, description, source;
- category (`ROAD`, `STORAGE`, `PRODUCTION`);
- required settlement stage;
- compatible cultures/blocs;
- placement policy (`AIR_ONLY` or `NATURAL_REPLACEABLE`);
- rotation (`NONE` only in Phase 7);
- `StructureBlueprint` and block-derived material requirements;
- max instances per settlement;
- minimum worker count (0–8);
- waypoint category and one/two waypoint offsets;
- road network mode/cost;
- optional container offset (STORAGE);
- optional functional block offsets;
- version and priority.

Definitions are loaded from data packs and validated before publication:

- malformed JSON, missing fields, invalid IDs, unknown categories/cultures/blocs;
- non-positive version, invalid priority, invalid worker/max-instance values;
- out-of-bounds waypoint/container/functional offsets;
- declared materials that do not match structure-derived requirements;
- storage without a container offset;
- road without a network mode/cost or with the wrong waypoint count;
- unsupported rotation and non-empty `upgrades`;
- duplicate IDs.

A bad candidate registry is rejected as a whole; at startup a valid subset may be installed as a
fallback. A live reload keeps the previous registry.

---

## 3. Need evaluation

`InfrastructureNeeds` derives needs deterministically from durable state:

- `ROAD` for every settlement;
- `STORAGE` at outpost+ or population ≥ 2;
- `PRODUCTION` at village+ or population ≥ 4.

Need key: `(settlement UUID, category)`. Needs are not separately persisted; the key and status are
derived from records and projects each pass, so stale need records cannot exist.

Statuses:

```
AVAILABLE, PROJECT_ACTIVE, RETRY_REQUIRED, SATISFIED,
MISSING_DEFINITION, BLOCKED_PROJECT_CAP
```

Rules:

- an existing non-decommissioned infrastructure record of the category → `SATISFIED`;
- a non-terminal project of the category → `PROJECT_ACTIVE`;
- only terminal projects → `RETRY_REQUIRED` (manual or command retry; no automatic loop);
- no compatible definition → `MISSING_DEFINITION`;
- active-project cap reached → `BLOCKED_PROJECT_CAP`;
- otherwise `AVAILABLE`, with the lowest-priority compatible definition.

Evaluation is bounded, sorted and repeatable. It never reads the world.

---

## 4. Autonomous project generation

`InfrastructureService` converts actionable needs into projects on a bounded scheduler pass
(default every 40 ticks, at most 2 needs per pass). It:

1. validates settlement identity/stage/compatibility;
2. rejects an active duplicate project for the same settlement and definition;
3. rejects an existing non-decommissioned record at max instances;
4. enforces the active-project cap;
5. creates a persistent project;
6. attempts a site, real local container and worker assignment without placing blocks.

A generated project may start as `WAITING_FOR_SITE`, `WAITING_FOR_MATERIALS`,
`WAITING_FOR_WORKERS`, `WAITING_FOR_CHUNK` or `READY`. It is retryable and visible; no project is
created for an unknown definition.

---

## 5. Site selection

Phase 7 reuses the proven Phase 4 `SiteSelector`:

- bounded radius/step/candidate budget from configuration;
- deterministic candidate ordering;
- flat, supported footprint: ground must be solid/soft natural, all structure cells must satisfy
  the placement policy;
- occupied positions include settlements, Phase 4 buildings/projects, infrastructure projects/records
  and waypoints, with a clearance radius;
- build-height bounds and world border sanity;
- `UNLOADED` is never treated as empty; a site requiring an unloaded chunk is simply unavailable;
- no chunk force-loading, no arbitrary player-block replacement.

Project site selection is retried on later passes when the settlement centre chunk is loaded. A
selected site is revalidated before construction.

Phase 7 does not implement terrain flattening, bridges over water, tunnels or corridor search.

---

## 6. Project lifecycle

`InfrastructureProjectStatus`:

```
PROPOSED
WAITING_FOR_SITE
WAITING_FOR_MATERIALS
WAITING_FOR_WORKERS
WAITING_FOR_CHUNK
READY
IN_PROGRESS
PAUSED
VALIDATING_COMPLETION
COMPLETED
FAILED
CANCELLED
```

Transitions are explicit and validated. Terminal states are `COMPLETED`, `FAILED`, `CANCELLED`.
A terminal project is never revived; `project retry` creates a new project with a new UUID.

Persisted fields include definition/version, category, dimension, site, storage position, block
index, placed-block count, required/consumed materials, required workers, pending operation,
created/updated/last-processed ticks, message and priority.

Project generation never places blocks. Physical placement only starts from `READY`/`IN_PROGRESS`.

---

## 7. Materials and the operation journal

Phase 7 uses **only a real local container** near the settlement centre (radius 8, already loaded
chunks). It never uses abstract stock, remote logistics requests, caravans, trains or fabricated
items.

For every material-bearing block:

1. verify chunk loaded;
2. verify the block does not already match;
3. verify placement policy;
4. extract one real item from the container;
5. persist a pending-operation journal entry (index + resource);
6. place the block;
7. verify success; refund on failure;
8. persist progress and consumed material;
9. clear the pending entry.

Recovery:

- crash after extraction, before placement: pending entry is cleared, block re-attempted; at most one
  item may be lost, never duplicated;
- crash after placement, before progress persistence: pending entry sees the matching block, counts
  the material once and advances, without extracting again;
- already-placed blocks are treated as progress and never consume material again.

Money/stock separation is absolute: the abstract ledger is never mutated to make construction work.
A logistics request or route is never treated as a physical delivery.

---

## 8. Workers

Workers are **administrative construction assignments**, not physically simulated builders.

- only existing, alive NPCs of the same settlement may be assigned;
- dead NPCs are rejected and never respawned;
- unloaded NPC entities are not treated as dead; assignment uses the persistent NPC record;
- an NPC cannot be assigned to two active projects (including Phase 4 projects);
- the project must be non-terminal;
- workers are released on pause, cancellation, failure and completion;
- assignment state is persisted through the existing `WorkerAssignment` record.

The executor does not animate, move or command NPCs. Assignment alone is never described as visible
NPC construction work.

---

## 9. Physical completion and registration

After the blueprint block index is complete, the project enters `VALIDATING_COMPLETION`.

`InfrastructureValidator` checks:

- the required chunk is loaded;
- every blueprint block matches the full block state;
- storage definitions have an accessible real container at the container offset;
- production/functional definitions have the required block entities at functional offsets.

If validation fails, the project is `PAUSED` with the mismatch message; no record is created.
A failed completion can be rechecked with `project approve`/`advance` after the world is repaired.

On success, `InfrastructureService`:

1. creates or reuses the definition's waypoint(s);
2. creates a verified bidirectional road connection for a validated road;
3. creates one persistent `InfrastructureRecord` from the project ID;
4. marks the project `COMPLETED`;
5. releases workers.

Registration is idempotent: a project that already has a record is completed without duplicating
waypoints or connections.

`InfrastructureRecord` stores ID, settlement, definition/version, category, project, dimension,
origin, size, status, validation status, waypoint IDs, connection ID, created/completed/validated
ticks and message.

Statuses: `OPERATIONAL`, `DAMAGED`, `DECOMMISSIONED`; validation: `VALID`, `INVALID`, `UNCHECKED`.

`infrastructure validate <id>` is a bounded reconciliation pass. If blocks or integration are
missing, the record becomes `DAMAGED`/`INVALID`. There is no continuous world scan and no automatic
repair.

`infrastructure decommission <id>` marks the record `DECOMMISSIONED`, disables its waypoints and
connection, and leaves the physical blocks untouched. No blocks are destroyed.

---

## 10. Phase 6 integration

- Waypoints are created only after physical validation.
- Road connections are created only for a validated road and use the Phase 6 `NetworkConnection`
  model (bidirectional, mode, cost, unknown capacity/travel time).
- Storage and production waypoints are created only after validation.
- Infrastructure project generation never assumes a remote route or shipment.
- The logistics core does not depend on infrastructure; the dependency direction is
  infrastructure → logistics.
- No fake transport adapter and no Create railway integration are introduced.

---

## 11. Persistence and schema 7

Schema 7 adds:

```
infrastructureProjects: Map<UUID, InfrastructureProject>
infrastructureRecords:  Map<UUID, InfrastructureRecord>
```

The real 6 → 7 migration adds empty lists and preserves every Phase 3/4/5/6 record, including
settlements, NPCs, economies, stock, diplomacy, construction, farms, workers, waypoints, network
connections, logistics requests, route snapshots and quarantine.

Load behaviour:

- future schemas remain read-only and are never downgraded;
- malformed infrastructure records are quarantined individually;
- duplicate IDs are quarantined;
- projects/records referencing an unknown settlement are quarantined;
- migration writes a timestamped `.schema-6.bak-*` backup before the first save; a failed backup
  blocks writes;
- migration is idempotent.

Verified schema 6 backup content before migration: 4 settlements, 4 construction projects,
4 buildings, 4 farms, 3 diplomatic relations, 6 reputation records, 3 agreements, 1 conflict,
32 history events, 3 waypoints, 1 connection and 1 logistics request.

---

## 12. Commands

Permission level 2.

```
/newfrontiers infrastructure list
/newfrontiers infrastructure inspect <record-id>
/newfrontiers infrastructure validate <record-id>
/newfrontiers infrastructure decommission <record-id>
/newfrontiers infrastructure status

/newfrontiers infrastructure definition list
/newfrontiers infrastructure definition inspect <id>

/newfrontiers infrastructure need list
/newfrontiers infrastructure need inspect <settlement> <category>
/newfrontiers infrastructure need evaluate [limit]

/newfrontiers infrastructure project list
/newfrontiers infrastructure project inspect <id>
/newfrontiers infrastructure project create <settlement> <definition>
/newfrontiers infrastructure project approve <id>
/newfrontiers infrastructure project pause <id>
/newfrontiers infrastructure project resume <id>
/newfrontiers infrastructure project cancel <id>
/newfrontiers infrastructure project retry <id>
/newfrontiers infrastructure project advance <id> [blocks]

/newfrontiers infrastructure worker list <project>
/newfrontiers infrastructure worker assign <project> <npc>
/newfrontiers infrastructure worker release <assignment>
```

`project advance` is an administrative bounded executor step. It still performs the full real
material/placement/validation path; it does not fabricate progress.

Commands never claim physical construction or delivery that has not occurred.

---

## 13. Scheduling and performance

Defaults:

- infrastructure interval: 40 ticks;
- needs per pass: 2;
- projects per pass: 2;
- block operations per project per pass: 4;
- active project cap: 8;
- site search: Phase 4 radius/step/candidate configuration.

Projects are processed by least-recently-processed, priority, creation tick and UUID, so one large
settlement cannot permanently starve another. Needs are evaluated for all settlements but generation
and execution are capped. There is no per-tick world scan, structure scan or route search.

Synthetic observations (test JVM, this machine):

- 100 settlements, 3 definitions: need evaluation **6 ms**;
- 50 bounded site searches: **26 ms**;
- 100 real-shape block placements: **5 ms**.

These are functional bounded-scale observations, not a soak test or a large-server readiness claim.

---

## 14. Testing

- Unit tests: **277 tests, 0 failures** (45 new Phase 7 tests).
- GameTests: **26/26 required tests passed** (9 new Phase 7 tests).
- Dedicated server: schema 6 → 7 migration, autonomous project generation, real road construction,
  storage depot with worker assignment, workshop construction, waypoint/network registration,
  restart persistence, Phase 4/5 preservation.
- Client: schema 6 → 7 migration and schema 7 load with Phase 7 data.
- No chunk force-loading observed; test-only vanilla forceload was removed.

Evidence: `docs/evidence/phase7_*.log`.

---

## 15. Known limitations and deferred work

- Bridges, tunnels, multi-segment roads, stations, railways and utilities are not implemented.
- Workshop production behaviour is not simulated; only the physical structure is validated.
- Workers are administrative; no visible NPC carrying, walking or placing.
- No remote material delivery; only a local loaded container is used.
- No automatic damaged-structure repair; validation is a manual bounded command.
- No continuous world scan or automatic damage detection.
- Site selection is flat/air-only with fixed orientation; no terrain flattening, water or slope
  adaptation.
- No upgrades or extensions.
- At most one item can be lost if the process crashes between extraction and placement; duplication
  is prevented by the pending journal.
- Auto-generation can fill the active-project cap with waiting projects when sites/materials/workers
  are unavailable; needs remain visible and projects can be cancelled or retried.
- Needs are derived, not persisted as independent records.
- No logistics-request-to-construction link is asserted as a physical delivery.
- No Create railway integration in this phase.
- No player-facing infrastructure GUI.
- No large-scale soak or multi-thousand-settlement profiling claim.
