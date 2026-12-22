package com.mineclone.data;

import com.mineclone.inventory.ItemStack;
import com.mineclone.render.RealTiles;
import com.mineclone.render.UiRenderer;
import com.mineclone.world.Block;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Facade over the vanilla rules engines (tags, recipes, loot,
 * advancements) loaded from resources/data/*.json. Everything is static;
 * the game only ever talks to this class.
 *
 * Id conventions: block ids live at 0..159 plus the 223..238 deepslate
 * family and the W1 extended wave (256..275); non-block item ids at
 * 160..222, reclaimed slots, and the W1 wave (300+). Ids are plain ints
 * since W1 (the old signed-byte masks are gone).
 */
public final class VanillaData {
    static {
        Data.preload();
    }

    private VanillaData() {
    }

    // ---- tags + tools -------------------------------------------------------------

    /** True when the block id is in the given vanilla-style block tag
     *  (e.g. "mineable/pickaxe", "needs_iron_tool"). */
    public static boolean inBlockTag(int blockId, String tag) {
        return Tags.blockIn(blockId, tag);
    }

    /** True when the item id is in the given item tag (e.g. "planks", "coals"). */
    public static boolean inItemTag(int itemId, String tag) {
        return Tags.itemIn(itemId, tag);
    }

    /** Harvest tier a block requires: 0 none/hand, 1 stone, 2 iron, 3 diamond. */
    public static int requiredTier(int blockId) {
        return Tags.harvestTier(blockId);
    }

    /**
     * Vanilla can-harvest check: blocks that need a tier only drop when the
     * held tool is a pickaxe (or tool of the right class) of that tier or
     * better. heldItemId is a block id (<160) or item id (>=160); hand/AIR
     * is -1 or 0.
     */
    public static boolean canHarvest(int heldItemId, int blockId) {
        int tier = requiredTier(blockId);
        if (tier == 0) return true;                 // everything else drops by hand
        Tags.Tool tool = Tags.tool(heldItemId);
        return tool != null && "pickaxe".equals(tool.clazz) && tool.harvestTier >= tier;
    }

    /**
     * Mining speed multiplier: 1.0 for hand or mismatched tool class,
     * otherwise the vanilla tier speed (wood 2, stone 4, iron 6, gold 12,
     * diamond 8).
     */
    public static float toolSpeed(int heldItemId, int blockId) {
        Tags.Tool tool = Tags.tool(heldItemId);
        if (tool == null) return 1f;
        String blockClass = Tags.mineClass(blockId);
        return blockClass.equals(tool.clazz) ? tool.speed : 1f;
    }

    // ---- crafting -----------------------------------------------------------------

    /**
     * Matches a row-major grid of stacks (gridW x gridH cells; null/EMPTY =
     * air) against the vanilla recipes plus the game's legacy specials.
     * Handles shaped patterns (mirrored, position independent), shapeless
     * recipes and "#tag" ingredients. Returns null when nothing matches.
     */
    public static ItemStack matchCrafting(ItemStack[] grid, int gridW, int gridH) {
        return Recipes.match(grid, gridW, gridH);
    }

    // ---- furnace ------------------------------------------------------------------

    /** Smelter output id for an input id, or Block.AIR when not smeltable. */
    public static int smeltResult(int inputId) {
        return Recipes.smeltResult(inputId);
    }

    /** Items produced per smelt operation (0 when not smeltable). */
    public static int smeltCount(int inputId) {
        return Recipes.smeltCount(inputId);
    }

    /** Seconds of burn time a fuel item provides (0 = not fuel). */
    public static float fuelSeconds(int fuelId) {
        return Recipes.fuelSeconds(fuelId);
    }

    // ---- loot ------------------------------------------------------------------------

    /**
     * Vanilla block drops with fortune / silk touch / shears. Blocks
     * without a loot rule drop themselves; rules may drop nothing.
     */
    public static List<ItemStack> blockDrops(int blockId, int fortune, boolean silk,
                                             boolean shears) {
        return Loot.blockDrops(blockId, fortune, silk, shears, ThreadLocalRandom.current());
    }

    /** Mob drops ("zombie","creeper","cow","pig","sheep","chicken",
     *  "skeleton","spider") with looting bonuses. */
    public static List<ItemStack> mobDrops(String mobType, int looting) {
        return Loot.mobDrops(mobType, looting, ThreadLocalRandom.current());
    }

    /** Weighted chest loot for a table key ("mineshaft","dungeon","village_plains"). */
    public static List<ItemStack> chestLoot(String tableKey, Random rng) {
        return Loot.chestLoot(tableKey, rng);
    }

    // ---- stack sizes --------------------------------------------------------------------

    /**
     * Vanilla max stack size: tools/armor/bow/shears/flint_and_steel
     * don't stack, everything else falls back to the item registry
     * (64 for most, 16 for eggs/snowballs/ender pearls/buckets - B4:
     * the bucket stack now comes from the registry, whose 16 no longer
     * gets overridden by a duplicated table).
     */
    public static int maxStack(int itemId) {
        if (itemId == 0) return 64;
        if (itemId == 251 || itemId == 252) return 1;   // shears, flint & steel
        return com.mineclone.inventory.Items.maxStack(itemId);
    }

    // ---- vanilla registry names (debug / completeness display) -------------------------

    /** Display-name fixes where snake-casing the game name diverges from vanilla. */
    private static final Map<String, String> VANILLA_ALIASES = Map.ofEntries(
            Map.entry("flowing_water", "water"),
            Map.entry("falling_water", "water"),
            Map.entry("flowing_lava", "lava"),
            Map.entry("falling_lava", "lava"),
            Map.entry("mob_spawner", "spawner"),
            Map.entry("lapis_lazuli_ore", "lapis_ore"),
            Map.entry("lapis_lazuli_block", "lapis_block"),
            Map.entry("hay", "hay_block"),
            Map.entry("steak", "cooked_beef"),
            Map.entry("raw_porkchop", "porkchop"),
            Map.entry("raw_mutton", "mutton"),
            Map.entry("raw_beef", "beef"),
            Map.entry("raw_chicken", "chicken"),
            Map.entry("snowy_grass", "grass_block"),
            Map.entry("stone_slab", "smooth_stone_slab"),
            Map.entry("wooden_slab", "oak_slab"),
            Map.entry("bed", "red_bed"),
            Map.entry("sapling", "oak_sapling"));

    /** Cache of game block id -> vanilla registry name ("minecraft:granite"). */
    private static final Map<Integer, String> VANILLA_NAMES = new HashMap<>();

    /**
     * Vanilla registry name of one of our registered block ids, e.g.
     * {@code vanillaBlockName(Block.GRANITE)} → {@code "minecraft:granite"}.
     * Uses the texture mapping baked into real_tiles.json when present,
     * otherwise snake-cases the display name; the result is only returned
     * when it actually exists in the vanilla registry lists, so the method
     * answers "does this game block have a vanilla counterpart" too
     * (null = no counterpart, e.g. the Computer).
     */
    public static String vanillaBlockName(int blockId) {
        int u = blockId;
        if (u < 0 || u >= Block.ALL.length || Block.ALL[u] == null) return null;
        String cached = VANILLA_NAMES.get(u);
        if (cached != null) return cached.isEmpty() ? null : cached;
        String name = resolveVanillaName(u, Block.ALL[u].name);
        VANILLA_NAMES.put(u, name == null ? "" : name);
        return name;
    }

    /** True when the given vanilla registry name exists (with or without prefix). */
    public static boolean registryContainsBlock(String name) {
        return listHas(Data.registryBlocks(), name);
    }

    /** Number of entries in the vanilla block registry list. */
    public static int registrySize() {
        return Data.registryBlocks().size();
    }

    /**
     * Sanity report: how many of our registered blocks map to a name in the
     * vanilla registry list, plus the unmapped ids for debugging.
     */
    public static String registryCoverageReport() {
        int total = 0, mapped = 0;
        StringBuilder unmapped = new StringBuilder();
        for (int i = 0; i < Block.ALL.length; i++) {
            if (Block.ALL[i] == null) continue;
            total++;
            if (vanillaBlockName(i) != null) {
                mapped++;
            } else {
                if (unmapped.length() > 0) unmapped.append(", ");
                unmapped.append(i).append('=').append(Block.ALL[i].name);
            }
        }
        double pct = total == 0 ? 0 : 100.0 * mapped / total;
        return String.format("vanilla registry coverage: %d/%d blocks (%.1f%%)%s",
                mapped, total, pct,
                unmapped.length() == 0 ? "" : " — unmapped: " + unmapped);
    }

    /** Tries the baked texture mapping, then snake-casing, against the registry. */
    private static String resolveVanillaName(int u, String displayName) {
        // 1) mapping baked into real_tiles.json ("game_blocks" section)
        String baked = RealTiles.vanillaForBlockId(u);
        if (baked != null) {
            if (baked.startsWith("item:")) baked = baked.substring("item:".length());
            if (listHas(Data.registryBlocks(), baked)) return "minecraft:" + baked;
            if (listHas(Data.registryItems(), baked)) return "minecraft:" + baked;
        }
        // 2) snake-case the display name (strip "(...)" qualifiers)
        String s = displayName.toLowerCase(Locale.ROOT).trim();
        int p = s.indexOf('(');
        if (p >= 0) s = s.substring(0, p).trim();
        s = s.replaceAll("\\s+", "_");
        if (s.startsWith("block_of_")) s = s.substring("block_of_".length()) + "_block";
        s = VANILLA_ALIASES.getOrDefault(s, s);
        if (listHas(Data.registryBlocks(), s)) return "minecraft:" + s;
        if (listHas(Data.registryItems(), s)) return "minecraft:" + s;
        return null;
    }

    /** Registry membership check; accepts the bare name or the minecraft: form. */
    private static boolean listHas(List<String> registry, String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).trim();
        if (n.startsWith("minecraft:")) n = n.substring("minecraft:".length());
        if (n.isEmpty()) return false;
        for (String line : registry) {
            if (line.startsWith("minecraft:") ? line.substring("minecraft:".length()).equals(n)
                                             : line.equals(n)) {
                return true;
            }
        }
        return false;
    }

    // ---- advancement triggers ------------------------------------------------------------

    /** Feeds the "obtain X" advancement triggers (picking up / crafting / smelting). */
    public static void onItemObtained(int itemId, int count) {
        Advancements.obtain(itemId);
    }

    /** Feeds the "place X" triggers (farmland / crops). */
    public static void onBlockPlaced(int blockId) {
        Advancements.place(blockId);
    }

    /** Mining hook - no batch-1 advancement keys off block mining, kept for
     *  future "mine X" triggers (deliberately NOT routed to place triggers). */
    public static void onBlockMined(int blockId) {
        // no trigger in this batch consumes mining events
    }

    /** Crafting result feed - counts as obtaining the crafted item. */
    public static void onCrafted(int resultItemId, int count) {
        Advancements.obtain(resultItemId);
    }

    /** Smelting result feed - counts as obtaining the smelted item. */
    public static void onSmelted(int resultItemId) {
        Advancements.obtain(resultItemId);
    }

    /** Mob kill feed ("zombie", "creeper", ...). */
    public static void onMobKilled(String mobType) {
        Advancements.kill(mobType);
    }

    /** Eating feed (any food) - drives the Husbandry tab root. */
    public static void onAte(int foodItemId) {
        Advancements.ate();
    }

    // ---- toasts -----------------------------------------------------------------------------

    /** Advances the toast slide animations; call once per frame. */
    public static void tickToasts(double dt) {
        Advancements.tick(dt);
    }

    /** Draws the active advancement toasts top-right; call after ui.begin(...). */
    public static void renderToasts(UiRenderer ui, int w, int h) {
        Advancements.render(ui);
    }

    /** Clears advancement progress and pending toasts (new world). */
    public static void resetForNewWorld() {
        Advancements.reset();
    }

    // ---- R3 manual triggers (R3-D) -----------------------------------------------------

    /**
     * Completes an advancement by its data key ("r3/musician", "r3/seasons",
     * "r3/equestrian", ...) regardless of the JSON trigger list. Called by
     * the systems that own the gameplay (MusicBlocks, MobSpawns taming, the
     * brush completion, elytra glide tracking...).
     */
    public static void triggerAdvancement(String key) {
        Advancements.trigger(key);
    }

    /** Reports a season name the player is experiencing (Season Traveler). */
    public static void noteSeason(String seasonName) {
        Advancements.noteSeason(seasonName);
    }

    // ---- QA (com.mineclone.qa.R3D) -----------------------------------------------------

    /** QA: whether an advancement key is completed. */
    public static boolean advancementDoneForTest(String key) {
        return Advancements.doneForTest(key);
    }

    /** QA: number of parsed r3/* advancement definitions. */
    public static int r3AdvancementCountForTest() {
        return Advancements.r3DefCountForTest();
    }

    /** QA: forgets one completion so a trigger can be re-verified. */
    public static void uncompleteAdvancementForTest(String key) {
        Advancements.uncompleteForTest(key);
    }
}
