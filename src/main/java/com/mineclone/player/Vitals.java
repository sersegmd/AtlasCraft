package com.mineclone.player;

/**
 * Player vitals: health (20 HP = 10 hearts), hunger (20 = 10 icons with a
 * hidden saturation buffer), exertion exhaustion and the underwater air
 * supply (drowning). Pure simulation - no rendering or world dependencies -
 * so the headless self-test can drive it directly.
 *
 * Classic-style rules:
 *  - exhaustion accumulates from sprinting, jumping, swimming, mining and
 *    healing; every 4 points consume 1 saturation, then 1 hunger point,
 *  - natural regeneration requires hunger >= 18 and costs exhaustion,
 *  - hunger 0 starves the player down to 1 HP (never kills),
 *  - sprinting requires hunger > 6,
 *  - air lasts 15 s underwater (10 classic bubbles, one per 1.5 s);
 *    afterwards 1 HP of drowning damage per second. Air refills quickly
 *    in air.
 */
public final class Vitals {
    public static final int MAX_HP = 20;
    public static final int MAX_HUNGER = 20;
    public static final float AIR_MAX_SECONDS = 15.0f;
    /** Seconds of air supply per HUD bubble (15 s / 10 bubbles). */
    public static final float AIR_PER_BUBBLE = 1.5f;
    public static final float EXHAUSTION_THRESHOLD = 4.0f;

    // exhaustion costs (per second / per action)
    public static final float EX_SPRINT_PER_SEC = 0.28f;
    public static final float EX_SWIM_PER_SEC   = 0.10f;
    public static final float EX_WALK_PER_M     = 0.012f;
    public static final float EX_JUMP           = 0.06f;
    public static final float EX_JUMP_SPRINT    = 0.22f;
    public static final float EX_BREAK_BLOCK    = 0.02f;
    public static final float EX_REGEN          = 3.0f;

    public static final float REGEN_EVERY   = 2.0f;   // seconds per half-heart
    public static final int   REGEN_MIN_HUNGER = 18;
    public static final float STARVE_EVERY  = 4.0f;   // seconds per starve hit
    public static final int   STARVE_MIN_HP = 1;      // starving never kills
    public static final float DROWN_EVERY   = 1.0f;   // seconds per drown hit
    public static final float SPRINT_MIN_HUNGER = 6.01f;

    public int hp = MAX_HP;
    public int hunger = MAX_HUNGER;
    public float saturation = 5.0f;
    public float exhaustion = 0f;
    public float air = AIR_MAX_SECONDS;

    // ---- Experience (XP orbs from mobs and ores) ----------------------------
    public int level = 0;
    public int xp = 0;                    // progress into the current level
    public int xpToNext = 10;             // grows with every level

    /** Adds XP points, carrying levels; returns the number of level-ups. */
    public int addXp(int amount) {
        if (amount <= 0) return 0;
        xp += amount;
        int ups = 0;
        while (xp >= xpToNext) {
            xp -= xpToNext;
            level++;
            ups++;
            xpToNext = 10 + level * 4;
        }
        return ups;
    }

    /** True when the player can spend n levels (enchant-style costs). */
    public boolean canAffordLevels(int n) { return level >= n; }

    /** Spends n levels (never below 0). */
    public void spendLevels(int n) { level = Math.max(0, level - n); }

    private float regenTimer = REGEN_EVERY;
    private float starveTimer = STARVE_EVERY;
    private float drownTimer = DROWN_EVERY;

    public boolean dead() { return hp <= 0; }

    public boolean canSprint() {
        return hunger >= SPRINT_MIN_HUNGER;
    }

    /** Damage from any source; clamped at 0. Returns true if this killed. */
    public boolean damage(int amount) {
        if (amount <= 0 || hp <= 0) return false;
        hp -= amount;
        if (hp < 0) hp = 0;
        return hp == 0;
    }

    public void healFull() {
        hp = MAX_HP;
        hunger = MAX_HUNGER;
        saturation = 5.0f;
        exhaustion = 0f;
        air = AIR_MAX_SECONDS;
        regenTimer = REGEN_EVERY;
        starveTimer = STARVE_EVERY;
        drownTimer = DROWN_EVERY;
    }

    public void addExhaustion(float amount) {
        exhaustion += amount;
        while (exhaustion >= EXHAUSTION_THRESHOLD) {
            exhaustion -= EXHAUSTION_THRESHOLD;
            if (saturation > 0) {
                saturation = Math.max(0f, saturation - 1f);
            } else if (hunger > 0) {
                hunger--;
            }
        }
    }

    public void addWalk(double distance) {
        addExhaustion((float) (distance * EX_WALK_PER_M));
    }

    public void addJump(boolean sprinting) {
        addExhaustion(sprinting ? EX_JUMP_SPRINT : EX_JUMP);
    }

    public void eat(int hungerAdd, float satAdd) {
        hunger = Math.min(MAX_HUNGER, hunger + hungerAdd);
        saturation = Math.min(hunger, saturation + satAdd);
    }

    /**
     * Advances time-dependent vitals for one fixed step.
     *
     * @param hungerEnabled false in Creative (no depletion, no starving)
     * @param canDamage     false in Creative (no drowning damage)
     * @param sprinting     sprint key active this tick (exhaustion)
     * @param inWater       body in water (swim exhaustion)
     * @param headInWater   eye under water (air supply)
     * @return a damage event, or 0 for none
     */
    public Damage tick(float dt, boolean hungerEnabled, boolean canDamage,
                       boolean sprinting, boolean inWater, boolean headInWater) {
        return tick(dt, hungerEnabled, canDamage, sprinting, inWater, headInWater,
                1.0f, 1, false);
    }

    /** Difficulty-aware variant: hunger drain scale, starvation floor and
     *  the peaceful fast-regen rule. */
    public Damage tick(float dt, boolean hungerEnabled, boolean canDamage,
                       boolean sprinting, boolean inWater, boolean headInWater,
                       float hungerScale, int starveFloor, boolean peaceful) {
        Damage out = Damage.NONE;

        // ---- air / drowning -------------------------------------------------
        if (headInWater) {
            if (air > 0) {
                air = Math.max(0f, air - dt);
            } else if (canDamage) {
                drownTimer -= dt;
                if (drownTimer <= 0) {
                    drownTimer = DROWN_EVERY;
                    if (damage(1)) out = Damage.DIED;
                    else out = Damage.DROWNED;
                }
            }
        } else {
            if (air < AIR_MAX_SECONDS) {
                air = Math.min(AIR_MAX_SECONDS, air + dt * 4f);
            }
            drownTimer = DROWN_EVERY;
        }

        if (hungerEnabled && hp > 0) {
            if (sprinting && !inWater) addExhaustion(EX_SPRINT_PER_SEC * dt * hungerScale);
            if (inWater) addExhaustion(EX_SWIM_PER_SEC * dt * hungerScale);

            // ---- natural regeneration: near-full food bar, or always on Peaceful
            boolean regenOk = peaceful || hunger >= REGEN_MIN_HUNGER;
            float regenEvery = peaceful ? REGEN_EVERY / 3f : REGEN_EVERY;
            if (regenOk && hp < MAX_HP) {
                regenTimer -= dt;
                if (regenTimer <= 0) {
                    regenTimer = regenEvery;
                    hp = Math.min(MAX_HP, hp + 1);
                    if (!peaceful) addExhaustion(EX_REGEN);
                }
            } else {
                regenTimer = regenEvery;
            }

            // ---- starvation: hunger 0 grinds health down to the floor ------
            if (hunger <= 0 && hp > Math.max(0, starveFloor)) {
                starveTimer -= dt;
                if (starveTimer <= 0) {
                    starveTimer = STARVE_EVERY;
                    damage(1);
                    out = starveFloor == 0 && hp == 0 ? Damage.DIED : Damage.STARVED;
                }
            } else {
                starveTimer = STARVE_EVERY;
            }
        } else {
            regenTimer = REGEN_EVERY;
            starveTimer = STARVE_EVERY;
        }
        return out;
    }

    /** Classic fall-damage curve: full block past the 4.5-block safe height
     *  costs 1 HP (the value is in half-hearts, like everything else). */
    public static int fallDamage(double fallDistance) {
        if (fallDistance <= 4.5) return 0;
        return (int) ((fallDistance - 4.5) * 2.0);
    }

    /** Structured damage reason for sounds / HUD feedback. */
    public enum Damage { NONE, DROWNED, STARVED, DIED }
}
