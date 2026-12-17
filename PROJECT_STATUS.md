# New Frontiers Project Status

**Current branch:** `main`
**Current completed milestones:** Settlement Generation 2.8 Physical Caravan & Trade Security COMPLETE; Pre-2.8 Bridge Engineering Hardening COMPLETE; Settlement Generation 2.7 COMPLETE; Generation 2.6.1 explosion protection compatibility COMPLETE; Generation 2.6 armories/combat COMPLETE; Phases 0-12 COMPLETE for their documented scopes.
**Current persistence schema:** 17 (Generation 2.8 additive `tradeShipments`/`tradeCaravanPurses`/`tradeIncidents` via `migrateV16ToV17`; schema 16 -> 17 migration backup/validation verified in isolated runtime).
**Dependencies:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0, Superb Warfare 0.8.9.2 mandatory/unbundled.
**Verification:** 623/623 JUnit, 59/59 required GameTests, dev/release licensing 0 errors/0 warnings, JAR 2,438,005 bytes/814 entries, isolated bridge-caravan runtime/client evidence, restart persistence, robbery and recovery scenarios. See `docs/SETTLEMENT_GENERATION_2_8.md`, `docs/PRE_2_8_BRIDGE_HARDENING.md` and `docs/SETTLEMENT_GENERATION_2_7.md`.
**Known deferred items:** multi-client/1,000-NPC profiling, other SW versions and dedicated escort-combat stress remain NOT VERIFIED; dedicated escort-versus-robber combat is integrated through existing 2.6/2.11 systems but not separately stress-tested at runtime.
