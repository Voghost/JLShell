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
            if (moving.contains(item)) {
                ordered.add(item);
                if (node.getParent() != parent) reparent.add(item);
            } else if (node.getParent() != parent) {
                result.ranks.put(key(item), result.ranks.size());
            }
        }
        if (ordered.size() != moving.size()) return null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            var item = (SidebarItem) ((DefaultMutableTreeNode) parent.getChildAt(i)).getUserObject();
            if (!moving.contains(item)) {
                siblings.add(item);
                if (i < index) slot++;
            }
        }
        siblings.addAll(slot, ordered);
        boolean connection = false, mixed = false, changed = !reparent.isEmpty();
        for (int i = 0; i < siblings.size(); i++) {
            var item = siblings.get(i);
            changed |= i >= parent.getChildCount() || !item.equals(((DefaultMutableTreeNode) parent.getChildAt(i)).getUserObject());
            if (item instanceof SidebarItem.ConnectionItem) connection = true;
            else if (connection) mixed = true;
            result.ranks.put(key(item), result.ranks.size());
        }
        return changed ? new Move(result, List.copyOf(reparent), mixed) : null;
    }
}
