package com.jlshell.ui.view;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.jlshell.plugin.api.connection.ConnectionKind;
import com.jlshell.plugin.loader.PluginManager;
import com.jlshell.program.plugin.loader.ProgramPluginManager;
import com.jlshell.ui.model.ConnectionFormData;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.service.I18nService;
import java.awt.Component;
import java.awt.Container;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import javax.swing.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionDialogProtocolsTest {
    private final I18nService labels = new I18nService(Locale.getDefault());
    private final Map<String, JlShellProgramPlugin> providers = new HashMap<>();
    private final ConnectionExtensions extensions = new ConnectionExtensions(
            new ProgramPluginManager(null, "0.3.11", new PluginManager(), null, null, null, null) {
                @Override public Map<String, JlShellProgramPlugin> activePlugins() { return Map.copyOf(providers); }
            }, labels);

    private ConnectionDialog.Editor edit(ConnectionFormData initial) {
        var editor = new ConnectionDialog.Editor(initial, List.of(), List.of(), null, null, 10, labels, null,
                extensions, extensions.entries());
        var root = new JRootPane();
        root.setContentPane(editor);
        root.setDefaultButton(new JButton());
        return editor;
    }

    @Test void keepsDraftsSeparateAndDoesNotSubmitHiddenSshCredentials() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var editor = edit(ConnectionFormData.empty("project"))) {
                var bar = (ConnectionTypeBar) find(editor, "connection-type");
                assertEquals(List.of("SSH", "TELNET", "RSH", "SERIAL", "LOCAL_SHELL", "WSL"),
                        bar.choices().stream().map(ConnectionTypeBar.Choice::key).toList());
                field(editor, "host").setText("ssh.example");
                field(editor, "user").setText("user1");
                field(editor, "password").setText("fixture");
                select(editor, "TELNET");
                assertNull(editor.submit());
                assertEquals("23", field(editor, "TELNET-port").getText());
                field(editor, "TELNET-target").setText("192.0.2.123:2323");
                assertNull(editor.submit(), "Do not silently connect to port 23");
                field(editor, "TELNET-target").setText("[2001:db8::1]");
                assertEquals("2001:db8::1", editor.submit().host());
                field(editor, "TELNET-target").setText("192.0.2.123");
                field(editor, "TELNET-port").setText("65536");
                assertNull(editor.submit());
                field(editor, "TELNET-port").setText("2323");
                var telnet = editor.submit();
                assertEquals(2323, telnet.port());
                assertEquals("", telnet.password());
                assertEquals("", telnet.username());
                assertEquals("192.0.2.123", telnet.displayName());
                select(editor, "RSH");
                field(editor, "RSH-target").setText("rsh.example");
                field(editor, "RSH-user").setText("remote");
                field(editor, "RSH-localUser").setText("local");
                field(editor, "RSH-command").setText("pwd");
                var rsh = editor.submit();
                assertEquals(Map.of("localUser", "local", "command", "pwd"), rsh.options());
                assertEquals(514, rsh.port());
                assertEquals("remote", rsh.username());
                select(editor, "WSL");
                assertEquals("WSL", editor.submit().displayName());
                field(editor, "WSL-distribution").setText("Ubuntu");
                field(editor, "WSL-user").setText("guest");
                assertEquals("Ubuntu", editor.submit().host());
                select(editor, "LOCAL_SHELL");
                assertEquals("", editor.submit().host());
                assertEquals(0, editor.submit().port());
                select(editor, "TELNET");
                assertEquals(telnet, editor.submit());
                select(editor, "SSH");
                assertEquals("ssh.example", editor.submit().host());
                assertEquals("fixture", editor.submit().password());
            }
        });
    }

    @Test void manualSerialNameAndCustomBaudSurviveEditingEvenWithoutAnAttachedDevice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var editor = edit(ConnectionFormData.empty(null))) {
                select(editor, "SERIAL");
                assertNull(editor.submit());
                var device = (JComboBox<?>) find(editor, "connection-SERIAL-device");
                var rate = (JComboBox<?>) find(editor, "connection-SERIAL-baudRate");
                device.getEditor().setItem("COM12");
                rate.getEditor().setItem("-10");
                assertNull(editor.submit());
                rate.getEditor().setItem("31250");
                assertTrue(editor.getRootPane().getDefaultButton().isEnabled());
                var data = editor.submit();
                assertEquals("COM12", data.host());
                assertEquals(Map.of("baudRate","31250","dataBits","8","stopBits","1","parity","none"), data.options());
                try (var reopened = edit(data)) { assertEquals(data, reopened.submit()); }
            }
        });
    }

    @Test void scrollsWholeButtonsAndPreservesThePluginAndKindWhenEditing() throws Exception {
        var plugin = new ExamplePlugin();
        providers.put(plugin.id(), plugin);
        SwingUtilities.invokeAndWait(() -> {
            try (var editor = edit(ConnectionFormData.empty(null))) {
                var bar = (ConnectionTypeBar) find(editor, "connection-type");
                assertEquals(15, bar.choices().size());
                bar.setSize(360, 64);
                bar.doLayout();
                String key = plugin.id() + ".demo8";
                var last = (JToggleButton) find(bar, "connection-type-" + key);
                assertFalse(last.isVisible());
                bar.select(14);
                assertTrue(last.isVisible());
                assertTrue(last.getX() + last.getWidth() <= last.getParent().getWidth());
                field(editor, key + "-target").setText("invalid");
                assertNull(editor.submit());
                field(editor, key + "-target").setText("target.example");
                var data = editor.submit();
                assertEquals(ConnectionType.EXTENSION, data.connectionType());
                assertEquals(Map.of("provider", plugin.id(), "kind", "demo8"), data.options());
                assertEquals(3389, data.port());
                try (var reopened = edit(data)) { assertEquals(data, reopened.submit()); }
                var imported = new ConnectionFormData(null, "", "target.example", 0, "", null, "", "", "", null,
                        "", null, false, null, ConnectionType.EXTENSION, null, null, null, List.of(), "", data.options());
                try (var reopened = edit(imported)) { assertEquals(3389, reopened.submit().port()); }
                providers.clear();
                assertNull(editor.submit(), "Provider disabled while dialog was open");
                try (var reopened = edit(data)) {
                    assertNull(reopened.submit(), "Unavailable types must not silently become SSH");
                    assertTrue(((JToggleButton) find(reopened, "connection-type-EXTENSION")).isSelected());
                }
            }
        });
    }

    @Test void resolvesOnlyTheSavedProviderAtOpenTime() {
        var plugin = new ExamplePlugin();
        var profile = new ConnectionProfile("a", "A", "target.example", 3389, "", null, null, "", null,
                false, null, ConnectionType.EXTENSION, null, null, null, List.of(), "",
                Map.of("provider", plugin.id(), "kind", "demo2"));
        assertThrows(IllegalStateException.class, () -> extensions.open(profile));
        assertDoesNotThrow(() -> SwingUtilities.invokeAndWait(() -> {
            providers.put("com.example.other", plugin);
            assertThrows(IllegalStateException.class, () -> extensions.open(profile));
            providers.put(plugin.id(), plugin);
            var first = (DemoView) extensions.open(profile);
            var second = (DemoView) extensions.open(profile);
            assertNotSame(first, second);
            assertEquals("target.example", first.getName());
            ConnectionExtensions.close(first);
            assertTrue(first.closed);
            assertFalse(second.closed);
            providers.remove(plugin.id());
            assertThrows(IllegalStateException.class, () -> extensions.open(profile));
            ConnectionExtensions.close(second);
        }));
    }

    static final class DemoView extends JPanel implements AutoCloseable {
        boolean closed;
        @Override public void close() { closed = true; }
    }

    private static JTextField field(Container panel, String id) {
        return (JTextField) find(panel, "connection-" + id);
    }

    private static void select(Container panel, String key) {
        ((AbstractButton) find(panel, "connection-type-" + key)).doClick(0);
    }

    private static Component find(Container panel, String name) {
        for (Component child : panel.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container nested) {
                Component result = find(nested, name);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static final class ExamplePlugin implements JlShellProgramPlugin {
        public String id() { return "com.example.pack"; }
        public String displayName() { return "Demo"; }
        public String description() { return "Demo"; }
        public String version() { return "1.0.0"; }
        public void activate(ProgramPluginContext context) {}
        public void deactivate() {}
        public List<ConnectionKind> connectionKinds(Locale locale) {
            return IntStream.range(0, 9).mapToObj(index ->
                    new ConnectionKind("demo" + index, "Demo " + index, "Host", "", 3389, false, "")).toList();
        }
        public void validateConnection(ConnectionEndpoint endpoint, Locale locale) {
            if (!endpoint.target().equals("target.example")) throw new IllegalArgumentException("Invalid target");
        }
        public JComponent connectionView(ConnectionEndpoint endpoint, Locale locale) {
            assertTrue(SwingUtilities.isEventDispatchThread());
            var view = new DemoView();
            view.setName(endpoint.target());
            return view;
        }
    }
}
