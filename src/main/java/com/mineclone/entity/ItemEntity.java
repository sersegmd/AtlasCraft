package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.Block;
import com.mineclone.world.World;

/**
 * A dropped item: a small spinning cube of a block with gravity and
 * collision that the player vacuum-collects when close enough.
 */
public final class ItemEntity extends Entity {
    public int blockId;   // W1: was byte
    public int count;
    public double spin;          // visual rotation angle
    public double pickupDelay;
    // previous sim state for render-time interpolation
    public double prevX, prevY, prevZ, prevSpin;

    public ItemEntity(int blockId, int count, double x, double y, double z) {
        this.blockId = blockId;
        this.count = count;
        this.x = x;
        this.y = y;
        this.z = z;
        width = 0.25;
        height = 0.25;
        this.vx = (Math.random() - 0.5) * 2.4;
        this.vy = 3.2;
        this.vz = (Math.random() - 0.5) * 2.4;
        this.pickupDelay = Config.ITEM_PICKUP_DELAY;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z; prevSpin = spin;
        spin += dt * 2.2;
        if (hurtTime > 0) hurtTime -= dt;
        if (age > Config.ITEM_LIFETIME) { dead = true; return; }
        if (pickupDelay > 0) pickupDelay -= dt;

        applyGravity(world, dt, Config.GRAVITY * 0.7);
        // ground friction so items come to rest
        double fr = onGround ? Math.max(0.0, 1.0 - 8.0 * dt) : 1.0;
        vx *= fr; vz *= fr;
        moveWithCollisions(world, dt);
    }

    /** Whether this stack can merge into the given block/count pair. */
    public boolean canMergeInto(int intoCount) {
        return count + intoCount <= Config.MAX_STACK;
    }

    public static ItemEntity fromBreak(int blockId, double x, double y, double z) {
        int drop = Block.dropOf(blockId);
        if (drop == Block.AIR) return null;
        return new ItemEntity(drop, 1, x, y, z);
    }
}
