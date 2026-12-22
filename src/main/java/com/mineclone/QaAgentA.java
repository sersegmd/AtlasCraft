package com.mineclone;

import com.mineclone.render.LoaderScreen;
import com.mineclone.world.Chunk;
import com.mineclone.world.World;
import com.mineclone.world.WorldGen;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Agent A QA suite (UI: loader, panorama, menus). Pure CPU checks - no GL
 * context, no window - so it can run inside the headless selftest.
 *
 * INTEGRATOR WIRING: call {@code com.mineclone.QaAgentA.runAll()} from the
 * Main self-test suite and add the returned count to the check total (every
 * returned value is one passed check). Any failure throws AssertionError,
 * exactly like Main's own check() helper.
 *
 * Covers:
 *   1. LoaderScreen vertical group is centered on BOTH axes for any
 *      framebuffer size and status text (the public static probe
 *      LoaderScreen.groupLayout is the same math show() draws with).
 *   2. The shared menu layouts (Game.layoutTitleMenu / layoutPauseMenu /
 *      layoutOptionsPage / layoutKeysScreen / layoutDeadMenu): unique ids,
 *      no overlapping rects, everything on screen, the regression that made
 *      "Save and Quit to Title" fire "Open to LAN" (duplicate id 3) can not
 *      come back, and dispatch-by-layout (Game.hitButton) resolves the
 *      intended button.
 *   3. The panorama scenic-point scan (Game.pickPanoramaColumn) is
 *      deterministic for the fixed Game.PANO_SEED, lands on dry land away
 *      from cave entrances, and a sample of its chunks generates fast
 *      enough for the budgeted title streaming.
 */
public final class QaAgentA {

    private QaAgentA() {}

    /** Runs every Agent A check; returns the number of PASSED checks. */
    public static int runAll() {
        int n = 0;
        n += testLoaderCentering();
        n += testPauseMenuContract();
        n += testMenuLayouts();
        n += testOptionsCentering();
        n += testPanoramaScan();
        return n;
    }

    private static void check(String name, boolean cond) {
        if (!cond) throw new AssertionError("[QaAgentA] FAIL: " + name);
        System.out.println("[QaAgentA PASS] " + name);
    }

    private static void checkNear(String name, double v, double want, double eps) {
        if (Math.abs(v - want) > eps) {
            throw new AssertionError("[QaAgentA] FAIL: " + name
                    + " (got " + v + ", want " + want + " +/-" + eps + ")");
        }
        System.out.println("[QaAgentA PASS] " + name);
    }

    // ------------------------------------------------------------------
    // 1. Loader screen centering
    // ------------------------------------------------------------------

    private static int testLoaderCentering() {
        int n = 0;
        String status = "Baking textures and sounds...";
        int[][] sizes = {{320, 240}, {427, 240}, {640, 360}, {854, 480},
                {1280, 720}, {1920, 1080}};
        for (int[] s : sizes) {
            float[] L = LoaderScreen.groupLayout(s[0], s[1], status);
            // the whole group's center sits EXACTLY on the screen center
            checkNear("loader group centered vertically at " + s[0] + "x" + s[1],
                    (L[0] + L[4]) / 2f, s[1] / 2f, 0.01f);
            check("loader group fits on screen at " + s[0] + "x" + s[1],
                    L[0] >= 0 && L[4] <= s[1]);
            check("loader elements in order (name<version<status<bar) at "
                            + s[0] + "x" + s[1],
                    L[0] < L[1] && L[1] < L[2] && L[2] < L[3] && L[3] < L[4]);
            checkNear("loader bar is 36% of the framebuffer at " + s[0] + "x" + s[1],
                    L[5], s[0] * 0.36f, 0.01f);
            n += 4;
        }
        // empty status line must not break the layout (NaN / crash guard)
        float[] L = LoaderScreen.groupLayout(1280, 720, "");
        check("loader layout survives an empty status line",
                Float.isFinite(L[0]) && Float.isFinite(L[4]) && L[0] < L[4]);
        n++;
        return n;
    }

    // ------------------------------------------------------------------
    // 2. Shared menu layouts (draw + dispatch share ONE list)
    // ------------------------------------------------------------------

    /** Centers of every enabled rect, checked for uniqueness + overlap.
     *  {@code allowYOverflow} accepts the legacy bottom overflow on the
     *  densest pages at tiny GUI heights (pre-existing behavior; those
     *  layouts now at least clamp their top edge below the title). */
    private static int auditLayout(String name, List<Game.ButtonDef> defs,
                                   float w, float h, boolean allowYOverflow) {
        Set<Integer> ids = new HashSet<>();
        for (Game.ButtonDef b : defs) {
            check(name + ": enabled id " + b.id() + " unique",
                    b.slider() || !b.enabled() || ids.add(b.id()));
            check(name + ": id " + b.id() + " on screen horizontally",
                    b.x() >= 0 && b.x() + b.w() <= w + 0.01f);
            check(name + ": id " + b.id() + " starts on screen vertically",
                    b.y() >= 0 && (allowYOverflow || b.y() + b.h() <= h + 0.01f));
        }
        for (int i = 0; i < defs.size(); i++) {
            for (int j = i + 1; j < defs.size(); j++) {
                Game.ButtonDef a = defs.get(i), b = defs.get(j);
                boolean overlap = a.x() < b.x() + b.w() && b.x() < a.x() + a.w()
                        && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
                check(name + ": id " + a.id() + " does not overlap id " + b.id(),
                        !overlap);
            }
        }
        return 1;   // one audit check per layout per size
    }

    private static int testPauseMenuContract() {
        int n = 0;
        // the exact user-reported regression: quitting fired the LAN button.
        // The layout must give "Open to LAN" id 3 and "Save and Quit to
        // Title" id 4, as separate non-intersecting rects, and a click in
        // the middle of the quit button must resolve to id 4.
        List<Game.ButtonDef> defs = Game.layoutPauseMenu(427, 240, true);
        Game.ButtonDef lan = byId(defs, 3), quit = byId(defs, 4);
        check("pause menu has an Open to LAN button (id 3)", lan != null);
        check("pause menu has a Save and Quit button (id 4)", quit != null);
        check("quit button is 'Save and Quit to Title'",
                "Save and Quit to Title".equals(quit.label()));
        check("'Open to LAN' label matches id 3", "Open to LAN".equals(lan.label()));
        boolean overlap = lan.x() < quit.x() + quit.w() && quit.x() < lan.x() + lan.w()
                && lan.y() < quit.y() + quit.h() && quit.y() < lan.y() + lan.h();
        check("'Save and Quit to Title' rect does not overlap 'Open to LAN'",
                !overlap);
        check("clicking the center of 'Save and Quit to Title' dispatches id 4 (quit)",
                Game.hitButton(defs, quit.x() + quit.w() / 2.0,
                        quit.y() + quit.h() / 2.0) == 4);
        check("clicking the center of 'Open to LAN' dispatches id 3 (LAN)",
                Game.hitButton(defs, lan.x() + lan.w() / 2.0,
                        lan.y() + lan.h() / 2.0) == 3);
        check("LAN disabled -> clicking anywhere on the pause buttons never hits id 3",
                Game.hitButton(Game.layoutPauseMenu(427, 240, false),
                        lan.x() + lan.w() / 2.0, lan.y() + lan.h() / 2.0) == 0);
        n += 7;
        return n;
    }

    private static Game.ButtonDef byId(List<Game.ButtonDef> defs, int id) {
        // sliders share the low id space with buttons but are never click
        // targets - only buttons resolve through the dispatcher
        for (Game.ButtonDef b : defs) {
            if (b.id() == id && !b.slider()) return b;
        }
        return null;
    }

    /** GUI sizes the game actually produces (framebuffer / integer scale). */
    private static final int[][] GUI_SIZES = {
            {320, 180}, {320, 240}, {342, 270}, {427, 240}, {480, 320},
            {512, 288}, {640, 200}, {640, 360}, {854, 480}};

    private static int testMenuLayouts() {
        int n = 0;
        for (int[] s : GUI_SIZES) {
            float w = s[0], h = s[1];
            n += auditLayout("title@" + s[0] + "x" + s[1],
                    Game.layoutTitleMenu(w, h), w, h, false);
            n += auditLayout("pause@" + s[0] + "x" + s[1],
                    Game.layoutPauseMenu(w, h, true), w, h, false);
            n += auditLayout("dead@" + s[0] + "x" + s[1],
                    Game.layoutDeadMenu(w, h), w, h, false);
            for (int page = 0; page <= 2; page++) {
                n += auditLayout("options" + page + "@" + s[0] + "x" + s[1],
                        Game.layoutOptionsPage(page, w, h, Options.get(),
                                "Game Mode", false), w, h, true);
            }
            n += auditLayout("keys@" + s[0] + "x" + s[1],
                    Game.layoutKeysScreen(w, h, Options.get(), null), w, h, true);
        }
        // dead screen buttons stay horizontally centered like vanilla
        Game.ButtonDef respawn = Game.layoutDeadMenu(640, 360).get(0);
        checkNear("dead screen buttons centered horizontally",
                respawn.x() + respawn.w() / 2f, 320f, 0.01f);
        n++;
        // title screen keeps its dispatch contract (1 sp, 2 mp, 3 options,
        // 4 quit, 5 disabled realms, 6 accessibility, 7 globe)
        List<Game.ButtonDef> title = Game.layoutTitleMenu(427, 240);
        check("title: Singleplayer is id 1",
                "Singleplayer".equals(byId(title, 1).label()));
        check("title: Quit Game is id 4 and enabled",
                "Quit Game".equals(byId(title, 4).label()) && byId(title, 4).enabled());
        check("title: Realms is id 5 and disabled (never consumes a click)",
                byId(title, 5) != null && !byId(title, 5).enabled());
        check("title: clicking Quit center dispatches id 4",
                Game.hitButton(title, byId(title, 4).x() + 49,
                        byId(title, 4).y() + 10) == 4);
        n += 4;
        return n;
    }

    private static int testOptionsCentering() {
        int n = 0;
        // every options page is one block centered between the title line
        // (compact heights drop the title) and a small bottom margin -
        // mirror Game.blockTop's rule exactly
        for (int[] s : GUI_SIZES) {
            float w = s[0], h = s[1];
            for (int page = 0; page <= 2; page++) {
                List<Game.ButtonDef> defs = Game.layoutOptionsPage(page, w, h,
                        Options.get(), "Game Mode", false);
                float first = defs.get(0).y();
                Game.ButtonDef last = defs.get(defs.size() - 1);
                float lastBottom = last.y() + last.h();
                float blockH = lastBottom - first;
                float usableTop = h < 180 ? 4f : 20f;
                float usableBottom = h - 6f;
                if (blockH <= usableBottom - usableTop) {
                    checkNear("options page " + page + " centered at "
                                    + s[0] + "x" + s[1],
                            first, usableTop + (usableBottom - usableTop - blockH) / 2f,
                            0.01f);
                    check("options page " + page + " block fits at "
                                    + s[0] + "x" + s[1],
                            first >= usableTop && lastBottom <= usableBottom + 0.01f);
                } else {
                    check("options page " + page + " clamps below the title at "
                                    + s[0] + "x" + s[1],
                            first >= usableTop);
                }
                n += 2;
                // the Done button must exist on every page and be dispatchable
                int doneId = page == 1 ? 3 : 9;
                Game.ButtonDef done = byId(defs, doneId);
                check("options page " + page + " has a Done button (id " + doneId + ")",
                        done != null && done.enabled()
                                && Game.hitButton(defs, done.x() + done.w() / 2.0,
                                done.y() + done.h() / 2.0) == doneId);
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------
    // 3. Panorama scenic-point scan (fixed seed, deterministic)
    // ------------------------------------------------------------------

    private static int testPanoramaScan() {
        int n = 0;
        check("panorama seed constant is non-zero", Game.PANO_SEED != 0);
        n++;
        // release ships its own pre-baked panorama for this exact seed +
        // generator version: even the FIRST launch must be able to show the
        // menu scene without generating any world (user request)
        check("bundled panorama is shipped for the current generator version",
                com.mineclone.render.PanoramaStore.bundledAvailable(
                        WorldGen.GENERATOR_VERSION, Game.PANO_SEED));
        n++;
        WorldGen g1 = new WorldGen(Game.PANO_SEED, WorldGen.TYPE_DEFAULT);
        int[] c1 = Game.pickPanoramaColumn(g1);
        check("panorama scan finds a scenic column for PANO_SEED", c1 != null);
        if (c1 == null) return n;
        System.out.println("[QaAgentA INFO] panorama viewpoint: x=" + c1[0]
                + " z=" + c1[2] + " ground=" + c1[1] + " (camera flies at "
                + (c1[1] + 7) + ")");
        check("panorama viewpoint is dry land above sea level",
                c1[1] > Config.SEA_LEVEL + 1);
        check("panorama viewpoint is not over a cave entrance",
                !g1.isEntranceColumn(c1[0], c1[2]));
        n += 2;
        // determinism: a fresh generator for the same seed must pick the
        // identical column (quit-to-title re-instances the exact same view)
        WorldGen g2 = new WorldGen(Game.PANO_SEED, WorldGen.TYPE_DEFAULT);
        int[] c2 = Game.pickPanoramaColumn(g2);
        check("panorama scan is deterministic for the same seed",
                c2 != null && c2[0] == c1[0] && c2[1] == c1[1] && c2[2] == c1[2]);
        n++;
        // generation-speed probe: the fixed-radius panorama area is rebuilt
        // through the budgeted streaming path (6 chunks/frame); a 3x3 chunk
        // sample around the viewpoint bounds the per-chunk cost
        World w = new World(Game.PANO_SEED);
        int pcx = Math.floorDiv(c1[0], Chunk.SIZE);
        int pcz = Math.floorDiv(c1[2], Chunk.SIZE);
        long t0 = System.nanoTime();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                w.generateChunk(pcx + dx, pcz + dz);
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        double perChunk = ms / 9.0;
        System.out.println("[QaAgentA INFO] panorama chunk gen sample: 9 chunks in "
                + ms + " ms (" + String.format(java.util.Locale.ROOT, "%.1f", perChunk)
                + " ms/chunk)");
        // generous guard (CI machines vary): anything above 100 ms per chunk
        // would make the title stream for minutes instead of seconds
        check("panorama chunk generation is fast enough (<100 ms/chunk)",
                perChunk < 100.0);
        n++;
        return n;
    }
}
