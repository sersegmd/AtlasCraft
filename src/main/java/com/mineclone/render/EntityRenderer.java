package com.mineclone.render;

import com.mineclone.world.Chunk;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/**
 * Draws entities (mobs, dropped items, remote players) as colored boxes
 * with per-face shading, world-space light sampling and fog. Each entity
 * is a stack of boxes (body + head + legs), each drawn with its own
 * model matrix and color.
 */
public final class EntityRenderer {
    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec3 aPos;
        layout (location = 1) in float aShade;
        uniform mat4 uPV;
        uniform mat4 uModel;
        out float vShade;
        out vec3 vWorld;
        void main() {
            vec4 w = uModel * vec4(aPos, 1.0);
            vWorld = w.xyz;
            gl_Position = uPV * w;
            vShade = aShade;
        }
        """;

    private static final String FS = """
        #version 330 core
        in float vShade;
        in vec3 vWorld;
        uniform vec3 uColor;
        uniform float uBright;
        uniform float uFlash;      // 0..1 damage/fuse flash
        uniform vec3 uFlashColor;  // flash tint (red for damage, white for creeper fuse)
        uniform vec3 uCam;
        uniform vec3 uFogColor;
        uniform float uFogStart;
        uniform float uFogEnd;
        out vec4 frag;
        void main() {
            vec3 c = uColor * (vShade * uBright);
            c = mix(c, uFlashColor, uFlash * 0.7);
            float d = distance(vWorld, uCam);
            float f = clamp((d - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            frag = vec4(mix(c, uFogColor, f), 1.0);
        }
        """;

    private final Shader shader;
    private final int vao;
    private final int vbo;
    private final Matrix4f model = new Matrix4f();

    /** Whole-entity sideways tilt (death fall-over), set per mob before drawing. */
    private float roll = 0f;
    /** Flash tint for the subsequent draw calls (see uFlashColor). */
    private float flashR = 1.0f, flashG = 0.15f, flashB = 0.1f;

    public void setRoll(float r) { roll = r; }

    /** Sets the flash tint for the following draw calls (e.g. white for the creeper fuse). */
    public void setFlashColor(float r, float g, float b) { flashR = r; flashG = g; flashB = b; }

    // Unit cube centered at origin, size 1, per-face shade baked in.
    // Winding contract (matches Chunk.FACE_CORNERS): every face is CCW seen
    // from outside so cross(v1-v0, v2-v0) equals the outward normal and
    // back-face culling can stay enabled.
    // Face order: +Y, -Y, +X, -X, +Z, -Z; shades 1, .5, .6, .6, .8, .8
    private static float[] cubeVerts() {
        float[][][] f = {
            {{-0.5f, 0.5f, -0.5f}, {-0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, -0.5f}},
            {{-0.5f, -0.5f, -0.5f}, {0.5f, -0.5f, -0.5f}, {0.5f, -0.5f, 0.5f}, {-0.5f, -0.5f, 0.5f}},
            {{0.5f, 0.5f, -0.5f}, {0.5f, 0.5f, 0.5f}, {0.5f, -0.5f, 0.5f}, {0.5f, -0.5f, -0.5f}},
            {{-0.5f, -0.5f, -0.5f}, {-0.5f, -0.5f, 0.5f}, {-0.5f, 0.5f, 0.5f}, {-0.5f, 0.5f, -0.5f}},
            {{-0.5f, -0.5f, 0.5f}, {0.5f, -0.5f, 0.5f}, {0.5f, 0.5f, 0.5f}, {-0.5f, 0.5f, 0.5f}},
            {{0.5f, -0.5f, -0.5f}, {-0.5f, -0.5f, -0.5f}, {-0.5f, 0.5f, -0.5f}, {0.5f, 0.5f, -0.5f}},
        };
        float[] shade = {1.0f, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f};
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        float[] out = new float[6 * 6 * 4];
        int i = 0;
        for (int face = 0; face < 6; face++) {
            for (int[] t : tri) {
                for (int idx : t) {
                    out[i++] = f[face][idx][0];
                    out[i++] = f[face][idx][1];
                    out[i++] = f[face][idx][2];
                    out[i++] = shade[face];
                }
            }
        }
        return out;
    }

    public EntityRenderer() {
        shader = new Shader(VS, FS);
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        FloatBuffer buf = MemoryUtil.memAllocFloat(144);
        buf.put(cubeVerts()).flip();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 16, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 1, GL11.GL_FLOAT, false, 16, 12);
        GL30.glBindVertexArray(0);
        MemoryUtil.memFree(buf);
    }

    public void begin(Matrix4f pv, float camX, float camY, float camZ,
                      float fogR, float fogG, float fogB, float fogStart, float fogEnd) {
        // Entity cubes follow the CCW-from-outside winding contract, so
        // back-face culling is safe and hides interior faces.
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
        shader.use();
        shader.setMat4("uPV", pv);
        shader.set("uCam", camX, camY, camZ);
        shader.set("uFogColor", fogR, fogG, fogB);
        shader.set("uFogStart", fogStart);
        shader.set("uFogEnd", fogEnd);
    }

    /**
     * Draws one box. (x,y,z) = world position of the entity origin (feet),
     * (ox,oy,oz) = offset in the entity's LOCAL (yaw-rotated) space from that
     * origin to the center of this box; yaw in radians; brightness 0..1.
     */
    public void drawBox(Matrix4f pv,
                        double x, double y, double z,
                        float yaw,
                        double ox, double oy, double oz,
                        double sx, double sy, double sz,
                        float r, float g, float b,
                        float brightness, float flash) {
        GL30.glBindVertexArray(vao);
        shader.use();   // another renderer (items) may have bound its program
        shader.setMat4("uPV", pv);
        model.translation((float) x, (float) y, (float) z)
             .rotateY(yaw)
             .rotateZ(roll)
             .translate((float) ox, (float) oy, (float) oz)
             .scale((float) sx, (float) sy, (float) sz);
        shader.setMat4("uModel", model);
        shader.set("uColor", r, g, b);
        shader.set("uBright", brightness);
        shader.set("uFlash", flash);
        shader.set("uFlashColor", flashR, flashG, flashB);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    /**
     * Draws a swinging limb (leg / arm). The box hangs from a pivot at the
     * top: (ox, pivotY, oz) is the pivot in the entity's local space, the box
     * of size (sx, sy, sz) extends DOWNWARD from the pivot, and the swing
     * angle rotates around the entity-local X axis (forward/backward walk).
     */
    public void drawLimb(Matrix4f pv,
                         double x, double y, double z,
                         float yaw,
                         double ox, double pivotY, double oz,
                         double sx, double sy, double sz,
                         float swing,
                         float r, float g, float b,
                         float brightness, float flash) {
        GL30.glBindVertexArray(vao);
        shader.use();   // another renderer (items) may have bound its program
        shader.setMat4("uPV", pv);
        model.translation((float) x, (float) y, (float) z)
             .rotateY(yaw)
             .rotateZ(roll)
             .translate((float) ox, (float) pivotY, (float) oz)
             .rotateX(swing)
             .translate(0, -(float) sy / 2f, 0)
             .scale((float) sx, (float) sy, (float) sz);
        shader.setMat4("uModel", model);
        shader.set("uColor", r, g, b);
        shader.set("uBright", brightness);
        shader.set("uFlash", flash);
        shader.set("uFlashColor", flashR, flashG, flashB);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    public void end() {
        GL30.glBindVertexArray(0);
        GL11.glDisable(GL11.GL_CULL_FACE);
    }

    /** QA helper: prints the current GPU values of the named uniforms. */
    public void debugPrintUniforms(String... names) {
        for (String n : names) {
            int l = shader.loc(n);
            float[] v = new float[4];
            org.lwjgl.opengl.GL20.glGetUniformfv(shader.program, l, v);
            System.err.printf("[uniform] %-10s loc=%d = %f %f %f %f%n",
                    n, l, v[0], v[1], v[2], v[3]);
        }
    }

    public void dispose() {
        GL30.glDeleteVertexArrays(vao);
        GL15.glDeleteBuffers(vbo);
        shader.dispose();
    }
}
