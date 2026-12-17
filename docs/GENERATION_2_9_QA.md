# Generation 2.9 — QA, Verification and Known Limitations

**Status:** Phase 2.9.7 verification/QA record. Generation 2.9 is **PARTIALLY COMPLETE**: Phases
2.9.0–2.9.6 core/catalogue/assets are implemented and pass automated checks, but independent
review identified residual non-release-blocking P2/P3 items and a few partially integrated
acceptance areas documented below. No P0 duplication/currency-mint/corruption defect was found.

## Automated verification (HEAD 4b2f9fa)

- `.\gradlew.bat test --console=plain`: **788/788 JUnit tests passed**, 120 suites,
  0 failures/errors/skipped. Includes schema 18→19 migration/quarantine/caps, catalogue
  classification/override/recipe-cycle/component tests, production definitions/rules,
  copper exact remainder, deterministic gems, fuel deposit, storage cap, delivery conservation,
  idempotent replay/restart, capture/reassignment, workforce bounds/replacement/no duplicate
  assignment, placement/geography/overlap, and fair scheduling.
- Isolated disposable GameTestServer (`runGameTestServer` in fresh worktree
  `g2-9-runtime` with copied dependency mods only): **66/66 GameTests passed**
  (`All 66 required tests passed`), including `Generation29CatalogueGameTests` and
  `Generation29ProductionGameTests`. Runtime catalogue counts:
  - `minecraft`: 1,333 total / 1,227 priced / 106 non-tradeable / 0 unresolved
  - `create`: 699 / 695 / 4 / 0
  - `superbwarfare`: 368 / 359 / 9 / 0
  - 2,400 entries validated; 784 recipe-priced; unsupported mod recipe classes skipped/logged.
- `.\gradlew.bat build validateReleaseLicensing`: BUILD SUCCESSFUL; dev/release licensing
  `errors=0 warnings=0`; final JAR 2,788,659 bytes / 936 entries / SHA-256
  `C4654A789CA1125F6CBA62DFA5ABADA7E4EFD424242B6579521D6F76EA1C56BC`.
- Production world directories (`run/world`, `run/saves`, `run/world.phase0.bak`,
  `run/world.phase1.bak`) untouched; all runtime tests used disposable worktrees.

## Independent QA findings and resolution

Initial independent QA (`impl-qa`) reviewed `f3e40b2..c45421e` and found no P0, several P1 and P2/P3
findings. Subsequent fixes on HEAD `4b2f9fa`:

- **Fixed:** creative-only vanilla `minecraft:vault`/`trial_spawner` misclassified tradeable
  → explicit non-tradeable overrides; runtime count updated to 106 non-tradeable.
- **Fixed:** placement footprint used center while construction origins are minimum corners →
  origin-based rotated footprint; creation rejects shifted construction origin.
- **Fixed:** pending-capture population drift and missing prior settlement audit → captures derive
  old settlement from worker residency, sync all old/new populations, preserve `fromSettlement`.
- **Fixed:** capture did not transfer physical construction project/building ownership → linked
  project/building records are reassigned; production/workforce wait while linked project is active.
- **Fixed:** same-day pending inventory behavior kept daily transfer semantics (stays pending until
  next day); capture preserves stockpile; test expectation updated to real prior owner.
- **Fixed:** worker recruitment could steal construction/infrastructure workers → `WorkerAssignment`
  NPCs excluded from production recruitment.
- **Fixed:** catalogue not initialized/cleared on server lifecycle → wired in `ServerLifecycle`.
- **Remaining P2/P3 / limitations:**
  - Worker dormitory bed ownership: production buildings include real beds/dormitory capacity and
    site workers are bounded by site dorm capacity/jobs, assigned site home/workplace and excluded
    from city worksite/bed occupancy; dedicated per-worker bed reservation validation is not
    implemented, and separate `worker_dormitory_*` buildings are available assets but not required
    by production definitions.
  - `newfrontiers:liquid_fuel` is an abstract fluid-backed commodity without a catalogue namespace
    entry/pricing row (production definition documents unit value context only); no custom fluid
    registration/verified Create machine fuel burning.
  - Catalogue is a new authoritative catalogue/lookup/validation layer but existing market/armory
    price services still use their legacy catalogues in some paths (dual pricing authorities remain
    for compatibility).
  - Physical site structure creation plans real `ConstructionProject`s and waits for completion;
    loaded-structure damage detection/`DAMAGED` state and operator repair commands are not
    implemented; `QUARANTINED`/`DAMAGED`/`INACTIVE` states are guarded but lack repair UX.
  - Operation receipts are unbounded per site/day (two durable receipts per active site per day);
    no compaction/retention yet beyond existing caps. Cursor is transient per server session
    (fair within session; restart starts sorted list again).
  - Shipped fuel deposit regenerates 32/day vs max extraction 6/day (effectively non-depleting);
    finite drain is supported/tested with low-regen definitions and documented for rebalancing.
  - Production sites are not represented on the existing map protocol; organic/player site
    creation beyond admin `/newfrontiers production create` is not implemented.
  - Recipe runtime extraction does not emit mod multi-output/by-product recipes (unsupported mod
    recipe classes are skipped/logged); synthetic snapshot tests cover multi-output/by-product
    logic. Runtime SW gun/enchantment premium paths are source-tested only.
  - No large-scale/1,000-NPC/long-soak performance benchmark or live multi-client migration
    runtime test was executed; no actual production-world schema 18→19 migration runtime test.

## Phase 2.9 subphase status

| Subphase | Status |
|---|---|
| 2.9.0 Architecture/research baseline | COMPLETE (`docs/GENERATION_2_9_ARCHITECTURE.md`) |
| 2.9.1 Catalogue/pricing | COMPLETE for runtime-validated scope with residual P2/P3 above |
| 2.9.2 Generic production framework | COMPLETE for core framework/tests with residual P2/P3 above |
| 2.9.3 Mining/liquid fuel | COMPLETE for deterministic simulation/persistence; abstract fuel commodity |
| 2.9.4 Forestry/agriculture | COMPLETE definitions/rules/assets/tests |
| 2.9.5 Fisheries | COMPLETE definitions/placement validation/assets/tests |
| 2.9.6 Building assets/integration | COMPLETE assets (30) + construction planning integration; bed/damage residuals |
| 2.9.7 Full acceptance | PARTIALLY COMPLETE — residual P2/P3 and runtime/performance limitations |
