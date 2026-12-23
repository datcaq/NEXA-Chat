package com.nexa.chat.feature.contacts;

import java.util.UUID;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.MockResponse;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/** Exercise the real Contacts wire and use only the peer from the post-accept friends list. */
public final class AcceptedFriendFixture {
    public static UUID accept(MockWebServer server, OkHttpClient client, UUID account, UUID invitation,
                              UUID peer) throws Exception {
        var wire = new ContactsV1Wire(new Retrofit.Builder().client(client).baseUrl(server.url("/"))
                .addConverterFactory(GsonConverterFactory.create()).build());
        var repository = new RemoteFriendshipRepository<>(wire, account, () -> true);
        server.enqueue(new MockResponse().setBody("{\"id\":\"" + invitation + "\",\"status\":\"ACCEPTED\"}"));
        server.enqueue(new MockResponse().setBody("[]"));
        server.enqueue(new MockResponse().setBody("[{\"id\":\"" + peer + "\",\"displayName\":\"Friend\"}]"));
        repository.respond(invitation, FriendshipRepository.Response.ACCEPT, UUID.randomUUID());
        return repository.loadFriendships().friends.get(0).id;
    }
}
