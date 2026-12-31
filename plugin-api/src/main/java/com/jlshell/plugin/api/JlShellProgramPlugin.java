package com.jlshell.plugin.api;

import java.util.function.Supplier;
import javax.swing.JComponent;
import java.util.Locale;
import java.util.List;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.jlshell.plugin.api.connection.ConnectionKind;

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

    /** Pure, localized metadata. No I/O or external application discovery here. */
    default List<ConnectionKind> connectionKinds(Locale locale) {
        return List.of();
    }

    /** Fast, side-effect-free validation on the EDT. Throw a localized error without sensitive data. */
    default void validateConnection(ConnectionEndpoint endpoint, Locale locale) throws IllegalArgumentException {
    }

    /**
     * Create one independent tab on the EDT after explicit user action. Start I/O on workers.
     * Return a fresh JComponent implementing AutoCloseable. Its idempotent close runs on the
     * EDT when the tab closes. Also release active connections on plugin deactivation.
     */
    default JComponent connectionView(ConnectionEndpoint endpoint, Locale locale) {
        throw new UnsupportedOperationException();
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
