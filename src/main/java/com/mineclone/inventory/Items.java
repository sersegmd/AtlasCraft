package com.mineclone.inventory;

import com.mineclone.Config;
import com.mineclone.render.TextureAtlas;
import com.mineclone.world.Block;

/**
 * Registry of the non-block items (tools, bow, arrow, stick, armor).
 *
 * The signed-byte id space (256 slots) is SHARED between blocks and items
 * and is completely saturated: blocks own 0..159 + 223..238 (+ the 26.2
 * redstone wave 239..253), items own 160..222, and the raw-metal items
 * 249/254/255 are pinned there by loot_blocks.json. The 26.2 brewing and
 * minecart wave therefore lives in RECLAIMED low slots whose block entries
 * can never reach an inventory (fluid levels, bed foot, spawner, upper door
 * halves) plus two creative-only slots (furnace-lit 109, farmland 110).
 * The V1 content wave (iron/gold nugget, slime ball, blaze rod, ender
 * pearl) takes the LAST such slots: the wheat-crop states 111..114 and the
 * piston head 241 - see the reclaim note at those constants. That overlap
 * is safe because:
 *  - isItem()/nameOf()/iconTile() resolve ITEM ids through this registry
 *    first, and the shadowed block ids never appear in a stack;
 *  - ids whose block IS placeable (109/110) resolve to the item in the UI,
 *    which is exactly what the player is holding there.
 * Old item ids (pre-2025 saves: 108..153) remap by +52 through
 * remapLegacy; the spawn eggs (pre-26.1 saves: 245..254) remap to their
 * new contiguous run 31..40 so {@link #spawnEggType} stays a subtraction.
 */
public final class Items {
    /** First non-block item id (above the extended block range). */
    public static final int ITEM_BASE = 160;
    /** Old item id range (pre-2025 saves): remapped by LEGACY_ITEM_SHIFT. */
    public static final int LEGACY_ITEM_FIRST = 108;
    public static final int LEGACY_ITEM_LAST = 153;
    public static final int LEGACY_ITEM_SHIFT = ITEM_BASE - LEGACY_ITEM_FIRST;

    public static final int STICK = ITEM_BASE + 0;
    public static final int WOOD_PICKAXE = ITEM_BASE + 1;
    public static final int WOOD_AXE = ITEM_BASE + 2;
    public static final int WOOD_SHOVEL = ITEM_BASE + 3;
    public static final int WOOD_HOE = ITEM_BASE + 4;
    public static final int WOOD_SWORD = ITEM_BASE + 5;
    public static final int STONE_PICKAXE = ITEM_BASE + 6;
    public static final int STONE_AXE = ITEM_BASE + 7;
    public static final int STONE_SHOVEL = ITEM_BASE + 8;
    public static final int STONE_HOE = ITEM_BASE + 9;
    public static final int STONE_SWORD = ITEM_BASE + 10;
    public static final int IRON_PICKAXE = ITEM_BASE + 11;
    public static final int IRON_AXE = ITEM_BASE + 12;
    public static final int IRON_SHOVEL = ITEM_BASE + 13;
    public static final int IRON_HOE = ITEM_BASE + 14;
    public static final int IRON_SWORD = ITEM_BASE + 15;
    public static final int BOW = ITEM_BASE + 16;
    public static final int ARROW = ITEM_BASE + 17;
    public static final int GOLD_PICKAXE = ITEM_BASE + 18;
    public static final int GOLD_AXE = ITEM_BASE + 19;
    public static final int GOLD_SHOVEL = ITEM_BASE + 20;
    public static final int GOLD_HOE = ITEM_BASE + 21;
    public static final int GOLD_SWORD = ITEM_BASE + 22;
    public static final int DIAMOND_PICKAXE = ITEM_BASE + 23;
    public static final int DIAMOND_AXE = ITEM_BASE + 24;
    public static final int DIAMOND_SHOVEL = ITEM_BASE + 25;
    public static final int DIAMOND_HOE = ITEM_BASE + 26;
    public static final int DIAMOND_SWORD = ITEM_BASE + 27;
    public static final int COAL = ITEM_BASE + 28;
    public static final int GOLD_INGOT = ITEM_BASE + 29;
    public static final int DIAMOND = ITEM_BASE + 30;
    public static final int EMERALD = ITEM_BASE + 31;
    public static final int REDSTONE = ITEM_BASE + 32;
    public static final int LAPIS = ITEM_BASE + 33;
    public static final int FLINT = ITEM_BASE + 34;
    public static final int CLAY_BALL = ITEM_BASE + 35;
    public static final int BRICK_ITEM = ITEM_BASE + 36;
    public static final int PAPER = ITEM_BASE + 37;
    public static final int BOOK = ITEM_BASE + 38;
    public static final int STRING = ITEM_BASE + 39;
    public static final int BONE = ITEM_BASE + 40;
    public static final int FEATHER = ITEM_BASE + 41;
    public static final int LEATHER = ITEM_BASE + 42;
    public static final int GUNPOWDER = ITEM_BASE + 43;
    public static final int WHEAT = ITEM_BASE + 44;
    public static final int SEEDS = ITEM_BASE + 45;
    // ---- new items: iron ingot (real smelting) + the four armor sets ---------
    public static final int IRON_INGOT = ITEM_BASE + 46;
    public static final int LEATHER_HELMET = ITEM_BASE + 47;
    public static final int LEATHER_CHESTPLATE = ITEM_BASE + 48;
    public static final int LEATHER_LEGGINGS = ITEM_BASE + 49;
    public static final int LEATHER_BOOTS = ITEM_BASE + 50;
    public static final int IRON_HELMET = ITEM_BASE + 51;
    public static final int IRON_CHESTPLATE = ITEM_BASE + 52;
    public static final int IRON_LEGGINGS = ITEM_BASE + 53;
    public static final int IRON_BOOTS = ITEM_BASE + 54;
    public static final int GOLD_HELMET = ITEM_BASE + 55;
    public static final int GOLD_CHESTPLATE = ITEM_BASE + 56;
    public static final int GOLD_LEGGINGS = ITEM_BASE + 57;
    public static final int GOLD_BOOTS = ITEM_BASE + 58;
    public static final int DIAMOND_HELMET = ITEM_BASE + 59;
    public static final int DIAMOND_CHESTPLATE = ITEM_BASE + 60;
    public static final int DIAMOND_LEGGINGS = ITEM_BASE + 61;
    public static final int DIAMOND_BOOTS = ITEM_BASE + 62;
    // ---- 26.1 wave 2 reshuffle (byte id space is FULL: 239 blocks + items) ---
    // The previous decorative wave items (salmon/pumpkin pie/netherite/spawn
    // eggs, ids 223..254) were displaced by the contracted ore/stone BLOCK ids
    // 223..238. Spawn eggs survive, shifted to 239..248 (remapLegacy handles
    // old saves); the nugget/netherite/prismarine/salmon-family palette items
    // were dropped. New contracted items live at 249..253 (+254/255 tail).

    /** Food constants: the game's foods ARE food pseudo-blocks (Block ids),
     *  mirrored into the item registry below so Items.* lookups work. */
    public static final int APPLE = Block.APPLE; // 29
    public static final int BREAD = Block.BREAD; // 30
    public static final int PORKCHOP = Block.PORKCHOP; // 93
    public static final int BEEF = Block.BEEF; // 97
    public static final int COOKED_BEEF = Block.STEAK; // 98
    public static final int COOKED_CHICKEN = Block.COOKED_CHICKEN; // 100
    public static final int CARROT = Block.CARROT; // 101
    public static final int POTATO = Block.POTATO; // 102
    // ---- 26.2 brewing / minecarts: reclaimed slots (see class javadoc) ------
    // Follows the established 26.1 reclaim convention (spawn eggs already
    // live on the water-flow ids 31..40 the same way): a byte id resolves
    // through Items.REG when held as a stack and through Block.ALL when
    // placed in the world, and these ids can never hold the other meaning:
    // 41..47 are fluid levels (fluids are never placeable/stackable) and
    // 120..123 are door-top halves (the door code writes them straight into
    // the world and never routes them through an ItemStack - only the door
    // ITEM id exists in stacks). Consumers that branch on these items do so
    // BEFORE the generic place-block path (Game use-item ordering), so a
    // potion/bucket stack can never fall through to Block placement.
    public static final int MINECART = 41;   // rides Block.isRail tracks
    public static final int SUGAR = 42;   // speed potion ingredient
    public static final int GLASS_BOTTLE = 43;   // filled by right-clicking water
    public static final int POTION_WATER = 44;   // brewing base (vanilla Water Bottle)
    public static final int POTION_SPEED = 45;   // brew sugar -> speed
    public static final int POTION_STRENGTH = 46;   // brew gold ingot -> strength
    public static final int POTION_REGEN = 47;   // brew apple -> regeneration
    public static final int POTION_NIGHT_VISION = 120; // brew carrot -> night vision
    public static final int POTION_FIRE_RES = 121; // brew flint -> fire resistance
    public static final int WATER_BUCKET = 122;  // places a water source, returns BUCKET
    public static final int LAVA_BUCKET = 123;  // places lava, long furnace fuel

    // spawn eggs: right-click on a surface spawns the matching mob.
    // ids are one contiguous run (31..40) in Mob.Type enum ordinal order so
    // spawnEggType() stays a simple subtraction: {PIG, ZOMBIE, SHEEP,
    // CREEPER, COW, CHICKEN, SKELETON, SPIDER, WOLF, VILLAGER}. They used to
    // live at 239..248; that range is now the 26.2 BLOCK wave, so old saves
    // remap through remapLegacy.
    public static final int EGG_PIG = 31;
    public static final int EGG_ZOMBIE = 32;
    public static final int EGG_SHEEP = 33;
    public static final int EGG_CREEPER = 34;
    public static final int EGG_COW = 35;
    public static final int EGG_CHICKEN = 36;
    public static final int EGG_SKELETON = 37;
    public static final int EGG_SPIDER = 38;
    public static final int EGG_WOLF = 39;
    public static final int EGG_VILLAGER = 40;
    // contracted 26.1 items rehoused into the same reclaimed slots
    // (RAW_COPPER/RAW_IRON/RAW_GOLD stay at 249/254/255: loot_blocks.json
    // pins those three numeric ids for the ore drops). The shared byte
    // space is packed: stacks always resolve through Items.REG, world
    // cells through Block.ALL, and a reclaimed slot is only valid when its
    // block def can never be placed from a stack (fluids, door halves).
    public static final int CHARCOAL = 125;  // was 250 (bed-foot slot)
    public static final int SHEARS = 128;  // was 251 (spawner slot)
    public static final int FLINT_AND_STEEL = 109;  // was 252 (furnace-lit slot)
    public static final int BUCKET = 110;  // was 253 (farmland slot)

    // ---- V1 content wave: the LAST reclaimed slots ---------------------------
    // The shared byte id space is 100% saturated (see Block.COUNT = 256);
    // a programmatic audit found exactly five slots whose BLOCK definitions
    // can never surface in an ItemStack:
    //   111..114 - the wheat-crop growth states: written into chunks by the
    //     crop engine, never obtainable as stacks (loot_blocks.json pays out
    //     wheat 204 / seeds 205), no recipes produce them. Registering items
    //     here follows the 26.2 reclaim convention (furnace-lit 109, farmland
    //     110, spawn eggs on fluids 31..40): crop growth, planting and loot
    //     are untouched because they resolve through Block.ALL / the loot
    //     tables, and only the redundant creative-palette rows of the four
    //     crop states are taken over by these items.
    //   241 - the piston extension head: placeable=false, drop=AIR, so no
    //     code path can ever produce a stack with this id.
    // Ids >= 128 wrap negative in ItemStack.id - compare via (id & 0xFF).
    public static final int IRON_NUGGET = 111;
    public static final int GOLD_NUGGET = 112;
    public static final int SLIME_BALL = 113;
    public static final int BLAZE_ROD = 114;
    public static final int ENDER_PEARL = 241;

    public static final int RAW_COPPER = 249;
    public static final int RAW_IRON = 254;   // contract asked 247: taken by eggs
    public static final int RAW_GOLD = 255;   // contract asked 248: taken by eggs
    /**
     * Highest item id of the WIDENED id space. Pre-W1 the byte id space was
     * saturated (0..255) and items lived in reclaimed slots; the W1 wave
     * moves to plain int ids with the first REAL free range at 300+
     * (REG_EXT map). Legacy numeric ids (160..255, reclaimed low slots)
     * are UNCHANGED so saves / packets stay compatible.
     */
    public static final int MAX_ID          = 65535;
    /** First id of the W1 item wave (beyond both the block range and the
     *  legacy 160..255 item range - no collisions, no renumbering). */
    public static final int WAVE_BASE       = 300;

    // ---- W1 item wave (ids 300..313, REG_EXT; the 20-item wave is these 14
    // plus the 5 V1 reclaimed-slot items plus cookie) ------------------------
    public static final int BLAZE_POWDER      = WAVE_BASE + 0;   // 300
    public static final int MAGMA_CREAM       = WAVE_BASE + 1;   // 301
    public static final int GHAST_TEAR        = WAVE_BASE + 2;   // 302
    public static final int HONEYCOMB         = WAVE_BASE + 3;   // 303
    public static final int HONEY_BOTTLE      = WAVE_BASE + 4;   // 304 (drinkable food 6/2.4)
    public static final int SWEET_BERRIES     = WAVE_BASE + 5;   // 305 (food 2)
    public static final int GLOW_BERRIES      = WAVE_BASE + 6;   // 306 (food 2)
    public static final int SPIDER_EYE        = WAVE_BASE + 7;   // 307 (food 4)
    public static final int FIRE_CHARGE       = WAVE_BASE + 8;   // 308
    public static final int EXPERIENCE_BOTTLE = WAVE_BASE + 9;   // 309
    public static final int TOTEM_OF_UNDYING  = WAVE_BASE + 10;  // 310
    public static final int BOWL              = WAVE_BASE + 11;  // 311
    public static final int MUSIC_DISC_13     = WAVE_BASE + 12;  // 312
    public static final int MUSIC_DISC_CAT    = WAVE_BASE + 13;  // 313
    public static final int GOLDEN_APPLE      = WAVE_BASE + 14;  // 314 (food 4/9.6, the 20th new item)

    // ---- R3 item wave (ids 315..371): combat, transport, fishing, dyeing ----
    public static final int R3_BASE           = 315;
    public static final int TRIDENT           = R3_BASE + 0;   // 315
    public static final int CROSSBOW          = R3_BASE + 1;   // 316
    public static final int SHIELD            = R3_BASE + 2;   // 317
    public static final int ELYTRA            = R3_BASE + 3;   // 318
    public static final int FIREWORK_ROCKET   = R3_BASE + 4;   // 319
    public static final int SADDLE            = R3_BASE + 5;   // 320
    public static final int HORSE_ARMOR_IRON  = R3_BASE + 6;   // 321
    public static final int HORSE_ARMOR_GOLD  = R3_BASE + 7;   // 322
    public static final int HORSE_ARMOR_DIAMOND = R3_BASE + 8; // 323
    public static final int LEAD              = R3_BASE + 9;   // 324
    public static final int NAME_TAG          = R3_BASE + 10;  // 325
    public static final int DYE_WHITE         = R3_BASE + 11;  // 326
    public static final int DYE_ORANGE        = R3_BASE + 12;  // 327
    public static final int DYE_MAGENTA       = R3_BASE + 13;  // 328
    public static final int DYE_LT_BLUE       = R3_BASE + 14;  // 329
    public static final int DYE_YELLOW        = R3_BASE + 15;  // 330
    public static final int DYE_LIME          = R3_BASE + 16;  // 331
    public static final int DYE_PINK          = R3_BASE + 17;  // 332
    public static final int DYE_GRAY          = R3_BASE + 18;  // 333
    public static final int DYE_LT_GRAY       = R3_BASE + 19;  // 334
    public static final int DYE_CYAN          = R3_BASE + 20;  // 335
    public static final int DYE_PURPLE        = R3_BASE + 21;  // 336
    public static final int DYE_BLUE          = R3_BASE + 22;  // 337
    public static final int DYE_BROWN         = R3_BASE + 23;  // 338
    public static final int DYE_GREEN         = R3_BASE + 24;  // 339
    public static final int DYE_RED           = R3_BASE + 25;  // 340
    public static final int DYE_BLACK         = R3_BASE + 26;  // 341
    public static final int FISHING_ROD       = R3_BASE + 27;  // 342
    public static final int FISH_COD          = R3_BASE + 28;  // 343
    public static final int FISH_SALMON       = R3_BASE + 29;  // 344
    public static final int FISH_TROPICAL     = R3_BASE + 30;  // 345
    public static final int FISH_PUFFERFISH   = R3_BASE + 31;  // 346
    public static final int SPECTRAL_ARROW    = R3_BASE + 32;  // 347
    public static final int POISON_ARROW      = R3_BASE + 33;  // 348
    public static final int DISC_BLOCKS       = R3_BASE + 34;  // 349
    public static final int DISC_CHIRP        = R3_BASE + 35;  // 350
    public static final int DISC_FAR          = R3_BASE + 36;  // 351
    public static final int WRITABLE_BOOK     = R3_BASE + 37;  // 352
    public static final int WRITTEN_BOOK      = R3_BASE + 38;  // 353
    public static final int BRUSH             = R3_BASE + 39;  // 354
    public static final int POTTERY_SHERD     = R3_BASE + 40;  // 355
    public static final int BACKPACK          = R3_BASE + 41;  // 356
    public static final int BEETROOT_SEEDS    = R3_BASE + 42;  // 357
    public static final int BEETROOT          = R3_BASE + 43;  // 358
    public static final int BEETROOT_SOUP     = R3_BASE + 44;  // 359
    public static final int PUMPKIN_PIE       = R3_BASE + 45;  // 360
    public static final int EGG_HORSE         = R3_BASE + 46;  // 361
    public static final int EGG_CAT           = R3_BASE + 47;  // 362
    public static final int EGG_BEE           = R3_BASE + 48;  // 363
    public static final int EGG_DOLPHIN       = R3_BASE + 49;  // 364
    public static final int EGG_AXOLOTL       = R3_BASE + 50;  // 365
    public static final int EGG_CAMEL         = R3_BASE + 51;  // 366
    public static final int EGG_LLAMA         = R3_BASE + 52;  // 367
    public static final int EGG_IRON_GOLEM    = R3_BASE + 53;  // 368
    public static final int EGG_SNOW_GOLEM    = R3_BASE + 54;  // 369
    public static final int EGG_PILLAGER      = R3_BASE + 55;  // 370
    public static final int EGG_WITHER        = R3_BASE + 56;  // 371
    /** Rideable oak boat (R3 final integration): placed on water, right-click
     *  mounts it (Boat.controlRide steers while riding). */
    public static final int BOAT              = R3_BASE + 57;  // 372

    /** Dye ids in vanilla rainbow order, white first (matching wool ids). */
    public static final int[] DYE_IDS = { DYE_WHITE, DYE_ORANGE, DYE_MAGENTA,
            DYE_LT_BLUE, DYE_YELLOW, DYE_LIME, DYE_PINK, DYE_GRAY,
            DYE_LT_GRAY, DYE_CYAN, DYE_PURPLE, DYE_BLUE, DYE_BROWN,
            DYE_GREEN, DYE_RED, DYE_BLACK };
    /** R3 spawn eggs -> Mob.Type ordinal (Mob.Type.values()[...]). */
    public static final int[] R3_EGG_IDS = { EGG_HORSE, EGG_CAT, EGG_BEE,
            EGG_DOLPHIN, EGG_AXOLOTL, EGG_CAMEL, EGG_LLAMA, EGG_IRON_GOLEM,
            EGG_SNOW_GOLEM, EGG_PILLAGER, EGG_WITHER };
    /** Music discs incl. the two shipped W1 ones - jukebox order. */
    public static final int[] DISC_IDS = { MUSIC_DISC_13, MUSIC_DISC_CAT,
            DISC_BLOCKS, DISC_CHIRP, DISC_FAR };

    /**
     * Legacy id remap for pre-2025 saves (returns the id unchanged for
     * blocks and for current-range ids). Importers pass ids that came off
     * the wire / disk as UNSIGNED bytes (0..255); anything >= WAVE_BASE is
     * already current and passes through untouched.
     */
    public static int remapLegacy(int id) {
        int u = id & 0xFFFF;
        if (u >= LEGACY_ITEM_FIRST && u <= LEGACY_ITEM_LAST) {
            return u + LEGACY_ITEM_SHIFT;
        }
        // 26.1 wave-2 + 26.2: spawn eggs moved twice. Legacy saves carry them
        // at 245..254 (PIG..VILLAGER); they now live at the contiguous run
        // 31..40 so spawnEggType() keeps its subtraction.
        if (u >= 245 && u <= 254) {
            return u - 214;
        }
        return u;
    }

    /** Tool families - mirrored by Block.MINE_CLASS for the speed match. */
    public enum ToolType { NONE, PICKAXE, AXE, SHOVEL, HOE, SWORD, BOW }

    /** One non-block item definition. */
    public static final class Item {
        public final int id;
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

        Item(int id, String name, int sprite, ToolType tool,
             int tierSpeed, int attackBonus, int maxStack,
             int maxDurability, int defense) {
            this(id, name, sprite, tool, tierSpeed, attackBonus, maxStack,
                    maxDurability, defense, 0, 0);
        }

        Item(int id, String name, int sprite, ToolType tool,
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

    /**
     * Item registry, hybrid like Block: the legacy 256-slot array keeps its
     * exact pre-W1 layout (ids 0..255, including the reclaimed slots), and
     * the W1 wave (ids >= {@link #WAVE_BASE}) lives in {@link #REG_EXT}.
     * Lookups go through {@link #def(int)} only.
     */
    private static final Item[] REG = new Item[256];
    private static final java.util.Map<Integer, Item> REG_EXT =
            new java.util.HashMap<>();

    private static void reg(int id, String name, int sprite, ToolType tool,
                            int tierSpeed, int attackBonus, int maxStack) {
        reg(id, name, sprite, tool, tierSpeed, attackBonus, maxStack, 0, 0);
    }

    private static void reg(int id, String name, int sprite, ToolType tool,
                            int tierSpeed, int attackBonus, int maxStack,
                            int maxDurability, int defense) {
        Item it = new Item(id, name, sprite, tool, tierSpeed, attackBonus,
                maxStack, maxDurability, defense, 0, 0);
        if (id >= 0 && id < 256) REG[id] = it; else REG_EXT.put(id, it);
    }

    private static void regFood(int id, String name, int sprite,
                                int hunger, float saturation) {
        regFoodStack(id, name, sprite, hunger, saturation, 64);
    }

    /** Food item with an explicit stack size (honey bottle: 16 like vanilla). */
    private static void regFoodStack(int id, String name, int sprite,
                                     int hunger, float saturation, int maxStack) {
        Item it = new Item(id, name, sprite, ToolType.NONE, 1, 0, maxStack,
                0, 0, hunger, saturation);
        if (id >= 0 && id < 256) REG[id] = it; else REG_EXT.put(id, it);
    }

    /** Drinkable item (potions): never stacks, no food value - drinking is
     *  detected through {@link #isPotion} instead of the food tables. */
    private static void regDrink(int id, String name, int sprite) {
        Item it = new Item(id, name, sprite, ToolType.NONE, 1, 0, 1,
                0, 0, 0, 0);
        if (id >= 0 && id < 256) REG[id] = it; else REG_EXT.put(id, it);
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

        // ---- 26.2 brewing / minecarts ------------------------------------------
        // V1: sprites point at the REAL mc26 item tiles (TextureAtlas.T_R_*,
        // ids 3000+ in atlas_real.png, baked by scripts/bake_mc_atlas.py).
        // The procedural 405..415 painters remain as the headless fallback.
        reg(MINECART,     "Minecart",           TextureAtlas.T_R_MINECART,     ToolType.NONE, 1, 0, 64);
        reg(SUGAR,        "Sugar",              TextureAtlas.T_R_SUGAR,        ToolType.NONE, 1, 0, 64);
        reg(GLASS_BOTTLE, "Glass Bottle",       TextureAtlas.T_R_GLASS_BOTTLE, ToolType.NONE, 1, 0, 64);
        // potions: one dose per stack, no food value; drinking runs through
        // Items.isPotion (see Game's right-click handling), not the food path.
        regDrink(POTION_WATER,        "Water Bottle",              TextureAtlas.T_R_POTION_WATER);
        regDrink(POTION_SPEED,        "Potion of Speed",           TextureAtlas.T_R_POTION_SPEED);
        regDrink(POTION_STRENGTH,     "Potion of Strength",        TextureAtlas.T_R_POTION_STRENGTH);
        regDrink(POTION_REGEN,        "Potion of Regeneration",    TextureAtlas.T_R_POTION_REGEN);
        regDrink(POTION_NIGHT_VISION, "Potion of Night Vision",    TextureAtlas.T_R_POTION_NIGHT_VISION);
        regDrink(POTION_FIRE_RES,     "Potion of Fire Resistance", TextureAtlas.T_R_POTION_FIRE_RES);
        // filled buckets: one fluid source each, never stacked (vanilla)
        reg(WATER_BUCKET, "Water Bucket", TextureAtlas.T_R_WATER_BUCKET, ToolType.NONE, 1, 0, 1);
        reg(LAVA_BUCKET,  "Lava Bucket",  TextureAtlas.T_R_LAVA_BUCKET,  ToolType.NONE, 1, 0, 1);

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

        // ---- V1 content wave (reclaimed slots 111..114 + 241, see above) ------
        // Sprites are the real mc26 item textures baked into atlas_real.png
        // (TextureAtlas.T_R_*, pasted over the canvas by pasteRealAtlas).
        // Ender pearl stacks at 16 like vanilla; the rest stack at 64.
        reg(IRON_NUGGET, "Iron Nugget", TextureAtlas.T_R_IRON_NUGGET, ToolType.NONE, 1, 0, 64);
        reg(GOLD_NUGGET, "Gold Nugget", TextureAtlas.T_R_GOLD_NUGGET, ToolType.NONE, 1, 0, 64);
        reg(SLIME_BALL,  "Slime Ball",  TextureAtlas.T_R_SLIME_BALL,  ToolType.NONE, 1, 0, 64);
        reg(BLAZE_ROD,   "Blaze Rod",   TextureAtlas.T_R_BLAZE_ROD,   ToolType.NONE, 1, 0, 64);
        reg(ENDER_PEARL, "Ender Pearl", TextureAtlas.T_R_ENDER_PEARL, ToolType.NONE, 1, 0, 16);

        // ---- W1 content wave: the first ids BEYOND the byte space (300..313) --
        // Ids sit above both the block range and the legacy 160..255 item run
        // (no collisions, nothing renumbered) and resolve through REG_EXT (see
        // def()). 14 new items + the 5 V1 items + cookie = the 20-item wave.
        //
        // Sprites: the real mc26 icons live in textures/atlas_items.png
        // ("game_items" in real_tiles.json, ids 113..128). There are NO
        // TextureAtlas T_R_* constants for them (TextureAtlas is not extended
        // this wave), so the sprite field resolves at class-init through
        // RealTiles.itemTileOf(name) - the same direct-id path the UI uses
        // via Game.REAL_ITEM_NAMES + realItemTile() (which draws from the
        // atlas_items.png texture itself). Fallback (-1 = no baked icon)
        // keeps the icon path safe headless.
        //
        // Food values follow vanilla: honey bottle 6 (drinkable, stacks 16),
        // sweet/glow berries 2, spider eye 4 (stacks 64).
        regItem(BLAZE_POWDER,      "Blaze Powder",       "blaze_powder",       64, 0, 0);
        regItem(MAGMA_CREAM,       "Magma Cream",        "magma_cream",        64, 0, 0);
        regItem(GHAST_TEAR,        "Ghast Tear",         "ghast_tear",         64, 0, 0);
        regItem(HONEYCOMB,         "Honeycomb",          "honeycomb",          64, 0, 0);
        regFoodStack(HONEY_BOTTLE, "Honey Bottle",       itemSprite("honey_bottle"),
                                6, 2.4f, 16);   // drinkable food (vanilla 6 hunger)
        regFood(SWEET_BERRIES,     "Sweet Berries",      itemSprite("sweet_berries"),  2, 0.4f);
        regFood(GLOW_BERRIES,      "Glow Berries",       itemSprite("glow_berries"),   2, 0.4f);
        regFood(SPIDER_EYE,        "Spider Eye",         itemSprite("spider_eye"),     4, 0.8f);
        regItem(FIRE_CHARGE,       "Fire Charge",        "fire_charge",        64, 0, 0);
        regItem(EXPERIENCE_BOTTLE, "Bottle o' Enchanting", "experience_bottle", 16, 0, 0);
        regItem(TOTEM_OF_UNDYING,  "Totem of Undying",   "totem_of_undying",    1, 0, 0);
        regItem(BOWL,              "Bowl",               "bowl",               64, 0, 0);
        regItem(MUSIC_DISC_13,     "Music Disc (13)",    "music_disc_13",       1, 0, 0);
        regItem(MUSIC_DISC_CAT,    "Music Disc (cat)",   "music_disc_cat",      1, 0, 0);
        regFoodStack(GOLDEN_APPLE, "Golden Apple",       itemSprite("golden_apple"),
                                4, 9.6f, 64);   // vanilla golden apple food values

        // ---- R3 wave (ids 315..371) -----------------------------------------
        reg(TRIDENT,           "Trident",            itemSprite("trident"),   ToolType.NONE, 1, 8, 1, 250, 0);
        reg(CROSSBOW,          "Crossbow",           itemSprite("crossbow"),  ToolType.NONE, 1, 6, 1, 326, 0);
        reg(SHIELD,            "Shield",             itemSprite("shield"),    ToolType.NONE, 1, 0, 1, 336, 0);
        reg(ELYTRA,            "Elytra",             itemSprite("elytra"),    ToolType.NONE, 1, 0, 1, 432, 0);
        regItem(FIREWORK_ROCKET, "Firework Rocket",  "firework_rocket", 64, 0, 0);
        regItem(SADDLE,          "Saddle",           "saddle", 1, 0, 0);
        regItem(HORSE_ARMOR_IRON,   "Iron Horse Armor",    "iron_horse_armor",    1, 0, 0);
        regItem(HORSE_ARMOR_GOLD,   "Golden Horse Armor",  "golden_horse_armor",  1, 0, 0);
        regItem(HORSE_ARMOR_DIAMOND,"Diamond Horse Armor", "diamond_horse_armor", 1, 0, 0);
        regItem(LEAD,            "Lead",             "lead", 64, 0, 0);
        regItem(NAME_TAG,        "Name Tag",         "name_tag", 64, 0, 0);
        regItem(DYE_WHITE,   "White Dye",      "white_dye",      64, 0, 0);
        regItem(DYE_ORANGE,  "Orange Dye",     "orange_dye",     64, 0, 0);
        regItem(DYE_MAGENTA, "Magenta Dye",    "magenta_dye",    64, 0, 0);
        regItem(DYE_LT_BLUE, "Light Blue Dye", "light_blue_dye", 64, 0, 0);
        regItem(DYE_YELLOW,  "Yellow Dye",     "yellow_dye",     64, 0, 0);
        regItem(DYE_LIME,    "Lime Dye",       "lime_dye",       64, 0, 0);
        regItem(DYE_PINK,    "Pink Dye",       "pink_dye",       64, 0, 0);
        regItem(DYE_GRAY,    "Gray Dye",       "gray_dye",       64, 0, 0);
        regItem(DYE_LT_GRAY, "Light Gray Dye", "light_gray_dye", 64, 0, 0);
        regItem(DYE_CYAN,    "Cyan Dye",       "cyan_dye",       64, 0, 0);
        regItem(DYE_PURPLE,  "Purple Dye",     "purple_dye",     64, 0, 0);
        regItem(DYE_BLUE,    "Blue Dye",       "blue_dye",       64, 0, 0);
        regItem(DYE_BROWN,   "Brown Dye",      "brown_dye",      64, 0, 0);
        regItem(DYE_GREEN,   "Green Dye",      "green_dye",      64, 0, 0);
        regItem(DYE_RED,     "Red Dye",        "red_dye",        64, 0, 0);
        regItem(DYE_BLACK,   "Black Dye",      "black_dye",      64, 0, 0);
        reg(FISHING_ROD,     "Fishing Rod",    itemSprite("fishing_rod"), ToolType.NONE, 1, 0, 1, 64, 0);
        regFoodStack(FISH_COD,        "Raw Cod",        itemSprite("cod"),           2, 0.1f, 64);
        regFoodStack(FISH_SALMON,     "Raw Salmon",     itemSprite("salmon"),        2, 0.1f, 64);
        regFoodStack(FISH_TROPICAL,   "Tropical Fish",  itemSprite("tropical_fish"), 1, 0.1f, 64);
        regFoodStack(FISH_PUFFERFISH, "Pufferfish",     itemSprite("pufferfish"),    1, 0.1f, 64);
        regItem(SPECTRAL_ARROW,  "Spectral Arrow",   "spectral_arrow", 64, 0, 0);
        regItem(POISON_ARROW,    "Poison Arrow",     "arrow", 64, 0, 0);
        regItem(DISC_BLOCKS, "Music Disc (blocks)", "music_disc_blocks", 1, 0, 0);
        regItem(DISC_CHIRP,  "Music Disc (chirp)",  "music_disc_chirp",  1, 0, 0);
        regItem(DISC_FAR,    "Music Disc (far)",    "music_disc_far",    1, 0, 0);
        regItem(WRITABLE_BOOK, "Book and Quill",    "writable_book", 1, 0, 0);
        regItem(WRITTEN_BOOK,  "Written Book",      "written_book",  1, 0, 0);
        reg(BRUSH,           "Brush",          itemSprite("brush"), ToolType.NONE, 1, 0, 1, 64, 0);
        regItem(POTTERY_SHERD, "Pottery Sherd",  "angler_pottery_sherd", 64, 0, 0);
        regItem(BACKPACK,      "Backpack",       "bundle", 1, 0, 0);
        regItem(BEETROOT_SEEDS,"Beetroot Seeds", "beetroot_seeds", 64, 0, 0);
        regFoodStack(BEETROOT,      "Beetroot",       itemSprite("beetroot"),      1, 0.6f, 64);
        regFoodStack(BEETROOT_SOUP, "Beetroot Soup",  itemSprite("beetroot_soup"), 6, 7.2f, 1);
        regFoodStack(PUMPKIN_PIE,   "Pumpkin Pie",    itemSprite("pumpkin_pie"),   8, 4.8f, 64);
        regItem(EGG_HORSE,        "Horse Spawn Egg",        "horse_spawn_egg",        64, 0, 0);
        regItem(EGG_CAT,          "Cat Spawn Egg",          "cat_spawn_egg",          64, 0, 0);
        regItem(EGG_BEE,          "Bee Spawn Egg",          "bee_spawn_egg",          64, 0, 0);
        regItem(EGG_DOLPHIN,      "Dolphin Spawn Egg",      "dolphin_spawn_egg",      64, 0, 0);
        regItem(EGG_AXOLOTL,      "Axolotl Spawn Egg",      "axolotl_spawn_egg",      64, 0, 0);
        regItem(EGG_CAMEL,        "Camel Spawn Egg",        "camel_spawn_egg",        64, 0, 0);
        regItem(EGG_LLAMA,        "Llama Spawn Egg",        "llama_spawn_egg",        64, 0, 0);
        regItem(EGG_IRON_GOLEM,   "Iron Golem Spawn Egg",   "iron_golem_spawn_egg",   64, 0, 0);
        regItem(EGG_SNOW_GOLEM,   "Snow Golem Spawn Egg",   "snow_golem_spawn_egg",   64, 0, 0);
        regItem(EGG_PILLAGER,     "Pillager Spawn Egg",     "pillager_spawn_egg",     64, 0, 0);
        regItem(EGG_WITHER,       "Wither Spawn Egg",       "wither_spawn_egg",       64, 0, 0);
        regItem(BOAT,             "Oak Boat",               "oak_boat",               1, 0, 0);
    }

    /** W1 sprite resolver: the baked atlas_items.png tile of a "game_items"
     *  name, or -1 (the UI path resolves icons through Game.REAL_ITEM_NAMES
     *  regardless). */
    private static int itemSprite(String gameItemName) {
        return com.mineclone.render.RealTiles.itemTileOf(gameItemName);
    }

    /** W1 helper: plain material item into REG_EXT (no food, no durability). */
    private static void regItem(int id, String name, String gameItemName,
                                int maxStack, int durability, int defense) {
        reg(id, name, itemSprite(gameItemName), ToolType.NONE, 1, 0,
                maxStack, durability, defense);
    }

    /** True when the id refers to a non-block item. Registry-based: the item
     *  id space interleaves with the block ids above 222, so membership in the
     *  item registry is the only reliable test. */
    public static boolean isItem(int id) {
        return def(id) != null;
    }

    /** True for the edible non-block items (hungry heroes need snacks). */
    public static boolean isFood(int id) {
        Item it = def(id);
        return it != null && it.food > 0;
    }

    /**
     * True for every drinkable potion id (Water Bottle + the five brewed
     * effects). Potions carry no food value on purpose: drinking runs
     * through the effect engine (Game's right-click path), not the hunger
     * tables, and the empty Glass Bottle comes back after each dose.
     */
    public static boolean isPotion(int id) {
        return id >= POTION_WATER && id <= POTION_REGEN
            || id == POTION_NIGHT_VISION || id == POTION_FIRE_RES;
    }

    /** Alias of {@link #isPotion} for consumers that talk about drinks. */
    public static boolean isDrinkable(int id) {
        return isPotion(id);
    }

    /** Hunger restored by an edible item id (0 if not food). */
    public static int foodValue(int id) {
        Item it = def(id);
        return it != null ? it.food : 0;
    }

    /** Saturation restored by an edible item id. */
    public static float foodSaturation(int id) {
        Item it = def(id);
        return it != null ? it.foodSaturation : 0;
    }

    /** Mob.Type ordinal of a spawn egg item (or -1 when not an egg). */
    public static int spawnEggType(int id) {
        if (id >= EGG_PIG && id <= EGG_VILLAGER) {
            return id - EGG_PIG;   // PIG..VILLAGER == Mob.Type ordinal
        }
        // R3 eggs (EGG_HORSE..EGG_WITHER, contiguous R3_BASE+46..+56): index i
        // maps to Mob ordinal 10 + i (HORSE == 10 .. WITHER == 20, the append
        // order the qa R3A suite pins).
        if (id >= EGG_HORSE && id <= EGG_WITHER) {
            return 10 + (id - EGG_HORSE);
        }
        return -1;
    }

    /** Registry lookup across the hybrid (legacy array + W1 ext map). */
    public static Item def(int id) {
        if (id >= 0 && id < REG.length) return REG[id];
        return REG_EXT.get(id);
    }

    /** Display name of any inventory id (block or item). */
    public static String nameOf(int id) {
        if (id == 0) return "Hand";
        Item it = def(id);
        return it != null ? it.name : Block.by(id).name;
    }

    /** Atlas tile used for the flat icon of any inventory id (-1 = none). */
    public static int iconTile(int id) {
        Item it = def(id);
        if (it != null) return it.sprite;
        if (id > 0 && Block.registered(id)
                && Block.by(id) != Block.by(Block.AIR)) {
            return Block.by(id).texIcon;
        }
        return -1;
    }

    /** The sprite tile for extruded 3D item models (-1 = not a flat item). */
    public static int spriteTile(int id) {
        Item it = def(id);
        return it != null ? it.sprite : -1;
    }

    public static ToolType toolType(int id) {
        Item it = def(id);
        return it != null ? it.tool : ToolType.NONE;
    }

    /** Max stack size of any inventory id (tools don't stack). */
    public static int maxStack(int id) {
        Item it = def(id);
        return it != null ? it.maxStack : Config.MAX_STACK;
    }

    /** Max durability of an id (0 = no durability). */
    public static int maxDurability(int id) {
        Item it = def(id);
        return it != null ? it.maxDurability : 0;
    }

    /** Armor points of an id (0 = not armor). */
    public static int defense(int id) {
        Item it = def(id);
        return it != null ? it.defense : 0;
    }

    /** True when the id is one of the 16 armor pieces. */
    public static boolean isArmor(int id) {
        return defense(id) > 0;
    }

    /** Armor slot kind of an armor id: 0 helmet, 1 chest, 2 legs, 3 boots (-1 = not armor).
     *  (Ids >= 128 wrap negative in the signed byte - compare UNSIGNED views.) */
    public static int armorSlot(int id) {
        if (!isArmor(id)) return -1;
        if (id == LEATHER_HELMET || id == IRON_HELMET
                || id == GOLD_HELMET || id == DIAMOND_HELMET) return 0;
        if (id == LEATHER_CHESTPLATE || id == IRON_CHESTPLATE
                || id == GOLD_CHESTPLATE || id == DIAMOND_CHESTPLATE) return 1;
        if (id == LEATHER_LEGGINGS || id == IRON_LEGGINGS
                || id == GOLD_LEGGINGS || id == DIAMOND_LEGGINGS) return 2;
        return 3;
    }

    /**
     * Mining speed multiplier of the held id against a block mine class
     * ("pickaxe"/"axe"/"shovel"/"hoe"). Bare hand and mismatched tools = 1.
     */
    public static float mineSpeed(int heldId, String mineClass) {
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
    public static int attackDamage(int heldId) {
        Item it = def(heldId);
        return Config.ATTACK_DAMAGE + (it != null ? it.attackBonus : 0);
    }

    /** Search all item names for the /give command (uppercase compare).
     *  Scans the WHOLE registry - the 26.2 items live in the reclaimed low
     *  slots below ITEM_BASE and the W1 wave in REG_EXT, and the block-name
     *  loops in Game.run the chance to match first, so this only ever
     *  answers for true items. */
    public static int findByName(String upper) {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 1; i < REG.length; i++) {
                Item it = REG[i];
                if (it == null) continue;
                boolean hit = pass == 0 ? it.name.toUpperCase().equals(upper)
                                        : it.name.toUpperCase().contains(upper);
                if (hit) return it.id;
            }
            for (Item it : REG_EXT.values()) {
                boolean hit = pass == 0 ? it.name.toUpperCase().equals(upper)
                                        : it.name.toUpperCase().contains(upper);
                if (hit) return it.id;
            }
        }
        return 0;
    }

    /**
     * Every non-block item id (for the creative palette), REGISTRY-DRIVEN:
     * the classic range 160..255 keeps its order; the reclaimed low slots
     * (26.2 items, spawn eggs) are appended, then the W1 extended ids
     * (>= WAVE_BASE) sorted ascending. Unlike the pre-W1 "blind 160..255"
     * sweep, unregistered ids are no longer emitted. Slots whose block
     * entry is placeable or food are skipped - the palette already offers
     * those ids through its block loop and they resolve to the item anyway,
     * so emitting them here would duplicate the row.
     */
    public static java.util.List<Integer> all() {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (int i = ITEM_BASE; i < REG.length; i++) {
            if (REG[i] != null) out.add(i);
        }
        for (int i = 1; i < ITEM_BASE; i++) {
            Item it = REG[i];
            if (it == null) continue;
            com.mineclone.world.Block b = com.mineclone.world.Block.by(i);
            if (b.placeable || com.mineclone.world.Block.isFood(i)) continue;
            out.add(i);
        }
        out.addAll(new java.util.TreeMap<>(REG_EXT).keySet());
        return out;
    }
}
