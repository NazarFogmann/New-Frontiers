# Settlement Generation 2.7 - NPC Daily Life & Work Schedules

**Status:** COMPLETE for the Generation 2.7 mission scope. New Frontiers NPCs now follow
server-authoritative, persisted daily routines: travel to legitimate completed worksites, work,
return to real reserved beds, sleep through real bed blocks, fall back safely when no bed or safe
dimension is available, and yield to combat before resuming their routine.

**Platform:** Minecraft **1.21.1**, NeoForge **21.1.268**, Java **21**.
**Dependencies:** Create 6.0.10, Kotlin for Forge 5.13.0 and Superb Warfare **0.8.9.2** remain
mandatory and unbundled. No Superb Warfare or other third-party code, assets or JARs are copied or
bundled. Generation 2.6.1 Superb Warfare explosion protection, Generation 2.6 armories/firearms/
recovery/economy, 2.5 cartography, 2.4 protection/lifecycle/economy, 2.3 construction/footpaths and
the default 34-structure contract are preserved. High-bank cliff bridge hardening remains
deferred/NOT VERIFIED from Generation 2.4.

## 1. Delivered model

- **Schedule phases (`SchedulePhase`):** world `level.getDayTime()` based, configurable boundaries
  with documented defaults: MORNING `[23000,24000) U [0,1000)`, WORK `[1000,11000)`,
  EVENING `[11000,13000)`, NIGHT `[13000,23000)`. Phase transitions are deterministic; stopped
  daylight cycle keeps a stable phase and restart recomputes from persisted world time.
- **Activities (`DailyActivity`):** `IDLE`, `TRAVEL_TO_WORK`, `WORKING`, `TRAVEL_TO_BED`,
  `SLEEPING`, `RESTING`, `COMBAT`, `WORK_UNAVAILABLE`, `SLEEP_UNAVAILABLE`; persisted schedule
  also records `status` (`OK`, `NO_WORKPLACE`, `NO_BED`, `PATH_UNAVAILABLE`, `DIMENSION_UNSAFE`,
  `SETTLEMENT_INACTIVE`, `DEAD`) and monotonic `revision`.
- **Worksites:** derived only from existing completed `BuildingInstance` records of the NPC's
  settlement and loaded chunks; `BuildingDefinition.workplaceJobs` bounds capacity; role/category
  compatibility (`CIVILIAN` agriculture/food/workshop/storage/commercial/non-tower public;
  `GUARD` military/observation/civic hall; `RIFLEMAN`/`SNIPER` military/observation;
  `ANTI_ARMOR` military). Standing positions are validated (air above, solid below) at functional/
  entrance offsets and then a bounded footprint scan. Assignment is deterministic by lowest
  occupancy then building UUID. No building is fabricated or force-loaded. NPCs travel with real
  `PathNavigation` via `NpcDailyRoutineGoal` (goal priority 6, below melee combat priority 2); no
  teleporting is used by routine movement.
- **Beds:** discovered only from real `BedBlock` blocks in loaded chunks: completed settlement
  building footprints plus a bounded configurable horizontal/vertical radius around home. Foreign
  protected-claim beds are rejected. Beds are normalized to the canonical head position and keyed
  by `dimensionId|bedPos.asLong()`. Deterministic selection sorts by distance to home then
  coordinates. Beds are never fabricated, and chunks are never force-loaded for discovery or
  routing.
- **Reservations and sleeping:** `BedReservationRecord` tracks owner NPC, settlement, dimension,
  canonical bed head, revision, active state and tick. Only the reservation owner may occupy the
  bed; players or other entities sleeping at/occupying a bed invalidate the reservation. Actual
  sleep uses `LivingEntity.startSleeping(head)` / `stopSleeping()`, producing real vanilla
  `SLEEPING` pose, synced entity data and `OCCUPIED` bed state. Sleeping is allowed only in
  dimensions where `BedBlock.canSetSpawn(level)` is true; otherwise the NPC stays awake with
  `DIMENSION_UNSAFE` / `SLEEP_UNAVAILABLE` fallback at a validated home target.
- **Reservation lifetime:** retained across day wake and combat wake so the NPC can return to its
  own bed; released on death, removal, settlement removal/inactivation, bed destruction, invalid
  bed/foot, occupancy by another entity, or exhausted path failure. Startup self-heals a stale
  `OCCUPIED` bit when its NPC sleeper was not restored and no real sleeper/reservation occupant is
  present at the bed head.
- **Combat/emergency override:** `DailyLifeService.onNpcTick` runs before `super.tick` in
  `NpcEntity`. A live target, hurt or recent attacker wakes a sleeping NPC immediately (retaining
  bed reservation), stops routine movement and sets `COMBAT`. After danger ends a bounded 60-tick
  combat hold prevents oscillation, then the NPC resumes its phase routine (travel/work/bed/
  fallback). Combat armed behavior remains the existing Generation 2.6 native Superb Warfare
  weapon pipeline.
- **Client sync:** `NpcEntity` publishes synced activity, phase, status and revision through
  `SynchedEntityData`; vanilla sleeping pose/name rendering plus server diagnostics expose the
  routine state. No new custom HUD/UI was added.
- **Bounded scheduling/navigation:** `DailyLifeService` runs as scheduler task `dailylife:tick`
  (default interval 20 ticks, max 32 NPCs per pass, round-robin cursor, bounded 512-entry transient
  backoff maps). Pathing uses retry cooldown (default 40 ticks) and max failures (default 3), then
  clears/rejects the unreachable target with `PATH_UNAVAILABLE` before periodic bounded retry.
  Bed discovery cache TTL is 100 ticks and scan limits are bounded. Tasks avoid per-tick global
  scans, force-loading, or unbounded queues.
- **Diagnostics/commands:** permission-level-2 `/newfrontiers dailylife status|reconcile|inspect
  <npc-uuid>|reservations`. `status` reports phase/dayTime/pass timings/counts; `inspect` reports
  persisted schedule/worksite/bed/reservation plus entity pose/sleep/synced-state/emergency.

### Configuration (`NewFrontiersConfig` server config)

| Key | Default | Range |
|---|---|---|
| `scheduleIntervalTicks` | 20 | 5..1200 |
| `scheduleMaxNpcsPerPass` | 32 | 1..512 |
| `scheduleMorningStart` | 23000 | 0..23999 |
| `scheduleWorkStart` | 1000 | 0..23999 |
| `scheduleEveningStart` | 11000 | 0..23999 |
| `scheduleNightStart` | 13000 | 0..23999 |
| `scheduleBedSearchRadius` | 16 | 2..48 |
| `scheduleBedSearchVerticalRadius` | 6 | 1..32 |
| `schedulePathRetryCooldownTicks` | 40 | 5..400 |
| `scheduleMaxPathFailures` | 3 | 1..10 |

## 2. Persistence and schema 16

`NewFrontiersWorldData` advances additively from schema 15 to **schema 16**; schema 15 saves
migrate with a real `migrateV15ToV16` that preserves every prior tag and creates empty
`npcSchedules` and `bedReservations` lists (no schedules, beds, reservations or NPCs fabricated).
No prior migration or persistence semantics were removed.

- `npcSchedules` (`DailyScheduleRecord`): keyed by NPC UUID; fields `npcId`, `settlementId`,
  `factionId`, `profile`, `phase`, `activity`, optional `worksiteId`/`worksitePos`, optional
  `bedReservationId`/`bedPos`/`bedDimension`, `revision`, `updatedTick`, `status`.
- `bedReservations` (`BedReservationRecord`): keyed by dimension + canonical bed head; latest
  record per bed holds active/released state, owner NPC/settlement, revision and tick; history for
  other beds remains bounded by the set of discovered beds.
- Validation/quarantine: unknown phase/activity, missing/malformed UUIDs, incomplete bed fields,
  invalid dimension ids, negative revisions/ticks, or unknown NPC/settlement references on store
  writes fail validation; malformed NBT records are quarantined in existing `rejected` storage
  without deleting valid records; unknown/future schemas remain read-only as before.
- Restart safety: persisted phase/activity/worksite/bed/reservation state is loaded and reconciled
  against actual loaded entities/world blocks; sleeping NPCs retain reservation identity across
  restart; no loaded chunk/large region is forced. `NewFrontiersConfig` defaults are used if
  config is not loaded (unit tests/early startup).

Core files: `com.newfrontiers.dailylife.{DailyLifeService, NpcDailyRoutineGoal, DailyScheduleRecord,
BedReservationRecord, SchedulePhase, DailyActivity}`, `DailyLifeCommands`, schema/stores in
`NewFrontiersWorldData`, hooks in `NpcEntity`/`NpcService`/`ServerLifecycle`, config keys in
`NewFrontiersConfig`, and command registration in `NewFrontiersCommands`.

## 3. Automated verification

- **JUnit (PASS): 602/602 tests, 0 failures/errors/skipped** (`reports/validation/junit_full.log`).
  `DailyLifeTest` contributes 5 tests: phase boundaries/wrap/stopped time/custom boundaries; record
  serialization/validation/malformed rejection; schema 15->16 additive migration and quarantine;
  role-category compatibility matrix; monotonic record transitions and unknown-reference rejection.
- **GameTests (PASS): 55/55 required tests** (`reports/validation/gametest_full.log`), including new
  `DailyLifeGameTests.dailyLifeWorksiteBedSleepAndDestroyedBedFallback` which runs against the real
  server runtime: daytime completed-building worksite assignment, night bed reservation and actual
  `startSleeping`/SLEEPING pose, active reservation persistence, then bed destruction releasing the
  reservation and falling back to `SLEEP_UNAVAILABLE`/`NO_BED` with the NPC awake.
- **Licensing (PASS):** dev and release validation `errors=0 warnings=0` on 454 source/config files
  and 46 resource files; release validation inspected the built JAR.
- **Build (PASS):** `newfrontiers-0.1.0.jar` 2,298,054 bytes, 773 entries, SHA-256
  `9e356c4ae8efcb1211027e10d7e42c9e283c680846470bf8fb68f20ed92ad4b6`; 0 nested JARs, 0 bundled
  third-party classes; 14 daily-life entries present; `newfrontiers.mixins.json` and both 2.6.1
  protection mixin classes present; Superb Warfare remains `type="required"` with range
  `[0.8.9.2,0.9.0)`. See `reports/jar_inspection.json`.

## 4. Isolated runtime acceptance

All evidence is relative to ignored `run/asset_pipeline/settlement_generation_2_7/` (fresh world
`NF_Settlement_Gen27`, port 25578, RCON 25588). Rebuildable setup scripts live in `tools/`
(`setup_world.py`, `setup_npcs.py`, scenario drivers). The fresh world contains 4 settlements:
ModernTown (NWU, town, 8 completed buildings), PreTown (ECL, village, 4 buildings), NoBedTown (EP,
town, 3 buildings), LimitedVillage (unaffiliated, village, 3 buildings); 18 real completed buildings
total via `construction planat`/`advanceall` with real reserved materials; 15 live acceptance NPCs
with real 2.6 armory loadouts plus the 4 persisted Founder records = 19 schedules; 7 physical real
red beds on valid open ground beside homes (4 ModernTown, 2 PreTown, 1 LimitedVillage; NoBedTown 0
beds). No beds/blocks were fabricated by 2.7 code; beds were placed as deliberate physical test
fixtures.

| Scenario | Result | Evidence (`reports/validation/`) |
|---|---|---|
| Day/morning travel, arrival, phase work; evening bed travel; night allocation; capacity; fewer beds; no-bed fallback; performance snapshot | PASS - all 15 alive NPCs worked at completed settlement buildings (capacity counts within `workplace_jobs`); evening travel-to-bed/resting; at settled night 7/7 physical beds occupied with 7 active unique reservations (7 unique NPCs); LimitedVillage 1 sleeping/2 `SLEEP_UNAVAILABLE`; NoBedTown 3 `SLEEP_UNAVAILABLE` and 0 beds; detailed per-NPC snapshots and timing samples in log | `day_work_evening_night.txt` |
| Bed destruction during sleep and restore | PASS - sleeping `Guard_Modern` at `22,100,33` woke immediately on bed removal, reservation `active=false`, `bed=-`, `SLEEP_UNAVAILABLE`/`NO_BED`; after restoring the real bed and moving the NPC home it re-travelled, slept in the same bed with a new active reservation and `OCCUPIED=true` | `bed_destroy_restore.txt` |
| Worksite building destroyed/unavailable and restored | PASS - `Pre_Guard` working at the completed PreTown barracks; blocking/destroying the expanded barracks footprint cleared its worksite (`worksite=-`, `WORK_UNAVAILABLE`/`NO_WORKPLACE`, no teleport); restoring the 138 blueprint cells let it reassign to the same building, travel by PathNavigation and return to `WORKING` at `243,101,12`; other PreTown NPCs stayed `WORKING` | `worksite_destroyed_restored.txt` |
| Unreachable worksite/path failure/backoff/recovery | PASS - caged `Pre_Guard` stayed at `250,100,50` (no teleport); observed `PATH_UNAVAILABLE`, then `WORK_UNAVAILABLE` with `worksite=-`; path failure counter advanced bounded 23->27 without loop explosion; removing the cage let it retry, travel and reach `WORKING` after 26 s | `worksite_unreachable_recovery.txt` |
| Combat interrupts sleep and work; weapon use preserved; routine restoration | PASS - sleeping `Rifleman_Modern` acquired hostile target, woke to `COMBAT` (bed reservation retained), killed the zombie with native AK fire (`Ammo` 22->13), held 60 ticks then re-entered `SLEEPING` in the same bed with the same active reservation within 4.63 s. Working `NB_Guard` switched `WORKING`->`COMBAT`, fired native Glock (`Ammo` 7->2, `fire=fired:native`), then returned to `WORKING` at the unchanged worksite within 4.02 s | `combat_interrupt_restore.txt` |
| Unsafe dimension (Nether) fallback | PASS - temporary real Nether settlement/loaded platform/NPC `Nether_Resident`: at night status `SLEEP_UNAVAILABLE`/`DIMENSION_UNSAFE`, `bed=-`, `sleeping=false`, pose `STANDING`; cleanup deleted test NPC/settlement and schedules returned 21->19 | `unsafe_dimension_nether.txt` |
| Restart during sleep + no-bed night | PASS - before clean stop/relaunch 7 sleepers had 7 active reservations; after restart the exact same 7 reservation IDs/beds were active, the same 7 NPCs were `SLEEPING` with `OCCUPIED=true`, and 8 sleeping-capacity NPCs retained `SLEEP_UNAVAILABLE`/`NO_BED` | `restart_sleep_nobed.txt` |
| Restart during work and during live combat | PASS - work restart preserved all 7 active reservations, all 15 NPCs alive with worksites and working/travel resumed; combat restart preserved `COMBAT` + live target after relaunch, native zombie remained, and after target removal recovered to `WORKING` at the same worksite | `restart_work_combat.txt` |
| Real client sync + player bed occupancy | PASS - actual NeoForge 1.21.1 client `Dev` joined isolated server; `Dev` (operator + auditable protection admin bypass; client test keybind bound Use to `u`) right-clicked a reserved unoccupied bed at night using the client's normal bed/sleep flow; bed `OCCUPIED=true`, screenshot `reports/screenshots/client_player_sleeping.png` (`Sweet Dreams`); owner `AntiArmor_Modern` released its reservation (`active=false`, status `NO_BED`, awake) while the player remained asleep. Vanilla all-players-sleeping then woke the player; before the NPC re-acquired the bed the bed was observed vacated (`OCCUPIED=false`), then the NPC claimed it with a new active reservation and slept (no overlapping occupancy); final 7 active unique reservations | `player_bed_occupancy.txt`, `reports/screenshots/client_player_sleeping.png`, `client_player_sleeping_release.png`, `client_join.png`, `client_bed_aim.png`, `client_after_click.png` |
| Performance sample | PASS - 19 schedules (15 live + 4 founders), 15 samples each at 1 s: NIGHT max `lastPassMs=1.967`, avg `0.439`, work=19, 15 passes/15 s, `pathFailuresDelta=0`; WORK max `0.148`, avg `0.101`, work=19, 15 passes/15 s (wake transition path failures +7 bounded); scheduler passes stay at configured 20-tick cadence | `performance.txt` |
| 2.6.1 protection regression in 2.7 sandbox | PASS - restarted sessions logged one verified `Superb Warfare explosion protection active: Superb Warfare 0.8.9.2 custom explosion hook verified` per start; `newfrontiers protection status` reported `superbwarfareExplosions=[status=ACTIVE ...]`; no 2.6.1 mixin/protection code changed in 2.7. Full 2.6.1 runtime acceptance remains in `run/asset_pipeline/settlement_generation_2_6_1/` | server logs, `player_bed_occupancy.txt` status header |

Runtime observations:
- Player-local vanilla sleep in a single-player-online server completed the night after ~100
  ticking sleep ticks, waking `Dev` automatically; the evidence records both the player-sleeping
  window (reservation released, no NPC sleeping there) and the post-wake reallocation with no
  overlap. More players online would keep the player asleep until all sleep.
- During phase transitions several temporary `PATH_UNAVAILABLE` retries occurred while NPCs
  navigated around the test platform/buildings; all recovered/bounded within configured retry
  limits and did not leave reservations or schedules corrupted.
- The client used a test-only keybind change (`key_key.use:key.keyboard.u`) because the sandbox
  automation cannot inject a reliable synthetic right mouse click; gameplay used the normal client
  Use/sleep code path. `Dev` received operator + persisted `newfrontiers protection bypass Dev
  true` so settlement protection allowed the interaction (recorded as admin bypass).
- The real client was closed while idle after evidence capture; the final test/build used CLI
  tools and dedicated server state.

## 5. Known limitations and explicit non-claims

- Acceptance population is bounded (19 schedules, 15 live NPCs, 7 beds in a fresh isolated world);
  no 1,000-NPC stress test or long-duration profiler trace was performed. Performance numbers are
  bounded samples, not a guarantee.
- Worksite/bed discovery intentionally requires loaded chunks and real persisted completed
  buildings/physical beds; unloaded or unbuilt structures are never force-loaded/fabricated.
- Only one real client joined for 2.7 acceptance; simultaneous multi-client sleep/interaction and
  custom client schedule UI were not tested. Client evidence covers join, rendered sleeping NPCs
  and player bed usage; it does not manually exercise every keybind/inventory click.
- Routine movement uses vanilla `PathNavigation`; extremely complex terrain/doors may still yield
  temporary `PATH_UNAVAILABLE` and fallback rather than teleporting or force-loading.
- Sleep uses vanilla bed rules (`BedBlock.canSetSpawn`, OCCUPIED state, player/other occupancy);
  unsafe dimensions intentionally keep NPCs awake with `DIMENSION_UNSAFE`.
- High-bank cliff bridge hardening remains **NOT VERIFIED / deferred** from 2.4; no 2.3/2.4
  generation or bridge code was changed in 2.7.
- Superb Warfare 0.8.9.2 remains exact-version coupled for 2.6/2.6.1 armories/firearms/explosion
  protection; no SW code/assets/JAR are bundled.
- The Nether acceptance settlement/NPC was a temporary scenario fixture and was deleted afterward;
  only the four overworld 2.7 acceptance settlements and 15 live NPCs (+ Founders) remain.
- No new third-party dependencies or copied assets were introduced by 2.7.
