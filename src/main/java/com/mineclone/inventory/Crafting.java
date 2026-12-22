package com.mineclone.inventory;

import com.mineclone.data.VanillaData;
import com.mineclone.world.Block;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Crafting entry point. The vanilla recipe set (patterns, tags, smelting)
 * lives in data/recipes.json and is matched by the engine in
 * {@link com.mineclone.data.Recipes}; {@link #match(int[][])} delegates
 * there first. This list only keeps the game-only special recipes that
 * have no vanilla counterpart (the smelting stand-ins, the redstone lamp,
 * the apple bread and the computer) so legacy behaviour and save files
 * keep working. Matching trims empty rows/columns, so recipes fire at any
 * grid position and work for both the 2x2 player grid and the 3x3
 * crafting-table grid - patterns larger than 2x2 are only craftable on
 * the table, exactly like the classic flow.
 *
 * The recipe-book UI reads the whole recipe set through {@link #allViews()}
 * (a read-only snapshot of every shaped, shapeless, legacy-special and
 * smelting recipe).
 */
public final class Crafting {
    public static final class Recipe {
        public final int[][] pattern;   // 1xN..NxN of block/item ids (W1: int ids)
        public final int outId;
        public final int outCount;

        Recipe(int[][] pattern, int outId, int outCount) {
            this.pattern = pattern;
            this.outId = outId;
            this.outCount = outCount;
        }
    }

    /** Read-only view of one recipe for the recipe book. {@code groups}
     *  holds one Set of acceptable UNSIGNED ids per ingredient slot
     *  (shaped: the bounding-box cells that carry ingredients, row-major,
     *  empty cells skipped; shapeless: the ingredient list; smelting: the
     *  single input set). {@code furnace} marks smelting entries. */
    public static final class RecipeView {
        public final int outId;
        public final int outCount;
        public final java.util.List<java.util.Set<Integer>> groups;
        public final boolean furnace;

        RecipeView(int outId, int outCount,
                   java.util.List<java.util.Set<Integer>> groups, boolean furnace) {
            this.outId = outId;
            this.outCount = outCount;
            this.groups = groups;
            this.furnace = furnace;
        }
    }

    /** Game-only specials (vanilla recipes come from the data engine). */
    public static final List<Recipe> RECIPES = new ArrayList<>();

    static {
        // classic stand-ins from before the real smelting/fuel engine existed
        r(new int[][] {{Block.COAL_ORE}, {Block.PLANKS}}, Block.TORCH, 4);
        r(new int[][] {{Block.TORCH, Block.TORCH}, {Block.TORCH, Block.TORCH}}, Block.GLOWSTONE, 1);
        r(new int[][] {{Block.COBBLE, Block.COBBLE}, {Block.COBBLE, Block.COBBLE}}, Block.STONE, 4);
        r(new int[][] {{Block.GOLD_ORE}, {Items.COAL}}, Items.GOLD_INGOT, 1);
        r(new int[][] {{Items.CLAY_BALL, Items.CLAY_BALL},
                        {Items.CLAY_BALL, Items.CLAY_BALL}}, Block.CLAY, 1);
        r(new int[][] {{Items.CLAY_BALL, Items.CLAY_BALL},
                        {Items.CLAY_BALL, Items.COAL}}, Items.BRICK_ITEM, 4);
        r(new int[][] {{Items.STRING, Items.STRING},
                        {Items.STRING, Items.STRING}}, Block.WOOL_WHITE, 1);
        r(new int[][] {{Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE},
                        {Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE},
                        {Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE}}, Block.IRON_BLOCK, 1);
        // food: three apples in a row bake into bread
        r(new int[][] {{Block.APPLE, Block.APPLE, Block.APPLE}}, Block.BREAD, 1);
        r(new int[][] {{Items.WHEAT, Items.WHEAT},
                        {Items.WHEAT, Items.WHEAT}}, Block.COOKIE, 4);
        // book chain: paper from tall grass, book from paper + leather
        r(new int[][] {{Block.TALL_GRASS}}, Items.PAPER, 2);
        r(new int[][] {{Items.PAPER}, {Items.LEATHER}}, Items.BOOK, 1);
        // redstone contraptions: lever, lamp
        r(new int[][] {{Block.COBBLE, Block.COBBLE, Block.COBBLE},
                        {Block.COBBLE, Block.COAL_ORE, Block.COBBLE},
                        {Block.COBBLE, Block.COBBLE, Block.COBBLE}}, Block.LEVER_OFF, 3);
        r(new int[][] {{Block.STONE_BRICKS, Block.STONE_BRICKS, Block.STONE_BRICKS},
                        {Block.STONE_BRICKS, Block.GLOWSTONE, Block.STONE_BRICKS},
                        {Block.STONE_BRICKS, Block.STONE_BRICKS, Block.STONE_BRICKS}}, Block.LAMP_OFF, 2);
        // 3x3 glass ring fired with coal (kiln stand-in)
        r(new int[][] {{Block.SAND, Block.SAND, Block.SAND},
                        {Block.SAND, Block.COAL_ORE, Block.SAND},
                        {Block.SAND, Block.SAND, Block.SAND}}, Block.GLASS, 8);
        // dirt ring + water becomes grass
        r(new int[][] {{Block.DIRT, Block.DIRT, Block.DIRT},
                        {Block.DIRT, Block.WATER, Block.DIRT},
                        {Block.DIRT, Block.DIRT, Block.DIRT}}, Block.GRASS, 8);
        // the computer: iron frame, redstone brain, glass screen. Right-clicking
        // it boots a playable "Minecraft 2D" session (see minigame/MiniCraft).
        r(new int[][] {{Items.IRON_INGOT, Items.IRON_INGOT, Items.IRON_INGOT},
                        {Items.IRON_INGOT, Items.REDSTONE, Items.IRON_INGOT},
                        {Items.IRON_INGOT, Block.GLASS, Items.IRON_INGOT}}, Block.COMPUTER, 1);
    }

    private static void r(int[][] p, int out, int cnt) {
        RECIPES.add(new Recipe(p, out, cnt));
    }

    // ---- recipe book (read-only view of EVERY recipe) --------------------------

    /**
     * Stable-order snapshot of every recipe the book can show: the vanilla
     * shaped + shapeless recipes from data/recipes.json (file order), then
     * the game-only legacy specials (declaration order), then one entry per
     * smelting rule. Shaped views carry one group per non-empty bounding-box
     * cell (row-major); smelting views carry the single input group and
     * {@code furnace = true}.
     *
     * alpha 0.2.6 performance fix: the list is parsed and built ONCE (the
     * recipe set is immutable) and returned from a cache afterwards. The
     * book used to rebuild this whole structure EVERY FRAME while open -
     * with the grown recipe registry that was a visible stutter every time
     * the recipe book was opened.
     */
    private static List<RecipeView> cachedViews;

    public static List<RecipeView> allViews() {
        List<RecipeView> cached = cachedViews;
        if (cached != null) return cached;
        List<RecipeView> out = new ArrayList<>();
        Map<String, Object> doc = RecipesDoc.get();
        for (Object o : RecipesDoc.list(doc.get("shaped"))) {
            Map<String, Object> r = RecipesDoc.map(o);
            List<String> pattern = new ArrayList<>();
            for (Object row : RecipesDoc.list(r.get("pattern"))) {
                pattern.add(RecipesDoc.str(row));
            }
            if (pattern.isEmpty()) continue;
            int w = pattern.get(0).length();
            Map<String, Object> key = RecipesDoc.map(r.get("key"));
            Map<String, Object> result = RecipesDoc.map(r.get("result"));
            int outId = RecipesDoc.id(result.get("id"));
            int outCount = RecipesDoc.integer(result.get("count"), 1);
            List<Set<Integer>> groups = new ArrayList<>();
            for (String row : pattern) {
                for (int c = 0; c < w; c++) {
                    char ch = c < row.length() ? row.charAt(c) : ' ';
                    if (ch == ' ' || ch == '.' || ch == '_') continue;  // empty cell
                    Set<Integer> set = ingredient(RecipesDoc.map(key).get(String.valueOf(ch)));
                    if (!set.isEmpty()) groups.add(set);
                }
            }
            if (!groups.isEmpty() && outId != 0) out.add(new RecipeView(outId, outCount, groups, false));
        }
        for (Object o : RecipesDoc.list(doc.get("shapeless"))) {
            Map<String, Object> r = RecipesDoc.map(o);
            Map<String, Object> result = RecipesDoc.map(r.get("result"));
            int outId = RecipesDoc.id(result.get("id"));
            int outCount = RecipesDoc.integer(result.get("count"), 1);
            List<Set<Integer>> groups = new ArrayList<>();
            for (Object spec : RecipesDoc.list(r.get("ingredients"))) {
                Set<Integer> set = ingredient(spec);
                if (!set.isEmpty()) groups.add(set);
            }
            if (!groups.isEmpty() && outId != 0) out.add(new RecipeView(outId, outCount, groups, false));
        }
        // the game-only specials: exact id per cell, same order as RECIPES
        for (Recipe r : RECIPES) {
            List<Set<Integer>> groups = new ArrayList<>();
            for (int[] row : r.pattern) {
                for (int cell : row) {
                    if (cell != Block.AIR) groups.add(Set.of(cell));
                }
            }
            out.add(new RecipeView(r.outId, r.outCount, groups, false));
        }
        for (Object o : RecipesDoc.list(doc.get("smelting"))) {
            Map<String, Object> r = RecipesDoc.map(o);
            int in = RecipesDoc.id(r.get("in"));
            int outId = RecipesDoc.id(r.get("out"));
            if (in == 0 || outId == 0) continue;
            List<Set<Integer>> groups = new ArrayList<>();
            groups.add(Set.of(in));
            out.add(new RecipeView(outId, RecipesDoc.integer(r.get("count"), 1), groups, true));
        }
        cachedViews = java.util.Collections.unmodifiableList(out);
        return cachedViews;
    }

    /** One ingredient spec: plain id, "#tag" (resolved through the vanilla
     *  tag tables via the public facade) or a list of alternatives. */
    private static Set<Integer> ingredient(Object spec) {
        Set<Integer> out = new LinkedHashSet<>();
        addIngredient(spec, out);
        return out;
    }

    private static void addIngredient(Object spec, Set<Integer> out) {
        if (spec instanceof String) {
            String s = (String) spec;
            if (s.startsWith("#")) {
                String tag = s.substring(1);
                for (int i = 1; i <= Block.MAX_ID; i++) {
                    if (VanillaData.inItemTag(i, tag)) out.add(i);
                }
            } else {
                try {
                    out.add(Integer.parseInt(s));   // W1: ids may exceed 255
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (spec instanceof Number) {
            out.add(((Number) spec).intValue());
        } else if (spec instanceof List) {
            for (Object o : (List<?>) spec) addIngredient(o, out);
        }
    }

    /**
     * Tiny lazy loader + parser for data/recipes.json. The matching engine
     * and its JSON parser live in the package-private com.mineclone.data
     * classes, so the facade re-parses the same resource itself - the file
     * is small, parsed once and cached; a missing/malformed file degrades
     * to an empty document (the book just shows the legacy specials).
     */
    private static final class RecipesDoc {
        private static Map<String, Object> doc;

        static Map<String, Object> get() {
            Map<String, Object> d = doc;
            if (d == null) {
                d = new LinkedHashMap<>();
                try (java.io.InputStream in = Crafting.class.getResourceAsStream("/data/recipes.json")) {
                    if (in != null) {
                        String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        Object parsed = new MiniJson(text).parse();
                        if (parsed instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m = (Map<String, Object>) parsed;
                            d = m;
                        }
                    }
                } catch (Exception e) {
                    System.out.println("[crafting] recipe book could not read recipes.json: " + e);
                }
                doc = d;
            }
            return d;
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> map(Object o) {
            return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
        }

        @SuppressWarnings("unchecked")
        static List<Object> list(Object o) {
            return o instanceof List ? (List<Object>) o : new ArrayList<>();
        }

        static String str(Object o) {
            return o instanceof String ? (String) o : "";
        }

        static int id(Object o) {
            return o instanceof Number ? ((Number) o).intValue() : 0;
        }

        static int integer(Object o, int def) {
            return o instanceof Number ? ((Number) o).intValue() : def;
        }
    }

    /**
     * Minimal recursive-descent JSON reader covering exactly what
     * data/recipes.json needs (objects, arrays, strings, numbers, booleans,
     * null). Numbers parse as Double; objects keep insertion order.
     */
    private static final class MiniJson {
        private final String s;
        private int i;

        MiniJson(String s) {
            this.s = s;
        }

        Object parse() {
            ws();
            Object v = value();
            ws();
            if (i < s.length()) throw new IllegalStateException("trailing JSON content");
            return v;
        }

        private Object value() {
            char c = s.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't') { expect("true"); return Boolean.TRUE; }
            if (c == 'f') { expect("false"); return Boolean.FALSE; }
            if (c == 'n') { expect("null"); return null; }
            return number();
        }

        private Map<String, Object> object() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;                                                    // '{'
            ws();
            while (i < s.length() && s.charAt(i) != '}') {
                ws();
                String k = string();
                ws();
                i++;                                                // ':'
                ws();
                m.put(k, value());
                ws();
                if (i < s.length() && s.charAt(i) == ',') i++;
            }
            i++;                                                    // '}'
            return m;
        }

        private List<Object> array() {
            List<Object> l = new ArrayList<>();
            i++;                                                    // '['
            ws();
            while (i < s.length() && s.charAt(i) != ']') {
                ws();
                l.add(value());
                ws();
                if (i < s.length() && s.charAt(i) == ',') i++;
            }
            i++;                                                    // ']'
            return l;
        }

        private String string() {
            StringBuilder sb = new StringBuilder();
            i++;                                                    // opening quote
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\' && i < s.length()) {
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'r' -> sb.append('\r');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'u' -> {
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalStateException("unterminated JSON string");
        }

        private Double number() {
            int start = i;
            while (i < s.length() && "-+.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
            return Double.parseDouble(s.substring(start, i));
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw new IllegalStateException("bad JSON literal");
            i += word.length();
        }

        private void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
    }

    /**
     * Matches an NxN grid of ids (AIR = empty cell): the vanilla data
     * engine first, then the game-only specials. Returns the crafted
     * stack, or null when nothing matches.
     */
    public static ItemStack match(int[][] grid) {
        int rows = grid.length;
        int cols = rows > 0 ? grid[0].length : 0;
        ItemStack[] cells = new ItemStack[rows * cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int v = c < grid[r].length ? grid[r][c] : Block.AIR;
                cells[r * cols + c] = v == Block.AIR ? ItemStack.EMPTY : new ItemStack(v, 1);
            }
        }
        ItemStack vanilla = VanillaData.matchCrafting(cells, cols, rows);
        if (vanilla != null) return vanilla;
        return legacyMatch(grid);
    }

    /** Matches only the special RECIPES list above. */
    static ItemStack legacyMatch(int[][] grid) {
        int[][] trimmed = trim(grid);
        if (trimmed == null) return null;
        for (Recipe r : RECIPES) {
            if (same(r.pattern, trimmed)) {
                return new ItemStack(r.outId, r.outCount);
            }
        }
        return null;
    }

    /** Removes fully-empty rows/columns from any square grid; null when empty. */
    static int[][] trim(int[][] g) {
        int n = g.length;
        boolean any = false;
        for (int[] row : g) {
            for (int v : row) if (v != Block.AIR) any = true;
        }
        if (!any) return null;
        int minR = n, maxR = -1, minC = n, maxC = -1;
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < g[r].length; c++) {
                if (g[r][c] != Block.AIR) {
                    minR = Math.min(minR, r); maxR = Math.max(maxR, r);
                    minC = Math.min(minC, c); maxC = Math.max(maxC, c);
                }
            }
        }
        int[][] out = new int[maxR - minR + 1][];
        for (int r = minR; r <= maxR; r++) {
            int w = maxC - minC + 1;
            int[] row = new int[w];
            for (int c = minC; c <= maxC; c++) row[c - minC] = g[r][c];
            out[r - minR] = row;
        }
        return out;
    }

    static boolean same(int[][] a, int[][] b) {
        if (a.length != b.length || a[0].length != b[0].length) return false;
        for (int r = 0; r < a.length; r++) {
            for (int c = 0; c < a[0].length; c++) {
                if (a[r][c] != b[r][c]) return false;
            }
        }
        return true;
    }
}
