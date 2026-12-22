package com.mineclone.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Complete game audio engine built on {@code javax.sound.sampled} (part of
 * the JVM - no new dependencies, works on Windows/macOS/Linux).
 *
 * Features:
 *  - real Minecraft sound recordings (converted ogg vorbis -> PCM wav,
 *    22050 Hz mono 16-bit) preloaded from the jar resources, 2-4 variants
 *    per logical name (plus playback-rate "pitch jitter" re-renders),
 *  - six mix channels (Music / Weather / Blocks / Players / Ambient / UI)
 *    each with its own volume slider under a master volume + mute,
 *  - 3D positional playback: distance attenuation and stereo panning
 *    relative to the camera yaw,
 *  - random variant selection + gain jitter to avoid repetition,
 *  - the generic "mob_death" event aliases onto every per-mob death pool
 *    (death_pig, death_zombie, ...) so both call styles resolve,
 *  - a global voice cap so sounds never pile up into noise,
 *  - seamless ambient loops (wind, rain, cave, birds, crickets, water,
 *    underwater) crossfaded by game state every tick. Every wav in the
 *    library is converted from the user-supplied sound packs (rule: sounds
 *    come ONLY from the user's files - no synthesized audio is shipped or
 *    generated at runtime). "jump" has no vanilla recording and is aliased
 *    onto the real step_grass pool; the MUSIC channel is silent because the
 *    packs contain no music tracks.
 *  - full graceful degradation: on a machine with no audio device the
 *    engine reports {@code available() == false} and every call no-ops.
 */
public final class SoundManager {
    public enum Channel { MUSIC, WEATHER, BLOCKS, PLAYERS, AMBIENT, UI }

    public static final float MAX_HEAR_DIST = 26.0f;
    private static final int MAX_VOICES = 10;
    /** One-shot rate limiting: keeps several systems firing in the same
     *  tick from stacking into a wall of noise. */
    private static final long MIN_GAP_BETWEEN_ANY_NS = 30_000_000L;    // 30 ms
    private static final long MIN_GAP_PER_SOUND_NS  = 180_000_000L;    // 180 ms

    private static final class Sample {
        final AudioFormat format;
        final byte[] data;
        Sample(AudioFormat f, byte[] d) { format = f; data = d; }
    }

    private final Map<String, Sample[]> library = new HashMap<>();
    private final List<Clip> loops = new ArrayList<>();
    /** R3: on-demand situational loops (fire/campfire/elytra) by logical name. */
    private final Map<String, Clip> namedLoops = new HashMap<>();
    private final Random rng = new Random();
    private final boolean available;
    private long lastAnyVoiceNs = 0;
    private final Map<String, Long> lastVoiceNs = new HashMap<>();

    // loop clips (kept always running at low gain, crossfaded)
    private Clip loopWind, loopRain, loopCave, loopBirds, loopCrickets, loopWater,
            loopUnderwater;
    private float gWind, gRain, gCave, gBirds, gCrickets, gWater, gUnderwater; // current gains 0..1
    private float tWind, tRain, tCave, tBirds, tCrickets, tWater, tUnderwater; // target gains
    // NOTE: the old runtime-synthesized ambient piano (MusicPlayer) was removed:
    // the user rule is that every sound must come from the supplied sound packs,
    // and those packs contain no music tracks - so the MUSIC channel is silent.

    private int activeVoices = 0;

    // listener state (updated every tick by the game)
    private double lx, ly, lz;
    private float yawRad;

    // ---- channel volumes 0..1 (set from Options) -----------------------------
    private final float[] channelVol = new float[Channel.values().length];
    private float masterVol = 1f;
    private boolean muted = false;

    public SoundManager() {
        boolean ok = true;
        for (Channel c : Channel.values()) channelVol[c.ordinal()] = 1f;
        try {
            loadAll();
            // probe that we can actually open a line (headless CI has none)
            Clip probe = AudioSystem.getClip();
            probe.close();
        } catch (Throwable t) {
            System.out.println("[audio] no audio device or decoder available: "
                    + t.getClass().getSimpleName() + " - game continues silently");
            ok = false;
        }
        available = ok;
        if (available) startLoops();
    }

    public boolean available() { return available; }

    // ---- volume control -------------------------------------------------------

    public void setChannelVolume(Channel c, float v01) {
        channelVol[c.ordinal()] = Math.max(0f, Math.min(1f, v01));
    }

    public float channelVolume(Channel c) { return channelVol[c.ordinal()]; }

    public void setMasterVolume(float v01) { masterVol = Math.max(0f, Math.min(1f, v01)); }
    public float masterVolume() { return masterVol; }
    public void setMuted(boolean m) { muted = m; }
    public boolean muted() { return muted; }

    // ---- resource loading ------------------------------------------------------

    /** Logical name -> wav file basename(s). Variants share a prefix. */
    private static String[] filesOf(String name) {
        // e.g. "step_grass" -> step_grass_0..3, "arrow_hit" has 4 variants
        List<String> files = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String f = name + "_" + i;
            if (SoundManager.class.getResource("/sounds/" + f + ".wav") != null) {
                files.add(f);
            }
        }
        if (files.isEmpty()) files.add(name); // exact single file
        return files.toArray(new String[0]);
    }

    private Sample loadSample(String file) throws IOException, UnsupportedAudioFileException {
        try (InputStream raw = SoundManager.class.getResourceAsStream("/sounds/" + file + ".wav")) {
            if (raw == null) throw new IOException("missing sound resource: " + file);
            // AudioSystem requires a mark/reset-capable stream (jar streams are not)
            AudioInputStream ais = AudioSystem.getAudioInputStream(
                    new java.io.BufferedInputStream(raw));
            AudioFormat fmt = ais.getFormat();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = ais.read(buf)) > 0) bos.write(buf, 0, n);
            ais.close();
            return new Sample(fmt, bos.toByteArray());
        }
    }

    private void loadAll() {
        String[] names = {
                // steps
                "step_grass", "step_stone", "step_wood", "step_sand", "step_gravel",
                // dig hits
                "dig_grass", "dig_stone", "dig_wood", "dig_sand", "dig_gravel",
                "dig_glass", "dig_leaves", "dig_snow",
                // breaks
                "break_grass", "break_stone", "break_wood", "break_sand", "break_gravel",
                "break_glass", "break_leaves", "break_snow",
                // places
                "place_grass", "place_stone", "place_wood", "place_sand", "place_gravel",
                "place_glass", "place_leaves", "place_snow",
                // player - the jump event is NOT loaded from a wav (no vanilla
                // recording in the packs); loadAll() aliases it onto step_grass
                "land_soft", "land_hard", "splash", "swim", "bubble",
                "hurt", "eat",
                // weapons
                "bow_shoot",
                // creeper
                "fuse", "explosion",
                // mob voices, hurt grunts and the death sound (real recordings)
                "voice_pig", "voice_cow", "voice_sheep", "voice_chicken",
                "voice_zombie", "voice_skeleton", "voice_spider", "voice_wolf",
                "voice_villager",
                "hurt_pig", "hurt_cow", "hurt_sheep", "hurt_chicken",
                "hurt_zombie", "hurt_skeleton", "hurt_spider", "hurt_wolf",
                "hurt_villager", "mob_death",
                // per-mob death sounds (Mob.deathSoundName); "mob_death" above
                // stays the generic alias pool merged from all of these below
                "death_pig", "death_zombie", "death_sheep", "death_creeper",
                "death_cow", "death_chicken", "death_skeleton", "death_spider",
                "death_wolf", "death_villager",
                // ui
                "click", "pop", "inv_open", "inv_close", "craft", "switch", "lever",
                "door_open", "door_close", "level_up",
                // chest UI + unlockable events (bow hits, xp orb, drinking,
                // eating finish, fire/lava fizz)
                "chest_open", "chest_close", "arrow_hit", "orb", "burp", "drink",
                "fizz",
                // minigame sfx (Breakout/Minesweeper/MiniCraft/Apps)
                "hit", "stone",
                // one-shots with distinct files
                "thunder_0", "thunder_1",
                // ---- R3 wave: new mobs (real vanilla recordings) ------------
                "voice_horse", "hurt_horse", "death_horse",
                "voice_camel", "hurt_camel", "death_camel",
                "voice_dolphin", "hurt_dolphin", "death_dolphin",
                "voice_cat", "hurt_cat", "death_cat",
                "voice_llama", "hurt_llama", "death_llama",
                "voice_axolotl", "hurt_axolotl", "death_axolotl",
                "voice_bee", "hurt_bee", "death_bee",
                "voice_pillager", "hurt_pillager", "death_pillager",
                "hurt_wither", "death_wither",
                "golem_attack", "golem_damage", "golem_death",
                // ---- R3 wave: items / blocks -------------------------------
                "horse_gallop", "horse_jump", "horse_land", "horse_breathe",
                "horse_eat", "horse_armor", "horse_angry",
                "camel_dash", "camel_eat", "camel_sit", "camel_stand",
                "dolphin_idle", "dolphin_idle_water", "dolphin_attack",
                "dolphin_jump", "dolphin_play", "dolphin_splash",
                "bee_aggressive", "bee_sting", "bee_pollinate",
                "cat_meow", "cat_purr", "cat_hiss", "cat_beg", "cat_eat",
                "llama_angry", "llama_spit", "llama_eat",
                "axolotl_attack", "axolotl_idle",
                "pillager_celebrate", "raid_horn",
                "wither_idle", "wither_spawn", "wither_shoot",
                "boat_paddle_water", "boat_paddle_land",
                "bobber_cast", "bobber_retrieve", "fish_flop", "fish_swim",
                "firework_launch", "firework_blast", "firework_twinkle",
                "trident_throw", "trident_hit", "trident_return",
                "trident_impact", "trident_riptide",
                "crossbow_shoot", "crossbow_load_start",
                "crossbow_load_middle", "crossbow_load_end",
                "shield_block",
                "brush", "brush_complete",
                "note_bass", "note_snare", "note_bell", "note_flute",
                "note_banjo", "note_bd", "note_bit", "note_hat", "note_pling",
                "hopper_click", "snowball_throw",
        };
        for (String name : names) {
            String[] files = filesOf(name);
            List<Sample> got = new ArrayList<>();
            for (String f : files) {
                try {
                    got.add(loadSample(f));
                } catch (Throwable missing) {
                    // A single missing variant must never kill the whole
                    // audio engine - skip it and keep the rest playable.
                    System.out.println("[audio] missing sound file: " + f);
                }
            }
            if (!got.isEmpty()) library.put(name, got.toArray(new Sample[0]));
        }
        // "jump" has no vanilla recording in the user's packs (map entry []) and
        // vanilla Minecraft itself plays no jump sound. The legacy call sites
        // (Game.java player/mob jumps) keep working by aliasing the logical name
        // onto the real step_grass pool (sounds2/step/grass1-3.ogg); the callers
        // already use low volumes (0.35/0.6), so it reads as a soft scuff.
        Sample[] stepGrass = library.get("step_grass");
        if (stepGrass != null) library.put("jump", stepGrass);
        // loops are loaded individually (a missing loop is skipped too)
        loopWind  = makeLoopClip("wind_loop");
        loopRain  = makeLoopClip("rain_loop");
        loopCave  = makeLoopClip("cave_loop");
        loopBirds = makeLoopClip("birds_loop");
        loopCrickets = makeLoopClip("crickets_loop");
        loopWater = makeLoopClip("water_loop");
        loopUnderwater = makeLoopClip("underwater_loop");

        // Generic death alias: the game's legacy call site plays "mob_death"
        // for every mob (Game.playMobSounds). Merge all per-mob death pools
        // into it so both the generic name AND the per-type names from
        // Mob.deathSoundName ("death_zombie" etc.) resolve to real recordings.
        List<Sample> genericDeath = new ArrayList<>();
        Sample[] baseDeath = library.get("mob_death");
        if (baseDeath != null) {
            for (Sample s : baseDeath) genericDeath.add(s);
        }
        for (Map.Entry<String, Sample[]> e : library.entrySet()) {
            if (e.getKey().startsWith("death_")) {
                for (Sample s : e.getValue()) genericDeath.add(s);
            }
        }
        if (!genericDeath.isEmpty()) {
            library.put("mob_death", genericDeath.toArray(new Sample[0]));
        }

        // ---- R3 voice aliases: new mobs reuse their idle/hurt/death pools ---
        aliasPool("voice_horse", "horse_idle");
        aliasPool("hurt_horse", "horse_hurt");
        aliasPool("death_horse", "horse_death");
        aliasPool("voice_camel", "camel_idle");
        aliasPool("hurt_camel", "camel_hurt");
        aliasPool("death_camel", "camel_death");
        aliasPool("voice_dolphin", "dolphin_idle");
        aliasPool("hurt_dolphin", "dolphin_hurt");
        aliasPool("death_dolphin", "dolphin_death");
        aliasPool("voice_cat", "cat_meow");
        aliasPool("hurt_cat", "cat_hiss");
        aliasPool("death_cat", "llama_death"); // no real cat death recording; reuse llama death (near-identical small cat).
        aliasPool("voice_llama", "llama_idle");
        aliasPool("hurt_llama", "llama_hurt");
        aliasPool("voice_axolotl", "axolotl_idle");
        aliasPool("hurt_axolotl", "axolotl_hurt");
        aliasPool("death_axolotl", "axolotl_death");
        aliasPool("voice_bee", "bee_pollinate");
        aliasPool("hurt_bee", "bee_hurt");
        aliasPool("death_bee", "bee_death");
        aliasPool("voice_pillager", "pillager_idle");
        aliasPool("hurt_pillager", "pillager_hurt");
        aliasPool("death_pillager", "pillager_death");
        aliasPool("hurt_wither", "wither_hurt");
        aliasPool("death_wither", "wither_death");
    }

    /** library.put(dst, library.get(src)) if src exists - silent no-op otherwise. */
    private void aliasPool(String dst, String src) {
        Sample[] s = library.get(src);
        if (s != null) library.put(dst, s);
    }

    /**
     * R3: on-demand situational loop (fire, campfire, elytra glide).
     * Start with {@code on=true}; call again with volume to adjust;
     * stop with {@code on=false}. Multiple callers per name are merged by
     * last-writer-wins - the game layer is responsible for arbitration.
     */
    public void setNamedLoop(String name, boolean on, float vol01) {
        if (!available) return;
        Clip c = namedLoops.get(name);
        if (on) {
            if (c == null) {
                try {
                    String[] files = filesOf(name);
                    if (files.length == 0) return;
                    Sample sm = loadSample(files[0]);
                    c = AudioSystem.getClip();
                    c.open(sm.format, sm.data, 0, sm.data.length);
                    c.loop(Clip.LOOP_CONTINUOUSLY);
                    c.start();
                    namedLoops.put(name, c);
                } catch (Throwable t) {
                    if (c != null) { try { c.close(); } catch (Throwable ignored) {} }
                    namedLoops.remove(name);
                    return;
                }
            }
            float v = Math.max(0f, Math.min(1f, vol01)) * channelVol[Channel.BLOCKS.ordinal()] * masterVol * (muted ? 0f : 1f);
            setGain(c, v);
        } else if (c != null) {
            try { c.stop(); c.close(); } catch (Throwable ignored) {}
            namedLoops.remove(name);
        }
    }

    private Clip makeLoopClip(String name) {
        try {
            // loop wavs are stored as variant pools like every other event
            // (<name>_0.wav); filesOf() resolves that variant and falls back
            // to the exact <name>.wav name for older layouts
            Sample s = normalizeForLoop(loadSample(filesOf(name)[0]));
            Clip c = null;
            try {
                c = AudioSystem.getClip();
                c.open(s.format, s.data, 0, s.data.length);
                c.loop(Clip.LOOP_CONTINUOUSLY);
                setGain(c, 0.0001f);
            } catch (Throwable t) {
                if (c != null) c.close();
                throw new IOException("cannot open loop " + name + ": " + t);
            }
            loops.add(c);
            return c;
        } catch (Throwable t) {
            System.out.println("[audio] ambient loop unavailable, skipped: " + name);
            return null;
        }
    }

    /**
     * Brings an ambient loop recording to a uniform peak (~0.9) so every
     * loop is audible at a sane mixer gain: the supplied packs contain very
     * quiet recordings (water peak 0.07, wind 0.06, underwater 0.03) next
     * to loud ones (birds 0.97), which made the ambience mix unbalanced.
     * Mono 16-bit only; anything else passes through untouched.
     */
    private static Sample normalizeForLoop(Sample s) {
        try {
            if (s.format.getChannels() != 1 || s.format.getSampleSizeInBits() != 16) return s;
            int n = s.data.length / 2;
            int peak = 1;
            for (int i = 0; i < n; i++) {
                int v = (short) ((s.data[2 * i] & 0xFF) | (s.data[2 * i + 1] << 8));
                if (v < 0) v = -v;
                if (v > peak) peak = v;
            }
            if (peak >= 29000) return s;   // already loud - leave as recorded
            double gain = 0.9 * 32767.0 / peak;
            byte[] out = new byte[s.data.length];
            for (int i = 0; i < n; i++) {
                int v = (short) ((s.data[2 * i] & 0xFF) | (s.data[2 * i + 1] << 8));
                int g = (int) Math.round(v * gain);
                if (g > 32767) g = 32767;
                if (g < -32768) g = -32768;
                out[2 * i] = (byte) g;
                out[2 * i + 1] = (byte) (g >> 8);
            }
            return new Sample(s.format, out);
        } catch (Throwable t) {
            return s;
        }
    }

    private void startLoops() {
        for (Clip c : loops) c.start();
        // No generative music: the user rule is that every sound must come from
        // the supplied sound packs, and they contain no music tracks, so the
        // MUSIC channel stays silent instead of playing synthesized audio.
    }

    // ---- playback core ---------------------------------------------------------

    private void setGain(Clip c, float vol01) {
        try {
            FloatControl g = (FloatControl) c.getControl(FloatControl.Type.MASTER_GAIN);
            float db = vol01 <= 0.0001f ? -60f : (float) (20.0 * Math.log10(vol01));
            db = Math.max(-60f, Math.min(3f, db));
            g.setValue(db);
        } catch (IllegalArgumentException ignored) {
            // mixer without gain control: play at fixed volume
        }
    }

    private void setPan(Clip c, float pan) {
        try {
            FloatControl p = (FloatControl) c.getControl(FloatControl.Type.PAN);
            p.setValue(Math.max(-1f, Math.min(1f, pan)));
        } catch (IllegalArgumentException ignored) {
            // mono line: ignore
        }
    }

    private Clip takeVoice() {
        try {
            return AudioSystem.getClip();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Plays a sound immediately with the given final mix volume (0..1). */
    private void playRaw(Channel ch, String name, float volume, float pan) {
        if (!available || volume <= 0.003f) return;
        if (muted || masterVol <= 0f) return;
        if (activeVoices >= MAX_VOICES) return;
        // rate limit: no more than one voice per 30 ms overall and one per
        // 180 ms per logical sound - stops the early-game "wall of noise"
        long now = System.nanoTime();
        if (now - lastAnyVoiceNs < MIN_GAP_BETWEEN_ANY_NS) return;
        Long last = lastVoiceNs.get(name);
        if (last != null && now - last < MIN_GAP_PER_SOUND_NS) return;
        if (lastVoiceNs.size() > 96) lastVoiceNs.clear();
        lastAnyVoiceNs = now;
        lastVoiceNs.put(name, now);

        Sample[] samples = library.get(name);
        if (samples == null) return;
        Sample s = samples[rng.nextInt(samples.length)];

        final Clip c = takeVoice();
        if (c == null) return;
        try {
            if (c.isRunning()) c.stop();
            c.setMicrosecondPosition(0);
            c.open(s.format, s.data, 0, s.data.length);
            float v = volume * channelVol[ch.ordinal()] * masterVol;
            setGain(c, v * (0.92f + rng.nextFloat() * 0.16f));
            setPan(c, pan);
            activeVoices++;
            c.addLineListener(ev -> {
                if (ev.getType() == LineEvent.Type.STOP) {
                    activeVoices = Math.max(0, activeVoices - 1);
                    c.close();   // free the line immediately (no leaks)
                }
            });
            c.start();
        } catch (Throwable ignored) {
            try { c.close(); } catch (Throwable ignored2) { }
            activeVoices = Math.max(0, activeVoices - 1);
        }
    }

    // ---- public one-shots -------------------------------------------------------

    /** UI / global sound (no positioning). */
    public void playGlobal(Channel ch, String name, float volume) {
        playRaw(ch, name, volume, 0f);
    }

    /**
     * 3D positional sound. Volume falls off with distance from the listener
     * and the sound is panned to the correct side of the camera.
     */
    public void play3D(Channel ch, String name, float baseVolume,
                       double x, double y, double z) {
        if (!available) return;
        double dx = x - lx, dy = y - ly, dz = z - lz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist > MAX_HEAR_DIST) return;
        float att = (float) Math.pow(Math.max(0.0, 1.0 - dist / MAX_HEAR_DIST), 1.5);
        if (att <= 0.003f) return;

        // pan: project the direction onto the listener's right vector
        float sinY = (float) Math.sin(yawRad), cosY = (float) Math.cos(yawRad);
        double rx = cosY, rz = -sinY;                    // right = forward rotated -90 deg
        double inv = dist > 1e-4 ? 1.0 / dist : 0;
        float pan = (float) ((dx * rx + dz * rz) * inv) * 0.8f;

        playRaw(ch, name, baseVolume * att, pan);
    }

    /** Convenience: sound made by this player at their own position. */
    public void playSelf(Channel ch, String name, float volume) {
        playRaw(ch, name, volume, 0f);
    }

    // ---- per-tick ambient mixing -------------------------------------------------

    /** Sets loop target volumes from the game state (called every tick).
     *  E6 (user rule: no sounds that play by themselves): the constant wind
     *  bed and the cave whoosh loop are GONE in clear weather / open air -
     *  wind only rides on visible rain, and the cave loop stays silent.
     *  Rain, birds, crickets, water and underwater remain: they are tied to
     *  conditions the player can SEE (weather, time of day, water nearby). */
    public void setAmbientTargets(boolean raining, boolean thundering,
                                  float dayness,     // 0 night .. 1 day
                                  boolean underground,
                                  float nearWater) { // 0..1 closeness to open water
        // E6b (calmer ambience): every bed runs at a gentler level so two
        // loops sounding together read as atmosphere, not as noise.
        tWind = raining ? 0.15f : 0f;
        tRain = raining ? 0.55f : 0f;
        tCave = 0f;
        tBirds = dayness > 0.5f && !raining ? 0.30f * dayness : 0f;
        tCrickets = dayness < 0.35f && !raining ? 0.28f * (1f - dayness / 0.35f) : 0f;
        tWater = 0.45f * nearWater;
    }

    /** Reports the environment every tick. The generative music is gone (user
     *  rule: sounds come only from the packs), so this drives the underwater
     *  ambience loop: the game already reports the player's submersion here,
     *  so no extra hook is required. */
    public void setMusicEnvironment(boolean underground, boolean night, boolean underwater) {
        tUnderwater = underwater ? 0.75f : 0f;
    }

    /** Explicit underwater ambience control (0..1) for callers that track
     *  submersion themselves; setMusicEnvironment already feeds this. */
    public void setUnderwaterAmbient(float v01) {
        tUnderwater = Math.max(0f, Math.min(1f, v01));
    }

    /** Smooths loop gains toward their targets (called every tick). */
    public void tickLoops(float dt) {
        if (!available) return;
        float k = Math.min(1f, dt * 0.8f);   // slower fade: gentle in, gentle out
        gWind += (tWind - gWind) * k;
        gRain += (tRain - gRain) * k;
        gCave += (tCave - gCave) * k;
        gBirds += (tBirds - gBirds) * k;
        gCrickets += (tCrickets - gCrickets) * k;
        gWater += (tWater - gWater) * k;
        gUnderwater += (tUnderwater - gUnderwater) * k;

        float master = muted ? 0f : masterVol;
        if (loopWind != null)    setGain(loopWind, gWind * channelVol[Channel.AMBIENT.ordinal()] * master);
        if (loopRain != null)    setGain(loopRain, gRain * channelVol[Channel.WEATHER.ordinal()] * master);
        if (loopCave != null)    setGain(loopCave, gCave * channelVol[Channel.AMBIENT.ordinal()] * master);
        if (loopBirds != null)   setGain(loopBirds, gBirds * channelVol[Channel.AMBIENT.ordinal()] * master);
        if (loopCrickets != null) setGain(loopCrickets, gCrickets * channelVol[Channel.AMBIENT.ordinal()] * master);
        if (loopWater != null)   setGain(loopWater, gWater * channelVol[Channel.AMBIENT.ordinal()] * master);
        if (loopUnderwater != null) setGain(loopUnderwater, gUnderwater * channelVol[Channel.AMBIENT.ordinal()] * master);
    }

    /** One-shot thunder at a random far-away direction (distant, not deafening). */
    public void playThunder() {
        if (!available) return;
        String name = rng.nextBoolean() ? "thunder_0" : "thunder_1";
        playRaw(Channel.WEATHER, name, 0.55f, (float) (rng.nextDouble() * 1.4 - 0.7));
    }

    /** Updates the 3D listener (camera position + yaw). */
    public void setListener(double x, double y, double z, float yaw) {
        lx = x; ly = y; lz = z; yawRad = yaw;
    }

    /** Releases all audio lines (called on shutdown). */
    public void shutdown() {
        if (!available) return;
        for (Clip c : loops) {
            try { c.stop(); c.close(); } catch (Throwable ignored) {}
        }
        loops.clear();
    }

    // ---- self-test helper --------------------------------------------------------

    /** Decodes every resource and returns the number of loadable sounds. */
    public static int verifyResources() throws IOException, UnsupportedAudioFileException {
        SoundManager m = new SoundManager();
        if (m.library.isEmpty()) throw new IOException("sound library is empty");
        return m.library.size();
    }
}
