package com.mineclone;

import com.mineclone.entity.Mob;
import com.mineclone.world.Block;
import com.mineclone.world.Chunk;
import com.mineclone.world.World;
import com.mineclone.world.WorldGen;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent C (water) headless regression suite - the four user water rules:
 *
 *   1. ONE water level: every natural generated water block with air above
 *      sits at Y == SEA_LEVEL (96), in every biome, every seed.
 *   2. ONE water surface: adjacent same-level source cells mesh with NO side
 *      quads between them and every exposed source top lies on exactly one
 *      plane (Chunk QA census).
 *   3. Spread 7: one water source reaches exactly 7 blocks along each axis
 *      and stops (level 8 never places).
 *   4. Lava shares the spread: same 7-block reach, same stop rule.
 *   5. Animals swim: a mob dropped into deep water floats and bobs near the
 *      surface instead of sinking to the floor (pig + iron golem).
 *
 * Entry points:
 *  - {@link #runAll()}: runs every check, returns the pass count, throws
 *    AssertionError on the first failure (selftest-harness friendly).
 *  - {@link #main(String[])}: standalone headless runner, prints PASS/FAIL.
 *
 * No GL anywhere: meshes are built with Chunk.buildGeometry (pure CPU) and
 * physics is driven with the public World.tick API (processTicks) exactly
 * like Main's built-in fluid tests.
 */
public final class QaAgentC {
    private QaAgentC() {}

    private static int passed = 0;

    /** One check: increments the pass count or throws AssertionError. */
    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("QaAgentC: " + name);
        passed++;
        System.out.println("[PASS] QaAgentC " + name);
    }

    /** Runs every Agent-C check; returns the number of passed checks. */
    public static int runAll() {
        passed = 0;
        testWaterSpread7();
        testLavaSpread7();
        testUniformSurfaceMesh();
        testWorldGenSeaLevel();
        testMobSwim();
        return passed;
    }

    /** Standalone headless entry (no GL, no game loop). */
    public static void main(String[] args) {
        int n = runAll();
        System.out.println("QaAgentC: ALL PASS (" + n + " checks)");
    }

    // ---- shared helpers -----------------------------------------------------

    /** High arena Y: safely above every generated terrain feature. */
    private static final int ARENA_Y = 260;

    /** Flat stone platform centered on (cx, cz) spanning (2*half+1)^2 cells,
     *  with clear air above. All coordinates stay inside chunk (0, 0). */
    private static int platform(World w, int cx, int cz, int half) {
        int y = ARENA_Y;
        for (int x = cx - half; x <= cx + half; x++) {
            for (int z = cz - half; z <= cz + half; z++) {
                w.setBlock(x, y, z, Block.STONE);
                for (int dy = 1; dy <= 6; dy++) w.setBlock(x, y + dy, z, Block.AIR);
            }
        }
        return y;
    }

    /**
     * Spread-rule assertion for one fluid source at (sx, y, sz): the four
     * axis cells at distance {@code reach} must be wet, at reach+1 dry, and
     * the level-driven (not platform-driven) clamp must keep the far
     * diagonal corner dry too. Runs more ticks afterwards and re-checks so
     * "stops" really means stops.
     */
    private static void assertSpread(World w, int y, int sx, int sz,
                                     boolean lava, int reach, int extraTicks) {
        int[][] axes = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : axes) {
            int wet = w.getBlock(sx + d[0] * reach, y, sz + d[1] * reach);
            check("spread " + (lava ? "lava" : "water") + " reaches "
                            + reach + " blocks out along axis " + d[0] + "," + d[1],
                    lava ? Block.isLava(wet) : Block.isWater(wet));
            int beyond = w.getBlock(sx + d[0] * (reach + 1), y, sz + d[1] * (reach + 1));
            check("spread stops: no " + (lava ? "lava" : "water") + " at "
                            + (reach + 1) + " blocks along axis " + d[0] + "," + d[1],
                    lava ? !Block.isLava(beyond) : !Block.isWater(beyond));
        }
        int corner = w.getBlock(sx + reach, y, sz + reach);
        check("spread is level-driven (far diagonal corner of the arena dry)",
                lava ? !Block.isLava(corner) : !Block.isWater(corner));
        for (int i = 0; i < extraTicks; i++) w.processTicks(256);
        for (int[] d : axes) {
            int beyond = w.getBlock(sx + d[0] * (reach + 1), y, sz + d[1] * (reach + 1));
            check("spread still stopped after more ticks (axis " + d[0] + "," + d[1] + ")",
                    lava ? !Block.isLava(beyond) : !Block.isWater(beyond));
        }
    }

    // ---- 1) water spread: exactly 7, then stops ------------------------------

    private static void testWaterSpread7() {
        World w = new World(4242L);
        w.generateChunk(0, 0);
        int y = platform(w, 7, 7, 7);            // 15x15 platform, chunk-local
        w.setBlock(7, y + 1, 7, Block.WATER);    // one source in the middle
        for (int i = 0; i < 300; i++) w.processTicks(256);
        check("source stays a source", w.getBlock(7, y + 1, 7) == Block.WATER);
        assertSpread(w, y + 1, 7, 7, false, 7, 300);
    }

    // ---- 2) lava spread: same 7, then stops ----------------------------------

    private static void testLavaSpread7() {
        World w = new World(4242L);
        w.generateChunk(0, 0);
        int y = platform(w, 7, 7, 7);
        w.setBlock(7, y + 1, 7, Block.LAVA);     // one lava source
        // lava ticks at 1/6 of the water rate: 7 levels need ~630 sim ticks
        for (int i = 0; i < 800; i++) w.processTicks(256);
        check("lava source stays a source", w.getBlock(7, y + 1, 7) == Block.LAVA);
        assertSpread(w, y + 1, 7, 7, true, 7, 300);
    }

    // ---- 3) one-body surface: no internal walls, one top plane ---------------

    private static void testUniformSurfaceMesh() {
        World w = new World(909L);
        w.generateChunk(0, 0);
        Chunk c = w.getChunk(0, 0);
        // wipe the generated terrain so the census sees ONLY the test pool
        c.blocks = new short[Chunk.VOL];
        int y = platform(w, 7, 7, 7);            // platform spans x/z 0..14
        for (int x = 3; x <= 7; x++) {
            for (int z = 3; z <= 7; z++) {
                w.setBlock(x, y + 1, z, Block.WATER);   // 5x5 adjacent sources
            }
        }
        w.buildMesh(c);
        check("uniform pool meshes with NO side quads between same-level sources",
                c.diagFluidStepWalls == 0);
        check("uniform pool exposes exactly ONE source top plane",
                c.diagWaterTopPlanes.size() == 1);
        Float plane = c.diagWaterTopPlanes.isEmpty() ? null
                : c.diagWaterTopPlanes.iterator().next();
        float want = y + 1 + Block.fluidHeight(Block.WATER);
        check("source top plane is the classic just-below-block-top height ("
                        + plane + " vs " + want + ")",
                plane != null && Math.abs(plane - want) < 1e-4f);
        check("the water pass actually produced translucent geometry",
                c.transCount > 0);

        // a flowing cell next to a source is a height STEP: the source's wall
        // must be drawn (and counted) so the body reads solid, not see-through
        w.setBlock(12, y + 1, 5, Block.WATER);
        for (int i = 0; i < 60; i++) w.processTicks(256);
        w.buildMesh(c);
        check("source next to a lower flowing cell draws its step wall",
                c.diagFluidStepWalls >= 1);
    }

    // ---- 4) worldgen: every natural water surface at SEA_LEVEL ---------------

    private static void testWorldGenSeaLevel() {
        final int sea = Config.SEA_LEVEL;
        long[] seeds = {7L, 90210L, 20260417L};
        boolean anyTopWater = false;
        for (long s : seeds) {
            World w = new World(s);
            for (int cx = 0; cx <= 1; cx++) {
                for (int cz = 0; cz <= 1; cz++) w.generateChunk(cx, cz);
            }
            // village footprints are excluded: the well holds a CONTAINED
            // man-made water body at the village's own ground level (pinned
            // by the built-in village selftest), which is not a natural
            // water level
            List<long[]> wells = new ArrayList<>();
            for (int rx = -1; rx <= 1; rx++) {
                for (int rz = -1; rz <= 1; rz++) {
                    WorldGen.Village v = w.gen().villageInRegion(rx, rz);
                    if (v != null) wells.add(new long[] {v.cx, v.cz});
                }
            }
            int scanned = 0, wrong = 0;
            String firstOffender = null;
            for (int cx = 0; cx <= 1; cx++) {
                for (int cz = 0; cz <= 1; cz++) {
                    Chunk c = w.getChunk(cx, cz);
                    for (int y = 1; y <= c.maxSolidY; y++) {
                        for (int lz = 0; lz < Chunk.SIZE; lz++) {
                            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                                if (c.get(lx, y, lz) != Block.WATER) continue;
                                if (c.get(lx, y + 1, lz) != Block.AIR) continue;
                                int wx = c.worldX + lx, wz = c.worldZ + lz;
                                boolean inVillage = false;
                                for (long[] v : wells) {
                                    if (Math.abs(wx - v[0]) <= 28
                                            && Math.abs(wz - v[1]) <= 28) {
                                        inVillage = true;
                                        break;
                                    }
                                }
                                if (inVillage) continue;
                                scanned++;
                                if (y != sea) {
                                    wrong++;
                                    if (firstOffender == null) {
                                        firstOffender = "(" + wx + "," + y
                                                + "," + wz + ") y=" + y;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            anyTopWater |= scanned > 0;
            check("seed " + s + ": all " + scanned + " exposed natural water "
                            + "surfaces sit at SEA_LEVEL " + sea
                            + (firstOffender != null
                            ? " (first offender: " + firstOffender + ")" : ""),
                    wrong == 0);
        }
        check("the scan actually found exposed natural water (not vacuous)",
                anyTopWater);
    }

    // ---- 5) animals swim ------------------------------------------------------

    /**
     * Deep 4-block pool with 5-high stone walls, a pig and an iron golem
     * spawned just under the surface. Both must settle into the surface bob
     * (feet near the top water block) and never sink to the pool floor.
     */
    private static void testMobSwim() {
        World w = new World(777L);
        w.generateChunk(0, 0);
        int y = ARENA_Y;
        for (int x = 5; x <= 13; x++) {          // 9x9 floor
            for (int z = 5; z <= 13; z++) {
                w.setBlock(x, y, z, Block.STONE);
            }
        }
        for (int d = 1; d <= 5; d++) {           // 5-high rim (x/z 5 and 13)
            for (int i = 5; i <= 13; i++) {
                w.setBlock(5, y + d, i, Block.STONE);
                w.setBlock(13, y + d, i, Block.STONE);
                w.setBlock(i, y + d, 5, Block.STONE);
                w.setBlock(i, y + d, 13, Block.STONE);
            }
        }
        for (int d = 1; d <= 4; d++) {           // 4-deep water column
            for (int x = 6; x <= 12; x++) {
                for (int z = 6; z <= 12; z++) {
                    w.setBlock(x, y + d, z, Block.WATER);
                }
            }
        }

        swimCase(new Mob(Mob.Type.PIG, 9001L, 7.5, y + 4.5, 7.5),
                w, y, 0.9, "pig");
        swimCase(new Mob(Mob.Type.IRON_GOLEM, 9002L, 9.5, y + 4.5, 9.5),
                w, y, 2.7, "iron golem");
        Mob.pruneLive();
    }

    /** Ticks one mob for ~3 s and asserts the surface-bob behaviour. */
    private static void swimCase(Mob m, World w, int y, double height,
                                 String label) {
        double dt = 1 / 60.0;
        double floorTop = y + 1.0;               // pool floor surface
        double minSeen = Double.MAX_VALUE;
        boolean wasInWater = false;
        for (int i = 0; i < 180; i++) {
            m.update(w, dt);
            minSeen = Math.min(minSeen, m.y);
            wasInWater |= m.inWater;
        }
        // the exact end-tick state is intentionally NOT asserted: a swimmer
        // pushing a wall hops on the bob cycle (climb-out attempt) and can
        // sit a hair above the waterline on that very tick
        check(label + " entered the water and stays in the pool", wasInWater);
        check(label + " never sinks to the pool floor (min y "
                + String.format("%.2f", minSeen) + " vs floor " + floorTop + ")",
                minSeen > floorTop + 0.35);
        // bobbing equilibrium: the body-top probe rides the waterline, so the
        // feet sit a bit below the top water block, never far under it
        double topWater = y + 4.0;               // topmost water block
        check(label + " floats with its body top at the waterline (final y "
                        + String.format("%.2f", m.y) + ")",
                m.y > topWater - height && m.y < topWater + 1.2);
        m.dead = true;                           // leave the registry clean
    }
}
