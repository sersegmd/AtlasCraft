package com.mineclone.entity;

import com.mineclone.render.Particles;
import com.mineclone.world.World;

import java.util.List;

/**
 * R3-A: the wither's skull projectile - a fast straight-flying black-blue
 * ball. Mob hits take {@code damage} plus knockback; the PLAYER hit is
 * resolved by the game loop (mirroring skeleton arrows - see the R3-A
 * patch notes), which applies damage and starts the wither rot effect.
 * Rendered by MobRenderer from the LIVE registry with the real
 * wither/wither.png head region.
 */
public final class WitherSkullEntity extends Entity {
    public static final List<WitherSkullEntity> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    public static final double LIFETIME = 12.0;

    public int damage = 8;
    public double prevX, prevY, prevZ;
    public double lastVX, lastVY, lastVZ;
    private final long ownerNetId;

    private WitherSkullEntity(long ownerNetId, double x, double y, double z,
                              double vx, double vy, double vz, int damage) {
        this.ownerNetId = ownerNetId;
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.prevX = x; this.prevY = y; this.prevZ = z;
        this.damage = damage;
        width = 0.35;
        height = 0.35;
    }

    /** Spawns a wither skull with straight-line velocity. */
    public static WitherSkullEntity spawn(double x, double y, double z,
                                          double vx, double vy, double vz,
                                          int damage) {
        WitherSkullEntity s = new WitherSkullEntity(-1, x, y, z, vx, vy, vz, damage);
        LIVE.add(s);
        return s;
    }

    /** True when this skull came from the given owner (skip self-hits). */
    public boolean ownedBy(Mob m) { return m != null && m.netId == ownerNetId; }

    /** Fixed-step ticker (MobSpawns). */
    public static void updateAll(World world, double dt) {
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                WitherSkullEntity s = LIVE.get(i);
                s.update(world, dt);
                if (s.dead) LIVE.remove(i);
            }
        }
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        if (age > LIFETIME) { dead = true; return; }

        lastVX = vx; lastVY = vy; lastVZ = vz;
        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        if (world.isSolid((int) Math.floor(nx), (int) Math.floor(ny),
                (int) Math.floor(nz))) {
            detonate();
            return;
        }
        x = nx; y = ny; z = nz;

        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.netId == ownerNetId || m.isBoss()) continue;
                double dx = m.x - x;
                double dy = (m.y + m.height * 0.5) - y;
                double dz = m.z - z;
                double r = m.width * 0.6 + 0.3;
                if (dx * dx + dy * dy + dz * dz < r * r) {
                    m.hurt(damage, x - lastVX, z - lastVZ);
                    m.applyKnockback(lastVX, lastVZ, 6.0);
                    detonate();
                    return;
                }
            }
        }
    }

    /** Blue-black burst where the skull ends its flight. */
    private void detonate() {
        dead = true;
        if (Particles.active != null) Particles.active.spawnExplosion(x, y, z);
    }
}
