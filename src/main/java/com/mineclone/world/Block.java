package com.mineclone.world;

import com.mineclone.render.TextureAtlas;

/**
 * Block registry. Every block type is described here with its physical
 * properties, light behaviour, shape, atlas tiles, sound material and
 * food value (for edible items like apples and bread).
 */
public final class Block {
    public static final int AIR = 0;
    public static final int GRASS = 1;
    public static final int DIRT = 2;
    public static final int STONE = 3;
    public static final int COBBLE = 4;
    public static final int SAND = 5;
    public static final int LOG = 6;
    public static final int LEAVES = 7;
    public static final int PLANKS = 8;
    public static final int GLASS = 9;
    public static final int WATER = 10;
    public static final int BRICK = 11;
    public static final int BEDROCK = 12;
    public static final int COAL_ORE = 13;
    public static final int IRON_ORE = 14;
    public static final int GLOWSTONE = 15;
    public static final int TORCH = 16;
    public static final int FLOWER = 17;
    public static final int TALL_GRASS = 18;
    public static final int SNOW = 19;
    public static final int STONE_BRICKS = 20;
    public static final int CRAFT_TABLE = 21;
    public static final int GRAVEL = 22;
    public static final int LEVER_OFF = 23;
    public static final int LEVER_ON = 24;
    public static final int WIRE_OFF = 25;
    public static final int WIRE_ON = 26;
    public static final int LAMP_OFF = 27;
    public static final int LAMP_ON = 28;
    public static final int APPLE = 29;
    public static final int BREAD = 30;
    // ---- Fluid level blocks (spec section 4): the level is encoded in the
    // id so chunks stay one byte per block. Level 0 = source, 1..7 = flowing
    // spread distance, 8 = falling column (full height).
    public static final int WATER_FLOW1 = 31;
    public static final int WATER_FLOW2 = 32;
    public static final int WATER_FLOW3 = 33;
    public static final int WATER_FLOW4 = 34;
    public static final int WATER_FLOW5 = 35;
    public static final int WATER_FLOW6 = 36;
    public static final int WATER_FLOW7 = 37;
    public static final int WATER_FALL = 38;  // falling column (level 8)
    public static final int LAVA = 39;  // lava source
    public static final int LAVA_FLOW1 = 40;
    public static final int LAVA_FLOW2 = 41;
    public static final int LAVA_FLOW3 = 42;
    public static final int LAVA_FLOW4 = 43;
    public static final int LAVA_FLOW5 = 44;
    public static final int LAVA_FLOW6 = 45;
    public static final int LAVA_FLOW7 = 46;
    public static final int LAVA_FALL = 47;  // falling column (level 8)
    public static final int CACTUS = 48;
    public static final int SANDSTONE = 49;
    public static final int OBSIDIAN = 50;   // water + lava source (classic)
    // ---- Content expansion: ores, mineral blocks, woods, decorations, food ----
    public static final int GOLD_ORE = 51;
    public static final int DIAMOND_ORE = 52;
    public static final int REDSTONE_ORE = 53;
    public static final int LAPIS_ORE = 54;
    public static final int EMERALD_ORE = 55;
    public static final int IRON_BLOCK = 56;
    public static final int GOLD_BLOCK = 57;
    public static final int DIAMOND_BLOCK = 58;
    public static final int EMERALD_BLOCK = 59;
    public static final int REDSTONE_BLOCK = 60;
    public static final int LAPIS_BLOCK = 61;
    public static final int COAL_BLOCK = 62;
    public static final int MOSSY_COBBLE = 63;
    public static final int CLAY = 64;
    public static final int SNOW_BLOCK = 65;
    public static final int ICE = 66;
    public static final int BIRCH_LOG = 67;
    public static final int BIRCH_LEAVES = 68;
    public static final int BIRCH_PLANKS = 69;
    public static final int SPRUCE_LOG = 70;
    public static final int SPRUCE_LEAVES = 71;
    public static final int SPRUCE_PLANKS = 72;
    public static final int PUMPKIN = 73;
    public static final int MELON = 74;
    public static final int HAY = 75;
    public static final int NETHERRACK = 76;
    public static final int BOOKSHELF = 77;
    public static final int FURNACE = 78;
    public static final int TNT = 79;
    public static final int WOOL_WHITE = 80;
    public static final int WOOL_RED = 81;
    public static final int WOOL_ORANGE = 82;
    public static final int WOOL_YELLOW = 83;
    public static final int WOOL_GREEN = 84;
    public static final int WOOL_BLUE = 85;
    public static final int WOOL_PURPLE = 86;
    public static final int WOOL_BLACK = 87;
    public static final int DANDELION = 88;
    public static final int RED_MUSHROOM = 89;
    public static final int BROWN_MUSHROOM = 90;
    public static final int SAPLING = 91;
    public static final int DEAD_BUSH = 92;
    // ---- food items (never placed into the world, eaten with right-click) --
    public static final int PORKCHOP = 93;
    public static final int COOKED_PORKCHOP = 94;
    public static final int MUTTON = 95;
    public static final int COOKED_MUTTON = 96;
    public static final int BEEF = 97;
    public static final int STEAK = 98;
    public static final int CHICKEN = 99;
    public static final int COOKED_CHICKEN = 100;
    public static final int CARROT = 101;
    public static final int POTATO = 102;
    public static final int BAKED_POTATO = 103;
    public static final int MELON_SLICE = 104;
    public static final int GOLDEN_APPLE = 105;
    public static final int COOKIE = 106;
    public static final int ROTTEN_FLESH = 107;

    // ---- Functional + building blocks (2025 update) --------------------------
    // Ids 128+ wrap negative in the chunk byte arrays - every range check
    // must go through (id & 0xFF), exactly like the item ids above 127.
    public static final int CHEST = 108;
    public static final int FURNACE_LIT = 109;  // burning furnace (light 13)
    public static final int FARMLAND = 110;  // hoed dirt (wheat grows on it)
    public static final int WHEAT_CROP0 = 111;  // wheat growth stages
    public static final int WHEAT_CROP1 = 112;
    public static final int WHEAT_CROP2 = 113;
    public static final int WHEAT_CROP3 = 114;  // mature (harvest)
    public static final int LADDER = 115;
    // Doors: two halves, 4 edges (panel against the clicked block face).
    // Right-click swings the panel to the perpendicular edge (N<->W, S<->E),
    // which both opens the doorway and closes it again - 8 ids, no extras.
    public static final int DOOR_LOWER_N = 116;  // panel at the north (z0) edge
    public static final int DOOR_LOWER_S = 117;
    public static final int DOOR_LOWER_W = 118;  // panel at the west (x0) edge
    public static final int DOOR_LOWER_E = 119;
    public static final int DOOR_UPPER_N = 120;
    public static final int DOOR_UPPER_S = 121;
    public static final int DOOR_UPPER_W = 122;
    public static final int DOOR_UPPER_E = 123;
    public static final int BED_HEAD = 124;
    public static final int BED_FOOT = 125;
    public static final int SLAB_STONE = 126;
    public static final int SLAB_PLANKS = 127;
    public static final int SPAWNER = 128;  // dungeon mob spawner cage (wraps)
    public static final int COMPUTER = 129;  // playable Minecraft-in-Minecraft (wraps)
    // COUNT grew to 256 (the full signed-byte space) for the 26.2 redstone
    // wave: the last free ids 239..253 sit behind the ore/stone wave, and the
    // three remaining slots (249/254/255) stay owned by the raw-metal ITEMS
    // that loot_blocks.json pins in place (see Items.java).
    // W1 widened the id space: COUNT is now only the LEGACY array bound of
    // {@link #ALL} (0..255, matching every pre-W1 save / packet / mask).
    // Blocks registered at ids >= COUNT live in the {@link #EXT} map and the
    // per-chunk storage is short[] (64K ids).
    public static final int  COUNT        = 256;   // legacy ALL[] bound: 130..238 blocks, 160..222 + 239..255 shared with Items
    /** Upper bound of the widened id space (Chunk.blocks is short[]). */
    public static final int  MAX_ID       = 65535;
    /** Highest registered block id (0..255 from ALL, then EXT keys); the
     *  registry-driven bound for content loops (creative palette, tests). */
    public static int HIGHEST = 255;

    /**
     * Extended-range registry: every block with id >= COUNT. Kept separate
     * from ALL so the legacy 256-slot array (and every hot path / external
     * consumer such as TextureAtlas.bindRealTextures, which walks ALL only)
     * keeps its exact pre-W1 layout and memory footprint. Lookups go through
     * {@link #by(int)} / {@link #raw(int)}; NEVER index ALL with an id that
     * did not come through the registry helpers.
     */
    private static final java.util.Map<Integer, Block> EXT = new java.util.HashMap<>();
    /** Break seconds / mine classes for extended ids (the legacy arrays stay
     *  COUNT-sized - same hybrid as the block registry itself). */
    private static final java.util.Map<Integer, Float> BREAK_SECONDS_EXT = new java.util.HashMap<>();
    private static final java.util.Map<Integer, String> MINE_CLASS_EXT = new java.util.HashMap<>();

    /** Registers an extended block (id >= COUNT) and grows the HIGHEST bound.
     *  Package-private helper for the content waves; ids must be free. */
    private static void registerExt(int id, Block b) {
        if (id < COUNT || id > MAX_ID) {
            throw new IllegalArgumentException("extended block id out of range: " + id);
        }
        if (EXT.putIfAbsent(id, b) != null) {
            throw new IllegalArgumentException("duplicate extended block id: " + id);
        }
        if (id > HIGHEST) HIGHEST = id;
    }

    // ---- 26.1 ore/stone wave (ids 223..238, contracted with WorldGen) --------
    // NOTE: ids >= 128 wrap negative in chunk byte arrays - every comparison
    // goes through (id & 0xFF), exactly like the items above 127.
    public static final int COPPER_ORE = 223;
    public static final int DEEPSLATE_COAL_ORE = 224;
    public static final int DEEPSLATE_IRON_ORE = 225;
    public static final int DEEPSLATE_COPPER_ORE = 226;
    public static final int DEEPSLATE_GOLD_ORE = 227;
    public static final int DEEPSLATE_REDSTONE_ORE = 228;
    public static final int DEEPSLATE_LAPIS_ORE = 229;
    public static final int DEEPSLATE_DIAMOND_ORE = 230;
    public static final int DEEPSLATE_EMERALD_ORE = 231;
    public static final int COBBLED_DEEPSLATE = 232;
    public static final int TUFF = 233;
    public static final int CALCITE = 234;
    public static final int PACKED_ICE = 235;
    public static final int PODZOL = 236;
    public static final int MYCELIUM = 237;
    public static final int COARSE_DIRT = 238;

    // ---- 26.2 redstone 2.0 / brewing / minecarts (ids 239..253) ---------------
    // The signed-byte id space is saturated, so this wave fills the last free
    // byte ids (239..253) directly behind the ore/stone wave; 249/254/255 stay
    // item-owned (RAW_COPPER/RAW_IRON/RAW_GOLD are pinned by loot_blocks.json).
    // Ids >= 128 wrap negative in chunk byte arrays - every comparison goes
    // through (id & 0xFF), exactly like the items above 127.
    public static final int PISTON = 239;  // pushes blocks when powered
    public static final int STICKY_PISTON = 240;  // pulls the moved block back
    public static final int PISTON_HEAD = 241;  // extension head (never obtainable)
    public static final int OBSERVER = 242;  // emits a pulse when its face updates
    public static final int OBSERVER_ON = 243;  // observer mid-pulse
    public static final int COMPARATOR = 244;  // compare/subtract signal strengths
    public static final int RAIL = 245;  // plain track for minecarts
    public static final int RAIL_POWERED = 246;  // boost track
    public static final int RAIL_DETECTOR = 247;  // emits power while a cart rides it
    public static final int BREWING_STAND = 248;  // brews potions (light 1, like vanilla)
    // id 249 is the RAW_COPPER item slot (pinned by loot_blocks.json).
    public static final int REPEATER = 250;  // 1-4 tick signal delay
    public static final int REPEATER_ON = 251;  // repeater passing power
    public static final int COMPARATOR_ON = 252;  // comparator with lit torch
    public static final int ENCHANT_TABLE = 253;  // enchanting setup (hardness 5, pickaxe)
    // ids 254/255 are the RAW_IRON/RAW_GOLD item slots (loot_blocks.json pins).

    // ---- W1 content wave: ids 256..275 (first ids past the byte space) ------
    // Blocks live in the EXT map (see by(int)); the prepared ids 256..275 are
    // baked into data/real_tiles.json ("game_blocks" + "faces" + tiles).
    public static final int CRACKED_STONE_BRICKS  = 256;
    public static final int CHISELED_STONE_BRICKS = 257;
    public static final int HONEY_BLOCK           = 258;
    public static final int SLIME_BLOCK           = 259;
    public static final int JACK_O_LANTERN        = 260;
    public static final int NOTE_BLOCK            = 261;
    public static final int JUKEBOX               = 262;
    public static final int LODESTONE             = 263;
    public static final int TARGET                = 264;
    public static final int QUARTZ_PILLAR         = 265;
    public static final int QUARTZ_BRICKS         = 266;
    public static final int POLISHED_GRANITE      = 267;
    public static final int POLISHED_DIORITE      = 268;
    public static final int POLISHED_ANDESITE     = 269;
    public static final int PRISMARINE_BRICKS     = 270;
    public static final int DARK_PRISMARINE       = 271;
    public static final int SHROOMLIGHT           = 272;
    public static final int MAGMA                 = 273;
    public static final int BASALT                = 274;
    public static final int RED_SANDSTONE         = 275;

    // ---- R3 content wave: ids 276..320 (automation, weather, dyeing, decor) --
    public static final int CAMPFIRE           = 276;  // cross, crackles, cooks food, light 15
    public static final int SMOKER             = 277;  // fast food furnace (front = north)
    public static final int HOPPER             = 278;  // pulls/pushes container stacks
    public static final int LIGHTNING_ROD      = 279;  // attracts thunderstorm bolts
    public static final int EXPOSED_COPPER     = 280;  // copper oxidation stage 1
    public static final int WEATHERED_COPPER   = 281;  // copper oxidation stage 2
    public static final int OXIDIZED_COPPER    = 282;  // copper oxidation stage 3
    public static final int FIRE               = 283;  // spreads on flammable neighbours
    public static final int SUSPICIOUS_SAND    = 284;  // brush archaeology (meta = stage)
    public static final int CORAL              = 285;  // alive reef block (dies out of water)
    public static final int DEAD_CORAL         = 286;
    public static final int BLUE_ICE           = 287;  // slick iceberg core
    public static final int WOOL_MAGENTA       = 288;
    public static final int WOOL_LT_BLUE       = 289;
    public static final int WOOL_LIME          = 290;
    public static final int WOOL_PINK          = 291;
    public static final int WOOL_GRAY          = 292;
    public static final int WOOL_LT_GRAY       = 293;
    public static final int WOOL_CYAN          = 294;
    public static final int WOOL_BROWN         = 295;
    public static final int CARROT_CROP0       = 296;
    public static final int CARROT_CROP1       = 297;
    public static final int CARROT_CROP2       = 298;
    public static final int CARROT_CROP3       = 299;
    public static final int POTATO_CROP0       = 300;
    public static final int POTATO_CROP1       = 301;
    public static final int POTATO_CROP2       = 302;
    public static final int POTATO_CROP3       = 303;
    public static final int BEET_CROP0         = 304;
    public static final int BEET_CROP1         = 305;
    public static final int BEET_CROP2         = 306;
    public static final int BEET_CROP3         = 307;
    public static final int BEEHIVE            = 308;  // crafted hive (front + honey state)
    public static final int BEE_NEST           = 309;  // natural hive in flower biomes
    public static final int SHULKER_BOX        = 310;  // portable 27-slot chest
    public static final int ENDER_CHEST        = 311;  // one shared inventory everywhere
    public static final int COMMAND_BLOCK      = 312;  // runs /commands from redstone
    public static final int ITEM_FRAME         = 313;  // wall billboard holding one item
    public static final int PAINTING           = 314;  // wall billboard showing real art
    public static final int SKELETON_SKULL     = 315;
    public static final int ZOMBIE_HEAD        = 316;
    public static final int CREEPER_HEAD       = 317;
    public static final int WITHER_SKULL       = 318;  // wither altar crown block
    public static final int OAK_SIGN           = 319;  // editable text billboard
    public static final int SOUL_SAND          = 320;  // wither altar base + slow floor

    // The redstone lamp already shipped as the LAMP_OFF/LAMP_ON pair - same
    // block, lit state emits light 15 exactly like the torch contract asks.
    // These aliases expose it under the vanilla name for the redstone 2.0
    // systems (isRedstone/isPistonImmovable consumers) without renumbering.
    public static final int REDSTONE_LAMP     = LAMP_OFF;   // 27
    public static final int REDSTONE_LAMP_LIT = LAMP_ON;    // 28

    // ---- Vanilla 26.1 pack wave: stained glass + stone palette (130..159) -----
    public static final int STAINED_GLASS_WHITE = 130;
    public static final int STAINED_GLASS_ORANGE = 131;
    public static final int STAINED_GLASS_MAGENTA = 132;
    public static final int STAINED_GLASS_LT_BLUE = 133;
    public static final int STAINED_GLASS_YELLOW = 134;
    public static final int STAINED_GLASS_LIME = 135;
    public static final int STAINED_GLASS_PINK = 136;
    public static final int STAINED_GLASS_GRAY = 137;
    public static final int STAINED_GLASS_LT_GRAY = 138;
    public static final int STAINED_GLASS_CYAN = 139;
    public static final int STAINED_GLASS_PURPLE = 140;
    public static final int STAINED_GLASS_BLUE = 141;
    public static final int STAINED_GLASS_BROWN = 142;
    public static final int STAINED_GLASS_GREEN = 143;
    public static final int STAINED_GLASS_RED = 144;
    public static final int STAINED_GLASS_BLACK = 145;
    public static final int GRANITE = 146;
    public static final int DIORITE = 147;
    public static final int ANDESITE = 148;
    public static final int DEEPSLATE = 149;
    public static final int BLACKSTONE = 150;
    public static final int END_STONE = 151;
    public static final int PRISMARINE = 152;
    public static final int SEA_LANTERN = 153;
    public static final int COPPER_BLOCK = 154;
    public static final int NETHER_BRICKS = 155;
    public static final int QUARTZ_BLOCK = 156;
    public static final int SMOOTH_STONE = 157;
    public static final int AMETHYST_BLOCK = 158;
    public static final int MOSSY_BRICKS = 159;

    // ---- Shapes (rendered by the chunk mesher) ------------------------------
    public static final int SHAPE_CUBE  = 0;  // full block
    public static final int SHAPE_CROSS = 1;  // two diagonal quads (plants)
    public static final int SHAPE_TORCH = 2;  // small standing stick
    public static final int SHAPE_FLAT  = 3;  // flat floor quad (redstone wire)
    public static final int SHAPE_FLUID = 4;  // water/lava column with level height
    public static final int SHAPE_SLAB  = 5;  // half-height block
    public static final int SHAPE_DOOR  = 6;  // thin panel (2 stacked cells)
    public static final int SHAPE_LADDER= 7;  // climbable wall panels

    public final String name;
    public final boolean opaque;      // hides neighbouring faces
    public final boolean solid;       // collides with entities
    public final boolean pickable;    // can be targeted by the crosshair ray
    public final boolean replaceable; // can be overwritten by placement
    public final boolean placeable;   // right-click with it in hand places it
    public final int food;            // hunger restored when eaten (0 = not food)
    public final float foodSaturation;// saturation restored when eaten
    public final String soundMat;     // sound group: grass/stone/wood/sand/gravel/glass/leaves/snow
    public final int lightEmission;   // 0..15 light source strength
    public final int lightOpacity;    // attenuation for light passing through (15 = opaque)
    public final int shape;           // SHAPE_*
    public final int drop;            // block id added to the inventory when broken (-1 = itself)
    public final int texTop, texBottom, texSide; // atlas tile indices
    public final int texNorth, texSouth, texEast, texWest; // per-side tiles (-Z,+Z,+X,-X)
    public final int texIcon;                    // tile shown in UI slots

    private Block(String name, boolean opaque, boolean solid, boolean pickable,
                  boolean replaceable, boolean placeable, int food, float foodSaturation,
                  String soundMat, int lightEmission, int lightOpacity, int shape,
                  int drop, int texTop, int texBottom, int texSide, int texIcon) {
        this(name, opaque, solid, pickable, replaceable, placeable, food, foodSaturation,
                soundMat, lightEmission, lightOpacity, shape, drop,
                texTop, texBottom, texSide, texSide, texSide, texSide, texSide, texIcon);
    }

    private Block(String name, boolean opaque, boolean solid, boolean pickable,
                  boolean replaceable, boolean placeable, int food, float foodSaturation,
                  String soundMat, int lightEmission, int lightOpacity, int shape,
                  int drop, int texTop, int texBottom, int texSide,
                  int texNorth, int texSouth, int texEast, int texWest, int texIcon) {
        this.name = name;
        this.opaque = opaque;
        this.solid = solid;
        this.pickable = pickable;
        this.replaceable = replaceable;
        this.placeable = placeable;
        this.food = food;
        this.foodSaturation = foodSaturation;
        this.soundMat = soundMat;
        this.lightEmission = lightEmission;
        this.lightOpacity = lightOpacity;
        this.shape = shape;
        this.drop = drop;
        this.texTop = texTop;
        this.texBottom = texBottom;
        this.texSide = texSide;
        this.texNorth = texNorth;
        this.texSouth = texSouth;
        this.texEast = texEast;
        this.texWest = texWest;
        this.texIcon = texIcon;
    }

    // Compact factory: plain opaque cube that drops itself.
    private static Block cube(String name, int tex, String soundMat, int drop) {
        return new Block(name, true, true, true, false, true, 0, 0, soundMat,
                0, 15, SHAPE_CUBE, drop, tex, tex, tex, tex);
    }
    private static Block cube(String name, int tex, String soundMat) {
        return cube(name, tex, soundMat, -1);
    }

    /** Non-placeable, non-pickable edible item shown by its icon tile. */
    private static Block food(String name, int hunger, float saturation, int iconTile) {
        return new Block(name, false, false, false, false, false, hunger, saturation,
                "grass", 0, 0, SHAPE_CUBE, -1, -1, -1, -1, iconTile);
    }

    /** Fluid factory: non-solid, replaceable, rendered with a level height.
     *  Water goes to the translucent pass, lava to the opaque pass (its
     *  texture is fully opaque) and emits light. */
    private static Block fluid(String name, int tex, boolean lava, int level) {
        return new Block(name, false, false, false, true, false, 0, 0, "grass",
                lava ? 15 : 0,                     // lava emits light 15
                lava ? 15 : 2,                     // lava opaque to light, water attenuates 2
                SHAPE_FLUID, -1, tex, tex, tex, tex);
    }

    public static final Block[] ALL = new Block[COUNT];

    static {
        // TextureAtlas tile indices (8x8 grid of 16x16 tiles):
        // 0 grass_top, 1 grass_side, 2 dirt, 3 stone, 4 cobble, 5 sand,
        // 6 log_side, 7 log_top, 8 leaves, 9 planks, 10 glass, 11 water,
        // 12 brick, 13 bedrock, 14 coal_ore, 15 iron_ore, 16 glowstone,
        // 17 torch, 18 flower, 19 tall_grass, 20 snow_top, 21 snow_side,
        // 22 stone_bricks, 23 crafting_table_top, 24 crafting_table_side,
        // 25 gravel, 26 lever, 27/28 wire, 29/30 lamp, 31..40 destroy stages,
        // 41 apple icon, 42 bread icon
        ALL[AIR]          = new Block("Air",          false, false, false, true,  false, 0, 0, "grass",
                                       0,  0, SHAPE_CUBE, 0, -1, -1, -1, -1);
        ALL[GRASS]        = new Block("Grass",        true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, Block.DIRT, 0, 2, 1, 1);
        ALL[DIRT]         = cube("Dirt", 2, "gravel");
        ALL[STONE]        = cube("Stone", 3, "stone", Block.COBBLE);
        ALL[COBBLE]       = cube("Cobblestone", 4, "stone");
        ALL[SAND]         = cube("Sand", 5, "sand");
        ALL[LOG]          = new Block("Oak Log",      true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1, 7, 7, 6, 6);
        ALL[LEAVES]       = new Block("Oak Leaves",   false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 8, 8, 8, 8);
        ALL[PLANKS]       = cube("Oak Planks", 9, "wood");
        ALL[GLASS]        = new Block("Glass",        false, true,  true,  false, true, 0, 0, "glass",
                                       0,  0, SHAPE_CUBE, -1, 10, 10, 10, 10);
        ALL[WATER]        = fluid("Water", 11, false, 0);   // source (legacy id 10)
        ALL[BRICK]        = cube("Bricks", 12, "stone");
        ALL[BEDROCK]      = new Block("Bedrock",      true,  true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1, 13, 13, 13, 13);
        ALL[COAL_ORE]     = cube("Coal Ore", 14, "stone", com.mineclone.inventory.Items.COAL);
        ALL[IRON_ORE]     = cube("Iron Ore", 15, "stone");
        ALL[GLOWSTONE]    = new Block("Glowstone",    true,  true,  true,  false, true, 0, 0, "stone",
                                       15, 15, SHAPE_CUBE, -1, 16, 16, 16, 16);
        ALL[TORCH]        = new Block("Torch",        false, false, true,  false, true, 0, 0, "wood",
                                       14,  0, SHAPE_TORCH, -1, 17, 17, 17, 17);
        ALL[FLOWER]       = new Block("Red Flower",   false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, -1, 18, 18, 18, 18);
        ALL[TALL_GRASS]   = new Block("Tall Grass",   false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, Block.AIR, 19, 19, 19, 19);
        ALL[SNOW]         = new Block("Snowy Grass",  true,  true,  true,  false, true, 0, 0, "snow",
                                       0, 15, SHAPE_CUBE, Block.DIRT, 20, 2, 21, 20);
        ALL[STONE_BRICKS] = cube("Stone Bricks", 22, "stone");
        ALL[CRAFT_TABLE]  = new Block("Crafting Table", true, true, true, false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1, 23, 9, 24, 24);
        ALL[GRAVEL]       = cube("Gravel", 25, "gravel");
        ALL[LEVER_OFF]    = new Block("Lever",       false, false, true, false, true, 0, 0, "wood",
                                       0,  0, SHAPE_TORCH, -1, 26, 26, 26, 26);
        ALL[LEVER_ON]     = new Block("Lever (on)",  false, false, true, false, true, 0, 0, "wood",
                                       0,  0, SHAPE_TORCH, -1, 26, 26, 26, 26);
        ALL[WIRE_OFF]     = new Block("Redstone Wire",      false, false, true, false, true, 0, 0, "grass",
                                       0,  0, SHAPE_FLAT, -1, 27, 27, 27, 27);
        ALL[WIRE_ON]      = new Block("Redstone Wire (on)", false, false, true, false, true, 0, 0, "grass",
                                       0,  0, SHAPE_FLAT, -1, 28, 28, 28, 28);
        ALL[LAMP_OFF]     = new Block("Redstone Lamp",        true, true, true, false, true, 0, 0, "stone",
                                       0,  15, SHAPE_CUBE, -1, 29, 29, 29, 29);
        ALL[LAMP_ON]      = new Block("Redstone Lamp (lit)",  true, true, true, false, true, 0, 0, "stone",
                                       15, 15, SHAPE_CUBE, -1, 30, 30, 30, 30);
        // ---- food items (never placed into the world, eaten with right-click) --
        ALL[APPLE]        = new Block("Apple",  false, false, false, false, false, 4, 2.4f, "grass",
                                       0,  0, SHAPE_CUBE, -1, -1, -1, -1, 41);
        ALL[BREAD]        = new Block("Bread",  false, false, false, false, false, 5, 6.0f, "grass",
                                       0,  0, SHAPE_CUBE, -1, -1, -1, -1, 42);
        // ---- fluid levels (spec section 4) -------------------------------------
        ALL[WATER_FLOW1]  = fluid("Flowing Water", 11, false, 1);
        ALL[WATER_FLOW2]  = fluid("Flowing Water", 11, false, 2);
        ALL[WATER_FLOW3]  = fluid("Flowing Water", 11, false, 3);
        ALL[WATER_FLOW4]  = fluid("Flowing Water", 11, false, 4);
        ALL[WATER_FLOW5]  = fluid("Flowing Water", 11, false, 5);
        ALL[WATER_FLOW6]  = fluid("Flowing Water", 11, false, 6);
        ALL[WATER_FLOW7]  = fluid("Flowing Water", 11, false, 7);
        ALL[WATER_FALL]   = fluid("Falling Water", 11, false, 8);
        ALL[LAVA]         = fluid("Lava", 43, true, 0);
        ALL[LAVA_FLOW1]   = fluid("Flowing Lava", 43, true, 1);
        ALL[LAVA_FLOW2]   = fluid("Flowing Lava", 43, true, 2);
        ALL[LAVA_FLOW3]   = fluid("Flowing Lava", 43, true, 3);
        ALL[LAVA_FLOW4]   = fluid("Flowing Lava", 43, true, 4);
        ALL[LAVA_FLOW5]   = fluid("Flowing Lava", 43, true, 5);
        ALL[LAVA_FLOW6]   = fluid("Flowing Lava", 43, true, 6);
        ALL[LAVA_FLOW7]   = fluid("Flowing Lava", 43, true, 7);
        ALL[LAVA_FALL]    = fluid("Falling Lava", 43, true, 8);
        // ---- desert / mountain blocks -------------------------------------------
        ALL[CACTUS]       = new Block("Cactus",       false, true,  true,  false, true, 0, 0, "grass",
                                       0,  0, SHAPE_CUBE, -1, 45, 45, 44, 44);
        ALL[SANDSTONE]    = cube("Sandstone", 46, "stone");
        ALL[OBSIDIAN]     = cube("Obsidian", 47, "stone");
        // ---- content expansion: ores -------------------------------------------
        ALL[GOLD_ORE]     = cube("Gold Ore", 69, "stone");
        ALL[DIAMOND_ORE]  = cube("Diamond Ore", 70, "stone", com.mineclone.inventory.Items.DIAMOND);
        ALL[REDSTONE_ORE] = cube("Redstone Ore", 71, "stone", com.mineclone.inventory.Items.REDSTONE);
        ALL[LAPIS_ORE]    = cube("Lapis Lazuli Ore", 72, "stone", com.mineclone.inventory.Items.LAPIS);
        ALL[EMERALD_ORE]  = cube("Emerald Ore", 73, "stone", com.mineclone.inventory.Items.EMERALD);
        // ---- mineral blocks ----------------------------------------------------
        ALL[IRON_BLOCK]   = cube("Block of Iron", 74, "stone");
        ALL[GOLD_BLOCK]   = cube("Block of Gold", 75, "stone");
        ALL[DIAMOND_BLOCK]= cube("Block of Diamond", 76, "stone");
        ALL[EMERALD_BLOCK]= cube("Block of Emerald", 77, "stone");
        ALL[REDSTONE_BLOCK]=cube("Block of Redstone", 78, "stone");
        ALL[LAPIS_BLOCK]  = cube("Lapis Lazuli Block", 79, "stone");
        ALL[COAL_BLOCK]   = cube("Block of Coal", 80, "stone");
        // ---- terrain / decoration blocks ----------------------------------------
        ALL[MOSSY_COBBLE] = cube("Mossy Cobblestone", 81, "stone");
        ALL[CLAY]         = cube("Clay", 82, "gravel");
        ALL[SNOW_BLOCK]   = cube("Snow Block", 83, "snow");
        ALL[ICE]          = new Block("Ice",          false, true,  true,  false, true, 0, 0, "glass",
                                       0,  2, SHAPE_CUBE, 0, 84, 84, 84, 84);
        ALL[BIRCH_LOG]    = new Block("Birch Log",    true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1, 86, 86, 85, 85);
        ALL[BIRCH_LEAVES] = new Block("Birch Leaves", false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 88, 88, 88, 88);
        ALL[BIRCH_PLANKS] = cube("Birch Planks", 87, "wood");
        ALL[SPRUCE_LOG]   = new Block("Spruce Log",   true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1, 90, 90, 89, 89);
        ALL[SPRUCE_LEAVES]= new Block("Spruce Leaves",false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 92, 92, 92, 92);
        ALL[SPRUCE_PLANKS]= cube("Spruce Planks", 91, "wood");
        ALL[PUMPKIN]      = new Block("Pumpkin",      true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_PUMPKIN_TOP, TextureAtlas.T_PUMPKIN_TOP, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_FACE, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_SIDE, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_FACE);
        ALL[MELON]        = new Block("Melon",        true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, Block.MELON_SLICE, 97, 97, 96, 96);
        ALL[HAY]          = new Block("Hay Bale",     true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, -1, 99, 99, 98, 98);
        ALL[NETHERRACK]   = cube("Netherrack", 100, "stone");
        ALL[BOOKSHELF]    = new Block("Bookshelf",    true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_PLANKS, TextureAtlas.T_PLANKS, TextureAtlas.T_BOOKSHELF,
                                       TextureAtlas.T_BOOKSHELF, TextureAtlas.T_PLANKS,
                                       TextureAtlas.T_PLANKS, TextureAtlas.T_PLANKS,
                                       TextureAtlas.T_BOOKSHELF);
        ALL[FURNACE]      = new Block("Furnace",      true,  true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_FURNACE_TOP, 3, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_FRONT, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_SIDE, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_FRONT);
        ALL[TNT]          = new Block("TNT",          true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, -1, 105, 105, 104, 104);
        ALL[WOOL_WHITE]   = cube("White Wool", 106, "grass");
        ALL[WOOL_RED]     = cube("Red Wool", 107, "grass");
        ALL[WOOL_ORANGE]  = cube("Orange Wool", 108, "grass");
        ALL[WOOL_YELLOW]  = cube("Yellow Wool", 109, "grass");
        ALL[WOOL_GREEN]   = cube("Green Wool", 110, "grass");
        ALL[WOOL_BLUE]    = cube("Blue Wool", 111, "grass");
        ALL[WOOL_PURPLE]  = cube("Purple Wool", 112, "grass");
        ALL[WOOL_BLACK]   = cube("Black Wool", 113, "grass");
        ALL[DANDELION]    = new Block("Dandelion",    false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, -1, 114, 114, 114, 114);
        ALL[RED_MUSHROOM] = new Block("Red Mushroom", false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, -1, 115, 115, 115, 115);
        ALL[BROWN_MUSHROOM]=new Block("Brown Mushroom",false,false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, -1, 116, 116, 116, 116);
        ALL[SAPLING]      = new Block("Oak Sapling",  false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, -1, 117, 117, 117, 117);
        ALL[DEAD_BUSH]    = new Block("Dead Bush",    false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, com.mineclone.inventory.Items.STICK, 118, 118, 118, 118);
        // ---- food items (id, hunger restored, saturation) -----------------------
        ALL[PORKCHOP]         = food("Raw Porkchop",       3, 1.8f, 119);
        ALL[COOKED_PORKCHOP]  = food("Cooked Porkchop",    8, 8.0f, 120);
        ALL[MUTTON]           = food("Raw Mutton",         2, 1.2f, 121);
        ALL[COOKED_MUTTON]    = food("Cooked Mutton",      6, 6.0f, 122);
        ALL[BEEF]             = food("Raw Beef",           3, 1.8f, 123);
        ALL[STEAK]            = food("Steak",              8, 8.0f, 124);
        ALL[CHICKEN]          = food("Raw Chicken",        2, 1.2f, 125);
        ALL[COOKED_CHICKEN]   = food("Cooked Chicken",     6, 6.0f, 126);
        ALL[CARROT]           = food("Carrot",             3, 3.0f, 127);
        ALL[POTATO]           = food("Potato",             1, 0.6f, 128);
        ALL[BAKED_POTATO]     = food("Baked Potato",       5, 6.0f, 129);
        ALL[MELON_SLICE]      = food("Melon Slice",        2, 1.2f, 130);
        ALL[GOLDEN_APPLE]     = food("Golden Apple",       4, 9.6f, 131);
        ALL[COOKIE]           = food("Cookie",             2, 0.4f, 132);
        ALL[ROTTEN_FLESH]     = food("Rotten Flesh",       4, 0.8f, 133);

        // ---- functional + building blocks ---------------------------------------
        ALL[CHEST]        = new Block("Chest",        true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_CHEST_TOP, 9, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_FRONT, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_SIDE, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_FRONT);
        ALL[FURNACE_LIT]  = new Block("Furnace (lit)",true,  true,  true,  false, true, 0, 0, "stone",
                                       13, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_FURNACE_TOP, 3, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_LIT, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_SIDE, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_LIT);
        ALL[FARMLAND]     = new Block("Farmland",     true,  true,  true,  false, true, 0, 0, "gravel",
                                       0, 15, SHAPE_CUBE, Block.DIRT,
                                       TextureAtlas.T_FARMLAND, 2, 2, TextureAtlas.T_DIRT);
        ALL[WHEAT_CROP0]  = crop("Wheat (sprout)",    TextureAtlas.T_WHEAT_C0);
        ALL[WHEAT_CROP1]  = crop("Wheat (young)",      TextureAtlas.T_WHEAT_C1);
        ALL[WHEAT_CROP2]  = crop("Wheat (tall)",       TextureAtlas.T_WHEAT_C2);
        ALL[WHEAT_CROP3]  = crop("Wheat (mature)",     TextureAtlas.T_WHEAT_C3);
        ALL[LADDER]       = new Block("Ladder",        false, false, true,  false, true, 0, 0, "wood",
                                       0,  0, SHAPE_LADDER, -1,
                                       TextureAtlas.T_LADDER, TextureAtlas.T_LADDER,
                                       TextureAtlas.T_LADDER, TextureAtlas.T_LADDER);
        registerDoors();
        ALL[BED_HEAD]     = new Block("Bed (head)",   false, true,  true,  false, true, 0, 0, "wood",
                                       0,  1, SHAPE_SLAB, -1,
                                       TextureAtlas.T_BED_HEAD, 9, TextureAtlas.T_BED_SIDE,
                                       TextureAtlas.T_BED_HEAD);
        ALL[BED_FOOT]     = new Block("Bed",          false, true,  true,  false, true, 0, 0, "wood",
                                       0,  1, SHAPE_SLAB, -1,
                                       TextureAtlas.T_BED_FOOT, 9, TextureAtlas.T_BED_SIDE,
                                       TextureAtlas.T_BED_FOOT);
        ALL[SLAB_STONE]   = new Block("Stone Slab",   false, true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_SLAB, -1, 3, 3, 3, 3);
        ALL[SLAB_PLANKS]  = new Block("Wooden Slab",  false, true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_SLAB, -1, 9, 9, 9, 9);
        ALL[SPAWNER] = new Block("Mob Spawner",  false, true,  true,  false, false, 0, 0, "stone",
                                       0,  0, SHAPE_CUBE, Block.AIR,
                                       TextureAtlas.T_SPAWNER, TextureAtlas.T_SPAWNER,
                                       TextureAtlas.T_SPAWNER, TextureAtlas.T_SPAWNER);
        // The computer: an opaque cube with the glowing screen on all four
        // sides and the case top/bottom above and below. Slightly emissive so
        // the screen still reads at night. Right-click opens the playable
        // "Minecraft 2D" session (see MiniCraft).
        ALL[COMPUTER] = new Block("Computer",   true,  true,  true,  false, true, 0, 0, "stone",
                                       3, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_COMP_TOP, TextureAtlas.T_COMP_SIDE,
                                       TextureAtlas.T_COMP_FRONT, TextureAtlas.T_COMP_FRONT);

        // ---- Vanilla 26.1 pack wave (ids 130..159) -----------------------------
        // Stained glass: like glass (light passes with low attenuation).
        String[] glassCols = {"White", "Orange", "Magenta", "Light Blue", "Yellow",
                "Lime", "Pink", "Gray", "Light Gray", "Cyan", "Purple", "Blue",
                "Brown", "Green", "Red", "Black"};
        for (int i = 0; i < 16; i++) {
            // ids >= 128 wrap negative in signed bytes - always index unsigned
            ALL[(STAINED_GLASS_WHITE) + i] = new Block(glassCols[i] + " Stained Glass",
                    false, true, true, false, true, 0, 0, "glass",
                    0, 2, SHAPE_CUBE, -1,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i);
        }
        ALL[GRANITE]       = cube("Granite", TextureAtlas.T_GRANITE, "stone");
        ALL[DIORITE]       = cube("Diorite", TextureAtlas.T_DIORITE, "stone");
        ALL[ANDESITE]      = cube("Andesite", TextureAtlas.T_ANDESITE, "stone");
        ALL[DEEPSLATE]     = new Block("Deepslate", true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_DEEPSLATE_TOP, TextureAtlas.T_DEEPSLATE_TOP,
                                       TextureAtlas.T_DEEPSLATE, TextureAtlas.T_DEEPSLATE);
        ALL[BLACKSTONE]    = cube("Blackstone", TextureAtlas.T_BLACKSTONE, "stone");
        ALL[END_STONE]     = cube("End Stone", TextureAtlas.T_END_STONE, "stone");
        ALL[PRISMARINE]    = cube("Prismarine", TextureAtlas.T_PRISMARINE, "stone");
        ALL[SEA_LANTERN]   = new Block("Sea Lantern", true, true, true, false, true, 0, 0, "glass",
                                       15, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_SEA_LANTERN, TextureAtlas.T_SEA_LANTERN,
                                       TextureAtlas.T_SEA_LANTERN, TextureAtlas.T_SEA_LANTERN);
        ALL[COPPER_BLOCK]  = cube("Block of Copper", TextureAtlas.T_COPPER_BLOCK, "stone");
        ALL[NETHER_BRICKS] = cube("Nether Bricks", TextureAtlas.T_NETHER_BRICKS, "stone");
        ALL[QUARTZ_BLOCK]  = new Block("Block of Quartz", true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_QUARTZ_TOP, TextureAtlas.T_QUARTZ_TOP,
                                       TextureAtlas.T_QUARTZ_BLOCK, TextureAtlas.T_QUARTZ_BLOCK);
        ALL[SMOOTH_STONE]  = cube("Smooth Stone", TextureAtlas.T_SMOOTH_STONE, "stone");
        ALL[AMETHYST_BLOCK]= cube("Block of Amethyst", TextureAtlas.T_AMETHYST_BLOCK, "stone");
        ALL[MOSSY_BRICKS]  = cube("Mossy Stone Bricks", TextureAtlas.T_MOSSY_BRICKS, "stone");

        // ---- 26.1 ore/stone wave (ids 223..238) --------------------------------
        // Ores drop the vanilla items (raw metals via Items; gem/dust ores match
        // their stone counterparts); the loot engine may override at runtime.
        ALL[COPPER_ORE]             = cube("Copper Ore", TextureAtlas.T_COPPER_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_COPPER);
        ALL[DEEPSLATE_COAL_ORE]     = cube("Deepslate Coal Ore", TextureAtlas.T_DEEPSLATE_COAL_ORE, "stone",
                                                  com.mineclone.inventory.Items.COAL);
        ALL[DEEPSLATE_IRON_ORE]     = cube("Deepslate Iron Ore", TextureAtlas.T_DEEPSLATE_IRON_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_IRON);
        ALL[DEEPSLATE_COPPER_ORE]   = cube("Deepslate Copper Ore", TextureAtlas.T_DEEPSLATE_COPPER_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_COPPER);
        ALL[DEEPSLATE_GOLD_ORE]     = cube("Deepslate Gold Ore", TextureAtlas.T_DEEPSLATE_GOLD_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_GOLD);
        ALL[DEEPSLATE_REDSTONE_ORE] = cube("Deepslate Redstone Ore", TextureAtlas.T_DEEPSLATE_REDSTONE_ORE, "stone",
                                                  com.mineclone.inventory.Items.REDSTONE);
        ALL[DEEPSLATE_LAPIS_ORE]    = cube("Deepslate Lapis Lazuli Ore", TextureAtlas.T_DEEPSLATE_LAPIS_ORE, "stone",
                                                  com.mineclone.inventory.Items.LAPIS);
        ALL[DEEPSLATE_DIAMOND_ORE]  = cube("Deepslate Diamond Ore", TextureAtlas.T_DEEPSLATE_DIAMOND_ORE, "stone",
                                                  com.mineclone.inventory.Items.DIAMOND);
        ALL[DEEPSLATE_EMERALD_ORE]  = cube("Deepslate Emerald Ore", TextureAtlas.T_DEEPSLATE_EMERALD_ORE, "stone",
                                                  com.mineclone.inventory.Items.EMERALD);
        ALL[COBBLED_DEEPSLATE]      = cube("Cobbled Deepslate", TextureAtlas.T_COBBLED_DEEPSLATE, "stone");
        ALL[TUFF]                   = cube("Tuff", TextureAtlas.T_TUFF, "stone");
        ALL[CALCITE]                = cube("Calcite", TextureAtlas.T_CALCITE, "stone");
        ALL[PACKED_ICE]             = new Block("Packed Ice", true, true, true, false, true, 0, 0, "glass",
                                                  0, 15, SHAPE_CUBE, -1,
                                                  TextureAtlas.T_PACKED_ICE, TextureAtlas.T_PACKED_ICE,
                                                  TextureAtlas.T_PACKED_ICE, TextureAtlas.T_PACKED_ICE);
        ALL[PODZOL]                 = new Block("Podzol", true, true, true, false, true, 0, 0, "gravel",
                                                  0, 15, SHAPE_CUBE, Block.DIRT,
                                                  TextureAtlas.T_PODZOL_TOP, 2, TextureAtlas.T_PODZOL_SIDE,
                                                  TextureAtlas.T_PODZOL_TOP);
        ALL[MYCELIUM]               = new Block("Mycelium", true, true, true, false, true, 0, 0, "gravel",
                                                  0, 15, SHAPE_CUBE, Block.DIRT,
                                                  TextureAtlas.T_MYCELIUM_TOP, 2, TextureAtlas.T_MYCELIUM_SIDE,
                                                  TextureAtlas.T_MYCELIUM_TOP);
        ALL[COARSE_DIRT]            = cube("Coarse Dirt", TextureAtlas.T_COARSE_DIRT, "gravel");

        // ---- 26.2 redstone 2.0 / brewing / minecarts (ids 239..253) ------------
        // Pistons: wooden push face on top, stone-like sides, oak sound.
        ALL[PISTON]        = new Block("Piston",        true, true, true, false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_PISTON, TextureAtlas.T_STONE,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON);
        ALL[STICKY_PISTON] = new Block("Sticky Piston", true, true, true, false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_PISTON_STICKY, TextureAtlas.T_STONE,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_STICKY);
        // The extension head: part of the piston animation, never obtainable.
        ALL[PISTON_HEAD]   = new Block("Piston Head",   true, true, true, false, false, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, Block.AIR,
                                       TextureAtlas.T_PISTON, TextureAtlas.T_STONE,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON_HEAD,
                                       TextureAtlas.T_PISTON_HEAD, TextureAtlas.T_PISTON);
        // Observers: opaque cubes with the red "eye" face; the ON state is the
        // mid-pulse flash (drops itself like the lever/lamp ON states do).
        ALL[OBSERVER]      = new Block("Observer",        true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_OBSERVER, TextureAtlas.T_OBSERVER,
                                       TextureAtlas.T_OBSERVER, TextureAtlas.T_OBSERVER,
                                       TextureAtlas.T_OBSERVER, TextureAtlas.T_OBSERVER,
                                       TextureAtlas.T_OBSERVER, TextureAtlas.T_OBSERVER);
        ALL[OBSERVER_ON]   = new Block("Observer (on)",   true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_OBSERVER_ON, TextureAtlas.T_OBSERVER_ON,
                                       TextureAtlas.T_OBSERVER_ON, TextureAtlas.T_OBSERVER_ON,
                                       TextureAtlas.T_OBSERVER_ON, TextureAtlas.T_OBSERVER_ON,
                                       TextureAtlas.T_OBSERVER_ON, TextureAtlas.T_OBSERVER_ON);
        // Repeaters/comparators: flat floor tiles like redstone wire, instant
        // pick-up; the ON states read brighter torch marks.
        ALL[REPEATER]      = new Block("Redstone Repeater",       false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_REPEATER, TextureAtlas.T_REPEATER,
                                       TextureAtlas.T_REPEATER, TextureAtlas.T_REPEATER);
        ALL[REPEATER_ON]   = new Block("Redstone Repeater (on)",  false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_REPEATER_ON, TextureAtlas.T_REPEATER_ON,
                                       TextureAtlas.T_REPEATER_ON, TextureAtlas.T_REPEATER_ON);
        ALL[COMPARATOR]    = new Block("Redstone Comparator",      false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_COMPARATOR, TextureAtlas.T_COMPARATOR,
                                       TextureAtlas.T_COMPARATOR, TextureAtlas.T_COMPARATOR);
        ALL[COMPARATOR_ON] = new Block("Redstone Comparator (on)", false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_COMPARATOR_ON, TextureAtlas.T_COMPARATOR_ON,
                                       TextureAtlas.T_COMPARATOR_ON, TextureAtlas.T_COMPARATOR_ON);
        // Rails: instant-break floor tiles with no collision box, drop
        // themselves (vanilla behaviour, spec section "rails").
        ALL[RAIL]          = new Block("Rail",          false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_RAIL, TextureAtlas.T_RAIL,
                                       TextureAtlas.T_RAIL, TextureAtlas.T_RAIL);
        ALL[RAIL_POWERED]  = new Block("Powered Rail",  false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_RAIL_POWERED, TextureAtlas.T_RAIL_POWERED,
                                       TextureAtlas.T_RAIL_POWERED, TextureAtlas.T_RAIL_POWERED);
        ALL[RAIL_DETECTOR] = new Block("Detector Rail", false, false, true, false, true, 0, 0, "stone",
                                       0,  0, SHAPE_FLAT, -1,
                                       TextureAtlas.T_RAIL_DETECTOR, TextureAtlas.T_RAIL_DETECTOR,
                                       TextureAtlas.T_RAIL_DETECTOR, TextureAtlas.T_RAIL_DETECTOR);
        // Brewing stand: non-solid cross stand with a faint ember glow (vanilla
        // emits light level 1); breaking yields the stand itself.
        ALL[BREWING_STAND] = new Block("Brewing Stand", false, false, true, false, true, 0, 0, "stone",
                                       1,  0, SHAPE_CROSS, -1,
                                       TextureAtlas.T_BREWING_STAND, TextureAtlas.T_BREWING_STAND,
                                       TextureAtlas.T_BREWING_STAND, TextureAtlas.T_BREWING_STAND);
        // Enchanting table: full dark cube (the mesher has no 3/4-height
        // shape), hardness 5 mined fastest by pickaxe, drops itself.
        ALL[ENCHANT_TABLE] = new Block("Enchanting Table", true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, -1,
                                       TextureAtlas.T_ENCHANT_TABLE, TextureAtlas.T_ENCHANT_TABLE,
                                       TextureAtlas.T_ENCHANT_TABLE, TextureAtlas.T_ENCHANT_TABLE);

        // ---- W1 content wave: the first ids BEYOND the byte space (256..275) --
        // Textures resolve at class-init from real_tiles.json ("faces" entries
        // carry the baked _tile_* ids, 3000+, of atlas_real.png; those tiles
        // are pasted into the atlas canvas by TextureAtlas.pasteRealAtlas and
        // covered by uvTable()). TextureAtlas.bindRealTextures only walks
        // ALL[0..255], so these extended blocks bind their real tiles here -
        // the same numbers it would write, read from the same json.
        extCube("Cracked Stone Bricks",  "cracked_stone_bricks",  "stone", 2.2f, "pickaxe", CRACKED_STONE_BRICKS);
        extCube("Chiseled Stone Bricks", "chiseled_stone_bricks", "stone", 2.2f, "pickaxe", CHISELED_STONE_BRICKS);
        // honey/slime: full non-opaque cubes (light passes, neighbours draw
        // against them, same-id faces are culled by the mesher like glass).
        // Vanilla's "stands slow you down" behaviour has no engine hook yet -
        // registered plain (noted deviation), see Chunk's same-id culling.
        extCubeTranslucent("Honey Block", "honey_block", "grass", 0.4f, "none", HONEY_BLOCK);
        extCubeTranslucent("Slime Block", "slime_block", "grass", 0.4f, "none", SLIME_BLOCK);
        extCube("Jack o'Lantern", "jack_o_lantern", "wood", 1.0f, "axe", JACK_O_LANTERN, -1, 15, 15);
        extCube("Note Block",  "note_block",  "wood", 1.2f, "axe",   NOTE_BLOCK);
        extCube("Jukebox",     "jukebox",     "wood", 2.0f, "axe",   JUKEBOX);
        extCube("Lodestone",   "lodestone",   "stone", 3.5f, "pickaxe", LODESTONE);
        extCube("Target",      "target",      "grass", 0.5f, "none",  TARGET);
        extCube("Quartz Pillar", "quartz_pillar", "stone", 1.6f, "pickaxe", QUARTZ_PILLAR);
        extCube("Quartz Bricks", "quartz_bricks", "stone", 2.0f, "pickaxe", QUARTZ_BRICKS);
        extCube("Polished Granite",  "polished_granite",  "stone", 1.8f, "pickaxe", POLISHED_GRANITE);
        extCube("Polished Diorite",  "polished_diorite",  "stone", 1.8f, "pickaxe", POLISHED_DIORITE);
        extCube("Polished Andesite", "polished_andesite", "stone", 1.8f, "pickaxe", POLISHED_ANDESITE);
        extCube("Prismarine Bricks", "prismarine_bricks", "stone", 2.0f, "pickaxe", PRISMARINE_BRICKS);
        extCube("Dark Prismarine",   "dark_prismarine",   "stone", 2.4f, "pickaxe", DARK_PRISMARINE);
        extCube("Shroomlight", "shroomlight", "wood",  0.8f, "hoe",     SHROOMLIGHT, -1, 15, 15);
        extCube("Magma Block", "magma",       "stone", 1.0f, "pickaxe", MAGMA, -1, 3, 15);
        extCube("Basalt",      "basalt",      "stone", 1.6f, "pickaxe", BASALT);
        extCube("Red Sandstone", "red_sandstone", "stone", 1.2f, "pickaxe", RED_SANDSTONE);

        // ---- R3 content wave (ids 276..320) --------------------------------
        extCube("Campfire",          "campfire_log_lit",   "wood",  2.0f, "axe",     CAMPFIRE, -1, 15, 1);
        extCube("Smoker",            "smoker",             "stone", 3.5f, "pickaxe", SMOKER);
        extCube("Hopper",            "hopper",             "stone", 3.0f, "pickaxe", HOPPER);
        extCube("Lightning Rod",     "lightning_rod",      "copper",3.0f, "pickaxe", LIGHTNING_ROD);
        extCube("Exposed Copper",    "exposed_copper",     "copper",3.0f, "pickaxe", EXPOSED_COPPER);
        extCube("Weathered Copper",  "weathered_copper",   "copper",3.0f, "pickaxe", WEATHERED_COPPER);
        extCube("Oxidized Copper",   "oxidized_copper",    "copper",3.0f, "pickaxe", OXIDIZED_COPPER);
        extCross("Fire",             "fire_0",             "grass", 0.0f, "none",    FIRE, -1, 15);
        extCube("Suspicious Sand",   "suspicious_sand_0",  "sand",  0.25f,"shovel",  SUSPICIOUS_SAND);
        extCube("Coral",             "tube_coral_block",   "stone", 1.5f, "pickaxe", CORAL);
        extCube("Dead Coral",        "dead_tube_coral_block","stone",1.5f, "pickaxe", DEAD_CORAL);
        extCubeTranslucent("Blue Ice", "blue_ice",         "glass", 2.8f, "pickaxe", BLUE_ICE);
        extCube("Magenta Wool",      "magenta_wool",       "grass", 0.8f, "none",    WOOL_MAGENTA);
        extCube("Light Blue Wool",   "light_blue_wool",    "grass", 0.8f, "none",    WOOL_LT_BLUE);
        extCube("Lime Wool",         "lime_wool",          "grass", 0.8f, "none",    WOOL_LIME);
        extCube("Pink Wool",         "pink_wool",          "grass", 0.8f, "none",    WOOL_PINK);
        extCube("Gray Wool",         "gray_wool",          "grass", 0.8f, "none",    WOOL_GRAY);
        extCube("Light Gray Wool",   "light_gray_wool",    "grass", 0.8f, "none",    WOOL_LT_GRAY);
        extCube("Cyan Wool",         "cyan_wool",          "grass", 0.8f, "none",    WOOL_CYAN);
        extCube("Brown Wool",        "brown_wool",         "grass", 0.8f, "none",    WOOL_BROWN);
        extCross("Carrots (sprout)", "carrots_stage0",     "grass", 0.0f, "none",    CARROT_CROP0, -1, 0);
        extCross("Carrots (young)",  "carrots_stage1",     "grass", 0.0f, "none",    CARROT_CROP1, -1, 0);
        extCross("Carrots (mature)", "carrots_stage2",     "grass", 0.0f, "none",    CARROT_CROP2, -1, 0);
        extCross("Carrots (ripe)",   "carrots_stage3",     "grass", 0.0f, "none",    CARROT_CROP3, -1, 0);
        extCross("Potatoes (sprout)","potatoes_stage0",    "grass", 0.0f, "none",    POTATO_CROP0, -1, 0);
        extCross("Potatoes (young)", "potatoes_stage1",    "grass", 0.0f, "none",    POTATO_CROP1, -1, 0);
        extCross("Potatoes (mature)","potatoes_stage2",    "grass", 0.0f, "none",    POTATO_CROP2, -1, 0);
        extCross("Potatoes (ripe)",  "potatoes_stage3",    "grass", 0.0f, "none",    POTATO_CROP3, -1, 0);
        extCross("Beetroot (sprout)","beetroot_stage0",    "grass", 0.0f, "none",    BEET_CROP0, -1, 0);
        extCross("Beetroot (young)", "beetroot_stage1",    "grass", 0.0f, "none",    BEET_CROP1, -1, 0);
        extCross("Beetroot (mature)","beetroot_stage2",    "grass", 0.0f, "none",    BEET_CROP2, -1, 0);
        extCross("Beetroot (ripe)",  "beetroot_stage3",    "grass", 0.0f, "none",    BEET_CROP3, -1, 0);
        extCube("Beehive",           "beehive",            "wood",  0.6f, "axe",     BEEHIVE);
        extCube("Bee Nest",          "bee_nest",           "wood",  0.3f, "axe",     BEE_NEST);
        extCube("Shulker Box",       "shulker_box",        "stone", 2.0f, "pickaxe", SHULKER_BOX);
        extCube("Ender Chest",       "ender_chest",        "stone", 22.5f,"pickaxe", ENDER_CHEST, -1, 7, 0);
        extCube("Command Block",     "command_block",      "stone", -1.0f,"pickaxe", COMMAND_BLOCK, -1, 0, 15);
        extBillboard("Item Frame",   "item_frame",         ITEM_FRAME, 0.0f);
        extBillboard("Painting",     "painting",           PAINTING, 0.0f);
        extBillboard("Skeleton Skull","skeleton_skull",    SKELETON_SKULL, 1.0f);
        extBillboard("Zombie Head",  "zombie_head",        ZOMBIE_HEAD, 1.0f);
        extBillboard("Creeper Head", "creeper_head",       CREEPER_HEAD, 1.0f);
        extBillboard("Wither Skull", "wither_skeleton_skull", WITHER_SKULL, 1.0f);
        extBillboard("Oak Sign",     "oak_sign",           OAK_SIGN, 0.0f);
        extCube("Soul Sand",         "soul_sand",          "sand",  0.5f, "shovel",  SOUL_SAND);

        // R3 helper: non-solid cross plant carrying one REAL vanilla texture
    }

    /** Cross-shaped wheat crop: non-solid, pops without support, drops loot. */
    private static Block crop(String name, int tile) {
        return new Block(name, false, false, true, false, true, 0, 0, "grass",
                0, 0, SHAPE_CROSS, -1, tile, tile, tile, tile);
    }

    // ---- Extended-range (W1) registration helpers -----------------------------

    /**
     * Resolves a vanilla block name's baked real-tile fields from
     * real_tiles.json: {top, side, bottom, front, icon}. All -1 entries are
     * backfilled (stone tile fallback) so a missing json entry can never
     * crash the mesher; icon follows the bindRealTextures convention
     * (front when the block has one, else top).
     */
    private static int[] realFaces(String vanilla) {
        int[] ft = com.mineclone.render.RealTiles.faceTilesOf(vanilla);
        if (ft[0] < 0) ft[0] = 3;                    // procedural stone fallback
        if (ft[1] < 0) ft[1] = ft[0];
        if (ft[2] < 0) ft[2] = ft[0];
        if (ft[3] < 0) ft[3] = ft[1];
        if (ft[5] < 0) ft[5] = (ft[3] != ft[1]) ? ft[3] : ft[0];
        return ft;
    }

    /** Opaque extended cube, per-face baked tiles, drops itself. */
    private static Block extCube(String name, String vanilla, String soundMat,
                                 float hardness, String mineClass, int id) {
        return extCube(name, vanilla, soundMat, hardness, mineClass, id, -1, 0, 15);
    }

    /** Opaque extended cube with explicit light emission / opacity + drop. */
    private static Block extCube(String name, String vanilla, String soundMat,
                                 float hardness, String mineClass, int id,
                                 int drop, int light, int opacity) {
        int[] ft = realFaces(vanilla);
        Block b = new Block(name, true, true, true, false, true, 0, 0, soundMat,
                light, opacity, SHAPE_CUBE, drop,
                ft[0], ft[2], ft[1],             // top, bottom, side
                ft[3], ft[1], ft[1], ft[1],      // north(front), south, east, west
                ft[5]);
        registerExt(id, b);
        BREAK_SECONDS_EXT.put(id, hardness);
        MINE_CLASS_EXT.put(id, mineClass);
        return b;
    }

    /** Honey/slime: like extCube but non-opaque with light passing through
     *  (vanilla light opacity 1); neighbours keep drawing their faces. */
    private static Block extCubeTranslucent(String name, String vanilla, String soundMat,
                                            float hardness, String mineClass, int id) {
        int[] ft = realFaces(vanilla);
        Block b = new Block(name, false, true, true, false, true, 0, 0, soundMat,
                0, 1, SHAPE_CUBE, -1,
                ft[0], ft[2], ft[1],
                ft[3], ft[1], ft[1], ft[1],
                ft[5]);
        registerExt(id, b);
        BREAK_SECONDS_EXT.put(id, hardness);
        MINE_CLASS_EXT.put(id, mineClass);
        return b;
    }


    /** Non-solid cross plant with one REAL vanilla texture on both quads. */
    private static Block extCross(String name, String vanilla, String soundMat,
                                  float hardness, String mineClass, int id,
                                  int drop, int light) {
        int[] ft = realFaces(vanilla);
        Block b = new Block(name, false, false, true, false, true, 0, 0, soundMat,
                light, 0, SHAPE_CROSS, drop,
                ft[0], ft[0], ft[0], ft[0], ft[0], ft[0], ft[0], ft[5]);
        registerExt(id, b);
        BREAK_SECONDS_EXT.put(id, hardness);
        MINE_CLASS_EXT.put(id, mineClass);
        return b;
    }

    /** Wall/decor billboard (heads, frames, signs): cross quads textured with
     *  the baked REAL ITEM ICON tile baked into atlas_real under the key
     *  {@code icon_<name>} (bake_mc_atlas.py R3 section). */
    private static Block extBillboard(String name, String iconName,
                                      int id, float hardness) {
        int tile = com.mineclone.render.RealTiles.tileOf("icon_" + iconName);
        if (tile < 0) tile = realFaces("stone")[0];   // never crash the mesher
        Block b = new Block(name, false, false, true, false, true, 0, 0, "wood",
                0, 0, SHAPE_CROSS, -1,
                tile, tile, tile, tile, tile, tile, tile, tile);
        registerExt(id, b);
        BREAK_SECONDS_EXT.put(id, hardness);
        MINE_CLASS_EXT.put(id, "axe");
        return b;
    }
    /** The 8 door states: lower/upper x 4 panel edges. */
    private static void registerDoors() {
        int[] lower = {DOOR_LOWER_N, DOOR_LOWER_S, DOOR_LOWER_W, DOOR_LOWER_E};
        int[] upper = {DOOR_UPPER_N, DOOR_UPPER_S, DOOR_UPPER_W, DOOR_UPPER_E};
        String[] suffix = {" (north)", " (south)", " (west)", " (east)"};
        for (int i = 0; i < 4; i++) {
            ALL[lower[i]] = door("Oak Door" + suffix[i], TextureAtlas.T_DOOR_LOWER);
            ALL[upper[i]] = door("Oak Door (top)" + suffix[i], TextureAtlas.T_DOOR_UPPER);
        }
    }

    private static Block door(String name, int tile) {
        return new Block(name, false, false, true, false, false, 0, 0, "wood",
                0, 0, SHAPE_DOOR, -1, tile, tile, tile, tile);
    }

    private static boolean warnedUnknown = false;

    /**
     * Widened id space (W1): block ids were signed bytes (0..255); they are
     * now plain ints. The legacy fast-path array {@link #ALL} covers
     * 0..255 ({@link #COUNT}); blocks registered at ids >= COUNT live in the
     * {@link #EXT} map. {@code by(int)} resolves through the hybrid in one
     * hop; unknown ids behave like air (old saves / future content).
     */
    public static Block by(int id) {
        Block b = raw(id);
        if (b == null) {
            // Reserved-but-unregistered id (future content or an old save):
            // treat it as air instead of crashing the mesher / renderer.
            if (!warnedUnknown) {
                System.out.println("[block] unregistered block id " + id
                        + " treated as air (old save or future content)");
                warnedUnknown = true;
            }
            return ALL[AIR];
        }
        return b;
    }

    /** Raw registry lookup without the air fallback (null when unknown). */
    private static Block raw(int id) {
        if (id < 0 || id > MAX_ID) return null;
        if (id < COUNT) return ALL[id];
        return EXT.get(id);
    }

    /** True when the id has a registered definition (ALL slot or EXT map). */
    public static boolean registered(int id) {
        return raw(id) != null;
    }

    // ---- New-block helpers ----------------------------------------------------

    public static boolean isDoor(int id) {
        return id >= DOOR_LOWER_N && id <= DOOR_UPPER_E;
    }

    public static boolean isDoorLower(int id) {
        return id >= DOOR_LOWER_N && id <= DOOR_LOWER_E;
    }

    /** Panel edge of a door id: 0 = north (z0), 1 = south (z1), 2 = west (x0), 3 = east (x1). */
    public static int doorEdge(int id) {
        return isDoorLower(id) ? id - DOOR_LOWER_N : id - DOOR_UPPER_N;
    }

    /** 0 = lower half, 1 = upper half. */
    public static int doorHalf(int id) {
        return isDoorLower(id) ? 0 : 1;
    }

    /** Swings a door to the perpendicular edge (N<->W, S<->E) and back. */
    public static int toggleDoor(int id) {
        int e = doorEdge(id);
        int swung = e == 0 ? 2 : e == 2 ? 0 : e == 1 ? 3 : 1;
        int base = isDoorLower(id) ? DOOR_LOWER_N : DOOR_UPPER_N;
        return base + swung;
    }

    /** The matching other-half id of a door id (same edge). */
    public static int doorOtherHalf(int id) {
        int off = isDoorLower(id) ? DOOR_UPPER_N - DOOR_LOWER_N : DOOR_LOWER_N - DOOR_UPPER_N;
        return id + off;
    }

    /** The item id a broken door drops (the placeable lower half). */
    public static int doorItem() { return DOOR_LOWER_N; }

    public static boolean isWheatCrop(int id) {
        return id >= WHEAT_CROP0 && id <= WHEAT_CROP3;
    }

    public static int cropStage(int id) {
        return id - WHEAT_CROP0;
    }

    public static int cropAtStage(int stage) {
        return WHEAT_CROP0 + Math.max(0, Math.min(3, stage));
    }

    public static boolean isBedPart(int id) {
        return id == BED_HEAD || id == BED_FOOT;
    }

    /** The collision box of one block cell in absolute coordinates, or null
     * when the cell does not collide (air, plants, ladders).
     * Returns {minX, minY, minZ, maxX, maxY, maxZ} - partial boxes for
     * slabs, beds and closed doors keep the classic feel.
     */
    public static float[] collisionBox(int id, int bx, int by, int bz) {
        if (id == AIR) return null;
        if (isDoor(id)) {
            return switch (doorEdge(id)) {
                case 0 -> new float[] {bx, by, bz, bx + 1, by + 1, bz + 0.1875f};
                case 1 -> new float[] {bx, by, bz + 0.8125f, bx + 1, by + 1, bz + 1};
                case 2 -> new float[] {bx, by, bz, bx + 0.1875f, by + 1, bz + 1};
                default -> new float[] {bx + 0.8125f, by, bz, bx + 1, by + 1, bz + 1};
            };
        }
        Block b = raw(id);
        // C4: unregistered ids (null slots) must behave like air, not NPE
        if (b == null || !b.solid) return null;
        if (b.shape == SHAPE_SLAB) {
            return new float[] {bx, by, bz, bx + 1, by + 0.5f, bz + 1};
        }
        return new float[] {bx, by, bz, bx + 1, by + 1, bz + 1};
    }

    /** The item that goes into the inventory when this block is broken. */
    public static int dropOf(int id) {
        // C4: null slot (unregistered id) falls back to air like by()
        Block b = raw(id);
        if (b == null) b = ALL[AIR];
        return b.drop == -1 ? id : b.drop;
    }

    /** True for any redstone-family block (wire states, lever states, lamp
     *  states plus the 26.2 components: pistons, repeaters, observers,
     *  comparators and rails - placing or removing any of them must refresh
     *  the redstone network, exactly like the classic components). */
    public static boolean isRedstone(int id) {
        return id == LEVER_OFF || id == LEVER_ON
            || id == WIRE_OFF  || id == WIRE_ON
            || id == LAMP_OFF  || id == LAMP_ON
            || id == PISTON    || id == STICKY_PISTON || id == PISTON_HEAD
            || id == REPEATER  || id == REPEATER_ON
            || id == OBSERVER  || id == OBSERVER_ON
            || id == COMPARATOR|| id == COMPARATOR_ON
            || id == RAIL      || id == RAIL_POWERED  || id == RAIL_DETECTOR;
    }

    /** True for every minecart track block (plain / powered / detector). */
    public static boolean isRail(int id) {
        return id == RAIL || id == RAIL_POWERED || id == RAIL_DETECTOR;
    }

    /** True when a piston may not push this block (vanilla immovable set:
     *  bedrock, obsidian, containers, the enchanting table and pistons
     *  themselves - the piston engine reuses this as its push-reaction
     *  check, so furnace-lit travels with its unlit sibling). */
    public static boolean isPistonImmovable(int id) {
        return id == BEDROCK || id == OBSIDIAN
            || id == CHEST   || id == FURNACE || id == FURNACE_LIT
            || id == ENCHANT_TABLE
            || id == PISTON  || id == STICKY_PISTON || id == PISTON_HEAD;
    }

    /** Blocks affected by gravity (scheduled-tick rule in World). */
    public static boolean falls(int id) {
        return id == SAND || id == GRAVEL;
    }

    public boolean emitsLight() { return lightEmission > 0; }

    /** True if holding this item and right-clicking should eat it. */
    public static boolean isStainedGlass(int id) {
        return id >= STAINED_GLASS_WHITE && id <= STAINED_GLASS_BLACK;
    }

    public static boolean isFood(int id) {
        Block b = raw(id);
        return id > 0 && b != null && b.food > 0;
    }

    // ---- Fluid helpers (spec sections 4-5) -------------------------------------

    /** True for every water state (source, flowing 1..7, falling). */
    public static boolean isWater(int id) {
        return id == WATER || (id >= WATER_FLOW1 && id <= WATER_FALL);
    }

    /** True for every lava state. */
    public static boolean isLava(int id) {
        return id >= LAVA && id <= LAVA_FALL;
    }

    /** True for water and lava in any state. */
    public static boolean isFluid(int id) {
        return isWater(id) || isLava(id);
    }

    /** Fluid level: 0 = source, 1..7 = flowing spread, 8 = falling column,
     *  -1 = not a fluid. */
    public static int fluidLevel(int id) {
        if (id == WATER || id == LAVA) return 0;
        if (id == WATER_FALL || id == LAVA_FALL) return 8;
        if (id >= WATER_FLOW1 && id <= WATER_FLOW7) return id - WATER_FLOW1 + 1;
        if (id >= LAVA_FLOW1 && id <= LAVA_FLOW7) return id - LAVA_FLOW1 + 1;
        return -1;
    }

    /** The source / falling-neutral id of the fluid family, or 0. */
    public static int fluidSource(int id) {
        if (isWater(id)) return WATER;
        if (isLava(id)) return LAVA;
        return AIR;
    }

    /** The id of the same fluid family at the given level (0..8). */
    public static int fluidAt(int familySource, int level) {
        if (level == 0) return familySource;
        if (level == 8) return familySource == LAVA ? LAVA_FALL : WATER_FALL;
        return familySource == LAVA ? LAVA_FLOW1 + level - 1
                                    : WATER_FLOW1 + level - 1;
    }

    /** True when both ids belong to the same fluid family (water/water). */
    public static boolean sameFluid(int a, int b) {
        return (isWater(a) && isWater(b)) || (isLava(a) && isLava(b));
    }

    /** Rendered surface height of a fluid block in [0..1] (spec section 5).
     *  Sources sit slightly below the block top like the classic look. */
    public static float fluidHeight(int id) {
        int l = fluidLevel(id);
        if (l < 0) return 0;
        if (l == 8) return 1.0f;              // falling column fills the block
        return (8 - l) / 9f + 0.05f;          // source 0.944 .. level 7 ~0.16
    }

    // ---- Mining times (classic hold-to-mine) ---------------------------------
    // Seconds to break each block with bare hands, in the spirit of the
    // classic hardness progression (soft blocks fast, stone-like slower).
    // -1 = unbreakable (bedrock). AIR/WATER are never targeted anyway.
    public static final float[] BREAK_SECONDS = new float[COUNT];

    static {
        BREAK_SECONDS[GRASS]        = 0.9f;
        BREAK_SECONDS[DIRT]         = 0.75f;
        BREAK_SECONDS[SAND]         = 0.75f;
        BREAK_SECONDS[GRAVEL]       = 0.9f;
        BREAK_SECONDS[SNOW]         = 0.9f;
        BREAK_SECONDS[STONE]        = 2.0f;
        BREAK_SECONDS[COBBLE]       = 2.2f;
        BREAK_SECONDS[BRICK]        = 2.2f;
        BREAK_SECONDS[STONE_BRICKS] = 2.2f;
        BREAK_SECONDS[COAL_ORE]     = 3.0f;
        BREAK_SECONDS[IRON_ORE]     = 3.0f;
        BREAK_SECONDS[LOG]          = 2.0f;
        BREAK_SECONDS[PLANKS]       = 2.0f;
        BREAK_SECONDS[CRAFT_TABLE]  = 2.0f;
        BREAK_SECONDS[LEAVES]       = 0.35f;
        BREAK_SECONDS[GLASS]        = 0.45f;
        BREAK_SECONDS[GLOWSTONE]    = 0.45f;
        BREAK_SECONDS[TORCH]        = 0.05f;
        BREAK_SECONDS[FLOWER]       = 0.05f;
        BREAK_SECONDS[TALL_GRASS]   = 0.05f;
        BREAK_SECONDS[LEVER_OFF]    = 0.5f;
        BREAK_SECONDS[LEVER_ON]     = 0.5f;
        BREAK_SECONDS[WIRE_OFF]     = 0.5f;
        BREAK_SECONDS[WIRE_ON]      = 0.5f;
        BREAK_SECONDS[LAMP_OFF]     = 0.6f;
        BREAK_SECONDS[LAMP_ON]      = 0.6f;
        BREAK_SECONDS[BEDROCK]      = -1f;   // unbreakable
        BREAK_SECONDS[APPLE]        = -1f;
        BREAK_SECONDS[BREAD]        = -1f;
        BREAK_SECONDS[CACTUS]       = 0.4f;
        BREAK_SECONDS[SANDSTONE]    = 1.2f;
        BREAK_SECONDS[OBSIDIAN]     = 8.0f;   // extremely slow (classic)
        // ---- content expansion ----
        BREAK_SECONDS[GOLD_ORE]     = 3.0f;
        BREAK_SECONDS[DIAMOND_ORE]  = 3.0f;
        BREAK_SECONDS[REDSTONE_ORE] = 3.0f;
        BREAK_SECONDS[LAPIS_ORE]    = 3.0f;
        BREAK_SECONDS[EMERALD_ORE]  = 3.0f;
        BREAK_SECONDS[IRON_BLOCK]   = 5.0f;
        BREAK_SECONDS[GOLD_BLOCK]   = 3.0f;
        BREAK_SECONDS[DIAMOND_BLOCK]= 5.0f;
        BREAK_SECONDS[EMERALD_BLOCK]= 5.0f;
        BREAK_SECONDS[REDSTONE_BLOCK]=5.0f;
        BREAK_SECONDS[LAPIS_BLOCK]  = 3.0f;
        BREAK_SECONDS[COAL_BLOCK]   = 5.0f;
        BREAK_SECONDS[MOSSY_COBBLE] = 2.2f;
        BREAK_SECONDS[CLAY]         = 0.6f;
        BREAK_SECONDS[SNOW_BLOCK]   = 0.3f;
        BREAK_SECONDS[ICE]          = 0.5f;
        BREAK_SECONDS[BIRCH_LOG]    = 2.0f;
        BREAK_SECONDS[BIRCH_PLANKS] = 2.0f;
        BREAK_SECONDS[SPRUCE_LOG]   = 2.0f;
        BREAK_SECONDS[SPRUCE_PLANKS]= 2.0f;
        BREAK_SECONDS[BIRCH_LEAVES] = 0.35f;
        BREAK_SECONDS[SPRUCE_LEAVES]= 0.35f;
        BREAK_SECONDS[PUMPKIN]      = 1.0f;
        BREAK_SECONDS[MELON]        = 1.0f;
        BREAK_SECONDS[HAY]          = 0.5f;
        BREAK_SECONDS[NETHERRACK]   = 0.45f;
        BREAK_SECONDS[BOOKSHELF]    = 1.5f;
        BREAK_SECONDS[FURNACE]      = 3.5f;
        BREAK_SECONDS[TNT]          = 0.05f;
        for (int w = WOOL_WHITE; w <= WOOL_BLACK; w++) BREAK_SECONDS[w] = 0.8f;
        BREAK_SECONDS[DANDELION]    = 0.05f;
        BREAK_SECONDS[RED_MUSHROOM] = 0.05f;
        BREAK_SECONDS[BROWN_MUSHROOM]=0.05f;
        BREAK_SECONDS[SAPLING]      = 0.05f;
        BREAK_SECONDS[DEAD_BUSH]    = 0.05f;
        for (int f = PORKCHOP; f <= ROTTEN_FLESH; f++) BREAK_SECONDS[f] = -1f;
        // ---- functional + building blocks ----
        BREAK_SECONDS[CHEST]        = 2.5f;
        BREAK_SECONDS[FURNACE_LIT]  = 3.5f;
        BREAK_SECONDS[FARMLAND]     = 0.6f;
        for (int c = WHEAT_CROP0; c <= WHEAT_CROP3; c++) BREAK_SECONDS[c] = 0.05f;
        BREAK_SECONDS[LADDER]       = 0.4f;
        for (int d = DOOR_LOWER_N; d <= DOOR_UPPER_E; d++) BREAK_SECONDS[d] = 1.5f;
        BREAK_SECONDS[BED_HEAD]     = 0.5f;
        BREAK_SECONDS[BED_FOOT]     = 0.5f;
        BREAK_SECONDS[SLAB_STONE]   = 1.4f;
        BREAK_SECONDS[SLAB_PLANKS]  = 1.4f;
        BREAK_SECONDS[SPAWNER]      = 5.0f;
        BREAK_SECONDS[COMPUTER]     = 2.5f;
        // ---- vanilla pack wave (ids 130..159) ----
        for (int g = STAINED_GLASS_WHITE; g <= (STAINED_GLASS_BLACK); g++) {
            BREAK_SECONDS[g] = 0.4f;
        }
        int[] stoneWave = {GRANITE, DIORITE, ANDESITE,
                DEEPSLATE, BLACKSTONE, END_STONE,
                PRISMARINE, SEA_LANTERN, COPPER_BLOCK,
                NETHER_BRICKS, QUARTZ_BLOCK, SMOOTH_STONE,
                AMETHYST_BLOCK, MOSSY_BRICKS};
        for (int b : stoneWave) {
            BREAK_SECONDS[b] = (b == (SEA_LANTERN)) ? 0.4f : 1.6f;
        }
        // ---- 26.1 ore/stone wave (ids 223..238) ----
        BREAK_SECONDS[COPPER_ORE]             = 3.0f;
        for (int d = DEEPSLATE_COAL_ORE; d <= (DEEPSLATE_EMERALD_ORE); d++) {
            BREAK_SECONDS[d] = 4.5f;                 // deepslate ores: slower than stone ores
        }
        BREAK_SECONDS[COBBLED_DEEPSLATE]      = 3.5f;
        BREAK_SECONDS[TUFF]                   = 1.5f;
        BREAK_SECONDS[CALCITE]                = 0.8f;
        BREAK_SECONDS[PACKED_ICE]             = 0.5f;
        BREAK_SECONDS[PODZOL]                 = 0.5f;
        BREAK_SECONDS[MYCELIUM]               = 0.6f;
        BREAK_SECONDS[COARSE_DIRT]            = 0.75f;
        // ---- 26.2 redstone wave (ids 239..253) ----
        // Rails break instantly (vanilla); repeaters/comparators are picked
        // up almost as fast as torches; the table matches its hardness 5.
        BREAK_SECONDS[PISTON]        = 2.0f;
        BREAK_SECONDS[STICKY_PISTON] = 2.0f;
        BREAK_SECONDS[PISTON_HEAD]   = 1.5f;
        BREAK_SECONDS[OBSERVER]      = 2.0f;
        BREAK_SECONDS[OBSERVER_ON]   = 2.0f;
        BREAK_SECONDS[REPEATER]      = 0.2f;
        BREAK_SECONDS[REPEATER_ON]   = 0.2f;
        BREAK_SECONDS[COMPARATOR]    = 0.2f;
        BREAK_SECONDS[COMPARATOR_ON] = 0.2f;
        BREAK_SECONDS[RAIL]          = 0.05f;
        BREAK_SECONDS[RAIL_POWERED]  = 0.05f;
        BREAK_SECONDS[RAIL_DETECTOR] = 0.05f;
        BREAK_SECONDS[BREWING_STAND] = 0.5f;
        BREAK_SECONDS[ENCHANT_TABLE] = 5.0f;
    }

    /** Seconds of continuous mining needed for this block; -1 = unbreakable. */
    public static float breakSeconds(int id) {
        if (id == AIR) return -1f;
        if (id >= 0 && id < COUNT) return BREAK_SECONDS[id];
        Float f = BREAK_SECONDS_EXT.get(id);
        return f != null ? f : -1f;
    }

    // ---- Tool classes (which tool family mines this block fastest)  ----------
    // Matches Items.ToolType: "pickaxe", "axe", "shovel", "hoe" or "none".
    public static final String[] MINE_CLASS = new String[COUNT];

    static {
        for (int i = 0; i < COUNT; i++) MINE_CLASS[i] = "none";
        int[] pickaxe = {STONE, COBBLE, BRICK, BEDROCK, COAL_ORE, IRON_ORE,
                GLOWSTONE, STONE_BRICKS, LAMP_OFF, LAMP_ON, SANDSTONE, OBSIDIAN,
                GOLD_ORE, DIAMOND_ORE, REDSTONE_ORE, LAPIS_ORE, EMERALD_ORE,
                IRON_BLOCK, GOLD_BLOCK, DIAMOND_BLOCK, EMERALD_BLOCK,
                REDSTONE_BLOCK, LAPIS_BLOCK, COAL_BLOCK, MOSSY_COBBLE,
                NETHERRACK, ICE, FURNACE, TNT, FURNACE_LIT, SLAB_STONE,
                SPAWNER, COMPUTER,
                GRANITE, DIORITE, ANDESITE,
                DEEPSLATE, BLACKSTONE, END_STONE,
                PRISMARINE, SEA_LANTERN, COPPER_BLOCK,
                NETHER_BRICKS, QUARTZ_BLOCK, SMOOTH_STONE,
                AMETHYST_BLOCK, MOSSY_BRICKS};
        for (int b : pickaxe) MINE_CLASS[b] = "pickaxe";
        MINE_CLASS[COPPER_ORE] = "pickaxe";
        for (int d = DEEPSLATE_COAL_ORE; d <= (DEEPSLATE_EMERALD_ORE); d++) {
            MINE_CLASS[d] = "pickaxe";
        }
        MINE_CLASS[COBBLED_DEEPSLATE] = "pickaxe";
        MINE_CLASS[TUFF]              = "pickaxe";
        MINE_CLASS[CALCITE]           = "pickaxe";
        MINE_CLASS[PACKED_ICE]        = "pickaxe";
        MINE_CLASS[PODZOL]            = "shovel";
        MINE_CLASS[MYCELIUM]          = "shovel";
        MINE_CLASS[COARSE_DIRT]       = "shovel";
        // ---- 26.2 redstone wave: every machine is pickaxe-mineable (vanilla),
        // with the enchanting table keeping its hardness-5 pickaxe profile.
        int[] redstoneWave = {PISTON, STICKY_PISTON, PISTON_HEAD,
                OBSERVER, OBSERVER_ON, REPEATER, REPEATER_ON,
                COMPARATOR, COMPARATOR_ON, RAIL, RAIL_POWERED,
                RAIL_DETECTOR, BREWING_STAND, ENCHANT_TABLE};
        for (int b : redstoneWave) MINE_CLASS[b] = "pickaxe";
        int[] axe = {LOG, PLANKS, CRAFT_TABLE, BIRCH_LOG, BIRCH_PLANKS,
                SPRUCE_LOG, SPRUCE_PLANKS, BOOKSHELF, PUMPKIN, MELON,
                CHEST, LADDER, SLAB_PLANKS, BED_HEAD, BED_FOOT};
        for (int b : axe) MINE_CLASS[b] = "axe";
        int[] shovel = {GRASS, DIRT, SAND, GRAVEL, SNOW, CLAY, SNOW_BLOCK, HAY, FARMLAND};
        for (int b : shovel) MINE_CLASS[b] = "shovel";
        int[] hoe = {LEAVES, TALL_GRASS, DANDELION, RED_MUSHROOM, BROWN_MUSHROOM,
                SAPLING, DEAD_BUSH, BIRCH_LEAVES, SPRUCE_LEAVES};
        for (int b : hoe) MINE_CLASS[b] = "hoe";
        for (int c = WHEAT_CROP0; c <= WHEAT_CROP3; c++) MINE_CLASS[c] = "hoe";
        for (int d = DOOR_LOWER_N; d <= DOOR_UPPER_E; d++) MINE_CLASS[d] = "axe";
    }

    /** Tool family that speeds up mining this block ("none" = no bonus). */
    public static String mineClass(int id) {
        if (id == AIR) return "none";
        if (id >= 0 && id < COUNT) {
            return MINE_CLASS[id] != null ? MINE_CLASS[id] : "none";
        }
        String m = MINE_CLASS_EXT.get(id);
        return m != null ? m : "none";
    }

    /** Sound file group for dig/place/break sounds of this block. */
    public static String soundMat(int id) {
        // C4: unregistered id falls back to the grass group instead of NPE
        Block b = raw(id);
        return id != AIR && b != null ? b.soundMat : "grass";
    }

    /** Footstep material (steps only exist for 5 groups; map the rest). */
    public static String stepMat(int id) {
        String m = soundMat(id);
        return switch (m) {
            case "leaves", "snow", "glass" -> "grass";   // soft / clicky stand-in
            default -> m;
        };
    }
}
