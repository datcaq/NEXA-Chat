package com.nexa.chat.feature.messaging.media;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.io.*;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import okio.BufferedSink;

/**
 * GROUP-only domain adapter. No DIRECT URLs or grants. Blocking I/O belongs on a worker.
 * The owner must supply a thread-safe admission check and explicitly cancel on retirement.
 */
public final class GroupMediaTransfer implements AutoCloseable {
    public enum State { EMPTY, PREPARING, READY, UPLOADING, RETRY, UPLOADED, LINKED, CLOSED }

    public interface Port {
        Result upload(Upload operation) throws IOException;
        Result commit(ChatAdmission owner, UUID operation, UUID attachment) throws IOException;
        InputStream download(ChatAdmission owner, UUID message, UUID attachment) throws IOException;
        void cancel(UUID operation);
    }

    /** Typed evidence supplied by the future GROUP adapter, never inferred from local bytes. */
    public static final class Result {
        public final ChatAdmission owner;
        public final UUID operation;
        public final AttachmentMetadata metadata;
        public Result(ChatAdmission owner, UUID operation, AttachmentMetadata metadata) {
            this.owner = Objects.requireNonNull(owner);
            this.operation = Objects.requireNonNull(operation);
            this.metadata = Objects.requireNonNull(metadata);
        }
    }

    public final class Upload {
        public final ChatAdmission owner = admission;
        public final UUID id = UUID.randomUUID();
        public final String mime, filename, checksum;
        public final long size;
        public final AttachmentMetadata.Kind kind;
        private final FrozenAttachmentBytes bytes;

        private Upload(AttachmentMetadata.Kind kind, String mime, String name, FrozenAttachmentBytes bytes) {
            this.kind = kind;
            this.mime = mime;
            filename = name;
            this.bytes = bytes;
            checksum = bytes.checksum;
            size = bytes.size;
        }

        public void writeTo(BufferedSink sink) throws IOException {
            bytes.writeTo(sink, () -> checkUpload(this));
        }
    }

    private final ChatAdmission admission;
    private final Supplier<ChatAdmission> current;
    private final Path cache;
    private final Port port;
    private State state = State.EMPTY;
    private long ticket;
    private Upload upload;
    private AttachmentMetadata metadata;

    public GroupMediaTransfer(ChatAdmission admission, Supplier<ChatAdmission> current, Path cache, Port port) {
        this.admission = Objects.requireNonNull(admission);
        this.current = Objects.requireNonNull(current);
        this.cache = Objects.requireNonNull(cache);
        this.port = Objects.requireNonNull(port);
        if (admission.type != Type.GROUP) throw new IllegalArgumentException("GROUP required");
    }

    public ChatAdmission admission() { return admission; }

    public synchronized State state() {
        if (state != State.CLOSED && current.get() != admission) close();
        return state;
    }

    private synchronized void check(long expected) throws IOException {
        if (state() == State.CLOSED || ticket != expected) throw new IOException("Retired media operation");
    }

    private synchronized void checkUpload(Upload operation) throws IOException {
        if (state() != State.UPLOADING || upload != operation) throw new IOException("Inactive upload");
    }

    synchronized long generation() { return ticket; }

    public void prepare(AttachmentMetadata.Kind kind, String mime, String name, Long declared, InputStream source)
            throws IOException {
        prepare(generation(), kind, mime, name, declared, source);
    }

    void prepare(long reservation, AttachmentMetadata.Kind kind, String mime, String name, Long declared, InputStream source)
            throws IOException {
        long expected;
        try (InputStream input = source) {
            synchronized (this) {
                if (reservation != ticket || state() != State.EMPTY || source == null || kind == null || !kind.accepts(mime)
                        || declared != null && (declared <= 0 || declared > kind.maxBytes))
                    throw new IOException("Invalid GROUP selection");
                try { AttachmentMetadata.encodeFilename(name); }
                catch (RuntimeException invalid) { throw new IOException("Invalid file name"); }
                state = State.PREPARING;
                expected = ++ticket;
            }
            FrozenAttachmentBytes bytes = null;
            try {
                var stream = new BufferedInputStream(input);
                verifyType(stream, mime);
                bytes = FrozenAttachmentBytes.read(cache, stream, kind.maxBytes, () -> check(expected));
                if (declared != null && bytes.size != declared) throw new IOException("Size mismatch");
                synchronized (this) {
                    check(expected);
                    upload = new Upload(kind, mime, name, bytes);
                    bytes = null;
                    state = State.READY;
                }
            } finally {
                synchronized (this) {
                    if (ticket == expected && state == State.PREPARING) state = State.EMPTY;
                }
                if (bytes != null) bytes.close();
            }
        }
    }

    private static void verifyType(BufferedInputStream input, String mime) throws IOException {
        input.mark(16);
        byte[] header = new byte[12];
        new DataInputStream(input).readFully(header);
        input.reset();
        String magic = new String(header, java.nio.charset.StandardCharsets.ISO_8859_1);
        boolean valid;
        switch (mime) {
            case "image/jpeg": valid = magic.startsWith("\u00ff\u00d8\u00ff"); break;
            case "image/png": valid = magic.startsWith("\u0089PNG\r\n\032\n"); break;
            case "application/pdf": valid = magic.startsWith("%PDF-"); break;
            case "video/mp4": valid = magic.startsWith("ftyp", 4); break;
            default: valid = false;
        }
        if (!valid) throw new IOException("Content type mismatch");
    }

    /** Explicit retry reuses the operation identity and frozen content. */
    public void upload() throws IOException {
        Upload attempt;
        synchronized (this) {
            if (state() != State.READY && state != State.RETRY) throw new IOException("No prepared upload");
            state = State.UPLOADING;
            attempt = upload;
        }
        try {
            checkUpload(attempt);
            Result result = port.upload(attempt);
            synchronized (this) {
                checkUpload(attempt);
                if (!matches(result) || result.metadata.uploadState != AttachmentMetadata.State.UPLOADED)
                    throw new IOException("Unverified GROUP upload");
                metadata = result.metadata;
                state = State.UPLOADED;
            }
        } finally {
            synchronized (this) {
                if (state() == State.UPLOADING && upload == attempt) state = State.RETRY;
            }
        }
    }

    private boolean matches(Result result) {
        if (result == null || result.owner != admission || !upload.id.equals(result.operation)) return false;
        var file = result.metadata;
        return admission.conversation.equals(file.conversationId) && upload.kind == file.mediaType
                && upload.mime.equals(file.mimeType) && upload.size == file.sizeBytes
                && upload.checksum.equals(file.checksum);
    }

    public void commit() throws IOException {
        final UUID operation, attachment;
        synchronized (this) {
            if (state() != State.UPLOADED) throw new IOException("Missing upload");
            operation = upload.id;
            attachment = metadata.attachmentId;
        }
        Result persisted = port.commit(admission, operation, attachment);
        if (persisted == null || !link(persisted.metadata.messageId, persisted))
            throw new IOException("Unconfirmed GROUP message");
    }

    public synchronized UUID uploadedId() {
        return state() == State.UPLOADED ? metadata.attachmentId : null;
    }

    public synchronized boolean link(UUID message, Result persisted) {
        if (state() != State.UPLOADED || !matches(persisted) || message == null
                || !metadata.attachmentId.equals(persisted.metadata.attachmentId)
                || persisted.metadata.uploadState != AttachmentMetadata.State.LINKED
                || !message.equals(persisted.metadata.messageId)) return false;
        metadata = persisted.metadata;
        state = State.LINKED;
        return true;
    }

    /** Only export after rechecking the authorized message binding, byte count and checksum. */
    public void download(UUID message, BufferedSink destination) throws IOException {
        AttachmentMetadata file;
        long expected;
        synchronized (this) {
            if (state() != State.LINKED || !metadata.messageId.equals(message))
                throw new IOException("Unlinked GROUP attachment");
            file = metadata;
            expected = ticket;
        }
        check(expected);
        try (InputStream source = port.download(admission, message, file.attachmentId);
             var copy = FrozenAttachmentBytes.read(cache, source, file.sizeBytes, () -> check(expected))) {
            if (file.sizeBytes != copy.size || !file.checksum.equals(copy.checksum))
                throw new IOException("Corrupt GROUP download");
            copy.writeTo(destination, () -> check(expected));
        }
    }

    public synchronized void cancel() {
        if (state == State.CLOSED) return;
        discard(State.EMPTY);
    }

    private void discard(State next) {
        ++ticket;
        Upload old = upload;
        upload = null;
        metadata = null;
        state = next;
        if (old != null) {
            try { port.cancel(old.id); }
            finally {
                try { old.bytes.close(); } catch (IOException ignored) {}
            }
        }
    }

    @Override public synchronized void close() {
        if (state != State.CLOSED) discard(State.CLOSED);
    }
}
