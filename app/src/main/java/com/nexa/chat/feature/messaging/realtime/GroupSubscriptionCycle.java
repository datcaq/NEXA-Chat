package com.nexa.chat.feature.messaging.realtime;

import static com.nexa.chat.feature.messaging.realtime.GroupChatWire.uuid;
import com.google.gson.JsonObject;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;

/** Inactive, serial UI owner. One cycle per verified authority snapshot and READY. */
final class GroupSubscriptionCycle {
    private final GroupCandidateWire authority;
    private final UUID generation;
    private final BooleanSupplier current;
    private final Runnable clear;
    private Attempt pending;
    private Binding active;
    private boolean ended;

    GroupSubscriptionCycle(GroupCandidateWire authority, UUID generation, BooleanSupplier current, Runnable clear) {
        this.authority = authority;
        this.generation = java.util.Objects.requireNonNull(generation);
        this.current = current;
        this.clear = clear;
    }

    Attempt start(HttpUrl origin) {
        if (!usable()) return null;
        active = null;
        return pending = new Attempt(origin);
    }

    private boolean usable() {
        if (!ended && !current.getAsBoolean()) disconnect();
        return !ended;
    }

    void disconnect() {
        if (ended) return;
        ended = true;
        pending = null;
        active = null;
        clear.run();
    }

    final class Attempt {
        final Request request;

        private Attempt(HttpUrl origin) {
            var body = new JsonObject();
            body.addProperty("conversationId", authority.group.toString());
            request = new Request.Builder().url(GroupChatWire.groupPath(origin, authority.group)
                    .encodedPath("/realtime/subscriptions").build())
                    .header("X-Realtime-Connection", generation.toString())
                    .header("X-Nexa-Retirement", "1")
                    .post(RequestBody.create(body.toString(), MediaType.get("application/json"))).build();
        }

        Binding complete(int status, JsonObject response) {
            if (pending != this || !usable()) return null;
            pending = null;
            try {
                if (status == 201 && generation.equals(uuid(response, "connectionGeneration")))
                    return active = new Binding(uuid(response, "subscriptionId"));
            } catch (RuntimeException malformed) {
                // Treat malformed success as loss of this binding.
            }
            disconnect();
            return null;
        }
    }

    final class Binding {
        private final UUID id;
        private Binding(UUID id) { this.id = id; }

        private boolean valid() { return active == this && usable(); }

        boolean retired(JsonObject event) {
            if (!valid() || !authority.retired(event, generation, id)) return false;
            disconnect();
            return true;
        }

        // IDs alone never open LIVE. No inferred watermark or link.subscribed call.
        boolean matches(GroupCandidateWire snapshot, UUID connection, UUID subscription) {
            return valid() && snapshot == authority && generation.equals(connection) && id.equals(subscription);
        }
    }
}
