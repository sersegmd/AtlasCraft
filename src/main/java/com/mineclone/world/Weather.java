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

    // ---- 26.2 lightning strike position (charged-creeper trigger path) -------
    //  The classic game bolts land near the player; nothing in this weather
    //  machine knows where the camera is, so systems that DO know (the mob
    //  simulator reports its own positions every frame via noteFocus()) feed
    //  the aim point below. When a bolt strikes, it lands on the aim point
    //  with a small scatter and the landing cell is published for consumers.

    /** The point bolts strike around (block coords); last reported by any
     *  consumer, defaults to the origin. */
    public double focusX, focusY, focusZ;
    /** World cell the most recent bolt struck (block coords). Valid whenever
     *  {@link #strikeJustHappened} is true (and readable afterwards). */
    public double strikeX, strikeY, strikeZ;
    /** Monotonic counter incremented on every strike. Consumers remember the
     *  last value they saw and re-process when it changes - robust against
     *  strikeJustHappened being consumed/cleared by another system (the game
     *  audio hook clears it the same frame). */
    public long strikeSeq = 0;
    /** Horizontal scatter radius of one bolt around the focus point. */
    public static final double STRIKE_SCATTER = 5.0;

    /** Remembers the aim point (called by per-frame sim code that knows a
     *  world position, e.g. every mob's update). */
    public void noteFocus(double x, double y, double z) {
        focusX = x; focusY = y; focusZ = z;
    }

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

    /** The live weather machine (Game constructs exactly one); simulation
     *  code that runs without a reference to the game can reach the current
     *  state through this static handle. */
    public static Weather active;
    /** Nano-timestamp of the last update() call: consumers of the static
     *  handle only act while the weather is being actively driven (the game
     *  loop), never on a stale test/old instance. */
    volatile long lastUpdateNanos = 0;

    /** True while some game loop is actively calling update() (fresh within
     *  a few frames); guards consumers against stale static handles. */
    public boolean activelyDriven() {
        return lastUpdateNanos != 0
                && System.nanoTime() - lastUpdateNanos < 250_000_000L;
    }

    /** Advances the machine. {@code outdoor} = the player is under open sky
     *  (lightning strikes and flash only matter outdoors). */
    public void update(float dt, long seed, boolean outdoor) {
        active = this;
        lastUpdateNanos = System.nanoTime();
        timer -= dt;
        if (timer <= 0) advance(seed);

        if (state == State.THUNDER) {
            nextStrike -= dt;
            if (nextStrike <= 0) {
                flash = 1.0f;
                // vanilla pacing: a rare distant boom, not a drum roll
                nextStrike = 12f + new Random(seed + (long) (timer * 1000)).nextFloat() * 10f;
                strikeJustHappened = true;
                // publish the landing cell: aimed at the focus with scatter
                double a = Math.random() * Math.PI * 2;
                double r = Math.random() * STRIKE_SCATTER;
                strikeX = focusX + Math.cos(a) * r;
                strikeY = focusY;
                strikeZ = focusZ + Math.sin(a) * r;
                strikeSeq++;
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
