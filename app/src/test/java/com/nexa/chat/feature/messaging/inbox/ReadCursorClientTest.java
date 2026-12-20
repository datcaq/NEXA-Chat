package com.nexa.chat.feature.messaging.inbox;

import static org.junit.Assert.*;
import static com.nexa.chat.feature.messaging.inbox.PremiumInboxWireTest.*;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Summary;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okio.Buffer;
import org.junit.Test;

public class ReadCursorClientTest {
    private final Scope expected = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private Scope active = expected;
    private final UUID first = UUID.randomUUID(), last = UUID.randomUUID();
    private final BlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final BlockingQueue<Request> requests = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private final OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
        requests.add(chain.request());
        String next = replies.remove();
        int code = next.startsWith("HTTP") ? Integer.parseInt(next.substring(4)) : 200;
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(ResponseBody.create(next, null)).build();
    }).build();

    static Summary row(boolean group) throws Exception {
        String json = ROW.replace("\"readThrough\":null", "\"readThrough\":\"1\"");
        if (group) json = json.replace("DIRECT", "GROUP").replace("directAuthorityId", "tmp")
                .replace("membershipPeriod", "directAuthorityId").replace("tmp", "membershipPeriod");
        return PremiumInboxWire.page(page(json)).rows.get(0);
    }

    static PremiumInboxWire.Capabilities caps(boolean read, boolean receipt) throws Exception {
        return PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":"
                + read + ",\"read-receipt.v1\":" + receipt + "}}");
    }

    private ReadCursorClient client(Summary row, boolean enabled) throws Exception {
        var client = new ReadCursorClient(http, HttpUrl.get("https://example.invalid"), expected,
                () -> active, row, caps(enabled, false), main::add);
        client.history(row.conversationId(), row.directAuthorityId() == null
                ? row.membershipPeriod() : row.directAuthorityId(), row.membershipPeriod() == null ? null : "2",
                Map.of(2L, first, 9L, last));
        return client;
    }

    @Test public void refreshedGroupNeedsFreshVisibilityAndFullContiguousHistory() throws Exception {
        var group = row(true);
        var next = UUID.randomUUID();
        try (var cursor = client(group,true)) {
            cursor.visible(next); // LIVE cannot authorize a read.
            cursor.refreshGroupHistory(group.conversationId(),group.membershipPeriod(),"2",
                    Map.of(2L,first,9L,last,12L,next));
            cursor.visible(last);
            assertTrue(requests.isEmpty());
            replies.add(reply(last,9));
            cursor.visible(first);
            finish();
            assertEquals(1,requests.size());
            assertTrue(main.isEmpty());
            replies.add(reply(next,12));
            cursor.visible(next);
            finish();
            assertEquals(2,requests.size());
            assertTrue(cursor.active());
        }
    }

    @Test public void pausedPickerRequiresFreshGroupHistoryAndOriginalMembership() throws Exception {
        var group = row(true);
        try (var cursor = client(group,true)) {
            cursor.visible(last);
            cursor.pauseWindow(cursor::releaseGroupTransport);
            assertTrue(cursor.matchesGroup(group.conversationId(), group.membershipPeriod(),"2"));
            assertFalse(cursor.matchesGroup(group.conversationId(), UUID.randomUUID(),"2"));
            assertFalse(cursor.matchesGroup(group.conversationId(), group.membershipPeriod(),"3"));
            cursor.visible(first);
            assertTrue(requests.isEmpty());
            cursor.history(group.conversationId(),group.membershipPeriod(),"2",Map.of(2L,first,9L,last));
            replies.add(reply(first,2));
            cursor.visible(first);
            finish();
            assertEquals(1,requests.size());
            cursor.releaseGroupTransport();
            assertFalse(cursor.active());
        }
    }

    @Test public void pausedPickerDoesNotSurviveSessionReplacement() throws Exception {
        var group = row(true);
        try (var cursor = client(group,true)) {
            cursor.pauseWindow(cursor::releaseGroupTransport);
            active = new Scope(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
            assertFalse(cursor.matchesGroup(group.conversationId(),group.membershipPeriod(),"2"));
            assertFalse(cursor.active());
        }
    }

    @Test public void refreshedGroupRejectsMissingRewrittenOrForeignPrefix() throws Exception {
        var group = row(true);
        for (var snapshot : List.of(Map.of(9L,last), Map.of(2L,last,9L,first),
                Map.of(2L,first,9L,last,11L,last), Map.of(2L,first,7L,UUID.randomUUID(),9L,last))) {
            var cursor = client(group,true);
            cursor.refreshGroupHistory(group.conversationId(), group.membershipPeriod(),"2",snapshot);
            assertFalse(cursor.active());
        }
        var cursor = client(group,true);
        cursor.refreshGroupHistory(group.conversationId(), UUID.randomUUID(),"2",Map.of(2L,first,9L,last));
        assertFalse(cursor.active());
        assertTrue(requests.isEmpty());
    }

    @Test public void changedLineageAfterFirstHistoryRetiresObservations() throws Exception {
        for (boolean group : new boolean[]{false,true}) {
            Summary summary = row(group);
            var cursor = client(summary,true);
            cursor.visible(last);
            cursor.history(summary.conversationId(),UUID.randomUUID(),group ? "2" : null,Map.of());
            cursor.visible(first);
            assertFalse(cursor.active());
            assertTrue(requests.isEmpty());
        }
    }

    private String reply(UUID id, int seq) {
        return "{\"throughMessageId\":\"" + id + "\",\"serverSequence\":\"" + seq
                + "\",\"visibilityRevision\":\"2\",\"revision\":\"7\"}";
    }

    private void finish() throws Exception {
        var action = main.poll(5, TimeUnit.SECONDS);
        assertNotNull(action);
        action.run();
    }

    @Test public void hostAdmissionRequiresCapabilitiesAndLiveVerifiedSession() throws Exception {
        assertNull(client(row(false), false).admission());
        var direct = client(row(false), true);
        assertEquals(row(false).directAuthorityId(), direct.admission().lineage);
        var group = client(row(true), true);
        assertEquals(row(true).membershipPeriod(), group.admission().lineage);
        assertEquals(2L, group.admission().visibility);
        assertSame(group.admission(), group.currentAdmission());
        active = new Scope(expected.account(), UUID.randomUUID(), UUID.randomUUID());
        assertNull(direct.admission());
        assertNull(group.admission());
        assertNull(group.currentAdmission());
    }

    @Test public void directAndGroupOnlyContiguousObservedHistory() throws Exception {
        for (boolean group : List.of(false, true)) {
            var row = row(group);
            try (var cursor = client(row, true)) {
                replies.add(reply(last, 9));
                cursor.visible(UUID.randomUUID());
                cursor.visible(last);
                cursor.visible(last);
                assertTrue(requests.isEmpty());
                cursor.visible(first);
                finish();
                var request = requests.remove();
                assertEquals("PUT", request.method());
                assertEquals("/api/v1/" + (group ? "groups/" : "conversations/")
                        + row.conversationId() + "/read-cursor", request.url().encodedPath());
                assertNull(request.url().query());
                assertEquals(group ? null : row.directAuthorityId().toString(), request.header("X-Direct-Authority"));
                var buffer = new Buffer();
                request.body().writeTo(buffer);
                var json = JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
                assertEquals(group ? 4 : 3, json.size());
                if (group) assertEquals(row.membershipPeriod().toString(), json.get("membershipPeriodId").getAsString());
                assertEquals("2", json.get("visibilityRevision").getAsString());
                assertEquals(last.toString(), json.get("throughMessageId").getAsString());
                assertEquals("[\"" + first + "\",\"" + last + "\"]", json.get("observedMessageIds").toString());
                assertTrue(cursor.active());
            }
        }
    }

    @Test public void servingPutCommitIsDiscardedOnSessionChangeBeforeDispatch() throws Exception {
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            server.start();
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                var request = chain.request();
                return chain.proceed(request.newBuilder().url(server.url(request.url().encodedPath())).build());
            }).build();
            for (boolean group : List.of(false,true)) {
                for (boolean retired : List.of(false,true)) {
                    active = expected;
                    Summary row = row(group);
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(reply(first,2)));
                    try (var cursor = new ReadCursorClient(client,HttpUrl.get("https://example.invalid"),
                            expected,() -> active,row,caps(true,false),main::add)) {
                        List<Boolean> commits = new ArrayList<>();
                        cursor.onCommitted(() -> commits.add(true));
                        cursor.history(row.conversationId(),group ? row.membershipPeriod() : row.directAuthorityId(),
                                group ? "2" : null,Map.of(2L,first,9L,last));
                        cursor.visible(first);
                        var sent = server.takeRequest(5,TimeUnit.SECONDS);
                        assertNotNull(sent);
                        assertEquals("PUT",sent.getMethod());
                        assertEquals("/api/v1/" + (group ? "groups/" : "conversations/")
                                + row.conversationId() + "/read-cursor",sent.getPath());
                        assertEquals(group ? null : row.directAuthorityId().toString(),sent.getHeader("X-Direct-Authority"));
                        var body = JsonParser.parseString(sent.getBody().readUtf8()).getAsJsonObject();
                        assertEquals(1,body.getAsJsonArray("observedMessageIds").size());
                        if (group) assertEquals(row.membershipPeriod().toString(),body.get("membershipPeriodId").getAsString());
                        if (retired) active = new Scope(expected.account(),UUID.randomUUID(),UUID.randomUUID());
                        finish();
                        assertEquals(retired ? 0 : 1,commits.size());
                    }
                }
            }
        }
    }

    @Test public void unknownRequiresFirstObservedPrefix() throws Exception {
        var cursor = client(PremiumInboxWire.page(page(ROW)).rows.get(0), true);
        assertTrue(cursor.active());
        cursor.visible(last);
        assertTrue(requests.isEmpty());
        replies.add(reply(last, 9));
        cursor.visible(first);
        finish();
        assertEquals(1, requests.size());
        cursor.close();
    }

    @Test public void disabledAndWrongAuthorityNeverDispatch() throws Exception {
        var disabled = client(row(false), false);
        disabled.visible(first);
        assertFalse(disabled.active());
        var group = row(true);
        var revoked = new ReadCursorClient(http, HttpUrl.get("https://example.invalid"), expected,
                () -> active, group, caps(true, true), main::add);
        revoked.history(group.conversationId(), UUID.randomUUID(), "2", Map.of(2L, first));
        revoked.visible(first);
        assertFalse(revoked.active());
        assertTrue(requests.isEmpty());
    }

    @Test public void apiErrorsAndMalformedCommitRequireFreshScope() throws Exception {
        for (String error : List.of("HTTP400","HTTP401","HTTP404","HTTP409","HTTP503","{}",
                reply(last, 2), reply(first, 2).replace("Revision\":\"2", "Revision\":\"3"))) {
            var cursor = client(row(false), true);
            var failures = new ArrayList<ReadCursorClient.Failure>();
            cursor.onInvalidated(failures::add);
            replies.add(error);
            cursor.visible(first);
            cursor.visible(last);
            finish();
            assertFalse(cursor.active());
            var expectedFailure = Map.of("HTTP401", ReadCursorClient.Failure.SESSION,
                    "HTTP404", ReadCursorClient.Failure.DENIED, "HTTP409", ReadCursorClient.Failure.CHANGED,
                    "HTTP503", ReadCursorClient.Failure.UNAVAILABLE);
            assertEquals(List.of(expectedFailure.getOrDefault(error, ReadCursorClient.Failure.INVALID)), failures);
            assertEquals(1, requests.size());
            requests.clear();
        }
    }

    @Test public void queuedCommitCannotCrossRevokeReconnectOrSidChange() throws Exception {
        for (int i = 0; i < 3; i++) {
            active = expected;
            var cursor = client(row(false), true);
            replies.add(reply(first, 2));
            cursor.visible(first);
            cursor.visible(last);
            var action = main.poll(5, TimeUnit.SECONDS);
            assertNotNull(action);
            if (i == 0) cursor.close();
            else if (i == 1) active = new Scope(expected.account(), expected.epoch(), UUID.randomUUID());
            else active = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            action.run();
            assertFalse(cursor.active());
            assertEquals(1, requests.size());
            requests.clear();
        }
    }

    @Test public void prefixSplitsAtServerLimitAndStartsAfterKnownThreshold() throws Exception {
        var row = row(false);
        var cursor = new ReadCursorClient(http, HttpUrl.get("https://example.invalid"), expected,
                () -> active, row, caps(true, false), main::add);
        var items = new TreeMap<Long, UUID>();
        for (long i = 1; i <= 258; i++) items.put(i, UUID.randomUUID());
        cursor.history(row.conversationId(), row.directAuthorityId(), null, items);
        replies.add(reply(items.get(257L), 257));
        replies.add(reply(items.get(258L), 258));
        for (var message : items.descendingMap().values()) cursor.visible(message);
        finish();
        finish();
        for (int expectedSize : List.of(256, 1)) {
            var buffer = new Buffer();
            requests.remove().body().writeTo(buffer);
            var body = JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
            assertEquals(expectedSize, body.getAsJsonArray("observedMessageIds").size());
        }
        cursor.close();
    }

    @Test public void splitOnlyAfterCommit() throws Exception {
        replies.add(reply(first, 2));
        replies.add(reply(last, 9));
        var cursor = client(row(false), true);
        cursor.visible(first);
        cursor.visible(last);
        finish();
        finish();
        assertEquals(2, requests.size());
        assertTrue(cursor.active());
        cursor.close();
    }
}
