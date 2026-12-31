package com.jlshell.connectionpack.rdp;

import com.sun.jna.Pointer;
import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

/** The native frame pointer is valid only during draw(). Keep a Java-owned copy for Swing. */
final class RdpCanvas extends JComponent {
    private final RdpInput input;
    private BufferedImage frame;
    private char pendingHigh;

    RdpCanvas(RdpInput input) {
        this.input = input;
        setFocusable(true);
        setFocusTraversalKeysEnabled(false);
        addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) {
                pendingHigh = 0;
                input.reset();
            }
        });
        addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) { key(e, true); }
            @Override public void keyReleased(KeyEvent e) { key(e, false); }
            @Override public void keyTyped(KeyEvent e) {
                char ch = e.getKeyChar();
                e.consume();
                if (Character.isHighSurrogate(ch)) {
                    pendingHigh = ch;
                    return;
                }
                if (Character.isLowSurrogate(ch)) {
                    if (pendingHigh != 0) input.text(Character.toCodePoint(pendingHigh, ch));
                } else if (ch >= 128 && ch != KeyEvent.CHAR_UNDEFINED) {
                    input.text(ch);
                }
                pendingHigh = 0;
            }
            private void key(KeyEvent e, boolean down) {
                input.key(RdpInput.scan(e), down);
                e.consume();
            }
        });
        var pointer = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) { pointer(e, 1, 0); }
            @Override public void mouseDragged(MouseEvent e) { pointer(e, 1, 0); }
            @Override public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                if (e.getButton() <= 3) pointer(e, 2, e.getButton());
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (e.getButton() <= 3) pointer(e, 3, e.getButton());
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                int amount = (int) Math.round(-120 * e.getPreciseWheelRotation());
                if (amount != 0) pointer(e, 4, Math.clamp(amount, -240, 240));
            }
        };
        addMouseListener(pointer);
        addMouseMotionListener(pointer);
        addMouseWheelListener(pointer);
    }

    synchronized int draw(Pointer pixels, int width, int height, int left, int top, int right, int bottom) {
        if (pixels == null || width <= 0 || height <= 0 || (long) width * height > 16_777_216
                || left < 0 || top < 0 || right < left || bottom < top || left >= width || top >= height) {
            return 1;
        }
        if (frame == null || width != frame.getWidth() || height != frame.getHeight()) {
            frame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            top = 0;
            bottom = height - 1;
        }
        int offset = top * width;
        int count = (Math.min(bottom, height - 1) + 1 - top) * width;
        int[] data = ((DataBufferInt) frame.getRaster().getDataBuffer()).getData();
        pixels.read(4L * offset, data, offset, count);
        repaint();
        return 0;
    }

    private Rectangle boundsOfFrame() {
        double scale = Math.min((double) getWidth() / frame.getWidth(), (double) getHeight() / frame.getHeight());
        int w = Math.max(1, (int) Math.round(frame.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(frame.getHeight() * scale));
        return new Rectangle((getWidth() - w) / 2, (getHeight() - h) / 2, w, h);
    }

    private synchronized void pointer(MouseEvent e, int kind, int value) {
        if (frame == null) return;
        Rectangle dest = boundsOfFrame();
        if (!dest.contains(e.getPoint()) && kind != 3 && e.getID() != MouseEvent.MOUSE_DRAGGED) return;
        int x = Math.clamp((long) (e.getX() - dest.x) * frame.getWidth() / dest.width, 0, frame.getWidth() - 1);
        int y = Math.clamp((long) (e.getY() - dest.y) * frame.getHeight() / dest.height, 0, frame.getHeight() - 1);
        input.pointer(kind, value, x, y);
    }

    @Override protected synchronized void paintComponent(Graphics graphics) {
        graphics.setColor(Color.BLACK);
        graphics.fillRect(0, 0, getWidth(), getHeight());
        if (frame == null) return;
        Rectangle area = boundsOfFrame();
        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(frame, area.x, area.y, area.width, area.height, null);
        } finally {
            g.dispose();
        }
    }
}
