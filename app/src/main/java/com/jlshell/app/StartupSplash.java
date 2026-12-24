package com.jlshell.app;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** 独立于服务初始化的 Swing 启动窗口；所有窗口状态由 EDT 持有。 */
public final class StartupSplash {
    // The splash is painted before FlatLaf starts. Match the dark panel and frame.
    private static final Color BACKGROUND = new Color(0x191a1d);
    private static final Color FRAME = new Color(0x25282c);
    private static final int TRACK_X = 40, TRACK_Y = 264, TRACK_WIDTH = 440, TRACK_HEIGHT = 3;
    private final CompletableFuture<Void> firstFrame = new CompletableFuture<>();
    private JWindow window;
    private Timer animation;
    private boolean closed;
    private String status = zh() ? "正在准备工作空间" : "Preparing your workspace";

    public void show() {
        SwingUtilities.invokeLater(() -> {
            if (closed || window != null) return;
            try {
                window = new JWindow();
                window.setName("startup.splash");
                // 原生窗口在 Swing 首次 paint 前也使用品牌底色，避免白色 backing surface 闪现。
                window.setBackground(BACKGROUND);
                window.getRootPane().setBackground(BACKGROUND);
                window.setFocusableWindowState(false);
                // 冷启动时应用还没有活动主窗口，macOS 可能把非焦点 splash 放到终端/IDE 后面。
                // 仅启动阶段置顶，不抢输入焦点；主窗口就绪后立即释放。
                window.setAlwaysOnTop(true);
                window.setSize(520, 300);
                window.setLocationRelativeTo(null);
                var artwork = new Artwork();
                window.setContentPane(artwork);
                if (window.getGraphicsConfiguration().getDevice()
                        .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                    window.setShape(new RoundRectangle2D.Double(0, 0, 520, 300, 24, 24));
                }
                // The progress strip is the only animated area. Let Swing coalesce missed ticks.
                animation = new Timer(16, event -> artwork.repaint(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT));
                window.setVisible(true);
                firstFrame.thenRun(animation::start);
            } catch (Throwable error) {
                dispose();
                firstFrame.completeExceptionally(error);
            }
        });
    }

    /** Completed on the EDT after the first paint has been submitted to the toolkit. */
    CompletableFuture<Void> firstFrame() { return firstFrame; }

    public void updateStatus(String chinese, String english) {
        SwingUtilities.invokeLater(() -> { status = zh() ? chinese : english; if (window != null) window.repaint(); });
    }

    public void hide() {
        SwingUtilities.invokeLater(() -> {
            closed = true;
            if (!firstFrame.isDone()) firstFrame.completeExceptionally(
                    new java.util.concurrent.CancellationException("Splash closed before first frame"));
            dispose();
        });
    }

    private void dispose() {
        if (animation != null) { animation.stop(); animation = null; }
        if (window != null) { window.dispose(); window = null; }
    }

    private static boolean zh() { return Locale.getDefault().getLanguage().equals("zh"); }

    private final class Artwork extends JPanel {
        private final long started = System.nanoTime();
        // Enough source pixels for an 80px mark at 300% scale. Keep the 1024px master off this path.
        private final Image icon = new ImageIcon(StartupSplash.class.getResource("/icons/app_icon_256.png")).getImage();
        private boolean firstPaintQueued;
        Artwork() {
            setBackground(BACKGROUND);
            setPreferredSize(new Dimension(520, 300));
        }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setPaint(new GradientPaint(0, 0, FRAME, 520, 300, BACKGROUND));
                g.fillRect(0, 0, getWidth(), getHeight());
                if (g.hitClip(0, 0, getWidth(), TRACK_Y)) paintBranding(g);
                if (g.hitClip(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT)) paintProgress(g);
            } finally { g.dispose(); }
            if (!firstPaintQueued && !firstFrame.isDone() && isShowing()) {
                firstPaintQueued = true;
                SwingUtilities.invokeLater(() -> {
                    Toolkit.getDefaultToolkit().sync();
                    firstFrame.complete(null);
                });
            }
        }

        private void paintBranding(Graphics2D g) {
            // 安静的终端网格：只做背景秩序，不与品牌争夺注意力。
            g.setColor(new Color(195, 197, 203, 12));
            for (int x = 336; x < 520; x += 24) g.drawLine(x, 0, x, 214);
            for (int y = 22; y < 215; y += 24) g.drawLine(336, y, 520, y);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(icon, 34, 50, 80, 80, this);
            g.setColor(new Color(0xf5f6f8));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 38));
            g.drawString("JLShell", 132, 91);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(new Color(0xc3c5cb));
            g.drawString("SSH / SFTP CLIENT", 134, 117);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 19));
            g.setColor(new Color(0xd1d3da));
            g.drawString(zh() ? "连接远程，自在掌控。" : "Your servers. Within reach.", 40, 183);
            g.setColor(new Color(0x9fa2a8));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.drawString(status + "…", 40, 244);
            String version = StartupSplash.class.getPackage().getImplementationVersion();
            String label = version == null ? "DEVELOPMENT" : "v" + version;
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            g.drawString(label, 480 - g.getFontMetrics().stringWidth(label), 244);
        }

        private void paintProgress(Graphics2D g) {
            g.clipRect(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT);
            g.setColor(new Color(0x393b40));
            g.fillRoundRect(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT, 3, 3);
            int length = 110;
            long elapsed = (System.nanoTime() - started) / 1_000_000L;
            int x = TRACK_X + (int) ((elapsed % 2100) * (TRACK_WIDTH + length) / 2100) - length;
            g.setPaint(new GradientPaint(x, 0, new Color(0x3574f0), x + length, 0, new Color(0x86b2ff)));
            g.fillRoundRect(x, TRACK_Y, length, TRACK_HEIGHT, 3, 3);
        }
    }
}
