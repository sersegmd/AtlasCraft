package com.mineclone.render;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/**
 * Procedural sky drawn as a single fullscreen quad: vertical gradient and
 * hashed stars that fade in at night, PLUS the vanilla celestial sprites:
 * the real 26.1 sun.png and the 8 moon-phase textures (moon_0..7.png), drawn
 * as camera-facing world-space quads along the sun direction (SpriteTexture
 * loads, alpha blended). The phase advances one step per dawn, tracked
 * internally so Game needs no extra state.
 *
 * The gradient/glow shader keeps its atmosphere glow terms; only the old
 * hard-edged procedural sun/moon disks were replaced by the textures.
 * All sky geometry is drawn with depth test off BEFORE the terrain pass, so
 * terrain correctly covers the sun/moon.
 *
 * Shaders-lite (Fancy graphics only): after the celestial sprites a soft
 * ADDITIVE sun-glare billboard is drawn around the sun position. Its
 * strength scales with dot(viewDir, sunDir) (it swells as you look toward
 * the sun) and with the day brightness (the night uniform dims it, which
 * also automatically fades it under storm-darkened skies).
 */
public final class SkyRenderer {
    private static final float CELESTIAL_DIST = 420f;   // inside Z_FAR (500)
    private static final float CELESTIAL_SIZE = 54f;

    private static final String VS = """
        #version 330 core
        out vec2 vNdc;
        void main() {
            vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            vNdc = p * 2.0 - 1.0;
            gl_Position = vec4(vNdc, 0.999999, 1.0);
        }
        """;

    private static final String FS = """
        #version 330 core
        in vec2 vNdc;
        uniform mat4 uInvPV;
        uniform vec3 uCam;
        uniform vec3 uSunDir;
        uniform vec3 uZenith;
        uniform vec3 uHorizon;
        uniform vec3 uBelow;     // below-horizon color = fog color (seamless sea/haze)
        uniform float uNight;
        out vec4 frag;

        float hash(vec3 p) {
            p = fract(p * 0.3183099 + vec3(0.1, 0.17, 0.13));
            p *= 17.0;
            return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
        }

        void main() {
            // Unproject the near plane (NDC z = -1) to build the view ray.
            // Using z = +1 would hit w = 0 on the far plane and break the math.
            vec4 w = uInvPV * vec4(vNdc, -1.0, 1.0);
            vec3 dir = normalize(w.xyz / w.w - uCam);

            float h = max(dir.y, 0.0);
            vec3 sky = mix(uHorizon, uZenith, pow(h, 0.6));
            if (dir.y < 0.0) {
                // Exactly the fog color: distant fogged terrain/water blends
                // seamlessly into the background instead of hitting a darker
                // gray band (the classic "weird looking sea" artifact).
                sky = uBelow;
            }

            // atmosphere glow around the sun / moon (the disks themselves are
            // the vanilla sun.png / moon_<phase>.png sprites drawn after this)
            vec3 sdir = normalize(uSunDir);
            float sd = dot(dir, sdir);
            sky += vec3(1.0, 0.85, 0.55) * pow(max(sd, 0.0), 650.0) * 0.55;

            float md = dot(dir, -sdir);
            sky += vec3(0.55, 0.60, 0.85) * pow(max(md, 0.0), 1400.0) * uNight * 0.35;

            if (uNight > 0.04 && dir.y > 0.02) {
                float st = hash(floor(dir * 190.0));
                float star = smoothstep(0.9962, 0.999, st);
                sky += vec3(1.0) * uNight * star * 0.85;
            }

            frag = vec4(sky, 1.0);
        }
        """;

    // textured celestial sprite shader (world-space billboards)
    private static final String SPRITE_VS = """
        #version 330 core
        layout (location = 0) in vec2 aCorner;
        uniform mat4 uPV;
        uniform vec3 uCenter;
        uniform vec3 uRight;
        uniform vec3 uUp;
        uniform float uSize;
        out vec2 vUV;
        void main() {
            // SpriteTexture PNGs upload top-down (V=0 = PNG top row), so the
            // world-space UP direction must sample the LOW v (flipped v).
            vUV = vec2(aCorner.x * 0.5 + 0.5, 0.5 - aCorner.y * 0.5);
            vec3 w = uCenter + (uRight * aCorner.x + uUp * aCorner.y) * uSize;
            gl_Position = uPV * vec4(w, 1.0);
        }
        """;

    private static final String SPRITE_FS = """
        #version 330 core
        in vec2 vUV;
        uniform sampler2D uTex;
        uniform float uBright;
        out vec4 frag;
        void main() {
            vec4 t = texture(uTex, vUV);
            frag = vec4(t.rgb * uBright, t.a);
        }
        """;

    // shaders-lite sun glare: an untextured additive billboard. The vertex
    // shader passes how much the view ray aligns with the sun direction;
    // the fragment shader shapes a soft radial falloff around the center.
    private static final String GLARE_VS = """
        #version 330 core
        layout (location = 0) in vec2 aCorner;
        uniform mat4 uPV;
        uniform vec3 uCenter;
        uniform vec3 uRight;
        uniform vec3 uUp;
        uniform float uSize;
        uniform vec3 uCam;
        uniform vec3 uSunDir;
        out vec2 vCorner;
        out float vFacing;
        void main() {
            vCorner = aCorner;
            vec3 w = uCenter + (uRight * aCorner.x + uUp * aCorner.y) * uSize;
            vec3 vd = normalize(w - uCam);
            vFacing = clamp(dot(vd, uSunDir), 0.0, 1.0);
            gl_Position = uPV * vec4(w, 1.0);
        }
        """;

    private static final String GLARE_FS = """
        #version 330 core
        in vec2 vCorner;
        in float vFacing;
        uniform float uStrength;
        out vec4 frag;
        void main() {
            float d = length(vCorner);
            float fall = smoothstep(1.0, 0.0, d);
            fall *= fall;                              // soft halo falloff
            float a = fall * uStrength * vFacing * vFacing;
            frag = vec4(vec3(1.0, 0.93, 0.72), a);     // warm sunlight tint
        }
        """;

    private final Shader shader;
    private final Shader spriteShader;
    private final Shader glareShader;
    private final int emptyVao;
    private final int spriteVao;
    private final int spriteVbo;
    private int dawnCount = 0;
    private float prevSunY = 1f;

    public SkyRenderer() {
        shader = new Shader(VS, FS);
        spriteShader = new Shader(SPRITE_VS, SPRITE_FS);
        glareShader = new Shader(GLARE_VS, GLARE_FS);
        emptyVao = GL30.glGenVertexArrays();
        spriteVao = GL30.glGenVertexArrays();
        spriteVbo = GL15.glGenBuffers();
        GL30.glBindVertexArray(spriteVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, spriteVbo);
        FloatBuffer quad = MemoryUtil.memAllocFloat(6 * 2);
        // corner quad: (-1,-1) (1,-1) (1,1) (-1,-1) (1,1) (-1,1)
        quad.put(new float[] {-1, -1,  1, -1,  1, 1,  -1, -1,  1, 1,  -1, 1}).flip();
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, quad, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0);
        MemoryUtil.memFree(quad);
        GL30.glBindVertexArray(0);
    }

    /** Current vanilla moon phase tile index 0..7 (advances at every dawn). */
    private int moonPhase() {
        return Math.floorMod(dawnCount, 8);
    }

    /** Draws one camera-facing celestial sprite at cam +/- sunDir*dist. */
    private void drawCelestial(Matrix4f pv, float camX, float camY, float camZ,
                               float dx, float dy, float dz,
                               SpriteTexture tex, float bright) {
        if (tex == null) return;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return;
        dx /= len; dy /= len; dz /= len;
        // orthonormal billboard basis around the direction:
        // screen-right = d x worldUp, screen-up = right x d
        float rx, ry, rz;
        if (Math.abs(dy) > 0.99f) { rx = 1; ry = 0; rz = 0; }
        else { rx = -dz; ry = 0; rz = dx; }               // d x (0,1,0)
        float rl = (float) Math.sqrt(rx * rx + rz * rz);
        rx /= rl; rz /= rl;
        float ux = ry * dz - rz * dy;                      // right x d
        float uy = rz * dx - rx * dz;
        float uz = rx * dy - ry * dx;
        float cx = camX + dx * CELESTIAL_DIST;
        float cy = camY + dy * CELESTIAL_DIST;
        float cz = camZ + dz * CELESTIAL_DIST;
        spriteShader.use();
        spriteShader.setMat4("uPV", pv);
        spriteShader.set("uCenter", cx, cy, cz);
        spriteShader.set("uRight", rx, ry, rz);
        spriteShader.set("uUp", ux, uy, uz);
        spriteShader.set("uSize", CELESTIAL_SIZE);
        spriteShader.set("uBright", bright);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex.id);
        spriteShader.set("uTex", 0);
        GL30.glBindVertexArray(spriteVao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        GL30.glBindVertexArray(0);
    }

    /**
     * Draws the shaders-lite sun glare: an additive soft halo billboard
     * around the sun position (drawn like the celestial sprites but with a
     * procedural falloff instead of a texture). Reuses the sprite quad VAO.
     * Strength already carries the day-brightness scaling; the vertex
     * shader further scales it by dot(viewDir, sunDir) per corner.
     */
    private void drawGlare(Matrix4f pv, float camX, float camY, float camZ,
                           float dx, float dy, float dz, float strength) {
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f || strength <= 0.01f) return;
        dx /= len; dy /= len; dz /= len;
        // orthonormal billboard basis, exactly like drawCelestial
        float rx, ry, rz;
        if (Math.abs(dy) > 0.99f) { rx = 1; ry = 0; rz = 0; }
        else { rx = -dz; ry = 0; rz = dx; }               // d x (0,1,0)
        float rl = (float) Math.sqrt(rx * rx + rz * rz);
        rx /= rl; rz /= rl;
        float ux = ry * dz - rz * dy;                      // right x d
        float uy = rz * dx - rx * dz;
        float uz = rx * dy - ry * dx;
        float cx = camX + dx * CELESTIAL_DIST;
        float cy = camY + dy * CELESTIAL_DIST;
        float cz = camZ + dz * CELESTIAL_DIST;
        glareShader.use();
        glareShader.setMat4("uPV", pv);
        glareShader.set("uCenter", cx, cy, cz);
        glareShader.set("uRight", rx, ry, rz);
        glareShader.set("uUp", ux, uy, uz);
        glareShader.set("uSize", CELESTIAL_SIZE * 3f);
        glareShader.set("uCam", camX, camY, camZ);
        glareShader.set("uSunDir", dx, dy, dz);
        glareShader.set("uStrength", strength);
        GL30.glBindVertexArray(spriteVao);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);   // additive
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL30.glBindVertexArray(0);
    }

    public void render(Matrix4f invPV, float camX, float camY, float camZ,
                       float sunX, float sunY, float sunZ,
                       float zenithR, float zenithG, float zenithB,
                       float horizonR, float horizonG, float horizonB,
                       float belowR, float belowG, float belowB,
                       float night) {
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL30.glBindVertexArray(emptyVao);
        shader.use();
        shader.setMat4("uInvPV", invPV);
        shader.set("uCam", camX, camY, camZ);
        shader.set("uSunDir", sunX, sunY, sunZ);
        shader.set("uZenith", zenithR, zenithG, zenithB);
        shader.set("uHorizon", horizonR, horizonG, horizonB);
        shader.set("uBelow", belowR, belowG, belowB);
        shader.set("uNight", night);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        // ---- vanilla celestial sprites (sun + moon phase) ----------------------
        Matrix4f pv = new Matrix4f(invPV).invert();
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        float slen = (float) Math.sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ);
        if (slen > 1e-5f) {
            // dawn detection: sun crosses the horizon upward -> next moon phase
            float sunUp = sunY / slen;
            if (prevSunY <= 0f && sunUp > 0f) dawnCount++;
            prevSunY = sunUp;
            drawCelestial(pv, camX, camY, camZ, sunX, sunY, sunZ,
                    SpriteTexture.get("/textures/environment/sun.png"), 1.0f);
            SpriteTexture moon = SpriteTexture.get(
                    "/textures/environment/moon_" + moonPhase() + ".png");
            drawCelestial(pv, camX, camY, camZ, -sunX, -sunY, -sunZ,
                    moon, 0.4f + 0.6f * night);
            // ---- shaders-lite sun glare (Fancy graphics only): soft
            // additive halo around the sun. Strength scales with the day
            // brightness (night = 1 - day) so it dies at dusk and under
            // storm-darkened skies (Weather dims the light Game passes in);
            // the lightning flash is a UI overlay drawn AFTER the world, so
            // the two can never fight over the same pixels.
            if (com.mineclone.Options.get().fancyGraphics()) {
                float day = 1f - night;
                float glare = 0.30f * day * day * Math.max(0f, sunUp);
                drawGlare(pv, camX, camY, camZ, sunX, sunY, sunZ, glare);
            }
        }
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
    }

    public void dispose() {
        GL30.glDeleteVertexArrays(emptyVao);
        GL30.glDeleteVertexArrays(spriteVao);
        GL15.glDeleteBuffers(spriteVbo);
        shader.dispose();
        spriteShader.dispose();
        glareShader.dispose();
    }
}
