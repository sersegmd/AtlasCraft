package com.mineclone.world;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * R3-C fire propagation. Vanilla-flavoured, sample-based (no per-tick chunk
 * sweeps):
 *
 *  - a FIRE cell re-evaluates every ~20 sim ticks (fires are kept in a
 *    round-robin queue, at most 16 fires step per call);
 *  - while burning, a fire may consume a flammable neighbour (flammables
 *    catch fire themselves, so the blaze front walks through fuel); spread
 *    is biased upward and halves while it rains;
 *  - every fire has a stable 1-3 cycle lifetime, then extinguishes (the
 *    consumed fuel is gone: after burnout the cell becomes AIR);
 *  - water in any adjacent cell kills a fire instantly: the stepped cadence
 *    douses on re-evaluation AND the neighbour hook douses IMMEDIATELY when
 *    a fire is placed next to water or water is placed/flows next to a fire
 *    (the probe failure was the QA setup writing into an ungenerated chunk,
 *    but the instant-douse rule is vanilla - fire never lingers in water);
 *  - lava next to a flammable ignites it (activity columns sampled every 40
 *    sim ticks - never a full chunk sweep);
 *  - hard caps: 200 active fires, submissions beyond that are dropped.
 *
 * Fires enter the queue three ways: WorldSystems.onNeighborChanged (a player
 * or system placed FIRE), the lava sampler, and the spread step itself.
 *
 * NOTE (no engine edit): the flammable set is hardcoded here because the
 * Tags registry (com.mineclone.data.Tags) is package-private; the same list
 * ships as the "flammable" block tag in data/tags.json for data-side users.
 */
public final class FireSim {
    private FireSim() {}

    /** Active fire cell round-robin queue (packed positions). */
    private static final ArrayDeque<Long> FIRES = new ArrayDeque<>();
    /** Dedup / membership set for FIRES. */
    private static final Set<Long> FIRE_SET = new HashSet<>();
    /** Per-fire age in update cycles (keyed by packed position). */
    private static final java.util.HashMap<Long, Integer> AGE = new java.util.HashMap<>();

    /** Simulation-tick counter (one tick = one World.processTicks call). */
    private static long simTick = 0;
    /** Budget: fires processed per tick, queue cap. */
    private static final int MAX_FIRES_PER_TICK = 16;
    private static final int MAX_ACTIVE_FIRES = 200;
    /** Sim ticks between fire re-evaluations. */
    private static final int FIRE_INTERVAL_TICKS = 20;
    /** Sim ticks between lava-ignition samples. */
    private static final int LAVA_SAMPLE_INTERVAL = 40;
    /** Probe box around a sampled activity position for the lava rule. */
    private static final int LAVA_PROBE = 3;

    // ---- flammable blocks (mirrors tags.json "block_tags"."flammable") -----
    static boolean flammable(int id) {
        if (id >= Block.WOOL_WHITE && id <= Block.WOOL_BLACK) return true;
        if (id >= Block.WOOL_MAGENTA && id <= Block.WOOL_BROWN) return true;
        return switch (id) {
            case Block.LOG, Block.LEAVES, Block.BIRCH_LOG, Block.BIRCH_LEAVES,
                 Block.SPRUCE_LOG, Block.SPRUCE_LEAVES,
                 Block.PLANKS, Block.BIRCH_PLANKS, Block.SPRUCE_PLANKS,
                 Block.BOOKSHELF, Block.HAY, Block.TALL_GRASS, Block.FLOWER,
                 Block.DANDELION, Block.DEAD_BUSH, Block.SAPLING,
                 Block.BEEHIVE, Block.BEE_NEST -> true;
            default -> false;
        };
    }

    private static final int[][] SPREAD_DIRS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };

    /** Called once per world simulation tick. Must stay cheap. */
    public static void tick(World w) {
        simTick++;

        // ---- fire cadence: every fire re-evaluates every FIRE_INTERVAL_TICKS
        //      (all fires share the cadence; the 16/tick budget means a large
        //      backlog drains over consecutive ticks - lifetimes self-balance)
        if (simTick % FIRE_INTERVAL_TICKS == 0 && !FIRES.isEmpty()) {
            stepFires(w);
        }

        // ---- lava proximity ignition (sampled, never a scan) ----------------
        if (simTick % LAVA_SAMPLE_INTERVAL == 0) {
            sampleLavaIgnition(w);
        }
    }

    /** True when any of the 6 neighbour cells holds water. */
    private static boolean waterAdjacent(World w, int x, int y, int z) {
        if (Block.isWater(w.getBlock(x, y + 1, z))
                || Block.isWater(w.getBlock(x, y - 1, z))) {
            return true;
        }
        for (int[] d : SPREAD_DIRS) {
            if (Block.isWater(w.getBlock(x + d[0], y, z + d[1]))) return true;
        }
        return false;
    }

    /** Extinguishes the fire cell right now (burnout leaves bare AIR). */
    private static void douseNow(World w, int x, int y, int z) {
        w.setBlock(x, y, z, Block.AIR);
        long k = key(x, y, z);
        FIRE_SET.remove(k);              // stale queue entry self-cleans later
        AGE.remove(k);
    }

    private static void stepFires(World w) {
        int steps = Math.min(MAX_FIRES_PER_TICK, FIRES.size());
        for (int s = 0; s < steps; s++) {
            Long k = FIRES.poll();
            if (k == null) break;
            FIRE_SET.remove(k);
            int x = unpackX(k), y = unpackY(k), z = unpackZ(k);
            if (w.getBlock(x, y, z) != Block.FIRE) {
                AGE.remove(k);
                continue;                       // extinguished externally
            }
            int age = AGE.merge(k, 1, Integer::sum);

            // water anywhere adjacent douses the fire
            boolean doused = waterAdjacent(w, x, y, z);
            if (doused || age >= lifetimeCycles(k)) {
                w.setBlock(x, y, z, Block.AIR); // burnout: fuel is consumed
                AGE.remove(k);
                continue;
            }
            // re-queue for its next cycle
            FIRE_SET.add(k);
            FIRES.add(k);

            // ---- try to spread (biased upward, halved by rain) -------------
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            float chance = raining(w) ? 0.22f : 0.45f;
            if (rnd.nextFloat() > chance) continue;
            // above first (fire climbs), then two random side reaches
            igniteAt(w, x, y + 1, z);
            for (int t = 0; t < 2 && FIRES.size() < MAX_ACTIVE_FIRES; t++) {
                int[] d = SPREAD_DIRS[rnd.nextInt(4)];
                igniteAt(w, x + d[0] * (1 + rnd.nextInt(2)), y,
                        z + d[1] * (1 + rnd.nextInt(2)));
            }
        }
    }

    /** True when the live weather machine reports precipitation. */
    private static boolean raining(World w) {
        Weather wx = Weather.active;
        return wx != null && wx.activelyDriven() && wx.raining();
    }

    /** Stable per-fire lifetime roll (1..3 update cycles = 20..60 sim ticks). */
    private static int lifetimeCycles(long key) {
        return 1 + Math.floorMod((int) (key ^ (key >> 21)), 3);
    }

    /** One ignite attempt: flammable -> FIRE (queued), other cells untouched. */
    public static void igniteAt(World w, int x, int y, int z) {
        if (FIRES.size() >= MAX_ACTIVE_FIRES) return;
        int b = w.getBlock(x, y, z);
        if (b == Block.FIRE || !flammable(b)) return;
        if (w.setBlock(x, y, z, Block.FIRE)) {
            registerFire(x, y, z);
        }
    }

    private static void registerFire(int x, int y, int z) {
        long k = key(x, y, z);
        if (FIRE_SET.add(k)) {
            AGE.putIfAbsent(k, 0);
            FIRES.add(k);
        }
    }

    /**
     * Samples recent activity positions for lava: a lava cell with a
     * flammable neighbour (vanilla's lava + flammable rule) ignites it. The
     * probe box around the sampled position is tiny (7x13x7 max) - never a
     * chunk sweep.
     */
    private static void sampleLavaIgnition(World w) {
        for (int t = 0; t < 2; t++) {
            long[] p = WorldSystems.recentPos();
            if (p == null) return;
            int px = (int) p[0], py = (int) p[1], pz = (int) p[2];
            int yTop = Math.min(Chunk.HEIGHT - 2, py + LAVA_PROBE * 2);
            int yBot = Math.max(1, py - LAVA_PROBE * 2);
            for (int y = yBot; y <= yTop; y++) {
                for (int dx = -LAVA_PROBE; dx <= LAVA_PROBE; dx++) {
                    for (int dz = -LAVA_PROBE; dz <= LAVA_PROBE; dz++) {
                        if (!Block.isLava(w.getBlock(px + dx, y, pz + dz))) {
                            continue;
                        }
                        // vanilla: any flammable neighbour of lava catches
                        for (int[] d : SPREAD_DIRS) {
                            igniteAt(w, px + dx + d[0], y, pz + dz + d[1]);
                        }
                        igniteAt(w, px + dx, y + 1, pz + dz);
                        igniteAt(w, px + dx, y - 1, pz + dz);
                        return;             // one lava cell per sample
                    }
                }
            }
        }
    }

    /** World hook: the cell (x,y,z) just changed (place/break/system edit).
     *
     *  Besides queueing fires this enforces the instant-douse rule: a fire
     *  placed into a water-adjacent cell dies the same instant, and water
     *  placed/flowed next to a fire kills that fire at once (vanilla rule;
     *  without this a fire could outlive its douse by up to one cadence
     *  interval when it was only NEIGHBOURED by the water change). */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        int here = w.getBlock(x, y, z);
        if (here == Block.FIRE) {
            registerFire(x, y, z);
            if (waterAdjacent(w, x, y, z)) {
                douseNow(w, x, y, z);
            }
            return;
        }
        if (Block.isWater(here)) {
            // douse every fire neighbouring the changed water cell
            if (w.getBlock(x, y + 1, z) == Block.FIRE) douseNow(w, x, y + 1, z);
            if (w.getBlock(x, y - 1, z) == Block.FIRE) douseNow(w, x, y - 1, z);
            for (int[] d : SPREAD_DIRS) {
                if (w.getBlock(x + d[0], y, z + d[1]) == Block.FIRE) {
                    douseNow(w, x + d[0], y, z + d[1]);
                }
            }
        }
    }

    /** Fires currently tracked (QA). */
    public static int activeFires() {
        return FIRES.size();
    }

    /** Clears all session state (new world / tests). */
    public static void resetState() {
        FIRES.clear();
        FIRE_SET.clear();
        AGE.clear();
        simTick = 0;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12)
                | (y & 0xFFF);
    }

    private static int unpackX(long k) {
        int v = (int) (k >> 38);
        return v >= (1 << 25) ? v - (1 << 26) : v;   // undo 26-bit two's complement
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
