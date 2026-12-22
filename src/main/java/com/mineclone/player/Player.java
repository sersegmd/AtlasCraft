package com.mineclone.player;

import com.mineclone.Config;
import com.mineclone.entity.Entity;
import com.mineclone.world.Block;
import com.mineclone.world.World;

/**
 * First-person player: mouse-look, walking, sprinting, jumping, swimming,
 * wading through lava and creative-style flight, with swept axis-separated
 * AABB collision.
 */
public final class Player {
    public static final double HALF_W = Config.PLAYER_HALF_WIDTH;
    public static final double HEIGHT = Config.PLAYER_HEIGHT;
    public static final double EYE    = Config.PLAYER_EYE_HEIGHT;
    private static final double EPS = 1e-4;

    public double x, y, z;           // feet position (center of the base)
    public double vx, vy, vz;
    // previous sim position for render-time interpolation (smooth motion at
    // refresh rates above the 60 Hz simulation rate)
    public double prevX, prevY, prevZ;
    public double yaw;               // radians, 0 = facing -Z
    public double pitch;             // radians, positive = looking up
    public boolean flying;
    public boolean onGround;
    public boolean inWater;
    public boolean inLava;           // any lava at feet or eye (spec section 5)
    public boolean inLadder;         // body overlaps a ladder cell (climbing)
    public boolean sneaking;         // shift while grounded: slower, lower camera
    /** Walk/sprint speed multiplier from potion effects (Speed = 1.3).
     *  Synced by the game each tick from Vitals.effectSpeed. */
    public double speedMultiplier = 1.0;
    /** How deep the body is under water: 0 dry, 0.3 feet, 0.6 waist,
     *  1.0 fully submerged (drives the swim pose vs. the wade cycle). */
    public float submersion;

    /** Landing-impact feed for the camera dip (consumed by AnimationState):
     *  {@link #landImpactSerial} is bumped once per fresh ground impact and
     *  {@link #lastLandImpactVy} holds the downward speed captured just
     *  before the collision zeroed it. Never recorded while flying, in
     *  water or in lava, so the render-side dip skips those cases. */
    public int landImpactSerial;
    public double lastLandImpactVy;

    /** Eye height while sneaking (classic lowered crouch camera). */
    public static final double EYE_SNEAK = 1.42;

    /** Per-tick movement intents, filled by the game from the input state. */
    public static final class Intent {
        public boolean forward, back, left, right;
        public boolean jumpHeld, descendHeld, sprint;
    }

    public final Intent intent = new Intent();

    public Player() {
        this.x = 0.5;
        this.y = 80;
        this.z = 0.5;
    }

    public void setPosition(double x, double y, double z, double yaw, double pitch, boolean flying) {
        this.x = x; this.y = y; this.z = z;
        this.prevX = x; this.prevY = y; this.prevZ = z;   // no interpolation across teleports
        this.yaw = yaw; this.pitch = pitch;
        this.flying = flying;
        this.vx = this.vy = this.vz = 0;
        // teleports must never inherit camera-feel offsets from the old spot
        this.stepCamLag = 0;
        this.stepCamEvent = false;
        this.stepCamEventLift = 0;
        this.sneakSpeedF = sneaking ? 1.0 : 0.0;
    }

    /** Position interpolated between the previous and current sim tick. */
    public double rx(float alpha) { return prevX + (x - prevX) * alpha; }
    public double ry(float alpha) { return prevY + (y - prevY) * alpha; }
    public double rz(float alpha) { return prevZ + (z - prevZ) * alpha; }

    public double eyeX() { return x; }
    public double eyeY() {
        return y + (sneaking && !flying ? EYE_SNEAK : EYE);
    }
    public double eyeZ() { return z; }

    public void applyLook(double deltaYawDeg, double deltaPitchDeg) {
        yaw   += Math.toRadians(deltaYawDeg);
        pitch += Math.toRadians(deltaPitchDeg);
        double lim = Math.toRadians(89.5);
        if (pitch > lim) pitch = lim;
        if (pitch < -lim) pitch = -lim;
        if (yaw > Math.PI * 2) yaw -= Math.PI * 2;
        if (yaw < 0) yaw += Math.PI * 2;
    }

    /** Look direction as (dx, dy, dz), unit length. */
    public double[] lookDir() {
        double cp = Math.cos(pitch);
        return new double[] {-Math.sin(yaw) * cp, Math.sin(pitch), -Math.cos(yaw) * cp};
    }

    public void update(World w, double dt) {
        Intent in = intent;

        prevX = x; prevY = y; prevZ = z;

        // ---- camera-feel bookkeeping (render side reads camStepSmoothY) ----
        stepCamDt = dt;
        if (stepCamEvent) {
            // the event tick's render window is over: fold the lift into
            // the decaying lag. The residual is capped so staircases,
            // where a step fires every few ticks, can never lag more
            // than the cap while the climb continues.
            stepCamLag = Math.min(stepCamLag * Math.exp(-dt / STEP_CAM_TAU), STEP_CAM_LAG_CAP)
                    + stepCamEventLift;
            stepCamLag = Math.min(stepCamLag, STEP_CAM_LAG_CAP);
            stepCamEvent = false;
            stepCamEventLift = 0;
        } else if (stepCamLag > 0) {
            stepCamLag *= Math.exp(-dt / STEP_CAM_TAU);
            if (stepCamLag < 0.002) stepCamLag = 0;   // 2 mm: below perception
        }
        // smoothed sneak speed transition: a fast ~100 ms ramp instead of
        // the old instant switch, so crouching in/out does not jerk the stride
        double sneakTarget = sneaking ? 1.0 : 0.0;
        sneakSpeedF += (sneakTarget - sneakSpeedF) * Math.min(1.0, SNEAK_LERP_RATE * dt);
        if (sneakSpeedF < 1e-3) sneakSpeedF = 0;
        else if (sneakSpeedF > 1.0 - 1e-3) sneakSpeedF = 1;
        // sprint-jump momentum: the preserved boost decays over the flight
        // (and dies on landing) instead of being eaten by the air accel in
        // a couple of ticks
        if (onGround) sprintJumpCarry = 0;
        else if (sprintJumpCarry > 0) {
            sprintJumpCarry *= Math.exp(-dt / SPRINT_JUMP_CARRY_TAU);
            if (sprintJumpCarry < 1e-3) sprintJumpCarry = 0;
        }

        int feetBlock = w.getBlock((int) Math.floor(x), (int) Math.floor(y + 0.3), (int) Math.floor(z));
        int eyeBlock  = w.getBlock((int) Math.floor(x), (int) Math.floor(y + EYE), (int) Math.floor(z));
        inWater = Block.isWater(feetBlock) || Block.isWater(eyeBlock);
        inLava  = Block.isLava(feetBlock) || Block.isLava(eyeBlock);
        // ladder climbing: body overlapping a ladder cell (feet or waist)
        int waistBlock = w.getBlock((int) Math.floor(x), (int) Math.floor(y + 1.0), (int) Math.floor(z));
        inLadder = feetBlock == Block.LADDER || waistBlock == Block.LADDER || eyeBlock == Block.LADDER;
        // body submersion depth for the swim/wade animation split
        if (Block.isWater(eyeBlock)) submersion = 1f;
        else if (Block.isWater(waistBlock)) submersion = 0.6f;
        else if (Block.isWater(feetBlock)) submersion = 0.3f;
        else submersion = 0f;

        double speed;
        if (flying) {
            speed = in.sprint ? Config.FLY_SPRINT_SPEED : Config.FLY_SPEED;
        } else {
            speed = in.sprint ? Config.SPRINT_SPEED : Config.WALK_SPEED;
            speed *= speedMultiplier;             // Speed potion (+30%)
            if (inWater) speed *= 0.55;           // reduced speed in water (spec section 5)
            if (inLava)  speed *= 0.35;           // lava is even harder to wade through
            if (inLadder) speed *= 0.45;          // climbing is slow
            speed *= 1.0 - sneakSpeedF * (1.0 - Config.SNEAK_SPEED_FACTOR);
        }

        double f = (in.forward ? 1 : 0) - (in.back ? 1 : 0);
        double s = (in.right ? 1 : 0) - (in.left ? 1 : 0);
        double len = Math.sqrt(f * f + s * s);
        if (len > 0) { f /= len; s /= len; }

        double sinY = Math.sin(yaw), cosY = Math.cos(yaw);
        double wishX = f * -sinY + s * cosY;
        double wishZ = f * -cosY + s * -sinY;

        double accel = flying ? 45 : (onGround ? 50 : (inWater ? 25 : 14));
        double k = Math.min(1.0, accel * dt);
        // the preserved sprint-jump boost rides on the accel target so the
        // air control cannot instantly pull it back to plain sprint speed
        double effSpeed = speed + (!flying && !onGround ? sprintJumpCarry : 0);
        vx += (wishX * effSpeed - vx) * k;
        vz += (wishZ * effSpeed - vz) * k;

        if (flying) {
            double up = (in.jumpHeld ? 1 : 0) - (in.descendHeld ? 1 : 0);
            vy += (up * speed * 0.85 - vy) * Math.min(1.0, 32 * dt);
        } else if (inLava) {
            // lava: heavy drag, weak buoyancy, slow paddling (spec section 5)
            vy -= 9 * dt;
            if (in.jumpHeld) vy += 16 * dt;
            if (vy > 1.5) vy = 1.5;
            if (vy < -1.8) vy = -1.8;
        } else if (inWater) {
            vy -= 12 * dt;
            if (in.jumpHeld) vy += 36 * dt;
            if (submersion > 0f && submersion < 1f) {
                // near the surface line the vertical caps are approached
                // with a short lerp instead of a hard clamp: the classic
                // square-wave bobbing at the surface becomes a smooth ride
                double sk = Math.min(1.0, WATER_SURFACE_CAP_LERP * dt);
                if (vy > 3.4) vy += (3.4 - vy) * sk;
                else if (vy < -4.2) vy += (-4.2 - vy) * sk;
            } else {
                if (vy > 3.4) vy = 3.4;
                if (vy < -4.2) vy = -4.2;
            }
        } else if (inLadder && !flying) {
            // classic ladder climb: forward/jump climbs up, sneak or
            // descendHeld slides down, hands off = slow controlled slide
            if (in.jumpHeld || in.forward) {
                vy = 2.4;
            } else if (in.descendHeld || in.back) {
                vy = -2.4;
            } else {
                vy = Math.max(vy - 8 * dt, -1.6);
            }
        } else {
            vy -= Config.GRAVITY * dt;
            if (vy < -Config.TERMINAL_VELOCITY) vy = -Config.TERMINAL_VELOCITY;
            if (in.jumpHeld && onGround) {
                vy = Config.JUMP_VELOCITY;
                onGround = false;
                // sprint-jump momentum: a small forward kick along the
                // current horizontal motion for the classic sprint-jump
                // distance gain (capped, never while sneaking). The kick
                // is also preserved for the jump (sprintJumpCarry) so the
                // air accel cannot erase it within two ticks.
                if (in.sprint && !sneaking) {
                    double hs = Math.sqrt(vx * vx + vz * vz);
                    if (hs > 1.0) {
                        double boost = Math.min(hs * SPRINT_JUMP_BOOST_FRAC, SPRINT_JUMP_BOOST_CAP);
                        vx += vx / hs * boost;
                        vz += vz / hs * boost;
                        sprintJumpCarry = boost;
                    }
                }
            }
        }

        onGround = false;
        double dx = vx * dt, dz = vz * dt;
        double preX = x, preZ = z;
        boolean bx, bz;
        if (sneaking && onGroundLast && !flying && !inWater && !inLava) {
            // classic sneak edge-safety: move each axis separately and undo
            // any axis that would leave no ground under the AABB, so a
            // crouching player can never walk off a ledge
            bx = false; bz = false;
            if (dx != 0) {
                bx = moveAxisBlocked(w, 0, dx);
                if (!hasGroundBelow(w)) { x = preX; vx = 0; bx = false; }
            }
            if (dz != 0) {
                bz = moveAxisBlocked(w, 2, dz);
                if (!hasGroundBelow(w)) { z = preZ; vz = 0; bz = false; }
            }
        } else {
            bx = moveAxisBlocked(w, 0, dx);
            bz = moveAxisBlocked(w, 2, dz);
        }
        // classic auto-step (survival walk only, never while flying):
        // 1-block ledges and 1-block-deep holes are climbed on foot, while
        // a 1.5-block wall stays impossible without jumping. Also applies
        // while swimming so the shore step pops you out of the water.
        boolean stepped = false;
        double yBeforeStep = y;
        if ((bx || bz) && (onGroundLast || inWater) && !flying) {
            stepped = attemptStepUp(w, dx, dz, preX, preZ);
        }
        if (stepped) {
            // camera-feel: remember the lift so the render-side offset
            // (camStepSmoothY) can ease the eye up instead of popping
            double lift = y - yBeforeStep;
            if (lift > 0) {
                stepCamEvent = true;
                stepCamEventLift = lift;
            }
        }
        // classic swim-out assist (vanilla): pushing horizontally against a
        // bank while in water pops the player up when the space above the
        // bank is open, so entering water is never a one-way trip
        if (inWater && !stepped && (bx || bz) && !flying && (vx != 0 || vz != 0)) {
            double tx = x + Math.signum(vx) * 0.45;
            double tz = z + Math.signum(vz) * 0.45;
            int pbx = (int) Math.floor(tx);
            int pbz = (int) Math.floor(tz);
            int pbY = (int) Math.floor(y + 1.02);      // feet once lifted onto the bank
            if (!w.isSolid(pbx, pbY, pbz) && !w.isSolid(pbx, pbY + 1, pbz)
                    && !w.isSolid(pbx, pbY + 2, pbz)) {
                vy = Math.max(vy, Config.WATER_EXIT_BOOST);
            }
        }
        double vyBeforeLand = vy;
        boolean groundBefore = onGroundLast;
        moveAxis(w, 1, vy * dt);
        // fresh ground impact: feed the render-side landing dip with the
        // impact speed (captured before the collision zeroed it); real
        // falls only - never flight, water or lava landings
        if (!groundBefore && onGround && vyBeforeLand < 0
                && !flying && !inWater && !inLava) {
            lastLandImpactVy = vyBeforeLand;
            landImpactSerial++;
        }
        onGroundLast = onGround;
    }

    // ---- camera-feel constants (movement & view smoothing) -------------------
    /** Step-camera lag time constant: the eye recovers ~90% of an auto-step
     *  lift within ~120 ms (exponential ease-out). */
    private static final double STEP_CAM_TAU = 0.052;
    /** Upper bound on the total step-camera lag (blocks): keeps the eye from
     *  sinking low while sprint-jogging up long staircases. */
    private static final double STEP_CAM_LAG_CAP = 0.6;
    /** Sprint-jump forward boost: fraction of current horizontal speed. */
    private static final double SPRINT_JUMP_BOOST_FRAC = 0.06;
    /** Sprint-jump forward boost absolute cap (m/s). */
    private static final double SPRINT_JUMP_BOOST_CAP = 0.5;
    /** Sprint-jump boost carry time constant (s): the boost survives most
     *  of the ~0.6 s sprint-jump flight before easing back to sprint speed. */
    private static final double SPRINT_JUMP_CARRY_TAU = 0.45;
    /** Sneak speed factor lerp rate (1/s): ~90% transition in ~130 ms. */
    private static final double SNEAK_LERP_RATE = 18.0;
    /** Soft water-surface vertical cap lerp rate (1/s). */
    private static final double WATER_SURFACE_CAP_LERP = 25.0;

    /** Render-side step-camera smoothing: a decaying vertical offset the
     *  camera adds to the eye Y so an auto-step lift eases up (~90% within
     *  120 ms) instead of popping in a single frame. Pure function of the
     *  sim state and the render interpolation fraction {@code alpha}; the
     *  eye path is a monotonic rise that never dips below where it was.
     *  Additive API - Game consumes it in the camera placement block. */
    public double camStepSmoothY(float alpha) {
        if (!stepCamEvent && stepCamLag <= 0) return 0;
        if (stepCamEvent) {
            // during the event tick's render window the position
            // interpolation already delivers alpha * lift of the rise;
            // the offset cancels the excess so the eye follows one smooth
            // exponential curve: L*(1 - e) minus the residual lag R*e
            double L = stepCamEventLift;
            double e = Math.exp(-alpha * stepCamDt / STEP_CAM_TAU);
            return L * (1 - e - alpha) - stepCamLag * e;
        }
        return -stepCamLag * Math.exp(-alpha * stepCamDt / STEP_CAM_TAU);
    }

    /** True when any solid block supports the AABB footprint just below the feet. */
    private boolean hasGroundBelow(World w) {
        int x0 = (int) Math.floor(x - HALF_W + 0.001);
        int x1 = (int) Math.floor(x + HALF_W - 0.001);
        int z0 = (int) Math.floor(z - HALF_W + 0.001);
        int z1 = (int) Math.floor(z + HALF_W - 0.001);
        int by = (int) Math.floor(y - 0.06);
        for (int bz = z0; bz <= z1; bz++) {
            for (int bx = x0; bx <= x1; bx++) {
                if (w.isSolid(bx, by, bz)) return true;
            }
        }
        return false;
    }

    private boolean onGroundLast = false;

    // ---- step-camera smoothing state (see camStepSmoothY) ----
    private double stepCamLag;        // pending vertical lag (blocks), decays each tick
    private double stepCamEventLift;  // lift of the step that happened during THIS tick
    private boolean stepCamEvent;     // the event tick's render window is active
    private double stepCamDt = 1.0 / 60.0;  // sim dt of the current tick (render-side decay)
    private double sneakSpeedF;       // smoothed 0..1 sneak speed factor
    private double sprintJumpCarry;   // preserved sprint-jump boost (m/s), decays in flight

    private boolean moveAxisBlocked(World w, int axis, double amount) {
        if (amount == 0) return false;
        double before = axis == 0 ? x : (axis == 2 ? z : y);
        moveAxis(w, axis, amount);
        double after = axis == 0 ? x : (axis == 2 ? z : y);
        return Math.abs(before - after) < Math.abs(amount) - 1e-9;
    }

    /** Same rule as Entity.attemptStepUp: lift <= ~1 block, move, settle.
     *  Returns true when the step was climbed. */
    private boolean attemptStepUp(World w, double dx, double dz, double preX, double preZ) {
        double sx = x, sy = y, sz = z;
        x = preX;
        z = preZ;
        boolean ok = false;
        double lifted = 0;
        while (lifted < Entity.STEP_HEIGHT - 1e-9) {
            double inc = Math.min(0.25, Entity.STEP_HEIGHT - lifted);
            y += inc;
            lifted += inc;
            if (collides(w)) { y -= inc; lifted -= inc; break; }
        }
        if (lifted > 0.2 && !collides(w)) {
            boolean bx2 = moveAxisBlocked(w, 0, dx);
            boolean bz2 = moveAxisBlocked(w, 2, dz);
            double movedSq = (x - preX) * (x - preX) + (z - preZ) * (z - preZ);
            if (!bx2 && !bz2 && movedSq > 1e-8) {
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
        return ok;
    }

    /** Largest single collision sub-step. Fast movement (sprinting, flying,
     *  terminal-velocity falls) is split into sub-steps so the AABB can never
     *  jump across a thin wall or floor between two collision checks - that
     *  tunneling was what let the player clip through walls and fall under
     *  the ground during lag spikes. */
    private static final double MAX_SUBSTEP = 0.25;

    /** Moves along one axis in <= 0.25 block sub-steps, resolving collisions
     *  after each one (exact block boxes: slabs, beds and closed doors are
     *  partial). Stops early when the axis is fully blocked. */
    private void moveAxis(World w, int axis, double amount) {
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

        int x0 = (int) Math.floor(x - HALF_W), x1 = (int) Math.floor(x + HALF_W);
        int y0 = (int) Math.floor(y),          y1 = (int) Math.floor(y + HEIGHT);
        int z0 = (int) Math.floor(z - HALF_W), z1 = (int) Math.floor(z + HALF_W);

        for (int by = y0; by <= y1; by++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int bx = x0; bx <= x1; bx++) {
                    float[] box = w.collisionBox(bx, by, bz);
                    if (box == null) continue;
                    if (x + HALF_W <= box[0] || x - HALF_W >= box[3]) continue;
                    if (y + HEIGHT <= box[1] || y >= box[4]) continue;
                    if (z + HALF_W <= box[2] || z - HALF_W >= box[5]) continue;
                    // A box the player was ALREADY inside before this sub-step
                    // is not resolved: pushing out of it would teleport the
                    // player to the box top/side (the classic "climb through
                    // the wall" when a door closes on you or terrain loads
                    // around your position). Walking out stays possible.
                    if (preX + HALF_W > box[0] && preX - HALF_W < box[3]
                            && preY + HEIGHT > box[1] && preY < box[4]
                            && preZ + HALF_W > box[2] && preZ - HALF_W < box[5]) {
                        continue;
                    }
                    if (axis == 0) {
                        x = amount > 0 ? box[0] - HALF_W - EPS : box[3] + HALF_W + EPS;
                        vx = 0;
                    } else if (axis == 1) {
                        if (amount > 0) {
                            y = box[1] - HEIGHT - EPS;
                        } else {
                            y = box[4] + EPS;
                            onGround = true;
                        }
                        vy = 0;
                    } else {
                        z = amount > 0 ? box[2] - HALF_W - EPS : box[5] + HALF_W + EPS;
                        vz = 0;
                    }
                    return;
                }
            }
        }
    }

    /** True when any part of the player AABB overlaps a solid block box. */
    public boolean collides(World w) {
        int x0 = (int) Math.floor(x - HALF_W), x1 = (int) Math.floor(x + HALF_W);
        int y0 = (int) Math.floor(y),          y1 = (int) Math.floor(y + HEIGHT);
        int z0 = (int) Math.floor(z - HALF_W), z1 = (int) Math.floor(z + HALF_W);
        for (int by = y0; by <= y1; by++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int bx = x0; bx <= x1; bx++) {
                    float[] box = w.collisionBox(bx, by, bz);
                    if (box == null) continue;
                    if (x + HALF_W <= box[0] || x - HALF_W >= box[3]) continue;
                    if (y + HEIGHT <= box[1] || y >= box[4]) continue;
                    if (z + HALF_W <= box[2] || z - HALF_W >= box[5]) continue;
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Escape hatch for the "terrain loaded around me" case: if the player
     * somehow ends up overlapping solid blocks (a chunk arrived where they
     * were walking on placeholder stone, sand fell on them, ...), lift the
     * player to the nearest free spot above instead of leaving them buried
     * under the ground with an x-ray view. Cheap (a few dozen box checks)
     * and a no-op while standing normally.
     */
    public void unstick(World w) {
        if (!collides(w)) return;
        double startY = y;
        double saveVy = vy;
        while (collides(w) && y - startY < 12) y += 0.5;
        if (collides(w)) y = startY;      // could not free: revert
        vy = Math.min(saveVy, 0);
        if (y != startY) { prevY = y; }   // no camera interpolation glitch
    }

    /** True if the block cell (bx,by,bz) intersects the player bounding box. */
    public boolean intersectsBlock(int bx, int by, int bz) {
        return bx + 1 > x - HALF_W && bx < x + HALF_W
            && by + 1 > y          && by < y + HEIGHT
            && bz + 1 > z - HALF_W && bz < z + HALF_W;
    }
}
