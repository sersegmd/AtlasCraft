package com.mineclone.render;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.stb.STBImage;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryStack;

/**
 * Disk cache for the baked title-menu panorama (six cube-map faces saved as
 * PNGs next to the saves). The menu shows this baked scene like a video
 * instead of generating a real world at every launch - the first launch
 * still streams the fixed panorama seed once, bakes the six faces with
 * golden-hour lighting and saves them; every later launch loads the PNGs
 * straight onto a cube-map texture with zero world generation.
 *
 * Face images are stored top-down (PNG order, row 0 = up) exactly as the
 * camera saw them; loading flips back to GL bottom-up rows before upload.
 */
public final class PanoramaStore {
    private PanoramaStore() {}

    public static final String DIR = "panorama";
    private static final String META = DIR + "/meta.txt";

    /** True when a bake for this seed + generator version exists on disk. */
    public static boolean cacheValid(long seed, int genVersion) {
        try {
            java.nio.file.Path p = java.nio.file.Path.of(META);
            if (!java.nio.file.Files.exists(p)) return false;
            long s = Long.MIN_VALUE, g = Long.MIN_VALUE;
            for (String line : java.nio.file.Files.readAllLines(p)) {
                line = line.trim();
                if (line.startsWith("seed=")) s = Long.parseLong(line.substring(5));
                else if (line.startsWith("gen=")) g = Long.parseLong(line.substring(4));
            }
            if (s != seed || g != genVersion) return false;
            for (int i = 0; i < 6; i++) {
                if (!java.nio.file.Files.exists(java.nio.file.Path.of(DIR, "face" + i + ".png"))) {
                    return false;
                }
            }
            return true;
        } catch (Throwable bad) {
            return false;
        }
    }

    /**
     * True when the release JAR ships a pre-baked panorama for this exact
     * seed + generator version ({@code /panorama/v<gen>/<seed>/faceN.png}).
     * The bundled bake lets even the VERY FIRST launch show the ready-made
     * golden-hour scene with zero world generation (user request: the menu
     * must play a prepared scene like a video, never generate a world).
     * The path embeds the generator version, so a future generator bump
     * simply ships its own folder and stale art can never be loaded.
     */
    public static boolean bundledAvailable(int genVersion, long seed) {
        String p = bundledPath(genVersion, seed, 0);
        try (java.io.InputStream in = PanoramaStore.class.getResourceAsStream(p)) {
            return in != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String bundledPath(int genVersion, long seed, int face) {
        return "/panorama/v" + genVersion + "/" + seed + "/face" + face + ".png";
    }

    /**
     * Loads the six cached faces onto a complete GL cube-map texture
     * (mipmapped, linear). Returns the texture id, or 0 when anything is
     * missing/unreadable (caller falls back to the live-stream bake).
     */
    public static int loadCubemap(long seed, int genVersion) {
        if (!cacheValid(seed, genVersion)) return 0;
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, tex);
        try (MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            IntBuffer w = st.mallocInt(1), h = st.mallocInt(1), ch = st.mallocInt(1);
            for (int face = 0; face < 6; face++) {
                String path = DIR + "/face" + face + ".png";
                ByteBuffer img = STBImage.stbi_load(path, w, h, ch, 3);
                if (img == null) {
                    GL11.glDeleteTextures(tex);
                    return 0;
                }
                int size = w.get(0);
                ByteBuffer rows = flipVertically(img, size, size, 3);
                STBImage.stbi_image_free(img);
                uploadFace(tex, face, size, rows);
            }
            finishCubemap(tex);
            return tex;
        } catch (Throwable t) {
            GL11.glDeleteTextures(tex);
            return 0;
        }
    }

    /**
     * Loads the six bundled (classpath) faces onto a complete GL cube map.
     * Returns 0 when the release ships no matching bake - the caller then
     * falls back to the one-time live bake path.
     */
    public static int loadBundledCubemap(int genVersion, long seed) {
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, tex);
        try (MemoryStack st = org.lwjgl.system.MemoryStack.stackPush()) {
            IntBuffer w = st.mallocInt(1), h = st.mallocInt(1), ch = st.mallocInt(1);
            for (int face = 0; face < 6; face++) {
                String path = bundledPath(genVersion, seed, face);
                java.io.InputStream in = PanoramaStore.class.getResourceAsStream(path);
                if (in == null) {
                    GL11.glDeleteTextures(tex);
                    return 0;
                }
                byte[] raw = in.readAllBytes();
                in.close();
                ByteBuffer buf = BufferUtils.createByteBuffer(raw.length);
                buf.put(raw).flip();
                ByteBuffer img = STBImage.stbi_load_from_memory(buf, w, h, ch, 3);
                if (img == null) {
                    GL11.glDeleteTextures(tex);
                    return 0;
                }
                int size = w.get(0);
                ByteBuffer rows = flipVertically(img, size, size, 3);
                STBImage.stbi_image_free(img);
                uploadFace(tex, face, size, rows);
            }
            finishCubemap(tex);
            return tex;
        } catch (Throwable t) {
            GL11.glDeleteTextures(tex);
            return 0;
        }
    }

    /** Uploads one vertically flipped face row buffer to the bound cube map. */
    private static void uploadFace(int tex, int face, int size, ByteBuffer rows) {
        GL11.glTexImage2D(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0,
                GL11.GL_RGB8, size, size, 0, GL11.GL_RGB,
                GL11.GL_UNSIGNED_BYTE, rows);
    }

    /** Sampler state + mipmaps for a fully uploaded cube map. */
    private static void finishCubemap(int tex) {
        GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MIN_FILTER,
                GL11.GL_LINEAR_MIPMAP_LINEAR);
        GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MAG_FILTER,
                GL11.GL_LINEAR);
        GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_S,
                org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP,
                org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_R,
                org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_T,
                org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL30.glGenerateMipmap(GL13.GL_TEXTURE_CUBE_MAP);
    }

    /** Saves six rendered faces (each RGB, bottom-up rows as glReadPixels
     *  returns) into the cache dir with a meta file. Returns true on success. */
    public static boolean saveFaces(long seed, int genVersion, byte[][] faces, int size) {
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Path.of(DIR));
            for (int face = 0; face < 6 && face < faces.length; face++) {
                ByteBuffer topDown = flipVertically(
                        BufferUtils.createByteBuffer(faces[face].length).put(faces[face]).flip(),
                        size, size, 3);
                String path = java.nio.file.Path.of(DIR, "face" + face + ".png")
                        .toAbsolutePath().toString();
                if (!STBImageWrite.stbi_write_png(path, size, size, 3, topDown, size * 3)) {
                    return false;
                }
            }
            java.nio.file.Files.writeString(java.nio.file.Path.of(META),
                    "seed=" + seed + "\ngen=" + genVersion + "\nsize=" + size + "\n");
            return true;
        } catch (Throwable t) {
            System.out.println("[panorama] cache save failed: " + t);
            return false;
        }
    }

    /** Flips a tightly packed RGB(A) image vertically (GL rows are bottom-up,
     *  PNG rows are top-down). */
    private static ByteBuffer flipVertically(ByteBuffer img, int w, int h, int comps) {
        int stride = w * comps;
        ByteBuffer out = BufferUtils.createByteBuffer(w * h * comps);
        for (int y = 0; y < h; y++) {
            int src = (h - 1 - y) * stride;
            for (int i = 0; i < stride; i++) {
                out.put(img.get(src + i));
            }
        }
        out.flip();
        return out;
    }
}
