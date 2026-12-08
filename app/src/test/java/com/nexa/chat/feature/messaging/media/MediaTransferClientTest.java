package com.nexa.chat.feature.messaging.media;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MediaTransferClientTest {
    private static final UUID CONVERSATION = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID AUTHORITY = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    @Rule public TemporaryFolder cache = new TemporaryFolder();

    @Test public void rawUploadRetriesExactlyDespiteChangedProviderBytes() throws Exception {
        try (var server = new MockWebServer();
             var client = client(server, new AtomicBoolean(true))) {
            byte[] source = {97, 98, 99};
            try (var upload = client.prepareDirect(CONVERSATION, AUTHORITY,
                    AttachmentMetadata.Kind.IMAGE, "image/png", "ảnh %.png", new ByteArrayInputStream(source))) {
                source[0] = 0;
                for (int status : new int[]{201, 200}) {
                    server.enqueue(new MockResponse().setResponseCode(status).setBody(
                            metadata(false, DIGEST).replace("fixture.png", "ảnh %.png")));
                    assertEquals(AttachmentMetadata.State.UPLOADED, client.upload(upload).uploadState);
                    var request = server.takeRequest(3, TimeUnit.SECONDS);
                    assertNotNull(request);
                    assertEquals("POST", request.getMethod());
                    assertEquals("/api/v1/conversations/" + CONVERSATION + "/attachments", request.getPath());
                    assertEquals(upload.operationId.toString(), request.getHeader("Idempotency-Key"));
                    assertEquals(AUTHORITY.toString(), request.getHeader("X-Direct-Authority-Id"));
                    assertEquals(DIGEST, request.getHeader("X-Content-SHA256"));
                    assertEquals("%E1%BA%A3nh%20%25.png", request.getHeader("X-File-Name"));
                    assertEquals("image/png", request.getHeader("Content-Type"));
                    assertEquals("abc", request.getBody().readUtf8());
                }
            }
            assertDirectoryEmpty();
        }
    }

    @Test public void uploadRejectsChangedFilenameAndExplicitRetryKeepsFrozenFingerprint() throws Exception {
        try (var server = new MockWebServer();
             var client = client(server, new AtomicBoolean(true));
             var upload = client.prepareDirect(CONVERSATION, AUTHORITY, AttachmentMetadata.Kind.IMAGE,
                     "image/png", "original.png", new ByteArrayInputStream(new byte[]{97, 98, 99}))) {
            server.enqueue(new MockResponse().setResponseCode(201).setBody(metadata(false, DIGEST)));
            assertThrows(IOException.class, () -> client.upload(upload));
            var first = server.takeRequest(3, TimeUnit.SECONDS);
            assertNotNull(first);
            server.enqueue(new MockResponse().setResponseCode(200).setBody(
                    metadata(false, DIGEST).replace("fixture.png", "original.png")));
            assertEquals("original.png", client.upload(upload).originalFileName);
            var retry = server.takeRequest(3, TimeUnit.SECONDS);
            assertNotNull(retry);
            for (String header : new String[]{"Idempotency-Key", "X-Direct-Authority-Id",
                    "X-Content-SHA256", "X-File-Name", "Content-Type"}) {
                assertEquals(first.getHeader(header), retry.getHeader(header));
            }
            assertEquals("original.png", retry.getHeader("X-File-Name"));
            assertEquals("abc", first.getBody().readUtf8());
            assertEquals("abc", retry.getBody().readUtf8());
        }
        assertDirectoryEmpty();
    }

    @Test public void enforcesAllMimeAndSizeBoundariesWithoutReadingBeyondLimit() throws Exception {
        assertTrue(AttachmentMetadata.Kind.IMAGE.accepts("image/jpeg"));
        assertTrue(AttachmentMetadata.Kind.FILE.accepts("application/pdf"));
        assertTrue(AttachmentMetadata.Kind.VIDEO.accepts("video/mp4"));
        assertFalse(AttachmentMetadata.Kind.VIDEO.accepts("video/mp4; profile=fake"));
        assertFalse(AttachmentMetadata.Kind.IMAGE.accepts("image/gif"));
        assertThrows(IllegalArgumentException.class, () -> AttachmentMetadata.encodeFilename("../bad"));
        assertThrows(IllegalArgumentException.class, () -> AttachmentMetadata.encodeFilename("bad\nname"));
        assertThrows(IllegalArgumentException.class, () -> AttachmentMetadata.encodeFilename("á".repeat(128)));
        int mib = 1024 * 1024;
        assertEquals(8 * mib, AttachmentMetadata.Kind.IMAGE.maxBytes);
        assertEquals(16 * mib, AttachmentMetadata.Kind.FILE.maxBytes);
        assertEquals(32 * mib, AttachmentMetadata.Kind.VIDEO.maxBytes);
        var requested = new java.util.concurrent.atomic.AtomicInteger();
        var stream = new java.io.InputStream() {
            @Override public int read() { throw new AssertionError(); }
            @Override public int read(byte[] buffer, int offset, int length) {
                requested.addAndGet(length);
                return length;
            }
        };
        assertThrows(IOException.class, () -> FrozenAttachmentBytes.read(
                cache.getRoot().toPath(), stream, 9, () -> {}));
        assertEquals(10, requested.get());
        assertDirectoryEmpty();
    }

    @Test public void verifiesLinkedDownloadBeforeReleasingAnyBytes() throws Exception {
        try (var server = new MockWebServer();
             var client = client(server, new AtomicBoolean(true))) {
            var linked = AttachmentMetadata.parse(metadata(true, DIGEST));
            server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setBody("abc"));
            try (var downloaded = client.download(linked)) {
                var sink = new Buffer();
                downloaded.writeTo(sink);
                assertEquals("abc", sink.readUtf8());
            }
            var request = server.takeRequest(3, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("GET", request.getMethod());
            assertEquals("/api/v1/conversations/" + CONVERSATION + "/messages/" + linked.messageId
                    + "/attachments/" + linked.attachmentId, request.getPath());
            assertNull(request.getHeader("Range"));
            server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setChunkedBody("abcd", 2));
            assertThrows(IOException.class, () -> client.download(linked));
            server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setBody("xyz"));
            assertThrows(IOException.class, () -> client.download(linked));
            assertThrows(IOException.class, () -> client.downloadRequest(
                    AttachmentMetadata.parse(metadata(false, DIGEST))));
            assertDirectoryEmpty();
        }
    }

    @Test public void retiredScopePreventsRetriesAndCloseReleasesSpool() throws Exception {
        var current = new AtomicBoolean(true);
        try (var server = new MockWebServer(); var client = client(server, current)) {
            var upload = client.prepareDirect(CONVERSATION, AUTHORITY, AttachmentMetadata.Kind.FILE,
                    "application/pdf", "file.pdf", new ByteArrayInputStream(new byte[]{1}));
            current.set(false);
            assertThrows(IOException.class, () -> client.upload(upload));
            assertEquals(0, server.getRequestCount());
            client.close();
            assertDirectoryEmpty();
            current.set(true);
            assertThrows(IOException.class, () -> client.upload(upload));
        }
    }

    @Test public void closeCancelsAnInFlightTransfer() throws Exception {
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var server = new MockWebServer(); var client = client(server, new AtomicBoolean(true))) {
            var linked = AttachmentMetadata.parse(metadata(true, DIGEST));
            server.enqueue(new MockResponse().setSocketPolicy(
                    okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE));
            var download = worker.submit(() -> client.download(linked));
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
            client.close();
            var failed = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> download.get(3, TimeUnit.SECONDS));
            assertTrue(failed.getCause() instanceof IOException);
            assertDirectoryEmpty();
        } finally {
            worker.shutdownNow();
        }
    }

    @Test public void rejectsMetadataWithWrongTypesAndStateRelationships() throws Exception {
        assertThrows(IOException.class, () -> AttachmentMetadata.parse(
                metadata(false, DIGEST).replace("\"sizeBytes\":3", "\"sizeBytes\":\"3\"")));
        assertThrows(IOException.class, () -> AttachmentMetadata.parse(
                metadata(false, DIGEST).replace("\"UPLOADED\"", "\"LINKED\"")));
        assertThrows(IOException.class, () -> AttachmentMetadata.parse(metadata(false, "a".repeat(63))));
    }

    private MediaTransferClient client(MockWebServer server, AtomicBoolean scope) {
        return new MediaTransferClient(server.url("/"), new okhttp3.OkHttpClient(),
                cache.getRoot().toPath(), scope::get);
    }

    private void assertDirectoryEmpty() throws IOException {
        try (var entries = java.nio.file.Files.list(cache.getRoot().toPath())) {
            assertEquals(0, entries.count());
        }
    }

    private static String metadata(boolean linked, String digest) {
        String message = linked ? "\"44444444-4444-4444-8444-444444444444\"" : "null";
        String state = linked ? "LINKED" : "UPLOADED";
        return "{\"attachmentId\":\"33333333-3333-4333-8333-333333333333\",\"conversationId\":\""
                + CONVERSATION + "\",\"messageId\":" + message + ",\"mediaType\":\"IMAGE\",\"mimeType\":\"image/png\","
                + "\"originalFileName\":\"fixture.png\",\"sizeBytes\":3,\"checksum\":\"" + digest
                + "\",\"uploadState\":\"" + state + "\",\"createdAt\":\"2026-12-08T03:00:00Z\",\"expiresAt\":null}";
    }
}
