# Phase 10 Plan - Superb Warfare Integration

**Status:** COMPLETE (see `PHASE_10_TEST_EVIDENCE.md` for verification evidence)
**Scope owner:** New Frontiers Phase 10
**Depends on:** Phases 0-9 (schema 10, economy `StockLedger`, settlement treasuries, diplomacy
conflicts, bounded `SimulationScheduler`)

## 1. Objective

Build a persistent military domain that consumes real Superb Warfare 0.8.9.2 entities and combat
outcomes without inventing gameplay, without creating a new economy, and without breaking the
existing settlement/economy/diplomacy/logistics systems.

## 2. Scope

In scope:

1. Audit the installed Superb Warfare 0.8.9.2 jar and record verified APIs/limits
   (`docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`).
2. Persistent military organizations owned by one settlement and one political bloc.
3. Persistent military assets referencing real entities (loaded/active, unloaded/unresolved, dead).
4. Persistent supply-backed missions with explicit statuses:
   `PLANNED`, `WAITING_FOR_SUPPLIES`, `READY`, `DISPATCHED`, `ACTIVE`, `COMPLETED`, `CANCELLED`,
   `FAILED`, `RECOVERY_REQUIRED`.
5. Supply reservations/consumption through the existing settlement `StockLedger`
   (`reserve`, `consumeReserved`, `release`), with no new items, recipes, prices, currencies or
   treasuries.
6. Diplomacy-gated strike plans: same-bloc strikes refused; strikes on another settlement require
   an active diplomatic conflict between the two blocs. Offensive strike execution is intentionally
   not implemented (planning/validation only).
7. Real Superb Warfare combat integration:
   - reflective spawn/inspect/control boundary over verified `superbwarfare:hpj_11`,
     `laser_tower`, `waveforce_tower`;
   - event observation through `ProjectileHitEvent$HitEntity` and vanilla `LivingDeathEvent`;
   - real outcomes only; no simulated damage, fake shots, fabricated enemies, or synthetic kills.
8. Bounded scheduling: one military pass every 20 ticks on the Phase 9 scheduler (category
   `military`); no force-loading and no offline progress in New Frontiers code.
9. Safe fallback when Superb Warfare is absent: core systems continue; military combat actions
   report an explicit unavailable message.
10. Read-only inspection commands and permission-checked admin mutation commands.
11. Additive persistence (schema stays 10) with validation/quarantine of malformed records and a
    bounded engagement history (256 records).
12. Verification at unit, GameTest, dedicated-server and physical-combat levels, with performance
    measurements and honest limitation documentation.

Explicit addendum - **no new economic system in Phase 10**:

- No weapon/ammunition production chains.
- No price catalogs, marketplaces, procurement, or new money.
- No treasury or wallet charge.
- Only consume/inspect existing stock through existing ledger APIs.
- Record requirements for a future economy/market phase: vanilla production chains; finished
  Superb Warfare items purchased with virtual currency at explicit prices and delivered as real
  physical items; settlement-specific demand; bounded budgets; monetary stability.

Out of scope:

- Player-controlled offensive wars or strike execution.
- Arming NPCs or controlling vehicles other than auto-aim turret association/observation.
- Ammunition logistics/production or automatic reloading of Superb Warfare inventories.
- UI screens.
- Phase 11 work.

## 3. Domain design

### 3.1 Organizations

`MilitaryOrganization`: `id`, `settlementId`, `blocId` (copied from settlement at creation),
`name`, `type` (default `GARRISON`), `status` (`ACTIVE`), created/updated game ticks.
Unique by normalized name per settlement; each organization belongs to exactly one settlement.

### 3.2 Assets

`MilitaryAsset`: `id`, `organizationId`, `settlementId`, `entityId`, `entityTypeId`, `dimension`,
`position`, `status` (`UNRESOLVED`, `ACTIVE`, `UNLOADED`, `DEAD`), health/maxHealth, energy,
`ownerPlayerId`, timestamps, last observation message.

Rules:

- `deploy` spawns a real Superb Warfare turret in a loaded chunk for an online owner, active and
  charged; stores its real entity UUID.
- `associate` attaches an existing loaded real entity reference.
- Reconciliation (`reconcileAssets`, also run every military pass):
  - chunk not loaded -> `UNLOADED` (unresolved, never DEAD);
  - loaded chunk + live observed entity -> `ACTIVE` (or `DEAD` if wrecked/health <= 0);
  - loaded chunk + absent entity -> `DEAD` (confirmed absent).
- Dead assets are never automatically respawned.

### 3.3 Missions and supply lifecycle

- `DEFENSE` mission: plan -> reserve supplies from settlement `StockLedger`; if available stock is
  insufficient, mission is `WAITING_FOR_SUPPLIES` with a clear reason and no reservation; otherwise
  `READY`.
- Dispatch requires: mission `READY`, an active loaded asset in the organization, online owner for
  Superb Warfare assets, loaded mission area chunk, mission capacity limit, and non-offensive type.
  Dispatch consumes the reserved supplies (existing stock only) and makes the mission `ACTIVE`.
- Active observation each pass scans the loaded mission area for living hostile entities (`Enemy`),
  records observed hostile UUIDs, and completes the mission when hostiles are no longer present or
  the configured max mission ticks elapse. Unloaded mission areas are unknown, not assumed clear.
- Cancel releases unconsumed reservations; already consumed supplies are not refunded.
- Strike plan: requires different blocs and an active `DiplomaticConflict` between them; reserves
  supplies like any plan; dispatch always refuses with an explicit message because offensive
  execution is not implemented.
- Engagement records are appended only from real observed events (asset hits/kills or observed
  hostile deaths from other causes) and are bounded to 256.

### 3.4 Commands

All under `/newfrontiers military` (permission level 2):

```text
status
org create <settlement> <name> | list | inspect <id>
deploy <org> <x> <y> <z> <owner-player-uuid>
associate <org> <entity-uuid>
assets | asset <id> | reconcile
mission create <org> <x> <y> <z> <radius> <resource> <quantity>
mission strike <org> <target-settlement> <resource> <quantity>
mission list | inspect <id> | dispatch <id> | cancel <id> | reserve <id>
threat <settlement> [radius]
engagements [mission]
```

## 4. Safety and correctness invariants

- Server authority only; all mutations on the server thread.
- No simulated/fabricated combat; no fake entities; no damage applied by New Frontiers.
- Observed events only; unloaded entity is not dead; dead assets are not respawned.
- No force-loading calls in New Frontiers military code; deploy rejects unloaded chunks; dispatch
  requires loaded mission area.
- No offline progress: scheduler and state are session-bound and tick-driven.
- Supply conservation through `StockLedger`; treasury/currency untouched (verified 10,000 credits).
- Additive schema (stays 10); malformed records quarantined; engagement list capped.
- Safe absence of Superb Warfare: adapter availability false, bridge inactive, clear command
  diagnostics, warning/error isolation, no crash.

## 5. Verification plan

1. Unit tests: domain transitions, supply reservation/consumption/release, insufficient stock,
   diplomacy gates, threat assessment, serialization/validation, engagement bound, event attribution
   (including owner+configured projectile and other-cause deaths).
2. GameTests: organization/supply/mission/asset lifecycle, unloaded-not-dead + threat observation,
   diplomacy and insufficient-supply gates (3 required tests added; 40 total required).
3. Dedicated server with Superb Warfare 0.8.9.2:
   - real `hpj_11` spawn via `military deploy`, real `small_shell_ap` ammunition, real hostile
     creeper, observed projectile hit/kill, mission completion, supply consumption;
   - insufficient supplies, strike diplomacy restriction (same bloc refused; conflict-activated
     plan allowed; dispatch refused), threat states (`CONFIRMED_HOSTILE_ENTITY`,
     `DIPLOMATIC_CONFLICT`, `UNKNOWN_UNLOADED`);
   - unloaded associated entity -> `UNLOADED`, reload -> `ACTIVE`, kill -> `DEAD`; dead turret ->
     `DEAD`; no respawn;
   - restart persistence of organizations/assets/missions/engagements/economy/conflict;
   - Phase 8/9 regression smoke;
   - performance samples and no force-load check.
4. Dedicated server with Superb Warfare jar removed: server boots, core systems work, military
   reports `available=false` and clear unavailable messages.
5. Clean-clone build/test/GameTest and backup/tag verification.

## 6. Documentation and deliverables

- API audit, plan, implementation, test evidence, limitations (`docs/phases/PHASE_10_*.md`).
- Updated README, ROADMAP (Phase 10 status + future economic design requirements), ARCHITECTURE,
  PERSISTENCE_AND_SIMULATION, PROJECT_OVERVIEW, DEPENDENCY_MATRIX.
- Source code and tests under `com.newfrontiers.military`, `com.newfrontiers.core.*`.
- Git commit(s), bundle in `E:\New Frontiers Backups\phase10\`, clean-clone verification, tag
  `phase-10-final` if all mandatory criteria pass (otherwise `phase-10-partial-*`).
