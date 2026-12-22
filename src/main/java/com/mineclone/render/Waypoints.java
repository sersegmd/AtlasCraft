package com.mineclone.render;

import com.mineclone.world.SaveManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * R3-D waypoints: named markers saved per world.
 *
 * - Store: {@code <world dir>/waypoints.txt}, one waypoint per line
 *   {@code name;x;y;z;colorIdx} where the world dir comes from
 *   {@link SaveManager#worldDir()} (public read-only API). The file is only
 *   written when the world dir exists (never creates stray folders).
 * - Color: index into an 8-entry vanilla-dye-style palette drawn by the HUD.
 * - B key (Game patch -> HudOverlay.addWaypointHere) drops a waypoint at the
 *   player with an auto name "Waypoint N"; the pause-menu list panel
 *   (HudOverlay when waypointListOpen) lists/removes them.
 */
public final class Waypoints {
    private Waypoints() {}

    /** One waypoint marker. */
    public static final class Wpt {
        public String name;
        public int x, y, z;
        public int color;               // palette index 0..7

        Wpt(String name, int x, int y, int z, int color) {
            this.name = name; this.x = x; this.y = y; this.z = z; this.color = color;
        }

        @Override public String toString() {
            return name + " (" + x + ", " + y + ", " + z + ")";
        }
    }

    /** Vanilla dye-ish palette for waypoint dots. */
    public static final float[][] PALETTE = {
            {0.90f, 0.95f, 0.95f},   // white
            {0.85f, 0.42f, 0.28f},   // orange-red
            {0.86f, 0.28f, 0.76f},   // magenta
            {0.35f, 0.52f, 0.95f},   // blue
            {0.92f, 0.85f, 0.28f},   // yellow
            {0.34f, 0.85f, 0.36f},   // lime
            {0.95f, 0.44f, 0.72f},   // pink
            {0.36f, 0.32f, 0.40f},   // dark gray
    };

    private static final List<Wpt> LIST = new ArrayList<>();
    private static Path loadedDir;
    private static int nextAuto = 1;
    private static int nextColor;

    /** Loads (once per world dir) the waypoints of the active save. */
    public static void ensureLoaded() {
        Path dir;
        try {
            dir = SaveManager.worldDir();
        } catch (Throwable t) {
            return;
        }
        if (dir == null) return;
        if (dir.equals(loadedDir)) return;
        loadedDir = dir;
        LIST.clear();
        Path file = dir.resolve("waypoints.txt");
        try {
            if (!Files.isRegularFile(file)) return;
            for (String line : Files.readAllLines(file)) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split(";", 5);
                if (p.length < 5) continue;
                try {
                    LIST.add(new Wpt(p[0], Integer.parseInt(p[1]),
                            Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                            Math.max(0, Math.min(PALETTE.length - 1,
                                    Integer.parseInt(p[4])))));
                    nextAuto = Math.max(nextAuto, parseAutoNumber(p[0]) + 1);
                } catch (NumberFormatException ignored) { }
            }
        } catch (Throwable t) {
            System.err.println("Could not read waypoints: " + t);
        }
    }

    /** Extracts the trailing number of "Waypoint 12" (or -1). */
    private static int parseAutoNumber(String name) {
        try {
            int i = name.lastIndexOf(' ');
            return i < 0 ? -1 : Integer.parseInt(name.substring(i + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Persists the list to the active world dir (no-op when it exists not). */
    public static void save() {
        Path dir = loadedDir;
        if (dir == null || !Files.isDirectory(dir)) return;
        StringBuilder sb = new StringBuilder("# AtlasCraft waypoints (name;x;y;z;color)\n");
        for (Wpt w : LIST) {
            sb.append(w.name).append(';').append(w.x).append(';').append(w.y)
              .append(';').append(w.z).append(';').append(w.color).append('\n');
        }
        try {
            Files.writeString(dir.resolve("waypoints.txt"), sb.toString());
        } catch (Throwable t) {
            System.err.println("Could not write waypoints: " + t);
        }
    }

    /** Adds an auto-named waypoint at a position; returns it. */
    public static Wpt add(int x, int y, int z) {
        ensureLoaded();
        Wpt w = new Wpt("Waypoint " + nextAuto++, x, y, z, nextColor++ % PALETTE.length);
        LIST.add(w);
        save();
        return w;
    }

    /** Adds a named waypoint with an explicit palette color. */
    public static Wpt addNamed(String name, int x, int y, int z, int color) {
        ensureLoaded();
        Wpt w = new Wpt(name, x, y, z, Math.max(0, Math.min(PALETTE.length - 1, color)));
        LIST.add(w);
        save();
        return w;
    }

    /** Removes the waypoint at index i. */
    public static void remove(int i) {
        ensureLoaded();
        if (i < 0 || i >= LIST.size()) return;
        LIST.remove(i);
        save();
    }

    /** Live list (never mutated by callers). */
    public static List<Wpt> list() {
        ensureLoaded();
        return LIST;
    }

    public static int count() {
        ensureLoaded();
        return LIST.size();
    }

    /** QA: wipes state and forces a reload from disk on next access. */
    public static void resetForTest() {
        LIST.clear();
        loadedDir = null;
        nextAuto = 1;
        nextColor = 0;
    }
}
