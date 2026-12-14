package com.nexa.chat.feature.groups.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.messaging.realtime.GroupChatWire;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/**
 * Candidate for the session owner. Supply its scoped HTTP client and already
 * authenticated socket. One instance per screen and connection. Run network
 * methods on a serial worker. Retirement may interrupt admission from any thread.
 */
final class GroupSocketBinding implements AutoCloseable {
    private final GroupsAccountScope scope;
    private final OkHttpClient client;
    private final HttpUrl origin;
    private final UUID group, generation;
    private final WebSocket socket;
    private JsonObject authority;
    private UUID subscription;
    private boolean started, retired;

    GroupSocketBinding(GroupsAccountScope scope, OkHttpClient scoped, HttpUrl origin,
                       UUID group, UUID generation, WebSocket socket) {
        this.scope = scope;
        this.client = scoped.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(10, TimeUnit.SECONDS).cache(null).build();
        this.origin = origin;
        this.group = group;
        this.generation = generation;
        this.socket = socket;
    }

    private JsonObject execute(Request request, int expected) throws IOException {
        if (!current()) throw new IOException();
        try (Response response = client.newCall(request).execute()) {
            if (response.code() != expected || response.body() == null || !current())
                throw new IOException();
            return JsonParser.parseString(response.body().string()).getAsJsonObject();
        }
    }

    private static String field(JsonObject json, String key) throws IOException {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()
                || !json.getAsJsonPrimitive(key).isString()) throw new IOException();
        return json.get(key).getAsString();
    }

    private static UUID id(JsonObject json, String key) throws IOException {
        String text = field(json, key);
        UUID parsed = UUID.fromString(text);
        if (!parsed.toString().equals(text)) throw new IOException();
        return parsed;
    }

    private JsonObject resolve() throws IOException {
        JsonObject facts = execute(new Request.Builder().url(origin.newBuilder()
                .encodedPath("/api/v1/groups/" + group + "/membership-authority")
                .query(null).build()).cacheControl(CacheControl.FORCE_NETWORK).build(), 200);
        if (!scope.userId().equals(id(facts, "accountId"))
                || !group.equals(id(facts, "conversationId"))) throw new IOException();
        id(facts, "membershipPeriodId");
        for (String key : new String[]{"eligibilityEpoch", "visibilityRevision", "firstVisibleSequence"}) {
            String value = field(facts, key);
            if (!value.matches("0|[1-9][0-9]{0,18}") ||
                    (Long.parseLong(value) == 0 && key.equals("firstVisibleSequence")))
                throw new IOException();
        }
        return facts;
    }

    boolean subscribe() {
        synchronized (this) {
            if (started || !current()) return false;
            started = true;
        }
        try {
            JsonObject before = resolve();
            JsonObject body = new JsonObject();
            body.addProperty("conversationId", group.toString());
            JsonObject reply = execute(new Request.Builder()
                    .url(origin.newBuilder().encodedPath("/realtime/subscriptions").query(null).build())
                    .header("X-Realtime-Connection", generation.toString())
                    .post(RequestBody.create(body.toString(), MediaType.get("application/json")))
                    .build(), 201);
            UUID admitted = id(reply, "subscriptionId");
            if (!generation.equals(id(reply, "connectionGeneration")) || !before.equals(resolve()))
                return retire();
            synchronized (this) {
                if (!current()) return retire();
                subscription = admitted;
                authority = before;
                return true;
            }
        } catch (IOException | RuntimeException denied) {
            return retire();
        }
    }

    boolean refresh() {
        try {
            JsonObject fresh = resolve();
            synchronized (this) {
                if (current() && fresh.equals(authority)) return true;
            }
        } catch (IOException | RuntimeException denied) {
            // Any ambiguous response requires a new binding.
        }
        return retire();
    }

    boolean send(UUID operation, String text) {
        GroupChatWire.Send send = new GroupChatWire.Send(group, operation, text);
        if (!refresh()) return false;
        synchronized (this) {
            if (!current()) return retire();
            try {
                if (socket.send(send.frameV2(id(authority, "membershipPeriodId"),
                        generation, subscription))) return true;
            } catch (IOException | RuntimeException failure) {
                // Never resend with schema v1.
            }
            return retire();
        }
    }

    synchronized boolean accepts(UUID connection, UUID sub) {
        return current() && subscription != null && generation.equals(connection)
                && subscription.equals(sub);
    }

    private synchronized boolean current() {
        if (!scope.hasAccess()) close();
        return !retired;
    }

    private boolean retire() {
        close();
        return false;
    }

    @Override public synchronized void close() {
        retired = true;
        authority = null;
        subscription = null;
    }
}
