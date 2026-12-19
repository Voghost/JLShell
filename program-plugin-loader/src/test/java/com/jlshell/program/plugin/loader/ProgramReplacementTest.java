package com.jlshell.program.plugin.loader;

import com.jlshell.plugin.loader.CapabilityBusImpl;
import com.jlshell.plugin.loader.PluginManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class ProgramReplacementTest {
    @TempDir Path temp;

    @Test void installsUnloadsAndReinstallsWithoutRestart() throws Exception {
        Path root = Files.createDirectory(temp.resolve("program"));
        var sessions = new PluginManager(temp.resolve("sessions").toString(), "1.0.0");
        var manager = new ProgramPluginManager(root.toString(), "1.0.0", sessions, sessions.globalRegistry(),
                new CapabilityBusImpl(sessions), id -> null, (key, fallback) -> fallback);
        var events = new java.util.ArrayList<String>();
        manager.onReplacement(events::add);
        manager.onRestartRequired(() -> events.add("restart"));
        try {
            manager.ensureLoaded();
            var jar = Files.copy(build("1.0.0", false), root.resolve("tools.jar"));
            manager.replaceExternal("test.tools", "1.0.0", jar);
            var plugin = manager.getAvailablePlugins().getFirst().instance();
            assertThat(plugin.description()).isEqualTo("active");
            Files.delete(jar);
            manager.removeExternal("test.tools");
            assertThat(plugin.description()).isEqualTo("inactive");
            assertThat(manager.getInstalledPlugins()).isEmpty();
            manager.replaceExternal("test.tools", "1.1.0", build("1.1.0", false));
            assertThat(manager.getAvailablePlugins().getFirst().instance().description()).isEqualTo("active");
            assertThat(events).containsExactly("test.tools", "test.tools", "test.tools");
        } finally { manager.shutdown(); }
    }

    @Test void requestsRestartOnlyWhenRollbackCannotReactivatePreviousPlugin() throws Exception {
        Path root = Files.createDirectory(temp.resolve("program"));
        var sessions = new PluginManager(temp.resolve("sessions").toString(), "1.0.0");
        var manager = new ProgramPluginManager(root.toString(), "1.0.0", sessions, sessions.globalRegistry(),
                new CapabilityBusImpl(sessions), id -> null, (key, fallback) -> fallback);
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        manager.onRestartRequired(requests::incrementAndGet);
        try {
            manager.ensureLoaded();
            manager.replaceExternal("test.tools", "1.0.0", build("1.0.0", false, true));
            assertThat(requests.get()).isZero();
            var broken = build("1.1.0", true);
            assertThatThrownBy(() -> manager.replaceExternal("test.tools", "1.1.0", broken))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(requests.get()).isOne();
        } finally { manager.shutdown(); }
    }

    @Test void replacesOnlyTargetAndRecoversActiveProviderOnFailure() throws Exception {
        Path root = Files.createDirectory(temp.resolve("program"));
        var sessions = new PluginManager(temp.resolve("sessions").toString(), "1.0.0");
        var manager = new ProgramPluginManager(root.toString(), "1.0.0", sessions, sessions.globalRegistry(),
                new CapabilityBusImpl(sessions), id -> null, (key, fallback) -> fallback);
        var path = root.resolve("tool.jar");
        Files.copy(build("1.0.0", false), path);
        try {
            manager.ensureLoaded();
            var old = manager.getInstalledPlugins().getFirst();
            var origin = Path.of(old.instance().getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            assertThat(origin).isNotEqualTo(path);
            Files.delete(path);
            Files.copy(build("1.1.0", false), path);
            manager.replaceExternal("test.tools", "1.1.0", path);
            assertThat(origin).doesNotExist();
            var next = manager.getInstalledPlugins().getFirst();
            assertThat(next.version()).isEqualTo("1.1.0");
            assertThat(next.instance().getClass()).isNotSameAs(old.instance().getClass());
            var broken = build("1.2.0", true);
            assertThatThrownBy(() -> manager.replaceExternal("test.tools", "1.2.0", broken))
                    .isInstanceOf(IllegalStateException.class);
            var restored = manager.getInstalledPlugins().getFirst();
            assertThat(restored.version()).isEqualTo("1.1.0");
            assertThat(restored.instance().description()).isEqualTo("active");
            manager.setPluginEnabled("test.tools", false);
            manager.replaceExternal("test.tools", "1.1.0", path);
            assertThat(manager.getInstalledPlugins().getFirst().instance().description()).isEqualTo("inactive");
        } finally { manager.shutdown(); }
    }

    private Path build(String version, boolean fail) throws Exception {
        return build(version, fail, false);
    }

    private Path build(String version, boolean fail, boolean singleUse) throws Exception {
        var source = temp.resolve("Tools.java");
        Files.writeString(source, """
                package fixture;
                import com.jlshell.plugin.api.*;
                public class Tools implements JlShellProgramPlugin {
                    boolean active, used;
                    public String id(){ return "test.tools"; }
                    public String version(){ return "%s"; }
                    public String description(){ return active ? "active" : "inactive"; }
                    public String displayName(){ return "Tools"; }
                    public void activate(ProgramPluginContext ctx){
                        if (%s || (%s && used)) throw new IllegalStateException("broken");
                        used=active=true;
                    }
                    public void deactivate(){ active=false; }
                }
                """.formatted(version, fail, singleUse));
        assertThat(ToolProvider.getSystemJavaCompiler().run(null,null,null,
                "-proc:none", "-classpath", System.getProperty("java.class.path"), "-d", temp.toString(), source.toString())).isZero();
        var manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.putValue("Manifest-Version","1.0");
        attributes.putValue("JLShell-Plugin-Id","test.tools");
        attributes.putValue("JLShell-Plugin-Scope","PROGRAM");
        attributes.putValue("JLShell-Plugin-Version",version);
        Path jar = temp.resolve(version + ".jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar),manifest)) {
            out.putNextEntry(new JarEntry("fixture/Tools.class"));
            Files.copy(temp.resolve("fixture/Tools.class"),out);
            out.putNextEntry(new JarEntry("META-INF/services/com.jlshell.plugin.api.JlShellProgramPlugin"));
            out.write("fixture.Tools".getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new JarEntry("META-INF/jlshell-plugin.json"));
            out.write("""
                    {"schemaVersion":1,"id":"test.tools","version":"%s","scope":"PROGRAM",
                     "entrypoint":"fixture.Tools","displayName":"Tools","description":"test","author":"fixture"}
                    """.formatted(version).getBytes(StandardCharsets.UTF_8));
        }
        return jar;
    }
}
