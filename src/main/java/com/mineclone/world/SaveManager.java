package com.mineclone.world;

import com.mineclone.Config;
import com.mineclone.entity.Mob;
import com.mineclone.inventory.Inventory;
import com.mineclone.inventory.Items;
import com.mineclone.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * World persistence.
 *
 * Format v3 (region-based, spec section 8):
 * <pre>
 *   saves/world/
 *     world.meta          seed, generator version, time of day (text)
 *     player/player.dat   position, yaw/pitch, hp, inventory (gzip)
 *     mobs.dat            saved mobs (gzip)
 *     region/r.RX.RZ.vxr  edited chunks grouped 32x32 per region file,
 *                         each record CRC32-checked and gzip compressed
 * </pre>
 *
 * Only player-MODIFIED chunks are stored; unmodified terrain regenerates
 * deterministically from the seed. Region writes are atomic (temp file +
 * move), so a crash never destroys the previous valid copy.
 *
 * Legacy single-file saves (v1/v2 {@code saves/world.dat}) are still
 * readable; the first v3 save after loading one makes the migration.
 */
public final class SaveManager {
    public static final int FORMAT_VERSION = 3;
    /** Bump when WorldGen output changes; stored in world.meta (spec section 4).
     *  v3 = 356-block world, 14-biome climate generator, level-based fluids.
     *  F3: bumped 5 -> 6 (patchAt hash-channel fix; v5 worlds generated
     *  mycelium ground with no trees, so their terrain differs from v6). */
    /** Terrain generator version; bumped to 7 for the E6 cave/sea-level rework
     *  (winding entrances, region-free tunnels, uniform water level). Older
     *  saves still load, with an "old save" warning on unexplored borders. */
    public static final int GENERATOR_VERSION = 7;

    private static final int MAGIC   = 0x4D43574C; // "MCWL" (legacy file format)
    private static final int LEGACY_VERSION = 2;
    /** Marks the v3 player.dat extension block (mode / hunger / weather). */
    private static final int EXT_MARKER = 0x4D435854; // "MCXT"
    /** Marks the 2025 extension block (armor, XP, durability, id remap). */
    private static final int EXT2_MARKER = 0x4D435832; // "MCX2"

    private SaveManager() {}

    /** A mob snapshot for the save file. */
    public record MobSave(byte type, double x, double y, double z, float yaw, int hp) {}

    public static final class SaveData {
        public long seed;
        public double dayTime;
        public double px, py, pz;
        public float yaw, pitch;
        public boolean flying;
        public int selectedSlot;
        public int hp = Config.PLAYER_MAX_HP;
        // v3 extension (written after a marker so old saves load cleanly)
        public boolean creative = false;
        public int hunger = Config.PLAYER_MAX_HP;
        public float saturation = 5f;
        public byte weather = 0;            // Weather.State ordinal
        public double weatherTimer = 60.0;
        // 2025 extension
        public ItemStack[] armor = new ItemStack[4];   // helmet/chest/legs/boots
        public int level = 0;
        public int xp = 0;
        public int xpToNext = 10;
        public String worldName = "";
        public String difficulty = "Normal";
        /** F3: terrain generator that wrote this save (0 = unknown/legacy save).
         *  Loading a save from an older generator shows an unexplored-border
         *  mismatch toast, since edited chunks sit next to regenerated ones. */
        public int generatorVersion = 0;
        public final ItemStack[] inventory = new ItemStack[36];
        public final List<MobSave> mobs = new ArrayList<>();
        public final Map<Long, byte[]> edits = new HashMap<>();
        public final Map<Long, ItemStack[]> chests = new HashMap<>();
        public final Map<Long, FurnaceSave> furnaces = new HashMap<>();
    }

    /** Saved furnace state (container blocks). */
    public static final class FurnaceSave {
        public ItemStack input, fuel, output;
        public float burnSeconds, burnMax, cookSeconds;
    }

    // ---- Paths ----------------------------------------------------------------

    /** Test hook: when non-null, all v3 save paths resolve under this dir
     *  instead of the real {@code saves/world} directory. */
    public static Path testDirOverride = null;

    public static Path worldDir() {
        return testDirOverride != null ? testDirOverride : Path.of(Config.SAVE_DIR, "world");
    }

    public static Path metaPath() {
        return worldDir().resolve("world.meta");
    }

    public static Path playerPath() {
        return worldDir().resolve("player").resolve("player.dat");
    }

    public static Path mobsPath() {
        return worldDir().resolve("mobs.dat");
    }

    public static Path regionDir() {
        return worldDir().resolve("region");
    }

    public static Path legacySavePath() {
        return Path.of(Config.SAVE_DIR, Config.SAVE_FILE);
    }

    @Deprecated
    public static Path savePath() {
        return legacySavePath();
    }

    public static boolean saveExists() {
        return Files.exists(metaPath()) || Files.exists(legacySavePath());
    }

    // ---- Saving ----------------------------------------------------------------

    public static void save(Path unusedPath, World world, PlayerStateLike player,
                            double dayTime) throws IOException {
        world.flushDirtyToEdits();
        Files.createDirectories(regionDir());
        Files.createDirectories(playerPath().getParent());

        // world.meta (plain text, human-inspectable)
        StringBuilder meta = new StringBuilder();
        meta.append("#").append(" AtlasCraft world metadata\n");
        meta.append("format=").append(FORMAT_VERSION).append('\n');
        meta.append("seed=").append(world.seed()).append('\n');
        meta.append("generator=").append(GENERATOR_VERSION).append('\n');
        meta.append("dayTime=").append(dayTime).append('\n');
        meta.append("name=").append(player.worldName()).append('\n');
        meta.append("difficulty=").append(player.difficulty()).append('\n');
        Path metaTmp = metaPath().resolveSibling("world.meta.tmp");
        Files.writeString(metaTmp, meta.toString());
        Files.move(metaTmp, metaPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);

        // player.dat
        try (DataOutputStream out = new DataOutputStream(
                new GZIPOutputStream(Files.newOutputStream(playerTmp())))) {
            out.writeLong(world.seed());
            out.writeDouble(dayTime);
            out.writeDouble(player.x());
            out.writeDouble(player.y());
            out.writeDouble(player.z());
            out.writeFloat((float) player.yaw());
            out.writeFloat((float) player.pitch());
            out.writeBoolean(player.flying());
            out.writeInt(player.selectedSlot());
            out.writeInt(player.hp());
            ItemStack[] inv = player.inventory();
            out.writeInt(inv.length);
            for (ItemStack s : inv) {
                if (s == null || s.isEmpty()) {
                    out.writeByte(Block.AIR);
                    out.writeInt(0);
                } else {
                    out.writeByte(s.id);
                    out.writeInt(s.count);
                }
            }
            // v3 extension: game mode + hunger + weather. A magic marker lets
            // older readers stop cleanly and older saves fall back to defaults.
            out.writeInt(EXT_MARKER);
            out.writeBoolean(player.creative());
            out.writeInt(player.hunger());
            out.writeFloat(player.saturation());
            out.writeByte(player.weatherState());
            out.writeDouble(player.weatherTimer());
            // 2025 extension: armor slots, XP, per-stack durability, chest and
            // furnace containers. Older builds stop cleanly at EXT_MARKER.
            out.writeInt(EXT2_MARKER);
            ItemStack[] arm = player.armor();
            out.writeInt(arm.length);
            for (ItemStack s : arm) writeStack(out, s);
            out.writeInt(player.level());
            out.writeInt(player.xp());
            out.writeInt(player.xpToNext());
            // containers
            Map<Long, ItemStack[]> chests = world.chests;
            out.writeInt(chests.size());
            for (Map.Entry<Long, ItemStack[]> e : chests.entrySet()) {
                out.writeLong(e.getKey());
                ItemStack[] slots = e.getValue();
                out.writeInt(slots.length);
                for (ItemStack s : slots) writeStack(out, s);
            }
            Map<Long, FurnaceSave> furn = furnacesOf(player, world);
            out.writeInt(furn.size());
            for (Map.Entry<Long, FurnaceSave> e : furn.entrySet()) {
                out.writeLong(e.getKey());
                FurnaceSave f = e.getValue();
                writeStack(out, f.input);
                writeStack(out, f.fuel);
                writeStack(out, f.output);
                out.writeFloat(f.burnSeconds);
                out.writeFloat(f.burnMax);
                out.writeFloat(f.cookSeconds);
            }
        }
        atomicReplace(playerTmp(), playerPath());

        // mobs.dat
        List<MobSave> mobs = player.mobs();
        try (DataOutputStream out = new DataOutputStream(
                new GZIPOutputStream(Files.newOutputStream(mobsTmp())))) {
            out.writeInt(mobs.size());
            for (MobSave m : mobs) {
                out.writeByte(m.type());
                out.writeDouble(m.x());
                out.writeDouble(m.y());
                out.writeDouble(m.z());
                out.writeFloat(m.yaw());
                out.writeInt(m.hp());
            }
        }
        atomicReplace(mobsTmp(), mobsPath());

        // region files: group edited chunks by region, one atomic rewrite each
        Map<Path, Map<Integer, byte[]>> regions = new HashMap<>();
        for (Map.Entry<Long, byte[]> e : world.edits.entrySet()) {
            long key = e.getKey();
            int cx = (int) (key >> 32);
            int cz = (int) (long) (key & 0xFFFFFFFFL);
            Path rp = RegionFile.regionPath(regionDir(), cx, cz);
            regions.computeIfAbsent(rp, k -> new HashMap<>())
                    .put(RegionFile.slotOf(cx, cz), rleToBytes(e.getValue()));
        }
        for (Map.Entry<Path, Map<Integer, byte[]>> e : regions.entrySet()) {
            RegionFile.writeRegion(e.getKey(), e.getValue());
        }

        // E6 fix (world creation): prune region files that this world no
        // longer owns. The save slot is shared (saves/world), and load merges
        // EVERY r.*.vxr it finds - without pruning, chunks edited in a
        // previous world resurrected into the new one on the next load.
        try (java.util.stream.Stream<Path> ls = Files.list(regionDir())) {
            for (Path p : (Iterable<Path>) ls::iterator) {
                String fn = p.getFileName().toString();
                if (fn.endsWith(".vxr") && !regions.containsKey(p)) {
                    try { Files.deleteIfExists(p); } catch (IOException ignored) { }
                }
            }
        } catch (IOException ignored) { }
    }

    private static void atomicReplace(Path tmp, Path target) throws IOException {
        Files.move(tmp, target,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    private static Path playerTmp() {
        return playerPath().resolveSibling("player.dat.tmp");
    }
    private static Path mobsTmp() {
        return mobsPath().resolveSibling("mobs.dat.tmp");
    }

    private static void writeStack(DataOutputStream out, ItemStack s) throws IOException {
        if (s == null || s.isEmpty()) {
            out.writeByte(Block.AIR);
            out.writeInt(0);
            out.writeInt(0);
        } else {
            out.writeByte(s.id);
            out.writeInt(s.count);
            out.writeInt(s.dmg);
        }
    }

    private static ItemStack readStack(DataInputStream in) throws IOException {
        byte id = in.readByte();
        int cnt = in.readInt();
        int dmg = in.readInt();
        return (id == Block.AIR || cnt <= 0) ? ItemStack.EMPTY
                : new ItemStack(id, cnt, dmg);
    }

    /** Snapshot of the live furnace map for saving (default impl for tests). */
    private static Map<Long, FurnaceSave> furnacesOf(PlayerStateLike player, World world) {
        return player.furnaces();
    }

    /** RLE-encodes a chunk block array into a byte payload for region records. */
    private static byte[] rleToBytes(byte[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        rleEncode(data, out);
        out.flush();
        return bos.toByteArray();
    }

    private static byte[] rleFromBytes(byte[] payload) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
        return rleDecode(in, Chunk.SIZE * Chunk.SIZE * Chunk.HEIGHT);
    }

    // ---- Loading ----------------------------------------------------------------

    /** Loads the world: v3 directory format, falling back to legacy world.dat. */
    public static SaveData load(Path unusedPath) throws IOException {
        if (Files.exists(metaPath())) return loadV3();
        return loadLegacy(legacySavePath());
    }

    private static SaveData loadV3() throws IOException {
        SaveData d = new SaveData();

        // world.meta
        for (String line : Files.readAllLines(metaPath())) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i).trim();
            String v = line.substring(i + 1).trim();
            switch (k) {
                case "seed" -> d.seed = Long.parseLong(v);
                case "dayTime" -> d.dayTime = Double.parseDouble(v);
                case "generator" -> {
                    d.generatorVersion = Integer.parseInt(v);   // F3: keep for toast
                    if (Integer.parseInt(v) != GENERATOR_VERSION) {
                        System.out.println("[save] note: world generated with generator v"
                                + v + ", current is v" + GENERATOR_VERSION
                                + " (unmodified terrain may differ)");
                    }
                }
                case "format" -> {
                    if (Integer.parseInt(v) > FORMAT_VERSION) {
                        throw new IOException("Save format " + v + " is newer than this build");
                    }
                }
                case "name" -> d.worldName = v;
                case "difficulty" -> d.difficulty = v;
                default -> { /* unknown keys ignored (forward compatibility) */ }
            }
        }

        // player.dat
        try (DataInputStream in = new DataInputStream(
                new GZIPInputStream(Files.newInputStream(playerPath())))) {
            in.readLong(); // seed (redundant, meta is authoritative)
            d.dayTime = in.readDouble();
            d.px = in.readDouble();
            d.py = in.readDouble();
            d.pz = in.readDouble();
            d.yaw = in.readFloat();
            d.pitch = in.readFloat();
            d.flying = in.readBoolean();
            d.selectedSlot = in.readInt();
            d.hp = in.readInt();
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                byte id = in.readByte();
                int cnt = in.readInt();
                d.inventory[i] = (id == Block.AIR || cnt <= 0)
                        ? ItemStack.EMPTY : new ItemStack(id, cnt);
            }
            // optional v3 extension block (absent in pre-extension saves)
            boolean legacyIds = true;
            try {
                int marker = in.readInt();
                if (marker == EXT_MARKER) {
                    d.creative = in.readBoolean();
                    d.hunger = Math.max(0, Math.min(20, in.readInt()));
                    d.saturation = in.readFloat();
                    d.weather = in.readByte();
                    d.weatherTimer = in.readDouble();
                }
            } catch (EOFException endOfFile) {
                // old save: keep the defaults
            }
            // optional 2025 extension: armor + XP + durability + containers.
            // Without it the inventory uses the OLD item ids (108..153) and is
            // remapped to the new range by +52.
            try {
                int marker = in.readInt();
                if (marker == EXT2_MARKER) {
                    legacyIds = false;
                    int nArm = in.readInt();
                    for (int i = 0; i < nArm && i < d.armor.length; i++) {
                        d.armor[i] = readStack(in);
                    }
                    d.level = Math.max(0, in.readInt());
                    d.xp = Math.max(0, in.readInt());
                    d.xpToNext = Math.max(1, in.readInt());
                    int nChests = in.readInt();
                    for (int i = 0; i < nChests; i++) {
                        long key = in.readLong();
                        int nSlots = in.readInt();
                        ItemStack[] slots = new ItemStack[nSlots];
                        for (int s2 = 0; s2 < nSlots; s2++) slots[s2] = readStack(in);
                        d.chests.put(key, slots);
                    }
                    int nFurn = in.readInt();
                    for (int i = 0; i < nFurn; i++) {
                        long key = in.readLong();
                        FurnaceSave f = new FurnaceSave();
                        f.input = readStack(in);
                        f.fuel = readStack(in);
                        f.output = readStack(in);
                        f.burnSeconds = in.readFloat();
                        f.burnMax = in.readFloat();
                        f.cookSeconds = in.readFloat();
                        d.furnaces.put(key, f);
                    }
                }
            } catch (EOFException endOfFile) {
                // pre-2025 save: keep defaults, remap ids below
            }
            if (legacyIds) {
                for (int i = 0; i < d.inventory.length; i++) {
                    ItemStack s = d.inventory[i];
                    if (s != null && !s.isEmpty()) {
                        d.inventory[i] = new ItemStack(Items.remapLegacy(s.id), s.count, s.dmg);
                    }
                }
            }
        }

        // mobs.dat (optional)
        if (Files.exists(mobsPath())) {
            try (DataInputStream in = new DataInputStream(
                    new GZIPInputStream(Files.newInputStream(mobsPath())))) {
                int m = in.readInt();
                for (int i = 0; i < m; i++) {
                    byte type = in.readByte();
                    double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
                    float myaw = in.readFloat();
                    int hp = in.readInt();
                    d.mobs.add(new MobSave(type, x, y, z, myaw, hp));
                }
            }
        }

        // region files -> edits map
        for (Path rp : RegionFile.listRegionFiles(regionDir())) {
            int[] rz = RegionFile.parseRegionName(rp);
            if (rz == null) continue;
            for (Map.Entry<Integer, byte[]> e : RegionFile.readRegion(rp).entrySet()) {
                int slot = e.getKey();
                int cx = rz[0] * RegionFile.REGION_SIZE + (slot % RegionFile.REGION_SIZE);
                int cz = rz[1] * RegionFile.REGION_SIZE + (slot / RegionFile.REGION_SIZE);
                d.edits.put(World.key(cx, cz), rleFromBytes(e.getValue()));
            }
        }
        return d;
    }

    /** Minimal view of the player the save needs. */
    public interface PlayerStateLike {
        double x(); double y(); double z();
        double yaw(); double pitch();
        boolean flying();
        int selectedSlot();
        int hp();
        ItemStack[] inventory();
        List<MobSave> mobs();
        // v3 extension fields (game mode / hunger / weather)
        default boolean creative() { return false; }
        default int hunger() { return Config.PLAYER_MAX_HP; }
        default float saturation() { return 5f; }
        default byte weatherState() { return 0; }
        default double weatherTimer() { return 60.0; }
        // 2025 extension fields
        default ItemStack[] armor() { return new ItemStack[4]; }
        default int level() { return 0; }
        default int xp() { return 0; }
        default int xpToNext() { return 10; }
        default String worldName() { return ""; }
        default String difficulty() { return "Normal"; }
        default java.util.Map<Long, FurnaceSave> furnaces() { return java.util.Map.of(); }
    }

    // ---- Legacy single-file formats (v1 / v2) ----------------------------------

    private static SaveData loadLegacy(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(
                new GZIPInputStream(Files.newInputStream(file)))) {
            int magic = in.readInt();
            if (magic != MAGIC) throw new IOException("Not an AtlasCraft world file");
            int version = in.readInt();
            if (version < 1 || version > LEGACY_VERSION) {
                throw new IOException("Unsupported save version " + version);
            }

            SaveData d = new SaveData();
            d.seed = in.readLong();
            d.dayTime = in.readDouble();
            d.px = in.readDouble();
            d.py = in.readDouble();
            d.pz = in.readDouble();
            d.yaw = in.readFloat();
            d.pitch = in.readFloat();
            d.flying = in.readBoolean();
            d.selectedSlot = in.readInt();

            if (version >= 2) {
                d.hp = in.readInt();
                int n = in.readInt();
                for (int i = 0; i < n; i++) {
                    byte id = in.readByte();
                    int cnt = in.readInt();
                    d.inventory[i] = (id == Block.AIR || cnt <= 0)
                            ? ItemStack.EMPTY : new ItemStack(id, cnt);
                }
                int m = in.readInt();
                for (int i = 0; i < m; i++) {
                    byte type = in.readByte();
                    double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
                    float myaw = in.readFloat();
                    int hp = in.readInt();
                    d.mobs.add(new MobSave(type, x, y, z, myaw, hp));
                }
            }

            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                long key = in.readLong();
                byte[] arr = rleDecode(in, Chunk.SIZE * Chunk.SIZE * Chunk.HEIGHT);
                d.edits.put(key, arr);
            }
            return d;
        }
    }

    // ---- Run-length encoding ----------------------------------------------------

    public static void rleEncode(byte[] data, DataOutputStream out) throws IOException {
        ArrayList<int[]> runs = new ArrayList<>();
        int i = 0;
        while (i < data.length) {
            byte v = data[i];
            int len = 1;
            while (i + len < data.length && data[i + len] == v) len++;
            runs.add(new int[] {len, v});
            i += len;
        }
        out.writeInt(runs.size());
        for (int[] r : runs) {
            out.writeInt(r[0]);
            out.writeByte(r[1]);
        }
    }

    public static byte[] rleDecode(DataInputStream in, int expectedLength) throws IOException {
        int runCount;
        try {
            runCount = in.readInt();
        } catch (EOFException e) {
            throw new IOException("Truncated save file");
        }
        byte[] out = new byte[expectedLength];
        int pos = 0;
        for (int r = 0; r < runCount; r++) {
            int len = in.readInt();
            byte v = in.readByte();
            if (pos + len > out.length) throw new IOException("Corrupt chunk data in save");
            for (int i = 0; i < len; i++) out[pos++] = v;
        }
        if (pos != out.length) throw new IOException("Corrupt chunk length in save");
        return out;
    }
}
