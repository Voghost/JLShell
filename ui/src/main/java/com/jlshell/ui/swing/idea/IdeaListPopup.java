package com.jlshell.ui.swing.idea;

import com.jlshell.ui.swing.SwingTheme;
import com.jlshell.ui.swing.WorkbenchIcon;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.*;
import java.util.List;
import java.util.Locale;

/** ListPopupImpl 的列表选择/分组导航适配，替换 IDEA ActionSystem 为宿主 Runnable。 */
public final class IdeaListPopup extends JPanel {
    public enum Style { LIST, CONTEXT, SWITCHER }
    public record Row(String title, String detail, Icon icon, String shortcut, String group,
                      boolean enabled, List<Row> children, Runnable action) {
        public static Row action(String title, Icon icon, String shortcut, String group, Runnable action) {
            return new Row(title, null, icon, shortcut, group, true, List.of(), action);
        }
    }

    private final Style style;
    private final JList<Row> list = new JList<>() {
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public String getToolTipText(MouseEvent event) {
            int index = locationToIndex(event.getPoint());
            if (index < 0 || !getCellBounds(index, index).contains(event.getPoint())) return null;
            Row row = getModel().getElementAt(index);
            FontMetrics metrics = getFontMetrics(getFont());
            String detail = style == Style.SWITCHER && row.detail() != null ? row.detail() : "";
            if (Math.max(metrics.stringWidth(row.title()), metrics.stringWidth(detail)) <= getWidth() - 90) return null;
            return "<html><div width='320'>" + escape(row.title())
                    + (detail.isBlank() ? "" : "<br>" + escape(detail)) + "</div></html>";
        }
        private static String escape(String value) {
            return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    };
    private final DefaultListModel<Row> model = new DefaultListModel<>();
    private final List<Row> rows;
    private final JTextField search = new JTextField();
    private JLabel resultCount;
    private JPanel results;
    private JButton footerButton;
    private int firstGroupHeight, nextGroupHeight;
    private IdeaListPopup child;
    private IdeaListPopup parentPopup;
    private int childIndex = -1;
    private final IdeaMouseMovementTracker movement = new IdeaMouseMovementTracker();
    private JWindow popupWindow;
    private Window owner;
    private Component invoker;
    private final Timer hover = new Timer(250, e -> openChild(list.getSelectedIndex(), false));

    public IdeaListPopup(List<Row> rows, int width, boolean searchable, String searchPrompt) {
        this(rows, width, searchable, searchPrompt, Style.LIST);
    }

    public IdeaListPopup(List<Row> rows, int width, boolean searchable, String searchPrompt, Style style) {
        this(rows, width, searchable, searchPrompt, style, null, null);
    }

    /** 工作台项目与会话切换器，底部管理操作独立于搜索结果。 */
    public IdeaListPopup(List<Row> rows, String searchPrompt, String emptyText, Row footer) {
        this(rows, 348, true, searchPrompt, Style.SWITCHER, emptyText, footer);
    }

    private IdeaListPopup(List<Row> rows, int width, boolean searchable, String searchPrompt, Style style,
                          String emptyText, Row footer) {
        this.rows = List.copyOf(rows);
        this.style = style;
        setLayout(new BorderLayout());
        setName("idea.listPopup");
        hover.setRepeats(false);
        setOpaque(false);
        setBackground(SwingTheme.color("popup"));
        int padding = style == Style.LIST ? 8 : 6;
        setBorder(BorderFactory.createEmptyBorder(padding, 0, padding, 0));
        list.setModel(model);
        list.setFont(UIManager.getFont("defaultFont").deriveFont(Font.PLAIN));
        list.setBackground(getBackground());
        list.setOpaque(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new IdeaPopupRenderer(rows.stream().anyMatch(row -> row.icon() != null), style));
        list.setFocusable(true);
        list.setName("popup.list");
        ToolTipManager.sharedInstance().registerComponent(list);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        // 透明弹窗不能复制旧位置的背景像素，滚动时按当前裁剪区域重绘。
        scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        if (style == Style.SWITCHER) {
            if (rows.stream().anyMatch(row -> row.group() != null)) {
                // 命中检测只用标题高度，避免鼠标每次移动时都创建一个新的渲染组件。
                firstGroupHeight = new IdeaGroupHeaderSeparator("A", true, list.getFont()).getPreferredSize().height;
                nextGroupHeight = new IdeaGroupHeaderSeparator("A", false, list.getFont()).getPreferredSize().height;
            }
            results = new JPanel(new CardLayout());
            results.setOpaque(false);
            results.setBorder(BorderFactory.createEmptyBorder(4, 0, footer == null ? 0 : 4, 0));
            results.add(scroll, "list");
            var empty = new JLabel(emptyText, SwingConstants.CENTER);
            empty.setName("popup.empty");
            empty.setForeground(SwingTheme.color("secondary"));
            results.add(empty, "empty");
            add(results, BorderLayout.CENTER);
            if (footer != null) installFooter(footer);
        } else add(scroll, BorderLayout.CENTER);
        if (searchable || style == Style.SWITCHER) installSearch(searchPrompt);
        filter();
        list.addMouseMotionListener(new MouseMotionAdapter() {
            public void mouseMoved(MouseEvent e) {
                int index = itemAt(e.getPoint());
                if (child != null && child.isShowing() && movement.isMovingTowards(e,
                        new Rectangle(child.getLocationOnScreen(), child.getSize()))) return;
                if (index < 0) { hover.stop(); return; }
                if (list.getSelectedIndex() != index) {
                    list.setSelectedIndex(index);
                    if (child != null) { child.setVisible(false); child = null; childIndex = -1; }
                    hover.stop();
                }
                if (child == null && !hover.isRunning() && !model.get(index).children().isEmpty()) hover.start();
            }
        });
        list.addMouseListener(new MouseAdapter() {
            public void mouseExited(MouseEvent e) { hover.stop(); }
            public void mouseReleased(MouseEvent e) {
                int index = itemAt(e.getPoint());
                if (SwingUtilities.isLeftMouseButton(e) && index >= 0) {
                    e.consume();
                    execute(index);
                }
            }
        });
        bind(list, "ENTER", () -> execute(list.getSelectedIndex()));
        bind(list, "DOWN", () -> navigate(1));
        bind(list, "UP", () -> navigate(-1));
        bind(list, "RIGHT", () -> execute(list.getSelectedIndex()));
        bind(list, "LEFT", () -> {
            if (parentPopup != null) { setVisible(false); parentPopup.list.requestFocusInWindow(); }
        });
        bind(list, "ESCAPE", () -> setVisible(false));
        bind(search, "ENTER", () -> execute(list.getSelectedIndex()));
        bind(search, "ESCAPE", () -> setVisible(false));
        int height = getInsets().top + getInsets().bottom;
        if (search.getParent() != null) height += search.getParent().getPreferredSize().height;
        if (footerButton != null) height += footerButton.getParent().getPreferredSize().height;
        if (style == Style.SWITCHER) {
            height += results.getInsets().top + results.getInsets().bottom;
            int bodyHeight = Math.max(44, list.getPreferredSize().height);
            int bodyWidth = Math.min(440, Math.max(width, list.getFont().getSize() * 26));
            setPreferredSize(new Dimension(bodyWidth, height + Math.min(410, bodyHeight)));
            return;
        }
        int preferredWidth = width;
        for (int i = 0; i < model.size(); i++) {
            Dimension size = list.getCellRenderer().getListCellRendererComponent(list, model.get(i), i, false, false).getPreferredSize();
            height += size.height;
            preferredWidth = Math.max(preferredWidth, size.width);
        }
        setPreferredSize(new Dimension(Math.min(600, preferredWidth), Math.min(560, height)));
    }

    private void installSearch(String searchPrompt) {
        search.putClientProperty("JTextField.placeholderText", searchPrompt);
        search.setName("popup.search");
        search.getAccessibleContext().setAccessibleName(searchPrompt);
        var searchIcon = new WorkbenchIcon(WorkbenchIcon.Kind.SEARCH);
        search.putClientProperty("JTextField.showClearButton", true);
        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setBackground(getBackground());
        if (style == Style.SWITCHER) {
            header.add(new JLabel(searchIcon), BorderLayout.WEST);
            search.setOpaque(false);
            search.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 6));
            header.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, SwingTheme.color("popupSeparator")),
                    BorderFactory.createEmptyBorder(0, 16, 6, 16)));
            resultCount = new JLabel();
            resultCount.setName("popup.count");
            resultCount.setFont(list.getFont().deriveFont(Math.max(11f, list.getFont().getSize2D() - 1)));
            resultCount.setForeground(SwingTheme.color("secondary"));
            resultCount.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
            var badge = SelectablePanel.wrap(resultCount, getBackground());
            badge.setOpaque(false);
            badge.selectionInsets = new Insets(4, 0, 4, 0);
            badge.selectionArc = 20;
            Color ink = resultCount.getForeground();
            badge.selectionColor = new Color(ink.getRed(), ink.getGreen(), ink.getBlue(), 30);
            header.add(badge, BorderLayout.EAST);
        } else {
            search.putClientProperty("JTextField.leadingIcon", searchIcon);
            header.setBorder(BorderFactory.createEmptyBorder(2, 10, 6, 10));
        }
        header.add(search);
        add(header, BorderLayout.NORTH);
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
        bind(search, "DOWN", () -> navigate(1));
        bind(search, "UP", () -> navigate(-1));
    }

    private void installFooter(Row footer) {
        var bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, SwingTheme.color("popupSeparator")),
                BorderFactory.createEmptyBorder(5, 7, 0, 7)));
        footerButton = new JButton(footer.title(), footer.icon());
        footerButton.setName("popup.manage");
        footerButton.putClientProperty("JButton.buttonType", "toolBarButton");
        footerButton.setHorizontalAlignment(SwingConstants.LEFT);
        footerButton.setIconTextGap(10);
        footerButton.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        footerButton.addActionListener(e -> { setVisible(false); footer.action().run(); });
        bind(footerButton, "ENTER", () -> footerButton.doClick(0));
        bar.add(footerButton);
        add(bar, BorderLayout.SOUTH);
    }

    private int itemAt(Point point) {
        int index = list.locationToIndex(point);
        if (index < 0) return -1;
        Rectangle cell = list.getCellBounds(index, index);
        if (!cell.contains(point)) return -1;
        String group = model.get(index).group();
        if (style == Style.SWITCHER && group != null) {
            int header = index == 0 ? firstGroupHeight : nextGroupHeight;
            if (point.y < cell.y + header) return -1;
        }
        return index;
    }

    private void bind(JComponent target, String key, Runnable run) {
        target.getInputMap().put(KeyStroke.getKeyStroke(key), key);
        target.getActionMap().put(key, new AbstractAction() {
            public void actionPerformed(ActionEvent e) { run.run(); }
        });
    }

    public void bindShortcut(KeyStroke key, Runnable action) {
        String name = "popup.shortcut." + key;
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, name);
        getActionMap().put(name, new AbstractAction() {
            public void actionPerformed(ActionEvent event) { setVisible(false); action.run(); }
        });
    }

    private void filter() {
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        model.clear();
        String group = null;
        boolean groupPending = false;
        for (Row row : rows) {
            if (row.group() != null) { group = row.group(); groupPending = true; }
            if ((row.title() + " " + java.util.Objects.toString(row.detail(), "")).toLowerCase(Locale.ROOT).contains(query)) {
                model.addElement(new Row(row.title(), row.detail(), row.icon(), row.shortcut(), groupPending ? group : null,
                        row.enabled(), row.children(), row.action()));
                groupPending = false;
            }
        }
        int selection = 0;
        if (style == Style.SWITCHER) {
            resultCount.setText(query.isEmpty() ? String.valueOf(rows.size()) : model.size() + " / " + rows.size());
            ((CardLayout) results.getLayout()).show(results, model.isEmpty() ? "empty" : "list");
            if (query.isEmpty()) {
                for (int i = 0; i < model.size(); i++) {
                    if ("✓".equals(model.get(i).shortcut())) { selection = i; break; }
                }
            }
        }
        if (!model.isEmpty()) {
            list.setSelectedIndex(selection);
            if (style == Style.SWITCHER) SwingUtilities.invokeLater(() -> {
                if (list.isShowing() && !list.isSelectionEmpty()) list.ensureIndexIsVisible(list.getSelectedIndex());
            });
        }
    }

    private void execute(int index) {
        hover.stop();
        if (index < 0 || index >= model.size()) return;
        Row row = model.get(index);
        if (!row.enabled()) return;
        if (!row.children().isEmpty()) {
            openChild(index, true);
        } else {
            IdeaListPopup root = this;
            while (root.parentPopup != null) root = root.parentPopup;
            root.setVisible(false);
            if (row.action() != null) row.action().run();
        }
    }

    private void navigate(int direction) {
        hover.stop();
        int index = list.getSelectedIndex();
        for (int count = 0; count < model.size(); count++) {
            index = Math.floorMod(index + direction, model.size());
            if (model.get(index).enabled()) {
                list.setSelectedIndex(index);
                list.ensureIndexIsVisible(index);
                if (child != null) { child.setVisible(false); child = null; childIndex = -1; }
                return;
            }
        }
    }

    /** A single-choice submenu should open on its current value, including for keyboard users. */
    private void focusCheckedChoice() {
        int checked = -1;
        for (int i = 0; i < model.size(); i++) {
            Row option = model.get(i);
            if (!option.children().isEmpty() || option.group() != null) return;
            if (!"✓".equals(option.shortcut())) continue;
            if (checked >= 0 || !option.enabled()) return;
            checked = i;
        }
        if (checked >= 0) {
            list.setSelectedIndex(checked);
            list.ensureIndexIsVisible(checked);
        }
    }

    private void openChild(int index, boolean focus) {
        if (!isShowing() || index < 0 || index >= model.size()) return;
        Row row = model.get(index);
        if (!row.enabled() || row.children().isEmpty()) return;
        if (child != null && child.isShowing() && childIndex == index) {
            if (focus) child.list.requestFocusInWindow();
            return;
        }
        if (child != null) child.setVisible(false);
        child = new IdeaListPopup(row.children(), 170, false, "", style);
        child.parentPopup = this;
        movement.reset();
        childIndex = index;
        Rectangle cell = list.getCellBounds(index, index);
        Point anchor = list.getLocationOnScreen();
        anchor.translate(getWidth() - 2, cell.y - 8);
        Rectangle screen = usableScreen(list.getGraphicsConfiguration());
        if (anchor.x + child.getPreferredSize().width > screen.getMaxX()) {
            anchor.x = list.getLocationOnScreen().x - child.getPreferredSize().width + 2;
        }
        child.showAt(invoker, anchor);
        child.focusCheckedChoice();
        if (!focus) SwingUtilities.invokeLater(() -> list.requestFocusInWindow());
    }

    @Override public void setVisible(boolean visible) {
        if (visible) {
            if (popupWindow != null) popupWindow.setVisible(true);
            super.setVisible(true);
            return;
        }
        hover.stop();
        if (child != null) { child.setVisible(false); child = null; childIndex = -1; }
        super.setVisible(false);
        if (popupWindow != null) { popupWindow.dispose(); popupWindow = null; }
        if (parentPopup == null) IdeaPopupDispatcher.deactivate(this);
    }

    public void show(Component invoker, int x, int y) {
        Point anchor = invoker.getLocationOnScreen();
        anchor.translate(x, y);
        showAt(invoker, anchor);
    }

    private void showAt(Component component, Point anchor) {
        invoker = component;
        owner = parentPopup == null ? SwingUtilities.getWindowAncestor(component) : parentPopup.owner;
        if (parentPopup == null) IdeaPopupDispatcher.activate(this);
        popupWindow = new JWindow(owner);
        popupWindow.addWindowListener(new WindowAdapter() {
            public void windowClosed(WindowEvent event) {
                if (popupWindow == event.getWindow()) setVisible(false);
            }
        });
        popupWindow.setName("idea.popupWindow");
        popupWindow.setType(Window.Type.POPUP);
        boolean alpha = IdeaPopupWindow.configure(popupWindow, false);
        super.setVisible(true);
        IdeaPopupSurface surface = new IdeaPopupSurface(this, alpha);
        popupWindow.setContentPane(surface);
        popupWindow.pack();
        IdeaPopupWindow.decorate(popupWindow, false);
        Rectangle screen = usableScreen(component.getGraphicsConfiguration());
        int margin = alpha ? IdeaPopupSurface.SHADOW : 0;
        int contentWidth = popupWindow.getWidth() - margin * 2;
        int contentHeight = popupWindow.getHeight() - margin * 2;
        int x = Math.max(screen.x, Math.min(anchor.x, screen.x + screen.width - contentWidth));
        int y = Math.max(screen.y, Math.min(anchor.y, screen.y + screen.height - contentHeight));
        popupWindow.setLocation(x - margin, y - margin);
        surface.prepareMenu(component, new Rectangle(x, y, contentWidth, contentHeight));
        popupWindow.setVisible(true);
        SwingUtilities.invokeLater(() -> {
            if (isShowing()) { if (search.getParent() != null) search.requestFocusInWindow(); else list.requestFocusInWindow(); }
        });
    }

    private static Rectangle usableScreen(GraphicsConfiguration config) {
        Rectangle screen = new Rectangle(config.getBounds());
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        screen.x += insets.left; screen.y += insets.top;
        screen.width -= insets.left + insets.right; screen.height -= insets.top + insets.bottom;
        return screen;
    }

    boolean containsScreen(Point point) {
        return isShowing() && new Rectangle(getLocationOnScreen(), getSize()).contains(point)
                || child != null && child.containsScreen(point);
    }

    boolean owns(Window window) {
        return window != null && (window == popupWindow || child != null && child.owns(window));
    }

    Window ownerWindow() { return owner; }

    boolean dispatchKey(int key) {
        Component focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        IdeaListPopup target = this;
        while (target.child != null && target.child.isShowing()) {
            if (focused != null && SwingUtilities.isDescendingFrom(focused, target)) break;
            target = target.child;
        }
        if (focused == target.search && key != KeyEvent.VK_ESCAPE && key != KeyEvent.VK_DOWN
                && key != KeyEvent.VK_UP && key != KeyEvent.VK_ENTER) return false;
        if (focused != null && focused == target.footerButton && key != KeyEvent.VK_ESCAPE) return false;
        switch (key) {
            case KeyEvent.VK_DOWN -> {
                if (focused != target.search) target.list.requestFocusInWindow();
                target.navigate(1);
            }
            case KeyEvent.VK_UP -> target.navigate(-1);
            case KeyEvent.VK_ENTER, KeyEvent.VK_RIGHT -> target.execute(target.list.getSelectedIndex());
            case KeyEvent.VK_ESCAPE, KeyEvent.VK_LEFT -> {
                if (target.parentPopup != null) {
                    target.setVisible(false);
                    target.parentPopup.list.requestFocusInWindow();
                } else if (key == KeyEvent.VK_ESCAPE) setVisible(false);
            }
            default -> { return false; }
        }
        return true;
    }
}
