package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.AStar;
import com.mineclone.world.Block;
import com.mineclone.world.MobSpawns;
import com.mineclone.world.Weather;
import com.mineclone.world.World;

import java.util.List;
import java.util.Random;

/**
 * A mob with a small state-machine AI (file 03 section 2):
 *  - PIG: wanders randomly, flees for a few seconds when hurt.
 *  - SHEEP: like the pig but white, spawns on grass in daylight.
 *  - ZOMBIE: hostile; spawns only in darkness, chases the nearest player
 *    (local or remote) using A* pathfinding (file 03 section 3) with
 *    periodic replanning, attacks in melee range with knockback, and
 *    burns in direct daylight like the classic zombie.
 *  - CREEPER: hostile; spawns only in darkness, stalks the player with
 *    the same A* navigation, and when close enough starts the classic
 *    hissing fuse (1.5 s) before exploding - backing away interrupts it.
 * All mobs jump one-block steps when walking into a wall; when A* finds
 * no path (or the budget is spent) hostile mobs fall back to direct steering.
 * A killed mob enters a short DYING state (falls over, flashes red) before
 * the game purges it with the classic poof + loot.
 *
 * R3-A wave: eleven appended mob types (ordinals 10..20 - never reorder,
 * saves store the ordinal byte): HORSE, CAMEL, LLAMA, CAT, BEE, DOLPHIN,
 * AXOLOTL, IRON_GOLEM, SNOW_GOLEM, PILLAGER, WITHER. New AI lives in the
 * R3 branches of update(); riding (horse/camel) mirrors the Minecart
 * riddenByPlayer pattern with controlRide() input from the game loop.
 */
public final class Mob extends Entity {
    public enum Type {
        PIG, ZOMBIE, SHEEP, CREEPER, COW, CHICKEN, SKELETON, SPIDER, WOLF, VILLAGER,
        HORSE, CAMEL, LLAMA, CAT, BEE, DOLPHIN, AXOLOTL, IRON_GOLEM, SNOW_GOLEM,
        PILLAGER, WITHER
    }

    /** True for the R3-A appended types (renderer / game-loop dispatch). */
    public static boolean isR3(Type t) {
        return t.ordinal() >= Type.HORSE.ordinal();
    }

    /** True for mobs that fly/swim and ignore the ground step-jump rule. */
    public boolean isAquaticOrFlying() {
        return type == Type.BEE || type == Type.DOLPHIN;
    }

    /**
     * USER rule "animals swim, not just the player": EVERY mob type floats
     * and swims. Entity.applyGravity's surface-float branch lifts a fully
     * submerged body up and lets a surfaced body sink back, so pigs, zombies,
     * golems... bob with the top of their body at the waterline instead of
     * sinking to the pond floor. The AI branches below are untouched - water
     * changes the physics, not the behaviour (hostiles still chase, passive
     * mobs still wander). Drowning is intentionally not implemented.
     */
    @Override
    protected boolean surfaceFloats() { return true; }

    /**
     * Per-type swim speed multiplier while the body is in water. Aquatic
     * mobs swim faster (dolphins much faster); land mobs keep their AI
     * speed (the water drag is the slowdown, like wading).
     */
    private double waterSpeedMul() {
        return switch (type) {
            case DOLPHIN -> 1.5;
            case AXOLOTL -> 1.3;
            default -> 1.0;
        };
    }

    /** A player the mob can chase and attack (local or networked). */
    public interface Target {
        double getX();
        double getY();
        double getZ();
        /** Called by the mob when its melee attack lands on this target. */
        void acceptAttack(Mob attacker);
    }

    public final Type type;
    public int hp;
    public float yaw;            // facing, radians
    public double attackCooldown = 0;
    public double decisionTimer = 0;
    public double fleeTimer = 0;
    public final long netId;     // id used by multiplayer sync

    // ---- 26.2: live mob registry (renderer / world hooks) ---------------------
    //  Some consumers (the charged-creeper glow in MobRenderer, the detector
    //  rail and piston systems in World) need to find mobs without a path
    //  through Game.java, so every mob registers itself here on construction.
    //  Entries whose mob is dead/dying are pruned lazily on access.
    /** All mobs that were constructed and are not known-dead. */
    public static final List<Mob> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    private void registerLive() { LIVE.add(this); }

    /** Drops registry entries that have finished their death animation (the
     *  game removes them from its own list; this is the mirror-side cleanup). */
    public static void pruneLive() {
        synchronized (LIVE) {
            LIVE.removeIf(m -> m.dead || m.dying && m.deathTimer <= 0);
        }
    }

    // ---- Sound events (consumed by Game after each update tick) ---------------
    /** Set by hurt(): play the mob's hurt sound, then clear. */
    public boolean justHurt = false;
    /** Set once when the mob transitions into dying: play the death sound. */
    public boolean justDied = false;
    /** Logical death-sound name for this mob type (real per-mob recordings;
     *  SoundManager also aliases the legacy generic "mob_death" call onto
     *  every death_<mob> pool, so both call styles resolve). */
    public String deathSoundName = "mob_death";
    // E6: the random idle-voice system is GONE (user rule: no sounds that
    // play by themselves with no visible cause). Mobs now only sound on
    // real events: hurt, death, and AI attacks (fuse/bow/pounce).

    // ---- Walk animation state (leg swing) ------------------------------------
    /** Accumulated stride phase (radians): drives the leg swing cycle. */
    public float limbSwing = 0;
    /** Smoothed 0..1 walk amount: 0 = idle, 1 = full stride. */
    public float limbSwingAmt = 0;
    /** Previous sim values for render-time interpolation (smooth cadence). */
    public float prevYaw = 0;
    public float prevLimbSwing = 0;
    public float prevLimbSwingAmt = 0;
    private double prevInWater = 0;
    /** True on the simulation tick the mob just entered water. */
    public boolean justSplashed = false;

    // ---- Head look (26.x polish) ----------------------------------------------
    //  Every mob with a distinct head turns it toward what it is doing: the
    //  chase target while hunting, otherwise the nearest player, otherwise a
    //  slow idle wander. Zero-initialized so old saves load unchanged; the
    //  fields are volatile because the sim tick writes them and the render
    //  thread reads them (MobRenderer.pivot heads off these each frame).
    /** Body-relative head yaw (radians; + = turn toward the +yaw flank). */
    public volatile float headYaw = 0;
    /** Head pitch (radians; + = look UP). */
    public volatile float headPitch = 0;
    /** Previous tick's pose, mirroring the prevLimbSwing interpolation pair. */
    public volatile float prevHeadYaw = 0;
    public volatile float prevHeadPitch = 0;
    /** Head-look clamps (vanilla-like: ±75° yaw, ±45° pitch). */
    public static final float HEAD_YAW_CLAMP = (float) Math.toRadians(75);
    public static final float HEAD_PITCH_CLAMP = (float) Math.toRadians(45);
    /** Idle mobs stare at a player within this range (blocks). */
    public static final double HEAD_LOOK_RANGE = 10.0;

    /** QA hook (probe scenes): clears the wither's spawn-ramp invulnerability. */
    public void qaEndSpawnRamp() { witherRamp = 0; }

    // ---- Death animation -----------------------------------------------------
    /** Set when hp reaches 0: the mob falls over for DEATH_SECONDS first. */
    public boolean dying = false;
    public double deathTimer = 0;
    public static final double DEATH_SECONDS = 0.45;
    /** 0..1 progress of the fall-over animation (for rendering). */
    public float deathTilt() {
        return dying ? (float) Math.min(1.0, 1.0 - deathTimer / DEATH_SECONDS) : 0f;
    }

    // ---- Creeper fuse ----------------------------------------------------------
    /** 0..1.5 s fuse buildup while a player is close; decays when they retreat. */
    public float fuse = 0;
    /** True the tick the fuse completes: the game triggers the explosion. */
    public boolean fuseReady = false;
    /** True on the tick the fuse starts hissing (the game plays the sound). */
    public boolean justPrimed = false;
    public static final float FUSE_SECONDS = 1.5f;
    public static final double FUSE_START_DIST = 2.8;
    public static final double FUSE_CANCEL_DIST = 4.5;

    // ---- Zombie daylight burning ------------------------------------------------
    /** Set by the game each tick: true when the zombie stands in sunlit air. */
    public boolean inSunlight = false;
    public boolean burningTick = false;   // true on the tick burning damage lands
    private double burnTimer = 1.0;

    // ---- A* navigation state (zombies + creepers) ------------------------------
    private List<AStar.Node> path;
    private int pathIdx;
    private double repathTimer = 0;
    private double lastTargetX, lastTargetZ;

    private static final Random RNG = new Random();

    private Target chaseTarget;
    private boolean moving = false;
    /** A12: true while an active AI order (aiming skeleton, tamed wolf by
     *  its owner, burning creeper fuse) wants this mob to STAND - the old
     *  "no movement order" branch mistook that for "no orders at all" and
     *  made aiming skeletons / waiting wolves stroll around randomly. */
    private boolean aiHold = false;
    private double lastHurtDx = 1, lastHurtDz = 0;

    // ---- Interpolation ghosts used by networked clients (render smoothing).
    public double prevX, prevY, prevZ;

    // ---- Breeding, babies, taming, new-mob behaviour -------------------------
    public boolean baby = false;        // rendered half-size, grows up
    public double growTimer = 0;        // seconds until a baby becomes adult
    public double loveTicks = 0;        // seconds left in love mode (hearts)
    public double breedCooldown = 0;    // seconds before breeding again
    public boolean tamed = false;       // wolves only
    public boolean justFired = false;   // skeleton loosed an arrow this tick
    public boolean justPounced = false; // spider pounced this tick
    public final double[] aim = new double[3]; // skeleton aim point
    public Mob angerTarget = null;      // what a tamed wolf is attacking
    private double shootTimer = 0;

    // ---- R3-A: appended-type state (all transient, never saved) --------------
    /** Horse/camel riding (Game mirrors the Minecart.riddenByPlayer flow). */
    public boolean riddenByPlayer = false;
    /** Horse: saddle applied via Items.SADDLE; tamed once saddled. */
    public boolean saddled = false;
    /** Horse armor tier: 0 none, 1 iron, 2 gold, 3 diamond (-15% dmg each). */
    public int armorTier = 0;
    /** Horse jump charge 0..1 while the jump key is held. */
    public float jumpCharge = 0;
    /** Set on the tick the mount takes off / lands (ride sounds). */
    public boolean justJumped = false;
    public boolean justLandedRide = false;
    /** Camel sit/stand + dash; cat sit. */
    public boolean sitting = false;
    public boolean justSat = false;
    public boolean justStood = false;
    public boolean justDashed = false;
    private double dashCooldown = 0;
    private double dashTime = 0;
    /** Per-mob cosmetic variants (renderer sheets): -1 = roll from netId. */
    public int horseVariant = -1;
    public int catVariant = -1;
    public int llamaVariant = -1;
    public int axolotlVariant = -1;
    /** Pillager look: 0 pillager, 1 vindicator (raid wave 3 elite). */
    public int variant = 0;
    /** Patrol leader flag: killing one primes a raid (MobSpawns watches). */
    public boolean isCaptain = false;
    // bee
    public boolean carryingNectar = false;
    public boolean angry = false;
    public boolean justStung = false;
    public boolean justPollinated = false;
    private double angryTimer = 0;
    private double hiveCooldown = 0;
    private double cropCooldown = 0;
    // dolphin
    public double trustTimer = 0;       // seconds left of cod-trust follow
    public boolean justFedFish = false;
    // axolotl
    public boolean playingDead = false;
    public double playDeadTimer = 0;
    public boolean justPlayDead = false;
    // leads (LEAD item; holder 0 = the local player)
    public long leadHolderId = -1;
    public long leadTargetId = -1;
    private double gallopTimer = 0;
    // wither boss
    private double witherRamp = 0;
    private double witherShootTimer = 2.5;
    private boolean witherBurstDone = false;
    private double golemScanTimer = 0;
    private double beeScanTimer = 0;
    private double snowballTimer = 1.0;
    private double dolphinSoundTimer = 0;
    private double catPurrTimer = 0;
    private double idleSitTimer = 0;
    private double beeDestX, beeDestY, beeDestZ;
    private double swimDestX, swimDestY, swimDestZ;
    private double destTimer = 0;
    /** Shared ride-control inputs written by Game.controlRide each frame. */
    private float rideForward, rideStrafe;
    private boolean rideJump, rideDash;

    /** Per-type maximum health. */
    public static int maxHp(Type t) {
        return switch (t) {
            case PIG -> 10;
            case ZOMBIE -> 12;
            case SHEEP -> 8;
            case CREEPER -> 12;
            case COW -> 10;
            case CHICKEN -> 4;
            case SKELETON -> 12;
            case SPIDER -> 8;
            case WOLF -> 8;
            case VILLAGER -> 20;
            case HORSE -> 22;
            case CAMEL -> 32;
            case LLAMA -> 24;
            case CAT -> 10;
            case BEE -> 10;
            case DOLPHIN -> 10;
            case AXOLOTL -> 14;
            case IRON_GOLEM -> 100;
            case SNOW_GOLEM -> 4;
            case PILLAGER -> 24;
            case WITHER -> 300;
        };
    }

    /** True for mobs that attack the player. */
    public static boolean isHostile(Type t) {
        return t == Type.ZOMBIE || t == Type.CREEPER || t == Type.SKELETON || t == Type.SPIDER
                || t == Type.PILLAGER || t == Type.WITHER;
    }

    public Mob(Type type, long netId, double x, double y, double z) {
        this.type = type;
        this.netId = netId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.prevX = x; this.prevY = y; this.prevZ = z;
        width = switch (type) {
            case PIG, SHEEP, COW -> 0.9;
            case CHICKEN -> 0.4;
            case SPIDER -> 1.3;
            case WOLF -> 0.6;
            case HORSE -> 1.4;
            case CAMEL -> 1.7;
            case LLAMA -> 0.9;
            case CAT -> 0.6;
            case BEE -> 0.7;
            case DOLPHIN -> 0.9;
            case AXOLOTL -> 0.75;
            case IRON_GOLEM -> 1.4;
            case SNOW_GOLEM -> 0.7;
            case PILLAGER -> 0.6;
            case WITHER -> 0.9;
            default -> 0.6;
        };
        height = switch (type) {
            case PIG -> 0.9;
            case SHEEP -> 1.2;
            case ZOMBIE -> 1.8;
            case CREEPER -> 1.7;
            case COW -> 1.4;
            case CHICKEN -> 0.7;
            case SKELETON -> 1.8;
            case SPIDER -> 0.9;
            case WOLF -> 0.85;
            case VILLAGER -> 1.9;
            case HORSE -> 1.6;
            case CAMEL -> 2.3;
            case LLAMA -> 1.9;
            case CAT -> 0.7;
            case BEE -> 0.6;
            case DOLPHIN -> 0.6;
            case AXOLOTL -> 0.42;
            case IRON_GOLEM -> 2.7;
            case SNOW_GOLEM -> 1.9;
            case PILLAGER -> 1.9;
            case WITHER -> 3.5;
        };
        hp = maxHp(type);
        // per-type death sound (see justDied / Game.playMobSounds)
        deathSoundName = switch (type) {
            case PIG -> "death_pig";
            case ZOMBIE -> "death_zombie";
            case SHEEP -> "death_sheep";
            case CREEPER -> "death_creeper";
            case COW -> "death_cow";
            case CHICKEN -> "death_chicken";
            case SKELETON -> "death_skeleton";
            case SPIDER -> "death_spider";
            case WOLF -> "death_wolf";
            case VILLAGER -> "death_villager";
            case HORSE -> "death_horse";
            case CAMEL -> "death_camel";
            case LLAMA -> "death_llama";
            case CAT -> "death_cat";
            case BEE -> "death_bee";
            case DOLPHIN -> "death_dolphin";
            case AXOLOTL -> "death_axolotl";
            case IRON_GOLEM, SNOW_GOLEM -> "golem_death";
            case PILLAGER -> "death_pillager";
            case WITHER -> "death_wither";
        };
        this.yaw = RNG.nextFloat() * (float) Math.PI * 2;
        this.prevYaw = yaw;
        registerLive();
        if (type == Type.VILLAGER) seedTrades();
        if (type == Type.WITHER) {
            witherRamp = 5.0;                       // vanilla invulnerable spawn ramp
            hp = maxHp(Type.WITHER);
        }
        if (type == Type.PILLAGER && variant == 1) {
            hp = 40;                                // vindicator elite
        }
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        if (hurtTime > 0) hurtTime -= dt;
        if (attackCooldown > 0) attackCooldown -= dt;
        if (fleeTimer > 0) fleeTimer -= dt;
        if (breedCooldown > 0) breedCooldown -= dt;
        if (loveTicks > 0) loveTicks -= dt;
        if (baby && type != Type.VILLAGER) {
            growTimer -= dt;
            if (growTimer <= 0) baby = false;
        }
        prevX = x; prevY = y; prevZ = z;
        prevYaw = yaw;
        prevLimbSwing = limbSwing;
        prevLimbSwingAmt = limbSwingAmt;
        fuseReady = false;
        justPrimed = false;
        burningTick = false;
        justFired = false;
        justPounced = false;
        justJumped = false;
        justLandedRide = false;
        justSat = false;
        justStood = false;
        justDashed = false;
        justStung = false;
        justPollinated = false;
        justPlayDead = false;
        aiHold = false;
        if (angryTimer > 0) { angryTimer -= dt; if (angryTimer <= 0) angry = false; }
        if (hiveCooldown > 0) hiveCooldown -= dt;
        if (cropCooldown > 0) cropCooldown -= dt;
        if (dashCooldown > 0) dashCooldown -= dt;
        if (dashTime > 0) dashTime -= dt;
        if (trustTimer > 0) trustTimer -= dt;
        if (playingDead) {
            playDeadTimer -= dt;
            if (playDeadTimer <= 0) playingDead = false;
        }
        checkLightningCharge();   // 26.2: bolts charge creepers standing in the strike cell
        updateHeadLook(dt);       // 26.x polish: heads keep living even while falling /
                                  // ridden (the method relaxes the pose in those cases)

        // ---- death animation: fall over, no AI, then hand over to the purge ----
        if (dying) {
            deathTimer -= dt;
            approachSpeed(0, 0, 10, dt);
            applyGravity(world, dt, Config.GRAVITY);
            moveWithCollisions(world, dt);
            limbSwingAmt *= Math.max(0f, 1f - 8f * (float) dt);
            if (deathTimer <= 0) dead = true;
            return;
        }

        // ---- R3-A: player riding a horse/camel mirrors the Minecart flow ----
        if (riddenByPlayer && (type == Type.HORSE || type == Type.CAMEL)) {
            ridePhysics(world, dt);
            return;
        }

        double speed;
        double wishX = 0, wishZ = 0;
        double wishY = 0;
        boolean flyer = false;
        Target target = chaseTarget;
        boolean hostile = isHostile(type);

        // ---- tamed wolf: follow the owner, attack nearby hostiles ----------
        if (type == Type.WOLF && tamed) {
            Mob anger = angerTarget;
            if (anger != null && (anger.dead || anger.dying)) angerTarget = anger = null;
            if (anger != null) {
                double dx = anger.x - x, dz = anger.z - z;
                double dist = Math.sqrt(dx * dx + dz * dz);
                yaw = (float) Math.atan2(-dx, -dz);
                speed = 3.4;
                if (dist > 1.4) {
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                } else if (attackCooldown <= 0) {
                    attackCooldown = 1.0;
                    anger.hurt(3, x, z);
                }
            } else if (target != null) {
                double dx = target.getX() - x, dz = target.getZ() - z;
                double dist = Math.sqrt(dx * dx + dz * dz);
                aiHold = true;   // standing by the owner is an order, not idling
                yaw = (float) Math.atan2(-dx, -dz);
                if (dist > 12) {                 // teleport to the owner
                    x = target.getX() + Math.cos(age) * 1.5;
                    z = target.getZ() + Math.sin(age) * 1.5;
                    y = target.getY();
                    prevX = x; prevZ = z; prevY = y;
                } else if (dist > 4) {
                    speed = 3.2;
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                }
            }
        }
        // ---- skeleton archery: hold ground and shoot -----------------------
        else if (type == Type.SKELETON && target != null) {
            double dx = target.getX() - x;
            double dz = target.getZ() - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            yaw = (float) Math.atan2(-dx, -dz);
            if (dist > Config.MOB_TARGET_RANGE * 1.6) {
                chaseTarget = null;
            } else {
                shootTimer -= dt;
                if (dist < 3.2) {
                    // too close: back away slowly
                    speed = 1.6;
                    wishX = -dx / dist * speed;
                    wishZ = -dz / dist * speed;
                } else if (dist < 11) {
                    speed = 0;               // hold ground and aim
                    aiHold = true;
                    if (shootTimer <= 0) {
                        shootTimer = 2.2;
                        justFired = true;
                        aim[0] = target.getX();
                        aim[1] = target.getY() + 1.2;
                        aim[2] = target.getZ();
                    }
                } else {
                    speed = 2.6;             // close in
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                }
            }
        }
        // ---- spider: fast chase + pounce attack ---------------------------
        else if (type == Type.SPIDER && target != null) {
            double dx = target.getX() - x;
            double dz = target.getZ() - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > Config.MOB_TARGET_RANGE * 1.6) {
                chaseTarget = null;
                path = null;
            } else {
                speed = 3.3;
                yaw = (float) Math.atan2(-dx, -dz);
                repathTimer -= dt;
                boolean targetMoved = Math.abs(target.getX() - lastTargetX) > 2
                                   || Math.abs(target.getZ() - lastTargetZ) > 2;
                boolean pathDone = path == null || pathIdx >= path.size();
                if (pathDone || repathTimer <= 0 || targetMoved) {
                    repathTimer = 0.5;
                    planPath(world, target);
                }
                if (path != null && pathIdx < path.size()) {
                    AStar.Node n = path.get(pathIdx);
                    double wx = n.x() + 0.5, wz = n.z() + 0.5;
                    double ddx = wx - x, ddz = wz - z;
                    double d2 = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (d2 < 0.45) pathIdx++;
                    else { wishX = ddx / d2 * speed; wishZ = ddz / d2 * speed; }
                } else {
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                }
                // melee bite + classic pounce when close
                if (dist < 1.7 && attackCooldown <= 0
                        && Math.abs(target.getY() - y) < 2.2) {
                    attackCooldown = 1.2;
                    target.acceptAttack(this);
                } else if (dist < 3.0 && onGround && attackCooldown <= 0) {
                    attackCooldown = 1.6;
                    justPounced = true;
                    vy = 6.2;
                    vx += dx / dist * 4.5;
                    vz += dz / dist * 4.5;
                }
            }
        }
        // ---- R3-A: WITHER boss - hover, ramp invulnerability, skull volleys --
        else if (type == Type.WITHER) {
            flyer = true;
            if (witherRamp > 0) {
                witherRamp -= dt;
                wishY = 2.2;                       // rises during the spawn ramp
                aiHold = true;
            } else {
                if (!witherBurstDone) {            // ramp end: area blast
                    witherBurstDone = true;
                    witherAreaBurst();
                }
                Mob prey = nearestMob(ORD_ANY, 20);
                if (prey != null) {
                    double dx = prey.x - x, dz = prey.z - z, dy = prey.y - y;
                    double dist = Math.sqrt(dx * dx + dz * dz + dy * dy);
                    wishX = dx / (dist + 1e-6) * 2.2;
                    wishZ = dz / (dist + 1e-6) * 2.2;
                    wishY = dy / (dist + 1e-6) * 1.6;
                    yaw = (float) Math.atan2(-dx, -dz);
                    witherShootTimer -= dt;
                    if (witherShootTimer <= 0 && dist < 24) {
                        witherShootTimer = 2.4;
                        shootWitherSkull(prey.x, prey.y + prey.height * 0.5, prey.z);
                    }
                } else {
                    wishY = 0.4 * Math.sin(age * 1.4);
                }
                if (hp < maxHp(Type.WITHER) * 0.5) wishY -= 0.4; // sinks when hurt
            }
        }
        // ---- R3-A: PILLAGER - crossbow ranged volley + axe melee fallback ----
        else if (type == Type.PILLAGER && target != null) {
            double dx = target.getX() - x, dz = target.getZ() - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            yaw = (float) Math.atan2(-dx, -dz);
            if (dist > Config.MOB_TARGET_RANGE * 1.7) {
                chaseTarget = null;
            } else if (dist < (variant == 1 ? 2.6 : 3.0)) {
                // melee fallback: two-handed axe sweep
                aiHold = true;
                speed = 3.0;
                wishX = dx / dist * speed;
                wishZ = dz / dist * speed;
                if (attackCooldown <= 0 && Math.abs(target.getY() - y) < 2.4) {
                    attackCooldown = 1.3;
                    target.acceptAttack(this);
                }
            } else if (variant == 1) {
                // vindicator: pure melee, sprints in
                speed = 3.4;
                wishX = dx / dist * speed;
                wishZ = dz / dist * speed;
            } else {
                aiHold = dist < 9;
                if (dist > 9.5) { speed = 2.4; wishX = dx / dist * speed; wishZ = dz / dist * speed; }
                shootTimer -= dt;
                if (shootTimer <= 0 && dist < 14) {
                    shootTimer = 2.5;
                    aim[0] = target.getX();
                    aim[1] = target.getY() + 1.1;
                    aim[2] = target.getZ();
                    shootPillagerBolt();
                }
            }
        }
        // ---- R3-A: IRON_GOLEM - village guardian --------------------------
        else if (type == Type.IRON_GOLEM) {
            golemScanTimer -= dt;
            if (golemScanTimer <= 0) {
                golemScanTimer = 0.5;
                chaseTarget = null;
                Mob prey = findGolemPrey();
                if (prey != null) chaseTarget = staticMobTarget(prey);
            }
            target = chaseTarget;
            if (target != null) {
                double dx = target.getX() - x, dz = target.getZ() - z;
                double dist = Math.sqrt(dx * dx + dz * dz);
                yaw = (float) Math.atan2(-dx, -dz);
                if (dist > 18) {
                    chaseTarget = null;
                } else if (dist > 1.6) {
                    speed = 1.9;
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                } else if (attackCooldown <= 0) {
                    attackCooldown = 1.6;
                    Mob preyMob = ((StaticMobTarget) target).mob;
                    if (preyMob != null && !preyMob.dying) {
                        preyMob.hurt(9, x, z);
                        preyMob.applyKnockback(preyMob.x - x, preyMob.z - z, 14); // vanilla launch
                        MobSpawns.play("golem_attack", 1.0f, x, y, z);
                    }
                }
            }
        }
        // ---- R3-A: SNOW_GOLEM - snowball sentry ----------------------------
        else if (type == Type.SNOW_GOLEM) {
            golemScanTimer -= dt;
            Mob prey = null;
            if (golemScanTimer <= 0) {
                golemScanTimer = 0.5;
                prey = nearestMob(ORD_ANY, 10);
            }
            if (prey != null) {
                yaw = (float) Math.atan2(-(prey.x - x), -(prey.z - z));
                aiHold = true;
                snowballTimer -= dt;
                if (snowballTimer <= 0) {
                    snowballTimer = 2.0;
                    SnowballEntity.spawn(this, prey);
                    MobSpawns.play("snowball_throw", 0.9f, x, y + 1.2, z);
                }
            }
        }
        // ---- R3-A: BEE - flower <-> hive pollinator ------------------------
        else if (type == Type.BEE) {
            flyer = true;
            beeScanTimer -= dt;
            if (beeScanTimer <= 0) {
                beeScanTimer = 1.0;
                pickBeeDestination(world);
            }
            double dx = beeDestX - x, dy = beeDestY - (y + height * 0.5), dz = beeDestZ - z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > 0.5) {
                double sp = 2.0;
                wishX = dx / dist * sp;
                wishZ = dz / dist * sp;
                wishY = Math.max(-1.4, Math.min(1.4, dy / dist * sp));
                yaw = (float) Math.atan2(-dx, -dz);
            } else {
                wishY = Math.sin(age * 4) * 0.25;   // hover in place
                int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
                int here = world.getBlock(bx, by, bz);
                if (!carryingNectar && hiveCooldown <= 0 && here == Block.FLOWER) {
                    carryingNectar = true;
                    angry = false;
                    justPollinated = true;
                    hiveCooldown = 1.5;
                    MobSpawns.play("bee_pollinate", 0.85f, x, y, z);
                } else if (carryingNectar
                        && (here == Block.BEE_NEST || here == Block.BEEHIVE)) {
                    carryingNectar = false;          // honey level +1 (MobSpawns map)
                    MobSpawns.addHoney(bx, by, bz);
                    hiveCooldown = 2.0;
                }
            }
            if (carryingNectar && cropCooldown <= 0) boostCropUnder(world);
        }
        // ---- R3-A: DOLPHIN - ocean swimmer ---------------------------------
        else if (type == Type.DOLPHIN) {
            flyer = inWater;
            destTimer -= dt;
            if (destTimer <= 0) {
                destTimer = 1.6 + RNG.nextDouble() * 1.6;
                // a cod-fed dolphin leads the player to coral (vanilla rule)
                if (trustTimer > 0 && findCoralAround(world, 24, 12)) {
                    // coral destination locked in by findCoralAround
                } else {
                    pickSwimDestination(world, 8);
                }
            }
            double dx = swimDestX - x, dy = swimDestY - (y + height * 0.5), dz = swimDestZ - z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (inWater && dist > 0.4) {
                double sp = trustTimer > 0 ? 4.2 : 2.6;
                wishX = dx / dist * sp;
                wishZ = dz / dist * sp;
                wishY = Math.max(-2.0, Math.min(2.0, dy / dist * sp * 0.7));
                yaw = (float) Math.atan2(-dx, -dz);
            }
            // splashy ambience: idle chatter above water, clicks below
            dolphinSoundTimer -= dt;
            if (dolphinSoundTimer <= 0) {
                dolphinSoundTimer = 4.0 + RNG.nextDouble() * 4.0;
                MobSpawns.play(inWater ? "dolphin_idle_water" : "dolphin_idle",
                        0.7f, x, y, z);
            }
        }
        // ---- R3-A: AXOLOTL - cave pool predator ----------------------------
        else if (type == Type.AXOLOTL) {
            if (playingDead) {
                aiHold = true;
                hp = Math.min(maxHp(Type.AXOLOTL), hp + (playDeadTimer % 1.5 < dt ? 1 : 0));
            } else {
                golemScanTimer -= dt;
                if (golemScanTimer <= 0) {
                    golemScanTimer = 0.6;
                    Mob prey = nearestMob(ORD_HOSTILE_WATER, 8);
                    chaseTarget = prey != null ? staticMobTarget(prey) : null;
                }
                target = chaseTarget;
                if (target != null) {
                    double dx = target.getX() - x, dz = target.getZ() - z;
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    yaw = (float) Math.atan2(-dx, -dz);
                    if (dist > 1.0) {
                        speed = inWater ? 2.8 : 1.6;
                        wishX = dx / dist * speed;
                        wishZ = dz / dist * speed;
                        if (inWater) wishY = Math.max(-1.2, Math.min(1.2, (target.getY() - y) * 0.8));
                    } else if (attackCooldown <= 0) {
                        attackCooldown = 1.1;
                        Mob preyMob = ((StaticMobTarget) target).mob;
                        if (preyMob != null && !preyMob.dying) {
                            preyMob.hurt(2, x, z);
                            MobSpawns.play("axolotl_attack", 0.9f, x, y, z);
                        }
                    }
                } else {
                    destTimer -= dt;
                    if (destTimer <= 0) {
                        destTimer = 1.5 + RNG.nextDouble() * 2.0;
                        pickSwimDestination(world, 6);
                    }
                    double dx = swimDestX - x, dy = swimDestY - y, dz = swimDestZ - z;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (inWater && dist > 0.4) {
                        double sp = 1.4;
                        wishX = dx / dist * sp;
                        wishZ = dz / dist * sp;
                        wishY = Math.max(-1.0, Math.min(1.0, dy / dist * sp * 0.6));
                        yaw = (float) Math.atan2(-dx, -dz);
                    }
                }
            }
        }
        // ---- R3-A: CAT - tamed pet: follow, sit, purr ----------------------
        else if (type == Type.CAT && tamed) {
            if (sitting) {
                aiHold = true;
                catPurrTimer -= dt;
                if (catPurrTimer <= 0) {
                    catPurrTimer = 6.0 + RNG.nextDouble() * 6.0;
                    MobSpawns.play("cat_purr", 0.8f, x, y, z);
                }
            } else if (target != null) {
                double dx = target.getX() - x, dz = target.getZ() - z;
                double dist = Math.sqrt(dx * dx + dz * dz);
                yaw = (float) Math.atan2(-dx, -dz);
                aiHold = true;
                if (dist > 12) {                 // teleport to the owner (wolf rule)
                    x = target.getX() + Math.cos(age) * 1.5;
                    z = target.getZ() + Math.sin(age) * 1.5;
                    y = target.getY();
                    prevX = x; prevZ = z; prevY = y;
                } else if (dist > 3.5) {
                    speed = 3.0;
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                }
            }
        }
        else if (hostile && target != null) {
            // ---- chase behaviour (FSM state CHASE) ----
            double dx = target.getX() - x;
            double dz = target.getZ() - z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > Config.MOB_TARGET_RANGE * 1.6) {
                chaseTarget = null;
                path = null;
            } else {
                speed = type == Type.CREEPER ? 2.6 : 2.9;
                yaw = (float) Math.atan2(-dx, -dz);

                // ---- A* navigation with periodic replanning ----
                repathTimer -= dt;
                boolean targetMoved = Math.abs(target.getX() - lastTargetX) > 2
                                   || Math.abs(target.getZ() - lastTargetZ) > 2;
                boolean pathDone = path == null || pathIdx >= path.size();
                if (pathDone || repathTimer <= 0 || targetMoved) {
                    repathTimer = 0.5;
                    planPath(world, target);
                }
                if (path != null && pathIdx < path.size()) {
                    AStar.Node n = path.get(pathIdx);
                    double wx = n.x() + 0.5, wz = n.z() + 0.5;
                    double ddx = wx - x, ddz = wz - z;
                    double d2 = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (d2 < 0.45) {
                        pathIdx++;                      // waypoint reached
                    } else {
                        wishX = ddx / d2 * speed;
                        wishZ = ddz / d2 * speed;
                    }
                } else {
                    // fallback: steer straight at the target
                    wishX = dx / dist * speed;
                    wishZ = dz / dist * speed;
                }

                if (type == Type.ZOMBIE
                        && dist < Config.ZOMBIE_ATTACK_RANGE && attackCooldown <= 0
                        && Math.abs(target.getY() - y) < 2.2) {
                    attackCooldown = 1.0;
                    target.acceptAttack(this);
                }

                // R3-A: a tamed cat within ~6 blocks repels the creeper (vanilla):
                // it keeps its distance instead of stalking the player
                if (type == Type.CREEPER) {
                    Mob cat = null;
                    double bestCat = 6.5;
                    List<Mob> live = Mob.LIVE;
                    synchronized (live) {
                        for (Mob m : live) {
                            if (m.dead || m.dying || m.type != Type.CAT || !m.tamed) continue;
                            double cd = Math.hypot(m.x - x, m.z - z);
                            if (cd < bestCat) { bestCat = cd; cat = m; }
                        }
                    }
                    if (cat != null) {
                        double cdx = x - cat.x, cdz = z - cat.z;
                        double clen = Math.sqrt(cdx * cdx + cdz * cdz);
                        wishX = cdx / (clen + 1e-6) * 3.0;
                        wishZ = cdz / (clen + 1e-6) * 3.0;
                        yaw = (float) Math.atan2(-wishX, -wishZ);
                        fuse = Math.max(0f, fuse - (float) dt * 0.8f);
                        speed = 3.0;
                    }
                }

                if (type == Type.CREEPER) {
                    // classic fuse: builds up close to the player, decays when
                    // they retreat out of the cancel radius
                    if (dist < FUSE_START_DIST) {
                        if (fuse == 0) justPrimed = true;   // hiss starts now
                        fuse += (float) dt;
                        if (fuse >= FUSE_SECONDS) {
                            fuseReady = true;
                            fuse = FUSE_SECONDS;
                        }
                    } else if (dist > FUSE_CANCEL_DIST) {
                        fuse = Math.max(0f, fuse - (float) dt * 0.8f);
                    }
                    // the creeper stops moving while the fuse burns
                    if (fuse > 0) {
                        wishX *= 0.15;
                        wishZ *= 0.15;
                    }
                }
            }
        } else if (hostile) {
            fuse = Math.max(0f, fuse - (float) dt * 0.8f);
        }

        if (wishX == 0 && wishZ == 0 && !aiHold) {
            // ---- wander / flee (only when the AI has no active order) ----
            decisionTimer -= dt;
            if (decisionTimer <= 0) {
                decisionTimer = 1.5 + RNG.nextDouble() * 3.0;
                if (RNG.nextDouble() < 0.6) {
                    yaw = RNG.nextFloat() * (float) Math.PI * 2;
                    moving = true;
                } else {
                    moving = false;
                }
            }
            double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
            if (fleeTimer > 0) {
                speed = 3.6;
                moving = true;
                yaw = (float) Math.atan2(-lastHurtDx, -lastHurtDz); // run away from attacker
                fx = -Math.sin(yaw); fz = -Math.cos(yaw);
            } else {
                speed = switch (type) {
                    case PIG -> 1.3;
                    case CHICKEN -> 1.2;
                    case COW -> 1.2;
                    case WOLF -> 1.8;
                    case SPIDER -> 1.6;
                    case HORSE -> 1.9;
                    case CAMEL -> 1.6;
                    case LLAMA -> 1.7;
                    case CAT -> 1.8;
                    case BEE -> 2.2;
                    case DOLPHIN -> 2.4;
                    case AXOLOTL -> 1.2;
                    case IRON_GOLEM -> 1.2;
                    case SNOW_GOLEM -> 1.3;
                    case PILLAGER -> 1.8;
                    case WITHER -> 2.0;
                    default -> 1.7;
                };
            }
            if (moving) {
                wishX = fx * speed;
                wishZ = fz * speed;
            }
        }

        // R3-A: camels idle into a sit; they stand the moment they move
        if (type == Type.CAMEL) {
            if (wishX == 0 && wishZ == 0 && !aiHold && onGround) {
                idleSitTimer += dt;
                if (idleSitTimer > 6 && !sitting) {
                    sitting = true;
                    justSat = true;
                    MobSpawns.play("camel_sit", 0.9f, x, y, z);
                }
            } else {
                idleSitTimer = 0;
                if (sitting) {
                    sitting = false;
                    justStood = true;
                    MobSpawns.play("camel_stand", 0.9f, x, y, z);
                }
            }
        }

        // USER "animals swim": in water the wish direction carries the
        // per-type swim multiplier, and horizontal damping drops below the
        // land values (accel 10 vs 8 while paddling, decel 3 vs 6 while
        // drifting) so swimmers glide instead of stopping dead - the AI
        // targets above are unchanged, only the physics differ.
        if (inWater) {
            double mul = waterSpeedMul();
            wishX *= mul;
            wishZ *= mul;
        }
        approachSpeed(wishX, wishZ,
                wishX != 0 ? (inWater ? 10 : 8) : (inWater ? 3 : 6), dt);
        applyGravity(world, dt, Config.GRAVITY);
        // R3-A flyers/swimmers steer vertically with wishY instead of gravity
        if (type == Type.BEE) {
            // bees keep flying in water: they always climb (swim-fly out)
            // instead of the water overriding their flight steering
            vy = inWater ? Math.max(wishY, 0.9) : wishY;
        } else if (type == Type.DOLPHIN && inWater) {
            vy = wishY != 0 ? wishY : Math.min(vy, 0.8);
        } else if (type == Type.AXOLOTL && inWater && wishY != 0) {
            vy = wishY;
        }
        // chickens flutter: they never fall fast
        if (type == Type.CHICKEN && !inWater && vy < -2.0) vy = -2.0;
        boolean collidedXZ;
        if (type == Type.CAMEL && !sitting) {
            collidedXZ = moveWithStepHeightDetect(world, dt, 1.5);   // walks over 1.5
        } else {
            collidedXZ = moveWithCollisionsDetect(world, dt);
        }

        // step/jump over one-block obstacles: full jump strength so the
        // apex (v^2/2g = 1.335 blocks) clears a 1-block ledge or pit rim,
        // yet stays under 1.5 - taller walls remain impossible, exactly
        // like the player's own jump rule
        if (collidedXZ && onGround && !isAquaticOrFlying()) {
            vy = Config.JUMP_VELOCITY;
        }
        // swimmers pressed against a shore wall paddle up and over it: a
        // half-strength hop while horizontally blocked in water and sinking
        // (one hop per bob cycle - aquatic mobs steer themselves and bees
        // climb on their own, so they skip this). Freshly placed water can
        // never trap a mob: the buoyancy above lifts it, this hop climbs
        // the rim.
        if (collidedXZ && inWater && !isAquaticOrFlying() && vy < 0) {
            vy = 1.7;
        }

        // ---- walk animation: stride phase + smoothed amount ----
        double speed2 = Math.sqrt(vx * vx + vz * vz);
        float amtTarget = (float) Math.min(1.0, speed2 / 2.2);
        limbSwingAmt += (amtTarget - limbSwingAmt) * (float) Math.min(1.0, 10 * dt);
        limbSwing += (float) (speed2 * dt * 2.6);
        limbSwing += dt * 0.4f * limbSwingAmt;   // keep the cycle alive when shuffling

        // splash detection (just entered water)
        justSplashed = inWater && prevInWater <= 0.0;
        prevInWater = inWater ? 1.0 : 0.0;

        // ---- zombies AND skeletons burn in direct daylight (classic rule) ----
        if ((type == Type.ZOMBIE || type == Type.SKELETON) && inSunlight && !inWater) {
            burnTimer -= dt;
            if (burnTimer <= 0) {
                burnTimer = 1.0;
                burningTick = true;
                hurt(Config.BURN_DAMAGE, x, z);
            }
        } else {
            burnTimer = Math.min(burnTimer, 1.0);
        }

        // lava hurts mobs (spec section 4)
        int feet = world.getBlock((int) Math.floor(x), (int) Math.floor(y + 0.2), (int) Math.floor(z));
        if (Block.isLava(feet)) {
            lavaTimer -= dt;
            if (lavaTimer <= 0) {
                lavaTimer = 0.5;
                hurt(Config.LAVA_DAMAGE, x, z);
            }
        } else {
            lavaTimer = 0.5;
        }
    }

    // ---- Head look AI ----------------------------------------------------------

    /**
     * 26.x polish: computes this tick's head-look pose. Priority: the mob's
     * prey (a wolf's anger target) > the chase target (what Game's AI manager
     * assigned: hostiles hunt the nearest player, local or remote, and tamed
     * wolves follow their owner) > the nearest player within
     * {@link #HEAD_LOOK_RANGE} (the local player focus Game publishes through
     * MobSpawns every frame - the same lookup the AI manager and spawn
     * positions use) > a slow per-mob sine idle wander. The applied pose is
     * exponentially smoothed with (1 - e^(-6 dt)) so heads glide, and while
     * dying or being ridden the head relaxes back to straight.
     */
    private void updateHeadLook(double dt) {
        prevHeadYaw = headYaw;
        prevHeadPitch = headPitch;
        float wantYaw = 0, wantPitch = 0;
        if (!dying && !riddenByPlayer) {
            double tx = 0, ty = 0, tz = 0;
            boolean look = false;
            Mob prey = type == Type.WOLF ? angerTarget : null;
            if (prey != null && !prey.dead && !prey.dying) {
                tx = prey.x;
                ty = prey.y + prey.height * 0.6;
                tz = prey.z;
                look = true;
            } else {
                Target chase = chaseTarget;
                if (chase != null) {
                    // chase targets are feet positions (players / mobs)
                    tx = chase.getX();
                    ty = chase.getY() + 1.4;   // approx eye height
                    tz = chase.getZ();
                    look = true;
                } else {
                    double px = MobSpawns.focusX;
                    double py = MobSpawns.focusY + 1.55;   // approx player eye
                    double pz = MobSpawns.focusZ;
                    double dx = px - x, dy = py - eyeY(), dz = pz - z;
                    if (dx * dx + dy * dy + dz * dz
                            < HEAD_LOOK_RANGE * HEAD_LOOK_RANGE) {
                        tx = px; ty = py; tz = pz;
                        look = true;
                    }
                }
            }
            if (look) {
                double dx = tx - x, dz = tz - z;
                // body-relative yaw, wrapped to [-pi, pi], clamped to ±75 deg
                wantYaw = wrapAngle((float) Math.atan2(-dx, -dz) - yaw);
                wantYaw = Math.max(-HEAD_YAW_CLAMP,
                        Math.min(HEAD_YAW_CLAMP, wantYaw));
                // pitch: + up, clamped to ±45 deg; the 0.35 floor on the
                // planar distance keeps the angle sane when something stands
                // right on top of the mob
                double flat = Math.max(0.35, Math.sqrt(dx * dx + dz * dz));
                wantPitch = (float) Math.atan2(ty - eyeY(), flat);
                wantPitch = Math.max(-HEAD_PITCH_CLAMP,
                        Math.min(HEAD_PITCH_CLAMP, wantPitch));
            } else {
                // idle wander: ~0.15 rad yaw / ~0.05 rad pitch, 3-5 s periods,
                // phase offset per mob from its net id hash
                float ph = (float) (Math.floorMod(netId, 977L) / 977.0 * Math.PI * 2);
                wantYaw = (float) Math.sin((float) age * 1.55f + ph) * 0.15f;
                wantPitch = (float) Math.sin((float) age * 1.3f + ph * 1.7f) * 0.05f;
            }
        }
        float f = (float) (1 - Math.exp(-6 * dt));
        headYaw += (wantYaw - headYaw) * f;
        headPitch += (wantPitch - headPitch) * f;
    }

    /** Eye height used for head-look aiming (a little below the AABB top). */
    private float eyeY() {
        return (float) (y + Math.max(0.3, height * 0.85));
    }

    /** Wraps an angle to [-pi, pi]. */
    private static float wrapAngle(float a) {
        while (a > (float) Math.PI) a -= (float) Math.PI * 2;
        while (a < -(float) Math.PI) a += (float) Math.PI * 2;
        return a;
    }

    private double lavaTimer = 0.5;

    private boolean moveWithCollisionsDetect(World w, double dt) {
        double oldVx = vx, oldVz = vz;
        moveWithCollisions(w, dt);
        return oldVx != vx || oldVz != vz; // collision zeroed a horizontal component
    }

    /** Recomputes the A* path to the target (bounded node budget). */
    private void planPath(World w, Target t) {
        int sx = (int) Math.floor(x), sy = (int) Math.floor(y), sz = (int) Math.floor(z);
        int tx = (int) Math.floor(t.getX());
        int ty = (int) Math.floor(t.getY());
        int tz = (int) Math.floor(t.getZ());
        lastTargetX = t.getX();
        lastTargetZ = t.getZ();
        List<AStar.Node> p = AStar.findPath(w, sx, sy, sz, tx, ty, tz, 600);
        if (p != null && !p.isEmpty()) {
            path = p;
            pathIdx = 0;
        } else {
            path = null; // unreachable: steer directly this cycle
        }
    }

    // ---- Interaction --------------------------------------------------------

    /** Set by the AI manager each tick: the player this hostile mob chases. */
    public void setChaseTarget(Target t) { this.chaseTarget = t; }

    /** Enters love mode (fed its breeding food); babies grow up on a timer. */
    public void startLove() {
        if (!baby && breedCooldown <= 0) loveTicks = 30;   // ~30 s of hearts
    }

    public boolean inLove() { return loveTicks > 0; }

    public void makeBaby() {
        baby = true;
        growTimer = 120;
        loveTicks = 0;
        breedCooldown = 60;   // 60 seconds (units are seconds, not ticks)
    }

    public void hurt(int damage, double fromX, double fromZ) {
        if (dying) return;                       // already falling over
        // R3-A: the wither is invulnerable during its 5 s spawn ramp
        if (type == Type.WITHER && witherRamp > 0) {
            hurtTime = 0.1f;
            return;
        }
        // R3-A: horse armor tiers soak 15/30/45% of incoming damage
        if (type == Type.HORSE && armorTier > 0) {
            damage = Math.max(1, Math.round(damage * (1f - 0.15f * armorTier)));
        }
        hp -= damage;
        hurtTime = 0.35f;
        justHurt = true;
        boolean flees = type == Type.PIG || type == Type.SHEEP || type == Type.COW
                || type == Type.CHICKEN || type == Type.VILLAGER
                || type == Type.HORSE || type == Type.CAMEL || type == Type.LLAMA
                || type == Type.DOLPHIN || type == Type.AXOLOTL
                || (type == Type.CAT && !tamed)
                || (type == Type.WOLF && !tamed);
        fleeTimer = flees ? 3.0 : 0;
        lastHurtDx = x - fromX;
        lastHurtDz = z - fromZ;
        // ---- R3-A: per-type pain reactions ----
        if (type == Type.BEE) {
            angry = true;
            angryTimer = 25.0;
            stingNearestMob(fromX, fromZ);
        } else if (type == Type.LLAMA) {
            spitAtNearestThreat();
        } else if (type == Type.AXOLOTL && !playingDead
                && hp > 0 && hp < maxHp(Type.AXOLOTL) / 3) {
            playingDead = true;
            playDeadTimer = 6.0;
            justPlayDead = true;
            MobSpawns.play("axolotl_idle", 0.9f, x, y, z);
        } else if (type == Type.IRON_GOLEM) {
            MobSpawns.play("golem_damage", 1.0f, x, y, z);
        }
        if (hp <= 0) {
            hp = 0;
            dying = true;                        // fall over first, purge after
            deathTimer = DEATH_SECONDS;
            fuse = 0;                            // a killed creeper never explodes
            justDied = true;
        }
    }

    /** Vanilla bee rule: stinging costs the bee its life. Finds the mob that
     *  most plausibly hit us (nearest mob to the hurt origin) and stings it. */
    private void stingNearestMob(double fromX, double fromZ) {
        Mob victim = nearestMob(ORD_ANY, 2.5, fromX, fromZ);
        if (victim != null) {
            victim.hurt(1, x, z);
            justStung = true;
            MobSpawns.play("bee_sting", 0.9f, x, y, z);
            hp = 0;                              // dies after stinging
            dying = true;
            deathTimer = DEATH_SECONDS;
            justDied = true;
        }
    }

    /** Llama defense: spit (2 dmg + small knockback) at the nearest hostile
     *  or wolf within 8 blocks. */
    private void spitAtNearestThreat() {
        Mob victim = nearestMob(ORD_THREAT, 8);
        if (victim != null) {
            victim.hurt(2, x, z);
            victim.applyKnockback(victim.x - x, victim.z - z, 3.0);
            MobSpawns.play("llama_spit", 1.0f, x, y + height * 0.6, z);
        }
    }

    // ---- 26.2: charged creepers (lightning strike upgrade) ---------------------
    //  A creeper that is standing at/near the cell a lightning bolt just hit
    //  becomes charged (vanilla rule). The bolt's landing cell is published
    //  by Weather.update() (strikeX/Y/Z + strikeSeq); every mob compares the
    //  strikeSeq against the last one it processed, so a strike is acted on
    //  exactly once no matter which system consumed the flag first.

    /** True after lightning struck at/near this creeper: blue glow outline
     *  in the renderer, and the explosion radius multiplier doubles. */
    private boolean charged = false;
    /** Last Weather.strikeSeq this mob already evaluated. */
    private long lastStrikeSeq = -1;

    /** Horizontal radius in which a bolt charges a creeper (vanilla ~3). */
    public static final double CHARGE_RADIUS = 3.0;
    /** Vertical window (vanilla bolts come from the sky: generous). */
    public static final double CHARGE_HEIGHT = 5.0;

    /** Contract accessor (A2/A3): true when this creeper is charged. */
    public boolean isCharged() { return charged; }

    /** Explosion radius multiplier handed to the blast code (vanilla: a
     *  charged creeper's blast power doubles). */
    public float explosionPowerMul() { return charged ? 2.0f : 1.0f; }

    /** Applies the pending lightning strike published by Weather (if any):
     *  bolts charge creepers standing within CHARGE_RADIUS of the landing
     *  cell. Runs on every sim tick so timing never depends on the audio
     *  hook clearing {@code strikeJustHappened}. */
    private void checkLightningCharge() {
        Weather wx = Weather.active;
        if (wx == null) return;
        // mobs cluster around the player, so the mob cloud is a believable
        // aim area for vanilla-style bolts striking near the action
        wx.noteFocus(x, y + height * 0.5, z);
        if (wx.strikeSeq == lastStrikeSeq) return;
        lastStrikeSeq = wx.strikeSeq;
        if (charged || dying || type != Type.CREEPER) return;
        double dx = wx.strikeX - x, dy = wx.strikeY - y, dz = wx.strikeZ - z;
        if (dx * dx + dz * dz <= CHARGE_RADIUS * CHARGE_RADIUS
                && Math.abs(dy) <= CHARGE_HEIGHT) {
            charged = true;
        }
    }

    /** How bright the mob's position is right now (0..15). */
    public int lightLevelAt(World w, float skyBrightness) {
        return w.lightLevel((int) Math.floor(x), (int) Math.floor(y + height * 0.5),
                (int) Math.floor(z), skyBrightness);
    }

    // ---- 26.2: villager trading offers -----------------------------------------
    //  Every villager rolls a deterministic per-mob subset (4-6 offers) of a
    //  vanilla-style trade pool at spawn. The seed mixes the multiplayer id
    //  and the spawn position so two villagers never share a full menu; the
    //  list is immutable afterwards. (SaveManager stores mobs without ids or
    //  offer state, so a reloaded villager re-rolls its menu at the saved
    //  position - acceptable session-level determinism.)
    //
    //  Offer layout (contract): int[4] = {giveId, giveCount, getId, getCount}.

    /** Immutable per-mob offer list (villagers only; empty for other mobs). */
    private final List<int[]> tradeOffers = new java.util.ArrayList<>();

    /** The trades this mob offers (contract API used by the trade screen). */
    public java.util.List<int[]> trades() { return tradeOffers; }

    /** Vanilla-flavoured trade pool: {giveId, giveCount, getId, getCount}. */
    private static final int[][] TRADE_POOL = {
            {com.mineclone.inventory.Items.WHEAT, 18, com.mineclone.inventory.Items.EMERALD, 1},   // farmer crops
            {Block.COBBLE, 20, com.mineclone.inventory.Items.EMERALD, 1},                          // mason stone
            {Block.CARROT, 15, com.mineclone.inventory.Items.EMERALD, 1},
            {Block.POTATO, 14, com.mineclone.inventory.Items.EMERALD, 1},
            {com.mineclone.inventory.Items.COAL, 10, com.mineclone.inventory.Items.EMERALD, 1},
            {com.mineclone.inventory.Items.EMERALD, 1, com.mineclone.inventory.Items.ARROW, 4},    // fletcher
            {com.mineclone.inventory.Items.EMERALD, 1, Block.BREAD, 3},
            {com.mineclone.inventory.Items.EMERALD, 1, Block.CARROT, 4},
            {com.mineclone.inventory.Items.EMERALD, 1, Block.POTATO, 3},
            {com.mineclone.inventory.Items.EMERALD, 1, com.mineclone.inventory.Items.COAL, 6},
            {com.mineclone.inventory.Items.EMERALD, 1, com.mineclone.inventory.Items.IRON_INGOT, 2},
            {com.mineclone.inventory.Items.EMERALD, 3, com.mineclone.inventory.Items.IRON_PICKAXE, 1}, // toolsmith
            {com.mineclone.inventory.Items.EMERALD, 7, com.mineclone.inventory.Items.DIAMOND, 1},  // rare
    };

    /** Rolls this villager's 4-6 offers deterministically from the pool. */
    private void seedTrades() {
        long h = (netId * 0x9E3779B97F4A7C15L)
                ^ Double.doubleToLongBits(x) * 31L
                ^ Double.doubleToLongBits(y) * 1301L
                ^ Double.doubleToLongBits(z) * 27449L;
        Random r = new Random(h);
        // one guaranteed crop/ore -> emerald buy so every villager takes items
        int first = r.nextInt(5);
        tradeOffers.add(TRADE_POOL[first].clone());
        int extra = 3 + r.nextInt(3);            // 3..5 more offers => 4..6 total
        java.util.Set<Integer> used = new java.util.HashSet<>();
        used.add(first);
        while (extra > 0) {
            int pick = r.nextInt(TRADE_POOL.length);
            if (!used.add(pick)) continue;       // roll again on duplicates
            tradeOffers.add(TRADE_POOL[pick].clone());
            extra--;
        }
    }

    // ========================================================================
    // ---- R3-A: appended-type AI helpers, riding API, leads, boss API --------
    // ========================================================================

    /** Scan kinds for {@link #nearestMob}. */
    public static final int ORD_ANY = 0;             // any other live mob
    public static final int ORD_HOSTILE_WATER = 1;   // hostiles standing in water
    public static final int ORD_THREAT = 2;          // hostiles + wolves

    /** Simple immutable Target wrapper for mob-vs-mob AI (golems, axolotls). */
    private static final class StaticMobTarget implements Target {
        final Mob mob;
        StaticMobTarget(Mob mob) { this.mob = mob; }
        public double getX() { return mob.x; }
        public double getY() { return mob.y; }
        public double getZ() { return mob.z; }
        public void acceptAttack(Mob attacker) { /* mob-vs-mob melee is direct */ }
    }

    private Target staticMobTarget(Mob mob) { return new StaticMobTarget(mob); }

    /** Nearest live mob matching the kind, within range of THIS mob. */
    private Mob nearestMob(int kind, double range) {
        return nearestMob(kind, range, x, z);
    }

    /** Nearest live mob matching the kind, within range of (ox, oz). */
    private Mob nearestMob(int kind, double range, double ox, double oz) {
        Mob best = null;
        double bestD = range;
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m == this || m.dead || m.dying) continue;
                if (kind == ORD_HOSTILE_WATER && (!isHostile(m.type) || !m.inWater)) continue;
                if (kind == ORD_THREAT
                        && !(isHostile(m.type) || m.type == Type.WOLF)) continue;
                double dx = m.x - ox, dz = m.z - oz;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < bestD) { bestD = d; best = m; }
            }
        }
        return best;
    }

    /** Iron golem targeting: hostiles within 16, preferring whatever just
     *  hurt a villager nearby (a hurt villager is standing guard bait). */
    private Mob findGolemPrey() {
        Mob prey = null;
        double bestD = 16.0;
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m == this || m.dead || m.dying || !isHostile(m.type)) continue;
                double d = Math.hypot(m.x - x, m.z - z);
                if (d >= bestD) continue;
                for (Mob v : live) {
                    if (v.type != Type.VILLAGER || v.dead || v.dying) continue;
                    if (v.hurtTime > 0 && Math.hypot(v.x - m.x, v.z - m.z) < 8) {
                        bestD = d - 4.0;          // prioritize villager defenders
                        break;
                    }
                }
                prey = m;
            }
        }
        return prey;
    }

    /** Bee destination: carrying nectar -> nearest hive; else a flower; else
     *  a random drift point. Sampled offsets only - never a full scan. */
    private void pickBeeDestination(World world) {
        if (carryingNectar && findBlockAround(world, 20, 8, Block.BEE_NEST, Block.BEEHIVE)) {
            return;                               // beeDest set by findBlockAround
        }
        if (!carryingNectar && findBlockAround(world, 16, 10, Block.FLOWER)) {
            return;
        }
        beeDestX = x + (RNG.nextDouble() - 0.5) * 10;
        beeDestZ = z + (RNG.nextDouble() - 0.5) * 10;
        beeDestY = y + (RNG.nextDouble() - 0.3) * 4;
    }

    /** Samples random offsets around this mob for one of the wanted blocks;
     *  on a hit stores the cell center in beeDest* and returns true. */
    private boolean findBlockAround(World world, int radius, int tries, int... wanted) {
        for (int i = 0; i < tries; i++) {
            int bx = (int) Math.floor(x) + RNG.nextInt(radius * 2 + 1) - radius;
            int bz = (int) Math.floor(z) + RNG.nextInt(radius * 2 + 1) - radius;
            int by = (int) Math.floor(y) + RNG.nextInt(11) - 5;
            int b = world.getBlock(bx, by, bz);
            for (int w : wanted) {
                if (b == w) {
                    beeDestX = bx + 0.5;
                    beeDestY = by + 1.0;
                    beeDestZ = bz + 0.5;
                    return true;
                }
            }
        }
        return false;
    }

    /** Pollinated bees ripen the crop block under their flight path one
     *  stage (wheat/carrot/potato/beet), farmland untouched. */
    private void boostCropUnder(World world) {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y) - 1, bz = (int) Math.floor(z);
        int b = world.getBlock(bx, by, bz);
        int next = 0;
        if (b >= Block.WHEAT_CROP0 && b < Block.WHEAT_CROP3) next = b + 1;
        else if (b >= Block.CARROT_CROP0 && b < Block.CARROT_CROP3) next = b + 1;
        else if (b >= Block.POTATO_CROP0 && b < Block.POTATO_CROP3) next = b + 1;
        else if (b >= Block.BEET_CROP0 && b < Block.BEET_CROP3) next = b + 1;
        if (next > 0) {
            world.setBlock(bx, by, bz, next);
            cropCooldown = 2.0;
        }
    }

    /** Fed-dolphin treasure hunt: samples offsets for a coral block and
     *  locks the swim destination onto it. Returns false when none found. */
    private boolean findCoralAround(World world, int radius, int tries) {
        for (int i = 0; i < tries; i++) {
            int bx = (int) Math.floor(x) + RNG.nextInt(radius * 2 + 1) - radius;
            int bz = (int) Math.floor(z) + RNG.nextInt(radius * 2 + 1) - radius;
            int by = (int) Math.floor(y) + RNG.nextInt(17) - 8;
            int b = world.getBlock(bx, by, bz);
            if (b == Block.CORAL || b == Block.DEAD_CORAL) {
                swimDestX = bx + 0.5;
                swimDestY = by + 1.2;
                swimDestZ = bz + 0.5;
                return true;
            }
        }
        return false;
    }

    /** Shared swim/float destination picker for dolphins and axolotls. */
    private void pickSwimDestination(World world, int radius) {
        for (int i = 0; i < 8; i++) {
            double nx = x + (RNG.nextDouble() - 0.5) * radius * 2;
            double ny = y + (RNG.nextDouble() - 0.5) * 4;
            double nz = z + (RNG.nextDouble() - 0.5) * radius * 2;
            if (Block.isWater(world.getBlock((int) Math.floor(nx),
                    (int) Math.floor(ny), (int) Math.floor(nz)))) {
                swimDestX = nx; swimDestY = ny; swimDestZ = nz;
                return;
            }
        }
        swimDestX = x; swimDestY = y; swimDestZ = z;
    }

    /** Fires a wither skull projectile (blue-black ball, straight flight). */
    private void shootWitherSkull(double tx, double ty, double tz) {
        double sx = x, sy = y + height * 0.72, sz = z;
        double dx = tx - sx, dy = ty - sy, dz = tz - sz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4) return;
        double sp = 11.0;
        WitherSkullEntity.spawn(sx, sy, sz,
                dx / len * sp, dy / len * sp, dz / len * sp, 8);
        MobSpawns.play("wither_shoot", 1.0f, x, y, z);
    }

    /** Fires a pillager bolt (plain arrow physics, owned by R3-A). */
    private void shootPillagerBolt() {
        double sx = x, sy = y + 1.4, sz = z;
        double dx = aim[0] - sx, dy = aim[1] - sy, dz = aim[2] - sz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4) return;
        double sp = 18.0;
        PillagerBolt.spawn(sx, sy, sz,
                dx / len * sp, dy / len * sp + 1.0, dz / len * sp, 3);
        MobSpawns.play("bow_shoot", 0.8f, x, y, z);
    }

    /** Spawn-ramp end: the wither releases an area burst around itself. */
    private void witherAreaBurst() {
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m == this || m.dead || m.dying) continue;
                double dx = m.x - x, dz = m.z - z;
                if (dx * dx + dz * dz < 64) {
                    m.hurt(10, x, z);
                    m.applyKnockback(m.x - x, m.z - z, 10);
                }
            }
        }
        MobSpawns.play("explosion", 1.3f, x, y, z);
        if (com.mineclone.render.Particles.active != null) {
            com.mineclone.render.Particles.active.spawnExplosion(x, y + 1.5, z);
        }
    }

    // ---- riding (horse + camel) --------------------------------------------

    /** Contract: can the given rider mount this animal right now? */
    public boolean mountable(Mob m) {
        if (riddenByPlayer || dying || dead || baby) return false;
        if (type == Type.HORSE) return tamed && saddled;
        if (type == Type.CAMEL) return !sitting;
        return false;
    }

    /** Contract: the player got on. */
    public void mountRider() {
        riddenByPlayer = true;
        if (type == Type.CAMEL && sitting) {
            sitting = false;
            justStood = true;
        }
    }

    /** Contract: the rider got off. */
    public void dismountRider() {
        riddenByPlayer = false;
        jumpCharge = 0;
    }

    /** Per-frame rider input from the game loop (Minecart.control pattern).
     *  inputMask bit 0 = dash/sprint key held. */
    public void controlRide(int inputMask, float forward, float strafe, boolean jump) {
        rideForward = forward;
        rideStrafe = strafe;
        rideJump = jump;
        rideDash = (inputMask & 1) != 0;
    }

    /** Right-click with a saddle: tames a horse and dresses it. */
    public boolean applySaddle() {
        if (type != Type.HORSE || saddled) return false;
        tamed = true;
        saddled = true;
        MobSpawns.play("horse_armor", 1.0f, x, y, z);
        return true;
    }

    /** Iron/gold/diamond horse armor (tier 1..3). */
    public boolean applyHorseArmor(int tier) {
        if (type != Type.HORSE || tier < 1 || tier > 3) return false;
        armorTier = tier;
        MobSpawns.play("horse_armor", 1.0f, x, y, z);
        return true;
    }

    /** Sneak+right-click on a tamed cat: sit / stand toggle. */
    public boolean toggleCatSit() {
        if (type != Type.CAT || !tamed) return false;
        sitting = !sitting;
        if (sitting) MobSpawns.play("cat_meow", 0.8f, x, y, z);
        return true;
    }

    /** Unified right-click food hook (used by the game-loop interaction):
     *  returns true when the item was consumed by this animal. */
    public boolean feed(int itemId) {
        switch (type) {
            case HORSE:
                if (itemId == com.mineclone.inventory.Items.APPLE
                        || itemId == com.mineclone.inventory.Items.CARROT
                        || itemId == com.mineclone.inventory.Items.GOLDEN_APPLE) {
                    startLove();
                    return true;
                }
                return false;
            case CAMEL:
                if (itemId == Block.CACTUS) {
                    startLove();
                    MobSpawns.play("camel_eat", 0.9f, x, y, z);
                    return true;
                }
                return false;
            case LLAMA:
                if (itemId == Block.HAY) {
                    startLove();
                    MobSpawns.play("llama_eat", 0.9f, x, y, z);
                    return true;
                }
                return false;
            case CAT:
                if (itemId == com.mineclone.inventory.Items.FISH_COD) {
                    if (!tamed) {
                        tamed = true;
                        MobSpawns.play("cat_eat", 0.9f, x, y, z);
                    } else {
                        startLove();
                    }
                    return true;
                }
                return false;
            case BEE:
                // bees are fed a flower (right-click while holding one)
                if (itemId == Block.FLOWER) {
                    startLove();
                    MobSpawns.play("bee_pollinate", 0.8f, x, y, z);
                    return true;
                }
                return false;
            case DOLPHIN:
                if (itemId == com.mineclone.inventory.Items.FISH_COD) {
                    trustTimer = 30.0;
                    justFedFish = true;
                    MobSpawns.play("dolphin_play", 0.9f, x, y, z);
                    return true;
                }
                return false;
            case AXOLOTL:
                if (itemId == com.mineclone.inventory.Items.FISH_TROPICAL) {
                    startLove();
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    /** Feeding a dolphin marks the moment (game loop plays the splash). */
    public void feedFish() { justFedFish = true; }

    // ---- boss API -----------------------------------------------------------

    public boolean isBoss() { return type == Type.WITHER; }

    public String bossName() { return isBoss() ? "Wither" : type.name(); }

    /** 0..1 health fraction for the boss bar draw. */
    public float bossHealth01() {
        return isBoss() ? (float) Math.max(0, hp) / maxHp(Type.WITHER) : 0f;
    }

    /** True while the spawn ramp keeps the boss invulnerable. */
    public boolean witherInvulnerable() { return witherRamp > 0; }

    /** Dolphin's Grace: any dolphin within 10 blocks of the swimmer. */
    public static boolean dolphinGraceNear(World w, double px, double py, double pz) {
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.type != Type.DOLPHIN) continue;
                double dx = m.x - px, dy = m.y - py, dz = m.z - pz;
                if (dx * dx + dy * dy + dz * dz <= 100.0) return true;
            }
        }
        return false;
    }

    // ---- riding physics ------------------------------------------------------

    /** Simulates the ridden horse/camel for one step (steering, jump charge,
     *  gallop loop, camel dash). Called from update() while riddenByPlayer. */
    private void ridePhysics(World world, double dt) {
        if (Math.abs(rideStrafe) > 0.01f) {
            yaw += rideStrafe * (type == Type.CAMEL ? 1.9f : 2.3f) * (float) dt;
        }
        double maxSpeed = type == Type.CAMEL ? (dashTime > 0 ? 14.0 : 9.0) : 8.5;
        double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
        double wishX = fx * rideForward * maxSpeed;
        double wishZ = fz * rideForward * maxSpeed;

        if (type == Type.CAMEL && rideDash && dashCooldown <= 0 && rideForward > 0) {
            dashTime = 1.1;
            dashCooldown = 6.0;
            justDashed = true;
            MobSpawns.play("camel_dash", 1.0f, x, y, z);
        }

        approachSpeed(wishX, wishZ, 6, dt);
        applyGravity(world, dt, Config.GRAVITY);

        if (type == Type.HORSE) {
            if (rideJump && onGround) {
                jumpCharge = Math.min(1f, jumpCharge + (float) dt * 1.3f);
            } else if (!rideJump && jumpCharge > 0.15f) {
                vy = 4.0 + jumpCharge * 6.0;
                jumpCharge = 0;
                justJumped = true;
                MobSpawns.play("horse_jump", 0.9f, x, y, z);
            } else if (!rideJump) {
                jumpCharge = 0;
            }
            double vyBefore = vy;
            boolean wasGround = onGround;
            moveWithCollisions(world, dt);
            if (onGround && !wasGround && vyBefore < -6.0) {
                justLandedRide = true;
                MobSpawns.play("horse_land", 0.8f, x, y, z);
            }
            double sp = Math.hypot(vx, vz);
            if (sp > 5.5) {
                gallopTimer -= dt;
                if (gallopTimer <= 0) {
                    gallopTimer = 0.95;
                    MobSpawns.play("horse_gallop", 0.7f, x, y, z);
                }
            }
        } else {
            moveWithStepHeight(world, dt, 1.5);
        }

        // walk animation mirrors the normal-update block
        double speed2 = Math.sqrt(vx * vx + vz * vz);
        float amtTarget = (float) Math.min(1.0, speed2 / 2.2);
        limbSwingAmt += (amtTarget - limbSwingAmt) * (float) Math.min(1.0, 10 * dt);
        limbSwing += (float) (speed2 * dt * 2.6);
        limbSwing += dt * 0.4f * limbSwingAmt;
        justSplashed = inWater && prevInWater <= 0.0;
        prevInWater = inWater ? 1.0 : 0.0;
    }

    // ---- camel 1.5-block step (local copy of Entity's auto-step) -------------

    private boolean camelGroundLast = false;

    /** moveWithCollisions variant with a per-call step height (camel 1.5). */
    private void moveWithStepHeight(World w, double dt, double stepHeight) {
        double dx = vx * dt, dz = vz * dt;
        boolean grounded = camelGroundLast;
        onGround = false;
        double preX = x, preZ = z;
        boolean bx = moveAxisBlockedLocally(w, 0, dx);
        boolean bz = moveAxisBlockedLocally(w, 2, dz);
        if ((bx || bz) && grounded) {
            attemptStepUpLocally(w, dx, dz, preX, preZ, stepHeight);
        }
        moveAxis(w, 1, vy * dt);
        camelGroundLast = onGround;
    }

    private boolean moveWithStepHeightDetect(World w, double dt, double stepHeight) {
        double oldVx = vx, oldVz = vz;
        moveWithStepHeight(w, dt, stepHeight);
        return oldVx != vx || oldVz != vz;
    }

    private boolean moveAxisBlockedLocally(World w, int axis, double amount) {
        if (amount == 0) return false;
        double before = axis == 0 ? x : z;
        moveAxis(w, axis, amount);
        double after = axis == 0 ? x : z;
        return Math.abs(before - after) < Math.abs(amount) - 1e-9;
    }

    private void attemptStepUpLocally(World w, double dx, double dz,
                                      double preX, double preZ, double stepHeight) {
        double sx = x, sy = y, sz = z;
        x = preX;
        z = preZ;
        double lifted = 0;
        while (lifted < stepHeight - 1e-9) {
            double inc = Math.min(0.25, stepHeight - lifted);
            y += inc;
            lifted += inc;
            if (collides(w)) { y -= inc; lifted -= inc; break; }
        }
        boolean ok = false;
        if (lifted > 0.2 && !collides(w)) {
            boolean bx2 = moveAxisBlockedLocally(w, 0, dx);
            boolean bz2 = moveAxisBlockedLocally(w, 2, dz);
            double movedSq = (x - preX) * (x - preX) + (z - preZ) * (z - preZ);
            if (!bx2 && !bz2 && movedSq > 1e-8) {
                moveAxis(w, 1, -(lifted + 0.02));
                ok = true;
            }
        }
        if (!ok) {
            x = sx;
            y = sy;
            z = sz;
        }
    }

    // ---- Spawning rules (evaluated by the manager) ---------------------------

    public static boolean zombieOkAt(World w, int x, int y, int z, float skyBrightness) {
        return w.lightLevel(x, y, z, skyBrightness) < 8;
    }

    public static boolean pigOkAt(World w, int x, int y, int z, float skyBrightness) {
        if (w.lightLevel(x, y, z, skyBrightness) < 9) return false;
        int ground = w.getBlock(x, y - 1, z);
        return ground == com.mineclone.world.Block.GRASS;
    }
}
