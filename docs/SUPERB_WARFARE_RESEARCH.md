# Superb Warfare Integration Research and Verified Findings

**Status:** Phase 11 implementation COMPLETE. Phase 10 Superb Warfare integration remains compatible
and is extended by Phase 11 faction warfare/market features. Phase 12 is complete for approved
scope with explicit limitations. **Generation 2.6 update:** Superb Warfare 0.8.9.2 is now a
mandatory runtime dependency and `com.newfrontiers.armory` adds real NPC firearm/ammunition/
projectile operation and armory procurement; see
`docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md` and
`docs/SETTLEMENT_GENERATION_2_6.md`.
**Verified target:** Superb Warfare **0.8.9.2** (`superbwarfare-0.8.9.2-hotfix.jar`) with
Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0.
**Licensing boundary:** optional integration, reflection/events only, no compile-time SW classes,
no SW code/assets copied or bundled. See `docs/LICENSING_AND_PROVENANCE.md`.

This document separates **verified behavior** from **observations/limitations/unresolved items**.
Sections describing early Phase 0 proposals (e.g. a planned separate integration package or
NPC-driven vehicles) are historical; the actual implementation lives in
`com.newfrontiers.military` and `com.newfrontiers.warfare`.

## 1. Verified Phase 10 compatibility and behavior

- **Optional dependency:** `neoforge.mods.toml` declares `superbwarfare` as `type="optional"` with
  range `[0.8.9.2,0.9.0)`. With SW present, military features activate. With SW absent, the
  dedicated server boots, `SuperbWarfareEventBridge` logs that it stays inactive, diagnostics
  report the optional integration absent, persisted military inspection remains readable, and
  SW-requiring military actions return an explicit unavailable message. Create and Kotlin for
  Forge remain required profile dependencies.
- **Reflective adapter:** `SuperbWarfareAdapter` / `ReflectiveSuperbWarfareAdapter` and
  `SuperbWarfareEventBridge` access SW only through reflection/events. No SW types appear in core
  signatures/imports; the SW jar is never bundled. Presence detection uses `ModList` through
  `IntegrationRegistry`.
- **Supported real turret entities:** verified reflective auto-aim turret spawn support for
  `superbwarfare:hpj_11`, `superbwarfare:laser_tower` and `superbwarfare:waveforce_tower`.
  Live dedicated-server physical combat was exercised with `superbwarfare:hpj_11`.
- **Real combat observation:** a live `hpj_11` deployed for a military organization with an
  online owner player used real configured projectiles (`small_cannon_shell`) and was observed
  through `ProjectileHitEvent$HitEntity` and vanilla `LivingDeathEvent`. Real hit/kill attribution
  requires the asset entity or asset owner player firing the asset's configured SW projectile.
  A dedicated test observed real projectile hits and kill of a real creeper, supply-backed mission
  completion/observation, and no fabricated damage/enemies.
- **Real entity reconciliation:** `MilitaryService.reconcileAssets` distinguishes `ACTIVE`,
  `UNLOADED` and `DEAD` from loaded-chunk observation. Unloaded entities/chunks are unresolved, not
  dead; loaded absent entities are confirmed dead and never respawned. New Frontiers calls no
  force-loading API.
- **Supply and planning scope:** Phase 10 defense missions reserve/consume/release existing
  settlement `StockLedger` stock through existing economy APIs; Phase 10 added no production
  chains, prices, markets or money and did not charge treasury/wallets. Strike plans require
  different blocs plus an active Phase 5 conflict, but offensive execution is planning/validation
  only and intentionally refused.
- **Schema 10 additive persistence:** military organizations/assets/missions/engagements are
  additive validated tags with bounded engagement history (256); malformed records are quarantined.

## 2. Verified Phase 11 findings: NPC combat, diplomacy and turrets

### 2.1 Real NPC-versus-NPC combat and friendly-fire prevention
- `NpcEntity` registers `NpcFactionTargetGoal` (target selector) and vanilla `MeleeAttackGoal`
  with attack damage 4.0 and follow range 24; spawn enables AI (`setNoAi(false)`) without adding
  random wandering. Hostility is derived solely from `FactionDiplomacy` over persisted Phase 5
  active conflicts between different blocs.
- `FactionCombatRuntime` rejects invalid NPC targets (same bloc, allied, ceasefire, neutral,
  unaffiliated/unknown). `FactionCombatEvents` cancels incoming damage against non-hostile targets
  and records observed damage, kills and casualties from real `LivingDamageEvent.Post` and
  `LivingDeathEvent`, updating population/relations/engagement records. No damage or death is
  fabricated.
- **Dedicated verification (p01):** hostile AlphaGuard and RivalGuard NPCs fought with real melee;
  4-damage `NPC_ATTACK` records and a `KILL` occurred; the hostile RivalGuard died. Neutral and
  own/allied NPCs were not targeted by the target goal/friendly-fire guard. After ceasefire,
  non-hostile entities remained untouched and no new engagements were recorded. Conflict/ceasefire
  identity persists in Phase 5 diplomacy.

### 2.2 Real Superb Warfare turret bridge
- `FactionCombatService` synchronizes scoreboard teams for active conflict blocs, online turret
  owners (via `MilitaryOrganization`/settlement bloc) and loaded NPCs. Teams provide SW's own
  targeting with own/allied/neutral/hostile distinctions; ceasefire removes teams so turrets stop
  treating former enemies as targets. `FactionCombatEvents` still cancels non-hostile damage.
- **Dedicated verification (p01):** a real Superb Warfare `hpj_11` entity owned by the player
  targeted a hostile Rival NPC only after vanilla enemy mobs in range were cleared and difficulty
  set to peaceful. It killed the hostile NPC with real projectiles; observed `TURRET_HIT` damage
  (32) and `KILL` records were written; own/neutral protection NPCs kept health 20; the turret's
  real inventory dropped from 32 to 30 shells and energy was consumed. After ceasefire/team
  refresh, teams=0, a ceasefire-protected NPC remained at health 20 and inventory stayed 30 with
  no new engagements.
- **Ammo observation:** `ReflectiveSuperbWarfareAdapter.inspect` reads the real turret inventory
  ammunition count into `AssetSnapshot.ammoCount` (persisted on `MilitaryAsset` with
  backward-compatible default 0). `MilitaryService.reconcileAssets` computes observed decreases and
  calls `FactionCombatService.recordAmmoConsumption`, writing bounded `AMMO_CONSUMED` engagements
  and `AMMUNITION_CONSUMED` regional events. No ammo is spawned or minted.
- **Phase 11 catalog/finished items:** the explicit six-item catalog includes verified SW items
  (`small_shell_ap`, `small_shell_he`, `medium_shell_ap`, `handgun_ammo`, `rifle_ammo`,
  `armor_plate`). Treasury-financed purchases debit existing currency as a monetary sink and
  deliver real physical items to loaded real containers without consuming raw crafting materials;
  replay-safe by UUID, refund once on failed delivery. Physical market barter removes real finished
  stock from a real market chest.

## 3. Observations, limitations and unresolved items

- **Turret target priority (observed limitation):** SW's own AI prioritizes vanilla hostile mobs
  over NPC targets. Phase 11 supplies teams/guards/validation; it does not replace or patch SW
  target AI. Dedicated turret-vs-NPC evidence required clearing vanilla hostile mobs/peaceful
  difficulty. This remains an external behavior to account for in future tests.
- **Online owner requirement:** live SW turrets require an online owner player (SW limitation).
- **SW vehicle chunk behavior:** SW's own `VehicleEntity.keepChunkLoaded` can keep live vehicle
  chunks loaded. New Frontiers calls no chunk-loading/force-loading API itself and treats unloaded
  entities/chunks as unresolved, not dead.
- **`ShootEvent$Post`:** this event is emitted by SW gun items, not turrets; turret shot counters
  remain 0 while hits/kills are observed through projectile-hit/death events.
- **Ammo audit evidence scope:** physical turret ammo decrease (32→30) was observed on the p01
  dedicated run. Final-version physical `AMMO_CONSUMED` record capture remains **unit-tested
  only** (unit test verifies `recordAmmoConsumption` writes bounded engagement + regional event).
  Ammo deltas are reconciled per bounded military pass, so multiple shots between passes are
  recorded as one observed delta.
- **Only `hpj_11` live-combat tested:** `laser_tower`/`waveforce_tower` are supported/audited in
  the reflective adapter but were not live-combat verified in Phase 10/11.
- **Strike plans:** planning/validation only; no offensive mission execution.
- **No NPC gun/vehicle-driver AI** was implemented; NPC melee uses vanilla `MeleeAttackGoal`.
  SW's "mob with guns"/vehicle-control-by-AI features are not used.
- **Licensing ambiguity:** SW README/metadata indicate GPL-3.0, repository also contains LGPL
  text, assets are All Rights Reserved; keep the reflective no-linking/no-bundling boundary until
  clarified in writing.
- **Market catalog verification:** catalog ids were verified against the installed SW 0.8.9.2
  registry in Phase 10 research and GameTests; if SW is absent, SW catalog items cannot be
  physically delivered and SW-requiring paths report unavailable/fail safely without minting items.

## 4. Key verified references (local-only evidence ignored by Git)

- Phase 10 audit/reports: `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`,
  `docs/phases/PHASE_10_IMPLEMENTATION.md`, `PHASE_10_TEST_EVIDENCE.md`, `PHASE_10_LIMITATIONS.md`.
- Phase 11 local evidence: `docs/evidence/phase11_p01_war_*`, `phase11_p01_server4.log`,
  `phase11_p01_market*.txt`, `phase11_p03_nosw.txt`, `phase11_p03_server_nosw.log`,
  `docs/phases/PHASE_11_TEST_EVIDENCE.md`, `PHASE_11_LIMITATIONS.md`.
- Automated final suite: 466 unit tests, 44/44 required GameTests (including market finished-item
  physical delivery and ammo-consumption unit test).
