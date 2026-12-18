package com.mineclone.data;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads the vanilla rules data files from inside the jar
 * (resources/data/*.json) and hands them to the engines as plain
 * Map/List trees produced by {@link Json}. Every file is parsed once,
 * lazily, on first access; a missing or malformed file degrades to an
 * empty document so the game keeps running with the built-in fallbacks.
 */
final class Data {
    private static Map<String, Object> tags;
    private static Map<String, Object> recipes;
    private static Map<String, Object> lootBlocks;
    private static Map<String, Object> lootChests;
    private static Map<String, Object> lootEntities;
    private static Map<String, Object> advancements;
    private static List<String> registryBlocks;
    private static List<String> registryItems;

    private Data() {
    }

    /** Warms every cache (called once from the VanillaData facade). */
    static void preload() {
        tags();
        recipes();
        lootBlocks();
        lootChests();
        lootEntities();
        advancements();
        registryBlocks();
        registryItems();
    }

    static synchronized Map<String, Object> tags() {
        if (tags == null) tags = load("/data/tags.json");
        return tags;
    }

    static synchronized Map<String, Object> recipes() {
        if (recipes == null) recipes = load("/data/recipes.json");
        return recipes;
    }

    static synchronized Map<String, Object> lootBlocks() {
        if (lootBlocks == null) lootBlocks = load("/data/loot_blocks.json");
        return lootBlocks;
    }

    static synchronized Map<String, Object> lootChests() {
        if (lootChests == null) lootChests = load("/data/loot_chests.json");
        return lootChests;
    }

    static synchronized Map<String, Object> lootEntities() {
        if (lootEntities == null) lootEntities = load("/data/loot_entities.json");
        return lootEntities;
    }

    static synchronized Map<String, Object> advancements() {
        if (advancements == null) advancements = load("/data/advancements.json");
        return advancements;
    }

    // ---- vanilla registry name lists (data/registry/*.txt) ----------------------

    /** Vanilla block registry names ("minecraft:acacia_button", ...). */
    static synchronized List<String> registryBlocks() {
        if (registryBlocks == null) registryBlocks = loadLines("/data/registry/block_names.txt");
        return registryBlocks;
    }

    /** Vanilla item registry names ("minecraft:acacia_boat", ...). */
    static synchronized List<String> registryItems() {
        if (registryItems == null) registryItems = loadLines("/data/registry/item_names.txt");
        return registryItems;
    }

    private static List<String> loadLines(String path) {
        try (InputStream in = Data.class.getResourceAsStream(path)) {
            if (in == null) {
                System.out.println("[data] missing resource " + path
                        + " - vanilla registry lists unavailable");
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\r?\\n")) {
                line = line.trim();
                if (!line.isEmpty()) out.add(line);
            }
            return List.copyOf(out);
        } catch (Exception e) {
            System.out.println("[data] failed to load " + path + ": " + e);
            return List.of();
        }
    }

    private static Map<String, Object> load(String path) {
        try (InputStream in = Data.class.getResourceAsStream(path)) {
            if (in == null) {
                System.out.println("[data] missing resource " + path
                        + " - vanilla rules fall back to defaults");
                return new LinkedHashMap<>();
            }
            Object o = Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            if (o instanceof Map) return asMap(o);
            System.out.println("[data] unexpected root in " + path);
            return new LinkedHashMap<>();
        } catch (Exception e) {
            System.out.println("[data] failed to load " + path + ": " + e);
            return new LinkedHashMap<>();
        }
    }

    // ---- small typed accessors used by the engines -----------------------------

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : List.of();
    }

    static int asInt(Object o, int def) {
        return o instanceof Number ? ((Number) o).intValue() : def;
    }

    static double asDouble(Object o, double def) {
        return o instanceof Number ? ((Number) o).doubleValue() : def;
    }

    static String asStr(Object o, String def) {
        return o instanceof String ? (String) o : def;
    }

    /** Id stored in JSON, normalized to the unsigned game id range 0..255. */
    static int asId(Object o) {
        return asInt(o, 0) & 0xFF;
    }
}
