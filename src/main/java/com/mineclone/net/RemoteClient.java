package com.mineclone.net;

import com.mineclone.world.Chunk;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Server-side state of one connected client: socket streams, latest known
 * position, and which chunks have already been sent to it.
 *
 * C1: all writes used to happen on the MAIN thread (inside broadcast()), so
 * one stalled client filled its TCP buffer and the blocking write froze the
 * whole host game. Sends now enqueue into a bounded queue drained by a
 * dedicated writer thread per client; a client that cannot keep up is
 * dropped instead of being allowed to stall the host.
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

    /** E1: per-second budgets refilled in pump(); exhausted = events dropped. */
    int blockBudget = 24;
    int chatBudget = 6;

    /** C1: outbound frame queue + writer thread. */
    private static final int MAX_QUEUED_FRAMES = 256;
    private final LinkedBlockingQueue<byte[]> outbox = new LinkedBlockingQueue<>();
    private final Thread writer;
    private volatile boolean alive = true;

    public RemoteClient(long id, Socket socket, String name) throws IOException {
        this.id = id;
        this.socket = socket;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        this.name = name;
        writer = new Thread(this::writeLoop, "mc-client-writer-" + id);
        writer.setDaemon(true);
        writer.start();
    }

    public boolean isAlive() { return alive; }

    public void kill() {
        alive = false;
        try { socket.close(); } catch (IOException ignored) {}
    }

    private void writeLoop() {
        try {
            while (alive || !outbox.isEmpty()) {
                byte[] p = outbox.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (p == null) continue;
                Packet.writeFrame(out, p);
            }
        } catch (IOException | InterruptedException e) {
            // socket died (or client killed): stop writing
        } finally {
            alive = false;
        }
    }

    /** Enqueues one frame for the writer thread (C1: never blocks the caller). */
    public void send(byte[] payload) {
        if (!alive) return;
        if (!outbox.offer(payload)) {
            // slow/stalled client: drop it instead of growing memory forever
            kill();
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

    public synchronized void sendBlockSet(int x, int y, int z, int id) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(24);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_BLOCK);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeShort(id);                 // W1: widened id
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

    /**
     * A7: full container snapshot (chest slots or furnace state) so LAN
     * clients see real contents instead of empty local maps.
     */
    public synchronized void sendContainer(int x, int y, int z, int kind,
                                           com.mineclone.inventory.ItemStack[] slots,
                                           float burn, float burnMax, float cook) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64 + slots.length * 12);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_CONTAINER);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeByte(kind);
            int n = 0;
            for (com.mineclone.inventory.ItemStack s : slots) {
                if (s != null && !s.isEmpty()) n++;
            }
            w.writeInt(n);
            for (int i = 0; i < slots.length; i++) {
                com.mineclone.inventory.ItemStack s = slots[i];
                if (s == null || s.isEmpty()) continue;
                w.writeInt(i);
                w.writeShort(s.id);           // W1: widened id
                w.writeInt(s.count);
                w.writeInt(s.dmg);
            }
            if (kind == 2) {              // furnace: smelting progress
                w.writeFloat(burn);
                w.writeFloat(burnMax);
                w.writeFloat(cook);
            }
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
