package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;

import java.util.Random;

/**
 * MINESWEEPER for MineOS - the classic 9x9 / 10-mine puzzle.
 *
 * Left click reveals (first click is always safe, flood-open on zeroes),
 * right click or F flags a cell. The header shows the remaining mine count
 * and an elapsed timer. Reveal every safe cell to win; hitting a mine loses.
 * R restarts at any time. The fastest win time (whole seconds) is kept by
 * MineOS for the session. All randomness comes from one seeded Random so
 * runs are reproducible.
 */
public final class Minesweeper implements Apps.App {

    private static final int W = 9, H = 9, MINES = 10;

    private final MiniCraft.Sfx sfx;
    private final Random rng;

    private final int[] mine = new int[W * H];    // 1 = mine
    private final int[] adj = new int[W * H];     // neighbor mine count
    private final int[] st = new int[W * H];      // 0 hidden, 1 open, 2 flag,
                                                  // 3 shown mine, 4 wrong flag, 5 hit mine
    private final int[] stack = new int[W * H];   // reusable flood stack

    private int best;              // fastest win, seconds (0 = none yet)
    private boolean started;       // mines placed on the first reveal
    private boolean won, lost;
    private float time;
    private int flags, openCount;

    // content rect remembered from the last render (cell layout needs it)
    private float w = 150f, h = 170f;

    public Minesweeper(MiniCraft.Sfx sfx, long seed, int best) {
        this.sfx = sfx;
        this.rng = new Random(seed);
        this.best = best;
        restart();
    }

    @Override public String title() { return "Minesweeper"; }

    @Override public String badge() {
        if (won) return " win";
        if (lost) return " boom";
        return " " + (MINES - flags);
    }

    /** Fastest win time in seconds this session (MineOS stores it). */
    public int getBest() { return best; }

    /** MineOS notifies the real content size at open/maximize so the
     *  cell-under-mouse math in handleInput is correct from frame 1. */
    @Override public void onResize(float w, float h) {
        this.w = w; this.h = h;
    }

    // ---- board helpers ---------------------------------------------------------

    private int idx(int x, int y) { return y * W + x; }

    /** Board origin inside the content rect - one source of truth shared by
     *  handleInput's cell picking, the render pass and the QA cell rects. */
    private float gridX() { return (w - cellSize() * W) / 2f; }
    private float gridY() { return 20f + (h - 26f - cellSize() * H) / 2f; }

    private void placeMines(int safeX, int safeY) {
        int placed = 0;
        while (placed < MINES) {
            int x = rng.nextInt(W), y = rng.nextInt(H);
            // keep the first clicked cell (and its neighbors) clear when possible
            if (Math.abs(x - safeX) <= 1 && Math.abs(y - safeY) <= 1) continue;
            if (mine[idx(x, y)] == 1) continue;
            mine[idx(x, y)] = 1;
            placed++;
        }
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx >= 0 && ny >= 0 && nx < W && ny < H && mine[idx(nx, ny)] == 1) n++;
                    }
                }
                adj[idx(x, y)] = n;
            }
        }
        started = true;
    }

    /** Reveals cell (x,y); zero cells open their neighborhood iteratively. */
    private void reveal(int x, int y) {
        if (st[idx(x, y)] != 0) return;
        int top = 0;
        stack[top++] = idx(x, y);
        while (top > 0) {
            int i = stack[--top];
            if (st[i] != 0) continue;
            st[i] = 1;
            openCount++;
            if (adj[i] == 0 && mine[i] == 0) {
                int cx = i % W, cy = i / W;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = cx + dx, ny = cy + dy;
                        if (nx < 0 || ny < 0 || nx >= W || ny >= H) continue;
                        int ni = idx(nx, ny);
                        if (st[ni] == 0) stack[top++] = ni;
                    }
                }
            }
        }
    }

    private void hitMine(int x, int y) {
        lost = true;
        for (int i = 0; i < W * H; i++) {
            if (mine[i] == 1 && st[i] == 0) st[i] = 3;      // show every mine
            if (mine[i] == 0 && st[i] == 2) st[i] = 4;      // mark wrong flags
        }
        st[idx(x, y)] = 5;                                   // the one you hit
        if (sfx != null) sfx.play("hit", 0.7f);
    }

    private void checkWin() {
        if (openCount >= W * H - MINES) {
            won = true;
            int t = (int) time;
            if (best == 0 || t < best) best = t;
            if (sfx != null) sfx.play("pop", 0.7f);
        }
    }

    // ---- app contract ------------------------------------------------------------

    @Override public void handleInput(Input in, double[] m) {
        boolean rKey = in.consumePressed(GLFW.GLFW_KEY_R);     // R restarts anytime
        if (won || lost) {
            if (rKey || in.consumeMouseLeftPress()) restart();
            return;
        }
        if (rKey) { restart(); return; }
        boolean flagKey = in.consumePressed(GLFW.GLFW_KEY_F);
        boolean rightClick = in.consumeMouseRightPress();
        boolean leftClick = in.consumeMouseLeftPress();
        if (!leftClick && !rightClick && !flagKey) return;

        // cell under the mouse (layout matches render via gridX/gridY)
        float cs = cellSize();
        float gx = gridX(), gy = gridY();
        int cx = (int) ((float) (m[0] - gx) / cs);
        int cy = (int) ((float) (m[1] - gy) / cs);
        if (cx < 0 || cy < 0 || cx >= W || cy >= H) return;

        if (flagKey || rightClick) {
            int i = idx(cx, cy);
            if (st[i] == 0) { st[i] = 2; flags++; if (sfx != null) sfx.play("click", 0.4f); }
            else if (st[i] == 2) { st[i] = 0; flags--; if (sfx != null) sfx.play("click", 0.3f); }
            return;
        }
        // left click: reveal (the first click seeds the board safely)
        if (st[idx(cx, cy)] == 2) return;                   // never blow up a flag
        if (!started) placeMines(cx, cy);
        if (mine[idx(cx, cy)] == 1) { hitMine(cx, cy); return; }
        int before = openCount;
        reveal(cx, cy);
        if (openCount > before && sfx != null) sfx.play("pop", 0.3f);
        checkWin();
    }

    private void restart() {
        java.util.Arrays.fill(mine, 0);
        java.util.Arrays.fill(adj, 0);
        java.util.Arrays.fill(st, 0);
        started = false;
        won = false;
        lost = false;
        time = 0;
        flags = 0;
        openCount = 0;
    }

    @Override public void update(float dt) {
        if (!won && !lost && started) time += dt;
    }

    /** Cell size shared by input + render (kept in sync by design). */
    private float cellSize() {
        return Math.max(9f, Math.min((w - 8f) / W, (h - 26f) / H));
    }

    // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) ----

    public int qaState(int x, int y) { return st[idx(x, y)]; }
    public int qaOpenCount() { return openCount; }
    public int qaFlags() { return flags; }
    public boolean qaWon() { return won; }
    public boolean qaLost() { return lost; }
    /** QA: content-local rect {x, y, w, h} of cell (cx, cy) - identical to
     *  the layout handleInput + render both derive from cellSize(). */
    public float[] qaCellRect(int cx, int cy) {
        float cs = cellSize();
        return new float[] {gridX() + cx * cs, gridY() + cy * cs, cs, cs};
    }

    @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float ww, float hh) {
        w = ww; h = hh;
        Apps.panel(ui, x, y, w, h);
        float cs = cellSize();
        float gx = x + gridX();
        float gy = y + gridY();

        // header: mine counter + timer
        String mLeft = String.valueOf(MINES - flags);
        String clock = String.format("%03d", (int) time);
        ui.text(x + 6, y + 6, "MINES " + mLeft, 1f, 0.95f, 0.75f, 0.3f, 0.95f);
        String ts = "TIME " + clock;
        ui.text(x + w - 6 - ui.textWidth(ts, 1f), y + 6, ts, 1f, 0.5f, 0.8f, 0.95f, 0.95f);
        if (best > 0) {
            String bs = "best " + best + "s";
            ui.text(x + w / 2f - ui.textWidth(bs, 0.8f) / 2f, y + 7, bs, 0.8f, 0.6f, 0.75f, 0.6f, 0.9f);
        }

        float ins = cs >= 12f ? 1f : 0.5f;
        for (int cy = 0; cy < H; cy++) {
            for (int cx = 0; cx < W; cx++) {
                int i = idx(cx, cy);
                float px = gx + cx * cs, py = gy + cy * cs;
                boolean open = st[i] >= 1 && st[i] != 2 && st[i] != 4;
                if (open || (lost && st[i] != 2 && st[i] != 4)) {
                    // opened cells: flat sunken plate
                    ui.quad(px, py, cs, cs, 0.62f, 0.65f, 0.70f, 1);
                    ui.quad(px, py, cs, ins, 0.52f, 0.55f, 0.60f, 1);
                    ui.quad(px, py, ins, cs, 0.52f, 0.55f, 0.60f, 1);
                    int a = adj[i];
                    if (a > 0 && mine[i] == 0 && st[i] == 1) {
                        String s = String.valueOf(a);
                        float sc = cs >= 13f ? 1.1f : 0.9f;
                        float tw = ui.textWidth(s, sc);
                        float[] col = NUM_COLORS[a];
                        ui.text(px + (cs - tw) / 2f, py + cs / 2f - 4 * sc, s, sc,
                                col[0], col[1], col[2], 1);
                    }
                    if (mine[i] == 1) {
                        if (st[i] == 5) ui.quad(px, py, cs, cs, 0.85f, 0.25f, 0.2f, 1);
                        float mcx = px + cs / 2f, mcy = py + cs / 2f;
                        float mr = cs * 0.22f;
                        ui.quad(mcx - mr, mcy - mr, mr * 2, mr * 2, 0.08f, 0.08f, 0.1f, 1);
                        ui.quad(mcx - mr * 1.6f, mcy - 0.7f, mr * 3.2f, 1.4f, 0.08f, 0.08f, 0.1f, 1);
                        ui.quad(mcx - 0.7f, mcy - mr * 1.6f, 1.4f, mr * 3.2f, 0.08f, 0.08f, 0.1f, 1);
                        ui.quad(mcx - mr * 0.6f, mcy - mr * 0.7f, mr * 0.7f, mr * 0.7f, 0.7f, 0.72f, 0.8f, 1);
                    }
                } else {
                    // closed cell (and closed-flagged): raised bevel
                    ui.quad(px, py, cs, cs, 0.46f, 0.50f, 0.56f, 1);
                    ui.quad(px, py, cs, ins, 0.78f, 0.81f, 0.86f, 1);
                    ui.quad(px, py, ins, cs, 0.72f, 0.75f, 0.80f, 1);
                    ui.quad(px + cs - ins, py, ins, cs, 0.28f, 0.31f, 0.36f, 1);
                    ui.quad(px, py + cs - ins, cs, ins, 0.28f, 0.31f, 0.36f, 1);
                    if (st[i] == 2 || st[i] == 4) {
                        float fx = px + cs * 0.34f, fy = py + cs * 0.2f;
                        ui.quad(fx, fy, Math.max(1f, cs * 0.07f), cs * 0.62f, 0.12f, 0.1f, 0.1f, 1);
                        ui.quad(fx + cs * 0.07f, fy, cs * 0.34f, cs * 0.30f, 0.90f, 0.22f, 0.16f, 1);
                        ui.quad(fx - cs * 0.12f, py + cs * 0.8f, cs * 0.42f, Math.max(1f, cs * 0.08f),
                                0.15f, 0.13f, 0.12f, 1);
                        if (st[i] == 4) ui.quad(px + cs * 0.15f, py + cs * 0.15f, cs * 0.7f, cs * 0.7f,
                                0.95f, 0.3f, 0.2f, 0.55f);
                    }
                }
            }
        }

        if (won || lost) {
            ui.quad(gx, gy + cs * H / 2f - 15, cs * W, 30, 0, 0, 0, 0.75f);
            Apps.centerText(ui, gx + cs * W / 2f, gy + cs * H / 2f - 12,
                    won ? "CLEARED! " + (int) time + "s" : "BOOM!", 1.3f,
                    won ? 0.4f : 0.95f, won ? 0.95f : 0.4f, won ? 0.5f : 0.3f, 1);
            Apps.centerText(ui, gx + cs * W / 2f, gy + cs * H / 2f + 4,
                    "click or R to play again", 0.85f, 0.9f, 0.9f, 0.92f, 1);
        }
    }

    /** Classic minesweeper digit colors (indexed 1..8), pre-allocated. */
    private static final float[][] NUM_COLORS = {
            {0, 0, 0},
            {0.20f, 0.42f, 0.95f},   // 1
            {0.18f, 0.62f, 0.22f},   // 2
            {0.92f, 0.24f, 0.18f},   // 3
            {0.14f, 0.18f, 0.72f},   // 4
            {0.68f, 0.18f, 0.14f},   // 5
            {0.14f, 0.60f, 0.58f},   // 6
            {0.16f, 0.16f, 0.20f},   // 7
            {0.48f, 0.48f, 0.55f},   // 8
    };
}
