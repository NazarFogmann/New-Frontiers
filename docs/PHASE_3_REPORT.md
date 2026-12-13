# Phase 3 Report — Political Blocs, Cultural Profiles & Initial Diplomacy

**Date:** 2026-12-13
**Overall status:** **COMPLETE**

## 1. Summary

Phase 3 implements:

- three political blocs and five distinct cultural profiles;
- explicit culture/bloc separation and membership validation;
- data-driven definitions with validated atomic reload;
- settlement and NPC political/cultural identity validation;
- culture preference metadata and lookup API (metadata only);
- persistent, symmetric bloc diplomacy with safe reload precedence;
- schema 3 with real 2→3 migration and backup;
- administrative bloc/culture/diplomacy/identity/diagnostics commands.

No Phase 4 content is implemented.

## 2. Repository baseline

| Item | Value |
|---|---|
| Starting HEAD | `6aa4675d0f4502dda12dc404dbc459c878c8e990` |
| Branch | `main` |
| Starting working tree | clean |
| Phase 2 final commit | `6aa4675d…` (`phase-2-final`) |
| Phase 2 bundle | `E:\New Frontiers Backups\phase2\newfrontiers-phase2.bundle` |

The Phase 2 tag and bundle were discovered from the repository/backup, not assumed.

## 3. Political blocs

| Id | Members | Source |
|---|---|---|
| `newfrontiers:new_world_union` | north_american, south_american | Design Bible §5.1 |
| `newfrontiers:european_colonial_league` | european | Design Bible §5.2 |
| `newfrontiers:eastern_pact` | chinese, soviet | Design Bible §5.3 |

Definitions live in `data/newfrontiers/blocs/*.json`. Built-in canonical definitions remain a
startup fallback. `PoliticalRegistry` validates required IDs, membership in both directions, missing
references and duplicates. Extra blocs/cultures are allowed; no algorithm assumes three/five.

## 4. Cultural profiles

| Id | Bloc | Preferences (actual item ids) |
|---|---|---|
| `newfrontiers:north_american` | new_world_union | wheat, oak_log, beef, iron_ingot, coal |
| `newfrontiers:south_american` | new_world_union | cocoa_beans, sugar, copper_ingot |
| `newfrontiers:european` | european_colonial_league | iron_ingot, glass, brick, white_wool |
| `newfrontiers:chinese` | eastern_pact | paper, book |
| `newfrontiers:soviet` | eastern_pact | iron_ingot, coal, copper_ingot |

Descriptions and preferences are grounded in the Design Bible's settlement/economic directions.
Weights are `[-100,100]`; zero is omitted. Preferences are metadata only and do not mutate stock,
production or ItemStacks.

Limitation/provenance: the Bible names coffee, tea, rice, silk and porcelain, which have no matching
vanilla items. No items were invented; Chinese preferences are limited to matching paper/book, South
American coffee is absent, and the current project has no custom goods registry.

### 4.1 Legacy culture alias

Phase 1/2 examples used `newfrontiers:european_colonial`. It is explicitly aliased to
`newfrontiers:european` for validation/lookup. Records keep their original string; diagnostics report
`LEGACY_RESOLVED`. No silent rewrite or sixth culture is created.

## 5. Settlement and NPC identity

- Persistent records already had `cultureId` and `factionId`; actual Phase 2 usage stored the
  political bloc in `factionId` (for example `newfrontiers:new_world_union`). Phase 3 formally treats
  that field as the bloc id and adds `blocId()` aliases without changing the save key.
- Settlement creation now accepts culture only and derives bloc from the profile. The old
  `create <name> <culture> <faction>` form remains accepted but validates the explicit bloc.
- NPC creation inherits the settlement's resolved culture and bloc. Existing NPC fields/UUIDs/
  entity links/needs/life state are preserved.
- Contradictory identities are rejected for new records and reported for existing records; they are
  not silently rewritten.
- `settlement setculture` updates the settlement only when no resident NPC would become
  contradictory. Culture conversion is out of scope. If no NPCs exist, the change succeeds and the
  bloc is re-derived.
- Culture suggestions are provided from the loaded registry.

## 6. Diplomacy

- Relations are bloc-level, symmetric, canonicalised pairs.
- Range: `-100..100`; same bloc is implicit `+100` and not stored.
- Initial pairs:
  - New World Union ↔ European Colonial League: `0`
  - New World Union ↔ Eastern Pact: `0`
  - European Colonial League ↔ Eastern Pact: `0`

**Provenance:** the Design Bible supplies the scale but no numerical initial values. These are
explicit **technical neutral defaults**, data-driven in `data/newfrontiers/diplomacy/defaults.json`.

Persistence: only changed pairs are stored in schema 3. Read precedence is stored world value →
data default → 0. `/reload` does not overwrite changed values. Unknown persisted bloc references are
preserved and diagnosed.

Runtime: set NUU↔EP to `-25`, adjusted `+10` to `-15`, reloaded data, restarted server: `-15`
persisted.

## 7. Migration

- Schema 2 → 3 adds an empty `diplomacy` list; all settlements, NPCs, economies, stock balances,
  reservations, transaction ids, production rules, rejected records and metadata are preserved.
- Migration is a pure NBT transform and idempotent; future schemas remain read-only/protected.
- Before the first migrated save, the original `.dat` is copied to
  `newfrontiers_world.dat.schema-2.bak-<timestamp>`; backup failure blocks writes.
- Runtime Phase 2 world migrated with 2 settlements, 3 NPCs, 2 economies, 0 quarantine; backup
  observed.
- Legacy ambiguous identities are preserved and diagnosed; no guessed political assignment.

## 8. Verification

### 8.1 Automated

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**PASS — 104 tests, 0 failures.**

| Suite | Tests |
|---|---:|
| SettlementRecordTest | 16 |
| NewFrontiersWorldDataTest | 23 |
| NewFrontiersWorldDataMigrationTest | 10 |
| SimulationSchedulerTest | 13 |
| NpcRecordTest | 11 |
| StockLedgerTest | 10 |
| ProductionRuleTest | 10 |
| PoliticalRegistryTest | 7 |
| PoliticalDefinitionLoaderTest | 3 |
| IdentityValidatorTest | 1 |

Log: `docs/evidence/phase3_test.log`.

### 8.2 Build/client/server

| Test | Result | Evidence |
|---|---|---|
| `gradlew build` | **PASS** | `docs/evidence/phase3_build.log` |
| Client launch | **PASS** — menu, `Stopping!`, exit 0 | `docs/evidence/phase3_client.log` |
| Real schema 2→3 migration | **PASS** — 3 blocs/5 cultures, 2 settlements/3 NPCs/2 economies, backup | `docs/evidence/phase3_server1.log` |
| Bloc/culture commands | **PASS** — 3 blocs, 5 cultures, membership/preferences | `docs/evidence/phase3_runtime.log` |
| Settlement identity/derived bloc | **PASS** — South American → New World Union | same |
| NPC identity inheritance | **PASS** | same |
| Diplomacy default/set/adjust | **PASS** — 0 → -25 → -15 | same |
| `/reload` does not reset diplomacy | **PASS** — -15 persisted | same |
| Restart persistence | **PASS** — -15, NPC/economy/identity preserved | `docs/evidence/phase3_restart.log` |
| Invalid data pack reload | **PASS** — candidate rejected, previous 5 cultures retained | `docs/evidence/phase3_reload_invalid.log`, `phase3_server1/2.log` |
| Clean reload after pack removal | **PASS** — 5 cultures, diplomacy -15 | `docs/evidence/phase3_reload_clean.log` |
| `setculture` rejected with resident NPC | **PASS** | `docs/evidence/phase3_runtime.log` |
| `setculture` succeeds with no NPC | **PASS** — North American → Soviet bloc | `docs/evidence/phase3_culture.log` |
| Optional Create + SW + KFF | see section 8.3 | `docs/evidence/phase3_optional*` |

### 8.3 Optional mods

Create 6.0.10 + Superb Warfare 0.8.9.2 + KotlinForForge 5.13.0 were installed in `run/mods`. The
server started, both integrations were detected, all three blocs/five cultures loaded, diplomacy
`-15` persisted, and commands worked. **PASS (load + commands), gameplay not exercised.**

Evidence: `docs/evidence/phase3_optional_server.log`, `docs/evidence/phase3_optional.log`.

### 8.4 Not verified

| Item | Status | Reason |
|---|---|---|
| Client connected to a world showing NPCs | NOT VERIFIED | client launch was menu-only |
| Full DataPack reload via a dedicated reload command beyond `/reload` | PASS via `/reload` | invalid pack candidate rejected |
| Numeric initial diplomacy lore | N/A | no lore values exist; technical defaults |
| Culture conversion/immigration | NOT IMPLEMENTED | out of scope |
| Trade/pricing using preferences | NOT IMPLEMENTED | out of scope |
| Large-scale performance | NOT VERIFIED | no profiling |

## 9. Known limitations

- Preferences are metadata only; production/trade/pricing do not consume them.
- Chinese/South American preference lists are constrained by missing vanilla goods; no items invented.
- `factionId` remains the persisted bloc field for compatibility; documentation calls it bloc id.
- Legacy `european_colonial` is resolved, not rewritten.
- No culture conversion while NPCs exist.
- No war/peace/embargo/alliance effects, diplomatic AI or asymmetric relations.
- No client-world NPC rendering verification.
- No large-scale profiling.
- Optional mods are load-compatible only; no gameplay integration.

## 10. Git and backup

| Item | Value |
|---|---|
| Starting HEAD | `6aa4675d0f4502dda12dc404dbc459c878c8e990` |
| Phase 3 implementation commit | `3e9cec07423b4ba383382b4ef0d59b0da40efd7d` |
| Final HEAD | commit tagged `phase-3-final` (exact hash in final message) |
| Tag | `phase-3-final` |
| Bundle | `E:\New Frontiers Backups\phase3\newfrontiers-phase3.bundle` |
| Bundle verification | `git bundle verify` + clone checks; results in final message |
| Clone build | verified from the bundle clone; result in final message |
| Working tree | clean at phase end |

## 11. Next phase

Recommended Phase 4 (after explicit request):

- building definitions `.nbt` + JSON metadata;
- site selection and terrain validation;
- construction queues, material reservation and workers;
- staged physical construction with budgets;
- settlement growth/project scoring.

Phase 4 must not begin until explicitly requested.
