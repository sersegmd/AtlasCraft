package com.mineclone.world;

import com.mineclone.input.Input;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * R3-D command block state + logic.
 *
 * - The stored command per block lives in a session-transient map keyed by
 *   {@link World#packPos} (nothing is persisted into the save - EXT5-free).
 * - Right-click opens the editor: {@link #editingPos} != 0 and
 *   {@link #editBuffer} holds the typed text. A FRESH edit (block with no
 *   stored command) starts with an EMPTY buffer; re-opening an
 *   ALREADY-PROGRAMMED block loads its stored command with the text marked
 *   "pre-loaded" ({@link #editPreloaded}): the buffer behaves like selected
 *   text, so the first character typed REPLACES it instead of appending to
 *   the old line - typing into a freshly opened editor always starts a new
 *   command, while ENTER-without-typing keeps the stored one. The editor
 *   PANEL is drawn by render/HudOverlay (additive UI must not touch
 *   Game.java) and the keyboard is fed by a Game patch calling
 *   {@link #handleEditorInput(Input)}.
 * - On a redstone power RISE (WorldSystems.onNeighborChanged ->
 *   MusicBlocks.checkCommand -> {@link #onPowerChange}) the stored command is
 *   executed through {@link #executor}, which the Game patch wires to its own
 *   chat command switch (executeCommand) so "/give", "/tp", "/time" ... run
 *   exactly like typing them. QA injects a fake executor instead.
 */
public final class CommandBlocks {
    private CommandBlocks() {}

    /** Command executor hook wired by Game (runs one "/..." line). */
    public static Consumer<String> executor;

    /** Currently edited position (World.packPos value) or 0 when closed. */
    public static long editingPos;

    /** Editor text buffer while editingPos != 0. */
    public static String editBuffer = "";

    /** True while {@link #editBuffer} holds a just-loaded stored command:
     *  the buffer is treated as selected text - the first typed character
     *  (or BACKSPACE) replaces it entirely, exactly like a pre-filled input
     *  field whose content comes up selected. Cleared by any real edit. */
    public static boolean editPreloaded = false;

    /** World of the edited block (for the HudOverlay title line). */
    public static World editingWorld;
    public static int editX, editY, editZ;

    private static final Map<Long, String> COMMANDS = new HashMap<>();
    private static final Set<Long> POWERED = new HashSet<>();

    // ------------------------------------------------------------------
    // editor
    // ------------------------------------------------------------------

    /** Right-click on a command block: opens (or refocuses) the editor.
     *
     *  Semantics: a fresh edit (no stored command) starts with an EMPTY
     *  buffer; re-opening an already-programmed block loads its stored
     *  command pre-loaded (selected) so the player sees the current line
     *  but typing starts a NEW command instead of appending to the old one. */
    public static void openEditor(World w, int x, int y, int z) {
        editingPos = World.packPos(x, y, z);
        editingWorld = w;
        editX = x; editY = y; editZ = z;
        String stored = COMMANDS.get(editingPos);
        if (stored == null) {
            editBuffer = "";              // fresh edit: nothing to pre-load
            editPreloaded = false;
        } else {
            editBuffer = stored;          // re-opening a programmed block
            editPreloaded = true;         // ...with its line "selected"
        }
    }

    public static boolean isEditing() {
        return editingPos != 0;
    }

    /**
     * Editor keyboard: printable chars append, BACKSPACE deletes, ENTER (or
     * KP_ENTER) saves and closes, ESC closes without saving.
     *
     * @return true while the editor is open (the caller must swallow input).
     */
    public static boolean handleEditorInput(Input in) {
        if (!isEditing()) return false;
        String chars = in.drainChars();
        for (int i = 0; i < chars.length(); i++) {
            char c = chars.charAt(i);
            if (c == '\n' || c == '\r') {
                saveEditor();
                return isEditing();
            }
            if (c >= 32 && c < 127 && editBuffer.length() < 120) {
                if (editPreloaded) {          // typing replaces the selected line
                    editBuffer = "";
                    editPreloaded = false;
                }
                editBuffer += c;
            }
        }
        if (in.consumePressed(GLFW.GLFW_KEY_BACKSPACE) && editBuffer.length() > 0) {
            if (editPreloaded) {              // BACKSPACE clears the selection
                editBuffer = "";
                editPreloaded = false;
            } else {
                editBuffer = editBuffer.substring(0, editBuffer.length() - 1);
            }
        }
        if (in.consumePressed(GLFW.GLFW_KEY_ENTER)
                || in.consumePressed(GLFW.GLFW_KEY_KP_ENTER)) {
            saveEditor();
            return isEditing();
        }
        if (in.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            closeEditor();
        }
        return isEditing();
    }

    /** Saves the buffer and closes the editor. */
    public static void saveEditor() {
        if (!isEditing()) return;
        String trimmed = editBuffer.trim();
        if (trimmed.isEmpty()) {
            COMMANDS.remove(editingPos);
        } else {
            COMMANDS.put(editingPos, trimmed);
        }
        closeEditor();
    }

    /** Closes the editor without saving (ESC). */
    public static void closeEditor() {
        editingPos = 0;
        editBuffer = "";
        editPreloaded = false;
        editingWorld = null;
    }

    // ------------------------------------------------------------------
    // stored commands + execution
    // ------------------------------------------------------------------

    /** The stored command at a position, or "" when none. */
    public static String commandAt(World w, int x, int y, int z) {
        String c = COMMANDS.get(World.packPos(x, y, z));
        return c == null ? "" : c;
    }

    public static void setCommand(World w, int x, int y, int z, String cmd) {
        long key = World.packPos(x, y, z);
        if (cmd == null || cmd.isEmpty()) COMMANDS.remove(key);
        else COMMANDS.put(key, cmd);
        if (editingPos == key) {              // keep the open editor coherent
            editBuffer = cmd == null ? "" : cmd;
            editPreloaded = false;
        }
    }

    /** A command block was broken: forget its command. */
    public static void onBreak(World w, int x, int y, int z) {
        COMMANDS.remove(World.packPos(x, y, z));
        POWERED.remove(World.packPos(x, y, z));
    }

    // ------------------------------------------------------------------
    // redstone
    // ------------------------------------------------------------------

    /** Called by MusicBlocks.checkCommand when a command block re-evaluates. */
    public static void onPowerChange(World w, int x, int y, int z, boolean powered) {
        long key = World.packPos(x, y, z);
        boolean was = POWERED.contains(key);
        if (powered && !was) {
            POWERED.add(key);
            run(w, x, y, z);
        } else if (!powered && was) {
            POWERED.remove(key);
        }
    }

    /** Runs the stored command (if any and not already editing this block). */
    private static void run(World w, int x, int y, int z) {
        if (editingPos == World.packPos(x, y, z)) return;   // not while editing
        String cmd = COMMANDS.get(World.packPos(x, y, z));
        if (cmd == null || cmd.isEmpty()) return;
        Consumer<String> ex = executor;
        if (ex != null) {
            String line = cmd.startsWith("/") ? cmd : "/" + cmd;
            ex.accept(line);
        }
    }

    /** Forgets ALL session state (new world). */
    public static void resetAll() {
        COMMANDS.clear();
        POWERED.clear();
        closeEditor();
    }

    // ------------------------------------------------------------------
    // QA hooks (headless)
    // ------------------------------------------------------------------

    static String storedForTest(long pos) {
        String c = COMMANDS.get(pos);
        return c == null ? null : c;
    }

    static void clearPowerForTest() {
        POWERED.clear();
    }
}
