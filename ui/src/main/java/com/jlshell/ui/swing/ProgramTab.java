package com.jlshell.ui.swing;

import com.jlshell.ui.model.WorkspacePage;
import javax.swing.*;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** A Program page shares the workspace's tab model, never a terminal session identity. */
public final class ProgramTab extends WorkspacePage {
    private final Group group;
    final JComponent content;
    final Icon icon;
    final String tooltip;
    private boolean closing;
    private final java.beans.PropertyChangeListener titleChanged = event -> {
        if (SwingUtilities.isEventDispatchThread()) updateTitle();
        else SwingUtilities.invokeLater(this::updateTitle);
    };

    private ProgramTab(Group group, JComponent component) {
        super(text(component, "jlshell.tab.title", group.title, 64));
        this.group = group;
        content = component;
        icon = component.getClientProperty("jlshell.tab.icon") instanceof Icon value ? value : group.icon;
        tooltip = text(component, "jlshell.tab.tooltip", group.title, 256);
        content.addPropertyChangeListener("jlshell.tab.title", titleChanged);
    }

    public String programId() { return group.programId; }

    boolean restoring() { return Boolean.TRUE.equals(content.getClientProperty("jlshell.tab.restoring")); }

    public String restoreId() {
        return content.getClientProperty("jlshell.tab.restoreId") instanceof String id
                && id.length() <= 128 && !id.isBlank() ? id : "";
    }

    private void updateTitle() {
        if (group.pages.get(content) != this) return;
        setText(text(content, "jlshell.tab.title", group.title, 64));
        group.rename.accept(this);
    }

    // These strings are also rendered by Swing menus and tooltips, which support HTML.
    private static String text(JComponent component, String key, String fallback, int limit) {
        String text = component.getClientProperty(key) instanceof String value && !value.isBlank() ? value : fallback;
        text = text.replaceAll("\\p{Cntrl}", " ").strip();
        if (text.regionMatches(true, 0, "<html>", 0, 6)) text = " " + text;
        return text.length() > limit ? text.substring(0, limit - 1) + "…" : text;
    }

    public void requestClose() {
        if (closing || group.pages.get(content) != this) return;
        closing = true;
        try {
            if (content.getClientProperty("jlshell.tab.close") instanceof BooleanSupplier allow && !allow.getAsBoolean()) return;
            group.remove(this);
        } finally {
            closing = false;
        }
    }

    void activated() { group.activate(this); }

    /** One capability per mounted plugin. Only that plugin's pages can be selected or removed. */
    static final class Group implements AutoCloseable {
        static final String TABS = "jlshell.workspace.tabs.v1";
        static final String ACTIVE = "jlshell.workspace.active.v1";
        private final Map<JComponent, ProgramTab> pages = new IdentityHashMap<>();
        private final JComponent root;
        private final String programId, title;
        private final Icon icon;
        private final Consumer<ProgramTab> add, select, discard, rename;
        private final BiConsumer<String, JComponent> commands = this::command;
        private ProgramTab current;
        private boolean closed;

        Group(String programId, JComponent root, String title, Icon icon, Consumer<ProgramTab> add,
              Consumer<ProgramTab> select, Consumer<ProgramTab> discard, Consumer<ProgramTab> rename) {
            this.programId = programId;
            this.root = root;
            this.title = title;
            this.icon = icon;
            this.add = add;
            this.select = select;
            this.discard = discard;
            this.rename = rename;
        }

        void attach() { root.putClientProperty(TABS, commands); }

        void reveal() {
            if (current != null) select.accept(current);
            else if (!pages.isEmpty()) select.accept(pages.values().iterator().next());
            else command("open", root);
        }

        boolean owns(Object id) { return id instanceof ProgramTab tab && tab.group == this; }

        private void command(String action, JComponent component) {
            if (!SwingUtilities.isEventDispatchThread()) {
                SwingUtilities.invokeLater(() -> command(action, component));
                return;
            }
            if (closed || component == null) return;
            ProgramTab page = pages.get(component);
            if ("remove".equals(action)) {
                if (page != null) remove(page);
            } else if ("open".equals(action)) {
                if (page == null) {
                    if (component.getParent() != null || component == root && !pages.isEmpty()) return;
                    page = new ProgramTab(this, component);
                    pages.put(component, page);
                    add.accept(page);
                }
                if (!page.restoring()) select.accept(page);
                else if (current == null && Boolean.TRUE.equals(component.getClientProperty("jlshell.tab.restoreActive")))
                    current = page; // Remember the plugin's own last page without changing the global selection.
                // The welcome surface is a temporary tab, never a second header around the real page.
                if (component != root && pages.containsKey(root)) remove(pages.get(root));
            }
        }

        private void activate(ProgramTab tab) {
            if (closed || pages.get(tab.content) != tab) return;
            current = tab;
            root.putClientProperty(ACTIVE, tab.content == root ? null : tab.content);
        }

        private void remove(ProgramTab page) {
            if (!pages.remove(page.content, page)) return;
            page.content.removePropertyChangeListener("jlshell.tab.title", page.titleChanged);
            if (current == page) {
                current = null;
                root.putClientProperty(ACTIVE, null);
            }
            discard.accept(page);
        }

        @Override public void close() {
            closed = true;
            root.putClientProperty(TABS, Boolean.TRUE);
            for (ProgramTab page : List.copyOf(pages.values())) remove(page);
        }
    }
}
