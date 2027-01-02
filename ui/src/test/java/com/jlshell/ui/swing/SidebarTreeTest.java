package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.model.SidebarItem;
import java.time.Instant;
import java.util.*;
import java.util.stream.IntStream;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SidebarTreeTest {
    private final Map<String, ConnectionProfile> profiles = new HashMap<>();
    private final Map<String, SidebarProtocol> protocols = new HashMap<>();
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();

    private SidebarItem add(DefaultMutableTreeNode parent, String name, String kind) {
        String folder = parent.getUserObject() instanceof SidebarItem.FolderItem f ? f.id() : null;
        var profile = new ConnectionProfile(name, name, "demo.invalid", 22, "", null, null, "", "",
                false, "test", ConnectionType.EXTENSION, folder, null, Instant.EPOCH, List.of(), "windows",
                Map.of("kind", kind));
        profiles.put(name, profile);
        protocols.put(name, SidebarProtocol.of(SidebarProtocol.key(profile), key -> key));
        var item = new SidebarItem.ConnectionItem(name, name, profile.connectionType(), profile.summary());
        parent.add(new DefaultMutableTreeNode(item));
        return item;
    }

    private DefaultMutableTreeNode folder(String name) {
        var node = new DefaultMutableTreeNode(new SidebarItem.FolderItem(name, name, null));
        root.add(node);
        return node;
    }

    private static DefaultMutableTreeNode child(DefaultMutableTreeNode parent, int i) {
        return (DefaultMutableTreeNode) parent.getChildAt(i);
    }

    private static List<String> names(DefaultMutableTreeNode parent) {
        return IntStream.range(0, parent.getChildCount()).mapToObj(i -> child(parent, i).getUserObject())
                .map(data -> data instanceof SidebarTree.Group g ? g.protocol().label() : ((SidebarItem) data).displayName())
                .toList();
    }

    private void arrange(String sort, boolean first, boolean grouped) {
        new SidebarTree(SidebarSort.parse(sort), new SidebarOrder(""), first, grouped, profiles, protocols).arrange(root);
    }

    @Test void virtualGroupsKeepTheRealFolderAsMoveDestination() {
        var dev = folder("Dev");
        var prod = folder("Prod");
        var a = add(dev, "PC 2", "rdp");
        var b = add(dev, "PC 10", "rdp");
        var c = add(dev, "Mac", "vnc");
        var d = add(prod, "PC 1", "rdp");
        add(root, "Desktop", "rdp");
        arrange("v1:name:asc,type:desc", true, true);
        assertEquals(List.of("Dev", "Prod", "RDP"), names(root));
        assertEquals(List.of("VNC", "RDP"), names(dev));
        var rdp = child(dev, 1);
        assertEquals("Dev", ((SidebarTree.Group) rdp.getUserObject()).folderId());
        assertEquals(List.of("PC 2", "PC 10"), names(rdp));

        assertNull(SidebarOrder.insert(rdp, 0, List.of(a)));
        var reorder = SidebarOrder.insert(rdp, 0, List.of(b));
        assertTrue(reorder.reparent().isEmpty());
        assertTrue(reorder.order().rank(b) < reorder.order().rank(a));
        assertTrue(reorder.order().rank(c) < reorder.order().rank(b));
        var move = SidebarOrder.insert(rdp, 1, List.of(d));
        assertEquals(List.of(d), move.reparent());
        assertTrue(move.order().rank(a) < move.order().rank(d));
        assertTrue(move.order().rank(d) < move.order().rank(b));
        assertEquals(List.of(c), SidebarOrder.insert(prod, 0, List.of(c)).reparent());
        assertEquals("Prod", profiles.get("PC 1").folderId());
    }

    @Test void sortingByProtocolWithoutPinnedFoldersPreservesNaturalFolderSlots() {
        add(root, "A", "vnc");
        folder("B");
        add(root, "C", "rdp");
        arrange("type", false, false);
        assertEquals(List.of("C", "B", "A"), names(root));
    }

    @Test void detailsOmitSensitiveUrlPartsAndDistinguishEndpoints() {
        var browser = SidebarProtocol.of("browser", key -> "浏览器");
        var link = new ConnectionProfile("1", "docs", "https://user:pass@demo.invalid/path?k=secret#frag", 0,
                "", null, null, "", "", false, null, ConnectionType.EXTENSION, null, null);
        assertEquals("浏览器 · https://demo.invalid/path", browser.describe(link, true));
        var ssh = new ConnectionProfile("2", "node", "2001:db8::11", 2222, "dev", null, null, "", "",
                false, null, ConnectionType.SSH, null, null);
        var protocol = SidebarProtocol.of("ssh", key -> key);
        assertEquals("SSH · [2001:db8::11]:2222", protocol.describe(ssh, false));
        assertEquals("SSH · dev@[2001:db8::11]:2222", protocol.describe(ssh, true));
    }
}
