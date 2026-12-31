// JLShell integration for WeirdX. GPL-2.0-or-later, see COPYING.
package com.jcraft.weirdx;

import java.awt.Container;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Each instance is loaded in a dedicated class loader because the X server uses static state. */
public final class EmbeddedDisplay implements AutoCloseable {
    private boolean closed;
    public EmbeddedDisplay(Container screen, int width, int height) {
        WeirdX.weirdx = new WeirdX();
        WeirdX.width = (short) width;
        WeirdX.height = (short) height;
        WeirdX.visuals = "TrueColor16";
        Window.dDXWindow = DDXWindowImpSwing.class;
        WeirdX.weirdx.weirdx_init(screen);
        if (screen.getComponentCount() == 0) throw new IllegalStateException("X11 display unavailable");
        screen.getComponent(0).setFocusable(true);
    }

    public void serve(InputStream input, OutputStream output, boolean littleEndian) throws Exception {
        IO channel = littleEndian ? new IOLSB() : new IOMSB();
        channel.setInputStream(input);
        channel.setOutputStream(output);
        Client client;
        synchronized (this) {
            if (closed) throw new IOException("closed");
            client = new Client(channel);
            if (client.index < 0) throw new IOException("X11 capacity");
            client.setDaemon(true);
            client.start();
        }
        client.join();
    }

    public synchronized void close() {
        closed = true;
        Client.closeDownAll();
    }
}
