package com.mineclone.net;

import com.mineclone.Config;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * "Open to LAN" server embedded in the host game. One accept thread plus
 * one reader thread per client; all game state stays on the main thread
 * (pump() applies inbound events), so no locking around the world is
 * needed beyond the per-client synchronized writes.
 */
public final class Server {
    /** The host game provides world state and receives gameplay events. */
    public interface HostHook {
        com.mineclone.world.World world();
        double dayTime();
        double[] spawnPos();
        void onClientJoined(long id, String name);
        void onClientLeft(long id, String name);
        void onClientPos(long id, double x, double y, double z, float yaw, float pitch);
        /** Applies the block change to the authoritative world. Return false to reject. */
        boolean onBlockSet(long clientId, int x, int y, int z, int id);
        void onChat(long clientId, String name, String msg);
        void onMobHit(long mobId, long clientId, int damage);
        void onRespawn(long clientId);
        /** A7: client asks for a container snapshot (kind: 1 chest, 2 furnace). */
        void onContainerReq(long clientId, int x, int y, int z, int kind);
        /** A7: client edited one container slot; returns false when rejected. */
        boolean onContainerSet(long clientId, int x, int y, int z, int kind,
                               int slot, int id, int count, int dmg);
    }

    private final HostHook hook;
    private ServerSocket socket;
    private final ConcurrentLinkedQueue<Object> inbound = new ConcurrentLinkedQueue<>();
    private final List<RemoteClient> clients = new ArrayList<>();
    private double timeTimer = 0;
    public final int port;

    private final Object clientLock = new Object();
    private long idCounter = 0;

    // Decoded inbound events
    record PosEvent(long id, double x, double y, double z, float yaw, float pitch) {}
    record BlockEvent(long id, int x, int y, int z, int block) {}
    record ChatEvent(long id, String msg) {}
    record MobHitEvent(long id, long mobId, int damage) {}
    record RespawnEvent(long id) {}
    record ChunkReqEvent(long id, int cx, int cz) {}
    record ContainerReqEvent(long id, int x, int y, int z, int kind) {}
    record ContainerSetEvent(long id, int x, int y, int z, int kind, int slot,
                             int blockId, int count, int dmg) {}
    record LeftEvent(RemoteClient client) {}
    record HelloEvent(RemoteClient client) {}

    public Server(HostHook hook, int port) throws IOException {
        this.hook = hook;
        ServerSocket ss;
        try {
            ss = new ServerSocket(port, 8, InetAddress.getByName("0.0.0.0"));
        } catch (BindException e) {
            // busy port: fall back to an ephemeral one so hosting always works
            ss = new ServerSocket(0, 8, InetAddress.getByName("0.0.0.0"));
        }
        socket = ss;
        this.port = ss.getLocalPort();
        Thread accept = new Thread(this::acceptLoop, "mc-server-accept");
        accept.setDaemon(true);
        accept.start();
    }

    public boolean isRunning() {
        return socket != null && !socket.isClosed();
    }

    public List<RemoteClient> clients() {
        synchronized (clients) { return new ArrayList<>(clients); }
    }

    private RemoteClient byId(long id) {
        synchronized (clients) {
            for (RemoteClient rc : clients) {
                if (rc.id == id) return rc;
            }
        }
        return null;
    }

    private void acceptLoop() {
        while (socket != null && !socket.isClosed()) {
            try {
                Socket s = socket.accept();
                s.setTcpNoDelay(true);
                s.setKeepAlive(true);
                // The first frame must be HELLO; hold the client until it arrives.
                Thread reader = new Thread(() -> readLoop(s), "mc-client-reader");
                reader.setDaemon(true);
                reader.start();
            } catch (IOException e) {
                return; // socket closed
            }
        }
    }

    private void readLoop(Socket raw) {
        RemoteClient client = null;
        try {
            java.io.DataInputStream in = new java.io.DataInputStream(
                    new java.io.BufferedInputStream(raw.getInputStream()));
            // First frame: HELLO (assign identity here)
            byte[] hello = Packet.readFrame(in);
            DataInputStream hr = Packet.reader(hello);
            int op = hr.readUnsignedByte();
            if (op != Packet.C_HELLO) throw new IOException("Expected HELLO");
            int proto = hr.readInt();
            if (proto != Config.NET_PROTOCOL) throw new IOException("Protocol mismatch " + proto);
            String name = hr.readUTF();
            if (name.isBlank()) name = "Player";
            if (name.length() > 20) name = name.substring(0, 20);

            long id;
            synchronized (clientLock) {
                id = ++idCounter;
                client = new RemoteClient(id, raw, name);
                synchronized (clients) { clients.add(client); }
            }
            inbound.add(new HelloEvent(client));

            while (true) {
                byte[] frame = Packet.readFrame(in);
                DataInputStream r = Packet.reader(frame);
                int opcode = r.readUnsignedByte();
                switch (opcode) {
                    case Packet.C_POS -> {
                        double x = r.readDouble(), y = r.readDouble(), z = r.readDouble();
                        float yaw = r.readFloat(), pitch = r.readFloat();
                        inbound.add(new PosEvent(id, x, y, z, yaw, pitch));
                    }
                    case Packet.C_BLOCK -> {
                        int x = r.readInt(), y = r.readInt(), z = r.readInt();
                        int bid = r.readUnsignedShort();   // W1: widened id
                        inbound.add(new BlockEvent(id, x, y, z, bid));
                    }
                    case Packet.C_CHAT -> {
                        // E2: bound chat length and rate
                        String msg = r.readUTF();
                        if (client.chatBudget > 0) {
                            client.chatBudget--;
                            if (msg.length() > 256) msg = msg.substring(0, 256);
                            inbound.add(new ChatEvent(id, msg));
                        }
                    }
                    case Packet.C_MOB_HIT ->
                            inbound.add(new MobHitEvent(id, r.readLong(), r.readInt()));
                    case Packet.C_RESPAWN -> inbound.add(new RespawnEvent(id));
                    case Packet.C_CHUNK_REQ -> {
                        int cx = r.readInt(), cz = r.readInt();
                        inbound.add(new ChunkReqEvent(id, cx, cz));
                    }
                    case Packet.C_CONTAINER_REQ -> {
                        int x = r.readInt(), y = r.readInt(), z = r.readInt();
                        int kind = r.readUnsignedByte();
                        inbound.add(new ContainerReqEvent(id, x, y, z, kind));
                    }
                    case Packet.C_CONTAINER_SET -> {
                        int x = r.readInt(), y = r.readInt(), z = r.readInt();
                        int kind = r.readUnsignedByte();
                        int slot = r.readInt();
                        int bid = r.readUnsignedShort();   // W1: widened id
                        int cnt = r.readInt();
                        int dmg = r.readInt();
                        inbound.add(new ContainerSetEvent(id, x, y, z, kind, slot, bid, cnt, dmg));
                    }
                    default -> { /* unknown opcode: ignore for forward-compat */ }
                }
            }
        } catch (IOException e) {
            // disconnect (or never completed HELLO)
        }
        if (client != null) {
            inbound.add(new LeftEvent(client));
        }
    }

    /**
     * Called every frame by the host game: applies inbound events and
     * streams chunks + periodic state to clients. D3: dt is the REAL frame
     * time, not an assumed 1/60 (timers used to run 2.4x fast on 144 Hz). */
    public void pump(double dt) {
        if (socket == null || socket.isClosed()) return;
        if (dt <= 0 || dt > 1.0) dt = 1.0 / 60.0;

        // 1) inbound events
        Object ev;
        while ((ev = inbound.poll()) != null) {
            if (ev instanceof HelloEvent e) {
                double[] sp = hook.spawnPos();
                e.client.sendWelcome(hook.world().seed(), hook.dayTime(), sp[0], sp[1], sp[2]);
                hook.onClientJoined(e.client.id, e.client.name);
            } else if (ev instanceof PosEvent e) {
                RemoteClient rc = byId(e.id());
                if (rc != null) {
                    rc.x = e.x(); rc.y = e.y(); rc.z = e.z();
                    rc.yaw = e.yaw(); rc.pitch = e.pitch();
                    rc.hasPos = true;
                    hook.onClientPos(e.id(), e.x(), e.y(), e.z(), e.yaw(), e.pitch());
                }
            } else if (ev instanceof BlockEvent e) {
                // E1: reject edits from far outside vanilla reach
                RemoteClient src = byId(e.id());
                boolean inReach = false;
                if (src != null && src.hasPos) {
                    double dx = (e.x() + 0.5) - src.x, dy = (e.y() + 0.5) - src.y,
                            dz = (e.z() + 0.5) - src.z;
                    inReach = Math.sqrt(dx * dx + dy * dy + dz * dz)
                            <= Config.REACH + 2.0;
                }
                boolean applied = inReach && hook.onBlockSet(e.id(), e.x(), e.y(), e.z(), e.block());
                // slack = REACH + 2: tolerates position-packet latency on a
                // moving player while still rejecting far-range edits
                if (!applied && src != null) {
                    System.out.println("[server] rejected far edit from " + src.name
                            + " at " + e.x() + "," + e.y() + "," + e.z());
                }
                if (applied) broadcastBlock(e.x(), e.y(), e.z(), e.block());
            } else if (ev instanceof ChatEvent e) {
                RemoteClient rc = byId(e.id());
                if (rc != null) hook.onChat(e.id(), rc.name, e.msg());
            } else if (ev instanceof MobHitEvent e) {
                hook.onMobHit(e.mobId(), e.id(), e.damage());
            } else if (ev instanceof RespawnEvent e) {
                hook.onRespawn(e.id());
            } else if (ev instanceof ChunkReqEvent e) {
                // A8: the client unloaded this chunk and asks again - clear the
                // "already sent" mark and push a fresh copy if we have it.
                RemoteClient rc = byId(e.id());
                if (rc != null) {
                    rc.sentChunks.remove(RemoteClient.ChunkKey.make(e.cx(), e.cz()));
                    com.mineclone.world.Chunk c = hook.world().getChunk(e.cx(), e.cz());
                    if (c != null) rc.sendChunk(e.cx(), e.cz(), c);
                }
            } else if (ev instanceof ContainerReqEvent e) {
                hook.onContainerReq(e.id(), e.x(), e.y(), e.z(), e.kind());
            } else if (ev instanceof ContainerSetEvent e) {
                boolean applied = hook.onContainerSet(e.id(), e.x(), e.y(), e.z(),
                        e.kind(), e.slot(), e.blockId(), e.count(), e.dmg());
                if (applied) broadcastContainer(e.x(), e.y(), e.z(), e.kind());
            } else if (ev instanceof LeftEvent e) {
                synchronized (clients) { clients.remove(e.client); }
                hook.onClientLeft(e.client.id, e.client.name);
                e.client.kill();
            }
        }

        // 2) chunk streaming per client
        for (RemoteClient rc : clients()) {
            // E1: refill per-second event budgets
            rc.blockBudget = Math.min(24, rc.blockBudget + 1);
            rc.chatBudget = Math.min(6, rc.chatBudget + 1);
            rc.chunkSendTimer -= dt;
            if (rc.hasPos && rc.chunkSendTimer <= 0) {
                rc.chunkSendTimer = 0.1;
                sendMissingChunks(rc);
            }
        }

        // 3) periodic time broadcast
        timeTimer -= dt;
        if (timeTimer <= 0) {
            timeTimer = Config.NET_TIME_INTERVAL;
            broadcastTime();
        }
    }

    private void sendMissingChunks(RemoteClient rc) {
        int pcx = (int) Math.floor(rc.x / 16);
        int pcz = (int) Math.floor(rc.z / 16);
        int R = Config.NET_CHUNK_RADIUS;
        List<int[]> missing = new ArrayList<>();
        for (int dx = -R; dx <= R; dx++) {
            for (int dz = -R; dz <= R; dz++) {
                if (dx * dx + dz * dz > R * R + R) continue;
                int cx = pcx + dx, cz = pcz + dz;
                if (rc.sentChunks.contains(RemoteClient.ChunkKey.make(cx, cz))) continue;
                if (hook.world().getChunk(cx, cz) == null) continue;
                missing.add(new int[] {cx, cz, dx * dx + dz * dz});
            }
        }
        missing.sort(Comparator.comparingInt(a -> a[2]));
        for (int i = 0; i < missing.size() && i < Config.NET_CHUNKS_PER_PUMP; i++) {
            int cx = missing.get(i)[0], cz = missing.get(i)[1];
            rc.sendChunk(cx, cz, hook.world().getChunk(cx, cz));
        }
        if (missing.isEmpty() && rc.sentChunks.size() > 4000) rc.sentChunks.clear();
    }

    // ---- Broadcasts (called by the host game) --------------------------------

    public void broadcastBlock(int x, int y, int z, int id) {
        for (RemoteClient rc : clients()) rc.sendBlockSet(x, y, z, id);
    }

    public void broadcastChat(String name, String msg) {
        for (RemoteClient rc : clients()) rc.sendChat(name, msg);
    }

    /** A7: pushes the current contents of one container to every client. */
    public void broadcastContainer(int x, int y, int z, int kind) {
        com.mineclone.world.World w = hook.world();
        if (kind == 2) {
            com.mineclone.world.World.FurnaceState f = w.furnaceAt(x, y, z);
            com.mineclone.inventory.ItemStack[] slots = {f.input, f.fuel, f.output};
            for (RemoteClient rc : clients())
                rc.sendContainer(x, y, z, kind, slots, f.burnSeconds, f.burnMax, f.cookSeconds);
        } else {
            com.mineclone.inventory.ItemStack[] slots = w.chestAt(x, y, z);
            for (RemoteClient rc : clients())
                rc.sendContainer(x, y, z, kind, slots, 0, 0, 0);
        }
    }

    public void broadcastMobs(List<MobState> mobs) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(32 + mobs.size() * 48);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_MOBS);
            w.writeInt(mobs.size());
            for (MobState m : mobs) {
                w.writeLong(m.id());
                w.writeByte(m.type());
                w.writeDouble(m.x()); w.writeDouble(m.y()); w.writeDouble(m.z());
                w.writeFloat(m.yaw());
                w.writeInt(m.hp());
            }
            byte[] payload = bos.toByteArray();
            for (RemoteClient rc : clients()) rc.send(payload);
        } catch (IOException ignored) {}
    }

    /** One player's hp change (used for zombie attacks on remote clients). */
    public void sendPlayerHp(long playerId, int hp) {
        for (RemoteClient rc : clients()) rc.sendPlayerHp(playerId, hp);
    }

    /** Full player list snapshot; the host itself is player id 0. */
    public void broadcastPlayers(String hostName, double hx, double hy, double hz,
                                 float hyaw, float hpitch, int hostHp) {
        List<RemoteClient> all = clients();
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64 + all.size() * 80);
            DataOutputStream w = Packet.writer(bos);
            w.writeByte(Packet.S_PLAYERS);
            w.writeInt(all.size() + 1);
            w.writeLong(0L);
            w.writeUTF(hostName);
            w.writeDouble(hx); w.writeDouble(hy); w.writeDouble(hz);
            w.writeFloat(hyaw); w.writeFloat(hpitch);
            w.writeInt(hostHp);
            for (RemoteClient rc : all) {
                w.writeLong(rc.id);
                w.writeUTF(rc.name);
                w.writeDouble(rc.x); w.writeDouble(rc.y); w.writeDouble(rc.z);
                w.writeFloat(rc.yaw); w.writeFloat(rc.pitch);
                w.writeInt(rc.hp);
            }
            byte[] payload = bos.toByteArray();
            for (RemoteClient rc : all) rc.send(payload);
        } catch (IOException ignored) {}
    }

    public void broadcastTime() {
        double t = hook.dayTime();
        for (RemoteClient rc : clients()) rc.sendTime(t);
    }

    public void kickAll(String reason) {
        for (RemoteClient rc : clients()) {
            rc.sendBye(reason);
            rc.kill();
        }
        synchronized (clients) { clients.clear(); }
        if (socket != null && !socket.isClosed()) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** Immutable mob state for broadcast. */
    public record MobState(long id, byte type, double x, double y, double z, float yaw, int hp) {}
}
