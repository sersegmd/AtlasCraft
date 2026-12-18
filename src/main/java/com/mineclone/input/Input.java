package com.mineclone.input;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryUtil;

import java.nio.DoubleBuffer;

/**
 * Keyboard / mouse state collected through GLFW callbacks. The game reads
 * the state once per frame and clears transient events at end of frame.
 */
public final class Input {
    public static final int KEY_LAST = GLFW.GLFW_KEY_LAST;

    public final boolean[] down = new boolean[KEY_LAST + 1];
    private final boolean[] pressed = new boolean[KEY_LAST + 1];

    public boolean mouseLeft, mouseRight;
    private boolean pressedLeft, pressedRight;

    /** Characters typed this frame (GLFW char callback), drained by the chat box. */
    private final StringBuilder charAccum = new StringBuilder();

    private double deltaAccX, deltaAccY;
    private double lastCursorX = -1, lastCursorY = -1;
    private final DoubleBuffer cursorX = MemoryUtil.memAllocDouble(1);
    private final DoubleBuffer cursorY = MemoryUtil.memAllocDouble(1);
    private double centerX, centerY;
    private int scrollAcc;

    // ---- GLFW callbacks -----------------------------------------------------

    public void onKey(long window, int key, int scancode, int action, int mods) {
        if (key < 0 || key > KEY_LAST) return;
        if (action == GLFW.GLFW_PRESS) {
            down[key] = true;
            pressed[key] = true;
        } else if (action == GLFW.GLFW_RELEASE) {
            down[key] = false;
        }
    }

    public void onMouseButton(long window, int button, int action, int mods) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            mouseLeft = action == GLFW.GLFW_PRESS;
            if (action == GLFW.GLFW_PRESS) pressedLeft = true;
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            mouseRight = action == GLFW.GLFW_PRESS;
            if (action == GLFW.GLFW_PRESS) pressedRight = true;
        }
    }

    public void onScroll(long window, double xoff, double yoff) {
        scrollAcc += (int) Math.signum(yoff);
    }

    /** GLFW char callback: printable characters typed by the user. */
    public void onChar(long window, int codepoint) {
        if (codepoint >= 32 && codepoint != 127) {
            charAccum.appendCodePoint(codepoint);
        }
    }

    /** Returns and clears all characters typed since the last call. */
    public String drainChars() {
        String s = charAccum.toString();
        charAccum.setLength(0);
        return s;
    }

    // ---- Per-frame access ---------------------------------------------------

    public void setCenter(double cx, double cy) {
        centerX = cx;
        centerY = cy;
        if (lastCursorX < 0) {
            lastCursorX = cx;
            lastCursorY = cy;
        }
    }

    /** Mouse movement since the last call, then recentres the cursor. */
    public double[] consumeLookDelta(long window) {
        cursorX.position(0);
        cursorY.position(0);
        GLFW.glfwGetCursorPos(window, cursorX, cursorY);
        double dx = cursorX.get(0) - centerX;
        double dy = cursorY.get(0) - centerY;
        GLFW.glfwSetCursorPos(window, centerX, centerY);
        return new double[] {dx, dy};
    }

    public int consumeScroll() {
        int s = scrollAcc;
        scrollAcc = 0;
        return s;
    }

    public boolean consumePressed(int key) {
        boolean p = pressed[key];
        pressed[key] = false;
        return p;
    }

    public boolean consumeMouseLeftPress() {
        boolean p = pressedLeft;
        pressedLeft = false;
        return p;
    }

    public boolean consumeMouseRightPress() {
        boolean p = pressedRight;
        pressedRight = false;
        return p;
    }

    public void clearTransient() {
        java.util.Arrays.fill(pressed, false);
        pressedLeft = false;
        pressedRight = false;
        scrollAcc = 0;
    }

    public void free() {
        MemoryUtil.memFree(cursorX);
        MemoryUtil.memFree(cursorY);
    }
}
