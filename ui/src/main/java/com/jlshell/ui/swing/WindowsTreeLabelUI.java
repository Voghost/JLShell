package com.jlshell.ui.swing;

import javax.swing.JTree;

/** A shared cell renderer may paint many different labels for the same tree. */
final class WindowsTreeLabelUI extends WindowsLabelUI {
    WindowsTreeLabelUI(JTree tree) {
        super(tree, "panel", 64);
    }

    @Override boolean preserveSubpixels() { return true; }
}
