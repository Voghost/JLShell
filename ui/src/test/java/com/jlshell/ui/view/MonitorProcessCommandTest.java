package com.jlshell.ui.view;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MonitorProcessCommandTest {
    @TempDir Path bin;

    @BeforeEach void requiresPosixShell() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "Tests require a POSIX shell");
    }

    @Test void collectsAndRanksProcessesForBothDetails() throws Exception {
        fakePs("""
                test "$#" -eq 13 && test "$1" = "-A" && test "$9" = "pmem=" || exit 2
                echo '101 worker 4.0 2.5 204800 worker one'
                echo '102 root 12.5 0.8 65536 worker two'
                echo '103 root 0.1 0.0 0 kernel'
                i=1
                while [ "$i" -le 12 ]; do
                    printf '%s root 0.0 0.0 1 idle-%s\n' "$i" "$i"
                    i=$((i + 1))
                done
                """);
        var cpu = collect("cpu");
        var memory = collect("mem");

        assertEquals(10, cpu.size());
        assertEquals(10, memory.size());
        assertEquals("102 root 12.5 0.8 65536 worker two", cpu.getFirst());
        assertEquals("101 worker 4.0 2.5 204800 worker one", memory.getFirst());
    }

    @Test void retriesWithAuxWhenPsSucceededWithoutUsableColumns() throws Exception {
        fakePs("""
                if [ "$1" = "-A" ]; then
                    echo 'PID=,user=,pcpu=,pmem=,rss=,comm='
                    echo '42 bash'
                elif [ "$1" = "aux" ]; then
                    echo 'USER PID %CPU %MEM VSZ RSS TTY STAT START TIME COMMAND'
                    echo 'root 42 12.5 3.1 8192 4096 ? Sl 09:00 0:04 /usr/bin/java worker one'
                fi
                """);
        assertEquals(List.of("42 root 12.5 3.1 4096 /usr/bin/java worker one"), collect("cpu"));
    }

    @Test void retainsBusyBoxResidentSizesAndLeavesUnavailablePercentagesUnknown() throws Exception {
        fakePs("""
                if [ "$*" = '-o pid,user,rss,comm' ]; then
                    echo 'PID USER RSS COMMAND'
                    echo '22 nobody 2048 service one'
                    echo '12 root 3.5M service two'
                else
                    exit 1
                fi
                """);
        var expected = List.of("12 root - - 3584 service two", "22 nobody - - 2048 service one");
        assertEquals(expected, collect("mem"));
        assertEquals(expected, collect("cpu"));
    }

    @Test void ranksOverviewAndCountsAllStates() throws Exception {
        fakePs("""
                echo '101 worker 4.0 2.5 204800 Sl 01:02 worker one'
                echo '102 root 12.5 0.8 65536 R 01:03 worker two'
                echo '105 root 0.0 0.0 0 Z 00:02 zombie'
                echo '106 root 0.0 0.0 0 D 00:02 blocked'
                """);
        var cpu = collect("topCpu");
        assertEquals("counts 4 1 1 1 1", cpu.getFirst());
        assertTrue(cpu.get(1).startsWith("102 "));
        assertTrue(collect("topRss").get(1).startsWith("101 "));
    }

    private void fakePs(String body) throws Exception {
        Path executable = Files.writeString(bin.resolve("ps"), "#!/bin/sh\n" + body);
        assertTrue(executable.toFile().setExecutable(true));
    }

    private List<String> collect(String metric) throws Exception {
        var builder = new ProcessBuilder("/bin/sh", "-c", "export LC_ALL=C; " + TerminalWorkspaceView.buildDetailCmd(metric));
        builder.environment().compute("PATH", (key, path) -> bin + ":/usr/bin:/bin");
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (metric.startsWith("top")) return output.lines().dropWhile(line -> !line.startsWith("counts ")).toList();
            int marker = output.indexOf("---PROCESSES---\n");
            assertTrue(marker >= 0);
            return output.substring(marker + "---PROCESSES---\n".length()).lines().toList();
        } finally {
            process.destroyForcibly();
        }
    }
}
