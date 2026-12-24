package com.jlshell.terminal.support;

import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.JPanel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerminalResizeCoalescerTest {
    @Test
    void continuousDragDeliversIntermediateFramesAndTheFinalBounds() throws Exception {
        var settled = new CompletableFuture<List<Integer>>();
        var coalescer = SwingExecutors.supplyOnEdtAsync(() -> {
            var panel = new JPanel();
            var clock = new AtomicLong();
            var widths = new ArrayList<Integer>();
            var resize = new TerminalResizeCoalescer(clock::get, event -> {
                widths.add(event.getComponent().getWidth());
                if (widths.size() == 5) settled.complete(List.copyOf(widths));
            });
            for (int ms = 0; ms < 60; ms++) {
                clock.set(ms * 1_000_000L);
                panel.setSize(800 + ms, 480);
                resize.resize(new ComponentEvent(panel, ComponentEvent.COMPONENT_RESIZED));
            }
            assertEquals(List.of(800, 816, 832, 848), widths);
            return resize;
        }).get(5, TimeUnit.SECONDS);
        try {
            assertEquals(List.of(800, 816, 832, 848, 859), settled.get(5, TimeUnit.SECONDS));
        } finally {
            SwingExecutors.runOnEdtAsync(coalescer::close).get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void closingCancelsThePendingFrameAndIgnoresQueuedResizeEvents() throws Exception {
        var delivered = new ArrayList<Integer>();
        var nextFrame = new CompletableFuture<Void>();
        SwingExecutors.runOnEdtAsync(() -> {
            var panel = new JPanel();
            var event = new ComponentEvent(panel, ComponentEvent.COMPONENT_RESIZED);
            var resize = new TerminalResizeCoalescer(() -> 0L, e -> delivered.add(e.getComponent().getWidth()));
            panel.setSize(640, 480);
            resize.resize(event);
            panel.setSize(800, 480);
            resize.resize(event);
            resize.close();
            resize.resize(event);
            var barrier = new javax.swing.Timer(40, e -> nextFrame.complete(null));
            barrier.setRepeats(false);
            barrier.start();
        }).get(5, TimeUnit.SECONDS);
        nextFrame.get(5, TimeUnit.SECONDS);
        assertEquals(List.of(640), delivered);
    }
}
