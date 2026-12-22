package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/**
 * The three mini apps that ship with the in-game MineOS computer, besides
 * "Minecraft 2D": SNAKE, PONG and 2048. Each one is a self-contained little
 * game rendered with the shared UI primitives (batched colored quads + blocky
 * text), sized to whatever window MineOS gives them and driven by the same
 * input object the outer game uses.
 *
 * Shared contract (MineOS.App): handleInput receives the raw input plus the
 * mouse position in CONTENT-LOCAL coordinates; update(dt) steps the game;
 * render paints the whole content rect; onClose fires when the window closes
 * (high scores live in the session so they survive closing/reopening).
 */
public final class Apps {
    private Apps() {}

    /** One app instance. A new instance is created every time its window opens. */
    public interface App {
        String title();
        /** Called by MineOS when the window geometry is decided or changes
         *  (open / maximize / restore) so size-dependent INPUT math matches
         *  the layout from the very first frame, not only after the first
         *  render pass has run. Apps without size-dependent input ignore it. */
        default void onResize(float w, float h) {}
        void handleInput(Input in, double[] m);
        void update(float dt);
        void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h);
        default void onClose() {}
        default String badge() { return ""; }   // taskbar label suffix (e.g. score)
    }

    /** Small palette + drawing helpers shared by the apps. */
    static void panel(UiRenderer ui, float x, float y, float w, float h) {
        ui.quad(x, y, w, h, 0.02f, 0.02f, 0.03f, 1);
        ui.quad(x + 1, y + 1, w - 2, h - 2, 0.08f, 0.09f, 0.11f, 1);
    }

    static void centerText(UiRenderer ui, float cx, float y, String s,
                           float sc, float r, float g, float b, float a) {
        ui.text(cx - ui.textWidth(s, sc) / 2f, y, s, sc, r, g, b, a);
    }

    // ====================================================================
    // SNAKE
    // ====================================================================
    public static final class Snake implements App {
        private final MiniCraft.Sfx sfx;
        private int best;

        private static final int COLS = 24, ROWS = 16;
        private final Deque<int[]> body = new ArrayDeque<>();
        private int dirX = 1, dirY = 0, pendX = 1, pendY = 0;
        private int foodX, foodY;
        private float stepT, stepLen = 0.115f;
        private int score;
        private boolean over;
        private final Random rng = new Random(0xC0FFEE1234L);   // seeded: reproducible runs

        public Snake(MiniCraft.Sfx sfx, int best) { this.sfx = sfx; this.best = best; reset(); }

        private void reset() {
            body.clear();
            int cy = ROWS / 2;
            // head FIRST, body trailing BEHIND it (head x=4, tail x=1). The
            // old spawn built the deque the other way round: the head sat at
            // x=1 with the body AHEAD of it (x 2..4), so the initial
            // rightward crawl ran into its own neck and the game ended the
            // moment the first step fired unless the player instantly turned.
            for (int i = 1; i <= 4; i++) body.addFirst(new int[] {i, cy});
            dirX = 1; dirY = 0; pendX = 1; pendY = 0;
            stepT = 0; stepLen = 0.115f; score = 0; over = false;
            placeFood();
        }

        private void placeFood() {
            for (int tries = 0; tries < 400; tries++) {
                int fx = rng.nextInt(COLS), fy = rng.nextInt(ROWS);
                boolean hit = false;
                for (int[] p : body) if (p[0] == fx && p[1] == fy) { hit = true; break; }
                if (!hit) { foodX = fx; foodY = fy; return; }
            }
            foodX = -1; foodY = -1;   // board full (practically unreachable)
        }

        @Override public String title() { return "Snake"; }
        @Override public String badge() { return score > 0 ? " " + score : ""; }

        /** Best score reached this session (MineOS stores it between runs). */
        public int getBest() { return best; }

        // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) ----
        public int qaScore() { return score; }
        public int qaLength() { return body.size(); }
        public int[] qaHead() { int[] h = body.peekFirst(); return new int[] {h[0], h[1]}; }
        public boolean qaDead() { return over; }

        @Override public void handleInput(Input in, double[] m) {
            int nx = dirX, ny = dirY;
            if (in.consumePressed(GLFW.GLFW_KEY_LEFT) || in.consumePressed(GLFW.GLFW_KEY_A) || in.consumePressed(GLFW.GLFW_KEY_Q)) { nx = -1; ny = 0; }
            else if (in.consumePressed(GLFW.GLFW_KEY_RIGHT) || in.consumePressed(GLFW.GLFW_KEY_D)) { nx = 1; ny = 0; }
            else if (in.consumePressed(GLFW.GLFW_KEY_UP) || in.consumePressed(GLFW.GLFW_KEY_W) || in.consumePressed(GLFW.GLFW_KEY_Z)) { nx = 0; ny = -1; }
            else if (in.consumePressed(GLFW.GLFW_KEY_DOWN) || in.consumePressed(GLFW.GLFW_KEY_S)) { nx = 0; ny = 1; }
            // no instant 180-degree reversal into the body
            if ((nx != -dirX || ny != -dirY) && (nx != dirX || ny != dirY)) { pendX = nx; pendY = ny; }
            if (over && (in.consumePressed(GLFW.GLFW_KEY_R) || in.consumeMouseLeftPress())) reset();
        }

        @Override public void update(float dt) {
            if (over) return;
            stepT += dt;
            if (stepT < stepLen) return;
            stepT = 0;
            dirX = pendX; dirY = pendY;
            int[] head = body.peekFirst();
            int hx = head[0] + dirX, hy = head[1] + dirY;
            if (hx < 0 || hy < 0 || hx >= COLS || hy >= ROWS) { die(); return; }
            for (int[] p : body) {
                if (p != body.peekLast() && p[0] == hx && p[1] == hy) { die(); return; }
            }
            body.addFirst(new int[] {hx, hy});
            if (hx == foodX && hy == foodY) {
                score++;
                if (score > best) best = score;
                if (sfx != null) sfx.play("pop", 0.45f);
                if (stepLen > 0.055f) stepLen -= 0.0035f;
                placeFood();
            } else {
                body.pollLast();
            }
        }

        private void die() {
            over = true;
            if (sfx != null) sfx.play("hit", 0.6f);
        }

        @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h) {
            panel(ui, x, y, w, h);
            float cs = Math.max(4f, Math.min((w - 12) / COLS, (h - 26) / ROWS));
            float bw = cs * COLS, bh = cs * ROWS;
            float bx = x + (w - bw) / 2f, by = y + 18 + (h - 18 - bh) / 2f;

            centerText(ui, x + w / 2f, y + 5,
                    "SCORE " + score + "   BEST " + best, 1.0f, 0.85f, 0.88f, 0.92f, 0.95f);

            // playfield
            ui.quad(bx - 2, by - 2, bw + 4, bh + 4, 0.16f, 0.18f, 0.16f, 1);
            ui.quad(bx, by, bw, bh, 0.10f, 0.13f, 0.10f, 1);

            // apple
            if (foodX >= 0) {
                ui.quad(bx + foodX * cs + 1, by + foodY * cs + 1, cs - 2, cs - 2, 0.85f, 0.20f, 0.18f, 1);
                ui.quad(bx + foodX * cs + 1, by + foodY * cs + 1, cs - 2, 1, 0.95f, 0.45f, 0.35f, 1);
            }
            // snake body: bright head, two-tone segments
            boolean head = true;
            int i = 0;
            for (int[] p : body) {
                float gx = bx + p[0] * cs, gy = by + p[1] * cs;
                if (head) {
                    ui.quad(gx, gy, cs, cs, 0.30f, 0.85f, 0.35f, 1);
                    ui.quad(gx + cs * 0.25f, gy + cs * 0.30f, cs * 0.16f, cs * 0.16f, 0.05f, 0.05f, 0.08f, 1);
                    ui.quad(gx + cs * 0.60f, gy + cs * 0.30f, cs * 0.16f, cs * 0.16f, 0.05f, 0.05f, 0.08f, 1);
                    head = false;
                } else {
                    float shade = (i % 2 == 0) ? 0.28f : 0.24f;
                    ui.quad(gx, gy, cs - (cs > 5 ? 1 : 0), cs - (cs > 5 ? 1 : 0), shade, 0.62f, shade + 0.04f, 1);
                }
                i++;
            }
            if (over) {
                ui.quad(bx, by + bh / 2f - 14, bw, 28, 0, 0, 0, 0.72f);
                centerText(ui, bx + bw / 2f, by + bh / 2f - 11, "GAME OVER", 1.3f, 0.95f, 0.35f, 0.30f, 1);
                centerText(ui, bx + bw / 2f, by + bh / 2f + 3, "click or R to restart", 0.9f, 0.9f, 0.9f, 0.92f, 1);
            }
        }
    }

    // ====================================================================
    // PONG
    // ====================================================================
    public static final class Pong implements App {
        private final MiniCraft.Sfx sfx;
        private int best;   // wins tally for the session

        private float py, cy;          // paddle centers (y)
        private float ballX, ballY, vx, vy;
        private int ps, cs2;           // scores
        private boolean over, won;
        private float serveT = 0.6f;
        private float w = 200f, h = 140f;
        private boolean up, down;
        private float mouseY = -1;
        private boolean started;
        private final Random rng = new Random(0x70F1EEDL);   // seeded (determinism rule)

        public Pong(MiniCraft.Sfx sfx, int best) { this.sfx = sfx; this.best = best; }

        @Override public String title() { return "Pong"; }
        @Override public String badge() { return (ps + cs2) > 0 ? " " + ps + "-" + cs2 : ""; }

        /** Wins this session (MineOS stores the tally between runs). */
        public int getBest() { return best; }

        /** Same sizing the first render pass performs; MineOS calls it at
         *  open/maximize so the paddle answers keys + mouse from frame 1. */
        @Override public void onResize(float w, float h) {
            if (!started || Math.abs(w - this.w) > 1 || Math.abs(h - this.h) > 1) {
                this.w = w; this.h = h;
                started = true;
                py = h / 2f; cy = h / 2f;
                if (!over) serve(rng.nextBoolean() ? -1 : 1);
            }
        }

        // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) ----
        public boolean qaStarted() { return started; }
        public float qaPaddleY() { return py; }
        public int qaPlayerScore() { return ps; }
        public int qaCpuScore() { return cs2; }
        public boolean qaOver() { return over; }

        private void serve(int toward) {
            ballX = w / 2f; ballY = h / 2f;
            float ang = rng.nextFloat() * 0.9f - 0.45f;
            float sp = 105f;
            vx = toward * sp * (float) Math.cos(ang);
            vy = sp * (float) Math.sin(ang);
            serveT = 0.45f;
        }

        private void reset() {
            ps = 0; cs2 = 0; over = false;
            py = h / 2f; cy = h / 2f;
            serve(1);
        }

        @Override public void handleInput(Input in, double[] m) {
            up = in.down[GLFW.GLFW_KEY_W] || in.down[GLFW.GLFW_KEY_Z]
                    || in.down[GLFW.GLFW_KEY_UP];
            down = in.down[GLFW.GLFW_KEY_S] || in.down[GLFW.GLFW_KEY_DOWN];
            mouseY = (m != null && m.length >= 2) ? (float) m[1] : -1f;
            if (over && (in.consumeMouseLeftPress() || in.consumePressed(GLFW.GLFW_KEY_R))) reset();
        }

        @Override public void update(float dt) {
            if (!started) return;      // wait for the first render to size the court
            step(dt, up, down, mouseY);
        }

        /** Movement flags + mouse control are wired by MineOS each frame. */
        public void step(float dt, boolean up, boolean down, float mouseY) {
            if (over) return;
            float PH = 30f;
            if (up) py -= 120 * dt;
            if (down) py += 120 * dt;
            if (mouseY >= 0) py += (mouseY - py) * Math.min(1f, 14 * dt);
            py = Math.max(PH / 2f + 2, Math.min(h - PH / 2f - 2, py));

            // simple tracked AI with a speed cap so it is beatable
            float aiSp = 62f + 8f * (ps + cs2);
            float target = serveT > 0 ? h / 2f : ballY;
            float d = target - cy;
            cy += Math.max(-aiSp * dt, Math.min(aiSp * dt, d));
            cy = Math.max(PH / 2f + 2, Math.min(h - PH / 2f - 2, cy));

            if (serveT > 0) { serveT -= dt; return; }

            ballX += vx * dt;
            ballY += vy * dt;
            if (ballY < 3) { ballY = 3; vy = Math.abs(vy); }
            if (ballY > h - 3) { ballY = h - 3; vy = -Math.abs(vy); }

            // paddles
            float PX = 14f;
            if (vx < 0 && ballX < PX + 5 && ballX > PX - 3
                    && Math.abs(ballY - py) < PH / 2f + 3) {
                vx = -vx * 1.07f;
                vy += (ballY - py) * 3.2f;
                vx = Math.min(Math.max(vx, -260f), 260f);
                if (sfx != null) sfx.play("click", 0.4f);
            }
            if (vx > 0 && ballX > w - PX - 5 && ballX < w - PX + 3
                    && Math.abs(ballY - cy) < PH / 2f + 3) {
                vx = -vx * 1.07f;
                vy += (ballY - cy) * 3.2f;
                vx = Math.min(Math.max(vx, -260f), 260f);
                if (sfx != null) sfx.play("click", 0.4f);
            }
            if (ballX < -4) { cs2++; point(1); }
            else if (ballX > w + 4) { ps++; point(-1); }
        }

        private void point(int toward) {
            if (sfx != null) sfx.play(toward > 0 ? "hit" : "pop", 0.6f);
            if (ps >= 7 || cs2 >= 7) {
                over = true;
                won = ps >= 7;
                if (won) best++;
            } else {
                serve(toward);
            }
        }

        @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h) {
            panel(ui, x, y, w, h);
            if (!started || Math.abs(w - this.w) > 1 || Math.abs(h - this.h) > 1) {
                this.w = w; this.h = h;
                started = true;
                py = h / 2f; cy = h / 2f;
                if (!over) serve(rng.nextBoolean() ? -1 : 1);
            }
            // court
            ui.quad(x + 2, y + 2, w - 4, h - 4, 0.05f, 0.07f, 0.10f, 1);
            for (float yy = y + 4; yy < y + h - 6; yy += 10) {
                ui.quad(x + w / 2f - 1, yy, 2, 5, 0.35f, 0.38f, 0.42f, 0.8f);
            }
            float PH = 30f, PW = 5f;
            ui.quad(x + 12, py - PH / 2f, PW, PH, 0.35f, 0.85f, 0.45f, 1);
            ui.quad(x + w - 17, cy - PH / 2f, PW, PH, 0.85f, 0.40f, 0.35f, 1);
            if (!over) ui.quad(x + ballX - 2.5f, ballY - 2.5f, 5, 5, 0.98f, 0.95f, 0.75f, 1);
            centerText(ui, x + w * 0.25f, y + 6, String.valueOf(ps), 1.2f, 0.6f, 0.95f, 0.7f, 0.9f);
            centerText(ui, x + w * 0.75f, y + 6, String.valueOf(cs2), 1.2f, 0.95f, 0.6f, 0.55f, 0.9f);
            if (over) {
                ui.quad(x + 2, y + h / 2f - 20, w - 4, 40, 0, 0, 0, 0.72f);
                centerText(ui, x + w / 2f, y + h / 2f - 15, won ? "YOU WIN!" : "PC WINS", 1.4f,
                        won ? 0.5f : 0.95f, won ? 0.95f : 0.4f, won ? 0.6f : 0.35f, 1);
                centerText(ui, x + w / 2f, y + h / 2f + 4, "wins this session: " + best, 0.85f, 0.9f, 0.9f, 0.92f, 1);
                centerText(ui, x + w / 2f, y + h / 2f + 14, "click or R to play again", 0.8f, 0.85f, 0.85f, 0.88f, 1);
            }
        }
    }

    // ====================================================================
    // NOTEPAD
    // ====================================================================
    public static final class Notepad implements App {
        private final StringBuilder text = new StringBuilder("AtlasOS notepad\n- type anything\n");
        private int lines = 3;

        @Override public String title() { return "Notepad"; }
        @Override public String badge() { return ""; }

        /** QA: the current buffer (headless typing assertions). */
        public String qaText() { return text.toString(); }

        @Override public void handleInput(Input in, double[] m) {
            String chars = in.drainChars();
            for (int i = 0; i < chars.length(); i++) {
                char c = chars.charAt(i);
                if (c == '\n' || c == '\r') {
                    text.append('\n');
                    lines++;
                } else if (c >= 32 && c < 127) {
                    text.append(c);
                }
            }
            if (in.consumePressed(GLFW.GLFW_KEY_BACKSPACE) && text.length() > 0) {
                text.setLength(text.length() - 1);
            }
            if (in.consumePressed(GLFW.GLFW_KEY_ENTER) || in.consumePressed(GLFW.GLFW_KEY_KP_ENTER)) {
                text.append('\n');
                lines++;
            }
            if (lines > 200) {   // keep it tiny forever
                int cut = text.indexOf("\n");
                if (cut >= 0) { text.delete(0, cut + 1); lines--; }
            }
        }

        @Override public void update(float dt) { }

        @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h) {
            panel(ui, x, y, w, h);
            // paper
            ui.quad(x + 3, y + 3, w - 6, h - 6, 0.92f, 0.92f, 0.88f, 1);
            ui.quad(x + 3, y + 3, 9, h - 6, 0.85f, 0.60f, 0.55f, 0.8f);
            // show the last lines that fit
            String[] arr = text.toString().split("\n", -1);
            int rowH = 9;
            int maxRows = Math.max(1, (int) ((h - 14) / rowH));
            int start = Math.max(0, arr.length - maxRows);
            for (int i = start; i < arr.length; i++) {
                String line = arr[i];
                float sc = 0.9f;
                while (ui.textWidth(line, sc) > w - 20 && sc > 0.5f) sc -= 0.05f;
                ui.text(x + 15, y + 6 + (i - start) * rowH, line, sc, 0.12f, 0.12f, 0.14f, 0.95f);
            }
            boolean caret = (System.currentTimeMillis() / 500) % 2 == 0;
            if (caret) {
                int last = arr.length - 1;
                float lw = ui.textWidth(arr[last], 0.9f);
                ui.quad(x + 15 + lw, y + 6 + (last - start) * rowH, 4, 7, 0.1f, 0.1f, 0.1f, 0.8f);
            }
        }
    }

    // ====================================================================
    // 2048
    // ====================================================================
    public static final class Gap implements App {
        private final MiniCraft.Sfx sfx;
        private int best;
        private final int[][] t = new int[4][4];
        private int score;
        private boolean over, moved;
        private float slideT;   // tiny spawn animation
        private final Random rng = new Random(0x2048DEEDL);   // seeded (determinism rule)

        public Gap(MiniCraft.Sfx sfx, int best) { this.sfx = sfx; this.best = best; spawn(); spawn(); }

        private void spawn() {
            for (int tries = 0; tries < 200; tries++) {
                int cx = rng.nextInt(4), cy = rng.nextInt(4);
                if (t[cy][cx] == 0) { t[cy][cx] = rng.nextInt(10) < 9 ? 2 : 4; slideT = 0.12f; return; }
            }
        }

        private boolean canMove() {
            for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
                if (t[y][x] == 0) return true;
                if (x < 3 && t[y][x] == t[y][x + 1]) return true;
                if (y < 3 && t[y][x] == t[y + 1][x]) return true;
            }
            return false;
        }

        /** Rotates the board 90deg clockwise n times, merges left, restores. */
        private void step(int dir) {
            int rot = switch (dir) { case 0 -> 0; case 1 -> 2; case 2 -> 3; default -> 1; }; // 0=left 1=right 2=up 3=down
            int[][] b = copy();
            for (int r = 0; r < rot; r++) b = rotate(b);
            moved = false;
            int gained = 0;
            for (int y = 0; y < 4; y++) {
                int[] row = new int[4];
                int n = 0;
                for (int x = 0; x < 4; x++) if (b[y][x] > 0) row[n++] = b[y][x];
                int[] out = new int[4];
                int m = 0;
                for (int i = 0; i < n; i++) {
                    if (i + 1 < n && row[i] == row[i + 1]) {
                        out[m++] = row[i] * 2;
                        gained += row[i] * 2;
                        i++;
                    } else {
                        out[m++] = row[i];
                    }
                }
                for (int x = 0; x < 4; x++) {
                    if (b[y][x] != out[x]) moved = true;
                    b[y][x] = out[x];
                }
            }
            for (int r = 0; r < (4 - rot) % 4; r++) b = rotate(b);
            for (int y = 0; y < 4; y++) System.arraycopy(b[y], 0, t[y], 0, 4);
            if (moved) {
                score += gained;
                if (score > best) best = score;
                if (gained > 0 && sfx != null) sfx.play("pop", 0.4f);
                spawn();
                if (!canMove()) {
                    over = true;
                    if (sfx != null) sfx.play("hit", 0.6f);
                }
            }
        }

        private int[][] copy() {
            int[][] b = new int[4][4];
            for (int y = 0; y < 4; y++) System.arraycopy(t[y], 0, b[y], 0, 4);
            return b;
 }

        private static int[][] rotate(int[][] b) {
            int[][] r = new int[4][4];
            for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) r[x][3 - y] = b[y][x];
            return r;
        }

        @Override public String title() { return "2048"; }
        @Override public String badge() { return score > 0 ? " " + score : ""; }

        /** Best score reached this session (MineOS stores it between runs). */
        public int getBest() { return best; }

        // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) ----
        public int qaScore() { return score; }
        public int qaTile(int x, int y) { return t[y][x]; }
        public void qaSetTile(int x, int y, int v) { t[y][x] = v; }
        public boolean qaOver() { return over; }

        @Override public void handleInput(Input in, double[] m) {
            if (over) {
                if (in.consumePressed(GLFW.GLFW_KEY_R) || in.consumeMouseLeftPress()) restart();
                return;
            }
            if (in.consumePressed(GLFW.GLFW_KEY_LEFT) || in.consumePressed(GLFW.GLFW_KEY_A) || in.consumePressed(GLFW.GLFW_KEY_Q)) step(0);
            else if (in.consumePressed(GLFW.GLFW_KEY_RIGHT) || in.consumePressed(GLFW.GLFW_KEY_D)) step(1);
            else if (in.consumePressed(GLFW.GLFW_KEY_UP) || in.consumePressed(GLFW.GLFW_KEY_W) || in.consumePressed(GLFW.GLFW_KEY_Z)) step(2);
            else if (in.consumePressed(GLFW.GLFW_KEY_DOWN) || in.consumePressed(GLFW.GLFW_KEY_S)) step(3);
        }

        private void restart() {
            for (int y = 0; y < 4; y++) java.util.Arrays.fill(t[y], 0);
            score = 0; over = false;
            spawn(); spawn();
        }

        @Override public void update(float dt) {
            if (slideT > 0) slideT -= dt;
        }

        private static float[] tileColor(int v) {
            return switch (v) {
                case 0 -> new float[] {0.16f, 0.15f, 0.14f};
                case 2 -> new float[] {0.93f, 0.89f, 0.82f};
                case 4 -> new float[] {0.96f, 0.87f, 0.70f};
                case 8 -> new float[] {0.95f, 0.69f, 0.45f};
                case 16 -> new float[] {0.95f, 0.56f, 0.35f};
                case 32 -> new float[] {0.95f, 0.44f, 0.32f};
                case 64 -> new float[] {0.95f, 0.30f, 0.24f};
                case 128 -> new float[] {0.93f, 0.75f, 0.30f};
                case 256 -> new float[] {0.93f, 0.69f, 0.22f};
                case 512 -> new float[] {0.93f, 0.62f, 0.16f};
                case 1024 -> new float[] {0.90f, 0.53f, 0.12f};
                default -> new float[] {0.85f, 0.44f, 0.08f};
            };
        }

        @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float w, float h) {
            panel(ui, x, y, w, h);
            float cs = Math.max(10f, Math.min((w - 16) / 4f, (h - 40) / 4f));
            float bw = cs * 4 + 10, bx = x + (w - bw) / 2f;
            float by = y + 26;

            ui.text(x + 6, y + 6, "SCORE " + score, 1.0f, 0.9f, 0.9f, 0.92f, 0.95f);
            String bs = "BEST " + best;
            ui.text(x + w - 6 - ui.textWidth(bs, 1.0f), y + 6, bs, 1.0f, 0.7f, 0.85f, 0.9f, 0.95f);

            ui.quad(bx - 3, by - 3, bw + 6, bw + 6, 0.55f, 0.50f, 0.44f, 1);
            for (int gy = 0; gy < 4; gy++) {
                for (int gx = 0; gx < 4; gx++) {
                    float cx = bx + gx * (cs + 2), cy = by + gy * (cs + 2);
                    int v = t[gy][gx];
                    float[] c = tileColor(v);
                    float shrink = slideT > 0 ? 1f + slideT * 0.4f : 1f;
                    float sw = cs * shrink;
                    float ox = cx + (cs - sw) / 2f, oy = cy + (cs - sw) / 2f;
                    ui.quad(ox, oy, sw, sw, c[0], c[1], c[2], 1);
                    if (v > 0) {
                        String s = String.valueOf(v);
                        float sc = s.length() <= 2 ? 1.5f : (s.length() == 3 ? 1.1f : 0.9f);
                        float tw = ui.textWidth(s, sc);
                        float ty = cy + cs / 2f - 4 * sc;
                        ui.text(cx + (cs - tw) / 2f + 1, ty + 1, s, sc,
                                v >= 8 ? 0.2f : 0.35f, v >= 8 ? 0.18f : 0.32f, v >= 8 ? 0.15f : 0.28f, 0.9f);
                        ui.text(cx + (cs - tw) / 2f, ty, s, sc,
                                v >= 8 ? 0.98f : 0.30f, v >= 8 ? 0.95f : 0.28f, v >= 8 ? 0.88f : 0.26f, 1f);
                    }
                }
            }
            if (over) {
                ui.quad(bx - 3, by + bw / 2f - 18, bw + 6, 36, 0.95f, 0.9f, 0.85f, 0.85f);
                centerText(ui, bx + bw / 2f, by + bw / 2f - 12, "GAME OVER", 1.3f, 0.45f, 0.25f, 0.15f, 1);
                centerText(ui, bx + bw / 2f, by + bw / 2f + 4, "click or R to restart", 0.85f, 0.35f, 0.28f, 0.22f, 1);
            }
        }
    }
}
