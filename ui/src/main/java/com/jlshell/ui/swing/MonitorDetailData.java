package com.jlshell.ui.swing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Decode only fields the detail view can present. Missing fields remain unknown. */
sealed interface MonitorDetailData {
    record Cpu(String model, String cores, String architecture, List<String> load, List<Process> processes) implements MonitorDetailData {}
    record Memory(Usage physical, Usage swap, List<Process> processes) implements MonitorDetailData {}
    record Network(List<Interface> interfaces, List<Route> routes) implements MonitorDetailData {}
    record Storage(List<Mount> mounts) implements MonitorDetailData {}
    record SystemInfo(Map<String, String> fields) implements MonitorDetailData {}
    record Process(String pid, String user, double cpu, double memory, long resident, String command) {}
    record Interface(String name, String state, List<String> addresses) {}
    record Route(String destination, String gateway, String device) {}
    record Mount(String source, String path, long total, long available, int percent) {}
    record Usage(long total, long used, long available) {
        int percent() { return total > 0 && used >= 0 ? (int) Math.min(100, Math.round(100.0 * used / total)) : -1; }
    }

    Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    Pattern SIZE = Pattern.compile("(?i)^(\\d+(?:[.,]\\d+)?)\\s*([KMGTPE]?)(?:i?B?)?$");
    Pattern BSD_SWAP = Pattern.compile("(?i)\\b(total|used|free)\\s*=\\s*([\\d.]+\\s*[KMGTPE]?(?:i?B)?)");
    Pattern MOUNT = Pattern.compile("^(\\S.*?)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)%\\s+(.+)$");
    Pattern INODE_COLUMNS = Pattern.compile("^(?:\\d+\\s+){2}\\d+%\\s+");
    Pattern BRIEF_INTERFACE = Pattern.compile("^(\\S+)\\s+(UP|DOWN|UNKNOWN|DORMANT|LOWERLAYERDOWN|NOTPRESENT|TESTING)(?:\\s+(.*))?$");
    Pattern INET = Pattern.compile("\\binet6?\\s+(?:addr:\\s*)?(\\S+)");
    Pattern ADDRESS = Pattern.compile("(?:\\d{1,3}(?:\\.\\d{1,3}){3}|[\\da-fA-F]*:[\\da-fA-F:.]+)(?:%[\\w.-]+)?(?:/\\d+)?");

    static MonitorDetailData parse(String type, String text) {
        String output = text == null ? "" : text;
        String[] sections = output.split("(?m)^---PROCESSES---\\s*$", 2);
        String info = sections[0];
        return switch (type) {
            case "cpu" -> {
                var fields = fields(info);
                var load = NUMBER.matcher(fields.getOrDefault("Load average", "")).results().limit(3)
                        .map(match -> match.group().replace(',', '.')).toList();
                yield new Cpu(fields.get("Model name"), fields.get("CPU(s)"), fields.get("Architecture"), load, processes(sections));
            }
            case "mem" -> memory(info, processes(sections));
            case "ip" -> {
                String[] network = output.split("(?m)^---ROUTE---\\s*$", 2);
                yield new Network(interfaces(network[0]), network.length == 2 ? routes(network[1]) : List.of());
            }
            case "disk" -> storage(output);
            default -> new SystemInfo(fields(info));
        };
    }

    private static Map<String, String> fields(String text) {
        Map<String, String> values = new LinkedHashMap<>();
        text.lines().forEach(line -> {
            int colon = line.indexOf(':');
            if (colon > 0 && !line.substring(colon + 1).isBlank())
                values.putIfAbsent(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
        });
        return values;
    }

    private static Memory memory(String text, List<Process> processes) {
        Usage physical = new Usage(size(fields(text).get("Total")), -1, -1);
        Usage swap = new Usage(-1, -1, -1);
        int available = -1;
        for (String line : text.lines().toList()) {
            String[] columns = line.strip().split("\\s+");
            if ("total".equals(columns[0])) available = List.of(columns).indexOf("available") + 1;
            if ("Mem:".equals(columns[0]) && columns.length >= 4) {
                physical = new Usage(size(columns[1]), size(columns[2]),
                        available > 0 && available < columns.length ? size(columns[available]) : -1);
            } else if ("Swap:".equals(columns[0])) {
                if (columns.length >= 4 && size(columns[1]) >= 0) {
                    swap = new Usage(size(columns[1]), size(columns[2]), size(columns[3]));
                } else if (swap.total() < 0) {
                    var values = new LinkedHashMap<String, Long>();
                    var matcher = BSD_SWAP.matcher(line);
                    while (matcher.find()) values.put(matcher.group(1), size(matcher.group(2)));
                    swap = new Usage(values.getOrDefault("total", -1L), values.getOrDefault("used", -1L), values.getOrDefault("free", -1L));
                }
            }
        }
        return new Memory(physical, swap, processes);
    }

    private static List<Process> processes(String[] sections) {
        if (sections.length < 2) return List.of();
        var rows = new ArrayList<Process>();
        for (String line : sections[1].lines().toList()) {
            String[] values = line.strip().split("\\s+", 6);
            if (values.length == 6 && values[0].matches("\\d+")) {
                rows.add(new Process(values[0], values[1], decimal(values[2]), decimal(values[3]), size(values[4]), values[5]));
                if (rows.size() == 10) break;
            }
        }
        return List.copyOf(rows);
    }

    private static List<Interface> interfaces(String text) {
        var rows = new ArrayList<Interface>();
        Interface current = null;
        for (String line : text.lines().toList()) {
            if (line.isBlank() || line.startsWith("---")) continue;
            var brief = BRIEF_INTERFACE.matcher(line);
            if (brief.matches()) {
                var addresses = brief.group(3) == null ? List.<String>of() : java.util.Arrays.stream(brief.group(3).split("\\s+"))
                        .filter(address -> ADDRESS.matcher(address).matches()).toList();
                rows.add(new Interface(brief.group(1), brief.group(2), addresses));
                current = null;
            } else if (!Character.isWhitespace(line.charAt(0)) && (line.contains("flags=") || line.contains("Link encap:"))) {
                current = new Interface(line.split("[:\\s]", 2)[0], line.contains("<UP") ? "UP" : "", new ArrayList<>());
                rows.add(current);
            } else if (current != null) {
                var inet = INET.matcher(line);
                if (inet.find() && ADDRESS.matcher(inet.group(1)).matches()) current.addresses().add(inet.group(1));
            }
        }
        return rows.stream().map(row -> new Interface(row.name(), row.state(), List.copyOf(row.addresses()))).toList();
    }

    private static List<Route> routes(String text) {
        var rows = new ArrayList<Route>();
        int netstatDevice = -1;
        for (String line : text.lines().toList()) {
            String[] tokens = line.strip().split("\\s+");
            if ("Destination".equals(tokens[0])) {
                netstatDevice = Math.max(List.of(tokens).indexOf("Iface"), List.of(tokens).indexOf("Netif"));
            } else if (tokens.length > 1 && (tokens[0].equals("default") || ADDRESS.matcher(tokens[0]).matches())) {
                if (netstatDevice > 0) {
                    rows.add(new Route(tokens[0], tokens[1], netstatDevice < tokens.length ? tokens[netstatDevice] : ""));
                } else {
                    rows.add(new Route(tokens[0], following(tokens, "via"), following(tokens, "dev")));
                }
            }
        }
        return List.copyOf(rows);
    }

    private static String following(String[] tokens, String key) {
        int index = List.of(tokens).indexOf(key);
        return index >= 0 && index + 1 < tokens.length ? tokens[index + 1] : "";
    }

    private static Storage storage(String text) {
        var mounts = new ArrayList<Mount>();
        boolean inodes = text.lines().findFirst().orElse("").contains("%iused");
        for (String line : text.lines().toList()) {
            var mount = MOUNT.matcher(line.strip());
            if (!mount.matches()) continue;
            long total = size(mount.group(2));
            if (total <= 0) continue;
            String path = inodes ? INODE_COLUMNS.matcher(mount.group(6)).replaceFirst("") : mount.group(6);
            mounts.add(new Mount(mount.group(1), path, total, size(mount.group(4)),
                    (int) Math.min(100, decimal(mount.group(5)))));
        }
        mounts.sort(java.util.Comparator.comparing(mount -> !"/".equals(mount.path())));
        return new Storage(List.copyOf(mounts));
    }

    private static double decimal(String value) {
        try {
            double number = Double.parseDouble(value.replace(',', '.'));
            return Double.isFinite(number) && number >= 0 ? number : -1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    private static long size(String value) {
        if (value == null) return -1;
        var matcher = SIZE.matcher(value.strip());
        if (!matcher.matches()) return -1;
        String unit = matcher.group(2).toUpperCase(Locale.ROOT);
        int power = unit.isEmpty() ? (Character.isDigit(value.strip().charAt(value.strip().length() - 1)) ? 1 : 0)
                : "KMGTPE".indexOf(unit) + 1;
        return Math.round(decimal(matcher.group(1)) * Math.pow(1024, power));
    }
}
