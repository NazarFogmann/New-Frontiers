# Superb Warfare 0.8.9.2 Mortar Research & Integration

This document records the verified implementation of Superb Warfare's mortar in the installed
`superbwarfare-0.8.9.2-hotfix.jar` (Superb Warfare 0.8.9.2). Findings were obtained from the
actual dependency bytecode/configs and verified in isolated GameTest/dedicated-server runtimes.
No visible mortar operator entity is assumed, spawned, or required by New Frontiers.

## Artifact and registry identity

- Installed dependency: `superbwarfare-0.8.9.2-hotfix.jar`, mod id `superbwarfare`, version 0.8.9.2.
- Entity registration: `com.atsuishio.superbwarfare.init.ModEntities.MORTAR` is an
  `EntityType<com.atsuishio.superbwarfare.entity.vehicle.MortarEntity>`; runtime registry id:
  `superbwarfare:mortar`.
- Projectile registration: `ModEntities.MORTAR_SHELL` -> `MortarShellEntity`.
- Ammunition items (`ModItems`): `superbwarfare:mortar_shell`,
  `superbwarfare:mortar_shell_wp`, `superbwarfare:mortar_shell_smoke`,
  `superbwarfare:potion_mortar_shell` (all registered as `MortarShellItem` or its subclasses
  `SmokeMortarShellItem` / `PotionMortarShellItem`).
- Deployment item: `superbwarfare:mortar_deployer` (`MortarDeployerItem`), which spawns the
  native mortar entity. New Frontiers spawns the same native entity registered by
  `ModEntities.MORTAR`, never a substitute block/entity.

## World representation

- A mortar is **not** a block and not a block entity. It is a real entity:
  `MortarEntity extends ArtilleryEntity extends VehicleEntity extends Entity`.
- Config: `data/superbwarfare/sbw/vehicles/mortar.json` (`MaxHealth=40`, `MaxEnergy=0`,
  `EngineType="Fixed"`, `Type="Artillery"`, `VehicleContainerType="One"`,
  `Weapons.Main.AmmoType="superbwarfare:mortar_shell"`).
- Persistent state is owned by the entity (`MortarEntity.addAdditionalSaveData` /
  `readAdditionalSaveData` persists `TargetPitch`, `TargetYaw`, `Intelligent`; inherited
  `VehicleEntity` save data owns health, inventory/container, energy and vehicle state).
- Removal/destruction uses `MortarEntity.destroy()` (inherited `VehicleDestroyUtils` plus
  dropping the deployer item/monitor item as configured); it discards the entity. New Frontiers
  does not intercept or replace native destruction; its association record reconciles against
  the real loaded entity and clears virtual crew/supply state when the entity is removed.

## Visual representation (renderer/model evidence)

- Renderer: `com.atsuishio.superbwarfare.client.renderer.entity.MortarRenderer extends
  BasicVehicleRenderer`.
- Model: `assets/superbwarfare/models/bedrock/vehicle/mortar.geo.json` with animation
  `assets/superbwarfare/animations/bedrock/vehicle/mortar.animation.json`.
- `MortarRenderer.transformCustomModelPart` only transforms mortar model bones
  (`move_paoguan`, `move_monitor`, `move_jiaojia`). `move_monitor` visibility is driven by
  `MortarEntity.INTELLIGENT` (`entityData.get(MortarEntity.INTELLIGENT)`); it is a mortar model
  part, not a rendered player/operator entity.
- There is no operator/passenger model class, no `PlayerModel`/NPC render path in
  `MortarRenderer`, and `MortarEntity` does not override the renderer/random-display player
  method to create another entity. Config `Seats` is absent (`None`), so there is no passenger
  seat/operator position in the native implementation.
- Dedicated-server runtime confirms only one `superbwarfare:mortar` entity exists; New
  Frontiers creates no operator NPC and no additional entity when associating/crew-assigning
  the mortar.
- **Disposable client visual verification:** a real client joined the disposable dedicated
  server (`Dev` player, spectator camera) and a screenshot of the real mortar on a cleared
  stone pad was captured at
  `docs/evidence/artillery_military_transport/mortar_client_view3.png` (client log
  `client_join_mortar_view.log.txt`). The screenshot shows the native Superb Warfare mortar
  model and bipod/barrel/tube, with **no visible operator model and no player/NPC attached**;
  only the single `superbwarfare:mortar` entity exists. This confirms the renderer/model/code
  finding above in an actual render runtime.

## Control and firing call flow

1. `MortarEntity.interact(Player, InteractionHand)`:
   - Handles `ArtilleryIndicatorItem` (target binding) and `MonitorItem` (sets
     `INTELLIGENT=true`).
   - With crowbar/tools and a loaded `MortarShellItem` in slot 0 (and `FIRE_TIME==0`), calls
     `vehicleShoot(player, "Main", getTargetPos().getCenter())`.
   - With held `MortarShellItem` (not sneaking, `FIRE_TIME==0`, slot 0 empty), writes a
     count-1 copy to `getItems().set(0, ...)`, consumes the player stack, and calls
     `vehicleShoot(player, "Main", target)`. This is the authoritative reload + fire path.
2. `MortarEntity.setTarget(ItemStack firingParameters, Entity, String weaponName)` (used by
   firing-parameter items) computes ballistic aim via `TrajectoryCalculator` and sets
   `TARGET_PITCH`/`TARGET_YAW`.
3. `MortarEntity.vehicleShoot(LivingEntity shooter, String weaponName, Vec3 target)`:
   - Requires slot 0 to contain a `MortarShellItem`; otherwise returns without firing.
   - Requires `getGunData("Main")` and `FIRE_TIME==0`.
   - Stores nullable `shooter`, sets `FIRE_TIME=25`, plays the vehicle reload sound, and on the
     server sends `VehicleShootClientMessage` only when `shooter != null`.
4. `MortarEntity.baseTick()` (server-authoritative):
   - Calls `ArtilleryEntity.baseTick`/`VehicleEntity.baseTick`, decrements `FIRE_TIME`.
   - When `FIRE_TIME==5`, and slot 0 is `MortarShellItem`, and `level` is `ServerLevel`,
     calls `MortarShellItem.Companion.createShell(shooter, level, slot0Stack,
     getProjectileGravity("Main"), damage, explosionDamage, explosionRadius)`, positions it at
     the mortar with `getLookAngle()`, calls `shoot(...)` with configured velocity and spread,
     sets projectile lifetime, `ServerLevel.addFreshEntity(shell)`, spawns muzzle particles,
     and `clearContent()` clears the mortar container. This is the only projectile creation
     path used; New Frontiers never spawns a substitute projectile or simulates shell damage.
5. Aiming/target storage: `ArtilleryEntity` sync data owns `TARGET_POS` (`BlockPos`),
   `ORIGIN_POS`, `RADIUS`, `LOCK_TURRET`; `MortarEntity` owns `TARGET_PITCH`, `TARGET_YAW`,
   `INTELLIGENT`, `FIRE_TIME`. `MortarEntity.resetTarget(String)` computes elevation from
   `getTargetPos()` and `getProjectileVelocity`/`Gravity` via
   `TrajectoryCalculator.calculateLaunchVector` and sets `TARGET_PITCH`; `look(Vec3)` sets
   `TARGET_YAW`.

## Ammunition storage and compatibility

- Mortar ammunition is a real `ItemStack` in the native `VehicleEntity` container (container
  type `One`: one slot; `MortarEntity.getMaxStackSize()`/`canPlaceItem` restrict slot 0 to
  `MortarShellItem` and only while `FIRE_TIME==0`). There is no parallel mortar ammo counter
  used by the firing path.
- The applicable firing check is `slot0.getItem() instanceof MortarShellItem`; therefore
  compatible mortar ammunition is exactly the registered subclasses of `MortarShellItem`
  (`mortar_shell`, `mortar_shell_wp`, `mortar_shell_smoke`, `potion_mortar_shell`), with
  `createShell` selecting the actual shell type/effects from the item.
- Consumption is native: `baseTick` `clearContent()` after spawning the shell; player reload
  is one native item in slot 0. New Frontiers replenishment inserts only the verified item
  into the native slot (never a fake/parallel stack) and decrements forward-HQ virtual stock
  only for the accepted native slot count.
- Current FIRE_TIME != 0 rejects placement via native `canPlaceItem`; replenishment is
  naturally deferred until the firing cycle finishes. Empty mortar slots are not refilled
  unless the forward HQ still has actual compatible voucher stock.

## Server/client boundary and selected integration

- `baseTick` checks `ServerLevel` before creating the shell; `vehicleShoot` sound/sync packets
  are server writes; `shooter==null` skips client notification and is safe (no
  `checkNotNullParameter` on shooter, verified by bytecode and runtime).
- Selected architecture: **Option B — narrow reflective compatibility adapter**
  (`ReflectiveSuperbWarfareAdapter.fireMortar`). It verifies the real entity class and loaded
  chunk, verifies the actual loaded `MortarShellItem` in slot 0 and `FIRE_TIME==0`, calls the
  public native server-side methods `setTargetPos(BlockPos)`, `resetTarget("Main")`, then
  `vehicleShoot(null, "Main", targetCenter)`. Null shooter is used deliberately: no fake
  player, no client-only call, no mixing into client code, no custom shell projectile.
- `baseTick` then performs the normal 20-tick reload cycle and native `MortarShellEntity`
  creation/consumption. If the slot is empty or busy, the adapter reports a safe rejection
  (`fired=false`) and no shell is fabricated.
- Unsupported: automated firing through a player-only path is not used; there is no guaranteed
  player-free targeting UI path beyond the verified `setTargetPos` + `resetTarget` +
  `vehicleShoot(null, ...)` server path. New Frontiers does not bypass mortar pitch/cooldown
  rules or spawn visible operators.

## New Frontiers model

- Mortars are associated as `MilitaryVehicleRecord` with `kind="MORTAR"` and the real
  `superbwarfare:mortar` entity UUID; virtual crew capacity 1 with role `GUNNER`. Crews are
  persistent virtual records bound to the mortar; no NPC entity is created.
- Forward headquarters (existing Superb Warfare `superbwarfare:sandbag` marker blocks) are
  located about 100 blocks from an active mission/battle and provide **ammunition
  replenishment only** (`superbwarfare:mortar_shell` and other verified SW ammo item ids).
  HQ virtual stock is finite, persisted, audited with receipts, and never grants unlimited
  firing. Destruction/battle end cleans marker blocks (loaded chunks only) and removes stale
  HQ state.
- Verification evidence: `MilitarySupportGameTests.mortarHeadquartersReplenishesRealShellsFiresNativelyAndCleansUp`
  (GameTest with real SW dependency) and dedicated-server evidence under
  `docs/evidence/artillery_military_transport/`.
