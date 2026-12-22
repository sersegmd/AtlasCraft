package com.mineclone.world;

import com.mineclone.audio.MusicPlayer;
import com.mineclone.audio.SoundManager;
import com.mineclone.inventory.Items;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * R3-D music blocks: NOTE_BLOCK and JUKEBOX behavior + the redstone trigger
 * path for COMMAND_BLOCK.
 *
 * NOTE_BLOCK
 *  - right-click cycles the pitch 0..24 (vanilla 25 step scale) and plays the
 *    new note immediately. Pitch state is session-transient (static map keyed
 *    by {@link World#packPos}) - there is no World meta store yet, so nothing
 *    is persisted with the save (EXT5-free by design).
 *  - instrument by pitch range (SoundManager's play API has no pitch param):
 *    0-8 bass, 9-16 bell, 17-24 flute.
 *  - redstone: a power RISE (lever/torch/wire turning on next to the block)
 *    plays the current note. Wired through WorldSystems.onNeighborChanged ->
 *    {@link #onNeighborChange(World, int, int, int)}.
 *
 * JUKEBOX
 *  - right-click with a music disc (Items.DISC_IDS) inserts it and starts a
 *    DISTINCT generated melody per disc through the runtime synthesizer
 *    (MusicPlayer.playDisc - the sound packs contain no music tracks, the
 *    disc "recordings" are composed at play time, allowed by the R3 brief).
 *  - right-click empty hand ejects the disc (Game patch gives the item back).
 *  - breaking a jukebox with a disc inside stops the music and reports the
 *    disc id so Game can drop it.
 *
 * COMMAND_BLOCK (redstone trigger only; the editor GUI lives in
 * render/HudOverlay + world/CommandBlocks).
 *
 * All methods are null/headless-safe: with no SoundManager wired (audio =
 * null, QA) the sounds simply do not play.
 */
public final class MusicBlocks {
    private MusicBlocks() {}

    /** Sound hook wired by Game (its private SoundManager field). */
    public static SoundManager audio;

    /** Pitch 0..24 per note block position (session-transient). */
    private static final Map<Long, Byte> NOTE_PITCH = new HashMap<>();
    /** Inserted disc item id per jukebox position (session-transient). */
    private static final Map<Long, Integer> JUKEBOX_DISC = new HashMap<>();
    /** Last redstone power state of note blocks (rise detection). */
    private static final Set<Long> NOTE_POWERED = new HashSet<>();
    /** Last redstone power state of command blocks (rise detection). */
    private static final Set<Long> COMMAND_POWERED = new HashSet<>();

    public static final int NOTE_MAX_PITCH = 24;

    // ------------------------------------------------------------------
    // NOTE BLOCK
    // ------------------------------------------------------------------

    /** Current pitch 0..24 at a note block position. */
    public static int pitchAt(World w, int x, int y, int z) {
        Byte p = NOTE_PITCH.get(World.packPos(x, y, z));
        return p == null ? 0 : p;
    }

    /** Instrument sound name for a pitch (bass / bell / flute by range). */
    public static String instrumentFor(int pitch) {
        if (pitch <= 8) return "note_bass";
        if (pitch <= 16) return "note_bell";
        return "note_flute";
    }

    /** Plays the note at a note block (sound at the block's position). */
    public static void playNote(World w, int x, int y, int z) {
        int pitch = pitchAt(w, x, y, z);
        if (audio != null) {
            audio.play3D(SoundManager.Channel.BLOCKS, instrumentFor(pitch),
                    0.85f, x + 0.5, y + 0.5, z + 0.5);
        }
        // "Musician" advancement fires the first time any note block plays
        com.mineclone.data.VanillaData.triggerAdvancement("r3/musician");
    }

    /**
     * Right-click on a note block: cycles the pitch 0..24 (wraps) and plays
     * the new note. Returns true (the click is always consumed).
     */
    public static boolean useNoteBlock(World w, int x, int y, int z) {
        long key = World.packPos(x, y, z);
        byte next = (byte) ((pitchAt(w, x, y, z) + 1) % (NOTE_MAX_PITCH + 1));
        NOTE_PITCH.put(key, next);
        playNote(w, x, y, z);
        return true;
    }

    // ------------------------------------------------------------------
    // JUKEBOX
    // ------------------------------------------------------------------

    /** Melody index of a disc item id inside Items.DISC_IDS, or -1. */
    public static int discMelodyIndex(int itemId) {
        int[] discs = Items.DISC_IDS;
        for (int i = 0; i < discs.length; i++) {
            if (discs[i] == itemId) return i;
        }
        return -1;
    }

    public static String discName(int melodyIndex) {
        return switch (melodyIndex) {
            case 0 -> "13";
            case 1 -> "cat";
            case 2 -> "blocks";
            case 3 -> "chirp";
            case 4 -> "far";
            default -> "?";
        };
    }

    /** True while this jukebox position is playing a disc. */
    public static boolean isPlaying(World w, int x, int y, int z) {
        return JUKEBOX_DISC.containsKey(World.packPos(x, y, z));
    }

    /** Inserted disc item id at a jukebox position, or 0. */
    public static int discAt(World w, int x, int y, int z) {
        Integer d = JUKEBOX_DISC.get(World.packPos(x, y, z));
        return d == null ? 0 : d;
    }

    /**
     * Right-click on a jukebox.
     *
     * @return -1 when the click was NOT consumed (not a jukebox interaction),
     *         0 when consumed with no give-back, or a disc item id (>0) that
     *         the caller must hand back to the player (eject path).
     */
    public static int useJukebox(World w, int x, int y, int z, int heldItemId) {
        long key = World.packPos(x, y, z);
        Integer current = JUKEBOX_DISC.get(key);
        if (current != null) {
            // playing: any right-click ejects (disc id goes back to the player)
            stopJukebox(w, x, y, z);
            return current;
        }
        if (heldItemId > 0) {
            int melody = discMelodyIndex(heldItemId);
            if (melody < 0) return -1;          // a non-disc held item: not ours
            JUKEBOX_DISC.put(key, heldItemId);
            MusicPlayer.shared().playDisc(melody);
            if (audio != null) {
                audio.play3D(SoundManager.Channel.BLOCKS, "note_bell",
                        0.5f, x + 0.5, y + 0.5, z + 0.5);
            }
            return 0;
        }
        return -1;                              // empty hand on empty jukebox
    }

    /** Stops the disc at a jukebox (eject / break) and forgets its state. */
    public static void stopJukebox(World w, int x, int y, int z) {
        long key = World.packPos(x, y, z);
        Integer current = JUKEBOX_DISC.remove(key);
        if (current != null) {
            MusicPlayer.shared().stopDisc(discMelodyIndex(current));
        }
    }

    /**
     * A jukebox was broken: stops the music. Returns the disc item id that
     * must be dropped by the caller (0 = none).
     */
    public static int onBreak(World w, int x, int y, int z) {
        long key = World.packPos(x, y, z);
        Integer current = JUKEBOX_DISC.remove(key);
        NOTE_PITCH.remove(key);
        COMMAND_POWERED.remove(key);
        NOTE_POWERED.remove(key);
        if (current != null) {
            MusicPlayer.shared().stopDisc(discMelodyIndex(current));
            return current;
        }
        return 0;
    }

    // ------------------------------------------------------------------
    // Redstone trigger path (WorldSystems.onNeighborChanged)
    // ------------------------------------------------------------------

    /**
     * A block changed near here: re-evaluate the note/command blocks at the
     * changed position and its 6 neighbours and act on power RISES.
     */
    public static void onNeighborChange(World w, int x, int y, int z) {
        checkNote(w, x, y, z);
        checkCommand(w, x, y, z);
        checkNote(w, x + 1, y, z);
        checkNote(w, x - 1, y, z);
        checkNote(w, x, y + 1, z);
        checkNote(w, x, y - 1, z);
        checkNote(w, x, y, z + 1);
        checkNote(w, x, y, z - 1);
        checkCommand(w, x + 1, y, z);
        checkCommand(w, x - 1, y, z);
        checkCommand(w, x, y + 1, z);
        checkCommand(w, x, y - 1, z);
        checkCommand(w, x, y, z + 1);
        checkCommand(w, x, y, z - 1);
    }

    private static void checkNote(World w, int x, int y, int z) {
        if (w.getBlock(x, y, z) != Block.NOTE_BLOCK) return;
        long key = World.packPos(x, y, z);
        boolean powered = w.isPoweredHere(x, y, z);
        boolean was = NOTE_POWERED.contains(key);
        if (powered && !was) {
            NOTE_POWERED.add(key);
            playNote(w, x, y, z);
        } else if (!powered && was) {
            NOTE_POWERED.remove(key);
        }
    }

    private static void checkCommand(World w, int x, int y, int z) {
        if (w.getBlock(x, y, z) != Block.COMMAND_BLOCK) return;
        com.mineclone.world.CommandBlocks.onPowerChange(w, x, y, z,
                w.isPoweredHere(x, y, z));
    }

    // ------------------------------------------------------------------
    // QA hooks (headless: com.mineclone.qa.R3D reads the state machines)
    // ------------------------------------------------------------------

    public static int notePitchForTest(long pos) {
        Byte p = NOTE_PITCH.get(pos);
        return p == null ? 0 : p;
    }

    public static Integer jukeboxDiscForTest(long pos) {
        return JUKEBOX_DISC.get(pos);
    }

    public static Set<Long> jukeboxPositionsForTest() {
        return JUKEBOX_DISC.keySet();
    }
}
