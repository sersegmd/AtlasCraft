package com.mineclone;

import com.mineclone.audio.MusicPlayer;
import com.mineclone.audio.SoundManager;

/**
 * Agent B selftest (task 2-b): real music playback + ambient removal.
 *
 * Verifies WITHOUT an audio device (safe on headless CI):
 *  1. both real music tracks ship on the classpath at
 *     /sounds/music/minecraft.ogg and /sounds/music/os_piano.ogg and are
 *     non-trivially sized (> 1 MB each - they ship verbatim as OGG, not wav),
 *  2. the runtime decode path (stb_vorbis) loads and actually decodes BOTH
 *     tracks end-to-end; the resulting mono 22050 Hz PCM length is within
 *     +-10% of the ffprobe-measured duration (260.544490 s / 275.125000 s),
 *  3. musicMenu() / musicWorld() / musicStop() are safe no-ops that return
 *     normally with no audio device / under the headless QA guard,
 *  4. the removed ambient loop system's kept no-op methods
 *     (setAmbientTargets / setUnderwaterAmbient / setMusicEnvironment /
 *     tickLoops) are still callable.
 *
 * Print contract: nothing per-assert; {@link #runAll()} returns the number
 * of passing assertions and throws AssertionError on the first failure.
 * The {@link #main(String[])} runner below is only for standalone use - the
 * integrator wires {@code QaAgentB.runAll()} into Main's suite instead.
 */
public final class QaAgentB {
    private static int passing;

    /** Runs the whole suite; returns the number of passing assertions. */
    public static int runAll() {
        passing = 0;
        boolean prevGuard = MusicPlayer.audioDisabledForTest;
        MusicPlayer.audioDisabledForTest = true;   // hermetic: never spawn threads / open lines
        try {
            musicResourcesExist();
            decodeBothTracks();
            musicApiSafeNoOps();
            ambientNoOpsCallable();
            // reset the request state the no-op probe latched on the singleton
            MusicPlayer.shared().playContext(MusicPlayer.CTX_NONE);
        } catch (AssertionError ae) {
            throw ae;   // the failure contract: AssertionError propagates as-is
        } catch (Exception e) {
            throw new AssertionError("QaAgentB: " + e);   // anything else fails too
        } finally {
            MusicPlayer.audioDisabledForTest = prevGuard;
        }
        return passing;
    }

    // (1) both ogg resources exist on the classpath and are > 1 MB
    private static void musicResourcesExist() throws Exception {
        long mc = resourceSize("/sounds/music/minecraft.ogg");
        ok(mc > 1_000_000L, "minecraft.ogg missing from classpath or trivially small ("
                + mc + " bytes)");
        long os = resourceSize("/sounds/music/os_piano.ogg");
        ok(os > 1_000_000L, "os_piano.ogg missing from classpath or trivially small ("
                + os + " bytes)");
    }

    // (2) the stb_vorbis decode path loads and decodes BOTH tracks fully
    private static void decodeBothTracks() throws Exception {
        ok(Class.forName("org.lwjgl.stb.STBVorbis") != null,
                "org.lwjgl.stb.STBVorbis is not on the runtime classpath");
        // ffprobe: minecraft.ogg = 260.544490 s @ 44100 Hz -> 5,745,006 frames @ 22050
        short[] mc = MusicPlayer.decodeResourceMono22k("/sounds/music/minecraft.ogg");
        ok(mc.length > 0, "minecraft.ogg decoded to empty PCM");
        ok(withinTenPct(mc.length, 5_745_006L),
                "minecraft.ogg PCM length " + mc.length + " outside +-10% of 5745006");
        // ffprobe: os_piano.ogg = 275.125000 s @ 48000 Hz -> 6,066,506 frames @ 22050
        short[] os = MusicPlayer.decodeResourceMono22k("/sounds/music/os_piano.ogg");
        ok(os.length > 0, "os_piano.ogg decoded to empty PCM");
        ok(withinTenPct(os.length, 6_066_506L),
                "os_piano.ogg PCM length " + os.length + " outside +-10% of 6066506");
    }

    // (3) the music facade is a safe no-op with no audio device / QA guard
    private static void musicApiSafeNoOps() {
        SoundManager sm = SoundManager.shared();
        noOp(sm::musicMenu, "musicMenu()");
        noOp(sm::musicWorld, "musicWorld()");
        noOp(sm::musicStop, "musicStop()");
    }

    // (4) the kept ambient no-op methods are still callable
    private static void ambientNoOpsCallable() {
        SoundManager sm = SoundManager.shared();
        noOp(() -> sm.setAmbientTargets(true, true, 1f, true, 1f),
                "setAmbientTargets(...)");
        noOp(() -> sm.setUnderwaterAmbient(0.8f), "setUnderwaterAmbient(...)");
        noOp(() -> sm.setMusicEnvironment(true, true, true),
                "setMusicEnvironment(...)");
        noOp(() -> sm.tickLoops(0.016f), "tickLoops(...)");
    }

    // ---- helpers -----------------------------------------------------------------

    private static long resourceSize(String path) throws Exception {
        try (java.io.InputStream in = QaAgentB.class.getResourceAsStream(path)) {
            if (in == null) return -1;
            long n = 0;
            byte[] buf = new byte[8192];
            int got;
            while ((got = in.read(buf)) > 0) n += got;
            return n;
        }
    }

    private static boolean withinTenPct(long actual, long expected) {
        long tol = expected / 10;
        return Math.abs(actual - expected) <= tol;
    }

    private static void ok(boolean cond, String what) {
        if (!cond) throw new AssertionError("QaAgentB: " + what);
        passing++;
    }

    /** Asserts a call completes normally (any Throwable counts as failure). */
    private static void noOp(Runnable r, String what) {
        try {
            r.run();
        } catch (Throwable t) {
            throw new AssertionError("QaAgentB: " + what + " threw " + t);
        }
        passing++;
    }

    /** Standalone runner for Agent B's own testing (not wired into the game). */
    public static void main(String[] args) {
        try {
            int n = runAll();
            System.out.println("AGENT-B: ALL PASS (" + n + " checks)");
            System.exit(0);
        } catch (AssertionError e) {
            System.out.println("AGENT-B: FAILURES - " + e.getMessage());
            System.exit(1);
        }
    }
}
