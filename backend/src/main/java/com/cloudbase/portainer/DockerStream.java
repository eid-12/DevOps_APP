package com.cloudbase.portainer;

import java.nio.charset.StandardCharsets;

/** Docker's log and exec output: without a terminal it is cut into frames, each behind an 8-byte header. */
final class DockerStream {

    private static final int HEADER = 8;

    private DockerStream() {
    }

    /** The text in it. Some Portainer versions send plain text instead of frames; that is returned as it is. */
    static String decode(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return "";
        }
        if (!isFramed(raw)) {
            return plain(raw);
        }
        StringBuilder text = new StringBuilder();
        int at = 0;
        while (at + HEADER <= raw.length) {
            int size = sizeAt(raw, at + 4);
            at += HEADER;
            if (size < 0 || size > raw.length - at) {
                break;
            }
            text.append(new String(raw, at, size, StandardCharsets.UTF_8));
            at += size;
        }
        return text.isEmpty() ? plain(raw) : text.toString();
    }

    /** A header is the stream number (0 to 2) and three zero bytes, then the frame's size. */
    private static boolean isFramed(byte[] raw) {
        return raw.length >= HEADER && raw[0] >= 0 && raw[0] <= 2 && raw[1] == 0 && raw[2] == 0 && raw[3] == 0;
    }

    private static int sizeAt(byte[] raw, int at) {
        return ((raw[at] & 0xff) << 24) | ((raw[at + 1] & 0xff) << 16) | ((raw[at + 2] & 0xff) << 8) | (raw[at + 3] & 0xff);
    }

    private static String plain(byte[] raw) {
        return new String(raw, StandardCharsets.UTF_8).replace("\u0000", "");
    }
}
