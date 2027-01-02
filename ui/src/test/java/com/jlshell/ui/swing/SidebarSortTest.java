package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.model.HostKeyVerificationMode;
import com.jlshell.data.entity.AuthenticationType;
import com.jlshell.ui.model.ConnectionProfile;
import com.jlshell.ui.swing.SidebarSort.Field;
import com.jlshell.ui.swing.SidebarSort.Rule;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SidebarSortTest {
    @Test void preservesLegacySettingsAndManualOrder() {
        for (var value : List.of("custom", "name", "type", "modified-newest", "modified-oldest")) {
            assertEquals(value, SidebarSort.parse(value).encode());
        }
        assertTrue(SidebarSort.parse("custom").rules().isEmpty());
        assertEquals(List.of("c", "b", "a"), sorted("custom", ssh("c"), ssh("b"), ssh("a")));
        assertEquals(List.of("a", "b", "c"), sorted("name", ssh("c"), ssh("b"), ssh("a")));
    }

    @Test void roundTripsAllFieldsAndRejectsDuplicateFields() {
        var draft = new ArrayList<Rule>();
        for (Field field : Field.values()) draft.add(new Rule(field, draft.size() % 2 == 0));
        var sort = new SidebarSort(draft);
        draft.clear();
        assertEquals(Field.values().length, sort.rules().size());
        assertThrows(UnsupportedOperationException.class, sort.rules()::clear);
        assertEquals(sort, SidebarSort.parse(sort.encode()));
        assertThrows(IllegalArgumentException.class,
                () -> new SidebarSort(List.of(new Rule(Field.TYPE, true), new Rule(Field.TYPE, false))));
    }

    @Test void invalidSettingsFallBackToNameInsteadOfApplyingPartialRules() {
        assertEquals("name", SidebarSort.parse(null).encode());
        for (var value : List.of("", " ", "garbage", "v1:", "v2:type:desc", "v1:tag", "v1:port:none",
                "v1:host:asc,", "v1:type:asc,tag:desc,type:desc", "v1:tag:desc,unknown:asc")) {
            assertEquals("name", SidebarSort.parse(value).encode(), value);
        }
    }

    @Test void sortsNamesNaturallyWithUnlimitedDigitsAndStableIdFallback() {
        var names = List.of("主机10", "主机2", "host-02", "host-10", "HOST-2", "host-0", "host-00",
                "host-111111111111111111111111", "host-99999999999999999999999");
        assertEquals(List.of("host-0", "host-00", "HOST-2", "host-02", "host-10",
                        "host-99999999999999999999999", "host-111111111111111111111111", "主机2", "主机10"),
                names.stream().sorted(SidebarSort::compareNames).toList());
        var a = profile("a", "Host", "ssh", "", 22, null);
        var b = profile("b", "HOST", "ssh", "", 22, null);
        assertEquals(List.of("a", "b"), sorted("v1:type:asc,name:desc", b, a));
        assertEquals(List.of("node2", "node10"), sorted("type", ssh("node10"), ssh("node2")));
    }

    @Test void distinguishesExtensionKindsAndAppliesEachDirectionIndependently() {
        var vnc = profile("a", "vm1", "vnc", "", 5900, null, "staging");
        var rdp = profile("b", "vm1", "rdp", "", 3389, null, "dev");
        var ssh1 = profile("c", "vm2", "ssh", "", 22, null, "dev");
        var ssh2 = profile("d", "vm10", "ssh", "", 22, null, "dev", "aaa");
        var ssh3 = profile("e", "vm1", "ssh", "", 22, null, "staging");
        var ssh4 = profile("f", "vm0", "ssh", "", 22, null);
        var rule = "v1:type:asc,tag:desc,name:desc";
        assertEquals(rule, SidebarSort.parse(rule).encode());
        assertEquals(List.of("b", "e", "d", "c", "f", "a"), sorted(rule, vnc, ssh1, rdp, ssh4, ssh2, ssh3));
        assertEquals(List.of("a", "f", "b"), sorted("v1:type:desc", ssh4, rdp, vnc));
    }

    @Test void firstTagWinsAndMissingTagsAlwaysSortLast() {
        var early = profile("z", "z", "ssh", "", 22, null, "ops2", "zzz");
        var later = profile("y", "y", "ssh", "", 22, null, "ops10", "aaa");
        var missing = ssh("a");
        assertEquals(List.of("z", "y", "a"), sorted("v1:tag:asc", missing, later, early));
        assertEquals(List.of("y", "z", "a"), sorted("v1:tag:desc", missing, later, early));
    }

    @Test void comparesAddressPartsAndPortsNumericallyWithMissingValuesLast() {
        var small = profile("a", "a", "ssh", "10.0.0.2", 22, null);
        var large = profile("b", "b", "ssh", "10.0.0.2", 100, null);
        var other = profile("c", "c", "ssh", "10.0.0.10", 1, null);
        var noPort = profile("d", "d", "ssh", "10.0.0.2", 0, null);
        var missing = profile("e", "e", "ssh", "", 0, null);
        assertEquals(List.of("b", "a", "d", "c", "e"),
                sorted("v1:host:asc,port:desc", missing, noPort, other, small, large));
        assertEquals(List.of("c", "a", "b", "d", "e"),
                sorted("v1:host:desc,port:asc", missing, noPort, large, other, small));
    }

    @Test void browserHostIgnoresUrlCredentialsPathQueryAndFragment() {
        var first = profile("a", "a", "browser", "https://z@node2.example/z?q=z#z", 0, null);
        var second = profile("b", "b", "browser", "node2.example/a?q=a#a", 0, null);
        var third = profile("c", "c", "browser", "http://node10.example/", 0, null);
        var malformed = profile("d", "d", "browser", "https://bad host", 0, null);
        assertEquals(List.of("a", "b", "c", "d"), sorted("v1:host:asc", malformed, third, second, first));
        assertEquals(List.of("c", "a", "b", "d"), sorted("v1:host:desc", malformed, third, second, first));
    }

    @Test void comparesModificationTimestampsAtFullPrecision() {
        var early = profile("z", "z", "ssh", "", 22, Instant.EPOCH);
        var later = profile("y", "y", "ssh", "", 22, Instant.EPOCH.plusNanos(1));
        var missing = ssh("a");
        assertEquals(List.of("z", "y", "a"), sorted("modified-oldest", missing, later, early));
        assertEquals(List.of("y", "z", "a"), sorted("modified-newest", missing, early, later));
    }

    private static List<String> sorted(String setting, ConnectionProfile... profiles) {
        return Arrays.stream(profiles).sorted(SidebarSort.parse(setting)::compare).map(ConnectionProfile::id).toList();
    }

    private static ConnectionProfile ssh(String name) {
        return profile(name, name, "ssh", "", 22, null);
    }

    private static ConnectionProfile profile(String id, String name, String protocol, String host, int port,
                                             Instant updated, String... tags) {
        boolean ssh = protocol.equals("ssh");
        return new ConnectionProfile(id, name, host, port, "user", AuthenticationType.PASSWORD,
                HostKeyVerificationMode.STRICT, "", "", false, null,
                ssh ? ConnectionType.SSH : ConnectionType.EXTENSION, null, null, updated, List.of(tags), "",
                ssh ? Map.of() : Map.of("provider", "com.jlshell.connection-pack", "kind", protocol));
    }
}
