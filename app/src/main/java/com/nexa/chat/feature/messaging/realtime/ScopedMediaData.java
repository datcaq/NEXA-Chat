package com.nexa.chat.feature.messaging.realtime;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Owns one fresh verified download. A reader cannot race erasure or keep the array after release. */
final class ScopedMediaData implements AutoCloseable {
    private byte[] bytes;
    final String displayName;

    private ScopedMediaData(byte[] bytes, String extension) {
        this.bytes = bytes;
        displayName = "NEXA." + extension;
    }

    // Match the existing attachment contract, including the signature for each allowed MIME.
    static ScopedMediaData take(String mime, byte[] data) {
        if (data == null) return null;
        int mib = 1024 * 1024;
        if ("image/png".equals(mime) && data.length <= 8 * mib &&
                prefix(data, 0, "\u0089PNG\r\n\u001a\n")) return new ScopedMediaData(data, "png");
        if ("image/jpeg".equals(mime) && data.length <= 8 * mib &&
                prefix(data, 0, "\u00ff\u00d8\u00ff")) return new ScopedMediaData(data, "jpg");
        if ("application/pdf".equals(mime) && data.length <= 16 * mib &&
                prefix(data, 0, "%PDF-")) return new ScopedMediaData(data, "pdf");
        if ("video/mp4".equals(mime) && data.length <= 32 * mib &&
                prefix(data, 4, "ftyp")) return new ScopedMediaData(data, "mp4");
        erase(data);
        return null;
    }

    private static boolean prefix(byte[] data, int offset, String value) {
        byte[] signature = value.getBytes(StandardCharsets.ISO_8859_1);
        if (data.length < offset + signature.length) return false;
        for (int i = 0; i < signature.length; i++)
            if (data[offset + i] != signature[i]) return false;
        return true;
    }

    static void erase(byte[] bytes) {
        if (bytes != null) Arrays.fill(bytes, (byte) 0);
    }

    synchronized int size() { return bytes == null ? 0 : bytes.length; }

    synchronized int read(long offset, byte[] dest, int start, int count) {
        if (bytes == null || offset < 0 || offset >= bytes.length) return -1;
        int n = Math.min(count, bytes.length - (int) offset);
        System.arraycopy(bytes, (int) offset, dest, start, n);
        return n;
    }

    @Override public synchronized void close() {
        erase(bytes);
        bytes = null;
    }
}
