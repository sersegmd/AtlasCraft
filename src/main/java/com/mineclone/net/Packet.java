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
 */
public final class Packet {
    private Packet() {}

    // ---- Client -> Server ----
    public static final int C_HELLO   = 1;  // protocol:int, name:utf
    public static final int C_POS     = 2;  // x,y,z:double, yaw,pitch:float
    public static final int C_BLOCK   = 3;  // x,y,z:int, id:byte
    public static final int C_CHAT    = 4;  // msg:utf
    public static final int C_MOB_HIT = 5;  // mobId:long
    public static final int C_RESPAWN = 6;  //

    // ---- Server -> Client ----
    public static final int S_WELCOME   = 10; // seed:long, dayTime:double, sx,sy,sz:double, yourId:long
    public static final int S_CHUNK     = 11; // cx,cz:int, rle
    public static final int S_BLOCK     = 12; // x,y,z:int, id:byte
    public static final int S_CHAT      = 13; // name:utf, msg:utf
    public static final int S_TIME      = 14; // dayTime:double
    public static final int S_PLAYERS   = 15; // n:int; {id:long, name:utf, x,y,z:double, yaw,pitch:float, hp:int}
    public static final int S_MOBS      = 16; // n:int; {id:long, type:byte, x,y,z:double, yaw:float, hp:int}
    public static final int S_PLAYER_HP = 17; // id:long, hp:int
    public static final int S_BYE       = 18; // reason:utf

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

    public static byte[] encodeChunk(byte[] blocks) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(blocks.length / 8 + 64);
        try {
            com.mineclone.world.SaveManager.rleEncode(blocks, new DataOutputStream(bos));
        } catch (IOException e) {
            throw new RuntimeException(e); // ByteArrayOutputStream never throws
        }
        return bos.toByteArray();
    }

    public static byte[] decodeChunk(DataInputStream in, int expectedLen) throws IOException {
        return com.mineclone.world.SaveManager.rleDecode(in, expectedLen);
    }
}
