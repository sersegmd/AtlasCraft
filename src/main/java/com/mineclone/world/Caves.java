package com.mineclone.world;

import com.mineclone.Config;
import com.mineclone.util.Noise;

/**
 * Vanilla-1.21-style cave system - the E3 FIX of the "big cave bug".
 *
 * The previous revision had five defects, all fixed here:
 *
 *   1. DEAD ENTRANCE FIELD: the trilinear {@code Field ent} was built and
 *      then never sampled (the carve loop called the raw sampler per block).
 *      The entrance field is now the actual funnel shape, sampled through the
 *      lattice like every other cave field.
 *   2. ENTRANCE THRESHOLD 2.8: on a std-normalized field that is ~never
 *      reached, so the world had no real surface openings. Entrances are now
 *      a per-column MASK (surface strength + terrain boost) that carves a
 *      natural meandering funnel from the surface down to the tunnel band,
 *      tuned to ~0.5-1 entrance per 2-3 chunks (wider in mountains/badlands).
 *   3. CHEESE SURFACE BREACHING: cheese carved up to y=94 with a taper all
 *      the way to y=131, leaving caverns a single block under hillsides.
 *      Cheese is now a DEEP cavern type only (y &lt;= 44) and the bottom
 *      squeeze is restored (0.35) so caverns close before the bedrock floor.
 *   4. LAVA DEPTH RULES: lava now fills every carved cell at y &lt;= 11 with a
 *      flat lake surface and never appears above y = 12 (was y &lt;= 8, which
 *      left cheese floors above the lava level dry).
 *   5. NOODLE FIELD CLAMPING: noodles had no upper y guard, so above the
 *      lattice top the trilinear field clamps to a constant and could carve
 *      vertical sheets up to the surface seal. Noodles now stop at Y_CAVE_MAX
 *      like worms.
 *
 * E6 REWORK ("the cave is a deep hole, there is no cave system and
 * branching") - three defects of the E3 revision, all fixed:
 *
 *   A. THE ENTRANCE FUNNEL WAS A VERTICAL SHAFT BY CONSTRUCTION: the radius
 *      grew with depth faster than the core meander, so the mask column was
 *      always carved - a wobbling conical pit. The funnel is now a WINDING
 *      DESCENT: the tube centre drifts sideways with depth (global worm
 *      noise) while the radius stays small, ending in a bulb chamber that
 *      reaches into the tunnel/cheese bands.
 *   B. FUNNELS DEAD-ENDED: FUNNEL_BOTTOM_Y sat ABOVE the deep cheese band
 *      and the tunnel band is region-gated, so most funnels touched nothing.
 *      The funnel now bottoms at y=34 (inside the cheese band) and a second
 *      deep tunnel family (~y 30) gives the deep band its own network.
 *   C. REGION GATES SWITCHED CAVES OFF in ~40-45% of the world (both tunnel
 *      and worm rarity gates failed). The thresholds now cover ~80% of the
 *      world while keeping sparse cave-free regions for variety.
 *
 * CAVE COMPONENTS (all y bands are game-space; vanilla values mapped through
 * {@link #v2g} where noted):
 *
 *   - CHEESE caverns: 3D multi-octave noise (vanilla cave_cheese amplitudes,
 *     xz scale 1, y scale 0.667). Carve where the std-normalized field is
 *     below the threshold inside the deep band (y 5..44), squeezed shut
 *     towards BOTH the surface taper (40..44) and the bottom floor (below 30).
 *   - SPAGHETTI 2D tunnels: per-column winding ribbon around the anchor band,
 *     rarity-gated so the networks are regional.
 *   - SPAGHETTI 3D worms: two independent 3D noises carve winding tubes
 *     3-5 blocks wide, denser with depth; they connect entrances, tunnels
 *     and caverns.
 *   - ENTRANCES: per-column mask on dry land (continentalness beyond the
 *     beach band, water-free 5x5 neighbourhood). The funnel = entrance field
 *     blob + a noise-meandering core that is guaranteed continuous from the
 *     surface opening to the tunnel band - organic potholes, not drilled
 *     1x1 shafts.
 *   - NOODLE caves: selector-gated extremely thin worms (1-3 blocks).
 *   - LAVA: carved air at y &lt;= 11 becomes lava sources - flat lakes with a
 *     solid stone/bedrock floor, never above y = 12.
 *   - OCEAN SAFETY: nothing is carved within 6 blocks under ANY surface
 *     (carveTop = h - 6), water/bedrock cells are never touched and entrance
 *     funnels only open on land columns away from any water column, so
 *     oceans and rivers can never drain into the caves.
 *
 * PERFORMANCE: every 3D field is sampled once per 4x4x4 cell on a global
 * lattice and trilinearly interpolated per block - the same density-cell
 * trick vanilla uses. 2D fields run once per column. The cheese lattice now
 * only spans its (much smaller) y band. A whole chunk still caves in a few
 * milliseconds on a worker thread.
 */
public final class Caves {

    // ------------------------------------------------------------------------
    // Vanilla -> game y mapping (THE single conversion point for this project)
    // ------------------------------------------------------------------------
    //
    // Vanilla 1.21 data is authored for y -64..320 with sea level 63. The
    // game world is 0..Chunk.HEIGHT-1 tall with Config.SEA_LEVEL at the water
    // surface, so its underground (bedrock 0 .. sea 96 = 96 blocks) is
    // proportionally compressed against vanilla's underground (bottom -64 ..
    // sea 63 = ~128 blocks). One linear map anchors sea level exactly and
    // keeps every vanilla band at the same relative depth:
    //
    //     v2g(v) = SEA_LEVEL + round((v - VANILLA_SEA_LEVEL) * SEA_LEVEL/128)
    //
    //   v2g(-64) =  1  (bedrock floor)     v2g(63)  = 96  (sea level, exact)
    //   v2g(-54) =  8  (vanilla carver lava)
    //   v2g(0)   = 49  (deepslate full)    v2g(8)   = 55  (deepslate blend)
    //   v2g(232) = 223 (iron peak)         v2g(320) = 289 (build limit)
    public static final int VANILLA_SEA_LEVEL = 63;
    public static final int VANILLA_BOTTOM = -64;
    public static final double UNDERGROUND_SCALE = (double) Config.SEA_LEVEL / 128.0;

    /** Maps a vanilla 1.21 y value into game y space, clamped to the world. */
    public static int v2g(double v) {
        int g = Config.SEA_LEVEL
                + (int) Math.round((v - VANILLA_SEA_LEVEL) * UNDERGROUND_SCALE);
        if (g < 0) g = 0;
        if (g > Chunk.HEIGHT - 1) g = Chunk.HEIGHT - 1;
        return g;
    }

    // ---- mapped bands -------------------------------------------------------
    /** Lava lake surface: carved cells at y &lt;= 11 fill with lava (E3 rule:
     *  flat lakes, never above y = 12). */
    public static final int Y_LAVA            = 11;
    public static final int Y_DEEPSLATE_FULL  = v2g(0);    // deepslate below this
    public static final int Y_DEEPSLATE_TOP   = v2g(8);    // blend band top edge
    public static final int Y_CAVE_MAX        = v2g(64);   // tunnels/worms/noodles cap
    // cheese = DEEP caverns only (E3 fix: no surface breaching)
    public static final int Y_CHEESE_SOLID    = 4;         // squeeze floor
    public static final int Y_CHEESE_BOTTOM   = 30;        // bottom squeeze begins
    public static final int Y_CHEESE_TOP      = 40;        // deep cavern band top
    public static final int Y_CHEESE_SHUT     = 44;        // fully shut above
    public static final int Y_NOODLE_MIN      = Y_CHEESE_SOLID;
    public static final int Y_ROOM_MIN        = v2g(-40);  // monster room band
    public static final int Y_ROOM_MAX        = v2g(0);
    public static final int Y_ROOM_DEEP_MIN   = Y_LAVA + 1;
    public static final int Y_ROOM_DEEP_MAX   = v2g(-44);

    // ---- tuning (vanilla-derived, probe-calibrated) --------------------------
    private static final double CHEESE_TH = -1.3;
    private static final double CHEESE_TOP_TAPER = 0.9;
    private static final double CHEESE_BOTTOM_SQUEEZE = 0.35;   // E3: restored
    private static final double TUNNEL_ELEV_FREQ = 1.0 / 256.0; // firstOctave -8
    private static final double TUNNEL_ANCHOR = 50.0;
    /** E6: second (deep) tunnel family anchored ~y 30 so the cheese band and
     *  the funnel bulbs have a horizontal network to drain into. */
    private static final double TUNNEL_ANCHOR_DEEP = 30.0;
    private static final double TUNNEL_SLOPE = 1.1;
    private static final double TUNNEL_TH_BASE = 1.25;          // E3: wider tunnels
    private static final double TUNNEL_TH_VAR = 0.35;
    private static final double TUNNEL_ROUGH = 0.30;
    private static final double TUNNEL_RARITY_FREQ = 1.0 / 1024.0;
    /** E6: was 0.12, which switched tunnels OFF across ~70% of the world.
     *  -0.30 keeps sparse cave-free regions while networks now span ~80%. */
    private static final double TUNNEL_RARITY_TH = -0.30;
    private static final double WORM_FREQ = 1.0 / 96.0;
    private static final double WORM_TH_BASE = 0.105;           // E3: 3-5 block tubes
    private static final double WORM_TH_VAR = 0.0115;
    private static final double WORM_DEPTH_BONUS = 0.035;       // E3: denser with depth
    /** E6: was 0.15 (worms off in ~half the world). Same rationale as the
     *  tunnel gate above. */
    private static final double WORM_RARITY_TH = -0.30;
    private static final double NOODLE_TH = 0.028;
    private static final double NOODLE_SEL_FREQ = 1.0 / 256.0;
    private static final double ENT_F0 = 1.0 / 128.0;           // firstOctave -7
    /** Entrance mask threshold on the std-normalized field (+ terrain boost).
     *  Empirically tuned with scripts/cavetest/EntTune.java: 2.6 yields
     *  ~2.5 mask columns per chunk on land = about one natural mouth per
     *  2-3 chunks (wider in mountains/badlands via the boost term). */
    static double ENT_TH = 2.6;
    /** E6: entrance funnels always reach down to this y - INSIDE the deep
     *  cheese band (y &lt;= 44) and below every tunnel band - so a funnel can
     *  never dead-end in solid rock again (was 52, above the cheese top). */
    static final int FUNNEL_BOTTOM_Y = 34;
    static final int FUNNEL_MIN_LENGTH = 24;

    private final Noise noise;

    public Caves(long seed) {
        // independent permutation table so cave fields never correlate with
        // the terrain noise that shares the world seed
        this.noise = new Noise(seed ^ 0x0CA5E5EEDL);
    }

    // ------------------------------------------------------------------------
    // Field samplers (vanilla density-function noises)
    // ------------------------------------------------------------------------

    /** Vanilla cave_cheese: firstOctave -8, amplitudes [0.5,1,2,1,2,1,0,2,0],
     *  xz scale 1, y scale 0.667; std-normalized (RMS ~1) so the vanilla-style
     *  threshold -1.3 opens the big deep caverns. */
    private double cheeseAt(double x, double y, double z) {
        double s = 0.0;
        s += 0.5 * noise.perlin3(x * (1 / 256.0), y * (1 / 256.0) * 0.667, z * (1 / 256.0));
        s += 1.0 * noise.perlin3(x * (1 / 128.0), y * (1 / 128.0) * 0.667, z * (1 / 128.0));
        s += 2.0 * noise.perlin3(x * (1 / 64.0),  y * (1 / 64.0)  * 0.667, z * (1 / 64.0));
        s += 1.0 * noise.perlin3(x * (1 / 32.0),  y * (1 / 32.0)  * 0.667, z * (1 / 32.0));
        s += 2.0 * noise.perlin3(x * (1 / 16.0),  y * (1 / 16.0)  * 0.667, z * (1 / 16.0));
        s += 1.0 * noise.perlin3(x * (1 / 8.0),   y * (1 / 8.0)   * 0.667, z * (1 / 8.0));
        s += 2.0 * noise.perlin3(x * (1 / 2.0),   y * (1 / 2.0)   * 0.667, z * (1 / 2.0));
        return s / 0.95;
    }

    /** Vanilla cave_entrance: firstOctave -7, amplitudes [0.4,0.5,1.0],
     *  xz scale 0.75, y scale 0.5 (vertically stretched - mouths are funnels);
     *  std-normalized (RMS ~0.85). Sampled through the lattice in the carve
     *  loop AND once per column as the surface mask. */
    private double entranceAt(double x, double y, double z) {
        double s = 0.4 * noise.perlin3(x * ENT_F0 * 0.75, y * ENT_F0 * 0.5, z * ENT_F0 * 0.75)
                 + 0.5 * noise.perlin3(x * ENT_F0 * 1.5,  y * ENT_F0 * 1.0, z * ENT_F0 * 1.5)
                 + 1.0 * noise.perlin3(x * ENT_F0 * 3.0,  y * ENT_F0 * 2.0, z * ENT_F0 * 3.0);
        return s / 0.292;
    }

    private double wormAAt(double x, double y, double z) {
        return noise.perlin3(x * WORM_FREQ + 300.5, y * WORM_FREQ - 177.2, z * WORM_FREQ + 713.4);
    }

    private double wormBAt(double x, double y, double z) {
        return noise.perlin3(x * WORM_FREQ - 411.8, y * WORM_FREQ + 91.3, z * WORM_FREQ - 69.9);
    }

    private double wormThAt(double x, double y, double z) {
        return noise.perlin3(x * WORM_FREQ + 555.1, y * WORM_FREQ + 222.7, z * WORM_FREQ - 888.3);
    }

    private double noodAAt(double x, double y, double z) {
        return noise.perlin3(x * WORM_FREQ - 1200.7, y * WORM_FREQ + 456.3, z * WORM_FREQ + 78.9);
    }

    private double noodBAt(double x, double y, double z) {
        return noise.perlin3(x * WORM_FREQ + 1501.3, y * WORM_FREQ - 602.9, z * WORM_FREQ - 34.1);
    }

    // ------------------------------------------------------------------------
    // Trilinear cell field (vanilla-style 4x4x4 density interpolation)
    // ------------------------------------------------------------------------

    private interface Sampler {
        double sample(double x, double y, double z);
    }

    /** One 3D noise field pre-sampled on the global 4-block lattice. */
    private static final class Field {
        static final int STEP = 4;
        final float[] d;
        final int gx, gy, gz;      // world coordinate of lattice origin
        final int nx, ny, nz;      // lattice samples per axis

        Field(float[] d, int gx, int gy, int gz, int nx, int ny, int nz) {
            this.d = d; this.gx = gx; this.gy = gy; this.gz = gz;
            this.nx = nx; this.ny = ny; this.nz = nz;
        }

        double at(int wx, int wy, int wz) {
            double fx = (wx - gx) * 0.25;
            int ix = (int) fx;
            if (ix < 0) ix = 0; else if (ix > nx - 2) ix = nx - 2;
            double tx = fx - ix;
            if (tx < 0) tx = 0; else if (tx > 1) tx = 1;

            double fy = (wy - gy) * 0.25;
            int iy = (int) fy;
            if (iy < 0) iy = 0; else if (iy > ny - 2) iy = ny - 2;
            double ty = fy - iy;
            if (ty < 0) ty = 0; else if (ty > 1) ty = 1;

            double fz = (wz - gz) * 0.25;
            int iz = (int) fz;
            if (iz < 0) iz = 0; else if (iz > nz - 2) iz = nz - 2;
            double tz = fz - iz;
            if (tz < 0) tz = 0; else if (tz > 1) tz = 1;

            int b000 = (iy * nz + iz) * nx + ix;
            int sx = 1, sy = nz * nx, sz = nx;
            double c00 = d[b000]         + (d[b000 + sx]         - d[b000])         * tx;
            double c10 = d[b000 + sy]    + (d[b000 + sy + sx]    - d[b000 + sy])    * tx;
            double c01 = d[b000 + sz]    + (d[b000 + sz + sx]    - d[b000 + sz])    * tx;
            double c11 = d[b000 + sy + sz] + (d[b000 + sy + sz + sx] - d[b000 + sy + sz]) * tx;
            double c0 = c00 + (c10 - c00) * ty;
            double c1 = c01 + (c11 - c01) * ty;
            return c0 + (c1 - c0) * tz;
        }
    }

    private static Field build(Sampler s, int minX, int maxX, int minY, int maxY,
                               int minZ, int maxZ) {
        int gx = Math.floorDiv(minX, Field.STEP);
        int gy = Math.floorDiv(minY, Field.STEP);
        int gz = Math.floorDiv(minZ, Field.STEP);
        int nx = Math.max(2, Math.floorDiv(maxX + Field.STEP - 1, Field.STEP) - gx + 1);
        int ny = Math.max(2, Math.floorDiv(maxY + Field.STEP - 1, Field.STEP) - gy + 1);
        int nz = Math.max(2, Math.floorDiv(maxZ + Field.STEP - 1, Field.STEP) - gz + 1);
        float[] d = new float[nx * ny * nz];
        int k = 0;
        for (int iy = 0; iy < ny; iy++) {
            double wy = (gy + iy) * (double) Field.STEP;
            for (int iz = 0; iz < nz; iz++) {
                double wz = (gz + iz) * (double) Field.STEP;
                for (int ix = 0; ix < nx; ix++) {
                    double wx = (gx + ix) * (double) Field.STEP;
                    d[k++] = (float) s.sample(wx, wy, wz);
                }
            }
        }
        return new Field(d, gx * Field.STEP, gy * Field.STEP, gz * Field.STEP, nx, ny, nz);
    }

    // ------------------------------------------------------------------------
    // Carving
    // ------------------------------------------------------------------------

    /**
     * Carves the vanilla cave suite into a filled chunk (runs after the
     * terrain body exists, before decoration/ores). Writes AIR, and LAVA
     * below the lava-lake level. Never touches bedrock, water or the
     * 6-block seal under any surface.
     *
     * @param heights  final chunk heights (from WorldGen, blur included)
     * @param funnels  every entrance-mask column within reach of this chunk
     *                 (chunk + margin, from WorldGen.entranceMaskAt), each
     *                 {wx, wz, h, boost*1000} - the winding tube segments
     *                 must be carveable from BOTH sides of a chunk border
     */
    public void carve(Chunk c, short[] b, int[] heights, int[][] funnels) {
        final int cols = Chunk.SIZE * Chunk.SIZE;

        int hMin = Integer.MAX_VALUE, hMax = 0;
        for (int i = 0; i < cols; i++) {
            int h = heights[i];
            if (h < hMin) hMin = h;
            if (h > hMax) hMax = h;
        }

        final int x0 = c.worldX, x1 = x0 + Chunk.SIZE - 1;
        final int z0 = c.worldZ, z1 = z0 + Chunk.SIZE - 1;
        final int yLo = 4;
        final int yWorms = Math.min(hMax, Y_CAVE_MAX);

        // PERF (P1 worldgen speed pass): the per-column 2D rarity gates are
        // sampled in one pre-pass; the 3D worm/noodle fields are only built
        // when at least one column actually has that carver enabled (the
        // gates are regional, so whole chunks regularly skip 3 of the 6
        // field builds). Output is unchanged: fields that are never sampled
        // were pure waste.
        boolean[] tunnelsOnA = new boolean[cols];
        boolean[] wormsOnA = new boolean[cols];
        boolean[] noodleOnA = new boolean[cols];
        double[] tElevA = new double[cols];
        double[] tElev2A = new double[cols];
        double[] tThA = new double[cols];
        double[] tRoA = new double[cols];
        boolean anyWorms = false, anyNoodle = false;
        for (int lz = 0; lz < Chunk.SIZE; lz++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int ci = lz * Chunk.SIZE + lx;
                final int wx = x0 + lx;
                final int wz = z0 + lz;
                tElevA[ci] = noise.fbm2(wx * TUNNEL_ELEV_FREQ + 211.7,
                        wz * TUNNEL_ELEV_FREQ - 781.3, 3, 2.0, 0.5);
                tElev2A[ci] = noise.fbm2(wx * TUNNEL_ELEV_FREQ - 517.3,
                        wz * TUNNEL_ELEV_FREQ + 911.9, 3, 2.0, 0.5);
                double tRar = noise.perlin2(wx * TUNNEL_RARITY_FREQ + 91.1,
                        wz * TUNNEL_RARITY_FREQ + 517.9);
                tThA[ci] = noise.perlin2(wx * (1 / 64.0) + 33.3, wz * (1 / 64.0) - 711.1);
                tRoA[ci] = noise.perlin2(wx * (1 / 48.0) - 555.5, wz * (1 / 48.0) + 202.2);
                double wRar = noise.perlin2(wx * TUNNEL_RARITY_FREQ - 871.3,
                        wz * TUNNEL_RARITY_FREQ + 141.1);
                double nSel = noise.perlin2(wx * NOODLE_SEL_FREQ + 601.1,
                        wz * NOODLE_SEL_FREQ - 331.7);
                tunnelsOnA[ci] = tRar > TUNNEL_RARITY_TH;
                wormsOnA[ci] = wRar > WORM_RARITY_TH;
                noodleOnA[ci] = nSel >= 0.0;
                anyWorms |= wormsOnA[ci];
                anyNoodle |= noodleOnA[ci];
            }
        }

        Field cheese = build(this::cheeseAt, x0, x1, yLo, Y_CHEESE_SHUT, z0, z1);
        Field wormA = anyWorms ? build(this::wormAAt, x0, x1, yLo, yWorms, z0, z1) : null;
        Field wormB = anyWorms ? build(this::wormBAt, x0, x1, yLo, yWorms, z0, z1) : null;
        Field wormTh = anyWorms ? build(this::wormThAt, x0, x1, yLo, yWorms, z0, z1) : null;
        Field noodA = anyNoodle ? build(this::noodAAt, x0, x1, yLo, yWorms, z0, z1) : null;
        Field noodB = anyNoodle ? build(this::noodBAt, x0, x1, yLo, yWorms, z0, z1) : null;
        // E6: the old Field ent (funnel "blob" carve) is gone together with
        // the blob carve itself - the blob was vertically stretched noise and
        // just re-carved the same straight shaft; the winding descent below
        // needs only the per-column surface mask (entranceAt) + worm fields.

        for (int lz = 0; lz < Chunk.SIZE; lz++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int ci = lz * Chunk.SIZE + lx;
                int h = heights[ci];
                if (h <= yLo) continue;
                final int wx = x0 + lx;
                final int wz = z0 + lz;

                // 2D per-column fields (sampled once per column, pre-pass above)
                double tElev = tElevA[ci];
                double tElev2 = tElev2A[ci];
                double tTh = tThA[ci];
                double tRo = tRoA[ci];

                boolean tunnelsOn = tunnelsOnA[ci];
                boolean wormsOn = wormsOnA[ci];
                boolean noodleOn = noodleOnA[ci];

                // base carvers never open the topsoil; the entrance funnel
                // is the only thing that may pierce the shell, and only on
                // mask columns (the 6-block seal keeps every sea floor and
                // river bed intact)
                int carveTop = h - 6;

                for (int y = yLo + 1; y <= h; y++) {
                    int idx = Chunk.index(lx, y, lz);
                    int id = b[idx] & 0xFFFF;
                    if (id == Block.AIR || id == Block.BEDROCK
                            || id == Block.WATER || id == Block.LAVA) continue;

                    boolean carved = false;

                    if (y <= carveTop) {
                        // 1. spaghetti 2D tunnels (cheapest - no interpolation)
                        if (tunnelsOn && y <= Y_CAVE_MAX) {
                            double v = 8.0 * tElev + (y - TUNNEL_ANCHOR) * TUNNEL_SLOPE;
                            if (Math.abs(v) < TUNNEL_TH_BASE + TUNNEL_TH_VAR * tTh
                                    + TUNNEL_ROUGH * tRo) {
                                carved = true;
                            }
                        }
                        // 1b. E6 deep spaghetti band: a second tunnel family
                        // anchored ~y 30 so the deep band has its own network
                        if (!carved && tunnelsOn && y >= 12 && y <= Y_CAVE_MAX) {
                            double v = 8.0 * tElev2 + (y - TUNNEL_ANCHOR_DEEP) * TUNNEL_SLOPE;
                            if (Math.abs(v) < TUNNEL_TH_BASE * 0.85 + TUNNEL_TH_VAR * tTh
                                    + TUNNEL_ROUGH * tRo) {
                                carved = true;
                            }
                        }
                        // 2. cheese caverns - DEEP caverns only (y <= 44),
                        //    squeezed shut towards both floor and surface
                        if (!carved && y > Y_CHEESE_SOLID && y <= Y_CHEESE_SHUT) {
                            if (cheese.at(wx, y, wz) < CHEESE_TH_TABLE[y]) {
                                carved = true;
                            }
                        }
                        // 3. spaghetti 3D worms - 3-5 blocks wide, denser deep.
                        //    PERF: |a| < th && |b| < th == max(|a|,|b|) < th, so
                        //    the second 3D sample is skipped whenever the first
                        //    one already proves the cell solid (~90% of blocks).
                        if (!carved && wormsOn && y <= Y_CAVE_MAX) {
                            double th = WORM_TH_BASE - WORM_TH_VAR * wormTh.at(wx, y, wz)
                                    + WORM_DEPTH_BONUS * (1.0 - y / (double) Y_CAVE_MAX);
                            double aa = Math.abs(wormA.at(wx, y, wz));
                            if (aa < th && Math.abs(wormB.at(wx, y, wz)) < th) carved = true;
                        }
                        // 4. noodle caves (E3 fix: capped at Y_CAVE_MAX so the
                        //    clamped lattice can never sheet-carve upwards)
                        if (!carved && noodleOn && y >= Y_NOODLE_MIN && y <= Y_CAVE_MAX) {
                            double aa = Math.abs(noodA.at(wx, y, wz));
                            if (aa < NOODLE_TH && Math.abs(noodB.at(wx, y, wz)) < NOODLE_TH) {
                                carved = true;
                            }
                        }
                    }

                    if (carved) {
                        // E3 fix: flat lava lakes - every carved cell at or
                        // below y=11 floods with lava, nothing above y=12
                        b[idx] = (short) ((y <= Y_LAVA) ? Block.LAVA : Block.AIR);
                    }
                }
            }
        }

        // 5. entrance funnels (dry land mask columns): a WINDING DESCENT
        //    (E6 fix). Every mask column lays down the tube segment around
        //    its DRIFTED centre at each depth - the carved shape follows the
        //    meander instead of the mask column, so a funnel is a sinuous
        //    ramp ending in a bulb, not a straight vertical shaft. Raw noise
        //    samplers (not the chunk lattice) keep every segment identical
        //    no matter which chunk carves the cells.
        //    The old funnel grew its radius faster than the meander and the
        //    carve test was anchored to the column itself - the mask column
        //    was always carved: a wobbling conical pit straight down.
        if (funnels != null) {
            for (int[] f : funnels) {
                int fwx = f[0], fwz = f[1], fh = f[2];
                float fboost = f[3] * 0.001f;
                int fb = Math.max(FUNNEL_BOTTOM_Y, fh - 90);
                double fLen = Math.max(1.0, fh - fb);
                double[] ctr = new double[2];   // reused across depths
                for (int y = fb + 1; y <= fh; y++) {
                    double p = (double) (fh - y) / fLen;      // 0 surface..1 bottom
                    funnelCenterInto(fwx, fwz, fh, y, ctr);
                    double cx = ctr[0], cz = ctr[1];
                    double r = 1.15 + 0.95 * p + fboost * 0.8;
                    if (p > 0.8) r += (p - 0.8) * 9.0;        // bottom bulb
                    int rI = (int) Math.ceil(r);
                    // the disk is laid around the DRIFTED centre - this is
                    // what makes the carved shape follow the meander
                    int ccx = (int) Math.round(cx), ccz = (int) Math.round(cz);
                    for (int oz = -rI; oz <= rI; oz++) {
                        int tz = (ccz + oz) - z0;
                        if (tz < 0 || tz >= Chunk.SIZE) continue;
                        for (int ox = -rI; ox <= rI; ox++) {
                            if (ox * ox + oz * oz >= r * r) continue;
                            int tx = (ccx + ox) - x0;
                            if (tx < 0 || tx >= Chunk.SIZE) continue;
                            int tIdx = Chunk.index(tx, y, tz);
                            int id = b[tIdx] & 0xFFFF;
                            if (id == Block.AIR || id == Block.BEDROCK
                                    || id == Block.WATER || id == Block.LAVA) continue;
                            b[tIdx] = (short) ((y <= Y_LAVA) ? Block.LAVA : Block.AIR);
                        }
                    }
                }
            }
        }
    }

    /**
     * Cheese carve threshold for one game y: opens at -1.3 (std-normalized)
     * in the deep band, squeezes shut towards the bedrock floor (E3 fix: the
     * squeeze is restored) and towards the surface taper so rooms always keep
     * a solid shell where they should.
     * PERF (P1): precomputed once at class init - the old code re-derived
     * the same per-y value for every block of every chunk.
     */
    private static final double[] CHEESE_TH_TABLE = buildCheeseThresholdTable();

    private static double[] buildCheeseThresholdTable() {
        double[] t = new double[Y_CHEESE_SHUT + 1];
        for (int y = 0; y <= Y_CHEESE_SHUT; y++) {
            double th = CHEESE_TH;
            if (y > Y_CHEESE_TOP) {
                th -= (y - Y_CHEESE_TOP) * CHEESE_TOP_TAPER
                        / (Y_CHEESE_SHUT - Y_CHEESE_TOP);
            } else if (y < Y_CHEESE_BOTTOM) {
                th -= (Y_CHEESE_BOTTOM - y) * CHEESE_BOTTOM_SQUEEZE
                        / (Y_CHEESE_BOTTOM - Y_CHEESE_SOLID);
            }
            t[y] = th;
        }
        return t;
    }

    private static double cheeseThreshold(int y) {
        return CHEESE_TH_TABLE[y];
    }

    /**
     * E6 winding entrance tube: the drifted centre for a funnel column at
     * depth y. Two smooth worm-noise terms weave the centre sideways far
     * beyond the tube radius, so the descent reads as a sinuous ramp; the
     * same math is used by carve() and by QA probes. Pure global function.
     */
    public double[] funnelCenter(int x, int z, int h, int y) {
        double[] out = new double[2];
        funnelCenterInto(x, z, h, y, out);
        return out;
    }

    /** Allocation-free variant of {@link #funnelCenter} (out.length == 2). */
    private void funnelCenterInto(int x, int z, int h, int y, double[] out) {
        int fb = Math.max(FUNNEL_BOTTOM_Y, h - 90);
        double fLen = Math.max(1.0, h - fb);
        double p = (double) (h - y) / fLen;
        out[0] = x + p * (9.0 * wormAAt(x, y, z)
                + 6.0 * wormThAt(x, y * 0.7 + 333.3, z));
        out[1] = z + p * (9.0 * wormBAt(x, y, z)
                + 6.0 * wormThAt(x + 777.7, y * 0.7, z));
    }

    /**
     * True when the entrance field is strong enough at this column's surface
     * to carve a natural funnel opening (the same gate carve() applies; used
     * by QA/self-test tooling).
     */
    public boolean isEntranceColumn(int x, int z, int h, float boost) {
        if (h <= Config.SEA_LEVEL + 1) return false;   // dry land only
        if (h <= FUNNEL_BOTTOM_Y + FUNNEL_MIN_LENGTH) return false;
        return entranceAt(x, h, z) + boost > ENT_TH;
    }
}
