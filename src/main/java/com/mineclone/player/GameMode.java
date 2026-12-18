package com.mineclone.player;

/**
 * Centralized game-mode system (spec section 6). Every gameplay mechanic
 * asks the current mode for its rule instead of testing booleans scattered
 * across the code, so Survival and Creative can never conflict.
 */
public enum GameMode {
    SURVIVAL(
            "Survival",
            false,   // flight allowed
            false,   // instant block breaking
            false,   // unlimited block placement (blocks are consumed)
            false,   // immune to all damage
            true,    // hunger depletes
            true,    // fall damage
            true,    // items drop on death
            true),   // block placement consumes inventory
    CREATIVE(
            "Creative",
            true,    // unlimited flight (double-tap space)
            true,    // instant block breaking
            true,    // unlimited placement, no consumption
            true,    // immune to all damage (fall, mobs, drowning, starving)
            false,   // hunger never depletes
            false,   // no fall damage
            false,   // keep inventory on death (can't die anyway)
            false);  // blocks are not consumed

    public final String label;
    public final boolean canFly;
    public final boolean instantBreak;
    public final boolean unlimitedPlacement;
    public final boolean immuneToDamage;
    public final boolean hungerEnabled;
    public final boolean fallDamage;
    public final boolean dropItemsOnDeath;
    public final boolean consumesBlocks;

    GameMode(String label, boolean canFly, boolean instantBreak,
             boolean unlimitedPlacement, boolean immuneToDamage,
             boolean hungerEnabled, boolean fallDamage,
             boolean dropItemsOnDeath, boolean consumesBlocks) {
        this.label = label;
        this.canFly = canFly;
        this.instantBreak = instantBreak;
        this.unlimitedPlacement = unlimitedPlacement;
        this.immuneToDamage = immuneToDamage;
        this.hungerEnabled = hungerEnabled;
        this.fallDamage = fallDamage;
        this.dropItemsOnDeath = dropItemsOnDeath;
        this.consumesBlocks = consumesBlocks;
    }

    /** Parses "/gamemode" arguments; also accepts the classic letters. */
    public static GameMode parse(String s) {
        return switch (s.toLowerCase()) {
            case "survival", "s", "0" -> SURVIVAL;
            case "creative", "c", "1" -> CREATIVE;
            default -> null;
        };
    }
}
