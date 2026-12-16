# Settlement Generation 2.4 - Settlement Protection, Extinction Lifecycle, Conquest Transfer & Optional WorldEdit Adapter

**Status:** COMPLETE for the 2.4 mission scope, with explicit deferred scope noted below.
Detailed local evidence (worlds, logs, reports, screenshots and external research sandbox) is
retained under ignored `run/asset_pipeline/settlement_generation_2_4/`.

Generation 2 default creation remains the default path (`generationPath=GEN2_DEFAULT`), the default
34-structure footprint/capacity contract, catalogue ordering and material-accounting rules are
unchanged. World persistence advances additively from schema 12 to **schema 13** with a real
`migrateV12ToV13` migration. No external mod is a build/runtime dependency and no third-party code
or assets are bundled in the New Frontiers JAR.

## 1. Core server-authoritative settlement protection

New package `com.newfrontiers.protection`:

- `ProtectionService` builds a chunk-indexed claim map from active settlement lifecycle records,
  `TerritoryPlan` polygons, persisted blueprint envelope polygons, building/project/farm/warehouse
  bounds and warehouse container cells. Footpath points owned by active settlements are also
  indexed. `claimAt(ResourceKey<Level>, BlockPos)` and `claimAt(Level, BlockPos)` provide bounded
  per-chunk lookup; surface/environmental queries use the same index. The index refreshes when
  `NewFrontiersWorldData.protectionRevision()` changes (settlement creation/deletion, building/
  project/farm/warehouse changes, territory changes and lifecycle transitions).
- Authorization: the settlement lifecycle owner, known same-bloc faction members via
  `FactionCombatRuntime.blocOfPlayerAssetOwner`, and administrators with permission level >=2 plus
  the explicit persisted `newfrontiers protection bypass <player> true` flag. Ordinary operators
  without the explicit bypass are blocked. WorldEdit console actors with administrative permission
  are allowed as administrative actors; every bypass is counted/logged.
- `ProtectionEvents` wires native NeoForge guards for breaking, placement (including a
  `RightClickBlock` adjacent-target guard for `BlockItem` with `InteractionResult.FAIL` and
  inventory resync), container/building interaction, entity attack/interaction, explosions
  (`ExplosionEvent.Start`/`Detonate`), piston movement, lava entering claims (`FluidTags.LAVA`;
  water flow/farm operation remains allowed), farmland trampling, tool modification and
  world-mutating commands (`setblock`/`fill`/`clone`/`place`). Failed placement does not consume
  the client's item stack.
- Unprotected terrain remains editable: `claimAt` empty means normal vanilla/Create behavior.
- Commands: `newfrontiers protection status`, `inspect <settlement>`, `claim <x> <z>`, and
  `bypass <player> <true|false>` (permission level 2; bypass flag persisted and auditable).

## 2. Authoritative population extinction lifecycle

New package `com.newfrontiers.lifecycle`:

- `SettlementLifecycleRecord` states: `ACTIVE`, `UNDER_ATTACK`, `DESTROYED`.
  Authoritative population uses persisted `NpcRecord` identities and their `lifeState`, never
  loaded entity counts or chunk loading. Settlement aggregate `population` is synchronized from
  living persisted identities by `NpcService`/world-data updates.
- New settlements persist a durable `Founder` NPC identity. `migrateV12ToV13` creates deterministic
  legacy `NpcRecord` identities for existing settlements with persisted population using
  `UUID.nameUUIDFromBytes("newfrontiers:legacy-resident:"+settlementId+":"+ordinal)`, so legacy
  settlements remain loadable and maintain population semantics.
- Living > 0 keeps a settlement active; zero living is not enough on its own. Malformed/quarantined
  NPC records with matching raw `settlementId` block extinction (`hasQuarantinedNpcForSettlement`);
  unloaded chunks/entities, partial kills and restarts never release claims.
- `SettlementLifecycleService` runs a bounded scheduled reconcile (`lifecycle:reconcile`, every 20
  ticks, max 24 settlements / 12 transactions per pass); `SettlementService`/`NpcService` request
  targeted reconciliation on authoritative changes. Commands:
  `newfrontiers lifecycle status|inspect|population|reconcile|transactions|transaction|history|
  force-extinct|advance|setstop|supply`.

## 3. Durable destruction, territory release and exact-once conquest transfer

Destruction transaction states progress durably:
`ELIGIBLE -> PREPARED -> SETTLEMENT_FINALIZED -> TERRITORY_RELEASED -> BALANCE_TRANSFERRED ->
COMPLETED`.

- Transaction ID is deterministic: `UUID.nameUUIDFromBytes("newfrontiers:destruction:"+settlementId)`.
  Idempotency keys are `destruction:<settlementId>` with debit reference
  `destruction:<txId>:debit` and credit reference `destruction:<txId>:credit`. Progress is stored
  in `destructionTransactions` and survives pause/restart at every boundary.
- On finalization open tariff reservations for the destroyed payer settlement are explicitly
  released with audit detail; the source economy's transferable `currencyBalance` is transferred
  once. Historical settlement records/buildings/projects are retained; active settlement listings
  exclude destroyed records; active claims/territory/warehouse/perimeter/footpath membership are
  released; physical blocks are never auto-deleted.
- Recipient resolution from persisted `AttackContribution` records generated on observed lethal
  `LivingDeathEvent` damage sources: one distinct player -> `PLAYER` wallet (`player:<uuid>`);
  multiple same-faction players or an NPC/faction attacker -> `FACTION_ESTATE` (`faction:<bloc>`);
  multiple different-faction/unaffiliated attackers or no attribution -> `NEUTRAL_ESTATE`
  (`neutral:unattributed`). `ConquestEstateAccount` is a bounded (64 transactions) durable
  journaled estate included in `totalCurrencySupply()`, conserving total currency across exact-once
  transfers. Duplicate reconcile/replay attempts are no-ops.

## 4. Optional WorldEdit adapter (absent-safe, reflection-only)

`com.newfrontiers.protection.WorldEditAdapter` is optional and reflection-only:

- Supported API is exactly verified **WorldEdit 7.3.8** NeoForge 1.21.1
  (`com.sk89q.worldedit.event.extent.EditSessionEvent`/`Extent`, `WorldEdit.getEventBus()`,
  `MethodEventHandler`, `EventHandler.Priority.VERY_EARLY`). Version detection uses `ModList`; absent
  -> `ABSENT` with core protection active; unsupported version -> `UNSUPPORTED_VERSION`, not
  registered; API/init failure -> `INIT_FAILED`, fail-safe. The platform never requires WorldEdit
  at compile time or runtime.
- Registration subscribes a `MethodEventHandler` to the WorldEdit event bus and wraps the
  `Extent` at `BEFORE_CHANGE` with a `java.lang.reflect.Proxy`. Mutating calls (`setBlock`,
  `setBiome`, `createEntity`, `clearContainerBlockContents`, `simulateBlockMine`, `dropItem`) are
  checked per position against the authoritative `ProtectionService` before dispatch; unauthorized
  calls return false/default and increment blocked counters/log; authorized admin/console calls are
  allowed and audited. Actor identity is resolved through public WorldEdit interfaces
  (`Actor`/`Identifiable`/`Subject`) because concrete actors may be package-private `PlayerProxy`
  instances across module boundaries.
- Commands expose `worldEdit=[status=... blockedEdits=... allowedAdminEdits=... detail=...]` via
  `newfrontiers protection status`.
- Research/sandbox provenance is in
  `docs/research/SETTLEMENT_GENERATION_2_4_EXTERNAL_RESEARCH.md`; sandbox jars and source notes
  remain under ignored `run/asset_pipeline/settlement_generation_2_4/external_research/`.

## 5. Schema 13 persistence and migration

`NewFrontiersWorldData` schema 13 adds additive stores: `settlementLifecycles`,
`destructionTransactions`, `settlementDestructionHistory`, `conquestEstates`,
`protectionBypasses` and `attackContributions`. Missing tags load empty; malformed records are
quarantined with reasons. Schema-12 worlds are upgraded by the real `migrateV12ToV13` migration
(creating legacy NPC identities/lifecycles) with backup-before-write safeguards. Schema >13 remains
read-only/preserved. `SettlementLifecycleService.totalCurrencySupply()` spans treasuries, player
wallets and conquest estates.

## 6. Acceptance and verification

- **Unit/GameTests/build:** final full build passes **579/579 JUnit tests** (including 9 new 2.4
  tests covering lifecycle, attribution, migration, quarantine blocking, protection authorization,
  claim boundary/release and WorldEdit version/init-failure gating), **46/46 required GameTests**,
  dev and release license validation (0 errors/0 warnings), and JAR inspection (no WorldEdit classes
  or bundled external jars). See `logs/tests_full_final.log`, `logs/build_final.log` and
  `reports/validation/verification_summary.json`.
- **Scenario A (NF_Settlement_Gen24_Acceptance):** normal settlement/sitework/barn+warehouse/
  production build; 196 indexed claim entries; real-client unauthorized break/container/place
  blocked; cobblestone inventory remained 16 after failed placement with resync; TNT did not alter
  protected chest/dirt; admin bypass break allowed only with op + explicit bypass; saved-Anvil
  audit confirms protected chest/dirt, production area, center and warehouse container persisted.
  Screenshots in `reports/screenshots/a_*.png`; audit in
  `reports/validation/scenario_a_protection_audit.json`.
- **Scenario B/C/D/F (NF_Settlement_Gen24_Lifecycle):** persisted identity population, one death
  keeping settlement active, forced unloading + clean restart not releasing claims, genuine
  extinction after last `/damage ... player_attack by Dev` producing one COMPLETED transaction
  credited to Dev's wallet with conserved total supply and idempotent re-reconcile; environmental/
  unattributed extinctions routed to neutral estate; injected malformed/quarantined NPC in
  `Gen24_Corrupt` blocked extinction even after force-extinct (`state=ACTIVE`, `unresolved=1`, no
  transaction/history); NBT audit schema 13 preserved 13 settlements/10 transactions/10 histories/
  1 neutral estate/1 rejected record. See `reports/validation/scenario_bcdf_lifecycle_audit.json`
  and `logs/lifecycle_acceptance.log`. Multi-player same-faction/faction-estate live client death
  attribution was not separately exercised with multiple accounts (covered by JUnit only).
- **Scenario E (real dedicated-server restarts at every boundary):** fresh settlements
  `Gen24_E_eligible/prepared/settlement_finalized/territory_released/balance_transferred` were
  force-extinct with `pauseAfterState` at each of the five boundaries; server stop/relaunch resumed
  the exact persisted state, then clearing pause and advancing completed exactly once. Supply and
  wallet totals conserved/credited once across each restart; wallet grew 10,000 per completed
  transfer while total supply remained conserved. Evidence:
  `reports/validation/scenario_e_restart_recovery.json` and `scenario_e_state.json`.
- **Scenario G (optional WorldEdit 7.3.8 sandbox, NF_Settlement_Gen24_WorldEdit):** adapter
  registered `ACTIVE` via EditSessionEvent/Extent. Unauthorized op-enabled player without New
  Frontiers bypass: `//set stone` on protected selection reported 0 blocks affected, backend
  `blockedEdits=4`, protected cells unchanged. Authorized admin with persisted bypass: 4 blocks
  affected, `allowedAdminEdits=4`, `bypassActions=4`, Anvil confirmed stone. Unprotected terrain edit
  succeeded with bypass off and counters unchanged. Console RCON admin edit succeeded through the
  console administrative path; final patched audit counters were rechecked in the final rebuild.
  Absent/unsupported/init-failed cases are unit-tested (`ABSENT`, `UNSUPPORTED_VERSION`,
  `INIT_FAILED`). See `reports/validation/worldedit_runtime_matrix.json`.
- **Performance/persistence evidence:** bounded per-chunk protection lookup and `O(claims in
  chunk)` guard, bounded lifecycle scheduler passes (24 settlements/12 transactions), max 64-entry
  conquest estates, bounded 9 new JUnit tests (~0.03 s total in XML), and restart persistence across
  Scenarios B/E. See `reports/validation/performance_profile.json`.

## 7. Explicit limitations / deferred scope

- **High-bank cliff-height bridge hardening remains NOT VERIFIED / deferred.** No bridge/walkability
  code was changed in 2.4; existing 2.3 dry/supported/walkable bridge guarantees and tests are
  unchanged. High-bank bridge adaptation is not claimed.
- Live WorldEdit checks used one active version (7.3.8) with single-account player and console
  actors; absent/unsupported/init-failed were unit-tested rather than launching modified version
  jars. Undo/redo and complex multi-region WorldEdit commands were not separately scripted live;
  protection is enforced by the `EditSessionEvent` extent guard per block and covered by unit claim
  boundary tests plus the verified blocked/allowed counts.
- Multi-player live client attribution (same-faction multi-player or NPC/faction attacker live
  death) was not exercised with multiple client accounts; deterministic attribution logic is
  covered by `SettlementLifecycleServiceTest`.
- Scenario A did not rebuild all 30 main residential/civic plots in the 2.4 acceptance world (the
  same scope boundary as the 2.3 acceptance; default catalogue/capacity unchanged).
- `Gen24_Conquest3` extinction occurred at a coordinate overlapped by later settlements; claim
  release semantics are verified by `ProtectionAndWorldEditTest` and active listing exclusion.
- Generation 2.5 (authoritative territory/markers and optional Xaero client-side map/minimap
  visibility) has since been completed in a separate mission; see `docs/SETTLEMENT_GENERATION_2_5.md`.
