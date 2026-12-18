package com.mineclone.world;

import java.util.Random;

/**
 * Weather state machine: CLEAR - RAIN - THUNDER cycles driven by seeded
 * random timers. Pure simulation (no rendering), so it is self-testable
 * and can be persisted with the world.
 *
 * Effects consumed by the game: sky dimming multiplier, rain/thunder audio,
 * the on-screen rain overlay, lightning flash, and wet-look fog.
 */
public final class Weather {
    public enum State { CLEAR, RAIN, THUNDER }

    // durations in seconds (randomized around these).
    // E6b (calmer world): precipitation used to cover ~39% of play time and
    // thunder struck every 7-16 s - the first minute of a session regularly
    // turned into rain + wind + thunder at once. Clear weather now dominates
    // and storms are shorter and rarer.
    public static final float CLEAR_MIN = 150f, CLEAR_MAX = 420f;
    public static final float RAIN_MIN = 60f, RAIN_MAX = 110f;
    public static final float THUNDER_MIN = 25f, THUNDER_MAX = 45f;

    public State state = State.CLEAR;
    /** Seconds left in the current state; when it hits 0 the state changes. */
    public float timer = 60f;
    /** 0..1 lightning flash intensity (decays fast after a strike). */
    public float flash = 0f;
    private float nextStrike = 0f;

    /** How much rain dims the sky/sunlight (1.0 = no weather). */
    public float skyFactor() {
        return switch (state) {
            case CLEAR -> 1.0f;
            case RAIN -> 0.62f;
            case THUNDER -> 0.48f;
        };
    }

    public boolean raining() { return state != State.CLEAR; }

    /** Transitions toward clear sky smoothly (for fog/audio fades). */
    public float wetness;   // smoothed 0..1, lerped by the caller or here

    /** Advances the machine. {@code outdoor} = the player is under open sky
     *  (lightning strikes and flash only matter outdoors). */
    public void update(float dt, long seed, boolean outdoor) {
        timer -= dt;
        if (timer <= 0) advance(seed);

        if (state == State.THUNDER) {
            nextStrike -= dt;
            if (nextStrike <= 0) {
                flash = 1.0f;
                // vanilla pacing: a rare distant boom, not a drum roll
                nextStrike = 12f + new Random(seed + (long) (timer * 1000)).nextFloat() * 10f;
                strikeJustHappened = true;
            }
        }
        // fast flash decay
        flash = Math.max(0f, flash - dt * 3.5f);

        float target = state == State.CLEAR ? 0f : 1f;
        wetness += (target - wetness) * Math.min(1f, dt * 0.5f);
    }

    /** Set by update() when a lightning bolt struck this tick (sound hook). */
    public boolean strikeJustHappened;

    private void advance(long seed) {
        Random r = new Random(seed ^ (long) (timer * 7919));
        switch (state) {
            case CLEAR -> {
                state = r.nextFloat() < 0.85f ? State.RAIN : State.THUNDER;
                if (state == State.RAIN) timer = RAIN_MIN + r.nextFloat() * (RAIN_MAX - RAIN_MIN);
                else {
                    timer = THUNDER_MIN + r.nextFloat() * (THUNDER_MAX - THUNDER_MIN);
                    nextStrike = 2f;
                }
            }
            case RAIN -> {
                if (r.nextFloat() < 0.2f) {
                    state = State.THUNDER;
                    timer = THUNDER_MIN + r.nextFloat() * (THUNDER_MAX - THUNDER_MIN);
                    nextStrike = 2f;
                } else {
                    state = State.CLEAR;
                    timer = CLEAR_MIN + r.nextFloat() * (CLEAR_MAX - CLEAR_MIN);
                }
            }
            case THUNDER -> {
                state = State.CLEAR;
                timer = CLEAR_MIN + r.nextFloat() * (CLEAR_MAX - CLEAR_MIN);
            }
        }
    }

    /** Forces a state (chat command / QA); resets the timer sensibly. */
    public void set(State s, long seed) {
        state = s;
        flash = 0f;
        strikeJustHappened = false;
        switch (s) {
            case CLEAR -> timer = 300f;   // a calm first minutes after entering
            case RAIN -> timer = RAIN_MAX;
            case THUNDER -> { timer = THUNDER_MAX; nextStrike = 1.5f; }
        }
    }
}
