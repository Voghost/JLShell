package com.jlshell.ui.swing;

/** Connection tree presentation only. The stored folders and order are independent of this choice. */
public enum SidebarLayout {
    COMPACT, DETAIL, GROUPED;

    public static final String SETTING = "ui.sidebar.layout";
    public static final String LABEL = "preferences.general.sidebarLayout";

    public String labelKey() { return LABEL + "." + name().toLowerCase(java.util.Locale.ROOT); }

    public static SidebarLayout parse(String value) {
        if (value != null) {
            String name = value.strip();
            for (var layout : values()) {
                if (layout.name().equalsIgnoreCase(name)) return layout;
            }
        }
        return COMPACT;
    }
}
