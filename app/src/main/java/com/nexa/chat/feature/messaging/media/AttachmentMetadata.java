package com.nexa.chat.feature.messaging.media;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

/** TV3 Media R1 metadata. Separate from local picker metadata and message settlement. */
public final class AttachmentMetadata {
    public enum State { UPLOADED, LINKED }
    public enum Kind {
        IMAGE(8 * 1024 * 1024), FILE(16 * 1024 * 1024), VIDEO(32 * 1024 * 1024);

        final int maxBytes;
        Kind(int maxBytes) { this.maxBytes = maxBytes; }

        boolean accepts(String mime) {
            switch (this) {
                case IMAGE: return "image/png".equals(mime) || "image/jpeg".equals(mime);
                case FILE: return "application/pdf".equals(mime);
                case VIDEO: return "video/mp4".equals(mime);
                default: throw new AssertionError(this);
            }
        }
    }

    public final UUID attachmentId, conversationId, messageId;
    public final Kind mediaType;
    public final String mimeType, originalFileName, checksum;
    public final long sizeBytes;
    public final State uploadState;
    public final Instant createdAt, expiresAt;

    private AttachmentMetadata(JsonObject json) {
        attachmentId = uuid(string(json, "attachmentId"));
        conversationId = uuid(string(json, "conversationId"));
        messageId = json.get("messageId").isJsonNull() ? null : uuid(string(json, "messageId"));
        mediaType = Kind.valueOf(string(json, "mediaType"));
        mimeType = string(json, "mimeType");
        originalFileName = string(json, "originalFileName");
        encodeFilename(originalFileName);
        var size = json.getAsJsonPrimitive("sizeBytes");
        if (!size.isNumber() || !size.getAsString().matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("Invalid attachment size");
        }
        sizeBytes = Long.parseLong(size.getAsString());
        checksum = string(json, "checksum");
        uploadState = State.valueOf(string(json, "uploadState"));
        createdAt = instant(string(json, "createdAt"));
        expiresAt = json.get("expiresAt").isJsonNull() ? null : instant(string(json, "expiresAt"));
        if (!mediaType.accepts(mimeType) || sizeBytes > mediaType.maxBytes
                || !checksum.matches("[0-9a-f]{64}")
                || (uploadState == State.LINKED ? messageId == null || expiresAt != null : messageId != null)) {
            throw new IllegalArgumentException("Invalid attachment metadata");
        }
    }

    // Settlement and LIVE may reproject the same file while CreateDocument is open.
    // The caller still checks the original admission and its dedicated media client.
    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof AttachmentMetadata)) return false;
        AttachmentMetadata file = (AttachmentMetadata) other;
        return attachmentId.equals(file.attachmentId) && conversationId.equals(file.conversationId)
                && java.util.Objects.equals(messageId, file.messageId) && mediaType == file.mediaType
                && mimeType.equals(file.mimeType) && originalFileName.equals(file.originalFileName)
                && sizeBytes == file.sizeBytes && checksum.equals(file.checksum)
                && uploadState == file.uploadState && createdAt.equals(file.createdAt)
                && java.util.Objects.equals(expiresAt, file.expiresAt);
    }

    @Override public int hashCode() {
        return java.util.Objects.hash(attachmentId, conversationId, messageId, mediaType, mimeType,
                originalFileName, sizeBytes, checksum, uploadState, createdAt, expiresAt);
    }

    public static AttachmentMetadata parse(String body) throws IOException {
        try {
            return new AttachmentMetadata(JsonParser.parseString(body).getAsJsonObject());
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid attachment metadata");
        }
    }

    private static String string(JsonObject json, String key) {
        var value = json.getAsJsonPrimitive(key);
        if (!value.isString()) throw new IllegalArgumentException("Expected string");
        return value.getAsString();
    }

    private static UUID uuid(String value) {
        UUID uuid = UUID.fromString(value);
        if (!uuid.toString().equals(value)) throw new IllegalArgumentException("Noncanonical UUID");
        return uuid;
    }

    private static Instant instant(String value) {
        if (!value.endsWith("Z")) throw new IllegalArgumentException("UTC timestamp required");
        return Instant.parse(value);
    }

    static String encodeFilename(String name) {
        if (name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.codePoints().anyMatch(c -> Character.isISOControl(c)
                        || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("Invalid attachment filename");
        }
        byte[] bytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > 255) throw new IllegalArgumentException("Attachment filename too long");
        var encoded = new StringBuilder(bytes.length);
        String hex = "0123456789ABCDEF";
        for (byte value : bytes) {
            int b = value & 255;
            if (b >= 'A' && b <= 'Z' || b >= 'a' && b <= 'z' || b >= '0' && b <= '9'
                    || b == '-' || b == '_' || b == '.' || b == '~') {
                encoded.append((char) b);
            } else {
                encoded.append('%').append(hex.charAt(b >>> 4)).append(hex.charAt(b & 15));
            }
        }
        return encoded.toString();
    }
}
