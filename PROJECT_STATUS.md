# New Frontiers Project Status

**Current branch:** `main`
**Current completed milestones:** Settlement Generation 2.7 COMPLETE; Pre-2.8 Bridge Engineering Hardening COMPLETE; Generation 2.6.1 explosion protection compatibility COMPLETE; Generation 2.6 armories/combat COMPLETE; Phases 0-12 COMPLETE for their documented scopes.
**Generation 2.8 Caravan & Trade Security:** not started at this checkpoint.
**Current persistence schema:** 16 (Generation 2.7 additive `npcSchedules`/`bedReservations`; pre-2.8 bridge hardening adds only optional footpath point `suspension` tag, no schema bump).
**Dependencies:** Minecraft 1.21.1, NeoForge 21.1.268, Create 6.0.10, Kotlin for Forge 5.13.0, Superb Warfare 0.8.9.2 mandatory/unbundled.
**Verification:** 616/616 JUnit, 56/56 required GameTests, dev/release licensing 0 errors/0 warnings, isolated bridge hardening runtime/client evidence and restart persistence. See `docs/PRE_2_8_BRIDGE_HARDENING.md` and `docs/SETTLEMENT_GENERATION_2_7.md`.
**Known deferred items:** high-bank bridge hardening resolved by pre-2.8 milestone; multi-client/1,000-NPC profiling and other SW versions remain NOT VERIFIED; Generation 2.8 is next.
