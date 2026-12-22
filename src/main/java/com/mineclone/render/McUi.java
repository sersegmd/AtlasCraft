package com.mineclone.render;

/**
 * Vanilla widget library: classic buttons, text fields, sliders, checkboxes,
 * tabs and scrollbars drawn from the real Minecraft sprites, in GUI-pixel
 * space, through the existing {@link UiRenderer} primitive path.
 *
 * All coordinates are GUI units (integer-scaled like the rest of the UI).
 * Widgets only DRAW - hit-testing stays with the callers (same rects they
 * register for click dispatch).
 *
 * Vanilla constants reproduced here:
 *  - button 200x20 base sprite, nine-slice border 3, label centered with
 *    the bitmap font at (h-8)/2, white text + color/4 shadow, hover =
 *    highlighted sprite + 0xFFFFA0 text, disabled = grey sprite + 0xA0A0A0
 *  - text field 200x20 sprite stretched, 4 px inner padding, hint 0xA0A0A0
 *  - slider track 200x20 + 8 px wide handle, label inside
 *  - tabs attached to a dark header band (Create World)
 *  - scroller sprite for list scrollbars
 */
public final class McUi {
    private McUi() {
    }

    /** Classic button height (GUI px). */
    public static final int BTN_H = 20;
    /** Vanilla text colors. */
    public static final float[] WHITE   = {1f, 1f, 1f};
    public static final float[] HOVER   = {1f, 1f, 0xA0 / 255f};   // 0xFFFFA0
    public static final float[] GREY    = {0xA0 / 255f, 0xA0 / 255f, 0xA0 / 255f};
    public static final float[] SHADOW  = {0.25f, 0.25f, 0.25f};   // white/4

    /** The vanilla bitmap font (null => callers fall back to ui.text). */
    public static McFont font() {
        return McFont.get();
    }

    /** Width of a string in GUI px (vanilla font, scale 1). */
    public static float textWidth(String s) {
        McFont f = font();
        return f != null ? f.width(s) : UiRenderer.measure(s, 1f);
    }

    // ---- Button --------------------------------------------------------------

    /**
     * Classic 200x20-based button: grey textured sprite nine-sliced to
     * (w x h), centered bitmap-font label with shadow. Disabled buttons
     * render grey and register nothing (callers only hit-test enabled ones).
     */
    public static void button(UiRenderer ui, float x, float y, float w, float h,
                              String label, boolean enabled, boolean hover,
                              boolean pressed) {
        ui.flush();
        if (!enabled) {
            ui.nineSlice(McAssets.buttonDisabled(), x, y, w, h, 3, 1f);
        } else {
            ui.nineSlice(hover ? McAssets.buttonHighlighted() : McAssets.button(),
                    x, y, w, h, 3, 1f);
        }
        ui.flush();
        float lw = textWidth(label);
        float tx = x + (w - lw) / 2f;
        float ty = y + (h - McFont.CELL) / 2f + (pressed ? 1 : 0);
        McFont f = font();
        if (f != null) {
            if (enabled) {
                float[] c = hover ? HOVER : WHITE;
                f.drawShadowed(ui, tx, ty, label, 1f, c[0], c[1], c[2], 1f);
            } else {
                f.drawShadowed(ui, tx, ty, label, 1f, GREY[0], GREY[1], GREY[2], 1f);
            }
        } else {
            // fallback renderer keeps the old two-pass shadow style
            if (enabled) {
                ui.text(tx + 1, ty + 1, label, 1f, 0.14f, 0.14f, 0.16f, 0.9f);
                ui.text(tx, ty, label, 1f, 1f, hover ? 0.95f : 1f, hover ? 0.6f : 1f, 1f);
            } else {
                ui.text(tx + 1, ty + 1, label, 1f, 0.20f, 0.20f, 0.22f, 0.7f);
                ui.text(tx, ty, label, 1f, GREY[0], GREY[1], GREY[2], 0.85f);
            }
        }
    }

    // ---- Text field -----------------------------------------------------------

    /**
     * Vanilla EditBox look: text_field sprite stretched (white border when
     * focused), 4 px inner padding, white text with shadow, grey hint when
     * empty, blinking 1 px cursor. Long text scrolls so the tail (and the
     * cursor) stays visible.
     */
    public static void textField(UiRenderer ui, float x, float y, float w, float h,
                                 String text, String hint, boolean focused,
                                 boolean cursorOn) {
        ui.flush();
        ui.nineSlice(focused ? McAssets.textFieldHighlighted() : McAssets.textField(),
                x, y, w, h, 1, 1f);
        ui.flush();
        McFont f = font();
        float pad = 4f;
        float ty = y + (h - McFont.CELL) / 2f;
        float maxW = w - pad * 2f - 2f;

        if (f == null) {
            // fallback: dark field with the legacy renderer
            ui.quad(x + 1, y + 1, w - 2, h - 2, 0, 0, 0, 0.9f);
            if ((text == null || text.isEmpty()) && hint != null) {
                ui.text(x + pad, ty, hint, 1f, 0.55f, 0.57f, 0.63f, 0.9f);
            } else {
                ui.text(x + pad, ty, text, 1f, 1, 1, 1, 0.95f);
            }
            if (focused && cursorOn) {
                float cx = x + pad + ui.textWidth(text, 1f);
                ui.quad(Math.min(cx, x + w - pad), y + 4, 1, h - 8, 1, 1, 1, 0.9f);
            }
            return;
        }

        String shown = text == null ? "" : text;
        if (f.width(shown) > maxW) {
            // scroll: keep the tail visible (vanilla scrolls to the cursor)
            while (shown.length() > 1 && f.width(shown) > maxW) {
                shown = shown.substring(1);
            }
        }
        if (shown.isEmpty() && hint != null && !hint.isEmpty()) {
            f.draw(ui, x + pad, ty, hint, 1f, GREY[0], GREY[1], GREY[2], 1f);
        } else {
            f.drawShadowed(ui, x + pad, ty, shown, 1f, 1f, 1f, 1f, 1f);
        }
        if (focused && cursorOn) {
            float cx = Math.min(x + pad + f.width(shown) + 1, x + w - pad);
            ui.quad(cx, y + 4, 1, h - 8, 0xCF / 255f, 0xCF / 255f, 0xCF / 255f, 1f);
        }
    }

    // ---- Slider ---------------------------------------------------------------

    /**
     * Vanilla slider: track sprite stretched to (w x 20), 8 px handle at
     * knob fraction t (0..1), centered "label: value" text inside.
     */
    public static void slider(UiRenderer ui, float x, float y, float w, float t,
                              String label, String valueText, boolean hover) {
        ui.flush();
        ui.nineSlice(McAssets.slider(), x, y, w, BTN_H, 1, 1f);
        t = Math.max(0f, Math.min(1f, t));
        float kx = x + (w - 8) * t;
        ui.nineSlice(hover ? McAssets.sliderHandleHighlighted()
                           : McAssets.sliderHandle(),
                kx, y, 8, BTN_H, 1, 1f);
        ui.flush();
        String text = label + ": " + valueText;
        McFont f = font();
        if (f != null) {
            f.drawShadowed(ui, x + (w - f.width(text)) / 2f,
                    y + (BTN_H - McFont.CELL) / 2f, text, 1f, 1, 1, 1, 1f);
        } else {
            float tw = ui.textWidth(text, 1f);
            ui.text(x + (w - tw) / 2f + 1, y + BTN_H / 2f - 4 + 1, text, 1f,
                    0.14f, 0.14f, 0.16f, 0.9f);
            ui.text(x + (w - tw) / 2f, y + BTN_H / 2f - 4, text, 1f, 1, 1, 1, 0.95f);
        }
    }

    // ---- Checkbox ---------------------------------------------------------------

    /** 20x20 vanilla checkbox sprite (hover adds a subtle highlight). */
    public static void checkbox(UiRenderer ui, float x, float y,
                                boolean selected, boolean hover) {
        ui.flush();
        ui.drawSprite(selected ? McAssets.checkboxSelected() : McAssets.checkbox(),
                x, y, 20, 20, 1f);
        if (hover) {
            ui.quad(x + 1, y + 1, 18, 18, 1, 1, 1, 0.12f);
        }
        ui.flush();
    }

    // ---- Create World tabs -------------------------------------------------------

    /**
     * Vanilla header band for the tab row (dark translucent gradient).
     * Drawn behind the tabs, {@code h} GUI px tall, full screen width.
     */
    public static void tabHeaderBand(UiRenderer ui, float y, float h, float w) {
        // gradient: near-opaque black at the top fading toward the widgets
        ui.quad(0, y, w, h * 0.45f, 0, 0, 0, 0.88f);
        ui.quad(0, y + h * 0.45f, w, h * 0.55f, 0, 0, 0, 0.62f);
        ui.flush();
    }

    /**
     * One tab of the Create World header: bright textured body + white
     * label when selected, dark translucent body + grey label otherwise.
     * Selected tabs hang 1 px into the band (vanilla "attached" look).
     */
    public static void tab(UiRenderer ui, float x, float y, float w, float h,
                           String label, boolean selected, boolean hover) {
        ui.flush();
        if (selected) {
            ui.nineSlice(McAssets.button(), x, y, w, h + 1, 3, 1f);
        } else {
            ui.quad(x, y, w, h, 0, 0, 0, hover ? 0.55f : 0.42f);
            ui.quad(x, y, w, 1, 0, 0, 0, 0.8f);
            ui.quad(x, y, 1, h, 0, 0, 0, 0.8f);
            ui.quad(x + w - 1, y, 1, h, 0, 0, 0, 0.8f);
            ui.quad(x, y + h - 1, w, 1, 0, 0, 0, 0.8f);
        }
        ui.flush();
        float ty = y + (h - McFont.CELL) / 2f;
        McFont f = font();
        if (f != null) {
            float tx = x + (w - f.width(label)) / 2f;
            if (selected) {
                f.drawShadowed(ui, tx, ty, label, 1f, 1, 1, 1, 1f);
            } else {
                f.drawShadowed(ui, tx, ty, label, 1f, GREY[0], GREY[1], GREY[2], 1f);
            }
        } else {
            ui.text(x + (w - ui.textWidth(label, 1f)) / 2f, ty, label, 1f,
                    1, 1, 1, selected ? 1f : 0.7f);
        }
    }

    // ---- Scrollbar ---------------------------------------------------------------

    /**
     * Vanilla list scrollbar: dark track + the scroller sprite as the thumb
     * (6 px wide, min 32 px tall), position from {@code scroll} within
     * {@code total - visible} rows.
     */
    public static void scroller(UiRenderer ui, float x, float y, float w, float h,
                                int total, int visible, int scroll) {
        if (total <= visible || visible <= 0) return;
        float thumbH = Math.max(32f, h * visible / (float) total);
        if (thumbH > h) thumbH = h;
        float t = total > visible ? (float) scroll / (total - visible) : 0f;
        float thumbY = y + (h - thumbH) * t;
        ui.flush();
        ui.quad(x, y, w, h, 0, 0, 0, 0.35f);
        ui.drawSpriteUV(McAssets.scroller(), x, thumbY, w, thumbH,
                0, 0, 1, Math.min(1f, thumbH / 32f), 1f);
        ui.flush();
    }

    // ---- Tooltip panel -------------------------------------------------------------

    /**
     * Vanilla tooltip panel: dark fill stretched from the 84px interior of
     * tooltip_background.png plus the 1 px purple gradient frame ring
     * (frame sprite nine-sliced 10, exactly like the original renderer).
     * (x, y, w, h) = the text box; the ring lands 1 px outside it.
     */
    public static void tooltipPanel(UiRenderer ui, float x, float y, float w, float h) {
        ui.flush();
        SpriteTexture bg = McAssets.tooltipBackground();
        if (bg != null) {
            ui.drawSpriteUV(bg, x, y, w, h, 0.08f, 0.08f, 0.92f, 0.92f, 1f);
        } else {
            ui.quad(x, y, w, h, 0.063f, 0f, 0.063f, 0.94f);
        }
        ui.flush();
        SpriteTexture frame = McAssets.tooltipFrame();
        if (frame != null) {
            ui.nineSlice(frame, x - 10, y - 10, w + 20, h + 20, 10, 1f);
            ui.flush();
        }
    }
}
