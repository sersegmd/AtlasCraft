# AtlasCraft — Architecture

This document maps the engine to the reference specification (the five
markdown files describing a Minecraft-like voxel engine) and records the
deliberate deviations. Package root: `com.mineclone`.

## System map

| Spec area | Implementation | Files |
| --- | --- | --- |
| Platform layer (window/input) | GLFW window, keyboard/mouse callbacks, options-persisted settings | `Main`, `input/Input`, `Options` |
| Game loop / tick system | Fixed 60 Hz simulation step with accumulator, render decoupled | `Main` (frame loop), `Game.update` |
| Blocks / voxel data | Compact `byte[]` block arrays, block registry with physics/light/shape properties | `world/Block`, `world/Chunk` |
| Coordinates | Stable conversion API with floor division/modulus (`ChunkPos`, `SectionPos`) | `world/Coords` |
| Chunk streaming | Async generation with epoch invalidation, budgeted apply/mesh/light/unload | `World` (genPool, pending, dirtyMesh/dirtyLight) |
| Procedural generation | Seeded multi-octave Perlin terrain, climate biomes, 3D caves, ores, trees, ruins, `generatorVersion` | `world/WorldGen`, `util/Noise` |
| Lighting | Two flood-filled channels (sky + block), cross-chunk border seeding, per-edit relight | `world/LightEngine` |
| Meshing | **Greedy meshing** with exact-corner-light merge keys + `fract()` shader tiling; smooth light + AO baked per vertex | `world/Chunk.buildGeometry`, `render/WorldRenderer` |
| Culling | Frustum culling per chunk AABB (JOML), distance culling | `Game.render`, `WorldRenderer.visible` |
| Physics | Swept axis-separated AABB, gravity, water buoyancy, fall damage | `player/Player`, `entity/Entity` |
| Raycasting | Amanatides & Woo voxel traversal (DDA) | `World.raycast` |
| Entities & AI | FSM mobs (pig/sheep wander/flee, zombie chase/attack), **A\* pathfinding** with replanning, item entities | `entity/Mob`, `world/AStar` |
| Inventory | 36 slots, stack merge/split algorithms, cursor stack UI | `inventory/Inventory`, `inventory/ItemStack` |
| Crafting | Pattern recipes, trim-to-bounding-box matching, 2x2 player grid + 3x3 table grid | `inventory/Crafting`, `Game` (INV mode) |
| Scheduled block updates | Deduplicated, budget-capped tick queue: falling sand/gravel, bounded water flow, support checks | `World` (tickQueue) |
| Redstone-lite | Lever/wire/lamp with signal-strength BFS, single-pass recompute (no cascades) | `World.recomputeRedstone` |
| Events | Synchronous event bus (BlockPlaced/Broken, EntitySpawned/Damaged, ItemCollected, InventoryChanged, Crafted) | `util/Events` |
| Networking | Server-authoritative TCP, packet protocol (welcome/chunks/blocks/chat/mobs/HP), LAN host + join, interpolation | `net/Server`, `net/NetClient`, `net/Packet`, `net/RemoteClient` |
| Persistence | **Region files** (32x32 chunks, `.vxr`), CRC32 per record, atomic temp+move writes, `world.meta` with seed + generator version, player/mob files, legacy v1/v2 import | `world/RegionFile`, `world/SaveManager` |
| UI | Title / create-world / multiplayer / options menus, pause menu, HUD (hearts, hotbar, toasts, chat), F3 debug overlay (FPS, heap, queues, vertices) | `Game` (menu modes), `render/UiRenderer` |

## Documented deviations from the spec

1. **Block storage** — the spec suggests palette-based 16^3 sections with
   bit-packed indices. Block IDs here fit in one byte and `byte[]` already
   stores each block in exactly one byte (8x denser than a palette index
   would need for <=256 states), so a palette layer would add CPU cost for
   zero memory win. `SectionPos` exists in `Coords` to document the mapping.
2. **Lighting removal** — instead of the two-phase removal BFS, edits
   relight the affected chunk + touched neighbours synchronously (~1 ms per
   16x96x16 chunk, budgeted per frame). Behaviour matches the acceptance
   checks: removed sources leave no stale bright areas.
3. **Integrated server** — singleplayer runs the simulation directly on the
   client; the dedicated packet path (host/join) is exercised in LAN play
   and by the networking self-test. The spec lists an integrated server as
   optional ("يمكن تشغيل Server داخلي").
4. **Compression** — chunk records use gzip+RLE from the JDK instead of
   adding Zstandard/LZ4 dependencies (no external dependency policy;
   region sizes are tiny since only edited chunks are stored).
5. **Audio** — fully implemented (SoundManager: javax.sound, 6 volume
   channels, 3D panning, ambient loops). The event bus carries the events
   the audio engine hooks into.
6. **Structures** — ruins are placed chunk-locally with a region-seeded
   hash and a footprint that always fits inside one chunk, guaranteeing
   order-independent generation (the spec's cross-chunk rule).

## Self-tests

`java -jar AtlasCraft.jar --selftest` runs 23 headless checks covering:
coordinate conversions (negative values), deterministic regeneration,
greedy-mesh quad reduction, A* routing around walls, falling blocks,
bounded water flow, redstone on/off cycles, the event bus, 2x2 + 3x3
recipes, region round-trips with negative coordinates and CRC corruption
detection, v3 save round-trips, option clamping, physics, lighting, and a
full server/client network loopback.
