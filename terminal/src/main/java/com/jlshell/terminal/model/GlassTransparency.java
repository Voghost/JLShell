package com.jlshell.terminal.model;

/** Maps the saved slider value to the amount of native material visible through a surface. */
public final class GlassTransparency {
    public static final int MAX_TERMINAL = 95;
    private static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");

    private GlassTransparency() {}

    /** AppKit's dark material still passes a lot of white from a bright window.
     * Keep the usual range close to charcoal, with full travel at both ends. */
    public static double darkSurfacePercent(double requested, int maximum) {
        if (!MAC) return effectivePercent(requested, maximum);
        double value = Math.clamp(requested, 0, maximum);
        if (value == 0) return 0;
        // At the default sliders this passes 11% of the material through the frame
        // and 12.5% through the terminal. No desktop sampling is needed.
        return value * (.25 + .75 * value / maximum);
    }

    public static double effectivePercent(double requested, int maximum) {
        double value = Math.clamp(requested, 0, maximum);
        // Lift the usual range proportionally, by at most seven percentage points.
        // Taper near the upper limit so every slider step still has an effect.
        return value + Math.min(7, .25 * Math.min(value, maximum - value));
    }
}
