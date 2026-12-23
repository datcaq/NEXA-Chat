package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;

/** Dormant GROUP R1 codec for the owner of the existing scoped realtime connection. */
public final class GroupChatWire {
    private static final MediaType JSON = MediaType.get("application/json");
    private static final int MAX_TRACKED_MESSAGES = 10_000;

    private GroupChatWire() {}

    public static final class Send {
        private final UUID conversation, clientMessageId;
        private final String body;

        public Send(UUID conversation, UUID clientMessageId, String body) {
            this.conversation = java.util.Objects.requireNonNull(conversation);
            this.clientMessageId = java.util.Objects.requireNonNull(clientMessageId);
            this.body = java.util.Objects.requireNonNull(body);
            if (body.indexOf('\0') >= 0 || body.codePoints().allMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("Invalid GROUP message body");
            }
        }

        private JsonObject payload() {
            var json = new JsonObject();
            json.addProperty("clientMessageId", clientMessageId.toString());
            json.addProperty("body", body);
            return json;
        }

        public Request restRequest(HttpUrl origin) {
            return new Request.Builder().url(messages(origin, conversation).build())
                    .post(RequestBody.create(payload().toString(), JSON)).build();
        }

        public String frame() {
            var json = new JsonObject();
            json.addProperty("type", "group.message.send");
            json.addProperty("schemaVersion", 1);
            json.addProperty("conversationId", conversation.toString());
            json.add("payload", payload());
            return json.toString();
        }

        public String frameV2(UUID membershipPeriodId, UUID connectionGeneration, UUID subscriptionId) {
            var json = new JsonObject();
            json.addProperty("type", "group.message.send");
            json.addProperty("schemaVersion", 2);
            json.addProperty("conversationId", conversation.toString());
            json.addProperty("connectionGeneration", Objects.requireNonNull(connectionGeneration).toString());
            json.addProperty("subscriptionId", Objects.requireNonNull(subscriptionId).toString());
            var fields = payload();
            fields.addProperty("membershipPeriodId", Objects.requireNonNull(membershipPeriodId).toString());
            json.add("payload", fields);
            return json.toString();
        }
    }

    public static final class Message {
        public final UUID messageId, conversationId, senderUserId;
        public final UUID replyToMessageId, clientMessageId;
        public final String serverSequence, messageType, body;
        public final Instant createdAt;

        private Message(JsonObject json, UUID conversation) {
            messageId = uuid(json, "messageId");
            conversationId = uuid(json, "conversationId");
            senderUserId = uuid(json, "senderUserId");
            replyToMessageId = optionalId(json, "replyToMessageId");
            clientMessageId = optionalId(json, "clientMessageId");
            serverSequence = sequence(json);
            messageType = string(json, "messageType");
            body = string(json, "body");
            String time = string(json, "createdAt");
            if (!"TEXT".equals(messageType) || !conversation.equals(conversationId) || !time.endsWith("Z")) {
                throw new IllegalArgumentException("Unexpected GROUP message");
            }
            createdAt = Instant.parse(time);
        }
    }

    public static final class Ack {
        public final UUID messageId, clientMessageId;
        public final String serverSequence;

        Ack(JsonObject payload) {
            messageId = uuid(payload, "messageId");
            clientMessageId = uuid(payload, "clientMessageId");
            serverSequence = sequence(payload);
            var persisted = payload.getAsJsonPrimitive("persisted");
            if (!persisted.isBoolean() || !persisted.getAsBoolean()) {
                throw new IllegalArgumentException("GROUP acknowledgement must be persisted");
            }
        }
    }

    public static final class History {
        public final List<Message> items;
        public final String nextCursor;

        private History(List<Message> items, String nextCursor) {
            this.items = java.util.Collections.unmodifiableList(items);
            this.nextCursor = nextCursor;
        }

        public static History parse(UUID conversation, String body) throws IOException {
            try {
                var json = JsonParser.parseString(body).getAsJsonObject();
                var entries = json.getAsJsonArray("items");
                if (entries.size() > 100) throw new IllegalArgumentException("GROUP page too large");
                var items = new ArrayList<Message>();
                for (var entry : entries) items.add(new Message(entry.getAsJsonObject(), conversation));
                return new History(items, json.get("nextCursor").isJsonNull()
                        ? null : string(json, "nextCursor"));
            } catch (RuntimeException invalid) {
                throw new IOException("Invalid GROUP history");
            }
        }
    }

    public static Request historyRequest(HttpUrl origin, UUID conversation, String cursor, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid GROUP history limit");
        var target = messages(origin, conversation).addQueryParameter("limit", Integer.toString(limit));
        if (cursor != null) target.addQueryParameter("cursor", cursor);
        return new Request.Builder().url(target.build()).get().build();
    }

    /** Run on the authenticated connection's serial executor. Supply its accepted READY generation. */
    public static final class Delivery {
        private final UUID conversation;
        private final BooleanSupplier currentScope;
        private final Set<UUID> seen = new HashSet<>();
        private UUID generation;
        private UUID subscription;

        public Delivery(UUID conversation, BooleanSupplier currentScope) {
            this.conversation = java.util.Objects.requireNonNull(conversation);
            this.currentScope = java.util.Objects.requireNonNull(currentScope);
        }

        public void bindGeneration(UUID generation) {
            this.generation = java.util.Objects.requireNonNull(generation);
            subscription = null;
        }

        /** Binds the verified subscription response to the accepted READY generation. */
        public boolean bindSubscription(UUID callbackGeneration, UUID subscriptionId) {
            if (!active(callbackGeneration)) return false;
            subscription = java.util.Objects.requireNonNull(subscriptionId);
            return true;
        }

        /** An unsubscribe response may retire only the currently bound subscription. */
        public boolean subscriptionClosed(UUID callbackGeneration, String body) throws IOException {
            if (!active(callbackGeneration) || subscription == null) return false;
            try {
                var frame = JsonParser.parseString(body).getAsJsonObject();
                if (!"subscription.closed".equals(string(frame, "type"))
                        || !generation.equals(uuid(frame, "connectionGeneration"))
                        || !subscription.equals(uuid(frame, "subscriptionId"))
                        || !active(callbackGeneration)) return false;
                subscription = null;
                return true;
            } catch (RuntimeException invalid) {
                throw new IOException("Invalid subscription close", invalid);
            }
        }

        public Ack ack(UUID callbackGeneration, String body, UUID pendingClientMessageId) throws IOException {
            if (!active(callbackGeneration) || pendingClientMessageId == null) return null;
            try {
                var frame = frame(body, "group.message.ack");
                if (frame == null) return null;
                var result = new Ack(frame.getAsJsonObject("payload"));
                return pendingClientMessageId.equals(result.clientMessageId) && active(callbackGeneration)
                        ? result : null;
            } catch (RuntimeException invalid) {
                throw new IOException("Invalid GROUP acknowledgement");
            }
        }

        public Message live(UUID callbackGeneration, String body) throws IOException {
            if (!active(callbackGeneration) || subscription == null) return null;
            try {
                var frame = frame(body, "group.message.live");
                if (frame == null || !generation.equals(uuid(frame, "connectionGeneration"))
                        || !subscription.equals(uuid(frame, "subscriptionId"))) return null;
                var message = new Message(frame.getAsJsonObject("payload"), conversation);
                return admit(callbackGeneration, message) ? message : null;
            } catch (RuntimeException invalid) {
                throw new IOException("Invalid GROUP LIVE");
            }
        }

        /** Applies the same message UUID fence to an authoritative history item and LIVE. */
        public boolean admit(UUID callbackGeneration, Message message) throws IOException {
            if (!active(callbackGeneration) || !conversation.equals(message.conversationId)
                    || seen.contains(message.messageId)) return false;
            if (seen.size() == MAX_TRACKED_MESSAGES) throw new IOException("GROUP delivery window full");
            return seen.add(message.messageId);
        }

        public void clear() {
            generation = null;
            subscription = null;
            seen.clear();
        }

        private boolean active(UUID candidate) {
            return candidate != null && candidate.equals(generation) && currentScope.getAsBoolean();
        }

        private JsonObject frame(String body, String expectedType) {
            var frame = JsonParser.parseString(body).getAsJsonObject();
            if (!expectedType.equals(string(frame, "type"))) return null;
            var version = frame.getAsJsonPrimitive("schemaVersion");
            if (!version.isNumber() || !"1".equals(version.getAsString())) {
                throw new IllegalArgumentException("Unexpected GROUP wire version");
            }
            return conversation.equals(uuid(frame, "conversationId")) ? frame : null;
        }
    }

    private static HttpUrl.Builder messages(HttpUrl origin, UUID conversation) {
        return groupPath(origin, conversation).addPathSegment("messages");
    }

    static HttpUrl.Builder groupPath(HttpUrl origin, UUID conversation) {
        if (!origin.isHttps() || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.fragment() != null || origin.query() != null) {
            throw new IllegalArgumentException("Trusted HTTPS origin required");
        }
        return origin.newBuilder().encodedPath("/api/v1/groups")
                .addPathSegment(conversation.toString());
    }

    static String string(JsonObject json, String key) {
        var value = json.getAsJsonPrimitive(key);
        if (!value.isString()) throw new IllegalArgumentException("Expected string");
        return value.getAsString();
    }

    // Optional reference only. Ignore embedded previews and unrecognized aliases.
    static UUID optionalId(JsonObject json, String key) {
        var value = json.get(key);
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isString()) return null;
        try { return uuid(json, key); }
        catch (IllegalArgumentException malformed) { return null; }
    }

    static UUID uuid(JsonObject json, String key) {
        String value = string(json, key);
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Noncanonical UUID");
        return id;
    }

    private static String sequence(JsonObject json) {
        String value = string(json, "serverSequence");
        if (value.length() > 19 || !value.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("Invalid GROUP sequence");
        }
        Long.parseLong(value);
        return value;
    }
}
