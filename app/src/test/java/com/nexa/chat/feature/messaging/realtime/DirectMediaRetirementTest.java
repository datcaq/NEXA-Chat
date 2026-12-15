package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;

import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import com.nexa.chat.feature.messaging.media.DirectMediaFixture;
import com.nexa.chat.feature.messaging.media.MediaTransferClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DirectMediaRetirementTest {
    @Test public void earlyDirectRetirementFencesQueuedLiveAndNeverTouchesGroup() {
        var generation = UUID.randomUUID();
        var subscription = UUID.randomUUID();
        var clears = new java.util.concurrent.atomic.AtomicInteger();
        var binding = new DirectRetirementBinding(admission, generation, conversation, clears::incrementAndGet);
        var event = new com.google.gson.JsonObject();
        event.addProperty("type","subscription.retired");
        event.addProperty("schemaVersion",1);
        event.addProperty("connectionGeneration",generation.toString());
        event.addProperty("subscriptionId",subscription.toString());
        event.addProperty("conversationId",conversation.toString());
        event.addProperty("code","NOT_FOUND");
        var group = new GroupConversation(UUID.randomUUID(), () -> true, GroupMembership.HistoryState.AVAILABLE,
                GroupMembership.Messaging.ALLOWED, 1L, 1L);
        var link = group.admitted();
        Runnable live = () -> admission.deliver(() -> fail("queued LIVE"));
        assertNotNull(admission.begin("before"));
        assertFalse(binding.receive(event));
        assertFalse(binding.bind(subscription));
        live.run();
        assertNull(admission.begin("after"));
        assertNull(chat.pending.operation());
        assertFalse(binding.receive(event));
        assertEquals(1,clears.get());
        assertNotNull(link.beginSend(UUID.randomUUID()));
        group.invalidate();
    }
    @Test public void mediaCannotCrossAccountOrEpoch() throws Exception {
        try (var server = new MockWebServer()) {
            for (boolean wrongUser : new boolean[]{true,false}) {
                var fixture = new DirectMediaFixture(server.url("/"), cache.getRoot().toPath(), chat::current,
                        wrongUser ? UUID.randomUUID() : user, wrongUser ? epoch : UUID.randomUUID());
                try (var client = fixture.client) {
                    assertThrows(IllegalStateException.class, () -> admission.bindMedia(client, Runnable::run));
                }
            }
            assertEquals(0, server.getRequestCount());
        }
    }

    @Test public void onlyCurrentDirectSubscriptionCanRetireGrant() {
        UUID connection = UUID.randomUUID(), subscription = UUID.randomUUID();
        var old = admission.observeRetirement(connection, subscription);
        var current = admission.observeRetirement(connection, subscription);
        var event = new com.google.gson.JsonObject();
        event.addProperty("type", "subscription.retired");
        event.addProperty("schemaVersion", 1);
        event.addProperty("code", "NOT_FOUND");
        event.addProperty("subscriptionId", subscription.toString());
        event.addProperty("conversationId", conversation.toString());
        event.addProperty("connectionGeneration", UUID.randomUUID().toString());
        assertFalse(current.test(event));
        event.addProperty("connectionGeneration", connection.toString());
        event.addProperty("membershipPeriodId", grant.toString());
        assertFalse(current.test(event));
        event.remove("membershipPeriodId");
        assertFalse(old.test(event));
        assertNotNull(admission.begin("pending"));
        assertTrue(current.test(event));
        assertNull(chat.pending.operation());
        assertFalse(current.test(event));
        assertFalse(chat.current());
    }
    @Rule public TemporaryFolder cache = new TemporaryFolder();
    private final UUID user = UUID.randomUUID(), epoch = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID(), grant = UUID.randomUUID();
    private final DirectChatScope chat = new DirectChatScope(user, epoch, conversation, () -> true);
    private final DirectChatScope.Admission admission = chat.admit(conversation, grant);

    @Test public void retirementCancelsPendingUploadAndRevokesPreviewBeforeWorkerCleanup() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        var cleanup = new ArrayDeque<Runnable>();
        try (var server = new MockWebServer()) {
            var fixture = new DirectMediaFixture(server.url("/"), cache.getRoot().toPath(), chat::current, user, epoch);
            try (var client = fixture.client) {
                admission.bindMedia(client, cleanup::add);
                assertTrue(chat.presentation.attach(fixture::detach));
                assertTrue(fixture.finish(fixture.pick()));
                assertNotNull(fixture.preview());
                var upload = client.prepareDirect(conversation, grant, AttachmentMetadata.Kind.FILE,
                        "application/pdf", "a.pdf", new ByteArrayInputStream(new byte[]{1, 2}));
                server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
                var result = worker.submit(() -> client.upload(upload));
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
                assertTrue(chat.retire(user, epoch, conversation, grant));
                assertNull(fixture.preview());
                assertFalse(fixture.finish(fixture.pick()));
                var error = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
                assertTrue(error.getCause() instanceof IOException);
                assertThrows(IOException.class, () -> client.upload(upload));
                assertEquals(1, server.getRequestCount());
                cleanup.remove().run();
                assertCacheEmpty();
            }
        } finally {
            worker.shutdownNow();
        }
    }

    @Test public void cachedDownloadBecomesUnreadableAndGeneric404DoesNotRetireGrant() throws Exception {
        try (var server = new MockWebServer()) {
            var fixture = new DirectMediaFixture(server.url("/"), cache.getRoot().toPath(), chat::current, user, epoch);
            try (var client = fixture.client) {
                admission.bindMedia(client, Runnable::run);
                assertThrows(IOException.class, () -> client.prepareDirect(UUID.randomUUID(), grant,
                        AttachmentMetadata.Kind.FILE, "application/pdf", "x.pdf", new ByteArrayInputStream(new byte[]{1})));
                assertThrows(IOException.class, () -> client.prepareDirect(conversation, UUID.randomUUID(),
                        AttachmentMetadata.Kind.FILE, "application/pdf", "x.pdf", new ByteArrayInputStream(new byte[]{1})));
                var linked = linked(conversation);
                assertThrows(IOException.class, () -> client.download(linked(UUID.randomUUID())));
                server.enqueue(new MockResponse().setResponseCode(404));
                assertEquals(404, assertThrows(MediaTransferClient.HttpFailure.class,
                        () -> client.download(linked)).statusCode);
                assertTrue(admission.accepts());
                server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setBody("abc"));
                try (var download = client.download(linked)) {
                    var sink = new Buffer();
                    download.writeTo(sink);
                    assertEquals("abc", sink.readUtf8());
                    assertTrue(chat.retire(user, epoch, conversation, grant));
                    assertThrows(IOException.class, () -> download.writeTo(sink));
                    assertEquals(0, sink.size());
                    assertThrows(IOException.class, () -> client.download(linked));
                    assertEquals(2, server.getRequestCount());
                    assertCacheEmpty();
                }
            }
        }
    }

    private void assertCacheEmpty() throws IOException {
        try (var paths = Files.list(cache.getRoot().toPath())) {
            assertEquals(0, paths.count());
        }
    }

    private static AttachmentMetadata linked(UUID id) throws IOException {
        var json = new com.google.gson.JsonObject();
        json.addProperty("conversationId", id.toString());
        json.addProperty("attachmentId", UUID.randomUUID().toString());
        json.addProperty("messageId", UUID.randomUUID().toString());
        json.addProperty("mediaType", "IMAGE");
        json.addProperty("mimeType", "image/png");
        json.addProperty("originalFileName", "a.png");
        json.addProperty("sizeBytes", 3);
        json.addProperty("checksum", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        json.addProperty("uploadState", "LINKED");
        json.addProperty("createdAt", "2026-12-08T03:00:00Z");
        json.add("expiresAt", com.google.gson.JsonNull.INSTANCE);
        return AttachmentMetadata.parse(json.toString());
    }
}
