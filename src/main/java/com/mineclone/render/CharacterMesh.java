package com.mineclone.render;

/**
 * Pure-Java builder for classic Minecraft box meshes (no GL, fully
 * headless-testable). Turns a box plus a texture offset into an interleaved
 * float array (pos(3, meters) + uv(2, skin pixels) + shade(1)) using the
 * classic box-UV unwrap of the 64x64 skin format.
 *
 * Orientation contract (root-cause fix, single source of truth):
 *  - The model faces -Z (matches the game's yaw=0 = lookDir (-sin,-cos)),
 *    up is +Y, and the character's RIGHT arm sits on +X (facing -Z, the
 *    right hand points to +X exactly like the camera's right).
 *  - Every face's texture region is mapped so that it appears to an
 *    observer standing OUTSIDE that face exactly as painted in the skin
 *    file (u to the observer's right, v downward). This is the definition
 *    the vanilla skin format uses, so nothing is ever mirrored.
 *  - Winding is CCW seen from outside (same contract as Chunk.FACE_CORNERS
 *    and EntityRenderer), so GL_CULL_FACE BACK can stay enabled.
 *  - Face shading matches the world: +Y 1.0, -Y 0.5, X 0.6, Z 0.8.
 *
 * Units: 1 skin pixel = 1/16 block. Positions are emitted in meters,
 * UVs in skin pixels (the shader divides by the texture size).
 */
public final class CharacterMesh {
    private CharacterMesh() {}

    /** 1 skin pixel in meters. */
    public static final float PX = 1.0f / 16.0f;
    /** Classic vanilla render scale: 32px model -> 1.875m over the 1.8 hitbox. */
    public static final float MODEL_SCALE = 0.9375f;
    /** UV inset in texels: keeps NEAREST sampling inside exact texel bounds. */
    private static final float UV_EPS = 0.02f;

    /** A textured box part: bounds in skin pixels (y0 = bottom) + UV origin. */
    public static final class Box {
        public final float x0, y0, z0, x1, y1, z1;
        public final int u, v;          // texture origin of the box unwrap
        public final int w, h, d;       // box dims in texture pixels

        public Box(float x0, float y0, float z0, float x1, float y1, float z1,
                   int u, int v, int w, int h, int d) {
            this.x0 = x0; this.y0 = y0; this.z0 = z0;
            this.x1 = x1; this.y1 = y1; this.z1 = z1;
            this.u = u; this.v = v; this.w = w; this.h = h; this.d = d;
        }

        private Box(Box o, int u, int v) {
            this.x0 = o.x0; this.y0 = o.y0; this.z0 = o.z0;
            this.x1 = o.x1; this.y1 = o.y1; this.z1 = o.z1;
            this.u = u; this.v = v; this.w = o.w; this.h = o.h; this.d = o.d;
        }

        private Box(Box o, float px) {
            this.x0 = o.x0 - px; this.y0 = o.y0 - px; this.z0 = o.z0 - px;
            this.x1 = o.x1 + px; this.y1 = o.y1 + px; this.z1 = o.z1 + px;
            this.u = o.u; this.v = o.v; this.w = o.w; this.h = o.h; this.d = o.d;
        }

        /** Same box, different texture origin (overlay layers reuse geometry). */
        public Box withUv(int u, int v) {
            return new Box(this, u, v);
        }

        /** Same box inflated by the given pixels on every side (overlay layers). */
        public Box inflate(float px) {
            return new Box(this, px);
        }
    }

    /**
     * Builds the mesh: 6 faces x 6 vertices x 6 floats = 216 floats.
     * Layout per vertex: x, y, z (meters), u, v (skin px), shade.
     */
    public static float[] build(Box b) {
        float[] out = new float[6 * 6 * 6];
        int i = 0;
        i = face(out, i, b, 0);  // top
        i = face(out, i, b, 1);  // bottom
        i = face(out, i, b, 2);  // right (+X)
        i = face(out, i, b, 3);  // left (-X)
        i = face(out, i, b, 4);  // front (-Z)
        i = face(out, i, b, 5);  // back (+Z)
        return out;
    }

    private static final float[] SHADE = {1.0f, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f};

    /**
     * Emits one face as two triangles. Corners are generated in observer
     * space (bottom-left, bottom-right, top-right, top-left as seen from
     * outside the face), which is both CCW-from-outside and directly gives
     * the non-mirrored upright UV assignment.
     */
    private static int face(float[] out, int i, Box b, int f) {
        // Region of this face inside the box unwrap (skin pixels).
        float tu0, tv0, tw, th;
        float[][] c;
        switch (f) {
            case 0: // top (+Y): observer above, u along +X, v along +Z
                c = new float[][] {
                    {b.x0, b.y1, b.z1}, {b.x1, b.y1, b.z1},
                    {b.x1, b.y1, b.z0}, {b.x0, b.y1, b.z0}};
                tu0 = b.u + b.d; tv0 = b.v; tw = b.w; th = b.d;
                break;
            case 1: // bottom (-Y): observer below, u along +X, v along -Z
                c = new float[][] {
                    {b.x0, b.y0, b.z0}, {b.x1, b.y0, b.z0},
                    {b.x1, b.y0, b.z1}, {b.x0, b.y0, b.z1}};
                tu0 = b.u + b.d + b.w; tv0 = b.v; tw = b.w; th = b.d;
                break;
            case 2: // right (+X): observer east looking west, u along -Z
                c = new float[][] {
                    {b.x1, b.y0, b.z1}, {b.x1, b.y0, b.z0},
                    {b.x1, b.y1, b.z0}, {b.x1, b.y1, b.z1}};
                tu0 = b.u; tv0 = b.v + b.d; tw = b.d; th = b.h;
                break;
            case 3: // left (-X): observer west looking east, u along +Z
                c = new float[][] {
                    {b.x0, b.y0, b.z0}, {b.x0, b.y0, b.z1},
                    {b.x0, b.y1, b.z1}, {b.x0, b.y1, b.z0}};
                tu0 = b.u + b.d + b.w; tv0 = b.v + b.d; tw = b.d; th = b.h;
                break;
            case 4: // front (-Z): observer north looking south, u along -X
                c = new float[][] {
                    {b.x1, b.y0, b.z0}, {b.x0, b.y0, b.z0},
                    {b.x0, b.y1, b.z0}, {b.x1, b.y1, b.z0}};
                tu0 = b.u + b.d; tv0 = b.v + b.d; tw = b.w; th = b.h;
                break;
            default: // 5: back (+Z): observer south looking north, u along +X
                c = new float[][] {
                    {b.x0, b.y0, b.z1}, {b.x1, b.y0, b.z1},
                    {b.x1, b.y1, b.z1}, {b.x0, b.y1, b.z1}};
                tu0 = b.u + b.d + b.w + b.d; tv0 = b.v + b.d; tw = b.w; th = b.h;
                break;
        }

        // UVs per corner (region seen by the outside observer: v downward).
        float e = UV_EPS;
        float[][] uv = {
            {tu0 + e,      tv0 + th - e},   // bottom-left
            {tu0 + tw - e, tv0 + th - e},   // bottom-right
            {tu0 + tw - e, tv0 + e},        // top-right
            {tu0 + e,      tv0 + e},        // top-left
        };
        int[][] tri = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tri) {
            for (int k : t) {
                out[i++] = c[k][0] * PX;
                out[i++] = c[k][1] * PX;
                out[i++] = c[k][2] * PX;
                out[i++] = uv[k][0];
                out[i++] = uv[k][1];
                out[i++] = SHADE[f];
            }
        }
        return i;
    }

    // ---- Classic vanilla part boxes (64x64 skin layout, px units) ------------
    // Boxes are pivot-relative: y0 is the rotation origin side for limbs
    // (arms/legs hang DOWN from their pivot: y -12..0), the head sits ON TOP
    // of its neck pivot (y 0..8). The character's right limbs are on +X.

    /** Head: 8x8x8, pivot at the neck (0,24,0). */
    public static Box head() {
        return new Box(-4, 0, -4, 4, 8, 4, 0, 0, 8, 8, 8);
    }

    /** Hat overlay (second skin layer): head inflated half a pixel. */
    public static Box hat() {
        return head().inflate(0.5f).withUv(32, 0);
    }

    /**
     * Body: 8x12x4 pivot-relative (pivot at the hips, y 0..12 so the sneak
     * lean rotates around y=12 like a joint).
     */
    public static Box bodyPivot() {
        return new Box(-4, 0, -2, 4, 12, 2, 16, 16, 8, 12, 4);
    }

    /** Jacket overlay. */
    public static Box jacket() {
        return bodyPivot().inflate(0.25f).withUv(16, 32);
    }

    /** Right arm: 4x12x4 hanging from the shoulder pivot (+5,22,0).
     *  Vanilla placement: box shifted 1px outward (world x 4..8) so it
     *  touches the body side without intersecting it. */
    public static Box rightArm() {
        return new Box(-1, -12, -2, 3, 0, 2, 40, 16, 4, 12, 4);
    }

    public static Box rightSleeve() {
        return rightArm().inflate(0.25f).withUv(40, 32);
    }

    /** Left arm: same shape, own UV region (independent of the right arm). */
    public static Box leftArm() {
        return new Box(-3, -12, -2, 1, 0, 2, 32, 48, 4, 12, 4);
    }

    public static Box leftSleeve() {
        return leftArm().inflate(0.25f).withUv(48, 48);
    }

    /** Right leg: 4x12x4 hanging from the hip pivot (+1.9,12,0). */
    public static Box rightLeg() {
        return new Box(-2, -12, -2, 2, 0, 2, 0, 16, 4, 12, 4);
    }

    public static Box rightPants() {
        return rightLeg().inflate(0.25f).withUv(0, 32);
    }

    /** Left leg. */
    public static Box leftLeg() {
        return new Box(-2, -12, -2, 2, 0, 2, 16, 48, 4, 12, 4);
    }

    public static Box leftPants() {
        return leftLeg().inflate(0.25f).withUv(0, 48);
    }

    // ---- Armor layer boxes (drawn solid-tinted by CharacterRenderer) ---------

    /** Helmet shell: head inflated ~1 px so it covers the hat layer too. */
    public static Box armorHelmet() {
        return head().inflate(0.9f).withUv(32, 0);
    }

    /** Chestplate torso shell. */
    public static Box armorChest() {
        return bodyPivot().inflate(0.45f).withUv(16, 32);
    }

    public static Box armorSleeveRight() {
        return rightArm().inflate(0.45f).withUv(40, 32);
    }

    public static Box armorSleeveLeft() {
        return leftArm().inflate(0.45f).withUv(48, 48);
    }

    public static Box armorLegRight() {
        return rightLeg().inflate(0.45f).withUv(0, 32);
    }

    public static Box armorLegLeft() {
        return leftLeg().inflate(0.45f).withUv(0, 48);
    }

    /** Boot: the bottom 4 px of the leg, ~0.5 px wider than the leg so it
     *  reads over the leggings layer. Hip pivot like the legs. */
    public static Box armorBootRight() {
        return new Box(-2.5f, -12.5f, -2.5f, 2.5f, -8.5f, 2.5f, 0, 16, 4, 12, 4);
    }

    public static Box armorBootLeft() {
        return new Box(-2.5f, -12.5f, -2.5f, 2.5f, -8.5f, 2.5f, 16, 48, 4, 12, 4);
    }
}
