# Phase 4 — CreateMod.com Schematic Candidates

**Research date:** 2026-12-13
**Filter URL:**
`https://createmod.com/search?q=&sort=1&category=farms&mcv=1.21.X&cv=6.0.10&rating=-1&minhz=0&maxhz=150&miny=0&maxy=100&minbc=0&maxbc=50000&view=grid&per_page=infinite`

The listing was browsed with the `browse` MCP browser. Search terms used: `wheat`, `crop`, `harvester`,
`sugarcane`, `tree farm`. Individual pages were opened and their description, dimensions, required mods,
materials and statistics were read. No listing was scraped or bulk-downloaded.

## Filtering rule

The decisive filter was **Required Mods = Create only**. A candidate that needs Create Deco, Create
Connected, Farmer's Delight, ComputerCraft, Storage Drawers, Aeronautics, or a modpack-specific block set
is not a baseline faction farm for New Frontiers. “Declared 1.21.X / 6.0.10” is not treated as proof of
compatibility.

## Comparison

| Candidate | Creator | Source URL | Downloaded filename | MC / Create declared | Dimensions | Blocks / addons | Mechanism | Power | Input / output | Automation | License | Compatibility test | Decision |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Wheat Farm | Timasius | https://createmod.com/schematics/wheat-farm-p | No | 1.21.X / 6.0.10 | 26×58×27 | 9,889; 20+ mods incl. Caliber, Silent's Gems, PneumaticCraft, Chipped, Twilight Forest, Macaw's, Sophisticated Storage | Large redstone/display wheat build; shingle blocks do not place correctly through schematics | Redstone/build-specific | Manual/redstone, not a clean Create inventory contract | Partial | Not stated | Page only | REJECTED — overloaded, resource-heavy, non-baseline mods, documented placement breakage |
| Sugar Cane Farm (big) | Danmj1 | https://createmod.com/schematics/sugar-cane-farm-big | No | 1.21.X / 6.0.10 | 44×29×30 | 8,452; Create + Create Deco | Large mechanical harvester/belt cane farm | Kinetic network | Cane output via vaults/belts | High | Not stated | Page only | REJECTED — Create Deco addon required, very large |
| Cocoa Beans farm | Danmj1 | https://createmod.com/schematics/cocoa-beans-farm | No | 1.21.X / 6.0.10 | 14×16×31 | 1,959; Create + Create Deco | Gantry/carriage harvester over jungle logs | Kinetic network | Harvester → storage | High | Not stated | Page only | REJECTED — Create Deco addon required |
| Golden carrots farm 20x20 | Somenn | https://createmod.com/schematics/golden-carrots-farm | No | 1.21.X / 6.0.10 | 23×7×21 | 810; Create + Create Fly Connected + Create: Dreams & Desires | Carrot farm with fan/crafter processing | ~11,000 SU at 256 RPM | Farmland/carrot input; item vault output | High | Not stated | Page only | REJECTED — two non-baseline addons |
| Sugar Farm | Sanathj | https://createmod.com/schematics/sugar-farm | No | 1.21.X / 6.0.10 | 19×5×24 | 974; Create + ComputerCraft | Harvester cane farm with millstone | Kinetic network | Cane input; sugar output | High | Not stated | Page only | REJECTED — ComputerCraft dependency |
| Fully self sufficient fried rice farm | Fillched | https://createmod.com/schematics/fully-self-sufficent-fried-rice-farm | No | 1.21.X / 6.0.10 | 39×7×20 | 1,562; Create + Farmer's Delight + Create Connected + Create Encased | Mixed crop/animal food factory | Create/connected power | Farmer's Delight crops; food output | High | Not stated | Page only | REJECTED — four non-baseline dependencies |
| Small Tree Farm | Bananayumme | https://createmod.com/schematics/small-tree-farm | No | 1.21.X / 6.0.10 | 24×6×12 | 298; Create + Storage Drawers | Deployer/saw tree farm | Water wheel | Sapling input; logs | High | Not stated | Page only | REJECTED — Storage Drawers dependency |
| **Bread Farm** | Utterlydisappointed | https://createmod.com/schematics/bread-farm-z | **`bread_farm.nbt`** (3,751 bytes, SHA-256 `51F21A54C4CCB105AD90D0CF8E1D9BC87B8CEE3EA81E8C15D0E29853CD183A56`) | 1.21.X / 6.0.10 | 16×4×13 | 279 blocks, 34 palette states, 2 entities; Create only | Farmland/wheat, belt, mechanical arm, crafters, mechanical bearing with stored harvester contraption | **2 × `create:creative_motor`** plus a water wheel state | Wheat farmland; bread/flour via crafters; chests | High in original form | Not stated; CreateMod.com ToS says user content remains the creator's property | Downloaded, parsed, palette/entities inspected; **not placed/operated** | REJECTED AS-IS; retained as adaptation reference only. Creative motors would need replacement and the pre-assembled bearing contraption cannot be restored by the block-by-block executor |
| **Nether Wart Farm** | Sunkbridge | https://createmod.com/schematics/nether-wart-farm | No | 1.21.X / 6.0.10 | 17×4×18 | 425; Create only | Mechanical bearing + 6 mechanical harvesters over soul sand; chute/portable storage/barrel | Water wheel | Nether wart input; barrel/storage output | High in original form | Not stated | Page only | REFERENCE ONLY — smallest Create-only crop design, but nether crop, requires contraption assembly, no license, not suitable as an overworld faction farm without a new design |
| **5 Layer Farm** | Amethystsrkewl | https://createmod.com/schematics/5-layer-farm | No | 1.21.X / 6.0.10 | 11×19×11 | 855; Create only | Five vertical layers: wheat, carrot, kelp, sugarcane, trees; saws/harvesters/deployers | Windmill bearing **not included** | Crop inputs; item output **not included** | High once assembled | Not stated | Page only | REFERENCE ONLY — good crop mix, but power and output are missing and it requires contraption assembly |
| **Simple Tree Farm** | Not_marcus_ | https://createmod.com/schematics/simple-tree-farm-t | No | 1.21.X / 6.0.10 | 11×5×11 | 300; Create only | Windmill bearing, deployers, mechanical saws, barrels | Windmill bearing included | Sapling input; log output | High once assembled | Not stated | Page only | REFERENCE ONLY — tree farm, not the crop farm required for the faction farms; assembly-dependent |

## Candidate inspection levels

| Candidate | Page opened | File downloaded | File parsed | Placed in test world | Assembled | Operated | Production | NF construction integrated | NF collection |
|---|---|---|---|---|---|---|---|---|---|
| Wheat Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Sugar Cane Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Cocoa Beans farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Golden carrots farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Sugar Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Fried rice farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Small Tree Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Bread Farm | YES | **YES** | **YES** | NO | NO | NO | NO | NO | NO |
| Nether Wart Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| 5 Layer Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |
| Simple Tree Farm | YES | NO | NO | NO | NO | NO | NO | NO | NO |

## Bread Farm inspection details

- Vanilla structure NBT, `DataVersion 3955` (1.21.1), dimensions `16 × 4 × 13`.
- Palette includes `minecraft:farmland`, `minecraft:wheat`, `create:mechanical_arm`,
  `create:mechanical_crafter`, `create:mechanical_bearing`, `create:belt`, `create:brass_belt_funnel`,
  `create:chute`, `create:portable_storage_interface`, `create:water_wheel`, and **two
  `create:creative_motor`** blocks (`facing=north` and `facing=south`).
- Two entities: one dropped wheat-seed item and one **pre-assembled Create bearing contraption** with
  mechanical harvesters and a portable storage interface. The contraption is stored as entity NBT.
- New Frontiers' staged construction operates on blocks and material items only. It does not restore
  block-entity contraption NBT or create an assembled Create contraption. Placing the blocks alone is not
  enough to make this farm work.
- Replacing the two creative motors with water wheels/windmills is possible in principle, but would
  require a new power/transmission layout and re-testing; the original file is not drop-in survival
  compatible.
- No per-schematic licence or redistribution permission is stated. The downloaded file is kept outside
  the repository and is **not** included in the project or bundle.

## Decision

**No third-party schematic is adopted into New Frontiers.**

The existing original New Frontiers farm definitions are retained and used for all four faction farms.
They use a proven stationary water-wheel → shaft → gearbox → millstone chain with a physical input chest,
hopper, water source and output inventory. This design was chosen over the external candidates because:

1. it works with baseline Create only;
2. it is 124–172 blocks, suitable for staged construction;
3. it needs no pre-assembled contraption or block-entity NBT;
4. it is survival-buildable and has a verified power source;
5. its materials and output inventory are directly compatible with New Frontiers' physical accounting;
6. it avoids unlicensed redistribution.

The external research informs future work but does not replace the verified baseline.
