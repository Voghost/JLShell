package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatProgressBarUI;
import com.formdev.flatlaf.util.HiDPIUtils;
import java.awt.Frame;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.awt.event.WindowStateListener;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** Keep the FlatLaf track and colors. Drive its moving segment by time, not delivered frame count. */
final class SwingLoadingBar extends JProgressBar {
    SwingLoadingBar() {
        super(0, 1000);
        setIndeterminate(true);
    }

    @Override public void updateUI() { setUI(new LoadingUI()); }

    static int offset(int travel, long elapsedNanos) {
        long cycle = 3_000_000_000L;
        double phase = (elapsedNanos % cycle) * (Math.PI * 2 / cycle);
        return (int) Math.round(travel * (.5 - .5 * Math.cos(phase)));
    }

    static final class LoadingUI extends FlatProgressBarUI {
        private final Timer pulse = new Timer(WindowsFrameMode.useSolidFrame() ? 33 : 16, e -> tick());
        private final Rectangle previous = new Rectangle();
        private final Rectangle next = new Rectangle();
        private final HierarchyListener visibility = e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) syncAnimation();
        };
        private final WindowStateListener state = e -> syncAnimation();
        private Frame frame;
        private long start;
        private long elapsed;

        @Override protected void startAnimationTimer() {
            // A hidden tab still has a displayable peer. Track showing as well as iconification.
            progressBar.addHierarchyListener(visibility);
            Window owner = SwingUtilities.getWindowAncestor(progressBar);
            while (owner != null && !(owner instanceof Frame)) owner = owner.getOwner();
            if (owner instanceof Frame host) {
                frame = host;
                frame.addWindowStateListener(state);
            }
            syncAnimation();
        }

        @Override protected void stopAnimationTimer() {
            pulse.stop();
            progressBar.removeHierarchyListener(visibility);
            if (frame != null) frame.removeWindowStateListener(state);
            frame = null;
        }

        private void syncAnimation() {
            if (!progressBar.isShowing() || (frame != null && (frame.getExtendedState() & Frame.ICONIFIED) != 0)) {
                pulse.stop();
            } else if (!pulse.isRunning()) {
                start = System.nanoTime();
                elapsed = 0;
                previous.setSize(0, 0);
                pulse.start();
            }
        }

        boolean isAnimating() { return pulse.isRunning(); }

        private void tick() {
            if (pulse.isRunning() && advance(System.nanoTime() - start)) HiDPIUtils.repaint(progressBar);
        }

        // At the ends of the eased path several timer ticks can map to the same pixel.
        // Keep paint in sync with the last requested frame, including unrelated repaints.
        boolean advance(long elapsedNanos) {
            elapsed = elapsedNanos;
            if (getBox(next) == null || next.equals(previous)) return false;
            previous.setBounds(next);
            return true;
        }

        @Override protected Rectangle getBox(Rectangle box) {
            box = SwingUtilities.calculateInnerArea(progressBar, box);
            if (box.isEmpty()) return null;
            int length = Math.max(1, getBoxLength(box.width, box.height));
            int travel = box.width - length;
            int delta = offset(travel, elapsed);
            box.x += progressBar.getComponentOrientation().isLeftToRight() ? delta : travel - delta;
            box.width = length;
            return box;
        }
    }
}
