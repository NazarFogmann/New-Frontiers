# Generation 2.9 — Original Cultural Building Assets (Phase 2.9.6)

**Status:** Phase 2.9.6 building asset catalogue implemented.
**Scope:** 30 original building JSON definitions under
`src/main/resources/data/newfrontiers/buildings/` for the nine Generation 2.9 production
families plus worker dormitories, each in New World Union (`nwu`), European (`european`) and
Eastern Pact (`eastern`) variants.

**License:** Original New Frontiers project assets, `CC-BY-SA-4.0`; attribution rows are in
`docs/licensing/ASSET_ATTRIBUTION.md`. All definitions are original operation blueprints using
only `minecraft:*` and Create `create:*` block ids. No Create or Superb Warfare assets, models,
textures, NBT files or copied structures are used; reference concepts are cited in
`docs/GENERATION_2_9_ARCHITECTURE.md` and below for design context only.

## 1. Shared definition contract

All 30 definitions are validated by `BuildingDefinitionLoader` / `BuildingRegistry` and share:

- `stage: "outpost"`, `placement_policy: "AIR_ONLY"`, `unique: false`,
  `requires_create: false`, and no `farm` metadata (production behaviour is supplied by the
  separate Generation 2.9 production-site system, not by a hidden Create contraption).
- Materials are omitted and therefore derived block-by-block from the structure operations by
  the loader (no free or declared-only blocks).
- Culture/bloc compatibility:
  - `nwu`: cultures `newfrontiers:north_american`, `newfrontiers:south_american`; bloc
    `newfrontiers:new_world_union`.
  - `european`: culture `newfrontiers:european`; bloc
    `newfrontiers:european_colonial_league`.
  - `eastern`: cultures `newfrontiers:soviet`, `newfrontiers:chinese`; bloc
    `newfrontiers:eastern_pact`.
- A ground-level entrance offset at `y = 1` carved as an air doorway, at least one non-air,
  non-fluid functional offset inside the structure, real bed blocks (matching or exceeding
  `residential_capacity`) and storage chests/barrels.
- Distinct structural signatures (size plus every placed block state); no duplicate structures
  exist among the 30 new assets or the 26 existing building JSONs.

## 2. Building catalogue

| Building id | Variant (culture / bloc) | Size (x×y×z) | Functional areas and silhouette | Jobs / beds | Reference concepts (concept only) |
|---|---|---|---|---|---|
| `newfrontiers:sawmill_nwu` | NWU / New World Union | 11×6×10 | Timber plank bunkhouse with cobblestone trim, oak log posts and gable roof; open log deck; covered cutting shed with posts; stacked sawn timber; chests | 4 / 4 | Sawmill / lumber camp: log deck, open-sided cutting shed, timber stacks |
| `newfrontiers:sawmill_european` | European / European Colonial League | 12×7×9 | Stone-brick mill house with brick trim and chiseled posts; brick-roofed log yard awning on stone piers; log deck and timber stacks; chests | 4 / 4 | Sawmill / lumber camp: masonry mill and timber yard |
| `newfrontiers:sawmill_eastern` | Eastern / Eastern Pact | 13×7×10 | Concrete mill block with iron corner frame, brick trim and flat roof vents; long log deck; concrete/brick canopy cutting bay; timber stacks; chest | 4 / 4 | Sawmill / lumber camp: industrial linear mill shed |
| `newfrontiers:coal_mine_nwu` | NWU / New World Union | 11×8×11 | Spruce plank mine office/bunkhouse with timber gable roof; timber headframe winding tower with fence bracing, ladder and shaft collar; open coal-block ore shed | 4 / 4 | Headframe / winding tower: vertical shaft tower and ore bunker |
| `newfrontiers:coal_mine_european` | European / European Colonial League | 12×9×11 | Stone-brick mine house with brick trim and tall brick chimney; masonry headframe with banded shaft tower, ladder and iron sheave; coal ore shed | 4 / 4 | Headframe / winding tower: masonry mine tower |
| `newfrontiers:coal_mine_eastern` | Eastern / Eastern Pact | 13×9×12 | Tall concrete mine hall with iron posts and roof vents; concrete/iron-braced headframe with ladder and shaft; brick-roofed coal bunker | 4 / 4 | Headframe / winding tower: industrial steel-and-concrete mine |
| `newfrontiers:iron_mine_nwu` | NWU / New World Union | 11×8×10 | Cobblestone mine house with oak log posts and plank roof; open timber gantry hoist over shaft collar with ladder and iron hoist block; raw iron pile and chests | 4 / 4 | Headframe / winding tower: timber gantry and shaft |
| `newfrontiers:iron_mine_european` | European / European Colonial League | 12×9×10 | Brick mine house with stone trim and andesite ridge; andesite-and-brick headframe with banded shaft tower and ladder; brick-roofed raw iron ore shed | 4 / 4 | Headframe / winding tower: brick/andesite hoisting frame |
| `newfrontiers:iron_mine_eastern` | Eastern / Eastern Pact | 13×9×11 | Concrete mine block with iron corner posts and roof vents; steel gantry tower with iron-bar braces and ladder; canopied raw iron bunker | 4 / 4 | Headframe / winding tower: steel gantry mine complex |
| `newfrontiers:lava_lake_nwu` | NWU / New World Union | 11?7?11 | Timber/plank industrial works with contained glowing magma/concrete/shroomlight basin, copper lift, fence/glass guard, chest dock, four beds | 4 / 4 | Contained lava-lake industrial works (visual basin, no fluid blocks) |
| `newfrontiers:lava_lake_european` | European / European Colonial League | 12?8?11 | Stone-brick/masonry works with glass-covered glowing magma/concrete/shroomlight basin, copper/hopper lift, chimney/buttress details, chests, four blue beds | 4 / 4 | Contained lava-lake foundry (visual basin, no fluid blocks) |
| `newfrontiers:lava_lake_eastern` | Eastern / Eastern Pact | 13?9?12 | Concrete/iron combine with fenced glass-covered glowing magma/concrete/shroomlight basin, hopper lift, vents, chest bunker, four beds | 4 / 4 | Contained lava-lake combine (visual basin, no fluid blocks) |
| `newfrontiers:wheat_farm_nwu` | NWU / New World Union | 13×6×10 | Timber farmhouse with plank roof; irrigated farmland/wheat rows with water channel; oak fence; composter; plank/cobblestone silo; hay store | 4 / 4 | Barn / grain facility: farmhouse, crop rows and silo |
| `newfrontiers:wheat_farm_european` | European / European Colonial League | 12×7×10 | Stone-brick estate house with brick trim and roof; walled irrigated wheat rows; composter; brick silo with stone cap; hay store | 4 / 4 | Barn / grain facility: stone estate and brick silo |
| `newfrontiers:wheat_farm_eastern` | Eastern / Eastern Pact | 13×8×11 | Concrete farm office with iron posts and roof vents; iron-fenced irrigated wheat plots with water channels; tall banded concrete silo; composter; hay and chest | 4 / 4 | Barn / grain facility: collective farm and grain silo |
| `newfrontiers:dairy_farm_nwu` | NWU / New World Union | 11×6×9 | Timber barn-bunkhouse with gable roof; fenced grass pasture; hay-block troughs; milk cauldron | 3 / 3 | Barn / dairy farm: barn-bunkhouse and fenced pasture |
| `newfrontiers:dairy_farm_european` | European / European Colonial League | 12×7×10 | Stone-brick barn-house with brick trim and roof; stone-wall grass pasture; stacked hay stores; milk cauldron | 3 / 3 | Barn / dairy farm: stone barn and walled pasture |
| `newfrontiers:dairy_farm_eastern` | Eastern / Eastern Pact | 13×8×10 | Concrete barn block with iron posts and roof vents; iron-railed grass pasture; hay racks; milk cauldron and milk storage chest | 3 / 3 | Barn / dairy farm: collective dairy block |
| `newfrontiers:meat_ranch_nwu` | NWU / New World Union | 11×6×10 | Timber ranch house with gable roof; oak-fenced grass corral; hay feeder; water cauldron; smoker butcher stall and meat chest | 3 / 3 | Barn / ranch: fenced corral, hay feeder and smokehouse |
| `newfrontiers:meat_ranch_european` | European / European Colonial League | 12×7×9 | Stone-brick ranch house with brick trim and roof; stone-wall grass corral; hay feeder; cauldron; smoker stall and hay store | 3 / 3 | Barn / ranch: stone ranch and walled corral |
| `newfrontiers:meat_ranch_eastern` | Eastern / Eastern Pact | 13×7×11 | Concrete ranch barracks with iron posts and roof vents; iron-fenced grass corral; hay store; water cauldron; butcher smoker and meat chest | 3 / 3 | Barn / ranch: collective meat ranch |
| `newfrontiers:river_fishery_nwu` | NWU / New World Union | 9×5×9 | Compact plank boathouse with cobblestone trim; narrow timber pier over water with oak fence rails; net drying rack; ice cache; fish barrels and chests | 3 / 3 | Fishing village / cannery: compact waterfront pier and ice house |
| `newfrontiers:river_fishery_european` | European / European Colonial League | 10×6×9 | Stone-brick boathouse with brick trim and ridge; stone quay pier over water with stone-brick wall rails; net drying rack; stacked ice store; barrels and chests | 3 / 3 | Fishing village / cannery: stone river quay |
| `newfrontiers:river_fishery_eastern` | Eastern / Eastern Pact | 11×6×10 | Concrete fishery station with iron posts and roof vents; concrete pier over water with iron-bar rails; net drying rack; ice store; fish barrels and chests | 3 / 3 | Fishing village / cannery: concrete fishery cooperative |
| `newfrontiers:ocean_fishery_nwu` | NWU / New World Union | 12×6×12 | Timber cannery house with smoker and gable roof; wide timber dock over water with fence rail, net drying rack, ice store and three fish barrels; chests | 4 / 4 | Fishing village / cannery: larger cannery and timber dock |
| `newfrontiers:ocean_fishery_european` | European / European Colonial League | 13×7×13 | Brick-and-stone cannery house with smoker; broad stone quay over water with stone-brick wall rail, net rack, ice store and three barrels; chests | 4 / 4 | Fishing village / cannery: masonry cannery and quay |
| `newfrontiers:ocean_fishery_eastern` | Eastern / Eastern Pact | 13×8×13 | Concrete cannery block with rooftop vents and smoker; long concrete dock over water with iron rails, net rack, ice store and three barrels; chests | 4 / 4 | Fishing village / cannery: industrial state cannery and dock |
| `newfrontiers:worker_dormitory_nwu` | NWU / New World Union | 11×6×9 | Timber dormitory with cobblestone trim; communal front room with crafting table and storage chests; timber partition and four-bed sleeping room | 0 / 4 | Multi-room workers' barracks: communal room plus bunk room |
| `newfrontiers:worker_dormitory_european` | European / European Colonial League | 12×7×10 | Stone-brick dormitory with brick trim and roof; front common room with crafting table and chests; stone partition wall and four-bed sleeping room | 0 / 4 | Multi-room workers' barracks: masonry dormitory |
| `newfrontiers:worker_dormitory_eastern` | Eastern / Eastern Pact | 13×7×11 | Concrete dormitory with iron posts and brick roof vents; communal front room with crafting table and chests; brick partition and four-bed hall | 0 / 4 | Multi-room workers' barracks: collective dormitory |

## 3. Tests

`src/test/java/com/newfrontiers/construction/Generation29BuildingAssetsTest.java` loads all 30
new definitions together with the 26 pre-existing building JSONs through
`BuildingDefinitionLoader` and the same political-resource + `ResourceManager` pattern used by
`BuildingDefinitionLoaderTest`:

- `loadsAllGeneration29AssetsAndPreservesExistingCatalogue` — 56 definitions load with no error
  diagnostics; all 30 new ids and all 26 existing ids are present.
- `generation29AssetsDeclareExpectedCultureCapacityAndPlacementMetadata` — verifies stage
  `OUTPOST`, `AIR_ONLY`, expected category per family, `unique=false`, `requires_create=false`,
  no farm metadata, exact culture/bloc sets per variant, expected `workplace_jobs` and
  `residential_capacity`, display metadata and CC-BY-SA-4.0 source marker.
- `generation29AssetsHaveValidEntrancesFunctionalOffsetsBedsAndStorage` — verifies dimensions
  within 7–13 × 5–9 × 7–13, ground-level in-bounds air entrance doorway, at least one in-bounds
  non-air/non-fluid functional offset, complete bed head/foot pairs covering residential
  capacity and at least one storage chest.
- `generation29StructuresAreDistinctFromEachOtherAndExistingAssets` — verifies every one of the
  56 loaded structures has a unique structural signature.

Verification commands run on the Phase 2.9.6 branch:

```powershell
.\gradlew.bat test --tests "com.newfrontiers.construction.Generation29BuildingAssetsTest" --console=plain --no-configuration-cache
.\gradlew.bat test --console=plain --no-configuration-cache
.\gradlew.bat validateLicensing
```
