package com.mineclone.data;

import com.mineclone.inventory.ItemStack;
import com.mineclone.world.Block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Loot engines for blocks, chests and mobs, all driven by JSON
 * (data/loot_blocks.json, loot_chests.json, loot_entities.json).
 *
 * Block rules: a rule may name a silk-touch replacement and a shears
 * replacement, plus a list of drop entries (id, count or [min,max],
 * chance, table_bonus fortune chances, ore_drops fortune bonus and
 * unless_dropped fallbacks). Blocks without a rule drop themselves;
 * a rule with an empty entry list drops nothing.
 *
 * Chest tables: pools with a roll count (fixed or [min,max]) and weighted
 * entries, matching the vanilla chest loot weights.
 *
 * Mob drops: pools with base counts plus a looting bonus range that is
 * rolled once per looting level, and a rare-bonus pool with a chance that
 * scales with looting.
 */
final class Loot {
    private Loot() {
    }

    // ---- block rules -------------------------------------------------------------

    private static final class BlockEntry {
        final int id;
        final int countMin, countMax;
        final double chance;
        final double[] tableBonus;    // chance = tableBonus[min(fortune, len-1)]
        final int bonusRolls;         // extra chance rolls per fortune level
        final boolean oreDrops;       // count += uniform(0..fortune)
        final boolean unlessDropped;  // only fires when nothing else dropped

        BlockEntry(int id, int countMin, int countMax, double chance,
                   double[] tableBonus, int bonusRolls, boolean oreDrops,
                   boolean unlessDropped) {
            this.id = id;
            this.countMin = countMin;
            this.countMax = countMax;
            this.chance = chance;
            this.tableBonus = tableBonus;
            this.bonusRolls = bonusRolls;
            this.oreDrops = oreDrops;
            this.unlessDropped = unlessDropped;
        }
    }

    private static final class BlockRule {
        final Integer silkId;
        final Integer shearsId;
        final List<BlockEntry> entries;
        final List<BlockEntry> fallbacks;

        BlockRule(Integer silkId, Integer shearsId,
                  List<BlockEntry> entries, List<BlockEntry> fallbacks) {
            this.silkId = silkId;
            this.shearsId = shearsId;
            this.entries = entries;
            this.fallbacks = fallbacks;
        }
    }

    private static final Map<Integer, BlockRule> BLOCK_RULES = new HashMap<>();

    // ---- chest tables --------------------------------------------------------------

    private static final Map<String, List<Pool>> CHESTS = new HashMap<>();

    /** One loot pool: n rolls over a weighted entry list. */
    private static final class Pool {
        final int rollsMin, rollsMax;
        final List<PoolEntry> entries;

        Pool(int rollsMin, int rollsMax, List<PoolEntry> entries) {
            this.rollsMin = rollsMin;
            this.rollsMax = rollsMax;
            this.entries = entries;
        }
    }

    private static final class PoolEntry {
        final int id;                 // 0 = empty pick
        final List<Integer> altIds;   // "ids" alternatives: one picked at random
        final int weight;
        final int countMin, countMax;

        PoolEntry(int id, List<Integer> altIds, int weight, int countMin, int countMax) {
            this.id = id;
            this.altIds = altIds;
            this.weight = weight;
            this.countMin = countMin;
            this.countMax = countMax;
        }
    }

    // ---- mob drops ------------------------------------------------------------------

    private static final class MobRule {
        final List<MobEntry> drops;
        final double rareChance;
        final double rareChancePerLooting;
        final List<MobEntry> rareDrops;

        MobRule(List<MobEntry> drops, double rareChance,
                double rareChancePerLooting, List<MobEntry> rareDrops) {
            this.drops = drops;
            this.rareChance = rareChance;
            this.rareChancePerLooting = rareChancePerLooting;
            this.rareDrops = rareDrops;
        }
    }

    /** Mob drop entry: base count + looting bonus rolled per level. */
    private static final class MobEntry {
        final List<Integer> ids;      // alternatives (rare drop picks one)
        final int countMin, countMax;
        final int lootMin, lootMax;   // extra count rolled per looting level

        MobEntry(List<Integer> ids, int countMin, int countMax, int lootMin, int lootMax) {
            this.ids = ids;
            this.countMin = countMin;
            this.countMax = countMax;
            this.lootMin = lootMin;
            this.lootMax = lootMax;
        }
    }

    private static final Map<String, MobRule> MOBS = new HashMap<>();

    private static volatile boolean loaded = false;

    static synchronized void ensure() {
        if (loaded) return;
        loaded = true;
        loadBlockRules();
        loadChests();
        loadMobs();
    }

    private static void loadBlockRules() {
        for (Map.Entry<String, Object> e : Data.asMap(Data.lootBlocks().get("blocks")).entrySet()) {
            int blockId;
            try {
                blockId = Integer.parseInt(e.getKey()) & 0xFF;
            } catch (NumberFormatException ex) {
                continue;
            }
            Map<String, Object> r = Data.asMap(e.getValue());
            Integer silk = r.containsKey("silk") ? Data.asId(r.get("silk")) : null;
            Integer shears = r.containsKey("shears") ? Data.asId(r.get("shears")) : null;
            List<BlockEntry> entries = new ArrayList<>();
            List<BlockEntry> fallbacks = new ArrayList<>();
            for (Object o : Data.asList(r.get("entries"))) {
                Map<String, Object> en = Data.asMap(o);
                int id = Data.asId(en.get("id"));
                double chance = Data.asDouble(en.get("chance"), 1.0);
                double[] tableBonus = null;
                List<Object> tb = Data.asList(en.get("table_bonus"));
                if (!tb.isEmpty()) {
                    tableBonus = new double[tb.size()];
                    for (int i = 0; i < tb.size(); i++) {
                        tableBonus[i] = Data.asDouble(tb.get(i), 0);
                    }
                }
                BlockEntry be = new BlockEntry(id,
                        countMin(en.get("count")),
                        countMax(en.get("count")),
                        chance, tableBonus,
                        Data.asInt(en.get("bonus_rolls"), 0),
                        Boolean.TRUE.equals(en.get("ore_drops")),
                        Boolean.TRUE.equals(en.get("unless_dropped")));
                if (be.unlessDropped) fallbacks.add(be);
                else entries.add(be);
            }
            BLOCK_RULES.put(blockId, new BlockRule(silk, shears, entries, fallbacks));
        }
    }

    private static int countMin(Object count) {
        if (count instanceof List) return Data.asInt(Data.asList(count).isEmpty()
                ? null : Data.asList(count).get(0), 1);
        return Data.asInt(count, 1);
    }

    private static int countMax(Object count) {
        if (count instanceof List) return Data.asList(count).size() > 1
                ? Data.asInt(Data.asList(count).get(1), 1) : countMin(count);
        return Data.asInt(count, 1);
    }

    private static void loadChests() {
        for (Map.Entry<String, Object> e : Data.asMap(Data.lootChests().get("tables")).entrySet()) {
            List<Pool> pools = new ArrayList<>();
            for (Object o : Data.asList(Data.asMap(e.getValue()).get("pools"))) {
                Map<String, Object> p = Data.asMap(o);
                int rollsMin, rollsMax;
                Object rolls = p.get("rolls");
                if (rolls instanceof List) {
                    rollsMin = countMin(rolls);
                    rollsMax = countMax(rolls);
                } else {
                    rollsMin = rollsMax = Data.asInt(rolls, 1);
                }
                List<PoolEntry> entries = new ArrayList<>();
                for (Object eo : Data.asList(p.get("entries"))) {
                    Map<String, Object> en = Data.asMap(eo);
                    int weight = Data.asInt(en.get("weight"), 1);
                    List<Integer> altIds = new ArrayList<>();
                    for (Object idO : Data.asList(en.get("ids"))) altIds.add(Data.asId(idO));
                    entries.add(new PoolEntry(Data.asId(en.get("id")), altIds, weight,
                            countMin(en.get("count")), countMax(en.get("count"))));
                }
                pools.add(new Pool(rollsMin, rollsMax, entries));
            }
            CHESTS.put(e.getKey(), pools);
        }
    }

    private static void loadMobs() {
        for (Map.Entry<String, Object> e : Data.asMap(Data.lootEntities().get("mobs")).entrySet()) {
            Map<String, Object> r = Data.asMap(e.getValue());
            List<MobEntry> drops = new ArrayList<>();
            for (Object o : Data.asList(r.get("drops"))) {
                drops.add(mobEntry(o));
            }
            Map<String, Object> rare = Data.asMap(r.get("rare"));
            List<MobEntry> rareDrops = new ArrayList<>();
            for (Object o : Data.asList(rare.get("drops"))) {
                rareDrops.add(mobEntry(o));
            }
            MOBS.put(e.getKey().toLowerCase(), new MobRule(drops,
                    Data.asDouble(rare.get("chance"), 0),
                    Data.asDouble(rare.get("chance_per_looting"), 0),
                    rareDrops));
        }
    }

    private static MobEntry mobEntry(Object o) {
        Map<String, Object> en = Data.asMap(o);
        List<Integer> ids = new ArrayList<>();
        if (en.containsKey("id")) {
            ids.add(Data.asId(en.get("id")));
        } else {
            for (Object idO : Data.asList(en.get("ids"))) ids.add(Data.asId(idO));
        }
        return new MobEntry(ids, countMin(en.get("count")), countMax(en.get("count")),
                countMin(en.get("looting")), countMax(en.get("looting")));
    }

    // ---- public engines -----------------------------------------------------------

    /**
     * Vanilla block drops: silk touch overrides everything, then shears,
     * then the rule entries with their fortune effects. Blocks without a
     * rule drop themselves.
     */
    static List<ItemStack> blockDrops(byte blockId, int fortune, boolean silk,
                                      boolean shears, Random rng) {
        ensure();
        int u = blockId & 0xFF;
        List<ItemStack> out = new ArrayList<>();
        if (u == Block.AIR) return out;
        BlockRule rule = BLOCK_RULES.get(u);
        if (rule == null) {                              // unlisted: drops itself
            out.add(new ItemStack(blockId, 1));
            return out;
        }
        if (silk && rule.silkId != null && rule.silkId > 0) {
            out.add(new ItemStack(rule.silkId.byteValue(), 1));
            return out;
        }
        if (shears && rule.shearsId != null && rule.shearsId > 0) {
            out.add(new ItemStack(rule.shearsId.byteValue(), 1));
            return out;
        }
        boolean any = false;
        for (BlockEntry e : rule.entries) {
            ItemStack s = rollEntry(e, fortune, rng);
            if (s != null) {
                out.add(s);
                any = true;
            }
        }
        if (any) return out;
        for (BlockEntry e : rule.fallbacks) {            // gravel: flint vs gravel
            ItemStack s = rollEntry(e, fortune, rng);
            if (s != null) out.add(s);
        }
        return out;
    }

    private static ItemStack rollEntry(BlockEntry e, int fortune, Random rng) {
        double chance = e.chance;
        if (e.tableBonus != null && e.tableBonus.length > 0) {
            chance = e.tableBonus[Math.min(Math.max(fortune, 0), e.tableBonus.length - 1)];
        }
        // uniform_bonus_count: each fortune level grants independent rerolls
        int attempts = 1 + Math.max(0, fortune) * Math.max(0, e.bonusRolls);
        boolean hit = false;
        for (int i = 0; i < attempts && !hit; i++) {
            hit = rng.nextDouble() < chance;
        }
        if (!hit) return null;
        int n = uniform(e.countMin, e.countMax, rng);
        if (e.oreDrops && fortune > 0) n += rng.nextInt(fortune + 1);
        if (n <= 0 || e.id == 0) return null;
        return new ItemStack((byte) e.id, n);
    }

    /** Weighted chest loot for a table key ("mineshaft", "dungeon", ...). */
    static List<ItemStack> chestLoot(String tableKey, Random rng) {
        ensure();
        List<ItemStack> out = new ArrayList<>();
        List<Pool> pools = CHESTS.get(tableKey == null ? "" : tableKey.toLowerCase());
        if (pools == null) return out;
        for (Pool pool : pools) {
            int rolls = uniform(pool.rollsMin, pool.rollsMax, rng);
            for (int i = 0; i < rolls; i++) {
                PoolEntry e = weighted(pool.entries, rng);
                if (e == null) continue;
                int id = e.id;                                   // 0 = empty pick
                if (id == 0 && !e.altIds.isEmpty()) {
                    id = e.altIds.get(rng.nextInt(e.altIds.size()));
                }
                if (id == 0) continue;
                int n = uniform(e.countMin, e.countMax, rng);
                if (n > 0) out.add(new ItemStack((byte) id, n));
            }
        }
        return out;
    }

    private static PoolEntry weighted(List<PoolEntry> entries, Random rng) {
        int total = 0;
        for (PoolEntry e : entries) total += e.weight;
        if (total <= 0) return null;
        int pick = rng.nextInt(total);
        for (PoolEntry e : entries) {
            pick -= e.weight;
            if (pick < 0) return e;
        }
        return null;
    }

    /** Vanilla mob drops with looting bonuses; unknown mobs drop nothing. */
    static List<ItemStack> mobDrops(String mobType, int looting, Random rng) {
        ensure();
        List<ItemStack> out = new ArrayList<>();
        MobRule rule = MOBS.get(mobType == null ? "" : mobType.toLowerCase());
        if (rule == null) return out;
        for (MobEntry e : rule.drops) {
            int n = mobCount(e, looting, rng);
            if (n > 0 && !e.ids.isEmpty()) out.add(new ItemStack((byte) (int) e.ids.get(0), n));
        }
        double rareChance = rule.rareChance + rule.rareChancePerLooting * Math.max(0, looting);
        if (rareChance > 0 && rng.nextDouble() < rareChance && !rule.rareDrops.isEmpty()) {
            MobEntry e = rule.rareDrops.get(rng.nextInt(rule.rareDrops.size()));
            if (!e.ids.isEmpty()) {
                int n = Math.max(1, mobCount(e, looting, rng));
                out.add(new ItemStack((byte) (int) e.ids.get(rng.nextInt(e.ids.size())), n));
            }
        }
        return out;
    }

    private static int mobCount(MobEntry e, int looting, Random rng) {
        int n = uniform(e.countMin, e.countMax, rng);
        for (int lvl = 0; lvl < Math.max(0, looting); lvl++) {
            n += uniform(e.lootMin, e.lootMax, rng);
        }
        return n;
    }

    private static int uniform(int min, int max, Random rng) {
        return min >= max ? min : min + rng.nextInt(max - min + 1);
    }
}
