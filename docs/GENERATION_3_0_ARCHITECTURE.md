# Generation 3.0 Living Settlements & Economic Simulation — Architecture

Baseline: `main` at `1fd0b40b8f42aae879fdc73333fe60949682443b`
Audit: `docs/GENERATION_3_0_AUDIT.md`

## 1. Design principles

1. Do not replace Generation 2.9 production, warehouses, treasury, or item catalogue systems.
2. Do not replace Generation 2.10 railway, infrastructure, maintenance, or security systems.
3. Do not create virtual trains or fake physical delivery.
4. Keep Create as the sole physical train/station/track authority.
5. Keep all economic mutations server-authoritative.
6. Reuse existing durable receipts, quarantine, caps, and migration patterns.
7. Keep simulation bounded, scheduled, and fair.
8. Distinguish actual entities, persistent records, cached population, and workforce.
9. Make every new authoritative value have one owner.
10. Preserve existing Gen 2.9 and 2.10 accounting invariants.

## 2. Authoritative state ownership

| State | Owner | Notes |
|---|---|---|
| Settlement identity, ownership, lifecycle | `SettlementService` / `NewFrontiersWorldData` | Existing owner. |
| Actual NPC entity links | `NpcService` | Entity is projection, record is authoritative. |
| Persistent population and workforce | `NpcService` + `SettlementPopulationState` | Population mutations must route through `NpcService`. |
| Housing reservations | `DailyLifeService` | Bed reservation owner. |
| Abstract item stock | `StockLedger` inside `SettlementEconomy` | Existing owner. |
| Currency | `SettlementEconomy` | Existing owner. |
| Production sites and workers | `ProductionSiteService` | Existing owner. |
| Warehouses | `CentralWarehouse` + `WarehouseSupport` | Existing owner. |
| Production demand signals | `SettlementDemandService` | New Gen 3.0 owner. |
| Dynamic prices | `SettlementMarketPriceService` | New Gen 3.0 owner. |
| Trade lifecycle | `SettlementTradeService` | New Gen 3.0 owner. |
| Economic health | `SettlementEconomicHealthService` | New Gen 3.0 owner. |
| Settlement development queue | `SettlementDevelopmentService` | New Gen 3.0 owner. |
| Railway infrastructure and transport availability | `RailwayService` family | Existing owner. |
| Map presentation | `CartographyService` | Existing owner. |

## 3. New subsystems

### 3.1 Settlement population state

Add a persisted, settlement-level population state record. It must not duplicate individual NPC identities. It stores:
- total resident population
- available workforce
- assigned workforce
- unavailable workforce
- housing capacity
- occupied housing
- population capacity
- last updated tick
- schema version

Individual `NpcRecord`s remain authoritative for actual residents.

### 3.2 Settlement needs state

Add a persisted, settlement-level needs and consumption state record. It stores:
- population
- food demand per cycle
- essential goods demand per cycle
- reserve targets
- current shortage flags
- current surplus flags
- last consumption tick
- last demand update tick

Consumption removes abstract stock through deterministic transaction ids and operation receipts.

### 3.3 Settlement demand service

A bounded scheduled service that:
- computes demand from population, housing, production, and reserve targets
- updates production priorities
- detects shortages and surpluses
- updates dynamic prices
- updates economic health

It must not scan the full item catalogue every tick. It should operate on a curated essential-goods list and persisted settlement state.

### 3.4 Settlement market price service

A bounded service that computes prices from:
- base item valuation
- local stock
- local demand
- local production
- transport cost

It uses explicit floors, ceilings, and maximum per-cycle change. It does not override existing item catalogue valuation; it produces settlement-specific market adjustments.

### 3.5 Settlement trade service

A server-authoritative trade lifecycle service using:
- `CaravanService` for abstract stock movement
- `RailwayCargoService` and railway infrastructure for physical freight where supported
- `TreasuryOperations` for payment
- `StockLedger` reservations for goods
- `OperationReceipt` for idempotency

Trade lifecycle:
`PROPOSED -> RESERVED -> IN_TRANSIT -> DELIVERED`

Failure and cancellation transitions are required.

### 3.6 Settlement development service

A bounded service that proposes construction using:
- existing construction executor
- existing material reservation system
- real warehouse stock
- real treasury
- real terrain and building rules

It never creates free buildings or materials.

### 3.7 Settlement economic health service

A deterministic service that computes health from:
- food reserves
- essential goods availability
- treasury balance
- production coverage
- housing capacity
- workforce availability
- trade connectivity
- infrastructure availability

It uses hysteresis or stable evaluation windows.

## 4. Data flow

### 4.1 Population and housing

1. `NpcService` remains authoritative for NPC identity.
2. Population state is derived from living resident records.
3. `SettlementPopulationState` stores cached aggregates and capacity.
4. Housing capacity comes from completed building bed discovery and validated capacity metadata.
5. Workforce availability is derived from resident records, daily schedules, production site workers, and duty assignments.

### 4.2 Consumption

1. Settlement needs service computes food and essential goods demand.
2. Consumption removes stock from `StockLedger` using deterministic transaction ids.
3. Operation receipts prevent duplicate consumption.
4. Shortage flags update demand signals and economic health.

### 4.3 Production

1. Production sites remain owned by `ProductionSiteService`.
2. Demand service updates production priorities.
3. Production sites consume inputs and produce outputs using existing transaction ids and receipts.
4. Delivery credits settlement stock through existing delivery path.
5. Physical farms remain separate until a measured physical inventory bridge is added.

### 4.4 Trade

1. Trade service detects surplus and shortage.
2. It validates treasury and stock reservations.
3. It uses caravans or railway cargo for movement.
4. It records payment and delivery through operation receipts.
5. It resolves failure and cancellation without losing goods or money.

### 4.5 Development

1. Development service evaluates economic health and demand.
2. It proposes construction through existing construction systems.
3. Materials are reserved from warehouse stock.
4. Treasury pays construction costs.
5. Construction follows existing terrain, road, bridge, wall, and building rules.

## 5. Persistence and migration

Add schema 22.

New records:
- `SettlementPopulationState`
- `SettlementNeedsState`
- `SettlementDemandState`
- `SettlementMarketPriceState`
- `SettlementTradeRecord`
- `SettlementDevelopmentRequest`
- `SettlementEconomicHealthState`

Migration from schema 21:
- Add empty/default records for existing settlements.
- Preserve all existing records.
- Use additive NBT fields.
- Use strict parsing and quarantine.
- Add caps and retention.
- Add cleanup on settlement deletion.

Operation receipts remain the idempotency authority for economic mutations.

## 6. Performance

- Settlement-level scheduling only.
- Bounded batches and fairness cursors.
- No full catalogue scan per settlement per tick.
- No per-NPC economic decision loop.
- No forced chunk loading.
- No unbounded queues or histories.
- New state must be measured against existing baselines.

## 7. Multiplayer

- All mutations are server-authoritative.
- Clients receive presentation state through existing map sync and command/GUI interfaces.
- No client-authoritative economic transactions.
- Stale state must not be shown as authoritative.

## 8. Integration with Gen 2.9 and Gen 2.10

- Gen 2.9 production, warehouses, treasury, and item catalogue remain authoritative.
- Gen 2.10 railway, infrastructure, maintenance, security, and cargo remain authoritative.
- Gen 3.0 adds demand, consumption, prices, trade, development, and health layers on top of those systems.
- No replacement of existing systems.
