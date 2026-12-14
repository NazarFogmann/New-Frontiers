# Superb Warfare 0.8.9.2 API Audit (Phase 10)

**Status:** verified against the installed release artifact, not inferred from documentation.
**Date:** 2026-12-14

## 1. Inspected artifact and method

| Item | Value |
|---|---|
| Jar | `run/mods/superbwarfare-0.8.9.2-hotfix.jar` |
| SHA-256 | `F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535` |
| Kotlin for Forge | `run/mods/kotlinforforge-5.13.0-all.jar` (SHA-256 `1AA52C3E992D8EE4D1B9E9BDB0C62BF7AD03845195136D63F312ADE6F30809DE`) |
| Runtime | Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10 |
| Evidence methods | `javap -p/-c` on the jar; JSON data entries read from the jar; live dedicated-server probes with `data get/merge`, `/summon`, `/tp`, and New Frontiers commands |

No Superb Warfare class is imported, linked, or bundled by New Frontiers. The adapter uses only
class names verified in this audit and reflective public methods. No code or assets were copied.

## 2. Entity and AI findings

### 2.1 Auto-aim turret entities

Registry names verified from `com.atsuishio.superbwarfare.init.ModEntities`:

- `superbwarfare:hpj_11` (H/PJ-11 CIWS)
- `superbwarfare:laser_tower`
- `superbwarfare:waveforce_tower`
- `superbwarfare:mk_42` (controllable-only: `MaxEnergy = 0`, no `SeekInfo`; not used by the adapter)

All three auto-aim towers extend `AutoAimableEntity`, which extends `VehicleEntity` and implements
`OwnableEntity`.

Public members verified on `AutoAimableEntity`:

- `setActive(boolean)`, `getActive()`
- `setOwnerUUID(UUID)`, `getOwnerUUID()`
- `getMaxEnergy()`, `setEnergy(int)`
- NBT keys observed at runtime: `Active`, `Owner`, `Energy`

AI behavior verified from bytecode and live observation:

- In `baseTick`, when there is no passenger, the turret is active and energy is at least the seek
  cost, `autoAim` runs and uses the turret's `Main` gun data.
- `hpj_11`: `MaxEnergy = 5,000,000`; `SeekInfo` range 256; `Main` gun uses
  `superbwarfare:small_cannon_shell`, damage 32, ammo type `superbwarfare:small_shell_ap`.
- `laser_tower`: `MaxEnergy = 500,000`, ray damage 15, range 72.
- `waveforce_tower`: `MaxEnergy = 10,000,000`, damage 350, range 128.
- Gun data was read from `data/superbwarfare/sbw/vehicles/hpj_11.json` in the jar
  (`Damage: 32`, `AmmoType: superbwarfare:small_shell_ap`, `SeekRange: 512` in `SeekWeaponInfo`).

### 2.2 Owner requirement and hostility rules

- `OwnableEntity.getOwner()` in Minecraft 1.21.1 resolves the UUID via
  `level.getPlayerByUUID(uuid)`, so **the owner must be an online player**.
- `TowerAI$TeamResolver.isHostile` returns false when there is no online owner; verified live that
  a turret without an online owner does not engage. New Frontiers therefore rejects `deploy` for an
  offline owner and requires an online owner for dispatching a Superb Warfare asset.
- Hostility rules from `TeamResolver`: any living `Enemy` mob (e.g. zombie, creeper) is hostile to
  the turret; a target with no team and not an `Enemy` is not hostile; non-enemy targets on a
  different scoreboard team from the owner are hostile (`isAlliedTo`).

### 2.3 Live combat evidence (dedicated server)

A real `superbwarfare:hpj_11` spawned by `/newfrontiers military deploy` at `20, 101, 20`,
activated with `Active:1b`, owning player online, and given real `superbwarfare:small_shell_ap`
ammunition in its 27-slot inventory (`Inventory`), fired at a real `minecraft:creeper`:

- The creeper existed before the shots (`data get entity ... Health` returned data) and was gone
  afterwards (`execute if entity @e[type=minecraft:creeper]` returned nothing).
- Turret inventory ammunition decreased from 64 to 60; energy decreased (`4,985,000` ->
  `4,980,000` across runs) as the turret fired.
- New Frontiers observed a real `ProjectileHitEvent$HitEntity` and a real `LivingDeathEvent` with
  `damageType=projectile_hit` and `direct=superbwarfare:small_cannon_shell`.
- **Important attribution fact:** Superb Warfare calls `vehicleShoot(getOwner(), ...)`, so the
  projectile/death killer entity is the **owner player**, not the turret entity UUID. The adapter
  attributes a hit/kill to an asset only when the actor is the asset's owner player **and** the
  observed projectile id equals the configured weapon projectile of that asset
  (`superbwarfare:small_cannon_shell` for `hpj_11`). A different Superb Warfare projectile from
  the same owner is not attributed. This is covered by unit test
  `ownerAttributedProjectileKillRequiresTheConfiguredWeaponProjectile`.

### 2.4 Events

Events posted on `NeoForge.EVENT_BUS` via `MinecraftUtil.postEvent`:

- `com.atsuishio.superbwarfare.api.event.ProjectileHitEvent$HitEntity` - getters `getOwner`,
  `getTarget`, `getProjectile`. Subscribed successfully on the dedicated server.
- `com.atsuishio.superbwarfare.api.event.ShootEvent$Post` - posted from `GunItem`, **not** by
  vehicle/turret firing. Subscribed successfully, but turret shots are not expected to arrive
  through it. The live `hpj_11` combat evidence had `shots=0`, `hits=1`, `kills=1` for this reason.
  `ShootEvent` is kept subscribed for player-held Superb Warfare guns but is not used to claim
  turret shot counts.
- Vanilla/NeoForge `LivingDeathEvent` - used for observed deaths; source entity/direct entity and
  `getMsgId()` are recorded. A hostile that dies from another cause (e.g. daylight fire with no
  turret attribution) is recorded as `HOSTILE_DIED_OTHER_CAUSE` and does not increment the combat
  kill counter. The earlier dedicated run where a zombie burned in daylight produced exactly this
  record (`actor=null`, `damageType=onFire`, `direct=none`).
- Superb Warfare `PreKillEvent` exists in the API but was not needed; observed death outcomes come
  from `LivingDeathEvent` + `ProjectileHitEvent$HitEntity`.

### 2.5 Chunk-loading behavior of Superb Warfare vehicles

`VehicleEntity` contains `private final void keepChunkLoaded(ChunkPos)`, which calls
`ServerChunkCache.addRegionTicket(TicketType.POST_TELEPORT, chunkPos, radius, id)`. Live probing
confirmed that a live Superb Warfare turret keeps its own chunk loaded even after the player
teleports far away and after a dedicated-server restart (a dead/removed turret's chunk unloaded).
This is **Superb Warfare's own vehicle behavior**, not a New Frontiers mechanism: no
`forceload`/`addRegionTicket`/`setChunkForced` call exists in `com.newfrontiers.military`, and
`forceload query` reported no force-loaded chunks throughout. New Frontiers still implements and
verifies its own unloaded-chunk handling (UNLOADED is unresolved, never DEAD) using a non-vehicle
associated entity and unit/GameTests. See `docs/phases/PHASE_10_LIMITATIONS.md`.

## 3. Payload and licensing constraints

- Superb Warfare is optional at runtime and must not be bundled; New Frontiers does not include its
  jar, assets, or code.
- Code is GPL-3.0 per upstream README/metadata; assets are ARR (reference `docs/LICENSING_AND_PROVENANCE.md`).
  Phase 10 therefore uses a narrow reflective boundary (`SuperbWarfareAdapter` /
  `ReflectiveSuperbWarfareAdapter` / `SuperbWarfareEventBridge`) with no compile-time Superb Warfare
  types in signatures and no source copying.
- Version-sensitive class names, NBT keys and method names are isolated in the adapter/bridge and
  documented here; they must be re-audited before any Superb Warfare version change.
