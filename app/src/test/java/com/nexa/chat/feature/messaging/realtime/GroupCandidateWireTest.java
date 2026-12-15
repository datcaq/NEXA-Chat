package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import java.util.UUID;
import okhttp3.HttpUrl;
import org.junit.Test;

public class GroupCandidateWireTest {
    private GroupAuthorityResolver.Reply historyError(int status, String body) throws Exception {
        var http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain ->
                new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(status).message("test").header("Cache-Control","no-store")
                        .body(okhttp3.ResponseBody.create(body,okhttp3.MediaType.get("application/json"))).build()
        ).build();
        try {
            var result = new java.util.concurrent.CompletableFuture<GroupAuthorityResolver.Reply>();
            GroupAuthorityResolver.scoped(http).execute(GroupChatWire.historyRequest(origin,group,"page",50),
                    result::complete);
            var reply = result.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(reply);
            assertNull(reply.body);
            return reply;
        } finally { http.dispatcher().executorService().shutdownNow(); }
    }

    @Test public void boundedHistoryErrorReaderKeepsOnlyExactClassifications() throws Exception {
        for (var pair : java.util.Map.of(400,"INVALID_CURSOR",409,"HISTORY_UNAVAILABLE",
                404,"NOT_FOUND",503,"AUTHORITY_UNAVAILABLE").entrySet()) {
            String raw = "{\"message\":\"private\",\"code\":\"" + pair.getValue()
                    + "\",\"details\":{\"debug\":true}}";
            assertEquals(pair.getValue(),historyError(pair.getKey(),raw).failure.name());
            assertEquals(GroupAuthorityResolver.HistoryFailure.UNKNOWN,historyError(500,raw).failure);
        }
    }

    @Test public void malformedOversizedOrAmbiguousErrorsCannotTriggerRetry() throws Exception {
        for (String raw : new String[]{"{}", "{\"code\":123}", "{\"code\":\"INVALID_CURSOR\"} false",
                "{\"code\":\"INVALID_CURSOR\",\"code\":\"INVALID_CURSOR\"}", "{code:'INVALID_CURSOR'}",
                "{\"code\":\"INVALID_CURSOR\",\"message\":\"" + "x".repeat(8192) + "\"}"}) {
            assertEquals(GroupAuthorityResolver.HistoryFailure.UNKNOWN,historyError(400,raw).failure);
        }
    }

    @Test public void scopedReaderRejectsCacheableOversizedAndMalformedBodies() throws Exception {
        for (String raw : new String[]{json.toString(), "{}", "x".repeat(16385), "[", "redirect"}) {
            var http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
                assertFalse(chain.call().isCanceled());
                return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(raw.equals("redirect") ? 302 : 200).message("fixture")
                        .header("Cache-Control", raw.equals("{}") ? "public" : "no-store")
                        .header("Location", "https://other.invalid/")
                        .body(okhttp3.ResponseBody.create(raw, okhttp3.MediaType.get("application/json"))).build();
            }).build();
            var result = new java.util.concurrent.CompletableFuture<GroupAuthorityResolver.Reply>();
            try {
                GroupAuthorityResolver.scoped(http).execute(new okhttp3.Request.Builder().url(origin).build(),
                        result::complete);
                var reply = result.get(5, java.util.concurrent.TimeUnit.SECONDS);
                if (raw.equals(json.toString())) assertEquals(json, reply.body);
                else if (raw.equals("redirect")) assertEquals(302, reply.status);
                else assertNull(reply);
            } finally {
                http.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test public void lostScopeCannotBeResurrectedByLateSubscribe() {
        var current = new java.util.concurrent.atomic.AtomicBoolean(true);
        var clears = new java.util.concurrent.atomic.AtomicInteger();
        var cycle = new GroupSubscriptionCycle(parse(), connection, current::get, clears::incrementAndGet);
        var attempt = cycle.start(origin);
        current.set(false);
        assertNull(attempt.complete(201, null));
        current.set(true);
        assertNull(cycle.start(origin));
        assertEquals(1, clears.get());
    }
    @Test public void foregroundAndReconnectRequeryWithoutGrantingMembership() {
        var ui = new java.util.ArrayDeque<Runnable>();
        var callbacks = new java.util.ArrayList<java.util.function.Consumer<GroupAuthorityResolver.Reply>>();
        var cancellations = new java.util.concurrent.atomic.AtomicInteger();
        var inspected = new java.util.ArrayList<GroupCandidateWire>();
        var owner = new com.nexa.chat.feature.groups.GroupsAccountScope(account, UUID.randomUUID(),
                () -> com.nexa.chat.feature.groups.GroupsAccountScope.Access.ACTIVE, ui::add);
        var resolver = new GroupAuthorityResolver(owner, session, origin, (request, callback) -> {
            assertEquals("GET", request.method());
            assertEquals("/api/v1/groups/" + group + "/membership-authority", request.url().encodedPath());
            assertEquals("no-store", request.header("Cache-Control"));
            callbacks.add(callback);
            return cancellations::incrementAndGet;
        }, ui::add, inspected::add);
        var host = new GroupHostAdapter(owner, group, resolver);
        var results = new java.util.ArrayList<java.util.Optional<GroupPresentation>>();
        try {
            host.open(results::add);
            callbacks.get(0).accept(new GroupAuthorityResolver.Reply(200, json));
            host.foreground(results::add);
            ui.remove().run();
            assertTrue(inspected.isEmpty());
            assertEquals(1, cancellations.get());
            callbacks.get(1).accept(new GroupAuthorityResolver.Reply(200, json));
            ui.remove().run();
            assertEquals(period, inspected.get(0).period);
            host.reconnect(results::add);
            json.addProperty("sessionId", owner.epoch().toString());
            callbacks.get(2).accept(new GroupAuthorityResolver.Reply(200, json));
            ui.remove().run();
            host.foreground(results::add);
            callbacks.get(3).accept(new GroupAuthorityResolver.Reply(404, null));
            ui.remove().run();
            assertEquals(1, inspected.size());
            assertEquals(3, results.size());
            assertTrue(results.stream().noneMatch(java.util.Optional::isPresent));
        } finally {
            host.invalidate();
            owner.close();
        }
    }

    @Test public void onlyCurrentCreatedSubscriptionCanBeRetired() {
        var snapshot = parse();
        var cleared = new java.util.concurrent.atomic.AtomicInteger();
        var cycle = new GroupSubscriptionCycle(snapshot, connection, () -> true, cleared::incrementAndGet);
        var stale = cycle.start(origin);
        var attempt = cycle.start(origin);
        assertEquals("/realtime/subscriptions", attempt.request.url().encodedPath());
        assertEquals(connection.toString(), attempt.request.header("X-Realtime-Connection"));
        assertEquals("1", attempt.request.header("X-Nexa-Retirement"));
        var event = new JsonObject();
        event.addProperty("connectionGeneration", connection.toString());
        event.addProperty("subscriptionId", key.toString());
        assertNull(stale.complete(201, event));
        var binding = attempt.complete(201, event);
        assertTrue(binding.matches(snapshot, connection, key));
        assertFalse(binding.matches(parse(), connection, key));
        var fresh = cycle.start(origin).complete(201, event);
        event.addProperty("type", "subscription.retired");
        event.addProperty("schemaVersion", 1);
        event.addProperty("code", "NOT_FOUND");
        event.addProperty("conversationId", group.toString());
        event.addProperty("membershipPeriodId", period.toString());
        event.addProperty("visibilityRevision", "2");
        assertFalse(binding.retired(event));
        assertTrue(fresh.retired(event));
        assertFalse(fresh.retired(event));
        assertNull(cycle.start(origin));
        assertEquals(1, cleared.get());
    }

    @Test public void deniedOrWrongGenerationEndsSubscriptionCycle() {
        for (int status : new int[]{201,404,200}) {
            var cleared = new java.util.concurrent.atomic.AtomicBoolean();
            var cycle = new GroupSubscriptionCycle(parse(), connection, () -> true, () -> cleared.set(true));
            var response = new JsonObject();
            response.addProperty("connectionGeneration", (status == 201 ? key : connection).toString());
            response.addProperty("subscriptionId", session.toString());
            assertNull(cycle.start(origin).complete(status, response));
            assertTrue(cleared.get());
            assertNull(cycle.start(origin));
        }
    }
    private final UUID group = UUID.randomUUID(), account = UUID.randomUUID(), session = UUID.randomUUID(),
            period = UUID.randomUUID(), key = UUID.randomUUID(), connection = UUID.randomUUID();
    private final HttpUrl origin = HttpUrl.get("https://example.invalid/");
    private final JsonObject json = new JsonObject();

    public GroupCandidateWireTest() {
        json.addProperty("conversationId", group.toString());
        json.addProperty("accountId", account.toString());
        json.addProperty("sessionId", session.toString());
        json.addProperty("membershipPeriodId", period.toString());
        json.addProperty("membershipGeneration", period.toString());
        json.addProperty("status", "ACTIVE");
        json.addProperty("role", "MEMBER");
        json.addProperty("visibilityRevision", "2");
        json.addProperty("eligibilityEpoch", "3");
        json.addProperty("firstVisibleSequence", "8");
        json.addProperty("historyAvailable", true);
    }

    private GroupCandidateWire parse() { return new GroupCandidateWire(group, account, session, json); }

    @Test public void authorityIsBoundAndHistoryIsSeparate() {
        var get = GroupCandidateWire.authority(origin, group, "fixture");
        assertEquals("/api/v1/groups/" + group + "/membership-authority", get.url().encodedPath());
        assertEquals("Bearer fixture", get.header("Authorization"));
        assertEquals(Long.valueOf(8), parse().firstVisible);
        json.add("firstVisibleSequence", JsonNull.INSTANCE);
        assertThrows(IllegalArgumentException.class, this::parse);
        json.addProperty("historyAvailable", false);
        assertEquals(GroupMembership.HistoryState.LEGACY_UNAVAILABLE, parse().history);
        for (String field : new String[]{"accountId","sessionId","conversationId","membershipGeneration"}) {
            var old = json.get(field);
            json.addProperty(field, UUID.randomUUID().toString());
            assertThrows(IllegalArgumentException.class, this::parse);
            json.add(field, old);
        }
        json.addProperty("visibilityRevision", "02");
        assertThrows(IllegalArgumentException.class, this::parse);
    }

    @Test public void exactSendShapesAndPersistedReceipt() throws Exception {
        var dto = parse();
        var buffer = new okio.Buffer();
        dto.rest(origin, key, "hi").body().writeTo(buffer);
        var rest = JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
        assertEquals("TEXT", rest.remove("messageType").getAsString());
        var frame = dto.v2(key, "hi", connection, session);
        assertEquals(2, frame.get("schemaVersion").getAsInt());
        assertEquals(rest, frame.get("payload"));
        assertEquals(period.toString(), rest.get("membershipPeriodId").getAsString());
        var ack = new JsonObject();
        ack.addProperty("persisted", true);
        ack.addProperty("messageId", session.toString());
        ack.addProperty("clientMessageId", key.toString());
        ack.addProperty("serverSequence", "9");
        assertEquals(session, dto.receipt(key, ack).messageId);
        ack.addProperty("persisted", false);
        assertThrows(IllegalArgumentException.class, () -> dto.receipt(key, ack));
    }

    @Test public void oldRetirementCannotClearRejoinedBinding() {
        var dto = parse();
        var event = dto.v2(key, "hi", connection, session);
        event.remove("payload");
        event.addProperty("schemaVersion", 1);
        event.addProperty("type", "subscription.retired");
        event.addProperty("code", "NOT_FOUND");
        event.addProperty("membershipPeriodId", period.toString());
        event.addProperty("visibilityRevision", "2");
        assertTrue(dto.retired(event, connection, session));
        var direct = event.deepCopy();
        direct.remove("membershipPeriodId");
        direct.remove("visibilityRevision");
        assertFalse(dto.retired(direct, connection, session));
        assertFalse(dto.retired(event, key, session));
        event.addProperty("visibilityRevision", "1");
        assertFalse(dto.retired(event, connection, session));
        event.addProperty("visibilityRevision", "2");
        event.addProperty("membershipPeriodId", key.toString());
        assertFalse(dto.retired(event, connection, session));
    }
}
