package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Rule;
import org.junit.Test;
import retrofit2.Call;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;

public class RemoteFriendshipRepositoryTest {
    @Rule public final MockWebServer server = new MockWebServer();
    private final UUID account = UUID.randomUUID();
    private final UUID invitation = UUID.randomUUID();
    private final FriendshipRepository.Person sender =
            new FriendshipRepository.Person(UUID.randomUUID(), "Public name");
    private final AtomicBoolean current = new AtomicBoolean(true);
    private UUID recipient = account;
    private boolean retireOnInboxDecode;
    private int mutationsDecoded;

    @Test public void loadsBothListsAndRejectsForeignInboxWithoutFetchingFriends() throws Exception {
        var repository = repository();
        server.enqueue(json("inbox"));
        server.enqueue(json("friends"));
        var result = repository.loadFriendships();
        assertEquals(invitation, result.inbox.get(0).id);
        assertEquals(sender, result.friends.get(0));

        recipient = UUID.randomUUID();
        server.enqueue(json("inbox"));
        assertThrows(IOException.class, repository::loadFriendships);
        assertEquals(3, server.getRequestCount());
    }

    @Test public void scopeRetiredDuringInboxDecodeDiscardsSnapshotAndStopsSecondRequest() throws Exception {
        var repository = repository();
        retireOnInboxDecode = true;
        server.enqueue(json("inbox"));
        var failure = assertThrows(ContactRepository.Failure.class, repository::loadFriendships);
        assertEquals(ContactRepository.Failure.Kind.SESSION_EXPIRED, failure.kind);
        assertEquals(1, server.getRequestCount());
    }

    @Test public void mutationMapsHttpErrorsWithoutDecodingAndKeepsExplicitRetryKey() throws Exception {
        var repository = repository();
        UUID operation = UUID.randomUUID();
        server.enqueue(json("confirmed").setResponseCode(429));
        var limited = assertThrows(ContactRepository.Failure.class,
                () -> repository.respond(invitation, FriendshipRepository.Response.ACCEPT, operation));
        assertEquals(ContactRepository.Failure.Kind.RATE_LIMITED, limited.kind);
        server.enqueue(json("confirmed").setResponseCode(401));
        var expired = assertThrows(ContactRepository.Failure.class,
                () -> repository.respond(invitation, FriendshipRepository.Response.ACCEPT, operation));
        assertEquals(ContactRepository.Failure.Kind.SESSION_EXPIRED, expired.kind);
        assertEquals(0, mutationsDecoded);
        server.enqueue(json("confirmed"));
        repository.respond(invitation, FriendshipRepository.Response.ACCEPT, operation);
        assertEquals(1, mutationsDecoded);
        for (int i = 0; i < 3; i++) {
            var request = server.takeRequest();
            assertEquals(invitation.toString(), request.getHeader("Fixture-Invitation"));
            assertEquals(operation.toString(), request.getHeader("Fixture-Operation"));
        }
    }

    @Test public void requiresConfirmationForRejectAndNeverExposesForbiddenResponse() throws Exception {
        var repository = repository();
        server.enqueue(json("inbox").setResponseCode(403));
        assertThrows(IOException.class, repository::loadFriendships);
        server.enqueue(json("unconfirmed"));
        assertThrows(IOException.class,
                () -> repository.respond(invitation, FriendshipRepository.Response.REJECT, UUID.randomUUID()));
        assertEquals(2, server.getRequestCount());
    }

    private FriendshipRepository repository() {
        var api = new Retrofit.Builder().baseUrl(server.url("/"))
                .client(new OkHttpClient.Builder().retryOnConnectionFailure(false).build())
                .addConverterFactory(GsonConverterFactory.create()).build().create(FixtureApi.class);
        return new RemoteFriendshipRepository<>(
                new RemoteFriendshipRepository.FriendshipWire<String, String, String, String, String>() {
                    @Override public Call<String> search(String phone) { throw new AssertionError(); }
                    @Override public Call<String> send(UUID peer, UUID operation) { throw new AssertionError(); }
                    @Override public Optional<ContactRepository.PublicContact> readSearch(
                            retrofit2.Response<String> response) { throw new AssertionError(); }
                    @Override public void requireConfirmedInvite(retrofit2.Response<String> response) {
                        throw new AssertionError();
                    }
                    @Override public Call<String> inbox() { return api.inbox(); }
                    @Override public Call<String> friends() { return api.friends(); }
                    @Override public Call<String> respond(UUID id, FriendshipRepository.Response decision,
                                                          UUID operation) {
                        return api.respond(id.toString(), decision.name(), operation.toString());
                    }
                    @Override public List<FriendshipRepository.Invitation> readInbox(
                            retrofit2.Response<String> response) throws IOException {
                        require("inbox", response);
                        if (retireOnInboxDecode) current.set(false);
                        return Collections.singletonList(new FriendshipRepository.Invitation(invitation, recipient, sender));
                    }
                    @Override public List<FriendshipRepository.Person> readFriends(
                            retrofit2.Response<String> response) throws IOException {
                        require("friends", response);
                        return Collections.singletonList(sender);
                    }
                    @Override public void requireConfirmedResponse(retrofit2.Response<String> response)
                            throws IOException {
                        mutationsDecoded++;
                        require("confirmed", response);
                    }
                }, account, current::get);
    }

    private static void require(String expected, retrofit2.Response<String> response) throws IOException {
        if (!expected.equals(response.body())) throw new IOException("Invalid fixture reply");
    }

    private static MockResponse json(String body) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody("\"" + body + "\"");
    }

    interface FixtureApi {
        @GET("fixture-inbox") Call<String> inbox();
        @GET("fixture-friends") Call<String> friends();
        @POST("fixture-respond") Call<String> respond(@Header("Fixture-Invitation") String invitation,
                @Header("Fixture-Decision") String decision, @Header("Fixture-Operation") String operation);
    }
}
