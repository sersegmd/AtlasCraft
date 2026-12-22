package com.mineclone.inventory;

import com.mineclone.data.VanillaData;
import com.mineclone.world.Block;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * One slot content: an item id, a stack size and a damage value (tools and
 * armor wear down). Immutable-ish helper used by the inventory, the crafting
 * grid, containers and the network code. Ids below Block.COUNT are block
 * ids; ids above are non-block items (see Items).
 *
 * W1 widened the id: it was a signed byte (every id >= 128 wrapped negative
 * and needed (id & 0xFF) masks); it is now a plain int carrying the real
 * id (0..65535). Legacy saves / packets are widened on import.
 *
 * 26.2: carries one enchantment (id + level). The enchant pair is mutable
 * and defaults to "none"; every with*() copy keeps it so re-stacking a
 * sword never silently un-enchants it. Enchantments are session-only:
 * the save format stores id/count/dmg only.
 *
 * R3-B extras (mutable, preserved by every with*() copy):
 *  - {@link #charged}   crossbow load state (session-only, like enchants),
 *  - {@link #container} backpack / shulker-box contents (27 slots),
 *  - {@link #pages} / {@link #title} / {@link #author} book data,
 *  - {@link #arrowEffect} tipped-arrow kind (poison / spectral),
 *  - {@link #enchantId} / {@link #enchantLevel} the enchant pair.
 *  {@link #writeExt}/{@link #readExt} round-trip all of them through the
 *  SaveManager EXT5 marker (see the R3-B SaveManager patch).
 */
public final class ItemStack {
    public final int id;      // block or item id; AIR = empty stack (W1: was byte)
    public final int count;
    /** Used durability of tools/armor (0 = pristine). */
    public final int dmg;

    /** Enchantment id (0 = none): 1 Sharpness, 2 Efficiency, 3 Protection,
     *  4 Unbreaking. */
    public int enchantId;
    /** Enchantment level 1..3 (meaningful only when enchantId > 0). */
    public int enchantLevel;

    // ---- R3-B extra data (mutable, session-persistent via EXT5) -------------
    /** Crossbow load state: true once the 1.5 s load finished. Session-only
     *  (lost on save like enchantments - vanilla reloads are fast). */
    public boolean charged;
    /** Per-stack container contents (Backpack item / shulker box stack):
     *  null unless this stack can hold items; lazily created on first open. */
    public ItemStack[] container;
    /** Book pages (Book and Quill / Written Book): up to 50 pages of 256 chars. */
    public String[] pages;
    /** Written-book title (null until signed). */
    public String title;
    /** Written-book author (null until signed). */
    public String author;
    /** Tipped-arrow kind carried by an arrow stack: 0 none, 1 poison,
     *  2 spectral. (Spectral/poison arrows are separate items; this field
     *  exists so future bow-pick variants can be stored on one stack.) */
    public int arrowEffect;

    /** Max book pages / page chars (vanilla book-and-quill limits). */
    public static final int BOOK_MAX_PAGES = 50;
    public static final int BOOK_MAX_PAGE_CHARS = 256;
    /** Arrow-effect ids for {@link #arrowEffect}. */
    public static final int ARROW_PLAIN    = 0;
    public static final int ARROW_POISON   = 1;
    public static final int ARROW_SPECTRAL = 2;

    public static final int ENCH_NONE       = 0;
    public static final int ENCH_SHARPNESS  = 1;
    public static final int ENCH_EFFICIENCY = 2;
    public static final int ENCH_PROTECTION = 3;
    public static final int ENCH_UNBREAKING = 4;
    // ---- R3-B enchant extensions (trident / crossbow / fishing rod) --------
    //  New ids above the vanilla four; the enchanting table can offer them
    //  once Game.enchantTargetFor maps the new items (see the R3-B patch).
    public static final int ENCH_LOYALTY    = 5;
    public static final int ENCH_RIPTIDE    = 6;
    public static final int ENCH_CHANNELING = 7;
    public static final int ENCH_MULTISHOT  = 8;
    public static final int ENCH_LUCK_SEA   = 9;

    public static final ItemStack EMPTY = new ItemStack(Block.AIR, 0);

    public ItemStack(int id, int count) {
        this(id, count, 0);
    }

    public ItemStack(int id, int count, int dmg) {
        this.id = id;
        this.count = count;
        this.dmg = Math.max(0, dmg);
    }

    private ItemStack(int id, int count, int dmg, int enchantId, int enchantLevel) {
        this.id = id;
        this.count = count;
        this.dmg = Math.max(0, dmg);
        this.enchantId = enchantId;
        this.enchantLevel = enchantLevel;
    }

    /** Full copy including every R3-B extra (container array is shared by
     *  reference - it is a per-logical-stack object, not per-copy). */
    public ItemStack copy() {
        ItemStack c = new ItemStack(id, count, dmg, enchantId, enchantLevel);
        c.charged = charged;
        c.container = container;
        c.pages = pages;
        c.title = title;
        c.author = author;
        c.arrowEffect = arrowEffect;
        return c;
    }

    public boolean isEmpty() { return id == Block.AIR || count <= 0; }

    /** True when this stack can store items (backpack / shulker stack). */
    public boolean hasContainer() { return container != null; }

    /** Lazily creates (and returns) the 27-slot container of this stack. */
    public ItemStack[] openContainer() {
        if (container == null) {
            container = new ItemStack[27];
            java.util.Arrays.fill(container, EMPTY);
        }
        return container;
    }

    public ItemStack withCount(int newCount) {
        ItemStack c = copy();
        return newCount == count ? c : rewrap(c, id, newCount, dmg);
    }

    public ItemStack withDmg(int newDmg) {
        ItemStack c = copy();
        return newDmg == dmg ? c : rewrap(c, id, count, newDmg);
    }

    /** Returns an enchanted copy of this stack (same id/count/damage). */
    public ItemStack withEnchant(int enchantId, int enchantLevel) {
        ItemStack c = copy();
        c.enchantId = enchantId;
        c.enchantLevel = enchantLevel;
        return c;
    }

    /** Immutable-core rebuild helper used by the with*() copies. */
    private static ItemStack rewrap(ItemStack extras, int id, int count, int dmg) {
        ItemStack out = new ItemStack(id, count, Math.max(0, dmg),
                extras.enchantId, extras.enchantLevel);
        out.charged = extras.charged;
        out.container = extras.container;
        out.pages = extras.pages;
        out.title = extras.title;
        out.author = extras.author;
        out.arrowEffect = extras.arrowEffect;
        return out;
    }

    /** Largest stack of this id that still has room (vanilla stack limit). */
    public int roomLeft() {
        return Math.max(0, VanillaData.maxStack(id) - count);
    }

    /** Merges up to the id's vanilla max stack of src into this stack; returns leftover count. */
    public static int mergeInto(ItemStack into, int fromId, int fromCount) {
        if (into.isEmpty()) return fromCount;
        int max = VanillaData.maxStack(into.id);
        return Math.max(0, fromCount - (max - into.count));
    }

    @Override
    public String toString() {
        return isEmpty() ? "Empty" : Items.nameOf(id) + " x" + count;
    }

    // ---- R3-B extended serialization (SaveManager EXT5 marker) ---------------

    /** Extra-data flag bits for the EXT5 stack record. */
    private static final int EXT_FLAG_CHARGED     = 0x01;
    private static final int EXT_FLAG_CONTAINER   = 0x02;
    private static final int EXT_FLAG_PAGES       = 0x04;
    private static final int EXT_FLAG_TITLE       = 0x08;
    private static final int EXT_FLAG_AUTHOR      = 0x10;
    private static final int EXT_FLAG_ARROW_EFFECT= 0x20;
    private static final int EXT_FLAG_ENCHANT     = 0x40;

    /**
     * Writes a stack WITH the R3-B extras (16-bit id + count + dmg + extras).
     * Format: writeShort(id&0xFFFF), writeInt(count), writeInt(dmg),
     * writeByte(flags), then only the flagged payloads. The enchant pair
     * (byte enchantId, byte enchantLevel) rides under {@link #EXT_FLAG_ENCHANT}
     * and is written/read only when present, so older records without the
     * flag still parse (version-safe extension).
     */
    public static void writeExt(DataOutputStream out, ItemStack s) throws IOException {
        if (s == null || s.isEmpty()) {
            out.writeShort(0);
            out.writeInt(0);
            out.writeInt(0);
            out.writeByte(0);
            return;
        }
        boolean hasEnchant = s.enchantId != ENCH_NONE || s.enchantLevel != 0;
        int flags = 0;
        if (s.charged) flags |= EXT_FLAG_CHARGED;
        if (s.container != null) flags |= EXT_FLAG_CONTAINER;
        if (s.pages != null) flags |= EXT_FLAG_PAGES;
        if (s.title != null) flags |= EXT_FLAG_TITLE;
        if (s.author != null) flags |= EXT_FLAG_AUTHOR;
        if (s.arrowEffect != ARROW_PLAIN) flags |= EXT_FLAG_ARROW_EFFECT;
        if (hasEnchant) flags |= EXT_FLAG_ENCHANT;
        out.writeShort(s.id & 0xFFFF);
        out.writeInt(s.count);
        out.writeInt(s.dmg);
        out.writeByte(flags);
        if (s.container != null) {
            out.writeInt(s.container.length);
            for (ItemStack c : s.container) writeExt(out, c);
        }
        if (s.pages != null) {
            out.writeInt(s.pages.length);
            for (String pg : s.pages) {
                out.writeUTF(pg == null ? "" : pg.substring(0, Math.min(pg.length(), BOOK_MAX_PAGE_CHARS)));
            }
        }
        if (s.title != null) out.writeUTF(s.title);
        if (s.author != null) out.writeUTF(s.author);
        if (s.arrowEffect != ARROW_PLAIN) out.writeInt(s.arrowEffect);
        if (hasEnchant) {
            out.writeByte(s.enchantId);
            out.writeByte(s.enchantLevel);
        }
    }

    /** Inverse of {@link #writeExt} (returns EMPTY for the empty record). */
    public static ItemStack readExt(DataInputStream in) throws IOException {
        int id = in.readUnsignedShort();
        int count = in.readInt();
        int dmg = in.readInt();
        int flags = in.readUnsignedByte();
        if (id == Block.AIR || count <= 0) {
            return EMPTY;
        }
        ItemStack s = new ItemStack(id, count, dmg);
        if ((flags & EXT_FLAG_CHARGED) != 0) s.charged = true;
        if ((flags & EXT_FLAG_CONTAINER) != 0) {
            int n = in.readInt();
            ItemStack[] c = new ItemStack[n];
            for (int i = 0; i < n; i++) c[i] = readExt(in);
            s.container = c;
        }
        if ((flags & EXT_FLAG_PAGES) != 0) {
            int n = in.readInt();
            String[] pages = new String[n];
            for (int i = 0; i < n; i++) pages[i] = in.readUTF();
            s.pages = pages;
        }
        if ((flags & EXT_FLAG_TITLE) != 0) s.title = in.readUTF();
        if ((flags & EXT_FLAG_AUTHOR) != 0) s.author = in.readUTF();
        if ((flags & EXT_FLAG_ARROW_EFFECT) != 0) s.arrowEffect = in.readInt();
        if ((flags & EXT_FLAG_ENCHANT) != 0) {
            s.enchantId = in.readUnsignedByte();
            s.enchantLevel = in.readUnsignedByte();
        }
        return s;
    }
}
