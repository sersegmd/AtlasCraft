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
 *
 * W1 (format 4): chunk payloads are RLE over UNSIGNED-SHORT ids with a
 * "VXR2" marker (see {@link #CHUNK_V2_MAGIC}); legacy BYTE-RLE payloads
 * (no marker) still load and are widened to shorts, then re-saved as v2.
 * player.dat gains an "MCX4" extension block that re-writes every item
 * stack with 16-bit ids (the base/EXT2 blocks keep byte ids for old
 * builds, with out-of-byte-range ids written as empty there).
 */
public final class SaveManager {
    /** W1: format 4 - short-id chunk payloads ("VXR2") + player.dat MCX4. */
    public static final int FORMAT_VERSION = 4;
    /** Bump when WorldGen output changes; stored in world.meta (spec section 4).
     *  v3 = 356-block world, 14-biome climate generator, level-based fluids.
     *  F3: bumped 5 -> 6 (patchAt hash-channel fix; v5 worlds generated
     *  mycelium ground with no trees, so their terrain differs from v6). */
    /** Terrain generator version; bumped to 9 for the worldgen spec overhaul
     *  (climate erosion/weirdness, 3D density shaping with overhangs,
     *  aquifers, documented ORES table, frozen-ocean ice sheet) and the v9
     *  pipeline-order fix (ores carved right after the true-top pass,
     *  spec §10) + jungle canopy chunk-border margin (spec §8).
     *  Must match WorldGen.GENERATOR_VERSION - old saves regenerate. */
    public static final int GENERATOR_VERSION = 9;

    private static final int MAGIC   = 0x4D43574C; // "MCWL" (legacy file format)
    private static final int LEGACY_VERSION = 2;
    /** Marks the v3 player.dat extension block (mode / hunger / weather). */
    private static final int EXT_MARKER = 0x4D435854; // "MCXT"
    /** Marks the 2025 extension block (armor, XP, durability, id remap). */
    private static final int EXT2_MARKER = 0x4D435832; // "MCX2"
    /** Marks the 2026 extension block (inventory cell durability). */
    private static final int EXT3_MARKER = 0x4D435833; // "MCX3"
    /** Marks the W1 extension block (16-bit item ids everywhere). */
    private static final int EXT4_MARKER = 0x4D435834; // "MCX4"
    /** R3-B: per-stack extras (container contents, book pages/title/author,
     *  charged state, arrow effect) for the inventory + armor, plus the shared
     *  ender-chest inventory. Written by ItemStack.writeExt (self-describing
     *  flag byte per stack). */
    public static final int EXT5_MARKER = 0x4D435835; // "MCX5"
    /**
     * Chunk-payload format marker (W1). A region record payload that STARTS
     * with this int is RLE over unsigned-short ids (v2); anything else is a
     * legacy BYTE-RLE payload (v1). The legacy run-count can never equal
     * this value: a chunk has at most 91k cells while the marker is ~1.45e9.
     */
    public static final int CHUNK_V2_MAGIC = 0x56585232; // "VXR2"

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
        /** Generator kind of this world: "default" (terrain) or "flat". */
        public String worldType = WorldGen.TYPE_DEFAULT;
        /** F3: terrain generator that wrote this save (0 = unknown/legacy save).
         *  Loading a save from an older generator shows an unexplored-border
         *  mismatch toast, since edited chunks sit next to regenerated ones. */
        public int generatorVersion = 0;
        public final ItemStack[] inventory = new ItemStack[36];
        public final List<MobSave> mobs = new ArrayList<>();
        public final Map<Long, short[]> edits = new HashMap<>();
        public final Map<Long, ItemStack[]> chests = new HashMap<>();
        public final Map<Long, FurnaceSave> furnaces = new HashMap<>();
        // R3-B EXT5 extension (present only when the MCX5 marker was read)
        public ItemStack[] enderChest = null;       // the SHARED ender inventory
        public boolean ext5Applied = false;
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

    /** Directory of the world currently selected in the Worlds screen.
     *  Null = the classic single slot {@code saves/world} (also the migration
     *  target for a legacy {@code saves/world.dat} file). */
    private static volatile Path activeDir = null;

    /** Selects which saved world load()/save() operate on. */
    public static void setActiveWorld(Path dir) { activeDir = dir; }

    /** The active world directory (null = classic slot, see worldDir()). */
    public static Path activeWorld() { return activeDir; }

    public static Path worldDir() {
        // per-world folder wins (every world has its own save folder now);
        // the test override only stands in for the classic single slot
        // (saves/world) when no world folder is active
        if (activeDir != null) return activeDir;
        if (testDirOverride != null) return testDirOverride;
        return Path.of(Config.SAVE_DIR, "world");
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

    // ---- World list (Singleplayer -> Select World screen) ----------------------

    /** One entry of the world-selection list. */
    public static final class WorldInfo {
        public final Path dir;            // world folder (SAVE_DIR root for legacy)
        public final String name;
        public final long seed;
        public final int generator;
        public final int format;
        public final String difficulty;
        public final String worldType;    // "default" / "flat"
        public final boolean creative;
        public final long lastPlayed;     // epoch millis
        public final boolean legacy;      // old single-file world.dat

        WorldInfo(Path dir, String name, long seed, int generator, int format,
                  String difficulty, String worldType, boolean creative,
                  long lastPlayed, boolean legacy) {
            this.dir = dir; this.name = name; this.seed = seed;
            this.generator = generator; this.format = format;
            this.difficulty = difficulty; this.worldType = worldType;
            this.creative = creative; this.lastPlayed = lastPlayed;
            this.legacy = legacy;
        }
    }

    /** Reads a world.meta file into a WorldInfo (null when unreadable). */
    private static WorldInfo readMeta(Path dir, boolean legacy) {
        String name = "";
        long seed = 0;
        int generator = 0, format = 3;
        String difficulty = "Normal";
        String worldType = WorldGen.TYPE_DEFAULT;
        boolean creative = false;
        long played = 0;
        try {
            for (String line : Files.readAllLines(dir.resolve("world.meta"))) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                String v = line.substring(i + 1).trim();
                switch (k) {
                    case "name" -> name = v;
                    case "seed" -> seed = Long.parseLong(v);
                    case "generator" -> generator = Integer.parseInt(v);
                    case "format" -> format = Integer.parseInt(v);
                    case "difficulty" -> difficulty = v;
                    case "worldType" -> worldType = v;
                    case "creative" -> creative = Boolean.parseBoolean(v);
                    case "lastPlayed" -> played = Long.parseLong(v);
                    default -> { }
                }
            }
        } catch (Exception e) {
            return null;   // unreadable meta: skip the entry
        }
        if (played == 0) {
            try {
                played = Files.getLastModifiedTime(dir.resolve("world.meta")).toMillis();
            } catch (Exception ignored) { played = System.currentTimeMillis(); }
        }
        return new WorldInfo(dir, name, seed, generator, format, difficulty,
                worldType, creative, played, legacy);
    }

    /** Lists every world under the saves root, newest first. */
    public static java.util.List<WorldInfo> listWorlds() {
        java.util.List<WorldInfo> out = new ArrayList<>();
        Path root = saveRoot();
        if (Files.isDirectory(root)) {
            try (java.util.stream.Stream<Path> ls = Files.list(root)) {
                for (Path d : (Iterable<Path>) ls::iterator) {
                    if (!Files.isDirectory(d)) continue;
                    if (!Files.exists(d.resolve("world.meta"))) continue;
                    WorldInfo info = readMeta(d, false);
                    if (info != null) out.add(info);
                }
            } catch (IOException ignored) { }
        }
        // legacy single-file save: shown until the first v3 save migrates it
        if (Files.exists(legacySavePath()) && !Files.exists(Path.of(Config.SAVE_DIR, "world", "world.meta"))) {
            out.add(new WorldInfo(root, "Legacy world", 0, 0, 1,
                    "Normal", WorldGen.TYPE_DEFAULT, false,
                    modTime(legacySavePath()), true));
        }
        out.sort((a, b) -> Long.compare(b.lastPlayed, a.lastPlayed));
        return out;
    }

    private static long modTime(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); }
        catch (IOException ignored) { return System.currentTimeMillis(); }
    }

    /** The saves root: the real saves/ directory, or the selftest override
     *  so QA runs of the world-list lifecycle never touch real saves. */
    private static Path saveRoot() {
        return testDirOverride != null ? testDirOverride : Path.of(Config.SAVE_DIR);
    }

    /** Turns a display name into a safe folder name ("My World!" -> "My_World"). */
    private static String sanitize(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ' ') {
                sb.append(c == ' ' ? '_' : c);
            }
        }
        String s = sb.toString().trim();
        if (s.length() > 40) s = s.substring(0, 40);
        return s.isBlank() ? "World" : s;
    }

    /** Creates (and selects) a fresh, uniquely named world folder. */
    public static Path beginNewWorld(String displayName) {
        String base = sanitize(displayName == null ? "World" : displayName);
        Path root = saveRoot();
        Path dir = root.resolve(base);
        int n = 2;
        while (Files.exists(dir)) {
            dir = root.resolve(base + " (" + n + ")");
            n++;
        }
        try { Files.createDirectories(dir); } catch (IOException ignored) { }
        activeDir = dir;
        return dir;
    }

    /**
     * Writes the first {@code world.meta} immediately after world creation,
     * so the new world shows up in the Worlds list right away (the regular
     * save would only write it at the first autosave / Save &amp; Quit).
     * The next regular save rewrites every key with live values.
     */
    public static void writeCreateMeta(String name, long seed, String worldType,
                                       boolean creative, String difficulty) {
        StringBuilder meta = new StringBuilder();
        meta.append("# AtlasCraft world metadata\n");
        meta.append("format=").append(FORMAT_VERSION).append('\n');
        meta.append("seed=").append(seed).append('\n');
        meta.append("generator=").append(GENERATOR_VERSION).append('\n');
        meta.append("dayTime=0\n");
        meta.append("name=").append(name == null ? "" : name).append('\n');
        meta.append("difficulty=").append(difficulty == null || difficulty.isBlank()
                ? "Normal" : difficulty).append('\n');
        meta.append("worldType=").append(worldType == null || worldType.isBlank()
                ? WorldGen.TYPE_DEFAULT : worldType).append('\n');
        meta.append("creative=").append(creative).append('\n');
        meta.append("lastPlayed=").append(System.currentTimeMillis()).append('\n');
        try {
            Files.createDirectories(worldDir());
            Path tmp = metaPath().resolveSibling("world.meta.tmp");
            Files.writeString(tmp, meta.toString());
            Files.move(tmp, metaPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) { }
    }

    /** Recursively deletes a world folder (guarded to stay under SAVE_DIR). */
    public static boolean deleteWorld(Path dir) {
        Path root = saveRoot().toAbsolutePath().normalize();
        Path target = dir.toAbsolutePath().normalize();
        if (!target.startsWith(root) || target.equals(root)) return false;
        try (java.util.stream.Stream<Path> walk = java.nio.file.Files.walk(target)) {
            walk.sorted(java.util.Comparator.reverseOrder())
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) { } });
            return true;
        } catch (IOException e) {
            return false;
        }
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
        meta.append("worldType=").append(player.worldType()).append('\n');
        meta.append("creative=").append(player.creative()).append('\n');
        meta.append("lastPlayed=").append(System.currentTimeMillis()).append('\n');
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
                    // W1: the base cells stay byte ids for old builds; ids
                    // beyond the byte range are written EMPTY here and the
                    // authoritative MCX4 block below re-writes every stack.
                    out.writeByte(s.id >= 0 && s.id <= 255 ? s.id : Block.AIR);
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
            // A2: the 36 inventory cells were written without durability (the
            // armor/containers above always kept it). A third block carries
            // the dmg values AFTER the whole EXT2 block - old builds stop
            // cleanly at the EXT2 boundary.
            out.writeInt(EXT3_MARKER);
            for (ItemStack s : inv) {
                out.writeInt(s == null || s.isEmpty() ? 0 : s.dmg);
            }
            // W1 extension: 16-bit ids for the inventory + armor + containers.
            // Old builds stop cleanly at the unknown marker (they keep the
            // byte-id base blocks); new builds prefer these values.
            out.writeInt(EXT4_MARKER);
            for (ItemStack s : inv) {
                writeStackShort(out, s);
            }
            ItemStack[] arm4 = player.armor();
            out.writeInt(arm4.length);
            for (ItemStack s : arm4) writeStackShort(out, s);
            Map<Long, ItemStack[]> chests4 = world.chests;
            out.writeInt(chests4.size());
            for (Map.Entry<Long, ItemStack[]> e : chests4.entrySet()) {
                out.writeLong(e.getKey());
                ItemStack[] slots = e.getValue();
                out.writeInt(slots.length);
                for (ItemStack s : slots) writeStackShort(out, s);
            }
            Map<Long, FurnaceSave> furn4 = furnacesOf(player, world);
            out.writeInt(furn4.size());
            for (Map.Entry<Long, FurnaceSave> e : furn4.entrySet()) {
                out.writeLong(e.getKey());
                FurnaceSave f = e.getValue();
                writeStackShort(out, f.input);
                writeStackShort(out, f.fuel);
                writeStackShort(out, f.output);
                out.writeFloat(f.burnSeconds);
                out.writeFloat(f.burnMax);
                out.writeFloat(f.cookSeconds);
            }
            // R3-B extension: per-stack EXTRAS. Old builds stop cleanly at the
            // unknown MCX5 marker. Written with ItemStack.writeExt (flagged
            // payloads), so a stack carries its container/book/charged data.
            out.writeInt(EXT5_MARKER);
            // (a) the shared ender chest (27 slots; Hoppers.ENDER_CHEST_KEY)
            ItemStack[] ender = world.chests.get(com.mineclone.world.Hoppers.ENDER_CHEST_KEY);
            if (ender == null) {
                out.writeInt(0);
            } else {
                out.writeInt(ender.length);
                for (ItemStack s : ender) ItemStack.writeExt(out, s);
            }
            // (b) inventory + armor with extras (backpack/shulker containers,
            //     book pages/title/author). Jukebox discs are session state
            //     (MusicBlocks statics) and are NOT saved by design.
            out.writeInt(inv.length);
            for (ItemStack s : inv) ItemStack.writeExt(out, s);
            ItemStack[] arm5 = player.armor();
            out.writeInt(arm5.length);
            for (ItemStack s : arm5) ItemStack.writeExt(out, s);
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
        for (Map.Entry<Long, short[]> e : world.edits.entrySet()) {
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

    /**
     * Legacy (EXT2-era) stack writer: byte ids. Ids beyond the byte range
     * are written empty - the MCX4 block is authoritative in current saves.
     */
    private static void writeStack(DataOutputStream out, ItemStack s) throws IOException {
        if (s == null || s.isEmpty()) {
            out.writeByte(Block.AIR);
            out.writeInt(0);
            out.writeInt(0);
        } else {
            out.writeByte(s.id >= 0 && s.id <= 255 ? s.id : Block.AIR);
            out.writeInt(s.count);
            out.writeInt(s.dmg);
        }
    }

    /** W1 stack writer: UNSIGNED-SHORT ids (0..65535). */
    private static void writeStackShort(DataOutputStream out, ItemStack s) throws IOException {
        if (s == null || s.isEmpty()) {
            out.writeShort(0);
            out.writeInt(0);
            out.writeInt(0);
        } else {
            out.writeShort(s.id & 0xFFFF);
            out.writeInt(s.count);
            out.writeInt(s.dmg);
        }
    }

    /** Legacy stack reader: byte id widened to an unsigned int. */
    private static ItemStack readStack(DataInputStream in) throws IOException {
        int id = in.readByte() & 0xFF;
        int cnt = in.readInt();
        int dmg = in.readInt();
        return (id == Block.AIR || cnt <= 0) ? ItemStack.EMPTY
                : new ItemStack(id, cnt, dmg);
    }

    /** W1 stack reader: unsigned-short id. */
    private static ItemStack readStackShort(DataInputStream in) throws IOException {
        int id = in.readUnsignedShort();
        int cnt = in.readInt();
        int dmg = in.readInt();
        return (id == Block.AIR || cnt <= 0) ? ItemStack.EMPTY
                : new ItemStack(id, cnt, dmg);
    }

    /** Snapshot of the live furnace map for saving (default impl for tests). */
    private static Map<Long, FurnaceSave> furnacesOf(PlayerStateLike player, World world) {
        return player.furnaces();
    }

    /**
     * RLE-encodes a chunk (short ids) into a v2 payload for region records:
     * "VXR2" magic + run-length pairs over unsigned shorts.
     */
    private static byte[] rleToBytes(short[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(CHUNK_V2_MAGIC);
        rleEncodeShorts(data, out);
        out.flush();
        return bos.toByteArray();
    }

    /**
     * Decodes a region-record payload: v2 ("VXR2" magic, short RLE) or the
     * legacy BYTE-RLE (no magic, widened cell by cell). A11: old payloads
     * may still carry 96-high chunks from the days before the world grew to
     * 356 layers - decode leniently and let World.editFor overlay legacy
     * columns onto fresh terrain.
     */
    private static short[] rleFromBytes(byte[] payload) throws IOException {
        ByteArrayInputStream raw = new ByteArrayInputStream(payload);
        DataInputStream in = new DataInputStream(raw);
        in.mark(8);
        int magic = in.readInt();
        if (magic == CHUNK_V2_MAGIC) {
            return rleDecodeShortsLenient(in);
        }
        // legacy byte-RLE payload: rewind and widen
        raw.reset();
        byte[] legacy = rleDecodeLegacy(in);
        short[] out = new short[legacy.length];
        for (int i = 0; i < legacy.length; i++) out[i] = (short) (legacy[i] & 0xFF);
        return out;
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
                case "worldType" -> d.worldType = v;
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
                int id = in.readByte() & 0xFF;   // legacy byte id, widened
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
            // optional 2026 extension: per-slot durability of the 36 inventory
            // cells (A2 - the base cells only carry id+count for compatibility,
            // so worn tools used to come back brand-new after every load).
            try {
                int marker = in.readInt();
                if (marker == EXT3_MARKER) {
                    for (int i = 0; i < d.inventory.length; i++) {
                        int dmg = in.readInt();
                        ItemStack s = d.inventory[i];
                        if (s != null && !s.isEmpty() && dmg != 0) {
                            d.inventory[i] = new ItemStack(s.id, s.count, dmg);
                        }
                    }
                }
            } catch (EOFException endOfFile) {
                // pre-EXT3 save: keep dmg = 0
            }
            // W1 extension: authoritative 16-bit ids. When present, every
            // stack in the base/EXT2 blocks is replaced with the short-id
            // truth (the byte blocks may have written those ids as empty).
            try {
                int marker = in.readInt();
                if (marker == EXT4_MARKER) {
                    legacyIds = false;
                    for (int i = 0; i < d.inventory.length; i++) {
                        d.inventory[i] = readStackShort(in);
                    }
                    int nArm = in.readInt();
                    for (int i = 0; i < nArm && i < d.armor.length; i++) {
                        d.armor[i] = readStackShort(in);
                    }
                    int nChests = in.readInt();
                    for (int i = 0; i < nChests; i++) {
                        long key = in.readLong();
                        int nSlots = in.readInt();
                        ItemStack[] slots = new ItemStack[nSlots];
                        for (int s2 = 0; s2 < nSlots; s2++) slots[s2] = readStackShort(in);
                        d.chests.put(key, slots);
                    }
                    int nFurn = in.readInt();
                    for (int i = 0; i < nFurn; i++) {
                        long key = in.readLong();
                        FurnaceSave f = new FurnaceSave();
                        f.input = readStackShort(in);
                        f.fuel = readStackShort(in);
                        f.output = readStackShort(in);
                        f.burnSeconds = in.readFloat();
                        f.burnMax = in.readFloat();
                        f.cookSeconds = in.readFloat();
                        d.furnaces.put(key, f);
                    }
                }
            } catch (EOFException endOfFile) {
                // pre-W1 save: base blocks already carry the ids
            }
            // R3-B extension: per-stack extras + the shared ender chest.
            // Older saves end at the MCX4 boundary (guarded read).
            try {
                int marker = in.readInt();
                if (marker == EXT5_MARKER) {
                    d.ext5Applied = true;
                    int nEnd = in.readInt();
                    if (nEnd > 0) {
                        ItemStack[] ender = new ItemStack[nEnd];
                        for (int i = 0; i < nEnd; i++) ender[i] = ItemStack.readExt(in);
                        d.enderChest = ender;
                    }
                    int nInv = in.readInt();
                    for (int i = 0; i < nInv && i < d.inventory.length; i++) {
                        ItemStack s = ItemStack.readExt(in);
                        if (!s.isEmpty()) d.inventory[i] = s;   // extras authoritative
                    }
                    int nArm = in.readInt();
                    for (int i = 0; i < nArm && i < d.armor.length; i++) {
                        ItemStack s = ItemStack.readExt(in);
                        if (!s.isEmpty()) d.armor[i] = s;
                    }
                }
            } catch (EOFException endOfFile) {
                // pre-EXT5 save: no R3-B extras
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

        // region files -> edits map (a corrupt record is skipped, not fatal:
        // losing one edited chunk beats rejecting the whole world)
        for (Path rp : RegionFile.listRegionFiles(regionDir())) {
            int[] rz = RegionFile.parseRegionName(rp);
            if (rz == null) continue;
            for (Map.Entry<Integer, byte[]> e : RegionFile.readRegion(rp).entrySet()) {
                int slot = e.getKey();
                int cx = rz[0] * RegionFile.REGION_SIZE + (slot % RegionFile.REGION_SIZE);
                int cz = rz[1] * RegionFile.REGION_SIZE + (slot / RegionFile.REGION_SIZE);
                try {
                    d.edits.put(World.key(cx, cz), rleFromBytes(e.getValue()));
                } catch (IOException bad) {
                    System.err.println("[save] skipping corrupt chunk " + cx + "," + cz
                            + " in " + rp.getFileName() + ": " + bad.getMessage());
                }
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
        /** Generator kind of the world being saved ("default" / "flat"). */
        default String worldType() { return WorldGen.TYPE_DEFAULT; }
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
                    int id = in.readByte() & 0xFF;   // legacy byte id, widened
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
                // A11: v1/v2 chunks were 96 blocks high (24576 cells) while the
                // current world is 356 high - decoding both with the current
                // volume used to throw "Corrupt chunk length in save" and the
                // follow-up autosave then wiped the old file. Decode leniently
                // and let World.editFor overlay legacy columns onto fresh
                // terrain.
                byte[] arr = rleDecodeLegacy(in);
                short[] wide = new short[arr.length];
                for (int k2 = 0; k2 < arr.length; k2++) wide[k2] = (short) (arr[k2] & 0xFF);
                d.edits.put(key, wide);
            }
            return d;
        }
    }

    /**
     * Decodes a legacy chunk (BYTE ids) without assuming its length; accepts
     * both the current volume and the old 96-high volume. Callers widen the
     * result into the short-id representation.
     */
    private static byte[] rleDecodeLegacy(DataInputStream in) throws IOException {
        final int legacyVol = Chunk.SIZE * Chunk.SIZE * 96;
        int runCount = in.readInt();
        byte[] out = new byte[Chunk.VOL];
        int pos = 0;
        for (int r = 0; r < runCount; r++) {
            int len = in.readInt();
            byte v = in.readByte();
            if (len < 0) throw new IOException("Corrupt chunk data in save");
            if (pos + len > out.length) {
                if (out.length == Chunk.VOL && pos + len <= legacyVol) {
                    out = java.util.Arrays.copyOf(out, legacyVol);
                } else {
                    throw new IOException("Corrupt chunk data in save");
                }
            }
            java.util.Arrays.fill(out, pos, pos + len, v);
            pos += len;
        }
        if (pos == Chunk.VOL || pos == legacyVol) {
            return pos == out.length ? out : java.util.Arrays.copyOf(out, pos);
        }
        throw new IOException("Corrupt chunk length in save: " + pos);
    }

    // ---- Run-length encoding ----------------------------------------------------

    /**
     * W1 chunk codec: RLE over UNSIGNED-SHORT block ids (v2 payloads).
     * Runs: writeInt(runCount), then per run writeInt(len) + writeShort(id).
     */
    public static void rleEncodeShorts(short[] data, DataOutputStream out) throws IOException {
        ArrayList<int[]> runs = new ArrayList<>();
        int i = 0;
        while (i < data.length) {
            short v = data[i];
            int len = 1;
            while (i + len < data.length && data[i + len] == v) len++;
            runs.add(new int[] {len, v & 0xFFFF});
            i += len;
        }
        out.writeInt(runs.size());
        for (int[] r : runs) {
            out.writeInt(r[0]);
            out.writeShort(r[1]);
        }
    }

    /** Strict short-RLE decoder for a known length (network chunk path). */
    public static short[] rleDecodeShorts(DataInputStream in, int expectedLength) throws IOException {
        int runCount;
        try {
            runCount = in.readInt();
        } catch (EOFException e) {
            throw new IOException("Truncated save file");
        }
        short[] out = new short[expectedLength];
        int pos = 0;
        for (int r = 0; r < runCount; r++) {
            int len = in.readInt();
            int v = in.readUnsignedShort();
            if (pos + len > out.length) throw new IOException("Corrupt chunk data in save");
            for (int i = 0; i < len; i++) out[pos++] = (short) v;
        }
        if (pos != out.length) throw new IOException("Corrupt chunk length in save");
        return out;
    }

    /** Lenient short-RLE decoder (region payloads may be 96-high legacy). */
    private static short[] rleDecodeShortsLenient(DataInputStream in) throws IOException {
        final int legacyVol = Chunk.SIZE * Chunk.SIZE * 96;
        int runCount = in.readInt();
        short[] out = new short[Chunk.VOL];
        int pos = 0;
        for (int r = 0; r < runCount; r++) {
            int len = in.readInt();
            int v = in.readUnsignedShort();
            if (len < 0) throw new IOException("Corrupt chunk data in save");
            if (pos + len > out.length) {
                if (out.length == Chunk.VOL && pos + len <= legacyVol) {
                    out = java.util.Arrays.copyOf(out, legacyVol);
                } else {
                    throw new IOException("Corrupt chunk data in save");
                }
            }
            java.util.Arrays.fill(out, pos, pos + len, (short) v);
            pos += len;
        }
        if (pos == Chunk.VOL || pos == legacyVol) {
            return pos == out.length ? out : java.util.Arrays.copyOf(out, pos);
        }
        throw new IOException("Corrupt chunk length in save: " + pos);
    }

    /** Legacy BYTE-RLE codec: still used by the legacy world.dat test + the
     *  legacy region payload importer. */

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
