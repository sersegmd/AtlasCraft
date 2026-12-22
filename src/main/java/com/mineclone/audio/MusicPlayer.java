package com.mineclone.audio;

import org.lwjgl.BufferUtils;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Real-music player: the two actual OGG Vorbis recordings shipped in
 * {@code /sounds/music/} are the ONLY music in the game (user rule: no
 * generative music - the old procedural piano synthesizer is gone):
 *
 *   menu context  -> minecraft.ogg  (44100 Hz stereo, 260.5 s)
 *   world context -> os_piano.ogg   (48000 Hz stereo, 275.1 s)
 *
 * Design:
 *  - the ogg files ship VERBATIM in the jar (a wav conversion would
 *    quadruple the jar size, 6.2 MB vs 24 MB) and are decoded ONCE at
 *    runtime with {@code org.lwjgl.stb.STBVorbis} (bundled natives) on a
 *    daemon thread kicked off at the first music call - callers never
 *    block; if a track is not decoded yet when its context is requested
 *    the intent is queued and playback starts the moment it is ready,
 *  - decoded PCM is downmixed to mono and resampled to 22050 Hz (linear
 *    interpolation) and kept as a heap short[] (~12 MB per track),
 *  - a second daemon thread streams that PCM through a
 *    {@code SourceDataLine} in small chunks, looping forever with a
 *    gentle ~3 s silence gap between repeats and ~1.5 s linear fades at
 *    loop seams and context switches (track cursors survive switches, so
 *    returning to a context continues where it left off),
 *  - volume/mute integrate with SoundManager's MUSIC channel via
 *    {@link #setVolume(float, boolean)}.
 *
 * Full graceful degradation: no audio device (headless CI) or the
 * {@code audioDisabledForTest} QA guard leave the player dormant and
 * every call stays a safe no-op - nothing may crash or hang.
 *
 * The R3-D jukebox disc API (playDisc/stopDisc/...) is kept as a pure
 * state machine for the QA suite and the HUD label; a playing disc parks
 * the background music, and the discs themselves are silent state - the
 * synthesizer behind them was removed together with the generative music.
 */
public final class MusicPlayer {
    // ---- contexts and decode target format -----------------------------------

    /** Music contexts (SoundManager facade maps menu/world onto these). */
    public static final int CTX_NONE = 0, CTX_MENU = 1, CTX_WORLD = 2;

    /** Everything is mixed to one uniform streaming format (mono 22050). */
    public static final int RATE = 22050;
    private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);

    /** Fixed musical gain trim under the user's MUSIC channel volume. */
    private static final float BASE_GAIN = 0.8f;

    /** One streamed block: 512 frames = 23 ms -> ~65 fade steps in 1.5 s. */
    private static final int CHUNK = 512;
    private static final int FADE_FRAMES = (int) (RATE * 1.5);   // loop seam / switch fades
    private static final int GAP_FRAMES = (int) (RATE * 3.0);    // silence between repeats

    // ---- tracks ---------------------------------------------------------------

    private static final class Track {
        final String resource;
        volatile short[] pcm;        // mono 22050 Hz; published before decoded=true
        volatile boolean decoded;
        volatile boolean failed;
        int pos;                     // playback cursor (frames), playback thread only
        Track(String resource) { this.resource = resource; }
    }

    private final Track menu = new Track("/sounds/music/minecraft.ogg");
    private final Track world = new Track("/sounds/music/os_piano.ogg");

    // ---- playback state (phase machine, playback thread only) -----------------

    private static final int PH_NONE = 0, PH_FADE_IN = 1, PH_STEADY = 2,
            PH_FADE_OUT = 3, PH_GAP = 4;

    private final byte[] buf = new byte[CHUNK * 2];   // streaming scratch (16-bit LE)
    private SourceDataLine line;
    private int phase = PH_NONE;
    private int phaseRemain = 0;                      // frames left in fade / gap
    private int activeCtx = CTX_NONE;                 // context the line is serving

    // ---- shared state (facade thread vs playback thread) ----------------------

    private volatile int target = CTX_NONE;           // requested context
    private volatile float volume = 1f;               // MUSIC channel x master
    private volatile boolean muted = false;

    // ---- singleton + QA guard ---------------------------------------------------

    private static MusicPlayer shared;

    /** QA guard: when true no threads spawn and no line opens (headless selftests). */
    public static volatile boolean audioDisabledForTest;

    private volatile boolean started;

    /**
     * Shared instance for the SoundManager facade and the jukebox callers.
     * Lazily created; also kicks off the async decode of both tracks the
     * first time it is reached, so music is ready long before it is asked for.
     */
    public static synchronized MusicPlayer shared() {
        if (shared == null) shared = new MusicPlayer();
        shared.kickoff();
        return shared;
    }

    /** Spawns the decode + playback daemon threads once (never under the QA guard). */
    private void kickoff() {
        if (started || audioDisabledForTest) return;
        started = true;
        Thread dec = new Thread(this::decodeAll, "music-decode");
        dec.setDaemon(true);
        dec.start();
        Thread play = new Thread(this::playLoop, "music-playback");
        play.setDaemon(true);
        play.start();
    }

    // ---- context control (SoundManager facade) ----------------------------------

    /**
     * Requests a music context. Idempotent: re-issuing the SAME context never
     * restarts the track; a context switch fades the old track out (~1.5 s)
     * and the new one in. If the track is still decoding, the intent is queued.
     */
    public synchronized void playContext(int ctx) {
        if (ctx != CTX_NONE && ctx != CTX_MENU && ctx != CTX_WORLD) return;
        if (ctx == target) return;
        target = ctx;
        notifyAll();
    }

    /** MUSIC channel volume (0..1) + mute, pushed by SoundManager every tick. */
    public void setVolume(float v01, boolean mutedNow) {
        volume = Math.max(0f, Math.min(1f, v01));
        muted = mutedNow;
    }

    /** Hard stop at game shutdown: park the context and drop the device line. */
    public void hardStop() {
        playContext(CTX_NONE);
        closeLine();
    }

    // ---- R3-D jukebox disc state (kept API; discs park the background music) ----

    /** Number of distinct disc melodies (Items.DISC_IDS order). */
    public static final int DISC_COUNT = 5;
    private volatile int discMelody = -1;

    /** Plays a jukebox disc melody (state only - discs are silent now). */
    public synchronized void playDisc(int melodyId) {
        if (melodyId < 0 || melodyId >= DISC_COUNT) return;
        discMelody = melodyId;
        notifyAll();
    }

    /** Stops the given disc if it is the one playing; background music resumes. */
    public synchronized void stopDisc(int melodyId) {
        if (discMelody == melodyId) {
            discMelody = -1;
            notifyAll();
        }
    }

    /** Whether disc melody id is currently playing (headless test hook). */
    public synchronized boolean playingDisc(int melodyId) { return discMelody == melodyId; }

    /** The melody id currently playing, or -1 (headless test hook). */
    public synchronized int currentDiscForTest() { return discMelody; }

    // ---- decode (daemon thread) ---------------------------------------------------

    private void decodeAll() {
        // menu first: it is the first context the game ever requests
        for (Track t : new Track[]{ menu, world }) {
            if (t.decoded || t.failed) continue;
            try {
                t.pcm = decodeResourceMono22k(t.resource);
                t.decoded = true;                    // volatile publish of pcm
            } catch (Throwable err) {
                System.out.println("[music] decode failed for " + t.resource
                        + ": " + err);
                t.failed = true;
            }
            synchronized (this) { notifyAll(); }     // wake the playback thread
        }
    }

    /**
     * Decodes a classpath OGG Vorbis resource to mono 22050 Hz 16-bit PCM:
     * stb_vorbis streaming ({@code open_memory} + {@code get_frame_short_
     * interleaved}) with an explicit {@code stb_vorbis_close}, so no native
     * PCM blob is ever kept alive. This is also the hook QaAgentB drives.
     */
    public static short[] decodeResourceMono22k(String resource) throws IOException {
        byte[] ogg = readResource(resource);
        // direct buffer: stb keeps the data pointer across decode calls, so it
        // must not live inside a movable heap array
        ByteBuffer data = BufferUtils.createByteBuffer(ogg.length);
        data.put(ogg).flip();
        int[] err = new int[1];
        long h = STBVorbis.stb_vorbis_open_memory(data, err, null);
        if (h == 0) throw new IOException(
                "stb_vorbis cannot open " + resource + " (error " + err[0] + ")");
        try {
            STBVorbisInfo info = STBVorbis.stb_vorbis_get_info(h, STBVorbisInfo.malloc());
            int ch, rate;
            try {
                ch = info.channels();
                rate = info.sample_rate();
            } finally {
                info.free();
            }
            if (ch < 1 || ch > 2) throw new IOException(
                    "unsupported channel count " + ch + " in " + resource);
            short[] frame = new short[8192 * ch];    // one vorbis frame: max 8192 samples/channel
            short[] raw = new short[1 << 21];        // interleaved accumulator (grows on demand)
            int n = 0;
            while (true) {
                int got = STBVorbis.stb_vorbis_get_frame_short_interleaved(h, ch, frame);
                if (got == 0) break;                 // end of stream
                if (got < 0) throw new IOException("stb_vorbis decode error in " + resource);
                int add = got * ch;
                if (n + add > raw.length)
                    raw = Arrays.copyOf(raw, Math.max(raw.length * 2, n + add));
                System.arraycopy(frame, 0, raw, n, add);
                n += add;
            }
            if (n == 0) throw new IOException("no audio decoded from " + resource);
            return downmixResample(raw, n, ch, rate);
        } finally {
            STBVorbis.stb_vorbis_close(h);           // frees every native allocation
        }
    }

    /** Stereo->mono average downmix + linear-interpolation resample to 22050 Hz. */
    private static short[] downmixResample(short[] interleaved, int count, int ch, int srcRate) {
        int frames = count / ch;
        if (srcRate == RATE && ch == 1) return Arrays.copyOf(interleaved, count);
        double step = (double) srcRate / RATE;
        int outFrames = (int) Math.round(frames / step);
        short[] out = new short[outFrames];
        for (int i = 0; i < outFrames; i++) {
            double pos = i * step;
            int i0 = (int) pos;
            int i1 = Math.min(i0 + 1, frames - 1);
            double frac = pos - i0;
            double a = monoAt(interleaved, i0, ch);
            double v = a + (monoAt(interleaved, i1, ch) - a) * frac;
            out[i] = (short) Math.max(-32768, Math.min(32767, (int) v));
        }
        return out;
    }

    /** One output frame of a (1..2)-channel buffer averaged down to mono. */
    private static double monoAt(short[] d, int frame, int ch) {
        int base = frame * ch;
        long acc = 0;
        for (int c = 0; c < ch; c++) acc += d[base + c];
        return acc / (double) ch;
    }

    private static byte[] readResource(String path) throws IOException {
        try (InputStream in = MusicPlayer.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("missing music resource: " + path);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    // ---- playback thread (phase machine) -----------------------------------------

    private Track trackFor(int ctx) {
        if (ctx == CTX_MENU && menu.decoded) return menu;
        if (ctx == CTX_WORLD && world.decoded) return world;
        return null;
    }

    private void playLoop() {
        while (true) {
            try {
                pump();
            } catch (Throwable glitch) {
                // the device can vanish under us (external close/unplug) -
                // recover to the parked state instead of dying
                phase = PH_NONE;
                activeCtx = CTX_NONE;
                closeLine();
                nap();
            }
        }
    }

    /** One step of the playback state machine: emits one chunk (or parks). */
    private void pump() {
        int want;
        synchronized (this) { want = discMelody >= 0 ? CTX_NONE : target; }

        if (phase == PH_NONE) {
            if (want == CTX_NONE) { closeLine(); nap(); return; }
            if (trackFor(want) == null) { nap(); return; }   // queued: decode pending
            if (!ensureLine()) { nap(); return; }            // no device (yet): retry
            activeCtx = want;
            phase = PH_FADE_IN;
            phaseRemain = FADE_FRAMES;
        } else if (phase == PH_FADE_IN || phase == PH_STEADY) {
            Track t = trackFor(activeCtx);
            if (want != activeCtx || t == null || t.pos >= t.pcm.length) {
                beginFadeOut();                              // switch request or loop seam
                return;
            }
            writeChunk(t);
            if (phase == PH_FADE_IN && phaseRemain <= 0) phase = PH_STEADY;
        } else if (phase == PH_FADE_OUT) {
            Track t = trackFor(activeCtx);
            if (t != null) writeChunk(t);                    // keeps fading; silence past the end
            if (phaseRemain <= 0) {
                if (want != activeCtx) {
                    activeCtx = want;                        // switch complete
                    phase = PH_NONE;
                } else {
                    phase = PH_GAP;                          // natural loop seam
                    phaseRemain = GAP_FRAMES;
                    trackFor(activeCtx).pos = 0;
                }
            }
        } else { // PH_GAP
            if (want != activeCtx) {                         // context moved on mid-gap
                activeCtx = want;
                phase = PH_NONE;
                closeLine();
                return;
            }
            if (phaseRemain <= 0) {
                phase = PH_FADE_IN;
                phaseRemain = FADE_FRAMES;
                return;
            }
            writeSilence();
            phaseRemain -= CHUNK;
        }
    }

    private void beginFadeOut() {
        if (!ensureLine()) { phase = PH_NONE; return; }
        // continue from the CURRENT level (a switch during a fade-in must not
        // jump back to full volume)
        phaseRemain = Math.max(0, (int) (currentEnv() * FADE_FRAMES));
        phase = PH_FADE_OUT;
    }

    private float currentEnv() {
        if (phase == PH_FADE_IN) return 1f - phaseRemain / (float) FADE_FRAMES;
        if (phase == PH_FADE_OUT) return phaseRemain / (float) FADE_FRAMES;
        return 1f;
    }

    /** Streams one CHUNK with the phase envelope x MUSIC volume applied. */
    private void writeChunk(Track t) {
        float g = currentEnv() * volume * BASE_GAIN * (muted ? 0f : 1f);
        int n = Math.min(CHUNK, t.pcm.length - t.pos);
        int o = 0;
        for (int i = 0; i < n; i++) {
            int v = (int) (t.pcm[t.pos + i] * g);
            if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
            buf[o++] = (byte) v;
            buf[o++] = (byte) (v >> 8);
        }
        while (o < buf.length) buf[o++] = 0;   // tail: fade-out past the end of the track
        line.write(buf, 0, buf.length);        // blocks until the device drains (pacing)
        t.pos += Math.max(0, n);
        if (phaseRemain > 0) phaseRemain = Math.max(0, phaseRemain - CHUNK);
    }

    private void writeSilence() {
        Arrays.fill(buf, (byte) 0);
        line.write(buf, 0, buf.length);
    }

    private boolean ensureLine() {
        if (line != null && line.isOpen()) return true;
        try {
            SourceDataLine l = AudioSystem.getSourceDataLine(FORMAT);
            l.open(FORMAT, RATE / 2 * 2);      // 0.5 s device buffer: fades stay responsive
            l.start();
            line = l;
            return true;
        } catch (Throwable noDevice) {
            line = null;
            return false;
        }
    }

    private void closeLine() {
        SourceDataLine l = line;
        line = null;
        if (l == null) return;
        try { l.stop(); l.close(); } catch (Throwable ignored) { }
    }

    private void nap() {
        synchronized (this) {
            try { wait(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
