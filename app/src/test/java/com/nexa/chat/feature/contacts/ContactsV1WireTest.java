package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.UUID;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Rule;
import org.junit.Test;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class ContactsV1WireTest {
    @Rule public final MockWebServer server = new MockWebServer();

    @Test public void decodesConcealedSearchAndUsesPostBody() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404));
        var repository = repository();
        assertFalse(repository.search("+442079460181").isPresent());
        var request = server.takeRequest();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/v1/contacts/search", request.getPath());
        assertEquals("{\"phoneE164\":\"+442079460181\"}", request.getBody().readUtf8());
    }

    @Test public void rejectsReceiptForDifferentInvitationOrDecision() throws Exception {
        var wire = wire();
        UUID id = UUID.randomUUID();
        var body = new JsonObject();
        body.addProperty("id", id.toString());
        body.addProperty("status", "REJECTED");
        assertThrows(IOException.class, () -> wire.requireConfirmedResponse(
                Response.success(body), id, FriendshipRepository.Response.ACCEPT));
        assertThrows(IOException.class, () -> wire.requireConfirmedResponse(
                Response.success(body), UUID.randomUUID(), FriendshipRepository.Response.REJECT));
        wire.requireConfirmedResponse(Response.success(body), id, FriendshipRepository.Response.REJECT);
    }

    private FriendshipRepository repository() {
        return new RemoteFriendshipRepository<>(wire(), UUID.randomUUID(), () -> true);
    }

    private ContactsV1Wire wire() {
        return new ContactsV1Wire(new Retrofit.Builder().baseUrl(server.url("/"))
                .addConverterFactory(GsonConverterFactory.create()).build());
    }
}
