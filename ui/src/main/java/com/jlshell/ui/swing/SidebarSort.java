package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionProfile;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.Function;

/** 侧栏同级连接的排序优先级。空规则保留 SidebarOrder 的手动顺序。 */
record SidebarSort(List<Rule> rules) {
    private static final SidebarSort BY_NAME = single(Field.NAME, false);
    private static final String PREFIX = "v1:";

    enum Field {
        TYPE(SidebarProtocol::key, SidebarSort::compareNames),
        TAG(p -> p.tags().isEmpty() ? null : p.tags().getFirst(), SidebarSort::compareNames),
        NAME(ConnectionProfile::displayName, SidebarSort::compareNames),
        HOST(SidebarSort::host, SidebarSort::compareNames),
        PORT(p -> p.port() > 0 ? p.port() : null, Integer::compare),
        MODIFIED(ConnectionProfile::updatedAt, Instant::compareTo);

        private final Comparator<ConnectionProfile> ascending;
        private final Comparator<ConnectionProfile> descending;

        <T> Field(Function<ConnectionProfile, T> key, Comparator<T> order) {
            ascending = Comparator.comparing(key, Comparator.nullsLast(order));
            descending = Comparator.comparing(key, Comparator.nullsLast(order.reversed()));
        }
    }

    record Rule(Field field, boolean descending) {
        Rule {
            Objects.requireNonNull(field);
        }
    }

    SidebarSort {
        rules = List.copyOf(rules);
        var seen = EnumSet.noneOf(Field.class);
        for (Rule rule : rules) {
            if (!seen.add(rule.field())) throw new IllegalArgumentException("Duplicate sort field");
        }
    }

    private static SidebarSort single(Field field, boolean descending) {
        return new SidebarSort(List.of(new Rule(field, descending)));
    }

    static SidebarSort parse(String value) {
        return switch (value) {
            case "name" -> BY_NAME;
            case "custom" -> new SidebarSort(List.of());
            case "type" -> single(Field.TYPE, false);
            case "modified-newest" -> single(Field.MODIFIED, true);
            case "modified-oldest" -> single(Field.MODIFIED, false);
            case null, default -> parseRules(value);
        };
    }

    private static SidebarSort parseRules(String value) {
        if (value == null || !value.startsWith(PREFIX)) return BY_NAME;
        var rules = new ArrayList<Rule>();
        try {
            for (String token : value.substring(PREFIX.length()).split(",", Field.values().length + 1)) {
                int colon = token.indexOf(':');
                if (colon < 1) return BY_NAME;
                Field field = Field.valueOf(token.substring(0, colon).toUpperCase(Locale.ROOT));
                String direction = token.substring(colon + 1);
                if (!direction.equals("asc") && !direction.equals("desc")) return BY_NAME;
                rules.add(new Rule(field, direction.equals("desc")));
            }
            return new SidebarSort(rules);
        } catch (IllegalArgumentException malformed) {
            return BY_NAME;
        }
    }

    String preset() {
        if (rules.isEmpty()) return "custom";
        if (rules.size() == 1) {
            Rule rule = rules.getFirst();
            if (rule.field() == Field.MODIFIED) return rule.descending() ? "modified-newest" : "modified-oldest";
            if (rule.field() == Field.NAME && !rule.descending()) return "name";
            if (rule.field() == Field.TYPE && !rule.descending()) return "type";
        }
        return null;
    }

    String encode() {
        String preset = preset();
        if (preset != null) return preset;
        var encoded = new StringJoiner(",", PREFIX, "");
        for (Rule rule : rules) {
            encoded.add(rule.field().name().toLowerCase(Locale.ROOT) + (rule.descending() ? ":desc" : ":asc"));
        }
        return encoded.toString();
    }

    int compare(ConnectionProfile left, ConnectionProfile right) {
        if (rules.isEmpty()) return 0;
        for (Rule rule : rules) {
            var field = rule.field();
            int result = (rule.descending() ? field.descending : field.ascending).compare(left, right);
            if (result != 0) return result;
        }
        int byName = Field.NAME.ascending.compare(left, right);
        if (byName != 0) return byName;
        return Objects.toString(left.id(), "").compareTo(Objects.toString(right.id(), ""));
    }

    private static String host(ConnectionProfile profile) {
        String target = profile.host();
        if (target == null || target.isBlank()) return null;
        if (profile.connectionType() != ConnectionType.EXTENSION) return target;
        if (!target.contains("://")) {
            if (!SidebarProtocol.key(profile).equals("browser")) return target;
            if (!target.startsWith("//")) target = "//" + target;
        }
        try {
            // 浏览器等扩展保存完整 URL，主机排序只比较域名或 IP。
            return URI.create(target).getHost();
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    /** 忽略大小写，数字段按数值比较，无需转换为固定长度的整数。 */
    static int compareNames(String left, String right) {
        int i = 0, j = 0;
        while (i < left.length() && j < right.length()) {
            char a = left.charAt(i), b = right.charAt(j);
            if (isDigit(a) && isDigit(b)) {
                int startA = i, startB = j;
                while (i < left.length() && isDigit(left.charAt(i))) i++;
                while (j < right.length() && isDigit(right.charAt(j))) j++;
                int digitsA = startA, digitsB = startB;
                while (digitsA < i && left.charAt(digitsA) == '0') digitsA++;
                while (digitsB < j && right.charAt(digitsB) == '0') digitsB++;
                int byLength = Integer.compare(i - digitsA, j - digitsB);
                if (byLength != 0) return byLength;
                while (digitsA < i) {
                    int byDigit = left.charAt(digitsA++) - right.charAt(digitsB++);
                    if (byDigit != 0) return byDigit;
                }
                int byPadding = Integer.compare(i - startA, j - startB);
                if (byPadding != 0) return byPadding;
            } else {
                int diff = Character.toLowerCase(Character.toUpperCase(a))
                        - Character.toLowerCase(Character.toUpperCase(b));
                if (diff != 0) return diff;
                i++;
                j++;
            }
        }
        return Integer.compare(left.length() - i, right.length() - j);
    }

    private static boolean isDigit(char ch) {
        return ch >= '0' && ch <= '9';
    }
}
