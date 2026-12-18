package com.mineclone.render;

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

import static com.mineclone.render.TextureAtlas.T_MOB_BOGGED_BODY;
import static com.mineclone.render.TextureAtlas.T_MOB_BOGGED_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_BOGGED_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_BOGGED_LIMB;
import static com.mineclone.render.TextureAtlas.T_MOB_BONE;
import static com.mineclone.render.TextureAtlas.T_MOB_CAVESPIDER_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_CAVESPIDER_FUR;
import static com.mineclone.render.TextureAtlas.T_MOB_CAVESPIDER_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_COWCOLD_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_COWCOLD_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_COWCOLD_HIDE;
import static com.mineclone.render.TextureAtlas.T_MOB_COWCOLD_LEG;
import static com.mineclone.render.TextureAtlas.T_MOB_COW_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_COW_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_COW_HIDE;
import static com.mineclone.render.TextureAtlas.T_MOB_COW_LEG;
import static com.mineclone.render.TextureAtlas.T_MOB_DROWNED_ARM;
import static com.mineclone.render.TextureAtlas.T_MOB_DROWNED_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_DROWNED_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_DROWNED_PANTS;
import static com.mineclone.render.TextureAtlas.T_MOB_DROWNED_SHIRT;
import static com.mineclone.render.TextureAtlas.T_MOB_HUSK_ARM;
import static com.mineclone.render.TextureAtlas.T_MOB_HUSK_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_HUSK_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_HUSK_PANTS;
import static com.mineclone.render.TextureAtlas.T_MOB_HUSK_SHIRT;
import static com.mineclone.render.TextureAtlas.T_MOB_MOOSHROOM_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_MOOSHROOM_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_MOOSHROOM_HIDE;
import static com.mineclone.render.TextureAtlas.T_MOB_MOOSHROOM_LEG;
import static com.mineclone.render.TextureAtlas.T_MOB_RIBS;
import static com.mineclone.render.TextureAtlas.T_MOB_SKULL_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_SKULL_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_SPIDER_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_SPIDER_FUR;
import static com.mineclone.render.TextureAtlas.T_MOB_SPIDER_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_STRAY_BODY;
import static com.mineclone.render.TextureAtlas.T_MOB_STRAY_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_STRAY_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_STRAY_LIMB;
import static com.mineclone.render.TextureAtlas.T_MOB_WITHER_BODY;
import static com.mineclone.render.TextureAtlas.T_MOB_WITHER_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_WITHER_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_WITHER_LIMB;
import static com.mineclone.render.TextureAtlas.T_MOB_ZOMBIE_ARM;
import static com.mineclone.render.TextureAtlas.T_MOB_ZOMBIE_FACE;
import static com.mineclone.render.TextureAtlas.T_MOB_ZOMBIE_HEAD;
import static com.mineclone.render.TextureAtlas.T_MOB_ZOMBIE_PANTS;
import static com.mineclone.render.TextureAtlas.T_MOB_ZOMBIE_SHIRT;

/**
 * Textured mob renderer: every mob part is a box whose six faces sample
 * hand-painted tiles from the main atlas (per-face tiles + classic
 * directional shading), so pigs, cows, creepers, zombies... look like the
 * Minecraft mobs (fur, faces, eyes, snouts) instead of flat colored boxes.
 *
 * Transform contract is IDENTICAL to {@link EntityRenderer} (feet origin,
 * yaw rotateY, death roll rotateZ, limbs pivot at the top and hang down,
 * swing rotates around X), so Game.drawMob keeps its proven geometry and
 * only swaps the call - the colors become tile sets.
 *
 * Vertex layout (6 floats / 24 bytes): pos(3), uv(2), shade(1).
 */
public final class MobRenderer {
    private static final int STRIDE = 24;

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
        uniform sampler2D uTex;
        uniform float uBright;
        uniform float uFlash;
        uniform vec3 uFlashColor;
        uniform vec3 uCam;
        uniform vec3 uFogColor;
        uniform float uFogStart;
        uniform float uFogEnd;
        out vec4 frag;
        void main() {
            vec4 t = texture(uTex, vUV);   // atlas UVs are already normalized
            if (t.a < 0.5) discard;
            vec3 c = t.rgb * clamp(vShade * uBright, 0.02, 1.0);
            c = mix(c, uFlashColor, uFlash * 0.7);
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
    private final Map<Long, Mesh> boxes = new HashMap<>();   // key: 6 packed tile ids
    private final Matrix4f model = new Matrix4f();

    /** Whole-entity sideways tilt (death fall-over), like EntityRenderer. */
    private float roll = 0f;
    /** Flash tint for the following draws (red damage / white fuse / fire). */
    private float flashR = 1.0f, flashG = 0.15f, flashB = 0.1f;

    public MobRenderer(TextureAtlas atlas) {
        this.atlas = atlas;
        shader = new Shader(VS, FS);
    }

    public void setRoll(float r) { roll = r; }

    public void setFlashColor(float r, float g, float b) {
        flashR = r; flashG = g; flashB = b;
    }

    // ---- frame setup ------------------------------------------------------------

    public void begin(Matrix4f pv, float camX, float camY, float camZ,
                      float fogR, float fogG, float fogB,
                      float fogStart, float fogEnd) {
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
        shader.use();
        shader.setMat4("uPV", pv);
        shader.set("uCam", camX, camY, camZ);
        shader.set("uFogColor", fogR, fogG, fogB);
        shader.set("uFogStart", fogStart);
        shader.set("uFogEnd", fogEnd);
        bindAtlas();
    }

    private void bindAtlas() {
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas.textureId());
        shader.set("uTex", 0);
    }

    // ---- draw API (drop-in for EntityRenderer.drawBox / drawLimb) ---------------

    /**
     * Draws one textured box. (x,y,z) = entity feet position, (ox,oy,oz) =
     * offset in the entity's LOCAL (yaw-rotated) space to the box CENTER,
     * (sx,sy,sz) = box size in meters. tiles = {top, bottom, +X, -X,
     * front(-Z), back(+Z)} atlas tile ids.
     */
    public void drawBox(Matrix4f pv,
                        double x, double y, double z, float yaw,
                        double ox, double oy, double oz,
                        double sx, double sy, double sz,
                        int[] tiles, float brightness, float flash) {
        model.translation((float) x, (float) y, (float) z)
             .rotateY(yaw)
             .rotateZ(roll)
             .translate((float) ox, (float) oy, (float) oz)
             .scale((float) sx, (float) sy, (float) sz);
        draw(pv, tiles, brightness, flash);
    }

    /**
     * Draws a swinging limb: (ox, pivotY, oz) is the pivot in local space,
     * the box hangs DOWN from the pivot and swings around the local X axis
     * (walk cycle), exactly like EntityRenderer.drawLimb.
     */
    public void drawLimb(Matrix4f pv,
                         double x, double y, double z, float yaw,
                         double ox, double pivotY, double oz,
                         double sx, double sy, double sz,
                         float swing,
                         int[] tiles, float brightness, float flash) {
        model.translation((float) x, (float) y, (float) z)
             .rotateY(yaw)
             .rotateZ(roll)
             .translate((float) ox, (float) pivotY, (float) oz)
             .rotateX(swing)
             .translate(0, -(float) sy / 2f, 0)
             .scale((float) sx, (float) sy, (float) sz);
        draw(pv, tiles, brightness, flash);
    }

    private void draw(Matrix4f pv, int[] tiles, float brightness, float flash) {
        shader.use();
        shader.setMat4("uPV", pv);
        shader.setMat4("uModel", model);
        shader.set("uBright", brightness);
        shader.set("uFlash", flash);
        shader.set("uFlashColor", flashR, flashG, flashB);
        // re-bind the atlas: other renderers share texture unit 0
        bindAtlas();
        Mesh m = meshFor(tiles);
        GL30.glBindVertexArray(m.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, m.verts);
        GL30.glBindVertexArray(0);
    }

    public void end() {
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL30.glBindVertexArray(0);
    }

    // ---- Mob variant tile mapping (26.1 entity sheets) --------------------------
    // The mob system has no variant concept yet; this table lets the
    // integrator reskin any drawn mob: for every box drawn with the BASE
    // mob's tiles, pass each tile through variantTile(variant, tile) and the
    // matching variant skin tile is substituted (unmapped tiles pass through).
    // Variants baked from the vanilla sheets at tiles 330..362 (see
    // scripts/rebake_assets.py): husk, drowned, stray, wither_skeleton,
    // bogged, cave_spider, mooshroom, cold_cow.
    private static final Map<String, Map<Integer, Integer>> VARIANT_TILES = buildVariantTiles();

    private static Map<String, Map<Integer, Integer>> buildVariantTiles() {
        Map<String, Map<Integer, Integer>> m = new HashMap<>();
        // zombie family: {head-side, face, shirt, pants, arm}
        Map<Integer, Integer> husk = new HashMap<>();
        husk.put(T_MOB_ZOMBIE_HEAD, T_MOB_HUSK_HEAD);
        husk.put(T_MOB_ZOMBIE_FACE, T_MOB_HUSK_FACE);
        husk.put(T_MOB_ZOMBIE_SHIRT, T_MOB_HUSK_SHIRT);
        husk.put(T_MOB_ZOMBIE_PANTS, T_MOB_HUSK_PANTS);
        husk.put(T_MOB_ZOMBIE_ARM, T_MOB_HUSK_ARM);
        m.put("husk", husk);
        Map<Integer, Integer> drowned = new HashMap<>();
        drowned.put(T_MOB_ZOMBIE_HEAD, T_MOB_DROWNED_HEAD);
        drowned.put(T_MOB_ZOMBIE_FACE, T_MOB_DROWNED_FACE);
        drowned.put(T_MOB_ZOMBIE_SHIRT, T_MOB_DROWNED_SHIRT);
        drowned.put(T_MOB_ZOMBIE_PANTS, T_MOB_DROWNED_PANTS);
        drowned.put(T_MOB_ZOMBIE_ARM, T_MOB_DROWNED_ARM);
        m.put("drowned", drowned);
        // skeleton family: {bone limb, skull face, head side, ribs}
        Map<Integer, Integer> stray = new HashMap<>();
        stray.put(T_MOB_BONE, T_MOB_STRAY_LIMB);
        stray.put(T_MOB_SKULL_FACE, T_MOB_STRAY_FACE);
        stray.put(T_MOB_SKULL_HEAD, T_MOB_STRAY_HEAD);
        stray.put(T_MOB_RIBS, T_MOB_STRAY_BODY);
        m.put("stray", stray);
        Map<Integer, Integer> wither = new HashMap<>();
        wither.put(T_MOB_BONE, T_MOB_WITHER_LIMB);
        wither.put(T_MOB_SKULL_FACE, T_MOB_WITHER_FACE);
        wither.put(T_MOB_SKULL_HEAD, T_MOB_WITHER_HEAD);
        wither.put(T_MOB_RIBS, T_MOB_WITHER_BODY);
        m.put("wither_skeleton", wither);
        Map<Integer, Integer> bogged = new HashMap<>();
        bogged.put(T_MOB_BONE, T_MOB_BOGGED_LIMB);
        bogged.put(T_MOB_SKULL_FACE, T_MOB_BOGGED_FACE);
        bogged.put(T_MOB_SKULL_HEAD, T_MOB_BOGGED_HEAD);
        bogged.put(T_MOB_RIBS, T_MOB_BOGGED_BODY);
        m.put("bogged", bogged);
        // spider family: {fur, head side, face}
        Map<Integer, Integer> caveSpider = new HashMap<>();
        caveSpider.put(T_MOB_SPIDER_FUR, T_MOB_CAVESPIDER_FUR);
        caveSpider.put(T_MOB_SPIDER_HEAD, T_MOB_CAVESPIDER_HEAD);
        caveSpider.put(T_MOB_SPIDER_FACE, T_MOB_CAVESPIDER_FACE);
        m.put("cave_spider", caveSpider);
        // cow family: {hide, face, head side, leg}
        Map<Integer, Integer> mooshroom = new HashMap<>();
        mooshroom.put(T_MOB_COW_HIDE, T_MOB_MOOSHROOM_HIDE);
        mooshroom.put(T_MOB_COW_FACE, T_MOB_MOOSHROOM_FACE);
        mooshroom.put(T_MOB_COW_HEAD, T_MOB_MOOSHROOM_HEAD);
        mooshroom.put(T_MOB_COW_LEG, T_MOB_MOOSHROOM_LEG);
        m.put("mooshroom", mooshroom);
        Map<Integer, Integer> coldCow = new HashMap<>();
        coldCow.put(T_MOB_COW_HIDE, T_MOB_COWCOLD_HIDE);
        coldCow.put(T_MOB_COW_FACE, T_MOB_COWCOLD_FACE);
        coldCow.put(T_MOB_COW_HEAD, T_MOB_COWCOLD_HEAD);
        coldCow.put(T_MOB_COW_LEG, T_MOB_COWCOLD_LEG);
        m.put("cold_cow", coldCow);
        return m;
    }

    /**
     * Reskins one tile for a named mob variant ("husk", "drowned", "stray",
     * "wither_skeleton", "bogged", "cave_spider", "mooshroom", "cold_cow").
     * Returns the tile unchanged when the variant or tile has no variant
     * skin, so callers can pipe every tile through this safely.
     */
    public static int variantTile(String variant, int faceTile) {
        if (variant == null || faceTile < 0) return faceTile;
        Map<Integer, Integer> table = VARIANT_TILES.get(variant);
        if (table == null) return faceTile;
        return table.getOrDefault(faceTile, faceTile);
    }

    public void dispose() {
        for (Mesh m : boxes.values()) {
            GL30.glDeleteVertexArrays(m.vao);
            GL15.glDeleteBuffers(m.vbo);
        }
        boxes.clear();
        shader.dispose();
    }

    // ---- mesh building ----------------------------------------------------------

    private Mesh meshFor(int[] tiles) {
        long key = 0;
        for (int i = 0; i < 6; i++) key |= (long) ((tiles[i] & 0xFF)) << (i * 8);
        return boxes.computeIfAbsent(key, k -> buildBoxMesh(tiles));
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

    /** Unit cube centered at origin; face order {top, bottom, +X, -X,
     *  front(-Z), back(+Z)} with the SAME corner/uv tables as
     *  ItemRenderer.buildCube (proven upright orientation, CCW outside). */
    private Mesh buildBoxMesh(int[] tiles) {
        int[] t = {tiles[0], tiles[1], tiles[2], tiles[3], tiles[4], tiles[5]};
        float[] shade = {1.0f, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f};
        float s = 0.5f;
        float[][][] faces = {
            {{-s, s, s}, {s, s, s}, {s, s, -s}, {-s, s, -s}},       // top
            {{-s, -s, -s}, {s, -s, -s}, {s, -s, s}, {-s, -s, s}},   // bottom
            {{s, -s, s}, {s, -s, -s}, {s, s, -s}, {s, s, s}},       // +X
            {{-s, -s, -s}, {-s, -s, s}, {-s, s, s}, {-s, s, -s}},   // -X
            {{s, -s, -s}, {-s, -s, -s}, {-s, s, -s}, {s, s, -s}},   // front (-Z)
            {{-s, -s, s}, {s, -s, s}, {s, s, s}, {-s, s, s}},       // back (+Z)
        };
        float[][] uvCorner = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};
        // corner-index -> uvCorner row per face; face 0 (top) flips V so the
        // tile's row-0 edge lands on the box's north edge (z0) exactly like
        // the chunk mesher / ItemRenderer contract (E5 audit fix).
        int[][] uvOrder = {
            {3, 2, 1, 0},   // top:    v = z, row-0 edge at north (z0)
            {0, 1, 2, 3},   // bottom: u = x, v = z
            {0, 1, 2, 3},   // +X
            {0, 1, 2, 3},   // -X
            {0, 1, 2, 3},   // front (-Z)
            {0, 1, 2, 3},   // back (+Z)
        };

        float[] out = new float[6 * 6 * 6];
        int i = 0;
        for (int f = 0; f < 6; f++) {
            int tile = t[f] >= 0 ? t[f] : 0;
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
            for (int[] tr : tri) {
                for (int k : tr) {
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
}
