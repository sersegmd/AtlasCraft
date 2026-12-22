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
 * Texture spaces: game tiles live in the 64x64 block atlas; the R3 wave
 * items (trident, shield, fishing rod, dyes, fish, ...) bake their icons
 * into the SEPARATE atlas_items.png sheet (32x32 grid, ids resolved by
 * RealTiles.itemTileOf). Those ids are meaningless in the block atlas, so
 * {@link #drawItemSprite} resolves every inventory id through the item
 * registry and draws from whichever sheet backs that item.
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
        uniform float uNeon;
        out vec4 frag;
        void main() {
            vec4 t = texture(uAtlas, vUV);
            if (t.a < 0.1) discard;
            if (uNeon > 0.5) { frag = vec4(1.0, 0.0, 1.0, 1.0); return; }
            vec3 c = t.rgb * clamp(vShade * uBright, 0.03, 1.0);
            float d = distance(vWorld, uCam);
            float f = clamp((d - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            frag = vec4(mix(c, uFogColor, f), 1.0);
        }
        """;

    private static final class Mesh {
        final int vao, vbo, verts, texId;
        Mesh(int vao, int vbo, int verts, int texId) {
            this.vao = vao; this.vbo = vbo; this.verts = verts; this.texId = texId;
        }
    }

    private final Shader shader;
    private final TextureAtlas atlas;
    private final Map<Integer, Mesh> cubes = new HashMap<>();     // key: full block id
    private final Map<Integer, Mesh> sprites = new HashMap<>();   // block-atlas tiles, key: tile
    private final Map<Integer, Mesh> itemSprites = new HashMap<>(); // atlas_items tiles, key: tile
    private final Matrix4f mvp = new Matrix4f();

    // ---- Item icon sheet (atlas_items.png, RealTiles.ITEM_GRID grid) --------
    private int itemAtlasTex = 0;                    // 0 = not loaded, -1 = sheet absent
    private java.nio.ByteBuffer itemAtlasPixels;     // RGBA, row 0 = PNG top
    private int itemAtlasW, itemAtlasH;
    /** Inventory ids whose icon lives in atlas_items.png: id -> tile. */
    private Map<Integer, Integer> itemAtlasIds;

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

    /** True when the id is a non-block item in the W1-hybrid registry. Item
     *  ids interleave with block ids above 222 (skulls/signs 315+ vs the R3
     *  items), so membership in the item registry is the only reliable test. */
    private static boolean isItem(int id) {
        return com.mineclone.inventory.Items.def(id) != null;
    }

    /** True for a full cube block: placeable, per-face textured. Non-cube
     *  pseudo blocks (food, crops, plants) fall through to the flat icon. */
    private static boolean isCubeBlock(int id) {
        return !isItem(id) && Block.registered(id)
                && Block.by(id).shape == Block.SHAPE_CUBE
                && Block.by(id).texTop >= 0;
    }

    /**
     * Draws any inventory id: textured cube for full blocks, extruded
     *  sprite for everything else (items, torches, plants, food).
     *  W1: ids are plain ints; the item registry is checked FIRST so R3
     *  item ids (315+) never fold onto the block ids they share.
     */
    public void drawModel(Matrix4f model, int id, float bright) {
        if (id == 0) return;
        if (isCubeBlock(id)) {
            drawCube(model, id, bright);
        } else {
            drawItemSprite(model, id, bright);
        }
    }

    public void drawCube(Matrix4f model, int blockId, float bright) {
        Mesh m = cubes.computeIfAbsent(blockId, k -> buildCube(blockId));
        draw(m, model, bright);
    }

    /**
     * Draws an extruded sprite for a BLOCK-ATLAS tile (T_* constants from
     * TextureAtlas: arrows, torch, bow pull stages, plant icons...).
     * Culling is ON: the mirrored back quad stays hidden from the front, so
     * the sprite's see-through holes no longer reveal a mirrored ghost of
     * the art (the "crossed X" held-item artifact).
     */
    public void drawSprite(Matrix4f model, int tile, float bright) {
        if (tile < 0) return;
        Mesh m = sprites.computeIfAbsent(tile, t -> buildSprite(t, false));
        draw(m, model, bright);
    }

    /** Horizontally mirrored extruded sprite (vanilla first-person tools:
     *  handle toward bottom-right, head up-left). Implemented as a true
     *  reflection: the normal mesh drawn with a scale(-1,1,1) matrix and
     *  the front-face winding flipped, so front/back/walls all stay
     *  consistent. */
    public void drawSpriteMirror(Matrix4f model, int tile, float bright) {
        if (tile < 0) return;
        Mesh m = sprites.computeIfAbsent(tile, t -> buildSprite(t, false));
        draw(m, mirrorAroundCenter(model, 1f), bright, true);
    }

    /** Reflects a pose around the sprite's local center (x = 0.5 of the
     *  unit sprite), so the mirrored draw stays anchored at the same
     *  hand position: model * T(0.5) * S(-sx,1,1) * T(-0.5). */
    private static Matrix4f mirrorAroundCenter(Matrix4f model, float sx) {
        return new Matrix4f(model)
                .translate(0.5f, 0f, 0f)
                .scale(-sx, 1f, 1f)
                .translate(-0.5f, 0f, 0f);
    }

    /**
     * Draws the flat sprite of any inventory id, resolving the texture
     * space through the item registry: R3 wave items (trident, shield,
     * fishing rod, dyes, fish, discs...) bake their icons into the separate
     * atlas_items.png sheet and MUST be sampled there - their tile ids are
     * garbage in the block atlas. Legacy T_* items stay on the block atlas.
     */
    /** QA aid: log held-item texture resolution when HELD_DEBUG is set. */
    static final boolean HELD_DEBUG = System.getenv("HELD_DEBUG") != null;
    /** TEMP DIAGNOSTIC: which faces to emit in buildSprite (front|frontback|full). */
    static final String HELD_FACE = System.getenv("HELD_FACE") != null ? System.getenv("HELD_FACE") : "full";

    public void drawItemSprite(Matrix4f model, int id, float bright) {
        drawItemSprite(model, id, bright, false);
    }

    public void drawItemSprite(Matrix4f model, int id, float bright, boolean mirror) {
        if (id == 0) return;
        com.mineclone.inventory.Items.Item it = com.mineclone.inventory.Items.def(id);
        if (it != null) {
            // SHIELD: real_tiles maps it to the shield_base ENTITY texture
            // region (a near-solid light-gray 16x16 square, 255/256 opaque),
            // so the extruded icon reads as a blank white "map" in the hand.
            // Compose the real shield art instead: the vanilla shield entity
            // sheet (base shape + border outline) as one extruded sprite.
            if (id == com.mineclone.inventory.Items.SHIELD && ensureShieldTex() > 0) {
                draw(shieldMesh(), model, bright);
                return;
            }
            int tile = itemAtlasTileFor(id, it);
            if (HELD_DEBUG) System.out.println("[held] id=" + id + " (" + it.name
                    + ") itemSheetTile=" + tile + " sprite=" + it.sprite + " mirror=" + mirror);
            if (tile >= 0 && ensureItemAtlas() > 0) {
                Mesh m = itemSprites.computeIfAbsent(tile, t -> buildSprite(t, true));
                if (mirror) {
                    draw(m, mirrorAroundCenter(model, 1f), bright, true);
                } else {
                    draw(m, model, bright);
                }
                return;
            }
            // block-atlas fallback (sheet absent): the T_* id, graceful
            if (mirror) drawSpriteMirror(model, it.sprite, bright);
            else drawSprite(model, it.sprite, bright);
            return;
        }
        // registered block without a cube model (plants, crops, torch,
        // fluids...): flat icon from its block atlas texIcon tile
        if (mirror) drawSpriteMirror(model, com.mineclone.inventory.Items.iconTile(id), bright);
        else drawSprite(model, com.mineclone.inventory.Items.iconTile(id), bright);
    }

    /**
     * atlas_items.png tile for an item id, or -1 when the item is backed by
     * a block-atlas T_* tile. A name match in real_tiles.json only counts
     * when it agrees with the registered sprite id - the two sheets overlap
     * numerically (iron_pickaxe is 59 in the block atlas, 11 in the item
     * sheet), so the registry value is the tie-breaker.
     */
    private static int itemAtlasTileFor(int id, com.mineclone.inventory.Items.Item it) {
        Map<Integer, Integer> map = itemAtlasIds();
        Integer tile = map.get(id);
        return tile != null ? tile : -1;
    }

    private static Map<Integer, Integer> itemAtlasIdsCache;

    /** id -> atlas_items tile for every item whose registered sprite agrees
     *  with its real_tiles.json game_items entry. Built once, lazily. */
    private static synchronized Map<Integer, Integer> itemAtlasIds() {
        if (itemAtlasIdsCache != null) return itemAtlasIdsCache;
        Map<Integer, Integer> out = new HashMap<>();
        Map<String, int[]> sheet = RealTiles.allItems();
        for (int id = 0; id <= 2048; id++) {
            com.mineclone.inventory.Items.Item it = com.mineclone.inventory.Items.def(id);
            if (it == null) continue;
            int[] t = sheet.get(it.name.toLowerCase().replace(' ', '_'));
            if (t != null && t.length > 0 && t[0] == it.sprite) out.put(id, t[0]);
        }
        itemAtlasIdsCache = out;
        return out;
    }

    // ---- R3-B held-item special cases ----------------------------------------
    //  New-wave items (trident/crossbow/shield/elytra/fishing rod) get their
    //  baked icons through atlas_items.png and draw as extruded sprites via
    //  drawItemSprite; drawHeld only tweaks the per-item proportions so the
    //  long trident / wide shield read correctly in the hand.

    /** Per-id held-model scale tweaks (x = along the sprite width).
     *  SHIELD is deliberately NOT widened here: its art is the composed
     *  vanilla shield sheet (see drawItemSprite) which already carries the
     *  broad shield proportion - stretching the old white square 1.5x was
     *  part of the "giant blank quad" held-shield artifact. */
    private static float heldScaleX(int id) {
        return switch (id) {
            case com.mineclone.inventory.Items.TRIDENT -> 1.35f;   // long pole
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

    /** {@link #drawHeld} with a horizontally mirrored sprite (tools).
     *  Items only; cube blocks fall back to the normal path. */
    public void drawHeldMirror(Matrix4f model, int id, float bright) {
        if (id == 0) return;
        if (isCubeBlock(id)) { drawHeld(model, id, bright); return; }
        float sx = heldScaleX(id);
        Matrix4f m = mirrorAroundCenter(model, sx);
        com.mineclone.inventory.Items.Item it = com.mineclone.inventory.Items.def(id);
        if (it != null) {
            int tile = itemAtlasTileFor(id, it);
            if (tile >= 0 && ensureItemAtlas() > 0) {
                Mesh mesh = itemSprites.computeIfAbsent(tile, t -> buildSprite(t, true));
                draw(mesh, m, bright, true);
                return;
            }
            Mesh mesh = sprites.computeIfAbsent(it.sprite, t -> buildSprite(t, false));
            draw(mesh, m, bright, true);
            return;
        }
        int bt = com.mineclone.inventory.Items.iconTile(id);
        if (bt >= 0) {
            Mesh mesh = sprites.computeIfAbsent(bt, t -> buildSprite(t, false));
            draw(mesh, m, bright, true);
        }
    }

    private void draw(Mesh m, Matrix4f model, float bright) {
        draw(m, model, bright, false);
    }

    private void draw(Mesh m, Matrix4f model, float bright, boolean mirrored) {
        shader.use();
        shader.set("uBright", bright);
        shader.set("uNeon", System.getenv("HELD_NEON") != null ? 1f : 0f);
        shader.setMat4("uModel", model);
        // re-bind the texture: other renderers (Steve skin) share unit 0
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, m.texId);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        // a scale(-1,1,1) reflection flips triangle orientation: switch the
        // front-face convention so the mirrored sprite still culls correctly
        GL11.glFrontFace(mirrored ? GL11.GL_CW : GL11.GL_CCW);
        GL30.glBindVertexArray(m.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, m.verts);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glFrontFace(GL11.GL_CCW);
        GL30.glBindVertexArray(0);
    }

    public void end() {
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL30.glBindVertexArray(0);
    }

    // ---- Composed shield art (vanilla shield entity sheets) -------------------
    //  The shield's atlas_items icon (real_tiles "shield") is the near-solid
    //  16x16 shield_base ENTITY region, so the extruded held shield rendered
    //  as a blank white "map" quad. The real shield art lives in the vanilla
    //  shield entity sheets: the unwrapped box has its FRONT face at the
    //  12x20 rect (2,2)-(14,22) (pw=12, ph=20, pd=2 unwrap). We composite
    //  wooden face (shield_base_nopattern) + metal frame (shield_base) into
    //  that rect and extrude it like any other held sprite.

    private static final String SHIELD_SHEET_DIR = "/assets/mc26/entity/shield/";
    private static final int SHIELD_FACE_U = 2, SHIELD_FACE_V = 2;
    private static final int SHIELD_FACE_W = 12, SHIELD_FACE_H = 20;

    private int shieldTex = 0;                       // 0 = not loaded, -1 = absent
    private java.nio.ByteBuffer shieldPixels;        // RGBA, row 0 = art TOP (PNG order)
    private int shieldW, shieldH;
    private Mesh shieldMeshCache;

    /**
     * Builds the held-shield texture: the vanilla shield_base face (white
     * plate + gray metal frame) topped with the dark border outline and a
     * wooden handle patch below, matching the classic held-shield look.
     * Returns the GL texture id, or -1 when the sheets are missing.
     */
    private synchronized int ensureShieldTex() {
        if (shieldTex != 0) return shieldTex;
        int[] wh = new int[2];
        java.nio.ByteBuffer base = SpriteTexture.loadPixels(
                SHIELD_SHEET_DIR + "shield_base.png", wh);
        if (base == null) { shieldTex = -1; return shieldTex; }
        int sw = wh[0];
        int[] wh2 = new int[2];
        java.nio.ByteBuffer border = SpriteTexture.loadPixels(
                SHIELD_SHEET_DIR + "border.png", wh2);
        int bw = wh2 != null ? wh2[0] : 0;
        // handle source: the brown strip right of the plate (x 16..19)
        java.nio.ByteBuffer wood = SpriteTexture.loadPixels(
                SHIELD_SHEET_DIR + "shield_base_nopattern.png", new int[2]);
        int w = SHIELD_FACE_W, h = SHIELD_FACE_H + 6;   // plate + handle rows
        java.nio.ByteBuffer face = MemoryUtil.memAlloc(w * h * 4);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int o = (y * w + x) * 4;
                int r, g, b, a;
                if (y < SHIELD_FACE_H) {
                    int i = ((SHIELD_FACE_V + y) * sw + SHIELD_FACE_U + x) * 4;
                    r = base.get(i) & 0xFF; g = base.get(i + 1) & 0xFF;
                    b = base.get(i + 2) & 0xFF; a = base.get(i + 3) & 0xFF;
                    // dark border outline composited over the plate
                    if (border != null) {
                        int j = ((SHIELD_FACE_V + y) * bw + SHIELD_FACE_U + x) * 4;
                        int ba = border.get(j + 3) & 0xFF;
                        if (ba > 64) {
                            r = border.get(j) & 0xFF; g = border.get(j + 1) & 0xFF;
                            b = border.get(j + 2) & 0xFF; a = ba;
                        }
                    }
                } else {
                    // wooden handle: 4-wide patch centered under the plate
                    if (x >= 4 && x <= 7 && wood != null) {
                        int hy = 4 + (y - SHIELD_FACE_H);   // brown strip rows
                        int i = (hy * sw + 16 + (x - 4)) * 4;
                        r = wood.get(i) & 0xFF; g = wood.get(i + 1) & 0xFF;
                        b = wood.get(i + 2) & 0xFF; a = wood.get(i + 3) & 0xFF;
                    } else {
                        r = 0; g = 0; b = 0; a = 0;
                    }
                }
                face.put(o, (byte) r).put(o + 1, (byte) g)
                    .put(o + 2, (byte) b).put(o + 3, (byte) a);
            }
        }
        shieldPixels = face;
        shieldW = w;
        shieldH = h;
        shieldTex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, shieldTex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, face);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
        java.nio.FloatBuffer borderCol = floatColor(0, 0, 0, 0);
        GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL13.GL_TEXTURE_BORDER_COLOR, borderCol);
        MemoryUtil.memFree(borderCol);
        System.out.println("[items] shield art composed from the vanilla shield sheets ("
                + w + "x" + h + " face rect)");
        return shieldTex;
    }

    private Mesh shieldMesh() {
        if (shieldMeshCache == null) {
            shieldMeshCache = buildSpritePixels(shieldPixels, shieldW, shieldH, shieldTex);
        }
        return shieldMeshCache;
    }

    /**
     * Extruded sprite mesh for a WHOLE-image texture (not an atlas tile):
     * front quad + mirrored back + silhouette walls, identical conventions
     * to {@link #buildSprite} but the image spans the unit quad and its UVs
     * run over the full texture. pixels row 0 = art TOP (PNG order); the
     * mesh is built v-up, so the art lands upright.
     */
    private Mesh buildSpritePixels(java.nio.ByteBuffer px, int w, int h, int texId) {
        float d = SPRITE_THICKNESS;
        float z0 = -d / 2f, z1 = d / 2f;
        java.util.List<float[]> tris = new java.util.ArrayList<>();
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        // front face (+Z): u right, v up (PNG top row = v 1)
        float[][] front = {
                {0f, 0f, z1, 0f, 1f, 1.0f},
                {1f, 0f, z1, 1f, 1f, 1.0f},
                {1f, 1f, z1, 1f, 0f, 1.0f},
                {0f, 1f, z1, 0f, 0f, 1.0f}};
        for (int[] t : tri) for (int k : t) tris.add(front[k]);
        // back face (-Z), mirrored u so the art reads correctly from behind
        float[][] back = {
                {1f, 0f, z0, 0f, 1f, 0.8f},
                {0f, 0f, z0, 1f, 1f, 0.8f},
                {0f, 1f, z0, 1f, 0f, 0.8f},
                {1f, 1f, z0, 0f, 0f, 0.8f}};
        for (int[] t : tri) for (int k : t) tris.add(back[k]);

        // silhouette walls from the pixel alpha; ay = art row from BOTTOM
        float sh = 0.55f;
        for (int ay = 0; ay < h; ay++) {
            int rowTop = h - 1 - ay;              // PNG row (top-down)
            for (int ax = 0; ax < w; ax++) {
                int a = px.get((rowTop * w + ax) * 4 + 3) & 0xFF;
                if (a < 64) continue;
                boolean leftEdge = ax == 0 || (px.get((rowTop * w + ax - 1) * 4 + 3) & 0xFF) < 64;
                boolean rightEdge = ax == w - 1 || (px.get((rowTop * w + ax + 1) * 4 + 3) & 0xFF) < 64;
                boolean downEdge = ay == 0 || (px.get(((rowTop + 1) * w + ax) * 4 + 3) & 0xFF) < 64;
                boolean upEdge = ay == h - 1 || (px.get(((rowTop - 1) * w + ax) * 4 + 3) & 0xFF) < 64;
                float xa = ax / (float) w, xb = (ax + 1) / (float) w;
                float ya = ay / (float) h, yb = (ay + 1) / (float) h;
                // art row ay (bottom-up) maps to v = 1 - rowTop/h .. 1 - (rowTop-1)/h
                float va = 1f - (rowTop + 1) / (float) h;
                float vb = 1f - rowTop / (float) h;
                if (leftEdge)  addWall(tris, xa, ya, xa, yb, va, vb, xa, xa, sh);
                if (rightEdge) addWall(tris, xb, yb, xb, ya, va, vb, xb, xb, sh);
                if (downEdge)  addWall(tris, xb, ya, xa, ya, va, va, xa, xb, sh);
                if (upEdge)    addWall(tris, xa, yb, xb, yb, vb, vb, xa, xb, sh);
            }
        }
        float[] out = new float[tris.size() * 6];
        int i = 0;
        for (float[] v : tris) {
            out[i++] = v[0]; out[i++] = v[1]; out[i++] = v[2];
            out[i++] = v[3]; out[i++] = v[4]; out[i++] = v[5];
        }
        return upload(out, texId);
    }

    public void dispose() {
        for (Mesh m : cubes.values()) destroy(m);
        for (Mesh m : sprites.values()) destroy(m);
        for (Mesh m : itemSprites.values()) destroy(m);
        if (shieldMeshCache != null) destroy(shieldMeshCache);
        shieldMeshCache = null;
        if (shieldTex > 0) GL11.glDeleteTextures(shieldTex);
        shieldTex = 0;
        if (shieldPixels != null) { MemoryUtil.memFree(shieldPixels); shieldPixels = null; }
        cubes.clear();
        sprites.clear();
        itemSprites.clear();
        if (itemAtlasTex > 0) GL11.glDeleteTextures(itemAtlasTex);
        itemAtlasTex = 0;
        if (itemAtlasPixels != null) { MemoryUtil.memFree(itemAtlasPixels); itemAtlasPixels = null; }
        shader.dispose();
    }

    private static void destroy(Mesh m) {
        GL30.glDeleteVertexArrays(m.vao);
        GL15.glDeleteBuffers(m.vbo);
    }

    private static Mesh upload(float[] verts, int texId) {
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
        return new Mesh(vao, vbo, verts.length / 6, texId);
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
        return upload(out, atlas.textureId());
    }

    // ---- Extruded sprite mesh ----------------------------------------------------
    // Front/back quads cover the whole tile (alpha-tested); side walls are
    // emitted only around the opaque silhouette so the edges read solid.
    // All faces wind OUTWARD: with back-face culling the front face shows
    // from the front and the mirrored back face from behind, and the
    // sprite's transparent holes stay see-through (classic behaviour)
    // instead of doubling the art into a mirrored X.
    //
    // Both texture spaces are addressed v-up after the item sheet is
    // flipped at load time: v0 = art bottom edge, mesh y = 1 = art top.

    private Mesh buildSprite(int tile, boolean itemAtlas) {
        float u0, v0, du, dv;
        int texId;
        if (itemAtlas) {
            texId = ensureItemAtlas();
            if (texId <= 0 || itemAtlasPixels == null) {
                // sheet absent: caller already fell back to the block atlas
                return buildSprite(tile, false);
            }
            // the GL copy of atlas_items.png is art-bottom-up (flipped at
            // load), so it maps exactly like the block atlas - but the
            // flip reversed the sheet's tile-grid rows
            int gridRows = itemAtlasH / RealTiles.TILE;
            int col = tile % RealTiles.ITEM_GRID;
            int row = gridRows - 1 - (tile / RealTiles.ITEM_GRID);
            u0 = col * (float) RealTiles.TILE / itemAtlasW;
            v0 = row * (float) RealTiles.TILE / itemAtlasH;
            du = (float) RealTiles.TILE / itemAtlasW;
            dv = (float) RealTiles.TILE / itemAtlasH;
        } else {
            texId = atlas.textureId();
            float[] r = atlas.uv(tile);
            u0 = r[0]; v0 = r[1]; du = r[2]; dv = r[3];
        }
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
        if (!HELD_FACE.equals("none")) {
            for (int[] t : tri) {
                for (int k : t) tris.add(front[k]);
            }
        }
        if (HELD_DEBUG) System.out.println("[uv] tile=" + tile + " u0=" + u0 + " v0=" + v0 + " du=" + du + " dv=" + dv);

        // back face (-Z), mirrored so the sprite reads correctly from behind
        float[][] back = {
                {1f, 0f, z0, u0 + e,      v0 + e,      0.8f},
                {0f, 0f, z0, u0 + du - e, v0 + e,      0.8f},
                {0f, 1f, z0, u0 + du - e, v0 + dv - e, 0.8f},
                {1f, 1f, z0, u0 + e,      v0 + dv - e, 0.8f}};
        if (HELD_FACE.equals("full") || HELD_FACE.equals("frontback")) {
            for (int[] t : tri) {
                for (int k : t) tris.add(back[k]);
            }
        }

        // side walls around the opaque silhouette (per-pixel boundary quads)
        boolean emitWalls = HELD_FACE.equals("full");
        int pxW = RealTiles.TILE;
        float pw = du / RealTiles.TILE, ph = dv / RealTiles.TILE;
        for (int y = 0; y < RealTiles.TILE; y++) {
            for (int x = 0; x < RealTiles.TILE; x++) {
                if (alpha(tile, x, y, itemAtlas) < 64) continue;
                float xa = x / (float) RealTiles.TILE, xb = (x + 1) / (float) RealTiles.TILE;
                float ya = y / (float) RealTiles.TILE, yb = (y + 1) / (float) RealTiles.TILE;
                float ua = u0 + x * pw, ub = ua + pw;
                // texture v range of this art row (y = 0 = art bottom)
                float va = v0 + y * ph, vb = va + ph;
                boolean leftT  = x == 0 || alpha(tile, x - 1, y, itemAtlas) < 64;
                boolean rightT = x == pxW - 1 || alpha(tile, x + 1, y, itemAtlas) < 64;
                boolean downT  = y == 0 || alpha(tile, x, y - 1, itemAtlas) < 64;
                boolean upT    = y == pxW - 1 || alpha(tile, x, y + 1, itemAtlas) < 64;
                float sh = 0.55f;
                if (!emitWalls) continue;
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
        return upload(out, texId);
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

    /** Alpha of one art pixel; y = 0 is the art's BOTTOM row for both
     *  sheets (the item sheet's pixel store is flipped at load time). */
    private int alpha(int tile, int px, int py, boolean itemAtlas) {
        if (px < 0 || px >= RealTiles.TILE || py < 0 || py >= RealTiles.TILE) return 0;
        if (!itemAtlas) return atlas.pixelAt(tile, px, py)[3];
        if (itemAtlasPixels == null) return 0;
        int gridRows = itemAtlasH / RealTiles.TILE;
        int row = gridRows - 1 - (tile / RealTiles.ITEM_GRID);   // load flip
        int i = (row * RealTiles.TILE + py) * itemAtlasW
                + (tile % RealTiles.ITEM_GRID) * RealTiles.TILE + px;
        return itemAtlasPixels.get(i * 4 + 3) & 0xFF;
    }

    /**
     * Loads atlas_items.png (the baked vanilla item icon sheet used by the
     * R3 wave) and uploads it as this renderer's second texture. Headless
     * and lazy: runs on the first R3 item sprite draw. Returns the GL
     * texture id, or -1 when the sheet is absent (callers keep the
     * procedural block-atlas art).
     */
    private int ensureItemAtlas() {
        if (itemAtlasTex != 0) return itemAtlasTex;
        try (java.io.InputStream in = TextureAtlas.class.getResourceAsStream(RealTiles.ITEM_ATLAS)) {
            if (in == null) {
                System.out.println("[items] no atlas_items.png - R3 icons fall back to the block atlas");
                itemAtlasTex = -1;
                return itemAtlasTex;
            }
            byte[] png = in.readAllBytes();
            java.nio.ByteBuffer buf = MemoryUtil.memAlloc(png.length);
            buf.put(png).flip();
            int[] w = new int[1], h = new int[1], ch = new int[1];
            java.nio.ByteBuffer img = org.lwjgl.stb.STBImage.stbi_load_from_memory(buf, w, h, ch, 4);
            MemoryUtil.memFree(buf);
            if (img == null) {
                System.out.println("[items] atlas_items.png unreadable: "
                        + org.lwjgl.stb.STBImage.stbi_failure_reason());
                itemAtlasTex = -1;
                return itemAtlasTex;
            }
            itemAtlasW = w[0];
            itemAtlasH = h[0];
            // Flip the sheet into art-bottom-up row order (row 0 = bottom of
            // each 16px tile) so alpha() can address art rows the same way
            // it does for the v-up block atlas.
            java.nio.ByteBuffer flipped = MemoryUtil.memAlloc(w[0] * h[0] * 4);
            for (int row = 0; row < h[0]; row++) {
                int srcOff = row * w[0] * 4;
                int dstOff = (h[0] - 1 - row) * w[0] * 4;
                for (int k = 0; k < w[0] * 4; k++) {
                    flipped.put(dstOff + k, img.get(srcOff + k));
                }
            }
            org.lwjgl.stb.STBImage.stbi_image_free(img);
            itemAtlasPixels = flipped;
            itemAtlasTex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, itemAtlasTex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, itemAtlasW, itemAtlasH, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, itemAtlasPixels);
            // The flipped store makes the GL copy v-up per art tile (like
            // the block atlas); buildSprite compensates for the reversed
            // tile-grid rows when computing tile UVs.
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
            java.nio.FloatBuffer border = floatColor(0, 0, 0, 0);
            GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL13.GL_TEXTURE_BORDER_COLOR, border);
            MemoryUtil.memFree(border);
            System.out.println("[items] atlas_items.png loaded (" + itemAtlasW + "x" + itemAtlasH + ")");
            return itemAtlasTex;
        } catch (Throwable t) {
            System.out.println("[items] atlas_items.png load failed: " + t);
            itemAtlasTex = -1;
            return itemAtlasTex;
        }
    }

    private static java.nio.FloatBuffer floatColor(float r, float g, float b, float a) {
        java.nio.FloatBuffer fb = MemoryUtil.memAllocFloat(4);
        fb.put(r).put(g).put(b).put(a).flip();
        return fb;
    }
}
