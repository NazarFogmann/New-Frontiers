# Phase 10 Test Evidence and Requirement Matrix

**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10, Superb Warfare
0.8.9.2 hotfix, Kotlin for Forge 5.13.0. Dedicated world `phase10_p01` (fresh), client player
`Dev` (`380df991-f603-344c-a090-369bad2a924a`) used only to load chunks and own the turret.

**Evidence levels used below:**

- **Implemented:** code exists and compiles.
- **Unit verified:** JUnit test passes in `gradlew test`.
- **GameTest verified:** required NeoForge GameTest passes in `runGameTestServer`.
- **Dedicated verified:** observed on a real dedicated server with the SW jar present.
- **Physical verified:** real game entities/blocks/inventory/projectile outcomes observed.
- **Not verified / limited:** explicitly not claimed.

## 1. Build and automated tests

| Check | Result | Evidence |
|---|---|---|
| Full build (`gradlew build`) | PASS (see final build/clean-clone run) | final `phase10_build_final.log` / clean-clone log |
| Unit tests | **446 tests, 0 failures** | `docs/evidence/phase10_test5.log`; includes 11 `MilitaryDomainTest` tests |
| Required GameTests | **40/40 passed** | `docs/evidence/phase10_gametest4.log` (`All 40 required tests passed :)`, 2.294 s) |
| Military GameTests | 3 required tests passed | `MilitaryGameTests`: `militaryOrganizationSupplyMissionAndAssetLifecycle`, `militaryUnloadedIsNotDeadAndThreatIsObserved`, `militaryDiplomacyAndInsufficientSupplyGates` |

`MilitaryDomainTest` (unit) covers:

1. organization ownership/uniqueness;
2. defense mission reserves existing bread stock and cancel releases it;
3. insufficient supplies block dispatch until stock exists;
4. strike plans require different blocs and an active diplomatic conflict;
5. explicit mission transitions and terminal immutability;
6. unloaded threat is `UNKNOWN_UNLOADED`, not safe;
7. record serialization and malformed record rejection;
8. engagement history bounded to 256;
9. engagements only count for assets observed in the mission;
10. owner-attributed projectile kill requires the configured weapon projectile (and rejects a
    different projectile from the same owner);
11. hostile dying from another cause is recorded as `HOSTILE_DIED_OTHER_CAUSE`, not a combat kill.

## 2. Dedicated-server verification (Superb Warfare present)

Logs: `docs/evidence/phase10_p01_server1.log` ... `server7.log`, `server10_smoke.log`,
and verify transcripts `phase10_p01_verify_*.txt`; IDs in `phase10_p01_ids.txt`.

| Scenario | Result | Evidence |
|---|---|---|
| Startup detects SW and event APIs | **PASS** | `Military service ready: Superb Warfare available=true`; `Subscribed to ... ProjectileHitEvent$HitEntity`; `Subscribed to ... ShootEvent$Post` (`server5.log`, `server7.log`) |
| Create organization for seeded settlement | **PASS** | org `c0d67d10-5c2d-4b4b-97f5-6942e09aafb6` owns `8a04b926-...` bloc `newfrontiers:new_world_union` |
| Deploy real SW turret via reflection | **PASS / physical** | asset `d46da22f-...` entity `89936509-...` type `superbwarfare:hpj_11`, status ACTIVE, health 350/350, energy 5,000,000, owner `380df991-...`; live entity accessible via `/data get entity` (`server5.log`, `server1.log`) |
| Real physical combat: HPJ-11 shoots real hostile | **PASS / physical** | real creeper summoned at `20.5 101 26.5`; turret with `Active:1b` and real `superbwarfare:small_shell_ap` inventory; after 1 s mission `d2ed956f-...` showed `hits=1 kills=1`; creeper absent (`execute if entity` empty); turret inventory 64 -> 60 shells; energy decreased; two `PROJECTILE_HIT` + `KILL` records with actor owner, target creeper, `projectile=superbwarfare:small_cannon_shell`, `asset=d46da22f-...`; mission COMPLETED (`phase10_p01_server5.log`, mission `d2ed956f-...`) |
| Real combat repeated after restart | **PASS / physical** | mission `545741cd-...`: creeper killed, `hits=1 kills=1`, 2 records (`PROJECTILE_HIT`, `KILL`), mission COMPLETED, `phase10_p01_verify_perf.txt` |
| Real supplies reserved/consumed via ledger | **PASS** | mission create reserved bread (`balance=66 reserved=4 available=62` in first run); after dispatch `reserved=0 available=42` (consumed); after mission 6 `bread balance=6 available=6`; no treasury change (`currency: balance=10000 credits`) |
| Insufficient supply gate | **PASS** | quantity 99999 -> mission `6c0dfb53-...` status `WAITING_FOR_SUPPLIES`, `reserved=false consumed=false`, message `insufficient available stock for minecraft:bread: need 99999, available 39`; no reservation (`cmds_p10_verify1` output in session log; restart persisted) |
| Mission timeout without hostiles | **PASS** | mission `dab08de7-...` became COMPLETED after max ticks with message `no hostile entities observed in loaded area before timeout; no combat`; no kills; consumed supply not refunded |
| Cancel semantics | **PASS** | mission `98898586-...` CANCELLED after consumption: `consumed supplies are not refunded`; strike plan `53d7824d-...` CANCELLED: `reserved supplies released`, ledger `reserved=1 -> 0` (`phase10_p01_verify_unload_probe...`, `cmds_p10_diplo4` output persisted in ledger check) |
| Diplomacy: same-bloc strike refused | **PASS** | target FriendlyTown `885c7fbc-...` same bloc -> `diplomatic restrictions prohibit a strike on a settlement of the same bloc` |
| Diplomacy: different bloc with active conflict | **PASS** | conflict `630f8f3b-...` ACTIVE between `european_colonial_league` and `new_world_union`; strike plan `53d7824d-...` READY against RivalTown `1f11aa4b-...` with bread 1 reserved |
| Offensive strike dispatch refused | **PASS** | `offensive strike plans are not executed by this integration; only settlement defense with verified Superb Warfare turret AI is dispatched` |
| Threat assessment states | **PASS** | zombie at loaded settlement center -> `CONFIRMED_HOSTILE_ENTITY hostiles=1`; after kill with active conflict -> `DIPLOMATIC_CONFLICT`; no threat earlier -> `NO_CONFIRMED_THREAT`; FarTown unloaded -> `UNKNOWN_UNLOADED ... not assumed safe` |
| Unloaded asset not dead | **PASS / physical** | associated real armor stand asset `e794b8af-...` at 30000; player far 40 s; reconcile -> `status=UNLOADED ... chunk not loaded; status unresolved (never treated as dead)`; return -> `ACTIVE`; kill entity -> `DEAD ... entity is confirmed absent/removed` (`phase10_p01_verify_unload_probe3/5/6.txt`) |
| Dead asset detection and no respawn | **PASS / physical** | far HPJ-11 asset `4fe7251f-...` killed via `/kill`; reconcile -> `DEAD ... entity is confirmed absent/removed`; no replacement entity spawned; persisted DEAD after restart |
| Restart persistence | **PASS** | server6/server7 restart with 0 players: 1 organization, 4 assets (statuses DEAD/ACTIVE), 7->8 missions persisted including completed mission 6, 6 engagement records persisted, conflict ACTIVE, bread ledger and 10,000 credits currency intact (`phase10_p01_verify_restart2.txt`, `server7.log`) |
| Mission state and engagement history survive reload | **PASS** | same 8 missions and 6 engagement records after second restart; timestamps/counters unchanged |
| No New Frontiers force-loading | **PASS (with SW caveat)** | `forceload query` -> `No force loaded chunks were found in Overworld` throughout; no chunk-loading API in `com.newfrontiers.military`. **Caveat:** live Superb Warfare `VehicleEntity.keepChunkLoaded` adds its own `TicketType.POST_TELEPORT` region ticket, so live SW turret chunks stayed loaded after player teleport and across restart (verified in audit); see limitations. |
| Phase 8/9 regression smoke | **PASS** | settlements schema 10 (4), economy/ledger + currency 10,000, wallet balance command, simulation metrics (military category executed, 0 failed), simulation events 0 pending, caravans list, 5 building definitions, farms list, 3 blocs, conflict list, military view all succeed (`docs/evidence/phase10_p01_verify_smoke.txt`) |

### 2.1 Performance measurements

Measured from `/newfrontiers military status` and `/newfrontiers simulation metrics` on the
dedicated server (single pass = one scheduler task every 20 ticks; `lastTickUs`/`worstTickUs` are
the military pass only):

| State | Sample | Result |
|---|---|---|
| After restart (first ticks, no player, 4 assets persisted) | `server6` | `lastTickUs=213.8`, `worstTickUs=3316.7` (startup/warmup peak) |
| Idle/garrison after client join, 91 passes | `server6` | `lastTickUs=204.6`, `worstTickUs=3316.7`, `failedTicks=0` |
| Idle/garrison warmed, 132 passes | `server6` | `lastTickUs=318.4`, `worstTickUs=3316.7` |
| Active defense mission + real creeper combat, 227 passes | `server6` | `lastTickUs=590.6`, `worstTickUs=3316.7`, `engagements=0` at sample, mission observed 1 |
| After combat completed, 230 passes | `server6` | `lastTickUs=186.9`, `worstTickUs=3316.7`, `engagements=2` |
| Restart again (0 players, 8 missions/6 engagements history loaded) | `server7` | `lastTickUs=293.9`, `worstTickUs=3875.9` |
| Earlier long idle run | `server5` | `ticks=498`, `lastTickUs=160.1`, `worstTickUs=4008.3`, `engagements=2`, `failedTicks=0` |

Scheduler metrics at 226 military passes: `category military: executed=226 failed=0`; total
scheduler `failed=0`, `deferred=0`, `maxExecutedPerTick=5/64`, `lastPassUs=0.4`. Typical military
pass cost was **0.14-0.59 ms**, with observed worst **3.3-4.0 ms** during startup/chunk activity.
Unloaded/replay sessions measured: no-SW server had `ticks=3` (11 us last, 123 us worst) and
category military `executed=3 failed=0` (`phase10_p01_verify_nosw.txt`).

## 3. Dedicated-server verification without Superb Warfare (safe fallback)

Procedure: stopped server, renamed `run/mods/superbwarfare-0.8.9.2-hotfix.jar` to
`.jar.disabled`, started dedicated `runServer` (Create + KFF remain), then restored the jar.

| Check | Result | Evidence |
|---|---|---|
| Server boots without SW | **PASS** | `Done (..)!`; `docs/evidence/phase10_p01_server9_nosw.log` |
| Bridge stays inactive / no crash | **PASS** | `Superb Warfare is absent; combat event bridge stays inactive`; no stack trace from New Frontiers |
| Registry diagnostics graceful | **PASS** | `Required dependency detected: create 6.0.10`; `Required dependency detected: kotlinforforge 5.13.0`; `Optional integration superbwarfare absent - military combat actions degrade gracefully` |
| Military status reports unavailable | **PASS** | `Military service: Superb Warfare=unavailable organizations=1 assets=4 ...` |
| Deploy refused clearly | **PASS** | `Superb Warfare is not available in this runtime` |
| Core systems and persisted state remain usable | **PASS** | settlement list (4, schema 10), economy ledger, mission list (8 persisted), simulation metrics running (`docs/evidence/phase10_p01_verify_nosw.txt`) |

Note: before changing `neoforge.mods.toml` from required to optional, a missing-SW launch was
correctly rejected by NeoForge (`docs/evidence/phase10_p01_server8_nosw.log`); that log documents the
pre-fix metadata and is superseded by `server9_nosw.log`.

## 4. Requirement status matrix

| Requirement | Status | Basis |
|---|---|---|
| SW 0.8.9.2 API audited, no invented APIs/entities | PASS | `docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md` + dedicated |
| Version-sensitive code isolated behind adapter | PASS | `SuperbWarfareAdapter` / `ReflectiveSuperbWarfareAdapter` / `SuperbWarfareEventBridge`; unit/reflection boundary |
| Safe fallback when SW absent | PASS (dedicated server) | `server9_nosw.log` / `verify_nosw.txt` |
| Persistent organizations/assets/missions/engagements | PASS | unit + GameTest + dedicated restart |
| Additive schema, malformed quarantine, bounded history | PASS | `NewFrontiersWorldData`; schema stays 10; unit + persistent load |
| Supply via existing StockLedger, no new economy | PASS | unit + dedicated ledger checks; currency untouched; no new items/prices/markets |
| Diplomacy-restricted missions | PASS | same-bloc refuse + conflict-gated strike plan + offensive dispatch refusal; unit + dedicated |
| Real physical combat, observed outcomes only | PASS | real `hpj_11` + real shells + real creeper; `PROJECTILE_HIT` + `KILL`; hits=1 kills=1; COMPLETED |
| Unloaded entity != dead; dead not respawned | PASS | dedicated armor stand UNLOADED->ACTIVE->DEAD and dead tower DEAD; GameTest + unit |
| No force-loading / no offline progress | PASS for New Frontiers code; SW caveat documented | `forceload query` empty; no chunk API in military code; SW's `VehicleEntity.keepChunkLoaded` behavior disclosed in limitations |
| Bounded scheduler work | PASS | 20-tick pass, category military, measured 0.14-0.6 ms typical, 3.3-4.0 ms worst; 0 failed |
| Commands read-only inspection + permission admin mutation | PASS | command tree permission guard; dedicated exercises both |
| Unit tests + GameTests + dedicated + performance + docs | PASS | 446 unit, 40/40 GameTest, dedicated logs, performance table, docs |
| No Phase 11 work started | PASS | only Phase 10 scope |
| Clean-clone verification + bundle + tag | PASS (final verification recorded in phase report/commit) | clean-clone build/test/gametest, `git fsck`, bundle in `E:\New Frontiers Backups\phase10\`, tag `phase-10-final` |

## 5. Not verified / limited (explicit)

- `laser_tower` and `waveforce_tower` spawn/combat were audited from bytecode/JSON but the live
  combat run exercised `hpj_11` (the first adapter candidate). The adapter accepts only the three
  verified auto-aim types and rejects unverified ones.
- `ShootEvent$Post` was subscribed successfully but is posted by `GunItem`, not vehicle turrets;
  turret `shots=0` in physical combat is expected and documented.
- Superb Warfare itself keeps live vehicle chunks loaded via its own `POST_TELEPORT` ticket;
  New Frontiers does not force-load, but a live SW turret is therefore not naturally unloaded by
  distance. New Frontiers unloaded handling is verified with a non-vehicle associated entity and
  GameTest/unit coverage. See `PHASE_10_LIMITATIONS.md`.
- Behavior when the owner player disconnects mid-mission (SW owner resolution becomes null) was
  not dedicated-tested; code requires online owner for dispatch and documents the SW limitation.
- Missing Kotlin for Forge without SW was not tested (Kotlin for Forge remains required by the
  supported profile); only Superb Warfare absence was tested.
- Client-side HUD/GUI is not implemented (Phase 10 has commands only).
- Offensive strike execution is intentionally not implemented; only validated planning and
  explicit refusal are tested.
