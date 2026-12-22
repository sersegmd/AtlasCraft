package com.mineclone.world;

import com.mineclone.Config;
import com.mineclone.util.Noise;

import java.util.Random;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Deterministic world generator - TerraForged (reterraforged) adapted pipeline
 * (per /assets_work/ANALYSIS_4_terrain.md, the user's "Terrain Rules" file).
 *
 * Every per-column value is a PURE function of world coordinates + seed, so
 * biomes and terrain are identical across chunk borders and seeds:
 *
 *   1. CONTINENTALNESS  - Worley cell edge (12000-block grid, jitter 0.7,
 *      domain-warped) mapped with the TerraForged control points
 *      deepOcean .10 / shallow .25 / beach .326 / coast .448 (R6).
 *   2. TERRAIN REGIONS  - Worley cells ~1200 blocks; each region rolls one
 *      terrain populator (plains/steppe/hills/dales/plateau/badlands/
 *      torridonian) from the TerraForged weights, borders always blend from
 *      plains via regionEdge^1.5 (R8).
 *   3. TERRAIN SHAPES   - the exact extracted noise stacks (frequencies,
 *      octaves, lacunarity, gain, double domain warps) with amplitudes
 *      rescaled to our sea-96 world (R9).
 *   4. MOUNTAIN CHAINS  - PerlinRidge weight-feedback mountains blended over
 *      the land through a warped Worley chain mask (R2 + Heightmap.java:271).
 *   5. RIVERS           - perlin-ridge channels ~8-20 blocks wide carved to
 *      sea-2 with low banks, faded with continentalness (sanctioned simpler
 *      alternative to the stateful segment networks).
 *   6. SMOOTHING        - radius-2 heightmap blur (weights 1-d2/r2, rate 0.9,
 *      height-faded, rivers/mountains hold shape) kills hard cliffs (R12).
 *   7. BIOMES           - the full climate vector: temperature/humidity with
 *      altitude cooling and coastal moisture, plus erosion (low-freq fbm:
 *      raises MOUNTAINS likelihood where low, flattens toward plains where
 *      high) and weirdness (mid-freq: rare variant patches / odd swamp
 *      pockets) - all smooth global noise, no seams (spec 3.1).
 *   8. STRATA           - deepslate below the vanilla-mapped depth, plus
 *      tuff/calcite/gravel accents (R16).
 *   9. 3D DENSITY SHAPING (spec 3.2) - a rockiness factor (terrain region
 *      kind, mountain chain factor, local slope, high-altitude boost)
 *      gates a 3D cliff/overhang layer: the effective ground is the height
 *      plus a 3D-noise delta, and a capped ~10-block band above it fills
 *      where 3D noise beats a height-rising threshold (ledges, cliff
 *      fronts, small arches). Plains/forest stay smooth heightmap.
 *      heightAt() returns the common-case surface (h1); generate() applies
 *      surface rules to the TRUE top solid (grass/snow on ledge tops,
 *      stone cliff fronts, dirt under them).
 *  10. AQUIFERS (spec 4) - after carving, sealed deep chambers (y 40..
 *      sea-12) whose ceiling sits under the local grid-quantized aquifer
 *      table flood with WATER sources; open pockets stay dry so the world
 *      keeps its single natural water level. Deep lava lakes unchanged.
 *  11. FROZEN OCEANS - PACKED_ICE sheet (1 block, occasional 2) on ocean
 *      columns colder than the snowy threshold, consistent with icebergs.
 *  12. ORES - one documented ORES table (spec 5/6): per-feature attempts,
 *      vein size, v2g-mapped y envelopes, uniform/trapezoid/bottom-weighted
 *      distributions, host + exposure policies, biome filters and a
 *      per-ore RNG salt so features never reshuffle each other.
 *
 * Caves and structures run around the middle of the pipeline (see Caves.java
 * for the fixed vanilla-1.21-style cave suite with real surface entrances);
 * the full order is: climate/biomes -> terrain body + 3D shaping -> carve
 * (caves/ravines) -> aquifers -> true-top surface rules -> ores -> decor/
 * structures (spec section 10).
 */
public final class WorldGen {
    public enum Biome {
        OCEAN, DEEP_OCEAN, BEACH, RIVER,
        PLAINS, FOREST, DENSE_FOREST, DESERT,
        JUNGLE, SAVANNA, TAIGA, SNOWY_PLAINS,
        MOUNTAINS, SWAMP
    }

    /** Terrain generator version (keep in sync with SaveManager). F3: bumped
     *  5 -> 6 for the patchAt hash-channel fix. E6: bumped 6 -> 7 for the
     *  cave rework (winding entrances, region-free tunnels, uniform water
     *  level - village water no longer sits on hillsides). V8: the worldgen
     *  spec overhaul - climate erosion/weirdness, 3D density shaping
     *  (overhangs/cliffs), aquifers, documented ORES table, frozen-ocean
     *  ice sheet. V9: spec 10 stage order - ores now run right after the
     *  carve/aquifer/surface pass, BEFORE structures and vegetation.
     *  Old saves regenerate (SaveManager gates on this). */
    public static final int GENERATOR_VERSION = 9;

    // ---- World types ---------------------------------------------------------

    /** Normal generator (climate terrain, caves, villages, ...). */
    public static final String TYPE_DEFAULT = "default";
    /** Flat generator: bedrock + 3 dirt layers + grass top, nothing else
     *  grows/carves. */
    public static final String TYPE_FLAT = "flat";

    /** Surface height of a flat world (the grass block layer). y=0 is
     *  bedrock, y = 1..3 are dirt and y = FLAT_SURFACE is the grass top, so
     *  heightAt() reports 4 and players spawn right on top of the lawn. */
    public static final int FLAT_SURFACE = 4;

    private final Noise noise;
    private final Caves caves;
    private final long seed;
    /** "default" (terrain) or "flat" (bedrock + dirt + grass slab). */
    private final String worldType;

    public WorldGen(long seed) {
        this(seed, TYPE_DEFAULT);
    }

    public WorldGen(long seed, String worldType) {
        this.seed = seed;
        this.worldType = (worldType == null || worldType.isBlank())
                ? TYPE_DEFAULT : worldType;
        this.noise = new Noise(seed);
        this.caves = new Caves(seed);
    }

    /** The generator kind this world uses ("default" or "flat"). */
    public String worldType() {
        return worldType;
    }

    public boolean isFlat() {
        return TYPE_FLAT.equals(worldType);
    }

    public long seed() {
        return seed;
    }

    // ------------------------------------------------------------------------
    // TerraForged constants (ANALYSIS_4 section c, Presets.java:135)
    // ------------------------------------------------------------------------

    /** Continent edge control points (Presets.java:135). */
    static final double CONT_DEEP   = 0.10;
    static final double CONT_SHALLOW = 0.25;
    static final double CONT_BEACH  = 0.326;
    static final double CONT_COAST  = 0.448;
    static final double CONT_INLAND = 0.5;
    static final double CONT_CELL   = 12000;   // tectonicScale = continentScale*4
    static final double CONT_JITTER = 0.7;
    static final double REGION_CELL = 1200;    // terrainRegionSize
    static final double CHAIN_CELL  = 2250;    // mountain chain mask cells

    /** Terrain region kinds (weights = Presets.java:141-149 order; volcano
     *  skipped per the feasibility table). Border terrain is always plains. */
    static final int K_PLAINS = 0, K_STEPPE = 1, K_HILLS1 = 2, K_HILLS2 = 3,
            K_DALES = 4, K_PLATEAU = 5, K_BADLANDS = 6, K_TORRIDONIAN = 7;
    private static final float[] KIND_W = {2f, 1f, 2f, 1.5f, 1.5f, 1.5f, 1f, 2f};
    private static final float KIND_TOTAL;
    static {
        float t = 0;
        for (float w : KIND_W) t += w;
        KIND_TOTAL = t;
    }

    /** Vertical amplitudes (blocks above sea). The TerraForged formulas use
     *  normalized heights x356 (e.g. plains 0.15*356=53, mountains 1.3*356);
     *  they are rescaled here so peaks stay well below the chunk top while
     *  keeping the RELATIVE proportions between populators. */
    static final float AMP_PLAINS      = 24f;    // 0.15 rel  (gentle +-12)
    static final float AMP_STEPPE      = 13f;    // 0.08 rel
    static final float AMP_HILLS1      = 80f;    // 0.6 rel
    static final float AMP_HILLS2      = 70f;
    static final float AMP_DALES       = 55f;    // 0.4 rel
    static final float AMP_PLATEAU     = 55f;    // 0.475 rel
    static final float AMP_BADLANDS    = 45f;    // 0.55 rel
    static final float AMP_TORRIDONIAN = 45f;    // 0.5 rel
    static final float AMP_MOUNTAINS   = 180f;   // 1.3 rel, clamped to stay < chunk top

    /** Smoothing filter (R12): radius 2, rate 0.9. */
    static final double SMOOTH_RATE = 0.9;

    /** Rare surface patches (mycelium / podzol) on a ~380-block cell grid. */
    static final int PATCH_NONE = 0, PATCH_MYCELIUM = 1, PATCH_PODZOL = 2;

    // ---- 3D density shaping constants (spec 3.2) -----------------------------
    /** Ledge/overhang band: filled cells above the effective ground, capped. */
    static final int OVERHANG_CAP = 10;
    /** Rockiness a column needs before the band layer activates. */
    static final double OVERHANG_ROCK_MIN = 0.55;
    /** Band noise threshold at the band bottom + rise per block upwards
     *  (higher layers need stronger noise, so ledges thin out naturally).
     *  The thresholds are calibrated for a std-normalized noise field
     *  (sigma ~ 0.5): the raw perlin3 combo used by the band only reaches
     *  sigma ~ 0.27 and its extreme tails are thin, so with the raw
     *  amplitudes the threshold was NEVER beaten - zero overhangs world
     *  wide (V8 fix). BAND_GAIN std-normalizes the combo like the cave
     *  fields do (Caves.entranceAt style /0.292 scaling); 0.32 + 0.038
     *  measured: ledges on ~7% of mountain columns (~3 cells each, cap
     *  respected), plains/steppe untouched. */
    static final double OVERHANG_TH0 = 0.32;
    static final double OVERHANG_TH_RISE = 0.038;
    /** Std-normalization gain for the band's 2-octave perlin3 combo
     *  (measured sigma 0.271 -> 0.50). */
    static final double BAND_GAIN = 1.85;
    /** Early-out cut for the first octave: the second octave can add at
     *  most 0.5 * BAND_GAIN * ~1.0 (its own max) ~ 0.93, so a first-octave
     *  value below th - 0.95 can never reach the threshold at all. */
    static final double OVERHANG_CUT = 0.95;
    /** Extra noise needed to bridge an unsupported gap (small arches). */
    static final double OVERHANG_BRIDGE = 0.22;

    // ---- Aquifer constants (spec 4) ------------------------------------------
    /** Aquifer band: deep carved chambers between these internal y values. */
    static final int AQU_MIN_Y = 40;
    /** Local aquifer table grid (blocks): one flat water level per cell. */
    static final int AQU_GRID = 12;
    /** Seal fixpoint round cap (converges in 1-3 rounds on real pockets). */
    static final int AQU_MAX_ROUNDS = 12;

    // seed salts (TerraForged Seed.next() style, one per map)
    private static final long SALT_CONT   = 0xC0CE770L;
    private static final long SALT_REGION = 0x9E67E00L;
    private static final long SALT_CHAIN  = 0x3A17C00L;
    private static final long SALT_PATCH  = 0xFA7E500L;

    /** Immutable per-column terrain sample (pure function of x/z + seed). */
    private static final class Col {
        final float h;         // raw (unsmoothed) surface height, clamped
        final float cont;      // continentalness edge 0..1
        final float river;     // river fade 0..1 (1 = channel centre)
        final float mountain;  // mountain chain blend 0..1
        final int kind;        // terrain region kind

        Col(float h, float cont, float river, float mountain, int kind) {
            this.h = h;
            this.cont = cont;
            this.river = river;
            this.mountain = mountain;
            this.kind = kind;
        }
    }

    private static final class Worley {
        double edge;   // 1 - d1/d2 in [0, ~1]
        long id;       // hash of the nearest cell
    }

    // ------------------------------------------------------------------------
    // Small deterministic helpers
    // ------------------------------------------------------------------------

    private static double clamp01(double v) {
        if (v < 0) return 0;
        if (v > 1) return 1;
        return v;
    }

    private static double smoothstep(double a, double b, double x) {
        double t = (x - a) / (b - a);
        if (t < 0) t = 0;
        if (t > 1) t = 1;
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static long hash2(int x, int z, long seed) {
        long h = (x * 0x2F9E6B33B75EA16DL) ^ (z * 0x9E3779B97F4A7C15L) ^ seed;
        h ^= (h >>> 30);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        h *= 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return h;
    }

    /** Three independent 0..1 windows of a 60-bit hash. */
    private static double hash01(long h, int k) {
        return ((h >>> (k * 20)) & 0xFFFFFL) * (1.0 / 1048575.0);
    }

    /** Jittered Worley lookup: edge = 1 - d1/d2 of the two nearest cell
     *  points (EUCLIDEAN, 3x3 cell neighbourhood), plus the nearest cell id
     *  (NoiseUtil.cell / WorleyEdge, ANALYSIS_4 R6/R8).
     *  PERF: returns a per-thread scratch object - every caller consumes the
     *  result immediately (edge/id copied into locals) before the next
     *  worleyEdge call on the same thread, so reuse is safe and the old
     *  per-call allocation is gone. */
    private static final ThreadLocal<Worley> WORLEY_SCRATCH =
            ThreadLocal.withInitial(Worley::new);

    private Worley worleyEdge(double x, double z, double size, double jitter, long salt) {
        Worley w = WORLEY_SCRATCH.get();
        int cx = (int) Math.floor(x / size);
        int cz = (int) Math.floor(z / size);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        long id = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ix = cx + dx, iz = cz + dz;
                long hs = hash2(ix, iz, seed ^ salt);
                double jx = 0.5 + (hash01(hs, 0) - 0.5) * jitter;
                double jz = 0.5 + (hash01(hs, 1) - 0.5) * jitter;
                if (salt == SALT_CONT && ix == 0 && iz == 0) {
                    // spawn anchor cell: the world origin sits exactly on its
                    // point, so (0,0) is always deep inland for any seed
                    jx = 0.5;
                    jz = 0.5;
                }
                double px = (ix + jx) * size;
                double pz = (iz + jz) * size;
                double ax = x - px, az = z - pz;
                double d = Math.sqrt(ax * ax + az * az);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                    id = hs;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        Worley w2 = w;
        w2.edge = d2 > 1e-9 ? Math.max(0.0, 1.0 - d1 / d2) : 0.0;
        w2.id = id;
        return w2;
    }

    // ------------------------------------------------------------------------
    // STEP 1 - Continentalness (R6 / ContinentGenerator.java:37-60)
    // ------------------------------------------------------------------------

    /** Worley-cell continentalness with coast-shape modulation; 0..1. */
    private double continent(int x, int z) {
        Worley w = worleyEdge(x + 6000.0, z + 6000.0, CONT_CELL, CONT_JITTER, SALT_CONT);
        double edge = clamp01((w.edge - 0.2) / 0.8);
        if (edge < CONT_INLAND) {
            // coast shape: simplex+0.65 applied only below the inland point
            double shape = clamp01(noise.fbm2(x * (1.0 / 6000.0) + 11.7,
                    z * (1.0 / 6000.0) - 87.3, 2, 2.0, 0.5) * 0.5 + 0.65);
            edge *= shape;
        }
        return edge;
    }

    // ------------------------------------------------------------------------
    // STEP 2 - Terrain regions (R8 / RegionModule.java:22-91)
    // ------------------------------------------------------------------------

    /** Terrain region lookup: edge 0..1 (border -> interior) + region id. */
    private Worley regionAt(int x, int z) {
        double wx = x + noise.fbm2(x * (1.0 / 400.0) + 313.1, z * (1.0 / 400.0) - 171.7,
                1, 2.0, 0.5) * 200.0;
        double wz = z + noise.fbm2(x * (1.0 / 400.0) - 431.3, z * (1.0 / 400.0) + 99.1,
                1, 2.0, 0.5) * 200.0;
        return worleyEdge(wx, wz, REGION_CELL, CONT_JITTER, SALT_REGION);
    }

    private static int pickKind(long id) {
        double r = hash01(id, 2);
        double acc = 0;
        for (int k = 0; k < KIND_W.length; k++) {
            acc += KIND_W[k];
            if (r * KIND_TOTAL < acc) return k;
        }
        return K_PLAINS;
    }

    // ------------------------------------------------------------------------
    // STEP 3 - Terrain shape populators (R9 / Populators.java, exact noise
    // stacks; amplitudes rescaled to the sea-96 world - see AMP_* comments)
    // ------------------------------------------------------------------------

    /** PLAINS (makePlains:111-128): perlin(250,1) x alpha(perlin(500,3oct
     *  lac 3.75), 0.45), double-warped (62,3oct,62)+(256,1oct,256). */
    private double plainsShape(int x, int z) {
        double w1x = noise.fbm2(x * (1 / 62.0) + 71.3, z * (1 / 62.0) + 12.9, 3, 2.0, 0.5) * 62.0;
        double w1z = noise.fbm2(x * (1 / 62.0) - 45.1, z * (1 / 62.0) - 301.7, 3, 2.0, 0.5) * 62.0;
        double w2x = noise.perlin2(x * (1 / 256.0) + 909.7, z * (1 / 256.0) + 515.3) * 256.0;
        double w2z = noise.perlin2(x * (1 / 256.0) - 77.1, z * (1 / 256.0) - 219.9) * 256.0;
        double wx = x + w1x + w2x, wz = z + w1z + w2z;
        double p = noise.fbm2(wx * (1 / 250.0), wz * (1 / 250.0), 1, 2.0, 0.5) / 0.75;
        double swell = (noise.fbm2(wx * (1 / 500.0) + 666.6, wz * (1 / 500.0) + 333.3, 3, 3.75, 0.5) / 0.75) * 0.5 + 0.5;
        double a = clamp01(swell) * 0.45 + 0.55;               // alpha(x, 0.45) = x*a + (1-a)
        return p * a * AMP_PLAINS;
    }

    /** STEPPE (makeSteppe:90-109): plains shape at 0.08 relative amplitude. */
    private double steppeShape(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 62.0) + 311.7, z * (1 / 62.0) + 512.9, 3, 2.0, 0.5) * 62.0;
        double wz = z + noise.fbm2(x * (1 / 62.0) - 145.1, z * (1 / 62.0) - 101.7, 3, 2.0, 0.5) * 62.0;
        double p = noise.fbm2(wx * (1 / 250.0), wz * (1 / 250.0), 1, 2.0, 0.5) / 0.75;
        double swell = (noise.fbm2(wx * (1 / 500.0) + 166.6, wz * (1 / 500.0) + 733.3, 3, 3.75, 0.5) / 0.75) * 0.5 + 0.5;
        double a = clamp01(swell) * 0.30 + 0.70;
        return p * a * AMP_STEPPE;
    }

    /** HILLS1 (makeHills1:174-186): perlin(200,3) x alpha(billow(400,3),0.5),
     *  warps (30,3oct,20)+(400,3oct,200). */
    private double hills1Shape(int x, int z) {
        double w1x = noise.fbm2(x * (1 / 30.0) + 21.3, z * (1 / 30.0) + 82.9, 3, 2.0, 0.5) * 20.0;
        double w1z = noise.fbm2(x * (1 / 30.0) - 65.1, z * (1 / 30.0) - 201.7, 3, 2.0, 0.5) * 20.0;
        double w2x = noise.fbm2(x * (1 / 400.0) + 501.7, z * (1 / 400.0) - 77.3, 3, 2.0, 0.5) * 200.0;
        double w2z = noise.fbm2(x * (1 / 400.0) - 117.1, z * (1 / 400.0) + 333.9, 3, 2.0, 0.5) * 200.0;
        double wx = x + w1x + w2x, wz = z + w1z + w2z;
        double p = noise.fbm2(wx * (1 / 200.0), wz * (1 / 200.0), 3, 2.0, 0.5) / 0.75;
        double b = noise.billow2(wx * (1 / 400.0) + 88.8, wz * (1 / 400.0) - 44.4, 3, 2.0, 0.5);
        double a = b * 0.5 + 0.5;                              // alpha(billow, 0.5)
        return p * a * AMP_HILLS1;
    }

    /** HILLS2 (makeHills2:188-205): cubic-ish(128,2) x alpha(perlin(32,4),0.075)
     *  x alpha(ridge(512,2),0.8), same warps as hills1. */
    private double hills2Shape(int x, int z) {
        double w1x = noise.fbm2(x * (1 / 30.0) + 91.7, z * (1 / 30.0) + 47.1, 3, 2.0, 0.5) * 20.0;
        double w1z = noise.fbm2(x * (1 / 30.0) - 155.9, z * (1 / 30.0) - 301.3, 3, 2.0, 0.5) * 20.0;
        double w2x = noise.fbm2(x * (1 / 400.0) + 611.3, z * (1 / 400.0) + 91.9, 3, 2.0, 0.5) * 200.0;
        double w2z = noise.fbm2(x * (1 / 400.0) - 711.7, z * (1 / 400.0) - 455.1, 3, 2.0, 0.5) * 200.0;
        double wx = x + w1x + w2x, wz = z + w1z + w2z;
        double p = noise.fbm2(wx * (1 / 128.0), wz * (1 / 128.0), 2, 2.0, 0.5) / 0.75;
        double a1 = clamp01((noise.fbm2(wx * (1 / 32.0) + 37.7, wz * (1 / 32.0) - 81.1, 4, 2.0, 0.5) / 0.75) * 0.5 + 0.5) * 0.075 + 0.925;
        double r = noise.ridge2(wx * (1 / 512.0) + 55.5, wz * (1 / 512.0) + 12.3, 2, 2.0, 0.975);
        double a2 = r * 0.8 + 0.2;
        return p * a1 * a2 * AMP_HILLS2;
    }

    /** DALES (makeDales:207-229): billow(300,4,lac4,gain0.8)^0.5*0.75 blended
     *  with billow(350,3)^1.25 via a perlin selector clamped 0.3..0.6, pow
     *  1.125, warp(300,1,100). */
    private double dalesShape(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 300.0) + 141.1, z * (1 / 300.0) - 277.3, 1, 2.0, 0.5) * 100.0;
        double wz = z + noise.fbm2(x * (1 / 300.0) - 813.7, z * (1 / 300.0) + 55.5, 1, 2.0, 0.5) * 100.0;
        double b1 = noise.billow2(wx * (1 / 300.0) + 33.3, wz * (1 / 300.0) - 66.6, 4, 4.0, 0.8);
        double v1 = Math.sqrt(b1) * 0.75;
        double b2 = noise.billow2(wx * (1 / 350.0) + 99.1, wz * (1 / 350.0) + 44.9, 3, 2.0, 0.5);
        double v2 = Math.pow(b2, 1.25);
        double sel = clamp01((noise.fbm2(wx * (1 / 400.0) - 231.9, wz * (1 / 400.0) + 177.7, 1, 2.0, 0.5) / 0.75) * 0.5 + 0.5);
        double t = clamp01((sel - 0.3) / 0.3);
        double v = Math.pow(lerp(v1, v2, t), 1.125);
        return (v * 1.5 - 0.75) * AMP_DALES;
    }

    /** PLATEAU (makePlateau:136-172): valley = 1-ridge(500,1) warped twice,
     *  top = ridge(150,3 lac 2.45)*0.15, terraced 4 steps. */
    private double plateauShape(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 100.0) + 71.5, z * (1 / 100.0) - 39.3, 1, 2.0, 0.5) * 150.0
                + noise.fbm2(x * (1 / 20.0) - 61.7, z * (1 / 20.0) + 91.1, 1, 2.0, 0.5) * 15.0;
        double wz = z + noise.fbm2(x * (1 / 100.0) - 451.9, z * (1 / 100.0) + 211.7, 1, 2.0, 0.5) * 150.0
                + noise.fbm2(x * (1 / 20.0) + 317.3, z * (1 / 20.0) - 147.5, 1, 2.0, 0.5) * 15.0;
        double valley = 1.0 - noise.ridge2(wx * (1 / 500.0), wz * (1 / 500.0), 1, 2.0, 0.975);
        double top = noise.ridge2(wx * (1 / 150.0) + 88.1, wz * (1 / 150.0) - 22.9, 3, 2.45, 0.975) * 0.15
                * clamp01((valley - 0.02) / 0.08);
        double base = valley * ((noise.fbm2(wx * (1 / 500.0) + 333.1, wz * (1 / 500.0) - 999.7, 1, 2.0, 0.5) / 0.75) * 0.5 + 0.5) * 0.6 + 0.3
                * valley + top;
        double ter = terrace01(base, 4, 0.4);
        return (ter - 0.3) * 1.3 * AMP_PLATEAU;
    }

    /** BADLANDS mesa (makeBadlands:231-273): ridge(275,4) masked by
     *  perlin(270,3) clamp 0.35..0.65, cross-quantized 4/10 steps. */
    private double badlandsShape(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 400.0) + 51.9, z * (1 / 400.0) - 71.1, 2, 2.0, 0.5) * 100.0
                + noise.fbm2(x * (1 / 18.0) + 711.3, z * (1 / 18.0) + 15.7, 1, 2.0, 0.5) * 20.0;
        double wz = z + noise.fbm2(x * (1 / 400.0) - 211.5, z * (1 / 400.0) + 91.3, 2, 2.0, 0.5) * 100.0
                + noise.fbm2(x * (1 / 18.0) - 811.9, z * (1 / 18.0) - 65.1, 1, 2.0, 0.5) * 20.0;
        double hills = noise.ridge2(wx * (1 / 275.0), wz * (1 / 275.0), 4, 2.0, 0.975);
        double mask = clamp01((noise.fbm2(wx * (1 / 270.0) + 41.1, wz * (1 / 270.0) - 19.7, 3, 2.0, 0.5) / 0.75) * 0.5 + 0.5);
        hills *= clamp01((mask - 0.35) / 0.30);
        double detail = steps(hills, 4, 0.6, 0.7) * 0.6 + steps(hills, 10, 0.6, 0.7) * 0.6;
        double shape = steps(hills, 4, 0.65, 0.75) * 0.6;
        return (shape * detail * 3.0 + 0.05) * AMP_BADLANDS;
    }

    /** TORRIDONIAN (makeTorridonian:278-310): plains/hills blend terraced
     *  into 6 tiers. */
    private double torridonianShape(int x, int z) {
        double sel = clamp01((noise.fbm2(x * (1 / 300.0) + 61.3, z * (1 / 300.0) + 49.7, 1, 2.0, 0.5) / 0.75) * 0.5 + 0.5);
        double t = clamp01((sel - 0.35) / 0.3);
        double blend = lerp(plainsShape(x, z) / AMP_PLAINS, hills1Shape(x, z) / AMP_HILLS1, t);
        double ter = terrace01(clamp01(blend * 0.5 + 0.5), 6, 0.35);
        return (ter - 0.5) * 2.0 * AMP_TORRIDONIAN;
    }

    private double regionShape(int kind, int x, int z) {
        switch (kind) {
            case K_STEPPE:      return steppeShape(x, z);
            case K_HILLS1:      return hills1Shape(x, z);
            case K_HILLS2:      return hills2Shape(x, z);
            case K_DALES:       return dalesShape(x, z);
            case K_PLATEAU:     return plateauShape(x, z);
            case K_BADLANDS:    return badlandsShape(x, z);
            case K_TORRIDONIAN: return torridonianShape(x, z);
            default:            return plainsShape(x, z);
        }
    }

    /** Quantize 0..1 into flat tiers with smooth ramps (AdvancedTerrace). */
    private static double terrace01(double v, int steps, double ramp) {
        double s = clamp01(v) * steps;
        double f = Math.floor(s);
        double fr = s - f;
        double t = clamp01((fr - (1.0 - ramp)) / ramp);
        t = t * t * (3.0 - 2.0 * t);
        return (f + t) / steps;
    }

    /** TerraForged Steps (Steps.java:20-34): quantize with a linear ramp of
     *  relative width (slopeMin..slopeMax). */
    private static double steps(double v, int n, double slopeMin, double slopeMax) {
        double s = clamp01(v) * n;
        double f = Math.floor(s);
        double fr = s - f;
        double w = (slopeMin + slopeMax) * 0.5;
        double t = fr <= (1.0 - w) ? 0.0 : (fr - (1.0 - w)) / w;
        return (f + t) / n;
    }

    // ------------------------------------------------------------------------
    // Mountains (R2 PerlinRidge + Heightmap.java:271 chain blend)
    // ------------------------------------------------------------------------

    /** MOUNTAINS (makeMountains:312-333): ridge(610,4,lac 2.35,gain 1.15) x
     *  alpha(perlin(24,4),0.075), warp(350,1,150). */
    private double mountainShape(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 350.0) + 511.1, z * (1 / 350.0) + 47.7, 1, 2.0, 0.5) * 150.0;
        double wz = z + noise.fbm2(x * (1 / 350.0) - 231.3, z * (1 / 350.0) - 647.9, 1, 2.0, 0.5) * 150.0;
        double r = noise.ridge2(wx * (1 / 610.0), wz * (1 / 610.0), 4, 2.35, 1.15);
        double a = clamp01((noise.fbm2(wx * (1 / 24.0) + 99.9, wz * (1 / 24.0) - 303.3, 4, 2.0, 0.5) / 0.75) * 0.5 + 0.5) * 0.075 + 0.925;
        return r * a;
    }

    /** Mountain chain mask: warped Worley edge (2250 cells), CURVE3, 0..0.9. */
    private double chainEdge(int x, int z) {
        double wx = x + noise.fbm2(x * (1 / 333.0) + 777.1, z * (1 / 333.0) - 11.5, 2, 2.0, 0.5) * 250.0;
        double wz = z + noise.fbm2(x * (1 / 333.0) - 919.3, z * (1 / 333.0) + 555.9, 2, 2.0, 0.5) * 250.0;
        Worley w = worleyEdge(wx, wz, CHAIN_CELL, CONT_JITTER, SALT_CHAIN);
        double e = clamp01((w.edge - 0.2) / 0.8);
        return smoothstep(0.0, 1.0, e) * 0.9;
    }

    // ------------------------------------------------------------------------
    // Ocean floors (R7 / Heightmap.java:273-279)
    // ------------------------------------------------------------------------

    /** Ocean floor height relative to sea by continentalness: deep ~-40,
     *  shallow -10, coast shelf rising to -2. */
    private double seaFloor(int x, int z, double cont) {
        double detail = noise.fbm2(x * (1 / 150.0) + 271.7, z * (1 / 150.0) - 13.9, 3, 2.0, 0.5);
        if (cont < CONT_DEEP) {
            return -40.0 + detail * 5.0
                    + noise.perlin2(x * (1 / 200.0) - 88.8, z * (1 / 200.0) + 51.5) * 3.0;
        }
        if (cont < CONT_SHALLOW) {
            return lerp(-40.0, -10.0, smoothstep(CONT_DEEP, CONT_SHALLOW, cont)) + detail * 4.0;
        }
        return lerp(-10.0, -2.0, smoothstep(CONT_SHALLOW, CONT_BEACH + 0.02, cont)) + detail * 2.5;
    }

    // ------------------------------------------------------------------------
    // STEP 5 - the raw per-column stack (pure function)
    // ------------------------------------------------------------------------

    private Col rawColumn(int x, int z) {
        final int sea = Config.SEA_LEVEL;

        double cont = continent(x, z);

        Worley reg = regionAt(x, z);
        double regEdge = Math.pow(clamp01(reg.edge / 0.55), 1.5);
        int kind = pickKind(reg.id);

        // mountain chain blend (min 0.3, max 0.8 window, Heightmap.java:271).
        // The mountain FACTOR is part of the stored column context (blur
        // strength + biome lookup), so it is always evaluated; only the
        // mountain SHAPE term is skipped when its result is provably unused
        // (deep ocean: the land term of the height blend is multiplied by 0).
        double mountain = 0.0;
        double chain = chainEdge(x, z);
        if (chain > 0.26) {
            mountain = smoothstep(0.3, 0.8, chain);
        }

        // land = RegionLerper: border plains blended toward the region terrain.
        // PERF: below the deep-ocean control point the land shape cancels
        // exactly (the ocean/land lerp factor is smoothstep(...)=0), so the
        // whole land + mountain shape stack is skipped for those columns.
        // Identical output: lerp(oceanH, land, 0) == oceanH bit-for-bit.
        double land;
        if (cont >= CONT_DEEP) {
            land = lerp(plainsShape(x, z), regionShape(kind, x, z), regEdge);
            if (kind == K_BADLANDS || kind == K_PLATEAU) {
                land = Math.max(land, -1.0);   // mesa country never dips under water
            }
            if (chain > 0.26) {
                // mountains replace the land shape inside chains (R9/R8 blend)
                land = lerp(land, mountainShape(x, z) * AMP_MOUNTAINS, mountain);
            }
        } else {
            land = -2.0;
        }

        // oceans -> land (R7): oceans lerp by edge, land blended in 0.25..0.45
        double h;
        if (cont < CONT_COAST) {
            double oceanH = seaFloor(x, z, cont);
            land = Math.max(land, -2.0);
            h = lerp(oceanH, land, smoothstep(CONT_SHALLOW, CONT_COAST + 0.1, cont));
        } else {
            land = Math.max(land, -2.0);
            h = lerp(2.0, land, smoothstep(CONT_COAST, CONT_INLAND + 0.05, cont));
        }
        h += sea;

        // rivers (mission-sanctioned ridge channels): carve to sea-2 with low
        // banks, faded with continentalness and damped over mountain chains
        double rn = noise.fbm2(x * (1.0 / 280.0) + 411.3, z * (1.0 / 280.0) - 97.7, 2, 2.0, 0.5);
        double arn = Math.abs(rn);
        double fade = 1.0 - smoothstep(0.0, 1.0, arn / 0.055);
        fade *= smoothstep(0.30, 0.40, cont);
        fade *= 1.0 - 0.85 * mountain;
        if (fade > 0.001) {
            double prof = lerp(sea - 2.0, sea + 1.5, smoothstep(0.0, 1.0, clamp01(arn / 0.055)));
            h = h - (h - prof) * fade;
        }
        if (arn >= 0.055 && arn < 0.11 && mountain < 0.5 && cont > 0.3) {
            // banks stay low so the channel blends naturally
            double cap = sea + 2.0 + (arn - 0.055) * 90.0;
            if (cap > sea - 2) h = Math.min(h, Math.max(cap, sea - 2));
        }

        return new Col(clampHeight((int) Math.round(h)),
                (float) cont, (float) fade, (float) mountain, kind);
    }

    // ------------------------------------------------------------------------
    // STEP 6 - smoothing (R12 / filter/Smoothing.java:20-73)
    // ------------------------------------------------------------------------

    /** Height-faded smoothing strength (Modifier.java:11-22): full on
     *  lowlands, none above ground+120; rivers and mountain chains hold
     *  their shape. */
    private static double blurMod(Col ctr) {
        int sea = Config.SEA_LEVEL;
        double mod = 1.0 - smoothstep(sea + 2, sea + 120, ctr.h);
        mod *= 1.0 - 0.9 * Math.min(1.0, ctr.river * 1.4);
        mod *= 1.0 - 0.7 * ctr.mountain;
        return mod;
    }

    private static int clampHeight(int h) {
        if (h < 6) h = 6;
        if (h > Config.WORLD_HEIGHT - 24) h = Config.WORLD_HEIGHT - 24;
        return h;
    }

    // ------------------------------------------------------------------------
    // Climate / biome lookup (R14/R15)
    // ------------------------------------------------------------------------

    /** Temperature bands: -1 frozen .. +1 hot. */
    /** Climate temperature (-1 cold .. +1 hot); public for R3-C Seasons. */
    public double temperature(int x, int z) {
        return noise.fbm2(x * 0.0016 + 133.7, z * 0.0016 - 71.3, 3, 2.0, 0.5);
    }

    /** Humidity bands: -1 arid .. +1 wet. */
    private double humidity(int x, int z) {
        return noise.fbm2(x * 0.0018 - 512.2, z * 0.0018 + 90.1, 3, 2.0, 0.5);
    }

    /** Climate erosion: -1 jagged/ridged .. +1 flat peneplain (spec 3.1
     *  climate vector). Low-frequency fbm in world coordinates; LOW erosion
     *  raises the MOUNTAINS/HILLS likelihood and tips temperate biomes
     *  toward wooded dales, HIGH erosion flattens the land toward plains.
     *  Pure and deterministic across chunks (public for QA/Seasons-style
     *  climate consumers). */
    public double erosion(int x, int z) {
        return noise.fbm2(x * 0.0007 + 411.3, z * 0.0007 - 233.9, 3, 2.0, 0.5);
    }

    /** Climate weirdness: -1..+1 mid-frequency field driving rare variant
     *  placement (swapped surface patches, odd swamp pockets) without
     *  changing the biome name set. Pure global function. */
    public double weirdness(int x, int z) {
        return noise.fbm2(x * 0.0025 - 87.7, z * 0.0025 + 155.1, 2, 2.0, 0.5);
    }

    /** Snow line: mountains above this height carry snow caps. */
    private static int snowLine() {
        return Config.SEA_LEVEL + 62;
    }

    /** Rare mycelium/podzol surface patches on a Worley cell grid. */
    private int patchAt(int x, int z) {
        Worley w = worleyEdge(x, z, 380.0, CONT_JITTER, SALT_PATCH);
        // F3 fix: was hash01(w.id, 3). hash01 has only THREE 20-bit windows
        // (k = 0..2); k = 3 shifts past the hash so it always returned ~1e-6
        // (< 0.03), making EVERY land cell PATCH_MYCELIUM: the whole world
        // generated mycelium ground covered in mushrooms, and plantTrees
        // (which requires GRASS/PODZOL surface) never planted a single tree.
        // Re-hash the cell id to get a uniform roll instead.
        double r = hash01(hash2((int) w.id, (int) (w.id >>> 32), seed ^ 0x1C0FFEE), 0);
        if (r < 0.03) return PATCH_MYCELIUM;
        if (r < 0.075) return PATCH_PODZOL;
        return PATCH_NONE;
    }

    /** Biome from the column context + FINAL height (R15 level tables),
     *  shaped by the full climate vector (spec 3.1): erosion moves the
     *  mountain thresholds (low erosion -> hillier, more MOUNTAINS) and
     *  tips temperate woodland/plains toward dales or open plains;
     *  weirdness loosens the swamp gate in odd pockets. Every input is a
     *  smooth global field, so biome borders stay seamless. */
    private Biome biomeOf(Col ctx, int h, double temp, double humid,
                          double ero, double weird) {
        int sea = Config.SEA_LEVEL;
        double c = ctx.cont;
        double eroN = clamp01((ero + 1.0) / 2.0);        // 0 jagged .. 1 flat
        double mTh = lerp(0.34, 0.52, eroN);             // mountain chain gate

        if (c < CONT_DEEP) return Biome.DEEP_OCEAN;
        if (c < CONT_SHALLOW) return Biome.OCEAN;
        if (h < sea - 2 && c < CONT_COAST) return Biome.OCEAN;   // submerged shelf
        if (ctx.river > 0.45 && c > 0.30) return Biome.RIVER;
        if (ctx.mountain > mTh && h > sea + 6) return Biome.MOUNTAINS;
        if (c < CONT_COAST) return Biome.BEACH;                  // dry shore band
        if (ctx.mountain > mTh - 0.06
                || h > sea + 64 - 14 * (1.0 - eroN)) return Biome.MOUNTAINS;

        // altitude cooling (modifyTemp:242-256) + coastal moisture (258-270)
        double t = temp - 0.05 * clamp01((h / (double) Config.WORLD_HEIGHT - 0.45) / 0.3);
        double m = c < 0.75
                ? humid * (1.0 + 0.25 * (1.0 - c / 0.75))
                : humid * (1.0 - 0.25 * clamp01((c - 0.75) / 0.25));

        // lowland swamps: wet, flat, at sea level; high weirdness lets the
        // odd swamp pocket stretch slightly drier (smooth field, no seams)
        double swampM = weird > 0.55 ? -0.08 : 0.1;
        if (t > -0.15 && t < 0.55 && m > swampM && h <= sea + 1
                && ctx.mountain < 0.3 && ctx.kind != K_BADLANDS) {
            return Biome.SWAMP;
        }
        if (t < -0.15) return m > 0.1 ? Biome.TAIGA : Biome.SNOWY_PLAINS;
        double flatBias = 0.18 * eroN;   // high erosion favors open plains
        if (t < 0.2) {
            if (m > 0.3) return Biome.DENSE_FOREST;
            return m > -0.1 + flatBias ? Biome.FOREST : Biome.PLAINS;
        }
        if (t < 0.55) {
            if (m < -0.35) return Biome.PLAINS;
            if (m > 0.3) return Biome.DENSE_FOREST;
            return m > -0.1 + flatBias ? Biome.FOREST : Biome.PLAINS;
        }
        if (m < -0.1) return Biome.DESERT;
        if (m < 0.1) return Biome.SAVANNA;
        return Biome.JUNGLE;
    }

    /** Climate-driven biome lookup. Pure and deterministic across chunks. */
    public Biome biomeAt(int x, int z) {
        if (isFlat()) return Biome.PLAINS;
        Col ctx = cachedRaw(x, z);
        int h = heightAt(x, z);
        return biomeOf(ctx, h, temperature(x, z), humidity(x, z),
                erosion(x, z), weirdness(x, z));
    }

    // ------------------------------------------------------------------------
    // Height with smoothing (the canonical pure height function)
    // ------------------------------------------------------------------------

    /** Terrain surface height (topmost solid block) at a column. Pure.
     *  Flat worlds return the grass top layer (FLAT_SURFACE), so spawn
     *  helpers and the panorama land the player on it. Applies the
     *  radius-2 smoothing kernel over the raw column stack (plus the
     *  local raw-slope read for the 3D density layer) so the result
     *  matches the heights generate() writes into chunks. */
    public int heightAt(int x, int z) {
        if (isFlat()) return FLAT_SURFACE;
        long stored = colKey(x, z) ^ KEY_DISPLACE;
        ReentrantLock lk = stripeLocks[stripeOf(stored)];
        lk.lock();
        try {
            int i = findEntry(stored);
            if (i >= 0 && colH[i] >= 0) {
                return colH[i];
            }
        } finally {
            lk.unlock();
        }

        // compute outside the stripe lock (the blur probes neighbour stripes;
        // a stripe critical section must never nest another cache op)
        Col ctr = cachedRaw(x, z);
        double sum = 0, wsum = 0, slope = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int d2 = dx * dx + dz * dz;
                if (d2 > 4) continue;               // circular kernel (r=2)
                double w = 1.0 - d2 / 4.0;
                Col n = (dx == 0 && dz == 0) ? ctr : cachedRaw(x + dx, z + dz);
                sum += n.h * w;
                slope += Math.abs(n.h - ctr.h) * w;   // raw slope for the 3D layer
                wsum += w;
            }
        }
        double hv = ctr.h - (ctr.h - sum / wsum) * SMOOTH_RATE * blurMod(ctr);
        int h = surfaceHeight(ctr, hv, x, z, slope / wsum);
        storeEntry(stored, ctr, h);
        return h;
    }

    /** Final height rounding + land clamps shared by heightAt and generate. */
    private static int finalizeHeight(Col ctr, double hv) {
        int h = (int) Math.round(hv);
        if (ctr.cont >= CONT_COAST && h < Config.SEA_LEVEL - 2) {
            h = Config.SEA_LEVEL - 2;    // land never dips below river-bed level
        }
        return clampHeight(h);
    }

    // ------------------------------------------------------------------------
    // 3D density shaping (spec 3.2): rockiness, cliff delta, overhang band
    // ------------------------------------------------------------------------

    /** Rockiness 0..1: how much 3D cliff/overhang shaping a column gets.
     *  Blends the terrain-region kind, the mountain chain factor and a
     *  high-altitude boost with the local raw slope - mountains, badlands
     *  mesas, plateaus, hills, dales and steep coasts shape strongly while
     *  plains/steppe stay smooth heightmap. Pure function. */
    private static double rockinessAt(Col ctr, double slope, int h) {
        double kindF;
        switch (ctr.kind) {
            case K_BADLANDS:    kindF = 0.95; break;
            case K_PLATEAU:     kindF = 0.75; break;
            case K_HILLS1:
            case K_HILLS2:      kindF = 0.65; break;
            case K_TORRIDONIAN: kindF = 0.55; break;
            case K_DALES:       kindF = 0.40; break;
            default:            kindF = 0.10; break;   // plains / steppe
        }
        double heightBoost = smoothstep(Config.SEA_LEVEL + 30, Config.SEA_LEVEL + 95, h);
        double terrain = Math.max(Math.max(kindF, ctr.mountain), heightBoost);
        double slope01 = clamp01(slope / 3.5);   // ~3 raw blocks/column = crag
        return smoothstep(0.12, 0.62, 0.62 * terrain + 0.38 * slope01);
    }

    /** 3D cliff/overhang delta near the surface (spec 3.2): the effective
     *  ground is the smoothed height plus this 3D-noise shift, sampled at
     *  the column's own surface so it is a pure function of (x, z, seed).
     *  Scaled by rockiness - plains get exactly 0. */
    private double cliffDelta(int x, int h, int z, double rock) {
        if (rock <= 0.0) return 0.0;
        return rock * 9.0 * noise.perlin3(x * (1 / 64.0) + 123.4,
                h * (1 / 40.0) - 321.7, z * (1 / 64.0) + 555.1);
    }

    /** Canonical surface height: blur rounding + land clamps plus the 3D
     *  cliff delta of the density-shaping layer. heightAt() and generate()
     *  both land here, so the reported height always matches the walkable
     *  ground the terrain body fills (the overhang band above it is extra
     *  decoration on craggy columns, never below this level). */
    private int surfaceHeight(Col ctr, double hv, int x, int z, double slope) {
        int h = finalizeHeight(ctr, hv);
        double rock = rockinessAt(ctr, slope, h);
        if (rock <= 0.0) return h;
        int h1 = h + (int) Math.round(cliffDelta(x, h, z, rock));
        if (ctr.cont >= CONT_COAST && h1 < Config.SEA_LEVEL - 2) {
            h1 = Config.SEA_LEVEL - 2;   // same land clamp as finalizeHeight
        }
        return clampHeight(h1);
    }

    private static Long colKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    // ---- Fast shared column cache -------------------------------------------
    //  Merged raw-column + final-height cache. Replaces the old pair of
    //  synchronized HashMap<Long,...> instances that sat on the hot funnel /
    //  blur path (boxing + one global monitor cost ~3 ms per chunk). The
    //  values are the same pure per-column results; the container is flat
    //  open-addressed arrays keyed on primitive longs with per-stripe locks
    //  (no boxing, no global monitor, ~10x cheaper probes, several times
    //  more capacity so cross-chunk margin reuse survives much longer).
    //
    //  Layout: 64 stripes, each owning a contiguous power-of-two segment of
    //  the arrays. A key maps to exactly one stripe (mix of the stored key);
    //  every probe of that key holds the stripe's lock, so probe/insert/
    //  resize are always properly synchronized. Entries: keys[i] = raw column
    //  key XOR KEY_DISPLACE (never 0 for a live entry, so 0 = empty slot),
    //  colVals[i] = the raw Col, colH[i] = final height or -1 when unknown.
    //  Heights are a pure function of raw neighbours, so concurrent
    //  duplicate computation is harmless (same value written twice).
    private static final long KEY_DISPLACE = 0x68E31A94C247C851L;  // preimage x=0x68E31A94 (>2^30): unreachable
    private static final int STRIPES = 64;            // power of two
    private static final int STRIPE_MASK = STRIPES - 1;
    private static final int SEG_MIN = 1024;          // slots per stripe (start)
    private static final int SEG_MAX = 4096;          // growth ceiling (~183k entries)

    private long[] cKey = new long[STRIPES * SEG_MIN];
    private Col[] cCol = new Col[STRIPES * SEG_MIN];
    private int[] colH = new int[STRIPES * SEG_MIN];
    private final java.util.concurrent.locks.ReentrantLock[] stripeLocks =
            new java.util.concurrent.locks.ReentrantLock[STRIPES];
    {
        for (int i = 0; i < STRIPES; i++) stripeLocks[i] = new java.util.concurrent.locks.ReentrantLock();
        java.util.Arrays.fill(colH, -1);
    }

    private static int stripeOf(long stored) {
        long h = stored * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return (int) h & STRIPE_MASK;
    }

    /** Index of the slot holding {@code stored}, or -1. Caller holds the stripe lock. */
    private int findEntry(long stored) {
        int seg = cKey.length / STRIPES;
        int base = stripeOf(stored) * seg;
        int j = base + probeScatter(stored, seg);
        for (int k = 0; k < seg; k++) {
            long kj = cKey[j];
            if (kj == stored) return j;
            if (kj == 0) return -1;      // linear probe hits empty: not present
            if (++j == base + seg) j = base;
        }
        return -1;
    }

    /** Match slot, else the first empty slot in the segment, else -1 (full). */
    private int findSlotOrEmpty(long stored) {
        int seg = cKey.length / STRIPES;
        int base = stripeOf(stored) * seg;
        int j = base + probeScatter(stored, seg);
        int empty = -1;
        for (int k = 0; k < seg; k++) {
            long kj = cKey[j];
            if (kj == stored) return j;
            if (kj == 0 && empty < 0) empty = j;
            if (++j == base + seg) j = base;
        }
        return empty;
    }

    private static int probeScatter(long keyHash, int seg) {
        long h = keyHash * 0x9E3779B97F4A7C15L;
        h ^= h >>> 27;
        return (int) (h >>> 16) & (seg - 1);
    }

    /**
     * Inserts (or refreshes) the cache entry for a column: key, raw Col and
     * final height (pass -1 to leave an existing height untouched). Grows or
     * clears the table when the key's segment is saturated. Caller must NOT
     * hold any stripe lock (growth locks all stripes).
     */
    private void storeEntry(long stored, Col col, int height) {
        ReentrantLock lk = stripeLocks[stripeOf(stored)];
        lk.lock();
        try {
            int i = findSlotOrEmpty(stored);
            if (i >= 0) {
                if (cKey[i] == 0) {
                    cKey[i] = stored;
                    cCol[i] = col;
                } else if (cCol[i] == null) {
                    cCol[i] = col;
                }
                if (height >= 0) colH[i] = height;
                return;
            }
        } finally {
            lk.unlock();
        }
        // segment saturated: grow once, else clear (same wholesale policy as
        // the old caches; a clear never changes results, only recomputes)
        if (cKey.length / STRIPES < SEG_MAX) {
            growTable();
        } else {
            clearTable();
        }
        lk.lock();
        try {
            int i = findSlotOrEmpty(stored);
            if (i >= 0) {
                if (cKey[i] == 0) {
                    cKey[i] = stored;
                    cCol[i] = col;
                } else if (cCol[i] == null) {
                    cCol[i] = col;
                }
                if (height >= 0) colH[i] = height;
            }
        } finally {
            lk.unlock();
        }
    }

    /** Rebuilds the arrays at double capacity holding every stripe lock. */
    private void growTable() {
        for (ReentrantLock lk : stripeLocks) lk.lock();
        try {
            int oldSeg = cKey.length / STRIPES;
            int newSeg = oldSeg * 2;
            if (newSeg > SEG_MAX) return;
            long[] nKey = new long[STRIPES * newSeg];
            Col[] nCol = new Col[STRIPES * newSeg];
            int[] nH = new int[STRIPES * newSeg];
            java.util.Arrays.fill(nH, -1);
            for (int s = 0; s < STRIPES; s++) {
                int base = s * oldSeg;
                for (int k = 0; k < oldSeg; k++) {
                    long stored = cKey[base + k];
                    if (stored == 0) continue;
                    int seg2 = newSeg;
                    int base2 = s * seg2;
                    int j = base2 + probeScatter(stored, seg2);
                    while (nKey[j] != 0) {
                        if (++j == base2 + seg2) j = base2;
                    }
                    nKey[j] = stored;
                    nCol[j] = cCol[base + k];
                    nH[j] = colH[base + k];
                }
            }
            cKey = nKey; cCol = nCol; colH = nH;
        } finally {
            for (int i = STRIPES - 1; i >= 0; i--) stripeLocks[i].unlock();
        }
    }

    /** Wholesale cache reset holding every stripe lock (rare; pure recompute). */
    private void clearTable() {
        for (ReentrantLock lk : stripeLocks) lk.lock();
        try {
            java.util.Arrays.fill(cKey, 0L);
            java.util.Arrays.fill(cCol, null);
            java.util.Arrays.fill(colH, -1);
        } finally {
            for (int i = STRIPES - 1; i >= 0; i--) stripeLocks[i].unlock();
        }
    }

    /** Cached raw column (pure value; shared read-only across gen threads). */
    private Col cachedRaw(int x, int z) {
        long stored = colKey(x, z) ^ KEY_DISPLACE;
        ReentrantLock lk = stripeLocks[stripeOf(stored)];
        lk.lock();
        try {
            int i = findEntry(stored);
            if (i >= 0 && cCol[i] != null) {
                return cCol[i];
            }
        } finally {
            lk.unlock();
        }
        Col col = rawColumn(x, z);
        storeEntry(stored, col, -1);
        return col;
    }

    // ---- Natural surface openings (Caves entrance field) ----------------------

    /** True when this dry-land column carries a natural funnel opening.
     *  Mirrors the per-column gate Caves.carve applies (land continentalness,
     *  water-free neighbourhood, entrance field + terrain boost). The 5x5
     *  water check now uses FINAL heights (heightAt) - E6 fix: raw heights
     *  blurred differently and approved mouths that sat right next to real
     *  water, letting the fluid sim pour oceans down the fresh shaft.
     *  Pure global function, used for chunk columns AND the margin funnel
     *  list, so winding tubes carve identically from both sides of a border. */
    private boolean entranceMaskAt(int wx, int wz) {
        Col ctx = cachedRaw(wx, wz);
        int sea = Config.SEA_LEVEL;
        // gate order mirrors the original short-circuit OR (cont first) so
        // heightAt (a 25-column blur) only runs for columns that pass it
        if (ctx.cont <= CONT_BEACH) return false;
        int h = heightAt(wx, wz);
        if (h <= sea + 1) return false;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (heightAt(wx + dx, wz + dz) <= sea + 1) return false;
            }
        }
        return caves.isEntranceColumn(wx, wz, h, entranceBoost(ctx, h));
    }

    /** QA/self-test hook: public entrance mask (see entranceMaskAt). */
    public boolean isEntranceColumn(int x, int z) {
        if (isFlat()) return false;   // flat worlds have no caves at all
        return entranceMaskAt(x, z);
    }
    /** Test-harness accessor for cachedRaw (package-private). */
    Col cachedRawP(int x, int z) { return cachedRaw(x, z); }

    /** Entrances are wider/more frequent in mountains and badlands. */
    private float entranceBoost(Col ctx, int h) {
        float boost = 0f;
        if (ctx.kind == K_BADLANDS) boost += 0.35f;
        boost += (float) (0.45 * ctx.mountain);
        boost += (float) (0.25 * smoothstep(Config.SEA_LEVEL + 40, Config.SEA_LEVEL + 90, h));
        return boost;
    }

    // ---- Chunk generation ------------------------------------------------------

    /** Deterministic per-cell hash in [0, bound). */
    private static int cellHash(int x, int y, int z, long seed, int bound) {
        long h = x * 341873128712L + y * 132897987541L + z * 253526721673L + seed * 7654321L;
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return (int) Math.floorMod(h, bound);
    }

    /**
     * Flat world type: y=0 bedrock, y=1..3 dirt, y=FLAT_SURFACE (4) grass,
     * air above. No water, caves, ores, trees, villages or decorations of
     * any kind - the classic superflat slab, perfectly level.
     */
    private void generateFlat(Chunk c) {
        short[] b = c.blocks;   // W1: widened cells
        final int AREA = Chunk.SIZE * Chunk.SIZE;
        // bedrock floor
        for (int i = 0; i < AREA; i++) b[i] = Block.BEDROCK;
        // three dirt layers under the grass
        for (int y = 1; y < FLAT_SURFACE; y++) {
            int base = y * AREA;
            for (int i = 0; i < AREA; i++) b[base + i] = Block.DIRT;
        }
        // grass top: the same surface block the default terrain places
        int base = FLAT_SURFACE * AREA;
        for (int i = 0; i < AREA; i++) b[base + i] = Block.GRASS;
        // everything above stays air (chunks start zeroed).
        // Light + maxSolidY are computed by the caller, same contract as the
        // normal generate() path - the content-top hint keeps that caller
        // scan (and the light sky fill) at the tiny flat-world height.
        c.maxSolidY = FLAT_SURFACE;
    }

    /** Fills an entire chunk with terrain, caves, ores, biome surface and plants. */
    public void generate(Chunk c) {
        if (isFlat()) {
            generateFlat(c);
            return;
        }
        final int sea = Config.SEA_LEVEL;
        final int W = Chunk.SIZE;
        final int M = 4;                       // blur/guard margin around the chunk
        final int WW = W + 2 * M;
        short[] b = c.blocks;   // W1: widened cells

        // pass 1: raw column stack for the chunk + margin, then the radius-2
        // smoothing blur into the 16x16 final heights (R12; identical math to
        // heightAt so structures and QA see the same terrain)
        Col[] win = new Col[WW * WW];
        for (int wz = 0; wz < WW; wz++) {
            for (int wx = 0; wx < WW; wx++) {
                win[wz * WW + wx] = cachedRaw(c.worldX - M + wx, c.worldZ - M + wz);
            }
        }
        int[] heights = new int[W * W];
        Col[] cols = new Col[W * W];
        float[] rocks = new float[W * W];
        for (int lz = 0; lz < W; lz++) {
            for (int lx = 0; lx < W; lx++) {
                int i = lz * W + lx;
                int wi = (lz + M) * WW + lx + M;
                Col ctr = win[wi];
                double sum = 0, wsum = 0, slope = 0;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int d2 = dx * dx + dz * dz;
                        if (d2 > 4) continue;
                        double w = 1.0 - d2 / 4.0;
                        double nh = win[wi + dz * WW + dx].h;
                        sum += nh * w;
                        slope += Math.abs(nh - ctr.h) * w;
                        wsum += w;
                    }
                }
                double hv = ctr.h - (ctr.h - sum / wsum) * SMOOTH_RATE * blurMod(ctr);
                heights[i] = surfaceHeight(ctr, hv, c.worldX + lx, c.worldZ + lz,
                        slope / wsum);
                double rock = rockinessAt(ctr, slope / wsum, heights[i]);
                if (heights[i] < Config.SEA_LEVEL - 1) rock = 0.0;   // never shape underwater
                rocks[i] = (float) rock;
                cols[i] = ctr;
            }
        }

        // pass 1.5: biome + cave gate context per column
        Biome[] biomes = new Biome[W * W];
        float[] temps = new float[W * W];
        float[] contArr = new float[W * W];
        float[] weirdArr = new float[W * W];
        boolean[] mesaArr = new boolean[W * W];
        for (int lz = 0; lz < W; lz++) {
            for (int lx = 0; lx < W; lx++) {
                int i = lz * W + lx;
                int wx = c.worldX + lx;
                int wz = c.worldZ + lz;
                Col ctx = cols[i];
                int h = heights[i];
                temps[i] = (float) temperature(wx, wz);
                double ero = erosion(wx, wz);
                double weird = weirdness(wx, wz);
                weirdArr[i] = (float) weird;
                biomes[i] = biomeOf(ctx, h, temps[i], humidity(wx, wz), ero, weird);
                contArr[i] = ctx.cont;
                mesaArr[i] = ctx.kind == K_BADLANDS && temps[i] > 0.2f;
            }
        }

        // E6: winding entrance tubes are carved from a LIST of mask columns
        // that covers the chunk PLUS a margin - a tube can drift sideways up
        // to ~13 blocks, so funnel columns just outside this chunk still lay
        // their segments here, and both sides of a border carve identical
        // segments (the mask + tube math are pure global functions)
        final int FM = 14;
        java.util.List<int[]> funnelList = new java.util.ArrayList<>();
        for (int wz = c.worldZ - FM; wz < c.worldZ + W + FM; wz++) {
            for (int wx = c.worldX - FM; wx < c.worldX + W + FM; wx++) {
                // inlined entranceMaskAt (same gates in the same order) so the
                // ctx/height reads are not repeated for accepted columns
                Col ctx = cachedRaw(wx, wz);
                if (ctx.cont <= CONT_BEACH) continue;
                int fh = heightAt(wx, wz);
                if (fh <= sea + 1) continue;
                boolean water = false;
                for (int dz = -2; dz <= 2 && !water; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        if (heightAt(wx + dx, wz + dz) <= sea + 1) {
                            water = true;
                            break;
                        }
                    }
                }
                if (water) continue;
                float boost = entranceBoost(ctx, fh);
                if (!caves.isEntranceColumn(wx, wz, fh, boost)) continue;
                funnelList.add(new int[] {wx, wz, fh, Math.round(boost * 1000f)});
            }
        }
        int[][] funnels = funnelList.toArray(new int[0][]);

        // pass 2: terrain body (bedrock, biome surface, strata, water) plus
        // the 3D density-shaping layer (spec 3.2): craggy columns raise the
        // effective ground via the cliff delta (already inside heights[]) and
        // grow a capped ledge/overhang band above it. overTop tracks the
        // highest shaped cell for the maxSolidY hint.
        int overTop = -1;
        for (int lz = 0; lz < W; lz++) {
            for (int lx = 0; lx < W; lx++) {
                int i = lz * W + lx;
                int wx = c.worldX + lx;
                int wz = c.worldZ + lz;
                Biome biome = biomes[i];
                Col ctx = cols[i];
                int h = heights[i];
                float rock = rocks[i];
                int patch = patchAt(wx, wz);
                boolean mesa = mesaArr[i];

                boolean sandy = biome == Biome.DESERT || biome == Biome.BEACH
                        || h <= sea + 1 || biome == Biome.OCEAN
                        || biome == Biome.DEEP_OCEAN || biome == Biome.RIVER;
                boolean rocky = biome == Biome.MOUNTAINS;

                // strata accent roll for this column (R16 PresetStrataNoise)
                long sCell = hash2(Math.floorDiv(wx, 170), Math.floorDiv(wz, 170),
                        seed ^ 0x574AL);
                double sRoll = hash01(sCell, 0);

                int fillTo = Math.max(h, sea);
                for (int y = 0; y <= fillTo; y++) {
                    int id = Block.AIR;
                    if (y <= 2 && isBedrockLayer(wx, y, wz)) {
                        id = Block.BEDROCK;                       // spec: bottom bedrock
                    } else if (y <= h) {
                        if (y == h) {
                            id = surfaceBlock(biome, h, sea, sandy, rocky, mesa, patch, wx, wz);
                            id = weirdSurface(id, biome, weirdArr[i]);
                        } else if (y >= h - 3) {
                            id = subsurfaceBlock(biome, sandy, rocky, mesa);
                        } else {
                            id = stoneStrata(wx, y, wz, sRoll);
                        }
                    } else if (y <= sea) {
                        // oceans / rivers / swamp pools fill with water sources
                        id = waterColumn(biome, wx, y, wz);
                        if (id == Block.WATER && y >= sea - 1
                                && frozenOcean(biome, temps[i])) {
                            // frozen ocean: PACKED_ICE sheet on the sea surface
                            // (1 block, occasional 2) - deterministic, and
                            // consistent with the iceberg fields
                            if (y == sea
                                    || cellHash(wx, sea, wz, seed ^ 0x1CE5, 100) < 25) {
                                id = Block.PACKED_ICE;
                            }
                        }
                    }
                    if (id != Block.AIR) {
                        b[Chunk.index(lx, y, lz)] = (short) id;
                    }
                }

                // 3D overhang band above the effective ground (rocky columns
                // only): cells fill where 3D noise beats a height-rising
                // threshold, capped at OVERHANG_CAP blocks, never underwater,
                // and never floating - a cell needs solid support below it
                // unless the noise is strong enough to bridge (small arches).
                if (rock >= OVERHANG_ROCK_MIN) {
                    int top = Math.min(h + OVERHANG_CAP, Chunk.HEIGHT - 2);
                    boolean support = true;
                    for (int y = h + 1; y <= top; y++) {
                        if (y <= sea) {                 // keep the water plane clean
                            support = false;
                            continue;
                        }
                        double th = OVERHANG_TH0 + OVERHANG_TH_RISE * (y - h);
                        double n = BAND_GAIN * noise.perlin3(wx * (1 / 30.0) + 91.7,
                                y * (1 / 22.0) - 44.3, wz * (1 / 30.0) + 17.9);
                        if (n < th - OVERHANG_CUT) {    // early-out: second octave
                            support = false;            // cannot lift it over th
                            continue;
                        }
                        n += 0.5 * BAND_GAIN * noise.perlin3(wx * (1 / 13.0) - 300.3,
                                y * (1 / 10.0) + 61.1, wz * (1 / 13.0) + 811.7);
                        if (n > th && (support || n > th + OVERHANG_BRIDGE)) {
                            b[Chunk.index(lx, y, lz)] =
                                    (short) (mesa ? Block.SANDSTONE : Block.STONE);
                            support = true;
                            if (y > overTop) overTop = y;
                        } else {
                            support = false;
                        }
                    }
                }
            }
        }

        // pass 3: vanilla cave suite (cheese deep caverns, spaghetti tunnels
        // and worms, noodle caves, winding entrance tubes, lava lakes).
        // Funnel openings appear ONLY on the gated dry-land mask columns.
        caves.carve(c, b, heights, funnels);   // W1: b is short[]
        carveRavines(c, b, heights);           // R3-C: tall surface canyons
        fillAquifers(c, b);                    // spec 4: sealed chamber flooding

        // pass 3.5: TRUE top solid per column (post-carve, pre-decoration).
        // The 3D band tops and the carve effects decide where trees, plants
        // and ruins may anchor - nothing may float. Ledge tops get surface
        // rules (grass/snow caps, dirt underneath), cliff fronts stay rock.
        int[] trueTop = new int[W * W];
        int maxTrue = sea;
        for (int lz = 0; lz < W; lz++) {
            for (int lx = 0; lx < W; lx++) {
                int i = lz * W + lx;
                int h = heights[i];
                int scanTop = Math.min(Chunk.HEIGHT - 1, h + OVERHANG_CAP + 1);
                int tt = h;
                int topId = Block.AIR;
                for (int y = scanTop; y >= 1; y--) {
                    int id = b[Chunk.index(lx, y, lz)] & 0xFFFF;
                    if (id != Block.AIR && id != Block.WATER && id != Block.LAVA) {
                        tt = y;
                        topId = id;
                        break;
                    }
                }
                trueTop[i] = tt;
                if (tt > maxTrue) maxTrue = tt;
                // surface rules on band tops (tt > h) - the terrain body
                // already dressed tt == h columns, and carved columns keep
                // their stone cave floors
                if (tt > h && topId != Block.PACKED_ICE && topId != Block.BLUE_ICE) {
                    applyBandSurface(c, b, lx, lz, tt, biomes[i],
                            rocks[i] >= OVERHANG_ROCK_MIN, mesaArr[i], weirdArr[i]);
                }
            }
        }

        // pass 4: underground features, then structures, then decoration -
        // the spec 10 stage order: (7) ores right after carving + aquifers
        // so cave walls expose fresh ore faces, (8) structures and
        // structure-specific terrain adjustments, (9) vegetation last.
        // Trees and plants check the (possibly carved) surface themselves, so
        // natural entrance holes stay open - they anchor on the TRUE top
        // solid, never on the formula height, so nothing grows over an
        // overhang gap. Villages stay last: they clear their footprint.
        placeOreVeins(c, b, trueTop, biomes, mesaArr);   // spec 10 step 7
        int structTop = -1;
        buildRuins(c, b, trueTop, biomes);
        buildMineshafts(c, b);                      // R3-C: rail corridors
        structTop = Math.max(structTop,
                buildDesertTemple(c, b, heights));  // R3-C: sandstone pyramid
        structTop = Math.max(structTop,
                buildShipwreck(c, b, heights, biomes)); // R3-C: ocean hulls
        structTop = Math.max(structTop,
                buildIcebergs(c, b, heights, biomes));  // R3-C: frozen oceans
        structTop = Math.max(structTop,
                buildCoralReef(c, b, heights, biomes)); // R3-C: warm reefs
        structTop = Math.max(structTop,
                buildCastle(c, b, heights));        // R3-C: rare strongholds
        buildMonsterRooms(c, b);    // vanilla monster_room dungeons
        Village builtVillage = buildVillages(c, b);
        plantTrees(c, b, trueTop, biomes);          // spec 10 step 9
        buildBeeNests(c, b, trueTop, biomes);       // R3-C: hives on trees
        plantGroundDecor(c, b, trueTop, biomes);

        // content-top hint for recomputeMaxSolidY: an UPPER BOUND on the
        // highest block this generator wrote (terrain fill, overhang band
        // tops, +14 covers the tallest tree canopy; village roofs/lamps sit
        // at most baseY+4/+3). The scan then starts from here instead of the
        // world top, which cuts ~90% of the empty-sky scan after generation.
        int top = maxTrue + 14;
        // R3-C structures can rise above the terrain band in ocean chunks
        // (iceberg spires, ship masts, desert temples, castle towers)
        if (structTop > top) top = structTop + 1;
        if (builtVillage != null && builtVillage.baseY + 8 > top) {
            top = builtVillage.baseY + 8;
        }
        if (top > Chunk.HEIGHT - 1) top = Chunk.HEIGHT - 1;
        c.maxSolidY = top;
    }

    /** Stone/deepslate plus strata accents: rare regional tuff and calcite
     *  bands (R16) layered into plain stone. */
    private int stoneStrata(int x, int y, int z, double sRoll) {
        int s = stoneOrDeepslate(x, y, z);
        if (s != Block.STONE) return s;
        if (sRoll < 0.16) {
            if (y >= 14 && y <= 46
                    && cellHash(x, y, z, seed ^ 0x77F17L, 100) < 50) {
                return Block.TUFF;
            }
        } else if (sRoll < 0.26) {
            int sea = Config.SEA_LEVEL;
            if (y >= sea - 34 && y <= sea - 12
                    && cellHash(x, y, z, seed ^ 0xCA1C7L, 100) < 40) {
                return Block.CALCITE;
            }
        }
        return s;
    }

    /**
     * Vanilla 1.21 stone->deepslate transition: full deepslate below
     * Caves.Y_DEEPSLATE_FULL with a random blend band of ~6 blocks up to
     * Caves.Y_DEEPSLATE_TOP (the bands come from the shared vanilla->game
     * y mapping in Caves.v2g).
     */
    private int stoneOrDeepslate(int x, int y, int z) {
        if (y < Caves.Y_DEEPSLATE_FULL) return Block.DEEPSLATE;
        if (y <= Caves.Y_DEEPSLATE_TOP) {
            double p = (Caves.Y_DEEPSLATE_TOP - y)
                    / (double) (Caves.Y_DEEPSLATE_TOP - Caves.Y_DEEPSLATE_FULL);
            if (cellHash(x, y, z, seed ^ 0xD3E9, 1000) < p * 1000.0) {
                return Block.DEEPSLATE;
            }
        }
        return Block.STONE;
    }

    // ---- Ore system: one documented ORES table (spec sections 5/6) -----------
    //
    // Every entry is an independent FEATURE with its own deterministic random
    // stream (seed ^ chunk ^ per-ore salt) - adding an ore never reshuffles
    // any other feature (spec 1.5). attempts_per_chunk is the feature COUNT,
    // never a per-block probability: each attempt samples x/z in the chunk,
    // y from the entry's height distribution, then walks a small blob vein
    // (vein_size +-1 steps) replacing ONLY host blocks (STONE/DEEPSLATE) and
    // honoring the exposure policy (vanilla buried-ore discard-on-air chance).
    // Vanilla y envelopes are mapped through Caves.v2g - the single vanilla
    // -> internal conversion point (internal SEA_LEVEL 96 == vanilla sea 63,
    // scale 96/128). Diamond stays rare: bottom-weighted small veins,
    // strongly suppressed when exposed to air. See docs/WORLDGEN.md.

    /** Height distribution kinds (spec 5.1 height_distribution). */
    private static final int DIST_UNIFORM = 0;    // flat over the band
    private static final int DIST_TRAPEZOID = 1;  // plateau, linear ramps outside
    private static final int DIST_BOTTOM = 2;     // weight rises toward minY

    /** Per-ore RNG salt base; each entry XORs a distinct multiple so streams
     *  are independent (spec 1.5 stable per-feature random streams). */
    private static final long SALT_ORE_BASE = 0x0EE51000L;

    /** Immutable ore feature description (spec 5.1 configurable fields). */
    private static final class OreSpec {
        final String name;
        final int attempts;        // attempts_per_chunk (feature count)
        final int veinSize;
        final int minY, maxY;      // internal Y envelope (Caves.v2g of vanilla)
        final int dist;
        final int platLo, platHi;  // trapezoid plateau (== for a triangular peak)
        final int ore;             // replacement block
        final int deepOre;         // deepslate-ground replacement variant
        final double discardOnAir; // exposure_policy: 0 exposed-ok, >0 buried chance
        final int biomeFilter;     // -1 any biome, else required Biome ordinal
        final boolean mesaOnly;    // badlands gold filter
        final long salt;
        OreSpec(String name, int attempts, int veinSize,
                int minY, int maxY, int dist, int platLo, int platHi,
                int ore, int deepOre, double discardOnAir,
                int biomeFilter, boolean mesaOnly, int idx) {
            this.name = name;
            this.attempts = attempts;
            this.veinSize = veinSize;
            this.minY = minY;
            this.maxY = maxY;
            this.dist = dist;
            this.platLo = platLo;
            this.platHi = platHi;
            this.ore = ore;
            this.deepOre = deepOre;
            this.discardOnAir = discardOnAir;
            this.biomeFilter = biomeFilter;
            this.mesaOnly = mesaOnly;
            this.salt = SALT_ORE_BASE ^ (0x9E3779B97F4A7C15L * (idx + 1));
        }
    }

    /** Helper: one ORES table row; vanilla y values mapped via Caves.v2g. */
    private static OreSpec oreRow(String name, int attempts, int veinSize,
                                  double vMin, double vMax, int dist,
                                  double vPlatLo, double vPlatHi,
                                  int ore, int deepOre, double discardOnAir,
                                  int biomeFilter, boolean mesaOnly, int idx) {
        return new OreSpec(name, attempts, veinSize,
                Caves.v2g(vMin), Caves.v2g(vMax), dist,
                Caves.v2g(vPlatLo), Caves.v2g(vPlatHi),
                ore, deepOre, discardOnAir, biomeFilter, mesaOnly, idx);
    }

    /**
     * THE ORES TABLE (spec 5.2 envelopes; vanilla Y -> Caves.v2g):
     *
     *  name          att/size  vanilla Y     distribution            notes
     *  granite        64 / 2    0..60        uniform                 stone variant
     *  diorite        64 / 2    0..60        uniform                 stone variant
     *  andesite       64 / 2    0..60        uniform                 stone variant
     *  tuff           64 / 2  -64..0        uniform                 deepslate zone
     *  dirt           33 / 7    0..160       uniform
     *  gravel         33 / 14 -64..320       uniform
     *  coal           20 / 17 -64..320       trapezoid 80..160       low at depth
     *  copper         16 / 20  -16..112      trapezoid 40..56        peak mid-band
     *  iron_upper      9 / 90   80..384      trapezoid 200..256      mountain-rich
     *  iron_middle    10 / 10  -24..56       trapezoid 8..24
     *  iron_small      4 / 10  -64..72       uniform
     *  gold            4 / 8   -64..32       trapezoid -24..-8       lower-weighted
     *  gold_badlands  20 / 9    32..256      uniform                 mesa columns only
     *  redstone        8 / 8   -64..15       bottom_weighted         strongly deep
     *  diamond         7 / 4   -64..16       bottom_weighted         rare; discard 0.8
     *  lapis           2 / 7   -64..64       triangular peak Y=0
     *  emerald         6 / 1   -16..320      uniform                 MOUNTAINS only
     */
    private static final OreSpec[] ORES = {
            oreRow("granite", 64, 2, 0, 60, DIST_UNIFORM, 0, 0,
                    Block.GRANITE, Block.GRANITE, 0.0, -1, false, 0),
            oreRow("diorite", 64, 2, 0, 60, DIST_UNIFORM, 0, 0,
                    Block.DIORITE, Block.DIORITE, 0.0, -1, false, 1),
            oreRow("andesite", 64, 2, 0, 60, DIST_UNIFORM, 0, 0,
                    Block.ANDESITE, Block.ANDESITE, 0.0, -1, false, 2),
            oreRow("tuff", 64, 2, -64, 0, DIST_UNIFORM, 0, 0,
                    Block.TUFF, Block.TUFF, 0.0, -1, false, 3),
            oreRow("dirt", 33, 7, 0, 160, DIST_UNIFORM, 0, 0,
                    Block.DIRT, Block.DIRT, 0.0, -1, false, 4),
            oreRow("gravel", 33, 14, -64, 320, DIST_UNIFORM, 0, 0,
                    Block.GRAVEL, Block.GRAVEL, 0.0, -1, false, 5),
            oreRow("coal", 20, 17, -64, 320, DIST_TRAPEZOID, 80, 160,
                    Block.COAL_ORE, Block.DEEPSLATE_COAL_ORE, 0.5, -1, false, 6),
            oreRow("copper", 16, 20, -16, 112, DIST_TRAPEZOID, 40, 56,
                    Block.COPPER_ORE, Block.DEEPSLATE_COPPER_ORE, 0.0, -1, false, 7),
            oreRow("iron_upper", 9, 90, 80, 384, DIST_TRAPEZOID, 200, 256,
                    Block.IRON_ORE, Block.DEEPSLATE_IRON_ORE, 0.0, -1, false, 8),
            oreRow("iron_middle", 10, 10, -24, 56, DIST_TRAPEZOID, 8, 24,
                    Block.IRON_ORE, Block.DEEPSLATE_IRON_ORE, 0.0, -1, false, 9),
            oreRow("iron_small", 4, 10, -64, 72, DIST_UNIFORM, 0, 0,
                    Block.IRON_ORE, Block.DEEPSLATE_IRON_ORE, 0.0, -1, false, 10),
            oreRow("gold", 4, 8, -64, 32, DIST_TRAPEZOID, -24, -8,
                    Block.GOLD_ORE, Block.DEEPSLATE_GOLD_ORE, 0.5, -1, false, 11),
            oreRow("gold_badlands", 20, 9, 32, 256, DIST_UNIFORM, 0, 0,
                    Block.GOLD_ORE, Block.DEEPSLATE_GOLD_ORE, 0.0, -1, true, 12),
            oreRow("redstone", 8, 8, -64, 15, DIST_BOTTOM, 0, 0,
                    Block.REDSTONE_ORE, Block.DEEPSLATE_REDSTONE_ORE, 0.0, -1, false, 13),
            oreRow("diamond", 7, 4, -64, 16, DIST_BOTTOM, 0, 0,
                    Block.DIAMOND_ORE, Block.DEEPSLATE_DIAMOND_ORE, 0.8, -1, false, 14),
            oreRow("lapis", 2, 7, -64, 64, DIST_TRAPEZOID, 0, 0,
                    Block.LAPIS_ORE, Block.DEEPSLATE_LAPIS_ORE, 0.0, -1, false, 15),
            oreRow("emerald", 6, 1, -16, 320, DIST_UNIFORM, 0, 0,
                    Block.EMERALD_ORE, Block.DEEPSLATE_EMERALD_ORE, 0.0,
                    Biome.MOUNTAINS.ordinal(), false, 16),
    };

    /** Runs the whole ORES table on one chunk (spec section 6 pipeline). */
    private void placeOreVeins(Chunk c, short[] b, int[] trueTop,
                               Biome[] biomes, boolean[] mesa) {
        for (int k = 0; k < ORES.length; k++) {
            OreSpec s = ORES[k];
            if (s.maxY < s.minY) continue;
            // stable per-feature stream: seed ^ chunk ^ per-ore salt
            Random rng = new Random(seed
                    ^ (c.cx * 0x9E3779B97F4AL) ^ (c.cz * 0xBF58476D1CE4EL) ^ s.salt);
            for (int t = 0; t < s.attempts; t++) {
                int lx = rng.nextInt(Chunk.SIZE);
                int lz = rng.nextInt(Chunk.SIZE);
                int i = lz * Chunk.SIZE + lx;
                if (s.biomeFilter >= 0 && biomes[i].ordinal() != s.biomeFilter) {
                    continue;                        // emerald: MOUNTAINS only
                }
                if (s.mesaOnly && !mesa[i]) {
                    continue;                        // gold: badlands bonus
                }
                int y = sampleOreY(rng, s);
                if (s.biomeFilter >= 0 || s.mesaOnly) {
                    // biome-restricted features stay buried under the TRUE
                    // surface of their host column
                    if (y > trueTop[i] - 8) continue;
                }
                placeVein(c, b, lx, y, lz, s, rng);
            }
        }
    }

    /** Samples one attempt y from the entry's height distribution. */
    private static int sampleOreY(Random rng, OreSpec s) {
        int span = s.maxY - s.minY;
        if (span <= 0) return s.minY;
        switch (s.dist) {
            case DIST_BOTTOM:
                // weight rises linearly toward minY (rejection, 6 tries)
                for (int k = 0; k < 6; k++) {
                    int y = s.minY + rng.nextInt(span + 1);
                    if (rng.nextDouble() < (double) (s.maxY - y) / span) return y;
                }
                return s.minY;
            case DIST_TRAPEZOID: {
                int lo = Math.max(s.minY, s.platLo);
                int hi = Math.min(s.maxY, s.platHi);
                for (int k = 0; k < 6; k++) {
                    int y = s.minY + rng.nextInt(span + 1);
                    double w;
                    if (y < lo) {
                        w = lo > s.minY ? (double) (y - s.minY) / (lo - s.minY) : 1.0;
                    } else if (y > hi) {
                        w = hi < s.maxY ? (double) (s.maxY - y) / (s.maxY - hi) : 1.0;
                    } else {
                        w = 1.0;                     // plateau (== -> triangular)
                    }
                    if (rng.nextDouble() < w) return y;
                }
                return lo + rng.nextInt(Math.max(1, hi - lo + 1));
            }
            default:                                 // DIST_UNIFORM
                return s.minY + rng.nextInt(span + 1);
        }
    }

    /** One blob vein: vein_size +-1 random-walk steps from the seed cell. */
    private void placeVein(Chunk c, short[] b, int x0, int y0, int z0,
                           OreSpec s, Random rng) {
        int x = x0, z = z0, y = y0;
        for (int i = 0; i < s.veinSize; i++) {
            if (x >= 0 && x < Chunk.SIZE && z >= 0 && z < Chunk.SIZE
                    && y > 0 && y < Chunk.HEIGHT) {
                tryOreBlock(c, b, x, y, z, s, rng);
            }
            x += rng.nextInt(3) - 1;
            y += rng.nextInt(3) - 1;
            z += rng.nextInt(3) - 1;
        }
    }

    /** QA/self-test hook: runs only the ore stage on an arbitrary prepared
     *  chunk (WorldGenSpecTests host-purity probe - the same code path the
     *  real pipeline uses). */
    public void qaRunOreStage(Chunk c, short[] b, int[] trueTop,
                              Biome[] biomes, boolean[] mesa) {
        placeOreVeins(c, b, trueTop, biomes, mesa);
    }

    /** Replaces one host cell (STONE / DEEPSLATE only - never air, water,
     *  bedrock or other host-ineligible blocks, spec 13) with the entry's
     *  ore, honoring the exposure policy (vanilla discard-on-air chance). */
    private static void tryOreBlock(Chunk c, short[] b, int x, int y, int z,
                                    OreSpec s, Random rng) {
        int idx = Chunk.index(x, y, z);
        int cur = b[idx] & 0xFFFF;
        boolean stone = cur == Block.STONE;
        if (!stone && cur != Block.DEEPSLATE) return;
        if (s.discardOnAir > 0.0 && exposedToAir(c, b, x, y, z)
                && rng.nextDouble() < s.discardOnAir) {
            return;
        }
        b[idx] = (short) (stone ? s.ore : s.deepOre);
    }

    /** True when any in-chunk neighbour of the cell is cave air / fluid. */
    private static boolean exposedToAir(Chunk c, short[] b, int x, int y, int z) {
        for (int k = 0; k < 6; k++) {
            int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
            int ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
            int nz = z + (k == 4 ? 1 : k == 5 ? -1 : 0);
            if (nx < 0 || nx >= Chunk.SIZE || nz < 0 || nz >= Chunk.SIZE
                    || ny < 0 || ny >= Chunk.HEIGHT) {
                continue;   // out-of-chunk neighbours count as solid (deterministic)
            }
            int n = b[Chunk.index(nx, ny, nz)] & 0xFFFF;
            if (n == Block.AIR || n == Block.WATER || n == Block.LAVA) return true;
        }
        return false;
    }

    // ---- Dungeons: vanilla "monster room" feature ------------------------------
    //
    // Small cobble rooms carved into solid stone with mossy floor patches, a
    // spawner and loot chest(s), placed by deterministic per-chunk attempts:
    // 10 in the mid underground band plus 4 in the deepslate depths (vanilla
    // monster_room / monster_room_deep). An attempt only builds when its
    // whole shell fits in solid stone/deepslate at least 6 blocks under the
    // surface, and walls open doorways where they touch cave air so rooms
    // join the cave network.

    private void buildMonsterRooms(Chunk c, short[] b) {
        Random rng = new Random(seed
                ^ (c.cx * 0xA5F00D1L) ^ (c.cz * 0x3C0FFEE1L) ^ 0xD00DL);
        for (int t = 0; t < 10; t++) {
            if (rng.nextInt(100) < 35) {
                tryMonsterRoom(c, b, rng, Caves.Y_ROOM_MIN, Caves.Y_ROOM_MAX);
            }
        }
        for (int t = 0; t < 4; t++) {
            if (rng.nextInt(100) < 25) {
                tryMonsterRoom(c, b, rng, Caves.Y_ROOM_DEEP_MIN, Caves.Y_ROOM_DEEP_MAX);
            }
        }
    }

    /** Tries one monster room; returns true when it was built. */
    private boolean tryMonsterRoom(Chunk c, short[] b, Random rng, int yMin, int yMax) {
        if (yMax <= yMin) return false;
        int w = 5 + rng.nextInt(5);                 // 5..9 across
        int d = 5 + rng.nextInt(5);
        int hh = 4 + rng.nextInt(3);                // 4..6 tall (interior)
        int ox = 1 + rng.nextInt(Chunk.SIZE - w - 2);
        int oz = 1 + rng.nextInt(Chunk.SIZE - d - 2);
        int oy = yMin + rng.nextInt(yMax - yMin + 1);
        if (oy - 1 < 5 || oy + hh + 6 >= Chunk.HEIGHT) return false;

        // sealed under the surface: every footprint column keeps >= 6 blocks
        // of cover (this also keeps rooms out of oceans and villages)
        for (int lz = oz; lz < oz + d; lz++) {
            for (int lx = ox; lx < ox + w; lx++) {
                if (oy + hh + 6 > heightAt(c.worldX + lx, c.worldZ + lz)) return false;
            }
        }
        // the whole shell must sit in solid stone/deepslate
        for (int y = oy - 1; y <= oy + hh; y++) {
            for (int lz = oz; lz < oz + d; lz++) {
                for (int lx = ox; lx < ox + w; lx++) {
                    boolean shell = y == oy - 1 || y == oy + hh
                            || lx == ox || lx == ox + w - 1
                            || lz == oz || lz == oz + d - 1;
                    if (!shell) continue;
                    int cur = b[Chunk.index(lx, y, lz)] & 0xFFFF;
                    if (cur != Block.STONE && cur != Block.DEEPSLATE) return false;
                }
            }
        }

        int x1 = ox + w - 1, z1 = oz + d - 1;
        // carve: interior air, cobble shell with mossy floor patches
        for (int y = oy - 1; y <= oy + hh; y++) {
            for (int lz = oz; lz <= z1; lz++) {
                for (int lx = ox; lx <= x1; lx++) {
                    int idx = Chunk.index(lx, y, lz);
                    if (y == oy - 1) {
                        b[idx] = (short) (cellHash(c.worldX + lx, y, c.worldZ + lz,
                                seed ^ 0x44055L, 100) < 60
                                        ? Block.MOSSY_COBBLE : Block.COBBLE);
                    } else if (y == oy + hh) {
                        b[idx] = (short) Block.COBBLE;
                    } else if (lx == ox || lx == x1 || lz == oz || lz == z1) {
                        b[idx] = (short) (cellHash(c.worldX + lx, y, c.worldZ + lz,
                                seed ^ 0x44056L, 100) < 30
                                        ? Block.MOSSY_COBBLE : Block.COBBLE);
                    } else {
                        b[idx] = (short) Block.AIR;
                    }
                }
            }
        }
        // knock doorways where a wall cell touches outside cave air
        for (int y = oy; y < oy + hh; y++) {
            for (int lz = oz; lz <= z1; lz++) {
                for (int lx = ox; lx <= x1; lx++) {
                    boolean wall = lx == ox || lx == x1 || lz == oz || lz == z1;
                    if (wall && opensToCave(b, lx, y, lz, ox, oz, x1, z1)) {
                        b[Chunk.index(lx, y, lz)] = Block.AIR;
                    }
                }
            }
        }
        // spawner in the middle + loot chest(s) on the floor
        b[Chunk.index(ox + w / 2, oy, oz + d / 2)] = Block.SPAWNER;
        b[Chunk.index(ox + 1, oy, oz + 1)] = Block.CHEST;
        if (w >= 7 && d >= 7 && rng.nextInt(100) < 30) {
            b[Chunk.index(x1 - 1, oy, z1 - 1)] = Block.CHEST;
        }
        return true;
    }

    /** True when any orthogonal neighbour outside the room box is cave air. */
    private static boolean opensToCave(short[] b, int lx, int y, int lz,
                                       int x0, int z0, int x1, int z1) {
        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};
        for (int k = 0; k < 4; k++) {
            int nx = lx + dx[k], nz = lz + dz[k];
            if (nx >= x0 && nx <= x1 && nz >= z0 && nz <= z1) continue;  // inside room
            if (nx < 0 || nx >= Chunk.SIZE || nz < 0 || nz >= Chunk.SIZE
                    || y < 0 || y >= Chunk.HEIGHT) {
                continue;
            }
            if (b[Chunk.index(nx, y, nz)] == Block.AIR) return true;
        }
        return false;
    }

    // ---- Villages (vanilla placement numbers) -----------------------------------
    //
    // The world is divided into VILLAGE_REGION x VILLAGE_REGION chunk cells
    // with vanilla spacing (34 chunks), separation (8 chunks) and salt
    // (10387312): every region cell attempts one village whose center sits
    // at least VILLAGE_SEPARATION chunks from the cell edge, so centers can
    // never be closer than the separation. Biome + terrain checks reject
    // unsuitable cells. Every chunk that overlaps a village rebuilds the
    // SAME pieces from the SAME seeded numbers and writes only the cells
    // that fall inside itself - the classic "structure pieces" trick.
    //
    // A village = stone well with a plank roof in the middle, 5-7 wooden
    // houses (two sizes, glass windows, doors, torches, crafting table +
    // furnace inside), two irrigated wheat farms, gravel paths that follow
    // the terrain from the well to every building, and torch lamp posts.

    private static final int VILLAGE_REGION = Config.VILLAGE_REGION_CHUNKS;
    /** Vanilla village spacing/separation in chunks (structure placement). */
    private static final int VILLAGE_SEPARATION = 8;
    /** Vanilla structure salt for villages (structure_location data). */
    private static final long VILLAGE_SALT = 10387312L;
    /** Soft radius (blocks) around the center where buildings are placed. */
    private static final int VILLAGE_RADIUS = 26;

    /** Immutable village description, rebuilt identically on demand. */
    public static final class Village {
        public final int cx, cz;   // center block coordinates
        public final int baseY;    // common ground level of the whole village
        final long s;              // layout seed
        Village(int cx, int cz, int baseY, long s) {
            this.cx = cx; this.cz = cz; this.baseY = baseY; this.s = s;
        }
    }

    /** The village whose pieces can reach chunk (ccx, ccz), or null.
     *  Region rolls are memoized: villageInRegion is a pure (but noisy +
     *  expensive) function of the region cell, so every overlapping chunk
     *  in a village area used to re-roll it from scratch. Null results are
     *  cached too (containsKey distinguishes "rolled: no village" from
     *  "not rolled yet"). */
    private final java.util.HashMap<Long, Village> villageRegionCache =
            new java.util.HashMap<>();

    private Village villageNear(int ccx, int ccz) {
        int rmin = Math.floorDiv(ccx - 3, VILLAGE_REGION);
        int rmax = Math.floorDiv(ccx + 3, VILLAGE_REGION);
        int zmin = Math.floorDiv(ccz - 3, VILLAGE_REGION);
        int zmax = Math.floorDiv(ccz + 3, VILLAGE_REGION);
        Village found = null;
        for (int rz = zmin; rz <= zmax; rz++) {
            for (int rx = rmin; rx <= rmax; rx++) {
                Village v = villageInRegion(rx, rz);
                if (v == null) continue;
                int dx = ccx * Chunk.SIZE + 8 - v.cx;
                int dz = ccz * Chunk.SIZE + 8 - v.cz;
                if (Math.sqrt(dx * dx + dz * dz) < VILLAGE_RADIUS + 14) found = v;
            }
        }
        return found;
    }

    /** Rolls one region cell into a village (pure function of rx, rz, seed).
     *  Vanilla spacing/separation/salt; biome and terrain checks do the
     *  filtering. Public so the headless self-test can locate villages.
     *  Results are memoized per (rx, rz) - the roll is pure, so the cached
     *  village is identical to a fresh roll. */
    public Village villageInRegion(int rx, int rz) {
        long key = ((long) rx << 32) | (rz & 0xFFFFFFFFL);
        Village v;
        synchronized (villageRegionCache) {
            v = villageRegionCache.get(key);
            if (v != null || villageRegionCache.containsKey(key)) return v;
        }
        v = rollVillageInRegion(rx, rz);
        synchronized (villageRegionCache) {
            villageRegionCache.put(key, v);
        }
        return v;
    }

    /** The unmemoized village region roll (see villageInRegion). */
    private Village rollVillageInRegion(int rx, int rz) {
        long hs = seed ^ (rx * 0x51A117L) ^ (rz * 0xC0FFEEL) ^ VILLAGE_SALT;
        Random rng = new Random(hs);
        // separation: the center stays >= 8 chunks from every cell edge
        int offX = VILLAGE_SEPARATION
                + rng.nextInt(VILLAGE_REGION - 2 * VILLAGE_SEPARATION);
        int offZ = VILLAGE_SEPARATION
                + rng.nextInt(VILLAGE_REGION - 2 * VILLAGE_SEPARATION);
        int cx = (rx * VILLAGE_REGION + offX) * Chunk.SIZE + 8;
        int cz = (rz * VILLAGE_REGION + offZ) * Chunk.SIZE + 8;
        Biome biome = biomeAt(cx, cz);
        // classic placement rules: plains, savanna and taiga villages, plus
        // temperate forest clearings (wooden houses fit all of them)
        if (biome != Biome.PLAINS && biome != Biome.SAVANNA
                && biome != Biome.FOREST && biome != Biome.DENSE_FOREST
                && biome != Biome.TAIGA) return null;
        int baseY = heightAt(cx, cz);
        int sea = Config.SEA_LEVEL;
        if (baseY <= sea + 2 || baseY > sea + 36) return null;
        // flat ground: sample a ring, reject rolling terrain
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            int sx = cx + (int) (Math.cos(a) * 22);
            int sz = cz + (int) (Math.sin(a) * 22);
            if (Math.abs(heightAt(sx, sz) - baseY) > 8) return null;
        }
        return new Village(cx, cz, baseY, hs);
    }

    /** Builds the village overlapping this chunk, if any; returns the
     *  village (null when none) so generate() can bound the content top. */
    private Village buildVillages(Chunk c, short[] b) {
        Village v = villageNear(c.cx, c.cz);
        if (v == null) return null;
        Random rng = new Random(v.s ^ 0x0F10DL);

        buildWell(c, b, v);

        // houses on a ring around the well. Farm plots are planned FIRST and
        // overlapping house sites are skipped, so farm clearing can never
        // erase a built house's walls or doors (vanilla villages have no
        // overlapping structures).
        int houses = 5 + rng.nextInt(3);
        double ang0 = rng.nextDouble() * Math.PI * 2;
        int[][] farmRects = new int[2][];
        int[][] farmPos = new int[2][];
        for (int i = 0; i < 2; i++) {
            double a = ang0 + Math.PI + i * Math.PI + (rng.nextDouble() - 0.5) * 0.4;
            int r = 11 + rng.nextInt(6);
            int fx = v.cx + (int) (Math.cos(a) * r);
            int fz = v.cz + (int) (Math.sin(a) * r);
            farmPos[i] = new int[] {fx, fz};
            farmRects[i] = new int[] {fx - 1, fz - 1, fx + 7, fz + 5};  // 7x5 plot + margin
        }
        java.util.List<int[]> builtHouses = new java.util.ArrayList<>();
        for (int i = 0; i < houses; i++) {
            double a = ang0 + i * (Math.PI * 2 / houses)
                    + (rng.nextDouble() - 0.5) * 0.5;
            int r = 12 + rng.nextInt(8);
            int hx = v.cx + (int) (Math.cos(a) * r);
            int hz = v.cz + (int) (Math.sin(a) * r);
            boolean medium = rng.nextInt(100) < 40;
            int w = medium ? 8 : 6, d = medium ? 7 : 6, walls = medium ? 3 : 2;
            int[] rect = {hx - 1, hz - 1, hx + w, hz + d};
            boolean clashes = false;
            for (int[] f : farmRects) if (intersects(rect, f)) clashes = true;
            for (int[] h : builtHouses) if (intersects(rect, h)) clashes = true;
            if (clashes) continue;   // keep the reserved site empty
            builtHouses.add(rect);
            // path first: the 2-wide trail to the door would otherwise clear
            // the door cell + its neighbour out of the finished wall
            buildPath(c, b, v, v.cx, v.cz, hx + w / 2, hz + d);
            buildVillageHouse(c, b, v, hx, hz, w, d, walls);
        }
        // two irrigated wheat farms
        for (int i = 0; i < 2; i++) {
            buildVillageFarm(c, b, v, farmPos[i][0], farmPos[i][1]);
            buildPath(c, b, v, v.cx, v.cz, farmPos[i][0] + 3, farmPos[i][1]);
        }
        // torch lamp posts scattered between the buildings
        int lamps = 5 + rng.nextInt(3);
        for (int i = 0; i < lamps; i++) {
            double a = rng.nextDouble() * Math.PI * 2;
            int r = 4 + rng.nextInt(9);
            buildLamp(c, b, v, v.cx + (int) (Math.cos(a) * r),
                    v.cz + (int) (Math.sin(a) * r));
        }
        return v;
    }

    /** True when two {x0,z0,x1,z1} rectangles overlap (village site booking). */
    private static boolean intersects(int[] a, int[] b) {
        return a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3];
    }

    /** Writes one cell only if it falls inside the chunk being generated. */
    private void setIn(Chunk c, short[] b, int wx, int wy, int wz, int id) {
        int lx = wx - c.worldX;
        int lz = wz - c.worldZ;
        if (lx < 0 || lx >= Chunk.SIZE || lz < 0 || lz >= Chunk.SIZE) return;
        if (wy < 0 || wy >= Chunk.HEIGHT) return;
        b[Chunk.index(lx, wy, lz)] = (short) id;
    }

    /**
     * Flattens one footprint column: clears everything above the floor
     * level, sets the floor block, and anchors the building with a
     * foundation of cobble + dirt down to the natural terrain.
     */
    private void villageColumn(Chunk c, short[] b, int wx, int wz,
                               int floorY, int clearTo, int floor) {
        int t = heightAt(wx, wz);
        for (int y = t + 1; y <= clearTo; y++) {
            setIn(c, b, wx, y, wz, Block.AIR);
        }
        if (t >= floorY) {
            for (int y = floorY; y <= Math.min(t, clearTo); y++) {
                setIn(c, b, wx, y, wz, Block.AIR);
            }
        }
        setIn(c, b, wx, floorY, wz, floor);
        for (int y = floorY - 1; y > t && y > floorY - 6; y--) {
            setIn(c, b, wx, y, wz, (y == floorY - 1) ? Block.COBBLE : Block.DIRT);
        }
    }

    private void buildVillageHouse(Chunk c, short[] b, Village v,
                                   int ox, int oz, int w, int d, int walls) {
        for (int lz = 0; lz < d; lz++) {
            for (int lx = 0; lx < w; lx++) {
                villageColumn(c, b, ox + lx, oz + lz, v.baseY,
                        v.baseY + walls + 3, Block.PLANKS);
            }
        }
        // walls with alternating glass windows on the perimeter
        for (int y = 1; y <= walls; y++) {
            for (int lz = 0; lz < d; lz++) {
                for (int lx = 0; lx < w; lx++) {
                    boolean perim = lx == 0 || lx == w - 1 || lz == 0 || lz == d - 1;
                    if (!perim) continue;
                    boolean corner = (lx == 0 || lx == w - 1) && (lz == 0 || lz == d - 1);
                    int id = corner ? Block.LOG : Block.PLANKS;
                    if (!corner && y == 2 && (lx + lz) % 2 == 0) id = Block.GLASS;
                    setIn(c, b, ox + lx, v.baseY + y, oz + lz, id);
                }
            }
        }
        // door on the +Z wall center
        int dx = ox + w / 2;
        setIn(c, b, dx, v.baseY + 1, oz + d - 1, Block.DOOR_LOWER_N);
        setIn(c, b, dx, v.baseY + 2, oz + d - 1, Block.DOOR_UPPER_N);
        // flat roof with a spruce trim
        for (int lz = 0; lz < d; lz++) {
            for (int lx = 0; lx < w; lx++) {
                int id = (lx == 0 || lx == w - 1 || lz == 0 || lz == d - 1)
                        ? Block.SPRUCE_PLANKS : Block.PLANKS;
                setIn(c, b, ox + lx, v.baseY + walls + 1, oz + lz, id);
            }
        }
        // interior furnishing
        setIn(c, b, ox + 1, v.baseY + 1, oz + 1, Block.CRAFT_TABLE);
        setIn(c, b, ox + w - 2, v.baseY + 1, oz + 1, Block.FURNACE);
        setIn(c, b, ox + w - 2, v.baseY + 1, oz + d - 2, Block.TORCH);
    }

    private void buildVillageFarm(Chunk c, short[] b, Village v, int ox, int oz) {
        int w = 7, d = 5;
        for (int lz = 0; lz < d; lz++) {
            for (int lx = 0; lx < w; lx++) {
                villageColumn(c, b, ox + lx, oz + lz, v.baseY, v.baseY + 4, Block.LOG);
            }
        }
        // irrigated interior: wheat rows. USER RULE (uniform water level):
        // farm irrigation channels used to carry water at the village's own
        // baseY (villages roll 2..36 blocks above the sea), which read as
        // perched water - farms are now fully dry crops on farmland.
        for (int lz = 1; lz < d - 1; lz++) {
            for (int lx = 1; lx < w - 1; lx++) {
                setIn(c, b, ox + lx, v.baseY, oz + lz, Block.FARMLAND);
                int stage = cellHash(ox + lx, v.baseY, oz + lz, v.s ^ 0xF3D, 4);
                setIn(c, b, ox + lx, v.baseY + 1, oz + lz, Block.cropAtStage(stage));
            }
        }
    }

    private void buildWell(Chunk c, short[] b, Village v) {
        for (int lz = -1; lz <= 1; lz++) {
            for (int lx = -1; lx <= 1; lx++) {
                villageColumn(c, b, v.cx + lx, v.cz + lz, v.baseY,
                        v.baseY + 4, Block.COBBLE);
            }
        }
        // Well water stays on EVERY village (contained man-made body: the
        // cobble shaft walls it in and it reads as a well, not as a water
        // level; the USER one-level rule targets natural surface water -
        // oceans, rivers, lakes, pools. The village selftest also pins the
        // water at the well center, so it must never roll a dry shaft).
        setIn(c, b, v.cx, v.baseY, v.cz, Block.WATER);
        setIn(c, b, v.cx, v.baseY - 1, v.cz, Block.WATER);
        setIn(c, b, v.cx, v.baseY - 2, v.cz, Block.COBBLE);
        // corner posts + plank roof
        int[][] corners = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        for (int[] p : corners) {
            setIn(c, b, v.cx + p[0], v.baseY + 1, v.cz + p[1], Block.LOG);
            setIn(c, b, v.cx + p[0], v.baseY + 2, v.cz + p[1], Block.LOG);
        }
        for (int lz = -1; lz <= 1; lz++) {
            for (int lx = -1; lx <= 1; lx++) {
                setIn(c, b, v.cx + lx, v.baseY + 3, v.cz + lz, Block.SPRUCE_PLANKS);
            }
        }
    }

    private void buildLamp(Chunk c, short[] b, Village v, int wx, int wz) {
        int g = Math.max(heightAt(wx, wz), v.baseY);
        setIn(c, b, wx, g + 1, wz, Block.LOG);
        setIn(c, b, wx, g + 2, wz, Block.LOG);
        setIn(c, b, wx, g + 3, wz, Block.TORCH);
    }

    /** Gravel path from the well to a building, following the terrain.
     *  Skips the well footprint so the path never punches through it. */
    private void buildPath(Chunk c, short[] b, Village v, int x0, int z0, int x1, int z1) {
        int x = x0, z = z0;
        while (x != x1) { pathCell(c, b, v, x, z); x += Integer.signum(x1 - x); }
        while (z != z1) { pathCell(c, b, v, x, z); z += Integer.signum(z1 - z); }
        pathCell(c, b, v, x, z);
    }

    private void pathCell(Chunk c, short[] b, Village v, int wx, int wz) {
        if (Math.abs(wx - v.cx) <= 1 && Math.abs(wz - v.cz) <= 1) return;  // the well
        int t = heightAt(wx, wz);
        if (t <= Config.SEA_LEVEL) return;                // no paths through water
        setIn(c, b, wx, t, wz, Block.GRAVEL);
        setIn(c, b, wx, t + 1, wz, Block.AIR);
        setIn(c, b, wx, t + 2, wz, Block.AIR);
    }

    /** Classic ragged bedrock: solid at y=0, scattered up to y=2. */
    private boolean isBedrockLayer(int x, int y, int z) {
        if (y == 0) return true;
        if (y == 1) return cellHash(x, y, z, seed ^ 0xBED, 4) != 0;
        return cellHash(x, y, z, seed ^ 0xBED, 8) == 0;
    }

    /** Surface block per biome (spec section 2: each biome has its own look). */
    private int surfaceBlock(Biome biome, int h, int sea, boolean sandy,
                              boolean rocky, boolean mesa, int patch, int wx, int wz) {
        switch (biome) {
            case DESERT:    return mesa ? Block.SANDSTONE : Block.SAND;
            case BEACH:     return Block.SAND;
            case RIVER:     return cellHash(wx, h, wz, seed ^ 0x51D3L, 4) == 0
                                    ? Block.GRAVEL : Block.SAND;
            case OCEAN:     return Block.SAND;
            case DEEP_OCEAN:return cellHash(wx, h, wz, seed ^ 0xF100, 3) == 0
                                    ? Block.GRAVEL : Block.SAND;
            case MOUNTAINS:
                if (h >= snowLine()) return Block.SNOW;      // snow caps
                if (h >= snowLine() - 12) return Block.STONE;
                return Block.GRASS;
            case TAIGA:     return patch == PATCH_PODZOL ? Block.PODZOL : Block.SNOW;
            case SNOWY_PLAINS:
                return patch == PATCH_PODZOL ? Block.PODZOL : Block.SNOW;
            case SWAMP:     return Block.GRASS;
            case JUNGLE:    return Block.GRASS;
            case SAVANNA:   return Block.GRASS;
            default:                                         // plains / forests
                if (h <= sea + 1) return Block.SAND;
                if (patch == PATCH_MYCELIUM) return Block.MYCELIUM;
                if (patch == PATCH_PODZOL) return Block.PODZOL;
                return Block.GRASS;
        }
    }

    /** Sub-surface (3 blocks under the surface) per biome. */
    private int subsurfaceBlock(Biome biome, boolean sandy, boolean rocky, boolean mesa) {
        if (mesa) return Block.SANDSTONE;
        switch (biome) {
            case DESERT:    return Block.SANDSTONE;          // sandstone under dunes
            case BEACH:
            case RIVER:
            case OCEAN:
            case DEEP_OCEAN:return sandy ? Block.SAND : Block.DIRT;
            case MOUNTAINS: return Block.STONE;
            case SNOWY_PLAINS:
            case TAIGA:     return Block.DIRT;
            default:        return sandy ? Block.SAND : Block.DIRT;
        }
    }

    /** Water column fill for oceans / rivers / swamp pools (source blocks).
     *  USER RULE: every natural water surface sits at exactly ONE level -
     *  SEA_LEVEL - across the whole world (the old swamp exception let pools
     *  read one block below the sea; they now merge with the same plane). */
    private int waterColumn(Biome biome, int wx, int y, int wz) {
        return Block.WATER;
    }

    /** Frozen-ocean condition (spec: freeze where temperature allows): the
     *  existing snowy temperature threshold (biomeOf: t &lt; -0.15) over
     *  open OCEAN/DEEP_OCEAN columns. Drives the PACKED_ICE sea sheet and is
     *  consistent with (slightly wider than) the iceberg field roll. */
    private static boolean frozenOcean(Biome biome, float temp) {
        if (biome != Biome.OCEAN && biome != Biome.DEEP_OCEAN) return false;
        return temp < -0.15f;
    }

    /** Weirdness-driven rare surface variants (spec 3.1: swapped surface
     *  patches in high-|weirdness| pockets; no new biome names). */
    private static int weirdSurface(int id, Biome biome, double weird) {
        if (weird > 0.62) {
            if (id == Block.GRASS) return Block.PODZOL;            // swapped patch
            if (id == Block.SAND && biome == Biome.DESERT) return Block.GRAVEL;
        } else if (weird < -0.62) {
            if (id == Block.GRASS) return Block.COARSE_DIRT;
        }
        return id;
    }

    /**
     * Surface rules applied to a column's TRUE top solid when it is a 3D
     * band top (spec 3.3: exposure-aware surface): ledge tops get the biome
     * surface (grass/sand, snow above the snow line), the blocks directly
     * under the top get the biome subsurface (dirt), and the band cells
     * below stay bare cliff rock. Stone cliff fronts are never grassed.
     */
    private void applyBandSurface(Chunk c, short[] b, int lx, int lz,
                                  int tt, Biome biome, boolean craggy,
                                  boolean mesa, double weird) {
        final int sea = Config.SEA_LEVEL;
        boolean sandy = biome == Biome.DESERT || biome == Biome.BEACH
                || tt <= sea + 1 || biome == Biome.OCEAN
                || biome == Biome.DEEP_OCEAN || biome == Biome.RIVER;
        boolean rocky = biome == Biome.MOUNTAINS;
        int id = surfaceBlock(biome, tt, sea, sandy, rocky, mesa,
                PATCH_NONE, 0, 0);
        id = weirdSurface(id, biome, weird);
        if (craggy && tt >= snowLine()) id = Block.SNOW;   // snow-capped ledges
        b[Chunk.index(lx, tt, lz)] = (short) id;
        int sub = subsurfaceBlock(biome, sandy, rocky, mesa);
        for (int y = tt - 1; y >= tt - 3 && y > 0; y--) {
            int idx = Chunk.index(lx, y, lz);
            int cur = b[idx] & 0xFFFF;
            if (cur == Block.STONE || cur == Block.DEEPSLATE
                    || cur == Block.SANDSTONE) {
                b[idx] = (short) sub;
            }
        }
    }

    // ------------------------------------------------------------------------
    // Aquifers (spec section 4)
    // ------------------------------------------------------------------------

    /**
     * Floods SEALED deep carved chambers with aquifer water (spec 4): after
     * cave/ravine carving, every air pocket that intersects the mid-depth
     * band y in [AQU_MIN_Y, SEA_LEVEL-12] and is CLOSED (solid floor, solid
     * ceiling at or below the local grid-quantized aquifer table) floods
     * with WATER sources from its pocket bottom up to its ceiling. A 6-
     * neighbour seal fixpoint then keeps only cells fully surrounded by
     * solid-or-water, so whatever survives is completely enclosed: the
     * fluid sim can never drain it at rest (mining into the wall releases
     * it, like vanilla), aquifers never connect to the ocean, never pour
     * out of cave entrances (open pockets have ceilings above the table and
     * stay dry), and no exposed natural water surface can appear outside
     * the single SEA_LEVEL plane. Deep lava lakes (y &lt;= 11) are untouched:
     * pockets whose floor touches lava stay dry. Deterministic: pure
     * per-column pocket slices + a global grid level; the fixpoint is the
     * unique greatest closed set, so sweep order never changes the result.
     */
    private void fillAquifers(Chunk c, short[] b) {
        final int W = Chunk.SIZE;
        final int yMin = AQU_MIN_Y;
        final int yMax = Config.SEA_LEVEL - 12;
        if (yMax <= yMin + 2) return;

        // 1. provisional fill: pockets that intersect the band and close
        //    under a solid ceiling at/below the local table level
        for (int lz = 0; lz < W; lz++) {
            for (int lx = 0; lx < W; lx++) {
                int lvl = aquiferLevel(c.worldX + lx, c.worldZ + lz);
                int y0 = -1;
                for (int y = yMin; y <= yMax; y++) {
                    if ((b[Chunk.index(lx, y, lz)] & 0xFFFF) == Block.AIR) {
                        y0 = y;
                        break;
                    }
                }
                if (y0 < 0) continue;            // no band air: nothing to flood
                int b0 = y0;                     // true pocket bottom
                while (b0 - 1 >= 1
                        && (b[Chunk.index(lx, b0 - 1, lz)] & 0xFFFF) == Block.AIR) {
                    b0--;
                }
                int below = b0 - 1 >= 0
                        ? (b[Chunk.index(lx, b0 - 1, lz)] & 0xFFFF) : Block.BEDROCK;
                if (below == Block.AIR || below == Block.WATER
                        || below == Block.LAVA) {
                    continue;                    // open/lava floor: stay dry
                }
                int t0 = y0;                     // true pocket ceiling
                while (t0 + 1 < Chunk.HEIGHT
                        && (b[Chunk.index(lx, t0 + 1, lz)] & 0xFFFF) == Block.AIR) {
                    t0++;
                }
                if (t0 > lvl) continue;          // ceiling above the table: keep dry
                for (int y = b0; y <= t0; y++) {
                    b[Chunk.index(lx, y, lz)] = (short) Block.WATER;
                }
            }
        }

        // 2. seal fixpoint: a water cell survives only when all SIX neighbours
        //    are solid or water (unique greatest closed set - order-independent)
        for (int round = 0; round < AQU_MAX_ROUNDS; round++) {
            boolean changed = false;
            for (int y = Math.max(1, yMin - 40); y <= yMax; y++) {
                for (int lz = 0; lz < W; lz++) {
                    for (int lx = 0; lx < W; lx++) {
                        int idx = Chunk.index(lx, y, lz);
                        if ((b[idx] & 0xFFFF) != Block.WATER) continue;
                        if (!aquiferCellSealed(c, b, lx, y, lz)) {
                            b[idx] = (short) Block.AIR;
                            changed = true;
                        }
                    }
                }
            }
            if (!changed) return;
        }
        // cap reached (pathological geometry): dry the whole aquifer band -
        // an unsealed aquifer is worse than no aquifer
        for (int y = Math.max(1, yMin - 40); y <= yMax; y++) {
            for (int i = y * 256; i < y * 256 + W * W; i++) {
                if ((b[i] & 0xFFFF) == Block.WATER) b[i] = (short) Block.AIR;
            }
        }
    }

    /** True when all six neighbours of this water cell are solid or water. */
    private boolean aquiferCellSealed(Chunk c, short[] b, int lx, int y, int lz) {
        final int W = Chunk.SIZE;
        for (int k = 0; k < 6; k++) {
            int ax = lx + (k == 0 ? 1 : k == 1 ? -1 : 0);
            int ay = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
            int az = lz + (k == 4 ? 1 : k == 5 ? -1 : 0);
            if (ax < 0 || ax >= W || az < 0 || az >= W) {
                // out-of-chunk side: optimistic border agreement on the pure
                // global table (both chunks derive the same level)
                if (y > aquiferLevel(c.worldX + ax, c.worldZ + az)) return false;
                continue;
            }
            if (ay < 0 || ay >= Chunk.HEIGHT) continue;   // world edge: solid
            int id = b[Chunk.index(ax, ay, az)] & 0xFFFF;
            if (id == Block.WATER) continue;
            if (id == Block.AIR || id == Block.LAVA) return false;
            // solid rock: sealed on this side
        }
        return true;
    }

    /** Local aquifer table level (internal y). Quantized to an AQU_GRID cell
     *  so every pool inside it shares ONE flat water level (user rule:
     *  consistent local level); range ~44..82 - mid-depth, above the lava
     *  band, well below the ocean floor. Pure global function. */
    private int aquiferLevel(int wx, int wz) {
        int gx = Math.floorDiv(wx, AQU_GRID) * AQU_GRID + (AQU_GRID >> 1);
        int gz = Math.floorDiv(wz, AQU_GRID) * AQU_GRID + (AQU_GRID >> 1);
        double n = noise.fbm2(gx * (1.0 / 190.0) + 555.5,
                gz * (1.0 / 190.0) - 444.4, 2, 2.0, 0.5);
        int lvl = 54 + (int) Math.round(8.0 * n);
        if (lvl < AQU_MIN_Y + 4) lvl = AQU_MIN_Y + 4;
        if (lvl > Config.SEA_LEVEL - 14) lvl = Config.SEA_LEVEL - 14;
        return lvl;
    }

    /** Rare small ruins: a 5x5 stone-brick platform with pillars and a
     *  glowing center. Placement is fully deterministic per-chunk and always
     *  fits inside one chunk, so generation order cannot change the result. */
    private void buildRuins(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        int r = cellHash(c.cx, 77, c.cz, seed ^ 0x24A9, 40);
        if (r != 7) return; // ~1 in 40 chunks has a ruin
        Biome dom = biomes[(Chunk.SIZE / 2) * Chunk.SIZE + Chunk.SIZE / 2];
        if (dom != Biome.PLAINS && dom != Biome.FOREST && dom != Biome.SAVANNA
                && dom != Biome.DENSE_FOREST) return;

        int ox = 5 + cellHash(c.cx, 91, c.cz, seed ^ 0x5157, 5);
        int oz = 5 + cellHash(c.cx, 17, c.cz, seed ^ 0x9977, 5);
        int base = heights[oz * Chunk.SIZE + ox];
        if (base <= Config.SEA_LEVEL + 1 || base + 5 >= Chunk.HEIGHT) return;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int h = heights[(oz + dz) * Chunk.SIZE + ox + dx];
                if (Math.abs(h - base) > 2) return;
            }
        }

        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int y = base;
                b[Chunk.index(ox + dx, y, oz + dz)] = Block.STONE_BRICKS;
                if ((Math.abs(dx) == 2 && Math.abs(dz) == 2)
                        || (Math.abs(dx) == 2 && Math.abs(dz) == 0)
                        || (Math.abs(dx) == 0 && Math.abs(dz) == 2)) {
                    int ph = 2 + ((dx + dz + 4) % 2);
                    for (int i = 1; i <= ph; i++) {
                        b[Chunk.index(ox + dx, y + i, oz + dz)] = Block.STONE_BRICKS;
                    }
                }
            }
        }
        b[Chunk.index(ox, base + 1, oz)] = Block.GLOWSTONE;
        if (cellHash(c.cx, 5, c.cz, seed ^ 0x7E45, 100) < 50) {
            b[Chunk.index(ox + 1, base + 1, oz + 1)] = Block.CRAFT_TABLE;
        }
    }

    /** Tree chance in [0..1000) per column, driven strictly by the column's
     *  own biome - vegetation never crosses into a foreign biome. */
    private static int treeChance(Biome biome) {
        switch (biome) {
            case DENSE_FOREST: return 60;
            case JUNGLE:       return 42;
            case FOREST:       return 26;
            case TAIGA:        return 20;
            case SWAMP:        return 14;
            case SAVANNA:      return 10;
            case PLAINS:       return 4;
            case SNOWY_PLAINS: return 2;
            default:           return 0;   // oceans, beaches, rivers, deserts, peaks
        }
    }

    /**
     * Trees are planted strictly inside the chunk so generation stays
     * chunk-local; the tree TYPE comes from the column's biome. A simple
     * local-minimum hash rule keeps trunks from touching each other.
     */
    private void plantTrees(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        Random rng = new Random(seed ^ (c.cx * 341873128712L) ^ (c.cz * 132897987541L));
        for (int lz = 2; lz < Chunk.SIZE - 2; lz++) {
            for (int lx = 2; lx < Chunk.SIZE - 2; lx++) {
                int i = lz * Chunk.SIZE + lx;
                Biome biome = biomes[i];
                int chance = treeChance(biome);
                if (chance == 0) continue;
                int wx = c.worldX + lx, wz = c.worldZ + lz;
                int hash = cellHash(wx, 991, wz, seed ^ 0x7EE, 1000);
                if (hash >= chance) continue;
                // spec 8 feature margin: a jungle canopy spans +-3 blocks
                // around its trunk, so jungle trunks must sit at least 3
                // blocks inside the chunk or their leaf ring would be cut
                // at the border (leaves are clipped by placeLeaf's bounds).
                if (biome == Biome.JUNGLE
                        && (lx < 3 || lx > Chunk.SIZE - 4
                            || lz < 3 || lz > Chunk.SIZE - 4)) {
                    continue;
                }
                // local minimum in the 3x3 ring: trunks never touch
                boolean localMin = true;
                for (int dz = -1; dz <= 1 && localMin; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dz == 0) continue;
                        if (cellHash(wx + dx, 991, wz + dz, seed ^ 0x7EE, 1000) < hash) {
                            localMin = false;
                            break;
                        }
                    }
                }
                if (!localMin) continue;

                int h = heights[i];
                if (h <= Config.SEA_LEVEL + 1) continue;      // beach / underwater
                int surf = b[Chunk.index(lx, h, lz)] & 0xFFFF;
                boolean snowyGround = surf == Block.SNOW;
                boolean grassyGround = surf == Block.GRASS || surf == Block.PODZOL;
                if (!snowyGround && !grassyGround) continue;

                switch (biome) {
                    case JUNGLE -> plantJungleTree(b, lx, h, lz, rng);
                    case TAIGA, SNOWY_PLAINS -> plantTaigaTree(b, lx, h, lz, rng, snowyGround);
                    case SAVANNA -> plantSavannaTree(b, lx, h, lz, rng);
                    case FOREST, DENSE_FOREST -> {
                        // mixed forest: ~35% birch, the rest oak
                        if (rng.nextInt(100) < 35) plantBirchTree(b, lx, h, lz, rng);
                        else plantOakTree(b, lx, h, lz, rng);
                    }
                    case PLAINS, SWAMP -> {
                        // scattered birch on the plains
                        if (rng.nextInt(100) < 30) plantBirchTree(b, lx, h, lz, rng);
                        else plantOakTree(b, lx, h, lz, rng);
                    }
                    default -> { }
                }
            }
        }
    }

    /** Classic oak: straight trunk + rounded leaf blob (used by most biomes). */
    private void plantOakTree(short[] b, int lx, int h, int lz, Random rng) {
        int trunk = 4 + rng.nextInt(2); // 4..5
        if (h + trunk + 2 >= Chunk.HEIGHT) return;
        for (int i = 1; i <= trunk; i++) {
            b[Chunk.index(lx, h + i, lz)] = Block.LOG;
        }
        for (int dy = trunk - 2; dy <= trunk + 1; dy++) {
            int r = (dy >= trunk) ? 1 : 2;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dy == trunk + 1 && Math.abs(dx) + Math.abs(dz) > 1) continue;
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2 && rng.nextBoolean()) continue;
                    placeLeaf(b, lx + dx, h + dy, lz + dz, Block.LEAVES);
                }
            }
        }
    }

    /** Birch: slender trunk, small round canopy, pale leaves. */
    private void plantBirchTree(short[] b, int lx, int h, int lz, Random rng) {
        int trunk = 5 + rng.nextInt(3); // 5..7
        if (h + trunk + 2 >= Chunk.HEIGHT) return;
        for (int i = 1; i <= trunk; i++) {
            b[Chunk.index(lx, h + i, lz)] = Block.BIRCH_LOG;
        }
        for (int dy = trunk - 2; dy <= trunk + 1; dy++) {
            int r = (dy >= trunk) ? 1 : 2;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dy == trunk + 1 && Math.abs(dx) + Math.abs(dz) > 1) continue;
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2 && rng.nextBoolean()) continue;
                    placeLeaf(b, lx + dx, h + dy, lz + dz, Block.BIRCH_LEAVES);
                }
            }
        }
    }

    /** Jungle tree: tall trunk with a wide two-layer canopy. */
    private void plantJungleTree(short[] b, int lx, int h, int lz, Random rng) {
        int trunk = 6 + rng.nextInt(4); // 6..9
        if (h + trunk + 2 >= Chunk.HEIGHT) return;
        for (int i = 1; i <= trunk; i++) {
            b[Chunk.index(lx, h + i, lz)] = Block.LOG;
        }
        for (int dy = trunk - 2; dy <= trunk + 1; dy++) {
            int r = (dy >= trunk) ? 1 : 3;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx == 0 && dz == 0 && dy < trunk) continue;
                    if (Math.abs(dx) + Math.abs(dz) > r + 1) continue;
                    if (Math.abs(dx) == r && Math.abs(dz) == r && rng.nextBoolean()) continue;
                    placeLeaf(b, lx + dx, h + dy, lz + dz, Block.LEAVES);
                }
            }
        }
    }

    /** Taiga spruce: layered cone, narrower towards the top. */
    private void plantTaigaTree(short[] b, int lx, int h, int lz, Random rng, boolean snowy) {
        int trunk = 5 + rng.nextInt(3); // 5..7
        if (h + trunk + 2 >= Chunk.HEIGHT) return;
        for (int i = 1; i <= trunk; i++) {
            b[Chunk.index(lx, h + i, lz)] = Block.SPRUCE_LOG;
        }
        int layer = 0;
        for (int dy = trunk - 1; dy >= 2; dy -= 1) {
            int r = (layer % 2 == 0) ? 2 : 1;
            if (dy >= trunk - 1) r = 1;
            if (dy <= 3) r = 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                    if (dx == 0 && dz == 0) continue;   // trunk column
                    placeLeaf(b, lx + dx, h + dy, lz + dz, Block.SPRUCE_LEAVES);
                }
            }
            layer++;
        }
        placeLeaf(b, lx, h + trunk + 1, lz, Block.SPRUCE_LEAVES);   // tip
        placeLeaf(b, lx, h + trunk, lz, Block.SPRUCE_LEAVES);       // below the tip
        b[Chunk.index(lx, h + trunk, lz)] = Block.SPRUCE_LOG;
        if (snowy) {
            // dust the canopy with snow-capped leaves look: keep leaves plain
        }
    }

    /** Savanna acacia-style: short trunk with a flat wide canopy. */
    private void plantSavannaTree(short[] b, int lx, int h, int lz, Random rng) {
        int trunk = 4 + rng.nextInt(2);
        if (h + trunk + 2 >= Chunk.HEIGHT) return;
        for (int i = 1; i <= trunk; i++) {
            b[Chunk.index(lx, h + i, lz)] = Block.LOG;
        }
        for (int dy = trunk - 1; dy <= trunk; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2 && rng.nextBoolean()) continue;
                    if (dx == 0 && dz == 0 && dy < trunk) continue;
                    placeLeaf(b, lx + dx, h + dy, lz + dz, Block.LEAVES);
                }
            }
        }
        placeLeaf(b, lx, h + trunk + 1, lz, Block.LEAVES);
    }

    /** Leaves never overwrite logs or existing blocks. */
    private void placeLeaf(short[] b, int x, int y, int z, int leafBlock) {
        if (x < 0 || x >= Chunk.SIZE || z < 0 || z >= Chunk.SIZE || y >= Chunk.HEIGHT) return;
        int idx = Chunk.index(x, y, z);
        if ((b[idx] & 0xFFFF) == Block.AIR) b[idx] = (short) leafBlock;
    }

    /** Flowers and tall grass on suitable grass surfaces, per biome. */
    private void plantGroundDecor(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        for (int lz = 0; lz < Chunk.SIZE; lz++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int i = lz * Chunk.SIZE + lx;
                int h = heights[i];
                if (h + 1 >= Chunk.HEIGHT) continue;
                Biome biome = biomes[i];
                int surf = b[Chunk.index(lx, h, lz)] & 0xFFFF;
                if (b[Chunk.index(lx, h + 1, lz)] != Block.AIR) continue;

                int r = cellHash(c.worldX + lx, h, c.worldZ + lz, seed ^ 0xF10E, 1000);
                switch (biome) {
                    case PLAINS, FOREST, DENSE_FOREST -> {
                        if (surf == Block.GRASS) {
                            if (r < 110) b[Chunk.index(lx, h + 1, lz)] = Block.TALL_GRASS;
                            else if (r < 125) b[Chunk.index(lx, h + 1, lz)] = Block.FLOWER;
                            else if (r < 135) b[Chunk.index(lx, h + 1, lz)] = Block.DANDELION;
                            else if (r < 138) b[Chunk.index(lx, h + 1, lz)] = Block.PUMPKIN;  // rare
                            else if (r < 140 && biome == Biome.FOREST) b[Chunk.index(lx, h + 1, lz)] = Block.SAPLING;
                        }
                    }
                    case JUNGLE -> {
                        if (surf == Block.GRASS) {
                            if (r < 200) b[Chunk.index(lx, h + 1, lz)] = Block.TALL_GRASS;
                            else if (r < 214) b[Chunk.index(lx, h + 1, lz)] = Block.MELON;   // rare jungle melons
                        }
                    }
                    case SAVANNA -> {
                        if (surf == Block.GRASS && r < 150)
                            b[Chunk.index(lx, h + 1, lz)] = Block.TALL_GRASS;
                    }
                    case SWAMP -> {
                        if (surf == Block.GRASS) {
                            if (r < 80) b[Chunk.index(lx, h + 1, lz)] = Block.FLOWER;
                            else if (r < 88) b[Chunk.index(lx, h + 1, lz)] = Block.RED_MUSHROOM;
                            else if (r < 96) b[Chunk.index(lx, h + 1, lz)] = Block.BROWN_MUSHROOM;
                        }
                    }
                    case TAIGA -> {
                        if ((surf == Block.SNOW || surf == Block.GRASS) && r < 40)
                            b[Chunk.index(lx, h + 1, lz)] = Block.BROWN_MUSHROOM;
                    }
                    case DESERT -> {
                        // cacti: 1..3 tall, only on bare sand with air above
                        if (surf == Block.SAND && r < 7) {
                            int tall = 1 + cellHash(c.worldX + lx, h, c.worldZ + lz,
                                    seed ^ 0xCAC, 3);
                            for (int k = 1; k <= tall && h + k < Chunk.HEIGHT; k++) {
                                if (b[Chunk.index(lx, h + k, lz)] == Block.AIR) {
                                    b[Chunk.index(lx, h + k, lz)] = Block.CACTUS;
                                }
                            }
                        } else if (surf == Block.SAND && r >= 20 && r < 26) {
                            b[Chunk.index(lx, h + 1, lz)] = Block.DEAD_BUSH;
                        }
                    }
                    default -> { }   // oceans, beaches, rivers, mountains
                }
                // mycelium patches grow mushrooms like vanilla mushroom fields
                if (surf == Block.MYCELIUM && r < 130) {
                    b[Chunk.index(lx, h + 1, lz)] = (short) ((r < 60)
                            ? Block.RED_MUSHROOM : Block.BROWN_MUSHROOM);
                }
            }
        }
    }

    // =========================================================================
    // R3-C structures: ravines, mineshafts, desert temples, shipwrecks,
    // icebergs, coral reefs, castles and bee nests.
    //
    // All structures are PURE functions of (seed, world position): region
    // cells roll a deterministic description and every overlapping chunk
    // re-derives the SAME description and writes only the cells that fall
    // inside itself (the village "structure pieces" trick - cross-chunk
    // structures never depend on generation order). Per-column decorations
    // (icebergs, coral, ravine carving) are pure per-column hashes and are
    // therefore seamless across borders by construction. Nothing here
    // mutates shared state, so async worker threads can run them in
    // parallel; costs stay in the low microseconds per chunk (region rolls
    // are O(1) hashes and the footprint loops are bounded by the structure
    // size, never by the chunk volume).
    // =========================================================================

    /** Region cell sizes in chunks (vanilla-flavoured rarity). */
    private static final int RAVINE_REGION = 30;     // ~1 per 30x30 chunks
    private static final int MINESHAFT_REGION = 16;  // ~1 per 16x16 chunks
    private static final int TEMPLE_REGION = 60;     // ~1 per 60x60 chunks
    private static final int SHIPWRECK_REGION = 40;  // ~1 per 40x40 ocean cells
    private static final int ICEBERG_REGION = 30;    // field per 30x30 frozen
    private static final int CORAL_REGION = 20;      // patch per 20x20 warm
    private static final int CASTLE_REGION = 80;     // ~1 per 80x80 chunks

    // ---- Ravines ------------------------------------------------------------

    /** Deterministic ravine description (public for the QA hooks). */
    public static final class Ravine {
        public final int cx, cz;        // center block coordinates
        public final boolean alongX;    // ravine axis (true = east-west)
        public final int len;           // length in blocks
        public final int halfW;         // half width at the widest point
        public final int bottomY;       // canyon floor at the center
        Ravine(int cx, int cz, boolean alongX, int len, int halfW, int bottomY) {
            this.cx = cx; this.cz = cz; this.alongX = alongX;
            this.len = len; this.halfW = halfW; this.bottomY = bottomY;
        }
    }

    private final java.util.HashMap<Long, Ravine> ravineCache =
            new java.util.HashMap<>();

    /**
     * The ravine rolled for region cell (rx, rz), or null. Memoized like
     * the village roll (pure function, called by up to 9 chunks per cell).
     * Public so the headless QA can locate a ravine deterministically.
     */
    public Ravine ravineInRegion(int rx, int rz) {
        long key = ((long) rx << 32) | (rz & 0xFFFFFFFFL);
        synchronized (ravineCache) {
            if (ravineCache.containsKey(key)) return ravineCache.get(key);
        }
        Ravine r = rollRavine(rx, rz);
        synchronized (ravineCache) {
            ravineCache.put(key, r);
        }
        return r;
    }

    private Ravine rollRavine(int rx, int rz) {
        long hs = seed ^ (rx * 0x1DA7AA1L) ^ (rz * 0xBADA110L) ^ 0x5AF01L;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 55) return null;        // ~1 per region
        // center: >= 10 chunks (160 blocks) from the cell edge, so a
        // 128-block ravine can never leak past the region window
        int margin = 10;
        int ccx = (rx * RAVINE_REGION + margin
                + rng.nextInt(RAVINE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int ccz = (rz * RAVINE_REGION + margin
                + rng.nextInt(RAVINE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        Biome b = biomeAt(ccx, ccz);
        if (b == Biome.OCEAN || b == Biome.DEEP_OCEAN || b == Biome.RIVER) {
            return null;
        }
        int surface = heightAt(ccx, ccz);
        if (surface <= Config.SEA_LEVEL + 2) return null;
        int len = 64 + rng.nextInt(64);                 // 64..128
        int halfW = 1 + rng.nextInt(3);                 // width 3..7
        int depth = 20 + rng.nextInt(26);               // 20..45 deep
        int bottom = Math.max(6, surface - depth);
        return new Ravine(ccx, ccz, rng.nextBoolean(), len, halfW, bottom);
    }

    /**
     * Carves the ravine parts inside this chunk. Runs right after the cave
     * suite (before decoration), so trees/grass never hang over fresh air
     * and the canyon opens to the sky.
     */
    private void carveRavines(Chunk c, short[] b, int[] heights) {
        final int sea = Config.SEA_LEVEL;
        int rx = Math.floorDiv(c.cx, RAVINE_REGION);
        int rz = Math.floorDiv(c.cz, RAVINE_REGION);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Ravine r = ravineInRegion(rx + dx, rz + dz);
                if (r == null) continue;
                // chunk AABB vs the ravine's world AABB (reject fast)
                int cx0 = r.alongX ? r.cx - r.len / 2 : r.cx - r.halfW - 1;
                int cx1 = r.alongX ? r.cx + r.len / 2 : r.cx + r.halfW + 1;
                int cz0 = r.alongX ? r.cz - r.halfW - 1 : r.cz - r.len / 2;
                int cz1 = r.alongX ? r.cz + r.halfW + 1 : r.cz + r.len / 2;
                if (c.worldX + Chunk.SIZE <= cx0 || c.worldX > cx1
                        || c.worldZ + Chunk.SIZE <= cz0 || c.worldZ > cz1) {
                    continue;
                }
                for (int lz = 0; lz < Chunk.SIZE; lz++) {
                    int wz = c.worldZ + lz;
                    if (wz < cz0 || wz > cz1) continue;
                    for (int lx = 0; lx < Chunk.SIZE; lx++) {
                        int wx = c.worldX + lx;
                        if (wx < cx0 || wx > cx1) continue;
                        int top = heights[lz * Chunk.SIZE + lx];
                        if (top <= sea) continue;    // no ocean cuts
                        int along = r.alongX ? wx - r.cx : wz - r.cz;
                        int lateral = r.alongX ? wz - r.cz : wx - r.cx;
                        int t = along + r.len / 2;
                        if (t < 0 || t > r.len) continue;
                        // ramp in/out + wiggle: the canyon narrows at the ends
                        int ramp = Math.min(t, r.len - t);
                        int wig = cellHash(wx, 0x71F, wz, seed ^ 0x6A71, 100);
                        int half = Math.round(r.halfW * Math.min(1f, ramp / 14f)
                                * (0.7f + 0.6f * (wig / 100f)));
                        if (Math.abs(lateral) > half || half < 1) continue;
                        int bottom = r.bottomY + (wig % 5) - 2;
                        bottom = Math.max(4, bottom);
                        // stepped ledges: skip some outer-band cells
                        boolean outer = Math.abs(lateral) >= half;
                        if (outer && cellHash(wx, 0x71C, wz, seed ^ 0x1E06, 100) < 22) {
                            continue;
                        }
                        for (int y = bottom; y <= top; y++) {
                            int idx = Chunk.index(lx, y, lz);
                            int cur = b[idx] & 0xFFFF;
                            if (cur == Block.BEDROCK) continue;
                            b[idx] = (short) Block.AIR;
                        }
                        // floor: gravel/coarse-dirt debris, rare lava pools
                        int fIdx = Chunk.index(lx, bottom, lz);
                        if ((b[fIdx] & 0xFFFF) == Block.AIR) {
                            if (bottom < 12 && Math.abs(lateral) <= 1) {
                                b[fIdx] = (short) Block.LAVA;
                            } else {
                                b[fIdx] = (short) (cellHash(wx, bottom, wz,
                                        seed ^ 0xD3B2, 100) < 50
                                        ? Block.GRAVEL : Block.COARSE_DIRT);
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Mineshafts ----------------------------------------------------------

    /** Deterministic mineshaft description (public for the QA hooks). */
    public static final class Mineshaft {
        public final int baseY;
        /** Corridors: {x0, z0, x1, z1, y}, axis-aligned, x0<=x1, z0<=z1. */
        public final int[][] corridors;
        /** Side room: {x0, z0, x1, z1, y} (interior box). */
        public final int[] room;
        Mineshaft(int baseY, int[][] corridors, int[] room) {
            this.baseY = baseY; this.corridors = corridors; this.room = room;
        }
    }

    /**
     * The mineshaft rolled for region cell (rx, rz), or null. Public for QA.
     */
    public Mineshaft mineshaftInRegion(int rx, int rz) {
        long hs = seed ^ (rx * 0x21DE80L) ^ (rz * 0x5E1F71L) ^ 0xE5AFE1L;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 55) return null;
        int margin = 6;
        int ccx = (rx * MINESHAFT_REGION + margin
                + rng.nextInt(MINESHAFT_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int ccz = (rz * MINESHAFT_REGION + margin
                + rng.nextInt(MINESHAFT_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int yMin = Caves.v2g(8);                       // above the deepslate line
        int yMax = Caves.v2g(40);
        int baseY = yMin + rng.nextInt(Math.max(1, yMax - yMin));
        int n = 2 + rng.nextInt(3);                    // 2..4 corridors
        java.util.List<int[]> list = new java.util.ArrayList<>();
        int[] room = null;
        for (int i = 0; i < n; i++) {
            boolean alongX = rng.nextBoolean();
            int len = 24 + rng.nextInt(40);            // 24..64 (< margin*16)
            int y = baseY + rng.nextInt(7) - 3;
            int cx0, cx1, cz0, cz1;
            if (alongX) {
                cx0 = ccx - len / 2; cx1 = ccx + len / 2;
                cz0 = cz1 = ccz + rng.nextInt(9) - 4;
            } else {
                cz0 = ccz - len / 2; cz1 = ccz + len / 2;
                cx0 = cx1 = ccx + rng.nextInt(9) - 4;
            }
            // stay under the surface: sample the corridor spine
            boolean ok = true;
            for (int s = 0; s <= 4 && ok; s++) {
                int sx = cx0 + (cx1 - cx0) * s / 4;
                int sz = cz0 + (cz1 - cz0) * s / 4;
                if (heightAt(sx, sz) - 8 < y + 3) ok = false;
            }
            if (!ok) continue;
            list.add(new int[] {cx0, cz0, cx1, cz1, y});
            if (room == null) {
                int rx0 = (cx0 + cx1) / 2 - 2, rz0 = (cz0 + cz1) / 2 - 2;
                room = new int[] {rx0, rz0, rx0 + 4, rz0 + 4, y};
            }
        }
        if (list.isEmpty()) return null;
        return new Mineshaft(baseY, list.toArray(new int[0][]), room);
    }

    /** One corridor cell: interior air, plank floor, rails, support frames. */
    private void stampCorridorCell(Chunk c, short[] b, int wx, int wz, int y,
                                   boolean alongX, int along, int phase,
                                   int lat, Mineshaft m) {
        // interior air, 3 tall
        for (int yy = y; yy <= y + 2; yy++) {
            setIn(c, b, wx, yy, wz, Block.AIR);
        }
        // collapsed segments: no floor, no rails
        int seg = Math.floorDiv(along, 8);
        boolean broken = cellHash(seg, y, m.baseY, seed ^ 0xB0ACE, 100) < 20;
        if (!broken) {
            setIn(c, b, wx, y - 1, wz, Block.PLANKS);
            if (lat == 0) {
                int pow = cellHash(wx, y, wz, seed ^ 0x9A11, 100);
                setIn(c, b, wx, y, wz,
                        pow < 15 ? Block.RAIL_POWERED : Block.RAIL);
            }
        }
        // support frames every 6 cells (25% broken)
        if (Math.floorMod(along - phase, 6) == 0 && !broken
                && cellHash(wx, 0xF0A, wz, seed ^ 0xF0A, 100) >= 25) {
            if (Math.abs(lat) == 1) {
                setIn(c, b, wx, y, wz, Block.LOG);
                setIn(c, b, wx, y + 1, wz, Block.LOG);
            }
            setIn(c, b, wx, y + 2, wz, Block.PLANKS);
        }
    }

    /** Stamps the mineshaft parts inside this chunk (corridors + side room). */
    private void buildMineshafts(Chunk c, short[] b) {
        int rx = Math.floorDiv(c.cx, MINESHAFT_REGION);
        int rz = Math.floorDiv(c.cz, MINESHAFT_REGION);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Mineshaft m = mineshaftInRegion(rx + dx, rz + dz);
                if (m == null) continue;
                int c0 = c.worldX, c1 = c.worldX + Chunk.SIZE - 1;
                int w0 = c.worldZ, w1 = c.worldZ + Chunk.SIZE - 1;
                for (int[] cor : m.corridors) {
                    int y = cor[4];
                    boolean alongX = cor[1] == cor[3];
                    // frame phase so every chunk derives the same frames
                    int phase = alongX ? cor[0] : cor[1];
                    // stamp the corridor with its two shoulder cells, bounded
                    // by the chunk (cross-chunk corridors stay seamless)
                    for (int along = Math.min(cor[0], cor[2]);
                         along <= Math.max(cor[0], cor[2]); along++) {
                        for (int lat = -1; lat <= 1; lat++) {
                            int wx, wz;
                            if (alongX) {
                                wx = along;
                                wz = cor[1] + lat;
                            } else {
                                wx = cor[0] + lat;
                                wz = along;
                            }
                            if (wx < c0 || wx > c1 || wz < w0 || wz > w1) continue;
                            stampCorridorCell(c, b, wx, wz, y, alongX, wx, phase,
                                    lat, m);
                        }
                    }
                }
                // side room: carved pocket + spawner + loot chest
                if (m.room != null) {
                    int[] r = m.room;
                    for (int wx = Math.max(r[0], c0); wx <= Math.min(r[2], c1); wx++) {
                        for (int wz = Math.max(r[1], w0); wz <= Math.min(r[3], w1); wz++) {
                            for (int yy = r[4]; yy <= r[4] + 2; yy++) {
                                setIn(c, b, wx, yy, wz, Block.AIR);
                            }
                            setIn(c, b, wx, r[4] - 1, wz, Block.PLANKS);
                        }
                    }
                    int mx = (r[0] + r[2]) / 2, mz = (r[1] + r[3]) / 2;
                    if (mx >= c0 && mx <= c1 && mz >= w0 && mz <= w1) {
                        setIn(c, b, mx, r[4], mz, Block.SPAWNER);
                        setIn(c, b, r[0] + 1, r[4], r[1] + 1, Block.CHEST);
                    }
                }
            }
        }
    }

    // ---- Desert temples --------------------------------------------------------

    /**
     * The desert temple rolled for region cell (rx, rz):
     * {cx, cz, baseY} or null. Public for QA.
     */
    public int[] templeInRegion(int rx, int rz) {
        long hs = seed ^ (rx * 0x7EA1A1L) ^ (rz * 0xD10101L) ^ 0x7EA4EL;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 60) return null;
        int margin = 2;
        int cx = (rx * TEMPLE_REGION + margin
                + rng.nextInt(TEMPLE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int cz = (rz * TEMPLE_REGION + margin
                + rng.nextInt(TEMPLE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        if (biomeAt(cx, cz) != Biome.DESERT) return null;
        int baseY = Integer.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            int hx = cx + (int) (Math.cos(a) * 11);
            int hz = cz + (int) (Math.sin(a) * 11);
            if (biomeAt(hx, hz) != Biome.DESERT) return null;
            baseY = Math.min(baseY, heightAt(hx, hz));
        }
        int centerH = heightAt(cx, cz);
        if (baseY <= Config.SEA_LEVEL + 2 || centerH - baseY > 6) return null;
        if (baseY + 14 >= Chunk.HEIGHT || baseY - 6 < 4) return null;
        return new int[] {cx, cz, baseY};
    }

    /**
     * Stamps the sandstone pyramid + hidden TNT chamber of the desert
     * temple. Returns the structure's top y (for the maxSolidY hint) or -1.
     */
    private int buildDesertTemple(Chunk c, short[] b, int[] heights) {
        int rx = Math.floorDiv(c.cx, TEMPLE_REGION);
        int rz = Math.floorDiv(c.cz, TEMPLE_REGION);
        int[] t = templeInRegion(rx, rz);
        if (t == null) return -1;
        int cx = t[0], cz = t[1], baseY = t[2];
        int c0 = c.worldX, c1 = c.worldX + Chunk.SIZE - 1;
        int w0 = c.worldZ, w1 = c.worldZ + Chunk.SIZE - 1;
        if (c1 < cx - 10 || c0 > cx + 10 || w1 < cz - 10 || w0 > cz + 10) return -1;

        // stepped 21x21 pyramid (outer ring at baseY, center at baseY+10)
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int level = 10 - Math.max(Math.abs(dx), Math.abs(dz));
                int topY = baseY + level;
                int wx = cx + dx, wz = cz + dz;
                if (wx < c0 || wx > c1 || wz < w0 || wz > w1) continue;
                // clear any terrain/decoration above the pyramid surface
                for (int y = topY + 1; y <= baseY + 16; y++) {
                    setIn(c, b, wx, y, wz, Block.AIR);
                }
                for (int y = baseY; y <= topY; y++) {
                    setIn(c, b, wx, y, wz, Block.SANDSTONE);
                }
            }
        }

        // hidden treasure chamber below the pyramid floor
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int y = baseY - 4; y <= baseY - 1; y++) {
                    boolean shell = Math.abs(dx) == 3 || Math.abs(dz) == 3
                            || y == baseY - 4 || y == baseY - 1;
                    setIn(c, b, cx + dx, y, cz + dz,
                            shell ? Block.SANDSTONE : Block.AIR);
                }
            }
        }
        for (int[] p : new int[][] {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) {
            setIn(c, b, cx + p[0], baseY - 3, cz + p[1], Block.CHEST);
            setIn(c, b, cx + p[0], baseY - 4, cz + p[1], Block.TNT); // trap!
        }
        setIn(c, b, cx, baseY - 3, cz - 2, Block.SUSPICIOUS_SAND);
        setIn(c, b, cx, baseY - 3, cz + 2, Block.SUSPICIOUS_SAND);
        return baseY + 11;
    }

    // ---- Shipwrecks -------------------------------------------------------------

    /**
     * The shipwreck rolled for region cell (rx, rz):
     * {cx, cz, floorY, axisX(0/1), len, mastH} or null. Public for QA.
     */
    public int[] shipwreckInRegion(int rx, int rz) {
        long hs = seed ^ (rx * 0x51A11L) ^ (rz * 0x40ACEL) ^ 0x51A2L;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 50) return null;
        int margin = 2;
        int cx = (rx * SHIPWRECK_REGION + margin
                + rng.nextInt(SHIPWRECK_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int cz = (rz * SHIPWRECK_REGION + margin
                + rng.nextInt(SHIPWRECK_REGION - 2 * margin)) * Chunk.SIZE + 8;
        Biome b = biomeAt(cx, cz);
        if (b != Biome.OCEAN && b != Biome.DEEP_OCEAN) return null;
        int floorY = heightAt(cx, cz);
        if (floorY >= Config.SEA_LEVEL - 3 || floorY < 6) return null;
        int len = 8 + rng.nextInt(6);                  // 8..13
        int mastH = rng.nextInt(100) < 60 ? 4 + rng.nextInt(4) : 0;
        return new int[] {cx, cz, floorY, rng.nextBoolean() ? 1 : 0, len, mastH};
    }

    /** Stamps the broken wooden hull; returns the mast top or -1. */
    private int buildShipwreck(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        int rx = Math.floorDiv(c.cx, SHIPWRECK_REGION);
        int rz = Math.floorDiv(c.cz, SHIPWRECK_REGION);
        int[] s = shipwreckInRegion(rx, rz);
        if (s == null) return -1;
        int cx = s[0], cz = s[1], floorY = s[2];
        boolean alongX = s[3] == 1;
        int len = s[4], mastH = s[5];
        // per-cell decay hash seed (same for every chunk)
        long decaySalt = seed ^ (cx * 0x1111L) ^ (cz * 0x2222L);

        for (int i = 0; i < len; i++) {
            int wx = alongX ? cx - len / 2 + i : cx;
            int wz = alongX ? cz : cz - len / 2 + i;
            // taper the bow/stern
            int half = i == 0 || i == len - 1 ? 1 : 2;
            for (int lat = -half; lat <= half; lat++) {
                int tx = alongX ? wx : wx + lat;
                int tz = alongX ? wz + lat : wz;
                int dk = cellHash(tx, floorY, tz, decaySalt, 100);
                // hull walls: plank with decayed gaps
                for (int y = floorY + 1; y <= floorY + 3; y++) {
                    if (Math.abs(lat) == half && dk >= 25) {
                        setIn(c, b, tx, y, tz, Block.PLANKS);
                    }
                }
                // rib frames every 3 cells
                if (Math.abs(lat) == half && i % 3 == 0) {
                    setIn(c, b, tx, floorY + 1, tz, Block.LOG);
                }
                // deck (partly collapsed)
                if (dk >= 40) {
                    setIn(c, b, tx, floorY + 4, tz, Block.PLANKS);
                }
            }
            // keel
            setIn(c, b, wx, floorY, wz, Block.LOG);
        }
        // mast + loot chest at the midship
        int mid = len / 2;
        int mx = alongX ? cx - len / 2 + mid : cx;
        int mz = alongX ? cz : cz - len / 2 + mid;
        setIn(c, b, mx, floorY + 1, mz, Block.CHEST);
        for (int y = floorY + 5; y <= floorY + 4 + mastH; y++) {
            setIn(c, b, mx, y, mz, Block.LOG);
        }
        return mastH > 0 ? floorY + 4 + mastH : floorY + 4;
    }

    // ---- Icebergs ---------------------------------------------------------------

    /**
     * True when region cell (rx, rz) rolls an iceberg field (frozen ocean).
     * Public for QA.
     */
    public boolean icebergField(int rx, int rz) {
        long hs = seed ^ (rx * 0x1CEB3C0L) ^ (rz * 0x1CEB3C1L) ^ 0x1CEL;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 45) return false;
        int cx = (rx * ICEBERG_REGION + 15) * Chunk.SIZE;
        int cz = (rz * ICEBERG_REGION + 15) * Chunk.SIZE;
        Biome b = biomeAt(cx, cz);
        if (b != Biome.OCEAN && b != Biome.DEEP_OCEAN) return false;
        return temperature(cx, cz) < 0.15;
    }

    /** Stamps the iceberg field columns inside this chunk. */
    private int buildIcebergs(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        int rx = Math.floorDiv(c.cx, ICEBERG_REGION);
        int rz = Math.floorDiv(c.cz, ICEBERG_REGION);
        if (!icebergField(rx, rz)) return -1;
        final int sea = Config.SEA_LEVEL;
        int top = -1;
        for (int lz = 0; lz < Chunk.SIZE; lz++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int i = lz * Chunk.SIZE + lx;
                Biome biome = biomes[i];
                if (biome != Biome.OCEAN && biome != Biome.DEEP_OCEAN) continue;
                int floor = heights[i];
                if (floor >= sea - 2 || floor < 6) continue;
                int wx = c.worldX + lx, wz = c.worldZ + lz;
                // cluster mask: bergs grow in 4x4-cell clumps
                if (cellHash(wx >> 2, 0x1CE, wz >> 2, seed ^ 0x1CE0, 100) >= 45) {
                    continue;
                }
                if (cellHash(wx, 0x1CE, wz, seed ^ 0x1CE1, 1000) >= 260) continue;
                int peak = 2 + cellHash(wx, 0x1CE, wz, seed ^ 0x1CE2, 6);
                int sub = 2 + cellHash(wx, 0x1CE, wz, seed ^ 0x1CE3, 5);
                int fromY = Math.max(3, floor - sub);
                int toY = Math.min(Chunk.HEIGHT - 2, sea + peak);
                for (int y = fromY; y <= toY; y++) {
                    b[Chunk.index(lx, y, lz)] = (short) Block.PACKED_ICE;
                }
                // blue-ice core on tall bergs + snow caps
                if (peak >= 5) {
                    for (int y = sea + peak - 2; y <= sea + peak; y++) {
                        b[Chunk.index(lx, y, lz)] = (short) Block.BLUE_ICE;
                    }
                }
                if (cellHash(wx, 0x1CE, wz, seed ^ 0x1CE4, 100) < 34
                        && sea + peak + 1 < Chunk.HEIGHT) {
                    b[Chunk.index(lx, sea + peak + 1, lz)] = (short) Block.SNOW;
                }
                top = Math.max(top, toY + 1);
            }
        }
        return top;
    }

    // ---- Coral reefs --------------------------------------------------------------

    /**
     * True when region cell (rx, rz) rolls a coral reef (warm shallow
     * ocean). Public for QA.
     */
    public boolean coralReef(int rx, int rz) {
        long hs = seed ^ (rx * 0x002A11L) ^ (rz * 0x003A11L) ^ 0xC0CA1L;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 45) return false;
        int cx = (rx * CORAL_REGION + 10) * Chunk.SIZE;
        int cz = (rz * CORAL_REGION + 10) * Chunk.SIZE;
        if (biomeAt(cx, cz) != Biome.OCEAN) return false;
        return temperature(cx, cz) > 0.7;
    }

    /** Stamps the reef mounds inside this chunk; returns the reef top or -1. */
    private int buildCoralReef(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        int rx = Math.floorDiv(c.cx, CORAL_REGION);
        int rz = Math.floorDiv(c.cz, CORAL_REGION);
        if (!coralReef(rx, rz)) return -1;
        final int sea = Config.SEA_LEVEL;
        int top = -1;
        for (int lz = 0; lz < Chunk.SIZE; lz++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int i = lz * Chunk.SIZE + lx;
                if (biomes[i] != Biome.OCEAN) continue;
                int floor = heights[i];
                if (floor < sea - 6 || floor > sea - 2) continue;
                int wx = c.worldX + lx, wz = c.worldZ + lz;
                // reef grows in 4x4 clumps with per-column mounds
                if (cellHash(wx >> 2, 0xC0, wz >> 2, seed ^ 0xC0C0, 100) >= 55) {
                    continue;
                }
                if (cellHash(wx, 0xC0, wz, seed ^ 0xC0C1, 1000) >= 280) continue;
                int h = 1 + cellHash(wx, 0xC0, wz, seed ^ 0xC0C2, 3);
                int toY = Math.min(sea - 1, floor + h);
                for (int y = floor + 1; y <= toY; y++) {
                    int dead = cellHash(wx, y, wz, seed ^ 0xC0C3, 100);
                    b[Chunk.index(lx, y, lz)] = (short)
                            (dead < 30 ? Block.DEAD_CORAL : Block.CORAL);
                }
                top = Math.max(top, toY);
            }
        }
        return top;
    }

    // ---- Castles ---------------------------------------------------------------

    /**
     * The castle rolled for region cell (rx, rz): {cx, cz, baseY} or null.
     * Public for QA.
     */
    public int[] castleInRegion(int rx, int rz) {
        long hs = seed ^ (rx * 0xC0511EL) ^ (rz * 0xC0519EL) ^ 0xCA511L;
        Random rng = new Random(hs);
        if (rng.nextInt(100) >= 65) return null;
        int margin = 3;
        int cx = (rx * CASTLE_REGION + margin
                + rng.nextInt(CASTLE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        int cz = (rz * CASTLE_REGION + margin
                + rng.nextInt(CASTLE_REGION - 2 * margin)) * Chunk.SIZE + 8;
        Biome b = biomeAt(cx, cz);
        if (b == Biome.DESERT || b == Biome.OCEAN || b == Biome.DEEP_OCEAN
                || b == Biome.RIVER || b == Biome.BEACH || b == Biome.SWAMP
                || b == Biome.SNOWY_PLAINS || b == Biome.JUNGLE) {
            return null;
        }
        int baseY = heightAt(cx, cz);
        if (baseY <= Config.SEA_LEVEL + 8 || baseY > Config.SEA_LEVEL + 36) {
            return null;
        }
        for (int i = 0; i < 8; i++) {                  // flat building ground
            double a = i * Math.PI / 4.0;
            int sx = cx + (int) (Math.cos(a) * 13);
            int sz = cz + (int) (Math.sin(a) * 13);
            if (Math.abs(heightAt(sx, sz) - baseY) > 6) return null;
        }
        if (baseY + 15 >= Chunk.HEIGHT || baseY - 6 < 4) return null;
        return new int[] {cx, cz, baseY};
    }

    /** Stone-brick wall cell with mossy/cracked decay (vanilla palette). */
    private int castleBrick(int wx, int y, int wz, long salt) {
        int r = cellHash(wx, y, wz, salt, 100);
        if (r < 12) return Block.MOSSY_BRICKS;
        if (r < 20) return Block.CRACKED_STONE_BRICKS;
        return Block.STONE_BRICKS;
    }

    /**
     * Stamps the castle: 21x21 curtain wall with crenellations, four corner
     * towers, a south gatehouse, a 9x9 central keep (3 plank floors, ladder,
     * torches, loot chest) and a sealed spawner dungeon below. Returns the
     * top y or -1.
     */
    private int buildCastle(Chunk c, short[] b, int[] heights) {
        int rx = Math.floorDiv(c.cx, CASTLE_REGION);
        int rz = Math.floorDiv(c.cz, CASTLE_REGION);
        int[] t = castleInRegion(rx, rz);
        if (t == null) return -1;
        int cx = t[0], cz = t[1], baseY = t[2];
        int c0 = c.worldX, c1 = c.worldX + Chunk.SIZE - 1;
        int w0 = c.worldZ, w1 = c.worldZ + Chunk.SIZE - 1;
        if (c1 < cx - 10 || c0 > cx + 10 || w1 < cz - 10 || w0 > cz + 10) return -1;
        long salt = seed ^ (cx * 0x3333L) ^ (cz * 0x4444L);

        // pass A: clear the courtyard (air over the footprint)
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                for (int y = baseY + 1; y <= baseY + 15; y++) {
                    setIn(c, b, cx + dx, y, cz + dz, Block.AIR);
                }
            }
        }
        // pass B: curtain wall + crenellations
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                boolean wall = Math.abs(dx) == 10 || Math.abs(dz) == 10;
                if (!wall) continue;
                int wx = cx + dx, wz = cz + dz;
                for (int y = baseY + 1; y <= baseY + 6; y++) {
                    setIn(c, b, wx, y, wz, castleBrick(wx, y, wz, salt));
                }
                if ((dx + dz) % 2 == 0) {              // merlons
                    setIn(c, b, wx, baseY + 7, wz, Block.STONE_BRICKS);
                }
            }
        }
        // pass C: corner towers (5x5, hollow, 12 tall, deck + crenellation)
        for (int[] tc : new int[][] {{-10, -10}, {10, -10}, {-10, 10}, {10, 10}}) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int wx = cx + tc[0] + dx, wz = cz + tc[1] + dz;
                    boolean perim = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                    for (int y = baseY + 1; y <= baseY + 12; y++) {
                        setIn(c, b, wx, y, wz, perim
                                ? castleBrick(wx, y, wz, salt) : Block.AIR);
                    }
                    setIn(c, b, wx, baseY + 12, wz, Block.PLANKS);   // deck
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2) {
                        setIn(c, b, wx, baseY + 13, wz, Block.STONE_BRICKS);
                    }
                    if (dx == 0 && dz == 0) {
                        setIn(c, b, wx, baseY + 13, wz, Block.TORCH);
                    }
                }
            }
        }
        // pass D: gatehouse - south wall gap + flanking stone posts
        for (int dx = -1; dx <= 1; dx++) {
            for (int y = baseY + 1; y <= baseY + 3; y++) {
                setIn(c, b, cx + dx, y, cz + 10, Block.AIR);       // gate gap
            }
        }
        for (int dx : new int[] {-3, 3}) {
            for (int y = baseY + 1; y <= baseY + 8; y++) {
                setIn(c, b, cx + dx, y, cz + 10, Block.STONE_BRICKS);
            }
            setIn(c, b, cx + dx, baseY + 9, cz + 10, Block.TORCH);
        }
        // pass E: central keep (9x9 walls, 3 floors, ladder, loot)
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int wx = cx + dx, wz = cz + dz;
                boolean perim = Math.abs(dx) == 4 || Math.abs(dz) == 4;
                for (int y = baseY + 1; y <= baseY + 8; y++) {
                    setIn(c, b, wx, y, wz, perim
                            ? castleBrick(wx, y, wz, salt) : Block.AIR);
                }
                setIn(c, b, wx, baseY, wz, Block.PLANKS);          // ground
                if (!perim) {
                    setIn(c, b, wx, baseY + 3, wz, Block.PLANKS);  // floor 2
                    setIn(c, b, wx, baseY + 6, wz, Block.PLANKS);  // floor 3
                }
                setIn(c, b, wx, baseY + 9, wz, Block.PLANKS);      // roof
            }
        }
        for (int y = baseY + 1; y <= baseY + 7; y++) {              // ladder
            setIn(c, b, cx, y, cz - 3, Block.LADDER);
        }
        setIn(c, b, cx - 2, baseY + 1, cz - 2, Block.TORCH);
        setIn(c, b, cx + 2, baseY + 1, cz + 2, Block.TORCH);
        setIn(c, b, cx, baseY + 1, cz, Block.CHEST);
        setIn(c, b, cx, baseY + 7, cz, Block.CHEST);
        // pass F: sealed spawner dungeon below the keep
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = baseY - 5; y <= baseY - 1; y++) {
                    boolean shell = Math.abs(dx) == 2 || Math.abs(dz) == 2
                            || y == baseY - 5 || y == baseY - 1;
                    setIn(c, b, cx + dx, y, cz + dz,
                            shell ? Block.STONE_BRICKS : Block.AIR);
                }
            }
        }
        setIn(c, b, cx, baseY - 4, cz, Block.SPAWNER);
        setIn(c, b, cx + 1, baseY - 4, cz + 1, Block.CHEST);
        setIn(c, b, cx - 1, baseY - 4, cz - 1, Block.TORCH);
        return baseY + 13;
    }

    // ---- Bee nests -------------------------------------------------------------

    /**
     * Hangs 0-2 bee nests on forest tree trunks (vanilla: nests spawn on the
     * canopy). Runs after the trees, so trunks exist when this scans.
     */
    private void buildBeeNests(Chunk c, short[] b, int[] heights, Biome[] biomes) {
        Biome dom = biomes[(Chunk.SIZE / 2) * Chunk.SIZE + Chunk.SIZE / 2];
        if (dom != Biome.FOREST && dom != Biome.DENSE_FOREST
                && dom != Biome.JUNGLE) return;
        long hs = seed ^ (c.cx * 0xBEE01L) ^ (c.cz * 0xBEE02L) ^ 0xBEEL;
        Random rng = new Random(hs);
        int nests;
        int roll = rng.nextInt(100);
        if (roll < 40) nests = 0;
        else if (roll < 80) nests = 1;
        else nests = 2;

        for (int lz = 2; lz < Chunk.SIZE - 2 && nests > 0; lz++) {
            for (int lx = 2; lx < Chunk.SIZE - 2 && nests > 0; lx++) {
                int h = heights[lz * Chunk.SIZE + lx];
                if (h + 10 >= Chunk.HEIGHT) continue;
                int trunk = b[Chunk.index(lx, h + 1, lz)] & 0xFFFF;
                if (trunk != Block.LOG && trunk != Block.BIRCH_LOG) continue;
                // walk to the trunk top
                int topY = h + 1;
                while (topY + 1 < Chunk.HEIGHT) {
                    int cur = b[Chunk.index(lx, topY + 1, lz)] & 0xFFFF;
                    if (cur != Block.LOG && cur != Block.BIRCH_LOG) break;
                    topY++;
                }
                // attach beside the top of the trunk, under the canopy
                int dir = cellHash(c.worldX + lx, topY, c.worldZ + lz,
                        seed ^ 0xBE5, 4);
                int nx = lx + (dir == 0 ? 1 : dir == 1 ? -1 : 0);
                int nz = lz + (dir == 2 ? 1 : dir == 3 ? -1 : 0);
                if (nx < 0 || nx >= Chunk.SIZE || nz < 0 || nz >= Chunk.SIZE) {
                    continue;
                }
                int cell = b[Chunk.index(nx, topY, nz)] & 0xFFFF;
                if (cell != Block.AIR && cell != Block.LEAVES
                        && cell != Block.BIRCH_LEAVES
                        && cell != Block.SPRUCE_LEAVES) {
                    continue;
                }
                b[Chunk.index(nx, topY, nz)] = (short) Block.BEE_NEST;
                nests--;
            }
        }
    }
}
