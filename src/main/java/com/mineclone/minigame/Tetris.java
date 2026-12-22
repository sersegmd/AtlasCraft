package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;

import java.util.Random;

/**
 * Tetris for the MineOS computer (app id 7).
 *
 * Full rules: a 10x20 well, the 7 classic tetrominoes (I O T S Z J L) with
 * rotation + simple wall kicks (the piece shifts up to 2 cells sideways and
 * 1 cell up to fit), 1-cell gravity with a speed ramp per level, line clears
 * (1/2/3/4 rows = 100/300/500/800 x level), a level up every 10 lines and a
 * next-piece preview. Keys: Left/Right (or A/D) move, Up (or W) rotates
 * clockwise, Down soft-drops one row, Space hard-drops, P pauses (gravity
 * and controls freeze, overlay shown). R / click restarts after a game over.
 *
 * Style mirrors the other apps: dark panel, pixel-grid playfield drawn with
 * batched colored quads, blocky status text, and the shared MiniCraft.Sfx
 * hook ("click" move/rotate, "pop" lock/line, "hit" game over). The session
 * best score is stored by MineOS on window close (closeWin -> getBest),
 * exactly like Snake / 2048.
 */
public final class Tetris implements Apps.App {
    private final MiniCraft.Sfx sfx;
    private int best;

    // ---- well -------------------------------------------------------------------
    static final int COLS = 10, ROWS = 20;
    /** 0 = empty, 1..7 = I O T S Z J L (each gets its own color). */
    private final int[][] well = new int[ROWS][COLS];

    // ---- pieces -----------------------------------------------------------------
    // 4 rotation states x 4 cells (col,row offsets), the spawn-state matrix in
    // a 4x4 box for I, a 3x3 box for the rest (classic NES-style orientation).
    private static final int[][][] SHAPES = {
            // I (rotated within a 4x4 box)
            {{0, 1}, {1, 1}, {2, 1}, {3, 1}},
            // O (never rotates visually)
            {{1, 0}, {2, 0}, {1, 1}, {2, 1}},
            // T
            {{1, 0}, {0, 1}, {1, 1}, {2, 1}},
            // S
            {{1, 0}, {2, 0}, {0, 1}, {1, 1}},
            // Z
            {{0, 0}, {1, 0}, {1, 1}, {2, 1}},
            // J
            {{0, 0}, {0, 1}, {1, 1}, {2, 1}},
            // L
            {{2, 0}, {0, 1}, {1, 1}, {2, 1}},
    };

    private static final float[][] COLORS = {
            {0.36f, 0.85f, 0.92f},   // I cyan
            {0.96f, 0.78f, 0.20f},   // O yellow
            {0.68f, 0.30f, 0.90f},   // T purple
            {0.42f, 0.88f, 0.42f},   // S green
            {0.92f, 0.30f, 0.26f},   // Z red
            {0.26f, 0.42f, 0.95f},   // J blue
            {0.95f, 0.58f, 0.18f},   // L orange
    };

    // ---- game state ---------------------------------------------------------------
    private int piece;             // 0..6 current tetromino
    private int rot;               // 0..3
    private int px, py;            // position of the piece's (0,0) shape cell
    private int nextPiece;
    private int score, lines, level;
    private boolean over;
    private boolean paused;        // P toggles; gravity + controls freeze
    private float fallT;
    private float fallLen = 0.8f;  // seconds per gravity cell (ramps down)
    private final Random rng = new Random(0x7E77151L);   // seeded: reproducible runs

    public Tetris(MiniCraft.Sfx sfx, int best) {
        this.sfx = sfx;
        this.best = best;
        reset();
    }

    private void reset() {
        for (int y = 0; y < ROWS; y++) java.util.Arrays.fill(well[y], 0);
        score = 0; lines = 0; level = 1; over = false; paused = false;
        fallT = 0; fallLen = 0.8f;
        nextPiece = rng.nextInt(7);
        spawn();
    }

    private void spawn() {
        piece = qaForcePiece >= 0 ? qaForcePiece : nextPiece;
        qaForcePiece = -1;
        rot = 0;
        px = COLS / 2 - 2;             // box left edge centered (4-wide box)
        py = 0;
        nextPiece = rng.nextInt(7);
        if (collides(px, py, piece, rot)) {
            over = true;
            if (score > best) best = score;
            if (sfx != null) sfx.play("hit", 0.6f);
        }
    }

    /** Shape cells of piece p in rotation r, normalized into a 4x4 box. */
    private static int[][] shape(int p, int r) {
        int[][] base = SHAPES[p];
        if (r == 0) return base;
        int[][] out = new int[4][2];
        for (int i = 0; i < 4; i++) {
            int x = base[i][0], y = base[i][1];
            for (int t = 0; t < r; t++) {
                // rotate clockwise inside the 4x4 box: (x,y) -> (3-y, x)
                int nx = 3 - y, ny = x;
                x = nx; y = ny;
            }
            out[i][0] = x; out[i][1] = y;
        }
        return out;
    }

    private boolean collides(int x, int y, int p, int r) {
        int[][] s = shape(p, r);
        for (int i = 0; i < 4; i++) {
            int cx = x + s[i][0], cy = y + s[i][1];
            if (cx < 0 || cx >= COLS || cy >= ROWS) return true;
            if (cy >= 0 && well[cy][cx] != 0) return true;
        }
        return false;
    }

    // ---- input -------------------------------------------------------------------

    @Override public String title() { return "Tetris"; }
    @Override public String badge() { return score > 0 ? " " + score : ""; }

    /** Best score reached this session (MineOS stores it between runs). */
    public int getBest() { return best; }

    @Override public void handleInput(Input in, double[] m) {
        if (over) {
            if (in.consumePressed(GLFW.GLFW_KEY_R) || in.consumeMouseLeftPress()) reset();
            return;
        }
        if (in.consumePressed(GLFW.GLFW_KEY_P)) {           // pause toggle
            paused = !paused;
            if (sfx != null) sfx.play("click", 0.25f);
        }
        if (paused) return;                                 // frozen: no controls
        if (in.consumePressed(GLFW.GLFW_KEY_LEFT) || in.consumePressed(GLFW.GLFW_KEY_A)
                || in.consumePressed(GLFW.GLFW_KEY_Q)) {
            if (!collides(px - 1, py, piece, rot)) { px--; if (sfx != null) sfx.play("click", 0.30f); }
        }
        if (in.consumePressed(GLFW.GLFW_KEY_RIGHT) || in.consumePressed(GLFW.GLFW_KEY_D)) {
            if (!collides(px + 1, py, piece, rot)) { px++; if (sfx != null) sfx.play("click", 0.30f); }
        }
        if (in.consumePressed(GLFW.GLFW_KEY_UP) || in.consumePressed(GLFW.GLFW_KEY_W)
                || in.consumePressed(GLFW.GLFW_KEY_Z)) {
            rotate();
        }
        if (in.consumePressed(GLFW.GLFW_KEY_DOWN) || in.consumePressed(GLFW.GLFW_KEY_S)) {
            softDrop();
        }
        if (in.consumePressed(GLFW.GLFW_KEY_SPACE)) hardDrop();
    }

    /** Clockwise rotation with the simple wall kicks (0, -1, +1, -2, +2, up). */
    private void rotate() {
        int nr = (rot + 1) & 3;
        int[][] kicks = {{0, 0}, {-1, 0}, {1, 0}, {-2, 0}, {2, 0}, {0, -1}};
        for (int[] k : kicks) {
            if (!collides(px + k[0], py + k[1], piece, nr)) {
                px += k[0]; py += k[1]; rot = nr;
                if (sfx != null) sfx.play("click", 0.30f);
                return;
            }
        }
    }

    private void softDrop() {
        if (!collides(px, py + 1, piece, rot)) { py++; fallT = 0; }
        else lock();
    }

    private void hardDrop() {
        while (!collides(px, py + 1, piece, rot)) py++;
        lock();
    }

    // ---- simulation ----------------------------------------------------------------

    @Override public void update(float dt) {
        if (over || paused) return;
        fallT += dt;
        if (fallT < fallLen) return;
        fallT = 0;
        if (!collides(px, py + 1, piece, rot)) {
            py++;
        } else {
            lock();
        }
    }

    /** Freezes the piece into the well, clears full rows, spawns the next. */
    private void lock() {
        int[][] s = shape(piece, rot);
        for (int i = 0; i < 4; i++) {
            int cx = px + s[i][0], cy = py + s[i][1];
            if (cy >= 0 && cy < ROWS && cx >= 0 && cx < COLS) well[cy][cx] = piece + 1;
        }
        int cleared = clearLines();
        if (cleared > 0) {
            score += new int[] {0, 100, 300, 500, 800}[cleared] * level;
            if (score > best) best = score;
            lines += cleared;
            int nl = lines / 10 + 1;
            if (nl != level) {
                level = nl;
                fallLen = Math.max(0.06f, 0.8f - (level - 1) * 0.065f);
            }
            if (sfx != null) sfx.play("pop", 0.5f);
        } else if (sfx != null) {
            sfx.play("pop", 0.30f);
        }
        spawn();
    }

    /** Removes full rows (gravity pulls everything down); returns rows cleared. */
    private int clearLines() {
        int n = 0;
        for (int y = ROWS - 1; y >= 0; y--) {
            boolean full = true;
            for (int x = 0; x < COLS; x++) {
                if (well[y][x] == 0) { full = false; break; }
            }
            if (full) {
                n++;
                for (int yy = y; yy > 0; yy--) System.arraycopy(well[yy - 1], 0, well[yy], 0, COLS);
                java.util.Arrays.fill(well[0], 0);
                y++;   // same row again (it just shifted down)
            }
        }
        return n;
    }

    // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) --------------

    /** QA: forces the NEXT spawn to this piece id (0..6). */
    public int qaForcePiece;

    public int qaCell(int x, int y) { return well[y][x]; }
    public void qaSetCell(int x, int y, int v) { well[y][x] = v; }
    public int qaLines() { return lines; }
    public int qaScore() { return score; }
    public int qaLevel() { return level; }
    public boolean qaGameOver() { return over; }
    public boolean qaPaused() { return paused; }
    public int qaPieceX() { return px; }
    public int qaPieceY() { return py; }
    public int qaPieceRot() { return rot; }
    public int qaBest() { return best; }
    public int qaNextPiece() { return nextPiece; }
    /** QA: runs one gravity step (update(1.0)). */
    public void qaGravityStep() { update(1.0f); }

    // ---- rendering ------------------------------------------------------------------

    @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h) {
        Apps.panel(ui, x, y, w, h);

        float cs = Math.max(4f, Math.min((w - 58) / COLS, (h - 30) / ROWS));
        float bw = cs * COLS, bh = cs * ROWS;
        float bx = x + 8 + (w - 58 - bw) / 2f;
        float by = y + 22 + (h - 22 - bh) / 2f;

        Apps.centerText(ui, x + w / 2f, y + 5,
                "SCORE " + score + "  LINES " + lines + "  BEST " + best,
                1.0f, 0.85f, 0.88f, 0.92f, 0.95f);
        ui.text(bx, y + 13, "LEVEL " + level, 0.85f, 0.55f, 0.75f, 0.95f, 0.9f);

        // playfield
        ui.quad(bx - 2, by - 2, bw + 4, bh + 4, 0.16f, 0.16f, 0.18f, 1);
        ui.quad(bx, by, bw, bh, 0.045f, 0.05f, 0.07f, 1);
        // settled cells
        for (int gy = 0; gy < ROWS; gy++) {
            for (int gx = 0; gx < COLS; gx++) {
                int v = well[gy][gx];
                if (v != 0) cell(ui, bx + gx * cs, by + gy * cs, cs, v - 1);
            }
        }
        // falling piece (spawn rows above the well are clipped)
        int[][] s = shape(piece, rot);
        for (int i = 0; i < 4; i++) {
            int cx = px + s[i][0], cy = py + s[i][1];
            if (cy >= 0) cell(ui, bx + cx * cs, by + cy * cs, cs, piece);
        }
        // grid ghost rows (subtle column separators like the other apps)
        for (int gx = 1; gx < COLS; gx++) {
            ui.quad(bx + gx * cs, by, 1, bh, 1, 1, 1, 0.04f);
        }

        // next-piece preview box
        float nx = bx + bw + 10, ny = by + 4;
        ui.quad(nx - 3, ny - 3, 30, 30, 0.16f, 0.16f, 0.18f, 1);
        ui.quad(nx, ny, 24, 24, 0.045f, 0.05f, 0.07f, 1);
        ui.text(nx, ny + 26, "NEXT", 0.75f, 0.6f, 0.65f, 0.75f, 0.9f);
        int[][] ns = shape(nextPiece, 0);
        // center the preview in its 24x24 box (4-wide I-piece vs 3-wide rest)
        int minx = 4, maxx = 0, miny = 4, maxy = 0;
        for (int i = 0; i < 4; i++) {
            minx = Math.min(minx, ns[i][0]); maxx = Math.max(maxx, ns[i][0]);
            miny = Math.min(miny, ns[i][1]); maxy = Math.max(maxy, ns[i][1]);
        }
        float pw = (maxx - minx + 1) * 5f, ph = (maxy - miny + 1) * 5f;
        float ox = nx + (24 - pw) / 2f, oy = ny + (24 - ph) / 2f;
        for (int i = 0; i < 4; i++) {
            cell(ui, ox + (ns[i][0] - minx) * 5, oy + (ns[i][1] - miny) * 5, 5, nextPiece);
        }

        if (paused && !over) {
            ui.quad(bx - 2, by + bh / 2f - 14, bw + 4, 28, 0, 0, 0, 0.72f);
            Apps.centerText(ui, bx + bw / 2f, by + bh / 2f - 9,
                    "PAUSED", 1.2f, 0.85f, 0.88f, 0.95f, 1);
            Apps.centerText(ui, bx + bw / 2f, by + bh / 2f + 4,
                    "P to resume", 0.85f, 0.85f, 0.85f, 0.88f, 1);
        }

        if (over) {
            ui.quad(bx - 2, by + bh / 2f - 14, bw + 4, 28, 0, 0, 0, 0.72f);
            Apps.centerText(ui, bx + bw / 2f, by + bh / 2f - 11, "GAME OVER",
                    1.3f, 0.95f, 0.35f, 0.30f, 1);
            Apps.centerText(ui, bx + bw / 2f, by + bh / 2f + 3,
                    "click or R to restart", 0.9f, 0.9f, 0.9f, 0.92f, 1);
        }
    }

    /** One tetromino cell with a small top-left highlight like the snake body. */
    private static void cell(UiRenderer ui, float x, float y, float s, int color) {
        float[] c = COLORS[color];
        ui.quad(x, y, s - (s > 5 ? 1 : 0), s - (s > 5 ? 1 : 0), c[0], c[1], c[2], 1);
        ui.quad(x, y, s - (s > 5 ? 1 : 0), 1,
                Math.min(1f, c[0] + 0.25f), Math.min(1f, c[1] + 0.25f), Math.min(1f, c[2] + 0.25f), 1);
    }
}
