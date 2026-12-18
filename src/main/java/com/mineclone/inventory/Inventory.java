package com.mineclone.inventory;

import com.mineclone.data.VanillaData;
import com.mineclone.world.Block;

import java.util.Arrays;

/**
 * Player inventory: 9 hotbar slots (0-8) + 27 storage slots (9-35).
 * Classic click-to-move stack handling lives in the UI layer; this class
 * only manages the slot array and stack insertion rules.
 */
public final class Inventory {
    public final ItemStack[] slots = new ItemStack[36];
    public int selected = 0;          // hotbar index 0..8

    public Inventory() {
        Arrays.fill(slots, ItemStack.EMPTY);
    }

    public ItemStack hotbar(int i) {
        return slots[i];
    }

    public ItemStack held() {
        return slots[selected];
    }

    public void set(int i, ItemStack s) {
        slots[i] = s == null ? ItemStack.EMPTY : s;
    }

    /**
     * Adds a stack, filling partial same-id stacks first, then empty slots.
     * Returns the leftover count that did NOT fit (0 = fully collected).
     */
    public int add(byte id, int count) {
        if (id == Block.AIR || count <= 0) return 0;
        int max = VanillaData.maxStack(id & 0xFF);   // vanilla stack sizes
        // 1) top up existing stacks (hotbar first, like Minecraft)
        for (int i = 0; i < slots.length && count > 0; i++) {
            ItemStack s = slots[i];
            if (!s.isEmpty() && s.id == id && s.count < max) {
                int take = Math.min(count, max - s.count);
                slots[i] = s.withCount(s.count + take);
                count -= take;
            }
        }
        // 2) fill empty slots
        for (int i = 0; i < slots.length && count > 0; i++) {
            if (slots[i].isEmpty()) {
                int take = Math.min(count, max);
                slots[i] = new ItemStack(id, take);
                count -= take;
            }
        }
        return count;
    }

    /** Consumes n items of the given stack slot; used when placing blocks. */
    public void consume(int slot, int n) {
        ItemStack s = slots[slot];
        if (s.isEmpty()) return;
        int left = s.count - n;
        slots[slot] = left > 0 ? s.withCount(left) : ItemStack.EMPTY;
    }

    public int countOf(byte id) {
        int n = 0;
        for (ItemStack s : slots) {
            if (!s.isEmpty() && s.id == id) n += s.count;
        }
        return n;
    }

    public void clear() {
        Arrays.fill(slots, ItemStack.EMPTY);
    }
}
