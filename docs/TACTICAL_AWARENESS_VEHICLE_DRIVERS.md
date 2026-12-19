# Generation 3.1 — Tactical Awareness, Weapon Ranges & Native Vehicle Drivers

Status: **PARTIALLY COMPLETE (implementation + automated tests; dedicated-server/client runtime for the new
features NOT RUN in this pass)**.

## Shared formation awareness

- Detection radius: **50 blocks** (`FactionWarfareService.DETECTION_RADIUS`), measured center-to-center
  (observer position to target position); distance is independent of weapon engagement range.
- Server-authoritative line of sight (`hasVisualLineOfSight`): ray from observer eye position to target
  head (eye) and torso/center samples via `level.clip` with `ClipContext.Block.COLLIDER` and
  `ClipContext.Fluid.NONE`. This follows vanilla collision semantics for solid blocks, closed/open doors,
  glass, leaves, fences, slabs, stairs and terrain. No sound detection; no special material rules.
- Chunk safety: both observer and target chunks must already be loaded; unloaded chunks are not treated as
  transparent and are never force-loaded.
- Formation contacts (`FormationContact`) are stored per formation in memory, capped at 16 contacts per
  formation, TTL 1200 ticks. A contact stores target entity UUID, last-known block position, original
  detector UUID, first detected tick and last refreshed tick. Re-detection by any member updates the
  position/time without duplicating contacts; lost visual contact leaves last-known position unchanged.
  Contacts are not persisted across restarts (cleared on stop/restart; formations re-acquire visually).
- Access is scoped to the observer's own active `MilitaryFormationRecord`; contacts are removed when a
  formation disbands. `ArmoryService.selectTarget` and `NpcFactionTargetGoal` use direct 50-block
  LOS detection plus shared contact (only when the member has visual LOS to the resolved target); otherwise
  ranged NPCs navigate toward the contact's last-known position. Detection pass is bounded: at most 64
  formations and 4 members each per battle pass (every 20 ticks).

## Centralized weapon engagement ranges

`WeaponRangeRegistry` is the single authoritative catalogue; distances are blocks from shooter eye to
target body center at the firing decision. Categories/limits:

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
| VEHICLE_MOUNTED | 100 | vehicle weapon API (`vehicleMountedRange`) |
| MORTAR | native infinity | mortar (native SW range preserved) |
| MELEE | 3 | swords (iron/wooden/stone/diamond/netherite) |
| UNKNOWN | 10 | conservative fallback; never 100 |

Enforcement: `ArmoryService.tickFirearm` reads the actual main-hand weapon ID and computes max range
before ammo checks or `SuperbWarfareGunBridge.shoot`; distance > max navigates and sets
`armoryLastFireResult="out_of_range"` without consuming ammo. Crossbow uses 20 blocks; melee 3 blocks.
Valid native SW firing/reload/ammo/projectile behavior is unchanged inside range. Mortars continue to use
native SW firing through `MilitarySupportService.fireMortar` (no infantry cap).

## Native NPC vehicle drivers

- `FactionWarfareService.moveFormations` selects a real living formation member NPC as driver and seats it
  in the real SW vehicle (`startRiding`, then native `changeSeat(entity, 0)` when available). It verifies
  the NPC is `getFirstPassenger()` before applying control; no duplicate driver is created per tick.
- Control uses SW-native vehicle state setters via reflection: `setForwardInputDown`, `setBackInputDown`,
  `setLeftInputDown`, `setRightInputDown`, `setSprintInputDown` (based on yaw error / distance to target).
  No delta movement, teleport, coordinate snap, or virtual mirror is used.
- Driver is identified by membership in the formation's persistent member list; riding relationship is
  saved by vanilla entity passenger persistence. Unloaded chunks are skipped; dead/missing drivers are not
  replaced until another living formation member is available. No new schema field added.
- Known SW requirement: engine power is active only when `getFirstPassenger()` is non-null; actual runtime
  movement/turning/persistence for the NPC driver has NOT yet been verified on a dedicated server in this
  pass. This feature must be treated as **implemented but runtime-unverified** until TA-06/TA-07 run.

## Generation 3.1 reliability findings

- **Caravan GameTest**: failure "temporary escort inflated permanent settlement population" traced to
  `NpcService.delete` skipping settlement population reconciliation for temporary escorts (non-residents).
  Fixed by always calling `syncSettlementPopulation` after NPC deletion (covers escorts too). Final fresh
  GameTests 90/90 passed once (earlier flaky failure not observed in final run).
- **battleEvidence isolation**: removed the participant-empty fallback; evidence now returns 0 when the
  campaign/battle has no concrete participant entity UUIDs, so unrelated cross-faction engagements cannot
  satisfy victory. Runtime adversarial stale-evidence evidence from prior closure remains valid.
- **FC-02 ammo restart persistence**: not rerun on this candidate (prior closure raw evidence exists for
  M4 loaded=10 after restart; new reload raw monitor exists from previous mission).
- **FC-04 navigation/visual**: still PARTIAL (obstacle wall route observed; uneven-mound traversal and
  matching screenshot not proven; previous screenshot rejected as fixture evidence).
- **Vehicle BR-08/FC-21**: previously BLOCKED for lack of native driverless control; this mission adds a
  real seated NPC driver path, but native driving is not yet runtime-verified.

## Automated verification

- JUnit: 954/954 tests, 150 suites, 0 failures/errors/skipped (includes WeaponRangeRegistryTest and
  CaptureFaultInjectionTest).
- GameTests: 90/90 required passed in fresh worktree at `095fa1d` (includes new
  TacticalAwarenessGameTests visibility/LOS/radius test).
- Build success; dev/release licensing 0 errors/0 warnings.
- JAR: `newfrontiers-0.1.0.jar`, 3,389,490 bytes, 1,067 entries, SHA-256
  `5C20D77AE9195D56DF274962C4A9AD04894C76116761D82195233E13CE3D9C0C`.

## Not verified / limitations

- Dedicated-server runtime for shared awareness, LOS walls/partitions, range boundaries (pistol 10, rifle 20,
  sniper 40, RPG 40, vehicle 100), vehicle driver movement/turning/restart/destruction, FC-02 restart,
  FC-04 new fixture, and client screenshots was NOT executed this pass. New GameTest only covers basic
  LOS wall/opening/radius; shared contact behavior and weapon gate runtime are unit/source-verified only.
- Shared contacts are in-memory (reset on restart), per documented policy.
- Vehicle driver runtime may require additional SW seat/input compatibility work if native inputs do not
  respond for non-player passengers.
