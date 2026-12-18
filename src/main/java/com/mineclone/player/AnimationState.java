package com.mineclone.player;

import com.mineclone.Config;
import com.mineclone.render.CharacterRenderer.Pose;

/**
 * Classic Minecraft-style animation state machine for the Steve character.
 * Converts raw movement/interaction state into joint angles every frame:
 *
 *  - walk cycle driven by actual ground speed (no sliding feet: the swing
 *    cadence is proportional to distance travelled and the stride arc is
 *    matched to the leg length, so feet stay glued to the ground),
 *  - vanilla limb amplitudes (legs 1.3 rad, arms 0.95 rad, arms opposite
 *    the same-side leg),
 *  - sprint lean + faster stride, idle breathing sway, jump/fall pose with
 *    an airborne flutter, swimming crawl with the body aligned to the look
 *    direction, sneak lean with a head counter-lean (the eyes keep looking
 *    where you look), and the arm swing for mining/placing/attacking,
 *  - a hurt recoil: the torso tilts back when the player takes damage,
 *  - smoothed torso yaw that follows the head.
 *
 * The physics collision box is untouched: animations only affect the
 * rendered model, never the player AABB.
 */
public final class AnimationState {
    public final Pose pose = new Pose();

    // ---- Walk cycle ----------------------------------------------------------
    private float limbSwing;         // cycle phase accumulator (radians)
    private float limbSwingAmount;   // smoothed 0..1.15 swing intensity
    private float bobEnv;            // second-order smoothed bob intensity (slower attack/release)

    // ---- Camera feel ----------------------------------------------------------
    private float strafeRollCur;     // smoothed strafe lean roll (radians, signed)
    private int dipSerialSeen;       // last consumed Player.landImpactSerial
    private float landDipCur;        // current landing dip offset (blocks, 0 = none)
    private float landDipTarget;     // dip magnitude chosen from the impact speed
    private float dipAge;            // seconds since the landing impact

    // ---- Swing (attack / mine / place) ---------------------------------------
    private float swingTimer = -1;   // counts down the one-shot swing
    private boolean continuousSwing; // hold-to-mine looping swings
    private float swingProgress;     // 0..1 displayed progress (0 = idle)

    // ---- Smoothed pose factors ------------------------------------------------
    private float airborne;          // 0..1 (jumping / falling)
    private float swim;              // 0..1 (in water)
    private float sneak;             // 0..1 (crouching)
    private float sprintF;           // 0..1 (sprinting intensity)
    private float hurtF;             // 0..1 (hurt recoil, set from outside)
    private float bodyYaw;           // smoothed torso yaw (radians)
    private float age;               // seconds, drives idle breathing

    /** QA/screenshot pose override: idle|walk|run|jump|fall|mine|swim|sneak|null. */
    public String forcePose;

    /** Set by the game every frame: 1.0 right after taking damage, decays. */
    public float hurtInput;

    private static final float SWING_SECONDS = 0.28f;
    private static final float LEG_SWING = 1.30f;   // rad, legs at full stride (vanilla 1.4)
    private static final float ARM_SWING = 0.95f;   // rad, arms at full stride (vanilla 1.0)
    /**
     * Stride rate per meter: the leg tip sweeps arc ~= LEG_SWING * legLength
     * per half cycle, so this factor keeps the feet from sliding at any
     * speed (calibrated against the 0.75 m model leg).
     */
    private static final float STRIDE_PER_M = 3.2f;

    // ---- Camera feel constants -------------------------------------------------
    /** Bob envelope lerp rates (1/s): eased attack on start, longer release on stop. */
    private static final float BOB_ATTACK_RATE = 9f;
    private static final float BOB_RELEASE_RATE = 5f;
    /** Strafe lean: full lean at walk-speed sideways motion, smoothed ~150 ms. */
    private static final float STRAFE_ROLL_MAX = 0.01745f;   // radians (~1 deg)
    private static final float STRAFE_ROLL_RATE = 15f;
    /** Landing dip shape: tiny falls skipped, graded by impact speed. */
    private static final float DIP_MIN_IMPACT = 6.5f;        // m/s (a ~0.7 block drop)
    private static final float DIP_IMPACT_DIV = 18f;         // full dip at this impact speed
    private static final float DIP_MAX = 0.18f;              // blocks
    private static final float DIP_HOLD = 0.06f;             // s of downward push before release
    private static final float DIP_ATTACK_RATE = 30f;        // 1/s toward the target
    private static final float DIP_RELEASE_RATE = 11f;       // 1/s back to zero (~200 ms)

    /**
     * Advances the animation. {@code miningNow} = the player is actively
     * holding-to-mine (continuous arm swings).
     */
    public void update(Player p, boolean miningNow, double dt) {
        age += (float) dt;
        float fdt = (float) dt;
        hurtF = Math.max(0f, Math.min(1f, hurtInput));

        // ---- smoothed state factors -----------------------------------------
        float targetAir = (!p.onGround && !p.flying && !p.inWater && !p.inLava) ? 1f : 0f;
        // full crawl pose only once the body is really swimming (waist-deep
        // or more); knee-deep wading keeps the classic walk cycle
        float targetSwim = ((p.submersion > 0.55f || p.inLava) && !p.flying) ? 1f : 0f;
        float targetSneak = (p.sneaking && !p.flying) ? 1f : 0f;
        double groundSpeed0 = Math.sqrt(p.vx * p.vx + p.vz * p.vz);
        float targetSprint = (p.intent.sprint && !p.sneaking
                && groundSpeed0 > Config.WALK_SPEED * 0.92 && !p.flying) ? 1f : 0f;
        airborne += (targetAir - airborne) * Math.min(1f, 9f * fdt);
        swim += (targetSwim - swim) * Math.min(1f, 10f * fdt);
        sneak += (targetSneak - sneak) * Math.min(1f, 12f * fdt);
        sprintF += (targetSprint - sprintF) * Math.min(1f, 10f * fdt);

        // ---- walk cycle from real ground speed --------------------------------
        double groundSpeed = groundSpeed0;
        float targetAmount = (float) Math.min(1.0, groundSpeed / Config.WALK_SPEED);
        if (p.intent.sprint) targetAmount = (float) Math.min(1.15, groundSpeed / Config.WALK_SPEED);
        if (p.flying) targetAmount *= 0.30f;          // legs dangle in flight
        if (swim > 0.5f) targetAmount *= 0.35f;       // legs give way to flutter
        boolean moving = groundSpeed > 0.30 && limbSwingAmount > 0.04f;
        float k = targetAmount > limbSwingAmount
                ? Math.min(1f, 12f * fdt)             // fast attack
                : Math.min(1f, 7f * fdt);             // smooth release
        limbSwingAmount += (targetAmount - limbSwingAmount) * k;
        if (moving) {
            limbSwing += (float) (groundSpeed * STRIDE_PER_M * dt);
        }
        // note: the phase above only advances while actually moving
        // (groundSpeed > 0.30), so sneaking perfectly still never winds
        // the bob forward; the stride rate makes the bob frequency locked
        // to distance travelled, not to the frame rate.

        // ---- camera feel: bob envelope, strafe lean, landing dip ------------
        // second-order envelope: the bob eases in when walking starts and
        // eases out a touch slower when it stops (no amplitude change)
        float bobTarget = limbSwingAmount;
        bobEnv += (bobTarget - bobEnv) * Math.min(1f, fdt
                * (bobTarget > bobEnv ? BOB_ATTACK_RATE : BOB_RELEASE_RATE));

        // subtle strafe lean: roll opposite to the sideways velocity so the
        // camera leans INTO the strafe (like classic head-tilt), smoothed
        double cosY = Math.cos(p.yaw), sinY = Math.sin(p.yaw);
        double lateral = p.vx * cosY - p.vz * sinY;   // velocity along the view-right vector
        float rollTarget = (float) (-lateral / Config.WALK_SPEED * STRAFE_ROLL_MAX);
        if (rollTarget > STRAFE_ROLL_MAX) rollTarget = STRAFE_ROLL_MAX;
        if (rollTarget < -STRAFE_ROLL_MAX) rollTarget = -STRAFE_ROLL_MAX;
        strafeRollCur += (rollTarget - strafeRollCur)
                * Math.min(1f, fdt * STRAFE_ROLL_RATE);

        // landing dip: a fresh ground impact (serial bump from Player) arms
        // a short downward push sized by the impact speed, then an eased
        // ~200 ms release; tiny landings are skipped entirely
        if (p.landImpactSerial != dipSerialSeen) {
            dipSerialSeen = p.landImpactSerial;
            float impact = (float) Math.abs(p.lastLandImpactVy);
            if (impact >= DIP_MIN_IMPACT) {
                landDipTarget = Math.min(DIP_MAX, impact / DIP_IMPACT_DIV * DIP_MAX);
                dipAge = 0;
            }
        }
        dipAge += fdt;
        float dipGoal = dipAge < DIP_HOLD ? landDipTarget : 0f;
        landDipCur += (dipGoal - landDipCur) * Math.min(1f, fdt
                * (dipAge < DIP_HOLD ? DIP_ATTACK_RATE : DIP_RELEASE_RATE));
        if (landDipCur < 1e-4f) landDipCur = 0;

        // ---- torso yaw follows the head (slower when standing still) ---------
        double headYaw = p.yaw;
        double diff = wrapPi(headYaw - bodyYaw);
        double rate = (groundSpeed > 0.5 || p.flying) ? 14.0 : 7.0;
        bodyYaw += (float) (diff * Math.min(1.0, rate * dt));
        if (bodyYaw > (float) Math.PI * 2) bodyYaw -= (float) Math.PI * 2;
        if (bodyYaw < 0) bodyYaw += (float) Math.PI * 2;

        // ---- swing handling ----------------------------------------------------
        if (continuousSwing && !miningNow) continuousSwing = false;
        if (miningNow) continuousSwing = true;
        if (continuousSwing && swingTimer <= 0) {
            swingTimer = SWING_SECONDS;                // loop while mining
        }
        if (swingTimer > 0) {
            swingTimer -= fdt;
            if (swingTimer <= 0 && continuousSwing) {
                swingTimer = SWING_SECONDS;
            }
        }
        swingProgress = swingTimer > 0
                ? 1f - Math.max(0f, swingTimer) / SWING_SECONDS : 0f;

        applyForcePose(fdt, p);
        buildAngles(p);
    }

    /** One-shot arm swing (attack hit, block break, place). */
    public void triggerSwing() {
        swingTimer = SWING_SECONDS;
    }

    /** Visual walk bob for the first-person hand (also drives camera bob).
     *  Amplitude unchanged; the intensity follows the slower bobEnv
     *  envelope so starting/stopping walking eases in and out. */
    public float fpBobX() {
        return (float) Math.cos(limbSwing * 0.5) * 0.022f * bobEnv;
    }

    public float fpBobY() {
        return (float) Math.sin(limbSwing) * 0.018f * bobEnv;
    }

    /** -|sin| walk cycle for the camera bob (classic view-bobbing curve). */
    public float camBobY() {
        return -(float) Math.abs(Math.sin(limbSwing)) * 0.055f * bobEnv;
    }

    /** Lateral camera sway along the view-right vector. */
    public float camBobX() {
        return (float) Math.cos(limbSwing * 0.5) * 0.018f * bobEnv;
    }

    /** Small camera roll in radians for the classic view-bobbing tilt. */
    public float camBobRoll() {
        return (float) Math.sin(limbSwing * 0.5) * 0.010f * bobEnv;
    }

    /** Subtle strafe lean roll in radians (signed: positive while moving
     *  left, so the camera tilts into the strafe); zero when idle. The
     *  Game camera adds this to its existing roll composition. */
    public float strafeRoll() {
        return strafeRollCur;
    }

    /** Landing view dip in blocks (0 = none): subtract from the camera Y.
     *  Eased attack (~60 ms) after a real ground impact, ease-out release
     *  over ~200 ms; never triggers for tiny falls or while flying/swimming. */
    public float landDip() {
        return landDipCur;
    }

    /** 0..1 how strongly the player is currently sprinting (drives FOV kick). */
    public float sprintFactor() {
        return sprintF;
    }

    public float swingProgress() {
        return swingProgress;
    }

    // ---- internals --------------------------------------------------------------

    private void applyForcePose(float dt, Player p) {
        if (forcePose == null) return;
        switch (forcePose) {
            case "walk" -> {
                airborne = 0; swim = 0; sneak = 0; sprintF = 0;
                limbSwingAmount = 1.0f;
                limbSwing += (float) (Config.WALK_SPEED * STRIDE_PER_M * dt);
            }
            case "run" -> {
                airborne = 0; swim = 0; sneak = 0;
                limbSwingAmount = 1.15f;
                sprintF = 1;
                limbSwing += (float) (Config.SPRINT_SPEED * STRIDE_PER_M * dt);
            }
            case "jump" -> {
                limbSwingAmount = 0.25f; swim = 0; sneak = 0; sprintF = 0;
                airborne = 1;
            }
            case "fall" -> {
                limbSwingAmount = 0.1f; swim = 0; sneak = 0; sprintF = 0;
                airborne = 1;
            }
            case "mine" -> {
                airborne = 0; swim = 0; sneak = 0; sprintF = 0;
                limbSwingAmount = 0;
                continuousSwing = true;
                if (swingTimer <= 0) swingTimer = SWING_SECONDS;
                swingTimer -= dt;
                if (swingTimer <= 0) swingTimer = SWING_SECONDS;
                swingProgress = 1f - swingTimer / SWING_SECONDS;
            }
            case "swim" -> {
                airborne = 0; sneak = 0; sprintF = 0;
                swim = 1;
                limbSwingAmount = 0.25f;
            }
            case "sneak" -> {
                airborne = 0; swim = 0; sprintF = 0;
                sneak = 1;
                limbSwingAmount = 0;
            }
            default -> { }
        }
    }

    private void buildAngles(Player p) {
        Pose pose = this.pose;
        float amt = limbSwingAmount;
        float s = swim, a = airborne, sn = sneak, sp = sprintF, hf = hurtF;

        // ---- base walk cycle (arms opposite to same-side legs) ----
        float rightLeg = (float) Math.cos(limbSwing) * LEG_SWING * amt;
        float leftLeg = (float) Math.cos(limbSwing + (float) Math.PI) * LEG_SWING * amt;
        float rightArm = (float) Math.cos(limbSwing + (float) Math.PI) * ARM_SWING * amt;
        float leftArm = (float) Math.cos(limbSwing) * ARM_SWING * amt;

        // ---- airborne pose: stride freezes, arms trail back with a flutter ----
        float flutter = (float) Math.sin(age * 9.0f) * 0.10f;
        rightLeg = rightLeg * (1 - a) + (0.45f * a);
        leftLeg = leftLeg * (1 - a) + (-0.28f * a);
        rightArm = rightArm * (1 - a) + ((-0.60f + flutter) * a);
        leftArm = leftArm * (1 - a) + ((-0.60f - flutter) * a);

        // ---- swimming: crawl arms scaled by real swim speed, small flutter
        // kick, body horizontal; floating in place becomes a gentle tread
        // with the arms held out to the sides
        double gs = Math.sqrt(p.vx * p.vx + p.vz * p.vz);
        float swimMove = (float) Math.min(1.0, gs / 2.8f);
        float crawl = age * (3.2f + 3.6f * swimMove);
        float amp = 0.35f + 1.0f * swimMove;
        float rCrawl = (float) Math.cos(crawl) * amp - 0.15f;
        float lCrawl = (float) Math.cos(crawl + (float) Math.PI) * amp - 0.15f;
        rightArm = rightArm * (1 - s) + rCrawl * s;
        leftArm = leftArm * (1 - s) + lCrawl * s;
        float kick = (float) Math.sin(crawl * 1.6) * (0.30f + 0.30f * swimMove);
        rightLeg = rightLeg * (1 - s) + kick * s;
        leftLeg = leftLeg * (1 - s) + (-kick) * s;
        pose.rightArmZ = (1 - swimMove) * 0.45f * s;
        pose.leftArmZ = -(1 - swimMove) * 0.45f * s;

        // ---- sneak: forward lean, bent knees, arms held forward ----
        rightLeg = rightLeg + 0.34f * sn * (1 - Math.abs(rightLeg));
        leftLeg = leftLeg - 0.34f * sn * (1 - Math.abs(leftLeg));
        rightArm += 0.42f * sn;
        leftArm += 0.42f * sn;

        // ---- sprint: arms pump harder, slight outward tuck ----
        rightArm += 0.18f * sp * amt;
        leftArm += 0.18f * sp * amt;

        // ---- idle breathing: tiny outward arm sway ----
        float idle = Math.max(0f, 1f - amt * 3f) * (1 - a) * (1 - s);
        float sway = 0.03f + (float) Math.sin(age * 0.9) * 0.022f;
        pose.rightArmZ += sway * idle;
        pose.leftArmZ -= sway * idle;
        pose.rightArmX = rightArm - 0.02f * idle;
        pose.leftArmX = leftArm - 0.02f * idle;

        // ---- attack swing on the right arm ----
        if (swingProgress > 0) {
            float f = (float) Math.sin(Math.sqrt(swingProgress) * Math.PI);
            pose.rightArmX -= f * 1.7f;
            pose.rightArmZ -= 0.25f * (float) Math.sin(swingProgress * Math.PI);
        }

        // ---- body / head ----
        pose.bodyYaw = bodyYaw;
        float headOff = (float) wrapPi(p.yaw - bodyYaw);
        if (headOff > 1.25f) headOff = 1.25f;
        if (headOff < -1.25f) headOff = -1.25f;
        pose.headYawOff = headOff;
        // torso pitch: sneak lean + sprint forward lean + swim alignment
        // (+ = lean back, - = lean forward), plus the hurt recoil tilt back
        pose.bodyPitch = -0.50f * sn - 0.11f * sp * amt + (s * (float) p.pitch)
                + 0.22f * hf;
        // head: keeps the look pitch; counter-leans up while sneaking so the
        // eyes still look where the player looks despite the bent torso
        pose.headPitch = (float) p.pitch * (1 - s * 0.9f) + 0.38f * sn;
        pose.rightLegX = rightLeg;
        pose.leftLegX = leftLeg;
        pose.swing = swingProgress;
    }

    private static double wrapPi(double a) {
        a = a % (Math.PI * 2);
        if (a > Math.PI) a -= Math.PI * 2;
        if (a < -Math.PI) a += Math.PI * 2;
        return a;
    }
}
