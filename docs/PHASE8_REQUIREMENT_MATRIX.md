# Phase 8 — Requirement Matrix (final audit)

Audited at HEAD `cb7c6a7` plus this increment (partial-19).
Statuses: **PASS**, **PARTIAL**, **NOT IMPLEMENTED**, **NOT VERIFIED**, **BLOCKED**, **FAIL**.

| # | Requirement | Status | Evidence / note |
|---|---|---|---|
| 1 | Create train and station discovery | **PASS** | adapter reflection; `train discover/list`, `station list` on dedicated servers |
| 2 | Station ↔ waypoint association | **PASS** | association records; `station inspect` shows createStationId/waypoint |
| 3 | Schedule ownership and player-conflict protection | **PASS** | `PLAYER SCHEDULE: … preserved=true` GameTest; `scheduleOwned` flag |
| 4 | Railway route planning | **PASS** | `RailwayRoutePlanner` flat/valley/mountain/detour cases |
| 5 | Terrain sampling and alternative routes | **PASS** | bridge 0/99/100/101, obstruction detour, determinism tests |
| 6 | Straight and curved track construction | **PASS** | curve GameTest; dedicated-server ovals, P-terminal, S-curve |
| 7 | Physical P-shaped terminal | **PASS (physical)** | fresh `phase8_p23_pterm`, train `a5990e3d`: loop serviced once, balloon forward, exit reached, 4/4 then 2/2 delivered; earlier partial-18 restart run also passed |
| 8 | S-curves | **PASS (physical)** | fresh `phase8_p24_scurve`, train `7cbc7aa4`: two opposite arcs, 24-block middle, joints ≥0.980, 6/6 delivered |
| 9 | Junctions and branch lines | **PASS (physical)** | `phase8_p22_network`: chord J1/J2 and spur J3 (`curveConnectionCount=1`); physical branch and spur traversal |
| 10 | Directed graph reachability | **PASS** | live gate accept/reject on P-terminal and network; B→C accepted, D→A/D→B refused |
| 11 | Station approach and departure orientation | **PASS** | marker `true` selects the negative axis end and is required for assembly; all scenarios follow it |
| 12 | Rolling-stock preset catalog | **PASS** | catalog tests; physical 2-carriage trains |
| 13 | Physical locomotive/carriage assembly | **PASS** | catalog GameTest; P/S/network trains assembled and moved |
| 14 | Autonomous construction projects and NPC crews | **PASS** | full plan/fund/crew/start/advance/validate test |
| 15 | Economic funding and resource provenance | **PASS** | construction funding tests plus the new persistent settlement currency and railway operating-cost ledger (see `PHASE8_CURRENCY.md`) |
| 16 | Construction journals and restart recovery | **PASS** | pending-operation recovery, unloaded-chunk stop, restart reconcile |
| 17 | Physical cargo staging and Create package transfer | **PASS** | packages created, loaded, transported, unloaded on P/S/network |
| 18 | Destination cargo verification | **PASS** | destination postboxes: 4, 2, 6 stone; 4, 3 stone; 5 iron ingots; 1 egg |
| 19 | Restart during transit | **PASS** | P-terminal leg-2 restart (partial-18) and network C→A restart while unloaded (this increment), exactly-once |
| 20 | Restart during construction | **PASS** | construction recovery tests |
| 21 | Multi-settlement routes | **PASS (physical)** | A→B 4/4, **B→C 3/3**, C→A 1/1 in `phase8_p22_network`; settlements A/B/C distinct |
| 22 | Branch lines to external production sites | **PASS (physical)** | real site inventory (smelter/chicken farm) loaded by rail and delivered; 5 iron ingots and 1 egg in evidence |
| 23 | Phase 5 trade permission integration | **PASS** | request validation path exercised by delivery flow |
| 24 | Phase 6 logistics integration | **PASS** | request → staging → dispatch → delivery on three scenarios |
| 25 | Phase 7 infrastructure/waypoint integration | **PASS** | waypoints drive stations, ports and requests |
| 26 | Commands and diagnostics | **PASS** | `scenario scurve/network`, `visits`, `gate`, `tariff list/inspect`, `economy balance/transactions` |
| 27 | Persistence migration and recovery | **PASS** | schema 10; additive `railwayStationVisits`, `railwayTariffs`, `currencyBalance`/`currencyTransactions`; missing currency defaults deterministically; malformed records quarantined |
| 28 | Dedicated-server behavior | **PASS** | P-terminal, S-curve and network built, dispatched, restarted and verified with a real client |
| 29 | Client compatibility | **PASS** | every run used a real client join |
| 30 | Bounded execution and performance | **PASS** | bounded scans, no force-loading, no offline progress |
| 31 | Persistent settlement currency | **PASS** | balance + bounded audit journal in `SettlementEconomy`; 10,000-credit deterministic default; 8 currency tests |
| 32 | Railway operating cost and transactions | **PASS** | live-graph distance tariff, atomic reservation, delivered-quantity settlement, release/refund, reconcile; 9 tariff tests + dedicated-server balances |
| 33 | Unloaded-site deferral | **PASS (physical)** | network C→A: unloaded chunks left the manifest `IN_TRANSIT` and tariff `RESERVED`; after restart and reload the delivery completed once; no force-load ticket |

## Currency and transaction safety

| Criterion | Status | Evidence |
|---|---|---|
| Deterministic initial balance | **PASS** | only when the tag is absent; 10,000 credits; unit test |
| Persistence across restart | **PASS** | balances and journals survived the C→A restart; dedicated evidence |
| Atomic reservation | **PASS** | reserved before mail transfer/schedule; release on failure |
| Insufficient funds | **PASS** | unit test; no reservation created |
| Concurrent reservation attempts | **PASS** | second reservation sees reduced available funds and fails |
| Rejected live route consumes no money | **PASS** | gate/distance run before reserve; D→A cargo stayed RESERVED |
| Delivery settlement | **PASS** | three dedicated deliveries debited/credited exactly once |
| Partial delivery | **PASS (unit)** | settles delivered quantity and releases remainder |
| Cancellation/refund | **PASS (unit)** | release without debit; idempotent |
| Duplicate debit/refund prevention | **PASS** | journal reference `tariff:<id>:payer/:payee`; replay test |
| Crash/restart recovery | **PASS** | reservation reconciled after restart; no double debit |
| Overflow/malformed data | **PASS** | exact arithmetic and journal-chain validation; tests |

## Central Phase 8 acceptance criteria

| Criterion | Status |
|---|---|
| Autonomous railway construction | **PASS** |
| Exact P-shaped terminal topology | **PASS (physical)** |
| Station served exactly once per terminal visit | **PASS (recorder + physical)** |
| Train completes the P-turn and exits on the return route | **PASS (physical)** |
| No reverse movement in normal operation | **PASS** for verified routes |
| A→B→A two-terminal route | **PASS (physical)** |
| Direct B→C delivery | **PASS (physical)** |
| Physical cargo delivery across the route | **PASS** |
| S-curves | **PASS (physical)** |
| Junctions / branches | **PASS (physical)** |
| External production-site logistics | **PASS (physical)** |
| Multi-settlement logistics | **PASS (physical, 3 settlements)** |
| Persistent settlement currency and operating costs | **PASS** |
| Correct economic accounting and reservations | **PASS** |
| Construction, funding, recovery persistent and safe | **PASS** |
| Real rolling stock and schedule ownership | **PASS** |
| Live-graph dispatch validation in production | **PASS (accept + reject)** |
| Persistent station visit recorder | **PASS** |
| Unloaded-site deferral and recovery | **PASS (physical)** |
| Station retarget consistency | **OUT OF SCOPE / UNSUPPORTED** — no Phase 8 workflow needs runtime retargeting; construction-time orientation is the supported path |
| No unresolved critical regressions | **PASS** |
| Build, tests, migrations, clean-clone, preservation | **PASS** |

## Remaining limitations

1. Runtime station retargeting remains unsupported; it is not required by any Phase 8 workflow.
2. Partial delivery is unit-tested rather than physically exercised with a short package.
3. Straight/curved/bridge/tunnel physical scenarios are covered by earlier dedicated-server runs and GameTests; this campaign re-ran the P-terminal, S-curve and network (including B→C).
