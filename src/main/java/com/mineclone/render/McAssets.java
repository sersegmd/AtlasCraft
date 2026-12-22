package com.mineclone.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Catalog of the vanilla UI sprites used by the menu/HUD restyle, plus the
 * small helpers that need their own GL textures (smooth-stretched menu
 * background tiles and the per-world 48x48 seed-terrain thumbnails shown in
 * the Select World list).
 *
 * Sprite naming notes (for the container-screens pass):
 *  - classic HUD + widget sprites live in /assets/gui/*.png
 *  - container panels live in /assets/mc26/gui/container/*.png
 */
public final class McAssets {
    private McAssets() {
    }

    // ---- Widget sprites (/assets/gui) ----------------------------------------
    public static SpriteTexture button()            { return SpriteTexture.get("/assets/gui/button.png"); }
    public static SpriteTexture buttonHighlighted() { return SpriteTexture.get("/assets/gui/button_highlighted.png"); }
    public static SpriteTexture buttonDisabled()    { return SpriteTexture.get("/assets/gui/button_disabled.png"); }
    public static SpriteTexture textField()         { return SpriteTexture.get("/assets/gui/text_field.png"); }
    public static SpriteTexture textFieldHighlighted() { return SpriteTexture.get("/assets/gui/text_field_highlighted.png"); }
    public static SpriteTexture slider()            { return SpriteTexture.get("/assets/gui/slider.png"); }
    public static SpriteTexture sliderHandle()      { return SpriteTexture.get("/assets/gui/slider_handle.png"); }
    public static SpriteTexture sliderHandleHighlighted() { return SpriteTexture.get("/assets/gui/slider_handle_highlighted.png"); }
    public static SpriteTexture checkbox()          { return SpriteTexture.get("/assets/gui/checkbox.png"); }
    public static SpriteTexture checkboxSelected()  { return SpriteTexture.get("/assets/gui/checkbox_selected.png"); }
    public static SpriteTexture scroller()          { return SpriteTexture.get("/assets/gui/scroller.png"); }
    public static SpriteTexture tooltipBackground() { return SpriteTexture.get("/assets/gui/tooltip_background.png"); }
    public static SpriteTexture tooltipFrame()      { return SpriteTexture.get("/assets/mc26/gui/sprites/tooltip/frame.png"); }

    // ---- Menu / panel sprites (/assets/mc26/gui) -----------------------------
    public static SpriteTexture inworldMenuBackground() { return SpriteTexture.get("/assets/mc26/gui/inworld_menu_background.png"); }
    public static SpriteTexture menuListBackground()   { return SpriteTexture.get("/assets/mc26/gui/menu_list_background.png"); }
    public static SpriteTexture headerSeparator()      { return SpriteTexture.get("/assets/mc26/gui/header_separator.png"); }
    public static SpriteTexture footerSeparator()      { return SpriteTexture.get("/assets/mc26/gui/footer_separator.png"); }
    public static SpriteTexture titleLogo()            { return SpriteTexture.get("/assets/gui/title_logo.png"); }

    // ---- Smooth-stretched background tiles -----------------------------------
    // Vanilla draws these menu overlays as a screen-sized stretch of a small
    // semi-transparent tile (uniform black @ 25% alpha); LINEAR filtering
    // keeps them perfectly flat at any window size.

    /** Dark 25% overlay stretched over the live panorama (title screen). */
    public static int blurredMenuBackground() {
        return loadLinear("/assets/mc26/gui/inworld_menu_background.png");
    }

    /**
     * Dark overlay for menu sub screens (Select World, Create, Options...).
     */
    public static int menuBackground() {
        return loadLinear("/assets/mc26/gui/menu_background.png");
    }

    /** Overlay tile darkening the live panorama behind the title screen. */
    public static int inworldMenuOverlay() {
        return loadLinear("/assets/mc26/gui/inworld_menu_background.png");
    }

    private static final Map<String, Integer> LINEAR_CACHE = new HashMap<>();

    /** Loads a classpath PNG into a GL_LINEAR-filtered texture (cached). */
    public static int loadLinear(String resPath) {
        return loadLinear(resPath, resPath);
    }

    /** {@code primary} first, {@code fallback} when missing (cached under
     *  the primary path). */
    public static int loadLinear(String primary, String fallback) {
        Integer cached = LINEAR_CACHE.get(primary);
        if (cached != null) return cached;
        int[] wh = new int[2];
        ByteBuffer px = SpriteTexture.loadPixels(primary, wh);
        if (px == null) {
            px = SpriteTexture.loadPixels(fallback, wh);
        }
        if (px == null) return -1;
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, wh[0], wh[1], 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(px);
        LINEAR_CACHE.put(primary, tex);
        return tex;
    }

    // ---- Title screen icon glyphs (small pixel icons, 2 colors) ---------------

    /** Vanilla language button glyph: a small globe. b = ocean, g = land. */
    private static final String[] GLOBE = {
            "..bbbbbb..",
            ".bbbbbbbb.",
            "bbbgbbbbbb",
            "bggggbbbbg",
            "bbbgggbbbb",
            "bbbbbgggbb",
            "bbbbggbbbb",
            ".bbbbbbbb.",
            "..bbbbbb..",
    };
    private static final Map<Character, float[]> GLOBE_COLORS = Map.of(
            'b', new float[] {0.29f, 0.53f, 0.89f},
            'g', new float[] {0.55f, 0.83f, 0.42f});

    /** Vanilla accessibility button glyph: a white stick figure. */
    private static final String[] PERSON = {
            "...ww....",
            "...ww....",
            ".wwwwww..",
            "w..ww..w.",
            "...ww....",
            "..wwww...",
            "..w..w...",
            ".ww..ww..",
            "..w..w...",
    };
    private static final Map<Character, float[]> PERSON_COLORS = Map.of(
            'w', new float[] {1f, 1f, 1f});

    /** Draws the globe icon (10x9 px) with its center at (cx, cy). */
    public static void drawGlobe(UiRenderer ui, float cx, float cy) {
        drawPixelIcon(ui, GLOBE, GLOBE_COLORS, cx, cy);
    }

    /** Draws the accessibility icon (9x9 px) with its center at (cx, cy). */
    public static void drawAccessibility(UiRenderer ui, float cx, float cy) {
        drawPixelIcon(ui, PERSON, PERSON_COLORS, cx, cy);
    }

    private static void drawPixelIcon(UiRenderer ui, String[] rows,
                                      Map<Character, float[]> colors,
                                      float cx, float cy) {
        int h = rows.length;
        int w = rows[0].length();
        float x0 = Math.round(cx - w / 2f);
        float y0 = Math.round(cy - h / 2f);
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < rows[r].length(); c++) {
                float[] col = colors.get(rows[r].charAt(c));
                if (col == null) continue;
                ui.quad(x0 + c, y0 + r, 1, 1, col[0], col[1], col[2], 1f);
            }
        }
    }

    // ---- World thumbnails (48x48, sampled from the world's seed) --------------

    public static final int THUMB_SIZE = 48;
    private static final Map<String, Integer> THUMBS = new HashMap<>();

    /**
     * Generates (once per seed/type) a 48x48 top-down terrain map for the
     * Select World list by sampling {@link com.mineclone.world.WorldGen}
     * heights and biomes on a grid around the origin - an honest preview of
     * what the seed generates (water depth, beaches, biome tint, hill
     * shading). Returns the GL texture id (<= 0 when worldgen is
     * unavailable).
     */
    public static int worldThumbnail(long seed, String worldType) {
        String key = seed + ":" + worldType;
        Integer cached = THUMBS.get(key);
        if (cached != null) return cached;
        int tex = buildThumbnail(seed, worldType);
        THUMBS.put(key, tex);
        return tex;
    }

    private static int buildThumbnail(long seed, String worldType) {
        com.mineclone.world.WorldGen gen;
        try {
            gen = new com.mineclone.world.WorldGen(seed, worldType);
        } catch (Throwable t) {
            return -1;
        }
        int size = THUMB_SIZE;
        float[] rgba = new float[size * size * 4];
        int sea = com.mineclone.Config.SEA_LEVEL;
        int stride = 8;   // sample every 8th block -> 384x384 blocks preview
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int wx = (px - size / 2) * stride;
                int wz = (py - size / 2) * stride;
                int h;
                int biome;
                try {
                    h = gen.heightAt(wx, wz);
                    biome = gen.biomeAt(wx, wz).ordinal();
                } catch (Throwable t) {
                    h = sea;
                    biome = 0;
                }
                float[] c = biomeColor(biome, h, sea);
                float shade = 0.78f + 0.44f * Math.max(-0.18f,
                        Math.min(0.30f, (h - sea) / 90f));
                int i = (py * size + px) * 4;
                rgba[i] = c[0] * shade;
                rgba[i + 1] = c[1] * shade;
                rgba[i + 2] = c[2] * shade;
                rgba[i + 3] = 1f;
            }
        }
        FloatBuffer buf = MemoryUtil.memAllocFloat(rgba.length);
        buf.put(rgba).flip();
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0,
                GL11.GL_RGBA, GL11.GL_FLOAT, buf);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(buf);
        return tex;
    }

    /** Biome palette (roughly the vanilla map colors) for the thumbnail. */
    private static float[] biomeColor(int biome, int h, int sea) {
        final float r, g, b;
        boolean water = h < sea - 1;
        if (water) {
            float depth = Math.min(1f, (sea - h) / 24f);
            // shallow #567DE0 -> deep #1B2F7A
            r = 0.34f - 0.17f * depth;
            g = 0.49f - 0.25f * depth;
            b = 0.88f - 0.14f * depth;
            return new float[] {r, g, b};
        }
        switch (biome) {
            case 2:  // BEACH
            case 7:  // DESERT
                r = 0.85f; g = 0.78f; b = 0.56f;
                break;
            case 3:  // RIVER
                r = 0.36f; g = 0.52f; b = 0.85f;
                break;
            case 6:  // DENSE_FOREST
                r = 0.23f; g = 0.60f; b = 0.24f;
                break;
            case 4:  // PLAINS
            case 5:  // FOREST
                r = 0.40f; g = 0.72f; b = 0.29f;
                break;
            case 8:  // JUNGLE
                r = 0.31f; g = 0.76f; b = 0.24f;
                break;
            case 9:  // SAVANNA
                r = 0.74f; g = 0.72f; b = 0.34f;
                break;
            case 10: // TAIGA
                r = 0.36f; g = 0.62f; b = 0.46f;
                break;
            case 11: // SNOWY_PLAINS
            case 12: // MOUNTAINS
                if (h > sea + 48) { r = 0.58f; g = 0.58f; b = 0.60f; }
                else { r = 0.84f; g = 0.88f; b = 0.90f; }
                break;
            case 13: // SWAMP
                r = 0.38f; g = 0.46f; b = 0.24f;
                break;
            default: // OCEAN / DEEP_OCEAN shore fallback
                r = 0.45f; g = 0.66f; b = 0.36f;
                break;
        }
        return new float[] {r, g, b};
    }

    /** Frees the generated textures (world thumbnails + linear tiles). */
    public static void disposeAll() {
        for (int tex : THUMBS.values()) {
            if (tex > 0) GL11.glDeleteTextures(tex);
        }
        THUMBS.clear();
        for (int tex : LINEAR_CACHE.values()) {
            if (tex > 0) GL11.glDeleteTextures(tex);
        }
        LINEAR_CACHE.clear();
    }
}
