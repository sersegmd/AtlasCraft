package com.mineclone.render;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Faithful recreation of the classic Minecraft bitmap font, rendered from
 * the vanilla 8x8 glyph sheet (assets/mc26/font/ascii.png).
 *
 * Sheet layout: 128x128 PNG, a 16x16 grid of 8x8 pixel cells, character
 * {@code 32 + row*16 + col} per cell in the classic (CP437-ish) order.
 * Glyph metric rule (vanilla): the advance width of a glyph is its
 * rightmost non-transparent pixel column + 1; the space character is a
 * fixed 4 px wide. There is NO extra letter spacing - glyphs are drawn
 * back to back exactly like the original game.
 *
 * Rendering approach: each glyph is pre-decoded into horizontal runs of
 * equally-colored pixels and drawn as colored quads through
 * {@link UiRenderer}'s existing colored-quad batch (the same 24-byte/vertex
 * path stb_easy_font used). This keeps text in the SAME batch as UI rects,
 * so layering/flush semantics of every existing screen stay untouched, and
 * it needs no extra texture binds (no per-glyph texture switching).
 *
 * Shadow: vanilla style - the text is drawn again at offset (+1, +1) with
 * the color divided by 4 (white text -> #3F3F3F shadow).
 *
 * Fallback: {@link McFont#get()} returns null when the sheet cannot be
 * loaded; {@link UiRenderer} then keeps using the old stb_easy_font path.
 */
public final class McFont {
    /** Glyph cell height in GUI pixels (classic font = 8). */
    public static final int CELL = 8;
    /** Vanilla line height (8 px glyphs + 1 px spacing). */
    public static final float LINE_HEIGHT = 9f;

    /** Advance width per char (GUI px at scale 1). */
    private final int[] adv = new int[256];
    /**
     * Pre-decoded pixel runs per char: runs[c] = {x0, x1(exclusive), y,
     * alpha255, ...} flat quads list.
     */
    private final int[][] runs = new int[256][];

    private static McFont instance;
    private static boolean tried;

    private McFont(ByteBuffer px, int sheetW, int sheetH) {
        int cellW = sheetW / 16;
        int cellH = sheetH / 16;
        for (int c = 0; c < 256; c++) {
            int cx = (c & 15) * cellW;
            int cy = (c / 16) * cellH;
            parseGlyph(c, px, sheetW, cx, cy, cellW, cellH);
        }
        // Vanilla special cases:
        adv[' '] = 4;
        adv['\n'] = 0;
    }

    /** Scans one glyph cell into runs[]/adv[]. */
    private void parseGlyph(int c, ByteBuffer px, int sheetW,
                            int cx, int cy, int cellW, int cellH) {
        int[][] rowRuns = new int[cellH][];
        int maxRight = -1;
        int n = 0;
        for (int y = 0; y < cellH; y++) {
            // one horizontal run per color-change; classic sheet is binary
            // alpha, so this merges whole strokes (typically <= 3 per row)
            int[] rr = new int[cellW * 2 + 2];
            int rn = 0;
            for (int x = 0; x < cellW; x++) {
                int i = (cy + y) * sheetW + (cx + x);
                int a = (px.get(i * 4 + 3)) & 0xFF;
                if (a > 0) {
                    if (rn > 0 && rr[rn - 3] == x - 1 && rr[rn - 1] == a) {
                        rr[rn - 2] = x + 1;             // extend run
                    } else {
                        rr[rn] = x;
                        rr[rn + 1] = x + 1;
                        rr[rn + 2] = a;
                        rn += 3;
                    }
                    maxRight = Math.max(maxRight, x);
                }
            }
            if (rn > 0) {
                rowRuns[y] = new int[rn];
                System.arraycopy(rr, 0, rowRuns[y], 0, rn);
                n++;
            }
        }
        // flatten into runs[c]: {x0, x1, y, alpha} per run + length marker
        int total = 0;
        for (int y = 0; y < cellH; y++) {
            if (rowRuns[y] != null) total += rowRuns[y].length / 3;
        }
        if (total == 0) {
            runs[c] = null;
        } else {
            int[] flat = new int[total * 4];
            int k = 0;
            for (int y = 0; y < cellH; y++) {
                int[] rr = rowRuns[y];
                if (rr == null) continue;
                for (int j = 0; j < rr.length; j += 3) {
                    flat[k++] = rr[j];
                    flat[k++] = rr[j + 1];
                    flat[k++] = y;
                    flat[k++] = rr[j + 2];
                }
            }
            runs[c] = flat;
        }
        // vanilla metric: rightmost opaque column + 1 (space handled above)
        adv[c] = maxRight + 1;
    }

    /**
     * Loads (once) and returns the vanilla font, or null when the sheet is
     * missing/unreadable (caller falls back to the old text renderer).
     * Parsing is pure CPU work - no GL context needed - so the static
     * width helper can use it anywhere.
     */
    public static synchronized McFont get() {
        if (tried) return instance;
        tried = true;
        int[] wh = new int[2];
        ByteBuffer px = SpriteTexture.loadPixels("/assets/mc26/font/ascii.png", wh);
        if (px == null) {
            System.out.println("[mcfont] ascii.png unavailable - using fallback font");
            return null;
        }
        try {
            instance = new McFont(px, wh[0], wh[1]);
            System.out.println("[mcfont] vanilla bitmap font loaded ("
                    + wh[0] + "x" + wh[1] + " sheet)");
        } catch (Throwable t) {
            System.out.println("[mcfont] load failed: " + t);
            instance = null;
        } finally {
            MemoryUtil.memFree(px);
        }
        return instance;
    }

    /** True when the vanilla font is available. */
    public static boolean available() {
        return get() != null;
    }

    /** Advance width of one char (scale 1). */
    public float charWidth(char ch) {
        int u = ch & 0xFFFF;
        return u < 256 ? adv[u] : 0;
    }

    /** Width of a string in GUI px at the given scale (no extra spacing). */
    public float width(String s) {
        return width(s, 1f);
    }

    public float width(String s, float fScale) {
        if (s == null) return 0;
        float w = 0;
        for (int i = 0; i < s.length(); i++) {
            w += charWidth(s.charAt(i)) * fScale;
        }
        return w;
    }

    /**
     * Draws a string with its glyph-cell TOP at (x, y). No shadow.
     */
    public void draw(UiRenderer ui, float x, float y, String s, float fScale,
                     float r, float g, float b, float a) {
        drawRotated(ui, x, y, s, fScale, 0f, r, g, b, a);
    }

    /**
     * Vanilla shadowed text: copy at (+1, +1) in color/4, then the main
     * pass. (The shadow is drawn first so the main text sits on top.)
     */
    public void drawShadowed(UiRenderer ui, float x, float y, String s, float fScale,
                             float r, float g, float b, float a) {
        drawRotated(ui, x + 1, y + 1, s, fScale, 0f,
                r * 0.25f, g * 0.25f, b * 0.25f, a);
        drawRotated(ui, x, y, s, fScale, 0f, r, g, b, a);
    }

    /** Rotated draw (degrees, clockwise-positive around the string's
     *  top-left corner) - used by the title splash text. */
    public void drawRotated(UiRenderer ui, float x, float y, String s, float fScale,
                            float angleDeg, float r, float g, float b, float a) {
        if (s == null || s.isEmpty()) return;
        double rad = Math.toRadians(angleDeg);
        boolean rot = Math.abs(angleDeg) > 0.001f;
        float cos = rot ? (float) Math.cos(rad) : 1f;
        float sin = rot ? (float) Math.sin(rad) : 0f;
        float px = fScale;
        float cx = x;
        for (int i = 0; i < s.length(); i++) {
            int u = s.charAt(i) & 0xFFFF;
            if (u >= 256) continue;
            int[] f = runs[u];
            if (f != null) {
                for (int k = 0; k < f.length; k += 4) {
                    float rx0 = cx + f[k] * px;
                    float rx1 = cx + f[k + 1] * px;
                    float ry0 = y + f[k + 2] * px;
                    float ry1 = ry0 + px;
                    float al = a * (f[k + 3] / 255f);
                    if (rot) {
                        // rotate the run quad's corners around (x, y)
                        float ax = x + (rx0 - x) * cos - (ry0 - y) * sin;
                        float ay = y + (rx0 - x) * sin + (ry0 - y) * cos;
                        float bx = x + (rx1 - x) * cos - (ry0 - y) * sin;
                        float by = y + (rx1 - x) * sin + (ry0 - y) * cos;
                        float cxx = x + (rx1 - x) * cos - (ry1 - y) * sin;
                        float cyy = y + (rx1 - x) * sin + (ry1 - y) * cos;
                        float dx = x + (rx0 - x) * cos - (ry1 - y) * sin;
                        float dy = y + (rx0 - x) * sin + (ry1 - y) * cos;
                        ui.quadCorners(ax, ay, bx, by, cxx, cyy, dx, dy,
                                r, g, b, al);
                    } else {
                        ui.quad(rx0, ry0, rx1 - rx0, px, r, g, b, al);
                    }
                }
            }
            cx += adv[u] * px;
        }
    }

    /** Frees nothing (pure CPU data); kept for API symmetry. */
    public static void dispose() {
        // instance stays cached - the glyph data is reused next frame
    }
}
