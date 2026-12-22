package com.mineclone.data;

import com.mineclone.util.Events;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;


/**
 * alpha 0.2.6 session statistics for the pause-menu "Statistics" screen.
 * Subscribes to the same event bus the advancements use, so no gameplay
 * code needs extra calls: blocks mined/placed, items collected, items
 * crafted, mobs killed, arrows shot, damage taken, deaths and play time.
 * Session-scoped (resets when the game restarts) - persistence can ride
 * on the save format later.
 */
public final class Stats {
    private Stats() {
    }

    private static final AtomicLong BLOCKS_MINED = new AtomicLong();
    private static final AtomicLong BLOCKS_PLACED = new AtomicLong();
    private static final AtomicLong ITEMS_COLLECTED = new AtomicLong();
    private static final AtomicLong ITEMS_CRAFTED = new AtomicLong();
    private static final AtomicLong MOBS_KILLED = new AtomicLong();
    private static final AtomicLong ARROWS_SHOT = new AtomicLong();
    private static final AtomicLong DEATHS = new AtomicLong();
    private static final AtomicLong DAMAGE_TAKEN = new AtomicLong();
    private static volatile long playMs = 0;
    private static volatile boolean wired = false;

    /** One-time wiring to the event bus (idempotent). */
    public static synchronized void wire() {
        if (wired) return;
        wired = true;
        Events.subscribe(Events.Type.BLOCK_BROKEN, d -> BLOCKS_MINED.incrementAndGet());
        Events.subscribe(Events.Type.BLOCK_PLACED, d -> BLOCKS_PLACED.incrementAndGet());
        Events.subscribe(Events.Type.ITEM_COLLECTED, d -> ITEMS_COLLECTED.incrementAndGet());
        Events.subscribe(Events.Type.CRAFTED, d -> ITEMS_CRAFTED.incrementAndGet());
        Events.subscribe(Events.Type.MOB_KILLED, d -> MOBS_KILLED.incrementAndGet());
        Events.subscribe(Events.Type.ARROW_SHOT, d -> ARROWS_SHOT.incrementAndGet());
    }

    public static void noteDeath() {
        DEATHS.incrementAndGet();
    }

    public static void noteDamage(float amount) {
        DAMAGE_TAKEN.addAndGet(Math.max(0, (long) amount));
    }

    /** Accumulates one frame's delta of in-world play time. */
    public static void tickPlay(long deltaMs) {
        playMs += Math.max(0, deltaMs);
    }

    /** Snapshot for the screen: label -> value, declaration order. */
    public static Map<String, String> snapshot() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("Blocks mined", String.valueOf(BLOCKS_MINED.get()));
        out.put("Blocks placed", String.valueOf(BLOCKS_PLACED.get()));
        out.put("Items collected", String.valueOf(ITEMS_COLLECTED.get()));
        out.put("Items crafted", String.valueOf(ITEMS_CRAFTED.get()));
        out.put("Mobs killed", String.valueOf(MOBS_KILLED.get()));
        out.put("Arrows shot", String.valueOf(ARROWS_SHOT.get()));
        out.put("Damage taken", String.valueOf(DAMAGE_TAKEN.get()));
        out.put("Deaths", String.valueOf(DEATHS.get()));
        long s = playMs / 1000;
        out.put("Time played", String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60));
        return out;
    }
}
