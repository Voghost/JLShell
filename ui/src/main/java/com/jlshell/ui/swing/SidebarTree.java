package com.jlshell.ui.swing;

import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.SidebarItem;
import java.util.*;
import javax.swing.tree.DefaultMutableTreeNode;

/** Projects already-filtered siblings into a view. Only real items have persisted order ranks. */
record SidebarTree(SidebarSort sort, SidebarOrder order, boolean foldersFirst, boolean grouped,
                   Map<String, ConnectionProfile> profiles, Map<String, SidebarProtocol> protocols) {
    record Group(String folderId, SidebarProtocol protocol) {
        @Override public String toString() { return protocol.label(); }
    }

    void arrange(DefaultMutableTreeNode parent) {
        if (parent.getChildCount() == 0) return;
        var children = new ArrayList<DefaultMutableTreeNode>(parent.getChildCount());
        for (int i = 0; i < parent.getChildCount(); i++) {
            var child = (DefaultMutableTreeNode) parent.getChildAt(i);
            if (child.getUserObject() instanceof SidebarItem.FolderItem) arrange(child);
            children.add(child);
        }
        parent.removeAllChildren();
        Comparator<DefaultMutableTreeNode> byName = (a, b) ->
                SidebarSort.compareNames(item(a).displayName(), item(b).displayName());
        if (descending(SidebarSort.Field.NAME)) byName = byName.reversed();
        if (sort.rules().isEmpty()) {
            var manual = Comparator.comparingInt((DefaultMutableTreeNode n) -> order.rank(item(n))).thenComparing(byName);
            children.sort(foldersFirst ? foldersBefore(manual) : manual);
        } else {
            Comparator<DefaultMutableTreeNode> names = byName;
            Comparator<DefaultMutableTreeNode> byRules = (a, b) -> isFolder(a) ? names.compare(a, b)
                    : sort.compare(profiles.get(item(a).id()), profiles.get(item(b).id()));
            if (foldersFirst) {
                children.sort(foldersBefore(byRules));
            } else {
                // Comparing a folder by name but connections by protocol in the same comparator
                // would be non-transitive. Keep folder slots and apply rules to the other slots.
                children.sort(byName);
                var connections = children.stream().filter(n -> !isFolder(n)).sorted(byRules).toList().iterator();
                children.replaceAll(child -> isFolder(child) ? child : connections.next());
            }
        }
        if (grouped) group(parent, children);
        else children.forEach(parent::add);
    }

    private void group(DefaultMutableTreeNode parent, List<DefaultMutableTreeNode> children) {
        var folderId = parent.getUserObject() instanceof SidebarItem.FolderItem f ? f.id() : null;
        var groups = new LinkedHashMap<SidebarProtocol, DefaultMutableTreeNode>();
        var entries = new ArrayList<DefaultMutableTreeNode>();
        for (var child : children) {
            if (isFolder(child)) {
                entries.add(child);
                continue;
            }
            SidebarProtocol protocol = protocols.get(item(child).id());
            var node = groups.computeIfAbsent(protocol, p -> {
                var header = new DefaultMutableTreeNode(new Group(folderId, p));
                entries.add(header);
                return header;
            });
            node.add(child);
        }
        Comparator<SidebarProtocol> byProtocol = Comparator.comparing(SidebarProtocol::key, SidebarSort::compareNames);
        if (descending(SidebarSort.Field.TYPE)) byProtocol = byProtocol.reversed();
        var headers = groups.keySet().stream().sorted(byProtocol).map(groups::get).iterator();
        for (var entry : entries) parent.add(isFolder(entry) ? entry : headers.next());
    }

    private boolean descending(SidebarSort.Field field) {
        return sort.rules().stream().anyMatch(rule -> rule.field() == field && rule.descending());
    }

    private static Comparator<DefaultMutableTreeNode> foldersBefore(Comparator<DefaultMutableTreeNode> next) {
        return Comparator.comparing(SidebarTree::isFolder).reversed().thenComparing(next);
    }

    private static boolean isFolder(DefaultMutableTreeNode node) {
        return node.getUserObject() instanceof SidebarItem.FolderItem;
    }

    private static SidebarItem item(DefaultMutableTreeNode node) {
        return (SidebarItem) node.getUserObject();
    }
}
