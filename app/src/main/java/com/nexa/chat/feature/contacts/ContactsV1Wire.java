package com.nexa.chat.feature.contacts;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.POST;
import retrofit2.http.Path;

/** Wire for the opt-in Day 7 backend candidate. */
public final class ContactsV1Wire implements RemoteFriendshipRepository.FriendshipWire<
        JsonObject, JsonObject, JsonArray, JsonArray, JsonObject> {
    private final Api api;

    ContactsV1Wire(Retrofit retrofit) { api = retrofit.create(Api.class); }

    public static FriendshipRepository bind(String base, ForegroundAuthSession auth, SessionSnapshot scope) {
        var template = new Retrofit.Builder().baseUrl(base.endsWith("/") ? base : base + "/")
                .addConverterFactory(GsonConverterFactory.create()).build();
        return RemoteFriendshipRepository.bindFriendship(template, auth, scope, ContactsV1Wire::new);
    }

    @Override public Call<JsonObject> search(String phone) {
        return api.search(Collections.singletonMap("phoneE164", phone));
    }

    @Override public boolean concealedSearchNotFound() { return true; }

    @Override public Call<JsonObject> send(UUID peer, UUID operation) {
        var body = new HashMap<String, String>();
        body.put("recipientId", peer.toString());
        body.put("operationId", operation.toString());
        return api.send(body);
    }

    @Override public Optional<ContactRepository.PublicContact> readSearch(Response<JsonObject> reply) throws IOException {
        if (reply.code() == 404) return Optional.empty();
        JsonObject body = object(reply.body());
        var person = person(object(body.get("person")));
        try {
            return Optional.of(new ContactRepository.PublicContact(person.id, person.displayName,
                    ContactRepository.Friendship.valueOf(text(body, "friendship"))));
        } catch (IllegalArgumentException invalid) {
            throw invalid();
        }
    }

    @Override public void requireConfirmedInvite(Response<JsonObject> reply) throws IOException {
        var body = object(reply.body());
        uuid(body, "id");
        String status = text(body, "status");
        if (!"PENDING".equals(status) && !"ACCEPTED".equals(status) && !"REJECTED".equals(status)) throw invalid();
    }

    @Override public Call<JsonArray> inbox() { return api.inbox(); }
    @Override public Call<JsonArray> friends() { return api.friends(com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR ? "1" : null); }

    @Override public Call<JsonObject> respond(UUID id, FriendshipRepository.Response decision, UUID operation) {
        // Resolution is idempotent by recipient, invitation ID and decision.
        return decision == FriendshipRepository.Response.ACCEPT ? api.accept(id) : api.reject(id);
    }

    @Override public List<FriendshipRepository.Invitation> readInbox(Response<JsonArray> reply) throws IOException {
        var result = new ArrayList<FriendshipRepository.Invitation>();
        for (var value : array(reply.body())) {
            var row = object(value);
            result.add(new FriendshipRepository.Invitation(uuid(row, "id"), uuid(row, "recipient"),
                    person(object(row.get("sender")))));
        }
        return result;
    }

    @Override public List<FriendshipRepository.Person> readFriends(Response<JsonArray> reply) throws IOException {
        var result = new ArrayList<FriendshipRepository.Person>();
        for (var value : array(reply.body())) result.add(person(object(value)));
        return result;
    }

    @Override public void requireConfirmedResponse(Response<JsonObject> reply) throws IOException {
        var body = object(reply.body());
        uuid(body, "id");
        String status = text(body, "status");
        if (!"ACCEPTED".equals(status) && !"REJECTED".equals(status)) throw invalid();
    }

    @Override public void requireConfirmedResponse(Response<JsonObject> reply, UUID invitation,
                                                    FriendshipRepository.Response decision) throws IOException {
        requireConfirmedResponse(reply);
        var body = object(reply.body());
        var expected = decision == FriendshipRepository.Response.ACCEPT ? "ACCEPTED" : "REJECTED";
        if (!invitation.equals(uuid(body, "id")) || !expected.equals(text(body, "status"))) throw invalid();
    }

    private static FriendshipRepository.Person person(JsonObject row) throws IOException {
        return new FriendshipRepository.Person(uuid(row, "id"), text(row, "displayName"),
                com.nexa.chat.feature.messaging.v4.PeerAvatar.reference(row.get("avatarRef")));
    }

    private static UUID uuid(JsonObject row, String field) throws IOException {
        String value = text(row, field);
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value)) return id;
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        throw invalid();
    }

    private static String text(JsonObject row, String field) throws IOException {
        var value = row.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid();
        return value.getAsString();
    }

    private static JsonObject object(JsonElement value) throws IOException {
        if (value == null || !value.isJsonObject()) throw invalid();
        return value.getAsJsonObject();
    }

    private static JsonArray array(JsonArray value) throws IOException {
        if (value == null) throw invalid();
        return value;
    }

    private static IOException invalid() { return new IOException("Invalid Contacts candidate confirmation"); }

    interface Api {
        @POST("/api/v1/contacts/search") Call<JsonObject> search(@Body Map<String, String> body);
        @POST("/api/v1/contacts/friend-requests") Call<JsonObject> send(@Body Map<String, String> body);
        @GET("/api/v1/contacts/friend-requests/incoming") Call<JsonArray> inbox();
        @POST("/api/v1/contacts/friend-requests/{id}/accept") Call<JsonObject> accept(@Path("id") UUID id);
        @POST("/api/v1/contacts/friend-requests/{id}/reject") Call<JsonObject> reject(@Path("id") UUID id);
        @GET("/api/v1/contacts/friends") Call<JsonArray> friends(@retrofit2.http.Header("X-Nexa-Peer-Avatar") String optIn);
    }
}
