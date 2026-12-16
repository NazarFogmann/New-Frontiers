# Phase 4 — Building Definitions

## Location and naming

Shipped definitions live in:

```
src/main/resources/data/newfrontiers/buildings/<name>.json
```

The definition's `id` is authoritative and must be namespaced. The file name is not used for
identity. Duplicate IDs are rejected.

## JSON schema

| Field | Type | Required | Meaning |
|---|---|---|---|
| `id` | resource id | yes | Stable building identity |
| `display_name` | string | yes | Human-readable name |
| `description` | string | no | Description |
| `category` | enum | no (default `INFRASTRUCTURE`) | `HOUSING`, `FOOD_PRODUCTION`, `AGRICULTURE`, `STORAGE`, `WORKSHOP`, `INFRASTRUCTURE`, `MILITARY` |
| `stage` | settlement stage id | no (default `camp`) | Minimum settlement stage |
| `cultures` | list of culture ids | no | Empty = any culture |
| `blocs` | list of bloc ids | no | Empty = any bloc |
| `placement_policy` | enum | no (default `AIR_ONLY`) | `AIR_ONLY` or `NATURAL_REPLACEABLE` |
| `purpose` | string | no | Purpose metadata |
| `unique` | boolean | no | At most one completed instance per settlement |
| `requires_create` | boolean | no | Dependency gate |
| `priority` | integer ≥ 0 | no (default 100) | Lower is planned first |
| `source` | string | no | Provenance text |
| `version` | integer ≥ 1 | no (default 1) | Definition schema version |
| `structure` | object | yes | Blueprint (see below) |
| `materials` | object | no | Only accepted if it exactly matches derived requirements |
| `farm` | object | no | Farm metadata (see below) |

## Structure representation

Phase 4 uses an **original JSON operation blueprint**, not vanilla `.nbt` structure templates:

```json
"structure": {
  "size": [7, 5, 7],
  "operations": [
    {"from": [0,0,0], "to": [6,0,6], "block": "minecraft:oak_planks"},
    {"from": [0,1,0], "to": [6,3,6], "hollow": true, "block": "minecraft:oak_planks"},
    {"from": [3,1,0], "to": [3,2,0], "block": "minecraft:air"}
  ]
}
```

Rules:

- `size` must be positive and at most 64×64×64.
- Each operation must lie inside `size` and its bounds must be ordered `from <= to`.
- `hollow` skips the interior of the box.
- Later operations override earlier operations at the same position.
- Blocks are placed in deterministic order: lowest Y, then X, then Z.
- Air operations are treated as door/window openings and consume no item.
- Fluid states are rejected during staged construction (no free water placement).
- Block states may include properties, e.g. `create:shaft[axis=z]`.

**Why JSON instead of `.nbt`?** Vanilla structure NBT, Create schematics and third-party `.nbt`
files are different formats. Parsing untrusted NBT into a live world introduces palette, block
entity and data-version hazards that are out of proportion for a first bounded construction system.
The JSON blueprint is explicit, reviewable, deterministic and easy to validate. It is not an
external-format compatibility layer.

## Materials

Physical requirements are derived from the blueprint, block by block:

- air and fluid operations consume nothing;
- every other block consumes one corresponding item;
- block state properties are stripped for the item id (`create:shaft[axis=z]` → `create:shaft`).

If a definition declares `materials`, the declared map must equal the derived map exactly. This
prevents a definition from declaring fewer materials than its structure places. See
`PHASE4_MATERIAL_ACCOUNTING.md`.

## Compatibility precedence

`BuildingDefinition.isCompatible(culture, bloc)`:

- `cultures` empty → any culture passes; otherwise the culture must be listed.
- `blocs` empty → any bloc passes; otherwise the bloc must be listed.
- Both conditions must pass.
- A non-empty culture list does **not** grant bloc compatibility; they are independent filters.

The planner uses the settlement's validated Phase 3 culture and bloc. It never converts identity.
A building with contradictory identity references is rejected at load.

## Validation and reload

`BuildingDefinitionLoader` rejects:

- malformed JSON;
- missing/blank `id` or `display_name`;
- unknown category, stage or placement policy;
- operations outside declared size, non-positive size or oversized structures;
- invalid/duplicate culture or bloc references;
- duplicate IDs;
- declared materials that do not match the structure;
- `requires_create` without farm metadata;
- more than 256 definitions.

A candidate with any `ERROR` diagnostic is not installed. During a live session the previous valid
registry is retained. At startup, if an external pack would otherwise leave the registry empty, the
successfully parsed definitions are installed as a fallback and the rejected definitions are logged.

Reload evidence: adding a duplicate `newfrontiers:frontier_house` from a data pack and running
`/reload` produced `duplicate building definition`; the registry still contained the previous 5
definitions.

## Commands

```
/newfrontiers building list
/newfrontiers building inspect <id>
/newfrontiers building validate <id>
/newfrontiers building place <id> <settlement_uuid>
```

`validate` performs a live registry check of every block and item id and reports dependency blocking
when Create is absent. `place` is a material-consuming debug command routed through the normal
planner/executor, not a bypass.

## Generation 2.2 production metadata validation

`BuildingDefinitionLoader` additionally validates optional `farm` metadata: `output_offset` must be inside structure bounds and point to a non-air block listed in `required_blocks`; every `required_blocks` item must occur physically in the structure; `kinetic_offsets`/`water_source_offset` must be in bounds; `required_blocks` and `expected_outputs` must be non-empty (decorative-only farm metadata is rejected). Production definitions whose structure size and ordered block states duplicate another production definition under a different id are rejected as duplicate assets. `CityPlanService.selectProductionCatalog` defensively re-checks these rules and de-duplicates by asset signature. The shipped catalogue adds the project-generated original `gen_shared_port_warehouse` definition (original project creative/building asset; current asset policy CC-BY-SA-4.0) plus two NWU production definitions (`nwu_frontier_aggregate_mill`, `nwu_frontier_clay_works`) and updates `nwu_frontier_farm` to v2 with a contained water basin and explicit entrance.

## Generation 2.3 building metadata additions

All shipped farm definitions (the six existing farms plus the three new NWU facilities) now include and require a non-empty `farm.expected_inputs` list; `BuildingDefinition.FarmSpec` exposes it for validation/diagnostics. Three new unique optional NWU Create production definitions (`nwu_frontier_flint_works` 13×6×11 / gravel -> flint, `nwu_frontier_sand_mill` 11×6×13 / sandstone -> sand, `nwu_frontier_terracotta_mill` 13×6×13 / terracotta -> red_sand) are sorted after the existing three NWU facilities so the default production plot order/catalogue selection is unchanged; they are outside the default 34-structure capacity contract. Eleven new original CC-BY-SA-4.0 building JSON assets were generated (these three facilities plus four mine presets, two observation towers and two outposts) and added to `docs/licensing/ASSET_ATTRIBUTION.md`. Mine/tower/outpost roles are validated a new structural/site presets only: `BuildingDefinition` exposes `isMine()/mineResource()/isObservationTower()/isOutpost()/presetEra()`, `CityPlanService.selectMainCatalog` excludes all strategic presets from the default sequence, and `ConstructionService` requires a bounded loaded-chunk `MineSiteSurvey` match before planning a mine (unloaded chunks are never treated as empty; no ore blocks or extraction claims are present in mine structures). Full acceptance evidence is in `docs/SETTLEMENT_GENERATION_2_3.md`.
