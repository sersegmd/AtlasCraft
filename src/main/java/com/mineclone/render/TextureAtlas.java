package com.mineclone.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import com.mineclone.world.Block;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Procedurally painted texture atlas, classic-Minecraft pixel-art style.
 *
 * Layout: a 16x16 grid of 16x16 tiles (256x256 px, 256 tile slots). Every
 * block face, item sprite and destroy stage is painted pixel by pixel with
 * deterministic noise - the game ships no external assets.
 *
 * Anti-bleeding: every tile UV is inset by half a texel and the world
 * shader additionally clamps fract() inside the tile, so nearest-neighbour
 * sampling can never cross into a neighbouring atlas region.
 *
 * Animation: water and lava tiles are repainted in place every few frames
 * (glTexSubImage2D of a single 16x16 rect) and the torch flame flickers
 * with the same mechanism.
 */
public final class TextureAtlas {
    public static final int TILE = 16;
    /** 64x64 tile grid = 1024x1024 atlas: enough room for the full vanilla
     *  texture pack override sheet (301 real-texture tiles) plus every
     *  procedural tile. The overrides.png sheet shipped in the jar is baked
     *  in this exact geometry by scripts/build_vanilla_assets.py. */
    public static final int GRID = 64;
    public static final int SIZE = TILE * GRID;        // 1024
    public static final int TILE_COUNT = GRID * GRID;  // 4096 slots
    private static final float INSET = 0.5f / SIZE;    // half-texel inset

    // ---- Block tiles --------------------------------------------------------
    public static final int T_GRASS_TOP   = 0;
    public static final int T_GRASS_SIDE  = 1;
    public static final int T_DIRT        = 2;
    public static final int T_STONE       = 3;
    public static final int T_COBBLE      = 4;
    public static final int T_SAND        = 5;
    public static final int T_LOG_SIDE    = 6;
    public static final int T_LOG_TOP     = 7;
    public static final int T_LEAVES      = 8;
    public static final int T_PLANKS      = 9;
    public static final int T_GLASS       = 10;
    public static final int T_WATER       = 11;
    public static final int T_BRICK       = 12;
    public static final int T_BEDROCK     = 13;
    public static final int T_COAL_ORE    = 14;
    public static final int T_IRON_ORE    = 15;
    public static final int T_GLOWSTONE   = 16;
    public static final int T_TORCH       = 17;
    public static final int T_FLOWER      = 18;
    public static final int T_TALL_GRASS  = 19;
    public static final int T_SNOW_TOP    = 20;
    public static final int T_SNOW_SIDE   = 21;
    public static final int T_STONE_BRICK = 22;
    public static final int T_CRAFT_TOP   = 23;
    public static final int T_CRAFT_SIDE  = 24;
    public static final int T_GRAVEL      = 25;
    public static final int T_LEVER       = 26;
    public static final int T_WIRE_OFF    = 27;
    public static final int T_WIRE_ON     = 28;
    public static final int T_LAMP_OFF    = 29;
    public static final int T_LAMP_ON     = 30;
    public static final int T_CRACK_BASE  = 31; // + 0..9 = destroy stages
    public static final int T_APPLE       = 41;
    public static final int T_BREAD       = 42;
    public static final int T_LAVA        = 43;
    public static final int T_CACTUS_SIDE = 44;
    public static final int T_CACTUS_TOP  = 45;
    public static final int T_SANDSTONE   = 46;
    public static final int T_OBSIDIAN    = 47;

    // ---- Content expansion tiles ---------------------------------------------
    public static final int T_GOLD_ORE      = 69;
    public static final int T_DIAMOND_ORE   = 70;
    public static final int T_REDSTONE_ORE  = 71;
    public static final int T_LAPIS_ORE     = 72;
    public static final int T_EMERALD_ORE   = 73;
    public static final int T_IRON_BLOCK    = 74;
    public static final int T_GOLD_BLOCK    = 75;
    public static final int T_DIAMOND_BLOCK = 76;
    public static final int T_EMERALD_BLOCK = 77;
    public static final int T_REDSTONE_BLOCK= 78;
    public static final int T_LAPIS_BLOCK   = 79;
    public static final int T_COAL_BLOCK    = 80;
    public static final int T_MOSSY_COBBLE  = 81;
    public static final int T_CLAY          = 82;
    public static final int T_SNOW_BLOCK    = 83;
    public static final int T_ICE           = 84;
    public static final int T_BIRCH_SIDE    = 85;
    public static final int T_BIRCH_TOP     = 86;
    public static final int T_BIRCH_PLANKS  = 87;
    public static final int T_BIRCH_LEAVES  = 88;
    public static final int T_SPRUCE_SIDE   = 89;
    public static final int T_SPRUCE_TOP    = 90;
    public static final int T_SPRUCE_PLANKS = 91;
    public static final int T_SPRUCE_LEAVES = 92;
    public static final int T_PUMPKIN_SIDE  = 93;
    public static final int T_PUMPKIN_TOP   = 94;
    public static final int T_PUMPKIN_FACE  = 95;
    public static final int T_MELON_SIDE    = 96;
    public static final int T_MELON_TOP     = 97;
    public static final int T_HAY_SIDE      = 98;
    public static final int T_HAY_TOP       = 99;
    public static final int T_NETHERRACK    = 100;
    public static final int T_BOOKSHELF     = 101;
    public static final int T_FURNACE_FRONT = 102;
    public static final int T_FURNACE_SIDE  = 103;
    public static final int T_TNT_SIDE      = 104;
    public static final int T_TNT_TOP       = 105;
    public static final int T_WOOL_WHITE    = 106;
    public static final int T_WOOL_RED      = 107;
    public static final int T_WOOL_ORANGE   = 108;
    public static final int T_WOOL_YELLOW   = 109;
    public static final int T_WOOL_GREEN    = 110;
    public static final int T_WOOL_BLUE     = 111;
    public static final int T_WOOL_PURPLE   = 112;
    public static final int T_WOOL_BLACK    = 113;
    public static final int T_DANDELION     = 114;
    public static final int T_RED_MUSHROOM  = 115;
    public static final int T_BROWN_MUSHROOM= 116;
    public static final int T_SAPLING       = 117;
    public static final int T_DEAD_BUSH     = 118;
    public static final int T_PORKCHOP      = 119;
    public static final int T_PORKCHOP_COOK = 120;
    public static final int T_MUTTON        = 121;
    public static final int T_MUTTON_COOK   = 122;
    public static final int T_BEEF          = 123;
    public static final int T_STEAK         = 124;
    public static final int T_CHICKEN       = 125;
    public static final int T_CHICKEN_COOK  = 126;
    public static final int T_CARROT        = 127;
    public static final int T_POTATO        = 128;
    public static final int T_POTATO_BAKED  = 129;
    public static final int T_MELON_SLICE   = 130;
    public static final int T_GOLDEN_APPLE  = 131;
    public static final int T_COOKIE        = 132;
    public static final int T_ROTTEN_FLESH  = 133;
    public static final int T_GOLD_PICKAXE  = 134;
    public static final int T_GOLD_AXE      = 135;
    public static final int T_GOLD_SHOVEL   = 136;
    public static final int T_GOLD_HOE      = 137;
    public static final int T_GOLD_SWORD    = 138;
    public static final int T_DIAMOND_PICKAXE = 139;
    public static final int T_DIAMOND_AXE     = 140;
    public static final int T_DIAMOND_SHOVEL  = 141;
    public static final int T_DIAMOND_HOE     = 142;
    public static final int T_DIAMOND_SWORD   = 143;
    public static final int T_COAL          = 144;
    public static final int T_GOLD_INGOT    = 145;
    public static final int T_DIAMOND_GEM   = 146;
    public static final int T_EMERALD_GEM   = 147;
    public static final int T_REDSTONE_DUST = 148;
    public static final int T_LAPIS         = 149;
    public static final int T_FLINT         = 150;
    public static final int T_CLAY_BALL     = 151;
    public static final int T_BRICK_ITEM    = 152;
    public static final int T_PAPER         = 153;
    public static final int T_BOOK          = 154;
    public static final int T_STRING        = 155;
    public static final int T_BONE          = 156;
    public static final int T_FEATHER       = 157;
    public static final int T_LEATHER       = 158;
    public static final int T_GUNPOWDER     = 159;
    public static final int T_WHEAT         = 160;
    public static final int T_SEEDS         = 161;

    // ---- New blocks & items (2025 update) ------------------------------------
    public static final int T_CHEST_FRONT   = 162;
    public static final int T_CHEST_SIDE    = 163;
    public static final int T_CHEST_TOP     = 164;
    public static final int T_FURNACE_LIT   = 165;
    public static final int T_FARMLAND      = 166;
    public static final int T_FARMLAND_WET  = 167;
    public static final int T_WHEAT_C0      = 168;   // crop growth stages
    public static final int T_WHEAT_C1      = 169;
    public static final int T_WHEAT_C2      = 170;
    public static final int T_WHEAT_C3      = 171;   // mature (golden)
    public static final int T_DOOR_LOWER    = 172;
    public static final int T_DOOR_UPPER    = 173;
    public static final int T_LADDER        = 174;
    public static final int T_BED_HEAD      = 175;
    public static final int T_BED_FOOT      = 176;
    public static final int T_BED_SIDE      = 177;
    public static final int T_SPAWNER       = 178;
    public static final int T_IRON_INGOT    = 195;
    // armor icons (painted by the sheet overrides, procedural fallback below)
    public static final int T_LEATHER_HELMET = 179;
    public static final int T_LEATHER_CHEST  = 180;
    public static final int T_LEATHER_LEGS   = 181;
    public static final int T_LEATHER_BOOTS  = 182;
    public static final int T_IRON_HELMET    = 183;
    public static final int T_IRON_CHEST     = 184;
    public static final int T_IRON_LEGS      = 185;
    public static final int T_IRON_BOOTS     = 186;
    public static final int T_GOLD_HELMET    = 187;
    public static final int T_GOLD_CHEST     = 188;
    public static final int T_GOLD_LEGS      = 189;
    public static final int T_GOLD_BOOTS     = 190;
    public static final int T_DIAMOND_HELMET = 191;
    public static final int T_DIAMOND_CHEST  = 192;
    public static final int T_DIAMOND_LEGS   = 193;
    public static final int T_DIAMOND_BOOTS  = 194;

    // ---- mob skin tiles (textured mobs, painted below in mobPx) ----
    public static final int T_MOB_PIG_BODY    = 196;
    public static final int T_MOB_PIG_FACE    = 197;
    public static final int T_MOB_PIG_HEAD    = 198;
    public static final int T_MOB_PIG_SNOUT   = 199;
    public static final int T_MOB_PIG_LEG     = 200;
    public static final int T_MOB_SHEEP_WOOL  = 201;
    public static final int T_MOB_SHEEP_FACE  = 202;
    public static final int T_MOB_SHEEP_LEG   = 203;
    public static final int T_MOB_COW_HIDE    = 204;
    public static final int T_MOB_COW_FACE    = 205;
    public static final int T_MOB_COW_HEAD    = 206;
    public static final int T_MOB_COW_LEG     = 207;
    public static final int T_MOB_CHICK_BODY  = 208;
    public static final int T_MOB_CHICK_FACE  = 209;
    public static final int T_MOB_CHICK_BEAK  = 210;
    public static final int T_MOB_CHICK_WING  = 211;
    public static final int T_MOB_CHICK_LEG   = 212;
    public static final int T_MOB_CREEPER     = 213;
    public static final int T_MOB_CREEPER_FACE= 214;
    public static final int T_MOB_ZOMBIE_HEAD = 215;
    public static final int T_MOB_ZOMBIE_FACE = 216;
    public static final int T_MOB_ZOMBIE_SHIRT= 217;
    public static final int T_MOB_ZOMBIE_PANTS= 218;
    public static final int T_MOB_ZOMBIE_ARM  = 219;
    public static final int T_MOB_BONE        = 220;
    public static final int T_MOB_SKULL_FACE  = 221;
    public static final int T_MOB_SKULL_HEAD  = 222;
    public static final int T_MOB_RIBS        = 223;
    public static final int T_MOB_SPIDER_FUR  = 224;
    public static final int T_MOB_SPIDER_HEAD = 225;
    public static final int T_MOB_SPIDER_FACE = 226;
    public static final int T_MOB_WOLF_FUR    = 227;
    public static final int T_MOB_WOLF_FACE   = 228;
    public static final int T_MOB_WOLF_DARK   = 229;
    public static final int T_MOB_VILLAGER_ROBE = 230;
    public static final int T_MOB_VILLAGER_SKIN = 231;
    public static final int T_MOB_VILLAGER_FACE = 232;
    public static final int T_MOB_LAST        = T_MOB_VILLAGER_FACE;

    // ---- the computer block (playable Minecraft-in-Minecraft) ---------------
    public static final int T_COMP_FRONT      = 233;  // glowing screen + bezel
    public static final int T_COMP_SIDE       = 234;  // dark case, vents, LED
    public static final int T_COMP_TOP        = 235;  // case top with keyboard

    // ---- Vanilla pack content expansion (2026 wave) --------------------------
    // Baked from the real 26.1 resource pack by build_vanilla_assets.py.
    public static final int T_STAINED_GLASS_BASE = 236; // + 0..15
    public static final int T_GRANITE          = 252;
    public static final int T_DIORITE          = 253;
    public static final int T_ANDESITE         = 254;
    public static final int T_DEEPSLATE        = 255;
    public static final int T_DEEPSLATE_TOP    = 256;
    public static final int T_BLACKSTONE       = 257;
    public static final int T_END_STONE        = 258;
    public static final int T_PRISMARINE       = 259;
    public static final int T_SEA_LANTERN      = 260;
    public static final int T_COPPER_BLOCK     = 261;
    public static final int T_NETHER_BRICKS    = 262;
    public static final int T_QUARTZ_BLOCK     = 263;
    public static final int T_QUARTZ_TOP       = 264;
    public static final int T_SMOOTH_STONE     = 265;
    public static final int T_AMETHYST_BLOCK   = 266;
    public static final int T_MOSSY_BRICKS     = 267;
    public static final int T_CRACKED_BRICKS   = 268;
    // new item icons 269..293
    public static final int T_SALMON           = 269;
    public static final int T_SALMON_COOK      = 270;
    public static final int T_PUMPKIN_PIE      = 271;
    public static final int T_GOLDEN_CARROT    = 272;
    public static final int T_SWEET_BERRIES    = 273;
    public static final int T_GLOW_BERRIES     = 274;
    public static final int T_HONEY_BOTTLE     = 275;
    public static final int T_SPIDER_EYE       = 276;
    public static final int T_EGG              = 277;
    public static final int T_COPPER_INGOT     = 278;
    public static final int T_QUARTZ           = 279;
    public static final int T_AMETHYST_SHARD   = 280;
    public static final int T_SLIME_BALL       = 281;
    public static final int T_SNOWBALL         = 282;
    public static final int T_GLOWSTONE_DUST   = 283;
    public static final int T_ENDER_PEARL      = 284;
    public static final int T_IRON_NUGGET      = 285;
    public static final int T_GOLD_NUGGET      = 286;
    public static final int T_NETHERITE_INGOT  = 287;
    public static final int T_NETHERITE_SCRAP  = 288;
    public static final int T_GHAST_TEAR       = 289;
    public static final int T_BLAZE_ROD        = 290;
    public static final int T_MAGMA_CREAM      = 291;
    public static final int T_PRISMARINE_SHARD = 292;
    public static final int T_PRISMARINE_CRYS  = 293;
    // spawn eggs 294..303 (order matches Mob.Type lookup below)
    public static final int T_EGG_ZOMBIE       = 294;
    public static final int T_EGG_CREEPER      = 295;
    public static final int T_EGG_SKELETON     = 296;
    public static final int T_EGG_SPIDER       = 297;
    public static final int T_EGG_PIG          = 298;
    public static final int T_EGG_COW          = 299;
    public static final int T_EGG_SHEEP        = 300;
    public static final int T_EGG_CHICKEN      = 301;
    public static final int T_EGG_WOLF         = 302;
    public static final int T_EGG_VILLAGER     = 303;

    // ---- 26.1 content wave 2 (baked by scripts/rebake_assets.py, 304..388) ---
    // Blocks 304..322 (registered at Block ids 223..238, see Block.java)
    public static final int T_COPPER_ORE           = 304;
    public static final int T_DEEPSLATE_COAL_ORE   = 305;
    public static final int T_DEEPSLATE_IRON_ORE   = 306;
    public static final int T_DEEPSLATE_COPPER_ORE = 307;
    public static final int T_DEEPSLATE_GOLD_ORE   = 308;
    public static final int T_DEEPSLATE_REDSTONE_ORE = 309;
    public static final int T_DEEPSLATE_LAPIS_ORE  = 310;
    public static final int T_DEEPSLATE_DIAMOND_ORE = 311;
    public static final int T_DEEPSLATE_EMERALD_ORE = 312;
    public static final int T_COBBLED_DEEPSLATE    = 313;
    public static final int T_TUFF                 = 314;
    public static final int T_CALCITE              = 315;
    public static final int T_PACKED_ICE           = 316;
    public static final int T_PODZOL_TOP           = 317;
    public static final int T_PODZOL_SIDE          = 318;
    public static final int T_MYCELIUM_TOP         = 319;
    public static final int T_MYCELIUM_SIDE        = 320;
    public static final int T_COARSE_DIRT          = 321;
    public static final int T_FURNACE_TOP          = 322;
    // Items 323..329 (registered at Items ids 254/255/249..253, see Items.java)
    public static final int T_RAW_IRON        = 323;
    public static final int T_RAW_GOLD        = 324;
    public static final int T_RAW_COPPER      = 325;
    public static final int T_CHARCOAL        = 326;
    public static final int T_SHEARS          = 327;
    public static final int T_FLINT_AND_STEEL = 328;
    public static final int T_BUCKET          = 329;
    // Mob variant crops 330..362 (MobRenderer.variantTile maps base tile -> variant)
    public static final int T_MOB_HUSK_HEAD   = 330;
    public static final int T_MOB_HUSK_FACE   = 331;
    public static final int T_MOB_HUSK_SHIRT  = 332;
    public static final int T_MOB_HUSK_PANTS  = 333;
    public static final int T_MOB_HUSK_ARM    = 334;
    public static final int T_MOB_DROWNED_HEAD   = 335;
    public static final int T_MOB_DROWNED_FACE   = 336;
    public static final int T_MOB_DROWNED_SHIRT  = 337;
    public static final int T_MOB_DROWNED_PANTS  = 338;
    public static final int T_MOB_DROWNED_ARM    = 339;
    public static final int T_MOB_STRAY_LIMB  = 340;
    public static final int T_MOB_STRAY_FACE  = 341;
    public static final int T_MOB_STRAY_HEAD  = 342;
    public static final int T_MOB_STRAY_BODY  = 343;
    public static final int T_MOB_WITHER_LIMB = 344;
    public static final int T_MOB_WITHER_FACE = 345;
    public static final int T_MOB_WITHER_HEAD = 346;
    public static final int T_MOB_WITHER_BODY = 347;
    public static final int T_MOB_BOGGED_LIMB = 348;
    public static final int T_MOB_BOGGED_FACE = 349;
    public static final int T_MOB_BOGGED_HEAD = 350;
    public static final int T_MOB_BOGGED_BODY = 351;
    public static final int T_MOB_CAVESPIDER_FUR  = 352;
    public static final int T_MOB_CAVESPIDER_HEAD = 353;
    public static final int T_MOB_CAVESPIDER_FACE = 354;
    public static final int T_MOB_MOOSHROOM_HIDE  = 355;
    public static final int T_MOB_MOOSHROOM_FACE  = 356;
    public static final int T_MOB_MOOSHROOM_HEAD  = 357;
    public static final int T_MOB_MOOSHROOM_LEG   = 358;
    public static final int T_MOB_COWCOLD_HIDE    = 359;
    public static final int T_MOB_COWCOLD_FACE    = 360;
    public static final int T_MOB_COWCOLD_HEAD    = 361;
    public static final int T_MOB_COWCOLD_LEG     = 362;
    // Particle frames 363..388 (see Particles.java)
    public static final int T_P_EXPLOSION_0   = 363;  // + 0..7
    public static final int T_P_BIG_SMOKE_0   = 371;  // + 0..5
    public static final int T_P_CRITICAL_HIT  = 377;
    public static final int T_P_DAMAGE        = 378;
    public static final int T_P_SPLASH_0      = 379;  // + 0..3
    public static final int T_P_BUBBLE        = 383;
    public static final int T_P_SWEEP_0       = 384;  // + 0..3
    public static final int T_P_ANGRY         = 388;

    // ---- 26.2 redstone 2.0 / brewing / minecarts (procedural, 389..415) ------
    // Hand-drawn 16x16 pixel tiles for the piston/repeater/observer/rail
    // family, the brewing + enchanting stations and the new item sprites
    // (minecart, bottles, potions, sugar, filled buckets). Pure procedural
    // painters like the chest/spawner tiles - no new asset files.
    public static final int T_PISTON          = 389;  // wooden push face
    public static final int T_PISTON_STICKY   = 390;  // face with slime dots
    public static final int T_PISTON_HEAD     = 391;  // stone body + wood plate band
    public static final int T_REPEATER        = 392;  // stone slab + torch marks
    public static final int T_REPEATER_ON     = 393;  // torches lit
    public static final int T_OBSERVER        = 394;  // stone with red "eye"
    public static final int T_OBSERVER_ON     = 395;  // eye glowing
    public static final int T_COMPARATOR      = 396;  // slab + torches + notch
    public static final int T_COMPARATOR_ON   = 397;  // torches lit
    public static final int T_REDSTONE_LAMP   = 398;  // brown-red lattice
    public static final int T_REDSTONE_LAMP_ON= 399;  // bright glowing lattice
    public static final int T_RAIL            = 400;  // thin metal bars + ties
    public static final int T_RAIL_POWERED    = 401;  // bars + red glow
    public static final int T_RAIL_DETECTOR   = 402;  // bars + red top bar
    public static final int T_BREWING_STAND   = 403;  // gray stand + orange flames
    public static final int T_ENCHANT_TABLE   = 404;  // obsidian base + book + glow
    public static final int T_MINECART        = 405;  // dark cart + wheel pairs
    public static final int T_GLASS_BOTTLE    = 406;  // empty bottle
    public static final int T_POTION_WATER    = 407;  // bottle + blue liquid
    public static final int T_POTION_SPEED    = 408;  // bottle + cyan liquid
    public static final int T_POTION_STRENGTH = 409;  // bottle + orange-red liquid
    public static final int T_POTION_REGEN    = 410;  // bottle + pink liquid
    public static final int T_POTION_NIGHT_VISION = 411; // bottle + navy liquid
    public static final int T_POTION_FIRE_RES = 412;  // bottle + orange liquid
    public static final int T_SUGAR           = 413;  // white powder pile
    public static final int T_WATER_BUCKET    = 414;  // vanilla bucket + water
    public static final int T_LAVA_BUCKET     = 415;  // vanilla bucket + lava

    // ---- V1 real-texture wave (baked by scripts/bake_mc_atlas.py, 3276..3291)
    // REAL item-icon tiles inside atlas_real.png (ids 3000+ are pasted over
    // the procedural canvas by pasteRealAtlas, so ui.texQuad renders them
    // straight from the main atlas). These replace the procedural painters
    // above as the Items.REG sprites of the 26.2 items and back the five V1
    // reclaimed-slot items. The 389..415 painters stay intact: the headless
    // selftest baseline and the T_LAST scan below still cover them.
    public static final int T_R_MINECART        = 3276;
    public static final int T_R_SUGAR           = 3277;
    public static final int T_R_GLASS_BOTTLE    = 3278;
    public static final int T_R_WATER_BUCKET    = 3279;
    public static final int T_R_LAVA_BUCKET     = 3280;
    public static final int T_R_POTION_WATER    = 3281;
    public static final int T_R_POTION_SPEED    = 3282;
    public static final int T_R_POTION_STRENGTH = 3283;
    public static final int T_R_POTION_REGEN    = 3284;
    public static final int T_R_POTION_NIGHT_VISION = 3285;
    public static final int T_R_POTION_FIRE_RES     = 3286;
    public static final int T_R_IRON_NUGGET     = 3287;
    public static final int T_R_GOLD_NUGGET     = 3288;
    public static final int T_R_BLAZE_ROD       = 3289;
    public static final int T_R_SLIME_BALL      = 3290;
    public static final int T_R_ENDER_PEARL     = 3291;

    public static final int T_LAST_REAL        = T_P_ANGRY;

    /** Highest tile id that must be painted (selftest scans up to here). */
    public static final int T_LAST = T_LAVA_BUCKET;

    /** Sprite tile of the spawn egg for a Mob.Type ordinal. Mob.Type order is
     *  {PIG, ZOMBIE, SHEEP, CREEPER, COW, CHICKEN, SKELETON, SPIDER, WOLF,
     *  VILLAGER}; the egg tiles were baked in that order at 294..303. */
    private static final int[] EGG_TILES = {T_EGG_PIG, T_EGG_ZOMBIE, T_EGG_SHEEP,
            T_EGG_CREEPER, T_EGG_COW, T_EGG_CHICKEN, T_EGG_SKELETON, T_EGG_SPIDER,
            T_EGG_WOLF, T_EGG_VILLAGER};
    public static int spawnEggTile(int typeOrdinal) {
        return (typeOrdinal >= 0 && typeOrdinal < EGG_TILES.length)
                ? EGG_TILES[typeOrdinal] : -1;
    }

    // ---- Item sprites (held as 3D extruded models + flat icons) -------------
    public static final int T_STICK          = 48;
    public static final int T_WOOD_PICKAXE   = 49;
    public static final int T_WOOD_AXE       = 50;
    public static final int T_WOOD_SHOVEL    = 51;
    public static final int T_WOOD_HOE       = 52;
    public static final int T_WOOD_SWORD     = 53;
    public static final int T_STONE_PICKAXE  = 54;
    public static final int T_STONE_AXE      = 55;
    public static final int T_STONE_SHOVEL   = 56;
    public static final int T_STONE_HOE      = 57;
    public static final int T_STONE_SWORD    = 58;
    public static final int T_IRON_PICKAXE   = 59;
    public static final int T_IRON_AXE       = 60;
    public static final int T_IRON_SHOVEL    = 61;
    public static final int T_IRON_HOE       = 62;
    public static final int T_IRON_SWORD     = 63;
    public static final int T_BOW            = 64;
    public static final int T_BOW_PULL_0     = 65;
    public static final int T_BOW_PULL_1     = 66;
    public static final int T_BOW_PULL_2     = 67;
    public static final int T_ARROW          = 68;

    /** Atlas rect {u0, v0, du, dv} of destroy stage 0..9. */
    public float[] crackUV(int stage) {
        return uv(T_CRACK_BASE + Math.max(0, Math.min(9, stage)));
    }

    private final int textureId;
    private final float[][] uvs = new float[TILE_COUNT][4];
    /** Persistent pixel store: animated tiles are repainted in place and
     *  re-uploaded with glTexSubImage2D. */
    private final ByteBuffer basePixels;
    /** Contiguous 16x16 scratch used by reuploadTile: glTexSubImage2D reads
     *  tightly packed rows, so the tile must be copied out of the atlas
     *  buffer first (uploading straight from basePixels would grab 16
     *  CONSECUTIVE atlas rows starting at the tile's x offset = garbage). */
    private final ByteBuffer tileScratch = MemoryUtil.memAlloc(TILE * TILE * 4);
    private static int animPhase = 0;      // shared by the painters
    private int appliedPhase = -1;

    public TextureAtlas() {
        ByteBuffer pixels = MemoryUtil.memAlloc(SIZE * SIZE * 4);
        paint(pixels);
        // Real 26.1 textures (Task 2-a): paste atlas_real.png tiles (ids 3000+)
        // over the procedural canvas BEFORE the GL upload. Per-tile vertical
        // flip, see pasteRealAtlas() - this is what keeps grass upright.
        pasteRealAtlas(pixels);
        basePixels = pixels;

        textureId = GL11.glGenTextures();
        activeTextureId = textureId;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
        java.nio.FloatBuffer border = floatColor(0, 0, 0, 0);
        GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL13.GL_TEXTURE_BORDER_COLOR, border);
        MemoryUtil.memFree(border);

        for (int t = 0; t < TILE_COUNT; t++) {
            int col = t % GRID, row = t / GRID;
            uvs[t][0] = col * (float) TILE / SIZE + INSET;
            uvs[t][1] = row * (float) TILE / SIZE + INSET;
            uvs[t][2] = (float) TILE / SIZE - 2 * INSET;
            uvs[t][3] = (float) TILE / SIZE - 2 * INSET;
        }

        // Rebind every covered block to its real tiles (needs no GL, but is
        // done here so it runs exactly once, after the atlas is initialized,
        // in any context that constructs a TextureAtlas - the frozen headless
        // selftest never constructs one and keeps the procedural baseline).
        activeAtlas = this;
        bindRealTextures();
    }

    /**
     * Advances the animated textures. Repaints the water, lava and torch
     * tiles at the new phase and re-uploads just those 16x16 rects.
     */
    public void animate(int phase) {
        phase = Math.floorMod(phase, 512);
        if (phase == appliedPhase) return;
        appliedPhase = phase;
        animPhase = phase;
        reuploadTile(T_WATER);
        reuploadTile(T_LAVA);
        reuploadTile(T_TORCH);
        // Real 26.1 water tiles (F2): bindRealTextures() points the WATER
        // block (id 10) at water_still 3013 and WATER_FLOW1 (id 31) at
        // water_flow 3034, so repainting only the legacy procedural tile 11
        // left the actual in-world ocean a STATIC texture. Wave-modulate and
        // re-upload the two real tiles in the live GL texture, exactly like
        // reuploadTile does (blocks 32..38 stay procedural on tile 11 and
        // keep animating through reuploadTile above).
        reuploadRealWater(0, REAL_WATER_STILL);
        reuploadRealWater(1, REAL_WATER_FLOW);
    }

    // ---- Real (26.1) water animation ---------------------------------------

    /** water_still tile id in atlas_real.png (WATER block after bind). */
    static final int REAL_WATER_STILL = 3013;
    /** water_flow tile id in atlas_real.png (WATER_FLOW1 block after bind). */
    static final int REAL_WATER_FLOW = 3034;

    // ---- E6 water tint ("the water color disappeared") ----------------------
    // The baked real-26.1 water tiles are the RAW UNTINTED vanilla textures
    // (avg ~ (42,81,157) pale grey-blue): vanilla multiplies a biome water
    // tint (#3F76E4 for oceans) at runtime, but this engine has no tint pass
    // - grass got its tint baked in, water did not, and oceans rendered
    // grey. The tint is now BAKED IN by scaling the tile average onto the
    // vanilla ocean color (every wave detail survives; whites clamp). The
    // alpha floor restores the old procedural opacity (219 vs the bake's
    // 180) so the floor/fog stops bleeding through and washing the hue.
    private static final float WATER_TINT_R = 63f / 42f;
    private static final float WATER_TINT_G = 118f / 81f;
    private static final float WATER_TINT_B = 228f / 157f;
    private static final int WATER_ALPHA_MIN = 205;

    /** Applies the ocean water tint to one RGBA pixel (alpha 0 stays 0). */
    private static int[] waterTinted(int[] c) {
        int r = Math.min(255, (int) (c[0] * WATER_TINT_R));
        int g = Math.min(255, (int) (c[1] * WATER_TINT_G));
        int b = Math.min(255, (int) (c[2] * WATER_TINT_B));
        int a = c[3] > 0 ? Math.min(255, Math.max(c[3], WATER_ALPHA_MIN)) : 0;
        return new int[] {r, g, b, a};
    }

    /** Pristine baked pixels of the two real water tiles, captured from
     *  basePixels on the first animation tick (nothing else writes these
     *  tiles, so the snapshot is the untinted-animation bake). {still, flow}. */
    private final int[][] realWaterBase = new int[2][];

    /** Copy of one 16x16 tile straight out of the CPU pixel store. */
    private int[] snapshotTile(int tile) {
        int[] out = new int[TILE * TILE * 4];
        for (int py = 0; py < TILE; py++) {
            for (int px = 0; px < TILE; px++) {
                int[] c = pixelAt(tile, px, py);
                int i = (py * TILE + px) * 4;
                out[i] = c[0]; out[i + 1] = c[1];
                out[i + 2] = c[2]; out[i + 3] = c[3];
            }
        }
        return out;
    }

    /** Pristine real water pixel + the shared subtle TILEABLE wave (same
     *  painter math as the procedural tile, scaled down for the blue-tinted
     *  vanilla base; alpha kept - the vanilla water alpha comes from the
     *  bake). No crest bands / sparkle dashes: they tiled once per block
     *  into the repeating-pattern artifact on every water surface. */
    private static int[] animatedRealWaterPx(int[] base, int px, int py) {
        int wave = Math.round(waterWave(px, py, animPhase) * 1.4f);
        return new int[] {
                clamp255(base[0] + wave / 2),
                clamp255(base[1] + wave),
                clamp255(base[2] + wave / 2),
                base[3]};
    }

    /**
     * Repaints one REAL water tile (3013 still / 3034 flow) in place: wave
     * modulation over the pristine baked pixels, written to the CPU pixel
     * store AND re-uploaded to the live GL texture via the same 16x16
     * scratch mechanism as {@link #reuploadTile(int)}. No-op (headless-safe
     * and pack-missing-safe) when the real sheet was never pasted or the
     * tile holds no real pixels.
     */
    private void reuploadRealWater(int slot, int tile) {
        if (realTilesPasted == 0) return;   // atlas_real.png absent: tiles hold
        int[] base = realWaterBase[slot];   // ... the magenta paint() fallback
        if (base == null) {
            base = snapshotTile(tile);
            boolean any = false;
            for (int i = 3; i < base.length; i += 4) {
                if (base[i] > 0) { any = true; break; }
            }
            if (!any) return;
            realWaterBase[slot] = base;
        }
        int col = tile % GRID, row = tile / GRID;
        int ox = col * TILE, oy = row * TILE;
        for (int py = 0; py < TILE; py++) {
            for (int px = 0; px < TILE; px++) {
                int i = (py * TILE + px) * 4;
                int[] c = animatedRealWaterPx(
                        new int[] {base[i], base[i + 1], base[i + 2], base[i + 3]},
                        px, py);
                put(basePixels, ox + px, oy + py, c[0], c[1], c[2], c[3]);
                putTileLocal(tileScratch, px, py, c[0], c[1], c[2], c[3]);
            }
        }
        tileScratch.position(0).limit(TILE * TILE * 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, ox, oy, TILE, TILE,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, tileScratch);
        tileScratch.clear();
    }

    private void reuploadTile(int tile) {
        int col = tile % GRID, row = tile / GRID;
        int ox = col * TILE, oy = row * TILE;
        // repaint the CPU-side pixel store
        for (int py = 0; py < TILE; py++) {
            for (int pxx = 0; pxx < TILE; pxx++) {
                int[] c = tileColor(tile, pxx, py);
                put(basePixels, ox + pxx, oy + py, c[0], c[1], c[2], c[3]);
                // copy into the tightly packed scratch (tile-local stride)
                putTileLocal(tileScratch, pxx, py, c[0], c[1], c[2], c[3]);
            }
        }
        tileScratch.position(0).limit(TILE * TILE * 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, ox, oy, TILE, TILE,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, tileScratch);
        tileScratch.clear();
    }

    /** put() with a 16-pixel row stride for the scratch tile buffer. */
    private static void putTileLocal(ByteBuffer px, int tx, int ty,
                                     int r, int g, int b, int a) {
        int i = (ty * TILE + tx) * 4;
        px.put(i, (byte) clamp255(r));
        px.put(i + 1, (byte) clamp255(g));
        px.put(i + 2, (byte) clamp255(b));
        px.put(i + 3, (byte) clamp255(a));
    }

    private static java.nio.FloatBuffer floatColor(float r, float g, float b, float a) {
        java.nio.FloatBuffer fb = MemoryUtil.memAllocFloat(4);
        fb.put(r).put(g).put(b).put(a).flip();
        return fb;
    }

    public int textureId() {
        return textureId;
    }

    /** {u0, v0, du, dv} of a tile. */
    public float[] uv(int tile) {
        return uvs[tile];
    }

    public float[][] uvTable() {
        return uvs;
    }

    /** RGBA of one pixel of a tile from the CPU-side pixel store (used by
     *  the extruded item-mesh builder). {r,g,b,a} 0..255. */
    public int[] pixelAt(int tile, int px, int py) {
        int col = tile % GRID, row = tile / GRID;
        int i = ((row * TILE + py) * SIZE + col * TILE + px) * 4;
        return new int[] {
                basePixels.get(i) & 0xFF, basePixels.get(i + 1) & 0xFF,
                basePixels.get(i + 2) & 0xFF, basePixels.get(i + 3) & 0xFF };
    }

    /**
     * CPU-only dump of the atlas to a PNG (dev/QA tool; needs no OpenGL).
     * Scale > 1 uses nearest-neighbour upsampling so pixel art stays sharp.
     * Rows are written TOP-DOWN so the PNG shows every tile exactly as it
     * renders in the world (atlas buffer row 0 = v = 0 = the tile bottom,
     * so it must land on the PNG's bottom row).
     */
    public static void dumpPng(String path, int scale) throws java.io.IOException {
        // Prefer the LIVE pixel store when an atlas exists: it includes the
        // pasted real 26.1 tiles (3000+) that tileColor() knows nothing about.
        TextureAtlas live = activeAtlas;
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(
                SIZE * scale, SIZE * scale, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int t = 0; t < TILE_COUNT; t++) {
            int col = t % GRID, row = t / GRID;
            for (int py = 0; py < TILE; py++) {
                for (int pxx = 0; pxx < TILE; pxx++) {
                    int[] c = live != null ? live.pixelAt(t, pxx, py)
                            : tileColor(t, pxx, py);
                    int argb = (c[3] << 24) | (c[0] << 16) | (c[1] << 8) | c[2];
                    for (int sy = 0; sy < scale; sy++) {
                        for (int sx = 0; sx < scale; sx++) {
                            img.setRGB((col * TILE + pxx) * scale + sx,
                                       (row * TILE + (TILE - 1 - py)) * scale + sy, argb);
                        }
                    }
                }
            }
        }
        javax.imageio.ImageIO.write(img, "png", new java.io.File(path));
    }

    // ---- Pixel painting ------------------------------------------------------

    private static int hash(int x, int y, int t) {
        int h = x * 374761393 + y * 668265263 + t * 974634721;
        h = (h ^ (h >>> 13)) * 1274126177;
        return h ^ (h >>> 16);
    }

    /** Deterministic pseudo-random int in [0, bound). */
    private static int rnd(int x, int y, int t, int bound) {
        return Math.floorMod(hash(x, y, t), bound);
    }

    /** Smooth (bilinear-interpolated) value noise in [0,1] on a lattice of
     *  the given cell size - used for the blobby stone-like patterns. */
    private static float smooth(int x, int y, int t, int cell) {
        int gx = Math.floorDiv(x, cell), gy = Math.floorDiv(y, cell);
        float fx = (x % cell) / (float) cell, fy = (y % cell) / (float) cell;
        if (x < 0) { gx--; fx += 1; }
        if (y < 0) { gy--; fy += 1; }
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        float a = rnd(gx, gy, t, 1000) / 1000f;
        float b = rnd(gx + 1, gy, t, 1000) / 1000f;
        float c = rnd(gx, gy + 1, t, 1000) / 1000f;
        float d = rnd(gx + 1, gy + 1, t, 1000) / 1000f;
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    private static void put(ByteBuffer px, int ax, int ay, int r, int g, int b, int a) {
        int i = (ay * SIZE + ax) * 4;
        px.put(i, (byte) clamp255(r));
        px.put(i + 1, (byte) clamp255(g));
        px.put(i + 2, (byte) clamp255(b));
        px.put(i + 3, (byte) clamp255(a));
    }

    private void paint(ByteBuffer px) {
        for (int t = 0; t < TILE_COUNT; t++) {
            int col = t % GRID, row = t / GRID;
            for (int py = 0; py < TILE; py++) {
                for (int pxx = 0; pxx < TILE; pxx++) {
                    int[] c = tileColor(t, pxx, py);
                    put(px, col * TILE + pxx, row * TILE + py, c[0], c[1], c[2], c[3]);
                }
            }
        }
    }

    // ---- Shared palette helpers ------------------------------------------------

    /** Dirt pixel (also used under grass/snow side caps).
     *  Quality: 2-scale mottling (large soft patches + fine grain) with
     *  lit/shaded pebbles so the surface reads chunky up close. */
    private static int[] dirtPx(int px, int py, int t) {
        int n = rnd(px, py, t, 21) - 10;
        int patch = (int) (smooth(px, py, t + 33, 6) * 22) - 11;   // large clumps
        int r = rnd(px, py, t + 7, 100);
        if (r < 10) {                                          // dark clod
            return new int[] {104 + n + patch / 2, 72 + n + patch / 2, 48 + n / 2, 255};
        }
        if (r < 18) {                                          // pebble: lit top, shaded bottom
            boolean lit = rnd(px, py + 1, t + 12, 100) >= 50;
            int v = lit ? 14 : -12;
            return new int[] {156 + v + n + patch, 118 + v + n + patch, 82 + v + n / 2, 255};
        }
        return new int[] {134 + n + patch, 96 + n + patch, 66 + n / 2 + patch / 2, 255};
    }

    /** Grass top: vanilla-leaning hue with big soft meadow patches, fine
     *  grain, and sparse lighter blades that break the flat look. */
    private static int[] grassPx(int px, int py, int t) {
        int n = rnd(px, py, t, 21) - 10;
        int s = (int) (smooth(px, py, t + 13, 4) * 18) - 9;       // blade-scale detail
        int p = (int) (smooth(px, py, t + 27, 7) * 26) - 13;      // meadow patches
        int blade = rnd(px, py, t + 31, 100);
        if (blade < 9) n += 18;                    // bright sunlit blades
        else if (blade > 93) n -= 14;              // deep shadow tufts
        return new int[] {104 + n + s / 2 + p / 3, 170 + n + s + p, 62 + (n + s) / 3 + p / 4, 255};
    }

    private static int[] snowPx(int px, int py, int t) {
        int n = rnd(px, py, t, 13) - 6;
        if (rnd(px, py, t + 5, 100) < 8) n -= 12;
        return new int[] {240 + n, 244 + n, 250 + n, 255};
    }

    /** Oak plank pixel with board seams, grain and per-board tone (py=0 bottom). */
    private static int[] plankPx(int px, int py, int t) {
        int board = py / 4;
        boolean seam = (py % 4 == 0) || ((px + board * 5) % 16 == 0);
        int grain = (int) (smooth(px, py * 3, t + board * 7, 3) * 20) - 10;
        int n = rnd(px, py, t, 13) - 6;
        if (seam) return new int[] {108 + n, 82 + n, 46 + n, 255};
        // every board gets its own slight tone so the wall does not look flat
        int boardTone = ((board * 37) % 11) - 5;
        return new int[] {170 + grain + boardTone + n / 2,
                136 + grain + boardTone + n / 2,
                80 + (grain + boardTone + n) / 2, 255};
    }

    private static int[] stonePx(int px, int py, int t) {
        int blob = (int) (smooth(px, py, t, 5) * 26) - 13;
        int mid = (int) (smooth(px, py, t + 41, 9) * 16) - 8;    // mid-scale patches
        int n = rnd(px, py, t, 11) - 5;
        if (rnd(px, py, t + 11, 100) < 7) n -= 12;       // small dark pits
        // hairline cracks: a few deterministic diagonal streaks of darker stone
        int crackBit = (px * 3 + py * 5 + (px * px) / 7) % 53;
        int crack = crackBit < 2 ? -20 : 0;
        int v = 126 + blob + mid + n + crack;
        return new int[] {v, v, v + 2, 255};
    }

    // ---- Voronoi cobblestone ----------------------------------------------------
    // 8 deterministic stone seeds per tile; mortar in the gaps between cells.
    private static final int[][] COBBLE_SEEDS = {
            {2, 2}, {9, 1}, {14, 4}, {5, 7}, {12, 8}, {1, 11}, {8, 13}, {13, 13}, {4, 12}, {10, 5}};

    private static int[] cobblePx(int px, int py, int t) {
        int best = -1, second = -1;
        float d1 = 1e9f, d2 = 1e9f;
        for (int s = 0; s < COBBLE_SEEDS.length; s++) {
            int[] c = COBBLE_SEEDS[s];
            // wrap around edges so cobble tiles seamlessly
            for (int ox = -16; ox <= 16; ox += 16) {
                for (int oy = -16; oy <= 16; oy += 16) {
                    float dx = px - (c[0] + ox), dy = py - (c[1] + oy);
                    float d = dx * dx + dy * dy;
                    if (d < d1) { d2 = d1; second = best; d1 = d; best = s; }
                    else if (d < d2) { d2 = d; }
                }
            }
        }
        float edgeGap = (float) Math.sqrt(d2) - (float) Math.sqrt(d1);
        int n = rnd(px, py, t, 11) - 5;
        if (edgeGap < 1.15f) {                            // mortar between stones
            return new int[] {72 + n, 72 + n, 74 + n, 255};
        }
        int base = 112 + (best % 5) * 8;                  // per-stone brightness
        int[] seed = COBBLE_SEEDS[best];
        // directional top-left highlight inside each stone: lit band along
        // the up-left rim of the Voronoi cell, shaded along the down-right rim
        float dxs = px - seed[0], dys = py - seed[1];
        float toLight = dxs * -0.7f + dys * -0.7f;        // toward up-left corner
        int hl = 0;
        if (edgeGap < 3.2f) hl = toLight < 0 ? 14 : (toLight > 0 ? -9 : 0);
        return new int[] {base + hl + n, base + hl + n, base + hl + n + 2, 255};
    }

    /** Oak bark (log side): strong vertical ridges with knots and cuts. */
    private static int[] barkPx(int px, int py, int t) {
        int col = rnd(px, 0, t + 3, 100);
        int ridge = col < 30 ? -24 : (col < 50 ? -12 : (col < 80 ? 0 : 12));
        int n = rnd(px, py, t, 13) - 6;
        int knot = (rnd(px / 3, py / 4, t + 9, 100) < 8) ? -20 : 0;
        // occasional horizontal branch cut (a dark dash across the ridges)
        boolean cut = py % 7 == 4 && (px + py * 3) % 16 < 4;
        int cutV = cut ? -18 : 0;
        int v = ridge + n + knot + cutV;
        return new int[] {114 + v, 90 + v, 54 + v / 2, 255};
    }

    /** Ore mineral cluster mask (shared by coal/iron): two blobs per tile. */
    private static boolean orePx(int px, int py, int t) {
        float d1 = (float) Math.hypot(px - 4.5, py - 4.5);
        float d2 = (float) Math.hypot(px - 11, py - 9.5);
        float d3 = (float) Math.hypot(px - 11.5, py - 3);
        float d4 = (float) Math.hypot(px - 4, py - 12.5);
        return d1 < 2.7 || d2 < 2.9 || d3 < 1.7 || d4 < 1.8;
    }

    // ---- Content-expansion painter helpers ------------------------------------

    /** Colored ore blobs over the shared stone body, with a bright top-left
     *  glint and a dark rim below so the minerals read as chunky gems. */
    private static int[] coloredOrePx(int px, int py, int t, int[] bright, int[] dark) {
        if (orePx(px, py, t + 17) && rnd(px, py, t + 9, 100) < 80) {
            int n = rnd(px, py, t, 21) - 10;
            boolean glint = rnd(px - 1, py + 1, t + 15, 100) >= 92;
            boolean shadow = rnd(px, py - 1, t + 12, 100) >= 80;
            int[] c = glint ? new int[] {
                    Math.min(255, bright[0] + 40),
                    Math.min(255, bright[1] + 40),
                    Math.min(255, bright[2] + 40)}
                    : shadow ? dark : bright;
            return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
        }
        return stonePx(px, py, t);
    }

    /** Beveled mineral block: 2x2 studded squares like the classic gem blocks. */
    private static int[] gemBlockPx(int px, int py, int t, int[] mid, int[] light, int[] dark) {
        int n = rnd(px, py, t, 13) - 6;
        if (px == 0 || py == 0 || px == 15 || py == 15) {
            return new int[] {dark[0] + n, dark[1] + n, dark[2] + n, 255};
        }
        int gx = px % 8, gy = py % 8;
        if (gx == 7 || gy == 7) {
            return new int[] {dark[0] + n / 2, dark[1] + n / 2, dark[2] + n / 2, 255};
        }
        int[] c = (gx == 0 || gy == 0) ? light : mid;
        return new int[] {c[0] + n / 2, c[1] + n / 2, c[2] + n / 2, 255};
    }

    /** Fuzzy wool in any dye color. */
    private static int[] woolPx(int px, int py, int t, int r0, int g0, int b0) {
        int n = rnd(px, py, t, 17) - 8;
        int f = (int) (smooth(px, py, t + 3, 3) * 10) - 5;
        return new int[] {r0 + n + f, g0 + n + f, b0 + n + f, 255};
    }

    /** Pale birch bark with dark horizontal dashes. */
    private static int[] birchBarkPx(int px, int py, int t) {
        int n = rnd(px, py, t, 13) - 6;
        boolean dash = (py % 7 == 2 && (px + py * 3) % 7 < 3)
                     || (py % 11 == 5 && (px * 5 + py) % 9 < 2);
        if (dash) return new int[] {54 + n, 56 + n, 54 + n, 255};
        return new int[] {214 + n, 214 + n, 206 + n, 255};
    }

    /** Birch log end face: pale rings with a thin bark border. */
    private static int[] birchTopPx(int px, int py, int t) {
        if (px == 0 || px == 15 || py == 0 || py == 15) return birchBarkPx(px, py, t + 21);
        double d = Math.hypot(px - 7.5, py - 7.5);
        boolean ring = ((int) d) % 2 == 0;
        int n = rnd(px, py, t, 11) - 5;
        return ring ? new int[] {208 + n, 190 + n, 150 + n, 255}
                    : new int[] {178 + n, 158 + n, 118 + n, 255};
    }

    /** Dark spruce bark with strong vertical ridges. */
    private static int[] spruceBarkPx(int px, int py, int t) {
        int col = rnd(px, 0, t + 3, 100);
        int ridge = col < 30 ? -18 : (col < 60 ? 0 : 14);
        int n = rnd(px, py, t, 13) - 6;
        return new int[] {84 + ridge + n, 60 + ridge + n, 38 + (ridge + n) / 2, 255};
    }

    /** Log end face in any wood color (light ring / dark ring, bark border). */
    private static int[] logTopVariantPx(int px, int py, int t, int[] lightRing, int[] darkRing, int barkTile) {
        if (px == 0 || px == 15 || py == 0 || py == 15) return barkPx(px, py, barkTile);
        double d = Math.hypot(px - 7.5, py - 7.5);
        boolean ring = ((int) d) % 2 == 0;
        int n = rnd(px, py, t, 11) - 5;
        int[] c = ring ? lightRing : darkRing;
        return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
    }

    /** Planks in any wood tone (board seams + grain kept). */
    private static int[] plankVariantPx(int px, int py, int t, int[] face, int[] seam) {
        int board = py / 4;
        boolean seamRow = (py % 4 == 0) || ((px + board * 5) % 16 == 0);
        int grain = (int) (smooth(px, py * 3, t + board * 7, 3) * 18) - 9;
        int n = rnd(px, py, t, 13) - 6;
        if (seamRow) return new int[] {seam[0] + n, seam[1] + n, seam[2] + n, 255};
        return new int[] {face[0] + grain + n / 2, face[1] + grain + n / 2, face[2] + (grain + n) / 2, 255};
    }

    /** Leaves in any foliage hue, keeping the clustered transparent holes. */
    private static int[] leavesVariantPx(int px, int py, int t, int[] bright, int[] dark) {
        float gap = smooth(px, py, t + 2, 3);
        if (gap > 0.72 && rnd(px, py, t + 4, 100) < 72) return new int[] {0, 0, 0, 0};
        int n = rnd(px, py, t, 29) - 14;
        boolean hi = rnd(px, py, t + 19, 100) < 12;
        int[] c = hi ? bright : dark;
        return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
    }

    // ---- Item sprite maps (row 0 = top of the sprite) ---------------------------
    // Palette letters:
    //   M = material, L = material light, m = material dark
    //   H = handle, h = handle dark, S = bowstring, W = white feather,
    //   w = grey feather, F = arrowhead flint, f = flint dark, T = tip light

    private static final Map<Character, int[]> WOOD_PAL = new HashMap<>();
    private static final Map<Character, int[]> STONE_PAL = new HashMap<>();
    private static final Map<Character, int[]> IRON_PAL = new HashMap<>();
    private static final Map<Character, int[]> GOLD_PAL = new HashMap<>();
    private static final Map<Character, int[]> DIAMOND_PAL = new HashMap<>();
    private static final Map<Character, int[]> NEUTRAL_PAL = new HashMap<>();

    static {
        WOOD_PAL.put('M', new int[] {160, 124, 74});
        WOOD_PAL.put('L', new int[] {190, 152, 96});
        WOOD_PAL.put('m', new int[] {116, 88, 52});
        WOOD_PAL.put('H', new int[] {134, 102, 58});
        WOOD_PAL.put('h', new int[] {96, 72, 40});
        STONE_PAL.put('M', new int[] {126, 126, 128});
        STONE_PAL.put('L', new int[] {152, 152, 154});
        STONE_PAL.put('m', new int[] {92, 92, 94});
        STONE_PAL.put('H', new int[] {134, 102, 58});
        STONE_PAL.put('h', new int[] {96, 72, 40});
        IRON_PAL.put('M', new int[] {216, 216, 218});
        IRON_PAL.put('L', new int[] {242, 242, 244});
        IRON_PAL.put('m', new int[] {156, 156, 162});
        IRON_PAL.put('H', new int[] {134, 102, 58});
        IRON_PAL.put('h', new int[] {96, 72, 40});
        GOLD_PAL.put('M', new int[] {248, 218, 74});
        GOLD_PAL.put('L', new int[] {255, 240, 148});
        GOLD_PAL.put('m', new int[] {190, 148, 34});
        GOLD_PAL.put('H', new int[] {134, 102, 58});
        GOLD_PAL.put('h', new int[] {96, 72, 40});
        DIAMOND_PAL.put('M', new int[] {96, 224, 212});
        DIAMOND_PAL.put('L', new int[] {168, 244, 236});
        DIAMOND_PAL.put('m', new int[] {40, 148, 148});
        DIAMOND_PAL.put('H', new int[] {134, 102, 58});
        DIAMOND_PAL.put('h', new int[] {96, 72, 40});
        NEUTRAL_PAL.put('H', new int[] {134, 102, 58});
        NEUTRAL_PAL.put('h', new int[] {96, 72, 40});
        NEUTRAL_PAL.put('S', new int[] {228, 228, 232});
        NEUTRAL_PAL.put('W', new int[] {240, 240, 240});
        NEUTRAL_PAL.put('w', new int[] {200, 200, 205});
        NEUTRAL_PAL.put('F', new int[] {130, 130, 132});
        NEUTRAL_PAL.put('f', new int[] {88, 88, 90});
        NEUTRAL_PAL.put('T', new int[] {250, 250, 250});
    }

    // ---- Procedural tool sprites ------------------------------------------------
    // Tool sprites are drawn as line/ellipse art on a 16x16 char canvas
    // (grid row 0 = visual top), then auto-shaded: empty above-left makes a
    // light edge, empty below-right makes a dark edge. This keeps the head
    // and the handle connected and gives the classic beveled pixel look.
    private static final int SHAPE_PICK = 0, SHAPE_AXE = 1, SHAPE_SHOVEL = 2,
            SHAPE_HOE = 3, SHAPE_SWORD = 4;

    private static void plot(char[][] cv, int x, int y, char ch) {
        if (x >= 0 && x < 16 && y >= 0 && y < 16) cv[y][x] = ch;
    }

    /** Bresenham line plus a parallel echo at (ox, oy) for thickness. */
    private static void pl(char[][] cv, int x0, int y0, int x1, int y1, char ch, int ox, int oy) {
        int dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
        int dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        while (true) {
            plot(cv, x0, y0, ch);
            plot(cv, x0 + ox, y0 + oy, ch);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    private static void fillEllipse(char[][] cv, float cx, float cy, float rx, float ry, char ch) {
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                float nx = (x - cx) / rx, ny = (y - cy) / ry;
                if (nx * nx + ny * ny <= 1f) plot(cv, x, y, ch);
            }
        }
    }

    /** Auto bevel: light top-left edges, dark bottom-right edges. */
    private static void shadePass(char[][] cv) {
        char[][] orig = new char[16][];
        for (int y = 0; y < 16; y++) orig[y] = cv[y].clone();
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                if (orig[y][x] != 'M') continue;
                boolean aboveEmpty = y == 0 || orig[y - 1][x] == '.';
                boolean leftEmpty  = x == 0 || orig[y][x - 1] == '.';
                boolean belowEmpty = y == 15 || orig[y + 1][x] == '.';
                boolean rightEmpty = x == 15 || orig[y][x + 1] == '.';
                if (aboveEmpty && leftEmpty) cv[y][x] = 'L';
                else if (belowEmpty || rightEmpty) cv[y][x] = 'm';
            }
        }
    }

    private static char[][] buildToolCanvas(int shape) {
        char[][] cv = new char[16][16];
        for (int y = 0; y < 16; y++) java.util.Arrays.fill(cv[y], '.');
        switch (shape) {
            case SHAPE_PICK -> {
                // head arc: left tip curls down, apex across the top, right
                // tip descends; handle reaches up to the arc underside
                pl(cv, 3, 5, 3, 3, 'M', 0, 1);
                pl(cv, 3, 3, 5, 1, 'M', 0, 1);
                pl(cv, 5, 1, 9, 0, 'M', 0, 1);
                pl(cv, 9, 0, 12, 2, 'M', 0, 1);
                pl(cv, 12, 2, 14, 5, 'M', 0, 1);
                pl(cv, 14, 5, 14, 6, 'M', 0, 1);
                pl(cv, 3, 13, 11, 3, 'H', 1, 0);
            }
            case SHAPE_AXE -> {
                fillEllipse(cv, 6f, 2.6f, 3.8f, 3.4f, 'M');
                fillEllipse(cv, 5f, 2f, 2f, 2f, 'M');
                pl(cv, 6, 5, 9, 6, 'M', 0, 1);
                pl(cv, 3, 13, 9, 6, 'H', 1, 0);
            }
            case SHAPE_SHOVEL -> {
                fillEllipse(cv, 9.5f, 2.5f, 2.8f, 3.4f, 'M');
                pl(cv, 3, 13, 9, 6, 'H', 1, 0);
            }
            case SHAPE_HOE -> {
                pl(cv, 4, 2, 10, 2, 'M', 0, 1);      // top bar
                pl(cv, 3, 13, 10, 4, 'H', 1, 0);     // handle meets the bar end
            }
            case SHAPE_SWORD -> {
                pl(cv, 5, 9, 14, 0, 'M', 0, -1);     // blade (2px)
                pl(cv, 3, 7, 7, 11, 'h', 0, 0);      // crossguard
                pl(cv, 1, 13, 4, 10, 'H', 1, 0);     // grip
            }
        }
        shadePass(cv);
        return cv;
    }

    private static final char[][][] TOOL_CANVAS = new char[5][][];

    static {
        for (int i = 0; i < 5; i++) TOOL_CANVAS[i] = buildToolCanvas(i);
    }

    private static int toolShape(int tile) {
        return switch (tile) {
            case T_WOOD_PICKAXE, T_STONE_PICKAXE, T_IRON_PICKAXE,
                 T_GOLD_PICKAXE, T_DIAMOND_PICKAXE -> SHAPE_PICK;
            case T_WOOD_AXE, T_STONE_AXE, T_IRON_AXE,
                 T_GOLD_AXE, T_DIAMOND_AXE -> SHAPE_AXE;
            case T_WOOD_SHOVEL, T_STONE_SHOVEL, T_IRON_SHOVEL,
                 T_GOLD_SHOVEL, T_DIAMOND_SHOVEL -> SHAPE_SHOVEL;
            case T_WOOD_HOE, T_STONE_HOE, T_IRON_HOE,
                 T_GOLD_HOE, T_DIAMOND_HOE -> SHAPE_HOE;
            case T_WOOD_SWORD, T_STONE_SWORD, T_IRON_SWORD,
                 T_GOLD_SWORD, T_DIAMOND_SWORD -> SHAPE_SWORD;
            default -> -1;
        };
    }

    private static int[] canvasPx(char[][] cv, Map<Character, int[]> pal,
                                  int tile, int px, int py) {
        int row = 15 - py;                    // canvas row 0 = visual top
        char ch = cv[row][px];
        if (ch == '.') return new int[] {0, 0, 0, 0};
        int[] c = pal.get(ch);
        if (c == null) return new int[] {0, 0, 0, 0};
        int n = rnd(px, py, tile, 13) - 6;
        return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
    }

    private static final String[] MAP_STICK = {
        "................",
        "..........hh....",
        ".........hHh....",
        "........hHh.....",
        ".......hHh......",
        "......hHh.......",
        ".....hHh........",
        "....hHh.........",
        "...hHh..........",
        "..hHh...........",
        ".hHh............",
        ".hh.............",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_BOW = {
        "................",
        "......hh........",
        ".....h..S.......",
        "....h....S......",
        "...h......S.....",
        "...h.......S....",
        "..h........S....",
        "..h.........S...",
        "..h.........S...",
        "..h........S....",
        "...h......S.....",
        "...h.....S......",
        "....h...S.......",
        ".....h.S........",
        "......hh........",
        "................"
    };

    /** Bow pulling stages: the limbs bend further and the string is drawn. */
    private static final String[] MAP_BOW_PULL_0 = {
        "................",
        ".....hh.........",
        "....h...S.......",
        "....h....S......",
        "...h......S.....",
        "...h.......S....",
        "..h........S....",
        "..h........S....",
        "..h........S....",
        "..h........S....",
        "...h......S.....",
        "...h.....S......",
        "....h...S.......",
        ".....h.S........",
        "......hh........",
        "................"
    };

    private static final String[] MAP_BOW_PULL_1 = {
        "................",
        "....hh..........",
        "...h....S.......",
        "...h.....S......",
        "..h.......S.....",
        "..h.......S.....",
        ".h.........S....",
        ".h.........S....",
        ".h.........S....",
        ".h.........S....",
        "..h.......S.....",
        "..h......S......",
        "...h...S........",
        "....h.S.........",
        ".....hh.........",
        "................"
    };

    private static final String[] MAP_BOW_PULL_2 = {
        "................",
        "...hh...........",
        "..h....S........",
        ".h.....S........",
        ".h......S.......",
        "h........S......",
        "h.........S.....",
        "h.........S.....",
        "h.........S.....",
        "h........S......",
        ".h......S.......",
        ".h.....S........",
        "..h...S.........",
        "...h.S..........",
        "....hh..........",
        "................"
    };

    private static final String[] MAP_ARROW = {
        "................",
        ".............FF.",
        "............fTF.",
        "...........fTf..",
        "..........hTf...",
        ".........hHf....",
        "........hH......",
        ".......hH.......",
        "......hH........",
        ".....hH..W......",
        "....hH..W.W.....",
        "...hH..W..W.....",
        "..hH..W.W.W.....",
        ".hH..W..W.W.....",
        ".h..W...W.......",
        "................"
    };


    // ---- Runtime accessors used by the particle / debug paths -----------------

    /** Texture id of the most recently constructed atlas (single-atlas game):
     *  lets auxiliary renderers (particles) bind the atlas without a reference. */
    private static int activeTextureId = 0;

    /** GL texture id of the live atlas (0 before the first TextureAtlas exists). */
    public static int activeTextureId() {
        return activeTextureId;
    }

    /**
     * Debug/selftest accessor: the 16x16 tile as BAKED, as ARGB ints.
     * Row 0 of the returned array is the TOP row of the tile, i.e. exactly
     * the row order in overrides.png / the source texture pack png (tile
     * row 0 == source row 0, see scripts/rebake_assets.py --verify). For
     * tiles without a pack override this is the procedural painter output
     * in the same top-down order (dumpPng / in-game orientation).
     * Returns null for out-of-range tiles.
     */
    public static int[] debugTilePixels(int tile) {
        if (tile < 0 || tile >= TILE_COUNT) return null;
        int[] out = new int[TILE * TILE];
        for (int r = 0; r < TILE; r++) {           // r = 0 is the TOP row
            int py = TILE - 1 - r;                 // painter py = 0 at the BOTTOM
            for (int x = 0; x < TILE; x++) {
                int[] c = tileColor(tile, x, py);
                out[r * TILE + x] = (c[3] << 24) | (c[0] << 16) | (c[1] << 8) | c[2];
            }
        }
        return out;
    }

    private static Map<Character, int[]> tierPalette(int tile) {
        return switch (tile) {
            case T_WOOD_PICKAXE, T_WOOD_AXE, T_WOOD_SHOVEL, T_WOOD_HOE, T_WOOD_SWORD -> WOOD_PAL;
            case T_STONE_PICKAXE, T_STONE_AXE, T_STONE_SHOVEL, T_STONE_HOE, T_STONE_SWORD -> STONE_PAL;
            case T_IRON_PICKAXE, T_IRON_AXE, T_IRON_SHOVEL, T_IRON_HOE, T_IRON_SWORD -> IRON_PAL;
            case T_GOLD_PICKAXE, T_GOLD_AXE, T_GOLD_SHOVEL, T_GOLD_HOE, T_GOLD_SWORD -> GOLD_PAL;
            case T_DIAMOND_PICKAXE, T_DIAMOND_AXE, T_DIAMOND_SHOVEL, T_DIAMOND_HOE, T_DIAMOND_SWORD -> DIAMOND_PAL;
            case T_BOW, T_BOW_PULL_0, T_BOW_PULL_1, T_BOW_PULL_2, T_ARROW, T_STICK,
                 T_COAL, T_GOLD_INGOT, T_DIAMOND_GEM, T_EMERALD_GEM, T_REDSTONE_DUST,
                 T_LAPIS, T_FLINT, T_CLAY_BALL, T_BRICK_ITEM, T_PAPER, T_BOOK,
                 T_STRING, T_BONE, T_FEATHER, T_LEATHER, T_GUNPOWDER, T_WHEAT,
                 T_SEEDS, T_PORKCHOP, T_PORKCHOP_COOK, T_MUTTON, T_MUTTON_COOK,
                 T_BEEF, T_STEAK, T_CHICKEN, T_CHICKEN_COOK, T_CARROT, T_POTATO,
                 T_POTATO_BAKED, T_MELON_SLICE, T_GOLDEN_APPLE, T_COOKIE,
                 T_ROTTEN_FLESH, T_DANDELION, T_RED_MUSHROOM, T_BROWN_MUSHROOM,
                 T_SAPLING, T_DEAD_BUSH -> NEUTRAL_PAL;
            default -> null;
        };
    }

    private static int[] mapPx(String[] map, Map<Character, int[]> pal,
                               int tile, int px, int py, int shadeSeed) {
        int row = 15 - py;                    // map row 0 = visual top
        if (row < 0 || row > 15) return new int[] {0, 0, 0, 0};
        char ch = map[row].charAt(px);
        if (ch == '.') return new int[] {0, 0, 0, 0};
        int[] c = pal.get(ch);
        if (c == null) return new int[] {0, 0, 0, 0};
        int n = rnd(px, py, tile, 15) - 7 + shadeSeed;
        return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
    }

    // ---- Sheet overrides (hand-painted texture pack shipped as a PNG) -------

    /** [tile][py][px*4..] RGBA, py = 0 at the BOTTOM (pre-flipped from the
     *  PNG's top-down rows). null rows fall back to the procedural painter. */
    private static final int[][][] OVERRIDES = loadOverrides();

    private static int[][][] loadOverrides() {
        try (java.io.InputStream in = TextureAtlas.class.getResourceAsStream("/textures/overrides.png")) {
            if (in == null) {
                System.out.println("[atlas] no overrides.png - all textures procedural");
                return null;
            }
            byte[] png = in.readAllBytes();
            java.nio.ByteBuffer buf = MemoryUtil.memAlloc(png.length);
            buf.put(png).flip();
            int[] w = new int[1], h = new int[1], ch = new int[1];
            java.nio.ByteBuffer img = org.lwjgl.stb.STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
            MemoryUtil.memFree(buf);
            if (img == null) {
                System.out.println("[atlas] overrides.png unreadable: "
                        + org.lwjgl.stb.STBImage.stbi_failure_reason());
                return null;
            }
            int[][][] out = new int[TILE_COUNT][][];
            int loaded = 0;
            for (int t = 0; t < TILE_COUNT; t++) {
                int col = t % GRID, row = t / GRID;
                int[][] rows = new int[TILE][TILE * 4];
                boolean any = false;
                for (int y = 0; y < TILE; y++) {
                    int py = TILE - 1 - y;                 // PNG row 0 = tile TOP
                    int base = ((row * TILE + y) * w[0] + col * TILE) * 4;
                    for (int i = 0; i < TILE * 4; i++) {
                        int v = img.get(base + i) & 0xFF;
                        rows[py][i] = v;
                        if (i % 4 == 3 && v > 0) any = true;
                    }
                }
                if (any) { out[t] = rows; loaded++; }
            }
            org.lwjgl.stb.STBImage.stbi_image_free(img);
            System.out.println("[atlas] " + loaded + " tiles loaded from the texture pack");
            return out;
        } catch (Exception e) {
            System.out.println("[atlas] overrides.png load failed: " + e);
            return null;
        }
    }

    private static int[] overridePx(int t, int px, int py) {
        int[][] rows = OVERRIDES[t];
        if (rows == null) return null;
        int i = px * 4;
        return new int[] { rows[py][i], rows[py][i + 1], rows[py][i + 2], rows[py][i + 3] };
    }

    /** Returns {r, g, b, a} for a pixel of tile t at (px, py), py = 0 at the bottom. */
    private static int[] tileColor(int t, int px, int py) {
        if (OVERRIDES != null) {
            int[] ovr = overridePx(t, px, py);
            if (ovr != null) {
                if (t == T_WATER) return animatedWaterPx(waterTinted(ovr), px, py);
                if (t == T_LAVA) return animatedLavaPx(ovr, px, py);
                return ovr;
            }
        }
        if (t >= T_MOB_PIG_BODY && t <= T_MOB_LAST) return mobPx(t, px, py);
        switch (t) {
            case T_GRASS_TOP: return grassPx(px, py, t);
            case T_GRASS_SIDE: {
                // dirt with a jagged grass cap, hanging blades and a soft
                // shadow row under the cap so the top reads 3D
                int edge = 12 + rnd(px, 0, t, 3);
                if (py >= edge) return grassPx(px, py, t);
                if (py == edge - 1 && rnd(px, 1, t + 5, 100) < 45) return grassPx(px, py, t);
                if (py == edge - 2 && rnd(px, 2, t + 9, 100) < 18) return grassPx(px, py, t);
                int[] c = dirtPx(px, py, t);
                if (py >= edge - 3) {                       // shadow under the cap
                    return new int[] {c[0] - 16, c[1] - 14, c[2] - 10, 255};
                }
                return c;
            }
            case T_DIRT: return dirtPx(px, py, t);
            case T_STONE: return stonePx(px, py, t);
            case T_COBBLE: return cobblePx(px, py, t);
            case T_SAND: {
                // wind ripples + speckled grain (classic desert floor)
                int n = rnd(px, py, t, 19) - 9;
                int ripple = (int) (Math.sin(px * 0.72 + py * 1.05 + (px * px + py) * 0.021) * 9);
                int band = (int) (smooth(px, py, t + 3, 6) * 10) - 5;
                int speck = rnd(px, py, t + 23, 100) < 8 ? -14 : 0;
                return new int[] {223 + n + band / 2 + speck, 210 + n + band / 2 + ripple / 2 + speck,
                        162 + n + band + ripple + speck, 255};
            }
            case T_LOG_SIDE: return barkPx(px, py, t);
            case T_LOG_TOP: {
                if (px == 0 || px == 15 || py == 0 || py == 15) return barkPx(px, py, t + 21);
                double d = Math.hypot(px - 7.5, py - 7.5);
                boolean ring = ((int) d) % 2 == 0;
                int n = rnd(px, py, t, 11) - 5;
                return ring ? new int[] {180 + n, 146 + n, 94 + n, 255}
                            : new int[] {146 + n, 116 + n, 70 + n, 255};
            }
            case T_LEAVES: {
                // clustered transparent holes + deep two-tone foliage clusters
                // (classic "fancy" look with real depth between the clumps)
                float gap = smooth(px, py, t + 2, 3);
                if (gap > 0.72 && rnd(px, py, t + 4, 100) < 72) return new int[] {0, 0, 0, 0};
                int n = rnd(px, py, t, 29) - 14;
                int cluster = (int) (smooth(px, py, t + 44, 5) * 30) - 15;
                int hi = rnd(px, py, t + 19, 100) < 14 ? 22 : 0;
                return new int[] {50 + n + cluster / 3, 116 + n + cluster + hi,
                        40 + n / 2 + cluster / 2 + hi / 3, 255};
            }
            case T_PLANKS: return plankPx(px, py, t);
            case T_GLASS: {
                boolean border = px == 0 || px == 15 || py == 0 || py == 15;
                if (border) {
                    // slightly darker corner pixels, classic pane frame
                    int n = (px == 0 || px == 15) && (py == 0 || py == 15) ? -26 : 0;
                    return new int[] {216 + n, 234 + n, 242 + n, 255};
                }
                // a few subtle diagonal highlight pixels near the top-left
                if ((px == 3 && py == 12) || (px == 4 && py == 11) || (px == 5 && py == 10))
                    return new int[] {240, 249, 253, 210};
                if ((px == 5 && py == 13) || (px == 6 && py == 12))
                    return new int[] {230, 242, 249, 130};
                return new int[] {0, 0, 0, 0};                    // see-through
            }
            case T_WATER: {
                // Smooth uniform classic blue with a very subtle TILEABLE
                // wave train (see waterWave): the old painter mixed
                // non-periodic frequencies with fixed-position crest bands
                // and sparkle dashes, which repeat once per block on the
                // fract()-tiled surface - the "repeating pattern" artifact.
                float w = waterWave(px, py, animPhase) * 2.2f;
                int n = rnd(px, py, t, 11) - 5;
                int wave = Math.round(w);
                return new int[] {30 + n + wave / 2, 84 + n + wave,
                        225 + n + wave / 2, 219};
            }
            case T_LAVA: {
                // animated lava: slow churn between bright hot spots and dark crust
                double v = Math.sin(px * 0.55 + animPhase * 0.35)
                        + Math.sin(py * 0.72 - animPhase * 0.27)
                        + Math.sin((px + py) * 0.4 + animPhase * 0.5);
                int n = rnd(px, py, t, 21) - 10;
                if (v < -1.05) return new int[] {96 + n, 32 + n / 2, 12, 255};       // crust
                int glow = (int) (v * 24);
                return new int[] {244 - n, 100 + glow / 2 + n / 2, 16 + n / 3, 255}; // hot
            }
            case T_CACTUS_SIDE: {
                int n = rnd(px, py, t, 15) - 7;
                boolean rib = px % 4 == 0;
                boolean spine = rib && py % 5 == 2;
                if (spine) return new int[] {214 + n, 220 + n, 200, 255};
                if (rib) return new int[] {26 + n / 2, 96 + n / 2, 30 + n / 2, 255};
                return new int[] {48 + n, 130 + n, 46 + n / 2, 255};
            }
            case T_CACTUS_TOP: {
                int n = rnd(px, py, t, 15) - 7;
                boolean border = px < 2 || px > 13 || py < 2 || py > 13;
                if (border) return new int[] {30 + n / 2, 100 + n / 2, 34 + n / 2, 255};
                return new int[] {66 + n, 152 + n, 60 + n / 2, 255};
            }
            case T_SANDSTONE: {
                int n = rnd(px, py, t, 13) - 6;
                boolean band = py % 8 == 0 || py % 8 == 1;
                boolean chisel = (px * 3 + py * 7) % 23 == 0;
                if (band) return new int[] {214 + n, 196 + n, 156 + n, 255};
                if (chisel) return new int[] {196 + n, 176 + n, 134 + n, 255};
                return new int[] {226 + n, 212 + n, 170 + n, 255};
            }
            case T_BRICK: {
                int rowBrick = py / 4;
                int offset = (rowBrick % 2) * 4;
                boolean mortar = (py % 4 == 3) || ((px + offset) % 8 == 0);
                int n = rnd(px, py, t, 17) - 8;
                if (mortar) return new int[] {182 + n, 174 + n, 166 + n, 255};
                return new int[] {150 + n, 72 + n, 56 + n, 255};
            }
            case T_BEDROCK: {
                int n = rnd(px / 2, py / 2, t, 71) - 35;
                int fine = rnd(px, py, t, 13) - 6;
                return new int[] {66 + n + fine, 66 + n + fine, 68 + n + fine, 255};
            }
            case T_COAL_ORE: {
                if (orePx(px, py, t) && rnd(px, py, t + 3, 100) < 80) {
                    int v = 24 + rnd(px, py, t + 5, 26);
                    int shine = rnd(px, py, t + 6, 100) < 18 ? 44 : 0;
                    return new int[] {v + shine, v + shine, v + 3 + shine, 255};
                }
                return stonePx(px, py, t);
            }
            case T_IRON_ORE: {
                int n = rnd(px, py, t, 13) - 6;
                if (orePx(px, py, t + 41) && rnd(px, py, t + 9, 100) < 80) {
                    boolean shadow = rnd(px, py - 1, t + 12, 100) >= 80;
                    return shadow ? new int[] {180 + n, 138 + n, 108, 255}
                                  : new int[] {220 + n / 2, 176 + n / 3, 136, 255};
                }
                return stonePx(px, py, t);
            }
            case T_GLOWSTONE: {
                int n = rnd(px, py, t, 25) - 12;
                boolean bright = smooth(px, py, t + 77, 4) > 0.45;
                if (bright) return new int[] {255, 236 + n / 2, 150 + n / 3, 255};
                return new int[] {150 + n, 112 + n, 62 + n / 2, 255};
            }
            case T_TORCH: {
                // transparent background: wooden stick + animated flame tip
                if (px < 7 || px > 8) {
                    // occasional flame lick to the sides at the very top
                    if (py == 14 && Math.abs(px - 7.5) == 2.5 && rnd(px, py, t + animPhase, 100) < 40)
                        return new int[] {255, 170, 50, 255};
                    return new int[] {0, 0, 0, 0};
                }
                int flick = (animPhase / 8) % 4;
                if (py >= 12) {                                    // flame
                    int alt = rnd(px, py, t + flick * 17, 100);
                    if (py >= 14 && alt < 45) return new int[] {255, 246, 190, 255};  // white-hot core
                    if (alt < 70) return new int[] {255, 216, 96, 255};               // yellow
                    return new int[] {248, 156 + rnd(px, py, t, 40), 44, 255};        // orange rim
                }
                if (py >= 3) {                                     // wooden stick
                    int n = rnd(px, py, t, 17) - 8;
                    if (px == 8) n -= 20;
                    return new int[] {146 + n, 112 + n, 62 + n, 255};
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_FLOWER: {
                // Rooted at the tile bottom (py = 0 is the ground line): a
                // green stem rises to the red blossom near the top of the
                // sprite, with two small leaves partway up the stem.
                int cx = 7, cy = 11;
                int dx = px - cx, dy = py - cy;
                if (dx == 0 && dy <= 0 && dy > -11) return new int[] {62, 128, 46, 255}; // stem
                if (dx == -1 && dy == -3) return new int[] {62, 128, 46, 255};           // leaf
                if (dx == 1 && dy == -4) return new int[] {62, 128, 46, 255};            // leaf
                double d = Math.sqrt(dx * dx + dy * dy * 2.2);
                if (d < 3.4 && rnd(px, py, t, 100) < 90) {
                    boolean petal = d >= 1.1;
                    return petal ? new int[] {208 + rnd(px, py, t, 30) - 15, 42, 38, 255}
                                 : new int[] {60, 48, 22, 255};
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_TALL_GRASS: {
                // Blades are rooted at the tile BOTTOM (py = 0 is the ground
                // line, matching the atlas v origin) and rise upward, with a
                // sideways kink near the base. Painting them top-down here
                // would hang the tufts upside down from the quad's top edge
                // in the world (v = 1 samples py 15).
                for (int blade = 0; blade < 6; blade++) {
                    int bx = 2 + blade * 2 + rnd(blade, 1, t, 2);
                    int h = 6 + rnd(blade, 2, t, 8);
                    int lean = rnd(blade, 3, t, 3) - 1;
                    if (px == bx || (px == bx + lean && py < 7)) {
                        if (py < h) {
                            int n = rnd(px, py, t, 21) - 10;
                            return new int[] {78 + n, 144 + n, 50 + n / 2, 255};
                        }
                    }
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_SNOW_TOP: return snowPx(px, py, t);
            // ---- Content expansion painters -------------------------------------
            case T_GOLD_ORE:    return coloredOrePx(px, py, t, new int[] {250,200,52}, new int[] {188,140,30});
            case T_DIAMOND_ORE: return coloredOrePx(px, py, t, new int[] {102,230,216}, new int[] {52,160,158});
            case T_REDSTONE_ORE:return coloredOrePx(px, py, t, new int[] {216,40,32},  new int[] {150,18,14});
            case T_LAPIS_ORE:   return coloredOrePx(px, py, t, new int[] {44,92,188},  new int[] {24,56,124});
            case T_EMERALD_ORE: return coloredOrePx(px, py, t, new int[] {66,222,120}, new int[] {30,150,72});
            case T_IRON_BLOCK:    return gemBlockPx(px, py, t, new int[] {216,216,220}, new int[] {244,244,248}, new int[] {150,150,156});
            case T_GOLD_BLOCK:    return gemBlockPx(px, py, t, new int[] {246,208,60},  new int[] {255,238,140}, new int[] {186,140,28});
            case T_DIAMOND_BLOCK: return gemBlockPx(px, py, t, new int[] {110,226,214}, new int[] {190,248,240}, new int[] {48,152,152});
            case T_EMERALD_BLOCK: return gemBlockPx(px, py, t, new int[] {58,196,110},  new int[] {140,240,170}, new int[] {24,130,70});
            case T_REDSTONE_BLOCK:return gemBlockPx(px, py, t, new int[] {190,28,22},   new int[] {240,80,60},   new int[] {110,10,8});
            case T_LAPIS_BLOCK:   return gemBlockPx(px, py, t, new int[] {38,84,170},   new int[] {90,140,220},  new int[] {20,48,110});
            case T_COAL_BLOCK:    return gemBlockPx(px, py, t, new int[] {40,40,42},   new int[] {66,66,68},   new int[] {18,18,20});
            case T_MOSSY_COBBLE: {
                int[] c = cobblePx(px, py, t);
                if (smooth(px, py, t + 41, 3) > 0.55) {
                    int n = rnd(px, py, t, 21) - 10;
                    return new int[] {86 + n, 122 + n, 62 + n / 2, 255};   // moss patches
                }
                return c;
            }
            case T_CLAY: {
                int n = rnd(px, py, t, 15) - 7;
                int band = (int) (smooth(px, py, t + 7, 5) * 12) - 6;
                return new int[] {158 + n + band, 166 + n + band, 180 + n + band, 255};
            }
            case T_SNOW_BLOCK: return snowPx(px, py, t);
            case T_ICE: {
                int n = rnd(px, py, t, 15) - 7;
                boolean crack = ((px * 5 + py * 3) % 19 == 0) || ((px * 3 - py * 7 + 40) % 23 == 0);
                if (crack) return new int[] {200 + n, 228 + n, 248, 235};
                return new int[] {144 + n, 190 + n, 234 + n, 205};   // translucent ice
            }
            case T_BIRCH_SIDE: return birchBarkPx(px, py, t);
            case T_BIRCH_TOP: return birchTopPx(px, py, t);
            case T_BIRCH_PLANKS: return plankVariantPx(px, py, t, new int[] {196, 176, 130}, new int[] {146, 126, 88});
            case T_BIRCH_LEAVES: return leavesVariantPx(px, py, t, new int[] {98, 148, 62}, new int[] {72, 118, 46});
            case T_SPRUCE_SIDE: return spruceBarkPx(px, py, t);
            case T_SPRUCE_TOP: return logTopVariantPx(px, py, t,
                    new int[] {118, 90, 56}, new int[] {92, 68, 40}, 89);
            case T_SPRUCE_PLANKS: return plankVariantPx(px, py, t, new int[] {110, 80, 48}, new int[] {78, 56, 32});
            case T_SPRUCE_LEAVES: return leavesVariantPx(px, py, t, new int[] {46, 96, 56}, new int[] {30, 70, 42});
            case T_PUMPKIN_SIDE: {
                int n = rnd(px, py, t, 15) - 7;
                boolean rib = px % 4 == 1;
                boolean shade = px % 4 == 0;
                if (shade) return new int[] {196 + n, 104 + n, 24 + n, 255};
                if (rib) return new int[] {232 + n, 140 + n, 38 + n, 255};
                return new int[] {220 + n, 124 + n, 30 + n, 255};
            }
            case T_PUMPKIN_TOP: {
                int n = rnd(px, py, t, 15) - 7;
                double d = Math.hypot(px - 7.5, py - 7.5);
                if (d < 2.2) return new int[] {108 + n, 92 + n, 40 + n, 255};  // stem
                boolean ring = ((int) d) % 3 == 0;
                return ring ? new int[] {200 + n, 106 + n, 26 + n, 255}
                            : new int[] {222 + n, 128 + n, 34 + n, 255};
            }
            case T_PUMPKIN_FACE: {
                // carved jack-o'-lantern face (dark cuts in the rind);
                // eyes above the mouth because py = 0 is the tile bottom
                int n = rnd(px, py, t, 15) - 7;
                boolean eye = (py >= 8 && py <= 10)
                        && ((px >= 3 && px <= 5) || (px >= 10 && px <= 12))
                        && !((px == 3 && py == 8) || (px == 5 && py == 10)
                          || (px == 10 && py == 10) || (px == 12 && py == 8));
                boolean mouth = py >= 3 && py <= 5 && px >= 4 && px <= 11
                        && (py != 4 || (px % 3 != 1));
                if (eye || mouth) return new int[] {60 + n, 34 + n, 8 + n, 255};
                boolean rib = px % 4 == 1;
                return rib ? new int[] {232 + n, 140 + n, 38 + n, 255}
                           : new int[] {220 + n, 124 + n, 30 + n, 255};
            }
            case T_MELON_SIDE: {
                int n = rnd(px, py, t, 15) - 7;
                int stripe = ((px + (py / 3) % 2) % 4);
                if (stripe == 0) return new int[] {70 + n, 130 + n, 44 + n, 255};
                if (stripe == 2) return new int[] {150 + n, 190 + n, 84 + n, 255};
                return new int[] {104 + n, 160 + n, 62 + n, 255};
            }
            case T_MELON_TOP: {
                int n = rnd(px, py, t, 15) - 7;
                double d = Math.hypot(px - 7.5, py - 7.5);
                int stripe = (int) (d / 1.8) % 3;
                if (stripe == 0) return new int[] {150 + n, 190 + n, 84 + n, 255};
                if (stripe == 2) return new int[] {70 + n, 130 + n, 44 + n, 255};
                return new int[] {104 + n, 160 + n, 62 + n, 255};
            }
            case T_HAY_SIDE: {
                int n = rnd(px, py, t, 17) - 8;
                boolean band = py % 5 == 2 || py % 5 == 3;
                boolean strap = py % 5 == 4;
                if (strap) return new int[] {166 + n, 132 + n, 48 + n, 255};
                if (band) return new int[] {232 + n, 198 + n, 84 + n, 255};
                return new int[] {214 + n, 178 + n, 70 + n, 255};
            }
            case T_HAY_TOP: {
                int n = rnd(px, py, t, 17) - 8;
                boolean cross = (px + py) % 5 == 2 || (px - py + 16) % 5 == 2;
                if (cross) return new int[] {190 + n, 154 + n, 58 + n, 255};
                return new int[] {228 + n, 194 + n, 82 + n, 255};
            }
            case T_NETHERRACK: {
                int n = rnd(px / 2, py / 2, t, 41) - 20;
                int fine = rnd(px, py, t, 13) - 6;
                return new int[] {110 + n + fine, 38 + n / 2 + fine, 34 + n / 3 + fine, 255};
            }
            case T_BOOKSHELF: {
                int yy = 15 - py;
                int n = rnd(px, py, t, 15) - 7;
                if (yy >= 14 || yy <= 1 || yy == 7 || yy == 8) return plankPx(px, py, t + 13);
                boolean spine = (px % 3 != 0) || ((px / 3 + yy) % 2 == 0);
                int[][] rowSpines = yy >= 10
                        ? new int[][] {{168, 44, 40}, {60, 100, 170}, {230, 200, 90}, {74, 140, 60}, {140, 70, 150}}
                        : new int[][] {{60, 100, 170}, {230, 200, 90}, {74, 140, 60}, {168, 44, 40}, {140, 70, 150}};
                int[] spines = rowSpines[px % 5];
                return spine ? new int[] {spines[0] + n, spines[1] + n, spines[2] + n, 255}
                             : plankPx(px, py, t + (yy >= 10 ? 13 : 29));
            }
            case T_FURNACE_SIDE: {
                int n = rnd(px, py, t, 15) - 7;
                boolean mortar = py % 4 == 3 || ((px + (py / 4 % 2) * 4) % 8 == 0);
                if (mortar) return new int[] {92 + n, 92 + n, 94 + n, 255};
                return new int[] {128 + n, 128 + n, 130 + n, 255};
            }
            case T_FURNACE_FRONT: {
                int yy = 15 - py;
                int n = rnd(px, py, t, 15) - 7;
                boolean mortar = py % 4 == 3 || ((px + (py / 4 % 2) * 4) % 8 == 0);
                if (mortar) return new int[] {92 + n, 92 + n, 94 + n, 255};
                if (yy >= 3 && yy <= 9 && px >= 3 && px <= 12) {
                    boolean mouth = yy <= 8 && !(px == 3 && yy == 9) && !(px == 12 && yy == 9);
                    if (mouth) {
                        boolean ember = yy >= 4 && yy <= 6 && (px + yy) % 3 != 0;
                        return ember ? new int[] {60 + n, 26 + n, 14 + n, 255}
                                     : new int[] {28 + n, 20 + n, 18 + n, 255};
                    }
                }
                return new int[] {128 + n, 128 + n, 130 + n, 255};
            }
            case T_TNT_SIDE: {
                int yy = 15 - py;
                int n = rnd(px, py, t, 15) - 7;
                if (yy >= 6 && yy <= 9) {
                    // crude "TNT": three letter shapes on the white band
                    if (yy != 6 && yy != 9) {
                        boolean t1 = (px >= 2 && px <= 4 && yy == 8) || px == 3;
                        boolean n1 = (px >= 6 && px <= 8) && (yy == 8 || px == 7);
                        boolean t2 = (px >= 10 && px <= 12 && yy == 8) || px == 11;
                        if (t1 || n1 || t2) return new int[] {34 + n, 30 + n, 30 + n, 255};
                    }
                    return new int[] {238 + n, 234 + n, 226 + n, 255};
                }
                boolean fuse = px % 4 == 2;
                return fuse ? new int[] {204 + n, 44 + n, 34 + n, 255}
                            : new int[] {178 + n, 38 + n, 30 + n, 255};
            }
            case T_TNT_TOP: {
                int n = rnd(px, py, t, 15) - 7;
                double d = Math.hypot(px - 7.5, py - 7.5);
                if (d < 2.4) return new int[] {200 + n, 180 + n, 120 + n, 255};  // fuse
                return new int[] {186 + n, 40 + n, 32 + n, 255};
            }
            case T_WOOL_WHITE:  return woolPx(px, py, t, 234, 236, 238);
            case T_WOOL_RED:    return woolPx(px, py, t, 178, 48, 42);
            case T_WOOL_ORANGE: return woolPx(px, py, t, 222, 128, 32);
            case T_WOOL_YELLOW: return woolPx(px, py, t, 228, 202, 62);
            case T_WOOL_GREEN:  return woolPx(px, py, t, 84, 146, 52);
            case T_WOOL_BLUE:   return woolPx(px, py, t, 58, 92, 190);
            case T_WOOL_PURPLE: return woolPx(px, py, t, 134, 64, 168);
            case T_WOOL_BLACK:  return woolPx(px, py, t, 34, 34, 38);
            case T_SNOW_SIDE: {
                int edge = 11 + rnd(px, 0, t, 3);                 // snow cap over dirt
                if (py >= edge) return snowPx(px, py, t);
                if (py == edge - 1 && rnd(px, 1, t + 5, 100) < 35) return snowPx(px, py, t);
                return dirtPx(px, py, t);
            }
            case T_STONE_BRICK: {
                // two rows of large bricks (8px tall) with seams + chips
                int rowBrick = py / 8;
                int offset = (rowBrick % 2) * 8;
                boolean mortar = (py % 8 == 7) || ((px + offset) % 16 == 0) || (py % 8 == 0 && py > 0);
                boolean seamTop = py % 8 == 0;
                int n = rnd(px, py, t, 13) - 6;
                if (mortar || seamTop) return new int[] {88 + n, 88 + n, 90 + n, 255};
                boolean chip = (px + py * 5) % 31 == 0;
                if (chip) return new int[] {110 + n, 110 + n, 112 + n, 255};
                return new int[] {140 + n, 140 + n, 143 + n, 255};
            }
            case T_CRAFT_TOP: {
                if (px == 0 || px == 15 || py == 0 || py == 15) return new int[] {96, 74, 44, 255};
                boolean grid = (px % 5 == 1) || (py % 5 == 1);
                int n = rnd(px, py, t, 15) - 7;
                if (grid) return new int[] {124 + n, 92 + n, 52 + n, 255};
                return plankPx(px, py, t + 31);
            }
            case T_CRAFT_SIDE: {
                // planks lower half, tool band in the middle, top rim
                int n = rnd(px, py, t, 15) - 7;
                if (py < 2) return plankPx(px, py, t + 31);
                if (py > 3 && py < 8) {
                    boolean tool = (px > 2 && px < 13) && (px + py) % 3 != 0;
                    if (tool) return new int[] {112 + n, 82 + n, 48 + n, 255};
                }
                return plankPx(px, py, t + 57);
            }
            case T_GRAVEL: {
                int n = rnd(px / 2, py / 2, t, 47) - 23;
                int brown = rnd(px / 2, py / 2, t + 3, 100) < 30 ? -14 : 0;
                if (rnd(px, py, t + 3, 100) < 12) n -= 20;
                return new int[] {124 + n + brown, 116 + n + brown, 112 + n + brown / 2, 255};
            }
            case T_LEVER: {
                boolean base = py < 4 && px > 4 && px < 11;
                boolean stick = Math.abs(px - (7 + (py > 7 ? 1 : 0))) < 2 && py >= 3 && py < 13;
                int n = rnd(px, py, t, 15) - 7;
                if (stick) return new int[] {146 + n, 112 + n, 62 + n, 255};
                if (base) return cobblePx(px, py, t + 3);
                return new int[] {0, 0, 0, 0};
            }
            case T_WIRE_OFF: {
                boolean line = Math.abs(px - 7.5) < 1.5 && Math.abs(py - 7.5) < 5.5;
                boolean cross = Math.abs(px - 7.5) < 5.5 && Math.abs(py - 7.5) < 1.5;
                if (line || cross) return new int[] {88 + rnd(px, py, t, 12), 10, 8, 255};
                return new int[] {0, 0, 0, 0};
            }
            case T_WIRE_ON: {
                boolean line = Math.abs(px - 7.5) < 1.5 && Math.abs(py - 7.5) < 5.5;
                boolean cross = Math.abs(px - 7.5) < 5.5 && Math.abs(py - 7.5) < 1.5;
                if (line || cross) {
                    int glow = rnd(px, py, t, 40);
                    return new int[] {244, 32 + glow, 26 + glow, 255};
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_LAMP_OFF: {
                boolean border = px == 0 || px == 15 || py == 0 || py == 15;
                int n = rnd(px, py, t, 13) - 6;
                if (border) return new int[] {70 + n, 52 + n, 32 + n, 255};
                boolean glow = (px + py) % 4 == 0;
                if (glow) return new int[] {128 + n, 102 + n, 62 + n, 255};
                return new int[] {98 + n, 76 + n, 50 + n, 255};
            }
            case T_LAMP_ON: {
                boolean border = px == 0 || px == 15 || py == 0 || py == 15;
                int n = rnd(px, py, t, 13) - 6;
                if (border) return new int[] {148 + n, 108 + n, 58 + n, 255};
                return new int[] {255, 228 + n, 152 + n, 255};
            }
            case T_APPLE: {
                int yy = 15 - py;
                int cx = px - 8, cy = yy - 9;
                int d2 = cx * cx + cy * cy;
                if ((cx == 0 && yy == 2) || (cx == 1 && yy == 3)) return new int[] {92, 58, 28, 255};
                if ((cx >= -1 && cx <= 2 && yy >= 1 && yy <= 3) && (cx + yy) >= 4)
                    return new int[] {88, 140, 44, 255};
                if (d2 <= 30) {
                    int n = rnd(px, py, t, 21) - 10;
                    boolean highlight = d2 <= 9 && cy < 0;
                    if (highlight) return new int[] {242 + n / 2, 82 + n / 2, 72 + n / 2, 255};
                    return new int[] {196 + n, 44 + n / 2, 38 + n / 2, 255};
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_BREAD: {
                int yy = 15 - py;
                boolean crust = yy >= 5 && yy <= 12 && px >= 1 && px <= 14;
                if (crust) {
                    int n = rnd(px, py, t, 19) - 9;
                    boolean topCrust = yy <= 7;
                    if (topCrust) return new int[] {186 + n, 130 + n, 70 + n, 255};
                    boolean slit = (px + yy * 3) % 9 == 0 && yy <= 9;
                    if (slit) return new int[] {150 + n, 100 + n, 52 + n, 255};
                    return new int[] {206 + n, 152 + n, 90 + n, 255};
                }
                return new int[] {0, 0, 0, 0};
            }
            case T_OBSIDIAN: {
                // near-black purple glass with a faint violet sheen
                float sheen = smooth(px, py, t + 5, 4);
                int n = rnd(px, py, t, 11) - 5;
                if (sheen > 0.62) {
                    return new int[] {52 + n, 34 + n, 74 + n / 2, 255};
                }
                if (sheen < 0.18) {
                    return new int[] {12 + n, 10 + n, 16 + n, 255};
                }
                return new int[] {26 + n, 22 + n, 36 + n, 255};
            }
            // ---- new blocks & items ------------------------------------------------
            case T_CHEST_FRONT: return chestPx(px, py, t, true);
            case T_CHEST_SIDE:  return chestPx(px, py, t, false);
            case T_CHEST_TOP:   return chestTopPx(px, py, t);
            case T_FURNACE_LIT: return furnaceLitPx(px, py, t);
            case T_FARMLAND:     return farmlandPx(px, py, t, false);
            case T_FARMLAND_WET: return farmlandPx(px, py, t, true);
            case T_WHEAT_C0: return wheatCropPx(px, py, 0, t);
            case T_WHEAT_C1: return wheatCropPx(px, py, 1, t);
            case T_WHEAT_C2: return wheatCropPx(px, py, 2, t);
            case T_WHEAT_C3: return wheatCropPx(px, py, 3, t);
            case T_DOOR_LOWER: return doorPx(px, py, false, t);
            case T_DOOR_UPPER: return doorPx(px, py, true, t);
            case T_LADDER:     return ladderPx(px, py, t);
            case T_BED_HEAD: return bedTopPx(px, py, true, t);
            case T_BED_FOOT: return bedTopPx(px, py, false, t);
            case T_BED_SIDE: return bedSidePx(px, py, t);
            case T_SPAWNER:  return spawnerPx(px, py, t);
            case T_COMP_FRONT: return computerFrontPx(px, py, t);
            case T_COMP_SIDE:  return computerSidePx(px, py, t);
            case T_COMP_TOP:   return computerTopPx(px, py, t);
            // ---- 26.2 redstone 2.0 / brewing / minecarts -------------------------
            case T_PISTON:        return pistonFacePx(px, py, t, false);
            case T_PISTON_STICKY: return pistonFacePx(px, py, t, true);
            case T_PISTON_HEAD:   return pistonSidePx(px, py, t);
            case T_REPEATER:      return redstoneTilePx(px, py, t, false, false);
            case T_REPEATER_ON:   return redstoneTilePx(px, py, t, true, false);
            case T_COMPARATOR:    return redstoneTilePx(px, py, t, false, true);
            case T_COMPARATOR_ON: return redstoneTilePx(px, py, t, true, true);
            case T_OBSERVER:      return observerPx(px, py, t, false);
            case T_OBSERVER_ON:   return observerPx(px, py, t, true);
            case T_REDSTONE_LAMP:    return redstoneLampPx(px, py, t, false);
            case T_REDSTONE_LAMP_ON: return redstoneLampPx(px, py, t, true);
            case T_RAIL:          return railPx(px, py, t, 0);
            case T_RAIL_POWERED:  return railPx(px, py, t, 1);
            case T_RAIL_DETECTOR: return railPx(px, py, t, 2);
            case T_BREWING_STAND: return brewingStandPx(px, py, t);
            case T_ENCHANT_TABLE: return enchantTablePx(px, py, t);
            case T_MINECART:      return minecartPx(px, py, t);
            case T_GLASS_BOTTLE:    return bottlePx(px, py, t, null);
            case T_POTION_WATER:    return bottlePx(px, py, t, new int[] {56, 92, 220});
            case T_POTION_SPEED:    return bottlePx(px, py, t, new int[] {110, 226, 236});
            case T_POTION_STRENGTH: return bottlePx(px, py, t, new int[] {232, 88, 28});
            case T_POTION_REGEN:    return bottlePx(px, py, t, new int[] {236, 118, 170});
            case T_POTION_NIGHT_VISION: return bottlePx(px, py, t, new int[] {26, 34, 108});
            case T_POTION_FIRE_RES: return bottlePx(px, py, t, new int[] {244, 146, 34});
            case T_SUGAR:         return sugarPx(px, py, t);
            case T_WATER_BUCKET:  return bucketPx(px, py, t, false);
            case T_LAVA_BUCKET:   return bucketPx(px, py, t, true);
            case T_IRON_INGOT: {
                // classic silver ingot bar (matches the gold one's shape)
                int n = rnd(px, py, t, 13) - 6;
                boolean top = py >= 9 && py <= 12 && px >= 2 && px <= 13;
                boolean body = py >= 4 && py <= 10 && px >= 3 && px <= 12;
                if (top) return new int[] {208 + n, 208 + n, 212 + n, 255};
                if (body) return new int[] {172 + n, 172 + n, 178 + n, 255};
                boolean edge = py >= 3 && py <= 11 && px >= 2 && px <= 13;
                if (edge) return new int[] {120 + n, 120 + n, 126 + n, 255};
                return new int[] {0, 0, 0, 0};
            }
            default: {
                // Destroy stages 31..40: accumulating crack lines over a
                // transparent background (classic break-progress overlay).
                int stage = t - T_CRACK_BASE;
                if (stage >= 0 && stage < 10) {
                    if (CRACK_MASK[stage][py * TILE + px]) {
                        return new int[] {14, 14, 14, 190};
                    }
                    return new int[] {0, 0, 0, 0};
                }
                // item sprites: procedural tools + map-based misc items
                Map<Character, int[]> pal = tierPalette(t);
                if (pal != null && t >= T_STICK) {
                    int shape = toolShape(t);
                    if (shape >= 0) return canvasPx(TOOL_CANVAS[shape], pal, t, px, py);
                    return switch (t) {
                        case T_STICK -> mapPx(MAP_STICK, pal, t, px, py, 0);
                        case T_BOW -> mapPx(MAP_BOW, pal, t, px, py, 0);
                        case T_BOW_PULL_0 -> mapPx(MAP_BOW_PULL_0, pal, t, px, py, 0);
                        case T_BOW_PULL_1 -> mapPx(MAP_BOW_PULL_1, pal, t, px, py, 0);
                        case T_BOW_PULL_2 -> mapPx(MAP_BOW_PULL_2, pal, t, px, py, 0);
                        case T_ARROW -> mapPx(MAP_ARROW, pal, t, px, py, 0);
                        // ---- content expansion: foods + materials + plants ----
                        case T_PORKCHOP -> mapPx(MAP_MEAT, MEAT_RAW_PAL, t, px, py, 0);
                        case T_PORKCHOP_COOK -> mapPx(MAP_MEAT, MEAT_COOK_PAL, t, px, py, 0);
                        case T_MUTTON -> mapPx(MAP_MEAT, MUTTON_RAW_PAL, t, px, py, 0);
                        case T_MUTTON_COOK -> mapPx(MAP_MEAT, MEAT_COOK_PAL, t, px, py, 3);
                        case T_BEEF -> mapPx(MAP_MEAT, BEEF_RAW_PAL, t, px, py, 0);
                        case T_STEAK -> mapPx(MAP_MEAT, STEAK_PAL, t, px, py, 0);
                        case T_CHICKEN -> mapPx(MAP_DRUMSTICK, CHICKEN_RAW_PAL, t, px, py, 0);
                        case T_CHICKEN_COOK -> mapPx(MAP_DRUMSTICK, CHICKEN_COOK_PAL, t, px, py, 0);
                        case T_CARROT -> mapPx(MAP_CARROT, CARROT_PAL, t, px, py, 0);
                        case T_POTATO -> mapPx(MAP_POTATO, POTATO_PAL, t, px, py, 0);
                        case T_POTATO_BAKED -> mapPx(MAP_POTATO, BAKED_POTATO_PAL, t, px, py, 0);
                        case T_MELON_SLICE -> mapPx(MAP_MELON_SLICE, MELON_SLICE_PAL, t, px, py, 0);
                        case T_GOLDEN_APPLE -> mapPx(MAP_GOLDEN_APPLE, GOLDEN_APPLE_PAL, t, px, py, 0);
                        case T_COOKIE -> mapPx(MAP_COOKIE, COOKIE_PAL, t, px, py, 0);
                        case T_ROTTEN_FLESH -> mapPx(MAP_ROTTEN, ROTTEN_PAL, t, px, py, 0);
                        case T_COAL -> mapPx(MAP_COAL, COAL_PAL, t, px, py, 0);
                        case T_GOLD_INGOT -> mapPx(MAP_INGOT, GOLD_INGOT_PAL, t, px, py, 0);
                        case T_DIAMOND_GEM -> mapPx(MAP_GEM, DIAMOND_GEM_PAL, t, px, py, 0);
                        case T_EMERALD_GEM -> mapPx(MAP_GEM, EMERALD_GEM_PAL, t, px, py, 0);
                        case T_REDSTONE_DUST -> mapPx(MAP_DUST, REDSTONE_PAL, t, px, py, 0);
                        case T_LAPIS -> mapPx(MAP_LAPIS, LAPIS_PAL, t, px, py, 0);
                        case T_FLINT -> mapPx(MAP_FLINT, FLINT_PAL, t, px, py, 0);
                        case T_CLAY_BALL -> mapPx(MAP_CLAY_BALL, CLAY_BALL_PAL, t, px, py, 0);
                        case T_BRICK_ITEM -> mapPx(MAP_BRICK_ITEM, BRICK_ITEM_PAL, t, px, py, 0);
                        case T_PAPER -> mapPx(MAP_PAPER, PAPER_PAL, t, px, py, 0);
                        case T_BOOK -> mapPx(MAP_BOOK, BOOK_PAL, t, px, py, 0);
                        case T_STRING -> mapPx(MAP_STRING, STRING_PAL, t, px, py, 0);
                        case T_BONE -> mapPx(MAP_BONE, BONE_PAL, t, px, py, 0);
                        case T_FEATHER -> mapPx(MAP_FEATHER, FEATHER_PAL, t, px, py, 0);
                        case T_LEATHER -> mapPx(MAP_MEAT, LEATHER_PAL, t, px, py, 0);
                        case T_GUNPOWDER -> mapPx(MAP_DUST, GUNPOWDER_PAL, t, px, py, 0);
                        case T_WHEAT -> mapPx(MAP_WHEAT, WHEAT_PAL, t, px, py, 0);
                        case T_SEEDS -> mapPx(MAP_SEEDS, SEEDS_PAL, t, px, py, 0);
                        case T_DANDELION -> mapPx(MAP_DANDELION, DANDELION_PAL, t, px, py, 0);
                        case T_RED_MUSHROOM -> mapPx(MAP_MUSHROOM_RED, MUSHROOM_RED_PAL, t, px, py, 0);
                        case T_BROWN_MUSHROOM -> mapPx(MAP_MUSHROOM_BROWN, MUSHROOM_BROWN_PAL, t, px, py, 0);
                        case T_SAPLING -> mapPx(MAP_SAPLING, SAPLING_PAL, t, px, py, 0);
                        case T_DEAD_BUSH -> mapPx(MAP_DEAD_BUSH, DEAD_BUSH_PAL, t, px, py, 0);
                        default -> new int[] {255, 0, 255, 255};   // debug magenta
                    };
                }
                return new int[] {255, 0, 255, 255};               // debug magenta
            }
        }
    }

    // ---- New tile painters (chest / furnace / farmland / crops / door / bed) --

    /**
     * Tileable water wave in [-1.6..1.6], shared by every water painter.
     * Both spatial frequencies are integer multiples of 2*pi/16, so a 16x16
     * tile repeats across the fract()-tiled surface with NO phase jump at
     * the tile edges (the old painters ran non-periodic trains, which drew
     * a seam grid around every block), and the phase term drifts the trains
     * so the surface still animates. Amplitude stays tiny on purpose: a
     * uniform, one-body look.
     */
    private static float waterWave(int px, int py, double phase) {
        float w1 = (float) Math.sin((px + py) * (Math.PI / 8.0) + phase * 0.55);
        float w2 = (float) Math.sin((px - py) * (Math.PI / 4.0) - phase * 0.34);
        return w1 + w2 * 0.6f;
    }

    /** Sheet water base + the shared subtle tileable wave (kept alive over
     *  the pack; alpha stays 219 like the procedural tile). */
    private static int[] animatedWaterPx(int[] base, int px, int py) {
        int wave = Math.round(waterWave(px, py, animPhase) * 1.8f);
        return new int[] {clamp255(base[0] + wave / 2), clamp255(base[1] + wave),
                clamp255(base[2] + wave / 2), 219};
    }

    /** Sheet lava base + slow hot-spot churn. */
    private static int[] animatedLavaPx(int[] base, int px, int py) {
        double v = Math.sin(px * 0.55 + animPhase * 0.35)
                + Math.sin(py * 0.72 - animPhase * 0.27)
                + Math.sin((px + py) * 0.4 + animPhase * 0.5);
        if (v < -1.15) {
            return new int[] {clamp255(base[0] * 52 / 100), clamp255(base[1] * 45 / 100),
                    clamp255(base[2] * 40 / 100), 255};                       // dark crust
        }
        int glow = (int) (v * 22);
        return new int[] {clamp255(base[0]), clamp255(base[1] + glow + 24),
                clamp255(base[2] + glow / 2 + 8), 255};
    }

    private static int[] chestPx(int px, int py, int t, boolean front) {
        int n = rnd(px, py, t, 13) - 6;
        boolean border = px == 0 || px == 15 || py == 15 || py == 0;
        if (border) return new int[] {58 + n, 42 + n / 2, 26, 255};
        if (py == 11) return new int[] {88 + n, 62 + n / 2, 34, 255};       // lid seam
        if (py == 0) return new int[] {70 + n, 50 + n / 2, 28, 255};        // bottom edge
        if (front && py >= 7 && py <= 10 && px >= 6 && px <= 9) {
            if ((px == 6 || px == 9)) return new int[] {96, 96, 104, 255};  // latch
            if (py == 8) return new int[] {200, 172, 64, 255};              // keyhole
            return new int[] {150, 150, 158, 255};
        }
        int band = (py % 5 == 0) ? -14 : 0;                                 // board seams
        return new int[] {148 + n + band, 104 + n + band, 58 + n / 2 + band, 255};
    }

    private static int[] chestTopPx(int px, int py, int t) {
        int n = rnd(px, py, t, 13) - 6;
        boolean border = px < 1 || px > 14 || py < 1 || py > 14;
        if (border) return new int[] {58 + n, 42 + n / 2, 26, 255};
        int band = (py % 5 == 0) ? -12 : 0;
        return new int[] {156 + n + band, 112 + n + band, 62 + n / 2 + band, 255};
    }

    // ---- 26.2 redstone / brewing / minecart painters --------------------------

    /** Piston push face: a warm wooden plate inside a stone frame; the
     *  sticky variant carries green slime dots in the corners (vanilla). */
    private static int[] pistonFacePx(int px, int py, int t, boolean sticky) {
        int n = rnd(px, py, t, 13) - 6;
        boolean frame = px == 0 || px == 15 || py == 0 || py == 15;
        if (frame) return stonePx(px, py, t);
        boolean seam = (py % 4 == 0) || ((px + (py / 4) * 5) % 16 == 0);
        if (sticky && (px % 4 == 1) && (py % 4 == 2)) {          // slime dots
            return new int[] {96 + n, 196 + n, 68 + n, 255};
        }
        if (seam) return new int[] {120 + n, 88 + n, 48 + n, 255};
        return new int[] {176 + n, 138 + n, 84 + n, 255};
    }

    /** Piston head / side: stone body with a wooden plate band along the top
     *  edge (the pushed face) and a dark seam under it. */
    private static int[] pistonSidePx(int px, int py, int t) {
        if (py >= 12) return pistonFacePx(px, py, t, false);     // wood plate
        if (py == 11) return new int[] {64, 52, 36, 255};        // seam
        int n = rnd(px, py, t, 11) - 5;
        int blob = (int) (smooth(px, py, t + 3, 5) * 18) - 9;
        int v = 122 + blob + n;
        return new int[] {v, v, v + 3, 255};
    }

    /** Repeater/comparator tile: a smooth stone slab with two little redstone
     *  torches (unlit = dark red tops, lit = glowing hot tips). The
     *  comparator variant adds the comparison notch between the torches. */
    private static int[] redstoneTilePx(int px, int py, int t, boolean lit, boolean comparator) {
        int[] slab = stonePx(px, py, t);
        // slightly raised slab look: brighten everything a touch
        int[] c = {Math.min(255, slab[0] + 12), Math.min(255, slab[1] + 12),
                Math.min(255, slab[2] + 12), 255};
        boolean torchL = px >= 4 && px <= 5 && py >= 9;
        boolean torchR = px >= 10 && px <= 11 && py >= 9;
        if (comparator && px >= 6 && px <= 9 && py == 12) {
            return new int[] {88, 84, 86, 255};                  // subtract notch
        }
        if (torchL || torchR) {
            int n = rnd(px, py, t, 11) - 5;
            if (py >= 14) {                                      // torch tip
                return lit ? new int[] {255, 190 + n, 90, 255}
                           : new int[] {150 + n, 40 + n / 2, 30, 255};
            }
            return new int[] {96 + n, 30 + n / 2, 26, 255};      // torch stick
        }
        return c;
    }

    /** Observer tile: stone cube face with the red "eye" square; the ON
     *  state is the mid-pulse flash with a glowing hot eye. */
    private static int[] observerPx(int px, int py, int t, boolean on) {
        int[] c = pistonSidePx(px, py, t);
        if (px >= 5 && px <= 10 && py >= 5 && py <= 10) {
            boolean rim = px == 5 || px == 10 || py == 5 || py == 10;
            int n = rnd(px, py, t, 11) - 5;
            if (rim) return on ? new int[] {60, 22, 18, 255} : new int[] {44, 34, 32, 255};
            if (px >= 7 && px <= 8 && py >= 7 && py <= 8) {
                return on ? new int[] {255, 120 + n, 70, 255}    // hot core
                          : new int[] {176 + n, 44, 38, 255};    // idle pupil
            }
            return on ? new int[] {220 + n, 70, 44, 255}
                      : new int[] {128 + n, 40, 36, 255};        // iris
        }
        return c;
    }

    /** Redstone lamp lattice: brown-red crosshatch when off, bright glowing
     *  yellow honeycomb when powered (vanilla lit look). */
    private static int[] redstoneLampPx(int px, int py, int t, boolean lit) {
        int n = rnd(px, py, t, 13) - 6;
        boolean lattice = (px % 3 == 0) || (py % 3 == 0);
        if (lit) {
            int glow = lattice ? 0 : 26;
            return new int[] {255, 214 + glow / 2 + n / 2, 96 + glow + n, 255};
        }
        return lattice ? new int[] {96 + n, 58 + n, 34 + n, 255}
                       : new int[] {148 + n, 90 + n, 52 + n, 255};
    }

    /** Minecart track: two thin metal rails over wooden ties on a transparent
     *  background. kind 1 = powered (red glow up the middle), kind 2 =
     *  detector (red bar along the rendered top edge). py = 0 is the ground
     *  line like the rest of the atlas. */
    private static int[] railPx(int px, int py, int t, int kind) {
        boolean tie = (py % 4) < 2 && px >= 1 && px <= 14;
        boolean railBar = (px >= 2 && px <= 3) || (px >= 12 && px <= 13);
        int n = rnd(px, py, t, 11) - 5;
        if (kind == 2 && py >= 13) return new int[] {200 + n, 30, 26, 255}; // detector bar
        if (kind == 1 && px >= 6 && px <= 9 && py >= 4) {
            return new int[] {232 + n, 60, 40, 255};             // powered glow
        }
        if (railBar) {
            int v = (px == 3 || px == 13) ? 148 : 186;           // shaded edge
            return new int[] {v + n, v + n, v + n + 4, 255};
        }
        if (tie) return new int[] {112 + n, 78 + n, 44 + n, 255};
        return new int[] {0, 0, 0, 0};
    }

    /** Brewing stand: a slim gray rod over a cross base with flickering
     *  orange flames at the foot (transparent background). */
    private static int[] brewingStandPx(int px, int py, int t) {
        int n = rnd(px, py, t, 11) - 5;
        boolean rod = (px == 7 || px == 8) && py >= 4 && py <= 14;
        boolean arm = py >= 6 && py <= 7 && ((px >= 4 && px <= 6) || (px >= 9 && px <= 11));
        boolean base = py <= 2 && px >= 3 && px <= 12;
        if (base || (py == 3 && px >= 5 && px <= 10)) {
            return new int[] {118 + n, 118 + n, 122 + n, 255};
        }
        if (rod || arm) {
            int v = (px == 8 || py == 7) ? 138 : 104;            // lit side
            return new int[] {v + n, v + n, v + n + 4, 255};
        }
        if (py <= 3 && px >= 5 && px <= 10) {                    // flames
            int f = (animPhase / 8) % 4;
            if (rnd(px, py, t + f, 100) < 70) {
                return py == 0 ? new int[] {255, 200, 70, 255}
                               : new int[] {248, 140 + n, 30, 255};
            }
        }
        return new int[] {0, 0, 0, 0};
    }

    /** Enchanting table top: dark obsidian slab framing an open book with a
     *  red glow rising around the pages (vanilla silhouette). */
    private static int[] enchantTablePx(int px, int py, int t) {
        int n = rnd(px, py, t, 11) - 5;
        if (px == 0 || px == 15 || py == 0 || py == 15) {
            return new int[] {22 + n, 18 + n, 30 + n, 255};      // obsidian frame
        }
        double d = Math.hypot(px - 7.5, py - 7.5);
        if (d > 6.4) return new int[] {34 + n, 28 + n, 44 + n, 255};
        if (d > 5.2) return new int[] {120 + n, 30 + n, 34, 255};// red glow ring
        boolean pages = px >= 4 && px <= 11 && py >= 5 && py <= 10;
        if (pages) {
            boolean spine = px == 7 || px == 8;
            if (spine) return new int[] {148 + n, 40 + n, 38, 255};
            return (px + py) % 3 == 0 ? new int[] {236 + n, 228 + n, 210, 255}
                                      : new int[] {210 + n, 198 + n, 178, 255};
        }
        return new int[] {52 + n, 42 + n, 62 + n, 255};
    }

    /** Minecart sprite: rounded dark-gray tub with two wheel pairs under it
     *  (transparent background, py = 0 the ground line). */
    private static int[] minecartPx(int px, int py, int t) {
        int n = rnd(px, py, t, 11) - 5;
        boolean wheel = (px >= 3 && px <= 5 || px >= 10 && px <= 12) && py <= 3;
        if (wheel) {
            boolean hub = (px == 4 || px == 11) && py == 1;
            return hub ? new int[] {120 + n, 120 + n, 124 + n, 255}
                       : new int[] {44 + n, 44 + n, 48 + n, 255};
        }
        boolean body = py >= 4 && py <= 12 && px >= 2 && px <= 13;
        if (body) {
            if (py >= 11) return new int[] {58 + n, 58 + n, 64 + n, 255};   // floor
            if (py >= 10) return new int[] {96 + n, 96 + n, 102 + n, 255};  // rim
            boolean panel = (px + py) % 5 == 0;
            return panel ? new int[] {74 + n, 74 + n, 80 + n, 255}
                         : new int[] {88 + n, 88 + n, 94 + n, 255};
        }
        if (py == 13 && px >= 1 && px <= 14) return new int[] {52, 52, 58, 255};// top edge
        return new int[] {0, 0, 0, 0};
    }

    /** Glass bottle sprite; {@code liquid} null paints the empty bottle,
     *  otherwise the colored dose fills the belly (vanilla potion look). */
    private static int[] bottlePx(int px, int py, int t, int[] liquid) {
        int n = rnd(px, py, t, 9) - 4;
        boolean lip = py >= 14 && px >= 5 && px <= 10;
        boolean neck = py >= 9 && py < 14 && px >= 6 && px <= 9;
        boolean belly = py >= 2 && py < 9 && px >= 3 && px <= 12;
        boolean outline = lip || neck || belly;
        if (!outline) return new int[] {0, 0, 0, 0};
        boolean edge = px == 5 || px == 10 || py == 14
                || (neck && (px == 6 || px == 9))
                || (belly && (px == 3 || px == 12 || py == 2));
        int fill = liquid != null && py >= 2 && py <= 5 ? 1 : 0;
        if (fill == 1 && !edge) {
            int sparkle = rnd(px, py, t + 3, 100) < 12 ? 30 : 0;
            return new int[] {clamp255(liquid[0] + n + sparkle),
                    clamp255(liquid[1] + n + sparkle),
                    clamp255(liquid[2] + n + sparkle), 255};
        }
        if (edge) return new int[] {198 + n, 216 + n, 224 + n, 255};  // glass rim
        return new int[] {226 + n, 240 + n, 246 + n, 160};            // glass wall
    }

    /** Sugar pile: a mound of white grains with sparkle grain (transparent
     *  background). */
    private static int[] sugarPx(int px, int py, int t) {
        double half = 2.2 + py * 0.62;
        if (py > 11 || Math.abs(px - 7.5) > half) return new int[] {0, 0, 0, 0};
        int n = rnd(px, py, t, 13) - 6;
        boolean glint = rnd(px, py, t + 5, 100) < 14;
        return glint ? new int[] {255, 255, 255, 255}
                     : new int[] {238 + n, 238 + n, 242 + n, 255};
    }

    /** Vanilla bucket silhouette holding water or lava; the liquid surface
     *  sits just under the rim (transparent background). */
    private static int[] bucketPx(int px, int py, int t, boolean lava) {
        int n = rnd(px, py, t, 11) - 5;
        boolean handle = py >= 11 && ((px >= 4 && px <= 5) || (px >= 10 && px <= 11)
                || (py == 14 && px >= 5 && px <= 10));
        if (handle) return new int[] {146 + n, 146 + n, 152 + n, 255};
        boolean body = py >= 1 && py <= 10 && px >= 3 && px <= 12;
        if (!body) return new int[] {0, 0, 0, 0};
        boolean rim = py >= 9;
        boolean wall = px == 3 || px == 12 || py == 1;
        if (rim) return new int[] {176 + n, 176 + n, 182 + n, 255};
        if (py >= 5 && !wall) {                                  // liquid load
            if (lava) {
                int hot = rnd(px, py, t, 100) < 30 ? 36 : 0;
                return new int[] {236 + n, 118 + hot, 20, 255};
            }
            return new int[] {50 + n, 96 + n, 214 + n, 255};
        }
        if (wall) return new int[] {146 + n, 146 + n, 152 + n, 255};
        return new int[] {104 + n, 104 + n, 110 + n, 255};       // inside shadow
    }

    private static int[] furnaceLitPx(int px, int py, int t) {
        int n = rnd(px, py, t, 15) - 7;
        boolean opening = px >= 3 && px <= 12 && py >= 2 && py <= 11;
        if (opening) {
            if (py <= 3) return new int[] {16, 12, 10, 255};                // chimney dark
            if (py <= 5) return new int[] {30, 22, 16, 255};
            // flickering fire: layered flames animated with the torch phase
            int f = (animPhase / 8) % 4;
            boolean flame = py >= 8 - f && rnd(px, py, t + f, 100) < 70;
            if (py >= 10) return rnd(px, py, t + f + 2, 100) < 60
                    ? new int[] {255, 196, 60, 255} : new int[] {250, 130, 26, 255};
            if (flame) return new int[] {250, 150, 30, 255};
            return new int[] {24, 18, 14, 255};
        }
        boolean cob = smooth(px, py, t + 2, 4) > 0.5;
        return cob ? new int[] {104 + n, 104 + n, 106 + n, 255}
                   : new int[] {128 + n, 128 + n, 130 + n, 255};
    }

    private static int[] farmlandPx(int px, int py, int t, boolean wet) {
        int n = rnd(px, py, t, 15) - 7;
        int d = wet ? -22 : 0;
        boolean furrow = (py + (px / 8)) % 5 < 2;
        int r = rnd(px, py, t + 9, 100);
        if (r < 6) return new int[] {86 + n + d, 62 + n / 2 + d, 38 + d, 255};  // clod
        if (furrow) return new int[] {82 + n + d, 56 + n / 2 + d, 32 + d, 255}; // furrow
        return new int[] {112 + n + d, 78 + n / 2 + d, 46 + d, 255};
    }

    private static int[] wheatCropPx(int px, int py, int stage, int t) {
        // five stems growing from the soil, leaves widening then turning gold
        int[] stemX = {2, 5, 8, 11, 14};
        int[] heights = {5, 9, 13, 15};
        int h = heights[stage];
        int[][] stemCol = {{64, 150, 58}, {88, 168, 58}, {150, 178, 62}, {214, 186, 88}};
        int[] c = stemCol[stage];
        for (int sx = 0; sx < stemX.length; sx++) {
            int x = stemX[sx];
            int jitter = (stage < 3) ? rnd(px, py, t + sx, 2) : 0;
            if (px == x + (jitter == 0 ? 0 : (rnd(px, py, t + sx, 2) == 0 ? -1 : 1))
                    && py < h && py > 0) {
                int n = rnd(px, py, t, 9) - 4;
                return new int[] {c[0] + n, c[1] + n, c[2] + n, 255};
            }
            if (stage >= 2 && py >= h - 4 && py <= h && Math.abs(px - x) <= 1) {
                int n = rnd(px, py, t, 9) - 4;
                return new int[] {c[0] + 16 + n, c[1] + 10 + n, c[2] - 10 + n, 255}; // head
            }
        }
        return new int[] {0, 0, 0, 0};
    }

    private static int[] doorPx(int px, int py, boolean upper, int t) {
        int n = rnd(px, py, t, 13) - 6;
        boolean border = px == 0 || px == 15 || py == 0 || py == 15;
        if (border) return new int[] {66 + n, 47 + n / 2, 26, 255};
        if (upper) {
            // window in the top half, panel below
            if (py >= 9 && py <= 13 && px >= 4 && px <= 11) {
                boolean frame = py == 9 || py == 13 || px == 4 || px == 11;
                if (frame) return new int[] {66 + n, 47 + n / 2, 26, 255};
                return new int[] {186, 214, 231, 235};                          // glass
            }
            if (py >= 3 && py <= 6 && px >= 4 && px <= 11) {
                boolean inset = py == 3 || py == 6 || px == 4 || px == 11;
                return inset ? new int[] {96 + n, 68 + n / 2, 36, 255}
                             : new int[] {158 + n, 112 + n, 62 + n, 255};
            }
        } else {
            // two long recessed panels on the lower half
            boolean panelA = py >= 3 && py <= 11 && px >= 3 && px <= 6;
            boolean panelB = py >= 3 && py <= 11 && px >= 9 && px <= 12;
            if (panelA || panelB) {
                boolean edge = py == 3 || py == 11 || px == 3 || px == 6
                        || px == 9 || px == 12;
                if (py == 12 && (px == 10)) return new int[] {120, 118, 124, 255}; // handle
                return edge ? new int[] {96 + n, 68 + n / 2, 36, 255}
                            : new int[] {158 + n, 112 + n, 62 + n, 255};
            }
        }
        int band = (py % 5 == 0) ? -10 : 0;
        return new int[] {166 + n + band, 120 + n + band, 66 + n / 2 + band, 255};
    }

    private static int[] ladderPx(int px, int py, int t) {
        int n = rnd(px, py, t, 11) - 5;
        boolean rail = (px >= 2 && px <= 3) || (px >= 12 && px <= 13);
        boolean rung = (py % 5 == 2) && px >= 2 && px <= 13;
        if (rung) return new int[] {186 + n, 144 + n, 88 + n, 255};
        if (rail) return new int[] {158 + n, 118 + n, 70 + n, 255};
        return new int[] {0, 0, 0, 0};
    }

    private static int[] bedTopPx(int px, int py, boolean head, int t) {
        int n = rnd(px, py, t, 11) - 5;
        boolean border = px == 0 || px == 15 || py == 0 || py == 15;
        if (border) return new int[] {110 + n, 78 + n / 2, 44, 255};            // wood frame
        if (head && py >= 8) {
            boolean pillowEdge = py == 8 || py == 14 || px <= 1 || px >= 14;
            return pillowEdge ? new int[] {214 + n, 212 + n, 205, 255}
                              : new int[] {240 + n, 238 + n, 230, 255};         // pillow
        }
        boolean stripe = (px + py) % 6 < 2;
        return stripe ? new int[] {150 + n, 32 + n / 2, 38, 255}
                      : new int[] {178 + n, 42 + n / 2, 48, 255};               // blanket
    }

    private static int[] bedSidePx(int px, int py, int t) {
        int n = rnd(px, py, t, 11) - 5;
        boolean border = px == 0 || px == 15;
        if (border) return new int[] {110 + n, 78 + n / 2, 44, 255};
        if (py >= 9) return new int[] {178 + n, 42 + n / 2, 48, 255};           // blanket top
        int band = (py % 4 == 0) ? -12 : 0;
        return new int[] {146 + n + band, 104 + n + band, 58 + n / 2 + band, 255}; // wood base
    }

    private static int[] spawnerPx(int px, int py, int t) {
        boolean grid = px % 4 == 0 || py % 4 == 0;
        boolean node = px % 4 == 0 && py % 4 == 0;
        if (node) return new int[] {96, 102, 128, 255};
        if (grid) return new int[] {58, 62, 84, 255};
        return new int[] {22, 24, 34, 255};
    }

    // ---- computer block painters (a monitor playing a tiny Minecraft) -------

    /** Front face: dark plastic bezel around a live screen showing a mini
     *  Minecraft scene - blue sky, sun, green ground strip and a tiny player.
     *  The screen content flickers very slightly with the shared anim phase
     *  so the placed block looks alive. */
    private static int[] computerFrontPx(int px, int py, int t) {
        int n = rnd(px, py, t, 9) - 4;
        // outer bezel with a subtle highlight
        boolean bezel = px < 2 || px > 13 || py < 2 || py > 13;
        if (bezel) {
            boolean edge = px == 0 || px == 15 || py == 0 || py == 15;
            boolean hl = (px == 1 && py > 1 && py < 14) || (py == 1 && px > 1 && px < 14);
            if (edge) return new int[] {16 + n, 17 + n, 20 + n, 255};
            if (hl)   return new int[] {66 + n, 68 + n, 74 + n, 255};
            return new int[] {44 + n, 46 + n, 51 + n, 255};
        }
        // screen area (px 2..13, py 2..13): a tiny minecraft screenshot.
        // py = 0 is the tile bottom, so the sky sits at the TOP (high py).
        int f = (animPhase / 16) % 2;                       // slow 2-frame flicker
        boolean sky = py >= 8;
        if (sky) {
            boolean sun = px >= 10 && px <= 11 && py >= 11 && py <= 12;
            if (sun) return new int[] {252, 224, 80, 255};
            int shade = py >= 12 ? 0 : (py >= 10 ? 10 : 20);
            return new int[] {118 - shade + n, 178 - shade + n, 244 - shade / 2, 255};
        }
        // ground: layered grass strip, dirt, stone and a few ore pixels
        if (py == 7) return new int[] {96 + n, 168 + n, 74, 255};       // grass top
        if (py >= 5) {
            boolean ore = rnd(px, py, t + 3, 30) < 5 + f;
            return ore ? new int[] {218 + n, 176 + n, 132, 255}         // iron speck
                       : new int[] {128 + n, 92 + n, 60, 255};          // dirt
        }
        // stone with two diamond sparkles on the top row
        boolean diamond = (px == 4 && py == 2 && f == 0) || (px == 11 && py == 3);
        if (diamond) return new int[] {110 + n, 236 + n, 232, 255};
        return new int[] {96 + n, 96 + n, 100 + n, 255};
    }

    /** Side face: dark tower case - vent slits, a floppy slot and a green
     *  power LED so the block reads as electronics from every side. */
    private static int[] computerSidePx(int px, int py, int t) {
        int n = rnd(px, py, t, 7) - 3;
        boolean edge = px == 0 || px == 15 || py == 0 || py == 15;
        if (edge) return new int[] {14 + n, 15 + n, 18 + n, 255};
        // top strip: lighter lid seam (py 15 = the tile top)
        if (py >= 14) return new int[] {52 + n, 54 + n, 60 + n, 255};
        // floppy slot near the top
        if (py == 11 && px >= 3 && px <= 11) return new int[] {20 + n, 21 + n, 24 + n, 255};
        if (py == 12 && px >= 3 && px <= 11) return new int[] {72 + n, 74 + n, 80 + n, 255};
        // vent slits across the middle
        boolean vent = py >= 3 && py <= 8 && px >= 2 && px <= 13 && (px - py) % 3 == 0;
        if (vent) return new int[] {24 + n, 25 + n, 29 + n, 255};
        // power LED (bottom right)
        if (px >= 12 && px <= 13 && py == 2) return new int[] {90, 255, 120, 255};
        return new int[] {40 + n, 42 + n, 47 + n, 255};
    }

    /** Top face: case top with a compact keyboard painted on it. */
    private static int[] computerTopPx(int px, int py, int t) {
        int n = rnd(px, py, t, 7) - 3;
        boolean edge = px == 0 || px == 15 || py == 0 || py == 15;
        if (edge) return new int[] {14 + n, 15 + n, 18 + n, 255};
        // keyboard plate
        boolean kb = px >= 2 && px <= 13 && py >= 4 && py <= 12;
        if (kb) {
            boolean key = (px >= 3 && px <= 12 && py >= 5 && py <= 7 && (px % 2 == 0 || py == 6))
                       || (px >= 3 && px <= 12 && py == 9);
            if (key) return new int[] {118 + n, 120 + n, 128 + n, 255};
            return new int[] {64 + n, 66 + n, 72 + n, 255};
        }
        return new int[] {40 + n, 42 + n, 47 + n, 255};
    }

    /** Crack masks for the ten destroy stages. Stage 0 is a few short hair
     *  cracks; every later stage extends the previous one with more and
     *  longer random walks, so the overlay visibly accumulates. */
    private static final boolean[][] CRACK_MASK = buildCrackMasks();

    /** Test/QA access to the raw painter (pure CPU, no OpenGL needed). */
    /** QA accessor: one atlas pixel {r,g,b,a} as painted (overrides applied). */
    public static int[] tileColorForTest(int tile, int px, int py) {
        return tileColor(tile, px, py);
    }

    // ---- Mob skins (textured mobs, sampled by MobRenderer) ---------------------
    // Painted per 16x16 tile; the mob's FRONT face is the tile's face feature
    // (eyes / snout / mouth), painted as seen by a viewer standing in front
    // of the mob: px 0 = the mob's right side, py 15 = the top of the head.

    private static int[] mobPx(int t, int px, int py) {
        int n = rnd(px, py, t, 15) - 7;
        switch (t) {

            // ---- pig: pink skin, snout, gentle speckle --------------------
            case T_MOB_PIG_BODY: {
                int s = (int) (smooth(px, py, t + 5, 4) * 10) - 5;
                return new int[] {236 + n + s / 2, 163 + n + s / 2, 168 + n + s / 2, 255};
            }
            case T_MOB_PIG_FACE: {
                // eyes: white + dark pairs near the top corners
                boolean eyeWhite = (py >= 9 && py <= 11)
                        && ((px >= 2 && px <= 3) || (px >= 12 && px <= 13));
                boolean eyePupil = (py >= 9 && py <= 11)
                        && ((px >= 4 && px <= 5) || (px >= 10 && px <= 11));
                if (eyePupil) return new int[] {36 + n / 2, 30 + n / 2, 32 + n / 2, 255};
                if (eyeWhite) return new int[] {240 + n / 2, 238 + n / 2, 236 + n / 2, 255};
                return pigSkin(px, py, t, n);
            }
            case T_MOB_PIG_HEAD:
                return pigSkin(px, py, t, n);
            case T_MOB_PIG_SNOUT: {
                // big snout plate with two dark nostrils
                boolean nostril = py >= 4 && py <= 8
                        && ((px >= 3 && px <= 4) || (px >= 11 && px <= 12));
                if (nostril) return new int[] {120 + n / 2, 62 + n / 2, 66 + n / 2, 255};
                return new int[] {224 + n, 136 + n, 142 + n, 255};
            }
            case T_MOB_PIG_LEG: {
                if (py <= 2) return new int[] {198 + n, 118 + n, 124 + n, 255};  // hoof
                return pigSkin(px, py, t, n);
            }

            // ---- sheep: fluffy wool + tan face -----------------------------
            case T_MOB_SHEEP_WOOL: {
                int f = (int) (smooth(px, py, t + 9, 3) * 18) - 9;
                return new int[] {230 + n + f, 228 + n + f, 222 + n + f, 255};
            }
            case T_MOB_SHEEP_FACE: {
                boolean woolRing = py >= 12 || px <= 1 || px >= 14;
                if (woolRing) return woolClump(px, py, t, n);
                boolean eye = py >= 8 && py <= 9
                        && ((px >= 3 && px <= 4) || (px >= 11 && px <= 12));
                if (eye) return new int[] {30 + n / 2, 26 + n / 2, 24 + n / 2, 255};
                boolean pinkNose = py <= 3 && px >= 6 && px <= 9;
                if (pinkNose) return new int[] {186 + n, 140 + n, 130 + n, 255};
                return new int[] {168 + n, 134 + n, 102 + n, 255};
            }
            case T_MOB_SHEEP_LEG: {
                if (py <= 1) return new int[] {104 + n, 82 + n, 64 + n, 255};   // hoof
                if (py >= 13) return woolClump(px, py, t, n);                   // wool cuff
                return new int[] {150 + n, 120 + n, 94 + n, 255};
            }

            // ---- cow: dark hide + white patches ----------------------------
            case T_MOB_COW_HIDE: {
                boolean patch = smooth(px, py, t + 17, 5) > 0.62f;
                if (patch) return new int[] {222 + n, 218 + n, 212 + n, 255};
                return new int[] {84 + n, 60 + n, 46 + n, 255};
            }
            case T_MOB_COW_FACE: {
                boolean eye = py >= 8 && py <= 9
                        && ((px >= 1 && px <= 3) || (px >= 12 && px <= 14));
                if (eye) return new int[] {24 + n / 2, 20 + n / 2, 18 + n / 2, 255};
                boolean blaze = px >= 5 && px <= 10 && py >= 6;                 // white blaze
                if (blaze) return new int[] {218 + n, 214 + n, 208 + n, 255};
                boolean muzzle = py <= 4;
                if (muzzle) {
                    boolean nostril = py >= 1 && py <= 3
                            && ((px >= 2 && px <= 3) || (px >= 12 && px <= 13));
                    if (nostril) return new int[] {88 + n / 2, 62 + n / 2, 52 + n / 2, 255};
                    return new int[] {176 + n, 148 + n, 130 + n, 255};
                }
                return cowHide(px, py, t, n);
            }
            case T_MOB_COW_HEAD: {
                boolean patch = smooth(px, py, t + 23, 4) > 0.55f;
                if (patch) return new int[] {222 + n, 218 + n, 212 + n, 255};
                return cowHide(px, py, t, n);
            }
            case T_MOB_COW_LEG: {
                if (py <= 2) return new int[] {56 + n, 42 + n, 34 + n, 255};    // hoof
                return cowHide(px, py, t, n);
            }

            // ---- chicken: white feathers + beak ------------------------------
            case T_MOB_CHICK_BODY: {
                boolean ridge = py % 4 == 2 && rnd(px, py, t + 3, 3) > 0;
                return ridge ? new int[] {206 + n, 204 + n, 198 + n, 255}
                             : new int[] {238 + n / 2, 236 + n / 2, 230 + n / 2, 255};
            }
            case T_MOB_CHICK_FACE: {
                boolean eye = py >= 8 && py <= 9
                        && ((px >= 3 && px <= 4) || (px >= 11 && px <= 12));
                if (eye) return new int[] {26 + n / 2, 24 + n / 2, 22 + n / 2, 255};
                return chickenFeather(px, py, t, n);
            }
            case T_MOB_CHICK_BEAK: {
                if (py == 0) return new int[] {196 + n, 142 + n, 44 + n, 255};
                return new int[] {232 + n, 178 + n, 64 + n, 255};
            }
            case T_MOB_CHICK_WING: {
                boolean ridge = py % 3 == 1;
                return ridge ? new int[] {210 + n, 208 + n, 202 + n, 255}
                             : chickenFeather(px, py, t, n);
            }
            case T_MOB_CHICK_LEG: {
                boolean scale = py % 2 == 0 && rnd(px, py, t + 7, 3) > 1;
                return scale ? new int[] {186 + n, 132 + n, 48 + n, 255}
                             : new int[] {216 + n, 164 + n, 66 + n, 255};
            }

            // ---- creeper: camo green + iconic face ----------------------------
            case T_MOB_CREEPER: {
                float c = smooth(px, py, t + 11, 3) * 0.55f
                        + rnd(px, py, t + 29, 100) / 100f * 0.45f;
                if (c > 0.72f) return new int[] {114 + n, 206 + n, 106 + n, 255};  // bright
                if (c > 0.5f) return new int[] {78 + n, 172 + n, 74 + n, 255};     // mid
                if (c > 0.3f) return new int[] {50 + n, 140 + n, 52 + n, 255};     // shade
                return new int[] {26 + n, 96 + n, 34 + n, 255};                    // deep
            }
            case T_MOB_CREEPER_FACE: {
                boolean eye = py >= 8 && py <= 11
                        && ((px >= 2 && px <= 5) || (px >= 10 && px <= 13));
                boolean mouthTop = py >= 6 && py <= 7 && px >= 6 && px <= 9;
                boolean mouthWide = py >= 0 && py <= 5 && px >= 4 && px <= 11;
                if (eye || mouthTop || mouthWide) return new int[] {14, 20, 14, 255};
                return creeperCamo(px, py, t, n);
            }

            // ---- zombie: green skin, torn teal shirt, indigo pants -------------
            case T_MOB_ZOMBIE_HEAD:
                return zombieSkin(px, py, t, n);
            case T_MOB_ZOMBIE_FACE: {
                boolean eye = py >= 8 && py <= 9
                        && ((px >= 2 && px <= 4) || (px >= 11 && px <= 13));
                if (eye) return new int[] {16 + n / 2, 30 + n / 2, 18 + n / 2, 255};
                boolean mouth = py >= 3 && py <= 4 && px >= 6 && px <= 9;
                if (mouth) return new int[] {26 + n / 2, 44 + n / 2, 28 + n / 2, 255};
                return zombieSkin(px, py, t, n);
            }
            case T_MOB_ZOMBIE_SHIRT: {
                boolean rip = rnd(px, py, t + 13, 29) == 0;   // torn holes
                if (rip) return new int[] {64 + n, 96 + n, 88 + n, 255};
                return new int[] {46 + n, 128 + n, 134 + n, 255};
            }
            case T_MOB_ZOMBIE_PANTS: {
                boolean rip = rnd(px, py, t + 31, 33) == 0;
                if (rip) return new int[] {78 + n, 70 + n, 96 + n, 255};
                return new int[] {54 + n, 48 + n, 116 + n, 255};
            }
            case T_MOB_ZOMBIE_ARM:
                return zombieSkin(px, py, t, n);

            // ---- skeleton: bone + skull + ribs ---------------------------------
            case T_MOB_BONE: {
                boolean joint = py % 5 == 0;
                return joint ? new int[] {172 + n, 172 + n, 164 + n, 255}
                             : new int[] {206 + n, 206 + n, 198 + n, 255};
            }
            case T_MOB_SKULL_FACE: {
                boolean socket = py >= 7 && py <= 9
                        && ((px >= 2 && px <= 5) || (px >= 10 && px <= 13));
                if (socket) return new int[] {28 + n / 2, 28 + n / 2, 30 + n / 2, 255};
                boolean nose = py >= 5 && py <= 6 && px >= 7 && px <= 8;
                if (nose) return new int[] {60 + n / 2, 58 + n / 2, 58 + n / 2, 255};
                boolean teethLine = py <= 2 && (px == 5 || px == 7 || px == 8 || px == 10);
                if (teethLine) return new int[] {140 + n, 138 + n, 132 + n, 255};
                return new int[] {212 + n, 212 + n, 206 + n, 255};
            }
            case T_MOB_SKULL_HEAD:
                return new int[] {206 + n, 206 + n, 200 + n, 255};
            case T_MOB_RIBS: {
                boolean rib = py % 4 == 3;
                boolean spine = px >= 7 && px <= 8;
                if (rib) return new int[] {128 + n, 126 + n, 122 + n, 255};
                if (spine) return new int[] {182 + n, 182 + n, 176 + n, 255};
                return new int[] {208 + n, 206 + n, 200 + n, 255};
            }

            // ---- spider: dark fur + red glowing eyes ---------------------------
            case T_MOB_SPIDER_FUR: {
                boolean hair = rnd(px, py, t + 19, 11) == 0;
                return hair ? new int[] {22 + n / 2, 16 + n / 2, 14 + n / 2, 255}
                            : new int[] {40 + n, 32 + n, 30 + n, 255};
            }
            case T_MOB_SPIDER_HEAD:
                return new int[] {50 + n, 40 + n, 36 + n, 255};
            case T_MOB_SPIDER_FACE: {
                boolean eyeBig = py >= 8 && py <= 10
                        && ((px >= 2 && px <= 4) || (px >= 11 && px <= 13));
                if (eyeBig) {
                    boolean glint = (px == 3 || px == 12) && py == 9;
                    return glint ? new int[] {255, 130, 110, 255}
                                 : new int[] {222, 44, 32, 255};
                }
                boolean eyeSmall = py >= 4 && py <= 5
                        && ((px >= 5 && px <= 6) || (px >= 9 && px <= 10));
                if (eyeSmall) return new int[] {160, 24, 18, 255};
                return spiderFur(px, py, t, n);
            }

            // ---- wolf: grey fur, dark muzzle/tail ------------------------------
            case T_MOB_WOLF_FUR: {
                int f = (int) (smooth(px, py, t + 27, 4) * 14) - 7;
                return new int[] {176 + n + f, 172 + n + f, 166 + n + f, 255};
            }
            case T_MOB_WOLF_FACE: {
                boolean eye = py >= 9 && py <= 10
                        && ((px >= 3 && px <= 4) || (px >= 11 && px <= 12));
                if (eye) return new int[] {28 + n / 2, 26 + n / 2, 24 + n / 2, 255};
                boolean muzzle = py <= 6;
                if (muzzle) {
                    boolean nose = py <= 2 && px >= 6 && px <= 9;
                    if (nose) return new int[] {52 + n / 2, 48 + n / 2, 46 + n / 2, 255};
                    return new int[] {150 + n, 146 + n, 140 + n, 255};
                }
                return wolfFur(px, py, t, n);
            }
            case T_MOB_WOLF_DARK:
                return new int[] {112 + n, 108 + n, 102 + n, 255};

            // ---- villager: brown robe + big nose face ---------------------------
            case T_MOB_VILLAGER_ROBE: {
                boolean fold = px % 5 == 2;
                return fold ? new int[] {86 + n, 62 + n, 44 + n, 255}
                            : new int[] {106 + n, 76 + n, 54 + n, 255};
            }
            case T_MOB_VILLAGER_SKIN:
                return new int[] {192 + n, 148 + n, 114 + n, 255};
            case T_MOB_VILLAGER_FACE: {
                boolean brow = py >= 11 && py <= 12 && px >= 3 && px <= 12;
                if (brow) return new int[] {64 + n / 2, 46 + n / 2, 34 + n / 2, 255};
                boolean eye = py >= 8 && py <= 9
                        && ((px >= 3 && px <= 4) || (px >= 11 && px <= 12));
                if (eye) return new int[] {52 + n / 2, 68 + n / 2, 44 + n / 2, 255};
                boolean mouth = py == 3 && px >= 6 && px <= 9;
                if (mouth) return new int[] {110 + n, 74 + n, 58 + n, 255};
                return villagerSkin(px, py, t, n);
            }

            default:
                return new int[] {255, 0, 255, 255};
        }
    }

    /** Pig pink with a soft smooth mottle. */
    private static int[] pigSkin(int px, int py, int t, int n) {
        int s = (int) (smooth(px, py, t + 5, 4) * 10) - 5;
        return new int[] {236 + n + s / 2, 163 + n + s / 2, 168 + n + s / 2, 255};
    }

    /** Sheep wool clump (fluffier than the block wool). */
    private static int[] woolClump(int px, int py, int t, int n) {
        int f = (int) (smooth(px, py, t + 9, 3) * 18) - 9;
        return new int[] {230 + n + f, 228 + n + f, 222 + n + f, 255};
    }

    /** Cow hide base (dark brown, patches painted by the caller). */
    private static int[] cowHide(int px, int py, int t, int n) {
        return new int[] {84 + n, 60 + n, 46 + n, 255};
    }

    /** Chicken feather base. */
    private static int[] chickenFeather(int px, int py, int t, int n) {
        return new int[] {238 + n / 2, 236 + n / 2, 230 + n / 2, 255};
    }

    /** Creeper camo base. */
    private static int[] creeperCamo(int px, int py, int t, int n) {
        float c = smooth(px, py, t + 11, 3) * 0.55f
                + rnd(px, py, t + 29, 100) / 100f * 0.45f;
        if (c > 0.72f) return new int[] {114 + n, 206 + n, 106 + n, 255};
        if (c > 0.5f) return new int[] {78 + n, 172 + n, 74 + n, 255};
        if (c > 0.3f) return new int[] {50 + n, 140 + n, 52 + n, 255};
        return new int[] {26 + n, 96 + n, 34 + n, 255};
    }

    /** Zombie green skin. */
    private static int[] zombieSkin(int px, int py, int t, int n) {
        int s = (int) (smooth(px, py, t + 41, 5) * 14) - 7;
        return new int[] {74 + n + s, 142 + n + s, 86 + n + s, 255};
    }

    /** Spider fur base. */
    private static int[] spiderFur(int px, int py, int t, int n) {
        boolean hair = rnd(px, py, t + 19, 11) == 0;
        return hair ? new int[] {22 + n / 2, 16 + n / 2, 14 + n / 2, 255}
                    : new int[] {40 + n, 32 + n, 30 + n, 255};
    }

    /** Wolf fur base. */
    private static int[] wolfFur(int px, int py, int t, int n) {
        int f = (int) (smooth(px, py, t + 27, 4) * 14) - 7;
        return new int[] {176 + n + f, 172 + n + f, 166 + n + f, 255};
    }

    /** Villager skin base. */
    private static int[] villagerSkin(int px, int py, int t, int n) {
        return new int[] {192 + n, 148 + n, 114 + n, 255};
    }

    private static boolean[][] buildCrackMasks() {
        boolean[][] masks = new boolean[10][TILE * TILE];
        java.util.Random r = new java.util.Random(0xC0FFEE);
        // Pool of already-cracked pixels: new walkers branch off existing
        // cracks, so the network stays CONNECTED like the classic overlays
        // instead of scattering unrelated diagonal smudges.
        java.util.List<int[]> seeds = new java.util.ArrayList<>();
        seeds.add(new int[] {8, 8});
        for (int s = 0; s < 10; s++) {
            boolean[] m = masks[s];
            if (s > 0) System.arraycopy(masks[s - 1], 0, m, 0, m.length);
            int walks = 1 + s / 4;                       // a new fissure now and then
            for (int w = 0; w < walks; w++) {
                int[] from = seeds.get(r.nextInt(seeds.size()));
                int x = from[0], y = from[1];
                int dx = r.nextInt(3) - 1, dy = r.nextInt(3) - 1;
                if (dx == 0 && dy == 0) dx = 1;
                int len = 5 + s;                          // longer cracks as it grows
                for (int i = 0; i < len; i++) {
                    if (x >= 0 && x < TILE && y >= 0 && y < TILE) {
                        m[y * TILE + x] = true;
                        seeds.add(new int[] {x, y});
                        if (seeds.size() > 260) seeds.remove(0);
                        // the very last stages widen the main fissures a touch
                        if (s >= 7 && r.nextInt(6) == 0) {
                            int nx = x + (r.nextBoolean() ? 1 : -1);
                            if (nx >= 0 && nx < TILE) m[y * TILE + nx] = true;
                        }
                    }
                    if (r.nextInt(6) == 0) dx = r.nextInt(3) - 1;   // mostly straight runs
                    if (r.nextInt(6) == 0) dy = r.nextInt(3) - 1;
                    if (dx == 0 && dy == 0) dx = r.nextBoolean() ? 1 : -1;
                    x += dx;
                    y += dy;
                }
            }
        }
        return masks;
    }

    // ---- Content-expansion sprite maps (row 0 = visual top) --------------------

    private static final Map<Character, int[]> MEAT_RAW_PAL = new HashMap<>();
    private static final Map<Character, int[]> MEAT_COOK_PAL = new HashMap<>();
    private static final Map<Character, int[]> MUTTON_RAW_PAL = new HashMap<>();
    private static final Map<Character, int[]> BEEF_RAW_PAL = new HashMap<>();
    private static final Map<Character, int[]> STEAK_PAL = new HashMap<>();
    private static final Map<Character, int[]> LEATHER_PAL = new HashMap<>();
    private static final Map<Character, int[]> CHICKEN_RAW_PAL = new HashMap<>();
    private static final Map<Character, int[]> CHICKEN_COOK_PAL = new HashMap<>();
    private static final Map<Character, int[]> CARROT_PAL = new HashMap<>();
    private static final Map<Character, int[]> POTATO_PAL = new HashMap<>();
    private static final Map<Character, int[]> BAKED_POTATO_PAL = new HashMap<>();
    private static final Map<Character, int[]> MELON_SLICE_PAL = new HashMap<>();
    private static final Map<Character, int[]> GOLDEN_APPLE_PAL = new HashMap<>();
    private static final Map<Character, int[]> COOKIE_PAL = new HashMap<>();
    private static final Map<Character, int[]> ROTTEN_PAL = new HashMap<>();
    private static final Map<Character, int[]> COAL_PAL = new HashMap<>();
    private static final Map<Character, int[]> GOLD_INGOT_PAL = new HashMap<>();
    private static final Map<Character, int[]> DIAMOND_GEM_PAL = new HashMap<>();
    private static final Map<Character, int[]> EMERALD_GEM_PAL = new HashMap<>();
    private static final Map<Character, int[]> REDSTONE_PAL = new HashMap<>();
    private static final Map<Character, int[]> GUNPOWDER_PAL = new HashMap<>();
    private static final Map<Character, int[]> LAPIS_PAL = new HashMap<>();
    private static final Map<Character, int[]> FLINT_PAL = new HashMap<>();
    private static final Map<Character, int[]> CLAY_BALL_PAL = new HashMap<>();
    private static final Map<Character, int[]> BRICK_ITEM_PAL = new HashMap<>();
    private static final Map<Character, int[]> PAPER_PAL = new HashMap<>();
    private static final Map<Character, int[]> BOOK_PAL = new HashMap<>();
    private static final Map<Character, int[]> STRING_PAL = new HashMap<>();
    private static final Map<Character, int[]> BONE_PAL = new HashMap<>();
    private static final Map<Character, int[]> FEATHER_PAL = new HashMap<>();
    private static final Map<Character, int[]> WHEAT_PAL = new HashMap<>();
    private static final Map<Character, int[]> SEEDS_PAL = new HashMap<>();
    private static final Map<Character, int[]> DANDELION_PAL = new HashMap<>();
    private static final Map<Character, int[]> MUSHROOM_RED_PAL = new HashMap<>();
    private static final Map<Character, int[]> MUSHROOM_BROWN_PAL = new HashMap<>();
    private static final Map<Character, int[]> SAPLING_PAL = new HashMap<>();
    private static final Map<Character, int[]> DEAD_BUSH_PAL = new HashMap<>();

    static {
        MEAT_RAW_PAL.put('M', new int[] {236, 124, 124});
        MEAT_RAW_PAL.put('F', new int[] {248, 208, 196});
        MEAT_COOK_PAL.put('M', new int[] {176, 104, 56});
        MEAT_COOK_PAL.put('F', new int[] {222, 168, 110});
        MUTTON_RAW_PAL.put('M', new int[] {214, 106, 116});
        MUTTON_RAW_PAL.put('F', new int[] {238, 186, 180});
        BEEF_RAW_PAL.put('M', new int[] {198, 78, 70});
        BEEF_RAW_PAL.put('F', new int[] {236, 158, 150});
        STEAK_PAL.put('M', new int[] {148, 84, 44});
        STEAK_PAL.put('F', new int[] {198, 132, 76});
        LEATHER_PAL.put('M', new int[] {158, 104, 56});
        LEATHER_PAL.put('F', new int[] {190, 136, 82});
        CHICKEN_RAW_PAL.put('M', new int[] {238, 168, 150});
        CHICKEN_RAW_PAL.put('F', new int[] {248, 210, 196});
        CHICKEN_COOK_PAL.put('M', new int[] {196, 126, 62});
        CHICKEN_COOK_PAL.put('F', new int[] {230, 178, 108});
        for (Map<Character, int[]> p : new Map[] {MEAT_RAW_PAL, MEAT_COOK_PAL,
                MUTTON_RAW_PAL, BEEF_RAW_PAL, STEAK_PAL, LEATHER_PAL,
                CHICKEN_RAW_PAL, CHICKEN_COOK_PAL}) {
            p.put('N', new int[] {238, 234, 224});
            p.put('n', new int[] {196, 190, 176});
            p.put('m', new int[] {190, 96, 92});
        }
        MEAT_COOK_PAL.put('m', new int[] {140, 80, 40});
        MUTTON_RAW_PAL.put('m', new int[] {172, 82, 90});
        BEEF_RAW_PAL.put('m', new int[] {150, 54, 48});
        STEAK_PAL.put('m', new int[] {112, 60, 30});
        LEATHER_PAL.put('m', new int[] {122, 76, 38});
        CHICKEN_RAW_PAL.put('m', new int[] {200, 130, 112});
        CHICKEN_COOK_PAL.put('m', new int[] {160, 98, 44});
        CARROT_PAL.put('O', new int[] {236, 132, 42});
        CARROT_PAL.put('G', new int[] {88, 158, 58});
        CARROT_PAL.put('g', new int[] {62, 118, 40});
        POTATO_PAL.put('B', new int[] {198, 152, 96});
        POTATO_PAL.put('b', new int[] {148, 108, 62});
        BAKED_POTATO_PAL.put('B', new int[] {222, 170, 108});
        BAKED_POTATO_PAL.put('b', new int[] {166, 118, 64});
        MELON_SLICE_PAL.put('R', new int[] {214, 52, 44});
        MELON_SLICE_PAL.put('r', new int[] {150, 30, 26});
        MELON_SLICE_PAL.put('w', new int[] {60, 44, 20});
        MELON_SLICE_PAL.put('G', new int[] {86, 150, 52});
        GOLDEN_APPLE_PAL.put('Y', new int[] {252, 222, 88});
        GOLDEN_APPLE_PAL.put('y', new int[] {208, 164, 36});
        GOLDEN_APPLE_PAL.put('B', new int[] {108, 82, 44});
        GOLDEN_APPLE_PAL.put('b', new int[] {86, 62, 32});
        GOLDEN_APPLE_PAL.put('G', new int[] {98, 168, 62});
        GOLDEN_APPLE_PAL.put('g', new int[] {72, 128, 44});
        COOKIE_PAL.put('B', new int[] {214, 152, 74});
        COOKIE_PAL.put('b', new int[] {96, 58, 28});
        ROTTEN_PAL.put('R', new int[] {148, 112, 62});
        ROTTEN_PAL.put('g', new int[] {92, 120, 44});
        COAL_PAL.put('F', new int[] {44, 44, 46});
        COAL_PAL.put('f', new int[] {22, 22, 24});
        GOLD_INGOT_PAL.put('Y', new int[] {250, 214, 64});
        GOLD_INGOT_PAL.put('y', new int[] {196, 146, 30});
        GOLD_INGOT_PAL.put('w', new int[] {255, 240, 150});
        DIAMOND_GEM_PAL.put('L', new int[] {168, 244, 236});
        DIAMOND_GEM_PAL.put('M', new int[] {80, 210, 200});
        EMERALD_GEM_PAL.put('L', new int[] {110, 236, 150});
        EMERALD_GEM_PAL.put('M', new int[] {34, 180, 92});
        REDSTONE_PAL.put('F', new int[] {200, 28, 20});
        REDSTONE_PAL.put('f', new int[] {130, 10, 8});
        GUNPOWDER_PAL.put('F', new int[] {110, 110, 112});
        GUNPOWDER_PAL.put('f', new int[] {70, 70, 72});
        LAPIS_PAL.put('F', new int[] {38, 86, 166});
        LAPIS_PAL.put('f', new int[] {22, 52, 110});
        FLINT_PAL.put('F', new int[] {64, 66, 70});
        FLINT_PAL.put('f', new int[] {36, 38, 42});
        CLAY_BALL_PAL.put('A', new int[] {158, 166, 182});
        CLAY_BALL_PAL.put('a', new int[] {112, 122, 140});
        CLAY_BALL_PAL.put('f', new int[] {128, 136, 152});
        BRICK_ITEM_PAL.put('R', new int[] {190, 86, 62});
        BRICK_ITEM_PAL.put('r', new int[] {150, 60, 40});
        BRICK_ITEM_PAL.put('f', new int[] {186, 178, 170});
        PAPER_PAL.put('W', new int[] {244, 244, 240});
        PAPER_PAL.put('w', new int[] {196, 196, 190});
        BOOK_PAL.put('R', new int[] {168, 44, 40});
        BOOK_PAL.put('b', new int[] {90, 26, 24});
        STRING_PAL.put('S', new int[] {232, 228, 214});
        BONE_PAL.put('N', new int[] {238, 234, 224});
        BONE_PAL.put('n', new int[] {198, 192, 178});
        FEATHER_PAL.put('W', new int[] {240, 240, 244});
        FEATHER_PAL.put('w', new int[] {204, 206, 212});
        FEATHER_PAL.put('H', new int[] {190, 160, 110});
        WHEAT_PAL.put('Y', new int[] {222, 178, 58});
        WHEAT_PAL.put('y', new int[] {160, 120, 40});
        SEEDS_PAL.put('f', new int[] {110, 134, 48});
        DANDELION_PAL.put('Y', new int[] {244, 222, 52});
        DANDELION_PAL.put('G', new int[] {76, 140, 48});
        MUSHROOM_RED_PAL.put('R', new int[] {204, 44, 36});
        MUSHROOM_RED_PAL.put('W', new int[] {238, 238, 232});
        MUSHROOM_BROWN_PAL.put('B', new int[] {150, 108, 74});
        MUSHROOM_BROWN_PAL.put('W', new int[] {228, 222, 210});
        SAPLING_PAL.put('G', new int[] {88, 158, 60});
        SAPLING_PAL.put('B', new int[] {124, 92, 52});
        DEAD_BUSH_PAL.put('T', new int[] {146, 104, 52});
    }

    private static final String[] MAP_MEAT = {
        "................",
        "................",
        "......MMMMM.....",
        ".....MMMMMMM....",
        "....MMMMMMMMM...",
        "...MMMMMMMMMMM..",
        "...MmMMMMMMMMM..",
        "...MmMMMMMMMM...",
        "...MmMMMMMMM....",
        "....MmMMMMM.....",
        "....FFMMMM......",
        "...nFF..........",
        "..nNn...........",
        ".nNn............",
        ".nn.............",
        "................"
    };

    private static final String[] MAP_DRUMSTICK = {
        "................",
        "................",
        ".....MMMMM......",
        "....MFFFFFFM....",
        "....MFFFFFFM....",
        "....MFFFFFFM....",
        "....MFFFFFM.....",
        ".....MFFFM......",
        "......MFM.......",
        ".......Mn.......",
        "......nNn.......",
        ".....nNn........",
        "....Nn..........",
        "...Nn...........",
        "..nn............",
        "................"
    };

    private static final String[] MAP_CARROT = {
        "................",
        "..........gG....",
        ".........gGg....",
        "........gGg.....",
        ".......gG.......",
        "......gG........",
        ".....OGO........",
        "....OGGO........",
        "...OGGO.........",
        "..OGGO..........",
        "..OGO...........",
        ".OGO............",
        ".OO.............",
        ".O..............",
        "................",
        "................"
    };

    private static final String[] MAP_POTATO = {
        "................",
        "................",
        "................",
        "................",
        "......BBBB......",
        "....BBBBBBBB....",
        "...BBBBBBBBBB...",
        "...BbBBBBBBBB...",
        "...BBBBbBBBBB...",
        "...BBBBBBBBBB...",
        "....BBBBBBBB....",
        ".....BBBBBB.....",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_MELON_SLICE = {
        "................",
        "................",
        "......RRRR......",
        "....RRRRRRRR....",
        "...RRwRRwRRRR...",
        "..RRRRRRRRRRrr..",
        "..RRwRRRRwRRrr..",
        ".RRRRRRRRRRRrr..",
        ".RRwRRwRRRRrr...",
        ".GRRRRRRRRrr....",
        "..GGRRRRRrr.....",
        "...GGGGrrr......",
        "....GGGG........",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_GOLDEN_APPLE = {
        "................",
        "......bB........",
        ".....bB.g.......",
        "......bBgG......",
        "....YYYYYYYY....",
        "...YYYYYYYYYY...",
        "..YYyYYYYYYYYY..",
        "..YYyYYYYYYYYY..",
        "..YYyYYYYYYYYY..",
        "..YYyYYYYYYYYY..",
        "...YYYYYYYYYY...",
        "...YYYYYYYYYY...",
        "....YYYYYYYY....",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_COOKIE = {
        "................",
        "................",
        ".....BBBBBB.....",
        "....BBBBBBBB....",
        "...BBbBBBBBBB...",
        "...BBBBBBbBBB...",
        "..BBBbBBBBBBB...",
        "..BBBBBBBBbBB...",
        "..BBbBBBBBBBB...",
        "..BBBBBBBBBB....",
        "...BBBbBBBBB....",
        "....BBBBBBBB....",
        ".....BBBBBB.....",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_ROTTEN = {
        "................",
        "................",
        "....RRRR.RR.....",
        "...RRRRRRRRR....",
        "..RRgRRRRgRRR...",
        "..RRRRRgRRRRR...",
        "..RgRRRRRRRgR...",
        "..RRRRgRRRRRR...",
        "...RRRRRRgRR....",
        "...RgRRRRRRR....",
        "....RRRgRRR.....",
        ".....RRRRR......",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_COAL = {
        "................",
        "................",
        "................",
        "................",
        "....ffFFf.......",
        "...fFFFFFff.....",
        "..fFFFFFFFf.....",
        "..fFFfFFFFFF....",
        "..fFFFFFFFf.....",
        "...fFFFFFFf.....",
        "....ffFFFf......",
        "......ff........",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_INGOT = {
        "................",
        "................",
        "................",
        "................",
        "................",
        "....wwwwwwww....",
        "...wYYYYYYYYw...",
        "..wYYyYYYYYYYw..",
        "..wYyYYYYYYYYw..",
        "..wYYYYYYYYYw...",
        "...wyyyyyyyyw...",
        "....wwwwwwww....",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_GEM = {
        "................",
        "................",
        "................",
        "....LLLLLLL.....",
        "...LMLLLLLML....",
        "..LMLLLLLLLML...",
        "..LLLLLLLLLLL...",
        "..LLLLLLLLLLL...",
        "...LLLLLLLLL....",
        "....LLLLLLL.....",
        ".....LLLLL......",
        "......LLL.......",
        ".......L........",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_DUST = {
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "......ff........",
        "....ffFFff......",
        "...fFFFFFFf.....",
        "..fFFFFFFFf.....",
        ".fFFFFFFFFFFf...",
        ".fFFFFFFFFFFf...",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_LAPIS = {
        "................",
        "................",
        "................",
        "................",
        "...ff..fff......",
        "..fFFffFFFf.....",
        "..fFFFFFFFf.....",
        "...ffFFffFFf....",
        "..fFFFffFFFf....",
        "..fFFFFFFFFf....",
        "...ffFFFff......",
        "................",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_FLINT = {
        "................",
        "................",
        "................",
        "................",
        "......ff........",
        ".....fFFf.......",
        "....fFFFFf......",
        "...fFFFFFFf.....",
        "...fFFFFFFFf....",
        "....fFFFFFFf....",
        ".....fFFFFf.....",
        "......fFFf......",
        ".......ff.......",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_CLAY_BALL = {
        "................",
        "................",
        "................",
        "................",
        "................",
        "......fff.......",
        "....ffAAAf......",
        "...fAAAAAAf.....",
        "..fAAAAAAAAf....",
        "..fAAAAAAAAf....",
        "..fAaAAAAAAf....",
        "...fAAAAAAf.....",
        "....ffAAff......",
        "......ff........",
        "................",
        "................"
    };

    private static final String[] MAP_BRICK_ITEM = {
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "....ffffffff....",
        "....fRRRRRRf....",
        "....fRRrRRRf....",
        "....fRRRRRRf....",
        "....ffffffff....",
        "................",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_PAPER = {
        "................",
        "................",
        "................",
        "................",
        "...wwwwwwwwww...",
        "...wWWWWWWWWw...",
        "...wWWWWWWWWw...",
        "...wWWWWWWWWw...",
        "...wWWWWWWWWw...",
        "...wWWWWWWWWw...",
        "...wWWWWWWWWw...",
        "...wwwwwwwwww...",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_BOOK = {
        "................",
        "................",
        "................",
        "................",
        "...bRRRRRRRRb...",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRRb..",
        "...bRRRRRRRRb...",
        "...bbbbbbbbbb...",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_STRING = {
        "................",
        "................",
        "................",
        "................",
        "....SSS...SSS...",
        "...S...S.S...S..",
        "..S.....S.....S.",
        "..S.....S.....S.",
        "..S.....S.....S.",
        "...S...S.S...S..",
        "....SSS...SSS...",
        "................",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_BONE = {
        "................",
        "................",
        "................",
        "................",
        "..........NN....",
        ".........NNNN...",
        "........NNNNNN..",
        ".......NNNNNN...",
        "......NNNNNN....",
        ".....NNNNNN.....",
        "....NNNNNN......",
        "...NNNNNNN......",
        "..NNNNNN........",
        ".NNNNN..........",
        ".NNN............",
        "................"
    };

    private static final String[] MAP_FEATHER = {
        "................",
        "................",
        "..........WW....",
        ".........WWWW...",
        "........WWWWWW..",
        ".......WWWWWWW..",
        "......WWWWWWW...",
        ".....WWWWWWW....",
        "....WWWWWWW.....",
        "....WWWWWW......",
        "...WWWWWWw......",
        "...WWWWWw.......",
        "....WWw.........",
        ".....wH.........",
        ".....H..........",
        "................"
    };

    private static final String[] MAP_WHEAT = {
        "................",
        "......Y.Y.Y.....",
        ".....YYYYYYY....",
        "......YYYYY.....",
        ".....YYYYYYY....",
        "......YYYYY.....",
        ".....YYYYYYY....",
        "......yyy.......",
        ".......y........",
        ".......y........",
        ".......y........",
        ".......y........",
        ".......y........",
        ".......y........",
        "................",
        "................"
    };

    private static final String[] MAP_SEEDS = {
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "......f.f.......",
        "....f...f.......",
        "...f..f....f....",
        ".....f...f......",
        "...f....f...f...",
        "................",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_DANDELION = {
        "................",
        "................",
        "................",
        "........YYY.....",
        ".......YYYYY....",
        ".......YYYYY....",
        "........YYY.....",
        ".........G......",
        ".........G......",
        ".....G...G......",
        "......G..G.G....",
        ".........GG.....",
        ".........G......",
        ".........G......",
        "................",
        "................"
    };

    private static final String[] MAP_MUSHROOM_RED = {
        "................",
        "................",
        "................",
        "....RRRRRRR.....",
        "...RRWRRRRRR....",
        "..RRRRRWRRRRR...",
        "..RWRRRRRRWRR...",
        "..RRRRRRRRRRR...",
        "...RRRRRRRRR....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_MUSHROOM_BROWN = {
        "................",
        "................",
        "................",
        "....BBBBBBB.....",
        "...BBBBBBBBB....",
        "..BBBBBBBBBBB...",
        "..BBBBBBBBBBB...",
        "...BBBBBBBBB....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "....WWWWWWW.....",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_SAPLING = {
        "................",
        "................",
        "......GGG.......",
        "....GGGGGGG.....",
        "...GGGGGGGGG....",
        "....GGGGGGG.....",
        "......GGG.......",
        ".......B........",
        ".......B........",
        ".......B........",
        ".......B........",
        "......BB........",
        "................",
        "................",
        "................",
        "................"
    };

    private static final String[] MAP_DEAD_BUSH = {
        "................",
        "................",
        "....T.......T...",
        ".....T..T..T....",
        "......T.T.TT....",
        "...T..TTT.T.....",
        "....TTT.TTT.....",
        "......TTT.......",
        "......TT........",
        ".....TT.........",
        ".....TT.........",
        ".....TT.........",
        ".....T..........",
        "................",
        "................",
        "................"
    };

    // ========================================================================
    // ---- REAL 26.1 TEXTURES (Task 2-a) -------------------------------------
    // ========================================================================
    //
    // atlas_real.png (baked by scripts/atlas_builder.py from the uploaded
    // 26.1 pack) holds 238 real block tiles at tile ids 3000..3237 plus the
    // composed grass side (side + tinted overlay) and is PASTED OVER this
    // atlas by the constructor. Block face fields (texTop/texSide/...) are
    // then REBOUND to the real tile ids by bindRealTextures().
    //
    // ORIENTATION CONTRACT (verified by scripts/check_atlas_orientation.py):
    //   - atlas_real.png / atlas_items.png are visually-correct top-down
    //     sheets: PNG row 0 of every 16px tile is the visual TOP of that
    //     texture (grass fringe at rows 0..3 of grass_block_side).
    //   - The atlas canvas is BOTTOM-UP per tile: memory row offset 0 of a
    //     tile = its v0 edge = the face BOTTOM (see dumpPng comment above),
    //     because the chunk shader samples v = v0 + fract(vUV)*dv with the
    //     side-face V axis = +Y (world/Chunk.java L128-138) - so the face
    //     TOP samples memory offset 15.
    //   => pasting a top-down sheet needs a per-tile V FLIP: PNG row y must
    //      land at tile memory offset (TILE-1-y). Same rule as the
    //      overrides.png loader (loadOverrides, py = TILE - 1 - y).

    /** First tile id of the real texture sheet in atlas_real.png. */
    public static final int REAL_FIRST_TILE = 3000;
    /** Reserved block-atlas tile range for real ITEM icons copied from
     *  atlas_items.png at load time (icon-only pseudo blocks such as food;
     *  grid row 60, 96 slots, far above the builder's own tiles). */
    public static final int REAL_ICON_TILE_BASE = 3840;

    /** Most recently constructed atlas (for realSelfCheck pixel probes). */
    private static TextureAtlas activeAtlas;

    /** The live atlas instance (null until one is constructed; headless QA
     *  stays null and callers fall back to the procedural painter). */
    public static TextureAtlas active() { return activeAtlas; }
    /** game block id -> block-atlas tile holding its real item icon. */
    private static final Map<Integer, Integer> REAL_BLOCK_ICONS = new HashMap<>();
    private static int realTilesPasted;
    private static int realIconsPasted;
    private static boolean realBound;
    private static int realBlocksBound;
    private static String bindReport = "not bound";

    /**
     * Copies the real 26.1 textures into the atlas canvas.
     *
     * Tiles 3000..4095 of atlas_real.png that contain any non-transparent
     * pixel are pasted over the canvas (procedural tiles below 3000 are
     * never touched, so uncovered blocks keep their painter/overrides
     * art). Each tile is flipped vertically while pasting: the sheet is
     * top-down, the canvas is bottom-up per tile.
     *
     * Afterwards the real ITEM icons needed by icon-only game blocks
     * (RealTiles.allBlockItems: food etc.) are copied from atlas_items.png
     * into fresh block-atlas tiles at {@link #REAL_ICON_TILE_BASE} so
     * inventory UI can keep drawing them from the block atlas.
     *
     * Headless-safe (no OpenGL); returns the number of block tiles pasted.
     */
    static int pasteRealAtlas(ByteBuffer canvas) {
        int copied = 0;
        try (java.io.InputStream in = TextureAtlas.class.getResourceAsStream(RealTiles.ATLAS)) {
            if (in == null) {
                System.out.println("[atlas] no atlas_real.png - staying procedural");
                return 0;
            }
            byte[] png = in.readAllBytes();
            java.nio.ByteBuffer buf = MemoryUtil.memAlloc(png.length);
            buf.put(png).flip();
            int[] w = new int[1], h = new int[1], ch = new int[1];
            java.nio.ByteBuffer img = org.lwjgl.stb.STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
            MemoryUtil.memFree(buf);
            if (img == null) {
                System.out.println("[atlas] atlas_real.png unreadable: "
                        + org.lwjgl.stb.STBImage.stbi_failure_reason());
                return 0;
            }
            if (w[0] < SIZE || h[0] < SIZE) {
                System.out.println("[atlas] atlas_real.png wrong size " + w[0] + "x" + h[0]);
                org.lwjgl.stb.STBImage.stbi_image_free(img);
                return 0;
            }
            for (int t = REAL_FIRST_TILE; t < TILE_COUNT; t++) {
                int col = t % GRID, row = t / GRID;
                boolean any = false;
                for (int y = 0; y < TILE && !any; y++) {
                    int base = ((row * TILE + y) * w[0] + col * TILE) * 4;
                    for (int x = 0; x < TILE; x++) {
                        if ((img.get(base + x * 4 + 3) & 0xFF) > 0) { any = true; break; }
                    }
                }
                if (!any) continue;
                for (int y = 0; y < TILE; y++) {           // PNG row 0 = tile TOP
                    int py = TILE - 1 - y;                 // canvas offset 0 = tile BOTTOM
                    int base = ((row * TILE + y) * w[0] + col * TILE) * 4;
                    for (int x = 0; x < TILE; x++) {
                        int r = img.get(base + x * 4) & 0xFF;
                        int g = img.get(base + x * 4 + 1) & 0xFF;
                        int bl = img.get(base + x * 4 + 2) & 0xFF;
                        int al = img.get(base + x * 4 + 3) & 0xFF;
                        // E6: bake the vanilla ocean water tint (see the
                        // WATER_TINT_* comment) into the two real water tiles
                        if (t == REAL_WATER_STILL || t == REAL_WATER_FLOW) {
                            int[] tc = waterTinted(new int[] {r, g, bl, al});
                            r = tc[0]; g = tc[1]; bl = tc[2]; al = tc[3];
                        }
                        put(canvas, col * TILE + x, row * TILE + py, r, g, bl, al);
                    }
                }
                copied++;
            }
            org.lwjgl.stb.STBImage.stbi_image_free(img);
        } catch (Throwable t) {
            System.out.println("[atlas] atlas_real.png load failed: " + t);
            return copied;
        }

        // real item icons for icon-only game blocks -> block-atlas tiles
        int icons = 0;
        try (java.io.InputStream in = TextureAtlas.class.getResourceAsStream(RealTiles.ITEM_ATLAS)) {
            if (in != null && !RealTiles.allBlockItems().isEmpty()) {
                byte[] png = in.readAllBytes();
                java.nio.ByteBuffer buf = MemoryUtil.memAlloc(png.length);
                buf.put(png).flip();
                int[] w = new int[1], h = new int[1], ch = new int[1];
                java.nio.ByteBuffer img = org.lwjgl.stb.STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
                MemoryUtil.memFree(buf);
                if (img != null) {
                    int iw = w[0], ih = h[0], ig = RealTiles.ITEM_GRID, it = RealTiles.TILE;
                    for (Map.Entry<Integer, Integer> e
                            : new java.util.TreeMap<>(RealTiles.allBlockItems()).entrySet()) {
                        int src = e.getValue();
                        int dst = REAL_ICON_TILE_BASE + icons;
                        int sc = src % ig, sr = src / ig;
                        if (src < 0 || src >= ig * ig || dst >= TILE_COUNT
                                || sc * it + it > iw || sr * it + it > ih) continue;
                        for (int y = 0; y < TILE; y++) {
                            int base = ((sr * it + y) * iw + sc * it) * 4;
                            for (int x = 0; x < TILE; x++) {
                                put(canvas, (dst % GRID) * TILE + x,
                                        (dst / GRID) * TILE + (TILE - 1 - y),
                                        img.get(base + x * 4) & 0xFF,
                                        img.get(base + x * 4 + 1) & 0xFF,
                                        img.get(base + x * 4 + 2) & 0xFF,
                                        img.get(base + x * 4 + 3) & 0xFF);
                            }
                        }
                        REAL_BLOCK_ICONS.put(e.getKey(), dst);
                        icons++;
                    }
                    org.lwjgl.stb.STBImage.stbi_image_free(img);
                }
            }
        } catch (Throwable t) {
            System.out.println("[atlas] atlas_items.png icon copy failed: " + t);
        }
        realIconsPasted = icons;
        realTilesPasted = copied;
        System.out.println("[atlas] real textures pasted: " + copied
                + " block tiles, " + icons + " item icons");
        return copied;
    }

    /**
     * Rebinds every game block covered by real_tiles.json to its real tile
     * ids. The tile fields on {@link Block} are public final, so the write
     * goes through reflection (allowed for instance fields after
     * setAccessible(true); sun.misc.Unsafe fallback). Idempotent and
     * headless-safe; runs automatically at the end of the TextureAtlas
     * constructor and can be called explicitly once after atlas init.
     */
    public static synchronized void bindRealTextures() {
        if (realBound) return;
        realBound = true;
        Map<Integer, Integer> icons = RealTiles.allBlockItems();
        int bound = 0, noTiles = 0, iconOnly = 0, outOfRange = 0;
        StringBuilder misses = new StringBuilder();
        for (Map.Entry<String, String> e : RealTiles.allGameBlocks().entrySet()) {
            int id;
            try { id = Integer.parseInt(e.getKey()); }
            catch (NumberFormatException nfe) { continue; }
            if (id < 0 || id >= Block.ALL.length || Block.ALL[id] == null) {
                outOfRange++;
                continue;
            }
            Block b = Block.ALL[id];
            String vanilla = e.getValue();
            int icon = -1;
            if (vanilla.startsWith("item:")) {
                Integer ic = REAL_BLOCK_ICONS.get(id); // copied into THIS atlas by pasteRealAtlas
                if (ic == null) {
                    noTiles++;
                    if (misses.length() > 0) misses.append(", ");
                    misses.append(id).append(":").append(vanilla);
                    continue;
                }
                icon = ic;
                iconOnly++;
            } else {
                int[] ft = RealTiles.faceTilesOf(vanilla);
                // {top, side, bottom, front, overlay, icon}
                int top = ft[0], side = ft[1], bottom = ft[2], front = ft[3];
                // The engine has no overlay pass; faceTilesOf already returns
                // the COMPOSED side tile (side+overlay baked) for blocks whose
                // rule declares an overlay (grass_block). Such a front equals
                // the raw side, so it must use the composed tile too.
                if (ft[4] >= 0) front = side;
                boolean touched = false;
                if (top >= 0)    { setTileField(b, "texTop", top); touched = true; }
                if (bottom >= 0) { setTileField(b, "texBottom", bottom); touched = true; }
                if (side >= 0) {
                    setTileField(b, "texSide", side);
                    setTileField(b, "texEast", side);
                    setTileField(b, "texWest", side);
                    setTileField(b, "texSouth", side);
                    touched = true;
                }
                // faceTilesOf falls back front -> side; fronts live on -Z
                // (texNorth), matching the original FURNACE/CHEST registrations.
                if (front >= 0) { setTileField(b, "texNorth", front); touched = true; }
                // UI icon convention: orientable blocks show their front,
                // everything else the top (or side for non-cubes).
                if (front >= 0 && front != side) icon = front;
                else if (top >= 0) icon = top;
                else if (side >= 0) icon = side;
                // E6: an explicit "_tile_icon" in real_tiles.json wins over
                // the derivation (snowy grass shows its snowy side, etc.)
                if (ft[5] >= 0) icon = ft[5];
                if (!touched) {
                    noTiles++;
                    if (misses.length() > 0) misses.append(", ");
                    misses.append(id).append(":").append(vanilla);
                    continue;
                }
            }
            if (icon >= 0) setTileField(b, "texIcon", icon);
            bound++;
        }
        realBlocksBound = bound;
        bindReport = "blocks bound to real tiles: " + bound
                + " (icon-only: " + iconOnly + ", no real tiles: " + noTiles
                + ", unmapped game ids: " + outOfRange + ")"
                + (misses.length() > 0 ? " missing=[" + misses + "]" : "");
        System.out.println("[atlas] " + bindReport);
    }

    /** Cached reflection Fields for the final tile fields on Block. */
    private static final Map<String, java.lang.reflect.Field> TILE_FIELDS = new HashMap<>();

    /** Writes a final instance tile field on Block (reflection; Unsafe fallback). */
    private static void setTileField(Block b, String field, int value) {
        try {
            java.lang.reflect.Field f = TILE_FIELDS.get(field);
            if (f == null) {
                f = Block.class.getDeclaredField(field);
                f.setAccessible(true);
                TILE_FIELDS.put(field, f);
            }
            f.setInt(b, value);
        } catch (Throwable first) {
            try { unsafeSetInt(b, field, value); }
            catch (Throwable second) {
                System.out.println("[atlas] could not rebind Block." + field
                        + " (" + second + ") - block keeps its procedural tile");
            }
        }
    }

    /** sun.misc.Unsafe fallback for final-field writes on exotic JVMs. */
    private static void unsafeSetInt(Block b, String field, int value) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Object unsafe = unsafeClass.getDeclaredField("theUnsafe").get(null);
        java.lang.reflect.Field f = Block.class.getDeclaredField(field);
        java.lang.reflect.Method off = unsafeClass.getMethod("objectFieldOffset",
                java.lang.reflect.Field.class);
        java.lang.reflect.Method put = unsafeClass.getMethod("putInt",
                Object.class, long.class, int.class);
        long o = (Long) off.invoke(unsafe, f);
        put.invoke(unsafe, b, o, value);
    }

    // ---- public API for other agents (E4: inventory item icons) -------------

    /** Tile id in atlas_items.png for a game item name (e.g. "iron_pickaxe"),
     *  or -1 when unknown. Use with {@link #realItemAtlasId()} and
     *  {@link #itemIconUv(int)}. */
    public static int itemIconTile(String gameItemName) {
        return RealTiles.itemTileOf(gameItemName);
    }

    /** GL texture id of atlas_items.png (loaded lazily; needs a GL context;
     *  0 on failure). Row order is TOP-DOWN: itemIconUv(tile)[1] (v0) is the
     *  TOP edge of the icon, so the rect feeds straight into
     *  UiRenderer.drawSpriteUV(tex, x, y, w, h, u0, v0, u0+du, v0+dv, a). */
    public static int realItemAtlasId() {
        return RealTiles.loadAtlasTexture(RealTiles.ITEM_ATLAS);
    }

    /** {u0, v0, du, dv} of an atlas_items tile, v0 = TOP edge of the icon
     *  (UiRenderer.drawSpriteUV convention). */
    public static float[] itemIconUv(int tile) {
        return RealTiles.itemUv(tile);
    }

    // ---- real-texture self check (integrator hook) ---------------------------

    /**
     * Headless orientation/identity report for the real-texture binding:
     * tile ids + atlas pixel probes for grass_block, dirt, oak_log and
     * furnace, with an uprightOk verdict per block (grass fringe green at
     * the face top, log rings on both caps, furnace front dark opening).
     * Triggers bindRealTextures() if it has not run yet. Never touches
     * OpenGL - pixel probes read the CPU pixel store of the most recently
     * constructed atlas (unavailable reports are marked).
     */
    public static String realSelfCheck() {
        bindRealTextures();
        StringBuilder sb = new StringBuilder("[realSelfCheck]\n");
        sb.append("  pasted: ").append(realTilesPasted).append(" real block tiles, ")
          .append(realIconsPasted).append(" item icons\n");
        sb.append("  bind: ").append(bindReport).append('\n');
        TextureAtlas a = activeAtlas;
        sb.append("  pixel probes: ").append(a != null ? "live atlas"
                : "unavailable (no TextureAtlas constructed; identity only)").append('\n');
        upright(sb, a, Block.GRASS, "grass_block");
        upright(sb, a, Block.DIRT, "dirt");
        upright(sb, a, Block.LOG, "oak_log");
        upright(sb, a, Block.FURNACE, "furnace");
        upright(sb, a, Block.SNOW, "snowy_grass");   // E6: side texture must not leak to top/bottom
        upright(sb, a, Block.LEAVES, "leaves");       // E6: front tile must not be the untinted one
        // E6 water tint probe: the bound real water tile must stay vivid blue
        if (a != null) {
            int[] wa = tileAvg(a, REAL_WATER_STILL);
            boolean blue = wa != null && wa[2] > wa[0] + 60 && wa[2] > wa[1] + 30;
            sb.append("  water tile ").append(REAL_WATER_STILL).append(" avg rgb=")
              .append(wa == null ? "n/a" : java.util.Arrays.toString(wa))
              .append("  vividBlueOk=")
              .append(wa == null ? "n/a" : String.valueOf(blue)).append('\n');
        }
        return sb.toString();
    }

    /** RGBA average of a visual tile row (row 0 = TOP of the texture as it
     *  renders), {r,g,b,a} 0..255; nulls when no atlas pixel store exists. */
    private static int[] rowAvg(TextureAtlas a, int tile, int visualRow) {
        if (a == null || tile < 0 || tile >= TILE_COUNT) return null;
        int py = TILE - 1 - visualRow;             // CPU store py 0 = tile bottom
        int r = 0, g = 0, b = 0, al = 0;
        for (int x = 0; x < TILE; x++) {
            int[] c = a.pixelAt(tile, x, py);
            r += c[0]; g += c[1]; b += c[2]; al += c[3];
        }
        return new int[]{r / TILE, g / TILE, b / TILE, al / TILE};
    }

    private static boolean greenish(int[] c) {
        return greenness(c) > 6;
    }

    /** g minus the average of r/b: positive = grass fringe, negative = dirt. */
    private static int greenness(int[] c) {
        return c == null ? Integer.MIN_VALUE : c[1] - (c[0] + c[2]) / 2;
    }

    private static boolean brownish(int[] c) {
        return c != null && c[0] > c[2] + 20 && c[0] >= c[1];
    }

    private static void upright(StringBuilder sb, TextureAtlas a, int id, String label) {
        if (id < 0 || id >= Block.ALL.length || Block.ALL[id] == null) {
            sb.append("  ").append(label).append(": MISSING BLOCK\n");
            return;
        }
        Block b = Block.ALL[id];
        boolean probes = a != null;   // pixel store needs a constructed atlas
        sb.append("  ").append(label).append(" (#").append(id)
          .append("): top=").append(b.texTop).append(" side=").append(b.texSide)
          .append(" bottom=").append(b.texBottom)
          .append(" north=").append(b.texNorth)
          .append(" icon=").append(b.texIcon).append('\n');
        boolean ok;
        switch (label) {
            case "grass_block" -> {
                int[] top0 = rowAvg(a, b.texSide, 0), top2 = rowAvg(a, b.texSide, 2);
                int[] bot = rowAvg(a, b.texSide, 15);
                sb.append("    side top rows rgb=").append(java.util.Arrays.toString(top0))
                  .append('/').append(java.util.Arrays.toString(top2))
                  .append(" bottom row rgb=").append(java.util.Arrays.toString(bot)).append('\n');
                ok = greenness(top0) > 6 && greenness(top2) > 6 && greenness(bot) < 5
                        && b.texTop != b.texSide && b.texBottom != b.texSide;
                sb.append("    uprightOk(fringe at face top, caps distinct, dirt at bottom)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            case "dirt" -> {
                int[] mid = rowAvg(a, b.texTop, 8);
                sb.append("    mid row rgb=").append(java.util.Arrays.toString(mid)).append('\n');
                ok = b.texTop == b.texSide && b.texSide == b.texBottom
                        && b.texTop >= 0 && brownish(mid);
                sb.append("    uniformOk(single real tile, brown)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            case "oak_log" -> {
                int[] ctr = a != null ? a.pixelAt(b.texTop, 7, 8) : null;
                int[] edge = rowAvg(a, b.texTop, 0);
                sb.append("    cap center rgb=").append(java.util.Arrays.toString(ctr))
                  .append(" cap edge row rgb=").append(java.util.Arrays.toString(edge)).append('\n');
                ok = b.texTop == b.texBottom && b.texTop != b.texSide && b.texTop >= 0
                        && ctr != null && edge != null
                        && (ctr[0] + ctr[1] + ctr[2]) > (edge[0] + edge[1] + edge[2]);
                sb.append("    uprightOk(rings tile on BOTH caps, bright heart)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            case "furnace" -> {
                int front = b.texNorth;
                int[] dark = darkestPatch(a, front);
                int[] sideDark = darkestPatch(a, b.texSide);
                sb.append("    front darkest 3x3 sum=").append(dark == null ? "n/a" :
                        String.valueOf(dark[0] + dark[1] + dark[2]))
                  .append(" side darkest sum=").append(sideDark == null ? "n/a" :
                        String.valueOf(sideDark[0] + sideDark[1] + sideDark[2])).append('\n');
                ok = front >= 0 && front == b.texIcon && front != b.texSide
                        && b.texTop >= 0 && b.texTop != front
                        && dark != null && sideDark != null
                        && (dark[0] + dark[1] + dark[2]) + 40 < (sideDark[0] + sideDark[1] + sideDark[2]);
                sb.append("    uprightOk(front on -Z with dark opening, distinct top)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            case "snowy_grass" -> {
                // E6 regression guard: the snowy SIDE texture (dirt with a
                // snow band) once leaked onto the top/bottom faces - the
                // block read as "upside-down snow". Top and bottom must be
                // the full snow cap (bright), distinct from the side.
                int[] topMid = rowAvg(a, b.texTop, 8);
                sb.append("    top mid row rgb=")
                  .append(topMid == null ? "n/a" : java.util.Arrays.toString(topMid)).append('\n');
                ok = b.texTop >= 0 && b.texTop != b.texSide
                        && b.texBottom != b.texSide
                        && (topMid == null
                            || (topMid[0] + topMid[1] + topMid[2]) > 420);
                sb.append("    capOk(top/bottom = full snow cap, distinct from side)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            case "leaves" -> {
                // E6 regression guard: _tile_front pointed at the UNTINTED
                // leaves texture, rendering a grey north face + grey icon.
                ok = b.texNorth == b.texSide && b.texIcon == b.texSide;
                sb.append("    front/iconOk(north face and icon use the tinted tile)=")
                  .append(probes ? String.valueOf(ok) : "n/a (headless)").append('\n');
            }
            default -> ok = true;
        }
    }

    /** Alpha-weighted RGB average of a whole tile; nulls when no store. */
    private static int[] tileAvg(TextureAtlas a, int tile) {
        if (a == null || tile < 0 || tile >= TILE_COUNT) return null;
        int r = 0, g = 0, b = 0, al = 0, n = 0;
        for (int py = 0; py < TILE; py++) {
            for (int px = 0; px < TILE; px++) {
                int[] c = a.pixelAt(tile, px, py);
                if (c[3] == 0) continue;
                r += c[0]; g += c[1]; b += c[2]; al += c[3]; n++;
            }
        }
        if (n == 0) return null;
        return new int[] {r / n, g / n, b / n, al / n};
    }

    /** Brightest... rather DARKEST 3x3 patch of a tile (the furnace opening). */
    private static int[] darkestPatch(TextureAtlas a, int tile) {
        if (a == null || tile < 0 || tile >= TILE_COUNT) return null;
        int[] best = null;
        int bestSum = Integer.MAX_VALUE;
        for (int vy = 0; vy <= TILE - 3; vy++) {
            for (int vx = 0; vx <= TILE - 3; vx++) {
                int r = 0, g = 0, bl = 0;
                for (int dy = 0; dy < 3; dy++) {
                    int[] c = a.pixelAt(tile, vx + 1, TILE - 1 - (vy + dy));
                    r += c[0]; g += c[1]; bl += c[2];
                }
                int sum = r + g + bl;
                if (sum < bestSum) { bestSum = sum; best = new int[]{r, g, bl}; }
            }
        }
        return best;
    }
}
