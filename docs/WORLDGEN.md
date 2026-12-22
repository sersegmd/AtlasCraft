# World Generation (AtlasCraft, generator v9)

Deterministic overworld generator for the 356-block-tall, sea-level-96 world.
This document maps the implementation to
`/home/z/my-project/upload/Minecraft_World_Generation_Specification.md`
(the "spec"; references are spec sections). Code lives in
`src/main/java/com/mineclone/world/WorldGen.java` (terrain, biomes, ores,
structures) and `world/Caves.java` (carvers, the vanilla→game Y mapping).

> **v9 (spec §10 stage order).** Ore veins now run right after the
> carve/aquifer/surface pass and BEFORE structures and vegetation
> (`GENERATOR_VERSION = 9`). `SaveManager.GENERATOR_VERSION` must be kept
> in sync (also bump it to 9) — old saves regenerate on load.

## Vertical mapping (v2g)

The game world is `0..355` with `Config.SEA_LEVEL = 96`. Vanilla 1.21 data is
authored for `-64..320` with sea level 63. **`Caves.v2g(v)` is the single
conversion point**:

```
v2g(v) = SEA_LEVEL + round((v - 63) * 96/128)      // 0.75 blocks per vanilla block
```

Anchors: `v2g(-64)=1` (bedrock floor), `v2g(0)=49` (deepslate full),
`v2g(63)=96` (sea level, exact), `v2g(320)=289` (build limit). All vanilla
bands quoted below are vanilla Y; every envelope in code is mapped through
`v2g` once, at table-construction time.

## Pipeline (spec 10)

1. **Climate fields & biomes** (spec 3.1) — pure global functions of `(x, z)`
   (lower resolution than blocks, no chunk-local restarts):
   * `temperature` / `humidity` — fbm2, ~1/600 scale.
   * `erosion` — fbm2 at 1/1400 scale, `-1` jagged .. `+1` flat. Low erosion
     lowers the mountain-chain gate (more MOUNTAINS/hills), tips temperate
     biomes toward wooded dales; high erosion flattens toward plains.
   * `weirdness` — fbm2 at 1/400 scale. Rare-variant driver: loosens the
     swamp gate in high-weirdness pockets and swaps surface patches
     (grass→podzol/coarse dirt, desert sand→gravel). No new biome names.
   * `biomeOf` combines continentalness, river fade, mountain-chain factor,
     final height and the four fields above with smooth thresholds — borders
     blend seamlessly; identity stays discrete for feature rules. All 14
     biome names: OCEAN, DEEP_OCEAN, BEACH, RIVER, PLAINS, FOREST,
     DENSE_FOREST, DESERT, JUNGLE, SAVANNA, TAIGA, SNOWY_PLAINS, MOUNTAINS,
     SWAMP.
2. **Base terrain** (spec 3.2) — TerraForged-style 2D stack
   (continentalness → region populators → mountain chains → rivers →
   radius-2 smoothing) producing the base height `h` per column.
3. **3D density shaping** (spec 3.2) — a *rockiness* factor (terrain-region
   kind, mountain-chain factor, altitude boost, local slope) gates the 3D
   layer; plains/steppe get exactly none:
   * effective ground `h1 = h + rockiness·9·perlin3` (cliff/overhang delta);
     `heightAt()` returns `h1` and stays a pure `(x, z, seed)` function.
   * above `h1`, rocky columns fill solid where a 2-octave perlin3 combo
     (std-normalized, σ≈0.5) beats a threshold that rises with height
     (`0.32 + 0.038·k`), capped at 10 blocks — ledges, cliff fronts, small
     arches (unsupported cells need extra noise to "bridge").
   * surface rules run on the **true top solid** computed after carving:
     grass/sand/snow tops, stone cliff fronts, dirt beneath; trees and decor
     anchor on that top, never on the formula height.
4. **Carvers** (`Caves.carve`, ravines) — cheese caverns, spaghetti tunnels
   and worms, noodles, winding entrance funnels (gated to dry land), lava
   lakes at y ≤ 11. All fields sampled on a global 4-block lattice with
   trilinear interpolation — no seams.
5. **Aquifers** (spec 4) — see below.
6. **Surface rules** — biome surface + subsurface layers, frozen-ocean ice.
7. **Ores** (spec 5/6) — see table below. Ore veins run immediately after
   the carve/aquifer/surface pass so cave walls expose fresh ore faces
   (spec 10 step 7: ores before structures and vegetation).
8. **Structures** — ruins, mineshafts, desert temples, shipwrecks,
   icebergs, coral reefs, castles, monster rooms; each on its own seeded
   region roll, never on the ore/vegetation streams. Villages stay LAST
   (structure-specific terrain adjustment: they clear their footprint).
9. **Vegetation & decoration** (spec 10 step 9) — trees, bee nests (right
   after trees — nests hang on trunks), ground plants; ground checks
   against the carved surface. Trees are planted strictly inside the chunk
   with a **feature margin**: every canopy type fits its inset (jungle
   trunks need 3 blocks of clearance, all other canopies fit the existing
   2-block inset), so canopies are never cut at a chunk border (spec 8).
10. **Metadata** — `maxSolidY` upper-bound hint (caller re-verifies).

## Aquifer rules (spec 4)

After carving, deep air pockets in the band `y 40..SEA_LEVEL-12` are flooded:

* A pocket floods only if it has a solid floor and a solid ceiling at or
  below the **local aquifer table** — a grid-quantized (12-block cells)
  smooth global level (~54 ± 8).
* A 6-neighbour **seal fixpoint** (unique greatest closed set, so sweep
  order cannot change the result) then removes any water cell not fully
  surrounded by solid-or-water. Survivors are hermetically sealed: they
  never connect to the ocean, never drain out of cave entrances, and no
  new exposed water surface can appear — the world keeps its single
  natural water plane.
* Open pockets (ceiling above the table) stay dry; pockets touching lava
  stay dry; deep lava lakes are untouched.

## Ore table (spec 5/6)

Each ore is an independent FEATURE: per-feature RNG stream
`seed ^ chunkX·C1 ^ chunkZ·C2 ^ per-ore-salt` (adding an ore never
reshuffles the others), `attempts_per_chunk` attempts, each sampling
x/z in-chunk and y from the entry's distribution, then a small random-walk
blob vein replacing **only STONE/DEEPSLATE** (stone cells get the ore,
deepslate cells the deep variant). Exposure policy: `discard_on_air`
chance applied when any in-chunk neighbour is air/water/lava (vanilla
buried-ore behaviour; diamond 0.8, gold/coal 0.5). Vanilla Y envelopes are
mapped through `v2g` at table build time. `relative rarity` below is the
spec's *custom approximation* multiplier baked into the attempt counts —
not an official Mojang probability.

| feature | attempts/vein | vanilla Y | distribution | notes |
|---|---|---|---|---|
| granite/diorite/andesite | 64 / 2 | 0..60 | uniform | stone variants |
| tuff | 64 / 2 | -64..0 | uniform | deepslate zone |
| dirt / gravel | 33 / 7,14 | 0..160 / -64..320 | uniform |
| coal | 20 / 17 | -64..320 | trapezoid 80..160 | low at depth |
| copper | 16 / 20 | -16..112 | trapezoid 40..56 | peak mid-band |
| iron_upper | 9 / 90 | 80..384 | trapezoid 200..256 | mountain-rich |
| iron_middle | 10 / 10 | -24..56 | trapezoid 8..24 | main band |
| iron_small | 4 / 10 | -64..72 | uniform | |
| gold | 4 / 8 | -64..32 | trapezoid -24..-8 | bottom-weighted |
| gold_badlands | 20 / 9 | 32..256 | uniform | mesa columns only |
| redstone | 8 / 8 | -64..15 | bottom-weighted | |
| diamond | 7 / 4 | -64..16 | bottom-weighted | rare; 0.8 discard on air |
| lapis | 2 / 7 | -64..64 | triangular (peak Y=0) | |
| emerald | 6 / 1 | -16..320 | uniform | MOUNTAINS only, buried ≥8 under the true surface |

Distributions: `uniform` flat over the band; `trapezoid` plateau with
linear ramps (equal plateau bounds → triangular); `bottom-weighted`
rejection sampling with weight `(maxY − y) / span` (deeper = likelier).

## Frozen oceans (spec 7)

Ocean columns whose climate temperature is below the snowy threshold
(`-0.15`, the same gate as SNOWY_PLAINS/TAIGA) get a PACKED_ICE sheet on
the sea: always the surface cell, 25% of columns a second cell below it.
The sheet **replaces** the top water cells, so the single global water
plane is preserved — the top water block sits `SEA_LEVEL − iceThickness`.
Consistent with the iceberg-field regions (taller bergs, blue-ice cores).

## Water level contract

`SEA_LEVEL (96)` is the one natural water surface level in the world
(vanilla sea 63 via `v2g`). Exposed natural water (water with air above)
always sits at `SEA_LEVEL`; frozen sheets cap the same plane; aquifers are
sealed sub-surface volumes, not a second level.

## Determinism (spec 1.5, 11)

* Every per-column value (heights, climate, biomes, entrances) is a pure
  function of world coordinates + seed — global noise coordinates only.
* Per-feature streams are keyed `(seed, feature salt, chunkX, chunkZ)`;
  thread scheduling cannot change outcomes.
* The striped column cache (64 stripes, per-stripe locks) stores pure
  values; cache growth/clearing only recomputes, never changes results.
* 3D noise is evaluated only in the surface band (rocky columns, ≤10
  cells) and inside the cave lattices — chunk generation stays fast.
* Regression coverage: `qa/WorldGenSpecTests` (wired into the `--selftest`
  sequence) checks chunk-order determinism, diamond bottom-weighting,
  emerald biome restriction, ore host purity, the ocean water plane
  (incl. frozen sheets), the 3D-overhang proof, the badlands gold bonus
  (spec 13), the ore Y-envelope bands (spec 5.2/13) and the river water
  plane (spec 7).
* NOTE: the transient profiling hooks (`WorldGen.PROF`/`DBG` fields,
  `profReset()`) were removed before ship — the generator has no debug
  globals left.

## Spec-compliance checklist

| spec item | status |
|---|---|
| 1 deterministic, versioned (`GENERATOR_VERSION = 9`, mirrors SaveManager) | ✔ |
| 2 16×16 chunks, bedrock floor with ragged profile, height 356 | ✔ |
| 3.1 climate vector incl. erosion + weirdness, 14 biomes, smooth blend | ✔ |
| 3.2 3D density overhangs (rockiness-gated, capped, natural) | ✔ |
| 3.3 exposure-aware surface rules on the true top solid | ✔ |
| 4 carvers before ores; aquifer flooding; deep lava lakes kept | ✔ |
| 5.1 attempts/vein/envelope/host/exposure/biome fields per ore | ✔ |
| 5.2 modern vertical tendencies (table above) | ✔ |
| 5.3 diamond deep, bottom-weighted, small veins, air-suppressed | ✔ |
| 6 feature pipeline (attempts → biome gate → y sample → vein → host+exposure rules), clips to chunk | ✔ |
| 7 single sea level, rivers at the plane, frozen where cold, beaches via surface rules | ✔ |
| 8 vegetation after terrain, per-feature streams, valid ground, canopy margin (no cut canopies) | ✔ |
| 9 structures on separate region rolls with own salts | ✔ |
| 10 pipeline order (climate → terrain → carve → aquifers → surface → **ores → structures → vegetation**) | ✔ (v9) |
| 11 global noise coords, order-independence regression test | ✔ |
| 13 badlands gold > normal (qa g); ore Y envelopes (qa h); river plane (qa i); ore never replaces air/fluid/bedrock; diamond rises toward bottom; emerald mountains-only (qa suite) | ✔ |

Known custom approximations (documented, not Mojang-exact): ore attempt
counts encode the spec's `relative rarity` multipliers; the 3D density
layer uses one rockiness-gated noise band instead of vanilla's full
density-function stack; aquifer flooding uses a seal fixpoint instead of
per-voxel fluid levels.
