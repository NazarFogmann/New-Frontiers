# Diplomacy System

**Status:** Phase 5 extends the Phase 3 relation model with directional reputation, agreements/trade
permissions, conflicts, alliances and bounded history. See `PHASE5_DIPLOMACY.md` for the authoritative
Phase 5 documentation.

## 1. Scope

Phase 3 base:

- bilateral relations between political blocs;
- range `-100..+100`;
- symmetric pair storage;
- same-bloc implicit alliance at `+100`;
- persistent world-state overrides of data defaults;
- read/set/adjust/snapshot API;
- debug commands and diagnostics.

Phase 5 additions:

- directional bloc-to-bloc reputation;
- trade treaties with resource permission queries;
- diplomatic conflicts (not military wars);
- multilateral alliances;
- bounded diplomatic history and schema 5 persistence.

Still not implemented: physical trade delivery, war combat, troops, embargoes with effects,
diplomatic AI, caravans, railway cargo or a GUI.

## 2. Relation model

`DiplomacyKey` is an unordered, canonically ordered pair of bloc ids. This prevents storing two
conflicting values for A↔B.

- `-100` maximum hostility.
- `0` neutral.
- `+100` maximum cooperation.
- Same bloc: implicit `+100`; a self-pair is not stored and `set/adjust` reject it.

## 3. Initial matrix

| Pair | Default |
|---|---:|
| New World Union ↔ European Colonial League | 0 |
| New World Union ↔ Eastern Pact | 0 |
| European Colonial League ↔ Eastern Pact | 0 |

**Provenance:** the Design Bible specifies the relationship scale but no numeric initial values for
these three pairs. These are **technical neutral defaults**, not established lore. They are
data-driven in `data/newfrontiers/diplomacy/defaults.json` and can be changed without code changes.

## 4. Persistence and reload precedence

Two layers:

1. **Data defaults** — reloadable definitions.
2. **Persistent world state** — only pairs changed by administration/gameplay, stored in schema-3
   world data.

Read precedence:

```
same bloc -> 100
stored world relation -> stored value
otherwise -> current data default (or 0 if absent)
```

Consequences:

- `/reload` does not overwrite changed relations.
- Restart preserves changed relations.
- New pairs use defaults.
- Removed/unknown bloc relations are preserved and reported as diagnostics, not deleted.

## 5. API

`DiplomacyService`:

- `relation(a, b)` — effective value;
- `isStored(a, b)` — whether world state overrides defaults;
- `set(a, b, value)` — validates known blocs, distinct pair, range;
- `adjust(a, b, delta)` — applies a bounded change clamped to `[-100, 100]`, reports applied delta;
- `snapshot()` — deterministic sorted list of all known bloc pairs.

Validation rejects unknown blocs and same-bloc stored pairs. Persistent values outside the range are
quarantined during load.

## 6. Commands

```text
/newfrontiers diplomacy list
/newfrontiers diplomacy inspect <bloc-a> <bloc-b>
/newfrontiers diplomacy set <bloc-a> <bloc-b> <value>
/newfrontiers diplomacy adjust <bloc-a> <bloc-b> <delta>
```

Permission level 2. Runtime verification set New World Union ↔ Eastern Pact to `-25`, adjusted by
`+10` to `-15`, reloaded data, restarted, and observed `-15` persisted.

## 7. Diagnostics

`/newfrontiers diagnostics diplomacy` reports unknown bloc references and invalid stored values.
Definition diagnostics are also surfaced through the political registry.

## 8. Known limitations

- No asymmetric relations.
- No war/peace mechanics, casus belli, embargoes or alliance effects.
- No culture-level relations; relations are bloc-level only.
- No relation history/event log.
- No numeric lore values in the Design Bible; defaults are explicitly technical.
- `adjust` clamps at the range boundary rather than rejecting an over-range resulting value; the
  applied delta is reported.
