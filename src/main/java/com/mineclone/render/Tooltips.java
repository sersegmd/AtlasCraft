package com.mineclone.render;

import com.mineclone.inventory.ItemStack;
import com.mineclone.inventory.Items;
import com.mineclone.world.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Vanilla-style item tooltips for inventory screens.
 *
 * Visuals: the classic tooltip panel - dark #100010 fill stretched from
 * tooltip_background.png with the 1 px purple gradient frame ring around it
 * (McUi.tooltipPanel), white item-name row, 0xA0A0A0 stat rows and the
 * enchant-purple rows - all drawn with the vanilla bitmap font + shadow.
 *
 * Flow per inventory screen frame: the caller clears tracking with
 * {@link #clearTracked()}, calls {@link #track} for each hovered slot
 * that has content, and finally calls {@link #render} right before the
 * held cursor stack is drawn (so the held stack paints on top of the
 * tooltip). The caller owns the GL batches; this class only enqueues
 * quads/text via {@link UiRenderer} and never flushes.
 *
 * Tooltip content is produced by the pure function {@link #linesFor},
 * which is testable without a GL context.
 */
public final class Tooltips {
    /** Text color of enchantment lines (vanilla enchant purple). */
    private static final float EN_R = 0.64f, EN_G = 0.30f, EN_B = 0.94f;

    /** Text color of non-title lines (vanilla grey 0xA0A0A0). */
    private static final float TX_R = 0xA0 / 255f, TX_G = 0xA0 / 255f, TX_B = 0xA0 / 255f;
    /** Horizontal padding left/right of the box, in GUI units. */
    private static final float PAD_X = 3.0f;
    /** Vertical padding top/bottom of the box, in GUI units. */
    private static final float PAD_Y = 3.0f;
    /** Line height, in GUI units (title lines use the same height). */
    private static final float LINE_H = 10.0f;

    /** Hovered slot rect (informational; render() positions from the mouse). */
    private static float slotX, slotY, slotW, slotH;
    /** Item id of the last tracked slot. */
    private static int trackedId;
    /** Stack of the last tracked slot (null when nothing tracked). */
    private static ItemStack trackedStack;
    /** Optional extra row set alongside track() (recipe needs summary). */
    private static String subline;

    /** One tooltip row. */
    public static final class Line {
        /** Row text, already formatted (no dynamic data). */
        public final String text;
        /** True for the item-name row (drawn white; others light gray). */
        public final boolean title;
        /** True for enchantment rows (drawn purple, vanilla style). */
        public final boolean purple;

        /** Builds one row. */
        public Line(String text, boolean title) {
            this(text, title, false);
        }

        /** Builds one row with an explicit enchant-purple flag. */
        public Line(String text, boolean title, boolean purple) {
            this.text = text;
            this.title = title;
            this.purple = purple;
        }

        @Override
        public String toString() {
            return (title ? "[title] " : "") + text;
        }
    }

    private Tooltips() {
    }

    /**
     * Pure function: all tooltip rows for an id/stack (empty list = no tooltip).
     * Row order: name, type, mining, damage, armor, food, durability, light,
     * max stack. Skips empty stacks; a null stack is treated as pristine
     * (damage 0) for the durability row.
     */
    public static List<Line> linesFor(int id, ItemStack st) {
        List<Line> out = new ArrayList<>();
        if (st != null && st.isEmpty()) return out;

        int u = id;
        Items.Item it = Items.def(id);
        // A "plain block" is an id that is not a non-block item but maps to a
        // real registered block (item ids overlap the block id range above 160,
        // so the item registry - not the raw range - is the reliable test).
        boolean plainBlock = it == null && u >= 1 && u < Block.COUNT
                && Block.by(id) != Block.by(Block.AIR);
        Items.ToolType tt = Items.toolType(id);

        // 1. Name (title row).
        out.add(new Line(Items.nameOf(id), true));

        // 1b. Enchantment (purple vanilla-style line, e.g. "Sharpness II").
        if (st != null && st.enchantId > 0) {
            out.add(new Line(enchantName(st.enchantId) + " " + roman(st.enchantLevel),
                    false, true));
        }

        // 1c. Potion effect line ("Effect: Speed +30% (90s)").
        if (Items.isPotion(id)) {
            out.add(new Line("Effect: " + potionEffectText(id), false));
        }

        // 2. Type: tool family, weapon, ranged, armor, food, block, item.
        out.add(new Line("Type: " + typeOf(tt, it, plainBlock, id), false));

        // 3. Mining: tool speed for mining tools, break time for plain blocks.
        switch (tt) {
            case PICKAXE, AXE, SHOVEL, HOE -> out.add(new Line("Mining Speed: x" + it.tierSpeed, false));
            default -> {
                if (plainBlock) {
                    float secs = Block.breakSeconds(id);
                    out.add(new Line(secs >= 0 ? "Break Time: " + num1(secs) + "s"
                            : "Break Time: Unbreakable", false));
                }
                // SWORD/BOW/NONE: no mining row.
            }
        }

        // 4. Weapon damage (only when the item adds a bonus over the punch).
        if (it != null && it.attackBonus > 0) {
            out.add(new Line("Damage: " + Items.attackDamage(id), false));
        }

        // 5. Armor points.
        if (Items.isArmor(id)) {
            out.add(new Line("Armor: +" + Items.defense(id), false));
        }

        // 6. Food: item registry first, block registry as fallback (the
        // game's foods are pseudo-blocks, mirrored into the item registry).
        float food = 0f;
        if (it != null && it.food > 0) {
            food = it.food;
        } else if (Block.by(id).food > 0) {
            food = Block.by(id).food;
        }
        if (food > 0) {
            out.add(new Line("Food: +" + num(food) + " Hunger", false));
        }

        // 7. Durability (used durability clamped into [0, maxDurability]).
        int maxDur = Items.maxDurability(id);
        if (maxDur > 0) {
            int dmg = st == null ? 0 : st.dmg;
            dmg = Math.max(0, Math.min(maxDur, dmg));
            out.add(new Line("Durability: " + (maxDur - dmg) + "/" + maxDur, false));
        }

        // 8. Light emission (blocks only; items fall back to air = 0).
        if (Block.by(id).lightEmission > 0) {
            out.add(new Line("Light: " + Block.by(id).lightEmission, false));
        }

        // 9. Max stack size.
        out.add(new Line("Max Stack: " + Items.maxStack(id), false));

        return out;
    }

    /** Type-row label for the given id: tool family, weapon, ranged, armor,
     *  food, block or generic item. */
    private static String typeOf(Items.ToolType tt, Items.Item it, boolean plainBlock, int id) {
        switch (tt) {
            case PICKAXE: return "Tool (Pickaxe)";
            case AXE:     return "Tool (Axe)";
            case SHOVEL:  return "Tool (Shovel)";
            case HOE:     return "Tool (Hoe)";
            case SWORD:   return "Weapon";
            case BOW:     return "Ranged";
            default: {
                if (Items.isArmor(id)) return "Armor";
                if (id == Items.WATER_BUCKET || id == Items.LAVA_BUCKET) return "Fluid Container";
                if (id == Items.MINECART) return "Vehicle";
                if (Items.isPotion(id)) return "Potion";
                if (it != null && it.food > 0) return "Food";
                if (Block.by(id).food > 0) return "Food";
                if (plainBlock) return "Block";
                return "Item";
            }
        }
    }

    /** Enchantment display name for a stored enchant id. */
    private static String enchantName(int enchantId) {
        return switch (enchantId) {
            case ItemStack.ENCH_SHARPNESS  -> "Sharpness";
            case ItemStack.ENCH_EFFICIENCY -> "Efficiency";
            case ItemStack.ENCH_PROTECTION -> "Protection";
            case ItemStack.ENCH_UNBREAKING -> "Unbreaking";
            default -> "Enchanted";
        };
    }

    /** Roman numeral for enchant levels (1..3; falls back to the digit). */
    private static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            default -> String.valueOf(level);
        };
    }

    /** Human-readable effect summary for a potion id (tooltip row). */
    private static String potionEffectText(int id) {
        if (id == Items.POTION_WATER) return "None (brewing base)";
        if (id == Items.POTION_SPEED) return "Speed +30% (90s)";
        if (id == Items.POTION_STRENGTH) return "Strength +50% (90s)";
        if (id == Items.POTION_REGEN) return "Regeneration +1 HP/2.5s (45s)";
        if (id == Items.POTION_NIGHT_VISION) return "Night Vision (120s)";
        if (id == Items.POTION_FIRE_RES) return "Fire Resistance (90s)";
        return "Unknown";
    }

    /**
     * Called when the mouse is over a slot with content (record hover rect +
     * item). The last track() call of a frame wins: only one tooltip is drawn.
     */
    public static void track(float x, float y, float w, float h, int id, ItemStack st) {
        slotX = x;
        slotY = y;
        slotW = w;
        slotH = h;
        trackedId = id;
        trackedStack = st;
        subline = null;
    }

    /** Optional extra grey row appended under the tracked item's name
     *  (alpha 0.2.6: recipe book "Needs: ..." summaries). */
    public static void subline(String text) {
        subline = text == null || text.isBlank() ? null : text;
    }

    /** Reset per frame before slots are drawn. */
    public static void clearTracked() {
        slotX = slotY = slotW = slotH = 0f;
        trackedId = 0;
        trackedStack = null;
        subline = null;
    }

    /**
     * Draws the tooltip box for the currently hovered slot (if any) near the
     * mouse, clamped on screen. Only enqueues quads/text; the caller flushes.
     */
    public static void render(UiRenderer ui, double[] mouseGui) {
        if (trackedStack == null || trackedStack.isEmpty() || mouseGui == null
                || mouseGui.length < 2) {
            return;
        }
        List<Line> lines = linesFor(trackedId, trackedStack);
        if (subline != null) lines.add(new Line(subline, false));
        if (lines.isEmpty()) return;

        // Box size: widest row plus padding, one line height per row.
        float fScale = 1.0f;
        float w = 0f;
        for (Line l : lines) {
            w = Math.max(w, ui.textWidth(l.text, fScale));
        }
        w += PAD_X * 2f;
        float h = lines.size() * LINE_H + PAD_Y * 2f;

        // Position right of the cursor, slightly above it, then clamp.
        float x = (float) mouseGui[0] + 6f;
        float y = (float) mouseGui[1] - 8f;
        if (x + w > ui.guiW() - 2) x = ui.guiW() - 2 - w;   // keep 2px right margin
        if (y < 2) y = 2;                                  // keep 2px top margin
        if (y + h > ui.guiH() - 2) y = ui.guiH() - 2 - h;  // keep 2px bottom margin

        // Vanilla panel: dark fill from tooltip_background.png + purple frame.
        McUi.tooltipPanel(ui, x, y, w, h);

        // Rows (title white, enchant purple, others vanilla grey), drawn
        // with the bitmap font + shadow, top-left inside the padding.
        float ty = y + PAD_Y;
        for (Line l : lines) {
            if (l.purple) {
                ui.textShadowed(x + PAD_X, ty, l.text, fScale, EN_R, EN_G, EN_B, 1f);
            } else if (l.title) {
                ui.textShadowed(x + PAD_X, ty, l.text, fScale, 1f, 1f, 1f, 1f);
            } else {
                ui.textShadowed(x + PAD_X, ty, l.text, fScale, TX_R, TX_G, TX_B, 1f);
            }
            ty += LINE_H;
        }
    }

    /** Formats a value with at most one decimal: no trailing ".0", no locale
     *  comma (e.g. 8.0 -> "8", 2.4 -> "2.4"). */
    private static String num(float v) {
        if (Math.abs(v - Math.rint(v)) < 1e-4f) return Long.toString((long) v);
        return signedDecimal(v);
    }

    /** Formats a value with exactly one decimal, no locale comma
     *  (e.g. 1.5 -> "1.5", 2.0 -> "2.0", 0.75 -> "0.8"). */
    private static String num1(float v) {
        return signedDecimal(v);
    }

    /** Shared one-decimal formatter (magnitude rounded to 1 decimal). */
    private static String signedDecimal(float v) {
        int t = Math.round(Math.abs(v) * 10f);
        String s = (t / 10) + "." + (t % 10);
        return v < 0 ? "-" + s : s;
    }
}
