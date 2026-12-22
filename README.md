# AtlasCraft 2.6

A Minecraft-like voxel sandbox game written in **pure Java** on top of
**LWJGL 3 (OpenGL 3.3 core)** — the same libraries the real Minecraft uses.
No external assets: every texture is generated procedurally at startup.
One runnable JAR, zero dependencies to install.

![Plains](screenshot-1-plains.png)
![Night](screenshot-2-night.png)

## What's inside

### Classic main menu & options (new)
- **Live 3D panorama** behind the menu — the real world renders with a
  slowly rotating camera, darkened for readability, exactly like the
  classic main menu
- **Blocky extruded logo + yellow splash text** (rotated, pulsing, picked
  at random every time you reach the title)
- **Classic buttons** (200 x 20 GUI px, gap 4): Singleplayer / Multiplayer /
  Realms (greyed out, not supported) / Options… + Quit Game, with the
  grey stone look, black border, bevel, dark text shadow, bluish hover
  tint and pressed state
- **Create World screen**: type a numeric or text seed (empty = random) or
  **Load Last Save**
- **Multiplayer screen**: host a LAN world or join `host:port` from the menu
- **Options screen** with classic sliders (render distance, FOV, mouse
  sensitivity, **Brightness / gamma** — lifts the dark cave floor
  Minecraft-style from "Moody" to "Bright", whites stay white and the
  night sky is not washed out), GUI Scale (Auto/1-4), Fullscreen,
  Invert Y / VSync / Show FPS — persisted to `options.txt` and applied
  instantly
- **GUI scaling**: integer pixel scaling keeps the classic proportions
  (200x20 buttons, 182x22 hotbar, 18x18 slots) sharp at any resolution
  (1920x1080, 1600x900, 1366x768, 1280x720 — auto picks the largest scale
  that keeps a 320x240 GUI viewport, like the original)
- **Pause menu** with buttons: Back to Game, Options, Save World,
  Save & Quit to Title; **death screen** with Respawn / Title Screen

### Classic HUD (new)
- **Hotbar 182 x 22** flush against the bottom, 9 x 20px slots, isometric
  block icons, stack counts with shadow, white selection frame
- **10 hearts** (2 hp each) left, **10 hunger icons** right, **green XP
  bar** above the hotbar — all drawn as pixel sprites
- **Crosshair** exactly centered, drawn with inverted blending so it reads
  on any background
- **Classic hold-to-mine**: blocks take time to break (hardness table per
  block; bedrock unbreakable), the targeted block shows the 10-stage
  destroy overlay while you hold the button, creative mode breaks
  instantly
- Craftable **redstone lamp** lights up, **levers** toggle with a right
  click, **redstone wire** carries signal (strength 15, -1 per wire step)
- An **event bus** (block placed/broken, entity spawned/damaged, item
  collected, inventory changed, crafted) keeps UI/audio/gameplay decoupled
- Upgraded **F3 debug overlay**: FPS, XYZ, facing direction, chunk, biome,
  light, seed, save format, GUI scale, chunk queues and rendered vertex
  counts

### Voxel engine & chunk management
- 16 x 356 x 16 chunks streamed around the player with a **background
  generation thread** (terrain + lighting + meshing run off the main
  thread; the GPU upload happens on the render thread)
- **Greedy meshing**: coplanar faces of equal lighting merge into large
  quads (a 12-block flat wall meshes to ~80% fewer vertices); the shader
  re-tiles textures across merged quads via `fract()`
- Face-culled meshes with per-vertex **smooth lighting + ambient occlusion**
- Chunk load/unload, per-frame budgets, dirty-mesh re-batching, stale-task
  invalidation (world epochs)

### Procedural world generation
- Seeded value/Perlin noise: continents, hills, mountains, oceans, beaches
- **Climate biomes**: Plains, Forest, Desert and Snow (temperature +
  humidity noise), snowy mountain caps
- 3D-noise caves, **coal / iron ore veins**, rare **glowstone pockets**,
  oak trees, flowers and tall grass
- Rare **ruins** (stone-brick platform with pillars, a glowing core and a
  crafting table) placed deterministically per region
- `generatorVersion` stored in the save; the same seed always generates the
  same world (verified by a self-test)

### Physics, fluids & gravity blocks
- Swept axis-separated AABB collision (shared by player, mobs and items)
- Walking, sprinting, jumping, swimming with buoyancy, creative flight
  (double-tap Space), **fall damage**, knockback
- **Falling blocks**: sand and gravel drop when their support is removed
- **Water flow**: dig next to an ocean and it floods in — sideways spread
  carries a decreasing budget so oceans never drain (scheduled, deduped,
  budget-capped tick queue)

### Inventory & crafting
- 36-slot survival inventory (9 hotbar + 27 storage), stack merging,
  right-click split, cursor stack
- **2x2 crafting grid** in the inventory (E) and a **3x3 grid** when you
  right-click a crafting table
- Shaped recipes incl. 3x3-exclusive ones: lever, redstone lamp, glass
  batch, grass block (see the tables below)
- Blocks drop as physical item entities when broken (grass → dirt,
  stone → cobble)

### Mobs & AI
- **Pigs** wander in daylight and flee when hurt; **sheep** graze on grass
- **Zombies** spawn only in darkness, **navigate with A\* pathfinding**
  (bounded node budget, periodic replanning, jump-over obstacles), chase
  the nearest player (including networked ones) and attack in melee
- Light-level based spawn/despawn rules, mob cap, health, damage flash

### Multiplayer & networking
- **"Open to LAN"** from the Multiplayer menu (or F6 / `--host`) — other
  players join with `--connect <ip>` or through the menu
- TCP protocol with length-prefixed packets: welcome, chunk streaming
  (run-length encoded), block changes, chat, time sync, player and mob
  state at 5 Hz
- Server-authoritative blocks, interpolated remote players and mobs,
  chat with commands (`/help`, `/give`, `/time`, `/tp`, `/seed`,
  `/creative`, `/clear`), graceful disconnects, death & respawn sync

### Rendering & lighting
- **Flood-fill light propagation** (the classic algorithm): sunlight
  columns + BFS spread, torch (14), glowstone (15) and lit redstone lamp
  block light, two light channels per chunk, exact relighting on edits
- Day/night cycle drives sky brightness; caves are dark, torches glow
- Smooth per-vertex lighting + ambient occlusion, distance fog,
  animated sky: sun, moon, stars, sunset colors
- Underwater tint, damage flash, block outline on the targeted block

### Save / load system
- Auto-save every 2 minutes and on exit; F5 / F9 quick save & load
- **Region-file format v3**: edited chunks are grouped 32x32 per region
  file (`saves/world/region/r.RX.RZ.vxr`), each record gzip-compressed and
  CRC32-checked; writes are atomic (temp file + move), so a crash never
  destroys the previous copy
- `saves/world/world.meta` stores seed, generator version and time;
  `player/player.dat` and `mobs.dat` store the player and mobs
- Only modified chunks are saved; unmodified terrain regenerates
  deterministically from the seed; legacy v1/v2 `world.dat` saves still
  load (first save migrates them)

## Requirements

- **Java 17 or newer** (built with JDK 27, bytecode target 17)
- Windows / Linux / macOS (native libraries for all three are bundled)
- A GPU (or CPU driver) with OpenGL 3.3 support

## Quick start (Windows)

1. Install Java 17+ if you do not have it: https://adoptium.net
2. Double-click `AtlasCraft.jar` — the **main menu** opens; pick
   **Singleplayer** to create a world (or load your save).

From a terminal (same on Linux/macOS with `run.sh`):

```bat
java -jar AtlasCraft.jar
```

## Multiplayer in 3 steps

1. Player 1 (host): **Multiplayer → Host New World (LAN)**, or press **F6**
   in-game. The chat shows the port (default **25565**).
2. Player 2 (same LAN): **Multiplayer → Join Server**, type
   `192.168.x.x:25565` (or run `java -jar AtlasCraft.jar --connect 192.168.x.x`).
3. Same PC test: run two instances, host with `--host`, second with
   `--connect localhost`.

## Controls

| Key / mouse        | Action                                        |
|--------------------|-----------------------------------------------|
| `W` `A` `S` `D`    | Move                                          |
| Mouse              | Look around                                   |
| `Space`            | Jump / swim up / fly up                       |
| `Space` ×2         | Toggle flight                                 |
| `Shift`            | Fly down                                      |
| `Ctrl`             | Sprint                                        |
| Left click (hold)  | Mine block (with break-progress overlay) / attack mob |
| Right click        | Place block / toggle lever / open crafting table |
| `1`–`9`, wheel     | Select hotbar slot                            |
| `E`                | Inventory + 2x2 crafting (Esc/E closes)       |
| Right-click table  | 3x3 crafting screen                           |
| `T` / `/`          | Chat / command                                |
| `R`                | Respawn (when dead)                           |
| `F11`              | Toggle fullscreen (anywhere)                  |
| `F6`               | Open to LAN (multiplayer)                     |
| `F3`               | Debug overlay (FPS, heap, queues, vertices)   |
| `F5` / `F9`        | Save world / load world                       |
| `Esc`              | Pause menu (release mouse)                    |
| Close window       | Quit (auto-saves)                             |

## Command-line options

```
java -jar AtlasCraft.jar [--seed N] [--rd N] [--fresh] [--time 0..1]
                        [--host] [--connect IP[:PORT]] [--name X] [--port P]
                        [--yaw D] [--pitch D] [--ui title|create|multiplayer|
                            options|play|inv|inv3|chat|pause|dead|mine]
                        [--scene] [--debug] [--screenshot FILE] [--frames N]
java -jar AtlasCraft.jar --selftest
```

Without any of these flags the game opens the **title menu**. Passing
`--host`, `--connect`, `--ui` or `--screenshot` skips the menu (used by
tests and automation).

| Option          | Effect                                                   |
|-----------------|----------------------------------------------------------|
| `--seed N`      | Prefill the seed field / generate from a specific seed   |
| `--rd N`        | Render distance in chunks (default 6; lower it if slow)  |
| `--fresh`       | Ignore the existing save and start a new world           |
| `--time 0..1`   | Start at a specific time of day (0.30 = morning)         |
| `--host`        | Start hosting immediately (Open to LAN, default port)    |
| `--connect IP`  | Join a hosted game (`IP:PORT` supported)                 |
| `--name X`      | Your player name in multiplayer                          |
| `--port P`      | Host port (default 25565)                                |
| `--scene`       | Build the visual test scene (every block, lighting cases, water pool) east of spawn |
| `--selftest`    | Run the full engine self-test suite (800+ checks) and exit    |

## Chat commands

`/help` `/time day|night|<0-1>` `/give <block> [count]` `/tp x y z`
`/seed` `/creative` `/clear`

Try `/give redstone wire` — wait, block names are exact: `/give wire`,
`/give lever`, `/give lamp` all work (name contains match).

## Crafting recipes

2x2 (inventory, `E`):

| Input                          | Output            |
|--------------------------------|-------------------|
| 1 oak log                      | 4 oak planks      |
| coal ore + planks (vertical)   | 4 torches         |
| sand + coal ore (vertical)     | 2 glass           |
| 4 planks (2x2)                 | crafting table    |
| 4 stone (2x2)                  | 4 stone bricks    |
| 2 stone (vertical)             | 2 bricks          |
| 4 torches (2x2)                | glowstone         |
| 4 cobblestone (2x2)            | 4 stone           |

3x3 (crafting table, right-click it):

| Input                                        | Output          |
|----------------------------------------------|-----------------|
| 8 cobblestone ring + coal ore center         | 3 levers        |
| 8 stone bricks ring + glowstone center       | 2 redstone lamps|
| 8 sand ring + coal ore center                | 8 glass         |
| 8 dirt ring + water center                   | 8 grass blocks  |

Redstone in 60 seconds: place a **lever** on the ground, run **wire** from
it (needs solid ground below), put a **lamp** at the end. Right-click the
lever — wire lights up red and the lamp glows (strength 15, -1 per wire
step, so max 15 wire steps). Break/replace anything and the network
recomputes in a single pass — no update loops.

## Building from source

Option A — no Maven needed, only a JDK 17+:

```bat
build.bat        rem Windows
./build.sh       rem Linux / macOS
```

Option B — with Maven (downloads LWJGL from Maven Central automatically):

```bash
mvn package       # produces target/AtlasCraft.jar (shaded fat jar)
```

## Project structure

```
src/main/java/com/mineclone/
├── Main.java              entry point, window, frame loop, selftest
├── Game.java              game state, menus, HUD, screens, networking glue
├── Config.java            all tunable constants
├── Options.java           user settings persisted to options.txt
├── entity/
│   ├── Entity.java        base physics (AABB sweep, gravity, water, rays)
│   ├── ItemEntity.java    dropped items with magnet pickup
│   ├── Mob.java           pig/sheep/zombie AI state machines + A* follow
│   └── RemotePlayer.java  interpolated ghosts of networked players
├── inventory/
│   ├── ItemStack.java     id + count stack
│   ├── Inventory.java     36 slots, add/consume/merge rules
│   └── Crafting.java      shaped recipe matcher (2x2 and 3x3)
├── input/Input.java       keyboard, mouse, typed characters
├── net/
│   ├── Packet.java        packet ids + stream codecs
│   ├── Server.java        LAN host: authoritative world + clients
│   ├── RemoteClient.java  per-client connection state
│   └── NetClient.java     client endpoint + interpolation hooks
├── render/
│   ├── Shader.java        GL program wrapper
│   ├── TextureAtlas.java  procedurally painted 8x8 tile atlas
│   ├── WorldRenderer.java chunk VAOs, greedy-quad shader, fog, outline
│   ├── SkyRenderer.java   sun/moon/stars sky dome
│   ├── EntityRenderer.java colored-box mob/item renderer
│   └── UiRenderer.java    2D text/quads/icons for HUD + menus
├── util/
│   ├── Noise.java         seeded value/Perlin noise
│   └── Events.java        synchronous event bus
└── world/
    ├── Block.java         block registry (physics, light, shapes, drops)
    ├── Chunk.java         block/light arrays + GREEDY mesher
    ├── World.java         chunk map, streaming, ticks, redstone, rays
    ├── Coords.java        floor div/mod conversion API (ChunkPos records)
    ├── LightEngine.java   sky + block light flood fill
    ├── WorldGen.java      terrain, biomes, caves, ores, trees, ruins
    ├── AStar.java         bounded A* pathfinding over the voxel grid
    ├── RegionFile.java    32x32-chunk region files, CRC32, atomic writes
    └── SaveManager.java   v3 save format + legacy import
```

`docs/ARCHITECTURE.md` maps every reference-spec section to the code and
records the deliberate deviations (flat byte storage instead of palettes,
synchronous relight, gzip instead of Zstd, and so on).

## Self-tests

```bash
java -jar AtlasCraft.jar --selftest
```

23 headless checks: coordinate conversions, deterministic generation,
greedy-mesh reduction, A* around walls, falling blocks, bounded water,
redstone cycles, events, recipes (2x2 + 3x3), region files (negative
coordinates + corruption), v3 save round-trip, options clamping, physics,
lighting and a full server/client loopback.
