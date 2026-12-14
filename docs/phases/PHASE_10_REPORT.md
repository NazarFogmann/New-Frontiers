# Phase 10 Final Report - Superb Warfare Integration

**Date:** 2026-12-14
**Status:** COMPLETE
**Tag:** `phase-10-final`
**Backup bundle:** `E:\New Frontiers Backups\phase10\newfrontiers-phase10-final.bundle`
**World schema:** 10 (Phase 10 state is additive tags only)

## 1. Environment

Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare 0.8.9.2 hotfix
(SHA-256 `F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`), Kotlin for Forge
5.13.0. Dedicated verification world: fresh `run/phase10_p01`.

## 2. What was delivered

1. Verified audit of Superb Warfare 0.8.9.2 APIs, entities, guns/ammunition, events, owner/hostility
   rules and vehicle chunk behavior (`docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`).
2. Persistent military domain (`com.newfrontiers.military`) with organizations, real-entity assets
   (`ACTIVE`/`UNLOADED`/`DEAD`), supply-backed defense missions, bounded engagements, threat
   assessment and diplomacy-restricted strike planning.
3. Real Superb Warfare integration behind a reflective adapter/event bridge; real `hpj_11` deployment
   and physical combat against a real creeper observed through `ProjectileHitEvent$HitEntity` and
   `LivingDeathEvent`, with owner+configured-projectile attribution.
4. Existing-economy-only supply: reservations/consumption/release through `StockLedger`; **no new
   economic systems**, no prices/markets/production, no treasury/wallet charge.
5. Additive schema-10 persistence with validation/quarantine and bounded engagement history.
6. Command surface `/newfrontiers military status|org|deploy|associate|assets|asset|reconcile|
   mission|threat|engagements` (read-only inspection + permission level 2 admin mutation).
7. Safe fallback when Superb Warfare is absent: dependency metadata now marks `superbwarfare` optional;
   dedicated server boots without the SW jar, bridge inactive, core systems and persisted inspection
   remain usable, SW-requiring actions report clear unavailable messages.
8. Documentation: plan, implementation, test evidence, limitations, audit; updated README, ROADMAP
   (including future market/monetary design requirements), ARCHITECTURE, PERSISTENCE_AND_SIMULATION,
   PROJECT_OVERVIEW, DEPENDENCY_MATRIX, DESIGN_CONSTRAINTS, LICENSING_AND_PROVENANCE.

## 3. Verification summary

| Layer | Result |
|---|---|
| Unit tests | 446 passed, 0 failed (11 military domain tests) |
| Required GameTests | 40/40 passed (3 military GameTests) |
| Dedicated server with SW | PASS: real turret spawn, real combat hit+kill, mission completion, supply consumption, diplomacy gates, insufficient supply, threat states, unloaded/dead assets, restart persistence, Phase 8/9 smoke |
| Dedicated server without SW | PASS: boot, bridge inactive, clear degraded diagnostics, core systems operational |
| Performance | military category 226 passes, 0 failed; typical pass 0.14-0.6 ms; observed worst 3.3-4.0 ms during startup/chunk activity |
| Clean clone | See release verification record; clean clone builds, runs 446 unit tests and 40/40 GameTests |
| Git integrity | `git fsck` after commit/tag; annotated tag `phase-10-final`; bundle created and verified from clean clone |

## 4. Explicit limitations

See `docs/phases/PHASE_10_LIMITATIONS.md` for the full list. Key points:

- Superb Warfare turrets require an online owner player and are attributed to that player plus the
  configured weapon projectile.
- Superb Warfare's own `VehicleEntity.keepChunkLoaded` keeps live vehicle chunks loaded; New
  Frontiers calls no force-loading API and still treats unloaded chunks as unresolved, not dead.
- `ShootEvent$Post` is posted by `GunItem`, not turrets; turret `shots` stays 0 while hits/kills are
  observed through projectile hits and deaths.
- Strike plans are planning/validation only; offensive execution is intentionally refused.
- No NPC arming, ammo production/procurement or GUI in Phase 10.
- Only `hpj_11` was physically combat-tested; `laser_tower`/`waveforce_tower` were audited and are
  supported by the adapter but not live-combat-tested.

## 5. Commits

Phase 10 is committed in logical commits after `132b68c` (Phase 9 + docs baseline): domain/runtime
implementation, optional dependency/fallback updates and verification evidence/tests, then
documentation. `phase-10-final` points at the final documentation commit. Phase 11 has not been
started.
