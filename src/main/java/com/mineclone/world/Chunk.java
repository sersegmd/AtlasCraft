package com.mineclone.world;

import com.mineclone.Config;

/**
 * A 16 x WORLD_HEIGHT x 16 column of blocks plus its two light channels
 * and the mesh geometry built from them. Geometry generation is pure CPU
 * work (no OpenGL), which lets tests run headless; the renderer uploads
 * the arrays.
 *
 * Meshing is GREEDY (spec section 6): coplanar visible faces of the same
 * block id are merged into larger quads. Merging is only allowed between
 * faces whose four corner light values are identical (compared exactly via
 * quantized keys), so lighting and ambient occlusion are never blended
 * across incompatible values. The shader re-tiles the texture across merged
 * quads via fract(), so a merged quad looks identical to the individual
 * quads it replaced. Corner light VALUES emitted at the reference cell are
 * the exact unquantized floats.
 */
public final class Chunk {
    public static final int SIZE   = Config.CHUNK_SIZE;
    public static final int HEIGHT = Config.WORLD_HEIGHT;
    public static final int VOL    = SIZE * SIZE * HEIGHT;

    public final int cx, cz;          // chunk coordinates
    public final int worldX, worldZ;  // world-space origin of this chunk

    public byte[] blocks = new byte[VOL];

    // Two flood-filled light channels (0..15 each), maintained by LightEngine.
    public byte[] skyLight   = new byte[VOL];
    public byte[] blockLight = new byte[VOL];
    public boolean lightDirty = true;

    public boolean meshDirty = true;
    public boolean dirtySave = false;

    /** True while a worker thread is computing light / rebuilding the mesh
     *  for this chunk (prevents double-submission of the same job). */
    public volatile boolean lightInFlight = false;
    public volatile boolean meshInFlight = false;

    /** Highest y that holds a non-air block. Bounds the meshing and lighting
     *  scans (the 356-high world is mostly empty sky above the terrain),
     *  which cuts both passes by roughly the empty fraction of the column.
     *  Kept up to date by set() and recomputeMaxSolidY(); starts at the top
     *  so a fresh chunk is scanned fully until its real height is known.
     *  volatile: workers mesh/light while the main thread edits blocks. */
    public volatile int maxSolidY = HEIGHT - 1;

    /** Scans down from the top for the highest non-air block. Called after
     *  bulk block assignment (generation, save load, network chunk). */
    public void recomputeMaxSolidY() {
        final int AREA = SIZE * SIZE;
        for (int y = HEIGHT - 1; y >= 0; y--) {
            int base = y * AREA;
            for (int i = 0; i < AREA; i++) {
                if (blocks[base + i] != Block.AIR) {
                    maxSolidY = y;
                    return;
                }
            }
        }
        maxSolidY = 0;   // fully empty chunk (bedrock is at y=0 in practice)
    }

    /** World-epoch this chunk was generated in (stale chunks are discarded). */
    public long genEpoch = -1;

    /** System nanotime when this chunk first became visible in the renderer.
     *  New chunks fade in over {@code Config.CHUNK_FADE_SECONDS} so terrain
     *  generation never pops abruptly onto the screen. */
    public long firstDrawnNanos = 0;

    // Geometry results (filled by buildGeometry). Layout per vertex (11 floats):
    // x, y, z, uvLocal(2), tileOrigin(2), uvScale(2), skyLight, blockLight.
    // uvLocal is in block units (0..extent) and is fract()-tiled in the
    // fragment shader inside the atlas tile described by tileOrigin/uvScale.
    // Face shade + ambient occlusion are pre-multiplied into BOTH light
    // values; the shader combines them with the day factor.
    public float[] opaqueVerts = new float[0];
    public int     opaqueCount = 0;
    public float[] transVerts  = new float[0];
    public int     transCount  = 0;

    public Chunk(int cx, int cz) {
        this.cx = cx;
        this.cz = cz;
        this.worldX = cx * SIZE;
        this.worldZ = cz * SIZE;
    }

    public static int index(int lx, int y, int lz) {
        return lx + lz * SIZE + y * SIZE * SIZE;
    }

    public byte get(int lx, int y, int lz) {
        if (y < 0) return Block.BEDROCK;
        if (y >= HEIGHT) return Block.AIR;
        return blocks[index(lx, y, lz)];
    }

    public void set(int lx, int y, int lz, byte id) {
        if (y < 0 || y >= HEIGHT) return;
        blocks[index(lx, y, lz)] = id;
        // maintain the content-height bound: raise cheaply, rescan when the
        // top block itself is removed
        if (id != Block.AIR) {
            if (y > maxSolidY) maxSolidY = y;
        } else if (y == maxSolidY) {
            int AREA = SIZE * SIZE;
            for (int yy = y; yy >= 0; yy--) {
                int base = yy * AREA;
                for (int i = 0; i < AREA; i++) {
                    if (blocks[base + i] != Block.AIR) {
                        maxSolidY = yy;
                        return;
                    }
                }
            }
            maxSolidY = 0;
        }
    }

    // ---- Face tables --------------------------------------------------------
    // Direction order: 0 +Y, 1 -Y, 2 +X, 3 -X, 4 +Z, 5 -Z
    //
    // ORIENTATION CONTRACT (single source of truth for the whole engine):
    //  - World axes: +X = east, +Y = up, +Z = south (right-handed, Y up).
    //  - Every face's four corners are listed so that triangles (0,1,2) and
    //    (0,2,3) have a counter-clockwise winding when seen from OUTSIDE the
    //    block, i.e. cross(v1-v0, v2-v0) equals the outward normal. This
    //    matches OpenGL's default glFrontFace(GL_CCW) with back-face culling.
    //  - The tangent axes below give the mask (u,v) grid; the fragment shader
    //    maps texture u along U and texture v along V, so the v axis of every
    //    side face is +Y: textures always stand upright. For the +X and -Z
    //    faces the U axis runs against the viewer's screen-right direction,
    //    so FACE_UV_MIRROR flips the texture u to keep textures unmirrored.
    static final int[][] FACE_NORMAL = {
        {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };
    static final float[][][] FACE_CORNERS = {
        {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // +Y (u=x, v=z)
        {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}}, // -Y (u=x, v=z)
        {{1, 1, 0}, {1, 1, 1}, {1, 0, 1}, {1, 0, 0}}, // +X (u=z, v=y)
        {{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}}, // -X (u=z, v=y)
        {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}}, // +Z (u=x, v=y)
        {{1, 0, 0}, {0, 0, 0}, {0, 1, 0}, {1, 1, 0}}, // -Z (u=x, v=y)
    };
    // True when the texture u axis must be flipped (w - u) so textures are
    // not mirrored on the +X and -Z faces (see contract above).
    static final boolean[] FACE_UV_MIRROR = {false, false, true, false, false, true};
    // Classic Minecraft directional shade: up 1.0, down 0.5, north/south
    // (Z faces) 0.8, east/west (X faces) 0.6.
    static final float[] FACE_SHADE = {1.0f, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f};
    static final float[] AO_LEVEL   = {1.0f, 0.78f, 0.60f, 0.45f};

    /** Graphics quality toggle (Options -> Graphics Fast/Fancy). When false,
     *  ambient occlusion is skipped ("Fast" look); flipping it re-meshes the
     *  world because AO is part of the greedy merge key. */
    public static volatile boolean AO_ENABLED = true;

    // Tangent axes per face: [0] = greedy-mask U axis, [1] = mask V axis.
    // axis 0=x, 1=y, 2=z.
    static final int[][] FACE_TANGENTS = {
        {0, 2}, {0, 2}, {2, 1}, {2, 1}, {0, 1}, {0, 1}
    };
    /** The remaining (normal) axis for each face. */
    static final int[] FACE_NORMAL_AXIS = {1, 1, 0, 0, 2, 2};

    /** FACE_CORNERS index at each mask corner position (mu*2+mv). */
    private static final int[][] CORNER_AT_MASK = new int[6][4];

    static {
        for (int f = 0; f < 6; f++) {
            int au = FACE_TANGENTS[f][0], av = FACE_TANGENTS[f][1];
            for (int c = 0; c < 4; c++) {
                float[] ca = FACE_CORNERS[f][c];
                CORNER_AT_MASK[f][(int) ca[au] * 2 + (int) ca[av]] = c;
            }
        }
    }

    /**
     * Headless verification of the orientation contract: for every face,
     * the triangle (0,1,2) winding must produce exactly the outward normal,
     * and the four corners must cover all four mask positions. Returns null
     * when correct, otherwise a description of the violation.
     */
    public static String verifyOrientationContract() {
        for (int f = 0; f < 6; f++) {
            float[][] cs = FACE_CORNERS[f];
            float[] v0 = cs[0], v1 = cs[1], v2 = cs[2];
            float e1x = v1[0] - v0[0], e1y = v1[1] - v0[1], e1z = v1[2] - v0[2];
            float e2x = v2[0] - v0[0], e2y = v2[1] - v0[1], e2z = v2[2] - v0[2];
            float nx = e1y * e2z - e1z * e2y;
            float ny = e1z * e2x - e1x * e2z;
            float nz = e1x * e2y - e1y * e2x;
            int[] n = FACE_NORMAL[f];
            if (nx != n[0] || ny != n[1] || nz != n[2]) {
                return "face " + f + " winding normal (" + nx + "," + ny + "," + nz
                        + ") != outward normal (" + n[0] + "," + n[1] + "," + n[2] + ")";
            }
            boolean[] seen = new boolean[4];
            for (float[] c : cs) {
                int idx = (int) c[FACE_TANGENTS[f][0]] * 2 + (int) c[FACE_TANGENTS[f][1]];
                if (idx < 0 || idx > 3 || seen[idx]) {
                    return "face " + f + " does not cover the 4 mask corners uniquely";
                }
                seen[idx] = true;
            }
        }
        return null;
    }

    // Simple growable float buffer
    private static final class Verts {
        float[] a = new float[32768];
        int n = 0;

        void ensure(int extra) {
            if (n + extra > a.length) {
                float[] b = new float[Math.max(a.length * 2, n + extra)];
                System.arraycopy(a, 0, b, 0, n);
                a = b;
            }
        }

        void vertex(float x, float y, float z, float u, float v,
                    float tu, float tv, float su, float sv, float sky, float blk) {
            ensure(11);
            a[n++] = x; a[n++] = y; a[n++] = z;
            a[n++] = u; a[n++] = v;
            a[n++] = tu; a[n++] = tv;
            a[n++] = su; a[n++] = sv;
            a[n++] = sky; a[n++] = blk;
        }

        float[] trim() {
            float[] out = new float[n];
            System.arraycopy(a, 0, out, 0, n);
            return out;
        }
    }

    // ---- Local chunk-aware sampling (self + 8 neighbours) --------------------

    private Chunk[] nb9; // 3x3 neighbourhood, resolved once per build

    private void resolveNeighbours(World world) {
        nb9 = new Chunk[9];
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                nb9[(dz + 1) * 3 + (dx + 1)] = world.getChunk(cx + dx, cz + dz);
            }
        }
    }

    private Chunk chunkFor(int lx, int lz) {
        int ox = lx < 0 ? -1 : (lx >= SIZE ? 1 : 0);
        int oz = lz < 0 ? -1 : (lz >= SIZE ? 1 : 0);
        return nb9[(oz + 1) * 3 + (ox + 1)];
    }

    private static int adjust(int v) {
        return v - (v < 0 ? -SIZE : (v >= SIZE ? SIZE : 0));
    }

    private byte blockAt(int lx, int y, int lz) {
        if (y < 0) return Block.BEDROCK;
        if (y >= HEIGHT) return Block.AIR;
        Chunk c = chunkFor(lx, lz);
        if (c == null) return Block.AIR;
        return c.blocks[index(adjust(lx), y, adjust(lz))];
    }

    private int skyAt(int lx, int y, int lz) {
        if (y < 0) return 0;
        if (y >= HEIGHT) return 15;
        Chunk c = chunkFor(lx, lz);
        if (c == null) return 15;
        return c.skyLight[index(adjust(lx), y, adjust(lz))] & 0xFF;
    }

    private int blkAt(int lx, int y, int lz) {
        if (y < 0 || y >= HEIGHT) return 0;
        Chunk c = chunkFor(lx, lz);
        if (c == null) return 0;
        return c.blockLight[index(adjust(lx), y, adjust(lz))] & 0xFF;
    }

    private static boolean occludes(byte id) {
        return Block.by(id).lightOpacity >= 15;
    }

    /**
     * Smooth light + AO for one face corner, integer form (used both for
     * the vertex values and as the greedy merge key, so merged quads only
     * ever combine faces with identical corner lighting).
     * out[0]=sky sum, out[1]=block sum, out[2]=sample count, out[3]=ao level.
     */
    private void cornerLightInt(int lx, int y, int lz, int f, int corner, int[] out) {
        int[] n = FACE_NORMAL[f];
        int bx = lx + n[0], by = y + n[1], bz = lz + n[2];
        int[] t = FACE_TANGENTS[f];
        float[] cornerAbs = FACE_CORNERS[f][corner];
        int cu = (int) cornerAbs[t[0]] * 2 - 1;
        int cv = (int) cornerAbs[t[1]] * 2 - 1;
        int ux = t[0] == 0 ? cu : 0, uy = t[0] == 1 ? cu : 0, uz = t[0] == 2 ? cu : 0;
        int vx = t[1] == 0 ? cv : 0, vy = t[1] == 1 ? cv : 0, vz = t[1] == 2 ? cv : 0;

        boolean occU = occludes(blockAt(bx + ux, by + uy, bz + uz));
        boolean occV = occludes(blockAt(bx + vx, by + vy, bz + vz));
        boolean occC = occludes(blockAt(bx + ux + vx, by + uy + vy, bz + uz + vz));

        int sky = skyAt(bx, by, bz), blk = blkAt(bx, by, bz), count = 1;
        if (!occU) { sky += skyAt(bx + ux, by + uy, bz + uz); blk += blkAt(bx + ux, by + uy, bz + uz); count++; }
        if (!occV) { sky += skyAt(bx + vx, by + vy, bz + vz); blk += blkAt(bx + vx, by + vy, bz + vz); count++; }
        if (!occC) { sky += skyAt(bx + ux + vx, by + uy + vy, bz + uz + vz);
                     blk += blkAt(bx + ux + vx, by + uy + vy, bz + uz + vz); count++; }

        int ao = AO_ENABLED
                ? ((occU && occV) ? 3 : (occU ? 1 : 0) + (occV ? 1 : 0) + (occC ? 1 : 0))
                : 0;
        out[0] = sky; out[1] = blk; out[2] = count; out[3] = ao;
    }

    /** Float vertex light for one corner (shade + AO pre-multiplied). */
    private float cornerSkyF(int f, int[] cl) {
        float shade = FACE_SHADE[f] * AO_LEVEL[cl[3]];
        return (cl[0] / (float) cl[2]) / 15f * shade;
    }

    private float cornerBlkF(int f, int[] cl) {
        float shade = FACE_SHADE[f] * AO_LEVEL[cl[3]];
        return (cl[1] / (float) cl[2]) / 15f * shade;
    }

    // ---- Atlas UV access ------------------------------------------------------

    private volatile float[][] atlasUVs;

    /** Installed from World before meshing (see World.setAtlasUVs). */
    public void setAtlasUVs(float[][] uvs) {
        this.atlasUVs = uvs;
    }

    private float[] atlasUV(int tile) {
        float[][] t = atlasUVs;
        return t != null ? t[tile] : new float[] {0, 0, 1, 1};
    }

    /**
     * Rebuilds the visible-face geometry of this chunk with GREEDY mesh
     * merging, per-vertex smooth lighting and ambient occlusion. Faces are
     * emitted where the neighbour block does not occlude them. Two sets are
     * produced: opaque geometry (solid + alpha-tested leaves/glass/plants/
     * torches/wire) and translucent geometry (water), drawn blended.
     */
    public void buildGeometry(World world) {
        resolveNeighbours(world);
        Verts op = new Verts();
        Verts tr = new Verts();

        greedyPass(op, tr);

        this.opaqueVerts = op.trim();
        this.opaqueCount = op.n / 11;
        this.transVerts  = tr.trim();
        this.transCount  = tr.n / 11;
        this.meshDirty   = false;
    }

    // ---- Greedy meshing -------------------------------------------------------

    // Cell light tuples per mask corner (indexed [mu*2+mv]) and cell position.
    private final int[][] cellLights = new int[4][4];
    private final int[] clTmp = new int[4];
    /** Preallocated per-visible-cell corner light tuples (no allocation in
     *  the hot meshing loop - the old code allocated 4 arrays per cell). */
    private final int[][] snap = new int[4][4];
    private final int[] cellOrigins = new int[SIZE * HEIGHT * 3];

    private void greedyPass(Verts op, Verts tr) {
        // Content bound: nothing above maxSolidY can emit a face or cast
        // shadow, so both sweep axes stop there (the world is 356 high but
        // terrain tops out far lower - this skips the empty sky fraction).
        final int topY = Math.min(HEIGHT, maxSolidY + 1);
        for (int f = 0; f < 6; f++) {
            int maskU = SIZE;                       // mask width  (u axis size)
            int maskV = (f < 2) ? SIZE : topY;      // mask height (v axis size)
            int slices = (f < 2) ? topY : SIZE;     // sweep along the normal axis
            int total = maskU * maskV;
            long[] keyA = new long[total];
            long[] keyB = new long[total];
            int nNormal = FACE_NORMAL[f][FACE_NORMAL_AXIS[f]];

            for (int slice = 0; slice < slices; slice++) {
                // ---- build the mask for this slice ----
                java.util.Arrays.fill(keyA, -1L);
                java.util.Arrays.fill(keyB, -1L);
                for (int v = 0; v < maskV; v++) {
                    for (int u = 0; u < maskU; u++) {
                        // block position from (slice, u, v) in face axes
                        int lx, y, lz;
                        if (f < 2)      { lx = u; y = slice; lz = v; }
                        else if (f < 4) { lx = slice; y = v; lz = u; }
                        else            { lx = u; y = v; lz = slice; }

                        byte id = blockAt(lx, y, lz);
                        if (id == Block.AIR) continue;
                        Block self = Block.by(id);
                        if (self.shape != Block.SHAPE_CUBE
                                && self.shape != Block.SHAPE_FLUID) continue;

                        int nx = lx + FACE_NORMAL[f][0];
                        int ny = y  + FACE_NORMAL[f][1];
                        int nz = lz + FACE_NORMAL[f][2];
                        byte nb = blockAt(nx, ny, nz);
                        Block N = Block.by(nb);

                        boolean draw;
                        if (Block.isFluid(id))      draw = !N.opaque && !Block.sameFluid(id, nb);
                        else if (id == Block.GLASS) draw = !N.opaque && nb != Block.GLASS;
                        else                        draw = !N.opaque;
                        if (!draw) continue;
                        if (f == 0 && self.texTop < 0) continue;
                        if (f == 1 && self.texBottom < 0) continue;
                        if (f >= 2 && sideTile(self, f) < 0) continue;

                        // A fluid face whose top edge is lowered: the cell has
                        // no same-fluid above (sources/flowing sit lower than
                        // the block top; falling columns fill it completely).
                        boolean lowerTop = Block.isFluid(id)
                                && !Block.sameFluid(id, blockAt(lx, y + 1, lz));

                        // corner light tuples indexed by mask corner (mu*2+mv)
                        int au = FACE_TANGENTS[f][0], av = FACE_TANGENTS[f][1];
                        for (int c = 0; c < 4; c++) {
                            float[] cornerAbs = FACE_CORNERS[f][c];
                            int cmu = (int) cornerAbs[au], cmv = (int) cornerAbs[av];
                            cornerLightInt(lx, y, lz, f, c, clTmp);
                            int[] dst = snap[cmu * 2 + cmv];
                            dst[0] = clTmp[0]; dst[1] = clTmp[1];
                            dst[2] = clTmp[2]; dst[3] = clTmp[3];
                        }
                        keyA[v * maskU + u] = packKeyA(id, lowerTop, f, snap);
                        keyB[v * maskU + u] = packKeyB(f, snap);
                        cellOrigins[(v * maskU + u) * 3]     = lx;
                        cellOrigins[(v * maskU + u) * 3 + 1] = y;
                        cellOrigins[(v * maskU + u) * 3 + 2] = lz;
                    }
                }

                // ---- greedy rectangle merging over the mask ----
                for (int v = 0; v < maskV; v++) {
                    for (int u = 0; u < maskU; u++) {
                        int i = v * maskU + u;
                        long a = keyA[i];
                        if (a == -1L) continue;
                        long b = keyB[i];

                        // grow width
                        int w = 1;
                        while (u + w < maskU && keyA[i + w] == a && keyB[i + w] == b) w++;
                        // grow height
                        int h = 1;
                        grow:
                        while (v + h < maskV) {
                            int row = i + h * maskU;
                            for (int k = 0; k < w; k++) {
                                if (keyA[row + k] != a || keyB[row + k] != b) break grow;
                            }
                            h++;
                        }

                        // clear the merged cells
                        for (int dv = 0; dv < h; dv++) {
                            int row = i + dv * maskU;
                            for (int du = 0; du < w; du++) keyA[row + du] = -1L;
                        }

                        emitGreedyQuad(op, tr, f, w, h, a, b, nNormal,
                                cellOrigins[i * 3], cellOrigins[i * 3 + 1], cellOrigins[i * 3 + 2]);
                        u += w - 1;
                    }
                }
            }
        }

        // ---- special (non-cube) shapes: no merging, per-block emission ----
        for (int y = 0; y <= maxSolidY; y++) {
            int base = y * SIZE * SIZE;
            for (int lz = 0; lz < SIZE; lz++) {
                for (int lx = 0; lx < SIZE; lx++) {
                    byte id = blocks[base + lz * SIZE + lx];
                    if (id == Block.AIR) continue;
                    Block self = Block.by(id);
                    if (self.shape == Block.SHAPE_CROSS) emitCross(op, lx, y, lz, self);
                    else if (self.shape == Block.SHAPE_TORCH) emitTorch(op, lx, y, lz, self);
                    else if (self.shape == Block.SHAPE_FLAT) emitFlat(op, lx, y, lz, self);
                    else if (self.shape == Block.SHAPE_SLAB) emitSlab(op, lx, y, lz, self);
                    else if (self.shape == Block.SHAPE_DOOR) emitDoor(op, lx, y, lz, id);
                    else if (self.shape == Block.SHAPE_LADDER) emitLadder(op, lx, y, lz, self);
                }
            }
        }
    }

    /** Packs id + flags + the 4 quantized sky values into one long. */
    private long packKeyA(byte id, boolean lowerTop, int f, int[][] corners) {
        long k = ((long) (id & 0xFF) << 56) | (lowerTop ? 1L << 55 : 0L);
        for (int m = 0; m < 4; m++) {
            float v = cornerSkyF(f, corners[m]);
            int q = (int) (v * 255f + 0.5f) & 0xFF;
            k |= (long) q << (47 - m * 8);
        }
        return k;
    }

    /** Packs the 4 quantized block-light values into the second long. */
    private long packKeyB(int f, int[][] corners) {
        long k = 0;
        for (int m = 0; m < 4; m++) {
            float v = cornerBlkF(f, corners[m]);
            int q = (int) (v * 255f + 0.5f) & 0xFF;
            k |= (long) q << (56 - m * 8);
        }
        return k;
    }

    /**
     * Emits one merged quad. (w, h) is the size in blocks; keyA/keyB carry
     * the reference cell's id + corner-light keys. Exact corner lights are
     * recomputed at the reference cell; positions are computed directly in
     * face-axis space.
     */
    private void emitGreedyQuad(Verts op, Verts tr, int f, int w, int h,
                                long keyA, long keyB, int nNormal,
                                int lx, int y, int lz) {
        byte id = (byte) ((keyA >> 56) & 0xFF);
        boolean lowerTop = (keyA & (1L << 55)) != 0;
        Block self = Block.by(id);
        boolean isWater = Block.isWater(id);
        boolean isFluid = Block.isFluid(id);
        // fluid surface height (spec section 5): sources sit slightly below
        // the block top, deeper levels sit lower, falling columns fill it
        float lower = isFluid && lowerTop ? 1f - Block.fluidHeight(id)
                    : lowerTop ? 0.125f : 0f;

        int tile = (f == 0) ? self.texTop : (f == 1) ? self.texBottom : sideTile(self, f);
        if (tile < 0) return;
        float[] uvr = atlasUV(tile);

        int au = FACE_TANGENTS[f][0], av = FACE_TANGENTS[f][1];
        int an = FACE_NORMAL_AXIS[f];
        float planeOff = nNormal > 0 ? 1f : 0f;
        // stained glass + ice are uniformly translucent (alpha ~102-190 in
        // the vanilla textures) - they need the blended pass, not cutout
        boolean translucent = isWater || Block.isStainedGlass(id) || id == Block.ICE;
        Verts sink = translucent ? tr : op;

        float[][] quad = new float[4][11];
        boolean mirrorU = FACE_UV_MIRROR[f];
        for (int c = 0; c < 4; c++) {
            float[] ca = FACE_CORNERS[f][c];
            int cmu = (int) ca[au], cmv = (int) ca[av];

            float[] pos = {lx, y, lz};
            pos[au] += cmu * w;
            pos[av] += cmv * h;
            pos[an] += planeOff;
            float vx = pos[0], vy = pos[1], vz = pos[2];
            if (lower > 0f && ca[1] == 1f) vy -= lower;

            int cRef = CORNER_AT_MASK[f][cmu * 2 + cmv];
            cornerLightInt(lx, y, lz, f, cRef, clTmp);
            float sky = cornerSkyF(f, clTmp);
            float blk = cornerBlkF(f, clTmp);

            // u runs along the face's screen-right direction: on +X and -Z
            // faces the mask u axis is inverted so textures are unmirrored.
            float uu = mirrorU ? (w - cmu * w) : (cmu * w);
            quad[c][0] = vx;       quad[c][1] = vy;    quad[c][2] = vz;
            quad[c][3] = uu;       quad[c][4] = cmv * h;
            quad[c][5] = uvr[0];   quad[c][6] = uvr[1];
            quad[c][7] = uvr[2];   quad[c][8] = uvr[3];
            quad[c][9] = sky;      quad[c][10] = blk;
        }
        sinkTri(sink, quad, 0, 1, 2);
        sinkTri(sink, quad, 0, 2, 3);
    }

    private static void sinkTri(Verts sink, float[][] quad, int i0, int i1, int i2) {
        for (int i : new int[] {i0, i1, i2}) {
            float[] q = quad[i];
            sink.vertex(q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], q[9], q[10]);
        }
    }

    /** Per-side atlas tile: face 2 = +X east, 3 = -X west, 4 = +Z south,
     *  5 = -Z north. Falls back to texSide when the specific face tile is
     *  not overridden. */
    private static int sideTile(Block b, int f) {
        int t = switch (f) {
            case 2 -> b.texEast;
            case 3 -> b.texWest;
            case 4 -> b.texSouth;
            case 5 -> b.texNorth;
            default -> b.texSide;
        };
        return t >= 0 ? t : b.texSide;
    }

    // ---- Non-cube shapes -----------------------------------------------------

    /** Two crossed quads, each emitted double-sided. */
    private void emitCross(Verts sink, int lx, int y, int lz, Block self) {
        float[] uvr = atlasUV(self.texSide);
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), self.lightEmission) / 15f;

        float x0 = lx + 0.146f, x1 = lx + 0.854f;
        float z0 = lz + 0.146f, z1 = lz + 0.854f;
        float y0 = y, y1 = y + 1.0f;
        float u0 = uvr[0], v0 = uvr[1], su = uvr[2], sv = uvr[3];

        // diagonal A: (x0,z0)-(x1,z1); diagonal B: (x1,z0)-(x0,z1)
        crossQuad(sink, x0, z0, x1, z1, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, x1, z1, x0, z0, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, x1, z0, x0, z1, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, x0, z1, x1, z0, y0, y1, u0, v0, su, sv, sky, blk);
    }

    /** One vertical quad between two base corners (bx0,bz0)->(bx1,bz1). */
    private void crossQuad(Verts sink, float bx0, float bz0, float bx1, float bz1,
                           float y0, float y1, float u0, float v0, float su, float sv,
                           float sky, float blk) {
        sink.vertex(bx0, y0, bz0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(bx1, y0, bz1, 1, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(bx1, y1, bz1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(bx0, y0, bz0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(bx1, y1, bz1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(bx0, y1, bz0, 0, 1, u0, v0, su, sv, sky, blk);
    }

    private void emitTorch(Verts sink, int lx, int y, int lz, Block self) {
        float[] uvr = atlasUV(self.texSide);
        // Sub-UV: only the stick column (px 5..10) of the torch tile.
        float su0 = uvr[0] + 5 / 16f * uvr[2];
        float su1 = uvr[0] + 10 / 16f * uvr[2];
        float sv0 = uvr[1];
        float sv1 = uvr[1] + uvr[3];

        float cx0 = lx + 7 / 16f, cx1 = lx + 9 / 16f;
        float cz0 = lz + 7 / 16f, cz1 = lz + 9 / 16f;
        float y0 = y, y1 = y + 10 / 16f;
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), self.lightEmission) / 15f; // self-lit
        emitBox(sink, cx0, y0, cz0, cx1, y1, cz1,
                su0, sv0, su1 - su0, sv1 - sv0, sky, blk);
    }

    /** Flat horizontal quad near the floor (redstone wire), double-sided. */
    private void emitFlat(Verts sink, int lx, int y, int lz, Block self) {
        float[] uvr = atlasUV(self.texSide);
        float h = y + 0.0625f;
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), self.lightEmission) / 15f;
        float x0 = lx, x1 = lx + 1, z0 = lz, z1 = lz + 1;
        // up-facing side (CCW seen from above, normal +Y)
        sink.vertex(x0, h, z0, 0, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x0, h, z1, 0, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z1, 1, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x0, h, z0, 0, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z1, 1, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z0, 1, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        // down-facing side (CCW seen from below, normal -Y)
        sink.vertex(x0, h, z0, 0, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z0, 1, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z1, 1, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x0, h, z0, 0, 0, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x1, h, z1, 1, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
        sink.vertex(x0, h, z1, 0, 1, uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
    }

    // ---- Slabs, doors and ladders ---------------------------------------------

    /** Half-height slab box (stone slab, wooden slab, beds). */
    private void emitSlab(Verts sink, int lx, int y, int lz, Block self) {
        float[] uvr = atlasUV(self.texSide);
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), self.lightEmission) / 15f;
        emitBox(sink, lx, y, lz, lx + 1, y + 0.5f, lz + 1,
                uvr[0], uvr[1], uvr[2], uvr[3], sky, blk);
    }

    /** Thin door panel: closed sits against one cell edge, open is rotated. */
    private void emitDoor(Verts sink, int lx, int y, int lz, byte id) {
        float[] uvr = atlasUV(Block.isDoorLower(id)
                ? com.mineclone.render.TextureAtlas.T_DOOR_LOWER : com.mineclone.render.TextureAtlas.T_DOOR_UPPER);
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), 0) / 15f;
        float t = 3 / 16f;
        float u0 = uvr[0], v0 = uvr[1], su = uvr[2], sv = uvr[3];
        switch (Block.doorEdge(id)) {
            case 0 -> emitBox(sink, lx, y, lz, lx + 1, y + 1, lz + t, u0, v0, su, sv, sky, blk);
            case 1 -> emitBox(sink, lx, y, lz + 1 - t, lx + 1, y + 1, lz + 1, u0, v0, su, sv, sky, blk);
            case 2 -> emitBox(sink, lx, y, lz, lx + t, y + 1, lz + 1, u0, v0, su, sv, sky, blk);
            default -> emitBox(sink, lx + 1 - t, y, lz, lx + 1, y + 1, lz + 1, u0, v0, su, sv, sky, blk);
        }
    }

    /** Ladder: thin panels on every cell wall (climbable from any side). */
    private void emitLadder(Verts sink, int lx, int y, int lz, Block self) {
        float[] uvr = atlasUV(self.texSide);
        float sky = skyAt(lx, y, lz) / 15f;
        float blk = Math.max(blkAt(lx, y, lz), self.lightEmission) / 15f;
        float y0 = y, y1 = y + 1;
        float i = 1 / 16f;
        float u0 = uvr[0], v0 = uvr[1], su = uvr[2], sv = uvr[3];
        // 4 wall panels, each drawn from both sides (see-through texture)
        crossQuad(sink, lx, lz + i, lx + 1, lz + i, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + 1, lz + i, lx, lz + i, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx, lz + 1 - i, lx + 1, lz + 1 - i, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + 1, lz + 1 - i, lx, lz + 1 - i, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + i, lz, lx + i, lz + 1, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + i, lz + 1, lx + i, lz, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + 1 - i, lz, lx + 1 - i, lz + 1, y0, y1, u0, v0, su, sv, sky, blk);
        crossQuad(sink, lx + 1 - i, lz + 1, lx + 1 - i, lz, y0, y1, u0, v0, su, sv, sky, blk);
    }

    /** Emits all 6 faces of an axis-aligned box with the given sub-UVs. */
    private void emitBox(Verts sink,
                         float x0, float y0, float z0,
                         float x1, float y1, float z1,
                         float u0, float v0, float su, float sv,
                         float sky, float blk) {
        // Winding contract: each face is CCW seen from outside, matching the
        // FACE_CORNERS table (see the orientation contract at the top).
        // +Y (u=x, v=z)
        sink.vertex(x0, y1, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z1, 0, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z0, 1, 0, u0, v0, su, sv, sky, blk);
        // -Y (u=x, v=z)
        sink.vertex(x0, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z0, 1, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z1, 0, 1, u0, v0, su, sv, sky, blk);
        // +X (u=z mirrored, v=y): u flipped so textures are unmirrored.
        // ORIENTATION CONTRACT (matches FACE_UV_MIRROR[2] / emitGreedyQuad):
        // viewed from outside (east, looking west) screen-right is north
        // (z0), so texture u = 0 at z1 and u = 1 at z0. The old corner table
        // had u=0 at z0, mirroring the east faces of slabs, doors and torch
        // boxes relative to every other +X face in the engine.
        sink.vertex(x1, y1, z0, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z1, 0, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z1, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z0, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z1, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z0, 1, 0, u0, v0, su, sv, sky, blk);
        // -X (u=z, v=y)
        sink.vertex(x0, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z1, 1, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z0, 0, 1, u0, v0, su, sv, sky, blk);
        // +Z (u=x, v=y)
        sink.vertex(x0, y0, z1, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z1, 1, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z1, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z1, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z1, 0, 1, u0, v0, su, sv, sky, blk);
        // -Z (u=x mirrored, v=y): u flipped so textures are unmirrored
        sink.vertex(x1, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y0, z0, 1, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z0, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y0, z0, 0, 0, u0, v0, su, sv, sky, blk);
        sink.vertex(x0, y1, z0, 1, 1, u0, v0, su, sv, sky, blk);
        sink.vertex(x1, y1, z0, 0, 1, u0, v0, su, sv, sky, blk);
    }
}
