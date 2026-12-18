package com.mineclone.world;

import com.mineclone.render.TextureAtlas;

/**
 * Block registry. Every block type is described here with its physical
 * properties, light behaviour, shape, atlas tiles, sound material and
 * food value (for edible items like apples and bread).
 */
public final class Block {
    public static final byte AIR          = 0;
    public static final byte GRASS        = 1;
    public static final byte DIRT         = 2;
    public static final byte STONE        = 3;
    public static final byte COBBLE       = 4;
    public static final byte SAND         = 5;
    public static final byte LOG          = 6;
    public static final byte LEAVES       = 7;
    public static final byte PLANKS       = 8;
    public static final byte GLASS        = 9;
    public static final byte WATER        = 10;
    public static final byte BRICK        = 11;
    public static final byte BEDROCK      = 12;
    public static final byte COAL_ORE     = 13;
    public static final byte IRON_ORE     = 14;
    public static final byte GLOWSTONE    = 15;
    public static final byte TORCH        = 16;
    public static final byte FLOWER       = 17;
    public static final byte TALL_GRASS   = 18;
    public static final byte SNOW         = 19;
    public static final byte STONE_BRICKS = 20;
    public static final byte CRAFT_TABLE  = 21;
    public static final byte GRAVEL       = 22;
    public static final byte LEVER_OFF    = 23;
    public static final byte LEVER_ON     = 24;
    public static final byte WIRE_OFF     = 25;
    public static final byte WIRE_ON      = 26;
    public static final byte LAMP_OFF     = 27;
    public static final byte LAMP_ON      = 28;
    public static final byte APPLE        = 29;
    public static final byte BREAD        = 30;
    // ---- Fluid level blocks (spec section 4): the level is encoded in the
    // id so chunks stay one byte per block. Level 0 = source, 1..7 = flowing
    // spread distance, 8 = falling column (full height).
    public static final byte WATER_FLOW1  = 31;
    public static final byte WATER_FLOW2  = 32;
    public static final byte WATER_FLOW3  = 33;
    public static final byte WATER_FLOW4  = 34;
    public static final byte WATER_FLOW5  = 35;
    public static final byte WATER_FLOW6  = 36;
    public static final byte WATER_FLOW7  = 37;
    public static final byte WATER_FALL   = 38;  // falling column (level 8)
    public static final byte LAVA         = 39;  // lava source
    public static final byte LAVA_FLOW1   = 40;
    public static final byte LAVA_FLOW2   = 41;
    public static final byte LAVA_FLOW3   = 42;
    public static final byte LAVA_FLOW4   = 43;
    public static final byte LAVA_FLOW5   = 44;
    public static final byte LAVA_FLOW6   = 45;
    public static final byte LAVA_FLOW7   = 46;
    public static final byte LAVA_FALL    = 47;  // falling column (level 8)
    public static final byte CACTUS       = 48;
    public static final byte SANDSTONE    = 49;
    public static final byte OBSIDIAN     = 50;   // water + lava source (classic)
    // ---- Content expansion: ores, mineral blocks, woods, decorations, food ----
    public static final byte GOLD_ORE     = 51;
    public static final byte DIAMOND_ORE  = 52;
    public static final byte REDSTONE_ORE = 53;
    public static final byte LAPIS_ORE    = 54;
    public static final byte EMERALD_ORE  = 55;
    public static final byte IRON_BLOCK   = 56;
    public static final byte GOLD_BLOCK   = 57;
    public static final byte DIAMOND_BLOCK= 58;
    public static final byte EMERALD_BLOCK= 59;
    public static final byte REDSTONE_BLOCK=60;
    public static final byte LAPIS_BLOCK  = 61;
    public static final byte COAL_BLOCK   = 62;
    public static final byte MOSSY_COBBLE = 63;
    public static final byte CLAY         = 64;
    public static final byte SNOW_BLOCK   = 65;
    public static final byte ICE          = 66;
    public static final byte BIRCH_LOG    = 67;
    public static final byte BIRCH_LEAVES = 68;
    public static final byte BIRCH_PLANKS = 69;
    public static final byte SPRUCE_LOG   = 70;
    public static final byte SPRUCE_LEAVES= 71;
    public static final byte SPRUCE_PLANKS= 72;
    public static final byte PUMPKIN      = 73;
    public static final byte MELON        = 74;
    public static final byte HAY          = 75;
    public static final byte NETHERRACK   = 76;
    public static final byte BOOKSHELF    = 77;
    public static final byte FURNACE      = 78;
    public static final byte TNT          = 79;
    public static final byte WOOL_WHITE   = 80;
    public static final byte WOOL_RED     = 81;
    public static final byte WOOL_ORANGE  = 82;
    public static final byte WOOL_YELLOW  = 83;
    public static final byte WOOL_GREEN   = 84;
    public static final byte WOOL_BLUE    = 85;
    public static final byte WOOL_PURPLE  = 86;
    public static final byte WOOL_BLACK   = 87;
    public static final byte DANDELION    = 88;
    public static final byte RED_MUSHROOM = 89;
    public static final byte BROWN_MUSHROOM=90;
    public static final byte SAPLING      = 91;
    public static final byte DEAD_BUSH    = 92;
    // ---- food items (never placed into the world, eaten with right-click) --
    public static final byte PORKCHOP     = 93;
    public static final byte COOKED_PORKCHOP = 94;
    public static final byte MUTTON       = 95;
    public static final byte COOKED_MUTTON= 96;
    public static final byte BEEF         = 97;
    public static final byte STEAK        = 98;
    public static final byte CHICKEN      = 99;
    public static final byte COOKED_CHICKEN=100;
    public static final byte CARROT       = 101;
    public static final byte POTATO       = 102;
    public static final byte BAKED_POTATO = 103;
    public static final byte MELON_SLICE  = 104;
    public static final byte GOLDEN_APPLE = 105;
    public static final byte COOKIE       = 106;
    public static final byte ROTTEN_FLESH = 107;

    // ---- Functional + building blocks (2025 update) --------------------------
    // Ids 128+ wrap negative in the chunk byte arrays - every range check
    // must go through (id & 0xFF), exactly like the item ids above 127.
    public static final byte CHEST        = 108;
    public static final byte FURNACE_LIT  = 109;  // burning furnace (light 13)
    public static final byte FARMLAND     = 110;  // hoed dirt (wheat grows on it)
    public static final byte WHEAT_CROP0  = 111;  // wheat growth stages
    public static final byte WHEAT_CROP1  = 112;
    public static final byte WHEAT_CROP2  = 113;
    public static final byte WHEAT_CROP3  = 114;  // mature (harvest)
    public static final byte LADDER       = 115;
    // Doors: two halves, 4 edges (panel against the clicked block face).
    // Right-click swings the panel to the perpendicular edge (N<->W, S<->E),
    // which both opens the doorway and closes it again - 8 ids, no extras.
    public static final byte DOOR_LOWER_N = 116;  // panel at the north (z0) edge
    public static final byte DOOR_LOWER_S = 117;
    public static final byte DOOR_LOWER_W = 118;  // panel at the west (x0) edge
    public static final byte DOOR_LOWER_E = 119;
    public static final byte DOOR_UPPER_N = 120;
    public static final byte DOOR_UPPER_S = 121;
    public static final byte DOOR_UPPER_W = 122;
    public static final byte DOOR_UPPER_E = 123;
    public static final byte BED_HEAD     = 124;
    public static final byte BED_FOOT     = 125;
    public static final byte SLAB_STONE   = 126;
    public static final byte SLAB_PLANKS  = 127;
    public static final byte SPAWNER      = (byte) 128;  // dungeon mob spawner cage (wraps)
    public static final byte COMPUTER     = (byte) 129;  // playable Minecraft-in-Minecraft (wraps)
    public static final int  COUNT        = 239;   // ids 130..222 reserved (see Items), 223..238: ore/stone wave

    // ---- 26.1 ore/stone wave (ids 223..238, contracted with WorldGen) --------
    // NOTE: ids >= 128 wrap negative in chunk byte arrays - every comparison
    // goes through (id & 0xFF), exactly like the items above 127.
    public static final byte COPPER_ORE             = (byte) 223;
    public static final byte DEEPSLATE_COAL_ORE     = (byte) 224;
    public static final byte DEEPSLATE_IRON_ORE     = (byte) 225;
    public static final byte DEEPSLATE_COPPER_ORE   = (byte) 226;
    public static final byte DEEPSLATE_GOLD_ORE     = (byte) 227;
    public static final byte DEEPSLATE_REDSTONE_ORE = (byte) 228;
    public static final byte DEEPSLATE_LAPIS_ORE    = (byte) 229;
    public static final byte DEEPSLATE_DIAMOND_ORE  = (byte) 230;
    public static final byte DEEPSLATE_EMERALD_ORE  = (byte) 231;
    public static final byte COBBLED_DEEPSLATE      = (byte) 232;
    public static final byte TUFF                   = (byte) 233;
    public static final byte CALCITE                = (byte) 234;
    public static final byte PACKED_ICE             = (byte) 235;
    public static final byte PODZOL                 = (byte) 236;
    public static final byte MYCELIUM               = (byte) 237;
    public static final byte COARSE_DIRT            = (byte) 238;

    // ---- Vanilla 26.1 pack wave: stained glass + stone palette (130..159) -----
    public static final byte STAINED_GLASS_WHITE   = (byte) 130;
    public static final byte STAINED_GLASS_ORANGE  = (byte) 131;
    public static final byte STAINED_GLASS_MAGENTA = (byte) 132;
    public static final byte STAINED_GLASS_LT_BLUE = (byte) 133;
    public static final byte STAINED_GLASS_YELLOW  = (byte) 134;
    public static final byte STAINED_GLASS_LIME    = (byte) 135;
    public static final byte STAINED_GLASS_PINK    = (byte) 136;
    public static final byte STAINED_GLASS_GRAY    = (byte) 137;
    public static final byte STAINED_GLASS_LT_GRAY = (byte) 138;
    public static final byte STAINED_GLASS_CYAN    = (byte) 139;
    public static final byte STAINED_GLASS_PURPLE  = (byte) 140;
    public static final byte STAINED_GLASS_BLUE    = (byte) 141;
    public static final byte STAINED_GLASS_BROWN   = (byte) 142;
    public static final byte STAINED_GLASS_GREEN   = (byte) 143;
    public static final byte STAINED_GLASS_RED     = (byte) 144;
    public static final byte STAINED_GLASS_BLACK   = (byte) 145;
    public static final byte GRANITE       = (byte) 146;
    public static final byte DIORITE       = (byte) 147;
    public static final byte ANDESITE      = (byte) 148;
    public static final byte DEEPSLATE     = (byte) 149;
    public static final byte BLACKSTONE    = (byte) 150;
    public static final byte END_STONE     = (byte) 151;
    public static final byte PRISMARINE    = (byte) 152;
    public static final byte SEA_LANTERN   = (byte) 153;
    public static final byte COPPER_BLOCK  = (byte) 154;
    public static final byte NETHER_BRICKS = (byte) 155;
    public static final byte QUARTZ_BLOCK  = (byte) 156;
    public static final byte SMOOTH_STONE  = (byte) 157;
    public static final byte AMETHYST_BLOCK= (byte) 158;
    public static final byte MOSSY_BRICKS  = (byte) 159;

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
    public final byte drop;           // block id added to the inventory when broken (-1 = itself)
    public final int texTop, texBottom, texSide; // atlas tile indices
    public final int texNorth, texSouth, texEast, texWest; // per-side tiles (-Z,+Z,+X,-X)
    public final int texIcon;                    // tile shown in UI slots

    private Block(String name, boolean opaque, boolean solid, boolean pickable,
                  boolean replaceable, boolean placeable, int food, float foodSaturation,
                  String soundMat, int lightEmission, int lightOpacity, int shape,
                  byte drop, int texTop, int texBottom, int texSide, int texIcon) {
        this(name, opaque, solid, pickable, replaceable, placeable, food, foodSaturation,
                soundMat, lightEmission, lightOpacity, shape, drop,
                texTop, texBottom, texSide, texSide, texSide, texSide, texSide, texIcon);
    }

    private Block(String name, boolean opaque, boolean solid, boolean pickable,
                  boolean replaceable, boolean placeable, int food, float foodSaturation,
                  String soundMat, int lightEmission, int lightOpacity, int shape,
                  byte drop, int texTop, int texBottom, int texSide,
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
    private static Block cube(String name, int tex, String soundMat, byte drop) {
        return new Block(name, true, true, true, false, true, 0, 0, soundMat,
                0, 15, SHAPE_CUBE, drop, tex, tex, tex, tex);
    }
    private static Block cube(String name, int tex, String soundMat) {
        return cube(name, tex, soundMat, (byte) -1);
    }

    /** Non-placeable, non-pickable edible item shown by its icon tile. */
    private static Block food(String name, int hunger, float saturation, int iconTile) {
        return new Block(name, false, false, false, false, false, hunger, saturation,
                "grass", 0, 0, SHAPE_CUBE, (byte) -1, -1, -1, -1, iconTile);
    }

    /** Fluid factory: non-solid, replaceable, rendered with a level height.
     *  Water goes to the translucent pass, lava to the opaque pass (its
     *  texture is fully opaque) and emits light. */
    private static Block fluid(String name, int tex, boolean lava, int level) {
        return new Block(name, false, false, false, true, false, 0, 0, "grass",
                lava ? 15 : 0,                     // lava emits light 15
                lava ? 15 : 2,                     // lava opaque to light, water attenuates 2
                SHAPE_FLUID, (byte) -1, tex, tex, tex, tex);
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
                                       0,  0, SHAPE_CUBE, (byte) 0, -1, -1, -1, -1);
        ALL[GRASS]        = new Block("Grass",        true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, Block.DIRT, 0, 2, 1, 1);
        ALL[DIRT]         = cube("Dirt", 2, "gravel");
        ALL[STONE]        = cube("Stone", 3, "stone", Block.COBBLE);
        ALL[COBBLE]       = cube("Cobblestone", 4, "stone");
        ALL[SAND]         = cube("Sand", 5, "sand");
        ALL[LOG]          = new Block("Oak Log",      true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1, 7, 7, 6, 6);
        ALL[LEAVES]       = new Block("Oak Leaves",   false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 8, 8, 8, 8);
        ALL[PLANKS]       = cube("Oak Planks", 9, "wood");
        ALL[GLASS]        = new Block("Glass",        false, true,  true,  false, true, 0, 0, "glass",
                                       0,  0, SHAPE_CUBE, (byte) -1, 10, 10, 10, 10);
        ALL[WATER]        = fluid("Water", 11, false, 0);   // source (legacy id 10)
        ALL[BRICK]        = cube("Bricks", 12, "stone");
        ALL[BEDROCK]      = new Block("Bedrock",      true,  true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, (byte) -1, 13, 13, 13, 13);
        ALL[COAL_ORE]     = cube("Coal Ore", 14, "stone", com.mineclone.inventory.Items.COAL);
        ALL[IRON_ORE]     = cube("Iron Ore", 15, "stone");
        ALL[GLOWSTONE]    = new Block("Glowstone",    true,  true,  true,  false, true, 0, 0, "stone",
                                       15, 15, SHAPE_CUBE, (byte) -1, 16, 16, 16, 16);
        ALL[TORCH]        = new Block("Torch",        false, false, true,  false, true, 0, 0, "wood",
                                       14,  0, SHAPE_TORCH, (byte) -1, 17, 17, 17, 17);
        ALL[FLOWER]       = new Block("Red Flower",   false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, (byte) -1, 18, 18, 18, 18);
        ALL[TALL_GRASS]   = new Block("Tall Grass",   false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, Block.AIR, 19, 19, 19, 19);
        ALL[SNOW]         = new Block("Snowy Grass",  true,  true,  true,  false, true, 0, 0, "snow",
                                       0, 15, SHAPE_CUBE, Block.DIRT, 20, 2, 21, 20);
        ALL[STONE_BRICKS] = cube("Stone Bricks", 22, "stone");
        ALL[CRAFT_TABLE]  = new Block("Crafting Table", true, true, true, false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1, 23, 9, 24, 24);
        ALL[GRAVEL]       = cube("Gravel", 25, "gravel");
        ALL[LEVER_OFF]    = new Block("Lever",       false, false, true, false, true, 0, 0, "wood",
                                       0,  0, SHAPE_TORCH, (byte) -1, 26, 26, 26, 26);
        ALL[LEVER_ON]     = new Block("Lever (on)",  false, false, true, false, true, 0, 0, "wood",
                                       0,  0, SHAPE_TORCH, (byte) -1, 26, 26, 26, 26);
        ALL[WIRE_OFF]     = new Block("Redstone Wire",      false, false, true, false, true, 0, 0, "grass",
                                       0,  0, SHAPE_FLAT, (byte) -1, 27, 27, 27, 27);
        ALL[WIRE_ON]      = new Block("Redstone Wire (on)", false, false, true, false, true, 0, 0, "grass",
                                       0,  0, SHAPE_FLAT, (byte) -1, 28, 28, 28, 28);
        ALL[LAMP_OFF]     = new Block("Redstone Lamp",        true, true, true, false, true, 0, 0, "stone",
                                       0,  15, SHAPE_CUBE, (byte) -1, 29, 29, 29, 29);
        ALL[LAMP_ON]      = new Block("Redstone Lamp (lit)",  true, true, true, false, true, 0, 0, "stone",
                                       15, 15, SHAPE_CUBE, (byte) -1, 30, 30, 30, 30);
        // ---- food items (never placed into the world, eaten with right-click) --
        ALL[APPLE]        = new Block("Apple",  false, false, false, false, false, 4, 2.4f, "grass",
                                       0,  0, SHAPE_CUBE, (byte) -1, -1, -1, -1, 41);
        ALL[BREAD]        = new Block("Bread",  false, false, false, false, false, 5, 6.0f, "grass",
                                       0,  0, SHAPE_CUBE, (byte) -1, -1, -1, -1, 42);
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
                                       0,  0, SHAPE_CUBE, (byte) -1, 45, 45, 44, 44);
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
                                       0,  2, SHAPE_CUBE, (byte) 0, 84, 84, 84, 84);
        ALL[BIRCH_LOG]    = new Block("Birch Log",    true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1, 86, 86, 85, 85);
        ALL[BIRCH_LEAVES] = new Block("Birch Leaves", false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 88, 88, 88, 88);
        ALL[BIRCH_PLANKS] = cube("Birch Planks", 87, "wood");
        ALL[SPRUCE_LOG]   = new Block("Spruce Log",   true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1, 90, 90, 89, 89);
        ALL[SPRUCE_LEAVES]= new Block("Spruce Leaves",false, true,  true,  false, true, 0, 0, "leaves",
                                       0,  1, SHAPE_CUBE, Block.AIR, 92, 92, 92, 92);
        ALL[SPRUCE_PLANKS]= cube("Spruce Planks", 91, "wood");
        ALL[PUMPKIN]      = new Block("Pumpkin",      true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_PUMPKIN_TOP, TextureAtlas.T_PUMPKIN_TOP, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_FACE, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_SIDE, TextureAtlas.T_PUMPKIN_SIDE,
                                       TextureAtlas.T_PUMPKIN_FACE);
        ALL[MELON]        = new Block("Melon",        true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, Block.MELON_SLICE, 97, 97, 96, 96);
        ALL[HAY]          = new Block("Hay Bale",     true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, (byte) -1, 99, 99, 98, 98);
        ALL[NETHERRACK]   = cube("Netherrack", 100, "stone");
        ALL[BOOKSHELF]    = new Block("Bookshelf",    true,  true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_PLANKS, TextureAtlas.T_PLANKS, TextureAtlas.T_BOOKSHELF,
                                       TextureAtlas.T_BOOKSHELF, TextureAtlas.T_PLANKS,
                                       TextureAtlas.T_PLANKS, TextureAtlas.T_PLANKS,
                                       TextureAtlas.T_BOOKSHELF);
        ALL[FURNACE]      = new Block("Furnace",      true,  true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_FURNACE_TOP, 3, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_FRONT, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_SIDE, TextureAtlas.T_FURNACE_SIDE,
                                       TextureAtlas.T_FURNACE_FRONT);
        ALL[TNT]          = new Block("TNT",          true,  true,  true,  false, true, 0, 0, "grass",
                                       0, 15, SHAPE_CUBE, (byte) -1, 105, 105, 104, 104);
        ALL[WOOL_WHITE]   = cube("White Wool", 106, "grass");
        ALL[WOOL_RED]     = cube("Red Wool", 107, "grass");
        ALL[WOOL_ORANGE]  = cube("Orange Wool", 108, "grass");
        ALL[WOOL_YELLOW]  = cube("Yellow Wool", 109, "grass");
        ALL[WOOL_GREEN]   = cube("Green Wool", 110, "grass");
        ALL[WOOL_BLUE]    = cube("Blue Wool", 111, "grass");
        ALL[WOOL_PURPLE]  = cube("Purple Wool", 112, "grass");
        ALL[WOOL_BLACK]   = cube("Black Wool", 113, "grass");
        ALL[DANDELION]    = new Block("Dandelion",    false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, (byte) -1, 114, 114, 114, 114);
        ALL[RED_MUSHROOM] = new Block("Red Mushroom", false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, (byte) -1, 115, 115, 115, 115);
        ALL[BROWN_MUSHROOM]=new Block("Brown Mushroom",false,false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, (byte) -1, 116, 116, 116, 116);
        ALL[SAPLING]      = new Block("Oak Sapling",  false, false, true,  true,  true, 0, 0, "grass",
                                       0,  0, SHAPE_CROSS, (byte) -1, 117, 117, 117, 117);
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
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_CHEST_TOP, 9, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_FRONT, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_SIDE, TextureAtlas.T_CHEST_SIDE,
                                       TextureAtlas.T_CHEST_FRONT);
        ALL[FURNACE_LIT]  = new Block("Furnace (lit)",true,  true,  true,  false, true, 0, 0, "stone",
                                       13, 15, SHAPE_CUBE, (byte) -1,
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
                                       0,  0, SHAPE_LADDER, (byte) -1,
                                       TextureAtlas.T_LADDER, TextureAtlas.T_LADDER,
                                       TextureAtlas.T_LADDER, TextureAtlas.T_LADDER);
        registerDoors();
        ALL[BED_HEAD]     = new Block("Bed (head)",   false, true,  true,  false, true, 0, 0, "wood",
                                       0,  1, SHAPE_SLAB, (byte) -1,
                                       TextureAtlas.T_BED_HEAD, 9, TextureAtlas.T_BED_SIDE,
                                       TextureAtlas.T_BED_HEAD);
        ALL[BED_FOOT]     = new Block("Bed",          false, true,  true,  false, true, 0, 0, "wood",
                                       0,  1, SHAPE_SLAB, (byte) -1,
                                       TextureAtlas.T_BED_FOOT, 9, TextureAtlas.T_BED_SIDE,
                                       TextureAtlas.T_BED_FOOT);
        ALL[SLAB_STONE]   = new Block("Stone Slab",   false, true,  true,  false, true, 0, 0, "stone",
                                       0, 15, SHAPE_SLAB, (byte) -1, 3, 3, 3, 3);
        ALL[SLAB_PLANKS]  = new Block("Wooden Slab",  false, true,  true,  false, true, 0, 0, "wood",
                                       0, 15, SHAPE_SLAB, (byte) -1, 9, 9, 9, 9);
        ALL[SPAWNER & 0xFF] = new Block("Mob Spawner",  false, true,  true,  false, false, 0, 0, "stone",
                                       0,  0, SHAPE_CUBE, Block.AIR,
                                       TextureAtlas.T_SPAWNER, TextureAtlas.T_SPAWNER,
                                       TextureAtlas.T_SPAWNER, TextureAtlas.T_SPAWNER);
        // The computer: an opaque cube with the glowing screen on all four
        // sides and the case top/bottom above and below. Slightly emissive so
        // the screen still reads at night. Right-click opens the playable
        // "Minecraft 2D" session (see MiniCraft).
        ALL[COMPUTER & 0xFF] = new Block("Computer",   true,  true,  true,  false, true, 0, 0, "stone",
                                       3, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_COMP_TOP, TextureAtlas.T_COMP_SIDE,
                                       TextureAtlas.T_COMP_FRONT, TextureAtlas.T_COMP_FRONT);

        // ---- Vanilla 26.1 pack wave (ids 130..159) -----------------------------
        // Stained glass: like glass (light passes with low attenuation).
        String[] glassCols = {"White", "Orange", "Magenta", "Light Blue", "Yellow",
                "Lime", "Pink", "Gray", "Light Gray", "Cyan", "Purple", "Blue",
                "Brown", "Green", "Red", "Black"};
        for (int i = 0; i < 16; i++) {
            // ids >= 128 wrap negative in signed bytes - always index unsigned
            ALL[(STAINED_GLASS_WHITE & 0xFF) + i] = new Block(glassCols[i] + " Stained Glass",
                    false, true, true, false, true, 0, 0, "glass",
                    0, 2, SHAPE_CUBE, (byte) -1,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i,
                    TextureAtlas.T_STAINED_GLASS_BASE + i);
        }
        ALL[GRANITE & 0xFF]       = cube("Granite", TextureAtlas.T_GRANITE, "stone");
        ALL[DIORITE & 0xFF]       = cube("Diorite", TextureAtlas.T_DIORITE, "stone");
        ALL[ANDESITE & 0xFF]      = cube("Andesite", TextureAtlas.T_ANDESITE, "stone");
        ALL[DEEPSLATE & 0xFF]     = new Block("Deepslate", true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_DEEPSLATE_TOP, TextureAtlas.T_DEEPSLATE_TOP,
                                       TextureAtlas.T_DEEPSLATE, TextureAtlas.T_DEEPSLATE);
        ALL[BLACKSTONE & 0xFF]    = cube("Blackstone", TextureAtlas.T_BLACKSTONE, "stone");
        ALL[END_STONE & 0xFF]     = cube("End Stone", TextureAtlas.T_END_STONE, "stone");
        ALL[PRISMARINE & 0xFF]    = cube("Prismarine", TextureAtlas.T_PRISMARINE, "stone");
        ALL[SEA_LANTERN & 0xFF]   = new Block("Sea Lantern", true, true, true, false, true, 0, 0, "glass",
                                       15, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_SEA_LANTERN, TextureAtlas.T_SEA_LANTERN,
                                       TextureAtlas.T_SEA_LANTERN, TextureAtlas.T_SEA_LANTERN);
        ALL[COPPER_BLOCK & 0xFF]  = cube("Block of Copper", TextureAtlas.T_COPPER_BLOCK, "stone");
        ALL[NETHER_BRICKS & 0xFF] = cube("Nether Bricks", TextureAtlas.T_NETHER_BRICKS, "stone");
        ALL[QUARTZ_BLOCK & 0xFF]  = new Block("Block of Quartz", true, true, true, false, true, 0, 0, "stone",
                                       0, 15, SHAPE_CUBE, (byte) -1,
                                       TextureAtlas.T_QUARTZ_TOP, TextureAtlas.T_QUARTZ_TOP,
                                       TextureAtlas.T_QUARTZ_BLOCK, TextureAtlas.T_QUARTZ_BLOCK);
        ALL[SMOOTH_STONE & 0xFF]  = cube("Smooth Stone", TextureAtlas.T_SMOOTH_STONE, "stone");
        ALL[AMETHYST_BLOCK & 0xFF]= cube("Block of Amethyst", TextureAtlas.T_AMETHYST_BLOCK, "stone");
        ALL[MOSSY_BRICKS & 0xFF]  = cube("Mossy Stone Bricks", TextureAtlas.T_MOSSY_BRICKS, "stone");

        // ---- 26.1 ore/stone wave (ids 223..238) --------------------------------
        // Ores drop the vanilla items (raw metals via Items; gem/dust ores match
        // their stone counterparts); the loot engine may override at runtime.
        ALL[COPPER_ORE & 0xFF]             = cube("Copper Ore", TextureAtlas.T_COPPER_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_COPPER);
        ALL[DEEPSLATE_COAL_ORE & 0xFF]     = cube("Deepslate Coal Ore", TextureAtlas.T_DEEPSLATE_COAL_ORE, "stone",
                                                  com.mineclone.inventory.Items.COAL);
        ALL[DEEPSLATE_IRON_ORE & 0xFF]     = cube("Deepslate Iron Ore", TextureAtlas.T_DEEPSLATE_IRON_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_IRON);
        ALL[DEEPSLATE_COPPER_ORE & 0xFF]   = cube("Deepslate Copper Ore", TextureAtlas.T_DEEPSLATE_COPPER_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_COPPER);
        ALL[DEEPSLATE_GOLD_ORE & 0xFF]     = cube("Deepslate Gold Ore", TextureAtlas.T_DEEPSLATE_GOLD_ORE, "stone",
                                                  com.mineclone.inventory.Items.RAW_GOLD);
        ALL[DEEPSLATE_REDSTONE_ORE & 0xFF] = cube("Deepslate Redstone Ore", TextureAtlas.T_DEEPSLATE_REDSTONE_ORE, "stone",
                                                  com.mineclone.inventory.Items.REDSTONE);
        ALL[DEEPSLATE_LAPIS_ORE & 0xFF]    = cube("Deepslate Lapis Lazuli Ore", TextureAtlas.T_DEEPSLATE_LAPIS_ORE, "stone",
                                                  com.mineclone.inventory.Items.LAPIS);
        ALL[DEEPSLATE_DIAMOND_ORE & 0xFF]  = cube("Deepslate Diamond Ore", TextureAtlas.T_DEEPSLATE_DIAMOND_ORE, "stone",
                                                  com.mineclone.inventory.Items.DIAMOND);
        ALL[DEEPSLATE_EMERALD_ORE & 0xFF]  = cube("Deepslate Emerald Ore", TextureAtlas.T_DEEPSLATE_EMERALD_ORE, "stone",
                                                  com.mineclone.inventory.Items.EMERALD);
        ALL[COBBLED_DEEPSLATE & 0xFF]      = cube("Cobbled Deepslate", TextureAtlas.T_COBBLED_DEEPSLATE, "stone");
        ALL[TUFF & 0xFF]                   = cube("Tuff", TextureAtlas.T_TUFF, "stone");
        ALL[CALCITE & 0xFF]                = cube("Calcite", TextureAtlas.T_CALCITE, "stone");
        ALL[PACKED_ICE & 0xFF]             = new Block("Packed Ice", true, true, true, false, true, 0, 0, "glass",
                                                  0, 15, SHAPE_CUBE, (byte) -1,
                                                  TextureAtlas.T_PACKED_ICE, TextureAtlas.T_PACKED_ICE,
                                                  TextureAtlas.T_PACKED_ICE, TextureAtlas.T_PACKED_ICE);
        ALL[PODZOL & 0xFF]                 = new Block("Podzol", true, true, true, false, true, 0, 0, "gravel",
                                                  0, 15, SHAPE_CUBE, Block.DIRT,
                                                  TextureAtlas.T_PODZOL_TOP, 2, TextureAtlas.T_PODZOL_SIDE,
                                                  TextureAtlas.T_PODZOL_TOP);
        ALL[MYCELIUM & 0xFF]               = new Block("Mycelium", true, true, true, false, true, 0, 0, "gravel",
                                                  0, 15, SHAPE_CUBE, Block.DIRT,
                                                  TextureAtlas.T_MYCELIUM_TOP, 2, TextureAtlas.T_MYCELIUM_SIDE,
                                                  TextureAtlas.T_MYCELIUM_TOP);
        ALL[COARSE_DIRT & 0xFF]            = cube("Coarse Dirt", TextureAtlas.T_COARSE_DIRT, "gravel");
    }

    /** Cross-shaped wheat crop: non-solid, pops without support, drops loot. */
    private static Block crop(String name, int tile) {
        return new Block(name, false, false, true, false, true, 0, 0, "grass",
                0, 0, SHAPE_CROSS, (byte) -1, tile, tile, tile, tile);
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
                0, 0, SHAPE_DOOR, (byte) -1, tile, tile, tile, tile);
    }

    private static boolean warnedUnknown = false;

    public static Block by(byte id) {
        int u = id & 0xFF;
        Block b = u < ALL.length ? ALL[u] : null;
        if (b == null) {
            // Reserved-but-unregistered id (future content or an old save):
            // treat it as air instead of crashing the mesher / renderer.
            if (!warnedUnknown) {
                System.out.println("[block] unregistered block id " + u
                        + " treated as air (old save or future content)");
                warnedUnknown = true;
            }
            return ALL[AIR];
        }
        return b;
    }

    // ---- New-block helpers ----------------------------------------------------

    public static boolean isDoor(byte id) {
        int u = id & 0xFF;
        return u >= DOOR_LOWER_N && u <= DOOR_UPPER_E;
    }

    public static boolean isDoorLower(byte id) {
        int u = id & 0xFF;
        return u >= DOOR_LOWER_N && u <= DOOR_LOWER_E;
    }

    /** Panel edge of a door id: 0 = north (z0), 1 = south (z1), 2 = west (x0), 3 = east (x1). */
    public static int doorEdge(byte id) {
        int u = id & 0xFF;
        return isDoorLower(id) ? u - DOOR_LOWER_N : u - DOOR_UPPER_N;
    }

    /** 0 = lower half, 1 = upper half. */
    public static int doorHalf(byte id) {
        return isDoorLower(id) ? 0 : 1;
    }

    /** Swings a door to the perpendicular edge (N<->W, S<->E) and back. */
    public static byte toggleDoor(byte id) {
        int e = doorEdge(id);
        int swung = e == 0 ? 2 : e == 2 ? 0 : e == 1 ? 3 : 1;
        int base = isDoorLower(id) ? DOOR_LOWER_N : DOOR_UPPER_N;
        return (byte) (base + swung);
    }

    /** The matching other-half id of a door id (same edge). */
    public static byte doorOtherHalf(byte id) {
        int off = isDoorLower(id) ? DOOR_UPPER_N - DOOR_LOWER_N : DOOR_LOWER_N - DOOR_UPPER_N;
        return (byte) (id + off);
    }

    /** The item id a broken door drops (the placeable lower half). */
    public static byte doorItem() { return DOOR_LOWER_N; }

    public static boolean isWheatCrop(byte id) {
        int u = id & 0xFF;
        return u >= WHEAT_CROP0 && u <= WHEAT_CROP3;
    }

    public static int cropStage(byte id) {
        return (id & 0xFF) - WHEAT_CROP0;
    }

    public static byte cropAtStage(int stage) {
        return (byte) (WHEAT_CROP0 + Math.max(0, Math.min(3, stage)));
    }

    public static boolean isBedPart(byte id) {
        return id == BED_HEAD || id == BED_FOOT;
    }

    /** The collision box of one block cell in absolute coordinates, or null
     * when the cell does not collide (air, plants, ladders).
     * Returns {minX, minY, minZ, maxX, maxY, maxZ} - partial boxes for
     * slabs, beds and closed doors keep the classic feel.
     */
    public static float[] collisionBox(byte id, int bx, int by, int bz) {
        int u = id & 0xFF;
        if (id == AIR || u >= COUNT) return null;
        if (isDoor(id)) {
            return switch (doorEdge(id)) {
                case 0 -> new float[] {bx, by, bz, bx + 1, by + 1, bz + 0.1875f};
                case 1 -> new float[] {bx, by, bz + 0.8125f, bx + 1, by + 1, bz + 1};
                case 2 -> new float[] {bx, by, bz, bx + 0.1875f, by + 1, bz + 1};
                default -> new float[] {bx + 0.8125f, by, bz, bx + 1, by + 1, bz + 1};
            };
        }
        Block b = ALL[u];
        if (!b.solid) return null;
        if (b.shape == SHAPE_SLAB) {
            return new float[] {bx, by, bz, bx + 1, by + 0.5f, bz + 1};
        }
        return new float[] {bx, by, bz, bx + 1, by + 1, bz + 1};
    }

    /** The item that goes into the inventory when this block is broken. */
    public static byte dropOf(byte id) {
        int u = id & 0xFF;
        Block b = u < ALL.length ? ALL[u] : ALL[AIR];
        return b.drop == -1 ? id : b.drop;
    }

    /** True for any redstone-family block (wire states, lever states, lamp states). */
    public static boolean isRedstone(byte id) {
        return id == LEVER_OFF || id == LEVER_ON
            || id == WIRE_OFF  || id == WIRE_ON
            || id == LAMP_OFF  || id == LAMP_ON;
    }

    /** Blocks affected by gravity (scheduled-tick rule in World). */
    public static boolean falls(byte id) {
        return id == SAND || id == GRAVEL;
    }

    public boolean emitsLight() { return lightEmission > 0; }

    /** True if holding this item and right-clicking should eat it. */
    public static boolean isStainedGlass(byte id) {
        int u = id & 0xFF;
        return u >= (STAINED_GLASS_WHITE & 0xFF) && u <= (STAINED_GLASS_BLACK & 0xFF);
    }

    public static boolean isFood(byte id) {
        return id > 0 && id < COUNT && ALL[id].food > 0;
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
    public static int fluidLevel(byte id) {
        if (id == WATER || id == LAVA) return 0;
        if (id == WATER_FALL || id == LAVA_FALL) return 8;
        if (id >= WATER_FLOW1 && id <= WATER_FLOW7) return id - WATER_FLOW1 + 1;
        if (id >= LAVA_FLOW1 && id <= LAVA_FLOW7) return id - LAVA_FLOW1 + 1;
        return -1;
    }

    /** The source / falling-neutral id of the fluid family, or 0. */
    public static byte fluidSource(byte id) {
        if (isWater(id)) return WATER;
        if (isLava(id)) return LAVA;
        return AIR;
    }

    /** The id of the same fluid family at the given level (0..8). */
    public static byte fluidAt(byte familySource, int level) {
        if (level == 0) return familySource;
        if (level == 8) return familySource == LAVA ? LAVA_FALL : WATER_FALL;
        return (byte) (familySource == LAVA ? LAVA_FLOW1 + level - 1
                                            : WATER_FLOW1 + level - 1);
    }

    /** True when both ids belong to the same fluid family (water/water). */
    public static boolean sameFluid(byte a, byte b) {
        return (isWater(a) && isWater(b)) || (isLava(a) && isLava(b));
    }

    /** Rendered surface height of a fluid block in [0..1] (spec section 5).
     *  Sources sit slightly below the block top like the classic look. */
    public static float fluidHeight(byte id) {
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
        for (byte w = WOOL_WHITE; w <= WOOL_BLACK; w++) BREAK_SECONDS[w] = 0.8f;
        BREAK_SECONDS[DANDELION]    = 0.05f;
        BREAK_SECONDS[RED_MUSHROOM] = 0.05f;
        BREAK_SECONDS[BROWN_MUSHROOM]=0.05f;
        BREAK_SECONDS[SAPLING]      = 0.05f;
        BREAK_SECONDS[DEAD_BUSH]    = 0.05f;
        for (byte f = PORKCHOP; f <= ROTTEN_FLESH; f++) BREAK_SECONDS[f] = -1f;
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
        BREAK_SECONDS[SPAWNER & 0xFF]      = 5.0f;
        BREAK_SECONDS[COMPUTER & 0xFF]     = 2.5f;
        // ---- vanilla pack wave (ids 130..159) ----
        for (int g = STAINED_GLASS_WHITE & 0xFF; g <= (STAINED_GLASS_BLACK & 0xFF); g++) {
            BREAK_SECONDS[g] = 0.4f;
        }
        int[] stoneWave = {GRANITE & 0xFF, DIORITE & 0xFF, ANDESITE & 0xFF,
                DEEPSLATE & 0xFF, BLACKSTONE & 0xFF, END_STONE & 0xFF,
                PRISMARINE & 0xFF, SEA_LANTERN & 0xFF, COPPER_BLOCK & 0xFF,
                NETHER_BRICKS & 0xFF, QUARTZ_BLOCK & 0xFF, SMOOTH_STONE & 0xFF,
                AMETHYST_BLOCK & 0xFF, MOSSY_BRICKS & 0xFF};
        for (int b : stoneWave) {
            BREAK_SECONDS[b] = (b == (SEA_LANTERN & 0xFF)) ? 0.4f : 1.6f;
        }
        // ---- 26.1 ore/stone wave (ids 223..238) ----
        BREAK_SECONDS[COPPER_ORE & 0xFF]             = 3.0f;
        for (int d = DEEPSLATE_COAL_ORE & 0xFF; d <= (DEEPSLATE_EMERALD_ORE & 0xFF); d++) {
            BREAK_SECONDS[d] = 4.5f;                 // deepslate ores: slower than stone ores
        }
        BREAK_SECONDS[COBBLED_DEEPSLATE & 0xFF]      = 3.5f;
        BREAK_SECONDS[TUFF & 0xFF]                   = 1.5f;
        BREAK_SECONDS[CALCITE & 0xFF]                = 0.8f;
        BREAK_SECONDS[PACKED_ICE & 0xFF]             = 0.5f;
        BREAK_SECONDS[PODZOL & 0xFF]                 = 0.5f;
        BREAK_SECONDS[MYCELIUM & 0xFF]               = 0.6f;
        BREAK_SECONDS[COARSE_DIRT & 0xFF]            = 0.75f;
    }

    /** Seconds of continuous mining needed for this block; -1 = unbreakable. */
    public static float breakSeconds(byte id) {
        int u = id & 0xFF;
        return id != AIR && u < COUNT ? BREAK_SECONDS[u] : -1f;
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
                SPAWNER & 0xFF, COMPUTER & 0xFF,
                GRANITE & 0xFF, DIORITE & 0xFF, ANDESITE & 0xFF,
                DEEPSLATE & 0xFF, BLACKSTONE & 0xFF, END_STONE & 0xFF,
                PRISMARINE & 0xFF, SEA_LANTERN & 0xFF, COPPER_BLOCK & 0xFF,
                NETHER_BRICKS & 0xFF, QUARTZ_BLOCK & 0xFF, SMOOTH_STONE & 0xFF,
                AMETHYST_BLOCK & 0xFF, MOSSY_BRICKS & 0xFF};
        for (int b : pickaxe) MINE_CLASS[b] = "pickaxe";
        MINE_CLASS[COPPER_ORE & 0xFF] = "pickaxe";
        for (int d = DEEPSLATE_COAL_ORE & 0xFF; d <= (DEEPSLATE_EMERALD_ORE & 0xFF); d++) {
            MINE_CLASS[d] = "pickaxe";
        }
        MINE_CLASS[COBBLED_DEEPSLATE & 0xFF] = "pickaxe";
        MINE_CLASS[TUFF & 0xFF]              = "pickaxe";
        MINE_CLASS[CALCITE & 0xFF]           = "pickaxe";
        MINE_CLASS[PACKED_ICE & 0xFF]        = "pickaxe";
        MINE_CLASS[PODZOL & 0xFF]            = "shovel";
        MINE_CLASS[MYCELIUM & 0xFF]          = "shovel";
        MINE_CLASS[COARSE_DIRT & 0xFF]       = "shovel";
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
    public static String mineClass(byte id) {
        int u = id & 0xFF;
        return id != AIR && u < COUNT ? MINE_CLASS[u] : "none";
    }

    /** Sound file group for dig/place/break sounds of this block. */
    public static String soundMat(byte id) {
        int u = id & 0xFF;
        return id != AIR && u < COUNT ? ALL[u].soundMat : "grass";
    }

    /** Footstep material (steps only exist for 5 groups; map the rest). */
    public static String stepMat(byte id) {
        String m = soundMat(id);
        return switch (m) {
            case "leaves", "snow", "glass" -> "grass";   // soft / clicky stand-in
            default -> m;
        };
    }
}
