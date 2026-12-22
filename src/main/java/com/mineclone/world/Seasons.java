package com.mineclone.world;

import java.util.concurrent.ThreadLocalRandom;

/**
 * R3-C seasons. A season lasts 7 world days; the year cycles
 * SPRING -> SUMMER -> AUTUMN -> WINTER.
 *
 * The day clock is a static sim-tick counter (one sim tick per
 * World.processTicks call; the game loop runs at ~60 ticks per second and a
 * day is {@link com.mineclone.Config#DAY_LENGTH} = 600 s, so a day is
 * 36_000 sim ticks). Tests can pin the season with {@link #forceSeason(int)}.
 *
 * Effects implemented here (all sample-based, never full sweeps):
 *  - {@link #grassTint()} / {@link #foliageTint()}: RGB multipliers the
 *    renderer applies to grass/leaves colors (see the integration note in
 *    the R3-C report - the tint hook itself lives in Game.blockColor);
 *  - winter: snow caps settle on tree leaves and open water freezes over
 *    in cold biomes (random columns near player activity);
 *  - spring: flowers occasionally seed a tall-grass tuft next door;
 *  - summer/autumn: melt-back (ice above the freezing band thaws);
 *  - crop growth rate multiplier {@link #cropRate()} consumed by
 *    WorldSystems' crop sampler (spring x1.3, winter x0.6).
 */
public final class Seasons {
    private Seasons() {}

    public static final int SPRING = 0, SUMMER = 1, AUTUMN = 2, WINTER = 3;
    public static final String[] NAMES = {"Spring", "Summer", "Autumn", "Winter"};
    /** Days per season. */
    public static final int DAYS_PER_SEASON = 7;

    /** Sim ticks per world day (Config.DAY_LENGTH = 600 s at ~60 ticks/s). */
    public static final long TICKS_PER_DAY = (long) (com.mineclone.Config.DAY_LENGTH * 60f);

    private static long simTicks = 0;
    private static int forcedSeason = -1;

    // ---- tint tables (RGB multipliers) --------------------------------------
    private static final float[] TINT_GRASS = {
            1.05f, 1.10f, 0.92f,   // spring: fresh bright green
            1.00f, 1.00f, 1.00f,   // summer: unchanged
            1.10f, 0.92f, 0.55f,   // autumn: dry golden grass
            0.80f, 0.85f, 1.00f,   // winter: desaturated cold blue-shift
    };
    private static final float[] TINT_FOLIAGE = {
            1.05f, 1.12f, 0.85f,   // spring: vivid green leaves
            1.00f, 1.00f, 1.00f,   // summer
            1.20f, 0.80f, 0.60f,   // autumn: orange foliage
            0.80f, 0.85f, 1.00f,   // winter: pale frost
    };
    /** Crop growth rate per season (spring boost, winter stall). */
    private static final float[] CROP_RATE = {1.3f, 1.0f, 0.8f, 0.6f};

    private static final int SAMPLING_INTERVAL = 240;

    /** Called once per world simulation tick. Must stay cheap. */
    public static void tick(World w) {
        simTicks++;
        if (simTicks % SAMPLING_INTERVAL != 0) return;
        int season = season();
        long[] p = WorldSystems.recentPos();
        if (p == null || w.gen() == null || w.gen().isFlat()) return;
        int x = (int) p[0], y = (int) p[1], z = (int) p[2];
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        if (season == WINTER) {
            winterSample(w, x, y, z, rnd);
        } else if (season == SPRING) {
            springSample(w, x, y, z, rnd);
        } else if (season == SUMMER && rnd.nextInt(2) == 0) {
            summerMeltSample(w, x, y, z);
        }
        // autumn: no per-block effect (the tint + crop rate carry the season)
    }

    /** Winter: snow caps on leaves + ice over cold open water. */
    private static void winterSample(World w, int x, int y, int z,
                                     ThreadLocalRandom rnd) {
        for (int t = 0; t < 3; t++) {
            int sx = x + rnd.nextInt(-6, 7), sz = z + rnd.nextInt(-6, 7);
            int top = Math.min(Chunk.HEIGHT - 2,
                    w.gen().heightAt(sx, sz) + 10);
            for (int sy = top; sy >= Math.max(1, top - 14); sy--) {
                int b = w.getBlock(sx, sy, sz);
                if (b == Block.AIR) continue;
                int above = w.getBlock(sx, sy + 1, sz);
                if (above != Block.AIR) break;
                if (isLeaves(b)) {
                    w.setBlock(sx, sy + 1, sz, Block.SNOW);   // snow on canopy
                } else if (b == Block.WATER && cold(w, sx, sz)
                        && w.getBlock(sx, sy + 1, sz) == Block.AIR) {
                    w.setBlock(sx, sy + 1, sz, Block.ICE);    // freeze surface
                }
                break;                       // surface cell only
            }
        }
    }

    /** Spring: flowers seed a tall-grass tuft on an adjacent grass block. */
    private static void springSample(World w, int x, int y, int z,
                                     ThreadLocalRandom rnd) {
        for (int t = 0; t < 3; t++) {
            int sx = x + rnd.nextInt(-6, 7), sy = y + rnd.nextInt(-3, 4),
                    sz = z + rnd.nextInt(-6, 7);
            int b = w.getBlock(sx, sy, sz);
            if (b != Block.FLOWER && b != Block.DANDELION) continue;
            if (rnd.nextInt(20) != 0) continue;          // 5% per sampled flower
            int[] d = new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}[rnd.nextInt(4)];
            int gx = sx + d[0], gz = sz + d[1];
            if (w.getBlock(gx, sy - 1, gz) == Block.GRASS
                    && w.getBlock(gx, sy, gz) == Block.AIR) {
                w.setBlock(gx, sy, gz, Block.TALL_GRASS);
            }
        }
    }

    /** Summer: thaw a frozen surface (ice above the freezing band melts). */
    private static void summerMeltSample(World w, int x, int y, int z) {
        int sx = x, sy = Math.min(Chunk.HEIGHT - 2, y + 1), sz = z;
        if (w.getBlock(sx, sy, sz) == Block.ICE) {
            w.setBlock(sx, sy, sz, Block.WATER);
        }
    }

    /** Cold-biome check shared with the freeze rule. */
    private static boolean cold(World w, int x, int z) {
        WorldGen.Biome b = w.gen().biomeAt(x, z);
        return b == WorldGen.Biome.TAIGA || b == WorldGen.Biome.SNOWY_PLAINS
                || b == WorldGen.Biome.MOUNTAINS
                || w.gen().temperature(x, z) < 0.2;
    }

    private static boolean isLeaves(int id) {
        return id == Block.LEAVES || id == Block.BIRCH_LEAVES
                || id == Block.SPRUCE_LEAVES;
    }

    // ---- state --------------------------------------------------------------

    /** The world day this session has reached (0-based). */
    public static long worldDay() {
        return simTicks / TICKS_PER_DAY;
    }

    /** Current season index (0 SPRING .. 3 WINTER). */
    public static int season() {
        if (forcedSeason >= 0) return forcedSeason;
        return (int) ((worldDay() / DAYS_PER_SEASON) % 4);
    }

    /** Display name of the current season (F3 / HUD hook). */
    public static String currentName() {
        return NAMES[season()];
    }

    /** Grass color multipliers {r, g, b} for the current season. */
    public static float[] grassTint() {
        int s = season() * 3;
        return new float[] {TINT_GRASS[s], TINT_GRASS[s + 1], TINT_GRASS[s + 2]};
    }

    /** Foliage (leaves) color multipliers {r, g, b} for the current season. */
    public static float[] foliageTint() {
        int s = season() * 3;
        return new float[] {TINT_FOLIAGE[s], TINT_FOLIAGE[s + 1], TINT_FOLIAGE[s + 2]};
    }

    /** Crop growth rate multiplier for the current season. */
    public static float cropRate() {
        return CROP_RATE[season()];
    }

    /** QA / chat hook: pin the season (-1 = follow the clock). */
    public static void forceSeason(int s) {
        forcedSeason = (s >= SPRING && s <= WINTER) ? s : -1;
    }

    /** Clears session state (new world / tests). */
    public static void resetState() {
        simTicks = 0;
        forcedSeason = -1;
    }
}
