package com.mineclone.world;

import com.mineclone.Config;
import com.mineclone.entity.Boat;
import com.mineclone.entity.Mob;
import com.mineclone.entity.PillagerBolt;
import com.mineclone.entity.SnowballEntity;
import com.mineclone.entity.WitherSkullEntity;
import com.mineclone.util.Events;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * R3-A facade: natural spawning for the new mobs (horse, cat, bee, dolphin,
 * axolotl, camel, llama, golems, pillager patrols) + raid wave scheduling +
 * buildable-golem / wither altar detection on pumpkin / skull placement.
 * Called from {@link WorldSystems} every world tick and on block changes.
 *
 * This class also owns the fixed-step ticking of the R3-A self-owned
 * entities (boats, snowballs, wither skulls, pillager bolts) and the LEAD
 * pull physics, so none of them need a Game.java update hook.
 *
 * Session-only state (never saved): raid state machine, honey levels,
 * spawn caps. Sound/toast/player-position access goes through the sink
 * hooks below, which Game.java wires with one line each (see the R3-A
 * report's GAME INTEGRATION PATCHES); everything is null-safe so headless
 * tests run silently.
 */
public final class MobSpawns {
    private MobSpawns() {}

    // ---- Game-wired hooks (null-safe) -----------------------------------------

    /** Plays a registered 3D sound pool at a world position. */
    public interface SoundSink {
        void play(String name, float volume, double x, double y, double z);
    }

    /** Wired by Game: {@code MobSpawns.soundSink = (n,v,x,y,z) -> sound.play3D(...)} */
    public static volatile SoundSink soundSink;

    /** Wired by Game: {@code MobSpawns.toastSink = this::toast;} */
    public static volatile java.util.function.Consumer<String> toastSink;

    /** Wired by Game: returns the local player's hand position for holder id 0. */
    public static volatile java.util.function.LongFunction<double[]> leadPosSink;

    /** Wired by Game each frame (0..1 through the day) + player focus. */
    public static volatile double dayPhase = 0.5;
    public static volatile double focusX = 0.5, focusY = 80, focusZ = 0.5;

    /** Sound helper (safe everywhere; silent without the Game sink). */
    public static void play(String name, float volume, double x, double y, double z) {
        SoundSink s = soundSink;
        if (s != null) s.play(name, volume, x, y, z);
    }

    /** Toast helper (safe everywhere; silent without the Game sink). */
    public static void toast(String message) {
        java.util.function.Consumer<String> s = toastSink;
        if (s != null) s.accept(message);
    }

    /** Lead-holder hand position (Game supplies the local player, id 0). */
    public static double[] leadPos(long holderId) {
        java.util.function.LongFunction<double[]> s = leadPosSink;
        return s != null ? s.apply(holderId) : null;
    }

    // ---- Pending mob handoff (Game drains into its mob list) ------------------

    /** Mobs spawned by this manager; Game drains each frame (patch line). */
    public static final List<Mob> PENDING_SPAWNS =
            java.util.Collections.synchronizedList(new ArrayList<>());

    /** Atomically returns (and clears) the mobs waiting to enter the world. */
    public static List<Mob> drainPendingSpawns() {
        synchronized (PENDING_SPAWNS) {
            if (PENDING_SPAWNS.isEmpty()) return List.of();
            List<Mob> out = new ArrayList<>(PENDING_SPAWNS);
            PENDING_SPAWNS.clear();
            return out;
        }
    }

    // ---- Bee hive honey levels (session map; vanilla 0..5) ---------------------

    private static final HashMap<Long, Integer> HONEY = new HashMap<>();

    private static long honeyKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    /** A pollinating bee deposited nectar: honey level +1 (max 5). */
    public static void addHoney(int x, int y, int z) {
        HONEY.merge(honeyKey(x, y, z), 1, Integer::sum);
    }

    /** Current honey level of the hive cell (0 when unvisited). */
    public static int honeyAt(int x, int y, int z) {
        return HONEY.getOrDefault(honeyKey(x, y, z), 0);
    }

    // ---- World tick driver ------------------------------------------------------

    private static long tickCount = 0;
    private static int dayCount = 1;
    private static double lastPhase = 0.5;
    private static int patrolCooldown = 0;
    private static boolean constructionBusy = false;

    /** Called ~60x per second of live gameplay. Must be cheap. */
    public static void onWorldTick(World w) {
        tickCount++;
        currentWorld = w;

        // R3-A self-owned entities tick on a fixed 60 Hz step
        Boat.updateAll(w, Boat.FIXED_DT);
        SnowballEntity.updateAll(w, Boat.FIXED_DT);
        PillagerBolt.updateAll(w, Boat.FIXED_DT);
        WitherSkullEntity.updateAll(w, Boat.FIXED_DT);

        // day counting for patrol gating (Game publishes dayPhase)
        double phase = dayPhase;
        if (lastPhase > 0.8 && phase < 0.2) dayCount++;
        lastPhase = phase;

        if (tickCount % 4 == 0) tickLeads(w);
        if (tickCount % 10 == 0) captainWatch();
        if (tickCount % 20 == 0) raidTick(w);
        if (tickCount % 40 == 0) naturalSpawns(w);
        if (patrolCooldown > 0) patrolCooldown--;
    }

    /** Called when the block at (x,y,z) changed and neighbours re-evaluate.
     *  Golem/altar construction checks key off the placed id (pumpkin, jack
     *  o'lantern, wither skull). */
    public static void onNeighborChanged(World w, int x, int y, int z) {
        if (constructionBusy) return;      // setBlock consumption recursion guard
        int placed = w.getBlock(x, y, z);
        try {
            if (placed == Block.PUMPKIN || placed == Block.JACK_O_LANTERN) {
                trySpawnGolem(w, x, y, z, placed);
            } else if (placed == Block.WITHER_SKULL) {
                tryWitherAltar(w, x, y, z);
            }
        } finally {
            constructionBusy = false;
        }
    }

    // ---- Buildable golems -------------------------------------------------------

    /** Iron golem: pumpkin head over a 3-wide iron torso row + iron legs. */
    private static void trySpawnGolem(World w, int x, int y, int z, int placed) {
        // snow golem: 2 snow blocks below the pumpkin
        if (w.getBlock(x, y - 1, z) == Block.SNOW_BLOCK
                && w.getBlock(x, y - 2, z) == Block.SNOW_BLOCK) {
            consumeGolem(w, new int[][] {{x, y, z}, {x, y - 1, z}, {x, y - 2, z}});
            queueMob(new Mob(Mob.Type.SNOW_GOLEM, nextId++, x + 0.5, y - 1, z + 0.5));
            toast("Snow golem constructed!");
            return;
        }
        // iron golem: arms at (x±1, y-1), torso (x, y-1), legs (x, y-2)
        if (w.getBlock(x - 1, y - 1, z) == Block.IRON_BLOCK
                && w.getBlock(x + 1, y - 1, z) == Block.IRON_BLOCK
                && w.getBlock(x, y - 1, z) == Block.IRON_BLOCK
                && w.getBlock(x, y - 2, z) == Block.IRON_BLOCK) {
            consumeGolem(w, new int[][] {
                    {x, y, z}, {x - 1, y - 1, z}, {x, y - 1, z}, {x + 1, y - 1, z},
                    {x, y - 2, z}});
            queueMob(new Mob(Mob.Type.IRON_GOLEM, nextId++, x + 0.5, y - 1, z + 0.5));
            play("golem_attack", 1.0f, x + 0.5, y - 1, z + 0.5);
            toast("Iron golem constructed!");
        }
    }

    /** Wither altar: 3 skulls in a row over 4 soul sand in a T. */
    private static void tryWitherAltar(World w, int x, int y, int z) {
        for (int cx = x - 1; cx <= x + 1; cx++) {
            if (!skullRow(w, cx, y, z)) continue;
            // souls sand row under the skulls + center column
            if (w.getBlock(cx - 1, y - 1, z) == Block.SOUL_SAND
                    && w.getBlock(cx, y - 1, z) == Block.SOUL_SAND
                    && w.getBlock(cx + 1, y - 1, z) == Block.SOUL_SAND
                    && w.getBlock(cx, y - 2, z) == Block.SOUL_SAND) {
                consumeGolem(w, new int[][] {
                        {cx - 1, y, z}, {cx, y, z}, {cx + 1, y, z},
                        {cx - 1, y - 1, z}, {cx, y - 1, z}, {cx + 1, y - 1, z},
                        {cx, y - 2, z}});
                Mob wither = new Mob(Mob.Type.WITHER, nextId++, cx + 0.5, y - 1, z + 0.5);
                queueMob(wither);
                play("wither_spawn", 1.3f, cx + 0.5, y - 1, z + 0.5);
                toast("The Wither has awakened!");
                return;
            }
        }
    }

    private static boolean skullRow(World w, int cx, int y, int z) {
        return w.getBlock(cx - 1, y, z) == Block.WITHER_SKULL
                && w.getBlock(cx, y, z) == Block.WITHER_SKULL
                && w.getBlock(cx + 1, y, z) == Block.WITHER_SKULL;
    }

    /** Consumes the construction blocks (recursion-safe via the busy flag). */
    private static void consumeGolem(World w, int[][] cells) {
        constructionBusy = true;
        for (int[] c : cells) {
            w.setBlock(c[0], c[1], c[2], Block.AIR);
        }
    }

    private static void queueMob(Mob m) {
        PENDING_SPAWNS.add(m);
        Events.fire(com.mineclone.util.Events.Type.ENTITY_SPAWNED, m.type.name());
    }

    private static long nextId = 9000;

    // ---- Leads ------------------------------------------------------------------

    /** Pulls led mobs toward their holder and chains llama caravans. */
    private static void tickLeads(World w) {
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            List<Mob> ledLlamas = new ArrayList<>();
            for (Mob m : live) {
                if (m.dead || m.dying) continue;
                if (m.leadHolderId >= 0) {
                    double[] hand = leadPos(m.leadHolderId);
                    if (hand == null) continue;
                    double dx = hand[0] - m.x, dy = hand[1] - m.y, dz = hand[2] - m.z;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (dist > 12.0) {
                        m.leadHolderId = -1;      // the lead snaps
                        continue;
                    }
                    if (dist > 6.0) {
                        double pull = Math.min(4.0, dist * 1.2);
                        m.vx += dx / dist * pull * 0.1;
                        m.vz += dz / dist * pull * 0.1;
                        if (dy > 1.5) m.vy += 0.3;
                    }
                    if (m.type == Mob.Type.LLAMA) ledLlamas.add(m);
                }
            }
            // llama caravan: unled llamas trail the nearest led llama
            for (Mob m : live) {
                if (m.dead || m.dying || m.type != Mob.Type.LLAMA
                        || m.leadHolderId >= 0 || m.leadTargetId >= 0) continue;
                Mob leader = null;
                double best = 12.0;
                for (Mob l : ledLlamas) {
                    double d = Math.hypot(l.x - m.x, l.z - m.z);
                    if (d < best) { best = d; leader = l; }
                }
                if (leader != null) m.leadTargetId = leader.netId;
            }
            for (Mob m : live) {
                if (m.dead || m.dying || m.leadTargetId < 0) continue;
                Mob leader = null;
                for (Mob l : live) {
                    if (l.netId == m.leadTargetId && !l.dead && !l.dying) { leader = l; break; }
                }
                if (leader == null) {
                    m.leadTargetId = -1;
                    continue;
                }
                double dx = leader.x - m.x, dz = leader.z - m.z;
                double dist = Math.hypot(dx, dz);
                if (dist > 3.0) {
                    double sp = 1.9;
                    m.vx += (dx / dist * sp - m.vx) * 0.15;
                    m.vz += (dz / dist * sp - m.vz) * 0.15;
                }
            }
        }
    }

    // ---- Raids ------------------------------------------------------------------

    private enum RaidPhase { IDLE, PENDING, ONGOING }

    private static RaidPhase raidPhase = RaidPhase.IDLE;
    private static int raidWave = 0;
    private static boolean captainDown = false;
    private static final HashSet<Long> watchedCaptains = new HashSet<>();
    private static final List<Mob> raiders = new ArrayList<>();

    /** Marks a pillager as a patrol captain (its death primes a raid). */
    public static void registerCaptain(Mob pillager) {
        pillager.isCaptain = true;
        watchedCaptains.add(pillager.netId);
    }

    /** Watches tracked captains; a fallen one primes the raid. */
    private static void captainWatch() {
        if (captainDown || watchedCaptains.isEmpty()) return;
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Long id : new ArrayList<>(watchedCaptains)) {
                Mob m = null;
                for (Mob c : live) {
                    if (c.netId == id) { m = c; break; }
                }
                if (m == null || m.dead || m.dying) {
                    watchedCaptains.remove(id);
                    captainDown = true;
                    toast("The pillager captain has fallen - a raid gathers...");
                    return;
                }
            }
        }
    }

    /** Raid state machine tick (throttled to 3 Hz). */
    private static void raidTick(World w) {
        List<Mob> live = Mob.LIVE;
        List<Mob> villagers = new ArrayList<>();
        synchronized (live) {
            for (Mob m : live) {
                if (!m.dead && !m.dying && m.type == Mob.Type.VILLAGER
                        && Math.hypot(m.x - focusX, m.z - focusZ) < 24) {
                    villagers.add(m);
                }
            }
        }

        switch (raidPhase) {
            case IDLE: {
                if (captainDown && villagers.size() >= 2) {
                    raidPhase = RaidPhase.PENDING;
                    toast("A raid is gathering - defend the village!");
                }
                break;
            }
            case PENDING: {
                if (villagers.size() >= 2) {
                    double cx = 0, cz = 0;
                    for (Mob v : villagers) { cx += v.x; cz += v.z; }
                    cx /= villagers.size();
                    cz /= villagers.size();
                    raidWave = 1;
                    raiders.clear();
                    spawnRaidWave(cx, cz);
                    raidPhase = RaidPhase.ONGOING;
                }
                break;
            }
            case ONGOING: {
                raiders.removeIf(r -> r.dead || r.dying);
                if (raiders.isEmpty()) {
                    if (raidWave >= 3) {
                        play("pillager_celebrate", 1.1f, focusX, focusY, focusZ);
                        toast("Raid defeated!");
                        endRaid();
                    } else {
                        raidWave++;
                        double cx = 0, cz = 0;
                        for (Mob v : villagers) { cx += v.x; cz += v.z; }
                        if (villagers.isEmpty()) { cx = focusX; cz = focusZ; }
                        else { cx /= villagers.size(); cz /= villagers.size(); }
                        spawnRaidWave(cx, cz);
                        toast("Raid wave " + raidWave + "!");
                    }
                } else if (villagers.isEmpty()) {
                    toast("Village raided...");
                    endRaid();
                }
                break;
            }
        }
    }

    /** Spawns wave N (N+2 pillagers, wave 3 adds a vindicator elite). */
    private static void spawnRaidWave(double cx, double cz) {
        int count = raidWave + 2;
        for (int i = 0; i < count; i++) {
            double ang = Math.random() * Math.PI * 2;
            double dist = 13 + Math.random() * 9;
            int sx = (int) Math.floor(cx + Math.cos(ang) * dist);
            int sz = (int) Math.floor(cz + Math.sin(ang) * dist);
            int sy = surfaceY(sx, sz);
            if (sy < 0) continue;
            Mob p = new Mob(Mob.Type.PILLAGER, nextId++, sx + 0.5, sy, sz + 0.5);
            if (raidWave >= 3 && i == 0) p.variant = 1;   // vindicator elite
            raiders.add(p);
            queueMob(p);
        }
        play("raid_horn", 1.2f, cx, focusY, cz);
    }

    private static void endRaid() {
        raidPhase = RaidPhase.IDLE;
        raidWave = 0;
        captainDown = false;
        raiders.clear();
    }

    /** QA/test hook: current raid phase name. */
    public static String raidPhaseName() { return raidPhase.name(); }

    /** QA/test hook: primes the raid trigger (captain killed flag). */
    public static void qaKillCaptain() { captainDown = true; watchedCaptains.clear(); }

    /** QA/test hook: raid wave number (0 while idle). */
    public static int raidWave() { return raidWave; }

    // ---- Natural spawning -------------------------------------------------------

    /** Per-type world-session caps (avoid floods). */
    private static final HashMap<Mob.Type, Integer> CAPS = buildCaps();

    private static HashMap<Mob.Type, Integer> buildCaps() {
        HashMap<Mob.Type, Integer> caps = new HashMap<>();
        caps.put(Mob.Type.HORSE, 20);
        caps.put(Mob.Type.CAMEL, 12);
        caps.put(Mob.Type.LLAMA, 14);
        caps.put(Mob.Type.CAT, 8);
        caps.put(Mob.Type.BEE, 16);
        caps.put(Mob.Type.DOLPHIN, 12);
        caps.put(Mob.Type.AXOLOTL, 10);
        caps.put(Mob.Type.PILLAGER, 14);
        return caps;
    }

    private static int countLive(Mob.Type t) {
        int n = 0;
        List<Mob> live = Mob.LIVE;
        synchronized (live) {
            for (Mob m : live) {
                if (!m.dead && !m.dying && m.type == t) n++;
            }
        }
        return n;
    }

    private static int surfaceY(int x, int z) {
        World w = currentWorld;
        if (w == null) return -1;
        if (w.getChunk(Math.floorDiv(x, com.mineclone.world.Chunk.SIZE),
                Math.floorDiv(z, com.mineclone.world.Chunk.SIZE)) == null) return -1;
        int h = w.gen().heightAt(x, z);
        if (h < 0 || h + 2 >= com.mineclone.world.Chunk.HEIGHT) return -1;
        int ground = w.getBlock(x, h, z);
        if (!Block.by(ground).solid) return -1;
        // h+1/h+2 must be air or passable decorations (flowers, snow layers);
        // fluids and solid blocks disqualify the column
        if (!spawnPassable(w.getBlock(x, h + 1, z))
                || !spawnPassable(w.getBlock(x, h + 2, z))) return -1;
        return h + 1;
    }

    /** True when a mob may spawn inside this cell (air or a non-solid,
     *  non-fluid decoration the mob can simply walk through). */
    private static boolean spawnPassable(int id) {
        if (Block.isWater(id) || Block.isLava(id)) return false;
        return !Block.by(id).solid;
    }

    /** The world of the current tick (set in onWorldTick). */
    private static volatile World currentWorld = null;

    /** One cheap random sample per ~40 ticks: natural R3 mob spawns. */
    private static void naturalSpawns(World w) {
        currentWorld = w;
        WorldGen.Biome biome;
        try {
            biome = w.gen().biomeAt((int) Math.floor(focusX), (int) Math.floor(focusZ));
        } catch (Throwable t) {
            return;
        }

        // ---- pillager patrol (night, day >= 3, not during a raid) ----
        if ((dayPhase < 0.26 || dayPhase > 0.76)
                && dayCount >= 3 && patrolCooldown <= 0
                && raidPhase == RaidPhase.IDLE
                && countLive(Mob.Type.PILLAGER) <= 8) {
            spawnPatrol(w);
            return;
        }

        // ---- land groups near the player ----
        int ox = (int) Math.floor(focusX) + java.util.concurrent.ThreadLocalRandom
                .current().nextInt(41) - 20;
        int oz = (int) Math.floor(focusZ) + java.util.concurrent.ThreadLocalRandom
                .current().nextInt(41) - 20;
        WorldGen.Biome spot = w.gen().biomeAt(ox, oz);

        if ((spot == WorldGen.Biome.PLAINS || spot == WorldGen.Biome.SAVANNA)
                && countLive(Mob.Type.HORSE) < 6) {
            spawnGroup(w, ox, oz, Mob.Type.HORSE, 2, 4);
            return;
        }
        if (spot == WorldGen.Biome.DESERT && countLive(Mob.Type.CAMEL) < 4) {
            spawnGroup(w, ox, oz, Mob.Type.CAMEL, 1, 3);
            return;
        }
        if ((spot == WorldGen.Biome.SAVANNA || spot == WorldGen.Biome.MOUNTAINS)
                && countLive(Mob.Type.LLAMA) < 5) {
            spawnGroup(w, ox, oz, Mob.Type.LLAMA, 2, 4);
            return;
        }
        // cats near villages (any loaded village region within reach)
        if ((spot == WorldGen.Biome.PLAINS || spot == WorldGen.Biome.SAVANNA
                || spot == WorldGen.Biome.TAIGA || spot == WorldGen.Biome.FOREST)
                && countLive(Mob.Type.CAT) < 4
                && nearVillage(w, ox, oz, 48)) {
            spawnGroup(w, ox, oz, Mob.Type.CAT, 1, 2);
            return;
        }
        // bees in flower biomes
        if ((spot == WorldGen.Biome.FOREST || spot == WorldGen.Biome.DENSE_FOREST
                || spot == WorldGen.Biome.PLAINS)
                && countLive(Mob.Type.BEE) < 8) {
            int sy = surfaceY(ox, oz);
            if (sy > 0) queueMob(new Mob(Mob.Type.BEE, nextId++, ox + 0.5, sy + 0.5, oz + 0.5));
            return;
        }
        // dolphins: open ocean columns
        if ((spot == WorldGen.Biome.OCEAN || spot == WorldGen.Biome.DEEP_OCEAN)
                && countLive(Mob.Type.DOLPHIN) < 6) {
            int h = Config.SEA_LEVEL - 3;
            if (Block.isWater(w.getBlock(ox, h, oz))
                    && Block.isWater(w.getBlock(ox, h - 1, oz))) {
                queueMob(new Mob(Mob.Type.DOLPHIN, nextId++, ox + 0.5, h, oz + 0.5));
            }
            return;
        }
        // axolotls: dark underground water pools
        if (countLive(Mob.Type.AXOLOTL) < 5) {
            int ax = (int) Math.floor(focusX) + java.util.concurrent.ThreadLocalRandom
                    .current().nextInt(33) - 16;
            int az = (int) Math.floor(focusZ) + java.util.concurrent.ThreadLocalRandom
                    .current().nextInt(33) - 16;
            int ay = 24 + java.util.concurrent.ThreadLocalRandom.current().nextInt(50);
            if (w.getChunk(Math.floorDiv(ax, com.mineclone.world.Chunk.SIZE),
                    Math.floorDiv(az, com.mineclone.world.Chunk.SIZE)) != null
                    && Block.isWater(w.getBlock(ax, ay, az))
                    && Block.isWater(w.getBlock(ax, ay + 1, az))
                    && Block.by(w.getBlock(ax, ay - 1, az)).solid
                    && w.skyLightAt(ax, ay + 1, az) == 0) {
                queueMob(new Mob(Mob.Type.AXOLOTL, nextId++, ax + 0.5, ay, az + 0.5));
            }
        }
    }

    /** Spawns a small group of one type on the surface around (x, z). */
    private static void spawnGroup(World w, int x, int z, Mob.Type t, int min, int max) {
        Integer cap = CAPS.get(t);
        if (cap != null && countLive(t) >= cap) return;
        int n = min + java.util.concurrent.ThreadLocalRandom.current().nextInt(max - min + 1);
        for (int i = 0; i < n; i++) {
            int gx = x + java.util.concurrent.ThreadLocalRandom.current().nextInt(7) - 3;
            int gz = z + java.util.concurrent.ThreadLocalRandom.current().nextInt(7) - 3;
            int sy = surfaceY(gx, gz);
            if (sy < 0 || sy <= Config.SEA_LEVEL) continue;
            Mob m = new Mob(t, nextId++, gx + 0.5, sy, gz + 0.5);
            if (t == Mob.Type.CAT) m.catVariant = (int) (Math.abs(nextId) % 10);
            queueMob(m);
        }
    }

    /** Night patrol: 3-5 pillagers 30-60 blocks out; the leader is a captain. */
    private static void spawnPatrol(World w) {
        double ang = Math.random() * Math.PI * 2;
        double dist = 30 + Math.random() * 30;
        int cx = (int) Math.floor(focusX + Math.cos(ang) * dist);
        int cz = (int) Math.floor(focusZ + Math.sin(ang) * dist);
        int n = 3 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3);
        boolean leader = true;
        for (int i = 0; i < n; i++) {
            int px = cx + java.util.concurrent.ThreadLocalRandom.current().nextInt(5) - 2;
            int pz = cz + java.util.concurrent.ThreadLocalRandom.current().nextInt(5) - 2;
            int sy = surfaceY(px, pz);
            if (sy < 0) continue;
            Mob p = new Mob(Mob.Type.PILLAGER, nextId++, px + 0.5, sy, pz + 0.5);
            if (leader) {
                registerCaptain(p);
                leader = false;
            }
            queueMob(p);
        }
        patrolCooldown = 3600;   // ~1 min between patrol attempts
    }

    /** True when a village center sits within radius of (x, z). */
    private static boolean nearVillage(World w, int x, int z, int radius) {
        try {
            int rx = Math.floorDiv(x, Config.VILLAGE_REGION_CHUNKS);
            int rz = Math.floorDiv(z, Config.VILLAGE_REGION_CHUNKS);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    WorldGen.Village v = w.gen().villageInRegion(rx + dx, rz + dz);
                    if (v == null) continue;
                    double d = Math.hypot(v.cx - x, v.cz - z);
                    if (d < radius) return true;
                }
            }
        } catch (Throwable ignored) {
            // worldgen not available (headless QA): no village spawns
        }
        return false;
    }
}
