package com.jlshell.ui.support;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BundledFontLoaderTest {
    @Test void restoresUnequalWeightsAndRejectsCorruption() throws IOException {
        int block = 24 * 1024;
        byte[] regular = new byte[block + 1];
        regular[block] = 42;
        byte[] bold = {3, 4, 5};
        var crc = new CRC32();
        crc.update(regular);
        crc.update(bold);
        var bytes = new ByteArrayOutputStream();
        var data = new DataOutputStream(bytes);
        data.writeInt(regular.length);
        data.writeInt(bold.length);
        data.writeInt((int) crc.getValue());
        data.write(regular, 0, block);
        data.write(bold);
        data.writeByte(regular[block]);
        var pair = bytes.toByteArray();
        var fonts = BundledFontLoader.readPair(new ByteArrayInputStream(pair));
        assertArrayEquals(regular, fonts[0]);
        assertArrayEquals(bold, fonts[1]);
        assertThrows(IOException.class, () -> BundledFontLoader.readPair(new ByteArrayInputStream(pair, 0, pair.length - 1)));
        pair[pair.length - 1]++;
        assertThrows(IOException.class, () -> BundledFontLoader.readPair(new ByteArrayInputStream(pair)));
        pair[0] = 0x7f;
        assertThrows(IOException.class, () -> BundledFontLoader.readPair(new ByteArrayInputStream(pair)));
    }
}
