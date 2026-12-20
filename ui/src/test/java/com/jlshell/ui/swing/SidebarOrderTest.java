package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.SidebarItem;
import java.util.List;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SidebarOrderTest {
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private SidebarItem add(String id) {
        var row = new SidebarItem.ConnectionItem(id, "Same", ConnectionType.SSH, "summary");
        root.add(new DefaultMutableTreeNode(row));
        return row;
    }

    @Test void movingDownUsesOriginalIndexAndPreservesVisualSelectionOrder() {
        var a = add("a"); var b = add("b"); var c = add("c"); var d = add("d");
        var move = SidebarOrder.insert(root, 3, List.of(b, a));
        assertTrue(move.reparent().isEmpty());
        var saved = new SidebarOrder(move.order().encode());
        assertEquals(List.of(0,1,2,3), List.of(saved.rank(c), saved.rank(a), saved.rank(b), saved.rank(d)));
        assertNull(SidebarOrder.insert(root, 1, List.of(a)));
        assertEquals(0, SidebarOrder.insert(root, 0, List.of(d)).order().rank(d));
        assertEquals(3, SidebarOrder.insert(root, 4, List.of(a)).order().rank(a));
    }

    @Test void insertionIntoFolderOnlyReparentsExternalRowsAndPreservesHiddenSiblings() {
        var folder = new SidebarItem.FolderItem("f", "group", null);
        var child = new DefaultMutableTreeNode(folder);
        root.add(child);
        var inside = new SidebarItem.ConnectionItem("b", "host", ConnectionType.SSH, "");
        child.add(new DefaultMutableTreeNode(inside));
        var outside = add("f");
        var move = SidebarOrder.insert(child, 0, List.of(outside));
        assertEquals(List.of(outside), move.reparent());
        assertTrue(move.order().rank(outside) < move.order().rank(inside));
        assertTrue(SidebarOrder.insert(root, 0, List.of(outside)).mixedOrder());
    }

    @Test void monitorStartsAtMinimumAndRetainsUserHeightSeparately() {
        var layout = ToolDockState.decode("2|280|112|380");
        assertEquals(72, layout.preferredSize("monitor", null, null, false, 30));
        layout.heights.put("monitor", 210);
        assertEquals(210, ToolDockState.decode(layout.encode()).preferredSize("monitor", null, null, false, 30));
    }
}
