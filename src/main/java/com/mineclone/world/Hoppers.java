package com.mineclone.world;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * R3-C hopper item transfer. Vanilla behaviour at a compact budget:
 *
 *  - every live HOPPER block runs one transfer round every 8 sim ticks
 *    (vanilla cooldown), at most 4 hoppers per sim tick (round robin);
 *  - PUSH first, then PULL (vanilla order): push one item from the hopper's
 *    5-slot buffer into the container BELOW, then pull one item from the
 *    container ABOVE into the first fitting buffer slot;
 *  - containers: chests/shulker boxes/ender chests (27-slot arrays in
 *    World.chests), other hoppers (their own buffer) and furnaces/smokers
 *    (input on push, output on pull via World.FurnaceState);
 *  - the ender chest uses ONE SHARED inventory everywhere (vanilla rule) -
 *    a dedicated reserved key in World.chests that no real block position
 *    can collide with (y bits 0xFFF never occurs: the world is 356 high).
 *
 * The buffer lives in World.chests (keyed by the hopper's packed position,
 * first 5 slots used) so saves/network code that already serializes that
 * map keeps working without any engine change.
 *
 * NOTE (integration): Game should open the hopper GUI like a chest
 * (openChestAt on right-click); hopper CLICK audio is Game-side and skipped.
 */
public final class Hoppers {
    private Hoppers() {}

    /** Packed positions of live HOPPER blocks. */
    private static final Set<Long> LIVE = new HashSet<>();
    /** Round-robin rotation of LIVE (up to 4 hoppers stepped per tick). */
    private static final ArrayDeque<Long> ROTATION = new ArrayDeque<>();

    /** Sim ticks between two transfer rounds of one hopper. */
    public static final int TRANSFER_INTERVAL = 8;
    /** Hoppers processed per sim tick (budget). */
    private static final int MAX_PER_TICK = 4;
    /** Buffer slot count (vanilla hopper). */
    public static final int BUFFER_SLOTS = 5;

    private static long simTick = 0;

    /**
     * Reserved World.chests key of the shared ender-chest inventory. Every
     * ender chest in every dimension reads/writes this one array (vanilla).
     */
    public static final long ENDER_CHEST_KEY =
            World.packPos(0, -1, 0);   // y never legal for a real container

    /** Called once per world simulation tick. Must stay cheap. */
    public static void tick(World w) {
        simTick++;
        if (simTick % TRANSFER_INTERVAL != 0 || ROTATION.isEmpty()) return;

        int n = Math.min(MAX_PER_TICK, ROTATION.size());
        for (int i = 0; i < n; i++) {
            Long k = ROTATION.poll();
            ROTATION.add(k);                    // rotate for the next round
            int x = unpackX(k), y = unpackY(k), z = unpackZ(k);
            if (w.getBlock(x, y, z) != Block.HOPPER) {
                // stale (block broken): drop from rotation + clear buffer
                LIVE.remove(k);
                w.chests.remove(k);
                continue;
            }
            if (push(w, x, y, z)) continue;     // push first (vanilla order)
            pull(w, x, y, z);
        }
    }

    // ---- one transfer round ---------------------------------------------------

    /** Push one item down into the container below. True when it moved. */
    private static boolean push(World w, int x, int y, int z) {
        com.mineclone.inventory.ItemStack[] buf = buffer(w, x, y, z);
        int from = firstOccupied(buf, BUFFER_SLOTS);
        if (from < 0) return false;
        int below = w.getBlock(x, y - 1, z);
        if (isChestLike(below)) {
            com.mineclone.inventory.ItemStack[] dst = containerSlots(w, x, y - 1, z);
            if (moveOne(buf, from, dst, 0, dst.length)) return true;
        } else if (below == Block.HOPPER) {
            com.mineclone.inventory.ItemStack[] dst = buffer(w, x, y - 1, z);
            if (moveOne(buf, from, dst, 0, BUFFER_SLOTS)) return true;
        } else if (below == Block.FURNACE || below == Block.FURNACE_LIT
                || below == Block.SMOKER) {
            World.FurnaceState fs = w.furnaceAt(x, y - 1, z);
            if (insertIntoFurnace(fs, buf, from)) {
                return true;
            }
        }
        return false;
    }

    /** Pull one item up from the container above. True when it moved. */
    private static boolean pull(World w, int x, int y, int z) {
        com.mineclone.inventory.ItemStack[] buf = buffer(w, x, y, z);
        int into = firstEmptyOrFitting(buf, BUFFER_SLOTS);
        if (into < 0) return false;
        int above = w.getBlock(x, y + 1, z);
        if (isChestLike(above)) {
            com.mineclone.inventory.ItemStack[] src = containerSlots(w, x, y + 1, z);
            int from = firstOccupied(src, src.length);
            if (moveInto(src, from, buf, into)) return true;
        } else if (above == Block.HOPPER) {
            com.mineclone.inventory.ItemStack[] src = buffer(w, x, y + 1, z);
            int from = firstOccupied(src, BUFFER_SLOTS);
            if (moveInto(src, from, buf, into)) return true;
        } else if (above == Block.FURNACE || above == Block.FURNACE_LIT
                || above == Block.SMOKER) {
            // hoppers above a furnace pull the SMELTED output (vanilla)
            World.FurnaceState fs = w.furnaceAt(x, y + 1, z);
            if (fs.output.isEmpty()) return false;
            com.mineclone.inventory.ItemStack slot = buf[into];
            if (slot.isEmpty()) {
                buf[into] = new com.mineclone.inventory.ItemStack(
                        fs.output.id, 1, fs.output.dmg);
            } else if (slot.id == fs.output.id && slot.count < 64) {
                buf[into] = new com.mineclone.inventory.ItemStack(slot.id,
                        slot.count + 1, slot.dmg);
            } else {
                return false;
            }
            fs.output = fs.output.count > 1
                    ? new com.mineclone.inventory.ItemStack(fs.output.id,
                            fs.output.count - 1, fs.output.dmg)
                    : com.mineclone.inventory.ItemStack.EMPTY;
            return true;
        }
        return false;
    }

    // ---- container helpers ----------------------------------------------------

    /** Chest / shulker box / ender chest (all backed by World.chests arrays). */
    static boolean isChestLike(int id) {
        return id == Block.CHEST || id == Block.SHULKER_BOX
                || id == Block.ENDER_CHEST;
    }

    /**
     * The 27-slot backing array of a chest-like container. The ender chest
     * resolves to the SHARED inventory (ENDER_CHEST_KEY), everything else
     * uses its own packed position.
     */
    private static com.mineclone.inventory.ItemStack[] containerSlots(
            World w, int x, int y, int z) {
        long key = w.getBlock(x, y, z) == Block.ENDER_CHEST
                ? ENDER_CHEST_KEY : World.packPos(x, y, z);
        return w.chests.computeIfAbsent(key, k -> freshSlots(27));
    }

    /** The 5-slot hopper buffer (World.chests entry for the hopper's position). */
    private static com.mineclone.inventory.ItemStack[] buffer(World w, int x, int y, int z) {
        return w.chests.computeIfAbsent(World.packPos(x, y, z),
                k -> freshSlots(BUFFER_SLOTS));
    }

    /** QA hook: direct access to a hopper's buffer. */
    public static com.mineclone.inventory.ItemStack[] bufferForTest(
            World w, int x, int y, int z) {
        return buffer(w, x, y, z);
    }

    /** QA hook: the container array a hopper would read/write at a position. */
    public static com.mineclone.inventory.ItemStack[] containerForTest(
            World w, int x, int y, int z) {
        return containerSlots(w, x, y, z);
    }

    private static com.mineclone.inventory.ItemStack[] freshSlots(int n) {
        com.mineclone.inventory.ItemStack[] s = new com.mineclone.inventory.ItemStack[n];
        java.util.Arrays.fill(s, com.mineclone.inventory.ItemStack.EMPTY);
        return s;
    }

    /**
     * Furnace push: smeltable input first (vanilla hopper-into-furnace-top
     * rule), fuel as the fallback slot. One item per call; the hopper buffer
     * slot is decremented on success.
     */
    private static boolean insertIntoFurnace(World.FurnaceState fs,
                                             com.mineclone.inventory.ItemStack[] buf,
                                             int from) {
        com.mineclone.inventory.ItemStack item = buf[from];
        boolean ok = insertStack(fs.input, item, nv -> fs.input = nv)
                || insertStack(fs.fuel, item, nv -> fs.fuel = nv);
        if (!ok) return false;
        buf[from] = item.count > 1
                ? new com.mineclone.inventory.ItemStack(item.id, item.count - 1, item.dmg)
                : com.mineclone.inventory.ItemStack.EMPTY;
        return true;
    }

    /** Moves one item onto a furnace slot via its setter; false when full. */
    private static boolean insertStack(com.mineclone.inventory.ItemStack cur,
                                       com.mineclone.inventory.ItemStack item,
                                       java.util.function.Consumer<com.mineclone.inventory.ItemStack> set) {
        if (cur.isEmpty()) {
            set.accept(new com.mineclone.inventory.ItemStack(item.id, 1, item.dmg));
            return true;
        }
        if (cur.id == item.id && cur.count < 64) {
            set.accept(new com.mineclone.inventory.ItemStack(cur.id, cur.count + 1, cur.dmg));
            return true;
        }
        return false;
    }

    /** First slot with content in [0..limit), or -1. */
    private static int firstOccupied(com.mineclone.inventory.ItemStack[] slots, int limit) {
        for (int i = 0; i < limit && i < slots.length; i++) {
            if (!slots[i].isEmpty()) return i;
        }
        return -1;
    }

    /** First EMPTY slot in [0..limit), or -1. */
    private static int firstEmptyOrFitting(com.mineclone.inventory.ItemStack[] slots, int limit) {
        for (int i = 0; i < limit && i < slots.length; i++) {
            if (slots[i].isEmpty()) return i;
        }
        return -1;
    }

    /**
     * Moves ONE item from src[from] into the first fitting dst slot in
     * [lo..hi) (empty, or same id below 64). {@code from} may be -1 (no
     * source item) - the call then fails.
     */
    private static boolean moveOne(com.mineclone.inventory.ItemStack[] src, int from,
                                   com.mineclone.inventory.ItemStack[] dst, int lo, int hi) {
        if (from < 0 || from >= src.length) return false;
        com.mineclone.inventory.ItemStack item = src[from];
        if (item.isEmpty()) return false;
        for (int i = lo; i < hi && i < dst.length; i++) {
            if (moveInto(src, from, dst, i)) return true;
        }
        return false;
    }

    /** Moves one item from src[from] onto dst[slot]; false when it cannot fit. */
    private static boolean moveInto(com.mineclone.inventory.ItemStack[] src, int from,
                                    com.mineclone.inventory.ItemStack[] dst, int slot) {
        if (from < 0 || from >= src.length || slot < 0 || slot >= dst.length) return false;
        com.mineclone.inventory.ItemStack item = src[from];
        if (item.isEmpty()) return false;
        com.mineclone.inventory.ItemStack s = dst[slot];
        if (s.isEmpty()) {
            dst[slot] = new com.mineclone.inventory.ItemStack(item.id, 1, item.dmg);
        } else if (s.id == item.id && s.count < 64) {
            dst[slot] = new com.mineclone.inventory.ItemStack(s.id, s.count + 1, s.dmg);
        } else {
            return false;
        }
        src[from] = item.count > 1
                ? new com.mineclone.inventory.ItemStack(item.id, item.count - 1, item.dmg)
                : com.mineclone.inventory.ItemStack.EMPTY;
        return true;
    }

    // ---- registration --------------------------------------------------------

    /** World hook: a block changed - register/unregister the hopper. */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        int id = w.getBlock(x, y, z);
        long k = World.packPos(x, y, z);
        if (id == Block.HOPPER) {
            if (LIVE.add(k)) {
                ROTATION.add(k);
            }
        } else {
            if (LIVE.remove(k)) {
                ROTATION.remove(k);
                w.chests.remove(k);             // broken hopper: buffer drops
            }
        }
    }

    /** Hoppers currently live (QA). */
    public static int liveHoppers() {
        return LIVE.size();
    }

    /** Clears session state (new world / tests). */
    public static void resetState() {
        LIVE.clear();
        ROTATION.clear();
        simTick = 0;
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
