package com.mineclone.render;

import com.mineclone.world.Block;
import com.mineclone.world.Chunk;
import com.mineclone.world.Coords;
import com.mineclone.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * R3-D minimap: a 96x96 gui-px top-down view of the loaded terrain around
 * the player, drawn top-right above the HUD.
 *
 * - One map pixel = one world column. The color is sampled from the atlas
 *   painter (TextureAtlas.tileColorForTest, the same baked colors the world
 *   renders with, overrides included) for the column's TOP block tile.
 * - Chunk columns are cached (16x16 colors) and recomputed only when the
 *   chunk was re-meshed since the last scan (chunk.meshDirty), at most 2
 *   chunks per update call, so the cost stays bounded.
 * - The composed window (CPU RGBA buffer, alpha 0 outside the circular mask)
 *   is re-uploaded to a small dynamic GL texture at most every 0.5 s. When
 *   there is no GL context (headless QA) the texture stays 0 and only the
 *   CPU buffer is maintained (pixelForTest). The upload path is guarded by
 *   a HARDENED headless probe: the probe itself never fires a GL call
 *   unless GLFW reports a current context first - a bare GL call with no
 *   context aborts the JVM NATIVELY (uncatchable), which is what used to
 *   kill the headless selftest before the probe existed.
 * - Draw: drawRawUV of the dynamic texture + a ring frame + the N marker +
 *   a discrete N/E/S/W player arrow rotated from the player yaw.
 */
public final class MinimapRenderer {
    private MinimapRenderer() {}

    public static final int SIZE = 96;                    // gui px
    /** Toggled by the Game patch (M key -> HudOverlay.toggleMinimap). */
    public static boolean enabled = true;

    private static final float REFRESH_EVERY = 0.5f;      // seconds
    private static final int CHUNK_PIXELS = Chunk.SIZE;   // 16

    private static long lastComposeNanos;

    /** One chunk's top-column colors as ARGB ints (row-major, +z rows). */
    private static final class ChunkColors {
        final int[] colors = new int[CHUNK_PIXELS * CHUNK_PIXELS];
        boolean computed;
    }

    private static final Map<Long, ChunkColors> CACHE = new HashMap<>();

    /** Composed RGBA pixels, row 0 = north (uploaded row 0 = quad top). */
    private static final int[] BUF = new int[SIZE * SIZE];  // ARGB
    private static int texId;
    private static boolean textureReady;
    private static boolean firstCompose = true;

    /** Toggled by the Game patch. */
    public static void toggle() { enabled = !enabled; }

    // ------------------------------------------------------------------
    // update (world scan)
    // ------------------------------------------------------------------

    /**
     * Scans/recomputes at most 2 dirty chunk caches and, when the refresh
     * timer elapses, recomposes the 96x96 window buffer and uploads it.
     * Called every frame from HudOverlay while the minimap is visible.
     */
    public static void update(World world, double px, double pz) {
        if (world == null) return;
        int pcx = Coords.worldToChunk((int) Math.floor(px), (int) Math.floor(pz)).x();
        int pcz = Coords.worldToChunk((int) Math.floor(px), (int) Math.floor(pz)).z();

        // recompute up to 2 dirty chunk caches near the player
        int recomputed = 0;
        for (int r = 0; r <= 1 && recomputed < 2; r++) {
            for (int cx = pcx - r; cx <= pcx + r && recomputed < 2; cx++) {
                for (int cz = pcz - r; cz <= pcz + r && recomputed < 2; cz++) {
                    Chunk c = world.getChunk(cx, cz);
                    if (c == null) continue;
                    long key = cx * 1000003L + cz;
                    ChunkColors cc = CACHE.computeIfAbsent(key, k -> new ChunkColors());
                    if (cc.computed && !c.meshDirty) continue;
                    scanChunk(c, cc);
                    recomputed++;
                }
            }
        }

        long now = System.nanoTime();
        if (firstCompose || now - lastComposeNanos >= (long) (REFRESH_EVERY * 1e9)) {
            lastComposeNanos = now;
            firstCompose = false;
            compose(px, pz);
            upload();
        }
    }

    /** Finds the top visible block color for every column of one chunk. */
    private static void scanChunk(Chunk c, ChunkColors out) {
        for (int lz = 0; lz < CHUNK_PIXELS; lz++) {
            for (int lx = 0; lx < CHUNK_PIXELS; lx++) {
                out.colors[lz * CHUNK_PIXELS + lx] = columnColor(c, lx, lz);
            }
        }
        out.computed = true;
    }

    /** ARGB color of one world column's top visible block. */
    private static int columnColor(Chunk c, int lx, int lz) {
        for (int y = Chunk.HEIGHT - 1; y >= 0; y--) {
            int id = c.get(lx, y, lz);
            if (id == Block.AIR) continue;
            Block b = Block.by(id);
            int tile = b.texTop >= 0 ? b.texTop : b.texSide;
            if (tile < 0) tile = b.texIcon;
            // Prefer the LIVE atlas pixel store: after bindRealTextures the
            // block tile ids are real-pack ids (3000+) that the procedural
            // painter (tileColor) does not know and would answer debug-magenta
            // for. pixelAt reads the same CPU store the GL upload uses.
            TextureAtlas live = TextureAtlas.active();
            int[] rgba = null;
            if (live != null && tile >= 0) {
                try { rgba = live.pixelAt(tile, 8, 8); } catch (Throwable t) { rgba = null; }
            }
            if (rgba == null || (rgba.length >= 4 && rgba[3] == 0)) {
                rgba = tile >= 0
                        ? TextureAtlas.tileColorForTest(tile, 8, 8)
                        : new int[] {128, 128, 128, 255};
            }
            if (rgba[3] == 0) continue;          // transparent tile: look deeper
            // mild height shading so hills read on the map
            float shade = 0.72f + Math.min(0.5f, Math.max(0f, (y - 40) * 0.009f));
            int r = (int) Math.min(255, rgba[0] * shade);
            int g = (int) Math.min(255, rgba[1] * shade);
            int bl = (int) Math.min(255, rgba[2] * shade);
            return (rgba[3] << 24) | (r << 16) | (g << 8) | bl;
        }
        return 0;                                // all air (unloaded/void)
    }

    /** Composes the circular window around (px,pz) into BUF. */
    private static void compose(double px, double pz) {
        int pcx = Coords.worldToChunk((int) Math.floor(px), (int) Math.floor(pz)).x();
        int pcz = Coords.worldToChunk((int) Math.floor(px), (int) Math.floor(pz)).z();
        int lpx = Coords.localCoordinate((int) Math.floor(px));
        int lpz = Coords.localCoordinate((int) Math.floor(pz));
        float mid = (SIZE - 1) / 2f;
        for (int row = 0; row < SIZE; row++) {
            for (int col = 0; col < SIZE; col++) {
                int outIdx = row * SIZE + col;
                float dx = col - mid, dz = row - mid;
                if (dx * dx + dz * dz > mid * mid) {     // circular mask
                    BUF[outIdx] = 0;
                    continue;
                }
                // world column under this pixel (player = center)
                float wx = (pcx * CHUNK_PIXELS + lpx) + (col - mid);
                float wz = (pcz * CHUNK_PIXELS + lpz) + (row - mid);
                int cx = Math.floorDiv((int) Math.floor(wx), CHUNK_PIXELS);
                int cz = Math.floorDiv((int) Math.floor(wz), CHUNK_PIXELS);
                ChunkColors cc = CACHE.get(cx * 1000003L + cz);
                if (cc == null || !cc.computed) { BUF[outIdx] = 0xFF101418; continue; }
                int lx = Math.floorMod((int) Math.floor(wx), CHUNK_PIXELS);
                int lz = Math.floorMod((int) Math.floor(wz), CHUNK_PIXELS);
                BUF[outIdx] = cc.colors[lz * CHUNK_PIXELS + lx];
            }
        }
    }

    // ------------------------------------------------------------------
    // upload + draw
    // ------------------------------------------------------------------

    private static void upload() {
        if (!GLcontextLikely()) return;
        ByteBuffer buf = byteBuffer();
        try {
            if (texId == 0) texId = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
            if (!textureReady) {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0,
                        GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, buf);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
                textureReady = true;
            } else {
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE,
                        GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, buf);
            }
        } catch (Throwable t) {
            texId = 0;                           // headless: stay CPU-only
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static boolean glProbeDone;
    private static boolean glOk;

    /**
     * True once a GL call succeeded. HARDENED for headless QA: the probe
     * NEVER fires a GL call unless GLFW first reports a current context.
     * {@code GLFW.glfwGetCurrentContext()} is a plain window-handle query
     * (safe without glfwInit, no GL state touched); only when it returns a
     * real window does the code path reach GL11 - still inside a catch-all,
     * and every other GL touch in this class sits behind this guard (lazy
     * texture creation happens inside {@link #upload()} only after the probe
     * passed). A context-less GL call would abort the JVM natively, so the
     * guard order is load-bearing.
     */
    private static boolean GLcontextLikely() {
        if (!glProbeDone) {
            glProbeDone = true;
            glOk = hasGlContext();
        }
        return glOk;
    }

    /** Context check that is itself headless-safe (no GL call without one). */
    private static boolean hasGlContext() {
        try {
            if (org.lwjgl.glfw.GLFW.glfwGetCurrentContext() == 0) return false;
        } catch (Throwable t) {
            return false;                        // natives unavailable: CPU-only
        }
        try {
            GL11.glGetError();                   // real probe (a context exists)
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** BUF as a BGGA-order byte buffer (GL12.GL_BGRA upload format). */
    private static ByteBuffer byteBuffer() {
        ByteBuffer buf = MemoryUtil.memAlloc(SIZE * SIZE * 4);
        for (int i = 0; i < SIZE * SIZE; i++) {
            int argb = BUF[i];
            int a = (argb >>> 24) & 0xFF;
            int r = (argb >> 16) & 0xFF;
            int g = (argb >> 8) & 0xFF;
            int b = argb & 0xFF;
            buf.put(i * 4, (byte) r);
            buf.put(i * 4 + 1, (byte) g);
            buf.put(i * 4 + 2, (byte) b);
            buf.put(i * 4 + 3, (byte) a);
        }
        return buf;
    }

    /**
     * Draws the minimap frame, texture, N marker and player arrow. The quad
     * sits top-right inside (guiW x guiH).
     */
    public static void draw(UiRenderer ui, int guiW, double px, double pz, float yaw) {
        if (!enabled) return;
        float x = guiW - SIZE - 6;
        float y = 6;
        float mid = SIZE / 2f;
        float cx = x + mid, cy = y + mid;

        // map texture (circular alpha baked in) + dark backing ring
        ui.quad(x - 2, y - 2, SIZE + 4, SIZE + 4, 0.02f, 0.02f, 0.03f, 0.85f);
        ui.flush();
        if (texId > 0) {
            ui.drawRawUV(texId, x, y, SIZE, SIZE, 0, 0, 1, 1, 0.96f);
        } else {
            ui.quad(x, y, SIZE, SIZE, 0.06f, 0.09f, 0.07f, 0.9f);
        }
        ui.flush();

        // thin frame ring (two nested squares look like a circle at 1px)
        frame(ui, x - 2, y - 2, SIZE + 4, SIZE + 4, 1, 1, 1, 0.55f);
        // north marker
        String n = "N";
        float nw = ui.textWidth(n, 1f);
        ui.text(x + mid - nw / 2f + 1, y + 1, n, 1f, 0, 0, 0, 0.8f);
        ui.text(x + mid - nw / 2f, y, n, 1f, 0.95f, 0.95f, 0.9f, 0.95f);
        ui.flush();

        // player arrow: discrete N/E/S/W blocky triangle from the yaw
        drawArrow(ui, cx, cy, yaw);
        ui.flush();
    }

    /** Hollow square outline (4 quads). */
    private static void frame(UiRenderer ui, float x, float y, float w, float h,
                              float r, float g, float b, float a) {
        ui.quad(x, y, w, 1, r, g, b, a);
        ui.quad(x, y + h - 1, w, 1, r, g, b, a);
        ui.quad(x, y, 1, h, r, g, b, a);
        ui.quad(x + w - 1, y, 1, h, r, g, b, a);
    }

    /** Blocky arrow pointing in the yaw's dominant quadrant. */
    private static void drawArrow(UiRenderer ui, float cx, float cy, float yaw) {
        double deg = Math.toDegrees(yaw) % 360;
        if (deg < 0) deg += 360;
        int q = (int) Math.floor((deg + 45) / 90) & 3;   // 0=N 1=W 2=S 3=E
        drawArrowQuads(ui, cx, cy, 3f, q);
    }

    /** Clean 9-quad arrow (shaft 3x1 rows + 3-wide head rows). */
    private static void drawArrowQuads(UiRenderer ui, float cx, float cy, float s, int q) {
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3 - row; col++) {
                float ox, oy;
                switch (q) {
                    case 1 -> { ox = row; oy = col - (2 - row) / 2f; }
                    case 2 -> { ox = col - (2 - row) / 2f; oy = row; }
                    case 3 -> { ox = -row - 1; oy = col - (2 - row) / 2f; }
                    default -> { ox = col - (2 - row) / 2f; oy = -row - 1; }
                }
                ui.quad(cx + ox * s, cy + oy * s, s, s, 1, 0.25f, 0.22f, 0.95f);
            }
        }
    }

    // ------------------------------------------------------------------
    // QA hooks (headless: no GL draw, but the scan/compose path is real)
    // ------------------------------------------------------------------

    /** ARGB map pixel i from the last composed window (headless check). */
    public static int pixelForTest(int i) { return BUF[i]; }

    /** Number of cached chunk color grids (headless check). */
    public static int cachedChunksForTest() { return CACHE.size(); }

    /** Clears all cached state (new world / between QA cases). */
    public static void resetForTest() {
        CACHE.clear();
        java.util.Arrays.fill(BUF, 0);
        textureReady = false;
        lastComposeNanos = 0;
        firstCompose = true;
    }
}
