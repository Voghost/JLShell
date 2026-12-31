package com.jlshell.connectionpack.xdmcp;

import java.awt.Container;
import java.io.*;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipInputStream;
import javax.swing.*;

/** WeirdX has global screen state. Load one copy per display, isolated from all plugin and host classes. */
final class XDisplay extends ClassLoader implements AutoCloseable {
    private final Map<String, byte[]> classes = new HashMap<>();
    private final Method serve;
    private final AutoCloseable display;

    XDisplay(JPanel surface, int width, int height) throws Exception {
        super(ClassLoader.getPlatformClassLoader());
        try (var data = XDisplay.class.getResourceAsStream("/x11/display.zip")) {
            if (data == null) throw new IOException("Missing X display");
            try (var zip = new ZipInputStream(data)) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    var name = entry.getName();
                    if (name.startsWith("com/jcraft/weirdx/") && name.endsWith(".class")) {
                        classes.put(name.substring(0, name.length() - 6).replace('/', '.'), zip.readAllBytes());
                    }
                }
            }
        }
        Class<?> type = loadClass("com.jcraft.weirdx.EmbeddedDisplay");
        var constructor = type.getConstructor(Container.class, int.class, int.class);
        serve = type.getMethod("serve", InputStream.class, OutputStream.class, boolean.class);
        var init = new java.util.concurrent.FutureTask<>(() -> (AutoCloseable) constructor.newInstance(surface, width, height));
        SwingUtilities.invokeAndWait(init);
        display = init.get();
    }

    @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = classes.remove(name);
        if (bytes == null) throw new ClassNotFoundException(name);
        return defineClass(name, bytes, 0, bytes.length);
    }

    void serve(InputStream in, OutputStream out, boolean littleEndian) throws Exception {
        serve.invoke(display, in, out, littleEndian);
    }

    @Override public void close() throws Exception { display.close(); }
}
