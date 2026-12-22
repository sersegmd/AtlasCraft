package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

/**
 * MineOS 0.1 - a Windows-style little "operating system" that boots on the
 * Computer block's screen.
 *
 * Desktop layer: procedural blue-gradient wallpaper with a subtle pattern,
 * an icon grid with labels, a bottom taskbar (Start button + grouped start
 * menu "Games / System", buttons for every open window - click focuses or
 * restores, clicking the focused one minimizes it - and a tray clock).
 *
 * Window manager: multiple simultaneous windows, draggable dark title bars
 * with minimize / maximize / close buttons, click-to-focus z-order and
 * clip-to-window drawing (per-window GL scissor). The focused window gets
 * the input and the update tick every frame; every other window is paused.
 *
 * Shipped apps: "Minecraft 2D" (the persistent {@link MiniCraft} session for
 * this computer), Snake, Pong, 2048, Notepad, Minesweeper, Breakout and
 * Tetris. MineOS is cached per computer block by Game, so window layout,
 * high scores and the mini Minecraft world all survive closing and
 * re-opening the monitor.
 *
 * The OS fills the whole monitor tube area Game passes in; mouse coordinates
 * are converted internally from global GUI units. ESC closes the focused
 * window, then the start menu, then requests shutdown (Game closes the
 * computer and returns to play).
 */
public final class MineOS {

    /** Sound hook wired by Game (kept decoupled from SoundManager). */
    public MiniCraft.Sfx sfx;
    /** In-game clock text supplier wired by Game ("08:24"). */
    public interface Clock { String now(); }
    public Clock clock;
    /** Set when the user clicks Shut Down (or ESCs out of an empty desktop). */
    public boolean shutdownRequested;

    private static final int TB = 13;          // taskbar height
    private static final int TBH = 11;         // window title bar height
    /** Desktop icon hit box - the draw pass highlights exactly this rect,
     *  so art, hover and hit-test can never drift apart. */
    private static final int ICON_W = 44, ICON_H = 40;
    private static final float BOOT_LEN = 1.15f;

    // Win10/11-ish theme (rgb 0..1): dark chrome, light content, blue accent
    private static final float ACC_R = 0.00f, ACC_G = 0.47f, ACC_B = 0.83f;  // #0078d4
    private static final float TITLE_R = 0.16f, TITLE_G = 0.16f, TITLE_B = 0.19f; // #2b2b33-ish
    private static final float TITLE_OFF = 0.11f;                            // unfocused title bar

    private float sx, sy, sw, sh;              // monitor tube rect (global GUI)
    private float bootT;
    private boolean booted;

    private final MiniCraft mc;                // "Minecraft 2D" session (persistent)
    private final long seed;                   // per-computer seed (also seeds new games)

    // ---- window manager state -------------------------------------------------
    private static final class Win {
        final Apps.App app;
        float x, y, w, h;
        boolean minimized;
        boolean maximized;
        float saveX, saveY, saveW, saveH;
        Win(Apps.App app, float x, float y, float w, float h) {
            this.app = app; this.x = x; this.y = y; this.w = w; this.h = h;
        }
    }
    private final List<Win> wins = new ArrayList<>();   // bottom -> top; last = focused
    private int snakeBest, pongWins, gapBest, msBest, brBest, tetrisBest;

    private boolean startOpen;
    private boolean dragging;
    private float dragOffX, dragOffY;
    /** Scratch mouse position in OS-local coordinates (no per-frame allocs). */
    private final double[] localM = new double[] {-100, -100};
    /** Scratch app-content-local mouse handed to the focused app. */
    private final double[] appM = new double[2];

    public MineOS(long seed) {
        this.seed = seed;
        mc = new MiniCraft(seed);
    }

    /** The persistent mini Minecraft session (Game wires its sfx hook). */
    public MiniCraft minecraft() { return mc; }

    /** QA/testing hook: the stored session best for an app title ("Tetris"). */
    public int sessionBest(String app) {
        return switch (app) {
            case "Minecraft 2D" -> 0;
            case "Snake" -> snakeBest;
            case "Pong" -> pongWins;
            case "2048" -> gapBest;
            case "Minesweeper" -> msBest;
            case "Breakout" -> brBest;
            case "Tetris" -> tetrisBest;
            default -> -1;
        };
    }

    private float deskH() { return sh - TB; }

    // ---- session lifecycle ----------------------------------------------------

    /** Called by Game every frame the monitor is open. Global GUI mouse. */
    public void handleInput(Input in, double[] gm) {
        localM[0] = gm[0] - sx;
        localM[1] = gm[1] - sy;
        double[] m = localM;
        if (!booted) {
            if (bootT >= BOOT_LEN || in.consumeMouseLeftPress() || in.consumePressed(GLFW.GLFW_KEY_SPACE)) {
                booted = true;
                if (sfx != null) sfx.play("pop", 0.5f);
            }
            in.clearTransient();
            return;
        }

        // ESC: close window -> close start menu -> shut the computer down
        if (in.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            if (!wins.isEmpty()) {
                closeWin(wins.size() - 1);
            } else if (startOpen) {
                startOpen = false;
            } else {
                shutdownRequested = true;
            }
            in.clearTransient();
            return;
        }

        // dragging: while the button is held the focused window follows
        if (dragging) {
            if (in.mouseLeft) {
                Win wn = focusedWin();
                if (wn != null && !wn.maximized) {
                    wn.x = clamp((float) (m[0] - dragOffX), -wn.w + 40, sw - 30);
                    wn.y = clamp((float) (m[1] + TBH - dragOffY), 0, deskH() - TBH);
                }
                in.clearTransient();
                return;
            }
            dragging = false;
        }

        // start menu owns the whole screen while open (click outside closes it)
        if (startOpen && handleStartMenu(in, m)) { in.clearTransient(); return; }

        // focused window: title bar buttons, then continuous app feed
        Win f = focusedWin();
        if (f != null) {
            boolean overContent = inRect(f.x, f.y, f.w, f.h, m);
            if (overContent) {
                // content is hovered: clicks land inside the app itself, so the
                // app consumes them (title-bar buttons sit OUTSIDE this rect)
                feedApp(f, in, m);
                in.clearTransient();
                return;
            }
            if (in.consumeMouseLeftPress()) {
                // the taskbar is always live: Start and the window buttons
                // (focus / restore / minimize) must also work while a window
                // is focused - the old code never reached them from here
                if (taskbarClick(m)) { in.clearTransient(); return; }
                // title bar buttons: [_] [+] [X]
                if (inRect(f.x + f.w - 27, f.y - TBH + 1, 8, TBH - 2, m)) {
                    f.minimized = true;
                    if (sfx != null) sfx.play("click", 0.3f);
                    in.clearTransient();
                    return;
                }
                if (inRect(f.x + f.w - 18, f.y - TBH + 1, 8, TBH - 2, m)) {
                    toggleMax(f);
                    in.clearTransient();
                    return;
                }
                if (inRect(f.x + f.w - 9, f.y - TBH + 1, 8, TBH - 2, m)) {
                    closeWin(wins.indexOf(f));
                    in.clearTransient();
                    return;
                }
                // title bar strip: start dragging
                if (m[0] >= f.x - 1 && m[0] < f.x + f.w && m[1] >= f.y - TBH && m[1] < f.y) {
                    beginDrag(f, m);
                    in.clearTransient();
                    return;
                }
                // click-away on a lower window: focus it (click consumed here,
                // so the newly focused app must not see this press)
                boolean hitLower = false;
                for (int i = wins.size() - 2; i >= 0; i--) {
                    Win wn = wins.get(i);
                    if (wn.minimized) continue;
                    if (hitWindow(wn, m)) {
                        focus(i);
                        if (m[1] < wn.y && m[1] >= wn.y - TBH) beginDrag(wn, m);
                        if (sfx != null) sfx.play("click", 0.2f);
                        hitLower = true;
                        break;
                    }
                }
                // a click that hit no window and no chrome falls through to
                // the desktop icons (Windows-style: icons stay clickable
                // behind open windows)
                if (!hitLower) iconClick(m);
                in.clearTransient();
                return;
            }
            // no click and outside the content: keys-only feed so paddle /
            // movement controls keep working (click transients stripped)
            stripClicks(in);
            feedApp(f, in, m);
            in.clearTransient();
            return;
        }

        // no focused window: clicks reach lower windows / taskbar / icons.
        // The press is consumed EXACTLY ONCE here and then routed. The old
        // code consumed it in the window loop and the taskbar / icon handlers
        // re-consumed (and got nothing), so a fresh desktop was completely
        // click-dead: no icon opened, Start did nothing - the reported
        // "can't enter any game and can't press any button".
        if (in.consumeMouseLeftPress()) {
            for (int i = wins.size() - 1; i >= 0; i--) {
                Win wn = wins.get(i);
                if (wn.minimized) continue;
                if (hitWindow(wn, m)) {
                    focus(i);
                    if (m[1] < wn.y && m[1] >= wn.y - TBH) beginDrag(wn, m);
                    if (sfx != null) sfx.play("click", 0.2f);
                    in.clearTransient();
                    return;
                }
            }
            if (taskbarClick(m)) { in.clearTransient(); return; }
            iconClick(m);
        }
        in.clearTransient();
    }

    /** Strips click transients so a background feed can't act on clicks. */
    private static void stripClicks(Input in) {
        in.consumeMouseLeftPress();
        in.consumeMouseRightPress();
    }

    /** Hands the input to a window's app with content-local mouse coords. */
    private void feedApp(Win wn, Input in, double[] m) {
        appM[0] = m[0] + ox - wn.x;
        appM[1] = m[1] + oy - wn.y;
        wn.app.handleInput(in, appM);
    }

    /** Topmost non-minimized window (the focused one), or null. */
    private Win focusedWin() {
        for (int i = wins.size() - 1; i >= 0; i--) {
            if (!wins.get(i).minimized) return wins.get(i);
        }
        return null;
    }

    /** True while an app window owns the screen: the OS gets the keyboard,
     *  so Game must not steal keys (typing 'e' in Notepad must not exit the
     *  monitor - ESC or the X button are the ways out from inside an app). */
    public boolean appHasFocus() {
        return focusedWin() != null;
    }

    /** Advances only the focused app (unfocused windows are paused). */
    public void update(float dt) {
        if (!booted) {
            bootT += dt;
            if (bootT >= BOOT_LEN) { booted = true; if (sfx != null) sfx.play("pop", 0.5f); }
            return;
        }
        Win f = focusedWin();
        if (f != null) f.app.update(dt);
    }

    // ---- hit helpers -----------------------------------------------------------

    private boolean inRect(float x, float y, float w, float h, double[] m) {
        return m[0] >= x && m[0] < x + w && m[1] >= y && m[1] < y + h;
    }

    private boolean hitWindow(Win wn, double[] m) {
        return m[0] >= wn.x - 1 && m[0] < wn.x + wn.w + 1
                && m[1] >= wn.y - TBH && m[1] < wn.y + wn.h + 1;
    }

    private void focus(int i) {
        if (i < 0 || i >= wins.size()) return;
        Win wn = wins.remove(i);
        wins.add(wn);                      // to top
    }

    private void beginDrag(Win wn, double[] m) {
        dragging = true;
        dragOffX = (float) (m[0] - wn.x);
        dragOffY = (float) (m[1] - (wn.y - TBH));
    }

    // ---- window management ------------------------------------------------------

    private void toggleMax(Win wn) {
        wn.maximized = !wn.maximized;
        if (wn.maximized) {
            wn.saveX = wn.x; wn.saveY = wn.y; wn.saveW = wn.w; wn.saveH = wn.h;
            wn.x = 0; wn.y = TBH; wn.w = sw; wn.h = deskH() - TBH;
        } else {
            wn.x = wn.saveX; wn.y = wn.saveY; wn.w = wn.saveW; wn.h = wn.saveH;
        }
        wn.app.onResize(wn.w, wn.h);       // keep app-side layout math in sync
        if (sfx != null) sfx.play("click", 0.35f);
    }

    private void closeWin(int i) {
        if (i < 0 || i >= wins.size()) return;
        Apps.App a = wins.get(i).app;
        a.onClose();
        // remember session bests so closing a game keeps its record
        if (a instanceof Apps.Snake s) snakeBest = Math.max(snakeBest, s.getBest());
        if (a instanceof Apps.Pong p) pongWins = Math.max(pongWins, p.getBest());
        if (a instanceof Apps.Gap g) gapBest = Math.max(gapBest, g.getBest());
        if (a instanceof Minesweeper ms) {
            int b = ms.getBest();
            if (b > 0 && (msBest == 0 || b < msBest)) msBest = b;
        }
        if (a instanceof Breakout bk) brBest = Math.max(brBest, bk.getBest());
        if (a instanceof Tetris t) tetrisBest = Math.max(tetrisBest, t.getBest());
        wins.remove(i);
        dragging = false;
        if (sfx != null) sfx.play("click", 0.3f);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(hi, v);
    }

    // ---- app registry -------------------------------------------------------------

    /** App ids: 0 MC2D, 1 Snake, 2 Pong, 3 2048, 4 Notepad, 5 Minesweeper,
     *  6 Breakout, 7 Tetris. */
    private static final String[] APP_NAMES = {
            "Minecraft 2D", "Snake", "Pong", "2048", "Notepad", "Minesweeper", "Breakout",
            "Tetris"};
    /** Short desktop labels (long names would clip at the tube edge). */
    private static final String[] ICON_LABELS = {
            "MC 2D", "Snake", "Pong", "2048", "Notes", "Mines", "Brkout", "Tetris"};
    private static final float[] APP_W = {240, 208, 216, 196, 190, 150, 216, 150};
    private static final float[] APP_H = {150, 158, 152, 168, 140, 170, 140, 210};

    /** Start-menu rows: -1 = "GAMES" header, -2 = "SYSTEM" header,
     *  -3 = separator, -4 = Shut Down, >=0 = app id. */
    private static final int[] MENU_ROWS = {-1, 0, 1, 2, 3, 5, 6, 7, -2, 4, -3, -4};
    private static final int MENU_HDR_H = 9, MENU_ITEM_H = 14, MENU_SEP_H = 3;
    /** Row heights in menu order. */
    private static int rowH(int row) {
        if (row == -1 || row == -2) return MENU_HDR_H;
        if (row == -3) return MENU_SEP_H;
        return MENU_ITEM_H;
    }
    /** Menu height: top pad + title row + every menu row + bottom pad.
     *  Derived from MENU_ROWS so adding an app reflows automatically. */
    private static final int MENU_H = computeMenuH();
    private static int computeMenuH() {
        int h = 12;                       // title pad
        for (int r = 0; r < MENU_ROWS.length; r++) h += rowH(MENU_ROWS[r]);
        return h + 4;                     // bottom pad
    }

    // ---- taskbar + start menu ---------------------------------------------------

    /** Taskbar click routing (the press has already been consumed by the
     *  caller). Returns true when a taskbar control was hit: the Start
     *  button toggles the start menu, a window button focuses / restores,
     *  and clicking the focused window's button minimizes it (Windows
     *  style). Runs no matter which window is focused - the strip is always
     *  clickable, exactly like the render pass always draws it. */
    private boolean taskbarClick(double[] m) {
        if (m[1] < sh - TB) return false;              // not over the strip
        // start button
        if (inRect(1, sh - TB + 1, 40, TB - 2, m)) {
            startOpen = !startOpen;
            if (sfx != null) sfx.play("click", 0.4f);
            return true;
        }
        // open window buttons: click = focus / restore, focused = minimize
        float bx = 44;
        float clockW = uiTextW(trayText(), 0.9f) + 10;
        for (Win wn : wins) {
            float bw = taskbarButtonWidth(wn);
            if (bx + bw > sw - clockW - 2) break;          // tray wins the space
            if (inRect(bx, sh - TB + 1, bw, TB - 2, m)) {
                if (wn.minimized) {
                    wn.minimized = false;                  // restore
                    focus(wins.indexOf(wn));
                } else if (wn == focusedWin()) {
                    wn.minimized = true;                   // Windows-style minimize
                } else {
                    focus(wins.indexOf(wn));
                }
                if (sfx != null) sfx.play("click", 0.35f);
                return true;
            }
            bx += bw + 2;
        }
        // tray clock is not clickable; empty strip space falls through
        return false;
    }

    /** One shared source for the taskbar window-button width (the input
     *  hit-test and the render pass must agree or buttons go dead). */
    private static float taskbarButtonWidth(Win wn) {
        return Math.min(64, 10 + uiTextW(wn.app.title() + wn.app.badge(), 0.9f));
    }

    /** Tray text: live clock when wired by Game, else a fixed noon time. */
    private String trayText() {
        return clock != null ? clock.now() : "12:00";
    }

    /** Returns true when the click was consumed by the menu. */
    private boolean handleStartMenu(Input in, double[] m) {
        if (!in.consumeMouseLeftPress()) return false;
        float my = sh - TB - MENU_H;
        // hit rect == drawn rect (q(ui, 0, my, 118, MENU_H)) so there is no
        // dead column on the menu's left edge
        if (!inRect(0, my, 118, MENU_H, m)) {
            startOpen = false;                             // outside click closes
            return true;
        }
        int row = hitMenuRow(m, my);
        if (row < 0) return true;                          // title pad: swallow
        int id = MENU_ROWS[row];
        if (id >= 0) {
            openApp(id);
            startOpen = false;
        } else if (id == -4) {
            shutdownRequested = true;                      // Shut Down
            startOpen = false;
        }
        return true;                                       // headers/separator: swallow
    }

    /** Maps a menu click to a row index, or -1 when outside all rows. */
    private int hitMenuRow(double[] m, float my) {
        float y = my + 12;
        for (int r = 0; r < MENU_ROWS.length; r++) {
            float h = rowH(MENU_ROWS[r]);
            if (m[1] >= y && m[1] < y + h) return r;
            y += h;
        }
        return -1;
    }

    /** Row Y of menu row r (relative to menu top) - shared by draw + hit. */
    private static float menuRowY(int r) {
        float y = 12;
        for (int i = 0; i < r; i++) y += rowH(MENU_ROWS[i]);
        return y;
    }

    /** Opens app id (0..6); Minecraft 2D reuses the persistent session. */
    private void openApp(int id) {
        if (sfx != null) sfx.play("click", 0.4f);
        if (id == 0) {
            // already open? just focus + restore it
            for (int j = 0; j < wins.size(); j++) {
                if (wins.get(j).app == mc) {
                    wins.get(j).minimized = false;
                    focus(j);
                    return;
                }
            }
            mc.sfx = sfx;
            Win wn = new Win(mc, 8, TBH + 6, Math.min(sw - 16, 240), Math.min(deskH() - TBH - 14, 150));
            wn.maximized = true;
            wn.saveX = wn.x; wn.saveY = wn.y; wn.saveW = wn.w; wn.saveH = wn.h;
            wn.x = 0; wn.y = TBH; wn.w = sw; wn.h = deskH() - TBH;
            mc.onResize(wn.w, wn.h);           // content size known before frame 1
            wins.add(wn);
            return;
        }
        // one window per small app
        String name = APP_NAMES[id];
        for (int j = 0; j < wins.size(); j++) {
            if (wins.get(j).app.title().equals(name)) {
                wins.get(j).minimized = false;
                focus(j);
                return;
            }
        }
        float dw = Math.min(sw - 16, APP_W[id]);
        float dh = Math.min(deskH() - TBH - 4, APP_H[id]);
        float dx = Math.min(14 + (id - 1) * 16, Math.max(4, sw - dw - 6));
        float dy = Math.min(TBH + 8 + (id - 1) * 10, Math.max(TBH, deskH() - dh - 2));
        Apps.App app = switch (id) {
            case 1 -> new Apps.Snake(sfx, snakeBest);
            case 2 -> new Apps.Pong(sfx, pongWins);
            case 3 -> new Apps.Gap(sfx, gapBest);
            case 5 -> new Minesweeper(sfx, seed ^ 0x4153L, msBest);
            case 6 -> new Breakout(sfx, seed ^ 0x6272L, brBest);
            case 7 -> new Tetris(sfx, tetrisBest);
            default -> new Apps.Notepad();
        };
        app.onResize(dw, dh);              // input math matches layout from frame 1
        wins.add(new Win(app, dx, dy, dw, dh));
    }


    // ---- desktop icons -----------------------------------------------------------

    /** Desktop icon click (press already consumed): opens the app whose
     *  hit rect contains the mouse. The hit rect is the same ICON_W x ICON_H
     *  box the draw pass highlights, so there is no dead zone. */
    private void iconClick(double[] m) {
        for (int i = 0; i < APP_NAMES.length; i++) {
            if (inRect(iconX(i), iconY(i), ICON_W, ICON_H, m)) {
                openApp(i);
                return;
            }
        }
    }

    /** Desktop icon grid: column 0 holds 4 icons, column 1 the rest. */
    private static float iconX(int i) { return i < 4 ? 6 : 62; }
    private static float iconY(int i) { return 6 + (i < 4 ? i : i - 4) * 40; }

    /** QA/screenshot hook: skip the boot animation and open app i on the
     *  first render (window sizes need the tube rect, known only then). */
    private int qaPending = -1;

    public void qaOpen(int i) {
        booted = true;
        qaPending = i;
    }

    /**
     * QA hook (R3-D, headless): opens app id via the real openApp path and
     * immediately closes it, applying the on-close best-score bookkeeping -
     * no GL needed since nothing renders.
     */
    public void qaOpenAndClose(int id) {
        booted = true;
        openApp(id);
        if (!wins.isEmpty()) closeWin(wins.size() - 1);
    }

    // ---- rendering ----------------------------------------------------------------

    /** Renders the whole OS inside the monitor tube. */
    public void render(UiRenderer ui, TextureAtlas atlas, float sx, float sy, float sw, float sh) {
        this.sx = sx; this.sy = sy; this.sw = sw; this.sh = sh;
        ox = sx; oy = sy;
        if (qaPending >= 0) {
            int i = qaPending;
            qaPending = -1;
            openApp(i);
        }
        int scale = ui.scale();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) (sx * scale), (int) (ui.height() - (sy + sh) * scale),
                (int) (sw * scale) + 1, (int) (sh * scale) + 1);

        if (!booted) {
            renderBoot(ui);
        } else {
            renderDesktop(ui, atlas);
            for (int i = 0; i < wins.size(); i++) {
                Win wn = wins.get(i);
                if (!wn.minimized) renderWindow(ui, atlas, wn, wn == focusedWin());
            }
            renderTaskbar(ui, atlas);
            if (startOpen) renderStartMenu(ui, atlas);
        }

        ui.flush();
        ui.flushTex();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    // ---- QA seams (headless driving from com.mineclone.qa.R3D) ---------------
    // These never touch GL: they expose window-manager state and the exact
    // rects the input handlers hit-test, so the suite can click real pixels
    // and assert on the same geometry the render pass draws.

    /** QA: sets the monitor tube rect without a render pass. handleInput
     *  converts the global GUI mouse with it and feedApp derives the app-
     *  local mouse from it, so headless tests can click real coordinates
     *  before (or without) any GL frame. */
    public void qaTube(float sx, float sy, float sw, float sh) {
        this.sx = sx; this.sy = sy; this.sw = sw; this.sh = sh;
        this.ox = sx; this.oy = sy;
    }

    public boolean qaBooted() { return booted; }
    public boolean qaStartOpen() { return startOpen; }
    public boolean qaDragging() { return dragging; }
    public int qaWindowCount() { return wins.size(); }
    public String qaWindowTitle(int i) { return wins.get(i).app.title(); }
    /** QA: content rect {x, y, w, h} in tube-local coords (the title bar
     *  sits at y - TBH .. y). */
    public float[] qaWindowRect(int i) {
        Win wn = wins.get(i);
        return new float[] {wn.x, wn.y, wn.w, wn.h};
    }
    public boolean qaWindowMinimized(int i) { return wins.get(i).minimized; }
    public boolean qaWindowMaximized(int i) { return wins.get(i).maximized; }
    /** QA: title of the focused (topmost non-minimized) window; null = desktop. */
    public String qaFocusedTitle() {
        Win f = focusedWin();
        return f == null ? null : f.app.title();
    }
    /** QA: the app instance behind window i (cast to the concrete app). */
    public Apps.App qaApp(int i) { return wins.get(i).app; }

    public static float qaIconX(int i) { return iconX(i); }
    public static float qaIconY(int i) { return iconY(i); }
    public static int qaIconW() { return ICON_W; }
    public static int qaIconH() { return ICON_H; }
    public static int qaIconCount() { return APP_NAMES.length; }
    public static String qaAppName(int i) { return APP_NAMES[i]; }
    public static int qaTitleBarH() { return TBH; }
    public static int qaTaskbarH() { return TB; }

    /** QA: start-menu row count / id (-1 GAMES header, -2 SYSTEM header,
     *  -3 separator, -4 Shut Down, >=0 app id) / hit rect {x, y, w, h} in
     *  tube coords - the same walk hitMenuRow uses, so clicks land on real
     *  rows. */
    public static int qaMenuRowCount() { return MENU_ROWS.length; }
    public static int qaMenuRowId(int r) { return MENU_ROWS[r]; }
    public float[] qaMenuRowRect(int r) {
        return new float[] {2, sh - TB - MENU_H + menuRowY(r), 114, rowH(MENU_ROWS[r])};
    }

    /** QA: taskbar button rect {x, y, w, h} for window i in tube coords, or
     *  null when the tray clips it (same rule as input + render). */
    public float[] qaTaskbarRect(int i) {
        float bx = 44;
        float clockW = uiTextW(trayText(), 0.9f) + 10;
        for (int j = 0; j < wins.size(); j++) {
            float bw = taskbarButtonWidth(wins.get(j));
            if (bx + bw > sw - clockW - 2) return null;
            if (j == i) return new float[] {bx, sh - TB + 1, bw, TB - 2};
            bx += bw + 2;
        }
        return null;
    }

    // ---- global offset helpers: the OS renders in tube-local coordinates,
    // but the UI space is global GUI units - these wrappers add the origin.
    private float ox, oy;

    private void q(UiRenderer ui, float x, float y, float w, float h,
                   float r, float g, float b, float a) {
        ui.quad(x + ox, y + oy, w, h, r, g, b, a);
    }
    private void t(UiRenderer ui, float x, float y, String s, float sc,
                   float r, float g, float b, float a) {
        ui.text(x + ox, y + oy, s, sc, r, g, b, a);
    }
    private void tt(UiRenderer ui, float x, float y, float w, float h,
                    int tile, float shade, float alpha) {
        ui.texTileQueued(x + ox, y + oy, w, h, tile, shade, alpha);
    }

    private void renderBoot(UiRenderer ui) {
        q(ui, 0, 0, sw, sh, 0.02f, 0.03f, 0.06f, 1);
        float t = Math.min(1f, bootT / BOOT_LEN);
        centerText(ui, sw / 2f, sh * 0.30f, "AtlasOS 0.1", 2.2f, 0.35f, 0.65f, 0.95f, 1);
        centerText(ui, sw / 2f, sh * 0.30f + 20, "starting desktop...", 0.8f,
                0.55f, 0.70f, 0.90f, 0.9f);
        float bw = sw * 0.55f, bx = (sw - bw) / 2f, by = sh * 0.62f;
        q(ui, bx - 1, by - 1, bw + 2, 8, 0.25f, 0.27f, 0.30f, 1);
        q(ui, bx, by, bw * t, 6, ACC_R, ACC_G, ACC_B, 1);
        for (int i = 0; i < 3; i++) {
            float dot = (bootT * 3f) % 1f;
            q(ui, sw / 2f - 6 + i * 6, sh * 0.80f, 3, 3,
                    dot > i * 0.33f ? ACC_R + 0.5f : 0.25f,
                    dot > i * 0.33f ? ACC_G + 0.3f : 0.28f,
                    dot > i * 0.33f ? ACC_B + 0.1f : 0.3f, 1);
        }
    }

    /** Win10-ish wallpaper: deep blue vertical gradient, soft accent glow,
     *  and a faint diagonal-line pattern (procedural, no assets). */
    private void renderDesktop(UiRenderer ui, TextureAtlas atlas) {
        q(ui, 0, 0, sw, sh, 0.035f, 0.11f, 0.24f, 1);        // top: #09203f-ish
        q(ui, 0, sh * 0.35f, sw, sh * 0.4f, 0.06f, 0.17f, 0.34f, 1);
        q(ui, 0, sh * 0.70f, sw, sh * 0.30f, 0.10f, 0.24f, 0.44f, 1);
        // accent glow blob behind the icons
        q(ui, sw * 0.55f, sh * 0.10f, sw * 0.45f, sh * 0.55f, ACC_R, ACC_G, ACC_B, 0.10f);
        // subtle diagonal pattern stripes
        float step = 14f;
        int n = (int) ((sw + sh) / step);
        for (int i = 0; i < n; i++) {
            float px = i * step;
            // a 1px diagonal segment approximated by a short run of quads
            for (float yy = 0; yy < sh; yy += step) {
                float xx = px - yy;
                if (xx < -step || xx > sw) continue;
                q(ui, xx, yy, step, 1, 1, 1, 1, 0.025f);
            }
        }
        // a few desktop "grass blocks" as decoration (atlas art, dimmed)
        for (int i = 0; i < 6; i++) {
            float gx = sw - 24 - i * 18, gy = deskH() - 14;
            tt(ui, gx, gy, 12, 12, TextureAtlas.T_GRASS_SIDE, 0.8f, 0.30f);
        }
        // icons
        for (int i = 0; i < APP_NAMES.length; i++) {
            float ix = iconX(i), iy = iconY(i);
            boolean hov = inRect(ix, iy, ICON_W, ICON_H, localM);
            if (hov) q(ui, ix - 2, iy - 2, ICON_W + 4, ICON_H + 4, 1, 1, 1, 0.10f);
            renderIcon(ui, atlas, i, ix, iy, 26);
            String label = ICON_LABELS[i];
            float tw = ui.textWidth(label, 0.75f);
            t(ui, ix + 17 - tw / 2f + 1, iy + 27 + 1, label, 0.75f, 0, 0, 0, 0.8f);
            t(ui, ix + 17 - tw / 2f, iy + 27, label, 0.75f, 1, 1, 1, 0.95f);
        }
        ui.flush();
        ui.flushTex();
    }

    /** Little pixel-art icon for app id (0 Minecraft, 1 Snake, 2 Pong, 3 2048,
     *  4 Notepad, 5 Minesweeper, 6 Breakout, 7 Tetris). */
    private void renderIcon(UiRenderer ui, TextureAtlas atlas, int i, float x, float y, float s) {
        q(ui, x + 2, y + 2, s, s, 0, 0, 0, 0.55f);
        switch (i) {
            case 0 -> tt(ui, x + 2, y + 2, s, s, TextureAtlas.T_GRASS_SIDE, 1f, 1f);
            case 1 -> {                                        // snake
                q(ui, x + 2, y + 2, s, s, 0.07f, 0.12f, 0.07f, 1);
                q(ui, x + 5, y + 5, 6, 6, 0.3f, 0.85f, 0.35f, 1);
                q(ui, x + 11, y + 9, 6, 6, 0.26f, 0.70f, 0.30f, 1);
                q(ui, x + 17, y + 13, 6, 6, 0.22f, 0.60f, 0.26f, 1);
                q(ui, x + 6, y + 18, 5, 5, 0.9f, 0.25f, 0.2f, 1);
            }
            case 2 -> {                                        // pong
                q(ui, x + 2, y + 2, s, s, 0.05f, 0.08f, 0.13f, 1);
                q(ui, x + 5, y + 6, 4, 16, 0.35f, 0.85f, 0.45f, 1);
                q(ui, x + 21, y + 6, 4, 16, 0.9f, 0.45f, 0.4f, 1);
                q(ui, x + 13, y + 12, 5, 5, 0.98f, 0.95f, 0.8f, 1);
            }
            case 3 -> {                                        // 2048
                q(ui, x + 2, y + 2, s, s, 0.55f, 0.50f, 0.44f, 1);
                q(ui, x + 6, y + 6, 8, 8, 0.93f, 0.89f, 0.82f, 1);
                q(ui, x + 15, y + 6, 8, 8, 0.95f, 0.69f, 0.45f, 1);
                q(ui, x + 6, y + 15, 8, 8, 0.95f, 0.44f, 0.32f, 1);
                q(ui, x + 15, y + 15, 8, 8, 0.93f, 0.75f, 0.30f, 1);
            }
            case 4 -> {                                        // notepad
                q(ui, x + 2, y + 2, s, s, 0.92f, 0.92f, 0.86f, 1);
                q(ui, x + 2, y + 2, 4, s, 0.85f, 0.45f, 0.40f, 1);
                q(ui, x + 8, y + 6, s - 8, 2, 0.5f, 0.55f, 0.6f, 1);
                q(ui, x + 8, y + 11, s - 10, 2, 0.5f, 0.55f, 0.6f, 1);
                q(ui, x + 8, y + 16, s - 12, 2, 0.5f, 0.55f, 0.6f, 1);
            }
            case 5 -> {                                        // minesweeper
                q(ui, x + 2, y + 2, s, s, 0.46f, 0.50f, 0.56f, 1);
                q(ui, x + 4, y + 4, 9, 9, 0.62f, 0.65f, 0.70f, 1);
                q(ui, x + 14, y + 4, 9, 9, 0.78f, 0.81f, 0.86f, 1);
                q(ui, x + 4, y + 14, 9, 9, 0.78f, 0.81f, 0.86f, 1);
                q(ui, x + 14, y + 14, 9, 9, 0.62f, 0.65f, 0.70f, 1);
                q(ui, x + 16.5f, y + 16.5f, 4, 4, 0.08f, 0.08f, 0.1f, 1);   // mine
                t(ui, x + 6.5f, y + 6, "1", 0.9f, 0.2f, 0.42f, 0.95f, 1);   // digit
            }
            case 6 -> {                                       // breakout
                q(ui, x + 2, y + 2, s, s, 0.07f, 0.09f, 0.14f, 1);
                q(ui, x + 5, y + 5, 7, 4, 0.86f, 0.26f, 0.20f, 1);
                q(ui, x + 13, y + 5, 7, 4, 0.95f, 0.60f, 0.18f, 1);
                q(ui, x + 5, y + 10, 7, 4, 0.95f, 0.85f, 0.28f, 1);
                q(ui, x + 13, y + 10, 7, 4, 0.42f, 0.78f, 0.30f, 1);
                q(ui, x + 12, y + 17, 5, 5, 0.98f, 0.96f, 0.85f, 1);
                q(ui, x + 8, y + 24, 12, 3, 0.30f, 0.62f, 0.95f, 1);
            }
            default -> {                                      // tetris
                q(ui, x + 2, y + 2, s, s, 0.05f, 0.055f, 0.07f, 1);
                // an S, an L and an I dropping into the well
                q(ui, x + 4, y + 6, 5, 5, 0.92f, 0.30f, 0.26f, 1);
                q(ui, x + 9, y + 6, 5, 5, 0.92f, 0.30f, 0.26f, 1);
                q(ui, x + 9, y + 11, 5, 5, 0.42f, 0.88f, 0.42f, 1);
                q(ui, x + 14, y + 11, 5, 5, 0.42f, 0.88f, 0.42f, 1);
                q(ui, x + 6, y + 19, 16, 4, 0.36f, 0.85f, 0.92f, 1);
            }
        }
    }

    private void renderWindow(UiRenderer ui, TextureAtlas atlas, Win wn, boolean focused) {
        // shadow + frame
        q(ui, wn.x - 1, wn.y - TBH - 1, wn.w + 2, wn.h + TBH + 2, 0, 0, 0, 0.55f);
        // dark title bar (focused slightly lighter + accent underline)
        q(ui, wn.x - 1, wn.y - TBH, wn.w + 2, TBH,
                focused ? TITLE_R : TITLE_OFF,
                focused ? TITLE_G : TITLE_OFF,
                focused ? TITLE_B : TITLE_OFF + 0.01f, 1);
        if (focused) q(ui, wn.x - 1, wn.y - 1, wn.w + 2, 1, ACC_R, ACC_G, ACC_B, 1);
        // title
        String title = wn.app.title() + (wn.maximized ? "" : wn.app.badge());
        t(ui, wn.x + 3, wn.y - TBH + 2, title, 0.85f, 1, 1, 1, focused ? 1f : 0.65f);
        // buttons: minimize / maximize / close
        float by = wn.y - TBH + 1, bh = TBH - 2;
        boolean hovMin = inRect(wn.x + wn.w - 27, by, 8, bh, localM);
        boolean hovMax = inRect(wn.x + wn.w - 18, by, 8, bh, localM);
        boolean hovX = inRect(wn.x + wn.w - 9, by, 8, bh, localM);
        q(ui, wn.x + wn.w - 27, by, 8, bh, hovMin ? 0.30f : 0.22f, hovMin ? 0.32f : 0.24f,
                hovMin ? 0.38f : 0.30f, 1);
        t(ui, wn.x + wn.w - 24.5f, by + 1, "-", 0.8f, 1, 1, 1, 0.9f);
        q(ui, wn.x + wn.w - 18, by, 8, bh, hovMax ? 0.30f : 0.22f, hovMax ? 0.32f : 0.24f,
                hovMax ? 0.38f : 0.30f, 1);
        t(ui, wn.x + wn.w - 15.5f, by + 1, wn.maximized ? "+" : "+", 0.8f, 1, 1, 1, 0.9f);
        q(ui, wn.x + wn.w - 9, by, 8, bh, hovX ? 0.80f : 0.55f, hovX ? 0.22f : 0.16f,
                hovX ? 0.20f : 0.15f, 1);
        t(ui, wn.x + wn.w - 6.5f, by + 1, "X", 0.8f, 1, 1, 1, 0.95f);
        // content backdrop (apps paint over it)
        q(ui, wn.x - 1, wn.y, wn.w + 2, wn.h + 2, 0, 0, 0, 0.9f);

        // frame + title first, UNCLIPPED
        ui.flush();
        ui.flushTex();
        int scale = ui.scale();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) ((wn.x + ox) * scale),
                (int) (ui.height() - (wn.y + oy + wn.h) * scale),
                (int) (wn.w * scale) + 1, (int) (wn.h * scale) + 1);
        wn.app.render(ui, atlas, wn.x + ox, wn.y + oy, wn.w, wn.h);
        ui.flush();
        ui.flushTex();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private void renderTaskbar(UiRenderer ui, TextureAtlas atlas) {
        q(ui, 0, sh - TB, sw, TB, 0.09f, 0.10f, 0.13f, 0.98f);
        q(ui, 0, sh - TB, sw, 1, 0.25f, 0.27f, 0.32f, 1);
        // start button
        boolean shov = inRect(1, sh - TB + 1, 40, TB - 2, localM);
        boolean active = startOpen;
        q(ui, 1, sh - TB + 1, 40, TB - 2,
                active ? ACC_R : (shov ? 0.18f : 0.13f),
                active ? ACC_G : (shov ? 0.22f : 0.15f),
                active ? ACC_B : (shov ? 0.28f : 0.19f), 1);
        if (active) q(ui, 1, sh - TB + TB - 1, 40, 1, 1, 1, 1, 0.8f);
        tt(ui, 4, sh - TB + 2, 9, 9, TextureAtlas.T_GRASS_SIDE, 1f, 1f);
        t(ui, 15, sh - TB + 3, "Start", 0.85f, 1, 1, 1, 0.95f);
        // window buttons (focused = accent underline)
        float bx = 44;
        float clockW = uiTextW(trayText(), 0.9f) + 10;
        for (Win wn : wins) {
            String label = wn.app.title() + wn.app.badge();
            float bw = taskbarButtonWidth(wn);
            if (bx + bw > sw - clockW - 2) break;
            boolean isFocused = wn == focusedWin() && !wn.minimized;
            q(ui, bx, sh - TB + 1, bw, TB - 2,
                    isFocused ? 0.16f : (wn.minimized ? 0.11f : 0.14f),
                    isFocused ? 0.19f : (wn.minimized ? 0.13f : 0.17f),
                    isFocused ? 0.25f : (wn.minimized ? 0.17f : 0.22f), 1);
            if (isFocused) q(ui, bx, sh - TB + TB - 2, bw, 1, ACC_R, ACC_G, ACC_B, 1);
            t(ui, bx + 3, sh - TB + 3, label, 0.85f, 1, 1, 1,
                    wn.minimized ? 0.45f : (isFocused ? 0.95f : 0.7f));
            bx += bw + 2;
        }
        // tray clock
        String tt2 = trayText();
        float tw = uiTextW(tt2, 0.9f);
        t(ui, sw - tw - 6, sh - TB + 3, tt2, 0.9f, 0.85f, 0.9f, 0.95f, 0.95f);
        ui.flush();
        ui.flushTex();
    }

    private void renderStartMenu(UiRenderer ui, TextureAtlas atlas) {
        float my = sh - TB - MENU_H;
        q(ui, 0, my, 118, MENU_H, 0, 0, 0, 0.85f);
        q(ui, 1, my + 1, 116, MENU_H - 2, TITLE_R, TITLE_G, TITLE_B, 1);
        q(ui, 1, my + 1, 116, 1, ACC_R, ACC_G, ACC_B, 1);
        t(ui, 4, my + 2, "AtlasOS 0.1", 0.85f, 0.55f, 0.75f, 0.95f, 1);
        for (int r = 0; r < MENU_ROWS.length; r++) {
            int row0 = MENU_ROWS[r];
            float y = my + menuRowY(r);
            if (row0 == -1) {
                t(ui, 6, y + 1, "GAMES", 0.7f, 0.5f, 0.62f, 0.78f, 0.9f);
            } else if (row0 == -2) {
                t(ui, 6, y + 1, "SYSTEM", 0.7f, 0.5f, 0.62f, 0.78f, 0.9f);
            } else if (row0 == -3) {
                q(ui, 4, y + 1, 110, 1, 0.30f, 0.32f, 0.36f, 1);
            } else if (row0 == -4) {
                boolean hov = inRect(2, y, 114, MENU_ITEM_H, localM);
                if (hov) q(ui, 2, y, 114, MENU_ITEM_H, 0.70f, 0.25f, 0.22f, 0.85f);
                t(ui, 20, y + 3, "Shut Down", 0.85f, 1, 0.9f, 0.85f, 0.95f);
            } else {
                boolean hov = inRect(2, y, 114, MENU_ITEM_H, localM);
                if (hov) q(ui, 2, y, 114, MENU_ITEM_H, ACC_R, ACC_G, ACC_B, 0.85f);
                renderIcon(ui, atlas, row0, 4, y + 1, 11);
                t(ui, 18, y + 3, APP_NAMES[row0], 0.85f, 1, 1, 1, 0.95f);
            }
        }
        ui.flush();
        ui.flushTex();
    }

    // ---- helpers that need no state ------------------------------------------------

    private static float uiTextW(String s, float sc) {
        return UiRenderer.measure(s, sc);
    }

    private void centerText(UiRenderer ui, float cx, float y, String s,
                            float sc, float r, float g, float b, float a) {
        t(ui, cx - ui.textWidth(s, sc) / 2f, y, s, sc, r, g, b, a);
    }
}
