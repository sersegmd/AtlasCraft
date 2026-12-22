package com.mineclone.world;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * R3-C falling blocks (sand / gravel style gravity).
 *
 * Division of labour with the engine (World.java is read-only for this
 * wave): the ENGINE already owns the fall animation - its scheduled-tick
 * rule {@code World.applyFalling} moves SAND/GRAVEL down one cell per tick,
 * sinks them through water and lets them rest on lava or replaceable
 * plants. What the engine does NOT cover is DISCOVERY: a gravity block only
 * starts falling when something schedules a tick on it, and engine-internal
 * moves (fluid drainage, entity edits on the network path) go through
 * {@code setBlockDirect}, which never schedules those support checks.
 *
 * This system is therefore the support-watcher:
 *  - {@link #onNeighborChanged} queues the changed cell and the cell ABOVE
 *    it (the classic "support removed" case) after every block change;
 *  - {@link #tick(World)} pops up to 8 queued positions per sim tick and,
 *    for a gravity block standing on AIR/WATER, hands the cell back to the
 *    engine by scheduling the same tick the engine's own rules use -
 *    one physics implementation, zero duplicate movement.
 *
 * SUSPICIOUS_SAND deliberately does NOT fall (it is an archaeology block,
 * and {@code Block.falls} excludes it). COARSE_DIRT and dirt-family blocks
 * are not gravity blocks either.
 *
 * NOTE (integration): vanilla drops the torch/flower a falling block crushes;
 * the engine's fall replaces such non-solid replaceable cells silently.
 */
public final class FallingBlocks {
    private FallingBlocks() {}

    /** Positions to re-check for gravity (packed), oldest first. */
    private static final ArrayDeque<Long> PENDING = new ArrayDeque<>();
    /** Dedup set for PENDING (a cell is queued at most once). */
    private static final Set<Long> QUEUED = new HashSet<>();
    /** Queue cap: block changes beyond this are dropped (never floods). */
    private static final int MAX_PENDING = 4096;
    /** Positions processed per sim tick. */
    private static final int MAX_PER_TICK = 8;

    /** Called once per world simulation tick. Must stay cheap. */
    public static void tick(World w) {
        int n = Math.min(MAX_PER_TICK, PENDING.size());
        for (int i = 0; i < n; i++) {
            long k = PENDING.poll();
            QUEUED.remove(k);
            int x = unpackX(k), y = unpackY(k), z = unpackZ(k);
            int b = w.getBlock(x, y, z);
            if (!Block.falls(b)) continue;          // block changed meanwhile
            int below = w.getBlock(x, y - 1, z);
            if (below == Block.AIR || Block.isWater(below)) {
                // hand the fall to the engine's scheduled-tick rule
                // (World.applyFalling): one cell per tick, sinks through
                // water, rests on lava, replaces replaceable plants.
                w.scheduleTickPublic(x, y, z, 0);
            }
        }
    }

    /** World hook: the cell (x,y,z) changed - check it and its ceiling. */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        enqueue(x, y, z);          // the cell itself (placed mid-air, etc.)
        enqueue(x, y + 1, z);      // whatever now lost its support
    }

    private static void enqueue(int x, int y, int z) {
        if (PENDING.size() >= MAX_PENDING) return;
        long k = key(x, y, z);
        if (QUEUED.add(k)) {
            PENDING.add(k);
        }
    }

    /** Queue depth (QA). */
    public static int pending() {
        return PENDING.size();
    }

    /** Clears session state (new world / tests). */
    public static void resetState() {
        PENDING.clear();
        QUEUED.clear();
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
