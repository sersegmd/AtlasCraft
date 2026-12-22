package com.mineclone.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Region-based chunk storage (spec section 8): one {@code r.<RX>.<RZ>.vxr}
 * file groups the saved chunks of a 32x32 chunk region (1024 slots), so the
 * game never creates one file per chunk.
 *
 * File layout:
 * <pre>
 *   magic int  "VXRG"        version int
 *   index: 1024 entries x { offset int, length int }   (0 = empty slot)
 *   records at their offsets: { payloadLength int, crc32 int, gzip data }
 * </pre>
 *
 * Writes are crash-resilient: the whole region file is rebuilt in memory
 * and moved into place with an atomic rename (temp file first), so a
 * crash can never leave a half-written region - the old copy stays valid
 * until the new one is fully in place. Every record carries a CRC32 which
 * is verified on read; corrupt records are reported and skipped instead
 * of crashing the load.
 */
public final class RegionFile {
    public static final int REGION_SIZE = 32;              // 32x32 chunks
    public static final int SLOTS = REGION_SIZE * REGION_SIZE;
    private static final int MAGIC = 0x56585247;           // "VXRG"

    private RegionFile() {}

    /** Region file path for a chunk (chunk -> region coords via floor division). */
    public static Path regionPath(Path regionDir, int chunkX, int chunkZ) {
        int rx = Math.floorDiv(chunkX, REGION_SIZE);
        int rz = Math.floorDiv(chunkZ, REGION_SIZE);
        return regionDir.resolve("r." + rx + "." + rz + ".vxr");
    }

    /** Slot of a chunk inside its region (always in [0, 1024)). */
    public static int slotOf(int chunkX, int chunkZ) {
        return Math.floorMod(chunkX, REGION_SIZE)
             + Math.floorMod(chunkZ, REGION_SIZE) * REGION_SIZE;
    }

    // ---- Writing --------------------------------------------------------------

    /**
     * Writes a whole region atomically: {@code chunks} maps slot index ->
     * payload (already RLE'd chunk bytes). Chunks not present keep their
     * existing records in the file (if any).
     */
    public static void writeRegion(Path file, Map<Integer, byte[]> chunks) throws IOException {
        // read existing records so untouched slots survive the rewrite
        Map<Integer, byte[]> existing = exists(file) ? readRegion(file) : Map.of();
        Map<Integer, byte[]> merged = new HashMap<>(existing);
        merged.putAll(chunks);

        ByteArrayOutputStream idx = new ByteArrayOutputStream();
        DataOutputStream idxOut = new DataOutputStream(idx);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        DataOutputStream bodyOut = new DataOutputStream(body);

        int[] offsets = new int[SLOTS];
        int[] lengths = new int[SLOTS];
        java.util.Arrays.fill(offsets, -1);

        for (Map.Entry<Integer, byte[]> e : merged.entrySet()) {
            int slot = e.getKey();
            if (slot < 0 || slot >= SLOTS) continue;
            byte[] payload = e.getValue();
            byte[] compressed = gzip(payload);
            long crc = crc32(payload);
            byte[] rec = recordBytes(compressed, (int) crc);
            offsets[slot] = body.size();
            lengths[slot] = rec.length;
            bodyOut.write(rec);
        }

        idxOut.writeInt(MAGIC);
        idxOut.writeInt(1); // format version
        for (int i = 0; i < SLOTS; i++) {
            idxOut.writeInt(offsets[i]);
            idxOut.writeInt(lengths[i]);
        }
        idxOut.write(body.toByteArray());

        // crash-safe commit: write to a temp file, then move into place
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        Files.write(tmp, idx.toByteArray());
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static byte[] recordBytes(byte[] compressed, int crc) throws IOException {
        ByteArrayOutputStream rec = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(rec);
        out.writeInt(compressed.length);
        out.writeInt(crc);
        out.write(compressed);
        return rec.toByteArray();
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
            gz.write(data);
        }
        return bos.toByteArray();
    }

    // ---- Reading ---------------------------------------------------------------

    public static boolean exists(Path file) {
        return Files.exists(file);
    }

    /**
     * Reads a region file: slot -> payload. Corrupt records (bad CRC or
     * truncated) are skipped with a warning instead of failing the load.
     */
    public static Map<Integer, byte[]> readRegion(Path file) throws IOException {
        Map<Integer, byte[]> out = new HashMap<>();
        byte[] raw = Files.readAllBytes(file);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
        int magic = in.readInt();
        if (magic != MAGIC) throw new IOException("Not an AtlasCraft region file: " + file);
        int version = in.readInt();
        if (version != 1) throw new IOException("Unsupported region version " + version);

        int[] offsets = new int[SLOTS];
        int[] lengths = new int[SLOTS];
        for (int i = 0; i < SLOTS; i++) {
            offsets[i] = in.readInt();
            lengths[i] = in.readInt();
        }
        for (int i = 0; i < SLOTS; i++) {
            if (offsets[i] < 0 || lengths[i] <= 0) continue;
            // G6: the old code called in.reset() here - a ByteArrayInputStream
            // created without mark() always throws and the call was pointless:
            // each record is read through a fresh sub-stream below.
            // seek to the record (offsets are relative to the body start,
            // which begins right after the index)
            int bodyStart = 8 + SLOTS * 8;
            int abs = bodyStart + offsets[i];
            if (abs + lengths[i] > raw.length) {
                System.err.println("Region " + file.getFileName() + ": truncated record "
                        + i + ", skipped");
                continue;
            }
            try {
                DataInputStream rec = new DataInputStream(new ByteArrayInputStream(
                        raw, abs, lengths[i]));
                int payloadLen = rec.readInt();
                int crc = rec.readInt();
                byte[] compressed = new byte[payloadLen];
                rec.readFully(compressed);
                byte[] payload = gunzip(compressed);
                if ((int) crc32(payload) != crc) {
                    System.err.println("Region " + file.getFileName()
                            + ": CRC mismatch in slot " + i + ", skipped");
                    continue;
                }
                out.put(i, payload);
            } catch (IOException | RuntimeException ex) {
                System.err.println("Region " + file.getFileName()
                        + ": corrupt record " + i + " (" + ex + "), skipped");
            }
        }
        return out;
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return gz.readAllBytes();
        }
    }

    /** CRC32 of a payload (java.util.zip implementation). */
    public static long crc32(byte[] data) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data);
        return crc.getValue();
    }

    /** Lists every region file in a directory. */
    public static java.util.List<Path> listRegionFiles(Path regionDir) throws IOException {
        if (!Files.isDirectory(regionDir)) return java.util.List.of();
        try (var stream = Files.list(regionDir)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".vxr"))
                    .sorted().toList();
        }
    }

    /** Parses "r.<RX>.<RZ>.vxr" into (rx, rz), or null if not a region file. */
    public static int[] parseRegionName(Path file) {
        String n = file.getFileName().toString();
        if (!n.startsWith("r.") || !n.endsWith(".vxr")) return null;
        String mid = n.substring(2, n.length() - 4);
        String[] parts = mid.split("\\.");
        if (parts.length != 2) return null;
        try {
            return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** UTF-8 helper for meta files. */
    public static String utf8(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }
}
