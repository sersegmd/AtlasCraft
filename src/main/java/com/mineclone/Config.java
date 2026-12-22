package com.mineclone;

/**
 * Global game configuration constants. Tweak values here to change
 * how the game looks and feels without touching engine code.
 */
public final class Config {
    private Config() {}

    // ---- Window -------------------------------------------------------------
    public static final String TITLE      = "AtlasCraft";
    /** Game version, shown by diagnostics and the window/title screen. */
    public static final String VERSION    = "alpha 0.3.0";
    public static final int    WIN_W      = 1280;
    public static final int    WIN_H      = 720;

    // ---- World --------------------------------------------------------------
    public static final int   CHUNK_SIZE    = 16;    // horizontal size of a chunk
    public static final int   WORLD_HEIGHT  = 356;   // vertical world size (bedrock y=0 .. build limit 355)
    public static final int   SEA_LEVEL     = 96;    // water surface of oceans and rivers
    public static final int   RENDER_DIST   = 6;     // view distance in chunks (override with --rd)
    public static final int   GEN_MARGIN    = 2;     // extra generation rings beyond render distance
                                                   // (chunks finish generating BEFORE they enter view)
    /** Seconds a newly arrived chunk takes to fade in (hides terrain pop-in). */
    public static final float CHUNK_FADE_SECONDS = 0.55f;

    // ---- Caves (generator v6, vanilla-style) ---------------------------------
    // All cave tuning lives in com.mineclone.world.Caves next to the vanilla
    // density-function formulas it approximates (cheese caverns, spaghetti
    // tunnels and worms, noodle caves, natural noise entrances - no forced
    // shafts - plus vanilla ore bands mapped by Caves.v2g).
    /** Swim-out assist: upward pop (m/s) when pushing against a bank while
     *  swimming with open space above it (vanilla water-exit behavior). */
    public static final double WATER_EXIT_BOOST = 5.5;

    // ---- Villages --------------------------------------------------------------
    /** Vanilla village structure spacing in chunks (placement grid 34, with
     *  a minimum separation of 8 chunks enforced in WorldGen, salt 10387312). */
    public static final int VILLAGE_REGION_CHUNKS = 34;

    // ---- Rain (world-space weather) ------------------------------------------
    /** Drop pool size at full storm intensity (streaks around the camera). */
    public static final int    RAIN_MAX_DROPS  = 340;
    /** Spawn radius around the camera (blocks). */
    public static final double RAIN_RADIUS     = 17.0;
    /** Fall speed (blocks/second) and sideways wind push. */
    public static final double RAIN_FALL_SPEED = 21.0;
    public static final double RAIN_WIND       = 2.2;

    // ---- Fluids -------------------------------------------------------------
    /** Game ticks between water updates (classic: 5 ticks at 20 Hz = 0.25 s). */
    public static final int   WATER_TICK_DELAY  = 15;   // ticks at the 60 Hz sim rate
    /** Lava flows ~6x slower than water. */
    public static final int   LAVA_TICK_DELAY   = 90;
    /** Lava sets entities on fire for this many seconds after contact. */
    public static final double LAVA_BURN_SECONDS = 5.0;
    /** Damage per lava contact tick (half-hearts). */
    public static final int   LAVA_DAMAGE       = 3;
    /** Damage per second while burning. */
    public static final int   BURN_DAMAGE       = 1;
    /** Cactus contact damage (half-hearts). */
    public static final int   CACTUS_DAMAGE     = 1;

    // ---- Player -------------------------------------------------------------
    public static final double PLAYER_EYE_HEIGHT = 1.62;
    public static final double PLAYER_HALF_WIDTH = 0.30;
    public static final double PLAYER_HEIGHT     = 1.80;
    public static final double SNEAK_SPEED_FACTOR = 0.42;
    public static final double GRAVITY           = 30.0;
    public static final double JUMP_VELOCITY     = 8.95;
    public static final double WALK_SPEED        = 4.4;
    public static final double SPRINT_SPEED      = 6.4;
    public static final double FLY_SPEED         = 9.5;
    public static final double FLY_SPRINT_SPEED  = 16.0;
    public static final double TERMINAL_VELOCITY = 55.0;
    public static final int    REACH             = 5;     // block interaction distance

    // ---- Health / combat ----------------------------------------------------
    public static final int    PLAYER_MAX_HP     = 20;    // half-hearts, like Minecraft
    public static final double HP_REGEN_SECONDS = 4.0;   // seconds per half-heart regen
    public static final double ATTACK_RANGE     = 3.5;   // melee reach against mobs
    public static final int    ATTACK_DAMAGE     = 4;     // half-hearts per punch
    public static final double ATTACK_KNOCKBACK = 7.5;
    public static final double FALL_DAMAGE_START = 4.5;  // blocks of safe fall distance
    public static final int    ZOMBIE_DAMAGE     = 3;
    public static final double ZOMBIE_ATTACK_RANGE = 1.7;

    // ---- Mobs & AI ----------------------------------------------------------
    public static final int    MOB_CAP            = 18;
    public static final double MOB_SPAWN_TRY_EVERY = 1.5;  // seconds between spawn attempts
    public static final double MOB_SPAWN_MIN_DIST  = 20.0;
    public static final double MOB_SPAWN_MAX_DIST  = 46.0;
    public static final double MOB_DESPAWN_DIST    = 90.0;
    public static final double MOB_TARGET_RANGE    = 16.0; // zombie notice range
    public static final int    MOB_MAX_HP         = 12;
    /** Creeper explosion: block-removal radius and max damage at the center. */
    public static final double CREEPER_EXPLOSION_RADIUS = 2.6;
    public static final int    CREEPER_EXPLOSION_DAMAGE = 14;   // half-hearts at point blank
    /** Zombies catch fire when standing in direct daylight. */
    public static final int    DAYLIGHT_BURN_DAMAGE = 2;

    // ---- Items --------------------------------------------------------------
    public static final int MAX_STACK = 64;

    // ---- Camera -------------------------------------------------------------
    public static final float FOV_DEG       = 70.0f;
    public static final float MOUSE_SENS    = 0.16f; // degrees per pixel
    public static final float Z_NEAR        = 0.1f;
    public static final float Z_FAR         = 500.0f;
    public static final double THIRD_PERSON_DIST = 4.0;  // F5 orbit distance
    public static final double CAM_COLLISION_MARGIN = 0.25;

    // ---- Time of day --------------------------------------------------------
    public static final float DAY_LENGTH = 1800.0f; // seconds for a full day-night cycle: 15 min day + 15 min night
    public static final float DAY_START  = 0.30f;  // start in the morning

    // ---- Lighting -----------------------------------------------------------
    public static final float SKY_BRIGHT_NIGHT = 0.18f;  // sky-light multiplier at midnight
    public static final float MIN_FACE_LIGHT   = 0.045f; // never fully black

    // ---- Performance --------------------------------------------------------
    // Budgets are higher than they used to be because relighting and
    // re-meshing run on the worker pool: the render thread only submits
    // jobs and performs the GPU upload, so more work per frame keeps the
    // world streaming in smoothly without stuttering the frame rate.
    public static final int GEN_BUDGET_PER_FRAME  = 6;  // chunks generated per frame (raised 2x for faster world loading)
    public static final int MESH_BUDGET_PER_FRAME = 8;  // chunk meshes uploaded per frame (raised 2x for faster world loading)
    public static final int LIGHT_BUDGET_PER_FRAME = 8; // chunks relit per frame (raised 2x for faster world loading)

    // ---- Networking ---------------------------------------------------------
    public static final int    NET_PORT_DEFAULT    = 25565;
    public static final int    NET_PROTOCOL        = 4;   // 4: mob-hit damage + container sync + chunk re-request
    public static final int    NET_CHUNKS_PER_PUMP = 4;   // chunk sends per client per pump
    public static final double NET_POS_INTERVAL    = 0.10; // seconds between position packets
    public static final double NET_STATE_INTERVAL  = 0.20; // player/mob state broadcast
    public static final double NET_TIME_INTERVAL   = 5.0;
    public static final int    NET_CHUNK_RADIUS   = 5;    // chunks sent around each client

    // ---- Save ---------------------------------------------------------------
    public static final String  SAVE_DIR           = "saves";
    public static final String  SAVE_FILE          = "world.dat";
    public static final double  AUTO_SAVE_INTERVAL = 120.0; // seconds

    // ---- Misc ---------------------------------------------------------------
    public static final float BLOCK_BREAK_REPEAT = 0.20f;  // seconds between repeated clicks
    public static final double ITEM_PICKUP_DELAY = 0.45;   // seconds before an item can be picked up
    public static final double ITEM_LIFETIME     = 300.0;  // despawn after 5 minutes
    public static final double ITEM_MAGNET_DIST  = 1.7;
    public static final double ITEM_COLLECT_DIST = 0.75;
}
