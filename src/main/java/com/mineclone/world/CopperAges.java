package com.mineclone.world;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * R3-C copper oxidation + lightning-rod attraction.
 *
 * Oxidation: vanilla-style random aging of the copper family
 * (COPPER_BLOCK -> EXPOSED -> WEATHERED -> OXIDIZED). Every 200 sim ticks a
 * dozen random loaded columns are sampled; a copper-family block that sees
 * AIR above it advances one stage with the per-stage chance
 * (50% / 70% / 85%). Rain speeds the roll (x2 chance while precipitating).
 *
 * Lightning rods: this system owns rod discovery (placed rods are tracked
 * from WorldSystems.onNeighborChanged) and exposes
 * {@link #nearestRod(World, double, double, double, int)} for the Weather
 * strike path. While a thunderstorm is live, rods also RE-AIM the weather
 * focus point (vanilla bolts prefer the highest rod around the strike area)
 * and each published strike instantly ages copper within 4 blocks of the
 * hit rod (vanilla lightning oxidation).
 *
 * No Weather/Game edits are required for this: Weather.noteFocus + the
 * strikeSeq/strikeX/strikeZ publications are already public API.
 */
public final class CopperAges {
    private CopperAges() {}

    /** Packed positions of all live LIGHTNING_ROD blocks. */
    private static final Set<Long> RODS = new HashSet<>();

    /** Simulation-tick counter. */
    private static long simTick = 0;
    /** Sim ticks between oxidation samples. */
    private static final int SAMPLE_INTERVAL = 200;
    /** Copper blocks sampled per interval. */
    private static final int SAMPLES = 12;
    /** Advance chance per transition (plain -> exposed -> weathered -> oxidized). */
    private static final float[] ADVANCE_CHANCE = {0.50f, 0.70f, 0.85f};
    /** Radius that a rod strike ages nearby copper (vanilla lightning rule). */
    public static final int STRIKE_OXIDIZE_RADIUS = 4;
    /** Rod attraction radius for the weather focus re-aim (blocks). */
    public static final int ROD_ATTRACTION_RADIUS = 32;

    /** Last strikeSeq value seen from the live weather machine. */
    private static long lastStrikeSeq = -1;

    /** Called once per world simulation tick. Must stay cheap. */
    public static void tick(World w) {
        simTick++;

        if (simTick % SAMPLE_INTERVAL == 0) {
            sampleOxidation(w);
        }

        // ---- lightning-rod strike handling ----------------------------------
        Weather wx = Weather.active;
        if (wx != null && wx.activelyDriven() && wx.state == Weather.State.THUNDER) {
            // a rod near the aim point re-aims the bolt at itself
            int[] rod = nearestRod(w, wx.focusX, wx.focusY, wx.focusZ,
                    ROD_ATTRACTION_RADIUS);
            if (rod != null) {
                wx.noteFocus(rod[0], rod[1] + 1, rod[2]);
            }
            // process each published strike exactly once
            if (wx.strikeSeq != lastStrikeSeq) {
                lastStrikeSeq = wx.strikeSeq;
                onStrike(w, wx.strikeX, wx.strikeY, wx.strikeZ);
            }
        }
    }

    /**
     * The nearest live LIGHTNING_ROD to (x, y, z) within {@code r} blocks
     * (horizontal distance + any y), or null. Public so the Game/Weather
     * strike path can aim bolts at rods (see integration notes).
     */
    public static int[] nearestRod(World w, double x, double y, double z, int r) {
        if (RODS.isEmpty()) return null;
        int[] best = null;
        double bestD = Double.MAX_VALUE;
        for (long k : RODS) {
            int rx = unpackX(k), ry = unpackY(k), rz = unpackZ(k);
            if (w.getBlock(rx, ry, rz) != Block.LIGHTNING_ROD) continue; // stale
            double d = Math.hypot(rx + 0.5 - x, rz + 0.5 - z);
            if (d > r) continue;
            if (d < bestD) {
                bestD = d;
                best = new int[] {rx, ry, rz};
            }
        }
        return best;
    }

    /**
     * Vanilla lightning behaviour at the strike cell: a rod hit ages the
     * copper family within 4 blocks by one stage (50% each) and sparks a
     * brief fire above the rod (FireSim handles the lifetime).
     */
    private static void onStrike(World w, double sx, double sy, double sz) {
        int x = (int) Math.floor(sx), z = (int) Math.floor(sz);
        int[] rod = nearestRod(w, sx, sy, sz, 2);
        int topY;
        if (rod != null) {
            topY = rod[1];
            // the bolt lands on the rod tip
            FireSim.igniteAt(w, rod[0], rod[1] + 1, rod[2]);
        } else {
            topY = (int) Math.floor(sy);
        }
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -STRIKE_OXIDIZE_RADIUS; dx <= STRIKE_OXIDIZE_RADIUS; dx++) {
                for (int dz = -STRIKE_OXIDIZE_RADIUS; dz <= STRIKE_OXIDIZE_RADIUS; dz++) {
                    if (dx * dx + dz * dz + dy * dy
                            > STRIKE_OXIDIZE_RADIUS * STRIKE_OXIDIZE_RADIUS) continue;
                    ageOnce(w, x + dx, topY + dy, z + dz, rnd, 0.5f);
                }
            }
        }
    }

    /**
     * Sampled oxidation pass: 12 random recent-activity positions are probed
     * (copper is player-placed, so activity positions concentrate the sample
     * where copper actually lives). Each probe checks one copper-family cell
     * with AIR above.
     */
    private static void sampleOxidation(World w) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        boolean raining = Weather.active != null && Weather.active.activelyDriven()
                && Weather.active.raining();
        for (int s = 0; s < SAMPLES; s++) {
            long[] p = WorldSystems.recentPos();
            if (p == null) return;
            int x = (int) p[0] + rnd.nextInt(-4, 5);
            int y = (int) p[1] + rnd.nextInt(-4, 5);
            int z = (int) p[2] + rnd.nextInt(-4, 5);
            ageOnce(w, x, y, z, rnd, raining ? 2.0f : 1.0f);
        }
    }

    /** One aging attempt: copper-family block with AIR above advances. */
    private static void ageOnce(World w, int x, int y, int z,
                                ThreadLocalRandom rnd, float mul) {
        int b = w.getBlock(x, y, z);
        int stage = copperStage(b);
        if (stage < 0 || stage >= ADVANCE_CHANCE.length) return;
        if (w.getBlock(x, y + 1, z) != Block.AIR) return;   // needs exposure
        if (rnd.nextFloat() > ADVANCE_CHANCE[stage] * mul) return;
        w.setBlock(x, y, z, nextCopper(b));
    }

    /** Stage of a copper-family block (0..2), or -1. */
    public static int copperStage(int id) {
        if (id == Block.COPPER_BLOCK) return 0;
        if (id == Block.EXPOSED_COPPER) return 1;
        if (id == Block.WEATHERED_COPPER) return 2;
        return -1;                               // OXIDIZED_COPPER is terminal
    }

    /** The next (more oxidized) copper block, or the id itself. */
    public static int nextCopper(int id) {
        return switch (id) {
            case Block.COPPER_BLOCK -> Block.EXPOSED_COPPER;
            case Block.EXPOSED_COPPER -> Block.WEATHERED_COPPER;
            case Block.WEATHERED_COPPER -> Block.OXIDIZED_COPPER;
            default -> id;
        };
    }

    /** World hook: track placed/removed lightning rods. */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        int id = w.getBlock(x, y, z);
        long k = key(x, y, z);
        if (id == Block.LIGHTNING_ROD) {
            RODS.add(k);
        } else {
            RODS.remove(k);
        }
    }

    /** Rods currently tracked (QA). */
    public static int trackedRods() {
        return RODS.size();
    }

    /** Clears session state (new world / tests). */
    public static void resetState() {
        RODS.clear();
        simTick = 0;
        lastStrikeSeq = -1;
    }

    /** Test hook: force one oxidation sample round (QA determinism). */
    public static void forceAgeOnce(World w, int x, int y, int z) {
        ageOnce(w, x, y, z, ThreadLocalRandom.current(), 16.0f);
    }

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
