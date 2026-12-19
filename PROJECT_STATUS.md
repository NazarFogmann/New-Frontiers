# New Frontiers Project Status

**Current branch:** `main`
**Current milestone:** Generation 3.1 Faction Warfare & Military Campaigns **PARTIALLY COMPLETE (core implemented, integrated validation outstanding)**: schema 27 additive faction relation/war/formation/campaign/battle/doctrine stores; `FactionWarfareService` schedules bounded strategic and battle passes; factions can autonomously declare wars, mobilize resident NPCs as military manpower, create capture campaigns, move infantry by real path navigation, occupy settlements for 1200 ticks and capture via existing `SettlementService.capture`, conclude wars and restore diplomacy. Real SW vehicles/mortars can be assigned to formations; real seated NPC drivers use native SW engine-seated input control (TA-VEH 13/13), FC-04 NPC navigation passes TA-NAV 7/7, and real autonomous vehicle gunners occupy separate native SW weapon seats with inclusive 100-block gunner-origin engagement gating, LOS, deterministic hostile formation contacts, native ammo/projectiles/damage and restart persistence (TA-GUNNER 38/38, TA-GUNNER-RESTART 7/7+8/8). Commands, persistence migration, 958/958 JUnit and 93/93 GameTests pass; real SW firearm combat GameTest passes; dedicated-server battlefield campaign executed with real client screenshots; remaining gaps in docs/BATTLEFIELD_RUNTIME.md. No Gen3.1 campaign is claimed complete until integrated multiplayer/scale validation. Settlement Generation 3.0 remains PARTIALLY COMPLETE; Artillery & Military Transport remains COMPLETE for its simplified scope. Previous infrastructure/railway/Generation 2.9 work remains complete as documented separately.
**Current persistence schema:** 27 (schema 22 living-settlement states; schema 23 adds `settlementLiquidationRecords`; schema 25 adds `settlementDevelopmentProjects`; schema 26 adds `militaryVehicles`, `militaryForwardHeadquarters`, `militaryOutposts`, `militarySupplyReceipts`; schema 27 adds `factionRelations`, `wars`, `militaryFormations`, `campaigns`, `battles`, `factionDoctrines`; additive migrations verified with NBT fixtures/tests).
**Dependencies:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0, Superb Warfare 0.8.9.2 mandatory/unbundled.
**Verification:** 958/958 JUnit tests (151 suites), 93/93 required GameTests in fresh isolated GameTestServer worktree, dedicated-server liquidation/construction/Artillery & Military Transport runtime evidence (real SW lav_25 + mortar, HQ real SW sandbag deployment, actual mortar shell replenishment/firing, outpost maintenance/refill over 24000 game ticks with restart persistence, enemy/ownership/unloaded safety), dev/release licensing 0 errors/0 warnings, full build successful. See `docs/GENERATION_3_0_TRANSACTION_RECOVERY.md`, `docs/GENERATION_3_0_RUNTIME_VALIDATION.md`, `docs/GENERATION_3_0_QA_CLOSURE.md`, `docs/GENERATION_3_0_DEVELOPMENT_EXECUTION.md`, `docs/ARTILLERY_MILITARY_TRANSPORT.md`, `docs/SUPERB_WARFARE_MORTAR_RESEARCH.md`, `docs/evidence/artillery_military_transport/`, `docs/evidence/generation_3_0_construction/` and prior generation docs.
**Known deferred / environment-limited items:** optional Xaero rendering absent in available runtime (no-Xaero path verified for two clients), protected production-world schema copy migration not performed (representative fixtures verified), live organic construction event not observed on tested terrain, process-kill mid-write crash injection not performed, automated station rebuild/reassociation and material-backed curve/tunnel repair deferred (station recorded MANUAL_REQUIRED), Xaero/rendering of new railway markers NOT VERIFIED; see `docs/GENERATION_2_10_RAILWAY_SECURITY_MAINTENANCE.md` and `docs/GENERATION_2_9_QA.md`.

## Generation 3.1 autonomous vehicle gunner closure (final code HEAD f2c6397)

- Real Superb Warfare 0.8.9.2 native gunner station support added to the reflective adapter and `FactionWarfareService`
  (`VehicleGunnerTicker` 5-tick pass, bounded 4 vehicles/formation; real NPC driver seat 0 + separate NPC gunner seat 1).
- Pre-fire decision gate: deterministic hostile formation-contact target latch, friendly/neutral/dead/invalid/unloaded
  rejection, inclusive 100-block gunner-eye→target-center range (100 accepted, >100 rejected), gunner-eye LOS,
  native `GunData.canShoot` readiness and HUD aim alignment; allowed targets enable SW's own native Mob AI firing
  loop (native ammo, heat/reload state, projectile and damage). Manual/direct `vehicleShoot` remains unaffected.
  Seated passengers skip independent target-acquisition goals; disband/death/destruction/decommission/inactive
  formation cleanup clears targets and dismounts crew. Vehicle driver engine-start fix and FC-04 navigation remain.
- Dedicated-server runtime on f2c6397: TA-FIRE 20/20, TA-SCHED 27/27, TA-VEH 13/13, TA-NAV 7/7, TA-GUNNER 38/38,
  TA-GUNNER-RESTART prepare 7/7 + verify 8/8 (save/stop/restart exact ammo/crew persistence, no duplicates,
  re-detected target and resumed native damage). Automated: JUnit 958/958, GameTests 93/93 fresh isolated,
  build + dev/release licensing pass; JAR 3,521,578 bytes / 1,087 entries SHA-256
  `1E9EE7679B9406860D157CD2F7B573B8C5E08EEDE1BB54563946F5C24C22B38F`. Evidence:
  `build/runtime-evidence/generation_3_1_autonomous_vehicle_gunner/`.
- QA P1 remediation on exact final code HEAD `f2c6397`: literal pre-fire validation now runs in
  `NpcEntity.getTarget()` on every native SW AI tick (authorization + target alive/loaded/hostile + inclusive
  100-block gunner-eye range + gunner-eye LOS); out-of-range/dead reads return null immediately and clear the
  target. Death/destruction/decommission cleanup paths clear managed/auth state, Mob targets and native AI
  target UUID; seated NPC melee disabled; per-formation vehicle budget cursor rotates. GameTest count is now
  93/93 (isolated batches `vehicle_gunner` and `vehicle_gunner_gate`); runtime TA-GUNNER/restart and
  TA-FIRE/SCHED/VEH/NAV re-run PASS on f2c6397 (see evidence results and QA report).
- Remaining limits: no integrated multiplayer/scale soak for gunner path; test-only RCON harness uses disposable
  worlds; AI gunner contacts are hostile NPCs only; MG stations use native container/backup ammo (no magazine
  reload cycle).
