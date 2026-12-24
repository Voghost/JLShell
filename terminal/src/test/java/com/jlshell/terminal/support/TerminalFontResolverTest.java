package com.jlshell.terminal.support;

import com.jlshell.core.model.FontProfile;
import com.jlshell.core.service.AppSettingsService;
import com.jlshell.core.service.impl.PersistentFontProfileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import java.awt.Font;
import java.util.HashMap;
import java.util.Locale;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TerminalFontResolverTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void windowsFindsYaHeiEvenWhenFamilyNamesAreLocalized() {
        var yaHei = new Font("Microsoft YaHei", Font.PLAIN, 16);
        assumeTrue("Microsoft YaHei".equals(yaHei.getFamily(Locale.ENGLISH)));
        assumeTrue(!"PingFang SC".equals(new Font("PingFang SC", Font.PLAIN, 16).getFamily(Locale.ENGLISH)));
        var automatic = new FontProfile("Monospaced", 16, false, 1.4);
        assertEquals(yaHei, TerminalFontResolver.resolve(automatic, '中', Font.PLAIN));

        for (var name : new String[]{yaHei.getFamily(Locale.SIMPLIFIED_CHINESE), "Microsoft YaHei"}) {
            var explicit = new FontProfile("Monospaced", 16, false, 1.4, name);
            assertEquals(name, TerminalFontResolver.resolve(explicit, '中', Font.BOLD).getName());
            assertEquals("Monospaced", TerminalFontResolver.resolve(explicit, 'A', Font.PLAIN).getName());
        }
    }

    @Test void independentChineseFontPreservesLatinAndStyles() {
        String chinese = TerminalFontResolver.automaticChineseFamily();
        FontProfile profile = new FontProfile("Monospaced", 16, true, 1.4, chinese);
        assertEquals(new Font("Monospaced", Font.PLAIN, 16), TerminalFontResolver.resolve(profile, 'A', Font.PLAIN));
        assertEquals(new Font(chinese, Font.BOLD | Font.ITALIC, 16), TerminalFontResolver.resolve(profile, '中', Font.BOLD | Font.ITALIC));
        assertTrue(TerminalFontResolver.isChinese('，'));
        assertTrue(TerminalFontResolver.isChinese(0x20000));
        assertFalse(TerminalFontResolver.isChinese('A'));
    }
    @Test void oldSettingsRemainValidAndNewChineseSelectionSurvivesReload() {
        var values = new HashMap<String, String>();
        AppSettingsService settings = new AppSettingsService() {
            public Optional<String> get(String key) { return Optional.ofNullable(values.get(key)); }
            public void set(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
        };
        values.put("terminal.font.family", "Monospaced");
        var service = new PersistentFontProfileService(settings);
        assertEquals("", service.activeProfile().chineseFamily());
        FontProfile profile = new FontProfile("Monospaced", 16, true, 1.4, "PingFang SC");
        service.updateActiveProfile(profile);
        assertEquals(profile, new PersistentFontProfileService(settings).activeProfile());
        service.updateActiveProfile(new FontProfile("Monospaced", 13, false, 1));
        assertEquals("", new PersistentFontProfileService(settings).activeProfile().chineseFamily());
    }
}
