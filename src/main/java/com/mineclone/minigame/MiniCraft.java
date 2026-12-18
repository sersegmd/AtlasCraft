package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * "MINECRAFT 2D" - the playable game running on the Computer block's screen.
 *
 * The outer game places a {@code Block.COMPUTER} cube; right-clicking it
 * opens a GUI monitor (Game.drawComputerScreen) which delegates here. Inside
 * the screen lives a complete little side-view Minecraft: a generated world
 * with rolling hills, deserts, lakes, worm caves and caverns, ore veins
 * (coal / iron / gold / diamond), glowstone pockets, trees and tall grass.
 * The mini player walks, jumps, swims, auto-steps one-block ledges, takes
 * fall damage, mines with crack overlay + particles + sounds, collects drops
 * into a 9-slot hotbar and places them back, under a full day/night cycle
 * with sun, moon, stars, drifting clouds and per-tile sky/glow lighting.
 *
 * Rendering reuses the outer game's texture atlas (the same 16x16 tile art)
 * through UiRenderer's batched primitives, so the mini world looks exactly
 * like "real" Minecraft blocks. Everything is self-contained here: the outer
 * game only opens/closes the session and forwards input + sound playback.
 *
 * Session worlds are cached per block position in Game (computerCache), so
 * edits inside the computer survive closing and re-opening the monitor.
 */
public final class MiniCraft implements Apps.App {

    // ---- mini tile ids -------------------------------------------------------

    public static final int AIR = 0, GRASS = 1, DIRT = 2, STONE = 3, COBBLE = 4,
            SAND = 5, LOG = 6, LEAVES = 7, PLANKS = 8, GLASS = 9, WATER = 10,
            BEDROCK = 11, COAL_ORE = 12, IRON_ORE = 13, GOLD_ORE = 14,
            DIAMOND_ORE = 15, GLOWSTONE = 16, TALLGRASS = 17, TILE_TYPES = 18;

    // Non-tile hotbar items (ids >= TILE_TYPES): can not be placed, only
    // eaten / used as tools. Icons are drawn procedurally in the HUD.
    public static final int APPLE = 100, STICKS = 101, WOOD_PICK = 102;

    /** One mini tile definition: atlas art, mining time, physics, drops. */
    private static final class Def {
        final int atlas;         // TextureAtlas tile (same art as the big world)
        final float hardness;    // seconds to mine by hand
        final boolean solid;     // collides with the mini player
        final int drop;          // tile collected when broken (AIR = nothing)
        final String mat;        // sound material (grass/stone/wood/...)
        final float pr, pg, pb;  // particle color

        Def(int atlas, float hardness, boolean solid, int drop,
            String mat, float pr, float pg, float pb) {
            this.atlas = atlas;
            this.hardness = hardness;
            this.solid = solid;
            this.drop = drop;
            this.mat = mat;
            this.pr = pr;
            this.pg = pg;
            this.pb = pb;
        }
    }

    private static final Def[] DEFS = buildDefs();

    private static Def[] buildDefs() {
        Def[] d = new Def[TILE_TYPES];
        d[AIR]         = new Def(-1, 0, false, AIR, "grass", 0, 0, 0);
        // side view: the grass SIDE texture shows the classic green strip on dirt
        d[GRASS]       = new Def(TextureAtlas.T_GRASS_SIDE, 0.30f, true, DIRT, "grass", 0.35f, 0.55f, 0.25f);
        d[DIRT]        = new Def(TextureAtlas.T_DIRT, 0.25f, true, DIRT, "grass", 0.50f, 0.36f, 0.24f);
        d[STONE]       = new Def(TextureAtlas.T_STONE, 1.00f, true, COBBLE, "stone", 0.42f, 0.42f, 0.44f);
        d[COBBLE]      = new Def(TextureAtlas.T_COBBLE, 1.00f, true, COBBLE, "stone", 0.35f, 0.35f, 0.37f);
        d[SAND]        = new Def(TextureAtlas.T_SAND, 0.30f, true, SAND, "sand", 0.86f, 0.80f, 0.60f);
        d[LOG]         = new Def(TextureAtlas.T_LOG_SIDE, 0.80f, true, LOG, "wood", 0.40f, 0.30f, 0.18f);
        d[LEAVES]      = new Def(TextureAtlas.T_LEAVES, 0.20f, true, AIR, "leaves", 0.20f, 0.45f, 0.15f);
        d[PLANKS]      = new Def(TextureAtlas.T_PLANKS, 0.70f, true, PLANKS, "wood", 0.62f, 0.47f, 0.28f);
        d[GLASS]       = new Def(TextureAtlas.T_GLASS, 0.25f, true, AIR, "glass", 0.75f, 0.88f, 0.92f);
        d[WATER]       = new Def(TextureAtlas.T_WATER, 0, false, AIR, "grass", 0.25f, 0.40f, 0.90f);
        d[BEDROCK]     = new Def(TextureAtlas.T_BEDROCK, Float.MAX_VALUE, true, AIR, "stone", 0.20f, 0.20f, 0.22f);
        d[COAL_ORE]    = new Def(TextureAtlas.T_COAL_ORE, 1.30f, true, COAL_ORE, "stone", 0.25f, 0.25f, 0.25f);
        d[IRON_ORE]    = new Def(TextureAtlas.T_IRON_ORE, 1.40f, true, IRON_ORE, "stone", 0.72f, 0.58f, 0.45f);
        d[GOLD_ORE]    = new Def(TextureAtlas.T_GOLD_ORE, 1.40f, true, GOLD_ORE, "stone", 0.90f, 0.78f, 0.28f);
        d[DIAMOND_ORE] = new Def(TextureAtlas.T_DIAMOND_ORE, 1.60f, true, DIAMOND_ORE, "stone", 0.35f, 0.90f, 0.86f);
        d[GLOWSTONE]   = new Def(TextureAtlas.T_GLOWSTONE, 0.30f, true, GLOWSTONE, "glass", 0.98f, 0.85f, 0.45f);
        d[TALLGRASS]   = new Def(TextureAtlas.T_TALL_GRASS, 0.05f, false, AIR, "grass", 0.35f, 0.55f, 0.25f);
        return d;
    }

    /** Sound hook wired by Game to SoundManager.playSelf (kept decoupled). */
    public interface Sfx { void play(String name, float vol); }

    public Sfx sfx;

    // ---- session state -------------------------------------------------------

    private static final int ST_BOOT = 0, ST_PLAY = 1;
    private static final float DAY_LEN = 180f;      // one full mini day/night
    private static final float REACH = 5.5f;        // mining/placing reach (tiles)

    private int state = ST_BOOT;
    private float bootT;
    private float simT = 12f;                       // start mid-morning
    private float deathT;
    private float redFlash;
    private String msg;
    private float msgT;
    private int tipIdx;
    private float tipT;

    private static final String[] TIPS = {
            "Punch trees and dirt with LMB to collect them",
            "RMB places the block selected in the hotbar",
            "Dig down - coal and iron hide in the stone",
            "Press C: craft planks, sticks and a wooden pickaxe",
            "A pickaxe mines stone and ores 3x faster",
            "Zombies come out at night - punch them 3 times",
            "Apples drop from leaves - press F to eat one",
            "Careful: long falls hurt",
    };

    private final MiniWorld world;
    public final MiniPlayer pl = new MiniPlayer();
    private final Random rng;                     // seeded from the world seed

    // hotbar (mini inventory: 9 slots x 64; ids may be tiles or items)
    private final int[] hotTile = new int[9];
    private final int[] hotCount = new int[9];
    private int sel;

    // mining / hover
    private int mineX = -1, mineY = -1;
    private float mineProg;
    private float digSndT;
    private int hoverX = -1, hoverY = -1;
    private boolean hoverValid;

    // input snapshot (filled by handleInput, consumed by update)
    private boolean keyLeft, keyRight, keyJump;
    private double mouseX, mouseY;
    private boolean mouseL, mouseR, clickL, clickR;

    // particles
    private static final class P {
        float x, y, vx, vy, life, r, g, b;
    }
    private final List<P> parts = new ArrayList<>();

    // score: mining ores and hunting slimes builds up a session score
    private int score;

    // slimes: the mini world's one hostile mob - night spawns that hop at
    // the player; two clicks squash them and add to the score
    private static final class Slime {
        float x, y, vx, vy;             // x = center, y = feet
        boolean onGround;
        float hopT = 0.8f;
        float hurtT;
        int hp = 2;
    }
    private final List<Slime> slimes = new ArrayList<>();
    private float slimeSpawnT = 4f;
    private boolean suppressMine;

    // zombies: hostile night mobs - they walk at the player, hurt on touch
    // and despawn (poof) when the sun comes up; three punches kill one
    private static final class Zombie {
        float x, y, vx, vy;             // x = center, y = feet
        boolean onGround;
        float hurtT;
        int hp = 3;
        int dir = 1;
    }
    private final List<Zombie> zombies = new ArrayList<>();
    private float zombieSpawnT = 6f;

    // crafting (C opens the panel)
    private boolean craftOpen;

    // hunger: ticks down slowly; empty bar starves the player, full bar heals
    private float starveT = 1f;

    // camera + layout (render fills these; input reuses them)
    private float camX, camY;
    private boolean camInit;
    private float viewX, viewY, viewW, viewH;       // content rect, GUI units
    private float ts = 10f;                          // pixel size of one tile
    private float skyLight = 1f;

    // stars (pre-seeded, twinkle at night)
    private final float[] starX = new float[90];
    private final float[] starY = new float[90];
    private final float[] starP = new float[90];

    public MiniCraft(long seed) {
        world = new MiniWorld(seed);
        rng = new Random(seed ^ 0x51D5EEDL);      // deterministic session rng
        pl.teleport(world.spawnX + 0.5f, world.spawnY);
        Random sr = new Random(seed ^ 0x9E3779B9L);
        for (int i = 0; i < starX.length; i++) {
            starX[i] = sr.nextFloat();
            starY[i] = sr.nextFloat() * 0.55f;
            starP[i] = sr.nextFloat() * 6.28f;
        }
    }

    public MiniWorld world() { return world; }

    // ---- MineOS app contract --------------------------------------------------

    @Override public String title() { return "Minecraft 2D"; }
    @Override public String badge() { return score > 0 ? " " + score : ""; }
    @Override public void onClose() { }

    /** Points awarded per mined tile. */
    private static int tileValue(int t) {
        return switch (t) {
            case COAL_ORE -> 5;
            case IRON_ORE -> 8;
            case GOLD_ORE -> 12;
            case DIAMOND_ORE -> 20;
            case GLOWSTONE -> 6;
            case LOG -> 2;
            default -> 1;
        };
    }

    // ---- input ---------------------------------------------------------------

    /** Called by Game each frame while the computer screen is open. */
    public void handleInput(Input in, double[] m) {
        mouseX = m[0];
        mouseY = m[1];
        if (state == ST_BOOT) {
            if (in.consumeMouseLeftPress()) bootT = 99f;   // skip the BIOS
            return;
        }
        if (pl.dead) {
            if (in.consumePressed(GLFW.GLFW_KEY_R)) respawn();
            clickL = clickR = false;
            mouseL = mouseR = false;
            return;
        }
        // crafting panel: C toggles, 1-3 craft, F still eats
        if (in.consumePressed(GLFW.GLFW_KEY_C)) {
            craftOpen = !craftOpen;
            if (sfx != null) sfx.play(craftOpen ? "click" : "pop", 0.4f);
        }
        if (craftOpen) {
            if (in.consumePressed(GLFW.GLFW_KEY_1)) craft(0);
            if (in.consumePressed(GLFW.GLFW_KEY_2)) craft(1);
            if (in.consumePressed(GLFW.GLFW_KEY_3)) craft(2);
        } else {
            for (int k = GLFW.GLFW_KEY_1; k <= GLFW.GLFW_KEY_9; k++) {
                if (in.consumePressed(k)) {
                    sel = k - GLFW.GLFW_KEY_1;
                    if (sfx != null) sfx.play("click", 0.3f);
                }
            }
        }
        if (in.consumePressed(GLFW.GLFW_KEY_F)) tryEat();
        int wheel = in.consumeScroll();
        if (wheel != 0) {
            sel = ((sel + (wheel > 0 ? 1 : -1)) % 9 + 9) % 9;
            if (sfx != null) sfx.play("click", 0.25f);
        }
        clickL = in.consumeMouseLeftPress();
        clickR = in.consumeMouseRightPress();
        mouseL = in.mouseLeft;
        mouseR = in.mouseRight;
        // both QWERTY (A/D/W/Space) and AZERTY (Q/D/Z) bindings
        keyLeft = in.down[GLFW.GLFW_KEY_A] || in.down[GLFW.GLFW_KEY_Q]
                || in.down[GLFW.GLFW_KEY_LEFT];
        keyRight = in.down[GLFW.GLFW_KEY_D] || in.down[GLFW.GLFW_KEY_RIGHT];
        keyJump = in.down[GLFW.GLFW_KEY_W] || in.down[GLFW.GLFW_KEY_Z]
                || in.down[GLFW.GLFW_KEY_UP] || in.down[GLFW.GLFW_KEY_SPACE];
    }

    /** Eats the selected apple: +6 hunger (only when hungry). */
    private void tryEat() {
        if (hotTile[sel] != APPLE || hotCount[sel] <= 0) return;
        if (pl.hunger >= 19.5f) { flash("Not hungry right now"); return; }
        pl.hunger = Math.min(20f, pl.hunger + 6f);
        hotCount[sel]--;
        if (sfx != null) sfx.play("place_grass", 0.5f);
        flash("Ate an apple");
    }

    // ---- simulation ----------------------------------------------------------

    /** Fixed per-frame update; called from Game.update while the GUI is open. */
    public void update(float dt) {
        if (state == ST_BOOT) {
            bootT += dt;
            if (bootT >= 2.65f) {
                state = ST_PLAY;
                if (sfx != null) sfx.play("pop", 0.6f);
            }
            return;
        }
        simT += dt;
        if (msgT > 0) msgT -= dt;
        if (redFlash > 0) redFlash -= dt * 1.4f;
        tipT += dt;
        if (tipT > 15f) {
            tipT = 0;
            tipIdx = (tipIdx + 1) % TIPS.length;
        }

        if (pl.dead) {
            deathT += dt;                      // respawn waits for R (input side)
        } else {
            pl.step(world, dt, keyLeft, keyRight, keyJump);
            updateSlimes(dt);
            updateZombies(dt);
            attackMobs();
            updateMining(dt);
            updateParticles(dt);
            // starvation: an empty hunger bar hurts every 2 seconds
            if (pl.hunger <= 0f) {
                starveT -= dt;
                if (starveT <= 0) {
                    pl.hurt(1f);
                    redFlash = 1f;
                    starveT = 2f;
                }
            } else {
                starveT = 1f;
            }
        }
        updateCamera(dt);
    }

    private void respawn() {
        pl.teleport(world.spawnX + 0.5f, world.spawnY);
        pl.hp = 20f;
        pl.hunger = 20f;
        pl.dead = false;
        pl.vx = pl.vy = 0;
        deathT = 0;
        slimes.clear();
        zombies.clear();
        flash("Respawned at spawn");
    }

    // ---- slimes (the mini world's mob) ----------------------------------------

    private void updateSlimes(float dt) {
        // night spawns near the player (never more than 4 at once)
        slimeSpawnT -= dt;
        if (slimeSpawnT <= 0) {
            slimeSpawnT = 3.5f;
            if (skyLight < 0.4f && slimes.size() < 4) trySpawnSlime();
        }
        for (Slime s : slimes) {
            s.hurtT = Math.max(0f, s.hurtT - dt);
            s.hopT -= dt;
            if (s.onGround && s.hopT <= 0) {
                float dir = Math.signum(pl.x - s.x);
                s.vx = dir * 2.2f;
                s.vy = 6.2f;
                s.onGround = false;
                s.hopT = 0.9f + rng.nextFloat() * 0.6f;
            }
            if (!s.onGround) s.vy -= 16f * dt;
            moveSlime(s, dt);
            // bump damage with knockback
            float dx = pl.x - s.x;
            float dy = (pl.y + 0.9f) - (s.y + 0.35f);
            if (Math.abs(dx) < 0.8f && Math.abs(dy) < 1.0f && pl.hurtT <= 0) {
                pl.hurt(3f);
                redFlash = 1f;
                pl.vx += (dx == 0 ? 1 : Math.signum(dx)) * 4f;
                pl.vy = Math.max(pl.vy, 3.5f);
                if (sfx != null) sfx.play("hit", 0.7f);
            }
        }
        slimes.removeIf(s -> s.hp <= 0);
    }

    private void trySpawnSlime() {
        for (int tries = 0; tries < 24; tries++) {
            float sx = pl.x + (rng.nextFloat() * 24f - 12f);
            if (sx < 4 || sx > MiniWorld.W - 4 || Math.abs(sx - pl.x) < 6) continue;
            for (int ty = MiniWorld.H - 2; ty > 1; ty--) {
                if (MiniPlayer.solidTile(world, (int) sx, ty)) {
                    if (!MiniPlayer.solidTile(world, (int) sx, ty + 1)
                            && !MiniPlayer.solidTile(world, (int) sx, ty + 2)) {
                        Slime s = new Slime();
                        s.x = sx;
                        s.y = ty + 1;
                        slimes.add(s);
                    }
                    break;
                }
            }
            if (!slimes.isEmpty()) return;
        }
    }

    private void moveSlime(Slime s, float dt) {
        float nx = s.x + s.vx * dt;
        int dir = s.vx > 0 ? 1 : (s.vx < 0 ? -1 : 0);
        if (dir != 0 && slimeBlocked(nx + dir * 0.35f, s.y + 0.35f)) {
            s.vx = 0;
        } else {
            s.x = nx;
        }
        float ny = s.y + s.vy * dt;
        if (s.vy <= 0) {
            if (slimeBlocked(s.x, ny)) {
                s.y = (float) Math.floor(ny) + 1;
                s.vy = 0;
                s.onGround = true;
            } else {
                s.y = ny;
                s.onGround = false;
            }
        } else {
            if (slimeBlocked(s.x, ny + 0.7f)) s.vy = 0;
            else s.y = ny;
        }
    }

    private boolean slimeBlocked(float wx, float wy) {
        return MiniPlayer.solidTile(world, (int) Math.floor(wx), (int) Math.floor(wy));
    }

    // ---- zombies (night stalkers) ----------------------------------------------

    private void updateZombies(float dt) {
        // night spawns near the player (max 3, never more than 5 mobs total)
        zombieSpawnT -= dt;
        if (zombieSpawnT <= 0) {
            zombieSpawnT = 5f;
            if (skyLight < 0.35f && zombies.size() < 3
                    && slimes.size() + zombies.size() < 5) {
                trySpawnZombie();
            }
        }
        // dawn: the sun burns them away with a little poof
        if (skyLight > 0.55f && !zombies.isEmpty()) {
            for (Zombie z : zombies) {
                spawnParticles((int) Math.floor(z.x), (int) Math.floor(z.y) + 1,
                        0.55f, 0.75f, 0.35f, 10);
            }
            zombies.clear();
            if (sfx != null) sfx.play("pop", 0.5f);
            return;
        }
        for (Zombie z : zombies) {
            z.hurtT = Math.max(0f, z.hurtT - dt);
            // relentless walk toward the player, hop over 1-block walls
            z.dir = pl.x >= z.x ? 1 : -1;
            z.vx = z.dir * 1.7f;
            if (z.onGround && zombieWallAhead(z)) z.vy = 7.8f;
            if (!z.onGround) z.vy -= 16f * dt;
            moveZombie(z, dt);
            // touch damage with knockback
            float dx = pl.x - z.x;
            float dy = (pl.y + 0.9f) - (z.y + 0.9f);
            if (Math.abs(dx) < 0.85f && Math.abs(dy) < 1.1f && pl.hurtT <= 0) {
                pl.hurt(4f);
                redFlash = 1f;
                pl.vx += (dx == 0 ? 1 : Math.signum(dx)) * 4.5f;
                pl.vy = Math.max(pl.vy, 4f);
                if (sfx != null) sfx.play("hit", 0.8f);
            }
        }
        zombies.removeIf(z -> z.hp <= 0);
    }

    private boolean zombieWallAhead(Zombie z) {
        float probe = z.x + z.dir * 0.6f;
        return slimeBlocked(probe, z.y + 0.4f)
                && !slimeBlocked(probe, z.y + 1.4f);
    }

    private void trySpawnZombie() {
        for (int tries = 0; tries < 24; tries++) {
            float zx = pl.x + (rng.nextFloat() * 26f - 13f);
            if (zx < 4 || zx > MiniWorld.W - 4 || Math.abs(zx - pl.x) < 7) continue;
            for (int ty = MiniWorld.H - 2; ty > 1; ty--) {
                if (MiniPlayer.solidTile(world, (int) zx, ty)) {
                    if (!MiniPlayer.solidTile(world, (int) zx, ty + 1)
                            && !MiniPlayer.solidTile(world, (int) zx, ty + 2)
                            && !MiniPlayer.solidTile(world, (int) zx, ty + 3)) {
                        Zombie z = new Zombie();
                        z.x = zx;
                        z.y = ty + 1;
                        z.dir = pl.x >= zx ? 1 : -1;
                        zombies.add(z);
                    }
                    break;
                }
            }
            if (!zombies.isEmpty()) return;
        }
    }

    private void moveZombie(Zombie z, float dt) {
        float nx = z.x + z.vx * dt;
        if (z.vx != 0 && slimeBlocked(nx + z.dir * 0.3f, z.y + 0.4f)) {
            z.vx = 0;
        } else {
            z.x = nx;
        }
        float ny = z.y + z.vy * dt;
        if (z.vy <= 0) {
            if (slimeBlocked(z.x, ny) || slimeBlocked(z.x - 0.25f, ny)
                    || slimeBlocked(z.x + 0.25f, ny)) {
                z.y = (float) Math.floor(ny) + 1;
                z.vy = 0;
                z.onGround = true;
            } else {
                z.y = ny;
                z.onGround = false;
            }
        } else {
            if (slimeBlocked(z.x, ny + 1.6f)) z.vy = 0;
            else z.y = ny;
        }
        if (z.y < -3) z.hp = 0;      // fell out of the world somehow
    }

    /** Left click on a mob hurts it; enough hits squash/drop it. */
    private void attackMobs() {
        suppressMine = false;
        if (!clickL) return;
        float wx = camX + (float) (mouseX - viewX) / ts;
        float wy = camY + (viewH - (float) (mouseY - viewY)) / ts;
        // slimes first (they are smaller)
        for (Slime s : slimes) {
            if (Math.abs(s.x - wx) < 0.75f && wy > s.y - 0.25f && wy < s.y + 1.05f
                    && inReach((int) Math.floor(s.x), (int) Math.floor(s.y))) {
                s.hp--;
                s.hurtT = 0.35f;
                s.vx = Math.signum(s.x - pl.x == 0 ? 1 : s.x - pl.x) * 3f;
                s.vy = 4f;
                s.onGround = false;
                spawnParticles((int) Math.floor(s.x), (int) Math.floor(s.y) + (s.hp <= 0 ? 0 : 1),
                        0.35f, 0.85f, 0.30f, s.hp <= 0 ? 14 : 6);
                if (s.hp <= 0) {
                    score += 3;
                    if (sfx != null) sfx.play("pop", 0.7f);
                } else if (sfx != null) {
                    sfx.play("stone", 0.5f);
                }
                suppressMine = true;
                return;
            }
        }
        // zombies: 3 punches, knockback on every hit
        for (Zombie z : zombies) {
            if (Math.abs(z.x - wx) < 0.8f && wy > z.y - 0.3f && wy < z.y + 2.0f
                    && inReach((int) Math.floor(z.x), (int) Math.floor(z.y))) {
                z.hp--;
                z.hurtT = 0.35f;
                z.vx = Math.signum(z.x - pl.x == 0 ? 1 : z.x - pl.x) * 4f;
                z.vy = 4.5f;
                z.onGround = false;
                spawnParticles((int) Math.floor(z.x), (int) Math.floor(z.y) + 1,
                        0.35f, 0.62f, 0.28f, z.hp <= 0 ? 16 : 7);
                if (z.hp <= 0) {
                    score += 5;
                    if (sfx != null) sfx.play("pop", 0.8f);
                } else if (sfx != null) {
                    sfx.play("stone", 0.55f);
                }
                suppressMine = true;
                return;
            }
        }
    }

    private void flash(String s) {
        msg = s;
        msgT = 2.2f;
    }

    private void updateCamera(float dt) {
        float vw = Math.max(8f, viewW / ts), vh = Math.max(6f, viewH / ts);
        float tgx = pl.x - vw / 2f;
        float tgy = pl.y + 0.9f - vh / 2f;
        if (!camInit) {
            camX = tgx;                       // first frame: snap, never pan from (0,0)
            camY = tgy;
            camInit = true;
        } else {
            float k = Math.min(1f, 8f * dt);
            camX += (tgx - camX) * k;
            camY += (tgy - camY) * k;
        }
        camX = Math.max(0f, Math.min(MiniWorld.W - vw, camX));
        camY = Math.max(-2.5f, Math.min(MiniWorld.H - vh, camY));
    }

    // ---- mining & placing ------------------------------------------------------

    private int[] mouseTile() {
        float wx = camX + (float) (mouseX - viewX) / ts;
        // world y grows UP while screen y grows DOWN
        float wy = camY + (viewH - (float) (mouseY - viewY)) / ts - 1e-4f;
        return new int[] { (int) Math.floor(wx), (int) Math.floor(wy) };
    }

    private boolean inReach(int tx, int ty) {
        float dx = tx + 0.5f - pl.x;
        float dy = ty + 0.5f - (pl.y + 0.9f);
        return dx * dx + dy * dy <= REACH * REACH;
    }

    private boolean breakable(int t) {
        return t != AIR && t != WATER && t != BEDROCK;
    }

    /** Stone-family tiles (the wooden pickaxe works 3x faster on these). */
    private static boolean stoneFamily(int t) {
        return t == STONE || t == COBBLE || t == COAL_ORE || t == IRON_ORE
                || t == GOLD_ORE || t == DIAMOND_ORE;
    }

    /** True when the selected hotbar slot holds the wooden pickaxe. */
    private boolean holdingPick() {
        return hotTile[sel] == WOOD_PICK && hotCount[sel] > 0;
    }

    private void updateMining(float dt) {
        if (suppressMine) {
            mineProg = 0;
            mineX = -1;
            return;
        }
        int[] t = mouseTile();
        hoverX = t[0];
        hoverY = t[1];
        int tile = world.get(hoverX, hoverY);
        hoverValid = inReach(hoverX, hoverY) && (breakable(tile) || tile == TALLGRASS);

        boolean mining = mouseL && hoverValid;
        if (!mining) {
            mineProg = 0;
            mineX = -1;
        } else {
            if (mineX != hoverX || mineY != hoverY) {
                mineX = hoverX;
                mineY = hoverY;
                mineProg = 0;
            }
            Def d = DEFS[world.get(mineX, mineY)];
            // the wooden pickaxe chews through stone-family tiles 3x faster
            float speed = holdingPick() && stoneFamily(world.get(mineX, mineY)) ? 3f : 1f;
            mineProg += dt * speed / Math.max(0.05f, d.hardness);
            digSndT -= dt;
            if (digSndT <= 0) {
                if (sfx != null) sfx.play("dig_" + d.mat, 0.4f);
                digSndT = 0.25f;
            }
            if (mineProg >= 1f) {
                breakTile(mineX, mineY);
                mineProg = 0;
                mineX = -1;
            }
        }

        // placing (single click per block, MC style)
        if (clickR) tryPlace(t[0], t[1]);
    }

    private void breakTile(int tx, int ty) {
        int t = world.get(tx, ty);
        if (!breakable(t)) return;
        Def d = DEFS[t];
        world.set(tx, ty, AIR);
        if (t == LEAVES && rng.nextInt(4) == 0) {
            pickup(APPLE);                     // food source: apples from leaves
        } else {
            pickup(d.drop);
        }
        pl.hunger = Math.max(0f, pl.hunger - 0.05f);   // effort costs a bite
        spawnParticles(tx, ty, d.pr, d.pg, d.pb, 10);
        if (sfx != null) sfx.play("break_" + d.mat, 0.55f);
    }

    private void pickup(int tile) {
        if (tile == AIR) return;
        if (tile < TILE_TYPES) score += tileValue(tile);
        if (tile == DIAMOND_ORE) flash("Diamond! +" + tileValue(DIAMOND_ORE));
        addItem(tile);
        if (sfx != null) sfx.play("pop", 0.4f);
    }

    /** Puts one item into the hotbar (existing stack or first free slot). */
    private void addItem(int tile) {
        for (int i = 0; i < 9; i++) {
            if (hotTile[i] == tile && hotCount[i] > 0 && hotCount[i] < 64) {
                hotCount[i]++;
                return;
            }
        }
        for (int i = 0; i < 9; i++) {
            if (hotCount[i] == 0) {
                hotTile[i] = tile;
                hotCount[i] = 1;
                return;
            }
        }
        // hotbar full: the drop is lost (tiny inventory, tiny rules)
    }

    private void tryPlace(int tx, int ty) {
        if (hotCount[sel] <= 0) return;
        int placeTile = hotTile[sel];
        if (placeTile == AIR || placeTile >= TILE_TYPES) return;   // items can't be placed
        int t = world.get(tx, ty);
        if (t != AIR && t != TALLGRASS) return;
        if (!inReach(tx, ty)) return;
        if (DEFS[placeTile].solid && intersectsPlayer(tx, ty)) return;
        world.set(tx, ty, placeTile);
        hotCount[sel]--;
        if (sfx != null) sfx.play("place_" + DEFS[placeTile].mat, 0.5f);
    }

    // ---- crafting ----------------------------------------------------------------

    /** Recipe table: {counts needed}, {item given}, {amount given}. */
    private static final int[][] RECIPE_IN = {{LOG, 1}, {PLANKS, 2}, {PLANKS, 3, STICKS, 2}};
    private static final int[] RECIPE_OUT = {PLANKS, STICKS, WOOD_PICK};
    private static final int[] RECIPE_N = {4, 4, 1};
    private static final String[] RECIPE_TXT = {
            "1 log -> 4 planks",
            "2 planks -> 4 sticks",
            "3 planks + 2 sticks -> pickaxe"};

    private int countItem(int item) {
        int n = 0;
        for (int i = 0; i < 9; i++) {
            if (hotTile[i] == item) n += hotCount[i];
        }
        return n;
    }

    private boolean consumeItems(int[] in, int n) {
        for (int k = 0; k < in.length; k += 2) {
            if (countItem(in[k]) < in[k + 1] * n) return false;
        }
        for (int k = 0; k < in.length; k += 2) {
            int need = in[k + 1] * n;
            for (int i = 0; i < 9 && need > 0; i++) {
                if (hotTile[i] != in[k] || hotCount[i] <= 0) continue;
                int take = Math.min(need, hotCount[i]);
                hotCount[i] -= take;
                need -= take;
            }
        }
        return true;
    }

    /** Crafts recipe r (0..2) if the resources are there. */
    private void craft(int r) {
        if (r < 0 || r >= RECIPE_OUT.length) return;
        if (r == 2 && countItem(WOOD_PICK) > 0) {
            flash("You already have a pickaxe");
            return;
        }
        if (!consumeItems(RECIPE_IN[r], 1)) {
            flash("Need more materials");
            if (sfx != null) sfx.play("stone", 0.4f);
            return;
        }
        for (int i = 0; i < RECIPE_N[r]; i++) addItem(RECIPE_OUT[r]);
        if (sfx != null) sfx.play("pop", 0.5f);
        flash("Crafted " + itemName(RECIPE_OUT[r]));
    }

    /** Friendly names for the craftable items. */
    private static String itemName(int id) {
        return switch (id) {
            case PLANKS -> "planks";
            case STICKS -> "sticks";
            case WOOD_PICK -> "a wooden pickaxe";
            case APPLE -> "an apple";
            default -> "something";
        };
    }

    private boolean intersectsPlayer(int tx, int ty) {
        return tx + 1f > pl.x - MiniPlayer.W2 && tx < pl.x + MiniPlayer.W2
                && ty + 1f > pl.y && ty < pl.y + MiniPlayer.HEIGHT;
    }

    // ---- particles -------------------------------------------------------------

    private void spawnParticles(int tx, int ty, float r, float g, float b, int n) {
        for (int i = 0; i < n; i++) {
            P p = new P();
            p.x = tx + 0.15f + rng.nextFloat() * 0.7f;
            p.y = ty + 0.15f + rng.nextFloat() * 0.7f;
            p.vx = (rng.nextFloat() - 0.5f) * 6f;
            p.vy = rng.nextFloat() * 5f;
            p.life = 0.45f + rng.nextFloat() * 0.3f;
            float shade = 0.75f + rng.nextFloat() * 0.35f;
            p.r = Math.min(1f, r * shade);
            p.g = Math.min(1f, g * shade);
            p.b = Math.min(1f, b * shade);
            parts.add(p);
        }
        while (parts.size() > 220) parts.remove(0);
    }

    private void updateParticles(float dt) {
        for (int i = parts.size() - 1; i >= 0; i--) {
            P p = parts.get(i);
            p.life -= dt;
            if (p.life <= 0) {
                parts.remove(i);
                continue;
            }
            p.vy -= 22f * dt;
            p.x += p.vx * dt;
            p.y += p.vy * dt;
        }
    }

    // ---- rendering ---------------------------------------------------------------

    /**
     * Draws the whole session inside the screen rect (GUI units) given by
     * Game.drawComputerScreen. Manages its own GL scissor so nothing leaks
     * outside the monitor's tube.
     */
    public void render(UiRenderer ui, TextureAtlas atlas, float sx, float sy, float sw, float sh) {
        this.viewX = sx;
        this.viewY = sy;
        this.viewW = sw;
        this.viewH = sh;
        this.ts = Math.max(7f, Math.round(sh / 17f));

        int scale = ui.scale();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) (sx * scale), (int) (ui.height() - (sy + sh) * scale),
                (int) (sw * scale) + 1, (int) (sh * scale) + 1);

        if (state == ST_BOOT) {
            renderBoot(ui);
        } else {
            dayLight();
            renderSky(ui);
            renderBackdrop(ui);
            renderTiles(ui, atlas);
            renderMiningOverlay(ui, atlas);
            renderEntities(ui);
            renderParticles(ui);
            renderWaterOverlay(ui);
            renderHud(ui, atlas);
            renderCrafting(ui);
            renderMessages(ui);
            renderCrt(ui);
        }

        ui.flush();
        ui.flushTex();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    /** Sun elevation driven light level 0..1 (matches the outer game's curve). */
    private void dayLight() {
        float dayT = dayT();
        float elev = (float) Math.sin(dayT * Math.PI * 2.0);
        skyLight = Math.max(0f, Math.min(1f, elev * 1.6f + 0.25f));
    }

    private float dayT() {
        return (simT / DAY_LEN) % 1f;
    }

    private void renderSky(UiRenderer ui) {
        float dayT = dayT();
        float elev = (float) Math.sin(dayT * Math.PI * 2.0);
        float horiz = (float) Math.cos(dayT * Math.PI * 2.0);

        // sky gradient: night -> day with a warm band at the horizon
        float r1 = 0.02f + (0.40f - 0.02f) * skyLight;
        float g1 = 0.03f + (0.67f - 0.03f) * skyLight;
        float b1 = 0.09f + (0.99f - 0.09f) * skyLight;
        float r2 = 0.03f + (0.62f - 0.03f) * skyLight;
        float g2 = 0.04f + (0.80f - 0.04f) * skyLight;
        float b2 = 0.10f + (0.99f - 0.10f) * skyLight;
        float sunset = Math.max(0f, 1f - Math.abs(elev) * 3.2f) * Math.min(1f, skyLight * 2.5f);
        r2 = r2 + (0.98f - r2) * sunset * 0.85f;
        g2 = g2 + (0.52f - g2) * sunset * 0.85f;
        b2 = b2 + (0.28f - b2) * sunset * 0.85f;

        ui.quad(viewX, viewY, viewW, viewH * 0.45f, r1, g1, b1, 1);
        ui.quad(viewX, viewY + viewH * 0.45f, viewW, viewH * 0.25f,
                (r1 + r2) / 2, (g1 + g2) / 2, (b1 + b2) / 2, 1);
        ui.quad(viewX, viewY + viewH * 0.70f, viewW, viewH * 0.30f, r2, g2, b2, 1);

        // stars (twinkle, night only)
        float starA = Math.max(0f, (0.25f - skyLight) * 5f);
        if (starA > 0.01f) {
            for (int i = 0; i < starX.length; i++) {
                float tw = 0.55f + 0.45f * (float) Math.sin(simT * 2.2f + starP[i]);
                ui.quad(viewX + starX[i] * viewW, viewY + starY[i] * viewH,
                        1.4f, 1.4f, 1f, 1f, 1f, starA * tw);
            }
        }

        float cx = viewX + viewW / 2f;
        float horizonY = viewY + viewH * 0.66f;
        float R = viewH * 0.44f;
        // sun (rises east/left, arcs over)
        float sunX = cx + horiz * R * 1.5f;
        float sunY = horizonY - elev * R;
        if (elev > -0.25f) {
            ui.quad(sunX - 13, sunY - 13, 26, 26, 1f, 0.9f, 0.45f, 0.25f);   // glow
            ui.quad(sunX - 8, sunY - 8, 16, 16, 1f, 0.88f, 0.35f, 1f);
            ui.quad(sunX - 5, sunY - 5, 10, 10, 1f, 0.97f, 0.72f, 1f);
        }
        // moon (opposite side)
        float moonX = cx - horiz * R * 1.5f;
        float moonY = horizonY + elev * R;
        if (-elev > -0.25f) {
            ui.quad(moonX - 8, moonY - 8, 16, 16, 0.86f, 0.88f, 0.96f, 0.95f);
            ui.quad(moonX - 3, moonY - 5, 4, 4, 0.72f, 0.74f, 0.84f, 0.9f);
            ui.quad(moonX + 2, moonY + 1, 3, 3, 0.72f, 0.74f, 0.84f, 0.9f);
        }

        // clouds drift slowly and parallax with the camera
        float cloudA = 0.30f + 0.45f * skyLight;
        for (int i = 0; i < 9; i++) {
            float h1 = hash1(i * 17 + 3, 77), h2 = hash1(i * 31 + 7, 91);
            float cy = viewY + viewH * (0.08f + h1 * 0.22f);
            float cw = 40f + h2 * 55f;
            float speed = 3f + h2 * 5f;
            float span = viewW + 180f;
            float x = ((i * 97.3f + simT * speed - camX * ts * 0.3f) % span + span) % span - 90f + viewX;
            ui.quad(x, cy, cw, 7, 1, 1, 1, cloudA);
            ui.quad(x + cw * 0.18f, cy - 4, cw * 0.62f, 5, 1, 1, 1, cloudA);
        }
        ui.flush();
    }

    /** Dark shaft behind everything below the terrain surface (trees ignored). */
    private void renderBackdrop(UiRenderer ui) {
        int x0 = Math.max(0, (int) Math.floor(camX));
        int x1 = Math.min(MiniWorld.W - 1, (int) Math.ceil(camX + viewW / ts));
        for (int x = x0; x <= x1; x++) {
            int top = world.groundTop[x];
            if (top < 0) continue;
            float py = viewY + viewH - (top + 1 - camY) * ts;
            if (py >= viewY + viewH) continue;
            float h0 = Math.max(viewY, py);
            ui.quad(viewX + (x - camX) * ts, h0, ts + 0.5f,
                    viewY + viewH - h0, 0.062f, 0.058f, 0.080f, 1);
        }
        ui.flush();
    }

    private void renderTiles(UiRenderer ui, TextureAtlas atlas) {
        int x0 = Math.max(0, (int) Math.floor(camX));
        int x1 = Math.min(MiniWorld.W - 1, (int) Math.ceil(camX + viewW / ts));
        int y0 = Math.max(0, (int) Math.floor(camY));
        int y1 = Math.min(MiniWorld.H - 1, (int) Math.ceil(camY + viewH / ts));

        // glowstone lights near the viewport
        List<int[]> glows = new ArrayList<>();
        for (int[] g : world.glows) {
            if (g[0] >= x0 - 6 && g[0] <= x1 + 6 && g[1] >= y0 - 6 && g[1] <= y1 + 6) {
                glows.add(g);
            }
        }

        // brightness quantized into 8 buckets; one texture batch per bucket
        @SuppressWarnings("unchecked")
        List<int[]>[] buckets = new List[8];
        List<int[]> water = new ArrayList<>();
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                int t = world.tiles[y * MiniWorld.W + x] & 0xFF;
                if (t == AIR) continue;
                float b = lightAt(x, y, glows);
                if (t == WATER) {
                    water.add(new int[] {x, y});
                    continue;
                }
                int bk = Math.max(0, Math.min(7, (int) ((1f - b) * 10f)));
                if (buckets[bk] == null) buckets[bk] = new ArrayList<>();
                buckets[bk].add(new int[] {x, y, t});
            }
        }

        ui.flush();
        for (int bk = 0; bk < 8; bk++) {
            List<int[]> b = buckets[bk];
            if (b == null) continue;
            float shade = 1f - bk * 0.1f;
            for (int[] e : b) {
                // world y grows UP: tile y's TOP edge on screen sits one tile
                // above its feet position (keeps texture art right-side up)
                ui.texTileQueued(viewX + (e[0] - camX) * ts,
                        viewY + viewH - (e[1] + 1 - camY) * ts,
                        ts + 0.5f, ts + 0.5f, DEFS[e[2]].atlas, shade, 1f);
            }
            ui.flushTex();
        }
        // translucent water last so it tints whatever is behind it
        if (!water.isEmpty()) {
            float wshade = 0.35f + 0.65f * skyLight;
            for (int[] e : water) {
                ui.texTileQueued(viewX + (e[0] - camX) * ts,
                        viewY + viewH - (e[1] + 1 - camY) * ts,
                        ts + 0.5f, ts + 0.5f, TextureAtlas.T_WATER, wshade, 0.72f);
            }
            ui.flushTex();
        }
    }

    /** Sky-exposed brightness with depth falloff + glowstone contribution. */
    private float lightAt(int x, int y, List<int[]> glows) {
        float b = y >= world.top[x]
                ? 1f
                : Math.max(0.32f, 1f - 0.075f * (world.top[x] - y));
        b *= 0.30f + 0.70f * skyLight;
        for (int[] g : glows) {
            float dx = g[0] - x, dy = g[1] - y;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            b = Math.max(b, 1f - d * 0.20f);
        }
        return b;
    }

    private void renderMiningOverlay(UiRenderer ui, TextureAtlas atlas) {
        if (mineProg > 0 && mineX >= 0) {
            int stage = (int) (mineProg * 9.99f);
            ui.texQuad(viewX + (mineX - camX) * ts,
                    viewY + viewH - (mineY + 1 - camY) * ts,
                    ts, ts, TextureAtlas.T_CRACK_BASE + Math.min(9, stage), 0.9f);
        }
        // hover outline
        if (hoverValid) {
            float x = viewX + (hoverX - camX) * ts;
            float y = viewY + viewH - (hoverY + 1 - camY) * ts;
            float a = mining() ? 0.85f : 0.4f;
            ui.quad(x, y, ts, 1, 1, 1, 1, a);
            ui.quad(x, y + ts - 1, ts, 1, 1, 1, 1, a);
            ui.quad(x, y, 1, ts, 1, 1, 1, a);
            ui.quad(x + ts - 1, y, 1, ts, 1, 1, 1, a);
        }
        ui.flush();
    }

    private boolean mining() {
        return mouseL && hoverValid;
    }

    /** Shuffling green humanoids: outstretched arms, dark eyes, hurt flash. */
    private void renderZombies(UiRenderer ui) {
        for (Zombie z : zombies) {
            float px = viewX + (z.x - camX) * ts;
            float py = viewY + viewH - (z.y - camY) * ts;   // feet y
            boolean hurt = z.hurtT > 0.18f;
            float sk = hurt ? 0.95f : 0.36f;                // skin (flashes white)
            float sg = hurt ? 0.98f : 0.62f;
            float sb = hurt ? 0.90f : 0.30f;
            // legs (torn purple pants)
            ui.quad(px - 3, py - 5, 3, 5, 0.23f, 0.19f, 0.38f, 1);
            ui.quad(px, py - 5, 3, 5, 0.27f, 0.23f, 0.44f, 1);
            ui.quad(px - 3, py - 1, 3, 1, 0.10f, 0.09f, 0.12f, 1);
            ui.quad(px, py - 1, 3, 1, 0.10f, 0.09f, 0.12f, 1);
            // torso (rotted teal shirt)
            ui.quad(px - 3, py - 12, 6, 7, 0.05f, 0.40f, 0.38f, 1);
            // both arms outstretched forward, classic zombie pose
            float ax = z.dir > 0 ? px + 2.6f : px - 7.6f;
            ui.quad(ax, py - 11.2f, 5, 2.2f, sk, sg, sb, 1);
            // head (green skin, dark eye sockets)
            ui.quad(px - 3, py - 18, 6, 6, sk, sg, sb, 1);
            ui.quad(px - 3, py - 18, 6, 1.4f, 0.18f, 0.34f, 0.14f, 1);   // hair
            float ex = z.dir * 1.1f;
            ui.quad(px - 2.2f + ex, py - 15.4f, 1.4f, 1.4f, 0.05f, 0.07f, 0.05f, 1);
            ui.quad(px + 0.8f + ex, py - 15.4f, 1.4f, 1.4f, 0.05f, 0.07f, 0.05f, 1);
            ui.quad(px - 1.4f + ex, py - 13.2f, 2.8f, 0.9f, 0.10f, 0.18f, 0.10f, 1);
            if (hurt) ui.quad(px - 4, py - 18, 8, 18, 1f, 0.15f, 0.1f, 0.35f);
        }
    }

    /** Green hopping blobs: squash on landing, hurt-flash white, eyes track. */
    private void renderSlimes(UiRenderer ui) {
        for (Slime s : slimes) {
            float px = viewX + (s.x - camX) * ts;
            float py = viewY + viewH - (s.y - camY) * ts;   // feet y
            float sq = s.onGround ? 1f : 0.82f;             // squash/stretch
            float bw = 9f * (1.15f - sq * 0.15f), bh = 9f * sq;
            float g = s.hurtT > 0.18f ? 0.95f : 0.62f;
            ui.quad(px - bw / 2f, py - bh, bw, bh, 0.32f, g, 0.28f, 0.94f);
            ui.quad(px - bw / 2f + 1.5f, py - bh + 1.5f, bw - 3f, bh - 3f, 0.42f, g + 0.08f, 0.36f, 0.85f);
            float ex = Math.signum(pl.x - s.x) * 1.1f;
            ui.quad(px - 2.4f + ex, py - bh + 2.5f, 1.5f, 1.8f, 0.06f, 0.06f, 0.09f, 1);
            ui.quad(px + 0.9f + ex, py - bh + 2.5f, 1.5f, 1.8f, 0.06f, 0.06f, 0.09f, 1);
            ui.quad(px - 1.2f + ex, py - bh + 5.6f, 2.6f, 1.0f, 0.10f, 0.16f, 0.10f, 1);
        }
    }

    private void renderEntities(UiRenderer ui) {
        renderZombies(ui);
        renderSlimes(ui);
        float px = viewX + (pl.x - camX) * ts;              // center x
        float py = viewY + viewH - (pl.y - camY) * ts;       // feet y (y grows up)
        float swing = (float) Math.sin(pl.walkPhase * 3f) * Math.min(1f, Math.abs(pl.vx) / 3f);
        int dir = pl.faceDir;
        boolean hurt = pl.hurtT > 0.25f;

        // legs (jeans) - fake swing by horizontal offsets
        float lo = swing * 2.2f;
        ui.quad(px - 3 + lo, py - 5, 3, 5, 0.25f, 0.28f, 0.80f, 1);          // back leg
        ui.quad(px - lo, py - 5, 3, 5, 0.31f, 0.34f, 0.90f, 1);              // front leg
        ui.quad(px - 3 + lo, py - 1, 3, 1, 0.16f, 0.16f, 0.18f, 1);          // shoe
        ui.quad(px - lo, py - 1, 3, 1, 0.16f, 0.16f, 0.18f, 1);
        // torso (classic cyan shirt)
        ui.quad(px - 3, py - 12, 6, 7, 0.00f, 0.68f, 0.68f, 1);
        // back arm
        ui.quad(px - 4.6f - swing * 1.6f * dir, py - 11.5f, 2, 5.5f, 0.00f, 0.58f, 0.58f, 1);
        // head
        ui.quad(px - 3, py - 18, 6, 6, 0.91f, 0.75f, 0.62f, 1);              // skin
        ui.quad(px - 3, py - 18, 6, 1.6f, 0.34f, 0.21f, 0.11f, 1);           // hair top
        if (dir > 0) {
            ui.quad(px - 3, py - 18, 1.4f, 6, 0.34f, 0.21f, 0.11f, 1);       // hair back
            ui.quad(px + 0.4f, py - 15.2f, 1.3f, 1.3f, 1, 1, 1, 1);          // eye white
            ui.quad(px + 1.2f, py - 15.2f, 0.8f, 1.3f, 0.16f, 0.30f, 0.70f, 1);
            ui.quad(px + 2.8f, py - 13.4f, 1.4f, 0.8f, 0.62f, 0.42f, 0.34f, 1); // mouth
        } else {
            ui.quad(px + 1.6f, py - 18, 1.4f, 6, 0.34f, 0.21f, 0.11f, 1);
            ui.quad(px - 1.7f, py - 15.2f, 1.3f, 1.3f, 1, 1, 1, 1);
            ui.quad(px - 2.0f, py - 15.2f, 0.8f, 1.3f, 0.16f, 0.30f, 0.70f, 1);
            ui.quad(px - 4.2f, py - 13.4f, 1.4f, 0.8f, 0.62f, 0.42f, 0.34f, 1);
        }
        // front arm swings while walking, faster while mining
        float armA = mining() ? (float) Math.sin(simT * 22f) * 2.4f : swing * 2.4f;
        ui.quad(px + 2.6f + armA * dir, py - 11.5f, 2, 5.5f, 0.00f, 0.68f, 0.68f, 1);
        ui.quad(px + 2.6f + armA * dir, py - 7.2f, 2, 1.8f, 0.91f, 0.75f, 0.62f, 1); // hand

        if (hurt) {
            ui.quad(px - 4, py - 18, 8, 18, 1f, 0.15f, 0.1f, 0.35f);
        }
        if (pl.dead) {
            ui.quad(px - 4, py - 18, 8, 18, 1f, 0.1f, 0.1f, 0.55f);
        }
        ui.flush();
    }

    private void renderParticles(UiRenderer ui) {
        for (P p : parts) {
            float a = Math.min(1f, p.life * 3f);
            ui.quad(viewX + (p.x - camX) * ts, viewY + viewH - (p.y - camY) * ts,
                    2, 2, p.r, p.g, p.b, a);
        }
        ui.flush();
    }

    /** Blue tint over everything while swimming. */
    private void renderWaterOverlay(UiRenderer ui) {
        if (pl.inWater) {
            ui.quad(viewX, viewY, viewW, viewH, 0.10f, 0.25f, 0.55f, 0.16f);
        }
        ui.flush();
    }

    private void renderHud(UiRenderer ui, TextureAtlas atlas) {
        // ---- top hint bar ----
        String hint = "A/D move - Space jump - LMB mine - RMB place - C craft - F eat - 1-9";
        float hw = ui.textWidth(hint, 1f);
        float hs = Math.min(1f, (viewW - 10f) / hw);
        ui.quad(viewX, viewY, viewW, 13, 0, 0, 0, 0.42f);
        ui.text(viewX + (viewW - hw * hs) / 2f + 1, viewY + 3.5f, hint, hs, 0, 0, 0, 0.8f);
        ui.text(viewX + (viewW - hw * hs) / 2f, viewY + 2.5f, hint, hs, 1, 1, 1, 0.92f);

        // ---- position + score readout ----
        String pos = "Y " + (int) Math.floor(pl.y) + (score > 0 ? "   SCORE " + score : "");
        ui.text(viewX + viewW - ui.textWidth(pos, 1f) - 4, viewY + 16, pos, 1f, 0, 0, 0, 0.7f);
        ui.text(viewX + viewW - ui.textWidth(pos, 1f) - 5, viewY + 15, pos, 1f, 1, 1, 0.7f, 0.9f);

        // ---- rotating tip ----
        float tipFade = Math.min(1f, Math.min(tipT, 15f - tipT) / 1.5f);
        if (tipFade > 0.02f) {
            String tip = TIPS[tipIdx];
            float tw = ui.textWidth(tip, 1f);
            float tsc = Math.min(1f, (viewW - 12f) / tw);
            ui.text(viewX + (viewW - tw * tsc) / 2f + 1, viewY + 17.5f, tip, tsc, 0, 0, 0, 0.7f * tipFade);
            ui.text(viewX + (viewW - tw * tsc) / 2f, viewY + 16.5f, tip, tsc, 1, 0.92f, 0.35f, tipFade);
        }

        // ---- hearts ----
        float hyBase = viewY + viewH - 40;
        for (int i = 0; i < 10; i++) {
            float hx = viewX + 8 + i * 9;
            ui.quad(hx, hyBase, 7, 7, 0.05f, 0.05f, 0.05f, 0.75f);
            float fill = pl.hp - i * 2f;
            if (fill >= 2f) {
                ui.quad(hx + 1, hyBase + 1, 5, 5, 0.85f, 0.10f, 0.10f, 0.95f);
                ui.quad(hx + 1, hyBase + 1, 2, 2, 1f, 0.45f, 0.45f, 0.95f);
            } else if (fill >= 1f) {
                ui.quad(hx + 1, hyBase + 1, 3, 5, 0.85f, 0.10f, 0.10f, 0.95f);
                ui.quad(hx + 1, hyBase + 1, 1.5f, 2, 1f, 0.45f, 0.45f, 0.95f);
            }
        }

        // ---- hunger drumsticks (right side, mirrored against the hearts) ----
        for (int i = 0; i < 10; i++) {
            float hx = viewX + viewW - 15 - i * 9;
            ui.quad(hx, hyBase, 7, 7, 0.05f, 0.05f, 0.05f, 0.75f);
            float fill = pl.hunger - i * 2f;
            if (fill >= 1f) {
                // bone nub at the right, meat fills from the left
                ui.quad(hx + 4.5f, hyBase + 3.5f, 2, 2.5f, 0.92f, 0.88f, 0.78f, 0.95f);
                float meatW = fill >= 2f ? 4.5f : 2.5f;
                ui.quad(hx + 1, hyBase + 1, meatW, 4.5f, 0.72f, 0.45f, 0.16f, 0.95f);
                ui.quad(hx + 1, hyBase + 1, meatW * 0.5f, 1.5f, 0.85f, 0.58f, 0.25f, 0.9f);
            }
        }

        // ---- hotbar ----
        int slot = 20, pad = 2;
        int total = 9 * slot + 8 * pad;
        float bx = viewX + (viewW - total) / 2f;
        float by = viewY + viewH - slot - 5;
        for (int i = 0; i < 9; i++) {
            float x = bx + i * (slot + pad);
            ui.quad(x - 1, by - 1, slot + 2, slot + 2, 0.05f, 0.05f, 0.06f, 0.9f);
            ui.quad(x, by, slot, slot, 0.14f, 0.14f, 0.16f, i == sel ? 0.95f : 0.82f);
            if (i == sel) {
                ui.quad(x - 1, by - 1, slot + 2, 1, 1, 1, 1, 0.95f);
                ui.quad(x - 1, by + slot, slot + 2, 1, 1, 1, 1, 0.95f);
                ui.quad(x - 1, by - 1, 1, slot + 2, 1, 1, 1, 0.95f);
                ui.quad(x + slot, by - 1, 1, slot + 2, 1, 1, 1, 0.95f);
            }
        }
        ui.flush();
        // tile icons: one batched texture pass
        for (int i = 0; i < 9; i++) {
            if (hotCount[i] <= 0 || hotTile[i] >= TILE_TYPES) continue;
            float x = bx + i * (slot + pad);
            ui.texTileQueued(x + 3, by + 3, slot - 6, slot - 6,
                    DEFS[hotTile[i]].atlas, 1f, 1f);
        }
        ui.flushTex();
        // non-tile items: procedural icons (apple / sticks / wooden pickaxe)
        for (int i = 0; i < 9; i++) {
            if (hotCount[i] <= 0 || hotTile[i] < TILE_TYPES) continue;
            float x = bx + i * (slot + pad) + 3, yy = by + 3, s = slot - 6;
            if (hotTile[i] == APPLE) {
                ui.quad(x + s * 0.18f, yy + s * 0.25f, s * 0.62f, s * 0.6f, 0.85f, 0.12f, 0.10f, 1);
                ui.quad(x + s * 0.26f, yy + s * 0.32f, s * 0.16f, s * 0.16f, 1f, 0.5f, 0.45f, 1);
                ui.quad(x + s * 0.46f, yy + s * 0.06f, s * 0.09f, s * 0.22f, 0.35f, 0.25f, 0.1f, 1);
                ui.quad(x + s * 0.52f, yy + s * 0.02f, s * 0.24f, s * 0.12f, 0.30f, 0.60f, 0.20f, 1);
            } else if (hotTile[i] == STICKS) {
                ui.quad(x + s * 0.12f, yy + s * 0.58f, s * 0.74f, s * 0.14f, 0.55f, 0.40f, 0.20f, 1);
                ui.quad(x + s * 0.12f, yy + s * 0.30f, s * 0.74f, s * 0.14f, 0.64f, 0.47f, 0.25f, 1);
            } else if (hotTile[i] == WOOD_PICK) {
                ui.quad(x + s * 0.42f, yy + s * 0.18f, s * 0.16f, s * 0.72f, 0.55f, 0.40f, 0.20f, 1);
                ui.quad(x + s * 0.14f, yy + s * 0.08f, s * 0.72f, s * 0.18f, 0.56f, 0.56f, 0.58f, 1);
                ui.quad(x + s * 0.14f, yy + s * 0.08f, s * 0.14f, s * 0.30f, 0.68f, 0.68f, 0.70f, 1);
                ui.quad(x + s * 0.72f, yy + s * 0.08f, s * 0.14f, s * 0.30f, 0.42f, 0.42f, 0.45f, 1);
            }
        }
        // counts
        for (int i = 0; i < 9; i++) {
            if (hotCount[i] <= 1) continue;
            float x = bx + i * (slot + pad);
            String c = String.valueOf(hotCount[i]);
            ui.text(x + slot - ui.textWidth(c, 1f) - 1.5f, by + slot - 9.5f, c, 1f,
                    0, 0, 0, 0.9f);
            ui.text(x + slot - ui.textWidth(c, 1f) - 2.5f, by + slot - 10.5f, c, 1f,
                    1, 1, 1, 1f);
        }
        ui.flush();
    }

    /** Tiny crafting popup listing the three recipes; 1-3 or click crafts. */
    private void renderCrafting(UiRenderer ui) {
        if (!craftOpen) return;
        float pw = 152, ph = 60;
        float px = viewX + (viewW - pw) / 2f, py = viewY + 34;
        ui.quad(px - 2, py - 2, pw + 4, ph + 4, 0, 0, 0, 0.85f);
        ui.quad(px, py, pw, ph, 0.13f, 0.14f, 0.17f, 0.97f);
        ui.quad(px, py, pw, 1, ACC_A, ACC_B, 0.90f, 1);
        ui.text(px + 6, py + 4, "CRAFT  (C to close)", 1f, 0.55f, 0.85f, 1f, 1f);
        for (int r = 0; r < RECIPE_TXT.length; r++) {
            float ry = py + 17 + r * 14;
            int[] in = RECIPE_IN[r];
            boolean can = true;
            for (int k = 0; k < in.length; k += 2) {
                if (countItem(in[k]) < in[k + 1]) can = false;
            }
            if (r == 2 && countItem(WOOD_PICK) > 0) can = false;
            boolean hov = mouseX >= px + 4 && mouseX < px + pw - 4
                    && mouseY >= ry - 1 && mouseY < ry + 12;
            if (hov && can) ui.quad(px + 4, ry - 1, pw - 8, 13, 0.25f, 0.40f, 0.70f, 0.85f);
            ui.text(px + 6, ry + 1, (r + 1) + ". " + RECIPE_TXT[r], 0.85f,
                    can ? 0.95f : 0.45f, can ? 0.95f : 0.48f, can ? 0.95f : 0.52f, 0.95f);
            if (can && hov && clickL) craft(r);
        }
        ui.flush();
    }

    private static final float ACC_A = 0.30f, ACC_B = 0.70f;

    /** Death overlay + transient toast messages. */
    private void renderMessages(UiRenderer ui) {
        if (pl.dead) {
            ui.quad(viewX, viewY, viewW, viewH, 0.6f, 0.02f, 0.02f, 0.35f);
            ui.textCentered(viewY + viewH / 2f - 22, "You died!", 2.2f, 0.3f, 0, 0, 0.9f);
            ui.textCentered(viewY + viewH / 2f - 24, "You died!", 2.2f, 1, 0.2f, 0.2f, 1f);
            ui.textCentered(viewY + viewH / 2f + 6, "press R to respawn", 1f, 1, 1, 1, 0.9f);
        }
        if (msg != null && msgT > 0) {
            float a = Math.min(1f, msgT / 0.6f);
            float tw = ui.textWidth(msg, 1.2f);
            ui.text(viewX + (viewW - tw * 1.2f) / 2f + 1, viewY + 30, msg, 1.2f, 0, 0, 0, 0.8f * a);
            ui.text(viewX + (viewW - tw * 1.2f) / 2f, viewY + 29, msg, 1.2f, 1, 1, 1, a);
        }
        ui.flush();
    }

    /** CRT scanlines + vignette, drawn over everything. */
    private void renderCrt(UiRenderer ui) {
        for (float yy = viewY; yy < viewY + viewH; yy += 3) {
            ui.quad(viewX, yy, viewW, 1, 0, 0, 0, 0.05f);
        }
        ui.quad(viewX, viewY, viewW, 6, 0, 0, 0, 0.14f);
        ui.quad(viewX, viewY + viewH - 6, viewW, 6, 0, 0, 0, 0.14f);
        ui.quad(viewX, viewY, 6, viewH, 0, 0, 0, 0.10f);
        ui.quad(viewX + viewW - 6, viewY, 6, viewH, 0, 0, 0, 0.10f);
        ui.flush();
    }

    private void renderBoot(UiRenderer ui) {
        ui.quad(viewX, viewY, viewW, viewH, 0.02f, 0.03f, 0.02f, 1);
        String[] lines = {
                "ATLASCRAFT BIOS  v2.3",
                "640K RAM ................ OK",
                "DISPLAY: CRT 60 Hz ...... OK",
                "AUDIO: 111 WAV SAMPLES .. OK",
                "MOUNTING WORLD IMAGE .... OK",
        };
        float[] when = {0.15f, 0.55f, 0.95f, 1.35f, 1.75f};
        float x = viewX + 14, y = viewY + 14;
        int shown = 0;
        for (int i = 0; i < lines.length; i++) {
            if (bootT >= when[i]) {
                ui.text(x, y + i * 11, lines[i], 1f, 0.10f, 0.32f, 0.10f, 1);
                ui.text(x, y + i * 11 - 1, lines[i], 1f, 0.38f, 0.95f, 0.38f, 1);
                shown = i + 1;
            }
        }
        if (bootT >= 2.05f) {
            ui.text(x, y + lines.length * 11 - 1, "BOOTING MINECRAFT 2D ...", 1f,
                    0.38f, 0.95f, 0.38f, 1);
            // progress bar
            float barW = viewW - 28;
            float fill = Math.max(0f, Math.min(1f, (bootT - 2.05f) / 0.55f));
            ui.quad(x, y + lines.length * 11 + 10, barW, 9, 0.06f, 0.18f, 0.06f, 1);
            ui.quad(x, y + lines.length * 11 + 10, barW * fill, 9, 0.38f, 0.95f, 0.38f, 1);
        } else if ((int) (bootT * 2.5f) % 2 == 0) {
            int ly = (int) y + shown * 11;
            ui.text(x, ly - 1, "_", 1f, 0.38f, 0.95f, 0.38f, 1);
        }
        if (bootT > 0.8f) {
            String skip = "click to skip";
            ui.text(viewX + viewW - ui.textWidth(skip, 1f) - 8,
                    viewY + viewH - 14, skip, 1f, 0.2f, 0.45f, 0.2f, 0.8f);
        }
        ui.flush();
    }

    // ---- tiny deterministic noise (self-contained world gen) --------------------

    private static float hash1(long x, long s) {
        long h = x * 374761393L + s * 668265263L;
        h = (h ^ (h >>> 13)) * 1274126177L;
        return ((h ^ (h >>> 16)) & 0x7FFFFFL) / (float) 0x7FFFFFL;
    }

    private static float hash2(int x, int y, long s) {
        long h = x * 374761393L + y * 668265263L + s * 2246822519L;
        h = (h ^ (h >>> 13)) * 1274126177L;
        return ((h ^ (h >>> 16)) & 0x7FFFFFL) / (float) 0x7FFFFFL;
    }

    private static float vnoise1(float x, long s) {
        int xi = (int) Math.floor(x);
        float f = x - xi;
        float a = hash1(xi, s), b = hash1(xi + 1, s);
        float t = f * f * (3f - 2f * f);
        return a + (b - a) * t;
    }

    private static float vnoise2(float x, float y, long s) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        float fx = x - xi, fy = y - yi;
        float tx = fx * fx * (3f - 2f * fx), ty = fy * fy * (3f - 2f * fy);
        float a = hash2(xi, yi, s), b = hash2(xi + 1, yi, s);
        float c = hash2(xi, yi + 1, s), d = hash2(xi + 1, yi + 1, s);
        float ab = a + (b - a) * tx;
        float cd = c + (d - c) * tx;
        return ab + (cd - ab) * ty;
    }

    // ==============================================================================
    // The mini world: 224 x 72 tiles with hills, deserts, lakes, caves, ores,
    // trees and per-column sky-light tracking.
    // ==============================================================================
    public static final class MiniWorld {
        public static final int W = 224, H = 72, SEA = 30;
        public final byte[] tiles = new byte[W * H];
        public final int[] top = new int[W];             // topmost sky blocker per column
        /** Topmost TERRAIN tile per column (trees excluded) - used for the
         *  underground backdrop so canopies never black out the sky. */
        public final int[] groundTop = new int[W];
        public final List<int[]> glows = new ArrayList<>();
        public int spawnX, spawnY;
        private final long seed;

        public MiniWorld(long seed) {
            this.seed = seed;
            generate();
        }

        public int get(int x, int y) {
            if (x < 0 || x >= W || y < 0 || y >= H) return AIR;
            return tiles[y * W + x] & 0xFF;
        }

        public void set(int x, int y, int t) {
            if (x < 0 || x >= W || y < 0 || y >= H) return;
            int old = tiles[y * W + x] & 0xFF;
            tiles[y * W + x] = (byte) t;
            if (old == GLOWSTONE) {
                for (int i = 0; i < glows.size(); i++) {
                    int[] g = glows.get(i);
                    if (g[0] == x && g[1] == y) {
                        glows.remove(i);
                        break;
                    }
                }
            }
            if (t == GLOWSTONE) glows.add(new int[] {x, y});
            recomputeTop(x);
        }

        private void recomputeTop(int x) {
            top[x] = -1;
            groundTop[x] = -1;
            for (int y = H - 1; y >= 0; y--) {
                int t = tiles[y * W + x] & 0xFF;
                if (top[x] < 0 && t != AIR && t != TALLGRASS && t != WATER) {
                    top[x] = y;
                }
                if (groundTop[x] < 0 && t != AIR && t != TALLGRASS && t != WATER
                        && t != LEAVES && t != LOG) {
                    groundTop[x] = y;
                }
                if (top[x] >= 0 && groundTop[x] >= 0) return;
            }
        }

        // ---- generation ----------------------------------------------------------

        private void generate() {
            Random rng = new Random(seed ^ 0x5DEECE66L);
            float[] h = new float[W];
            boolean[] desert = new boolean[W];
            for (int x = 0; x < W; x++) {
                float n1 = vnoise1(x * 0.05f, seed);           // rolling hills
                float n2 = vnoise1(x * 0.13f, seed + 11);      // detail
                float n3 = vnoise1(x * 0.016f, seed + 29);     // landmass
                float hh = SEA + 2f + (n3 - 0.5f) * 26f + (n1 - 0.5f) * 14f + (n2 - 0.5f) * 6f;
                h[x] = Math.max(10, Math.min(H - 10, Math.round(hh)));
                desert[x] = vnoise1(x * 0.02f, seed + 53) > 0.62f && h[x] > SEA + 2;
            }

            // base terrain
            for (int x = 0; x < W; x++) {
                int hi = (int) h[x];
                boolean beach = hi >= SEA - 2 && hi <= SEA + 1;
                for (int y = 0; y < H; y++) {
                    int t = AIR;
                    if (y <= 1) t = BEDROCK;
                    else if (y < hi - 4) t = STONE;
                    else if (y < hi) t = desert[x] || beach ? SAND : DIRT;
                    else if (y == hi) t = desert[x] || beach ? SAND
                            : (hi < SEA ? DIRT : GRASS);
                    tiles[y * W + x] = (byte) t;
                }
            }

            // caves: blob caverns + worm tunnels (never under water bodies)
            for (int x = 0; x < W; x++) {
                int hi = (int) h[x];
                if (hi <= SEA) continue;
                for (int y = 3; y <= hi; y++) {
                    float blob = vnoise2(x * 0.09f, y * 0.12f, seed + 77);
                    float worm = vnoise2(x * 0.05f, y * 0.07f, seed + 131);
                    boolean carve = blob > 0.745f || (worm > 0.735f && worm < 0.765f);
                    if (!carve) continue;
                    if (y < hi) tiles[y * W + x] = AIR;
                    else if (y == hi && blob > 0.78f) tiles[y * W + x] = AIR;  // surface breach
                }
            }

            // ore veins + deep glowstone pockets
            placeVeins(rng, COAL_ORE, 62, 3, 6, h, H);
            placeVeins(rng, IRON_ORE, 44, 2, 5, h, 44);
            placeVeins(rng, GOLD_ORE, 18, 1, 3, h, 26);
            placeVeins(rng, DIAMOND_ORE, 13, 1, 3, h, 14);
            placeVeins(rng, GLOWSTONE, 9, 2, 4, h, 22);

            // lakes / oceans
            for (int x = 0; x < W; x++) {
                for (int y = (int) h[x] + 1; y <= SEA; y++) {
                    if ((tiles[y * W + x] & 0xFF) == AIR) tiles[y * W + x] = WATER;
                }
            }

            // trees on flat grassland
            for (int x = 3; x < W - 3; x++) {
                int hi = (int) h[x];
                if (hi <= SEA || desert[x]) continue;
                if ((tiles[hi * W + x] & 0xFF) != GRASS) continue;
                if (Math.abs(h[x] - h[x + 1]) > 1 || Math.abs(h[x] - h[x - 1]) > 1) continue;
                if (rng.nextFloat() >= 0.14f) continue;
                if ((tiles[(hi + 1) * W + x] & 0xFF) != AIR) continue;
                int trunkH = 4 + rng.nextInt(2);
                for (int i = 1; i <= trunkH; i++) tiles[(hi + i) * W + x] = LOG;
                int cy = hi + trunkH;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -1; dy <= 2; dy++) {
                        int lx = x + dx, ly = cy + dy;
                        if (lx < 0 || lx >= W || ly < 0 || ly >= H) continue;
                        if (Math.abs(dx) == 2 && dy >= 1) continue;
                        if ((tiles[ly * W + lx] & 0xFF) == AIR) tiles[ly * W + lx] = LEAVES;
                    }
                }
                x += 3;
            }

            // tall grass decoration
            for (int x = 0; x < W; x++) {
                int hi = (int) h[x];
                if (hi + 1 < H && (tiles[hi * W + x] & 0xFF) == GRASS
                        && (tiles[(hi + 1) * W + x] & 0xFF) == AIR
                        && rng.nextFloat() < 0.15f) {
                    tiles[(hi + 1) * W + x] = TALLGRASS;
                }
            }

            for (int x = 0; x < W; x++) recomputeTop(x);
            for (int i = 0; i < tiles.length; i++) {
                if ((tiles[i] & 0xFF) == GLOWSTONE) glows.add(new int[] {i % W, i / W});
            }

            // spawn: first flat grass column near the middle (above the sea)
            spawnX = W / 2;
            for (int d = 0; d < W / 2; d++) {
                int xr = W / 2 + d;
                int xl = W / 2 - d;
                if (xr < W && landAt(xr, h)) { spawnX = xr; break; }
                if (xl >= 0 && landAt(xl, h)) { spawnX = xl; break; }
            }
            spawnY = (int) h[spawnX] + 1;
        }

        private boolean landAt(int x, float[] h) {
            int hi = (int) h[x];
            return hi > SEA && (tiles[hi * W + x] & 0xFF) == GRASS
                    && (tiles[(hi + 1) * W + x] & 0xFF) == AIR;
        }

        private void placeVeins(Random rng, int ore, int tries, int minSize, int maxSize,
                                float[] h, int depthMax) {
            for (int i = 0; i < tries; i++) {
                int x = rng.nextInt(W);
                int hi = Math.min((int) h[x] - 2, depthMax);
                if (hi < 5) continue;
                int y = 3 + rng.nextInt(hi - 3);
                int n = minSize + rng.nextInt(maxSize - minSize + 1);
                int cx = x, cy = y;
                for (int k = 0; k < n; k++) {
                    if (cx >= 0 && cx < W && cy >= 0 && cy < H
                            && (tiles[cy * W + cx] & 0xFF) == STONE) {
                        tiles[cy * W + cx] = (byte) ore;
                    }
                    cx += rng.nextInt(3) - 1;
                    cy += rng.nextInt(3) - 1;
                }
            }
        }
    }

    // ==============================================================================
    // The mini player: 2D physics with gravity, swimming, jump, classic
    // one-block auto-step and fall damage.
    // ==============================================================================
    public static final class MiniPlayer {
        public static final float W2 = 0.3f, HEIGHT = 1.8f;

        public float x, y, vx, vy;
        public boolean onGround, inWater, dead;
        public int faceDir = 1;
        public float walkPhase;
        public float hp = 20f;
        public float hunger = 20f;      // 0..20, starves when empty, heals when full
        public float hurtT;
        public Sfx sfx;

        public void teleport(float nx, float ny) {
            x = nx;
            y = ny;
            vx = 0;
            vy = 0;
        }

        public void step(MiniWorld w, float dt, boolean left, boolean right, boolean jump) {
            if (dead) return;
            float dir = (right ? 1f : 0f) - (left ? 1f : 0f);
            if (dir != 0) faceDir = (int) dir;

            inWater = tileAt(w, x, y + 0.4f) == WATER
                    || tileAt(w, x, y + 1.3f) == WATER;

            float target = dir * (inWater ? 2.7f : 4.4f);
            float accel = (onGround || inWater) ? 13f : 5f;
            vx += (target - vx) * Math.min(1f, accel * dt);
            if (dir == 0 && Math.abs(vx) < 0.02f) vx = 0;

            if (inWater) {
                vy -= 10f * dt;
                if (jump) vy = Math.min(vy + 36f * dt, 3.4f);
                if (vy < -3.2f) vy = -3.2f;
            } else {
                vy -= 26f * dt;
                if (vy < -42f) vy = -42f;
                if (jump && onGround) {
                    vy = 8.2f;
                    onGround = false;
                    hunger = Math.max(0f, hunger - 0.04f);   // jumping costs food
                }
            }
            walkPhase += Math.abs(vx) * dt * 2.6f;

            moveX(w, vx * dt, dir);
            moveY(w, vy * dt);

            if (hurtT > 0) hurtT -= dt;
            // hunger ticks down slowly; a full bar heals fast, a decent one slow
            hunger = Math.max(0f, hunger - dt * 0.045f);
            if (hurtT <= 0 && hp < 20f && hp > 0) {
                if (hunger > 15f) hp = Math.min(20f, hp + dt * 1.2f);
                else if (hunger > 6f) hp = Math.min(20f, hp + dt * 0.4f);
            }
        }

        public void hurt(float d) {
            if (hurtT > 0 || dead || d <= 0) return;
            hp -= d;
            hurtT = 0.5f;
            if (sfx != null) sfx.play("hurt", 0.7f);
            if (hp <= 0) {
                hp = 0;
                dead = true;
            }
        }

        private void moveX(MiniWorld w, float dx, float dir) {
            int steps = (int) Math.ceil(Math.abs(dx) / 0.2f);
            if (steps == 0) return;
            float inc = dx / steps;
            for (int i = 0; i < steps; i++) {
                float nx = x + inc;
                if (!collides(w, nx, y)) {
                    x = nx;
                    continue;
                }
                // classic auto-step: lift <= 1 block, redo the move, settle
                boolean stepped = false;
                if (onGround && !inWater) {
                    float[] lifts = {1.0f, 0.75f, 0.5f, 0.3f};
                    for (float lift : lifts) {
                        if (!collides(w, x, y + lift) && !collides(w, nx, y + lift)) {
                            x = nx;
                            y += lift;
                            settle(w, lift + 0.1f);
                            stepped = true;
                            break;
                        }
                    }
                }
                if (!stepped) {
                    // swimming at the shore: hop onto a 1-block ledge with air above
                    if (inWater && dir != 0) {
                        float probe = dir > 0 ? x + W2 + 0.12f : x - W2 - 0.12f;
                        int ex = (int) Math.floor(probe);
                        int ky = (int) Math.floor(y + 0.15f);
                        if (solidTile(w, ex, ky) && !solidTile(w, ex, ky + 1)
                                && !solidTile(w, ex, ky + 2)
                                && tileAt(w, x, y + 0.4f) == WATER) {
                            vy = Math.max(vy, 5.0f);
                        }
                    }
                    vx = 0;
                    break;
                }
            }
        }

        private void settle(MiniWorld w, float maxDrop) {
            float dropped = 0f;
            while (dropped < maxDrop && !collides(w, x, y - 0.05f)) {
                y -= 0.05f;
                dropped += 0.05f;
            }
            if (collides(w, x, y - 0.05f)) onGround = true;
        }

        private void moveY(MiniWorld w, float dy) {
            int steps = (int) Math.ceil(Math.abs(dy) / 0.2f);
            if (steps == 0) steps = 1;
            float inc = dy / steps;
            boolean falling = vy < -3f;
            onGround = false;
            for (int i = 0; i < steps; i++) {
                float ny = y + inc;
                if (!collides(w, x, ny)) {
                    y = ny;
                    continue;
                }
                if (inc < 0) {
                    int by = (int) Math.floor(ny);
                    y = by + 1f;
                    if (collides(w, x, y)) y += inc;   // paranoia fallback
                    onGround = true;
                    if (falling && !inWater) {
                        float impact = -vy;
                        if (sfx != null) sfx.play(impact > 9f ? "land_hard" : "land_soft", 0.4f);
                        if (impact > 13f) hurt((impact - 13f) * 0.8f);
                    }
                    vy = 0;
                } else {
                    vy = 0;
                }
                break;
            }
        }

        private boolean collides(MiniWorld w, float px, float py) {
            float x0 = px - W2, x1 = px + W2, y0 = py, y1 = py + HEIGHT;
            int tx0 = (int) Math.floor(x0), tx1 = (int) Math.floor(x1 - 1e-4f);
            int ty0 = (int) Math.floor(y0), ty1 = (int) Math.floor(y1 - 1e-4f);
            for (int ty = ty0; ty <= ty1; ty++) {
                for (int tx = tx0; tx <= tx1; tx++) {
                    if (solidTile(w, tx, ty)) return true;
                }
            }
            return false;
        }

        private static int tileAt(MiniWorld w, float fx, float fy) {
            return w.get((int) Math.floor(fx), (int) Math.floor(fy));
        }

        public static boolean solidTile(MiniWorld w, int tx, int ty) {
            if (tx < 0 || tx >= MiniWorld.W || ty < 0) return true;
            if (ty >= MiniWorld.H) return false;
            return DEFS[w.tiles[ty * MiniWorld.W + tx] & 0xFF].solid;
        }
    }
}
