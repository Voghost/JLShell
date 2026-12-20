package com.jlshell.ui.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 一个输入项对应一个标签。保留最早的写法和输入顺序，兼容旧版分隔文本。 */
public final class ConnectionTags {
    private static final Pattern LEGACY_SEPARATOR = Pattern.compile("[,，、;；\\p{Cc}\\p{Zl}\\p{Zp}]+");
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]+");

    private ConnectionTags() {}

    public static List<String> parse(String text) {
        if (text == null || text.isBlank()) return List.of();
        return normalize(List.of(LEGACY_SEPARATOR.split(text)));
    }

    public static List<String> normalize(List<String> tags) {
        if (tags == null || tags.isEmpty()) return List.of();
        var unique = new LinkedHashMap<String, String>();
        for (String value : tags) {
            if (value == null) continue;
            String tag = LINE_BREAKS.matcher(value).replaceAll(" ").strip();
            if (!tag.isEmpty()) unique.putIfAbsent(tag.toLowerCase(Locale.ROOT), tag);
        }
        return List.copyOf(unique.values());
    }

    public static String encode(List<String> tags) {
        if (tags.isEmpty()) return "";
        JsonArray array = new JsonArray();
        tags.forEach(array::add);
        return array.toString();
    }

    public static List<String> decode(String stored) {
        if (stored != null && stored.startsWith("[\"")) {
            try {
                return fromJson(JsonParser.parseString(stored));
            } catch (JsonParseException ignored) {
                // 兼容旧版以方括号或引号开头的标签。
            }
        }
        return parse(stored);
    }

    /** 项目配置与手动 JSON 导入均接受标签数组或旧版分隔文本。 */
    public static List<String> fromJson(JsonElement element) {
        if (element == null || element.isJsonNull()) return List.of();
        if (element.isJsonArray()) {
            var tags = element.getAsJsonArray().asList().stream()
                    .filter(value -> value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())
                    .map(JsonElement::getAsString).toList();
            return normalize(tags);
        }
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? parse(element.getAsString()) : List.of();
    }
}
