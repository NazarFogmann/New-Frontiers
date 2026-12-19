# Generation 3.1 — Tactical Awareness, Weapon Ranges & Native Vehicle Drivers

Status: **PARTIALLY COMPLETE**. Automated suites pass and dedicated-server harness scenarios executed
LOS/range/contact/evidence (9dab4a9) and real SW firing/ammo/LOS gating plus 80-formation scheduler
budget/fairness/contact-cap/TTL expiry (9721bf7). Vehicle driving, restart persistence, FC-04 navigation
and vehicle-mounted weapon range enforcement remain NOT executed / not implemented (see final section).

## Shared formation awareness (implemented)

- Detection radius: **50 blocks** center-to-center (`FactionWarfareService.DETECTION_RADIUS`), distance
  independent of weapon range.
- Server-authoritative LOS (`FactionWarfareService.visibilityOf` → `VISIBLE` / `BLOCKED` / `UNAVAILABLE`):
  ray from observer eye to target head (eye) and torso/body-center samples. Each ray:
  - requires every chunk crossed by the ray to be loaded (`chunksLoadedForLine`; unloaded world data
    returns `UNAVAILABLE`, never transparent and never force-loaded);
  - treats any block position on the ray containing a closed `DoorBlock` as blocking (the upper door half
    has no collision shape, so collider-only clipping would see through closed doors at head height);
  - clips with `ClipContext.Block.COLLIDER` / `Fluid.NONE` (vanilla collision: solid blocks, glass, leaves,
    fences, slabs, terrain; partial blocks leave head/torso visible).
- **Scheduler** (`FactionWarfareService.scanForHostile`): single authoritative visibility entry point.
  `VisibilityResult` is tri-state (`VISIBLE` with target, `NO_CONTACT`, `DEFERRED` for unavailable world
  data, `UNAVAILABLE` when observer/chunk unavailable) so budget or unloaded world data is never
  converted into a positive or negative detection. Per server tick: per-observer cache (dedupe),
  global scan budget `visibilityScanBudgetPerTick` (64 default), diagnostics via
  `visibilityDiagnostics()` (queued/scans/deferred/cache hits/totals/budget exhausted/cached observers).
  Formation pass (`updateFormationAwareness`) rotates a fair cursor over active formations with a
  64-formation/4-member budget per battle pass. `ArmoryService.acquireTarget` and
  `NpcFactionTargetGoal` call `scanForHostile`/shared contact and never run their own entity scans.
  (`ArmoryService` previously had a standalone `selectTarget` 50-block entity scan; removed.)
- **Contacts** (`FormationContact`): in-memory per formation, cap 16, TTL 1200 ticks; fields target
  UUID, last-known block position, original detector UUID, detected/updated ticks. Refreshed without
  duplicates; last-known position retained after LOS loss (no continuous tracking). Removed on disband
  and cleared on `stop()`/restart. **Deterministic selection** (`contactForNpc` /
  `prioritizedContactsForFormation`): live/valid target first, then most recently refreshed, then lowest
  target UUID (explicit comparator, not map iteration order).

## Centralized weapon engagement ranges (implemented)

`WeaponRangeRegistry` is the single catalogue. **Distance convention:** squared distance from shooter eye
position to target body center (`position + (0, max(0.1, bbHeight/2), 0)`), `engagementDistanceSqr`;
boundary is inclusive (`withinEngagementDistanceSqr`: `distanceSqr <= maxRange^2`, no additive tolerance).

| Category | Max blocks | Known IDs |
|---|---:|---|
| PISTOL | 10 | glock_17, glock_18, m_1911, mp_443, taser |
| SMG | 15 | mp_5, vector, ql_1031, insidious |
| SHOTGUN | 15 | aa_12, m_870, homemade_shotgun |
| ASSAULT_RIFLE | 20 | ak_47, ak_12, hk_416, m_4, qbz_191, qbz_95, secondary_cataclysm |
| CROSSBOW | 20 | minecraft:crossbow, minecraft:bow, superbwarfare:bocek |
| LMG | 25 | rpk, m_60, m_2_hb, minigun, devotion |
| DMR | 30 | mk_14, sks, marlin |
| SNIPER | 40 | awm, svd, k_98, m_98b, mosin_nagant, ntw_20, hunting_rifle |
| ROCKET | 40 | rpg, javelin, igla_9k38 (fallback rpg/rocket/launcher names) |
| EXPLOSIVE | 40 | m_79 |
| VEHICLE_MOUNTED | 100 | `FactionWarfareService.updateVehicleGunners` inclusive pre-fire gate for autonomous vehicle gunners (gunner eye→target body center; 100 allowed, >100 rejected); manual/direct `vehicleShoot` bypasses the AI decision gate |
| MORTAR | native infinity | mortar (native SW range preserved via `MilitarySupportService.fireMortar`) |
| MELEE | 3 | iron/wooden/stone/diamond/netherite swords (also empty hand) |
| UNKNOWN | 10 | conservative fallback, never 100 |

Enforcement: `ArmoryService.tickFirearm` and `tickMelee` both gate on
`WeaponRangeRegistry.withinEngagementRange(npc, target, weapon)`. Bows/crossbows are ranged paths
(`tickMelee` fires arrows for both; 20-block range from registry); melee swords 3 blocks.
In `tickFirearm` the native `SuperbWarfareGunBridge.tick/shouldStartReloading/startReload/shouldStartBolt/
startBolt` calls were moved **after** target/range/LOS validation, so out-of-range or blocked shots do not
advance native firing/reload/bolt state or consume ammunition; rejected shots set
`armoryLastFireResult="out_of_range"`.

## Native NPC vehicle drivers (implemented, runtime-unverified)

- `FactionWarfareService.moveFormations` selects a living formation member `NpcEntity`, seats it in the
  real SW vehicle (`startRiding` + native `changeSeat(entity, 0)`), requires `getFirstPassenger() ==
  driver`, then drives with native SW input setters (`setForwardInputDown`, `setBackInputDown`,
  `setLeftInputDown`, `setRightInputDown`, `setSprintInputDown`) based on distance/yaw; no teleport or
  raw delta movement. Mounted NPCs skip infantry navigation (`moveFormations`) and Armory AI
  (`ArmoryService` skips `isPassenger`).
- Lifecycle: disband/`stop()` release controls and dismount formation drivers
  (`releaseVehicleControls`/`zeroVehicleInputs`); dead/orphaned first passengers are dismounted before seat
  selection; dead formation members are dismounted in `reconcileFormationCasualties`; dead/decommissioned
  vehicles release controls. Bounded stuck recovery: no ≥0.5-block progress over 60 ticks → inputs zeroed
  and retry blocked 100 ticks.
- **Not runtime-verified**: real engine activation, movement, steering, stopping, restart recovery,
  driver death/vehicle destruction on a dedicated server. No TA-07/TA-08/TA-09 runtime evidence exists.

## Reliability fixes in this pass

- **GameTest flake root cause** (`armoryloadoutdeathrecoveryammodropandmoneyconservation`): death position
  `(10,2,10)` relative could fall in an adjacent chunk that is not loaded/ticking; ammo drops are
  legitimately deferred until the death chunk loads (`spawnAmmoDrops` checks `level.isLoaded`), so the
  synchronous assertion failed. Fixture now places the death cell inside the loaded GameTest chunk
  (`(origin & ~15) + 12`); product deferral behavior unchanged. Fresh GameTests passed 90/90 twice
  (including the same test).
- **battleEvidence**: participant-empty fallback removed; returns 0 when no concrete participant entity
  UUID is attributable to the campaign; `battleEvidenceCount` exposed for diagnostics/harness.
- **NpcService.delete**: population reconciliation runs only when the settlement still exists and the data
  is writable, and failure is logged instead of leaving a post-deletion exception path.
- **NpcService.startRiding / vehicle cleanup** as above.

## Dedicated-server autonomous harness

`/newfrontiers tactical <los|range|contacts|evidence|swtypes>` in
`com.newfrontiers.core.commands.TacticalHarnessCommands`; disabled unless `NF_TACTICAL_HARNESS=1`
(or `-Dnewfrontiers.tacticalHarness=1`) **and** command permission level 4. Fixtures are built inside
the disposable server world (temporary settlements, conflict, NPC records/entities, formation records,
blocks, ArmorStands) and cleaned up after each scenario. Fixture chunk tickets are used only to make
test chunks entity-ticking for the scenario (equivalent to a player keeping them loaded) and released
in `finally`; production LOS never force-loads.

Run on isolated worktree dedicated server (RCON 25575, disposable world) at HEAD `9dab4a9`:

- `TA-LOS` 13/13 PASS: open, stone wall, glass, leaves, closed door (real lower/upper halves, EAST facing,
  shaped collision), open door, fence partial, slab partial, radius 50 allowed / 50.1 rejected, unloaded
  target UNAVAILABLE, ray-data loaded/unloaded.
- `TA-RANGE` 23/23 PASS: full catalogue dump (47 IDs) and pure boundary policy for every category
  (mortar unlimited), unknown fallback 10, mortar Infinity, eye-to-center reference equality, entity
  inside/exact(1e-5)/outside for glock_17, m_4, awm, rpg, crossbow, stone_sword (see caveat below).
- `TA-CONTACTS` 13/13 PASS: spawn real NPCs, nearest direct detection, 1 deduped contact, detector UUID,
  cache-hit dedupe, shared contact for a member 150 blocks away (same entity-ticking chunk, vertical
  offset), non-omniscience (150-block member scan returns NO_CONTACT), deterministic contact priority,
  ordered list, cap <= 16, formation isolation, diagnostics budget respected.
- `TA-EVIDENCE` 2/2 PASS: empty participant campaign ignores unrelated cross-faction engagement (0),
  participant-attributed engagement counts (1).
- `TA-14` Caravan regression: covered by GameTests (90/90 incl.
  `physicalcaravantravelsdeliversrealcargoandsettlespaymentexactlyonce`, repeated runs).
- **Not executed on dedicated server**: TA-05/TA-06/TA-11 actual SW firing/ammo/reload (out-of-range shot
  rejection runtime), TA-07/TA-08/TA-09 vehicle driver/seating/movement/restart, TA-10 FC-04 navigation
  fixture, TA-12 scheduler overload/fairness beyond harness budget assertion, contact expiry runtime.
- **Harness caveat discovered during execution**: the `TA-RANGE` entity "exact boundary" check uses a
  1e-5-block epsilon inside the boundary because exact squared-distance equality is not bit-reproducible
  for 40-block positions in double precision; pure `withinEngagementDistanceSqr` unit tests cover the
  exact inclusive boundary.

## Verification (final HEAD `9dab4a9`)

- JUnit: **955/955** tests, 150 suites, 0 failures/errors/skipped.
- GameTests: **90/90** required passed in fresh isolated worktree (`e73c39a`/`b24e326`/`06cffb0` runs).
- Build successful; dev/release licensing 0 errors / 0 warnings.
- JAR: `build/libs/newfrontiers-0.1.0.jar`, 3,423,791 bytes, 1,076 entries, SHA-256
  `B886D76D76FDC47E2D754BE5BF6E276D3BBD1B93DB4B4292FD25F504D504D11E`.
- Evidence: `build/runtime-evidence/generation_3_1_autonomous_tactical_closure/`.

## Limitations / remaining work

- Dedicated-server firing/ammo/reload side-effect runtime proof, vehicle driver movement/turning/
  persistence/destruction runtime proof, FC-04 navigation fixture runtime proof, scheduler overload
  fairness test with more formations than a pass budget, contact expiry (1200-tick TTL), and FC-02
  restart rerun are NOT executed on the final candidate.
- VEHICLE_MOUNTED 100-block range has no interception point in the native SW vehicle weapon path; it is
  a registry constant only and is NOT enforced.
- The periodic `suspensionbridgebuildsandnpcnavigatesacross` GameTest failed once in an earlier round
  ("NPC pathfinding stalled across suspension bridge") and passed on reruns; not root-caused.

## QA round and remediation (code HEAD 280efd)

Independent read-only QA of a6f0e8 reported one P1 and material P2 items; all were addressed:

- P1 armory non-NPC target regression: players/hostile mobs/hostile caravans are again acquired, via the
  new budgeted/cached FactionWarfareService.scanForNonNpcThreat (shares the per-tick visibility budget;
  no independent entity scan).
- Firing LOS gates (	ickFirearm, 	ickMelee) now use FactionWarfareService.hasVisualLineOfSight
  instead of vanilla hasLineOfSight, so closed doors and unloaded chunks gate firing too.
- prioritizedContactsForFormation is validity-first like contactForNpc; contact list/lookup filter
  expired TTL entries; full-contact eviction removes exactly one oldest entry instead of all tied entries.
- updateFormationAwareness keeps its cursor on a formation whose scan was budget-deferred; Armory scan
  cooldown retries next tick when deferred; udgetExhaustedTicks counts ticks, not calls.
- chunksLoadedForLine is an exact 2D chunk-grid traversal (no sampling gaps).
- Dead-vehicle cleanup retries when the vehicle chunk later loads (pendingDeadVehicleCleanups),
  artillery dead entries are cleaned, and anonymous/dead non-member NPC passengers are dismounted.
- Harness cleans up its temporary conflict and engagement records (NewFrontiersWorldData.removeConflict
  and 
emoveFactionEngagement added).
- Re-verified at 280efd: JUnit 955/955, GameTests 90/90 fresh, licensing 0/0, dedicated-server
  harness TA-LOS 13/13, TA-RANGE 23/23, TA-CONTACTS 13/13, TA-EVIDENCE 2/2; JAR 3,423,791 bytes,
  SHA-256 B886D76D76FDC47E2D754BE5BF6E276D3BBD1B93DB4B4292FD25F504D504D11E.
QA re-review residuals addressed in 9dab4a9: prioritizedContactsForFormation validates hostility against the formation's
faction bloc; cleanupPendingDeadVehicleControls also scans persisted dead/decommissioned vehicle records (survives
restart; no longer only in-memory) and 
eleaseFormationVehicleControls includes artillery; a fully deferred awareness
pass rotates the cursor so later formations are not permanently starved. Remaining residual risks documented by QA and
still open: remediation-specific unit/GameTest coverage not added (tests stay 955/90); per-tick firing LOS gate cost
unmeasured in dense battles; dedicated-server runtime for firing/ammo, vehicles, restart, FC-04, overload fairness remains
not executed.

## Final runtime closure campaign (code HEAD `9721bf7`)

Scheduler/vehicle/range harness extended with tick-driven async scenarios (`TacticalHarnessRuntime`):
- TA-FIRE 20/20 PASS on dedicated server: real SW M4/AWM/Glock-17/RPG NPC loadouts; out-of-range (25/30/47/47,
  within 50-block detection) no ammo change/no damage; in-range (6/10/20/20) native firing, ammo consumption and
  target damage; solid wall blocked LOS stopped firing with no further ammo use.
- TA-SCHED 25/25 PASS: 80 active formations x 2 spawned members (160 observers); every tick scans=64/deferred=96
  across 16 rotated ticks; all 160 observers scanned; cache hits 225; 18 simultaneous contact records -> cap 16
  with deterministic eviction of the two lowest UUIDs; contacts expired after 1200 ticks (list/lookup empty).
- Vehicle-mounted 100-block range: SW `VehicleFireMessage` network handler -> `VehicleEntity.vehicleShoot`
  overloads (inspected via javap); `ClientVehicleFireEvent` is client-only; no server-side cancellable event.
  Requires mixin into external Kotlin `VehicleEntity`; not implemented. Explicit scope exclusion: not enforced.
- Still not executed on dedicated server: physical NPC vehicle driver movement/lifecycle/restart (TA-07/08/09),
  FC-04 navigation fixture (TA-10), genuine restart persistence (TA-09/TA-11/FC-02).


### QA P2 harness-truthfulness remediation (code HEAD `5ffd107`)

Independent QA on `9721bf7` found no P0/P1 but flagged weak harness assertions and cleanup/docs defects; all were addressed:
- Genuine main-formation contact created before candidates moved away (`main_contact_created` PASS size=1), so both cap and main formation expiry checks are non-vacuous.
- Wall LOS check: wall placed and ammo baseline captured in the same tick; targets healed to full (max-health request 5000 clamped to 1024 by attribute bounds) and wall_blocks_* now require `no line of sight / moving` plus unchanged ammo (all 4 PASS).
- TA-SCHED strictness: UNAVAILABLE excluded from scanned observers and asserted zero; cache dedupe requires `cacheHitsThisTick >= 10` every tick; budget check uses diagnostics budget.
- TA-FIRE releases forced fixture chunks; busy/reset commands refuse while a scenario is running; docs/results counts corrected (JAR 1,079 entries).
- Re-verified at `5ffd107`: TA-FIRE 20/20 PASS, TA-SCHED 27/27 PASS on dedicated server; JUnit 955/955 (150 suites), GameTests 90/90 fresh, licensing 0/0; JAR 3,445,520 bytes, SHA-256 `42105677848484C5DA78035A7EC2DB9A018344DEC3B8B1616A446C91772866D1`.

## Autonomous AI vehicle gunner closure (final code HEAD `f2c6397`)

Implemented on real Superb Warfare 0.8.9.2 vehicles exposing a separate native weapon station (verified on
`superbwarfare:bmp_2`: driver seat 0, gunner seat 1 `MG1`):

- Adapter contracts in `SuperbWarfareAdapter`/`ReflectiveSuperbWarfareAdapter`: `aiGunnerSeatIndex`, `seatWeaponName`,
  `setAiGunnerTarget` (native synched AI target UUID), `gunnerAimDot` (native HUD shoot position/direction),
  `stationState` (`GunData.canShoot`, reloading, loaded/backup ammo), `stationShootPos/Vec` and `fireStation`
  (`VehicleEntity.vehicleShoot`). `VERIFIED_AMMUNITION_IDS` includes `superbwarfare:rifle_ammo` for MG stations.
- Production controller `FactionWarfareService.updateVehicleGunners` driven by `VehicleGunnerTicker`
  (`ServerTickEvent.Post`, every 5 ticks; bounded max 4 formation vehicles per pass). Per vehicle it seats a
  real formation NPC gunner in the native gunner station with `changeSeat` while the real driver stays seat 0,
  charges the native AI target from deterministic hostile formation contacts (latching valid targets), rejects
  friendly/neutral/dead/invalid/unloaded targets, enforces an inclusive 100-block pre-fire gate from gunner eye
  to target body center (`engagementDistanceSqr`/`withinEngagementDistanceSqr`, 100 allowed, >100 rejected),
  gunner-eye LOS (`visibilityOf(gunner, target)`), native readiness (`canShoot`/not reloading) and aim alignment
  (`gunnerAimDot >= 0.99`). Only after all gates pass does it assign the live Mob target, enabling SW's own
  native AI firing loop (`VehicleEntity.baseTick`: canShoot + aimed <4deg -> `VehicleEntity.vehicleShoot`) which
  consumes native ammo, obeys native heat/reload state, spawns native projectiles and applies native damage.
  Any gate failure clears the Mob target so native SW cannot fire. Manual/direct `fireStation`/`vehicleShoot`
  calls are not gated. `NpcFactionTargetGoal`/`TradeCaravanHostileTargetGoal` skip seated passengers so their
  own target goals cannot bypass the controller; cleanup clears targets and dismounts crew on disband, death,
  invalid target, vehicle destruction/decommission and inactive formation.
- Driver fix retained: `driveVehicleWithNativeInputs` starts the native SW engine (`setEngineStart`/`Over`) so
  track energy/input update proceeds; FC-04 navigation uses real PathNavigation with bounded obstacle detours.

### Dedicated-server runtime evidence on `f2c6397` (disposable worlds, RCON 25575, real SW 0.8.9.2)

- **TA-GUNNER 38/38 PASS**: real `bmp_2`, driver seat0 + gunner seat1 `MG1`; native station ready; target
  runtime phases 50/99/99.9999 allowed (exact 100.0 inclusive boundary unit-tested) with real ammo consumption and target health loss (e.g. 50: 20+ rounds and
  health drop), 100.02/101/120 rejected with rangeRejected increments and unchanged ammo; 99→120→99 boundary
  crossing resumes fire; friendly/neutral contacts/fire rejected; LOS wall blocks then resumes; manual direct
  native `vehicleShoot` burst at 120 fires, consumes ammo and damages target while AI request count stays 0;
  dead target rejected; disband dismounts driver/gunner.
- **TA-GUNNER-RESTART prepare 7/7 + verify 8/8 PASS**: active gunner state saved with target moved beyond the
  AI cap/observer radius (ammo/health conserved in quiet window); save/stop/restart same world; records,
  vehicle entity and crew seats restore identically, exactly one gunner entity and 2 passengers, native ammo
  restored exactly (2051→2051) with no duplication; moving target back into range/LOS triggers observer
  re-detection, controller resumes, fireRequests>0, ammo consumed and target health drops (e.g. 1024→773);
  disband cleanup dismounts crew.
- **Regression scenarios re-run on f2c6397**: TA-FIRE 20/20 (real SW glock/M4/AWM/RPG; out-of-range no ammo/
  damage, in-range native fire + damage, wall LOS blocks; assertions use native clamped 1024 max health),
  TA-SCHED 27/27 (80 formations/160 observers, 64-scan budget, deferral, cache, cap 16 eviction, 1200-tick TTL),
  TA-VEH 13/13 (real bmp_2 engine start, movement/steering, disband stop/release), TA-NAV 7/7 (real NPC FC-04
  obstacle detour and arrival, no teleport).
- **Automated**: JUnit 958/958 (0 failures/errors/skipped; added `VehicleGunnerContractTest`: inclusive 100
  boundary, target filtering, graceful unavailable adapter); GameTests 93/93 fresh isolated (added
  `VehicleGunnerGameTests` in isolated batch `vehicle_gunner`: native bmp_2 station fire consumes ammo and
  damages real zombie target; controller mounts crew and disband cleans targets/crew); `test build
  validateReleaseLicensing` successful (licensing 0 errors/0 warnings). JAR 3,521,578 bytes, 1,087 entries,
  SHA-256 `1E9EE7679B9406860D157CD2F7B573B8C5E08EEDE1BB54563946F5C24C22B38F`.
- **Evidence:** `build/runtime-evidence/generation_3_1_autonomous_vehicle_gunner/` incl. results, logs,
  transcripts and Non-Execution Register.

- **QA P1 remediation (code `f2c6397`)**: the engagement gate is now literally revalidated at the native SHOT tick,
  not only every 5 controller ticks. `NpcEntity.getTarget()` consults
  `FactionWarfareService.isVehicleGunnerTargetValid(gunner, target)` on every read while the gunner is a managed
  vehicle gunner: registered authorization must match and the target must be alive/loaded/hostile, within the
  inclusive 100-block gunner-eye range and visible from the gunner eye. Superb Warfare's `VehicleEntity.baseTick`
  calls `Mob.getTarget()` before `canShoot`/aim/`vehicleShoot`; stale targets now return null and are cleared
  immediately. Native `canShoot` and the <4 degree aim check remain the native layer's own per-shot gates. A dedicated
  GameTest (`controllerTargetGateIsRevalidatedAtReadAndClearsOnDeath`) authorizes a real controller target, moves the
  target to 101 blocks and verifies `getTarget()` returns null without waiting for a ticker pass, reauthorizes on
  return, then kills the target and verifies `getTarget()` returns null; it runs in isolated batch `vehicle_gunner_gate`.
  The same remediation also: disables seated NPC melee (`NpcEntity.doHurtTarget` returns false while mounted); clears
  managed/auth state, Mob targets and native AI target UUID in disband/destroy/decommission/dead-vehicle cleanup paths;
  rotates the per-formation 4-vehicle budget cursor; and removes the fixture military-vehicle record in harness cleanup.
- **QA round-2 N1 remediation and deterministic eviction**: ejected/removed crew no longer retain permanent
  managed-gunner taint: `managedGunnerVehicles` maps gunner UUID to vehicle entity UUID and
  `clearManagedGunnersForVehicle` purges managed/auth state and Mob targets by vehicle mapping even when crew
  are already on foot (SW wreck `ejectPassengers` or vehicle removal), called from `clearGunnerTarget`,
  `releaseVehicleControls` and dead-vehicle cleanup; controller also treats native `VehicleSnapshot.wreck()` as
  inactive and calls release/clear. Dynamic GameTest now also stops riding before disband and asserts the
  ejected gunner is no longer managed and has no target. Also fixed deterministic contact-cap eviction:
  when the map is full at the same tick, an incoming lower-priority (lower UUID) contact is rejected instead
  of evicting a higher UUID, so eviction is order-independent (TA-SCHED 27/27 on fresh world and retry).
- **QA P2 documentation/evidence accuracy remediation**: runtime range phase distance is 99.9999 (exact 100.0 inclusive
  boundary is asserted by `VehicleGunnerContractTest`); GameTest native-fire assertions check fired calls > 0, ammo
  decrease and real target damage; lifecycle cleanup statements are qualified to distinguish runtime-tested disband/
  restart/target-death paths from source-reviewed vehicle-destruction/decommission cleanup (no dedicated fault-injection
  scenario executed); QA report and Non-Execution Register are in the evidence directory.

### Remaining limitations / not executed

- No integrated dedicated-server + real-client multiplayer/scale soak for the gunner controller; all runtime
  runs used disposable worlds and permission-4 NF_TACTICAL_HARNESS RCON commands.
- AI gunner target selection is bounded to hostile NPC formation contacts (friendly/neutral/dead/invalid and
  players are not AI gunner targets); manual firing remains the native SW path.
- Vehicle-mounted 100-block range uses the documented gunner-eye→target-body-center convention; MG stations
  consume native container/backup ammo directly (no magazine reload cycle), while `canShoot`/heat/ammo still
  gate every native shot.
- Produced evidence on `f2c6397`; independent QA report and local bundle are recorded separately after this
  documentation commit.
