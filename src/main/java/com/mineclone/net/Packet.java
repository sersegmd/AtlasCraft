package com.mineclone.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Wire protocol: every packet is a length-prefixed payload whose first byte
 * is the opcode, followed by DataOutputStream-written fields (big-endian).
 * Chunk payloads reuse the save system's run-length encoding.
 *
 * W1 protocol bump (NET_PROTOCOL 4 -> 5): block/item ids on the wire went
 * from signed byte to UNSIGNED SHORT so the widened id space (>= 256)
 * travels intact. Same-version LAN works unchanged; a v4 client against a
 * v5 host is rejected at HELLO (protocol mismatch) by design.
 */
public final class Packet {
    private Packet() {}

    // ---- Client -> Server ----
    public static final int C_HELLO   = 1;  // protocol:int, name:utf
    public static final int C_POS     = 2;  // x,y,z:double, yaw,pitch:float
    public static final int C_BLOCK   = 3;  // x,y,z:int, id:ushort (W1: was byte)
    public static final int C_CHAT    = 4;  // msg:utf
    public static final int C_MOB_HIT = 5;  // mobId:long, dmg:int (A10: the
                                            // attacker's own weapon damage)
    public static final int C_RESPAWN = 6;  //
    public static final int C_CHUNK_REQ = 7; // cx,cz:int (A8: re-request a
                                             // chunk the client unloaded)
    public static final int C_CONTAINER_REQ = 8;  // x,y,z:int, kind:byte
    public static final int C_CONTAINER_SET = 9;  // x,y,z:int, kind:byte, slot:int,
                                                  // id:ushort, count:int, dmg:int (W1)

    // ---- Server -> Client ----
    public static final int S_WELCOME   = 10; // seed:long, dayTime:double, sx,sy,sz:double, yourId:long
    public static final int S_CHUNK     = 11; // cx,cz:int, rle
    public static final int S_BLOCK     = 12; // x,y,z:int, id:ushort (W1: was byte)
    public static final int S_CHAT      = 13; // name:utf, msg:utf
    public static final int S_TIME      = 14; // dayTime:double
    public static final int S_PLAYERS   = 15; // n:int; {id:long, name:utf, x,y,z:double, yaw,pitch:float, hp:int}
    public static final int S_MOBS      = 16; // n:int; {id:long, type:byte, x,y,z:double, yaw:float, hp:int}
    public static final int S_PLAYER_HP = 17; // id:long, hp:int
    public static final int S_BYE       = 18; // reason:utf
    public static final int S_CONTAINER = 19; // x,y,z:int, kind:byte, n:int;
                                              // {slot:int, id:ushort, count:int, dmg:int} x n (W1);
                                              // furnace kind adds burn, burnMax, cook:float

    // ---- Framing ------------------------------------------------------------

    public static void writeFrame(DataOutputStream out, byte[] payload) throws IOException {
        out.writeInt(payload.length);
        out.write(payload);
        out.flush();
    }

    public static byte[] readFrame(DataInputStream in) throws IOException {
        int len = in.readInt();
        if (len < 1 || len > 8_000_000) throw new IOException("Bad frame length " + len);
        byte[] buf = new byte[len];
        in.readFully(buf);
        return buf;
    }

    public static DataOutputStream writer(ByteArrayOutputStream bos) {
        return new DataOutputStream(bos);
    }

    public static DataInputStream reader(byte[] payload) {
        return new DataInputStream(new ByteArrayInputStream(payload));
    }

    // ---- Chunk payloads (RLE, same codec as the save file) -------------------
    // W1: short ids. Encoding always writes the v2 ("VXR2") payload; decoding
    // accepts both v2 and the legacy byte payload so a new client can still
    // decode a chunk from an old host (which is otherwise protocol-rejected).

    public static byte[] encodeChunk(short[] blocks) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(blocks.length / 8 + 64);
        try {
            DataOutputStream out = new DataOutputStream(bos);
            out.writeInt(com.mineclone.world.SaveManager.CHUNK_V2_MAGIC);
            com.mineclone.world.SaveManager.rleEncodeShorts(blocks, out);
        } catch (IOException e) {
            throw new RuntimeException(e); // ByteArrayOutputStream never throws
        }
        return bos.toByteArray();
    }

    /** Decodes a chunk payload (v2 short RLE or legacy byte RLE, widened). */
    public static short[] decodeChunk(DataInputStream in, int expectedLen) throws IOException {
        in.mark(8);
        int magic;
        try {
            magic = in.readInt();
        } catch (IOException e) {
            throw new IOException("Truncated chunk payload");
        }
        if (magic == com.mineclone.world.SaveManager.CHUNK_V2_MAGIC) {
            return com.mineclone.world.SaveManager.rleDecodeShorts(in, expectedLen);
        }
        in.reset();
        byte[] legacy = com.mineclone.world.SaveManager.rleDecode(in, expectedLen);
        short[] out = new short[legacy.length];
        for (int i = 0; i < legacy.length; i++) out[i] = (short) (legacy[i] & 0xFF);
        return out;
    }
}
