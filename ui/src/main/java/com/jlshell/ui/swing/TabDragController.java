package com.jlshell.ui.swing;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** IDEA-style tab drag: keep the grabbed tab under the pointer and paint split drop feedback over the workspace. */
final class TabDragController extends MouseAdapter implements AutoCloseable {
    private final JTabbedPane tabs;
    private final Consumer<Component> select;
    private final BiConsumer<Component, Integer> commit;
    private final BiConsumer<Component, Integer> move;
    private final java.util.function.BiPredicate<Component, Point> externalDrop;
    private final Function<Point, Rectangle> dropPreview;
    private final Timer animation = new Timer(16, event -> animate());
    private final Map<Component, Motion> motions = new LinkedHashMap<>();
    private Component source;
    private Component header;
    private Point pressed;
    private int grabOffsetX;
    private int grabOffsetY;
    private double ghostScale = 1;
    private int originalIndex;
    private boolean dragging;
    private boolean settling;
    private long started;
    private Point settlePointerFrom;
    private Point settlePointerTo;
    private BufferedImage image;
    private Rectangle strip;
    private Rectangle chip;
    private Rectangle sourceCover;
    private Rectangle preview;
    private JLayeredPane layeredPane;
    private final JPanel overlay = new JPanel() {
        @Override public boolean contains(int x, int y) { return false; }
        @Override protected void paintComponent(Graphics graphics) {
            if (chip == null || image == null) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

                // Cover the selected source tab while its translucent drag chip follows the pointer.
                if (sourceCover != null) {
                    g.setColor(SwingTheme.color("canvas"));
                    g.fillRect(sourceCover.x, sourceCover.y, sourceCover.width, sourceCover.height);
                }

                // A quiet, translucent half-pane preview communicates the pending split before the drop commits.
                if (preview != null && g.hitClip(preview.x, preview.y, preview.width, preview.height)) {
                    Color accent = UIManager.getColor("Component.focusColor");
                    if (accent == null) accent = new Color(53, 116, 240);
                    g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 50));
                    g.fillRoundRect(preview.x + 3, preview.y + 3, Math.max(0, preview.width - 6),
                            Math.max(0, preview.height - 6), 12, 12);
                    g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 155));
                    g.setStroke(new BasicStroke(1.4f));
                    g.drawRoundRect(preview.x + 3, preview.y + 3, Math.max(0, preview.width - 7),
                            Math.max(0, preview.height - 7), 12, 12);
                }

                int x = chip.x, y = chip.y;
                int width = chip.width - 2, height = chip.height - 4; // Exclude the shadow offset.
                Color panel = SwingTheme.color("panel");
                Color line = SwingTheme.color("border");
                if (line == null) line = new Color(90, 92, 98);
                g.setColor(new Color(0, 0, 0, 68));
                g.fillRoundRect(x + 2, y + 4, width, height, 11, 11);
                g.setComposite(AlphaComposite.SrcOver.derive(.94f));
                g.setColor(panel);
                g.fillRoundRect(x, y, width, height, 11, 11);
                g.setColor(line);
                g.drawRoundRect(x, y, width - 1, height - 1, 11, 11);
                g.translate(x + 7, y + 4);
                g.scale(1 / ghostScale, 1 / ghostScale);
                g.drawImage(image, 0, 0, null);

            } finally { g.dispose(); }
        }
    };
    private record Motion(Point from, Point to) {}
    private final KeyEventDispatcher escape = event -> {
        if (dragging && event.getID() == KeyEvent.KEY_PRESSED && event.getKeyCode() == KeyEvent.VK_ESCAPE) {
            cancel();
            return true;
        }
        return false;
    };

    TabDragController(JTabbedPane tabs, Consumer<Component> select, BiConsumer<Component, Integer> commit,
                      BiConsumer<Component, Integer> move) {
        this(tabs, select, commit, move, (host, point) -> false, point -> null);
    }

    TabDragController(JTabbedPane tabs, Consumer<Component> select, BiConsumer<Component, Integer> commit,
                      BiConsumer<Component, Integer> move, java.util.function.BiPredicate<Component, Point> externalDrop) {
        this(tabs, select, commit, move, externalDrop, point -> null);
    }

    TabDragController(JTabbedPane tabs, Consumer<Component> select, BiConsumer<Component, Integer> commit,
                      BiConsumer<Component, Integer> move, java.util.function.BiPredicate<Component, Point> externalDrop,
                      Function<Point, Rectangle> dropPreview) {
        this.tabs = tabs; this.select = select; this.commit = commit; this.move = move;
        this.externalDrop = externalDrop;
        this.dropPreview = dropPreview;
        overlay.setOpaque(false);
        install(tabs);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escape);
    }

    void install(Component component) {
        component.addMouseListener(this);
        component.addMouseMotionListener(this);
    }

    void uninstall(Component component) {
        component.removeMouseListener(this);
        component.removeMouseMotionListener(this);
    }

    @Override public void mousePressed(MouseEvent event) {
        if (!SwingUtilities.isLeftMouseButton(event)) return;
        finish();
        Point point = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), tabs);
        int index = tabs.indexAtLocation(point.x, point.y);
        if (index < 0) return;
        source = tabs.getComponentAt(index);
        originalIndex = index;
        pressed = point;
        header = tabs.getTabComponentAt(index);
        Rectangle headerBounds = headerBounds(index);
        grabOffsetX = point.x - headerBounds.x;
        grabOffsetY = point.y - headerBounds.y;
        select.accept(source);
    }

    private Rectangle headerBounds(int index) {
        return header == null || header.getParent() == null ? tabs.getBoundsAt(index)
                : SwingUtilities.convertRectangle(header.getParent(), header.getBounds(), tabs);
    }

    private int sourceIndex() {
        int selected = tabs.getSelectedIndex();
        return selected >= 0 && tabs.getComponentAt(selected) == source ? selected : tabs.indexOfComponent(source);
    }

    private boolean inSourceStrip(Point point) {
        return point.x >= 0 && point.x <= tabs.getWidth()
                && point.y >= strip.y - 3 && point.y <= strip.y + strip.height + 3;
    }

    @Override public void mouseDragged(MouseEvent event) {
        if (source == null || (event.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) return;
        Point point = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), tabs);
        if (!dragging) {
            if (pressed.distance(point) < 5) return;
            int index = sourceIndex();
            if (index < 0 || tabs.getRootPane() == null) { finish(); return; }
            strip = tabs.getBoundsAt(index);
            Rectangle headerBounds = headerBounds(index);
            double scale = tabs.getGraphicsConfiguration() == null ? 1
                    : tabs.getGraphicsConfiguration().getDefaultTransform().getScaleX();
            ghostScale = scale;
            int ghostWidth = Math.max(1, headerBounds.width);
            int ghostHeight = Math.max(1, headerBounds.height);
            image = new BufferedImage((int) Math.ceil(ghostWidth * scale),
                    (int) Math.ceil(ghostHeight * scale), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.scale(scale, scale);
                if (header instanceof JComponent component && header.getParent() != null) component.paint(g);
                else { g.translate(-headerBounds.x, -headerBounds.y); tabs.paint(g); }
            } finally { g.dispose(); }
            layeredPane = tabs.getRootPane().getLayeredPane();
            overlay.setBounds(0, 0, layeredPane.getWidth(), layeredPane.getHeight());
            layeredPane.add(overlay, JLayeredPane.DRAG_LAYER);
            dragging = true;
        }
        Point pointer = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), layeredPane);

        // Reorder only while the pointer remains over this source tab strip; leaving it enters drop targeting.
        boolean reorder = inSourceStrip(point);
        if (reorder) reorderAt(point);
        if (dragging) updateOverlay(pointer, reorder ? null : dropPreview.apply(pointer));
        event.consume();
    }

    // The overlay spans the entire desktop client area. A full repaint here would
    // redraw every terminal and plugin behind it on each mouse move / animation tick.
    private void updateOverlay(Point pointer, Rectangle nextPreview) {
        int index = sourceIndex();
        Rectangle nextCover = index < 0 ? null
                : SwingUtilities.convertRectangle(tabs, tabs.getBoundsAt(index), layeredPane);
        Rectangle nextChip = new Rectangle(pointer.x - grabOffsetX - 7, pointer.y - grabOffsetY - 4,
                (int) Math.ceil(image.getWidth() / ghostScale) + 14 + 2,
                (int) Math.ceil(image.getHeight() / ghostScale) + 8 + 4);
        repaintChange(chip, nextChip);
        repaintChange(sourceCover, nextCover);
        repaintChange(preview, nextPreview);
        chip = nextChip;
        sourceCover = nextCover;
        preview = nextPreview;
    }

    private void repaintChange(Rectangle before, Rectangle after) {
        if (Objects.equals(before, after)) return;
        // Queue on the parent so a fast release removing the overlay cannot lose the last dirty region.
        if (before != null) layeredPane.repaint(before);
        if (after != null) layeredPane.repaint(after);
    }

    private void reorderAt(Point point) {
        int current = sourceIndex();
        if (current < 0) { finish(); return; }
        Rectangle bounds = tabs.getBoundsAt(current);
        int ghostX = Math.max(0, Math.min(point.x - grabOffsetX, tabs.getWidth() - bounds.width));
        float center = ghostX + bounds.width / 2f;
        int target = current;
        // Workbench tabs form one horizontal strip. Only inspect neighbours crossed by the chip.
        int direction = center > bounds.getCenterX() ? 1 : -1;
        int step = tabs.getComponentOrientation().isLeftToRight() ? direction : -direction;
        for (int i = current + step; i >= 0 && i < tabs.getTabCount(); i += step) {
            if (direction * (center - tabs.getBoundsAt(i).getCenterX()) <= 0) break;
            target = i;
        }
        if (target != current) {
            Map<Component, Point> before = new LinkedHashMap<>();
            for (int i = 0; i < tabs.getTabCount(); i++) {
                Component item = tabs.getTabComponentAt(i);
                if (item != null && item != header) before.put(item, item.getLocation());
            }
            move.accept(source, target);
            tabs.validate();
            motions.clear();
            before.forEach((item, location) -> {
                Point targetLocation = item.getLocation();
                if (!targetLocation.equals(location)) {
                    motions.put(item, new Motion(location, targetLocation));
                    // Validation already placed the label at the destination. Restore the visible
                    // position before Swing paints, otherwise the first frame flashes at the end.
                    item.setLocation(location);
                }
            });
            started = System.nanoTime();
            if (motions.isEmpty()) animation.stop();
            else animation.start(); // Keep the next scheduled tick even on rapid reorders.
        }
    }

    @Override public void mouseReleased(MouseEvent event) {
        if (!SwingUtilities.isLeftMouseButton(event) || source == null) return;
        if (!dragging) { finish(); return; }
        Point point = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), tabs);
        Point rootPoint = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), layeredPane);
        if (!inSourceStrip(point)) {
            if (externalDrop.test(source, rootPoint)) finish(); else cancel();
            event.consume();
            return;
        }
        int index = sourceIndex();
        if (index < 0) { finish(); return; }
        if (index != originalIndex) commit.accept(source, index);
        Rectangle targetBounds = SwingUtilities.convertRectangle(tabs, headerBounds(index), layeredPane);
        settlePointerFrom = rootPoint;
        settlePointerTo = new Point(targetBounds.x + grabOffsetX, targetBounds.y + grabOffsetY);
        dragging = false;
        settling = true;
        // A release can interrupt the neighbouring tabs mid-slide. Continue from
        // their visible positions instead of jumping back to the start of the slide.
        motions.replaceAll((item, motion) -> new Motion(item.getLocation(), motion.to));
        updateOverlay(rootPoint, null);
        started = System.nanoTime();
        animation.start();
        event.consume();
    }

    private void animate() {
        double elapsed = Math.min(1, (System.nanoTime() - started) / 160_000_000d);
        double remaining = Math.pow(1 - elapsed, 3);
        motions.forEach((item, motion) -> item.setLocation(
                motion.to.x + (int) Math.round((motion.from.x - motion.to.x) * remaining),
                motion.to.y + (int) Math.round((motion.from.y - motion.to.y) * remaining)));
        if (settling) {
            updateOverlay(new Point(
                    (int) Math.round(settlePointerTo.x + (settlePointerFrom.x - settlePointerTo.x) * remaining),
                    (int) Math.round(settlePointerTo.y + (settlePointerFrom.y - settlePointerTo.y) * remaining)), null);
        }
        if (elapsed >= 1) {
            motions.clear();
            animation.stop();
            if (settling) finish();
        }
    }

    private void cancel() {
        int index = sourceIndex();
        if (index >= 0 && index != originalIndex) {
            motions.clear();
            move.accept(source, Math.min(originalIndex, tabs.getTabCount() - 1));
            tabs.validate();
        }
        finish();
    }

    private void finish() {
        animation.stop();
        motions.forEach((item, motion) -> item.setLocation(motion.to));
        motions.clear();
        if (overlay.getParent() instanceof JLayeredPane parent) {
            parent.remove(overlay);
            if (chip != null) parent.repaint(chip);
            if (sourceCover != null) parent.repaint(sourceCover);
            if (preview != null) parent.repaint(preview);
        }
        source = null; header = null; image = null; strip = null; chip = null; sourceCover = null; preview = null; layeredPane = null;
        settlePointerFrom = null; settlePointerTo = null;
        ghostScale = 1; grabOffsetX = 0; grabOffsetY = 0;
        dragging = false; settling = false;
    }

    @Override public void close() {
        finish();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(escape);
    }
}
