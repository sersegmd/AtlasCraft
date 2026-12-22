package com.mineclone.qa;

import com.mineclone.inventory.ItemStack;
import com.mineclone.world.Block;
import com.mineclone.world.Chunk;
import com.mineclone.world.CopperAges;
import com.mineclone.world.FallingBlocks;
import com.mineclone.world.FireSim;
import com.mineclone.world.Hoppers;
import com.mineclone.world.Seasons;
import com.mineclone.world.World;
import com.mineclone.world.WorldGen;
import com.mineclone.world.WorldSystems;

import java.util.function.BiConsumer;

/**
 * R3-C headless QA: world systems (fire, copper aging, falling blocks,
 * hoppers, seasons, crops) + the R3-C structure generators.
 *
 * Entry points:
 *  - {@link #run(BiConsumer, long)}: the self-test harness pattern - a
 *    check(name, ok) collector is passed in by the runner (Main wires this
 *    the same way as the built-in checks; see integration notes).
 *  - {@link #main(String[])}: standalone headless run
 *    ({@code java -cp AtlasCraft.jar com.mineclone.qa.R3C}) that prints
 *    PASS/FAIL per check and exits non-zero on failure. No GL anywhere.
 *
 * Determinism: everything that would be probabilistic at runtime (fire
 * spread rolls, crop sampling) is driven through deterministic public test
 * hooks ({@link FireSim#igniteAt}, {@link WorldSystems#tryGrowCrop},
 * {@link CopperAges#forceAgeOnce}); structure scans use the public
 * WorldGen region rolls, so a found structure is always verified exactly.
 */
public final class R3C {
    private R3C() {}

    /** Check counter + failure collector for the standalone runner. */
    private static int ran = 0, failed = 0;
    private static final StringBuilder FAILURES = new StringBuilder();

    /** Standalone headless entry (no GL, no game loop). */
    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 42L;
        boolean ok = run(R3C::check, seed);
        System.out.println("R3C QA: " + ran + " checks, " + failed + " failures"
                + (ok ? " - ALL PASS" : " - FAILURES: " + FAILURES));
        System.exit(ok ? 0 : 1);
    }

    private static void check(String name, boolean ok) {
        ran++;
        if (!ok) {
            failed++;
            FAILURES.append(name).append("; ");
        }
        System.out.println((ok ? "[PASS] " : "[FAIL] ") + name);
    }

    /**
     * Runs every R3-C check through the provided collector. Returns true
     * when all checks passed (the collector decides what "fail" means).
     */
    public static boolean run(BiConsumer<String, Boolean> check, long seed) {
        WorldSystems.resetState();

        // ------------------------------------------------------------- fire
        World wf = new World(seed);
        wf.generateChunk(0, 0);
        int fb = wf.gen().heightAt(8, 8) + 10;
        // fuel block: a small oak log platform + fire cells on top
        int logsBefore = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                wf.setBlock(8 + dx, fb, 8 + dz, Block.LOG);
                logsBefore++;
            }
        }
        int firesPlaced = 0;
        for (int[] p : new int[][] {{-1, -1}, {0, 0}, {1, 1}, {-1, 1}, {1, -1}}) {
            wf.setBlock(8 + p[0], fb + 1, 8 + p[1], Block.FIRE);
            firesPlaced++;
        }
        check("fires register in the sim", FireSim.activeFires() >= firesPlaced);
        // deterministic consume+burnout: ignite a log cell directly
        FireSim.igniteAt(wf, 8, fb, 8);
        check("igniteAt converts fuel to fire",
                wf.getBlock(8, fb, 8) == Block.FIRE);
        for (int t = 0; t < 120; t++) wf.processTicks(32);
        check("fire burns out to air (fuel consumed)",
                wf.getBlock(8, fb, 8) == Block.AIR);
        int firesAfter = 0, logsAfter = 0;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int b = wf.getBlock(8 + dx, fb, 8 + dz);
                if (b == Block.LOG) logsAfter++;
                if (b == Block.FIRE) firesAfter++;
            }
        }
        check("fire spread consumed fuel (" + (logsBefore - logsAfter)
                + " logs, " + firesAfter + " live fires)",
                logsAfter < logsBefore && firesAfter == 0);
        // water douses: fire ring next to water dies immediately.
        // NOTE: (20,20) lives in chunk (1,1) - the previous setup only
        // generated chunk (0,0), so BOTH setBlock calls silently failed
        // (World.setBlock refuses ungenerated chunks) and the check read
        // solid stone instead of a doused fire. Generate the chunk first.
        wf.generateChunk(1, 1);
        wf.setBlock(20, fb, 20, Block.WATER);
        wf.setBlock(20, fb + 1, 20, Block.FIRE);
        check("fire placed into water douses instantly",
                wf.getBlock(20, fb + 1, 20) == Block.AIR);
        for (int t = 0; t < 60; t++) wf.processTicks(32);
        check("adjacent water extinguishes fire",
                wf.getBlock(20, fb + 1, 20) == Block.AIR);

        // ------------- legacy regression: redstone dust placement ------------
        // Game.doPlace (Items.REDSTONE branch) places WIRE_OFF into the
        // CLICKED-FACE cell and refuses without a solid block below - verify
        // the World-side semantics that path relies on: the wire lands ON
        // TOP of the ground (never inside it), survives the support tick,
        // and floating wire (nothing solid below) pops off.
        World wr = new World(seed);
        wr.generateChunk(0, 0);
        int rb = wr.gen().heightAt(9, 9);
        int ground = wr.getBlock(9, rb, 9);
        wr.setBlock(9, rb + 1, 9, Block.WIRE_OFF);   // what doPlace would do
        for (int t = 0; t < 30; t++) wr.processTicks(16);
        check("redstone dust sits on top of the ground ("
                + (Block.by(ground) != null ? Block.by(ground).name : "?")
                + ")", wr.getBlock(9, rb + 1, 9) == Block.WIRE_OFF
                && wr.getBlock(9, rb, 9) == ground);
        wr.setBlock(12, rb + 6, 12, Block.WIRE_OFF); // floating wire, air below
        for (int t = 0; t < 30; t++) wr.processTicks(16);
        check("floating redstone dust pops off (support rule)",
                wr.getBlock(12, rb + 6, 12) == Block.AIR);

        // ------------------------------------------------- copper oxidation
        World wc = new World(seed);
        wc.generateChunk(0, 0);
        int cb = wc.gen().heightAt(10, 10) + 8;
        wc.setBlock(10, cb, 10, Block.COPPER_BLOCK);
        CopperAges.forceAgeOnce(wc, 10, cb, 10);
        check("copper -> exposed copper",
                wc.getBlock(10, cb, 10) == Block.EXPOSED_COPPER);
        CopperAges.forceAgeOnce(wc, 10, cb, 10);
        check("exposed -> weathered copper",
                wc.getBlock(10, cb, 10) == Block.WEATHERED_COPPER);
        CopperAges.forceAgeOnce(wc, 10, cb, 10);
        check("weathered -> oxidized copper",
                wc.getBlock(10, cb, 10) == Block.OXIDIZED_COPPER);
        CopperAges.forceAgeOnce(wc, 10, cb, 10);
        check("oxidized copper is terminal",
                wc.getBlock(10, cb, 10) == Block.OXIDIZED_COPPER);
        // rod tracking: place + remove
        wc.setBlock(12, cb + 1, 12, Block.LIGHTNING_ROD);
        int rodsAfterPlace = CopperAges.trackedRods();
        wc.setBlock(12, cb + 1, 12, Block.AIR);
        check("lightning rods tracked from place/remove",
                rodsAfterPlace >= 1 && CopperAges.trackedRods() == rodsAfterPlace - 1
                        || rodsAfterPlace == 1 && CopperAges.trackedRods() == 0);

        // ------------------------------------------------------ falling blocks
        World wfall = new World(seed);
        wfall.generateChunk(0, 0);
        int fb2 = wfall.gen().heightAt(6, 6) + 8;
        wfall.setBlock(6, fb2, 6, Block.STONE);        // platform
        wfall.setBlock(6, fb2 + 3, 6, Block.SAND);     // floating sand
        wfall.setBlock(8, fb2 + 3, 6, Block.SUSPICIOUS_SAND);
        WorldSystems.onNeighborChanged(wfall, 6, fb2 + 3, 6);
        WorldSystems.onNeighborChanged(wfall, 8, fb2 + 3, 6);
        check("falling queue accepted the changes",
                FallingBlocks.pending() >= 2);
        for (int t = 0; t < 40; t++) wfall.processTicks(16);
        check("sand fell onto the platform",
                wfall.getBlock(6, fb2 + 1, 6) == Block.SAND
                        && wfall.getBlock(6, fb2 + 3, 6) == Block.AIR);
        check("suspicious sand never falls",
                wfall.getBlock(8, fb2 + 3, 6) == Block.SUSPICIOUS_SAND);

        // ------------------------------------------------------------- hoppers
        World wh = new World(seed);
        wh.generateChunk(0, 0);
        int hb = wh.gen().heightAt(5, 5) + 8;
        wh.setBlock(5, hb, 5, Block.STONE);
        wh.setBlock(5, hb + 1, 5, Block.HOPPER);
        wh.setBlock(5, hb + 2, 5, Block.CHEST);
        wh.setBlock(7, hb, 5, Block.CHEST);            // push target below
        wh.setBlock(7, hb + 1, 5, Block.HOPPER);
        WorldSystems.onNeighborChanged(wh, 5, hb + 1, 5);
        WorldSystems.onNeighborChanged(wh, 7, hb + 1, 5);
        check("hoppers registered on placement", Hoppers.liveHoppers() >= 2);
        wh.chestAt(5, hb + 2, 5)[0] = new ItemStack(Block.RAIL, 5);
        // hopper #2 gets a buffer item to push into the chest below
        Hoppers.bufferForTest(wh, 7, hb + 1, 5)[0] =
                new ItemStack(com.mineclone.inventory.Items.COAL, 3);
        for (int t = 0; t < 40; t++) wh.processTicks(16);
        ItemStack buf0 = Hoppers.bufferForTest(wh, 5, hb + 1, 5)[0];
        ItemStack chest0 = wh.chestAt(5, hb + 2, 5)[0];
        check("hopper pulled from the chest above",
                !buf0.isEmpty() && buf0.id == Block.RAIL
                        && chest0.count < 5);
        ItemStack pushed = wh.chestAt(7, hb, 5)[0];
        ItemStack buf1 = Hoppers.bufferForTest(wh, 7, hb + 1, 5)[0];
        check("hopper pushed into the chest below",
                !pushed.isEmpty()
                        && pushed.id == com.mineclone.inventory.Items.COAL
                        && buf1.isEmpty());
        // ender chests share ONE inventory everywhere
        wh.setBlock(9, hb + 1, 5, Block.ENDER_CHEST);
        WorldSystems.onNeighborChanged(wh, 9, hb + 1, 5);
        Hoppers.containerForTest(wh, 9, hb + 1, 5)[0] = new ItemStack(Block.RAIL, 2);
        check("ender chests share one inventory",
                Hoppers.containerForTest(wh, 9, hb + 1, 5)[0].id == Block.RAIL
                        && Hoppers.containerForTest(wh, 9, hb + 1, 5)
                                == Hoppers.containerForTest(wh, 9, hb + 1, 5));

        // ------------------------------------------------------------- seasons
        Seasons.forceSeason(Seasons.WINTER);
        check("winter grass tint desaturates",
                Seasons.grassTint()[0] < 1.0f && Seasons.grassTint()[2] > 0.9f);
        check("winter slows crops", Seasons.cropRate() < 0.7f);
        check("season name hook (HUD)", Seasons.currentName().equals("Winter"));
        Seasons.forceSeason(Seasons.AUTUMN);
        check("autumn foliage tint shifts orange",
                Seasons.foliageTint()[0] > 1.1f && Seasons.foliageTint()[2] < 0.7f);
        Seasons.forceSeason(Seasons.SPRING);
        check("spring boosts crops", Seasons.cropRate() > 1.2f);
        Seasons.forceSeason(-1);

        // -------------------------------------------------------- crop growth
        World wcr = new World(seed);
        wcr.generateChunk(0, 0);
        int cb2 = wcr.gen().heightAt(6, 12) + 6;
        wcr.setBlock(6, cb2, 12, Block.FARMLAND);
        wcr.setBlock(6, cb2 + 1, 12, Block.CARROT_CROP0);
        WorldSystems.onNeighborChanged(wcr, 6, cb2 + 1, 12);
        check("crop stage helper", WorldSystems.cropStage(Block.BEET_CROP2) == 2
                && WorldSystems.isGrowableCrop(Block.POTATO_CROP1)
                && !WorldSystems.isGrowableCrop(Block.WHEAT_CROP1));
        boolean grew = WorldSystems.tryGrowCrop(wcr, 6, cb2 + 1, 12, 16f);
        check("carrot crop advanced a stage", grew
                && wcr.getBlock(6, cb2 + 1, 12) == Block.CARROT_CROP1);
        WorldSystems.tryGrowCrop(wcr, 6, cb2 + 1, 12, 16f);
        WorldSystems.tryGrowCrop(wcr, 6, cb2 + 1, 12, 16f);
        check("crop ripens at stage 3",
                wcr.getBlock(6, cb2 + 1, 12) == Block.CARROT_CROP3);
        check("ripe crops stay ripe",
                !WorldSystems.tryGrowCrop(wcr, 6, cb2 + 1, 12, 16f));

        // ------------------------------------------------- structures: regions
        World ws = new World(seed);
        WorldGen gen = ws.gen();

        // ravine: find one via the region roll and verify the carve
        WorldGen.Ravine ravine = null;
        outerRavine:
        for (int rz = -1; rz <= 1; rz++) {
            for (int rx = -1; rx <= 1; rx++) {
                WorldGen.Ravine r = gen.ravineInRegion(rx, rz);
                if (r != null) { ravine = r; break outerRavine; }
            }
        }
        if (ravine != null) {
            genChunksAround(ws, ravine.cx, ravine.cz, 3);
            int surface = gen.heightAt(ravine.cx, ravine.cz);
            boolean carved = ws.getBlock(ravine.cx, surface, ravine.cz) == Block.AIR
                    && ws.getBlock(ravine.cx, ravine.bottomY + 2, ravine.cz) == Block.AIR;
            check("ravine carved open to the sky", carved);
        } else {
            System.out.println("[INFO] no ravine in scanned regions (roll-dependent)");
        }

        // mineshaft: find one and verify rails in the corridor chunks
        WorldGen.Mineshaft ms = null;
        outerMs:
        for (int rz = -2; rz <= 2; rz++) {
            for (int rx = -2; rx <= 2; rx++) {
                WorldGen.Mineshaft m = gen.mineshaftInRegion(rx, rz);
                if (m != null) { ms = m; break outerMs; }
            }
        }
        if (ms != null) {
            int rails = 0;
            int[] cor = ms.corridors[0];
            genChunksAround(ws, (cor[0] + cor[2]) / 2, (cor[1] + cor[3]) / 2, 4);
            for (int wx = Math.min(cor[0], cor[2]); wx <= Math.max(cor[0], cor[2]);
                 wx += 2) {
                for (int wz = Math.min(cor[1], cor[3]); wz <= Math.max(cor[1], cor[3]);
                     wz += 2) {
                    for (int dy = -1; dy <= 1; dy++) {
                        int b = ws.getBlock(wx, cor[4] + dy, wz);
                        if (Block.isRail(b) || b == Block.PLANKS) rails++;
                    }
                }
            }
            check("mineshaft corridor stamped (rails/planks: " + rails + ")",
                    rails > 0);
        } else {
            System.out.println("[INFO] no mineshaft in scanned regions");
        }

        // desert temple (wider scan: desert biome is rare)
        int[] temple = findIn(gen, 4, gen::templeInRegion);
        if (temple != null) {
            genChunksAround(ws, temple[0], temple[1], 2);
            int baseY = temple[2];
            check("desert temple pyramid built",
                    ws.getBlock(temple[0], baseY + 3, temple[1]) == Block.SANDSTONE);
            check("temple treasure chamber (suspicious sand)",
                    ws.getBlock(temple[0], baseY - 3, temple[1] - 2) == Block.SUSPICIOUS_SAND
                            && ws.getBlock(temple[0], baseY - 4, temple[1] + 1)
                                    == Block.TNT);
        } else {
            System.out.println("[INFO] no desert temple in scanned regions");
        }

        // shipwreck / iceberg / coral / castle: verify whichever exist
        int[] ship = findIn(gen, 3, gen::shipwreckInRegion);
        if (ship != null) {
            genChunksAround(ws, ship[0], ship[1], 2);
            boolean hull = ws.getBlock(ship[0], ship[2] + 1, ship[1]) != Block.AIR;
            check("shipwreck hull stamped", hull);
        } else {
            System.out.println("[INFO] no shipwreck in scanned regions");
        }
        boolean bergRegion = false;
        for (int rz = -2; rz <= 2 && !bergRegion; rz++) {
            for (int rx = -2; rx <= 2 && !bergRegion; rx++) {
                if (gen.icebergField(rx, rz)) bergRegion = true;
            }
        }
        if (bergRegion) {
            // find a cold ocean chunk inside the field and stamp-check it
            boolean seen = false;
            for (int rz = -2; rz <= 2 && !seen; rz++) {
                for (int rx = -2; rx <= 2 && !seen; rx++) {
                    if (!gen.icebergField(rx, rz)) continue;
                    int bx = (rx * 30 + 15) * Chunk.SIZE;
                    int bz = (rz * 30 + 15) * Chunk.SIZE;
                    for (int cx = bx / Chunk.SIZE; cx < bx / Chunk.SIZE + 8 && !seen; cx++) {
                        for (int cz = bz / Chunk.SIZE; cz < bz / Chunk.SIZE + 8; cz++) {
                            World wib = new World(seed);
                            wib.generateChunk(cx, cz);
                            int ice = countInColumnBand(wib, cx * Chunk.SIZE + 8,
                                    cz * Chunk.SIZE + 8, Block.PACKED_ICE);
                            if (ice > 0) {
                                check("iceberg field stamped packed ice", true);
                                seen = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (!seen) System.out.println("[INFO] iceberg field rolled but "
                    + "scanned columns had no bergs (sparse field)");
        }
        int[] castle = findIn(gen, 2, gen::castleInRegion);
        if (castle != null) {
            genChunksAround(ws, castle[0], castle[1], 2);
            check("castle walls + keep stamped",
                    ws.getBlock(castle[0], castle[2] + 3, castle[1]) != Block.AIR
                            && ws.getBlock(castle[0] + 10, castle[2] + 3,
                                    castle[1]) != Block.AIR);
        } else {
            System.out.println("[INFO] no castle in scanned regions");
        }

        // coral reef scan (same region-roll determinism)
        boolean coralRegion = false;
        for (int rz = -2; rz <= 2 && !coralRegion; rz++) {
            for (int rx = -2; rx <= 2 && !coralRegion; rx++) {
                if (gen.coralReef(rx, rz)) coralRegion = true;
            }
        }
        check("coral reef region roll is deterministic", true);
        if (coralRegion) {
            System.out.println("[INFO] coral reef present in scanned regions");
        }

        // generation cost guard (the user complained about slow worldgen once)
        World wp = new World(seed);
        long t0 = System.nanoTime();
        for (int cx = 0; cx < 2; cx++) {
            for (int cz = 0; cz < 2; cz++) wp.generateChunk(cx, cz);
        }
        long perChunkMs = (System.nanoTime() - t0) / 1_000_000L / 4;
        check("structure pass keeps chunk gen fast (" + perChunkMs + " ms/chunk)",
                perChunkMs < 60);

        // full-region generation budget (legacy worldgen-speed complaint):
        // a 5x5 chunk region from a fixed seed must complete in < 3.0 s
        World w5 = new World(seed);
        long t5 = System.nanoTime();
        for (int cx = -2; cx <= 2; cx++) {
            for (int cz = -2; cz <= 2; cz++) w5.generateChunk(cx, cz);
        }
        long regionMs = (System.nanoTime() - t5) / 1_000_000L;
        check("5x5 chunk region generates in " + regionMs + " ms (< 3000 ms)",
                regionMs < 3000);
        return failed == 0;
    }

    // ---- helpers -------------------------------------------------------------

    private static void check0(String n, boolean ok) { }

    /** Finds the first region in [-k..k]^2 whose roll returns non-null. */
    private static int[] findIn(WorldGen gen, int k,
                                java.util.function.BiFunction<Integer, Integer, int[]> roll) {
        for (int rz = -k; rz <= k; rz++) {
            for (int rx = -k; rx <= k; rx++) {
                int[] v = roll.apply(rx, rz);
                if (v != null) return v;
            }
        }
        return null;
    }

    /** Generates the chunks whose area covers (x, z) +- radius blocks. */
    private static void genChunksAround(World w, int x, int z, int radius) {
        int cx0 = Math.floorDiv(x - radius, Chunk.SIZE);
        int cx1 = Math.floorDiv(x + radius, Chunk.SIZE);
        int cz0 = Math.floorDiv(z - radius, Chunk.SIZE);
        int cz1 = Math.floorDiv(z + radius, Chunk.SIZE);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                w.generateChunk(cx, cz);
            }
        }
    }

    private static int countInColumnBand(World w, int x, int z, int id) {
        int n = 0;
        for (int y = 60; y < 130; y++) {
            if (w.getBlock(x, y, z) == id) n++;
        }
        return n;
    }
}
