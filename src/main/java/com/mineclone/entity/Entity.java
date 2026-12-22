package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.Block;
import com.mineclone.world.World;

/**
 * Base class for all dynamic entities (mobs, dropped items): gravity,
 * water buoyancy and the same swept axis-separated AABB collision the
 * player uses. Subclasses implement their behaviour in update().
 */
public abstract class Entity {
    public double x, y, z;       // feet position (center of the base)
    public double vx, vy, vz;
    public double width  = 0.6;  // full AABB width
    public double height = 0.6;  // full AABB height
    public boolean onGround;
    public boolean inWater;
    public boolean dead = false;
    public double age = 0;
    public float hurtTime = 0;   // red flash timer

    private static final double EPS = 1e-4;

    public double halfW() { return width / 2; }

    /**
     * True when this entity should FLOAT AT the water surface (USER rule:
     * every mob swims). Plain entities (items, arrows, ...) keep the legacy
     * sink-slowly buoyancy so item drops and projectiles behave exactly as
     * before.
     */
    protected boolean surfaceFloats() { return false; }

    /** Surface-float controller constants (mobs only). The rise/sink pair
     *  switches exactly at the waterline probe, so the body settles into a
     *  soft bob with the top of its AABB at the surface. */
    private static final double SURF_LIFT = 9.0;     // net rise ~ +2.4 with GRAVITY 30
    private static final double SURF_RISE_CAP = 1.6; // never launches out of the water

    /** Gravity + water buoyancy for one fixed step. */
    protected void applyGravity(World w, double dt, double gravity) {
        int feetBlock = w.getBlock((int) Math.floor(x), (int) Math.floor(y + 0.2), (int) Math.floor(z));
        int midBlock  = w.getBlock((int) Math.floor(x), (int) Math.floor(y + height * 0.6), (int) Math.floor(z));
        inWater = Block.isWater(feetBlock) || Block.isWater(midBlock)
                || Block.isLava(feetBlock) || Block.isLava(midBlock);

        if (inWater) {
            boolean lava = Block.isLava(feetBlock) || Block.isLava(midBlock);
            if (!lava && surfaceFloats()) {
                // Surface-float swimmers (USER "animals swim, not just the
                // player"): a body whose top is still under water rises
                // steadily, a body whose top cleared the line sinks back
                // gently - the probe flips right at the waterline, so the
                // mob bobs there instead of sinking to the pond floor.
                // Shallow water keeps the top block dry, so wading mobs
                // still stand on the bottom.
                int topBlock = w.getBlock((int) Math.floor(x),
                        (int) Math.floor(y + height * 0.9), (int) Math.floor(z));
                if (Block.isWater(topBlock)) {
                    vy += (SURF_LIFT - gravity * 0.22) * dt;
                    if (vy > SURF_RISE_CAP) vy = SURF_RISE_CAP;
                } else {
                    vy -= gravity * 0.12 * dt;
                    if (vy < -1.1) vy = -1.1;
                }
                vy *= Math.exp(-2.0 * dt);   // water drag damps the bob
            } else {
                double drag = lava ? 0.10 : 0.25;   // lava drags much harder
                double lift = lava ? 2.0 : 6.0;
                double cap  = lava ? 1.2 : 2.6;
                vy -= gravity * drag * dt;
                if (vy < -1.6 - (lava ? 0.6 : 0)) vy = -1.6 - (lava ? 0.6 : 0);
                // gentle buoyancy when submerged
                vy += lift * dt;
                if (vy > cap) vy = cap;
            }
        } else {
            vy -= gravity * dt;
            if (vy < -Config.TERMINAL_VELOCITY) vy = -Config.TERMINAL_VELOCITY;
        }
    }

    /** Largest single collision sub-step: fast movement (terminal-velocity
     *  falls, knockbacks) is split so the AABB can never jump across a thin
     *  wall or floor between two collision checks. Without this, mobs and
     *  items tunneled into the ground during lag spikes. */
    private static final double MAX_SUBSTEP = 0.25;

    /** Moves along one axis in <= 0.25 block sub-steps, resolving collisions
     *  after each one (exact block boxes: slabs, beds and closed doors are
     *  partial). Stops early when the axis is fully blocked. */
    protected void moveAxis(World w, int axis, double amount) {
        if (amount == 0) return;
        int steps = (int) Math.ceil(Math.abs(amount) / MAX_SUBSTEP);
        double inc = amount / steps;
        for (int i = 0; i < steps; i++) {
            double before = axis == 0 ? x : (axis == 2 ? z : y);
            moveAxisStep(w, axis, inc);
            double after = axis == 0 ? x : (axis == 2 ? z : y);
            if (Math.abs(before - after) < Math.abs(inc) - 1e-9) break;
        }
    }

    private void moveAxisStep(World w, int axis, double amount) {
        if (amount == 0) return;
        double preX = x, preY = y, preZ = z;
        if (axis == 0) x += amount;
        else if (axis == 1) y += amount;
        else z += amount;

        double hw = halfW();
        int x0 = (int) Math.floor(x - hw), x1 = (int) Math.floor(x + hw);
        int y0 = (int) Math.floor(y),      y1 = (int) Math.floor(y + height);
        int z0 = (int) Math.floor(z - hw), z1 = (int) Math.floor(z + hw);

        for (int by = y0; by <= y1; by++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int bx = x0; bx <= x1; bx++) {
                    float[] box = w.collisionBox(bx, by, bz);
                    if (box == null) continue;
                    if (x + hw <= box[0] || x - hw >= box[3]) continue;
                    if (y + height <= box[1] || y >= box[4]) continue;
                    if (z + hw <= box[2] || z - hw >= box[5]) continue;
                    // Boxes the entity was ALREADY overlapping before this
                    // sub-step are not resolved (pushing out of them teleports
                    // the entity into walls / on top of doors).
                    if (preX + hw > box[0] && preX - hw < box[3]
                            && preY + height > box[1] && preY < box[4]
                            && preZ + hw > box[2] && preZ - hw < box[5]) {
                        continue;
                    }
                    if (axis == 0) {
                        x = amount > 0 ? box[0] - hw - EPS : box[3] + hw + EPS;
                        vx = 0;
                    } else if (axis == 1) {
                        if (amount > 0) {
                            y = box[1] - height - EPS;
                        } else {
                            y = box[4] + EPS;
                            onGround = true;
                        }
                        vy = 0;
                    } else {
                        z = amount > 0 ? box[2] - hw - EPS : box[5] + hw + EPS;
                        vz = 0;
                    }
                    return;
                }
            }
        }
    }

    /** Full collision move: X, Z, then Y (records onGround).
     *  Includes the classic AUTO-STEP: an entity walking on the ground
     *  climbs ledges up to ~1 block without jumping, but anything 1.5+
     *  blocks tall stays an obstacle (that height can only be jumped).
     *  Applies to every entity - player, animals and monsters alike. */
    public void moveWithCollisions(World w, double dt) {
        double dx = vx * dt, dz = vz * dt;
        boolean grounded = onGroundLast;
        onGround = false;
        double preX = x, preZ = z;
        boolean bx = moveAxisBlocked(w, 0, dx);
        boolean bz = moveAxisBlocked(w, 2, dz);
        if ((bx || bz) && grounded) {
            attemptStepUp(w, dx, dz, preX, preZ);
        }
        moveAxis(w, 1, vy * dt);
        onGroundLast = onGround;
    }

    /** Largest height automatically stepped over while walking. */
    public static final double STEP_HEIGHT = 1.05;
    private boolean onGroundLast = false;

    private boolean moveAxisBlocked(World w, int axis, double amount) {
        if (amount == 0) return false;
        double before = axis == 0 ? x : (axis == 2 ? z : y);
        moveAxis(w, axis, amount);
        double after = axis == 0 ? x : (axis == 2 ? z : y);
        return Math.abs(before - after) < Math.abs(amount) - 1e-9;
    }

    /** Classic step-up: lift the entity, redo the horizontal move, settle
     *  back down. Restores the original position when the ledge is too
     *  high (>= ~1.5 blocks) or there is no headroom. */
    private void attemptStepUp(World w, double dx, double dz, double preX, double preZ) {
        double sx = x, sy = y, sz = z;
        x = preX;
        z = preZ;
        boolean ok = false;
        // lift in small increments so partial steps also work
        double lifted = 0;
        while (lifted < STEP_HEIGHT - 1e-9) {
            double inc = Math.min(0.25, STEP_HEIGHT - lifted);
            y += inc;
            lifted += inc;
            if (collides(w)) { y -= inc; lifted -= inc; break; }
        }
        if (lifted > 0.2 && !collides(w)) {
            boolean bx2 = moveAxisBlocked(w, 0, dx);
            boolean bz2 = moveAxisBlocked(w, 2, dz);
            double movedSq = (x - preX) * (x - preX) + (z - preZ) * (z - preZ);
            if (!bx2 && !bz2 && movedSq > 1e-8) {
                // settle down onto the ledge (or into a deeper gap behind it)
                double drop = lifted + 0.02;
                double yBefore = y;
                moveAxis(w, 1, -drop);
                onGround = Math.abs(y - (yBefore - drop)) > 1e-9;
                ok = true;
            }
        }
        if (!ok) {
            x = sx;
            y = sy;
            z = sz;
        }
    }

    /** True when the entity's AABB overlaps any block collision box. */
    public boolean collides(World w) {
        double hw = halfW();
        int x0 = (int) Math.floor(x - hw), x1 = (int) Math.floor(x + hw);
        int y0 = (int) Math.floor(y),      y1 = (int) Math.floor(y + height);
        int z0 = (int) Math.floor(z - hw), z1 = (int) Math.floor(z + hw);
        for (int by = y0; by <= y1; by++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int bx = x0; bx <= x1; bx++) {
                    float[] box = w.collisionBox(bx, by, bz);
                    if (box == null) continue;
                    if (x + hw <= box[0] || x - hw >= box[3]) continue;
                    if (y + height <= box[1] || y >= box[4]) continue;
                    if (z + hw <= box[2] || z - hw >= box[5]) continue;
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Escape hatch for the "terrain loaded around me" case: lifts the
     * entity to the nearest free spot above when it ends up overlapping
     * solid blocks (chunk arrived where it walked on placeholder stone).
     * No-op while standing normally.
     */
    public void unstick(World w) {
        if (!collides(w)) return;
        double startY = y;
        double saveVy = vy;
        while (collides(w) && y - startY < 12) y += 0.5;
        if (collides(w)) y = startY;      // could not free: revert
        vy = Math.min(saveVy, 0);
    }

    /** Horizontal speed applied by AI / knockback, with ground friction. */
    protected void approachSpeed(double wishX, double wishZ, double accel, double dt) {
        double k = Math.min(1.0, accel * dt);
        vx += (wishX - vx) * k;
        vz += (wishZ - vz) * k;
    }

    public void applyKnockback(double dx, double dz, double strength) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return;
        vx += dx / len * strength;
        vz += dz / len * strength;
        vy += strength * 0.55;
    }

    /** True if this entity's AABB intersects the given block cell. */
    public boolean intersectsBlock(int bx, int by, int bz) {
        double hw = halfW();
        return bx + 1 > x - hw && bx < x + hw
            && by + 1 > y      && by < y + height
            && bz + 1 > z - hw && bz < z + hw;
    }

    /** True if this entity's AABB intersects a ray segment (slab method). */
    public boolean rayIntersects(double ox, double oy, double oz,
                                 double dx, double dy, double dz,
                                 double maxDist) {
        double hw = halfW();
        double minX = x - hw, maxX = x + hw;
        double minY = y,      maxY = y + height;
        double minZ = z - hw, maxZ = z + hw;

        double tmin = 0, tmax = maxDist;
        double[][] bounds = {{minX, maxX, ox, dx}, {minY, maxY, oy, dy}, {minZ, maxZ, oz, dz}};
        for (double[] b : bounds) {
            double d = b[3];
            if (Math.abs(d) < 1e-9) {
                if (b[2] < b[0] || b[2] > b[1]) return false;
            } else {
                double t1 = (b[0] - b[2]) / d;
                double t2 = (b[1] - b[2]) / d;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tmin = Math.max(tmin, t1);
                tmax = Math.min(tmax, t2);
                if (tmin > tmax) return false;
            }
        }
        return true;
    }

    public abstract void update(World world, double dt);
}
