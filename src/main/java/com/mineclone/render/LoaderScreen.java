package com.mineclone.render;

import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.stb.STBEasyFont;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * alpha 0.2.6 boot loading screen: a full-window RED background with the
 * author name "SersegMD" centered in WHITE (plus the game version, the
 * current phase and a small progress bar), shown while the engine bakes
 * its assets - when loading finishes the main menu takes over.
 *
 * Deliberately standalone (own minimal shader + stb_easy_font text, no
 * TextureAtlas / UiRenderer dependency) so it can render BEFORE any heavy
 * game object exists.
 */
public final class LoaderScreen {

    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec2 aPos;
        layout (location = 1) in vec4 aCol;
        uniform mat4 uOrtho;
        out vec4 vCol;
        void main() {
            gl_Position = uOrtho * vec4(aPos, 0.0, 1.0);
            vCol = aCol;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec4 vCol;
        out vec4 frag;
        void main() { frag = vCol; }
        """;

    private final long window;
    private final int prog, vao, vbo, uOrtho;
    private final ByteBuffer fontBuf = MemoryUtil.memAlloc(1 << 20);
    private int fbw = 1280, fbh = 720;

    public LoaderScreen(long window) {
        this.window = window;
        Shader sh = new Shader(VS, FS);
        prog = sh.program;
        uOrtho = GL20.glGetUniformLocation(prog, "uOrtho");
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 24, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, 24, 8);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    /**
     * Renders one loader frame (red fill + centered name + status line +
     * progress bar), swaps buffers and polls events so the window stays
     * responsive while the caller does its heavy work between calls.
     */
    public void show(String status, float progress) {
        int[] w = new int[1], h = new int[1];
        GLFW.glfwGetFramebufferSize(window, w, h);
        if (w[0] > 0 && h[0] > 0) { fbw = w[0]; fbh = h[0]; }

        GL11.glViewport(0, 0, fbw, fbh);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        GL11.glClearColor(0.62f, 0.05f, 0.07f, 1f);   // deep red
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        GL20.glUseProgram(prog);
        Matrix4f m = new Matrix4f().setOrtho2D(0, fbw, fbh, 0);
        GL20.glUniformMatrix4fv(uOrtho, false, m.get(new float[16]));

        drawTextCentered("SersegMD", fbw / 2f, fbh / 2f - 20, 3.4f,
                1f, 1f, 1f, 1f);
        drawTextCentered("AtlasCraft " + com.mineclone.Config.VERSION,
                fbw / 2f, fbh / 2f + 48, 1.3f, 1f, 0.82f, 0.82f, 0.9f);
        drawTextCentered(status == null ? "" : status, fbw / 2f, fbh - 52, 1.0f,
                1f, 0.8f, 0.8f, 0.85f);
        // progress bar
        float bw = fbw * 0.42f;
        float p = Math.min(1f, Math.max(0f, progress));
        quad((fbw - bw) / 2f, fbh - 34, bw, 5, 0, 0, 0, 0.35f);
        quad((fbw - bw) / 2f, fbh - 34, bw * p, 5, 1f, 0.92f, 0.92f, 0.95f);

        GL20.glUseProgram(0);
        GLFW.glfwSwapBuffers(window);
        GLFW.glfwPollEvents();
    }

    /** One colored quad (two triangles) through the loader VAO. */
    private void quad(float x, float y, float w, float h,
                      float r, float g, float b, float a) {
        float[] v = {
                x, y,     r, g, b, a,
                x + w, y, r, g, b, a,
                x + w, y + h, r, g, b, a,
                x, y,     r, g, b, a,
                x + w, y + h, r, g, b, a,
                x, y + h, r, g, b, a };
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, v, GL15.GL_DYNAMIC_DRAW);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL30.glBindVertexArray(0);
    }

    /** stb_easy_font text centered horizontally at (cx, y), scaled. */
    private void drawTextCentered(String s, float cx, float y, float scale,
                                  float r, float g, float b, float a) {
        fontBuf.clear();
        int quads = STBEasyFont.stb_easy_font_print(0, 0, s, null, fontBuf);
        fontBuf.position(0);
        // measure, then emit two triangles per quad (layout: 4 vertices of
        // x,y,z,color per quad, exactly like UiRenderer's fallback path)
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        for (int i = 0; i < quads * 4; i++) {
            float gx = fontBuf.getFloat();
            fontBuf.getFloat();                  // y
            fontBuf.getFloat();                  // z
            fontBuf.getFloat();                  // packed color
            minX = Math.min(minX, gx);
            maxX = Math.max(maxX, gx);
        }
        float w = (maxX - minX) * scale;
        fontBuf.position(0);
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        for (int q = 0; q < quads; q++) {
            float[] p = new float[8];
            for (int i = 0; i < 4; i++) {
                p[i * 2] = (fontBuf.getFloat() - minX) * scale + cx - w / 2f;
                p[i * 2 + 1] = fontBuf.getFloat() * scale + y;
                fontBuf.getFloat();              // z
                fontBuf.getFloat();              // packed color
            }
            int[][] tri = {{0, 1, 2}, {0, 2, 3}};
            for (int[] t : tri) {
                float[] v = new float[t.length * 6];
                int o = 0;
                for (int idx : t) {
                    v[o++] = p[idx * 2];
                    v[o++] = p[idx * 2 + 1];
                    v[o++] = r; v[o++] = g; v[o++] = b; v[o++] = a;
                }
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, v, GL15.GL_DYNAMIC_DRAW);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, t.length);
            }
        }
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL30.glBindVertexArray(0);
    }

    public void close() {
        GL30.glDeleteVertexArrays(vao);
        GL15.glDeleteBuffers(vbo);
        GL20.glDeleteProgram(prog);
        MemoryUtil.memFree(fontBuf);
    }
}
