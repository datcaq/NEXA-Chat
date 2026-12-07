package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;
import retrofit2.http.Query;

public class RemoteContactRepositoryTest {
    private final MockWebServer server = new MockWebServer();
    private final AtomicBoolean scope = new AtomicBoolean(true);
    private final UUID peer = UUID.randomUUID();
    private RemoteContactRepository<String, String> repository;

    @Before public void setUp() throws IOException {
        server.start();
        var http = new OkHttpClient.Builder().retryOnConnectionFailure(false)
                .followRedirects(false).followSslRedirects(false)
                .addInterceptor(chain -> chain.proceed(chain.request().newBuilder()
                        .header("Authorization", "Bearer test-only").build())).build();
        var fixture = new Retrofit.Builder().baseUrl(server.url("/")).client(http)
                .addConverterFactory(GsonConverterFactory.create()).build().create(FixtureApi.class);
        repository = new RemoteContactRepository<>(new RemoteContactRepository.Wire<String, String>() {
            @Override public Call<String> search(String canonicalPhone) {
                return fixture.search(canonicalPhone);
            }
            @Override public Call<String> send(UUID recipient, UUID operationId) {
                return fixture.send(recipient.toString(), operationId.toString());
            }
            @Override public Optional<ContactRepository.PublicContact> readSearch(Response<String> reply)
                    throws IOException {
                if ("empty".equals(reply.body())) return Optional.empty();
                if (!"match".equals(reply.body())) throw new IOException("Fixture decode failed");
                return Optional.of(new ContactRepository.PublicContact(
                        peer, "Public name", ContactRepository.Friendship.AVAILABLE));
            }
            @Override public void requireConfirmedInvite(Response<String> reply) throws IOException {
                if (!"confirmed".equals(reply.body())) throw new IOException("Fixture confirmation absent");
            }
        }, scope::get);
    }

    @After public void tearDown() throws IOException { server.shutdown(); }

    @Test public void delegatesWireWithAuthenticatedClientAndDistinguishesEmptyFromMalformed()
            throws Exception {
        server.enqueue(json("match"));
        assertEquals(peer, repository.search("+12025550123").orElseThrow().id);
        var first = server.takeRequest();
        assertEquals("Bearer test-only", first.getHeader("Authorization"));
        assertEquals("+12025550123", first.getRequestUrl().queryParameter("fixtureInput"));

        server.enqueue(json("empty"));
        assertFalse(repository.search("+12025550123").isPresent());
        server.enqueue(json("broken"));
        assertThrows(IOException.class, () -> repository.search("+12025550123"));
        server.enqueue(new MockResponse().setBody("{").setHeader("Content-Type", "application/json"));
        assertThrows(IOException.class, () -> repository.search("+12025550123"));
    }

    @Test public void maps401And429AndDoesNotConflateServerFailureWithEmpty() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401));
        assertEquals(ContactRepository.Failure.Kind.SESSION_EXPIRED,
                assertThrows(ContactRepository.Failure.class, () -> repository.search("+12025550123")).kind);
        server.enqueue(new MockResponse().setResponseCode(429));
        assertEquals(ContactRepository.Failure.Kind.RATE_LIMITED,
                assertThrows(ContactRepository.Failure.class,
                        () -> repository.sendFriendRequest(peer, UUID.randomUUID())).kind);
        server.enqueue(new MockResponse().setResponseCode(503));
        assertThrows(IOException.class, () -> repository.search("+12025550123"));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void onlyConfirmedSendSucceedsAndExplicitRetryPreservesKey() throws Exception {
        UUID key = UUID.randomUUID();
        server.enqueue(json("unconfirmed"));
        assertThrows(IOException.class, () -> repository.sendFriendRequest(peer, key));
        assertEquals(1, server.getRequestCount());
        server.enqueue(json("confirmed"));
        repository.sendFriendRequest(peer, key);
        assertEquals(key.toString(), server.takeRequest().getHeader("Fixture-Operation"));
        assertEquals(key.toString(), server.takeRequest().getHeader("Fixture-Operation"));
    }

    @Test public void forbiddenResponseCannotPublishEvenWhenBodyLooksLikeAContact() throws Exception {
        server.enqueue(json("match").setResponseCode(403));
        assertThrows(IOException.class, () -> repository.search("+12025550123"));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void expiredScopeSkipsHttpAndDropsResponseThatWasAlreadyInFlight() throws Exception {
        scope.set(false);
        assertThrows(ContactRepository.Failure.class, () -> repository.search("+12025550123"));
        assertEquals(0, server.getRequestCount());
        scope.set(true);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                scope.set(false);
                return json("match");
            }
        });
        assertEquals(ContactRepository.Failure.Kind.SESSION_EXPIRED,
                assertThrows(ContactRepository.Failure.class, () -> repository.search("+12025550123")).kind);
    }

    private static MockResponse json(String value) {
        return new MockResponse().setBody("\"" + value + "\"").setHeader("Content-Type", "application/json");
    }

    interface FixtureApi {
        @GET("fixture-search") Call<String> search(@Query("fixtureInput") String value);
        @POST("fixture-send") Call<String> send(@Query("fixturePeer") String peer,
                @Header("Fixture-Operation") String operation);
    }
}
