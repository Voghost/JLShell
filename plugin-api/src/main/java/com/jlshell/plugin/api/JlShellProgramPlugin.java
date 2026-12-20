package com.jlshell.plugin.api;

import java.util.function.Supplier;
import javax.swing.JComponent;
import java.util.Locale;

import com.jlshell.plugin.api.security.PluginAccessPolicyProvider;

public interface JlShellProgramPlugin {

    String id();

    String displayName();

    default String displayName(Locale locale) { return displayName(); }

    String version();

    default String author() { return "system"; }

    default String minHostVersionInclusive() { return ""; }

    default String maxHostVersionInclusive() { return ""; }

    String description();

    default String description(Locale locale) { return description(); }

    void activate(ProgramPluginContext context);

    void deactivate();

    default Supplier<JComponent> settingsView(ProgramPluginContext context) {
        return null;
    }

    /**
     * Opt in to a separate page under Preferences / Plugin settings. Called off the EDT.
     * The host invokes the returned supplier lazily on the EDT, once per preferences dialog,
     * and closes AutoCloseable pages when the dialog closes. Return null to omit the page.
     */
    default Supplier<JComponent> preferencesView(ProgramPluginContext context) {
        return null;
    }

    /** Optional Swing workbench. The host calls the supplier on the EDT. */
    default Supplier<JComponent> workbenchView(ProgramPluginContext context) {
        return null;
    }

    /** The host can mount the workbench navigation beneath its connection tree. */
    default Supplier<JComponent> workbenchView(ProgramPluginContext context,
            java.util.function.Consumer<JComponent> navigation, Runnable reveal) {
        return workbenchView(context);
    }

    /** Adds a saved connection to the current workbench without opening an SSH connection. */
    default void addWorkbenchConnection(ProgramPluginContext context, String connectionId) {
    }

    /** 返回权限提供者时，宿主仅会接受来自受信任加载源的实现。 */
    default PluginAccessPolicyProvider accessPolicyProvider() {
        return null;
    }
}
