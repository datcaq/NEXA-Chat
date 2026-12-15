package com.nexa.chat.feature.messaging.media;

import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionRepository;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import okio.BufferedSink;

/** Dormant R1 component. Blocking methods run on a caller-owned worker. */
public final class MediaTransferClient implements Closeable {
    private static final int MAX_METADATA_BYTES = 16 * 1024;
    private final HttpUrl origin;
    private final Call.Factory http;
    private final Path privateCache;
    private final BooleanSupplier scope;
    private final Set<Call> calls = new HashSet<>();
    private final Set<Closeable> resources = new HashSet<>();
    private SessionRepository.Subscription subscription;
    private boolean closed;
    private UUID directConversation, directAuthority;
    private final UUID account, sessionEpoch;

    /** Restrict a dedicated client before any worker uses it. */
    public synchronized void bindDirect(UUID user, UUID epoch, UUID conversation, UUID authority) {
        if (account == null || !account.equals(user) || sessionEpoch == null || !sessionEpoch.equals(epoch)
                || !scope.getAsBoolean()) throw new IllegalStateException("DIRECT media session mismatch");
        if (closed || directConversation != null || !calls.isEmpty() || !resources.isEmpty()) {
            throw new IllegalStateException("DIRECT client already in use");
        }
        directAuthority = java.util.Objects.requireNonNull(authority);
        directConversation = java.util.Objects.requireNonNull(conversation);
    }

    private synchronized void checkConversation(UUID id, UUID grant) throws IOException {
        requireCurrent();
        if (directConversation != null && (!directConversation.equals(id)
                || grant != null && !directAuthority.equals(grant))) {
            throw new IOException("Attachment outside DIRECT scope");
        }
    }

    MediaTransferClient(HttpUrl origin, Call.Factory http, Path privateCache, BooleanSupplier scope) {
        this(origin, http, privateCache, scope, null, null);
    }

    MediaTransferClient(HttpUrl origin, Call.Factory http, Path privateCache, BooleanSupplier scope,
                        UUID account, UUID sessionEpoch) {
        this.account = account;
        this.sessionEpoch = sessionEpoch;
        this.origin = origin;
        this.http = http;
        this.privateCache = privateCache;
        this.scope = scope;
    }

    /**
     * Use only the application's private cache. Supply a worker executor for scope cleanup.
     * Owner dismissal closes the client even when the Auth session remains valid.
     */
    public static MediaTransferClient bind(ForegroundAuthSession auth, OkHttpClient template,
            HttpUrl origin, Path privateCache, UUID user, UUID epoch, Executor cleanupExecutor) {
        if (!origin.isHttps() || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.query() != null || origin.fragment() != null) {
            throw new IllegalArgumentException("Trusted HTTPS origin required");
        }
        var client = new MediaTransferClient(origin, auth.scopedHttpClient(template, user, epoch),
                privateCache, () -> auth.isCurrentScope(user, epoch), user, epoch);
        var observed = auth.sessions().observe(cleanupExecutor, ignored -> {
            if (!client.scope.getAsBoolean()) client.close();
        });
        synchronized (client) {
            if (client.closed) observed.close();
            else client.subscription = observed;
        }
        return client;
    }

    public final class Upload implements Closeable {
        public final UUID operationId = UUID.randomUUID();
        private final UUID conversation, authority;
        private final AttachmentMetadata.Kind kind;
        private final String mime, encodedName;
        private final FrozenAttachmentBytes bytes;

        private Upload(UUID conversation, UUID authority, AttachmentMetadata.Kind kind,
                String mime, String encodedName, FrozenAttachmentBytes bytes) {
            this.conversation = java.util.Objects.requireNonNull(conversation);
            this.authority = java.util.Objects.requireNonNull(authority);
            this.kind = kind;
            this.mime = mime;
            this.encodedName = encodedName;
            this.bytes = bytes;
        }

        @Override public void close() { release(bytes); }
    }

    public final class Download implements Closeable {
        private final FrozenAttachmentBytes bytes;

        private Download(FrozenAttachmentBytes bytes) { this.bytes = bytes; }

        /** Publishes only bytes that already passed length, MIME and SHA-256 checks. */
        public void writeTo(BufferedSink sink) throws IOException {
            requireOwned(bytes);
            bytes.writeTo(sink, MediaTransferClient.this::requireCurrent);
        }

        @Override public void close() { release(bytes); }
    }

    public interface Source {
        Upload prepare(MediaTransferClient client) throws IOException;
    }

    // Snapshot only the grant already bound by the owning DIRECT admission.
    Upload prepareBound(AttachmentMetadata.Kind kind, String mime, String name, InputStream input) throws IOException {
        UUID thread, authority;
        synchronized (this) {
            thread = directConversation;
            authority = directAuthority;
        }
        if (thread == null || authority == null) {
            closeQuietly(input);
            throw new IOException("DIRECT admission required");
        }
        return prepareDirect(thread, authority, kind, mime, name, input);
    }

    /** Takes ownership of the open content provider stream, including on failure. */
    public Upload prepareDirect(UUID conversation, UUID authority, AttachmentMetadata.Kind kind,
            String mime, String filename, InputStream source) throws IOException {
        try {
            java.util.Objects.requireNonNull(conversation);
            java.util.Objects.requireNonNull(authority);
            checkConversation(conversation, authority);
            if (!kind.accepts(mime)) throw new IOException("Unsupported attachment MIME");
            String encoded = AttachmentMetadata.encodeFilename(filename);
            retain(source);
            var bytes = FrozenAttachmentBytes.read(privateCache, source, kind.maxBytes, this::requireCurrent);
            try {
                retain(bytes);
                return new Upload(conversation, authority, kind, mime, encoded, bytes);
            } catch (IOException unavailable) {
                closeQuietly(bytes);
                throw unavailable;
            }
        } finally {
            synchronized (this) { resources.remove(source); }
            closeQuietly(source);
        }
    }

    Request uploadRequest(Upload upload) throws IOException {
        requireOwned(upload.bytes);
        return new Request.Builder().url(conversation(upload.conversation).addPathSegment("attachments").build())
                .header("Idempotency-Key", upload.operationId.toString())
                .header("X-Direct-Authority-Id", upload.authority.toString())
                .header("X-Content-SHA256", upload.bytes.checksum)
                .header("X-File-Name", upload.encodedName)
                .post(new RequestBody() {
                    @Override public MediaType contentType() { return MediaType.get(upload.mime); }
                    @Override public long contentLength() { return upload.bytes.size; }
                    @Override public boolean isOneShot() { return true; }
                    @Override public void writeTo(BufferedSink sink) throws IOException {
                        upload.bytes.writeTo(sink, MediaTransferClient.this::requireCurrent);
                    }
                }).build();
    }

    public AttachmentMetadata upload(Upload upload) throws IOException {
        var call = start(uploadRequest(upload));
        try (var response = call.execute()) {
            if (response.code() != 200 && response.code() != 201) throw new HttpFailure(response.code());
            var body = response.peekBody(MAX_METADATA_BYTES + 1);
            if (body.contentLength() > MAX_METADATA_BYTES) throw new IOException("Attachment response too large");
            var result = AttachmentMetadata.parse(body.string());
            if (result.uploadState != AttachmentMetadata.State.UPLOADED
                    || !result.conversationId.equals(upload.conversation) || result.mediaType != upload.kind
                    || !result.mimeType.equals(upload.mime) || result.sizeBytes != upload.bytes.size
                    || !result.checksum.equals(upload.bytes.checksum)
                    || !AttachmentMetadata.encodeFilename(result.originalFileName).equals(upload.encodedName)) {
                throw new IOException("Upload response does not match operation");
            }
            requireOwned(upload.bytes);
            return result;
        } finally {
            finish(call);
        }
    }

    public static final class Receipt {
        public final int status;
        public final String body;
        private Receipt(int status, String body) { this.status = status; this.body = body; }
    }

    /** Worker only. Shares the upload/download cancellation and exact active grant. */
    public Receipt settleDirect(UUID thread, UUID grant, String json) throws IOException {
        synchronized (this) {
            if (directAuthority == null || grant == null) throw new IOException("DIRECT binding required");
            checkConversation(thread, grant);
        }
        var request = new Request.Builder().url(conversation(thread).addPathSegment("messages").build())
                .header("X-Direct-Authority", grant.toString())
                .post(RequestBody.create(json, MediaType.get("application/json"))).build();
        var call = start(request);
        try (var response = call.execute()) {
            if (response.code() != 200 && response.code() != 201) throw new HttpFailure(response.code());
            var body = response.peekBody(262145);
            if (body.contentLength() > 262144) throw new IOException("Receipt too large");
            checkConversation(thread, grant);
            return new Receipt(response.code(), body.string());
        } finally { finish(call); }
    }

    Request downloadRequest(AttachmentMetadata metadata) throws IOException {
        checkConversation(metadata.conversationId, null);
        if (metadata.uploadState != AttachmentMetadata.State.LINKED) {
            throw new IOException("Linked attachment required");
        }
        return new Request.Builder().url(conversation(metadata.conversationId)
                .addPathSegment("messages").addPathSegment(metadata.messageId.toString())
                .addPathSegment("attachments").addPathSegment(metadata.attachmentId.toString()).build())
                .header("Accept-Encoding", "identity").get().build();
    }

    public Download download(AttachmentMetadata metadata) throws IOException {
        var call = start(downloadRequest(metadata));
        try (var response = call.execute()) {
            if (response.code() != 200) throw new HttpFailure(response.code());
            ResponseBody body = response.body();
            if (body == null || !metadata.mimeType.equals(response.header("Content-Type"))
                    || (body.contentLength() != -1 && body.contentLength() != metadata.sizeBytes)) {
                throw new IOException("Download metadata does not match response");
            }
            try (var input = body.byteStream()) {
                var bytes = FrozenAttachmentBytes.read(privateCache, input, metadata.sizeBytes, this::requireCurrent);
                try {
                    if (bytes.size != metadata.sizeBytes || !bytes.checksum.equals(metadata.checksum)) {
                        throw new IOException("Download integrity check failed");
                    }
                    retain(bytes);
                    return new Download(bytes);
                } catch (IOException invalid) {
                    closeQuietly(bytes);
                    throw invalid;
                }
            }
        } finally {
            finish(call);
        }
    }

    private HttpUrl.Builder conversation(UUID conversation) {
        return origin.newBuilder().encodedPath("/api/v1/conversations").addPathSegment(conversation.toString());
    }

    public static final class HttpFailure extends IOException {
        public final int statusCode;
        HttpFailure(int statusCode) {
            super("Media HTTP request rejected");
            this.statusCode = statusCode;
        }
    }

    private synchronized Call start(Request request) throws IOException {
        requireCurrent();
        Call call = http.newCall(request);
        calls.add(call);
        return call;
    }

    private synchronized void finish(Call call) { calls.remove(call); }

    private synchronized void requireCurrent() throws IOException {
        if (closed || !scope.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new IOException("Media scope unavailable");
        }
    }

    private synchronized void requireOwned(FrozenAttachmentBytes bytes) throws IOException {
        requireCurrent();
        if (!resources.contains(bytes)) throw new IOException("Attachment is no longer available");
    }

    private synchronized void retain(Closeable resource) throws IOException {
        requireCurrent();
        resources.add(java.util.Objects.requireNonNull(resource));
    }

    private void release(Closeable resource) {
        synchronized (this) { resources.remove(resource); }
        closeQuietly(resource);
    }

    @Override public void close() { retire(Runnable::run); }

    /** Reject use synchronously, then close potentially blocking provider streams on a worker. */
    public void retire(Executor cleanup) {
        Set<Call> cancelled;
        Set<Closeable> released;
        SessionRepository.Subscription observed;
        synchronized (this) {
            if (closed) return;
            closed = true;
            cancelled = new HashSet<>(calls);
            released = new HashSet<>(resources);
            calls.clear();
            resources.clear();
            observed = subscription;
            subscription = null;
        }
        if (observed != null) observed.close();
        for (Call call : cancelled) call.cancel();
        Runnable releaseAll = () -> {
            for (Closeable resource : released) closeQuietly(resource);
        };
        try {
            cleanup.execute(releaseAll);
        } catch (java.util.concurrent.RejectedExecutionException unavailable) {
            releaseAll.run();
        }
    }

    private static void closeQuietly(Closeable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException ignored) {
            // The scope is already retired and the operation cannot be used again.
        }
    }
}
