# Phase 5 — Diplomacy

**Status:** COMPLETE for Phase 5 scope.
**Schema:** 5 (`4 → 5` migration).
**Dependencies:** Create 6.0.10, Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0 (all required).

This phase extends the Phase 3 bloc relation model. It does not implement physical trade, caravans,
rail logistics, combat, troop movement, weapons, or Superb Warfare combat APIs.

## 1. Political identities

All diplomacy uses the existing canonical political bloc IDs:

| Bloc | ID |
|---|---|
| New World Union | `newfrontiers:new_world_union` |
| European Colonial League | `newfrontiers:european_colonial_league` |
| Eastern Pact | `newfrontiers:eastern_pact` |

Culture IDs are unchanged. Algorithms do not hardcode exactly three blocs; participants are validated
against the current `PoliticalRegistry`, so additional blocs can be added by data.

## 2. Bilateral relations

Relations remain the Phase 3 symmetric bloc-pair value:

- Range: `-100..+100`.
- Same bloc: implicit `+100`, never stored.
- Different blocs: persisted value if present, otherwise the validated datapack default.
- Symmetry: writing `(A,B)` is the same relation as `(B,A)`.
- `/reload` never overwrites a stored world relation.

Documented categories (`DiplomacyScale`):

| Value | Category |
|---|---|
| `-100..-50` | HOSTILE |
| `-49..-10` | UNFRIENDLY |
| `-9..+9` | NEUTRAL |
| `+10..+49` | FRIENDLY |
| `+50..+100` | ALLIED |

`set` rejects out-of-range values. `adjust` clamps to the range. Every actual change records a
`RELATION_CHANGED` history event.

## 3. Reputation

Reputation is **directional bloc-to-bloc standing**, distinct from a bilateral relation.

- Key: `ReputationKey(from, to)`.
- Range: `0..100`.
- Default: `50`.
- Self standing: implicit `100`, never stored.
- A's reputation with B does not imply B's reputation with A.
- Reputation does not change the bilateral relation automatically.

| Value | Category |
|---|---|
| `0..19` | HOSTILE |
| `20..39` | DISTRUSTED |
| `40..59` | NEUTRAL |
| `60..79` | TRUSTED |
| `80..100` | RESPECTED |

APIs: `ReputationService.reputation`, `category`, `meets`, `set`, `adjust`, `snapshot`.
Every actual change records a `REPUTATION_CHANGED` event.

## 4. Agreements

`DiplomaticAgreement` is the canonical structured agreement record:

- UUID identity.
- Type: `TRADE_TREATY`, `ALLIANCE`.
- Canonical participant set (bloc IDs).
- Status: `PROPOSED`, `ACTIVE`, `REJECTED`, `EXPIRED`, `TERMINATED`.
- `AgreementTerms` (allow/deny resource sets, open-to-members flag).
- Proposed/activated/expiry/terminated world ticks.
- Note/reason.

### Lifecycle

```
PROPOSED -> ACTIVE
PROPOSED -> REJECTED
PROPOSED -> TERMINATED
ACTIVE   -> EXPIRED
ACTIVE   -> TERMINATED
terminal: REJECTED, EXPIRED, TERMINATED
```

Other transitions are rejected. Acceptance re-validates thresholds and conflicts; an agreement cannot
become active merely because it was once proposed.

### Validation

Centralized in `AgreementService`:

- participants exist in the political registry;
- 2..8 distinct participants (trade treaties are bilateral);
- type-specific terms;
- relation/reputation thresholds;
- no ongoing/proposed conflict between participants;
- no duplicate non-terminal agreement with the same participant set;
- expiry is in the future or zero (no expiry).

### Thresholds

| Agreement | Relation | Reputation (both directions) |
|---|---:|---:|
| Trade treaty | `>= 0` | `>= 25` |
| Alliance | `>= 25` | `>= 50` |

## 5. Trade treaties

A trade treaty is a diplomatic permission framework, not a physical trade implementation.

`AgreementTerms`:

- `allowedResources` empty = all resources; non-empty = allow-list.
- `deniedResources` always denies and takes precedence.
- `openToNewMembers` is only valid for alliances.

Queries:

- `hasActiveTrade(a,b)`
- `tradeAllows(a,b,resource)`
- `activeTradeBetween(a,b)`
- agreement status/expiration/termination inspection.

No method transfers items, changes stock, reserves goods, spawns caravans or contacts Create trains.

## 6. Conflicts

`DiplomaticConflict` is a political state, not a war:

- UUID, type (`DIPLOMATIC_TENSION`, `TRADE_DISPUTE`, `TERRITORIAL_DISPUTE`).
- Status: `PROPOSED`, `ACTIVE`, `CEASEFIRE`, `RESOLVED`, `TERMINATED`.
- Participants + initiator.
- Created/started/ended ticks and note.

### Lifecycle

```
PROPOSED -> ACTIVE / TERMINATED
ACTIVE   -> CEASEFIRE / RESOLVED / TERMINATED
CEASEFIRE-> ACTIVE / RESOLVED / TERMINATED
terminal: RESOLVED, TERMINATED
```

Activation is rejected if any two participants share an active alliance. Activation applies a
documented one-time `-10` relation adjustment to each participant pair. Resolution does not
automatically restore relations. No entity is spawned, no weapon is consumed, no Superb Warfare API is
called.

## 7. Alliances

Alliances are the single canonical representation: a multilateral `ALLIANCE` agreement. There is no
second alliance store.

- Multilateral, 2..8 blocs.
- `openToNewMembers` controls joining.
- Creation/proposal/acceptance uses the agreement lifecycle.
- Join validates the bloc, threshold with every existing member and no ongoing conflict with any member.
- Leaving removes the bloc; below two members the alliance dissolves/terminates.
- Dissolution terminates the agreement.
- Membership never changes bloc identity, merges settlements or assigns military units.
- Conflict activation is rejected while two participants share an alliance. A member may leave during
  a conflict; this is recorded. There is no automatic military assistance.

## 8. History

`DiplomaticEvent` records:

- stable UUID, type, subject id, participants, world tick;
- before/after strings and detail;
- relation/reputation changes;
- agreement proposals, acceptance, rejection, activation, expiry, termination;
- trade treaty activation;
- conflict creation/activation/ceasefire/resolution/termination;
- alliance creation/member join/member leave/dissolution.

Storage is bounded to **512 events** (`DiplomaticHistoryService.MAX_EVENTS`). Pruning removes oldest
events only; active relations, reputation, agreements, conflicts and alliances are separate and are
never removed by pruning. Repeated no-op operations do not emit events. Saved state does not re-emit
events on load.

## 9. Persistence and schema 5

Schema 5 adds these lists to the existing overworld `newfrontiers_world` SavedData:

- `reputation`
- `agreements`
- `conflicts`
- `diplomaticHistory`

Migration `4 → 5` adds empty lists and preserves every Phase 3/4 record:

- settlements, NPCs, economies, stock, reservations, transactions, rules;
- Phase 3 diplomacy;
- Phase 4 projects, buildings, farms, workers, queue state;
- quarantine records.

The real migration writes a timestamped `.schema-4.bak-*` backup before the first save and blocks
writes if backup creation fails. Future schemas remain read-only. Malformed individual diplomacy
records are quarantined; the rest of the world remains loadable.

Expiration uses the existing bounded scheduler (one pass every 200 ticks, max 32 expirations per
pass); there is no per-tick scan of every agreement.

## 10. Commands

Permission level 2, consistent with the rest of the project:

```
/newfrontiers diplomacy list
/newfrontiers diplomacy inspect <a> <b>
/newfrontiers diplomacy set <a> <b> <value>
/newfrontiers diplomacy adjust <a> <b> <delta>

/newfrontiers diplomacy reputation list
/newfrontiers diplomacy reputation inspect <from> <to>
/newfrontiers diplomacy reputation set <from> <to> <value>
/newfrontiers diplomacy reputation adjust <from> <to> <delta>

/newfrontiers diplomacy agreement list
/newfrontiers diplomacy agreement inspect <uuid>
/newfrontiers diplomacy agreement propose trade <a> <b> [hours]
/newfrontiers diplomacy agreement propose alliance <a> <b> [open]
/newfrontiers diplomacy agreement accept <uuid>
/newfrontiers diplomacy agreement reject <uuid>
/newfrontiers diplomacy agreement terminate <uuid>

/newfrontiers diplomacy trade inspect <a> <b>
/newfrontiers diplomacy trade check <a> <b> <item>

/newfrontiers diplomacy conflict list
/newfrontiers diplomacy conflict inspect <uuid>
/newfrontiers diplomacy conflict create <type> <initiator> <other>
/newfrontiers diplomacy conflict activate <uuid>
/newfrontiers diplomacy conflict ceasefire <uuid>
/newfrontiers diplomacy conflict resolve <uuid>
/newfrontiers diplomacy conflict terminate <uuid>

/newfrontiers diplomacy alliance list
/newfrontiers diplomacy alliance inspect <uuid>
/newfrontiers diplomacy alliance join <uuid> <bloc>
/newfrontiers diplomacy alliance leave <uuid> <bloc>
/newfrontiers diplomacy alliance dissolve <uuid>

/newfrontiers diplomacy history [limit]
```

## 11. API usage

```java
DiplomacyService diplomacy = DiplomacyService.current().orElseThrow();
diplomacy.set(blocA, blocB, 30);                 // symmetric relation
diplomacy.reputation().set(blocA, blocB, 60);    // A's directional standing toward B

DiplomaticAgreement trade = diplomacy.agreements().accept(
        diplomacy.agreements().proposeTrade(blocA, blocB,
                AgreementTerms.tradeAll(), 0L).id());
boolean permitted = diplomacy.agreements().tradeAllows(blocA, blocB, resource);

DiplomaticConflict conflict = diplomacy.conflicts().create(
        ConflictType.TRADE_DISPUTE, blocA, Set.of(blocA, blocB), "cause");
diplomacy.conflicts().activate(conflict.id());
diplomacy.conflicts().resolve(conflict.id(), "settled");

DiplomaticAgreement alliance = diplomacy.agreements().accept(
        diplomacy.alliances().propose(Set.of(blocA, blocB), true, 0L).id());
diplomacy.alliances().join(alliance.id(), blocC, "joined");
```

## 12. Performance

`DiplomacyPerformanceTest` executes 500 trade proposal/termination cycles and 500 reputation changes:

- retained history: **512 events** (bound honoured);
- observed processing time: **58 ms** on the test machine;
- no unbounded per-tick scan; expiry is a bounded scheduled pass.

This is a synthetic functional load check, not a large-scale profiling claim.

## 13. Known limitations and exclusions

- No physical trade delivery, stock transfer, caravan, or railway cargo.
- No war simulation, battles, troops, weapons, or Superb Warfare combat calls.
- Alliance obligations are state/permission only; no automatic military assistance.
- No player-facing diplomacy GUI.
- No NPC diplomacy AI.
- No settlement-level relation model; relations/reputation are bloc-level in Phase 5.
- Expiry depends on server world time and only runs while the server is active.
- History retention is fixed at 512 events; it is not configurable in this pass.

Physical trade delivery and military combat are explicitly outside Phase 5.
