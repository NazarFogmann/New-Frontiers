# Generation 3.1 — Battlefield Runtime Campaign & Visual Verification

Status: **PARTIALLY COMPLETE** — dedicated-server runtime campaign executed with real client
screenshots; core autonomous warfare (war → mobilization → real melee combat → casualty/battle
outcome → occupation → settlement capture → restart persistence → mortar native firing) was
verified. Remaining gaps are listed below (notably dedicated SW firearm infantry combat, vehicle
movement BLOCKED by SW driver requirement, failed navigation/capture, peace/ceasefire runtime,
empty-battlefield runtime).

## Runtime defect fixed in this mission

- **Scheduler starvation (P1)**: `FactionWarfareService.battleTick()` rescheduled *both* the battle
  and director tasks in its `finally` block. Because the battle task runs every 20 ticks and
  `scheduleUnique` replaced the pending director task with a fresh 200-tick delay, the director pass
  never executed (`lastTickUs=0.0`, wars stayed ACTIVE after campaigns failed, conflicts never
  closed). Fixed in commit `546bfcd`: each task reschedules only itself. Regression test:
  `BattlefieldSchedulerRegressionTest` (946th JUnit test).

## Dedicated runtime campaign summary

Environment: isolated worktrees `g31-ded-server`/`g31-ded-client`; flat world seed 12345; dedicated
`runServer` (RCON 25575) + real `runClientJoin` client (`Dev` → 127.0.0.1:25565), Superb Warfare
0.8.9.2. No force-loading; protected production worlds untouched.

| BR | Result | Evidence |
|---|---|---|
| BR-01 Autonomous war | PARTIAL | Admin war created war/campaign/formations and ACTIVE `DiplomaticConflict`; director starvation fixed and rerun. Autonomous director declaration not separately shown. |
| BR-02 Mobilization | PASS | Residents mobilized into formations (4/3 members), no population duplication; workforce exclusion covered by code/JUnit. |
| BR-03 Infantry movement | PARTIAL | Formations materialized and advanced to objective (MARCHING→ENGAGING); formal obstacle/failed-nav tests not run. |
| BR-04 Enemy acquisition | PASS | Hostile NPCs attacked only opposite-bloc NPCs; engagement records show both directions; screenshots 01–03, 05–06. |
| BR-05 Infantry combat | PARTIAL | Dedicated server: real melee/NPC damage and KILL records, actual entity deaths, NpcRecord DEAD. Real SW firearm on dedicated server not demonstrated; GameTest covers SW firearm firing/damage. |
| BR-06 Ammunition | PARTIAL | Native mortar ammo 1→0 after firing; HQ replenishment moved native `mortar_shell` into mortar; SW firearm magazine/reload covered by GameTest. |
| BR-07 Casualties | PASS | NpcRecord DEAD + formation casualty reconciliation; deaths persisted across restart without resurrection. |
| BR-08 Vehicle engagement | BLOCKED | Driverless SW vehicles do not move (native engine requires passenger); no fake movement/teleport; no independent crew NPCs. |
| BR-09 Mortar engagement | PARTIAL | Real `superbwarfare:mortar`, virtual GUNNER crew, HQ sandbags/stock/replenish, native firing accepted, ammo consumed; shell impact/damage not captured in runtime window (GameTest verifies shell spawn). Screenshots 10–12. |
| BR-10 Attacker victory | PASS | Theta battle: defender formation eliminated with 17 combat events → RESOLVED ATTACKER_VICTORY. |
| BR-11 Defender victory | PASS | Delta battle: attacker formation eliminated with 18 events → campaign FAILED, no occupation. |
| BR-12 Inconclusive | PASS | Alpha/Beta battle: both formations eliminated → FAILED "inconclusive battle". |
| BR-13 Occupation | PASS | Theta SECURING progressed 0→440→1180→1200; started only after verified victory. |
| BR-14 Settlement capture | PASS | Theta owner eastern_pact→new_world_union; settlement/population/StockLedger/lifecycle preserved; no liquidation/destruction; captured=1. |
| BR-15 Restart recovery | PARTIAL | Server restarts preserved Theta ownership/population, engagements, vehicle virtual crew/ammo, HQ; director ran after fix. Mid-occupation/mid-battle restart not exercised. |
| BR-16 Unloaded chunks | PARTIAL | Campaign entered WAITING_FOR_LOADED_AREA with no force-load; vehicle marked UNLOADED/paused. Resume-after-load not exercised. |
| BR-17 Failed navigation | NOT RUN | |
| BR-18 Failed capture | NOT RUN | |
| BR-19 Peace/ceasefire | PARTIAL | Campaign cancel verified (CANCELLED + DISBANDED); conflict close exercised via war conclusion; explicit ceasefire/peace runtime not run. |
| BR-20 Empty battlefield | NOT RUN | |

## Visual verification

Desktop automation: `win-gui.ps1` (Win32 foreground-verified GLFW30 window capture + input).
Client `runClientJoin` connected to mission-owned server; 13 original screenshots captured under
`build/runtime-evidence/generation_3_1/screenshots/` with manifest in
`build/runtime-evidence/generation_3_1/manifests/screenshot_manifest.txt`. Client/server logs and
scenario outputs are under `build/runtime-evidence/generation_3_1/` (gitignored).

## Automated verification (final HEAD `d764af7`)

- JUnit: **946/946**, 147 suites, 0 failures/errors/skipped.
- GameTests: **89/89** required tests in fresh isolated worktree (`g31-bf-ded-gt`), 3.431 s.
- Build: success; dev/release licensing 0 errors/0 warnings.
- JAR: `newfrontiers-0.1.0.jar`, 3,372,184 bytes, 1,063 entries,
  SHA-256 `350464EA9195D312CC22C36DA970F50D087DC27CCDD515D625424773555963C0`.

## Known limitations

- Driverless Superb Warfare vehicles cannot move without a native passenger; autonomous vehicle
  engagement remains BLOCKED (minimum future requirement: supported native driverless/AI control
  without independent crew NPCs).
- Dedicated-server SW firearm infantry combat requires a configured physical faction warehouse;
  runtime dedicated test used unarmed melee. SW firearm combat is currently proven by GameTest only.
- Mid-battle/mid-occupation restart, failed navigation/capture, empty battlefield, and explicit
  ceasefire/peace runtime scenarios remain untested.
- Integrated multiplayer validation and 1000-NPC scale/soak remain deferred and NOT RUN.
- Generation 3.0 and Generation 3.1 remain PARTIALLY COMPLETE.
