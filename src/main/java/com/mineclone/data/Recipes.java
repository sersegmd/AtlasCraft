package com.mineclone.data;

import com.mineclone.inventory.ItemStack;
import com.mineclone.world.Block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vanilla recipe engine: shaped patterns (mirrored, position independent
 * via bounding-box trimming), shapeless recipes, smelting and fuel values.
 * Everything is loaded once from data/recipes.json; ingredient specs accept
 * a plain id, a list of alternative ids, or a "#tag" reference resolved
 * through {@link Tags}. Ids are plain ints (W1 widened space, 0..65535);
 * json ids may exceed the old byte range.
 *
 * Matching works on any grid size: recipes are compared against the
 * bounding box of the non-empty cells, so a 1x1 planks recipe matches
 * anywhere in the 2x2 inventory grid, while 3x3 patterns only ever fit
 * the crafting table.
 */
final class Recipes {
    private static final List<Shaped> SHAPED = new ArrayList<>();
    private static final List<Shapeless> SHAPELESS = new ArrayList<>();
    private static final Map<Integer, Smelt> SMELTING = new HashMap<>();
    private static final Map<Integer, Float> FUEL = new HashMap<>();

    private Recipes() {
    }

    /** Shaped recipe: w*h ingredient sets (null cell = must stay empty). */
    private static final class Shaped {
        final int w, h;
        final List<Set<Integer>> cells;
        final int outId;
        final int outCount;

        Shaped(int w, int h, List<Set<Integer>> cells, int outId, int outCount) {
            this.w = w;
            this.h = h;
            this.cells = cells;
            this.outId = outId;
            this.outCount = outCount;
        }
    }

    /** Shapeless recipe: multiset of ingredient alternatives. */
    private static final class Shapeless {
        final List<Set<Integer>> ingredients;
        final int outId;
        final int outCount;

        Shapeless(List<Set<Integer>> ingredients, int outId, int outCount) {
            this.ingredients = ingredients;
            this.outId = outId;
            this.outCount = outCount;
        }
    }

    private static final class Smelt {
        final int out;
        final int count;

        Smelt(int out, int count) {
            this.out = out;
            this.count = count;
        }
    }

    private static volatile boolean loaded = false;

    static synchronized void ensure() {
        if (loaded) return;
        loaded = true;
        Tags.ensure();
        Map<String, Object> root = Data.recipes();

        for (Object o : Data.asList(root.get("shaped"))) {
            Map<String, Object> r = Data.asMap(o);
            List<String> pattern = new ArrayList<>();
            for (Object row : Data.asList(r.get("pattern"))) pattern.add(Data.asStr(row, ""));
            if (pattern.isEmpty()) continue;
            int h = pattern.size();
            int w = pattern.get(0).length();
            Map<String, Object> key = Data.asMap(r.get("key"));
            Map<String, Object> result = Data.asMap(r.get("result"));
            int outId = id(result.get("id"));
            int outCount = Data.asInt(result.get("count"), 1);
            List<Set<Integer>> cells = new ArrayList<>(w * h);
            for (String row : pattern) {
                for (int c = 0; c < w; c++) {
                    char ch = c < row.length() ? row.charAt(c) : ' ';
                    if (ch == ' ' || ch == '.' || ch == '_') {
                        cells.add(null);                       // must stay empty
                        continue;
                    }
                    Object spec = key.get(String.valueOf(ch));
                    Set<Integer> set = new HashSet<>();
                    if (spec != null) addIngredient(spec, set);
                    cells.add(set);                            // empty set = impossible
                }
            }
            SHAPED.add(new Shaped(w, h, cells, outId, outCount));
        }

        for (Object o : Data.asList(root.get("shapeless"))) {
            Map<String, Object> r = Data.asMap(o);
            Map<String, Object> result = Data.asMap(r.get("result"));
            int outId = id(result.get("id"));
            int outCount = Data.asInt(result.get("count"), 1);
            List<Set<Integer>> ingredients = new ArrayList<>();
            for (Object spec : Data.asList(r.get("ingredients"))) {
                Set<Integer> set = new HashSet<>();
                addIngredient(spec, set);
                ingredients.add(set);
            }
            SHAPELESS.add(new Shapeless(ingredients, outId, outCount));
        }

        for (Object o : Data.asList(root.get("smelting"))) {
            Map<String, Object> r = Data.asMap(o);
            int in = id(r.get("in"));
            int out = id(r.get("out"));
            int count = Data.asInt(r.get("count"), 1);
            if (in != 0 && out != 0) SMELTING.put(in, new Smelt(out, count));
        }

        for (Object o : Data.asList(root.get("fuel"))) {
            Map<String, Object> r = Data.asMap(o);
            int id = id(r.get("id"));
            float secs = (float) Data.asDouble(r.get("seconds"), 0);
            if (id != 0 && secs > 0) FUEL.put(id, secs);
        }
    }

    /**
     * Id stored in JSON as a plain unsigned game id (0..65535). The shared
     * {@code Data.asId} helper normalizes to the LEGACY 0..255 byte range,
     * which silently wrapped every R3 wave id (trident 315 -> 59, ender chest
     * 311 -> 55, ...); recipes must keep the widened W1 id space.
     */
    private static int id(Object o) {
        return o instanceof Number ? (((Number) o).intValue() & 0xFFFF) : 0;
    }

    /** One ingredient spec: id, "#tag", or a list of alternatives. */
    private static void addIngredient(Object spec, Set<Integer> out) {
        if (spec instanceof String) {
            String s = (String) spec;
            if (s.startsWith("#")) {
                out.addAll(Tags.any(s.substring(1)));
            } else {
                try {
                    out.add(Integer.parseInt(s));   // W1: ids may exceed 255
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (spec instanceof Number) {
            out.add(((Number) spec).intValue());
        } else if (spec instanceof List) {
            for (Object o : Data.asList(spec)) addIngredient(o, out);
        }
    }

    // ---- crafting match ----------------------------------------------------------

    /**
     * Matches a row-major grid of stacks (null or EMPTY cells = air) of
     * gridW x gridH cells against every recipe. Tries shaped patterns first
     * (each pattern in normal and mirrored orientation), then shapeless.
     * Returns the crafted stack or null.
     */
    static ItemStack match(ItemStack[] grid, int gridW, int gridH) {
        ensure();
        if (grid == null || gridW <= 0 || gridH <= 0 || grid.length < gridW * gridH) {
            return null;
        }
        // bounding box of the non-empty cells
        int minR = Integer.MAX_VALUE, maxR = -1, minC = Integer.MAX_VALUE, maxC = -1;
        for (int r = 0; r < gridH; r++) {
            for (int c = 0; c < gridW; c++) {
                ItemStack s = grid[r * gridW + c];
                if (s != null && !s.isEmpty()) {
                    minR = Math.min(minR, r);
                    maxR = Math.max(maxR, r);
                    minC = Math.min(minC, c);
                    maxC = Math.max(maxC, c);
                }
            }
        }
        if (maxR < 0) return null;
        int h = maxR - minR + 1;
        int w = maxC - minC + 1;

        int[] ids = new int[h * w];                 // 0 = empty cell
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                ItemStack s = grid[(r + minR) * gridW + (c + minC)];
                ids[r * w + c] = s == null || s.isEmpty() ? 0 : s.id;
            }
        }

        for (Shaped rc : SHAPED) {
            if (rc.w != w || rc.h != h) continue;
            if (shapedFits(rc, ids, false) || shapedFits(rc, ids, true)) {
                return new ItemStack(rc.outId, rc.outCount);
            }
        }

        List<Integer> present = new ArrayList<>();
        for (int id : ids) {
            if (id != 0) present.add(id);
        }
        for (Shapeless rc : SHAPELESS) {
            if (rc.ingredients.size() != present.size()) continue;
            if (shapelessFits(rc.ingredients, present, 0, new boolean[present.size()])) {
                return new ItemStack(rc.outId, rc.outCount);
            }
        }
        return null;
    }

    /** Compares a trimmed grid against a shaped recipe; {@code mirror} flips columns. */
    private static boolean shapedFits(Shaped rc, int[] ids, boolean mirror) {
        for (int r = 0; r < rc.h; r++) {
            for (int c = 0; c < rc.w; c++) {
                int col = mirror ? rc.w - 1 - c : c;
                Set<Integer> set = rc.cells.get(r * rc.w + col);
                int id = ids[r * rc.w + c];
                if (set == null) {
                    if (id != 0) return false;
                } else if (id == 0 || !set.contains(id)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Greedy-with-backtracking assignment of ingredients to grid stacks. */
    private static boolean shapelessFits(List<Set<Integer>> need, List<Integer> have,
                                         int i, boolean[] used) {
        if (i == need.size()) return true;
        for (int j = 0; j < have.size(); j++) {
            if (used[j] || !need.get(i).contains(have.get(j))) continue;
            used[j] = true;
            if (shapelessFits(need, have, i + 1, used)) return true;
            used[j] = false;
        }
        return false;
    }

    // ---- smelting + fuel ------------------------------------------------------------

    /** Smelter output id for an input id, or Block.AIR when not smeltable. */
    static int smeltResult(int inputId) {
        ensure();
        Smelt s = SMELTING.get(inputId);
        return s == null ? Block.AIR : s.out;
    }

    /** Items produced per smelt (1 = vanilla; 0 when not smeltable). */
    static int smeltCount(int inputId) {
        ensure();
        Smelt s = SMELTING.get(inputId);
        return s == null ? 0 : s.count;
    }

    /** Seconds of furnace burn time a fuel item provides (0 = not fuel). */
    static float fuelSeconds(int fuelId) {
        ensure();
        Float secs = FUEL.get(fuelId);
        return secs == null ? 0f : secs;
    }
}
