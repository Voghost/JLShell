package com.jlshell.terminal.model;

/** Maps the saved slider value to the amount of native material visible through a surface. */
public final class GlassTransparency {
    public static final int MAX_TERMINAL = 95;

    private GlassTransparency() {}

    public static double effectivePercent(double requested, int maximum) {
        double value = Math.clamp(requested, 0, maximum);
        // Lift the usual range proportionally, by at most seven percentage points.
        // Taper near the upper limit so every slider step still has an effect.
        return value + Math.min(7, .25 * Math.min(value, maximum - value));
    }
}
