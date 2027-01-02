package com.jlshell.ui.swing;

import com.jlshell.ui.model.SidebarItem;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.swing.tree.DefaultMutableTreeNode;

/** Stable IDs only. A rank is compared among siblings, never used to reconstruct ancestry. */
final class SidebarOrder {
    private final Map<String, Integer> ranks = new LinkedHashMap<>();

    SidebarOrder(String saved) {
        for (String key : saved.split("\\.")) if (!key.isEmpty()) ranks.putIfAbsent(key, ranks.size());
    }

    private static String key(SidebarItem item) {
        return (item instanceof SidebarItem.FolderItem ? "f" : "c") +
                Base64.getUrlEncoder().withoutPadding().encodeToString(item.id().getBytes(StandardCharsets.UTF_8));
    }

    String encode() { return String.join(".", ranks.keySet()); }

    int rank(SidebarItem item) { return ranks.getOrDefault(key(item), Integer.MAX_VALUE); }

    record Move(SidebarOrder order, List<SidebarItem> reparent, boolean mixedOrder) {}

    static Move insert(DefaultMutableTreeNode parent, int index, List<SidebarItem> selected) {
        // Group headers are a view of a folder, never a destination or a persisted rank.
        var folder = parent.getUserObject() instanceof SidebarTree.Group ? (DefaultMutableTreeNode) parent.getParent() : parent;
        var original = new ArrayList<SidebarItem>();
        int insertion = 0;
        for (int i = 0; i < folder.getChildCount(); i++) {
            var child = (DefaultMutableTreeNode) folder.getChildAt(i);
            if (child == parent) insertion = original.size() + index;
            if (child.getUserObject() instanceof SidebarTree.Group) {
                for (int j = 0; j < child.getChildCount(); j++)
                    original.add((SidebarItem) ((DefaultMutableTreeNode) child.getChildAt(j)).getUserObject());
            } else original.add((SidebarItem) child.getUserObject());
            if (parent == folder && i < index) insertion = original.size();
        }
        var moving = new HashSet<>(selected);
        var ordered = new ArrayList<SidebarItem>();
        var reparent = new ArrayList<SidebarItem>();
        var result = new SidebarOrder("");
        var siblings = new ArrayList<SidebarItem>();
        int slot = 0;
        var nodes = ((DefaultMutableTreeNode) parent.getRoot()).preorderEnumeration();
        while (nodes.hasMoreElements()) {
            var node = (DefaultMutableTreeNode) nodes.nextElement();
            if (!(node.getUserObject() instanceof SidebarItem item)) continue;
            var owner = (DefaultMutableTreeNode) node.getParent();
            if (owner.getUserObject() instanceof SidebarTree.Group) owner = (DefaultMutableTreeNode) owner.getParent();
            if (moving.contains(item)) {
                ordered.add(item);
                if (owner != folder) reparent.add(item);
            } else if (owner != folder) {
                result.ranks.put(key(item), result.ranks.size());
            }
        }
        if (ordered.size() != moving.size()) return null;
        for (int i = 0; i < original.size(); i++) {
            var item = original.get(i);
            if (!moving.contains(item)) {
                siblings.add(item);
                if (i < insertion) slot++;
            }
        }
        siblings.addAll(slot, ordered);
        if (siblings.equals(original)) return null;
        boolean connection = false, mixed = false;
        for (var item : siblings) {
            if (item instanceof SidebarItem.ConnectionItem) connection = true;
            else if (connection) mixed = true;
            result.ranks.put(key(item), result.ranks.size());
        }
        return new Move(result, List.copyOf(reparent), mixed);
    }
}
