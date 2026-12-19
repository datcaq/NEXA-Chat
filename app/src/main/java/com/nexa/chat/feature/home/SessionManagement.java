package com.nexa.chat.feature.home;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/** Uses only the host's scoped client. No token access, persistent inventory, or implicit replay. */
public final class SessionManagement implements AutoCloseable {
    private static final String PATH = "/api/v1/users/me/sessions";
    private final OkHttpClient http;
    private final HttpUrl origin;
    private final UUID sid;
    private final BooleanSupplier current;
    private final Executor owner;
    private final Runnable retire;
    private volatile boolean closed;
    private volatile Call pending;

    public SessionManagement(OkHttpClient client, HttpUrl origin, UUID sid, BooleanSupplier current,
                             Executor owner, Runnable retire) {
        this.owner = owner;
        this.retire = retire;
        this.http = client;
        this.origin = origin;
        this.sid = sid;
        this.current = current;
    }

    static final class Session {
        final UUID id;
        final boolean here;
        final Instant started;

        private Session(UUID id, boolean here, Instant started) {
            this.id = id;
            this.here = here;
            this.started = started;
        }
    }

    static final class Disabled extends IOException {}

    boolean live() { return !closed && current.getAsBoolean(); }

    private String request(String path, UUID revokeId) throws IOException {
        boolean delete = revokeId != null;
        boolean self = sid.equals(revokeId);
        if (!live()) throw new IOException();
        Request.Builder builder = new Request.Builder().url(origin.newBuilder().encodedPath(path).build());
        if (delete) builder.delete();
        Call call = http.newCall(builder.build());
        // A dispatched self-revocation belongs to the auth owner even if its dialog stops.
        if (!self) pending = call;
        try {
            if (!live()) throw new IOException();
            try (var response = call.execute()) {
                if (self && response.code() == 204) {
                    owner.execute(() -> {
                        if (current.getAsBoolean()) retire.run();
                    });
                    return "";
                }
                if (!live()) throw new IOException();
                if (response.code() == 404 && !delete) throw new Disabled();
                if (response.code() != (delete ? 204 : 200)) throw new IOException();
                if (delete) return "";
                var body = response.body();
                if (body == null || body.source().request(1024 * 1024 + 1)) throw new IOException();
                return body.string();
            }
        } finally {
            pending = null;
        }
    }

    com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities capabilities() throws IOException {
        return com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.capabilities(
                request("/api/v1/capabilities", null));
    }

    // An ambiguous change must be resolved by a fresh login, never by replaying either POST.
    void requireNewLogin() {
        owner.execute(() -> { if (current.getAsBoolean()) retire.run(); });
    }

    List<Session> load() throws IOException {
        if (!enabled(request("/api/v1/capabilities", null))) throw new Disabled();
        return parse(request(PATH, null), sid);
    }

    void revoke(Session selected) throws IOException {
        if (selected.here != sid.equals(selected.id)) throw new IOException();
        if (!enabled(request("/api/v1/capabilities", null))) throw new Disabled();
        request(PATH + "/" + selected.id, selected.id);
    }

    @Override public void close() {
        closed = true;
        Call call = pending;
        if (call != null) call.cancel();
    }

    static boolean enabled(String body) throws IOException {
        try (JsonReader in = new JsonReader(new StringReader(body))) {
            boolean found = false, result = false, declared = false;
            in.beginObject();
            while (in.hasNext()) {
                if (!"capabilities".equals(in.nextName())) { in.skipValue(); continue; }
                if (found) throw new IOException();
                found = true;
                in.beginObject();
                while (in.hasNext()) {
                    if (!"session-management.v1".equals(in.nextName())) { in.skipValue(); continue; }
                    if (declared || in.peek() != JsonToken.BOOLEAN) throw new IOException();
                    declared = true;
                    result = in.nextBoolean();
                }
                in.endObject();
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT) throw new IOException();
            return result;
        } catch (RuntimeException malformed) { throw new IOException(); }
    }

    static List<Session> parse(String body, UUID sid) throws IOException {
        var sessions = new ArrayList<Session>();
        var ids = new HashSet<UUID>();
        try (JsonReader in = new JsonReader(new StringReader(body))) {
            in.beginObject();
            if (!"items".equals(in.nextName())) throw new IOException();
            in.beginArray();
            while (in.hasNext()) {
                UUID id = null;
                Boolean here = null;
                Instant started = null;
                boolean active = false;
                in.beginObject();
                while (in.hasNext()) {
                    String field = in.nextName();
                    if (field.equals("current")) {
                        if (here != null || in.peek() != JsonToken.BOOLEAN) throw new IOException();
                        here = in.nextBoolean();
                        continue;
                    }
                    if (in.peek() != JsonToken.STRING) throw new IOException();
                    String value = in.nextString();
                    switch (field) {
                        case "id":
                            if (id != null) throw new IOException();
                            id = UUID.fromString(value);
                            if (!id.toString().equals(value) || !ids.add(id)) throw new IOException();
                            break;
                        case "createdAt":
                            if (started != null) throw new IOException();
                            started = Instant.parse(value);
                            break;
                        case "state":
                            if (active || !"ACTIVE".equals(value)) throw new IOException();
                            active = true;
                            break;
                        default: throw new IOException();
                    }
                }
                in.endObject();
                if (id == null || here == null || here != id.equals(sid) || started == null || !active)
                    throw new IOException();
                sessions.add(new Session(id, here, started));
            }
            in.endArray();
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT || (!ids.isEmpty() && !ids.contains(sid)))
                throw new IOException();
            return sessions;
        } catch (RuntimeException malformed) { throw new IOException(); }
    }
}
