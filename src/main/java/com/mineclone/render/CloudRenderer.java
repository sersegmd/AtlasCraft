package com.mineclone.render;

import com.mineclone.util.Noise;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/**
 * Classic flat cloud layer: big soft white quads drifting slowly east at a
 * fixed altitude, generated from seeded noise around the camera every frame
 * (one streaming VBO draw, like the particle system).
 *
 * The pattern lives in "cloud space" and the whole layer slides +X with the
 * day time, so clouds drift across the sky exactly like the original. Cells
 * far from the camera fade out instead of popping. Rendered double-sided,
 * depth-tested (mountains occlude clouds) with no depth writes.
 */
public final class CloudRenderer {
    /** Cloud altitude (above the highest peaks, below the old build limit). */
    public static final float CLOUD_Y = 252f;
    /** Size of one cloud cell in meters (a chunky blocky cloud). */
    private static final float CELL = 12f;
    /** Radius of the generated cell ring around the camera. */
    private static final int RADIUS = 22;
    /** How fast the layer drifts east (m/s) - a slow, calm crawl. */
    private static final float DRIFT = 0.9f;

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
    private final Noise noise;

    /** Vanilla clouds.png decoded to RGBA pixels (or null: noise fallback). */
    private final int[] cloudPx;
    private static final int CLOUD_SIZE = 256;

    public CloudRenderer(long worldSeed) {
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
        noise = new Noise(worldSeed ^ 0xC10D57L);
        // sample the vanilla cloud pattern into a compact 1-bit table
        int[] wh = new int[2];
        java.nio.ByteBuffer px = SpriteTexture.loadPixels("/textures/clouds.png", wh);
        if (px != null && wh[0] > 0 && wh[1] > 0) {
            int[] out = new int[wh[0] * wh[1]];
            for (int i = 0; i < out.length; i++) {
                out[i] = px.get(i * 4 + 3) & 0xFF;   // alpha channel = cloud
            }
            cloudPx = out;
            cloudW = wh[0];
            cloudH = wh[1];
            System.out.println("[clouds] vanilla cloud pattern " + wh[0] + "x" + wh[1]);
        } else {
            cloudPx = null;
            cloudW = cloudH = 0;
        }
    }

    private int cloudW, cloudH;

    /** True when a cloud cell exists, vanilla pattern (1 px per cell). */
    private boolean cloudAt(int cx, int cz, float cover) {
        if (cloudPx != null) {
            int px = Math.floorMod(cx, cloudW);
            int pz = Math.floorMod(cz, cloudH);
            return cloudPx[pz * cloudW + px] > 100;
        }
        double n = noise.perlin2(cx * 0.28, cz * 0.28)
                 + 0.5 * noise.perlin2(cx * 0.61, cz * 0.61);
        return n >= cover;
    }

    /**
     * Draws the layer around the camera. skyBright drives the cloud
     * brightness (dimmed at night), dayTime drives the eastward drift.
     *
     * When rainWetness rises, a second LOW dark storm deck fades in well
     * below the normal layer (rain clouds gather close over the world),
     * denser and drifting faster than the calm white layer.
     */
    public void render(Matrix4f pv, double camX, double camZ,
                       float skyBright, double dayTime, float rainWetness) {
        float wet = Math.min(1f, rainWetness);

        FloatBuffer buf = MemoryUtil.memAllocFloat(
                (2 * RADIUS + 45) * (2 * RADIUS + 45) * 2 * 6 * 7);
        int quads = 0;

        // ---- normal high layer (drifts east, dims with rain) --------------
        float drift = (float) (dayTime * DRIFT);
        quads += emitLayer(buf, quads, camX, camZ, drift, CLOUD_Y,
                CELL, 0.32f, 0.80f, skyBright, RADIUS,
                1f - 0.35f * wet, 1f - 0.38f * wet, 1f - 0.30f * wet);

        // ---- low storm deck (only while raining, much darker + faster) ----
        if (wet > 0.02f) {
            float stormDrift = (float) (dayTime * DRIFT * 2.4f);
            float cover = -0.10f;                       // near-total overcast
            float dim = 0.30f + 0.14f * skyBright;      // dark grey deck
            float alpha = Math.min(0.88f, wet * 1.15f);
            // a wider ring than the calm layer: the deck should seal the
            // horizon like a real overcast instead of leaving a blue hole
            quads += emitLayer(buf, quads, camX, camZ, stormDrift,
                    CLOUD_Y - 76f, CELL * 1.6f, cover, alpha, skyBright, RADIUS + 22,
                    dim, dim * 1.03f, dim * 1.12f);
        }

        if (quads == 0) {
            MemoryUtil.memFree(buf);
            return;
        }

        buf.flip();
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);   // seen from below and above
        shader.use();
        shader.setMat4("uPV", pv);
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, quads * 6);
        GL30.glBindVertexArray(0);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        MemoryUtil.memFree(buf);
    }

    /**
     * Emits one cloud layer into the shared streaming buffer.
     * Returns the number of quads written.
     */
    private int emitLayer(FloatBuffer buf, int quadsBefore,
                          double camX, double camZ, float drift, float y,
                          float cell, float cover, float alpha, float skyBright,
                          int radius, float rMul, float gMul, float bMul) {
        int ccx = (int) Math.floor((camX + drift) / cell);
        int ccz = (int) Math.floor(camZ / cell);

        float base = 0.22f + 0.78f * skyBright;
        float r = base * rMul;
        float g = base * gMul;
        float b = base * bMul;
        int quads = 0;

        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                int cx = ccx + dx, cz = ccz + dz;
                // vanilla cloud pattern: clouds.png sampled 1 px per cell
                // (tiling 256 px), falling back to the seeded noise look
                if (!cloudAt(cx, cz, cover)) continue;
                // world-space quad (cloud space slides east)
                float x0 = cx * cell - drift;
                float z0 = cz * cell;
                float x1 = x0 + cell;
                float z1 = z0 + cell;
                // distance fade so the layer edge never pops
                float wx = (x0 + x1) * 0.5f - (float) camX;
                float wz = z0 + cell * 0.5f - (float) camZ;
                float dist = (float) Math.sqrt(wx * wx + wz * wz);
                float fadeMax = (radius - 3) * cell;
                float a = alpha * (dist < fadeMax ? 1f
                        : Math.max(0f, 1f - (dist - fadeMax) / (3f * cell)));
                if (a <= 0.01f) continue;
                int vi = quadsBefore + quads;
                if ((vi + 1) * 42 > buf.capacity()) return quads;
                // two triangles (top face; double-sided rendering shows it from below)
                put(buf, x0, y, z0, r, g, b, a);
                put(buf, x0, y, z1, r, g, b, a);
                put(buf, x1, y, z1, r, g, b, a);
                put(buf, x0, y, z0, r, g, b, a);
                put(buf, x1, y, z1, r, g, b, a);
                put(buf, x1, y, z0, r, g, b, a);
                quads++;
            }
        }
        return quads;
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
