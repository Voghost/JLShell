package com.jlshell.ui.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConnectionHostInputTest {
    @Test void extractsOnlyTheHostFromLinks() {
        assertEquals("192.168.31.151", ConnectionHostInput.normalize(" https://192.168.31.151/1111//222 "));
        assertEquals("example.com", ConnectionHostInput.normalize("https://example.com:443/files?q=1#item"));
        assertEquals("2001:db8::1", ConnectionHostInput.normalize("https://[2001:db8::1]:443/files"));
        assertEquals("fe80::1%en0", ConnectionHostInput.normalize("ssh://[fe80::1%25en0]/"));
        assertEquals("example.com", ConnectionHostInput.normalize("//example.com/path"));
    }

    @Test void validatesHostsWithoutDns() {
        assertEquals("2001:db8::1", ConnectionHostInput.normalize("2001:db8::1"));
        assertEquals("192.168.1.1", ConnectionHostInput.normalize("192.168.001.001"));
        assertEquals("nas", ConnectionHostInput.normalize("nas"));
        assertEquals("xn--bcher-kva.example", ConnectionHostInput.normalize("bücher.example"));
        for (String invalid : new String[]{"", "192.168.1.999", "192.168.1", "example..com", "bad host",
                "-example.com", "ssh://", "/path", "[2001:db8:::1]", "192.168.1.1:99999", "user@example.com"}) {
            assertEquals("", ConnectionHostInput.normalize(invalid), invalid);
        }
    }
}
