<p align="center"><img src="docs/logo.png" alt="AtlasCraft" width="640"></p>

<p align="center">
  <img src="https://img.shields.io/badge/version-alpha%200.3.0-blueviolet" alt="Version alpha 0.3.0">
  <img src="https://img.shields.io/badge/license-MIT-green" alt="License MIT">
  <img src="https://img.shields.io/badge/Java-27-orange" alt="Java 27">
  <img src="https://img.shields.io/badge/LWJGL-3.4.3-red" alt="LWJGL 3.4.3">
  <img src="https://img.shields.io/badge/built%20by%20AI%20·%201.5B%2B%20tokens-informational" alt="Built by AI - 1.5B+ tokens">
</p>

<h1 align="center">AtlasCraft</h1>

**AtlasCraft** is a Minecraft-style voxel sandbox written in **pure Java** on top of
**LWJGL 3.4.3 (OpenGL 3.3 core)** — the same libraries the real game uses. It ships
as **one runnable JAR with every library, native and asset bundled**: no installers,
no downloads, no setup. And it has one more twist:

> Every line of it was written by AI. Not assisted by AI — **built by AI**, end to
> end: engine, renderer, world generator, multiplayer, save format, music, tests,
> packaging. A human developer directed the whole thing.

---

## How this project is built

AtlasCraft is an AI-assisted rebuild of a Minecraft-like game. The developer,
**SersegMD (Mohamed Djihad Serseg)**, designs the game, directs the work and
quality-checks every build (directing largely in Darija); the code itself is
written, tested, debugged and packaged **entirely by AI coding agents** across
hundreds of iterations.

- **Models in the loop:** **GLM 5.3 Flash**, **GLM 5.3**, **GLM 5.4** and **Fable 5.2**
- **Scale:** over **1.5 billion tokens** consumed across the project so far
- **Every release is machine-verified:** a **1000+-check headless selftest suite**
  (`--selftest`), scripted smoke tests, and screenshot pixel verification of the
  rendered output

The result is not a toy demo — it is a full survival sandbox with crafting, mobs,
redstone, villages, multiplayer, an in-game computer, and a world generator that
follows a Minecraft-Java-1.18-style specification.

## Screenshots

| Plains at noon | Night falls | Title menu |
|---|---|---|
| ![](docs/screenshots/screenshot-1-plains.png) | ![](docs/screenshots/screenshot-2-night.png) | ![](docs/screenshots/screenshot-3-title-menu.png) |
| **Crafting table** | **Inventory** | **Options** |
| ![](docs/screenshots/screenshot-5-crafting-table.png) | ![](docs/screenshots/screenshot-7-inventory.png) | ![](docs/screenshots/screenshot-4-options.png) |

More captures — debug overlay, the visual test scene, forest and ocean biomes —
live in [`docs/screenshots/`](docs/screenshots/).

## Features

| Area | Highlights |
|---|---|
| **Voxel engine** | 16×356×16 chunks streamed by a background generation thread · greedy meshing (a flat wall meshes to ~80% fewer vertices) · per-vertex smooth lighting + ambient occlusion · classic flood-fill light (sky + block channels, torches 14, glowstone 15) · distance fog · animated sky with sun, moon, stars and sunset colors · underwater tint |
| **Menus & HUD** | Custom ATLASCRAFT logo, splash text and a **fixed-seed live 3D panorama** behind the menu · classic 200×20 buttons, sliders and GUI scaling · brightness/gamma slider (Moody → Bright) · options persisted to `options.txt` · hotbar, hearts, hunger, XP bar, crosshair · F3 debug overlay (FPS, XYZ, biome, light, chunk queues) · **red SersegMD boot loader** shown while assets bake |
| **World generation** | A 1.18-style spec generator (see [`docs/WORLDGEN.md`](docs/WORLDGEN.md)): **14 climate biomes**, 3D-density terrain with **cliff overhangs**, cheese/spaghetti/noodle caves, **sealed aquifers**, frozen oceans, lava lakes, uniform sea level |
| **Ores & structures** | 12+ ore features with per-feature RNG streams and vanilla-style Y envelopes — **diamond bottom-weighted deep underground**, **emerald mountains-only** · villages, desert temples, shipwrecks, icebergs, coral reefs, castles, mineshafts and dungeons (monster rooms) |
| **Gameplay** | Survival & creative (double-tap Space to fly) · hardness-based mining with the 10-stage break overlay · 2×2 and 3×3 crafting with a **recipe book** · furnace smelting · 36-slot inventory + armor slots · enchanting · **six potions** (speed, strength, regeneration, night vision, fire resistance, water base) · beds you can sleep in · XP orbs · advancement/achievement toasts |
| **Mobs & life** | **21 mob types** — pig, sheep, cow, chicken, wolf, horse, camel, llama, cat, bee, dolphin, axolotl, villager, iron/snow golem, zombie, skeleton, spider, creeper, pillager, wither · A* pathfinding, light-level spawn rules, mob cap, village raids · **all animals can swim** · boats and minecarts · arrows, snowballs, tridents, fishing rod, fireworks, wither skulls |
| **Redstone & machines** | Levers, wire (strength 15, −1 per step) and lamps · hoppers · music/note blocks · command blocks · fire spread, falling sand/gravel, copper oxidation |
| **Weather & seasons** | Rain and **thunderstorms**, day/night cycle of **15 minutes of day + 15 minutes of night** (`DAY_LENGTH = 1800 s`), and full four-season progression |
| **MineOS computer** | A working in-game computer: desktop, Notepad, and playable **Snake, Pong, Breakout, Gap, Tetris, Minesweeper** plus **MiniCraft** — a mini 2D Minecraft inside your Minecraft |
| **Multiplayer** | **Open to LAN** from the menu or F6 · TCP with length-prefixed packets, RLE chunk streaming, server-authoritative blocks · interpolated remote players and mobs · chat with commands `/help` `/give` `/time` `/tp` `/seed` `/creative` `/clear` |
| **Persistence** | Region-file format v3 (32×32 chunks per region, gzip + CRC32, atomic writes) · auto-save every 2 minutes, F5/F9 quick save & load · only edited chunks stored — the rest regenerates deterministically from the seed · legacy saves import on first save |
| **Audio** | Bundled soundtrack: **minecraft.ogg** in the menu, **os_piano.ogg** in the world · sound effects synthesized at startup · random ambient loops removed for a clean soundscape |

## World generation

The generator (`docs/WORLDGEN.md`, generator **v8**) is a faithful in-house take on
the Minecraft Java 1.18 world-gen specification, mapped onto AtlasCraft's
356-block-tall world with sea level 96:

- **Climate-parameter biome selection** — temperature, humidity, erosion and
  weirdness fields pick from 14 biomes (Ocean, Deep Ocean, Beach, River, Plains,
  Forest, Dense Forest, Desert, Jungle, Savanna, Taiga, Snowy Plains, Mountains,
  Swamp) with smooth border blending.
- **3D density terrain** — a rockiness-gated 3D noise layer raises ledges, cliff
  fronts, arches and true overhangs; surface rules run on the *actual* carved top,
  so trees and decor never float.
- **Carvers before ores** — cheese caverns, spaghetti tunnels, worms, noodles and
  winding entrances, all sampled on a seamless global lattice; lava lakes below
  y ≤ 11.
- **Aquifers** — deep pockets flood up to a local water table, then a unique
  6-neighbour seal fixpoint guarantees they can never leak into oceans or caves.
- **Per-feature ore placement** — every ore is an independent feature with its own
  RNG stream (`seed ^ chunk ^ salt`), attempts, vein shape and vanilla Y envelope:
  coal trapezoids high up, iron in three bands, diamond bottom-weighted below
  y 16, emerald only in mountain stone, lapis peaking at y 0.
- **Determinism** — every column value is a pure function of (x, z, seed); per-feature
  streams are keyed per chunk, so thread scheduling can never change a world. The
  same seed always builds the same world, and the selftest proves it.

## Getting started

**Requirements:** JDK **27 or newer**, Windows / Linux / macOS (natives for all
three are bundled), a GPU or CPU driver with OpenGL 3.3.

**Linux / macOS**

```bash
./build.sh                 # builds AtlasCraft.jar (needs only a JDK, no Maven)
./run.sh                   # or: java -jar AtlasCraft.jar
```

**Windows**

```bat
build.bat
run.bat
```

**Maven (optional):** `mvn package` produces the shaded fat jar in `target/`.

Double-clicking `AtlasCraft.jar` also works — the title menu opens, pick
**Singleplayer** to create a world.

### Command-line options

```text
java -jar AtlasCraft.jar [--seed N] [--rd N] [--fresh] [--time 0..1]
                         [--host] [--connect IP[:PORT]] [--name X] [--port P]
                         [--yaw D] [--pitch D] [--held item]
                         [--ui title|create|multiplayer|options|play|inv|inv3|
                               chat|pause|dead|mine]
                         [--scene] [--debug] [--screenshot FILE] [--frames N]
java -jar AtlasCraft.jar --selftest
```

| Option | Effect |
|---|---|
| `--seed N` | Generate from a specific seed (also prefills the Create World field) |
| `--rd N` | Render distance in chunks (default 6; lower it on weak hardware) |
| `--fresh` | Ignore the existing save and start a new world |
| `--time 0..1` | Start at a given time of day (0.30 = morning) |
| `--host` / `--connect IP` | Host a LAN world / join one (IP:PORT supported) |
| `--name X` / `--port P` | Player name / host port (default 25565) |
| `--held item` | Start holding a specific item in the hotbar |
| `--scene` | Build the visual test scene (every block, lighting cases, water pool) |
| `--screenshot FILE --frames N` | Headless capture after N frames (used by QA) |
| `--selftest` | Run the full engine self-test suite (1000+ checks) and exit |

## Controls

| Key / mouse | Action |
|---|---|
| `W` `A` `S` `D` | Move |
| Mouse | Look around |
| `Space` | Jump / swim up / fly up |
| `Space` ×2 | Toggle flight (creative) |
| `Shift` | Fly down / sneak |
| `Ctrl` | Sprint |
| Left click (hold) | Mine block (break-progress overlay) / attack mob |
| Right click | Place block / use item / open crafting table |
| `1`–`9`, wheel | Select hotbar slot |
| `E` | Inventory + 2×2 crafting (Esc/E closes) |
| Right-click table | 3×3 crafting screen |
| `T` / `/` | Chat / command |
| `R` | Respawn (when dead) |
| `F11` | Toggle fullscreen |
| `F6` | Open to LAN (multiplayer) |
| `F3` | Debug overlay (FPS, heap, queues, vertices) |
| `F5` / `F9` | Save world / load world |
| `Esc` | Pause menu (release mouse) |
| Close window | Quit (auto-saves) |

## Project layout

```text
mineclone/
├── README.md            this file
├── LICENSE              MIT
├── pom.xml              optional Maven build (fat jar via mvn package)
├── build.sh / build.bat one-command builds — need only a JDK
├── run.sh / run.bat     launchers (JVM flags pre-tuned)
├── docs/
│   ├── ARCHITECTURE.md  spec-to-code map + documented deviations
│   ├── WORLDGEN.md      the world-generation spec (generator v8)
│   ├── logo.png         the ATLASCRAFT wordmark
│   └── screenshots/     title, biomes and UI captures
├── libs/                LWJGL 3.4.3 + JOML 1.10.8 jars (Win/Linux/macOS natives)
├── scripts/             helper tooling (render-orientation verifier)
└── src/main/
    ├── java/com/mineclone/    the engine — 105 Java files
    │   ├── Main / Game        entry point, frame loop, menus, HUD, screens
    │   ├── world/             chunks, gen v8, light engine, save v3, physics
    │   ├── render/            atlas, greedy mesher, sky, mobs, UI
    │   ├── entity/            mobs with A*, boats, minecarts, projectiles
    │   ├── inventory/         items, stacks, crafting + recipes
    │   ├── net/               LAN server/client, packets, interpolation
    │   ├── audio/             synthesized SFX + the two OST tracks
    │   ├── minigame/          MineOS and its apps
    │   ├── data/              recipes, loot, tags, advancements (JSON rules)
    │   └── qa/                the selftest suites (1000+ checks)
    └── resources/             bundled music, sprites, skins and data rules
```

## Verification

```bash
java -jar AtlasCraft.jar --selftest
```

The headless selftest suite runs **1000+ checks** covering coordinate conversions,
deterministic generation (chunk-order, diamond/envelope and biome-restriction
regressions), greedy-mesh reduction, A* around walls, falling blocks, bounded
fluids, redstone cycles, events, recipes, region files with negative coordinates
and corruption, save round-trips, options clamping, physics, lighting, the MineOS
apps and a full server/client loopback. Every release also passes scripted smoke
tests and screenshot pixel verification before the JAR is stamped.

## Developer

Crafted by **SersegMD** (Mohamed Djihad Serseg) — directed by a human, built by AI.

<p align="center">
  <a href="https://sersegmd.space"><img src="https://img.shields.io/badge/Website-sersegmd.space-0969da?logo=about.me&logoColor=white" alt="Website"></a>
  <a href="https://x.com/sersegmd"><img src="https://img.shields.io/badge/X-%40sersegmd-000000?logo=x&logoColor=white" alt="X"></a>
  <a href="https://linkedin.com/in/mohamed-djihad-serseg-a42a5b42a"><img src="https://img.shields.io/badge/LinkedIn-Mohamed%20Serseg-0A66C2?logo=linkedin&logoColor=white" alt="LinkedIn"></a>
  <a href="https://github.com/sersegmd"><img src="https://img.shields.io/badge/GitHub-sersegmd-181717?logo=github&logoColor=white" alt="GitHub"></a>
</p>

## License

AtlasCraft is released under the [MIT License](LICENSE) —
Copyright © 2026 SersegMD (Mohamed Djihad Serseg).
