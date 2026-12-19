# New Frontiers

An independent Minecraft mod for autonomous settlements, urban development, physical construction,
economy, diplomacy, logistics, regional expansion and faction warfare in an alternative-history
frontier world.

**Target platform:** Minecraft Java Edition **1.21.1** · NeoForge **21.1.268** (21.1.x line) ·
Java **21**.

> **Current status:** Phases **0–11 are COMPLETE** for their documented scopes.
> **Phase 12 (Civilization Operations, System Integration & Long-Term World Reliability) is COMPLETE** for its approved scope, with explicit nonblocking limitations/deferred scope documented locally.
> **Settlement Generation 2.2** is COMPLETE for its mission scope: Generation 2 remains the default new-settlement path, the NWU acceptance catalogue has three unique production facilities, all three were physically built and operationally verified (real Create processing/output, collection, restart with no duplication), both legacy GameTests are fixed, stony-peaks and rolling-meadow settlements were physically built, and all eight profiling scenarios were measured. See [`docs/SETTLEMENT_GENERATION_2_2.md`](docs/SETTLEMENT_GENERATION_2_2.md).
> **Settlement Generation 2.3** is COMPLETE for its mission scope: corrected dry/supported road/bridge walkability (including regression audits of the Gen2.2 submerged-deck defect), three additional real Create production facilities (gravel->flint, sandstone->sand, terracotta->red_sand) physically built and operationally accepted through restart, four mine-site presets, two observation towers and two outposts as structural/site presets only, and persistent idempotent inter-settlement dirt-path footpaths with deep-water bridge support accepted in fresh uneven/water-crossing worlds. 570/570 JUnit and 46/46 required GameTests pass; see [`docs/SETTLEMENT_GENERATION_2_3.md`](docs/SETTLEMENT_GENERATION_2_3.md).
> **Settlement Generation 2.4** is COMPLETE for its mission scope: server-authoritative chunk-indexed protection, authoritative persisted-identity population extinction, durable destruction/conquest transfer lifecycle with restart recovery at every boundary, additive schema-13 persistence, and an optional reflection-only WorldEdit 7.3.8 adapter with isolated runtime acceptance. 579/579 JUnit tests and 46/46 required GameTests pass; see [`docs/SETTLEMENT_GENERATION_2_4.md`](docs/SETTLEMENT_GENERATION_2_4.md).
> **Settlement Generation 2.10 Railway Security & Maintenance** is **COMPLETE** for its acceptance scope: schema-21 additive railway infrastructure/incident/maintenance/patrol stores with migration, retention, quarantine and clean settlement-deletion cleanup; loaded-only infrastructure monitoring distinguishing UNKNOWN/unloaded from confirmed DAMAGED/UNAVAILABLE (stations, track sections, bridges, junctions, depots, security posts); structured deduped incidents with idempotent resolution; material-backed maintenance using existing central-warehouse reservations and ProjectExecutor (no fabricated blocks, no foreign-player-block overwrite, station rebuild recorded MANUAL_REQUIRED); durable real-PathNavigation NPC railway guard patrols and maintainer duty with loaded-only hostile detection incidents, death/removal/capture release, non-combat maintainer armory policy, production/infrastructure recruitment conflict exclusions and railway protection claims; dispatch gating for damaged/unavailable/open-incident/active-maintenance infrastructure with revalidation before schedule install; bounded authoritative map railway markers with two-client snapshot/delta/restart verification; six original cultural railway facility assets (maintenance depot and security post variants); reliability fixes for scheduler starvation, tariff/cargo/verifier state gaps, funding/crew/construction invariants and physical placement preflight/rollback; 874/874 JUnit tests (135 suites), 76/76 isolated GameTests, dedicated-server real Create station/train/two-client evidence, ~4-minute 64-station/1000-NPC large-network measurement, dev/release licensing 0 errors/0 warnings, JAR `newfrontiers-0.1.0.jar` 3,011,042 bytes / 984 entries SHA-256 `32400C20F770A2B26A2BF4F3D2EC34F273F5A51E05AA8091046FF39EEDAEB074`. See [`docs/GENERATION_2_10_RAILWAY_AUDIT.md`](docs/GENERATION_2_10_RAILWAY_AUDIT.md) and [`docs/GENERATION_2_10_RAILWAY_SECURITY_MAINTENANCE.md`](docs/GENERATION_2_10_RAILWAY_SECURITY_MAINTENANCE.md).
> **Settlement Generation 3.0 Living Settlements & Economic Simulation** is **PARTIALLY COMPLETE**: schema 26 living-settlement persistence with destruction ownership causes/beneficiary financial payout plus durable settlement liquidation journal (StockLedger locked on destruction, immutable snapshot/checksum, deterministic tagged-chest materialization batches, restart recovery) and virtual-resource development construction; normal economy uses virtual StockLedger only and physical warehouse projection was removed. Verified 955/955 JUnit tests, 90/90 isolated GameTests, dedicated-server liquidation/construction/Artillery & Military Transport evidence; full Gen 3.0 multiplayer and scale soak remain unverified/outstanding. See `docs/GENERATION_3_0_TRANSACTION_RECOVERY.md`, `docs/GENERATION_3_0_RUNTIME_VALIDATION.md`, `docs/GENERATION_3_0_QA_CLOSURE.md`, `docs/GENERATION_3_0_DEVELOPMENT_EXECUTION.md`.
>
> **Generation 3.1 Faction Warfare & Military Campaigns** is **PARTIALLY COMPLETE (core implemented, integrated validation outstanding)**: schema 27 additive faction relation/war/formation/campaign/battle/doctrine stores; `FactionWarfareService` schedules bounded strategic and battle passes; factions can autonomously declare wars, mobilize resident NPCs as military manpower, create capture campaigns, move infantry by real path navigation, occupy settlements for 1200 ticks and capture via existing `SettlementService.capture`, conclude wars and restore diplomacy. Real SW vehicles/mortars can be assigned to formations; real seated NPC drivers use native SW engine-seated input control and real autonomous vehicle gunners in separate native SW weapon seats enforce an inclusive 100-block gunner-eye→target-body-center engagement gate, LOS, deterministic hostile formation-contact selection and native SW ammo/projectile/damage (dedicated-server TA-VEH 13/13, TA-NAV 7/7, TA-GUNNER 38/38, TA-GUNNER-RESTART 7/7+8/8 at f2c6397). Commands, persistence migration, 958/958 JUnit and 93/93 GameTests pass; real SW firearm combat GameTest verifies actual damage/death/engagement evidence; dedicated-server battlefield campaign with 13 genuine client screenshots recorded; remaining gaps listed in docs/BATTLEFIELD_RUNTIME.md. No Gen3.1 campaign is claimed complete until integrated multiplayer/scale validation. See `docs/GENERATION_3_1_ARCHITECTURE.md`.
>
> **Artillery & Military Transport (separate preparatory stage)** is **COMPLETE** for its simplified scope: real Superb Warfare 0.8.9.2 vehicle/mortar association with persisted virtual crews (no operator NPC; mortar research verified in real client screenshot), active-battle forward headquarters (existing SW sandbag ring, ammunition replenishment only with finite persisted virtual stock and receipts), military outpost proximity maintenance (repair + supported energy/fuel over one in-game day = 24000 game ticks), schema 26 additive stores, diagnostics, 955/955 JUnit, 90/90 GameTests, dedicated-server runtime/restart/firing/maintenance evidence, dev/release licensing 0/0. No military trains/cargo/convoy/full campaign logic was added; **Generation 3.1 battlefield runtime is PARTIALLY COMPLETE** (see docs/BATTLEFIELD_RUNTIME.md) and Generation 3.0 remains PARTIALLY COMPLETE. See `docs/ARTILLERY_MILITARY_TRANSPORT.md`, `docs/SUPERB_WARFARE_MORTAR_RESEARCH.md`, `docs/evidence/artillery_military_transport/`.
> **Settlement Generation 2.9 Industrial & Agricultural Production Economy** is **COMPLETE** for its acceptance scope: schema-20 additive persistence (`productionSites`, `productionOwnershipTransfers`, scheduler cursor, legacy-fuel audit), runtime-validated item catalogue for `minecraft`/`create`/`superbwarfare` as authoritative pricing/tradeability source for market/armory, reflective Create processing/mixing multi-output recipe valuation with bounded diagnostics, real Superb Warfare runtime weapon/component/enchantment valuation, generic data-driven external production framework with eight active industries plus the Lava Lake coal facility (exact ?1.5 coal-mine production through a persisted rational accumulator; the only fuel commodity is ordinary `minecraft:coal`; old liquid-fuel site/definition/deposit/regeneration removed with preserved disabled legacy records), canonical worker bed reservations, loaded-only structure damage detection and material-backed operator repair, production map markers in the authoritative snapshot/delta protocol, player-directed/organic site creation through real construction, bounded receipt compaction with durable watermarks, persisted fair scheduler cursor, 30 original cultural building assets (including three contained-visual Lava Lake variants), 815/815 JUnit tests, 69/69 isolated GameTests, 35+ minute dedicated-server soak (1000 NPCs, 2 clients, real Lava Lake, restart/map/capture/damage/repair/deletion) and 30+ minute 64-site all-family/1000-NPC soak evidence. See [`docs/GENERATION_2_9_QA.md`](docs/GENERATION_2_9_QA.md), [`docs/GENERATION_2_9_ARCHITECTURE.md`](docs/GENERATION_2_9_ARCHITECTURE.md), [`docs/GENERATION_2_9_PRICING.md`](docs/GENERATION_2_9_PRICING.md), [`docs/GENERATION_2_9_PRODUCTION.md`](docs/GENERATION_2_9_PRODUCTION.md) and [`docs/GENERATION_2_9_BUILDING_ASSETS.md`](docs/GENERATION_2_9_BUILDING_ASSETS.md).
> **Settlement Generation 2.8.1 Reliability & Accounting Hardening** is COMPLETE for its mission scope: schema-18 durable operation receipts/economy-and-lifecycle quarantine/deletion audits, reservation-aware treasury enforcement, fail-closed store loading, recoverable caravan delivery/return/robbery/death/recovery protocols, armory item/ammunition conservation, temporary escort lifecycle and deletion cleanup, computed rotation persistence, fair reconciliation cursors, hardened railway dispatch/tariff handling, ACK/retry map synchronization, canonical monetary reporting and construction-reservation-aware extraction; 731/731 JUnit tests and 64/64 isolated GameTests pass, with independent QA review closure. See [`docs/SETTLEMENT_GENERATION_2_8_1.md`](docs/SETTLEMENT_GENERATION_2_8_1.md).
> **Settlement Generation 2.8 Physical Caravan & Trade Security** is COMPLETE for its mission scope: real physical in-world carrier entities with real `ItemStack` cargo, normal PathNavigation over completed roads/suspension bridges, persistent trade shipments/routes, canonical treasury/purse escrow and exact-once settlement, armory-issued NPC escorts, hostile-NPC robbery with physical cargo/money loss, destruction/cancellation/recovery reconciliation, additive schema-17 persistence, bounded config/scheduler/commands and isolated dedicated-server + real-client evidence; 623/623 JUnit and 59/59 required GameTests pass. See [`docs/SETTLEMENT_GENERATION_2_8.md`](docs/SETTLEMENT_GENERATION_2_8.md).
> **Settlement Generation 2.7** is COMPLETE for its mission scope: server-authoritative NPC daily routines with real daytime/evening travel to completed settlement worksites, night search/reservation/use of real beds, no bed fabrication, combat/emergency override, safe no-bed/unsafe-dimension fallback, real PathNavigation, synced entity state, bounded scheduler/retries, additive schema-16 persistence and quarantine; 602/602 JUnit tests, 55/55 required GameTests, isolated runtime scenarios, real-client evidence and license/JAR validation pass. See [`docs/SETTLEMENT_GENERATION_2_7.md`](docs/SETTLEMENT_GENERATION_2_7.md).
> **Pre-Generation 2.8 Bridge Engineering Hardening** is COMPLETE: original data-driven timber/masonry/iron suspension bridge assets, both-bank founded portal bridgeheads/anchors, stiffened deck, railings, sagging cables and hangers, terrain-aware high-bank/ravine/cliff planning, walkability and NPC navigation integration; 616/616 JUnit and 56/56 required GameTests pass with isolated real-client bridge evidence. See [`docs/PRE_2_8_BRIDGE_HARDENING.md`](docs/PRE_2_8_BRIDGE_HARDENING.md).
> **Settlement Generation 2.6.1** hardens Superb Warfare custom explosions: real per-block protection filtering before SW `CustomExplosion` block mutation and direct `Level.destroyBlock` protection, with entity damage kept independent; see [`docs/SETTLEMENT_GENERATION_2_6_1.md`](docs/SETTLEMENT_GENERATION_2_6_1.md).
>
> **Settlement Generation 2.6** is COMPLETE for its mission scope: mandatory Superb Warfare 0.8.9.2 runtime dependency; persistent faction armories using loaded physical warehouse containers; treasury-funded exact-once procurement of real SW weapons/ammunition; era/role loadouts for modern civilians, riflemen, snipers, anti-armor specialists, guards and preindustrial crossbow/sword NPCs (bounded deterministic pistol exception); native NPC firearm firing, real ammunition consumption/reload, projectile damage and finite reserves; hostile-mob targeting of NPCs; exact-once territory-based weapon recovery with durable no-storage escrow, physical ammunition drops and deterministic personal-purse money loot with supply conservation; additive schema-15 persistence. 596/596 JUnit tests, 52/52 GameTests, real isolated client/server acceptance and negative dependency tests pass; see [`docs/SETTLEMENT_GENERATION_2_6.md`](docs/SETTLEMENT_GENERATION_2_6.md) and [`docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md`](docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md).
>
> **Settlement Generation 2.5** is COMPLETE for its mission scope: authoritative persistent UUID-keyed, dimension-scoped global faction territory with deterministic bounded boundary extraction; settlement markers derived only from persisted active settlements; a versioned server-to-client snapshot/delta synchronization protocol with paged CRC32 transfers and stale/duplicate/partial rejection; additive schema-14 persistence with schema-13 migration; and optional client-only Xaero World Map 1.47.0 borders/tooltips and Minimap 26.6.0 waypoint markers (reflection/ASM gated, absent-safe, All Rights Reserved jars never bundled or required). 590/590 JUnit tests and 48/48 required GameTests pass; see [`docs/SETTLEMENT_GENERATION_2_5.md`](docs/SETTLEMENT_GENERATION_2_5.md).

## Completed-phase overview

| Phase | Subject | Status |
|---|---|---|
| 0–5 | Foundation, settlements, NPCs, economy, factions, physical construction/farms, diplomacy | COMPLETE |
| 6 | Waypoint & Logistics Core | COMPLETE |
| 7 | Autonomous Infrastructure | COMPLETE |
| 8 | Autonomous Railway Infrastructure & Create Integration | COMPLETE |
| 9 | Background World Simulation & Optimization | COMPLETE |
| 10 | Superb Warfare Integration | COMPLETE |
| 11 | World Simulation & Expansion | COMPLETE |

Detailed Phase 11 verification reports, test logs and the external building-asset catalogs are
retained **locally and intentionally not committed** (`docs/phases/PHASE_11_*`,
`docs/evidence/phase11_*`, `docs/assets/`). Source-controlled documentation in `docs/` summarizes
the verified behavior and limitations.

## What New Frontiers does

### Reliability and accounting hardening (Generation 2.8.1)
- Additive schema-18 persistence adds durable `operationReceipts` (idempotency independent of
  bounded diagnostic journals), persisted `economyQuarantines` (corrupt financial records never
  become funded defaults) and `settlementDeletionAudits` (explicit escrow transfer/refund/forfeiture
  and item accounting during deletion); wrong-type stores fail closed preserving original NBT.
- Treasury spending respects open tariff reservations through a central available-balance helper;
  monetary reports include all buckets (treasuries, wallets, estates, NPC purses, caravan escrow,
  pending loot) and distinguish reserved/available and in-flight debits.
- Caravan delivery/return uses a persisted pre/post slot journal; robbery, destruction, cancel and
  recovery use deterministic receipts/ordering; armory recovery uses exact-count transfers and
  preserves escrow weapons/ammunition until durably released; temporary escorts are excluded from
  residency and dismissed/reclaimed deterministically.
- Reconciliation uses fair round-robin cursors across lifecycle, caravan, armory, market, daily-life,
  faction, and railway systems; railway dispatch selects trains physically at source, compensates
  failures and releases orphaned trains; map sync v2 ACKs applied transfers, retries failed sends
  and keeps serving the last published snapshot while a newer revision cannot encode.
- NPC/combat target validation preserves valid mobs/players/hostile caravans, fails closed for
  unresolved player-asset diplomacy, and building rotation persists into completed instances for
  functional worksite/bed/market positions. See [`docs/SETTLEMENT_GENERATION_2_8_1.md`](docs/SETTLEMENT_GENERATION_2_8_1.md).

### Physical trade caravans and trade security (Generation 2.8)
- Real `newfrontiers:trade_caravan` entities carry actual bounded `ItemStack` cargo extracted
  from loaded central warehouse containers and travel along completed footpath/bridge routes
  (with bounded road-planner fallback) using normal `PathNavigation`, never teleporting or
  force-loading chunks.
- Persistent shipments/routes/purses/incidents debit source treasuries into durable escrow and
  settle destination payment/cargo exactly once; cancellation, destruction and recovery refund
  or drop physical cargo without duplication. Canonical supply includes caravan escrow alongside
  treasuries/wallets/estates/NPC purses/loot.
- Optional real NPC escorts are issued existing armory weapons/ammunition (no free gear) and
  follow via normal navigation; hostile-faction NPCs physically target and rob loaded caravans
  with bounded cooldown/cargo/money loss, physical stolen cargo and persisted robber purses.
- Additive schema-17 persistence (`tradeShipments`, `tradeCaravanPurses`, `tradeIncidents`,
  `migrateV16ToV17`); commands `/newfrontiers tradecaravan list|inspect|dispatch|cancel|recover|
  incidents|metrics|pass`; scheduler `tradecaravan:tick`; configurable bounded defaults.

### Faction armories and armed NPCs (Generation 2.6)
- Mandatory **Superb Warfare 0.8.9.2** dependency (not bundled/copied). Real faction warehouses
  hold physical weapon/ammunition ItemStacks; procurement debits faction treasuries exactly once
  for real SW guns/ammo (15-entry maintained recipe-cost catalogue); loadouts are era/role aware
  and extract real stock (no free equipment). NPC entities expose their real armory inventory as
  `Capabilities.ItemHandler.ENTITY`, so SW's own reload/shoot code operates the actual registered
  weapon and creates native projectiles/damage. Infinite ammo does not exist; carried reserves are
  consumed on reload.
- Hostile mobs can target New Frontiers NPCs; armed NPCs defend settlements/self with handguns,
  rifles, sniper rifles, RPGs, crossbows or swords according to role, range, line of sight and
  real class stock. Same-faction and non-hostile factions are protected.
- Death transactions return the actual weapon/NBT to the faction controlling the death territory
  (Generation 2.5 political territory), retain full-Stack durable escrow when storage is full/
  absent or territory is unclaimed, drop remaining carried ammunition as real item entities, and
  convert a deterministic bounded portion of an existing personal purse into exactly-once player
  loot. `totalCurrencySupply()` and monetary reports include NPC purses and pending loot.

### High-bank suspension bridges (Pre-2.8 hardening)
- Original `data/newfrontiers/bridges/*.json` assets (timber 3-wide, masonry 3-wide, industrial iron
  5-wide) are loaded through the data-pack reload pipeline and consumed by a deterministic
  suspension bridge engine integrated with `RoadRoutePlanner`, `FootpathRouteBuilder`/`Service`,
  normal construction sitework/material flow and `RoadWalkabilityValidator`.
- Difficult high-bank, ravine, cliff-edge and elevation-difference crossings generate real portal
  bridgeheads with foundations and anchor buttresses at both banks, stiffened deck, railings,
  continuous sagging cables and periodic hangers, with stairs for walkable elevation transitions.
  No bed/bridge fabrication, force-loading, or partial structures on rejected candidates; ordinary
  river/deep-water bridges retain their existing supported deck/piers.

### NPC daily life and work schedules (Generation 2.7)
- Server-authoritative phases (morning/work/evening/night from world day time) drive real
  routines: travel by vanilla `PathNavigation` to legitimate completed settlement worksites,
  work within `workplace_jobs` capacity by role/category, return to real reserved beds in the
  evening and sleep using vanilla bed blocks (`startSleeping`/`stopSleeping`, `SLEEPING` pose and
  synced entity data).
- Beds are discovered only from loaded completed building footprints plus a bounded loaded
  home-centered radius; no beds or buildings are fabricated and no chunks are force-loaded.
  Reservations are canonical head-position records; NPCs retain their bed across wake/combat,
  release on death/removal/invalid/occupied/path failure, and fall back safely with
  `NO_BED`/`DIMENSION_UNSAFE`/`PATH_UNAVAILABLE` states.
- Combat/emergency immediately wakes/interrupts routine (priority above routine navigation) and
  resumes the phase routine after a bounded hold; Generation 2.6 native Superb Warfare gun use
  during combat is preserved. Diagnostics: `/newfrontiers dailylife status|reconcile|inspect|
  reservations`; scheduler `dailylife:tick` is bounded and configurable.

### Autonomous settlements and urban development
- **Settlement Generation 2.4 (default):** normal `newfrontiers settlement create` still runs the organic 30+3 planner and explicit preparation; Generation 2.4 adds server-authoritative chunk-indexed settlement protection (break/place/interact/explosion/piston/lava/trample/tool/command guards with explicit auditable admin bypass), authoritative persisted-NPC population extinction, durable `ELIGIBLE -> ... -> COMPLETED` destruction and exact-once conquest transfer/estate lifecycle conserving total currency supply, additive schema-13 persistence/migration, and an absent-safe reflection-only optional WorldEdit 7.3.8 adapter. Legacy settlements remain loadable; `settlement createlegacy` is explicit compatibility. See `docs/SETTLEMENT_GENERATION_2_1.md`, `docs/SETTLEMENT_GENERATION_2_2.md`, `docs/SETTLEMENT_GENERATION_2_3.md` and `docs/SETTLEMENT_GENERATION_2_4.md`.
- **Settlement Generation 2.5 (default):** adds authoritative global faction territory (persisted UUID-keyed, dimension-scoped bounded chunk-cell records, no overlap, deterministic boundary extraction; political territory remains separate from protection claims), active-settlement map markers updated by rename/faction/destruction/deletion, paged server-to-client snapshot/delta sync with CRC32 and revision/stale/partial rejection, additive schema-14 persistence (`factionTerritories`, `mapRevision`, `migrateV13ToV14`), and optional client-only Xaero World Map borders/tooltips and Minimap third-party waypoint markers behind exact version gates (absent-safe and fully functional without Xaero). See `docs/SETTLEMENT_GENERATION_2_5.md` and `docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`.
- Persistent settlements with stage growth, population, durable NPC identities, housing capacity
  and workplaces.
- Bounded, chunk-safe urban surveys that distinguish unloaded/unknown cells from buildable ground.
- Physical gravel streets (16-block horizontal segments placed on a 20-block z-spacing) built from
  real gravel in a settlement container, avoiding existing parcels, buildings and projects.
- Parcel validation, blueprint access BFS and post-construction physical walkable-path BFS from an
  entrance (including porches/garden paths) to a real street.
- Occupancy and job assignment tied to completed buildings; construction uses the existing
  real-material construction executor and persists project progress.
- Bounded multi-source construction supply: a project may reserve items atomically across up to four
  loaded, owned, non-structure containers within 12 blocks of its settlement centre. Reservations are
  persisted soft claims on real items (items stay in containers until consumed), legacy
  single-container projects keep their original path, manual pause/cancel releases unconsumed claims
  (consumed materials are not refunded), and unloaded sources are never treated as empty or
  force-loaded. Building definitions support optional `max_stage` for stage-limited shared assets.

### Physical construction and building definitions
- Data-driven building definitions loaded from bundled JSON or enabled external datapacks.
- Compact `operations` definitions and explicit `structure.blocks` arrays for converted schematics,
  with derived material requirements (never free blocks).
- `tools/schematic_convert.py` passively reads locally downloaded Litematic `.litematic`, Sponge
  `.schem` and vanilla structure `.nbt` files, supports clockwise rotation/crop, rejects prefilled
  inventories and writes external building-definition JSON.
- Three externally sourced schematics (Bloxelizer, PhantomMarket, Planet Minecraft) were converted
  and physically verified on a dedicated server. They cover two house definitions and one small
  workshop/residence. Storage, commercial/market, civic and military buildings remain original
  custom fallback definitions.
- External assets remain local only because redistribution permission is unclear; none are bundled
  in the mod jar. See `docs/LICENSING_AND_PROVENANCE.md`.

### Economy, markets and finished goods
- Vanilla production chains, abstract settlement `StockLedger`, physical inventories/containers and
  settlement treasuries remain explicit, separate state.
- UUID-keyed player wallets are separate from settlement treasuries; `WalletService` performs
  atomic, journal-referenced transfers, including operator-authorized treasury transfers.
- `com.newfrontiers.market` provides settlement-specific bounded physical market offers backed by a
  real market chest, real raw-good trades from player inventory, and wallet/treasury separation.
- Explicit six-item finished Superb Warfare catalog (`finished_items.json`) with bounded price
  ranges. Treasury-financed finished-item purchases debit existing currency as a tracked monetary
  sink and deliver real physical items to a loaded real container; they do **not** consume raw
  crafting materials. Purchases/trades are replay-safe by UUID and failed delivery refunds once.
- Bounded auto-procurement is available only for military organizations with treasury budget.
- `/newfrontiers market monetary` reports treasury total, wallet total, total supply, pending
  debits, completed purchase sinks and transaction count. No complete economic equilibrium or
  anti-inflation guarantee is claimed.

### Background simulation and persistence
- World state uses overworld `SavedData` with **schema 16**. Phase 8-11 and Settlement Generation
  2.1-2.7 additions (`settlementBlueprints`, optional farm `rotation`, additive `footpaths`,
  2.4 additive `settlementLifecycles`/`destructionTransactions`/`settlementDestructionHistory`/
  `conquestEstates`/`protectionBypasses`/`attackContributions`, 2.5 additive
  `factionTerritories`/`mapRevision`, 2.6 additive `armoryProcurements`, `npcLoadouts`,
  `npcPurses`, `moneyLoot`, `deathRecoveries`, and 2.7 additive `npcSchedules`/`bedReservations`)
  are additive tags; malformed records are quarantined and unknown/future schemas are never
  downgraded; schema 12 migrates additively via `migrateV12ToV13`, schema 13 via
  `migrateV13ToV14`, schema 14 via `migrateV14ToV15`, and schema 15 via `migrateV15ToV16`.
- Loaded and unloaded settlements advance deterministic numeric production/consumption through the
  bounded scheduler; no offline progress and no settlement chunk force-loading.
- Persistent coalescing event queue, bounded engagement/event/transaction histories, atomic save
  flow and restart recovery.
- Phase 11 additive stores: `urbanPlans`, `settlementProfiles`, `marketOffers`,
  `marketTransactions` (bounded 512), `finishedPurchases`, `migrations`, `regionalEvents` (bounded
  128), `foundings`, `factionEngagements` (bounded 256), plus optional `militaryAssets.ammoCount`.

### Logistics, railway integration and virtual caravans
- Waypoint/network graph, route planning and logistics requests; a planned route is not a delivery.
- Real **Create** trains, stations, schedules and packages execute railway movement and freight;
  New Frontiers plans, reserves currency and verifies physical delivery. No virtual trains or
  fabricated cargo are used. Railway operating tariffs reserve, settle and refund existing credits.
- Provenance-safe virtual overland caravans are numeric records (never entities and never a
  substitute for railways); arrival credits once and cancel/fail refunds once.

### Regional growth, migration and founding
- Grounded stage/growth conditions use food stock, housing, jobs, buildings, market/workshop
  presence, treasury, conflict and transport links — never timers alone.
- Persisted specialization profiles.
- Idempotent abstract migration transfers population and reuses/transfers existing unlinked NPC
  identities with unique naming; no entity is teleported.
- Founding constructs and physically verifies a 3×3 oak-plank + campfire camp using real source
  materials before creating a settlement and founder identity.
- Bounded grounded regional events; auto-settlement is restricted by population, stage, market,
  conflict and cooldown checks.

### Factions, diplomacy and warfare
- Three political blocs and five cultural branches with reloadable definitions; diplomacy covers
  relations, reputation, treaties, alliances, conflicts, ceasefires and bounded history.
- Hostility in Phase 11 warfare derives **only** from active Phase 5 diplomatic conflict between
  different blocs. Neutral, allied, same-bloc, ceasefire and unaffiliated NPCs are never valid
  targets.
- Real NPC-versus-NPC melee uses vanilla `MeleeAttackGoal`; targets are diplomacy-filtered, a
  friendly-fire guard cancels non-hostile damage, and damage/kill/casualty records are observed
  from real vanilla events.
- Superb Warfare 0.8.9.2 is a mandatory dependency in Generation 2.6 (real armory firearms and
  native NPC combat, not bundled); its turret integration builds scoreboard teams from active conflict blocs and
  turret owners, blocks friendly fire, clears teams on ceasefire and records observed turret
  ammunition decreases as bounded engagements/regional events. No damage, ammo or entities are
  fabricated.
- Persisted conflict/ceasefire state drives team reconstruction after restart.

## Dependencies and responsibilities

| Component | Version / range | Requirement | Responsibility |
|---|---|---|---|
| Minecraft Java Edition | 1.21.1 (`[1.21.1]`) | Required platform | World, blocks, items, entities, vanilla combat/save APIs |
| NeoForge | 21.1.268 (`[21.1.268,)` in metadata) | Required loader/API | Events, registries, SavedData, capabilities, datapacks |
| Java | 21 | Required runtime | Language/runtime |
| Create | 6.0.10 (`[6.0.10,6.1.0)`) | Required runtime dependency | Real trains, stations, schedules, packages, kinetic machinery/farms |
| Kotlin for Forge | 5.13.0 (`[5.13.0,6.0.0)`) | Required runtime provider | Kotlin runtime/provider for the supported profile and Superb Warfare |
| Superb Warfare | 0.8.9.2 (`[0.8.9.2,0.9.0)`) | **Required** runtime dependency (2.6) | Real registered firearms/ammunition/projectiles, turrets/vehicles/items and native combat mechanics; accessed via runtime registries/capabilities and isolated reflective adapters only; not bundled/copied |

New Frontiers is the authority for settlement/NPC/economy/politics/urban/regional/warfare domain
state, material/currency accounting, planning and verification. Create owns real railway and kinetic
behavior; Superb Warfare owns its real combat entities/weapons. New Frontiers never links, copies or
bundles Superb Warfare code/assets.

If Create or Kotlin for Forge is absent, NeoForge rejects loading. If Superb Warfare is absent, the
server boots normally, the combat event bridge stays inactive, persisted military/Phase 11 data
remains readable, and Superb Warfare-requiring actions report an explicit unavailable diagnostic.

## Build and run

Requirements: JDK 21 (`JAVA_HOME` set). No global Gradle installation is needed.

```powershell
.\gradlew.bat build
.\gradlew.bat runClient
.\gradlew.bat runServer
.\gradlew.bat runGameTestServer
```

The mod jar is written to `build/libs/newfrontiers-0.1.0.jar`. The first server run creates
`run/eula.txt`; set `eula=true` to accept Mojang's EULA. `run/`, local logs, test worlds and local
external schematics are ignored by Git. Place required/optional mod jars in `run/mods/` for local
testing; do not commit mod jars.

## Commands

All commands require permission level 2 (console/operator). Main command families:

```text
/newfrontiers settlement ...            settlements, identity, planning
/newfrontiers npc ...                   durable NPC create/list/inspect/spawn/reconcile/delete
/newfrontiers stock|economy ...         abstract stock/economy inspection and debug operations
/newfrontiers construction|building|farm ... physical construction, buildings, faction farms
/newfrontiers building minesurvey <x> <z> <iron|coal> [radius] ... loaded-chunk actual-ore survey
/newfrontiers footpath plan|list|inspect <route>|build <route>|reconcile ... persistent dirt-path network
/newfrontiers lifecycle status|inspect|population|reconcile|transactions|transaction|history|force-extinct|advance|setstop|supply ...
/newfrontiers protection status|inspect <settlement>|claim <x> <z>|bypass <player> <bool> ...
/newfrontiers bloc|culture|diplomacy ... factions, cultures, relations, treaties, conflicts
/newfrontiers waypoint|network|route|logistics ... graph and logistics records
/newfrontiers infrastructure ...        autonomous infrastructure projects and validation
/newfrontiers railway ...               Create stations/trains/routes/construction/cargo/tariffs
/newfrontiers simulation|caravan|wallet ... background simulation, virtual caravans, wallets
/newfrontiers military ...              military organizations, real assets, supply missions
/newfrontiers urban ...                 status|inspect|survey|occupancy|pass
/newfrontiers market ...                list|inspect|refresh|supply|purchase|monetary
/newfrontiers regional ...              status|events|pass|migrate|founding
/newfrontiers warfare ...               status|relations|engagements|refresh
/newfrontiers operations ...            status|settlement|pass|decisions
/newfrontiers diagnostics ...           cultures|blocs|diplomacy|buildings|construction|farms|operations|all
```

`stock add/remove`, construction advance and some scenario commands are explicitly debug/admin
operations; they do not fabricate physical items or bypass real material/container verification.

## Verification summary

- **590 unit tests passed, 0 failed; 48/48 required GameTests passed** on final code. Generation 2.5 verified authoritative global faction territory/boundary extraction, active-settlement marker lifecycle (rename/faction/destruction/deletion), paged snapshot/delta synchronization with stale/duplicate/partial rejection, schema-14 migration/persistence, and optional client-only Xaero 26.6.0 Minimap markers / 1.47.0 World Map borders/tooltips across no-Xaero, Minimap-only, World Map-only and both-mod configurations (live territory/marker updates, personal waypoint preservation, dimension separation, reconnect and clean server-restart recovery), with no bundled third-party code; see [`docs/SETTLEMENT_GENERATION_2_5.md`](docs/SETTLEMENT_GENERATION_2_5.md). Generation 2.4 verified server-authoritative chunk-indexed protection (real-client break/place/container/refund/explosion checks plus saved-Anvil audit), persisted-identity extinction/quarantine blocking, exact-once conquest transfer with conserved currency supply, real dedicated-server restart recovery at all five destruction transaction boundaries, additive schema-13 migration, and optional isolated WorldEdit 7.3.8 adapter behavior (unauthorized rejection, authorized admin, console admin and unprotected terrain); see [`docs/SETTLEMENT_GENERATION_2_4.md`](docs/SETTLEMENT_GENERATION_2_4.md). Generation 2.3 verified the saved-Anvil bridge walkability audit, three additional real Create production facilities with physical inputs/outputs and single-copy restart persistence, four actual-ore mine surveys, eight structural presets, persistent footpath planning/build/reconciliation/restart in fresh uneven and water-crossing worlds (including an 8-cell supported deep-water dirt-path bridge with four pier shafts), and 19 in-game screenshots covering the new structures, routes, bridge crossing and overviews; see [`docs/SETTLEMENT_GENERATION_2_3.md`](docs/SETTLEMENT_GENERATION_2_3.md). Generation 2.2 additionally verified three operational Create facilities, exact material ledgers for acceptance/rolling/stony worlds, and eight bounded profiling scenarios ([`docs/SETTLEMENT_GENERATION_2_2.md`](docs/SETTLEMENT_GENERATION_2_2.md)).
- Dedicated-server verification covered market trades/purchases/replay/monetary sinks, growth,
  migration, founding camp, real NPC-vs-NPC combat, real Superb Warfare `hpj_11` targeting/combat,
  cleanup on ceasefire, sourced-schematic construction and restart persistence.
- Dedicated no-Superb-Warfare boot verified graceful fallback; final code was also built and tested
  from a clean clone of the `phase-11-final` bundle (with local required mod jars supplied).
- Phase 11 performance evidence was a synthetic bounded-pass smoke check; Phase 12 (in progress)
  added real normal-tick dedicated-server profiling at 10/50/100 seeded background settlements
  (mostly unloaded; 25 s windows; not full active-workload profiling).
- Phase 12 operations coordination is implemented and verified: bounded bread-shortage supply via
  logical road/abstract routes, diplomacy/conflict blocking, real ledger/caravan accounting,
  persisted cooldown, urban planning bounds, read-only blocker diagnostics, economic profile unit
  tests, clean-copy verification and dedicated background/small-loaded profiling. Explicit
  deferred/nonblocking limitations: no physical multimodal caravan↔rail/market transfer or
  automated Create train/cargo dispatch (Create owns physical schedules/cargo; no safe
  schedule-preserving API assumed), no terrain/rail capacity/tariff/threat-based mode comparison,
  no simultaneous active-workload 10/50/100 profiling, and Phase 8–11 physical Create/SW runs were
  not all re-executed (their automated regression tests pass and integrations are unchanged).

## Known limitations

- Only two house definitions and one small workshop/residence use sourced external schematics;
  storage, commercial, civic and military categories use original custom fallback definitions.
- External assets are not bundled due unclear redistribution permission; they require local
  downloads and an external datapack. Some Bloxelizer exports did not complete in Chrome.
- The full player market/regional/warfare dedicated scenario ran before final asset/NPC/ammo edits;
  final-version physical `AMMO_CONSUMED` capture is unit-tested only.
- Superb Warfare turret AI still prioritizes vanilla hostile mobs over NPC targets; New Frontiers
  supplies diplomatic teams, friendly-fire guards and target validation rather than replacing SW AI.
- NPC victim/population updates and migration/founding use abstract persistent identities, never
  entity teleportation; old test saves may contain historical duplicate names from before the fix.
- No complete economic equilibrium, anti-inflation guarantee, GUI, official binary release or
  physical multimodal/Create automation is claimed. No offline progress or force-loading of
  settlement chunks is performed.

## Documentation

Tracked documentation starts at:
- [`docs/PROJECT_OVERVIEW.md`](docs/PROJECT_OVERVIEW.md)
- [`docs/ROADMAP.md`](docs/ROADMAP.md)
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- [`docs/PERSISTENCE_AND_SIMULATION.md`](docs/PERSISTENCE_AND_SIMULATION.md)
- [`docs/ECONOMY_AND_STOCK_LEDGER.md`](docs/ECONOMY_AND_STOCK_LEDGER.md)
- [`docs/SUPERB_WARFARE_RESEARCH.md`](docs/SUPERB_WARFARE_RESEARCH.md)
- [`docs/DEPENDENCY_MATRIX.md`](docs/DEPENDENCY_MATRIX.md)
- [`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md)
- [`docs/SETTLEMENT_GENERATION_2_4.md`](docs/SETTLEMENT_GENERATION_2_4.md)
- [`docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`](docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md)
- [`docs/SETTLEMENT_GENERATION_2_5.md`](docs/SETTLEMENT_GENERATION_2_5.md)
- [`docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md`](docs/research/SETTLEMENT_GENERATION_2_5_EXTERNAL_RESEARCH.md)
- Historical phase reports under `docs/PHASE*.md` and `docs/phases/PHASE_10_*.md`

Phase 11 detailed local-only material (ignored by Git, retained in the working directory):
- `docs/phases/PHASE_11_PLAN.md`, `PHASE_11_IMPLEMENTATION.md`, `PHASE_11_TEST_EVIDENCE.md`,
  `PHASE_11_LIMITATIONS.md`, `PHASE_11_REPORT.md`
- `docs/assets/BUILDING_ASSET_CATALOG.md`, `docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md`
- `docs/evidence/phase11_*` logs/transcripts
- Local downloaded/converted schematics under `run/external_schematics/`
- Phase 12 local-only reports/evidence (ignored by Git): `docs/phases/PHASE_12_*`,
  `docs/evidence/phase12_*`

## Generation 3.1 autonomous vehicle gunner, driving and navigation closure

- **Autonomous AI vehicle gunner** implemented on real Superb Warfare 0.8.9.2 vehicles with a separate native
  weapon station (e.g. `superbwarfare:bmp_2`: driver seat 0, gunner station seat 1 `MG1`).
  `SuperbWarfareAdapter`/`ReflectiveSuperbWarfareAdapter` expose native station seat/weapon, synched AI
  target UUID, aim alignment, `GunData.canShoot` readiness and `VehicleEntity.vehicleShoot`;
  `FactionWarfareService.updateVehicleGunners` (driven by `VehicleGunnerTicker` every 5 ticks, at most 4
  formation vehicles per pass) seats a real formation NPC gunner in the native gunner seat, selects from
  bounded deterministic hostile formation contacts, rejects friendly/neutral/dead/invalid/unloaded targets,
  enforces gunner-eye LOS and the inclusive 100-block pre-fire distance gate (gunner eye to target body
  center; 100 allowed, >100 rejected), requires native readiness and aim alignment, then lets Superb
  Warfare's own Mob AI firing loop consume native ammunition, spawn real projectiles and damage the target.
  Manual/direct native `vehicleShoot` fire is not blocked by the AI gate. Seated passengers no longer run
  independent target acquisition; rider/hulls cleanup clears targets and dismounts crew on disband/death/
  destruction/decommission/formation inactivity.
- **Dedicated-server runtime verification on final code HEAD `f2c6397`** (isolated disposable worlds, real
  Create 6.0.10 + Kotlin for Forge 5.13.0 + Superb Warfare 0.8.9.2, RCON 25575): TA-GUNNER **38/38**
  (runtime range phases 50/99/99.9999 allowed, 100.02/101/120 rejected; exact 100.0 inclusive boundary unit-tested; 99→120→99 resume; friendly/neutral/dead/LOS
  filtering; real native ammo use and target health loss at every allowed distance; manual direct native
  burst at 120 consumes ammo, damages target and leaves AI request count unchanged; disband releases crew);
  TA-GUNNER-RESTART prepare **7/7** + verify **8/8** (save/stop/restart on same world: crew seats and records
  persist, ammo exact before resumed firing with no duplicates, observer re-detects target and AI resumes
  native ammo consumption and damage, then cleanup); TA-FIRE **20/20**, TA-SCHED **27/27**, TA-VEH **13/13**,
  TA-NAV **7/7**.
- **Automated suites:** JUnit **958/958** (0 failures/errors/skipped), GameTests **93/93** required passed in a
  fresh isolated GameTestServer worktree (including native `bmp_2` station fire/ammo/damage and gunner crew
  lifecycle cleanup tests in isolated batch `vehicle_gunner`), `test build validateReleaseLicensing` successful
  (dev/release licensing 0 errors / 0 warnings). JAR: `build/libs/newfrontiers-0.1.0.jar`, 3,521,578 bytes,
  1,087 entries, SHA-256 `1E9EE7679B9406860D157CD2F7B573B8C5E08EEDE1BB54563946F5C24C22B38F`.
- **Evidence:** `build/runtime-evidence/generation_3_1_autonomous_vehicle_gunner/` (results, logs, status
  transcripts, Non-Execution Register). Older mission log entries above remain historical records; where they
  said no AI vehicle gunner existed or counts were 955/90, this section supersedes them.
- **Pre-fire enforcement:** `NpcEntity.getTarget()` dynamically revalidates managed gunner authorization, target
  life/loading/hostility, inclusive 100-block range and gunner-eye LOS on every native Superb Warfare AI tick
  (native `canShoot` and <4° aim remain native per-shot checks), removing the former up-to-4-tick stale-target
  window; a dedicated dynamic-gate GameTest verifies immediate null on out-of-range/dead reads.
- **Limitations / not executed:** no integrated multiplayer or long scale soak for the gunner path; dedicated
  server scenarios use disposable worlds and test-only RCON commands; AI gunner selection is constrained to
  hostile NPC contacts (players/friendly/neutral are not AI-gunner targets); vehicle-mounted range uses the
  gunner eye→target body-center convention; MG belt stations use native backup/container ammo rather than a
  magazine reload cycle (native `GunData.canShoot`/heat/ammo still governs); production saves untouched.

## License

New Frontiers uses a split copyleft policy for original project materials:

- **Source code — GPL-3.0-or-later.** Original New Frontiers source code, tests, build scripts and
  project-authored functional software/data are licensed under the **GNU General Public License
  v3.0 or later** (`SPDX-License-Identifier: GPL-3.0-or-later`). The full official GPL-3.0 text and
  project notice are in the root [`LICENSE`](LICENSE) file and
  [`LICENSES/GPL-3.0-or-later.txt`](LICENSES/GPL-3.0-or-later.txt).
- **Original creative assets — CC-BY-SA-4.0.** Original project-owned creative assets, including
  original building schematics and structure templates (and original artwork/models/textures if
  added later), are licensed under the **Creative Commons Attribution-ShareAlike 4.0 International**
  license (`SPDX-License-Identifier: CC-BY-SA-4.0`). See [`LICENSE-ASSETS`](LICENSE-ASSETS) and
  [`docs/licensing/ASSET_ATTRIBUTION.md`](docs/licensing/ASSET_ATTRIBUTION.md) for the coverage
  notice, attribution/ShareAlike obligations and full legal code.

### What this means for users, forks and distributors

- **Distributed forks and derivative modifications must comply with the applicable copyleft
  licenses.** Distributed modified GPL-covered software must remain under GPL-3.0-or-later (or a
  GPL-compatible copyleft license), preserve notices, mark changes and provide the corresponding
  source as required by GPL-3.0-or-later. Adapted CC-BY-SA-4.0 creative assets must preserve
  attribution, indicate changes and be shared under CC-BY-SA-4.0 or a compatible license.
- **Private modifications that are not distributed** do not trigger the GPL source-distribution
  obligations. The GPL is not a non-commercial license and does not prohibit all commercial or
  independent closed-source activity; **commercial redistribution is permitted** under the
  applicable license conditions, including the same source/notice/copyleft obligations for
  distributed covered derivative software.
- **No endorsement of unofficial builds.** The project owner does not endorse unofficial forks or
  third-party builds, and community builds must not be represented as official New Frontiers
  releases. The project owner does not plan to publish official compiled `.jar` releases or
  maintain an official binary distribution channel.
- **Third-party materials retain their own licenses.** Minecraft, NeoForge, Create, Superb Warfare,
  Kotlin for Forge, Gradle wrapper, NeoForged MDK template files, JUnit and other upstream
  components/assets are **not** relicensed under New Frontiers' GPL/CC licenses. See
  [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), [`NOTICE`](NOTICE) and
  [`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md).
- **Unresolved-redistribution materials are excluded from public distributions.** External
  schematics/assets with unclear permission (for example the local-only Bread Farm research download
  and Phase 11 external schematic research) are quarantined outside Git and public builds. The
  project JAR includes the applicable license and notice files but no third-party mod JARs or
  externally sourced assets.

Source files and metadata use SPDX headers and [`REUSE.toml`](REUSE.toml) for formats that cannot
carry comments. `gradlew`/`gradlew.bat` are Gradle wrapper files under Apache-2.0;
`TEMPLATE_LICENSE.txt` is the preserved NeoForged MDK template MIT notice. The previous MIT project
policy is historical and recorded in [`docs/audits/LICENSE_MIGRATION_AUDIT.md`](docs/audits/LICENSE_MIGRATION_AUDIT.md).

## Settlement Generation 2.6 armory extension

Generation 2.6 adds `com.newfrontiers.armory` (`ArmoryService`, `SuperbWarfareGunBridge`,
`ArmoryLoadoutPolicy`, `ArmoryCatalog`, `NpcRole`, `ArmoryRecords`), physical faction warehouse
stock and treasury-funded procurement, era/role loadouts, native Superb Warfare 0.8.9.2 firearm
operation for non-player NPCs, hostile-mob NPC targeting (`HostileMobNpcTargetGoal`), exact-once
death recovery/ammo drops/personal-purse loot, schema-15 additive persistence and
`/newfrontiers armory` diagnostics. Superb Warfare is now a mandatory runtime dependency. See
`docs/SETTLEMENT_GENERATION_2_6.md` and `docs/research/SETTLEMENT_GENERATION_2_6_SUPERBWARFARE_RESEARCH.md`.
