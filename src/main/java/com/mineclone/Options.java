package com.mineclone;

import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Runtime game options (user-adjustable from the Options menu) persisted to
 * {@code options.txt} next to the save directory. Written as simple
 * {@code key:value} lines so the file stays human-readable and forward
 * compatible: unknown keys are ignored, missing keys fall back to defaults.
 *
 * Values are clamped whenever they are set, so a hand-edited options.txt
 * cannot put the engine into a broken state.
 */
public final class Options {
    private static final Options INSTANCE = new Options();

    public static Options get() {
        return INSTANCE;
    }

    // ---- The adjustable values ----------------------------------------------
    private int renderDistance = Config.RENDER_DIST; // chunks
    private float fovDeg       = Config.FOV_DEG;
    private float mouseSens    = Config.MOUSE_SENS;
    private boolean invertY    = false;
    private boolean vsync      = true;
    private boolean showFps    = false;              // small FPS counter without full F3
    private int guiScale       = 0;                  // 0 = auto, else 1..4 (classic GUI scale)
    private boolean fullscreen = false;

    /** Vanilla "Allow Cheats" toggle (OFF by default, like a fresh world). */
    private boolean allowCheats = false;

    // ---- Sound volumes (0..1) - spec section 4 --------------------------------
    private float masterVol  = 1f;
    private float musicVol   = 1f;
    private float weatherVol = 1f;
    private float blocksVol  = 1f;
    private float playersVol = 1f;
    private float ambientVol = 1f;
    private boolean muted    = false;

    // ---- Graphics quality (Fast disables ambient occlusion + smooth light) ----
    private boolean fancyGraphics = true;

    /** Classic "View Bobbing": the camera sways with the walk cycle. */
    private boolean viewBobbing = true;

    // ---- Key bindings (configurable, spec section 11) -------------------------
    private final Map<String, Integer> keys = new LinkedHashMap<>();

    public static final int RD_MIN = 2, RD_MAX = 128;
    public static final float FOV_MIN = 55f, FOV_MAX = 110f;
    public static final float SENS_MIN = 0.02f, SENS_MAX = 0.60f;

    /** Slider fraction (0..1) for a render-distance value. Piecewise so the
     *  everyday 2..32 range gets the first 60% of the track and the
     *  memory-hungry 32..128 range the last 40%. */
    public static float rdSliderT(int rd) {
        if (rd <= 32) return (rd - RD_MIN) / 30f * 0.6f;
        return 0.6f + (rd - 32) / 96f * 0.4f;
    }

    /** Inverse of {@link #rdSliderT} for slider dragging. */
    public static int rdFromSliderT(float t) {
        t = Math.max(0f, Math.min(1f, t));
        if (t <= 0.6f) return Math.round(RD_MIN + (t / 0.6f) * (32 - RD_MIN));
        return Math.round(32 + ((t - 0.6f) / 0.4f) * (RD_MAX - 32));
    }

    /**
     * Memory-honest render-distance cap: a streamed chunk costs roughly
     * 100 KB of heap (blocks + light + mesh) and the loaded area is a
     * circle, so 75% of the max heap buys pi*r^2 chunks. The full 128-chunk
     * slider needs about 8 GB - launch with java -Xmx8G for the whole range.
     */
    public static int heapCapRd() {
        double budget = Runtime.getRuntime().maxMemory() * 0.75;
        double bytesPerChunk = 100.0 * 1024;
        int cap = (int) Math.sqrt(budget / bytesPerChunk / Math.PI);
        return Math.max(RD_MIN, Math.min(RD_MAX, cap));
    }

    private static final Path FILE = Path.of("options.txt");

    private Options() {
        initDefaultKeys();
    }

    // ---- Getters / setters (clamped) -----------------------------------------

    public int renderDistance() {
        return renderDistance;
    }

    public void setRenderDistance(int v) {
        renderDistance = Math.max(RD_MIN, Math.min(RD_MAX, v));
    }

    public float fovDeg() {
        return fovDeg;
    }

    public void setFovDeg(float v) {
        fovDeg = Math.max(FOV_MIN, Math.min(FOV_MAX, v));
    }

    public float mouseSens() {
        return mouseSens;
    }

    public void setMouseSens(float v) {
        mouseSens = Math.max(SENS_MIN, Math.min(SENS_MAX, v));
    }

    public boolean invertY() {
        return invertY;
    }

    public void setInvertY(boolean b) {
        invertY = b;
    }

    public boolean vsync() {
        return vsync;
    }

    public void setVsync(boolean b) {
        vsync = b;
        applyVsync();
    }

    public boolean showFps() {
        return showFps;
    }

    public void setShowFps(boolean b) {
        showFps = b;
    }

    // ---- GUI scale & fullscreen ----------------------------------------------

    /** 0 = automatic, otherwise the requested integer scale 1..4. */
    public int guiScale() {
        return guiScale;
    }

    public void setGuiScale(int v) {
        guiScale = Math.max(0, Math.min(4, v));
    }

    /** Cycles Auto -> 1 -> 2 -> 3 -> 4 -> Auto (classic options button). */
    public int nextGuiScale() {
        guiScale = (guiScale + 1) % 5;
        return guiScale;
    }

    /** Label shown on the options button, e.g. "GUI Scale: Auto". */
    public String guiScaleLabel() {
        return "GUI Scale: " + (guiScale == 0 ? "Auto" : String.valueOf(guiScale));
    }

    public boolean fullscreen() {
        return fullscreen;
    }

    public void setFullscreen(boolean b) {
        fullscreen = b;
    }

    /** Vanilla "Allow Cheats" world option (default OFF). */
    public boolean allowCheats() {
        return allowCheats;
    }

    public void setAllowCheats(boolean b) {
        allowCheats = b;
    }

    // ---- Sound volumes ---------------------------------------------------------

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }

    public float masterVolume()  { return masterVol; }
    public float musicVolume()   { return musicVol; }
    public float weatherVolume() { return weatherVol; }
    public float blocksVolume()  { return blocksVol; }
    public float playersVolume() { return playersVol; }
    public float ambientVolume() { return ambientVol; }
    public boolean muteAll()     { return muted; }

    public void setMasterVolume(float v)  { masterVol = clamp01(v); }
    public void setMusicVolume(float v)   { musicVol = clamp01(v); }
    public void setWeatherVolume(float v) { weatherVol = clamp01(v); }
    public void setBlocksVolume(float v)  { blocksVol = clamp01(v); }
    public void setPlayersVolume(float v) { playersVol = clamp01(v); }
    public void setAmbientVolume(float v) { ambientVol = clamp01(v); }
    public void setMuteAll(boolean b)     { muted = b; }

    /** Pushes all stored volumes into the live audio engine. */
    public void applyToAudio(com.mineclone.audio.SoundManager sm) {
        sm.setMasterVolume(masterVol);
        sm.setChannelVolume(com.mineclone.audio.SoundManager.Channel.MUSIC, musicVol);
        sm.setChannelVolume(com.mineclone.audio.SoundManager.Channel.WEATHER, weatherVol);
        sm.setChannelVolume(com.mineclone.audio.SoundManager.Channel.BLOCKS, blocksVol);
        sm.setChannelVolume(com.mineclone.audio.SoundManager.Channel.PLAYERS, playersVol);
        sm.setChannelVolume(com.mineclone.audio.SoundManager.Channel.AMBIENT, ambientVol);
        sm.setMuted(muted);
    }

    // ---- Graphics quality -------------------------------------------------------

    public boolean fancyGraphics() { return fancyGraphics; }

    public void setFancyGraphics(boolean b) { fancyGraphics = b; }

    public String graphicsLabel() {
        return "Graphics: " + (fancyGraphics ? "Fancy" : "Fast");
    }

    // ---- View bobbing -----------------------------------------------------------

    public boolean viewBobbing() { return viewBobbing; }

    public void setViewBobbing(boolean b) { viewBobbing = b; }

    public String viewBobbingLabel() {
        return "View Bobbing: " + (viewBobbing ? "ON" : "OFF");
    }

    public String volumeLabel(float v) {
        return v <= 0.001f ? "OFF" : Math.round(v * 100) + "%";
    }

    // ---- Key bindings ------------------------------------------------------------

    /** Action ids (stable strings persisted in options.txt). */
    public static final String K_FORWARD = "forward";
    public static final String K_BACK = "back";
    public static final String K_LEFT = "left";
    public static final String K_RIGHT = "right";
    public static final String K_JUMP = "jump";
    public static final String K_SNEAK = "sneak";
    public static final String K_SPRINT = "sprint";
    public static final String K_INVENTORY = "inventory";
    public static final String K_CHAT = "chat";
    public static final String K_COMMAND = "command";
    public static final String K_DROP = "drop";
    public static final String K_CAMERA = "camera";
    public static final String K_DEBUG = "debug";
    public static final String K_FULLSCREEN = "fullscreen";

    /** Rebuilds the classic default bindings (Reset button on the keys screen). */
    public void initDefaultKeys() {
        keys.clear();
        keys.put(K_FORWARD, GLFW.GLFW_KEY_W);
        keys.put(K_BACK, GLFW.GLFW_KEY_S);
        keys.put(K_LEFT, GLFW.GLFW_KEY_A);
        keys.put(K_RIGHT, GLFW.GLFW_KEY_D);
        keys.put(K_JUMP, GLFW.GLFW_KEY_SPACE);
        keys.put(K_SNEAK, GLFW.GLFW_KEY_LEFT_SHIFT);
        keys.put(K_SPRINT, GLFW.GLFW_KEY_LEFT_CONTROL);
        keys.put(K_INVENTORY, GLFW.GLFW_KEY_E);
        keys.put(K_CHAT, GLFW.GLFW_KEY_T);
        keys.put(K_COMMAND, GLFW.GLFW_KEY_SLASH);
        keys.put(K_DROP, GLFW.GLFW_KEY_Q);
        keys.put(K_CAMERA, GLFW.GLFW_KEY_F5);
        keys.put(K_DEBUG, GLFW.GLFW_KEY_F3);
        keys.put(K_FULLSCREEN, GLFW.GLFW_KEY_F11);
    }

    public int key(String action) {
        Integer k = keys.get(action);
        return k == null ? GLFW.GLFW_KEY_UNKNOWN : k;
    }

    public void setKey(String action, int keyCode) {
        keys.put(action, keyCode);
    }

    public Map<String, Integer> keyMap() {
        return keys;
    }

    /** Human-readable key name for buttons ("SPACE", "LSHIFT", "F5"...). */
    public static String keyName(int k) {
        if (k == GLFW.GLFW_KEY_UNKNOWN) return "???";
        return switch (k) {
            case GLFW.GLFW_KEY_SPACE -> "SPACE";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LSHIFT";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RSHIFT";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCTRL";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCTRL";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LALT";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "RALT";
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> "ENTER";
            case GLFW.GLFW_KEY_ESCAPE -> "ESC";
            case GLFW.GLFW_KEY_TAB -> "TAB";
            case GLFW.GLFW_KEY_BACKSPACE -> "BKSP";
            case GLFW.GLFW_KEY_KP_0 -> "KP0";
            case GLFW.GLFW_KEY_KP_1 -> "KP1";
            case GLFW.GLFW_KEY_KP_2 -> "KP2";
            case GLFW.GLFW_KEY_KP_3 -> "KP3";
            case GLFW.GLFW_KEY_KP_4 -> "KP4";
            case GLFW.GLFW_KEY_KP_5 -> "KP5";
            case GLFW.GLFW_KEY_KP_6 -> "KP6";
            case GLFW.GLFW_KEY_KP_7 -> "KP7";
            case GLFW.GLFW_KEY_KP_8 -> "KP8";
            case GLFW.GLFW_KEY_KP_9 -> "KP9";
            case GLFW.GLFW_KEY_UP -> "UP";
            case GLFW.GLFW_KEY_DOWN -> "DOWN";
            case GLFW.GLFW_KEY_LEFT -> "LEFT";
            case GLFW.GLFW_KEY_RIGHT -> "RIGHT";
            default -> {
                String n = GLFW.glfwGetKeyName(k, 0);
                if (n != null && !n.isBlank()) yield n.toUpperCase(Locale.ROOT);
                if (k >= GLFW.GLFW_KEY_F1 && k <= GLFW.GLFW_KEY_F12)
                    yield "F" + (k - GLFW.GLFW_KEY_F1 + 1);
                yield "KEY" + k;
            }
        };
    }

    /**
     * Effective integer GUI scale for a framebuffer size, mirroring the
     * classic rule: the requested scale (or, on Auto, the largest scale)
     * that keeps the scaled viewport at least 320 x 240 GUI pixels.
     */
    public static int appliedScale(int fbw, int fbh, int requested) {
        int max = 1;
        for (int s = 4; s >= 1; s--) {
            if (fbw / s >= 320 && fbh / s >= 240) { max = s; break; }
        }
        if (requested > 0) return Math.min(requested, max);
        return max;
    }

    public int appliedScale(int fbw, int fbh) {
        return appliedScale(fbw, fbh, guiScale);
    }

    /** Called once after the GLFW window exists (and on every toggle). */
    public void applyVsync() {
        try {
            org.lwjgl.glfw.GLFW.glfwSwapInterval(vsync ? 1 : 0);
        } catch (Throwable ignored) {
            // window not created yet (headless tests)
        }
    }

    // ---- Persistence ----------------------------------------------------------

    public synchronized void load() {
        if (!Files.exists(FILE)) return;
        try {
            for (String line : Files.readAllLines(FILE)) {
                int i = line.indexOf(':');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(i + 1).trim();
                try {
                    switch (k) {
                        case "renderdistance" -> setRenderDistance(Integer.parseInt(v));
                        case "fov" -> setFovDeg(Float.parseFloat(v));
                        case "sensitivity" -> setMouseSens(Float.parseFloat(v));
                        case "inverty" -> invertY = Boolean.parseBoolean(v);
                        case "vsync" -> setVsync(Boolean.parseBoolean(v));
                        case "showfps" -> showFps = Boolean.parseBoolean(v);
                        case "guiscale" -> setGuiScale(Integer.parseInt(v));
                        case "fullscreen" -> fullscreen = Boolean.parseBoolean(v);
                        case "fancygraphics" -> fancyGraphics = Boolean.parseBoolean(v);
                        case "viewbobbing" -> viewBobbing = Boolean.parseBoolean(v);
                        case "allowcheats" -> allowCheats = Boolean.parseBoolean(v);
                        case "mastervolume" -> setMasterVolume(Float.parseFloat(v));
                        case "musicvolume" -> setMusicVolume(Float.parseFloat(v));
                        case "weathervolume" -> setWeatherVolume(Float.parseFloat(v));
                        case "blocksvolume" -> setBlocksVolume(Float.parseFloat(v));
                        case "playersvolume" -> setPlayersVolume(Float.parseFloat(v));
                        case "ambientvolume" -> setAmbientVolume(Float.parseFloat(v));
                        case "mute" -> setMuteAll(Boolean.parseBoolean(v));
                        default -> {
                            if (k.startsWith("key.")) {
                                try {
                                    setKey(k.substring(4), Integer.parseInt(v));
                                } catch (NumberFormatException ignored) { }
                            }
                            // unknown key from a newer version: ignore
                        }
                    }
                } catch (NumberFormatException ignored) {
                    // malformed value: keep the default
                }
            }
        } catch (IOException e) {
            System.err.println("Could not read options.txt: " + e);
        }
    }

    public synchronized void save() {
        Map<String, String> kv = new LinkedHashMap<>();
        kv.put("renderDistance", String.valueOf(renderDistance));
        kv.put("fov", String.valueOf(fovDeg));
        kv.put("sensitivity", String.valueOf(mouseSens));
        kv.put("invertY", String.valueOf(invertY));
        kv.put("vsync", String.valueOf(vsync));
        kv.put("showFps", String.valueOf(showFps));
        kv.put("guiScale", String.valueOf(guiScale));
        kv.put("fullscreen", String.valueOf(fullscreen));
        kv.put("fancyGraphics", String.valueOf(fancyGraphics));
        kv.put("viewBobbing", String.valueOf(viewBobbing));
        kv.put("allowCheats", String.valueOf(allowCheats));
        kv.put("masterVolume", String.valueOf(masterVol));
        kv.put("musicVolume", String.valueOf(musicVol));
        kv.put("weatherVolume", String.valueOf(weatherVol));
        kv.put("blocksVolume", String.valueOf(blocksVol));
        kv.put("playersVolume", String.valueOf(playersVol));
        kv.put("ambientVolume", String.valueOf(ambientVol));
        kv.put("mute", String.valueOf(muted));
        for (Map.Entry<String, Integer> e : keys.entrySet()) {
            kv.put("key." + e.getKey(), String.valueOf(e.getValue()));
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# AtlasCraft options (auto-written; edit values freely)\n");
        for (Map.Entry<String, String> e : kv.entrySet()) {
            sb.append(e.getKey()).append(':').append(e.getValue()).append('\n');
        }
        try {
            Files.writeString(FILE, sb.toString());
        } catch (IOException e) {
            System.err.println("Could not write options.txt: " + e);
        }
    }

    /** Round-trip helper used by the self-test. */
    static String serialized() {
        Options o = get();
        return o.renderDistance + "|" + o.fovDeg + "|" + o.mouseSens + "|"
                + o.invertY + "|" + o.vsync;
    }
}
