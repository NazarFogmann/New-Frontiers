# Generation 3.1 — Faction Warfare & Military Campaigns (Architecture)

Status: **IMPLEMENTED (simplified MVP scope)**. Generation 3.1 is not declared COMPLETE until
integrated QA and validation pass.

## Reused systems

- `PoliticalRegistry` / `DiplomacyService`: bloc IDs and relations. War state sets the bloc
  relation to hostile (`-100`) and restores a neutral-ish relation on peace.
- `SettlementService`: settlement records, capture, deletion and faction changes.
- `SettlementPopulationService`: resident population and available workforce. Military
  manpower is represented by resident `NpcRecord`s assigned to formations; no duplicate
  population is created.
- `NpcService` / `NpcEntity` / `NpcFactionTargetGoal`: real NPC movement via
  `PathNavigation` and real melee combat. Hostility is enforced by existing faction combat
  rules.
- `MilitaryService`, `MilitaryAsset`, `MilitaryMission`: existing organizations, real SW
  turrets, missions, supply reservation and combat observation.
- `MilitarySupportService`: real SW vehicles/mortars, virtual crews, forward HQ ammo,
  outpost maintenance. Formation vehicle IDs reference these records; no second vehicle.
- `FactionCombatService` / `FactionCombatRuntime`: scoreboard teams, friendly-fire guards,
  loaded target validation.
- `SuperbWarfareAdapter` / `ReflectiveSuperbWarfareAdapter`: native SW entity inspection
  and mortar firing.
- `StockLedger`, `SettlementEconomy`, construction and liquidation stores: preserved as-is.
- Scheduler: bounded periodic strategic and battle ticks.

## New records

- `FactionRelationRecord`: canonical bloc-pair relation state, score, reason, war id.
- `WarRecord`: war lifecycle, cause, participants, campaigns, outcome.
- `MilitaryFormationRecord`: formation type/status, owning faction, home settlement, member
  NPC ids with original professions, vehicle/artillery ids, command, target, casualties.
- `CampaignRecord`: war, factions, type, target settlement/outpost/formation, formations,
  phase, occupation progress, retry cooldown, outcome.
- `BattleRecord`: local engagement, area, participants, status, start/update/end, HQ id,
  occupation progress.

## Manpower model

Military manpower is not a separate pool. It is a reservation over alive resident
`NpcRecord`s in the owning faction's settlements. Recruitment changes the NPC profession to
`military_infantry` and stores the prior profession in the formation member record.
`SettlementPopulationService.availableWorkforce` subtracts NPCs assigned to non-terminal
formations. Demobilization restores the prior profession. Casualties are removed from the
formation and the NPC record is marked dead through the existing lifecycle. No NPC entity
duplication is created.

## Strategic and tactical model

- `FactionWarfareService` schedules a bounded director pass every 200 ticks and a battle
  pass every 20 ticks.
- The director evaluates bloc pairs using distance, population, military assets, active
  campaigns and doctrine. It only declares war when hostility/relation and thresholds allow,
  with per-pair cooldowns and bounded active campaigns.
- Campaigns move infantry by issuing real `PathNavigation.moveTo` commands to loaded member
  NPCs. Vehicles/artillery are assigned to formations but are not teleported; direct
  vehicle pathfinding is not provided by Superb Warfare, so vehicle movement is limited to
  the native SW behavior unless a safe adapter becomes available.
- When opposing formations are within range in a loaded area, a `BattleRecord` is created.
  Existing hostile targeting goals and damage guards perform actual combat.
- Forward HQ and outpost services are reused by battle area and formation members.
- Settlement capture uses the existing `SettlementService.capture` API after configurable
  occupation progress (1200 ticks) with defenders absent. Capture preserves StockLedger,
  buildings, construction projects and economy.
- Wars conclude with `OBJECTIVES_COMPLETED`, `STRATEGIC_DEFEAT`, `PEACE_TREATY`,
  `CEASEFIRE`, or `ADMINISTRATIVE_TERMINATION`. Wars do not destroy settlements.

## Persistence

- Schema 27 additive stores: `factionRelations`, `wars`, `militaryFormations`,
  `campaigns`, `battles`, `factionDoctrines`.
- Migration v26->v27 adds empty lists. Caps bound the stores.
- Settlement deletion cancels/resolves campaigns and formations before existing cleanup.

## Performance

- Bounded strategic evaluation (all bloc pairs/pass, capped by MAX_ACTIVE_WARS).
- Bounded formation/campaign/battle processing.
- No chunk force-loading.
- No full-world scan per tick; uses existing settlement and asset lists.

## Limitations

- Real vehicle autonomous pathfinding is not provided by Superb Warfare; vehicles are
  assigned and supported but not pathed by this implementation.
- Offensive strike execution was not implemented in Phase 10; Gen3.1 adds capture campaigns
  only, not full strike execution.
- Integrated multiplayer/scale validation remains required after this implementation.