package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.World;

import java.util.List;

/**
 * R3-A: the pillager's ranged shot - plain arrow ballistic physics without
 * ArrowEntity's Game-owned tick loop (ArrowEntity is R3-B owned; this is a
 * self-contained copy with its own LIVE registry ticked by MobSpawns).
 * Deals its damage to the first mob it touches; the player hit is resolved
 * by the game loop exactly like skeleton arrows (see the R3-A patch notes).
 */
public final class PillagerBolt extends Entity {
    public static final List<PillagerBolt> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    public static final double LIFETIME = 15.0;
    public static final double STUCK_TIME = 4.0;

    public boolean stuck = false;
    public double stuckTimer = 0;
    public int damage = 3;
    public double lastVX, lastVY, lastVZ;
    public double prevX, prevY, prevZ;
    private final long ownerNetId;

    private PillagerBolt(long ownerNetId, double x, double y, double z,
                         double vx, double vy, double vz, int damage) {
        this.ownerNetId = ownerNetId;
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.prevX = x; this.prevY = y; this.prevZ = z;
        this.damage = damage;
        width = 0.1;
        height = 0.1;
    }

    /** Spawns a bolt with the given ballistic velocity. */
    public static PillagerBolt spawn(double x, double y, double z,
                                     double vx, double vy, double vz, int damage) {
        PillagerBolt b = new PillagerBolt(-1, x, y, z, vx, vy, vz, damage);
        LIVE.add(b);
        return b;
    }

    /** True when this bolt was fired by the given mob (skip self-hits). */
    public boolean ownedBy(Mob m) { return m != null && m.netId == ownerNetId; }

    /** Fixed-step ticker (MobSpawns). */
    public static void updateAll(World world, double dt) {
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                PillagerBolt b = LIVE.get(i);
                b.update(world, dt);
                if (b.dead) LIVE.remove(i);
            }
        }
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
        vy -= Config.GRAVITY * 0.55 * dt;
        double drag = Math.max(0.0, 1.0 - 0.6 * dt);
        vx *= drag; vz *= drag;
        if (vy < -Config.TERMINAL_VELOCITY) vy = -Config.TERMINAL_VELOCITY;

        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        if (world.isSolid((int) Math.floor(nx), (int) Math.floor(ny),
                (int) Math.floor(nz))) {
            stuck = true;
            stuckTimer = STUCK_TIME;
            vx = vy = vz = 0;
            return;
        }
        x = nx; y = ny; z = nz;

        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.netId == ownerNetId
                        || m.type == Mob.Type.PILLAGER) continue;
                double dx = m.x - x;
                double dy = (m.y + m.height * 0.5) - y;
                double dz = m.z - z;
                double r = m.width * 0.6 + 0.25;
                if (dx * dx + dy * dy + dz * dz < r * r) {
                    m.hurt(damage, x - lastVX, z - lastVZ);
                    m.applyKnockback(lastVX, lastVZ, Config.ATTACK_KNOCKBACK * 0.5);
                    dead = true;
                    return;
                }
            }
        }
    }
}
