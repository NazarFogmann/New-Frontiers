# Settlement Generation 2.6.1 - Superb Warfare Explosion Protection Compatibility

**Status:** COMPLETE for the Generation 2.6.1 protection-hardening scope. Native Superb Warfare
custom explosions now apply New Frontiers' authoritative per-block protection before block
mutation; entity damage remains independently governed by existing explosion and faction rules.

**Platform:** Minecraft **1.21.1**, NeoForge **21.1.268**, Java **21**.
**Target dependency:** Superb Warfare **0.8.9.2** hotfix
(`superbwarfare-0.8.9.2-hotfix.jar`, SHA-256
`F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`);
required range `[0.8.9.2,0.9.0)`. No Superb Warfare code, assets or JAR are bundled or copied.

Generation 2.6 armory/procurement/native firearm/death-recovery behavior, 2.5
cartography, 2.4 protection/lifecycle/economy and 2.3 construction/footpaths are preserved.
No schema change was required for this protection fix (Generation 2.7 later advanced current
world data additively to schema 16 without changing this protection mechanism).

## 1. Actual Superb Warfare explosion pipeline

Source inspection of the real 0.8.9.2 artifact plus bytecode/runtime verification established:

- `RpgRocketTBGEntity` / `RpgRocketStandardEntity` extend `FastThrowableProjectile`.
- On block impact `FastThrowableProjectile.destroyBlock(BlockHitResult)`:
  1. calls `causeExplode(location)` -> `buildExplosion` -> `CustomExplosion.Builder(...).explode()`;
  2. separately calls `level.destroyBlock(resultPos, true)` for the impact block when
     `ExplosionConfig.EXPLOSION_DESTROY` and `EXTRA_EXPLOSION_EFFECT` are enabled.
- `CustomExplosion.explode()` runs `explodeBlocks()` and then `damageEntities()`.
  `explodeBlocks()` computes candidate blocks per radial tier and calls private
  `CustomExplosion.processBlockList(Collection<BlockPos>)`; that method calls
  `BlockState.onExplosionHit(...)` and broadcasts mob drops directly.
- `CustomExplosion.Builder.explode()` calls `EventHooks.onExplosionStart` **after**
  `customExplosion.explode()` has already destroyed blocks and damaged entities, and
  `CustomExplosion.damageEntities()` calls `EventHooks.onExplosionDetonate` only with its entity
  list. It never fires a NeoForge block event before block mutation.
- `CustomExplosion.processBlockList` and the direct `Level.destroyBlock` impact call therefore
  bypassed `ProtectionEvents.onExplosionDetonate`'s affected-block filtering, producing the
  observed protected-claim crater.

The same `CustomExplosion` block pass is shared by other Superb Warfare explosive paths
(for example `ProjectileTool.causeCustomExplode`, hand grenades and RGO grenades). Other
Superb Warfare projectiles/classes also call `Level.destroyBlock` directly for impact or terrain
destruction (e.g. fast projectiles, cannon shells, aerial bombs and melon bombs). `ProjectileTool`
additionally invokes vanilla `Level.explode`, which is already covered by Generation 2.4
`ExplosionEvent` filtering.

## 2. Protection compatibility mechanism

Two narrow, version-pinned mixin hooks are declared in `newfrontiers.mixins.json`:

1. **`SuperbWarfareCustomExplosionProtectionMixin`** targets the exact Superb Warfare 0.8.9.2
   class `com.atsuishio.superbwarfare.tools.CustomExplosion`. It uses `@ModifyVariable` at the
   head of private `processBlockList(Ljava/util/Collection;)V` to replace the block collection
   with a per-position filtered collection before `BlockState.onExplosionHit` or drops occur.
2. **`LevelDestroyBlockProtectionMixin`** injects at the head of
   `Level.destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z` and
   cancels direct block deletion in protected claims unless the operation is authorized. This
   covers Superb Warfare projectile-impact/direct destruction paths that bypass `CustomExplosion`.
   It does nothing outside protected claims and preserves vanilla explosion behavior.

`SuperbWarfareExplosionProtection` is the isolated compatibility/protection bridge:

- At server start it validates exact Superb Warfare version, loaded mod id, the
  `CustomExplosion` class/superclass, `processBlockList(Collection)` descriptor and the
  `CustomExplosion.level` field type, plus supporting builder/fast-projectile classes.
- It logs `Superb Warfare explosion protection active: ...` once per server start and reports
  explicit `UNSUPPORTED_VERSION`/`INIT_FAILED` diagnostics. A metadata-missing/variant artifact
  cannot silently claim an active hook; protected block mutation is denied/not allowed by the
  active bridge state, and injection uses `require=1`/`required=true` so an incompatible target
  fails startup rather than running unprotected.
- `ProtectionService` remains the single authoritative protection policy. The bridge calls
  `ProtectionService.isProtected`, `isEnvironmentalExplosionAllowed`, `claimAt` and
  `recordBlocked`; no independent claim or faction-color policy exists in the adapter.
  Source attribution uses the real `Explosion.getIndirectSourceEntity()` / direct source
  (projectile owner), matching vanilla/NeoForge explosion semantics.

## 3. Block versus entity authorization semantics

- **Blocks:** a protected block is permitted to change during a `CustomExplosion` only when the
  explosion's responsible source is an authorized player (settlement owner/authorized faction or
  explicit operator bypass) through existing `ProtectionService` semantics. Unauthorized players,
  external/unowned projectiles, environmental explosions and **NPCs of any faction** do not get a
  blanket block-modification exception. This preserves Generation 2.4's distinction between
  entity damage and block modification; own-faction NPCs expressly do **not** gain free block
  modification rights solely from faction ownership.
- **Entities:** block filtering does not cancel the explosion, projectile, sound, particles or
  entity damage loop. Existing `ProtectionEvents`/`ProtectionService.isFactionNpcExplosionAllowed`
  continue to govern entity damage (own-faction NPC explosion entity damage allowed in its own
  claim; other-faction/unauthorized entity damage filtered; NPC-vs-NPC faction guards unchanged).
- **Per-block:** filtering is performed independently for every `BlockPos` in the actual
  `CustomExplosion` block list; only protected denied positions are removed. Unprotected
  positions remain in the real explosion and retain ordinary block destruction/drop behavior.
- **Denied blocks:** because filtering occurs before `processBlockList`, denied blocks are never
  passed to `BlockState.onExplosionHit`; original block state, block entity, inventory, fluid
  state and ownership remain intact and no destruction drops are produced. Direct impact blocks
  are denied before `Level.destroyBlock` emits drops or changes state.

## 4. Runtime acceptance (fresh isolated world)

All local evidence is relative to ignored `run/asset_pipeline/settlement_generation_2_6_1/`.
The world `NF_Settlement_Gen261` was created fresh with only Create 6.0.10, Kotlin for Forge
5.13.0 and Superb Warfare 0.8.9.2; two settlements (`NWU_Town`, `EP_Town`), real territory claims,
16-chest physical warehouses, real procured RPGs/rockets and real NPCs were used.

- **Scenario A/C - unauthorized RPG across a protected boundary** (`reports/validation/scenario_a_c_unauthorized_rpg.json`):
  an unowned real `superbwarfare:rpg_rocket_tbg` was launched into a protected NWU wall at
  `(32,100,44/45)`, adjacent to unclaimed terrain at `x>=33`. Protected chest `(32,100,45)`
  retained 3 diamonds, protected water/stone remained, protected husk HP remained exactly
  `200.0`, while unclaimed stone at `x=34/35` was destroyed and an unclaimed husk took native
  explosion damage (`200.0 -> 185.45`). Protection status recorded `superbwarfare_explosion_block`
  blocks and the hook status remained `ACTIVE`.
- **Scenario B - faction/NPC parity** (`scenario_b_faction_npc_rpg.json`,
  `scenario_b_ep_other_faction.json`): a real NWU anti-armor NPC fired its real SW RPG at a husk
  inside the NWU claim: the husk took native explosion damage (`1000.0 -> 738.25`), while the
  protected chest/inventory, stone and water remained intact. An EP anti-armor NPC firing a real
  RPG into the same NWU claim produced no protected-block change and the protected husk remained
  at `1000.0`; no blanket RPG/friendly-faction block bypass exists. Server logs recorded
  `superbwarfare_explosion_block` denials for protected positions.
- **Scenario D - other SW explosion path** (`scenario_d_e_other_and_vanilla.json`): an actual
  `superbwarfare:rpg_rocket_standard` explosion exercised the shared `CustomExplosion` path
  against the boundary wall; the protected chest/stone survived and block-filter counters
  advanced (`blockedBlocks`/`checks`). Source audit confirms all `CustomExplosion` callers share
  the filtered `processBlockList`; direct `Level.destroyBlock` paths share the guarded vanilla
  `destroyBlock` method.
- **Scenario E - vanilla regression** (`scenario_d_e_other_and_vanilla.json`,
  `scenario_e_creeper.json`): real TNT and a real ignited creeper inside a protected claim left
  the protected chest (3 diamonds), stone and water intact, while unclaimed stone walls were
  destroyed by both TNT and creeper explosions. Existing vanilla explosion/event behavior is
  preserved.
- **Scenario F - restart and duplicate hook prevention** (`scenario_f_restart.json`):
  protected chest/diamonds, water and stone survived clean save/stop/restart. The restarted
  server logged exactly one process-wide mixin application and one protection-active line for
  the new session (two total across two sessions); a new real RPG after restart again preserved
  the protected chest and destroyed only unclaimed stone. No duplicate hooks or callbacks were
  registered.
- **Scenario G - real client** (`scenario_g_real_client.json`, `scenario_g_client_evidence.json`):
  an actual Minecraft 1.21.1 NeoForge client with only Create/KFF/SW joined the isolated server
  as `Dev`; three screenshots (`reports/screenshots/gen261_before_rpg.png`,
  `gen261_explosion.png`, `gen261_after_rpg.png`) show the protected scene and native RPG
  explosion. Authoritative server checks after the client-observed explosion confirmed the
  protected chest/inventory and stone remained intact while unclaimed terrain changed.

## 5. Automated tests

- **JUnit:** `SuperbWarfareExplosionProtectionTest` verifies the exact-version gate used by the
  explosion hook. Full suite result is recorded in the final generation report.
- **GameTests:** 54 required GameTests pass, including the two new runtime tests:
  - `superbWarfareCustomExplosionRespectsClaimPerBlock` invokes the real Superb Warfare
    `CustomExplosion` implementation at runtime and verifies protected stone/chest inventory/water
    survive while an unprotected stone block is destroyed (per-block claim boundary behavior).
  - `vanillaExplosionAndDirectDestroyRespectClaim` verifies direct `Level.destroyBlock` denial
    inside a claim, allowance outside, and vanilla explosion preservation of protected blocks
    with unclaimed destruction.
- **Existing negative dependency tests** remain valid: missing SW and wrong version are rejected
  by NeoForge; a metadata-only 0.8.9.2 artifact without API classes reports explicit
  `INIT_FAILED` diagnostics and cannot operate firearms/explosions.

## 6. Known limitations

- Superb Warfare support remains exact-version (`0.8.9.2`). Other versions fail closed with
  diagnostics or startup injection validation, and require re-verification before support.
- The compatibility layer uses two isolated mixins and verified internal names for SW 0.8.9.2;
  they are intentionally narrow and not a stable public SW API guarantee.
- The generic `Level.destroyBlock` protection guard applies to all direct block destruction in
  protected claims, including modded paths; unauthorized/unattributed direct deletion is denied,
  which is the intended fail-closed protection behavior.
- Superb Warfare's block destruction is protected, but SW's own particle/mob/drop and entity
  components remain native; no SW code/assets are copied or modified.
- This milestone does not implement NPC daily routines; Generation 2.7 is separate.

## 7. Recommended next milestone

Generation 2.7: NPC Daily Life & Work Schedules, built on the verified protection behavior.

> Delivered in Generation 2.7; see `docs/SETTLEMENT_GENERATION_2_7.md`.
