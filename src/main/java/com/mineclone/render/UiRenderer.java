package com.mineclone.render;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.stb.STBEasyFont;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Immediate-style 2D user interface renderer, classic-Minecraft flavour.
 *
 * All primitives take coordinates in GUI units: the framebuffer is divided
 * by an integer scale factor (Options.appliedScale) so the interface keeps
 * the classic proportions (200x20 buttons, 182x22 hotbar, 18x18 slots) at
 * any window size with pixel-art sharpness.
 *
 * Provides: batched colored quads, vanilla bitmap text (McFont, the classic
 * 8x8 glyph sheet - falls back to stb_easy_font when the sheet is missing)
 * with optional rotation and vanilla shadows, single textured quads and
 * arbitrary-corner textured quads (used for the isometric block icons),
 * pixel-sprite rendering from string bitmaps, and an invert-blend mode for
 * the crosshair.
 */
public final class UiRenderer {
    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec2 aPos;
        layout (location = 1) in vec4 aCol;
        uniform mat4 uOrtho;
        out vec4 vCol;
        void main() {
            gl_Position = uOrtho * vec4(aPos, 0.0, 1.0);
            vCol = aCol;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec4 vCol;
        out vec4 frag;
        void main() { frag = vCol; }
        """;

    private static final String TEX_VS = """
        #version 330 core
        layout (location = 0) in vec2 aPos;
        layout (location = 1) in vec2 aUV;
        uniform mat4 uOrtho;
        out vec2 vUV;
        void main() {
            gl_Position = uOrtho * vec4(aPos, 0.0, 1.0);
            vUV = aUV;
        }
        """;

    private static final String TEX_FS = """
        #version 330 core
        in vec2 vUV;
        uniform sampler2D uAtlas;
        uniform vec4 uTint;   // rgb shade, a = global alpha
        out vec4 frag;
        void main() {
            vec4 c = texture(uAtlas, vUV);
            if (c.a < 0.02) discard;
            frag = vec4(c.rgb * uTint.rgb, c.a * uTint.a);
        }
        """;

    private final Shader ui;
    private final Shader tex;
    private final int quadVao, quadVbo;      // batched colored quads
    private final int texVao, texVbo;        // dynamic textured quads
    private final ByteBuffer fontBuf = MemoryUtil.memAlloc(1 << 20);

    private final TextureAtlas atlas;
    private final Matrix4f ortho = new Matrix4f();
    /** Vanilla bitmap font (null => stb_easy_font fallback). */
    private final McFont font = McFont.get();
    private float[] batch = new float[8192];
    private int batchN = 0;
    private int fbw, fbh;
    private int scale = 1;

    // Dynamic textured quad batch: pos(2) + uv(2) per vertex
    private float[] texBatch = new float[4096];
    private int texBatchN = 0;

    // D1: persistent staging buffers for flush()/flushTex()
    private java.nio.FloatBuffer batchBuf = MemoryUtil.memAllocFloat(8192);
    private java.nio.FloatBuffer texBatchBuf = MemoryUtil.memAllocFloat(4096);

    /** Returns the staging buffer able to hold {@code src.length} floats
     *  (reallocated only when the batch outgrew the current capacity). */
    private java.nio.FloatBuffer stageFloat(java.nio.FloatBuffer current, float[] src) {
        if (current.capacity() < src.length) {
            MemoryUtil.memFree(current);
            java.nio.FloatBuffer bigger = MemoryUtil.memAllocFloat(src.length * 2);
            if (current == batchBuf) batchBuf = bigger;
            else texBatchBuf = bigger;
            current = bigger;
        }
        current.clear();
        return current;
    }

    public UiRenderer(TextureAtlas atlas) {
        this.atlas = atlas;
        ui = new Shader(VS, FS);
        tex = new Shader(TEX_VS, TEX_FS);

        quadVao = GL30.glGenVertexArrays();
        quadVbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(quadVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadVbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 24, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, 24, 8);
        GL30.glBindVertexArray(0);

        texVao = GL30.glGenVertexArrays();
        texVbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(texVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, texVbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 16, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 16, 8);
        GL30.glBindVertexArray(0);
    }

    /**
     * Starts a UI frame. All primitive coordinates are GUI units multiplied
     * internally by {@code guiScale} screen pixels.
     */
    public void begin(int width, int height, int guiScale) {
        fbw = width;
        fbh = height;
        scale = Math.max(1, guiScale);
        batchN = 0;
        texBatchN = 0;
        // setOrtho2D (not ortho2D(): JOML's ortho2D() would multiply onto the
        // previous frame's matrix). Y is flipped: screen space, origin top-left.
        ortho.setOrtho2D(0, width, height, 0);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    public void end() {
        flushTex();
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
    }

    public int width()  { return fbw; }
    public int height() { return fbh; }
    /** Current integer GUI scale (GUI unit = scale screen pixels). */
    public int scale()  { return scale; }

    // ---- Colored quad batching ------------------------------------------------

    private void ensure(int extra) {
        if (batchN + extra > batch.length) {
            float[] b = new float[Math.max(batch.length * 2, batchN + extra)];
            System.arraycopy(batch, 0, b, 0, batchN);
            batch = b;
        }
    }

    private void pushVertex(float x, float y, float r, float g, float b, float a) {
        ensure(6);
        batch[batchN++] = x;
        batch[batchN++] = y;
        batch[batchN++] = r;
        batch[batchN++] = g;
        batch[batchN++] = b;
        batch[batchN++] = a;
    }

    /** Adds a colored quad (GUI units) to the batch. */
    public void quad(float x, float y, float w, float h, float r, float g, float b, float a) {
        float X = x * scale, Y = y * scale, W = w * scale, H = h * scale;
        pushVertex(X, Y, r, g, b, a);
        pushVertex(X + W, Y, r, g, b, a);
        pushVertex(X + W, Y + H, r, g, b, a);
        pushVertex(X, Y, r, g, b, a);
        pushVertex(X + W, Y + H, r, g, b, a);
        pushVertex(X, Y + H, r, g, b, a);
    }

    /** Colored quad from arbitrary corners (GUI units, two triangles). */
    public void quadCorners(float x0, float y0, float x1, float y1,
                            float x2, float y2, float x3, float y3,
                            float r, float g, float b, float a) {
        float[][] p = {{x0, y0}, {x1, y1}, {x2, y2}, {x3, y3}};
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tri) {
            for (int i : t) {
                pushVertex(p[i][0] * scale, p[i][1] * scale, r, g, b, a);
            }
        }
    }

    /** Draws (and flushes) everything batched so far. */
    public void flush() {
        if (batchN == 0) return;
        // D1: reuse one persistent direct buffer (the old code allocated and
        // freed a native FloatBuffer on EVERY flush, every frame)
        java.nio.FloatBuffer buf = stageFloat(batchBuf, batch);
        buf.put(batch, 0, batchN).flip();
        GL30.glBindVertexArray(quadVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
        ui.use();
        ui.setMat4("uOrtho", ortho);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, batchN / 6);
        batchN = 0;
        GL30.glBindVertexArray(0);
    }

    // ---- Text -------------------------------------------------------------------

    /**
     * Adds text (GUI units; glyph bitmap scaled by {@code fScale}). Uses the
     * vanilla bitmap font when its sheet loaded; no shadow (callers that
     * want the classic shadow use {@link #textShadowed}).
     */
    public void text(float x, float y, String s, float fScale,
                     float r, float g, float b, float a) {
        textRotated(x, y, s, fScale, 0, r, g, b, a);
    }

    /** Text rotated by {@code angleDeg} around its top-left corner. */
    public void textRotated(float x, float y, String s, float fScale, float angleDeg,
                            float r, float g, float b, float a) {
        if (font != null) {
            font.drawRotated(this, x, y, s, fScale, angleDeg, r, g, b, a);
            return;
        }
        // Fallback: stb_easy_font quads in the colored batch.
        fontBuf.clear();
        int quads = STBEasyFont.stb_easy_font_print(0, 0, s, null, fontBuf);
        fontBuf.position(0);
        double rad = Math.toRadians(angleDeg);
        float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
        float pxScale = fScale * scale;
        for (int q = 0; q < quads; q++) {
            float[][] p = new float[4][2];
            for (int i = 0; i < 4; i++) {
                float gx = fontBuf.getFloat() * pxScale;
                float gy = fontBuf.getFloat() * pxScale;
                fontBuf.getFloat();                  // z (unused)
                fontBuf.getFloat();                  // packed color (unused)
                p[i][0] = x * scale + gx * cos - gy * sin;
                p[i][1] = y * scale + gx * sin + gy * cos;
            }
            int[][] tri = {{0, 1, 2}, {0, 2, 3}};
            for (int[] t : tri) {
                for (int idx : t) {
                    pushVertex(p[idx][0], p[idx][1], r, g, b, a);
                }
            }
        }
    }

    /**
     * Vanilla shadowed text: a copy at (+1, +1) in color/4 first, then the
     * main pass. This is how every classic HUD/menu string is drawn.
     */
    public void textShadowed(float x, float y, String s, float fScale,
                             float r, float g, float b, float a) {
        if (font != null) {
            font.drawShadowed(this, x, y, s, fScale, r, g, b, a);
            return;
        }
        text(x + 1, y + 1, s, fScale, r * 0.25f, g * 0.25f, b * 0.25f, a);
        text(x, y, s, fScale, r, g, b, a);
    }

    /** Width of a string in GUI units at the given font scale. */
    public float textWidth(String s, float fScale) {
        if (font != null) return font.width(s, fScale);
        return STBEasyFont.stb_easy_font_width(s) * fScale;
    }

    /** Static twin of {@link #textWidth} for code that has no renderer handy
     *  (the in-game OS computes taskbar button sizes during the input phase). */
    public static float measure(String s, float fScale) {
        McFont f = McFont.get();
        if (f != null) return f.width(s, fScale);
        return org.lwjgl.stb.STBEasyFont.stb_easy_font_width(s) * fScale;
    }

    /** Centers text horizontally on the screen. */
    public void textCentered(float y, String s, float fScale,
                             float r, float g, float b, float a) {
        text((guiW() - textWidth(s, fScale)) / 2f, y, s, fScale, r, g, b, a);
    }

    /** Centers a vanilla-shadowed string on the screen. */
    public void textCenteredShadowed(float y, String s, float fScale,
                                     float r, float g, float b, float a) {
        textShadowed((guiW() - textWidth(s, fScale)) / 2f, y, s, fScale, r, g, b, a);
    }

    // ---- Textured primitives -----------------------------------------------------

    private void ensureTex(int extra) {
        if (texBatchN + extra > texBatch.length) {
            float[] b = new float[Math.max(texBatch.length * 2, texBatchN + extra)];
            System.arraycopy(texBatch, 0, b, 0, texBatchN);
            texBatch = b;
        }
    }

    private void pushTexVertex(float sx, float sy, float u, float v) {
        ensureTex(4);
        texBatch[texBatchN++] = sx;
        texBatch[texBatchN++] = sy;
        texBatch[texBatchN++] = u;
        texBatch[texBatchN++] = v;
    }

    private float texTintR = 1, texTintG = 1, texTintB = 1, texTintA = 1;

    /** When >= 0 flushTex binds this texture instead of the atlas (used by
     *  the standalone sprite draws below). Reset after every flushTex. */
    private int texOverride = -1;

    /** Draws the queued textured quads (public: HUD interleaves quad batches). */
    public void flushTex() {
        if (texBatchN == 0) return;
        java.nio.FloatBuffer buf = stageFloat(texBatchBuf, texBatch);
        buf.put(texBatch, 0, texBatchN).flip();
        GL30.glBindVertexArray(texVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, texVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
        tex.use();
        tex.setMat4("uOrtho", ortho);
        tex.set("uAtlas", 0);
        tex.set("uTint", texTintR, texTintG, texTintB, texTintA);
        org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texOverride >= 0
                ? texOverride : atlas.textureId());
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, texBatchN / 4);
        texBatchN = 0;
        texOverride = -1;
        GL30.glBindVertexArray(0);
    }

    /** Draws one standalone sprite texture into a GUI-unit rect (alpha
     *  1 = opaque). The sprite's top-left lands at (x, y). */
    public void drawSprite(SpriteTexture t, float x, float y, float w, float h,
                           float alpha) {
        drawSpriteUV(t, x, y, w, h, 0, 0, 1, 1, alpha);
    }

    /** Draws a sub-rectangle of a sprite texture: (u0,v0)-(u1,v1) are
     *  normalized 0..1 with v0 at the sprite's TOP. */
    public void drawSpriteUV(SpriteTexture t, float x, float y, float w, float h,
                             float u0, float v0, float u1, float v1,
                             float alpha) {
        drawSpriteTinted(t, x, y, w, h, u0, v0, u1, v1, 1, 1, 1, alpha);
    }

    /** Tinted sprite draw (r/g/b multipliers in 0..1). */
    public void drawSpriteTinted(SpriteTexture t, float x, float y, float w, float h,
                                 float u0, float v0, float u1, float v1,
                                 float r, float g, float b, float alpha) {
        if (t == null) return;
        drawRawTinted(t.id, x, y, w, h, u0, v0, u1, v1, r, g, b, alpha);
    }

    /**
     * Draws a sub-rectangle of a RAW texture id (e.g. a runtime-composited
     * panel built in Game, or any texture uploaded with the same convention
     * as {@link SpriteTexture}: memory row 0 = image TOP at V=0).
     * (u0,v0)-(u1,v1) normalized 0..1, v0 = sprite TOP - identical semantics
     * to {@link #drawSpriteUV} but without needing a SpriteTexture wrapper.
     */
    public void drawRawUV(int texId, float x, float y, float w, float h,
                          float u0, float v0, float u1, float v1, float alpha) {
        drawRawTinted(texId, x, y, w, h, u0, v0, u1, v1, 1, 1, 1, alpha);
    }

    private void drawRawTinted(int texId, float x, float y, float w, float h,
                               float u0, float v0, float u1, float v1,
                               float r, float g, float b, float alpha) {
        if (texId <= 0) return;
        flush();
        flushTex();
        texOverride = texId;
        float X = x * scale, Y = y * scale, W = w * scale, H = h * scale;
        // screen Y grows downward, texture V grows downward here: direct
        // 1:1 mapping (v0 = sprite top row at the quad's TOP edge)
        pushTexVertex(X, Y, u0, v0);
        pushTexVertex(X + W, Y, u1, v0);
        pushTexVertex(X + W, Y + H, u1, v1);
        pushTexVertex(X, Y, u0, v0);
        pushTexVertex(X + W, Y + H, u1, v1);
        pushTexVertex(X, Y + H, u0, v1);
        texTintR = r; texTintG = g; texTintB = b; texTintA = alpha;
        flushTex();
    }

    /**
     * Draws one 16px item tile from an atlas texture whose rows were
     * uploaded TOP-DOWN (v = 0 is the first PNG row - the
     * {@link RealTiles#loadAtlasTexture} convention used by
     * textures/atlas_items.png).
     *
     * {@code uv} is {@link RealTiles#itemUv}'s {u0, v0, du, dv} where v0 is
     * the tile's TOP edge in GL V space (that upload makes V run the same
     * direction as the image rows, so tile row ty sits at v0 = ty/GRID).
     * Screen Y and texture V both grow downward here, so the mapping is
     * DIRECT: the quad's TOP edge samples v0 and the BOTTOM edge v0 + dv -
     * no 1-v flip (the 1-v flip belongs to the block-atlas path
     * {@link #texTile}, whose canvas is bottom-up per tile). Equivalent to
     * what {@link #drawRawTinted} does for whole textures.
     */
    public void drawItemTile(int texId, float x, float y, float w, float h,
                             float[] uv, float alpha) {
        if (texId <= 0 || uv == null || uv.length < 4) return;
        flush();
        flushTex();
        texOverride = texId;
        float X = x * scale, Y = y * scale, W = w * scale, H = h * scale;
        float u0 = uv[0], v0 = uv[1], du = uv[2], dv = uv[3];
        float vTop = v0;               // tile TOP edge (V=0 = first PNG row)
        float vBot = v0 + dv;          // tile BOTTOM edge
        pushTexVertex(X, Y, u0, vTop);
        pushTexVertex(X + W, Y, u0 + du, vTop);
        pushTexVertex(X + W, Y + H, u0 + du, vBot);
        pushTexVertex(X, Y, u0, vTop);
        pushTexVertex(X + W, Y + H, u0 + du, vBot);
        pushTexVertex(X, Y + H, u0, vBot);
        texTintR = texTintG = texTintB = 1f;
        texTintA = alpha;
        flushTex();
    }

    /**
     * Classic 9-slice draw: corners render 1:1, edges stretch along one
     * axis, the center stretches both ways. {@code border} is the sprite
     * margin in texture pixels (vanilla buttons use 3).
     */
    public void nineSlice(SpriteTexture t, float x, float y, float w, float h,
                          int border, float alpha) {
        if (t == null) return;
        int bw = Math.min(border, t.width / 2);
        int bh = Math.min(border, t.height / 2);
        float iw = t.width, ih = t.height;
        float u0 = 0, u1 = bw / iw, u2 = 1 - bw / iw, u3 = 1;
        float v0 = 0, v1 = bh / ih, v2 = 1 - bh / ih, v3 = 1;
        float cw = bw, ch = bh;                      // corner size in GUI units
        float cx0 = x, cx1 = x + w - cw, cx2 = x + w;
        float cy0 = y, cy1 = y + h - ch, cy2 = y + h;
        // corners (1:1)
        drawSpriteUV(t, cx0, cy0, cw, ch, u0, v0, u1, v1, alpha);
        drawSpriteUV(t, cx1, cy0, cw, ch, u2, v0, u3, v1, alpha);
        drawSpriteUV(t, cx0, cy1, cw, ch, u0, v2, u1, v3, alpha);
        drawSpriteUV(t, cx1, cy1, cw, ch, u2, v2, u3, v3, alpha);
        // edges (stretch)
        if (w > 2 * cw) {
            drawSpriteUV(t, cx0 + cw, cy0, w - 2 * cw, ch, u1, v0, u2, v1, alpha);
            drawSpriteUV(t, cx0 + cw, cy1, w - 2 * cw, ch, u1, v2, u2, v3, alpha);
        }
        if (h > 2 * ch) {
            drawSpriteUV(t, cx0, cy0 + ch, cw, h - 2 * ch, u0, v1, u1, v2, alpha);
            drawSpriteUV(t, cx1, cy0 + ch, cw, h - 2 * ch, u2, v1, u3, v2, alpha);
        }
        // center (stretch both)
        if (w > 2 * cw && h > 2 * ch) {
            drawSpriteUV(t, cx0 + cw, cy0 + ch, w - 2 * cw, h - 2 * ch,
                    u1, v1, u2, v2, alpha);
        }
    }

    /** Queues one atlas tile in a GUI-unit rect with the given tint.
     *  Screen Y grows downward while atlas V grows upward inside a tile
     *  (tile bottom = v0), so the quad's TOP edge must sample v0+dv and the
     *  BOTTOM edge v0 - otherwise every flat icon renders upside down. */
    private void texTile(float x, float y, float w, float h, float[] uv,
                         float shade, float alpha) {
        float X = x * scale, Y = y * scale, W = w * scale, H = h * scale;
        float u0 = uv[0], v0 = uv[1], du = uv[2], dv = uv[3];
        float[][] pt = {
            {X, Y, u0, v0 + dv},            // screen top-left  -> tile TOP-left
            {X + W, Y, u0 + du, v0 + dv},   // screen top-right -> tile TOP-right
            {X + W, Y + H, u0 + du, v0},    // screen bottom    -> tile bottom
            {X, Y + H, u0, v0}
        };
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tri) {
            for (int i : t) {
                pushTexVertex(pt[i][0], pt[i][1], pt[i][2], pt[i][3]);
            }
        }
        texTintR = texTintG = texTintB = shade;
        texTintA = alpha;
    }

    /** Draws one atlas tile as a GUI-space quad (flat item icons). */
    public void texQuad(float x, float y, float w, float h, int tile, float alpha) {
        flush();
        texTile(x, y, w, h, atlas.uv(tile), 1f, alpha);
        flushTex();
    }

    /**
     * Queues one atlas tile WITHOUT flushing (used by the mini-game screen,
     * which draws hundreds of tiles per frame and flushes once at the end).
     * Call {@link #flush()} first so no colored quads are pending, then
     * {@link #flushTex()} after the last queued tile. All tiles in one batch
     * share the same tint, so per-tile brightness belongs to separate batches.
     */
    public void texTileQueued(float x, float y, float w, float h, int tile,
                              float shade, float alpha) {
        texTile(x, y, w, h, atlas.uv(tile), shade, alpha);
    }

    /**
     * Draws a classic isometric block icon (top + left + right faces) built
     * from the block's atlas tiles, centered in a GUI-unit point. This is
     * how the classic inventory shows full blocks.
     */
    public void texIsoBlock(float cx, float cy, float size, int tileTop, int tileSide) {
        flush();
        float s = size;
        // Isometric cube points (GUI units around the center):
        float tX = cx,              tY = cy - s * 0.50f;
        float lX = cx - s * 0.50f,  lY = cy - s * 0.25f;
        float rX = cx + s * 0.50f,  rY = cy - s * 0.25f;
        float mX = cx,              mY = cy;
        float blX = cx - s * 0.50f, blY = cy + s * 0.25f;
        float brX = cx + s * 0.50f, brY = cy + s * 0.25f;
        float bX = cx,              bY = cy + s * 0.50f;

        float[] uvTop = atlas.uv(tileTop);
        float[] uvSide = atlas.uv(tileSide);
        float u0, v0, du, dv;

        // Top face (full brightness): quad L, T, R, M - the tile's v axis
        // runs from the front corner (M, v0) to the back corner (T, v0+dv).
        u0 = uvTop[0]; v0 = uvTop[1]; du = uvTop[2]; dv = uvTop[3];
        pushTexQuadCorners(new float[][] {{lX, lY, u0, v0}, {tX, tY, u0, v0 + dv},
                        {rX, rY, u0 + du, v0 + dv}, {mX, mY, u0 + du, v0}},
                1f, 1f, 1f);
        flushTex();

        // Left face (0.66): quad L, M, B, BL. The texture's TOP edge (v0+dv)
        // must sit on the face's upper edge L->M so block side caps
        // (e.g. the grass strip) appear at the TOP of the icon, not below.
        u0 = uvSide[0]; v0 = uvSide[1]; du = uvSide[2]; dv = uvSide[3];
        pushTexQuadCorners(new float[][] {{lX, lY, u0, v0 + dv}, {mX, mY, u0 + du, v0 + dv},
                        {bX, bY, u0 + du, v0}, {blX, blY, u0, v0}},
                0.66f, 0.66f, 0.66f);
        flushTex();

        // Right face (0.8): quad M, R, BR, B - same V rule.
        u0 = uvSide[0]; v0 = uvSide[1]; du = uvSide[2]; dv = uvSide[3];
        pushTexQuadCorners(new float[][] {{mX, mY, u0, v0 + dv}, {rX, rY, u0 + du, v0 + dv},
                        {brX, brY, u0 + du, v0}, {bX, bY, u0, v0}},
                0.8f, 0.8f, 0.8f);
        flushTex();
    }

    /** Queues 4 GUI-unit corners (x, y, u, v) with a uniform tint. */
    private void pushTexQuadCorners(float[][] corners, float tr, float tg, float tb) {
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tri) {
            for (int i : t) {
                pushTexVertex(corners[i][0] * scale, corners[i][1] * scale,
                              corners[i][2], corners[i][3]);
            }
        }
        texTintR = tr; texTintG = tg; texTintB = tb; texTintA = 1;
    }

    // ---- Pixel sprites (hearts, hunger, ...) -------------------------------------

    private static final Map<Character, float[]> PALETTE = new HashMap<>();

    /**
     * Draws a string-bitmap sprite: one quad per pixel, {@code px} GUI units
     * each. '.' = transparent; any other char = palette color.
     */
    public void sprite(float x, float y, String[] rows, float px) {
        sprite(x, y, rows, px, Integer.MAX_VALUE);
    }

    /** Same as {@link #sprite} but only the first {@code maxCols} columns. */
    public void sprite(float x, float y, String[] rows, float px, int maxCols) {
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            int cols = Math.min(row.length(), maxCols);
            for (int cIdx = 0; cIdx < cols; cIdx++) {
                char ch = row.charAt(cIdx);
                if (ch == '.') continue;
                float[] col = PALETTE.get(ch);
                if (col == null) continue;
                quad(x + cIdx * px, y + r * px, px, px,
                     col[0], col[1], col[2], col[3]);
            }
        }
    }

    // ---- Invert blend mode (classic crosshair) ------------------------------------

    private boolean invertMode = false;

    /** Switches to invert blending (draws white = inverts the background). */
    public void setInvert(boolean on) {
        if (invertMode == on) return;
        flush();
        invertMode = on;
        if (on) {
            GL11.glBlendFunc(GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_ONE_MINUS_SRC_ALPHA);
        } else {
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        }
    }

    static {
        // Classic HUD sprite palette (r, g, b, a)
        PALETTE.put('r', new float[] {0.867f, 0.110f, 0.130f, 1f});  // heart red
        PALETTE.put('R', new float[] {0.560f, 0.030f, 0.030f, 1f});  // heart dark red
        PALETTE.put('h', new float[] {0.980f, 0.630f, 0.630f, 1f});  // heart highlight
        PALETTE.put('o', new float[] {0.200f, 0.060f, 0.070f, 0.85f}); // empty container
        PALETTE.put('O', new float[] {0.100f, 0.030f, 0.035f, 0.9f});  // container outline
        PALETTE.put('m', new float[] {0.630f, 0.370f, 0.180f, 1f});  // meat brown
        PALETTE.put('M', new float[] {0.420f, 0.230f, 0.100f, 1f});  // meat dark
        PALETTE.put('b', new float[] {0.870f, 0.580f, 0.470f, 1f});  // bone/tan
        PALETTE.put('g', new float[] {0.290f, 0.620f, 0.180f, 1f});  // xp green
        PALETTE.put('G', new float[] {0.130f, 0.320f, 0.070f, 1f});  // xp dark green
        PALETTE.put('k', new float[] {0.0f, 0.0f, 0.0f, 0.85f});     // outline black
        PALETTE.put('w', new float[] {1f, 1f, 1f, 0.9f});            // white
        PALETTE.put('s', new float[] {0.640f, 0.470f, 0.310f, 1f});  // skin
        PALETTE.put('S', new float[] {0.490f, 0.340f, 0.220f, 1f});  // hair/dark skin
        PALETTE.put('c', new float[] {0.220f, 0.350f, 0.620f, 1f});  // shirt blue
        PALETTE.put('C', new float[] {0.160f, 0.260f, 0.480f, 1f});  // shirt shadow
        PALETTE.put('p', new float[] {0.300f, 0.300f, 0.580f, 1f});  // pants
        PALETTE.put('e', new float[] {0.100f, 0.100f, 0.120f, 1f});  // eyes/dark
        PALETTE.put('B', new float[] {0.420f, 0.680f, 0.990f, 1f});  // air bubble blue
        PALETTE.put('W', new float[] {0.880f, 0.960f, 1f, 0.95f});   // bubble highlight
    }

    public void dispose() {
        MemoryUtil.memFree(fontBuf);
        GL30.glDeleteVertexArrays(quadVao);
        GL15.glDeleteBuffers(quadVbo);
        GL30.glDeleteVertexArrays(texVao);
        GL15.glDeleteBuffers(texVbo);
        ui.dispose();
        tex.dispose();
    }

    // ---- GUI-unit helpers -----------------------------------------------------------

    /** Width of the screen in GUI units. */
    public int guiW() { return fbw / scale; }
    /** Height of the screen in GUI units. */
    public int guiH() { return fbh / scale; }
}
