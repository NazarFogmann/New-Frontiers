# Generation 3.0 Inventory Ownership

Status: implemented for normal economic operation and destruction liquidation; Generation 3.0 remains PARTIALLY COMPLETE for unrelated development construction and runtime multiplayer/scale acceptance.

## Single ownership rule

- **Living settlement:** `StockLedger` (inside `SettlementEconomy`) is the sole authoritative virtual resource inventory. Production, consumption, food needs, trade, transfers, and development accounting use virtual quantities only.
- **Physical containers:** ordinary warehouse containers are not the economic source of truth and are not scanned or reconciled by normal economic simulation.
- **Destruction:** once destruction starts, the ledger is locked and an immutable durable snapshot is taken. Resources then exist as the immutable `SettlementLiquidationRecord` snapshot, eventually verified as real tagged chest contents, then the settlement ledger is closed empty and finalized.

No quantity is added from physical containers to abstract stock. `SettlementInventoryService` (the earlier read-only physical projection) and its test were removed because normal economy must not depend on physical container inspection.

## Liquidation representation

- Snapshot: sorted `ResourceLocation -> positive long` map with SHA-256 checksum, capped at 4096 resources.
- Manifest: deterministic stack specs split by registered item max stack size, grouped into batches of at most 27 slots, capped at 1024 batches (27648 stacks); oversized manifests keep the snapshot pending with an explicit error rather than dropping resources.
- Chests: vanilla chests tagged by persistent custom-name component `NF-LIQUIDATION:<operationId>:<batchId>`. Unrelated/untagged containers are never modified or adopted.
- Unsupported resources: liquidation remains pending with the snapshot preserved and explicit message; nothing is silently deleted.

## Destruction boundary

`SettlementLiquidationService.ensureRequested` persists the snapshot and locks the StockLedger. `NewFrontiersWorldData.updateEconomy` rejects mutations for locked settlements; lifecycle internal balance transfer and final liquidation closure use the explicit `updateEconomyDuringLiquidation` path. Production, background simulation, needs consumption, trade dispatch/delivery, and development entry points additionally check `isSettlementLiquidating`.
