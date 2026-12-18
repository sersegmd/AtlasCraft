package com.mineclone.inventory;

import com.mineclone.data.VanillaData;
import com.mineclone.world.Block;

import java.util.ArrayList;
import java.util.List;

/**
 * Crafting entry point. The vanilla recipe set (patterns, tags, smelting)
 * lives in data/recipes.json and is matched by the engine in
 * {@link com.mineclone.data.Recipes}; {@link #match(byte[][])} delegates
 * there first. This list only keeps the game-only special recipes that
 * have no vanilla counterpart (the smelting stand-ins, the redstone lamp,
 * the apple bread and the computer) so legacy behaviour and save files
 * keep working. Matching trims empty rows/columns, so recipes fire at any
 * grid position and work for both the 2x2 player grid and the 3x3
 * crafting-table grid - patterns larger than 2x2 are only craftable on
 * the table, exactly like the classic flow.
 */
public final class Crafting {
    public static final class Recipe {
        public final byte[][] pattern;  // 1xN..NxN of block ids
        public final byte outId;
        public final int outCount;

        Recipe(byte[][] pattern, byte outId, int outCount) {
            this.pattern = pattern;
            this.outId = outId;
            this.outCount = outCount;
        }
    }

    /** Game-only specials (vanilla recipes come from the data engine). */
    public static final List<Recipe> RECIPES = new ArrayList<>();

    static {
        // classic stand-ins from before the real smelting/fuel engine existed
        r(new byte[][] {{Block.COAL_ORE}, {Block.PLANKS}}, Block.TORCH, 4);
        r(new byte[][] {{Block.TORCH, Block.TORCH}, {Block.TORCH, Block.TORCH}}, Block.GLOWSTONE, 1);
        r(new byte[][] {{Block.COBBLE, Block.COBBLE}, {Block.COBBLE, Block.COBBLE}}, Block.STONE, 4);
        r(new byte[][] {{Block.GOLD_ORE}, {Items.COAL}}, Items.GOLD_INGOT, 1);
        r(new byte[][] {{Items.CLAY_BALL, Items.CLAY_BALL},
                        {Items.CLAY_BALL, Items.CLAY_BALL}}, Block.CLAY, 1);
        r(new byte[][] {{Items.CLAY_BALL, Items.CLAY_BALL},
                        {Items.CLAY_BALL, Items.COAL}}, Items.BRICK_ITEM, 4);
        r(new byte[][] {{Items.STRING, Items.STRING},
                        {Items.STRING, Items.STRING}}, Block.WOOL_WHITE, 1);
        r(new byte[][] {{Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE},
                        {Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE},
                        {Block.IRON_ORE, Block.IRON_ORE, Block.IRON_ORE}}, Block.IRON_BLOCK, 1);
        // food: three apples in a row bake into bread
        r(new byte[][] {{Block.APPLE, Block.APPLE, Block.APPLE}}, Block.BREAD, 1);
        r(new byte[][] {{Items.WHEAT, Items.WHEAT},
                        {Items.WHEAT, Items.WHEAT}}, Block.COOKIE, 4);
        // book chain: paper from tall grass, book from paper + leather
        r(new byte[][] {{Block.TALL_GRASS}}, Items.PAPER, 2);
        r(new byte[][] {{Items.PAPER}, {Items.LEATHER}}, Items.BOOK, 1);
        // redstone contraptions: lever, lamp
        r(new byte[][] {{Block.COBBLE, Block.COBBLE, Block.COBBLE},
                        {Block.COBBLE, Block.COAL_ORE, Block.COBBLE},
                        {Block.COBBLE, Block.COBBLE, Block.COBBLE}}, Block.LEVER_OFF, 3);
        r(new byte[][] {{Block.STONE_BRICKS, Block.STONE_BRICKS, Block.STONE_BRICKS},
                        {Block.STONE_BRICKS, Block.GLOWSTONE, Block.STONE_BRICKS},
                        {Block.STONE_BRICKS, Block.STONE_BRICKS, Block.STONE_BRICKS}}, Block.LAMP_OFF, 2);
        // 3x3 glass ring fired with coal (kiln stand-in)
        r(new byte[][] {{Block.SAND, Block.SAND, Block.SAND},
                        {Block.SAND, Block.COAL_ORE, Block.SAND},
                        {Block.SAND, Block.SAND, Block.SAND}}, Block.GLASS, 8);
        // dirt ring + water becomes grass
        r(new byte[][] {{Block.DIRT, Block.DIRT, Block.DIRT},
                        {Block.DIRT, Block.WATER, Block.DIRT},
                        {Block.DIRT, Block.DIRT, Block.DIRT}}, Block.GRASS, 8);
        // the computer: iron frame, redstone brain, glass screen. Right-clicking
        // it boots a playable "Minecraft 2D" session (see minigame/MiniCraft).
        r(new byte[][] {{Items.IRON_INGOT, Items.IRON_INGOT, Items.IRON_INGOT},
                        {Items.IRON_INGOT, Items.REDSTONE, Items.IRON_INGOT},
                        {Items.IRON_INGOT, Block.GLASS, Items.IRON_INGOT}}, Block.COMPUTER, 1);
    }

    private static void r(byte[][] p, byte out, int cnt) {
        RECIPES.add(new Recipe(p, out, cnt));
    }

    /**
     * Matches an NxN grid of ids (AIR = empty cell): the vanilla data
     * engine first, then the game-only specials. Returns the crafted
     * stack, or null when nothing matches.
     */
    public static ItemStack match(byte[][] grid) {
        int rows = grid.length;
        int cols = rows > 0 ? grid[0].length : 0;
        ItemStack[] cells = new ItemStack[rows * cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                byte v = c < grid[r].length ? grid[r][c] : Block.AIR;
                cells[r * cols + c] = v == Block.AIR ? ItemStack.EMPTY : new ItemStack(v, 1);
            }
        }
        ItemStack vanilla = VanillaData.matchCrafting(cells, cols, rows);
        if (vanilla != null) return vanilla;
        return legacyMatch(grid);
    }

    /** Matches only the special RECIPES list above. */
    static ItemStack legacyMatch(byte[][] grid) {
        byte[][] trimmed = trim(grid);
        if (trimmed == null) return null;
        for (Recipe r : RECIPES) {
            if (same(r.pattern, trimmed)) {
                return new ItemStack(r.outId, r.outCount);
            }
        }
        return null;
    }

    /** Removes fully-empty rows/columns from any square grid; null when empty. */
    static byte[][] trim(byte[][] g) {
        int n = g.length;
        boolean any = false;
        for (byte[] row : g) {
            for (byte v : row) if (v != Block.AIR) any = true;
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
        byte[][] out = new byte[maxR - minR + 1][];
        for (int r = minR; r <= maxR; r++) {
            int w = maxC - minC + 1;
            byte[] row = new byte[w];
            for (int c = minC; c <= maxC; c++) row[c - minC] = g[r][c];
            out[r - minR] = row;
        }
        return out;
    }

    static boolean same(byte[][] a, byte[][] b) {
        if (a.length != b.length || a[0].length != b[0].length) return false;
        for (int r = 0; r < a.length; r++) {
            for (int c = 0; c < a[0].length; c++) {
                if (a[r][c] != b[r][c]) return false;
            }
        }
        return true;
    }
}
