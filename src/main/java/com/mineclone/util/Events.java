package com.mineclone.util;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Minimal synchronous event bus (file 03 section 8). Systems fire domain
 * events instead of calling each other directly, which keeps gameplay,
 * UI and future audio/achievement systems decoupled:
 *
 *   BlockPlaced, BlockBroken, EntitySpawned, EntityDamaged,
 *   ItemCollected, InventoryChanged, Crafted
 *
 * Events are dispatched immediately on the calling thread and carry a
 * short human-readable detail string (block name, entity type, ...).
 * Listener exceptions are caught and logged so a buggy listener can
 * never break the simulation loop.
 */
public final class Events {
    public enum Type {
        BLOCK_PLACED, BLOCK_BROKEN, ENTITY_SPAWNED, ENTITY_DAMAGED,
        ITEM_COLLECTED, INVENTORY_CHANGED, CRAFTED, ARROW_SHOT, MOB_KILLED
    }

    private static final Map<Type, List<Consumer<String>>> LISTENERS =
            new EnumMap<>(Type.class);

    private Events() {}

    public static void subscribe(Type t, Consumer<String> listener) {
        LISTENERS.computeIfAbsent(t, k -> new ArrayList<>()).add(listener);
    }

    public static void fire(Type t, String detail) {
        List<Consumer<String>> ls = LISTENERS.get(t);
        if (ls == null) return;
        for (Consumer<String> c : ls) {
            try {
                c.accept(detail);
            } catch (Throwable ex) {
                System.err.println("Event listener failed for " + t + ": " + ex);
            }
        }
    }

    /** Test helper. */
    public static void clearAll() {
        LISTENERS.clear();
    }
}
