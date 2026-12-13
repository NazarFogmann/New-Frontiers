# NeoForge 21.1.1 / Minecraft 1.21.1 API Research

**Verified against:**
- NeoForge **21.1.268** (`neoforge-21.1.268-sources.jar`, downloaded by ModDevGradle)
- Minecraft **1.21.1** NeoForm sources (`build/moddev/artifacts/neoforge-21.1.268-sources.jar`)
- The official MDK `MDK-1.21.1-ModDevGradle` at `6440947d`

**Status key:** VERIFIED (source inspected / compiled / executed), DOCUMENTED (authoritative docs,
not tested), INFERRED, UNKNOWN.

## 1. Mod lifecycle

| Item | Detail | Status |
|---|---|---|
| Entry point | `@net.neoforged.fml.common.Mod("modid")` on a class | VERIFIED (compiled & loaded) |
| Constructor injection | `(IEventBus modEventBus, ModContainer modContainer)` is recognised by FML | VERIFIED (MDK pattern, compiled, runtime log) |
| Mod bus vs game bus | `modEventBus` carries lifecycle/registration events; `NeoForge.EVENT_BUS` carries gameplay/server events | VERIFIED (MDK + source) |
| Client entry | `@Mod(value = MODID, dist = Dist.CLIENT)` or `@EventBusSubscriber(value = Dist.CLIENT)`; `@OnlyIn(Dist.CLIENT)` for client-only classes | DOCUMENTED / source |
| Mod metadata | `src/main/templates/META-INF/neoforge.mods.toml`, expanded by the `generateModMetadata` task | VERIFIED (jar contains expanded file) |
| Optional dependency gating | `ModList.get().isLoaded("create")`, `ModList.get().getModContainerById(id)` | VERIFIED (FML source; executed in the test server) |

The project uses explicit listener registration in the mod constructor rather than classpath
scanning, so the server and client never load an optional integration class by accident.

## 2. Registries

| API | Use | Status |
|---|---|---|
| `DeferredRegister.create(Registries.X, MODID)` | Generic deferred registry | VERIFIED |
| `DeferredRegister.createBlocks(MODID)` / `createItems(MODID)` | Block/item helpers (MDK) | VERIFIED (compiled) |
| `DeferredRegister#register(IEventBus)` | Attach to mod bus | VERIFIED |
| `DeferredBlock<T>` / `DeferredItem<T>` / `DeferredHolder<R,T>` | Lazy registry handles | VERIFIED |
| `Registries.ENTITY_TYPE`, `BLOCK_ENTITY_TYPE`, `CREATIVE_MODE_TAB`, `ATTACHMENT_TYPES` | Registry keys used by planned systems | VERIFIED (source / MDK) |

Phase 0 registers nothing; the entry point is intentionally minimal. The pattern to follow is the
MDK's `DeferredRegister` usage.

## 3. Event system

### 3.1 Server lifecycle

Classes in `net.neoforged.neoforge.event.server`:

- `ServerAboutToStartEvent`
- `ServerStartingEvent` — `getServer()`
- `ServerStartedEvent` — `getServer()`; fired after the world and plugins are ready
- `ServerStoppingEvent`
- `ServerStoppedEvent`

All are on `NeoForge.EVENT_BUS`. The Phase 0 foundation logs attach/detach and starts/stops the
simulation clock from these events. **VERIFIED** by source and by the dedicated-server run
(`New Frontiers attaching...`, `simulation clock stopped...`, `detached...`).

### 3.2 Tick events

`net.neoforged.neoforge.event.tick.ServerTickEvent` has nested `Pre` and `Post` classes, both
extending `ServerTickEvent`, with:

- `MinecraftServer getServer()`
- `boolean hasTime()`

`LevelTickEvent.Pre/Post` provides `getLevel()`. These fire only on the logical server side.
**VERIFIED** by source. The simulation clock subscribes to `ServerTickEvent.Post` and increments a
counter only while the server ticks.

### 3.3 Chunk events

`net.neoforged.neoforge.event.level.ChunkEvent.Load` and `ChunkEvent.Unload`, with
`getChunk()`, `getLevel()` and `isNewChunk()` on `Load`. **VERIFIED** by source.

### 3.4 Commands and reload

- `RegisterCommandsEvent` (`net.neoforged.neoforge.event`) — command dispatcher access.
- `AddReloadListenerEvent` — `addListener(PreparableReloadListener)`; used for datapack-driven
  content reloads. **VERIFIED** by source.
- `RegisterPayloadHandlersEvent` — see networking.

### 3.5 Event bus semantics

`IEventBus#addListener(Consumer<T>)` and `@SubscribeEvent` methods are both supported. Mod-bus
events implement `IModBusEvent`; firing them on the game bus is an error. Event ordering can be
controlled with priority annotations where needed. **DOCUMENTED / source.**

## 4. Configuration

`net.neoforged.neoforge.common.ModConfigSpec`:

- `Builder#define(String, T)`
- `Builder#defineInRange(String, int, int, int)`
- `Builder#defineListAllowEmpty(...)`
- `Builder#comment(...)`
- `Builder#build()` → `ModConfigSpec`

Registration: `ModContainer#registerConfig(ModConfig.Type.COMMON | CLIENT | SERVER, IConfigSpec)`.
NeoForge writes `config/<modid>-<type>.toml` and reloads on change. **VERIFIED** by source,
compiled, and the client/server runs created `newfrontiers-common.toml`.

Guidance: use `SERVER` for simulation/world rules (server-authoritative), `COMMON` for diagnostics
that must exist on both sides, `CLIENT` only for rendering/UI. Values must be read at use time; do
not cache across reloads.

## 5. SavedData and world persistence

Minecraft `net.minecraft.world.level.saveddata.SavedData`:

```java
public abstract CompoundTag save(CompoundTag tag, HolderLookup.Provider registries);
public void setDirty();
public boolean isDirty();
public record Factory<T extends SavedData>(
    Supplier<T> constructor,
    BiFunction<CompoundTag, HolderLookup.Provider, T> deserializer,
    @Nullable DataFixTypes type) { ... }
```

Access:

```java
server.overworld().getDataStorage()
      .computeIfAbsent(SavedData.factory(...), "newfrontiers_settlements");
```

**VERIFIED** by Minecraft source (`net/minecraft/world/level/saveddata/SavedData.java`) and
`DimensionDataStorage`.

Key findings:

1. NeoForge 21.1 patches `SavedData.save(File, Provider)` to write through
   `net.neoforged.neoforge.common.IOUtilities.withIOWorker(...)` and
   `writeNbtCompressed(...)`, which uses a temporary file, `FileChannel.force(true)` and
   `Files.move(..., ATOMIC_MOVE)`. This provides crash-resistant replacement rather than in-place
   truncation. **VERIFIED source.**
2. The saved compound receives `NbtUtils.addCurrentDataVersion(...)`; `DataFixTypes` may be
   `null` in NeoForge (the MDK uses the 2-argument Factory). **VERIFIED source.**
3. `DataFixTypes` is not a substitute for our own schema migrations; it handles vanilla data
   versions. New Frontiers will store its own `schemaVersion` and run explicit migrations.
4. A `SavedData` is attached to one dimension's `DataStorage`. A world-global registry should live
   in the **overworld** (as Create does with `create_tracks`), not per-dimension.
5. Saving happens on the I/O worker, but **mutation of the SavedData object is not thread-safe**.
   All mutation must occur on the server thread; only the serialized snapshot may be written
   off-thread.

## 6. Data attachments

NeoForge `net.neoforged.neoforge.attachment`:

- `AttachmentType.builder(Supplier<T>)` / `builder(Function<IAttachmentHolder,T>)`
- `Builder#serialize(IAttachmentSerializer<T>)`
- `Builder#copyOnDeath()` for entity attachments
- `AttachmentType#getDefaultValue()`
- Holders: `Entity`, `Level`, `ChunkAccess`, `ItemStack`, `BlockEntity` implement
  `IAttachmentHolder`
- `LevelAttachmentsSavedData` persists level attachments; it is an internal NeoForge SavedData named
  `neoforge_data_attachments`. **VERIFIED source.**

Appropriate uses for New Frontiers:

- the stable NPC identity on an active `Entity` (serialized, copied on death if desired);
- station/vehicle metadata on a `BlockEntity` or entity;
- small per-chunk construction markers.

Inappropriate uses: the authoritative settlement registry (use SavedData), or large graphs that
need cross-chunk queries.

## 7. Networking

`RegisterPayloadHandlersEvent` (mod bus) → `PayloadRegistrar registrar(String version)`.

Registrar methods (all take a `CustomPacketPayload.Type`, `StreamCodec` and `IPayloadHandler`):

- `playToClient`, `playToServer`, `playBidirectional`
- `configurationToClient`, `configurationToServer`, `configurationBidirectional`
- `commonToClient`, `commonToServer`, `commonBidirectional`
- `optional()` to tolerate a missing counterpart

**VERIFIED** by source. Handlers are wrapped to execute on the main thread by default (documented in
the event Javadoc), which is required for world access.

`PacketDistributor` provides targeting helpers. New Frontiers will only need server→client
inspection data and client→server commands; all gameplay decisions stay on the server.

## 8. Client/server separation

- `net.neoforged.api.distmarker.Dist` / `OnlyIn` are the standard markers.
- `@EventBusSubscriber(Dist.CLIENT)` prevents client-only listeners on a dedicated server.
- Never reference client classes from common code.
- The dedicated-server tests in Phase 0 confirm the current common-only foundation loads without a
  client.

## 9. Data packs and reload listeners

- Server resources reload via `AddReloadListenerEvent#addListener`.
- `PreparableReloadListener` supports asynchronous preparation on a background executor, then a
  main-thread apply phase (`reload(...)`), which fits parsing large content packs.
- Resource/datapack locations follow `data/<namespace>/...` and `assets/<namespace>/...`.
- Validation errors must be collected and logged; a bad file should not abort the whole reload
  silently.

**VERIFIED API existence; design INFERRED.**

## 10. Structure placement

Minecraft `net.minecraft.world.level.levelgen.structure.templatesystem`:

- `StructureTemplate` — `load(...)`, `getSize()`, `placeInWorld(...)`, `fillFromWorld(...)`.
- `StructurePlaceSettings` — rotation, mirror, integrity, block/entity processors.
- `.nbt` structure files are the native format; NeoForge/Minecraft datapack conventions place them
  under `data/<namespace>/structures/` for worldgen or load them directly from a resource manager
  for custom placement.

**VERIFIED** that the classes and methods exist in 1.21.1 sources. The exact placement signature
must be confirmed at implementation time; no placement code exists in Phase 0.

Design implication: `.nbt` + JSON metadata is viable, but worldgen structure placement is not the
same as runtime building placement. A runtime builder must:

- load the template from a `ResourceManager`;
- validate the site and rotation;
- place in bounded slices (not one giant synchronous call);
- verify the result;
- handle block entities and entities separately.

## 11. Chunk loading and tickets

Two mechanisms exist:

1. **Vanilla forced chunks** — `ServerLevel#setChunkForced(int chunkX, int chunkZ, boolean add)`.
   It persists entries in the `chunks` `ForcedChunksSavedData`, calls `getChunk` immediately, and
   updates the chunk source. Because it is persistent, it must never be used casually for temporary
   work. **VERIFIED source.**
2. **NeoForge `TicketController`** — registered via `RegisterTicketControllersEvent`; methods
   `forceChunk(ServerLevel, BlockPos|Entity|UUID owner, int chunkX, int chunkZ, boolean add,
   boolean ticking)`. Controllers can have a `LoadingValidationCallback` so stale tickets are
   discarded on load. **VERIFIED source.**

New Frontiers policy: no permanent tickets for settlements; only bounded tickets for a specific
construction site or a station load/unload window, with an owner, a deadline and release on
completion/cancel. The ticket controller's validation callback is the preferred recovery mechanism
after a crash.

## 12. Entities, block entities and persistence

- Entity types: `DeferredRegister<EntityType<?>>` + `EntityType.Builder.of(factory, category)`,
  registered on the mod bus. **DOCUMENTED/MDK.**
- Entity state persists through vanilla entity NBT; the entity's UUID is stable for its lifetime but
  is not a substitute for a domain NPC identity.
- Block entities persist with their chunk; they must not be the sole storage of settlement state.
- Data attachments are the modern NeoForge alternative to capabilities for per-holder data.
- Capabilities (`RegisterCapabilitiesEvent`) remain for item/fluid/energy handlers. **DOCUMENTED.**

## 13. Game tests

- NeoForge `net.neoforged.neoforge.gametest.GameTestHolder` and Minecraft
  `net.minecraft.gametest.framework.GameTest` are available.
- The MDK run configurations enable `neoforge.enabledGameTestNamespaces`; the test server logged
  `Enabled Gametest Namespaces: [newfrontiers]`. **VERIFIED at runtime.**
- A `gameTestServer` run configuration exists in `build.gradle`.

These will be used for placement, persistence and integration smoke tests in later phases.

## 14. Recommended patterns for New Frontiers

1. Register a single `DeferredRegister` per registry type in the owning subsystem, attached in the
   mod constructor.
2. Keep all gameplay mutation on `ServerTickEvent.Post` or server lifecycle callbacks.
3. Put the authoritative settlement registry in an overworld `SavedData`; use attachments only for
   per-holder data.
4. Version every persisted schema explicitly.
5. Register payloads with `RegisterPayloadHandlersEvent`; never send world objects directly.
6. Gate optional integrations with `ModList` and keep their classes in isolated packages.
7. Use `TicketController`, not `setChunkForced`, for temporary loading.
8. Prefer data-driven JSON/NBT content loaded through a reload listener.

## 15. Limitations and gotchas

- NeoForge/Minecraft internals are not a stable public API across Minecraft versions. Every upgrade
  requires re-verification.
- `SavedData` is per-dimension; cross-dimensional state needs an explicit home dimension.
- `DataFixTypes` can be `null`; it does not replace application-level migrations.
- Attachment serializers must be registered before use; unserialized attachments are lost on save.
- Persisted forced chunks survive restarts; a leaked `setChunkForced` is a permanent performance
  bug.
- Event handlers on the network thread must not touch the level; the default wrapper moves them to
  the main thread, but custom executors can break this.
- Client-only classes referenced from common code crash a dedicated server.
- `LevelTickEvent` fires for every dimension; `GlobalRailwayManager` deliberately ignores non-overworld
  levels, which is why Create trains tick exactly once per server tick.
