package com.mineclone.qa;

import com.mineclone.Config;
import com.mineclone.world.Block;
import com.mineclone.world.Caves;
import com.mineclone.world.Chunk;
import com.mineclone.world.WorldGen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * WorldGen spec regression suite (generator v9 - the worldgen spec overhaul,
 * v9 = spec 10 stage order: ores before structures/vegetation).
 *
 * Verifies the behaviours required by
 * /home/z/my-project/upload/Minecraft_World_Generation_Specification.md:
 *
 *   a. chunk-order determinism  (spec 11: generate the same chunks in
 *      different orders, compare block data) - chunk (0,0) generated alone
 *      vs after (1,0),(0,1),(-1,-1) vs before them, identical
 *      Arrays.hashCode(blocks) + maxSolidY.
 *   b. diamond bottom-weighting (spec 5.2/5.3) - diamond ore counts per Y
 *      band rise toward the bottom of the v2g-mapped vanilla envelope
 *      (-64..16) over a sample of chunks.
 *   c. emerald biome restriction (spec 5.2) - every emerald ore block sits
 *      in a MOUNTAINS column, and mountain chunks actually produce some.
 *   d. ore host purity (spec 6/13) - the ore stage never writes into a
 *      chunk without stone/deepslate hosts (air/water/bedrock/other blocks
 *      are never replaced), and does place ore into stone.
 *   e. natural ocean water surface level (spec 7 + the engine-wide single
 *      water plane) - exposed natural ocean water sits at exactly ONE
 *      level (Config.SEA_LEVEL, the surface plane; the top water BLOCK is
 *      SEA_LEVEL-1 under a 1-block frozen sheet, SEA_LEVEL-2 under 2),
 *      nothing above it, frozen sheets 1 block (sometimes 2).
 *   f. 3D density proof (spec 3.2) - some mountain columns carry solid
 *      rock ABOVE heightAt() (the ledge/overhang band), which a pure 2D
 *      heightmap could never produce. Logged as [SKIP] when no mountain
 *      region was sampled.
 *   g. badlands gold bonus (spec 5.2/13) - the same ore stage run on two
 *      synthetic stone chunks that differ ONLY in the badlands (mesa)
 *      flag: the mesa chunk yields strictly more gold, and only the mesa
 *      chunk carries gold in the separate high mesa band (vanilla 32..256
 *      via v2g) above what the normal gold envelope could ever reach.
 *   h. ore Y envelopes respected (spec 5.2/13 "ore frequency by Y layer")
 *      - diamond/redstone/lapis/copper/gold/emerald blocks only appear
 *      inside their v2g-mapped envelopes (small documented +vein-size
 *      tolerance for the random-walk vein drift).
 *   i. river water plane (spec 7) - exposed natural water in RIVER
 *      columns sits at the single SEA_LEVEL plane, like the oceans (e).
 *
 * Entry points:
 *  - {@link #runAll(StringBuilder)}: appends "[PASS]/[FAIL] name" lines
 *    to the given log (and stdout), returns false on any failure.
 *  - {@link #main(String[])}: standalone headless runner.
 *
 * Everything is deterministic (fixed seeds, pure generator functions), so
 * the suite has no flaky checks. Runtime is ~8 s, well under the 60 s cap.
 */
public final class WorldGenSpecTests {
    private WorldGenSpecTests() {}

    /** Fixed seeds - the suite is fully deterministic. */
    private static final long DET_SEED = 12648430177L;   // (a)
    private static final long[] ORE_SEEDS = {4242L, 90210L};   // (b)
    private static final long[] SCAN_SEEDS = {4242L, 90210L, 777L};   // (c)(e)(f)

    /** Band-like block ids the 3D overhang layer (and its surface dressing)
     *  can produce above heightAt in mountain columns. Tree/structure blocks
     *  are excluded (mountains plant no trees anyway). */
    private static boolean bandLike(int id) {
        return id == Block.STONE || id == Block.SANDSTONE || id == Block.GRASS
                || id == Block.DIRT || id == Block.SNOW || id == Block.PODZOL
                || id == Block.COARSE_DIRT;
    }

    private static boolean isMetalOre(int id) {
        return id == Block.COAL_ORE || id == Block.DEEPSLATE_COAL_ORE
                || id == Block.COPPER_ORE || id == Block.DEEPSLATE_COPPER_ORE
                || id == Block.IRON_ORE || id == Block.DEEPSLATE_IRON_ORE
                || id == Block.GOLD_ORE || id == Block.DEEPSLATE_GOLD_ORE
                || id == Block.REDSTONE_ORE || id == Block.DEEPSLATE_REDSTONE_ORE
                || id == Block.LAPIS_ORE || id == Block.DEEPSLATE_LAPIS_ORE
                || id == Block.DIAMOND_ORE || id == Block.DEEPSLATE_DIAMOND_ORE
                || id == Block.EMERALD_ORE || id == Block.DEEPSLATE_EMERALD_ORE;
    }

    private static boolean isGoldOre(int id) {
        return id == Block.GOLD_ORE || id == Block.DEEPSLATE_GOLD_ORE;
    }

    private static boolean isCopperOre(int id) {
        return id == Block.COPPER_ORE || id == Block.DEEPSLATE_COPPER_ORE;
    }

    private static boolean isLapisOre(int id) {
        return id == Block.LAPIS_ORE || id == Block.DEEPSLATE_LAPIS_ORE;
    }

    private static boolean isRedstoneOre(int id) {
        return id == Block.REDSTONE_ORE || id == Block.DEEPSLATE_REDSTONE_ORE;
    }

    private static boolean isDiamondOre(int id) {
        return id == Block.DIAMOND_ORE || id == Block.DEEPSLATE_DIAMOND_ORE;
    }

    private static boolean isEmeraldOre(int id) {
        return id == Block.EMERALD_ORE || id == Block.DEEPSLATE_EMERALD_ORE;
    }

    // ---- harness ------------------------------------------------------------

    private static StringBuilder log;
    private static int fails;

    /** Appends one "[PASS]/[FAIL] name" line to the log (and stdout). */
    private static void ok(String name, boolean cond) {
        String line = (cond ? "[PASS] " : "[FAIL] ") + name;
        if (log != null) log.append(line).append('\n');
        System.out.println(line);
        if (!cond) fails++;
    }

    /** Runs every worldgen spec check; false when any of them failed. */
    public static boolean runAll(StringBuilder out) {
        log = out;
        fails = 0;
        try {
            testChunkOrderDeterminism();
            testDiamondBottomWeighted();
            testEmeraldAndOverhangs();     // (c) + (f) share the mountain scan
            testOreHostPurity();
            testOceanWaterSurface();
            testBadlandsGoldBonus();       // (g) spec 13 badlands gold bonus
            testOreYEnvelopes();           // (h) spec 5.2/13 Y-layer bands
            testRiverWaterPlane();         // (i) spec 7 river plane
        } catch (Throwable t) {
            ok("worldgen spec suite crashed: " + t, false);
        }
        log = null;
        return fails == 0;
    }

    /** Standalone headless runner. */
    public static void main(String[] args) {
        boolean good = runAll(new StringBuilder());
        System.out.println(good ? "WORLDGEN SPEC: all passed"
                : "WORLDGEN SPEC: failures present");
        if (!good) System.exit(1);
    }

    // ---- (a) chunk-order determinism ---------------------------------------

    private static void testChunkOrderDeterminism() {
        WorldGen gA = new WorldGen(DET_SEED);
        Chunk alone = new Chunk(0, 0);
        gA.generate(alone);
        alone.recomputeMaxSolidY();
        int hashA = Arrays.hashCode(alone.blocks);
        int topA = alone.maxSolidY;

        // same seed, target generated LAST after three neighbours
        WorldGen gB = new WorldGen(DET_SEED);
        for (int[] n : new int[][] {{1, 0}, {0, 1}, {-1, -1}}) {
            Chunk nb = new Chunk(n[0], n[1]);
            gB.generate(nb);
            nb.recomputeMaxSolidY();
        }
        Chunk after = new Chunk(0, 0);
        gB.generate(after);
        after.recomputeMaxSolidY();

        // same seed, target generated FIRST, neighbours after it
        WorldGen gC = new WorldGen(DET_SEED);
        Chunk before = new Chunk(0, 0);
        gC.generate(before);
        before.recomputeMaxSolidY();
        for (int[] n : new int[][] {{1, 0}, {0, 1}, {-1, -1}}) {
            Chunk nb = new Chunk(n[0], n[1]);
            gC.generate(nb);
            nb.recomputeMaxSolidY();
        }

        int hashB = Arrays.hashCode(after.blocks);
        int hashC = Arrays.hashCode(before.blocks);
        ok("chunk-order determinism (seed " + DET_SEED + ": chunk (0,0) hash "
                        + hashA + " / maxSolidY " + topA + " identical in 3 orders)",
                hashA == hashB && hashB == hashC
                        && after.maxSolidY == topA && before.maxSolidY == topA);
    }

    // ---- (b) diamond bottom-weighting --------------------------------------

    private static void testDiamondBottomWeighted() {
        // v2g-mapped vanilla envelope -64..16, split at the mid band
        int lo = Caves.v2g(-64);
        int hi = Caves.v2g(16);
        int mid = (lo + hi) / 2;
        long deep = 0, upper = 0;
        int chunks = 0;
        for (long s : ORE_SEEDS) {
            WorldGen g = new WorldGen(s);
            for (int cz = -2; cz <= 1; cz++) {
                for (int cx = -2; cx <= 1; cx++) {
                    Chunk c = new Chunk(cx, cz);
                    g.generate(c);
                    chunks++;
                    for (int y = lo; y <= hi; y++) {
                        for (int lz = 0; lz < Chunk.SIZE; lz++) {
                            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                                int id = c.get(lx, y, lz);
                                if (id != Block.DIAMOND_ORE
                                        && id != Block.DEEPSLATE_DIAMOND_ORE) {
                                    continue;
                                }
                                if (y <= mid) deep++;
                                else upper++;
                            }
                        }
                    }
                }
            }
        }
        ok("diamond bottom-weighted (y " + lo + ".." + mid + " deep=" + deep
                        + " > y " + (mid + 1) + ".." + hi + " upper=" + upper
                        + " across " + chunks + " chunks)",
                deep > upper && deep + upper > 0);
    }

    // ---- (c) emerald restriction + (f) 3D overhang proof --------------------

    /** One discovered chunk + a counter of wanted-biome columns inside it. */
    private static final class Found {
        final int cx, cz, hits;
        Found(int cx, int cz, int hits) { this.cx = cx; this.cz = cz; this.hits = hits; }
    }

    /** Finds up to maxFind distinct chunks whose 3x3 column block (step 16)
     *  is dominantly of a wanted biome. Deterministic per seed. The scan
     *  range is a parameter: mountains sit close to the inland spawn anchor,
     *  oceans can be several thousand blocks out. */
    private static List<Found> findBiomeChunks(WorldGen g, WorldGen.Biome want,
                                               int maxFind, int range) {
        List<Found> out = new ArrayList<>();
        LinkedHashSet<Long> seen = new LinkedHashSet<>();
        for (int z = -range; z <= range && out.size() < maxFind; z += 128) {
            for (int x = -range; x <= range && out.size() < maxFind; x += 128) {
                if (g.biomeAt(x, z) != want) continue;
                // density check: >= 6 of 9 columns in the 3x3 block match
                int hits = 0;
                int bx = (x >> 4) << 4, bz = (z >> 4) << 4;
                for (int dz = -16; dz <= 16; dz += 16) {
                    for (int dx = -16; dx <= 16; dx += 16) {
                        if (g.biomeAt(bx + dx, bz + dz) == want) hits++;
                    }
                }
                if (hits < 6) continue;
                long key = ((long) (bx >> 4) << 32) | ((bz >> 4) & 0xFFFFFFFFL);
                if (seen.add(key)) out.add(new Found(bx >> 4, bz >> 4, hits));
            }
        }
        return out;
    }

    private static void testEmeraldAndOverhangs() {
        int emeralds = 0, offenders = 0;
        int bandCols = 0;
        List<Found> mountains = new ArrayList<>();
        for (long s : SCAN_SEEDS) {
            WorldGen g = new WorldGen(s);
            for (Found f : findBiomeChunks(g, WorldGen.Biome.MOUNTAINS, 3, 1280)) {
                mountains.add(f);
                Chunk c = new Chunk(f.cx, f.cz);
                g.generate(c);
                c.recomputeMaxSolidY();
                for (int y = 1; y <= c.maxSolidY; y++) {
                    for (int lz = 0; lz < Chunk.SIZE; lz++) {
                        for (int lx = 0; lx < Chunk.SIZE; lx++) {
                            int id = c.get(lx, y, lz);
                            if (id == Block.EMERALD_ORE
                                    || id == Block.DEEPSLATE_EMERALD_ORE) {
                                emeralds++;
                                int wx = c.worldX + lx, wz = c.worldZ + lz;
                                if (g.biomeAt(wx, wz) != WorldGen.Biome.MOUNTAINS) {
                                    offenders++;
                                }
                            }
                        }
                    }
                }
                // (f): columns with solid rock ABOVE the heightmap surface
                for (int lz = 0; lz < Chunk.SIZE; lz++) {
                    for (int lx = 0; lx < Chunk.SIZE; lx++) {
                        int wx = c.worldX + lx, wz = c.worldZ + lz;
                        if (g.biomeAt(wx, wz) != WorldGen.Biome.MOUNTAINS) continue;
                        int h = g.heightAt(wx, wz);
                        for (int y = h + 1; y <= h + 10 /* WorldGen.OVERHANG_CAP */
                                && y < Chunk.HEIGHT; y++) {
                            if (bandLike(c.get(lx, y, lz))) { bandCols++; break; }
                        }
                    }
                }
            }
        }
        // (c): every emerald in a MOUNTAINS column; when enough mountain
        // chunks were sampled the check must also be non-vacuous
        boolean nonVacuous = mountains.size() < 4 || emeralds > 0;
        ok("emerald only in MOUNTAINS (" + emeralds + " found, " + offenders
                        + " offenders, " + mountains.size() + " mountain chunks)",
                offenders == 0 && nonVacuous);

        // (f): the 3D density layer must actually place rock above heightAt
        if (mountains.isEmpty()) {
            String line = "[SKIP] 3D overhang proof (no mountain region sampled)";
            if (log != null) log.append(line).append('\n');
            System.out.println(line);
        } else {
            ok("3D overhang proof (" + bandCols + " mountain columns carry "
                            + "solid rock above heightAt, band cap 10)",
                    bandCols > 0);
        }
    }

    // ---- (g) badlands gold bonus ---------------------------------------------

    /** Fills y 1..topFill of the chunk with STONE (the ore stage's host). */
    private static void fillStone(Chunk c, int topFill) {
        for (int y = 1; y <= topFill; y++) {
            for (int lz = 0; lz < Chunk.SIZE; lz++) {
                for (int lx = 0; lx < Chunk.SIZE; lx++) {
                    c.blocks[Chunk.index(lx, y, lz)] = (short) Block.STONE;
                }
            }
        }
    }

    private static int countOre(Chunk c, int topY, java.util.function.IntPredicate p) {
        int n = 0;
        for (int y = 1; y <= topY; y++) {
            for (int lz = 0; lz < Chunk.SIZE; lz++) {
                for (int lx = 0; lx < Chunk.SIZE; lx++) {
                    if (p.test(c.get(lx, y, lz))) n++;
                }
            }
        }
        return n;
    }

    /**
     * Spec 13: "Verify Badlands gold abundance is higher than the normal
     * profile". Two identical synthetic stone chunks, same seed + coords,
     * run through the real ore stage; they differ ONLY in the badlands
     * (mesa) column flag that gates the extra gold_badlands feature. The
     * mesa chunk must end up with strictly more gold, and only the mesa
     * chunk can carry gold in the separate high mesa band (the normal gold
     * envelope tops out at v2g(32) + vein walk, below y 90).*/
    private static void testBadlandsGoldBonus() {
        WorldGen g = new WorldGen(ORE_SEEDS[0]);
        final int W = Chunk.SIZE;
        final int topFill = 250;      // covers the mesa gold band (73..241)
        int[] trueTop = new int[W * W];
        java.util.Arrays.fill(trueTop, Chunk.HEIGHT - 1);
        WorldGen.Biome[] biomes = new WorldGen.Biome[W * W];
        java.util.Arrays.fill(biomes, WorldGen.Biome.PLAINS);
        boolean[] mesaOff = new boolean[W * W];
        boolean[] mesaOn = new boolean[W * W];
        java.util.Arrays.fill(mesaOn, true);

        Chunk plain = new Chunk(5, 7);
        fillStone(plain, topFill);
        g.qaRunOreStage(plain, plain.blocks, trueTop, biomes, mesaOff);
        int goldNormal = countOre(plain, topFill, WorldGenSpecTests::isGoldOre);
        // count only cells ABOVE the normal envelope's reach for the band check
        int plainAbove90 = 0;
        for (int y = 90; y <= topFill; y++) {
            for (int lz = 0; lz < W; lz++) {
                for (int lx = 0; lx < W; lx++) {
                    if (isGoldOre(plain.get(lx, y, lz))) plainAbove90++;
                }
            }
        }

        Chunk mesa = new Chunk(5, 7);
        fillStone(mesa, topFill);
        g.qaRunOreStage(mesa, mesa.blocks, trueTop, biomes, mesaOn);
        int goldMesa = countOre(mesa, topFill, WorldGenSpecTests::isGoldOre);
        int mesaAbove90 = 0;
        for (int y = 90; y <= topFill; y++) {
            for (int lz = 0; lz < W; lz++) {
                for (int lx = 0; lx < W; lx++) {
                    if (isGoldOre(mesa.get(lx, y, lz))) mesaAbove90++;
                }
            }
        }
        ok("badlands gold bonus (mesa " + goldMesa + " vs normal " + goldNormal
                        + " gold blocks; above y90 mesa " + mesaAbove90 + " vs "
                        + plainAbove90 + ")",
                goldMesa > goldNormal && goldNormal > 0
                        && mesaAbove90 > 0 && plainAbove90 == 0);
    }

    // ---- (h) ore Y envelopes (spec 5.2 table mapped via v2g) ----------------

    /**
     * Spec 13: ore frequency by Y layer must stay inside the ore's band.
     * Every envelope below is the vanilla table row mapped through
     * Caves.v2g (the engine's single vanilla->game conversion), plus a
     * small documented tolerance for the random-walk vein drift: a vein
     * seeded at the band edge can step up to veinSize cells outward, so
     * the per-BLOCK check allows +- veinSize. Still meaningful: diamond
     * must never appear above y 65 (sea is 96), lapis above 104, etc.*/
    private static void testOreYEnvelopes() {
        final int dMax = Caves.v2g(16) + 4;      // diamond: -64..16, vein 4
        final int rMax = Caves.v2g(15) + 8;      // redstone: -64..15, vein 8
        final int lMax = Caves.v2g(64) + 7;      // lapis: -64..64, vein 7
        final int cMin = Caves.v2g(-16) - 20;    // copper: -16..112, vein 20
        final int cMax = Caves.v2g(112) + 20;
        final int gMax = Caves.v2g(256) + 9;     // gold: plain -64..32 +
                                                 // badlands 32..256, vein 9
        final int eMin = Caves.v2g(-16) - 1;     // emerald: -16..320, vein 1
        final int eMax = Caves.v2g(320) + 1;

        int dOff = 0, rOff = 0, lOff = 0, cOff = 0, gOff = 0, eOff = 0;
        int seen = 0;
        for (long s : ORE_SEEDS) {
            WorldGen g = new WorldGen(s);
            for (int cz = -2; cz <= 1; cz++) {
                for (int cx = -2; cx <= 1; cx++) {
                    Chunk c = new Chunk(cx, cz);
                    g.generate(c);
                    c.recomputeMaxSolidY();
                    int top = Math.min(300, c.maxSolidY);
                    for (int y = 1; y <= top; y++) {
                        for (int lz = 0; lz < Chunk.SIZE; lz++) {
                            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                                int id = c.get(lx, y, lz);
                                if (isDiamondOre(id)) {
                                    seen |= 1;
                                    if (y > dMax) dOff++;
                                } else if (isRedstoneOre(id)) {
                                    seen |= 2;
                                    if (y > rMax) rOff++;
                                } else if (isLapisOre(id)) {
                                    seen |= 4;
                                    if (y > lMax) lOff++;
                                } else if (isCopperOre(id)) {
                                    seen |= 8;
                                    if (y < cMin || y > cMax) cOff++;
                                } else if (isGoldOre(id)) {
                                    seen |= 16;
                                    if (y > gMax) gOff++;
                                } else if (isEmeraldOre(id)) {
                                    seen |= 32;
                                    if (y < eMin || y > eMax) eOff++;
                                }
                            }
                        }
                    }
                }
            }
        }
        // bounds dMax 65 / rMax 68 / lMax 104 / copper 17..153 / gold 250 /
        // emerald 36..290 vs the sea surface at 96
        ok("ore Y envelopes (diamond<=" + dMax + " redstone<=" + rMax
                        + " lapis<=" + lMax + " copper " + cMin + ".." + cMax
                        + " gold<=" + gMax + " emerald " + eMin + ".." + eMax
                        + "; offenders d/r/l/c/g/e " + dOff + "/" + rOff + "/"
                        + lOff + "/" + cOff + "/" + gOff + "/" + eOff
                        + ", ore types seen " + seen + ")",
                dOff + rOff + lOff + cOff + gOff + eOff == 0
                        && (seen & 31) == 31);   // deep ores seen (emerald optional)
    }

    // ---- (i) river water plane (spec 7) --------------------------------------

    private static void testRiverWaterPlane() {
        final int sea = Config.SEA_LEVEL;
        int riverCols = 0, exposed = 0, skipped = 0, offenders = 0;
        String first = null;
        for (long s : SCAN_SEEDS) {
            WorldGen g = new WorldGen(s);
            // one river chunk per seed: first RIVER-biome column on the scan
            Found river = null;
            outer:
            for (int z = -3200; z <= 3200; z += 128) {
                for (int x = -3200; x <= 3200; x += 128) {
                    if (g.biomeAt(x, z) == WorldGen.Biome.RIVER) {
                        river = new Found((x >> 4) << 4, (z >> 4) << 4, 0);
                        break outer;
                    }
                }
            }
            if (river == null) continue;
            Chunk c = new Chunk(river.cx >> 4, river.cz >> 4);
            g.generate(c);
            c.recomputeMaxSolidY();
            for (int lz = 0; lz < Chunk.SIZE; lz++) {
                for (int lx = 0; lx < Chunk.SIZE; lx++) {
                    int wx = c.worldX + lx, wz = c.worldZ + lz;
                    if (g.biomeAt(wx, wz) != WorldGen.Biome.RIVER) continue;
                    // man-made cells reshape river-bank columns (village paths)
                    boolean manMade = false;
                    for (int y = sea - 8; y <= sea + 6 && !manMade
                            && y < Chunk.HEIGHT; y++) {
                        int id = c.get(lx, y, lz);
                        manMade = id == Block.PLANKS || id == Block.LOG
                                || id == Block.CHEST;
                    }
                    if (manMade) { skipped++; continue; }
                    int topWater = -1;
                    for (int y = Math.min(c.maxSolidY + 1, Chunk.HEIGHT - 1);
                            y > 1; y--) {
                        if (c.get(lx, y, lz) == Block.WATER) { topWater = y; break; }
                    }
                    if (topWater <= 0) continue;
                    riverCols++;
                    if (c.get(lx, topWater + 1, lz) == Block.AIR) {
                        exposed++;
                        if (topWater != sea) {
                            offenders++;
                            if (first == null) {
                                first = "river topWater=" + topWater + " ("
                                        + wx + "," + wz + ")";
                            }
                        }
                    }
                }
            }
        }
        boolean nonVacuous = exposed > 0;
        ok("river water plane (" + exposed + " exposed river cells @SEA_LEVEL "
                        + sea + " of " + riverCols + " wet columns, skipped "
                        + skipped + ", offenders " + offenders
                        + (first != null ? " [" + first + "]" : "") + ")",
                offenders == 0 && nonVacuous);
    }

    // ---- (d) ore host purity ------------------------------------------------

    private static void testOreHostPurity() {
        WorldGen g = new WorldGen(60613L);
        final int W = Chunk.SIZE, H = Chunk.HEIGHT;

        // 1) a chunk with NO stone/deepslate hosts: the ore stage must not
        //    write a single block (air/water/bedrock/decor are never replaced)
        Chunk empty = new Chunk(5, 7);
        short[] before = new short[Chunk.VOL];
        for (int y = 0; y < 60; y++) {
            for (int lz = 0; lz < W; lz++) {
                for (int lx = 0; lx < W; lx++) {
                    int id;
                    if (y == 0) id = Block.BEDROCK;
                    else switch ((lx + lz + y) % 5) {
                        case 0:  id = Block.AIR; break;
                        case 1:  id = Block.WATER; break;
                        case 2:  id = Block.DIRT; break;
                        case 3:  id = Block.GRASS; break;
                        default: id = Block.COBBLE; break;
                    }
                    empty.blocks[Chunk.index(lx, y, lz)] = (short) id;
                }
            }
        }
        System.arraycopy(empty.blocks, 0, before, 0, Chunk.VOL);
        runOreStage(g, empty);
        ok("ore host purity (0 of " + Chunk.VOL + " cells changed in a "
                        + "stone-free chunk: air/water/bedrock safe)",
                Arrays.equals(before, empty.blocks));

        // 2) the same stage DOES place ore into a stone chunk (not vacuous)
        Chunk stone = new Chunk(5, 7);
        for (int y = 1; y < 90; y++) {
            for (int lz = 0; lz < W; lz++) {
                for (int lx = 0; lx < W; lx++) {
                    stone.blocks[Chunk.index(lx, y, lz)] = (short) Block.STONE;
                }
            }
        }
        runOreStage(g, stone);
        int ores = 0;
        for (int y = 1; y < 90; y++) {
            for (int lz = 0; lz < W; lz++) {
                for (int lx = 0; lx < W; lx++) {
                    if (isMetalOre(stone.get(lx, y, lz))) ores++;
                }
            }
        }
        ok("ore host purity (stone chunk receives ore: " + ores + " metal "
                        + "ore blocks placed)", ores > 0);
    }

    /** Runs just the ore stage on a prepared chunk (same code path as the
     *  real pipeline uses after carving). */
    private static void runOreStage(WorldGen g, Chunk c) {
        int n = Chunk.SIZE * Chunk.SIZE;
        int[] trueTop = new int[n];
        WorldGen.Biome[] biomes = new WorldGen.Biome[n];
        boolean[] mesa = new boolean[n];
        Arrays.fill(trueTop, 60);
        Arrays.fill(biomes, WorldGen.Biome.PLAINS);
        g.qaRunOreStage(c, c.blocks, trueTop, biomes, mesa);
    }

    // ---- (e) natural ocean water surface level ------------------------------

    private static void testOceanWaterSurface() {
        final int sea = Config.SEA_LEVEL;
        int oceanCols = 0, frozenCols = 0, sheets1 = 0, sheets2 = 0;
        int exposedAtPlane = 0, icebergs = 0, offenders = 0, skipped = 0;
        String firstOffender = null;

        for (long s : SCAN_SEEDS) {
            WorldGen g = new WorldGen(s);
            // one open + one frozen ocean chunk per seed (frozen may not
            // exist within range on every seed - the sheet checks are
            // conditional, the plane checks are not)
            Found open = null, frozen = null;
            outer:
            for (int z = -3200; z <= 3200; z += 128) {
                for (int x = -3200; x <= 3200; x += 128) {
                    WorldGen.Biome b = g.biomeAt(x, z);
                    if (b != WorldGen.Biome.OCEAN && b != WorldGen.Biome.DEEP_OCEAN) {
                        continue;
                    }
                    Found cand = new Found((x >> 4) << 4, (z >> 4) << 4, 0);
                    boolean cold = g.temperature(x, z) < -0.15f;
                    if (cold && frozen == null) frozen = cand;
                    if (!cold && open == null) open = cand;
                    if (open != null && frozen != null) break outer;
                }
            }
            for (Found f : new Found[] {open, frozen}) {
                if (f == null) continue;
                Chunk c = new Chunk(f.cx >> 4, f.cz >> 4);
                g.generate(c);
                c.recomputeMaxSolidY();
                for (int lz = 0; lz < Chunk.SIZE; lz++) {
                    for (int lx = 0; lx < Chunk.SIZE; lx++) {
                        int wx = c.worldX + lx, wz = c.worldZ + lz;
                        WorldGen.Biome biome = g.biomeAt(wx, wz);
                        if (biome != WorldGen.Biome.OCEAN
                                && biome != WorldGen.Biome.DEEP_OCEAN) continue;
                        oceanCols++;

                        // man-made cells in the water band (shipwreck hulls)
                        // reshape individual columns - not natural sea, skip
                        boolean manMade = false;
                        for (int y = sea - 8; y <= sea + 6 && !manMade
                                && y < Chunk.HEIGHT; y++) {
                            int id = c.get(lx, y, lz);
                            manMade = id == Block.PLANKS || id == Block.LOG
                                    || id == Block.CHEST;
                        }
                        if (manMade) { skipped++; continue; }

                        // frozen? count the ice sheet cells from the sea
                        // plane downward (icebergs stack higher than 2)
                        int ice = 0;
                        for (int y = sea; y >= sea - 6 && y > 0; y--) {
                            int id = c.get(lx, y, lz);
                            if (id == Block.PACKED_ICE || id == Block.BLUE_ICE) ice++;
                            else break;
                        }

                        // topmost natural water block in the column
                        int topWater = -1;
                        for (int y = Math.min(c.maxSolidY + 1, Chunk.HEIGHT - 1);
                                y > 1; y--) {
                            if (c.get(lx, y, lz) == Block.WATER) { topWater = y; break; }
                        }
                        boolean exposed = topWater > 0
                                && c.get(lx, topWater + 1, lz) == Block.AIR;

                        if (ice >= 3) {          // iceberg column
                            icebergs++;
                            if (exposed) {
                                offenders++;
                                if (firstOffender == null) {
                                    firstOffender = "iceberg exposure (" + wx + ","
                                            + topWater + "," + wz + ")";
                                }
                            }
                            continue;
                        }
                        if (ice > 0) {           // frozen sheet: 1 (sometimes 2)
                            frozenCols++;
                            if (ice == 1) sheets1++;
                            else sheets2++;
                            // the sheet REPLACES the top water cell(s): the
                            // water below it keeps the single global plane,
                            // i.e. the top water block sits exactly one
                            // block (per ice block) below the surface level
                            if (topWater > 0 && topWater != sea - ice) {
                                offenders++;
                                if (firstOffender == null) {
                                    firstOffender = "frozen topWater=" + topWater
                                            + " ice=" + ice + " (" + wx + "," + wz + ")";
                                }
                            }
                            continue;
                        }
                        // unfrozen: the exposed natural water surface sits at
                        // exactly ONE level - SEA_LEVEL - and never above it
                        if (topWater > 0 && (!exposed || topWater != sea)) {
                            offenders++;
                            if (firstOffender == null) {
                                firstOffender = "open topWater=" + topWater
                                        + " (" + wx + "," + topWater + "," + wz + ")";
                            }
                        } else if (exposed) {
                            exposedAtPlane++;
                        }
                    }
                }
            }
        }
        boolean nonVacuous = oceanCols >= 8;
        ok("ocean water surface level (" + exposedAtPlane + " exposed @SEA_LEVEL "
                        + sea + ", frozen sheets 1x/2x " + sheets1 + "/" + sheets2
                        + ", icebergs " + icebergs + ", skipped " + skipped
                        + ", offenders " + offenders
                        + (firstOffender != null ? " [" + firstOffender + "]" : "")
                        + ")",
                offenders == 0 && nonVacuous);
    }
}
