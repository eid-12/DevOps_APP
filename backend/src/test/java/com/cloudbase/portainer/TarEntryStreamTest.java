package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A download is the file itself, complete or visibly broken off, whatever Docker puts around it. */
class TarEntryStreamTest {

    private static byte[] header(String name, char type, String size) {
        byte[] header = new byte[512];
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(n, 0, header, 0, n.length);
        byte[] s = size.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(s, 0, header, 124, s.length);
        header[156] = (byte) type;
        return header;
    }

    private static byte[] archive(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(Arrays.copyOf(part, (part.length + 511) / 512 * 512));
        return out.toByteArray();
    }

    @Test
    void readsOnlyTheFile() throws IOException {
        byte[] content = "hello backup".getBytes(StandardCharsets.US_ASCII);
        AtomicInteger closed = new AtomicInteger();
        byte[] tar = archive(header("pax", 'x', "00000000005"), "notes".getBytes(StandardCharsets.US_ASCII),
                header("f", '0', "00000000014"), content, new byte[1024]);
        try (TarEntryStream in = new TarEntryStream(new ByteArrayInputStream(tar), closed::incrementAndGet)) {
            assertArrayEquals(content, in.readAllBytes());
            in.close();
        }
        assertEquals(1, closed.get(), "the helper container is removed once");
    }

    @Test
    void aCutOffFileIsAnErrorNotAShortFile() throws IOException {
        byte[] tar = Arrays.copyOf(archive(header("f", '0', "00000000014"), new byte[12]), 517);
        TarEntryStream in = new TarEntryStream(new ByteArrayInputStream(tar), () -> { });
        assertThrows(IOException.class, in::readAllBytes);
    }

    @Test
    void anEmptyArchiveHasNoFile() {
        assertThrows(IOException.class, () -> new TarEntryStream(new ByteArrayInputStream(new byte[1024]), () -> { }));
    }

    @Test
    void sizesOverEightGigabytesAreBinary() {
        byte[] header = header("f", '0', "");
        header[124] = (byte) 0x80;
        header[131] = 2; // 2 * 256^4
        assertEquals(2L << 32, TarEntryStream.sizeIn(header));
    }
}
