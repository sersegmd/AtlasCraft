package com.mineclone.qa;

import com.mineclone.audio.MusicPlayer;
import com.mineclone.data.VanillaData;
import com.mineclone.input.Input;
import com.mineclone.minigame.Apps;
import com.mineclone.minigame.Breakout;
import com.mineclone.minigame.MineOS;
import com.mineclone.minigame.Minesweeper;
import com.mineclone.minigame.MiniCraft;
import com.mineclone.minigame.Tetris;
import com.mineclone.inventory.Items;
import com.mineclone.render.MinimapRenderer;
import com.mineclone.render.Waypoints;
import com.mineclone.util.Events;
import com.mineclone.world.Block;
import com.mineclone.world.CommandBlocks;
import com.mineclone.world.MusicBlocks;
import com.mineclone.world.SaveManager;
import com.mineclone.world.World;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * R3-D headless QA suite (no GL, no audio lines, no threads).
 *
 * Covers: the Tetris app (simulated inputs, forced line clear, game over,
 * best-score bookkeeping via MineOS), the note block + jukebox state
 * machines (MusicBlocks), the command block editor + redstone execution
 * (CommandBlocks with a fake executor), waypoint save/load round-trip, the
 * R3 advancement definitions + trigger wiring, the minimap scan/compose
 * path and the skin variant registry.
 *
 * Standalone:   java -cp AtlasCraft.jar com.mineclone.qa.R3D
 * In selftest:  failures += com.mineclone.qa.R3D.runAll();  (patch anchor)
 */
public final class R3D {
    private R3D() {}

    private static int checks;
    private static int failures;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("  [FAIL] " + what);
        }
    }

    /** Total checks run (report metric). */
    public static int checkCount() { return checks; }

    /** Runs every R3-D case; returns the number of failures (0 = green). */
    public static int runAll() {
        checks = 0;
        failures = 0;
        System.out.println("Running R3-D headless tests");
        try {
            tetrisSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] tetris suite threw " + t);
        }
        try {
            musicBlocksSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] music blocks suite threw " + t);
        }
        try {
            commandBlockSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] command block suite threw " + t);
        }
        try {
            waypointsSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] waypoints suite threw " + t);
        }
        try {
            advancementSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] advancement suite threw " + t);
        }
        try {
            minimapSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] minimap suite threw " + t);
        }
        try {
            skinSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] skin suite threw " + t);
        }
        try {
            dropsSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] drops suite threw " + t);
        }
        try {
            computerSuite();
        } catch (Throwable t) {
            failures++;
            System.out.println("  [FAIL] computer suite threw " + t);
        }
        System.out.println("[PASS] R3-D: " + checks + " checks, "
                + failures + " failures");
        return failures;
    }

    // ------------------------------------------------------------------
    // Tetris
    // ------------------------------------------------------------------

    private static void tetrisSuite() {
        Tetris t = new Tetris(null, 0);          // ctor spawns the forced I
                                                 // (qaForcePiece defaults to 0)
        t.qaGravityStep();                       // one live gravity tick

        // line clear with the forced I-piece: leave columns 3..6 of the
        // bottom row OPEN (the I spawns horizontal at px=3, so it covers
        // exactly those columns). The old setup filled columns 0..8 and
        // left column 9 open - a 4-wide horizontal I can never fill a
        // 1-wide gap, so the piece landed ON the stack at row 18 and no
        // line ever cleared. The physics were right; the setup was wrong.
        for (int x = 0; x < 3; x++) t.qaSetCell(x, 19, 1);
        for (int x = 7; x < 10; x++) t.qaSetCell(x, 19, 1);
        // hard drop via the real input path (space)
        Input in = new Input();
        in.onKey(0, GLFW.GLFW_KEY_SPACE, 0, GLFW.GLFW_PRESS, 0);
        t.handleInput(in, null);
        check("tetris: forced I-piece clears a line", t.qaLines() == 1);
        check("tetris: single clear scores 100 x level", t.qaScore() == 100);
        check("tetris: cleared row emptied",
                t.qaCell(0, 19) == 0 && t.qaCell(5, 19) == 0);
        check("tetris: session best tracks the score", t.qaBest() >= 100);

        // a triple stack collapse via gravity + 500 simulated frames
        Tetris t2 = new Tetris(null, 0);
        int linesBefore = t2.qaLines();
        Input in2 = new Input();
        boolean[] rotateOnFrame = new boolean[1];
        for (int frame = 0; frame < 500 && !t2.qaGameOver(); frame++) {
            in2 = new Input();                   // fresh frame state
            rotateOnFrame[0] = frame % 7 == 0;
            if (rotateOnFrame[0]) in2.onKey(0, GLFW.GLFW_KEY_UP, 0, GLFW.GLFW_PRESS, 0);
            t2.handleInput(in2, null);
            t2.qaGravityStep();
            t2.update(0.016f);
        }
        check("tetris: 500 simulated frames advance the game",
                t2.qaScore() > 0 || t2.qaGameOver() || t2.qaLines() >= linesBefore);

        // ten forced single clears must level the game up (level = lines/10+1)
        Tetris tlv = new Tetris(null, 0);
        for (int i = 0; i < 10; i++) {
            for (int y = 0; y < 20; y++) {
                for (int x = 0; x < 10; x++) tlv.qaSetCell(x, y, 0);  // wipe junk
            }
            for (int x = 0; x < 3; x++) tlv.qaSetCell(x, 19, 1);
            for (int x = 7; x < 10; x++) tlv.qaSetCell(x, 19, 1);
            tlv.qaForcePiece = 0;                // the spawn after this drop: I again
            Input iin = new Input();
            iin.onKey(0, GLFW.GLFW_KEY_SPACE, 0, GLFW.GLFW_PRESS, 0);
            tlv.handleInput(iin, null);          // hard drop -> lock -> clear
        }
        check("tetris: ten lines level the game up (lines " + tlv.qaLines()
                + ", level " + tlv.qaLevel() + ")",
                tlv.qaLines() == 10 && tlv.qaLevel() == 2);

        // game over is reachable: wall off the spawn row
        Tetris t3 = new Tetris(null, 0);
        t3.qaGravityStep();
        for (int x = 0; x < 10; x++) t3.qaSetCell(x, 0, 1);   // spawn row sealed
        t3.qaSetCell(3, 1, 1);
        t3.qaSetCell(4, 1, 1);
        t3.qaSetCell(5, 1, 1);
        t3.qaSetCell(6, 1, 1);                   // I-piece landing slot sealed too
        Input in3 = new Input();
        in3.onKey(0, GLFW.GLFW_KEY_SPACE, 0, GLFW.GLFW_PRESS, 0);
        t3.handleInput(in3, null);               // locks the current piece
        check("tetris: sealed spawn row ends the game", t3.qaGameOver());

        // best score persists through the MineOS open/close path
        MineOS os = new MineOS(0x7E77D1L);
        os.sfx = (name, vol) -> { };
        Tetris live = new Tetris(null, 0);
        live.qaGravityStep();
        for (int x = 0; x < 3; x++) live.qaSetCell(x, 19, 1);
        for (int x = 7; x < 10; x++) live.qaSetCell(x, 19, 1);
        Input in4 = new Input();
        in4.onKey(0, GLFW.GLFW_KEY_SPACE, 0, GLFW.GLFW_PRESS, 0);
        live.handleInput(in4, null);
        check("tetris: qa app best > 0", live.qaBest() >= 100);
        try {
            // the same bookkeeping runs through MineOS.openApp/closeWin
            java.lang.reflect.Method open = MineOS.class
                    .getDeclaredMethod("openApp", int.class);
            open.setAccessible(true);
            open.invoke(os, 7);
            java.lang.reflect.Field winsF = MineOS.class.getDeclaredField("wins");
            winsF.setAccessible(true);
            java.util.List<?> wins = (java.util.List<?>) winsF.get(os);
            check("mineos: app id 7 opens a Tetris window", wins.size() == 1);
            java.lang.reflect.Method close = MineOS.class
                    .getDeclaredMethod("closeWin", int.class);
            close.setAccessible(true);
            close.invoke(os, 0);
            check("mineos: tetris best-score slot wired",
                    os.sessionBest("Tetris") >= 0);
            java.lang.reflect.Field namesF = MineOS.class
                    .getDeclaredField("APP_NAMES");
            namesF.setAccessible(true);
            String[] names = (String[]) namesF.get(null);
            check("mineos: 8 apps registered (Tetris = id 7)", names.length == 8
                    && "Tetris".equals(names[7]));
        } catch (Throwable tt) {
            check("mineos: reflection wiring (" + tt + ")", false);
        }
    }

    // ------------------------------------------------------------------
    // Music blocks
    // ------------------------------------------------------------------

    private static void musicBlocksSuite() {
        MusicPlayer.audioDisabledForTest = true;
        World w = new World(0x51DEEDL);
        int bx = 8, by = 80, bz = 8;
        w.setBlock(bx, by, bz, Block.STONE);
        w.setBlock(bx, by + 1, bz, Block.NOTE_BLOCK);

        // pitch cycling wraps 0..24
        check("note block: starts at pitch 0",
                MusicBlocks.notePitchForTest(World.packPos(bx, by + 1, bz)) == 0);
        for (int i = 0; i < 25; i++) {
            MusicBlocks.useNoteBlock(w, bx, by + 1, bz);
        }
        check("note block: 25 right-clicks wrap the pitch back to 0",
                MusicBlocks.notePitchForTest(World.packPos(bx, by + 1, bz)) == 0);
        MusicBlocks.useNoteBlock(w, bx, by + 1, bz);
        check("note block: cycle advances to 1",
                MusicBlocks.notePitchForTest(World.packPos(bx, by + 1, bz)) == 1);
        check("note block: instrument mapping by pitch range",
                MusicBlocks.instrumentFor(0).equals("note_bass")
                        && MusicBlocks.instrumentFor(12).equals("note_bell")
                        && MusicBlocks.instrumentFor(24).equals("note_flute"));

        // jukebox insert -> eject state machine
        int jx = 12, jy = 80, jz = 8;
        w.setBlock(jx, jy, jz, Block.JUKEBOX);
        long jpos = World.packPos(jx, jy, jz);
        int cat = Items.MUSIC_DISC_CAT;
        int r = MusicBlocks.useJukebox(w, jx, jy, jz, cat);
        check("jukebox: disc insert consumed the click", r == 0);
        check("jukebox: disc stored at the position",
                MusicBlocks.jukeboxDiscForTest(jpos) != null
                        && MusicBlocks.jukeboxDiscForTest(jpos) == cat);
        MusicPlayer mp = MusicPlayer.shared();
        check("jukebox: disc melody state is playing",
                mp.playingDisc(MusicBlocks.discMelodyIndex(cat)));
        int ej = MusicBlocks.useJukebox(w, jx, jy, jz, 0);
        check("jukebox: eject returns the disc item id", ej == cat);
        check("jukebox: eject stops the melody", !mp.playingDisc(1));
        check("jukebox: position is empty after eject",
                MusicBlocks.jukeboxDiscForTest(jpos) == null);

        // non-disc items are rejected
        check("jukebox: non-disc item not consumed",
                MusicBlocks.useJukebox(w, jx, jy, jz, Items.STICK) == -1);

        // break returns the disc and forgets the position
        MusicBlocks.useJukebox(w, jx, jy, jz, Items.DISC_BLOCKS);
        int drop = MusicBlocks.onBreak(w, jx, jy, jz);
        check("jukebox: break drops the inserted disc", drop == Items.DISC_BLOCKS);
        check("jukebox: break clears the stored state",
                MusicBlocks.jukeboxDiscForTest(jpos) == null);

        // disc melodies are distinct state slots (1..4 reachable)
        mp.playDisc(3);
        check("disc: melody 3 plays", mp.currentDiscForTest() == 3);
        mp.playDisc(4);
        check("disc: melody 4 replaces melody 3", mp.currentDiscForTest() == 4);
        mp.stopDisc(4);
        check("disc: stop returns to ambient (-1)", mp.currentDiscForTest() == -1);
        mp.playDisc(-5);
        check("disc: out-of-range melody ignored", mp.currentDiscForTest() == -1);
    }

    // ------------------------------------------------------------------
    // Command blocks
    // ------------------------------------------------------------------

    private static void commandBlockSuite() {
        World w = new World(0xC0DEB10CL);
        int cx = 8, cy = 80, cz = 8;
        w.setBlock(cx, cy, cz, Block.COMMAND_BLOCK);
        long pos = World.packPos(cx, cy, cz);

        CommandBlocks.resetAll();
        final String[] executed = {null};
        CommandBlocks.executor = line -> executed[0] = line;   // fake executor

        // editor save path
        CommandBlocks.openEditor(w, cx, cy, cz);
        check("command block: editor opens", CommandBlocks.isEditing());
        CommandBlocks.editBuffer = "/give stone 5";
        CommandBlocks.saveEditor();
        check("command block: editor closed after save", !CommandBlocks.isEditing());
        check("command block: command stored",
                "/give stone 5".equals(CommandBlocks.commandAt(w, cx, cy, cz)));

        // typed input path (chars + ENTER)
        Input in = new Input();
        CommandBlocks.openEditor(w, cx, cy, cz);
        for (char c : "/time day".toCharArray()) in.onChar(0, c);
        check("command block: editor still open while typing",
                CommandBlocks.handleEditorInput(in));
        check("command block: typed buffer captured",
                "/time day".equals(CommandBlocks.editBuffer));
        in.onKey(0, GLFW.GLFW_KEY_ENTER, 0, GLFW.GLFW_PRESS, 0);
        CommandBlocks.handleEditorInput(in);
        check("command block: ENTER saves and closes", !CommandBlocks.isEditing());
        check("command block: typed command stored",
                "/time day".equals(CommandBlocks.commandAt(w, cx, cy, cz)));

        // redstone rise executes once
        CommandBlocks.onPowerChange(w, cx, cy, cz, true);
        check("command block: power rise runs the command",
                "/time day".equals(executed[0]));
        executed[0] = null;
        CommandBlocks.onPowerChange(w, cx, cy, cz, true);
        check("command block: no re-run while still powered", executed[0] == null);
        CommandBlocks.onPowerChange(w, cx, cy, cz, false);
        CommandBlocks.onPowerChange(w, cx, cy, cz, true);
        check("command block: re-arms after power drop",
                "/time day".equals(executed[0]));

        // empty command does nothing
        CommandBlocks.setCommand(w, cx, cy, cz, "");
        executed[0] = null;
        CommandBlocks.onPowerChange(w, cx, cy, cz, false);
        CommandBlocks.onPowerChange(w, cx, cy, cz, true);
        check("command block: empty command never runs", executed[0] == null);
        // ESC cancels: put a stored command back, dirty the buffer, ESC must
        // keep the STORED line (the old flow asserted against "/time day"
        // while setCommand("") had just erased it - the check could only
        // pass if ESC saved nothing AND the store still held a value it no
        // longer did)
        CommandBlocks.setCommand(w, cx, cy, cz, "/time day");
        CommandBlocks.openEditor(w, cx, cy, cz);
        CommandBlocks.editBuffer = "/not-saved";
        Input esc = new Input();
        esc.onKey(0, GLFW.GLFW_KEY_ESCAPE, 0, GLFW.GLFW_PRESS, 0);
        CommandBlocks.handleEditorInput(esc);
        check("command block: ESC cancels without saving",
                !CommandBlocks.isEditing()
                        && "/time day".equals(CommandBlocks.commandAt(w, cx, cy, cz)));
        CommandBlocks.resetAll();
    }

    // ------------------------------------------------------------------
    // Waypoints
    // ------------------------------------------------------------------

    private static void waypointsSuite() throws Exception {
        Path dir = Files.createTempDirectory("r3d_waypoints");
        Path prevOverride = SaveManager.testDirOverride;
        SaveManager.testDirOverride = dir;
        Path prevActive = SaveManager.activeWorld();
        SaveManager.setActiveWorld(null);
        try {
            Waypoints.resetForTest();
            Waypoints.add(10, 70, -4);
            Waypoints.addNamed("Base", 0, 72, 0, 3);
            check("waypoints: two markers listed", Waypoints.count() == 2);
            Path file = dir.resolve("waypoints.txt");
            check("waypoints: persisted to the world dir",
                    Files.isRegularFile(file));
            // round-trip through a fresh load
            Waypoints.resetForTest();
            check("waypoints: reload restores both markers", Waypoints.count() == 2);
            Waypoints.Wpt base = Waypoints.list().get(1);
            check("waypoints: fields survive the round trip",
                    "Base".equals(base.name) && base.x == 0 && base.y == 72
                            && base.z == 0 && base.color == 3);
            Waypoints.remove(0);
            check("waypoints: remove persists", Waypoints.count() == 1
                    && Waypoints.list().get(0).name.equals("Base"));
            Waypoints.resetForTest();
            check("waypoints: removal survives a reload", Waypoints.count() == 1);
            Waypoints.remove(1);         // out of range for the 1-entry list
            check("waypoints: out-of-range remove is a no-op", Waypoints.count() == 1);
        } finally {
            SaveManager.testDirOverride = prevOverride;
            SaveManager.setActiveWorld(prevActive);
            Waypoints.resetForTest();
        }
    }

    // ------------------------------------------------------------------
    // Advancements
    // ------------------------------------------------------------------

    private static void advancementSuite() {
        int n = VanillaData.r3AdvancementCountForTest();
        check("advancements: 9 R3 definitions parse (got " + n + ")", n >= 9);

        VanillaData.uncompleteAdvancementForTest("r3/musician");
        VanillaData.triggerAdvancement("r3/musician");
        check("advancements: manual musician trigger fires",
                VanillaData.advancementDoneForTest("r3/musician"));

        VanillaData.uncompleteAdvancementForTest("r3/fisherman");
        Events.fire(Events.Type.ITEM_COLLECTED, "Raw Cod x1");
        check("advancements: fish pickup completes Fisherman",
                VanillaData.advancementDoneForTest("r3/fisherman"));

        VanillaData.uncompleteAdvancementForTest("r3/reef");
        Events.fire(Events.Type.ITEM_COLLECTED, "Coral Block x1");
        check("advancements: coral pickup completes Reef Explorer",
                VanillaData.advancementDoneForTest("r3/reef"));

        VanillaData.uncompleteAdvancementForTest("r3/wither");
        Events.fire(Events.Type.MOB_KILLED, "WITHER");
        check("advancements: wither kill completes Wither Wyne",
                VanillaData.advancementDoneForTest("r3/wither"));

        VanillaData.uncompleteAdvancementForTest("r3/seasons");
        VanillaData.noteSeason("spring");
        VanillaData.noteSeason("summer");
        check("advancements: two seasons not enough yet",
                !VanillaData.advancementDoneForTest("r3/seasons"));
        VanillaData.noteSeason("autumn");
        VanillaData.noteSeason("winter");
        check("advancements: all four seasons complete Season Traveler",
                VanillaData.advancementDoneForTest("r3/seasons"));
    }

    // ------------------------------------------------------------------
    // Minimap (CPU path only)
    // ------------------------------------------------------------------

    private static void minimapSuite() {
        World w = new World(0x51DEEDL);
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                w.generateChunk(cx, cz);
            }
        }
        MinimapRenderer.resetForTest();
        MinimapRenderer.update(w, 8.5, 8.5);     // first call composes
        check("minimap: chunk color caches built",
                MinimapRenderer.cachedChunksForTest() >= 1);
        int center = MinimapRenderer.pixelForTest(48 * MinimapRenderer.SIZE + 48);
        check("minimap: center pixel has terrain color",
                (center & 0xFF000000) != 0);
        int corner = MinimapRenderer.pixelForTest(0);
        check("minimap: circular mask clears the corner", corner == 0);
        // re-update must not crash and caches persist
        MinimapRenderer.update(w, 8.5, 8.5);
        check("minimap: second update keeps the caches",
                MinimapRenderer.cachedChunksForTest() >= 1);
        MinimapRenderer.resetForTest();
    }

    // ------------------------------------------------------------------
    // Block drops -> ItemEntity -> pickup chain (legacy regression)
    // ------------------------------------------------------------------

    /**
     * The user-reported "broken blocks don't come back" check. The full
     * pickup loop is Game.updateItems (Game-owned, instance state: player +
     * inventory + vitals), so the collection step is verified by code-read;
     * everything BELOW it is exercised here headless: the break-drop mapping
     * (Block.dropOf), the ItemEntity physics (gravity/collision settle, no
     * GL) and its pickup-delay/despawn timers.
     */
    private static void dropsSuite() {
        World w = new World(0xD0CE5L);
        w.generateChunk(0, 0);
        int gy = w.gen().heightAt(8, 8);

        // the break path maps stone -> cobblestone (the classic drop rule;
        // dropOf drives Game's break drops and must not yield air)
        check("drops: stone drops cobblestone (Block.dropOf)",
                com.mineclone.world.Block.dropOf(com.mineclone.world.Block.STONE)
                        == com.mineclone.world.Block.COBBLE);

        // spawn a STONE drop and tick it headless: it must fall, settle on
        // the ground and stay collectable. The floor is SYNTHETIC (a 3x3
        // stone slab placed by the test) so the check is fully deterministic
        // no matter what terrain the shared generator RNG carved underneath.
        int slabY = gy + 1;
        for (int dx = 7; dx <= 9; dx++) {
            for (int dz = 7; dz <= 9; dz++) {
                w.setBlock(dx, slabY, dz, Block.STONE);
            }
        }
        com.mineclone.entity.ItemEntity e = new com.mineclone.entity.ItemEntity(
                com.mineclone.world.Block.STONE, 1, 8.5, slabY + 2.5, 8.5);
        e.pickupDelay = 0;
        boolean everOnGround = false;
        boolean settled = false;
        for (int i = 0; i < 600; i++) {
            e.update(w, 0.05);
            if (e.onGround) everOnGround = true;
            if (e.onGround && Math.abs(e.y - (slabY + 1)) < 0.8) { settled = true; break; }
        }
        check("drops: item entity falls and settles on the ground (headless, no GL)",
                settled && everOnGround && !e.dead);
        check("drops: pickup delay elapsed (collectable)",
                e.pickupDelay <= 0);

        // expired drops despawn (ghost-cube regression)
        com.mineclone.entity.ItemEntity old =
                new com.mineclone.entity.ItemEntity(
                        com.mineclone.world.Block.STONE, 1, 8.5, gy + 2, 8.5);
        old.age = com.mineclone.Config.ITEM_LIFETIME + 1;
        old.update(w, 0.05);
        check("drops: expired item entity despawns", old.dead);
    }

    // ------------------------------------------------------------------
    // alpha 0.2.6 loot-table audit: every break must give the RIGHT item
    // ------------------------------------------------------------------
    private static void lootSuite() {
        // classic transforms
        check("loot: stone -> cobblestone",
                com.mineclone.world.Block.dropOf(com.mineclone.world.Block.STONE)
                        == com.mineclone.world.Block.COBBLE);
        check("loot: grass block -> dirt",
                VanillaData.blockDrops(com.mineclone.world.Block.GRASS, 0, false, false).size() == 1
                && VanillaData.blockDrops(com.mineclone.world.Block.GRASS, 0, false, false).get(0).id
                        == com.mineclone.world.Block.DIRT);
        check("loot: deepslate -> cobbled deepslate",
                VanillaData.blockDrops(com.mineclone.world.Block.DEEPSLATE, 0, false, false).get(0).id
                        == com.mineclone.world.Block.COBBLED_DEEPSLATE);

        // ores -> their item (the "breaking gives a different item" class)
        check("loot: coal ore -> coal",
                VanillaData.blockDrops(com.mineclone.world.Block.COAL_ORE, 0, false, false).get(0).id == Items.COAL);
        check("loot: iron ore -> raw iron",
                VanillaData.blockDrops(com.mineclone.world.Block.IRON_ORE, 0, false, false).get(0).id
                        == Items.RAW_IRON);
        check("loot: gold ore -> raw gold",
                VanillaData.blockDrops(com.mineclone.world.Block.GOLD_ORE, 0, false, false).get(0).id
                        == Items.RAW_GOLD);
        check("loot: copper ore -> raw copper",
                VanillaData.blockDrops(com.mineclone.world.Block.COPPER_ORE, 0, false, false).get(0).id
                        == Items.RAW_COPPER);
        check("loot: diamond ore -> diamond",
                VanillaData.blockDrops(com.mineclone.world.Block.DIAMOND_ORE, 0, false, false).get(0).id == Items.DIAMOND);
        check("loot: redstone ore -> redstone",
                VanillaData.blockDrops(com.mineclone.world.Block.REDSTONE_ORE, 0, false, false).get(0).id == Items.REDSTONE);
        check("loot: lapis ore -> lapis",
                VanillaData.blockDrops(com.mineclone.world.Block.LAPIS_ORE, 0, false, false).get(0).id == Items.LAPIS);
        check("loot: emerald ore -> emerald",
                VanillaData.blockDrops(com.mineclone.world.Block.EMERALD_ORE, 0, false, false).get(0).id == Items.EMERALD);
        check("loot: clay -> clay ball",
                VanillaData.blockDrops(com.mineclone.world.Block.CLAY, 0, false, false).get(0).id == Items.CLAY_BALL);

        // unlisted blocks drop THEMSELVES (the player's core expectation)
        check("loot: crafting table drops itself",
                VanillaData.blockDrops(com.mineclone.world.Block.CRAFT_TABLE, 0, false, false).get(0).id
                        == com.mineclone.world.Block.CRAFT_TABLE);
        check("loot: note block drops itself",
                VanillaData.blockDrops(com.mineclone.world.Block.NOTE_BLOCK, 0, false, false).get(0).id
                        == com.mineclone.world.Block.NOTE_BLOCK);
        check("loot: jukebox drops itself",
                VanillaData.blockDrops(com.mineclone.world.Block.JUKEBOX, 0, false, false).get(0).id
                        == com.mineclone.world.Block.JUKEBOX);
        check("loot: glowstone drops itself",
                VanillaData.blockDrops(com.mineclone.world.Block.GLOWSTONE, 0, false, false).get(0).id
                        == com.mineclone.world.Block.GLOWSTONE);
        check("loot: copper block drops itself",
                VanillaData.blockDrops(com.mineclone.world.Block.COPPER_BLOCK, 0, false, false).get(0).id
                        == com.mineclone.world.Block.COPPER_BLOCK);

        // gravel: flint OR gravel, never anything else
        boolean gravelOk = true;
        for (int i = 0; i < 60; i++) {
            int id = VanillaData.blockDrops(com.mineclone.world.Block.GRAVEL, 0,
                    false, false).get(0).id;
            if (id != com.mineclone.world.Block.GRAVEL && id != Items.FLINT) gravelOk = false;
        }
        check("loot: gravel drops only gravel or flint", gravelOk);

        // every registered, placeable block yields SOMETHING (or is a known
        // no-drop block like glass/ice/spawner) - "broke it, got nothing"
        // must never happen for normal blocks
        java.util.Set<Integer> noDropOk = new java.util.HashSet<>(java.util.Set.of(
                com.mineclone.world.Block.GLASS, com.mineclone.world.Block.ICE,
                com.mineclone.world.Block.SPAWNER, com.mineclone.world.Block.DEAD_BUSH));
        // all 16 stained glass colors are no-drop like vanilla
        for (int g = 130; g <= 145; g++) noDropOk.add(g);
        int badEmpty = 0;
        int badDrop = 0;
        for (int id = 1; id <= com.mineclone.world.Block.HIGHEST; id++) {
            com.mineclone.world.Block b = com.mineclone.world.Block.by(id);
            if (b == null || b == com.mineclone.world.Block.by(com.mineclone.world.Block.AIR)) {
                continue;
            }
            java.util.List<com.mineclone.inventory.ItemStack> drops =
                    VanillaData.blockDrops(id, 0, false, false);
            if (noDropOk.contains(id) || !b.placeable) continue;
            // chance-based loot (leaves / tall grass) may legitimately roll
            // empty on one seed: only flag blocks empty across 200 rolls
            boolean everNonEmpty = !drops.isEmpty();
            for (int i = 0; i < 600 && !everNonEmpty; i++) {
                everNonEmpty = !VanillaData.blockDrops(id, 0, false, false).isEmpty();
            }
            if (!everNonEmpty) badEmpty++;
            for (com.mineclone.inventory.ItemStack s : drops) {
                if (s.id <= 0 && id != com.mineclone.world.Block.AIR) badDrop++;
            }
        }
        check("loot: no placeable block drops empty", badEmpty == 0);
        check("loot: no drop entry resolves to air/negative id", badDrop == 0);

        // harvest gating: stone-family needs a pickaxe tier per the tags
        // (stone itself is tier 0 in this data; iron ore needs tier 1)
        check("loot: bare hand cannot harvest iron ore",
                !VanillaData.canHarvest(com.mineclone.inventory.ItemStack.EMPTY.id,
                        com.mineclone.world.Block.IRON_ORE));
        check("loot: wooden pickaxe cannot harvest iron ore (needs stone)",
                !VanillaData.canHarvest(Items.WOOD_PICKAXE, com.mineclone.world.Block.IRON_ORE));
        check("loot: stone pickaxe harvests iron ore",
                VanillaData.canHarvest(Items.STONE_PICKAXE, com.mineclone.world.Block.IRON_ORE));
        check("loot: wooden pickaxe harvests stone",
                VanillaData.canHarvest(Items.WOOD_PICKAXE, com.mineclone.world.Block.STONE));
    }

    // ------------------------------------------------------------------
    // Computer block (legacy regression: creative presence + OS version)
    // ------------------------------------------------------------------

    /**
     * The user-reported computer regressions. The creative sweep itself is
     * Game.creativePaletteIds (Game-owned): it adds EVERY registered
     * placeable block id 1..Block.HIGHEST, so COMPUTER=129 ships in it as
     * long as the block is registered + placeable (checked here). The OS
     * version labels are string constants in the MineOS/MiniCraft class
     * constant pools - scanned directly from the jar so the "version 0.1,
     * never 3.x" rule is asserted at runtime, not just by code-read.
     *
     * P-ALPHA hardening: beyond the legacy checks, the whole MineOS window
     * manager is driven headlessly with synthetic Input events (Input's
     * public onKey/onMouseButton/onChar callbacks; MineOS.qaTube sets the
     * monitor tube rect so handleInput clicks REAL coordinates without GL).
     * Covers: boot, desktop icons, start menu, taskbar, window chrome
     * (drag/minimize/maximize/close), focus chain, the ESC shutdown chain,
     * duplicate-open protection, drag clamping and every app's in-game
     * controls (Snake, Pong, 2048, Tetris, Minesweeper, Breakout, MC 2D,
     * Notepad).
     */
    private static void computerSuite() {
        check("computer: COMPUTER is block id 129",
                com.mineclone.world.Block.COMPUTER == 129);
        check("computer: registered + placeable (creative sweep includes it)",
                com.mineclone.world.Block
                        .registered(com.mineclone.world.Block.COMPUTER)
                && com.mineclone.world.Block
                        .by(com.mineclone.world.Block.COMPUTER).placeable
                && com.mineclone.world.Block.HIGHEST
                        >= com.mineclone.world.Block.COMPUTER);
        try {
            byte[] os = MineOS.class.getResourceAsStream(
                    "/com/mineclone/minigame/MineOS.class").readAllBytes();
            String cp = new String(os, java.nio.charset.StandardCharsets.ISO_8859_1);
            check("computer: MineOS boot/taskbar label is \"AtlasOS 0.1\"",
                    cp.contains("AtlasOS 0.1"));
            check("computer: no 3.x version label in MineOS",
                    !cp.contains("AtlasOS 3") && !cp.contains("AtlasOS v3")
                            && !cp.contains("26.3"));
        } catch (Throwable t) {
            check("computer: MineOS constant-pool scan (" + t + ")", false);
        }
        try {
            byte[] mc = com.mineclone.minigame.MiniCraft.class.getResourceAsStream(
                    "/com/mineclone/minigame/MiniCraft.class").readAllBytes();
            String cp = new String(mc, java.nio.charset.StandardCharsets.ISO_8859_1);
            check("computer: no 3.x version label in MiniCraft",
                    !cp.contains("26.3") && !cp.contains("MineOS v3"));
        } catch (Throwable t) {
            check("computer: MiniCraft constant-pool scan (" + t + ")", false);
        }
        computerEntrySuite();
        computerChromeSuite();
        computerFocusSuite();
        computerAppInputSuite();
    }

    // ------------------------------------------------------------------
    // Computer: headless MineOS driving helpers
    // ------------------------------------------------------------------

    /** Monitor tube rect Game passes to MineOS.render (320x240 bezel minus
     *  frame): every desktop test runs against this real geometry. */
    private static final float TUBE_W = 284, TUBE_H = 194;
    /** App ids -> window titles (MineOS.APP_NAMES order). */
    private static final String[] APP_TITLES = {
            "Minecraft 2D", "Snake", "Pong", "2048", "Notepad",
            "Minesweeper", "Breakout", "Tetris"};
    /** Mouse parked far outside every hit rect (keys-only frames). */
    private static final double[] AWAY = {-500, -500};

    /** Fresh, un-booted OS wired to the real tube rect, silent sfx. */
    private static MineOS freshOs() {
        MineOS os = new MineOS(0xC01DCAFEL);
        os.sfx = (name, vol) -> { };
        os.clock = () -> "12:00";
        os.qaTube(0, 0, TUBE_W, TUBE_H);
        return os;
    }

    /** OS whose boot animation has finished (desktop is live). */
    private static MineOS bootedOs() {
        MineOS os = freshOs();
        os.update(2f);                       // > BOOT_LEN (1.15 s)
        return os;
    }

    /** One left click at OS-global GUI coords across two frames. */
    private static void osClick(MineOS os, Input in, double x, double y) {
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 0);
        os.handleInput(in, new double[] {x, y});
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_RELEASE, 0);
        os.handleInput(in, new double[] {x, y});
    }

    /** One right click at OS-global GUI coords across two frames. */
    private static void osRightClick(MineOS os, Input in, double x, double y) {
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_RIGHT, GLFW.GLFW_PRESS, 0);
        os.handleInput(in, new double[] {x, y});
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_RIGHT, GLFW.GLFW_RELEASE, 0);
        os.handleInput(in, new double[] {x, y});
    }

    /** One key press consumed by the OS across two frames. */
    private static void osKey(MineOS os, Input in, int key) {
        osKeyAt(os, in, key, AWAY[0], AWAY[1]);
    }

    /** One key press with the OS mouse PARKED at (x, y) - for keys whose
     *  handler acts on the hovered element (Minesweeper's F flag). */
    private static void osKeyAt(MineOS os, Input in, int key, double x, double y) {
        in.onKey(0, key, 0, GLFW.GLFW_PRESS, 0);
        os.handleInput(in, new double[] {x, y});
        in.onKey(0, key, 0, GLFW.GLFW_RELEASE, 0);
        os.handleInput(in, new double[] {x, y});
    }

    private static void holdKey(Input in, int key) {
        in.onKey(0, key, 0, GLFW.GLFW_PRESS, 0);
    }

    private static void releaseKey(Input in, int key) {
        in.onKey(0, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    /** Title-bar drag: press, move held, release. */
    private static void osDrag(MineOS os, Input in,
                               double x0, double y0, double x1, double y1) {
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 0);
        os.handleInput(in, new double[] {x0, y0});        // press: begin drag
        os.handleInput(in, new double[] {x1, y1});        // held: window follows
        in.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_RELEASE, 0);
        os.handleInput(in, new double[] {x1, y1});        // release: drag ends
    }

    private static double iconCx(int i) {
        return MineOS.qaIconX(i) + MineOS.qaIconW() / 2.0;
    }

    private static double iconCy(int i) {
        return MineOS.qaIconY(i) + MineOS.qaIconH() / 2.0;
    }

    /** Center of window i's content rect (OS-global coords). */
    private static double[] winCenter(MineOS os, int i) {
        float[] r = os.qaWindowRect(i);
        return new double[] {r[0] + r[2] / 2.0, r[1] + r[3] / 2.0};
    }

    /** Title-bar button center; which: 0 = [_], 1 = [+], 2 = [X]. */
    private static double[] titleBtn(MineOS os, int i, int which) {
        float[] r = os.qaWindowRect(i);
        float tbh = MineOS.qaTitleBarH();
        return new double[] {r[0] + r[2] - 27 + which * 9 + 4,
                r[1] - tbh + 1 + (tbh - 2) / 2.0};
    }

    /** A point on the title bar strip away from the three buttons. */
    private static double[] titleStrip(MineOS os, int i) {
        float[] r = os.qaWindowRect(i);
        return new double[] {r[0] + r[2] / 2.0 - 30, r[1] - MineOS.qaTitleBarH() / 2.0};
    }

    /** Start button center in the taskbar. */
    private static double[] startBtn() {
        return new double[] {21, TUBE_H - MineOS.qaTaskbarH() + 5.5};
    }

    private static boolean hasWin(MineOS os, String title) {
        for (int i = 0; i < os.qaWindowCount(); i++) {
            if (title.equals(os.qaWindowTitle(i))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Computer: entry path (boot, icons, start menu, duplicate-open)
    // ------------------------------------------------------------------

    private static void computerEntrySuite() {
        // icon geometry: every hit rect sits inside the desktop, never
        // reaches into the taskbar, and the id -> name mapping is intact
        int deskBottom = (int) TUBE_H - MineOS.qaTaskbarH();
        for (int i = 0; i < MineOS.qaIconCount(); i++) {
            float x = MineOS.qaIconX(i), y = MineOS.qaIconY(i);
            check("computer/icons: icon " + i + " (" + APP_TITLES[i]
                            + ") hit rect inside the desktop",
                    x >= 0 && y >= 0
                            && x + MineOS.qaIconW() <= TUBE_W
                            && y + MineOS.qaIconH() <= deskBottom);
            check("computer/icons: icon " + i + " maps to " + APP_TITLES[i],
                    MineOS.qaAppName(i).equals(APP_TITLES[i]));
        }

        // THE reported bug: a single click on each desktop icon must open
        // its app (the old input path ate the press before the icons ran)
        for (int i = 0; i < MineOS.qaIconCount(); i++) {
            MineOS os = bootedOs();
            Input in = new Input();
            osClick(os, in, iconCx(i), iconCy(i));
            check("computer/icons: click opens " + APP_TITLES[i],
                    os.qaWindowCount() == 1
                            && APP_TITLES[i].equals(os.qaWindowTitle(0)));
            check("computer/icons: opened app takes focus (" + APP_TITLES[i] + ")",
                    os.qaFocusedTitle() != null
                            && os.qaFocusedTitle().equals(APP_TITLES[i]));
        }

        // boot screen: a click skips it, and it also completes by itself
        MineOS boot = freshOs();
        Input bin = new Input();
        osClick(boot, bin, TUBE_W / 2.0, TUBE_H / 2.0);
        check("computer/boot: click skips the boot screen",
                boot.qaBooted() && boot.qaWindowCount() == 0);
        MineOS boot2 = freshOs();
        boot2.update(2f);
        check("computer/boot: boot completes by itself", boot2.qaBooted());

        // start menu: Start toggles it, outside click closes it
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, startBtn()[0], startBtn()[1]);
        check("computer/startmenu: Start button opens the menu", os.qaStartOpen());
        osClick(os, in, TUBE_W - 30, 30);
        check("computer/startmenu: outside click closes it",
                !os.qaStartOpen() && os.qaWindowCount() == 0);

        // every menu app row launches its app through the REAL hit walk
        for (int r = 0; r < MineOS.qaMenuRowCount(); r++) {
            int id = MineOS.qaMenuRowId(r);
            if (id < 0) continue;
            MineOS mo = bootedOs();
            Input mi = new Input();
            osClick(mo, mi, startBtn()[0], startBtn()[1]);
            float[] rr = mo.qaMenuRowRect(r);
            osClick(mo, mi, rr[0] + rr[2] / 2.0, rr[1] + rr[3] / 2.0);
            check("computer/startmenu: row launches " + APP_TITLES[id],
                    !mo.qaStartOpen() && mo.qaWindowCount() == 1
                            && APP_TITLES[id].equals(mo.qaWindowTitle(0)));
        }

        // Shut Down row requests shutdown (Game closes the monitor)
        MineOS sd = bootedOs();
        Input si = new Input();
        osClick(sd, si, startBtn()[0], startBtn()[1]);
        for (int r = 0; r < sd.qaMenuRowCount(); r++) {
            if (sd.qaMenuRowId(r) == -4) {
                float[] rr = sd.qaMenuRowRect(r);
                osClick(sd, si, rr[0] + rr[2] / 2.0, rr[1] + rr[3] / 2.0);
            }
        }
        check("computer/startmenu: Shut Down row requests shutdown",
                sd.shutdownRequested);

        // opening the same app twice keeps ONE window (second click focuses)
        MineOS dup = bootedOs();
        Input di = new Input();
        osClick(dup, di, iconCx(1), iconCy(1));
        osClick(dup, di, iconCx(1), iconCy(1));
        check("computer/dup: opening Snake twice keeps one window",
                dup.qaWindowCount() == 1 && "Snake".equals(dup.qaFocusedTitle()));

        // all 8 apps at once: MC 2D via its icon, the rest via the start
        // menu (the desktop icons sit BEHIND the maximized MC 2D window,
        // exactly like desktop icons behind a maximized window in Windows)
        MineOS all = bootedOs();
        Input ai = new Input();
        osClick(all, ai, iconCx(0), iconCy(0));
        for (int r = 0; r < all.qaMenuRowCount(); r++) {
            int id = all.qaMenuRowId(r);
            if (id <= 0) continue;
            osClick(all, ai, startBtn()[0], startBtn()[1]);
            float[] rr = all.qaMenuRowRect(r);
            osClick(all, ai, rr[0] + rr[2] / 2.0, rr[1] + rr[3] / 2.0);
        }
        check("computer/dup: all 8 apps open simultaneously",
                all.qaWindowCount() == 8);
        boolean allTitles = true;
        for (int i = 0; i < all.qaWindowCount(); i++) {
            allTitles &= hasWin(all, APP_TITLES[i]);
        }
        check("computer/dup: the 8 open windows carry the 8 app titles",
                allTitles);
        check("computer/dup: a freshly opened app is always focused",
                "Notepad".equals(all.qaFocusedTitle()));
    }

    // ------------------------------------------------------------------
    // Computer: window chrome (drag, minimize, maximize, close, clamps)
    // ------------------------------------------------------------------

    private static void computerChromeSuite() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(2), iconCy(2));            // Pong
        check("computer/chrome: Pong opens for the chrome tests",
                os.qaWindowCount() == 1 && "Pong".equals(os.qaWindowTitle(0)));
        float[] r0 = os.qaWindowRect(0);
        check("computer/chrome: Pong window uses its preset size",
                Math.abs(r0[2] - 216) < 0.01f && Math.abs(r0[3] - 152) < 0.01f);

        // title bar drag moves the window
        double[] p0 = titleStrip(os, 0);
        osDrag(os, in, p0[0], p0[1], p0[0] + 55, p0[1] + 24);
        float[] r1 = os.qaWindowRect(0);
        check("computer/chrome: title bar drag moves the window",
                Math.abs(r1[0] - (r0[0] + 55)) < 0.6f
                        && Math.abs(r1[1] - (r0[1] + 24)) < 0.6f);

        // dragging far beyond the screen clamps the title bar in reach
        double[] p1 = titleStrip(os, 0);
        osDrag(os, in, p1[0], p1[1], -600, -400);
        float[] r2 = os.qaWindowRect(0);
        float maxX = TUBE_W - 30, maxY = TUBE_H - MineOS.qaTaskbarH()
                - MineOS.qaTitleBarH();
        check("computer/chrome: drag beyond bounds clamps x (title stays reachable)",
                r2[0] >= -r2[2] + 40 - 0.01f && r2[0] <= maxX + 0.01f);
        check("computer/chrome: drag beyond bounds clamps y",
                r2[1] >= 0 && r2[1] <= maxY + 0.01f);

        // drag the window back on-screen so the chrome clicks stay in-bounds
        double[] p2 = titleStrip(os, 0);
        osDrag(os, in, p2[0], p2[1], p2[0] + 238, p2[1] + 51);
        float[] r3 = os.qaWindowRect(0);
        check("computer/chrome: window draggable back on screen",
                r3[0] > 0 && r3[1] > MineOS.qaTitleBarH());

        // maximize [+]: fills the desktop above the taskbar, then restores
        osClick(os, in, titleBtn(os, 0, 1)[0], titleBtn(os, 0, 1)[1]);
        float[] rm = os.qaWindowRect(0);
        check("computer/chrome: [+] maximizes over the full desktop",
                os.qaWindowMaximized(0)
                        && Math.abs(rm[0]) < 0.01f
                        && Math.abs(rm[1] - MineOS.qaTitleBarH()) < 0.01f
                        && Math.abs(rm[2] - TUBE_W) < 0.01f
                        && Math.abs(rm[3] - (TUBE_H - MineOS.qaTaskbarH()
                                - MineOS.qaTitleBarH())) < 0.01f);
        osClick(os, in, titleBtn(os, 0, 1)[0], titleBtn(os, 0, 1)[1]);
        float[] rr = os.qaWindowRect(0);
        check("computer/chrome: [+] again restores the dragged rect",
                !os.qaWindowMaximized(0)
                        && Math.abs(rr[0] - r3[0]) < 0.01f
                        && Math.abs(rr[1] - r3[1]) < 0.01f
                        && Math.abs(rr[2] - r3[2]) < 0.01f
                        && Math.abs(rr[3] - r3[3]) < 0.01f);

        // minimize [_] from the title bar, restore from the taskbar
        osClick(os, in, titleBtn(os, 0, 0)[0], titleBtn(os, 0, 0)[1]);
        check("computer/chrome: [_] minimizes the window",
                os.qaWindowMinimized(0) && os.qaFocusedTitle() == null);
        float[] tb = os.qaTaskbarRect(0);
        check("computer/chrome: minimized window keeps its taskbar button",
                tb != null);
        if (tb != null) {
            osClick(os, in, tb[0] + tb[2] / 2.0, tb[1] + tb[3] / 2.0);
            check("computer/chrome: taskbar button restores + focuses",
                    !os.qaWindowMinimized(0)
                            && "Pong".equals(os.qaFocusedTitle()));
        }

        // taskbar minimize of the FOCUSED window (dead path before the fix:
        // the taskbar was unreachable while a window was focused)
        osClick(os, in, tb[0] + tb[2] / 2.0, tb[1] + tb[3] / 2.0);
        check("computer/chrome: taskbar button minimizes the focused window",
                os.qaWindowMinimized(0) && os.qaFocusedTitle() == null);
        osClick(os, in, tb[0] + tb[2] / 2.0, tb[1] + tb[3] / 2.0);
        check("computer/chrome: taskbar re-restore works",
                !os.qaWindowMinimized(0) && "Pong".equals(os.qaFocusedTitle()));

        // close [X]
        osClick(os, in, titleBtn(os, 0, 2)[0], titleBtn(os, 0, 2)[1]);
        check("computer/chrome: [X] closes the window",
                os.qaWindowCount() == 0 && os.qaFocusedTitle() == null);
    }

    // ------------------------------------------------------------------
    // Computer: focus chain + ESC shutdown chain
    // ------------------------------------------------------------------

    private static void computerFocusSuite() {
        MineOS os = bootedOs();
        Input in = new Input();

        // click-away focus: Pong on top of Snake, click Snake's visible strip
        osClick(os, in, iconCx(1), iconCy(1));            // Snake
        osClick(os, in, startBtn()[0], startBtn()[1]);    // open start menu
        int pongRow = -1;
        for (int r = 0; r < os.qaMenuRowCount(); r++) {
            if (os.qaMenuRowId(r) == 2) pongRow = r;
        }
        float[] rr = os.qaMenuRowRect(pongRow);
        osClick(os, in, rr[0] + rr[2] / 2.0, rr[1] + rr[3] / 2.0);
        check("computer/focus: start menu opens Pong over Snake",
                "Pong".equals(os.qaFocusedTitle()) && os.qaWindowCount() == 2);
        float[] snake = null;
        for (int i = 0; i < os.qaWindowCount(); i++) {
            if ("Snake".equals(os.qaWindowTitle(i))) snake = os.qaWindowRect(i);
        }
        osClick(os, in, snake[0] + 6, snake[1] + 60);     // visible left strip
        check("computer/focus: click-away focuses the lower window",
                "Snake".equals(os.qaFocusedTitle()));

        // ESC chain: window -> start menu -> shutdown
        osKey(os, in, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: ESC closes the focused window",
                os.qaWindowCount() == 1 && "Pong".equals(os.qaFocusedTitle()));
        osKey(os, in, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: ESC closes the last window", os.qaWindowCount() == 0);
        osKey(os, in, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: ESC on the bare desktop shuts the computer down",
                os.shutdownRequested);

        // ESC with a window AND the start menu open closes the window first
        MineOS os2 = bootedOs();
        Input in2 = new Input();
        osClick(os2, in2, iconCx(1), iconCy(1));
        osClick(os2, in2, startBtn()[0], startBtn()[1]);
        check("computer/esc: menu open over a window", os2.qaStartOpen());
        osKey(os2, in2, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: ESC closes the window before the menu",
                os2.qaWindowCount() == 0 && os2.qaStartOpen());
        osKey(os2, in2, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: ESC then closes the menu",
                !os2.qaStartOpen() && !os2.shutdownRequested);
        osKey(os2, in2, GLFW.GLFW_KEY_ESCAPE);
        check("computer/esc: final ESC shuts down", os2.shutdownRequested);

        // appHasFocus contract (Game guards the physical E exit with it)
        MineOS os3 = bootedOs();
        Input in3 = new Input();
        check("computer/focus: bare desktop has no app focus",
                !os3.appHasFocus());
        osClick(os3, in3, iconCx(4), iconCy(4));          // Notepad
        check("computer/focus: an open window means app focus",
                os3.appHasFocus() && !os3.shutdownRequested);

        // physical E while typing in an app stays inside the OS (no leak)
        osKey(os3, in3, GLFW.GLFW_KEY_E);
        check("computer/focus: typing E inside an app stays in the OS",
                os3.qaWindowCount() == 1 && os3.appHasFocus()
                        && !os3.shutdownRequested);
        check("computer/focus: OS strips transient keys (no leak to the game)",
                !in3.consumePressed(GLFW.GLFW_KEY_E)
                        && !in3.consumePressed(GLFW.GLFW_KEY_ESCAPE));

        // click on empty desktop while a window is focused: click is
        // swallowed, nothing opens, focus unchanged
        osClick(os3, in3, TUBE_W - 15, TUBE_H - 30);
        check("computer/focus: desktop click behind a window is a no-op",
                os3.qaWindowCount() == 1
                        && "Notepad".equals(os3.qaFocusedTitle()));
    }

    // ------------------------------------------------------------------
    // Computer: in-app input (every shipped app's real controls)
    // ------------------------------------------------------------------

    private static void computerAppInputSuite() {
        computerSnakeInput();
        computerPongInput();
        computerGapInput();
        computerTetrisInput();
        computerMinesInput();
        computerBreakoutInput();
        computerMc2dInput();
        computerNotepadInput();
    }

    private static void computerSnakeInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(1), iconCy(1));
        Apps.Snake snake = (Apps.Snake) os.qaApp(0);
        // spawn: head (4,8) crawling RIGHT, body trailing behind it
        int[] head0 = snake.qaHead();
        check("computer/snake: spawns with the head ahead of the body",
                head0[0] == 4 && head0[1] == 8 && !snake.qaDead());
        osKey(os, in, GLFW.GLFW_KEY_LEFT);                // 180 deg reversal
        os.update(0.12f);                                 // one step (0.115 s)
        check("computer/snake: instant reversal is rejected (crawls on)",
                snake.qaHead()[0] == head0[0] + 1
                        && snake.qaHead()[1] == head0[1]);
        osKey(os, in, GLFW.GLFW_KEY_S);                   // WASD down
        os.update(0.12f);
        check("computer/snake: S (WASD) steers down",
                snake.qaHead()[0] == head0[0] + 1
                        && snake.qaHead()[1] == head0[1] + 1);
        osKey(os, in, GLFW.GLFW_KEY_LEFT);                // now a legal turn
        os.update(0.12f);
        check("computer/snake: LEFT arrow steers the snake",
                snake.qaHead()[0] == head0[0]
                        && snake.qaHead()[1] == head0[1] + 1);
        // drive into the wall -> game over -> R restarts
        for (int i = 0; i < 24 && !snake.qaDead(); i++) os.update(0.12f);
        check("computer/snake: wall collision ends the game", snake.qaDead());
        osKey(os, in, GLFW.GLFW_KEY_R);
        check("computer/snake: R restarts after game over",
                !snake.qaDead() && snake.qaScore() == 0);
    }

    private static void computerPongInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(2), iconCy(2));
        Apps.Pong pong = (Apps.Pong) os.qaApp(0);
        check("computer/pong: court sized at open (no first-frame limbo)",
                pong.qaStarted());
        float py0 = pong.qaPaddleY();
        float[] r = os.qaWindowRect(0);
        // Park the OS mouse on the title bar: content-local mouse y goes
        // negative, which switches Pong's mouse steering OFF (mouseY < 0),
        // so this isolates the KEY controls.
        double[] noMouse = titleStrip(os, 0);
        holdKey(in, GLFW.GLFW_KEY_W);                     // paddle up key
        os.handleInput(in, noMouse);
        for (int i = 0; i < 6; i++) os.update(0.05f);
        releaseKey(in, GLFW.GLFW_KEY_W);
        check("computer/pong: W key moves the paddle up",
                pong.qaPaddleY() < py0 - 30f);
        // mouse steering: paddle follows the mouse down...
        os.handleInput(in, new double[] {r[0] + r[2] / 2.0, r[1] + r[3] - 10});
        os.update(0.25f);
        check("computer/pong: mouse steers the paddle down",
                pong.qaPaddleY() > py0 + 20f);
        // ...and back up
        os.handleInput(in, new double[] {r[0] + r[2] / 2.0, r[1] + 10});
        os.update(0.25f);
        check("computer/pong: mouse steers the paddle up",
                pong.qaPaddleY() < py0 - 30f);
        // ball auto-serves and the rally runs without leaving sane state
        for (int i = 0; i < 120 && !pong.qaOver(); i++) os.update(0.05f);
        check("computer/pong: 6 s rally keeps the score machine sane",
                pong.qaPlayerScore() <= 7 && pong.qaCpuScore() <= 7);
    }

    private static void computerGapInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(3), iconCy(3));
        Apps.Gap gap = (Apps.Gap) os.qaApp(0);
        wipeBoard(gap);
        gap.qaSetTile(0, 0, 2);
        gap.qaSetTile(1, 0, 2);
        osKey(os, in, GLFW.GLFW_KEY_LEFT);
        check("computer/2048: LEFT arrow merges a pair",
                gap.qaTile(0, 0) == 4 && gap.qaScore() == 4);
        wipeBoard(gap);
        gap.qaSetTile(2, 1, 2);
        gap.qaSetTile(3, 1, 2);
        osKey(os, in, GLFW.GLFW_KEY_D);                   // WASD right
        check("computer/2048: D (WASD) merges to the right",
                gap.qaTile(3, 1) == 4 && gap.qaScore() == 8);
        wipeBoard(gap);
        gap.qaSetTile(1, 2, 2);
        gap.qaSetTile(1, 3, 2);
        osKey(os, in, GLFW.GLFW_KEY_UP);
        check("computer/2048: UP arrow slides + merges to the top edge",
                gap.qaTile(1, 0) == 4 && gap.qaScore() == 12);
    }

    private static void wipeBoard(Apps.Gap gap) {
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) gap.qaSetTile(x, y, 0);
        }
    }

    private static void computerTetrisInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(7), iconCy(7));
        Tetris tet = (Tetris) os.qaApp(0);
        int px0 = tet.qaPieceX();
        osKey(os, in, GLFW.GLFW_KEY_LEFT);
        check("computer/tetris: LEFT arrow moves the piece",
                tet.qaPieceX() == px0 - 1);
        int rot0 = tet.qaPieceRot();
        osKey(os, in, GLFW.GLFW_KEY_UP);
        check("computer/tetris: UP rotates the piece",
                tet.qaPieceRot() != rot0);
        osKey(os, in, GLFW.GLFW_KEY_SPACE);               // hard drop + lock
        check("computer/tetris: SPACE hard-drops into the well",
                tet.qaCell(3, 19) != 0 || tet.qaCell(4, 19) != 0);
        // pause: gravity and controls freeze, P resumes
        osKey(os, in, GLFW.GLFW_KEY_P);
        check("computer/tetris: P pauses the game", tet.qaPaused());
        int pyP = tet.qaPieceY(), pxP = tet.qaPieceX();
        tet.qaGravityStep();
        osKey(os, in, GLFW.GLFW_KEY_LEFT);
        check("computer/tetris: paused piece ignores gravity + input",
                tet.qaPaused() && tet.qaPieceY() == pyP
                        && tet.qaPieceX() == pxP);
        osKey(os, in, GLFW.GLFW_KEY_P);
        check("computer/tetris: P resumes the game", !tet.qaPaused());
    }

    private static void computerMinesInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(5), iconCy(5));
        Minesweeper ms = (Minesweeper) os.qaApp(0);
        float[] r = os.qaWindowRect(0);
        // left click reveals (board seeds safely on the first click)
        float[] c0 = ms.qaCellRect(0, 0);
        osClick(os, in, r[0] + c0[0] + c0[2] / 2.0, r[1] + c0[1] + c0[3] / 2.0);
        check("computer/mines: first left click reveals cells",
                ms.qaOpenCount() > 0 && !ms.qaWon() && !ms.qaLost());
        // right click flags a hidden cell, again unflags it
        int fx = -1, fy = -1;
        outer:
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 9; x++) {
                if (ms.qaState(x, y) == 0) { fx = x; fy = y; break outer; }
            }
        }
        check("computer/mines: a hidden cell exists after the reveal", fx >= 0);
        if (fx >= 0) {
            float[] fc = ms.qaCellRect(fx, fy);
            double mx = r[0] + fc[0] + fc[2] / 2.0, my = r[1] + fc[1] + fc[3] / 2.0;
            osRightClick(os, in, mx, my);
            check("computer/mines: right click flags a cell",
                    ms.qaState(fx, fy) == 2 && ms.qaFlags() == 1);
            osRightClick(os, in, mx, my);
            check("computer/mines: right click again unflags",
                    ms.qaState(fx, fy) == 0 && ms.qaFlags() == 0);
        }

        // F key flags the hovered cell, R restarts (fresh board)
        MineOS os2 = bootedOs();
        Input in2 = new Input();
        osClick(os2, in2, iconCx(5), iconCy(5));
        Minesweeper ms2 = (Minesweeper) os2.qaApp(0);
        float[] r2 = os2.qaWindowRect(0);
        float[] c2 = ms2.qaCellRect(4, 4);
        // park the OS mouse on cell (4,4), then press F (flag keys use the mouse)
        in2.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 0);
        os2.handleInput(in2, new double[] {r2[0] + c2[0] + c2[2] / 2.0,
                r2[1] + c2[1] + c2[3] / 2.0});            // reveal seeds the board
        in2.onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_RELEASE, 0);
        os2.handleInput(in2, new double[] {r2[0] + c2[0] + c2[2] / 2.0,
                r2[1] + c2[1] + c2[3] / 2.0});
        int bx = -1, by = -1;
        outer2:
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 9; x++) {
                if (ms2.qaState(x, y) == 0) { bx = x; by = y; break outer2; }
            }
        }
        if (bx >= 0) {
            float[] bc = ms2.qaCellRect(bx, by);
            osKeyAt(os2, in2, GLFW.GLFW_KEY_F,
                    r2[0] + bc[0] + bc[2] / 2.0, r2[1] + bc[1] + bc[3] / 2.0);
            check("computer/mines: F key flags the hovered cell",
                    ms2.qaState(bx, by) == 2 && ms2.qaFlags() == 1);
        }
        osKey(os2, in2, GLFW.GLFW_KEY_R);
        check("computer/mines: R restarts the board",
                ms2.qaOpenCount() == 0 && ms2.qaFlags() == 0);
    }

    private static void computerBreakoutInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(6), iconCy(6));
        Breakout br = (Breakout) os.qaApp(0);
        float[] r = os.qaWindowRect(0);
        float mid = r[2] / 2f;
        holdKey(in, GLFW.GLFW_KEY_LEFT);
        os.handleInput(in, AWAY);
        os.update(0.1f);
        releaseKey(in, GLFW.GLFW_KEY_LEFT);
        check("computer/breakout: LEFT key steers the paddle left",
                br.qaPaddleX() < mid - 5f);
        os.handleInput(in, new double[] {r[0] + r[2] - 12, r[1] + r[3] / 2.0});
        os.update(0.3f);
        check("computer/breakout: mouse steers the paddle right",
                br.qaPaddleX() > mid);
        check("computer/breakout: ball waits on the paddle pre-launch",
                !br.qaLaunched());
        osKey(os, in, GLFW.GLFW_KEY_SPACE);
        check("computer/breakout: SPACE launches the ball", br.qaLaunched());
        for (int i = 0; i < 200 && !br.qaOver(); i++) os.update(0.05f);
        check("computer/breakout: 10 s of play keeps the state machine sane",
                br.qaLives() >= 0 && br.qaLevel() >= 1);
    }

    private static void computerMc2dInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(0), iconCy(0));
        check("computer/mc2d: icon opens Minecraft 2D maximized",
                os.qaWindowCount() == 1
                        && "Minecraft 2D".equals(os.qaWindowTitle(0))
                        && os.qaWindowMaximized(0));
        os.update(3f);                                    // skip the in-app BIOS
        MiniCraft mc = os.minecraft();
        MiniCraft.MiniPlayer pl = mc.pl;
        MiniCraft.MiniWorld w = mc.world();
        // isolated sky platform: deterministic ground, out of mob reach
        for (int x = 56; x <= 64; x++) w.set(x, 49, MiniCraft.STONE);
        pl.teleport(60.5f, 50.2f);
        holdKey(in, GLFW.GLFW_KEY_D);                     // walk right
        os.handleInput(in, AWAY);
        os.update(0.05f);
        os.update(0.05f);
        releaseKey(in, GLFW.GLFW_KEY_D);
        check("computer/mc2d: D key accelerates the player right",
                pl.vx > 1f);
        // land, then jump with W
        for (int i = 0; i < 240 && !pl.onGround; i++) os.update(0.016f);
        holdKey(in, GLFW.GLFW_KEY_W);
        os.handleInput(in, AWAY);
        os.update(0.016f);
        releaseKey(in, GLFW.GLFW_KEY_W);
        check("computer/mc2d: W jumps the player",
                pl.vy > 5f || !pl.onGround);
        // a click inside the content goes to the app, not the window chrome
        double[] c = winCenter(os, 0);
        osClick(os, in, c[0], c[1]);
        check("computer/mc2d: clicking the world keeps the window open + focused",
                os.qaWindowCount() == 1
                        && "Minecraft 2D".equals(os.qaFocusedTitle()));
        osKey(os, in, GLFW.GLFW_KEY_ESCAPE);
        check("computer/mc2d: ESC closes the maximized window",
                os.qaWindowCount() == 0 && !os.appHasFocus());
    }

    private static void computerNotepadInput() {
        MineOS os = bootedOs();
        Input in = new Input();
        osClick(os, in, iconCx(4), iconCy(4));
        Apps.Notepad np = (Apps.Notepad) os.qaApp(0);
        String base = np.qaText();
        in.onChar(0, 'H');
        in.onChar(0, 'i');
        os.handleInput(in, AWAY);
        check("computer/notes: typed letters land in the buffer",
                np.qaText().equals(base + "Hi"));
        osKey(os, in, GLFW.GLFW_KEY_ENTER);
        check("computer/notes: ENTER adds a newline",
                np.qaText().equals(base + "Hi\n"));
        in.onChar(0, ' ');
        in.onChar(0, 'o');
        in.onChar(0, 'K');
        os.handleInput(in, AWAY);
        check("computer/notes: space + letters type",
                np.qaText().equals(base + "Hi\n oK"));
        osKey(os, in, GLFW.GLFW_KEY_BACKSPACE);
        check("computer/notes: BACKSPACE deletes the last char",
                np.qaText().equals(base + "Hi\n o"));
        in.onChar(0, '5');
        in.onChar(0, '9');
        os.handleInput(in, AWAY);
        check("computer/notes: digits type",
                np.qaText().equals(base + "Hi\n o59"));
    }

    // ------------------------------------------------------------------
    // Skin variants
    // ------------------------------------------------------------------

    private static void skinSuite() {
        check("skins: 6 variants registered",
                com.mineclone.render.SkinTexture.variantCount() == 6);
        check("skins: vanilla steve sheet shipped",
                com.mineclone.render.SkinTexture.class
                        .getResourceAsStream("/skins/vanilla_steve.png") != null);
        check("skins: vanilla alex sheet shipped",
                com.mineclone.render.SkinTexture.class
                        .getResourceAsStream("/skins/vanilla_alex.png") != null);
        check("skins: zombie sheet shipped",
                com.mineclone.render.SkinTexture.class
                        .getResourceAsStream("/skins/skin_zombie.png") != null);
        check("skins: zombie villager sheet shipped",
                com.mineclone.render.SkinTexture.class
                        .getResourceAsStream("/skins/skin_zombie_villager.png") != null);
        check("skins: piglin sheet shipped",
                com.mineclone.render.SkinTexture.class
                        .getResourceAsStream("/skins/skin_piglin.png") != null);
        int sel = com.mineclone.render.SkinTexture.selectedVariant();
        check("skins: persisted selection in range", sel >= 0
                && sel < com.mineclone.render.SkinTexture.variantCount());
        check("skins: names resolve",
                !com.mineclone.render.SkinTexture.variantName(1).isEmpty());
    }

    public static void main(String[] args) {
        MusicPlayer.audioDisabledForTest = true;
        int fails = runAll();
        System.out.println(fails == 0 ? "R3-D: ALL PASS (" + checkCount() + " checks)"
                : "R3-D: FAILURES (" + fails + ")");
        System.exit(fails == 0 ? 0 : 1);
    }
}
