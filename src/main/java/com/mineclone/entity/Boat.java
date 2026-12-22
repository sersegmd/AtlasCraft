package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.Block;
import com.mineclone.world.MobSpawns;
import com.mineclone.world.World;

import java.util.List;

/**
 * A rideable oak boat (R3-A): floats on the water surface, is steered with
 * the WASD paddle pattern (forward accelerates, left/right turn), drags to
 * a stop on land, and breaks into planks when smashed or after a hard
 * landing. Physics mirrors {@link Minecart}: the game reroutes rider input
 * to {@link #controlRide(float, float)} and follows the boat with the
 * camera (see the Game.java patch notes in the R3-A report).
 *
 * Rendering is done by MobRenderer from the static {@link #LIVE} registry,
 * textured with the real vanilla entity/boat/oak.png sheet. Boats are
 * ticked from MobSpawns.onWorldTick (fixed 60 Hz step), so no Game.java
 * update hook is required.
 */
public final class Boat extends Entity {

    /** Every live boat (rendered by MobRenderer, ticked by MobSpawns). */
    public static final List<Boat> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** Item drops from broken boats (planks - no boat item exists yet). */
    public static final List<ItemEntity> PENDING_DROPS =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** Fixed sim step used by the MobSpawns ticker. */
    public static final double FIXED_DT = 1.0 / 60.0;

    /** Paddle acceleration while the rider holds forward (blocks/s^2). */
    public static final double PADDLE_ACCEL = 6.5;
    /** Top water speed (blocks/s). */
    public static final double MAX_SPEED = 7.0;
    /** Height above the water cell bottom the hull settles at. */
    private static final double SURFACE_SIT = 0.72;

    /** Set by the game while the player rides; cleared by dismount(). */
    public boolean riddenByPlayer = false;
    /** Facing / travel direction (radians, -Z at 0 like mobs). */
    public float yaw = 0;
    /** Previous sim position for render-time interpolation. */
    public double prevX, prevY, prevZ;

    private World homeWorld;
    private double paddleSoundTimer = 0;

    public Boat(World w, double x, double y, double z) {
        this.homeWorld = w;
        this.x = x;
        this.y = y;
        this.z = z;
        this.prevX = x; this.prevY = y; this.prevZ = z;
        width = 1.2;
        height = 0.5;
        LIVE.add(this);
    }

    /** Contract spawn API: places a new oak boat on the water at (x, y, z). */
    public static Boat spawn(World w, double x, double y, double z) {
        return new Boat(w, x, y, z);
    }

    /** Fixed-step ticker for every live boat (called by MobSpawns). */
    public static void updateAll(World world, double dt) {
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                Boat b = LIVE.get(i);
                b.update(world, dt);
                if (b.dead) LIVE.remove(i);
            }
        }
    }

    /** Contract: forward (-1..1) paddle thrust, strafe (-1..1) turn. */
    public void controlRide(float forward, float strafe) {
        if (dead) return;
        if (Math.abs(strafe) > 0.01f) {
            yaw += strafe * 2.4f * (float) FIXED_DT;
        }
        double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
        vx += fx * forward * PADDLE_ACCEL * FIXED_DT;
        vz += fz * forward * PADDLE_ACCEL * FIXED_DT;
        double sp = Math.hypot(vx, vz);
        if (sp > MAX_SPEED) {
            vx = vx / sp * MAX_SPEED;
            vz = vz / sp * MAX_SPEED;
        }
    }

    /** Contract: the rider got off (sneak). */
    public void dismount() {
        riddenByPlayer = false;
    }

    /** Breaks the boat: planks drop + poof, then unregisters. */
    public void breakBoat() {
        if (dead) return;
        dead = true;
        PENDING_DROPS.add(new ItemEntity(Block.PLANKS, 3, x, y + 0.3, z));
        if (com.mineclone.render.Particles.active != null) {
            com.mineclone.render.Particles.active.spawnDeathPoof(x, y + 0.3, z);
        }
        LIVE.remove(this);
    }

    /** Advances the boat one fixed 60 Hz step (called by MobSpawns). */
    public void update(World world, double dt) {
        if (dead) return;
        if (world != homeWorld) {              // world reset: stale boat
            dead = true;
            LIVE.remove(this);
            return;
        }
        age += dt;
        prevX = x; prevY = y; prevZ = z;

        int fx = (int) Math.floor(x), fz = (int) Math.floor(z);
        int feetCell = world.getBlock(fx, (int) Math.floor(y + 0.15), fz);
        int midCell = world.getBlock(fx, (int) Math.floor(y + 0.45), fz);
        boolean inWater = Block.isWater(feetCell) || Block.isWater(midCell);
        inWater = inWater || Block.isLava(feetCell) || Block.isLava(midCell);
        inWater = !Block.isLava(feetCell) && !Block.isLava(midCell)
                && (Block.isWater(feetCell) || Block.isWater(midCell));

        if (inWater) {
            // spring to the water surface of the current cell
            double surface = Math.floor(y) + SURFACE_SIT;
            vy += (surface - y) * 14.0 * dt;
            vy *= Math.max(0.0, 1.0 - 6.0 * dt);
            double drag = Math.pow(0.45, dt);          // water resistance
            vx *= drag;
            vz *= drag;
        } else {
            vy -= Config.GRAVITY * dt;
            double drag = Math.pow(0.02, dt);          // land: nearly stops
            vx *= drag;
            vz *= drag;
        }

        double vyBefore = vy;
        boolean wasGround = onGround;
        moveWithCollisions(world, dt);

        // hard landing breaks the hull (like a minecart fall)
        if (onGround && !wasGround && vyBefore < -12.0) {
            breakBoat();
            return;
        }

        // paddle strokes: real vanilla loop sounds while moving
        if (riddenByPlayer && Math.hypot(vx, vz) > 0.8) {
            paddleSoundTimer -= dt;
            if (paddleSoundTimer <= 0) {
                paddleSoundTimer = 0.45;
                MobSpawns.play(inWater ? "boat_paddle_water" : "boat_paddle_land",
                        0.85f, x, y, z);
            }
        }
    }
}
