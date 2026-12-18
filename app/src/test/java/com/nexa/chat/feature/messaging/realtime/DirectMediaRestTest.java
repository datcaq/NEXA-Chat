package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.media.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class DirectMediaRestTest {
    @Rule public TemporaryFolder cache = new TemporaryFolder();
    final UUID thread = UUID.randomUUID(), user = UUID.randomUUID(), epoch = UUID.randomUUID(), grant = UUID.randomUUID();
    final DirectChatScope owner = new DirectChatScope(user, epoch, thread, () -> true);
    final DirectChatScope.Admission admission = owner.admit(thread, grant);
    final MockWebServer server = new MockWebServer();
    final List<DirectMediaRest.Outcome> outcomes = new ArrayList<>();
    final List<JsonObject> messages = new ArrayList<>();
    MediaTransferClient client;
    final JsonArray items = new JsonArray();

    @Before public void setup() {
        client = new DirectMediaFixture(server.url("/"), cache.getRoot().toPath(), owner::current, user, epoch).client;
        admission.bindMedia(client,Runnable::run);
    }
    @After public void close() throws Exception { owner.close(); server.shutdown(); }

    JsonObject metadata(String name) {
        var item = new JsonObject();
        item.addProperty("attachmentId",UUID.randomUUID().toString());
        item.addProperty("originalFileName",name);
        item.addProperty("mimeType","image/png");
        item.addProperty("mediaType","IMAGE");
        item.addProperty("sizeBytes",3);
        item.addProperty("checksum","ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        items.add(item.deepCopy());
        item.addProperty("conversationId",thread.toString());
        item.add("messageId",JsonNull.INSTANCE);
        item.addProperty("createdAt",Instant.now().toString());
        item.addProperty("expiresAt",Instant.now().plusSeconds(600).toString());
        item.addProperty("uploadState","UPLOADED");
        return item;
    }

    DirectMediaRest upload() throws Exception {
        var files = new ArrayList<MediaTransferClient.Upload>();
        var ready = new ArrayList<DirectMediaRest>();
        for (String name : Arrays.asList("z.png","a.png")) {
            files.add(client.prepareDirect(thread,grant,AttachmentMetadata.Kind.IMAGE,"image/png",name,
                    new ByteArrayInputStream(new byte[]{97,98,99})));
            server.enqueue(new MockResponse().setResponseCode(201).setBody(metadata(name).toString()));
        }
        assertTrue(DirectMediaRest.upload(admission,client,files,Runnable::run,Runnable::run,ready::add,
                failure -> { throw new AssertionError(failure); }));
        for (var file : files) {
            var request = server.takeRequest(2,TimeUnit.SECONDS);
            assertEquals(file.operationId.toString(),request.getHeader("Idempotency-Key"));
            assertEquals(grant.toString(),request.getHeader("X-Direct-Authority-Id"));
            assertEquals("abc",request.getBody().readUtf8());
            file.close();
        }
        return ready.get(0);
    }

    JsonObject message(String key) {
        var row = new JsonObject();
        row.addProperty("conversationId",thread.toString());
        row.addProperty("messageId",UUID.randomUUID().toString());
        row.addProperty("clientMessageId",key);
        row.addProperty("senderId",user.toString());
        row.addProperty("type","MEDIA");
        row.addProperty("body","");
        row.addProperty("serverSequence","5");
        row.addProperty("createdAt","2026-12-15T00:00:00Z");
        row.add("attachments",items);
        return row;
    }

    boolean submit(DirectMediaRest op) {
        return op.submit(admission,client,Runnable::run,Runnable::run,outcomes::add,messages::add);
    }

    @Test public void firstDownloadSurvivesDuplicateProjectionDuringDocumentPicker() throws Exception {
        metadata("item.png");
        var settled = message(UUID.randomUUID().toString());
        var selected = DirectMediaRest.projection(thread, settled).get(0);
        // Same row reprojected while CreateDocument owns the screen.
        var latest = DirectMediaRest.projection(thread, settled.deepCopy());
        assertNotSame(selected, latest.get(0));
        assertTrue(latest.contains(latest.get(0)));
        assertTrue("First selection must still resolve", latest.contains(selected));
        server.enqueue(new MockResponse().setHeader("Content-Type","image/png").setChunkedBody("abc",1));
        var sink = new okio.Buffer();
        assertTrue(DirectMediaRest.download(admission, client, selected, Runnable::run, Runnable::run,
                bytes -> {
                    try (bytes) { bytes.writeTo(sink); }
                    catch (IOException failure) { throw new AssertionError(failure); }
                }, failure -> { throw new AssertionError(failure); }));
        assertEquals("abc", sink.readUtf8());
        assertEquals(1, server.getRequestCount());
        assertFalse(DirectMediaRest.projection(thread, message("other")).contains(selected));
        items.get(0).getAsJsonObject().addProperty("checksum", "0".repeat(64));
        assertFalse(DirectMediaRest.projection(thread, settled).contains(selected));
        owner.close();
        assertFalse(DirectMediaRest.download(admission, client, selected, Runnable::run, Runnable::run,
                bytes -> fail(), failure -> fail()));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void orderedUploadAmbiguousReplayAckHistoryLiveAndDownload() throws Exception {
        var op = upload();
        server.enqueue(new MockResponse().setResponseCode(503));
        assertTrue(submit(op));
        assertEquals(DirectMediaRest.Outcome.UNCERTAIN,outcomes.get(0));
        var first = server.takeRequest(2,TimeUnit.SECONDS);
        assertEquals("/api/v1/conversations/"+thread+"/messages",first.getPath());
        assertEquals(grant.toString(),first.getHeader("X-Direct-Authority"));
        assertNull(first.getHeader("X-Direct-Authority-Id"));
        String body = first.getBody().readUtf8();
        var json = JsonParser.parseString(body).getAsJsonObject();
        for (int i=0;i<2;i++) assertEquals(items.get(i).getAsJsonObject().get("attachmentId"),
                json.getAsJsonArray("attachmentIds").get(i));
        var row = message(json.get("clientMessageId").getAsString());
        var ack = row.deepCopy();
        ack.remove("type"); ack.remove("body"); ack.addProperty("persisted",true);
        var response = new JsonObject();
        response.add("acknowledgement",ack); response.add("message",row);
        server.enqueue(new MockResponse().setBody(response.toString()));
        assertTrue(submit(op));
        assertEquals(body,server.takeRequest(2,TimeUnit.SECONDS).getBody().readUtf8());
        assertEquals(DirectMediaRest.Outcome.PERSISTED,outcomes.get(1));
        assertFalse(submit(op));
        var history = DirectMediaRest.projection(thread,messages.get(0));
        row.remove("clientMessageId"); row.remove("conversationId");
        assertEquals(history.get(0).attachmentId,DirectMediaRest.projection(thread,row).get(0).attachmentId);
        server.enqueue(new MockResponse().setHeader("Content-Type","image/png").setBody("abc"));
        var downloads = new ArrayList<MediaTransferClient.Download>();
        assertTrue(DirectMediaRest.download(admission,client,history.get(0),Runnable::run,Runnable::run,
                downloads::add,error -> fail()));
        try (var result = downloads.get(0)) {
            var bytes = new okio.Buffer();
            result.writeTo(bytes);
            assertEquals("abc",bytes.readUtf8());
        }
    }

    private DirectMediaComposer composer(Executor worker, Executor ui) {
        return new DirectMediaComposer(admission, admission.mediaClient(), worker, ui,
                (bound, files, pool, ready, failure) -> DirectMediaRest.upload(admission, bound, files,
                        pool, ui, ready, failure),
                (op, bound, pool, result) -> op.submit(admission, bound, pool, ui, result, messages::add));
    }

    private MediaTransferClient.Upload selected(MediaTransferClient bound) throws IOException {
        return bound.prepareDirect(thread, grant, AttachmentMetadata.Kind.IMAGE, "image/png", "one.png",
                new ByteArrayInputStream(new byte[]{97,98,99}));
    }

    @Test public void composerUsesAuthenticatedAdmissionAndReplaysOnlyTheFrozenMessage() throws Exception {
        var composer = composer(Runnable::run, Runnable::run);
        server.enqueue(new MockResponse().setResponseCode(201).setBody(metadata("one.png").toString()));
        server.enqueue(new MockResponse().setResponseCode(503));
        assertTrue(composer.submit(this::selected, outcomes::add));
        assertTrue(composer.canRetry());
        assertFalse(composer.submit(this::selected, outcomes::add));
        assertEquals(grant.toString(), server.takeRequest(2,TimeUnit.SECONDS).getHeader("X-Direct-Authority-Id"));
        var original = server.takeRequest(2,TimeUnit.SECONDS);
        assertEquals(grant.toString(), original.getHeader("X-Direct-Authority"));
        server.enqueue(new MockResponse().setResponseCode(409));
        assertTrue(composer.submit(null, outcomes::add));
        assertEquals(original.getBody().readUtf8(), server.takeRequest(2,TimeUnit.SECONDS).getBody().readUtf8());
        assertFalse(composer.canRetry());
        assertEquals(Arrays.asList(DirectMediaRest.Outcome.UNCERTAIN, DirectMediaRest.Outcome.CONFLICT), outcomes);
        assertFalse(composer.submit(null, outcomes::add));
        assertEquals(3,server.getRequestCount());
    }

    @Test public void closingBeforeWorkerStartDoesNotReopenTheProvider() {
        var work = new ArrayDeque<Runnable>();
        var composer = composer(work::add, Runnable::run);
        assertTrue(composer.submit(bound -> { throw new AssertionError("stale URI"); }, outcomes::add));
        composer.close();
        work.remove().run();
        assertTrue(outcomes.isEmpty());
    }

    @Test public void dismissedComposerCannotDispatchPreparedFileOnAnotherScreen() {
        var ui = new ArrayDeque<Runnable>();
        var composer = composer(Runnable::run, ui::add);
        assertTrue(composer.submit(this::selected, outcomes::add));
        assertFalse(composer.submit(this::selected, outcomes::add));
        composer.close();
        ui.remove().run();
        assertTrue(outcomes.isEmpty());
        assertEquals(0,server.getRequestCount());
    }

    @Test public void retiredComposerCannotUseReconnectedAdmission() {
        var ui = new ArrayDeque<Runnable>();
        var composer = composer(Runnable::run, ui::add);
        assertTrue(composer.submit(this::selected, outcomes::add));
        owner.disconnect();
        assertNotNull(owner.admit(thread,grant));
        assertNull(admission.mediaClient());
        ui.remove().run();
        assertTrue(outcomes.isEmpty());
        assertFalse(composer.submit(this::selected, outcomes::add));
        assertEquals(0,server.getRequestCount());
    }

    @Test public void conflictIsTerminalWithoutNewMessageOrRetry() throws Exception {
        var op = upload();
        server.enqueue(new MockResponse().setResponseCode(409).setBody("{\"code\":\"IDEMPOTENCY_CONFLICT\"}"));
        assertTrue(submit(op));
        assertEquals(Collections.singletonList(DirectMediaRest.Outcome.CONFLICT),outcomes);
        assertFalse(submit(op)); assertTrue(messages.isEmpty());
    }

    @Test public void retirementAbortsBlockedDownloadAndDropsWorkerCallback() throws Exception {
        metadata("file.png");
        var file = DirectMediaRest.projection(thread,message(UUID.randomUUID().toString())).get(0);
        var pool = Executors.newSingleThreadExecutor();
        var ui = new ConcurrentLinkedQueue<Runnable>();
        try {
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            assertTrue(DirectMediaRest.download(admission,client,file,pool,ui::add,
                    bytes -> fail("retired download"),error -> fail("stale failure")));
            assertNotNull(server.takeRequest(3,TimeUnit.SECONDS));
            assertTrue(owner.retire(user,epoch,thread,grant));
            pool.submit(() -> {}).get(3,TimeUnit.SECONDS);
            assertFalse(ui.isEmpty());
            ui.remove().run();
            assertFalse(admission.accepts());
        } finally { pool.shutdownNow(); }
    }
}
