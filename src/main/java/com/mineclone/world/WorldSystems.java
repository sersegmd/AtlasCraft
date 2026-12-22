package com.mineclone.world;

import java.util.ArrayDeque;
import java.util.concurrent.ThreadLocalRandom;

/**
 * R3 central dispatcher for the new world simulation systems (hoppers, fire
 * spread, copper oxidation, seasons, falling blocks, crop growth...).
 *
 * The concrete systems live in sibling classes owned by the R3-C agent and
 * are called from here, so the core engine files (World.java) carry only two
 * pre-wired hook lines and never churn during the feature wave:
 *   - {@link World#processTicks}: {@link #onTick(World)}
 *   - {@link World#onNeighborsChanged}: {@link #onNeighborChanged(World,int,int,int)}
 *
 * Mob-side hooks forward to {@link MobSpawns} (R3-A owner).
 *
 * This facade also owns the shared "recent activity" sampling substrate:
 * every block change records its position in a small rotating window and
 * the sample-based systems (fire lava-ignition, copper oxidation, seasonal
 * snow/ice, crop growth) draw random positions from it - cheap, local and
 * never a full-chunk sweep.
 */
public final class WorldSystems {
    private WorldSystems() {}

    // ---- shared activity substrate ------------------------------------------

    /** Recent block-change positions (packed), rotating window. */
    private static final ArrayDeque<Long> RECENT = new ArrayDeque<>();
    /** Window cap (positions kept for the samplers). */
    private static final int RECENT_CAP = 256;
    /** Simulation-tick counter (one tick = one World.processTicks call). */
    private static long simTick = 0;

    /** Crop sampler cadence (sim ticks between crop checks). */
    private static final int CROP_INTERVAL = 12;
    /** Crop positions sampled per cadence tick. */
    private static final int CROP_SAMPLES = 3;

    /** Called once per world simulation tick (~60 Hz), before scheduled ticks. */
    public static void onTick(World w) {
        simTick++;
        MobSpawns.onWorldTick(w);
        FallingBlocks.tick(w);
        FireSim.tick(w);
        CopperAges.tick(w);
        Seasons.tick(w);
        Hoppers.tick(w);
        tickCrops(w);
    }

    /** Called when a block changed and its 6 neighbours re-evaluate. */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        // shared sampler window (a column key per change; y carried too so
        // the position samplers can probe around the actual edit height)
        if (RECENT.size() >= RECENT_CAP) {
            RECENT.poll();
        }
        RECENT.add(key(x, y, z));
        MobSpawns.onNeighborChanged(w, x, y, z);
        FallingBlocks.onNeighborChanged(w, x, y, z);
        FireSim.onNeighborChanged(w, x, y, z);
        CopperAges.onNeighborChanged(w, x, y, z);
        Hoppers.onNeighborChanged(w, x, y, z);
    }

    /**
     * One random position from the recent-activity window, or null when the
     * window is empty. Returns {x, y, z}.
     */
    static long[] recentPos() {
        if (RECENT.isEmpty()) return null;
        Long k = RECENT.poll();
        RECENT.add(k);                          // rotate: uniform-ish reuse
        return new long[] {unpackX(k), unpackY(k), unpackZ(k)};
    }

    // ---- crop growth (carrot / potato / beetroot families) --------------------
    //
    // Wheat growth stays owned by the engine's scheduled-tick rule
    // (World.applyCropTick + startCropGrowth). The NEW families have no
    // scheduled-tick rule in the engine, so this sampler advances them:
    // random recent-activity positions are probed for a crop on farmland;
    // with light and the seasonal rate on its side the crop advances one
    // stage (0 -> 1 -> 2 -> 3; stage 3 is ripe and stays).
    //
    // NOTE (integration): ripe crop loot is Game-side (break drops); see the
    // R3-C report for the exact drop-mapping anchor.

    private static void tickCrops(World w) {
        if (simTick % CROP_INTERVAL != 0 || RECENT.isEmpty()) return;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        float rate = Seasons.cropRate();
        for (int s = 0; s < CROP_SAMPLES; s++) {
            long[] p = recentPos();
            if (p == null) return;
            int x = (int) p[0] + rnd.nextInt(-4, 5);
            int y = (int) p[1] + rnd.nextInt(-3, 4);
            int z = (int) p[2] + rnd.nextInt(-4, 5);
            tryGrowCrop(w, x, y, z, rate);
        }
    }

    /**
     * One crop-growth attempt: an R3-family crop (carrot/potato/beet) on
     * farmland with light advances one stage with probability
     * {@code 0.35 * rateMul}. Public so QA can drive it deterministically.
     * Returns true when the crop advanced.
     */
    public static boolean tryGrowCrop(World w, int x, int y, int z, float rateMul) {
        int b = w.getBlock(x, y, z);
        if (!isGrowableCrop(b)) return false;
        if (w.getBlock(x, y - 1, z) != Block.FARMLAND) return false;
        // needs light (sky or a nearby torch) to grow
        if (w.skyLightAt(x, y, z) <= 0 && w.blockLightAt(x, y, z) <= 0) return false;
        if (ThreadLocalRandom.current().nextFloat() > 0.35f * rateMul) return false;
        int stage = cropStage(b);
        if (stage < 0 || stage >= 3) return false;  // ripe crops stay
        w.setBlock(x, y, z, cropAtStage(b, stage + 1));
        return true;
    }

    /** True for the R3 crop families (NOT wheat - the engine owns wheat). */
    public static boolean isGrowableCrop(int id) {
        return (id >= Block.CARROT_CROP0 && id <= Block.CARROT_CROP3)
                || (id >= Block.POTATO_CROP0 && id <= Block.POTATO_CROP3)
                || (id >= Block.BEET_CROP0 && id <= Block.BEET_CROP3);
    }

    /** Stage (0..3) of an R3 family crop id, or -1. */
    public static int cropStage(int id) {
        if (id >= Block.CARROT_CROP0 && id <= Block.CARROT_CROP3) {
            return id - Block.CARROT_CROP0;
        }
        if (id >= Block.POTATO_CROP0 && id <= Block.POTATO_CROP3) {
            return id - Block.POTATO_CROP0;
        }
        if (id >= Block.BEET_CROP0 && id <= Block.BEET_CROP3) {
            return id - Block.BEET_CROP0;
        }
        return -1;
    }

    /** The same family's crop id one stage further (clamped to 3). */
    static int cropAtStage(int id, int stage) {
        int base;
        if (id >= Block.CARROT_CROP0 && id <= Block.CARROT_CROP3) {
            base = Block.CARROT_CROP0;
        } else if (id >= Block.POTATO_CROP0 && id <= Block.POTATO_CROP3) {
            base = Block.POTATO_CROP0;
        } else if (id >= Block.BEET_CROP0 && id <= Block.BEET_CROP3) {
            base = Block.BEET_CROP0;
        } else {
            return id;
        }
        return base + Math.max(0, Math.min(3, stage));
    }

    /** Clears all session state (new world / tests). */
    public static void resetState() {
        RECENT.clear();
        simTick = 0;
        FallingBlocks.resetState();
        FireSim.resetState();
        CopperAges.resetState();
        Seasons.resetState();
        Hoppers.resetState();
    }

    // ---- packed-position helpers (same packing as World.posKey) --------------

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12)
                | (y & 0xFFF);
    }

    private static int unpackX(long k) {
        int v = (int) (k >> 38);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private static int unpackZ(long k) {
        int v = (int) ((k >> 12) & 0x3FFFFFF);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private static int unpackY(long k) {
        int v = (int) (k & 0xFFF);
        return v >= 0x800 ? v - 0x1000 : v;
    }
}
