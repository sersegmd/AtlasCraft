package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.World;

/**
 * A shot arrow: flies ballistically, sticks into blocks for a while and
 * damages mobs on direct hits. Rendered as the extruded arrow sprite
 * oriented along its velocity (see Game.renderEntities).
 */
public final class ArrowEntity extends Entity {
    public static final double LIFETIME = 30.0;      // despawn seconds
    public static final double STUCK_TIME = 4.0;     // sticks in a block before vanishing

    public boolean stuck = false;
    public double stuckTimer = 0;
    public int damage = 5;
    // last-frame velocity (kept for render orientation while stuck)
    public double lastVX, lastVY, lastVZ;
    // previous sim position for render-time interpolation
    public double prevX, prevY, prevZ;
    private boolean hitThisStep = false;

    public ArrowEntity(double x, double y, double z, double vx, double vy, double vz, int damage) {
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.damage = damage;
        width = 0.1;
        height = 0.1;
    }

    /** Returns (and clears) whether this arrow hit a mob during update. */
    public boolean consumedHit() {
        boolean h = hitThisStep;
        hitThisStep = false;
        return h;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        if (age > LIFETIME) { dead = true; return; }

        if (stuck) {
            stuckTimer -= dt;
            if (stuckTimer <= 0) dead = true;
            return;
        }

        lastVX = vx; lastVY = vy; lastVZ = vz;
        // light ballistic drag (arrows are much lighter than the player)
        vy -= Config.GRAVITY * 0.55 * dt;
        double drag = Math.max(0.0, 1.0 - 0.6 * dt);
        vx *= drag; vz *= drag;
        if (vy < -Config.TERMINAL_VELOCITY) vy = -Config.TERMINAL_VELOCITY;

        // advance + block collision (arrow sticks into the first solid block)
        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        if (world.isSolid((int) Math.floor(nx), (int) Math.floor(ny), (int) Math.floor(nz))) {
            stuck = true;
            stuckTimer = STUCK_TIME;
            vx = vy = vz = 0;
            return;
        }
        x = nx; y = ny; z = nz;

        // ground stop safety (should not normally trigger: solid check above)
        if (world.isSolid((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))) {
            stuck = true;
            stuckTimer = STUCK_TIME;
        }
    }

    /** Called by Game when the arrow's head enters a mob's AABB. */
    public void hitMob() {
        hitThisStep = true;
    }
}
