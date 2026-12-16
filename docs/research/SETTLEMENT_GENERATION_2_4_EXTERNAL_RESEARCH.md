# Settlement Generation 2.4 - Authorized External Mod Research (WorldEdit)

**Status:** research and isolated optional-adapter verification; no external mod is a build or
required runtime dependency and no external code or assets are bundled in the New Frontiers JAR.

## 1. Artifact and provenance

Downloaded from Modrinth public API into the ignored sandbox
`run/asset_pipeline/settlement_generation_2_4/external_research/downloads/` on 2026-12-16:

| Field | Value |
|---|---|
| Modrinth slug | `worldedit` |
| Version | `7.3.8` (release, version id `WTAFvuRx`) |
| Minecraft / loader | 1.21-1.21.1 / Fabric + NeoForge |
| License | `GPL-3.0-only` (mod metadata) |
| Source | `https://github.com/EngineHub/WorldEdit` |
| File | `worldedit-mod-7.3.8.jar`, 6,222,854 bytes |
| SHA-512 | `e039492df0b486e7ce76d0eaf8cb11eadad2e78220600b8498ab8eef4642a29e310a6bcb4378257553b3639c6d0bc1ebf0f73df3a7a677c6af6baf86716b0bc7` |
| SHA-256 | `5e7752c97876d87411e3760bcc573cc431f43c453722e6959fa7fe54db1b01ca` (full value in sandbox `research_manifest.json`) |

Source files inspected for API shape are under
`run/asset_pipeline/settlement_generation_2_4/external_research/worldedit_sources/` (downloaded
read-only, ignored, not committed). The sandbox jar was copied only into the isolated acceptance
server/client `mods/` for runtime testing; it is not referenced by `build.gradle`,
`gradle.properties`, `neoforge.mods.toml`, or the New Frontiers JAR.

## 2. Verified API shape used by the optional adapter

- `com.sk89q.worldedit.WorldEdit.getInstance().getEventBus().subscribe(EditSessionEvent.class,
  handler)` with `com.sk89q.worldedit.util.eventbus.MethodEventHandler(Priority.VERY_EARLY, target,
  Method)`.
- `com.sk89q.worldedit.event.extent.EditSessionEvent` exposes `getActor()`, `getWorld()`,
  `getExtent()`, `setExtent(Extent)`, `getStage()`. The event is fired for multiple stages;
  `EditSession` wraps extents at `BEFORE_CHANGE`, `BEFORE_REORDER` and `BEFORE_HISTORY`, and
  `BEFORE_CHANGE` is the layer closest to the world/raw write path. The adapter wraps only
  `BEFORE_CHANGE` to guard each physical write once and avoid duplicate counting.
- `com.sk89q.worldedit.extent.Extent` is an interface; a `java.lang.reflect.Proxy` can wrap the
  supplied extent and intercept `setBlock`/biome/entity/container/tool mutation methods before
  dispatch to the target extent. Unauthorized protected writes return the default value (false)
  so WorldEdit's operation reports 0 affected blocks and the world is untouched.
- Actor classes: player commands arrive as package-private
  `com.sk89q.worldedit.extension.platform.PlayerProxy` inside the `worldedit` module. Reflecting
  public methods on the concrete class throws `IllegalAccessException` across module boundaries;
  invoking the public interface methods on `Actor`, `Identifiable` and `Subject` works reliably.
  RCON/console actors are non-player actors with name `Rcon` (or console/server names) and
  permission checks; the adapter recognizes these as console administrative actors.
- Console commands need a world override: the NeoForge world id format is
  `<level-name>_<dimension-key>` (for example
  `NF_Settlement_Gen24_WorldEdit_minecraft:overworld`) because `NeoForgeWorld.id()` concatenates
  `getName()` and the dimension registry key with `_`. This was used only for the isolated
  acceptance test of the console administrative path.

## 3. Runtime acceptance summary

See `reports/validation/worldedit_runtime_matrix.json` and screenshots under
`reports/screenshots/we_*.png`. Unauthorized player op without New Frontiers bypass was blocked at
4 protected cells (0 blocks affected); admin bypass allowed 4 cells and was audited; unprotected
terrain edits succeeded; console admin edit succeeded. Missing/unsupported/init-failure version
gates are covered by JUnit (`ProtectionAndWorldEditTest`). Detailed limitations are recorded in
`docs/SETTLEMENT_GENERATION_2_4.md`.
