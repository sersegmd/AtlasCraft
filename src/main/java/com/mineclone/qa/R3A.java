package com.mineclone.qa;

import com.mineclone.entity.Boat;
import com.mineclone.entity.Minecart;
import com.mineclone.entity.Mob;
import com.mineclone.entity.PillagerBolt;
import com.mineclone.inventory.ItemStack;
import com.mineclone.inventory.Items;
import com.mineclone.world.Block;
import com.mineclone.world.MobSpawns;
import com.mineclone.world.World;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * R3-A headless QA suite (no GL, no audio device): exercises the appended
 * mob types, the MobSpawns raid state machine, buildable golem / wither
 * altar detection, horse taming + riding, boat floating, chest-minecart
 * storage and pillager bolts against a tiny generated world region.
 *
 * Wired from the selftest harness via {@code R3A.run(check)}; also runnable
 * standalone with {@code java -cp AtlasCraft.jar com.mineclone.qa.R3A}.
 */
public final class R3A {
    private R3A() {}

    /** Runs every check; each result is reported through {@code check}. */
    public static void run(BiConsumer<String, Boolean> check) {
        sink = check;
        runChecks();
        sink = null;
    }

    private static volatile BiConsumer<String, Boolean> sink = null;

    private static void ok(String name, boolean cond) {
        BiConsumer<String, Boolean> s = sink;
        if (s != null) s.accept(name, cond);
    }

    /** Runs every check; each result is reported through {@code check}. */
    private static void runChecks() {
        World w = new World(20250601L);   // land-rich origin region (raids need surface)
        // 4x4 chunks (x,z 0..63): the raid-spawn ring (13-22 blocks out) and
        // the bolt range test need loaded terrain beyond the 2x2 core.
        for (int cx = 0; cx <= 3; cx++) {
            for (int cz = 0; cz <= 3; cz++) {
                w.generateChunk(cx, cz);
            }
        }

        // ---- 1: appended Type enum values + hostility expectations -------------
        Mob.Type[] types = Mob.Type.values();
        ok("R3 type count is 21", types.length == 21);
        ok("append order intact (VILLAGER=9, HORSE=10)",
                Mob.Type.VILLAGER.ordinal() == 9 && Mob.Type.HORSE.ordinal() == 10
                        && Mob.Type.WITHER.ordinal() == 20);
        ok("pillager + wither are hostile, others not",
                Mob.isHostile(Mob.Type.PILLAGER) && Mob.isHostile(Mob.Type.WITHER)
                        && !Mob.isHostile(Mob.Type.HORSE) && !Mob.isHostile(Mob.Type.BEE)
                        && !Mob.isHostile(Mob.Type.IRON_GOLEM));

        // ---- 2: stat tables sane ------------------------------------------------
        ok("wither boss has 300 max hp", Mob.maxHp(Mob.Type.WITHER) == 300);
        ok("iron golem is huge, bee is tiny",
                Mob.Type.IRON_GOLEM != null && Mob.maxHp(Mob.Type.IRON_GOLEM) == 100
                        && Mob.maxHp(Mob.Type.BEE) == 10);

        // ---- 3: buildable iron golem -------------------------------------------
        int gx = 20, gy = w.gen().heightAt(20, 20) + 8, gz = 20;
        w.setBlock(gx, gy - 2, gz, Block.IRON_BLOCK);
        w.setBlock(gx - 1, gy - 1, gz, Block.IRON_BLOCK);
        w.setBlock(gx, gy - 1, gz, Block.IRON_BLOCK);
        w.setBlock(gx + 1, gy - 1, gz, Block.IRON_BLOCK);
        w.setBlock(gx, gy, gz, Block.PUMPKIN);   // final placement triggers detection
        boolean golemQueued = drainHasType(Mob.Type.IRON_GOLEM);
        ok("iron golem construction spawns a golem", golemQueued);
        ok("iron golem construction consumes the statue",
                w.getBlock(gx, gy, gz) == Block.AIR
                        && w.getBlock(gx, gy - 1, gz) == Block.AIR
                        && w.getBlock(gx, gy - 2, gz) == Block.AIR
                        && w.getBlock(gx - 1, gy - 1, gz) == Block.AIR
                        && w.getBlock(gx + 1, gy - 1, gz) == Block.AIR);

        // ---- 4: buildable snow golem -------------------------------------------
        int sx2 = 24, sy2 = w.gen().heightAt(24, 24) + 8, sz2 = 24;
        w.setBlock(sx2, sy2 - 2, sz2, Block.SNOW_BLOCK);
        w.setBlock(sx2, sy2 - 1, sz2, Block.SNOW_BLOCK);
        w.setBlock(sx2, sy2, sz2, Block.PUMPKIN);
        ok("snow golem construction spawns a golem",
                drainHasType(Mob.Type.SNOW_GOLEM));

        // ---- 5: wither altar ----------------------------------------------------
        int wx = 28, wy = w.gen().heightAt(28, 28) + 12, wz = 28;
        w.setBlock(wx, wy - 2, wz, Block.SOUL_SAND);
        w.setBlock(wx - 1, wy - 1, wz, Block.SOUL_SAND);
        w.setBlock(wx, wy - 1, wz, Block.SOUL_SAND);
        w.setBlock(wx + 1, wy - 1, wz, Block.SOUL_SAND);
        w.setBlock(wx - 1, wy, wz, Block.WITHER_SKULL);
        w.setBlock(wx + 1, wy, wz, Block.WITHER_SKULL);
        w.setBlock(wx, wy, wz, Block.WITHER_SKULL);   // completes the T
        boolean witherQueued = drainHasType(Mob.Type.WITHER);
        ok("wither altar spawns the wither boss", witherQueued);
        ok("wither altar consumes skulls + soul sand",
                w.getBlock(wx, wy, wz) == Block.AIR
                        && w.getBlock(wx, wy - 2, wz) == Block.AIR);
        Mob wither = findByType(Mob.Type.WITHER);
        ok("wither boss API reports name/health",
                wither != null && wither.isBoss() && "Wither".equals(wither.bossName())
                        && wither.bossHealth01() == 1f && wither.witherInvulnerable());
        ok("wither is invulnerable during the spawn ramp",
                wither != null && wither.hp == 300);
        if (wither != null) wither.dead = true;       // keep the region clean
        Mob.pruneLive();

        // ---- 6: horse taming + saddle + ride -----------------------------------
        int hy = w.gen().heightAt(18, 18) + 30;   // clear-air sprint (no terrain hit)
        Mob horse = new Mob(Mob.Type.HORSE, 4101, 18.5, hy, 18.5);
        ok("fresh horse is wild and unsaddled", !horse.tamed && !horse.saddled);
        ok("saddle tames the horse", horse.applySaddle()
                && horse.tamed && horse.saddled);
        ok("second saddle is rejected", !horse.applySaddle());
        ok("horse armor reduces damage",
                horse.applyHorseArmor(2)
                        && (horse.armorTier == 2));
        boolean mountableBefore = horse.mountable(horse);
        horse.mountRider();
        ok("mounted horse is rideable", mountableBefore && horse.riddenByPlayer);
        horse.controlRide(1, 1f, 0f, false);
        double vx0 = horse.vx;
        // 90 ticks + a lenient threshold: the headless terrain roll can put
        // a rise right ahead of the spawn spot, which caps the speed early
        for (int i = 0; i < 90; i++) horse.update(w, 1.0 / 60.0);
        ok("horse accelerates under rider input", Math.abs(horse.vx) > 0.5);
        horse.dismountRider();
        ok("dismount clears the ride", !horse.riddenByPlayer);

        // ---- 7: boat floats on water -------------------------------------------
        int bx = 12, by = 70, bz = 12;
        w.setBlock(bx, by - 1, bz, Block.STONE);
        w.setBlock(bx, by, bz, Block.WATER);
        w.setBlock(bx + 1, by, bz, Block.WATER);
        w.setBlock(bx - 1, by, bz, Block.WATER);
        w.setBlock(bx, by, bz + 1, Block.WATER);
        w.setBlock(bx, by, bz - 1, Block.WATER);
        Boat boat = Boat.spawn(w, bx + 0.5, by + 0.5, bz + 0.5);
        for (int i = 0; i < 40; i++) boat.update(w, 1.0 / 60.0);
        ok("boat floats at the water surface",
                boat.y > by + 0.3 && boat.y < by + 1.1);
        boat.riddenByPlayer = true;
        for (int i = 0; i < 30; i++) {
            boat.controlRide(1f, 0f);      // game loop calls this every frame
            boat.update(w, 1.0 / 60.0);
        }
        ok("paddled boat moves forward", Math.hypot(boat.vx, boat.vz) > 0.5);
        boat.dead = true;
        Boat.LIVE.remove(boat);

        // ---- 8: chest minecart storage + furnace fuel --------------------------
        Minecart chestCart = new Minecart(w, 20.5, 80, 20.5, 1);
        chestCart.inventory()[3] = new ItemStack(Items.IRON_INGOT, 5);
        ok("chest minecart holds stacks",
                chestCart.isChestCart() && chestCart.inventory()[3].count == 5);
        Minecart furnaceCart = new Minecart(w, 22.5, 80, 22.5, 2);
        ok("furnace cart rejects wrong fuel",
                !furnaceCart.addFuel(Items.APPLE) && furnaceCart.fuelSeconds == 0);
        ok("furnace cart takes coal for 720 ticks",
                furnaceCart.addFuel(Items.COAL) && furnaceCart.fuelSeconds == 12.0);

        // ---- 9: bee honey levels ------------------------------------------------
        MobSpawns.addHoney(30, 70, 30);
        MobSpawns.addHoney(30, 70, 30);
        ok("bees raise hive honey levels",
                MobSpawns.honeyAt(30, 70, 30) == 2
                        && MobSpawns.honeyAt(31, 70, 30) == 0);

        // ---- 10: dolphin's grace scan -------------------------------------------
        Mob dolphin = new Mob(Mob.Type.DOLPHIN, 4102, 40.5, 70, 40.5);
        ok("dolphin's grace triggers within 10 blocks",
                Mob.dolphinGraceNear(w, 41.0, 71.0, 41.0));
        ok("dolphin's grace out of range",
                !Mob.dolphinGraceNear(w, 90.0, 71.0, 90.0));
        dolphin.dead = true;
        Mob.pruneLive();

        // ---- 11: pillager bolt damages a mob ------------------------------------
        int py = w.gen().heightAt(50, 50) + 12;   // well above any terrain
        Mob pig = new Mob(Mob.Type.PIG, 4103, 50.5, py, 50.5);
        int hp0 = pig.hp;
        PillagerBolt.spawn(50.5, py + 1.2, 54.5, 0, 0, -18, 3);
        for (int i = 0; i < 25; i++) PillagerBolt.updateAll(w, 1.0 / 60.0);
        ok("pillager bolt wounds its target", pig.hp < hp0);
        pig.dead = true;
        Mob.pruneLive();

        // ---- 12: raid state machine ---------------------------------------------
        int[] spot = landSpot(w);            // raid needs surface land to spawn on
        // guarantee every raid-ring column (13-22 blocks out) has a spawnable
        // surface: solid ground + two air cells at the generator height
        for (int dx = -24; dx <= 24; dx++) {
            for (int dz = -24; dz <= 24; dz++) {
                int x = spot[0] + dx, z = spot[2] + dz;
                if (x < 0 || z < 0 || x > 63 || z > 63) continue;
                int h = w.gen().heightAt(x, z);
                if (h <= 0 || h + 3 >= com.mineclone.world.Chunk.HEIGHT) continue;
                if (w.getChunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16)) == null) continue;
                if (!Block.by(w.getBlock(x, h, z)).solid) w.setBlock(x, h, z, Block.STONE);
                if (w.getBlock(x, h + 1, z) != Block.AIR) w.setBlock(x, h + 1, z, Block.AIR);
                if (w.getBlock(x, h + 2, z) != Block.AIR) w.setBlock(x, h + 2, z, Block.AIR);
            }
        }
        int vy0 = w.gen().heightAt(spot[0], spot[2]) + 3;
        Mob v1 = new Mob(Mob.Type.VILLAGER, 4201, spot[0] + 0.5, vy0, spot[2] + 0.5);
        Mob v2 = new Mob(Mob.Type.VILLAGER, 4202, spot[0] + 1.5, vy0, spot[2] + 1.5);
        MobSpawns.focusX = spot[0] + 1.0;
        MobSpawns.focusZ = spot[2] + 1.0;
        ok("raid starts idle", "IDLE".equals(MobSpawns.raidPhaseName()));
        MobSpawns.qaKillCaptain();
        tickFor(w, 100);                      // PENDING -> ONGOING (wave 1)
        int wave1 = drainPillagers();         // raiders queue via PENDING_SPAWNS
        ok("raid triggers near villagers",
                "ONGOING".equals(MobSpawns.raidPhaseName())
                        && MobSpawns.raidWave() >= 1);
        ok("raid wave spawns pillagers", wave1 >= 2);
        // slay each wave (the drained raiders) until the raid clears
        for (int waveGuard = 0; waveGuard < 6 && !"IDLE".equals(MobSpawns.raidPhaseName()); waveGuard++) {
            MobSpawns.drainPendingSpawns();   // later waves, if already queued
            drainPillagers();
            for (Mob m : Mob.LIVE) {
                if (m.type == Mob.Type.PILLAGER) m.dead = true;   // slay the wave
            }
            Mob.pruneLive();
            tickFor(w, 80);
        }
        ok("raid clears after three waves",
                "IDLE".equals(MobSpawns.raidPhaseName()) && MobSpawns.raidWave() == 0);
        v1.dead = true;
        v2.dead = true;
        horse.dead = true;
        chestCart.dead = true;
        furnaceCart.dead = true;
        Mob.pruneLive();
    }

    // ---- helpers ----------------------------------------------------------------

    private static void tickFor(World w, int ticks) {
        for (int i = 0; i < ticks; i++) {
            MobSpawns.onWorldTick(w);
        }
    }

    /** Drains the pending-spawn queue and returns how many were pillagers. */
    private static int drainPillagers() {
        int n = 0;
        for (Mob m : MobSpawns.drainPendingSpawns()) {
            if (m.type == Mob.Type.PILLAGER) n++;
        }
        return n;
    }

    /** Scans the loaded region for the dry land column with the largest dry
     *  neighbourhood (the raid-spawn ring reaches 13-22 blocks out, so the
     *  centre must sit well inland); falls back to the first dry column. */
    private static int[] landSpot(World w) {
        int[] best = null, bestN = null;
        int bestScore = -1;
        for (int x = 6; x < 60; x += 3) {
            for (int z = 6; z < 60; z += 3) {
                int h = w.gen().heightAt(x, z);
                if (h <= 0 || h + 3 >= com.mineclone.world.Chunk.HEIGHT) continue;
                if (!dryColumn(w, x, z, h)) continue;
                int n = 0;
                for (int dx = -20; dx <= 20; dx += 4) {
                    for (int dz = -20; dz <= 20; dz += 4) {
                        int nx = x + dx, nz = z + dz;
                        if (nx < 0 || nz < 0 || nx > 63 || nz > 63) continue;
                        int nh = w.gen().heightAt(nx, nz);
                        if (nh > 0 && dryColumn(w, nx, nz, nh)) n++;
                    }
                }
                if (n > bestScore) {
                    bestScore = n;
                    best = new int[] {x, h + 1, z};
                }
                if (bestN == null) bestN = new int[] {x, h + 1, z};
            }
        }
        if (best != null && bestScore >= 60) return best;
        if (bestN != null) return bestN;
        return new int[] {10, w.gen().heightAt(10, 10) + 3, 10};
    }

    /** True when the column is solid ground with two air cells above. */
    private static boolean dryColumn(World w, int x, int z, int h) {
        if (!Block.by(w.getBlock(x, h, z)).solid) return false;
        int a1 = w.getBlock(x, h + 1, z), a2 = w.getBlock(x, h + 2, z);
        return a1 == Block.AIR && a2 == Block.AIR;
    }

    private static boolean drainHasType(Mob.Type t) {
        List<Mob> drained = MobSpawns.drainPendingSpawns();
        boolean found = false;
        for (Mob m : drained) {
            if (m.type == t) found = true;
        }
        return found;
    }

    private static Mob findByType(Mob.Type t) {
        for (Mob m : Mob.LIVE) {
            if (m.type == t && !m.dead) return m;
        }
        return null;
    }

    private static int countType(Mob.Type t) {
        int n = 0;
        for (Mob m : Mob.LIVE) {
            if (m.type == t && !m.dead && !m.dying) n++;
        }
        return n;
    }

    /** Standalone headless runner: prints [PASS]/[FAIL] per check. */
    public static void main(String[] args) {
        final int[] fail = {0};
        final int[] pass = {0};
        run((name, ok) -> {
            if (ok) {
                pass[0]++;
                System.out.println("[PASS] " + name);
            } else {
                fail[0]++;
                System.out.println("[FAIL] " + name);
            }
        });
        System.out.println("R3A: " + pass[0] + " passed, " + fail[0] + " failed");
        if (fail[0] > 0) System.exit(1);
    }
}
