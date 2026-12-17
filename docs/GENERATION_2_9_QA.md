# Generation 2.9 — QA, Verification and Closure Record (Phase 2.9.7)

**Status:** Generation 2.9 Industrial & Agricultural Production Economy is **COMPLETE** for its
implemented acceptance scope. All original P2/P3 QA items and the Generation 2.9.7 Phase-2.9.7
additional findings are closed by implementation and automated/runtime evidence below. Remaining
items are explicitly labeled environment-limited or NOT VERIFIED (no unsafe production-world
access, optional Xaero mod absent). No P0/P1 defect remains open.

## 1. Final automated and isolated runtime evidence

- **Full JUnit suite:** `.\gradlew.bat test --console=plain --no-configuration-cache` →
  **815/815 tests passed**, **127 suites**, 0 failures/errors/skipped (final integration tree).
  Includes schema 18→20 migration, schema-19 legacy liquid-fuel disable/audit, Lava Lake exact
  ×1.5/remainder tests, beds, receipts/compaction/cursor, repair/damage unit support, catalogue/
  recipe adapters/market/armory authority, map markers, and 1000-NPC/64-site scale workload.
- **Isolated GameTestServer:** `.\gradlew.bat runGameTestServer --console=plain --no-configuration-cache`
  in disposable worktree `g2-9-runtime` → **69/69 required GameTests passed** (`69 GAME TESTS
  COMPLETE`, BUILD SUCCESSFUL). Includes runtime catalogue validation, real Superb Warfare weapon
  state/enchantment valuation and market/armory agreement, Lava Lake ×1.5 vs coal mine production,
  canonical worker beds, material-backed production structure damage/wrong-state repair, and
  production delivery/replay.
- **Catalogue runtime (GameTestServer):** 2,400 entries across `minecraft` 1,333 (1,227 priced,
  106 non-tradeable), `create` 699 (695/4), `superbwarfare` 368 (359/9), 0 unresolved/duplicates/
  invalid prices/unknown categories/missing overrides; 3,133 supported recipes extracted,
  1,520 Create processing/mixing recipes, 100 multi-output recipes, 194 skipped classes total
  (64 listed deterministically + truncation diagnostic), 681 recipe-priced entries. Expanded
  Create graph cycles/divergence fall back to anchors/formula per documented policy. Evidence:
  `docs/evidence/generation_2_9_7/gametest_final_summary.txt` (the earlier soak server log was a
  separate pre-adapter probe with 2,579 considered/679 used/84 multi-output/680 priced; GameTest
  evidence is authoritative for final runtime extraction).
- **Build/licensing:** `.\gradlew.bat build validateReleaseLicensing` → BUILD SUCCESSFUL;
  dev/release licensing errors=0 warnings=0. Final JAR `newfrontiers-0.1.0.jar`, 2,845,817 bytes,
  942 entries, SHA-256 `00B72412376AD0B8C3CAF93E1EEE02479A6DC65769955D0C6C8315BB0C81B7CC`.
- **Independent review:** `impl-qa` read-only review of the integrated Generation 2.9.7 diff was
  run after implementation. It found no P0 and three P1 (same-block property repair, paused-downtime
  retroactive production, snapped-origin orphan project) plus P2 findings (legacy capture
  resurrection, removed-worker bed release, zero-worker recapture physical asset/gating, legacy/
  quarantined worker claims + housing capacity, docs/evidence consistency). All P1/P2 items were
  fixed on subsequent commits with new unit/GameTest coverage (see closure matrix); release-blocking
  P0/P1 count is zero at final verification.
- **Protected worlds:** `run/world`, `run/saves`, `run/world.phase0.bak`, `run/world.phase1.bak`
  were never accessed/modified; all runtime/GameTests ran in disposable worktrees and worlds.

## 2. Lava Lake / coal fuel acceptance evidence

- Active fuel resource is ordinary `minecraft:coal` only. No `newfrontiers:liquid_fuel` commodity,
  fuel-deposit definition/regeneration, `fuel_site_*` asset or fuel-extractor profession exists in
  active gameplay/resources/commands/catalogue/market/armory.
- `newfrontiers:lava_lake` definition: MINING geography, `newfrontiers:miner`, output `minecraft:coal`
  4 per worker/day with exact persisted rational `production_multiplier = 3/2`; jobs/dorm 4/4,
  storage 512; allowed assets `lava_lake_{nwu,european,eastern}`.
- Unit acceptance: one miner coal mine yields 4 coal/day, one miner Lava Lake yields
  `floor((4*3+0)/2)=6` coal/day (exactly 1.5×); synthetic odd-base definition proves persisted
  remainder accumulation (`3 base × 3/2`: day1 4 remainder1, restart, day2 5, total 9/2 days).
- Runtime GameTest: coal mine one miner + Lava Lake one miner delivered 4+6 = 10 coal; runtime
  dedicated server Lava Lake with 4 workers delivered 24 coal/day (`lastTransferRecord units=24
  entries=1`) to the settlement ledger.
- Legacy migration: schema-19 fuel-site/inventory and ledger `newfrontiers:liquid_fuel` payloads
  are preserved in `ProductionSiteRecord.Status.LEGACY_DISABLED` and bounded `legacyFuelRecords`
  audit entries; active ledger balance is removed from circulation with no conversion to coal and
  no silent deletion; retried migration is deterministic/idempotent (`FuelCorrectionMigrationTest`).
- Three original contained Lava Lake assets (`lava_lake_nwu/european/eastern`) replace the three
  fuel-site assets; each has real beds/workspaces/chests, no fluid blocks, distinct cultural
  material/structural signatures, licensing attribution rows, and material accounting tests.

## 3. Verification by acceptance area

| Area | Result | Evidence |
|---|---|---|
| Lava Lake design/removal of liquid fuel | PASS | unit + GameTest + dedicated server 24 coal/4 workers; resources grep only legacy-preservation references |
| Exact fixed-point/remainder multiplier | PASS | `lavaLakeProducesExactlyOnePointFiveTimesRegularCoalMine`, `fractionalMultiplierRemainderAccumulatesAcrossDaysAndSurvivesRestart` |
| Legacy fuel migration | PASS (fixture) | `FuelCorrectionMigrationTest`, `ProductionPersistenceTest` schema 18→20 |
| Production worker beds | PASS | `ProductionSiteServiceTest` canonical unique/persisted/death/resident-conflict/capture; runtime Lava Lake workerBeds=4 validated against real built bed blocks; `DailyLifeService` preserves site beds |
| Catalogue authoritative pricing | PASS (unit + runtime) | `CataloguePricingIntegrationTest`, `Generation29CatalogueGameTests`, `MarketPricing`/`MarketService`/`ArmoryService`/`ArmoryCommands` |
| Real runtime recipes/multi-output | PASS | reflective Create adapter; GameTest runtime 1520 Create recipes/100 multi-output; bounded diagnostics |
| SW runtime valuation | PASS (runtime) | live registered SW weapon damage/loaded-ammo/real enchantment/malicious components/non-gun/overflow GameTest assertions |
| Damage detection/repair | PASS (runtime) | `productionStructureDamageRepairUsesRealMaterials` (missing block, insufficient materials refusal, real item consumption, wrong-state replacement, ACTIVE resume) + dedicated server live damage/diagnose/repair |
| Map integration | PASS | `ProductionMapMarkerTest`; two connected clients (`Dev`, `TesterTwo`) received revisions 18/22/24/25/26: production markers=1 at snapshot/delta and markers=0 after deletion; restart restored revision25 snapshot |
| Player-directed/organic creation | PASS for implemented scope | `requestConstruction`/`construct` routes through `createSite`→real `ConstructionProject`/warehouse materials; dedicated server command created and fully constructed Lava Lake from real chest materials; `organicProductionNeed` unit tests deterministic deficits/one-per-type; live organic proposal remains bounded/validated by geography/materials |
| Receipts compaction/cursor | PASS | `historicalReceiptsCompactAndCompactedDaysCannotReplay`; `schedulerCursorPersistsAcrossRestartsAndCoversEverySiteFairly`; runtime compactionThrough=1 |
| Multi-client/restart | PASS (Xaero NOT VERIFIED) | live dedicated server + 2 clients; client logs show same map revisions; server restart preserved site workers/beds/coal/map revision; optional Xaero absent (`minimap=absent(ABSENT)`, `worldmap=absent(ABSENT)`) and no-Xaero path preserved |
| Scale workload | PASS (automated) + PASS (dedicated soak) | JUnit `ProductionScalePerformanceTest`: 1000 NPCs/64 sites covering all 9 production definitions; observed scale run p50=5.194ms, p95=48.001ms, p99=125.066ms, heap delta 31,344,864 bytes (timing varies per run; p95<2s assertion passed in final run), conservation/restart/replay/compaction; dedicated server `g2_9_7_scale` loaded 1000 NPCs/64 sites/235 workers and ran ≥30 min real time with tick query and metrics recorded |
| Migration fixtures | PASS (fixture); actual production-world copy NOT VERIFIED | representative schema-18/19 fixtures tested; protected production saves were not copied/accessed |

## 4. Dedicated-server soak evidence

- Soak #1 (`g2_9_7_soak`, started 2026-12-17 23:50:00, observed through 2026-12-18 00:25:31 =
  35m31s): 1,000+ NPC identities, real warehouse, real built Lava Lake (4 workers, 4 canonical
  beds, 24 coal delivered, production pass ~0.57–0.89 ms), two connected clients, territory
  reassignment pending/recapture, damage + material-backed repair via `production repair`,
  server restart preserving site/workers/beds/inventory/coal/map revision, clients reconnect
  restoring revision 25, settlement/site deletion sending revision 26 markers=0 to both clients.
  Tick query at 00:22:47: average 2.1 ms/tick, P50 2.1 ms, P95 2.8 ms, P99 3.2 ms (target 50 ms).
  Evidence: `docs/evidence/generation_2_9_7/soak_*.txt/log`, `multiclient_client*.log`.
- Soak #2 (`g2_9_7_scale`, started 2026-12-18 00:36:21, observed through 01:06:56 = 30m35s):
  1,000 NPCs, 64 ACTIVE sites covering all 9 production definitions, 235 production workers with
  235 canonical bed reservations across all families; dedicated server ran ≥30 minutes real-time
  (one full Minecraft day) with 181 bounded passes / 5,792 site operations, cursor=32, tick query
  average 0.2 ms/P50 0.1/P95 0.2/P99 0.3 ms, 65 map markers, revision 322, 0 scheduler failures.
  Evidence: `docs/evidence/generation_2_9_7/scale_soak_final.txt` and `scale_soak_server.log.txt`.

## 5. Closure matrix (historical findings + Phase 2.9.7 findings)

| Finding | Implementation | Automated test | Runtime evidence | Final status |
|---|---|---|---|---|
| Original P2: worker dormitory bed ownership missing | Canonical `BedReservationRecord` per worker; real loaded bed head/foot/facing/occupancy validation; conflicts, capacity, death/removal/capture transfer/release; unloaded chunks defer without force-load | `ProductionSiteServiceTest` bed tests; `Generation29ProductionGameTests` real beds | Dedicated server Lava Lake workerBeds=4 after restart; scale fixture 235 reservations | CLOSED |
| Original P2: liquid-fuel commodity/design wrong | Removed active liquid fuel/fuel site/deposit/regen; added Lava Lake coal ×1.5 exact accumulator; legacy disabled/audited no conversion | `ProductionRegistryTest`, `FuelCorrectionMigrationTest`, Lava tests | GameTest 4+6=10 coal; dedicated server 24 coal/4 workers | CLOSED |
| Original P2: liquid fuel unpriced/no catalogue entry | Removed commodity from active economy; no catalog/market/armory path accepts it | migration + catalogue/market tests | dedicated server stock/ledger checked | CLOSED (removed) |
| Original P2: dual pricing authorities | `ItemCatalogueService` authoritative via `CataloguePricing`; market pricing/offers/purchases/procurement and armory prices/diagnostics routed; non-tradeable/unknown fail safe | `CataloguePricingIntegrationTest`, runtime catalogue GameTest | live server market/armory runtime GameTest passed | CLOSED |
| Original P2/P3: physical structure/damage/repair missing | `createSite` real project + INACTIVE gating; loaded-only structure validation; `DAMAGED` preserved inventory; `diagnose`/`repair` uses material reservations + `ProjectExecutor` only for required blocks | `productionStructureDamageRepairUsesRealMaterials` | dedicated server live damage→diagnose→material-backed repair→ACTIVE | CLOSED |
| Original P2: receipts unbounded / transient cursor | Watermark `receiptsCompactedThroughDay`; compact old process/transfer receipts after commit; persisted `productionSchedulerCursor`; replay blocked by monotonic last days | `historicalReceiptsCompactAndCompactedDaysCannotReplay`, `schedulerCursorPersists...` | dedicated server compactedThrough=1, cursor persisted across restart; scale test receipt bound | CLOSED |
| Original P2: fuel regeneration balance | Removed deposit/regeneration subsystem entirely; Lava Lake coal multiplier instead | registry/removal tests | grep active gameplay no fuel path; runtime Lava Lake only coal | CLOSED (superseded) |
| Original P2: map integration absent | `MapSnapshotBuilder` includes valid production markers (`PRODUCTION`, type/status/faction/label/tooltip) excluding quarantine/legacy; deletion/capture/damage/update bump revision; Xaero adapter consumes same markers | `ProductionMapMarkerTest` | two clients receive revisions 18→22→24→25→26, markers 2→0; restart restore | CLOSED |
| Original P2: player/organic creation missing | `construct` player/owner request through `createSite` real construction; deterministic `organicProductionNeed` + bounded `organicExpansionStep` respects warehouse/workforce/culture/stage/geography/materials | organic need unit test; dedicated server command | live dedicated server built Lava Lake through warehouse material reservations/construction | CLOSED |
| Original P2/P3: recipe runtime only synthetic/multi-output unsupported | Reflective Create 6.0.10 `getRollableResults`/`getResults` + ingredients adapter; bounded skipped diagnostics; stock multiple outputs | `RecipeAdapterTest`, runtime GameTest coverage | GameTest 1520 Create/100 multi-output supported; 681 recipe-priced | CLOSED |
| Original P3: SW gun/enchantment runtime unverified | Runtime GameTest actual SW weapon/loadammo/damage/real enchantment/malicious/non-gun/overflow + market/armory agreement | `Generation29CatalogueGameTests` | passed in GameTestServer 69/69 | CLOSED |
| Original P3: skipped recipe log spam/config float/rationale | bounded skipped list + truncation; integral BigDecimal parsing; required rationale | `CatalogueBuilderTest` | runtime skippedListed=64 vs total194 | CLOSED |
| Prior QA P1: creative vanilla vault/trial_spawner tradeable | Explicit non-tradeable overrides + runtime counts 106 | catalogue runtime GameTest | runtime 0 unresolved/nonTradeable reasons valid | CLOSED |
| Prior QA P2: pending pending-capture population drift | Derive fromSettlement from workers/all old settlements, sync via shared helper; transfer physical project/building; beds transferred | `ProductionSiteServiceTest` capture/pending tests | dedicated server reassignment pending→recapture preserved workers/beds | CLOSED |
| Prior QA P2: same-day pending transfer semantics | Kept daily once-per-day semantics; captured/pending stock preserved until next day | capture/delivery tests | dedicated server ownership transfer during day 1 preserved coal/state | CLOSED |
| Prior QA P2: blank-territory capture churn/no-op | Blank territory explicitly sets PENDING_REASSIGNMENT and pauses without nearest-city guessing | placement/service tests | runtime pending state observed on faction transfer | CLOSED |
| Prior QA P2: workforce creation ignored construction workers/housing | Construction-worker exclusion; housing capacity includes site dorm capacity; sync population; creation bounded by housing/pop | production service workforce tests; scale 1000 NPC/64 sites | dedicated 1000 NPC scale/bed reservations | CLOSED |
| Prior QA P2: fuel deposit effect/non-depletion | removed | — | — | CLOSED (removed) |
| Prior QA P3: capture rollback partial | failure path restores moved NPCs; site/transfer operations validated before commit; remaining low-probability crash window documented | capture tests | no runtime failure observed | CLOSED as practical/low-risk; residual atomicity note below |
| Prior QA P3: no repair command / unreachable DAMAGED | `diagnose`/`repair` commands; DAMAGED assigned by loaded validation and cleared only after validated repair | GameTest + dedicated server | live damage/repair observed | CLOSED |
| Prior QA P3: stale docs | all canonical docs updated; fuel claims removed/replaced with Lava Lake; closure matrix here | doc review | final report | CLOSED |
| Prior QA P3: performance/all-site scans | scheduler cursor persisted, bounded passes, per-pass metrics; scale p50/p95/p99; all-site roster scans retained bounded by site cap/workforce | `ProductionScalePerformanceTest` | dedicated server tick 2.1ms avg / P99 3.2ms with 1000 NPCs; scale workload 64 sites p95 48ms | CLOSED within documented bounds |
| Phase 2.9.7 new: old fuel-site assets/resources | replaced with 3 Lava Lake JSONs; attribution/licensing updated; fuel definition deleted | BuildingAssets/registry tests; licensing | GameTest runtime loads 56 buildings | CLOSED |
| Phase 2.9.7 new: schema-19->20 additive persistence | `migrateV19ToV20` + schema20 fields/stores; validation/quarantine unchanged | persistence/migration tests | dedicated restart schema20 load | CLOSED (fixture); production-world copy NOT VERIFIED |
| Phase 2.9.7 new: Lava Lake visual basin safety/accounting | contained magma/concrete/shroomlight basin; no fluid placement, no buckets; real material construction | asset tests + dedicated construction | live Lava Lake constructed with real warehouse items | CLOSED |
| Phase 2.9.7 new: multi-client map deltas/restart/deletion | authoritative snapshot/delta protocol; client cache revision logging; server restart + reconnect | map tests | 2 real clients receive revisions/removal; restart verified | CLOSED |
| Phase 2.9.7 new: scale/soak | JUnit 1000 NPC/64-site workload + dedicated server 1000 NPC/64-site(9 defs)/235 worker 30+min soak | `ProductionScalePerformanceTest` | see §4; evidence files committed | CLOSED |
| Independent QA P1-1: same-block wrong-property repair skipped/completed no-op | `ConstructionWorld.matchesAuthoredState` + `ServerConstructionWorld` explicit-property comparison; ProjectExecutor repair paths use authored matching for skip/final mismatch and skip completion side effects | GameTest damages bed head wrong facing with same block id, repairs, validates ACTIVE | GameTests 69/69 on a8d46fb | CLOSED |
| Independent QA P1-2: downtime days retroactively produced after INACTIVE/DAMAGED/PENDING | `resumeWithoutCatchUp` advances durable day watermark at activation/mark/resume/capture without output | `inactiveConstructionCompletesWithoutRetroactiveProduction`, `pendingReassignmentPauseDoesNotProduceRetroactiveDaysAfterRecapture`; updated pending test | dedicated recapture and tests | CLOSED |
| Independent QA P1-3: snapped-origin failed createSite left live project/reservation | `createSite` cancels planned project (releasing reservations) before throwing on shifted origin | construction/project tests + source review | no orphan path | CLOSED |
| Independent QA P2-4: legacy site resurrected by capture | `captureIfNeeded` early-returns `LEGACY_DISABLED` | `legacyDisabledSiteIsNeverResurrectedByCapture` | — | CLOSED |
| Independent QA P2-5: removed worker bed not released | `assignedElsewhere` + `releaseBedsForRemovedWorkers` site-head scoped release | `removedDeadWorkerBedReservationIsReleasedWithoutReplacement` | dedicated bed counts | CLOSED |
| Independent QA P2-6: zero-worker recapture physical ownership/status | preserve INACTIVE/DAMAGED, watermark PENDING->ACTIVE, `physicalAssetOwner` fallback by linked project/building, dimension scoping | capture/pending tests + GameTest repair gating | — | CLOSED |
| Independent QA P2-7: legacy/quarantined workers still claimed; unbuilt site housing capacity | `isProductionWorker`/`claimedBy` exclude disabled/quarantined; housing counts only ACTIVE production dorm capacity | workforce/bed tests + scale | — | CLOSED |
| Independent QA P2-8: docs/evidence overstatement/missing scale evidence/inconsistent counts | final counts 815/127, JAR hash, GameTest summary and scale soak evidence committed; docs aligned; catalogue evidence clarified | doc/source check | evidence files present | CLOSED |
| Independent QA P3: market raw non-tradeable guard, migration component variants/per-economy, watermark validation, map revision churn, unused client fields, bed candidate cleanup | implemented | catalogue/market/migration/production tests | full JUnit | CLOSED (minor observations remain documented below) |

## 6. Remaining limitations / NOT VERIFIED items (not P0/P1)

- **Xaero optional rendering:** Xaero Minimap/World Map mods are absent in the available runtime;
  `Map clients` reports `minimap=absent(ABSENT) worldmap=absent(ABSENT)`, no-Xaero path preserved;
  Xaero waypoint rendering not exercised (environment limitation).
- **Protected production-world migration:** original production worlds were never opened/copied;
  migration verified with representative schema-18/19 fixtures (including interrupted/retried
  loads) and isolated dedicated-server schema-20 startup/restart. A real pre-2.9 production-world
  copy migration is NOT VERIFIED by design/safety.
- **Organic creation live placement:** deterministic need selection/unit tests and bounded live
  command/runtime generation exist; a full organic construction event from an empty settlement
  was not observed in the dedicated server run because candidate geography/material validation
  rejected candidates in the tested terrain; this is a workload/terrain observation limit, not an
  open code defect. `ProductionSoakFixtureWriter` is a test-only helper that writes a disposable
  dedicated-server soak fixture only when `NF_WRITE_SOAK_FIXTURE=1`; normal test runs are no-op.
- **Xaero/client visuals and optional dedicated-server UI:** production markers verified through
  protocol/client cache/log evidence (2 clients), not Xaero renderer pixels.
- **Capture rollback:** rollback restores moved NPCs; a process-kill between multi-store writes
  during capture/repair is not crash-injected; normal retry/restart idempotency tested.
- **Legacy deposit fields:** `depositRemaining`/`depositCapacity` remain persisted only on
  disabled legacy records for payload preservation; no active code produces/regenerates/consumes
  them.
- **Unsupported recipe classes:** sequenced assembly, SW vehicle/research/blueprint recipes and
  fluid recipes use curated overrides/bounded fallback; listed deterministically.
