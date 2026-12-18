package com.mineclone.minigame;

import com.mineclone.input.Input;
import com.mineclone.render.TextureAtlas;
import com.mineclone.render.UiRenderer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.stb.STBImageWrite;

import java.nio.ByteBuffer;

/**
 * Standalone QA harness for MineOS (agent smoke test, not part of the game).
 *
 * Opens a plain GLFW window, renders the MineOS desktop (or one app chosen
 * by command line index) fullscreen for ~60 frames and saves a single PNG
 * screenshot. Run headlessly under Xvfb:
 *
 *   java -cp out com.mineclone.minigame.QaMain /tmp/shot.png [appId]
 *
 * appId: 0 Minecraft 2D, 1 Snake, 2 Pong, 3 2048, 4 Notepad,
 *        5 Minesweeper, 6 Breakout (omit for the bare desktop).
 */
public final class QaMain {
    private QaMain() {}

    public static void main(String[] args) {
        String outPath = args.length > 0 ? args[0] : "/tmp/mineos_qa.png";
        int app = args.length > 1 ? Integer.parseInt(args[1]) : -1;
        int maxFrames = args.length > 2 ? Integer.parseInt(args[2]) : 60;

        GLFWErrorCallback.createPrint(System.err).set();
        if (!GLFW.glfwInit()) throw new IllegalStateException("no GLFW");

        GLFW.glfwDefaultWindowHints();
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_TRUE);
        GLFW.glfwWindowHint(GLFW.GLFW_RESIZABLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        long window = GLFW.glfwCreateWindow(1280, 720, "AtlasOS QA", MemoryUtil.NULL, MemoryUtil.NULL);
        if (window == MemoryUtil.NULL) throw new IllegalStateException("no window");
        GLFW.glfwMakeContextCurrent(window);
        GLFW.glfwSwapInterval(1);
        GL.createCapabilities();

        TextureAtlas atlas = new TextureAtlas();
        UiRenderer ui = new UiRenderer(atlas);

        MineOS os = new MineOS(0x51D5EEDL);
        os.sfx = (name, vol) -> { };                       // silent QA run
        os.clock = () -> "12:00";
        if (app >= 0) os.qaOpen(app);

        Input input = new Input();
        int frames = 0;
        double last = GLFW.glfwGetTime();
        while (!GLFW.glfwWindowShouldClose(window) && frames < maxFrames) {
            double now = GLFW.glfwGetTime();
            float dt = (float) Math.min(0.1, now - last);
            last = now;

            GLFW.glfwPollEvents();
            int fbw = 1280, fbh = 720, scale = 3;
            int gw = fbw / scale, gh = fbh / scale;
            ui.begin(fbw, fbh, scale);
            ui.quad(0, 0, gw, gh, 0, 0, 0, 1);
            ui.flush();

            // fake mouse in the middle of the screen (GUI units)
            mouse[0] = gw / 2.0;
            mouse[1] = gh / 2.0;
            os.handleInput(input, mouse);
            os.update(dt);
            os.render(ui, atlas, 0, 0, gw, gh);

            ui.flush();
            ui.flushTex();
            ui.end();
            GLFW.glfwSwapBuffers(window);
            frames++;
        }
        captureScreenshot(window, outPath);
        System.out.println("QaMain wrote " + outPath + " after " + frames + " frames");

        input.free();
        ui.dispose();
        GLFW.glfwDestroyWindow(window);
        GLFW.glfwTerminate();
        GLFW.glfwSetErrorCallback(null).free();
    }

    private static final double[] mouse = new double[2];

    /** Same technique as Main.captureScreenshot: glReadPixels + stb PNG. */
    private static void captureScreenshot(long window, String path) {
        var wBuf = MemoryUtil.memAllocInt(1);
        var hBuf = MemoryUtil.memAllocInt(1);
        GLFW.glfwGetFramebufferSize(window, wBuf, hBuf);
        int w = wBuf.get(0), h = hBuf.get(0);
        MemoryUtil.memFree(wBuf);
        MemoryUtil.memFree(hBuf);

        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        ByteBuffer px = MemoryUtil.memAlloc(w * h * 4);
        GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);

        ByteBuffer flipped = MemoryUtil.memAlloc(w * h * 4);
        int rowLen = w * 4;
        for (int row = 0; row < h; row++) {
            int src = (h - 1 - row) * rowLen;
            int dst = row * rowLen;
            for (int i = 0; i < rowLen; i++) {
                flipped.put(dst + i, px.get(src + i));
            }
        }
        MemoryUtil.memFree(px);

        boolean ok = STBImageWrite.stbi_write_png(path, w, h, 4, flipped, rowLen);
        MemoryUtil.memFree(flipped);
        if (!ok) System.out.println("WARNING: PNG write failed: " + path);
    }
}
