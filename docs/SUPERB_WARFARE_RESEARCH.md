# Superb Warfare Integration Research

> **Superseded in part by Phase 10:** see `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md` for the
> verified runtime API/event/NBT audit and the implemented reflective integration. Earlier notes
> below remain historical Phase 0 research.

**Mod version inspected:** 0.8.9.2 (release jar `superbwarfare-0.8.9.2-hotfix-mc1.21.1-...jar`)
**Source branch:** `0.8.9.2-1.21` at `e0c2b27fb8bac4d6ae0708b1f0740ee5bf8dab10`
**Minecraft:** 1.21.1
**NeoForge:** declared `[21.1.203,)`; tested here on 21.1.268
**Loader:** `kotlinforforge` (Kotlin for Forge), `loaderVersion="[5.8.0,)"`
**Source:** https://github.com/Mercurows/SuperbWarfare

## 1. Compatibility

| Item | Finding | Status |
|---|---|---|
| Minecraft 1.21.1 | Native 1.21.1 build exists (`0.8.9.2-hotfix`) | VERIFIED (release metadata + server load) |
| NeoForge | Requires 21.1.203+; loads on 21.1.268 | VERIFIED (server run) |
| Java 21 | Built with Java 21 toolchain | VERIFIED (build script) |
| Kotlin for Forge | Mandatory external dependency; 5.13.0 used in the test | VERIFIED (server run) |
| SimpleBedrockModel | Declared required, but **jarJar-bundled** (2.5.1.1) | VERIFIED (jarjar metadata + run) |
| GeckoLib | Declared optional, **jarJar-bundled** 4.7.5 | VERIFIED |
| Curios | Optional, jarJar-bundled 9.2.0 | VERIFIED |
| Cloth Config | Optional, jarJar-bundled 15.0.140 | VERIFIED |
| Ponder / Flywheel | JarJar-bundled (also Create dependencies) | VERIFIED; co-install risk noted |
| Rhino | JarJar-bundled 1.8.1-SNAPSHOT | VERIFIED |

Phase 0 executed a dedicated server with Superb Warfare 0.8.9.2 + KotlinForForge 5.13.0 (no Create)
**and** with Create 6.0.10 added. Both runs reached `Done (...)`, logged
`Optional integration detected: superbwarfare 0.8.9.2`, and stopped cleanly. This verifies
load-time compatibility only. Weapons, vehicles, AI and combat were **not** exercised.

## 2. Content and systems found in source

| Area | Implementation | Integration relevance |
|---|---|---|
| Entity registration | Kotlin `object ModEntities` with `DeferredRegister<EntityType<*>>(BuiltInRegistries.ENTITY_TYPE, "superbwarfare")` | Entities are standard NeoForge entities with registry names |
| Vehicles | `VehicleEntity extends Entity` (Kotlin `open class`), subclasses for tanks, APCs, trucks, boats, planes, helicopters, artillery, drones | Can be spawned/owned by settlements; seats, guns, OBB collision, damage models |
| Vehicle data | Data-driven `VehicleData`, `GunData`, model/LOD entries | Content can be extended via JSON/resource packs |
| Guns | `GunItem` / `GunGeoItem` hierarchy; many concrete guns; ammo consumer strategies | Can be equipped to NPCs as normal items |
| Ammunition | Ammo items and gun data (`ammo_consumer_strategy`, magazine/reload data) | Settlement supply chains can produce/consume ammo |
| Damage | Custom projectile entities + `ProjectileHitEvent`, `PreKillEvent`; vehicle damage modifiers | Damage attribution and kill credit can be observed |
| Teams | Vanilla scoreboard `Team` / `isAlliedTo` checks; `SeekTool.IS_FRIENDLY`; `TowerAI` uses team relations | Settlements can be mapped to scoreboard teams for friend/foe behaviour |
| AI | `TowerAI` for auto-aiming turrets; `MobGunData` can arm mobs with guns (feature marked under development; spawn config disabled by default) | Settlement garrison AI will likely need our own goals, not SW's player-centric AI |
| Spawning | `ModEntities` spawn placements + `SpawnConfig` (`spawn_senpai`, `spawn_steel_coil`, `spawn_mob_with_guns` all default false) | No uncontrolled world spawns by default |
| Public API | `com.atsuishio.superbwarfare.api.event`: `ShootEvent.Pre/Post`, `ProjectileHitEvent.HitEntity/HitBlock`, `PreKillEvent`, `LoadingDataEvent`, `LoadingJsonEvent`, `ReloadEvent`, `RegisterContainersEvent`, `RenderPlayerArmEvent`, `ClientVehicleFireEvent` | NeoForge events posted on `NeoForge.EVENT_BUS`; usable without subclassing internals |

The API events carry `@ApiStatus.AvailableSince` annotations (e.g. `ShootEvent` since 0.8.9,
`ProjectileHitEvent` since 0.8.7, `PreKillEvent` since 0.8.0), which is a positive signal but not a
formal stability guarantee.

## 3. What New Frontiers could use

Compliant, low-coupling uses:

1. **Arm settlement guards** with `GunItem`s and ammo through normal item inventories.
2. **Spawn and own vehicles** as entities for garrisons/patrols; persist ownership in settlement data.
3. **Listen to `ProjectileHitEvent` / `PreKillEvent`** to attribute damage and update settlement
   relations, without touching SW internals.
4. **Map settlement factions to vanilla scoreboard teams** so SW's friendly-fire and turret logic
   recognises allies.
5. **Produce weapons/ammo** in settlement industry using SW item IDs (data-driven recipes).
6. **Use artillery/vehicles as military assets** only after verifying control APIs and AI behaviour.

What not to assume:

- SW has no faction/diplomacy system for settlements; New Frontiers must own that.
- SW's AI is designed around players and vanilla mobs, not autonomous settlement armies.
- Vehicle control by non-player entities is **UNKNOWN** and needs Phase 10 testing.
- SW does not provide a stable "military unit" abstraction; garrisons remain our domain model.

## 4. Licensing and redistribution

Findings (conflicting signals must be resolved before any code-level integration):

| Source | Statement |
|---|---|
| `README-en.md` | "Code: GPL-3.0 License. Assets: All Rights Reserved." |
| `gradle.properties` / jar `neoforge.mods.toml` | `mod_license=GNU General Public License v3.0` |
| Repository files | Both `COPYING` (GPL-3.0) and `COPYING.LESSER` (LGPL-3.0) are present |
| GitHub licence detection | Reports LGPL-3.0 |

Consequences:

- The **assets are All Rights Reserved**; do not copy models, textures, sounds or animations.
- The code is GPL-3.0 according to the author's README and mod metadata. Compiling against GPL code
  and distributing the result can impose GPL obligations on the combined work. This is incompatible
  with an All-Rights-Reserved core unless the project explicitly adopts a compatible licence or
  isolates the integration in a separately licensed adapter.
- The presence of LGPL text creates provenance ambiguity for some files. Treat the strictest
  interpretation (GPL for code, ARR for assets) until the author clarifies.
- **Do not bundle the Superb Warfare jar** in the New Frontiers distribution. It is an optional
  third-party installation.
- Default integration strategy: **no compile-time dependency**; optional events/reflection only; a
  separate adapter may be considered in Phase 10 with an explicit licensing decision.

This is a decision for the project owner, recorded in `LICENSING_AND_PROVENANCE.md`. Phase 0 does not
add any Superb Warfare code or dependency.

## 5. Proposed integration design (Phase 10)

```
com.newfrontiers.integration.military
  MilitaryService            (core interface; no SW types)
  MilitaryUnavailable        (null object)

com.newfrontiers.integration.superbwarfare
  SuperbWarfareMilitaryService   (loaded only when superbwarfare is present)
```

- Detection: `ModList.get().isLoaded("superbwarfare")`.
- Core features (settlement garrison, military budget, supply) work without SW; only the actual
  weapons/vehicles are disabled.
- Armament is data-driven: item IDs, ammo IDs, vehicle IDs validated at load; missing IDs log a
  clear diagnostic.
- Damage attribution uses the public events; no mixins.
- Teams: create scoreboard teams per settlement/faction, assign NPCs and vehicles; document that
  this is a compatibility bridge, not the diplomacy model.
- All combat AI remains server-authoritative and budgeted.

## 6. Test plan for Phase 10

| Test | Criterion |
|---|---|
| Load with SW + KFF only | Core and SW start; no missing dependency crash (already PASS in Phase 0) |
| Load without SW | Core starts; military features report unavailable (PASS) |
| Spawn a vehicle and assign an NPC driver | Vehicle moves under NPC control |
| Fire a gun from an NPC | Projectile spawns; ammo consumed; `ShootEvent` observed |
| Damage attribution | `ProjectileHitEvent`/`PreKillEvent` identify shooter and victim |
| Team friendly-fire | Allied NPC/vehicle does not target allies |
| Persistence | Vehicle ownership survives restart |
| Performance | Garrison combat does not exceed tick budget |

## 7. Limitations / unknowns

- Vehicle control by AI is not documented or verified.
- The "mob with guns" feature is explicitly marked under development and disabled by default.
- JarJar-bundled Flywheel/Ponder could conflict with Create's versions in a client pack; the server
  co-install passed, but a client co-install test is still required.
- No formal API stability guarantee; SW is a fast-moving mod.
- Licensing ambiguity must be resolved before any deep integration.


## Phase 11 Superb Warfare usage (COMPLETE)

Phase 11 builds on the Phase 10 reflective adapter without bundling or linking Superb Warfare code:

- **Finished items:** six verified SW items are purchasable through the explicit market catalog;
  purchases debit existing treasury currency (monetary sink) and deliver real physical items to a
  real container; raw crafting materials are not consumed for these purchases.
- **Turret target bridge:** during an active Phase 5 diplomatic conflict, `FactionCombatService`
  builds scoreboard teams for conflict blocs and SW turret owners from persisted data so SW's own
  targeting can distinguish hostile/friendly/neutral/own entities. Friendly-fire is also guarded by
  `FactionCombatEvents`; ceasefires remove teams.
- **Ammo observation:** `ReflectiveSuperbWarfareAdapter` reads real turret inventory ammo count into
  `AssetSnapshot.ammoCount`; `MilitaryService.reconcileAssets` records observed decreases as
  bounded `AMMO_CONSUMED` engagements and `AMMUNITION_CONSUMED` regional events. No ammo is minted
  or fabricated.
- **Real combat verified:** a live `superbwarfare:hpj_11` turret physically targeted and killed a
  hostile faction NPC with real projectiles after SW's vanilla-enemy priority was cleared; own and
  neutral NPCs were untouched, turret inventory dropped 32 -> 30, energy was consumed, and a
  ceasefire stopped targeting (`phase11_p01_war_*`, server4 log).
- **Absent SW:** dedicated no-SW boot verified graceful fallback (`Superb Warfare is absent; combat
  event bridge stays inactive`, `military status` shows unavailable, all persisted Phase 11 state
  and buildings remain readable).

Caveat: SW turret AI still prioritizes vanilla enemy mobs over NPC targets; Phase 11 supplies teams
and guards rather than replacing SW target AI. See `PHASE_11_LIMITATIONS.md`.
