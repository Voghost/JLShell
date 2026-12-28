package com.jlshell.ui.swing;

import javax.swing.JSplitPane;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A persistable tree of opaque tab keys. No Swing components, titles, credentials or content. */
public record WorkspaceLayout(Node root, String active, String navigationProgram, String activeProgram) {
    /** A leaf holds tabs and its selected key. A split holds two children and a divider fraction. */
    public record Node(List<String> tabs, String selected, int orientation, double ratio, Node first, Node second) {
        public Node {
            tabs = tabs == null ? List.of() : List.copyOf(tabs);
            if (orientation != JSplitPane.VERTICAL_SPLIT) orientation = JSplitPane.HORIZONTAL_SPLIT;
            if (!(ratio > 0 && ratio < 1)) ratio = .5;
        }

        static Node group(List<String> tabs, String selected) {
            if (tabs.isEmpty()) return null;
            return new Node(tabs, selected != null && tabs.contains(selected) ? selected : tabs.getFirst(),
                    JSplitPane.HORIZONTAL_SPLIT, .5, null, null);
        }

        static Node split(int orientation, double ratio, Node first, Node second) {
            if (first == null) return second;
            if (second == null) return first;
            return new Node(List.of(), null, orientation, ratio, first, second);
        }

        private void collect(List<String> keys) {
            keys.addAll(tabs);
            if (first != null) first.collect(keys);
            if (second != null) second.collect(keys);
        }

        private Node keep(Set<String> available) {
            if (!tabs.isEmpty()) return group(tabs.stream().filter(available::remove).toList(), selected);
            return split(orientation, ratio, first == null ? null : first.keep(available),
                    second == null ? null : second.keep(available));
        }
    }

    public List<String> keys() {
        var result = new ArrayList<String>();
        if (root != null) root.collect(result);
        return List.copyOf(result);
    }

    // An unavailable plugin or a removed profile must not leave an empty split behind.
    Node available(Set<String> keys) {
        return root == null ? null : root.keep(new HashSet<>(keys));
    }
}
