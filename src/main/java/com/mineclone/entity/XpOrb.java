package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.World;

/**
 * A floating experience orb: dropped by mobs and ores, magnetised toward
 * the player and collected like item drops. Rendered as a small glowing
 * green cube that bobs and shrinks as it ages.
 */
public final class XpOrb extends Entity {
    public int value;                 // XP points carried
    public double prevX, prevY, prevZ; // interpolation ghosts for smooth rendering
    private double bobPhase;

    public XpOrb(int value, double x, double y, double z) {
        this.value = Math.max(1, value);
        this.x = x;
        this.y = y;
        this.z = z;
        this.prevX = x;
        this.prevY = y;
        this.prevZ = z;
        this.width = 0.25;
        this.height = 0.25;
        this.bobPhase = (x + z) * 1.7;
        // small random toss so clusters spread out
        this.vx = (Math.sin(bobPhase) * 1.2);
        this.vz = (Math.cos(bobPhase * 0.7) * 1.2);
        this.vy = 2.2;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        bobPhase += dt * 3.0;
        prevX = x; prevY = y; prevZ = z;
        applyGravity(world, dt, Config.GRAVITY * 0.6);
        // gentle drag so the toss settles quickly
        vx *= Math.max(0.0, 1.0 - 4.0 * dt);
        vz *= Math.max(0.0, 1.0 - 4.0 * dt);
        moveWithCollisions(world, dt);
        if (age > 120) dead = true;      // despawn after 2 minutes
    }

    /** Render bob offset (visual only). */
    public float bob(float alpha) {
        return (float) Math.sin(bobPhase) * 0.06f;
    }
}
