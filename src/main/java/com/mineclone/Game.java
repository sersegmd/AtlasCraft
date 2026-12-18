package com.mineclone;

import com.mineclone.audio.SoundManager;
import com.mineclone.data.VanillaData;
import com.mineclone.render.SpriteTexture;
import com.mineclone.minigame.MineOS;
import com.mineclone.entity.ArrowEntity;
import com.mineclone.entity.ItemEntity;
import com.mineclone.util.Events;
import com.mineclone.entity.Mob;
import com.mineclone.entity.RemotePlayer;
import com.mineclone.input.Input;
import com.mineclone.inventory.Crafting;
import com.mineclone.inventory.Inventory;
import com.mineclone.inventory.Items;
import com.mineclone.inventory.ItemStack;
import com.mineclone.minigame.MiniCraft;
import com.mineclone.net.NetClient;
import com.mineclone.net.RemoteClient;
import com.mineclone.net.Server;
import com.mineclone.player.AnimationState;
import com.mineclone.player.Difficulty;
import com.mineclone.player.GameMode;
import com.mineclone.player.Player;
import com.mineclone.player.Vitals;
import com.mineclone.render.CharacterRenderer;
import com.mineclone.render.CloudRenderer;
import com.mineclone.render.EntityRenderer;
import com.mineclone.render.ItemRenderer;
import com.mineclone.render.MobRenderer;
import com.mineclone.render.Particles;
import com.mineclone.render.RainRenderer;
import com.mineclone.render.SkyRenderer;
import com.mineclone.render.SkinTexture;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import com.mineclone.render.WorldRenderer;
import com.mineclone.world.Block;
import com.mineclone.world.Chunk;
import com.mineclone.world.LightEngine;
import com.mineclone.world.SaveManager;
import com.mineclone.world.Weather;
import com.mineclone.world.World;
import com.mineclone.world.WorldGen;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Game orchestrator: owns the world, player, inventory, mobs and network
 * endpoints, runs the fixed-step simulation, drives all renderers and
 * draws the HUD / screens (pause, inventory, chat, death).
 */
public final class Game {
    private static final double STEP = 1.0 / 60.0;

    public enum Mode { TITLE, CREATE, MULTIPLAYER, OPTIONS, KEYS, PLAY, PAUSE, INV, CHAT, DEAD, COMPUTER }

    // ---- Core ---------------------------------------------------------------
    private final long window;
    private final Input input;
    private final World world;
    private final Player player = new Player();
    private final Random rng = new Random();

    private Mode mode = Mode.PLAY;
    /** Which screen "Done" in the options menu returns to. */
    private String optionsReturn = "title";
    /** True while an actual world is being played (guards autosave). */
    private boolean worldActive = false;
    private boolean showDebug = false;
    private double dayTime = Config.DAY_START * Config.DAY_LENGTH;
    private double simSeconds = 0;
    private int fps;
    private boolean wasFocused = false;
    private boolean ignoreFocusPause = false;
    private boolean mouseCaptured = false;

    // ---- Vitals (health / hunger / air) --------------------------------------
    public final Vitals vitals = new Vitals();
    private double regenTimer = Config.HP_REGEN_SECONDS;
    private double fallPeakY;
    private float hurtFlash = 0;
    /** Hurt camera roll impulse (rad) - decays after every hit. */
    private float hurtTilt;
    /** Landing camera dip (blocks) - spring-recovered after hard landings. */
    private float landDip;

    // ---- Inventory ----------------------------------------------------------
    public final Inventory inv = new Inventory();
    private ItemStack heldStack = ItemStack.EMPTY;      // stack on the mouse cursor
    private final ItemStack[] craftGrid = filledSlots(4);
    private ItemStack craftResult = ItemStack.EMPTY;
    private GameMode gameMode = GameMode.SURVIVAL;
    /** Mode picked on the Create New World screen. */
    private GameMode createMode = GameMode.SURVIVAL;
    private Difficulty createDifficulty = Difficulty.NORMAL;
    private Difficulty difficulty = Difficulty.NORMAL;
    private String worldName = "";
    /** The computer session currently on screen (null when closed). */
    private MineOS openComputer;
    /** OS sessions per computer block position (packed), so windows, scores
     *  and edits inside a computer survive closing and re-opening it. */
    private final Map<Long, MineOS> computerCache = new HashMap<>();

    /** Worn armor: 0 helmet, 1 chestplate, 2 leggings, 3 boots. */
    public final ItemStack[] armor = filledSlots(4);

    // ---- achievements: one-shot toasts for first-time milestones -------------
    private final java.util.Set<String> achievements = new java.util.HashSet<>();

    /** Fires an achievement toast once per world session. */
    private void achieve(String id, String title) {
        if (!achievements.add(id)) return;
        toast("Achievement: " + title);
        sound.playSelf(SoundManager.Channel.UI, "pop", 0.8f);
    }

    /** Pickup-driven achievements (first log, cobble, iron, diamond). */
    private void achievementForPickup(byte id) {
        if (id == Block.LOG) achieve("wood", "Getting Wood");
        else if (id == Block.COBBLE || id == Block.STONE) achieve("stone", "Stone Age");
        else if (id == Block.COAL_ORE) achieve("coal", "Fuel for the fire");
        else if (id == Block.IRON_ORE) achieve("iron", "Acquire hardware");
        else if (id == Block.DIAMOND_ORE) achieve("diamond", "DIAMONDS!");
    }

    // 3x3 grid of the crafting table (opened by right-clicking the block)
    private final ItemStack[] craftGrid3 = filledSlots(9);
    private ItemStack craftResult3 = ItemStack.EMPTY;
    private boolean table3 = false;

    // ---- Entities (simulated on this machine when not a network client) ------
    private final List<Mob> mobs = new ArrayList<>();
    private final List<ItemEntity> items = new ArrayList<>();
    private final List<com.mineclone.entity.XpOrb> orbs = new ArrayList<>();
    private long nextMobId = 1;
    private double spawnTimer = 2.0;

    // ---- Container screens (chest / furnace opened by right-click) -----------
    private static final int CONTAINER_NONE = 0;
    private static final int CONTAINER_CHEST = 1;
    private static final int CONTAINER_FURNACE = 2;
    private int containerType = CONTAINER_NONE;
    private long containerPos = 0;
    private ItemStack[] openChest = null;
    private World.FurnaceState openFurnace = null;
    private double furnaceSoundTimer = 0;

    // ---- Networking ----------------------------------------------------------
    private Server server;          // non-null when hosting ("Open to LAN")
    private NetClient client;       // non-null when connected to a host
    private final LinkedHashMap<Long, GhostEntry> ghosts = new LinkedHashMap<>();
    private long myNetId = 0;
    private final double[] spawnPoint = {0.5, 80, 0.5};
    private double netStateTimer = 0;
    private double netPosTimer = 0;
    private String playerName = "Host";

    private static final class GhostEntry {
        final RemotePlayer rp;
        GhostEntry(RemotePlayer rp) { this.rp = rp; }
    }

    private static final class NetMobView {
        final long id;
        final Mob.Type type;
        double x, y, z;
        float yaw;
        int hp;
        double rx, ry, rz;   // interpolated render position
        float limbSwing = 0;   // stride phase (approximated from position deltas)
        float limbSwingAmt = 0;
        double lastX = 0, lastZ = 0;
        NetMobView(long id, Mob.Type type, double x, double y, double z, float yaw, int hp) {
            this.id = id;
            this.type = type;
            this.x = x; this.y = y; this.z = z;
            this.yaw = yaw;
            this.hp = hp;
            this.rx = x; this.ry = y; this.rz = z;
            this.lastX = x; this.lastZ = z;
        }
        void set(double x, double y, double z, float yaw, int hp) {
            this.x = x; this.y = y; this.z = z;
            this.yaw = yaw;
            this.hp = hp;
        }
        void interp(double dt) {
            double k = Math.min(1.0, 10.0 * dt);
            rx += (x - rx) * k;
            ry += (y - ry) * k;
            rz += (z - rz) * k;
            // approximate the walk cycle from the interpolated movement
            double sp = Math.hypot(rx - lastX, rz - lastZ) / Math.max(dt, 1e-4);
            lastX = rx; lastZ = rz;
            float target = (float) Math.min(1.0, sp / 2.2);
            limbSwingAmt += (target - limbSwingAmt) * (float) Math.min(1.0, 10 * dt);
            limbSwing += (float) (sp * dt * 2.6);
        }
    }
    private final LinkedHashMap<Long, NetMobView> netMobViews = new LinkedHashMap<>();

    // ---- Chat ---------------------------------------------------------------
    private static final class ChatLine {
        final String name;    // null = system message
        final String msg;
        final long until;
        ChatLine(String name, String msg, long until) {
            this.name = name; this.msg = msg; this.until = until;
        }
    }
    private final List<ChatLine> chatLog = new ArrayList<>();
    private final StringBuilder chatInput = new StringBuilder();
    private double lastBackspace = 0;

    // ---- Targeting ----------------------------------------------------------
    private World.Hit target;
    private float actionCooldown = 0;
    private boolean leftHeld, rightHeld;

    // ---- Camera modes (F5: first person -> third rear -> third front) -------
    private enum CameraMode { FIRST_PERSON, THIRD_REAR, THIRD_FRONT }
    private CameraMode camMode = CameraMode.FIRST_PERSON;

    // ---- Character (Steve) animation ---------------------------------------
    private final AnimationState anim = new AnimationState();

    // ---- Classic hold-to-mine ----------------------------------------------
    private boolean mining = false;       // crack overlay active
    private float mineProgress = 0;       // 0..1 on the current block
    private int mineX, mineY, mineZ;      // block being mined
    private boolean mineForced = false;   // QA screenshot freeze (--ui mine)
    private boolean qaWalkSim = false;    // QA: constant forward walk
    private boolean qaSubmerge = false;   // QA: pin the player underwater (--ui wet)
    private double qaSubmergeY = 0;
    private boolean qaHoldBow = false;    // QA: freeze the bow-draw pose (--ui bowdraw)
    private boolean qaHoldEat = false;    // QA: freeze the eating pose (--ui eat)

    // ---- Audio --------------------------------------------------------------
    private SoundManager sound;
    private double stepDist = 0;          // distance walked since last footstep
    private boolean wasOnGround = true;
    private boolean wasInWater = false;
    private float digSoundTimer = 0;
    private float swimSoundTimer = 0;
    private float bubbleSoundTimer = 0;
    private float nearWaterScan = 0;
    private float nearWaterLevel = 0;
    private boolean wasPlayerInWater = false;

    // ---- Eating (hold right-click with food) ---------------------------------
    private boolean eating = false;
    private float eatTimer = 0;
    private float eatSoundTimer = 0;

    // ---- Held item animations + bow (spec: hand/item animation set) ----------
    private float equipProgress = 1f;     // 0..1 item-switch dip (1 = ready)
    private byte lastHeldId = -2;         // last seen held id (dip on change)
    private float bowDraw = -1f;          // -1 = not drawing, else charge seconds
    private final List<ArrowEntity> arrows = new ArrayList<>();

    // ---- Weather --------------------------------------------------------------
    public final Weather weather = new Weather();

    // ---- Creative palette (inventory screen) ----------------------------------
    private int palettePage = 0;

    // ---- Key rebinding (options screen) ----------------------------------------
    private String rebindingAction = null;
    private int optionsPage = 0;          // 0 = video/controls, 1 = sound

    // ---- Title panorama / splash -------------------------------------------
    private float panoYaw = 0f;           // radians, rotates slowly
    private boolean panoReady = false;
    private double panoEyeY = 80;
    private final double[] panoCenter = {0.5, 80, 0.5};
    private String splash = "";
    private static final String[] SPLASHES = {
        "Also try walking!", "Now with hunger!", "Punch trees!",
        "Try F3!", "Made of blocks!",
        "Free range terrain!", "Don't dig straight down!",
        "Now in windowed mode!", "LAN parties welcome!", "Beware of zombies!",
        "As seen in screenshots!", "Blocktastic!"
    };

    // ---- Rendering ----------------------------------------------------------
    private final FrustumIntersection frustum = new FrustumIntersection();
    private final Matrix4f proj = new Matrix4f();
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f pv = new Matrix4f();
    private final Matrix4f invPV = new Matrix4f();
    private final IntBufferLike sizeX = new IntBufferLike();
    private final IntBufferLike sizeY = new IntBufferLike();
    private final DoubleBuffer mouseX = MemoryUtil.memAllocDouble(1);
    private final DoubleBuffer mouseY = MemoryUtil.memAllocDouble(1);

    private TextureAtlas atlas;
    private WorldRenderer worldRenderer;
    private SkyRenderer skyRenderer;
    private UiRenderer ui;
    private EntityRenderer entityRenderer;
    private ItemRenderer itemRenderer;
    private CharacterRenderer charRenderer;
    private MobRenderer mobRenderer;
    private Particles particles;
    private CloudRenderer cloudRenderer;
    private RainRenderer rainRenderer;

    // Sky / fog state computed per frame
    private float light, night, skyBright;
    private float sunX, sunY, sunZ;
    private float zenR, zenG, zenB, horR, horG, horB, fogR, fogG, fogB;
    private float fogStart, fogEnd;
    /** Smoothed 0..1 "eye under water" factor: drives the murky fog, the
     *  FOV pinch, the camera sway and the caustic overlay while diving. */
    private float uwF;

    private double autoSaveTimer = Config.AUTO_SAVE_INTERVAL;

    private static final class Toast {
        final String msg;
        final long until;
        Toast(String msg, long until) { this.msg = msg; this.until = until; }
    }
    private final ArrayList<Toast> toasts = new ArrayList<>();

    /** Small wrapper to satisfy GLFW's IntBuffer params without leaking buffers. */
    private static final class IntBufferLike {
        final java.nio.IntBuffer buf = MemoryUtil.memAllocInt(1);
        int get() { return buf.get(0); }
        void rewind() { buf.position(0); }
    }

    public Game(long window, Input input, long seed, int renderDist, String playerName) {
        this.window = window;
        this.input = input;
        if (renderDist != Config.RENDER_DIST) {
            Options.get().setRenderDistance(renderDist); // --rd override
        }
        this.world = new World(seed);
        if (playerName != null && !playerName.isBlank()) this.playerName = playerName;
        for (int i = 0; i < craftGrid.length; i++) craftGrid[i] = ItemStack.EMPTY;
        for (int i = 0; i < craftGrid3.length; i++) craftGrid3[i] = ItemStack.EMPTY;
        giveStarterKit();
        subscribeGameEvents();
        setMouseCaptured(true);
        pickSplash();
    }

    /** Live render distance from the options screen (chunks). */
    private int rd() {
        return Options.get().renderDistance();
    }

    private void giveStarterKit() {
        inv.add(Block.LOG, 8);
        inv.add(Block.TORCH, 12);
        inv.add(Block.BREAD, 3);       // a little food to start with
        inv.add(Block.APPLE, 2);
        inv.add(Items.WOOD_PICKAXE, 1);
        inv.add(Items.WOOD_SWORD, 1);
        inv.add(Items.BOW, 1);
        inv.add(Items.ARROW, 8);
    }

    // ---- Setup / teardown ---------------------------------------------------

    public void initGl() {
        atlas = new TextureAtlas();
        world.setAtlasUVs(atlas.uvTable());

        worldRenderer = new WorldRenderer();
        // worker-meshed chunks are uploaded to the GPU here on the main
        // thread (World.applyMeshed polls the finished queue)
        world.setUploadConsumer(c -> worldRenderer.upload(c));
        skyRenderer = new SkyRenderer();
        ui = new UiRenderer(atlas);
        entityRenderer = new EntityRenderer();
        itemRenderer = new ItemRenderer(atlas);
        charRenderer = new CharacterRenderer(atlas, new SkinTexture(), itemRenderer);
        mobRenderer = new MobRenderer(atlas);
        particles = new Particles();
        cloudRenderer = new CloudRenderer(0xC10D57L);   // fixed pattern: clouds are world-independent
        rainRenderer = new RainRenderer();              // world-space storm drops
        initGuiSprites();                               // vanilla HUD/menu sprites
        // audio: built after GL so startup order stays deterministic
        sound = new SoundManager();
        Options.get().applyToAudio(sound);
    }

    public boolean tryLoadSave() {
        if (!SaveManager.saveExists()) return false;
        try {
            applySaveData(SaveManager.load(SaveManager.savePath()));
            worldActive = true;
            return true;
        } catch (Exception e) {
            System.err.println("Could not load save: " + e);
            return false;
        }
    }

    /** Prefills the seed field of the Create screen (e.g. from --seed). */
    public void prefillSeed(String s) {
        seedInput.setLength(0);
        seedInput.append(s);
    }

    /** F3 QA hook: "name[;seed]" from --qa-create. Opens the Create screen,
     *  fills both fields exactly as typed input would, and arms a simulated
     *  ENTER so the very same startFromSeedField() path runs next frame. */
    public void setQaCreateArg(String arg) {
        qaCreateArg = arg;
        startAtTitle();
        gotoMode(Mode.CREATE);
        createFocus = 0;
        applyQaCreateArg();
    }

    /** CLI-provided "name[;seed]" for the qa-create hook. */
    private String qaCreateArg;
    /** When true, the next frameInputCreate acts as if ENTER was pressed. */
    private boolean qaCreateEnter;
    /** F3 QA: when true, the next frameInputCreate acts as if "Load Last Save" was clicked. */
    private boolean qaContinueEnter;

    private void applyQaCreateArg() {
        if (qaCreateArg == null) return;
        String name = qaCreateArg;
        String seed = "";
        int i = qaCreateArg.indexOf(';');
        if (i >= 0) {
            name = qaCreateArg.substring(0, i);
            seed = qaCreateArg.substring(i + 1).trim();
        }
        nameInput.setLength(0);
        nameInput.append(name);
        seedInput.setLength(0);
        seedInput.append(seed);
        qaCreateEnter = true;
    }

    /** F3 QA: after the simulated ENTER created a world, print one hard-evidence
     *  line with spawn safety, vitals and the starter kit (for CI logs). */
    private void qaPrintCreateResult() {
        if (mode != Mode.PLAY || !worldActive) {
            System.out.println("[qa-create] DID NOT ENTER WORLD (mode=" + mode + ")");
            return;
        }
        int bx = (int) Math.floor(player.x), by = (int) Math.floor(player.y),
            bz = (int) Math.floor(player.z);
        Chunk c = new Chunk(Math.floorDiv(bx, Chunk.SIZE), Math.floorDiv(bz, Chunk.SIZE));
        world.gen().generate(c);
        int lx = bx - c.worldX, lz = bz - c.worldZ;
        byte feet = c.get(lx, by, lz), head = c.get(lx, by + 1, lz);
        byte below = c.get(lx, by - 1, lz);
        int solid = 0;
        for (int y = by - 1; y >= 0 && by - y < 12; y--) {
            byte b = c.get(lx, y, lz);
            if (b != Block.AIR && b != Block.WATER) { solid = by - y - 1; break; }
        }
        System.out.printf("[qa-create] world='%s' seed=%d pos=%.1f/%.1f/%.1f"
                        + " feet=%d head=%d below=%d dropToSolid=%d"
                        + " hp=%d hunger=%d mode=%s diff=%s%n",
                worldName, world.seed(), player.x, player.y, player.z,
                feet, head, below, solid, vitals.hp, vitals.hunger,
                gameMode, difficulty.label);
        StringBuilder kit = new StringBuilder("[qa-create] hotbar:");
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.slots[i];
            kit.append(' ').append(s == null || s.isEmpty() ? "-" : s.toString());
        }
        System.out.println(kit);
    }

    /** Places the player at a nice dry spot (new worlds only). */
    public void spawnPlayer() {
        double[] s = world.findSpawn();
        setSpawnPoint(s[0], s[1], s[2]);
        player.setPosition(s[0], s[1], s[2], 0, 0, false);
        fallPeakY = s[1];
        System.out.printf("Spawned at %.1f / %.1f / %.1f%n", s[0], s[1], s[2]);
    }

    /** QA: nearest deterministic village (region spiral around the player). */
    private WorldGen.Village qaNearestVillage() {
        int pcx = Math.floorDiv((int) Math.floor(player.x), Chunk.SIZE);
        int pcz = Math.floorDiv((int) Math.floor(player.z), Chunk.SIZE);
        int prx = Math.floorDiv(pcx, Config.VILLAGE_REGION_CHUNKS);
        int prz = Math.floorDiv(pcz, Config.VILLAGE_REGION_CHUNKS);
        for (int ring = 0; ring < 16; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    WorldGen.Village v = world.gen().villageInRegion(prx + dx, prz + dz);
                    if (v != null) return v;
                }
            }
        }
        return null;
    }

    /** CLI-provided view angles; buildTestScene keeps them instead of its
     *  own defaults so screenshot automation can face any direction. */
    private Float qaYawDeg, qaPitchDeg;

    public void setInitialView(Float yawDeg, Float pitchDeg) {
        qaYawDeg = yawDeg;
        qaPitchDeg = pitchDeg;
        if (yawDeg != null) player.yaw = Math.toRadians(yawDeg);
        if (pitchDeg != null) {
            double lim = Math.toRadians(89.5);
            player.pitch = Math.max(-lim, Math.min(lim, Math.toRadians(pitchDeg)));
        }
    }

    /** For screenshot automation: force a UI mode. */
    public void forceMode(String m) {
        switch (m) {
            case "inv" -> { gotoMode(Mode.INV); setMouseCaptured(false); }
            case "inv3" -> { table3 = true; updateCraftResult(); gotoMode(Mode.INV); setMouseCaptured(false); }
            case "chat" -> { gotoMode(Mode.CHAT); }
            case "pause" -> { gotoMode(Mode.PAUSE); setMouseCaptured(false); }
            case "dead" -> { vitals.hp = 0; gotoMode(Mode.DEAD); setMouseCaptured(false); }
            case "title" -> { startAtTitle(); }
            case "create" -> { startAtTitle(); gotoMode(Mode.CREATE); }
            case "qacreate" -> {                 // F3 QA: open Create screen, prefill it,
                startAtTitle();                   // and arm a simulated ENTER press
                gotoMode(Mode.CREATE);
                createFocus = 0;
                applyQaCreateArg();
            }
            case "qacontinue" -> {               // F3 QA: click "Load Last Save"
                startAtTitle();
                gotoMode(Mode.CREATE);
                qaContinueEnter = true;
            }
            case "multiplayer" -> { startAtTitle(); gotoMode(Mode.MULTIPLAYER); }
            case "options" -> { startAtTitle(); optionsReturn = "title"; gotoMode(Mode.OPTIONS); }
            case "play" -> { gotoMode(Mode.PLAY); setMouseCaptured(true); }
            case "computer", "computermc", "computersnake", "computerpong",
                 "computergap", "computernotepad" -> {
                // QA: place a computer two blocks ahead, on the ground, open it,
                // and (for the suffixed modes) open one app directly
                int cx = (int) Math.floor(player.x) + 2;
                int cz = (int) Math.floor(player.z);
                int gy = -1;
                for (int y = Chunk.HEIGHT - 2; y > 1; y--) {
                    if (world.getBlock(cx, y, cz) != Block.AIR) { gy = y + 1; break; }
                }
                if (gy > 0) {
                    world.setBlock(cx, gy, cz, Block.COMPUTER);
                    openComputerAt(cx, gy, cz);
                    if (!m.equals("computer") && openComputer != null) {
                        openComputer.qaOpen(switch (m) {
                            case "computermc" -> 0;
                            case "computersnake" -> 1;
                            case "computerpong" -> 2;
                            case "computergap" -> 3;
                            default -> 4;
                        });
                    }
                }
            }
            case "slot9" -> { inv.selected = 8; }   // QA: empty hotbar slot (bare hand)
            case "slot1" -> { inv.selected = 0; }
            case "tool" -> { inv.selected = 4; }    // QA: wooden pickaxe in hand
            case "sword" -> { inv.selected = 5; }   // QA: wooden sword in hand
            case "bow" -> { inv.selected = 6; }     // QA: bow in hand
            case "bowdraw" -> {                     // QA: mid-draw bow pose
                inv.selected = 6;
                bowDraw = 0.75f;
                qaHoldBow = true;
            }
            case "eat" -> {                         // QA: mid-eat pose
                inv.selected = 2;
                vitals.hunger = 15;
                eating = true;
                eatTimer = 0.8f;
                qaHoldEat = true;
            }
            case "drops" -> {                       // QA: scattered item entities
                player.pitch = Math.toRadians(-62);  // look down at the drops
                double px = player.x, py = player.y + 0.6, pz = player.z;
                double[][] offs = {{1.5, 0.6, 0.5}, {1.9, 1.2, -0.4}, {-1.4, 0.9, 1.1},
                                 {-1.8, 0.5, -0.7}, {1.3, 1.5, 1.2}, {-1.1, 1.2, 0.3}};
                byte[] ids = {Block.LOG, Items.STONE_PICKAXE, Block.BREAD,
                               Items.ARROW, Block.SAND, Block.COBBLE};
                for (int i = 0; i < offs.length; i++) {
                    ItemEntity drop = new ItemEntity(ids[i], 1,
                            px + offs[i][0], py + offs[i][1], pz + offs[i][2]);
                    drop.vx = drop.vy = drop.vz = 0;   // QA: stay put
                    drop.pickupDelay = 9999;           // QA: never collect
                    items.add(drop);
                }
            }
            case "mobs" -> {                        // QA: one of each mob in front
                double px = player.x, py = player.y, pz = player.z;
                // horizontal forward/right vectors (yaw only)
                double fx = -Math.sin(player.yaw), fz = -Math.cos(player.yaw);
                double rx = Math.cos(player.yaw), rz = -Math.sin(player.yaw);
                Mob.Type[] row0 = {Mob.Type.PIG, Mob.Type.SHEEP, Mob.Type.COW,
                                   Mob.Type.CHICKEN};
                Mob.Type[] row1 = {Mob.Type.ZOMBIE, Mob.Type.SKELETON,
                                   Mob.Type.CREEPER, Mob.Type.SPIDER};
                double[] lat = {-3.9, -1.3, 1.3, 3.9};
                double dist = 7.0;
                String md = System.getenv("MOBS_DIST");
                if (md != null) { try { dist = Double.parseDouble(md); } catch (NumberFormatException ignored) {} }
                for (int i = 0; i < row0.length; i++) {
                    double mx = px + fx * dist + rx * lat[i];
                    double mz = pz + fz * dist + rz * lat[i];
                    Mob mob = new Mob(row0[i], nextMobId++, mx, py + 1, mz);
                    mob.yaw = (float) (player.yaw + Math.PI);   // face the camera
                    mob.prevYaw = mob.yaw;                      // no spawn spin
                    mobs.add(mob);
                    mx = px + fx * (dist + 6) + rx * lat[i];
                    mz = pz + fz * (dist + 6) + rz * lat[i];
                    Mob mob2 = new Mob(row1[i], nextMobId++, mx, py + 1, mz);
                    mob2.yaw = mob.yaw;
                    mob2.prevYaw = mob2.yaw;
                    mobs.add(mob2);
                }
                qaFreezeMobs = true;            // QA: hold the lineup still
                player.pitch = Math.toRadians(-8);
            }
            case "glass" -> {                       // QA: stained glass + ice wall
                int bx = (int) Math.floor(player.x) + 3;
                int bz = (int) Math.floor(player.z) - 2;
                int gy = -1;
                for (int y = Chunk.HEIGHT - 2; y > 1; y--) {
                    if (world.getBlock(bx, y, bz) != Block.AIR) { gy = y + 1; break; }
                }
                if (gy > 0) {
                    for (int i = 0; i < 8; i++) {
                        world.setBlock(bx, gy + i / 4, bz + i % 4,
                                (byte) (Block.STAINED_GLASS_WHITE + i));
                    }
                    world.setBlock(bx + 1, gy, bz, Block.ICE);
                    world.setBlock(bx + 1, gy + 1, bz, Block.SEA_LANTERN);
                    world.setBlock(bx + 1, gy + 2, bz, Block.GRANITE);
                    world.setBlock(bx + 1, gy + 3, bz, Block.DEEPSLATE);
                }
            }
            case "walksim" -> qaWalkSim = true;     // QA: hold W forever (animation test)
            case "survival" -> setGameMode(GameMode.SURVIVAL, false);
            case "creative" -> {
                setGameMode(GameMode.CREATIVE, false);
                inv.add(Block.STONE, 32);
                inv.add(Block.LOG, 16);
                openInventory();           // QA: show the creative palette screen
            }
            case "hunger" -> {                      // QA: show drained food + low hearts
                vitals.hunger = 5;
                vitals.saturation = 0;
                vitals.hp = 9;
            }
            case "wet" -> {                         // QA: underwater + half air
                int fx = (int) Math.floor(player.x);
                int fz = (int) Math.floor(player.z);
                // the scene is built before the first frame streams anything:
                // generate the affected chunks synchronously first
                for (int cx = Math.floorDiv(fx - 2, Chunk.SIZE);
                     cx <= Math.floorDiv(fx + 2, Chunk.SIZE); cx++) {
                    for (int cz = Math.floorDiv(fz - 2, Chunk.SIZE);
                         cz <= Math.floorDiv(fz + 2, Chunk.SIZE); cz++) {
                        if (world.getChunk(cx, cz) == null) world.generateChunk(cx, cz);
                    }
                }
                int gy = world.gen().heightAt(fx, fz) + 1;
                // 3x3 glass pool, 4 deep, glowstone floor: bright + clearly water
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dy = -5; dy <= 0; dy++) {
                            byte b;
                            if (dy == 0) b = Block.AIR;              // open lid
                            else if (dy == -5) b = Block.GLOWSTONE;  // lit floor
                            else if (Math.abs(dx) == 1 || Math.abs(dz) == 1)
                                b = Block.GLASS;                     // glass walls
                            else b = Block.WATER;                    // the pool
                            world.setBlock(fx + dx, gy + dy, fz + dz, b);
                        }
                    }
                }
                qaSubmerge = true;
                qaSubmergeY = gy - 3.4;
                player.setPosition(player.x, qaSubmergeY, player.z,
                        player.yaw, Math.toRadians(-22), false);
                vitals.air = Vitals.AIR_MAX_SECONDS * 0.4f;
                fallPeakY = player.y;
            }
            case "rain" -> {
                weather.set(Weather.State.RAIN, world.seed());
                weather.wetness = 1f;
                weather.timer = 9999f;    // QA: hold the storm for long captures
            }
            case "village" -> {                     // QA: stand at a village well
                if (!worldActive) { spawnPlayer(); worldActive = true; }
                gotoMode(Mode.PLAY);
                setMouseCaptured(true);
                WorldGen.Village v = qaNearestVillage();
                if (v != null) {
                    int vcx = Math.floorDiv(v.cx, Chunk.SIZE);
                    int vcz = Math.floorDiv(v.cz, Chunk.SIZE);
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            if (world.getChunk(vcx + dx, vcz + dz) == null) {
                                world.generateChunk(vcx + dx, vcz + dz);
                            }
                        }
                    }
                    // 10 blocks south of the well, looking straight at it
                    player.setPosition(v.cx + 0.5, v.baseY + 1.0, v.cz + 10.5,
                            0f, Math.toRadians(-10), false);
                    fallPeakY = player.y;
                }
            }
            case "cave" -> {                        // QA: stand inside a big cave
                if (!worldActive) { spawnPlayer(); worldActive = true; }
                gotoMode(Mode.PLAY);
                setMouseCaptured(true);
                int fx = (int) Math.floor(player.x);
                int fz = (int) Math.floor(player.z);
                for (int cx = Math.floorDiv(fx - 2, Chunk.SIZE);
                     cx <= Math.floorDiv(fx + 2, Chunk.SIZE); cx++) {
                    for (int cz = Math.floorDiv(fz - 2, Chunk.SIZE);
                         cz <= Math.floorDiv(fz + 2, Chunk.SIZE); cz++) {
                        if (world.getChunk(cx, cz) == null) world.generateChunk(cx, cz);
                    }
                }
                // descend until the column opens into a cave pocket
                // (never above lava: the classic lava lakes live at the bottom)
                int cy = -1;
                for (int y = Config.SEA_LEVEL - 20; y >= 12; y--) {
                    byte floor = world.getBlock(fx, y - 1, fz);
                    if (world.getBlock(fx, y, fz) == Block.AIR
                            && world.getBlock(fx, y + 1, fz) == Block.AIR
                            && floor != Block.AIR && !Block.isLava(floor)
                            && !Block.isLava(world.getBlock(fx, y, fz))
                            && !Block.isLava(world.getBlock(fx + 1, y, fz))) {
                        cy = y;
                        break;
                    }
                }
                if (cy < 0) {
                    // fallback: carve a small showroom pocket with an ore wall
                    cy = 40;
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            for (int dy = 0; dy <= 3; dy++) {
                                world.setBlock(fx + dx, cy + dy, fz + dz, Block.AIR);
                            }
                            world.setBlock(fx + dx, cy - 1, fz + dz,
                                    dx == 2 ? Block.DIAMOND_ORE : Block.IRON_ORE);
                        }
                    }
                }
                // light the cavern so the screenshot is readable
                world.setBlock(fx - 1, cy, fz + 1, Block.GLOWSTONE);
                world.setBlock(fx + 2, cy + 1, fz - 1, Block.GLOWSTONE);
                player.setPosition(fx + 0.5, cy, fz + 0.5,
                        Math.toRadians(140), Math.toRadians(2), false);
                burnTime = 0;                       // QA: extinguish any lava touch
                vitals.hp = Math.max(vitals.hp, 20);
                fallPeakY = player.y;
            }
            case "ocean" -> {                       // QA: hover above deep open water
                if (!worldActive) { spawnPlayer(); worldActive = true; }
                gotoMode(Mode.PLAY);
                setMouseCaptured(true);
                int px = (int) Math.floor(player.x);
                int pz = (int) Math.floor(player.z);
                // spiral out from spawn until a 5x5 patch of open water is found
                int wx = px, wz = pz, found = 0;
                outer:
                for (int r = 0; r < 128; r += 4) {
                    for (int a = 0; a < 24; a++) {
                        int cx = px + (int) Math.round(Math.cos(a / 24.0 * 2 * Math.PI) * r);
                        int cz = pz + (int) Math.round(Math.sin(a / 24.0 * 2 * Math.PI) * r);
                        boolean allWater = true;
                        for (int dx = -2; dx <= 2 && allWater; dx++)
                            for (int dz = -2; dz <= 2 && allWater; dz++)
                                if (world.gen().heightAt(cx + dx, cz + dz)
                                        > Config.SEA_LEVEL - 3) allWater = false;
                        if (allWater) { wx = cx; wz = cz; found = 1; break outer; }
                    }
                }
                for (int cxc = Math.floorDiv(wx - 2, Chunk.SIZE);
                     cxc <= Math.floorDiv(wx + 2, Chunk.SIZE); cxc++)
                    for (int czc = Math.floorDiv(wz - 2, Chunk.SIZE);
                         czc <= Math.floorDiv(wz + 2, Chunk.SIZE); czc++)
                        if (world.getChunk(cxc, czc) == null) world.generateChunk(cxc, czc);
                int gy = world.gen().heightAt(wx, wz);
                float hover = Math.max(gy + 7, Config.SEA_LEVEL + 7);
                player.setPosition(wx + 0.5, hover, wz + 0.5, player.yaw,
                        Math.toRadians(-52), true);
                fallPeakY = player.y;
                if (found == 0) toast("QA ocean: no open water found nearby");
            }
            case "thunder" -> {
                weather.set(Weather.State.THUNDER, world.seed());
                weather.wetness = 1f;
                weather.timer = 60f;
                weather.flash = 0.9f;
            }
            case "keys" -> { gotoMode(Mode.KEYS); setMouseCaptured(false); }
            case "fs" -> {                          // QA: live fullscreen toggle (F11 path)
                toggleFullscreen();
                toggleFullscreen();                 // and back out again - must not break
                toggleFullscreen();                 // end in fullscreen
            }
            case "sound" -> {
                if (!worldActive) { spawnPlayer(); worldActive = true; }
                optionsPage = 1;
                startAtTitle();
                gotoMode(Mode.OPTIONS);
            }
            case "mine" -> {
                // QA: show the block-breaking crack overlay on a block ahead
                gotoMode(Mode.PLAY);
                setMouseCaptured(true);
                // clear plants around and ahead of the player so nothing
                // transparent blocks the view of the decal
                int pfx = (int) Math.floor(player.x);
                int pfz = (int) Math.floor(player.z);
                int pfy = (int) Math.floor(player.y);
                for (int dx = -1; dx <= 4; dx++) {
                    for (int dz = -6; dz <= 2; dz++) {
                        for (int dy = 0; dy <= 3; dy++) {
                            byte b = world.getBlock(pfx + dx, pfy + dy, pfz + dz);
                            if (b != Block.AIR && !Block.by(b).solid) {
                                world.setBlock(pfx + dx, pfy + dy, pfz + dz, Block.AIR);
                            }
                        }
                    }
                }
                // pick an explicit target ~4 m ahead at ground level: a plain
                // raycast can hit the block under the player (the spawn spot
                // may be a small depression), putting the camera INSIDE the
                // decal cube where its far faces surround the whole view
                double[] dir = player.lookDir();
                int tx = (int) Math.floor(player.eyeX() + dir[0] * 4.0);
                int tz = (int) Math.floor(player.eyeZ() + dir[2] * 4.0);
                // generate the target chunk synchronously, then snap to the
                // REAL solid surface (heightAt is the formula, but trees and
                // decorations can raise the actual block above it)
                for (int cx = Math.floorDiv(tx - 1, Chunk.SIZE);
                     cx <= Math.floorDiv(tx + 1, Chunk.SIZE); cx++) {
                    for (int cz = Math.floorDiv(tz - 1, Chunk.SIZE);
                         cz <= Math.floorDiv(tz + 1, Chunk.SIZE); cz++) {
                        if (world.getChunk(cx, cz) == null) world.generateChunk(cx, cz);
                    }
                }
                int ty = world.gen().heightAt(tx, tz);
                for (int yy = Chunk.HEIGHT - 1; yy > 0; yy--) {
                    if (Block.by(world.getBlock(tx, yy, tz)).solid) { ty = yy; break; }
                }
                // aim the camera at the target cube's center
                double dxm = (tx + 0.5) - player.eyeX();
                double dym = (ty + 0.5) - player.eyeY();
                double dzm = (tz + 0.5) - player.eyeZ();
                player.pitch = Math.atan2(dym, Math.hypot(dxm, dzm));
                mining = true;
                mineForced = true;
                mineProgress = 0.85f;   // late stage: dense, visible cracks
                mineX = tx;
                mineY = ty;
                mineZ = tz;
            }
        }
    }

    /** For screenshot automation: show the F3 debug overlay. */
    public void enableDebug() {
        showDebug = true;
    }

    /** Centralized game-mode switch: updates every dependent system at once. */
    public void setGameMode(GameMode m, boolean announce) {
        if (m == gameMode) return;
        gameMode = m;
        if (!m.canFly && player.flying) {
            player.flying = false;      // survival must never keep flight
            player.vy = 0;
        }
        if (announce) {
            toast("Game mode: " + m.label);
            addChat(null, "Game mode: " + m.label);
            if (sound != null) sound.playGlobal(SoundManager.Channel.UI, "switch", 0.7f);
        }
    }

    public GameMode gameMode() {
        return gameMode;
    }

    public void forceDayTime(double t) {
        this.dayTime = t * Config.DAY_LENGTH;
    }

    private void applySaveData(SaveManager.SaveData d) {
        if (worldRenderer != null) worldRenderer.deleteAll();
        world.reset(d.seed, d.edits);
        world.networked = false;
        world.chests.clear();
        world.furnaces.clear();
        computerCache.clear();   // mini-game sessions belong to their world
        player.setPosition(d.px, d.py, d.pz, d.yaw, d.pitch, d.flying);
        setSpawnPoint(d.px, d.py, d.pz);
        dayTime = d.dayTime;
        inv.selected = Math.floorMod(d.selectedSlot, 9);
        vitals.hp = Math.max(1, d.hp);
        vitals.hunger = Math.max(0, Math.min(Vitals.MAX_HUNGER, d.hunger));
        vitals.saturation = Math.max(0f, d.saturation);
        vitals.level = d.level;
        vitals.xp = d.xp;
        vitals.xpToNext = Math.max(1, d.xpToNext);
        fallPeakY = d.py;
        setGameMode(d.creative ? GameMode.CREATIVE : GameMode.SURVIVAL, false);
        weather.state = Weather.State.values()[Math.floorMod(d.weather, Weather.State.values().length)];
        weather.timer = (float) Math.max(1.0, d.weatherTimer);
        worldName = d.worldName == null ? "" : d.worldName;
        Difficulty diff = Difficulty.parse(d.difficulty);
        difficulty = diff != null ? diff : Difficulty.NORMAL;
        if (d.generatorVersion != SaveManager.GENERATOR_VERSION) {
            // F3: terrain generator was rewritten; warn about unexplored borders
            toast("Old save - new terrain may differ at unexplored borders");
        }
        java.util.Arrays.fill(armor, ItemStack.EMPTY);
        for (int i = 0; i < d.armor.length && i < armor.length; i++) {
            armor[i] = d.armor[i] == null ? ItemStack.EMPTY : d.armor[i];
        }
        for (int i = 0; i < d.inventory.length && i < inv.slots.length; i++) {
            inv.set(i, d.inventory[i] == null ? ItemStack.EMPTY : d.inventory[i]);
        }
        world.chests.putAll(d.chests);
        for (Map.Entry<Long, SaveManager.FurnaceSave> e : d.furnaces.entrySet()) {
            World.FurnaceState f = world.furnaceAt(unpackX(e.getKey()), unpackY(e.getKey()), unpackZ(e.getKey()));
            f.input = orEmpty(e.getValue().input);
            f.fuel = orEmpty(e.getValue().fuel);
            f.output = orEmpty(e.getValue().output);
            f.burnSeconds = e.getValue().burnSeconds;
            f.burnMax = e.getValue().burnMax;
            f.cookSeconds = e.getValue().cookSeconds;
        }
        orbs.clear();
        mobs.clear();
        for (SaveManager.MobSave m : d.mobs) {
            int typeOrd = Math.floorMod(m.type(), Mob.Type.values().length);
            Mob mob = new Mob(Mob.Type.values()[typeOrd], nextMobId++, m.x(), m.y(), m.z());
            mob.yaw = m.yaw();
            mob.hp = m.hp();
            mobs.add(mob);
        }
        target = null;
    }

    private static int unpackX(long k) { return (int) (k >> 38) & 0x3FFFFFF; }
    private static int unpackZ(long k) { return (int) (k >> 12) & 0x3FFFFFF; }
    private static int unpackY(long k) { return (int) (k & 0xFFF); }
    private static ItemStack orEmpty(ItemStack s) { return s == null ? ItemStack.EMPTY : s; }

    public void shutdown() {
        try {
            saveWorld(false);
        } catch (Exception e) {
            System.err.println("Auto-save on exit failed: " + e);
        }
        if (server != null) server.kickAll("Server closed");
        if (client != null) client.close();
        if (sound != null) sound.shutdown();
        if (cloudRenderer != null) cloudRenderer.dispose();
        MemoryUtil.memFree(sizeX.buf);
        MemoryUtil.memFree(sizeY.buf);
        MemoryUtil.memFree(mouseX);
        MemoryUtil.memFree(mouseY);
    }

    // ---- Save / load --------------------------------------------------------

    private SaveManager.PlayerStateLike playerState() {
        List<SaveManager.MobSave> mobSaves = new ArrayList<>();
        for (Mob m : mobs) {
            mobSaves.add(new SaveManager.MobSave((byte) m.type.ordinal(),
                    m.x, m.y, m.z, m.yaw, m.hp));
        }
        Map<Long, SaveManager.FurnaceSave> furn = new HashMap<>();
        for (Map.Entry<Long, World.FurnaceState> e : world.furnaces.entrySet()) {
            World.FurnaceState f = e.getValue();
            SaveManager.FurnaceSave fs = new SaveManager.FurnaceSave();
            fs.input = f.input; fs.fuel = f.fuel; fs.output = f.output;
            fs.burnSeconds = f.burnSeconds; fs.burnMax = f.burnMax; fs.cookSeconds = f.cookSeconds;
            furn.put(e.getKey(), fs);
        }
        final List<SaveManager.MobSave> fm = mobSaves;
        final Map<Long, SaveManager.FurnaceSave> ff = furn;
        final ItemStack[] armorCopy = java.util.Arrays.copyOf(armor, armor.length);
        final String wname = worldName;
        final String wdiff = difficulty.label;
        final int lvl = vitals.level, xpv = vitals.xp, xpn = vitals.xpToNext;
        return new SaveManager.PlayerStateLike() {
            public double x() { return player.x; }
            public double y() { return player.y; }
            public double z() { return player.z; }
            public double yaw() { return player.yaw; }
            public double pitch() { return player.pitch; }
            public boolean flying() { return player.flying; }
            public int selectedSlot() { return inv.selected; }
            public int hp() { return vitals.hp; }
            public ItemStack[] inventory() { return inv.slots; }
            public List<SaveManager.MobSave> mobs() { return fm; }
            public boolean creative() { return gameMode == GameMode.CREATIVE; }
            public int hunger() { return vitals.hunger; }
            public float saturation() { return vitals.saturation; }
            public byte weatherState() { return (byte) weather.state.ordinal(); }
            public double weatherTimer() { return weather.timer; }
            public ItemStack[] armor() { return armorCopy; }
            public int level() { return lvl; }
            public int xp() { return xpv; }
            public int xpToNext() { return xpn; }
            public String worldName() { return wname; }
            public String difficulty() { return wdiff; }
            public java.util.Map<Long, SaveManager.FurnaceSave> furnaces() { return ff; }
        };
    }

    private void saveWorld(boolean announce) {
        if (client != null) return; // clients don't save the shared world
        if (!worldActive) return;   // never save an unused world from the menus
        try {
            SaveManager.save(SaveManager.savePath(), world, playerState(), dayTime);
            if (announce) toast("World saved");
        } catch (Exception e) {
            if (announce) toast("Save failed: " + e.getMessage());
            System.err.println("Save failed: " + e);
        }
    }

    private void loadWorld(boolean announce) {
        if (client != null || server != null) {
            if (announce) toast("Not available in multiplayer");
            return;
        }
        if (!SaveManager.saveExists()) {
            if (announce) toast("No saved world found");
            return;
        }
        try {
            applySaveData(SaveManager.load(SaveManager.savePath()));
            worldActive = true;
            if (announce) toast("World loaded");
        } catch (Exception e) {
            if (announce) toast("Load failed: " + e.getMessage());
            System.err.println("Load failed: " + e);
        }
    }

    // ---- World lifecycle (menus) --------------------------------------------

    /** Opens the title menu (fresh startup or quit-to-title). */
    public void startAtTitle() {
        gotoMode(Mode.TITLE);
        setMouseCaptured(false);
        optionsReturn = "title";
        pickSplash();
    }

    /** Picks a random yellow splash text for the title screen. */
    private void pickSplash() {
        splash = SPLASHES[rng.nextInt(SPLASHES.length)];
    }

    /** Starts a fresh world with the given seed from the Create screen. */
    public void startNewWorld(long seed) {
        startNewWorld(seed, GameMode.SURVIVAL);
    }

    /** Starts a fresh world with an explicit game mode (Create screen). */
    public void startNewWorld(long seed, GameMode mode) {
        startNewWorld(seed, mode, "", Difficulty.NORMAL);
    }

    /** Starts a fresh world with name + difficulty (new Create screen). */
    public void startNewWorld(long seed, GameMode mode, String name, Difficulty diff) {
        VanillaData.resetForNewWorld();   // advancement/toast state is per world
        if (worldRenderer != null) worldRenderer.deleteAll();
        world.reset(seed, null);
        world.networked = false;
        world.chests.clear();
        world.furnaces.clear();
        computerCache.clear();   // mini-game sessions belong to their world
        inv.clear();
        inv.selected = 0;
        java.util.Arrays.fill(armor, ItemStack.EMPTY);
        vitals.level = 0;
        vitals.xp = 0;
        vitals.xpToNext = 10;
        orbs.clear();
        giveStarterKit();
        vitals.healFull();
        setGameMode(mode, false);
        difficulty = diff != null ? diff : Difficulty.NORMAL;
        worldName = name == null ? "" : name.trim();
        weather.set(Weather.State.CLEAR, seed);
        mobs.clear();
        items.clear();
        ghosts.clear();
        netMobViews.clear();
        spawnPlayer();
        dayTime = Config.DAY_START * Config.DAY_LENGTH;
        worldActive = true;
        this.mode = Mode.PLAY;
        setMouseCaptured(true);
        addChat(null, "New world" + (worldName.isEmpty() ? "" : " '" + worldName + "'")
                + " - seed " + seed + " (" + mode.label + ", " + difficulty.label + ")");
    }

    /** Loads the last save from the Create screen. */
    public boolean continueWorld() {
        if (client != null || server != null) { toast("Not available in multiplayer"); return false; }
        if (!SaveManager.saveExists()) { toast("No saved world found"); return false; }
        try {
            applySaveData(SaveManager.load(SaveManager.savePath()));
            world.networked = false;
            worldActive = true;
            gotoMode(Mode.PLAY);
            setMouseCaptured(true);
            toast("World loaded");
            return true;
        } catch (Exception e) {
            toast("Load failed: " + e.getMessage());
            System.err.println("Load failed: " + e);
            return false;
        }
    }

    /** Saves (if active) and leaves any session, returning to the title menu. */
    public void quitToTitle() {
        saveWorld(false);
        if (server != null) {
            server.kickAll("Host left the game");
            server = null;
        }
        if (client != null) {
            client.close();
            client = null;
        }
        ghosts.clear();
        netMobViews.clear();
        mobs.clear();
        items.clear();
        if (worldRenderer != null) worldRenderer.deleteAll();
        worldActive = false;
        gotoMode(Mode.TITLE);
        setMouseCaptured(false);
        optionsReturn = "title";
        toast("Saved and quit to title");
    }

    // ---- Mouse / window helpers ---------------------------------------------

    private void setMouseCaptured(boolean captured) {
        if (mouseCaptured == captured) return;
        mouseCaptured = captured;
        if (captured) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
            if (GLFW.glfwRawMouseMotionSupported()) {
                GLFW.glfwSetInputMode(window, GLFW.GLFW_RAW_MOUSE_MOTION, GLFW.GLFW_TRUE);
            }
        } else {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        }
    }

    private double[] windowSize() {
        sizeX.rewind();
        sizeY.rewind();
        GLFW.glfwGetWindowSize(window, sizeX.buf, sizeY.buf);
        return new double[] {sizeX.get(), sizeY.get()};
    }

    private double[] mousePos() {
        GLFW.glfwGetCursorPos(window, mouseX, mouseY);
        return new double[] {mouseX.get(0), mouseY.get(0)};
    }

    /** Mouse position in GUI units (screen pixels / integer GUI scale). */
    private double[] mouseGui() {
        double[] m = mousePos();
        int s = Math.max(1, ui != null ? ui.scale() : 1);
        return new double[] {m[0] / s, m[1] / s};
    }

    /** Toggles between windowed and fullscreen (F11 / Options). */
    public void toggleFullscreen() {
        boolean wasFs = GLFW.glfwGetWindowMonitor(window) != MemoryUtil.NULL;
        if (!wasFs) {
            // remember the current windowed geometry so leaving fullscreen
            // restores exactly what the user had (size AND position)
            sizeX.rewind();
            sizeY.rewind();
            GLFW.glfwGetWindowPos(window, sizeX.buf, sizeY.buf);
            savedWinX = sizeX.get();
            savedWinY = sizeY.get();
            GLFW.glfwGetWindowSize(window, sizeX.buf, sizeY.buf);
            savedWinW = Math.max(320, sizeX.get());
            savedWinH = Math.max(240, sizeY.get());
            GLFWVidMode vm = GLFW.glfwGetVideoMode(GLFW.glfwGetPrimaryMonitor());
            if (vm != null) {
                GLFW.glfwSetWindowMonitor(window, GLFW.glfwGetPrimaryMonitor(),
                        0, 0, vm.width(), vm.height(), vm.refreshRate());
                Options.get().setFullscreen(true);
                toast("Fullscreen ON");
            }
        } else {
            GLFW.glfwSetWindowMonitor(window, MemoryUtil.NULL,
                    savedWinX, savedWinY, savedWinW, savedWinH, GLFW.GLFW_DONT_CARE);
            Options.get().setFullscreen(false);
            toast("Fullscreen OFF");
        }
    }

    private int savedWinX = 80, savedWinY = 80;
    private int savedWinW = Config.WIN_W, savedWinH = Config.WIN_H;

    /** Called once per frame: consumes transient input events. */
    public void frameInput() {
        if (input.consumePressed(GLFW.GLFW_KEY_F11)) {
            toggleFullscreen();
        }
        double[] ws = windowSize();
        input.setCenter(ws[0] / 2.0, ws[1] / 2.0);

        switch (mode) {
            case PLAY -> frameInputPlay();
            case PAUSE -> frameInputPause();
            case INV -> frameInputInventory();
            case COMPUTER -> frameInputComputer();
            case CHAT -> frameInputChat();
            case DEAD -> frameInputDead();
            case TITLE -> frameInputMenu();
            case CREATE -> frameInputCreate();
            case MULTIPLAYER -> frameInputMultiplayer();
            case OPTIONS -> frameInputOptions();
            case KEYS -> frameInputKeys();
        }

        if (mode != Mode.PLAY) {
            Player.Intent in = player.intent;
            in.forward = in.back = in.left = in.right = false;
            in.jumpHeld = in.descendHeld = in.sprint = false;
            leftHeld = rightHeld = false;
        }
    }

    private void frameInputPlay() {
        Options opts = Options.get();
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            gotoMode(Mode.PAUSE);
            setMouseCaptured(false);
            return;
        }
        if (input.consumePressed(opts.key(Options.K_INVENTORY))) {
            openInventory();
            return;
        }
        if (input.consumePressed(opts.key(Options.K_CHAT))) {
            openChat("");
            return;
        }
        if (input.consumePressed(opts.key(Options.K_COMMAND))) {
            openChat("/");
            return;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_F6)) {
            openLan();
            return;
        }
        if (input.consumePressed(opts.key(Options.K_DEBUG))) showDebug = !showDebug;
        if (input.consumePressed(opts.key(Options.K_CAMERA))) cycleCamera();
        if (input.consumePressed(GLFW.GLFW_KEY_F10)) saveWorld(true);
        if (input.consumePressed(GLFW.GLFW_KEY_F9)) loadWorld(true);

        // configurable fullscreen key + the fixed F11 (whichever is pressed)
        if (input.consumePressed(opts.key(Options.K_FULLSCREEN))
                || (opts.key(Options.K_FULLSCREEN) != GLFW.GLFW_KEY_F11
                    && input.consumePressed(GLFW.GLFW_KEY_F11))) {
            toggleFullscreen();
        }

        double[] look = input.consumeLookDelta(window);
        float sens = opts.mouseSens();
        float dySign = opts.invertY() ? -1f : 1f;
        player.applyLook(-look[0] * sens, -look[1] * sens * dySign);

        // Hotbar selection: number keys + mouse wheel
        for (int k = 0; k < 9; k++) {
            if (input.consumePressed(GLFW.GLFW_KEY_1 + k)) {
                inv.selected = k;
                ItemStack s = inv.hotbar(k);
                toast(s.isEmpty() ? "Empty slot" : Items.nameOf(s.id));
            }
        }
        int scroll = input.consumeScroll();
        if (scroll != 0) {
            inv.selected = Math.floorMod(inv.selected + scroll, 9);
            ItemStack s = inv.hotbar(inv.selected);
            toast(s.isEmpty() ? "Empty slot" : Items.nameOf(s.id));
        }

        // double-tap forward = sprint (classic input, works next to Ctrl)
        int fwdKey = opts.key(Options.K_FORWARD);
        if (input.consumePressed(fwdKey)) {
            if (simSeconds - lastForwardPress < 0.30) sprintLatch = true;
            lastForwardPress = simSeconds;
        }
        if (!input.down[fwdKey]) sprintLatch = false;

        int jumpKey = opts.key(Options.K_JUMP);

        // Double-tap space toggles CREATIVE flight only (survival can never fly)
        if (input.consumePressed(jumpKey)) {
            if (gameMode.canFly && simSeconds - lastSpacePress < 0.35) {
                player.flying = !player.flying;
                player.vy = 0;
                toast(player.flying ? "Flight enabled" : "Flight disabled");
                lastSpacePress = -1;
            } else {
                lastSpacePress = simSeconds;
            }
        }

        // Q drops one item from the selected hotbar slot (Ctrl+Q: whole stack)
        if (input.consumePressed(opts.key(Options.K_DROP))) {
            dropSelected(input.down[GLFW.GLFW_KEY_LEFT_CONTROL]
                      || input.down[GLFW.GLFW_KEY_RIGHT_CONTROL]);
        }

        Player.Intent in = player.intent;
        in.forward    = input.down[opts.key(Options.K_FORWARD)];
        in.back       = input.down[opts.key(Options.K_BACK)];
        in.left       = input.down[opts.key(Options.K_LEFT)];
        in.right      = input.down[opts.key(Options.K_RIGHT)];
        in.jumpHeld   = input.down[jumpKey];
        in.descendHeld = input.down[opts.key(Options.K_SNEAK)]
                      || input.down[GLFW.GLFW_KEY_RIGHT_SHIFT];
        // sprint gated by hunger in survival (classic rule), free in creative
        boolean wantSprint = input.down[opts.key(Options.K_SPRINT)]
                          || input.down[GLFW.GLFW_KEY_RIGHT_CONTROL]
                          || sprintLatch;
        in.sprint = wantSprint && (gameMode == GameMode.CREATIVE || vitals.canSprint());
        if (!in.sprint && wantSprint && gameMode.hungerEnabled
                && simSeconds - lastSprintHint > 4.0) {
            lastSprintHint = (float) simSeconds;
            toast("Too hungry to sprint");
        }
        // Sneak: shift while walking (flight uses shift to descend instead).
        player.sneaking = in.descendHeld && !player.flying;

        leftHeld = input.mouseLeft;
        rightHeld = input.mouseRight;
        if (input.consumeMouseLeftPress()) {
            mineForced = false;
            anim.triggerSwing();              // classic arm swing on every hit
            if (!attackOrBreak()) {
                if (gameMode.instantBreak) {
                    doBreak();
                    actionCooldown = Config.BLOCK_BREAK_REPEAT;
                } else {
                    startMining();   // classic hold-to-mine begins
                }
            }
            actionCooldown = Config.BLOCK_BREAK_REPEAT;
        }
        if (input.consumeMouseRightPress()) {
            ItemStack held = inv.held();
            if (!held.isEmpty() && Items.isArmor(held.id)) {
                // right-click equips the piece (swaps with the worn one)
                int slot = Items.armorSlot(held.id);
                ItemStack old = armor[slot];
                armor[slot] = held;
                inv.set(inv.selected, old.isEmpty() ? ItemStack.EMPTY : old);
                anim.triggerSwing();
                sound.playSelf(SoundManager.Channel.PLAYERS, "pop", 0.5f);
                toast("Equipped " + Items.nameOf(held.id));
            } else if (!held.isEmpty() && (Block.isFood(held.id) || Items.isFood(held.id))) {
                if (vitals.hunger < Vitals.MAX_HUNGER) {
                    eating = true;
                    eatTimer = 0;
                    eatSoundTimer = 0;
                } else {
                    toast("Not hungry");
                }
            } else if (!held.isEmpty() && Items.spawnEggType(held.id) >= 0) {
                useSpawnEgg(held);
            } else {
                anim.triggerSwing();
                doPlace();
                actionCooldown = Config.BLOCK_BREAK_REPEAT;
            }
        }
    }

    /** Rate-limits the "too hungry to sprint" toast. */
    private float lastSprintHint = -10f;

    // double-tap-forward sprint latch
    private double lastForwardPress = -10;
    private boolean sprintLatch = false;

    /** QA: freeze all mob AI so screenshot lineups hold still. */
    private boolean qaFreezeMobs = false;

    /** Q key: throws 1 item (or the whole stack with Ctrl) forward. */
    private void dropSelected(boolean wholeStack) {
        ItemStack s = inv.held();
        if (s.isEmpty()) return;
        int n = wholeStack ? s.count : 1;
        double[] dir = player.lookDir();
        ItemEntity e = new ItemEntity(s.id, n,
                player.eyeX() + dir[0] * 0.4,
                player.eyeY() - 0.2,
                player.eyeZ() + dir[2] * 0.4);
        e.vx = dir[0] * 7.0;
        e.vy = dir[1] * 7.0 + 1.2;
        e.vz = dir[2] * 7.0;
        e.pickupDelay = 1.1;
        items.add(e);
        inv.consume(inv.selected, n);
        if (sound != null) sound.playSelf(SoundManager.Channel.PLAYERS, "pop", 0.4f);
    }

    /** F5: first person -> third person rear -> third person front. */
    private void cycleCamera() {
        camMode = switch (camMode) {
            case FIRST_PERSON -> CameraMode.THIRD_REAR;
            case THIRD_REAR -> CameraMode.THIRD_FRONT;
            case THIRD_FRONT -> CameraMode.FIRST_PERSON;
        };
        toast(switch (camMode) {
            case FIRST_PERSON -> "First person";
            case THIRD_REAR -> "Third person (rear)";
            case THIRD_FRONT -> "Third person (front)";
        });
    }

    /** QA hook: force a character pose (--pose idle|walk|run|jump|mine|swim|sneak). */
    public void setForcePose(String p) {
        anim.forcePose = p;
    }

    /** QA hook: put a named item in hand for held-item screenshots (--held iron_pickaxe).
     *  Armor pieces are equipped onto the character instead (visible armor layer). */
    public void setHeldItem(String name) {
        String q = name.trim().replace('_', ' ').toUpperCase();
        byte id = com.mineclone.inventory.Items.findByName(q);
        if (id == 0) {
            // ids >= 128 wrap negative as signed bytes, so only 0 means
            // unknown here; findBlock's -1 is its own "not found" marker.
            id = findBlock(name);
            if (id < 0) { System.out.println("Unknown held item: " + name); return; }
        }
        if (id == 0) { System.out.println("Unknown held item: " + name); return; }
        for (int i = 0; i < inv.slots.length; i++) inv.slots[i] = ItemStack.EMPTY;
        if (Items.isArmor(id)) {
            armor[Items.armorSlot(id)] = new ItemStack(id, 1);
            inv.slots[0] = new ItemStack(id, 1);
        } else {
            inv.slots[0] = new ItemStack(id, 1);
        }
        inv.selected = 0;
    }

    /** QA hook: teleport the player (--tp x y z) for scenery screenshots. */
    public void qaTeleport(double x, double y, double z) {
        player.setPosition(x, y, z, player.yaw, player.pitch, false);
        fallPeakY = y;
    }

    /** QA hook: set the camera mode (--cam first|rear|front). */
    public void setCameraMode(String s) {
        camMode = switch (s) {
            case "rear" -> CameraMode.THIRD_REAR;
            case "front" -> CameraMode.THIRD_FRONT;
            default -> CameraMode.FIRST_PERSON;
        };
    }

    private double lastSpacePress = -1;

    private void frameInputPause() {
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            gotoMode(Mode.PLAY);
            setMouseCaptured(true);
            return;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_F6)) openLan();
        boolean click = input.consumeMouseLeftPress();
        if (click) {
            int id = menuClick();
            if (id == 1) { gotoMode(Mode.PLAY); setMouseCaptured(true); }
            else if (id == 2) { optionsReturn = "pause"; optionsPage = 0; gotoMode(Mode.OPTIONS); }
            else if (id == 3) { saveWorld(true); }
            else if (id == 4) { quitToTitle(); }
            if (id > 0) uiClick();
        }
        input.clearTransient();
    }

    /** Small UI click sound for button presses. */
    private void uiClick() {
        if (sound != null) sound.playGlobal(SoundManager.Channel.UI, "click", 0.55f);
    }

    // ---- Menu screens input ----------------------------------------------------

    /** Nano-time until which menu clicks are ignored after a mode switch
     *  (kills double-click carryover and stale-rect dispatch). */
    private long menuLockUntilNanos = 0;

    /** Central mode switch: clears stale menu rects and briefly locks menu
     *  clicks so one physical click can't fire buttons on the newly-entered
     *  screen (e.g. double-clicking Singleplayer used to trigger Create). */
    private void gotoMode(Mode m) {
        if (mode == m) return;
        mode = m;
        menuHits.clear();
        menuLockUntilNanos = System.nanoTime() + 250_000_000L;
    }

    /** Shared menu click resolution against the rects registered last frame. */
    private int menuClick() {
        if (System.nanoTime() < menuLockUntilNanos) return 0;
        double[] m = mouseGui();
        for (MenuHit h : menuHits) {
            if (h.contains(m[0], m[1])) return h.id;
        }
        return 0;
    }

    private void frameInputMenu() {
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            GLFW.glfwSetWindowShouldClose(window, true);
            return;
        }
        if (input.consumeMouseLeftPress()) {
            int id = menuClick();
            if (id == 1) gotoMode(Mode.CREATE);          // Singleplayer
            else if (id == 2) gotoMode(Mode.MULTIPLAYER); // Multiplayer
            else if (id == 3) { optionsReturn = "title"; optionsPage = 0; gotoMode(Mode.OPTIONS); }
            else if (id == 4) GLFW.glfwSetWindowShouldClose(window, true); // Quit
            if (id > 0) uiClick();
        }
        input.clearTransient();
    }

    private void frameInputCreate() {
        if (qaCreateEnter) {                      // F3 QA: simulated ENTER press -
            qaCreateEnter = false;                // same call a real keypress makes
            startFromSeedField();
            qaPrintCreateResult();
            // spawnPlayer() resets the view to (0,0); re-apply CLI angles so
            // --yaw/--pitch still control the QA screenshot camera
            if (qaYawDeg != null || qaPitchDeg != null) {
                setInitialView(qaYawDeg, qaPitchDeg);
            }
            return;
        }
        if (qaContinueEnter) {                    // F3 QA: simulated "Load Last Save" click
            qaContinueEnter = false;
            boolean ok = continueWorld();
            System.out.println("[qa-continue] continueWorld() returned " + ok
                    + " mode=" + mode + " worldActive=" + worldActive
                    + " seed=" + (worldActive ? world.seed() : -1));
            return;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) { gotoMode(Mode.TITLE); return; }
        // two text fields: world name (required) + seed (optional)
        String chars = input.drainChars();
        StringBuilder focused = createFocus == 0 ? nameInput : seedInput;
        if (input.consumePressed(GLFW.GLFW_KEY_BACKSPACE)
                || (input.down[GLFW.GLFW_KEY_BACKSPACE] && simSeconds - lastBackspace > 0.045)) {
            if (focused.length() > 0) focused.setLength(focused.length() - 1);
            lastBackspace = simSeconds;
        }
        focused.append(chars);
        if (input.consumePressed(GLFW.GLFW_KEY_TAB)) {
            createFocus = 1 - createFocus;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_ENTER) || input.consumePressed(GLFW.GLFW_KEY_KP_ENTER)) {
            startFromSeedField();
            return;
        }
        if (input.consumeMouseLeftPress()) {
            double[] m = mouseGui();
            if (createNameRect != null && inRect(createNameRect, m)) { createFocus = 0; }
            else if (createSeedRect != null && inRect(createSeedRect, m)) { createFocus = 1; uiClick(); }
            int id = menuClick();
            if (id == 1) startFromSeedField();          // Create New World
            else if (id == 2) continueWorld();           // Load Last Save
            else if (id == 3) gotoMode(Mode.TITLE);         // Back
            else if (id == 4) createMode = GameMode.SURVIVAL;  // mode toggle
            else if (id == 5) createMode = GameMode.CREATIVE;
            else if (id >= 6 && id <= 9) {                // the 4 difficulty buttons
                createDifficulty = Difficulty.values()[id - 6];
            }
            if (id > 0) uiClick();
        }
        input.clearTransient();
    }

    private static boolean inRect(float[] r, double[] m) {
        return r != null && m[0] >= r[0] && m[0] < r[0] + r[2] && m[1] >= r[1] && m[1] < r[1] + r[3];
    }

    private void startFromSeedField() {
        String name = nameInput.toString().trim();
        if (name.isEmpty()) {
            toast("Enter a world name first");
            createFocus = 0;
            return;
        }
        long seed;
        String s = seedInput.toString().trim();
        if (s.isEmpty()) {
            seed = rng.nextLong();
        } else {
            try {
                seed = Long.parseLong(s);
            } catch (NumberFormatException e) {
                seed = s.hashCode(); // text seeds work too
            }
        }
        startNewWorld(seed, createMode, name, createDifficulty);
        nameInput.setLength(0);
        seedInput.setLength(0);
        createFocus = 0;
    }

    private void frameInputMultiplayer() {
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) { gotoMode(Mode.TITLE); return; }
        // address text field
        String chars = input.drainChars();
        if (input.consumePressed(GLFW.GLFW_KEY_BACKSPACE)
                || (input.down[GLFW.GLFW_KEY_BACKSPACE] && simSeconds - lastBackspace > 0.045)) {
            if (addrInput.length() > 0) addrInput.setLength(addrInput.length() - 1);
            lastBackspace = simSeconds;
        }
        addrInput.append(chars);
        if (input.consumePressed(GLFW.GLFW_KEY_ENTER) || input.consumePressed(GLFW.GLFW_KEY_KP_ENTER)) {
            joinFromAddrField();
            return;
        }
        if (input.consumeMouseLeftPress()) {
            int id = menuClick();
            if (id == 1) hostFromMenu();               // Host (Open to LAN)
            else if (id == 2) joinFromAddrField();      // Join Server
            else if (id == 3) gotoMode(Mode.TITLE);        // Back
            if (id > 0) uiClick();
        }
        input.clearTransient();
    }

    private void hostFromMenu() {
        if (!worldActive) {
            startNewWorld(world.seed()); // fresh world with the startup seed
        }
        gotoMode(Mode.PLAY);
        setMouseCaptured(true);
        openLan();
    }

    private void joinFromAddrField() {
        String addr = addrInput.toString().trim();
        if (addr.isEmpty()) { toast("Enter an address (e.g. 127.0.0.1:25565)"); return; }
        connectTo(addr, Config.NET_PORT_DEFAULT);
    }

    private void frameInputOptions() {
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            Options.get().save();
            exitOptions();
            return;
        }
        // slider dragging (render distance / fov / sensitivity / volumes), GUI units
        double[] m = mouseGui();
        if (!input.mouseLeft) draggingSlider = -1;
        if (draggingSlider >= 0 && input.mouseLeft) {
            updateSliderValue(draggingSlider, m[0]);
        } else if (input.consumeMouseLeftPress()) {
            int id = menuClick();
            boolean handled = true;
            Options o = Options.get();
            if (optionsPage == 0) {
                switch (id) {
                    case 1 -> o.nextGuiScale();
                    case 2 -> {
                        boolean target = !o.fullscreen();
                        if (target != (GLFW.glfwGetWindowMonitor(window) != MemoryUtil.NULL)) {
                            toggleFullscreen();
                        }
                    }
                    case 3 -> o.setInvertY(!o.invertY());
                    case 4 -> o.setVsync(!o.vsync());
                    case 5 -> { optionsPage = 1; }               // Sound Options...
                    case 6 -> { rebindingAction = null; gotoMode(Mode.KEYS); } // Key Bindings...
                    case 7 -> {                                  // Graphics Fast/Fancy
                        boolean fancy = !o.fancyGraphics();
                        o.setFancyGraphics(fancy);
                        world.setFancy(fancy);   // re-mesh every chunk with/without AO
                        toast(fancy ? "Fancy graphics" : "Fast graphics");
                    }
                    case 8 -> o.setShowFps(!o.showFps());
                    case 10 -> o.setViewBobbing(!o.viewBobbing());
                    case 9 -> {
                        o.save();
                        exitOptions();
                    }
                    default -> handled = false;
                }
            } else {
                switch (id) {
                    case 1 -> o.setMuteAll(!o.muteAll());
                    case 2 -> optionsPage = 0;                   // back to video page
                    case 3 -> {
                        o.save();
                        exitOptions();
                    }
                    default -> handled = false;
                }
            }
            if (handled) {
                if (sound != null) Options.get().applyToAudio(sound);
                uiClick();
            } else {
                // pressing a slider track starts dragging it
                for (SliderRect s : sliderRects) {
                    if (m[0] >= s.x - 6 && m[0] <= s.x + s.w + 6
                            && m[1] >= s.y - 8 && m[1] <= s.y + s.h + 8) {
                        draggingSlider = s.id;
                        updateSliderValue(s.id, m[0]);
                        break;
                    }
                }
            }
        }
        input.clearTransient();
    }

    private void exitOptions() {
        mode = optionsReturn.equals("pause") ? Mode.PAUSE : Mode.TITLE;
        optionsPage = 0;
    }

    // ---- Key bindings screen (rebind by clicking then pressing a key) ---------

    private void frameInputKeys() {
        Options o = Options.get();
        if (rebindingAction != null) {
            // capture the next key press as the new binding
            for (int k = 0; k < Input.KEY_LAST; k++) {
                if (input.consumePressed(k)) {
                    if (k != GLFW.GLFW_KEY_ESCAPE) {
                        o.setKey(rebindingAction, k);
                    }
                    rebindingAction = null;
                    uiClick();
                    input.clearTransient();
                    return;
                }
            }
            input.clearTransient();
            return;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            Options.get().save();
            optionsPage = 0;
            mode = optionsReturn.equals("pause") ? Mode.PAUSE : Mode.TITLE;
            return;
        }
        if (input.consumeMouseLeftPress()) {
            int id = menuClick();
            if (id >= 1 && id <= actionsForBindings().length) {
                rebindingAction = actionsForBindings()[id - 1];
            } else if (id == actionsForBindings().length + 1) {
                o.initDefaultKeys();          // Reset
                uiClick();
            } else if (id == actionsForBindings().length + 2) {
                Options.get().save();
                optionsPage = 0;
                mode = optionsReturn.equals("pause") ? Mode.PAUSE : Mode.TITLE;
            }
            if (id > 0) uiClick();
        }
        input.clearTransient();
    }

    /** Ordered action list shown on the Key Bindings screen. */
    private static String[] actionsForBindings() {
        return new String[] {
                Options.K_FORWARD, Options.K_BACK, Options.K_LEFT, Options.K_RIGHT,
                Options.K_JUMP, Options.K_SNEAK, Options.K_SPRINT, Options.K_DROP,
                Options.K_INVENTORY, Options.K_CHAT, Options.K_COMMAND,
                Options.K_CAMERA, Options.K_DEBUG, Options.K_FULLSCREEN
        };
    }

    private static String actionLabel(String action) {
        return switch (action) {
            case Options.K_FORWARD -> "Walk Forwards";
            case Options.K_BACK -> "Walk Backwards";
            case Options.K_LEFT -> "Strafe Left";
            case Options.K_RIGHT -> "Strafe Right";
            case Options.K_JUMP -> "Jump";
            case Options.K_SNEAK -> "Sneak / Fly Down";
            case Options.K_SPRINT -> "Sprint / Fly Up Fast";
            case Options.K_DROP -> "Drop Item";
            case Options.K_INVENTORY -> "Inventory";
            case Options.K_CHAT -> "Chat";
            case Options.K_COMMAND -> "Command";
            case Options.K_CAMERA -> "Toggle Camera (F5)";
            case Options.K_DEBUG -> "Debug Overlay (F3)";
            case Options.K_FULLSCREEN -> "Fullscreen (F11)";
            default -> action;
        };
    }

    private static final int SLIDER_RD = 0, SLIDER_FOV = 1, SLIDER_SENS = 2;
    private static final int SLIDER_MASTER = 3, SLIDER_MUSIC = 4, SLIDER_WEATHER = 5,
            SLIDER_BLOCKS = 6, SLIDER_PLAYERS = 7, SLIDER_AMBIENT = 8;

    private void updateSliderValue(int id, double mx) {
        for (SliderRect s : sliderRects) {
            if (s.id != id) continue;
            float t = (float) ((mx - s.x) / s.w);
            t = Math.max(0f, Math.min(1f, t));
            Options o = Options.get();
            switch (id) {
                case SLIDER_RD -> o.setRenderDistance((int) Math.round(
                        Options.RD_MIN + t * (Options.RD_MAX - Options.RD_MIN)));
                case SLIDER_FOV -> o.setFovDeg(Options.FOV_MIN
                        + t * (Options.FOV_MAX - Options.FOV_MIN));
                case SLIDER_SENS -> o.setMouseSens(Options.SENS_MIN
                        + t * (Options.SENS_MAX - Options.SENS_MIN));
                case SLIDER_MASTER -> o.setMasterVolume(t);
                case SLIDER_MUSIC -> o.setMusicVolume(t);
                case SLIDER_WEATHER -> o.setWeatherVolume(t);
                case SLIDER_BLOCKS -> o.setBlocksVolume(t);
                case SLIDER_PLAYERS -> o.setPlayersVolume(t);
                case SLIDER_AMBIENT -> o.setAmbientVolume(t);
                default -> { }
            }
            if (sound != null) Options.get().applyToAudio(sound);
        }
    }

    private void frameInputDead() {
        if (input.consumePressed(GLFW.GLFW_KEY_R)) {
            respawn();
            return;
        }
        if (input.consumeMouseLeftPress()) {
            int id = menuClick();
            if (id == 1) respawn();
            else if (id == 2) {
                vitals.hp = Config.PLAYER_MAX_HP;
                quitToTitle();
            }
        }
        input.clearTransient();
    }

    private void frameInputChat() {
        String chars = input.drainChars();
        if (input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            gotoMode(Mode.PLAY);
            chatInput.setLength(0);
            return;
        }
        if (input.consumePressed(GLFW.GLFW_KEY_ENTER) || input.consumePressed(GLFW.GLFW_KEY_KP_ENTER)) {
            sendChatMessage(chatInput.toString());
            chatInput.setLength(0);
            gotoMode(Mode.PLAY);
            return;
        }
        boolean backNow = input.consumePressed(GLFW.GLFW_KEY_BACKSPACE);
        if (backNow || (input.down[GLFW.GLFW_KEY_BACKSPACE] && simSeconds - lastBackspace > 0.045)) {
            if (chatInput.length() > 0) chatInput.setLength(chatInput.length() - 1);
            lastBackspace = simSeconds;
        }
        chatInput.append(chars);
    }

    // ---- Menu UI state ---------------------------------------------------------

    private static final class MenuHit {
        final int id;
        final float x, y, w, h;
        MenuHit(int id, float x, float y, float w, float h) {
            this.id = id; this.x = x; this.y = y; this.w = w; this.h = h;
        }
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }
    private final List<MenuHit> menuHits = new ArrayList<>();
    private int nextMenuId = 1;

    private static final class SliderRect {
        final int id; final float x, y, w, h;
        SliderRect(int id, float x, float y, float w, float h) {
            this.id = id; this.x = x; this.y = y; this.w = w; this.h = h;
        }
    }
    private final List<SliderRect> sliderRects = new ArrayList<>();
    private int draggingSlider = -1;

    private final StringBuilder seedInput = new StringBuilder();
    private final StringBuilder addrInput = new StringBuilder();
    private final StringBuilder nameInput = new StringBuilder();
    private int createFocus = 0;             // 0 = world name, 1 = seed
    private float[] createNameRect = null;
    private float[] createSeedRect = null;

    // ---- Inventory screens ----------------------------------------------------

    private static final class SlotHit {
        final int kind;   // 0 hotbar, 1 main, 2 craft, 3 result
        final int index;
        final float x, y, size;
        SlotHit(int kind, int index, float x, float y, float size) {
            this.kind = kind; this.index = index; this.x = x; this.y = y; this.size = size;
        }
        boolean contains(double px, double py) {
            return px >= x && px < x + size && py >= y && py < y + size;
        }
    }
    private final List<SlotHit> slotHits = new ArrayList<>();
    private float[] panelRect = new float[4];
    private float[] palettePrevRect = null, paletteNextRect = null;

    private void openInventory() {
        table3 = false;
        gotoMode(Mode.INV);
        setMouseCaptured(false);
        updateCraftResult();
        sound.playSelf(SoundManager.Channel.UI, "inv_open", 0.6f);
    }

    /** Opens the crafting-table screen (3x3 grid). */
    private void openInventory3() {
        table3 = true;
        gotoMode(Mode.INV);
        setMouseCaptured(false);
        updateCraftResult();
        sound.playSelf(SoundManager.Channel.UI, "inv_open", 0.6f);
    }


    private void frameInputInventory() {
        if (input.consumePressed(GLFW.GLFW_KEY_E) || input.consumePressed(GLFW.GLFW_KEY_ESCAPE)) {
            closeInventory();
            return;
        }
        boolean leftClick = input.consumeMouseLeftPress();
        boolean rightClick = input.consumeMouseRightPress();
        if (!leftClick && !rightClick) return;
        double[] m = mouseGui();
        // palette page buttons first
        if (leftClick && palettePrevRect != null
                && m[0] >= palettePrevRect[0] && m[0] < palettePrevRect[0] + palettePrevRect[2]
                && m[1] >= palettePrevRect[1] && m[1] < palettePrevRect[1] + palettePrevRect[3]
                && palettePage > 0) {
            palettePage--;
            uiClick();
            return;
        }
        if (leftClick && paletteNextRect != null
                && m[0] >= paletteNextRect[0] && m[0] < paletteNextRect[0] + paletteNextRect[2]
                && m[1] >= paletteNextRect[1] && m[1] < paletteNextRect[1] + paletteNextRect[3]) {
            int pages = (creativePaletteIds().size() + PALETTE_PAGE - 1) / PALETTE_PAGE;
            if (palettePage < pages - 1) {
                palettePage++;
                uiClick();
            }
            return;
        }
        for (SlotHit s : slotHits) {
            if (!s.contains(m[0], m[1])) continue;
            if (s.kind == 3) {
                takeCraftResult();
            } else if (s.kind == 5) {
                clickCreativePalette(s.index, leftClick);
            } else {
                clickSlot(s.kind, s.index, leftClick);
            }
            updateCraftResult();
            return;
        }
    }

    /**
     * Creative palette click: with an empty cursor it grabs a stack (64, or
     * 1 on right-click); with something on the cursor it returns that stack
     * to the inventory first, so items can never be lost or duplicated.
     */
    private void clickCreativePalette(int paletteIndex, boolean leftClick) {
        byte id = paletteItem(paletteIndex);
        if (id == Block.AIR) return;
        if (!heldStack.isEmpty()) {
            int left = inv.add(heldStack.id, heldStack.count);
            if (left > 0) spawnItemStackDrop(heldStack.id, left);
            heldStack = ItemStack.EMPTY;
            return;
        }
        heldStack = new ItemStack(id, leftClick ? Config.MAX_STACK : 1);
        VanillaData.onItemObtained(id, heldStack.count);
        sound.playSelf(SoundManager.Channel.UI, "click", 0.4f);
    }

    /** The block/item id at a palette slot index (page-aware). */
    private byte paletteItem(int index) {
        List<Byte> all = creativePaletteIds();
        int i = palettePage * PALETTE_PAGE + index;
        return i >= 0 && i < all.size() ? all.get(i) : Block.AIR;
    }

    private static final int PALETTE_PAGE = 18;

    /** All blocks obtainable in creative (every placeable block + food). */
    private static List<Byte> creativePaletteIds() {
        List<Byte> out = new ArrayList<>();
        for (int id = 1; id < Block.COUNT; id++) {
            if (Block.by((byte) id) == null) continue;
            if (Block.by((byte) id).placeable || Block.isFood((byte) id)) out.add((byte) id);
        }
        out.add(Block.DOOR_LOWER_N);   // the placeable door item
        out.addAll(Items.all());       // tools, bow, arrows, stick, armor
        return out;
    }

    private ItemStack slotRef(int kind, int index) {
        return switch (kind) {
            case 0, 1 -> inv.slots[index];
            case 2 -> craftGrid[index];
            case 4 -> craftGrid3[index];
            case 6 -> armor[index];
            case 7 -> openChest != null ? openChest[index] : ItemStack.EMPTY;
            case 8 -> openFurnace != null ? furnaceSlot(index) : ItemStack.EMPTY;
            default -> ItemStack.EMPTY;
        };
    }

    private ItemStack furnaceSlot(int which) {
        return switch (which) {
            case 0 -> openFurnace.input;
            case 1 -> openFurnace.fuel;
            default -> openFurnace.output;
        };
    }

    private void setFurnaceSlot(int which, ItemStack s) {
        switch (which) {
            case 0 -> openFurnace.input = s;
            case 1 -> openFurnace.fuel = s;
            default -> openFurnace.output = s;
        }
    }

    private void setSlot(int kind, int index, ItemStack s) {
        switch (kind) {
            case 0, 1 -> inv.set(index, s);
            case 2 -> craftGrid[index] = s;
            case 4 -> craftGrid3[index] = s;
            case 6 -> armor[index] = s;
            case 7 -> { if (openChest != null) openChest[index] = s; }
            case 8 -> { if (openFurnace != null) setFurnaceSlot(index, s); }
            default -> { }
        }
    }

    private void clickSlot(int kind, int index, boolean leftClick) {
        ItemStack slot = slotRef(kind, index);
        // armor slots only accept the matching piece
        if (kind == 6) {
            if (!heldStack.isEmpty()) {
                if (Items.armorSlot(heldStack.id) == index) {
                    ItemStack old = slot;
                    armor[index] = heldStack;
                    heldStack = old == null ? ItemStack.EMPTY : old;
                }
            } else if (!slot.isEmpty()) {
                heldStack = slot;
                armor[index] = ItemStack.EMPTY;
            }
            return;
        }
        // furnace output: take only
        if (kind == 8 && index == 2) {
            int taken = 0;
            if (heldStack.isEmpty() && !slot.isEmpty()) {
                taken = slot.count;
                heldStack = slot;
                setSlot(kind, index, ItemStack.EMPTY);
            } else if (!heldStack.isEmpty() && !slot.isEmpty()
                    && heldStack.id == slot.id) {
                int space = Items.maxStack(slot.id) - heldStack.count;
                taken = Math.min(space, slot.count);
                heldStack = heldStack.withCount(heldStack.count + taken);
                int left = slot.count - taken;
                setSlot(kind, index, left > 0 ? slot.withCount(left) : ItemStack.EMPTY);
            }
            if (taken > 0) {
                VanillaData.onSmelted(slot.id);
                VanillaData.onItemObtained(slot.id, taken);
            }
            return;
        }
        if (leftClick) {
            if (heldStack.isEmpty()) {
                heldStack = slot;
                setSlot(kind, index, ItemStack.EMPTY);
            } else if (slot.isEmpty()) {
                setSlot(kind, index, heldStack);
                heldStack = ItemStack.EMPTY;
            } else if (slot.id == heldStack.id) {
                int space = Items.maxStack(slot.id) - slot.count;
                int take = Math.min(space, heldStack.count);
                setSlot(kind, index, slot.withCount(slot.count + take));
                heldStack = heldStack.withCount(heldStack.count - take);
                if (heldStack.count <= 0) heldStack = ItemStack.EMPTY;
            } else {
                setSlot(kind, index, heldStack);
                heldStack = slot;
            }
        } else {
            // right click: pick half / place one
            if (heldStack.isEmpty()) {
                if (!slot.isEmpty()) {
                    int take = (slot.count + 1) / 2;
                    heldStack = new ItemStack(slot.id, take);
                    int left = slot.count - take;
                    setSlot(kind, index, left > 0 ? slot.withCount(left) : ItemStack.EMPTY);
                }
            } else {
                if (slot.isEmpty()) {
                    setSlot(kind, index, new ItemStack(heldStack.id, 1));
                    heldStack = heldStack.withCount(heldStack.count - 1);
                } else if (slot.id == heldStack.id && slot.count < Items.maxStack(slot.id)) {
                    setSlot(kind, index, slot.withCount(slot.count + 1));
                    heldStack = heldStack.withCount(heldStack.count - 1);
                }
                if (heldStack.count <= 0) heldStack = ItemStack.EMPTY;
            }
        }
    }

    private void takeCraftResult() {
        ItemStack res = table3 ? craftResult3 : craftResult;
        if (res.isEmpty()) return;
        if (heldStack.isEmpty()) {
            heldStack = res;
        } else if (heldStack.id == res.id && heldStack.count + res.count <= Items.maxStack(res.id)) {
            heldStack = heldStack.withCount(heldStack.count + res.count);
        } else {
            return; // no room on the cursor
        }
        if (table3) {
            for (int i = 0; i < craftGrid3.length; i++) {
                ItemStack s = craftGrid3[i];
                if (!s.isEmpty()) {
                    int left = s.count - 1;
                    craftGrid3[i] = left > 0 ? s.withCount(left) : ItemStack.EMPTY;
                }
            }
        } else {
            for (int i = 0; i < craftGrid.length; i++) {
                ItemStack s = craftGrid[i];
                if (!s.isEmpty()) {
                    int left = s.count - 1;
                    craftGrid[i] = left > 0 ? s.withCount(left) : ItemStack.EMPTY;
                }
            }
        }
        VanillaData.onCrafted(res.id, res.count);
        VanillaData.onItemObtained(res.id, res.count);
        Events.fire(Events.Type.CRAFTED, Items.nameOf(res.id) + " x" + res.count);
        achieve("craft", "Time to craft!");
        sound.playSelf(SoundManager.Channel.UI, "craft", 0.7f);
        updateCraftResult();
    }

    private void updateCraftResult() {
        if (table3) {
            byte[][] grid = new byte[3][3];
            for (int i = 0; i < 9; i++) {
                grid[i / 3][i % 3] = craftGrid3[i].isEmpty() ? Block.AIR : craftGrid3[i].id;
            }
            ItemStack m = Crafting.match(grid);
            craftResult3 = m == null ? ItemStack.EMPTY : m;
        } else {
            byte[][] grid = new byte[2][2];
            for (int i = 0; i < 4; i++) {
                grid[i / 2][i % 2] = craftGrid[i].isEmpty() ? Block.AIR : craftGrid[i].id;
            }
            ItemStack m = Crafting.match(grid);
            craftResult = m == null ? ItemStack.EMPTY : m;
        }
    }

    // ---- Actions ------------------------------------------------------------

    private boolean attackOrBreak() {
        if (vitals.hp <= 0) return false;
        double[] dir = player.lookDir();
        double ox = player.eyeX(), oy = player.eyeY(), oz = player.eyeZ();

        // 1) mobs first (client uses synced views)
        Object mobHit = null;
        double mobDist = Double.MAX_VALUE;
        if (client == null) {
            for (Mob m : mobs) {
                if (!m.rayIntersects(ox, oy, oz, dir[0], dir[1], dir[2], Config.ATTACK_RANGE)) continue;
                double d = Math.hypot(m.x - ox, m.y + m.height / 2 - oy);
                d = Math.min(d, Math.hypot(m.z - oz, m.y + m.height / 2 - oy));
                if (d < mobDist) { mobDist = d; mobHit = m; }
            }
        } else {
            for (NetMobView v : netMobViews.values()) {
                double hw = v.type == Mob.Type.PIG ? 0.45 : 0.3;
                double hh = v.type == Mob.Type.PIG ? 0.9 : 1.8;
                if (segmentAabb(ox, oy, oz, dir[0], dir[1], dir[2], Config.ATTACK_RANGE,
                        v.rx - hw, v.ry, v.rz - hw, v.rx + hw, v.ry + hh, v.rz + hw)) {
                    double d = Math.hypot(v.rx - ox, v.ry + hh / 2 - oy);
                    if (d < mobDist) { mobDist = d; mobHit = v; }
                }
            }
        }

        // 2) block hit distance
        World.Hit hit = world.raycast(ox, oy, oz, dir[0], dir[1], dir[2], Config.REACH);
        double blockDist = Double.MAX_VALUE;
        if (hit != null) {
            blockDist = Math.hypot(hit.x + 0.5 - ox, hit.y + 0.5 - oy);
        }

        if (mobHit != null && mobDist <= Config.ATTACK_RANGE && mobDist <= blockDist) {
            if (mobHit instanceof Mob m) {
                m.hurt(Items.attackDamage(inv.held().id), player.x, player.z);
                m.applyKnockback(dir[0], dir[2], Config.ATTACK_KNOCKBACK);
                if (m.dying) achieve("hunt", "Monster hunter");
                Events.fire(Events.Type.ENTITY_DAMAGED, m.type.name());
                wearHeldTool();   // weapons lose durability on hit
            } else if (client != null) {
                client.sendMobHit(((NetMobView) mobHit).id);
            }
            return true;
        }
        // No mob in reach: in survival the hold-to-mine loop takes over;
        // in creative the caller breaks instantly.
        return false;
    }

    /** Begins (or restarts) classic hold-to-mine on the targeted block. */
    private void startMining() {
        if (target == null || vitals.hp <= 0) {
            mining = false;
            mineProgress = 0;
            return;
        }
        if (Block.breakSeconds(target.block) < 0) return; // unbreakable
        if (mining && target.x == mineX && target.y == mineY && target.z == mineZ) return;
        mining = true;
        mineProgress = 0;
        mineX = target.x;
        mineY = target.y;
        mineZ = target.z;
    }

    /** Advances hold-to-mine; called each simulation step in PLAY mode. */
    private void updateMining(double dt) {
        if (mineForced) {
            // frozen QA pose: the crack decal follows the LIVE raycast target
            // so it stays glued to the outlined block even as the camera eye
            // settles after spawn
            if (target != null) {
                mineX = target.x;
                mineY = target.y;
                mineZ = target.z;
            }
            mining = target != null && mineProgress > 0;
            return;
        }
        if (gameMode.instantBreak) {
            if (leftHeld && target != null && actionCooldown <= 0) {
                doBreak();
                actionCooldown = Config.BLOCK_BREAK_REPEAT;
            }
            mining = false;
            mineProgress = 0;
            return;
        }
        boolean same = target != null && target.x == mineX && target.y == mineY
                && target.z == mineZ;
        if (!leftHeld || !same || target == null
                || Block.breakSeconds(target.block) < 0) {
            mining = false;
            mineProgress = 0;
            return;
        }
        mining = true;
        // classic penalty: mining underwater or off the ground is ~4x slower
        float speedMul = (player.inWater || !player.onGround) ? 0.25f : 1f;
        // the right tool family mines much faster (wood 2x, stone 4x, iron 6x);
        // speed multipliers come from the vanilla data engine (hand = 1.0)
        speedMul *= VanillaData.toolSpeed(inv.held().id, target.block);
        mineProgress += (float) (dt * speedMul / Block.breakSeconds(target.block));

        // periodic dig-hit sound + swing while chipping away
        digSoundTimer -= dt;
        if (digSoundTimer <= 0) {
            digSoundTimer = 0.25f;
            anim.triggerSwing();
            String mat = Block.soundMat(target.block);
            sound.play3D(SoundManager.Channel.BLOCKS, "dig_" + mat, 0.55f,
                    mineX + 0.5, mineY + 0.5, mineZ + 0.5);
            // small debris puff on every dig hit
            Block digging = Block.by(target.block);
            int dTile = digging.texSide >= 0 ? digging.texSide : digging.texIcon;
            if (dTile >= 0 && particles != null) {
                particles.spawnDigPuff(atlas, dTile,
                        mineX + 0.5, mineY + 0.5, mineZ + 0.5);
            }
        }
        if (mineProgress >= 1f) {
            doBreak(target);
            mining = false;
            mineProgress = 0;
        }
    }

    /** Segment vs AABB overlap test (slab method, condensed). */
    private static boolean segmentAabb(double ox, double oy, double oz,
                                       double dx, double dy, double dz, double maxDist,
                                       double x0, double y0, double z0,
                                       double x1, double y1, double z1) {
        double tmin = 0, tmax = maxDist;
        double[][] b = {{x0, x1, ox, dx}, {y0, y1, oy, dy}, {z0, z1, oz, dz}};
        for (double[] a : b) {
            if (Math.abs(a[3]) < 1e-9) {
                if (a[2] < a[0] || a[2] > a[1]) return false;
            } else {
                double t1 = (a[0] - a[2]) / a[3], t2 = (a[1] - a[2]) / a[3];
                if (t1 > t2) { double t = t1; t1 = t2; t2 = t; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }
        }
        return true;
    }

    private void doBreak() {
        doBreak(target);
    }

    private void doBreak(World.Hit hit) {
        if (hit == null) return;
        if (hit.block == Block.BEDROCK) return;
        // --- containers spill their contents ---------------------------------
        if (hit.block == Block.CHEST) {
            ItemStack[] slots = world.chests.remove(World.packPos(hit.x, hit.y, hit.z));
            if (slots != null) {
                for (ItemStack st : slots) {
                    if (!st.isEmpty()) items.add(new ItemEntity(st.id, st.count,
                            hit.x + 0.5, hit.y + 0.5, hit.z + 0.5));
                }
            }
        }
        if (hit.block == Block.FURNACE || hit.block == Block.FURNACE_LIT) {
            World.FurnaceState f = world.furnaces.remove(World.packPos(hit.x, hit.y, hit.z));
            if (f != null) {
                for (ItemStack st : new ItemStack[] {f.input, f.fuel, f.output}) {
                    if (st != null && !st.isEmpty()) items.add(new ItemEntity(st.id, st.count,
                            hit.x + 0.5, hit.y + 0.5, hit.z + 0.5));
                }
            }
        }
        // --- doors and beds break as a pair ------------------------------------
        if (Block.isDoor(hit.block)) {
            int oy = Block.isDoorLower(hit.block) ? hit.y + 1 : hit.y - 1;
            byte other = world.getBlock(hit.x, oy, hit.z);
            if (Block.isDoor(other)) world.setBlock(hit.x, oy, hit.z, Block.AIR);
        }
        if (Block.isBedPart(hit.block)) {
            // find the partner in the 4 horizontal neighbours
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                byte nb = world.getBlock(hit.x + d[0], hit.y, hit.z + d[1]);
                if (Block.isBedPart(nb) && nb != hit.block) {
                    world.setBlock(hit.x + d[0], hit.y, hit.z + d[1], Block.AIR);
                }
            }
        }
        if (!world.setBlock(hit.x, hit.y, hit.z, Block.AIR)) return;
        String mat = Block.soundMat(hit.block);
        sound.play3D(SoundManager.Channel.BLOCKS, "break_" + mat, 0.8f,
                hit.x + 0.5, hit.y + 0.5, hit.z + 0.5);
        // block-break particle burst tinted with the block's own texture
        Block broke = Block.by(hit.block);
        int pTile = broke != null && broke.texSide >= 0 ? broke.texSide
                : broke != null ? broke.texIcon : -1;
        if (pTile >= 0 && particles != null) {
            particles.spawnBlockBreak(atlas, pTile, hit.x + 0.5, hit.y + 0.5, hit.z + 0.5);
        }
        if (gameMode.hungerEnabled) vitals.addExhaustion(Vitals.EX_BREAK_BLOCK);
        // held tool wears out with use
        wearHeldTool();
        // ---- XP from ores ------------------------------------------------------
        int xpGain = switch (hit.block) {
            case Block.COAL_ORE -> 1 + rng.nextInt(2);
            case Block.DIAMOND_ORE -> 3 + rng.nextInt(5);
            case Block.REDSTONE_ORE -> 1 + rng.nextInt(5);
            case Block.LAPIS_ORE -> 2 + rng.nextInt(5);
            case Block.EMERALD_ORE -> 3 + rng.nextInt(5);
            case Block.SPAWNER -> 15 + rng.nextInt(16);
            default -> 0;
        };
        if (xpGain > 0) spawnOrbs(xpGain, hit.x + 0.5, hit.y + 0.5, hit.z + 0.5);

        // ---- drops (vanilla loot rules via the data engine) -----------------------
        VanillaData.onBlockMined(hit.block);
        if (gameMode.unlimitedPlacement) return;   // creative: no drops
        List<ItemStack> drops = new ArrayList<>();
        if (Block.isWheatCrop(hit.block)) {
            // crops are a game-specific growth system: ripe wheat drops wheat
            // + seeds, anything younger only drops the seeds back
            int stage = Block.cropStage(hit.block);
            if (stage >= 3) {
                int wheat = 1 + rng.nextInt(2), seeds = 1 + rng.nextInt(2);
                drops.add(new ItemStack(Items.WHEAT, wheat));
                drops.add(new ItemStack(Items.SEEDS, seeds));
            } else {
                drops.add(new ItemStack(Items.SEEDS, 1));
            }
        } else if (VanillaData.canHarvest(inv.held().id, hit.block)) {
            // vanilla rule: without the required tool tier the block still
            // breaks but yields nothing (the slow-down lives in updateMining)
            drops.addAll(VanillaData.blockDrops(hit.block, 0, false, false));
            if (Block.isDoor(hit.block)) {
                drops = new ArrayList<>(List.of(new ItemStack(Block.doorItem(), 1)));
            } else if (Block.isBedPart(hit.block)) {
                drops = new ArrayList<>(List.of(new ItemStack(Block.BED_HEAD, 1)));
            } else if (hit.block == Block.FURNACE_LIT) {
                drops = new ArrayList<>(List.of(new ItemStack(Block.FURNACE, 1)));
            } else if (hit.block == Block.LEAVES && rng.nextDouble() < 0.15) {
                // apples occasionally fall from broken oak leaves (food source)
                drops.add(new ItemStack(Block.APPLE, 1));
            }
        }
        for (ItemStack d : drops) {
            if (d.isEmpty() || d.count <= 0) continue;
            if (client == null && server == null) {
                // singleplayer: spawn a physics item entity to pick up
                items.add(new ItemEntity(d.id, d.count,
                        hit.x + 0.5, hit.y + 0.3, hit.z + 0.5));
            } else {
                // multiplayer: straight into the inventory
                inv.add(d.id, d.count);
                VanillaData.onItemObtained(d.id, d.count);
                Events.fire(Events.Type.INVENTORY_CHANGED, Items.nameOf(d.id));
            }
        }
        if (server != null) server.broadcastBlock(hit.x, hit.y, hit.z, Block.AIR);
        if (client != null) client.sendBlock(hit.x, hit.y, hit.z, Block.AIR);
    }

    private void doPlace() {
        if (target == null) return;
        // --- interact first: levers, tables, containers, doors, beds ---------
        byte tb = target.block;
        if (tb == Block.LEVER_OFF || tb == Block.LEVER_ON) {
            if (world.toggleLever(target.x, target.y, target.z)) {
                sound.play3D(SoundManager.Channel.BLOCKS, "lever", 0.7f,
                        target.x + 0.5, target.y + 0.5, target.z + 0.5);
                toast(world.getBlock(target.x, target.y, target.z) == Block.LEVER_ON
                        ? "Lever ON" : "Lever OFF");
            }
            return;
        }
        if (tb == Block.CRAFT_TABLE) {
            openInventory3();
            return;
        }
        if (tb == Block.COMPUTER) {
            openComputerAt(target.x, target.y, target.z);
            return;
        }
        if (tb == Block.CHEST) {
            openChestAt(target.x, target.y, target.z);
            return;
        }
        if (tb == Block.FURNACE || tb == Block.FURNACE_LIT) {
            openFurnaceAt(target.x, target.y, target.z);
            return;
        }
        if (Block.isDoor(tb)) {
            toggleDoorAt(target.x, target.y, target.z);
            return;
        }
        if (Block.isBedPart(tb)) {
            trySleep(target.x, target.y, target.z);
            return;
        }
        // --- mob interaction (feed / tame) ------------------------------------
        if (interactMob()) return;
        ItemStack s = inv.held();
        if (s.isEmpty()) { toast("Empty slot - break blocks or craft (E)"); return; }

        // --- tool & seed actions on blocks ------------------------------------
        if (Items.toolType(s.id) == Items.ToolType.HOE
                && (tb == Block.GRASS || tb == Block.DIRT)
                && world.getBlock(target.x, target.y + 1, target.z) == Block.AIR) {
            world.setBlock(target.x, target.y, target.z, Block.FARMLAND);
            sound.play3D(SoundManager.Channel.BLOCKS, "dig_grass", 0.6f,
                    target.x + 0.5, target.y + 0.5, target.z + 0.5);
            wearHeldTool();
            return;
        }
        if (s.id == Items.SEEDS && tb == Block.FARMLAND && target.fy == 1
                && world.getBlock(target.x, target.y + 1, target.z) == Block.AIR) {
            world.setBlock(target.x, target.y + 1, target.z, Block.WHEAT_CROP0);
            world.startCropGrowth(target.x, target.y + 1, target.z);
            sound.play3D(SoundManager.Channel.BLOCKS, "place_grass", 0.5f,
                    target.x + 0.5, target.y + 1.5, target.z + 0.5);
            if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
            return;
        }
        if (s.id == Items.BONE && Block.isWheatCrop(tb)) {
            int stage = Block.cropStage(tb);
            if (stage < 3) {
                int jump = rng.nextDouble() < 0.4 ? 2 : 1;
                world.setBlock(target.x, target.y, target.z, Block.cropAtStage(stage + jump));
                particles.spawnDigPuff(atlas, atlasTilesYellow(),
                        target.x + 0.5, target.y + 0.5, target.z + 0.5);
                if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
            } else {
                toast("Already fully grown");
            }
            return;
        }
        if (Block.isWheatCrop(s.id) && tb == Block.FARMLAND && target.fy == 1
                && world.getBlock(target.x, target.y + 1, target.z) == Block.AIR) {
            world.setBlock(target.x, target.y + 1, target.z, s.id);
            world.startCropGrowth(target.x, target.y + 1, target.z);
            if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
            return;
        }
        if (Items.isItem(s.id)) return;      // tools, bow, arrows never place
        Block heldDef = Block.by(s.id);
        if (heldDef == null || !heldDef.placeable) return;      // food etc. never places

        // --- door placement (special: two cells + edge from the clicked face)
        if (s.id == Block.DOOR_LOWER_N) {
            placeDoor(target);
            return;
        }
        // --- bed placement (special: head + foot cells) -----------------------
        if (s.id == Block.BED_HEAD) {
            placeBed(target);
            return;
        }
        int px = target.x + target.fx;
        int py = target.y + target.fy;
        int pz = target.z + target.fz;
        byte at = world.getBlock(px, py, pz);
        if (at != Block.AIR && (Block.by(at) == null || !Block.by(at).replaceable)) return;
        // wire and levers need solid ground (support check pops them later)
        if ((s.id == Block.WIRE_OFF || s.id == Block.WIRE_ON
                || s.id == Block.LEVER_OFF || s.id == Block.LEVER_ON)
                && !world.isSolid(px, py - 1, pz)) {
            toast("Needs a solid block below");
            return;
        }
        byte placeId = (s.id == Block.WIRE_ON) ? Block.WIRE_OFF : s.id;
        if (Block.by(placeId) != null && Block.by(placeId).solid && player.intersectsBlock(px, py, pz)) return;
        if (!world.setBlock(px, py, pz, placeId)) return;
        VanillaData.onBlockPlaced(placeId);
        sound.play3D(SoundManager.Channel.BLOCKS,
                "place_" + Block.soundMat(placeId), 0.6f, px + 0.5, py + 0.5, pz + 0.5);
        if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);   // survival only
        if (server != null) server.broadcastBlock(px, py, pz, placeId);
        if (client != null) client.sendBlock(px, py, pz, placeId);
    }

    private static int atlasTilesYellow() { return TextureAtlas.T_WHEAT; }

    // ---- Containers -----------------------------------------------------------

    private void openChestAt(int x, int y, int z) {
        containerType = CONTAINER_CHEST;
        containerPos = World.packPos(x, y, z);
        openChest = world.chestAt(x, y, z);
        gotoMode(Mode.INV);
        table3 = false;
        setMouseCaptured(false);
        updateCraftResult();
        sound.playSelf(SoundManager.Channel.UI, "chest_open", 0.6f);   // real chestopen
    }

    private void openFurnaceAt(int x, int y, int z) {
        containerType = CONTAINER_FURNACE;
        containerPos = World.packPos(x, y, z);
        openFurnace = world.furnaceAt(x, y, z);
        gotoMode(Mode.INV);
        table3 = false;
        setMouseCaptured(false);
        updateCraftResult();
        sound.playSelf(SoundManager.Channel.UI, "inv_open", 0.6f);
    }

    private void closeInventory() {
        // return crafting-grid + cursor items to the inventory
        for (int i = 0; i < craftGrid.length; i++) {
            ItemStack s = craftGrid[i];
            if (!s.isEmpty()) {
                int left = inv.add(s.id, s.count);
                if (left > 0) spawnItemStackDrop(s.id, left);
                craftGrid[i] = ItemStack.EMPTY;
            }
        }
        for (int i = 0; i < craftGrid3.length; i++) {
            ItemStack s = craftGrid3[i];
            if (!s.isEmpty()) {
                int left = inv.add(s.id, s.count);
                if (left > 0) spawnItemStackDrop(s.id, left);
                craftGrid3[i] = ItemStack.EMPTY;
            }
        }
        if (!heldStack.isEmpty()) {
            int left = inv.add(heldStack.id, heldStack.count);
            if (left > 0) spawnItemStackDrop(heldStack.id, left);
            heldStack = ItemStack.EMPTY;
        }
        craftResult = ItemStack.EMPTY;
        craftResult3 = ItemStack.EMPTY;
        table3 = false;
        boolean wasChest = containerType == CONTAINER_CHEST;
        containerType = CONTAINER_NONE;
        openChest = null;
        openFurnace = null;
        gotoMode(Mode.PLAY);
        setMouseCaptured(true);
        if (wasChest) {
            sound.playSelf(SoundManager.Channel.UI, "chest_close", 0.55f);   // real chestclosed
        } else {
            sound.playSelf(SoundManager.Channel.UI, "inv_close", 0.55f);
        }
    }

    // ---- Computer (playable "Minecraft 2D" on a placed computer block) --------

    /** Boots the OS for this block (cached per position), opens the monitor. */
    private void openComputerAt(int x, int y, int z) {
        long key = World.packPos(x, y, z);
        openComputer = computerCache.computeIfAbsent(key,
                k -> new MineOS(world.seed() ^ (k * 0x9E3779B97F4A7C15L)));
        MineOS os = openComputer;
        os.sfx = (name, vol) -> sound.playSelf(SoundManager.Channel.PLAYERS, name, vol);
        os.minecraft().sfx = os.sfx;
        os.minecraft().pl.sfx = os.sfx;
        os.clock = () -> {
            double t = (dayTime / Config.DAY_LENGTH + Config.DAY_START) % 1.0;
            int mins = (int) (t * 24.0 * 60.0);
            return String.format("%02d:%02d", (mins / 60) % 24, mins % 60);
        };
        os.shutdownRequested = false;
        gotoMode(Mode.COMPUTER);
        setMouseCaptured(false);
        sound.playSelf(SoundManager.Channel.UI, "inv_open", 0.55f);
    }

    private void closeComputer() {
        openComputer = null;
        gotoMode(Mode.PLAY);
        setMouseCaptured(true);
        sound.playSelf(SoundManager.Channel.UI, "inv_close", 0.5f);
    }

    private void frameInputComputer() {
        // quick physical exit (E), independent of the OS layer
        if (input.consumePressed(GLFW.GLFW_KEY_E)) {
            closeComputer();
            return;
        }
        if (openComputer != null) {
            openComputer.handleInput(input, mouseGui());
            if (openComputer.shutdownRequested) closeComputer();
        }
    }

    /** The monitor: bezel, stand, power LED - the session renders the tube. */
    private void drawComputerScreen(int w, int h) {
        ui.quad(0, 0, w, h, 0, 0, 0, 0.45f);
        ui.flush();

        float mw = 320, mh = 240;
        float mx = (w - mw) / 2f, my = (h - mh) / 2f - 8f;

        // glow around the monitor
        ui.quad(mx - 14, my - 14, mw + 28, mh + 28, 0.35f, 0.55f, 0.95f, 0.10f);
        ui.flush();

        // stand: neck + base
        ui.quad(mx + mw / 2f - 30, my + mh, 60, 12, 0.16f, 0.16f, 0.19f, 1);
        ui.quad(mx + mw / 2f - 30, my + mh, 60, 2, 0.30f, 0.30f, 0.35f, 1);
        ui.quad(mx + mw / 2f - 62, my + mh + 12, 124, 8, 0.13f, 0.13f, 0.16f, 1);
        ui.quad(mx + mw / 2f - 62, my + mh + 12, 124, 2, 0.24f, 0.24f, 0.28f, 1);

        // bezel body with bevel highlights
        ui.quad(mx, my, mw, mh, 0.06f, 0.06f, 0.08f, 1);
        ui.quad(mx + 1, my + 1, mw - 2, mh - 2, 0.14f, 0.14f, 0.17f, 1);
        ui.quad(mx + 1, my + 1, mw - 2, 2, 0.30f, 0.30f, 0.36f, 1);
        ui.quad(mx + 1, my + 1, 2, mh - 2, 0.30f, 0.30f, 0.36f, 1);
        ui.quad(mx + 1, my + mh - 3, mw - 2, 2, 0.07f, 0.07f, 0.09f, 1);
        ui.quad(mx + mw - 3, my + 1, 2, mh - 2, 0.07f, 0.07f, 0.09f, 1);

        // inner screen recess (black until the session paints over it)
        float sx = mx + 18, sy = my + 16, sw = mw - 36, sh = mh - 46;
        ui.quad(sx - 2, sy - 2, sw + 4, sh + 4, 0, 0, 0, 1);

        // bezel brand + power LED + button
        ui.text(mx + 22, my + mh - 18, "AtlasOS 3 - ATLASCRAFT PC", 1f, 0.55f, 0.57f, 0.62f, 0.85f);
        ui.quad(mx + mw - 34, my + mh - 17, 10, 8, 0.05f, 0.05f, 0.06f, 1);
        boolean on = openComputer != null;
        ui.quad(mx + mw - 32, my + mh - 15, 6, 4,
                on ? 0.25f : 0.08f, on ? 0.95f : 0.10f, on ? 0.35f : 0.08f, 1);
        ui.flush();

        // the live session inside the tube (own scissor)
        if (openComputer != null) {
            openComputer.render(ui, atlas, sx, sy, sw, sh);
        }
    }

    // ---- Doors, beds, mob interactions -----------------------------------------

    private void toggleDoorAt(int x, int y, int z) {
        byte id = world.getBlock(x, y, z);
        // operate on the lower half so both halves swing together
        int by = Block.isDoorLower(id) ? y : y - 1;
        byte lower = world.getBlock(x, by, z);
        byte upper = world.getBlock(x, by + 1, z);
        if (!Block.isDoor(lower) || !Block.isDoor(upper)) return;
        world.setBlock(x, by, z, Block.toggleDoor(lower));
        world.setBlock(x, by + 1, z, Block.toggleDoor(upper));
        // vanilla: closing doors get door_close, opening doors get door_open
        // (the swing swaps the edge; edge 2/3 = swung open panel)
        int edge = Block.doorEdge(lower);
        String sfx = (edge == 0 || edge == 1) ? "door_open" : "door_close";
        sound.play3D(SoundManager.Channel.BLOCKS, sfx, 0.7f,
                x + 0.5, y + 0.5, z + 0.5);
    }

    private void placeDoor(World.Hit hit) {
        int px = hit.x + hit.fx, py = hit.y + hit.fy, pz = hit.z + hit.fz;
        // panel against the clicked face
        byte lower = hit.fz > 0 ? Block.DOOR_LOWER_N
                : hit.fz < 0 ? Block.DOOR_LOWER_S
                : hit.fx > 0 ? Block.DOOR_LOWER_W
                : Block.DOOR_LOWER_E;
        byte upper = Block.doorOtherHalf(lower);
        byte atL = world.getBlock(px, py, pz);
        byte atU = world.getBlock(px, py + 1, pz);
        if (!canReplace(atL) || !canReplace(atU)) return;
        if (player.intersectsBlock(px, py, pz) || player.intersectsBlock(px, py + 1, pz)) return;
        if (!world.setBlock(px, py, pz, lower)) return;
        world.setBlock(px, py + 1, pz, upper);
        sound.play3D(SoundManager.Channel.BLOCKS, "place_wood", 0.6f,
                px + 0.5, py + 0.5, pz + 0.5);
        if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
        if (server != null) server.broadcastBlock(px, py, pz, lower);
        if (client != null) client.sendBlock(px, py + 1, pz, upper);
    }

    private boolean canReplace(byte id) {
        return id == Block.AIR || (Block.by(id) != null && Block.by(id).replaceable);
    }

    private void placeBed(World.Hit hit) {
        int fx = hit.x + hit.fx, fy = hit.y + hit.fy, fz = hit.z + hit.fz;
        double dx = -Math.sin(player.yaw), dz = -Math.cos(player.yaw);
        int hx = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 1 : -1) : 0;
        int hz = hx == 0 ? (dz > 0 ? 1 : -1) : 0;
        if (hx == 0 && hz == 0) return;
        int headX = fx + hx, headY = fy, headZ = fz + hz;
        if (!canReplace(world.getBlock(fx, fy, fz))
                || !canReplace(world.getBlock(headX, headY, headZ))) {
            toast("Needs two free blocks");
            return;
        }
        if (player.intersectsBlock(fx, fy, fz) || player.intersectsBlock(headX, headY, headZ)) return;
        if (!world.setBlock(fx, fy, fz, Block.BED_FOOT)) return;
        world.setBlock(headX, headY, headZ, Block.BED_HEAD);
        sound.play3D(SoundManager.Channel.BLOCKS, "place_wood", 0.6f,
                fx + 0.5, fy + 0.5, fz + 0.5);
        if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
    }

    /** Right-clicking a bed: sleep through the night + set the spawn point. */
    private void trySleep(int x, int y, int z) {
        setSpawnPoint(x + 0.5, y + 1.0, z + 0.5);
        if (light > 0.32f) {
            toast("Spawn point set (you can only sleep at night)");
            return;
        }
        dayTime = Config.DAY_START * Config.DAY_LENGTH;
        weather.set(Weather.State.CLEAR, world.seed());
        vitals.healFull();
        fallPeakY = player.y;
        toast("You slept - spawn point set");
        addChat(null, "Slept through the night. Spawn point set.");
        achieve("sleep", "Sweet dreams");
    }

    /** Feed / tame the mob under the crosshair. True when handled. */
    private boolean interactMob() {
        double[] dir = player.lookDir();
        double ox = player.eyeX(), oy = player.eyeY(), oz = player.eyeZ();
        Mob best = null;
        double bestD = Double.MAX_VALUE;
        for (Mob m : mobs) {
            if (m.dying || m.dead) continue;
            if (!m.rayIntersects(ox, oy, oz, dir[0], dir[1], dir[2], Config.ATTACK_RANGE)) continue;
            double d = Math.hypot(m.x - ox, m.z - oz);
            if (d < bestD) { bestD = d; best = m; }
        }
        if (best == null) return false;
        ItemStack held = inv.held();
        if (held.isEmpty()) return false;
        boolean consumed = false;
        if (best.type == Mob.Type.WOLF && !best.tamed && held.id == Items.BONE) {
            best.tamed = rng.nextInt(3) == 0;
            best.setChaseTarget(localPlayerTarget);
            consumed = true;
            toast(best.tamed ? "Wolf tamed! It will follow you" : "The wolf growled...");
        } else if ((best.type == Mob.Type.COW || best.type == Mob.Type.SHEEP
                || best.type == Mob.Type.PIG) && held.id == Items.WHEAT) {
            best.startLove();
            consumed = true;
        } else if (best.type == Mob.Type.CHICKEN && held.id == Items.SEEDS) {
            best.startLove();
            consumed = true;
        }
        if (consumed) {
            if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
            particles.spawnDigPuff(atlas, TextureAtlas.T_APPLE, best.x, best.y + best.height + 0.3, best.z);
        }
        return consumed;
    }

    /** Pairs two loving animals of the same type and spawns a baby. */
    private void updateBreeding() {
        for (int i = 0; i < mobs.size(); i++) {
            Mob a = mobs.get(i);
            if (!a.inLove()) continue;
            for (int j = i + 1; j < mobs.size(); j++) {
                Mob b = mobs.get(j);
                if (!b.inLove() || b.type != a.type) continue;
                double d = Math.hypot(a.x - b.x, a.z - b.z);
                if (d < 3.0) {
                    a.makeBaby();
                    b.makeBaby();
                    Mob baby = new Mob(a.type, nextMobId++,
                            (a.x + b.x) / 2, a.y + 0.2, (a.z + b.z) / 2);
                    baby.baby = true;
                    baby.growTimer = 120;
                    mobs.add(baby);
                    Events.fire(Events.Type.ENTITY_SPAWNED, a.type.name() + "_baby");
                    toast("A baby " + a.type.name().toLowerCase() + " was born!");
                    break;
                }
            }
        }
        for (Mob m : mobs) {
            if (m.inLove() && rng.nextDouble() < 0.03) {
                particles.spawnDigPuff(atlas, TextureAtlas.T_APPLE,
                        m.x, m.y + m.height + 0.4, m.z);
            }
        }
    }

    /** Wears the held tool by one use; breaks it when the bar runs out. */
    private void wearHeldTool() {
        if (gameMode.unlimitedPlacement) return;      // creative never wears
        ItemStack held = inv.held();
        if (held.isEmpty()) return;
        int max = Items.maxDurability(held.id);
        if (max <= 0) return;
        int dmg = held.dmg + 1;
        if (dmg >= max) {
            inv.set(inv.selected, ItemStack.EMPTY);
            sound.playSelf(SoundManager.Channel.PLAYERS, "switch", 0.7f);
            toast("Your " + Items.nameOf(held.id) + " broke!");
        } else {
            inv.set(inv.selected, held.withDmg(dmg));
        }
    }

    /** Wears every piece of armor by one point; breaks them at zero. */
    private void wearArmor() {
        if (gameMode.unlimitedPlacement) return;
        for (int i = 0; i < armor.length; i++) {
            ItemStack s = armor[i];
            if (s.isEmpty()) continue;
            int max = Items.maxDurability(s.id);
            if (max <= 0) continue;
            int dmg = s.dmg + 1;
            if (dmg >= max) {
                armor[i] = ItemStack.EMPTY;
                sound.playSelf(SoundManager.Channel.PLAYERS, "switch", 0.7f);
                toast("Your " + Items.nameOf(s.id) + " broke!");
            } else {
                armor[i] = s.withDmg(dmg);
            }
        }
    }

    /** Creates an ItemStack array where every slot is ItemStack.EMPTY
     *  (never null), so HUD/inventory loops can iterate safely at any time. */
    private static ItemStack[] filledSlots(int n) {
        ItemStack[] a = new ItemStack[n];
        java.util.Arrays.fill(a, ItemStack.EMPTY);
        return a;
    }

    /** Total armor points worn (0..20). */
    private int armorPoints() {
        int pts = 0;
        for (ItemStack s : armor) {
            if (!s.isEmpty()) pts += Items.defense(s.id);
        }
        return pts;
    }

    // ---- Furnace smelting -------------------------------------------------------

    /** Seconds of burn time each fuel item provides (vanilla data engine). */
    private static float fuelSeconds(byte id) {
        return VanillaData.fuelSeconds(id);
    }

    /** The smelt result of an input, or AIR (vanilla data engine). */
    private static byte smeltResult(byte id) {
        return VanillaData.smeltResult(id);
    }

    /** Advances every placed furnace (burn, cook, block-state swap). */
    private void updateFurnaces(double dt) {
        Iterator<Map.Entry<Long, World.FurnaceState>> it = world.furnaces.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, World.FurnaceState> e = it.next();
            long key = e.getKey();
            int x = unpackX(key), y = unpackY(key), z = unpackZ(key);
            byte block = world.getBlock(x, y, z);
            if (block != Block.FURNACE && block != Block.FURNACE_LIT) {
                it.remove();                    // furnace was broken
                continue;
            }
            World.FurnaceState f = e.getValue();
            byte result = f.input.isEmpty() ? Block.AIR : smeltResult(f.input.id);
            int smeltN = result == Block.AIR ? 1 : Math.max(1, VanillaData.smeltCount(f.input.id));
            boolean canSmelt = result != Block.AIR
                    && (f.output.isEmpty() || (f.output.id == result
                        && f.output.count + smeltN <= Items.maxStack(result)));
            if (!f.burning() && canSmelt && !f.fuel.isEmpty()) {
                float secs = fuelSeconds(f.fuel.id);
                if (secs > 0) {
                    f.burnSeconds = secs;
                    f.burnMax = secs;
                    f.fuel = f.fuel.count > 1 ? f.fuel.withCount(f.fuel.count - 1) : ItemStack.EMPTY;
                }
            }
            boolean wasBurning = f.burning();
            if (f.burning()) {
                f.burnSeconds -= (float) dt;
                if (canSmelt) {
                    f.cookSeconds += (float) dt;
                    if (f.cookSeconds >= 10f) {
                        f.cookSeconds = 0f;
                        f.input = f.input.count > 1 ? f.input.withCount(f.input.count - 1) : ItemStack.EMPTY;
                        f.output = f.output.isEmpty() ? new ItemStack(result, smeltN)
                                : f.output.withCount(f.output.count + smeltN);
                        Events.fire(Events.Type.CRAFTED, "Smelted " + Items.nameOf(result));
                    }
                } else {
                    f.cookSeconds = Math.max(0f, f.cookSeconds - (float) dt * 2f);
                }
            } else {
                f.cookSeconds = Math.max(0f, f.cookSeconds - (float) dt * 2f);
            }
            boolean burning = f.burning();
            if (burning != wasBurning) {
                world.setBlock(x, y, z, burning ? Block.FURNACE_LIT : Block.FURNACE);
            }
        }
    }

    /** Advances XP orbs: magnet toward the player, collect into the XP bar. */
    private void updateOrbs(double dt) {
        Iterator<com.mineclone.entity.XpOrb> it = orbs.iterator();
        while (it.hasNext()) {
            com.mineclone.entity.XpOrb o = it.next();
            o.update(world, dt);
            double dx = player.x - o.x;
            double dy = (player.y + 0.9) - o.y;
            double dz = player.z - o.z;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (vitals.hp > 0) {
                if (d2 < 3.5 * 3.5) {
                    double d = Math.sqrt(Math.max(1e-4, d2));
                    o.vx += dx / d * 22 * dt;
                    o.vy += dy / d * 22 * dt;
                    o.vz += dz / d * 22 * dt;
                }
                if (d2 < 0.36) {
                    int ups = vitals.addXp(o.value);
                    if (ups > 0) {
                        sound.playSelf(SoundManager.Channel.UI, "level_up", 0.8f);
                        toast("Level up! Now level " + vitals.level);
                    } else {
                        sound.play3D(SoundManager.Channel.UI, "orb", 0.45f, o.x, o.y, o.z);   // real xp orb
                    }
                    it.remove();
                }
            }
        }
    }

    /** Spawns one or more XP orbs at a position. */
    private void spawnOrbs(int totalXp, double x, double y, double z) {
        while (totalXp > 0) {
            int v = Math.min(totalXp, 1 + rng.nextInt(3));
            orbs.add(new com.mineclone.entity.XpOrb(v, x, y, z));
            totalXp -= v;
        }
    }

    private void damagePlayer(int dmg, boolean knock) {
        if (gameMode.immuneToDamage) return;      // creative: no damage at all
        if (vitals.hp <= 0 || dmg <= 0) return;
        // armor absorbs 4% per point (up to 80%), classic formula
        int pts = Math.min(20, armorPoints());
        if (pts > 0) {
            dmg = Math.max(1, Math.round(dmg * (1f - 0.04f * pts)));
            wearArmor();
        }
        vitals.damage(dmg);
        hurtFlash = 0.4f;
        hurtTilt = (rng.nextBoolean() ? 1 : -1) * 0.10f;   // hurt camera wobble
        sound.playSelf(SoundManager.Channel.PLAYERS, "hurt", 0.75f);
        if (vitals.hp <= 0) {
            gotoMode(Mode.DEAD);
            setMouseCaptured(false);
            addChat(null, "You died!");
            if (gameMode.dropItemsOnDeath) dropEverything();
        }
    }

    /** Scatter the whole inventory + cursor + crafting grid at death. */
    private void dropEverything() {
        for (int i = 0; i < inv.slots.length; i++) {
            ItemStack s = inv.slots[i];
            if (!s.isEmpty()) {
                items.add(new ItemEntity(s.id, s.count,
                        player.x, player.y + 0.6, player.z));
            }
            inv.set(i, ItemStack.EMPTY);
        }
        heldStack = ItemStack.EMPTY;
        for (int i = 0; i < craftGrid.length; i++) {
            if (!craftGrid[i].isEmpty()) {
                items.add(new ItemEntity(craftGrid[i].id, craftGrid[i].count,
                        player.x, player.y + 0.6, player.z));
                craftGrid[i] = ItemStack.EMPTY;
            }
        }
        for (int i = 0; i < craftGrid3.length; i++) {
            if (!craftGrid3[i].isEmpty()) {
                items.add(new ItemEntity(craftGrid3[i].id, craftGrid3[i].count,
                        player.x, player.y + 0.6, player.z));
                craftGrid3[i] = ItemStack.EMPTY;
            }
        }
        craftResult = ItemStack.EMPTY;
        craftResult3 = ItemStack.EMPTY;
    }

    private void respawn() {
        vitals.healFull();
        player.setPosition(spawnPoint[0], spawnPoint[1], spawnPoint[2], 0, 0, false);
        fallPeakY = spawnPoint[1];
        gotoMode(Mode.PLAY);
        setMouseCaptured(true);
        if (client != null) {
            client.sendRespawn();
            client.sendPos(player.x, player.y, player.z, (float) player.yaw, (float) player.pitch);
        }
    }

    // ---- Chat & commands ------------------------------------------------------

    private void openChat(String initial) {
        chatInput.setLength(0);
        chatInput.append(initial);
        gotoMode(Mode.CHAT);
    }

    private void sendChatMessage(String msg) {
        if (msg.isBlank()) return;
        if (msg.startsWith("/")) {
            for (String line : executeCommand(msg)) addChat(null, line);
            return;
        }
        addChat(playerName, msg);
        if (server != null) server.broadcastChat(playerName, msg);
        else if (client != null) client.sendChat(msg);
    }

    private void addChat(String name, String msg) {
        chatLog.add(new ChatLine(name, msg, System.currentTimeMillis() + 8000));
        while (chatLog.size() > 10) chatLog.remove(0);
    }

    private List<String> executeCommand(String cmd) {
        String[] parts = cmd.substring(1).trim().split("\\s+");
        List<String> out = new ArrayList<>();
        String c = parts[0].toLowerCase();
        switch (c) {
            case "help" -> {
                out.add("/time day|night|<0-1>   /give <block> [n]");
                out.add("/tp <x> <y> <z>   /seed   /clear");
                out.add("/gamemode survival|creative   /weather clear|rain|thunder");
            }
            case "time" -> {
                if (parts.length < 2) { out.add("Usage: /time day|night|<0-1>"); break; }
                switch (parts[1].toLowerCase()) {
                    case "day" -> dayTime = 0.30f * Config.DAY_LENGTH;
                    case "noon" -> dayTime = 0.25f * Config.DAY_LENGTH;
                    case "night" -> dayTime = 0.80f * Config.DAY_LENGTH;
                    case "midnight" -> dayTime = 0.50f * Config.DAY_LENGTH;
                    default -> {
                        try {
                            double v = Double.parseDouble(parts[1]);
                            dayTime = (v % 1.0) * Config.DAY_LENGTH;
                        } catch (NumberFormatException e) {
                            out.add("Usage: /time day|night|<0-1>");
                        }
                    }
                }
                out.add("Time set");
            }
            case "give" -> {
                if (parts.length < 2) { out.add("Usage: /give <block> [count]"); break; }
                byte id = findBlock(parts[1]);
                if (id < 0) { out.add("Unknown block: " + parts[1]); break; }
                int n = 1;
                if (parts.length >= 3) {
                    try { n = Math.max(1, Math.min(999, Integer.parseInt(parts[2]))); }
                    catch (NumberFormatException ignored) {}
                }
                int left = inv.add(id, n);
                out.add("Gave " + (n - left) + " x " + Items.nameOf(id));
            }
            case "tp" -> {
                if (parts.length < 4) { out.add("Usage: /tp x y z"); break; }
                try {
                    double x = Double.parseDouble(parts[0].isEmpty() ? "0" : parts[1]);
                    double y = Double.parseDouble(parts[2]);
                    double z = Double.parseDouble(parts[3]);
                    player.setPosition(x, y, z, player.yaw, player.pitch, false);
                    fallPeakY = y;
                    out.add(String.format("Teleported to %.1f %.1f %.1f", x, y, z));
                } catch (NumberFormatException e) {
                    out.add("Usage: /tp x y z");
                }
            }
            case "seed" -> out.add("Seed: " + world.seed());
            case "difficulty" -> {
                if (parts.length < 2) {
                    out.add("Difficulty: " + difficulty.label);
                    out.add("Usage: /difficulty peaceful|easy|normal|hard");
                } else {
                    Difficulty d = Difficulty.parse(parts[1]);
                    if (d == null) {
                        out.add("Unknown difficulty: " + parts[1]);
                    } else {
                        difficulty = d;
                        out.add("Difficulty: " + d.label);
                        toast("Difficulty: " + d.label);
                    }
                }
            }
            case "xp" -> {
                try {
                    int n = parts.length >= 2 ? Integer.parseInt(parts[1]) : 10;
                    int ups = vitals.addXp(Math.max(0, Math.min(1000, n)));
                    out.add("Gave " + n + " XP (level " + vitals.level
                            + (ups > 0 ? ", +" + ups + " levels" : "") + ")");
                } catch (NumberFormatException e) {
                    out.add("Usage: /xp <amount>");
                }
            }
            case "gamemode" -> {
                if (parts.length < 2) {
                    out.add("Usage: /gamemode survival|creative");
                } else {
                    GameMode m = GameMode.parse(parts[1]);
                    if (m == null) {
                        out.add("Unknown mode: " + parts[1]);
                    } else {
                        setGameMode(m, true);
                        out.add("Game mode: " + m.label);
                    }
                }
            }
            case "survival" -> setGameMode(GameMode.SURVIVAL, true);
            case "creative" -> setGameMode(GameMode.CREATIVE, true);
            case "weather" -> {
                if (parts.length < 2) {
                    out.add("Usage: /weather clear|rain|thunder");
                } else {
                    switch (parts[1].toLowerCase()) {
                        case "clear" -> weather.set(Weather.State.CLEAR, world.seed());
                        case "rain" -> weather.set(Weather.State.RAIN, world.seed());
                        case "thunder" -> weather.set(Weather.State.THUNDER, world.seed());
                        default -> out.add("Unknown weather: " + parts[1]);
                    }
                    out.add("Weather: " + weather.state.name().toLowerCase());
                }
            }
            case "kill" -> {
                damagePlayer(vitals.hp, false);   // respawn at spawn point
            }
            case "clear" -> {
                inv.clear();
                out.add("Inventory cleared");
            }
            default -> out.add("Unknown command. Try /help");
        }
        return out;
    }

    private static byte findBlock(String name) {
        String q = name.replace('_', ' ').toUpperCase();
        // int loop: Block.COUNT (239) exceeds Byte.MAX_VALUE, so a byte loop
        // counter wraps 127 -> -128 and never terminates (the --held freeze).
        for (int i = 0; i < Block.COUNT; i++) {
            if (Block.by((byte) i).name.toUpperCase().equals(q)) return (byte) i;
        }
        for (int i = 0; i < Block.COUNT; i++) {
            if (Block.by((byte) i).name.toUpperCase().contains(q)) return (byte) i;
        }
        byte it = Items.findByName(q);
        // item ids (160..255) wrap negative as signed bytes - only 0 is unknown
        if (it != 0) return it;
        try {
            int v = Integer.parseInt(name);
            if (v >= 0 && v < Block.COUNT) return (byte) v;
        } catch (NumberFormatException ignored) {}
        return -1;
    }

    // ---- LAN hosting ----------------------------------------------------------

    private void openLan() {
        if (client != null) { toast("Cannot host while connected to a server"); return; }
        if (server != null) { toast("LAN already open on port " + server.port); return; }
        hostOn(Config.NET_PORT_DEFAULT);
    }

    /** Starts hosting (Open to LAN) on the given port. */
    public void hostOn(int port) {
        if (client != null) { toast("Cannot host while connected"); return; }
        try {
            server = new Server(new HostHookImpl(), port);
            addChat(null, "LAN opened on port " + server.port);
            toast("LAN open on port " + server.port);
        } catch (Exception e) {
            toast("Could not open LAN: " + e.getMessage());
        }
    }

    /** Event listeners for the UI (file 03 section 8). */
    private void subscribeGameEvents() {
        Events.subscribe(Events.Type.CRAFTED, d -> toast("Crafted " + d));
        Events.subscribe(Events.Type.ITEM_COLLECTED, d -> { }); // drawn in HUD stats
        Events.subscribe(Events.Type.ENTITY_SPAWNED, d -> { }); // logged by tests
    }

    private int clientOffX = 0, clientOffZ = 0;

    /** Offsets this client's spawn from the host spawn (for demos/tests). */
    public void setClientSpawnOffset(int dx, int dz) {
        clientOffX = dx;
        clientOffZ = dz;
    }

    /** Connects to a host as a network client. */
    public void connectTo(String hostSpec, int defaultPort) {
        if (server != null) { toast("Already hosting"); return; }
        String host = hostSpec;
        int port = defaultPort;
        if (hostSpec.contains(":")) {
            String[] p = hostSpec.split(":");
            host = p[0];
            try { port = Integer.parseInt(p[1]); } catch (NumberFormatException ignored) {}
        }
        try {
            client = NetClient.connect(host, port, playerName, new ClientHookImpl());
            addChat(null, "Connecting to " + host + ":" + port + " as " + playerName + "...");
        } catch (Exception e) {
            toast("Could not connect: " + e.getMessage());
            addChat(null, "Connection failed: " + e.getMessage());
        }
    }

    private void disconnectClient(String why) {
        if (client != null) client.close();
        client = null;
        netMobViews.clear();
        ghosts.clear();
        addChat(null, why);
        toast(why);
    }

    private final class HostHookImpl implements Server.HostHook {
        public com.mineclone.world.World world() { return world; }
        public double dayTime() { return Game.this.dayTime; }
        public double[] spawnPos() { return spawnPoint; }

        public void onClientJoined(long id, String name) {
            RemotePlayer rp = new RemotePlayer(id, name);
            ghosts.put(id, new GhostEntry(rp));
            addChat(null, name + " joined the game");
        }

        public void onClientLeft(long id, String name) {
            ghosts.remove(id);
            addChat(null, name + " left the game");
        }

        public void onClientPos(long id, double x, double y, double z, float yaw, float pitch) {
            GhostEntry g = ghosts.get(id);
            if (g != null) g.rp.feed(x, y, z, yaw, pitch);
        }

        public boolean onBlockSet(long clientId, int x, int y, int z, byte id) {
            return world.setBlock(x, y, z, id);
        }

        public void onChat(long clientId, String name, String msg) {
            if (msg.startsWith("/")) return; // commands are private
            addChat(name, msg);
            server.broadcastChat(name, msg);
        }

        public void onMobHit(long mobId, long clientId) {
            for (Mob m : mobs) {
                if (m.netId == mobId) {
                    GhostEntry g = ghosts.get(clientId);
                    double fx = g != null ? g.rp.x : player.x;
                    double fz = g != null ? g.rp.z : player.z;
                    m.hurt(Items.attackDamage(inv.held().id), fx, fz);
                    return;
                }
            }
        }

        public void onRespawn(long clientId) {
            for (RemoteClient rc : server.clients()) {
                if (rc.id == clientId) {
                    rc.x = spawnPoint[0];
                    rc.y = spawnPoint[1];
                    rc.z = spawnPoint[2];
                    rc.hp = Config.PLAYER_MAX_HP;
                    server.sendPlayerHp(clientId, Config.PLAYER_MAX_HP);
                    addChat(null, rc.name + " respawned");
                    return;
                }
            }
        }
    }

    /** Applies everything the server sends while we are a client. */
    private final class ClientHookImpl implements NetClient.ClientHook {
        public void onWelcome(long seed, double t, double sx, double sy, double sz, long id) {
            if (worldRenderer != null) worldRenderer.deleteAll();
            world.reset(seed, null);
            world.networked = true;
            computerCache.clear();   // mini-game sessions belong to their world
            dayTime = t;
            myNetId = id;
            sx += clientOffX;
            sz += clientOffZ;
            setSpawnPoint(sx, sy, sz);
            player.setPosition(sx, sy, sz, 0, 0, false);
            fallPeakY = sy;
            ghosts.clear();
            netMobViews.clear();
            mobs.clear();
            items.clear();
            worldActive = true;
            gotoMode(Mode.PLAY);
            setMouseCaptured(true);
            addChat(null, "Connected! Your id is " + id);
            toast("Connected to server");
        }

        public void onChunk(int cx, int cz, byte[] blocks) {
            world.applyNetworkChunk(cx, cz, blocks);
        }

        public void onBlockSet(int x, int y, int z, byte id) {
            world.setBlock(x, y, z, id);
        }

        public void onChat(String name, String msg) {
            addChat(name, msg);
        }

        public void onTime(double t) {
            dayTime = t;
        }

        public void onPlayers(List<NetClient.PlayerState> players) {
            for (NetClient.PlayerState ps : players) {
                if (ps.id() == myNetId) continue;
                GhostEntry g = ghosts.get(ps.id());
                if (g == null) {
                    g = new GhostEntry(new RemotePlayer(ps.id(), ps.name()));
                    ghosts.put(ps.id(), g);
                }
                g.rp.feed(ps.x(), ps.y(), ps.z(), ps.yaw(), ps.pitch());
            }
        }

        public void onMobs(List<NetClient.MobSnapshot> mobsSnap) {
            java.util.HashSet<Long> seen = new java.util.HashSet<>();
            for (NetClient.MobSnapshot s : mobsSnap) {
                seen.add(s.id());
                NetMobView v = netMobViews.get(s.id());
                if (v == null) {
                    netMobViews.put(s.id(), new NetMobView(s.id(),
                            Mob.Type.values()[s.type()], s.x(), s.y(), s.z(), s.yaw(), s.hp()));
                } else {
                    v.set(s.x(), s.y(), s.z(), s.yaw(), s.hp());
                }
            }
            netMobViews.keySet().removeIf(id -> !seen.contains(id));
        }

        public void onPlayerHp(long id, int newHp) {
            if (id == myNetId) {
                vitals.hp = newHp;
                if (newHp <= 0) {
                    gotoMode(Mode.DEAD);
                    setMouseCaptured(false);
                    addChat(null, "You died!");
                }
            }
        }

        public void onBye(String reason) {
            disconnectClient("Kicked: " + reason);
        }

        public void onDisconnected(String reason) {
            disconnectClient("Disconnected: " + reason);
        }
    }

    // ---- Simulation ---------------------------------------------------------

    /** Sky brightness multiplier 0..1 used by shaders, mobs and spawners. */
    public float skyBrightness() {
        double t = (dayTime / Config.DAY_LENGTH) % 1.0;
        if (t < 0) t += 1.0;
        double sy = Math.sin(t * Math.PI * 2.0);
        float l = clamp01((float) ((sy + 0.12) * 2.2));
        return Config.SKY_BRIGHT_NIGHT + l * (1.0f - Config.SKY_BRIGHT_NIGHT);
    }

    public void update(double dt) {
        simSeconds += dt;
        // advancement/toast engine: ticks even while menus are open so the
        // vanilla-style pop-ups finish their slide before play resumes
        VanillaData.tickToasts(dt);
        boolean menuMode = mode == Mode.TITLE || mode == Mode.CREATE
                || mode == Mode.MULTIPLAYER || mode == Mode.OPTIONS || mode == Mode.KEYS;
        if (menuMode && server == null && client == null) {
            // Title-menu panorama: the real world renders behind the menu
            // with a slowly rotating camera, exactly like the classic
            // main menu. Chunks stream in around the panorama viewpoint.
            if (!panoReady) setupPanorama();
            panoYaw += dt * 0.05f;   // ~3 deg/s: one lap in ~2 minutes
            if (worldRenderer != null) {
                streamChunks(panoCenter[0], panoCenter[2]);
            }
            return;
        }
        boolean frozen = (menuMode || mode == Mode.PAUSE) && server == null && client == null;
        if (frozen) return;

        // network pumps (always, in every mode except frozen)
        if (server != null) server.pump();
        if (client != null) client.pump();

        // the computer's inner game keeps running while its screen is open
        if (mode == Mode.COMPUTER && openComputer != null) {
            openComputer.update((float) dt);
        }

        float sb = skyBrightness();

        // ---- player physics ----
        if (mode != Mode.DEAD) {
            if (qaWalkSim && mode == Mode.PLAY) {
                player.intent.forward = true;
                player.intent.sprint = false;
            }
            boolean wasGround = player.onGround;
            double preVy = player.vy;
            player.update(world, dt);
            // landing camera dip: a short downward spring after a hard fall
            if (!wasGround && player.onGround && preVy < -7.0) {
                landDip = Math.min(0.18f, (float) (-preVy) * 0.022f);
            }
            landDip -= landDip * Math.min(1f, 9 * dt);
            hurtTilt -= hurtTilt * Math.min(1f, 5 * dt);
            // safety net: if a freshly generated chunk landed around the
            // player while they walked on placeholder stone, lift them to
            // the surface instead of leaving them buried (x-ray view)
            player.unstick(world);
            if (qaSubmerge) {           // QA: stay under the surface
                player.y = qaSubmergeY;
                player.vy = 0;
                player.vx *= 0.5;
                player.vz *= 0.5;
            }
            updateFallDamage();
            updateVitals((float) dt);
        }
        if (hurtFlash > 0) hurtFlash -= dt;

        // ---- eating (hold right-click on food) ----
        if (eating) updateEating((float) dt);

        // ---- bow draw/release (hold right-click with the bow) ----
        if (mode == Mode.PLAY) updateBow((float) dt);
        else bowDraw = -1f;

        // ---- held-item equip dip (fires whenever the held id changes) ----
        byte heldNow = heldBlockId();
        if (heldNow != lastHeldId) {
            lastHeldId = heldNow;
            equipProgress = 0f;
        }
        equipProgress = Math.min(1f, equipProgress + (float) dt / 0.25f);

        // ---- weather ----
        if (worldActive) {
            boolean outdoor = world.skyLightAt((int) Math.floor(player.x),
                    Math.min(Chunk.HEIGHT - 1, (int) Math.floor(player.y + 2)),
                    (int) Math.floor(player.z)) >= 12;
            weather.update((float) dt, world.seed(), outdoor);
            if (weather.strikeJustHappened) {
                sound.playThunder();
                weather.strikeJustHappened = false;
            }
        }

        // player water-entry splash (entity splashes are handled in updateMobs)
        if (player.inWater && !wasPlayerInWater && particles != null) {
            particles.spawnSplash(player.x, player.y + 0.2, player.z);
        }
        wasPlayerInWater = player.inWater;

        // ---- audio: listener, footsteps, ambience ----
        updateAudio((float) dt, sb);

        // ---- repeated actions & classic mining ----
        if (mode == Mode.PLAY) {
            actionCooldown -= dt;
            if (rightHeld && actionCooldown <= 0
                    && !eating
                    && (inv.held().isEmpty() || !Block.isFood(inv.held().id))
                    && (inv.held().isEmpty()
                        || Items.toolType(inv.held().id) != Items.ToolType.BOW)) {
                doPlace();
                actionCooldown = Config.BLOCK_BREAK_REPEAT;
            }
            updateMining(dt);
            double[] dir = player.lookDir();
            target = world.raycast(player.eyeX(), player.eyeY(), player.eyeZ(),
                    dir[0], dir[1], dir[2], Config.REACH);
        } else {
            target = null;
            mining = false;
            mineProgress = 0;
        }

        // ---- chunk streaming ----
        if (worldRenderer != null) {
            streamChunks(player.x, player.z);
        }

        // ---- scheduled block ticks (fluids, falling sand, support checks) ----
        world.processTicks(256);

        // ---- furnaces + XP orbs + breeding ----
        if (client == null && server == null) {
            updateFurnaces(dt);
            updateOrbs(dt);
            updateBreeding();
        }

        // ---- entities ----
        particles.update(dt, world);
        // world-space rain follows the camera (streaks + splashes)
        rainRenderer.update(dt, world, player.x, player.y + 1.4, player.z,
                weather.wetness, particles);
        if (client == null) {
            updateMobs(dt, sb);
            updateItems(dt);
            updateArrows(dt);
            for (GhostEntry g : ghosts.values()) g.rp.interpolate(dt);
        } else {
            for (NetMobView v : netMobViews.values()) v.interp(dt);
            for (GhostEntry g : ghosts.values()) g.rp.interpolate(dt);
        }

        // ---- networking timers ----
        if (server != null) {
            netStateTimer -= dt;
            if (netStateTimer <= 0) {
                netStateTimer = Config.NET_STATE_INTERVAL;
                broadcastGameState();
            }
        } else if (client != null) {
            netPosTimer -= dt;
            if (netPosTimer <= 0) {
                netPosTimer = Config.NET_POS_INTERVAL;
                client.sendPos(player.x, player.y, player.z,
                        (float) player.yaw, (float) player.pitch);
            }
        }

        // ---- time / autosave ----
        dayTime += dt;
        if (client == null) {
            autoSaveTimer -= dt;
            if (autoSaveTimer <= 0) {
                autoSaveTimer = Config.AUTO_SAVE_INTERVAL;
                saveWorld(false);
            }
        }
    }

    private void updateFallDamage() {
        if (player.flying || player.inWater || player.inLadder) {
            fallPeakY = player.y;
            return;
        }
        if (!player.onGround) {
            if (player.y > fallPeakY) fallPeakY = player.y;
        } else {
            double fall = fallPeakY - player.y;
            fallPeakY = player.y;
            // water landing already reset fallPeakY above: no damage (spec s8)
            if (gameMode.fallDamage) {
                int dmg = Vitals.fallDamage(fall);
                if (dmg > 0) {
                    damagePlayer(dmg, false);
                    addChat(null, "Ouch! Fell " + String.format("%.1f", fall) + " blocks");
                }
            }
        }
    }

    /** Health / hunger / air simulation + HUD feedback events. */
    private void updateVitals(float dt) {
        boolean sprinting = player.intent.sprint
                && Math.hypot(player.vx, player.vz) > 1.0;
        int eyeBlock = world.getBlock((int) Math.floor(player.eyeX()),
                (int) Math.floor(player.eyeY()), (int) Math.floor(player.eyeZ()));
        boolean headInWater = Block.isWater(eyeBlock);
        // smoothed underwater factor for the dive visuals (fog, FOV, sway)
        uwF += ((headInWater ? 1f : 0f) - uwF) * Math.min(1f, dt * 5f);
        float hungerScale = difficulty == Difficulty.PEACEFUL ? 0f
                : difficulty == Difficulty.EASY ? 0.85f
                : difficulty == Difficulty.HARD ? 1.15f : 1f;
        Vitals.Damage ev = vitals.tick(dt, gameMode.hungerEnabled,
                !gameMode.immuneToDamage, sprinting, player.inWater || player.inLava,
                headInWater, hungerScale, difficulty.starveFloor, difficulty.peaceful);
        switch (ev) {
            case DROWNED -> {
                hurtFlash = 0.3f;
                sound.playSelf(SoundManager.Channel.PLAYERS, "hurt", 0.6f);
            }
            case STARVED -> {
                hurtFlash = 0.3f;
                sound.playSelf(SoundManager.Channel.PLAYERS, "hurt", 0.5f);
            }
            case DIED -> {
                gotoMode(Mode.DEAD);
                setMouseCaptured(false);
                addChat(null, "You died!");
                if (gameMode.dropItemsOnDeath) dropEverything();
            }
            default -> { }
        }
        // drowning bubbles: gurgle while the air supply is running low
        if (headInWater && vitals.air < 3f) {
            bubbleSoundTimer -= dt;
            if (bubbleSoundTimer <= 0) {
                bubbleSoundTimer = 0.7f;
                sound.playSelf(SoundManager.Channel.PLAYERS, "bubble", 0.6f);
            }
        }

        // ---- lava: contact damage + burning after leaving (spec section 4) ---
        if (player.inLava) {
            lavaTimer -= dt;
            if (lavaTimer <= 0) {
                lavaTimer = 0.5f;
                damagePlayer(Config.LAVA_DAMAGE, false);
                lavaFlash = 0.45f;
            }
            burnTime = (float) Config.LAVA_BURN_SECONDS;
        } else if (burnTime > 0) {
            burnTime -= dt;
            burnTick -= dt;
            if (burnTick <= 0) {
                burnTick = 1f;
                damagePlayer(Config.BURN_DAMAGE, false);
                lavaFlash = Math.max(lavaFlash, 0.22f);
            }
        } else {
            burnTick = 1f;
        }
        if (lavaFlash > 0) lavaFlash -= dt * 1.4f;

        // ---- cactus contact damage (spec: mineral/terrain hazards) -----------
        cactusTimer -= dt;
        if (cactusTimer <= 0) {
            if (touchingBlockType(Block.CACTUS)) {
                cactusTimer = 0.5f;
                damagePlayer(Config.CACTUS_DAMAGE, false);
            } else {
                cactusTimer = 0.1f;
            }
        }
    }

    private float lavaTimer = 0f;
    private float burnTime = 0f;
    private float burnTick = 1f;
    private float lavaFlash = 0f;
    private float cactusTimer = 0f;

    /** True when the player's box (slightly expanded) touches a block of the
     *  given type - used for cactus adjacency damage. */
    private boolean touchingBlockType(byte id) {
        final double pad = 0.08;
        int x0 = (int) Math.floor(player.x - Player.HALF_W - pad);
        int x1 = (int) Math.floor(player.x + Player.HALF_W + pad);
        int y0 = (int) Math.floor(player.y - pad);
        int y1 = (int) Math.floor(player.y + Player.HEIGHT + pad);
        int z0 = (int) Math.floor(player.z - Player.HALF_W - pad);
        int z1 = (int) Math.floor(player.z + Player.HALF_W + pad);
        for (int yy = y0; yy <= y1; yy++) {
            for (int zz = z0; zz <= z1; zz++) {
                for (int xx = x0; xx <= x1; xx++) {
                    if (world.getBlock(xx, yy, zz) == id) return true;
                }
            }
        }
        return false;
    }

    /** Hold-right-click eating: crunch sounds, then the food is consumed. */
    private void updateEating(float dt) {
        ItemStack held = inv.held();
        boolean foodHeld = !held.isEmpty()
                && (Block.isFood(held.id) || Items.isFood(held.id));
        if ((!input.mouseRight && !qaHoldEat) || !foodHeld
                || vitals.hunger >= Vitals.MAX_HUNGER) {
            eating = false;
            return;
        }
        eatTimer += dt;
        eatSoundTimer -= dt;
        if (eatSoundTimer <= 0) {
            eatSoundTimer = 0.35f;
            // E6 fix: the library key is the logical "eat" pool (eat_0..2 are
            // its variant files); "eat_<n>" was never a key, so the crunch
            // silently never played
            sound.playSelf(SoundManager.Channel.PLAYERS, "eat", 0.65f);
        }
        if (eatTimer >= 1.4f && !qaHoldEat) {
            if (Items.isFood(held.id)) {
                vitals.eat(Items.foodValue(held.id), Items.foodSaturation(held.id));
                if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
                sound.playSelf(SoundManager.Channel.PLAYERS, "pop", 0.5f);
                sound.playSelf(SoundManager.Channel.PLAYERS, "burp", 0.7f);   // vanilla post-eat burp
                toast("Ate " + Items.nameOf(held.id)
                        + " (+" + Items.foodValue(held.id) + ")");
            } else {
                Block food = Block.by(held.id);
                vitals.eat(food.food, food.foodSaturation);
                if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
                sound.playSelf(SoundManager.Channel.PLAYERS, "pop", 0.5f);
                sound.playSelf(SoundManager.Channel.PLAYERS, "burp", 0.7f);   // vanilla post-eat burp
                toast("Ate " + food.name + " (+" + food.food + ")");
            }
            VanillaData.onAte(held.id);
            eating = false;
        }
    }

    /**
     * Right-click with a spawn egg: births the matching mob on the surface
     * the crosshair points at (5 block reach). Eats one egg in survival.
     */
    private void useSpawnEgg(ItemStack egg) {
        int ordinal = Items.spawnEggType(egg.id);
        if (ordinal < 0 || ordinal >= Mob.Type.values().length) return;
        Mob.Type type = Mob.Type.values()[ordinal];
        double ex = player.eyeX(), ey = player.eyeY(), ez = player.eyeZ();
        double[] look = player.lookDir();
        int bx = -1, by = -1, bz = -1;
        for (double d = 1.0; d <= 5.0; d += 0.5) {
            int ix = (int) Math.floor(ex + look[0] * d);
            int iy = (int) Math.floor(ey + look[1] * d);
            int iz = (int) Math.floor(ez + look[2] * d);
            byte b = world.getBlock(ix, iy, iz);
            if (b != Block.AIR && Block.by(b).solid) {
                bx = ix; by = iy; bz = iz;
                break;
            }
        }
        if (bx < 0) {
            toast("Aim at a surface to spawn");
            return;
        }
        Mob mob = new Mob(type, nextMobId++, bx + 0.5, by + 1.02, bz + 0.5);
        mobs.add(mob);
        anim.triggerSwing();
        if (gameMode.consumesBlocks) inv.consume(inv.selected, 1);
        sound.playSelf(SoundManager.Channel.PLAYERS, "pop", 0.6f);
        toast("Spawned " + Items.nameOf(egg.id).replace(" Spawn Egg", ""));
        Events.fire(Events.Type.ENTITY_SPAWNED, type.name());
    }

    /** Listener + footstep / jump / land / splash sounds + ambient loop targets. */
    private void updateAudio(float dt, float skyBright) {
        if (sound == null) return;
        sound.setListener(player.eyeX(), player.eyeY(), player.eyeZ(),
                (float) player.yaw);

        // Title menu / non-world screens are silent: ambience belongs to the
        // world the player is actually in, not to the panorama.
        if (!worldActive) {
            sound.setAmbientTargets(false, false, 0f, false, 0f);
            sound.setMusicEnvironment(false, false, false);
            sound.tickLoops((float) dt);
            return;
        }

        // ---- self sounds -------------------------------------------------------
        if (mode == Mode.PLAY && !player.flying) {
            double groundSpeed = Math.hypot(player.vx, player.vz);

            // splash on entering / leaving water
            if (player.inWater != wasInWater) {
                if (player.inWater || groundSpeed > 4.0) {
                    sound.playSelf(SoundManager.Channel.PLAYERS, "splash", 0.7f);
                }
                wasInWater = player.inWater;
            }

            // landing thump
            if (player.onGround && !wasOnGround) {
                double fall = fallPeakY - player.y;
                if (fall > 0.7 && !player.inWater) {
                    sound.playSelf(SoundManager.Channel.PLAYERS,
                            fall > 4.5 ? "land_hard" : "land_soft",
                            Math.min(0.9f, 0.3f + (float) fall * 0.1f));
                }
            }
            // jump grunt + exertion (only on the actual take-off tick)
            if (!player.onGround && wasOnGround
                    && player.vy > 1.0 && !player.inWater) {
                sound.playSelf(SoundManager.Channel.PLAYERS, "jump", 0.35f);
                if (gameMode.hungerEnabled) {
                    vitals.addJump(player.intent.sprint);
                }
            }
            wasOnGround = player.onGround;

            // footsteps: distance driven, only on solid ground, silent sneaking
            if (player.onGround && !player.sneaking && groundSpeed > 0.6) {
                stepDist += groundSpeed * dt;
                double stride = player.intent.sprint ? 1.9 : 2.3;
                if (stepDist >= stride) {
                    stepDist = 0;
                    byte under = world.getBlock((int) Math.floor(player.x),
                            (int) Math.floor(player.y - 0.4), (int) Math.floor(player.z));
                    if (under != Block.AIR) {
                        String mat = Block.stepMat(under);
                        sound.play3D(SoundManager.Channel.PLAYERS, "step_" + mat,
                                player.intent.sprint ? 0.5f : 0.35f,
                                player.x, player.y, player.z);
                    }
                }
            } else if (!player.onGround) {
                stepDist = 1.2;   // resume quicker after a jump
            }

            // swim strokes while actually moving through water
            if (player.inWater && groundSpeed > 1.2) {
                swimSoundTimer -= dt;
                if (swimSoundTimer <= 0) {
                    swimSoundTimer = 0.45f;
                    // "swim" resolves to swim_0/swim_1 variants inside the
                    // sound library (the library has no swim_0/swim_1 keys)
                    sound.playSelf(SoundManager.Channel.PLAYERS, "swim", 0.5f);
                }
            }
        }

        // ---- ambient loop targets (refreshed ~2x/s) -----------------------------
        nearWaterScan -= dt;
        if (nearWaterScan <= 0) {
            nearWaterScan = 0.5f;
            nearWaterLevel = scanNearWater();
        }
        double t01 = (dayTime / Config.DAY_LENGTH) % 1.0;
        if (t01 < 0) t01 += 1.0;
        float dayness = Math.max(0f, Math.min(1f,
                (float) ((Math.sin(t01 * Math.PI * 2.0) + 0.12) * 2.2)));
        boolean underground = world.skyLightAt((int) Math.floor(player.x),
                (int) Math.floor(player.y + 1), (int) Math.floor(player.z)) <= 3;
        // mood-aware generative music: the NEXT song picks day/night/cave/underwater
        // (night threshold mirrors the cricket loop in SoundManager.setAmbientTargets;
        // underwater threshold follows Player.submersion: 0.6 = waist-deep or deeper)
        sound.setMusicEnvironment(underground, dayness < 0.35f, player.submersion > 0.6f);
        sound.setAmbientTargets(weather.raining(), weather.state == Weather.State.THUNDER,
                dayness, underground, nearWaterLevel);
        sound.tickLoops((float) dt);
    }

    /** 0..1 how close open water is (cheap 2 Hz scan, 9 columns at eye level). */
    private float scanNearWater() {
        int px = (int) Math.floor(player.x);
        int py = (int) Math.floor(player.y + 1);
        int pz = (int) Math.floor(player.z);
        int water = 0;
        for (int dx = -3; dx <= 3; dx += 2) {
            for (int dz = -3; dz <= 3; dz += 2) {
                for (int dy = 0; dy >= -2; dy--) {
                    if (world.getBlock(px + dx, py + dy, pz + dz) == Block.WATER) {
                        water++;
                        break;
                    }
                }
            }
        }
        return Math.min(1f, water / 10f);
    }

    /** One-time panorama viewpoint setup (title-menu background). */
    private void setupPanorama() {
        panoReady = true;
        double[] c;
        if (worldActive) {
            c = spawnPoint;
        } else {
            c = world.findSpawn();
            spawnPoint[0] = c[0];
            spawnPoint[1] = c[1];
            spawnPoint[2] = c[2];
        }
        panoCenter[0] = c[0];
        panoCenter[1] = c[1];
        panoCenter[2] = c[2];
        panoEyeY = c[1] + 2.5;
    }

    /** Streams chunks around a world-space center (panorama or gameplay). */
    private void streamChunks(double cx, double cz) {
        int pcx = Math.floorDiv((int) Math.floor(cx), Chunk.SIZE);
        int pcz = Math.floorDiv((int) Math.floor(cz), Chunk.SIZE);
        if (client == null) {
            world.submitMissing(pcx, pcz, rd() + Config.GEN_MARGIN,
                    Config.GEN_BUDGET_PER_FRAME);
        }
        world.applyCompleted(pcx, pcz, rd() + Config.GEN_MARGIN + 1,
                Config.GEN_BUDGET_PER_FRAME);
        // Relighting and re-meshing run on the worker pool now (a 356-high
        // flood fill or greedy remesh costs several ms - doing them on the
        // render thread was the stutter during chunk streaming). The main
        // thread only submits jobs and uploads finished meshes to the GPU.
        world.submitLighting(pcx, pcz, rd() + 2, Config.LIGHT_BUDGET_PER_FRAME);
        world.submitRemesh(pcx, pcz, rd(), Config.MESH_BUDGET_PER_FRAME);
        world.applyMeshed(Config.MESH_BUDGET_PER_FRAME);
        for (Chunk c : world.unloadFar(pcx, pcz, rd() + 3)) {
            worldRenderer.deleteMesh(World.key(c.cx, c.cz));
        }
    }

    /**
     * Builds the systematic visual test scene (QA / --scene flag): a stone
     * platform in front of the player holding every block type, torch and
     * glowstone lighting cases, a water pool and plants, so all six faces
     * and texture orientations can be inspected from every direction.
     */
    public void buildTestScene() {
        int px = (int) Math.floor(player.x), pz = (int) Math.floor(player.z);
        int gy = world.gen().heightAt(px + 14, pz) + 2;
        // The scene is built before the first frame streams anything, so
        // generate the affected chunks synchronously first (setBlock no-ops
        // on unloaded chunks).
        for (int cx = Math.floorDiv(px - 2, Chunk.SIZE);
             cx <= Math.floorDiv(px + 28, Chunk.SIZE); cx++) {
            for (int cz = Math.floorDiv(pz - 10, Chunk.SIZE);
                 cz <= Math.floorDiv(pz + 10, Chunk.SIZE); cz++) {
                if (world.getChunk(cx, cz) == null) world.generateChunk(cx, cz);
            }
        }
        // Big cleared platform (approach included) with a stone floor.
        for (int dx = 0; dx < 26; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -2; dy < 8; dy++) {
                    world.setBlock(px + dx, gy + dy, pz + dz,
                            dy == -1 ? Block.STONE : Block.AIR);
                }
            }
        }
        // one column of every block type (2 tall: all faces visible)
        // (ids 129..159 are reserved but not yet registered -> skip them)
        int i = 0;
        for (int id = 1; id < Block.COUNT; id++) {
            if (id == Block.WATER) continue;
            if (Block.by((byte) id) == null) continue;
            world.setBlock(px + 12 + i, gy, pz - 6, (byte) id);
            world.setBlock(px + 12 + i, gy + 1, pz - 6, (byte) id);
            i++;
        }
        // same row mirrored on the south side for the opposite viewing angle
        i = 0;
        for (int id = Block.COUNT - 1; id >= 1; id--) {
            if (id == Block.WATER) continue;
            if (Block.by((byte) id) == null) continue;
            world.setBlock(px + 12 + i, gy, pz + 6, (byte) id);
            world.setBlock(px + 12 + i, gy + 1, pz + 6, (byte) id);
            i++;
            if (px + 12 + i > px + 25) break;
        }
        // water pool sunk into the floor
        for (int dx = 20; dx <= 24; dx++) {
            for (int dz = 1; dz <= 4; dz++) {
                world.setBlock(px + dx, gy - 1, pz + dz, Block.WATER);
                world.setBlock(px + dx, gy, pz + dz, Block.AIR);
            }
        }
        // dark cobble hut with interior lighting cases (torch vs glowstone)
        int hx = px + 2, hz = pz - 8, hy = gy;
        for (int dx = 0; dx < 6; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                for (int dy = 0; dy < 4; dy++) {
                    boolean shell = dx == 0 || dx == 5 || dz == 0 || dz == 4 || dy == 3;
                    world.setBlock(hx + dx, hy + dy, hz + dz,
                            shell ? Block.COBBLE : Block.AIR);
                }
            }
        }
        world.setBlock(hx + 2, hy, hz + 2, Block.TORCH);
        world.setBlock(hx + 4, hy + 3, hz + 3, Block.GLOWSTONE);
        // a few torches + a redstone line on the open platform
        world.setBlock(px + 10, gy, pz, Block.TORCH);
        world.setBlock(px + 12, gy, pz, Block.LEVER_OFF);
        world.setBlock(px + 13, gy, pz, Block.WIRE_OFF);
        world.setBlock(px + 14, gy, pz, Block.WIRE_OFF);
        world.setBlock(px + 15, gy, pz, Block.LAMP_OFF);
        // stand on the platform, facing the block rows to the east
        // (CLI --yaw/--pitch win: screenshot automation can face any way)
        player.setPosition(px + 4.5, gy + 1, pz + 0.5,
                qaYawDeg != null ? Math.toRadians(qaYawDeg) : Math.toRadians(-90),
                qaPitchDeg != null
                        ? Math.max(-1.5616, Math.min(1.5616, Math.toRadians(qaPitchDeg)))
                        : Math.toRadians(-6), false);
        fallPeakY = player.y;
        addChat(null, "Test scene built to the east");
    }

    private void broadcastGameState() {
        if (server == null) return;
        server.broadcastPlayers(playerName, player.x, player.y, player.z,
                (float) player.yaw, (float) player.pitch, vitals.hp);
        List<Server.MobState> states = new ArrayList<>();
        for (Mob m : mobs) {
            states.add(new Server.MobState(m.netId, (byte) m.type.ordinal(),
                    m.x, m.y, m.z, m.yaw, m.hp));
        }
        server.broadcastMobs(states);
    }

    // ---- Mob & item simulation (host / singleplayer) --------------------------

    private final Mob.Target localPlayerTarget = new Mob.Target() {
        public double getX() { return player.x; }
        public double getY() { return player.y; }
        public double getZ() { return player.z; }
        public void acceptAttack(Mob attacker) {
            int dmg = attacker.type == Mob.Type.SPIDER ? 2 : Config.ZOMBIE_DAMAGE;
            damagePlayer(Math.max(1, Math.round(dmg * difficulty.mobDamageMul)), true);
        }
    };

    private Mob.Target ghostTarget(long id) {
        return new Mob.Target() {
            GhostEntry entry = ghosts.get(id);
            public double getX() { return entry != null ? entry.rp.x : 0; }
            public double getY() { return entry != null ? entry.rp.y : 0; }
            public double getZ() { return entry != null ? entry.rp.z : 0; }
            public void acceptAttack(Mob attacker) {
                if (server == null || entry == null) return;
                for (RemoteClient rc : server.clients()) {
                    if (rc.id == id) {
                        rc.hp -= Config.ZOMBIE_DAMAGE;
                        server.sendPlayerHp(id, rc.hp);
                        return;
                    }
                }
            }
        };
    }

    private void updateMobs(double dt, float skyBright) {
        // peaceful: all hostile mobs quietly vanish (no drops)
        if (difficulty.peaceful && client == null) {
            for (Mob m : mobs) {
                if (Mob.isHostile(m.type)) {
                    particles.spawnDeathPoof(m.x, m.y, m.z);
                    m.dead = true;
                }
            }
        }
        // purge dead: classic poof particles + item drops (singleplayer/hosts)
        Iterator<Mob> it = mobs.iterator();
        while (it.hasNext()) {
            Mob m = it.next();
            if (m.dead) {
                particles.spawnDeathPoof(m.x, m.y, m.z);
                if (server == null && client == null) {
                    // loot rolls come from the vanilla data engine (looting 0:
                    // the game has no enchanting system yet)
                    for (ItemStack d : VanillaData.mobDrops(m.type.name(), 0)) {
                        if (!d.isEmpty() && d.count > 0) {
                            items.add(new ItemEntity(d.id, d.count,
                                    m.x, m.y + 0.3, m.z));
                        }
                    }
                    spawnOrbs(mobXp(m), m.x, m.y + 0.5, m.z);
                }
                VanillaData.onMobKilled(m.type.name());
                Events.fire(Events.Type.MOB_KILLED, m.type.name());
                it.remove();
            }
        }

        // water-entry splashes
        for (Mob m : mobs) {
            if (m.justSplashed) {
                particles.spawnSplash(m.x, m.y + 0.2, m.z);
                m.justSplashed = false;
            }
        }

        // creeper explosions (before the death purge: a fresh explosion kills)
        Iterator<Mob> expIt = mobs.iterator();
        while (expIt.hasNext()) {
            Mob m = expIt.next();
            if (m.fuseReady && !clientActive()) {
                explodeCreeper(m);
                expIt.remove();
            }
        }

        // assign chase targets (hostile mobs only; spiders only in the dark)
        for (Mob m : mobs) {
            if (m.type == Mob.Type.WOLF && m.tamed) {
                // tamed wolves follow their owner and hunt nearby hostiles
                m.setChaseTarget(localPlayerTarget);
                Mob anger = null;
                double bestA = 6.0;
                for (Mob other : mobs) {
                    if (other == m || other.dying || !Mob.isHostile(other.type)) continue;
                    double d = Math.hypot(other.x - m.x, other.z - m.z);
                    if (d < bestA) { bestA = d; anger = other; }
                }
                m.angerTarget = anger;
                continue;
            }
            if (!Mob.isHostile(m.type)
                    || (m.type == Mob.Type.SPIDER && m.lightLevelAt(world, skyBright) >= 8)) {
                m.setChaseTarget(null);
                continue;
            }
            Mob.Target best = null;
            double bestD = Config.MOB_TARGET_RANGE;
            double d = Math.hypot(player.x - m.x, player.z - m.z);
            boolean targetable = vitals.hp > 0 && !gameMode.immuneToDamage;
            if (targetable && d < bestD) { best = localPlayerTarget; bestD = d; }
            for (Map.Entry<Long, GhostEntry> e : ghosts.entrySet()) {
                RemotePlayer rp = e.getValue().rp;
                if (!rp.hasSnapshot) continue;
                double gd = Math.hypot(rp.x - m.x, rp.z - m.z);
                if (gd < bestD) { best = ghostTarget(e.getKey()); bestD = gd; }
            }
            m.setChaseTarget(best);
        }

        // zombies burn in direct daylight (classic rule)
        boolean daylight = light > 0.45f;
        for (Mob m : mobs) {
            if ((m.type != Mob.Type.ZOMBIE && m.type != Mob.Type.SKELETON) || m.dying) {
                m.inSunlight = false;
                continue;
            }
            int sx = (int) Math.floor(m.x);
            int sy = Math.min(Chunk.HEIGHT - 1, (int) Math.floor(m.y + m.height));
            int sz = (int) Math.floor(m.z);
            m.inSunlight = daylight && world.skyLightAt(sx, sy, sz) >= 14;
        }

        for (Mob m : mobs) {
            if (!qaFreezeMobs) m.update(world, dt);
            m.unstick(world);   // lift mobs that a fresh chunk buried
            playMobSounds(m);
        }

        // burning feedback: flames + smoke on every burn-damage tick
        for (Mob m : mobs) {
            if (m.burningTick) particles.spawnBurn(m.x, m.y + 0.4, m.z);
            if (m.justPrimed) sound.play3D(SoundManager.Channel.BLOCKS, "fuse",
                    1.0f, m.x, m.y, m.z);
            // skeleton archery: loosed an arrow at its aim point
            if (m.justFired) {
                double sx = m.x, sy = m.y + 1.4, sz = m.z;
                double dx = m.aim[0] - sx, dy = m.aim[1] - sy, dz = m.aim[2] - sz;
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double sp = 18.0;
                arrows.add(new ArrowEntity(sx, sy, sz,
                        dx / len * sp, dy / len * sp + 1.2, dz / len * sp,
                        Math.max(1, Math.round(3 * difficulty.mobDamageMul))));
                sound.play3D(SoundManager.Channel.PLAYERS, "bow_shoot", 0.8f, m.x, m.y, m.z);
                Events.fire(Events.Type.ARROW_SHOT, "skeleton");
            }
            if (m.justPounced) {
                sound.play3D(SoundManager.Channel.PLAYERS, "jump", 0.6f, m.x, m.y, m.z);
            }
        }

        // spawn attempts
        spawnTimer -= dt;
        if (spawnTimer <= 0) {
            spawnTimer = Config.MOB_SPAWN_TRY_EVERY;
            trySpawnMob(skyBright);
        }

        // despawn far mobs
        mobs.removeIf(m -> Math.hypot(player.x - m.x, player.z - m.z) > Config.MOB_DESPAWN_DIST);
    }

    /** True when this session renders the world locally (host or singleplayer). */
    private boolean clientActive() {
        return client != null;
    }

    /**
     * Classic creeper explosion: carves a rough sphere of blocks (bedrock,
     * obsidian and water survive), damages the player and every nearby mob
     * with distance falloff, and throws the classic flash + smoke burst.
     */
    private void explodeCreeper(Mob m) {
        double ex = m.x, ey = m.y + 0.6, ez = m.z;
        double R = Config.CREEPER_EXPLOSION_RADIUS;

        // ---- destroy blocks in the blast sphere ----
        int r = (int) Math.ceil(R);
        int cx = (int) Math.floor(ex), cy = (int) Math.floor(ey), cz = (int) Math.floor(ez);
        int destroyed = 0;
        for (int by = cy - r; by <= cy + r; by++) {
            for (int bz = cz - r; bz <= cz + r; bz++) {
                for (int bx = cx - r; bx <= cx + r; bx++) {
                    double d = Math.sqrt((bx + 0.5 - ex) * (bx + 0.5 - ex)
                            + (by + 0.5 - ey) * (by + 0.5 - ey)
                            + (bz + 0.5 - ez) * (bz + 0.5 - ez));
                    // rough edge: blocks near the rim explode only sometimes
                    if (d > R * (0.75 + 0.25 * rng.nextDouble())) continue;
                    byte b = world.getBlock(bx, by, bz);
                    if (b == Block.AIR || b == Block.BEDROCK || b == Block.OBSIDIAN
                            || Block.isWater(b) || Block.isLava(b)) continue;
                    if (world.setBlock(bx, by, bz, Block.AIR)) {
                        destroyed++;
                        // some of the rubble survives as dropped items
                        byte drop = Block.dropOf(b);
                        if (drop != Block.AIR && rng.nextDouble() < 0.3
                                && server == null && client == null) {
                            items.add(new ItemEntity(drop, 1, bx + 0.5, by + 0.3, bz + 0.5));
                        }
                    }
                }
            }
        }

        // ---- damage the player (with knockback) ----
        double pd = Math.sqrt((player.x - ex) * (player.x - ex)
                + (player.y + 0.9 - ey) * (player.y + 0.9 - ey)
                + (player.z - ez) * (player.z - ez));
        double reach = R * 2.0;
        if (pd < reach && vitals.hp > 0 && !gameMode.immuneToDamage) {
            int dmg = (int) Math.max(1,
                    Config.CREEPER_EXPLOSION_DAMAGE * difficulty.mobDamageMul * (1.0 - pd / reach));
            damagePlayer(dmg, false);
            double kx = player.x - ex, kz = player.z - ez;
            double kl = Math.max(0.01, Math.sqrt(kx * kx + kz * kz));
            player.vx += kx / kl * 9.0;
            player.vz += kz / kl * 9.0;
            player.vy += 4.5;
        }

        // ---- damage other mobs ----
        for (Mob other : mobs) {
            if (other == m || other.dying) continue;
            double od = Math.sqrt((other.x - ex) * (other.x - ex)
                    + (other.y + other.height * 0.5 - ey) * (other.y + other.height * 0.5 - ey)
                    + (other.z - ez) * (other.z - ez));
            if (od < reach) {
                int dmg = (int) Math.max(1,
                        Config.CREEPER_EXPLOSION_DAMAGE * (1.0 - od / reach));
                other.hurt(dmg, ex, ez);
            }
        }

        particles.spawnExplosion(ex, ey, ez);
        sound.play3D(SoundManager.Channel.BLOCKS, "explosion", 1.4f, ex, ey, ez);
        Events.fire(Events.Type.BLOCK_BROKEN, "explosion(" + destroyed + ")");
    }

    /** XP orbs each mob type scatters on death. */
    private static int mobXp(Mob m) {
        return switch (m.type) {
            case ZOMBIE, SKELETON, SPIDER, CREEPER -> 5;
            case PIG, SHEEP, COW, CHICKEN -> 1 + rngNext(3);
            case WOLF -> 3;
            case VILLAGER -> 0;
        };
    }

    private static int rngNext(int bound) {
        return java.util.concurrent.ThreadLocalRandom.current().nextInt(bound);
    }

    private void trySpawnMob(float skyBright) {
        if (mobs.size() >= Config.MOB_CAP) return;
        double ang = rng.nextDouble() * Math.PI * 2;
        double dist = Config.MOB_SPAWN_MIN_DIST
                + rng.nextDouble() * (Config.MOB_SPAWN_MAX_DIST - Config.MOB_SPAWN_MIN_DIST);
        int x = (int) Math.floor(player.x + Math.cos(ang) * dist);
        int z = (int) Math.floor(player.z + Math.sin(ang) * dist);
        if (world.getChunk(Math.floorDiv(x, Chunk.SIZE), Math.floorDiv(z, Chunk.SIZE)) == null) return;

        int h = -1;
        for (int y = Chunk.HEIGHT - 2; y >= 1; y--) {
            byte b = world.getBlock(x, y, z);
            if (b != Block.AIR && b != Block.LEAVES) { h = y; break; }
        }
        if (h < 0 || h + 2 >= Chunk.HEIGHT) return;
        byte ground = world.getBlock(x, h, z);
        if (ground == Block.WATER) return;
        int sy = h + 1;
        if (world.getBlock(x, sy, z) != Block.AIR) return;

        Mob mob;
        if (Mob.zombieOkAt(world, x, sy, z, skyBright)) {
            if (difficulty.peaceful) return;      // peaceful: no hostiles, ever
            // darkness spawns the hostile roster
            int roll = rng.nextInt(10);
            Mob.Type t = roll < 4 ? Mob.Type.ZOMBIE
                    : roll < 6 ? Mob.Type.CREEPER
                    : roll < 8 ? Mob.Type.SKELETON : Mob.Type.SPIDER;
            mob = new Mob(t, nextMobId++, x + 0.5, sy, z + 0.5);
        } else if (Mob.pigOkAt(world, x, sy, z, skyBright)) {
            WorldGen g = world.gen();
            int roll = rng.nextInt(10);
            if (g != null && g.biomeAt(x, z) == WorldGen.Biome.PLAINS && rng.nextInt(8) == 0) {
                mob = new Mob(Mob.Type.VILLAGER, nextMobId++, x + 0.5, sy, z + 0.5);
            } else {
                Mob.Type t = roll < 3 ? Mob.Type.PIG
                        : roll < 6 ? Mob.Type.SHEEP
                        : roll < 8 ? Mob.Type.COW : Mob.Type.CHICKEN;
                mob = new Mob(t, nextMobId++, x + 0.5, sy, z + 0.5);
            }
        } else {
            return;
        }
        mobs.add(mob);
        Events.fire(Events.Type.ENTITY_SPAWNED, mob.type.name());
    }

    // ---- Bow (charge on right-click hold, release fires an arrow) ------------

    private void updateBow(float dt) {
        ItemStack held = inv.held();
        boolean interactTarget = target != null
                && (target.block == Block.LEVER_OFF || target.block == Block.LEVER_ON
                    || target.block == Block.CRAFT_TABLE || target.block == Block.CHEST
                    || target.block == Block.FURNACE || target.block == Block.FURNACE_LIT
                    || Block.isDoor(target.block) || Block.isBedPart(target.block));
        boolean wantDraw = qaHoldBow || (input.mouseRight && !eating && !interactTarget
                && !held.isEmpty() && Items.toolType(held.id) == Items.ToolType.BOW
                && (gameMode.unlimitedPlacement || inv.countOf(Items.ARROW) > 0));
        if (wantDraw) {
            if (bowDraw < 0) bowDraw = 0;
            bowDraw = Math.min(1.2f, bowDraw + dt);
            return;
        }
        if (bowDraw >= 0) {
            if (bowDraw > 0.12f) shootArrow(Math.min(1f, bowDraw));
            bowDraw = -1f;
        }
    }

    private void shootArrow(float charge) {
        double[] dir = player.lookDir();
        double speed = 14.0 + 40.0 * charge;
        arrows.add(new ArrowEntity(
                player.eyeX() + dir[0] * 0.35,
                player.eyeY() - 0.08 + dir[1] * 0.35,
                player.eyeZ() + dir[2] * 0.35,
                dir[0] * speed, dir[1] * speed, dir[2] * speed,
                4 + Math.round(charge * 4)));
        if (!gameMode.unlimitedPlacement) consumeOne(Items.ARROW);
        anim.triggerSwing();               // release animation
        sound.playSelf(SoundManager.Channel.PLAYERS, "bow_shoot", 0.8f);
        Events.fire(Events.Type.ARROW_SHOT, String.valueOf(arrows.size()));
    }

    /** Removes one item of the given id from anywhere in the inventory. */
    private void consumeOne(byte id) {
        for (int i = 0; i < inv.slots.length; i++) {
            ItemStack s = inv.slots[i];
            if (!s.isEmpty() && s.id == id) {
                inv.consume(i, 1);
                return;
            }
        }
    }

    /** Advances arrows and applies direct mob hits. */
    private void updateArrows(double dt) {
        for (ArrowEntity a : arrows) {
            a.update(world, dt);
            if (a.dead || a.stuck) continue;
            for (Mob m : mobs) {
                if (m.dead) continue;
                double dx = m.x - a.x;
                double dy = (m.y + m.height * 0.5) - a.y;
                double dz = m.z - a.z;
                double r = m.width * 0.6 + 0.25;
                if (dx * dx + dy * dy + dz * dz < r * r) {
                    m.hurt(a.damage, a.lastVX, a.lastVZ);
                    m.applyKnockback(a.lastVX, a.lastVZ, Config.ATTACK_KNOCKBACK * 0.6);
                    sound.play3D(SoundManager.Channel.PLAYERS, "arrow_hit", 0.8f,
                            a.x, a.y, a.z);   // real bowhit variant
                    Events.fire(Events.Type.ENTITY_DAMAGED, m.type.name());
                    a.dead = true;     // consumed on hit
                    break;
                }
            }
        }
        arrows.removeIf(a -> a.dead);
    }

    private void updateItems(double dt) {
        Iterator<ItemEntity> it = items.iterator();
        while (it.hasNext()) {
            ItemEntity e = it.next();
            e.update(world, dt);
            double dx = player.x - e.x;
            double dy = (player.y + 0.6) - e.y;
            double dz = player.z - e.z;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (e.pickupDelay <= 0 && vitals.hp > 0) {
                double magnet2 = Config.ITEM_MAGNET_DIST * Config.ITEM_MAGNET_DIST;
                if (d2 < magnet2) {
                    double d = Math.sqrt(d2);
                    if (d > 1e-4) {
                        e.vx += dx / d * 16 * dt;
                        e.vy += dy / d * 16 * dt;
                        e.vz += dz / d * 16 * dt;
                    }
                }
                double collect2 = Config.ITEM_COLLECT_DIST * Config.ITEM_COLLECT_DIST;
                if (d2 < collect2) {
                    int left = inv.add(e.blockId, e.count);
                    if (left < e.count) {
                        VanillaData.onItemObtained(e.blockId, e.count - left);
                        if (left == 0) {
                            achievementForPickup(e.blockId);
                            Events.fire(Events.Type.ITEM_COLLECTED,
                                    Items.nameOf(e.blockId) + " x" + e.count);
                            Events.fire(Events.Type.INVENTORY_CHANGED,
                                    Items.nameOf(e.blockId));
                            sound.play3D(SoundManager.Channel.UI, "pop", 0.55f, e.x, e.y, e.z);
                            it.remove();
                            continue;
                        }
                        e.count = left;
                    }
                }
            }
        }
    }

    /** Drop items that don't fit the inventory (inventory full, closing UI...). */
    private void spawnItemStackDrop(byte id, int count) {
        items.add(new ItemEntity(id, count, player.x, player.y + 1.0, player.z));
    }

    public void setSpawnPoint(double x, double y, double z) {
        spawnPoint[0] = x; spawnPoint[1] = y; spawnPoint[2] = z;
    }

    /** Pauses only when a previously focused window loses focus (alt-tab). */
    public void onFocusChange(boolean focused) {
        if (ignoreFocusPause) return;
        if (focused) {
            wasFocused = true;
        } else if (wasFocused && mode == Mode.PLAY) {
            gotoMode(Mode.PAUSE);
            setMouseCaptured(false);
        }
    }

    /** Screenshot/headless mode: never auto-pause. */
    public void setIgnoreFocusPause(boolean b) {
        this.ignoreFocusPause = b;
    }

    public void setFps(int fps) {
        this.fps = fps;
    }

    // ---- Rendering ----------------------------------------------------------

    /** Render-time interpolation fraction (0 = sim tick just ran, ~1 = next due). */
    private float renderAlpha = 1f;

    public void render(float alpha) {
        renderAlpha = Math.max(0f, Math.min(1f, alpha));
        long nowNanos = System.nanoTime();
        float rdt = lastRenderNanos == 0
                ? 1f / 60f : (float) Math.min(0.1, (nowNanos - lastRenderNanos) / 1e9);
        lastRenderNanos = nowNanos;
        anim.hurtInput = hurtFlash > 0 ? Math.min(1f, hurtFlash / 0.3f) : 0f;
        anim.update(player, mining && mode == Mode.PLAY, rdt);

        sizeX.rewind();
        sizeY.rewind();
        GLFW.glfwGetFramebufferSize(window, sizeX.buf, sizeY.buf);
        int fbw = sizeX.get();
        int fbh = sizeY.get();
        if (fbw == 0 || fbh == 0) return;
        // The viewport MUST follow the framebuffer size every frame: without
        // this, resizing the window or toggling fullscreen left the GL
        // viewport at the launch size and the whole game rendered
        // stretched / cropped ("fullscreen full of errors" - fixed).
        GL11.glViewport(0, 0, fbw, fbh);
        int guiScale = Options.get().appliedScale(fbw, fbh);

        // ---- full-screen menus over the live 3D panorama ----
        if (mode == Mode.TITLE || mode == Mode.CREATE || mode == Mode.MULTIPLAYER
                || mode == Mode.OPTIONS || mode == Mode.KEYS) {
            renderPanorama(fbw, fbh);
            ui.begin(fbw, fbh, guiScale);
            int gw = ui.guiW(), gh = ui.guiH();
            ui.quad(0, 0, gw, gh, 0, 0, 0, 0.40f);   // classic darkened panorama
            ui.flush();
            drawMenuScreen(gw, gh);
            // E6 fix: toasts also render on menu screens - the create screen
            // used to silently ignore "Enter a World Name first" / "Load
            // failed" (toasts were only drawn inside the gameplay HUD), so a
            // dead button read as "world creation is broken"
            long tnow = System.currentTimeMillis();
            toasts.removeIf(t -> t.until < tnow);
            if (!toasts.isEmpty()) {
                String msg = toasts.get(toasts.size() - 1).msg;
                ui.textCentered(gh - 44, msg, 1.0f, 0, 0, 0, 0.8f);
                ui.textCentered(gh - 45, msg, 1.0f, 1.0f, 0.93f, 0.55f, 1.0f);
                ui.flush();
            }
            ui.end();
            return;
        }

        computeSkyState();
        GL11.glClearColor(fogR, fogG, fogB, 1.0f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);

        // animated water / lava textures (spec section 5)
        atlas.animate((int) (simSeconds * 8.0));

        // ---- camera placement per F5 mode ----
        // interpolated player position keeps the camera butter-smooth on
        // monitors faster than the 60 Hz simulation
        double px = player.rx(renderAlpha), py = player.ry(renderAlpha), pz = player.rz(renderAlpha);
        double eyeYOff = player.eyeY() - player.y;
        double[] look = player.lookDir();
        double eyeX = px, eyeY = py + eyeYOff + player.camStepSmoothY(renderAlpha), eyeZ = pz;
        double camX = eyeX, camY = eyeY, camZ = eyeZ;
        float camYaw = (float) player.yaw, camPitch = (float) player.pitch;
        if (camMode != CameraMode.FIRST_PERSON) {
            double sign = camMode == CameraMode.THIRD_REAR ? -1.0 : 1.0;
            double dist = clampCameraDistance(eyeX, eyeY, eyeZ,
                    sign * look[0], sign * look[1], sign * look[2],
                    Config.THIRD_PERSON_DIST);
            camX = eyeX + sign * look[0] * dist;
            camY = eyeY + sign * look[1] * dist;
            camZ = eyeZ + sign * look[2] * dist;
            if (camMode == CameraMode.THIRD_FRONT) {
                camYaw = (float) (player.yaw + Math.PI);
                camPitch = -(float) player.pitch;
            }
        } else if (Options.get().viewBobbing()) {
            // classic view bobbing: the camera sways with the walk cycle
            double rx = Math.cos(player.yaw), rz = -Math.sin(player.yaw);
            camX += anim.camBobX() * rx;
            camZ += anim.camBobX() * rz;
            camY += anim.camBobY();
        }
        // landing dip applies in every camera mode (a short, subtle drop);
        // AnimationState owns the eased dip: graded by impact speed, short
        // attack then an eased ~200 ms release, tiny falls skipped
        camY -= anim.landDip();

        // sprint FOV kick (classic feel): smoothly widens while sprinting;
        // diving pinches the FOV back in (muffled underwater vision)
        float fovDeg = Options.get().fovDeg() + anim.sprintFactor() * 8.0f
                - uwF * 7.0f;
        proj.setPerspective((float) Math.toRadians(fovDeg), (float) fbw / fbh,
                Config.Z_NEAR, Config.Z_FAR);
        // underwater camera sway: a slow gentle bob while diving
        if (uwF > 0.01f) {
            camY += Math.sin(simSeconds * 1.3) * 0.035 * uwF;
        }
        // rotationZ REPLACES the matrix, then rotateX/rotateY post-multiply:
        // the roll is applied last (around the view axis), like the classic
        // view-bobbing tilt
        float roll = Options.get().viewBobbing() && camMode == CameraMode.FIRST_PERSON
                        && mode == Mode.PLAY ? anim.camBobRoll() : 0f;
        // subtle strafe lean: about +/-1 degree eased roll while actually
        // moving sideways (first person, play mode only); zero when idle
        if (camMode == CameraMode.FIRST_PERSON && mode == Mode.PLAY) roll += anim.strafeRoll();
        if (uwF > 0.01f) roll += (float) (Math.sin(simSeconds * 1.7) * 0.012 * uwF);
        // hurt wobble: a quick decaying roll whenever the player takes damage
        roll += hurtTilt;
        view.rotationZ(roll)
            .rotateX(-camPitch)
            .rotateY(-camYaw)
            .translate((float) -camX, (float) -camY, (float) -camZ);
        proj.mul(view, pv);
        pv.invert(invPV);
        frustum.set(pv);

        skyRenderer.render(invPV, (float) camX, (float) camY,
                (float) camZ, sunX, sunY, sunZ,
                zenR, zenG, zenB, horR, horG, horB, fogR, fogG, fogB, night);

        // ---- underwater / lava fog override: vision closes in and turns
        // deep blue while diving; lava is a wall of orange murk ----
        int eyeBlockId = world.getBlock((int) Math.floor(eyeX),
                (int) Math.floor(eyeY), (int) Math.floor(eyeZ));
        float useFogR = fogR, useFogG = fogG, useFogB = fogB;
        float useFogStart = fogStart, useFogEnd = fogEnd;
        if (uwF > 0.01f) {
            float br = 0.32f + 0.36f * skyBright;
            useFogR = lerp(fogR, 0.11f * br, uwF);
            useFogG = lerp(fogG, 0.27f * br, uwF);
            useFogB = lerp(fogB, 0.45f * br, uwF);
            useFogStart = lerp(fogStart, 3f, uwF);
            useFogEnd = lerp(fogEnd, 30f, uwF);
        }
        if (Block.isLava(eyeBlockId)) {
            useFogR = 0.62f; useFogG = 0.16f; useFogB = 0.03f;
            useFogStart = 0.2f; useFogEnd = 3.2f;
        }

        // Held-torch dynamic light: position at the eye, on while a torch is
        // selected in PLAY mode (set BEFORE the world render call).
        if (worldRenderer != null) {
            boolean torchHeld = heldBlockId() == Block.TORCH && mode == Mode.PLAY;
            worldRenderer.setHeldTorch((float) eyeX, (float) eyeY, (float) eyeZ,
                    torchHeld ? 1f : 0f);
        }

        worldRenderer.bindAtlasTexture(atlas.textureId());
        worldRenderer.render(world, frustum, pv,
                camX, camY, camZ,
                skyBright, useFogR, useFogG, useFogB, useFogStart, useFogEnd, rd());

        renderEntities(pv, camX, camY, camZ);

        // ---- particles (debris, poofs, splashes) drawn over the world ----
        particles.render(pv, camX, camY, camZ, camYaw);

        // ---- classic drifting cloud layer above the world ----
        cloudRenderer.render(pv, camX, camZ, skyBright, dayTime, weather.wetness);

        // ---- world-space rain: physical streaks falling around the camera,
        // drawn after the storm cloud deck so the drops stay readable ----
        rainRenderer.render(pv, camX, camY, camZ, camYaw, weather.wetness, skyBright);

        // local Steve in the third-person modes (never in first person)
        if (camMode != CameraMode.FIRST_PERSON && mode != Mode.DEAD) {
            drawLocalPlayer(pv, camX, camY, camZ);
        }

        if (target != null && mode == Mode.PLAY) {
            worldRenderer.drawOutline(pv, target);
        }
        // classic block-breaking progress overlay (destroy stages)
        if (mining && mineProgress > 0 && target != null && mode == Mode.PLAY) {
            int stage = (int) (mineProgress * 10f);
            if (stage > 9) stage = 9;
            worldRenderer.drawCrack(pv, mineX, mineY + (System.getenv("CRACK_FLOAT") != null ? 3 : 0), mineZ, atlas.crackUV(stage), 1f, stage);
        }

        // ---- classic first-person hand (depth cleared: never clips walls) ----
        if (camMode == CameraMode.FIRST_PERSON
                && (mode == Mode.PLAY || mode == Mode.PAUSE
                    || mode == Mode.INV || mode == Mode.CHAT)) {
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            float handBright = mobBrightness(eyeX, eyeY, eyeZ, 1.5, skyBrightness());
            byte heldNow = heldBlockId();
            float eatP = eating ? Math.min(1f, eatTimer / 1.4f) : -1f;
            float bowP = bowDraw >= 0 ? Math.min(1f, bowDraw / 1.0f) : -1f;
            int heldTile = -1;
            if (heldNow == Items.BOW && bowP >= 0) {
                heldTile = bowP < 0.3f ? TextureAtlas.T_BOW
                        : bowP < 0.6f ? TextureAtlas.T_BOW_PULL_0
                        : bowP < 0.9f ? TextureAtlas.T_BOW_PULL_1
                        : TextureAtlas.T_BOW_PULL_2;
            }
            charRenderer.beginFirstPerson(proj, handBright);
            itemRenderer.beginOverlay(proj, handBright);
            charRenderer.drawHand(anim.swingProgress(), anim.fpBobX(), anim.fpBobY(),
                    equipProgress, eatP, eatTimer * 18f, bowP, heldNow, heldTile);
            charRenderer.endFirstPerson();
        }

        // ---- HUD ----
        ui.begin(fbw, fbh, guiScale);
        drawHud(ui.guiW(), ui.guiH());
        VanillaData.renderToasts(ui, ui.guiW(), ui.guiH());   // drawn last, over everything
        ui.end();
    }

    private long lastRenderNanos = 0;

    /** The block id currently held in the selected hotbar slot (-1 = hand). */
    private byte heldBlockId() {
        ItemStack s = inv.hotbar(inv.selected);
        return s.isEmpty() ? (byte) -1 : s.id;
    }

    /** Marches from the eye toward the desired camera; stops at solid blocks. */
    private double clampCameraDistance(double ox, double oy, double oz,
                                       double dx, double dy, double dz,
                                       double maxDist) {
        double step = 0.04;
        double t = step;
        while (t <= maxDist) {
            int bx = (int) Math.floor(ox + dx * t);
            int by = (int) Math.floor(oy + dy * t);
            int bz = (int) Math.floor(oz + dz * t);
            if (world.isSolid(bx, by, bz)) {
                return Math.max(0.35, t - step * 2 - Config.CAM_COLLISION_MARGIN);
            }
            t += step;
        }
        return maxDist;
    }

    private void drawLocalPlayer(Matrix4f pvMatrix, double camX, double camY, double camZ) {
        float bright = mobBrightness(player.x, player.y + 0.9, player.z, 1.8, skyBrightness());
        float flash = hurtFlash > 0 ? 1.0f : 0.0f;
        CharacterRenderer.Pose pose = anim.pose;
        pose.heldBlock = heldBlockId();
        for (int i = 0; i < 4; i++) {
            pose.armor[i] = armor[i].isEmpty() ? 0 : armor[i].id;
        }
        charRenderer.begin(pvMatrix, (float) camX, (float) camY, (float) camZ,
                fogR, fogG, fogB, fogStart, fogEnd);
        charRenderer.drawPlayer(pose,
                player.rx(renderAlpha), player.ry(renderAlpha), player.rz(renderAlpha),
                bright, flash);
        charRenderer.end();
    }

    /** Draws the slowly rotating world panorama behind the menus. */
    private void renderPanorama(int fbw, int fbh) {
        computeSkyState();
        GL11.glClearColor(fogR, fogG, fogB, 1.0f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);

        proj.setPerspective((float) Math.toRadians(Options.get().fovDeg()), (float) fbw / fbh,
                Config.Z_NEAR, Config.Z_FAR);
        float panoPitch = -0.14f;  // slightly down, like the classic menu
        view.rotationX(panoPitch)
            .rotateY(-panoYaw)
            .translate((float) -panoCenter[0], (float) -panoEyeY, (float) -panoCenter[2]);
        proj.mul(view, pv);
        pv.invert(invPV);
        frustum.set(pv);

        skyRenderer.render(invPV, (float) panoCenter[0], (float) panoEyeY,
                (float) panoCenter[2], sunX, sunY, sunZ,
                zenR, zenG, zenB, horR, horG, horB, fogR, fogG, fogB, night);
        worldRenderer.bindAtlasTexture(atlas.textureId());
        worldRenderer.render(world, frustum, pv,
                panoCenter[0], panoEyeY, panoCenter[2],
                skyBright, fogR, fogG, fogB, fogStart, fogEnd, rd());
    }

    private void renderEntities(Matrix4f pvMatrix, double camX, double camY, double camZ) {
        entityRenderer.begin(pvMatrix,
                (float) camX, (float) camY, (float) camZ,
                fogR, fogG, fogB, fogStart, fogEnd);
        mobRenderer.begin(pvMatrix,
                (float) camX, (float) camY, (float) camZ,
                fogR, fogG, fogB, fogStart, fogEnd);
        float sb = skyBrightness();
        itemRenderer.begin(pvMatrix,
                (float) camX, (float) camY, (float) camZ,
                fogR, fogG, fogB, fogStart, fogEnd);

        if (client == null) {
            // authoritative mobs (positions/yaw/stride interpolated for smoothness)
            for (Mob m : mobs) {
                double mx = m.prevX + (m.x - m.prevX) * renderAlpha;
                double my = m.prevY + (m.y - m.prevY) * renderAlpha;
                double mz = m.prevZ + (m.z - m.prevZ) * renderAlpha;
                float myaw = angleMix(m.prevYaw, m.yaw, renderAlpha);
                float mswing = m.prevLimbSwing + (m.limbSwing - m.prevLimbSwing) * renderAlpha;
                float mamt = m.prevLimbSwingAmt + (m.limbSwingAmt - m.prevLimbSwingAmt) * renderAlpha;
                drawMob(mx, my, mz, myaw, m.type, m,
                        mobBrightness(m.x, m.y, m.z, m.height, sb),
                        m.hurtTime > 0 ? 1.0f : 0.0f,
                        mswing, mamt);
            }
            // dropped items: textured mini-cubes (blocks) or extruded
            // sprites (tools/items), spinning and bobbing like the classic
            for (ItemEntity e : items) {
                float bob = (float) Math.sin(e.age * 2.4) * 0.06f;
                double ix = e.prevX + (e.x - e.prevX) * renderAlpha;
                double iy = e.prevY + (e.y - e.prevY) * renderAlpha;
                double iz = e.prevZ + (e.z - e.prevZ) * renderAlpha;
                float ispin = (float) (e.prevSpin + (e.spin - e.prevSpin) * renderAlpha);
                float br = mobBrightness(e.x, e.y, e.z, 0.3, sb);
                Matrix4f mm = new Matrix4f()
                        .translation((float) ix, (float) (iy + 0.125 + bob), (float) iz)
                        .rotateY(ispin)
                        .scale(0.25f);
                itemRenderer.drawModel(mm, e.blockId, br);
            }
            // arrows in flight / stuck in blocks
            for (ArrowEntity a : arrows) {
                float br = mobBrightness(a.x, a.y, a.z, 0.3, sb);
                double avx = a.stuck ? a.lastVX : a.vx;
                double avy = a.stuck ? a.lastVY : a.vy;
                double avz = a.stuck ? a.lastVZ : a.vz;
                float yaw = (float) Math.atan2(-avz, avx);
                float pitch = (float) Math.atan2(avy, Math.hypot(avx, avz));
                double ax = a.prevX + (a.x - a.prevX) * renderAlpha;
                double ay = a.prevY + (a.y - a.prevY) * renderAlpha;
                double az = a.prevZ + (a.z - a.prevZ) * renderAlpha;
                Matrix4f mm = new Matrix4f()
                        .translation((float) ax, (float) ay, (float) az)
                        .rotateY(yaw)
                        .rotateZ(pitch - (float) Math.PI / 4f)
                        .scale(0.45f);
                itemRenderer.drawSprite(mm, TextureAtlas.T_ARROW, br);
            }
            // XP orbs: small glowing green cubes that bob in place
            for (com.mineclone.entity.XpOrb o : orbs) {
                double ox = o.prevX + (o.x - o.prevX) * renderAlpha;
                double oy = o.prevY + (o.y - o.prevY) * renderAlpha + o.bob(renderAlpha);
                double oz = o.prevZ + (o.z - o.prevZ) * renderAlpha;
                float br = Math.max(0.75f, mobBrightness(o.x, o.y, o.z, 0.3, sb));
                Matrix4f mm = new Matrix4f()
                        .translation((float) ox, (float) (oy + 0.125), (float) oz)
                        .rotateY((float) (o.age * 2.2))
                        .scale(0.22f);
                entityRenderer.drawBox(mm, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1,
                        0.35f * br, 0.95f * br, 0.30f * br, br, 0f);
            }
        } else {
            // client: synced mobs (other players are drawn as Steve below)
            for (NetMobView v : netMobViews.values()) {
                drawMob(v.rx, v.ry, v.rz, v.yaw, v.type, null,
                        mobBrightness(v.rx, v.ry, v.rz, v.type == Mob.Type.PIG ? 0.9 : 1.8, sb),
                        0, v.limbSwing, v.limbSwingAmt);
            }
        }
        entityRenderer.end();
        mobRenderer.end();
        itemRenderer.end();

        // remote players: full classic Steve with limb animation
        for (GhostEntry g : ghosts.values()) {
            RemotePlayer rp = g.rp;
            if (rp.hasSnapshot) {
                drawRemotePlayer(pvMatrix, rp, camX, camY, camZ, sb);
            }
        }
    }

    /** Draws another player's ghost as a Steve with walk-cycle limbs. */
    private void drawRemotePlayer(Matrix4f pvMatrix, RemotePlayer rp,
                                  double camX, double camY, double camZ, float sb) {
        CharacterRenderer.Pose pose = new CharacterRenderer.Pose();
        double diff = rp.yaw - rp.bodyYaw;
        while (diff > Math.PI) diff -= Math.PI * 2;
        while (diff < -Math.PI) diff += Math.PI * 2;
        pose.bodyYaw = (float) rp.bodyYaw;
        pose.headYawOff = (float) Math.max(-1.25, Math.min(1.25, diff));
        pose.headPitch = (float) rp.pitch;
        float amt = rp.limbSwingAmount;
        float rightLeg = (float) Math.cos(rp.limbSwing) * 1.30f * amt;
        float leftLeg = (float) Math.cos(rp.limbSwing + Math.PI) * 1.30f * amt;
        float rightArm = (float) Math.cos(rp.limbSwing + Math.PI) * 0.95f * amt;
        float leftArm = (float) Math.cos(rp.limbSwing) * 0.95f * amt;
        float idle = Math.max(0f, 1f - amt * 3f);
        float sway = 0.03f + (float) Math.sin(rp.age * 0.9) * 0.022f;
        pose.rightArmX = rightArm - 0.02f * idle;
        pose.leftArmX = leftArm - 0.02f * idle;
        pose.rightArmZ = sway * idle;
        pose.leftArmZ = -sway * idle;
        pose.rightLegX = rightLeg;
        pose.leftLegX = leftLeg;
        float bright = mobBrightness(rp.x, rp.y + 0.9, rp.z, 1.8, sb);
        charRenderer.begin(pvMatrix, (float) camX, (float) camY, (float) camZ,
                fogR, fogG, fogB, fogStart, fogEnd);
        charRenderer.drawPlayer(pose, rp.x, rp.y, rp.z, bright, 0);
        charRenderer.end();
    }

    private float mobBrightness(double x, double y, double z, double h, float sb) {
        int l = world.lightLevel((int) Math.floor(x), (int) Math.floor(y + h * 0.6),
                (int) Math.floor(z), sb);
        if (System.getenv("MOB_LIGHT_DEBUG") != null) {
            System.err.printf("[moblight] x=%.1f y=%.1f z=%.1f h=%.1f -> light=%d sb=%.2f%n",
                    x, y, z, h, l, sb);
        }
        float b = l / 15f;
        b = Math.max(0.18f, b);
        return b;
    }

    /**
     * Draws a mob from stacked boxes. Every animal gets REAL LEGS that swing
     * while walking (swing = stride phase, amt = 0..1 walk intensity) -
     * pigs 4 short legs, sheep 4 tall legs, zombies 2 legs + swinging arms,
     * creepers 4 stub legs + the iconic sad face. A dying mob falls over on
     * its side; a charged creeper flashes white; a burning zombie glows.
     * m may be null for networked mobs (no fuse/death state available).
     */
    /**
     * Draws a mob from stacked TEXTURED boxes (MobRenderer): every part
     * samples painted skin tiles from the atlas - fur, wool, hides, faces
     * with eyes and snouts - so each animal reads like its Minecraft mob.
     * Every animal gets REAL LEGS that swing while walking (swing = stride
     * phase, amt = 0..1 walk intensity). A dying mob falls over on its
     * side; a charging creeper flashes white; a burning zombie glows.
     * m may be null for networked mobs (no fuse/death state available).
     */
    private void drawMob(double x, double y, double z, float yaw, Mob.Type type, Mob m,
                         float bright, float flash, float swing, float amt) {
        if (System.getenv("MOB_DEBUG") != null) { bright = 1f; flash = 0f; amt = 0.4f; }
        // babies render at just over half size, scaled around their feet
        float sc = m != null && m.baby ? 0.55f : 1f;
        Matrix4f pvm = sc == 1f ? pv
                : new Matrix4f(pv).translate((float) x, (float) y, (float) z)
                    .scale(sc).translate(-(float) x, -(float) y, -(float) z);

        // whole-entity fall-over when dying (classic death pose)
        float deathRoll = m != null ? m.deathTilt() * 1.45f : 0f;
        entityRenderer.setRoll(deathRoll);
        mobRenderer.setRoll(deathRoll);

        // flash tint: white for the creeper fuse pulse, fiery orange while a
        // zombie is burning, classic red otherwise
        if (m != null && type == Mob.Type.CREEPER && m.fuse > 0) {
            float pulse = 0.25f + 0.75f * (float) Math.abs(Math.sin(m.fuse * 14.0));
            entityRenderer.setFlashColor(1f, 1f, 1f);
            mobRenderer.setFlashColor(1f, 1f, 1f);
            flash = Math.max(flash, pulse * (m.fuse / Mob.FUSE_SECONDS));
        } else if (m != null && type == Mob.Type.ZOMBIE && m.inSunlight && !m.dying) {
            float flick = 0.25f + 0.2f * (float) Math.sin(m.age * 21.0);
            entityRenderer.setFlashColor(1.0f, 0.45f, 0.08f);
            mobRenderer.setFlashColor(1.0f, 0.45f, 0.08f);
            flash = Math.max(flash, flick);
        } else {
            entityRenderer.setFlashColor(1f, 0.15f, 0.1f);
            mobRenderer.setFlashColor(1f, 0.15f, 0.1f);
        }

        if (type == Mob.Type.PIG) {
            // body + head (painted face) + snout plate with nostrils
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.55f, 0.05f, 0.7, 0.6, 0.9,
                    all(TextureAtlas.T_MOB_PIG_BODY), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.62f, -0.55f, 0.5, 0.5, 0.45,
                    face(TextureAtlas.T_MOB_PIG_HEAD, TextureAtlas.T_MOB_PIG_FACE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.54f, -0.8f, 0.25, 0.16, 0.1,
                    face(TextureAtlas.T_MOB_PIG_BODY, TextureAtlas.T_MOB_PIG_SNOUT), bright, flash);
            // four trotters (diagonal pairs swing opposite)
            float sw = (float) Math.sin(swing) * 0.7f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.2f, 0.35f, 0.30f,
                    0.16, 0.35, 0.16, sw, all(TextureAtlas.T_MOB_PIG_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.2f, 0.35f, 0.30f,
                    0.16, 0.35, 0.16, -sw, all(TextureAtlas.T_MOB_PIG_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.2f, 0.35f, -0.28f,
                    0.16, 0.35, 0.16, -sw, all(TextureAtlas.T_MOB_PIG_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.2f, 0.35f, -0.28f,
                    0.16, 0.35, 0.16, sw, all(TextureAtlas.T_MOB_PIG_LEG), bright, flash);
        } else if (type == Mob.Type.SHEEP) {
            // woolly body, wool cap head with the tan painted face
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.62f, 0.10f, 0.7, 0.65, 0.85,
                    all(TextureAtlas.T_MOB_SHEEP_WOOL), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.92f, -0.55f, 0.42, 0.42, 0.4,
                    face(TextureAtlas.T_MOB_SHEEP_WOOL, TextureAtlas.T_MOB_SHEEP_FACE), bright, flash);
            // four taller legs with wool cuffs + hooves
            float sw = (float) Math.sin(swing) * 0.75f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.2f, 0.6f, 0.28f,
                    0.15, 0.6, 0.15, sw, all(TextureAtlas.T_MOB_SHEEP_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.2f, 0.6f, 0.28f,
                    0.15, 0.6, 0.15, -sw, all(TextureAtlas.T_MOB_SHEEP_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.2f, 0.6f, -0.30f,
                    0.15, 0.6, 0.15, -sw, all(TextureAtlas.T_MOB_SHEEP_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.2f, 0.6f, -0.30f,
                    0.15, 0.6, 0.15, sw, all(TextureAtlas.T_MOB_SHEEP_LEG), bright, flash);
        } else if (type == Mob.Type.CREEPER) {
            // four stub legs (diagonal pairs swing opposite)
            float sw = (float) Math.sin(swing) * 0.55f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.15f, 0.42f, 0.13f,
                    0.22, 0.42, 0.22, sw, all(TextureAtlas.T_MOB_CREEPER), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.15f, 0.42f, 0.13f,
                    0.22, 0.42, 0.22, -sw, all(TextureAtlas.T_MOB_CREEPER), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.15f, 0.42f, -0.13f,
                    0.22, 0.42, 0.22, -sw, all(TextureAtlas.T_MOB_CREEPER), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.15f, 0.42f, -0.13f,
                    0.22, 0.42, 0.22, sw, all(TextureAtlas.T_MOB_CREEPER), bright, flash);
            // tall body + head with the iconic painted face
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.80f, 0, 0.46, 0.76, 0.30,
                    all(TextureAtlas.T_MOB_CREEPER), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.42f, 0, 0.5, 0.5, 0.5,
                    face(TextureAtlas.T_MOB_CREEPER, TextureAtlas.T_MOB_CREEPER_FACE), bright, flash);
        } else if (type == Mob.Type.COW) {
            // dark hide with painted white patches
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.72f, 0.08f, 0.72, 0.62, 1.0,
                    all(TextureAtlas.T_MOB_COW_HIDE), bright, flash);
            // white back patch (solid color accent, like the classic hide)
            entityRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.05f, 0.2f, 0.5, 0.06, 0.6,
                    0.88f, 0.86f, 0.82f, bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.02f, -0.62f, 0.45, 0.42, 0.4,
                    face(TextureAtlas.T_MOB_COW_HEAD, TextureAtlas.T_MOB_COW_FACE), bright, flash);
            float sw = (float) Math.sin(swing) * 0.7f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.22f, 0.42f, 0.32f,
                    0.18, 0.42, 0.18, sw, all(TextureAtlas.T_MOB_COW_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.22f, 0.42f, 0.32f,
                    0.18, 0.42, 0.18, -sw, all(TextureAtlas.T_MOB_COW_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.22f, 0.42f, -0.30f,
                    0.18, 0.42, 0.18, -sw, all(TextureAtlas.T_MOB_COW_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.22f, 0.42f, -0.30f,
                    0.18, 0.42, 0.18, sw, all(TextureAtlas.T_MOB_COW_LEG), bright, flash);
        } else if (type == Mob.Type.CHICKEN) {
            // feathered body + wings + head with beak and comb
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.42f, 0.02f, 0.4, 0.42, 0.52,
                    all(TextureAtlas.T_MOB_CHICK_BODY), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, -0.23f, 0.44f, 0.02f, 0.07, 0.30, 0.40,
                    all(TextureAtlas.T_MOB_CHICK_WING), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0.23f, 0.44f, 0.02f, 0.07, 0.30, 0.40,
                    all(TextureAtlas.T_MOB_CHICK_WING), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.66f, -0.24f, 0.24, 0.32, 0.24,
                    face(TextureAtlas.T_MOB_CHICK_BODY, TextureAtlas.T_MOB_CHICK_FACE), bright, flash);
            entityRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.84f, -0.24f, 0.1, 0.1, 0.18,
                    0.85f, 0.15f, 0.12f, bright, flash);   // red comb
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.60f, -0.42f, 0.12, 0.1, 0.14,
                    all(TextureAtlas.T_MOB_CHICK_BEAK), bright, flash);
            float sw = (float) Math.sin(swing) * 0.6f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.09f, 0.22f, 0.02f,
                    0.06, 0.22, 0.06, sw, all(TextureAtlas.T_MOB_CHICK_LEG), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.09f, 0.22f, 0.02f,
                    0.06, 0.22, 0.06, -sw, all(TextureAtlas.T_MOB_CHICK_LEG), bright, flash);
        } else if (type == Mob.Type.SKELETON) {
            // bone limbs + ribcage body + skull
            float sw = (float) Math.sin(swing) * 0.8f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.11f, 0.75f, 0f,
                    0.13, 0.75, 0.13, sw, all(TextureAtlas.T_MOB_BONE), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.11f, 0.75f, 0f,
                    0.13, 0.75, 0.13, -sw, all(TextureAtlas.T_MOB_BONE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.1f, 0, 0.4, 0.7, 0.22,
                    all(TextureAtlas.T_MOB_RIBS), bright, flash);
            // arms held forward, holding the bow
            float armSw = (float) Math.sin(swing + Math.PI) * 0.12f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.27f, 1.42f, -0.06f,
                    0.11, 0.5, 0.11, 1.35f + armSw, all(TextureAtlas.T_MOB_BONE), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.27f, 1.42f, -0.06f,
                    0.11, 0.5, 0.11, 1.55f - armSw, all(TextureAtlas.T_MOB_BONE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.62f, 0, 0.46, 0.46, 0.46,
                    face(TextureAtlas.T_MOB_SKULL_HEAD, TextureAtlas.T_MOB_SKULL_FACE), bright, flash);
        } else if (type == Mob.Type.SPIDER) {
            // furry abdomen + head with glowing painted red eyes
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.5f, 0.32f, 0.8, 0.55, 0.7,
                    all(TextureAtlas.T_MOB_SPIDER_FUR), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.52f, -0.35f, 0.5, 0.48, 0.42,
                    face(TextureAtlas.T_MOB_SPIDER_HEAD, TextureAtlas.T_MOB_SPIDER_FACE), bright, flash);
            // eight legs, alternating stride
            float sw = (float) Math.sin(swing) * 0.55f * amt;
            for (int i = 0; i < 4; i++) {
                float zoff = -0.28f + i * 0.19f;
                float a = (i % 2 == 0) ? sw : -sw;
                mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.48f, 0.42f, zoff,
                        0.09, 0.45, 0.09, a + 0.5f, all(TextureAtlas.T_MOB_SPIDER_FUR), bright, flash);
                mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.48f, 0.42f, zoff,
                        0.09, 0.45, 0.09, -a - 0.5f, all(TextureAtlas.T_MOB_SPIDER_FUR), bright, flash);
            }
        } else if (type == Mob.Type.WOLF) {
            // grey fur body + head, dark muzzle, tail and paws
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.5f, 0.08f, 0.45, 0.42, 0.75,
                    all(TextureAtlas.T_MOB_WOLF_FUR), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.62f, -0.5f, 0.4, 0.38, 0.38,
                    face(TextureAtlas.T_MOB_WOLF_FUR, TextureAtlas.T_MOB_WOLF_FACE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.54f, -0.82f, 0.2, 0.18, 0.25,
                    all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
            // tail
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.6f, 0.55f, 0.13, 0.13, 0.3,
                    all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
            if (m != null && m.tamed) {
                entityRenderer.drawBox(pvm, x, y, z, yaw, 0, 0.58f, -0.32f, 0.36, 0.12, 0.12,
                        0.85f, 0.10f, 0.10f, bright, flash);   // red collar
            }
            float sw = (float) Math.sin(swing) * 0.65f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.16f, 0.32f, 0.26f,
                    0.13, 0.32, 0.13, sw, all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.16f, 0.32f, 0.26f,
                    0.13, 0.32, 0.13, -sw, all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.16f, 0.32f, -0.24f,
                    0.13, 0.32, 0.13, -sw, all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.16f, 0.32f, -0.24f,
                    0.13, 0.32, 0.13, sw, all(TextureAtlas.T_MOB_WOLF_DARK), bright, flash);
        } else if (type == Mob.Type.VILLAGER) {
            // brown robe with crossed arms + big-nosed painted face
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.0f, 0, 0.55, 1.0, 0.36,
                    all(TextureAtlas.T_MOB_VILLAGER_ROBE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.28f, -0.22f, 0.5, 0.18, 0.18,
                    all(TextureAtlas.T_MOB_VILLAGER_ROBE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.72f, 0, 0.5, 0.5, 0.5,
                    face(TextureAtlas.T_MOB_VILLAGER_SKIN, TextureAtlas.T_MOB_VILLAGER_FACE), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.64f, -0.28f, 0.1, 0.18, 0.1,
                    all(TextureAtlas.T_MOB_VILLAGER_SKIN), bright, flash);  // nose
        } else {
            // zombie: green skin, torn teal shirt, indigo pants, arms out
            float sw = (float) Math.sin(swing) * 0.8f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.14f, 0.75f, 0f,
                    0.24, 0.75, 0.24, sw, all(TextureAtlas.T_MOB_ZOMBIE_PANTS), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.14f, 0.75f, 0f,
                    0.24, 0.75, 0.24, -sw, all(TextureAtlas.T_MOB_ZOMBIE_PANTS), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.1f, 0, 0.52, 0.72, 0.3,
                    all(TextureAtlas.T_MOB_ZOMBIE_SHIRT), bright, flash);
            float armSw = (float) Math.sin(swing + Math.PI) * 0.25f * amt;
            mobRenderer.drawLimb(pvm, x, y, z, yaw, -0.34f, 1.45f, -0.05f,
                    0.16, 0.5, 0.16, 1.45f + armSw, all(TextureAtlas.T_MOB_ZOMBIE_ARM), bright, flash);
            mobRenderer.drawLimb(pvm, x, y, z, yaw, 0.34f, 1.45f, -0.05f,
                    0.16, 0.5, 0.16, 1.45f - armSw, all(TextureAtlas.T_MOB_ZOMBIE_ARM), bright, flash);
            mobRenderer.drawBox(pvm, x, y, z, yaw, 0, 1.75f, 0, 0.5, 0.5, 0.5,
                    face(TextureAtlas.T_MOB_ZOMBIE_HEAD, TextureAtlas.T_MOB_ZOMBIE_FACE), bright, flash);
        }
        entityRenderer.setRoll(0f);
        entityRenderer.setFlashColor(1f, 0.15f, 0.1f);
        mobRenderer.setRoll(0f);
        mobRenderer.setFlashColor(1f, 0.15f, 0.1f);
    }

    /** All six faces of a mob part sample the same skin tile. */
    private static int[] all(int tile) {
        return new int[] {tile, tile, tile, tile, tile, tile};
    }

    /** Mob part whose FRONT face (-Z) shows a painted face tile. */
    private static int[] face(int side, int front) {
        return new int[] {side, side, side, side, front, side};
    }

    /** Logical voice name of a mob type (null = the mob stays silent,
     *  like the classic creeper). */
    private static String mobVoiceName(Mob.Type t) {
        return switch (t) {
            case PIG -> "pig";
            case ZOMBIE -> "zombie";
            case SHEEP -> "sheep";
            case COW -> "cow";
            case CHICKEN -> "chicken";
            case SKELETON -> "skeleton";
            case SPIDER -> "spider";
            case WOLF -> "wolf";
            case VILLAGER -> "villager";
            case CREEPER -> null;
        };
    }

    /** Plays the sound events a mob raised this tick (hurt / death) as 3D
     *  positional audio, then clears the flags. E6: the random idle-voice
     *  event is gone - mobs no longer mutter out of nowhere. */
    private void playMobSounds(Mob m) {
        String v = mobVoiceName(m.type);
        if (m.justHurt) {
            m.justHurt = false;
            if (v != null) sound.play3D(SoundManager.Channel.PLAYERS,
                    "hurt_" + v, 0.9f, m.x, m.y, m.z);
        }
        if (m.justDied) {
            m.justDied = false;
            sound.play3D(SoundManager.Channel.PLAYERS,
                    m.deathSoundName, 0.95f, m.x, m.y, m.z);   // per-mob vanilla death
        }
    }

    /** Interpolates an angle along the short arc (for smooth mob turning). */
    private static float angleMix(float a0, float a1, float t) {
        float d = a1 - a0;
        while (d > (float) Math.PI) d -= (float) Math.PI * 2;
        while (d < -(float) Math.PI) d += (float) Math.PI * 2;
        return a0 + d * t;
    }

    private static final float[][] BLOCK_COLORS = buildBlockColors();

    private static float[][] buildBlockColors() {
        float[][] c = new float[Block.COUNT][];
        c[Block.AIR]          = new float[] {0.1f, 0.1f, 0.1f};
        c[Block.GRASS]        = new float[] {0.44f, 0.64f, 0.25f};
        c[Block.DIRT]         = new float[] {0.53f, 0.38f, 0.27f};
        c[Block.STONE]        = new float[] {0.50f, 0.50f, 0.51f};
        c[Block.COBBLE]       = new float[] {0.45f, 0.45f, 0.46f};
        c[Block.SAND]         = new float[] {0.86f, 0.80f, 0.62f};
        c[Block.LOG]          = new float[] {0.42f, 0.33f, 0.20f};
        c[Block.LEAVES]       = new float[] {0.22f, 0.45f, 0.16f};
        c[Block.PLANKS]       = new float[] {0.68f, 0.54f, 0.33f};
        c[Block.GLASS]        = new float[] {0.78f, 0.88f, 0.94f};
        c[Block.WATER]        = new float[] {0.20f, 0.36f, 0.72f};
        c[Block.BRICK]        = new float[] {0.62f, 0.31f, 0.24f};
        c[Block.BEDROCK]      = new float[] {0.26f, 0.26f, 0.27f};
        c[Block.COAL_ORE]     = new float[] {0.32f, 0.32f, 0.34f};
        c[Block.IRON_ORE]     = new float[] {0.78f, 0.62f, 0.48f};
        c[Block.GLOWSTONE]    = new float[] {1.00f, 0.90f, 0.55f};
        c[Block.TORCH]        = new float[] {0.98f, 0.80f, 0.30f};
        c[Block.FLOWER]       = new float[] {0.85f, 0.20f, 0.15f};
        c[Block.TALL_GRASS]   = new float[] {0.32f, 0.56f, 0.22f};
        c[Block.SNOW]         = new float[] {0.93f, 0.95f, 0.98f};
        c[Block.STONE_BRICKS] = new float[] {0.57f, 0.57f, 0.59f};
        c[Block.CRAFT_TABLE]  = new float[] {0.62f, 0.48f, 0.29f};
        c[Block.GRAVEL]       = new float[] {0.42f, 0.40f, 0.39f};
        c[Block.LEVER_OFF]    = new float[] {0.55f, 0.45f, 0.30f};
        c[Block.LEVER_ON]     = new float[] {0.55f, 0.45f, 0.30f};
        c[Block.WIRE_OFF]     = new float[] {0.40f, 0.03f, 0.03f};
        c[Block.WIRE_ON]      = new float[] {0.95f, 0.14f, 0.10f};
        c[Block.LAMP_OFF]     = new float[] {0.40f, 0.33f, 0.24f};
        c[Block.LAMP_ON]      = new float[] {1.00f, 0.90f, 0.62f};
        c[Block.APPLE]        = new float[] {0.85f, 0.20f, 0.15f};
        c[Block.BREAD]        = new float[] {0.76f, 0.55f, 0.30f};
        c[Block.CACTUS]       = new float[] {0.20f, 0.50f, 0.18f};
        c[Block.SANDSTONE]    = new float[] {0.85f, 0.78f, 0.62f};
        c[Block.CHEST]        = new float[] {0.55f, 0.40f, 0.22f};
        c[Block.FURNACE_LIT]  = new float[] {0.45f, 0.45f, 0.46f};
        c[Block.FARMLAND]     = new float[] {0.38f, 0.27f, 0.17f};
        c[Block.WHEAT_CROP0]  = new float[] {0.35f, 0.65f, 0.28f};
        c[Block.WHEAT_CROP1]  = new float[] {0.42f, 0.68f, 0.27f};
        c[Block.WHEAT_CROP2]  = new float[] {0.62f, 0.70f, 0.28f};
        c[Block.WHEAT_CROP3]  = new float[] {0.84f, 0.73f, 0.34f};
        c[Block.LADDER]       = new float[] {0.62f, 0.47f, 0.28f};
        c[Block.DOOR_LOWER_N] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_LOWER_S] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_LOWER_W] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_LOWER_E] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_UPPER_N] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_UPPER_S] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_UPPER_W] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.DOOR_UPPER_E] = new float[] {0.63f, 0.47f, 0.26f};
        c[Block.BED_HEAD]     = new float[] {0.70f, 0.17f, 0.19f};
        c[Block.BED_FOOT]     = new float[] {0.70f, 0.17f, 0.19f};
        c[Block.SLAB_STONE]   = new float[] {0.50f, 0.50f, 0.51f};
        c[Block.SLAB_PLANKS]  = new float[] {0.68f, 0.54f, 0.33f};
        for (int id = 0; id < Block.COUNT; id++) {
            if (c[id] == null) {
                if (Block.isLava((byte) id)) c[id] = new float[] {0.95f, 0.45f, 0.10f};
                else if (Block.isWater((byte) id)) c[id] = new float[] {0.20f, 0.36f, 0.72f};
                else if (Block.by((byte) id) != null) c[id] = new float[] {0.5f, 0.5f, 0.5f};
            }
        }
        return c;
    }

    private static float[] blockColor(byte id) {
        int u = id & 0xFF;
        float[] c = u < BLOCK_COLORS.length ? BLOCK_COLORS[u] : null;
        return c != null ? c : BLOCK_COLORS[0];
    }

    private void computeSkyState() {
        double t = (dayTime / Config.DAY_LENGTH) % 1.0;
        if (t < 0) t += 1.0;
        double angle = t * Math.PI * 2.0;
        double sy = Math.sin(angle);
        double sx = Math.cos(angle);
        float len = (float) Math.sqrt(sx * sx + sy * sy + 0.28 * 0.28);
        sunX = (float) (sx / len);
        sunY = (float) (sy / len);
        sunZ = 0.28f / len;

        light = clamp01((float) ((sy + 0.12) * 2.2));
        night = 1.0f - light;
        // weather dims sky light (rain overcast / thunderstorm)
        light *= weather.skyFactor();
        skyBright = Config.SKY_BRIGHT_NIGHT + light * (1.0f - Config.SKY_BRIGHT_NIGHT);

        zenR = lerp(0.010f, 0.34f, light);
        zenG = lerp(0.015f, 0.56f, light);
        zenB = lerp(0.045f, 0.94f, light);
        horR = lerp(0.045f, 0.70f, light);
        horG = lerp(0.065f, 0.84f, light);
        horB = lerp(0.115f, 0.97f, light);

        float sunset = clamp01(1.0f - Math.abs((float) sy) * 3.4f);
        horR = lerp(horR, 1.00f, sunset * 0.80f);
        horG = lerp(horG, 0.42f, sunset * 0.75f);
        horB = lerp(horB, 0.18f, sunset * 0.70f);

        // rain haze: grayer fog, pulled in closer
        float wet = weather.wetness;
        if (wet > 0.01f) {
            float gray = 0.52f + 0.13f * light;
            fogWet(gray, gray, gray * 1.05f, wet);
        }

        fogR = lerp(horR * 0.96f, fogWetR, Math.min(1f, wet));
        fogG = lerp(horG * 0.96f, fogWetG, Math.min(1f, wet));
        fogB = lerp(horB * 0.96f, fogWetB, Math.min(1f, wet));
        fogEnd = Math.max(40f, (rd() - 0.6f) * Chunk.SIZE);
        fogStart = fogEnd * lerp(0.55f, 0.30f, Math.min(1f, wet));
    }

    private float fogWetR, fogWetG, fogWetB;

    private void fogWet(float r, float g, float b, float w) {
        fogWetR = r; fogWetG = g; fogWetB = b;
    }

    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private void toast(String msg) {
        toasts.add(new Toast(msg, System.currentTimeMillis() + 2400));
    }

    // ---- HUD -----------------------------------------------------------------

    // Classic 9x8 heart / hunger sprites ('.' transparent, letters = palette)
    private static final String[] HEART_FULL = {
        ".kk.kk..",
        "khrkrrk.",
        "khrrrrk.",
        "krrrrrk.",
        ".krrrk..",
        "..krk...",
        "...k....",
        "........"
    };
    private static final String[] HEART_EMPTY = {
        ".kk.kk..",
        "kOOOOk..",
        "kOOOOk..",
        "kOOOOk..",
        ".kOOOk..",
        "..kOk...",
        "...k....",
        "........"
    };
    private static final String[] FOOD_FULL = {
        "....kk..",
        "...kmmk.",
        "..kmmmk.",
        "..kmmk..",
        ".bkmmk..",
        "bkbkk...",
        "bbk.....",
        "........"
    };
    private static final String[] FOOD_EMPTY = {
        "....kk..",
        "...kOOk.",
        "..kOOOk.",
        "..kOOk..",
        ".kkOOk..",
        "Okkk....",
        "OOk.....",
        "........"
    };

    // Air bubbles (9x8, right-aligned above the food bar while underwater)
    private static final String[] BUBBLE_FULL = {
        ".kkkk....",
        "kBBBBBk..",
        "kBWBBBk..",
        "kBBBBBk..",
        "kBBBBBk..",
        ".kBBBk...",
        "..kkk....",
        "........."
    };
    // Armor bar sprites (9x8)
    private static final String[] ARMOR_FULL = {
        ".kkkkk...",
        "kwwwwwk..",
        "kwwwwwk..",
        "kwwwwwk..",
        "kwwwwwk..",
        ".kkkkk...",
        ".........",
        "........."
    };
    private static final String[] ARMOR_EMPTY = {
        ".kkkkk...",
        "koOOOok..",
        "kOOOOOk..",
        "kOOOOOk..",
        "kOOOOOk..",
        ".kkkkk...",
        ".........",
        "........."
    };

    private static final String[] BUBBLE_POP = {
        ".k.k.k...",
        ".........",
        ".k...k...",
        ".........",
        ".k...k...",
        ".........",
        ".k...k...",
        "........."
    };

    // ---- Vanilla GUI sprites (loaded once, cached in SpriteTexture) ----------
    private SpriteTexture sHeartFull, sHeartHalf, sHeartEmpty, sFoodFull, sFoodHalf,
            sFoodEmpty, sArmorFull, sArmorHalf, sArmorEmpty, sBubble, sBubblePop,
            sHotbar, sHotbarSel, sCrosshair, sXpBg, sXpFill, sTitle, sPanelInv,
            sPanelCraft, sPanelFurnace, sPanelChest;

    /** Loads the vanilla HUD + menu + container sprites from the asset pack
     *  (must run after GL init). Missing sprites fall back to procedural. */
    private void initGuiSprites() {
        sHeartFull    = SpriteTexture.get("/assets/gui/heart_full.png");
        sHeartHalf    = SpriteTexture.get("/assets/gui/heart_half.png");
        sHeartEmpty   = SpriteTexture.get("/assets/gui/heart_container.png");
        sFoodFull     = SpriteTexture.get("/assets/gui/food_full.png");
        sFoodHalf     = SpriteTexture.get("/assets/gui/food_half.png");
        sFoodEmpty    = SpriteTexture.get("/assets/gui/food_empty.png");
        sArmorFull    = SpriteTexture.get("/assets/gui/armor_full.png");
        sArmorHalf    = SpriteTexture.get("/assets/gui/armor_half.png");
        sArmorEmpty   = SpriteTexture.get("/assets/gui/armor_empty.png");
        sBubble       = SpriteTexture.get("/assets/gui/air.png");
        sBubblePop    = SpriteTexture.get("/assets/gui/air_bursting.png");
        sHotbar       = SpriteTexture.get("/assets/gui/hotbar.png");
        sHotbarSel    = SpriteTexture.get("/assets/gui/hotbar_selection.png");
        sCrosshair    = SpriteTexture.get("/assets/gui/crosshair.png");
        sXpBg         = SpriteTexture.get("/assets/gui/xp_background.png");
        sXpFill       = SpriteTexture.get("/assets/gui/xp_progress.png");
        sTitle        = SpriteTexture.get("/assets/gui/title_logo.png");
        sPanelInv     = SpriteTexture.get("/assets/gui/panel_inventory.png");
        sPanelCraft   = SpriteTexture.get("/assets/gui/panel_crafting.png");
        sPanelFurnace = SpriteTexture.get("/assets/gui/panel_furnace.png");
        sPanelChest   = SpriteTexture.get("/assets/gui/panel_chest.png");
        buildChestPanel();
    }

    /** GL id of the runtime-composited 176x166 chest panel (0 = unavailable). */
    private int chestPanelTex = 0;

    /**
     * Composites the clean chest panel ONCE at init: panel_chest.png is
     * painted for the 6-row large chest (176x222), but a game chest has 27
     * slots - so texture rows 0..69 (title + painted chest rows 1-3) and
     * rows 126..221 (inventory block + bottom border) are baked into a
     * single 176x166 texture. The chest screen then blits exactly one quad
     * (no per-frame 2-slice math, no seam risk). The painted storage cells
     * land at rows 83/101/119/141 (CHEST_SLICE_* constants), matching
     * {@link #containerSlotLayout}. On any failure chestPanelTex stays 0
     * and the screen falls back to the classic two drawSpriteUV slices.
     */
    private void buildChestPanel() {
        try {
            int[] wh = new int[2];
            java.nio.ByteBuffer src =
                    SpriteTexture.loadPixels("/assets/gui/panel_chest.png", wh);
            if (src == null || wh[0] < PANEL_W || wh[1] < 222) return;
            final int pw = (int) PANEL_W, ph = 166, top = CHEST_SLICE_TOP,
                    resume = CHEST_SLICE_RESUME;
            java.nio.ByteBuffer dst = MemoryUtil.memAlloc(pw * ph * 4);
            java.nio.ByteBuffer row = MemoryUtil.memAlloc(pw * 4);
            for (int r = 0; r < ph; r++) {
                int srcRow = r < top ? r : resume + (r - top);
                row.clear();
                for (int x = 0; x < pw; x++) {
                    int i = (srcRow * wh[0] + x) * 4;
                    row.put(src.get(i)).put(src.get(i + 1))
                       .put(src.get(i + 2)).put(src.get(i + 3));
                }
                row.flip();
                dst.put(row);
            }
            dst.flip();
            int tex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, pw, ph, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, dst);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                    GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER,
                    GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S,
                    org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T,
                    org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            MemoryUtil.memFree(dst);
            MemoryUtil.memFree(src);
            chestPanelTex = tex;
        } catch (Throwable t) {
            System.out.println("[ui] chest panel composite failed: " + t);
            chestPanelTex = 0;
        }
    }

    /** Draws a vanilla container panel texture over the panel rect with a
     *  procedural fallback when the sprite is unavailable. The container
     *  textures are 256x256 atlases whose panel content lives in the
     *  top-left 176 x srcH region, so the draw samples that sub-rect. */
    private void drawPanelTex(SpriteTexture tex, float px, float py, float pw, float ph,
                              float srcH) {
        ui.flush();
        if (tex != null) {
            ui.drawSpriteUV(tex, px, py, pw, ph,
                    0f, 0f, pw / 256f, srcH / 256f, 1f);
        } else {
            drawPanel(px, py, pw, ph);
        }
    }

    private void drawHud(int w, int h) {
        boolean generating = world.hasPendingGen(
                Math.floorDiv((int) Math.floor(player.x), Chunk.SIZE),
                Math.floorDiv((int) Math.floor(player.z), Chunk.SIZE),
                rd());

        // Underwater tint + animated murk (dive visuals layered over the fog)
        int eyeBlock = world.getBlock((int) Math.floor(player.eyeX()),
                (int) Math.floor(player.eyeY()), (int) Math.floor(player.eyeZ()));
        if (Block.isWater(eyeBlock)) {
            ui.quad(0, 0, w, h, 0.10f, 0.28f, 0.55f, 0.30f + 0.10f * uwF);
            ui.flush();
            // wobbling translucent layers: the classic "everything blurs"
            // feel without a post-processing pass
            float wob = (float) Math.sin(simSeconds * 1.6) * 6f;
            float wob2 = (float) Math.cos(simSeconds * 1.1) * 5f;
            ui.quad(0, wob - 8f, w, h + 16f, 0.16f, 0.38f, 0.62f, 0.10f * uwF);
            ui.quad(0, wob2 - 4f, w, h + 8f, 0.07f, 0.22f, 0.44f, 0.12f * uwF);
            ui.flush();
            // light caustics: soft bright bands drifting across the view
            for (int i = 0; i < 6; i++) {
                float ph = (float) (simSeconds * 30.0 + i * 71.0);
                float y = ((ph % (h + 80f)) + (h + 80f)) % (h + 80f) - 40f;
                float bandH = 14f + 8f * (float) Math.sin(simSeconds * 1.9 + i * 2.1);
                ui.quad(0, y, w, bandH, 0.72f, 0.88f, 1f, 0.05f * uwF);
            }
            ui.flush();
        }
        // Lava tint when the eye is inside lava (spec section 5)
        if (Block.isLava(eyeBlock)) {
            ui.quad(0, 0, w, h, 0.80f, 0.25f, 0.05f, 0.62f);
            ui.flush();
        } else if (burnTime > 0) {
            // burning: flickering orange edge wash
            float flicker = 0.14f + 0.06f * (float) Math.sin(simSeconds * 9.0);
            ui.quad(0, 0, w, h, 0.85f, 0.30f, 0.04f, flicker + lavaFlash * 0.4f);
            ui.flush();
        }

        // Damage flash
        if (hurtFlash > 0) {
            ui.quad(0, 0, w, h, 0.75f, 0.05f, 0.05f, Math.min(0.45f, hurtFlash));
            ui.flush();
        }

        // Suffocation view: when the eye is inside an opaque solid block the
        // world would render see-through (backfaces are culled = x-ray).
        // Classic Minecraft just blacks the screen out - do the same.
        if (Block.by((byte) eyeBlock).opaque) {
            ui.quad(0, 0, w, h, 0f, 0f, 0f, 0.88f);
            ui.flush();
        }

        // Classic crosshair sprite (invert blend, vanilla 15x15), centered.
        if (mode == Mode.PLAY || mode == Mode.CHAT) {
            ui.setInvert(true);
            ui.flush();
            float cx = (float) Math.floor(w / 2f);
            float cy = (float) Math.floor(h / 2f);
            if (sCrosshair != null) {
                ui.drawSprite(sCrosshair, cx - 7, cy - 7, 15, 15, 1f);
            } else {
                ui.quad(cx, cy - 7, 1, 15, 1, 1, 1, 1);
                ui.quad(cx - 7, cy, 15, 1, 1, 1, 1, 1);
            }
            ui.flush();
            ui.setInvert(false);
        }

        switch (mode) {
            case INV -> { drawInventoryScreen(w, h); return; }
            case COMPUTER -> { drawComputerScreen(w, h); return; }
            case DEAD -> {
                ui.quad(0, 0, w, h, 0.55f, 0.02f, 0.02f, 0.55f);
                ui.flush();
                ui.textCentered(h / 2f - 34, "You Died!", 3.0f, 0, 0, 0, 0.7f);
                ui.textCentered(h / 2f - 35, "You Died!", 3.0f, 1, 1, 1, 0.95f);
                ui.flush();
                menuHits.clear();
                nextMenuId = 1;
                float bw = 200, bh = 20;
                menuButton(ui, (w - bw) / 2f, h / 2f + 4, bw, bh, "Respawn", true); // 1
                menuButton(ui, (w - bw) / 2f, h / 2f + 30, bw, bh, "Title Screen", true); // 2
                ui.textCentered(h / 2f + 58, "Press R to respawn", 1.0f, 0.85f, 0.85f, 0.85f, 0.8f);
                ui.flush();
                return;
            }
            default -> { }
        }

        // ---- Classic hotbar: vanilla 182 x 22 sprite, flush against the bottom
        float hbW = 182, hbH = 22;
        float x0 = (w - hbW) / 2f;
        float y0 = h - hbH;

        ui.flush();
        if (sHotbar != null) {
            ui.drawSprite(sHotbar, x0, y0, hbW, hbH, 1f);
        } else {
            ui.quad(x0 - 1, y0 - 1, hbW + 2, hbH + 2, 0, 0, 0, 0.55f);   // outer border
            ui.quad(x0, y0, hbW, hbH, 0.145f, 0.145f, 0.145f, 0.72f);    // body
            for (int i = 0; i < 9; i++) {
                float sx = x0 + 1 + i * 20;
                ui.quad(sx, y0 + 1, 20, 20, 0.30f, 0.30f, 0.30f, 0.55f); // slot inset
                ui.quad(sx, y0 + 1, 20, 1, 0, 0, 0, 0.55f);
                ui.quad(sx, y0 + 1, 1, 20, 0, 0, 0, 0.55f);
                ui.quad(sx, y0 + 20, 20, 1, 0.55f, 0.55f, 0.55f, 0.5f);
                ui.quad(sx + 19, y0 + 1, 1, 20, 0.55f, 0.55f, 0.55f, 0.5f);
            }
        }
        ui.flush();

        // items + counts
        for (int i = 0; i < 9; i++) {
            float sx = x0 + 1 + i * 20;
            ItemStack s = inv.hotbar(i);
            if (!s.isEmpty()) {
                drawItemIcon(sx + 2, y0 + 2, 16, s.id);
                drawDurabilityBar(sx + 4, y0 + 18, 13, s);
                String cnt = String.valueOf(s.count);
                float tw = ui.textWidth(cnt, 1.0f);
                ui.text(sx + 17 - tw, y0 + 11, cnt, 1.0f, 0, 0, 0, 0.9f);
                ui.text(sx + 18 - tw, y0 + 10, cnt, 1.0f, 1, 1, 1, 0.95f);
            }
        }
        ui.flushTex();
        ui.flush();

        // selected slot: vanilla selection sprite (24 x 23 frame)
        float selX = x0 + 1 + inv.selected * 20;
        if (sHotbarSel != null) {
            ui.flush();
            ui.drawSprite(sHotbarSel, selX - 2, y0 - 1, 24, 23, 1f);
            ui.flush();
        } else {
            frame(selX - 2, y0 - 2, 24, 24, 1, 1, 1, 1, 0.95f);
            frame(selX - 1, y0 - 1, 22, 22, 1, 0.1f, 0.1f, 0.1f, 0.55f);
            ui.flush();
        }

        // ---- Experience bar (vanilla sprites, directly above the hotbar) ----
        float xpY = y0 - 7;
        if (sXpBg != null) {
            ui.flush();
            ui.drawSprite(sXpBg, x0, xpY, hbW, 5, 1f);
            if (vitals.level > 0 || vitals.xp > 0) {
                float frac = Math.max(0f, Math.min(1f, (float) vitals.xp / vitals.xpToNext));
                if (sXpFill != null) {
                    ui.drawSpriteUV(sXpFill, x0, xpY, hbW * frac, 5, 0, 0, frac, 1, 1f);
                } else {
                    ui.quad(x0 + 1, xpY + 1, (hbW - 2) * frac, 3, 0.35f, 0.85f, 0.20f, 0.95f);
                }
            }
            ui.flush();
        } else {
            ui.quad(x0, xpY, hbW, 5, 0.10f, 0.10f, 0.10f, 0.85f);
            ui.quad(x0, xpY, hbW, 1, 0, 0, 0, 0.7f);
            ui.quad(x0, xpY + 4, hbW, 1, 0.4f, 0.4f, 0.4f, 0.5f);
            if (vitals.level > 0 || vitals.xp > 0) {
                float frac = Math.max(0f, Math.min(1f, (float) vitals.xp / vitals.xpToNext));
                ui.quad(x0 + 1, xpY + 1, (hbW - 2) * frac, 3, 0.35f, 0.85f, 0.20f, 0.95f);
            }
            ui.flush();
        }
        if (vitals.level > 0) {
            String lvl = String.valueOf(vitals.level);
            float tw = ui.textWidth(lvl, 1.0f);
            float lx = x0 + hbW / 2f - tw / 2f;
            ui.text(lx + 1, xpY - 7 + 1, lvl, 1.0f, 0, 0, 0, 0.9f);
            ui.text(lx, xpY - 7, lvl, 1.0f, 0.55f, 1f, 0.35f, 1);
            ui.flush();
        }

        // ---- Armor bar (vanilla sprites, only when wearing armor) ----
        int pts = Math.min(20, armorPoints());
        if (gameMode == GameMode.SURVIVAL && pts > 0) {
            float statY = xpY - 10;
            float ay = statY - 10;
            ui.flush();
            for (int i = 0; i < 10; i++) {
                float ax = x0 + i * 8;
                int v = pts - i * 2;
                if (sArmorEmpty != null) ui.drawSprite(sArmorEmpty, ax, ay, 9, 9, 1f);
                else ui.sprite(ax, ay, ARMOR_EMPTY, 1);
                if (v >= 2) {
                    if (sArmorFull != null) ui.drawSprite(sArmorFull, ax, ay, 9, 9, 1f);
                    else ui.sprite(ax, ay, ARMOR_FULL, 1);
                } else if (v == 1) {
                    if (sArmorHalf != null) ui.drawSprite(sArmorHalf, ax, ay, 9, 9, 1f);
                    else ui.sprite(ax, ay, ARMOR_FULL, 1, 4);
                }
            }
            ui.flush();
        }

        // ---- Hearts (left) and hunger (right), vanilla sprites ----
        if (gameMode == GameMode.SURVIVAL) {
            float statY = xpY - 10;
            ui.flush();
            for (int i = 0; i < 10; i++) {
                float hx = x0 + i * 8;
                int v = vitals.hp - i * 2;                 // 2 hp per heart
                if (sHeartEmpty != null) ui.drawSprite(sHeartEmpty, hx, statY, 9, 9, 1f);
                else ui.sprite(hx, statY, HEART_EMPTY, 1);
                if (v >= 2) {
                    if (sHeartFull != null) ui.drawSprite(sHeartFull, hx, statY, 9, 9, 1f);
                    else ui.sprite(hx, statY, HEART_FULL, 1);
                } else if (v == 1) {
                    if (sHeartHalf != null) ui.drawSprite(sHeartHalf, hx, statY, 9, 9, 1f);
                    else ui.sprite(hx, statY, HEART_FULL, 1, 4);  // left half only
                }
            }
            for (int i = 0; i < 10; i++) {
                float hx = x0 + hbW - 8 - i * 8;           // fills right-to-left
                int v = vitals.hunger - i * 2;
                if (sFoodEmpty != null) ui.drawSprite(sFoodEmpty, hx, statY, 9, 9, 1f);
                else ui.sprite(hx, statY, FOOD_EMPTY, 1);
                if (v >= 2) {
                    if (sFoodFull != null) ui.drawSprite(sFoodFull, hx, statY, 9, 9, 1f);
                    else ui.sprite(hx, statY, FOOD_FULL, 1);
                } else if (v == 1) {
                    if (sFoodHalf != null) ui.drawSprite(sFoodHalf, hx, statY, 9, 9, 1f);
                    else ui.sprite(hx, statY, FOOD_FULL, 1, 4);   // half drumstick
                }
            }
            // ---- air bubbles (vanilla sprites, only while draining) ----
            if (vitals.air < Vitals.AIR_MAX_SECONDS - 0.01f) {
                float bubY = statY - 11;
                int full = (int) Math.ceil(vitals.air / Vitals.AIR_PER_BUBBLE);
                for (int i = 0; i < 10; i++) {
                    float bx = x0 + hbW - 8 - i * 8;
                    if (i < full) {
                        if (sBubble != null) ui.drawSprite(sBubble, bx, bubY, 9, 9, 1f);
                        else ui.sprite(bx, bubY, BUBBLE_FULL, 1);
                    } else {
                        if (sBubblePop != null) ui.drawSprite(sBubblePop, bx, bubY, 9, 9, 1f);
                        else ui.sprite(bx, bubY, BUBBLE_POP, 1);
                    }
                }
            }
            ui.flush();
        }

        // ---- lightning flash ----
        if (weather.flash > 0.01f) {
            ui.quad(0, 0, w, h, 1, 1, 1, weather.flash * 0.5f);
            ui.flush();
        }

        // Toasts (parked above every status row: armor y = xpY-20, air
        // bubbles y = xpY-21 - the old y overlapped the armor bar)
        long now = System.currentTimeMillis();
        toasts.removeIf(t -> t.until < now);
        if (!toasts.isEmpty()) {
            String msg = toasts.get(toasts.size() - 1).msg;
            ui.textCentered(xpY - 34, msg, 1.0f, 0, 0, 0, 0.8f);
            ui.textCentered(xpY - 35, msg, 1.0f, 1.0f, 0.93f, 0.55f, 1.0f);
            ui.flush();
        }

        // Chat log
        drawChatLog(w, h, mode == Mode.CHAT);

        if (Options.get().showFps() && !showDebug) {
            String fpsText = "FPS: " + fps;
            ui.text(w - ui.textWidth(fpsText, 1.0f) - 4, 4, fpsText, 1.0f, 0, 0, 0, 0.7f);
            ui.text(w - ui.textWidth(fpsText, 1.0f) - 5, 3, fpsText, 1.0f, 1, 1, 1, 0.85f);
            ui.flush();
        }

        // Debug overlay (F3 only)
        if (showDebug) {
            drawDebug(w, h, generating);
        }

        // Generating indicator
        if (generating) {
            float pulse = 0.55f + 0.35f * (float) Math.sin(simSeconds * 4.0);
            ui.textCentered(h / 2f - 10, "Generating world...", 2.0f, 0, 0, 0, 0.6f);
            ui.textCentered(h / 2f - 11, "Generating world...", 2.0f, 1, 1, 1, pulse);
            ui.flush();
        }

        // Pause overlay: classic dark menu
        if (mode == Mode.PAUSE) {
            ui.quad(0, 0, w, h, 0, 0, 0, 0.55f);
            ui.flush();
            menuHits.clear();
            nextMenuId = 1;
            ui.textCentered(h / 2f - 88, "Game Menu", 2.0f, 0, 0, 0, 0.7f);
            ui.textCentered(h / 2f - 89, "Game Menu", 2.0f, 1, 1, 1, 0.95f);
            float bw = 200, bh = 20, gap = 4;
            float bx = (w - bw) / 2f, by = h / 2f - 48;
            menuButton(ui, bx, by, bw, bh, "Back to Game", true);            // 1
            menuButton(ui, bx, by + (bh + gap), bw, bh, "Options...", true); // 2
            menuButton(ui, bx, by + 2 * (bh + gap), bw, bh, "Save World", true); // 3
            menuButton(ui, bx, by + 3 * (bh + gap), bw, bh,
                    "Save & Quit to Title", true);                            // 4
            String info = server != null ? "LAN session on port " + server.port
                    : client != null ? "Connected to server"
                    : "WASD move  Space jump (2x = fly)  E inventory  T chat  F3 debug";
            ui.textCentered(by + 4 * (bh + gap) + 10, info, 1.0f, 0.7f, 0.75f, 0.8f, 0.9f);
            ui.flush();
            return;
        }
    }

    /** Hollow rectangle (classic selection frames / borders). */
    private void frame(float x, float y, float w, float h, float t,
                       float r, float g, float b, float a) {
        ui.quad(x, y, w, t, r, g, b, a);
        ui.quad(x, y + h - t, w, t, r, g, b, a);
        ui.quad(x, y + t, t, h - 2 * t, r, g, b, a);
        ui.quad(x + w - t, y + t, t, h - 2 * t, r, g, b, a);
    }

    /**
     * Game item id (unsigned byte) -> baked icon key in
     * textures/atlas_items.png (RealTiles "game_items" names). Built from
     * the Items.* constants; food pseudo-BLOCKS (which the game stores as
     * block ids 29/30/93..107) are included so their baked icons win over
     * the procedural iso-cube path. Ids absent here (raw_copper/charcoal/
     * shears/flint_and_steel/bucket/raw_iron/raw_gold - no baked icon yet)
     * keep the procedural atlas tile.
     */
    private static final Map<Integer, String> REAL_ITEM_NAMES = new HashMap<>();
    static {
        REAL_ITEM_NAMES.put(Items.STICK & 0xFF, "stick");
        REAL_ITEM_NAMES.put(Items.WOOD_PICKAXE & 0xFF, "wood_pickaxe");
        REAL_ITEM_NAMES.put(Items.WOOD_AXE & 0xFF, "wood_axe");
        REAL_ITEM_NAMES.put(Items.WOOD_SHOVEL & 0xFF, "wood_shovel");
        REAL_ITEM_NAMES.put(Items.WOOD_HOE & 0xFF, "wood_hoe");
        REAL_ITEM_NAMES.put(Items.WOOD_SWORD & 0xFF, "wood_sword");
        REAL_ITEM_NAMES.put(Items.STONE_PICKAXE & 0xFF, "stone_pickaxe");
        REAL_ITEM_NAMES.put(Items.STONE_AXE & 0xFF, "stone_axe");
        REAL_ITEM_NAMES.put(Items.STONE_SHOVEL & 0xFF, "stone_shovel");
        REAL_ITEM_NAMES.put(Items.STONE_HOE & 0xFF, "stone_hoe");
        REAL_ITEM_NAMES.put(Items.STONE_SWORD & 0xFF, "stone_sword");
        REAL_ITEM_NAMES.put(Items.IRON_PICKAXE & 0xFF, "iron_pickaxe");
        REAL_ITEM_NAMES.put(Items.IRON_AXE & 0xFF, "iron_axe");
        REAL_ITEM_NAMES.put(Items.IRON_SHOVEL & 0xFF, "iron_shovel");
        REAL_ITEM_NAMES.put(Items.IRON_HOE & 0xFF, "iron_hoe");
        REAL_ITEM_NAMES.put(Items.IRON_SWORD & 0xFF, "iron_sword");
        REAL_ITEM_NAMES.put(Items.GOLD_PICKAXE & 0xFF, "gold_pickaxe");
        REAL_ITEM_NAMES.put(Items.GOLD_AXE & 0xFF, "gold_axe");
        REAL_ITEM_NAMES.put(Items.GOLD_SHOVEL & 0xFF, "gold_shovel");
        REAL_ITEM_NAMES.put(Items.GOLD_HOE & 0xFF, "gold_hoe");
        REAL_ITEM_NAMES.put(Items.GOLD_SWORD & 0xFF, "gold_sword");
        REAL_ITEM_NAMES.put(Items.DIAMOND_PICKAXE & 0xFF, "diamond_pickaxe");
        REAL_ITEM_NAMES.put(Items.DIAMOND_AXE & 0xFF, "diamond_axe");
        REAL_ITEM_NAMES.put(Items.DIAMOND_SHOVEL & 0xFF, "diamond_shovel");
        REAL_ITEM_NAMES.put(Items.DIAMOND_HOE & 0xFF, "diamond_hoe");
        REAL_ITEM_NAMES.put(Items.DIAMOND_SWORD & 0xFF, "diamond_sword");
        REAL_ITEM_NAMES.put(Items.BOW & 0xFF, "bow");
        REAL_ITEM_NAMES.put(Items.ARROW & 0xFF, "arrow");
        REAL_ITEM_NAMES.put(Items.COAL & 0xFF, "coal");
        REAL_ITEM_NAMES.put(Items.GOLD_INGOT & 0xFF, "gold_ingot");
        REAL_ITEM_NAMES.put(Items.DIAMOND & 0xFF, "diamond");
        REAL_ITEM_NAMES.put(Items.EMERALD & 0xFF, "emerald");
        REAL_ITEM_NAMES.put(Items.REDSTONE & 0xFF, "redstone");
        REAL_ITEM_NAMES.put(Items.LAPIS & 0xFF, "lapis");
        REAL_ITEM_NAMES.put(Items.FLINT & 0xFF, "flint");
        REAL_ITEM_NAMES.put(Items.CLAY_BALL & 0xFF, "clay_ball");
        REAL_ITEM_NAMES.put(Items.BRICK_ITEM & 0xFF, "brick");
        REAL_ITEM_NAMES.put(Items.PAPER & 0xFF, "paper");
        REAL_ITEM_NAMES.put(Items.BOOK & 0xFF, "book");
        REAL_ITEM_NAMES.put(Items.STRING & 0xFF, "string");
        REAL_ITEM_NAMES.put(Items.BONE & 0xFF, "bone");
        REAL_ITEM_NAMES.put(Items.FEATHER & 0xFF, "feather");
        REAL_ITEM_NAMES.put(Items.LEATHER & 0xFF, "leather");
        REAL_ITEM_NAMES.put(Items.GUNPOWDER & 0xFF, "gunpowder");
        REAL_ITEM_NAMES.put(Items.WHEAT & 0xFF, "wheat");
        REAL_ITEM_NAMES.put(Items.SEEDS & 0xFF, "seeds");
        REAL_ITEM_NAMES.put(Items.IRON_INGOT & 0xFF, "iron_ingot");
        REAL_ITEM_NAMES.put(Items.LEATHER_HELMET & 0xFF, "leather_helmet");
        REAL_ITEM_NAMES.put(Items.LEATHER_CHESTPLATE & 0xFF, "leather_chestplate");
        REAL_ITEM_NAMES.put(Items.LEATHER_LEGGINGS & 0xFF, "leather_leggings");
        REAL_ITEM_NAMES.put(Items.LEATHER_BOOTS & 0xFF, "leather_boots");
        REAL_ITEM_NAMES.put(Items.IRON_HELMET & 0xFF, "iron_helmet");
        REAL_ITEM_NAMES.put(Items.IRON_CHESTPLATE & 0xFF, "iron_chestplate");
        REAL_ITEM_NAMES.put(Items.IRON_LEGGINGS & 0xFF, "iron_leggings");
        REAL_ITEM_NAMES.put(Items.IRON_BOOTS & 0xFF, "iron_boots");
        REAL_ITEM_NAMES.put(Items.GOLD_HELMET & 0xFF, "gold_helmet");
        REAL_ITEM_NAMES.put(Items.GOLD_CHESTPLATE & 0xFF, "gold_chestplate");
        REAL_ITEM_NAMES.put(Items.GOLD_LEGGINGS & 0xFF, "gold_leggings");
        REAL_ITEM_NAMES.put(Items.GOLD_BOOTS & 0xFF, "gold_boots");
        REAL_ITEM_NAMES.put(Items.DIAMOND_HELMET & 0xFF, "diamond_helmet");
        REAL_ITEM_NAMES.put(Items.DIAMOND_CHESTPLATE & 0xFF, "diamond_chestplate");
        REAL_ITEM_NAMES.put(Items.DIAMOND_LEGGINGS & 0xFF, "diamond_leggings");
        REAL_ITEM_NAMES.put(Items.DIAMOND_BOOTS & 0xFF, "diamond_boots");
        // spawn eggs (ids 239..248, Mob.Type ordinal order)
        REAL_ITEM_NAMES.put(Items.EGG_PIG & 0xFF, "egg_pig");
        REAL_ITEM_NAMES.put(Items.EGG_ZOMBIE & 0xFF, "egg_zombie");
        REAL_ITEM_NAMES.put(Items.EGG_SHEEP & 0xFF, "egg_sheep");
        REAL_ITEM_NAMES.put(Items.EGG_CREEPER & 0xFF, "egg_creeper");
        REAL_ITEM_NAMES.put(Items.EGG_COW & 0xFF, "egg_cow");
        REAL_ITEM_NAMES.put(Items.EGG_CHICKEN & 0xFF, "egg_chicken");
        REAL_ITEM_NAMES.put(Items.EGG_SKELETON & 0xFF, "egg_skeleton");
        REAL_ITEM_NAMES.put(Items.EGG_SPIDER & 0xFF, "egg_spider");
        REAL_ITEM_NAMES.put(Items.EGG_WOLF & 0xFF, "egg_wolf");
        REAL_ITEM_NAMES.put(Items.EGG_VILLAGER & 0xFF, "egg_villager");
        // food pseudo-blocks: the game's foods are Block ids, not Items
        // registry entries (only a few are mirrored there) - every one has a
        // baked icon in atlas_items.png (real_tiles.json "game_block_items")
        REAL_ITEM_NAMES.put(Items.APPLE & 0xFF, "apple");                 // 29
        REAL_ITEM_NAMES.put(Items.BREAD & 0xFF, "bread");                 // 30
        REAL_ITEM_NAMES.put(Items.PORKCHOP & 0xFF, "porkchop");           // 93
        REAL_ITEM_NAMES.put(94, "cooked_porkchop");                       // block id, no Items constant
        REAL_ITEM_NAMES.put(95, "mutton");
        REAL_ITEM_NAMES.put(96, "cooked_mutton");
        REAL_ITEM_NAMES.put(Items.BEEF & 0xFF, "beef");                   // 97
        REAL_ITEM_NAMES.put(Items.COOKED_BEEF & 0xFF, "cooked_beef");     // 98
        REAL_ITEM_NAMES.put(99, "chicken");
        REAL_ITEM_NAMES.put(Items.COOKED_CHICKEN & 0xFF, "cooked_chicken"); // 100
        REAL_ITEM_NAMES.put(Items.CARROT & 0xFF, "carrot");               // 101
        REAL_ITEM_NAMES.put(Items.POTATO & 0xFF, "potato");               // 102
        REAL_ITEM_NAMES.put(103, "baked_potato");
        REAL_ITEM_NAMES.put(104, "melon_slice");
        REAL_ITEM_NAMES.put(105, "golden_apple");
        REAL_ITEM_NAMES.put(106, "cookie");
        REAL_ITEM_NAMES.put(107, "rotten_flesh");
    }

    /** GL id of textures/atlas_items.png (-1 = not loaded, 0 = load failed). */
    private int itemAtlasTex = -1;

    private int itemAtlasTexture() {
        if (itemAtlasTex == -1) {
            itemAtlasTex = com.mineclone.render.RealTiles
                    .loadAtlasTexture(com.mineclone.render.RealTiles.ITEM_ATLAS);
        }
        return itemAtlasTex;
    }

    /**
     * Baked item-atlas tile for an inventory id, or -1 when the id has no
     * real icon (then the procedural icon path draws instead).
     */
    private static int realItemTile(byte id) {
        String name = REAL_ITEM_NAMES.get(id & 0xFF);
        if (name == null) return -1;
        int tile = com.mineclone.render.RealTiles.itemTileOf(name);
        return tile >= 0 ? tile : -1;
    }

    /**
     * Draws an item icon: baked 26.1 icon from textures/atlas_items.png for
     * every id with a real texture (tools, materials, armor, spawn eggs and
     * all food pseudo-blocks), classic isometric cube for full blocks, flat
     * procedural tile for the remaining plants / torches / wire.
     */
    private void drawItemIcon(float x, float y, float size, byte id) {
        int tile = realItemTile(id);
        int atlasTex = tile >= 0 ? itemAtlasTexture() : 0;
        if (tile >= 0 && atlasTex > 0) {
            ui.drawItemTile(atlasTex, x, y, size, size,
                    com.mineclone.render.RealTiles.itemUv(tile), 1.0f);
            return;
        }
        if (Items.isItem(id)) {
            int ptile = Items.iconTile(id);
            if (ptile >= 0) ui.texQuad(x, y, size, size, ptile, 1.0f);
            return;
        }
        Block b = Block.by(id);
        if (b.shape == Block.SHAPE_CUBE && b.texTop >= 0 && b.texSide >= 0) {
            ui.texIsoBlock(x + size / 2f, y + size / 2f, size * 0.92f,
                    b.texTop, b.texSide);
        } else if (b.texIcon >= 0) {
            ui.texQuad(x, y, size, size, b.texIcon, 1.0f);
        }
    }

    private void drawChatLog(int w, int h, boolean chatOpen) {
        long now = System.currentTimeMillis();
        float y = h - 42;
        int drawn = 0;
        for (int i = chatLog.size() - 1; i >= 0 && drawn < 6; i--) {
            ChatLine cl = chatLog.get(i);
            if (!chatOpen && cl.until < now) continue;
            String line = cl.name == null ? cl.msg : "<" + cl.name + "> " + cl.msg;
            float a = chatOpen ? 0.95f : clamp01((cl.until - now) / 2000f) * 0.9f + 0.05f;
            ui.quad(2, y - 2, Math.min(w - 4, ui.textWidth(line, 1.0f) + 6), 10,
                    0, 0, 0, a * 0.35f);
            ui.text(4, y, line, 1.0f, 0, 0, 0, a * 0.8f);
            ui.text(3, y - 1, line, 1.0f, 1, 1, 1, a);
            y -= 10;
            drawn++;
        }
        if (chatOpen) {
            String line = "> " + chatInput + "_";
            ui.quad(2, h - 30, Math.min(w - 4, ui.textWidth(line, 1.0f) + 8), 12,
                    0, 0, 0, 0.55f);
            ui.text(4, h - 27, line, 1.0f, 1, 1, 1, 0.95f);
        }
        ui.flush();
    }

    private void drawDebug(int w, int h, boolean generating) {
        int pcx = Math.floorDiv((int) Math.floor(player.x), Chunk.SIZE);
        int pcz = Math.floorDiv((int) Math.floor(player.z), Chunk.SIZE);
        WorldGen g = world.gen();
        String biome = g != null ? g.biomeAt((int) Math.floor(player.x),
                (int) Math.floor(player.z)).name() : "-";
        int lightHere = world.lightLevel((int) Math.floor(player.x),
                (int) Math.floor(player.y + 1), (int) Math.floor(player.z), skyBright);
        String facing;
        double yawDeg = Math.toDegrees(player.yaw) % 360;
        if (yawDeg < 0) yawDeg += 360;
        if (yawDeg >= 315 || yawDeg < 45) facing = "north (-Z)";
        else if (yawDeg < 135) facing = "west (-X)";
        else if (yawDeg < 225) facing = "south (+Z)";
        else facing = "east (+X)";
        List<String> lines = new ArrayList<>(List.of(
                String.format("AtlasCraft 2.6  %d fps (%s)", fps,
                        mode == Mode.PAUSE ? "paused" : mode.name().toLowerCase()),
                String.format("XYZ: %.2f / %.2f / %.2f", player.x, player.y, player.z),
                String.format("Facing: %s (yaw %.1f, pitch %.1f)", facing,
                        Math.toDegrees(player.yaw), Math.toDegrees(player.pitch)),
                String.format("Chunk: %d %d  loaded: %d  pending: %d  requested: %d",
                        pcx, pcz, world.loadedCount(), world.pendingCount(), world.requestedCount()),
                String.format("Biome: %s  Light: %d/15 (sky bright %.2f)", biome, lightHere, skyBright),
                String.format("Time: %.2f  HP: %d/20  Food: %d/20  Air: %.0f%%",
                        (dayTime / Config.DAY_LENGTH) % 1.0, vitals.hp, vitals.hunger,
                        vitals.air / Vitals.AIR_MAX_SECONDS * 100),
                String.format("Seed: %d", world.seed()),
                String.format("Target: %s", target == null ? "-" :
                        (Block.by(target.block).name + " @ " + target.x + "," + target.y + "," + target.z)),
                String.format("Mode: %s  %s  weather: %s  eating: %s",
                        player.flying ? "flying"
                                : (player.inWater ? "swimming" : (player.onGround ? "walking" : "falling")),
                        gameMode.label,
                        weather.state.name().toLowerCase(),
                        eating ? "yes" : "no"),
                String.format("Render: %d chunks  %d vertices  meshQ: %d  lightQ: %d  tickQ: %d",
                        worldRenderer.lastFrameChunks, worldRenderer.lastFrameVertices,
                        world.dirtyMeshCount(), world.dirtyLightCount(), world.tickQueueSize())
        ));
        if (client == null) {
            lines.add(String.format("Mobs: %d  Items: %d%s", mobs.size(), items.size(),
                    server != null ? ("  LAN:" + server.port + " clients:" + server.clients().size()) : ""));
        } else {
            lines.add(String.format("Net: client id %d  ghosts %d  mobs %d", myNetId,
                    ghosts.size(), netMobViews.size()));
        }
        ui.flush();
        float y = 4;
        for (String s : lines) {
            ui.text(4, y + 1, s, 1.0f, 0, 0, 0, 0.85f);
            ui.text(3, y, s, 1.0f, 1, 1, 1, 0.92f);
            ui.flush();
            y += 10;
        }
    }

    private static long heapUsedMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    private static long heapMaxMb() {
        return Runtime.getRuntime().maxMemory() / (1024 * 1024);
    }

    // ---- Inventory screen (classic look) ----------------------------------------

    static final float SLOT = 18;   // classic 18x18 GUI-pixel slot

    // ---- Pure container-screen layout math ---------------------------------------
    // Package-private static helpers: the draw pass and the hit-test pass both
    // take their slot rectangles from these, and the headless UiTest asserts
    // (a) no two slot rects intersect, (b) every slot stays inside its panel,
    // (c) labels/decor land in free space - so draw and hit can never diverge.

    /** Container screen kinds for the layout helpers below. */
    static final int LAY_PLAYER = 0;      // survival inventory (2x2 craft + armor)
    static final int LAY_CRAFT3 = 1;      // crafting table (3x3)
    static final int LAY_FURNACE = 2;
    static final int LAY_CHEST = 3;
    static final int LAY_CREATIVE = 4;    // survival inventory + creative palette

    static final float PANEL_W = 176;     // classic container panel width

    /** Panel height: the creative palette extends the panel to fit 2 palette
     *  rows + page buttons below the hotbar row. */
    static float panelH(int screen) {
        return screen == LAY_CREATIVE ? 252 : 166;
    }

    /** Top edge of the shared 3x9 storage grid (painted row 83). */
    static float storageGridTop(float py) { return py + 83; }
    /** Storage slot origin (col 0..8, row 0..2) on the painted cells. */
    static float storageSlotX(float px, int col) { return px + 7 + col * SLOT; }
    static float storageSlotY(float py, int row) { return storageGridTop(py) + row * SLOT; }
    /** Hotbar row inside container panels (painted row 141, 4px gap above). */
    static float hotbarRowTop(float py) { return storageGridTop(py) + 3 * SLOT + 4; }
    /** "Inventory" section label baseline area above the storage grid. */
    static float invLabelY(float py) { return storageGridTop(py) - 11; }

    /** Crafting grid origin - painted cells: 2x2 at (97,17), 3x3 at (29,16). */
    static float craftGridX(float px, boolean table3) { return px + (table3 ? 29 : 97); }
    static float craftGridY(float py, boolean table3) { return py + (table3 ? 16 : 17); }
    /** Result slot: 2x2 at (153,27); 3x3 centered in the painted 26x26 frame. */
    static float resultSlotX(float px, boolean table3) { return px + (table3 ? 122 : 153); }
    static float resultSlotY(float py, boolean table3) { return py + (table3 ? 34 : 27); }

    /** Armor column (4 slots, painted cells at x=7, rows 7/25/43/61). */
    static float armorSlotX(float px) { return px + 7; }
    static float armorSlotY(float py, int i) { return py + 7 + i * SLOT; }

    /** Chest container rows (painted chest rows land at 17/35/53). */
    static float chestSlotX(float px, int col) { return px + 7 + col * SLOT; }
    static float chestSlotY(float py, int row) { return py + 17 + row * SLOT; }

    /** Furnace slots on the painted panel. */
    static float furnaceInputX(float px)  { return px + 55; }
    static float furnaceInputY(float py)  { return py + 16; }
    static float furnaceFuelY(float py)   { return py + 52; }
    static float furnaceOutputX(float px) { return px + 114; }
    static float furnaceOutputY(float py) { return py + 34; }
    /** Burn flame / cook progress decor quads (painted outline + shaft). */
    static float[] furnaceFlameRect(float px, float py) {
        return new float[] {px + 58, py + 37, 11, 12};
    }
    static float[] furnaceArrowRect(float px, float py) {
        return new float[] {px + 80, py + 41, 24, 3};
    }

    /** Creative palette block below the hotbar row. */
    static float paletteLabelY(float py) { return hotbarRowTop(py) + SLOT + 6; }
    static float paletteGridTop(float py) { return hotbarRowTop(py) + SLOT + 16; }
    static float paletteArrowY(float py)  { return paletteGridTop(py) + 2 * SLOT + 2; }

    /** Chest panel composition: panel_chest.png is painted for the 6-row
     *  large chest (176x222); a game chest has 27 slots, so the panel shows
     *  texture rows 0..69 (title + chest rows 1-3) and resumes at row 126
     *  (inventory block) - both the runtime composite and the 2-slice
     *  fallback share these constants so the painted storage cells land at
     *  83/101/119/141. */
    static final int CHEST_SLICE_TOP = 70;
    static final int CHEST_SLICE_RESUME = 126;

    /**
     * Every slot rectangle one container screen draws, in draw order:
     * {kind, index, x, y, size}. Pure math mirrored 1:1 by the draw pass
     * (which registers each rect as a SlotHit for click/hover testing) and
     * by UiTest's overlap assertions.
     */
    static java.util.List<float[]> containerSlotLayout(int screen, float px, float py) {
        List<float[]> out = new ArrayList<>();
        boolean table3 = screen == LAY_CRAFT3;
        if (screen == LAY_PLAYER || screen == LAY_CRAFT3 || screen == LAY_CREATIVE) {
            int cols = table3 ? 3 : 2, rows = table3 ? 3 : 2;
            float gx = craftGridX(px, table3), gy = craftGridY(py, table3);
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    out.add(new float[] {table3 ? 4 : 2, r * cols + c,
                            gx + c * SLOT, gy + r * SLOT, SLOT});
                }
            }
            out.add(new float[] {3, 0, resultSlotX(px, table3), resultSlotY(py, table3), SLOT});
            if (!table3) {
                for (int i = 0; i < 4; i++) {
                    out.add(new float[] {6, i, armorSlotX(px), armorSlotY(py, i), SLOT});
                }
            }
        }
        if (screen == LAY_FURNACE) {
            out.add(new float[] {8, 0, furnaceInputX(px), furnaceInputY(py), SLOT});
            out.add(new float[] {8, 1, furnaceInputX(px), furnaceFuelY(py), SLOT});
            out.add(new float[] {8, 2, furnaceOutputX(px), furnaceOutputY(py), SLOT});
        }
        if (screen == LAY_CHEST) {
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 9; c++) {
                    out.add(new float[] {7, r * 9 + c,
                            chestSlotX(px, c), chestSlotY(py, r), SLOT});
                }
            }
        }
        // shared bottom section: 3x9 storage + hotbar row (every screen)
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                out.add(new float[] {1, 9 + r * 9 + c,
                        storageSlotX(px, c), storageSlotY(py, r), SLOT});
            }
        }
        for (int c = 0; c < 9; c++) {
            out.add(new float[] {0, c,
                    storageSlotX(px, c), hotbarRowTop(py), SLOT});
        }
        if (screen == LAY_CREATIVE) {
            float palY = paletteGridTop(py);
            for (int i = 0; i < PALETTE_PAGE; i++) {
                out.add(new float[] {5, i,
                        px + 7 + (i % 9) * SLOT, palY + (i / 9) * SLOT, SLOT});
            }
        }
        return out;
    }

    private void drawInventoryScreen(int w, int h) {
        if (containerType == CONTAINER_CHEST) { drawChestScreen(w, h); return; }
        if (containerType == CONTAINER_FURNACE) { drawFurnaceScreen(w, h); return; }
        drawPlayerInventoryScreen(w, h);
    }

    /** Shared bottom section: the 27 storage slots + hotbar row.
     *  py = PANEL origin (the storage grid sits at storageGridTop(py) = row
     *  83). The panel textures paint every slot cell exactly on the vanilla
     *  slot origin: columns at x = 7, storage rows at 83/101/119, hotbar row
     *  at 141. Slot rects come from the same helpers as
     *  {@link #containerSlotLayout} so the hit-test pass can never diverge
     *  from what is drawn.
     *
     *  labelX: "Inventory" label left edge. Container screens without an
     *  armor column use the vanilla x = px + 8; the player inventory passes
     *  px + 26 because the armor boots slot (x 7..25, rows 61..79) shares
     *  the label band (y 72..79) - the vanilla x would paint the text over
     *  the painted boots cell. */
    private float drawInventoryBottom(int w, int h, float px, float py, float labelX,
                                      boolean showLabel, double[] m) {
        if (showLabel) {
            ui.text(labelX, invLabelY(py), "Inventory", 1.0f, 0.40f, 0.40f, 0.42f, 1);
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                int idx = 9 + row * 9 + col;
                float sx = storageSlotX(px, col);
                float sy = storageSlotY(py, row);
                drawSlotBacking(sx, sy);
                slotHits.add(new SlotHit(1, idx, sx, sy, SLOT));
                drawSlotItem(sx, sy, inv.slots[idx], m);
            }
        }
        float hy = hotbarRowTop(py);
        for (int col = 0; col < 9; col++) {
            float sx = storageSlotX(px, col);
            drawSlotBacking(sx, hy);
            slotHits.add(new SlotHit(0, col, sx, hy, SLOT));
            drawSlotItem(sx, hy, inv.slots[col], m);
        }
        ui.flush();
        return hy;
    }

    /** Classic chest: 27 container slots over the player inventory.
     *  panel_chest.png is painted for a 6-row large chest (176 x 222), but a
     *  game chest is 27 slots. At init the two usable slices (title + chest
     *  rows 1-3, then the inventory block) are composited into ONE clean
     *  176x166 texture (see {@link #buildChestPanel()}) so the screen blits
     *  a single quad with no per-frame slice math; if that texture is
     *  unavailable the draw falls back to the two drawSpriteUV slices, and
     *  finally to the procedural panel. Either way every slot sits exactly
     *  on a painted cell (chest rows 17/35/53, storage 83/101/119, hotbar
     *  141 - constants in {@link #containerSlotLayout}). */
    private void drawChestScreen(int w, int h) {
        double[] m = mouseGui();
        slotHits.clear();
        float pw = PANEL_W, ph = panelH(LAY_CHEST);   // vanilla panel size
        float px = (w - pw) / 2;
        float py = (h - ph) / 2;
        ui.flush();
        if (chestPanelTex != 0) {
            // single pre-composited panel (rows 0..69 + rows 126..221)
            ui.drawRawUV(chestPanelTex, px, py, pw, ph, 0f, 0f, 1f, 1f, 1f);
        } else if (sPanelChest != null) {
            // fallback: same composition, per-frame slices (identical pixels)
            ui.drawSpriteUV(sPanelChest, px, py, pw, CHEST_SLICE_TOP,
                    0f, 0f, pw / 256f, CHEST_SLICE_TOP / 256f, 1f);
            ui.drawSpriteUV(sPanelChest, px, py + CHEST_SLICE_TOP, pw,
                    ph - CHEST_SLICE_TOP,
                    0f, CHEST_SLICE_RESUME / 256f, pw / 256f, 222 / 256f, 1f);
        } else {
            drawPanel(px, py, pw, ph);
        }
        ui.text(px + 8, py + 6, "Chest", 1.0f, 0.40f, 0.40f, 0.42f, 1);
        ui.flush();
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                float sx = chestSlotX(px, col);
                float sy = chestSlotY(py, row);
                drawSlotBacking(sx, sy);
                slotHits.add(new SlotHit(7, row * 9 + col, sx, sy, SLOT));
                drawSlotItem(sx, sy, openChest[row * 9 + col], m);
            }
        }
        ui.flush();
        drawInventoryBottom(w, h, px, py, px + 8, true, m);   // painted storage grid
        drawCursorStack(m);
    }
    private void drawFurnaceScreen(int w, int h) {
        double[] m = mouseGui();
        slotHits.clear();
        float pw = PANEL_W, ph = panelH(LAY_FURNACE);  // vanilla furnace panel size
        float px = (w - pw) / 2;
        float py = (h - ph) / 2;
        drawPanelTex(sPanelFurnace, px, py, pw, ph, 166);
        ui.text(px + 8, py + 6, "Furnace", 1.0f, 0.40f, 0.40f, 0.42f, 1);
        ui.flush();

        float ix = furnaceInputX(px), iy = furnaceInputY(py);   // painted cell 55,16
        float fx = ix, fy = furnaceFuelY(py);                   // painted cell 55,52
        float ox2 = furnaceOutputX(px), oy2 = furnaceOutputY(py); // painted frame (111,30)
        // burn flame: fills the painted flame outline (57..69, 37..49) from
        // below - bottom edge 3px above the fuel slot, never touching it
        if (openFurnace.burnMax > 0) {
            float frac = Math.max(0f, Math.min(1f, openFurnace.burnSeconds / openFurnace.burnMax));
            float fh = furnaceFlameRect(px, py)[3] * frac;
            if (fh > 0.5f) {
                ui.quad(furnaceFlameRect(px, py)[0], fy - 3 - fh,
                        furnaceFlameRect(px, py)[2], fh, 1.0f, 0.62f, 0.13f, 0.95f);
            }
        }
        // cook progress: white fill growing over the painted arrow shaft
        // (painted shaft: x 80..103, y 41..43; the diamond head stays visible)
        float cook = Math.max(0f, Math.min(1f, openFurnace.cookSeconds / 10f));
        if (cook > 0.01f) {
            ui.quad(furnaceArrowRect(px, py)[0], furnaceArrowRect(px, py)[1],
                    furnaceArrowRect(px, py)[2] * cook, furnaceArrowRect(px, py)[3],
                    1, 1, 1, 0.9f);
        }
        drawSlotBacking(ix, iy);
        slotHits.add(new SlotHit(8, 0, ix, iy, SLOT));
        drawSlotItem(ix, iy, openFurnace.input, m);
        drawSlotBacking(fx, fy);
        slotHits.add(new SlotHit(8, 1, fx, fy, SLOT));
        drawSlotItem(fx, fy, openFurnace.fuel, m);
        drawSlotBacking(ox2, oy2);
        slotHits.add(new SlotHit(8, 2, ox2, oy2, SLOT));
        drawSlotItem(ox2, oy2, openFurnace.output, m);
        ui.flush();
        drawInventoryBottom(w, h, px, py, px + 8, true, m);   // painted storage grid
        drawCursorStack(m);
    }

    private void drawPanel(float px, float py, float pw, float ph) {
        ui.quad(px - 3, py - 3, pw + 6, ph + 6, 0, 0, 0, 0.45f);          // drop shadow
        ui.quad(px - 1, py - 1, pw + 2, ph + 2, 0, 0, 0, 0.85f);          // black outline
        ui.quad(px, py, pw, ph, 0.776f, 0.776f, 0.776f, 1f);              // #C6C6C6
        ui.quad(px, py, pw, 1, 1, 1, 1, 1);                               // top bevel
        ui.quad(px, py, 1, ph, 1, 1, 1, 1);                               // left bevel
        ui.quad(px + pw - 1, py, 1, ph, 0.40f, 0.40f, 0.42f, 1);          // right shade
        ui.quad(px, py + ph - 1, pw, 1, 0.40f, 0.40f, 0.42f, 1);          // bottom shade
        ui.flush();
    }

    private void drawCursorStack(double[] m) {
        if (!heldStack.isEmpty()) {
            drawItemIcon((float) m[0] - 8, (float) m[1] - 8, 16, heldStack.id);
            String cnt = String.valueOf(heldStack.count);
            ui.text((float) m[0] + 2, (float) m[1] + 1, cnt, 1.0f, 0, 0, 0, 0.9f);
            ui.text((float) m[0] + 3, (float) m[1], cnt, 1.0f, 1, 1, 1, 1);
        }
        ui.flushTex();
        ui.flush();
    }

    private void drawPlayerInventoryScreen(int w, int h) {
        double[] m = mouseGui();
        slotHits.clear();

        boolean palette = gameMode == GameMode.CREATIVE && !table3;
        int screen = palette ? LAY_CREATIVE : (table3 ? LAY_CRAFT3 : LAY_PLAYER);
        // creative palette: hotbar + label + 2 palette rows + page buttons
        // (the page buttons used to hang below the panel edge - ph covers
        // them now, everything stays inside the panel)
        float pw = PANEL_W, ph = panelH(screen);
        float px = (w - pw) / 2;
        float py = (h - ph) / 2;
        panelRect = new float[] {px, py, pw, ph};

        // vanilla inventory/crafting panel textures; the creative palette
        // panel is our own extension and keeps the procedural look
        if (palette) {
            drawPanel(px, py, pw, ph);
        } else {
            drawPanelTex(table3 ? sPanelCraft : sPanelInv, px, py, pw, ph, 166);
        }

        // Slot origins sit exactly on the dark corners painted into the panel
        // textures: 2x2 grid (97,17) with result (153,27); 3x3 grid (29,16)
        // with the result centered in the painted 26x26 frame -> (122,34).
        // The arrows are painted into the textures too, so none is drawn here.
        // Rects come from the same helpers as containerSlotLayout(screen,...).
        boolean t3 = table3;
        float craftX = craftGridX(px, t3), craftY = craftGridY(py, t3);
        int craftCols = t3 ? 3 : 2, craftRows = t3 ? 3 : 2;
        for (int r = 0; r < craftRows; r++) {
            for (int c = 0; c < craftCols; c++) {
                int i = r * craftCols + c;
                float sx = craftX + c * SLOT;
                float sy = craftY + r * SLOT;
                drawSlotBacking(sx, sy);
                slotHits.add(new SlotHit(t3 ? 4 : 2, i, sx, sy, SLOT));
                drawSlotItem(sx, sy, t3 ? craftGrid3[i] : craftGrid[i], m);
            }
        }
        drawResultSlot(resultSlotX(px, t3), resultSlotY(py, t3),
                t3 ? craftResult3 : craftResult, m);

        // ---- Armor slots (left column, FUNCTIONAL) + character preview ----
        if (!t3) {
            for (int i = 0; i < 4; i++) {
                float sx = armorSlotX(px);
                float sy = armorSlotY(py, i);
                drawSlotBacking(sx, sy);
                drawArmorSilhouette(sx, sy, i);
                slotHits.add(new SlotHit(6, i, sx, sy, SLOT));
                if (!armor[i].isEmpty()) {
                    drawItemIcon(sx + 1, sy + 1, 16, armor[i].id);
                }
            }
            if (palette) {
                // procedural creative panel: preview on the plain gray field
                drawPlayerPreview(px + 62, py + 10, 1.8f);
            } else {
                // painted panel: the preview inset is the dark box painted at
                // (25,7)-(74,77). Trim its bottom so the "Inventory" label row
                // (y 72, indented to x 26 - see drawInventoryBottom) has clean
                // gray behind it, close the box with a fresh white bevel, and
                // center the model inside the shortened box (the painted
                // offhand slot at (76,61) stays untouched).
                ui.quad(px + 25, py + 71, 51, 10, 0.776f, 0.776f, 0.776f, 1f);
                ui.quad(px + 25, py + 70, 51, 1, 1, 1, 1, 1);
                drawPlayerPreview(px + 50, py + 10, 1.75f);
            }
        }

        // labels over the crafting grid and the storage section
        // (vanilla crafting-table screen shows only the "Crafting" title)
        ui.text(craftX, craftY - 10, "Crafting", 1.0f, 0.40f, 0.40f, 0.42f, 1);

        // ---- Main inventory 3x9 + hotbar (shared with container screens) ----
        // painted storage rows: y = 83 / 101 / 119, hotbar row y = 141.
        // "Inventory" is indented past the armor column (x 26) so it never
        // paints over the boots slot that shares its label band.
        float hy = drawInventoryBottom(w, h, px, py, px + 26, true, m);

        // ---- Creative palette (all blocks + food, 2 pages) ----
        if (palette) {
            ui.text(px + 8, paletteLabelY(py), "Creative", 1.0f, 0.40f, 0.40f, 0.42f, 1);
            float palY = paletteGridTop(py);
            List<Byte> items = creativePaletteIds();
            int pages = (items.size() + PALETTE_PAGE - 1) / PALETTE_PAGE;
            for (int i = 0; i < PALETTE_PAGE; i++) {
                float sx = px + 7 + (i % 9) * SLOT;
                float sy = palY + (i / 9) * SLOT;
                drawSlotBacking(sx, sy);
                byte id = paletteItem(i);
                if (id != Block.AIR) {
                    drawItemIcon(sx + 1, sy + 1, 16, id);
                }
                slotHits.add(new SlotHit(5, i, sx, sy, SLOT));
            }
            ui.flush();
            // page arrows (hit-tested directly by frameInputInventory)
            float palArrowY = paletteArrowY(py);
            palettePrevRect = new float[] {px + 7, palArrowY, 52, 16};
            paletteNextRect = new float[] {px + pw - 59, palArrowY, 52, 16};
            boolean hasPrev = palettePage > 0, hasNext = palettePage < pages - 1;
            miniButton(ui, palettePrevRect, "< Page", hasPrev);
            miniButton(ui, paletteNextRect, "Page >", hasNext);
            String pageLabel = (palettePage + 1) + " / " + pages;
            ui.text(px + pw / 2 - ui.textWidth(pageLabel, 1) / 2,
                    palArrowY + 4, pageLabel, 1.0f, 0.4f, 0.4f, 0.42f, 1);
        } else {
            palettePrevRect = null;
            paletteNextRect = null;
        }

        drawChatLog(w, h, false);
        drawCursorStack(m);
    }

    /** Compact gray button for panel corners (does not register menu hits). */
    private void miniButton(UiRenderer ui, float[] rect, String label, boolean enabled) {
        float x = rect[0], y = rect[1], w = rect[2], h = rect[3];
        double[] m = mouseGui();
        boolean hover = enabled && m[0] >= x && m[0] < x + w && m[1] >= y && m[1] < y + h;
        float r = enabled ? (hover ? 0.52f : 0.545f) : 0.34f;
        float g = enabled ? (hover ? 0.58f : 0.545f) : 0.35f;
        float b = enabled ? (hover ? 0.86f : 0.545f) : 0.38f;
        ui.quad(x + 1, y + 1, w - 2, h - 2, r, g, b, 0.98f);
        ui.quad(x, y, w, h, 0, 0, 0, 0.85f);
        ui.quad(x + 1, y + 1, w - 2, h - 2, r, g, b, 0.98f);
        ui.quad(x + 1, y + 1, w - 2, 1, r * 1.35f, g * 1.35f, b * 1.35f, 0.98f);
        ui.quad(x + 1, y + h - 2, w - 2, 1, r * 0.62f, g * 0.62f, b * 0.62f, 0.98f);
        float tw = ui.textWidth(label, 0.8f);
        ui.text(x + (w - tw) / 2f, y + h / 2f - 4, label, 0.8f,
                enabled ? 1f : 0.62f, enabled ? 1f : 0.63f, enabled ? 1f : 0.66f, 0.95f);
    }

    /** Classic slot: #8B8B8B background, dark top/left, white bottom/right. */
    private void drawSlotBacking(float x, float y) {
        ui.quad(x, y, SLOT, SLOT, 0.545f, 0.545f, 0.545f, 1);
        ui.quad(x, y, SLOT, 1, 0.216f, 0.216f, 0.216f, 1);
        ui.quad(x, y, 1, SLOT, 0.216f, 0.216f, 0.216f, 1);
        ui.quad(x, y + SLOT - 1, SLOT, 1, 1, 1, 1, 1);
        ui.quad(x + SLOT - 1, y, 1, SLOT, 1, 1, 1, 1);
    }

    /** Result slot (the panel textures already frame the painted cells). */
    private void drawResultSlot(float x, float y, ItemStack result, double[] m) {
        drawSlotBacking(x, y);
        slotHits.add(new SlotHit(3, 0, x, y, SLOT));
        drawSlotItem(x, y, result, m);
    }

    /** Dim armor silhouettes in the four armor slots (decorative, like MC). */
    private void drawArmorSilhouette(float x, float y, int kind) {
        float cx = x + SLOT / 2f, cy = y + SLOT / 2f;
        float c = 0.30f, a = 0.55f;
        switch (kind) {
            case 0 -> {  // helmet
                ui.quad(cx - 5, cy - 4, 10, 7, c, c, c, a);
                ui.quad(cx - 3, cy + 2, 6, 3, c, c, c, a);
            }
            case 1 -> {  // chestplate
                ui.quad(cx - 5, cy - 5, 10, 9, c, c, c, a);
                ui.quad(cx - 7, cy - 5, 2, 4, c, c, c, a);
                ui.quad(cx + 5, cy - 5, 2, 4, c, c, c, a);
            }
            case 2 -> {  // leggings
                ui.quad(cx - 5, cy - 5, 10, 5, c, c, c, a);
                ui.quad(cx - 5, cy, 3, 6, c, c, c, a);
                ui.quad(cx + 2, cy, 3, 6, c, c, c, a);
            }
            default -> { // boots
                ui.quad(cx - 5, cy - 1, 4, 4, c, c, c, a);
                ui.quad(cx + 1, cy - 1, 4, 4, c, c, c, a);
            }
        }
    }

    /** Simple front-facing character preview (classic inventory centerpiece). */
    private void drawPlayerPreview(float cx, float top, float px) {
        float skin = 0.64f, shirt = 0.18f, pants = 0.27f;
        float shirtG = 0.35f, pantsB = 0.58f, hairC = 0.35f;
        // head (8 x 8)
        ui.quad(cx - 4 * px, top, 8 * px, 8 * px, skin, skin * 0.82f, skin * 0.68f, 1);
        ui.quad(cx - 4 * px, top, 8 * px, 2.4f * px, hairC, hairC * 0.75f, hairC * 0.6f, 1); // hair
        ui.quad(cx - 4 * px, top, 1.4f * px, 3.6f * px, hairC, hairC * 0.75f, hairC * 0.6f, 1);
        ui.quad(cx + 2.6f * px, top, 1.4f * px, 3.6f * px, hairC, hairC * 0.75f, hairC * 0.6f, 1);
        ui.quad(cx - 2.6f * px, top + 3.6f * px, 1.6f * px, 1.6f * px, 1, 1, 1, 1);          // eyes
        ui.quad(cx + 1.0f * px, top + 3.6f * px, 1.6f * px, 1.6f * px, 1, 1, 1, 1);
        ui.quad(cx - 2.2f * px, top + 3.6f * px, 0.8f * px, 1.6f * px, 0.1f, 0.2f, 0.5f, 1);
        ui.quad(cx + 1.4f * px, top + 3.6f * px, 0.8f * px, 1.6f * px, 0.1f, 0.2f, 0.5f, 1);
        // body (8 x 12) + arms (2 x 12)
        ui.quad(cx - 4 * px, top + 8 * px, 8 * px, 12 * px, shirt, shirtG, shirt * 1.6f, 1);
        ui.quad(cx - 6 * px, top + 8 * px, 2 * px, 12 * px, skin * 0.95f, skin * 0.8f, skin * 0.65f, 1);
        ui.quad(cx + 4 * px, top + 8 * px, 2 * px, 12 * px, skin * 0.95f, skin * 0.8f, skin * 0.65f, 1);
        // legs (4+4 x 12)
        ui.quad(cx - 4 * px, top + 20 * px, 3.6f * px, 12 * px, pants, pantsB, pants * 1.7f, 1);
        ui.quad(cx + 0.4f * px, top + 20 * px, 3.6f * px, 12 * px, pants * 0.9f, pantsB * 0.9f, pants * 1.55f, 1);
        // worn armor overlays (same tint mapping as the 3D armor layer)
        float[] t;
        if ((t = armorPreviewColor(armor[0].id)) != null) {
            ui.quad(cx - 4.5f * px, top - 0.5f * px, 9 * px, 8.6f * px, t[0], t[1], t[2], 0.96f);
        }
        if ((t = armorPreviewColor(armor[1].id)) != null) {
            ui.quad(cx - 4.5f * px, top + 7.5f * px, 9 * px, 12.5f * px, t[0], t[1], t[2], 0.96f);
            ui.quad(cx - 6.5f * px, top + 8 * px, 2.5f * px, 9 * px, t[0] * 0.9f, t[1] * 0.9f, t[2] * 0.9f, 0.96f);
            ui.quad(cx + 4 * px, top + 8 * px, 2.5f * px, 9 * px, t[0] * 0.9f, t[1] * 0.9f, t[2] * 0.9f, 0.96f);
        }
        if ((t = armorPreviewColor(armor[2].id)) != null) {
            ui.quad(cx - 4.5f * px, top + 19.5f * px, 4.2f * px, 12.5f * px, t[0], t[1], t[2], 0.96f);
            ui.quad(cx + 0.3f * px, top + 19.5f * px, 4.2f * px, 12.5f * px, t[0] * 0.9f, t[1] * 0.9f, t[2] * 0.9f, 0.96f);
        }
        if ((t = armorPreviewColor(armor[3].id)) != null) {
            ui.quad(cx - 4.5f * px, top + 29 * px, 4.3f * px, 3.6f * px, t[0], t[1], t[2], 0.96f);
            ui.quad(cx + 0.2f * px, top + 29 * px, 4.3f * px, 3.6f * px, t[0] * 0.9f, t[1] * 0.9f, t[2] * 0.9f, 0.96f);
        }
        ui.flush();
    }

    /** Tint of an armor piece for the 2D preview, or null when not armor. */
    private static float[] armorPreviewColor(byte id) {
        int u = id & 0xFF;
        int dh = Items.DIAMOND_HELMET & 0xFF;
        int gh = Items.GOLD_HELMET & 0xFF;
        int ih = Items.IRON_HELMET & 0xFF;
        if (!Items.isArmor(id)) return null;
        return switch (u >= dh ? 3 : u >= gh ? 2 : u >= ih ? 1 : 0) {
            case 3 -> new float[] {0.30f, 0.85f, 0.78f};   // diamond
            case 2 -> new float[] {0.90f, 0.68f, 0.22f};   // gold
            case 1 -> new float[] {0.80f, 0.80f, 0.83f};   // iron
            default -> new float[] {0.62f, 0.42f, 0.26f};  // leather
        };
    }

    private void drawSlotItem(float x, float y, ItemStack s, double[] mouse) {
        if (s.isEmpty()) return;
        boolean hover = mouse[0] >= x && mouse[0] < x + SLOT && mouse[1] >= y && mouse[1] < y + SLOT;
        if (hover) {
            ui.quad(x + 1, y + 1, SLOT - 2, SLOT - 2, 1, 1, 1, 0.42f);
        }
        drawItemIcon(x + 1, y + 1, 16, s.id);
        drawDurabilityBar(x + 2, y + SLOT - 4, 14, s);
        String cnt = String.valueOf(s.count);
        float tw = ui.textWidth(cnt, 1.0f);
        ui.text(x + SLOT - 1 - tw, y + SLOT - 9, cnt, 1.0f, 0, 0, 0, 0.9f);
        ui.text(x + SLOT - 2 - tw, y + SLOT - 10, cnt, 1.0f, 1, 1, 1, 0.95f);
    }

    /** Small green-to-red durability bar under worn tools and armor. */
    private void drawDurabilityBar(float x, float y, float w, ItemStack s) {
        if (s.isEmpty()) return;
        int max = Items.maxDurability(s.id);
        if (max <= 0 || s.dmg <= 0) return;
        float frac = 1f - (float) s.dmg / max;
        float r = 1f - frac, g = frac;
        ui.quad(x - 0.5f, y - 0.5f, w + 1, 2.5f, 0, 0, 0, 0.8f);
        ui.quad(x, y, w * frac, 1.5f, r, g, 0.15f, 1);
    }

    // ---- Menu screens (title / create / multiplayer / options) ----------------

    /** True while the left button is held over this rect (pressed visual). */
    private boolean menuPressed(float x, float y, float w, float h) {
        double[] m = mouseGui();
        return input.mouseLeft && m[0] >= x && m[0] < x + w && m[1] >= y && m[1] < y + h;
    }

    /**
     * Classic gray button (sequential hit id from the draw order). Use the
     * id-explicit overload when the click handler expects fixed ids.
     */
    private boolean menuButton(UiRenderer ui, float x, float y, float w, float h,
                               String label, boolean enabled) {
        return menuButton(ui, x, y, w, h, label, enabled, nextMenuId++);
    }

    /**
     * Classic gray button: black border, light top/left bevel, dark bottom/
     * right bevel, white pixel text with shadow, bluish hover tint, pressed
     * offset. Registers its hit rect for click dispatch (GUI units).
     */
    private boolean menuButton(UiRenderer ui, float x, float y, float w, float h,
                               String label, boolean enabled, int id) {
        double[] m = mouseGui();
        boolean hover = enabled && m[0] >= x && m[0] < x + w && m[1] >= y && m[1] < y + h;
        boolean pressed = hover && menuPressed(x, y, w, h);
        float dy = pressed ? 1 : 0;

        // vanilla button sprites: button.png / button_highlighted.png /
        // button_disabled.png drawn with 9-slice (3 px border)
        ui.flush();
        if (!enabled) {
            ui.nineSlice(SpriteTexture.get("/assets/gui/button_disabled.png"),
                    x, y, w, h, 1, 0.95f);
        } else {
            ui.nineSlice(SpriteTexture.get(hover
                            ? "/assets/gui/button_highlighted.png"
                            : "/assets/gui/button.png"),
                    x, y + dy, w, h, 3, 0.98f);
        }
        ui.flush();
        // label: white with dark shadow (offset 1 GUI px)
        float tw = ui.textWidth(label, 1.0f);
        float tx = x + (w - tw) / 2f;
        float ty = y + h / 2f - 5 + dy;
        if (enabled) {
            ui.text(tx + 1, ty + 1, label, 1.0f, 0.14f, 0.14f, 0.16f, 0.9f);
            ui.text(tx, ty, label, 1.0f, 1f, hover ? 0.95f : 1f, hover ? 0.6f : 1f, 1f);
        } else {
            ui.text(tx + 1, ty + 1, label, 1.0f, 0.20f, 0.20f, 0.22f, 0.7f);
            ui.text(tx, ty, label, 1.0f, 0.62f, 0.63f, 0.66f, 0.85f);
        }
        if (enabled) {
            menuHits.add(new MenuHit(id, x, y, w, h));
        }
        return hover;
    }

    /** Classic slider: vanilla track sprite + handle, label drawn inside. */
    private void menuSlider(UiRenderer ui, int id, float x, float y, float w,
                            String label, float min, float max, float value, String valueText) {
        String text = label + ": " + valueText;
        ui.flush();
        ui.nineSlice(SpriteTexture.get("/assets/gui/slider.png"),
                x, y, w, h_BUTTON, 1, 0.98f);
        float t = (value - min) / (max - min);
        t = Math.max(0f, Math.min(1f, t));
        // knob: 8 GUI px wide vanilla handle sprite
        float kx = x + 1 + (w - 10) * t;
        ui.nineSlice(SpriteTexture.get("/assets/gui/slider_handle.png"),
                kx, y, 8, h_BUTTON, 2, 1f);
        ui.flush();
        float tw = ui.textWidth(text, 1.0f);
        ui.text(x + (w - tw) / 2f + 1, y + h_BUTTON / 2f - 4, text, 1.0f, 0.14f, 0.14f, 0.16f, 0.9f);
        ui.text(x + (w - tw) / 2f, y + h_BUTTON / 2f - 5, text, 1.0f, 1, 1, 1, 0.95f);
        sliderRects.add(new SliderRect(id, x, y, w, h_BUTTON));
    }

    private static final float h_BUTTON = 20;   // classic button height

    /** Classic text input: dark field, white border when focused, caret. */
    private void menuInputField(UiRenderer ui, float x, float y, float w, float h,
                                String content, String hint, boolean focused) {
        ui.quad(x - 1, y - 1, w + 2, h + 2, 0.62f, 0.62f, 0.62f, 0.9f);
        ui.quad(x, y, w, h, 0, 0, 0, 0.92f);
        if (content.isEmpty() && !hint.isEmpty()) {
            ui.text(x + 4, y + h / 2f - 5, hint, 1.0f, 0.55f, 0.57f, 0.63f, 0.8f);
        } else {
            ui.text(x + 4 + 1, y + h / 2f - 5 + 1, content, 1.0f, 0.15f, 0.15f, 0.17f, 0.9f);
            ui.text(x + 4, y + h / 2f - 5, content, 1.0f, 1, 1, 1, 0.95f);
        }
        if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
            float cx = x + 6 + ui.textWidth(content, 1.0f);
            ui.quad(Math.min(cx, x + w - 4), y + 4, 1, h - 8, 1, 1, 1, 0.8f);
        }
    }

    private void drawMenuScreen(int w, int h) {
        menuHits.clear();
        nextMenuId = 1;
        sliderRects.clear();

        switch (mode) {
            case TITLE -> drawTitleScreen(w, h);
            case CREATE -> drawCreateScreen(w, h);
            case MULTIPLAYER -> drawMultiplayerScreen(w, h);
            case OPTIONS -> drawOptionsScreen(w, h);
            case KEYS -> drawKeysScreen(w, h);
            default -> { }
        }
        ui.flush();
    }

    /** Vanilla blocky MINECRAFT logo sprite, text fallback. */
    private void drawLogo(int w) {
        if (sTitle == null) sTitle = SpriteTexture.get("/assets/gui/title_logo.png");
        if (sTitle != null) {
            float lw = Math.min(274, w - 20);
            float lh = lw * sTitle.height / sTitle.width;   // 1024x256 = 4:1
            ui.flush();
            ui.drawSprite(sTitle, (w - lw) / 2f, 20, lw, lh, 1f);
            ui.flush();
            return;
        }
        String title = "ATLASCRAFT";
        float sc = 4.4f;
        float tw = ui.textWidth(title, sc);
        float x = (w - tw) / 2f;
        float y = 24;
        for (int i = 5; i >= 1; i--) {
            ui.text(x, y + i, title, sc, 0.16f, 0.16f, 0.18f, 1);
        }
        ui.text(x + 1, y + 1, title, sc, 0.45f, 0.45f, 0.47f, 1);
        ui.text(x, y, title, sc, 0.87f, 0.87f, 0.88f, 1);
    }

    private void drawTitleScreen(int w, int h) {
        drawLogo(w);

        // yellow splash text: rotated, pulsing, anchored to the logo's
        // bottom-right corner like the classic menu (it used to be centered
        // on the screen edge and cut straight through the middle letters).
        float pulse = 1.0f + 0.06f * (float) Math.sin(simSeconds * 5.0);
        float angle = -20f + 2.5f * (float) Math.sin(simSeconds * 0.9);
        float logoW = Math.min(274, w - 20);           // matches drawLogo()
        float logoH = sTitle != null ? logoW * sTitle.height / sTitle.width : 48;
        float sx = w / 2f + logoW / 2f - 34;           // text left edge near the corner
        float sy = 62;
        float rawW = ui.textWidth(splash, 1.0f);
        float sc = Math.min(1.4f * pulse, Math.max(0.8f, (w - 6 - sx) / rawW));
        ui.textRotated(sx, sy, splash, sc, angle,
                1.0f, 1.0f, 0.16f, 1.0f);
        ui.flush();

        // main menu buttons (classic: 200 x 20, gap 4). They start below the
        // logo sprite (bottom + 12) and otherwise sit vertically centered -
        // on 240-high GUI screens the centered stack used to run into the
        // logo sprite's lower half.
        float bw = 200, bh = h_BUTTON, gap = 4;
        float x = (w - bw) / 2f;
        float y = Math.max(h / 2f - 50, 20 + logoH + 12);
        // explicit ids: the disabled "Realms" button must NOT consume an id
        // (the old implicit overload shifted Options/Quit to ids 4/5 while the
        // input handler still expected 3/4, so clicking "Options..." quit the game)
        menuButton(ui, x, y, bw, bh, "Singleplayer", true, 1);
        menuButton(ui, x, y + (bh + gap), bw, bh, "Multiplayer", true, 2);
        menuButton(ui, x, y + 2 * (bh + gap), bw, bh, "Realms", false, 5);
        float y4 = y + 3 * (bh + gap);
        menuButton(ui, x, y4, 98, bh, "Options...", true, 3);
        menuButton(ui, x + 102, y4, 98, bh, "Quit Game", true, 4);

        // footer strings (classic layout)
        String left = "AtlasCraft 2.6";
        ui.text(4, h - 12, left, 1.0f, 0, 0, 0, 0.6f);
        ui.text(3, h - 13, left, 1.0f, 1, 1, 1, 0.8f);
        String right = "Not affiliated with Mojang or Microsoft";
        float rw = ui.textWidth(right, 1.0f);
        ui.text(w - rw - 3, h - 13, right, 1.0f, 1, 1, 1, 0.8f);
        ui.flush();
    }

    private void drawCreateScreen(int w, int h) {
        // Everything on this screen is stacked with a measured vertical
        // budget (~230 GUI px) and the stack is centered vertically, so all
        // buttons stay on screen at every GUI scale. "Load Last Save" and
        // "Back" share one row; the old layout pushed "Back" off the bottom
        // of 240-high GUI screens.
        float bw = 300, bh = h_BUTTON;
        float x = (w - bw) / 2f;

        boolean tall = h >= 320;
        float titleY;
        if (tall) {
            titleY = h * 0.10f;
            ui.textCentered(titleY + 1, "Create New World", 2.0f, 0, 0, 0, 0.7f);
            ui.textCentered(titleY, "Create New World", 2.0f, 1, 1, 1, 0.95f);
        } else {
            titleY = 8;
            ui.textCentered(titleY + 1, "Create New World", 1.6f, 0, 0, 0, 0.7f);
            ui.textCentered(titleY, "Create New World", 1.6f, 1, 1, 1, 0.95f);
        }
        // measured stack height: labels+fields (2x30) + mode row (30) +
        // difficulty row (30) + hint (13) + create (24) + bottom row (24)
        float stackH = 212;
        float y = Math.max(titleY + (tall ? 34 : 20),
                (h - stackH) / 2f);

        // ---- world name (REQUIRED) -------------------------------------------
        ui.text(x, y, "World Name (required)", 1.0f, 0.9f, 0.9f, 0.9f, 0.95f);
        y += 12;
        menuInputField(ui, x, y, bw, bh, nameInput.toString(),
                nameInput.length() == 0 ? "My World" : "", createFocus == 0);
        createNameRect = new float[] {x, y, bw, bh};
        y += bh + 6;

        // ---- seed (OPTIONAL) ---------------------------------------------------
        ui.text(x, y, "World Seed (optional, empty = random)", 1.0f, 0.9f, 0.9f, 0.9f, 0.95f);
        y += 12;
        menuInputField(ui, x, y, bw, bh, seedInput.toString(),
                "text or numbers", createFocus == 1);
        createSeedRect = new float[] {x, y, bw, bh};
        y += bh + 10;

        // ---- game mode toggle: two half-width buttons ---------------------------
        ui.text(x, y, "Game Mode", 1.0f, 0.9f, 0.9f, 0.9f, 0.95f);
        y += 11;
        float halfW = (bw - 4) / 2f;
        menuButton(ui, x, y, halfW, bh,
                (createMode == GameMode.SURVIVAL ? ">> " : "") + "Survival", true, 4);
        menuButton(ui, x + halfW + 4, y, halfW, bh,
                (createMode == GameMode.CREATIVE ? ">> " : "") + "Creative", true, 5);
        y += bh + 5;

        // ---- difficulty: 4 buttons in a row -------------------------------------
        ui.text(x, y, "Difficulty", 1.0f, 0.9f, 0.9f, 0.9f, 0.95f);
        y += 11;
        float qw = (bw - 12) / 4f;
        String[] dlabels = {"Peaceful", "Easy", "Normal", "Hard"};
        for (int i = 0; i < 4; i++) {
            String mark = createDifficulty == Difficulty.values()[i] ? ">> " : "";
            menuButton(ui, x + i * (qw + 4), y, qw, bh,
                    mark + (qw < 62 && dlabels[i].length() > 6
                            ? dlabels[i].substring(0, 6) : dlabels[i]), true, 6 + i);
        }
        y += bh + 4;
        String dHint = switch (createDifficulty) {
            case PEACEFUL -> "Peaceful: no monsters, no hunger, fast healing";
            case EASY -> "Easy: monsters deal 30% less damage";
            case NORMAL -> "Normal: the classic balance";
            case HARD -> "Hard: monsters deal 40% more, starving kills";
        };
        ui.textCentered(y + 1, dHint, 1.0f, 0.62f, 0.66f, 0.72f, 0.9f);
        y += 13;

        boolean canCreate = !nameInput.toString().trim().isEmpty();
        menuButton(ui, x, y, bw, bh,
                canCreate ? "Create New World" : "Enter a World Name to Create",
                canCreate, 1);
        y += bh + 4;
        // "Load Last Save" and "Back" share the last row so nothing runs
        // past the bottom edge on 240-high GUI screens
        menuButton(ui, x, y, halfW, bh, "Load Last Save", SaveManager.saveExists(), 2);
        menuButton(ui, x + halfW + 4, y, halfW, bh, "Back", true, 3);
        ui.flush();
    }

    private void drawMultiplayerScreen(int w, int h) {
        boolean compact = h < 320;
        if (compact) {
            ui.textCentered(6, "Multiplayer", 1.6f, 0, 0, 0, 0.7f);
            ui.textCentered(5, "Multiplayer", 1.6f, 1, 1, 1, 0.95f);
        } else {
            ui.textCentered(h * 0.16f + 1, "Multiplayer", 2.0f, 0, 0, 0, 0.7f);
            ui.textCentered(h * 0.16f, "Multiplayer", 2.0f, 1, 1, 1, 0.95f);
            ui.textCentered(h * 0.16f + 20, "Host a LAN world, or join a friend on the same network",
                    1.0f, 0.85f, 0.85f, 0.85f, 0.9f);
        }

        float bw = 300, bh = h_BUTTON;
        float x = (w - bw) / 2f;
        float y = compact ? 26 : h / 2f - 66;
        ui.text(x, y, "Server address (host:port)", 1.0f, 0.9f, 0.9f, 0.9f, 0.95f);
        y += 12;
        menuInputField(ui, x, y, bw, bh, addrInput.toString(),
                "e.g. 192.168.1.20:25565", true);
        y += bh + 8;
        menuButton(ui, x, y, bw, bh, "Host New World (LAN)", true);
        y += bh + 4;
        menuButton(ui, x, y, bw, bh, "Join Server", true);
        y += bh + 4;
        menuButton(ui, x, y, bw, bh, "Back", true);
        ui.textCentered(y + bh + 12,
                "Host first, then share your IP; both players need this game on the same network",
                1.0f, 0.7f, 0.72f, 0.8f, 0.85f);
        ui.flush();
    }

    private void drawOptionsScreen(int w, int h) {
        Options o = Options.get();
        boolean compact = h < 320;   // GUI scale 3 on small windows: no title, tight rows
        if (!compact) {
            ui.textCentered(h * 0.16f + 1, "Options", 2.0f, 0, 0, 0, 0.7f);
            ui.textCentered(h * 0.16f, "Options", 2.0f, 1, 1, 1, 0.95f);
        }

        float bw = 300, bh = h_BUTTON, gap = 4;
        float x = (w - bw) / 2f;
        if (optionsPage == 0) {
            // ---- page 0: video / controls ----
            float y = compact ? 10 : h / 2f - 84;
            menuSlider(ui, SLIDER_RD, x, y, bw, "Render Distance", Options.RD_MIN,
                    Options.RD_MAX, o.renderDistance(), o.renderDistance() + " chunks");
            y += bh + gap;
            menuSlider(ui, SLIDER_FOV, x, y, bw, "FOV", Options.FOV_MIN,
                    Options.FOV_MAX, o.fovDeg(),
                    String.format(java.util.Locale.ROOT, "%.0f", o.fovDeg()));
            y += bh + gap;
            menuSlider(ui, SLIDER_SENS, x, y, bw, "Mouse Sensitivity", Options.SENS_MIN,
                    Options.SENS_MAX, o.mouseSens(),
                    String.format(java.util.Locale.ROOT, "%.0f%%", (o.mouseSens() - Options.SENS_MIN)
                            / (Options.SENS_MAX - Options.SENS_MIN) * 100));
            y += bh + gap;
            float halfW = (bw - gap) / 2f;
            menuButton(ui, x, y, halfW, bh, o.guiScaleLabel(), true);            // id 1
            menuButton(ui, x + halfW + gap, y, halfW, bh,
                    "Fullscreen: " + (o.fullscreen() ? "ON" : "OFF"), true);     // id 2
            y += bh + gap;
            menuButton(ui, x, y, halfW, bh,
                    "Invert Y: " + (o.invertY() ? "ON" : "OFF"), true);          // id 3
            menuButton(ui, x + halfW + gap, y, halfW, bh,
                    "VSync: " + (o.vsync() ? "ON" : "OFF"), true);               // id 4
            y += bh + gap;
            menuButton(ui, x, y, halfW, bh, "Sound Options...", true);           // id 5
            menuButton(ui, x + halfW + gap, y, halfW, bh, "Key Bindings...", true); // id 6
            y += bh + gap;
            menuButton(ui, x, y, halfW, bh, o.graphicsLabel(), true);            // id 7
            menuButton(ui, x + halfW + gap, y, halfW, bh,
                    "Show FPS: " + (o.showFps() ? "ON" : "OFF"), true);          // id 8
            y += bh + gap;
            menuButton(ui, x, y, halfW, bh, o.viewBobbingLabel(), true, 10);
            menuButton(ui, x + halfW + gap, y, halfW, bh, "Done", true, 9);
            if (!compact) {
                ui.textCentered(y + bh + 16,
                        "F11 toggles fullscreen anywhere  -  settings save to options.txt",
                        1.0f, 0.7f, 0.72f, 0.8f, 0.85f);
            }
        } else {
            // ---- page 1: sound ----
            float y = compact ? 10 : h / 2f - 120;
            menuSlider(ui, SLIDER_MASTER, x, y, bw, "Master Volume", 0, 1,
                    o.masterVolume(), o.muteAll() ? "MUTED" : o.volumeLabel(o.masterVolume()));
            y += bh + gap;
            menuSlider(ui, SLIDER_MUSIC, x, y, bw, "Music", 0, 1,
                    o.musicVolume(), o.volumeLabel(o.musicVolume()));
            y += bh + gap;
            menuSlider(ui, SLIDER_WEATHER, x, y, bw, "Weather", 0, 1,
                    o.weatherVolume(), o.volumeLabel(o.weatherVolume()));
            y += bh + gap;
            menuSlider(ui, SLIDER_BLOCKS, x, y, bw, "Blocks", 0, 1,
                    o.blocksVolume(), o.volumeLabel(o.blocksVolume()));
            y += bh + gap;
            menuSlider(ui, SLIDER_PLAYERS, x, y, bw, "Players", 0, 1,
                    o.playersVolume(), o.volumeLabel(o.playersVolume()));
            y += bh + gap;
            menuSlider(ui, SLIDER_AMBIENT, x, y, bw, "Ambient", 0, 1,
                    o.ambientVolume(), o.volumeLabel(o.ambientVolume()));
            y += bh + gap;
            float third = (bw - 2 * gap) / 3f;
            menuButton(ui, x, y, third, bh,
                    "Mute: " + (o.muteAll() ? "ON" : "OFF"), true);               // id 1
            menuButton(ui, x + third + gap, y, third, bh,
                    "Video Options...", true);                                     // id 2
            menuButton(ui, x + 2 * (third + gap), y, third, bh, "Done", true);      // id 3
            if (!compact) {
                ui.textCentered(y + bh + 16,
                        "Footsteps, mining, weather and music all follow these volumes",
                        1.0f, 0.7f, 0.72f, 0.8f, 0.85f);
            }
        }
        ui.flush();
    }

    /** Key Bindings screen: click an action, then press the new key. */
    private void drawKeysScreen(int w, int h) {
        Options o = Options.get();
        boolean compact = h < 320;
        if (!compact) {
            ui.textCentered(h * 0.14f + 1, "Key Bindings", 2.0f, 0, 0, 0, 0.7f);
            ui.textCentered(h * 0.14f, "Key Bindings", 2.0f, 1, 1, 1, 0.95f);
        }

        String[] actions = actionsForBindings();
        float colW = 210, gap = 4;
        float x0 = (w - colW * 2 - gap) / 2f;
        float y = compact ? 8 : h / 2f - 74;
        for (int i = 0; i < actions.length; i++) {
            float bx = x0 + (i % 2) * (colW + gap);
            float by = y + (i / 2) * (h_BUTTON + gap);
            String label = actionLabel(actions[i]);
            boolean capturing = actions[i].equals(rebindingAction);
            String btnText = capturing ? "> press key <" : Options.keyName(o.key(actions[i]));
            menuButton(ui, bx, by, colW, h_BUTTON, label + ": " + btnText, !capturing);
        }
        float bx2 = x0;
        float by2 = y + (actions.length + 1) / 2 * (h_BUTTON + gap);
        menuButton(ui, bx2, by2, colW, h_BUTTON, "Reset All", true);                    // N+1
        menuButton(ui, bx2 + colW + gap, by2, colW, h_BUTTON, "Done", true);            // N+2
        if (!compact) {
            ui.textCentered(by2 + h_BUTTON + 16,
                    "Click an action, then press the new key (ESC cancels)",
                    1.0f, 0.7f, 0.72f, 0.8f, 0.85f);
        }
        ui.flush();
    }
}
