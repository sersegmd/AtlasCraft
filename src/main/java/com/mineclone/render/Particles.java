package com.mineclone.render;

import com.mineclone.world.World;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Random;

/**
 * Lightweight particle system for in-game feedback effects:
 *   - block break bursts that show REAL sub-windows of the block's texture,
 *   - small textured chips while hitting a block,
 *   - the classic grey "poof" puff when a mob dies (big smoke sprites),
 *   - splashes with vanilla splash sprites, explosion fireballs with the
 *     vanilla explosion frames, critical hits, sweep attacks, bubbles...
 *
 * Particles are camera-facing quads with gravity, drag and a fade-out; the
 * whole live set draws in one dynamic VBO per frame. Every particle is
 * EITHER a flat colored quad (legacy behaviour, procedural fallback) OR a
 * textured quad sampling a sub-window of one atlas tile (tinted by its
 * color, alpha from the texture), so both kinds share one draw call.
 */
public final class Particles {
    private static final int MAX = 600;

    // vertex layout: pos(3) col(4) uv(2) tileOrigin(2) texFlag(1) = 12 floats
    private static final int STRIDE = 12 * 4;

    private static final String VS = """
        #version 330 core
        layout (location = 0) in vec3 aPos;
        layout (location = 1) in vec4 aCol;
        layout (location = 2) in vec2 aUV;
        layout (location = 3) in vec2 aTile;
        layout (location = 4) in float aTex;
        uniform mat4 uPV;
        out vec4 vCol;
        out vec2 vUV;
        out vec2 vTile;
        out float vTex;
        void main() {
            gl_Position = uPV * vec4(aPos, 1.0);
            vCol = aCol;
            vUV = aUV;
            vTile = aTile;
            vTex = aTex;
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec4 vCol;
        in vec2 vUV;
        in vec2 vTile;
        in float vTex;
        uniform sampler2D uAtlas;
        out vec4 frag;
        const float TS  = 16.0 / 1024.0;   // one atlas tile in normalized UV
        const float EPS = 0.5 / 1024.0;    // half-texel inset vs bleeding
        void main() {
            vec4 c = vCol;
            if (vTex > 0.5) {
                vec4 t = texture(uAtlas, vTile + (EPS + vUV * (TS - 2.0 * EPS)));
                c *= t;                    // tint * texture, alpha from texture
            }
            frag = c;
        }
        """;

    private final Shader shader;
    private final int vao;
    private final int vbo;

    // SoA particle store (parallel arrays, dense, compacted on update)
    private final float[] px = new float[MAX], py = new float[MAX], pz = new float[MAX];
    private final float[] vx = new float[MAX], vy = new float[MAX], vz = new float[MAX];
    private final float[] cr = new float[MAX], cg = new float[MAX], cb = new float[MAX];
    private final float[] size = new float[MAX];
    private final float[] life = new float[MAX], maxLife = new float[MAX];
    // textured particle state: -1 = colored quad only
    private final int[] tile = new int[MAX];
    private final float[] uv0 = new float[MAX], vv0 = new float[MAX], uvw = new float[MAX];
    private int count = 0;

    private final Random rng = new Random();

    /**
     * The live particle system (Game constructs exactly one). Simulation
     * code that runs without a path into Game.java (e.g. broken minecarts)
     * can spawn effects through this static handle; null-safe consumers
     * must check it before use.
     */
    public static Particles active;

    public Particles() {
        active = this;
        shader = new Shader(VS, FS);
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, STRIDE, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, STRIDE, 12);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, STRIDE, 28);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 2, GL11.GL_FLOAT, false, STRIDE, 36);
        GL20.glEnableVertexAttribArray(4);
        GL20.glVertexAttribPointer(4, 1, GL11.GL_FLOAT, false, STRIDE, 44);
        GL30.glBindVertexArray(0);
    }

    // ---- Spawning helpers -------------------------------------------------------

    private void spawn(double x, double y, double z,
                       double vx0, double vy0, double vz0,
                       float r, float g, float b,
                       float sz, float lifeSec) {
        spawnTex(x, y, z, vx0, vy0, vz0, r, g, b, sz, lifeSec, -1, 0, 0, 1);
    }

    /** Spawn with an atlas tile: the quad samples the tile sub-window
     *  [u0, v0, u0+uw, v0+uw] (fractions of the tile). tile -1 = plain color. */
    private void spawnTex(double x, double y, double z,
                          double vx0, double vy0, double vz0,
                          float r, float g, float b,
                          float sz, float lifeSec,
                          int tileId, float u0, float v0, float uw) {
        int i;
        if (count >= MAX) {
            // replace the oldest particle
            int oldest = 0;
            for (int k = 1; k < count; k++) {
                if (life[k] < life[oldest]) oldest = k;
            }
            i = oldest;
        } else {
            i = count++;
        }
        px[i] = (float) x; py[i] = (float) y; pz[i] = (float) z;
        this.vx[i] = (float) vx0; this.vy[i] = (float) vy0; this.vz[i] = (float) vz0;
        cr[i] = r; cg[i] = g; cb[i] = b;
        size[i] = sz;
        this.life[i] = lifeSec; maxLife[i] = lifeSec;
        tile[i] = tileId;
        uv0[i] = u0; vv0[i] = v0; uvw[i] = uw;
    }

    /**
     * Block-break burst: a cloud of small billboards showing REAL 4x4-pixel
     * windows of the block's texture tile (the classic look). Falls back to
     * tinted squares when the tile has no baked texture.
     */
    public void spawnBlockBreak(TextureAtlas atlas, int tileId,
                                double bx, double by, double bz) {
        int[] c = {110, 110, 110};
        for (int i = 0; i < 28; i++) {
            float u = rng.nextInt(13) / 16f;      // random 4x4 px window
            float v = rng.nextInt(13) / 16f;
            float tintR = 1, tintG = 1, tintB = 1;
            if (tileId < 0 || atlas == null) {
                // procedural fallback: tint with an actual texture pixel
                for (int tries = 0; tries < 8; tries++) {
                    int sx = rng.nextInt(16), sy = rng.nextInt(16);
                    int[] p = atlas != null ? atlas.pixelAt(Math.max(0, tileId), sx, sy)
                                            : c;
                    if (p[3] > 64) { c = p; break; }
                }
                tintR = c[0] / 255f; tintG = c[1] / 255f; tintB = c[2] / 255f;
            }
            double ox = rng.nextDouble(), oy = rng.nextDouble(), oz = rng.nextDouble();
            double dx = ox - 0.5, dy = oy - 0.2, dz = oz - 0.5;
            double len = Math.max(0.05, Math.sqrt(dx * dx + dy * dy + dz * dz));
            double speed = 1.8 + rng.nextDouble() * 2.4;
            spawnTex(bx + ox, by + oy, bz + oz,
                    dx / len * speed, dy / len * speed + 1.6, dz / len * speed,
                    Math.min(1f, tintR * (0.9f + rng.nextFloat() * 0.25f)),
                    Math.min(1f, tintG * (0.9f + rng.nextFloat() * 0.25f)),
                    Math.min(1f, tintB * (0.9f + rng.nextFloat() * 0.25f)),
                    0.07f + rng.nextFloat() * 0.05f,
                    0.45f + rng.nextFloat() * 0.45f,
                    tileId, u, v, 0.25f);
        }
    }

    /** Small textured chip puff while chipping (2-3 per mining hit). */
    public void spawnDigPuff(TextureAtlas atlas, int tileId,
                             double x, double y, double z) {
        for (int i = 0; i < 3; i++) {
            double dx = rng.nextDouble() * 1.6 - 0.8;
            double dy = 1.2 + rng.nextDouble() * 1.4;
            double dz = rng.nextDouble() * 1.6 - 0.8;
            spawnTex(x, y, z, dx, dy, dz,
                    1, 1, 1,
                    0.05f + rng.nextFloat() * 0.03f,
                    0.3f + rng.nextFloat() * 0.25f,
                    tileId, rng.nextInt(13) / 16f, rng.nextInt(13) / 16f, 0.25f);
        }
    }

    /** Classic death poof: expanding grey smoke, now with vanilla big-smoke
     *  sprites mixed into the colored puffs. */
    public void spawnDeathPoof(double x, double y, double z) {
        for (int i = 0; i < 16; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double spd = 0.9 + rng.nextDouble() * 1.5;
            float shade = 0.82f + rng.nextFloat() * 0.14f;
            if (i % 2 == 0) {
                spawnTex(x + Math.cos(ang) * 0.28, y + 0.3 + rng.nextDouble() * 0.6,
                        z + Math.sin(ang) * 0.28,
                        Math.cos(ang) * spd, 1.4 + rng.nextDouble() * 1.6,
                        Math.sin(ang) * spd,
                        shade, shade, shade,
                        0.14f + rng.nextFloat() * 0.08f,
                        0.55f + rng.nextFloat() * 0.4f,
                        TextureAtlas.T_P_BIG_SMOKE_0 + rng.nextInt(6),
                        0, 0, 1);
            } else {
                spawn(x + Math.cos(ang) * 0.28, y + 0.3 + rng.nextDouble() * 0.6,
                      z + Math.sin(ang) * 0.28,
                      Math.cos(ang) * spd, 1.4 + rng.nextDouble() * 1.6,
                      Math.sin(ang) * spd,
                      shade, shade, shade,
                      0.09f + rng.nextFloat() * 0.06f,
                      0.55f + rng.nextFloat() * 0.4f);
            }
        }
    }

    /** Water splash when something lands in water (vanilla splash sprites). */
    public void spawnSplash(double x, double y, double z) {
        for (int i = 0; i < 14; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double spd = 0.8 + rng.nextDouble() * 1.8;
            if (i % 2 == 0) {
                spawnTex(x + Math.cos(ang) * 0.3, y + 0.1, z + Math.sin(ang) * 0.3,
                        Math.cos(ang) * spd, 2.2 + rng.nextDouble() * 2.2,
                        Math.sin(ang) * spd,
                        0.72f, 0.86f, 1.0f,
                        0.08f + rng.nextFloat() * 0.05f,
                        0.45f + rng.nextFloat() * 0.3f,
                        TextureAtlas.T_P_SPLASH_0 + rng.nextInt(4),
                        0, 0, 1);
            } else {
                spawn(x + Math.cos(ang) * 0.3, y + 0.1, z + Math.sin(ang) * 0.3,
                      Math.cos(ang) * spd, 2.2 + rng.nextDouble() * 2.2,
                      Math.sin(ang) * spd,
                      0.62f + rng.nextFloat() * 0.2f,
                      0.78f + rng.nextFloat() * 0.15f,
                      0.98f,
                      0.06f, 0.45f + rng.nextFloat() * 0.3f);
            }
        }
    }

    /** Tiny splash puff when a world-space raindrop hits the ground. */
    public void spawnRainSplash(double x, double y, double z) {
        for (int i = 0; i < 2; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double spd = 0.5 + rng.nextDouble() * 0.9;
            spawn(x, y, z,
                  Math.cos(ang) * spd, 1.4 + rng.nextDouble() * 1.2,
                  Math.sin(ang) * spd,
                  0.62f + rng.nextFloat() * 0.2f,
                  0.78f + rng.nextFloat() * 0.15f,
                  0.98f,
                  0.035f, 0.16f + rng.nextFloat() * 0.12f);
        }
    }

    /** Burning mob: little flame tongues + dark smoke rising. */
    public void spawnBurn(double x, double y, double z) {
        for (int i = 0; i < 7; i++) {
            boolean flame = rng.nextDouble() < 0.6;
            double ox = rng.nextDouble() * 0.5 - 0.25;
            double oz = rng.nextDouble() * 0.5 - 0.25;
            double oy = rng.nextDouble() * 1.2;
            if (flame) {
                spawn(x + ox, y + oy, z + oz,
                        (rng.nextDouble() - 0.5) * 0.4, 1.2 + rng.nextDouble(),
                        (rng.nextDouble() - 0.5) * 0.4,
                        1.0f, 0.45f + rng.nextFloat() * 0.3f, 0.05f,
                        0.06f, 0.3f + rng.nextFloat() * 0.2f);
            } else {
                float shade = 0.16f + rng.nextFloat() * 0.14f;
                spawn(x + ox, y + oy, z + oz,
                        (rng.nextDouble() - 0.5) * 0.5, 1.5 + rng.nextDouble() * 1.2,
                        (rng.nextDouble() - 0.5) * 0.5,
                        shade, shade, shade,
                        0.08f, 0.5f + rng.nextFloat() * 0.4f);
            }
        }
    }

    /** Classic explosion burst: vanilla explosion-frame fireball sprites +
     *  bright flash core + smoke ring + debris. */
    public void spawnExplosion(double x, double y, double z) {
        // vanilla explosion frames: 8 staggered fireball sprites (no gravity)
        for (int i = 0; i < 10; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double el = rng.nextDouble() * Math.PI - Math.PI / 2;
            double spd = 0.6 + rng.nextDouble() * 1.4;
            spawnTex(x, y + 0.2, z,
                    Math.cos(ang) * Math.cos(el) * spd,
                    Math.sin(el) * spd * 0.8 + 0.6,
                    Math.sin(ang) * Math.cos(el) * spd,
                    1, 1, 1,
                    0.55f + rng.nextFloat() * 0.35f,
                    0.45f + rng.nextFloat() * 0.35f,
                    TextureAtlas.T_P_EXPLOSION_0 + (i & 7),
                    0, 0, 1);
        }
        // bright core flash
        for (int i = 0; i < 20; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double el = rng.nextDouble() * Math.PI - Math.PI / 2;
            double spd = 3.0 + rng.nextDouble() * 5.0;
            spawn(x, y, z,
                  Math.cos(ang) * Math.cos(el) * spd,
                  Math.sin(el) * spd * 0.8 + 1.5,
                  Math.sin(ang) * Math.cos(el) * spd,
                  1.0f, 0.62f + rng.nextFloat() * 0.3f, 0.12f,
                  0.16f + rng.nextFloat() * 0.12f,
                  0.35f + rng.nextFloat() * 0.3f);
        }
        // grey smoke ball
        for (int i = 0; i < 24; i++) {
            double ang = rng.nextDouble() * Math.PI * 2;
            double el = rng.nextDouble() * Math.PI - Math.PI / 2;
            double spd = 1.2 + rng.nextDouble() * 3.4;
            float shade = 0.30f + rng.nextFloat() * 0.35f;
            spawn(x, y + 0.3, z,
                  Math.cos(ang) * Math.cos(el) * spd,
                  Math.sin(el) * spd * 0.7 + 2.2,
                  Math.sin(ang) * Math.cos(el) * spd,
                  shade, shade, shade,
                  0.14f + rng.nextFloat() * 0.14f,
                  0.7f + rng.nextFloat() * 0.8f);
        }
    }

    // ---- New textured kinds (exposed for the integrator / Game hooks) -----------

    /** Crit attack sparkle at a hit point (vanilla critical_hit sprite). */
    public void spawnCriticalHit(double x, double y, double z) {
        for (int i = 0; i < 6; i++) {
            double dx = rng.nextDouble() * 1.6 - 0.8;
            double dy = 1.0 + rng.nextDouble() * 1.8;
            double dz = rng.nextDouble() * 1.6 - 0.8;
            spawnTex(x, y, z, dx, dy, dz, 1, 1, 1,
                    0.09f + rng.nextFloat() * 0.05f,
                    0.35f + rng.nextFloat() * 0.25f,
                    TextureAtlas.T_P_CRITICAL_HIT, 0, 0, 1);
        }
    }

    /** The dark-red hurt sprite at a damaged entity's chest. */
    public void spawnDamage(double x, double y, double z) {
        for (int i = 0; i < 5; i++) {
            double dx = rng.nextDouble() * 1.2 - 0.6;
            double dy = 0.6 + rng.nextDouble() * 1.0;
            double dz = rng.nextDouble() * 1.2 - 0.6;
            spawnTex(x, y, z, dx, dy, dz, 1, 1, 1,
                    0.08f + rng.nextFloat() * 0.04f,
                    0.4f + rng.nextFloat() * 0.2f,
                    TextureAtlas.T_P_DAMAGE, 0, 0, 1);
        }
    }

    /** Underwater bubble rising from (x,y,z) (vanilla bubble sprite). */
    public void spawnBubble(double x, double y, double z) {
        double dx = (rng.nextDouble() - 0.5) * 0.3;
        double dz = (rng.nextDouble() - 0.5) * 0.3;
        spawnTex(x, y, z, dx, 1.4 + rng.nextDouble() * 0.8, dz, 1, 1, 1,
                0.06f + rng.nextFloat() * 0.05f,
                0.6f + rng.nextFloat() * 0.6f,
                TextureAtlas.T_P_BUBBLE, 0, 0, 1);
    }

    /** Sword sweep-attack arc in front of the player (vanilla sweep sprites). */
    public void spawnSweepAttack(double x, double y, double z) {
        spawnTex(x, y, z, 0, 0.2, 0, 1, 1, 1,
                0.9f, 0.3f,
                TextureAtlas.T_P_SWEEP_0 + rng.nextInt(4), 0, 0, 1);
    }

    /** Angry-villager red swirls above an entity (vanilla angry sprite). */
    public void spawnAngry(double x, double y, double z) {
        for (int i = 0; i < 3; i++) {
            spawnTex(x + (rng.nextDouble() - 0.5) * 0.5, y + 1.6 + rng.nextDouble() * 0.4,
                     z + (rng.nextDouble() - 0.5) * 0.5,
                     0, 0.4, 0, 1, 1, 1,
                     0.12f, 0.7f, TextureAtlas.T_P_ANGRY, 0, 0, 1);
        }
    }

    // ---- Simulation ---------------------------------------------------------------

    /** Advances all particles (gravity, drag, fade). */
    public void update(double dt, World world) {
        for (int i = 0; i < count; i++) {
            life[i] -= dt;
            vy[i] -= 16.0 * dt;                       // gentle gravity
            vx[i] *= 0.985;
            vz[i] *= 0.985;
            double nx = px[i] + vx[i] * dt;
            double ny = py[i] + vy[i] * dt;
            double nz = pz[i] + vz[i] * dt;
            // simple floor collision so debris rests on the ground
            if (world.isSolid((int) Math.floor(nx), (int) Math.floor(py[i]),
                    (int) Math.floor(pz[i]))) {
                vx[i] = 0;
                nx = px[i];
            }
            if (world.isSolid((int) Math.floor(px[i]), (int) Math.floor(ny),
                    (int) Math.floor(pz[i]))) {
                vy[i] = 0;
                ny = py[i];
            }
            if (world.isSolid((int) Math.floor(px[i]), (int) Math.floor(py[i]),
                    (int) Math.floor(nz))) {
                vz[i] = 0;
                nz = pz[i];
            }
            px[i] = (float) nx;
            py[i] = (float) ny;
            pz[i] = (float) nz;
        }
        // compact dead particles away
        int w = 0;
        for (int i = 0; i < count; i++) {
            if (life[i] > 0) {
                if (w != i) copy(i, w);
                w++;
            }
        }
        count = w;
    }

    private void copy(int from, int to) {
        px[to] = px[from]; py[to] = py[from]; pz[to] = pz[from];
        vx[to] = vx[from]; vy[to] = vy[from]; vz[to] = vz[from];
        cr[to] = cr[from]; cg[to] = cg[from]; cb[to] = cb[from];
        size[to] = size[from]; life[to] = life[from]; maxLife[to] = maxLife[from];
        tile[to] = tile[from];
        uv0[to] = uv0[from]; vv0[to] = vv0[from]; uvw[to] = uvw[from];
    }

    // ---- Rendering -----------------------------------------------------------------

    /**
     * Draws every live particle as a camera-facing quad batch in one VBO.
     * (camX/Y/Z used only for the right-vector billboard orientation.)
     */
    public void render(Matrix4f pv, double camX, double camY, double camZ, float yaw) {
        if (count == 0) return;
        float rx = (float) Math.cos(yaw), rz = -(float) Math.sin(yaw);  // camera right

        FloatBuffer buf = MemoryUtil.memAllocFloat(count * 6 * 12);
        int n = 0;
        int atlasTex = TextureAtlas.activeTextureId();
        for (int i = 0; i < count; i++) {
            float t = life[i] / maxLife[i];
            float a = t > 0.6f ? 1f : t / 0.6f;
            float s = size[i];
            float wx = px[i], wy = py[i], wz = pz[i];
            float x0 = wx - rx * s, y0 = wy - s, z0 = wz - rz * s;
            float x1 = wx + rx * s, y1 = wy - s, z1 = wz + rz * s;
            float x2 = wx + rx * s, y2 = wy + s, z2 = wz + rz * s;
            float x3 = wx - rx * s, y3 = wy + s, z3 = wz - rz * s;
            float tex = (tile[i] >= 0 && atlasTex != 0) ? 1f : 0f;
            float u0, v0, uw;
            int tileOriginCol = 0, tileOriginRow = 0;
            if (tex > 0f) {
                uw = uvw[i];
                u0 = uv0[i];
                v0 = vv0[i];
                tileOriginCol = tile[i] % TextureAtlas.GRID;
                tileOriginRow = tile[i] / TextureAtlas.GRID;
            } else {
                u0 = 0; v0 = 0; uw = 1;
            }
            float tu = tileOriginCol * TextureAtlas.TILE / (float) TextureAtlas.SIZE;
            float tv = tileOriginRow * TextureAtlas.TILE / (float) TextureAtlas.SIZE;
            putVert(buf, x0, y0, z0, cr[i], cg[i], cb[i], a, u0, v0, tu, tv, tex);
            putVert(buf, x1, y1, z1, cr[i], cg[i], cb[i], a, u0 + uw, v0, tu, tv, tex);
            putVert(buf, x2, y2, z2, cr[i], cg[i], cb[i], a, u0 + uw, v0 + uw, tu, tv, tex);
            putVert(buf, x0, y0, z0, cr[i], cg[i], cb[i], a, u0, v0, tu, tv, tex);
            putVert(buf, x2, y2, z2, cr[i], cg[i], cb[i], a, u0 + uw, v0 + uw, tu, tv, tex);
            putVert(buf, x3, y3, z3, cr[i], cg[i], cb[i], a, u0, v0 + uw, tu, tv, tex);
            n += 6;
        }

        buf.flip();
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);
        shader.use();
        shader.setMat4("uPV", pv);
        // bind the live atlas (other renderers share texture unit 0, so re-bind)
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, TextureAtlas.activeTextureId());
        shader.set("uAtlas", 0);
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, n);
        GL30.glBindVertexArray(0);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        MemoryUtil.memFree(buf);
    }

    private static void putVert(FloatBuffer buf, float x, float y, float z,
                                float r, float g, float b, float a,
                                float u, float v, float tu, float tv, float tex) {
        buf.put(x).put(y).put(z).put(r).put(g).put(b).put(a)
           .put(u).put(v).put(tu).put(tv).put(tex);
    }

    public void dispose() {
        GL30.glDeleteVertexArrays(vao);
        GL15.glDeleteBuffers(vbo);
        shader.dispose();
    }
}
