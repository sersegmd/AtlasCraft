package com.mineclone.entity;

import com.mineclone.Config;
import com.mineclone.world.World;

/**
 * A ghost of another human player, shown in multiplayer. Used by the host
 * for every connected client and by clients for every other player (host
 * included). Positions are interpolated for smooth movement.
 */
public final class RemotePlayer {
    public final long id;
    public final String name;

    // Latest network state (authoritative snapshot).
    public double netX, netY, netZ, netYaw, netPitch;
    public int hp = Config.PLAYER_MAX_HP;

    // Interpolated render state.
    public double x, y, z, yaw, pitch;
    public boolean hasSnapshot = false;

    // Client-side limb animation (driven by interpolated movement).
    public float limbSwing, limbSwingAmount = 0;
    public float bodyYaw;            // smoothed torso yaw
    public float age;                // seconds alive (idle sway)

    public RemotePlayer(long id, String name) {
        this.id = id;
        this.name = name;
    }

    /** Pushes a fresh snapshot; the target position is stored for lerp. */
    public void feed(double x, double y, double z, double yaw, double pitch) {
        if (!hasSnapshot) {
            this.x = this.netX = x;
            this.y = this.netY = y;
            this.z = this.netZ = z;
            this.yaw = this.netYaw = yaw;
            this.pitch = this.netPitch = pitch;
            hasSnapshot = true;
        }
        this.netX = x; this.netY = y; this.netZ = z;
        this.netYaw = yaw; this.netPitch = pitch;
    }

    /** Moves the render position towards the network position (called per frame). */
    public void interpolate(double dt) {
        if (!hasSnapshot) return;
        double k = Math.min(1.0, 12.0 * dt);
        double dx = (netX - x) * k;
        double dz = (netZ - z) * k;
        x += dx;
        y += (netY - y) * k;
        z += dz;
        yaw = netYaw;
        pitch = netPitch;

        // Approximate limb animation from interpolated movement.
        age += dt;
        double speed = dt > 1e-5 ? Math.sqrt(dx * dx + dz * dz) / dt : 0;
        float target = (float) Math.min(1.1, speed / Config.WALK_SPEED);
        float kk = (float) Math.min(1.0, 10.0 * dt);
        limbSwingAmount += (target - limbSwingAmount) * kk;
        if (limbSwingAmount > 0.05f) {
            limbSwing += (float) (speed * 3.1 * dt);
        }
        // Torso yaw follows the head with the classic slight lag.
        double diff = netYaw - bodyYaw;
        while (diff > Math.PI) diff -= Math.PI * 2;
        while (diff < -Math.PI) diff += Math.PI * 2;
        bodyYaw += diff * Math.min(1.0, 10.0 * dt);
    }

    /** Client-side helper: does this ghost exist inside a solid block? (ignored) */
    public boolean solid() { return false; }

    public double eyeY() { return y + Config.PLAYER_EYE_HEIGHT; }
}
