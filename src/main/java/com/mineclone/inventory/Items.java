package com.mineclone.inventory;

import com.mineclone.Config;
import com.mineclone.render.TextureAtlas;
import com.mineclone.world.Block;

/**
 * Registry of the non-block items (tools, bow, arrow, stick, armor).
 *
 * Item ids start at ITEM_BASE = 160, ABOVE the functional block range
 * (blocks 108..136), so old save files keep working: legacy saves store
 * items at 108..153 and the loader remaps them by +52.
 *
 * Every consumer that used to call {@code Block.by(id)} on an inventory
 * stack must go through the helpers here instead, because item ids are
 * not valid block ids. Ids >= 128 wrap negative in the signed byte
 * ItemStack id (compared via id & 0xFF).
 */
public final class Items {
    /** First non-block item id (above the extended block range). */
    public static final int ITEM_BASE = 160;
    /** Old item id range (pre-2025 saves): remapped by LEGACY_ITEM_SHIFT. */
    public static final int LEGACY_ITEM_FIRST = 108;
    public static final int LEGACY_ITEM_LAST = 153;
    public static final int LEGACY_ITEM_SHIFT = ITEM_BASE - LEGACY_ITEM_FIRST;

    public static final byte STICK          = (byte) (ITEM_BASE + 0);
    public static final byte WOOD_PICKAXE   = (byte) (ITEM_BASE + 1);
    public static final byte WOOD_AXE       = (byte) (ITEM_BASE + 2);
    public static final byte WOOD_SHOVEL    = (byte) (ITEM_BASE + 3);
    public static final byte WOOD_HOE       = (byte) (ITEM_BASE + 4);
    public static final byte WOOD_SWORD     = (byte) (ITEM_BASE + 5);
    public static final byte STONE_PICKAXE  = (byte) (ITEM_BASE + 6);
    public static final byte STONE_AXE      = (byte) (ITEM_BASE + 7);
    public static final byte STONE_SHOVEL   = (byte) (ITEM_BASE + 8);
    public static final byte STONE_HOE      = (byte) (ITEM_BASE + 9);
    public static final byte STONE_SWORD    = (byte) (ITEM_BASE + 10);
    public static final byte IRON_PICKAXE   = (byte) (ITEM_BASE + 11);
    public static final byte IRON_AXE       = (byte) (ITEM_BASE + 12);
    public static final byte IRON_SHOVEL    = (byte) (ITEM_BASE + 13);
    public static final byte IRON_HOE       = (byte) (ITEM_BASE + 14);
    public static final byte IRON_SWORD     = (byte) (ITEM_BASE + 15);
    public static final byte BOW            = (byte) (ITEM_BASE + 16);
    public static final byte ARROW          = (byte) (ITEM_BASE + 17);
    public static final byte GOLD_PICKAXE   = (byte) (ITEM_BASE + 18);
    public static final byte GOLD_AXE       = (byte) (ITEM_BASE + 19);
    public static final byte GOLD_SHOVEL    = (byte) (ITEM_BASE + 20);
    public static final byte GOLD_HOE       = (byte) (ITEM_BASE + 21);
    public static final byte GOLD_SWORD     = (byte) (ITEM_BASE + 22);
    public static final byte DIAMOND_PICKAXE= (byte) (ITEM_BASE + 23);
    public static final byte DIAMOND_AXE    = (byte) (ITEM_BASE + 24);
    public static final byte DIAMOND_SHOVEL = (byte) (ITEM_BASE + 25);
    public static final byte DIAMOND_HOE    = (byte) (ITEM_BASE + 26);
    public static final byte DIAMOND_SWORD  = (byte) (ITEM_BASE + 27);
    public static final byte COAL           = (byte) (ITEM_BASE + 28);
    public static final byte GOLD_INGOT     = (byte) (ITEM_BASE + 29);
    public static final byte DIAMOND        = (byte) (ITEM_BASE + 30);
    public static final byte EMERALD        = (byte) (ITEM_BASE + 31);
    public static final byte REDSTONE       = (byte) (ITEM_BASE + 32);
    public static final byte LAPIS          = (byte) (ITEM_BASE + 33);
    public static final byte FLINT          = (byte) (ITEM_BASE + 34);
    public static final byte CLAY_BALL      = (byte) (ITEM_BASE + 35);
    public static final byte BRICK_ITEM     = (byte) (ITEM_BASE + 36);
    public static final byte PAPER          = (byte) (ITEM_BASE + 37);
    public static final byte BOOK           = (byte) (ITEM_BASE + 38);
    public static final byte STRING         = (byte) (ITEM_BASE + 39);
    public static final byte BONE           = (byte) (ITEM_BASE + 40);
    public static final byte FEATHER        = (byte) (ITEM_BASE + 41);
    public static final byte LEATHER        = (byte) (ITEM_BASE + 42);
    public static final byte GUNPOWDER      = (byte) (ITEM_BASE + 43);
    public static final byte WHEAT          = (byte) (ITEM_BASE + 44);
    public static final byte SEEDS          = (byte) (ITEM_BASE + 45);
    // ---- new items: iron ingot (real smelting) + the four armor sets ---------
    public static final byte IRON_INGOT     = (byte) (ITEM_BASE + 46);
    public static final byte LEATHER_HELMET = (byte) (ITEM_BASE + 47);
    public static final byte LEATHER_CHESTPLATE = (byte) (ITEM_BASE + 48);
    public static final byte LEATHER_LEGGINGS = (byte) (ITEM_BASE + 49);
    public static final byte LEATHER_BOOTS  = (byte) (ITEM_BASE + 50);
    public static final byte IRON_HELMET    = (byte) (ITEM_BASE + 51);
    public static final byte IRON_CHESTPLATE= (byte) (ITEM_BASE + 52);
    public static final byte IRON_LEGGINGS  = (byte) (ITEM_BASE + 53);
    public static final byte IRON_BOOTS     = (byte) (ITEM_BASE + 54);
    public static final byte GOLD_HELMET    = (byte) (ITEM_BASE + 55);
    public static final byte GOLD_CHESTPLATE= (byte) (ITEM_BASE + 56);
    public static final byte GOLD_LEGGINGS  = (byte) (ITEM_BASE + 57);
    public static final byte GOLD_BOOTS     = (byte) (ITEM_BASE + 58);
    public static final byte DIAMOND_HELMET = (byte) (ITEM_BASE + 59);
    public static final byte DIAMOND_CHESTPLATE = (byte) (ITEM_BASE + 60);
    public static final byte DIAMOND_LEGGINGS = (byte) (ITEM_BASE + 61);
    public static final byte DIAMOND_BOOTS  = (byte) (ITEM_BASE + 62);
    // ---- 26.1 wave 2 reshuffle (byte id space is FULL: 239 blocks + items) ---
    // The previous decorative wave items (salmon/pumpkin pie/netherite/spawn
    // eggs, ids 223..254) were displaced by the contracted ore/stone BLOCK ids
    // 223..238. Spawn eggs survive, shifted to 239..248 (remapLegacy handles
    // old saves); the nugget/netherite/prismarine/salmon-family palette items
    // were dropped. New contracted items live at 249..253 (+254/255 tail).

    /** Food constants: the game's foods ARE food pseudo-blocks (Block ids),
     *  mirrored into the item registry below so Items.* lookups work. */
    public static final byte APPLE          = Block.APPLE;          // 29
    public static final byte BREAD          = Block.BREAD;          // 30
    public static final byte PORKCHOP       = Block.PORKCHOP;       // 93
    public static final byte BEEF           = Block.BEEF;           // 97
    public static final byte COOKED_BEEF    = Block.STEAK;          // 98
    public static final byte COOKED_CHICKEN = Block.COOKED_CHICKEN; // 100
    public static final byte CARROT         = Block.CARROT;         // 101
    public static final byte POTATO         = Block.POTATO;         // 102
    // spawn eggs: right-click on a surface spawns the matching mob.
    // ids follow the Mob.Type enum ordinal order so spawnEggType() is a
    // simple subtraction: {PIG, ZOMBIE, SHEEP, CREEPER, COW, CHICKEN,
    // SKELETON, SPIDER, WOLF, VILLAGER}
    public static final byte EGG_PIG        = (byte) 239;
    public static final byte EGG_ZOMBIE     = (byte) 240;
    public static final byte EGG_SHEEP      = (byte) 241;
    public static final byte EGG_CREEPER    = (byte) 242;
    public static final byte EGG_COW        = (byte) 243;
    public static final byte EGG_CHICKEN    = (byte) 244;
    public static final byte EGG_SKELETON   = (byte) 245;
    public static final byte EGG_SPIDER     = (byte) 246;
    public static final byte EGG_WOLF       = (byte) 247;
    public static final byte EGG_VILLAGER   = (byte) 248;
    // contracted new items (names match the E1 contract; RAW_COPPER, CHARCOAL,
    // SHEARS, FLINT_AND_STEEL and BUCKET keep their contracted ids)
    public static final byte RAW_COPPER     = (byte) 249;
    public static final byte CHARCOAL       = (byte) 250;
    public static final byte SHEARS         = (byte) 251;
    public static final byte FLINT_AND_STEEL= (byte) 252;
    public static final byte BUCKET         = (byte) 253;
    public static final byte RAW_IRON       = (byte) 254;   // contract asked 247: taken by eggs
    public static final byte RAW_GOLD       = (byte) 255;   // contract asked 248: taken by eggs
    /** Highest item id as an INT: ids >= 128 wrap when stored in the byte
     *  ItemStack id (compared via id & 0xFF), so the bound must stay signed. */
    public static final int MAX_ID          = 255;

    /** Legacy id remap for pre-2025 saves (returns the id unchanged for blocks). */
    public static byte remapLegacy(byte id) {
        int u = id & 0xFF;
        if (u >= LEGACY_ITEM_FIRST && u <= LEGACY_ITEM_LAST) {
            return (byte) (u + LEGACY_ITEM_SHIFT);
        }
        // 26.1 wave-2: spawn eggs moved 245..254 -> 239..248 (old saves)
        if (u >= 245 && u <= 254) {
            return (byte) (u - 6);
        }
        return id;
    }

    /** Tool families - mirrored by Block.MINE_CLASS for the speed match. */
    public enum ToolType { NONE, PICKAXE, AXE, SHOVEL, HOE, SWORD, BOW }

    /** One non-block item definition. */
    public static final class Item {
        public final byte id;
        public final String name;
        public final int sprite;        // atlas tile of the flat sprite
        public final ToolType tool;
        public final int tierSpeed;     // mining multiplier on matching material
        public final int attackBonus;   // extra damage when used as a weapon
        public final int maxStack;
        public final int maxDurability; // 0 = no durability (tools/armor > 0)
        public final int defense;       // armor points (0 = not armor)
        public final int food;          // hunger restored when eaten (0 = not food)
        public final float foodSaturation;

        Item(byte id, String name, int sprite, ToolType tool,
             int tierSpeed, int attackBonus, int maxStack,
             int maxDurability, int defense) {
            this(id, name, sprite, tool, tierSpeed, attackBonus, maxStack,
                    maxDurability, defense, 0, 0);
        }

        Item(byte id, String name, int sprite, ToolType tool,
             int tierSpeed, int attackBonus, int maxStack,
             int maxDurability, int defense, int food, float foodSaturation) {
            this.id = id;
            this.name = name;
            this.sprite = sprite;
            this.tool = tool;
            this.tierSpeed = tierSpeed;
            this.attackBonus = attackBonus;
            this.maxStack = maxStack;
            this.maxDurability = maxDurability;
            this.defense = defense;
            this.food = food;
            this.foodSaturation = foodSaturation;
        }
    }

    private static final Item[] REG = new Item[256];

    private static void reg(byte id, String name, int sprite, ToolType tool,
                            int tierSpeed, int attackBonus, int maxStack) {
        reg(id, name, sprite, tool, tierSpeed, attackBonus, maxStack, 0, 0);
    }

    private static void reg(byte id, String name, int sprite, ToolType tool,
                            int tierSpeed, int attackBonus, int maxStack,
                            int maxDurability, int defense) {
        REG[id & 0xFF] = new Item(id, name, sprite, tool, tierSpeed, attackBonus,
                maxStack, maxDurability, defense, 0, 0);
    }

    private static void regFood(byte id, String name, int sprite,
                                int hunger, float saturation) {
        REG[id & 0xFF] = new Item(id, name, sprite, ToolType.NONE, 1, 0, 64,
                0, 0, hunger, saturation);
    }

    static {
        reg(STICK, "Stick", TextureAtlas.T_STICK, ToolType.NONE, 1, 0, 64);

        // wooden tier (speed x2)
        reg(WOOD_PICKAXE, "Wooden Pickaxe", TextureAtlas.T_WOOD_PICKAXE, ToolType.PICKAXE, 2, 0, 1, 60, 0);
        reg(WOOD_AXE,     "Wooden Axe",     TextureAtlas.T_WOOD_AXE,     ToolType.AXE,     2, 0, 1, 60, 0);
        reg(WOOD_SHOVEL,  "Wooden Shovel",  TextureAtlas.T_WOOD_SHOVEL,  ToolType.SHOVEL,  2, 0, 1, 60, 0);
        reg(WOOD_HOE,     "Wooden Hoe",     TextureAtlas.T_WOOD_HOE,     ToolType.HOE,     2, 0, 1, 60, 0);
        reg(WOOD_SWORD,   "Wooden Sword",   TextureAtlas.T_WOOD_SWORD,   ToolType.SWORD,   1, 1, 1, 60, 0);
        // stone tier (speed x4)
        reg(STONE_PICKAXE, "Stone Pickaxe", TextureAtlas.T_STONE_PICKAXE, ToolType.PICKAXE, 4, 0, 1, 132, 0);
        reg(STONE_AXE,     "Stone Axe",     TextureAtlas.T_STONE_AXE,     ToolType.AXE,     4, 0, 1, 132, 0);
        reg(STONE_SHOVEL,  "Stone Shovel",  TextureAtlas.T_STONE_SHOVEL,  ToolType.SHOVEL,  4, 0, 1, 132, 0);
        reg(STONE_HOE,     "Stone Hoe",     TextureAtlas.T_STONE_HOE,     ToolType.HOE,     4, 0, 1, 132, 0);
        reg(STONE_SWORD,   "Stone Sword",   TextureAtlas.T_STONE_SWORD,   ToolType.SWORD,   1, 2, 1, 132, 0);
        // iron tier (speed x6)
        reg(IRON_PICKAXE, "Iron Pickaxe", TextureAtlas.T_IRON_PICKAXE, ToolType.PICKAXE, 6, 0, 1, 251, 0);
        reg(IRON_AXE,     "Iron Axe",     TextureAtlas.T_IRON_AXE,     ToolType.AXE,     6, 0, 1, 251, 0);
        reg(IRON_SHOVEL,  "Iron Shovel",  TextureAtlas.T_IRON_SHOVEL,  ToolType.SHOVEL,  6, 0, 1, 251, 0);
        reg(IRON_HOE,     "Iron Hoe",     TextureAtlas.T_IRON_HOE,     ToolType.HOE,     6, 0, 1, 251, 0);
        reg(IRON_SWORD,   "Iron Sword",   TextureAtlas.T_IRON_SWORD,   ToolType.SWORD,   1, 3, 1, 251, 0);
        // ranged weapon + ammo
        reg(BOW,   "Bow",   TextureAtlas.T_BOW,   ToolType.BOW, 1, 0, 1, 385, 0);
        reg(ARROW, "Arrow", TextureAtlas.T_ARROW, ToolType.NONE, 1, 0, 64);
        // gold tier (fast like the classic gold tools, sword +1)
        reg(GOLD_PICKAXE, "Golden Pickaxe", TextureAtlas.T_GOLD_PICKAXE, ToolType.PICKAXE, 8, 0, 1, 33, 0);
        reg(GOLD_AXE,     "Golden Axe",     TextureAtlas.T_GOLD_AXE,     ToolType.AXE,     8, 0, 1, 33, 0);
        reg(GOLD_SHOVEL,  "Golden Shovel",  TextureAtlas.T_GOLD_SHOVEL,  ToolType.SHOVEL,  8, 0, 1, 33, 0);
        reg(GOLD_HOE,     "Golden Hoe",     TextureAtlas.T_GOLD_HOE,     ToolType.HOE,     8, 0, 1, 33, 0);
        reg(GOLD_SWORD,   "Golden Sword",   TextureAtlas.T_GOLD_SWORD,   ToolType.SWORD,   1, 1, 1, 33, 0);
        // diamond tier (fast, sword +4)
        reg(DIAMOND_PICKAXE, "Diamond Pickaxe", TextureAtlas.T_DIAMOND_PICKAXE, ToolType.PICKAXE, 8, 0, 1, 1562, 0);
        reg(DIAMOND_AXE,     "Diamond Axe",     TextureAtlas.T_DIAMOND_AXE,     ToolType.AXE,     8, 0, 1, 1562, 0);
        reg(DIAMOND_SHOVEL,  "Diamond Shovel",  TextureAtlas.T_DIAMOND_SHOVEL,  ToolType.SHOVEL,  8, 0, 1, 1562, 0);
        reg(DIAMOND_HOE,     "Diamond Hoe",     TextureAtlas.T_DIAMOND_HOE,     ToolType.HOE,     8, 0, 1, 1562, 0);
        reg(DIAMOND_SWORD,   "Diamond Sword",   TextureAtlas.T_DIAMOND_SWORD,   ToolType.SWORD,   1, 4, 1, 1562, 0);
        // materials
        reg(COAL,      "Coal",          TextureAtlas.T_COAL,      ToolType.NONE, 1, 0, 64);
        reg(GOLD_INGOT,"Gold Ingot",    TextureAtlas.T_GOLD_INGOT,ToolType.NONE, 1, 0, 64);
        reg(DIAMOND,   "Diamond",       TextureAtlas.T_DIAMOND_GEM,ToolType.NONE,1, 0, 64);
        reg(EMERALD,   "Emerald",       TextureAtlas.T_EMERALD_GEM,ToolType.NONE,1, 0, 64);
        reg(REDSTONE,  "Redstone Dust", TextureAtlas.T_REDSTONE_DUST,ToolType.NONE,1,0, 64);
        reg(LAPIS,     "Lapis Lazuli",  TextureAtlas.T_LAPIS,     ToolType.NONE, 1, 0, 64);
        reg(FLINT,     "Flint",         TextureAtlas.T_FLINT,     ToolType.NONE, 1, 0, 64);
        reg(CLAY_BALL, "Clay Ball",     TextureAtlas.T_CLAY_BALL, ToolType.NONE, 1, 0, 64);
        reg(BRICK_ITEM,"Brick",         TextureAtlas.T_BRICK_ITEM,ToolType.NONE, 1, 0, 64);
        reg(PAPER,     "Paper",         TextureAtlas.T_PAPER,     ToolType.NONE, 1, 0, 64);
        reg(BOOK,      "Book",          TextureAtlas.T_BOOK,      ToolType.NONE, 1, 0, 64);
        reg(STRING,    "String",        TextureAtlas.T_STRING,    ToolType.NONE, 1, 0, 64);
        reg(BONE,      "Bone",          TextureAtlas.T_BONE,      ToolType.NONE, 1, 0, 64);
        reg(FEATHER,   "Feather",       TextureAtlas.T_FEATHER,   ToolType.NONE, 1, 0, 64);
        reg(LEATHER,   "Leather",       TextureAtlas.T_LEATHER,   ToolType.NONE, 1, 0, 64);
        reg(GUNPOWDER, "Gunpowder",     TextureAtlas.T_GUNPOWDER, ToolType.NONE, 1, 0, 64);
        reg(WHEAT,     "Wheat",         TextureAtlas.T_WHEAT,     ToolType.NONE, 1, 0, 64);
        reg(SEEDS,     "Wheat Seeds",   TextureAtlas.T_SEEDS,     ToolType.NONE, 1, 0, 64);
        reg(IRON_INGOT,"Iron Ingot",    TextureAtlas.T_IRON_INGOT,ToolType.NONE, 1, 0, 64);
        // armor: (defense) leather 1/3/2/1, iron 2/6/5/2, gold 2/5/3/1, diamond 3/8/6/3
        reg(LEATHER_HELMET, "Leather Cap",        TextureAtlas.T_LEATHER_HELMET, ToolType.NONE, 1, 0, 1, 55, 1);
        reg(LEATHER_CHESTPLATE, "Leather Tunic", TextureAtlas.T_LEATHER_CHEST, ToolType.NONE, 1, 0, 1, 80, 3);
        reg(LEATHER_LEGGINGS, "Leather Pants",   TextureAtlas.T_LEATHER_LEGS,  ToolType.NONE, 1, 0, 1, 75, 2);
        reg(LEATHER_BOOTS, "Leather Boots",      TextureAtlas.T_LEATHER_BOOTS, ToolType.NONE, 1, 0, 1, 65, 1);
        reg(IRON_HELMET, "Iron Helmet",          TextureAtlas.T_IRON_HELMET,   ToolType.NONE, 1, 0, 1, 165, 2);
        reg(IRON_CHESTPLATE, "Iron Chestplate", TextureAtlas.T_IRON_CHEST,    ToolType.NONE, 1, 0, 1, 240, 6);
        reg(IRON_LEGGINGS, "Iron Leggings",      TextureAtlas.T_IRON_LEGS,     ToolType.NONE, 1, 0, 1, 225, 5);
        reg(IRON_BOOTS, "Iron Boots",            TextureAtlas.T_IRON_BOOTS,    ToolType.NONE, 1, 0, 1, 195, 2);
        reg(GOLD_HELMET, "Golden Helmet",        TextureAtlas.T_GOLD_HELMET,   ToolType.NONE, 1, 0, 1, 112, 2);
        reg(GOLD_CHESTPLATE, "Golden Chestplate", TextureAtlas.T_GOLD_CHEST,   ToolType.NONE, 1, 0, 1, 160, 5);
        reg(GOLD_LEGGINGS, "Golden Leggings",    TextureAtlas.T_GOLD_LEGS,     ToolType.NONE, 1, 0, 1, 150, 3);
        reg(GOLD_BOOTS, "Golden Boots",          TextureAtlas.T_GOLD_BOOTS,    ToolType.NONE, 1, 0, 1, 130, 1);
        reg(DIAMOND_HELMET, "Diamond Helmet",    TextureAtlas.T_DIAMOND_HELMET,ToolType.NONE, 1, 0, 1, 363, 3);
        reg(DIAMOND_CHESTPLATE, "Diamond Chestplate", TextureAtlas.T_DIAMOND_CHEST, ToolType.NONE, 1, 0, 1, 528, 8);
        reg(DIAMOND_LEGGINGS, "Diamond Leggings", TextureAtlas.T_DIAMOND_LEGS, ToolType.NONE, 1, 0, 1, 495, 6);
        reg(DIAMOND_BOOTS, "Diamond Boots",      TextureAtlas.T_DIAMOND_BOOTS, ToolType.NONE, 1, 0, 1, 429, 3);

        // ---- food pseudo-blocks mirrored into the item registry ----------------
        // (Items.APPLE..Items.CARROT alias the food Block ids; registering them
        //  here too makes Items.isFood/foodValue/iconTile work on either path)
        regFood(APPLE,          "Apple",          TextureAtlas.T_APPLE,          4, 2.4f);
        regFood(BREAD,          "Bread",          TextureAtlas.T_BREAD,          5, 6.0f);
        regFood(PORKCHOP,       "Raw Porkchop",   TextureAtlas.T_PORKCHOP,       3, 1.8f);
        regFood(BEEF,           "Raw Beef",       TextureAtlas.T_BEEF,           3, 1.8f);
        regFood(COOKED_BEEF,    "Steak",          TextureAtlas.T_STEAK,          8, 8.0f);
        regFood(COOKED_CHICKEN, "Cooked Chicken", TextureAtlas.T_CHICKEN_COOK,   6, 6.0f);
        regFood(CARROT,         "Carrot",         TextureAtlas.T_CARROT,         3, 3.0f);
        regFood(POTATO,         "Potato",         TextureAtlas.T_POTATO,         1, 0.6f);

        // ---- 26.1 wave 2: smelting / tool materials ----------------------------
        reg(RAW_COPPER, "Raw Copper",     TextureAtlas.T_RAW_COPPER,     ToolType.NONE, 1, 0, 64);
        reg(RAW_IRON,   "Raw Iron",       TextureAtlas.T_RAW_IRON,       ToolType.NONE, 1, 0, 64);
        reg(RAW_GOLD,   "Raw Gold",       TextureAtlas.T_RAW_GOLD,       ToolType.NONE, 1, 0, 64);
        reg(CHARCOAL,   "Charcoal",       TextureAtlas.T_CHARCOAL,       ToolType.NONE, 1, 0, 64);
        reg(SHEARS,     "Shears",         TextureAtlas.T_SHEARS,         ToolType.NONE, 1, 0, 1, 238, 0);
        reg(FLINT_AND_STEEL, "Flint and Steel", TextureAtlas.T_FLINT_AND_STEEL, ToolType.NONE, 1, 0, 1, 64, 0);
        reg(BUCKET,     "Bucket",         TextureAtlas.T_BUCKET,         ToolType.NONE, 1, 0, 16);

        // spawn eggs: ordinal order matches Mob.Type {PIG, ZOMBIE, SHEEP,
        // CREEPER, COW, CHICKEN, SKELETON, SPIDER, WOLF, VILLAGER}
        reg(EGG_PIG,     "Pig Spawn Egg",      TextureAtlas.T_EGG_PIG,     ToolType.NONE, 1, 0, 64);
        reg(EGG_ZOMBIE,  "Zombie Spawn Egg",   TextureAtlas.T_EGG_ZOMBIE,  ToolType.NONE, 1, 0, 64);
        reg(EGG_SHEEP,   "Sheep Spawn Egg",    TextureAtlas.T_EGG_SHEEP,   ToolType.NONE, 1, 0, 64);
        reg(EGG_CREEPER, "Creeper Spawn Egg",  TextureAtlas.T_EGG_CREEPER, ToolType.NONE, 1, 0, 64);
        reg(EGG_COW,     "Cow Spawn Egg",      TextureAtlas.T_EGG_COW,     ToolType.NONE, 1, 0, 64);
        reg(EGG_CHICKEN, "Chicken Spawn Egg",  TextureAtlas.T_EGG_CHICKEN, ToolType.NONE, 1, 0, 64);
        reg(EGG_SKELETON,"Skeleton Spawn Egg",TextureAtlas.T_EGG_SKELETON,ToolType.NONE, 1, 0, 64);
        reg(EGG_SPIDER,  "Spider Spawn Egg",   TextureAtlas.T_EGG_SPIDER,  ToolType.NONE, 1, 0, 64);
        reg(EGG_WOLF,    "Wolf Spawn Egg",     TextureAtlas.T_EGG_WOLF,    ToolType.NONE, 1, 0, 64);
        reg(EGG_VILLAGER,"Villager Spawn Egg", TextureAtlas.T_EGG_VILLAGER,ToolType.NONE, 1, 0, 64);
    }

    /** True when the id refers to a non-block item. Registry-based: the item
     *  id space interleaves with the block ids above 222, so membership in the
     *  item registry is the only reliable test. */
    public static boolean isItem(byte id) {
        return REG[id & 0xFF] != null;
    }

    /** True for the edible non-block items (hungry heroes need snacks). */
    public static boolean isFood(byte id) {
        Item it = def(id);
        return it != null && it.food > 0;
    }

    /** Hunger restored by an edible item id (0 if not food). */
    public static int foodValue(byte id) {
        Item it = def(id);
        return it != null ? it.food : 0;
    }

    /** Saturation restored by an edible item id. */
    public static float foodSaturation(byte id) {
        Item it = def(id);
        return it != null ? it.foodSaturation : 0;
    }

    /** Mob.Type ordinal of a spawn egg item (or -1 when not an egg). */
    public static int spawnEggType(byte id) {
        int u = id & 0xFF;
        if (u >= (EGG_PIG & 0xFF) && u <= (EGG_VILLAGER & 0xFF)) {
            return u - (EGG_PIG & 0xFF);   // PIG..VILLAGER == Mob.Type ordinal
        }
        return -1;
    }

    public static Item def(byte id) {
        return REG[id & 0xFF];
    }

    /** Display name of any inventory id (block or item). */
    public static String nameOf(byte id) {
        if ((id & 0xFF) == 0) return "Hand";
        Item it = def(id);
        return it != null ? it.name : Block.by(id).name;
    }

    /** Atlas tile used for the flat icon of any inventory id (-1 = none). */
    public static int iconTile(byte id) {
        Item it = def(id);
        if (it != null) return it.sprite;
        int u = id & 0xFF;
        if (u > 0 && u < Block.COUNT && Block.by(id) != Block.by(Block.AIR)) {
            return Block.by(id).texIcon;
        }
        return -1;
    }

    /** The sprite tile for extruded 3D item models (-1 = not a flat item). */
    public static int spriteTile(byte id) {
        Item it = def(id);
        return it != null ? it.sprite : -1;
    }

    public static ToolType toolType(byte id) {
        Item it = def(id);
        return it != null ? it.tool : ToolType.NONE;
    }

    /** Max stack size of any inventory id (tools don't stack). */
    public static int maxStack(byte id) {
        Item it = def(id);
        return it != null ? it.maxStack : Config.MAX_STACK;
    }

    /** Max durability of an id (0 = no durability). */
    public static int maxDurability(byte id) {
        Item it = def(id);
        return it != null ? it.maxDurability : 0;
    }

    /** Armor points of an id (0 = not armor). */
    public static int defense(byte id) {
        Item it = def(id);
        return it != null ? it.defense : 0;
    }

    /** True when the id is one of the 16 armor pieces. */
    public static boolean isArmor(byte id) {
        return defense(id) > 0;
    }

    /** Armor slot kind of an armor id: 0 helmet, 1 chest, 2 legs, 3 boots (-1 = not armor).
     *  (Ids >= 128 wrap negative in the signed byte - compare UNSIGNED views.) */
    public static int armorSlot(byte id) {
        if (!isArmor(id)) return -1;
        int u = id & 0xFF;
        if (u == (LEATHER_HELMET & 0xFF) || u == (IRON_HELMET & 0xFF)
                || u == (GOLD_HELMET & 0xFF) || u == (DIAMOND_HELMET & 0xFF)) return 0;
        if (u == (LEATHER_CHESTPLATE & 0xFF) || u == (IRON_CHESTPLATE & 0xFF)
                || u == (GOLD_CHESTPLATE & 0xFF) || u == (DIAMOND_CHESTPLATE & 0xFF)) return 1;
        if (u == (LEATHER_LEGGINGS & 0xFF) || u == (IRON_LEGGINGS & 0xFF)
                || u == (GOLD_LEGGINGS & 0xFF) || u == (DIAMOND_LEGGINGS & 0xFF)) return 2;
        return 3;
    }

    /**
     * Mining speed multiplier of the held id against a block mine class
     * ("pickaxe"/"axe"/"shovel"/"hoe"). Bare hand and mismatched tools = 1.
     */
    public static float mineSpeed(byte heldId, String mineClass) {
        Item it = def(heldId);
        if (it == null || mineClass == null || mineClass.equals("none")) return 1f;
        return switch (it.tool) {
            case PICKAXE -> mineClass.equals("pickaxe") ? it.tierSpeed : 1f;
            case AXE     -> mineClass.equals("axe") ? it.tierSpeed : 1f;
            case SHOVEL  -> mineClass.equals("shovel") ? it.tierSpeed : 1f;
            case HOE     -> mineClass.equals("hoe") ? it.tierSpeed : 1f;
            default -> 1f;
        };
    }

    /** Total attack damage of the held id (base punch + weapon bonus). */
    public static int attackDamage(byte heldId) {
        Item it = def(heldId);
        return Config.ATTACK_DAMAGE + (it != null ? it.attackBonus : 0);
    }

    /** Search all item names for the /give command (uppercase compare). */
    public static byte findByName(String upper) {
        for (int i = ITEM_BASE; i <= MAX_ID; i++) {
            Item it = REG[i];
            if (it != null && it.name.toUpperCase().equals(upper)) return it.id;
        }
        for (int i = ITEM_BASE; i <= MAX_ID; i++) {
            Item it = REG[i];
            if (it != null && it.name.toUpperCase().contains(upper)) return it.id;
        }
        return 0;
    }

    /** Every non-block item id (for the creative palette). */
    public static java.util.List<Byte> all() {
        java.util.List<Byte> out = new java.util.ArrayList<>();
        for (int i = ITEM_BASE; i <= MAX_ID; i++) out.add((byte) i);
        return out;
    }
}
