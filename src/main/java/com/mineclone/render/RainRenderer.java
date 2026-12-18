package com.mineclone.render;

import com.mineclone.Config;
import com.mineclone.world.Block;
import com.mineclone.world.World;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Random;

/**
 * World-space rain: real water drops that fall INSIDE the 3D world around
 * the camera instead of screen-space streaks painted over the HUD.
 *
 * Each drop is a thin vertical streak that:
 *   - falls at storm speed with a light eastward wind push,
 *   - is only spawned where the sky light is open (never inside caves or
 *     under a roof - walk inside a house and the rain stays outside),
 *   - dies against solid ground with a small splash puff, or silently on
 *     entering a water body,
 *   - is billboarded around the Y axis and fades with distance, so the
 *     rain reads as a physical volume, not a texture.
 *
 * All drops live in one dynamic VBO per frame (same streaming pattern as
 * the particle system). Rain density follows weather.wetness, so a storm
 * starts drizzling and builds up, then fades away smoothly.
 */
public final class RainRenderer {
    private static final int MAX = Config.RAIN_MAX_DROPS;

    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec3 aPos;
        layout (location = 1) in vec4 aCol;
        uniform mat4 uPV;
        out vec4 vCol;
        void main() {
            gl_Position = uPV * vec4(aPos, 1.0);
            vCol = aCol;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec4 vCol;
        out vec4 frag;
        void main() { frag = vCol; }
        """;

    private final Shader shader;
    private final int vao;
    private final int vbo;

    // SoA drop store; y < 0 marks an inactive (parked) drop
    private final float[] px = new float[MAX];
    private final float[] py = new float[MAX];
    private final float[] pz = new float[MAX];
    private final Random rng = new Random();

    public RainRenderer() {
        shader = new Shader(VS, FS);
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 28, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, 28, 12);
        GL30.glBindVertexArray(0);
        java.util.Arrays.fill(py, -1f);
    }

    /**
     * Advances the drop simulation.
     *
     * @param fx      particle system used for splash puffs (may be null)
     * @param wetness 0..1 smoothed rain intensity from the weather machine
     */
    public void update(double dt, World world,
                       double camX, double camY, double camZ,
                       float wetness, Particles fx) {
        int active = (int) (MAX * Math.min(1f, wetness * 1.25f));
        double spawnYTop = camY + 12.0 + 6.0;

        for (int i = 0; i < MAX; i++) {
            boolean live = i < active && py[i] >= 0f;
            if (!live) {
                if (i >= active) { py[i] = -1f; continue; }
                trySpawn(i, world, camX, camY, camZ, spawnYTop);
                continue;
            }

            py[i] -= (float) (Config.RAIN_FALL_SPEED * dt);
            px[i] += (float) (Config.RAIN_WIND * dt);

            int bx = (int) Math.floor(px[i]);
            int by = (int) Math.floor(py[i]);
            int bz = (int) Math.floor(pz[i]);

            // hit solid ground: splash (sparingly) and recycle
            if (world.isSolid(bx, by, bz)) {
                if (fx != null && rng.nextInt(6) == 0) {
                    fx.spawnRainSplash(px[i], py[i] + 0.05, pz[i]);
                }
                trySpawn(i, world, camX, camY, camZ, spawnYTop);
                continue;
            }
            // merged into a water body: silent recycle
            if (Block.isWater(world.getBlock(bx, by, bz))) {
                trySpawn(i, world, camX, camY, camZ, spawnYTop);
                continue;
            }
            // fell out of the cylinder below the camera
            if (py[i] < camY - 13 || py[i] < 0) {
                trySpawn(i, world, camX, camY, camZ, spawnYTop);
            }
        }
    }

    /** Respawns drop {@code i} near the camera, only under open sky. */
    private void trySpawn(int i, World world,
                          double camX, double camY, double camZ, double top) {
        for (int attempt = 0; attempt < 3; attempt++) {
            double a = rng.nextDouble() * Math.PI * 2;
            double r = Math.sqrt(rng.nextDouble()) * Config.RAIN_RADIUS;
            double x = camX + Math.cos(a) * r;
            double z = camZ + Math.sin(a) * r;
            double y = Math.min(top, ChunkTop() - 2);
            int bx = (int) Math.floor(x);
            int by = (int) Math.floor(y);
            int bz = (int) Math.floor(z);
            // open sky only: no rain inside caves, houses or under leaves
            if (world.skyLightAt(bx, by, bz) < 12) continue;
            if (world.isSolid(bx, by, bz)) continue;
            px[i] = (float) x;
            py[i] = (float) y;
            pz[i] = (float) z;
            return;
        }
        py[i] = -1f;    // nothing valid around: park the drop
    }

    private static int ChunkTop() {
        return com.mineclone.world.Chunk.HEIGHT;
    }

    // ---- Rendering ----------------------------------------------------------------

    /**
     * Draws every live drop as a thin vertical camera-billboarded streak.
     * Depth-tested (walls occlude rain) but never depth-written.
     */
    public void render(Matrix4f pv, double camX, double camY, double camZ,
                       float yaw, float wetness, float skyBright) {
        if (wetness <= 0.01f) return;
        float rx = (float) Math.cos(yaw), rz = -(float) Math.sin(yaw);
        float halfW = 0.020f;

        FloatBuffer buf = MemoryUtil.memAllocFloat(MAX * 6 * 7);
        int n = 0;
        for (int i = 0; i < MAX; i++) {
            if (py[i] < 0f) continue;
            float dx = px[i] - (float) camX;
            float dy = py[i] - (float) camY;
            float dz = pz[i] - (float) camZ;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > Config.RAIN_RADIUS * 1.8f) continue;
            // farther drops are thinner and dimmer: depth without depth-writes
            float fade = Math.max(0f, 1f - dist / (float) (Config.RAIN_RADIUS * 1.75));
            float a = (0.16f + 0.30f * wetness) * (0.35f + 0.65f * fade);
            if (a <= 0.01f) continue;
            // rain streaks read brightest against dark storm sky, dimmer at night
            float r = 0.62f * (0.45f + 0.55f * skyBright);
            float g = 0.72f * (0.45f + 0.55f * skyBright);
            float b = 0.95f * (0.50f + 0.50f * skyBright);
            float len = 0.38f + 0.10f * fade;
            float wx = px[i], wy = py[i], wz = pz[i];
            float x0 = wx - rx * halfW, z0 = wz - rz * halfW;
            float x1 = wx + rx * halfW, z1 = wz + rz * halfW;
            put(buf, x0, wy, z0, r, g, b, a);
            put(buf, x1, wy, z1, r, g, b, a);
            put(buf, x1, wy + len, z1, r, g, b, a);
            put(buf, x0, wy, z0, r, g, b, a);
            put(buf, x1, wy + len, z1, r, g, b, a);
            put(buf, x0, wy + len, z0, r, g, b, a);
            n += 6;
        }
        if (n == 0) {
            MemoryUtil.memFree(buf);
            return;
        }

        buf.flip();
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);
        shader.use();
        shader.setMat4("uPV", pv);
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, n);
        GL30.glBindVertexArray(0);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        MemoryUtil.memFree(buf);
    }

    private static void put(FloatBuffer b, float x, float y, float z,
                            float r, float g, float bl, float a) {
        b.put(x).put(y).put(z).put(r).put(g).put(bl).put(a);
    }

    public void dispose() {
        GL30.glDeleteVertexArrays(vao);
        GL15.glDeleteBuffers(vbo);
        shader.dispose();
    }
}
