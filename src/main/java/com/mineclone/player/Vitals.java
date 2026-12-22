package com.mineclone.player;

import com.mineclone.inventory.Items;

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

    // ---- Potion effects (26.2 brewing) --------------------------------------
    /** Walk/sprint speed multiplier (1 = normal, 1.3 = Speed potion). */
    public float effectSpeed = 1f;
    /** Melee damage multiplier (1 = normal, 1.5 = Strength potion). */
    public float effectStrength = 1f;
    /** Seconds left of each timed effect (0 = inactive). */
    public float effectRegenLeft;
    public float effectNightLeft;
    public float effectFireLeft;
    // HUD-facing timers for the multiplier effects (they have no multiplier
    // to read the remaining time from).
    public float effectSpeedLeft;
    public float effectStrengthLeft;
    private float regenPotionTimer = POTION_REGEN_EVERY;

    /** Seconds between regeneration potion heals. */
    public static final float POTION_REGEN_EVERY = 2.5f;
    /** Potion effect durations (seconds). */
    public static final float POTION_SPEED_SECONDS = 90f;
    public static final float POTION_STRENGTH_SECONDS = 90f;
    public static final float POTION_REGEN_SECONDS = 45f;
    public static final float POTION_NIGHT_SECONDS = 120f;
    public static final float POTION_FIRE_SECONDS = 90f;
    /** Effect magnitudes. */
    public static final float POTION_SPEED_MULT = 1.30f;
    public static final float POTION_STRENGTH_MULT = 1.50f;

    /**
     * Applies the effect of a drunk potion id. Unknown potion ids are
     * ignored (the drink flow still returns the glass bottle).
     */
    public void applyPotion(int potionItemId) {
        if (potionItemId == Items.POTION_SPEED) {
            effectSpeed = POTION_SPEED_MULT;
            effectSpeedLeft = POTION_SPEED_SECONDS;
        } else if (potionItemId == Items.POTION_STRENGTH) {
            effectStrength = POTION_STRENGTH_MULT;
            effectStrengthLeft = POTION_STRENGTH_SECONDS;
        } else if (potionItemId == Items.POTION_REGEN) {
            effectRegenLeft = POTION_REGEN_SECONDS;
            regenPotionTimer = 0f;   // first heal lands right away
        } else if (potionItemId == Items.POTION_NIGHT_VISION) {
            effectNightLeft = POTION_NIGHT_SECONDS;
        } else if (potionItemId == Items.POTION_FIRE_RES) {
            effectFireLeft = POTION_FIRE_SECONDS;
        }
    }

    /**
     * Advances the potion timers for one step: countdowns run out, the
     * multipliers snap back to 1 when their potion expires, Regeneration
     * heals 1 HP every 2.5 s through the same direct-hp path the natural
     * regeneration uses, and Night Vision pushes its strength into the
     * world renderer (1 while active, 0 otherwise).
     */
    public void tickEffects(float dt) {
        if (effectSpeedLeft > 0) {
            effectSpeedLeft -= dt;
            if (effectSpeedLeft <= 0) { effectSpeedLeft = 0; effectSpeed = 1f; }
        } else {
            effectSpeed = 1f;
        }
        if (effectStrengthLeft > 0) {
            effectStrengthLeft -= dt;
            if (effectStrengthLeft <= 0) { effectStrengthLeft = 0; effectStrength = 1f; }
        } else {
            effectStrength = 1f;
        }
        if (effectRegenLeft > 0) {
            effectRegenLeft -= dt;
            if (hp > 0 && hp < MAX_HP) {
                regenPotionTimer -= dt;
                if (regenPotionTimer <= 0) {
                    regenPotionTimer = POTION_REGEN_EVERY;
                    hp = Math.min(MAX_HP, hp + 1);
                }
            }
            if (effectRegenLeft <= 0) effectRegenLeft = 0;
        }
        if (effectNightLeft > 0) {
            effectNightLeft -= dt;
            if (effectNightLeft <= 0) effectNightLeft = 0;
        }
        if (effectFireLeft > 0) {
            effectFireLeft -= dt;
            if (effectFireLeft <= 0) effectFireLeft = 0;
        }
        com.mineclone.render.WorldRenderer.setNightVision(effectNightLeft > 0 ? 1f : 0f);
    }

    /** True while at least one potion effect is active (HUD icons). */
    public boolean anyEffectActive() {
        return effectSpeedLeft > 0 || effectStrengthLeft > 0
                || effectRegenLeft > 0 || effectNightLeft > 0 || effectFireLeft > 0;
    }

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

    /** Classic fall-damage curve: full block past the safe height (B4: read
     *  from Config instead of a duplicated 4.5 literal) costs 1 HP per block
     *  (the value is in half-hearts, like everything else). */
    public static int fallDamage(double fallDistance) {
        double safe = com.mineclone.Config.FALL_DAMAGE_START;
        if (fallDistance <= safe) return 0;
        return (int) ((fallDistance - safe) * 2.0);
    }

    /** Structured damage reason for sounds / HUD feedback. */
    public enum Damage { NONE, DROWNED, STARVED, DIED }
}
