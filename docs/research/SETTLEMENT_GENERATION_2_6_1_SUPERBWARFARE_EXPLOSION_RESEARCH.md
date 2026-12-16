# Generation 2.6.1 Research - Superb Warfare 0.8.9.2 Custom Explosion Pipeline

**Artifact:** `superbwarfare-0.8.9.2-hotfix.jar` (`0.8.9.2`), SHA-256
`F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`.
**Platform:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21.

## 1. Execution path verified from source and bytecode

- `com.atsuishio.superbwarfare.entity.projectile.RpgRocketTBGEntity` and
  `RpgRocketStandardEntity` extend `FastThrowableProjectile`.
- `FastThrowableProjectile.onHitBlock` -> `afterHitBlock` / `destroyBlock`:
  - `causeExplode(location)` -> `buildExplosion(location)` -> `CustomExplosion.Builder.explode()`.
  - impact block: `level.destroyBlock(resultPos, true)` in `FastThrowableProjectile.destroyBlock`
    when extra explosion effects and explosion destruction are enabled.
- `CustomExplosion.Builder.explode()`:
  - builds `CustomExplosion` and calls `explode()` (blocks first, then entity damage);
  - only afterwards calls `EventHooks.onExplosionStart`, then `finalizeExplosion(false)`.
- `CustomExplosion.explode()`:
  - `explodeBlocks()` computes radial candidates and calls private
    `processBlockList(Collection<BlockPos>)`;
  - `processBlockList` calls `BlockState.onExplosionHit(...)`, which mutates blocks and emits
    drops; it does not call the normal NeoForge block-destruction event path.
  - `damageEntities()` calls `EventHooks.onExplosionDetonate` with the entity list only, then
    applies native damage/knockback.
- Bytecode descriptors verified in the real 0.8.9.2 JAR:
  - `com.atsuishio.superbwarfare.tools.CustomExplosion.processBlockList(Ljava/util/Collection;)V`
  - `com.atsuishio.superbwarfare.tools.CustomExplosion.level:Lnet/minecraft/world/level/Level;`
  - `com.atsuishio.superbwarfare.tools.CustomExplosion$Builder`
  - `com.atsuishio.superbwarfare.entity.projectile.FastThrowableProjectile`
  - `net.minecraft.world.level.Level.destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z`

## 2. Root cause

Generation 2.6's `ProtectionEvents.onExplosionDetonate` only removed protected positions from
NeoForge's normal `ExplosionEvent.Detonate` affected-block list. Superb Warfare's custom block
pass never routes its blocks through that event before calling `BlockState.onExplosionHit`; it
also directly calls `Level.destroyBlock` for the impact block. Therefore protected blocks were
mutated by the native custom explosion despite the event guard, producing the observed crater.

## 3. Mitigation selected

- `SuperbWarfareCustomExplosionProtectionMixin` uses `@ModifyVariable` at the head of
  `CustomExplosion.processBlockList` to filter the collection before any side effects.
- `LevelDestroyBlockProtectionMixin` injects at the head of `Level.destroyBlock` and cancels
  protected-claim mutation unless the actor is an authorized player (existing
  `ProtectionService` policy).
- `SuperbWarfareExplosionProtection` validates the version and exact target shapes at server
  start, delegates all decisions to `ProtectionService`, records denied blocks, and reports
  explicit diagnostics. Entity damage is untouched by the block filter and remains subject to
  Generation 2.4/2.6 entity explosion rules (including own-faction NPC entity defense and
  denial of other-faction NPC entity damage in protected claims).

## 4. Runtime evidence summary

See `docs/SETTLEMENT_GENERATION_2_6_1.md` and ignored
`run/asset_pipeline/settlement_generation_2_6_1/reports/validation/`:
`scenario_a_c_unauthorized_rpg.json`, `scenario_b_faction_npc_rpg.json`,
`scenario_b_ep_other_faction.json`, `scenario_d_e_other_and_vanilla.json`,
`scenario_e_creeper.json`, `scenario_f_restart.json`, `scenario_g_real_client.json`,
`scenario_g_client_evidence.json`. Protected blocks/block-entity inventories/fluids remained
intact; unclaimed terrain retained native destruction; native RPG entity damage worked for the
own-faction NPC and was denied for other-faction/unauthorized sources; restart preserved state
and registered each hook once per server session.
