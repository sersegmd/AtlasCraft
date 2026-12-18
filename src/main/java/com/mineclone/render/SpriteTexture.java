package com.mineclone.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads a standalone PNG (HUD sprite, menu texture, container panel...)
 * from the classpath into its own GL texture with NEAREST filtering, so
 * the pixel art stays sharp at any GUI scale.
 *
 * Cached by resource path: SpriteTexture.get("/assets/gui/heart_full.png")
 * returns the same instance on every call.
 *
 * Also exposes loadPixels() for CPU-side sampling (the cloud pattern uses
 * the vanilla clouds.png as a data source without ever uploading it).
 */
public final class SpriteTexture {
    public final int id;
    public final int width, height;

    private static final Map<String, SpriteTexture> CACHE = new HashMap<>();

    private SpriteTexture(int id, int width, int height) {
        this.id = id;
        this.width = width;
        this.height = height;
    }

    /** Loads (or returns the cached) sprite for a classpath resource. */
    public static SpriteTexture get(String resPath) {
        SpriteTexture t = CACHE.get(resPath);
        if (t != null) return t;
        int[] wh = new int[2];
        ByteBuffer px = loadPixels(resPath, wh);
        if (px == null) return null;

        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, wh[0], wh[1], 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        MemoryUtil.memFree(px);

        t = new SpriteTexture(tex, wh[0], wh[1]);
        CACHE.put(resPath, t);
        return t;
    }

    /**
     * Decodes a classpath PNG into a direct RGBA ByteBuffer (freed by the
     * caller). wh[0]/wh[1] receive the dimensions; null when unreadable.
     * STBImage handles vanilla's palette (P + tRNS), grayscale (L) and
     * luminance-alpha (LA) variants transparently.
     */
    public static ByteBuffer loadPixels(String resPath, int[] wh) {
        try (java.io.InputStream in = SpriteTexture.class.getResourceAsStream(resPath)) {
            if (in == null) {
                System.out.println("[sprite] missing resource " + resPath);
                return null;
            }
            byte[] png = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(png.length);
            buf.put(png).flip();
            int[] w = new int[1], h = new int[1], ch = new int[1];
            ByteBuffer img = STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
            MemoryUtil.memFree(buf);
            if (img == null) {
                System.out.println("[sprite] unreadable " + resPath + ": "
                        + STBImage.stbi_failure_reason());
                return null;
            }
            wh[0] = w[0];
            wh[1] = h[0];
            return img;
        } catch (Exception e) {
            System.out.println("[sprite] load failed " + resPath + ": " + e);
            return null;
        }
    }

    /** Frees every cached texture (called on shutdown). */
    public static void disposeAll() {
        for (SpriteTexture t : CACHE.values()) {
            GL11.glDeleteTextures(t.id);
        }
        CACHE.clear();
    }
}
