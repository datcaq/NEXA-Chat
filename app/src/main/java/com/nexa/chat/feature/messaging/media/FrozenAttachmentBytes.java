package com.nexa.chat.feature.messaging.media;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import okio.BufferedSink;

/** A private, delete-on-close spool. Reads never reopen the selected provider. */
final class FrozenAttachmentBytes implements Closeable {
    private static final int BUFFER_BYTES = 8192;
    private final FileChannel file;
    final long size;
    final String checksum;

    private FrozenAttachmentBytes(FileChannel file, long size, String checksum) {
        this.file = file;
        this.size = size;
        this.checksum = checksum;
    }

    interface ScopeCheck { void check() throws IOException; }

    static FrozenAttachmentBytes read(Path privateCache, InputStream source, long limit,
            ScopeCheck scope) throws IOException {
        Path path = Files.createTempFile(privateCache, "nexa-media-", ".part");
        FileChannel channel = null;
        boolean retained = false;
        try {
            channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE,
                    StandardOpenOption.DELETE_ON_CLOSE);
            byte[] bytes = new byte[BUFFER_BYTES];
            var digest = digest();
            long size = 0;
            for (;;) {
                scope.check();
                int n = source.read(bytes, 0, (int) Math.min(bytes.length, limit - size + 1));
                if (n < 0) break;
                if (n == 0) throw new IOException("Attachment stream made no progress");
                if (n > limit - size) throw new IOException("Attachment exceeds size limit");
                digest.update(bytes, 0, n);
                var buffer = ByteBuffer.wrap(bytes, 0, n);
                while (buffer.hasRemaining()) channel.write(buffer);
                size += n;
            }
            if (size == 0) throw new IOException("Empty attachment");
            scope.check();
            retained = true;
            return new FrozenAttachmentBytes(channel, size, hex(digest.digest()));
        } finally {
            if (!retained) {
                try {
                    if (channel != null) channel.close();
                } finally {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    void writeTo(BufferedSink sink, ScopeCheck scope) throws IOException {
        byte[] bytes = new byte[BUFFER_BYTES];
        long offset = 0;
        while (offset < size) {
            scope.check();
            var buffer = ByteBuffer.wrap(bytes, 0, (int) Math.min(bytes.length, size - offset));
            int n = file.read(buffer, offset);
            if (n <= 0) throw new IOException("Attachment spool unavailable");
            sink.write(bytes, 0, n);
            offset += n;
        }
        scope.check();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        String digits = "0123456789abcdef";
        for (byte value : bytes) {
            out.append(digits.charAt((value & 255) >>> 4)).append(digits.charAt(value & 15));
        }
        return out.toString();
    }

    @Override public void close() throws IOException { file.close(); }
}
