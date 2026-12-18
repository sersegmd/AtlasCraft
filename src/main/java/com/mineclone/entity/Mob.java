package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.AStar;
import com.mineclone.world.Block;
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
 */
public final class Mob extends Entity {
    public enum Type { PIG, ZOMBIE, SHEEP, CREEPER, COW, CHICKEN, SKELETON, SPIDER, WOLF, VILLAGER }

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
    private double lastHurtDx = 1, lastHurtDz = 0;

    // ---- Interpolation ghosts used by networked clients (render smoothing).
    public double prevX, prevY, prevZ;

    // ---- Breeding, babies, taming, new-mob behaviour -------------------------
    public boolean baby = false;        // rendered half-size, grows up
    public double growTimer = 0;        // seconds until a baby becomes adult
    public int loveTicks = 0;           // >0 while in love mode (hearts)
    public int breedCooldown = 0;       // seconds before breeding again
    public boolean tamed = false;       // wolves only
    public boolean justFired = false;   // skeleton loosed an arrow this tick
    public boolean justPounced = false; // spider pounced this tick
    public final double[] aim = new double[3]; // skeleton aim point
    public Mob angerTarget = null;      // what a tamed wolf is attacking
    private double shootTimer = 0;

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
        };
    }

    /** True for mobs that attack the player. */
    public static boolean isHostile(Type t) {
        return t == Type.ZOMBIE || t == Type.CREEPER || t == Type.SKELETON || t == Type.SPIDER;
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
        };
        this.yaw = RNG.nextFloat() * (float) Math.PI * 2;
        this.prevYaw = yaw;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        if (hurtTime > 0) hurtTime -= dt;
        if (attackCooldown > 0) attackCooldown -= dt;
        if (fleeTimer > 0) fleeTimer -= dt;
        if (breedCooldown > 0) breedCooldown--;
        if (loveTicks > 0) loveTicks--;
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

        double speed;
        double wishX = 0, wishZ = 0;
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

        if (wishX == 0 && wishZ == 0) {
            // ---- wander / flee ----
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
                    default -> 1.7;
                };
            }
            if (moving) {
                wishX = fx * speed;
                wishZ = fz * speed;
            }
        }

        approachSpeed(wishX, wishZ, wishX != 0 ? 8 : 6, dt);
        applyGravity(world, dt, Config.GRAVITY);
        // chickens flutter: they never fall fast
        if (type == Type.CHICKEN && !inWater && vy < -2.0) vy = -2.0;
        boolean collidedXZ = moveWithCollisionsDetect(world, dt);

        // step/jump over one-block obstacles: full jump strength so the
        // apex (v^2/2g = 1.335 blocks) clears a 1-block ledge or pit rim,
        // yet stays under 1.5 - taller walls remain impossible, exactly
        // like the player's own jump rule
        if (collidedXZ && onGround) {
            vy = Config.JUMP_VELOCITY;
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
        byte feet = world.getBlock((int) Math.floor(x), (int) Math.floor(y + 0.2), (int) Math.floor(z));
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
        if (!baby && breedCooldown <= 0) loveTicks = 30 * 20;   // ~30 s of hearts
    }

    public boolean inLove() { return loveTicks > 0; }

    public void makeBaby() {
        baby = true;
        growTimer = 120;
        loveTicks = 0;
        breedCooldown = 60;
    }

    public void hurt(int damage, double fromX, double fromZ) {
        if (dying) return;                       // already falling over
        hp -= damage;
        hurtTime = 0.35f;
        justHurt = true;
        boolean flees = type == Type.PIG || type == Type.SHEEP || type == Type.COW
                || type == Type.CHICKEN || type == Type.VILLAGER
                || (type == Type.WOLF && !tamed);
        fleeTimer = flees ? 3.0 : 0;
        lastHurtDx = x - fromX;
        lastHurtDz = z - fromZ;
        if (hp <= 0) {
            hp = 0;
            dying = true;                        // fall over first, purge after
            deathTimer = DEATH_SECONDS;
            fuse = 0;                            // a killed creeper never explodes
            justDied = true;
        }
    }

    /** How bright the mob's position is right now (0..15). */
    public int lightLevelAt(World w, float skyBrightness) {
        return w.lightLevel((int) Math.floor(x), (int) Math.floor(y + height * 0.5),
                (int) Math.floor(z), skyBrightness);
    }

    // ---- Spawning rules (evaluated by the manager) ---------------------------

    public static boolean zombieOkAt(World w, int x, int y, int z, float skyBrightness) {
        return w.lightLevel(x, y, z, skyBrightness) < 8;
    }

    public static boolean pigOkAt(World w, int x, int y, int z, float skyBrightness) {
        if (w.lightLevel(x, y, z, skyBrightness) < 9) return false;
        byte ground = w.getBlock(x, y - 1, z);
        return ground == com.mineclone.world.Block.GRASS;
    }
}
