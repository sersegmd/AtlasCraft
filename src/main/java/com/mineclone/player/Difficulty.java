package com.mineclone.player;

/**
 * World difficulty (classic 4 levels). Chosen on the Create New World
 * screen, stored in world.meta, switchable with /difficulty.
 *
 *  - PEACEFUL: no hostile mobs spawn, existing ones vanish, hunger never
 *    drains and health regenerates quickly.
 *  - EASY: hostile mob damage x0.7, starving stops at 10 HP.
 *  - NORMAL: the classic balance (mob damage x1, starving stops at 1 HP).
 *  - HARD: mob damage x1.4, starving can kill.
 */
public enum Difficulty {
    PEACEFUL("Peaceful", 0f, 1, true),
    EASY("Easy", 0.7f, 10, false),
    NORMAL("Normal", 1f, 1, false),
    HARD("Hard", 1.4f, 0, false);

    public final String label;
    /** Multiplier applied to hostile mob damage. */
    public final float mobDamageMul;
    /** Lowest HP starvation can grind you down to (0 = death). */
    public final int starveFloor;
    /** True for the no-threat mode (hostiles removed, fast regen). */
    public final boolean peaceful;

    Difficulty(String label, float mobDamageMul, int starveFloor, boolean peaceful) {
        this.label = label;
        this.mobDamageMul = mobDamageMul;
        this.starveFloor = starveFloor;
        this.peaceful = peaceful;
    }

    public static Difficulty parse(String s) {
        return switch (s.toLowerCase()) {
            case "peaceful", "0" -> PEACEFUL;
            case "easy", "1" -> EASY;
            case "normal", "2" -> NORMAL;
            case "hard", "3" -> HARD;
            default -> null;
        };
    }
}
