# Generation 3.1 — Battlefield Runtime Campaign & Visual Verification

Status: **PARTIALLY COMPLETE** — dedicated-server runtime campaign executed with real client
screenshots; core autonomous warfare (war → mobilization → real melee combat → casualty/battle
outcome → occupation → settlement capture → restart persistence → mortar native firing) was
verified. Remaining gaps are listed below (notably dedicated SW firearm infantry combat, vehicle
movement BLOCKED by SW driver requirement, failed navigation/capture, peace/ceasefire runtime,
empty-battlefield runtime).

> **Historical scope note:** The sections above describe the *previous* runtime campaign and are
> superseded by "Functional Closure Pass (2026-12-19)" at the end of this document. In particular,
> dedicated-server SW firearm combat, mid-battle/mid-occupation restart, failed capture atomicity,
> ceasefire/peace runtime and capture population consistency have since been exercised and are
> recorded in that final section.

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

## Evidence caveats (independently reviewed)

- **Dedicated runtime infantry combat was vanilla melee/vanilla-arrow, not SW firearms.** Persisted
  records show `NPC_ATTACK` (amount 4.0, `weapon=newfrontiers:npc`, `damageType=mob`) and `KILL`
  events plus 7 unattributed `minecraft:arrow` deaths. No SW firearm projectile/damage occurred on
  the dedicated server; SW firearm combat is proven only by the GameTest suite. The BR-12 Alpha/Beta
  inconclusive battle included 7 arrow `DEATH` records and 1 melee `KILL`; one pre-war arrow death
  (AlphaSoldier1 at tick 2249, 3 s before war declaration) is unexplained.
- **Attributed evidence gate**: `battleEvidence` now counts only cross-faction attributed combat
  (`isAttributedCrossFactionCombat`); unattributed/environment deaths no longer satisfy victory.
  (Fixed after this campaign run; runtime outcome strings above were produced before this tightening,
  though attacker/defender victory battles had attributed melee `NPC_ATTACK`/`KILL` evidence.)
- **Capture preservation caveats**: Theta's surviving population 1 is an eastern_pact/Chinese
  resident (`ThetaGuard3`, the 4th defender not selected by the formation limit 3). After capture
  the settlement identity diagnostic reports contradictory culture (Chinese culture under
  new_world_union) — preservation of population was therefore conditional on that unselected
  defender surviving. Combat population extinction destroyed/liquidated Alpha, Beta and Epsilon
  (3 destruction transactions/liquidation records, 2 estates); Theta itself was not destroyed or
  liquidated. Capture preservation of StockLedger/buildings/lifecycle at Theta is confirmed.
- **Raw RCON transcript coverage**: only `scenarios/br14_pre_capture.txt` and `br14_post_capture.txt`
  are saved raw outputs; other outcome strings are recorded in `scenarios/br_results.txt` and
  corroborated by saved world NBT and server logs (`server/g31_ded_server_run*.log`). Not all
  intermediate command outputs were captured verbatim.
- `duplicate`/instrumentation note: `AMMO_CONSUMED` engagement records now use world game time and a
  generic `superbwarfare:ammunition` label instead of a hardcoded `small_shell_ap`; the earlier
  runtime record predates this correction.

## Automated verification (code/test HEAD `d764af7`; docs HEAD `af33b3a` + post-QA fixes)

- JUnit: **947/947**, 147 suites, 0 failures/errors/skipped.
- GameTests: **89/89** required tests in fresh isolated worktree (`g31-bf-ded-gt`), 3.431 s.
- Build: success; dev/release licensing 0 errors/0 warnings.
- JAR: `newfrontiers-0.1.0.jar`, 3,372,271 bytes, 1,063 entries,
  SHA-256 `466FB54345CF3735F5A81800676D783778A8D95E56EF880FF69BA5A198FB95E7`.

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

## Functional Closure Pass (2026-12-19) — PARTIALLY COMPLETE

Dedicated-server and real-client campaign on isolated worktrees `g31-fc-server`/`g31-fc-client`
(fresh flat seed 24680, client `Dev`). Evidence under `build/runtime-evidence/generation_3_1_closure/`.

### Confirmed defects fixed

- **Capture population political reconciliation & atomicity (`a3beb52`)**: `SettlementService.capture`
  validates capturing faction/lifecycle before mutation, updates settlement ownership plus resident
  `factionId` atomically with rollback, preserves resident culture and temporary escorts, and records
  the receipt once. `NpcService.createRecord` now allows creating residents in a captured
  mixed-culture settlement with a known owner. `IdentityValidator` reports known mixed-culture
  ownership as explicit INFO, keeps NPC/owner mismatch as ERROR, and skips temporary escorts.
- **Bounded navigation recovery (`a3beb52`, tightened after QA)**: marching campaigns use a
  6000-tick no-progress deadline; after 3 no-progress attempts the campaign fails safely
  (`STRATEGIC_DEFEAT`, formations disbanded) instead of retrying forever. Unloaded targets remain
  WAITING_FOR_LOADED_AREA without force-loading; recovery after terrain changes is by a new
  campaign.
- **Target settlement destroyed during occupation (`6d03846`)**: campaigns fail safely instead of
  continuing SECURING or stalling capture.
- **Diagnostic physical armory warehouse (`a3beb52`)**: `/newfrontiers armory warehouse <settlement>
  <x> <y> <z>` registers an existing physical container for military armory equipment tests;
  settlement economic `StockLedger` remains virtual.

### Verified runtime outcomes

- Dedicated SW firearm combat: union M4 and eastern AK-47 produced real `superbwarfare:projectile`
  projectiles, `gunfire`/`gunfire_headshot` damage, kills, authoritative NpcRecord deaths; engagements
  persisted across restarts. (FC-01/03 PASS; FC-02 PARTIAL: magazine 4→0 and out_of_ammo were observed
  live in the terminal output but not saved as a raw transcript file; only Founder M4 loaded=10
  persisted evidence was saved.)
- Mid-battle restart: campaign/battle/formations/83 engagements persisted across graceful stop and
  restart, resumed with no duplicates. (FC-15/17 PASS.)
- Mid-occupation restart: GunH SECURING 260/1200 persisted and resumed; captured once; StockLedger
  iron 5 and development projects preserved; unloaded surviving resident retained Chinese culture
  with faction reassigned to union. (FC-16/19/20 PASS.)
- Failed capture atomicity: invalid/same-owner captures rejected with no state/ledger change; valid
  retry succeeded once; repeat rejected. (FC-06/07 PASS.)
- Ceasefire/peace: active-battle ceasefire cancelled campaign, disbanded formations, closed conflict
  (CEASEFIRE), idempotent repeat; peace ended war PEACE_TREATY; no further engagements.
  (FC-09/11 PASS; FC-08 PARTIAL.)
- Settlement extinction: all-resident zero-population settlements were legitimately destroyed and
  liquidated by established lifecycle; campaign target-destroyed now fails safely. (FC-18 documented.)
- Vehicle driverless movement remains externally BLOCKED: SW 0.8.9.2 forces power 0 without first
  passenger; no driverless controller; independent crew NPCs forbidden. (FC-21 BLOCKED.)

### Remaining gaps

- FC-04/FC-05 obstacle and unreachable-navigation runtime fixtures not executed. Bounded navigation
  is implemented in source but has no dedicated JUnit/GameTest coverage.
- Capture rollback branch after partial mutation is implemented but not fault-injected in tests;
  JUnit covers pre-mutation rejection (invalid/same owner).
- FC-08 direct peace during active war not separately executed (peace after ceasefire verified).
- FC-10 peace during occupation NOT RUN.
- FC-12/13/14 empty battlefield, unattributed death, stale/cross-campaign evidence verified by JUnit
  attribution/scoping tests only; no dedicated runtime fixture this pass.
- FC-21 BLOCKED external SW limitation.
- Integrated multiplayer validation and 1000-NPC scale/soak NOT RUN.

### Final verification (code HEAD `6d03846`)

- JUnit: 949/949 (148 suites), 0 failures/errors/skipped.
- GameTests: 89/89 required in fresh worktree at `6d03846`.
- Build success; dev/release licensing 0 errors/0 warnings.
- JAR: `newfrontiers-0.1.0.jar`, 3,375,870 bytes, 1,063 entries,
  SHA-256 `BF4E136EB15DD8F96A95252DC094F287B2A31DDBE2EFA07A1DA14EAA0F4697E2`.
