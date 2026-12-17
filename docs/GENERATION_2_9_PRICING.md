# Generation 2.9.1 — Item Catalogue and Pricing

**Status:** Phase 2.9.1 implementation (catalogue, recipe-aware valuation, component policy,
compatibility lookup, validation command and tests).
**Scope:** `com.newfrontiers.economy.catalog`, curated resource
`data/newfrontiers/market/item_catalogue_overrides.json`, economy catalogue command branches,
`Generation29CatalogueGameTests`, and `economy.catalog` unit tests.

## 1. Catalogue model

- `CatalogueCategory` (22 values): `RAW_MATERIAL`, `AGRICULTURE`, `FOOD`, `TIMBER`, `CONSTRUCTION`,
  `ORE_AND_INGOT`, `INDUSTRIAL_INTERMEDIATE`, `CREATE_COMPONENT`, `MACHINERY`, `TOOL_EQUIPMENT`,
  `WEAPON`, `AMMUNITION`, `ATTACHMENT`, `ARMOR`, `MILITARY`, `RARE_RESOURCE`, `PRECIOUS`,
  `CONSUMABLE`, `SPAWN_EGG`, `TECHNICAL_NON_TRADEABLE`, `SPECIAL_NON_TRADEABLE`, `OTHER`.
- `CatalogueStatus`: `TRADEABLE` or `NON_TRADEABLE` (non-tradeable requires a non-blank reason in
  `rationale`; price is fixed at 0).
- `PricingSource`: `OVERRIDE`, `RECIPE`, `FORMULA`, `DEFAULT`.
- `CatalogueEntry` is immutable and constructor-validated: stable identity is
  `ResourceLocation itemId`; `displayKey` is the deterministic translation key
  `item.<namespace>.<path>`; `displayName` is generated deterministically unless curated;
  tradeable `unitPrice` must be in `[1, 1_000_000]`; non-tradeable `unitPrice` must be 0; a
  `ComponentPolicy` is attached.
- `ItemCatalogue` stores a sorted map (`id.toString()` order) and the `CatalogueReport`; duplicate
  entries are rejected at construction. Lookup is by `ResourceLocation`/string only — never
  display names, creative tabs or manually copied counts.
- Defaults work for any registered item: unknown namespaces/paths fall into `OTHER`, priced by the
  `DEFAULT` fallback (`default_base_price`, default 8 credits).

## 2. Pricing precedence and curated anchors

1. Explicit reviewed override (`OVERRIDE`) — always wins over recipe/formula, and is not clamped by
   the formula `max_price`.
2. Recipe-derived value (`RECIPE`) — only for eligible non-override tradeable items outside the
   curated anchor categories.
3. Category formula anchor (`FORMULA`) for non-`OTHER` categories.
4. Default fallback (`DEFAULT`) for `OTHER`.

Anchor categories (`anchor_categories` in the JSON; default `WEAPON`, `AMMUNITION`, `ATTACHMENT`,
`ARMOR`, `MILITARY`, `RARE_RESOURCE`, `PRECIOUS`) never use recipe derivation: curated overrides
or the curated category-anchor table price them. This makes curated anchors mandatory for
weapons, rare resources, precious materials and military equipment category-wide.

Category anchors (integer credits, also in JSON):

| Category | Anchor | Category | Anchor |
|---|---:|---|---:|
| RAW_MATERIAL | 2 | WEAPON | 120 |
| AGRICULTURE | 4 | AMMUNITION | 8 |
| FOOD | 5 | ATTACHMENT | 40 |
| TIMBER | 3 | ARMOR | 60 |
| CONSTRUCTION | 4 | MILITARY | 60 |
| ORE_AND_INGOT | 12 | RARE_RESOURCE | 90 |
| INDUSTRIAL_INTERMEDIATE | 16 | PRECIOUS | 150 |
| CREATE_COMPONENT | 24 | CONSUMABLE | 6 |
| MACHINERY | 80 | SPAWN_EGG / TECHNICAL / SPECIAL | 0 (non-tradeable) |
| TOOL_EQUIPMENT | 18 | OTHER | 8 |

Curated overrides in `item_catalogue_overrides.json` include vanilla raw/food/tool/weapon/armor
anchors consistent with existing `MarketPricing`/`ArmoryCatalog`/`FinishedItemCatalog` values
(e.g. bread 5, wheat 4, oak_planks 2, coal 6, iron_ingot 14, stone 2, glass 4, iron_sword 35,
crossbow 35, arrow 3), precious/rare anchors (diamond 150, gold_ingot 35, lapis_lazuli 15,
emerald 80, netherite_ingot 400, ancient_debris 80, netherite_scrap 100, nether_star 800, etc.),
representative Create components/machinery (andesite_alloy 16, brass_ingot 32, cogwheel 18,
precision_mechanism 160, mechanical_press 160, etc.), and verified Superb Warfare anchors
(glock_17 280, mp_443 290, ak_47 1200, m_4 1320, svd 2200, awm 2600, rpg 1800, handgun_ammo 8,
rifle_ammo 14, sniper_ammo 18, rpg rockets 90/70, shells 24/30/48, armor_plate 90). Hidden Superb
Warfare items `superbwarfare:vehicle_gun`, `superbwarfare:empty_gun` and
`superbwarfare:potion_mortar_shell` are explicitly `NON_TRADEABLE` with reasons (also covered by
a code safety rule so they are classified even without JSON).

Non-tradeable safety rules (code-level, applied when no explicit curated override exists):
`*_spawn_egg` (`SPAWN_EGG`), technical/command/creative-only ids such as `minecraft:air`,
`command_block*`, `barrier`, `light`, `structure_block`, `structure_void`, `jigsaw`,
`debug_stick`, `knowledge_book`, `bedrock`, `end_portal_frame`, `reinforced_deepslate`,
`moving_piston`, `infested_*` and hidden SW items (`TECHNICAL_NON_TRADEABLE`), plus unobtainable
items (`budding_amethyst`, `petrified_oak_slab`, `SPECIAL_NON_TRADEABLE`). Every non-tradeable
entry has an explicit reason.

## 3. Overrides JSON format

Resource: `src/main/resources/data/newfrontiers/market/item_catalogue_overrides.json`
(`version: 1`; unsupported versions rejected).

```json
{
  "version": 1,
  "catalogue": "newfrontiers:item_catalogue",
  "formula": {
    "default_base_price": 8,
    "recipe_margin_percent": 25,
    "max_iterations": 64,
    "near_zero_threshold": 1,
    "divergence_ratio_percent": 300,
    "max_price": 1000000
  },
  "category_anchors": { "FOOD": 5, "OTHER": 8 },
  "anchor_categories": ["WEAPON", "PRECIOUS"],
  "component_policy": {
    "durability_adjusted": true,
    "gun_state_priced": true,
    "max_gun_premium_percent": 25,
    "max_enchantment_premium_percent": 20
  },
  "non_tradeable": [
    { "id": "superbwarfare:vehicle_gun", "category": "TECHNICAL_NON_TRADEABLE", "reason": "..." }
  ],
  "overrides": [
    { "id": "minecraft:bread", "category": "FOOD", "price": 5, "rationale": "..." }
  ]
}
```

- `id` must parse as a `ResourceLocation`; `price` must be an integer in `[1, 1_000_000]`;
  `category` is optional but must be a known `CatalogueCategory`; `reason`/`rationale` required
  non-blank; `display_name` optional.
- Duplicate ids (within or across lists), invalid prices, unknown categories, missing reasons,
  zero anchors for tradeable categories and unsupported versions are rejected at parse time with
  `IllegalArgumentException`. Missing/blank JSON resource raises `IllegalStateException`.
- Override ids that are not in the runtime registered id set are reported as
  `missingOverride` and make `CatalogueReport.valid()` false. `CatalogueConfig.retainNamespaces`
  exists for vanilla-only bootstrap tests; the runtime uses the full config.

## 4. Recipe-aware valuation

`ItemCatalogueService.extractRecipes(MinecraftServer)` builds a `RecipeSnapshot` defensively:

- Supported vanilla classes only: `ShapedRecipe`, `ShapelessRecipe` (`CraftingRecipe`),
  `AbstractCookingRecipe` (smelting, blasting, smoking, campfire), `StonecutterRecipe`,
  `SmithingTransformRecipe` (ingredients read reflectively from `template`/`base`/`addition`
  fields; smithing trim has no static result and is skipped/reported).
- Multiple outputs and counts are represented in `RecipeSnapshot.RecipeDef`; by-products are
  additional outputs after the primary product. Ingredient groups encode OR alternatives (tags /
  multiple items) combined with AND across groups.
- Reflective Create 6.0.10 processing/mixing adapters (`ReflectiveRecipeAdapter`) read
  `getRollableResults()`/`getResults()` plus `getIngredients()` without compile-time mod imports,
  including multi-output/by-product recipes; stochastic outputs are conservatively scaled.
  Unsupported classes (e.g. sequenced assembly, smithing trim, unsupported SW vehicle/research
  recipes), extraction exceptions, empty/dynamic results, unresolved ingredients and recipes with
  no ingredients are skipped and recorded in bounded `RecipeSnapshot.skipped()` (first 64 sorted
  entries plus `recipeSkippedTruncated` count in the report). Recipe extraction never force-loads
  chunks or touches world state.

`RecipeValuator` rules (`RecipeSnapshot` pure input, usable in unit tests without mod jars):

- Override prices, anchor-category prices and non-eligible outputs are fixed; recipes are only
  evaluated for eligible tradeable outputs (non-override, non-anchor category).
- Ingredient group cost uses the cheapest priced registered tradeable alternative. If priced
  alternatives diverge beyond `divergence_ratio_percent` (default 300% = 3x), the recipe is
  reported as divergent and excluded.
- Outputs (distinct output types) share the cost-plus-margin value conservatively:
  `withMargin = totalCost * (100 + margin) / 100`, then
  `unit = withMargin / (distinctOutputKinds * outputCount)`. This supports product counts and
  by-products without inflation: total derived output value never exceeds input cost plus margin.
  No raw→finished conversion or currency minting exists in the catalogue.
- Near-zero/zero-cost results (`unit < near_zero_threshold`, default 1, or empty ingredient list)
  are rejected and reported as `recipeZeroLoop` (e.g. 1 log -> 4 planks falls back to the timber
  anchor).
- Unavailable ingredients (no registered tradeable alternative) exclude the recipe and are
  reported as `recipeUnavailableIngredient`.
- Cycles: Tarjan SCC over eligible item dependency edges marks cycle items (including self loops);
  they are excluded from recipe derivation, reported as `recipeCycle`, and fall back to formula.
- Alternative recipes for the same output: prices differing beyond the divergence ratio are
  reported as `itemDivergentAlternatives` and that item falls back to formula; otherwise the
  cheapest (tie-break recipe id) is used.
- Fixed-point iteration is Jacobi-style over sorted ids, bounded by `max_iterations` (default 64).
  Non-convergence reports `recipeNonConvergent` and discards recipe derivation for that pass
  (formula fallback). All counts/lists are sorted deterministically; diagnostics never invalidate
  an otherwise fully classified catalogue.

## 5. Component valuation policy

`ItemValuator` (whitelist only) values one unit via `ItemValuation` and stack counts via
`StackValuation` (saturating add/multiply, non-negative, `Long.MAX_VALUE` cap, non-tradeable and
mismatched/empty stacks safe):

- **Durability/condition:** reads only `minecraft:damage` and `minecraft:max_damage`; condition
  fraction scales base price and is bounded to minimum 1 credit. `max_damage` above
  `1_000_000` is treated as malicious and ignored (base price); negative/oversized damage is
  clamped; damage without valid max_damage is ignored.
- **Superb Warfare gun state:** only when `SuperbWarfareGunBridge.status() == ACTIVE`, uses
  `stack.copy()` and bridge `data()`/`loadedAmmo()` reflection; loaded ammo is capped at 64 rounds
  and the premium is capped by `max_gun_premium_percent` (default 25% of base). When the bridge is
  absent/unavailable or throws, the adjustment is 0 and no failure escapes.
- **Bounded custom rule:** enchantment levels (`minecraft:enchantments`) contribute
  1% of base per level, capped per entry at 10, total at 50 levels, and capped by
  `max_enchantment_premium_percent` (default 20%).
- **Unknown/malicious components** (`custom_data` on non-guns, custom names, arbitrary NBT,
  oversized values, invalid component patches) are ignored; invalid `ItemResource` patches fall
  back to base price with a note.
- **Containers:** `minecraft:container`, `minecraft:bundle_contents` and
  `minecraft:charged_projectiles` are never traversed for the base item value; the valuation
  reports `containerContentsExcluded=true` and a note. Contents are valued separately only by
  explicitly valuing the contained stacks (preventing double counting). Example:
  a shulker box valued at 50 credits stays 50 credits when filled; its 64 diamonds are valued
  separately as `64 × diamond unit price`.
- `ItemValuation` exposes base price, adjusted unit price, durability/gun/custom adjustments,
  container flag, bridge-applied flag and notes. `StackValuation` applies saturating count
  multiplication.

## 6. Validation report and command

`CatalogueReport` is deterministic and exposes:

- totals: registered, entries, tradeable/priced, non-tradeable, anchor formula, recipe priced;
- per-namespace `NamespaceReport`: total, priced (tradeable), non-tradeable, unresolved,
  duplicates, invalid prices, unknown categories;
- issue lists: unresolved ids, duplicate ids, invalid prices, unknown categories, missing override
  ids;
- recipe diagnostics: considered, used, multi-output, unavailable ingredients, divergent
  alternatives (recipes/items), cycles, zero/near-zero loops, non-convergence, skipped recipes;
- `valid()` = no unresolved/duplicates/invalid prices/unknown categories/missing overrides and
  complete partition (`entries == registered`, `tradeable + nonTradeable == entries`);
- `summaryLines()` / `summary()` deterministic ordered report lines; `ItemCatalogue.dumpLines()`
  sorted per-entry lines (`id price status category source rationale`).

Command additions under the existing economy node (`permission level 2`):

- `/newfrontiers economy catalogue validate` — builds/uses the lazy runtime service, prints the
  deterministic report summary and returns 1 when valid (0 on invalid/error).
- `/newfrontiers economy catalogue dump` — prints the report summary followed by every sorted
  catalogue entry line.

Runtime service `ItemCatalogueService` enumerates `BuiltInRegistries.ITEM` keysets filtered to
exactly `minecraft`, `create`, `superbwarfare` (no creative-tab sampling/display names), sorted by
id. `ensure(server)` lazily builds once per server instance, logs the validation summary lines
using `NewFrontiers.LOGGER`, and caches the service; `clear()` resets it. The pure builder
`ItemCatalogueBuilder.build(Collection<ResourceLocation>, CatalogueConfig, RecipeSnapshot)`
accepts synthetic ids and snapshots for unit tests without Create/Superb Warfare jars.

Compatibility: `CatalogueLookup` (also `ItemCatalogueService.lookup()`) exposes entry/base
price/unit price/stack value for `ResourceLocation`, `ItemResource` and `ItemStack`. Catalogue
entries win when present (non-tradeable entries return no price); out-of-catalogue ids fall back
defensively to `MarketPricing.rawBasePrice`, `FinishedItemCatalog`, then `ArmoryCatalog`. Existing
market, armory and pricing services are unchanged.

## 7. Tests and verification

- New unit tests (20 tests, all passing):
  - `CatalogueBuilderTest` (13): synthetic full classification/counts/reasons/positive prices/no
    duplicates; override precedence; missing override ids and invalid config rejection; default
    curated config anchors; deterministic rebuild; recipe product counts/multi-output
    conservation; cycles; zero/near-zero loops; unavailable/divergent/skipped recipes; bounded
    non-convergence; anchor-category recipe exclusion; lookup fallback; heuristic coverage.
  - `ComponentValuationTest` (5): durability fraction/min 1; malicious components; container
    contents excluded/valued separately; resource/non-tradeable/unregistered safety; overflow-safe
    stack valuation.
  - `VanillaCatalogueBootstrapTest` (2): real bootstrap vanilla registry (LoadingModList +
    `Bootstrap.bootStrap`) all minecraft items classified with zero unresolved/duplicates/invalid/
    missing overrides and positive prices, deterministic rebuild; synthetic vanilla recipe
    valuation.
- Full local suite: `.\gradlew.bat test --console=plain --no-configuration-cache` — 751 passed,
  0 failed (731 baseline + 20 new).
- `.\gradlew.bat validateLicensing --console=plain --no-configuration-cache` — 0 errors,
  0 warnings (new Java files carry SPDX GPL headers; `market/**` is already a classified
  functional resource prefix).
- `Generation29CatalogueGameTests` (new, in `com.newfrontiers.world`, compiles as part of main):
  enumerates real `minecraft`/`create`/`superbwarfare` items through
  `ItemCatalogueService.ensure(server)`, logs per-namespace counts, asserts all three namespaces
  present with entries, coverage equals registry count, zero unresolved/duplicates/invalid
  prices/unknown categories/missing overrides, valid report, tradeable price bounds, non-tradeable
  reasons, recipe-priced items > 0, representative anchors (bread 5, glock_17 280), hidden SW
  items non-tradeable, lookup/value sanity.

## 8. Integration points and limitations (Phase 2.9.7 update)

- `ItemCatalogueService` is wired into `ServerLifecycle` at server start/stop and is the runtime
  authoritative pricing/tradeability source. `CataloguePricing` provides `unitPrice(itemId, fallback)`:
  when the service is active, tradeable entries return catalogue prices and non-tradeable or
  unregistered ids return empty; the legacy fallback is consulted only when no catalogue service is
  initialized (static unit-test contexts).
- `MarketPricing`, `MarketService` (raw offers, finished-item offers/purchases, pending price checks,
  military procurement) and `ArmoryService` procurement/pricing diagnostics use `CataloguePricing`;
  `FinishedItemCatalog` and `ArmoryCatalog` remain curated eligibility/role tables, not conflicting
  runtime price authorities. Non-tradeable entries are rejected/skipped across consumers and
  unregistered items fail safely; overflow-safe multiplication is preserved.
- Runtime recipe extraction supports vanilla shaped/shapeless/cooking/stonecutting/smithing-transform
  recipes plus reflective Create 6.0.10 processing/mixing/multi-output recipes. Actual GameTest
  evidence: supported recipes 3133, Create supported 1520, multi-output 100, skipped total 194
  (64 listed + truncation diagnostic), 681 recipe-priced entries; the expanded Create graph adds
  legitimate cycles/divergence that fall back safely to anchors/formula per policy.
- `Generation29CatalogueGameTests` validates real runtime SW weapon/component/gun-state/enchantment
  valuation, malicious/oversized component safety, and market/armory agreement with the catalogue.
  Unsupported recipe classes remain curated/fallback-priced; no display-name/creative-tab pricing.
- Local unit suite at Phase 2.9.7 integration: 815 JUnit tests / 127 suites passing (including
  catalogue pricing integration and recipe adapter tests). Runtime `runGameTestServer`: 69/69
  GameTests passing in an isolated worktree.
- Remaining limitations: unsupported mod recipe classes (sequenced assembly, SW vehicle/research
  recipes, fluid recipes) use curated/fallback pricing; Xaero is absent in the available runtime so
  optional Xaero rendering is NOT VERIFIED; runtime live recipe values are validated for coverage
  and agreement rather than every recipe individually.
