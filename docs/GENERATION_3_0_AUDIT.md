# Generation 3.0 Living Settlements & Economic Simulation — Read-Only Audit

Baseline: `main` at `1fd0b40b8f42aae879fdc73333fe60949682443b`
Schema: 21
Status: Stage A complete; implementation has not started.

This audit is based on source inspection, not documentation claims. Runtime behavior claims are marked as source-verified or suspected.

## 1. Executive summary

Generation 2.9 and 2.10 provide a substantial economic, production, warehouse, treasury, railway, and NPC foundation. Generation 3.0 should not replace those systems. It should connect them into a coherent settlement simulation.

The most important confirmed gap is that the physical and abstract economies are not unified:

- Physical farms move real `ItemStack`s between containers but never update `StockLedger`.
- Physical production sites credit abstract stock when delivered.
- Background production uses abstract stock and deletes abstract bread for consumption.
- Warehouses store only container positions, not measured stock.
- Regional growth and migration use abstract food stock.
- Item catalogue valuation is not connected to production, warehouses, or consumption.

The second major gap is population drift:

- `SettlementService.create` adds a founder directly through `data.addNpc`.
- `RegionalService.applyGrowth` increments population and adds an NPC directly.
- `RegionalService.transferOrCreateResident` and `transferOrCreateFounder` can create destination NPCs without removing corresponding origin residents.
- These paths bypass `NpcService`, which is the only component that validates creation and reconciles population.

The third major gap is demand:

- Production sites have outputs, workers, capacities, storage, and receipts.
- `BackgroundSimulationService` can apply abstract production rules.
- There is no settlement-level demand model connecting housing, population, shortages, reserve targets, production priorities, prices, trade, or development.

The fourth major gap is transport:

- Railway cargo can observe real Create packages and delivery state.
- Cargo is not automatically unloaded into destination warehouses.
- Railway incidents and maintenance are monitored, but their economic consequences are not yet propagated into production, prices, or trade.

## 2. Existing capabilities suitable for reuse

### 2.1 Settlement and NPC systems

- `SettlementService` owns settlement identity, ownership, culture, location, lifecycle, and generation. It registers settlements through `data.add` and adds a founder through `data.addNpc`.
- `NpcService` is the authoritative NPC identity and entity-link service. It validates creation, links entities, discards orphaned entities, marks death, deletes settlement NPCs, and reconciles population.
- `SettlementLifecycleService` makes living NPC records authoritative for extinction and reconciliation.
- `DailyLifeService` runs bounded scheduled passes over NPCs, assigns worksites and beds, and enforces worksite capacity.
- `NpcRecord` persists identity, settlement, profession, dimension, home position, needs, life state, and entity link. It tolerates missing fields for compatibility.
- `NpcEntity` stores only the NPC id in NBT and intentionally does not duplicate armory inventory.

### 2.2 Economic and production systems

- `StockLedger` is the authoritative integer abstract stock ledger with balances, reservations, and transaction ids.
- `SettlementEconomy` wraps a ledger, production rules, currency balance, and transaction journal.
- `EconomyService` exposes direct ledger mutation and marks world data dirty.
- `TreasuryOperations` provides currency movement, reservation-aware debits, deterministic references, and durable receipts.
- `ProductionRule` defines inputs, outputs, interval, and enabled state.
- `ProductionEngine` applies one production transaction.
- `BackgroundSimulationService` schedules one abstract production cycle per rule per interval and emits production events.
- `ProductionDefinition` and `ProductionSiteRecord` define physical/abstract production sites, workers, outputs, capacities, storage, and ownership revisions.
- `ProductionSiteService` runs bounded passes, reconciles workforce, processes daily production, delivers to settlement stock through deterministic transaction ids, records receipts, and compacts receipts.
- `CentralWarehouse` persists one logical warehouse per settlement with up to 32 container positions and lifecycle status.
- `WarehouseSupport` stages and activates warehouses and supplies construction materials.
- `FarmRecord` and `FarmService` monitor real Create-powered physical farms and move real items to construction project storage.
- `PhysicalInventoryAdapter` is intentionally read-only and measures container contents.
- `ItemCatalogue`, `ItemValuator`, `CataloguePricing`, `RecipeValuator`, and `ReflectiveRecipeAdapter` classify and price items and recipes.
- `MarketService` handles physical market offers and finished-item purchases, debiting treasury and delivering physical items.

### 2.3 Logistics and railway systems

- `CargoManifest` tracks requested, reserved, loaded, and delivered quantities.
- `RailwayTariffService` reserves currency before dispatch and settles based on physically delivered quantity.
- `RailwayFundingService` reserves construction resources from settlement stock using reserved stock primitives.
- `CaravanService` moves abstract stock between settlements with deterministic dispatch, arrival, and refund transaction ids.
- `RailwayService` starts and schedules all railway subsystems.
- `RailwayCargoService` stages real Create packages, observes physical package movement, and verifies delivery.
- `RailwayDispatchService` validates route, train, graph reachability, infrastructure safety, and physical load before dispatch.
- `RailwayInfrastructureService` monitors real Create station, track, bridge, junction, and facility state without force-loading.
- `RailwayMaintenanceService` plans material-backed repair projects using real warehouse materials.
- `RailwaySecurityService` manages real NPC patrol assignments and hostile incident observation.
- `RailwayStationVisitService` records real station arrivals and departures.
- Map synchronization is server-authoritative with ACK, retry, cooldown, and bounded sends.

### 2.4 Persistence and performance systems

- Schema 21 is current. Migration framework supports chained migrations from v1 to v21.
- Load is fail-closed: future schema, malformed records, or unsupported data results in read-only mode with original tag preservation.
- `OperationReceipt` provides durable idempotency keys.
- `SettlementDataException` and quarantine records preserve malformed data instead of discarding it.
- `SimulationScheduler` provides priority-queue scheduling with per-tick budgets, task caps, metrics, and bounded passes.
- `DailyLifeService` uses fair round-robin cursors and bounded NPC processing.
- `MapSyncTracker` and `CartographyService` provide server-authoritative snapshots, deltas, ACK handling, retry cooldowns, and bounded sends.

## 3. Settlement architecture findings

### 3.1 Settlement identity and ownership

Settlements are persisted in `NewFrontiersWorldData` and identified by UUID. They carry culture, faction/bloc, dimension, origin, stage, population, and lifecycle state.

Settlement ownership is tied to faction bloc ids. Capture and deletion already exist as lifecycle concepts. Settlement deletion removes NPCs and cleans linked records through `NpcService.cleanupNpcRecords`.

Risk: population is stored both as `SettlementRecord.population` and as actual `NpcRecord`s. The code reconciles this in some places, but not all.

### 3.2 Settlement creation

`SettlementService.create` creates a settlement and adds a founder directly through `data.addNpc`. It sets population to `INITIAL_POPULATION = 1` and does not route creation through `NpcService`.

This works for a clean single-founder creation, but it bypasses validation and population sync. If creation partially fails, there is no rollback.

### 3.3 Settlement capacity and building limits

Existing generation rules include:
- One resource warehouse per settlement.
- Central warehouse is the first major building.
- Maximum 30 ordinary settlement buildings plus 3 Create production plots, unless audited configuration supersedes this.
- Organic settlement footprint.
- Doors face roads.
- Roads adapt to terrain.
- Bridges connect valid endpoints.
- Walls avoid large water bodies where possible.

These rules must remain intact. Generation 3.0 development must not bypass them.

### 3.4 Population representation

There are four population concepts that must remain distinct:
1. Actual living `NpcEntity` projections.
2. Persistent `NpcRecord` residents.
3. Settlement cached population.
4. Available, assigned, and unavailable workforce.

`NpcService.residentPopulation` already excludes escorts and dead NPCs. `SettlementLifecycleService.reconcile` makes living records authoritative during extinction checks.

Risk: regional growth, migration, and founding can create or move records without removing origin records, causing population drift.

## 4. Population and workforce findings

### 4.1 Profession and work assignment

Profession is a free-form normalized string. `NpcRole` derives role from profession or armory loadout. Work assignment is stored in `DailyScheduleRecord` as `worksiteId` and `worksitePos`. Production sites maintain separate `workerNpcIds`.

This split means a worker can be assigned in one subsystem but not recognized by another. Gen 3.0 needs a single work assignment owner.

### 4.2 Housing and beds

`DailyLifeService` searches completed buildings for beds and reserves them. It releases reservations when owners are dead or removed. Capacity is eventually consistent because only 32 NPCs are processed per pass.

Risk: an alive NPC whose home or settlement changes can retain a bed reservation until a later pass. This can temporarily block housing capacity.

### 4.3 Worksite capacity

`DailyLifeService.enforceWorksiteCapacity` and `withinWorksiteCapacity` implement deterministic slot ranking. However, capacity is checked incrementally while only a bounded number of NPCs are processed per pass.

Risk: temporary over-assignment can occur when more than the per-pass NPC limit competes for a low-capacity worksite.

### 4.4 Automatic spawning and recovery

There is no automatic spawn when an alive unlinked record's home chunk becomes loaded. Saved entities are recovered on join, and dead records are cleaned lazily.

Risk: after unload, an alive record may remain without a physical entity until manual spawn or chunk reload. Gen 3.0 population counts must not treat this as death.

### 4.5 Needs and consumption

`NpcNeed` currently has only `FOOD` and `REST`. Needs decay by tick delta, but no automatic food consumption by NPCs is visible. Food is used as a settlement-level stock threshold for growth.

Risk: food is not currently an economically meaningful per-settlement consumption resource.

## 5. Economic architecture findings

### 5.1 Abstract stock ledger

`StockLedger` is authoritative for abstract item stock. It supports balances, reservations, and transaction ids. Transaction history is bounded to 256 ids.

Risk: if a transaction id is evicted, a replay can apply the same movement twice. Durable `OperationReceipt`s partially compensate for production delivery and caravans, but ledger-level idempotency is not durable beyond 256 ids.

### 5.2 Settlement economy

`SettlementEconomy` wraps one ledger, production rules, currency balance, and a 64-entry currency journal. Default treasury is 10,000 credits.

Risk: the currency journal is bounded and can evict older entries. Treasury conservation depends on operation receipts and deterministic references.

### 5.3 Physical farms

`FarmService` monitors Create-powered farms and moves real items to construction project storage. It does not credit abstract stock. `PhysicalInventoryAdapter` is read-only.

Risk: physical farm output cannot currently influence settlement demand, growth, trade, or production.

### 5.4 Production sites

`ProductionDefinition` and `ProductionSiteRecord` provide a rich production model with workers, outputs, storage, capacities, multipliers, gem rolls, and ownership transfer. `ProductionSiteService` performs bounded passes, workforce reconciliation, daily production, delivery, and receipt compaction.

Delivery credits abstract stock from site inventory and clears site inventory after economy update. Rollback is in-memory only; there is no transactional store boundary.

Risk: a crash between economy update, site update, and receipt recording can leave inconsistent state.

### 5.5 Warehouses

`CentralWarehouse` stores container positions and lifecycle status. It does not measure or store stock quantities.

Risk: warehouse stock cannot be used for demand, pricing, or trade without a physical inventory measurement layer.

### 5.6 Treasury and pricing

`TreasuryOperations` is reservation-aware and durable. Item catalogue valuation exists but is not wired into production delivery, farms, warehouses, or consumption.

Risk: dynamic pricing and demand signals cannot be implemented without connecting catalogue valuation to stock and demand.

### 5.7 Caravans

`CaravanService` moves abstract stock between settlements with deterministic transaction ids and recovery targets. Dispatch debits origin, arrival credits destination, and refund credits origin.

Risk: dispatch persistence failure is handled by a separate rollback credit, which is not guarded by a durable receipt before the first write.

## 6. Railway and logistics findings

### 6.1 Real Create integration

Create is a required runtime dependency but is not on the compile classpath. All access is through `CreateRailwayAdapterImpl`, which reflectively targets Create 6.0.10 internals.

Railway domain services use real station, train, track, schedule, package, and graph state. No virtual trains or train movement simulation exists.

### 6.2 Cargo and delivery

Cargo staging requires a loaded source package port. It creates a real Create package with a destination address and order id, inserts it into a source port, and rolls back on failure.

Polling observes source ports, train packages, and destination ports. Unloaded ports defer and never imply loss.

Destination observation can mark `DELIVERED` or `PARTIALLY_DELIVERED`. The physical package remains in the destination port; automatic unloading into destination containers is not implemented.

### 6.3 Infrastructure and maintenance

Infrastructure monitoring never force-loads. Unloaded required positions become `UNKNOWN`, not `DAMAGED`.

Track and bridge repair is material-backed and uses real warehouse materials. Station repair is `MANUAL_REQUIRED` because replacing a Create station block creates a new edge-point UUID. Curve and tunnel repair are deferred.

### 6.4 Railway safety and dispatch

Dispatch requires an available train, no active assignment, a conductor, physical presence at source, live graph reachability, and infrastructure safety. It installs a one-destination Create schedule and verifies physical load before marking `IN_TRANSIT`.

Unloaded infrastructure restricts dispatch and transport. Incidents are deduplicated and never trimmed while open.

## 7. Persistence and migration findings

- Current schema is 21.
- Migration framework is chained and fail-closed.
- Load preserves original tag for future or unsupported schemas.
- Malformed records are quarantined.
- Caps and retention are explicit for many stores.
- `OperationReceipt` is durable and never evicted.
- `EconomyQuarantine` and `rejected` lists do not have shown caps.
- Migration backup occurs after in-memory migration, which can reduce recovery fidelity for protected worlds.

Generation 3.0 must add schema 22 with a real migration, additive where possible, and preserve schema 21 compatibility.

## 8. Performance and scheduling findings

- Background simulation uses bounded passes and fair scheduling.
- `DailyLifeService` sorts all NPCs and reservations each pass, which is O(N log N + B log B).
- `enforceWorksiteCapacity` scans all daily schedules each pass.
- `resolveWorkPosition` can scan large building footprints.
- Map synchronization uses bounded sends, ACK handling, retry cooldowns, and cursor rotation.
- Large-network railway metrics show low tick times, but Gen 3.0 must establish new baselines for economic state.

## 9. Multiplayer and authority findings

- Map state is server-authoritative.
- Client ACKs never lower the acknowledged revision.
- Client-reported revisions are capped to published revision.
- Economic mutations should follow the same server-only authority model.
- No client-authoritative economic transaction should be introduced.

## 10. Confirmed defects and risks

1. Physical and abstract economies are not unified.
2. Population mutations can bypass `NpcService` and cause drift.
3. Migration and founding can create orphaned entities and overcount origin populations.
4. Food identity is hardcoded and not catalogue-driven.
5. Production delivery has crash windows between economy, site, and receipt updates.
6. Caravan dispatch rollback is not receipt-guarded before first write.
7. Ledger transaction history is bounded and can lose idempotency.
8. Worksite capacity is only eventually consistent.
9. Bed reservations can remain stale for alive NPCs.
10. There is no automatic spawn for alive unlinked records on chunk load.
11. Warehouses do not measure or store stock.
12. Item catalogue valuation is not connected to stock, demand, prices, or trade.

## 11. Suspected defects requiring runtime reproduction

- Crash consistency of production delivery.
- Scheduler overlap and starvation under large population.
- Farm observation false negatives when output fluctuates.
- Create handler extraction correctness for combined handlers.
- Caravan arrival retry and duplicate credit.
- Population drift after failed `data.addNpc`.
- Worksite over-assignment under partial pass.
- Bed deadlock from stale alive-owner reservations.
- Orphaned entity after migration or founding.
- Protected-world migration correctness.
- Process-kill mid-write crash injection.
- Xaero rendering of new markers.
- Live organic construction event behavior.
- Automated station rebuild and curve/tunnel repair behavior.

## 12. Recommended Gen 3.0 architecture

### 12.1 Population and workforce

- Route all population mutations through `NpcService` or a shared transactional helper.
- Keep actual entities, persistent records, cached population, and workforce as distinct concepts.
- Add `availableWorkforce`, `assignedWorkforce`, and `unavailableWorkforce` helpers.
- Add bounded chunk-load reconciliation for alive unlinked records.
- Preserve population reconciliation during capture, deletion, death, migration, and unload.

### 12.2 Housing

- Use completed building bed discovery and existing housing capacity.
- Add explicit housing capacity metadata if needed, with backward-compatible defaults.
- Prevent duplicate bed reservations and stale reservations through pass-level cleanup.
- Do not infer housing capacity from arbitrary building dimensions without validation.

### 12.3 Needs and consumption

- Keep needs aggregated at settlement level by default.
- Add food demand based on population and reserve targets.
- Use catalogue-driven food classification instead of hardcoded ids.
- Consume abstract stock through deterministic transaction ids and operation receipts.
- Do not silently delete inventory.

### 12.4 Economic state

- Reuse `SettlementEconomy`, `StockLedger`, `TreasuryOperations`, and operation receipts.
- Add demand signals, reserve targets, shortages, surpluses, and economic health.
- Connect item catalogue valuation to stock and demand.
- Preserve existing treasury and ledger invariants.
- Use hysteresis or stable evaluation windows to prevent oscillation.

### 12.5 Production

- Reuse Generation 2.9 production definitions, sites, workers, warehouses, and scheduler.
- Add demand-driven priorities without scanning the full catalogue every tick.
- Use bounded scheduler batches and fairness cursors.
- Preserve production stability with minimum operating periods or hysteresis.

### 12.6 Trade

- Reuse `CaravanService` and railway cargo infrastructure.
- Implement a verifiable trade lifecycle: `PROPOSED -> RESERVED -> IN_TRANSIT -> DELIVERED`.
- Validate treasury, warehouse reservations, source, destination, and transport.
- Prevent duplicate delivery, duplicate payment, lost goods, and stale reservations.
- Use actual Create freight where feasible; do not fake delivery.

### 12.7 Railway integration

- Use real Create trains, stations, tracks, schedules, and packages.
- Observe package delivery before acknowledging logistics delivery.
- Recognize infrastructure disruption without force-loading.
- Keep station rebuild, curve, and tunnel repair as manual or explicitly documented limitations unless a safe protocol is implemented.

### 12.8 Settlement development

- Reuse construction executor and material reservation systems.
- Require real materials, real warehouse stock, and real treasury.
- Respect existing building, layout, terrain, road, bridge, wall, and warehouse rules.
- Prevent free construction, overwriting player structures, and unloaded-chunk construction.
- Use economic justification and bounded development queues.

### 12.9 Persistence

- Add schema 22 as an additive migration.
- Preserve schema 21 records.
- Add strict parsing, caps, retention, cleanup, and deletion handling.
- Use durable operation receipts for economic mutations.
- Test old-to-new migration with representative fixtures and interrupted migration.

### 12.10 Performance

- Use settlement-level bounded scheduling.
- Avoid full catalogue scans per settlement per tick.
- Avoid per-NPC economic decision loops.
- Maintain per-settlement indexes where needed.
- Establish new tick, scheduler, memory, persistence, and map synchronization baselines.

## 13. Implementation priorities

1. Centralize population mutations and workforce accounting.
2. Add settlement-level demand, consumption, and food classification.
3. Connect physical production and warehouses to abstract stock through a measured bridge.
4. Add demand-driven production priorities.
5. Implement bounded dynamic prices.
6. Implement verifiable inter-settlement trade lifecycle.
7. Integrate railway disruption into logistics.
8. Add economically justified settlement development.
9. Add economic health and map/client observability.
10. Add schema 22 migration and runtime verification.

## 14. Acceptance criteria for Stage B

Gen 3.0 may be implemented and marked complete only when:
- Population accounting is coherent and persistent.
- Housing and workforce capacity are enforced.
- Essential goods demand and consumption work.
- Production responds to real demand.
- Economic balances and transaction invariants are preserved.
- Dynamic prices are bounded and stable.
- Inter-settlement trade has a verifiable lifecycle.
- Logistics use actual supported infrastructure.
- Railway integration does not simulate fake trains or delivery.
- Settlement development uses real materials and the existing construction executor.
- Economic health is measurable and explainable.
- Persistence migration is safe and tested.
- Multiplayer synchronization is correct.
- Scale and performance tests pass.
- Existing Gen 2.9 and Gen 2.10 functionality remains intact.
- Independent QA finds no unresolved P0/P1/P2 findings.
- Build and licensing validation pass.
- Documentation and evidence are complete.
- A verified final backup bundle exists.

## 15. Out of scope

- Generation 3.1 faction warfare and military campaigns.
- Artillery systems.
- Military transport expansion.
- Full-scale faction warfare.
- Strategic military AI.
- New weapon production chains.
- Unrelated settlement-generation redesign.
- Unrelated railway refactoring.
- A replacement for Create's train simulation.
- A replacement for the Generation 2.9 economy.
