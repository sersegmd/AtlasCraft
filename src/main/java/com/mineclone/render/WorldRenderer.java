package com.mineclone.render;

import com.mineclone.Config;
import com.mineclone.world.Chunk;
import com.mineclone.world.World;
import org.joml.FrustumIntersection;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the voxel world: one opaque pass (all non-water geometry) and one
 * blended pass (water, sorted back to front), plus the targeted-block
 * outline. Chunk meshes live in VAOs managed here.
 *
 * Vertex layout (11 floats / 44 bytes): pos(3), uvLocal(2), tileOrigin(2),
 * uvScale(2), skyLight(1), blockLight(1). Greedy-meshed quads carry uvLocal
 * in block units; the fragment shader re-tiles the atlas tile across the
 * quad with fract(), so merged quads are visually identical to the many
 * small quads they replaced. The two light channels are pre-multiplied by
 * face shade + ambient occlusion; the shader combines them with the sky
 * brightness (day factor).
 */
public final class WorldRenderer {
    private static final int STRIDE = 44; // 11 floats
    private static final float TILE_EPS = 0.5f / 16f; // half texel in tile space

    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec3 aPos;
        layout (location = 1) in vec2 aUV;    // block units, fract()-tiled
        layout (location = 2) in vec2 aTile;  // atlas tile origin
        layout (location = 3) in vec2 aScale; // atlas tile size
        layout (location = 4) in float aSky;
        layout (location = 5) in float aBlk;
        uniform mat4 uPV;
        uniform vec3 uOffset;
        out vec2 vUV;
        out vec2 vTile;
        out vec2 vScale;
        out float vSky;
        out float vBlk;
        out vec3 vWorld;
        void main() {
            vec3 w = aPos + uOffset;
            vWorld = w;
            gl_Position = uPV * vec4(w, 1.0);
            vUV = aUV;
            vTile = aTile;
            vScale = aScale;
            vSky = aSky;
            vBlk = aBlk;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec2 vUV;
        in vec2 vTile;
        in vec2 vScale;
        in float vSky;
        in float vBlk;
        in vec3 vWorld;
        uniform sampler2D uAtlas;
        uniform float uSkyBright;
        uniform vec3 uFogColor;
        uniform float uFogStart;
        uniform float uFogEnd;
        uniform vec3 uCam;
        uniform float uUseOverride;
        uniform float uAlpha;
        uniform vec4 uColor;
        uniform vec3 uPointPos;  // held-torch position (world space)
        uniform float uPointOn;  // held-torch contribution 0..1
        uniform float uTime;     // seconds; subtle torch flicker
        out vec4 frag;
        void main() {
            if (uUseOverride > 0.5) {
                frag = uColor;
                return;
            }
            // Re-tile the texture across greedy-meshed quads: repeat the
            // atlas tile per block, clamped to the tile's inner area so
            // neighboring atlas tiles never bleed in.
            vec2 tiled = clamp(fract(vUV), TILE_EPS, 1.0 - TILE_EPS);
            vec4 tex = texture(uAtlas, vTile + tiled * vScale);
            if (tex.a < 0.08) discard;
            float l = max(vSky * uSkyBright, vBlk);
            l = clamp(l, MIN_LIGHT, 1.0);
            // Held-torch dynamic light: a warm-tinted radial falloff centered
            // on the player's eye. Combined PER CHANNEL with the baked light
            // via max() so it can only brighten a fragment; with uPointOn = 0
            // the torch term is zero and the math reduces exactly to the
            // original tex.rgb * l. MIN_LIGHT still floors the baked channel.
            vec3 torchWarm = vec3(1.0, 0.82, 0.55);
            float pd = distance(vWorld, uPointPos);
            float atten = pow(clamp(1.0 - pd / 11.0, 0.0, 1.0), 2.0)
                          * 0.9 * uPointOn
                          * (1.0 + 0.1 * (0.7 * sin(uTime * 9.0)
                                        + 0.3 * sin(uTime * 23.0)));
            vec3 c = tex.rgb * max(vec3(l), torchWarm * atten);
            float d = distance(vWorld, uCam);
            float f = clamp((d - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            frag = vec4(mix(c, uFogColor, f), tex.a * uAlpha);
        }
        """.replace("MIN_LIGHT", String.valueOf(Config.MIN_FACE_LIGHT))
           .replace("TILE_EPS", String.valueOf(TILE_EPS));

    private static final class GpuMesh {
        final int vao;
        final int vbo;
        final int vertices;

        GpuMesh(int vao, int vbo, int vertices) {
            this.vao = vao;
            this.vbo = vbo;
            this.vertices = vertices;
        }
    }

    private final Shader shader;
    private final Map<Long, GpuMesh> opaque = new HashMap<>();
    private final Map<Long, GpuMesh> trans = new HashMap<>();

    // Held-torch dynamic light (set by Game every frame; world space).
    private float torchX, torchY, torchZ, torchOn;
    private final long createdNanos = System.nanoTime();

    // Frame statistics for the F3 debug overlay (spec section 10).
    public int lastFrameVertices = 0;
    public int lastFrameChunks = 0;
    public int totalMeshUploads = 0;

    // Block outline (wireframe) resources
    private int outlineVao;
    private int outlineVbo;
    private long outlineKey = Long.MIN_VALUE;

    // Block-breaking crack decal resources (rebuilt when block/stage changes)
    private GpuMesh crackMesh;              // block-breaking decal (chunk-style)
    private long crackKey = Long.MIN_VALUE;
    private int atlasTextureId;             // bound before the decal pass

    public WorldRenderer() {
        shader = new Shader(VS, FS);
        // Torch uniforms default to off in a fresh GL program; set them
        // explicitly anyway so the state never depends on program history.
        shader.set("uPointOn", 0.0f);
        outlineVao = GL30.glGenVertexArrays();
        outlineVbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(outlineVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, outlineVbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0);
        GL30.glBindVertexArray(0);

    }

    /** Uploads (or replaces) the GPU meshes of a chunk. */
    public void upload(Chunk c) {
        long key = World.key(c.cx, c.cz);
        deleteMesh(key);
        totalMeshUploads++;
        if (c.opaqueCount > 0) {
            opaque.put(key, createMesh(c.opaqueVerts, c.opaqueCount));
        }
        if (c.transCount > 0) {
            trans.put(key, createMesh(c.transVerts, c.transCount));
        }
    }

    private static GpuMesh createMesh(float[] verts, int vertexCount) {
        FloatBuffer buf = MemoryUtil.memAllocFloat(verts.length);
        buf.put(verts).flip();
        int vao = GL30.glGenVertexArrays();
        int vbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, STRIDE, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, STRIDE, 12);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, STRIDE, 20);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 2, GL11.GL_FLOAT, false, STRIDE, 28);
        GL20.glEnableVertexAttribArray(4);
        GL20.glVertexAttribPointer(4, 1, GL11.GL_FLOAT, false, STRIDE, 36);
        GL20.glEnableVertexAttribArray(5);
        GL20.glVertexAttribPointer(5, 1, GL11.GL_FLOAT, false, STRIDE, 40);
        GL30.glBindVertexArray(0);
        MemoryUtil.memFree(buf);
        return new GpuMesh(vao, vbo, vertexCount);
    }

    public void deleteMesh(long key) {
        GpuMesh m = opaque.remove(key);
        if (m != null) destroyMesh(m);
        m = trans.remove(key);
        if (m != null) destroyMesh(m);
    }

    private static void destroyMesh(GpuMesh m) {
        GL30.glDeleteVertexArrays(m.vao);
        GL15.glDeleteBuffers(m.vbo);
    }

    public void deleteAll() {
        for (GpuMesh m : opaque.values()) destroyMesh(m);
        for (GpuMesh m : trans.values()) destroyMesh(m);
        opaque.clear();
        trans.clear();
    }

    private static boolean visible(FrustumIntersection fi, Chunk c) {
        return fi.testAab(c.worldX - 1, -1, c.worldZ - 1,
                c.worldX + Chunk.SIZE + 1, Chunk.HEIGHT + 1, c.worldZ + Chunk.SIZE + 1);
    }

    /** Sets the held-torch light source (world space). on = 0..1; call once
     *  per frame BEFORE render() with the player's eye position and 1 when a
     *  torch is in the selected hotbar slot (PLAY mode only), 0 otherwise. */
    public void setHeldTorch(float x, float y, float z, float on) {
        torchX = x;
        torchY = y;
        torchZ = z;
        torchOn = on;
    }

    public void render(World world, FrustumIntersection fi,
                       org.joml.Matrix4f pv, double camX, double camY, double camZ,
                       float skyBright, float fogR, float fogG, float fogB,
                       float fogStart, float fogEnd, int renderDist) {
        shader.use();
        shader.setMat4("uPV", pv);
        shader.set("uAtlas", 0);
        shader.set("uSkyBright", skyBright);
        shader.set("uFogColor", fogR, fogG, fogB);
        shader.set("uFogStart", fogStart);
        shader.set("uFogEnd", fogEnd);
        shader.set("uCam", (float) camX, (float) camY, (float) camZ);
        shader.set("uUseOverride", 0.0f);
        shader.set("uAlpha", 1.0f);
        // Held-torch uniforms: shared by the opaque AND water passes of this
        // frame (the light must also tint the water surface). Only the time
        // and position are pushed while lit; switching off is a single write.
        if (torchOn > 0.0f) {
            shader.set("uPointPos", torchX, torchY, torchZ);
            shader.set("uPointOn", torchOn);
            shader.set("uTime", (System.nanoTime() - createdNanos) * 1e-9f);
        } else {
            shader.set("uPointOn", 0.0f);
        }
        GL20.glUniform1i(shader.loc("uAtlas"), 0);
        GL13_activate(0);

        int pcx = (int) Math.floor(camX / Chunk.SIZE);
        int pcz = (int) Math.floor(camZ / Chunk.SIZE);
        int r2 = renderDist * renderDist;
        int verts = 0;
        int chunksDrawn = 0;

        // ---- Opaque pass (back-face culling on: chunk meshes follow the
        // CCW-from-outside winding contract, see Chunk.FACE_CORNERS).
        // Freshly streamed chunks fade in smoothly instead of popping. ----
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
        boolean blendWasOn = false;
        for (Map.Entry<Long, GpuMesh> e : opaque.entrySet()) {
            long key = e.getKey();
            int cx = (int) (key >> 32);
            int cz = (int) (long) (key & 0xFFFFFFFFL);
            int dx = cx - pcx, dz = cz - pcz;
            if (dx * dx + dz * dz > r2 + renderDist) continue;
            Chunk c = world.getChunk(cx, cz);
            if (c == null || !visible(fi, c)) continue;
            float alpha = chunkAlpha(c);
            if (alpha < 0.999f) {
                if (!blendWasOn) {
                    GL11.glEnable(GL11.GL_BLEND);
                    GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    blendWasOn = true;
                }
                shader.set("uAlpha", alpha);
            } else if (blendWasOn) {
                GL11.glDisable(GL11.GL_BLEND);
                blendWasOn = false;
                shader.set("uAlpha", 1.0f);
            }
            drawMesh(e.getValue(), c.worldX, 0, c.worldZ);
            verts += e.getValue().vertices;
            chunksDrawn++;
        }
        if (blendWasOn) GL11.glDisable(GL11.GL_BLEND);

        // ---- Blended water pass, far to near (double-sided: the surface
        // must be visible from underneath when swimming) ----
        GL11.glDisable(GL11.GL_CULL_FACE);
        List<Map.Entry<Long, GpuMesh>> water = new ArrayList<>();
        for (Map.Entry<Long, GpuMesh> e : trans.entrySet()) {
            int cx = (int) (e.getKey() >> 32);
            int cz = (int) (long) (e.getKey() & 0xFFFFFFFFL);
            int dx = cx - pcx, dz = cz - pcz;
            if (dx * dx + dz * dz > r2 + renderDist) continue;
            Chunk c = world.getChunk(cx, cz);
            if (c == null || !visible(fi, c)) continue;
            water.add(e);
        }
        if (!water.isEmpty()) {
            water.sort((a, b) -> {
                int da = dist2(a.getKey(), pcx, pcz);
                int db = dist2(b.getKey(), pcx, pcz);
                return Integer.compare(db, da);
            });
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDepthMask(false);
            // Water keeps its blue much farther out than solid terrain: the
            // classic sea still reads as a vivid blue plane at mid distance
            // instead of washing into the pale horizon fog.
            shader.set("uFogStart", fogEnd * 0.82f);
            shader.set("uFogEnd", fogEnd * 1.12f);
            for (Map.Entry<Long, GpuMesh> e : water) {
                int cx = (int) (e.getKey() >> 32);
                int cz = (int) (long) (e.getKey() & 0xFFFFFFFFL);
                Chunk c = world.getChunk(cx, cz);
                shader.set("uAlpha", chunkAlpha(c));
                drawMesh(e.getValue(), c.worldX, 0, c.worldZ);
                verts += e.getValue().vertices;
            }
            shader.set("uAlpha", 1.0f);
            shader.set("uFogStart", fogStart);
            shader.set("uFogEnd", fogEnd);
            GL11.glDepthMask(true);
            GL11.glDisable(GL11.GL_BLEND);
        }

        lastFrameVertices = verts;
        lastFrameChunks = chunksDrawn;
    }

    private static int dist2(long key, int pcx, int pcz) {
        int cx = (int) (key >> 32);
        int cz = (int) (long) (key & 0xFFFFFFFFL);
        int dx = cx - pcx, dz = cz - pcz;
        return dx * dx + dz * dz;
    }

    private void drawMesh(GpuMesh m, float ox, float oy, float oz) {
        GL30.glBindVertexArray(m.vao);
        shader.set("uOffset", ox, oy, oz);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, m.vertices);
    }

    /** Smooth reveal for freshly streamed chunks (diagnostics only).
     *  NOTE: the alpha fade was removed - blending distant chunks at grazing
     *  angles banding badly over open water. Generation now runs 2 rings
     *  beyond the view distance (Config.GEN_MARGIN), so chunks are fully
     *  meshed BEFORE they can appear on screen instead of fading in. */
    private float chunkAlpha(Chunk c) {
        return 1.0f;
    }

    private static void GL13_activate(int unit) {
        org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + unit);
    }

    public void bindAtlasTexture(int textureId) {
        atlasTextureId = textureId;
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
    }

    /** Draws a wireframe cube around the targeted block. */
    public void drawOutline(org.joml.Matrix4f pv, World.Hit hit) {
        long key = ((long) hit.x & 0xFFFFFL) << 42 | ((long) hit.z & 0xFFFFFL) << 21
                | ((long) hit.y & 0x1FFFFFL);
        float[] verts;
        if (key != outlineKey) {
            outlineKey = key;
            verts = outlineVerts(hit);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, outlineVbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, verts, GL15.GL_DYNAMIC_DRAW);
        }
        shader.use();
        shader.setMat4("uPV", pv);
        shader.set("uOffset", 0.0f, 0.0f, 0.0f);
        shader.set("uUseOverride", 1.0f);
        shader.set("uAlpha", 1.0f);
        shader.set("uColor", 0.05f, 0.05f, 0.05f, 0.9f);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(outlineVao);
        GL11.glLineWidth(2.0f);
        GL11.glDrawArrays(GL11.GL_LINES, 0, 24);
        GL11.glDisable(GL11.GL_BLEND);
        shader.set("uUseOverride", 0.0f);
    }

    private static float[] outlineVerts(World.Hit h) {
        float x0 = h.x - 0.004f, y0 = h.y - 0.004f, z0 = h.z - 0.004f;
        float x1 = h.x + 1.004f, y1 = h.y + 1.004f, z1 = h.z + 1.004f;
        float[][] p = {
            {x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1},
            {x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}
        };
        int[][] edges = {
            {0, 1}, {1, 2}, {2, 3}, {3, 0},
            {4, 5}, {5, 6}, {6, 7}, {7, 4},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
        };
        float[] out = new float[24 * 3];
        int i = 0;
        for (int[] e : edges) {
            out[i++] = p[e[0]][0]; out[i++] = p[e[0]][1]; out[i++] = p[e[0]][2];
            out[i++] = p[e[1]][0]; out[i++] = p[e[1]][1]; out[i++] = p[e[1]][2];
        }
        return out;
    }

    /**
     * Draws the block-breaking crack decal: an inflated cube over the
     * targeted block textured with the given crack stage tile. Blended over
     * the world with a slight depth bias so it sits exactly on the faces.
     * tileUV is the atlas rect {u0, v0, du, dv} of the crack stage tile.
     * stage must be passed so the decal is rebuilt whenever the mining
     * progress advances (the mesh would otherwise stay frozen at the first
     * stage seen on that block).
     */
    public void drawCrack(org.joml.Matrix4f pv, int bx, int by, int bz,
                          float[] tileUV, float alpha, int stage) {
        long key = ((long) bx & 0xFFFFFL) << 42 | ((long) bz & 0xFFFFFL) << 21
                | ((long) by & 0x1FFFFFL);
        key ^= ((long) stage & 0x1FL) << 56;   // stage in the key: rebuild on advance
        // Rebuild the decal through the exact same mesh path as chunks
        // (static draw, VAO per mesh, drawn with uOffset like a chunk) so
        // the render state matches the proven world-render pipeline.
        if (key != crackKey) {
            crackKey = key;
            if (crackMesh != null) destroyMesh(crackMesh);
            crackMesh = createMesh(crackVerts(bx, by, bz, tileUV), 36);
        }
        if (crackMesh == null) return;
        shader.use();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlasTextureId);
        shader.setMat4("uPV", pv);
        shader.set("uUseOverride", 0.0f);
        shader.set("uAlpha", 1.0f);
        shader.set("uSkyBright", 1.0f);
        shader.set("uFogColor", 0f, 0f, 0f);
        shader.set("uFogStart", 9999f);
        shader.set("uFogEnd", 10000f);
        shader.set("uCam", 0f, 0f, 0f);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        // The water pass leaves back-face culling disabled; the decal must
        // draw FRONT faces only (they are wound CCW-from-outside like chunk
        // faces). Otherwise, when the camera stands inside the decal cube
        // (mining a block right next to the eye), the near back face would
        // legitimately cover the whole screen with stretched crack lines.
        // The previous code disabled culling here - the exact opposite of
        // what the comment demands - so the inside-out faces were visible.
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
        boolean noDepth = System.getenv("CRACK_NODEPTH") != null;
        if (noDepth) GL11.glDisable(GL11.GL_DEPTH_TEST);
        drawMesh(crackMesh, bx, by, bz);
        if (noDepth) GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        // restore the water-pass state (culling off) so the following
        // entity/UI passes see exactly the GL state they saw before
        GL11.glDisable(GL11.GL_CULL_FACE);
    }

    /** Inflated cube with the crack tile on every face (36 vertices).
     *  Positions are LOCAL to the block origin; drawCrack supplies the
     *  world offset via uOffset, exactly like chunk meshes are drawn.
     *
     *  UVs follow the chunk mesher's orientation contract (world.Chunk
     *  FACE_CORNERS + FACE_TANGENTS + FACE_UV_MIRROR, duplicated here
     *  because those tables are package-private): texture v = 0 at the
     *  face's bottom edge (upright on side faces), texture u runs along
     *  the viewer's screen-right direction (flipped on +X and -Z so the
     *  decal is never mirrored), and u = x, v = z on top/bottom. The old
     *  fixed per-corner table rotated/flipped the decal on four faces;
     *  cracks now read identically on every side of the block. */
    private static float[] crackVerts(int bx, int by, int bz, float[] tileUV) {
        // The inflation must stay well above the effective depth precision
        // of coplanar world geometry at mining distances (headless llvmpipe
        // quantizes aggressively); 0.05 still hugs the block visually.
        final float EPS = 0.05f;
        float x0 = -EPS, y0 = -EPS, z0 = -EPS;
        float x1 = 1 + EPS, y1 = 1 + EPS, z1 = 1 + EPS;
        // Per-face corner positions in the Chunk.FACE_CORNERS winding order.
        float[][][] faces = {
            {{x0, y1, z0}, {x0, y1, z1}, {x1, y1, z1}, {x1, y1, z0}}, // +Y
            {{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}}, // -Y
            {{x1, y1, z0}, {x1, y1, z1}, {x1, y0, z1}, {x1, y0, z0}}, // +X
            {{x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}, {x0, y1, z0}}, // -X
            {{x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}, {x0, y1, z1}}, // +Z
            {{x1, y0, z0}, {x0, y0, z0}, {x0, y1, z0}, {x1, y1, z0}}, // -Z
        };
        // Chunk.FACE_TANGENTS[f] = {u axis, v axis} (0=x, 1=y, 2=z) and
        // Chunk.FACE_UV_MIRROR[f] (u flipped on +X and -Z), matching the
        // greedy quad emission in Chunk.emitGreedyQuad.
        int[][] tangents = {{0, 2}, {0, 2}, {2, 1}, {2, 1}, {0, 1}, {0, 1}};
        boolean[] mirror = {false, false, true, false, false, true};
        float u0 = tileUV[0], v0 = tileUV[1], su = tileUV[2], sv = tileUV[3];
        float[] out = new float[6 * 6 * 11];
        int i = 0;
        for (int f = 0; f < 6; f++) {
            int au = tangents[f][0], av = tangents[f][1];
            int[] tri = {0, 1, 2, 0, 2, 3};
            for (int c : tri) {
                float[] p = faces[f][c];
                // this corner's 0..1 coordinate along the face's uv axes
                float cu = au == 0 ? p[0] : au == 1 ? p[1] : p[2];
                float cv = av == 0 ? p[0] : av == 1 ? p[1] : p[2];
                float uu = mirror[f] ? 1f - cu : cu;
                out[i++] = p[0];
                out[i++] = p[1];
                out[i++] = p[2];
                out[i++] = uu;
                out[i++] = cv;
                out[i++] = u0;
                out[i++] = v0;
                out[i++] = su;
                out[i++] = sv;
                out[i++] = 1;  // sky light: full bright so cracks stay visible
                out[i++] = 1;  // block light
            }
        }
        return out;
    }

    public void dispose() {
        deleteAll();
        if (crackMesh != null) destroyMesh(crackMesh);
        GL30.glDeleteVertexArrays(outlineVao);
        GL15.glDeleteBuffers(outlineVbo);
        shader.dispose();
    }
}
