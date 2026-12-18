package com.mineclone.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Loader for the REAL Minecraft texture atlases baked by
 * scripts/atlas_builder.py from the uploaded 26.1 assets:
 *
 *   textures/atlas_real.png  - 1024x1024, 16px tiles, GRID 64 (block textures)
 *   textures/atlas_items.png - 512x512,   16px tiles, GRID 32 (item icons)
 *   data/real_tiles.json     - tile ids + per-block face rules + game mappings
 *
 * Tile ids live at 3000+ so they never collide with the procedural T_*
 * constants. UV convention matches TextureAtlas.uv(): v0 at the BOTTOM of
 * the tile in GL V space, so the block sheet is pasted into the atlas
 * canvas per tile with a vertical flip (PNG row 0 = tile TOP -> memory
 * offset 15 = high V = face top), exactly like overrides.png handling.
 *
 * The ITEM sheet (atlas_items.png) is uploaded TOP-DOWN by
 * {@link #loadAtlasTexture} (v = 0 is the first PNG row) and
 * {@link #itemUv} therefore returns v0 = the TOP edge of the icon: pass
 * (u0, v0, u0+du, v0+dv) straight to UiRenderer.drawSpriteUV, which maps
 * screen Y top-down onto V directly.
 *
 * This class is intentionally dependency-free (json parsed by hand) so it
 * can load before TextureAtlas finishes painting.
 */
public final class RealTiles {
    public static final int TILE = 16;
    public static final int GRID = 64;
    public static final int ITEM_GRID = 32;
    public static final String ATLAS = "/textures/atlas_real.png";
    public static final String ITEM_ATLAS = "/textures/atlas_items.png";

    private static boolean loaded;
    private static final Map<String, Integer> tiles = new HashMap<>();
    private static final Map<String, int[]> itemTiles = new HashMap<>();  // name -> {tile}
    private static final Map<String, String> gameBlocks = new HashMap<>();
    private static final Map<String, Object> facesRaw = new HashMap<>();
    /** game_block_items: game block id (unsigned) -> tile in atlas_items.png
     *  (icon-only pseudo blocks like food items). */
    private static final Map<Integer, Integer> blockItemTiles = new HashMap<>();

    private RealTiles() {}

    /** Loads real_tiles.json (idempotent, safe to call many times). */
    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try (InputStream in = RealTiles.class.getResourceAsStream("/data/real_tiles.json")) {
            if (in == null) return;
            String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            parseTiles(json, "\"tiles\"", tiles);
            parseGameBlocks(json);
            parseItems(json);
            parseFaces(json);
            parseBlockItems(json);
        } catch (Throwable t) {
            System.out.println("[RealTiles] load failed: " + t);
        }
    }

    /** Simple scan for "section": { "name": int, ... } pairs. */
    private static void parseTiles(String json, String section, Map<String, Integer> out) {
        int i = json.indexOf(section);
        if (i < 0) return;
        i = json.indexOf('{', i);
        int depth = 0, end = i;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = j; break; } }
        }
        String body = json.substring(i + 1, end);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([a-z0-9_]+)\"\\s*:\\s*(\\d+)").matcher(body);
        while (m.find()) out.put(m.group(1), Integer.parseInt(m.group(2)));
    }

    private static void parseGameBlocks(String json) {
        int i = json.indexOf("\"game_blocks\"");
        if (i < 0) return;
        i = json.indexOf('{', i);
        int depth = 0, end = i;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = j; break; } }
        }
        String body = json.substring(i + 1, end);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"(\\d+)\"\\s*:\\s*\"([a-z0-9_:]+)\"").matcher(body);
        while (m.find()) gameBlocks.put(m.group(1), m.group(2));
    }

    private static void parseItems(String json) {
        int i = json.indexOf("\"game_items\"");
        if (i < 0) return;
        i = json.indexOf('{', i);
        int depth = 0, end = i;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = j; break; } }
        }
        String body = json.substring(i + 1, end);
        // "name": { "tile": N, "stem": "..." }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([a-z0-9_]+)\"\\s*:\\s*\\{\\s*\"tile\"\\s*:\\s*(\\d+)")
                .matcher(body);
        while (m.find()) itemTiles.put(m.group(1), new int[]{Integer.parseInt(m.group(2))});
    }

    private static void parseBlockItems(String json) {
        int i = json.indexOf("\"game_block_items\"");
        if (i < 0) return;
        i = json.indexOf('{', i);
        int depth = 0, end = i;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = j; break; } }
        }
        String body = json.substring(i + 1, end);
        // "29": { "item_atlas": true, "tile": 88 }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"(\\d+)\"\\s*:\\s*\\{[^{}]*\"tile\"\\s*:\\s*(\\d+)")
                .matcher(body);
        while (m.find()) {
            blockItemTiles.put(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        }
    }

    private static void parseFaces(String json) {
        int i = json.indexOf("\"faces\"");
        if (i < 0) return;
        i = json.indexOf('{', i);
        int depth = 0, end = i;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = j; break; } }
        }
        String body = json.substring(i + 1, end);
        // split per block: "vanilla_name": { ... } - blocks don't nest objects
        // except "variants"; match entries that carry a "game" field, then
        // brace-match from the entry's OPENING brace so nested "variants"
        // bodies and the trailing "_tile_*" fields stay inside the slice
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([a-z0-9_]+)\"\\s*:\\s*\\{\\s*\"game\"").matcher(body);
        while (m.find()) {
            String name = m.group(1);
            int start = body.indexOf('{', m.start());   // the entry's own '{'
            int d2 = 0, e2 = start;
            for (int j = start; j < body.length(); j++) {
                char c = body.charAt(j);
                if (c == '{') d2++;
                else if (c == '}') { d2--; if (d2 == 0) { e2 = j; break; } }
            }
            facesRaw.put(name, body.substring(start, e2 + 1));
        }
    }

    /** Vanilla block name that our game block id (as unsigned byte) maps to, or null. */
    public static String vanillaForBlockId(int blockId) {
        load();
        return gameBlocks.get(String.valueOf(blockId & 0xFF));
    }

    /** Tile id in atlas_real for a vanilla texture name, or -1. */
    public static int tileOf(String vanillaName) {
        load();
        Integer t = tiles.get(vanillaName);
        return t == null ? -1 : t;
    }

    /** Tile id for a game item's icon in atlas_items, or -1. */
    public static int itemTileOf(String gameItemName) {
        load();
        int[] t = itemTiles.get(gameItemName);
        return t == null ? -1 : t[0];
    }

    /** All tile ids (read-only view). */
    public static Map<String, Integer> allTiles() { load(); return tiles; }

    public static Map<String, String> allGameBlocks() { load(); return gameBlocks; }

    public static Map<String, int[]> allItems() { load(); return itemTiles; }

    /** game block id (unsigned 0..255) -> tile id in atlas_items.png for the
     *  icon-only pseudo blocks (food etc.), read from game_block_items. */
    public static Map<Integer, Integer> allBlockItems() { load(); return blockItemTiles; }

    /**
     * Per-face tile ids for a vanilla block name:
     * {top, side, bottom, front, overlay, icon} (-1 when absent).
     * Reads the "_tile_*" fields baked by atlas_builder.py. Slot 5 is an
     * EXPLICIT icon override from "_tile_icon" (E6); when absent it is
     * -1 and callers fall back to their own icon derivation (front/top).
     */
    public static int[] faceTilesOf(String vanillaName) {
        load();
        Object o = facesRaw.get(vanillaName);
        int[] out = {-1, -1, -1, -1, -1, -1};
        if (o == null) {
            int t = tileOf(vanillaName);
            out[0] = out[1] = out[2] = out[3] = t;
            return out;
        }
        String body = (String) o;
        out[0] = intField(body, "_tile_top");
        out[1] = intField(body, "_tile_side");
        out[2] = intField(body, "_tile_bottom");
        out[3] = intField(body, "_tile_front");
        out[4] = intField(body, "_tile_overlay");
        if (out[3] < 0) out[3] = out[1];
        out[5] = intField(body, "_tile_icon");   // E6: explicit icon, -1 = auto
        return out;
    }

    private static int intField(String body, String field) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\\"" + field + "\\\"\\s*:\\s*(-?\\d+)").matcher(body);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** Texture coordinate rect for a tile: {u0, v0, du, dv} in 0..1 with
     *  a half-texel inset, matching TextureAtlas.uv(). */
    public static float[] uv(int tile) {
        float px = 1.0f / (GRID * TILE);
        float inset = px * 0.5f;
        float tx = tile % GRID, ty = tile / GRID;
        float u0 = tx * TILE * px + inset;
        float v0 = ty * TILE * px + inset;
        float du = TILE * px - 2 * inset;
        float dv = TILE * px - 2 * inset;
        return new float[]{u0, v0, du, dv};
    }

    /** UV rect for an item-atlas tile: {u0, v0, du, dv}. */
    public static float[] itemUv(int tile) {
        float px = 1.0f / (ITEM_GRID * TILE);
        float inset = px * 0.5f;
        float tx = tile % ITEM_GRID, ty = tile / ITEM_GRID;
        return new float[]{tx * TILE * px + inset, ty * TILE * px + inset,
                           TILE * px - 2 * inset, TILE * px - 2 * inset};
    }

    /**
     * Loads a PNG from the classpath into a GL texture (RGBA8, NEAREST,
     * CLAMP_TO_BORDER). Rows are uploaded TOP-DOWN (no flip): v = 0 is the
     * first PNG row, so for the item sheet {@link #itemUv} returns v0 = the
     * TOP edge of the icon and the rect can be handed to
     * UiRenderer.drawSpriteUV (which maps screen-top to v0) unchanged.
     * Returns the texture id, or 0 on failure.
     */
    public static int loadAtlasTexture(String resPath) {
        int[] w = new int[1], h = new int[1], ch = new int[1];
        try (InputStream in = RealTiles.class.getResourceAsStream(resPath)) {
            if (in == null) return 0;
            byte[] bytes = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
            buf.put(bytes).flip();
            ByteBuffer px = STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
            MemoryUtil.memFree(buf);
            if (px == null) return 0;
            int id = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w[0], h[0], 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
            STBImage.stbi_image_free(px);
            return id;
        } catch (Throwable t) {
            System.out.println("[RealTiles] texture load failed " + resPath + ": " + t);
            return 0;
        }
    }
}
