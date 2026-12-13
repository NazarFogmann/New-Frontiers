# Millénaire Research (Design Reference Only)

**Repository inspected:** https://github.com/Kinniken/Millenaire
**Commit:** `9b9607e87c37fd798680176beaadf76e251e6b58` (last commit 2018-01-08)
**Version string in source:** `6.0.1`
**Minecraft/Forge era:** 1.7.10-era Forge API (`EntityPlayer`, `ChunkCoordIntPair`,
`ForgeChunkManager`, biome names such as `Extreme Hills+`)
**Licence:** **no licence file and no licence headers were found in the repository.** GitHub's
licence API returns no licence. Several client model files carry a "Decompiled by Jad" comment,
which raises provenance questions.

## 1. Legal position

New Frontiers will **not copy** any Millénaire source, assets, structures, textures, models or data
files. The repository has no explicit grant of rights, and the decompiled origin of parts of the
source makes reuse legally unsafe. All findings below are behavioural/architectural observations
used to design an independent system.

A modern Millénaire source tree for later Minecraft versions was not located in the public
repository inspected here. If the project owner wants a specific modern version studied, the exact
version and a lawful source distribution must be supplied. This is recorded as **BLOCKED** for that
specific version, not for the general concepts.

## 2. Settlement model observed

### 2.1 Cultures as data directories

`millenaire/cultures/<culture>/` contains:

```
culture.txt
traded_goods.txt
buildings/        (building plan .txt files + PNG layers)
custombuildings/
lonebuildings/
namelists/
shops/
villagers/
villages/         (village type .txt files)
```

Cultures present in the repository: `norman`, `byzantines`, `hindi`, `japanese`, `mayan`.

A village type file (e.g. `norman/villages/agricole.txt`) declares:

- display name and selection weight;
- whether it carries raids;
- name qualifiers per biome/terrain;
- allowed biomes;
- path materials;
- the starting central building (`centre:manor`).

This is a strong precedent for data-driven cultures, settlement presets and biome-aware placement.

### 2.2 Building plans

A building plan `.txt` begins with key/value metadata, for example:

```
max:0;priority:2000;french:Abbaye;around:5;startLevel:-1;orientation:3;
length:17;width:22;signs:4,2,1,3,5,7,8,6,0;shop:townhall;male:abbot;male:monk;tag:leasure
```

followed by level sections (`startLevel:-10`, `startLevel:-1`, ...), with one PNG layer per
building level. The PNG layers encode the block layout; the text file encodes size, priority,
required surrounding space, orientation, sign positions, shop type, villager roles and tags.

Building definitions therefore combine:

- geometry (layered images, converted to blocks);
- metadata (size, orientation, priority, level);
- function (shop, jobs, tags);
- progression (multiple levels).

New Frontiers will use the more standard NeoForge/Minecraft `.nbt` structure + JSON metadata
approach, but the separation of *geometry* from *metadata/levels/roles* is a useful pattern.

### 2.3 Villages, projects and construction

`Building` (the town hall and each building) holds:

- `buildingProjects` grouped by `BuildingProject.EnumProjects` (core, extra, lone, custom, ...);
- affordability checks (`canAffordBuild`, `canAffordBuildAfterGoal`);
- construction state (`completeConstruction`, builder assignment);
- imported/exported inventories and shop buy/sell maps;
- a `BuildingChunkLoader` for the town hall.

`BuildingProject` combines a `BuildingPlanSet`, an optional custom plan and a `BuildingLocation`,
and exposes a weighted choice for the next project. Construction is staged: resources are gathered,
a builder is assigned, levels are placed, then the building becomes functional.

This is conceptually close to the required New Frontiers lifecycle (need → project → site →
materials → workers → staged build → activation), but the implementation is tied to 1.7.10 and
cannot be reused.

### 2.4 Villager identity

`VillagerRecord` stores, independently of the live entity:

- a stable `long id`;
- culture, first/family name, occupation, type;
- home, town hall and original village positions;
- gender, size, texture;
- an inventory map (`HashMap<InvItem,Integer>`);
- family names, quest tags, killed/raiding/away flags.

`MillVillager` is the live entity; `VillagerRecord` is the durable record. This is exactly the
identity/representation split New Frontiers requires, though our implementation will use UUIDs and
NeoForge persistence.

### 2.5 Economy and trade

- `Goods` defines tradeable goods.
- Culture shop maps define what each shop buys and sells.
- `traded_goods.txt` configures the trade economy.
- Buildings track imported/exported inventories and shop stock.
- Player reputation levels are culture-defined (`ReputationLevel`).

The economy is largely item/stock based, with shops as the interface. New Frontiers needs a more
explicit separation of physical stock, reserved cargo and abstract distant balances.

### 2.6 Diplomacy and conflict

The source contains raid goals (`GoalRaidVillage`), village defence goals, reputation levels and
village tags. Millénaire's conflict model is relatively local (raids and reputation), not a bloc
diplomacy system. New Frontiers' three-bloc diplomacy is a new design.

## 3. Persistence and chunk handling (critical anti-patterns)

### 3.1 Custom file persistence

`MillWorld` keeps world-level maps of buildings, villagers, village lists and profiles, and saves
them through custom streams/files in the world directory (`saveDir`, `millenaireDir`,
`config.txt`, village position files). It does **not** use NeoForge `SavedData` (which did not exist
in that form in 1.7.10).

New Frontiers will use `SavedData` for the authoritative registry, with schema versioning and
atomic writes.

### 3.2 Chunk force-loading

Two mechanisms are present:

- `BuildingChunkLoader` requests Forge chunk tickets and force-loads every chunk of a town hall's
  footprint through `ForgeChunkManager.forceChunk`.
- `MillWorld.forcePreload()` loads/generates chunks around the first player or spawn point, up to a
  configured radius.

This is precisely the design the New Frontiers constraints forbid. **Do not reproduce it.**
New Frontiers must simulate distant settlements without loading their chunks and must use bounded,
short-lived tickets only for specific physical operations.

### 3.3 Update model

The source uses periodic world updates and per-village/building logic rather than a central
budgeted scheduler. It is a useful warning: settlement logic tends to grow into many small periodic
tasks. New Frontiers will centralise scheduling, budgets and priority.

## 4. Design lessons adopted (conceptually)

| Lesson | New Frontiers adaptation |
|---|---|
| Cultures are data directories, not hardcoded classes | JSON culture/building/goods profiles loaded by a reload listener |
| Building geometry separated from metadata and levels | `.nbt` structure + JSON metadata with level/role/function fields |
| Villages select weighted projects by need | Settlement need scoring + project selection with deterministic weights |
| Construction is staged and resource-gated | Budgeted construction queue with material reservation and site validation |
| Villagers have durable records independent of entities | UUID-based NPC records + optional active entity attachment |
| Shops define buy/sell profiles per culture | Data-driven trade profiles and contracts |
| Multiple building levels/variants | Structure variants and upgrade plans |

## 5. Design lessons rejected

| Rejected pattern | Reason |
|---|---|
| Force-loading village chunks | Violates the no-permanent-chunk-loading constraint and scales badly |
| Custom unversioned save files | No migration path, weak crash safety |
| Per-village ad-hoc periodic updates | Unbounded work, hard to profile |
| Entity as the only villager state | Loses identity when unloaded |
| Copying decompiled source | No licence; provenance risk |

## 6. Verification status

| Claim | Status |
|---|---|
| Repository contains cultures, building plan text files and PNG layers | VERIFIED (files inspected) |
| Version 6.0.1, 1.7.10-era API | VERIFIED (source) |
| No licence file/headers found | VERIFIED for this repository snapshot |
| Chunk force-loading through Forge tickets | VERIFIED (source) |
| Modern Millénaire versions/source/licence | UNKNOWN / BLOCKED (not obtained) |
| Behaviour of a running Millénaire game | NOT VERIFIED (not installed or played in Phase 0) |
