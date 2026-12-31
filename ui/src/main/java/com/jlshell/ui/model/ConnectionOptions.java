package com.jlshell.ui.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.jlshell.core.model.ConnectionType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 非敏感协议参数。表单、数据库和项目包都只保留对应类型的已知字段。 */
public final class ConnectionOptions {
    private ConnectionOptions() {}

    public static Map<String, String> normalize(ConnectionType type, Map<String, String> options) {
        if (options == null || options.isEmpty()) return Map.of();
        List<String> keys = switch (type) {
            case SERIAL -> List.of("baudRate", "dataBits", "stopBits", "parity");
            case RSH -> List.of("localUser", "command");
            case EXTENSION -> List.of("provider", "kind");
            default -> List.of();
        };
        var values = new HashMap<String, String>();
        for (String key : keys) {
            String value = options.get(key);
            if (value != null) values.put(key, value);
        }
        return Map.copyOf(values);
    }

    public static String encode(Map<String, String> options) {
        var json = new JsonObject();
        options.forEach(json::addProperty);
        return json.toString();
    }

    public static Map<String, String> decode(String stored) {
        if (stored == null || stored.isBlank() || stored.equals("{}")) return Map.of();
        try {
            return fromJson(JsonParser.parseString(stored));
        } catch (JsonParseException ignored) {
            // Invalid settings must not prevent loading other profiles.
            return Map.of();
        }
    }

    public static Map<String, String> fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) return Map.of();
        var values = new HashMap<String, String>();
        element.getAsJsonObject().entrySet().forEach(entry -> {
            JsonElement value = entry.getValue();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                values.put(entry.getKey(), value.getAsString());
            }
        });
        return values;
    }
}
