package com.mineclone.render;

import com.mineclone.world.Block;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Draws item models in 3D with atlas textures:
 *
 *  - full blocks render as textured mini-cubes (all six faces, per-face
 *    tiles, classic directional shading),
 *  - non-block items (tools, bow, arrow, torch...) render as EXTRUDED flat
 *    sprites - a front and a back face plus side walls around the sprite's
 *    opaque silhouette, exactly the classic "flat item" model,
 *
 * all with world fog and per-position brightness. Used for dropped item
 * entities, arrows and the held item in first/third person.
 *
 * Vertex layout (6 floats / 24 bytes): pos(3), uv(2), shade(1).
 */
public final class ItemRenderer {
    private static final int STRIDE = 24;
    private static final float SPRITE_THICKNESS = 0.0625f; // extrusion depth: classic 1/16 of the sprite width

    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec3 aPos;
        layout (location = 1) in vec2 aUV;
        layout (location = 2) in float aShade;
        uniform mat4 uPV;
        uniform mat4 uModel;
        out vec2 vUV;
        out float vShade;
        out vec3 vWorld;
        void main() {
            vec4 w = uModel * vec4(aPos, 1.0);
            vWorld = w.xyz;
            vUV = aUV;
            vShade = aShade;
            gl_Position = uPV * w;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec2 vUV;
        in float vShade;
        in vec3 vWorld;
        uniform sampler2D uAtlas;
        uniform float uBright;
        uniform vec3 uCam;
        uniform vec3 uFogColor;
        uniform float uFogStart;
        uniform float uFogEnd;
        out vec4 frag;
        void main() {
            vec4 t = texture(uAtlas, vUV);
            if (t.a < 0.1) discard;
            vec3 c = t.rgb * clamp(vShade * uBright, 0.03, 1.0);
            float d = distance(vWorld, uCam);
            float f = clamp((d - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            frag = vec4(mix(c, uFogColor, f), 1.0);
        }
        """;

    private static final class Mesh {
        final int vao, vbo, verts;
        Mesh(int vao, int vbo, int verts) { this.vao = vao; this.vbo = vbo; this.verts = verts; }
    }

    private final Shader shader;
    private final TextureAtlas atlas;
    private final Map<Integer, Mesh> cubes = new HashMap<>();    // key: blockId&0xFF
    private final Map<Integer, Mesh> sprites = new HashMap<>();  // key: atlas tile
    private final Matrix4f mvp = new Matrix4f();

    public ItemRenderer(TextureAtlas atlas) {
        this.atlas = atlas;
        shader = new Shader(VS, FS);
    }

    // ---- Public draw API -------------------------------------------------------

    /** Sets up shared frame uniforms. Fog matches the world pass. */
    public void begin(Matrix4f pv, float camX, float camY, float camZ,
                      float fogR, float fogG, float fogB, float fogStart, float fogEnd) {
        shader.use();
        shader.setMat4("uPV", pv);
        shader.set("uCam", camX, camY, camZ);
        shader.set("uFogColor", fogR, fogG, fogB);
        shader.set("uFogStart", fogStart);
        shader.set("uFogEnd", fogEnd);
        shader.set("uAtlas", 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas.textureId());
    }

    /** Same-space pass without fog (first-person hand overlay). */
    public void beginOverlay(Matrix4f projOnly, float bright) {
        shader.use();
        shader.setMat4("uPV", projOnly);
        shader.set("uCam", 0, 0, 0);
        shader.set("uFogColor", 0, 0, 0);
        shader.set("uFogStart", 9999f);
        shader.set("uFogEnd", 10000f);
        shader.set("uBright", bright);
        shader.set("uAtlas", 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas.textureId());
    }

    public void setBright(float bright) {
        shader.use();
        shader.set("uBright", bright);
    }

    /** Draws any inventory id: textured cube for full blocks, extruded
     *  sprite for everything else (items, torches, plants, food).
     *  W1: ids are plain ints (the old unsigned-byte dance is gone). */
    public void drawModel(Matrix4f model, int id, float bright) {
        if (id == 0) return;
        if (Block.by(id).shape == Block.SHAPE_CUBE
                && Block.by(id).texTop >= 0) {
            drawCube(model, id, bright);
        } else {
            // non-cube (items, plants, torch, fluids...): flat sprite icon
            int tile = com.mineclone.inventory.Items.iconTile(id);
            if (tile < 0) return;
            drawSprite(model, tile, bright);
        }
    }

    public void drawCube(Matrix4f model, int blockId, float bright) {
        Mesh m = cubes.computeIfAbsent(blockId, k -> buildCube(blockId));
        draw(m, model, bright, true);
    }

    public void drawSprite(Matrix4f model, int tile, float bright) {
        Mesh m = sprites.computeIfAbsent(tile, t -> buildSprite(t));
        draw(m, model, bright, false);   // double-sided: visible from behind
    }

    // ---- R3-B held-item special cases ----------------------------------------
    //  New-wave items (trident/crossbow/shield/elytra/fishing rod) already get
    //  their baked icons through Items.spriteTile(...) and draw as extruded
    //  sprites via drawModel; drawHeld only tweaks the per-item proportions so
    //  the long trident / wide shield read correctly in the hand. Sprite -1
    //  (procedural-fallback items) degrades gracefully: drawModel skips them.

    /** Per-id held-model scale tweaks (x = along the sprite width). */
    private static float heldScaleX(int id) {
        return switch (id) {
            case com.mineclone.inventory.Items.TRIDENT -> 1.35f;   // long pole
            case com.mineclone.inventory.Items.SHIELD -> 1.5f;     // broad face
            case com.mineclone.inventory.Items.FISHING_ROD -> 1.25f;
            case com.mineclone.inventory.Items.ELYTRA -> 1.4f;
            default -> 1f;
        };
    }

    /**
     * Draws a held item with its R3-B proportion tweaks. Call instead of
     * {@link #drawModel} wherever the PLAYER's held item is rendered
     * (first-person hand / third-person attach point).
     */
    public void drawHeld(Matrix4f model, int id, float bright) {
        if (id == 0) return;
        float sx = heldScaleX(id);
        if (sx != 1f) {
            drawModel(new Matrix4f(model).scale(sx, 1f, 1f), id, bright);
        } else {
            drawModel(model, id, bright);
        }
    }

    private void draw(Mesh m, Matrix4f model, float bright, boolean cull) {
        shader.use();
        shader.set("uBright", bright);
        shader.setMat4("uModel", model);
        // re-bind the atlas: other renderers (Steve skin) share texture unit 0
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas.textureId());
        if (cull) {
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
        } else {
            GL11.glDisable(GL11.GL_CULL_FACE);
        }
        GL30.glBindVertexArray(m.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, m.verts);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL30.glBindVertexArray(0);
    }

    public void end() {
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL30.glBindVertexArray(0);
    }

    public void dispose() {
        for (Mesh m : cubes.values()) destroy(m);
        for (Mesh m : sprites.values()) destroy(m);
        cubes.clear();
        sprites.clear();
        shader.dispose();
    }

    private static void destroy(Mesh m) {
        GL30.glDeleteVertexArrays(m.vao);
        GL15.glDeleteBuffers(m.vbo);
    }

    private static Mesh upload(float[] verts) {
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
        GL20.glVertexAttribPointer(2, 1, GL11.GL_FLOAT, false, STRIDE, 20);
        GL30.glBindVertexArray(0);
        MemoryUtil.memFree(buf);
        return new Mesh(vao, vbo, verts.length / 6);
    }

    // ---- Cube mesh (unit cube centered at origin, per-face tiles) ---------------

    private Mesh buildCube(int blockId) {
        Block b = Block.by(blockId);
        int[] tiles = { b.texTop, b.texBottom, b.texEast, b.texWest, b.texNorth, b.texSouth };
        float[] shade = {1.0f, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f};
        // Corner contract matches CharacterRenderer (cube centered, CCW outside).
        float s = 0.5f;
        float[][][] faces = {
            {{-s, s, s}, {s, s, s}, {s, s, -s}, {-s, s, -s}},       // top
            {{-s, -s, -s}, {s, -s, -s}, {s, -s, s}, {-s, -s, s}},   // bottom
            {{s, -s, s}, {s, -s, -s}, {s, s, -s}, {s, s, s}},       // +X
            {{-s, -s, -s}, {-s, -s, s}, {-s, s, s}, {-s, s, -s}},   // -X
            {{s, -s, -s}, {-s, -s, -s}, {-s, s, -s}, {s, s, -s}},   // front (-Z)
            {{-s, -s, s}, {s, -s, s}, {s, s, s}, {-s, s, s}},       // back (+Z)
        };
        // UV per corner in the shader's tile space (u right, v UP like the
        // chunk mesher: v = 1 at the top of the tile).
        //
        // TOP-FACE V CONTRACT (must match world.Chunk FACE_CORNERS[0] +
        // FACE_TANGENTS[0], audited by the --selftest orientation probe):
        // the atlas stores each tile with v = tile bottom edge at v0, so
        // uvLocal v = z means the tile's row-0 edge lands on the block's
        // NORTH edge (z0) and the tile's last row on the SOUTH edge (z1) -
        // the same mapping the world mesher uses for every top face. The
        // old assignment had north = tile top, flipping directional top
        // textures (grass cap, farmland rows) relative to the world.
        float[][] uvCorner = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};
        // corner-index -> uvCorner row per face; face 0 (top) flips V to
        // keep the tile's row-0 edge at z0 exactly like the chunk mesher.
        int[][] uvOrder = {
            {3, 2, 1, 0},   // top:    v = z, row-0 edge at north (z0)
            {0, 1, 2, 3},   // bottom: u = x, v = z
            {0, 1, 2, 3},   // +X:     u = 1-z (unmirrored), v = y
            {0, 1, 2, 3},   // -X:     u = z, v = y
            {0, 1, 2, 3},   // front (-Z): u = 1-x, v = y
            {0, 1, 2, 3},   // back (+Z):  u = x, v = y
        };

        float[] out = new float[6 * 6 * 6];
        int i = 0;
        for (int f = 0; f < 6; f++) {
            int tile = tiles[f] >= 0 ? tiles[f] : 0;
            float[] r = atlas.uv(tile);
            float u0 = r[0], v0 = r[1], du = r[2], dv = r[3];
            float e = du / 64f;   // quarter-texel inset (tile-local!) vs bleeding
            float[][] uv = {
                {u0 + e,          v0 + e},
                {u0 + du - e,     v0 + e},
                {u0 + du - e,     v0 + dv - e},
                {u0 + e,          v0 + dv - e},
            };
            int[] ord = uvOrder[f];
            int[][] tri = {{0, 1, 2}, {0, 2, 3}};
            for (int[] t : tri) {
                for (int k : t) {
                    out[i++] = faces[f][k][0];
                    out[i++] = faces[f][k][1];
                    out[i++] = faces[f][k][2];
                    out[i++] = uv[ord[k]][0];
                    out[i++] = uv[ord[k]][1];
                    out[i++] = shade[f];
                }
            }
        }
        return upload(out);
    }

    // ---- Extruded sprite mesh ----------------------------------------------------
    // Front/back quads cover the whole tile (alpha-tested); side walls are
    // emitted only around the opaque silhouette so the edges read solid.

    private Mesh buildSprite(int tile) {
        float[] r = atlas.uv(tile);
        float u0 = r[0], v0 = r[1], du = r[2], dv = r[3];
        float d = SPRITE_THICKNESS;
        float z0 = -d / 2f, z1 = d / 2f;
        float e = du / 64f;   // quarter-texel inset (tile-local!) vs bleeding

        java.util.List<float[]> tris = new java.util.ArrayList<>();

        // front face (+Z): u right, v up (matches block-face convention)
        float[][] front = {
                {0f, 0f, z1, u0 + e,      v0 + e,      1.0f},
                {1f, 0f, z1, u0 + du - e, v0 + e,      1.0f},
                {1f, 1f, z1, u0 + du - e, v0 + dv - e, 1.0f},
                {0f, 1f, z1, u0 + e,      v0 + dv - e, 1.0f}};
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tri) {
            for (int k : t) tris.add(front[k]);
        }

        // back face (-Z), mirrored so the sprite reads correctly from behind
        float[][] back = {
                {1f, 0f, z0, u0 + e,      v0 + e,      0.8f},
                {0f, 0f, z0, u0 + du - e, v0 + e,      0.8f},
                {0f, 1f, z0, u0 + du - e, v0 + dv - e, 0.8f},
                {1f, 1f, z0, u0 + e,      v0 + dv - e, 0.8f}};
        for (int[] t : tri) {
            for (int k : t) tris.add(back[k]);
        }

        // side walls around the opaque silhouette (per-pixel boundary quads)
        int pxW = 16;
        float pw = du / 16f, ph = dv / 16f;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                if (alpha(tile, x, y) < 64) continue;
                float xa = x / 16f, xb = (x + 1) / 16f;
                float ya = y / 16f, yb = (y + 1) / 16f;
                float ua = u0 + x * pw, ub = ua + pw;
                float va = v0 + y * ph, vb = va + ph;
                boolean leftT  = x == 0        || alpha(tile, x - 1, y) < 64;
                boolean rightT = x == pxW - 1  || alpha(tile, x + 1, y) < 64;
                boolean downT  = y == 0        || alpha(tile, x, y - 1) < 64;
                boolean upT    = y == 15       || alpha(tile, x, y + 1) < 64;
                float sh = 0.55f;
                if (leftT)  addWall(tris, xa, ya, xa, yb, va, vb, ua, ua, sh);   // -X side
                if (rightT) addWall(tris, xb, yb, xb, ya, va, vb, ub, ub, sh);   // +X side
                if (downT)  addWall(tris, xb, ya, xa, ya, va, va, ua, ub, sh);   // -Y side
                if (upT)    addWall(tris, xa, yb, xb, yb, vb, vb, ua, ub, sh);   // +Y side
            }
        }

        float[] out = new float[tris.size() * 6];
        int i = 0;
        for (float[] v : tris) {
            out[i++] = v[0]; out[i++] = v[1]; out[i++] = v[2];
            out[i++] = v[3]; out[i++] = v[4]; out[i++] = v[5];
        }
        return upload(out);
    }

    /** One vertical wall between the front (zB) and back (zA) planes. */
    private static void addWall(java.util.List<float[]> tris,
                                float x0, float y0, float x1, float y1,
                                float v0, float v1, float ua, float ub, float shade) {
        float zA = -SPRITE_THICKNESS / 2f, zB = SPRITE_THICKNESS / 2f;
        float[][] c = {
            {x0, y0, zB, ua, v0, shade},
            {x1, y1, zB, ub, v1, shade},
            {x1, y1, zA, ub, v1, shade},
            {x0, y0, zA, ua, v0, shade},
        };
        int[][] t = {{0, 1, 2}, {0, 2, 3}};
        for (int[] q : t) {
            for (int k : q) tris.add(c[k]);
        }
    }

    private int alpha(int tile, int px, int py) {
        return atlas.pixelAt(tile, px, py)[3];
    }
}
