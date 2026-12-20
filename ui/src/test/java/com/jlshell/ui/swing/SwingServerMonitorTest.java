package com.jlshell.ui.swing;

import com.jlshell.ui.model.ServerMonitorSnapshot;
import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;

class SwingServerMonitorTest {
    private static ServerMonitorSnapshot sample(long tick, String failure) {
        return new ServerMonitorSnapshot(tick, "srv-production", "Debian GNU/Linux 13", "Linux 6.12", "192.0.2.19", "eth0", "17:06:42 CST",
                new ServerMonitorSnapshot.Resource("32%", "8 cores · Load 1.84", 20 + tick % 30, 32, "Linux 6.12"),
                new ServerMonitorSnapshot.Resource("24%", "3.1 GB / 12.6 GB", 24 + tick % 5, 24, "剩余 9.5 GB"),
                new ServerMonitorSnapshot.Resource("↓ 1.3 MB/s", "↑ 421 KB/s", 40000 + (tick % 6) * 3000, -1, "eth0 · 192.0.2.19"),
                new ServerMonitorSnapshot.Resource("23%", "24 GB / 113 GB", 23, 23, "剩余 89 GB"), failure);
    }
    private static Component named(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container parent) for (Component child : parent.getComponents()) {
            Component result = named(child, name); if (result != null) return result;
        }
        return null;
    }
    private static void layout(Container parent) { parent.doLayout(); for (Component c : parent.getComponents()) if (c instanceof Container child) layout(child); }
    private static void screenshot(JComponent view, String file, int width, int height) throws Exception {
        view.setSize(width, height); layout(view);
        BufferedImage image = new BufferedImage(width * 2, height * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics(); graphics.scale(2, 2); view.printAll(graphics); graphics.dispose();
        Path target = Path.of("target", "review", file + ".png"); Files.createDirectories(target.getParent());
        javax.imageio.ImageIO.write(image, "png", target.toFile());
    }
    private static final class NativeSettingsProbeForMonitor {
        static java.util.List<Component> labels(Component root) {
            java.util.List<Component> result = new java.util.ArrayList<>();
            if (root instanceof JLabel) result.add(root);
            if (root instanceof Container parent) for (Component child : parent.getComponents()) result.addAll(labels(child));
            return result;
        }
        static java.util.List<JScrollPane> scrolls(Component root) {
            java.util.List<JScrollPane> result = new java.util.ArrayList<>();
            if (root instanceof JScrollPane scroll) result.add(scroll);
            if (root instanceof Container parent) for (Component child : parent.getComponents()) result.addAll(scrolls(child));
            return result;
        }
    }
    @Test void processRowsRetainCommandNamesAndRejectHeaders() {
        var cpu = (MonitorDetailData.Cpu) MonitorDetailData.parse("cpu", """
                Load average: 0.25 0.40 0.88
                CPU(s): 8
                Model name: Fixture processor
                ---PROCESSES---
                PID USER CPU MEM RSS CMD
                 42 root 12.5 3.1 1024 /usr/bin/java app name
                invalid
                """);
        assertEquals(java.util.List.of("0.25", "0.40", "0.88"), cpu.load());
        var rows = cpu.processes();
        assertEquals(1, rows.size());
        assertEquals("42", rows.getFirst().pid());
        assertEquals("/usr/bin/java app name", rows.getFirst().command());
        assertEquals(1024L * 1024, rows.getFirst().resident());
    }

    @Test void decodesMemoryNetworkAndMountsWithoutInventingMissingValues() {
        var memory = (MonitorDetailData.Memory) MonitorDetailData.parse("mem", """
                  total used free shared buff/cache available
                Mem:  16384000 6553600 4751360 256 5079040 9781248
                Swap: 8388608 3355443 5033165
                ---SWAP---
                Swap: N/A
                ---PROCESSES---
                42 root 10.0 1.0 65536 java
                """);
        assertEquals(40, memory.physical().percent());
        assertEquals(40, memory.swap().percent());
        assertEquals(9781248L * 1024, memory.physical().available());
        assertEquals(1, memory.processes().size());
        var mac = (MonitorDetailData.Memory) MonitorDetailData.parse("mem",
                "Total: 17179869184 B\nSwap: total = 2048.00M used = 320.00M free = 1728.00M");
        assertEquals(16L * 1024 * 1024 * 1024, mac.physical().total());
        assertEquals(-1, mac.physical().available());
        assertEquals(16, mac.swap().percent());
        var network = (MonitorDetailData.Network) MonitorDetailData.parse("ip", """
                ---ADDRESS---
                eth0 UP 192.0.2.8/24 fe80::d22/64
                eth1 DOWN
                ---ROUTE---
                default via 192.0.2.1 dev eth0 proto dhcp
                192.0.2.0/24 dev eth0 proto kernel
                """);
        assertEquals(java.util.List.of("192.0.2.8/24", "fe80::d22/64"), network.interfaces().getFirst().addresses());
        assertTrue(network.interfaces().get(1).addresses().isEmpty());
        assertEquals(new MonitorDetailData.Route("default", "192.0.2.1", "eth0"), network.routes().getFirst());
        var mounts = (MonitorDetailData.Storage) MonitorDetailData.parse("disk", """
                Filesystem 1024-blocks Used Available Capacity iused ifree %iused Mounted on
                /dev/disk1 1048576 524288 524288 50% 15 1000 1% /Volumes/Work Files
                /dev/disk2 2097152 524288 1572864 25% 23 1000 2% /
                """);
        assertEquals("/", mounts.mounts().getFirst().path());
        assertEquals("/Volumes/Work Files", mounts.mounts().getLast().path());
        assertEquals(1024L * 1024 * 1024, mounts.mounts().getLast().total());
    }
    @Test void glassMetricsLeaveTheDockVisibleThroughTheGridAndTiles() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            try (var monitor = new SwingServerMonitor(new I18nService(Locale.SIMPLIFIED_CHINESE),
                    ignored -> CompletableFuture.completedFuture(""))) {
                var root = new JRootPane();
                root.setContentPane(monitor);
                WorkbenchGlass.setTransparency(root, 24);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                monitor.accept(sample(1, null));
                monitor.setSize(1150, 80);
                layout(monitor);
                Component cpu = named(monitor, "monitor.cpu");
                Point corner = SwingUtilities.convertPoint(cpu, 0, 0, monitor);
                var image = new BufferedImage(1150, 80, BufferedImage.TYPE_INT_ARGB_PRE);
                var graphics = image.createGraphics();
                try {
                    monitor.paint(graphics);
                    assertEquals(0, image.getRGB(corner.x + cpu.getWidth() + 3, corner.y + cpu.getHeight() / 2) >>> 24);
                    int tile = image.getRGB(corner.x + 12, corner.y + 3) >>> 24;
                    assertTrue(tile > 0 && tile < 255);
                    root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                    monitor.paint(graphics);
                    assertEquals(255, image.getRGB(corner.x + 12, corner.y + 3) >>> 24);
                } finally { graphics.dispose(); }
            }
        });
    }

    @Test void onlyExpandedVisibleMonitorRequestsProcessesAndAvoidsOverlap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            var requests = new java.util.ArrayList<String>();
            var pending = new CompletableFuture<String>();
            try (var view = new SwingServerMonitor(new I18nService(Locale.ENGLISH), type -> {
                requests.add(type);
                return pending;
            })) {
                var root = new JPanel();
                root.add(view);
                root.addNotify();
                try {
                    view.setSize(1100, 72);
                    layout(view);
                    view.accept(sample(1, null));
                    assertTrue(requests.isEmpty());
                    view.setSize(1100, 360);
                    layout(view);
                    view.accept(sample(2, null));
                    view.accept(sample(3, null));
                    assertEquals(java.util.List.of("topCpu"), requests);
                    view.setSize(1100, 72);
                    layout(view);
                    pending.complete("");
                } finally { root.removeNotify(); }
            }
        });
    }

    @Test void nativeLayoutUpdatesWithoutGrowingAndAdaptsToWidthAndTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingServerMonitor view = null;
            try {
                SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
                view = new SwingServerMonitor(new I18nService(Locale.SIMPLIFIED_CHINESE), type -> CompletableFuture.completedFuture("fixture"));
                for (int i = 1; i <= 70; i++) view.accept(sample(i, null));
                view.setSize(1150, 345); layout(view);
                var ranking = (MonitorProcesses) named(view, "monitor.ranking");
                ranking.updateRows("""
                        load 1.84 1.27 0.89
                        swap 524288 4194304
                        counts 213 3 144 1 0
                        1203 service 48.1 7.8 1034240 Sl 03:20:11 java
                        351 postgres 21.4 4.3 573440 S 2-12:30:10 postgres worker
                        982 www-data 10.8 0.4 51200 S 05:14 nginx
                        466 redis 4.2 0.9 118784 Ssl 1-20:02:13 redis-server
                        443 root 1.0 0.1 12288 Ss 04:22 sshd
                        """);
                screenshot(view, "server-monitor-expanded", 1150, 345);
                assertTrue(ranking.isVisible());
                var table = (JTable) named(view, "monitor.ranking.rows");
                assertEquals(5, table.getRowCount());
                assertEquals("postgres worker", table.getValueAt(1, 0));
                assertTrue(named(view, "monitor.cpu.trend").getHeight() > 60);
                ranking.updateRows("""
                        load 1.84 1.27 0.89
                        swap 524288 4194304
                        counts 213 3 144 1 0
                        120312 service 48.1 7.8 1034240 Sl 03:20:11 java
                        351 postgres 21.4 4.3 573440 S 2-12:30:10 postgres worker
                        982 www-data 10.8 0.4 51200 S 05:14 nginx
                        466 redis 4.2 0.9 118784 Ssl 1-20:02:13 redis-server
                        443 root 1.0 0.1 12288 Ss 04:22 sshd
                        564 root 0.9 0.3 42000 S 00:34 dockerd
                        871 root 0.7 0.2 20800 S 01:21 containerd
                        200 root 0.5 0.1 12980 S 02:01 systemd
                        105 root 0.2 0.1 10240 S 00:28 cron
                        401 root 0.1 0.1 8534 S 04:12 rsyslogd
                        """);
                screenshot(view, "server-monitor-side", 344, 657);
                assertEquals(4, table.getColumnCount());
                assertEquals("1010.0 MB", table.getValueAt(0, 3));
                assertTrue(named(view, "monitor.disk.trend").getHeight() >= 24);
                assertEquals(10, table.getRowCount());
                assertTrue(table.getHeight() > table.getParent().getHeight());
                assertTrue(table.getColumnModel().getTotalColumnWidth() <= table.getParent().getWidth());
                assertTrue(table.getToolTipText(new java.awt.event.MouseEvent(table,
                        java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, 5, 5, 0, false)).contains("03:20:11"));
                view.setSize(1150, 345); layout(view);
                assertEquals(8, table.getColumnCount());
                screenshot(view, "server-monitor-dark", 1150, 205);
                assertNull(ranking.getParent());
                assertEquals(named(view, "monitor.cpu").getY(), named(view, "monitor.disk").getY());
                assertTrue(named(view, "monitor.cpu").getHeight() >= 110);
                screenshot(view, "server-monitor-narrow-dark", 600, 330);
                assertTrue(named(view, "monitor.ip").getY() > named(view, "monitor.cpu").getY());
                screenshot(view, "server-monitor-minimum-dark", 1150, 64);
                for (String metric : new String[]{"cpu", "mem", "ip", "disk"}) {
                    JComponent tile = (JComponent) named(view, "monitor." + metric);
                    assertEquals(false, tile.getClientProperty("monitor.chartsVisible"), "Minimum height must hide charts");
                    for (Component child : NativeSettingsProbeForMonitor.labels(tile))
                        assertTrue(child.getHeight() >= child.getFontMetrics(child.getFont()).getHeight(), "Compact text must be fully visible");
                    var inlineLabels = NativeSettingsProbeForMonitor.labels(tile);
                    assertEquals(3, inlineLabels.size());
                    assertTrue(inlineLabels.getFirst().getFont().isBold(), "Metric title must be bold");
                    assertFalse(inlineLabels.get(1).getFont().isBold(), "Metric value must use regular weight");
                    assertFalse(inlineLabels.get(2).getFont().isBold(), "Metric detail must use regular weight");
                    int center = inlineLabels.getFirst().getY() + inlineLabels.getFirst().getHeight() / 2;
                    for (Component label : inlineLabels)
                        assertTrue(Math.abs(center - label.getY() - label.getHeight() / 2) <= 1, "Compact metrics must share a single row");
                }
                assertTrue(NativeSettingsProbeForMonitor.scrolls(view).stream().noneMatch(s -> s.getVerticalScrollBar().isVisible()), "Wide minimum-height monitor must not need scrolling");
                JLabel info = (JLabel) named(view, "monitor.info");
                assertNotNull(info.getIcon());
                assertTrue(info.getToolTipText().contains("每 3 秒更新"));
                assertEquals("17:06:42 CST", ((JLabel) named(view, "monitor.state")).getText());
                screenshot(view, "server-monitor-default-dark", 1150, 138);
                assertEquals(true, ((JComponent) named(view, "monitor.cpu")).getClientProperty("monitor.chartsVisible"));
                screenshot(view, "server-monitor-compact-dark", 1150, 104);
                assertTrue(named(view, "monitor.cpu.trend").getHeight() >= 20);
                SwingTheme.install(AppTheme.LIGHT, "#3574f0", "SansSerif", 13); SwingTheme.update(view);
                screenshot(view, "server-monitor-light", 1150, 205);
                assertEquals(UIManager.getColor("Panel.background"), view.getBackground());
                view.accept(sample(70, "Timeout"));
                assertTrue(((JLabel) named(view, "monitor.state")).getText().contains("更新失败"));
                view.disconnected();
                assertFalse(named(view, "monitor.cpu").isEnabled());
                assertTrue(((JLabel) named(view, "monitor.state")).getText().contains("已断开"));
                view.close();
                view.accept(sample(72, null));
                assertTrue(((JLabel) named(view, "monitor.state")).getText().contains("已断开"));
            } catch (Exception error) { throw new RuntimeException(error); }
            finally { if (view != null) view.close(); }
        });
    }

    @Test void visualDetailsShowStructuredValuesInBothThemes() throws Exception {
        String longMounts = java.util.stream.IntStream.range(0, 32)
                .mapToObj(index -> "tmpfs 1048576 32768 1015808 4% /run/containers/" + "a".repeat(80) + "/" + index)
                .collect(java.util.stream.Collectors.joining("\n"));
        var fixtures = java.util.Map.of(
                "mem", """
                        total used free shared buff/cache available
                        Mem: 15Gi 6.3Gi 396Mi 302Mi 8.3Gi 9.3Gi
                        Swap: 8.0Gi 3.2Gi 4.8Gi
                        ---PROCESSES---
                        42 root 4.2 9.1 1480196 java
                        132 demo 0.3 3.3 544000 worker
                        """,
                "ip", """
                        ---ADDRESS---
                        eth0 UP 192.0.2.19/24 fe80::19/64
                        eth1 DOWN
                        ---ROUTE---
                        default via 192.0.2.1 dev eth0
                        192.0.2.0/24 dev eth0 proto kernel
                        """,
                "disk", """
                        Filesystem 1024-blocks Used Available Capacity Mounted on
                        /dev/sda1 118489088 25165824 93323264 23% /
                        /dev/sdb1 1895825408 1107296256 788529152 59% /data
                        """ + longMounts,
                "os", "Static hostname: srv-production\nOperating System: Debian GNU/Linux 13\nArchitecture: x86-64");
        SwingUtilities.invokeAndWait(() -> {
            var i18n = new I18nService(Locale.SIMPLIFIED_CHINESE);
            for (AppTheme theme : AppTheme.values()) {
                SwingTheme.install(theme, "#3574f0", "SansSerif", 13);
                for (var fixture : fixtures.entrySet()) {
                    var contents = new MonitorDetailView(i18n, () -> {});
                    String type = fixture.getKey();
                    contents.reset(type, i18n.get("sysinfo." + ("ip".equals(type) ? "network" : type)),
                            "srv-production  ·  Debian GNU/Linux 13", 75, 90);
                    contents.update(MonitorDetailData.parse(type, fixture.getValue()));
                    contents.updateSample(sample(4, null), java.util.List.of(15_000d, 87_000d, 42_000d, 58_000d));
                    var surface = new JPanel(new BorderLayout());
                    surface.setBackground(SwingTheme.color("popup"));
                    surface.add(contents);
                    String label = switch (type) {
                        case "mem" -> "交换空间";
                        case "ip" -> "默认路由";
                        case "disk" -> "根分区已用 23%";
                        default -> "x86-64";
                    };
                    assertTrue(NativeSettingsProbeForMonitor.labels(contents).stream()
                            .map(JLabel.class::cast).anyMatch(text -> label.equals(text.getText())));
                    try {
                        screenshot(surface, "server-monitor-detail-" + type + "-" + theme.name().toLowerCase(Locale.ROOT), 652, 434);
                    } catch (Exception error) { throw new RuntimeException(error); }
                    var close = named(contents, "monitor.closeDetails");
                    assertEquals(new Dimension(20, 20), close.getSize());
                    if ("disk".equals(type)) {
                        var table = (JTable) named(contents, "monitor.mounts");
                        assertEquals(34, table.getRowCount());
                        assertEquals("/data", table.getValueAt(1, 0));
                        var usage = (JLabel) table.prepareRenderer(table.getCellRenderer(1, 3), 1, 3);
                        assertEquals("59%", usage.getText());
                        var viewport = (JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, table);
                        assertEquals(viewport.getExtentSize().width, table.getWidth());
                        Rectangle tableArea = SwingUtilities.convertRectangle(table,
                                new Rectangle(0, 0, table.getWidth(), table.getHeight()), viewport.getView());
                        assertTrue(viewport.getViewRect().intersection(tableArea).height / table.getRowHeight() >= 10,
                                "A full mount list must fit at least ten rows without scrolling");
                    }
                }
            }
        });
    }
}
