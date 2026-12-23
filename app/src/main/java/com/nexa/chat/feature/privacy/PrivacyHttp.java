package com.nexa.chat.feature.privacy;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.util.UUID;
import okhttp3.*;

final class PrivacyHttp {
    final boolean value;
    final long version;

    PrivacyHttp(boolean value, long version) {
        this.value = value;
        this.version = version;
    }

    static PrivacyHttp parse(String json, boolean privacy) throws IOException {
        try (JsonReader in = new JsonReader(new StringReader(json))) {
            Boolean value = null;
            long version = -1;
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (key.equals(privacy ? "discoverable" : "blocked") && value == null
                        && in.peek() == JsonToken.BOOLEAN) value = in.nextBoolean();
                else if (privacy && key.equals("version") && version == -1 && in.peek() == JsonToken.NUMBER) {
                    String n = in.nextString();
                    if (!n.matches("0|[1-9][0-9]{0,18}")) throw new IOException();
                    version = Long.parseLong(n);
                } else throw new IOException();
            }
            in.endObject();
            if (value == null || privacy && version < 0 || in.peek() != JsonToken.END_DOCUMENT)
                throw new IOException();
            return new PrivacyHttp(value, version);
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid settings response");
        }
    }

    static Request request(HttpUrl origin, UUID owner, UUID peer, Boolean target, long version) {
        if (owner.equals(peer)) throw new IllegalArgumentException();
        var request = new Request.Builder().url(origin.resolve("/api/v1/users/me/"
                + (peer == null ? "privacy" : "blocks/" + peer)));
        if (target != null) {
            if (peer == null) {
                if (version < 0) throw new IllegalArgumentException();
                var json = new JsonObject();
                json.addProperty("expectedVersion", version);
                json.addProperty("discoverable", target);
                request.patch(RequestBody.create(json.toString(), MediaType.get("application/json")));
            } else if (target) request.put(RequestBody.create(new byte[0], null));
            else request.delete(null);
        }
        return request.build();
    }
}
