package com.nexa.chat.feature.messaging.realtime;

import java.util.UUID;
import okhttp3.*;
import com.google.gson.JsonParser;

final class DirectAdmissionHttp {
    final UUID id, authority;
    final String avatarRef;
    static Request open(HttpUrl base, UUID peer) {
        return new Request.Builder().url(base.newBuilder().addPathSegments("api/v1/conversations/direct").build())
                .post(RequestBody.create("{\"peerUserId\":\"" + peer + "\"}", MediaType.get("application/json"))).build();
    }

    static String success(Response response) throws java.io.IOException {
        return response.isSuccessful() && response.body() != null ? response.body().string() : null;
    }

    DirectAdmissionHttp(String body, UUID peer) {
        try {
            var row = JsonParser.parseString(body).getAsJsonObject();
            if (!"DIRECT".equals(row.get("type").getAsString())
                    || !peer.toString().equalsIgnoreCase(row.get("peerUserId").getAsString()))
                throw new IllegalArgumentException();
            avatarRef = com.nexa.chat.feature.messaging.v4.PeerAvatar.reference(row.get("avatarRef"));
            id = UUID.fromString(row.get("id").getAsString());
            authority = UUID.fromString(row.get("directAuthorityId").getAsString());
        } catch (RuntimeException | java.io.IOException invalid) { throw new IllegalArgumentException("Invalid DIRECT admission"); }
    }
}
