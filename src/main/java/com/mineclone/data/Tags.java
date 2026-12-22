package com.mineclone.data;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vanilla tag registry (data/tags.json) plus the tool tier tables that
 * drive harvest checks and mining speed. Tag ids are plain ints (W1
 * widened space; legacy ids 0..255 keep their numeric values).
 *
 * Tool ids and speeds follow vanilla: wood 2, stone 4, iron 6, gold 12,
 * diamond 8. Harvest tiers: wood/gold = 0, stone = 1, iron = 2,
 * diamond = 3 (matching requiredTier: 1 stone, 2 iron, 3 diamond).
 */
final class Tags {
    // ---- tool ids (game ids; Items.* constants live at 160..222) -------------
    static final int WOOD_PICKAXE = 161, WOOD_AXE = 162, WOOD_SHOVEL = 163,
            WOOD_HOE = 164, WOOD_SWORD = 165;
    static final int STONE_PICKAXE = 166, STONE_AXE = 167, STONE_SHOVEL = 168,
            STONE_HOE = 169, STONE_SWORD = 170;
    static final int IRON_PICKAXE = 171, IRON_AXE = 172, IRON_SHOVEL = 173,
            IRON_HOE = 174, IRON_SWORD = 175;
    static final int GOLD_PICKAXE = 178, GOLD_AXE = 179, GOLD_SHOVEL = 180,
            GOLD_HOE = 181, GOLD_SWORD = 182;
    static final int DIAMOND_PICKAXE = 183, DIAMOND_AXE = 184, DIAMOND_SHOVEL = 185,
            DIAMOND_HOE = 186, DIAMOND_SWORD = 187;
    static final int SHEARS = 251;                 // agent E4 constant (Items.SHEARS)

    /** One held tool: mine class, mining speed, harvest level. */
    static final class Tool {
        final String clazz;      // "pickaxe"/"axe"/"shovel"/"hoe"/"none"
        final float speed;
        final int harvestTier;   // 0 wood/gold, 1 stone, 2 iron, 3 diamond

        Tool(String clazz, float speed, int harvestTier) {
            this.clazz = clazz;
            this.speed = speed;
            this.harvestTier = harvestTier;
        }
    }

    private static Map<String, Set<Integer>> blockTags;
    private static Map<String, Set<Integer>> itemTags;
    private static Map<Integer, Tool> tools;

    private Tags() {
    }

    static synchronized void ensure() {
        if (blockTags != null) return;
        blockTags = new HashMap<>();
        itemTags = new HashMap<>();
        Map<String, Object> root = Data.tags();
        loadInto(root.get("block_tags"), blockTags);
        loadInto(root.get("item_tags"), itemTags);

        tools = new HashMap<>();
        addTools(WOOD_PICKAXE, "pickaxe", 2f, 0, WOOD_AXE, "axe", WOOD_SHOVEL,
                "shovel", WOOD_HOE, "hoe");
        addTools(STONE_PICKAXE, "pickaxe", 4f, 1, STONE_AXE, "axe", STONE_SHOVEL,
                "shovel", STONE_HOE, "hoe");
        addTools(IRON_PICKAXE, "pickaxe", 6f, 2, IRON_AXE, "axe", IRON_SHOVEL,
                "shovel", IRON_HOE, "hoe");
        addTools(GOLD_PICKAXE, "pickaxe", 12f, 0, GOLD_AXE, "axe", GOLD_SHOVEL,
                "shovel", GOLD_HOE, "hoe");
        addTools(DIAMOND_PICKAXE, "pickaxe", 8f, 3, DIAMOND_AXE, "axe", DIAMOND_SHOVEL,
                "shovel", DIAMOND_HOE, "hoe");
        // swords and shears mine at hand speed; shears matter for drops only
        tools.put(WOOD_SWORD, new Tool("none", 1f, 0));
        tools.put(STONE_SWORD, new Tool("none", 1f, 0));
        tools.put(IRON_SWORD, new Tool("none", 1f, 0));
        tools.put(GOLD_SWORD, new Tool("none", 1f, 0));
        tools.put(DIAMOND_SWORD, new Tool("none", 1f, 0));
        tools.put(SHEARS, new Tool("none", 1f, 0));
    }

    /** Registers pickaxe/axe/shovel/hoe of one tier (id, id+1, id+2, id+3). */
    private static void addTools(int pickaxeId, String pickaxeClass, float speed,
                                 int tier, int axeId, String axeClass,
                                 int shovelId, String shovelClass,
                                 int hoeId, String hoeClass) {
        tools.put(pickaxeId, new Tool(pickaxeClass, speed, tier));
        tools.put(axeId, new Tool(axeClass, speed, tier));
        tools.put(shovelId, new Tool(shovelClass, speed, tier));
        tools.put(hoeId, new Tool(hoeClass, speed, tier));
    }

    private static void loadInto(Object raw, Map<String, Set<Integer>> into) {
        if (!(raw instanceof Map)) return;
        for (Map.Entry<String, Object> e : Data.asMap(raw).entrySet()) {
            Set<Integer> set = new HashSet<>();
            addAll(e.getValue(), set, into, new HashSet<>(), e.getKey());
            into.put(e.getKey(), set);
        }
    }

    /** Flattens ints and "#tag" references (cycle-guarded) into one id set. */
    private static void addAll(Object v, Set<Integer> out,
                               Map<String, Set<Integer>> all, Set<String> seen, String tag) {
        if (v instanceof List) {
            for (Object o : Data.asList(v)) {
                addAll(o, out, all, seen, tag);
            }
        } else if (v instanceof String) {
            String s = (String) v;
            String ref = s.startsWith("#") ? s.substring(1) : s;
            if (ref.equals(tag) || !seen.add(ref)) return;   // self/cycle guard
            Object raw = rawOf(all, ref);
            if (raw != null) addAll(raw, out, all, seen, tag);
        } else if (v instanceof Number) {
            out.add(((Number) v).intValue());   // W1: ids may exceed 255
        }
    }

    private static Object rawOf(Map<String, Set<Integer>> all, String ref) {
        Map<String, Object> root = Data.tags();
        for (String section : new String[] {"item_tags", "block_tags"}) {
            Map<String, Object> m = Data.asMap(root.get(section));
            if (m.containsKey(ref)) return m.get(ref);
        }
        return null;
    }

    // ---- lookups ---------------------------------------------------------------

    /** True when the block id is in the given block tag. */
    static boolean blockIn(int blockId, String tag) {
        ensure();
        Set<Integer> s = blockTags.get(tag);
        return s != null && s.contains(blockId);
    }

    /** True when the item id is in the given item tag (block tags as fallback:
     *  placeables are held in the grid under their block id). */
    static boolean itemIn(int itemId, String tag) {
        ensure();
        Set<Integer> s = itemTags.get(tag);
        if (s != null && s.contains(itemId)) return true;
        s = blockTags.get(tag);
        return s != null && s.contains(itemId);
    }

    /** Union of an item tag and a block tag - recipe ingredient lookup. */
    static Set<Integer> any(String tag) {
        ensure();
        Set<Integer> out = new HashSet<>();
        Set<Integer> s = itemTags.get(tag);
        if (s != null) out.addAll(s);
        s = blockTags.get(tag);
        if (s != null) out.addAll(s);
        return out;
    }

    /** Tool info of a held id, or null for hand / blocks / unknown items. */
    static Tool tool(int heldItemId) {
        ensure();
        return tools.get(heldItemId);
    }

    /** Vanilla mine class of a block from its mineable/* tags, "none" otherwise.
     *  B3: blocks missing from tags.json (e.g. ICE) fall back to the
     *  Block.MINE_CLASS table instead of silently losing their tool bonus. */
    static String mineClass(int blockId) {
        ensure();
        if (inBlockSet(blockId, "mineable/pickaxe")) return "pickaxe";
        if (inBlockSet(blockId, "mineable/axe")) return "axe";
        if (inBlockSet(blockId, "mineable/shovel")) return "shovel";
        if (inBlockSet(blockId, "mineable/hoe")) return "hoe";
        return com.mineclone.world.Block.mineClass(blockId);
    }

    private static boolean inBlockSet(int u, String tag) {
        Set<Integer> s = blockTags.get(tag);
        return s != null && s.contains(u);
    }

    /**
     * Vanilla harvest tier of a block: 0 = any tool incl. hand,
     * 1 = needs stone tier (needs_stone_tool), 2 = needs iron tier,
     * 3 = needs diamond tier (obsidian).
     */
    static int harvestTier(int blockId) {
        ensure();
        if (inBlockSet(blockId, "needs_diamond_tool")) return 3;
        if (inBlockSet(blockId, "needs_iron_tool")) return 2;
        if (inBlockSet(blockId, "needs_stone_tool")) return 1;
        return 0;
    }
}
