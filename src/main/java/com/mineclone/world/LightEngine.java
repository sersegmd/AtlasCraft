package com.mineclone.world;

/**
 * Chunk-local flood-fill lighting, the classic Minecraft algorithm:
 *
 *  - Sky light: every column is filled top-down with light 15 while it is
 *    fully transparent to light; then a BFS spreads light into overhangs,
 *    caves and behind leaves, losing 1 level per step (plus extra for the
 *    opacity of the block being entered).
 *  - Block light: every light-emitting block (torch 14, glowstone 15) seeds
 *    a BFS with its emission level; borders seed from the neighbouring
 *    chunks' current light so light crosses chunk boundaries.
 *
 * Each chunk stores two byte arrays (sky + block channel). On a block edit
 * the affected chunk and its 4 neighbours are recomputed, which keeps the
 * result exact while staying cheap (a 16x356x16 relight takes ~1 ms).
 */
public final class LightEngine {
    private LightEngine() {}

    private static final int SIZE = Chunk.SIZE;
    private static final int HEIGHT = Chunk.HEIGHT;
    private static final int AREA = SIZE * SIZE;

    /** Simple growable int FIFO used by the BFS. */
    private static final class LightQueue {
        int[] a = new int[1 << 14];
        int head, tail;

        boolean isEmpty() { return head >= tail; }

        int pop() { return a[head++]; }

        void push(int v) {
            if (tail == a.length) {
                if (head > a.length / 2) { // compact: BFS tail advances slowly
                    System.arraycopy(a, head, a, 0, tail - head);
                    tail -= head;
                    head = 0;
                } else {
                    int[] n = new int[a.length * 2];
                    System.arraycopy(a, head, n, 0, tail - head);
                    tail -= head;
                    head = 0;
                    a = n;
                }
            }
            a[tail++] = v;
        }
    }

    /** Recomputes both light channels of one chunk in place. */
    public static void compute(World world, Chunk c) {
        computeChannel(world, c, true);   // sky
        computeChannel(world, c, false);  // block light
        c.lightDirty = false;
    }

    private static void computeChannel(World world, Chunk c, boolean sky) {
        final byte[] light = sky ? c.skyLight : c.blockLight;
        final short[] blocks = c.blocks;   // W1: widened cells
        LightQueue q = new LightQueue();

        // Content bound: everything above the chunk's highest non-air block
        // is open sky (sky light 15, block light 0) - fill it directly and
        // start the scans there instead of walking the full 356-high column.
        final int top = Math.min(HEIGHT - 1, Math.max(0, c.maxSolidY));
        final int AREA = SIZE * SIZE;
        final int aboveVol = (top + 1) * AREA;   // cells strictly above top

        java.util.Arrays.fill(light, (byte) 0);

        if (sky) {
            // Open sky above the terrain: uniform light 15, no BFS needed.
            if (aboveVol < light.length) {
                java.util.Arrays.fill(light, aboveVol, light.length, (byte) 15);
            }
            // Straight-down sunlight: fill from the content top until the
            // first block that attenuates light.
            for (int lz = 0; lz < SIZE; lz++) {
                for (int lx = 0; lx < SIZE; lx++) {
                    for (int y = top; y >= 0; y--) {
                        int idx = index(lx, y, lz);
                        if (opacity(blocks[idx]) > 0) break;
                        light[idx] = 15;
                        q.push(idx);
                    }
                }
            }
        } else {
            // Light sources inside the chunk (all of them sit at or below
            // the content top because set() raises maxSolidY for placement).
            for (int i = 0; i < aboveVol; i++) {
                int em = Block.by(blocks[i] & 0xFFFF).lightEmission;
                if (em > 0) {
                    light[i] = (byte) em;
                    q.push(i);
                }
            }
        }

        // Border seeds: light flowing in from the four neighbours.
        // Neighbour chunks are looked up once per side, not per cell.
        Chunk nbWest  = world.getChunk(c.cx - 1, c.cz);
        Chunk nbEast  = world.getChunk(c.cx + 1, c.cz);
        Chunk nbNorth = world.getChunk(c.cx, c.cz - 1);
        Chunk nbSouth = world.getChunk(c.cx, c.cz + 1);
        for (int y = 0; y < HEIGHT; y++) {
            for (int t = 0; t < SIZE; t++) {
                seedFrom(c, sky, light, q, nbWest,  SIZE - 1, y, t, 0, y, t);
                seedFrom(c, sky, light, q, nbEast,  0, y, t, SIZE - 1, y, t);
                seedFrom(c, sky, light, q, nbNorth, t, y, SIZE - 1, t, y, 0);
                seedFrom(c, sky, light, q, nbSouth, t, y, 0, t, y, SIZE - 1);
            }
        }

        // BFS: spread light through the chunk, honouring opacity.
        while (!q.isEmpty()) {
            int idx = q.pop();
            int l = light[idx] & 0xFF;
            if (l <= 1) continue;
            int y = idx / AREA;
            int rem = idx - y * AREA;
            int lz = rem / SIZE;
            int lx = rem - lz * SIZE;

            if (lx > 0)         spread(light, blocks, q, idx - 1, l);
            if (lx < SIZE - 1)  spread(light, blocks, q, idx + 1, l);
            if (lz > 0)         spread(light, blocks, q, idx - SIZE, l);
            if (lz < SIZE - 1)  spread(light, blocks, q, idx + SIZE, l);
            if (y > 0)          spread(light, blocks, q, idx - AREA, l);
            if (y < HEIGHT - 1) spread(light, blocks, q, idx + AREA, l);
        }
    }

    /** Pulls one neighbour-chunk border cell's light into this chunk. */
    private static void seedFrom(Chunk c, boolean sky, byte[] light,
                                 LightQueue q,
                                 Chunk nb, int nx, int ny, int nz,
                                 int lx, int y, int lz) {
        if (nb == null) return;
        byte[] nl = sky ? nb.skyLight : nb.blockLight;
        int v = nl[nb.index(nx, ny, nz)] & 0xFF;
        if (v <= 1) return;
        int idx = index(lx, y, lz);
        int atten = Math.max(1, opacity(c.blocks[idx] & 0xFFFF));
        int nv = v - atten;
        if (nv > (light[idx] & 0xFF)) {
            light[idx] = (byte) nv;
            q.push(idx);
        }
    }

    private static void spread(byte[] light, short[] blocks, LightQueue q, int to, int from) {
        int atten = Math.max(1, opacity(blocks[to] & 0xFFFF));
        int nv = from - atten;
        if (nv > (light[to] & 0xFF)) {
            light[to] = (byte) nv;
            q.push(to);
        }
    }

    private static int index(int lx, int y, int lz) {
        return lx + lz * SIZE + y * AREA;
    }

    public static int opacity(int blockId) {
        return Block.by(blockId).lightOpacity;
    }

    // ---- World-space queries (used by entities, mobs and UI) ----------------

    public static int skyLightAt(World w, double x, double y, double z) {
        return lightAt(w, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), true);
    }

    public static int blockLightAt(World w, double x, double y, double z) {
        return lightAt(w, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), false);
    }

    public static int lightAt(World w, int x, int y, int z, boolean sky) {
        if (y < 0) return 0;
        if (y >= HEIGHT) return sky ? 15 : 0;
        int cx = Math.floorDiv(x, SIZE);
        int cz = Math.floorDiv(z, SIZE);
        Chunk c = w.getChunk(cx, cz);
        if (c == null) return sky ? 15 : 0;
        byte v = sky
                ? c.skyLight[c.index(x - cx * SIZE, y, z - cz * SIZE)]
                : c.blockLight[c.index(x - cx * SIZE, y, z - cz * SIZE)];
        return v & 0xFF;
    }
}
