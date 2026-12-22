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

/**
 * Renders the classic blocky Steve character: six textured body parts
 * (head, body, two arms, two legs) plus the vanilla second layer
 * (hat/jacket/sleeves/pants overlays), all as hierarchical parts rotating
 * around their joint pivots.
 *
 * Coordinate contract (matches the whole engine):
 *  - Model front = -Z (same as yaw=0 lookDir), up = +Y, right hand = +X.
 *  - Parts are positioned by translate-rotateY(bodyYaw) from the entity's
 *    feet position, exactly like EntityRenderer.drawBox, so the character
 *    shares one orientation convention with the world, camera and mobs.
 *  - Winding CCW-from-outside, back-face culling on (CharacterMesh).
 *  - Positive limb rotateX swings the limb toward the model front (-Z);
 *    positive head rotateX looks up (same sign as player.pitch).
 *
 * Also renders the first-person right hand + held item (classic hand
 * overlay, drawn with a depth-cleared projection-only pass so the arm can
 * never clip into world geometry). Held blocks render as textured mini
 * cubes and held tools/items as extruded flat sprites (via ItemRenderer).
 */
public final class CharacterRenderer {
    public static final float ARM_LEN = 12 * CharacterMesh.PX; // 0.75m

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
        uniform float uTexSize;
        uniform float uBright;
        uniform float uFlash;
        uniform float uSolid;      // 1 = untextured armor shell colored by uTint
        uniform vec3 uTint;
        uniform vec3 uFogColor;
        uniform float uFogStart;
        uniform float uFogEnd;
        uniform vec3 uCam;
        out vec4 frag;
        void main() {
            vec3 c;
            if (uSolid > 0.5) {
                c = uTint * clamp(vShade * uBright, 0.02, 1.0);
            } else {
                vec4 t = texture(uTex, vUV / uTexSize);
                if (t.a < 0.5) discard;               // cutout for the overlay layer
                c = t.rgb * clamp(vShade * uBright, 0.02, 1.0);
            }
            c = mix(c, vec3(0.75, 0.10, 0.08), uFlash * 0.55);
            float d = distance(vWorld, uCam);
            float f = clamp((d - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            frag = vec4(mix(c, uFogColor, f), 1.0);
        }
        """;

    /** Per-frame animation angles for one character (radians). */
    public static final class Pose {
        public float bodyYaw;        // torso facing (world radians)
        public float headYawOff;     // head yaw - body yaw
        public float headPitch;      // + = looking up (same sign as player.pitch)
        public float bodyPitch;      // raw rotateX around the hips (+ = lean back)
        public float rightArmX;      // + = swings toward the model front
        public float rightArmZ;
        public float leftArmX;
        public float leftArmZ;
        public float rightLegX;
        public float leftLegX;
        public float swing;          // 0..1 attack/mine swing progress (0 = none)
        public int heldBlock = -1;   // held inventory id (block OR item; -1 = bare hand) - W1: was byte
        /** Worn armor ids per slot (0 helmet, 1 chest, 2 legs, 3 boots; 0 = none). */
        public final int[] armor = new int[4];
    }

    private enum Part {
        HEAD(false), HAT(true),
        BODY(false), JACKET(true),
        RIGHT_ARM(false), RIGHT_SLEEVE(true),
        LEFT_ARM(false), LEFT_SLEEVE(true),
        RIGHT_LEG(false), RIGHT_PANTS(true),
        LEFT_LEG(false), LEFT_PANTS(true),
        // armor shells (solid-tinted boxes, one per visible armor piece)
        ARMOR_HELMET(true), ARMOR_CHEST(true),
        ARMOR_SLEEVE_R(true), ARMOR_SLEEVE_L(true),
        ARMOR_LEG_R(true), ARMOR_LEG_L(true),
        ARMOR_BOOT_R(true), ARMOR_BOOT_L(true);

        final boolean overlay;
        int vao, vbo;
        Part(boolean overlay) { this.overlay = overlay; }
    }

    private final Shader shader;
    private final TextureAtlas atlas;
    private final int skinTex;
    private final ItemRenderer itemRenderer;
    private final Matrix4f model = new Matrix4f();
    private final Matrix4f base = new Matrix4f();
    private final Matrix4f tmp = new Matrix4f();
    private final org.joml.Vector3f handPos = new org.joml.Vector3f();

    public CharacterRenderer(TextureAtlas atlas, SkinTexture skin, ItemRenderer itemRenderer) {
        this.atlas = atlas;
        this.skinTex = skin.textureId();
        this.itemRenderer = itemRenderer;
        shader = new Shader(VS, FS);
        for (Part p : Part.values()) {
            uploadPart(p, CharacterMesh.build(boxOf(p)));
        }
    }

    private static CharacterMesh.Box boxOf(Part p) {
        return switch (p) {
            case HEAD -> CharacterMesh.head();
            case HAT -> CharacterMesh.hat();
            case BODY -> CharacterMesh.bodyPivot();
            case JACKET -> CharacterMesh.jacket();
            case RIGHT_ARM -> CharacterMesh.rightArm();
            case RIGHT_SLEEVE -> CharacterMesh.rightSleeve();
            case LEFT_ARM -> CharacterMesh.leftArm();
            case LEFT_SLEEVE -> CharacterMesh.leftSleeve();
            case RIGHT_LEG -> CharacterMesh.rightLeg();
            case RIGHT_PANTS -> CharacterMesh.rightPants();
            case LEFT_LEG -> CharacterMesh.leftLeg();
            case LEFT_PANTS -> CharacterMesh.leftPants();
            case ARMOR_HELMET -> CharacterMesh.armorHelmet();
            case ARMOR_CHEST -> CharacterMesh.armorChest();
            case ARMOR_SLEEVE_R -> CharacterMesh.armorSleeveRight();
            case ARMOR_SLEEVE_L -> CharacterMesh.armorSleeveLeft();
            case ARMOR_LEG_R -> CharacterMesh.armorLegRight();
            case ARMOR_LEG_L -> CharacterMesh.armorLegLeft();
            case ARMOR_BOOT_R -> CharacterMesh.armorBootRight();
            case ARMOR_BOOT_L -> CharacterMesh.armorBootLeft();
        };
    }

    private static void uploadPart(Part p, float[] verts) {
        FloatBuffer buf = MemoryUtil.memAllocFloat(verts.length);
        buf.put(verts).flip();
        p.vao = GL30.glGenVertexArrays();
        p.vbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(p.vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, p.vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 24, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 24, 12);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 1, GL11.GL_FLOAT, false, 24, 20);
        GL30.glBindVertexArray(0);
        MemoryUtil.memFree(buf);
    }

    private void bindSkin() {
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, skinTex);
        shader.set("uTex", 0);
        shader.set("uTexSize", (float) SkinTexture.SIZE);
    }

    private void bindAtlas() {
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas.textureId());
        shader.set("uTex", 0);
        shader.set("uTexSize", (float) TextureAtlas.SIZE);
    }

    // ---- World-space character ------------------------------------------------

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
        shader.set("uSolid", 0f);
        bindSkin();
    }

    /**
     * Draws one Steve at feet position (x,y,z). Brightness should come from
     * the world light at the character's position (Game.mobBrightness).
     */
    public void drawPlayer(Pose pose, double x, double y, double z,
                           float bright, float flash) {
        shader.use();
        shader.set("uBright", bright);
        shader.set("uFlash", flash);
        // Feet -> torso facing, then the classic 15/16 model scale.
        base.translation((float) x, (float) y, (float) z)
            .rotateY(pose.bodyYaw)
            .scale(CharacterMesh.MODEL_SCALE);

        drawPart(Part.BODY, pose, 0, 12 * CharacterMesh.PX, 0);
        drawPart(Part.RIGHT_ARM, pose, 5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0);
        drawPart(Part.LEFT_ARM, pose, -5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0);
        drawPart(Part.RIGHT_LEG, pose, 1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0);
        drawPart(Part.LEFT_LEG, pose, -1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0);

        drawHead(pose);
        drawArmor(pose);
        drawHeldBlock(pose, bright, flash);

        // Overlay (second skin layer) shells on top of the base parts.
        drawPart(Part.JACKET, pose, 0, 12 * CharacterMesh.PX, 0);
        drawPart(Part.RIGHT_SLEEVE, pose, 5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0);
        drawPart(Part.LEFT_SLEEVE, pose, -5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0);
        drawPart(Part.RIGHT_PANTS, pose, 1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0);
        drawPart(Part.LEFT_PANTS, pose, -1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0);
        drawHat(pose);
    }

    private void drawHead(Pose pose) {
        model.set(base)
                .translate(0, 24 * CharacterMesh.PX, 0)
                .rotateY(pose.headYawOff)
                .rotateX(pose.headPitch);
        shader.setMat4("uModel", model);
        GL30.glBindVertexArray(Part.HEAD.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    private void drawHat(Pose pose) {
        model.set(base)
                .translate(0, 24 * CharacterMesh.PX, 0)
                .rotateY(pose.headYawOff)
                .rotateX(pose.headPitch);
        shader.setMat4("uModel", model);
        GL30.glBindVertexArray(Part.HAT.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    // ---- Worn armor (classic visible armor layer) ------------------------------

    /** Tint per armor material: leather, iron, gold, diamond. */
    private static final float[][] ARMOR_TINT = {
            {0.62f, 0.42f, 0.26f},   // leather
            {0.80f, 0.80f, 0.83f},   // iron
            {0.90f, 0.68f, 0.22f},   // gold
            {0.30f, 0.85f, 0.78f},   // diamond
    };

    /**
     * Draws the worn armor pieces as solid-tinted shells over the body
     * (helmet, chestplate + sleeves, leggings, boots), each following the
     * joint motion of the part it covers. No-op when nothing is worn.
     */
    private void drawArmor(Pose pose) {
        boolean any = false;
        for (int a : pose.armor) {
            if (a != 0) { any = true; break; }
        }
        if (!any) return;
        bindAtlas();
        shader.set("uSolid", 1f);
        for (int slot = 0; slot < 4; slot++) {
            int id = pose.armor[slot];
            if (id == 0) continue;
            int u = id;
            int dh = com.mineclone.inventory.Items.DIAMOND_HELMET;
            int gh = com.mineclone.inventory.Items.GOLD_HELMET;
            int ih = com.mineclone.inventory.Items.IRON_HELMET;
            float[] tint = ARMOR_TINT[u >= dh ? 3 : u >= gh ? 2 : u >= ih ? 1 : 0];
            shader.set("uTint", tint[0], tint[1], tint[2]);
            switch (slot) {
                case 0 -> {          // helmet follows the head joints
                    model.set(base)
                            .translate(0, 24 * CharacterMesh.PX, 0)
                            .rotateY(pose.headYawOff)
                            .rotateX(pose.headPitch);
                    shader.setMat4("uModel", model);
                    GL30.glBindVertexArray(Part.ARMOR_HELMET.vao);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
                }
                case 1 -> {          // chestplate: torso + both sleeves
                    model.set(base)
                            .translate(0, 12 * CharacterMesh.PX, 0)
                            .rotateX(pose.bodyPitch);
                    shader.setMat4("uModel", model);
                    GL30.glBindVertexArray(Part.ARMOR_CHEST.vao);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
                    drawArmorPart(Part.ARMOR_SLEEVE_R,
                            5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0,
                            pose.rightArmX, pose.rightArmZ);
                    drawArmorPart(Part.ARMOR_SLEEVE_L,
                            -5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0,
                            pose.leftArmX, pose.leftArmZ);
                }
                case 2 -> {          // leggings: both legs
                    drawArmorPart(Part.ARMOR_LEG_R,
                            1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0,
                            pose.rightLegX, 0);
                    drawArmorPart(Part.ARMOR_LEG_L,
                            -1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0,
                            pose.leftLegX, 0);
                }
                default -> {         // boots: bottom of both legs
                    drawArmorPart(Part.ARMOR_BOOT_R,
                            1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0,
                            pose.rightLegX, 0);
                    drawArmorPart(Part.ARMOR_BOOT_L,
                            -1.9f * CharacterMesh.PX, 12 * CharacterMesh.PX, 0,
                            pose.leftLegX, 0);
                }
            }
        }
        shader.set("uSolid", 0f);
        bindSkin();
    }

    /** One armor shell part, positioned and rotated like its body part. */
    private void drawArmorPart(Part p, float px, float py, float pz,
                               float rotX, float rotZ) {
        model.set(base).translate(px, py, pz).rotateX(rotX).rotateZ(rotZ);
        shader.setMat4("uModel", model);
        GL30.glBindVertexArray(p.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    private void drawPart(Part p, Pose pose, float px, float py, float pz) {
        model.set(base).translate(px, py, pz);
        switch (p) {
            case BODY, JACKET -> model.rotateX(pose.bodyPitch);
            case RIGHT_ARM, RIGHT_SLEEVE -> {
                model.rotateX(pose.rightArmX).rotateZ(pose.rightArmZ);
            }
            case LEFT_ARM, LEFT_SLEEVE -> {
                model.rotateX(pose.leftArmX).rotateZ(pose.leftArmZ);
            }
            case RIGHT_LEG, RIGHT_PANTS -> model.rotateX(pose.rightLegX);
            case LEFT_LEG, LEFT_PANTS -> model.rotateX(pose.leftLegX);
            default -> { }
        }
        shader.setMat4("uModel", model);
        GL30.glBindVertexArray(p.vao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    // ---- Held item (attached to the right hand) --------------------------------

    /** Held model scales in arm/body-space units (pre MODEL_SCALE). */
    private static final float HELD_CUBE_SCALE = 0.38f;
    private static final float HELD_ITEM_SCALE = 0.52f;

    /**
     * Draws the held item in third person. anchor is the BODY-space hand
     * transform (world fist position + body yaw only - NO arm rotation, NO
     * model scale). The item's orientation is deliberately decoupled from
     * the arm rotation chain (same fix as the first-person path): inheriting
     * rotateX(rightArmX)/rotateZ(rightArmZ) made held blocks and tools
     * tumble and flip upside down whenever the arm swings (mining/eating),
     * so the item only follows the hand POSITION and stays upright in body
     * space. The caller must have called itemRenderer.begin() first.
     */
    private void drawHeldItem(Matrix4f anchor, int heldId, float bright, int tileOverride) {
        if (heldId <= 0) return;                   // -1 bare hand / 0 air
        // Registry-first classification (W1: item ids interleave with block
        // ids above 222 - R3 items 315+ share ids with skull/sign blocks,
        // and the old heldId & 0xFF byte-fold wrapped 315 -> 59). Items
        // always render as sprites; only genuine cube blocks carry the cube.
        boolean cube = com.mineclone.inventory.Items.def(heldId) == null
                && Block.registered(heldId)
                && Block.by(heldId).shape == Block.SHAPE_CUBE
                && Block.by(heldId).texTop >= 0;   // food pseudo-blocks are sprites
        if (cube) {
            // classic carry: iso 45-degree yaw (two faces + the top read at
            // once), centered just above the fist, nudged outward/front so
            // the cube clears the arm box
            tmp.set(anchor)
                    .translate(0.02f, 0.08f, -0.08f)
                    .rotateY(0.785f)
                    .rotateX(0.10f)
                    .scale(HELD_CUBE_SCALE * CharacterMesh.MODEL_SCALE);
            itemRenderer.drawCube(tmp, heldId, bright);
        } else if (heldId == com.mineclone.inventory.Items.SHIELD) {
            // shield: hangs at the fist, flat face turned outward-back so a
            // rear camera reads the real shield art, sized to the vanilla
            // 12x20 face proportion (narrow x, tall y)
            tmp.set(anchor)
                    .translate(0.10f, 0.02f, 0.10f)    // just off the fist, body-side
                    .rotateY(-0.20f)                   // slight inward turn
                    .rotateX(0.10f)
                    .scale(0.34f * 0.6f * CharacterMesh.MODEL_SCALE,
                           0.34f * CharacterMesh.MODEL_SCALE,
                           0.34f * CharacterMesh.MODEL_SCALE)
                    .translate(-0.5f, -0.52f, 0f);     // grip at the upper rim
            itemRenderer.drawHeld(tmp, heldId, bright);
        } else {
            // flat item: vanilla third-person carry - the sprite plane faces
            // the player's right (+X, like the classic item layer), grip at
            // the fist, blade stood upright by the art's own +45 degree
            // diagonal and leaning a touch forward. The old 45-degree yaw
            // (rotateY 0.785 + steep rotateZ) showed tools nearly edge-on
            // from behind and let pickaxe heads sag down-right.
            boolean bow = heldId == com.mineclone.inventory.Items.BOW;
            tmp.set(anchor)
                    .translate(0.02f, 0.10f, -0.06f)   // grip just above the fist
                    .rotateY(bow ? 0.785f : 1.05f)     // bow stays across the arm
                    .rotateZ(bow ? 0.45f : 0.62f)      // stand the blade upright
                    .rotateX(-0.14f)                   // tip leans forward (-Z)
                    .scale(HELD_ITEM_SCALE * CharacterMesh.MODEL_SCALE)
                    .translate(-0.42f, -0.22f, 0f);    // grip point at the anchor
            if (tileOverride >= 0) itemRenderer.drawSprite(tmp, tileOverride, bright);
            else itemRenderer.drawHeld(tmp, heldId, bright);
        }
    }

    private void drawHeldBlock(Pose pose, float bright, float flash) {
        if (pose.heldBlock == -1) return;          // -1 = bare hand (item bytes wrap negative!)
        shader.use();
        shader.set("uBright", bright);
        shader.set("uFlash", flash);
        // Follow the arm POSITION only: transform the fist point through the
        // arm chain, then rebuild the item transform in body space (world
        // position + body yaw, no arm rotations, no model scale). The old
        // code parented the item to the full arm rotation, which flipped it
        // upside down on every mining/eating swing.
        float f = (float) Math.sin(Math.sqrt(Math.max(0, pose.swing)) * Math.PI);
        handPos.set(0f, -ARM_LEN + 0.10f, 0f);     // fist center, arm-local
        tmp.set(base)
                .translate(5 * CharacterMesh.PX, 22 * CharacterMesh.PX, 0)
                .rotateX(pose.rightArmX).rotateZ(pose.rightArmZ)
                .transformPosition(handPos);
        // body-space anchor at the fist; a small dip + roll reacts to the
        // swing progress so the item still feels gripped while mining
        tmp.translation(handPos.x, handPos.y, handPos.z)
                .rotateY(pose.bodyYaw)
                .translate(0f, -0.05f * f, 0f)
                .rotateZ(-0.30f * f);
        drawHeldItem(tmp, pose.heldBlock, bright, -1);
    }

    // ---- First-person hand ------------------------------------------------------

    /**
     * First-person pass: projection-only PV (view = identity), coordinates
     * are camera-relative. Callers must clear the depth buffer first so the
     * hand never clips into world geometry.
     */
    public void beginFirstPerson(Matrix4f projOnly, float bright) {
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glFrontFace(GL11.GL_CCW);
        shader.use();
        shader.setMat4("uPV", projOnly);
        shader.set("uCam", 0, 0, 0);
        shader.set("uFogColor", 0, 0, 0);
        shader.set("uFogStart", 9999f);
        shader.set("uFogEnd", 10000f);
        shader.set("uBright", bright);
        shader.set("uFlash", 0f);
        shader.set("uSolid", 0f);
        bindSkin();
    }

    /**
     * Draws the right arm (and held item) in view space, bottom-right of
     * the screen like the classic game.
     *
     * swing    0..1 plays the swing arc (mining/attack/place)
     * bobX/Y   walk bob in view space
     * equip    0..1 item-switch dip (0 = fully lowered, 1 = ready)
     * eat      -1 = not eating, else 0..1 eating progress (item to the mouth)
     * wobble   eating wobble phase (radians)
     * bow      -1 = not drawing, else 0..1 bow charge (item to the center)
     * heldId   held inventory id (block or item, -1 = bare hand)
     * heldTile sprite tile override for the held item (-1 = default icon)
     */
    public void drawHand(float swing, float bobX, float bobY, float equip,
                         float eat, float wobble, float bow,
                         int heldId, int heldTile) {
        float f = (float) Math.sin(Math.sqrt(Math.max(0, swing)) * Math.PI);
        float e = 1f - Math.min(1f, Math.max(0f, equip));

        // shared view-space pose offsets so hand and item move together
        float ox = bobX, oy = bobY, oz = 0f, rY = 0f, rZ = 0f, rX = 0f;
        if (eat >= 0) {
            ox -= 0.14f * eat;
            oy += 0.06f * eat;
            oz += 0.04f * eat;
            rY += 0.30f * eat;                       // turn toward the mouth
            rZ += 0.30f * (float) Math.sin(wobble) * eat;  // classic wobble
        } else if (bow >= 0) {
            ox -= 0.26f * bow;                       // bow to the screen center
            oy += 0.06f * bow;
            rY -= 0.12f * bow;
            rZ += 0.10f * bow;
        }

        // Bare hand and held BLOCKS show the arm; flat items (tools, bow,
        // food) render alone like the classic first-person "handheld" view.
        // Classification is registry-first with FULL ids (no signed-byte
        // fold): item ids interleave with block ids above 222, so R3 items
        // (trident 315...) must never fall back to Block.by on a masked id.
        boolean bareHand = heldId == -1;
        boolean cubeHand = !bareHand && heldId > 0
                && com.mineclone.inventory.Items.def(heldId) == null
                && Block.registered(heldId)
                && Block.by(heldId).shape == Block.SHAPE_CUBE
                && Block.by(heldId).texTop >= 0;
        boolean sprite = !cubeHand && !bareHand && heldId > 0;
        if (!sprite) {
            model.identity()
                    .translate(0.75f + ox - f * 0.30f,
                               -0.94f + oy - f * 0.22f - 0.55f * e,
                               -0.35f + oz - f * 0.16f + 0.10f * e)
                    .rotateY(0.708f - f * 0.55f + rY * 0.5f)
                    .rotateX(2.419f - f * 0.80f - 1.1f * e + rX);
            shader.setMat4("uModel", model);
            GL30.glBindVertexArray(Part.RIGHT_ARM.vao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
            GL30.glBindVertexArray(Part.RIGHT_SLEEVE.vao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
        }

        if (heldId == -1) return;
        if (!sprite) {
            // Block gripped in the hand: keep the cube UPRIGHT (grass cap on
            // top, door pattern up) and let the arm chain only position it.
            // Inheriting the arm's 138-degree X rotation rendered held blocks
            // nearly upside down (green cap at the bottom edge).
            handPos.set(0.196f, -0.868f, 0.153f);
            model.transformPosition(handPos);
            tmp.identity()
                    .translate(handPos.x, handPos.y, handPos.z)
                    .rotateY(0.785f + rY * 0.5f)   // iso 45-degree yaw: two
                    .rotateX(0.30f + rX)           // faces + the top read at once
                    .scale(0.38f);
            itemRenderer.drawCube(tmp, heldId, 1f);
        } else {
            // flat item: classic handheld pose - the sprite stands upright in
            // the lower-right quadrant, front face angled toward the camera
            // (16 px art readable, never a mirrored blob), blade swept up and
            // leaning forward, swinging around a wrist pivot with the arm.
            // heldTile (bow pull stages) is a block-atlas T_* tile; anything
            // else resolves through the item registry so R3 items sample
            // their atlas_items sheet with the held-proportion tweaks.
            if (heldId == com.mineclone.inventory.Items.SHIELD) {
                // vanilla first-person shield: a bigger, centered shield face
                // (the composed 12x20 vanilla art; x squeezed to the real
                // face proportion), tilting slightly with the swing
                tmp.identity()
                        .translate(0.42f, -0.52f, -0.30f)
                        .rotateZ(-f * 0.45f)
                        .rotateX(-f * 0.25f)
                        .translate(-0.42f, 0.52f, 0.30f)
                        .translate(0.40f + ox, -0.34f + oy - 0.30f * e, -0.70f)
                        .rotateY(0.10f + rY)
                        .rotateZ(0.12f + rZ)
                        .rotateX(-0.06f + rX)
                        .scale(0.34f * 12f / 26f, 0.34f, 0.34f)   // 12x26 composed art (plate + handle)
                        .translate(-0.5f, -0.5f, 0f);
                itemRenderer.drawHeld(tmp, heldId, 1f);
                return;
            }
            if (System.getenv("HELD_IDENTITY") != null) {
                tmp.identity().translate(-0.15f, -0.05f, -0.6f).scale(0.9f);
                if (heldTile >= 0) itemRenderer.drawSprite(tmp, heldTile, 1f);
                else itemRenderer.drawHeld(tmp, heldId, 1f);
                return;
            }
            // per-shape first-person pose (classic look):
            //  - tools (pickaxe/axe/shovel/hoe): horizontally mirrored sprite,
            //    handle toward the hand (bottom-right), head up-left, the art's
            //    45-degree diagonal preserved (mild tilt only - over-rotating
            //    stands the handle up and the head arc reads as a broken X)
            //  - sword: art as-is, blade swept up (verified good)
            //  - bow / default: mild tilt, art as-is
            var tool = com.mineclone.inventory.Items.def(heldId) != null
                    ? com.mineclone.inventory.Items.def(heldId).tool
                    : com.mineclone.inventory.Items.ToolType.NONE;
            boolean toolItem = tool == com.mineclone.inventory.Items.ToolType.PICKAXE
                    || tool == com.mineclone.inventory.Items.ToolType.AXE
                    || tool == com.mineclone.inventory.Items.ToolType.SHOVEL
                    || tool == com.mineclone.inventory.Items.ToolType.HOE;
            if (toolItem) {
                tmp.identity()
                        // swing: rotate around the wrist pivot (bottom-right)
                        .translate(0.42f, -0.52f, -0.30f)
                        .rotateZ(-f * 0.90f)
                        .rotateX(-f * 0.45f)
                        .translate(-0.42f, 0.52f, 0.30f)
                        // base pose + shared offsets (near screen-parallel like
                        // the classic flat-item view: minimal yaw so the thin
                        // extrusion walls never stair-step the diagonal handle)
                        .translate(0.42f + ox - f * 0.14f,
                                   -0.32f + oy - f * 0.12f - 0.55f * e,
                                   -0.72f + oz + 0.08f * e)
                        .rotateY(0.12f + rY)     // almost flat to the camera,
                        .rotateZ(0.10f + rZ)     // art diagonal stays ~45 deg
                        .rotateX(-0.10f + rX)
                        .scale(0.28f)
                        .translate(-0.5f, -0.5f, 0f);
                if (heldTile >= 0) itemRenderer.drawSprite(tmp, heldTile, 1f);
                else if (System.getenv("HELD_NOMIRROR") != null) itemRenderer.drawHeld(tmp, heldId, 1f);
                else itemRenderer.drawHeldMirror(tmp, heldId, 1f);
                return;
            }
            tmp.identity()
                    // swing: rotate around the wrist pivot (bottom-right)
                    .translate(0.42f, -0.52f, -0.30f)
                    .rotateZ(-f * 0.90f)
                    .rotateX(-f * 0.45f)
                    .translate(-0.42f, 0.52f, 0.30f)
                    // base pose + shared offsets
                    .translate(0.40f + ox - f * 0.14f,
                               -0.30f + oy - f * 0.12f - 0.55f * e,
                               -0.74f + oz + 0.08f * e)
                    .rotateY(0.30f + rY)           // yaw: art's right edge away,
                    .rotateZ(0.50f + rZ)           // so the blade tip leans forward;
                    .rotateX(-0.20f + rX)          // art diagonal is +45 deg, this
                    .scale(0.26f)                  // lands it ~74 deg (tip up) and
                    .translate(-0.5f, -0.5f, 0f);  // an ~11 deg forward X tilt
            if (heldTile >= 0) itemRenderer.drawSprite(tmp, heldTile, 1f);
            else itemRenderer.drawHeld(tmp, heldId, 1f);
        }
    }

    public void endFirstPerson() {
        GL30.glBindVertexArray(0);
        GL11.glDisable(GL11.GL_CULL_FACE);
    }

    public void end() {
        GL30.glBindVertexArray(0);
        GL11.glDisable(GL11.GL_CULL_FACE);
    }

    public void dispose() {
        for (Part p : Part.values()) {
            GL30.glDeleteVertexArrays(p.vao);
            GL15.glDeleteBuffers(p.vbo);
        }
        shader.dispose();
    }
}
