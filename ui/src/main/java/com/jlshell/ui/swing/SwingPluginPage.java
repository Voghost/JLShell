package com.jlshell.ui.swing;

import com.jlshell.ui.view.PluginsTabView;
import com.jlshell.ui.model.WorkspacePage;
import javax.swing.*;
import java.awt.BorderLayout;
import java.util.function.Supplier;

/** Swing 工厂在 EDT 执行，内容随页面关闭释放。 */
final class SwingPluginPage extends PluginPanel implements AutoCloseable {
    record Prepared(Supplier<SwingPluginPage> factory, Runnable releaseModel) {}
    private final JComponent content;
    private boolean closed;
    private com.jlshell.ui.support.PluginOpenTiming timing;

    private SwingPluginPage(JComponent content) {
        super(new BorderLayout());
        this.content = content;
        setName("plugin.nativePage");
        setOpaque(false);
        PluginGlass.attach(content);
        add(content);
    }

    static Prepared prepare(WorkspacePage tab) {
        var timing = (com.jlshell.ui.support.PluginOpenTiming)
                tab.getProperties().get(com.jlshell.ui.support.PluginOpenTiming.PROPERTY);
        var edtQueue = timing == null ? null : timing.step("edt-page-queue");
        java.util.function.Function<JComponent,SwingPluginPage> wrap = body -> {
            var page = new SwingPluginPage(body);
            page.timing = timing;
            return page;
        };
        if (tab.getProperties().get(PluginsTabView.NATIVE_VIEW) instanceof Supplier<?> supplier) {
            return new Prepared(() -> {
                if (edtQueue != null) edtQueue.close();
                if (timing != null) timing.mark("edt-factory-start");
                if (timing == null) return wrap.apply((JComponent) supplier.get());
                try {
                    return timing.trace().call("swing-view-factory", () -> wrap.apply((JComponent) supplier.get()));
                } catch (RuntimeException | Error error) { timing.failed(error); throw error; }
            }, () -> {});
        }
        return new Prepared(() -> wrap.apply(tab.getContent() == null ? new JPanel() : tab.getContent().get()), () -> {});
    }

    JComponent viewContent() { return content; }

    @Override protected void paintChildren(java.awt.Graphics graphics) {
        super.paintChildren(graphics);
        if (timing != null && isShowing() && getWidth() > 0 && getHeight() > 0) {
            timing.mark("swing-first-paint");
            timing.finish("swing-first-paint");
            timing = null;
        }
    }

    @Override public void close() {
        if (closed) return; closed = true;
        PluginGlass.detach(content);
        if (timing != null) { timing.finish("closed-before-display"); timing = null; }
        if (content instanceof AutoCloseable resource) {
            try { resource.close(); } catch (Exception error) {
                org.slf4j.LoggerFactory.getLogger(SwingPluginPage.class).warn("Cannot close plugin view", error);
            }
        }
        removeAll();
    }
}
