# Settlement Generation 2.6 - Superb Warfare 0.8.9.2 Research and Recipe Audit

**Target:** Minecraft **1.21.1**, NeoForge **21.1.268**, Java **21**.
**Verified artifact:** `superbwarfare-0.8.9.2-hotfix.jar` (Modrinth/GitHub release candidate for
1.21.1, mod id `superbwarfare`, version `0.8.9.2`), SHA-256
`F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`.
Supporting runtime jars used in the isolated profile: Create `6.0.10`
(`EF87FE5709F1BA1F5B8BB20A2925B5AFB4669E178FD6D8BF10C167759EEFE37A`) and Kotlin for Forge
`5.13.0-all` (`1AA52C3E992D8EE4D1B9E9BDB0C62BF7AD03845195136D63F312ADE6F30809DE`). SW itself
contains/nests its runtime dependencies (`simplebedrockmodel`, GeckoLib, Curios, Cloth Config, etc.);
New Frontiers does not copy or bundle any of them.

## 1. Licensing and provenance boundary

Superb Warfare upstream license signals are mixed/ambiguous (repository metadata mentions
GPL-3.0, LGPL text appears in the repository, assets are All Rights Reserved). New Frontiers does
not assume a redistribution permission: no SW classes, assets, data, source or JAR are bundled,
copied, or linked at compile time. All SW access lives in the isolated reflective compatibility
layer `com.newfrontiers.armory.SuperbWarfareGunBridge` (plus existing military reflection adapters);
the installed SW jar is read at runtime only in ignored local test profiles. Public users must
install SW 0.8.9.2 separately. Local artifact/source decompilation under
`run/asset_pipeline/settlement_generation_2_6/research_sources/sw_0_8_9_2/` is research-only and
ignored by Git.

## 2. Actual registry and firearm architecture findings

- SW weapons are real `GunItem` registrations; the game loads per-weapon defaults from
  `data/superbwarfare/sbw/guns/<id>.json` (`Damage`, `Velocity`, `Magazine`, `RPM`,
  `EmptyReloadTime`, `Projectile`, `ExplosionDamage`, `ExplosionRadius`, `AmmoType`, etc.).
- Gun state is ordinary DataComponents/custom-data NBT on the stack (`GunData` fields including
  `Ammo`, `ReloadState`, `ReloadTime`, `IsEmpty`, `UUID`, attachments/perks). `GunData.save()`
  writes the tag back. Persisting the ItemStack preserves magazine, reload and attachment state.
- `GunData.tick(shooter, inMainHand)` updates timers/reload/bolt state; `startReload()` starts the
  native reload; `GunData.shoot(shooter, spread, zoom, targetUuid)` invokes the real `GunItem.shoot`
  path, which consumes magazine ammunition and creates the actual registered projectile entity
  through `CustomData`/`LaunchableEntityTool` or direct entity creation. `RpgItem` extends the
  normal gun shoot path and spawns `superbwarfare:rpg_rocket_tbg`/`rpg_rocket_standard`.
- Ammunition uses `AmmoConsumer` strategies. Handguns use `@HandgunAmmo` (`PlayerAmmoStrategy`),
  rifles/snipers use the corresponding `@*Ammo` strategies; all resolve real ammunition items in
  the shooter's `Capabilities.ItemHandler.ENTITY` through `InventoryTool.consumeAmmoItem`. The
  registered `handgun_ammo`/`rifle_ammo`/`sniper_ammo` items are `AmmoSupplierItem(Ammo.*, 1)`:
  one item = one round. RPG rockets are real `RpgRocketTBGItem` stacks (stack size 16).
- Verified item IDs: `superbwarfare:glock_17`, `superbwarfare:mp_443`, `superbwarfare:ak_47`,
  `superbwarfare:m_4`, `superbwarfare:svd`, `superbwarfare:awm`, `superbwarfare:rpg`,
  `superbwarfare:handgun_ammo`, `superbwarfare:rifle_ammo`, `superbwarfare:sniper_ammo`,
  `superbwarfare:rpg_rocket_tbg`, `superbwarfare:rpg_rocket_standard`.
- Native projectiles observed in runtime: SW bullet/tracer projectile entities for Glock/AK/SVD and
  `superbwarfare:rpg_rocket_tbg` for the RPG. RPG explosion uses SW `CustomExplosion` with radius 11
  and explosion damage 150 for the TBG projectile. (SW `ExplosionConfig` block-destruction path is
  external and runs before NeoForge `ExplosionEvent.Detonate` filtering.)
- Non-player compatibility: SW's ammo consumers call
  `shooter.getCapability(Capabilities.ItemHandler.ENTITY)`; no Player-specific code is required
  for `ItemAmmoStrategy`/`PlayerAmmoStrategy`'s item-handler branch or for `GunData.shoot` when a
  valid shooter entity is supplied. New Frontiers registers that capability for `NpcEntity` over
  its real 27-slot `armoryInventory`, hydrates the real gun/ammo ItemStacks, and calls the real
  tick/reload/shoot methods reflectively. This is genuine native NPC firearm operation, not a
  fabricated damage or projectile substitute.

## 3. Recipe audit and procurement price construction

Actual recipes were extracted from the 0.8.9.2 jar (`data/superbwarfare/recipe/*.json`). All
firearm-blueprint transformations are `minecraft:smithing_transform` requiring a blueprint
template, an intermediate material pack base and a specific addition (`c:plates/plastic`,
`minecraft:iron_ingot`, `#minecraft:logs`, `minecraft:dispenser`,
`#superbwarfare:ingots/cemented_carbide`, etc.); ammunition and rockets are shaped crafting
recipes with explicit counts (e.g. 64 handgun rounds per craft). Recipes have no byproducts,
processing-time, energy/fuel or machine requirements beyond vanilla crafting/smithing tables.
Material packs/blueprints are intermediate SW components; the maintained catalogue resolves their
raw material contribution into a single material cost to avoid double-counting and does not claim
to run a live recursive solver in production code.

**Methodology:** for each procured item the maintained table records the actual output item ID,
recipe source, material cost (raw material inputs valued with existing commodity/value policy),
processing cost (vanilla crafting/smithing labor) and procurement overhead (faction import/
administration margin), then `unit_price = material_cost + processing_cost + procurement_overhead`.
All components are positive; `ArmoryTest` checks positivity and catalogue identity coverage, and
GameTests verify treasury debit equals `unit_price * quantity`, exact-once delivery and
conservation. Prices are a maintained balance table, not an adaptive market price.

| Output (registry ID) | Qty per recipe | Type / inputs (verified) | Material | Processing | Overhead | Unit price |
|---|---:|---|---:|---:|---:|---:|
| `superbwarfare:glock_17` | 1 | smithing: common material pack + plastic plate + blueprint | 165 | 70 | 45 | **280** |
| `superbwarfare:mp_443` | 1 | smithing: common material pack + iron ingot + blueprint | 175 | 70 | 45 | **290** |
| `superbwarfare:ak_47` | 1 | smithing: rare material pack + log + blueprint | 760 | 260 | 180 | **1200** |
| `superbwarfare:m_4` | 1 | smithing: rare material pack + steel ingot + blueprint | 840 | 280 | 200 | **1320** |
| `superbwarfare:svd` | 1 | smithing: epic material pack + cemented carbide ingot + blueprint | 1450 | 420 | 330 | **2200** |
| `superbwarfare:awm` | 1 | smithing: epic material pack + spyglass + blueprint | 1750 | 480 | 370 | **2600** |
| `superbwarfare:rpg` | 1 | smithing: rare material pack + dispenser + blueprint | 1150 | 350 | 300 | **1800** |
| `superbwarfare:handgun_ammo` | 64 | shaped: copper ingots + copper plates + gunpowder + primer | 2 | 2 | 2 | **6** |
| `superbwarfare:rifle_ammo` | 48 | shaped: steel ingots + copper plates + gunpowder + primer | 4 | 3 | 3 | **10** |
| `superbwarfare:sniper_ammo` | 16 | shaped: tungsten ingots + copper plates + gunpowder + primer | 8 | 5 | 5 | **18** |
| `superbwarfare:rpg_rocket_tbg` | 2 | shaped: fusee + iron ingot + high-energy explosives + grain | 55 | 20 | 15 | **90** |
| `superbwarfare:rpg_rocket_standard` | 2 | shaped: fusee + iron ingot + copper plate + grain + gunpowder | 42 | 18 | 10 | **70** |
| `minecraft:crossbow` | 1 | vanilla shaped: sticks + iron + string + tripwire hook | 26 | 6 | 3 | **35** |
| `minecraft:iron_sword` | 1 | vanilla shaped: 2 iron ingots + stick | 28 | 4 | 3 | **35** |
| `minecraft:arrow` | 4 (vanilla batch) | vanilla shaped: flint + stick + feather | 1 | 1 | 1 | **3** |

No New Frontiers weapon/ammunition crafting recipe or production chain was added; SW recipes are
untouched. Prices feed only treasury-funded faction procurement (`ArmoryService.procure`).

## 4. Native acceptance results and limitations

- NPC native firing was verified for Glock 17 (17-round magazine), AK-47 (30-round magazine),
  SVD (10-round magazine), RPG (single-shot, reload from carried rocket) and vanilla crossbow.
  Observed magazine decrements, real reload state changes, physical reserve consumption, native
  projectiles and target damage/kills match SW's real mechanics.
- Native RPG behavior was verified in unclaimed and own-faction protected territory (after the
  scoped protection authorization); SW also cratered terrain blocks through its own block pass.
  This external block pass is documented as a known limitation in `docs/SETTLEMENT_GENERATION_2_6.md`.
- Effective gameplay distance/accuracy is subject to SW weapon defaults and NPC spread values
  (sniper 0.3, rifleman 2.0, anti-armor 1.0, handgun 1.5) because SW projectiles are real entities;
  long-range rocket drops were observed and are normal SW ballistics.
- Only exact version 0.8.9.2 is supported. A metadata-only fake 0.8.9.1 jar was rejected by
  NeoForge; a metadata-only fake 0.8.9.2 jar yielded an explicit `INIT_FAILED` missing-`GunData`
  diagnostic. Real runtime with the actual artifact reported `ACTIVE` and firearm API verified.
