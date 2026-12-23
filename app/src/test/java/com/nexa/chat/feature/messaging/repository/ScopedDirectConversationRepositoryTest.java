package com.nexa.chat.feature.messaging.repository;

import static org.junit.Assert.*;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;

public class ScopedDirectConversationRepositoryTest {
    private static final String FIRST = "11111111-1111-4111-8111-111111111111";
    private static final String SECOND = "22222222-2222-4222-8222-222222222222";
    private static final String PEER = "33333333-3333-4333-8333-333333333333";

    @Test public void preservesServerOrderAndDeduplicatesAcrossOpaqueCursorPages() throws Exception {
        try (var server = new MockWebServer()) {
            server.enqueue(page("\"opaque+/=\"", row(SECOND)));
            server.enqueue(page("null", row(SECOND) + "," + row(FIRST)));
            var client = new OkHttpClient.Builder().addInterceptor(chain -> chain.proceed(
                    chain.request().newBuilder().header("Authorization", "Bearer fixture").build())).build();
            var adapter = new ScopedDirectConversationRepository(client, server.url("/"), () -> true);
            var result = adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(SECOND, FIRST), List.of(result.get(0).getId(), result.get(1).getId()));
            assertEquals(PEER, result.get(0).getPeerUserId());
            var first = server.takeRequest(2, TimeUnit.SECONDS);
            var next = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(first);
            assertNotNull(next);
            assertEquals("/api/v1/conversations", first.getRequestUrl().encodedPath());
            assertEquals("DIRECT", first.getRequestUrl().queryParameter("type"));
            assertEquals("50", first.getRequestUrl().queryParameter("limit"));
            assertEquals("Bearer fixture", first.getHeader("Authorization"));
            assertNull(first.getRequestUrl().queryParameter("cursor"));
            assertEquals("opaque+/=", next.getRequestUrl().queryParameter("cursor"));
        }
    }

    @Test public void preservesDirectGrantForInboxAndLeavesLegacyUnknown() throws Exception {
        try (var server = new MockWebServer()) {
            String granted = row(FIRST).replace(":null", ":\"" + SECOND + "\"");
            server.enqueue(page("null", granted + "," + row(SECOND)));
            var adapter = new ScopedDirectConversationRepository(new OkHttpClient(), server.url("/"), () -> true);
            var result = adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(java.util.UUID.fromString(SECOND), result.get(0).getDirectAuthorityId());
            assertNull(result.get(1).getDirectAuthorityId());
        }
    }

    @Test public void repeatedCursorFailsWithoutPublishingPartialRows() throws Exception {
        try (var server = new MockWebServer()) {
            server.enqueue(page("\"same\"", row(FIRST)));
            server.enqueue(page("\"same\"", row(SECOND)));
            var adapter = new ScopedDirectConversationRepository(new OkHttpClient(), server.url("/"), () -> true);
            assertThrows(ExecutionException.class,
                    () -> adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals(2, server.getRequestCount());
        }
    }

    @Test public void authorizationFailuresDoNotPublishResponseBodies() throws Exception {
        try (var server = new MockWebServer()) {
            var adapter = new ScopedDirectConversationRepository(new OkHttpClient(), server.url("/"), () -> true);
            for (int code : new int[]{401, 404, 503}) {
                server.enqueue(page("null", row(FIRST)).setResponseCode(code));
                assertThrows(ExecutionException.class,
                        () -> adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void scopeRetiredDuringFetchStopsBeforePaginationAndClearsResult() throws Exception {
        try (var server = new MockWebServer()) {
            var current = new AtomicBoolean(true);
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) {
                    current.set(false);
                    return page("\"next\"", row(FIRST));
                }
            });
            var adapter = new ScopedDirectConversationRepository(new OkHttpClient(), server.url("/"), current::get);
            assertThrows(ExecutionException.class,
                    () -> adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class,
                    () -> adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void emptyResultIsDistinctFromFailure() throws Exception {
        try (var server = new MockWebServer()) {
            server.enqueue(page("null", ""));
            var adapter = new ScopedDirectConversationRepository(new OkHttpClient(), server.url("/"), () -> true);
            assertTrue(adapter.listConversations().toCompletableFuture().get(5, TimeUnit.SECONDS).isEmpty());
        }
    }

    private static MockResponse page(String cursor, String rows) {
        return new MockResponse().setBody("{\"items\":[" + rows + "],\"nextCursor\":" + cursor + "}");
    }

    private static String row(String id) {
        return "{\"id\":\"" + id + "\",\"type\":\"DIRECT\",\"title\":\"Friend\",\"peerUserId\":\""
                + PEER + "\",\"createdAt\":\"2026-12-05T00:00:00.000000Z\","
                + "\"updatedAt\":\"2026-12-06T00:00:00.000000Z\",\"directAuthorityId\":null}";
    }
}
