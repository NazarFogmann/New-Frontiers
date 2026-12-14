# Phase 10 Limitations and Known Constraints

**Status:** explicit limitations for Phase 10 (Superb Warfare 0.8.9.2 integration). None of these
invalidates the implemented defense/observation scope; they are recorded so future phases do not
assume unverified capabilities.

## 1. Superb Warfare runtime limitations

1. **Owner must be an online player.**
   `OwnableEntity.getOwner()` in Minecraft 1.21.1 resolves via `level.getPlayerByUUID(uuid)`, and
   Superb Warfare's `TowerAI$TeamResolver.isHostile` returns false without an owner. New Frontiers
   therefore rejects `deploy` for offline owners and requires an online owner when dispatching a
   mission that uses Superb Warfare assets. There is no faction/offline owner substitute without
   changing Superb Warfare itself.
2. **Projectile/death attribution goes through the owner player.**
   SW calls `vehicleShoot(getOwner(), ...)`, so `ProjectileHitEvent$HitEntity.getOwner()` and
   `LivingDeathEvent.getSource().getEntity()` resolve to the owner player, not the turret UUID.
   Attribution is implemented as: actor equals asset entity UUID, OR actor equals asset owner
   player AND observed SW projectile equals the asset's configured `Main` weapon projectile. A
   player firing the same projectile type from a hand-held weapon while owning the asset could be
   indistinguishable from turret fire; this edge case is not resolved by the SW event data alone.
3. **`ShootEvent$Post` is not emitted by turret firing.**
   SW 0.8.9.2 posts it from `GunItem`; vehicle turret firing is observed through projectile hits and
   deaths only. Consequently `shots` remains 0 for turret combat in live evidence while `hits` and
   `kills` are observed.
4. **Superb Warfare keeps live vehicle chunks loaded itself.**
   `VehicleEntity.keepChunkLoaded(ChunkPos)` adds a `TicketType.POST_TELEPORT` region ticket for the
   vehicle's chunk. Live evidence: a live turret's chunk stayed loaded after the player teleported
   ~5000/20000 blocks away and was loaded immediately after a dedicated restart with zero players;
   a dead/removed turret's chunk was unloaded. New Frontiers does not call any force-load API and
   still treats unloaded chunks as `UNLOADED` (never `DEAD`), but a live SW turret will normally
   keep its own chunk loaded. Removing or overriding this would require modifying/mixing into
   Superb Warfare and was not done to preserve the reflective, no-linking boundary.
5. **Version pinning.**
   All reflective class names/methods/NBT keys are specific to Superb Warfare 0.8.9.2 hotfix
   (SHA-256 recorded in the audit). Any SW upgrade requires re-running the audit and dedicated
   verification; `neoforge.mods.toml` declares the compatible range `[0.8.9.2,0.9.0)`.
6. **Turret types.**
   The adapter supports the three verified auto-aim towers (`hpj_11`, `laser_tower`,
   `waveforce_tower`) and tries them in that order. Only `hpj_11` was physically exercised in the
   dedicated combat run; the other two were bytecode/JSON audited. `mk_42` is controllable-only
   (no energy/seek AI) and is not spawned as an autonomous asset.
7. **Ammunition is real and supplied externally.**
   New Frontiers does not create an ammunition production chain, auto-reload turrets, or convert
   settlement stock into turret inventory in Phase 10. The dedicated combat verification placed
   real `superbwarfare:small_shell_ap` into the turret's inventory; ammo logistics/procurement is
   future work (see implementation doc section 9).

## 2. Scope limitations (by design)

1. **No new economic system:** no weapon/ammo production, prices, marketplaces, procurement,
   budget lines or new currency; supply only reserves/consumes existing ledger stock. Treasury and
   wallets are untouched.
2. **Offensive strikes are planning-only:** strike plans validate different blocs and an active
   diplomatic conflict, reserve supply and persist, but dispatch always refuses because offensive
   execution is not implemented.
3. **No NPC arming or vehicle control:** Phase 10 does not give NPCs weapons, control non-auto-aim
   vehicles, or implement troop movement. The Design Bible permits deferring armed NPCs if SW
   control APIs do not exist cleanly.
4. **No GUI:** all operations use `/newfrontiers military` commands.
5. **No physical admin UI for authoring arbitrary supply lists:** mission commands take one
   resource and quantity; the domain model supports a map internally.

## 3. Testing limitations

1. `ShootEvent$Post` and `laser_tower`/`waveforce_tower` live behavior were not dedicated-tested.
2. Owner-disconnect mid-mission behavior (SW owner null) was not dedicated-tested.
3. Superb Warfare absence was verified on the dedicated server with Kotlin for Forge and Create
   present. Missing Kotlin for Forge without SW is outside the supported profile (Kotlin for
   Forge remains required in metadata).
4. New Frontiers unloaded-asset verification used an associated non-vehicle entity because a live
   SW turret keeps its own chunk loaded (limitation 1.4). GameTests also cover simulated unloaded
   behavior.
5. Performance numbers are from a small dedicated test world (4 settlements, 4 assets, 8 missions,
   bounded history); larger-world workload scaling for military is not measured beyond the
   existing Phase 9 settlement workload measurements.

## 4. Data and compatibility limitations

1. **Schema remains 10**; Phase 10 uses four additive tags. Saves from Phase 8/9 load unchanged;
   Phase 10 saves are not backwards-compatible with older mod builds that do not know these tags
   (older builds ignore additive tags as before).
2. **No migration** is required for Phase 10; older absent tags load empty.
3. **Engagement history is bounded to 256**; older records are trimmed on load/append.
4. **Mission lifetime** is bounded by `militaryMissionMaxTicks` (2400 ticks = 120 s default) to
   avoid unbounded active missions; timeout completes a mission with a no-combat/cleared message
   and consumed supply is not refunded.
5. **Associated non-SW entities** are accepted by `associate` only when loaded; they are treated as
   generic observed assets (`ACTIVE`/`UNLOADED`/`DEAD`) and do not gain SW combat behavior.
