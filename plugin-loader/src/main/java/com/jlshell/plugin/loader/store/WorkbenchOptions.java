package com.jlshell.plugin.loader.store;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Optional host-side metadata for a PROGRAM plugin's existing Swing workbench. */
public record WorkbenchOptions(String icon, int order, boolean exclusive, boolean acceptsSsh) {
    public static final WorkbenchOptions LEGACY = new WorkbenchOptions("chat", 500, false, true);

    static WorkbenchOptions parse(JsonElement value) {
        if (value == null) return LEGACY;
        JsonObject object = value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
        JsonElement order = object.get("order");
        int priority = 500;
        if (order != null && order.isJsonPrimitive() && order.getAsJsonPrimitive().isNumber()) {
            try {
                priority = Integer.parseInt(order.getAsString());
            } catch (NumberFormatException ignored) {
                // A malformed presentation hint must not prevent the plugin from loading.
            }
        }
        JsonElement ssh = object.get("acceptsSsh");
        return new WorkbenchOptions(string(object, "icon", "plugin"), priority,
                "exclusive".equals(string(object, "navigation", "shared")),
                ssh != null && ssh.isJsonPrimitive() && ssh.getAsJsonPrimitive().isBoolean() && ssh.getAsBoolean());
    }

    private static String string(JsonObject object, String key, String fallback) {
        JsonElement field = object.get(key);
        return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                ? field.getAsString() : fallback;
    }
}
