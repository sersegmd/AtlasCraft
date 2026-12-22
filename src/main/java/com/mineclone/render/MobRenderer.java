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

import com.mineclone.entity.Boat;
import com.mineclone.entity.Minecart;
import com.mineclone.entity.Mob;
import com.mineclone.entity.PillagerBolt;
import com.mineclone.entity.SnowballEntity;
import com.mineclone.entity.WitherSkullEntity;
import com.mineclone.world.MobSpawns;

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
import static com.mineclone.render.TextureAtlas.T_MOB_CREEPER;
import static com.mineclone.render.TextureAtlas.T_MOB_CREEPER_FACE;
import static com.mineclone.render.TextureAtlas.T_MINECART;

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
    private final Map<BoxKey, Mesh> boxes = new HashMap<>();   // key: exact 6-tile set
    private final Matrix4f model = new Matrix4f();

    /** Whole-entity sideways tilt (death fall-over), like EntityRenderer. */
    private float roll = 0f;
    /** Flash tint for the following draws (red damage / white fuse / fire). */
    private float flashR = 1.0f, flashG = 0.15f, flashB = 0.1f;

    // ---- frame state (26.2: minecarts + charged-creeper glow) -----------------
    /** Camera/projection captured by begin() so this renderer can draw its
     *  own extra passes (minecarts) in end(), where Game has no call site. */
    private final Matrix4f framePv = new Matrix4f();
    private boolean frameValid = false;
    /** Brightest mob brightness seen this frame - rough local ambient used
     *  for entities Game never passes a light sample for (minecarts). */
    private float frameBright = 0f;
    /** Camera position captured by begin() (the MOB_PROBE QA scene anchors
     *  its ring of test mobs around the camera). */
    private float frameCamX, frameCamY, frameCamZ;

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
        framePv.set(pv);
        frameValid = true;
        frameBright = 0f;
        frameCamX = camX;
        frameCamY = camY;
        frameCamZ = camZ;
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
        if (brightness > frameBright) frameBright = brightness;
        // 26.2: the creeper BODY box (all six faces the creeper skin tile)
        // is the anchor for the charged-creeper aura outline - a blue shell
        // drawn with front-face culling so only the silhouette ring shows.
        if (tiles[0] == T_MOB_CREEPER && tiles[4] == T_MOB_CREEPER
                && tiles[5] == T_MOB_CREEPER) {
            drawChargedCreeperAura(pv, x, y, z, yaw);
        }
    }

    /**
     * Draws the charged-creeper blue glow outline around the mob at
     * (x, y, z) when a CHARGED creeper is standing there. The aura is a
     * slightly oversized box rendered with FRONT-face culling, so its inner
     * back faces only appear around the mob's silhouette (an outline, not a
     * solid shell), tinted electric blue via the flash uniform. Game.java's
     * drawMob has no charged branch, so the renderer resolves charged-ness
     * itself from the mob registry by position.
     */
    private void drawChargedCreeperAura(Matrix4f pv, double x, double y, double z, float yaw) {
        Mob charged = null;
        Mob.pruneLive();
        java.util.List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.type != Mob.Type.CREEPER || !m.isCharged()) continue;
                if (Math.abs(m.x - x) < 0.35 && Math.abs(m.z - z) < 0.35
                        && Math.abs(m.y - y) < 1.0) {
                    charged = m;
                    break;
                }
            }
        }
        if (charged == null) return;
        // blue shell around the whole creeper (feet 0 .. head 1.7)
        float savR = flashR, savG = flashG, savB = flashB;
        flashR = 0.25f; flashG = 0.55f; flashB = 1.0f;
        GL11.glCullFace(GL11.GL_FRONT);
        model.translation((float) x, (float) y, (float) z)
             .rotateY(yaw)
             .translate(0, 0.9f, 0)
             .scale(0.78f, 1.95f, 0.6f);
        draw(pv, new int[] {T_MOB_CREEPER, T_MOB_CREEPER, T_MOB_CREEPER,
                T_MOB_CREEPER, T_MOB_CREEPER, T_MOB_CREEPER}, 1f, 1f);
        GL11.glCullFace(GL11.GL_BACK);
        flashR = savR; flashG = savG; flashB = savB;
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
        if (brightness > frameBright) frameBright = brightness;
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
        drawMinecarts();       // 26.2: Game has no cart draw call - drawn here
        drawBoats();           // R3-A: boats ticked by MobSpawns, drawn here
        drawProjectiles();     // R3-A: snowballs / wither skulls / pillager bolts
        drawLeadLines();       // R3-A: lead rope segments (LEAD item)
        drawProbeScene();      // 26.x QA: MOB_PROBE=1 ring of pose-test mobs
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL30.glBindVertexArray(0);
        frameValid = false;
    }

    /**
     * Draws every live minecart (Game keeps its cart list private and never
     * renders it, so this renderer draws them from the cart registry in the
     * end-of-frame pass): dark cart box textured with the T_MINECART tile
     * plus two dark wheel pairs, facing along the cart's travel direction.
     */
    private void drawMinecarts() {
        if (!frameValid) return;
        java.util.List<Minecart> live = Minecart.LIVE;
        if (live.isEmpty()) return;
        float bright = Math.max(0.35f, Math.min(1f, frameBright > 0 ? frameBright : 0.85f));
        int[] cartTiles = {T_MINECART, T_MINECART, T_MINECART,
                T_MINECART, T_MINECART, T_MINECART};
        Sheet chestSheet = sheet("/assets/mc26/entity/chest/normal.png");
        int[] furnaceTiles = {TextureAtlas.T_FURNACE_SIDE, TextureAtlas.T_FURNACE_SIDE,
                TextureAtlas.T_FURNACE_SIDE, TextureAtlas.T_FURNACE_SIDE,
                TextureAtlas.T_FURNACE_FRONT, TextureAtlas.T_FURNACE_SIDE};
        synchronized (live) {
            for (Minecart c : live) {
                if (c.dead) continue;
                float yaw = c.renderYaw();
                // body: open-topped box, feet at the cart position
                drawBox(framePv, c.x, c.y, c.z, yaw,
                        0, 0.30, 0, 0.94, 0.40, 0.62, cartTiles, bright, 0);
                // floor plate (slightly darker: lower shade via brightness)
                drawBox(framePv, c.x, c.y, c.z, yaw,
                        0, 0.11, 0, 0.86, 0.08, 0.54, cartTiles, bright * 0.6f, 0);
                // two wheel pairs, dark, at the four bottom corners
                for (int sxs = -1; sxs <= 1; sxs += 2) {
                    for (int szs = -1; szs <= 1; szs += 2) {
                        drawBox(framePv, c.x, c.y, c.z, yaw,
                                sxs * 0.33, 0.09, szs * 0.24,
                                0.09, 0.18, 0.09, cartTiles, bright * 0.45f, 0);
                    }
                }
                // R3-A variant overlays: chest crate (real chest sheet) or
                // furnace block (real atlas tiles) riding in the cart
                if (c.variant == 1) {
                    float[] rect = {8f / 64f, 8f / 64f, 24f / 64f, 24f / 64f};
                    drawSheetBox(framePv, chestSheet, sixOf(rect), c.x, c.y, c.z, yaw,
                            0, 0.74, 0, 0.62, 0.5, 0.6, bright, 0);
                } else if (c.variant == 2) {
                    drawBox(framePv, c.x, c.y, c.z, yaw,
                            0, 0.72, 0, 0.6, 0.46, 0.58, furnaceTiles, bright, 0);
                }
            }
        }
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

    // ========================================================================
    // ---- R3-A: real-vanilla-sheet rendering --------------------------------
    // ========================================================================
    //  Every appended mob / boat / projectile samples a REAL vanilla entity
    //  PNG (STB-loaded from resources/assets/mc26/entity/...) through the
    //  classic box-UV layout: for a part of pixel size (W,H,D) at offset
    //  (u,v) the six faces sample the standard wrap map. Parts are box
    //  approximations of the vanilla models with vanilla proportions, so a
    //  horse reads as a horse, a pillager as an illager, etc.

    /** A loaded vanilla entity sheet (GL texture + pixel dims). */
    public static final class Sheet {
        public final SpriteTexture tex;
        public final int w, h;
        Sheet(SpriteTexture tex) {
            this.tex = tex;
            this.w = tex.width;
            this.h = tex.height;
        }
    }

    private static final Map<String, Sheet> SHEETS = new HashMap<>();

    /** Loads (and caches) a vanilla entity sheet; null when missing. */
    public static Sheet sheet(String resPath) {
        Sheet s = SHEETS.get(resPath);
        if (s != null) return s;
        SpriteTexture tex = SpriteTexture.get(resPath);
        if (tex == null) return null;
        s = new Sheet(tex);
        SHEETS.put(resPath, s);
        return s;
    }

    /**
     * Vanilla box-UV map: pixel rect set {top, bottom, +X, -X, front(-Z),
     * back(+Z)} for a part of pixel size (pw, ph, pd) at sheet offset
     * (u, v). Rects are clamped to the sheet bounds.
     */
    public static float[][] vanillaUV(Sheet sh, int u, int v, int pw, int ph, int pd) {
        float W = sh.w, H = sh.h;
        int[][] px = {
                {u + pd, v, pw, pd},             // top
                {u + pd + pw, v, pw, pd},        // bottom
                {u + pd + pw, v + pd, pd, ph},   // +X
                {u, v + pd, pd, ph},             // -X
                {u + pd, v + pd, pw, ph},        // front (-Z): the face
                {u + pd + pw + pd, v + pd, pw, ph}, // back (+Z)
        };
        float[][] out = new float[6][4];
        for (int i = 0; i < 6; i++) {
            int x0 = Math.max(0, Math.min(px[i][0], sh.w - 1));
            int y0 = Math.max(0, Math.min(px[i][1], sh.h - 1));
            int x1 = Math.max(x0 + 1, Math.min(px[i][0] + px[i][2], sh.w));
            int y1 = Math.max(y0 + 1, Math.min(px[i][1] + px[i][3], sh.h));
            out[i][0] = x0 / W;
            out[i][1] = y0 / H;
            out[i][2] = x1 / W;
            out[i][3] = y1 / H;
        }
        return out;
    }

    /** Convenience: the same rect for all six faces (whole-texture samplers). */
    private static float[][] sixOf(float[] rect) {
        float[][] out = new float[6][4];
        for (int i = 0; i < 6; i++) out[i] = rect;
        return out;
    }

    /** Map with a single rect for the whole sheet (0,0)-(w,h). */
    private static float[][] wholeSheet(Sheet sh) {
        return sixOf(new float[] {0f, 0f, 1f, 1f});
    }

    private final Map<String, Mesh> sheetMeshes = new HashMap<>();

    /** Draws one box textured with explicit per-face rects of a sheet. */
    public void drawSheetBox(Matrix4f pv, Sheet sh, float[][] rects,
                             double x, double y, double z, float yaw,
                             double ox, double oy, double oz,
                             double sx, double sy, double sz,
                             float brightness, float flash) {
        if (sh == null) return;
        model.translation((float) x, (float) y, (float) z)
                .rotateY(yaw)
                .rotateZ(roll)
                .translate((float) ox, (float) oy, (float) oz)
                .scale((float) sx, (float) sy, (float) sz);
        drawSheet(pv, sh, rects, brightness, flash);
        if (brightness > frameBright) frameBright = brightness;
    }

    /** Limb variant: pivots at (ox, oy, oz) and swings around the local X
     *  axis (legs/arms), mirroring {@link #drawLimb}. */
    public void drawSheetBox(Matrix4f pv, Sheet sh, float[][] rects,
                             double x, double y, double z, float yaw,
                             double ox, double pivotY, double oz,
                             double sx, double sy, double sz,
                             float swing, float brightness, float flash) {
        if (sh == null) return;
        model.translation((float) x, (float) y, (float) z)
                .rotateY(yaw)
                .rotateZ(roll)
                .translate((float) ox, (float) pivotY, (float) oz)
                .rotateX(swing)
                .translate(0, -(float) sy / 2f, 0)
                .scale((float) sx, (float) sy, (float) sz);
        drawSheet(pv, sh, rects, brightness, flash);
        if (brightness > frameBright) frameBright = brightness;
    }

    // ---- Head-look helpers (26.x polish) ------------------------------------

    /**
     * Head box: like the centered {@link #drawSheetBox} but the box hangs
     * off a NECK pivot that applies the mob's head-look first (rotateY
     * headYaw, then rotateX headPitch at the pivot) - mirroring how
     * drawLimb applies the walk swing at its pivot. (px,py,pz) is the pivot
     * in entity-local space; (cx,cy,cz) is the box CENTER relative to that
     * pivot, so snouts / beaks / ears that share the pivot ride the head.
     */
    public void drawSheetHead(Matrix4f pv, Sheet sh, float[][] rects,
                              double x, double y, double z, float yaw,
                              double px, double py, double pz,
                              double cx, double cy, double cz,
                              double sx, double sy, double sz,
                              float headYawOff, float headPitch,
                              float brightness, float flash) {
        if (sh == null) return;
        model.translation((float) x, (float) y, (float) z)
                .rotateY(yaw)
                .rotateZ(roll)
                .translate((float) px, (float) py, (float) pz)
                .rotateY(headYawOff)
                .rotateX(headPitch)
                .translate((float) cx, (float) cy, (float) cz)
                .scale((float) sx, (float) sy, (float) sz);
        drawSheet(pv, sh, rects, brightness, flash);
        if (brightness > frameBright) frameBright = brightness;
    }

    /**
     * Legacy-atlas twin of {@link #drawSheetHead} for Game.drawMob's
     * procedural fallback path (used only when a vanilla sheet is missing):
     * same pivot + head-look transform, per-face atlas tiles instead of
     * sheet rects.
     */
    public void drawHeadBox(Matrix4f pv,
                            double x, double y, double z, float yaw,
                            double px, double py, double pz,
                            double cx, double cy, double cz,
                            double sx, double sy, double sz,
                            float headYawOff, float headPitch,
                            int[] tiles, float brightness, float flash) {
        model.translation((float) x, (float) y, (float) z)
                .rotateY(yaw)
                .rotateZ(roll)
                .translate((float) px, (float) py, (float) pz)
                .rotateY(headYawOff)
                .rotateX(headPitch)
                .translate((float) cx, (float) cy, (float) cz)
                .scale((float) sx, (float) sy, (float) sz);
        draw(pv, tiles, brightness, flash);
        if (brightness > frameBright) frameBright = brightness;
    }

    /**
     * Tail variant: box pivoted at its root and swaying around the local
     * Y axis (side-to-side wag) - the classic cat tail sweep. (px,py,pz)
     * is the root pivot in entity-local space, (cx,cy,cz) the box CENTER
     * relative to that pivot, so a backward-extending tail keeps its rest
     * pose at sway = 0 and only the tip sweeps.
     */
    private void drawSheetTail(Matrix4f pv, Sheet sh, float[][] rects,
                               double x, double y, double z, float yaw,
                               double px, double py, double pz,
                               double cx, double cy, double cz,
                               double sx, double sy, double sz,
                               float swayY, float brightness, float flash) {
        model.translation((float) x, (float) y, (float) z)
                .rotateY(yaw)
                .rotateZ(roll)
                .translate((float) px, (float) py, (float) pz)
                .rotateY(swayY)
                .translate((float) cx, (float) cy, (float) cz)
                .scale((float) sx, (float) sy, (float) sz);
        drawSheet(pv, sh, rects, brightness, flash);
        if (brightness > frameBright) frameBright = brightness;
    }

    /**
     * QA debug override: MOB_HEAD_POSE="yawDeg,pitchDeg" forces every mob
     * head into one fixed pose so screenshots can verify the head pivots
     * without waiting for the AI (unset = the real per-mob pose).
     */
    private static final float[] DEBUG_HEAD_POSE = parseDebugHeadPose();

    private static float[] parseDebugHeadPose() {
        String p = System.getenv("MOB_HEAD_POSE");
        if (p == null) return null;
        try {
            int c = p.indexOf(',');
            return new float[] {
                    (float) Math.toRadians(Double.parseDouble(p.substring(0, c))),
                    (float) Math.toRadians(Double.parseDouble(p.substring(c + 1))) };
        } catch (Exception e) {
            return null;
        }
    }

    /** This mob's head yaw for rendering (QA pose override respected). */
    private static float headYawOf(Mob m) {
        float[] dbg = DEBUG_HEAD_POSE;
        if (dbg != null) return dbg[0];
        return m == null ? 0 : m.headYaw;
    }

    /** This mob's head pitch for rendering (QA pose override respected). */
    private static float headPitchOf(Mob m) {
        float[] dbg = DEBUG_HEAD_POSE;
        if (dbg != null) return dbg[1];
        return m == null ? 0 : m.headPitch;
    }

    /**
     * Idle-life breathing: a slow ~1.5% body pulse (subtle, vanilla-ish),
     * phase-offset per mob via its net id hash. Returns the grown height;
     * callers re-centre the body box on its unchanged bottom edge with
     * {@link #breathOy} so the feet stay planted.
     */
    private static float breath(Mob m) {
        if (m == null) return 1f;
        float ph = (float) (Math.floorMod(m.netId, 977L) / 977.0 * Math.PI * 2);
        return 1f + 0.015f * (float) Math.sin((float) m.age * 1.9f + ph);
    }

    /** Body box center for a breathing pulse, bottom edge unchanged. */
    private static double breathOy(double oy, double sy, float b) {
        return (oy - sy / 2.0) + sy * b / 2.0;
    }

    private void drawSheet(Matrix4f pv, Sheet sh, float[][] rects,
                           float brightness, float flash) {
        shader.use();
        shader.setMat4("uPV", pv);
        shader.setMat4("uModel", model);
        shader.set("uBright", brightness);
        shader.set("uFlash", flash);
        shader.set("uFlashColor", flashR, flashG, flashB);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, sh.tex.id);
        shader.set("uTex", 0);
        Mesh m = meshForSheet(sh, rects);
        GL30.glBindVertexArray(m.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, m.verts);
        GL30.glBindVertexArray(0);
    }

    /** Builds (and caches) the unit cube with per-face sheet UV rects. */
    private Mesh meshForSheet(Sheet sh, float[][] rects) {
        StringBuilder key = new StringBuilder(96).append(sh.tex.id);
        for (float[] r : rects) {
            key.append('|').append((int) (r[0] * 4096)).append(',')
                    .append((int) (r[1] * 4096)).append(',')
                    .append((int) (r[2] * 4096)).append(',')
                    .append((int) (r[3] * 4096));
        }
        String k = key.toString();
        Mesh cached = sheetMeshes.get(k);
        if (cached != null) return cached;

        // Same cube table as buildBoxMesh, with rect-derived UVs per face.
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
        int[][] uvOrder = {
            {3, 2, 1, 0}, {0, 1, 2, 3}, {0, 1, 2, 3},
            {0, 1, 2, 3}, {0, 1, 2, 3}, {0, 1, 2, 3},
        };
        float[] out = new float[6 * 6 * 6];
        int i = 0;
        for (int f = 0; f < 6; f++) {
            float[] r = rects[f];
            float u0 = r[0], v0 = r[1];
            float du = Math.abs(r[2] - r[0]);
            float dv = Math.abs(r[3] - r[1]);
            float e = Math.max(du, dv) / 64f;
            float[][] uv = {
                {u0 + e,          v0 + e},
                {u0 + du - e,     v0 + e},
                {u0 + du - e,     v0 + dv - e},
                {u0 + e,          v0 + dv - e},
            };
            int[] ord = uvOrder[f];
            int[][] tri = {{0, 1, 2}, {0, 2, 3}};
            for (int[] tr : tri) {
                for (int kk : tr) {
                    out[i++] = faces[f][kk][0];
                    out[i++] = faces[f][kk][1];
                    out[i++] = faces[f][kk][2];
                    out[i++] = uv[ord[kk]][0];
                    out[i++] = uv[ord[kk]][1];
                    out[i++] = shade[f];
                }
            }
        }
        Mesh m = upload(out);
        sheetMeshes.put(k, m);
        return m;
    }

    // ---- R3-A mob part helpers -------------------------------------------------

    /** First non-null sheet of the given paths (variant fallbacks). */
    private static Sheet firstSheet(String... paths) {
        for (String p : paths) {
            Sheet s = sheet(p);
            if (s != null) return s;
        }
        return null;
    }

    private static String horseSkin(int variant, boolean baby) {
        String[] colors = {"brown", "white", "chestnut", "gray", "black",
                "darkbrown", "creamy"};
        int v = Math.floorMod(variant, colors.length);
        return "/assets/mc26/entity/horse/horse_" + colors[v]
                + (baby ? "_baby" : "") + ".png";
    }

    private static String catSkin(int variant, boolean baby) {
        String[] coats = {"tabby", "black", "british_shorthair", "calico",
                "persian", "ragdoll", "red", "siamese", "white", "jellie"};
        int v = Math.floorMod(variant, coats.length);
        return "/assets/mc26/entity/cat/cat_" + coats[v]
                + (baby ? "_baby" : "") + ".png";
    }

    private static String llamaSkin(int variant, boolean baby) {
        String[] coats = {"creamy", "brown", "gray", "white"};
        int v = Math.floorMod(variant, coats.length);
        return "/assets/mc26/entity/llama/llama_" + coats[v]
                + (baby ? "_baby" : "") + ".png";
    }

    private static String axolotlSkin(int variant, boolean baby) {
        String[] coats = {"lucy", "wild", "gold", "cyan", "blue"};
        int v = Math.floorMod(variant, coats.length);
        return "/assets/mc26/entity/axolotl/axolotl_" + coats[v]
                + (baby ? "_baby" : "") + ".png";
    }

    /** Stride swing for a leg pair. */
    private static float legSwing(float swing, float amt, float scale) {
        return (float) Math.sin(swing) * scale * amt;
    }

    /** Four diagonal-pair legs (quadruped helper). */
    private void drawQuadLegs(Matrix4f pv, Sheet skin, float[][] legRects,
                              double x, double y, double z, float yaw,
                              float swing, float amt,
                              double hipY, double front, double back,
                              double side, double lw, double ll,
                              float bright, float flash) {
        float sw = legSwing(swing, amt, 0.7f);
        drawSheetBox(pv, skin, legRects, x, y, z, yaw, -side, hipY, front,
                lw, ll, lw, sw, bright, flash);
        drawSheetBox(pv, skin, legRects, x, y, z, yaw, side, hipY, front,
                lw, ll, lw, -sw, bright, flash);
        drawSheetBox(pv, skin, legRects, x, y, z, yaw, -side, hipY, back,
                lw, ll, lw, -sw, bright, flash);
        drawSheetBox(pv, skin, legRects, x, y, z, yaw, side, hipY, back,
                lw, ll, lw, sw, bright, flash);
    }

    /**
     * Draws one of the R3-A mobs (types HORSE..WITHER) from REAL vanilla
     * entity sheets. Called from Game.drawMob's R3 dispatch branch.
     */
    public void drawR3Mob(Matrix4f pv, Mob m,
                          double x, double y, double z, float yaw,
                          float bright, float flash, float swing, float amt) {
        boolean baby = m != null && m.baby;
        Mob.Type t = m.type;
        int netHash = (int) (Math.abs(m.netId) % 97);
        float savedRoll = roll;

        switch (t) {
            // ---- HORSE: body + neck + head + 4 legs, saddle/armor overlays ----
            case HORSE: {
                // alpha 0.2.6 rebuild: REAL vanilla 26.x AbstractEquineModel
                // layout (horse.png 64x64): body(0,32) 10x10x22,
                // head(0,13) 6x5x7, mouth(0,25) 4x5x5, legs(48,21) 4x11x4,
                // mane(56,36) 2x16x2, tail(42,36) 3x14x4, ears(19,16) 2x3x1.
                // The old guess-rects sampled transparent pixels (invisible
                // neck = "horse without head").
                Sheet skin = firstSheet(horseSkin(m.horseVariant < 0 ? netHash : m.horseVariant, baby));
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 32, 10, 10, 22);
                float[][] headR = vanillaUV(skin, 0, 13, 6, 5, 7);
                float[][] mouthR = vanillaUV(skin, 0, 25, 4, 5, 5);
                float[][] legR = vanillaUV(skin, 48, 21, 4, 11, 4);
                float[][] maneR = vanillaUV(skin, 56, 36, 2, 16, 2);
                float[][] tailR = vanillaUV(skin, 42, 36, 3, 14, 4);
                float[][] earR = vanillaUV(skin, 19, 16, 2, 3, 1);
                float sw = legSwing(swing, amt, 0.7f);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // legs first (behind the body): hip 0.72, length 0.70
                drawQuadLegs(pv, skin, legR, x, y, z, yaw, swing, amt,
                        0.72, 0.42, -0.42, 0.25, 0.25, 0.70, bright, flash);
                // body: 0.625w x 0.625h x 1.375l, bottom y ~0.71
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(1.02, 0.625, b), -0.05, 0.625, 0.625 * b, 1.375, bright, flash);
                // tail: angled back limb from the rear top, gentle fly-swish
                float swish = (float) Math.sin(m.age * 1.9f + netHash * 0.7f)
                        * 0.15f;
                drawSheetBox(pv, skin, tailR, x, y, z, yaw,
                        0, 1.30, 0.62, 0.19, 0.85, 0.25, -1.1f + swish, bright, flash);
                // mane strip along the top rear of the neck
                drawSheetBox(pv, skin, maneR, x, y, z, yaw,
                        0, 1.42, -0.35, 0.3, 0.55, 0.22, bright, flash);
                // neck: angled limb from the head base down-back into the chest
                // (26.x fix: the old pivot sat 0.2 too low + behind, leaving the
                // head visibly detached from the neck stub)
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, 1.52, -0.64, 0.36, 0.58, 0.36, -1.05f, bright, flash);
                // head + mouth + ears share the head pivot (0, 1.55, -0.80)
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 1.55, -0.80, 0, 0, -0.06, 0.38, 0.32, 0.46, hy, hp, bright, flash);
                // upper mouth / muzzle under the head front
                drawSheetHead(pv, skin, mouthR, x, y, z, yaw,
                        0, 1.55, -0.80, 0, -0.11, -0.28, 0.25, 0.31, 0.31, hy, hp, bright, flash);
                // ears
                drawSheetHead(pv, skin, earR, x, y, z, yaw,
                        0, 1.55, -0.80, -0.08, 0.21, 0.02, 0.13, 0.19, 0.06, hy, hp, bright, flash);
                drawSheetHead(pv, skin, earR, x, y, z, yaw,
                        0, 1.55, -0.80, 0.08, 0.21, 0.02, 0.13, 0.19, 0.06, hy, hp, bright, flash);
                // saddle overlay (real equipment sheet)
                if (m.saddled) {
                    Sheet sad = sheet("/assets/mc26/entity/equipment/horse_saddle/saddle.png");
                    if (sad != null) {
                        drawSheetBox(pv, sad, vanillaUV(sad, 28, 0, 10, 10, 16),
                                x, y, z, yaw, 0, 1.36, 0.1,
                                0.55, 0.16, 0.85, bright, 0);
                    }
                }
                // armor overlay by tier
                if (m.armorTier > 0) {
                    String[] armorPaths = {null,
                            "/assets/mc26/entity/equipment/horse_body/iron.png",
                            "/assets/mc26/entity/equipment/horse_body/gold.png",
                            "/assets/mc26/entity/equipment/horse_body/diamond.png"};
                    Sheet arm = m.armorTier < armorPaths.length
                            && armorPaths[m.armorTier] != null
                            ? sheet(armorPaths[m.armorTier]) : null;
                    if (arm != null) {
                        drawSheetBox(pv, arm, vanillaUV(arm, 28, 18, 10, 14, 20),
                                x, y, z, yaw, 0, 1.02, -0.02,
                                0.66, 0.66, 1.42, bright, 0);
                    }
                }
                break;
            }

            // ---- CAMEL: tall legs, hump, long neck ------------------------
            case CAMEL: {
                // alpha 0.2.6 rebuild: REAL vanilla 26.x AdultCamelModel
                // (camel.png 128x128): body(0,25) 15x12x27, hump(74,0)
                // 9x5x11, neck(21,0) 7x14x7, head(60,24) 7x8x19,
                // muzzle(50,0) 5x5x6, legs 5x21x5 at (0,0)/(0,26)/(58,16)/(94,16).
                Sheet skin = firstSheet("/assets/mc26/entity/camel/camel.png",
                        "/assets/mc26/entity/camel/camel_baby.png");
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 25, 15, 12, 27);
                float[][] humpR = vanillaUV(skin, 74, 0, 9, 5, 11);
                float[][] neckR = vanillaUV(skin, 21, 0, 7, 14, 7);
                float[][] headR = vanillaUV(skin, 60, 24, 7, 8, 19);
                float[][] muzzleR = vanillaUV(skin, 50, 0, 5, 5, 6);
                float[][] legFrontR = vanillaUV(skin, 0, 0, 5, 21, 5);
                float[][] legFrontR2 = vanillaUV(skin, 0, 26, 5, 21, 5);
                float[][] legHindR = vanillaUV(skin, 58, 16, 5, 21, 5);
                float[][] legHindR2 = vanillaUV(skin, 94, 16, 5, 21, 5);
                float sw = legSwing(swing, amt, 0.6f);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // long legs (5x21x5 px), feet on the ground
                drawSheetBox(pv, skin, legHindR, x, y, z, yaw,
                        -0.31, 1.31, 0.53, 0.3125, 1.3125, 0.3125, sw, bright, flash);
                drawSheetBox(pv, skin, legHindR2, x, y, z, yaw,
                        0.31, 1.31, 0.53, 0.3125, 1.3125, 0.3125, -sw, bright, flash);
                drawSheetBox(pv, skin, legFrontR, x, y, z, yaw,
                        -0.31, 1.31, -0.59, 0.3125, 1.3125, 0.3125, -sw, bright, flash);
                drawSheetBox(pv, skin, legFrontR2, x, y, z, yaw,
                        0.31, 1.31, -0.59, 0.3125, 1.3125, 0.3125, sw, bright, flash);
                // big body: 0.94w x 0.75h x 1.69l
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(1.68, 0.75, b), -0.03, 0.9375, 0.75 * b, 1.6875, bright, flash);
                // hump on top, toward the back
                drawSheetBox(pv, skin, humpR, x, y, z, yaw,
                        0, 2.18, -0.28, 0.5625, 0.3125, 0.6875, bright, flash);
                // tall neck at the front
                drawSheetBox(pv, skin, neckR, x, y, z, yaw,
                        0, 2.02, -0.72, 0.4375, 0.875, 0.4375, bright, flash);
                // long head (7x8x19), muzzle tip and ears share the head pivot
                // (0, 2.45, -0.80) at the neck top
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 2.45, -0.80, 0, 0.10, -0.22, 0.4375, 0.5, 1.1875, hy, hp, bright, flash);
                // muzzle tip
                drawSheetHead(pv, skin, muzzleR, x, y, z, yaw,
                        0, 2.45, -0.80, 0, 0.05, -0.75, 0.3125, 0.3125, 0.375, hy, hp, bright, flash);
                // ears
                drawSheetHead(pv, skin, vanillaUV(skin, 45, 0, 3, 1, 2), x, y, z, yaw,
                        0, 2.45, -0.80, -0.16, 0.41, 0.20, 0.19, 0.07, 0.125, hy, hp, bright, flash);
                drawSheetHead(pv, skin, vanillaUV(skin, 67, 0, 3, 1, 2), x, y, z, yaw,
                        0, 2.45, -0.80, 0.16, 0.41, 0.20, 0.19, 0.07, 0.125, hy, hp, bright, flash);
                break;
            }

            // ---- LLAMA: compact body, long ears, chest --------------------
            case LLAMA: {
                // alpha 0.2.6 rebuild: REAL vanilla 26.x LlamaModel
                // (llama_*.png 128x64): head(0,0) 4x4x9 + neck(0,14) 8x18x6
                // + ears(17,0) 3x3x2, body(29,0) 12x18x10 (rotated flat),
                // legs(29,29) 4x14x4.
                Sheet skin = firstSheet(llamaSkin(m.llamaVariant < 0 ? netHash : m.llamaVariant, baby));
                if (skin == null) break;
                float[][] headR = vanillaUV(skin, 0, 0, 4, 4, 9);
                float[][] neckR = vanillaUV(skin, 0, 14, 8, 18, 6);
                float[][] earR = vanillaUV(skin, 17, 0, 3, 3, 2);
                float[][] bodyR = vanillaUV(skin, 29, 0, 12, 18, 10);
                float[][] legR = vanillaUV(skin, 29, 29, 4, 14, 4);
                float sw = legSwing(swing, amt, 0.6f);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                drawSheetBox(pv, skin, legR, x, y, z, yaw,
                        -0.22, 0.875, 0.375, 0.25, 0.875, 0.25, sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw,
                        0.22, 0.875, 0.375, 0.25, 0.875, 0.25, -sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw,
                        -0.22, 0.875, -0.31, 0.25, 0.875, 0.25, -sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw,
                        0.22, 0.875, -0.31, 0.25, 0.875, 0.25, sw, bright, flash);
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(1.06, 0.62, b), 0.05, 0.75, 0.62 * b, 1.125, bright, flash);
                // long upright neck + small head; head + ears share the pivot
                // (0, 2.10, -0.55) at the neck top
                drawSheetBox(pv, skin, neckR, x, y, z, yaw,
                        0, 1.60, -0.44, 0.5, 1.125, 0.375, bright, flash);
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 2.10, -0.55, 0, -0.08, -0.17, 0.25, 0.25, 0.5625, hy, hp, bright, flash);
                // long llama ears
                drawSheetHead(pv, skin, earR, x, y, z, yaw,
                        0, 2.10, -0.55, -0.13, 0.10, 0.0, 0.19, 0.19, 0.125, hy, hp, bright, flash);
                drawSheetHead(pv, skin, earR, x, y, z, yaw,
                        0, 2.10, -0.55, 0.13, 0.10, 0.0, 0.19, 0.19, 0.125, hy, hp, bright, flash);
                break;
            }

            // ---- CAT: small pet + collar ----------------------------------
            case CAT: {
                Sheet skin = firstSheet(catSkin(m.catVariant < 0 ? netHash : m.catVariant, baby),
                        "/assets/mc26/entity/cat/cat_tabby.png");
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 14, 6, 10, 12);
                float[][] headR = vanillaUV(skin, 0, 0, 8, 6, 7);
                float[][] legR = vanillaUV(skin, 30, 14, 4, 6, 4);
                float[][] tailR = vanillaUV(skin, 0, 32, 3, 12, 3);
                float base = m.sitting ? 0.34f : 0.42f;
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                drawQuadLegs(pv, skin, legR, x, y, z, yaw, m.sitting ? 0 : swing, amt,
                        base, 0.18, -0.16, 0.14, 0.12, base, bright, flash);
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(base + 0.22, 0.32, b), 0.04, 0.36, 0.32 * b, 0.72, bright, flash);
                // head + ears share the neck pivot (0, base+0.34, -0.28)
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, base + 0.34, -0.28, 0, 0.08, -0.14, 0.42, 0.34, 0.4, hy, hp, bright, flash);
                // ears
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, base + 0.34, -0.28, -0.12, 0.28, -0.12, 0.09, 0.12, 0.09, hy, hp, bright, flash);
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, base + 0.34, -0.28, 0.12, 0.28, -0.12, 0.09, 0.12, 0.09, hy, hp, bright, flash);
                // tail: pivot at the root so it actually sways now (the old
                // build labeled it "sways" but drew it rigid)
                float tailPh = (float) (Math.floorMod(m == null ? 0L : m.netId,
                        977L) / 977.0 * Math.PI * 2);
                float tailSway = (float) Math.sin((m == null ? 0f : m.age)
                        * 2.6f + tailPh) * 0.3f
                        + legSwing(m.sitting ? 0 : swing, amt, 0.6f) * 0.5f;
                drawSheetTail(pv, skin, tailR, x, y, z, yaw,
                        0, base + 0.3, 0.23, 0, 0, 0.25,
                        0.1, 0.1, 0.5, tailSway, bright, flash);
                // collar (real overlay sheet) when tamed
                if (m.tamed) {
                    Sheet col = sheet("/assets/mc26/entity/cat/cat_collar.png");
                    if (col != null) {
                        drawSheetBox(pv, col, wholeSheet(col),
                                x, y, z, yaw, 0, base + 0.3, -0.3,
                                0.38, 0.1, 0.36, bright, 0);
                    }
                }
                break;
            }

            // ---- BEE: fuzzy body, wings, nectar/angry skins ---------------
            case BEE: {
                // alpha 0.2.6 rebuild: real vanilla BeeModel layout
                // (bee.png 64x64): body(0,0) 10x10x10, wings(2,15) 9x1x5,
                // stinger(0,20). The old build sampled wrong rects and read
                // as a shapeless blob.
                String base = "/assets/mc26/entity/bee/"
                        + (m.angry ? "bee_angry" : "bee")
                        + (m.carryingNectar ? "_nectar" : "")
                        + (baby ? "_baby" : "") + ".png";
                Sheet skin = firstSheet(base, "/assets/mc26/entity/bee/bee.png");
                if (skin == null) break;
                // real 26.x AdultBeeModel: body(0,0) 7x7x10,
                // wings(0,18) 9x6 flat plates, stinger(26,7)
                float[][] bodyR = vanillaUV(skin, 0, 0, 7, 7, 10);
                float[][] wingR = vanillaUV(skin, 0, 18, 9, 6, 1);
                float[][] stingR = vanillaUV(skin, 26, 7, 1, 1, 2);
                float[][] antR = vanillaUV(skin, 2, 0, 1, 2, 3);
                // fuzzy cube hovering (the mob AI keeps it airborne); the
                // whole front cluster rides the head pivot so the bee looks
                float hy = headYawOf(m), hp = headPitchOf(m);
                float bob = (float) Math.sin(m.age * 6.0) * 0.03f;
                float by = 0.42f + bob;
                drawSheetHead(pv, skin, bodyR, x, y, z, yaw,
                        0, by, -0.10, 0, 0, 0.10, 0.4375, 0.4375, 0.625, hy, hp, bright, flash);
                // stinger (tiny dark spike on the back top)
                drawSheetHead(pv, skin, stingR, x, y, z, yaw,
                        0, by, -0.10, 0, 0.16, 0.46, 0.06, 0.06, 0.12, hy, hp, bright, flash);
                // antennae at the front top
                drawSheetHead(pv, skin, antR, x, y, z, yaw,
                        0, by, -0.10, -0.10, 0.24, -0.10, 0.06, 0.12, 0.18, hy, hp, bright, flash);
                drawSheetHead(pv, skin, antR, x, y, z, yaw,
                        0, by, -0.10, 0.10, 0.24, -0.10, 0.06, 0.12, 0.18, hy, hp, bright, flash);
                // three tiny leg slabs under the body
                for (int lz = 0; lz < 3; lz++) {
                    drawSheetBox(pv, skin, wingR, x, y, z, yaw,
                            0, 0.20 + bob, -0.18 + lz * 0.18,
                            0.44, 0.09, 0.02, bright, flash);
                }
                // fluttering wings on top, mirrored, fast flap (angry bees
                // buzz faster and harder; hover amp scales a little with speed)
                float flap = (float) Math.sin(m.age * (m.angry ? 44f : 30f))
                        * (0.6f + 0.25f * Math.min(1f, amt));
                drawSheetBox(pv, skin, wingR, x, y, z, yaw,
                        -0.36, by + 0.26, -0.03, 0.5625, 0.03, 0.375, flap, bright, flash);
                drawSheetBox(pv, skin, wingR, x, y, z, yaw,
                        0.36, by + 0.26, -0.03, 0.5625, 0.03, 0.375, -flap, bright, flash);
                break;
            }

            // ---- DOLPHIN: elongated body + fins ---------------------------
            case DOLPHIN: {
                Sheet skin = firstSheet("/assets/mc26/entity/dolphin/dolphin.png",
                        "/assets/mc26/entity/dolphin/dolphin_baby.png");
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 0, 10, 8, 22);
                float[][] finR = vanillaUV(skin, 40, 8, 8, 6, 6);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // polish: bank subtly into turns (head yaw = turn intent)
                // and keep the tail fin lazily kicking - dolphins never sit still
                roll = savedRoll + Math.max(-0.3f, Math.min(0.3f, hy * 0.5f));
                float kick = (float) Math.sin(m.age * 3.6f) * 0.22f;
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(0.32, 0.44, b), 0.1, 0.5, 0.44 * b, 1.35, bright, flash);
                // snout rides the head pivot (0, 0.32, -0.35)
                drawSheetHead(pv, skin, bodyR, x, y, z, yaw,
                        0, 0.32, -0.35, 0, -0.04, -0.33, 0.18, 0.18, 0.35, hy, hp, bright, flash);
                // dorsal + tail fins (tail flutters around its center)
                drawSheetBox(pv, skin, finR, x, y, z, yaw,
                        0, 0.62, 0.15, 0.1, 0.3, 0.35, bright, flash);
                drawSheetBox(pv, skin, finR, x, y, z, yaw,
                        0, 0.48, 0.85, 0.08, 0.28, 0.4, kick, bright, flash);
                // flippers
                drawSheetBox(pv, skin, finR, x, y, z, yaw,
                        -0.3, 0.24, -0.1, 0.1, 0.08, 0.4, bright, flash);
                drawSheetBox(pv, skin, finR, x, y, z, yaw,
                        0.3, 0.24, -0.1, 0.1, 0.08, 0.4, bright, flash);
                break;
            }

            // ---- AXOLOTL: body + gill pairs + tail (flips when playing dead)
            case AXOLOTL: {
                Sheet skin = firstSheet(axolotlSkin(m.axolotlVariant < 0 ? netHash : m.axolotlVariant, baby));
                if (skin == null) break;
                if (m.playingDead) roll = (float) Math.PI * 0.9f;  // belly up
                float[][] bodyR = vanillaUV(skin, 0, 0, 10, 8, 16);
                float[][] headR = vanillaUV(skin, 0, 24, 8, 8, 8);
                float[][] gillR = vanillaUV(skin, 0, 40, 4, 6, 4);
                float[][] legR = vanillaUV(skin, 28, 8, 4, 4, 4);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(0.22, 0.32, b), 0.1, 0.4, 0.32 * b, 0.72, bright, flash);
                // head + the two head-side gill pairs share the neck pivot
                // (0, 0.26, -0.28)
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 0.26, -0.28, 0, 0, -0.14, 0.34, 0.28, 0.3, hy, hp, bright, flash);
                // three gill pairs (first two ride the head, like vanilla)
                drawSheetHead(pv, skin, gillR, x, y, z, yaw,
                        0, 0.26, -0.28, -0.22, 0.04, -0.22, 0.07, 0.14, 0.07, hy, hp, bright, flash);
                drawSheetHead(pv, skin, gillR, x, y, z, yaw,
                        0, 0.26, -0.28, 0.22, 0.04, -0.22, 0.07, 0.14, 0.07, hy, hp, bright, flash);
                drawSheetHead(pv, skin, gillR, x, y, z, yaw,
                        0, 0.26, -0.28, -0.22, 0.07, -0.09, 0.07, 0.14, 0.07, hy, hp, bright, flash);
                drawSheetHead(pv, skin, gillR, x, y, z, yaw,
                        0, 0.26, -0.28, 0.22, 0.07, -0.09, 0.07, 0.14, 0.07, hy, hp, bright, flash);
                drawSheetBox(pv, skin, gillR, x, y, z, yaw,
                        -0.22, 0.36, -0.24, 0.07, 0.14, 0.07, bright, flash);
                drawSheetBox(pv, skin, gillR, x, y, z, yaw,
                        0.22, 0.36, -0.24, 0.07, 0.14, 0.07, bright, flash);
                // tail
                drawSheetBox(pv, skin, gillR, x, y, z, yaw,
                        0, 0.24, 0.55, 0.1, 0.14, 0.35, bright, flash);
                // tiny legs
                float sw = legSwing(swing, amt, 0.5f);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.16, 0.12, 0.1,
                        0.1, 0.14, 0.1, sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, 0.16, 0.12, 0.1,
                        0.1, 0.14, 0.1, -sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.16, 0.12, -0.2,
                        0.1, 0.14, 0.1, -sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, 0.16, 0.12, -0.2,
                        0.1, 0.14, 0.1, sw, bright, flash);
                roll = savedRoll;
                break;
            }

            // ---- IRON_GOLEM: big torso, long arms, stub legs ---------------
            case IRON_GOLEM: {
                Sheet skin = firstSheet("/assets/mc26/entity/iron_golem/iron_golem.png");
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 40, 18, 24, 8);
                float[][] headR = vanillaUV(skin, 0, 0, 16, 10, 10);
                float[][] armR = vanillaUV(skin, 40, 40, 8, 26, 8);
                float[][] legR = vanillaUV(skin, 64, 64, 8, 24, 8);
                float sw = legSwing(swing, amt, 0.45f);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.22, 0.95, 0,
                        0.34, 0.95, 0.34, sw, bright, flash);
                drawSheetBox(pv, skin, legR, x, y, z, yaw, 0.22, 0.95, 0,
                        0.34, 0.95, 0.34, -sw, bright, flash);
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(1.62, 1.3, b), 0, 1.1, 1.3 * b, 0.6, bright, flash);
                // long hanging arms, pivoted at the shoulders and swaying
                // counter to the stride (vanilla golems walk with heavy arms)
                float armSw = legSwing(swing, amt, 0.3f);
                drawSheetBox(pv, skin, armR, x, y, z, yaw, -0.82, 2.95, 0,
                        0.42, 1.5, 0.42, -armSw, bright, flash);
                drawSheetBox(pv, skin, armR, x, y, z, yaw, 0.82, 2.95, 0,
                        0.42, 1.5, 0.42, armSw, bright, flash);
                // head rides the neck pivot (0, 2.27, 0) at the body top
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 2.27, 0, 0, 0.23, 0, 0.85, 0.55, 0.55, hy, hp, bright, flash);
                // crackiness overlay when damaged
                if (m.hp < Mob.maxHp(Mob.Type.IRON_GOLEM) * 0.4) {
                    Sheet crack = sheet("/assets/mc26/entity/iron_golem/iron_golem_crackiness_medium.png");
                    if (crack != null) {
                        drawSheetBox(pv, crack, vanillaUV(crack, 0, 0, 18, 24, 8),
                                x, y, z, yaw, 0, 1.62, 0,
                                1.14, 1.34, 0.64, bright, 0.25f);
                    }
                }
                break;
            }

            // ---- SNOW_GOLEM: two snow blocks + pumpkin head ----------------
            case SNOW_GOLEM: {
                Sheet skin = firstSheet("/assets/mc26/entity/snow_golem/snow_golem.png");
                if (skin == null) break;
                float[][] bodyR = vanillaUV(skin, 0, 32, 12, 12, 16);
                float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
                float[][] stickR = vanillaUV(skin, 40, 16, 4, 12, 4);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // proportion fix (26.x): real vanilla body is 12x12x16 px
                // (0.75 x 0.75 x 1.0) and the old build left a 0.24 gap under
                // the head - the head now sits directly on the body
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(0.48, 0.75, b), 0, 0.75, 0.75 * b, 1.0, bright, flash);
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 0.87, 0, 0, 0.21, 0, 0.5, 0.5, 0.5, hy, hp, bright, flash);
                // stick arms now swing with the stride
                float sw = legSwing(swing, amt, 0.6f);
                drawSheetBox(pv, skin, stickR, x, y, z, yaw, -0.45, 0.95, 0,
                        0.1, 0.7, 0.1, sw, bright, flash);
                drawSheetBox(pv, skin, stickR, x, y, z, yaw, 0.45, 0.95, 0,
                        0.1, 0.7, 0.1, -sw, bright, flash);
                break;
            }

            // ---- PILLAGER: illager proportions (real illager sheets) -------
            case PILLAGER: {
                Sheet skin = firstSheet(m.variant == 1
                                ? "/assets/mc26/entity/illager/vindicator.png"
                                : "/assets/mc26/entity/illager/pillager.png",
                        "/assets/mc26/entity/illager/pillager.png");
                if (skin == null) break;
                float[][] headR = vanillaUV(skin, 0, 0, 8, 10, 8);
                float[][] bodyR = vanillaUV(skin, 0, 19, 8, 12, 4);
                float[][] armR = vanillaUV(skin, 40, 19, 4, 12, 4);
                float[][] legR = vanillaUV(skin, 0, 35, 4, 12, 4);
                float[][] leg2R = vanillaUV(skin, 16, 35, 4, 12, 4);
                float sw = legSwing(swing, amt, 0.8f);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // proportion fix (26.x): vanilla renders illagers at a 0.9375
                // scale - legs 0.70 + torso 0.70 + head 0.59; the old build had
                // stretched 0.86 legs and did not match the villager beside it
                drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.12, 0.70, 0,
                        0.23, 0.70, 0.23, sw, bright, flash);
                drawSheetBox(pv, skin, leg2R, x, y, z, yaw, 0.12, 0.70, 0,
                        0.23, 0.70, 0.23, -sw, bright, flash);
                drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                        0, breathOy(1.05, 0.70, b), 0, 0.47, 0.70 * b, 0.23, bright, flash);
                // arms: pillager holds the crossbow low, vindicator raises the axe
                float armBase = m.variant == 1 ? 1.1f : 0.35f;
                float armSw = (float) Math.sin(swing + Math.PI) * 0.2f * amt;
                drawSheetBox(pv, skin, armR, x, y, z, yaw, -0.35, 1.35, -0.02,
                        0.23, 0.70, 0.23, armBase + armSw, bright, flash);
                drawSheetBox(pv, skin, armR, x, y, z, yaw, 0.35, 1.35, -0.02,
                        0.23, 0.70, 0.23, armBase - armSw, bright, flash);
                // head + unibrow band share the neck pivot (0, 1.40, 0)
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 1.40, 0, 0, 0.30, 0, 0.47, 0.59, 0.47, hy, hp, bright, flash);
                // unibrow+gray head band (real head top rect)
                drawSheetHead(pv, skin, vanillaUV(skin, 32, 0, 10, 4, 4),
                        x, y, z, yaw, 0, 1.40, 0, 0, 0.59, 0, 0.52, 0.1, 0.52, hy, hp, bright, flash);
                // captain: dark banner-ish sash box (flag on the back)
                if (m.isCaptain) {
                    drawSheetBox(pv, skin, vanillaUV(skin, 56, 19, 4, 12, 4),
                            x, y, z, yaw, 0, 1.3, 0.2,
                            0.1, 0.5, 0.08, bright, 0);
                }
                break;
            }

            // ---- WITHER: three heads + ribcage + spine ---------------------
            case WITHER: {
                Sheet skin = firstSheet("/assets/mc26/entity/wither/wither.png");
                if (skin == null) break;
                float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
                float[][] sideR = vanillaUV(skin, 32, 0, 6, 6, 6);
                float[][] ribR = vanillaUV(skin, 0, 17, 6, 10, 8);
                float[][] spineR = vanillaUV(skin, 20, 17, 4, 14, 4);
                float b = breath(m);
                float hy = headYawOf(m), hp = headPitchOf(m);
                // ribcage + spine
                drawSheetBox(pv, skin, ribR, x, y, z, yaw,
                        0, breathOy(2.3, 0.95, b), 0, 0.75, 0.95 * b, 0.55, bright, flash);
                drawSheetBox(pv, skin, spineR, x, y, z, yaw,
                        0, 1.35, 0.05, 0.28, 1.1, 0.28, bright, flash);
                // three heads: the center one tracks the look target, the side
                // heads follow at half strength
                drawSheetHead(pv, skin, headR, x, y, z, yaw,
                        0, 2.80, 0.02, 0, 0.25, -0.02, 0.62, 0.62, 0.62, hy, hp, bright, flash);
                drawSheetHead(pv, skin, sideR, x, y, z, yaw,
                        0, 2.80, 0.02, -0.78, 0.15, 0.06, 0.46, 0.46, 0.46, hy * 0.5f, hp * 0.5f, bright, flash);
                drawSheetHead(pv, skin, sideR, x, y, z, yaw,
                        0, 2.80, 0.02, 0.78, 0.15, 0.06, 0.46, 0.46, 0.46, hy * 0.5f, hp * 0.5f, bright, flash);
                // invulnerable spawn-ramp armor shell (real overlay sheet)
                if (m.witherInvulnerable()) {
                    Sheet armor = firstSheet(
                            "/assets/mc26/entity/wither/wither_invulnerable.png",
                            "/assets/mc26/entity/wither/wither_armor.png");
                    if (armor != null) {
                        float glow = 0.5f + 0.3f * (float) Math.sin(m.age * 12.0);
                        drawSheetBox(pv, armor, wholeSheet(armor),
                                x, y, z, yaw, 0, 1.9, 0.05,
                                1.0, 2.4, 0.8, bright, glow);
                    }
                }
                break;
            }

            default:
                break;
        }
        roll = savedRoll;
    }

    // ================= alpha 0.2.6: classic animals on real sheets ==============
    //
    // The classic mobs (pig/sheep/cow/chicken/wolf/zombie/skeleton/creeper/
    // spider/villager) used to be drawn from hand-painted procedural atlas
    // tiles with off proportions (floating bodies, wrong sizes). These
    // methods rebuild every one on its REAL vanilla sheet with Minecraft
    // proportions. Each returns false when its sheet is missing so the
    // caller can fall back to the procedural path.

    private static String varSheet(String dir, String file, boolean baby) {
        Sheet s = sheet("/assets/mc26/entity/" + dir + "/"
                + file + (baby ? "_baby" : "") + ".png");
        return s == null ? null : dir + "/" + file + (baby ? "_baby" : "") + ".png";
    }

    private static Sheet loadSheet(String rel) {
        return sheet("/assets/mc26/entity/" + rel);
    }

    // ---- PIG (0.9 x 0.9): classic quadruped, snout on the face -------------
    public boolean drawPig(Matrix4f pv, Mob m, double x, double y, double z,
                           float yaw, float bright, float flash,
                           float swing, float amt) {
        boolean baby = m != null && m.baby;
        Sheet skin = loadSheet(varSheet("pig", "pig_temperate", baby) == null
                ? "pig/pig_temperate.png" : varSheet("pig", "pig_temperate", baby));
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
        float[][] bodyR = vanillaUV(skin, 28, 8, 10, 16, 8);
        float[][] legR = vanillaUV(skin, 0, 16, 4, 6, 4);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        drawQuadLegs(pv, skin, legR, x, y, z, yaw, swing, amt,
                0.375, 0.30, -0.26, 0.19, 0.25, 0.375, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(0.625, 0.5, b), 0.06, 0.625, 0.5 * b, 1.0, bright, flash);
        // head + snout share the neck pivot (0, 0.70, -0.45) and ride the look
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 0.70, -0.45, 0, 0.05, -0.07, 0.5, 0.5, 0.5, hy, hp, bright, flash);
        drawSheetHead(pv, skin, vanillaUV(skin, 16, 16, 4, 3, 1), x, y, z, yaw,
                0, 0.70, -0.45, 0, 0.0, -0.36, 0.25, 0.19, 0.06, hy, hp, bright, flash);
        return true;
    }

    // ---- SHEEP (0.9 x 1.3): white wool over the skin sheet -----------------
    public boolean drawSheep(Matrix4f pv, Mob m, double x, double y, double z,
                             float yaw, float bright, float flash,
                             float swing, float amt) {
        boolean baby = m != null && m.baby;
        String rel = varSheet("sheep", "sheep", baby);
        Sheet skin = loadSheet(rel == null ? "sheep/sheep.png" : rel);
        if (skin == null) return false;
        String woolRel = varSheet("sheep", "sheep_wool", baby);
        Sheet wool = woolRel == null ? null : loadSheet(woolRel);
        float[][] headR = vanillaUV(skin, 0, 0, 6, 6, 8);
        float[][] bodyR = vanillaUV(skin, 28, 8, 8, 16, 6);
        float[][] legR = vanillaUV(skin, 0, 16, 4, 12, 4);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        drawQuadLegs(pv, skin, legR, x, y, z, yaw, swing, amt,
                0.75, 0.30, -0.28, 0.18, 0.25, 0.75, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(0.94, 0.44, b), 0.02, 0.5, 0.44 * b, 1.0, bright, flash);
        // head + wool cap share the neck pivot (0, 1.08, -0.50)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 1.08, -0.50, 0, 0.08, -0.12, 0.375, 0.375, 0.5, hy, hp, bright, flash);
        if (wool != null) {
            // grown wool coat + wool cap (the vanilla fur layer)
            drawSheetBox(pv, wool, vanillaUV(wool, 28, 8, 8, 16, 6),
                    x, y, z, yaw, 0, breathOy(0.93, 0.56, b), 0.02, 0.62, 0.56 * b, 1.12, bright, flash);
            drawSheetHead(pv, wool, vanillaUV(wool, 0, 0, 6, 6, 8),
                    x, y, z, yaw, 0, 1.08, -0.50, 0, 0.09, -0.12, 0.5, 0.5, 0.62, hy, hp, bright, flash);
        }
        return true;
    }

    // ---- COW (0.9 x 1.4) ----------------------------------------------------
    public boolean drawCow(Matrix4f pv, Mob m, double x, double y, double z,
                           float yaw, float bright, float flash,
                           float swing, float amt) {
        boolean baby = m != null && m.baby;
        String rel = varSheet("cow", "cow_temperate", baby);
        Sheet skin = loadSheet(rel == null ? "cow/cow_temperate.png" : rel);
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 6);
        float[][] bodyR = vanillaUV(skin, 18, 4, 12, 18, 10);
        float[][] legR = vanillaUV(skin, 0, 16, 4, 12, 4);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        drawQuadLegs(pv, skin, legR, x, y, z, yaw, swing, amt,
                0.75, 0.35, -0.32, 0.22, 0.25, 0.75, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(1.08, 0.62, b), 0.02, 0.75, 0.62 * b, 1.125, bright, flash);
        // head rides the neck pivot (0, 1.15, -0.62)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 1.15, -0.62, 0, 0.11, -0.16, 0.5, 0.5, 0.375, hy, hp, bright, flash);
        return true;
    }

    // ---- CHICKEN (0.4 x 0.7) -------------------------------------------------
    public boolean drawChicken(Matrix4f pv, Mob m, double x, double y, double z,
                               float yaw, float bright, float flash,
                               float swing, float amt) {
        boolean baby = m != null && m.baby;
        String rel = varSheet("chicken", "chicken_temperate", baby);
        Sheet skin = loadSheet(rel == null ? "chicken/chicken_temperate.png" : rel);
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 4, 6, 3);
        float[][] bodyR = vanillaUV(skin, 0, 9, 6, 8, 6);
        float[][] wingR = vanillaUV(skin, 0, 16, 1, 5, 6);
        float[][] beakR = vanillaUV(skin, 14, 0, 4, 2, 2);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        float sw = legSwing(swing, amt, 0.6f);
        // thin legs
        drawSheetBox(pv, skin, vanillaUV(skin, 0, 23, 3, 5, 3), x, y, z, yaw,
                -0.07, 0.3125, 0.02, 0.19, 0.3125, 0.19, sw, bright, flash);
        drawSheetBox(pv, skin, vanillaUV(skin, 0, 23, 3, 5, 3), x, y, z, yaw,
                0.07, 0.3125, 0.02, 0.19, 0.3125, 0.19, -sw, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(0.50, 0.375, b), 0.02, 0.375, 0.375 * b, 0.5, bright, flash);
        // wings as flat side slabs; they flutter while falling (vanilla
        // chickens flap when airborne)
        boolean falling = m != null && !m.onGround && m.vy < -1.5;
        float flap = falling ? (float) Math.sin((float) m.age * 28.0) * 0.8f : 0f;
        drawSheetBox(pv, skin, wingR, x, y, z, yaw,
                -0.22, 0.655, 0.02, 0.07, 0.31, 0.375, flap, bright, flash);
        drawSheetBox(pv, skin, wingR, x, y, z, yaw,
                0.22, 0.655, 0.02, 0.07, 0.31, 0.375, -flap, bright, flash);
        // head + beak share the neck pivot (0, 0.68, -0.20)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 0.68, -0.20, 0, 0.11, -0.10, 0.25, 0.375, 0.19, hy, hp, bright, flash);
        drawSheetHead(pv, skin, beakR, x, y, z, yaw,
                0, 0.68, -0.20, 0, 0.12, -0.26, 0.25, 0.125, 0.125, hy, hp, bright, flash);
        return true;
    }

    // ---- WOLF (0.6 x 0.85): tame/angry variants + tail -----------------------
    public boolean drawWolf(Matrix4f pv, Mob m, double x, double y, double z,
                            float yaw, float bright, float flash,
                            float swing, float amt) {
        boolean baby = m != null && m.baby;
        boolean tamed = m != null && m.tamed;
        boolean angry = m != null && m.angry;
        String file = angry ? "wolf_angry" : (tamed ? "wolf_tame" : "wolf");
        String rel = varSheet("wolf", file, baby);
        Sheet skin = loadSheet(rel == null ? "wolf/wolf.png" : rel);
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
        float[][] bodyR = vanillaUV(skin, 18, 14, 10, 16, 8);
        float[][] legR = vanillaUV(skin, 0, 14, 4, 6, 4);
        float[][] tailR = vanillaUV(skin, 9, 18, 2, 2, 12);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        drawQuadLegs(pv, skin, legR, x, y, z, yaw, swing, amt,
                0.42, 0.26, -0.22, 0.16, 0.22, 0.42, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(0.58, 0.4, b), 0.06, 0.5, 0.4 * b, 0.85, bright, flash);
        // head rides the neck pivot (0, 0.62, -0.35)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 0.62, -0.35, 0, 0.10, -0.17, 0.5, 0.45, 0.4, hy, hp, bright, flash);
        // tail angled up from the rear; tamed wolves wag fast and wide,
        // wild ones just sway slowly
        float wag = (float) Math.sin((m == null ? 0f : m.age)
                * (tamed ? 5.0f : 1.3f)) * (tamed ? 0.35f : 0.1f);
        drawSheetBox(pv, skin, tailR, x, y, z, yaw,
                0, 0.62, 0.52, 0.13, 0.4, 0.13, -1.3f + wag, bright, flash);
        if (tamed) {
            Sheet col = sheet("/assets/mc26/entity/wolf/wolf_collar.png");
            if (col == null) col = sheet("/assets/mc26/entity/cat/cat_collar.png");
            if (col != null) {
                drawSheetBox(pv, col, wholeSheet(col), x, y, z, yaw,
                        0, 0.62, -0.30, 0.44, 0.12, 0.14, bright, 0);
            }
        }
        return true;
    }

    // ---- ZOMBIE (0.6 x 1.95): humanoid, arms held forward --------------------
    public boolean drawZombie(Matrix4f pv, Mob m, double x, double y, double z,
                              float yaw, float bright, float flash,
                              float swing, float amt) {
        boolean baby = m != null && m.baby;
        String rel = varSheet("zombie", "zombie", baby);
        Sheet skin = loadSheet(rel == null ? "zombie/zombie.png" : rel);
        if (skin == null) return false;
        return drawHumanoid(pv, m, skin, x, y, z, yaw, bright, flash, swing, amt,
                true, false);
    }

    // ---- SKELETON: thin humanoid + bow arms ----------------------------------
    public boolean drawSkeleton(Matrix4f pv, Mob m, double x, double y, double z,
                                float yaw, float bright, float flash,
                                float swing, float amt) {
        String rel = varSheet("skeleton", "skeleton", false);
        Sheet skin = loadSheet(rel == null ? "skeleton/skeleton.png" : rel);
        if (skin == null) return false;
        return drawHumanoid(pv, m, skin, x, y, z, yaw, bright, flash, swing, amt,
                true, true);
    }

    /** Shared humanoid layout: head/body/legs + forward arms
     *  (zombie pose); thin=true squeezes limbs to skeleton width. */
    private boolean drawHumanoid(Matrix4f pv, Mob m, Sheet skin, double x,
                                 double y, double z, float yaw, float bright,
                                 float flash, float swing, float amt,
                                 boolean armsForward, boolean thin) {
        float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
        float[][] bodyR = vanillaUV(skin, 16, 16, 8, 12, 4);
        float[][] armR = vanillaUV(skin, 40, 16, 4, 12, 4);
        float[][] legR = vanillaUV(skin, 0, 16, 4, 12, 4);
        float w = thin ? 0.13f : 0.25f;
        float sw = legSwing(swing, amt, 0.75f);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        // legs (thin: skeleton legs use the arm strip of the sheet)
        float[][] legL = thin ? vanillaUV(skin, 40, 16, 4, 12, 4) : legR;
        drawSheetBox(pv, skin, legL, x, y, z, yaw,
                -0.13, 0.75, 0, w, 0.75, w, sw, bright, flash);
        drawSheetBox(pv, skin, legL, x, y, z, yaw,
                0.13, 0.75, 0, w, 0.75, w, -sw, bright, flash);
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(1.075, 0.75, b), 0, 0.5, 0.75 * b, 0.25, bright, flash);
        // arms: zombie pose = rotated 90 deg so they point forward (-Z);
        // polish: the two arms bob in OPPOSITE phase (counter-swing) and a
        // plain humanoid arm mirrors its own side's leg
        float armBob = (float) Math.sin(swing) * 0.08f * amt;
        float armRotL = armsForward ? (float) Math.PI / 2 + armBob : -sw;
        float armRotR = armsForward ? (float) Math.PI / 2 - armBob : sw;
        drawSheetBox(pv, skin, armR, x, y, z, yaw,
                -0.34, 1.38, 0, w, 0.75, w, armRotL, bright, flash);
        drawSheetBox(pv, skin, armR, x, y, z, yaw,
                0.34, 1.38, 0, w, 0.75, w, armRotR, bright, flash);
        // head rides the neck pivot (0, 1.48, 0)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 1.48, 0, 0, 0.22, 0, 0.5, 0.5, 0.5, hy, hp, bright, flash);
        return true;
    }

    // ---- CREEPER (0.6 x 1.7) --------------------------------------------------
    public boolean drawCreeper(Matrix4f pv, Mob m, double x, double y, double z,
                               float yaw, float bright, float flash,
                               float swing, float amt) {
        Sheet skin = loadSheet("creeper/creeper.png");
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 8, 8, 8);
        float[][] bodyR = vanillaUV(skin, 16, 16, 8, 12, 4);
        float[][] legR = vanillaUV(skin, 0, 16, 4, 6, 4);
        float sw = legSwing(swing, amt, 0.55f);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        // four stub legs (diagonal pairs swing opposite)
        drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.15, 0.375, 0.13,
                0.25, 0.375, 0.25, sw, bright, flash);
        drawSheetBox(pv, skin, legR, x, y, z, yaw, 0.15, 0.375, 0.13,
                0.25, 0.375, 0.25, -sw, bright, flash);
        drawSheetBox(pv, skin, legR, x, y, z, yaw, -0.15, 0.375, -0.13,
                0.25, 0.375, 0.25, -sw, bright, flash);
        drawSheetBox(pv, skin, legR, x, y, z, yaw, 0.15, 0.375, -0.13,
                0.25, 0.375, 0.25, sw, bright, flash);
        // proportion fix (26.x): the old build floated the body 0.3 above the
        // leg tops; vanilla stacks legs 0.375 + body 0.75 + head 0.5, feet at 0
        drawSheetBox(pv, skin, bodyR, x, y, z, yaw,
                0, breathOy(0.75, 0.75, b), 0, 0.5, 0.75 * b, 0.25, bright, flash);
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 1.13, 0, 0, 0.245, 0, 0.5, 0.5, 0.5, hy, hp, bright, flash);
        return true;
    }

    // ---- SPIDER (1.4 x 0.9): head + thorax + abdomen + 8 legs -----------------
    public boolean drawSpider(Matrix4f pv, Mob m, double x, double y, double z,
                              float yaw, float bright, float flash,
                              float swing, float amt) {
        Sheet skin = loadSheet("spider/spider.png");
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 32, 4, 8, 8, 8);
        float[][] thoraxR = vanillaUV(skin, 0, 0, 6, 6, 6);
        float[][] abdomenR = vanillaUV(skin, 0, 12, 10, 8, 12);
        float[][] legR = vanillaUV(skin, 18, 3, 15, 4, 4);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        drawSheetBox(pv, skin, abdomenR, x, y, z, yaw,
                0, breathOy(0.45, 0.5, b), 0.55, 0.625, 0.5 * b, 0.75, bright, flash);
        drawSheetBox(pv, skin, thoraxR, x, y, z, yaw,
                0, 0.45, -0.05, 0.375, 0.375, 0.375, bright, flash);
        // head rides the neck pivot (0, 0.45, -0.28)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 0.45, -0.28, 0, 0, -0.22, 0.5, 0.5, 0.4, hy, hp, bright, flash);
        // eight legs: a traveling ripple runs front-to-back along each side
        // (per-pair phase offset) + a faint idle twitch so parked spiders
        // never look frozen
        float idleAge = m == null ? 0f : (float) m.age;
        for (int i = 0; i < 4; i++) {
            float zoff = -0.34f + i * 0.24f;
            float a = legSwing(swing - i * 0.8f, amt, 0.5f)
                    + (float) Math.sin(idleAge * 2.4f + i * 1.9f) * 0.04f;
            float rot = 1.15f + a;
            drawSheetBox(pv, skin, legR, x, y, z, yaw,
                    -0.42, 0.50, zoff, 0.7, 0.09, 0.09, rot, bright, flash);
            drawSheetBox(pv, skin, legR, x, y, z, yaw,
                    0.42, 0.50, zoff, 0.7, 0.09, 0.09, -rot, bright, flash);
        }
        return true;
    }

    // ---- VILLAGER (0.6 x 1.95): real 26.x VillagerModel rects -------------
    // robe(0,38) 8x20x6, torso(16,20) 8x12x6, arms(44,22) 4x8x4,
    // hands(40,38) 8x4x4, legs(0,22) 4x12x4, nose(24,0) 2x4x2.
    public boolean drawVillager(Matrix4f pv, Mob m, double x, double y, double z,
                                float yaw, float bright, float flash,
                                float swing, float amt) {
        boolean baby = m != null && m.baby;
        String rel = varSheet("villager", "villager", baby);
        Sheet skin = loadSheet(rel == null ? "villager/villager.png" : rel);
        if (skin == null) return false;
        float[][] headR = vanillaUV(skin, 0, 0, 8, 10, 8);
        float[][] noseR = vanillaUV(skin, 24, 0, 2, 4, 2);
        float[][] robeR = vanillaUV(skin, 0, 38, 8, 20, 6);
        float[][] torsoR = vanillaUV(skin, 16, 20, 8, 12, 6);
        float[][] handsR = vanillaUV(skin, 40, 38, 8, 4, 4);
        float[][] legR = vanillaUV(skin, 0, 22, 4, 12, 4);
        float sw = legSwing(swing, amt, 0.7f);
        float b = breath(m);
        float hy = headYawOf(m), hp = headPitchOf(m);
        // proportion fix (26.x): vanilla renders illagers at a 0.9375 scale -
        // legs 0.70, torso 0.70, head 0.59 (the old build was ~6% oversized
        // and did not match the pillager beside it)
        drawSheetBox(pv, skin, legR, x, y, z, yaw,
                -0.12, 0.70, 0, 0.23, 0.70, 0.23, sw, bright, flash);
        drawSheetBox(pv, skin, legR, x, y, z, yaw,
                0.12, 0.70, 0, 0.23, 0.70, 0.23, -sw, bright, flash);
        drawSheetBox(pv, skin, torsoR, x, y, z, yaw,
                0, breathOy(1.05, 0.70, b), 0, 0.47, 0.70 * b, 0.35, bright, flash);
        // long robe over the torso down to the shins
        drawSheetBox(pv, skin, robeR, x, y, z, yaw,
                0, breathOy(1.06, 1.17, b), 0.02, 0.49, 1.17 * b, 0.37, bright, flash);
        // crossed arms bar in front (the vanilla folded arms)
        drawSheetBox(pv, skin, handsR, x, y, z, yaw,
                0, 1.28, -0.26, 0.47, 0.23, 0.23, bright, flash);
        // head + nose share the neck pivot (0, 1.40, 0)
        drawSheetHead(pv, skin, headR, x, y, z, yaw,
                0, 1.40, 0, 0, 0.30, 0, 0.47, 0.59, 0.47, hy, hp, bright, flash);
        drawSheetHead(pv, skin, noseR, x, y, z, yaw,
                0, 1.40, 0, 0, 0.20, -0.28, 0.12, 0.23, 0.12, hy, hp, bright, flash);
        return true;
    }

    // ---- R3-A end-of-frame extras: boats, projectiles, leads -------------------

    /** Draws every live boat from the oak.png hull sheet. */
    private void drawBoats() {
        if (!frameValid) return;
        java.util.List<Boat> live = Boat.LIVE;
        if (live.isEmpty()) return;
        Sheet oak = sheet("/assets/mc26/entity/boat/oak.png");
        if (oak == null) return;
        float bright = Math.max(0.35f, Math.min(1f, frameBright > 0 ? frameBright : 0.85f));
        float[][] floorR = vanillaUV(oak, 0, 0, 13, 8, 8);
        float[][] sideR = vanillaUV(oak, 0, 8, 2, 15, 2);
        float[][] endR = vanillaUV(oak, 24, 8, 15, 2, 2);
        float[][] paddleR = vanillaUV(oak, 2, 32, 4, 12, 4);
        synchronized (live) {
            for (Boat b : live) {
                if (b.dead) continue;
                float yaw = b.yaw;
                drawSheetBox(framePv, oak, floorR, b.x, b.y, b.z, yaw,
                        0, 0.12, 0, 0.95, 0.1, 1.7, bright, 0);
                drawSheetBox(framePv, oak, sideR, b.x, b.y, b.z, yaw,
                        -0.47, 0.32, 0, 0.08, 0.34, 1.7, bright, 0);
                drawSheetBox(framePv, oak, sideR, b.x, b.y, b.z, yaw,
                        0.47, 0.32, 0, 0.08, 0.34, 1.7, bright, 0);
                drawSheetBox(framePv, oak, endR, b.x, b.y, b.z, yaw,
                        0, 0.32, -0.83, 0.95, 0.34, 0.08, bright, 0);
                drawSheetBox(framePv, oak, endR, b.x, b.y, b.z, yaw,
                        0, 0.32, 0.83, 0.95, 0.34, 0.08, bright, 0);
                // paddles stroke while the rider paddles
                float stroke = b.riddenByPlayer
                        ? (float) Math.sin(b.age * 7.0) * 0.8f : 0f;
                drawSheetBox(framePv, oak, paddleR, b.x, b.y, b.z, yaw,
                        -0.55, 0.5, -0.05, 0.1, 0.55, 0.16, stroke, bright, 0);
                drawSheetBox(framePv, oak, paddleR, b.x, b.y, b.z, yaw,
                        0.55, 0.5, -0.05, 0.1, 0.55, 0.16, -stroke, bright, 0);
            }
        }
    }

    /** Draws the R3-A projectiles (snowball: real atlas sprite tile;
     *  wither skull: real wither head region; bolt: real arrow tile). */
    private void drawProjectiles() {
        if (!frameValid) return;
        float bright = Math.max(0.35f, Math.min(1f, frameBright > 0 ? frameBright : 0.85f));
        int[] snowTiles = {TextureAtlas.T_SNOWBALL, TextureAtlas.T_SNOWBALL,
                TextureAtlas.T_SNOWBALL, TextureAtlas.T_SNOWBALL,
                TextureAtlas.T_SNOWBALL, TextureAtlas.T_SNOWBALL};
        int[] boltTiles = {TextureAtlas.T_ARROW, TextureAtlas.T_ARROW,
                TextureAtlas.T_ARROW, TextureAtlas.T_ARROW,
                TextureAtlas.T_ARROW, TextureAtlas.T_ARROW};
        Sheet witherHead = sheet("/assets/mc26/entity/wither/wither.png");
        float[][] skullR = witherHead != null
                ? vanillaUV(witherHead, 0, 0, 8, 8, 8) : null;

        synchronized (SnowballEntity.LIVE) {
            for (SnowballEntity s : SnowballEntity.LIVE) {
                if (s.dead) continue;
                drawBox(framePv, s.x, s.y, s.z, 0f, 0, 0, 0,
                        0.2, 0.2, 0.2, snowTiles, bright, 0);
            }
        }
        synchronized (PillagerBolt.LIVE) {
            for (PillagerBolt b : PillagerBolt.LIVE) {
                if (b.dead) continue;
                float byaw = b.lastVX == 0 && b.lastVZ == 0 ? 0f
                        : (float) Math.atan2(-b.lastVX, -b.lastVZ);
                drawBox(framePv, b.x, b.y, b.z, byaw, 0, 0, 0,
                        0.08, 0.08, 0.5, boltTiles, bright, 0);
            }
        }
        if (skullR != null) {
            synchronized (WitherSkullEntity.LIVE) {
                for (WitherSkullEntity s : WitherSkullEntity.LIVE) {
                    if (s.dead) continue;
                    drawSheetBox(framePv, witherHead, skullR,
                            s.x, s.y, s.z, 0f, 0, 0, 0,
                            0.42, 0.42, 0.42, bright,
                            0.35f + 0.25f * (float) Math.sin(s.age * 18.0));
                }
            }
        }
    }

    /** Lead ropes: thin lead_knot-textured segments from the holder's hand
     *  to each tied mob's neck, plus the knot itself. */
    private void drawLeadLines() {
        if (!frameValid) return;
        Sheet knot = sheet("/assets/mc26/entity/lead_knot/lead_knot.png");
        if (knot == null) return;
        float bright = Math.max(0.35f, Math.min(1f, frameBright > 0 ? frameBright : 0.85f));
        float[][] knotR = wholeSheet(knot);
        Mob.pruneLive();
        java.util.List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (m.dead || m.dying || m.leadHolderId < 0) continue;
                double[] hand = MobSpawns.leadPos(m.leadHolderId);
                if (hand == null) continue;
                double nx = m.x, ny = m.y + m.height * 0.85, nz = m.z;
                drawLeadSegment(framePv, knot, knotR, hand[0], hand[1], hand[2],
                        nx, ny, nz, bright);
            }
        }
    }

    /** One stretched thin box between two points (the rope visual). */
    private void drawLeadSegment(Matrix4f pv, Sheet knot, float[][] knotR,
                                 double x0, double y0, double z0,
                                 double x1, double y1, double z1,
                                 float bright) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.05) return;
        float yaw = (float) Math.atan2(-dx, -dz);
        float pitch = (float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
        float mx = (float) ((x0 + x1) / 2.0);
        float my = (float) ((y0 + y1) / 2.0);
        float mz = (float) ((z0 + z1) / 2.0);
        model.translation(mx, my, mz)
                .rotateY(yaw)
                .rotateX(pitch)
                .scale(0.035f, 0.035f, (float) len);
        drawSheet(pv, knot, knotR, bright, 0);
        // knot at the mob's neck
        drawSheetBox(pv, knot, knotR, x1, y1, z1, yaw, 0, 0, 0,
                0.14, 0.14, 0.14, bright, 0);
    }

    // ---- 26.x QA probe scene --------------------------------------------------

    /** Probe mobs built once and repositioned every frame (never ticked). */
    private static Mob[] probeMobs = null;

    /**
     * QA-only scene (MOB_PROBE=1): poses the mobs the frozen "mobs" lineup
     * cannot show - villager, pillager, dolphin, axolotl and the three-
     * headed wither - in a small ring around the camera so screenshots can
     * verify their sheet models, proportions and head pivots (pair it with
     * MOB_HEAD_POSE for a fixed head pose). Purely cosmetic: the mobs are
     * never ticked, added to Game, or saved; without the env var this
     * draws nothing.
     */
    private void drawProbeScene() {
        if (!frameValid || !"1".equals(System.getenv("MOB_PROBE"))) return;
        if (probeMobs == null) {
            Mob villager = new Mob(Mob.Type.VILLAGER, 990001, 0, 0, 0);
            Mob pillager = new Mob(Mob.Type.PILLAGER, 990002, 0, 0, 0);
            Mob dolphin = new Mob(Mob.Type.DOLPHIN, 990003, 0, 0, 0);
            Mob axolotl = new Mob(Mob.Type.AXOLOTL, 990004, 0, 0, 0);
            Mob wither = new Mob(Mob.Type.WITHER, 990005, 0, 0, 0);
            wither.qaEndSpawnRamp();       // probe shows the bare-bones boss
            probeMobs = new Mob[] {villager, pillager, dolphin, axolotl, wither};
        }
        // five spokes around the camera, each mob facing the camera pose
        double[] angDeg = {0, 72, 144, 216, 288};
        double[] radius = {2.6, 2.6, 2.6, 2.6, 3.6};
        double ground = frameCamY - 1.62;          // approx ground under camera
        for (int i = 0; i < probeMobs.length; i++) {
            Mob m = probeMobs[i];
            double a = Math.toRadians(angDeg[i]);
            double mx = frameCamX + Math.sin(a) * radius[i];
            double mz = frameCamZ + Math.cos(a) * radius[i];
            m.x = mx;
            m.y = m.type == Mob.Type.WITHER ? ground + 1.4 : ground;
            m.z = mz;
            m.yaw = (float) Math.atan2(-(frameCamX - mx), -(frameCamZ - mz));
            m.age += 0.016;                        // keeps the breathing alive
            if (m.type == Mob.Type.VILLAGER) {
                drawVillager(framePv, m, mx, m.y, mz, m.yaw, 0.95f, 0, 0, 0);
            } else {
                drawR3Mob(framePv, m, mx, m.y, mz, m.yaw, 0.95f, 0, 0, 0);
            }
        }
    }

    public void dispose() {
        for (Mesh m : boxes.values()) {
            GL30.glDeleteVertexArrays(m.vao);
            GL15.glDeleteBuffers(m.vbo);
        }
        boxes.clear();
        for (Mesh m : sheetMeshes.values()) {
            GL30.glDeleteVertexArrays(m.vao);
            GL15.glDeleteBuffers(m.vbo);
        }
        sheetMeshes.clear();
        shader.dispose();
    }

    // ---- mesh building ----------------------------------------------------------

    /**
     * Cache key for one six-tile box. The old packed-byte key masked every
     * tile with & 0xFF, which aliased the variant mob tiles 256..362 (husk /
     * drowned / stray / mooshroom...) onto base tiles 0..106 - the same
     * byte-fold family as the held-item X bug. Tiles are 12 bits (atlas has
     * 4096 slots), so six of them need a proper exact key: a small
     * value-equal record instead of a packed long.
     */
    private static final class BoxKey {
        final int[] tiles;
        final int hash;
        BoxKey(int[] t) {
            tiles = new int[] {t[0], t[1], t[2], t[3], t[4], t[5]};
            hash = java.util.Arrays.hashCode(tiles);
        }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object o) {
            return o instanceof BoxKey k && java.util.Arrays.equals(tiles, k.tiles);
        }
    }

    private Mesh meshFor(int[] tiles) {
        return boxes.computeIfAbsent(new BoxKey(tiles), k -> buildBoxMesh(k.tiles));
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
