package com.jlshell.ui.swing;

import com.jlshell.core.model.ConnectionType;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.ui.model.ConnectionProfile;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionSystemHistoryTest {
    private ConnectionProfile host(String name) {
        return new ConnectionProfile("id","test",name,22,"dev",null,null,"","",false,"",ConnectionType.SSH,"",null);
    }

    @Test void cachesOnlyRecognisedSystemAndDiscardsHintsForEditedEndpoints() {
        var values = new HashMap<String,String>();
        var settings = new AppSettingsService() {
            public Optional<String> get(String key) { return Optional.ofNullable(values.get(key)); }
            public void set(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
        };
        var profile = host("private.example");
        var history = new ConnectionSystemHistory(settings);
        history.remember(profile, ConnectionSystem.DEBIAN);
        history.remember(profile, ConnectionSystem.UNKNOWN);
        assertFalse(values.toString().contains("private"));
        assertEquals(Map.of("id", ConnectionSystem.DEBIAN), new ConnectionSystemHistory(settings).lookup(List.of(profile)));
        assertTrue(history.lookup(List.of(host("new.example"))).isEmpty());
    }
}
