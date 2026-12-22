package com.nexa.chat.feature.messaging.media;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Pattern;

/** Untrusted local metadata. The eventual server contract remains authoritative. */
final class LocalAttachment {
    enum Kind { IMAGE, FILE, VIDEO }

    private static final Pattern MIME = Pattern.compile("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+");
    final Kind kind;
    final String name;
    final Long size;
    final String mime;

    LocalAttachment(Kind kind, String name, Long size, String mime) {
        this.kind = kind;
        this.name = displayName(name);
        this.size = size == null || size < 0 ? null : size;
        this.mime = normalizeMime(mime);
    }

    // SAF "Files" can return media too. Use the actual contract type and limit, never the extension.
    LocalAttachment forUpload() throws IOException {
        if (mime == null || mime.equals("application/octet-stream")) return this;
        for (AttachmentMetadata.Kind type : AttachmentMetadata.Kind.values()) {
            if (!type.accepts(mime)) continue;
            if (size != null && (size == 0 || size > type.maxBytes))
                throw new IOException("Invalid attachment size");
            Kind actual = Kind.valueOf(type.name());
            if (kind == actual) return this;
            if (kind == Kind.FILE) return new LocalAttachment(actual, name, size, mime);
        }
        throw new IOException("Unsupported attachment");
    }

    void requireUploadable() throws IOException {
        var policy = AttachmentMetadata.Kind.valueOf(kind.name());
        if (!policy.accepts(mime) || size != null && (size <= 0 || size > policy.maxBytes))
            throw new IOException("Unsupported attachment type or size");
        try { AttachmentMetadata.encodeFilename(name); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid attachment name", invalid); }
    }

    boolean matchesPicker() {
        if (kind == Kind.FILE || mime == null || mime.equals("application/octet-stream")) return true;
        return mime.startsWith(kind == Kind.IMAGE ? "image/" : "video/");
    }

    private static String normalizeMime(String value) {
        if (value == null || value.length() > 127) return null;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return MIME.matcher(normalized).matches() ? normalized : null;
    }

    private static String displayName(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < value.length() && offset < 256;) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            int type = Character.getType(codePoint);
            if (type != Character.CONTROL && type != Character.FORMAT
                    && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR) {
                result.appendCodePoint(codePoint);
            }
        }
        return result.toString().trim();
    }

    static void requireReadableContent(InputStream input) throws IOException {
        if (input == null || input.read() == -1) throw new IOException("Empty local attachment");
    }
}
