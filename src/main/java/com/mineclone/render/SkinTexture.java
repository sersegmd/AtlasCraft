package com.mineclone.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Files;

/**
 * Procedurally painted classic Steve skin (64x64, vanilla layout, no
 * external assets). Provides the base layer plus the second layer
 * (hat/jacket/sleeves/pants overlay regions), uploaded with NEAREST
 * filtering so every texel stays pixel-sharp.
 *
 * Regions follow the modern 64x64 skin format:
 *   head (0,0) 32x16, hat (32,0) 32x16, body (16,16) 24x16,
 *   r.leg (0,16) 16x16, r.arm (40,16) 16x16, jacket (16,32) 24x16,
 *   r.sleeve (40,32), r.pants (0,32), l.leg (16,48), l.arm (32,48),
 *   l.sleeve (48,48), l.pants (0,48).
 */
public final class SkinTexture {
    public static final int SIZE = 64;

    // ---- R3-D skin variants (skin picker) -------------------------------------

    /** Picker labels, index = variant id. 0 = the classic Custom skin. */
    public static final String[] VARIANT_NAMES = {
            "Custom", "Steve (vanilla)", "Alex (vanilla)", "Zombie",
            "Zombie Villager", "Piglin"};

    /** Bundled 64x64 vanilla-layout sheets (null = Custom: player.png / procedural). */
    private static final String[] VARIANT_RESOURCES = {
            null,
            "/skins/vanilla_steve.png",
            "/skins/vanilla_alex.png",
            "/skins/skin_zombie.png",
            "/skins/skin_zombie_villager.png",
            "/skins/skin_piglin.png",
    };

    private static final java.nio.file.Path SELECTION_FILE =
            java.nio.file.Path.of("skins", "selection.txt");

    private static int selected = loadSelected();
    private static SkinTexture active;

    /** The chosen variant id (persisted to skins/selection.txt). */
    public static int selectedVariant() { return selected; }

    public static int variantCount() { return VARIANT_NAMES.length; }

    public static String variantName(int i) {
        return i >= 0 && i < VARIANT_NAMES.length ? VARIANT_NAMES[i] : "?";
    }

    /** Reads the persisted variant id (0 when the file is missing/bad). */
    private static int loadSelected() {
        try {
            if (!Files.isRegularFile(SELECTION_FILE)) return 0;
            int v = Integer.parseInt(Files.readString(SELECTION_FILE).trim());
            return v >= 0 && v < VARIANT_NAMES.length ? v : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Selects a variant (picker click), persists the choice and rebuilds the
     * live skin texture so the character model changes instantly.
     */
    public static void setSelectedVariant(int i) {
        if (i < 0 || i >= VARIANT_NAMES.length || i == selected) return;
        selected = i;
        try {
            Files.createDirectories(SELECTION_FILE.getParent());
            Files.writeString(SELECTION_FILE, String.valueOf(selected));
        } catch (Throwable ignored) { }
        SkinTexture a = active;
        if (a != null) a.rebuild();
    }

    // ---- Steve palette --------------------------------------------------------
    private static final int[] HAIR      = {56, 40, 22};
    private static final int[] HAIR_D    = {44, 31, 17};
    private static final int[] SKIN      = {244, 218, 184};
    private static final int[] SKIN_D    = {218, 186, 150};
    private static final int[] SKIN_N    = {200, 162, 128};   // nose
    private static final int[] MOUTH     = {110, 66, 46};
    private static final int[] SCLERA    = {248, 248, 248};
    private static final int[] IRIS      = {74, 62, 152};     // blue-violet
    private static final int[] SHIRT     = {26, 150, 148};    // cyan tee
    private static final int[] SHIRT_D   = {18, 118, 118};
    private static final int[] PANTS     = {68, 64, 130};     // indigo trousers
    private static final int[] PANTS_D   = {52, 48, 102};
    private static final int[] SHOE      = {92, 92, 92};      // gray shoes
    private static final int[] SHOE_D    = {66, 66, 66};

    private final int textureId;

    public SkinTexture() {
        ByteBuffer px = pixelsForVariant(selected);
        System.out.println("Skin: " + variantName(selected));
        active = this;

        textureId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(px);
    }

    /**
     * Pixels for one variant id: Custom = skins/player.png (file override,
     * then the bundled sheet) with the procedural paint fallback; the other
     * variants decode bundled 64x64 vanilla-layout sheets directly (no remap
     * needed - the renderer already samples the vanilla UV regions).
     */
    private static ByteBuffer pixelsForVariant(int variant) {
        String res = variant >= 0 && variant < VARIANT_RESOURCES.length
                ? VARIANT_RESOURCES[variant] : null;
        if (res != null) {
            try (java.io.InputStream in = SkinTexture.class.getResourceAsStream(res)) {
                if (in != null) {
                    ByteBuffer img = decodeSkin(in.readAllBytes());
                    if (img != null) return img;
                }
            } catch (Exception e) {
                System.err.println("Could not read " + res + ": " + e);
            }
        }
        ByteBuffer custom = loadCustomSkin();
        return custom != null ? custom : paintDefaultSkin();
    }

    /**
     * Re-uploads the CURRENTLY SELECTED variant into the existing texture id.
     * CharacterRenderer cached the texture id (not the pixels), so the model
     * re-skins instantly with no re-creation of the renderer.
     */
    private void rebuild() {
        ByteBuffer px = pixelsForVariant(selected);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        } catch (Throwable t) {
            System.err.println("Skin rebuild failed: " + t);
        }
        MemoryUtil.memFree(px);
    }

    /**
     * Paints the built-in Steve skin into a fresh RGBA buffer (also used by
     * the {@code --export-skin} template writer).
     */
    public static ByteBuffer paintDefaultSkin() {
        ByteBuffer px = MemoryUtil.memAlloc(SIZE * SIZE * 4);
        for (int i = 0; i < SIZE * SIZE; i++) {
            px.putInt(i * 4, 0);            // fully transparent base
        }
        paintHead(px);
        paintHatOverlay(px);
        paintBody(px);
        paintArm(px, 40, 16);               // right arm base
        paintArm(px, 32, 48);               // left arm base
        paintLeg(px, 0, 16);                // right leg base
        paintLeg(px, 16, 48);               // left leg base
        // Jacket/sleeve/pants overlay regions stay transparent: the second
        // layer is supported by the renderer and drawn with cutout alpha.
        return px;
    }

    /**
     * Loads {@code skins/player.png} when present (64x64 vanilla layout,
     * base + overlay regions), so custom player skins work without code
     * changes. Returns {@code null} when there is no valid file.
     */
    private static ByteBuffer loadCustomSkin() {
        // 1) developer override on the filesystem (skins/player.png next to
        //    the jar), 2) the classic Steve skin shipped inside the jar.
        java.nio.file.Path file = java.nio.file.Path.of("skins", "player.png");
        if (java.nio.file.Files.isRegularFile(file)) {
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(file);
                ByteBuffer img = decodeSkin(bytes);
                if (img != null) return img;
            } catch (Exception e) {
                System.err.println("Could not read skins/player.png: " + e);
            }
        }
        try (java.io.InputStream in = SkinTexture.class.getResourceAsStream("/skins/player.png")) {
            if (in == null) return null;
            return decodeSkin(in.readAllBytes());
        } catch (Exception e) {
            System.err.println("Could not read bundled skins/player.png: " + e);
            return null;
        }
    }

    /** Decodes 64x64 RGBA skin bytes (top-down rows, vanilla layout). */
    private static ByteBuffer decodeSkin(byte[] bytes) {
        ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
        buf.put(bytes).flip();
        org.lwjgl.stb.STBImage.stbi_set_flip_vertically_on_load(false);
        int[] w = new int[1], h = new int[1], ch = new int[1];
        ByteBuffer img = org.lwjgl.stb.STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
        MemoryUtil.memFree(buf);
        if (img == null || w[0] != SIZE || h[0] != SIZE) {
            System.err.println("skins/player.png ignored: need a 64x64 PNG");
            if (img != null) MemoryUtil.memFree(img);
            return null;
        }
        return img;
    }

    public int textureId() {
        return textureId;
    }

    public void dispose() {
        GL11.glDeleteTextures(textureId);
    }

    // ---- Pixel helpers ---------------------------------------------------------

    private static void put(ByteBuffer px, int x, int y, int[] rgb) {
        put(px, x, y, rgb[0], rgb[1], rgb[2], 255);
    }

    private static void put(ByteBuffer px, int x, int y,
                            int r, int g, int b, int a) {
        int i = (y * SIZE + x) * 4;
        px.put(i,     (byte) Math.max(0, Math.min(255, r)));
        px.put(i + 1, (byte) Math.max(0, Math.min(255, g)));
        px.put(i + 2, (byte) Math.max(0, Math.min(255, b)));
        px.put(i + 3, (byte) a);
    }

    private static void clear(ByteBuffer px, int x, int y) {
        int i = (y * SIZE + x) * 4;
        px.putInt(i, 0);
    }

    private static int hash(int x, int y, int s) {
        int h = x * 374761393 + y * 668265263 + s * 974634721;
        h = (h ^ (h >>> 13)) * 1274126177;
        return h ^ (h >>> 16);
    }

    /** Paints a rect of a base color with per-pixel brightness noise. */
    private static void rect(ByteBuffer px, int x0, int y0, int w, int h,
                             int[] base, int seed) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int n = Math.floorMod(hash(x0 + x, y0 + y, seed), 21) - 10;
                put(px, x0 + x, y0 + y,
                        base[0] + n, base[1] + n, base[2] + n, 255);
            }
        }
    }

    /** Paints a rect split vertically: top part {@code topH} rows = top color. */
    private static void splitRect(ByteBuffer px, int x0, int y0, int w, int h,
                                  int topH, int[] top, int[] bottom, int seed) {
        rect(px, x0, y0, w, topH, top, seed);
        rect(px, x0, y0 + topH, w, h - topH, bottom, seed + 7);
    }

    // ---- Parts -------------------------------------------------------------------

    private static void paintHead(ByteBuffer px) {
        // top of head + underside (neck)
        rect(px, 8, 0, 8, 8, HAIR, 1);
        rect(px, 16, 0, 8, 8, SKIN_D, 2);
        // sides: hair cap over skin, sideburn at the face edge
        for (int[] region : new int[][] {{0, 8}, {16, 8}}) {
            int rx = region[0], ry = region[1];
            splitRect(px, rx, ry, 8, 8, 4, HAIR, SKIN, 3);
            put(px, rx, ry + 4, HAIR_D);
            put(px, rx, ry + 5, HAIR_D);
        }
        // back of head: hair deeper (classic Steve has a long hair back)
        splitRect(px, 24, 8, 8, 8, 5, HAIR, SKIN, 4);
        // face (8x8 at 8,8)
        int fx = 8, fy = 8;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                put(px, fx + x, fy + y, SKIN);
            }
        }
        // hair: rows 0-1 plus sideburn columns 0 and 7 down to row 5
        rect(px, fx, fy, 8, 2, HAIR, 5);
        for (int y = 2; y <= 5; y++) {
            put(px, fx, fy + y, HAIR);
            put(px, fx + 7, fy + y, HAIR);
        }
        put(px, fx, fy + 6, HAIR_D);
        put(px, fx + 7, fy + 6, HAIR_D);
        // eyes (row 4): sclera outside, blue-violet iris inside, like Steve
        put(px, fx + 2, fy + 4, SCLERA);
        put(px, fx + 3, fy + 4, IRIS);
        put(px, fx + 4, fy + 4, IRIS);
        put(px, fx + 5, fy + 4, SCLERA);
        // brow shading above the eyes
        put(px, fx + 2, fy + 3, SKIN_D);
        put(px, fx + 5, fy + 3, SKIN_D);
        // nose (row 5, center) and mouth (row 6)
        put(px, fx + 3, fy + 5, SKIN_N);
        put(px, fx + 4, fy + 5, SKIN_N);
        put(px, fx + 3, fy + 6, MOUTH);
        put(px, fx + 4, fy + 6, MOUTH);
    }

    private static void paintHatOverlay(ByteBuffer px) {
        // hair volume shell: top + upper rows of every side; rest transparent
        rect(px, 40, 0, 8, 8, HAIR, 11);              // top
        for (int[] region : new int[][] {{32, 8}, {48, 8}}) {
            rect(px, region[0], region[1], 8, 4, HAIR, 12);
        }
        rect(px, 56, 8, 8, 4, HAIR, 13);              // back
        rect(px, 40, 8, 8, 2, HAIR, 14);              // front fringe
    }

    private static void paintBody(ByteBuffer px) {
        rect(px, 20, 16, 8, 4, SHIRT, 21);            // top (neck/shoulders)
        rect(px, 28, 16, 8, 4, PANTS, 22);            // bottom (waist)
        // sides + back + front: cyan shirt, subtle darker hem at the bottom
        for (int[] region : new int[][] {{16, 20, 4}, {28, 20, 4}, {32, 20, 8}}) {
            splitRect(px, region[0], region[1], region[2], 12, 11, SHIRT_D, SHIRT_D, 23);
        }
        splitRect(px, 20, 20, 8, 12, 11, SHIRT, SHIRT, 24);
        // classic Steve has no belt; add faint shading seams
        for (int y = 0; y < 12; y += 4) {
            for (int x = 0; x < 8; x++) {
                if (((x + y) & 3) == 0) put(px, 20 + x, 20 + y, SHIRT_D);
            }
        }
    }

    private static void paintArm(ByteBuffer px, int u, int v) {
        // regions: top (u+4,v) 4x4 | bottom (u+8,v) | right (u,v+4) | front
        // (u+4,v+4) | left (u+8,v+4) | back (u+12,v+4); 4x12 each, sleeve
        // top 4 rows (short sleeve), skin below (bare forearm + hand)
        rect(px, u + 4, v, 4, 4, SHIRT, 31);          // shoulder top
        rect(px, u + 8, v, 4, 4, SKIN, 32);           // palm underside
        for (int[] off : new int[][] {{0, 0}, {4, 0}, {8, 0}, {12, 0}}) {
            splitRect(px, u + off[0], v + 4, 4, 12, 4, SHIRT, SKIN, 33);
        }
    }

    private static void paintLeg(ByteBuffer px, int u, int v) {
        // pants with 3-row gray shoes; sole underneath is dark gray
        rect(px, u + 4, v, 4, 4, PANTS, 41);          // hip top
        rect(px, u + 8, v, 4, 4, SHOE_D, 42);         // sole
        for (int[] off : new int[][] {{0, 0}, {4, 0}, {8, 0}, {12, 0}}) {
            splitRect(px, u + off[0], v + 4, 4, 12, 9, PANTS, SHOE, 43);
        }
    }
}
