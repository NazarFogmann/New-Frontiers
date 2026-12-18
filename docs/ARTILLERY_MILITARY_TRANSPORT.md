# Artillery & Military Transport — Simplified Superb Warfare Integration

Status: **COMPLETE for the simplified mission scope** (separate preparatory stage; this does not
mark Generation 3.0 complete and does not start Generation 3.1 Faction Warfare & Military
Campaigns).

Dependency boundary: Superb Warfare 0.8.9.2 (`superbwarfare-0.8.9.2-hotfix.jar`), NeoForge
21.1.268, Minecraft 1.21.1, Java 21. See `docs/SUPERB_WARFARE_MORTAR_RESEARCH.md` for the
evidence-based mortar decision and `docs/evidence/artillery_military_transport/` for runtime logs.

## Stage A — Dependency and existing implementation audit

- Superb Warfare already supplies all vehicle/mortar entities, renderers, models, containers,
  guns, ammunition items, projectiles, damage, cooldown/energy storage, charging/control blocks
  and real assets. New Frontiers does not create a parallel vehicle, projectile, weapon or
  ammunition item.
- Existing New Frontiers military domain (Phase 10/11): persisted `MilitaryOrganization`,
  `MilitaryAsset`, `MilitaryMission`, `EngagementRecord`, `MilitaryService` (scheduled every 20
  ticks), `SuperbWarfareEventBridge`, `ReflectiveSuperbWarfareAdapter` and faction combat
  ownership/diplomacy checks. Existing settlement lifecycle/liquidation/StockLedger, capture and
  destruction boundaries are reused without changing their contracts.
- Superb Warfare real entities inspected/verified: `VehicleEntity`, `ArtilleryEntity`,
  `MortarEntity`, `MortarRenderer`, `ModEntities`, `ModItems`, `ModBlocks`, `GunData`,
  `AmmoConsumer`, `VehicleContainerHandler`, `VehicleEnergyStorage`, config JSONs under
  `data/superbwarfare/sbw/vehicles/` and `assets/superbwarfare/sbw/vehicles/`.
- Available existing visual assets reused: `superbwarfare:sandbag` block for the forward
  headquarters emplacement (8-block ring) and `superbwarfare` bed/vehicle/artillery/mortar
  entity models. No new block, entity, model, texture or custom projectile was added.
- Simplified architecture: extend the existing reflective adapter with a narrow vehicle/mortar
  boundary; add one focused support service/records and persistence schema 26; add narrow
  diagnostic commands. No general military logistics simulation was built.

## Scope exclusions preserved

No military/Create trains, no railway cargo/military supply routes, no vehicle transport
simulation, no physical ammunition warehouse or item containers as logistics, no independent
vehicle operator NPCs, no separate weapon/ammo production economy, no combat campaign AI and no
Generation 3.1 feature. Foot/ordinary movement remains existing systems.

## Stage B — Vehicles and virtual crews

- `MilitarySupportService.spawnVehicle` / `associateVehicle` spawn/inspect a real
  `superbwarfare:*` vehicle/mortar through `ReflectiveSuperbWarfareAdapter`. Spawn is rejected in
  unloaded chunks; no force-loading. Each real entity is linked to `MilitaryAsset` and
  `MilitaryVehicleRecord` with organization, settlement, authoritative current faction, type,
  dimension, last loaded position, health/max health, energy/max energy, energy-storage support,
  container ammo count, operational status (`ACTIVE`, `UNLOADED`, `DEAD`, `DECOMMISSIONED`),
  seat capacity, supported roles and virtual crew.
- Crew profiles come from the actual vehicle seat definitions: mortar is capacity 1 `GUNNER`;
  wheel/track/air/boat vehicles use actual seat count and seat weapons/engine type (observed
  lav_25 capacity 5 roles `[DRIVER_GUNNER, CREW, CREW, CREW, CREW]`). Unsupported roles/capacity
  or duplicate over-capacity roles are rejected. No unsupported seat/control is invented.
- `VirtualCrewMember` records live only inside the vehicle record. They never create an entity,
  `NpcRecord`, job assignment, home/workplace or AI. They cannot take settlement/infantry work.
  `data.npcs()` stays unchanged and `data.npc(crewId)` is empty (tested). Removing/destroying a
  vehicle clears crew (`DEAD`), cancellation/destruction cleanup clears stale crew, and chunk
  unload preserves crew with status `UNLOADED` (never falsely DEAD).
- Vehicle ownership changes reassign organization/settlement/faction and linked asset; crew
  remains bound, active maintenance resets because outpost friendliness may change. Settlement
  capture dynamically changes the authoritative faction on reconciliation. Settlement
  destruction/deletion decommissions/cleans records.

## Mortar integration (amendment)

The actual SW mortar is a real entity `superbwarfare:mortar` (`MortarEntity`), not a block/
block entity and not a visible-operator NPC. `MortarRenderer` renders only mortar model parts;
`move_monitor` is controlled by `INTELLIGENT` and is not an operator model. New Frontiers never
spawns an operator entity. Mortar records use `kind="MORTAR"`, virtual capacity 1 role `GUNNER`.
Full class/method/config/ammo evidence and the chosen narrow native adapter (Option B:
`vehicleShoot(null, "Main", target)` after `setTargetPos` + `resetTarget`) are in
`docs/SUPERB_WARFARE_MORTAR_RESEARCH.md`.

## Stage C — Forward headquarters and ammunition replenishment

- During an `ACTIVE` military mission (existing active-combat lifecycle boundary), a forward
  headquarters is automatically ensured once per battle, centered at the first deterministic
  loaded, clear, unprotected, non-overlapping site approximately 100 blocks (80–120 allowed;
  searched first at 100) from the mission area. It reuses existing `superbwarfare:sandbag`
  blocks as an 8-marker ring around a free center. Existing buildings/construction/development
  sites/settlement centers/outposts/other HQs/missions and protection claims are avoided.
  Chunks are never loaded; if no loaded clear site exists HQ deployment defers safely.
- HQ record is persisted with mission/org/settlement/dimension/position/faction/status, virtual
  `Map<String,Integer>` ammunition, marker positions and marker block id. Duplicate HQ per
  mission is rejected at service/persistence/load levels. A destroyed marker ring marks HQ
  `DESTROYED` (stops supply, cleans loaded remaining markers, prevents duplicate recreation for
  that battle); battle ending/cancellation marks cleanup pending, removes markers only in loaded
  chunks (never force-loading), and deletes the HQ record once cleanup completes. HQ state/ammo
  survives restart. Headquarters provides ammunition replenishment **only** — no repair, fuel,
  medical, recruitment, equipment replacement or general storage/trading.
- HQ stock is virtual and finite, bounded (max 100,000 per item), and accepts only verified
  actual SW ammunition item ids (validated against the adapter's verified SW ammo id set).
  Units are vehicle/mortar records (including mortars) within 12 blocks of the HQ, same
  dimension and current friendly faction, on the server thread in a loaded chunk.
- Replenishment uses native SW container slots and the actual item stack (`canPlaceItem`,
  native `MortarShellItem` restriction for mortars, native `GunData` `AmmoConsumer.isAmmoItem`
  compatibility for vehicles; mortar max 1 shell, vehicles respect container/item stack limits).
  One accepted real item decrements one virtual HQ ammo unit. Only actual items are added in
  the unit's native inventory slot; no physical warehouse, no custom item/projectile. Repeated
  ticks/requests find the native slot full or HQ exhausted and accept 0 (no duplication).
- Each successful transfer writes a bounded `MilitarySupplyReceipt` (512 cap) inside the same
  SavedData store (HQ/vehicle/receipt persisted together); diagnostics expose receipts and
  exhaustion. Exhausted HQ accepts no free replenishment; unit stays empty until restocked by
  admin/verified stock. Restart persists HQ stock/markers/vehicles/crew and transactions.

## Stage D/E — Military outposts and foot-only logistics

- Chosen approach: **Option A proximity-based maintenance** (no new service block). Existing
  outpost registration records an org/settlement-owned existing outpost location and service
  radius (1–64 blocks; default usage 8), constrained within 256 horizontal blocks of its
  settlement, loaded position only, unique near duplicates. No new block/model is added.
- `MilitaryOutpostRecord` persists org/settlement, dimension, position, radius, current faction
  and active state. Ownership can be reassigned; capture updates current faction; removal/owner
  deletion disables service. Only vehicles of the same authoritative friendly faction use it;
  enemy/other-faction outposts perform no maintenance (tested).
- Maintenance restores native health (damage) and supported energy/fuel where the real vehicle
  exposes `hasEnergyStorage` (>0 MaxEnergy; e.g. lav_25 has 5,000,000; mortar has none and gets
  no fabricated energy). `raiseCondition` only raises (never lowers) native values via
  `setHealth`/`setEnergy`, clamped to native maxima. Vehicles with no supported energy mechanism
  are explicitly documented (e.g. mortar/fixed artillery) and only health maintenance applies.
- Duration is explicitly **24000 Minecraft game ticks = one in-game day** (`MAINTENANCE_DURATION_TICKS`,
  using overworld `gameTime`, not wall-clock). Progress starts at 0 when eligible inside a
  friendly outpost radius; each persisted tick delta raises progress toward 24000 and applies
  proportional health/energy toward full; at completion it restores maxima exactly once and
  records `maintenanceCompletedGameTime`. Leaving the service radius, enemy outpost or active
  combat resets progress/outpost id. Active combat is an ACTIVE mission of the same organization
  whose area includes the vehicle (mission radius + 32 blocks). Chunks never force-loaded;
  unloaded vehicle status `UNLOADED` pauses progress and preserves persisted progress until
  loaded again (explicitly chosen paused-job design); terminal/dead vehicle resets/clears job
  and crew. Completion persists and is not duplicated across restart.
- Logistics is foot/pedestrian only: no military train, cargo route, convoy or transport
  simulation exists. Existing infantry/organization movement remains unchanged.

## Stage F — Persistence, ownership and lifecycle (schema 26)

- Additive schema **26** migration from 25 (`migrateV25ToV26`) preserves all state and adds
  empty lists: `militaryVehicles`, `militaryForwardHeadquarters`, `militaryOutposts`,
  `militarySupplyReceipts`. Bounded caps: 512 vehicles, 64 HQ, 256 outposts, 512 receipts
  (oldest receipts evicted). Load validates settlement/org/mission references, duplicate ids,
  duplicate vehicle entity associations, duplicate HQ missions and caps; malformed/conflicting
  entries are quarantined. Old schema fixtures/tests updated to current schema.
- Records round-trip NBT: vehicle/crew/maintenance/ownership; HQ/ammo/markers; outpost; receipts.
  Save/load and schema-25 migration are tested.
- Settlement deletion cleanup removes vehicles (including crew), HQ, outposts and receipts tied
  to that settlement/org. Destruction/removal lifecycle order is preserved; no changes were made
  to existing StockLedger, liquidation journal or destruction transaction contracts. Capture
  remains distinct from destruction: capture preserves active projects/records and follows new
  authoritative faction; destruction decommissions/clears stale vehicle/outpost/HQ service.
- Never loads/modifies unloaded chunks: reconcile/registration/HQ/deploy/teleport effects all
  check `isLoaded`; far mission/vehicle/outpost negative tests confirm no chunk tickets.

## Stage G — Commands/diagnostics

Root `newfrontiers` (permission level 2 unless noted; existing lifecycle destroy commands level 3):
- `newfrontiers military support` — counts, passes, observed vehicles, HQ ensured/cleaned,
  replenishment ops/items, maintenance completions, failures, last/worst tick microseconds, SW
  availability.
- `newfrontiers military vehicle list|inspect <id>|associate <org> <entity>|spawn <org> <type> x y z|crew <id> <roles>|crew-clear <id>|reassign <id> <org>|fire <id> x y z|condition <id> <health> <energy>`
  (condition is an explicit validated administrative testing fixture constrained by live max
  values and loaded chunk; `fire` uses native server-side mortar path).
- `newfrontiers military hq list|inspect <id>|deploy <mission>|stock <hq> <ammo> <qty>|replenish <hq> <vehicle>`
- `newfrontiers military outpost list|inspect <id>|add <org> x y z <radius>|reassign <id> <org>|remove <id>`
All identifiers are UUID/ResourceLocation-validated with permission checks; no general-purpose
command framework.

## Stage H — Verification summary

- JUnit (`MilitarySupportTest` + full suite): records/NBT round trips, schema 25->26 additive
  migration, crew role/capacity validation and no NPC records, vehicle/outpost ownership and
  faction changes, duplicate HQ rejection, invalid ammo rejection, receipt retention cap,
  settlement deletion cleanup. Current full suite: 941/941 tests, 145 suites, 0 failures/errors/
  skipped (10 focused `MilitarySupportTest`); dev/release licensing 0/0; JAR
  `newfrontiers-0.1.0.jar` 3,286,923 bytes, 1042 entries, SHA-256
  `5B7120F40CC81B8798DB67DDCB2D3FF04BBBFF49457DDD67B2D9BF4377E73B92`.
- GameTests (`MilitarySupportGameTests`, real SW dependency; full suite 88/88 in fresh isolated
  GameTestServer worktree): real lav_25/ mortar spawn and
  persistent virtual crew/no operator; destruction resolves crew; HQ ~100-block placement and
  duplicate prevention; actual mortar shell replenishment, repeats/limits/exhaustion, native
  firing spawns real `superbwarfare:mortar_shell` and consumes slot0; battle end cleanup; outpost
  friendly full 24000-tick maintenance with health/energy restoration, restart persistence,
  enemy rejection, leaving radius reset, destruction during maintenance; active-combat
  maintenance reset; unloaded safety/faction capture/HQ destruction/settlement-cleanup deferral;
  real vehicle partial native-stack top-up without spill; 87 total GameTests passed at f6ed6ee.
- QA hardening (bb1a614 review): guarded non-energy vehicle energy reads (zero `getEnergy`
  warning lines in post-fix dedicated server run4; mortar asset energy 0/0), boundary-safe HQ
  marker cleanup/persistence and settlement-delete hook, corrected HQ footprint/air checks and
  atomic marker rollback, spawn failure rollback and terminal/disabled store eviction, partial
  ammo top-up validation, maintenance pause at progress 0, strict record/load invariants
  (crew/role/seat, HQ ammo whitelist/cap/marker, receipt validation), 100-tick retry deferral
  and bounded (16 attempts/pass) HQ ensure.
- Dedicated disposable server (`docs/evidence/artillery_military_transport/`): real SW lav_25
  and mortar spawned/associated; virtual crew persisted across actual server restart; mortar
  native ammo replenishment (HQ stock 1 -> real slot shell -> repeated request 0 -> exhaustion);
  native mortar fire spawned real `superbwarfare:mortar_shell` and consumed the shell; generic
  lav_25 replenished 2 real `small_shell_ap`; lav_25 outpost maintenance from 120 health /
  500000 energy through in-game-time progress to 300/5000000 with completion persisted and
  restart-resumed earlier progress (1780/24000 -> continued 2868/24000/597500 energy -> final);
  enemy/ownership/faction cases in automated tests; HQ markers cleaned on mission cancel and
  0 blocks remained; no mission servers or production worlds touched.
- Performance: production service scheduled every 20 ticks, bounded to 16 HQ ensure checks,
  64 vehicle records per window (`vehicleCursor`), 64 outposts/records caps, per-pass no world
  chunk scan. Dedicated server metrics at 2 real vehicles/1 outpost/active HQ: 0 failed ticks;
  steady-state last pass ~164 µs, worst observed ~8.5 ms during accelerated `/tick rate 1000`
  stress/chunk loading (normal rate worst ~2.9–5.9 ms early settling). No large-scale claim.
- Visual check: disposable client joined the disposable dedicated server and captured
  `docs/evidence/artillery_military_transport/mortar_client_view3.png` showing the real SW
  mortar model with no visible operator/player/NPC attached; renderer/model/source evidence is
  in `docs/SUPERB_WARFARE_MORTAR_RESEARCH.md`. No fake/visible operator was ever spawned.

## Known limitations

- Mortar/vehicle native animations/sounds are SW assets; no custom visual asset added.
- Fixed vehicles without energy storage (mortars/fixed artillery) are not refueled because
  no supported energy mechanism exists; health repair still applies.
- Mortar firing adapter relies on verified SW 0.8.9.2 public method behavior with null shooter;
  version change requires revalidation (documented in research).
- Native SW vehicle code may also self-repair vehicles according to its own config/cooldown;
  New Frontiers maintenance additionally enforces persisted 24000-tick outpost repair/energy
  progression and is not claimed as the sole native repair mechanism.
- No multiplayer client/server soak at scale; no Generation 3.1 features.
