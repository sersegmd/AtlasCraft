package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.inventory.ItemStack;
import com.mineclone.inventory.Items;
import com.mineclone.player.Player;
import com.mineclone.world.Block;
import com.mineclone.world.World;

import java.util.Random;

/**
 * R3-B: the fishing bobber. Right-click with a FISHING_ROD casts it
 * (bobber_cast); it flies 8-14 blocks, floats on the water surface and
 * waits a random 5-25 s for a bite (shorter while raining x0.8 and with
 * the Luck of the Sea rod enchant, ItemStack.ENCH_LUCK_SEA). When it
 * bites: fish_flop + a 1 s 0.4-block visual dip. Reeling in with a second
 * right-click (bobber_retrieve) pays out the catch:
 *   70% fish  - cod 50 / salmon 30 / tropical 15 / pufferfish 5 (weighted),
 *   15% junk  - stick / leather / string / bone,
 *   15% treasure - iron ingot / gold ingot / diamond / emerald / book /
 *                  coral block (+Luck of the Sea shifts fish -> treasure).
 * The reward spawns as an ItemEntity flying toward the player (fish_swim).
 *
 * The full state machine runs in {@link #update}; ItemBehavior triggers
 * cast/reel and forwards the sounds. {@link #forceBite()} is a test hook
 * (qa/R3B drives a full headless cycle with it).
 */
public final class FishingHook extends Entity {
    public static final double CAST_SPEED = 12.0;
    public static final double BITE_MIN = 5.0, BITE_MAX = 25.0;
    public static final double BITE_WINDOW = 1.6;   // seconds the fish is hooked
    public static final double DESPAWN = 60.0;

    public Player owner;
    public int luckLevel = 0;       // rod's Luck of the Sea level at cast time
    /** Shared RNG (qa seeds it for deterministic loot rolls). */
    public final Random rng = new Random();

    // state: 0 flying, 1 floating, 2 reeling back, 3 dead-pending
    public int state = 0;
    public boolean bitten = false;
    public double biteTimer;        // countdown to the next bite
    public double biteWindowLeft;   // countdown of the current bite window
    public double dipLeft;          // >0 while the bobber is visually dipped
    public double floatPhase = 0;
    private double flyTime = 0;
    private double reelTime = 0;

    public double lastVX, lastVY, lastVZ;
    public double prevX, prevY, prevZ;

    // ---- pending entity-sound queue (consumed by ItemBehavior) --------------
    public String pendingSound = null;
    public float pendingVol = 0.8f;
    public double psX, psY, psZ;

    public FishingHook(double x, double y, double z, double vx, double vy, double vz,
                       Player owner, int luckLevel) {
        this.x = x; this.y = y; this.z = z;
        this.vx = vx; this.vy = vy; this.vz = vz;
        this.lastVX = vx; this.lastVY = vy; this.lastVZ = vz;
        this.owner = owner;
        this.luckLevel = luckLevel;
        width = 0.15;
        height = 0.15;
        rollBiteTimer();
    }

    private void rollBiteTimer() {
        double t = BITE_MIN + rng.nextDouble() * (BITE_MAX - BITE_MIN);
        // Luck of the Sea: each level cuts 12% off the wait
        t *= Math.max(0.4, 1.0 - 0.12 * luckLevel);
        // rain speeds bites up (task spec x0.8)
        com.mineclone.world.Weather wx = com.mineclone.world.Weather.active;
        if (wx != null && wx.raining()) t *= 0.8;
        biteTimer = t;
    }

    /** qa test hook: forces an immediate bite on the next update tick. */
    public void forceBite() {
        biteTimer = 0;
    }

    /** Visual dip offset while a bite ripples the surface (0 .. -0.4). */
    public double dipOffset() {
        return dipLeft > 0 ? -0.4 * Math.min(1.0, dipLeft) : 0;
    }

    public void queueSound(String name, float vol) {
        pendingSound = name;
        pendingVol = vol;
        psX = x; psY = y; psZ = z;
    }

    @Override
    public void update(World world, double dt) {
        age += dt;
        prevX = x; prevY = y; prevZ = z;
        if (age > DESPAWN || owner == null) { dead = true; return; }

        if (state == 0) {
            // ---- cast flight ----------------------------------------------------
            flyTime += dt;
            vy -= Config.GRAVITY * 0.5 * dt;
            double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
            int bx = (int) Math.floor(nx), by = (int) Math.floor(ny), bz = (int) Math.floor(nz);
            int at = world.getBlock(bx, by, bz);
            if (Block.isWater(at)) {
                state = 1;
                x = nx; z = nz;
                y = by + 0.92;                     // float just at the surface
                vx = vy = vz = 0;
            } else if (world.isSolid(bx, by, bz) || flyTime > 3.0) {
                // snagged on land / out of flight budget: fall to the ground
                if (world.isSolid(bx, by, bz)) { vx = 0; vz = 0; }
                x = nx; y = ny; z = nz;
                state = 2;                          // reel-back (empty)
                reelTime = 0;
            } else {
                x = nx; y = ny; z = nz;
            }
            lastVX = vx; lastVY = vy; lastVZ = vz;
            return;
        }

        if (state == 2) {
            // ---- reeling back to the owner --------------------------------------
            reelTime += dt;
            double dx = owner.x - x, dy = (owner.y + 1.0) - y, dz = owner.z - z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d < 1.0 || reelTime > 2.0) {
                dead = true;
                return;
            }
            double sp = 14.0;
            vx = dx / d * sp; vy = dy / d * sp + 2.0; vz = dz / d * sp;
            lastVX = vx; lastVY = vy; lastVZ = vz;
            x += vx * dt; y += vy * dt; z += vz * dt;
            return;
        }

        // ---- floating ------------------------------------------------------------
        floatPhase += dt;
        if (dipLeft > 0) dipLeft -= dt;
        boolean overWater = Block.isWater(world.getBlock(
                (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)));
        if (!overWater) {
            // water dried up / hook dragged out: just sit there until reeled
            y = Math.max(y - 4 * dt, owner.y - 2);
        } else {
            y = Math.floor(y) + 0.92 + dipOffset() + Math.sin(floatPhase * 2.0) * 0.03;
        }
        biteTimer -= dt;
        if (!bitten && biteTimer <= 0) {
            bitten = true;
            biteWindowLeft = BITE_WINDOW;
            dipLeft = 1.0;
            queueSound("fish_flop", 0.9f);
        }
        if (bitten) {
            biteWindowLeft -= dt;
            if (biteWindowLeft <= 0) {
                bitten = false;             // fish got away - wait for the next
                rollBiteTimer();
            }
        }
    }

    /**
     * Resolves a reel-in. Returns the loot as {id, count} (null = nothing),
     * and switches the hook to reel-back. Any reel while FLOATING pays out
     * (during/after the bite); a reel during the cast flight just recalls it.
     * Pure: loot rolls use {@link #rng} (qa-seedable).
     */
    public int[] reel(ItemStack rod) {
        boolean wasFloating = state == 1;
        bitten = false;
        state = 2;
        reelTime = 0;
        if (!wasFloating) return null;
        return rollLoot();
    }

    /** The loot table roll (70% fish / 15% junk / 15% treasure). */
    private int[] rollLoot() {
        double treasureBonus = 0.10 * luckLevel;   // Luck of the Sea shifts up
        double r = rng.nextDouble();
        double fishCut = Math.max(0.30, 0.70 - treasureBonus);
        double treasCut = 0.15 + treasureBonus;
        if (r < fishCut) {
            int f = rng.nextInt(100);
            int id = f < 50 ? Items.FISH_COD
                    : f < 80 ? Items.FISH_SALMON
                    : f < 95 ? Items.FISH_TROPICAL
                    : Items.FISH_PUFFERFISH;
            return new int[] {id, 1};
        } else if (r < fishCut + treasCut) {
            int f = rng.nextInt(100);
            int id = f < 30 ? Items.IRON_INGOT
                    : f < 55 ? Items.GOLD_INGOT
                    : f < 70 ? Items.DIAMOND
                    : f < 85 ? Items.EMERALD
                    : f < 92 ? Items.BOOK
                    : Block.CORAL;              // rare reef treasure
            return new int[] {id, 1};
        }
        int f = rng.nextInt(100);
        int id = f < 40 ? Items.STICK
                : f < 65 ? Items.LEATHER
                : f < 85 ? Items.STRING
                : Items.BONE;
        return new int[] {id, 1};
    }
}
