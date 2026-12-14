# Phase 10 Implementation - Superb Warfare Integration

**Status:** implemented and verified (see `PHASE_10_TEST_EVIDENCE.md`)
**Schema:** 10 (Phase 10 state is additive tags only)

## 1. Package and class map

`com.newfrontiers.military`:

| Class | Responsibility |
|---|---|
| `MilitaryOrganization` | Persistent record: id, settlement, bloc, name, type, status, timestamps; NBT round-trip and validation. |
| `MilitaryAsset` / `MilitaryAssetStatus` | Persistent entity reference and observed state (`UNRESOLVED`, `ACTIVE`, `UNLOADED`, `DEAD`); NBT round-trip and validation. |
| `MilitaryMission` / `MilitaryMissionStatus` | Persistent mission record with validated status transitions, supplies, reserved/consumed flags, observed hostiles, counters, message; NBT round-trip and validation. |
| `EngagementRecord` | Bounded observed combat record (hit/kill/other cause/shot) with actor, target, game time, detail. |
| `SuperbWarfareAdapter` | Narrow version-isolation interface (`available`, `spawnAutoAimTower`, `inspect`, `inspectEntity`, `isSuperbWarfareEntity`, snapshot record). |
| `ReflectiveSuperbWarfareAdapter` | Reflective implementation over verified Superb Warfare 0.8.9.2 class names/methods; no compile-time Superb Warfare types. |
| `SuperbWarfareEventBridge` | Registers reflective listeners for `ProjectileHitEvent$HitEntity`, `ShootEvent$Post` and vanilla `LivingDeathEvent`; forwards only observed events; inactive when SW absent. |
| `MilitaryService` | Domain service: organizations, deployment/association, reconciliation, threat assessment, mission planning/reservation/dispatch/cancel, active mission observation, event handling, metrics; bounded scheduler task. |
| `MilitaryRuntime` | Server-session runtime holder. |
| `MilitaryGameTests` | Three required Minecraft GameTests for lifecycle, unloaded/threat behavior, and diplomacy/insufficient supply gates. |

Related changes:

- `core/persistence/NewFrontiersWorldData.java`: additive tags `militaryOrganizations`,
  `militaryAssets`, `militaryMissions`, `militaryEngagements`; validation/quarantine; engagement
  bound `MAX_MILITARY_ENGAGEMENTS = 256`; schema remains 10.
- `background/SimulationConfig.java` and `core/config/NewFrontiersConfig.java`:
  `militaryTickIntervalTicks = 20`, `militaryScanRadius = 48`, `militaryMissionMaxTicks = 2400`,
  `militaryMaxActiveMissions = 16`.
- `core/server/ServerLifecycle.java`: constructs `MilitaryService` with
  `ReflectiveSuperbWarfareAdapter`, sets `MilitaryRuntime`, registers combat event bridge, starts
  scheduler task `military:tick` (category `military`, priority 25), stops/clears on shutdown.
- `core/commands/NewFrontiersCommands.java`: `/newfrontiers military ...` command tree
  (read-only inspection plus permission level 2 admin mutations).
- `src/main/templates/META-INF/neoforge.mods.toml`: `superbwarfare` dependency changed to
  `type="optional"` (Create and Kotlin for Forge remain required). This aligns metadata with the
  Phase 10 safe-fallback requirement and the Design Bible's optional-SW rule.
- `integration/IntegrationRegistry.java`: distinguishes required (`create`, `kotlinforforge`) and
  optional (`superbwarfare`) integrations in diagnostics; absent SW is logged as a graceful
  degradation, not as a fatal missing required dependency.
- `test/.../DependencyMetadataTest.java`: asserts Create/KFF required, SW optional.
- `test/.../MilitaryDomainTest.java`: 11 unit tests.

## 2. Adapter behavior

`ReflectiveSuperbWarfareAdapter`:

- Availability: `ModList.isLoaded("superbwarfare")` and `Class.forName(ModEntities)` succeeds.
  When unavailable, every operation degrades to empty/false and `deploy` fails with
  `Superb Warfare is not available in this runtime`.
- Spawn: tries `superbwarfare:hpj_11`, `laser_tower`, `waveforce_tower` in that order. Uses
  `EntityType.create(Level)` via reflection, verifies public `setActive/setOwnerUUID/setEnergy`
  methods exist, adds the entity to the level, sets active, owner UUID, and fills energy to the
  verified maximum. Returns an `AssetSnapshot` with real entity UUID, type, position, health,
  energy, active, wreck, passenger, owner and weapon summary. If the level rejects the entity or
  no verified turret can be created, returns empty and the service reports an error; no partial
  asset record is created.
- Inspect: resolves loaded entity via `ServerLevel.getEntity(UUID)`, checks `!isRemoved() &&
  isAlive()`, reads health/energy/active/wreck/owner and `getGunData("Main")` props (`DAMAGE`,
  `AMMO_COST_PER_SHOOT`, `PROJECTILE.getItemId()`).
- Weapon summary is stored on the asset message as
  `damage=... ammoCost=... projectile=...`; this configured projectile is later used to attribute
  owner-fired Superb Warfare projectiles to the asset.

## 3. Combat observation and attribution

`SuperbWarfareEventBridge.register(sink)`:

- If Superb Warfare is absent, logs `Superb Warfare is absent; combat event bridge stays inactive`
  and returns without class lookups.
- Vanilla `LivingDeathEvent`: forwards victim UUID, killer entity UUID, direct entity UUID/type,
  and `damageType` message id.
- Reflective `ProjectileHitEvent$HitEntity`: forwards `getOwner` entity UUID, `getTarget` entity
  UUID, and `getProjectile` entity type id (e.g. `superbwarfare:small_cannon_shell`).
- Reflective `ShootEvent$Post`: forwards `getShooter` UUID; only posted by `GunItem` in SW 0.8.9.2,
  not by vehicle turrets.

`MilitaryService` handling:

- Loops only over `ACTIVE` missions.
- A hit/death actor matches a mission asset when the actor is the asset's entity UUID, or when the
  actor is the asset's owner player and the observed Superb Warfare projectile equals the asset's
  configured weapon projectile. This is necessary because SW attributes turret shots to the owner
  player entity.
- `PROJECTILE_HIT`/`KILL` increment `hits`/`kills`; `HOSTILE_DIED_OTHER_CAUSE` is recorded for an
  observed mission hostile dying without asset attribution and does **not** increment kills;
  `SHOT` increments `shots` only for a direct entity match (never owner-attributed, so SW gun
  events do not inflate turret shot counts).
- Observed records are appended to bounded engagement history and persisted.

## 4. Runtime and scheduling

- Military pass interval is `militaryTickIntervalTicks` (default 20) via the Phase 9
  `SimulationScheduler`; one pass does bounded work: asset reconciliation over persisted assets,
  mission observation over non-terminal missions up to configured cap, loaded-chunk checks only.
- No chunk loading API is called. `reconcileAssets` uses `level.isLoaded(asset.position())`;
  unloaded chunks leave `UNLOADED` status and do not confirm death. Mission observation requires a
  loaded mission area; unloaded areas are skipped/deferred and counted in `missionsObserved` /
  `deferred`.
- Metrics (`/newfrontiers military status`): `ticks`, `missionsObserved`, `deferred`,
  `engagements`, `failedTicks`, `lastTickUs`, `worstTickUs`, plus organization/asset/non-terminal
  mission counts and SW availability.
- `stop()` clears the scheduler task and pending military work; no offline catch-up exists.

## 5. Supply integration (no new economy)

- `createDefenseMission` / `createStrikePlan` create a mission with the requested existing item
  resource and quantity (command allows any registered item id; supply is deducted from the
  settlement's existing ledger).
- `tryReserveSupplies` uses existing `SettlementEconomy.ledger().reserve(item, quantity)`. If the
  ledger's available amount is insufficient, the mission stays `WAITING_FOR_SUPPLIES` with reason
  `insufficient available stock for <item>: need <n>, available <m>`; nothing is reserved.
- Dispatch transitions `READY -> ACTIVE` and calls `consumeReserved` for reserved entries; already
  reserved stock becomes consumed. No treasury/currency/wallet mutation occurs.
- Cancel calls `release` for unconsumed reservations; consumed supplies are not refunded.
- Mission status transitions are validated by `MilitaryMissionStatus.canTransitionTo`; terminal
  statuses cannot change.

## 6. Diplomacy restriction

- `createStrikePlan` refuses a target in the same bloc; for a different bloc it requires an
  `ACTIVE` `DiplomaticConflict` whose participants include both blocs. It records a `STRIKE` plan
  with `targetSettlementId`; dispatch is always refused with:
  `offensive strike plans are not executed by this integration; only settlement defense with
  verified Superb Warfare turret AI is dispatched`.
- Threat assessment (`assessThreat`) reports `UNKNOWN_UNLOADED` if the settlement chunk is not
  loaded, `CONFIRMED_HOSTILE_ENTITY` if living `Enemy` mobs exist in the loaded radius,
  `DIPLOMATIC_CONFLICT` if an active conflict exists without observed hostile entities, otherwise
  `NO_CONFIRMED_THREAT`.

## 7. Persistence and commands

- World data: four additive list tags under schema 10:
  `militaryOrganizations`, `militaryAssets`, `militaryMissions`, `militaryEngagements`.
  Missing tags load empty; malformed records are quarantined through the existing rejected-record
  path; engagement list trims oldest beyond 256.
- Commands return human-readable cards/lines with IDs and statuses; all mutations verify
  permission level 2 via the existing command node guard.

## 8. Safe fallback when Superb Warfare is absent

- `neoforge.mods.toml` declares Superb Warfare optional, so NeoForge allows the game to start
  without it.
- `ReflectiveSuperbWarfareAdapter.available()` is false; `MilitaryService` still starts and its
  commands work for persisted inspection/administration where no SW entity is required.
- `SuperbWarfareEventBridge` does not subscribe and logs an informative line.
- `military deploy` fails clearly; `military status` reports `Superb Warfare=unavailable`; core
  settlement/economy/diplomacy/logistics systems and persisted military records remain readable.

## 9. Future economy and military market requirements (next phase input, not implemented)

Phase 10 deliberately creates no new economy. Recorded requirements for a later economic phase:

1. **Vanilla production chains** remain the source of physical goods and intermediate components;
   no parallel fabricated resource system.
2. **Finished Superb Warfare items** (turrets, weapons, ammunition) are purchased with the existing
   virtual settlement currency at **explicit, data-driven prices** and delivered as real physical
   items/entities with provenance; no free spawn without a recorded deduction.
3. **Settlement-specific demand**: procurement demand derives from settlement needs/military
   organizations/supply rules, not a global flat catalog.
4. **Bounded budgets**: purchases are limited by settlement treasury and per-period military
   budgets; no negative balances or silent debt.
5. **Monetary stability**: prices, quantities and sinks/faucets are bounded and auditable;
   transactions are replay-safe and journaled like existing Phase 8/9 economy records.
6. **No double-counting** between virtual stock ledgers and physical item deliveries; reservations
   and ownership transfer must be explicit.
7. Phase 10 supply reservations/consumption remain the only military use of existing stock until
   such a market exists; no procurement is implemented in Phase 10.
