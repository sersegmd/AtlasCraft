package com.mineclone.net;

import com.mineclone.Config;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Client-side connection to a host game. A reader thread parses frames
 * into decoded events; pump() applies them on the main thread. Gameplay
 * messages (position, block changes, chat, hits) are sent from the main
 * thread through synchronized methods.
 */
public final class NetClient {
    /** The game implements this to apply server state. */
    public interface ClientHook {
        void onWelcome(long seed, double dayTime, double sx, double sy, double sz, long myId);
        void onChunk(int cx, int cz, short[] blocks);
        void onBlockSet(int x, int y, int z, int id);
        void onChat(String name, String msg);
        void onTime(double dayTime);
        void onPlayers(List<PlayerState> players);
        void onMobs(List<MobSnapshot> mobs);
        void onPlayerHp(long id, int hp);
        void onBye(String reason);
        void onDisconnected(String reason);
        /** A7: server pushed the real contents of a chest/furnace. */
        default void onContainer(int x, int y, int z, int kind,
                                 com.mineclone.inventory.ItemStack[] slots,
                                 float burn, float burnMax, float cook) {}
    }

    public record PlayerState(long id, String name, double x, double y, double z,
                              float yaw, float pitch, int hp) {}
    public record MobSnapshot(long id, byte type, double x, double y, double z, float yaw, int hp) {}

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final ClientHook hook;
    private final String name;
    private final ConcurrentLinkedQueue<Object> inbound = new ConcurrentLinkedQueue<>();
    /** C1: outbound frames are drained by a writer thread so a slow host
     *  can never block the client's game loop inside send(). */
    private final java.util.concurrent.LinkedBlockingQueue<byte[]> outbox =
            new java.util.concurrent.LinkedBlockingQueue<>();
    private final Thread writer;
    private volatile boolean alive = true;
    public final long connectedAt = System.currentTimeMillis();

    private record RawFrame(byte[] data) {}
    record Disconnected(String reason) {}

    public static NetClient connect(String host, int port, String name, ClientHook hook)
            throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.connect(new InetSocketAddress(host, port), 8000);
        return new NetClient(s, name, hook);
    }

    private NetClient(Socket socket, String name, ClientHook hook) throws IOException {
        this.socket = socket;
        this.name = name;
        this.hook = hook;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

        // send HELLO immediately
        ByteArrayOutputStream bos = new ByteArrayOutputStream(48);
        DataOutputStream w = Packet.writer(bos);
        w.writeByte(Packet.C_HELLO);
        w.writeInt(Config.NET_PROTOCOL);
        w.writeUTF(name);
        Packet.writeFrame(out, bos.toByteArray());

        writer = new Thread(this::writeLoop, "mc-net-client-writer");
        writer.setDaemon(true);
        writer.start();

        Thread reader = new Thread(this::readLoop, "mc-net-client");
        reader.setDaemon(true);
        reader.start();
    }

    /** C1: drains the outbox on its own thread. */
    private void writeLoop() {
        try {
            while (alive || !outbox.isEmpty()) {
                byte[] p = outbox.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (p == null) continue;
                Packet.writeFrame(out, p);
            }
        } catch (IOException | InterruptedException e) {
            // socket died or client closed
        } finally {
            alive = false;
        }
    }

    public boolean isAlive() { return alive; }

    private void readLoop() {
        try {
            while (alive) {
                inbound.add(new RawFrame(Packet.readFrame(in)));
            }
        } catch (IOException e) {
            if (alive) inbound.add(new Disconnected("Connection lost"));
        }
    }

    /** Called every frame on the main thread: applies queued server messages. */
    public void pump() {
        Object ev;
        while ((ev = inbound.poll()) != null) {
            if (ev instanceof Disconnected d) {
                alive = false;
                hook.onDisconnected(d.reason());
                continue;
            }
            byte[] frame = ((RawFrame) ev).data();
            try {
                DataInputStream r = Packet.reader(frame);
                int op = r.readUnsignedByte();
                switch (op) {
                    case Packet.S_WELCOME -> {
                        long seed = r.readLong();
                        double dayTime = r.readDouble();
                        double sx = r.readDouble(), sy = r.readDouble(), sz = r.readDouble();
                        long myId = r.readLong();
                        hook.onWelcome(seed, dayTime, sx, sy, sz, myId);
                    }
                    case Packet.S_CHUNK -> {
                        int cx = r.readInt(), cz = r.readInt();
                        // match the CURRENT world height (the old hardcoded
                        // 16*96*16 broke streaming when WORLD_HEIGHT grew)
                        short[] blocks = Packet.decodeChunk(r,
                                com.mineclone.world.Chunk.SIZE
                                * com.mineclone.world.Chunk.HEIGHT
                                * com.mineclone.world.Chunk.SIZE);
                        hook.onChunk(cx, cz, blocks);
                    }
                    case Packet.S_BLOCK -> {
                        int x = r.readInt(), y = r.readInt(), z = r.readInt();
                        int id = r.readUnsignedShort();   // W1: widened id
                        hook.onBlockSet(x, y, z, id);
                    }
                    case Packet.S_CHAT -> {
                        String from = r.readUTF();
                        String msg = r.readUTF();
                        hook.onChat(from, msg);
                    }
                    case Packet.S_TIME -> hook.onTime(r.readDouble());
                    case Packet.S_PLAYERS -> {
                        int n = r.readInt();
                        List<PlayerState> ps = new ArrayList<>(n);
                        for (int i = 0; i < n; i++) {
                            long id = r.readLong();
                            String pname = r.readUTF();
                            double x = r.readDouble(), y = r.readDouble(), z = r.readDouble();
                            float yaw = r.readFloat(), pitch = r.readFloat();
                            int hp = r.readInt();
                            ps.add(new PlayerState(id, pname, x, y, z, yaw, pitch, hp));
                        }
                        hook.onPlayers(ps);
                    }
                    case Packet.S_MOBS -> {
                        int n = r.readInt();
                        List<MobSnapshot> ms = new ArrayList<>(n);
                        for (int i = 0; i < n; i++) {
                            long id = r.readLong();
                            byte type = r.readByte();
                            double x = r.readDouble(), y = r.readDouble(), z = r.readDouble();
                            float yaw = r.readFloat();
                            int hp = r.readInt();
                            ms.add(new MobSnapshot(id, type, x, y, z, yaw, hp));
                        }
                        hook.onMobs(ms);
                    }
                    case Packet.S_PLAYER_HP -> {
                        long id = r.readLong();
                        int hp = r.readInt();
                        hook.onPlayerHp(id, hp);
                    }
                    case Packet.S_BYE -> {
                        hook.onBye(r.readUTF());
                        alive = false;
                    }
                    case Packet.S_CONTAINER -> {
                        int x = r.readInt(), y = r.readInt(), z = r.readInt();
                        int kind = r.readUnsignedByte();
                        int n = r.readInt();
                        com.mineclone.inventory.ItemStack[] slots =
                                kind == 2
                                        ? new com.mineclone.inventory.ItemStack[3]
                                        : new com.mineclone.inventory.ItemStack[27];
                        java.util.Arrays.fill(slots, com.mineclone.inventory.ItemStack.EMPTY);
                        for (int i = 0; i < n; i++) {
                            int slot = r.readInt();
                            int sid = r.readUnsignedShort();   // W1: widened id
                            int cnt = r.readInt();
                            int dmg = r.readInt();
                            if (slot >= 0 && slot < slots.length && sid != 0 && cnt > 0) {
                                slots[slot] = new com.mineclone.inventory.ItemStack(sid, cnt, dmg);
                            }
                        }
                        float burn = 0, burnMax = 0, cook = 0;
                        if (kind == 2) {
                            burn = r.readFloat();
                            burnMax = r.readFloat();
                            cook = r.readFloat();
                        }
                        hook.onContainer(x, y, z, kind, slots, burn, burnMax, cook);
                    }
                    default -> { /* forward-compat: ignore */ }
                }
            } catch (IOException e) {
                alive = false;
                hook.onDisconnected("Protocol error: " + e.getMessage());
            }
        }
    }

    // ---- Sends ---------------------------------------------------------------

    /** Enqueues a frame for the writer thread (C1: never blocks the caller). */
    private void send(byte[] payload) {
        if (!alive) return;
        outbox.offer(payload);
    }

    public void sendPos(double x, double y, double z, float yaw, float pitch) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(56);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_POS);
            w.writeDouble(x); w.writeDouble(y); w.writeDouble(z);
            w.writeFloat(yaw); w.writeFloat(pitch);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendBlock(int x, int y, int z, int id) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(24);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_BLOCK);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeShort(id);                 // W1: widened id
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendChat(String msg) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_CHAT);
            w.writeUTF(msg);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendMobHit(long mobId, int damage) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(20);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_MOB_HIT);
            w.writeLong(mobId);
            w.writeInt(damage);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    /** A8: asks the server to (re)send one chunk after unloading it. */
    public void sendChunkReq(int cx, int cz) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(13);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_CHUNK_REQ);
            w.writeInt(cx);
            w.writeInt(cz);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    /** A7: asks the server for the current contents of a container. */
    public void sendContainerReq(int x, int y, int z, int kind) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(17);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_CONTAINER_REQ);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeByte(kind);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    /** A7: pushes one local slot edit to the authoritative host. */
    public void sendContainerSet(int x, int y, int z, int kind, int slot,
                                 com.mineclone.inventory.ItemStack s) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(24);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_CONTAINER_SET);
            w.writeInt(x); w.writeInt(y); w.writeInt(z);
            w.writeByte(kind);
            w.writeInt(slot);
            boolean empty = s == null || s.isEmpty();
            w.writeShort(empty ? 0 : s.id);   // W1: widened id
            w.writeInt(empty ? 0 : s.count);
            w.writeInt(empty ? 0 : s.dmg);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void sendRespawn() {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(4);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.C_RESPAWN);
            send(bos.toByteArray());
        } catch (IOException ignored) {}
    }

    public void close() {
        alive = false;
        try { socket.close(); } catch (IOException ignored) {}
        writer.interrupt();
    }
}
