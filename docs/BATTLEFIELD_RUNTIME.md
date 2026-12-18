# Generation 3.1 — Battlefield Runtime Completion (Status)

Status: **PARTIALLY COMPLETE** — core battlefield runtime fixes implemented and verified by a real
Superb Warfare firearm GameTest; full dedicated-server + visual client runtime campaign was not
completed in this pass.

## Implemented in this mission

- **Diplomatic conflict activation on war declaration**: `FactionWarfareService.declareWar` now
  creates or activates a real `DiplomaticConflict` between the two blocs. Previously war only set a
  numeric relation and `FactionDiplomacy.isHostile` (which requires an ACTIVE conflict) stayed false,
  so hostile NPC target acquisition could never trigger. Ceasefire/peace/war conclusion now close
  the conflict.
- **Battle outcome from real battlefield evidence**: a campaign only transitions to `SECURING`
  after the defending formation has zero living members (authoritative `NpcRecord` casualties) **and**
  at least one hostile damage/kill engagement record exists since the battle started. Defender
  victory fails the campaign; mutual elimination is `INCONCLUSIVE`; no combat evidence leaves the
  encounter non-terminal. Occupation progress is only advanced after a verified attacker victory.
- **Mobilized unit materialization**: formation members with no entity link are spawned through
  `NpcService.spawn` only when their home chunk is already loaded; never force-loads.
- **Movement**: NPCs with an active hostile target keep combat AI movement (formation move orders do
  not override it). Vehicle steering was changed from raw `setDeltaMovement` to bounded native
  Superb Warfare `setTargetSpeed`/`setRudderRot` reflection so native physics/collision remain
  authoritative; unsupported entities are not steered.
- **Real Superb Warfare firearm combat GameTest** (`BattlefieldRuntimeGameTests`): two hostile
  factions with physical armory warehouses (GLOCK + handgun ammo), real residents issued physical
  loadouts, spawned `NpcEntity`s; asserts `fired:native`, participant-scoped
  `FactionEngagementRecord` damage evidence after the test start tick, and actual entity
  damage/death with authoritative `NpcRecord` death when killed. Hostility requires the ACTIVE
  diplomatic conflict now created by war declaration.

## Verified

- JUnit: 945/945 tests, 146 suites, 0 failures/errors/skipped.
- GameTests: 89/89 required tests passed in isolated worktree at commit `8f066f7`
  (`g31-battlefield-gt1`), including the new real SW firearm combat test.
- Dev/release licensing: 0 errors/0 warnings.
- JAR: `newfrontiers-0.1.0.jar`, 3,372,105 bytes, 1,063 entries,
  SHA-256 `E9E1566B3E3DE006B5E88B2336994D93DCE0614E27BAB060BE0CAFD287717B3E`.

## Not verified / limitations

- Dedicated-server multi-scenario runtime campaign (BR-01..BR-20) was not completed.
- Visual client screenshots of live autonomous combat/mortar/vehicle participation were not collected.
- Vehicle autonomous pathing remains limited by Superb Warfare: driverless vehicles do not move
  because native engine power requires a passenger (`VehicleEngineUtils` zeroes power without a
  first passenger). The bounded native steering reflection therefore does not provide autonomous
  vehicle movement; BR-08 remains NOT RUN.
- Integrated multiplayer validation and 1000-NPC scale/soak remain deferred and NOT RUN.
- Generation 3.0 and Generation 3.1 remain PARTIALLY COMPLETE.

## BR scenario status

| ID | Scenario | Status |
|---|---|---|
| BR-01 | Autonomous war declaration | PARTIAL (conflict activation fixed; no full runtime campaign run) |
| BR-02 | Resident mobilization | PARTIAL (GameTest entity materialization/spawn verified; full runtime not run) |
| BR-03 | Infantry movement | NOT RUN (real path navigation code unchanged) |
| BR-04 | Enemy acquisition | PASS in GameTest (hostile conflict + target selection) |
| BR-05 | Infantry combat | PASS in GameTest (real SW firearm damage/death) |
| BR-06 | Ammunition | PARTIAL (native SW firing consumed magazine in GameTest; persistent accounting not separately asserted) |
| BR-07 | Casualties | PASS in GameTest (NpcRecord death + engagement record) |
| BR-08 | Vehicle engagement | NOT RUN |
| BR-09 | Mortar engagement | NOT RUN in this mission (prior artillery mission verified native mortar shell creation) |
| BR-10 | Attacker victory | NOT RUN (implemented, unit/GameTest not dedicated runtime) |
| BR-11 | Defender victory | NOT RUN |
| BR-12 | Inconclusive encounter | NOT RUN |
| BR-13 | Occupation | NOT RUN |
| BR-14 | Settlement capture | NOT RUN (existing capture APIs unchanged) |
| BR-15 | Restart recovery | NOT RUN |
| BR-16 | Unloaded chunks | NOT RUN (chunk guards preserved) |
| BR-17 | Failed navigation | NOT RUN |
| BR-18 | Failed capture | NOT RUN |
| BR-19 | Peace and ceasefire | NOT RUN (conflict close implemented) |
| BR-20 | Empty battlefield | PARTIAL (code keeps encounter non-terminal without evidence; dedicated runtime not run) |
