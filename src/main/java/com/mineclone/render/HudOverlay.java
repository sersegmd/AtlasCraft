package com.mineclone.render;

import com.mineclone.Config;
import com.mineclone.Game;
import com.mineclone.input.Input;
import com.mineclone.player.Player;
import com.mineclone.data.VanillaData;
import com.mineclone.util.Events;
import com.mineclone.world.CommandBlocks;
import com.mineclone.world.World;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * R3-D HUD overlay - ONE additive draw layer the orchestrator calls at the
 * end of the HUD draw (and at the end of the menu draw). Game.java and
 * UiRenderer.java stay untouched; everything here is either a public Game
 * member (weather / vitals / inv / Game.Mode) or a reflection probe of a
 * private Game field (world / player / mobs / pv / showDebug / dayTime)
 * with a graceful fallback (the element is simply not drawn).
 *
 * Toggles / hooks wired by Game patches (exact anchors in the R3-D report):
 *   F3            -> the existing Game.showDebug flag (Game draws its own
 *                    panel; this class appends the R3 lines below it)
 *   M (PLAY)      -> {@link #toggleMinimap()}
 *   B (PLAY)      -> {@link #addWaypointHere(Game)}
 *   B (PAUSE)     -> {@link #toggleWaypointList()} + {@link #waypointListInput}
 *   OPTIONS page 0 "Skin Customization..." -> {@link #openSkinPicker()}
 *                    (+ {@link #skinPickerInput} consumed before the
 *                    Options click handler)
 *   right-click on a command block -> CommandBlocks.openEditor (panel drawn
 *                    here; keyboard via CommandBlocks.handleEditorInput)
 *
 * Draw layers (in order): skin picker (modal), command block editor,
 * boss bar, raid banner, minimap + season/weather chip, in-world waypoint
 * labels, F3 extension lines + version column, waypoint list (pause),
 * "waypoint set" toasts.
 *
 * Headless-safe: no GL is touched unless draw is called from the live render
 * path; every reflection probe and sprite load fails soft.
 */
public final class HudOverlay {
    private HudOverlay() {}

    // ------------------------------------------------------------------
    // toggles + Game-patch hooks
    // ------------------------------------------------------------------

    /** Toggled by the M key (Game patch). */
    public static void toggleMinimap() {
        MinimapRenderer.enabled = !MinimapRenderer.enabled;
    }

    /** B key in PLAY (Game patch): drop a waypoint at the player. */
    public static void addWaypointHere(Game g) {
        Player p = (Player) field(g, "player");
        if (p == null) return;
        Waypoints.ensureLoaded();
        Waypoints.Wpt w = Waypoints.add((int) Math.floor(p.x),
                (int) Math.floor(p.y), (int) Math.floor(p.z));
        toast(w.name + " set");
    }

    /** B key in PAUSE (Game patch): open/close the waypoint list panel. */
    public static void toggleWaypointList() {
        waypointListOpen = !waypointListOpen;
    }

    public static boolean waypointListOpen() { return waypointListOpen; }

    /** Future hook: MobSpawns can report raid state changes ("start"/"end"). */
    public static void onRaidEvent(String what) {
        if (what != null && what.toLowerCase().contains("end")) {
            raidUntilMs = 0;
        } else {
            raidUntilMs = System.currentTimeMillis() + 30000;
        }
    }

    // ------------------------------------------------------------------
    // small toast mirror (Game.toast is private)
    // ------------------------------------------------------------------

    private static final List<String> TOASTS = new ArrayList<>();
    private static final List<Long> TOAST_UNTIL = new ArrayList<>();

    private static void toast(String msg) {
        TOASTS.add(msg);
        TOAST_UNTIL.add(System.currentTimeMillis() + 2400);
    }

    private static void drawToasts(UiRenderer ui) {
        long now = System.currentTimeMillis();
        for (int i = TOASTS.size() - 1; i >= 0; i--) {
            if (TOAST_UNTIL.get(i) < now) {
                TOASTS.remove(i);
                TOAST_UNTIL.remove(i);
            }
        }
        if (TOASTS.isEmpty()) return;
        String msg = TOASTS.get(TOASTS.size() - 1);
        ui.textCentered(70, msg, 1.0f, 0, 0, 0, 0.8f);
        ui.textCentered(69, msg, 1.0f, 1.0f, 0.93f, 0.55f, 1.0f);
        ui.flush();
    }

    // ------------------------------------------------------------------
    // skin picker (opened from OPTIONS via a Game patch)
    // ------------------------------------------------------------------

    private static boolean skinPickerOpen;
    private static int pickerGuiW = 800, pickerGuiH = 600;

    private static final int PICKER_W = 260, PICKER_H = 148;
    private static final int ROWS = 3, COLS = 2, CELL_H = 24;

    public static void openSkinPicker() { skinPickerOpen = true; }

    public static boolean skinPickerOpen() { return skinPickerOpen; }

    public static void closeSkinPicker() { skinPickerOpen = false; }

    private static float pickerX() { return (pickerGuiW - PICKER_W) / 2f; }
    private static float pickerY() { return (pickerGuiH - PICKER_H) / 2f; }

    /**
     * Modal skin picker input (Game patch calls BEFORE the Options click
     * handler). Clicks pick a variant (picker stays open), ESC / outside
     * click closes.
     *
     * @return true while the picker is open (caller swallows input).
     */
    public static boolean skinPickerInput(Input in, double[] m, int guiW, int guiH) {
        if (!skinPickerOpen) return false;
        pickerGuiW = guiW;
        pickerGuiH = guiH;
        noteMouse(m);
        if (in.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            skinPickerOpen = false;
            return true;                             // consumed: Options must not also ESC
        }
        if (in.consumeMouseLeftPress()) {
            float x = pickerX(), y = pickerY();
            if (m[0] >= x && m[0] < x + PICKER_W && m[1] >= y && m[1] < y + PICKER_H) {
                int idx = pickerHit(m);
                if (idx >= 0) SkinTexture.setSelectedVariant(idx);
                return true;
            }
            skinPickerOpen = false;                 // click outside closes
            return true;
        }
        return true;
    }

    private static int pickerHit(double[] m) {
        float x = pickerX(), y = pickerY();
        for (int i = 0; i < SkinTexture.variantCount(); i++) {
            int row = i / COLS, col = i % COLS;
            float bx = x + 10 + col * ((PICKER_W - 20) / COLS);
            float by = y + 26 + row * CELL_H;
            float bw = (PICKER_W - 20) / COLS - 8;
            float bh = CELL_H - 4;
            if (m[0] >= bx && m[0] < bx + bw && m[1] >= by && m[1] < by + bh) {
                return i;
            }
        }
        return -1;
    }

    private static void drawSkinPicker(UiRenderer ui, float w, float h) {
        pickerGuiW = (int) w;
        pickerGuiH = (int) h;
        float x = pickerX(), y = pickerY();
        ui.quad(0, 0, w, h, 0, 0, 0, 0.45f);            // modal dim
        ui.flush();
        ui.quad(x - 2, y - 2, PICKER_W + 4, PICKER_H + 4, 0.02f, 0.02f, 0.03f, 0.95f);
        ui.quad(x, y, PICKER_W, PICKER_H, 0.12f, 0.13f, 0.16f, 1);
        ui.textCenteredShadowed(y + 8, "Choose your Skin", 1.0f, 1, 1, 1, 1);
        ui.flush();
        double[] m = uiMouse();
        for (int i = 0; i < SkinTexture.variantCount(); i++) {
            int row = i / COLS, col = i % COLS;
            float bx = x + 10 + col * ((PICKER_W - 20) / COLS);
            float by = y + 26 + row * CELL_H;
            float bw = (PICKER_W - 20) / COLS - 8, bh = CELL_H - 4;
            boolean sel = i == SkinTexture.selectedVariant();
            boolean hov = m != null && m[0] >= bx && m[0] < bx + bw
                    && m[1] >= by && m[1] < by + bh;
            ui.quad(bx, by, bw, bh, sel ? 0.14f : 0.18f, sel ? 0.36f : 0.19f,
                    sel ? 0.28f : 0.23f, 1);
            ui.quad(bx, by, bw, 1, 1, 1, 1, 0.25f);
            String label = SkinTexture.variantName(i) + (sel ? "  [ON]" : "");
            ui.text(bx + 6, by + 6, label, 0.9f, 1, 1, 1, hov ? 1f : 0.85f);
        }
        ui.textCenteredShadowed(y + PICKER_H - 12,
                "click to apply  -  ESC to close", 0.8f, 0.75f, 0.78f, 0.85f, 1);
        ui.flush();
    }

    // ------------------------------------------------------------------
    // command block editor (panel here; input via CommandBlocks)
    // ------------------------------------------------------------------

    private static void drawCommandEditor(UiRenderer ui, float w, float h) {
        float pw = 300, ph = 64;
        float x = (w - pw) / 2f;
        float y = h / 2f - ph / 2f - 20;
        ui.quad(0, 0, w, h, 0, 0, 0, 0.35f);
        ui.flush();
        ui.quad(x - 2, y - 2, pw + 4, ph + 4, 0.02f, 0.02f, 0.03f, 0.95f);
        ui.quad(x, y, pw, ph, 0.12f, 0.12f, 0.14f, 1);
        ui.text(x + 8, y + 6, "Set Command Block Command:", 0.9f, 1, 1, 0.6f, 1);
        // vanilla text field sprite with the typed buffer
        SpriteTexture field = McAssets.textField();
        boolean caret = (System.currentTimeMillis() / 500) % 2 == 0;
        if (field != null) {
            ui.drawSprite(field, x + 8, y + 18, pw - 16, 16, 1f);
        } else {
            ui.quad(x + 8, y + 18, pw - 16, 16, 0, 0, 0, 0.8f);
        }
        String shown = CommandBlocks.editBuffer + (caret ? "_" : "");
        ui.text(x + 12, y + 22, shown, 0.9f, 1, 1, 1, 1);
        ui.text(x + 8, y + 40, "ENTER save   ESC cancel", 0.75f, 0.7f, 0.72f, 0.8f, 1);
        ui.text(x + 8, y + 50, "a redstone power rise runs the command", 0.75f,
                0.55f, 0.62f, 0.75f, 1);
        ui.flush();
    }

    // ------------------------------------------------------------------
    // main entry
    // ------------------------------------------------------------------

    /**
     * The one hook the orchestrator calls: end of {@code Game.drawHud} (and
     * end of {@code Game.drawMenuScreen} for the skin picker). w/h are the
     * GUI-unit viewport size the draw method received.
     */
    public static void render(Game g, UiRenderer ui, float w, float h) {
        if (g == null || ui == null) return;
        lastGame = g;
        subscribeEvents();

        // overlays that work without a world
        if (skinPickerOpen) drawSkinPicker(ui, w, h);
        if (CommandBlocks.isEditing()) drawCommandEditor(ui, w, h);

        World world = (World) field(g, "world");
        Player player = (Player) field(g, "player");
        if (world == null || player == null) return;

        String mode = modeName(g);
        boolean playing = "PLAY".equals(mode) || "CHAT".equals(mode);
        boolean pause = "PAUSE".equals(mode);
        if (!playing && !pause) return;

        drawToasts(ui);

        if (playing) {
            drawBossBar(g, ui, (int) w);
            drawRaidBanner(ui, (int) w);
            // alpha 0.2.6: the minimap is removed from the HUD (player
            // request). The season/weather chip stays, docked top-right.
            drawSeasonChip(ui, (int) w);
            drawWaypointLabels(g, ui, player, (int) w, (int) h);
        }

        if (pause && waypointListOpen) {
            drawWaypointList(ui, w, h);
        }

        Boolean debug = (Boolean) field(g, "showDebug");
        if (Boolean.TRUE.equals(debug)) {
            drawDebugExtras(g, ui, world, player, (int) w);
        }
    }

    // ------------------------------------------------------------------
    // boss bar (reflection on R3-A's Mob boss API; purple = wither)
    // ------------------------------------------------------------------

    private static Method mIsBoss, mHealth01, mBossName;
    private static boolean bossProbed;

    private static void probeBossApi() {
        if (bossProbed) return;
        bossProbed = true;
        try { mIsBoss = com.mineclone.entity.Mob.class.getMethod("isBoss"); }
        catch (Throwable ignored) { }
        try { mHealth01 = com.mineclone.entity.Mob.class.getMethod("bossHealth01"); }
        catch (Throwable ignored) { }
        try { mBossName = com.mineclone.entity.Mob.class.getMethod("bossName"); }
        catch (Throwable ignored) { }
    }

    /** The first living boss in the mob list (null = none). */
    private static com.mineclone.entity.Mob findBoss(List<?> mobs) {
        if (mobs == null || mIsBoss == null) return null;
        for (Object o : mobs) {
            if (!(o instanceof com.mineclone.entity.Mob m)) continue;
            if (m.dead || m.dying) continue;
            try {
                if (!(Boolean) mIsBoss.invoke(m)) continue;
            } catch (Throwable t) { continue; }
            return m;
        }
        return null;
    }

    private static void drawBossBar(Game g, UiRenderer ui, int guiW) {
        probeBossApi();
        List<?> mobs = (List<?>) field(g, "mobs");
        com.mineclone.entity.Mob boss = findBoss(mobs);
        if (boss == null || mHealth01 == null) return;
        float frac;
        String name;
        try {
            frac = Math.max(0f, Math.min(1f,
                    ((Number) mHealth01.invoke(boss)).floatValue()));
            name = mBossName != null ? String.valueOf(mBossName.invoke(boss)) : "Boss";
        } catch (Throwable t) {
            return;
        }
        float barW = 182, barH = 5;
        float x = (guiW - barW) / 2f;
        float y = 12;
        // the pack ships the vanilla PURPLE wither bar (non-notched) - exact
        // vanilla behavior: wither uses the purple boss bar
        SpriteTexture bg = SpriteTexture.get(
                "/assets/mc26/gui/sprites/boss_bar/purple_background.png");
        SpriteTexture fill = SpriteTexture.get(
                "/assets/mc26/gui/sprites/boss_bar/purple_progress.png");
        if (bg == null || fill == null) {
            // procedural fallback (only if the pack sprite went missing)
            ui.quad(x, y, barW, barH, 0.12f, 0.02f, 0.16f, 0.9f);
            ui.quad(x, y, barW * frac, barH, 0.55f, 0.15f, 0.75f, 1);
        } else {
            ui.flush();
            ui.drawSprite(bg, x, y, barW, barH, 1f);
            if (frac > 0.003f) {
                ui.drawSpriteUV(fill, x, y, barW * frac, barH, 0, 0, frac, 1, 1f);
            }
        }
        if (name != null && !name.isBlank()) {
            ui.textCentered(y - 10, name, 1.0f, 0, 0, 0, 0.8f);
            ui.textCentered(y - 11, name, 1.0f, 1, 0.35f, 1, 1);
        }
        ui.flush();
    }

    // ------------------------------------------------------------------
    // raid banner (raid-mob kill window via Events, or onRaidEvent hook)
    // ------------------------------------------------------------------

    private static long raidUntilMs;
    private static boolean raidEventsSubscribed;

    private static void subscribeEvents() {
        if (raidEventsSubscribed) return;
        raidEventsSubscribed = true;
        Events.subscribe(Events.Type.MOB_KILLED, detail -> {
            if (detail == null) return;
            String s = detail.toLowerCase();
            if (s.contains("pillager") || s.contains("ravager")
                    || s.contains("vindicator") || s.contains("evoker")) {
                raidUntilMs = System.currentTimeMillis() + 15000;
            }
        });
    }

    private static void drawRaidBanner(UiRenderer ui, int guiW) {
        if (System.currentTimeMillis() > raidUntilMs) return;
        String msg = "Raid - defeat the invaders!";
        float y = 24;                                    // below the boss bar
        ui.textCentered(y + 1, msg, 1.0f, 0, 0, 0, 0.85f);
        ui.textCentered(y, msg, 1.0f, 1, 0.75f, 0.25f, 1);
        ui.flush();
    }

    // ------------------------------------------------------------------
    // season / weather chip (under the minimap)
    // ------------------------------------------------------------------

    private static Method mSeasonName;
    private static boolean seasonProbed;

    /** R3-C's Seasons.currentName() via reflection (null when absent). */
    private static String seasonName() {
        if (!seasonProbed) {
            seasonProbed = true;
            try {
                Class<?> c = Class.forName("com.mineclone.world.Seasons");
                mSeasonName = c.getMethod("currentName");
            } catch (Throwable ignored) { }
        }
        if (mSeasonName == null) return null;
        try {
            Object r = mSeasonName.invoke(null);
            return r != null ? r.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void drawSeasonChip(UiRenderer ui, int guiW) {
        String season = seasonName();
        if (season != null && !season.isBlank()) {
            VanillaData.noteSeason(season);          // Season Traveler tracking
        }
        String weather = weatherText();
        String text = "";
        if (season != null && !season.isBlank()) text += "Season: " + season;
        if (!weather.isEmpty()) text += text.isEmpty() ? weather : "   " + weather;
        if (text.isEmpty()) return;
        // top-right dock (the minimap it used to sit under is gone)
        float tw = ui.textWidth(text, 0.85f);
        float x = guiW - tw - 8;
        float y = 8;
        ui.quad(x - 3, y - 2, tw + 6, 12, 0.02f, 0.02f, 0.03f, 0.6f);
        ui.text(x + 1, y + 1, text, 0.85f, 0, 0, 0, 0.8f);
        ui.text(x, y, text, 0.85f, 0.9f, 0.93f, 0.95f, 0.95f);
        ui.flush();
    }

    private static String weatherText() {
        try {
            com.mineclone.world.Weather w = lastGame.weather;
            return w.raining() ? "Rain" : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /** The Game passed to the last render call (weather is public). */
    private static Game lastGame;

    // ------------------------------------------------------------------
    // waypoint HUD labels + pause list
    // ------------------------------------------------------------------

    private static void drawWaypointLabels(Game g, UiRenderer ui, Player player,
                                           int w, int h) {
        Matrix4f pv = (Matrix4f) field(g, "pv");
        if (pv == null) return;
        Waypoints.ensureLoaded();
        List<Waypoints.Wpt> list = Waypoints.list();
        if (list.isEmpty()) return;
        int drawn = 0;
        for (Waypoints.Wpt wp : list) {
            double dx = wp.x + 0.5 - player.x;
            double dy = wp.y + 1.6 - player.y;
            double dz = wp.z + 0.5 - player.z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > 64) continue;
            float[] s = project(pv, wp.x + 0.5, wp.y + 2.2, wp.z + 0.5, w, h);
            if (s == null) continue;
            float[] col = Waypoints.PALETTE[wp.color % Waypoints.PALETTE.length];
            String label = wp.name + "  " + (int) dist + "m";
            float tw = ui.textWidth(label, 0.85f);
            // color dot + name + distance over the marker
            ui.quad(s[0] - tw / 2f - 3, s[1] - 2, tw + 12, 11, 0, 0, 0, 0.45f);
            ui.quad(s[0] - tw / 2f, s[1] + 1.5f, 4, 4, col[0], col[1], col[2], 1);
            ui.text(s[0] - tw / 2f + 6, s[1] + 1, label, 0.85f, 0, 0, 0, 0.8f);
            ui.text(s[0] - tw / 2f + 5, s[1], label, 0.85f, 1, 1, 1, 0.95f);
            if (++drawn >= 8) break;                 // sane label cap
        }
        if (drawn > 0) ui.flush();
    }

    /** World -> GUI screen coords, or null when behind the camera. */
    private static float[] project(Matrix4f pv, double x, double y, double z,
                                   int guiW, int guiH) {
        try {
            Vector4f p = new Vector4f((float) x, (float) y, (float) z, 1f);
            pv.transform(p);
            if (p.w <= 1e-5f) return null;           // behind the camera
            float nx = p.x / p.w;
            float ny = p.y / p.w;
            if (nx < -1.05f || nx > 1.05f || ny < -1.05f || ny > 1.05f) return null;
            float sx = (nx * 0.5f + 0.5f) * guiW;
            float sy = (1f - (ny * 0.5f + 0.5f)) * guiH;
            return new float[] {sx, sy};
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean waypointListOpen;
    private static final int LIST_W = 230;
    private static int listGuiW = 800, listGuiH = 600;

    private static float listX() { return (listGuiW - LIST_W) / 2f; }
    private static float listY() { return listGuiH / 4f + 40; }
    private static float listH(int rows) { return 34 + Math.max(1, rows) * 13; }

    /**
     * Input for the pause waypoint list (Game patch calls before the pause
     * click handler). Click a row removes it; ESC / B / outside click closes.
     *
     * @return true while the list is open (caller swallows input).
     */
    public static boolean waypointListInput(Input in, double[] m, int guiW, int guiH) {
        if (!waypointListOpen) return false;
        listGuiW = guiW;
        listGuiH = guiH;
        noteMouse(m);
        if (in.consumePressed(GLFW.GLFW_KEY_ESCAPE) || in.consumePressed(GLFW.GLFW_KEY_B)) {
            waypointListOpen = false;
            return true;                             // consumed: pause must not also ESC
        }
        if (in.consumeMouseLeftPress()) {
            float x = listX(), y = listY();
            int rows = Waypoints.count();
            if (m[0] >= x && m[0] < x + LIST_W && m[1] >= y && m[1] < y + listH(rows)) {
                for (int i = 0; i < rows; i++) {
                    float ry = y + 24 + i * 13;
                    if (m[1] >= ry && m[1] < ry + 12) {
                        Waypoints.remove(i);
                        return true;
                    }
                }
                return true;                          // header area: swallow
            }
            waypointListOpen = false;                 // outside click closes
            return true;
        }
        return true;
    }

    private static void drawWaypointList(UiRenderer ui, float w, float h) {
        listGuiW = (int) w;
        listGuiH = (int) h;
        List<Waypoints.Wpt> list = Waypoints.list();
        float x = listX(), y = listY();
        float lh = listH(list.size());
        ui.quad(x - 2, y - 2, LIST_W + 4, lh + 4, 0.02f, 0.02f, 0.03f, 0.92f);
        ui.quad(x, y, LIST_W, lh, 0.12f, 0.13f, 0.16f, 1);
        ui.textCenteredShadowed(y + 6, "Waypoints", 1.0f, 1, 1, 1, 1);
        ui.text(x + 8, y + 18, "B/ESC closes - click a row to remove", 0.7f,
                0.65f, 0.68f, 0.75f, 1);
        double[] m = uiMouse();
        for (int i = 0; i < list.size(); i++) {
            Waypoints.Wpt wp = list.get(i);
            float ry = y + 24 + i * 13;
            boolean hov = m != null && m[0] >= x && m[0] < x + LIST_W
                    && m[1] >= ry && m[1] < ry + 12;
            if (hov) ui.quad(x + 2, ry, LIST_W - 4, 12, 1, 1, 1, 0.08f);
            float[] col = Waypoints.PALETTE[wp.color % Waypoints.PALETTE.length];
            ui.quad(x + 6, ry + 3, 5, 5, col[0], col[1], col[2], 1);
            ui.text(x + 15, ry + 2, wp.name + "  " + wp.x + " " + wp.y + " "
                    + wp.z, 0.85f, 1, 1, 1, 0.95f);
        }
        if (list.isEmpty()) {
            ui.text(x + 15, y + 26, "none yet - press B in game to add",
                    0.85f, 0.7f, 0.72f, 0.8f, 1);
        }
        ui.flush();
    }

    // ------------------------------------------------------------------
    // F3 extension lines (drawn BELOW Game's own debug panel)
    // ------------------------------------------------------------------

    private static void drawDebugExtras(Game g, UiRenderer ui, World world,
                                        Player player, int w) {
        // Game's panel is 14 lines starting at y=4 with a 10 px step
        float y = 4 + 14 * 10 + 4;
        double dayFrac = (dayTime(g) / (double) Config.DAY_LENGTH) % 1.0;
        if (dayFrac < 0) dayFrac += 1.0;
        double hours24 = (dayFrac * 24.0 + 6.0) % 24.0;
        int hh = (int) hours24;
        int mm = (int) Math.floor((hours24 - hh) * 60.0);
        String season = seasonName();
        Runtime rt = Runtime.getRuntime();

        List<String> lines = new ArrayList<>();
        lines.add("R3: Season: " + (season != null ? season : "-")
                + "   Weather: " + weatherText(g));
        lines.add(String.format("Time: %02d:%02d   Entities: %d   Items: %d",
                hh, mm, mobCount(g), itemCount(g)));
        lines.add(String.format("Mem: %d / %d MB   Minimap chunks: %d   Waypoints: %d",
                (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024),
                rt.maxMemory() / (1024 * 1024),
                MinimapRenderer.cachedChunksForTest(), Waypoints.count()));
        lines.add("Chunk-local: " + Math.floorMod((int) Math.floor(player.x), 16)
                + " " + Math.floorMod((int) Math.floor(player.y), 16)
                + " " + Math.floorMod((int) Math.floor(player.z), 16)
                + "   music: " + musicLabel());

        ui.flush();
        for (String s : lines) {
            ui.text(4, y + 1, s, 1.0f, 0, 0, 0, 0.85f);
            ui.text(3, y, s, 1.0f, 0.45f, 1, 0.55f, 0.92f);   // R3 green accent
            ui.flush();
            y += 10;
        }

        // right column: the version string
        String ver = "AtlasCraft " + Config.VERSION + " (R3)";
        ui.text(w - ui.textWidth(ver, 1.0f) - 4, 5, ver, 1.0f, 0, 0, 0, 0.85f);
        ui.text(w - ui.textWidth(ver, 1.0f) - 5, 4, ver, 1.0f, 0.45f, 1, 0.55f, 0.92f);
        ui.flush();
    }

    private static String weatherText(Game g) {
        try {
            com.mineclone.world.Weather we = g.weather;
            return we.state.name().toLowerCase();
        } catch (Throwable t) {
            return "-";
        }
    }

    private static String musicLabel() {
        try {
            com.mineclone.audio.MusicPlayer mp = com.mineclone.audio.MusicPlayer.shared();
            int d = mp.currentDiscForTest();
            return d >= 0 ? ("disc " + com.mineclone.world.MusicBlocks.discName(d))
                    : "ambient";
        } catch (Throwable t) {
            return "-";
        }
    }

    // ------------------------------------------------------------------
    // reflection access to Game's private state (read-only, fail-soft)
    // ------------------------------------------------------------------

    private static final Map<String, Field> FIELDS = new HashMap<>();

    private static Object field(Game g, String name) {
        Field f = FIELDS.get(name);
        if (f == null) {
            try {
                f = Game.class.getDeclaredField(name);
                f.setAccessible(true);
            } catch (Throwable t) {
                FIELDS.put(name, null);
                return null;
            }
            FIELDS.put(name, f);
        }
        if (f == null) return null;
        try {
            return f.get(g);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String modeName(Game g) {
        Object m = field(g, "mode");
        return m instanceof Enum<?> e ? ((Enum<?>) e).name() : "";
    }

    private static double dayTime(Game g) {
        Object d = field(g, "dayTime");
        return d instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static int mobCount(Game g) {
        List<?> l = (List<?>) field(g, "mobs");
        return l != null ? l.size() : 0;
    }

    private static int itemCount(Game g) {
        List<?> l = (List<?>) field(g, "items");
        return l != null ? l.size() : 0;
    }

    // ------------------------------------------------------------------
    // mouse cache (Game.mouseGui() is private; input patches feed us)
    // ------------------------------------------------------------------

    private static double[] mouseCache = null;

    private static void noteMouse(double[] m) {
        if (m == null) return;
        if (mouseCache == null) mouseCache = new double[2];
        mouseCache[0] = m[0];
        mouseCache[1] = m[1];
    }

    private static double[] uiMouse() {
        return mouseCache;
    }
}
