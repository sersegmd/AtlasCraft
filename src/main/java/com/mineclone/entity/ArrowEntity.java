package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.World;

/**
 * A shot arrow: flies ballistically, sticks into blocks for a while and
 * damages mobs on direct hits. Rendered as the extruded arrow sprite
 * oriented along its velocity (see Game.renderEntities).
 *
 * R3-B variants (see Items.SPECTRAL_ARROW / Items.POISON_ARROW):
 *  - SPECTRAL: +2 damage; the render side draws a glowing trail while in
 *    flight (Game patch - particles.spawnDamage along the flight path),
 *  - POISON: on a mob hit the arrow STAYS in the world (stuck in the mob's
 *    position) and ticks 1 damage every 1.5 s for 8 s against the poisoned
 *    mob - the poison logic lives HERE (ArrowEntity owns the timers) so no
 *    Mob.java change is needed; the mob dies through its normal hurt path.
 *    The poison state survives because Game keeps stuck arrows ticking.
 */
public final class ArrowEntity extends Entity {
    public static final double LIFETIME = 30.0;      // despawn seconds
    public static final double STUCK_TIME = 4.0;     // sticks in a block before vanishing

    // ---- R3-B arrow variants ------------------------------------------------
    public static final int VARIANT_PLAIN    = 0;
    public static final int VARIANT_SPECTRAL = 1;
    public static final int VARIANT_POISON   = 2;
    /** Poison damage-over-time tuning (task spec: 1 dmg / 1.5 s for 8 s). */
    public static final double POISON_SECONDS    = 8.0;
    public static final double POISON_HIT_EVERY  = 1.5;
    public static final int    POISON_DAMAGE     = 1;
    /** Spectral arrows hit this much harder (task spec: +2). */
    public static final int    SPECTRAL_BONUS    = 2;

    public boolean stuck = false;
    public double stuckTimer = 0;
    public int damage = 5;
    public int variant = VARIANT_PLAIN;   // R3-B: 0 plain, 1 spectral, 2 poison

    // R3-B poison state (only meaningful for VARIANT_POISON after a hit)
    public Mob poisonTarget = null;
    public double poisonTimer = 0;
    public double poisonTick = 0;

    // last-frame velocity (kept for render orientation while stuck)
    public double lastVX, lastVY, lastVZ;
    // previous sim position for render-time interpolation
    public double prevX, prevY, prevZ;
    private boolean hitThisStep = false;

    public ArrowEntity(double x, double y, double z, double vx, double vy, double vz, int damage) {
        this(x, y, z, vx, vy, vz, damage, VARIANT_PLAIN);
    }

    /** R3-B: variant-aware constructor (spectral arrows hit +2 harder). */
    public ArrowEntity(double x, double y, double z, double vx, double vy, double vz,
                       int damage, int variant) {
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.damage = damage + (variant == VARIANT_SPECTRAL ? SPECTRAL_BONUS : 0);
        this.variant = variant;
        width = 0.1;
        height = 0.1;
    }

    /** Returns (and clears) whether this arrow hit a mob during update. */
    public boolean consumedHit() {
        boolean h = hitThisStep;
        hitThisStep = false;
        return h;
    }

    /** R3-B: converts this arrow into a poison carrier for the hit mob:
     *  the arrow survives (stuck where it hit) and ticks poison damage. */
    public void poisonMob(Mob target) {
        poisonTarget = target;
        poisonTimer = POISON_SECONDS;
        poisonTick = POISON_HIT_EVERY;
        stuck = true;
        stuckTimer = POISON_SECONDS + 0.5;
        vx = vy = vz = 0;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        if (age > LIFETIME) { dead = true; return; }

        if (stuck) {
            // R3-B: a poisoned carrier keeps ticking while "stuck"
            if (poisonTarget != null && poisonTimer > 0) {
                poisonTimer -= dt;
                poisonTick -= dt;
                if (poisonTick <= 0) {
                    poisonTick = POISON_HIT_EVERY;
                    if (poisonTarget.dead || poisonTarget.dying) {
                        poisonTimer = 0;        // target died: stop early
                    } else {
                        poisonTarget.hurt(POISON_DAMAGE, x, z);
                    }
                }
                if (poisonTimer <= 0) {
                    poisonTarget = null;
                    dead = true;
                    return;
                }
            }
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
