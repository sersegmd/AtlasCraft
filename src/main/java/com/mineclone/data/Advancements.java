package com.mineclone.data;

import com.mineclone.inventory.Items;
import com.mineclone.render.SpriteTexture;
import com.mineclone.render.UiRenderer;
import com.mineclone.util.Events;
import com.mineclone.world.Block;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Advancement registry (data/advancements.json) + the vanilla top-right
 * toast UI. Triggers are fed by the VanillaData facade (obtain / place /
 * kill / ate); completing an advancement queues a toast that slides in,
 * stays ~5 s and slides out again. Up to two toasts show at once, exactly
 * like the classic advancement popups.
 */
public final class Advancements {
    private Advancements() {
    }

    /** One trigger of an advancement ("obtain", "obtain_tag", "place", "kill", "ate"). */
    private static final class Trigger {
        final String type;
        final Set<Integer> ids = new HashSet<>();
        final String tag;
        final Set<String> mobs = new HashSet<>();

        Trigger(String type, Object idsRaw, String tag, List<Object> mobsRaw) {
            this.type = type;
            this.tag = tag;
            if (idsRaw != null) {
                for (Object o : Data.asList(idsRaw)) ids.add(Data.asId(o));
            }
            for (Object o : Data.asList(mobsRaw)) mobs.add(Data.asStr(o, "").toLowerCase());
        }

        boolean matchesObtain(int id) {
            if (type.equals("obtain")) return ids.contains(id);
            if (type.equals("obtain_tag")) {
                return tag != null && Tags.itemIn(id, tag.startsWith("#") ? tag.substring(1) : tag);
            }
            return false;
        }

        boolean matchesPlace(int id) {
            return type.equals("place") && (ids.isEmpty() || ids.contains(id));
        }

        boolean matchesKill(String mob) {
            if (!type.equals("kill")) return false;
            return mobs.isEmpty() || mobs.contains(mob == null ? "" : mob.toLowerCase());
        }

        boolean matchesAte() {
            return type.equals("ate");
        }
    }

    private static final class Def {
        final String key;
        final String title;
        final String description;
        final int icon;
        final boolean challenge;
        final List<Trigger> triggers;

        Def(String key, String title, String description, int icon,
            boolean challenge, List<Trigger> triggers) {
            this.key = key;
            this.title = title;
            this.description = description;
            this.icon = icon;
            this.challenge = challenge;
            this.triggers = triggers;
        }
    }

    /** One on-screen toast with its animation clock. */
    private static final class Toast {
        final Def def;
        double age;

        Toast(Def def) {
            this.def = def;
        }
    }

    private static final Map<String, Def> DEFS = new LinkedHashMap<>();
    private static final Set<String> DONE = new HashSet<>();
    private static final Deque<Toast> PENDING = new ArrayDeque<>();
    private static final List<Toast> ACTIVE = new ArrayList<>();

    private static final double SLIDE_IN = 0.35;
    private static final double HOLD = 5.0;
    private static final double SLIDE_OUT = 0.35;
    private static final double TOTAL = SLIDE_IN + HOLD + SLIDE_OUT;
    private static final int MAX_ACTIVE = 2;

    private static volatile boolean loaded = false;

    /** Events subscription flag (fish/coral pickups, wither + raid kills). */
    private static volatile boolean listenersAdded = false;

    static synchronized void ensure() {
        if (loaded) return;
        loaded = true;
        ensureListeners();
        for (Map.Entry<String, Object> e : Data.asMap(Data.advancements().get("advancements")).entrySet()) {
            Map<String, Object> a = Data.asMap(e.getValue());
            List<Trigger> triggers = new ArrayList<>();
            for (Object o : Data.asList(a.get("triggers"))) {
                Map<String, Object> t = Data.asMap(o);
                triggers.add(new Trigger(Data.asStr(t.get("type"), ""),
                        t.containsKey("id") ? List.of(t.get("id")) : t.get("ids"),
                        Data.asStr(t.get("tag"), null),
                        Data.asList(t.get("mobs"))));
            }
            DEFS.put(e.getKey(), new Def(e.getKey(),
                    Data.asStr(a.get("title"), e.getKey()),
                    Data.asStr(a.get("description"), ""),
                    Data.asId(a.get("icon")),
                    "challenge".equals(Data.asStr(a.get("frame"), "task")),
                    triggers));
        }
    }

    // ---- triggers (called from the VanillaData facade) ----------------------------

    /**
     * R3: completes an advancement by key regardless of its triggers (used
     * for the manual triggers: fish, coral, raid won, wither, horse tame,
     * brush, seasons, musician, glider - the gameplay hooks live in the
     * owning systems and call VanillaData.triggerAdvancement).
     */
    static void trigger(String key) {
        ensure();
        Def def = DEFS.get(key);
        if (def != null) complete(def);
    }

    /** Seasons the player has experienced ("Season Traveler" needs all 4). */
    private static final Set<String> SEASONS_SEEN = new HashSet<>();

    /** HudOverlay reports every season name it displays via the facade. */
    static void noteSeason(String name) {
        if (name == null || name.isBlank()) return;
        String s = name.toLowerCase().trim();
        if (SEASONS_SEEN.add(s) && SEASONS_SEEN.size() >= 4) {
            trigger("r3/seasons");
        }
    }

    /** Rolling raid-kill window for the "Iron Will" approximation. */
    private static long firstRaidKillMs = -1;
    private static int raidKills;

    /**
     * Subscribes the string-match triggers to the event bus (once). Purely
     * additive: the classic obtain/place/kill/ate facade paths stay wired.
     */
    private static void ensureListeners() {
        if (listenersAdded) return;
        listenersAdded = true;
        Events.subscribe(Events.Type.ITEM_COLLECTED, detail -> {
            String d = detail == null ? "" : detail.toLowerCase();
            if (d.contains("cod") || d.contains("salmon")
                    || d.contains("tropical fish") || d.contains("pufferfish")) {
                trigger("r3/fisherman");
            }
            if (d.contains("coral")) trigger("r3/reef");
        });
        Events.subscribe(Events.Type.MOB_KILLED, detail -> {
            String d = detail == null ? "" : detail.toLowerCase();
            if (d.contains("wither")) trigger("r3/wither");
            // "Iron Will": 5 raid-mob kills inside a 90 s window ~= a beaten raid
            if (d.contains("pillager") || d.contains("ravager") || d.contains("vindicator")
                    || d.contains("evoker") || d.contains("witch")) {
                long now = System.currentTimeMillis();
                if (firstRaidKillMs < 0 || now - firstRaidKillMs > 90_000) {
                    firstRaidKillMs = now;
                    raidKills = 0;
                }
                if (++raidKills >= 5) trigger("r3/ironwill");
            }
        });
    }

    static void obtain(int itemId) {
        ensure();
        int u = itemId;
        if (u == 0) return;
        for (Def def : DEFS.values()) {
            for (Trigger t : def.triggers) {
                if (t.matchesObtain(u)) {
                    complete(def);
                    break;
                }
            }
        }
    }

    static void place(int blockId) {
        ensure();
        int u = blockId;
        if (u == 0) return;
        for (Def def : DEFS.values()) {
            for (Trigger t : def.triggers) {
                if (t.matchesPlace(u)) {
                    complete(def);
                    break;
                }
            }
        }
    }

    static void kill(String mobType) {
        ensure();
        for (Def def : DEFS.values()) {
            for (Trigger t : def.triggers) {
                if (t.matchesKill(mobType)) {
                    complete(def);
                    break;
                }
            }
        }
    }

    static void ate() {
        ensure();
        for (Def def : DEFS.values()) {
            for (Trigger t : def.triggers) {
                if (t.matchesAte()) {
                    complete(def);
                    break;
                }
            }
        }
    }

    private static void complete(Def def) {
        if (DONE.add(def.key)) {
            PENDING.add(new Toast(def));
        }
    }

    /** Real vanilla toast frame (notification/1.png), cached. */
    private static SpriteToastFrame toastFrame;

    /** Lazy holder (SpriteTexture.get must run after GL init). */
    private static final class SpriteToastFrame {
        final SpriteTexture sprite;
        SpriteToastFrame() { this.sprite = SpriteTexture.get(
                "/assets/mc26/gui/sprites/notification/1.png"); }
    }

    // ---- animation + rendering -------------------------------------------------------

    /** Advances the toast animations; called every frame. */
    static void tick(double dt) {
        ensure();
        for (int i = ACTIVE.size() - 1; i >= 0; i--) {
            Toast t = ACTIVE.get(i);
            t.age += dt;
            if (t.age >= TOTAL) ACTIVE.remove(i);
        }
        while (ACTIVE.size() < MAX_ACTIVE && !PENDING.isEmpty()) {
            ACTIVE.add(PENDING.poll());
        }
    }

    /** Draws the stacked toasts at the top-right edge (vanilla position). */
    static void render(UiRenderer ui) {
        ensure();
        if (ACTIVE.isEmpty()) return;
        int guiW = ui.guiW();
        float y = 4;
        for (Toast t : ACTIVE) {
            float w = toastWidth(ui, t);
            double p = progress(t);                     // 0 hidden right, 1 shown
            float x = guiW - w - 3 + (float) ((1 - p) * (w + 6));
            if (p > 0.001) drawToast(ui, t, x, y, w);
            y += toastH() + 4;
        }
        ui.flush();                                     // text/labels queued above
    }

    /** Slide progress of a toast: 0..1 (eased in, held, eased out). */
    private static double progress(Toast t) {
        if (t.age < SLIDE_IN) return easeOut(t.age / SLIDE_IN);
        if (t.age > SLIDE_IN + HOLD) return 1 - easeIn((t.age - SLIDE_IN - HOLD) / SLIDE_OUT);
        return 1;
    }

    private static float easeOut(double p) {
        p = Math.max(0, Math.min(1, p));
        return (float) (1 - (1 - p) * (1 - p));
    }

    private static float easeIn(double p) {
        p = Math.max(0, Math.min(1, p));
        return (float) (p * p);
    }

    private static float toastH() {
        return 30;
    }

    private static float toastWidth(UiRenderer ui, Toast t) {
        float labelW = ui.textWidth(t.def.challenge ? "Challenge Complete!" : "Advancement made!", 0.8f);
        float titleW = ui.textWidth(t.def.title, 1f);
        return Math.max(96, 30 + Math.max(labelW, titleW) + 10);
    }

    /** One toast panel: dark background, colored frame, icon, two text rows. */
    private static void drawToast(UiRenderer ui, Toast t, float x, float y, float w) {
        float h = toastH();
        float fr, fg, fb;                                // frame color by frame type
        if (t.def.challenge) {
            fr = 0.72f; fg = 0.30f; fb = 0.90f;
        } else {
            fr = 0.55f; fg = 0.55f; fb = 0.60f;
        }
        // REAL vanilla notification frame when the pack provides it
        // (9-slice, drawn first so texts/icons sit on top of it)
        SpriteTexture frame = null;
        try {
            if (toastFrame == null) toastFrame = new SpriteToastFrame();
            frame = toastFrame.sprite;
        } catch (Throwable ignored) { }
        if (frame != null) {
            ui.nineSlice(frame, x, y, w, h, 6, 1f);
        } else {
            // background + frame (off-screen parts are clipped by the viewport)
            ui.quad(x, y, w, h, 0.10f, 0.10f, 0.12f, 0.88f);
            ui.quad(x, y, w, 1, fr, fg, fb, 0.95f);
            ui.quad(x, y + h - 1, w, 1, fr, fg, fb, 0.95f);
            ui.quad(x, y, 1, h, fr, fg, fb, 0.95f);
            ui.quad(x + w - 1, y, 1, h, fr, fg, fb, 0.95f);
        }
        // texts
        String label = t.def.challenge ? "Challenge Complete!" : "Advancement made!";
        ui.text(x + 30, y + 6, label, 0.8f, 1f, 1f, 0.5f, 1f);
        ui.text(x + 30, y + 16, t.def.title, 1f, 1f, 1f, 1f, 1f);
        // icon (flushes the queued quads first, then draws the atlas tile)
        drawIcon(ui, x + 7, y + 7, 16, t.def.icon);
    }

    /** Item icon like the HUD: isometric cube for blocks, flat tile for items. */
    private static void drawIcon(UiRenderer ui, float x, float y, float size, int id) {
        int u = id;
        if (u == 0) return;
        if (u >= Items.ITEM_BASE) {
            int tile = Items.iconTile(u);
            if (tile >= 0) ui.texQuad(x, y, size, size, tile, 1f);
            return;
        }
        Block b = Block.registered(u) ? Block.by(u) : null;
        if (b == null) return;
        if (b.shape == Block.SHAPE_CUBE && b.texTop >= 0 && b.texSide >= 0) {
            ui.texIsoBlock(x + size / 2f, y + size / 2f, size * 0.92f, b.texTop, b.texSide);
        } else if (b.texIcon >= 0) {
            ui.texQuad(x, y, size, size, b.texIcon, 1f);
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------

    /** Clears progress and toasts (new world). Definitions stay loaded. */
    static void reset() {
        ensure();
        DONE.clear();
        PENDING.clear();
        ACTIVE.clear();
        SEASONS_SEEN.clear();
        raidKills = 0;
        firstRaidKillMs = -1;
    }

    // ---- QA hooks ------------------------------------------------------------------

    /** True when the given advancement key is completed (headless check). */
    static boolean doneForTest(String key) {
        ensure();
        return DONE.contains(key);
    }

    /** Number of R3 achievement definitions (r3/* keys). */
    static int r3DefCountForTest() {
        ensure();
        int n = 0;
        for (String k : DEFS.keySet()) if (k.startsWith("r3/")) n++;
        return n;
    }

    /** QA: forgets one completion so a trigger can be re-verified. */
    static void uncompleteForTest(String key) {
        ensure();
        DONE.remove(key);
    }

    // ---- alpha 0.2.6: Advancements screen snapshot --------------------------------

    /** Read-only row for the in-game Advancements screen. */
    public static final class AdvView {
        public final String key, title, description;
        public final int icon;
        public final boolean challenge, done;
        AdvView(Def d, boolean done) {
            this.key = d.key;
            this.title = d.title;
            this.description = d.description;
            this.icon = d.icon;
            this.challenge = d.challenge;
            this.done = done;
        }
    }

    /** Stable-order snapshot of every advancement with its completion flag. */
    public static synchronized java.util.List<AdvView> snapshot() {
        ensure();
        java.util.List<AdvView> out = new ArrayList<>();
        for (Def d : DEFS.values()) out.add(new AdvView(d, DONE.contains(d.key)));
        return out;
    }

    /** Completed / total, for the screen header. */
    public static synchronized int[] progress() {
        ensure();
        return new int[] {DONE.size(), DEFS.size()};
    }
}
