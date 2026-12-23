package com.nexa.chat.feature.messaging.inbox;

import static com.nexa.chat.feature.messaging.inbox.PremiumInboxRestController.Event.*;
import static com.nexa.chat.feature.messaging.inbox.PremiumInboxWireTest.*;
import static org.junit.Assert.*;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Filter;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.v4.MessagingContractAdapter;
import com.nexa.chat.feature.messaging.v4.WorkClassification;
import com.nexa.chat.feature.messaging.v4.WorkSyncAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.After;
import org.junit.Test;

public class PremiumInboxRestControllerTest {
    private static final String YES = "{\"capabilities\":{\"inbox.v1\":true}}";
    private static final String CURSOR = "a".repeat(102);
    private static final String GROUP = ROW.replace("DIRECT", "GROUP")
            .replace("directAuthorityId", "temp").replace("membershipPeriod", "directAuthorityId")
            .replace("temp", "membershipPeriod").replace("000001\"", "000009\"");
    private static String more(String row) {
        return page(row).replace("\"nextCursor\":null", "\"nextCursor\":\"" + CURSOR + "\"");
    }

    private final Scope expected = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private volatile Scope active = expected;
    private final LinkedBlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private final List<HttpUrl> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<PremiumInboxRestController.Event> events = new ArrayList<>();
    private final List<okhttp3.Request> puts = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
        requests.add(chain.request().url());
        if ("PUT".equals(chain.request().method())) puts.add(chain.request());
        String body = replies.remove();
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(body.startsWith("HTTP") ? Integer.parseInt(body.substring(4, 7)) : 200)
                .message("fixture").body(ResponseBody.create(body.startsWith("HTTP") ? body.substring(7) : body, null)).build();
    }).build();
    private final PremiumInboxRestController controller = new PremiumInboxRestController(
            client, HttpUrl.get("https://example.invalid"), expected, () -> active, events::add, ui::add);

    @Test public void expiredContinuationRestartsOnceAndDropsPreviousAuthority() throws Exception {
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            server.start();
            String caps = "{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true,\"read-receipt.v1\":false}}";
            var testClient = new OkHttpClient.Builder().addInterceptor(chain -> {
                var u = chain.request().url();
                return chain.proceed(chain.request().newBuilder().url(server.url(u.encodedPath() + (u.encodedQuery() == null ? "" : "?"+u.encodedQuery()))).build());
            }).build();
            try (var rest = new PremiumInboxRestController(testClient,HttpUrl.get("https://example.invalid"),
                    expected,() -> active,events::add,ui::add)) {
                for (boolean repeat : new boolean[]{false,true}) {
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(caps));
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(more(ROW)));
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setResponseCode(409)
                            .setBody("{\"code\":\"CURSOR_EXPIRED\"}"));
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(caps));
                    server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(repeat ? more(ROW)
                            : page(GROUP.replace("\"unreadCount\":null","\"unreadCount\":0"))));
                    if (repeat) server.enqueue(new okhttp3.mockwebserver.MockResponse().setResponseCode(409)
                            .setBody("{\"code\":\"MEMBERSHIP_CHANGED\"}"));
                    rest.refresh(Filter.ALL);
                    next().run();
                    next().run();
                    assertEquals(repeat ? FAILED : READY,events.get(events.size()-1));
                    assertEquals(!repeat,rest.projection().valid());
                    if (!repeat) {
                        var rows = rest.projection().rows(Filter.ALL);
                        assertEquals(1,rows.size());
                        assertEquals(PremiumInboxState.Type.GROUP,rows.get(0).type());
                        assertEquals(Integer.valueOf(0),rows.get(0).unreadCount());
                    }
                    for (String path : List.of("capabilities","inbox","inbox","capabilities","inbox"))
                        assertEquals("/api/v1/"+path,server.takeRequest().getRequestUrl().encodedPath());
                    if (repeat) assertEquals(CURSOR,server.takeRequest().getRequestUrl().queryParameter("cursor"));
                }
            }
        }
    }

    @Test public void negotiatedSenderIsReplacedEvenForSameMessage() throws Exception {
        String caps = YES.replace("true", "true,\"group-inbox-sender.v1\":true");
        for (String name : new String[]{"Minh", "An", null}) {
            String row = name == null ? GROUP : GROUP.replace("\"senderDisplayName\":null",
                    "\"senderDisplayName\":\"" + name + "\"");
            load(Filter.GROUP, READY, caps, page(row));
            assertEquals(name, controller.projection().rows(Filter.ALL).get(0)
                    .lastVisibleMessage().senderDisplayName());
        }
    }

    @After public void clean() { controller.close(); }

    private Runnable next() throws Exception {
        Runnable task = ui.poll(5, TimeUnit.SECONDS);
        assertNotNull(task);
        return task;
    }

    private void load(Filter filter, PremiumInboxRestController.Event result, String... responses)
            throws Exception {
        replies.addAll(List.of(responses));
        controller.refresh(filter);
        assertEquals(INVALIDATED, events.get(events.size() - 1));
        assertFalse(controller.projection().valid());
        next().run();
        assertEquals(LOADING, events.get(events.size() - 1));
        Runnable completion = next();
        assertFalse(controller.projection().valid());
        completion.run();
        assertEquals(result, events.get(events.size() - 1));
        assertTrue(replies.isEmpty());
    }

    @Test public void discoveryBeforeEachLoadAndLegacyWithoutCapability() throws Exception {
        for (String body : List.of("HTTP404", "{}", YES.replace("true", "false"))) {
            load(Filter.ALL, UNSUPPORTED, body);
        }
        assertEquals(3, requests.size());
        for (HttpUrl request : requests) assertEquals("/api/v1/capabilities", request.encodedPath());
        load(Filter.ALL, UNSUPPORTED, YES, "HTTP501");
        load(Filter.ALL, FAILED, YES, "HTTP404");
    }

    @Test public void unreadRequiresFreshCapabilityAndKnownPositiveCount() throws Exception {
        String enabled = "{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true}}";
        String unread = ROW.replace("Count\":null", "Count\":4");
        load(Filter.UNREAD, READY, enabled, page(unread));
        assertTrue(controller.supportsUnread());
        assertEquals("UNREAD", requests.get(1).queryParameter("filter"));
        assertEquals(1, controller.projection().rows(Filter.UNREAD).size());
        load(Filter.UNREAD, READY, YES, page(ROW));
        assertFalse(controller.supportsUnread());
        assertEquals("ALL", requests.get(3).queryParameter("filter"));
        assertNull(controller.reader(controller.projection().rows(Filter.ALL).get(0)));
        load(Filter.UNREAD, FAILED, enabled, page(ROW));
        load(Filter.ALL, FAILED, YES, page(unread));
    }

    @Test public void bothFiltersPublishOnlyCompleteSnapshotsAndRetireOldAuthority() throws Exception {
        load(Filter.ALL, READY, YES, more(ROW), page(GROUP));
        var state = controller.projection();
        assertEquals(2, state.rows(Filter.ALL).size());
        var prior = state.rows(Filter.GROUP).get(0);
        assertTrue(state.owns(expected, prior));
        assertEquals("/api/v1/inbox", requests.get(1).encodedPath());
        assertEquals("ALL", requests.get(1).queryParameter("filter"));
        assertEquals(CURSOR, requests.get(2).queryParameter("cursor"));
        load(Filter.GROUP, READY, YES, more(GROUP), page(GROUP.replace("000009\"", "000008\"")));
        assertEquals("GROUP", requests.get(4).queryParameter("filter"));
        assertEquals("GROUP", requests.get(5).queryParameter("filter"));
        assertEquals(2, state.rows(Filter.GROUP).size());
        assertFalse(state.owns(expected, prior));
        controller.invalidate();
        assertTrue(state.rows(Filter.ALL).isEmpty());
    }

    @Test public void partitionsRequireDiscoveryAndCarryTheSameFlagAcrossPages() throws Exception {
        replies.add(YES);
        controller.refresh(Filter.ALL,true);
        next().run();
        next().run();
        assertEquals(UNSUPPORTED,events.get(events.size()-1));
        assertEquals(1,requests.size());
        String enabled = "{\"capabilities\":{\"inbox.v1\":true,\"chat-archive.v1\":true}}";
        for (boolean archived : new boolean[]{false,true}) {
            int start = requests.size();
            replies.addAll(List.of(enabled,more(ROW),page(GROUP)));
            controller.refresh(Filter.ALL,archived);
            next().run();
            next().run();
            assertEquals(READY,events.get(events.size()-1));
            assertNull(requests.get(start+1).queryParameter("cursor"));
            assertEquals(CURSOR,requests.get(start+2).queryParameter("cursor"));
            for (int page=1;page<=2;page++)
                assertEquals(Boolean.toString(archived),requests.get(start+page).queryParameter("archived"));
        }
    }

    @Test public void rejectsPartialMixedAndCyclicThenRecovers() throws Exception {
        for (String bad : List.of("HTTP503", more(GROUP), page(ROW),
                page(GROUP).replace("144740", "244740"))) {
            load(Filter.ALL, FAILED, YES, more(ROW), bad);
            assertFalse(controller.projection().valid());
        }
        load(Filter.GROUP, FAILED, YES, page(ROW));
        load(Filter.ALL, READY, YES, page(ROW));
        assertTrue(controller.projection().valid());
    }

    @Test public void queuedResultsCannotCrossRefreshSessionOrDisposal() throws Exception {
        for (int i = 0; i < 3; i++) {
            replies.addAll(List.of(YES, page(ROW)));
            controller.refresh();
            next().run();
            Runnable late = next();
            if (i == 0) load(Filter.ALL, READY, YES, page(GROUP));
            if (i == 1) active = new Scope(expected.account(), expected.epoch(), UUID.randomUUID());
            if (i == 2) controller.close();
            int count = events.size();
            late.run();
            assertEquals(count, events.size());
            assertEquals(i == 0 ? 1 : 0, controller.projection().rows(Filter.GROUP).size());
            assertEquals(i == 0, controller.projection().valid());
            active = expected;
        }
    }

    private static final String P1 = "{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true,"
            + "\"chat-archive.v1\":true,\"work-classification.v1\":true}}";
    private static final String ID = "00000000-0000-4000-8000-000000000001";
    private static final String ARCHIVE = "/api/v1/users/me/archive";
    private static final String WORK = "/api/v1/users/me/work-classification";

    private String prefs(long rev, boolean member) {
        return "{\"revision\":" + rev + ",\"conversations\":[" + (member ? "\"" + ID + "\"" : "") + "]}";
    }

    private String ack(String field, boolean value, long revision) {
        return "{\"conversationId\":\"" + ID + "\",\"revision\":" + revision + ",\"" + field + "\":" + value + "}";
    }

    private void reconciled() throws Exception {
        next().run(); // Mutation completion invalidates the previous combined projection.
        assertFalse(controller.projection().valid());
        next().run();
        assertEquals(LOADING, events.get(events.size() - 1));
        next().run();
        assertEquals(READY, events.get(events.size() - 1));
        assertTrue(replies.isEmpty());
    }

    private UUID assertPut(int index, String path, String flag, boolean value, long expectedRevision, UUID lineage)
            throws Exception {
        var req = puts.get(index);
        assertEquals(path + "/" + ID, req.url().encodedPath());
        assertNull(req.url().query());
        var buffer = new okio.Buffer();
        req.body().writeTo(buffer);
        var body = com.google.gson.JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
        assertEquals(4, body.size());
        assertEquals(lineage.toString(), body.get("authorityId").getAsString());
        assertEquals(expectedRevision, body.get("expectedRevision").getAsLong());
        assertEquals(value, body.get(flag).getAsBoolean());
        return UUID.fromString(body.get("operationId").getAsString());
    }

    @Test public void preferencesGatedIndependentlyAndUnknownConversationFailsClosed() throws Exception {
        load(Filter.ALL, READY, YES, page(ROW));
        assertFalse(controller.supportsArchive());
        assertFalse(controller.enabled(expected));
        assertEquals(2, requests.size());
        load(Filter.GROUP, READY, P1.replace("\"chat-archive.v1\":true", "\"chat-archive.v1\":false"),
                page(ROW), prefs(3, true));
        assertFalse(controller.supportsArchive());
        assertTrue(controller.enabled(expected));
        assertEquals(WORK, requests.get(4).encodedPath());
        assertEquals("ALL", requests.get(3).queryParameter("filter"));
        var onlyArchive = P1.replace("\"work-classification.v1\":true", "\"work-classification.v1\":false");
        load(Filter.UNREAD, READY, onlyArchive, page(ROW), prefs(4, false));
        assertTrue(controller.supportsArchive());
        assertFalse(controller.enabled(expected));
        assertEquals(ARCHIVE, requests.get(7).encodedPath());
        load(Filter.ALL, FAILED, onlyArchive, page(GROUP), prefs(5, true));
        assertFalse(controller.projection().valid());
        load(Filter.ALL, FAILED, onlyArchive, page(ROW), "HTTP405");
        assertFalse(controller.supportsArchive());
        assertTrue(puts.isEmpty());
    }

    @Test public void serverConfirmedArchiveAndWorkUseIndependentInt64RevisionsAndCurrentAuthority() throws Exception {
        long archiveRev = 9007199254740993L;
        String rowJson = ROW.replace("Count\":null", "Count\":6");
        load(Filter.ALL, READY, P1, page(rowJson), prefs(archiveRev, false), prefs(4, true));
        var state = controller.projection();
        try (var adapter = new MessagingContractAdapter(expected, () -> active, controller);
             var work = new WorkClassification(expected, () -> active);
             var sync = new WorkSyncAdapter(expected, () -> active, work, controller, () -> {})) {
            var repo = adapter.repository();
            assertTrue(adapter.connect());
            sync.bind(state);
            var row = state.rows(Filter.ALL).get(0);
            assertTrue(work.contains(state, row));
            assertEquals(Long.valueOf(6), repo.unread(state, false));
            replies.addAll(List.of(ack("archived", true, archiveRev + 1), P1, page(rowJson),
                    prefs(archiveRev + 1, true), prefs(4, true)));
            assertTrue(repo.archive(state, row, true));
            assertEquals(Long.valueOf(6), repo.unread(state, false));
            reconciled();
            assertPut(0, ARCHIVE, "archived", true, archiveRev, row.directAuthorityId());
            assertTrue(adapter.connect());
            sync.invalidate();
            sync.bind(state);
            row = state.rows(Filter.ALL).get(0);
            assertTrue(work.contains(state, row));
            assertEquals(Long.valueOf(0), repo.unread(state, false));
            assertEquals(Long.valueOf(6), repo.unread(state, true));
            replies.addAll(List.of(ack("work", false, 5), P1, page(rowJson), prefs(archiveRev + 1, true), prefs(5, false)));
            assertTrue(sync.set(row, false));
            assertTrue(work.contains(state, row));
            reconciled();
            assertPut(1, WORK, "work", false, 4, row.directAuthorityId());
            assertTrue(adapter.connect());
            sync.invalidate();
            sync.bind(state);
            row = state.rows(Filter.ALL).get(0);
            assertFalse(work.contains(state, row));
            assertEquals(Long.valueOf(6), repo.unread(state, true));
            replies.addAll(List.of(ack("archived", false, archiveRev + 2), P1, page(rowJson),
                    prefs(archiveRev + 2, false), prefs(5, false)));
            assertTrue(repo.archive(state, row, false));
            reconciled();
            assertPut(2, ARCHIVE, "archived", false, archiveRev + 1, row.directAuthorityId());
            assertTrue(adapter.connect());
            assertEquals(Long.valueOf(6), repo.unread(state, false));
            assertEquals(3, puts.size());
        }
    }

    @Test public void preferenceConflictReconcilesWithoutAutomaticReplayOrCrossSessionPublication() throws Exception {
        load(Filter.ALL, READY, P1, page(ROW), prefs(3, false), prefs(6, false));
        var state = controller.projection();
        try (var work = new WorkClassification(expected, () -> active);
             var sync = new WorkSyncAdapter(expected, () -> active, work, controller, () -> {})) {
            sync.bind(state);
            var row = state.rows(Filter.ALL).get(0);
            replies.addAll(List.of("HTTP409{\"code\":\"REVISION_CONFLICT\"}", P1, page(ROW),
                    prefs(3, false), prefs(7, false)));
            assertTrue(sync.set(row, true));
            reconciled();
            assertEquals(1, puts.size());
            UUID first = assertPut(0, WORK, "work", true, 6, row.directAuthorityId());
            sync.invalidate();
            sync.bind(state);
            assertFalse(sync.set(row, true));
            row = state.rows(Filter.ALL).get(0);
            assertFalse(work.contains(state, row));
            replies.add(ack("work", true, 8));
            assertTrue(sync.set(row, true));
            Runnable queued = next();
            UUID other = assertPut(1, WORK, "work", true, 7, row.directAuthorityId());
            assertNotEquals(first, other);
            int count = requests.size();
            active = new Scope(expected.account(), expected.epoch(), UUID.randomUUID());
            queued.run();
            assertFalse(controller.enabled(expected));
            assertFalse(controller.supportsArchive());
            assertFalse(work.available());
            assertEquals(count, requests.size());
        }
    }

    @Test public void rejectedConfirmationAndInvalidRevisionDoNotPublish() throws Exception {
        for (String value : List.of("-1", "1.5", "\"4\"", "9223372036854775808")) {
            load(Filter.ALL, FAILED, P1, page(ROW), "{\"conversations\":[],\"revision\":" + value + "}");
        }
        load(Filter.ALL, READY, P1, page(ROW), prefs(9, false), prefs(4, false));
        try (var adapter = new MessagingContractAdapter(expected, () -> active, controller)) {
            adapter.connect();
            var state = controller.projection();
            replies.add(ack("archived", false, 10));
            assertTrue(adapter.repository().archive(state, state.rows(Filter.ALL).get(0), true));
            next().run();
            assertEquals(FAILED, events.get(events.size() - 1));
            assertFalse(controller.supportsArchive());
            assertFalse(state.valid());
            assertEquals(1, puts.size());
        }
    }
}
