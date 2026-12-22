package com.mineclone.render;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

/**
 * Draws the baked title-menu panorama: a full-screen quad that samples the
 * six-face cube map along each pixel's camera ray, with the menu's slow
 * yaw rotation. Replaces the live world render at the title once a bake
 * exists - zero chunk streaming, zero world ticking, just one texture fetch.
 */
public final class PanoramaRenderer {
    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec2 aPos;
        out vec2 vNdc;
        void main() {
            vNdc = aPos;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec2 vNdc;
        out vec4 frag;
        uniform samplerCube uCube;
        uniform float uYaw;      // menu camera rotation (radians)
        uniform float uPitch;    // fixed slight look-down (radians)
        uniform float uTanHalf;  // tan(fov/2), square panorama viewport
        void main() {
            // camera-space ray: x right, y up, z backward (-1 through screen)
            vec3 ray = normalize(vec3(vNdc.x * uTanHalf, vNdc.y * uTanHalf, -1.0));
            // pitch (around X) then yaw (around Y) into world space
            vec3 p = vec3(ray.x,
                          ray.y * cos(uPitch) - ray.z * sin(uPitch),
                          ray.y * sin(uPitch) + ray.z * cos(uPitch));
            vec3 dir = vec3(p.x * cos(uYaw) + p.z * sin(uYaw),
                            p.y,
                            -p.x * sin(uYaw) + p.z * cos(uYaw));
            vec3 c = texture(uCube, dir).rgb;
            frag = vec4(c, 1.0);
        }
        """;

    private final Shader shader;
    private int vao = -1, vbo = -1;
    private int uYawLoc = -1, uPitchLoc = -1, uTanLoc = -1;

    public PanoramaRenderer() {
        shader = new Shader(VS, FS);
    }

    /** Renders the cached panorama across the whole framebuffer. */
    public void render(int cubeTex, float yawRad, float pitchRad, float fovRad,
                       int fbw, int fbh) {
        if (cubeTex == 0) return;
        if (vao == -1) buildQuad();
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        shader.use();
        GL20.glUniform1i(shader.loc("uCube"), 0);
        if (uYawLoc < 0) {
            uYawLoc = shader.loc("uYaw");
            uPitchLoc = shader.loc("uPitch");
            uTanLoc = shader.loc("uTanHalf");
        }
        GL20.glUniform1f(uYawLoc, yawRad);
        GL20.glUniform1f(uPitchLoc, pitchRad);
        GL20.glUniform1f(uTanLoc, (float) Math.tan(fovRad / 2.0));
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, cubeTex);
        GL30.glBindVertexArray(vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        GL30.glBindVertexArray(0);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
    }

    private void buildQuad() {
        vao = GL30.glGenVertexArrays();
        vbo = GL15GlGen();
        FloatBuffer quad = BufferUtils.createFloatBuffer(12);
        // two triangles covering the screen in NDC
        quad.put(new float[] {
                -1f, -1f,   1f, -1f,   1f,  1f,
                -1f, -1f,   1f,  1f,  -1f,  1f});
        quad.flip();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, quad, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0);
        GL30.glBindVertexArray(0);
    }

    private static int GL15GlGen() {
        return org.lwjgl.opengl.GL15.glGenBuffers();
    }

    public void dispose() {
        if (vao != -1) GL30.glDeleteVertexArrays(vao);
        if (vbo != -1) GL15.glDeleteBuffers(vbo);
        shader.dispose();
    }
}
