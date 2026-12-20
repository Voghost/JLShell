package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.AppTheme;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static com.jlshell.ui.swing.ConnectionSystem.*;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionSystemTest {
    @Test void recognizesDistributionNamesAliasesAndVersionedHosts() {
        for (var system : values()) assertEquals(system, detect(system.label()));
        assertEquals(MACOS, detect("Darwin 24.6"));
        assertEquals(MACOS, detect("Mac OS X"));
        assertEquals(WINDOWS, detect("prod-WIN11.local"));
        assertEquals(WINDOWS, detect("Microsoft Windows Server 2022"));
        assertEquals(UBUNTU, detect("Linux node-02 6.8.0 Ubuntu 24.04 LTS"));
        assertEquals(ARCH, detect("测试_ArchLinux02"));
        assertEquals(CENTOS, detect("CentOS Stream 9"));
        assertEquals(DEBIAN, detect("Debian GNU/Linux 12 (bookworm)"));
        assertEquals(DEBIAN, detect("debain-12.example"));
        assertEquals(RED_HAT, detect("RHEL9.3"));
        assertEquals(RED_HAT, detect("Red Hat Enterprise Linux"));
        assertEquals(LINUX, detect("GNU/Linux x86_64"));
        assertEquals(UNKNOWN, detect(null));
        assertEquals(UNKNOWN, detect("archive-search.twin.example"));
        assertEquals(UNKNOWN, detect("192.0.2.2"));
    }

    @Test void usesOnlyLocalOsOrSavedDisplayFields() {
        assertEquals(detect(System.getProperty("os.name")), guess(profile(ConnectionType.LOCAL_SHELL,
                "win11", "ubuntu", "arch", List.of("debian"))));
        assertEquals(ARCH, guess(profile(ConnectionType.SSH, "arch", null, null, List.of())));
        assertEquals(CENTOS, guess(profile(ConnectionType.SSH, "db", "centos7.example", null, List.of())));
        assertEquals(UBUNTU, guess(profile(ConnectionType.SSH, "Linux", "192.0.2.2", "Ubuntu", List.of())));
        assertEquals(DEBIAN, guess(profile(ConnectionType.SSH, "web", null, null, List.of("prod", "Debian"))));
        assertEquals(UNKNOWN, guess(profile(ConnectionType.SSH, "db", "192.0.2.2", null, List.of())));
        assertEquals(UNKNOWN, guess(null));
    }

    @Test void preparesScalableGlyphsWithThemeAwareColorsAndAServerFallback() throws Exception {
        prepareIcons();
        var ubuntu = UBUNTU.icon();
        prepareIcons();
        assertSame(ubuntu, UBUNTU.icon());
        assertEquals(new WorkbenchIcon(WorkbenchIcon.Kind.SERVER), UNKNOWN.icon());
        SwingUtilities.invokeAndWait(() -> {
            for (var theme : List.of(AppTheme.LIGHT, AppTheme.DARK)) {
                SwingTheme.install(theme, "#8573ff", null, 13);
                var label = new JLabel();
                for (var system : values()) {
                    if (system == UNKNOWN) continue;
                    var icon = system.icon();
                    assertNotEquals(UNKNOWN.icon(), icon, system.label());
                    assertEquals(16, icon.getIconWidth());
                    assertEquals(16, icon.getIconHeight());
                    var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
                    var g = image.createGraphics();
                    try {
                        g.scale(2, 2);
                        icon.paintIcon(label, g, 0, 0);
                    } finally {
                        g.dispose();
                    }
                    int pixels = 0, solid = 0;
                    int expected = SwingTheme.color("icon").getRGB();
                    for (int y = 0; y < 32; y++) {
                        for (int x = 0; x < 32; x++) {
                            int pixel = image.getRGB(x, y);
                            if (pixel >>> 24 == 0) continue;
                            if (pixel >>> 24 == 255) {
                                assertEquals(expected, pixel, system.label());
                                solid++;
                            }
                            assertTrue(x > 0 && y > 0 && x < 31 && y < 31, system.label());
                            pixels++;
                        }
                    }
                    assertTrue(pixels > 32, system.label());
                    assertTrue(solid > 0, system.label());
                }
            }
        });
    }

    @Test void manualSelectionOverridesOnlyTheVisibleIcon() {
        prepareIcons();
        assertSame(ARCH.icon(), ConnectionIcons.icon("", ARCH));
        assertSame(ARCH.icon(), ConnectionIcons.icon("unknown-key", ARCH));
        assertSame(UNKNOWN.icon(), ConnectionIcons.icon(null, null));
        assertSame(UNKNOWN.icon(), ConnectionIcons.icon("server", ARCH));
        assertSame(UBUNTU.icon(), ConnectionIcons.icon("ubuntu", ARCH));
        for (String key : List.of("terminal", "computer", "database", "cloud", "container", "network",
                "storage", "web", "security", "docker")) {
            var icon = ConnectionIcons.icon(key, UNKNOWN);
            assertNotEquals(UNKNOWN.icon(), icon, key);
            assertSame(icon, ConnectionIcons.icon(key, DEBIAN));
        }
    }

    @Test void selectorPreviewsBothPopupAndSelectedIconAndLocalizesNames() throws Exception {
        prepareIcons();
        var locale = Locale.getDefault();
        try {
            SwingUtilities.invokeAndWait(() -> {
                SwingTheme.install(AppTheme.LIGHT, "#8573ff", null, 13);
                var i18n = new I18nService(Locale.CHINA);
                var box = ConnectionIcons.selector("ubuntu", i18n);
                IdeaFormStyle.apply(box);
                assertEquals("ubuntu", ConnectionIcons.selectedKey(box));
                var list = new JList<String>();
                var renderer = box.getRenderer();
                var selected = (JLabel) renderer.getListCellRendererComponent(list, "ubuntu", -1, false, false);
                assertEquals("Ubuntu", selected.getText());
                assertSame(UBUNTU.icon(), selected.getIcon());
                for (int i = 0; i < box.getItemCount(); i++) {
                    String key = box.getItemAt(i);
                    var row = (JLabel) renderer.getListCellRendererComponent(list, key, i, true, false);
                    assertFalse(row.getText().isBlank() || row.getText().startsWith("connection."), key);
                    assertNotNull(row.getIcon());
                    if (!key.isEmpty()) assertSame(ConnectionIcons.icon(key, UNKNOWN), row.getIcon(), key);
                }
                box.setSelectedItem("database");
                assertEquals("database", ConnectionIcons.selectedKey(box));
                var database = (JLabel) renderer.getListCellRendererComponent(list, "database", -1, false, false);
                assertEquals("数据库", database.getText());
                i18n.setLocale(Locale.ENGLISH);
                assertEquals("Database", ((JLabel) renderer.getListCellRendererComponent(list, "database",
                        -1, false, false)).getText());
                box.setSelectedIndex(0);
                assertEquals("", ConnectionIcons.selectedKey(box));
                assertEquals("", ConnectionIcons.selectedKey(ConnectionIcons.selector("future-icon", i18n)));
            });
        } finally {
            Locale.setDefault(locale);
        }
    }

    private static ConnectionProfile profile(ConnectionType type, String name, String host,
                                             String description, List<String> tags) {
        return new ConnectionProfile("id", name, host, 22, "ubuntu", AuthenticationType.PASSWORD,
                HostKeyVerificationMode.STRICT, description, "/home/debian", false, null, type,
                null, null, Instant.EPOCH, tags);
    }
}
