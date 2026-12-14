# New Frontiers

An independent Minecraft mod for autonomous settlements, economy, diplomacy, infrastructure and
world simulation.

**Target platform:** Minecraft Java Edition 1.21.1 · NeoForge 21.1.x · Java 21

> **Current status: Phases 0-11 COMPLETE. Phase 12 has not started.**
>
> **Phase 11 (COMPLETE) - World Simulation & Expansion:** autonomous urban survey/parcels, 16-block
> physical gravel streets and walkable access paths; construction of original and externally
> sourced schematics (Bloxelizer, PhantomMarket, Planet Minecraft) from real container materials;
> bounded settlement markets with physical raw-good trades, priced finished Superb Warfare
> purchases (real physical delivery, treasury sink, replay-safe, no raw-material shortcut), wallet/
> treasury separation and monetary report; grounded growth/stages, specialization, idempotent
> migration, physical founding camps and bounded regional events; diplomacy-driven faction
> warfare with real NPC-vs-NPC melee, friendly-fire guard, SW turret team bridge, observed ammo
> consumption and ceasefire handling; additive schema-10 persistence. External sourced assets are
> documented in `docs/assets/BUILDING_ASSET_CATALOG.md` and not bundled where redistribution
> permission is unclear. See [`docs/phases/PHASE_11_REPORT.md`](docs/phases/PHASE_11_REPORT.md).
>
> **Phase 10 (COMPLETE) - Superb Warfare Integration:** persistent military organizations and
> assets, supply-backed defense missions using the existing `StockLedger` (no new economic
> systems), diplomacy-restricted strike planning, reflective Superb Warfare 0.8.9.2 adapter and
> combat-event observation, read-only/admin commands, additive schema-10 tags, and graceful
> fallback when Superb Warfare is absent. Real `superbwarfare:hpj_11` projectile hits/kills against
> real hostile entities were verified on a dedicated server, plus restart persistence, unloaded
> entity handling, performance measurements and no-SW fallback. See
> [`docs/phases/PHASE_10_TEST_EVIDENCE.md`](docs/phases/PHASE_10_TEST_EVIDENCE.md) and the
> [`API audit`](docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md).
>
> **Phase 9 (COMPLETE) - Background World Simulation & Optimization:** unloaded settlements continue
> deterministic numeric production/consumption through the existing `StockLedger` and production
> rules; active/background mode is observed with `ServerLevel.isLoaded` without loading chunks;
> bounded scheduler with a per-tick time budget, task cap, categories and workload metrics; a
> persistent coalescing event queue with retries; provenance-safe virtual overland caravans; and
> UUID-keyed player wallets with atomic, replay-safe transfers to and from settlement treasuries.
> Dedicated-server scenarios verify unloaded production, transitions without duplication, caravan
> restart without offline progress, wallet persistence and Phase 8 save compatibility; 10/50/100
> settlement workloads are measured. See [`docs/PHASE9_BACKGROUND_SIMULATION.md`](docs/PHASE9_BACKGROUND_SIMULATION.md).
>
> **Phase 8 (COMPLETE) — Create Railway Integration:** real Create trains, stations, schedules,
> curves, bridges/tunnels and physical packages; verified P-terminal turnaround with exactly one
> internal station service and forward exit; physical S-curve and junction/branch networks; external
> production-site and multi-settlement logistics (A→B→A and direct B→C); persistent station visit
> recorder; live-graph reachability dispatch gate; restart recovery; settlement currency and
> deterministic live-graph operating tariffs. See [`docs/PHASE8_FINAL_REPORT.md`](docs/PHASE8_FINAL_REPORT.md),
> [`docs/PHASE8_REQUIREMENT_MATRIX.md`](docs/PHASE8_REQUIREMENT_MATRIX.md) and
> [`docs/PHASE8_CURRENCY.md`](docs/PHASE8_CURRENCY.md).
>
> Phases 7, 6, 5, 4, 3, 2, 1 and 0 are COMPLETE for their defined scopes (see the roadmap and phase
> reports). Schema 10 remains the current world-data schema; Phase 8/9/10/11 state uses additive tags.
>
> **Verification snapshot:** 466 unit tests (0 failures), 44 required GameTests, full `gradlew build`
> pass, clean-clone verification from the release bundles. Latest tags: `phase-8-final`,
> `phase-9-final`, `phase-10-final`, `phase-11-final`.

## Requirements

- JDK 21 (`JAVA_HOME` set)
- No global Gradle installation is required; use the wrapper

## Build

```powershell
.\gradlew.bat build
```

The mod jar is written to `build/libs/newfrontiers-0.1.0.jar`.

## Run

```powershell
.\gradlew.bat runClient
.\gradlew.bat runServer
```

The first server run creates `run/eula.txt`; set `eula=true` to accept Mojang's EULA. The `run/`
directory is ignored by Git.

## Debug commands

Commands require permission level 2 (console/op).

```text
/newfrontiers settlement create <name> <culture> <faction>
/newfrontiers settlement list
/newfrontiers settlement inspect <uuid>
/newfrontiers settlement delete <uuid>
```

Bare culture/faction values are normalised to the `newfrontiers` namespace, for example
`north_american` → `newfrontiers:north_american`; `newfrontiers:unassigned` is the explicit
placeholder. Creation uses the command source's dimension and block position, stage `camp` and
population `1`. Settlement data is stored in the overworld `SavedData`
`world/data/newfrontiers_world.dat`.

Phase 2 adds:

```text
/newfrontiers npc create <settlement-uuid> <name>
/newfrontiers npc list <settlement-uuid>
/newfrontiers npc inspect <npc-uuid>
/newfrontiers npc spawn <npc-uuid>
/newfrontiers npc reconcile <npc-uuid>
/newfrontiers npc delete <npc-uuid>

/newfrontiers stock list <settlement-uuid>
/newfrontiers stock inspect <settlement-uuid> <resource-id>
/newfrontiers stock add <settlement-uuid> <resource-id> <amount>
/newfrontiers stock remove <settlement-uuid> <resource-id> <amount>
/newfrontiers economy inspect <settlement-uuid>
```

`stock add/remove` are debug-only abstract-ledger operations; they never create or destroy physical
items. Spawning requires the NPC's home chunk to be loaded and never force-loads a chunk.

Phase 4 adds:

```text
/newfrontiers building list
/newfrontiers building inspect <building-id>
/newfrontiers building validate <building-id>
/newfrontiers building place <building-id> <settlement-uuid>

/newfrontiers settlement plan <settlement-uuid> [building-id]
/newfrontiers settlement projects <settlement-uuid>

/newfrontiers construction status
/newfrontiers construction inspect <project-uuid>
/newfrontiers construction pause <project-uuid>
/newfrontiers construction resume <project-uuid>
/newfrontiers construction cancel <project-uuid>
/newfrontiers construction advance
/newfrontiers construction assign <project-uuid> <npc-uuid> [role]
/newfrontiers construction workers <project-uuid>
/newfrontiers construction release <assignment-uuid>

/newfrontiers farm list
/newfrontiers farm inspect <farm-uuid>
/newfrontiers farm collect <farm-uuid>
/newfrontiers farm monitor
```

`construction advance` and `stock add/remove` are explicitly debug commands. Construction consumes
real items from a container near the settlement centre; it never debits the abstract ledger or
fabricates items. Farms only report production when real output inventory grows.

Phase 3 adds:

```text
/newfrontiers bloc list|inspect <bloc-id>
/newfrontiers culture list|inspect <culture-id>
/newfrontiers diplomacy list|inspect|set|adjust ...
/newfrontiers settlement identity <uuid>
/newfrontiers settlement setculture <uuid> <culture>
/newfrontiers npc identity <npc-uuid>
/newfrontiers diagnostics cultures|blocs|diplomacy|all
```

Settlement creation now accepts only a culture and derives its bloc; the legacy
`create <name> <culture> <faction>` form remains accepted but validates the explicit bloc.

Phase 5 adds:

```text
/newfrontiers diplomacy reputation list|inspect|set|adjust ...
/newfrontiers diplomacy agreement list|inspect|propose trade|propose alliance|accept|reject|terminate ...
/newfrontiers diplomacy trade inspect|check ...
/newfrontiers diplomacy conflict list|inspect|create|activate|ceasefire|resolve|terminate ...
/newfrontiers diplomacy alliance list|inspect|join|leave|dissolve ...
/newfrontiers diplomacy history [limit]
```

These are administrative diplomacy commands. Trade treaties are permission records only; no physical
goods are moved. Conflicts are diplomatic states, not combat. See `docs/PHASE5_DIPLOMACY.md`.

Phase 6 adds:

```text
/newfrontiers waypoint create|list|inspect|update|enable|disable|remove ...
/newfrontiers network connect|disconnect|list|inspect|enable|disable ...
/newfrontiers route find|inspect <source> <destination> [mode]
/newfrontiers logistics create|list|inspect|plan|cancel ...
```

These commands operate on logical records only. A planned route is not a shipment and is never
reported as a delivery. No cargo is moved and no Create train is involved. See
`docs/PHASE6_LOGISTICS.md`.

Phase 7 adds:

```text
/newfrontiers infrastructure list|inspect|validate|decommission|status
/newfrontiers infrastructure definition list|inspect <id>
/newfrontiers infrastructure need list|inspect <settlement> <category>|evaluate [limit]
/newfrontiers infrastructure project list|inspect|create|approve|pause|resume|cancel|retry|advance ...
/newfrontiers infrastructure worker list|assign|release ...
```

These commands operate on real project/material/block validation. A project is not marked complete
until its physical structure, required container and functional blocks have been validated. Workers
are administrative assignments; no visible NPC builder is simulated. See
`docs/PHASE7_INFRASTRUCTURE.md`.

Phase 8 adds:

```text
/newfrontiers railway train list|discover|inspect|register|release|validate ...
/newfrontiers railway station list|discover|inspect|register|unregister|validate|build ...
/newfrontiers railway route inspect <request>
/newfrontiers railway route plan <settlement> <source> <destination>
/newfrontiers railway route decision <decision>
/newfrontiers railway construction list|inspect|approve|fund|start|advance|validate|pause|resume|cancel|estimate ...
/newfrontiers railway crew list|create|assign|release ...
/newfrontiers railway rollingstock build <segment> <fromStart> <settlement> <name>
/newfrontiers railway rollingstock build-preset <segment> <fromStart> <settlement> <preset> <name>
/newfrontiers railway rollingstock presets
/newfrontiers railway station survey <settlement> <waypoint> <segment> <fromStart> <radius>
/newfrontiers railway station survey-build <survey> <name>
/newfrontiers railway station survey-list|survey-inspect ...
/newfrontiers railway scenario prepare|status|trackcheck|nodes|graph|approach ...
/newfrontiers railway scenario pterminal|scurve|network|loop|curve|turnout
/newfrontiers railway dispatch list|inspect|create|poll|cancel ...
/newfrontiers railway cargo list|inspect|stage|poll ...
/newfrontiers railway visits [journey]
/newfrontiers railway gate <train> <station>
/newfrontiers railway tariff list|inspect <id>
/newfrontiers railway reconcile <manifest>
/newfrontiers economy balance <settlement>
/newfrontiers economy transactions <settlement>
```

Railway integration uses real Create trains/stations and real Create packages. A route or schedule is
not a delivery; destination package contents are verified. Phase 8 is complete: the P-terminal
turnaround, S-curve, junction/branch network, external-site and multi-settlement logistics, persistent
station visits, live dispatch gate, settlement currency and operating tariffs are implemented and
verified on dedicated servers. `railway visits` shows recorded arrivals/departures with the real
Create edge; `railway gate` exercises the live reachability gate; `railway tariff` shows operating-cost
reservations (formula `20 + 1*liveDistanceBlocks + 2*quantity` credits). See
[`docs/PHASE8_ARCHITECTURE.md`](docs/PHASE8_ARCHITECTURE.md),
[`docs/PHASE8_P_TERMINAL_TOPOLOGY.md`](docs/PHASE8_P_TERMINAL_TOPOLOGY.md) and
[`docs/PHASE8_CURRENCY.md`](docs/PHASE8_CURRENCY.md).

Phase 9 adds:

```text
/newfrontiers simulation inspect <settlement>
/newfrontiers simulation metrics
/newfrontiers simulation events
/newfrontiers simulation pass
/newfrontiers simulation reset
/newfrontiers simulation seed <count>

/newfrontiers caravan list
/newfrontiers caravan inspect <id>
/newfrontiers caravan dispatch <origin> <destination> <resource> <quantity>
/newfrontiers caravan cancel <id>
/newfrontiers caravan fail <id> <reason>

/newfrontiers wallet balance <player-uuid>
/newfrontiers wallet transactions <player-uuid>
/newfrontiers wallet toPlayer <from-player> <to-player> <amount> <reference>
/newfrontiers wallet toSettlement <player> <settlement> <amount> <reference>
/newfrontiers wallet fromSettlement <settlement> <player> <amount> <reference>
```

`simulation` is the bounded background economy for loaded and unloaded settlements (no virtual trains;
railway movement remains Create-owned). `simulation seed` creates deterministic diagnostic settlements
with wheat/bread stock. Virtual caravans are persistent numeric records, never entities and never a
substitute for railways. Player wallets are UUID-keyed non-physical accounts separate from settlement
treasuries; `wallet fromSettlement` is an operator-authorized treasury withdrawal. See
[`docs/PHASE9_BACKGROUND_SIMULATION.md`](docs/PHASE9_BACKGROUND_SIMULATION.md).

Phase 10 adds:

```text
/newfrontiers military status
/newfrontiers military org create <settlement> <name>|list|inspect <id>
/newfrontiers military deploy <org> <x> <y> <z> <owner-player-uuid>
/newfrontiers military associate <org> <entity-uuid>
/newfrontiers military assets|asset <id>|reconcile
/newfrontiers military mission create <org> <x> <y> <z> <radius> <resource> <quantity>
/newfrontiers military mission strike <org> <target-settlement> <resource> <quantity>
/newfrontiers military mission list|inspect <id>|dispatch <id>|cancel <id>|reserve <id>
/newfrontiers military threat <settlement> [radius]
/newfrontiers military engagements [mission]
```

Military organizations, assets, missions and bounded engagement history persist in additive schema-10
tags. Defense missions reserve/consume existing settlement stock through the Phase 2 `StockLedger`;
Phase 10 adds **no new economic systems** (no production chains, prices, markets or new money) and
never charges the treasury or wallets. Strike plans require different blocs and an active diplomatic
conflict, but offensive execution is not implemented. Combat is observed from real Superb Warfare
entities/events only: no simulated damage, fake shots or fabricated enemies. A live
`superbwarfare:hpj_11` turret requires an online owner player (Superb Warfare limitation) and real
ammunition in its inventory. See [`docs/phases/PHASE_10_IMPLEMENTATION.md`](docs/phases/PHASE_10_IMPLEMENTATION.md)
and [`docs/phases/PHASE_10_LIMITATIONS.md`](docs/phases/PHASE_10_LIMITATIONS.md).

## Dependencies

New Frontiers is **not supported as a standalone mod**. The supported profile requires:

- **Create 6.0.10** (`create`) for physical construction machinery and Create-powered faction farms.
- **Kotlin for Forge 5.13.0** (`kotlinforforge`) as the Kotlin language/runtime provider required by
  the profile and by Superb Warfare. It is not a gameplay-content mod.
- **Superb Warfare 0.8.9.2** (`superbwarfare`) is an **optional** military integration. When present,
  Phase 10 military turret deployment and combat observation activate. When absent, settlements,
  economy, diplomacy, logistics, construction and persisted military inspection continue to work, and
  military actions that require Superb Warfare report an explicit unavailable diagnostic.

Place the jars in `run/mods/` for local testing. Do not commit mod jars. NeoForge refuses to load New
Frontiers if the required Create or Kotlin for Forge dependency is missing; Superb Warfare absence is
handled gracefully.

### Phase 11 market/procurement economic controls

Phase 10 created no new economy. Phase 11 implements the allowed controls only: vanilla production
chains remain the source of basic goods; settlements buy finished Superb Warfare items from an
explicit catalog (`finished_items.json`) using existing treasury currency, delivering real physical
items to a real market container without consuming raw crafting materials; demand is
settlement-specific and bounded; budgets and price bounds are enforced; purchases are replay-safe
monetary sinks; wallet/treasury separation is preserved; physical market stock backs raw-for-finished
barters. No free items, unlimited demand, arbitrage loops or offline progress are implemented. See
`docs/phases/PHASE_11_IMPLEMENTATION.md` and `docs/ECONOMY_AND_STOCK_LEDGER.md`.

Phase 11 adds:

```text
/newfrontiers urban status|inspect|survey|occupancy|pass
/newfrontiers market list|inspect|refresh|supply|purchase|monetary
/newfrontiers regional status|events|pass|migrate|founding
/newfrontiers warfare status|relations|engagements|refresh
```

## Documentation

Start with:

- [`docs/PROJECT_OVERVIEW.md`](docs/PROJECT_OVERVIEW.md)
- [`docs/DESIGN_CONSTRAINTS.md`](docs/DESIGN_CONSTRAINTS.md)
- [`docs/TECHNICAL_RESEARCH.md`](docs/TECHNICAL_RESEARCH.md)
- [`docs/CREATE_INTEGRATION_RESEARCH.md`](docs/CREATE_INTEGRATION_RESEARCH.md)
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- [`docs/PERSISTENCE_AND_SIMULATION.md`](docs/PERSISTENCE_AND_SIMULATION.md)
- [`docs/ROADMAP.md`](docs/ROADMAP.md)
- [`docs/PHASE_0_REPORT.md`](docs/PHASE_0_REPORT.md)
- [`docs/PHASE_1_REPORT.md`](docs/PHASE_1_REPORT.md)
- [`docs/PHASE_2_REPORT.md`](docs/PHASE_2_REPORT.md)
- [`docs/NPC_SYSTEM.md`](docs/NPC_SYSTEM.md)
- [`docs/ECONOMY_AND_STOCK_LEDGER.md`](docs/ECONOMY_AND_STOCK_LEDGER.md)
- [`docs/POLITICAL_BLOCS.md`](docs/POLITICAL_BLOCS.md)
- [`docs/CULTURAL_PROFILES.md`](docs/CULTURAL_PROFILES.md)
- [`docs/DIPLOMACY_SYSTEM.md`](docs/DIPLOMACY_SYSTEM.md)
- [`docs/PHASE5_DIPLOMACY.md`](docs/PHASE5_DIPLOMACY.md)
- [`docs/PHASE6_LOGISTICS.md`](docs/PHASE6_LOGISTICS.md)
- [`docs/PHASE6_TEST_MATRIX.md`](docs/PHASE6_TEST_MATRIX.md)
- [`docs/PHASE6_REPORT.md`](docs/PHASE6_REPORT.md)
- [`docs/PHASE7_INFRASTRUCTURE.md`](docs/PHASE7_INFRASTRUCTURE.md)
- [`docs/PHASE7_TEST_MATRIX.md`](docs/PHASE7_TEST_MATRIX.md)
- [`docs/PHASE7_REPORT.md`](docs/PHASE7_REPORT.md)
- [`docs/research/PHASE8_CREATE_RAILWAY_API.md`](docs/research/PHASE8_CREATE_RAILWAY_API.md)
- [`docs/PHASE8_ARCHITECTURE.md`](docs/PHASE8_ARCHITECTURE.md)
- [`docs/PHASE8_PERSISTENCE.md`](docs/PHASE8_PERSISTENCE.md)
- [`docs/PHASE8_TEST_PLAN.md`](docs/PHASE8_TEST_PLAN.md)
- [`docs/PHASE8_CURRENCY.md`](docs/PHASE8_CURRENCY.md)
- [`docs/PHASE8_P_TERMINAL_TOPOLOGY.md`](docs/PHASE8_P_TERMINAL_TOPOLOGY.md)
- [`docs/PHASE8_REQUIREMENT_MATRIX.md`](docs/PHASE8_REQUIREMENT_MATRIX.md)
- [`docs/PHASE8_FINAL_REPORT.md`](docs/PHASE8_FINAL_REPORT.md)
- [`docs/PHASE9_BACKGROUND_SIMULATION.md`](docs/PHASE9_BACKGROUND_SIMULATION.md)
- [`docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md`](docs/audits/SUPERB_WARFARE_0_8_9_2_API_AUDIT.md)
- [`docs/phases/PHASE_10_PLAN.md`](docs/phases/PHASE_10_PLAN.md)
- [`docs/phases/PHASE_10_IMPLEMENTATION.md`](docs/phases/PHASE_10_IMPLEMENTATION.md)
- [`docs/phases/PHASE_10_TEST_EVIDENCE.md`](docs/phases/PHASE_10_TEST_EVIDENCE.md)
- [`docs/phases/PHASE_10_LIMITATIONS.md`](docs/phases/PHASE_10_LIMITATIONS.md)
- [`docs/phases/PHASE_11_PLAN.md`](docs/phases/PHASE_11_PLAN.md)
- [`docs/phases/PHASE_11_IMPLEMENTATION.md`](docs/phases/PHASE_11_IMPLEMENTATION.md)
- [`docs/phases/PHASE_11_TEST_EVIDENCE.md`](docs/phases/PHASE_11_TEST_EVIDENCE.md)
- [`docs/phases/PHASE_11_LIMITATIONS.md`](docs/phases/PHASE_11_LIMITATIONS.md)
- [`docs/phases/PHASE_11_REPORT.md`](docs/phases/PHASE_11_REPORT.md)
- [`docs/assets/BUILDING_ASSET_CATALOG.md`](docs/assets/BUILDING_ASSET_CATALOG.md)
- [`docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md`](docs/assets/BLOXELIZER_SCHEMATIC_CATALOG.md)

The project-specific Design Bible is [`Designbible.md`](Designbible.md) (v0.1, Russian). It was read
in full and is preserved unmodified.

## Licence

All Rights Reserved (placeholder). A final licence must be chosen before public distribution. See
[`docs/LICENSING_AND_PROVENANCE.md`](docs/LICENSING_AND_PROVENANCE.md).
