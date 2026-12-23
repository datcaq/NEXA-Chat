package com.nexa.chat.feature.groups.data;

import static org.junit.Assert.*;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.UUID;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;

public class GroupSocketBindingTest {
    private final UUID actor = UUID.randomUUID(), group = UUID.randomUUID(),
            period = UUID.randomUUID(), generation = UUID.randomUUID(), sub = UUID.randomUUID();
    private final GroupsAccountScope scope = new GroupsAccountScope(actor, UUID.randomUUID(),
            () -> GroupsAccountScope.Access.ACTIVE, Runnable::run);
    private final MockWebServer server = new MockWebServer();
    private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    private final OkHttpClient http = new OkHttpClient();
    private GroupSocketBinding binding;
    private WebSocket socket;

    @Before public void open() throws Exception {
        server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
            @Override public void onMessage(WebSocket ws, String text) { frames.add(text); }
        }));
        server.start();
        socket = http.newWebSocket(new Request.Builder().url(server.url("/socket")).build(),
                new WebSocketListener() {});
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        binding = new GroupSocketBinding(scope, http, server.url("/"), group, generation, socket);
    }

    @After public void stop() throws Exception {
        binding.close();
        socket.cancel();
        scope.close();
        http.connectionPool().evictAll();
        server.shutdown();
    }

    private void facts(UUID value) {
        server.enqueue(new MockResponse().setBody(String.format(
                "{\"accountId\":\"%s\",\"conversationId\":\"%s\",\"membershipPeriodId\":\"%s\","
                + "\"eligibilityEpoch\":\"1\",\"visibilityRevision\":\"2\",\"firstVisibleSequence\":\"5\"}",
                actor, group, value)));
    }

    private void reply(UUID connection) {
        server.enqueue(new MockResponse().setResponseCode(201).setBody(String.format(
                "{\"subscriptionId\":\"%s\",\"connectionGeneration\":\"%s\"}", sub, connection)));
    }

    private void admit() {
        facts(period);
        reply(generation);
        facts(period);
        assertTrue(binding.subscribe());
    }

    @Test public void resolvesBeforeSubscribeAndBeforeActualSocketWrite() throws Exception {
        admit();
        assertTrue(binding.accepts(generation, sub));
        assertFalse(binding.accepts(generation, UUID.randomUUID()));
        assertFalse(binding.accepts(UUID.randomUUID(), sub));
        facts(period);
        UUID op = UUID.randomUUID();
        assertTrue(binding.send(op, "hello"));
        String route = "/api/v1/groups/" + group + "/membership-authority";
        assertEquals(route, server.takeRequest().getPath());
        RecordedRequest request = server.takeRequest();
        assertEquals("/realtime/subscriptions", request.getPath());
        assertEquals(generation.toString(), request.getHeader("X-Realtime-Connection"));
        assertEquals(route, server.takeRequest().getPath());
        assertEquals(route, server.takeRequest().getPath());
        var frame = JsonParser.parseString(frames.poll(5, TimeUnit.SECONDS)).getAsJsonObject();
        assertEquals(2, frame.get("schemaVersion").getAsInt());
        assertEquals(group.toString(), frame.get("conversationId").getAsString());
        assertEquals(sub.toString(), frame.get("subscriptionId").getAsString());
        assertEquals(generation.toString(), frame.get("connectionGeneration").getAsString());
        var payload = frame.getAsJsonObject("payload");
        assertEquals(period.toString(), payload.get("membershipPeriodId").getAsString());
        assertEquals(op.toString(), payload.get("clientMessageId").getAsString());
    }

    @Test public void rejoinDuringSubscribe() {
        facts(period);
        reply(generation);
        facts(UUID.randomUUID());
        assertFalse(binding.subscribe());
        assertFalse(binding.accepts(generation, sub));
    }

    @Test public void staleGeneration() {
        facts(period);
        reply(UUID.randomUUID());
        assertFalse(binding.subscribe());
    }

    @Test public void rejoinBeforeSend() {
        admit();
        facts(UUID.randomUUID());
        assertFalse(binding.send(UUID.randomUUID(), "old"));
        assertFalse(binding.accepts(generation, sub));
    }

    @Test public void closeDuringRefresh() throws Exception {
        admit();
        for (int i = 0; i < 3; i++) assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        var send = CompletableFuture.supplyAsync(() -> binding.send(UUID.randomUUID(), "old"));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        binding.close();
        facts(period);
        assertFalse(send.get(5, TimeUnit.SECONDS));
        assertFalse(binding.subscribe());
    }

    @Test public void logout() {
        admit();
        scope.close();
        assertFalse(binding.accepts(generation, sub));
        assertFalse(binding.send(UUID.randomUUID(), "old"));
    }

    private void denied(int status) {
        admit();
        server.enqueue(new MockResponse().setResponseCode(status));
        assertFalse(binding.send(UUID.randomUUID(), "old"));
        assertFalse(binding.accepts(generation, sub));
        assertFalse(binding.subscribe());
    }

    @Test public void removed() { denied(404); }
    @Test public void expired() { denied(401); }
    @Test public void forbidden() { denied(403); }
    @Test public void unavailable() { denied(503); }
}
