package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.player.Player;
import com.mineclone.world.World;

/**
 * R3-B: a thrown trident. Faster than an arrow, longer range, damage 8.
 *
 * Lifecycle:
 *  - thrown by ItemBehavior.useItem (trident_throw plays at the thrower),
 *  - flies ballistically with light drag (flatter than an arrow),
 *  - sticks into the first solid block (trident_impact), where it waits to
 *    be picked up again by its thrower (ItemBehavior.tickTridents),
 *  - LOYALTY enchant: {@code returnDelay = 2.0 + 1.0*level} seconds after
 *    the throw it turns around (trident_return) and flies home to its
 *    owner - the return flight ignores block collisions (vanilla noPhysics
 *    behaviour) so a trident that already STUCK into the ground still
 *    un-sticks and comes back; ItemBehavior.tickTridents re-collects it
 *    on contact,
 *  - CHANNELING: when a channeling trident hits during a thunderstorm the
 *    ItemBehavior tick lights a fire bolt at the hit point (Weather.public
 *    API has no strike-at-position trigger, so the bolt is a FIRE block +
 *    thunder sound - documented in the R3-B report),
 *  - mob hits are detected by the ItemBehavior tick (it owns the mob list),
 *    which plays trident_hit and hurts the mob for {@link #DAMAGE}.
 *
 * Sounds travel through {@link #pendingSound} (consumed every tick by
 * ItemBehavior.consumeEntitySounds) because entities have no SoundManager.
 */
public final class TridentEntity extends Entity {
    public static final int DAMAGE = 8;
    public static final double THROW_SPEED = 30.0;   // m/s, ~2x a full-draw arrow
    public static final double LIFETIME = 40.0;
    public static final double PICKUP_DIST = 1.6;
    /** Loyalty return delay seconds for level L: (40 + 10*L) sim ticks at
     *  20 Hz vanilla tick rate == 2.0 + 1.0*L seconds of this 60 Hz sim. */
    public static double loyaltyDelay(int level) { return 2.0 + Math.max(0, level); }
    public static final double RETURN_SPEED = 22.0;

    public Player owner;              // thrower (null = orphaned, never returns)
    public int loyalty = 0;           // Loyalty enchant level (0 = none)
    public boolean channeling = false;// Channeling enchant present
    /** The stack this trident carries (dmg/enchant preserved); restored to
     *  the owner's inventory on pickup by ItemBehavior.tickTridents. */
    public com.mineclone.inventory.ItemStack carried = null;

    public boolean stuck = false;
    public boolean returning = false;
    private double returnDelay;
    private double returningTime = 0;

    public double lastVX, lastVY, lastVZ;
    public double prevX, prevY, prevZ;

    // ---- pending entity-sound queue (consumed by ItemBehavior) --------------
    public String pendingSound = null;
    public float pendingVol = 0.9f;
    public double psX, psY, psZ;

    public TridentEntity(double x, double y, double z,
                         double vx, double vy, double vz,
                         Player owner, int loyalty, boolean channeling) {
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.owner = owner;
        this.loyalty = loyalty;
        this.channeling = channeling;
        this.returnDelay = loyaltyDelay(loyalty);
        width = 0.12;
        height = 0.12;
    }

    /** Queues a world-positioned sound at the entity's current position. */
    public void queueSound(String name, float vol) {
        pendingSound = name;
        pendingVol = vol;
        psX = x; psY = y; psZ = z;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        if (age > LIFETIME) { dead = true; return; }

        if (stuck) {
            // Loyalty: even a STUCK trident turns around after the delay (a
            // thrown trident can land well before returnDelay, and the stuck
            // early-return used to preempt the loyalty check forever).
            if (loyalty > 0 && owner != null && age >= returnDelay) {
                stuck = false;
                returning = true;
                queueSound("trident_return", 0.9f);
                // fall through to the return flight below
            } else {
                return;   // waits for pickup; ItemBehavior handles it
            }
        }

        // ---- Loyalty return flight ------------------------------------------
        if (returning && owner != null) {
            returningTime += dt;
            if (returningTime > 6.0) { dead = true; return; }   // lost
            double dx = owner.x - x, dy = (owner.y + 1.2) - y, dz = owner.z - z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d < PICKUP_DIST * 0.6) {
                // homing converged: hold position here (ItemBehavior.tickTridents
                // re-collects the trident at PICKUP_DIST and restores the stack)
                vx = vy = vz = 0;
                return;
            }
            double k = Math.min(1.0, 10.0 * dt);
            vx += (dx / d * RETURN_SPEED - vx) * k;
            vy += (dy / d * RETURN_SPEED - vy) * k;
            vz += (dz / d * RETURN_SPEED - vz) * k;
        } else if (loyalty > 0 && age >= returnDelay && owner != null) {
            returning = true;
            queueSound("trident_return", 0.9f);
        } else {
            // ballistic flight: lighter gravity + less drag than an arrow
            lastVX = vx; lastVY = vy; lastVZ = vz;
            vy -= Config.GRAVITY * 0.45 * dt;
            double drag = Math.max(0.0, 1.0 - 0.25 * dt);
            vx *= drag; vz *= drag;
            if (vy < -Config.TERMINAL_VELOCITY) vy = -Config.TERMINAL_VELOCITY;
        }
        lastVX = vx; lastVY = vy; lastVZ = vz;

        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        // a returning (Loyalty) trident ignores block collisions - vanilla
        // sets noPhysics for the homing flight, so it also escapes the block
        // it stuck into instead of re-sticking every tick
        if (!returning && world.isSolid((int) Math.floor(nx), (int) Math.floor(ny), (int) Math.floor(nz))) {
            stuck = true;
            vx = vy = vz = 0;
            queueSound("trident_impact", 1.0f);
            return;
        }
        x = nx; y = ny; z = nz;
        if (!returning && world.isSolid((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))) {
            stuck = true;
            vx = vy = vz = 0;
            queueSound("trident_impact", 1.0f);
        }
    }
}
