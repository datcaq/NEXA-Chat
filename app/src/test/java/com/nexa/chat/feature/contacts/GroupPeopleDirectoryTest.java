package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.model.GroupModels.Page;
import com.nexa.chat.feature.groups.model.GroupModels.Person;
import com.nexa.chat.feature.groups.repository.GroupRepository.Result;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Test;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class GroupPeopleDirectoryTest {
    @Test public void friendsUsesServerEligibilityAndPage() throws Exception {
        try (var fixture = new Fixture()) {
            UUID eligible = UUID.randomUUID();
            fixture.server.enqueue(json("{\"items\":[" + row(eligible, true) + ","
                    + row(UUID.randomUUID(), false) + "," + row(fixture.scope.userId(), true)
                    + "],\"hasNext\":true,\"page\":0}"));
            fixture.directory.friends(0, fixture.result);
            fixture.runDispatch();
            assertEquals(1, fixture.result.page.items.size());
            assertEquals(eligible.toString(), fixture.result.page.items.get(0).id);
            assertTrue(fixture.result.page.hasNext);
            var request = fixture.server.takeRequest(5, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("GET", request.getMethod());
            assertEquals("/api/v1/groups/people/friends?page=0", request.getPath());
            assertEquals("Bearer scoped-fixture", request.getHeader("Authorization"));
        }
    }

    @Test public void searchNormalizesInternationalNumberAndReturnsExactPeer() throws Exception {
        try (var fixture = new Fixture()) {
            UUID peer = UUID.randomUUID();
            fixture.server.enqueue(json("{\"items\":[" + row(peer, true)
                    + "],\"hasNext\":false,\"page\":0}"));
            fixture.directory.searchPhone("+1 (202) 555-0152", 0, fixture.result);
            fixture.runDispatch();
            var request = fixture.server.takeRequest(5, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("POST", request.getMethod());
            assertEquals("/api/v1/groups/people/search?page=0", request.getPath());
            assertEquals("{\"phoneE164\":\"+12025550152\"}", request.getBody().readUtf8());
            assertEquals(peer.toString(), fixture.result.page.items.get(0).id);
        }
    }

    @Test public void invalidPhoneDoesNotReachTransport() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.directory.searchPhone("2025550152", 0, fixture.result);
            fixture.runDispatch();
            assertEquals("HTTP_400", fixture.result.failure);
            assertEquals(0, fixture.server.getRequestCount());
        }
    }

    @Test public void emptyAndConcealedSearchHaveSamePublicResult() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.server.enqueue(json("{\"items\":[],\"hasNext\":false,\"page\":0}"));
            fixture.server.enqueue(new MockResponse().setResponseCode(404));
            for (int i = 0; i < 2; i++) {
                fixture.directory.searchPhone("+12025550152", 0, fixture.result);
                fixture.runDispatch();
                assertTrue(fixture.result.page.items.isEmpty());
                assertFalse(fixture.result.page.hasNext);
                assertNull(fixture.result.failure);
            }
        }
    }

    @Test public void unauthorizedAndUnavailableDoNotExposeRowsOrRetry() throws Exception {
        for (int code : new int[]{401, 503}) {
            try (var fixture = new Fixture()) {
                fixture.server.enqueue(new MockResponse().setResponseCode(code));
                fixture.directory.friends(0, fixture.result);
                fixture.runDispatch();
                assertEquals("HTTP_" + code, fixture.result.failure);
                assertNull(fixture.result.page);
                assertEquals(1, fixture.server.getRequestCount());
            }
        }
    }

    @Test public void queuedOldResultCannotReachReplacementAccount() throws Exception {
        try (var old = new Fixture(); var next = new Fixture()) {
            old.server.enqueue(json("{\"items\":[" + row(UUID.randomUUID(), true)
                    + "],\"hasNext\":false,\"page\":0}"));
            old.directory.friends(0, old.result);
            Runnable delayed = old.takeDispatch();
            old.access.set(GroupsAccountScope.Access.EXPIRED);
            delayed.run();
            assertNull(old.result.page);
            old.directory.friends(0, old.result);
            assertEquals(1, old.server.getRequestCount());

            UUID nextPeer = UUID.randomUUID();
            next.server.enqueue(json("{\"items\":[" + row(nextPeer, true)
                    + "],\"hasNext\":false,\"page\":0}"));
            next.directory.friends(0, next.result);
            next.runDispatch();
            assertEquals(nextPeer.toString(), next.result.page.items.get(0).id);
        }
    }

    @Test public void closeCancelsInFlightCallAndSuppressesItsCallback() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.server.enqueue(new MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE));
            fixture.directory.friends(0, fixture.result);
            assertNotNull(fixture.server.takeRequest(5, TimeUnit.SECONDS));
            fixture.directory.close();
            assertTrue(fixture.idle.await(5, TimeUnit.SECONDS));
            assertTrue(fixture.dispatch.isEmpty());
            assertNull(fixture.result.page);
            assertNull(fixture.result.failure);
        }
    }

    private static String row(UUID id, boolean eligible) {
        return "{\"id\":\"" + id + "\",\"displayName\":\"Public peer\",\"eligible\":" + eligible + "}";
    }

    private static MockResponse json(String body) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
    }

    private static final class Captured implements Result<Page<Person>> {
        Page<Person> page;
        String failure;

        @Override public void success(Page<Person> value) { page = value; failure = null; }
        @Override public void failure(String code) { failure = code; page = null; }
    }

    private static final class Fixture implements AutoCloseable {
        final MockWebServer server = new MockWebServer();
        final AtomicReference<GroupsAccountScope.Access> access =
                new AtomicReference<>(GroupsAccountScope.Access.ACTIVE);
        final BlockingQueue<Runnable> dispatch = new LinkedBlockingQueue<>();
        final java.util.concurrent.CountDownLatch idle = new java.util.concurrent.CountDownLatch(1);
        final GroupsAccountScope scope = new GroupsAccountScope(
                UUID.randomUUID(), UUID.randomUUID(), access::get, dispatch::add);
        final Captured result = new Captured();
        final GroupPeopleDirectory directory;

        Fixture() {
            var client = new OkHttpClient.Builder().addInterceptor(chain ->
                    chain.proceed(chain.request().newBuilder()
                            .header("Authorization", "Bearer scoped-fixture").build())).build();
            client.dispatcher().setIdleCallback(idle::countDown);
            var retrofit = new Retrofit.Builder().baseUrl(server.url("/"))
                    .client(client).callbackExecutor(Runnable::run)
                    .addConverterFactory(GsonConverterFactory.create()).build();
            directory = new GroupPeopleDirectory(retrofit, scope);
            scope.own(directory, directory::close);
        }

        Runnable takeDispatch() throws InterruptedException {
            Runnable work = dispatch.poll(5, TimeUnit.SECONDS);
            assertNotNull("No scoped result dispatch", work);
            return work;
        }

        void runDispatch() throws InterruptedException { takeDispatch().run(); }

        @Override public void close() throws Exception {
            scope.close();
            directory.close();
            server.close();
        }
    }
}
