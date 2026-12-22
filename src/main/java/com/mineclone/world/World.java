package com.mineclone.world;

import com.mineclone.Config;
import com.mineclone.entity.Minecart;
import com.mineclone.util.Events;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The voxel world: a map of chunks, block access, flood-fill lighting,
 * ray casting and chunk streaming (async load / unload around the player).
 *
 * Chunk pipeline:
 *   submit -> worker thread (terrain + light + geometry, no GL)
 *           -> completed queue -> main thread (insert + GPU upload)
 * Block edits relight the chunk + 4 neighbours synchronously on the main
 * thread (a few ms) and mark the meshes dirty.
 */
public final class World {
    /** Result of a successful ray cast against a pickable block. */
    public static final class Hit {
        public final int x, y, z;          // hit block
        public final int fx, fy, fz;       // face normal of the hit face
        public final int block;   // W1: widened id

        Hit(int x, int y, int z, int fx, int fy, int fz, int block) {
            this.x = x; this.y = y; this.z = z;
            this.fx = fx; this.fy = fy; this.fz = fz;
            this.block = block;
        }
    }

    private final Map<Long, Chunk> chunks = new java.util.concurrent.ConcurrentHashMap<>();
    private WorldGen gen;

    /** True when chunks arrive from a server instead of the generator (client mode). */
    public volatile boolean networked = false;

    /** Saved block arrays for player-modified chunks (also used for saves).
     *  W1: short[] - one unsigned-short block id per cell. Concurrent map:
     *  the chunk worker thread reads it while the main thread writes. */
    public final Map<Long, short[]> edits = new java.util.concurrent.ConcurrentHashMap<>();

    // ---- Container state (chests + furnaces), keyed by packed position -------

    /** 27-slot storage of every placed chest (packed pos -> slots). */
    public final Map<Long, com.mineclone.inventory.ItemStack[]> chests =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Live smelting state of every placed furnace. */
    public final Map<Long, FurnaceState> furnaces =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Smelting state of one furnace block. */
    public static final class FurnaceState {
        public com.mineclone.inventory.ItemStack input = com.mineclone.inventory.ItemStack.EMPTY;
        public com.mineclone.inventory.ItemStack fuel = com.mineclone.inventory.ItemStack.EMPTY;
        public com.mineclone.inventory.ItemStack output = com.mineclone.inventory.ItemStack.EMPTY;
        public float burnSeconds;       // remaining fuel burn time
        public float burnMax;           // total burn time of the current fuel
        public float cookSeconds;       // progress on the current item
        public boolean burning() { return burnSeconds > 0; }
    }

    public static long packPos(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public com.mineclone.inventory.ItemStack[] chestAt(int x, int y, int z) {
        return chests.computeIfAbsent(packPos(x, y, z),
                k -> freshSlots(27));
    }

    public FurnaceState furnaceAt(int x, int y, int z) {
        return furnaces.computeIfAbsent(packPos(x, y, z), k -> new FurnaceState());
    }

    private static com.mineclone.inventory.ItemStack[] freshSlots(int n) {
        com.mineclone.inventory.ItemStack[] s = new com.mineclone.inventory.ItemStack[n];
        java.util.Arrays.fill(s, com.mineclone.inventory.ItemStack.EMPTY);
        return s;
    }
    private final Set<Long> dirtyMesh  = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Long> dirtyLight = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Chunks edited by the player this instant (block placed/broken).
     *  They are rebuilt synchronously on the main thread ahead of every
     *  queued job, so a placed block appears and a broken block vanishes
     *  in the same frame - even while the worker pool is still busy
     *  streaming generation jobs. */
    private final java.util.ArrayDeque<Long> priorityMesh = new java.util.ArrayDeque<>();

    /** Chunk-generation workers: scale with the CPU, clamped to 3..8
     *  (more workers = faster world loading on big machines; the main
     *  thread keeps a core free for the frame). */
    private static int workerCount() {
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores >= 16) return 8;
        if (cores >= 8) return 7;
        if (cores >= 6) return 6;
        if (cores >= 4) return 4;
        return 3;
    }

    /** Worker threads generate + light + mesh chunks off the main thread
     *  (spec section 1: asynchronous generation, multithreading). Chunk
     *  generation is pure per-chunk CPU work, so the workers are
     *  independent; the main thread applies results via the completed
     *  queue, keeping all GL work on the render thread. */
    private final ExecutorService genPool = Executors.newFixedThreadPool(workerCount(), r -> {
        Thread t = new Thread(r, "chunkgen");
        t.setDaemon(true);
        return t;
    });
    private final ConcurrentLinkedQueue<Chunk> completed = new ConcurrentLinkedQueue<>();
    /** Worker-meshed chunks waiting for their GPU upload on the main thread. */
    private final ConcurrentLinkedQueue<Chunk> meshed = new ConcurrentLinkedQueue<>();
    private final Set<Long> pending = new HashSet<>();   // submitted, not yet applied
    private final Set<Long> requested = new HashSet<>(); // asked from server, not yet arrived

    /** Bumped on every reset: worker results from older epochs are discarded. */
    private volatile long epoch = 0;

    /** Render-time atlas UV lookup (installed by the renderer; tests may leave null-safe usage). */
    private float[][] atlasUVs = null;

    public World(long seed) {
        reset(seed, null);
    }

    /** World type used by the next reset ("default" or "flat"). Kept on the
     *  World so every reset re-creates the right generator. */
    private volatile String worldType = WorldGen.TYPE_DEFAULT;

    /** Sets the generator kind; MUST be called before reset()/load. */
    public void setWorldType(String type) {
        worldType = (type == null || type.isBlank()) ? WorldGen.TYPE_DEFAULT : type;
    }

    /** The generator kind of the current world ("default" or "flat"). */
    public String worldType() {
        return worldType;
    }

    public void reset(long seed, Map<Long, short[]> loadedEdits) {
        epoch++;                     // invalidate every in-flight worker task
        chunks.clear();
        dirtyMesh.clear();
        dirtyLight.clear();
        priorityMesh.clear();
        completed.clear();
        meshed.clear();
        blockMeta.clear();
        observerSeen.clear();
        synchronized (pending) { pending.clear(); }
        synchronized (requested) { requested.clear(); }
        // E6 fix (world creation): the edit map MUST be cleared here. It used
        // to survive resets, so a brand-new world silently inherited every
        // chunk the player edited in the previous world (generateChunk ->
        // editFor returned the old saved chunks wholesale) - "creating a
        // world is broken". Loading a save re-populates it right below.
        edits.clear();
        gen = new WorldGen(seed, worldType);
        if (loadedEdits != null) edits.putAll(loadedEdits);
    }

    public long seed() {
        return gen != null ? gen.seed() : 0L;
    }

    public WorldGen gen() {
        return gen;
    }

    public void setAtlasUVs(float[][] uvs) {
        this.atlasUVs = uvs;
    }

    /** Builds (CPU) the mesh of a chunk after making sure it can look up
     *  atlas tiles. All meshing goes through here. */
    /** Graphics quality switch: AO on/off + full re-mesh. */
    public void setFancy(boolean fancy) {
        if (Chunk.AO_ENABLED == fancy) return;
        Chunk.AO_ENABLED = fancy;
        for (Long k : chunks.keySet()) dirtyMesh.add(k);
    }

    public void buildMesh(Chunk c) {
        c.setAtlasUVs(atlasUVs);
        c.buildGeometry(this);
    }

    public float[] atlasUV(int tile) {
        return atlasUVs != null ? atlasUVs[tile] : new float[] {0, 0, 1, 1};
    }

    // ---- Chunk access -------------------------------------------------------

    public static long key(int cx, int cz) {
        return ((long) (cx & 0xFFFFFFFFL) << 32) | (cz & 0xFFFFFFFFL);
    }

    public Chunk getChunk(int cx, int cz) {
        return chunks.get(key(cx, cz));
    }

    public int loadedCount() {
        return chunks.size();
    }

    /** Chunks waiting for a mesh rebuild (F3 debug overlay). */
    public int dirtyMeshCount() {
        return dirtyMesh.size();
    }

    public int dirtyLightCount() {
        return dirtyLight.size();
    }

    public int pendingCount() {
        synchronized (pending) { return pending.size(); }
    }

    public int requestedCount() {
        synchronized (requested) { return requested.size(); }
    }

    /** Synchronous generation (used by tests and by the self-test path). */
    public Chunk generateChunk(int cx, int cz) {
        long k = key(cx, cz);
        Chunk c = new Chunk(cx, cz);
        short[] saved = editFor(k, cx, cz);
        if (saved != null) {
            c.blocks = saved;
            c.dirtySave = true;
        } else if (gen != null) {
            gen.generate(c);
            ensureChestLoot(c);
        }
        c.recomputeMaxSolidY();
        LightEngine.compute(this, c);
        c.lightDirty = false;
        chunks.put(k, c);
        // Neighbours may now need border faces + light rebuilt.
        onChunkArrived(cx, cz);
        return c;
    }

    /**
     * Returns the stored edit for a chunk, converting legacy saves on the
     * fly: old worlds were 96 blocks high (generator v2). Their player
     * builds live in the bottom 96 layers, which are overlayed onto the
     * freshly generated 356-high terrain so nothing a player built is lost
     * while the world gains its new vertical range.
     */
    private short[] editFor(long k, int cx, int cz) {
        short[] saved = edits.get(k);
        if (saved == null) return null;
        if (saved.length == Chunk.VOL) return saved.clone();
        final int legacyVol = Chunk.SIZE * Chunk.SIZE * 96;
        if (saved.length == legacyVol && gen != null) {
            Chunk fresh = new Chunk(cx, cz);
            gen.generate(fresh);
            ensureChestLoot(fresh);
            System.arraycopy(saved, 0, fresh.blocks, 0, legacyVol);
            return fresh.blocks;
        }
        return null;   // unknown size: regenerate instead of crashing
    }

    /** Marks neighbours so their border faces and cross-border light refresh. */
    private void onChunkArrived(int cx, int cz) {
        markMeshDirty(cx - 1, cz);
        markMeshDirty(cx + 1, cz);
        markMeshDirty(cx, cz - 1);
        markMeshDirty(cx, cz + 1);
        markLightDirty(cx - 1, cz);
        markLightDirty(cx + 1, cz);
        markLightDirty(cx, cz - 1);
        markLightDirty(cx, cz + 1);
    }

    private void markDirty(int cx, int cz) {
        markMeshDirty(cx, cz);
    }

    private void markMeshDirty(int cx, int cz) {
        Chunk c = getChunk(cx, cz);
        if (c != null) {
            c.meshDirty = true;
            dirtyMesh.add(key(cx, cz));
        }
    }

    private void markLightDirty(int cx, int cz) {
        Chunk c = getChunk(cx, cz);
        if (c != null) {
            // Always add to the set, even while a relight of this chunk is
            // in flight: the worker may clear lightDirty at any moment, so
            // the set (not the flag) is the source of truth for a follow-up
            // relight.
            c.lightDirty = true;
            dirtyLight.add(key(cx, cz));
        }
    }

    // ---- Async generation pipeline ------------------------------------------

    /**
     * Submits up to budget missing chunks (nearest first) to the worker
     * thread. Skipped entirely in networked mode (the server sends chunks).
     */
    public boolean submitMissing(int pcx, int pcz, int radius, int budget) {
        if (networked) return false;
        List<int[]> missing = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius + radius) continue;
                int cx = pcx + dx, cz = pcz + dz;
                long k = key(cx, cz);
                if (!chunks.containsKey(k)) {
                    synchronized (pending) {
                        if (!pending.contains(k)) missing.add(new int[] {cx, cz, dx * dx + dz * dz});
                    }
                }
            }
        }
        missing.sort(Comparator.comparingInt(a -> a[2]));
        int submitted = 0;
        for (int[] m : missing) {
            if (submitted >= budget) break;
            long k = key(m[0], m[1]);
            synchronized (pending) { pending.add(k); }
            final int cx = m[0], cz = m[1];
            final long myEpoch = epoch;
            genPool.submit(() -> {
                try {
                    if (myEpoch != epoch) return; // world was reset meanwhile
                    Chunk c = new Chunk(cx, cz);
                    short[] saved = editFor(k, cx, cz);
                    if (saved != null) {
                        c.blocks = saved;
                        c.dirtySave = true;
                    } else if (gen != null) {
                        gen.generate(c);
                        // A1: same chest-loot roll as the synchronous path,
                        // otherwise streamed dungeon/village chests arrive empty.
                        ensureChestLoot(c);
                    }
                    c.recomputeMaxSolidY();
                    LightEngine.compute(this, c);
                    c.lightDirty = false;
                    if (myEpoch != epoch) return; // reset while generating
                    buildMesh(c);
                    c.genEpoch = myEpoch;
                    completed.add(c);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            });
            submitted++;
        }
        return submitted > 0;
    }

    /**
     * Applies up to max worker-finished chunks around the player.
     * Chunks too far away are dropped.
     */
    public int applyCompleted(int pcx, int pcz, int keepRadius, int max) {
        int applied = 0;
        while (applied < max) {
            Chunk c = completed.poll();
            if (c == null) break;
            long k = key(c.cx, c.cz);
            synchronized (pending) { pending.remove(k); }
            if (c.genEpoch != epoch) continue;   // stale chunk from before a reset
            int dx = c.cx - pcx, dz = c.cz - pcz;
            if (dx * dx + dz * dz > keepRadius * keepRadius) continue; // stale, drop
            chunks.put(k, c);
            onChunkArrived(c.cx, c.cz);
            applied++;
        }
        return applied;
    }

    /**
     * Synchronously generates the block data (not meshes) of every chunk in
     * {@code radius} chunks around (pcx,pcz), nearest first. Used by flat
     * worlds whose generation is nearly free, so terrain is ready on frame
     * one instead of trickling in. Must be called on the main thread after
     * reset(); safe no-op for non-flat worlds.
     *
     * State-machine integration: each chunk runs the exact sequence the
     * genPool job runs (generate -> chest loot -> maxSolidY -> flood-fill
     * light) and is then inserted exactly like {@link #applyCompleted} does
     * (chunks.put + onChunkArrived, tagged with the current epoch), so
     * hasPendingGen / applyCompleted / the mesh pipelines see a normal
     * generated chunk. Its FIRST GPU mesh is NOT built here: the chunk is
     * queued through the regular budgeted remesh path (submitRemesh ->
     * meshed -> applyMeshed), keeping all meshing async. Chunks already
     * queued in {@code pending} are skipped - the pool finishes them and
     * applies them through applyCompleted, so work is never duplicated and
     * nothing is double-submitted.
     */
    public void pregenerateAround(int pcx, int pcz, int radius) {
        if (gen == null || !gen.isFlat()) return;
        if (networked) return;   // server sends chunks, same rule as submitMissing
        List<int[]> missing = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                // same circular coverage mask submitMissing/hasPendingGen use
                if (dx * dx + dz * dz > radius * radius + radius) continue;
                int cx = pcx + dx, cz = pcz + dz;
                long k = key(cx, cz);
                if (chunks.containsKey(k)) continue;      // already generated
                synchronized (pending) {
                    if (pending.contains(k)) continue;    // pool job in flight: let it finish
                }
                missing.add(new int[] {cx, cz, dx * dx + dz * dz});
            }
        }
        missing.sort(Comparator.comparingInt(a -> a[2]));  // nearest first
        for (int[] m : missing) {
            int cx = m[0], cz = m[1];
            long k = key(cx, cz);
            if (chunks.containsKey(k)) continue;   // defensive: never double-generate
            Chunk c = new Chunk(cx, cz);
            short[] saved = editFor(k, cx, cz);
            if (saved != null) {
                c.blocks = saved;
                c.dirtySave = true;
            } else {
                gen.generate(c);            // dispatches to generateFlat for flat worlds
                ensureChestLoot(c);
            }
            c.recomputeMaxSolidY();
            LightEngine.compute(this, c);
            c.lightDirty = false;
            c.genEpoch = epoch;             // same tag the async job stamps
            chunks.put(k, c);               // the applyCompleted insertion step
            onChunkArrived(cx, cz);         // neighbours rebuild borders + light
            markMeshDirty(cx, cz);          // first GPU mesh via budgeted remesh path
        }
    }

    /** Client mode: a chunk arrived from the server. */
    public void applyNetworkChunk(int cx, int cz, short[] blocks) {
        long k = key(cx, cz);
        Chunk c = new Chunk(cx, cz);
        c.blocks = blocks;
        c.recomputeMaxSolidY();
        c.lightDirty = false; // reset so markLightDirty() below enqueues it
        synchronized (requested) { requested.remove(k); }
        chunks.put(k, c);
        onChunkArrived(cx, cz);
        // the chunk's own light must be computed on the main thread now
        markLightDirty(cx, cz);
    }

    /** True if a chunk is submitted to the worker or requested from the server. */
    public boolean isInFlight(int cx, int cz) {
        long k = key(cx, cz);
        synchronized (pending)   { if (pending.contains(k)) return true; }
        synchronized (requested) { return requested.contains(k); }
    }

    /** Marks a chunk as "requested from the server, waiting". */
    public void markRequested(int cx, int cz) {
        synchronized (requested) { requested.add(key(cx, cz)); }
    }

    /** Collects chunks that need (re)meshing, nearest first, limited by budget. */
    public List<Chunk> dirtyChunksNearest(int pcx, int pcz, int maxDistChunks, int budget) {
        List<Chunk> out = new ArrayList<>();
        if (dirtyMesh.isEmpty()) return out;
        // Gather all dirty candidates within range, then sort by squared distance.
        List<Chunk> cands = new ArrayList<>();
        for (Long k : dirtyMesh) {
            int cx = (int) (k >> 32);
            int cz = (int) (long) (k & 0xFFFFFFFFL);
            int dx = cx - pcx, dz = cz - pcz;
            if (dx * dx + dz * dz <= maxDistChunks * maxDistChunks) {
                Chunk c = chunks.get(k);
                if (c != null && c.meshDirty) cands.add(c);
            }
        }
        cands.sort(Comparator.comparingInt(a ->
                (a.cx - pcx) * (a.cx - pcx) + (a.cz - pcz) * (a.cz - pcz)));
        for (Chunk c : cands) {
            if (out.size() >= budget) break;
            out.add(c);
            dirtyMesh.remove(key(c.cx, c.cz));
        }
        return out;
    }

    /**
     * Recomputes lighting for up to budget dirty chunks (nearest first).
     * Returns true if any light values changed (=> neighbours need a remesh).
     */
    public boolean processLighting(int pcx, int pcz, int maxDistChunks, int budget) {
        boolean changed = false;
        List<Chunk> cands = new ArrayList<>();
        for (Long k : dirtyLight) {
            int cx = (int) (k >> 32);
            int cz = (int) (long) (k & 0xFFFFFFFFL);
            int dx = cx - pcx, dz = cz - pcz;
            if (dx * dx + dz * dz <= maxDistChunks * maxDistChunks) {
                Chunk c = chunks.get(k);
                if (c != null && c.lightDirty) cands.add(c);
            }
        }
        cands.sort(Comparator.comparingInt(a ->
                (a.cx - pcx) * (a.cx - pcx) + (a.cz - pcz) * (a.cz - pcz)));
        for (Chunk c : cands) {
            if (budget-- <= 0) break;
            LightEngine.compute(this, c);
            dirtyLight.remove(key(c.cx, c.cz));
            changed = true;
            // light changed -> own mesh and border neighbours must rebuild
            c.meshDirty = true;
            dirtyMesh.add(key(c.cx, c.cz));
            markMeshDirty(c.cx - 1, c.cz);
            markMeshDirty(c.cx + 1, c.cz);
            markMeshDirty(c.cx, c.cz - 1);
            markMeshDirty(c.cx, c.cz + 1);
        }
        return changed;
    }

    /** Unloads far chunks; modified ones are kept in the edits map. */
    public List<Chunk> unloadFar(int pcx, int pcz, int maxDistChunks) {
        List<Chunk> gone = new ArrayList<>();
        for (Chunk c : new ArrayList<>(chunks.values())) {
            int dx = c.cx - pcx, dz = c.cz - pcz;
            if (dx * dx + dz * dz > maxDistChunks * maxDistChunks) {
                if (c.dirtySave) {
                    edits.put(key(c.cx, c.cz), c.blocks.clone());
                }
                chunks.remove(key(c.cx, c.cz));
                dirtyMesh.remove(key(c.cx, c.cz));
                dirtyLight.remove(key(c.cx, c.cz));
                gone.add(c);
            }
        }
        return gone;
    }

    // ---- Async relight / remesh (same pool as generation) --------------------
    //
    // The old pipeline computed flood-fill lighting and rebuilt chunk meshes
    // ON the render thread (a few chunks per frame). With 356-high chunks a
    // single relight or remesh costs several milliseconds, so streaming
    // chunks stalled the frame rate. Both jobs are pure CPU work, so they
    // now run on the worker pool; the main thread only submits work and
    // uploads finished meshes to the GPU (applyMeshed).

    /**
     * Submits up to budget relight jobs (nearest first) to the worker pool.
     * Skipped in networked mode (the server hosts the simulation, but the
     * client still needs its own lighting - so this runs in both modes).
     */
    public void submitLighting(int pcx, int pcz, int maxDistChunks, int budget) {
        // nearest first (the set iterates in hash order)
        List<Chunk> cands = new ArrayList<>();
        for (Long k : dirtyLight) {
            Chunk c = chunks.get(k);
            if (c == null || c.lightInFlight) continue;
            int dx = c.cx - pcx, dz = c.cz - pcz;
            if (dx * dx + dz * dz > maxDistChunks * maxDistChunks) continue;
            cands.add(c);
        }
        cands.sort(Comparator.comparingInt(c -> {
            int dx = c.cx - pcx, dz = c.cz - pcz;
            return dx * dx + dz * dz;
        }));
        int submitted = 0;
        for (Chunk c : cands) {
            if (submitted >= budget) break;
            long k = key(c.cx, c.cz);
            dirtyLight.remove(k);
            c.lightInFlight = true;
            final long myEpoch = epoch;
            final Chunk task = c;
            genPool.submit(() -> {
                try {
                    if (myEpoch != epoch) return;
                    LightEngine.compute(this, task);
                    if (myEpoch != epoch) return;
                    // light changed -> own mesh and the 4 border neighbours
                    // must rebuild (the mesh key includes light values)
                    markMeshDirty(task.cx, task.cz);
                    markMeshDirty(task.cx - 1, task.cz);
                    markMeshDirty(task.cx + 1, task.cz);
                    markMeshDirty(task.cx, task.cz - 1);
                    markMeshDirty(task.cx, task.cz + 1);
                } catch (Throwable t) {
                    t.printStackTrace();
                } finally {
                    task.lightInFlight = false;
                }
            });
            submitted++;
        }
    }

    /**
     * Submits up to budget mesh rebuilds (nearest first) to the worker pool.
     * Completed chunks are queued for the main-thread GPU upload.
     *
     * Player-edited chunks (see {@link #priorityMesh}) are rebuilt
     * synchronously on this thread first - one per call keeps the frame
     * hitch bounded - so a placed or broken block is visible immediately
     * instead of waiting behind the streaming backlog in the worker pool.
     */
    public void submitRemesh(int pcx, int pcz, int maxDistChunks, int budget) {
        // 1) instant feedback for player edits (main thread has the GL context)
        int synced = 0;
        Long pk;
        while (synced < 1 && (pk = priorityMesh.poll()) != null) {
            Chunk c = chunks.get(pk);
            if (c == null || c.meshInFlight) continue;
            dirtyMesh.remove(pk);
            c.meshInFlight = true;
            try {
                buildMesh(c);
                uploadConsumer.accept(c);
            } catch (Throwable t) {
                t.printStackTrace();
            } finally {
                c.meshInFlight = false;
            }
            synced++;
        }
        // 2) regular queue, nearest first (the set itself iterates in hash
        //    order, so sort the candidates by distance to the viewer)
        List<Chunk> cands = new ArrayList<>();
        for (Long k : dirtyMesh) {
            Chunk c = chunks.get(k);
            if (c == null || c.meshInFlight) continue;
            int dx = c.cx - pcx, dz = c.cz - pcz;
            if (dx * dx + dz * dz > maxDistChunks * maxDistChunks) continue;
            cands.add(c);
        }
        cands.sort(Comparator.comparingInt(c -> {
            int dx = c.cx - pcx, dz = c.cz - pcz;
            return dx * dx + dz * dz;
        }));
        int submitted = 0;
        for (Chunk c : cands) {
            if (submitted >= budget) break;
            long k = key(c.cx, c.cz);
            dirtyMesh.remove(k);
            c.meshInFlight = true;
            final long myEpoch = epoch;
            final Chunk task = c;
            genPool.submit(() -> {
                try {
                    if (myEpoch != epoch) return;
                    buildMesh(task);
                    if (myEpoch != epoch) return;
                    meshed.add(task);
                } catch (Throwable t) {
                    t.printStackTrace();
                } finally {
                    task.meshInFlight = false;
                }
            });
            submitted++;
        }
    }

    /** Uploads up to max worker-meshed chunks to the GPU (main thread). */
    public int applyMeshed(int max) {
        int applied = 0;
        while (applied < max) {
            Chunk c = meshed.poll();
            if (c == null) break;
            // drop results for chunks that were unloaded or replaced
            // (world reset) while the mesh was being built
            if (chunks.get(key(c.cx, c.cz)) != c) continue;
            applied++;
            uploadConsumer.accept(c);
        }
        return applied;
    }

    /** Installed by the renderer: uploads one chunk mesh to the GPU. */
    private java.util.function.Consumer<Chunk> uploadConsumer = c -> { };
    public void setUploadConsumer(java.util.function.Consumer<Chunk> consumer) {
        this.uploadConsumer = consumer;
    }

    /** Writes pending chunk modifications into the edits map (before saving). */
    public void flushDirtyToEdits() {
        for (Chunk c : chunks.values()) {
            if (c.dirtySave) {
                edits.put(key(c.cx, c.cz), c.blocks.clone());
                c.dirtySave = false;
            }
        }
    }

    public boolean hasPendingGen(int pcx, int pcz, int radius) {
        synchronized (pending) {
            if (!pending.isEmpty()) return true;
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius + radius) continue;
                if (getChunk(pcx + dx, pcz + dz) == null) return true;
            }
        }
        return false;
    }

    // ---- Blocks -------------------------------------------------------------

    /**
     * Fills any newly generated CHEST with deterministic loot (dungeon +
     * village chests). Called once per generated chunk; only chests with no
     * stored contents yet are rolled, so player edits are never overwritten.
     * The y scan is bounded by the chunk's content top (an upper bound of
     * everything the generator wrote) instead of the full 356-high world -
     * chests always sit at or below the terrain surface.
     */
    private void ensureChestLoot(Chunk c) {
        final int yTop = Math.min(Chunk.HEIGHT - 1, c.maxSolidY);
        final int area = Chunk.SIZE * Chunk.SIZE;
        for (int y = 0; y <= yTop; y++) {
            final int base = y * area;
            for (int i = 0; i < area; i++) {
                if (c.blocks[base + i] != Block.CHEST) continue;
                final int lz = i / Chunk.SIZE;
                final int lx = i - lz * Chunk.SIZE;
                int wx = c.worldX + lx, wz = c.worldZ + lz;
                long key = packPos(wx, y, wz);
                if (chests.containsKey(key)) continue;
                chests.put(key, rollChestLoot(seed(), wx, y, wz));
            }
        }
    }

    /** Deterministic dungeon/village chest loot. */
    private static com.mineclone.inventory.ItemStack[] rollChestLoot(long seed, int x, int y, int z) {
        long h = (x * 341873128712L) ^ (y * 132897987541L) ^ (z * 253526721673L) ^ (seed * 9176);
        java.util.Random r = new java.util.Random(h);
        com.mineclone.inventory.ItemStack[] slots =
                new com.mineclone.inventory.ItemStack[27];
        java.util.Arrays.fill(slots, com.mineclone.inventory.ItemStack.EMPTY);
        int stacks = 3 + r.nextInt(4);
        int[] pool = {
                com.mineclone.inventory.Items.IRON_INGOT, com.mineclone.inventory.Items.GOLD_INGOT,
                Block.BREAD, com.mineclone.inventory.Items.STRING, com.mineclone.inventory.Items.BONE,
                com.mineclone.inventory.Items.GUNPOWDER, com.mineclone.inventory.Items.SEEDS,
                Block.APPLE, com.mineclone.inventory.Items.COAL, com.mineclone.inventory.Items.IRON_PICKAXE,
                // 26.2: minecart kit in dungeons (vanilla mineshaft-flavoured loot)
                com.mineclone.inventory.Items.MINECART, Block.RAIL, Block.RAIL_POWERED};
        int[] maxCount = {3, 2, 2, 4, 4, 3, 2, 2, 6, 1, 1, 8, 4};
        int slot = r.nextInt(27);
        for (int i = 0; i < stacks; i++) {
            int pick = r.nextInt(pool.length);
            int n = 1 + r.nextInt(maxCount[pick]);
            slots[slot] = new com.mineclone.inventory.ItemStack(pool[pick], n);
            slot = (slot + 1 + r.nextInt(6)) % 27;
        }
        return slots;
    }

    public int getBlock(int x, int y, int z) {
        if (y < 0) return Block.BEDROCK;
        if (y >= Chunk.HEIGHT) return Block.AIR;
        int cx = Math.floorDiv(x, Chunk.SIZE);
        int cz = Math.floorDiv(z, Chunk.SIZE);
        Chunk c = getChunk(cx, cz);
        if (c == null) return Block.STONE; // ungenerated space treated as solid
        return c.get(x - cx * Chunk.SIZE, y, z - cz * Chunk.SIZE);
    }

    public boolean setBlock(int x, int y, int z, int id) {
        if (y < 0 || y >= Chunk.HEIGHT) return false;
        int cx = Math.floorDiv(x, Chunk.SIZE);
        int cz = Math.floorDiv(z, Chunk.SIZE);
        Chunk c = getChunk(cx, cz);
        if (c == null) return false;
        int lx = x - cx * Chunk.SIZE;
        int lz = z - cz * Chunk.SIZE;
        int old = c.get(lx, y, lz);
        if (old == id) return false;
        // Bedrock is unbreakable in every game mode, including Creative
        // (spec section 1) - the engine itself refuses the change.
        if (old == Block.BEDROCK && id != Block.BEDROCK) return false;
        c.set(lx, y, lz, id);
        c.meshDirty = true;
        c.dirtySave = true;
        dirtyMesh.add(key(cx, cz));
        priorityMesh.add(key(cx, cz));   // instant same-frame feedback
        // Lighting: this chunk + touched neighbours must be recomputed.
        markLightDirty(cx, cz);
        if (lx == 0)          { markDirty(cx - 1, cz); markLightDirty(cx - 1, cz); priorityMesh.add(key(cx - 1, cz)); }
        if (lx == Chunk.SIZE - 1) { markDirty(cx + 1, cz); markLightDirty(cx + 1, cz); priorityMesh.add(key(cx + 1, cz)); }
        if (lz == 0)          { markDirty(cx, cz - 1); markLightDirty(cx, cz - 1); priorityMesh.add(key(cx, cz - 1)); }
        if (lz == Chunk.SIZE - 1) { markDirty(cx, cz + 1); markLightDirty(cx, cz + 1); priorityMesh.add(key(cx, cz + 1)); }
        // Scheduled-tick neighbours: gravity blocks, water flow, support
        // checks for plants / wire / levers.
        onNeighborsChanged(x, y, z);
        // Redstone network containing the edited block must be recomputed.
        if (Block.isRedstone(old) || Block.isRedstone(id)) {
            recomputeRedstone(x, y, z);
        }
        // R3 integration hook (note/command block redstone triggers): power
        // RISES play the note / run the stored command. Runs AFTER the redstone
        // recompute so isPoweredHere reads fresh state. One line by design.
        com.mineclone.world.MusicBlocks.onNeighborChange(this, x, y, z);
        // Domain events (file 03 section 8) - fired for every caller so UI,
        // audio and achievement systems stay decoupled from gameplay code.
        com.mineclone.world.Block evBlock =
                Block.by(id == Block.AIR ? old : id);
        Events.fire(id == Block.AIR ? Events.Type.BLOCK_BROKEN : Events.Type.BLOCK_PLACED,
                evBlock != null ? evBlock.name : "unknown");
        return true;
    }

    /** Schedules follow-up checks for a block and its 6 neighbours. */
    private void onNeighborsChanged(int x, int y, int z) {
        com.mineclone.world.WorldSystems.onNeighborChanged(this, x, y, z);
        scheduleCheck(x, y, z);
        scheduleCheck(x, y + 1, z);
        scheduleCheck(x, y - 1, z);
        scheduleCheck(x + 1, y, z);
        scheduleCheck(x - 1, y, z);
        scheduleCheck(x, y, z + 1);
        scheduleCheck(x, y, z - 1);
    }

    /** One neighbour check: fluids get a rate-limited fluid tick, redstone
     *  devices a device-rule tick, others a plain rule tick. */
    private void scheduleCheck(int x, int y, int z) {
        int b = getBlock(x, y, z);
        if (Block.isFluid(b)) {
            scheduleFluid(x, y, z);
        } else {
            scheduleTick(x, y, z, 0);
        }
    }

    /**
     * Schedules an OBSERVER update check for every observer adjacent to
     * (x, y, z). Called from both setBlock (player edits) and setBlockDirect
     * (engine-driven moves: pistons, wire swaps, fluid conversions), because
     * vanilla observers detect ANY block state change in their watched cell -
     * including the ones the redstone solver itself causes.
     */
    private void notifyObserversAround(int x, int y, int z) {
        for (int[] d : FACE_DIRS) {
            int nx = x + d[0], ny = y + d[1], nz = z + d[2];
            int nb = getBlock(nx, ny, nz);
            if (nb == Block.OBSERVER) {
                scheduleTick(nx, ny, nz, 0, OBSERVER_PULSE_TICKS);
            }
        }
    }

    /** Schedules a fluid update for one fluid block at its kind's rate. */
    private void scheduleFluid(int x, int y, int z) {
        int b = getBlock(x, y, z);
        if (!Block.isFluid(b)) return;
        int delay = Block.isLava(b) ? Config.LAVA_TICK_DELAY : Config.WATER_TICK_DELAY;
        scheduleTick(x, y, z, 0, delay);
    }

    /** Schedules fluid re-evaluation for a block and its 6 neighbours. */
    private void scheduleFluidAround(int x, int y, int z) {
        scheduleFluid(x, y, z);
        scheduleFluid(x, y + 1, z);
        scheduleFluid(x, y - 1, z);
        scheduleFluid(x + 1, y, z);
        scheduleFluid(x - 1, y, z);
        scheduleFluid(x, y, z + 1);
        scheduleFluid(x, y, z - 1);
    }

    private static final int[][] HORIZONTAL_DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    // ---- Oriented-block metadata (26.2 redstone 2.0) --------------------------
    //  The chunk arrays hold ONE byte per block and the block-id space is
    //  saturated, so there is no per-block nibble for facing/delay/mode the
    //  way doors encode their panel edge in the id. Pistons, repeaters,
    //  observers and comparators therefore keep their orientation here in a
    //  World-level map keyed by the packed position. SESSION-ONLY by design:
    //  SaveManager's world.meta schema is owned elsewhere, so meta is not
    //  persisted; on reload the facing is re-inferred from placement context
    //  (solid block behind / floor below), which reproduces the vanilla
    //  "faces away from the player" result for virtually every build.
    //
    //  Byte layout: bits 0-2 facing (0=N/-Z, 1=S/+Z, 2=W/-X, 3=E/+X,
    //  4=UP, 5=DOWN), bits 3-4 repeater delay 0-3 (1-4 redstone ticks),
    //  bit 5 comparator subtract mode.
    private final HashMap<Long, Byte> blockMeta = new HashMap<>();
    /** Last block id each observer saw in its watched cell (pulse trigger). */
    private final HashMap<Long, Integer> observerSeen = new HashMap<>();

    /** Facing ids. */
    public static final int FACE_N = 0, FACE_S = 1, FACE_W = 2, FACE_E = 3,
            FACE_UP = 4, FACE_DOWN = 5;
    /** Facing deltas indexed by facing id: {dx, dy, dz}. */
    private static final int[][] FACE_DIRS = {
            {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}
    };

    private int metaAt(int x, int y, int z) {
        Byte m = blockMeta.get(posKey(x, y, z));
        return m == null ? 0 : (m & 0xFF);
    }

    private void setMeta(int x, int y, int z, int meta) {
        blockMeta.put(posKey(x, y, z), (byte) meta);
    }

    /** The facing of an oriented block, inferring + caching it on first use
     *  (placement goes through Game.java's generic setBlock, so the face the
     *  player clicked is reconstructed from context: a solid block behind
     *  means the device faces away from it; a floor below means up). */
    public int facingAt(int x, int y, int z) {
        long k = posKey(x, y, z);
        Byte m = blockMeta.get(k);
        if (m != null) return (m & 0xFF) & 0x07;
        int face = inferFacing(x, y, z, getBlock(x, y, z));
        setMeta(x, y, z, face | (metaAt(x, y, z) & ~0x07));
        return face;
    }

    /** Placement-context facing inference (see {@link #facingAt}). */
    private int inferFacing(int x, int y, int z, int id) {
        // a solid block against one of the four sides = the back face
        for (int f = 0; f < 4; f++) {
            int[] d = FACE_DIRS[f];
            if (isSolid(x - d[0], y, z - d[2])) return f;
        }
        if (id == Block.PISTON || id == Block.STICKY_PISTON) {
            // placed on the floor / ceiling: push away from it
            if (isSolid(x, y - 1, z)) return FACE_UP;
            if (isSolid(x, y + 1, z)) return FACE_DOWN;
            return FACE_UP;
        }
        // flat devices (repeater/comparator/observer) lie on the ground:
        // a wire they were laid along points out the back
        for (int f = 0; f < 4; f++) {
            int[] d = FACE_DIRS[f];
            int nb = getBlock(x - d[0], y, z - d[2]);
            if (nb == Block.WIRE_OFF || nb == Block.WIRE_ON) return f;
        }
        return FACE_N;
    }

    /** 1-4 redstone-tick delay of a repeater (stored - 1). */
    public int repeaterDelay(int x, int y, int z) {
        return ((metaAt(x, y, z) >> 3) & 0x03);
    }

    /** True when a comparator is in subtract mode. */
    public boolean comparatorSubtract(int x, int y, int z) {
        return (metaAt(x, y, z) & 0x20) != 0;
    }

    /** Contract: right-click cycling on a repeater - 1 -> 2 -> 3 -> 4 -> 1
     *  redstone ticks of signal delay. Re-evaluates the repeater. */
    public boolean cycleRepeater(int x, int y, int z) {
        int id = getBlock(x, y, z);
        if (id != Block.REPEATER && id != Block.REPEATER_ON) return false;
        int delay = (repeaterDelay(x, y, z) + 1) & 0x03;
        setMeta(x, y, z, (metaAt(x, y, z) & ~0x18) | (delay << 3));
        scheduleTick(x, y, z, 0, 1);      // re-run the repeater rule
        return true;
    }

    /** Contract: right-click cycling on a comparator - toggles between
     *  compare mode (back >= max(sides) ? back : 0) and subtract mode
     *  (back - max(sides)). Re-evaluates the comparator. */
    public boolean cycleComparator(int x, int y, int z) {
        int id = getBlock(x, y, z);
        if (id != Block.COMPARATOR && id != Block.COMPARATOR_ON) return false;
        setMeta(x, y, z, metaAt(x, y, z) ^ 0x20);
        scheduleTick(x, y, z, 0, 1);      // re-run the comparator rule
        return true;
    }

    // ---- Power queries (26.2) -------------------------------------------------

    /** True when a Minecart is riding the rail cell at (x, y, z). */
    public boolean hasCartAt(int x, int y, int z) {
        List<Minecart> live = Minecart.LIVE;
        synchronized (live) {
            for (Minecart c : live) {
                if (c.dead) continue;
                if ((int) Math.floor(c.x) == x && (int) Math.floor(c.z) == z
                        && Math.abs(c.y - 0.06 - y) < 1.0) return true;
            }
        }
        return false;
    }

    /**
     * True when the cell RECEIVES power from any neighbour: an active wire,
     * lever, a repeater/observer/comparator output pointing into it, or a
     * detector rail with a cart on it. Powers pistons, powered rails,
     * repeater inputs, comparator inputs and lamps.
     */
    public boolean isPoweredHere(int x, int y, int z) {
        for (int[] d : FACE_DIRS) {
            int nx = x + d[0], ny = y + d[1], nz = z + d[2];
            if (sourceLevelInto(nx, ny, nz, x, y, z) > 0) return true;
        }
        return false;
    }

    /**
     * Signal strength 0-15 arriving at one cell (for comparator math):
     * wires carry their network level, direct sources are 15, comparators
     * forward their output strength.
     */
    public int signalLevelAt(int x, int y, int z) {
        int b = getBlock(x, y, z);
        if (b == Block.WIRE_ON) return wireLevelAt(x, y, z);
        if (b == Block.WIRE_OFF || b == Block.AIR) return 0;
        if (b == Block.LEVER_ON) return 15;
        if (b == Block.RAIL_DETECTOR && hasCartAt(x, y, z)) return 15;
        if (b == Block.REPEATER_ON || b == Block.OBSERVER_ON) {
            // direction-agnostic read (the strongest useful approximation)
            return 15;
        }
        if (b == Block.COMPARATOR_ON) return comparatorOutputAt(x, y, z);
        return 0;
    }

    /** Guard depth for comparator -> comparator reads. */
    private int comparatorDepth = 0;

    /**
     * Strength one SOURCE cell delivers INTO one TARGET cell. Directional
     * sources (repeater/observer/comparator) only count when their output
     * faces the target; wires/levers/detector rails are omni-directional.
     */
    private int sourceLevelInto(int sx, int sy, int sz, int tx, int ty, int tz) {
        int b = getBlock(sx, sy, sz);
        if (b == Block.WIRE_ON) return wireLevelAt(sx, sy, sz);
        if (b == Block.LEVER_ON) return 15;
        if (b == Block.RAIL_DETECTOR && hasCartAt(sx, sy, sz)) return 15;
        if (b == Block.REPEATER_ON || b == Block.OBSERVER_ON) {
            int[] f = FACE_DIRS[facingAt(sx, sy, sz)];
            return (sx + f[0] == tx && sy + f[1] == ty && sz + f[2] == tz) ? 15 : 0;
        }
        if (b == Block.COMPARATOR_ON) {
            int[] f = FACE_DIRS[facingAt(sx, sy, sz)];
            boolean into = sx + f[0] == tx && sy + f[1] == ty && sz + f[2] == tz;
            return into ? comparatorOutputAt(sx, sy, sz) : 0;
        }
        return 0;
    }

    /** Output strength 0-15 of a comparator block (recomputed live; a
     *  COMPARATOR (off) always reads 0). */
    public int comparatorOutputAt(int x, int y, int z) {
        int id = getBlock(x, y, z);
        if (id != Block.COMPARATOR_ON) return 0;
        if (comparatorDepth > 4) return 0;               // cycle guard
        int[] f = FACE_DIRS[facingAt(x, y, z)];
        int bx = x - f[0], by = y - f[1], bz = z - f[2]; // back cell
        int back = containerSignalAt(bx, by, bz);
        if (back < 0) {                                  // not a container
            back = sourceLevelInto(bx, by, bz, x, y, z);
        }
        // the two side cells (perpendicular to the facing)
        int[] s1 = FACE_DIRS[(facingAt(x, y, z) + 2) % 4];
        int[] s2 = FACE_DIRS[(facingAt(x, y, z) + 3) % 4];
        int side = Math.max(sourceLevelInto(x + s1[0], y, z + s1[2], x, y, z),
                sourceLevelInto(x + s2[0], y, z + s2[2], x, y, z));
        comparatorDepth++;
        int out;
        if (comparatorSubtract(x, y, z)) {
            out = Math.max(0, back - side);
        } else {
            out = back >= side ? back : 0;
        }
        comparatorDepth--;
        return out;
    }

    /**
     * Vanilla comparator container reading: a chest or furnace BEHIND the
     * comparator produces a fill-level signal 0-15 (1 + fill*14, like the
     * classic container-strength table). Returns -1 when the cell is not a
     * readable container.
     */
    public int containerSignalAt(int x, int y, int z) {
        int b = getBlock(x, y, z);
        if (b == Block.CHEST) {
            com.mineclone.inventory.ItemStack[] slots = chestAt(x, y, z);
            int full = 0;
            for (com.mineclone.inventory.ItemStack s : slots) {
                if (!s.isEmpty()) full++;
            }
            return full == 0 ? 0 : 1 + (full * 14) / slots.length;
        }
        if (b == Block.FURNACE || b == Block.FURNACE_LIT) {
            FurnaceState fs = furnaceAt(x, y, z);
            int full = (fs.input.isEmpty() ? 0 : 1) + (fs.fuel.isEmpty() ? 0 : 1)
                    + (fs.output.isEmpty() ? 0 : 1);
            return full == 0 ? 0 : 1 + (full * 14) / 3;
        }
        return -1;
    }

    /**
     * Redstone wire strength at one WIRE_ON cell: bounded BFS to the nearest
     * source, losing 1 per step (vanilla 15-decay). Used by comparators whose
     * inputs sit outside the recomputed network.
     */
    public int wireLevelAt(int sx, int sy, int sz) {
        if (getBlock(sx, sy, sz) != Block.WIRE_ON) return 0;
        HashMap<Long, Integer> dist = new HashMap<>();
        ArrayDeque<long[]> q = new ArrayDeque<>();
        long start = posKey(sx, sy, sz);
        dist.put(start, 0);
        q.add(new long[] {sx, sy, sz, 0});
        int best = 0;
        while (!q.isEmpty()) {
            long[] p = q.poll();
            int steps = (int) p[3];
            if (steps > 15) continue;
            int x = (int) p[0], y = (int) p[1], z = (int) p[2];
            if (wireCellHasSource(x, y, z)) {
                int lv = 15 - steps;
                if (lv > best) best = lv;
            }
            if (dist.size() >= 96) continue;              // bounded
            for (int[] d : FACE_DIRS) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                if (getBlock(nx, ny, nz) != Block.WIRE_ON) continue;
                long k = posKey(nx, ny, nz);
                if (dist.containsKey(k)) continue;
                dist.put(k, steps + 1);
                q.add(new long[] {nx, ny, nz, steps + 1});
            }
        }
        return best;
    }

    /** True when one of the 6 neighbours of a wire cell injects power. */
    private boolean wireCellHasSource(int x, int y, int z) {
        for (int[] d : FACE_DIRS) {
            int nx = x + d[0], ny = y + d[1], nz = z + d[2];
            int nb = getBlock(nx, ny, nz);
            if (nb == Block.LEVER_ON) return true;
            if (nb == Block.RAIL_DETECTOR && hasCartAt(nx, ny, nz)) return true;
            if (nb == Block.REPEATER_ON || nb == Block.OBSERVER_ON
                    || nb == Block.COMPARATOR_ON) {
                int[] f = FACE_DIRS[facingAt(nx, ny, nz)];
                if (nx + f[0] == x && ny + f[1] == y && nz + f[2] == z) return true;
            }
        }
        return false;
    }

    public boolean isSolid(int x, int y, int z) {
        return Block.by(getBlock(x, y, z)).solid;
    }

    /**
     * The exact collision box of one block cell (absolute coordinates), or
     * null when nothing collides here. Partial boxes (slabs, beds, closed
     * doors) keep the classic feel; full-cell lookups use isSolid().
     */
    public float[] collisionBox(int x, int y, int z) {
        return Block.collisionBox(getBlock(x, y, z), x, y, z);
    }

    // ---- Scheduled block ticks (fluids, falling blocks, redstone support) ----
    //  A rule-based local update system (file 02 section 7 / file 03 section
    //  7): block changes enqueue scheduled ticks; each tick applies a small
    //  rule and may enqueue follow-ups. The queue is deduplicated per
    //  position and hard-capped, so cascades can never run away.
    //  Fluid updates are EVENT-DRIVEN (spec section 6): they are only ever
    //  scheduled by block changes, never polled per-frame, and each fluid
    //  kind updates at its own rate (water every 15 sim ticks, lava every
    //  90) via a due-time priority queue.

    private static final int MAX_TICK_QUEUE = 8192;
    private static final int MAX_TICKS_PER_CALL = 256;

    /** Simulation tick counter, advanced once per processTicks() call. */
    private long tickCounter = 0;

    private static final class BlockTick {
        final int x, y, z;
        int data;
        long due;
        BlockTick(int x, int y, int z, int data, long due) { this.x = x; this.y = y; this.z = z; this.data = data; this.due = due; }
    }

    /** Due-time ordered queue: water ticks early, lava ticks late. */
    private final java.util.PriorityQueue<BlockTick> tickQueue = new java.util.PriorityQueue<>(
            java.util.Comparator.comparingLong(t -> t.due));
    /** Dedup map: one live tick per position (earliest due wins). */
    private final Map<Long, BlockTick> tickQueued = new HashMap<>();

    /** Position key for tick deduplication (same packing as chunk keys). */
    private static long posKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public int tickQueueSize() {
        return tickQueue.size();
    }

    /** Public tick scheduling (tests, future mods); internal paths use scheduleTick. */
    public void scheduleTickPublic(int x, int y, int z, int data) {
        scheduleTick(x, y, z, data);
    }

    private void scheduleTick(int x, int y, int z, int data) {
        scheduleTick(x, y, z, data, 0);
    }

    private void scheduleTick(int x, int y, int z, int data, int delay) {
        long k = posKey(x, y, z);
        long due = tickCounter + Math.max(0, delay);
        BlockTick existing = tickQueued.get(k);
        if (existing != null) {
            // refresh an already-queued tick: the earlier due and the larger
            // data win, so a stale rule check can never swallow a fresh flow
            if (due < existing.due) existing.due = due;
            if (data > existing.data) existing.data = data;
            return;
        }
        if (tickQueue.size() >= MAX_TICK_QUEUE) return; // safety cap
        BlockTick t = new BlockTick(x, y, z, data, due);
        tickQueued.put(k, t);
        tickQueue.add(t);
    }

    /** TEMP PROFILING (removed before ship). */
    public static boolean PROF = false;
    public static long PROF_SNOW_NANOS, PROF_TICK_NANOS;
    public static int PROF_TICKS_APPLIED, PROF_SETBLOCKS, PROF_SNOW_CALLS, PROF_SNOW_PROCEED;
    public static void profResetWorld() {
        PROF_SNOW_NANOS = PROF_TICK_NANOS = 0;
        PROF_TICKS_APPLIED = PROF_SETBLOCKS = PROF_SNOW_CALLS = PROF_SNOW_PROCEED = 0;
    }

    /** Runs up to {@code maxTicks} scheduled ticks whose due time has come. */
    public void processTicks(int maxTicks) {
        long _t0 = PROF ? System.nanoTime() : 0;
        tickCounter++;
        com.mineclone.world.WorldSystems.onTick(this);
        sampleSnowAccumulation();
        if (PROF) PROF_SNOW_NANOS += System.nanoTime() - _t0;
        long _t1 = PROF ? System.nanoTime() : 0;
        int n = 0;
        while (!tickQueue.isEmpty() && n < maxTicks) {
            BlockTick t = tickQueue.peek();
            if (t.due > tickCounter) break;   // next update is still in the future
            tickQueue.poll();
            long k = posKey(t.x, t.y, t.z);
            if (tickQueued.get(k) != t) continue;   // stale duplicate entry
            tickQueued.remove(k);
            applyTick(t);
            n++;
        }
        if (PROF) { PROF_TICK_NANOS += System.nanoTime() - _t1; PROF_TICKS_APPLIED += n; }
    }

    // ---- Weather-driven snow accumulation (26.2 worldgen gap) ------------------
    //  While it SNOWS (Weather is RAIN/THUNDER), random surface columns in
    //  cold biomes slowly get a SNOW cover on their grass/dirt tops; in clear
    //  weather the cover melts back at a quarter of that rate, so long storms
    //  never blanket a world permanently. A few random samples per second -
    //  never a full-chunk sweep. This runs in the WORLD (not WorldGen) on
    //  purpose: generation is a pure function of position + seed, and the
    //  weather state is live session data.

    /** Biomes that accumulate snow cover while it snows. */
    private static boolean isSnowBiome(WorldGen.Biome b) {
        return b == WorldGen.Biome.TAIGA || b == WorldGen.Biome.SNOWY_PLAINS
                || b == WorldGen.Biome.MOUNTAINS;
    }

    /** One cheap random-surface sample per processTicks call (~60 Hz): ~2-3
     *  real cover changes per second during a storm. */
    /** Cached chunk snapshot for the random-surface sampler. The old code
     *  copied the whole chunk map into a fresh ArrayList on every weather
     *  sample; the snapshot is rebuilt lazily only when the chunk count
     *  changes (streaming keeps the count moving, but far less often than
     *  once per tick) and is otherwise read-only. */
    private Chunk[] chunkSampleCache = new Chunk[0];
    private int chunkSampleStamp = -1;

    private Chunk[] chunkSample() {
        int n = chunks.size();
        if (n != chunkSampleStamp) {
            chunkSampleCache = chunks.values().toArray(new Chunk[0]);
            chunkSampleStamp = n;
        }
        return chunkSampleCache;
    }

    private void sampleSnowAccumulation() {
        if (PROF) PROF_SNOW_CALLS++;
        Weather wx = Weather.active;
        // only while a live game loop is driving the weather - stale static
        // handles (tests, old worlds) must never alter terrain
        if (wx == null || !wx.activelyDriven() || gen == null || gen.isFlat()
                || chunks.isEmpty()) return;
        boolean snowing = wx.raining();
        if (!snowing && tickCounter % 4 != 0) return;   // melt at quarter rate
        // ThreadLocalRandom instead of the shared Math.random singleton:
        // same uniform roll, no global CAS on the hot sim-tick path
        if (java.util.concurrent.ThreadLocalRandom.current().nextDouble()
                > (snowing ? 0.04 : 0.01)) return;
        if (PROF) PROF_SNOW_PROCEED++;
        // random loaded chunk + column (from the cached snapshot)
        Chunk[] snap = chunkSample();
        int n = snap.length;
        if (n == 0) return;
        java.util.concurrent.ThreadLocalRandom rnd =
                java.util.concurrent.ThreadLocalRandom.current();
        Chunk c = snap[rnd.nextInt(n)];
        int lx = rnd.nextInt(Chunk.SIZE);
        int lz = rnd.nextInt(Chunk.SIZE);
        int x = c.worldX + lx, z = c.worldZ + lz;
        if (!isSnowBiome(gen.biomeAt(x, z))) return;
        // scan down for the column's surface block
        int top = Math.min(Chunk.HEIGHT - 2, c.maxSolidY + 1);
        for (int y = top; y >= 0; y--) {
            int b = c.get(lx, y, lz);
            if (b == Block.AIR) continue;
            int above = c.get(lx, y + 1, lz);
            if (snowing) {
                // cover grass-family tops that still show daylight
                if ((b == Block.GRASS || b == Block.DIRT || b == Block.PODZOL
                        || b == Block.MYCELIUM) && above == Block.AIR) {
                    setBlock(x, y + 1, z, Block.SNOW);
                }
            } else if (b == Block.SNOW && above == Block.AIR) {
                // clear-weather melt of the cover itself
                setBlock(x, y, z, Block.AIR);
            }
            break;   // only the surface cell matters
        }
    }

    /** Applies the rule for one scheduled tick. */
    private void applyTick(BlockTick t) {
        int id = getBlock(t.x, t.y, t.z);
        // 26.2 device rules first (they own their block ids)
        switch (id) {
            case Block.PISTON, Block.STICKY_PISTON -> { applyPiston(t, id); return; }
            case Block.REPEATER, Block.REPEATER_ON -> { applyRepeater(t, id); return; }
            case Block.COMPARATOR, Block.COMPARATOR_ON -> { applyComparator(t, id); return; }
            case Block.OBSERVER -> { applyObserverCheck(t); return; }
            case Block.OBSERVER_ON -> { applyObserverPulseEnd(t); return; }
            default -> { }
        }
        // network-refresh flag: rerun the solver rooted at this cell (used to
        // propagate device state changes across wire-network boundaries)
        if (t.data == DATA_RECOMPUTE) {
            recomputeRedstone(t.x, t.y, t.z);
            return;
        }
        if (Block.isFluid(id)) {
            applyFluidTick(t, id);
            return;
        }
        if (Block.isWheatCrop(id)) {
            applyCropTick(t, id);
            return;
        }
        if (Block.isDoor(id) && Block.isDoorLower(id)
                && !isSolid(t.x, t.y - 1, t.z)) {
            // a door with no floor under it falls apart (both halves)
            setBlock(t.x, t.y + 1, t.z, Block.AIR);
            setBlock(t.x, t.y, t.z, Block.AIR);
            return;
        }
        switch (id) {
            case Block.SAND, Block.GRAVEL -> applyFalling(t, id);
            case Block.WIRE_OFF, Block.WIRE_ON, Block.LEVER_OFF, Block.LEVER_ON -> {
                // support must be solid, otherwise the block pops off
                if (!isSolid(t.x, t.y - 1, t.z)) {
                    setBlock(t.x, t.y, t.z, Block.AIR);
                }
            }
            case Block.FLOWER, Block.TALL_GRASS, Block.CACTUS -> {
                if (!isSolid(t.x, t.y - 1, t.z)) {
                    setBlock(t.x, t.y, t.z, Block.AIR);
                }
            }
            case Block.LADDER -> {
                // ladders cling to any adjacent wall or the floor below
                boolean wall = isSolid(t.x + 1, t.y, t.z) || isSolid(t.x - 1, t.y, t.z)
                        || isSolid(t.x, t.y, t.z + 1) || isSolid(t.x, t.y, t.z - 1);
                if (!wall && !isSolid(t.x, t.y - 1, t.z)) {
                    setBlock(t.x, t.y, t.z, Block.AIR);
                }
            }
            default -> { }
        }
    }

    // ---- 26.2 device rules ----------------------------------------------------

    /**
     * Piston engine. Powered -> extend: push the line of blocks in front up
     * to 12 cells and place PISTON_HEAD; unpowered -> retract: remove the
     * head (a sticky piston pulls the single block behind the head back into
     * the gap). Failures (unpushable block, line too long) fail silently
     * like vanilla's sticky response. Every block move goes through
     * setBlockDirect, so moved wires keep their state and observers next to
     * the moved cells get their update checks.
     */
    private void applyPiston(BlockTick t, int id) {
        boolean sticky = id == Block.STICKY_PISTON;
        int[] f = FACE_DIRS[facingAt(t.x, t.y, t.z)];
        int fx = t.x + f[0], fy = t.y + f[1], fz = t.z + f[2];   // head cell
        boolean powered = isPoweredHere(t.x, t.y, t.z);
        int front = getBlock(fx, fy, fz);

        if (powered && front != Block.PISTON_HEAD) {
            // ---- extension -----------------------------------------------------
            if (front == Block.AIR || Block.isFluid(front)
                    || (Block.by(front).replaceable && !Block.by(front).solid)) {
                // extension into air/fluid/replaceable: no push, just the head
                // (a fluid cell is destroyed by the head, like vanilla)
                setBlockDirect(fx, fy, fz, Block.PISTON_HEAD);
                afterPistonMove(t.x, t.y, t.z, fx, fy, fz);
                return;
            }
            // collect the pushable line
            int len = 0;
            int cx = fx, cy = fy, cz = fz;
            while (len < 13) {
                int b = getBlock(cx, cy, cz);
                if (b == Block.AIR || (Block.by(b).replaceable && !Block.by(b).solid)) break;
                if (Block.isPistonImmovable(b) || Block.isDoor(b) || Block.isBedPart(b)) return;   // fail silently
                cx += f[0]; cy += f[1]; cz += f[2];
                len++;
            }
            if (len > 12) return;                                // too heavy: fail
            // move farthest first so nothing is overwritten
            for (int i = len; i >= 1; i--) {
                int sx = fx + f[0] * (i - 1), sy = fy + f[1] * (i - 1), sz = fz + f[2] * (i - 1);
                setBlockDirect(sx + f[0], sy + f[1], sz + f[2], getBlock(sx, sy, sz));
            }
            setBlockDirect(fx, fy, fz, Block.PISTON_HEAD);
            afterPistonMove(t.x, t.y, t.z, fx, fy, fz);
        } else if (!powered && front == Block.PISTON_HEAD) {
            // ---- retraction ----------------------------------------------------
            setBlockDirect(fx, fy, fz, Block.AIR);
            if (sticky) {
                // pull the single block that sits in front of the old head
                int px = fx + f[0], py = fy + f[1], pz = fz + f[2];
                int pull = getBlock(px, py, pz);
                if (pull != Block.AIR && !Block.isFluid(pull)
                        && !Block.isPistonImmovable(pull)
                        && !Block.isDoor(pull) && !Block.isBedPart(pull)) {
                    setBlockDirect(fx, fy, fz, pull);
                    setBlockDirect(px, py, pz, Block.AIR);
                    scheduleTick(px, py, pz, DATA_RECOMPUTE, 1);
                }
            }
            afterPistonMove(t.x, t.y, t.z, fx, fy, fz);
        }
    }

    /** After a piston moved blocks: refresh both wire networks that touch
     *  the moved region (front/head cell + the piston itself), re-check
     *  floating supports and let fluids react. */
    private void afterPistonMove(int px, int py, int pz, int hx, int hy, int hz) {
        scheduleTick(hx, hy, hz, DATA_RECOMPUTE, 1);
        scheduleTick(px, py, pz, DATA_RECOMPUTE, 1);
        // support checks for anything that ended up floating (pushed wire,
        // plants) - data-0 rule ticks; fluids react through scheduleFluidAround
        scheduleTick(hx + 1, hy, hz, 0, 1);
        scheduleTick(hx - 1, hy, hz, 0, 1);
        scheduleTick(hx, hy + 1, hz, 0, 1);
        scheduleTick(hx, hy - 1, hz, 0, 1);
        scheduleTick(hx, hy, hz + 1, 0, 1);
        scheduleTick(hx, hy, hz - 1, 0, 1);
        scheduleFluidAround(hx, hy, hz);
    }

    /**
     * Repeater rule: one-way signal - input arrives at the BACK face, strong
     * 15 leaves from the FRONT after the configured 1-4 redstone-tick delay
     * (applied on both the rising and falling edge, like vanilla).
     */
    private void applyRepeater(BlockTick t, int id) {
        int[] bc = backCell(new int[] {t.x, t.y, t.z});
        boolean input = isPoweredHere(bc[0], bc[1], bc[2]);
        if (id == Block.REPEATER && input) {
            setBlockDirect(t.x, t.y, t.z, Block.REPEATER_ON);
            refreshAroundDevice(t.x, t.y, t.z);
        } else if (id == Block.REPEATER_ON && !input) {
            setBlockDirect(t.x, t.y, t.z, Block.REPEATER);
            refreshAroundDevice(t.x, t.y, t.z);
        }
    }

    /**
     * Comparator rule: reads its back input (a container's fill signal when
     * a chest/furnace sits behind, otherwise wire/source strength) and the
     * two side inputs; compare mode outputs back when back >= max(sides),
     * subtract mode outputs back - max(sides).
     */
    private void applyComparator(BlockTick t, int id) {
        int out = comparatorOutputAt(t.x, t.y, t.z);
        int want = out > 0 ? Block.COMPARATOR_ON : Block.COMPARATOR;
        if (id != want) {
            setBlockDirect(t.x, t.y, t.z, want);
            refreshAroundDevice(t.x, t.y, t.z);
        }
    }

    /**
     * Observer rule: the watched cell is BEHIND the observer. If its block
     * changed since the last check, fire a short strong pulse (OBSERVER_ON
     * for ~2 game ticks). The first check after placement only records the
     * baseline, so observers never pulse on their own placement.
     */
    private void applyObserverCheck(BlockTick t) {
        int[] f = FACE_DIRS[facingAt(t.x, t.y, t.z)];
        int wx = t.x - f[0], wy = t.y - f[1], wz = t.z - f[2];
        long wk = posKey(wx, wy, wz);
        int seen = observerSeen.getOrDefault(wk, getBlock(wx, wy, wz));
        int cur = getBlock(wx, wy, wz);
        observerSeen.put(wk, cur);
        if (cur != seen && cur != Block.PISTON_HEAD) {
            setBlockDirect(t.x, t.y, t.z, Block.OBSERVER_ON);
            refreshAroundDevice(t.x, t.y, t.z);
        }
    }

    /** Ends an observer pulse (and clears the power it fed forward). */
    private void applyObserverPulseEnd(BlockTick t) {
        if (getBlock(t.x, t.y, t.z) != Block.OBSERVER_ON) return;
        setBlockDirect(t.x, t.y, t.z, Block.OBSERVER);
        refreshAroundDevice(t.x, t.y, t.z);
    }

    /** After a device swapped its ON/OFF state: refresh the wire networks on
     *  both sides next tick (scheduled, so no solver recursion). */
    private void refreshAroundDevice(int x, int y, int z) {
        scheduleTick(x, y, z, DATA_RECOMPUTE, 1);
        for (int[] d : FACE_DIRS) {
            scheduleTick(x + d[0], y + d[1], z + d[2], DATA_RECOMPUTE, 1);
        }
    }

    /** Wheat growth: each stage takes 18-30 s; mature crops stop growing. */
    private void applyCropTick(BlockTick t, int id) {
        int stage = Block.cropStage(id);
        if (getBlock(t.x, t.y - 1, t.z) != Block.FARMLAND) {
            setBlock(t.x, t.y, t.z, Block.AIR);      // support removed
            return;
        }
        if (stage < 3) {
            setBlock(t.x, t.y, t.z, Block.cropAtStage(stage + 1));
            scheduleTick(t.x, t.y, t.z, 0, 1080 + java.util.concurrent.ThreadLocalRandom
                    .current().nextInt(720));            // 18-30 s per stage
        }
    }

    /** Starts (or restarts) the growth clock of a freshly planted crop. */
    public void startCropGrowth(int x, int y, int z) {
        scheduleTick(x, y, z, 0, 1080 + java.util.concurrent.ThreadLocalRandom
                .current().nextInt(720));
    }

    /** Gravity for sand/gravel: fall one cell per tick (file 02 section 7).
     *  Sand sinks through water (the water is displaced); it rests on lava. */
    private void applyFalling(BlockTick t, int id) {
        int below = getBlock(t.x, t.y - 1, t.z);
        if (below == Block.AIR || Block.isWater(below)
                || Block.by(below).replaceable && !Block.by(below).solid) {
            // setBlockDirect: cascading rules schedule their own follow-ups,
            // they must not re-trigger the generic neighbour checks
            setBlockDirect(t.x, t.y - 1, t.z, id);
            setBlockDirect(t.x, t.y, t.z, Block.isWater(below) ? Block.WATER : Block.AIR);
            scheduleTick(t.x, t.y - 1, t.z, 0);          // keep falling
            scheduleTick(t.x, t.y + 1, t.z, 0);          // stack above falls too
            scheduleFluidAround(t.x, t.y, t.z);          // displaced fluid reacts
        }
    }

    // ---- Fluid simulation (spec sections 4 + 5) --------------------------------
    //  Level-based cellular fluid like the classic game: sources (level 0)
    //  never move, flowing levels 1..7 carry a spread distance, level 8 is a
    //  falling column. Every update is event-driven: block changes schedule
    //  their neighbours, each fluid runs at its own tick rate, and flowing
    //  blocks re-evaluate their feed every tick so removing a source makes
    //  the stream retract naturally.

    private static final int[][] ALL_DIRS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    /** One fluid update. {@code id} is the (still current) fluid block. */
    private void applyFluidTick(BlockTick t, int id) {
        final int x = t.x, y = t.y, z = t.z;
        final int src = Block.fluidSource(id);
        final boolean lava = Block.isLava(id);
        final int level = Block.fluidLevel(id);

        // ---- 1) cross-fluid interaction (classic rules) -----------------------
        //  lava source + water  -> obsidian at the lava cell
        //  flowing lava + water -> cobblestone at the lava cell
        //  flowing lava above a water column -> STONE at the water cell
        //  (vanilla: lava flowing on top of water bakes the water into stone)
        if (lava) {
            int below0 = getBlock(x, y - 1, z);
            if (level > 0 && Block.isWater(below0)) {
                setBlockDirect(x, y - 1, z, Block.STONE);
                scheduleFluidAround(x, y - 1, z);
                return;
            }
            for (int[] d : ALL_DIRS) {
                int nb = getBlock(x + d[0], y + d[1], z + d[2]);
                if (Block.isWater(nb)) {
                    int repl = level == 0 ? Block.OBSIDIAN : Block.COBBLE;
                    setBlockDirect(x, y, z, repl);
                    scheduleFluidAround(x, y, z);
                    return;
                }
            }
        }

        // ---- 2) feed check: flowing blocks need a supply ----------------------
        //  expected level: falling column when fluid sits above, otherwise
        //  the smallest horizontal neighbour level + 1; with no feed at all
        //  the block dries out. Sources never decay.
        if (level > 0) {
            int above = getBlock(x, y + 1, z);
            int expected;
            if (Block.sameFluid(id, above)) {
                expected = 8;   // fed by a column above: keep filling the block
            } else {
                int min = Integer.MAX_VALUE;
                for (int[] d : HORIZONTAL_DIRS) {
                    int nb = getBlock(x + d[0], y, z + d[1]);
                    if (Block.sameFluid(id, nb)) {
                        int lv = Block.fluidLevel(nb);
                        if (lv < min) min = lv;
                    }
                }
                expected = min == Integer.MAX_VALUE ? 99 : min + 1;
                if (expected > 7) expected = 99;
            }
            // USER RULE: water AND lava share the same spread reach - lava
            // columns/levels climb to 7 exactly like water (its slower tick
            // rate is what keeps the feel different, not the range).
            if (expected != level) {
                setBlockDirect(x, y, z,
                        expected <= 8 ? Block.fluidAt(src, expected) : Block.AIR);
                scheduleFluidAround(x, y, z);
                return;
            }
        }

        // ---- 3) spread ---------------------------------------------------------
        int below = getBlock(x, y - 1, z);
        boolean belowOpen = below == Block.AIR
                || (Block.by(below).replaceable && !Block.by(below).solid && !Block.isFluid(below));

        if (belowOpen) {
            // water flowing onto the opposite fluid converts it first
            if (!lava && Block.isLava(below)) {
                int repl = Block.fluidLevel(below) == 0 ? Block.OBSIDIAN : Block.COBBLE;
                setBlockDirect(x, y - 1, z, repl);
                scheduleFluidAround(x, y - 1, z);
                return;
            }
            setBlockDirect(x, y - 1, z, Block.fluidAt(src, 8));  // falling column
            scheduleFluid(x, y - 1, z);
            return;   // fall first, spread on the next update (classic)
        }

        int spread = (level == 8) ? 1 : level + 1;   // a landing waterfall
                // spreads like classic run-off (level 1); sources spread 1, too
        int maxSpread = 7;                           // USER RULE: same 7-block
                // reach for water AND lava (cross-fluid conversions untouched)
        if (spread <= maxSpread) {
            for (int[] d : HORIZONTAL_DIRS) {
                int nx = x + d[0], nz = z + d[1];
                int nb = getBlock(nx, y, nz);
                if (!lava && Block.isLava(nb)) {
                    // water flowing into lava converts it (classic)
                    int repl = Block.fluidLevel(nb) == 0 ? Block.OBSIDIAN : Block.COBBLE;
                    setBlockDirect(nx, y, nz, repl);
                    scheduleFluidAround(nx, y, nz);
                    continue;
                }
                if (nb == Block.AIR
                        || (Block.by(nb).replaceable && !Block.by(nb).solid && !Block.isFluid(nb))) {
                    setBlockDirect(nx, y, nz, Block.fluidAt(src, spread));
                    scheduleFluid(nx, y, nz);
                } else if (Block.sameFluid(id, nb)
                        && Block.fluidLevel(nb) != 8
                        && Block.fluidLevel(nb) > spread) {
                    // found a better path: tighten the neighbour's level
                    setBlockDirect(nx, y, nz, Block.fluidAt(src, spread));
                    scheduleFluid(nx, y, nz);
                }
            }
        }

        // ---- 4) infinite water sources (classic two-source rule) -------------
        if (!lava && level > 0) {
            int sources = 0;
            for (int[] d : HORIZONTAL_DIRS) {
                if (getBlock(x + d[0], y, z + d[1]) == Block.WATER) sources++;
            }
            if (sources >= 2) {
                setBlockDirect(x, y, z, Block.WATER);   // becomes a source
                scheduleFluidAround(x, y, z);
            }
        }
    }

    // ---- Redstone (file 03 section 7, extended by 26.2 "redstone 2.0") --------
    //  Signal strength 15 from an enabled source, decreasing by 1 per wire
    //  step (BFS multi-source). Lamps, pistons, repeaters, observers and
    //  comparators are evaluated as one-way LEAVES of the wire network (they
    //  do not conduct). The whole network around the edited block is
    //  recomputed in ONE pass, so there are no cascading scheduled updates
    //  and no infinite feedback loops; the network size is capped as a second
    //  guard. Device STATE changes (repeater on/off, piston extend) are applied
    //  through the scheduled-tick pipeline with their vanilla delays, and a
    //  device that bridges two wire networks (repeater/comparator) refreshes
    //  the far side via a DATA_RECOMPUTE tick - recursion-free.
    //
    //  26.2 additions:
    //   - PISTON/STICKY_PISTON: powered -> extend (push up to 12 blocks,
    //     PISTON_HEAD at the front); unpowered -> retract (sticky pulls one
    //     block back). Facing lives in the blockMeta map.
    //   - REPEATER: one-way gate, input at the back, strong 15 out of the
    //     front after a 1-4 redstone-tick delay (cycleRepeater).
    //   - OBSERVER: pulses strong 15 for ~2 game ticks when the watched
    //     (back) cell changes; fires from the neighbour-update path.
    //   - COMPARATOR: compare/subtract of back vs. side strengths, container
    //     fill reading behind (cycleComparator toggles subtract mode).
    //   - RAIL_DETECTOR: source 15 while a Minecart rides it; RAIL_POWERED
    //     reads isPoweredHere for the boost/brake in Minecart.java.

    private static final int REDSTONE_NETWORK_CAP = 1024;

    /** Scheduled-tick action flag: re-run the redstone solver at the cell. */
    private static final int DATA_RECOMPUTE = 1;

    /** One device tick delay in SIM ticks: 0.1 s = one redstone tick. */
    private static final int REDSTONE_TICK = 6;
    /** Piston extension lead time (vanilla ~2 redstone ticks; tuned shorter
     *  for snappier feel at this game's 60 Hz sim rate). */
    private static final int PISTON_EXTEND_DELAY = REDSTONE_TICK;
    private static final int PISTON_RETRACT_DELAY = 4;
    /** Observer pulse length in game ticks (vanilla ~2gt on, 1gt off). */
    private static final int OBSERVER_PULSE_TICKS = 2;
    /** Comparator state swap delay (vanilla 1 redstone tick). */
    private static final int COMPARATOR_DELAY = REDSTONE_TICK;

    /** Recomputes the wire network containing (x, y, z) plus adjacent lamps
     *  and devices. */
    public void recomputeRedstone(int ox, int oy, int oz) {
        // 1) collect the connected wire network + bordering levers/lamps and
        //    the 26.2 devices (pistons/repeaters/observers/comparators/
        //    detector rails) - devices are leaves, they never conduct.
        Set<Long> wires = new HashSet<>();
        Set<Long> levers = new HashSet<>();
        Set<Long> lamps = new HashSet<>();
        Set<Long> devices = new HashSet<>();
        ArrayDeque<long[]> q = new ArrayDeque<>();
        q.add(new long[] {ox, oy, oz});
        HashSet<Long> visited = new HashSet<>();
        visited.add(posKey(ox, oy, oz));
        while (!q.isEmpty() && wires.size() + levers.size() < REDSTONE_NETWORK_CAP) {
            long[] p = q.poll();
            int b = getBlock((int) p[0], (int) p[1], (int) p[2]);
            if (b == Block.WIRE_OFF || b == Block.WIRE_ON) wires.add(posKey((int) p[0], (int) p[1], (int) p[2]));
            if (b == Block.LEVER_ON) levers.add(posKey((int) p[0], (int) p[1], (int) p[2]));
            if (b == Block.LAMP_OFF || b == Block.LAMP_ON) lamps.add(posKey((int) p[0], (int) p[1], (int) p[2]));
            if (b == Block.PISTON || b == Block.STICKY_PISTON
                    || b == Block.REPEATER || b == Block.REPEATER_ON
                    || b == Block.OBSERVER || b == Block.OBSERVER_ON
                    || b == Block.COMPARATOR || b == Block.COMPARATOR_ON
                    || b == Block.RAIL_DETECTOR) {
                devices.add(posKey((int) p[0], (int) p[1], (int) p[2]));
            }
            if (b != Block.WIRE_OFF && b != Block.WIRE_ON) {
                // only wires expand the search (everything else is a leaf)
                if (b != Block.LEVER_OFF && b != Block.LEVER_ON
                        && b != Block.LAMP_OFF && b != Block.LAMP_ON
                        && b != Block.PISTON && b != Block.STICKY_PISTON
                        && b != Block.REPEATER && b != Block.REPEATER_ON
                        && b != Block.OBSERVER && b != Block.OBSERVER_ON
                        && b != Block.COMPARATOR && b != Block.COMPARATOR_ON
                        && b != Block.RAIL_DETECTOR
                        && !(p[0] == ox && p[1] == oy && p[2] == oz)) {
                    continue;
                }
            }
            for (int[] d : FACE_DIRS) {
                int nx = (int) p[0] + d[0], ny = (int) p[1] + d[1], nz = (int) p[2] + d[2];
                long k = posKey(nx, ny, nz);
                if (visited.contains(k)) continue;
                int nb = getBlock(nx, ny, nz);
                if (Block.isRedstone(nb)) {
                    visited.add(k);
                    q.add(new long[] {nx, ny, nz});
                }
            }
        }

        // 2) multi-source BFS: sources inject 15 into adjacent wires
        Map<Long, Integer> power = new HashMap<>();
        ArrayDeque<long[]> pq = new ArrayDeque<>();
        for (long lk : levers) {
            seedWirePower(lk, 15, wires, power, pq);
        }
        for (long dk : devices) {
            int[] dp = unpackPos(dk);
            int db = getBlock(dp[0], dp[1], dp[2]);
            if (db == Block.RAIL_DETECTOR && hasCartAt(dp[0], dp[1], dp[2])) {
                seedWirePower(dk, 15, wires, power, pq);
            } else if (db == Block.REPEATER_ON || db == Block.OBSERVER_ON
                    || db == Block.COMPARATOR_ON) {
                int out = db == Block.COMPARATOR_ON
                        ? comparatorOutputAt(dp[0], dp[1], dp[2]) : 15;
                if (out > 0) seedWirePower(dk, out, wires, power, pq);
            }
        }
        while (!pq.isEmpty()) {
            long[] p = pq.poll();
            int lv = (int) p[3];
            if (lv <= 1) continue;
            for (int[] d : FACE_DIRS) {
                long nk = posKey((int) p[0] + d[0], (int) p[1] + d[1], (int) p[2] + d[2]);
                if (!wires.contains(nk)) continue;
                if (power.getOrDefault(nk, 0) >= lv - 1) continue;
                power.put(nk, lv - 1);
                pq.add(new long[] {(int) p[0] + d[0], (int) p[1] + d[1],
                        (int) p[2] + d[2], lv - 1});
            }
        }

        // 3) apply wire states
        for (long wk : wires) {
            int[] wp = unpackPos(wk);
            int cur = getBlock(wp[0], wp[1], wp[2]);
            int want = power.getOrDefault(wk, 0) > 0 ? Block.WIRE_ON : Block.WIRE_OFF;
            if (cur != want) setBlockDirect(wp[0], wp[1], wp[2], want);
        }
        // 4) lamps: powered by any adjacent source (wire with power, lever,
        //    repeater/observer/comparator output, detector rail with cart)
        for (long lk : lamps) {
            int[] lp = unpackPos(lk);
            boolean on = isPoweredHere(lp[0], lp[1], lp[2]);
            int cur = getBlock(lp[0], lp[1], lp[2]);
            int want = on ? Block.LAMP_ON : Block.LAMP_OFF;
            if (cur != want) setBlockDirect(lp[0], lp[1], lp[2], want);
        }
        // 5) devices: schedule their vanilla-delayed state transitions. All
        //    of them are re-evaluated from live block state in applyTick, so
        //    a stale schedule is always harmless.
        for (long dk : devices) {
            int[] dp = unpackPos(dk);
            int db = getBlock(dp[0], dp[1], dp[2]);
            switch (db) {
                case Block.PISTON, Block.STICKY_PISTON -> {
                    boolean powered = isPoweredHere(dp[0], dp[1], dp[2]);
                    int[] f = FACE_DIRS[facingAt(dp[0], dp[1], dp[2])];
                    boolean extended = getBlock(dp[0] + f[0], dp[1] + f[1],
                            dp[2] + f[2]) == Block.PISTON_HEAD;
                    if (powered && !extended) {
                        scheduleTick(dp[0], dp[1], dp[2], 0, PISTON_EXTEND_DELAY);
                    } else if (!powered && extended) {
                        scheduleTick(dp[0], dp[1], dp[2], 0, PISTON_RETRACT_DELAY);
                    }
                }
                case Block.REPEATER -> {
                    int[] bc = backCell(dp);
                    if (isPoweredHere(bc[0], bc[1], bc[2])) {
                        scheduleTick(dp[0], dp[1], dp[2], 0,
                                (repeaterDelay(dp[0], dp[1], dp[2]) + 1) * REDSTONE_TICK);
                    }
                }
                case Block.REPEATER_ON -> {
                    int[] bc = backCell(dp);
                    if (!isPoweredHere(bc[0], bc[1], bc[2])) {
                        scheduleTick(dp[0], dp[1], dp[2], 0,
                                (repeaterDelay(dp[0], dp[1], dp[2]) + 1) * REDSTONE_TICK);
                    }
                }
                case Block.COMPARATOR, Block.COMPARATOR_ON -> {
                    scheduleTick(dp[0], dp[1], dp[2], 0, COMPARATOR_DELAY);
                }
                case Block.OBSERVER_ON -> {
                    // make sure the pulse always ends even if its tick was
                    // swallowed by a restart of the network
                    scheduleTick(dp[0], dp[1], dp[2], 0, OBSERVER_PULSE_TICKS);
                }
                default -> { }
            }
        }
    }

    /** Injects a source level into the wires adjacent to the source cell. */
    private void seedWirePower(long srcKey, int level, Set<Long> wires,
                               Map<Long, Integer> power, ArrayDeque<long[]> pq) {
        int[] sp = unpackPos(srcKey);
        for (int[] d : FACE_DIRS) {
            long nk = posKey(sp[0] + d[0], sp[1] + d[1], sp[2] + d[2]);
            if (wires.contains(nk) && power.getOrDefault(nk, 0) < level) {
                power.put(nk, level);
                pq.add(new long[] {sp[0] + d[0], sp[1] + d[1], sp[2] + d[2], level});
            }
        }
    }

    /** The cell behind an oriented device (its input face). */
    private int[] backCell(int[] p) {
        int[] f = FACE_DIRS[facingAt(p[0], p[1], p[2])];
        return new int[] {p[0] - f[0], p[1] - f[1], p[2] - f[2]};
    }

    private static int[] unpackPos(long k) {
        int x = (int) (k >> 38);
        int z = (int) (k << 26 >> 38);   // sign-extend back
        int y = (int) (k << 52 >> 52);
        return new int[] {x, y, z};
    }

    /** Sets a block without re-triggering neighbour scheduling (used inside
     *  redstone recomputation to avoid update storms). Meshes/light still
     *  refresh. */
    private void setBlockDirect(int x, int y, int z, int id) {
        int cx = Math.floorDiv(x, Chunk.SIZE);
        int cz = Math.floorDiv(z, Chunk.SIZE);
        Chunk c = getChunk(cx, cz);
        if (c == null) return;
        int old = c.get(x - cx * Chunk.SIZE, y, z - cz * Chunk.SIZE);
        if (old == id) return;
        if (old == Block.BEDROCK && id != Block.BEDROCK) return;  // protected
        c.set(x - cx * Chunk.SIZE, y, z - cz * Chunk.SIZE, id);
        c.meshDirty = true;
        c.dirtySave = true;
        dirtyMesh.add(key(cx, cz));
        markLightDirty(cx, cz);
        int lx = x - cx * Chunk.SIZE, lz = z - cz * Chunk.SIZE;
        if (lx == 0)          { markDirty(cx - 1, cz); markLightDirty(cx - 1, cz); }
        if (lx == Chunk.SIZE - 1) { markDirty(cx + 1, cz); markLightDirty(cx + 1, cz); }
        if (lz == 0)          { markDirty(cx, cz - 1); markLightDirty(cx, cz - 1); }
        if (lz == Chunk.SIZE - 1) { markDirty(cx, cz + 1); markLightDirty(cx, cz + 1); }
        // 26.2: engine-driven block moves still count as neighbour updates for
        // OBSERVERS (vanilla observers detect piston moves, wire state swaps,
        // fluid conversions...). The redstone solver itself is NOT re-run
        // here (see the note below) - device rules own their own refreshes.
        notifyObserversAround(x, y, z);
    }

    /** Toggles a lever on/off and refreshes its redstone network. */
    public boolean toggleLever(int x, int y, int z) {
        int cur = getBlock(x, y, z);
        if (cur != Block.LEVER_OFF && cur != Block.LEVER_ON) return false;
        int next = cur == Block.LEVER_OFF ? Block.LEVER_ON : Block.LEVER_OFF;
        setBlockDirect(x, y, z, next);              // no recursive recompute yet
        recomputeRedstone(x, y, z);                  // one clean recomputation
        return true;
    }

    // ---- Light queries ------------------------------------------------------

    public int skyLightAt(int x, int y, int z) {
        return LightEngine.lightAt(this, x, y, z, true);
    }

    public int blockLightAt(int x, int y, int z) {
        return LightEngine.lightAt(this, x, y, z, false);
    }

    /** Effective light 0..15 for gameplay (mob spawning, entity brightness). */
    public int lightLevel(int x, int y, int z, float skyBrightness) {
        int sky = (int) (skyLightAt(x, y, z) * skyBrightness);
        return Math.max(sky, blockLightAt(x, y, z));
    }

    // ---- Ray casting (Amanatides & Woo voxel traversal) ---------------------

    public Hit raycast(double ox, double oy, double oz, double dx, double dy, double dz, double maxDist) {
        int x = (int) Math.floor(ox);
        int y = (int) Math.floor(oy);
        int z = (int) Math.floor(oz);

        int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;

        double tDeltaX = stepX != 0 ? Math.abs(1.0 / dx) : Double.MAX_VALUE;
        double tDeltaY = stepY != 0 ? Math.abs(1.0 / dy) : Double.MAX_VALUE;
        double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / dz) : Double.MAX_VALUE;

        double tMaxX = stepX != 0 ? ((stepX > 0 ? (x + 1 - ox) : (ox - x)) * tDeltaX) : Double.MAX_VALUE;
        double tMaxY = stepY != 0 ? ((stepY > 0 ? (y + 1 - oy) : (oy - y)) * tDeltaY) : Double.MAX_VALUE;
        double tMaxZ = stepZ != 0 ? ((stepZ > 0 ? (z + 1 - oz) : (oz - z)) * tDeltaZ) : Double.MAX_VALUE;

        int fx = 0, fy = 0, fz = 0;
        double t = 0;
        while (t <= maxDist) {
            int b = getBlock(x, y, z);
            if (Block.by(b).pickable) {
                return new Hit(x, y, z, fx, fy, fz, b);
            }
            if (tMaxX < tMaxY && tMaxX < tMaxZ) {
                x += stepX; t = tMaxX; tMaxX += tDeltaX; fx = -stepX; fy = 0; fz = 0;
            } else if (tMaxY < tMaxZ) {
                y += stepY; t = tMaxY; tMaxY += tDeltaY; fx = 0; fy = -stepY; fz = 0;
            } else {
                z += stepZ; t = tMaxZ; tMaxZ += tDeltaZ; fx = 0; fy = 0; fz = -stepZ;
            }
        }
        return null;
    }

    /** Finds a dry spawn column near the origin by scanning outward. */
    public double[] findSpawn() {
        // Flat worlds are one perfectly level slab whose grass top is
        // heightAt()'s FLAT_SURFACE (4): spawn straight on it at the origin
        // instead of running the sea-level dry-land scan below - a y=4 slab
        // can never pass that scan's band, which used to drop the player
        // from max(SEA_LEVEL+2)+1 and let them fall onto the surface.
        if (gen != null && gen.isFlat()) {
            return new double[] {0.5, gen.heightAt(0, 0) + 1.0, 0.5};
        }
        int bestX = 0, bestZ = 0, bestH = Integer.MIN_VALUE;
        int fbX = -1, fbZ = -1, fbH = -1;          // first dry column, unvalidated
        int validated = 0;                          // cap on chunk-gen validations
        for (int i = 0; i < 3000; i++) {
            int x = (i * 7) % 4000 - 2000;      // pseudo-spiral over a 4km band
            int z = (i * 13) % 2000 - 1000;
            int h = gen.heightAt(x, z);
            if (h > bestH) { bestH = h; bestX = x; bestZ = z; }
            if (h > Config.SEA_LEVEL + 2 && h < Config.SEA_LEVEL + 30) {
                if (validated < 25) {
                    validated++;
                    if (spawnColumnSafe(x, z, h)) {
                        return new double[] {x + 0.5, h + 1.0, z + 0.5};
                    }
                    if (fbX < 0) { fbX = x; fbZ = z; fbH = h; }
                    continue;
                }
                return new double[] {x + 0.5, h + 1.0, z + 0.5};
            }
        }
        // nothing dry found: drop on the highest scanned column anyway
        if (fbX >= 0) return new double[] {fbX + 0.5, fbH + 1.0, fbZ + 0.5};
        return new double[] {bestX + 0.5, Math.max(bestH, Config.SEA_LEVEL + 2) + 1.0, bestZ + 0.5};
    }

    /** F3 fix: heightAt can suggest a column whose surface was carved open by
     *  a cave entrance (player spawns mid-air over a shaft and falls in) or a
     *  tree trunk (player suffocates in wood). Validate against the real
     *  generated blocks before committing. */
    private boolean spawnColumnSafe(int x, int z, int h) {
        if (gen.isEntranceColumn(x, z)) return false;   // cheap pure-field check
        int cx = Math.floorDiv(x, Chunk.SIZE), cz = Math.floorDiv(z, Chunk.SIZE);
        Chunk c = new Chunk(cx, cz);
        gen.generate(c);
        int lx = x - cx * Chunk.SIZE, lz = z - cz * Chunk.SIZE;
        if (h + 2 >= Chunk.HEIGHT) return false;
        int below = c.blocks[Chunk.index(lx, h, lz)] & 0xFFFF;
        int feet  = c.blocks[Chunk.index(lx, h + 1, lz)] & 0xFFFF;
        int head  = c.blocks[Chunk.index(lx, h + 2, lz)] & 0xFFFF;
        boolean solidGround = below != Block.AIR && below != Block.WATER;
        return solidGround && feet == Block.AIR && head == Block.AIR;
    }
}
