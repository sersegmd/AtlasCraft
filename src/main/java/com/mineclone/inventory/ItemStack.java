package com.mineclone.inventory;

import com.mineclone.data.VanillaData;
import com.mineclone.world.Block;

/**
 * One slot content: an item id, a stack size and a damage value (tools and
 * armor wear down). Immutable-ish helper used by the inventory, the crafting
 * grid, containers and the network code. Ids below Block.COUNT are block
 * ids; ids above are non-block items (see Items).
 */
public final class ItemStack {
    public final byte id;     // block or item id; AIR = empty stack
    public final int count;
    /** Used durability of tools/armor (0 = pristine). */
    public final int dmg;

    public static final ItemStack EMPTY = new ItemStack(Block.AIR, 0);

    public ItemStack(byte id, int count) {
        this(id, count, 0);
    }

    public ItemStack(byte id, int count, int dmg) {
        this.id = id;
        this.count = count;
        this.dmg = Math.max(0, dmg);
    }

    public boolean isEmpty() { return id == Block.AIR || count <= 0; }

    public ItemStack withCount(int newCount) {
        return new ItemStack(id, newCount, dmg);
    }

    public ItemStack withDmg(int newDmg) {
        return new ItemStack(id, count, newDmg);
    }

    /** Largest stack of this id that still has room (vanilla stack limit). */
    public int roomLeft() {
        return Math.max(0, VanillaData.maxStack(id & 0xFF) - count);
    }

    /** Merges up to the id's vanilla max stack of src into this stack; returns leftover count. */
    public static int mergeInto(ItemStack into, byte fromId, int fromCount) {
        if (into.isEmpty()) return fromCount;
        int max = VanillaData.maxStack(into.id & 0xFF);
        return Math.max(0, fromCount - (max - into.count));
    }

    @Override
    public String toString() {
        return isEmpty() ? "Empty" : Items.nameOf(id) + " x" + count;
    }
}
