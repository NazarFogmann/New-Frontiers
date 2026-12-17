# Settlement Generation 2.6 - Faction Armories, Weapon Procurement, and Armed NPC Combat

**Status:** COMPLETE for the Generation 2.6 mission scope, with the explicit limitations in the
final section. Local evidence (isolated world, logs, validation JSON, screenshots and negative
tests) is retained under ignored `run/asset_pipeline/settlement_generation_2_6/`.

**Platform:** Minecraft **1.21.1**, NeoForge **21.1.268**, Java **21**.
**Mandatory Superb Warfare dependency:** **0.8.9.2** (`superbwarfare-0.8.9.2-hotfix.jar`,
SHA-256 `F1003F5E6B9D8A6C5E27592AA33DF9B88C87B71FF3B5E623F4224222AE140535`), declared
`type="required"`, `side=BOTH`, range `[0.8.9.2,0.9.0)`. New Frontiers never bundles or copies
Superb Warfare code, classes, assets or nested JARs.

Generation 2.5 cartography, 2.4 protection/lifecycle/conquest/economy, 2.3 construction/footpaths,
and the default 34-structure capacity contract are preserved. World persistence advances
additively to **schema 15** (`migrateV14ToV15`).

## 1. Superb Warfare source/API findings and native NPC compatibility

The actual 0.8.9.2 runtime and source were inspected. Firearm state is ordinary item NBT/components
on the real registered gun `ItemStack` (`GunData` / `GunProp`, magazine `Ammo`, reload state,
UUID, attachments/perks) and ammunition is drawn from the shooter entity's
`Capabilities.ItemHandler.ENTITY` through SW's real `AmmoConsumer` strategies (`@HandgunAmmo`,
`@RifleAmmo`, `@SniperAmmo` etc.). `handgun_ammo`, `rifle_ammo`, `sniper_ammo` are real registered
`AmmoSupplierItem(Ammo.*, 1)` items; `rpg_rocket_tbg` is the real RPG-7 TBG ammunition item and
`rpg_rocket_standard` the alternate rocket. SW's native reload consumes those physical items from
the entity capability; it does not use a fictional New Frontiers counter.

`SuperbWarfareGunBridge` is the only version-sensitive layer. At initialization it validates:
SW mod id/version, `GunData.from(ItemStack)`, `GunData.tick(Entity, boolean)`,
`GunData.shoot(Entity, double, boolean, UUID)`, `canShoot(Entity)`,
`hasEnoughAmmoToShoot(Entity)`, `countBackupAmmo(Entity)`, `shouldStartReloading(Entity)`,
`startReload()`, `shouldStartBolt()`, `startBolt()`, `save()`, `reloading()`, `get(GunProp)`,
`GunProp.RPM`, the `ammo` field and the `GunItem` class. Unsupported versions fail closed with an
explicit bridge status; missing API classes yield `INIT_FAILED` with the missing class diagnostic.

`NpcRegistry` registers `Capabilities.ItemHandler.ENTITY` for `newfrontiers:npc` as an `InvWrapper`
over the NPC's persistent 27-slot armory inventory. `ArmoryService` places the real SW gun in the
NPC main hand and the real ammunition stacks in that inventory; SW's own `GunData.tick`/`startReload`
loads and reloads the magazine from those items and `GunData.shoot` creates the actual native SW
projectiles and applies SW damage. No fake projectile, numeric-only magazine counter, or artificial
damage substitute is used. Fragile state is synchronised back to the authoritative loadout record
every 4 ticks and on death/relogin; entity NBT strips duplicated `HandItems`/inventory.

### Actual weapon and ammunition IDs

| Role / category | Weapon registry ID | Ammunition registry ID |
|---|---|---|
| Civilian / guard handgun (alternates by role parity/faction stock) | `superbwarfare:glock_17`, `superbwarfare:mp_443` | `superbwarfare:handgun_ammo` |
| Rifleman (eastern factions prefer AK, others M4) | `superbwarfare:ak_47`, `superbwarfare:m_4` | `superbwarfare:rifle_ammo` |
| Sniper | `superbwarfare:svd`, `superbwarfare:awm` | `superbwarfare:sniper_ammo` |
| Anti-armor specialist (specialist only) | `superbwarfare:rpg` | `superbwarfare:rpg_rocket_tbg` (alternate catalogue entry `superbwarfare:rpg_rocket_standard`) |
| Preindustrial melee / crossbow | `minecraft:crossbow`, `minecraft:iron_sword` | `minecraft:arrow` |

### Era and role mapping

- Settlement stage is the authoritative era: `TOWN` and `INDUSTRIAL_CENTER` are modern;
  `CAMP`, `OUTPOST` and `VILLAGE` are preindustrial. No parallel era model exists.
- `NpcRole` comes from the existing NPC profession string (`fromProfession`) or explicit
  `newfrontiers armory loadout <npc> <role>`; the current placeholder profession is unset, so the
  command role argument is the runtime path used for controlled acceptance roles.
- Modern civilians receive only a handgun and finite handgun ammunition (34 rounds). Guards prefer
  a handgun, fall back to a rifle if stock permits. Riflemen receive a rifle and 60 rounds; snipers
  receive a sniper rifle and 20 rounds; anti-armor specialists receive an RPG and at most 2 rockets.
  Missing stock leaves the NPC unarmed; no free replacement is generated.
- Preindustrial NPCs receive crossbows (16 arrows) or iron swords when stock exists. A deterministic
  per-NPC identity bucket gives at most a configurable small fraction (`armoryPreindustrialPistolPercent`,
  default 5%, bounded 0-10%) a basic handgun (stock permitting); never modern military weapons.
- No automatic ammunition replenishment exists. Reload consumes only remaining carried rounds;
  exhausting ammunition sets `out_of_ammo` and the NPC stops firing.

## 2. Armory, physical stock and procurement

- `ArmoryService` uses existing `CentralWarehouse` records and real loaded chest `Container`s
  (both `ACTIVE` and `RELOCATED` physical warehouses; never force-loads chunks, never scans the
  world, never invents storage).
- Physical stock is read directly from item stacks. Loadout issue atomically extracts the real
  weapon/ammunition stacks from faction warehouses, persists the loadout/issue transaction ID, and
  hydrates the entity; failure rolls back best-effort. Duplicate issue is prevented by stable NPC
  identity and issue transaction records.
- 15 maintained procurement entries live in
  `src/main/resources/data/newfrontiers/armory/procurement_catalog.json`; prices are derived from
  inspected SW recipes with material, processing and procurement-overhead components (see
  `docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md`). No player-facing New
  Frontiers weapon/ammunition production chain was added and SW recipes are untouched.
- Procurement is a persistent idempotent transaction: `PENDING` prepared with destination and total
  cost; treasury debited once using a stable reference `armory-procurement:<id>:debit`; physical
  delivery checked/inserted; failure refunds once with `armory-procurement-refund:<id>`;
  reconciliation completes interrupted `PENDING` transactions on restart. Insufficient funds or
  delivery failure never creates items. A single purchase must fit within one destination container
  (e.g. 35 unstackable crossbows is rejected without debit; split transactions are required).
- A 2.6 command tree under `/newfrontiers armory` supplies `status`, `reconcile`, `prices`, `stock`,
  `procure`, `procurements`, `loadout`, `inspect`, `purse`, `fund`, `loot`, `loot-list`, `recoveries`
  and `deliver` (permission level 2). No free-stock production command exists.

## 3. NPC death, weapon recovery, ammunition drops and personal purse loot

One deterministic death transaction ID is derived from the NPC UUID:
`newfrontiers:npc-death:<npc>`; duplicate death callbacks return without further processing.

1. **LOOT_CAPTURED** captures the actual main-hand weapon stack (including GunData/NBT) and actual
   carried stacks from the NPC's armory inventory; the live entity's main hand/inventory are
   cleared and the old loadout is marked `RECOVERED`.
2. **WEAPON_RECOVERY_PREPARED**: the Generation 2.5 political faction territory ownership at the
   death coordinates (`TerritoryBoundary.ownershipMap(data.factionTerritories(), dimension)`) chooses
   the controlling faction. Its eligible loaded warehouse (any active settlement of that faction)
   receives the exact ItemStack/NBT, not a clean replacement. A cross-faction death (NWU NPC on EP
   territory) delivered to the EP warehouse; own-territory death delivered to the NWU warehouse.
3. If the controlling faction has no loaded storage or all containers are full, or the death is
   outside all faction territory (`controllingFaction=""`), the actual full ItemStack stays in the
   durable death recovery record's `pendingWeapon` (escrow) with stage `COMPLETED` and an explicit
   pending-recovery diagnostic. It is never deleted or arbitrarily assigned. `armory deliver
   <recovery>` can deliver an escrow weapon once matching faction storage has capacity; for an
   unclaimed death it reports that there is no controlling faction and retains the escrow.
4. **AMMUNITION_RELEASED**: remaining carried ammunition stacks are spawned as real `ItemEntity`
   drops at the death position with deterministic UUIDs (`<tx>:ammo:<index>`), so reconciliation/
   restart cannot duplicate a drop. Loaded magazine rounds stay inside the recovered weapon's native
   GunData NBT; they are not also dropped as spare items.
5. **MONEY_LOOTED**: the NPC's existing personal purse (funded only by legitimate settlement
   treasury transfers through `armory fund`, with idempotent references) is debited by a
   deterministic bounded fraction (25%-100% of the pre-death purse, seeded from the death/NPC
   identity) into a pending `MoneyLootRecord`. A zero-balance NPC creates a zero-amount record and
   fabricates no money.
6. **COMPLETED**: pickup by a real player via `armory loot` transfers the exact amount once into
   the existing `PlayerWallet` using reference `npc-loot:<id>`; duplicate pickup/second claim is a
   no-op. `SettlementLifecycleService.totalCurrencySupply()` and the market monetary audit include
   treasury balances, player wallets, conquest estates, NPC purses and pending money loot; treasury
   funding, death and pickup conserve total supply exactly.

## 4. NPC combat, hostile mobs, friendly fire and protection

- Target acquisition is bounded per NPC (scan cooldown, range, line-of-sight, living/removed checks)
  and server-authoritative. Civilians/guards engage nearby hostile mobs threatening them (civilians
  do not hunt distant mobs); riflemen/snipers/anti-armor use role range (`28/48/32` blocks).
- Natural hostile mobs receive `HostileMobNpcTargetGoal` against living New Frontiers NPCs added on
  entity join; no unrelated vanilla targeting is changed. Runtime verified a zombie approaching and
  killing an unarmed NPC and an armed civilian acquiring/engaging it with native Glock fire.
- Same-faction and non-hostile-faction NPCs are rejected by `FactionCombatRuntime.isValidNpcTarget`
  (authoritative diplomacy/conflict state); players are only defensive targets if the NPC's
  `lastHurtByMob` is that player. No new faction-war system was introduced.
- Generation 2.4 protection behavior is unchanged for players/unrelated sources. One scoped
  integration fix allows an explosion whose source is a living NPC belonging to the same faction as
  the protected settlement to damage non-NPC entities (so a faction anti-armor specialist can
  defend its own territory); unauthorized explosions remain filtered. NPC-vs-NPC damage remains
  guarded by `FactionCombatEvents`.

## 5. Persistence, schema 15 and restart recovery

`NewFrontiersWorldData` advances from schema 14 to **15** with a real additive `migrateV14ToV15`
creating empty lists when absent, preserving all existing data and fabricating no items/purses.
New stores: `armoryProcurements`, `npcLoadouts`, `npcPurses`, `moneyLoot`, `deathRecoveries`.
Records validate stable UUIDs, bounds and referential integrity; malformed records are quarantined
in the existing `rejected` store. Unknown/future schemas remain read-only. `totalCurrencySupply`
includes the new balances. Reconciliation reloads pending procurement, pending money loot, deaths
at any pre-completion stage and loaded NPC equipment (bounded per pass, configurable tick interval
and loadout cap).

## 6. Acceptance evidence

All local paths are relative to ignored `run/asset_pipeline/settlement_generation_2_6/`.

- **Build/tests:** `gradlew test` **596/596 JUnit** (0 failed/errors/skipped; `logs/tests_final.log`);
  `runGameTestServer` **52/52 required GameTests** (`logs/gametests_iter2.log`, including new
  `armoryProcurementDeliversPhysicalItemsAndDebitsExactlyOnce` with pending/interrupted
  reconciliation, `armoryLoadoutDeathRecoveryAmmoDropAndMoneyConservation`, full-warehouse +
  escrow delivery and `hostileMobAcquiresAndDamagesNpc`). Earlier pre-feature baseline 590/48.
- **Fresh isolated world:** `NF_Settlement_Gen26_Final` (new profile/server/client directories
  under the ignored sandbox, server+client mods only Create 6.0.10, Kotlin for Forge 5.13.0 and
  Superb Warfare 0.8.9.2; no Xaero/WorldEdit). Controlled factions: NWU_Town (town, NWU),
  EP_Town (town, Eastern Pact), ECL_Camp (camp, ECL), Neutral_Village (village,
  `newfrontiers:unaffiliated`, valid neutral NPC identity); four physical 16-chest warehouses and
  four authoritative `factionTerritories` cells.
- **Procurement/economy:** 28 completed procurement transactions; NWU treasury 10000 -> 756 before
  funding, EP 10000 -> 8200, ECL 10000 -> 6236; exact replays produced no second debit/delivery;
  final-world runtime check at NWU balance 356 rejected `superbwarfare:rpg` x1 (cost 1800) as a
  durable `FAILED` record (`debited=false`) with no balance, stock or supply change, and explicit
  replay of completed ECL crossbow x20 transaction `60a0fff4-3a01-4663-8c4b-53c9e40aa6ff` returned
  `COMPLETED` with no second debit, delivery or supply change (`final_insufficient_replay.json`).
  Total supply tracked across purchases (purchases are documented monetary sinks).
  `reports/validation/final_prerestart.json`, `final_postrestart.json`,
  `final_postrestart_pickup_delivery.json`, `final_money_pickup.json`.
- **Native NPC firearms:** real SW Glock 17, AK-47, SVD and RPG fired through native logic with
  native damage/projectiles, magazine decreases, reloads consuming carried physical ammunition and
  eventual `out_of_ammo` (Civilian_A Glock 17+17; Guard Glock; Rifleman AK 30+30 reload; Sniper SVD
  10+10; AntiArmor RPG 1+1 reload; crossbow 16->11 arrows killing a husk; iron sword melee hits).
  Evidence: `final_combat_firearms1.json`, `final_combat_firearms2.json`,
  `logs/final_combat1.out.txt`, `logs/final_combat2.out.txt`.
- **Protected RPG defense fix:** `AntiArmor_NWU` fired native RPG at a 200 HP husk at (28,100,24)
  inside NWU_Town protected claim/territory; husk took staged explosion damage and died; RPG
  reloaded from carried rocket (`final_combat_firearms1.json` / `final_combat_firearms2.json`).
- **Loadouts/persistence:** NWU/EP civilians and military roles armed from purchased stock;
  Civilians_C/NWU_Zero unarmed when stock absent; 40 preindustrial ECL NPCs resolved to 33
  crossbow, 5 iron sword, 1 Glock 17 (2.5% deterministic pistol exception), 1 subsequently dead
  recovered; no modern rifles/snipers/RPG appeared. After clean save/stop/restart all examined
  loadout roles/weapons/loaded magazines/carried reserves matched byte-for-byte and stocks matched;
  restart loaded schema 15 with 58 NPCs, 54 loadouts, 28 procurements (`final_postrestart.json`).
- **Death/recovery:** cross-faction NWU death on EP territory delivered preserved Glock NBT to EP
  chest (29,100,8) and dropped 17 handgun_ammo; own-territory death delivered preserved NBT to NWU
  chest (5,100,8), dropped 17 handgun_ammo and produced 144 deterministic loot from 400 purse.
  Zero-balance unarmed NPC produced amount-0 loot and no fabricated currency. ECL full warehouse
  retained Pre_06 crossbow in durable escrow; after restart delivery was refused while full, then
  accepted once one slot was cleared; Pre_05 iron sword (amount 148 loot) and Pre_07 crossbow with
  16-arrow drop survived restart and delivered exactly once. Unclaimed death retained escrow with
  `controllingFaction=""` and `deliver` refused without assignment. Total supply stayed **24908**
  through funding/death/pickup/delivery (`final_deaths1.json`, `final_deaths2.json`,
  `final_ocr_cycle_*.json`, `final_postrestart_*.json`).
- **Money pickup (real client player):** Dev picked up 144 (wallet 0->144) and after restart 148
  (144->292); duplicate pickup left balance 292 and one wallet journal entry per loot reference;
  supply 24908 conserved (`wallets=292, npcPurses=308, pendingMoneyLoot=0, treasuries=24308`).
- **Real client:** Minecraft NeoForge 1.21.1 client launched against the isolated dedicated server
  with SW 0.8.9.2; joined as `Dev` twice (initial and post-restart), client capabilities
  `minimap=ABSENT worldMap=ABSENT`; SW client mixins/assets loaded. Five 280-490 KB screenshots:
  `reports/screenshots/final_client_sw_rifle_and_npcs.png`,
  `final_client_combat_rifleman.png`, `final_client_armory_npcs.png`,
  `final_client_postrestart_loot.png`, `final_client_after_restart.png`
  (`reports/validation/final_client_evidence.json`).
- **Negative dependency validation:** missing SW rejected by NeoForge ("Missing or unsupported
  mandatory dependencies ... Expected range: [0.8.9.2,0.9.0), Actual version: [MISSING]");
  metadata-only fake SW 0.8.9.1 rejected with same message; metadata-only fake SW 0.8.9.2 with no
  API classes started with `bridge=INIT_FAILED (Superb Warfare firearm bridge initialization
  failed: ClassNotFoundException: com.atsuishio.superbwarfare.data.gun.GunData)`. Evidence:
  `logs/neg_missing_sw.log`, `logs/neg_bad_version.log`, `logs/neg_missing_api.log`,
  `reports/validation/final_neg_missing_api.json`.
- **Performance:** acceptance population 58 NPC records / 54 loadouts / 28 procurements;
  `armory status` reconciliation `lastPassMs` 0.011-0.178 ms; 10 RCON `armory reconcile` round
  trips average 0.39 ms (max 0.89 ms); scheduler `category armory executed=562 failed=0`, all
  categories `failed=0`, tick average 49.991 ms/p95 51.580 ms over 11,245 samples with 2,079 ms
  measured work average in the local sandbox; startup baseline with 0 loadouts 0.016-0.023 ms.
  No 1,000-NPC stress profile was run (`final_prerestart.json`).
- **Regression:** all 2.5 cartography, 2.4 protection/lifecycle/conquest/economy, 2.3 bridge/
  footpaths and default 34-structure catalogue tests pass; default generation unchanged; high-bank
  cliff bridge hardening remains deferred/NOT VERIFIED.

## 7. Known limitations and explicit non-claims

- High-bank cliff-height bridge hardening remains **NOT VERIFIED / deferred** from 2.4; no
  2.3/2.4 generation or bridge code was changed.
- Superb Warfare support is exact-version (`0.8.9.2` hotfix); other versions fail safely and need
  re-verification/adapter updates. SW's own runtime code/licences are not bundled.
- SW custom explosions destroy blocks through SW's own deferred block pass; 2.4 `ExplosionEvent`
  block filtering could not fully intercept that external path and RPG cratering inside claims
  was observed in 2.6. This is resolved in **Generation 2.6.1** by the verified isolated
  `CustomExplosion.processBlockList` and `Level.destroyBlock` protection hook; see
  `docs/SETTLEMENT_GENERATION_2_6_1.md`. Alive faction NPC explosions inside their own protected
  territory remain authorized for entity defense, not for block modification; all other 2.4
  protection behavior remains.
- Procurement delivery is bounded to a single loaded destination container per transaction; very
  large unstackable batches must be split (fails safely with no debit).
- The `second` `/kill` command caused a controlled death in acceptance; normal player combat and
  PvP were not separately exhaustively tested. No complete PvP or faction-war system was added.
- Performance evidence is bounded acceptance-sandbox sampling rather than a long-duration profiler
  trace or 1,000-NPC stress test. Real-client evidence covers joining, weapon/HUD rendering, NPC
  scenes and post-restart presence; it does not manually exercise every keybind or inventory click.

## 8. Recommended Generation 2.7 scope> Delivered in Generation 2.7; see `docs/SETTLEMENT_GENERATION_2_7.md`.

Implement NPC daily-life/work schedules (sleep allocation, workplace assignment, day/night shifts
and combat/emergency overrides) on top of persisted NPC identity/loadout state. Keep Generation 2.6
armory, custody, exact-once death/recovery, procurement and withdrawal services reusable by future
caravans/trains/patrols; do not add caravans/trains/railway cargo or production chains in 2.6.

