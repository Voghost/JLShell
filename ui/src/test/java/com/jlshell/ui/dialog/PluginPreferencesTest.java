package com.jlshell.ui.dialog;

import com.jlshell.plugin.api.JlShellProgramPlugin;
import com.jlshell.plugin.api.ProgramPluginContext;
import com.jlshell.program.plugin.loader.ProgramPluginDescriptor;
import com.jlshell.ui.swing.SwingPreferencesDialog;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PluginPreferencesTest {
    @Test void optInIsLazyAndBrokenExtensionsDoNotHideOthers() {
        var created = new AtomicInteger();
        var pages = new ArrayList<SwingPreferencesDialog.Page>();
        PreferencesDialog.addPluginPages(pages, List.of(plugin(() -> null), plugin(() -> {
            throw new IllegalStateException("fixture");
        }), plugin(() -> () -> { created.incrementAndGet(); return new JPanel(); })), "Extensions");
        assertEquals(1, pages.size());
        assertEquals(0, created.get());
    }

    @Test void selectsRequestedPluginAfterDiscoveryOrFallsBack() {
        var pages = new ArrayList<SwingPreferencesDialog.Page>();
        var plugins = List.of(plugin(() -> JPanel::new));
        assertEquals(0, PreferencesDialog.addPluginPages(pages, plugins, "Extensions", "fixture", 5));
        assertEquals(5, PreferencesDialog.addPluginPages(pages, plugins, "Extensions", "missing", 5));
    }

    private ProgramPluginDescriptor plugin(Supplier<Supplier<JComponent>> view) {
        var loader = getClass().getClassLoader();
        var context = (ProgramPluginContext) Proxy.newProxyInstance(loader, new Class<?>[]{ProgramPluginContext.class},
                (proxy, method, args) -> null);
        var plugin = (JlShellProgramPlugin) Proxy.newProxyInstance(loader, new Class<?>[]{JlShellProgramPlugin.class},
                (proxy, method, args) -> method.getName().equals("preferencesView") ? view.get() : null);
        return new ProgramPluginDescriptor("fixture", "Fixture", "1", "", "", "", "", null, "", plugin, context);
    }
}
