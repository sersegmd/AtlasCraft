package com.mineclone.entity;

import com.mineclone.world.Block;
import com.mineclone.world.World;

import java.util.List;

/**
 * A rideable minecart (26.2): rides rails, boosts on powered rails, brakes
 * hard on unpowered ones, falls off broken track and can be driven by the
 * riding player.
 *
 * Physics model (vanilla-flavoured, dt-based so it matches the game's
 * variable frame rate):
 *  - the cart snaps to the rail line (x or z centered on the rail cell,
 *    feet at the cell bottom + a small ride offset, like the flat rail art);
 *  - RAIL_POWERED that is powered accelerates the cart up to MAX_SPEED,
 *    unpowered RAIL_POWERED brakes strongly (vanilla stop-in-half-a-second);
 *  - plain rails decay speed by gentle friction;
 *  - at a rail intersection (90-degree turn) the cart keeps its speed and
 *    switches axes toward the continuation;
 *  - with no rail under the cart it becomes a free body (gravity + the
 *    base-class swept AABB collision) and rolls to a halt on the ground -
 *    exactly like the classic game, where carts survive broken track;
 *  - a hard landing (fall damage) breaks the cart: an Items.MINECART drop
 *    is queued on the existing ItemEntity path plus a smoke poof.
 *
 * Rendering is done by MobRenderer (A3) from the static {@link #LIVE}
 * registry, because Game.java only drives update() and has no draw call for
 * carts. Detector rails find carts through the same registry.
 */
public final class Minecart extends Entity {

    // ---- Static registries -----------------------------------------------------
    //  Game constructs carts directly (new Minecart(world, x, y, z)) and keeps
    //  them in a private list; these static registries are the bridge for the
    //  renderer (draw every live cart) and for World (detector-rail checks).
    /** Every live cart, newest last; entries remove themselves on death. */
    public static final List<Minecart> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /**
     * Item drops produced by broken carts (Items.MINECART). Game.java owns
     * the real world item list, so carts queue their drops here; draining
     * needs one line in the game loop:
     * {@code Minecart.PENDING_DROPS.forEach(items::add); Minecart.PENDING_DROPS.clear();}
     */
    public static final List<ItemEntity> PENDING_DROPS =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    // ---- Tuning ----------------------------------------------------------------
    /** Top speed on rails, blocks per second (vanilla ~8 m/s). */
    public static final double MAX_SPEED = 8.0;
    /** Acceleration from a powered rail, blocks per second². */
    public static final double BOOST_ACCEL = 2.0;
    /** Player control impulse acceleration, blocks per second². */
    public static final double CONTROL_ACCEL = 3.0;
    /** Rail friction: fraction of speed kept per second. */
    private static final double RAIL_FRICTION = 0.62;   // v *= 0.62^dt
    /** Unpowered powered rail: strong brake fraction per second. */
    private static final double BRAKE_FRICTION = 0.02;
    /** Free-body (derailed) ground friction per second. */
    private static final double GROUND_FRICTION = 0.12;
    /** Ride height above the rail cell bottom (flat rail art sits low). */
    private static final double RIDE_OFFSET = 0.06;
    /** Landing speed that breaks the cart (fall damage, vanilla-ish). */
    private static final double BREAK_FALL_SPEED = 10.0;

    // ---- State -----------------------------------------------------------------
    /** Set by Game while the player rides; cleared by dismount(). */
    public boolean riddenByPlayer = false;
    /** R3-A cart variants: 0 plain, 1 chest (27-slot storage), 2 furnace. */
    public final int variant;
    /** Furnace cart: seconds of self-propulsion left (720 ticks = 12 s). */
    public double fuelSeconds = 0;
    /** Chest cart contents (transient; dropped on break - see report note). */
    private com.mineclone.inventory.ItemStack[] chestInventory;
    /** Facing / travel direction for rendering (radians, -Z at 0 like mobs). */
    public float yaw = 0;
    private float prevYaw = 0;
    /** Previous sim position for render-time interpolation (renderer-side). */
    public double prevX, prevY, prevZ;
    /** The world this cart was placed in (a reset creates a new instance). */
    private World homeWorld;
    /** 0 = moving along X, 1 = moving along Z (kept through intersections). */
    private int axis = -1;
    /** True while riding a detector rail (edge detection for the pulse). */
    private boolean onDetector = false;

    public Minecart(World w, double x, double y, double z) {
        this(w, x, y, z, 0);
    }

    /** R3-A variant constructor: 0 plain, 1 chest minecart, 2 furnace minecart. */
    public Minecart(World w, double x, double y, double z, int variant) {
        this.homeWorld = w;
        this.variant = Math.max(0, Math.min(2, variant));
        // Game places carts at the rail cell's y (its bottom); the cart rides
        // a hand's width above the rail plate.
        this.x = x;
        this.y = y + RIDE_OFFSET;
        this.z = z;
        this.prevX = x; this.prevY = this.y; this.prevZ = z;
        width = 0.98;          // fits a 1-block tunnel, like vanilla
        height = 0.7;
        LIVE.add(this);
    }

    /** Current travel yaw (prev/current are identical - the cart has no
     *  render alpha in the pipeline; kept as a hook for a future pass). */
    public float renderYaw() { return yaw; }

    /** Contract: forward/backward impulse from the riding player (Game calls
     *  this every frame with -1/0/1). Accelerates along the cart's current
     *  travel direction; a stationary cart with no known axis pushes along
     *  its facing. */
    public void control(int forward) {
        if (dead || forward == 0) return;
        double speed = Math.sqrt(vx * vx + vz * vz);
        double dx, dz;
        if (speed > 0.05) {
            dx = vx / speed; dz = vz / speed;            // along current motion
        } else if (axis == 0) {
            dx = 1; dz = 0;
        } else if (axis == 1) {
            dx = 0; dz = 1;
        } else {
            dx = -Math.sin(yaw); dz = -Math.cos(yaw);    // along the cart's facing
        }
        double a = CONTROL_ACCEL * (forward > 0 ? 1 : -1);
        vx += dx * a;
        vz += dz * a;
        capSpeed();
    }

    /** Contract: the rider got off (sneak) - reset the rider-side state. */
    public void dismount() {
        riddenByPlayer = false;
        // the cart keeps its momentum, exactly like the classic game
    }

    // ---- R3-A: chest + furnace cart API ----------------------------------------

    /** Chest cart storage: a lazily created 27-slot array (transient). */
    public com.mineclone.inventory.ItemStack[] inventory() {
        if (chestInventory == null) {
            chestInventory = new com.mineclone.inventory.ItemStack[27];
            java.util.Arrays.fill(chestInventory, com.mineclone.inventory.ItemStack.EMPTY);
        }
        return chestInventory;
    }

    /** True when this cart can store items. */
    public boolean isChestCart() { return variant == 1; }

    /** True when this cart self-propels while fueled. */
    public boolean isFurnaceCart() { return variant == 2; }

    /** Furnace cart fueling: coal or charcoal lights it for 720 ticks (12 s). */
    public boolean addFuel(int itemId) {
        if (variant != 2) return false;
        if (itemId != com.mineclone.inventory.Items.COAL
                && itemId != com.mineclone.inventory.Items.CHARCOAL) return false;
        fuelSeconds = 12.0;
        return true;
    }

    /** Breaks the cart: queues an Items.MINECART drop on the ItemEntity path
     *  plus the classic smoke poof, then unregisters. Variant carts spill
     *  their extras (chest contents, chest block, furnace block). */
    private void breakCart() {
        if (dead) return;
        dead = true;
        PENDING_DROPS.add(new ItemEntity(com.mineclone.inventory.Items.MINECART,
                1, x, y + 0.3, z));
        if (variant == 1) {
            PENDING_DROPS.add(new ItemEntity(Block.CHEST, 1, x, y + 0.5, z));
            com.mineclone.inventory.ItemStack[] inv = inventory();
            for (com.mineclone.inventory.ItemStack s : inv) {
                if (!s.isEmpty() && s.count > 0) {
                    PENDING_DROPS.add(new ItemEntity(s.id, s.count, x, y + 0.7, z));
                }
            }
        } else if (variant == 2) {
            PENDING_DROPS.add(new ItemEntity(Block.FURNACE, 1, x, y + 0.5, z));
        }
        if (com.mineclone.render.Particles.active != null) {
            com.mineclone.render.Particles.active.spawnDeathPoof(x, y + 0.35, z);
        }
        LIVE.remove(this);
    }

    @Override
    public void update(World world, double dt) {
        if (dead) return;
        // a world reset swaps the World instance: stale carts from the old
        // world unregister silently (Game keeps calling update forever)
        if (world != homeWorld) {
            dead = true;
            LIVE.remove(this);
            return;
        }
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        prevYaw = yaw;

        // ---- rail under the cart (before moving) --------------------------------
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y - RIDE_OFFSET);
        int bz = (int) Math.floor(z);
        int rail = world.getBlock(bx, by, bz);

        if (Block.isRail(rail)) {
            // axis from neighbouring rails; intersections keep the previous
            // axis so a cart rides straight through a crossing
            boolean railX = Block.isRail(world.getBlock(bx + 1, by, bz))
                         || Block.isRail(world.getBlock(bx - 1, by, bz));
            boolean railZ = Block.isRail(world.getBlock(bx, by, bz + 1))
                         || Block.isRail(world.getBlock(bx, by, bz - 1));
            if (railX && !railZ) axis = 0;
            else if (railZ && !railX) axis = 1;
            else if (axis == -1) axis = 0;

            // a cart is CONSTRAINED to the rail line: project the horizontal
            // speed onto the rail axis and absorb any perpendicular push
            // (a 90-degree curve keeps the full speed, like vanilla)
            double speedAlong = axis == 0 ? vx : vz;
            double otherSpeed = axis == 0 ? vz : vx;
            if (Math.abs(speedAlong) < Math.abs(otherSpeed)) {
                double dir = speedAlong != 0 ? Math.signum(speedAlong)
                        : (otherSpeed != 0 ? Math.signum(otherSpeed) : 1.0);
                speedAlong = Math.max(Math.abs(speedAlong), Math.abs(otherSpeed)) * dir;
            }
            if (axis == 0) { vx = speedAlong; vz = 0; }
            else           { vz = speedAlong; vx = 0; }
            double speed = Math.abs(speedAlong);

            // ---- powered rail boost / brake (on the cell we are leaving) -------
            if (rail == Block.RAIL_POWERED) {
                if (world.isPoweredHere(bx, by, bz)) {
                    if (speed > 0.05) {
                        double boosted = speed + BOOST_ACCEL * dt;
                        speedAlong = Math.signum(speedAlong) * boosted;
                    }
                } else {
                    speedAlong *= Math.pow(BRAKE_FRICTION, dt);   // strong brake
                }
            } else {
                speedAlong *= Math.pow(RAIL_FRICTION, dt);        // gentle decay
            }
            // R3-A: a fueled furnace cart self-propels (vanilla) and shoves
            // carts ahead of it along the track
            if (variant == 2 && fuelSeconds > 0) {
                fuelSeconds -= dt;
                double dir = speedAlong != 0 ? Math.signum(speedAlong)
                        : (axis == 0 ? 1.0 : 1.0);
                if (speed < MAX_SPEED * 0.85) {
                    speedAlong += dir * 1.6 * dt;
                }
                pushCartsAhead(world, axis, speedAlong, dt);
            }
            if (axis == 0) { vx = speedAlong; } else { vz = speedAlong; }

            // ---- integrate along the rail line ---------------------------------
            if (axis == 0) {
                x += vx * dt;
                if (Math.abs(vx) > 0.01) yaw = vx > 0 ? (float) (Math.PI / 2) : (float) (-Math.PI / 2);
            } else {
                z += vz * dt;
                if (Math.abs(vz) > 0.01) yaw = vz > 0 ? 0f : (float) Math.PI;
            }

            // ---- snap to the rail cell we are on now ---------------------------
            int nbx = (int) Math.floor(x);
            int nbz = (int) Math.floor(z);
            int here = world.getBlock(nbx, by, nbz);
            if (Block.isRail(here)) {
                x = nbx + 0.5;
                z = nbz + 0.5;
                y = by + RIDE_OFFSET;
                vy = 0;
                onGround = true;
            } else {
                // track ended: keep the position mid-cell; from the next tick
                // the cart is a free body and falls / rolls on (classic)
                y = by + RIDE_OFFSET;
                vy = 0;
            }

            // ---- detector rail edges pulse the redstone network ----------------
            boolean detector = Block.isRail(here) && here == Block.RAIL_DETECTOR;
            if (detector != onDetector) {
                onDetector = detector;
                // carts are not block edits, so the rail's power change must
                // refresh its network by hand (enter = power, leave = clear)
                world.recomputeRedstone(bx, by, bz);
                world.recomputeRedstone(nbx, by, nbz);
            }
        } else {
            // ---- derailed: free body ------------------------------------------
            if (onDetector) {
                onDetector = false;
                world.recomputeRedstone(bx, by, bz);
            }
            axis = -1;
            double vBefore = vy;
            applyGravity(world, dt, 24.0);          // carts are heavy
            moveWithCollisions(world, dt);
            if (onGround) {
                double f = Math.pow(GROUND_FRICTION, dt);
                vx *= f; vz *= f;
            }
            // fall damage: a hard landing breaks the cart (vanilla rule)
            if (onGround && vBefore < -BREAK_FALL_SPEED) {
                breakCart();
                return;
            }
        }

        capSpeed();
        if (riddenByPlayer) {
            // kill residual creep so a held-still cart does not jitter
            if (Math.abs(vx) < 0.02) vx = 0;
            if (Math.abs(vz) < 0.02) vz = 0;
        }
    }

    /** Clamps the horizontal speed to MAX_SPEED. */
    private void capSpeed() {
        double sp = Math.sqrt(vx * vx + vz * vz);
        if (sp > MAX_SPEED) {
            vx = vx / sp * MAX_SPEED;
            vz = vz / sp * MAX_SPEED;
        }
    }

    /** Furnace cart: shoves any cart directly ahead along our travel axis so
     *  the train keeps together (vanilla furnace-cart push). */
    private void pushCartsAhead(World world, int myAxis, double mySpeedAlong, double dt) {
        if (Math.abs(mySpeedAlong) < 0.2) return;
        List<Minecart> live = LIVE;
        synchronized (live) {
            for (Minecart other : live) {
                if (other == this || other.dead) continue;
                double dx = other.x - x, dz = other.z - z;
                double ahead = myAxis == 0 ? Math.signum(mySpeedAlong) * dx
                        : Math.signum(mySpeedAlong) * dz;
                double lateral = myAxis == 0 ? Math.abs(dz) : Math.abs(dx);
                if (ahead > 0 && ahead < 1.6 && lateral < 0.9) {
                    if (myAxis == 0) other.vx = Math.signum(mySpeedAlong)
                            * Math.max(Math.abs(other.vx), Math.abs(mySpeedAlong) * 0.9);
                    else other.vz = Math.signum(mySpeedAlong)
                            * Math.max(Math.abs(other.vz), Math.abs(mySpeedAlong) * 0.9);
                }
            }
        }
    }
}
