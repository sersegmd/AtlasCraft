package com.mineclone.net;

import com.mineclone.world.Chunk;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;

/**
 * Server-side state of one connected client: socket streams, latest known
 * position, and which chunks have already been sent to it. All writes go
 * through synchronized send methods (called from the main thread only);
 * the reader thread only parses frames and queues decoded events.
 */
public final class RemoteClient {
    public final long id;
    public final Socket socket;
    public final DataInputStream in;
    public final DataOutputStream out;
    public final String name;

    public double x, y, z;
    public float yaw, pitch;
    public int hp = 20;
    public boolean hasPos = false;

    final java.util.Set<Long> sentChunks = new java.util.HashSet<>();
    double chunkSendTimer = 0;

    private volatile boolean alive = true;

    public RemoteClient(long id, Socket socket, String name) throws IOException {
        this.id = id;
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        this.name = name;
    }

    public boolean isAlive() { return alive; }

    public void kill() {
        alive = false;
        try { socket.close(); } catch (IOException ignored) {}
    }

    public synchronized void send(byte[] payload) {
        if (!alive) return;
        try {
            Packet.writeFrame(out, payload);
        } catch (IOException e) {
            alive = false;
        }
    }

    public synchronized void sendWelcome(long seed, double dayTime, double sx, double sy, double sz) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_WELCOME);
            w.writeLong(seed);
            w.writeDouble(dayTime);
            w.writeDouble(sx); w.writeDouble(sy); w.writeDouble(sz);
            w.writeLong(id);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public synchronized void sendChunk(int cx, int cz, Chunk c) {
        try {
            byte[] rle = Packet.encodeChunk(c.blocks);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(rle.length + 16);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_CHUNK);
            w.writeInt(cx);
            w.writeInt(cz);
            w.write(rle);
            send(bos.toByteArray());
            sentChunks.add(ChunkKey.make(cx, cz));
        } catch (IOException ignored) {}
    }

    public synchronized void sendBlockSet(int x, int y, int z, byte id) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(24);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_BLOCK);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeByte(id);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public synchronized void sendChat(String from, String msg) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_CHAT);
            w.writeUTF(from);
            w.writeUTF(msg);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public synchronized void sendTime(double dayTime) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_TIME);
            w.writeDouble(dayTime);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public synchronized void sendPlayerHp(long playerId, int hp) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_PLAYER_HP);
            w.writeLong(playerId);
            w.writeInt(hp);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public synchronized void sendBye(String reason) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_BYE);
            w.writeUTF(reason);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    /** Chunk key helper shared by server internals. */
    public static final class ChunkKey {
        static long make(int cx, int cz) {
            return ((long) (cx & 0xFFFFFFFFL) << 32) | (cz & 0xFFFFFFFFL);
        }
    }
}
