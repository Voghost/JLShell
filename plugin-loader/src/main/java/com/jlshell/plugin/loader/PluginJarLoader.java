package com.jlshell.plugin.loader;

import com.jlshell.plugin.api.PluginScope;
import com.jlshell.plugin.loader.store.PluginPackageValidator;
import com.jlshell.plugin.loader.store.WorkbenchOptions;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Each generation owns its own JAR. Windows can then replace even a running plugin's installation. */
public final class PluginJarLoader extends URLClassLoader {
    private final Path copy;
    private final WorkbenchOptions workbench;

    private PluginJarLoader(Path copy, ClassLoader parent, WorkbenchOptions workbench) throws IOException {
        super(new URL[]{copy.toUri().toURL()}, parent);
        this.copy = copy;
        this.workbench = workbench;
    }

    public WorkbenchOptions workbench() {
        return workbench;
    }

    public static PluginJarLoader open(Path source, PluginScope scope, ClassLoader parent) throws IOException {
        Path copy = Files.createTempFile("jlshell-plugin-", ".jar");
        copy.toFile().deleteOnExit();
        try {
            Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
            var workbench = PluginPackageValidator.validateForLoading(copy, scope);
            return new PluginJarLoader(copy, parent, workbench);
        } catch (IOException | RuntimeException error) {
            Files.deleteIfExists(copy);
            throw error;
        }
    }

    @Override public void close() throws IOException {
        try { super.close(); }
        finally { Files.deleteIfExists(copy); }
    }
}
