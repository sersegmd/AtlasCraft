package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;

import java.util.Random;

/**
 * BREAKOUT for MineOS - paddle + bouncing ball vs. a 4 x 8 brick wall.
 *
 * Left/right keys (or the mouse) steer the paddle; the ball bounces off
 * walls, the paddle (hit offset steers it) and destroys bricks. Four brick
 * rows score 100/75/50/25 from top to bottom. Three lives; clearing the
 * wall starts the next level with a slightly faster ball. R restarts from
 * level 1 with a fresh score. Best score is kept by MineOS per session.
 * All motion is seeded/deterministic (one Random, no Math.random()).
 */
public final class Breakout implements Apps.App {

    private static final int ROWS = 4, COLS = 8;
    private static final float[] BRICK_TINT = {
            0.86f, 0.26f, 0.20f,    // top row (worth the most)
            0.95f, 0.60f, 0.18f,
            0.95f, 0.85f, 0.28f,
            0.42f, 0.78f, 0.30f,
    };

    private final MiniCraft.Sfx sfx;
    private final Random rng;

    private final boolean[] alive = new boolean[ROWS * COLS];

    // court geometry (re-derived every frame; stored for update())
    private float w = 216f, h = 140f;

    // paddle + ball state in court units (0..w, 0..h)
    private float paddleX, ballX, ballY, vx, vy;
    private float baseSpeed = 95f;
    private boolean launched, over;
    private float serveT;

    // control snapshot filled by handleInput, consumed by update
    private boolean keyLeft, keyRight;
    private boolean mouseActive;                  // mouse steers only after it moved
    private float mouseX = -1, lastMouseX = -1;

    private int lives = 3, score, level = 1, best;
    private int bricksLeft;

    public Breakout(MiniCraft.Sfx sfx, long seed, int best) {
        this.sfx = sfx;
        this.rng = new Random(seed);
        this.best = best;
        resetAll();
    }

    @Override public String title() { return "Breakout"; }
    @Override public String badge() { return " L" + level + " " + score; }

    /** Best score reached this session (MineOS stores it between runs). */
    public int getBest() { return best; }

    /** MineOS notifies the real content size at open/maximize so paddle
     *  clamping + mouse steering use the true court from frame 1. */
    @Override public void onResize(float w, float h) {
        this.w = w; this.h = h;
    }

    // ---- QA accessors (headless: com.mineclone.qa.R3D drives these) ----
    public float qaPaddleX() { return paddleX; }
    public int qaScore() { return score; }
    public int qaLives() { return lives; }
    public int qaLevel() { return level; }
    public boolean qaOver() { return over; }
    public boolean qaLaunched() { return launched; }

    private void resetAll() {
        lives = 3;
        score = 0;
        level = 1;
        baseSpeed = 95f;
        over = false;
        buildWall();
        serve();
    }

    private void buildWall() {
        for (int i = 0; i < alive.length; i++) alive[i] = true;
        bricksLeft = ROWS * COLS;
    }

    /** Ball waits on the paddle for a moment, then launches at a random angle. */
    private void serve() {
        launched = false;
        serveT = 0.7f;
        paddleX = w / 2f;
        ballX = paddleX;
        ballY = h - 16f;
        float ang = (rng.nextFloat() * 0.6f - 0.3f) + (float) Math.PI / 2f;
        vx = (float) Math.cos(ang) * baseSpeed;
        vy = -(float) Math.sin(ang) * baseSpeed;
    }

    @Override public void handleInput(Input in, double[] m) {
        // held-key + mouse snapshot (MineOS feeds the focused window every frame)
        keyLeft = in.down[GLFW.GLFW_KEY_LEFT] || in.down[GLFW.GLFW_KEY_A] || in.down[GLFW.GLFW_KEY_Q];
        keyRight = in.down[GLFW.GLFW_KEY_RIGHT] || in.down[GLFW.GLFW_KEY_D];
        if (m != null && m.length >= 2) {
            mouseX = (float) m[0];
            if (lastMouseX < -90 || Math.abs(mouseX - lastMouseX) > 0.5f) {
                lastMouseX = mouseX;
                mouseActive = true;
            }
        }
        if (keyLeft || keyRight) mouseActive = false;   // keys win over the mouse
        if (over) {
            if (in.consumePressed(GLFW.GLFW_KEY_R) || in.consumeMouseLeftPress()) resetAll();
            return;
        }
        if (in.consumePressed(GLFW.GLFW_KEY_R)) { resetAll(); return; }
        if (!launched && (in.consumeMouseLeftPress() || in.consumePressed(GLFW.GLFW_KEY_SPACE))) {
            launched = true;
            if (sfx != null) sfx.play("click", 0.4f);
        }
    }

    @Override public void update(float dt) {
        if (over) return;
        // paddle: keys are primary; the mouse steers only while it is moving
        if (keyLeft) paddleX -= 150f * dt;
        if (keyRight) paddleX += 150f * dt;
        if (mouseActive && mouseX >= 0) {
            paddleX += (mouseX - paddleX) * Math.min(1f, 16f * dt);
        }
        float PW = paddleW();
        paddleX = Math.max(PW / 2f + 2, Math.min(w - PW / 2f - 2, paddleX));

        if (!launched) {
            serveT -= dt;
            ballX = paddleX;
            ballY = h - 16f;
            if (serveT <= 0) launched = true;
            return;
        }
        stepBall(dt, PW);
    }

    private float paddleW() { return Math.max(24f, Math.min(46f, w * 0.17f)); }

    private void stepBall(float dt, float PW) {
        ballX += vx * dt;
        ballY += vy * dt;

        // walls
        if (ballX < 3) { ballX = 3; vx = Math.abs(vx); wallSfx(); }
        if (ballX > w - 3) { ballX = w - 3; vx = -Math.abs(vx); wallSfx(); }
        if (ballY < 3) { ballY = 3; vy = Math.abs(vy); wallSfx(); }

        // paddle (only when the ball is moving down onto it)
        float py = h - 12f;
        if (vy > 0 && ballY >= py - 3f && ballY <= py + 5f
                && Math.abs(ballX - paddleX) <= PW / 2f + 3f) {
            ballY = py - 3f;
            float sp = Math.max(baseSpeed, (float) Math.sqrt(vx * vx + vy * vy)) * 1.03f;
            float off = (ballX - paddleX) / (PW / 2f);          // -1..1
            float ang = (float) Math.PI / 2f + off * 1.05f;      // up, tilted
            vx = (float) Math.cos(ang) * sp;
            vy = -(float) Math.abs((float) Math.sin(ang) * sp);
            if (sfx != null) sfx.play("click", 0.45f);
        }

        // brick collision: test the cell the ball center is inside
        int bx0 = (int) ((ballX - 8f) / brickW());
        int by0 = (int) ((ballY - 20f) / brickH());
        for (int ry = by0; ry <= by0 + 1; ry++) {
            for (int rx = bx0; rx <= bx0 + 1; rx++) {
                if (rx < 0 || ry < 0 || rx >= COLS || ry >= ROWS) continue;
                int i = ry * COLS + rx;
                if (!alive[i]) continue;
                float x0 = 8f + rx * brickW(), y0 = 20f + ry * brickH();
                if (ballX + 2.5f < x0 || ballX - 2.5f > x0 + brickW()
                        || ballY + 2.5f < y0 || ballY - 2.5f > y0 + brickH()) continue;
                alive[i] = false;
                bricksLeft--;
                score += (ROWS - ry) * 25;
                if (score > best) best = score;
                // reflect on the axis with the smaller penetration
                float cx = x0 + brickW() / 2f, cy = y0 + brickH() / 2f;
                float dx = (ballX - cx) / brickW(), dy = (ballY - cy) / brickH();
                if (Math.abs(dx) > Math.abs(dy)) vx = dx > 0 ? Math.abs(vx) : -Math.abs(vx);
                else vy = dy > 0 ? Math.abs(vy) : -Math.abs(vy);
                if (sfx != null) sfx.play("pop", 0.45f);
                if (bricksLeft <= 0) nextLevel();
                return;
            }
        }

        // missed the ball
        if (ballY > h + 6) {
            lives--;
            if (sfx != null) sfx.play("hit", 0.6f);
            if (lives <= 0) {
                over = true;
            } else {
                serve();
            }
        }
    }

    private void wallSfx() {
        if (sfx != null) sfx.play("stone", 0.25f);
    }

    private float brickW() { return (w - 16f) / COLS; }
    private float brickH() { return Math.max(5f, Math.min(9f, h * 0.055f)); }

    private void nextLevel() {
        level++;
        baseSpeed *= 1.14f;
        buildWall();
        serve();
        if (sfx != null) sfx.play("pop", 0.7f);
    }

    // ---- rendering ----------------------------------------------------------------

    @Override public void render(UiRenderer ui, TextureAtlas atlas, float x, float y, float ww, float hh) {
        w = ww; h = hh;
        Apps.panel(ui, x, y, w, h);
        // court
        ui.quad(x + 2, y + 2, w - 4, h - 4, 0.07f, 0.09f, 0.14f, 1);

        // header
        String hud = "SCORE " + score + "   LVL " + level + "   LIVES " + lives;
        Apps.centerText(ui, x + w / 2f, y + 5, hud, 1f, 0.85f, 0.88f, 0.92f, 0.95f);

        // bricks
        float bw = brickW() - 2f, bh = brickH() - 2f;
        for (int ry = 0; ry < ROWS; ry++) {
            for (int rx = 0; rx < COLS; rx++) {
                if (!alive[ry * COLS + rx]) continue;
                float px = x + 8f + rx * brickW() + 1f;
                float py = y + 20f + ry * brickH() + 1f;
                int c = ry * 3;
                ui.quad(px, py, bw, bh, BRICK_TINT[c], BRICK_TINT[c + 1], BRICK_TINT[c + 2], 1);
                ui.quad(px, py, bw, 1, 1, 1, 1, 0.25f);       // top highlight
            }
        }

        // paddle
        float PW = paddleW();
        float px0 = x + paddleX - PW / 2f, py0 = y + h - 12f;
        ui.quad(px0, py0, PW, 4, 0.30f, 0.62f, 0.95f, 1);
        ui.quad(px0, py0, 2, 4, 0.55f, 0.80f, 1f, 1);
        ui.quad(px0 + PW - 2, py0, 2, 4, 0.16f, 0.38f, 0.65f, 1);

        // ball (hidden while sitting on the paddle pre-launch? shown anyway)
        if (!over) {
            ui.quad(x + ballX - 2.5f, y + ballY - 2.5f, 5, 5, 0.98f, 0.96f, 0.85f, 1);
        }

        if (!launched && !over) {
            Apps.centerText(ui, x + w / 2f, y + h - 26, "click or SPACE to launch", 0.85f,
                    0.75f, 0.78f, 0.82f, 0.9f);
        }
        if (over) {
            ui.quad(x + 2, y + h / 2f - 22, w - 4, 44, 0, 0, 0, 0.75f);
            Apps.centerText(ui, x + w / 2f, y + h / 2f - 17, "GAME OVER", 1.4f, 0.95f, 0.4f, 0.35f, 1);
            Apps.centerText(ui, x + w / 2f, y + h / 2f - 1,
                    "score " + score + "   best " + best, 0.9f, 0.9f, 0.9f, 0.92f, 1);
            Apps.centerText(ui, x + w / 2f, y + h / 2f + 10, "click or R to play again", 0.8f,
                    0.85f, 0.85f, 0.88f, 1);
        }
    }
}
