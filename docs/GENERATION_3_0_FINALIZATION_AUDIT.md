# Generation 3.0 Finalization Audit

Baseline: `main` at `743c1272a46c38c6e376ba2074631ee6afed4f27` (schema 22).

## Stage A findings

- Physical warehouse inventory and abstract `StockLedger` remain separate. `CentralWarehouse` persists container positions only; `PhysicalInventoryAdapter` measures containers read-only; production/consumption use abstract stock.
- `SettlementInventoryService` was added to provide a read-only projection of authoritative physical warehouse contents, reserved quantities from `WarehouseReservations`, and available = physical - reserved, with measured/unavailable container counts.
- Consumption in `SettlementNeedsService.consumeFood` checks the durable receipt first, deducts abstract stock, updates economy/needs, and records the receipt. It is not a cross-store atomic transaction.
- `SettlementDevelopmentService` persists request state only; it does not validate treasury/materials or invoke `ConstructionService`.
- `SettlementPopulationService.unavailableWorkforce` now models housing shortfall.
- `LivingSettlementScheduler` runs Gen 3.0 services every 200 ticks; dirty-flag and timing semantics remain simplified.
- No dedicated Gen 3.0 GameTests, dedicated-server scenarios, multiplayer Gen 3.0 evidence, or Gen 3.0 scale/soak evidence exist. Existing 76/76 GameTests are Gen 2.9/2.10 regression coverage.

## Required remaining work

1. Make consumption, production, and trade use the physical warehouse projection.
2. Implement durable crash-recoverable transaction state machine across inventory, treasury, and receipts.
3. Integrate development requests with treasury/material reservations and `ConstructionService`.
4. Add dedicated Gen 3.0 GameTests and dedicated-server scenario runner.
5. Verify multiplayer synchronization for Gen 3.0 state.
6. Run Gen 3.0 scale/soak metrics.
7. Independent QA closure against final commit.

## Verification status

- Full JUnit/build/licensing at the preceding baseline passed (888 tests before the new inventory projection test).
- GameTests passed 76/76 at the preceding baseline.
- Gen 3.0 physical inventory projection has unit coverage (`SettlementInventoryServiceTest`).
