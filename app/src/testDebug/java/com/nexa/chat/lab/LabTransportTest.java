package com.nexa.chat.lab;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.io.IOException;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class LabTransportTest {
    final MockWebServer server = new MockWebServer();
    final Scope session = new Scope(randomUUID(), randomUUID(), randomUUID());
    final UUID room = randomUUID(), lineage = randomUUID(), message = randomUUID(), op = randomUUID();
    final AtomicBoolean active = new AtomicBoolean(true);
    final String prefix = "/api/lab/v3/" + room + "/" + lineage + "/7/";
    LabTransport lab;

    @Before public void start() throws Exception {
        server.start();
        bind(Type.DIRECT);
    }

    void bind(Type type) {
        if (lab != null) lab.close();
        lab = new LabTransport(server.url("/"), new OkHttpClient(),
                new ChatAdmission(session, type, room, lineage, 7), active::get);
    }

    @After public void stop() throws Exception {
        lab.close();
        server.shutdown();
    }

    static JsonObject obj(Object... pairs) {
        JsonObject value = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2)
            value.add((String) pairs[i], new Gson().toJsonTree(pairs[i+1]));
        return value;
    }

    MockResponse json(Object value) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString());
    }

    RecordedRequest take(String method, String path) throws Exception {
        RecordedRequest request = server.takeRequest(3, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(method, request.getMethod());
        assertEquals(path, request.getPath());
        return request;
    }

    @Test public void explicitPrivateHttpsOnly() {
        for (String origin : List.of("https://example.org:30444/", "http://localhost:30444/",
                "https://localhost:29444/", "https://localhost:30444/path"))
            assertThrows(IllegalArgumentException.class, () -> LabTransport.disposable(
                    true, HttpUrl.get(origin), null, lab.scope, () -> lab.scope));
        assertThrows(IllegalArgumentException.class, () -> LabTransport.disposable(
                false, HttpUrl.get("https://10.0.2.2:30444/"), null, lab.scope, () -> lab.scope));
    }

    @Test public void deliveryIsEmptyAndIndependentFromRead() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204));
        lab.acknowledgeReceived(message);
        assertEquals(0, take("PUT", prefix + "delivery/" + message).getBodySize());
        var evidence = obj("messageId", message, "deliveredAt", null, "readAt", "2026-01-01T00:00:00Z");
        server.enqueue(json(evidence));
        var receipt = lab.senderReceipt(message);
        assertNull(receipt.deliveredAt);
        assertNotNull(receipt.readAt);
        take("GET", prefix + "history/" + message + "/receipt");
        evidence.remove("readAt");
        server.enqueue(json(evidence));
        assertThrows(IllegalArgumentException.class, () -> lab.senderReceipt(message));
        bind(Type.GROUP);
        assertThrows(IllegalArgumentException.class, () -> lab.senderReceipt(message));
    }

    @Test public void retirementDuringRequestDiscardsSuccess() throws Exception {
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest r) {
                active.set(false);
                return new MockResponse().setResponseCode(204);
            }
        });
        assertThrows(IOException.class, () -> lab.acknowledgeReceived(message));
        assertThrows(IOException.class, () -> lab.senderReceipt(message));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void noAutomaticRedirectOrRetry() throws Exception {
        for (int code : new int[]{302,400,404,409,503,401}) {
            server.enqueue(new MockResponse().setResponseCode(code).setHeader("Location", "/other"));
            assertEquals(code, assertThrows(LabTransport.Failure.class,
                    () -> lab.acknowledgeReceived(message)).status);
        }
        assertEquals(6, server.getRequestCount());
    }

    JsonObject reactions(UUID id, String revision, String mine, JsonObject counts) {
        return obj("messageId", id, "revision", revision, "mine", mine, "counts", counts,
                "scope", lab.scope.type == Type.DIRECT ? "DIRECT_VISIBLE" : "SELF_ONLY");
    }

    @Test public void exactCountsAndGroupPrivacy() {
        String huge = "999999999999999999999999";
        try (var messages = new LabMessages(lab, Runnable::run, code -> {})) {
            var row = reactions(message, "4", null, obj("👍", huge));
            assertEquals(new BigInteger(huge), messages.parse(message, row).counts.get("👍"));
            row.addProperty("revision", 4);
            assertThrows(IllegalArgumentException.class, () -> messages.parse(message, row));
        }
        bind(Type.GROUP);
        try (var messages = new LabMessages(lab, Runnable::run, code -> {})) {
            var row = reactions(message, "4", "👍", obj("👍", "2"));
            assertThrows(IllegalArgumentException.class, () -> messages.parse(message, row));
            row.add("counts", obj("👍", "1"));
            assertEquals("👍", messages.parse(message, row).mine);
            row.addProperty("scope", "DIRECT_VISIBLE");
            assertThrows(IllegalArgumentException.class, () -> messages.parse(message, row));
        }
    }

    final BlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    void drain(int n) throws Exception {
        for (int i = 0; i < n; i++) Objects.requireNonNull(main.poll(4, TimeUnit.SECONDS)).run();
    }

    void projection(UUID id, UUID target) {
        server.enqueue(json(obj("replyToMessageId", target)));
        server.enqueue(json(reactions(id, "2", "👍", obj("👍", "1"))));
    }

    @Test public void replyPostHistoryAndRedaction() throws Exception {
        try (var messages = new LabMessages(lab, main::add, code -> fail())) {
            var actions = messages.actions;
            projection(message, null);
            actions.live(actions.row(message, null, null));
            drain(2);
            take("GET", prefix + "history/" + message + "/reply");
            take("GET", prefix + "reactions/" + message);
            actions.select(message);
            assertTrue(actions.submit("reply"));
            UUID client = actions.pending().clientMessageId;
            var post = take("POST", prefix + "reply");
            assertEquals(obj("clientMessageId", client, "body", "reply", "replyToMessageId", message),
                    JsonParser.parseString(post.getBody().readUtf8()));
            UUID sent = randomUUID();
            server.enqueue(json(obj("messageId", sent, "clientMessageId", client, "replyToMessageId", message)));
            drain(1);
            projection(sent, message);
            actions.live(actions.row(sent, null, null));
            drain(2);
            assertNull(actions.pending());
            assertEquals(message, actions.target(sent));
            projection(message, null);
            projection(sent, null);
            actions.replaceVisible(List.of(actions.row(message,null,null), actions.row(sent,message,client)));
            drain(4);
            assertNull(actions.target(sent));
        }
    }

    @Test public void conflictRefetchThenRemoveWithNewOperation() throws Exception {
        AtomicInteger status = new AtomicInteger();
        try (var messages = new LabMessages(lab, main::add, status::set)) {
            var actions = messages.actions;
            projection(message, null);
            actions.live(actions.row(message, null, null));
            drain(2);
            server.takeRequest();
            server.takeRequest();
            server.enqueue(new MockResponse().setResponseCode(409));
            server.enqueue(json(reactions(message, "8", "👍", obj("👍","1"))));
            assertTrue(actions.reactions.toggle(message, "👍"));
            drain(2);
            assertEquals(409, status.get());
            String path = prefix + "reactions/" + message;
            var first = JsonParser.parseString(take("PUT", path).getBody().readUtf8()).getAsJsonObject();
            take("GET", path);
            server.enqueue(json(reactions(message, "12", null, obj())));
            assertTrue(actions.reactions.toggle(message, "👍"));
            drain(1);
            var second = JsonParser.parseString(take("PUT", path).getBody().readUtf8()).getAsJsonObject();
            assertNotEquals(first.get("operationId"), second.get("operationId"));
            assertTrue(second.get("emoji").isJsonNull());
            assertEquals(new JsonPrimitive("8"), second.get("expectedRevision"));
            assertEquals(12, actions.reactions.get(message).revision);
            assertFalse(actions.reactions.refresh(lab.scope, messages.parse(message,
                    reactions(message, "9", null, obj()))));
        }
    }

    @Test public void revokeClearsProjectionAndFencesQueuedQuote() throws Exception {
        try (var messages = new LabMessages(lab, main::add, code -> fail())) {
            var actions = messages.actions;
            projection(message, null);
            actions.live(actions.row(message, null, null));
            drain(2);
            assertNotNull(actions.reactions.get(message));
            UUID sent = randomUUID();
            projection(sent, message);
            actions.live(actions.row(sent, null, null));
            Runnable queued = main.poll(4, TimeUnit.SECONDS);
            assertNotNull(queued);
            active.set(false);
            lab.close();
            queued.run();
            assertNull(actions.target(sent));
            assertNull(actions.reactions.get(message));
            assertFalse(actions.current());
        }
    }

    @Test public void mediaRejectsBadDigestAndCancelsByOperation() throws Exception {
        bind(Type.GROUP);
        LabMedia media = new LabMedia(lab);
        UUID attachment = randomUUID();
        byte[] bytes = "%PDF-1.7".getBytes();
        server.enqueue(json(obj("attachmentId", attachment)));
        server.enqueue(new MockResponse().setResponseCode(204));
        media.upload(op, "application/pdf", bytes);
        media.cancel(attachment);
        take("PUT", prefix + "uploads/" + op);
        take("DELETE", prefix + "uploads/" + op);
        media.cancel(attachment);
        assertEquals(2, server.getRequestCount());
        assertThrows(IllegalArgumentException.class, () -> media.settle(op, "x", List.of(attachment)));
        server.enqueue(json(List.of(obj("id", attachment, "mime", "application/pdf", "length", bytes.length,
                "sha", LabMedia.sha(new byte[0])))));
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/octet-stream")
                .setBody(new Buffer().write(bytes)));
        assertThrows(IllegalArgumentException.class, () -> media.download(message, attachment));
    }

    @Test public void sameOperationRetryDoesNotRestageLinkedFile() throws Exception {
        bind(Type.GROUP);
        var media = new LabMedia(lab);
        UUID attachment = randomUUID();
        byte[] pdf = "%PDF-1".getBytes();
        server.enqueue(json(obj("attachmentId", attachment)));
        assertEquals(attachment, media.upload(op, "application/pdf", pdf));
        assertEquals(attachment, media.upload(op, "application/pdf", pdf));
        assertEquals(1, server.getRequestCount());
        assertThrows(IllegalArgumentException.class,
                () -> media.upload(op, "application/pdf", "%PDF-2".getBytes()));
        server.enqueue(json(obj("messageId", message)));
        assertEquals(message, media.settle(randomUUID(), "caption", List.of(attachment)));
        assertThrows(IllegalArgumentException.class, () -> media.cancel(attachment));
        assertThrows(IllegalArgumentException.class, () -> media.upload(op, "application/pdf", pdf));
        assertEquals(2, server.getRequestCount());
    }

    @Test public void cancelFailurePreservesOperationAndNeverFallsBackToAttachment() throws Exception {
        bind(Type.GROUP);
        var media = new LabMedia(lab);
        UUID attachment = randomUUID();
        server.enqueue(json(obj("attachmentId", attachment)));
        media.upload(op, "application/pdf", "%PDF-1".getBytes());
        take("PUT", prefix + "uploads/" + op);
        for (int status : new int[]{503,404}) {
            server.enqueue(new MockResponse().setResponseCode(status));
            assertEquals(status, assertThrows(LabTransport.Failure.class,
                    () -> media.cancel(attachment)).status);
            take("DELETE", prefix + "uploads/" + op);
        }
        server.enqueue(new MockResponse().setResponseCode(204));
        media.cancel(attachment);
        take("DELETE", prefix + "uploads/" + op);
        media.cancel(attachment);
        assertEquals(4, server.getRequestCount());
    }

    @Test public void lateCancelDoesNotOutliveAdmission() throws Exception {
        bind(Type.GROUP);
        var media = new LabMedia(lab);
        UUID attachment = randomUUID();
        server.enqueue(json(obj("attachmentId", attachment)));
        media.upload(op, "application/pdf", "%PDF-1".getBytes());
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                active.set(false);
                return new MockResponse().setResponseCode(204);
            }
        });
        assertThrows(IOException.class, () -> media.cancel(attachment));
        active.set(true);
        assertThrows(IOException.class, () -> media.cancel(attachment));
        assertEquals(2, server.getRequestCount());
    }

    @Test public void lateUploadCannotRestoreRetiredMapping() throws Exception {
        bind(Type.GROUP);
        var media = new LabMedia(lab);
        UUID attachment = randomUUID();
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                active.set(false);
                return json(obj("attachmentId", attachment));
            }
        });
        assertThrows(IOException.class, () -> media.upload(op, "application/pdf", "%PDF-1".getBytes()));
        active.set(true);
        assertThrows(IOException.class, () -> media.cancel(attachment));
        assertFalse(lab.current());
        assertEquals(1, server.getRequestCount());
    }

    @Test public void servingAndLabAreDifferentLocalOrigins() {
        for (String name : List.of("localhost","10.0.2.2","127.0.0.1")) {
            for (int port : new int[]{30443,30444,30445,31443,31444,31445,33443,33444,33445})
                assertEquals(LabTransport.Environment.ISOLATED,
                        LabTransport.environment(HttpUrl.get("https://" + name + ":" + port)));
            for (int port : new int[]{32443,32444,32445,34443,34444,34445})
                assertEquals(LabTransport.Environment.SERVING,
                        LabTransport.environment(HttpUrl.get("https://" + name + ":" + port)));
        }
        for (String url : List.of("http://localhost:31444","https://localhost:31446","https://localhost:29444",
                "https://localhost.evil.invalid:31444", "https://10.0.2.2:31444/a",
                "https://user@localhost:31444","https://localhost:31444/?x=1","https://localhost:31444/#x"))
            assertEquals(LabTransport.Environment.UNSUPPORTED, LabTransport.environment(HttpUrl.get(url)));
    }

    @Test public void evidenceNeverInfersNegativeFacts() throws Exception {
        String now = "2026-01-01T00:00:00Z";
        for (String time : new String[]{null, now, "malformed"}) {
            server.enqueue(json(obj("messageId",message,"deliveredAt",time,"readAt",null)));
            assertEquals(now.equals(time) ? State.DELIVERED : State.UNKNOWN, lab.receiptState(message));
        }
        server.enqueue(json(obj("messageId",message,"deliveredAt",null,"readAt",now)));
        assertEquals(State.SEEN, lab.receiptState(message));
        server.enqueue(json(obj("messageId",randomUUID(),"deliveredAt",now,"readAt",now)));
        assertEquals(State.UNKNOWN, lab.receiptState(message));
        for (int status : new int[]{401,403,404,409,503}) {
            bind(Type.DIRECT);
            server.enqueue(new MockResponse().setResponseCode(status));
            assertEquals(State.UNKNOWN, lab.receiptState(message));
            if (status == 401 || status == 403) assertFalse(lab.current());
        }
        lab.close();
        lab = new LabTransport(server.url("/"), new OkHttpClient.Builder()
                .addInterceptor(chain -> { throw new java.net.SocketTimeoutException(); }).build(),
                new ChatAdmission(session, Type.DIRECT, room, lineage, 7), active::get);
        assertEquals(State.UNKNOWN, lab.receiptState(message));
    }

    @Test public void membershipChangeStopsBorrowedSyncAndPendingMedia() throws Exception {
        bind(Type.GROUP);
        var frames = new ArrayList<String>();
        var socket = lab.realtime(() -> {});
        socket.bindSubscribed(frames::add);
        var media = new LabMedia(lab);
        server.enqueue(json(obj("code","MEMBERSHIP_CHANGED")).setResponseCode(409));
        assertThrows(IOException.class, () -> media.metadata(message));
        assertFalse(lab.current());
        assertThrows(IllegalArgumentException.class, socket::sync);
        assertEquals(1, frames.size());
    }

    @Test public void attachmentOnlyFreezesOrderWithoutSyntheticCaption() throws Exception {
        bind(Type.GROUP);
        var media = new LabMedia(lab);
        UUID first = randomUUID(), second = randomUUID(), client = randomUUID();
        for (UUID id : List.of(first, second)) {
            server.enqueue(json(obj("attachmentId", id)));
            media.upload(randomUUID(), "application/pdf", "%PDF-1.7".getBytes());
            server.takeRequest();
        }
        var order = List.of(second, first);
        server.enqueue(new MockResponse().setResponseCode(503));
        assertThrows(IOException.class, () -> media.settle(client,null,order));
        var payload = take("POST",prefix + "media").getBody().readUtf8();
        assertEquals(obj("clientMessageId",client,"attachmentIds",order), JsonParser.parseString(payload));
        assertThrows(IllegalArgumentException.class, () -> media.settle(client,null,List.of(first,second)));
        assertThrows(IllegalArgumentException.class, () -> media.settle(client,"📎",order));
        server.enqueue(json(obj("messageId",message)));
        assertEquals(message,media.settle(client,"",order));
        assertEquals(payload,take("POST",prefix + "media").getBody().readUtf8());
        assertThrows(IllegalArgumentException.class, () -> media.cancel(first));
        assertEquals(4,server.getRequestCount());
    }

    @Test public void orderedSettlementAndVerifiedChunks() throws Exception {
        bind(Type.GROUP);
        LabMedia media = new LabMedia(lab);
        byte[] bytes = Arrays.copyOf("%PDF-1.7".getBytes(), 65538);
        UUID first = randomUUID(), second = randomUUID();
        server.enqueue(json(obj("attachmentId", first)));
        server.enqueue(json(obj("attachmentId", second)));
        assertEquals(first, media.upload(op, "application/pdf", bytes));
        var raw = take("PUT", prefix + "uploads/" + op);
        assertEquals(LabMedia.sha(bytes), raw.getHeader("X-Content-SHA256"));
        assertArrayEquals(bytes, raw.getBody().readByteArray());
        media.upload(randomUUID(), "application/pdf", bytes);
        server.takeRequest();
        assertThrows(IllegalArgumentException.class, () -> media.settle(op, "x", List.of(first, first)));
        UUID client = randomUUID();
        List<UUID> order = List.of(second, first);
        server.enqueue(new MockResponse().setResponseCode(503));
        assertThrows(IOException.class, () -> media.settle(client, "caption", order));
        assertThrows(IllegalArgumentException.class, () -> media.cancel(first));
        assertThrows(IllegalArgumentException.class, () -> media.settle(client, "changed", order));
        assertThrows(IllegalArgumentException.class, () -> media.settle(randomUUID(), "caption", order));
        server.takeRequest();
        server.enqueue(json(obj("messageId", message)));
        assertEquals(message, media.settle(client, "caption", order));
        assertEquals(obj("clientMessageId", client, "body", "caption", "attachmentIds", order),
                JsonParser.parseString(take("POST", prefix + "media").getBody().readUtf8()));
        server.enqueue(json(List.of(obj("id", first, "mime", "application/pdf", "length", bytes.length,
                "sha", LabMedia.sha(bytes)))));
        for (int offset : new int[]{0,65536}) server.enqueue(new MockResponse()
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(new Buffer().write(bytes, offset, Math.min(65536, bytes.length - offset))));
        assertArrayEquals(bytes, media.download(message, first));
        String path = prefix + "history/" + message + "/media";
        take("GET", path);
        take("GET", path + "/" + first + "?offset=0");
        take("GET", path + "/" + first + "?offset=65536");
    }

    @Test public void voiceStageSendPlayback() throws Exception {
        LabTyped typed = new LabTyped(lab);
        byte[] audio = LabTyped.wav(new byte[32000]);
        String hash = LabMedia.sha(audio);
        var detail = obj("id", message, "seq", "31", "created_at", "2026-01-01T00:00:00Z",
                "kind", "VOICE", "latitude", null, "longitude", null, "accuracy", null, "sha256", hash);
        server.enqueue(json(obj("mime","audio/wav","codec","PCM_S16LE","rate",16000,
                "samples",16000,"millis",1000,"bytes",audio.length,"sha256",hash)));
        server.enqueue(json(detail));
        server.enqueue(json(detail));
        server.enqueue(new MockResponse().setHeader("Content-Type","audio/wav").setBody(new Buffer().write(audio)));
        typed.stage(op, audio);
        assertEquals(hash, take("PUT", prefix + "voice/" + op).getHeader("X-Content-SHA256"));
        assertEquals(message, typed.sendVoice(op));
        assertEquals(0, take("POST", prefix + "typed/" + op + "/VOICE").getBodySize());
        assertArrayEquals(audio, typed.playback(message));
        take("GET", prefix + "typed/" + message);
        take("GET", prefix + "typed/" + message + "/audio");
        LabTyped.validate(LabTyped.wav(new byte[1920000]));
        assertThrows(IllegalArgumentException.class, () -> LabTyped.wav(new byte[1920002]));
        audio[24] = 1;
        assertThrows(IllegalArgumentException.class, () -> LabTyped.validate(audio));
    }

    @Test public void locationRequiresFreshConsent() throws Exception {
        LabTyped typed = new LabTyped(lab);
        assertThrows(IllegalArgumentException.class, () -> typed.sendLocation(91, 0, null, () -> true));
        assertThrows(IllegalArgumentException.class, () -> typed.sendLocation(0, 0, -1d, () -> true));
        assertThrows(IllegalArgumentException.class, () -> typed.sendLocation(0, Double.NaN, null, () -> true));
        server.enqueue(json(obj("id", message, "seq", "31", "created_at", "2026-01-01T00:00:00Z",
                "kind", "LOCATION", "latitude", 0, "longitude", 0, "accuracy", null, "sha256", null)));
        assertEquals(message, typed.sendLocation(0,0,null, () -> true));
        assertThrows(SecurityException.class, () -> typed.sendLocation(0,0,null, () -> false));
        assertEquals(1, server.getRequestCount());
        assertEquals(obj("consent",true,"point",obj("latitude",0,"longitude",0)),
                JsonParser.parseString(server.takeRequest().getBody().readUtf8()));
        for (Object lat : new Object[]{12, "12", 91}) {
            server.enqueue(json(obj("id", message, "seq", "31", "created_at", "2026-01-01T00:00:00Z",
                    "kind", "LOCATION", "latitude", lat, "longitude", -1, "accuracy", null, "sha256", null)));
            if (lat.equals(12)) assertEquals("geo:12.0,-1.0?q=12.0,-1.0", typed.mapUri(message));
            else assertThrows(IllegalArgumentException.class, () -> typed.mapUri(message));
        }
    }

    final UUID subscription = randomUUID();
    final BlockingQueue<String> sync = new LinkedBlockingQueue<>();
    final BlockingQueue<WebSocket> sockets = new LinkedBlockingQueue<>();
    void upgrade(String protocol, UUID generation) {
        server.enqueue(new MockResponse().setHeader("Sec-WebSocket-Protocol", protocol)
                .withWebSocketUpgrade(new WebSocketListener() {
                    @Override public void onOpen(WebSocket ws, Response response) {
                        sockets.add(ws);
                        ws.send(obj("type","connection.ready","authenticatedUserId",session.account(),
                                "connectionGeneration",generation).toString());
                    }
                    @Override public void onMessage(WebSocket ws, String frame) { sync.add(frame); }
                    @Override public void onFailure(WebSocket ws, Throwable t, Response response) {}
                }));
        server.enqueue(json(obj("connectionGeneration", generation, "subscriptionId", subscription))
                .setResponseCode(201));
    }

    String event(String kind, String revision, JsonObject data) {
        return obj("eventId",randomUUID(),"kind",kind,"conversationType","DIRECT","conversationId",room,
                "lineage",lineage,"visibilityRevision","7","revision",revision,"payload",data).toString();
    }

    void offsets(String read, String delivery) throws Exception {
        assertEquals(obj("type","premium.sync","conversationId",room,"lineage",lineage,
                "visibilityRevision","7","afterRead",read,"afterDelivery",delivery).toString(),
                sync.poll(4,TimeUnit.SECONDS));
    }

    @Test public void wrongProtocolNeverSubscribes() throws Exception {
        upgrade("nexa.premium.v1", randomUUID());
        var socket = lab.realtime(() -> {});
        socket.connect();
        take("GET","/realtime");
        assertNull(server.takeRequest(500, TimeUnit.MILLISECONDS));
        assertTrue(sync.isEmpty());
    }

    @Test public void onlyBoundRetirementCanCloseGroup() throws Exception {
        bind(Type.GROUP);
        UUID generation = randomUUID();
        upgrade(LabSocket.PROTOCOL, generation);
        CountDownLatch retired = new CountDownLatch(1);
        lab.onClose(retired::countDown);
        var socket = lab.realtime(() -> {});
        socket.connect();
        offsets("0","0");
        WebSocket ws = sockets.take();
        var frame = obj("type","subscription.retired","conversationId",room,
                "subscriptionId",subscription,"connectionGeneration",generation,
                "membershipPeriodId",randomUUID(),"visibilityRevision","7","code","NOT_FOUND");
        ws.send(frame.toString());
        assertFalse(retired.await(200,TimeUnit.MILLISECONDS));
        frame.addProperty("membershipPeriodId",lineage.toString());
        ws.send(frame.toString());
        assertTrue(retired.await(4,TimeUnit.SECONDS));
        assertFalse(lab.current());
    }

    @Test public void borrowedSocketNeverDialsAndDropsCallbacksAfterClose() {
        List<String> frames = new ArrayList<>();
        AtomicInteger summaries = new AtomicInteger();
        var socket = lab.realtime(summaries::incrementAndGet);
        String changed = event("SUMMARY_CHANGED", "4", obj());
        socket.replay(changed);
        assertEquals(0, summaries.get());
        socket.bindSubscribed(frames::add);
        assertEquals(1, frames.size());
        assertThrows(IllegalArgumentException.class, socket::connect);
        socket.replay(changed);
        socket.replay(changed);
        socket.replay(event("READ_ADVANCED", "4", obj("throughMessageId",message,"serverSequence","5")));
        socket.bindSubscribed(frames::add);
        assertEquals("4", JsonParser.parseString(frames.get(1)).getAsJsonObject().get("afterRead").getAsString());
        lab.close();
        socket.replay(event("SUMMARY_CHANGED", "7", obj()));
        assertEquals(1, summaries.get());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void negotiatedReplayPairAndReconnect() throws Exception {
        UUID generation = randomUUID();
        upgrade(LabSocket.PROTOCOL, generation);
        AtomicInteger summaries = new AtomicInteger();
        var socket = lab.realtime(summaries::incrementAndGet);
        socket.connect();
        assertEquals(LabSocket.PROTOCOL, take("GET","/realtime").getHeader("Sec-WebSocket-Protocol"));
        assertEquals(generation.toString(), take("POST","/realtime/subscriptions")
                .getHeader("X-Realtime-Connection"));
        offsets("0","0");
        WebSocket ws = sockets.take();
        String summary = event("SUMMARY_CHANGED","17",obj());
        ws.send(summary);
        ws.send(summary);
        for (int i = 1; i <= 8; i++) ws.send(event("DELIVERY_CONFIRMED",String.valueOf(i*3),
                obj("messageId", randomUUID(),"deliveredAt","2026-01-01T00:00:00Z")));
        offsets("0","24");
        ws.send(event("READ_ADVANCED","17",obj("throughMessageId",message,"serverSequence","55")));
        for (int i = 9; i <= 16; i++) ws.send(event("DELIVERY_CONFIRMED",String.valueOf(i*3),
                obj("messageId", randomUUID(),"deliveredAt","2026-01-01T00:00:00Z")));
        offsets("17","48");
        assertEquals(1, summaries.get());
        upgrade(LabSocket.PROTOCOL, randomUUID());
        socket.connect();
        offsets("17","48");
    }

    // TV3 2211c9f025 lab probe, projected to reaction exchanges and sender receipt only.
    private JsonObject exchanges() throws IOException {
        try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/p2-lab.json"));
             var reader = new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    @Test public void replayDirectLabReactions() throws Exception { replay(Type.DIRECT); }
    @Test public void replayGroupLabReactions() throws Exception { replay(Type.GROUP); }

    private void replay(Type type) throws Exception {
        bind(type);
        var transitions = exchanges().getAsJsonArray(type.name());
        assertEquals(7, transitions.size());
        Set<UUID> operations = new HashSet<>();
        try (var messages = new LabMessages(lab, main::add, code -> fail("Unexpected HTTP " + code))) {
            var actions = messages.actions;
            server.enqueue(json(obj("replyToMessageId", null)));
            server.enqueue(json(reactions(message, "0", null, obj())));
            actions.live(actions.row(message, null, null));
            drain(2);
            take("GET", prefix + "history/" + message + "/reply");
            String path = prefix + "reactions/" + message;
            take("GET", path);
            for (var step : transitions) {
                var request = step.getAsJsonObject().getAsJsonObject("request");
                var response = step.getAsJsonObject().getAsJsonObject("result");
                response.addProperty("messageId", message.toString());
                server.enqueue(json(response));
                var emoji = request.get("emoji");
                String mine = emoji.isJsonNull() ? null : emoji.getAsString();
                assertTrue(actions.reactions.toggle(message,
                        mine == null ? actions.reactions.get(message).mine : mine));
                drain(1);
                var actual = JsonParser.parseString(take("PUT", path).getBody().readUtf8()).getAsJsonObject();
                assertTrue(operations.add(UUID.fromString(actual.remove("operationId").getAsString())));
                assertEquals(request, actual);
                var row = actions.reactions.get(message);
                assertEquals(response.get("revision").getAsLong(), row.revision);
                assertEquals(mine, row.mine);
                assertEquals(mine == null ? Map.of() : Map.of(mine, BigInteger.ONE), row.counts);
                assertWrongScopeRejected(messages, response, type);
            }
        }
    }

    private void assertWrongScopeRejected(LabMessages messages, JsonObject response, Type type) {
        var wrong = response.deepCopy();
        wrong.addProperty("scope", type == Type.DIRECT ? "SELF_ONLY" : "DIRECT_VISIBLE");
        assertThrows(IllegalArgumentException.class, () -> messages.parse(message, wrong));
    }

    @Test public void replaySenderReceiptRequiresExactMessage() throws Exception {
        var receipt = exchanges().getAsJsonObject("receipt");
        receipt.addProperty("messageId", message.toString());
        server.enqueue(json(receipt));
        var row = lab.senderReceipt(message);
        assertNotNull(row.deliveredAt);
        assertNotNull(row.readAt);
        take("GET", prefix + "history/" + message + "/receipt");
        server.enqueue(json(receipt));
        assertThrows(IllegalArgumentException.class, () -> lab.senderReceipt(randomUUID()));
    }
}
