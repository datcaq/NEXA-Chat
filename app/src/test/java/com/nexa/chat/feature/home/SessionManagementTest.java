package com.nexa.chat.feature.home;

import static org.junit.Assert.*;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class SessionManagementTest {
    private static final UUID HERE = UUID.fromString("b6d37120-9aae-4eb6-bd65-5677e7a82560");
    private static final UUID OTHER = UUID.fromString("a09ce6e4-6681-4873-a036-4ba44a8c3bbc");
    private static final String WHEN = "2026-12-19T01:02:03Z";
    private static final String CAPS = "/api/v1/capabilities";
    private static final String SESSIONS = "/api/v1/users/me/sessions";
    private static final String YES = "{\"capabilities\":{\"session-management.v1\":true}}";
    private static final String MINE = item(HERE, true);
    private static final String THEIRS = item(OTHER, false);

    private final MockWebServer server = new MockWebServer();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private SessionManagement sessions;

    private static String item(UUID id, boolean here) {
        return "{\"id\":\"" + id + "\",\"current\":" + here
                + ",\"createdAt\":\"" + WHEN + "\",\"state\":\"ACTIVE\"}";
    }

    private static String items(String... rows) {
        return "{\"items\":[" + String.join(",", rows) + "]}";
    }

    @Before public void start() throws IOException {
        server.start();
        var client = new OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build();
        sessions = new SessionManagement(client, server.url("/"), HERE, current::get, Runnable::run, () -> {});
    }

    @After public void stop() throws IOException {
        if (sessions != null) sessions.close();
        server.shutdown();
    }

    private void respond(String body) {
        server.enqueue(new MockResponse().setBody(body));
    }

    private void route(String method, String path) throws Exception {
        var request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(method, request.getMethod());
        assertEquals(path, request.getPath());
        assertEquals(0, request.getBodySize());
    }

    @Test public void loadAndRevokeRediscoverBeforeEachActionAndUseOnlyTheSelectedId() throws Exception {
        respond(YES);
        respond(items(THEIRS, MINE));
        var rows = sessions.load();
        assertEquals(2, rows.size());
        assertEquals(OTHER, rows.get(0).id);
        assertFalse(rows.get(0).here);
        assertEquals(HERE, rows.get(1).id);
        assertTrue(rows.get(1).here);
        assertEquals(Instant.parse(WHEN), rows.get(1).started);
        route("GET", CAPS);
        route("GET", SESSIONS);

        for (var row : rows) {
            respond(YES);
            server.enqueue(new MockResponse().setResponseCode(204));
            sessions.revoke(row);
            route("GET", CAPS);
            route("DELETE", SESSIONS + "/" + row.id);
        }
        assertEquals(6, server.getRequestCount());
    }

    @Test public void only204ConfirmsRevocationAndFailuresAreNotRetried() throws Exception {
        var other = SessionManagement.parse(items(MINE, THEIRS), HERE).get(1);
        for (int status : new int[]{200, 202, 401, 403, 404, 409, 503}) {
            respond(YES);
            server.enqueue(new MockResponse().setResponseCode(status));
            var failure = assertThrows(IOException.class, () -> sessions.revoke(other));
            assertFalse(failure instanceof SessionManagement.Disabled);
            route("GET", CAPS);
            route("DELETE", SESSIONS + "/" + OTHER);
        }
        assertEquals(14, server.getRequestCount());
    }

    @Test public void absenceOrRevocationOfCapabilityNeverFallsThroughToSessionRoutes() throws Exception {
        for (String body : List.of("{}", "{\"capabilities\":{}}", YES.replace("true", "false"),
                YES.replace("session-management.v1", "password-change.v1"))) {
            respond(body);
            assertThrows(SessionManagement.Disabled.class, sessions::load);
            route("GET", CAPS);
        }
        server.enqueue(new MockResponse().setResponseCode(404));
        assertThrows(SessionManagement.Disabled.class, sessions::load);
        route("GET", CAPS);
        respond(YES);
        respond(items(MINE));
        var selected = sessions.load().get(0);
        route("GET", CAPS);
        route("GET", SESSIONS);
        respond("{}");
        assertThrows(SessionManagement.Disabled.class, () -> sessions.revoke(selected));
        route("GET", CAPS);
        assertEquals(8, server.getRequestCount());
    }

    @Test public void missingSessionRouteAndTransientFailuresHaveDistinctResults() throws Exception {
        respond(YES);
        server.enqueue(new MockResponse().setResponseCode(404));
        assertThrows(SessionManagement.Disabled.class, sessions::load);
        respond(YES);
        server.enqueue(new MockResponse().setResponseCode(503));
        assertFalse(assertThrows(IOException.class, sessions::load) instanceof SessionManagement.Disabled);
        assertEquals(4, server.getRequestCount());
    }

    @Test public void capabilityMustBeAnUnambiguousBooleanInOneDocument() throws Exception {
        assertTrue(SessionManagement.enabled("{\"meta\":{},\"capabilities\":{\"other\":[],"
                + "\"session-management.v1\":true}}"));
        for (String body : List.of("[]", "{\"capabilities\":null}", YES + "{}",
                YES.replace("true", "\"true\""), YES.replace("true", "1"),
                YES.replace("true", "true,\"session-management.v1\":true"),
                YES.replace("{\"capabilities\":", "{\"capabilities\":{},\"capabilities\":"))) {
            assertThrows(body, IOException.class, () -> SessionManagement.enabled(body));
        }
    }

    @Test public void malformedJsonAndOversizeBodiesNeverBecomeAnInventory() throws Exception {
        respond(YES);
        respond(items(MINE) + "{}");
        assertThrows(IOException.class, sessions::load);
        respond(YES);
        respond(items(MINE) + " ".repeat(1024 * 1024));
        assertThrows(IOException.class, sessions::load);
        assertEquals(4, server.getRequestCount());
    }

    @Test public void inventoryRejectsMissingContradictoryOrDuplicatedSessionIdentity() throws Exception {
        assertTrue(SessionManagement.parse(items(), HERE).isEmpty());
        for (String body : List.of(items(THEIRS), items(MINE, MINE), items(MINE, THEIRS, THEIRS),
                items(item(HERE, false)), items(MINE, item(OTHER, true)),
                items(MINE.replace(HERE.toString(), HERE.toString().toUpperCase(Locale.ROOT))),
                items(MINE.replace(HERE.toString(), "not-a-uuid")),
                items(MINE.replace("\"current\":true,", "")),
                items(MINE.replace("true", "\"true\"")),
                items(MINE.replace("true", "null")))) {
            assertThrows(body, IOException.class, () -> SessionManagement.parse(body, HERE));
        }
    }

    @Test public void inventoryRequiresClosedShapeUniqueFieldsAndActiveState() {
        for (String field : MINE.substring(1, MINE.length() - 1).split(",")) {
            String duplicate = items("{" + field + "," + MINE.substring(1));
            assertThrows(duplicate, IOException.class, () -> SessionManagement.parse(duplicate, HERE));
        }
        for (String body : List.of("{}", "{\"items\":null}", "{\"items\":[],\"items\":[]}",
                "{\"items\":[],\"next\":null}", items(MINE.replace(WHEN, "yesterday")),
                items(MINE.replace("ACTIVE", "REVOKED")), items(MINE.replace(",\"state\":\"ACTIVE\"", "")),
                items(MINE.replace("\"createdAt\"", "\"lastSeen\"")),
                items(MINE.replace("}", ",\"device\":\"android\"}")))) {
            assertThrows(body, IOException.class, () -> SessionManagement.parse(body, HERE));
        }
    }

    @Test public void staleOwnerAndForeignCurrentMarkerCannotIssueRequests() throws Exception {
        var foreign = SessionManagement.parse(items(item(OTHER, true)), OTHER).get(0);
        var selected = SessionManagement.parse(items(MINE), HERE).get(0);
        assertThrows(IOException.class, () -> sessions.revoke(foreign));
        current.set(false);
        assertFalse(sessions.live());
        assertThrows(IOException.class, sessions::load);
        assertThrows(IOException.class, () -> sessions.revoke(selected));
        current.set(true);
        sessions.close();
        assertFalse(sessions.live());
        assertThrows(IOException.class, sessions::load);
        assertThrows(IOException.class, () -> sessions.revoke(selected));
        assertEquals(0, server.getRequestCount());
    }

    @Test public void confirmedSelfRetirementSurvivesDialogStopButNeverRetiresANewOwner() throws Exception {
        var queued = new java.util.ArrayDeque<Runnable>();
        var retired = new java.util.concurrent.atomic.AtomicInteger();
        var row = SessionManagement.parse(items(MINE), HERE).get(0);
        for (boolean sameOwner : new boolean[]{true, false}) {
            current.set(true);
            try (var panel = new SessionManagement(new OkHttpClient(), server.url("/"), HERE,
                    current::get, queued::add, retired::incrementAndGet)) {
                respond(YES);
                server.enqueue(new MockResponse().setResponseCode(204));
                panel.revoke(row);
            }
            assertEquals(1, queued.size());
            current.set(sameOwner);
            queued.remove().run();
            assertEquals(1, retired.get());
        }
    }

    @Test public void ownerRetiredDuringDiscoveryCannotContinueToInventoryOrDelete() throws Exception {
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var response = chain.proceed(chain.request());
            current.set(false);
            return response;
        }).callTimeout(3, TimeUnit.SECONDS).build();
        try (var scoped = new SessionManagement(client, server.url("/"), HERE, current::get, Runnable::run, () -> {})) {
            respond(YES);
            assertThrows(IOException.class, scoped::load);
            route("GET", CAPS);
            current.set(true);
            respond(YES);
            var selected = SessionManagement.parse(items(MINE), HERE).get(0);
            assertThrows(IOException.class, () -> scoped.revoke(selected));
            route("GET", CAPS);
            assertEquals(2, server.getRequestCount());
        }
    }
}
