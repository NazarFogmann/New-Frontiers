# Cultural Profiles

**Status:** Implemented in Phase 3.

## 1. The five cultures

| Id | Display name | Bloc | Design Bible direction |
|---|---|---|---|
| `newfrontiers:north_american` | North American | New World Union | frontier towns, ranches, lumber, mines, workshops, railway depots |
| `newfrontiers:south_american` | South American | New World Union | river ports, plantations, tropical goods, mining, regional trade |
| `newfrontiers:european` | European | European Colonial League | fortified ports, trading companies, metallurgy, textiles, glass, ceramics, tools, weapons |
| `newfrontiers:chinese` | Chinese | Eastern Pact | dense settlements, markets, rice, tea, silk, porcelain, paper, canals, crafts |
| `newfrontiers:soviet` | Soviet | Eastern Pact | industrial towns, mines, factories, railway hubs, large stores, planning, defence |

Descriptions are derived from Design Bible §5. No political ideology, historical event or
stereotype beyond the Bible's settlement/economic direction is asserted.

### 1.1 Legacy compatibility

Phase 1/2 command examples used `newfrontiers:european_colonial` as a culture value. It is **not** a
sixth culture. `PoliticalRegistry.LEGACY_CULTURE_ALIASES` explicitly maps it to
`newfrontiers:european` for validation and preference lookup. Persistent records keep the original
string; diagnostics mark the identity `LEGACY_RESOLVED`. No silent rewrite occurs.

## 2. Definition format

`data/newfrontiers/cultures/*.json`:

```json
{
  "id": "newfrontiers:north_american",
  "display_name": "North American",
  "description": "...",
  "bloc": "newfrontiers:new_world_union",
  "preferences": {
    "minecraft:wheat": 3,
    "minecraft:iron_ingot": 2
  },
  "source": "Design Bible v0.1 section 5.1; vanilla item ids only",
  "version": 1
}
```

Validation:

- namespaced culture id and display name required;
- `bloc` must reference an existing bloc;
- the culture must be listed by that bloc;
- preference weights are integers in `[-100, 100]`;
- zero weights are omitted;
- duplicate definitions/keys are rejected;
- unknown preference resource ids are reported as format errors if unparsable; the current goods
  model uses vanilla item ids, not a separate custom goods registry.

## 3. Economic preferences (metadata only)

Preferences use `ItemResource`-compatible resource ids. The current project has no custom goods
registry; only actual vanilla item ids are used. No ItemStacks, stock balances or production rules
are changed by profile loading.

| Culture | Preferences (weight) |
|---|---|
| North American | wheat 3, oak_log 2, beef 2, iron_ingot 2, coal 2 |
| South American | cocoa_beans 3, sugar 3, copper_ingot 3 |
| European | iron_ingot 3, glass 2, brick 2, white_wool 2 |
| Chinese | paper 3, book 2 |
| Soviet | iron_ingot 3, coal 3, copper_ingot 2 |

Reasons/limitations:

- The Bible names coffee, tea, rice, silk and porcelain, but Minecraft has no corresponding vanilla
  items. No new goods were invented merely to fill lists.
- Chinese preferences are consequently limited to paper/book, which are actual items and match the
  Bible's paper/craft direction.
- South American coffee is absent; cocoa, sugar and copper are actual matching items.
- These are preferences, not production or consumption. Existing Phase 2 production outcomes remain
  unchanged.

## 4. Preference API

```java
PoliticalRegistry registry = PoliticalRegistry.current();
int weight = registry.preferenceWeight(cultureId, resourceId);       // 0 fallback
boolean preferred = registry.isPreferred(cultureId, resourceId);     // weight > 0
double normalized = registry.normalizedPreference(cultureId, resourceId); // weight / 100
```

Unknown cultures/resources resolve to 0/false; they never throw into the economy. The registry is an
indexed immutable lookup, not a per-tick scan.

## 5. Diagnostics and reload

`/newfrontiers culture list|inspect`, `/newfrontiers diagnostics cultures` and
`/newfrontiers diagnostics all` show active definitions and identity problems.
Reload publishes only a fully valid candidate; a failed reload preserves the previous registry.

## 6. Known limitations

- Preferences are not yet consumed by pricing, trade or production selection.
- No cultural building sets/NPC appearance data yet.
- No culture conversion; `settlement setculture` is rejected while resident NPCs would become
  contradictory.
- No custom goods registry or content-pack validation against item existence at definition time.
