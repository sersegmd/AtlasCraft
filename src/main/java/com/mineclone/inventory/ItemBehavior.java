package com.mineclone.inventory;

import com.mineclone.Config;
import com.mineclone.Game;
import com.mineclone.entity.ArrowEntity;
import com.mineclone.entity.Entity;
import com.mineclone.entity.FishingHook;
import com.mineclone.entity.ItemEntity;
import com.mineclone.entity.Mob;
import com.mineclone.entity.TridentEntity;
import com.mineclone.player.Player;
import com.mineclone.player.Vitals;
import com.mineclone.render.Particles;
import com.mineclone.world.Block;
import com.mineclone.world.World;
import com.mineclone.audio.SoundManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * R3-B central use-item dispatcher + the per-frame item systems.
 *
 * Game integration is designed as a PURE-DATA collaborator: {@link #useItem}
 * never reaches into Game state - it returns a {@link UseResult} the Game
 * right-click patch applies (consume item, wear tool, spawn entity, sound,
 * open container/book). The per-frame systems run through ONE call,
 * {@link #tickAll}, that Game makes once per update tick (see the R3-B
 * integration patch list in the report).
 *
 * Owns these systems:
 *  - TRIDENT throw + Riptide launch (entity: TridentEntity),
 *  - CROSSBOW charge/load/fire + Multishot,
 *  - SHIELD raise/block math (front 60 degree cone, durability wear),
 *  - ELYTRA glide physics + the elytra_loop named sound + fall-damage gate,
 *  - FIREWORK_ROCKET ground launch + elytra boost (entity: FireworkEntity),
 *  - FISHING_ROD cast/bite/reel (entity: FishingHook),
 *  - DYES: recolor wool / stained glass under the crosshair,
 *  - BRUSH: 3-stage archaeology on Suspicious Sand (sherds + rare bonus),
 *  - CAMPFIRE cooking: raw food placed on a campfire pops cooked after 15 s,
 *  - BACKPACK / WRITABLE_BOOK / WRITTEN_BOOK open requests,
 *  - ENDER chest: the single global per-world 27-slot inventory.
 */
public final class ItemBehavior {
    private ItemBehavior() {
    }

    // ---- Ender chest: ONE global per-world inventory --------------------------
    public static final ItemStack[] ENDER = new ItemStack[27];
    static {
        java.util.Arrays.fill(ENDER, ItemStack.EMPTY);
    }

    /** Set true by the SaveManager EXT5 patch once extended stacks persist. */
    public static boolean EXT5_APPLIED = false;

    // ---- R3 entity list (tridents / fishing hooks / fireworks) ----------------
    //  tickAll() advances these entities; the render patch iterates entities().
    private static final List<Entity> R3_ENTITIES = new ArrayList<>();

    /** Live R3 entities (tridents, bobbers, fireworks) for the render pass. */
    public static List<Entity> entities() {
        return R3_ENTITIES;
    }

    // ---- Use result -----------------------------------------------------------

    /** Everything a use-click can ask the Game patch to do. */
    public static final class UseResult {
        public boolean consumed;        // click handled: skip the place-block path
        public boolean consumeItem;     // survival: eat one of the held stack
        public boolean wearTool;        // survival: held tool takes 1 durability
        public int consumeAmmo;         // consume one item of this id (0 = none)
        public boolean swing;           // trigger the hand-swing animation
        public String toast;            // HUD toast line (null = none)
        public String sound;            // self sound (PLAYERS channel, null = none)
        public float soundVol = 0.8f;
        public String sound3D;          // world-positioned sound (PLAYERS channel)
        public double sx, sy, sz;       // position for sound3D
        public ItemStack[] container;   // container to open (backpack / ender)
        public boolean openContainer;
        public boolean openBook;        // open the book GUI (edit or read)
        public boolean bookReadOnly;
        public ItemStack equipChest;    // put this stack into the chest armor slot
        public boolean splash;          // spawn a water splash at the player

        public static UseResult none() {
            return new UseResult();
        }
    }

    /** Result of the shield block math (pure, qa-tested). */
    public static final class BlockResult {
        public boolean blocked;
        public int dmg;                 // damage remaining after the block
        public ItemStack shieldAfter;   // worn shield after the hit (null = keep)

        public boolean fullBlocked() {
            return blocked && dmg <= 0;
        }
    }

    // ---- Dispatcher -----------------------------------------------------------

    /**
     * Which ids the dispatcher handles (Game patch calls this as a cheap
     * fall-through guard before useItem). The overload also routes food held
     * over a campfire so the eat branch never swallows the click.
     */
    public static boolean handles(int id) {
        return switch (id) {
            case Items.TRIDENT, Items.CROSSBOW, Items.SHIELD, Items.ELYTRA,
                 Items.FIREWORK_ROCKET, Items.FISHING_ROD, Items.WRITABLE_BOOK,
                 Items.WRITTEN_BOOK, Items.BACKPACK, Items.BRUSH -> true;
            default -> id >= Items.DYE_WHITE && id <= Items.DYE_BLACK;
        };
    }

    /** Target-aware guard (campfire cooking needs non-R3 food ids too). */
    public static boolean handles(int id, int targetBlock) {
        return handles(id)
                || (targetBlock == Block.CAMPFIRE && cookResult(id) != 0);
    }

    /** Contract entry point (no inventory / target context). */
    public static boolean useItem(Game g, World w, Player p, int itemId, ItemStack held) {
        return useItem(g, w, p, null, itemId, held, false,
                0, 0, 0, Block.AIR).consumed;
    }

    /**
     * Full dispatcher. {@code survival} mirrors GameMode.consumesBlocks.
     * The crosshair target is passed as plain ints (World.Hit is not
     * constructible outside the world package): {@code tblock == Block.AIR}
     * means "no target". Returns a fresh UseResult (click path only).
     */
    public static UseResult useItem(Game g, World w, Player p, Inventory inv,
                                    int itemId, ItemStack held, boolean survival,
                                    int tx, int ty, int tz, int tblock) {
        UseResult r = new UseResult();
        switch (itemId) {
            case Items.TRIDENT -> useTrident(w, p, held, r);
            case Items.CROSSBOW -> useCrossbow(inv, p, held, r, survival);            case Items.SHIELD -> {
                shieldBreather = false;      // a fresh click re-arms the shield
                shieldHoldT = 0;
                shieldYaw = p.yaw;
                shieldStack = held;
                r.consumed = true;
            }
            case Items.ELYTRA -> {
                r.consumed = true;
                r.equipChest = held;
            }
            case Items.FIREWORK_ROCKET -> useFirework(w, p, held, r, survival);
            case Items.FISHING_ROD -> useFishingRod(w, p, inv, held, r, survival);
            case Items.WRITABLE_BOOK -> {
                r.consumed = true;
                r.openBook = true;
                r.bookReadOnly = false;
            }
            case Items.WRITTEN_BOOK -> {
                r.consumed = true;
                r.openBook = true;
                r.bookReadOnly = true;
            }
            case Items.BACKPACK -> {
                r.consumed = true;
                r.openContainer = true;
                r.container = held.openContainer();
            }
            case Items.BRUSH -> useBrush(w, tx, ty, tz, tblock, r);
            default -> {
                // campfire cooking: raw food on a campfire starts a 15 s cook
                if (tblock == Block.CAMPFIRE && cookResult(held.id) != 0) {
                    COOKING.put(World.packPos(tx, ty, tz),
                            new CookJob(held.id, CAMPFIRE_COOK_SECONDS));
                    r.consumed = true;
                    r.consumeItem = true;
                    r.toast = "Cooking " + Items.nameOf(cookResult(held.id)) + "...";
                    r.swing = true;
                } else if (itemId >= Items.DYE_WHITE && itemId <= Items.DYE_BLACK) {
                    useDye(w, tx, ty, tz, tblock, itemId, r);
                }
            }
        }
        return r;
    }

    // ---- Trident ---------------------------------------------------------------

    private static void useTrident(World w, Player p, ItemStack held, UseResult r) {
        // Riptide 1-3: in water the trident launches the PLAYER instead of flying
        if (held.enchantId == ItemStack.ENCH_RIPTIDE && p.inWater) {
            int lvl = Math.max(1, held.enchantLevel);
            double[] d = p.lookDir();
            double sp = 8.0 + 2.5 * lvl;
            p.vx += d[0] * sp;
            p.vz += d[2] * sp;
            p.vy = Math.max(p.vy, 3.4 + 0.4 * lvl);
            r.consumed = true;
            r.sound = "trident_riptide";
            r.soundVol = 1.0f;
            r.splash = true;
            return;
        }
        double[] d = p.lookDir();
        int loyalty = held.enchantId == ItemStack.ENCH_LOYALTY
                ? Math.max(1, held.enchantLevel) : 0;
        boolean channeling = held.enchantId == ItemStack.ENCH_CHANNELING;
        TridentEntity t = new TridentEntity(
                p.eyeX() + d[0] * 0.4, p.eyeY() - 0.06 + d[1] * 0.4,
                p.eyeZ() + d[2] * 0.4,
                d[0] * TridentEntity.THROW_SPEED, d[1] * TridentEntity.THROW_SPEED + 1.2,
                d[2] * TridentEntity.THROW_SPEED,
                p, loyalty, channeling);
        t.carried = held.copy();       // thrown stack comes back on pickup
        R3_ENTITIES.add(t);
        r.consumed = true;
        r.consumeItem = true;          // survival throws the actual item
        r.sound = "trident_throw";
        r.soundVol = 1.0f;
        r.swing = true;
    }

    // ---- Crossbow ---------------------------------------------------------------

    private static ItemStack chargeStack = null;
    private static float chargeT = 0;
    private static boolean chargeMiddlePlayed = false;

    /** Crossbow load time (task spec: ~1.5 s). */
    public static final float CROSSBOW_LOAD_SECONDS = 1.5f;

    private static void useCrossbow(Inventory inv, Player p, ItemStack held, UseResult r,
                                    boolean survival) {
        if (held.charged) {
            fireCrossbow(inv, p, held, r, survival);
            return;
        }
        if (chargeStack != null && chargeStack != held) {
            // switched items mid-load: cancel
            chargeStack = null;
            chargeT = 0;
        }
        if (chargeStack == null) {
            chargeStack = held;
            chargeT = 0;
            chargeMiddlePlayed = false;
            r.consumed = true;
            r.sound = "crossbow_load_start";
            r.soundVol = 0.8f;
        }
        // holding right-click with a loading crossbow consumes the click
        r.consumed = true;
    }

    private static void fireCrossbow(Inventory inv, Player p, ItemStack held, UseResult r,
                                      boolean survival) {
        int ammoId = 0;
        int variant = ArrowEntity.VARIANT_PLAIN;
        if (inv != null) {
            for (ItemStack s : inv.slots) {
                if (s.isEmpty()) continue;
                if (s.id == Items.ARROW || s.id == Items.SPECTRAL_ARROW
                        || s.id == Items.POISON_ARROW) {
                    ammoId = s.id;
                    variant = arrowVariantOf(s.id);
                    break;
                }
            }
        }
        double[] d = p.lookDir();
        double speed = 32.0;   // 1.5x the bow's mid-charge release speed
        int shots = 1;
        if (held.enchantId == ItemStack.ENCH_MULTISHOT) {
            shots = Math.max(1, held.enchantLevel) + 1;   // level L fires L+1 bolts
        }
        for (int i = 0; i < shots; i++) {
            // small spread for multishot: +/- 6 degrees per extra bolt
            double yawOff = shots == 1 ? 0
                    : Math.toRadians((i - (shots - 1) / 2.0) * 6.0);
            double cy = Math.cos(yawOff), sy = Math.sin(yawOff);
            double dx = d[0] * cy - d[2] * sy;
            double dz = d[0] * sy + d[2] * cy;
            R3_ENTITIES.add(new ArrowEntity(
                    p.eyeX() + dx * 0.35, p.eyeY() - 0.08 + d[1] * 0.35,
                    p.eyeZ() + dz * 0.35,
                    dx * speed, d[1] * speed, dz * speed,
                    6, variant));
        }
        held.charged = false;
        r.consumed = true;
        r.consumeAmmo = ammoId;
        r.sound = "crossbow_shoot";
        r.soundVol = 0.9f;
        r.swing = true;
        r.wearTool = survival;
    }

    /** Arrow variant for an ammo id (0 plain, 1 spectral, 2 poison). */
    public static int arrowVariantOf(int ammoId) {
        if (ammoId == Items.SPECTRAL_ARROW) return ArrowEntity.VARIANT_SPECTRAL;
        if (ammoId == Items.POISON_ARROW) return ArrowEntity.VARIANT_POISON;
        return ArrowEntity.VARIANT_PLAIN;
    }

    // ---- Firework rocket ---------------------------------------------------------

    /** A launched firework rocket (ground launch or elytra boost visual). */
    public static final class FireworkEntity extends Entity {
        public double fuse = 1.0 + Math.random() * 0.4;   // explodes in 1-1.4 s
        public double prevX, prevY, prevZ;

        public FireworkEntity(double x, double y, double z, double vx, double vy, double vz) {
            this.x = x; this.y = y; this.z = z;
            this.vx = vx; this.vy = vy; this.vz = vz;
            width = 0.2;
            height = 0.3;
        }

        @Override
        public void update(World world, double dt) {
            age += dt;
            prevX = x; prevY = y; prevZ = z;
            // trail puff every other tick
            if (((int) (age * 60)) % 2 == 0) {
                FX_QUEUE.add(new double[] {x, y, z, FX_TRAIL});
            }
            vy -= Config.GRAVITY * 0.18 * dt;    // rockets rise, slight arc
            vy = Math.max(vy, -3.0);
            double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
            if (world.isSolid((int) Math.floor(nx), (int) Math.floor(ny), (int) Math.floor(nz))) {
                dead = true;
                FX_QUEUE.add(new double[] {x, y, z, FX_BLAST});
                return;
            }
            x = nx; y = ny; z = nz;
            fuse -= dt;
            if (fuse <= 0) {
                dead = true;
                FX_QUEUE.add(new double[] {x, y, z, FX_BLAST});
            }
        }
    }

    /** FX queue kinds. */
    static final int FX_TRAIL = 0;
    static final int FX_BLAST = 1;
    /** Firework particle/sound events drained by tickAll: {x, y, z, kind}. */
    static final List<double[]> FX_QUEUE = new ArrayList<>();

    private static void useFirework(World w, Player p, ItemStack held, UseResult r,
                                    boolean survival) {
        double[] d = p.lookDir();
        if (gliding) {
            // elytra boost: impulse along the look vector + the rocket streaks
            p.vx += d[0] * 3.4;
            p.vy += d[1] * 3.4 + 0.4;
            p.vz += d[2] * 3.4;
            R3_ENTITIES.add(new FireworkEntity(
                    p.eyeX() + d[0] * 0.6 - d[0], p.eyeY() - 0.2, p.eyeZ() + d[2] * 0.6 - d[2],
                    d[0] * 2.0, d[1] * 2.0, d[2] * 2.0));
            pendingElytraWear = true;
        } else {
            R3_ENTITIES.add(new FireworkEntity(
                    p.x, p.y + 0.4, p.z,
                    0, 2.6, 0));   // ground launch: straight up
        }
        r.consumed = true;
        r.consumeItem = true;
        r.sound = "firework_launch";
        r.soundVol = 0.9f;
        r.swing = true;
    }

    // ---- Fishing rod ---------------------------------------------------------------

    private static FishingHook activeHook = null;

    private static void useFishingRod(World w, Player p, Inventory inv, ItemStack held,
                                      UseResult r, boolean survival) {
        if (activeHook != null && activeHook.dead) activeHook = null;
        if (activeHook == null) {
            // ---- cast ----
            double[] d = p.lookDir();
            FishingHook hook = new FishingHook(
                    p.eyeX() + d[0] * 0.4, p.eyeY() - 0.1 + d[1] * 0.4,
                    p.eyeZ() + d[2] * 0.4,
                    d[0] * FishingHook.CAST_SPEED, d[1] * FishingHook.CAST_SPEED + 2.2,
                    d[2] * FishingHook.CAST_SPEED,
                    p, held.enchantId == ItemStack.ENCH_LUCK_SEA
                            ? Math.max(0, held.enchantLevel) : 0);
            activeHook = hook;
            R3_ENTITIES.add(hook);
            r.consumed = true;
            r.sound = "bobber_cast";
            r.soundVol = 0.9f;
            r.swing = true;
            r.wearTool = survival;
            return;
        }
        // ---- reel in ----
        int[] loot = activeHook.reel(held);
        r.consumed = true;
        r.sound = "bobber_retrieve";
        r.soundVol = 0.8f;
        r.swing = true;
        r.wearTool = survival;
        if (loot != null) {
            ItemEntity drop = new ItemEntity(loot[0], loot[1],
                    activeHook.x, activeHook.y + 0.2, activeHook.z);
            // fly toward the player (fish_swim), overriding the scatter spawn
            double dx = p.x - activeHook.x, dz = p.z - activeHook.z;
            double len = Math.max(0.1, Math.sqrt(dx * dx + dz * dz));
            drop.vx = dx / len * 3.0;
            drop.vy = 3.0;
            drop.vz = dz / len * 3.0;
            R3_ENTITIES.add(drop);
            r.sound = "fish_swim";
        }
        activeHook = null;
    }

    // ---- Brush (archaeology) ---------------------------------------------------------

    /** Brush stage per suspicious-sand cell: {stage, lastBrushMillis}. */
    private static final Map<Long, int[]> BRUSH_STAGE = new HashMap<>();
    private static final long BRUSH_CLICK_COOLDOWN_MS = 420;

    private static void useBrush(World w, int tx, int ty, int tz, int tblock, UseResult r) {
        if (tblock != Block.SUSPICIOUS_SAND) return;
        long key = World.packPos(tx, ty, tz);
        long now = System.currentTimeMillis();
        int[] st = BRUSH_STAGE.computeIfAbsent(key, k -> new int[] {0, 0});
        if (now - st[1] < BRUSH_CLICK_COOLDOWN_MS) {
            r.consumed = true;          // spam click: consumed but no progress
            return;
        }
        st[1] = (int) now;
        st[0]++;
        r.consumed = true;
        r.wearTool = true;              // 64-use brush wears per stage
        r.sound3D = "brush";
        r.soundVol = 0.8f;
        r.sx = tx + 0.5;
        r.sy = ty + 0.5;
        r.sz = tz + 0.5;
        r.swing = true;
        if (st[0] >= 3) {
            BRUSH_STAGE.remove(key);
            w.setBlock(tx, ty, tz, Block.AIR);
            R3_ENTITIES.add(new ItemEntity(Items.POTTERY_SHERD, 1,
                    tx + 0.5, ty + 0.6, tz + 0.5));
            if (Math.random() < 0.10) {   // rare archaeology bonus
                R3_ENTITIES.add(new ItemEntity(
                        Math.random() < 0.5 ? Items.DIAMOND : Items.EMERALD, 1,
                        tx + 0.5, ty + 0.8, tz + 0.5));
            }
            r.sound3D = "brush_complete";
            r.soundVol = 1.0f;
            com.mineclone.data.VanillaData.triggerAdvancement("r3/archaeologist");
        }
    }

    // ---- Dyes -------------------------------------------------------------------------

    /** Wool block per dye (dye index order = Items.DYE_IDS). */
    private static final int[] WOOL_BY_DYE = {
            Block.WOOL_WHITE, Block.WOOL_ORANGE, Block.WOOL_MAGENTA,
            Block.WOOL_LT_BLUE, Block.WOOL_YELLOW, Block.WOOL_LIME,
            Block.WOOL_PINK, Block.WOOL_GRAY, Block.WOOL_LT_GRAY,
            Block.WOOL_CYAN, Block.WOOL_PURPLE, Block.WOOL_BLUE,
            Block.WOOL_BROWN, Block.WOOL_GREEN, Block.WOOL_RED, Block.WOOL_BLACK
    };
    /** Stained glass runs 130..145 in the SAME dye order. */
    public static final int STAINED_GLASS_BASE = Block.STAINED_GLASS_WHITE; // 130

    /** Index of a dye id in Items.DYE_IDS (-1 = not a dye). */
    public static int dyeIndexOf(int dyeId) {
        int[] ids = Items.DYE_IDS;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == dyeId) return i;
        }
        return -1;
    }

    /** Pure mapping: dye id -> the wool block it produces (-1 = none). */
    public static int dyeTargetWool(int dyeId) {
        int i = dyeIndexOf(dyeId);
        return i < 0 ? -1 : WOOL_BY_DYE[i];
    }

    /** Pure mapping: dye id -> the stained-glass block it produces (-1 = none). */
    public static int dyeTargetGlass(int dyeId) {
        int i = dyeIndexOf(dyeId);
        return i < 0 ? -1 : STAINED_GLASS_BASE + i;
    }

    private static void useDye(World w, int tx, int ty, int tz, int tblock,
                               int dyeId, UseResult r) {
        int tb = tblock;
        int replacement = -1;
        if (isWoolBlock(tb)) {
            int want = dyeTargetWool(dyeId);
            if (want >= 0 && want != tb) replacement = want;
        } else if (tb >= STAINED_GLASS_BASE && tb <= Block.STAINED_GLASS_BLACK) {
            int want = dyeTargetGlass(dyeId);
            if (want >= 0 && want != tb) replacement = want;
        }
        if (replacement < 0) return;
        w.setBlock(tx, ty, tz, replacement);
        r.consumed = true;
        r.consumeItem = true;
        r.sound3D = "place_" + Block.soundMat(replacement);
        r.soundVol = 0.6f;
        r.sx = tx + 0.5;
        r.sy = ty + 0.5;
        r.sz = tz + 0.5;
        r.swing = true;
    }

    /** The 8 classic wools (80..87) + the 8 R3 wools (288..295). */
    public static boolean isWoolBlock(int id) {
        return (id >= Block.WOOL_WHITE && id <= Block.WOOL_BLACK)
                || (id >= Block.WOOL_MAGENTA && id <= Block.WOOL_BROWN);
    }

    // ---- Campfire cooking ---------------------------------------------------------------

    /** Raw -> cooked mapping for campfire cooking (no new item ids needed). */
    public static int cookResult(int rawId) {
        return switch (rawId) {
            case Block.PORKCHOP -> Block.COOKED_PORKCHOP;
            case Block.BEEF -> Block.STEAK;
            case Block.CHICKEN -> Block.COOKED_CHICKEN;
            case Block.MUTTON -> Block.COOKED_MUTTON;
            case Block.POTATO -> Block.BAKED_POTATO;
            default -> 0;
        };
    }

    /** Seconds one campfire cook takes (task spec: 15 s). */
    public static final float CAMPFIRE_COOK_SECONDS = 15.0f;

    private static final class CookJob {
        final int foodId;
        float left;
        CookJob(int foodId, float left) { this.foodId = foodId; this.left = left; }
    }

    private static final Map<Long, CookJob> COOKING = new HashMap<>();

    /** Inverse of {@link World#packPos} (World keeps its unpacker private). */
    static int unpackX(long k) {
        long v = (k >> 38) & 0x3FFFFFFL;
        return (int) (v >= 0x2000000L ? v - 0x4000000L : v);
    }

    static int unpackY(long k) {
        return (int) (k & 0xFFFL);
    }

    static int unpackZ(long k) {
        long v = (k >> 12) & 0x3FFFFFFL;
        return (int) (v >= 0x2000000L ? v - 0x4000000L : v);
    }

    // ---- Shield state ---------------------------------------------------------------------

    private static ItemStack shieldStack = null;
    private static double shieldYaw = 0;
    private static float shieldHoldT = 0;
    private static boolean shieldBreather = false;

    /** Cone half-angle for the front block (task spec: 60 degrees). */
    public static final double SHIELD_CONE_COS = Math.cos(Math.toRadians(60.0));
    /** Continuous-block cap before the shield needs a breather (vanilla 5 s). */
    public static final float SHIELD_MAX_HOLD = 5.0f;

    /**
     * Pure shield block math: {@code dirX/dirZ} is the unit direction FROM the
     * player TOWARD the damage source; {@code yaw} is the player facing.
     * Blocking succeeds when the source is inside the 60-degree front cone.
     * A blocked hit deals 0 damage, wears the shield 1 point and (via the
     * Game patch) plays shield_block. {@code shield} may be null (no shield).
     */
    public static BlockResult tryBlock(int dmg, double dirX, double dirZ,
                                       double yaw, ItemStack shield) {
        BlockResult br = new BlockResult();
        br.dmg = dmg;
        if (shield == null || shield.isEmpty() || dmg <= 0) return br;
        double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (len < 1e-6) {
            br.blocked = true;          // unknown direction: treat as front
        } else {
            double dot = (dirX / len) * fx + (dirZ / len) * fz;
            br.blocked = dot >= SHIELD_CONE_COS;
        }
        if (br.blocked) {
            br.dmg = 0;
            int max = Items.maxDurability(shield.id);
            int next = shield.dmg + 1;
            br.shieldAfter = next >= max ? ItemStack.EMPTY : shield.withDmg(next);
        }
        return br;
    }

    /**
     * Damage-path entry the Game patch calls in damagePlayer: blocks with the
     * CURRENT shield state (offhand shield = passive, main-hand shield raised
     * by right-click). Directionless overload treats every hit as frontal.
     * Writes durability wear back into whichever slot holds the shield.
     */
    public static BlockResult applyShieldBlock(int dmg, Inventory inv) {
        return applyShieldBlock(dmg, Double.NaN, Double.NaN, 0, 0, inv);
    }

    /** Directional variant for callers that know the hit source. */
    public static BlockResult applyShieldBlock(int dmg, double srcX, double srcZ,
                                               double px, double pz, Inventory inv) {
        ItemStack shield = shieldStack != null && !shieldStack.isEmpty()
                ? shieldStack
                : (inv != null && inv.offhandIs(Items.SHIELD) ? inv.offhand() : null);
        double dx = srcX - px, dz = srcZ - pz;
        BlockResult br = tryBlock(dmg, dx, dz, shieldYaw, shield);
        if (inv != null && br.shieldAfter != null) {
            writeBackShield(inv, shield, br.shieldAfter);
        }
        return br;
    }

    private static void writeBackShield(Inventory inv, ItemStack oldStack, ItemStack after) {
        for (int i = 0; i < inv.slots.length; i++) {
            if (inv.slots[i] == oldStack) {
                inv.set(i, after);
                if (shieldStack == oldStack) shieldStack = after;
                return;
            }
        }
        if (inv.offhandSlot[0] == oldStack) {
            inv.setOffhand(after);
            if (shieldStack == oldStack) shieldStack = after;
        }
    }

    // ---- Books ------------------------------------------------------------------------

    /** Pages of a book stack (never null; lazily creates one empty page). */
    public static String[] pagesOf(ItemStack book) {
        if (book.pages == null) {
            book.pages = new String[] {""};
        }
        return book.pages;
    }

    /** Sets one page (clamped to the 50-page / 256-char vanilla limits). */
    public static void setPage(ItemStack book, int i, String text) {
        String[] pages = pagesOf(book);
        if (i < 0 || i >= ItemStack.BOOK_MAX_PAGES) return;
        if (i >= pages.length) {
            String[] grown = new String[i + 1];
            System.arraycopy(pages, 0, grown, 0, pages.length);
            for (int k = pages.length; k < grown.length; k++) grown[k] = "";
            book.pages = grown;
        }
        book.pages[i] = text == null ? ""
                : text.substring(0, Math.min(text.length(), ItemStack.BOOK_MAX_PAGE_CHARS));
    }

    /** Signs a writable book: returns the WRITTEN_BOOK stack (writable kept). */
    public static ItemStack signBook(ItemStack writable, String title, String author) {
        ItemStack out = new ItemStack(Items.WRITTEN_BOOK, 1, writable.dmg);
        out.pages = writable.pages == null ? new String[] {""} : writable.pages;
        out.title = title == null || title.isBlank() ? "Nameless Book" : title;
        out.author = author == null || author.isBlank() ? "Anonymous" : author;
        return out;
    }

    // ---- Per-frame systems -------------------------------------------------------------

    // glide / wear state
    public static boolean gliding = false;
    private static boolean wasGliding = false;
    private static boolean pendingElytraWear = false;

    /**
     * ONE per-frame entry point (Game patch calls it once per update tick).
     * Ticks every R3 entity, then the item systems. All render/audio params
     * may be null (headless qa passes null).
     */
    public static void tickAll(World w, Player p, Vitals vitals, Inventory inv,
                               ItemStack[] armor, List<Mob> mobs, List<ItemEntity> items,
                               SoundManager sm, Particles fx, boolean rightHeld, double dt) {
        tickEntities(w, dt);
        tickElytra(p, armor, sm, fx, dt);
        tickCrossbowCharge(inv, sm, dt);
        tickShield(p, inv, rightHeld, dt);
        tickCooking(w, items, sm, dt);
        tickTridents(w, p, inv, mobs, items, dt);
        tickFishingCleanup();
        drainFx(w, p, vitals, mobs, sm, fx);
    }

    private static void tickEntities(World w, double dt) {
        Iterator<Entity> it = R3_ENTITIES.iterator();
        while (it.hasNext()) {
            Entity e = it.next();
            e.update(w, dt);
            if (e.dead) it.remove();
        }
        if (activeHook != null && activeHook.dead) activeHook = null;
    }

    private static void tickFishingCleanup() {
        if (activeHook != null && activeHook.dead) activeHook = null;
    }

    // ---- elytra glide ---------------------------------------------------------------------

    private static double glideDist;

    private static void tickElytra(Player p, ItemStack[] armor, SoundManager sm,
                                   Particles fx, double dt) {
        ItemStack chest = armor != null && armor.length > 1 ? armor[1] : null;
        boolean elytraWorn = chest != null && !chest.isEmpty()
                && chest.id == Items.ELYTRA
                && chest.dmg < Items.maxDurability(Items.ELYTRA);
        boolean canGlide = elytraWorn && !p.flying && !p.inWater && !p.inLava
                && !p.onGround && p.vy < -0.4;
        gliding = canGlide;

        if (gliding) {
            glidePhysics(p, dt);
            glideDist += Math.hypot(p.vx, p.vz) * dt;
            if (glideDist >= 100) {
                glideDist = 0;
                com.mineclone.data.VanillaData.triggerAdvancement("r3/glider");
            }
            // rocket-boost wear request from useFirework
            if (pendingElytraWear && armor != null && chest != null) {
                pendingElytraWear = false;
                wearElytra(armor, chest);
            }
        } else if (wasGliding) {
            // touchdown: one durability point per landing (vanilla-style)
            glideDist = 0;
            pendingElytraWear = false;
            if (elytraWorn && armor != null) wearElytra(armor, chest);
        }
        wasGliding = gliding;

        if (sm != null) {
            sm.setNamedLoop("elytra_loop", gliding, 0.5f);
        }
    }

    private static void wearElytra(ItemStack[] armor, ItemStack chest) {
        int max = Items.maxDurability(chest.id);
        int next = chest.dmg + 1;
        armor[1] = next >= max ? ItemStack.EMPTY : chest.withDmg(next);
    }

    /**
     * Pitch-driven glide: looking down converts height into speed, looking up
     * trades speed for lift; a minimum forward speed keeps the wing flying.
     */
    static void glidePhysics(Player p, double dt) {
        double[] d = p.lookDir();
        double dive = -d[1];                       // >0 looking down
        double dh = Math.hypot(p.vx, p.vz);
        double minSpeed = 0.55;
        if (dh < minSpeed) {                       // stall rescue along the facing
            double k = Math.min(1.0, 6.0 * dt);
            p.vx += -Math.sin(p.yaw) * (minSpeed - dh) * k;
            p.vz += -Math.cos(p.yaw) * (minSpeed - dh) * k;
            dh = Math.hypot(p.vx, p.vz);
        }
        // thrust along the look vector: base lift-drive + dive acceleration
        double thrust = (0.9 + 2.4 * Math.max(0, dive)) * dt;
        p.vx += d[0] * thrust;
        p.vz += d[2] * thrust;
        // vertical: gravity fades with horizontal speed, dive steepens,
        // climbing bleeds speed
        double lift = Math.min(1.0, dh * 0.16);
        p.vy -= Config.GRAVITY * (1.0 - 0.85 * lift) * dt;
        if (dive > 0) {
            p.vy -= dive * 1.6 * dt;
        } else {
            p.vy += (-dive) * 2.0 * dt * Math.min(1.0, dh);
        }
        // air drag + caps
        double drag = Math.max(0.0, 1.0 - 0.015 * dt * 60.0);
        p.vx *= drag;
        p.vz *= drag;
        dh = Math.hypot(p.vx, p.vz);
        double hCap = 1.6;
        if (dh > hCap) {
            double s = hCap / dh;
            p.vx *= s;
            p.vz *= s;
        }
        if (p.vy < -2.2) p.vy = -2.2;
        if (p.vy > 1.0) p.vy = Math.min(p.vy, 1.0);
    }

    // ---- crossbow charge ------------------------------------------------------------------

    private static void tickCrossbowCharge(Inventory inv, SoundManager sm, double dt) {
        if (chargeStack == null) return;
        // still the same held stack? (switching hands cancels the load)
        if (inv == null || inv.held() != chargeStack) {
            chargeStack = null;
            chargeT = 0;
            return;
        }
        chargeT += (float) dt;
        if (!chargeMiddlePlayed && chargeT >= CROSSBOW_LOAD_SECONDS * 0.5f) {
            chargeMiddlePlayed = true;
            if (sm != null) {
                sm.playSelf(SoundManager.Channel.PLAYERS, "crossbow_load_middle", 0.7f);
            }
        }
        if (chargeT >= CROSSBOW_LOAD_SECONDS) {
            chargeStack.charged = true;
            chargeStack = null;
            chargeT = 0;
            if (sm != null) {
                sm.playSelf(SoundManager.Channel.PLAYERS, "crossbow_load_end", 0.8f);
            }
        }
    }

    // ---- shield timing ---------------------------------------------------------------------

    private static void tickShield(Player p, Inventory inv, boolean rightHeld, double dt) {
        // active shield: offhand (passive) or a raised main-hand shield
        ItemStack active = null;
        if (inv != null) {
            if (inv.offhandIs(Items.SHIELD)) {
                active = inv.offhand();
            } else if (!inv.held().isEmpty() && inv.held().id == Items.SHIELD
                    && rightHeld && !shieldBreather) {
                active = inv.held();
            }
        }
        if (active != null) {
            shieldYaw = p.yaw;
            if (shieldStack != active) shieldHoldT = 0;
            shieldStack = active;
            shieldHoldT += (float) dt;
            if (shieldHoldT >= SHIELD_MAX_HOLD) {
                shieldBreather = true;   // 5 s continuous: needs a fresh click
            }
        } else {
            shieldStack = null;
            shieldHoldT = 0;
            shieldBreather = false;
        }
    }

    // ---- campfire cooking -------------------------------------------------------------------

    private static void tickCooking(World w, List<ItemEntity> items, SoundManager sm, double dt) {
        if (COOKING.isEmpty()) return;
        Iterator<Map.Entry<Long, CookJob>> it = COOKING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, CookJob> e = it.next();
            long key = e.getKey();
            int x = unpackX(key), y = unpackY(key), z = unpackZ(key);
            if (w.getBlock(x, y, z) != Block.CAMPFIRE) {
                it.remove();                 // campfire was broken
                continue;
            }
            e.getValue().left -= (float) dt;
            if (e.getValue().left <= 0) {
                int cooked = cookResult(e.getValue().foodId);
                it.remove();
                if (cooked != 0 && items != null) {
                    items.add(new ItemEntity(cooked, 1, x + 0.5, y + 0.9, z + 0.5));
                    if (sm != null) {
                        sm.play3D(SoundManager.Channel.UI, "pop", 0.6f,
                                x + 0.5, y + 0.9, z + 0.5);
                    }
                }
            }
        }
    }

    // ---- tridents: mob hits, channeling, pickup ------------------------------------------------

    private static void tickTridents(World w, Player p, Inventory inv, List<Mob> mobs,
                                     List<ItemEntity> items, double dt) {
        for (Entity e : R3_ENTITIES) {
            if (!(e instanceof TridentEntity t) || t.dead) continue;

            // ---- pickup: stuck (or Loyalty-returned) trident + owner close
            //      -> back into the inventory. The returning entity holds
            //      position within PICKUP_DIST*0.6 of its owner, so this
            //      branch also restores the carried stack of a homed trident.
            if ((t.stuck || t.returning) && t.owner == p && inv != null
                    && dist2(t.x, t.y, t.z, p.x, p.y + 0.9, p.z)
                    < TridentEntity.PICKUP_DIST * TridentEntity.PICKUP_DIST) {
                t.dead = true;
                restoreTrident(inv, t, items);
                continue;
            }

            if (t.stuck || t.returning) continue;

            // ---- mob hits ----
            if (mobs != null) {
                for (Mob m : mobs) {
                    if (m.dead || m.dying) continue;
                    double dx = m.x - t.x;
                    double dy = (m.y + m.height * 0.5) - t.y;
                    double dz = m.z - t.z;
                    double r = m.width * 0.6 + 0.3;
                    if (dx * dx + dy * dy + dz * dz < r * r) {
                        m.hurt(TridentEntity.DAMAGE, t.lastVX, t.lastVZ);
                        m.applyKnockback(t.lastVX, t.lastVZ, Config.ATTACK_KNOCKBACK * 0.5);
                        t.queueSound("trident_hit", 0.9f);
                        // Channeling: bolt during a thunderstorm at the hit point
                        if (t.channeling) {
                            t.channeling = false;
                            channelStrike(w, t.x, m.y + m.height, t.z);
                        }
                        t.stuck = true;   // sticks after the hit (pickup still works)
                        break;
                    }
                }
            }
        }
    }

    private static void restoreTrident(Inventory inv, TridentEntity t, List<ItemEntity> items) {
        ItemStack back = t.carried != null ? t.carried : new ItemStack(Items.TRIDENT, 1);
        for (int i = 0; i < inv.slots.length; i++) {
            if (inv.slots[i].isEmpty()) {
                inv.set(i, back);
                return;
            }
        }
        // inventory full: drop it at the player's feet
        if (items != null) {
            items.add(new ItemEntity(back.id, back.count, t.x, t.y + 0.5, t.z));
        }
    }

    /**
     * Channeling fallback: Weather's strike scheduler has no public
     * strike-at(x,y,z) API, so the bolt is materialized directly: FIRE on the
     * top surface cell + the thunder one-shot. Documented in the R3-B report.
     */
    private static void channelStrike(World w, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y);
        int bz = (int) Math.floor(z);
        // find the strike cell: walk down to the first air above solid ground
        for (int i = 0; i < 4; i++) {
            if (w.getBlock(bx, by, bz) == Block.AIR && w.isSolid(bx, by - 1, bz)) {
                w.setBlock(bx, by, bz, Block.FIRE);
                return;
            }
            by--;
        }
    }

    private static double dist2(double ax, double ay, double az,
                                double bx, double by, double bz) {
        double dx = ax - bx, dy = ay - by, dz = az - bz;
        return dx * dx + dy * dy + dz * dz;
    }

    // ---- firework FX drain ---------------------------------------------------------------------

    private static void drainFx(World w, Player p, Vitals vitals, List<Mob> mobs,
                                SoundManager sm, Particles fx) {
        if (FX_QUEUE.isEmpty()) return;
        for (double[] ev : FX_QUEUE) {
            double x = ev[0], y = ev[1], z = ev[2];
            boolean blast = ev[3] == FX_BLAST;
            if (blast) {
                if (fx != null) fx.spawnExplosion(x, y, z);
                if (sm != null) {
                    sm.play3D(SoundManager.Channel.BLOCKS, "firework_blast", 1.0f, x, y, z);
                    sm.play3D(SoundManager.Channel.BLOCKS, "firework_twinkle", 0.8f, x, y, z);
                }
                // 2 damage inside radius 3, mobs + player, no block damage
                if (mobs != null) {
                    for (Mob m : mobs) {
                        if (m.dead || m.dying) continue;
                        double d2 = dist2(m.x, m.y + m.height * 0.5, m.z, x, y, z);
                        if (d2 < 9.0) m.hurt(2, m.x, m.z);
                    }
                }
                if (vitals != null && p != null
                        && dist2(p.x, p.y + 0.9, p.z, x, y, z) < 9.0) {
                    vitals.damage(2);
                }
            } else {
                if (fx != null) fx.spawnCriticalHit(x, y, z);
            }
        }
        FX_QUEUE.clear();
    }

    // ---- pending entity sounds ------------------------------------------------------------------

    /** Plays and clears queued entity sounds (tridents + bobbers). */
    public static void consumeEntitySounds(SoundManager sm) {
        if (sm == null || R3_ENTITIES.isEmpty()) return;
        for (Entity e : R3_ENTITIES) {
            String snd = null;
            double sx = 0, sy = 0, sz = 0;
            float vol = 0.8f;
            if (e instanceof TridentEntity t && t.pendingSound != null) {
                snd = t.pendingSound;
                sx = t.psX; sy = t.psY; sz = t.psZ;
                vol = t.pendingVol;
                t.pendingSound = null;
            } else if (e instanceof FishingHook h && h.pendingSound != null) {
                snd = h.pendingSound;
                sx = h.psX; sy = h.psY; sz = h.psZ;
                vol = h.pendingVol;
                h.pendingSound = null;
            }
            if (snd != null) {
                sm.play3D(SoundManager.Channel.PLAYERS, snd, vol, sx, sy, sz);
            }
        }
    }

    // ---- UseResult extra spawn slots (brush loot; click path only) -------------------------------
    //  (kept as fields on the local variable, not the shared UseResult class:
    //   they are consumed inside the same patch block below.)

    // ---- qa hooks (R3B): drive the private cooking map through the public path ----

    /** qa hook: registers a campfire cook job directly. */
    public static void startCampfireCookForTest(World w, int x, int y, int z, int foodId) {
        COOKING.put(World.packPos(x, y, z), new CookJob(foodId, CAMPFIRE_COOK_SECONDS));
    }

    /** qa hook: finishes the cook at one position immediately. */
    public static void fastForwardCampfireCookForTest(int x, int y, int z) {
        CookJob j = COOKING.get(World.packPos(x, y, z));
        if (j != null) j.left = 0.01f;
    }
}
