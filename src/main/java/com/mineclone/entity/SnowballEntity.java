package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.render.Particles;
import com.mineclone.world.World;

import java.util.List;

/**
 * R3-A: the snow golem's snowball - a lightweight ballistic projectile with
 * gravity that deals 1 damage plus a small knockback to the first mob it
 * touches and vanishes on block hits (it never places snow). Ticked from
 * MobSpawns.onWorldTick; rendered by MobRenderer from the LIVE registry
 * using the real atlas snowball sprite tile.
 */
public final class SnowballEntity extends Entity {
    public static final List<SnowballEntity> LIVE =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    public static final double LIFETIME = 8.0;

    public double prevX, prevY, prevZ;
    public double lastVX, lastVY, lastVZ;
    private final long throwerId;

    private SnowballEntity(long throwerId, double x, double y, double z,
                           double vx, double vy, double vz) {
        this.throwerId = throwerId;
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.prevX = x; this.prevY = y; this.prevZ = z;
        width = 0.18;
        height = 0.18;
    }

    /** Spawns a snowball from a thrower mob toward a target mob (lead aim). */
    public static void spawn(Mob thrower, Mob target) {
        double sx = thrower.x, sy = thrower.y + thrower.height * 0.8, sz = thrower.z;
        double tx = target.x, ty = target.y + target.height * 0.5, tz = target.z;
        double dx = tx - sx, dy = ty - sy, dz = tz - sz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 1e-4) return;
        double sp = 13.0;
        // slight ballistic lead so short lobs land on target
        double lift = Math.min(3.5, dist * 0.18);
        LIVE.add(new SnowballEntity(thrower.netId, sx, sy, sz,
                dx / dist * sp, dy / dist * sp + lift * 0.35, dz / dist * sp));
    }

    /** Fixed-step ticker (MobSpawns). */
    public static void updateAll(World world, double dt) {
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                SnowballEntity s = LIVE.get(i);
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
        vy -= Config.GRAVITY * 0.5 * dt;
        double drag = Math.max(0.0, 1.0 - 0.4 * dt);
        vx *= drag; vz *= drag;

        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        if (world.isSolid((int) Math.floor(nx), (int) Math.floor(ny),
                (int) Math.floor(nz))) {
            dead = true;                          // splat: leaves no snow
            if (Particles.active != null) Particles.active.spawnSplash(x, y, z);
            return;
        }
        x = nx; y = ny; z = nz;

        // direct mob hits: 1 damage + knockback (vanilla snowball vs mobs)
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.netId == throwerId) continue;
                double dx = m.x - x;
                double dy = (m.y + m.height * 0.5) - y;
                double dz = m.z - z;
                double r = m.width * 0.6 + 0.2;
                if (dx * dx + dy * dy + dz * dz < r * r) {
                    m.hurt(1, x - lastVX, z - lastVZ);
                    m.applyKnockback(lastVX, lastVZ, 4.0);
                    dead = true;
                    return;
                }
            }
        }
    }
}
