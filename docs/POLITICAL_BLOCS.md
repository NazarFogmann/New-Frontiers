# Political Blocs

**Status:** Implemented in Phase 3.

## 1. The three initial blocs

| Id | Display name | Member cultures | Definition source |
|---|---|---|---|
| `newfrontiers:new_world_union` | New World Union | North American, South American | Design Bible §5.1 |
| `newfrontiers:european_colonial_league` | European Colonial League | European | Design Bible §5.2 |
| `newfrontiers:eastern_pact` | Eastern Pact | Chinese, Soviet | Design Bible §5.3 |

The Eastern Pact is a political bloc, not a single culture or state. The Chinese and Soviet branches
remain distinct profiles.

## 2. Culture/bloc distinction

- A settlement/NPC stores `cultureId` and a political bloc id.
- Phase 2 persisted the bloc in the field named `factionId`; Phase 3 formally treats that field as
  the political bloc id and exposes `blocId()` aliases on `SettlementRecord` and `NpcRecord`.
- The persistent field name is retained for save compatibility. Documentation and new APIs use
  “bloc”.
- A culture belongs to exactly one bloc. A bloc can contain multiple cultures.
- Culture membership is validated in both directions: culture → bloc and bloc → member list.

## 3. Definition format

`data/newfrontiers/blocs/*.json`:

```json
{
  "id": "newfrontiers:new_world_union",
  "display_name": "New World Union",
  "description": "...",
  "cultures": ["newfrontiers:north_american", "newfrontiers:south_american"],
  "source": "Design Bible v0.1 section 5.1",
  "version": 1
}
```

Validation:

- namespaced id required;
- display name required;
- culture list must be an array;
- no duplicate culture within a bloc;
- every referenced culture must exist;
- no culture may be a member of two blocs;
- every required initial bloc/culture must be present for a candidate to be published;
- extra blocs/cultures are allowed (no hardcoded count in algorithms).

## 4. Registry and reload

`PoliticalRegistry` is immutable after construction. It contains bloc definitions, culture profiles
and default diplomatic relations only; it never contains world state.

- The server starts with built-in canonical definitions as a safety fallback.
- `PoliticalReloadListener` parses all bloc/culture/diplomacy JSON in the background, validates a
  complete candidate, then publishes it on the main thread.
- An invalid candidate is rejected as a whole; the previous valid registry remains active.
- Reload never rewrites settlement/NPC records or diplomacy world state.
- Duplicate/missing/invalid definitions produce diagnostics with ERROR severity and are logged.
- A missing data pack therefore cannot prevent server startup, but a candidate missing any required
  initial identity is not published.

## 5. Diagnostics

`/newfrontiers diagnostics blocs` and `/newfrontiers bloc list|inspect` expose the active registry.
`IdentityValidator` additionally reports settlement/NPC identities that reference unknown blocs or
contradict their culture membership. Persistent records are never auto-corrected.

## 6. Known limitations

- No government, ideology, law or bloc-level AI is simulated.
- Bloc membership is static data; no secession/merger mechanics.
- Symbols/visual metadata are not implemented; the schema can add optional fields later.
- Only the initial three blocs are required for publication; future content packs may add more.
