package com.mineclone.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;

import java.util.Random;

/**
 * Runtime music synthesizer: plays ORIGINAL calm piano ambient music in the
 * same spirit as the classic sandbox soundtrack (sparse pentatonic melodies,
 * soft pads, long decays, lots of silence between pieces) without shipping
 * any external audio asset.
 *
 * Every "song" is composed algorithmically at play time:
 *   - a random key + a chord progression from a set of gentle progressions,
 *   - slow left-hand arpeggio/pad chords (sine partials with soft attack),
 *   - a sparse melody in the pentatonic scale of the key,
 *   - a light feedback echo for space,
 * then streamed through a mono 22050 Hz SourceDataLine. Between songs the
 * thread rests 8..20 seconds, exactly like the classic radio feel.
 *
 * MOOD-AWARE: the game reports the environment via setEnvironment
 * (underground / night / underwater). The mood is latched when a NEW song
 * starts (priority underwater > cave > night > day) and only shapes the
 * generator parameters of that song - a running song is never cut short:
 *   - day        bright major pentatonic, moderate tempo and density,
 *   - night      slower, sparser, minor-leaning, softer,
 *   - cave       low drones + very sparse echoing notes, long dark echo,
 *   - underwater airy high sine bells, slow attacks, long echo, sparse.
 *
 * Volume is driven externally by SoundManager (music channel). If no audio
 * device exists the thread never starts and every call no-ops.
 */
public final class MusicPlayer {
    private static final int RATE = 22050;

    /** Environment moods, chosen per song: underwater > cave > night > day. */
    private enum Mood {
        DAY("day"), NIGHT("night"), CAVE("cave"), UNDERWATER("underwater");
        final String label;
        Mood(String label) { this.label = label; }
    }

    /** All generator knobs for one mood (see tune()). */
    private static final class Tune {
        final int keyLow, keySpan;         // song key range (MIDI)
        final double minorProb;            // chance of the minor progressions/scale
        final int bpmLow, bpmSpan;         // tempo range
        final double restProb;             // melody rest probability (sparseness)
        final double melodyAmp;            // melody loudness
        final int melodyOct;               // melody octave above the key
        final double padAmp;               // chord pad loudness
        final double padAttack, padRel;    // pad envelope shape (slow = drone feel)
        final double chordLenFactor;       // pad length in bars (>1 overlaps drones)
        final int arpEvery;                // arpeggio every N bars (0 = never)
        final double arpAmp;               // arpeggio loudness
        final boolean bells;               // airy sine-bell melody timbre
        final double pluckDecay;           // pluck ring time (s)
        final double echoSec, echoFb;      // echo delay + feedback
        final double peakTarget;           // normalization peak (soft moods quieter)

        Tune(int keyLow, int keySpan, double minorProb, int bpmLow, int bpmSpan,
             double restProb, double melodyAmp, int melodyOct,
             double padAmp, double padAttack, double padRel, double chordLenFactor,
             int arpEvery, double arpAmp, boolean bells, double pluckDecay,
             double echoSec, double echoFb, double peakTarget) {
            this.keyLow = keyLow; this.keySpan = keySpan;
            this.minorProb = minorProb;
            this.bpmLow = bpmLow; this.bpmSpan = bpmSpan;
            this.restProb = restProb; this.melodyAmp = melodyAmp;
            this.melodyOct = melodyOct;
            this.padAmp = padAmp; this.padAttack = padAttack; this.padRel = padRel;
            this.chordLenFactor = chordLenFactor;
            this.arpEvery = arpEvery; this.arpAmp = arpAmp;
            this.bells = bells; this.pluckDecay = pluckDecay;
            this.echoSec = echoSec; this.echoFb = echoFb;
            this.peakTarget = peakTarget;
        }
    }

    /** Parameter set per mood. Day keeps the original sound of the player. */
    private static Tune tune(Mood m) {
        switch (m) {
            case NIGHT:      // slower, sparser, minor-leaning, softer
                return new Tune(57, 8, 0.85, 44, 10, 0.62, 0.16, 12,
                        0.12, 0.8, 1.2, 0.96, 4, 0.09, false, 1.4, 0.36, 0.26, 0.55);
            case CAVE:       // low drones + sparse echoing notes, dark and long echo
                return new Tune(45, 8, 1.0, 40, 8, 0.78, 0.20, 12,
                        0.15, 1.6, 2.5, 1.05, 0, 0.0, false, 2.2, 0.44, 0.34, 0.62);
            case UNDERWATER: // airy high sine bells, slow attack, long echo, sparse
                return new Tune(72, 6, 0.25, 46, 10, 0.72, 0.18, 12,
                        0.10, 1.0, 1.4, 0.96, 4, 0.07, true, 2.4, 0.46, 0.30, 0.50);
            case DAY:        // bright major pentatonic, moderate tempo/density
            default:
                return new Tune(60, 8, 0.0, 58, 14, 0.42, 0.24, 12,
                        0.16, 0.4, 0.9, 0.96, 2, 0.14, false, 1.1, 0.29, 0.22, 0.72);
        }
    }

    private SourceDataLine line;
    private volatile boolean running = false;
    private Thread thread;
    private volatile float volume = 0.55f;     // 0..1 set by SoundManager
    private volatile boolean muted = false;

    // ---- environment (mood) state; written by setEnvironment, read per song ----
    private volatile boolean envUnderground = false;
    private volatile boolean envNight = false;
    private volatile boolean envUnderwater = false;
    private volatile Mood currentMood = Mood.DAY;
    private volatile boolean inSong = false;
    private long songIndex = 0;                // grows per composed song (seed base)

    /** Starts the background composition thread (call once). */
    public synchronized void start() {
        if (audioDisabledForTest) return;
        if (running) return;
        try {
            AudioFormat fmt = new AudioFormat(RATE, 16, 1, true, false);
            line = openLine(fmt);
            if (line == null) return;
            line.open(fmt, RATE * 4);           // ~90 ms buffer per write chunk
            line.start();
        } catch (Throwable t) {
            System.out.println("[music] audio line unavailable - music disabled: "
                    + t.getClass().getSimpleName());
            line = null;
            return;
        }
        running = true;
        spawnSynth();
    }

    /** Spawns the daemon composition thread (shared by start and the test hook). */
    private void spawnSynth() {
        thread = new Thread(this::run, "music-synth");
        thread.setDaemon(true);
        thread.start();
    }

    /** Opens the first playback-capable mono line on the default mixer. */
    private static SourceDataLine openLine(AudioFormat fmt) {
        try {
            SourceDataLine l = AudioSystem.getSourceDataLine(fmt);
            return l;
        } catch (Throwable t) {
            return null;
        }
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        if (line != null) {
            try { line.stop(); line.close(); } catch (Throwable ignored) {}
            line = null;
        }
    }

    /** Called every tick by SoundManager: drives the live gain. */
    public void setVolume(float v01, boolean mutedNow) {
        volume = Math.max(0f, Math.min(1f, v01));
        muted = mutedNow;
        if (line == null) return;
        try {
            FloatControl g = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
            float v = muted ? 0f : volume;
            float db = v <= 0.001f ? -60f : (float) (20 * Math.log10(v * 0.5));
            g.setValue(Math.max(-60f, Math.min(6f, db)));
        } catch (IllegalArgumentException ignored) { }
    }

    /**
     * Reports the environment for FUTURE songs (thread-safe, callable at any
     * time, even before start). A song already playing always finishes
     * naturally; the mood is latched only when the next song begins, with
     * priority underwater > cave > night > day. If music is off nothing plays.
     */
    public synchronized void setEnvironment(boolean underground, boolean night,
                                            boolean underwater) {
        envUnderground = underground;
        envNight = night;
        envUnderwater = underwater;
        if (!inSong) currentMood = pickMood();  // idle: reflect it right away
    }

    /** Mood priority: underwater > cave > night > day. */
    private Mood pickMood() {
        if (envUnderwater) return Mood.UNDERWATER;
        if (envUnderground) return Mood.CAVE;
        if (envNight) return Mood.NIGHT;
        return Mood.DAY;
    }

    /** Read-only mood label of the song now playing (or of the next song if idle). */
    public String currentMood() { return currentMood.label; }

    /**
     * Latches the mood for a new song and returns a fresh RNG seeded by the
     * song counter + mood, so every song is deterministic and reproducible.
     */
    private synchronized Random beginSong() {
        currentMood = pickMood();
        Mood m = currentMood;
        long seed = 0x5A3C51D5L + songIndex * 1000003L + (m.ordinal() + 1) * 7919L;
        songIndex++;
        inSong = true;
        return new Random(seed);
    }

    private synchronized void endSong() { inSong = false; }

    private final Random rng = new Random();   // only for the silence gaps

    // ---- R3-D jukebox discs ----------------------------------------------------
    /** Disc melody currently playing, or -1 (ambient mode). */
    private volatile int discMelody = -1;

    /** Shared instance for jukebox callers (lazily started). */
    private static MusicPlayer shared;

    /** QA guard: when true, start() never opens a line nor spawns a thread. */
    public static volatile boolean audioDisabledForTest;

    /**
     * Shared MusicPlayer for the jukebox (R3-D). Lazily created and started;
     * if the machine has no audio line every disc call no-ops gracefully.
     */
    public static synchronized MusicPlayer shared() {
        if (shared == null) {
            shared = new MusicPlayer();
            shared.start();
        }
        return shared;
    }

    /**
     * Plays a jukebox disc melody (0..4, the Items.DISC_IDS order), replacing
     * whatever was playing. The melody loops until stopDisc. Thread-safe.
     */
    public synchronized void playDisc(int melodyId) {
        if (melodyId < 0 || melodyId >= DISC_COUNT) return;
        if (!running) start();                    // may fail silently headless
        discMelody = melodyId;
        if (thread != null) thread.interrupt();   // break out of ambient + silence
    }

    /** Stops the given disc if it is the one playing; ambient resumes. */
    public synchronized void stopDisc(int melodyId) {
        if (discMelody == melodyId) {
            discMelody = -1;
            if (thread != null) thread.interrupt();
        }
    }

    /** Whether disc melody id is currently playing (headless test hook). */
    public synchronized boolean playingDisc(int melodyId) { return discMelody == melodyId; }

    /** The melody id currently playing, or -1 (headless test hook). */
    public synchronized int currentDiscForTest() { return discMelody; }

    /** Number of distinct disc melodies (Items.DISC_IDS order). */
    public static final int DISC_COUNT = 5;

    // ---- Composition -------------------------------------------------------------

    private void run() {
        final int chunk = RATE / 10;   // 100 ms of stereo... mono frames
        byte[] buf = new byte[chunk * 2];
        while (running && !Thread.currentThread().isInterrupted()) {
            int disc = discMelody;
            if (disc >= 0) {
                playDiscLoop(disc, buf);
                continue;                       // stopDisc/switch loops again
            }
            playSong(buf);
            if (!running) break;
            // classic silence between pieces
            int restMs = 8000 + rng.nextInt(12000);
            long until = System.currentTimeMillis() + restMs;
            while (running && System.currentTimeMillis() < until) {
                if (discMelody >= 0) break;     // a disc was queued
                // write true silence so the line keeps flowing
                java.util.Arrays.fill(buf, (byte) 0);
                line.write(buf, 0, buf.length);
                try {
                    Thread.sleep(80);
                } catch (InterruptedException ie) {
                    // playDisc kicked us: re-check the disc flag above
                }
            }
        }
    }

    /** Composes + streams one disc pass; loops while the same disc is queued. */
    private void playDiscLoop(int disc, byte[] out) {
        while (running && discMelody == disc) {
            double[] mix = composeDisc(disc);
            applyEcho(mix, Mood.DAY);
            fadeEdges(mix);
            double gain = normalizeGain(mix, Mood.DAY);
            try {
                stream(mix, gain, out);
            } catch (InterruptedException ie) {
                return;                              // playDisc switched melodies
            }
        }
    }

    /** Composes and streams one full piece (~55..100 s). */
    private void playSong(byte[] out) {
        Random r = beginSong();
        Mood m = currentMood;                  // latched for the whole song
        double[] mix = compose(r, m);
        applyEcho(mix, m);
        fadeEdges(mix);
        double gain = normalizeGain(mix, m);
        currentDiscBeingStreamed = -1;         // ambient: matches idle discMelody
        try {
            stream(mix, gain, out);
        } catch (InterruptedException ie) {
            // fall through: a disc was queued mid-song
        } finally {
            endSong();
        }
    }

    // ---- R3-D disc composition --------------------------------------------------

    /**
     * Builds the raw mix for one jukebox disc pass. Each of the 5 discs has
     * its own key/tempo/scale/instrumentation character (deterministic: no
     * RNG at all - every play of "cat" sounds identical):
     *   0 "13"     sparse dark minor piano, long silences
     *   1 "cat"    cheerful bouncy major swing
     *   2 "blocks" rhythmic bass plucks on every beat
     *   3 "chirp"  fast 8th-note arpeggios
     *   4 "far"    airy pentatonic bells, slow and wide
     */
    private double[] composeDisc(int disc) {
        currentDiscBeingStreamed = disc;
        int bpm;
        int keyMidi;
        int[] scale;
        boolean[] rests;                       // per-beat melody play flags
        switch (disc) {
            case 0 -> { bpm = 62;  keyMidi = 50; scale = new int[] {0, 3, 5, 7, 10, 12, 15};
                        rests = new boolean[] {true, false, true, true, false, true, true, true}; }
            case 1 -> { bpm = 132; keyMidi = 64; scale = new int[] {0, 2, 4, 7, 9, 12, 14, 16};
                        rests = new boolean[] {false, false, true, false, false, true, false, true}; }
            case 2 -> { bpm = 116; keyMidi = 48; scale = new int[] {0, 3, 5, 6, 7, 10, 12};
                        rests = new boolean[] {false, false, false, false, false, false, false, false}; }
            case 3 -> { bpm = 128; keyMidi = 60; scale = new int[] {0, 2, 4, 7, 9, 12, 14, 16};
                        rests = new boolean[] {false, true, false, false, true, false, false, true}; }
            default -> { bpm = 84; keyMidi = 67; scale = new int[] {0, 2, 4, 7, 9, 12, 14};
                        rests = new boolean[] {true, true, false, true, false, true, false, true}; }
        }
        double beat = 60.0 / bpm;
        double barSec = beat * 4;
        int bars = 24;                                      // ~14..32 s per pass
        double total = bars * barSec;
        double[] mix = new double[(int) Math.ceil((total + 4) * RATE)];

        // simple i-VI-III-VII (minor) / I-V-vi-IV (major) progression per bar
        int[] prog = (disc == 0 || disc == 2)
                ? new int[] {0, 8, 3, 10}
                : new int[] {0, 7, 9, 5};
        boolean minor = disc == 0 || disc == 2;

        for (int b = 0; b < bars; b++) {
            double barStart = b * barSec;
            int root = keyMidi + prog[b % prog.length];
            // left-hand pad chord (same voicing code as the ambient songs)
            int[] chord = minor ? minorTriadFor(root) : triadFor(root, b % 4 == 3);
            for (int ci = 0; ci < chord.length; ci++) {
                padNote(mix, (int) ((barStart + ci * 0.012) * RATE),
                        (int) (barSec * 0.94 * RATE), chord[ci], 0.10,
                        0.25, 0.55);
            }
            // bass pluck on beats 1 and 3 (rhythmic backbone for "blocks")
            pluck(mix, (int) (barStart * RATE), (int) (beat * 1.4 * RATE),
                    root - 12, disc == 2 ? 0.24 : 0.10, 0.55);
            pluck(mix, (int) ((barStart + beat * 2) * RATE), (int) (beat * 1.4 * RATE),
                    root - 12, disc == 2 ? 0.24 : 0.08, 0.55);
            // melody line on the 8 beats of two bars pattern
            for (int step = 0; step < 8; step++) {
                double pos = barStart + step * (beat / 2.0);
                boolean rest = disc == 2 ? false : rests[(b * 8 + step) % rests.length];
                if (rest) continue;
                int deg = scale[(b * 3 + step * 2) % scale.length];
                int note = keyMidi + 12 + deg;
                int start = (int) (pos * RATE);
                double amp = disc == 1 ? 0.22 : (disc == 4 ? 0.18 : 0.20);
                if (disc == 4) {
                    bell(mix, start, (int) (beat * RATE), note, amp);
                } else if (disc == 3) {
                    // chirp: fast arpeggio through the chord on 8ths
                    int arp = chord[step % chord.length] + 12;
                    pluck(mix, start, (int) (beat * 0.8 * RATE), arp, amp, 0.5);
                } else {
                    pluck(mix, start, (int) (beat * 1.6 * RATE), note, amp, 1.1);
                }
            }
        }
        return mix;
    }

    /** Builds the raw mix for one song from the mood's parameter set. */
    private double[] compose(Random r, Mood m) {
        Tune t = tune(m);
        int keyMidi = t.keyLow + r.nextInt(t.keySpan);        // song key
        boolean minor = r.nextDouble() < t.minorProb;
        int[][] progressions = minor
                ? new int[][] {
                    {0, 5, 3, 7},      // i  VI iv VII
                    {0, 3, 7, 5},      // i  iv  v  VI
                    {0, 7, 5, 3},
                }
                : new int[][] {
                    {0, 7, 9, 5},      // I  V  vi IV  (chord roots relative to key)
                    {0, 5, 7, 5},      // I  IV V  IV
                    {9, 5, 0, 7},      // vi IV I  V
                    {0, 3, 5, 7},      // I  iii IV V
                };
        int[] prog = progressions[r.nextInt(progressions.length)];
        int bpm = t.bpmLow + r.nextInt(t.bpmSpan);
        double beat = 60.0 / bpm;
        double barSec = beat * 4;
        int sections = 3;                                     // A A' B-ish
        int barsPerSection = 8;
        // pentatonic offsets from the key (major or minor pentatonic)
        int[] pent = minor
                ? new int[] {0, 3, 5, 7, 10, 12, 15, 17}
                : new int[] {0, 2, 4, 7, 9, 12, 14, 16};

        double total = sections * barsPerSection * barSec;
        double[] mix = new double[(int) Math.ceil((total + 4) * RATE)];  // +4s tails

        int lastMelody = 0;
        for (int s = 0; s < sections; s++) {
            for (int b = 0; b < barsPerSection; b++) {
                double barStart = (s * barsPerSection + b) * barSec;
                int root = keyMidi + prog[b % prog.length];
                // ---- left hand: soft pad chord (+ drone overlap in caves) ----
                int[] chord = minor
                        ? minorTriadFor(root)
                        : triadFor(root, s % 2 == 1 && b % 4 == 3);  // occasional maj7
                double padLen = barSec * t.chordLenFactor;
                for (int ci = 0; ci < chord.length; ci++) {
                    double start = barStart + ci * 0.012;
                    padNote(mix, (int) (start * RATE), (int) (padLen * RATE),
                            chord[ci], t.padAmp + r.nextDouble() * 0.03,
                            t.padAttack, t.padRel);
                }
                // gentle arpeggio on beats 1..4 (only on the mood's arp bars)
                if (t.arpEvery > 0 && b % t.arpEvery == 0) {
                    for (int a = 0; a < 4; a++) {
                        int note = chord[a % chord.length] + 12;
                        pluck(mix, (int) ((barStart + a * beat) * RATE),
                                (int) (beat * 1.8 * RATE), note, t.arpAmp,
                                t.pluckDecay);
                    }
                }
                // ---- melody: sparse pentatonic phrases ----
                if (s > 0 || b >= 2) {                 // first bars stay ambient
                    double pos = barStart;
                    while (pos < barStart + barSec - 0.2) {
                        if (r.nextDouble() < t.restProb) { // rests dominate: sparse
                            pos += beat * (0.5 + (int) (r.nextDouble() * 2));
                            continue;
                        }
                        int idx = Math.max(0, Math.min(pent.length - 1,
                                lastMelody + r.nextInt(5) - 2));
                        lastMelody = idx;
                        int note = keyMidi + t.melodyOct + pent[idx];
                        double dur = beat * (r.nextDouble() < 0.3 ? 1.5 : 0.75);
                        double amp = t.melodyAmp + r.nextDouble() * 0.06;
                        int start = (int) (pos * RATE);
                        if (t.bells) bell(mix, start, (int) (dur * RATE), note, amp);
                        else pluck(mix, start, (int) (dur * RATE), note, amp,
                                t.pluckDecay);
                        pos += dur + beat * 0.25;
                    }
                }
            }
        }
        return mix;
    }

    /** Soft feedback echo whose length/decay come from the mood. */
    private static void applyEcho(double[] mix, Mood m) {
        Tune t = tune(m);
        int echoSamples = (int) (t.echoSec * RATE);
        for (int i = echoSamples; i < mix.length; i++) {
            mix[i] += mix[i - echoSamples] * t.echoFb;
        }
    }

    /**
     * Linear fades at the song boundaries so a piece always starts and ends
     * at true zero - no click when the mood (or the silence gap) changes.
     */
    private static void fadeEdges(double[] mix) {
        int fin = Math.min(mix.length, (int) (0.10 * RATE));
        for (int i = 0; i < fin; i++) mix[i] *= i / (double) fin;
        int fout = Math.min(mix.length, (int) (1.5 * RATE));
        int n = mix.length;
        for (int i = 0; i < fout; i++) mix[n - 1 - i] *= i / (double) fout;
    }

    /** Peak-normalize to the mood's target level and return the linear gain. */
    private static double normalizeGain(double[] mix, Mood m) {
        double peak = 1e-6;
        for (double v : mix) peak = Math.max(peak, Math.abs(v));
        return tune(m).peakTarget / peak;
    }

    /** Streams the finished mix to the line in chunk-sized writes. */
    private void stream(double[] mix, double gain, byte[] out) throws InterruptedException {
        int n = mix.length;
        for (int i = 0; i < n; i += out.length / 2) {
            int frames = Math.min(out.length / 2, n - i);
            for (int f = 0; f < frames; f++) {
                int v = (int) Math.max(-32767, Math.min(32767,
                        mix[i + f] * gain * 32767.0));
                out[f * 2] = (byte) (v & 0xFF);
                out[f * 2 + 1] = (byte) ((v >> 8) & 0xFF);
            }
            if (!running) return;
            if (discMelody != currentDiscBeingStreamed) throw new InterruptedException();
            line.write(out, 0, frames * 2);
        }
    }

    /** The disc id a stream() call belongs to (interrupt check in playDiscLoop). */
    private volatile int currentDiscBeingStreamed = -1;

    /** Major triad (optionally a maj7 color) around the root, root < 0..+16. */
    private static int[] triadFor(int rootMidi, boolean color) {
        int r = rootMidi - 12;                 // one octave down for the pad
        return color
                ? new int[] {r, r + 4, r + 7, r + 11}
                : new int[] {r, r + 4, r + 7};
    }

    private static int[] minorTriadFor(int rootMidi) {
        int r = rootMidi - 12;
        return new int[] {r, r + 3, r + 7};
    }

    /** Slow-attack soft pad: sine + a soft octave, exp decay envelope. */
    private static void padNote(double[] mix, int start, int len, int midi, double amp,
                                double attackSec, double relSec) {
        double f = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        double w = 2 * Math.PI * f / RATE;
        double w2 = 2 * Math.PI * f * 2.003 / RATE;   // slightly detuned octave
        int attack = Math.min(len, (int) (attackSec * RATE));
        int rel = Math.min(len, (int) (relSec * RATE));
        for (int i = 0; i < len; i++) {
            int idx = start + i;
            if (idx >= mix.length) break;
            double env;
            if (i < attack) env = i / (double) attack;
            else if (i > len - rel) env = Math.max(0, (len - i) / (double) rel);
            else env = 1;
            env *= env;
            mix[idx] += amp * env * (0.55 * Math.sin(w * i) + 0.30 * Math.sin(w2 * i));
        }
    }

    /** Piano-ish pluck: 3 partials with fast attack and exponential decay. */
    private static void pluck(double[] mix, int start, int len, int midi, double amp,
                              double decaySec) {
        double f = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        double w1 = 2 * Math.PI * f / RATE;
        double w2 = 2 * Math.PI * f * 2 / RATE;
        double w3 = 2 * Math.PI * f * 3.01 / RATE;
        double decay = RATE * decaySec;          // seconds of ring
        int n = Math.min(len, mix.length - start);
        for (int i = 0; i < n; i++) {
            double env = Math.exp(-i / decay) * Math.min(1.0, i / 220.0);
            mix[start + i] += amp * env * (Math.sin(w1 * i) + 0.35 * Math.sin(w2 * i)
                    + 0.12 * Math.sin(w3 * i));
        }
    }

    /** Airy sine bell: near-pure sine, slow attack, long shimmering decay. */
    private static void bell(double[] mix, int start, int len, int midi, double amp) {
        double f = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        double w1 = 2 * Math.PI * f / RATE;
        double w2 = 2 * Math.PI * f * 2.756 / RATE;   // faint inharmonic shimmer
        double decay = RATE * 2.4;
        int attack = Math.min(len, (int) (0.30 * RATE));
        int n = Math.min(len, mix.length - start);
        for (int i = 0; i < n; i++) {
            double env = Math.exp(-i / decay)
                    * (i < attack ? i / (double) attack : 1.0);
            mix[start + i] += amp * env * (Math.sin(w1 * i) + 0.10 * Math.sin(w2 * i));
        }
    }

    // ---- test / diagnostics hooks (package-private, unused by the game) ---------

    /**
     * Renders the NEXT song (latching the pending mood) to a PCM byte array
     * (mono, 16-bit LE, 22050 Hz) exactly as playSong would stream it, but
     * without touching any audio line. Deterministic for a given song index
     * and mood.
     */
    byte[] renderNextSongForTest() {
        Random r = beginSong();
        Mood m = currentMood;
        double[] mix = compose(r, m);
        applyEcho(mix, m);
        fadeEdges(mix);
        return pcmBytes(mix, normalizeGain(mix, m));
    }

    private static byte[] pcmBytes(double[] mix, double gain) {
        byte[] pcm = new byte[mix.length * 2];
        for (int i = 0; i < mix.length; i++) {
            int v = (int) Math.max(-32767, Math.min(32767, mix[i] * gain * 32767.0));
            pcm[i * 2] = (byte) (v & 0xFF);
            pcm[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return pcm;
    }

    /** Last value passed to setVolume (0 = muted), for headless tests. */
    float volumeForTest() { return volume; }

    /** Whether setVolume was told the output is muted, for headless tests. */
    boolean mutedForTest() { return muted; }

    /** Runs the synth loop against a caller-supplied line (headless tests). */
    synchronized void startForTest(SourceDataLine testLine) {
        if (running) return;
        line = testLine;
        running = true;
        spawnSynth();
    }
}
