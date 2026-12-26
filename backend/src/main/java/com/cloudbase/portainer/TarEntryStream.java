package com.cloudbase.portainer;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** The content of the one file in the tar archive Docker wraps around it. */
final class TarEntryStream extends FilterInputStream {

    private static final int BLOCK = 512;
    private static final int SIZE_AT = 124;
    private static final int SIZE_LENGTH = 12;
    private static final int TYPE_AT = 156;

    private final Runnable onClose;
    private long left;
    private boolean closed;

    /** Reads up to the start of the file's content. */
    TarEntryStream(InputStream tar, Runnable onClose) throws IOException {
        super(tar);
        this.onClose = onClose;
        while (true) {
            byte[] header = tar.readNBytes(BLOCK);
            if (header.length < BLOCK || header[0] == 0) {
                throw new IOException("No file in the archive");
            }
            long size = sizeIn(header);
            byte type = header[TYPE_AT];
            if (type == '0' || type == 0) {
                left = size;
                return;
            }
            tar.skipNBytes((size + BLOCK - 1) / BLOCK * BLOCK); // notes about the file that follows
        }
    }

    /** Octal text, or for files of 8 GB and more a binary number marked by its first bit. */
    static long sizeIn(byte[] header) {
        if ((header[SIZE_AT] & 0x80) != 0) {
            long size = header[SIZE_AT] & 0x7f;
            for (int i = SIZE_AT + 1; i < SIZE_AT + SIZE_LENGTH; i++) {
                size = size << 8 | header[i] & 0xff;
            }
            return size;
        }
        String octal = new String(header, SIZE_AT, SIZE_LENGTH, StandardCharsets.US_ASCII).replace('\0', ' ').trim();
        return octal.isEmpty() ? 0 : Long.parseLong(octal, 8);
    }

    @Override
    public int read() throws IOException {
        if (left <= 0) return -1;
        int next = in.read();
        if (next < 0) throw new IOException("The archive ended early");
        left--;
        return next;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (left <= 0) return -1;
        int count = in.read(target, offset, (int) Math.min(length, left));
        if (count < 0) throw new IOException("The archive ended early");
        left -= count;
        return count;
    }

    @Override
    public long skip(long count) throws IOException {
        long skipped = in.skip(Math.min(count, left));
        left -= skipped;
        return skipped;
    }

    @Override
    public int available() throws IOException {
        return (int) Math.min(in.available(), left);
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            super.close();
        } finally {
            onClose.run();
        }
    }
}
