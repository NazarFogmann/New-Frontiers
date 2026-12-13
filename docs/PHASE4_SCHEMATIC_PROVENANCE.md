# Phase 4 — Schematic Provenance and Licensing

## Decision

**No third-party schematic, structure `.nbt`, or Create schematic is included in the mod,
repository, or phase bundle.** All shipped structures are original New Frontiers JSON blueprints.

## External research performed

### CreateMod.com

- Filtered listing inspected:
  `https://createmod.com/search?q=&sort=1&category=farms&mcv=1.21.X&cv=6.0.10&...` (2026-12-13).
- Candidate pages were opened individually; required mods, dimensions, materials and mechanics were
  compared. Full details: `docs/phase4/PHASE4_SCHEMATIC_CANDIDATES.md`.
- One individually selected file, `bread_farm.nbt`, was downloaded for inspection only. It was parsed
  as vanilla structure NBT, not adopted, and is excluded from the repository and bundle.
  SHA-256: `51F21A54C4CCB105AD90D0CF8E1D9BC87B8CEE3EA81E8C15D0E29853CD183A56`.
- No listing was mirrored, scraped or bulk-downloaded.
- No third-party schematic is shipped. Credits/restrictions:
  `docs/phase4/THIRD_PARTY_CREDITS.md`.

### Create 6.0.10 source

The Create source was inspected for block ids, kinetic behaviour, the millstone inventory and
milling recipe behaviour. Source references are recorded in `CREATE_INTEGRATION_RESEARCH.md` and
`PHASE4_CREATE_INTEGRATION.md`.

Create's code is MIT; its assets are All Rights Reserved. No Create asset, model, texture or source
file is redistributed. Only block **registry ids** are referenced in JSON, which is normal mod
interoperability.

### Vanilla structure format

Vanilla structure NBT, Create schematics and arbitrary downloaded `.nbt` files are different
formats with palette, block-entity and data-version hazards. Phase 4 therefore does not ingest
third-party NBT. See `PHASE4_BUILDING_DEFINITIONS.md`.

## Shipped structures

| Structure | Origin | Third-party content |
|---|---|---|
| Frontier House | Original New Frontiers design | None |
| NWU Mechanized Frontier Farm | Original New Frontiers design | None |
| European Colonial Estate Farm | Original New Frontiers design | None |
| Chinese Collective Farm | Original New Frontiers design | None |
| Soviet Collective Farm | Original New Frontiers design | None |
| `data/newfrontiers/structure/empty.nbt` | Generated for GameTests (3×3×3 air) | None |

The empty structure is a trivial, self-generated template containing only air. It is not an
external work.

## Attribution

No external creator is credited as the author of a shipped structure, because none of their work is
shipped. The designs are informed by the project's Design Bible and by the public behaviour of
Create blocks; they are not copies of a specific community upload.

## Redistribution rules applied

- If permission is unclear, do not redistribute.
- Use external work as a reference only when permitted.
- Do not claim an external work as original.
- Do not claim an original design as an external creator's work.
- Record the exact reference and the decision.

## Future schematic intake checklist

Before any future external schematic is shipped, record:

1. original URL;
2. title and creator;
3. download date;
4. original file format;
5. declared Minecraft/Create versions and dependencies;
6. licence or explicit permission and whether redistribution is allowed;
7. modifications;
8. format conversion and validation (palette, block entities, commands, entities, dimensions,
   missing blocks);
9. a live-world test in a disposable world.

Until that checklist is complete, the file must not enter the repository or a release bundle.
