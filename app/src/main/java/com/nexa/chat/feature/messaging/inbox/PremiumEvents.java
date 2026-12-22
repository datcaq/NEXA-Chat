package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import okhttp3.Response;

/** W1 invalidations only. Neither transport offers this protocol until bilateral activation. */
public final class PremiumEvents {
    private static final String PROTOCOL = "nexa.premium.v1";
    private final Set<UUID> events = new HashSet<>();
    private final Map<String, Long> revisions = new HashMap<>();

    private final boolean deliveryApproved;

    public PremiumEvents() { this(false); }

    PremiumEvents(boolean deliveryApproved) { this.deliveryApproved = deliveryApproved; }

    public static boolean negotiated(Response handshake) {
        return handshake.code() == 101 && handshake.request().url().isHttps()
                && "/realtime".equals(handshake.request().url().encodedPath())
                && handshake.request().headers("Sec-WebSocket-Protocol").equals(java.util.Collections.singletonList(PROTOCOL))
                && handshake.headers("Sec-WebSocket-Protocol").equals(java.util.Collections.singletonList(PROTOCOL));
    }

    private static String string(JsonObject object, String key) {
        var field = object.getAsJsonPrimitive(key);
        if (!field.isString()) throw new IllegalArgumentException();
        return field.getAsString();
    }

    private static UUID id(JsonObject object, String key) {
        String raw = string(object, key);
        UUID value = UUID.fromString(raw);
        if (!value.toString().equals(raw)) throw new IllegalArgumentException();
        return value;
    }

    boolean invalidates(String json, boolean negotiated, PremiumInboxWire.Capabilities caps,
            UUID conversation, boolean group, UUID lineage, String visibility) {
        if (!negotiated) return false;
        try {
            var frame = JsonParser.parseString(json).getAsJsonObject();
            if (frame.size() != 8 || !conversation.equals(id(frame, "conversationId"))
                    || !(group ? "GROUP" : "DIRECT").equals(string(frame, "conversationType"))
                    || !lineage.equals(id(frame, "lineage"))) return false;
            UUID event = id(frame, "eventId");
            String kind = string(frame, "kind");
            long revision = PremiumInboxWire.bigint(string(frame, "revision"));
            var payload = frame.getAsJsonObject("payload");
            switch (kind) {
                case "SUMMARY_CHANGED":
                    if (!caps.inbox || payload.size() != 0) return false;
                    break;
                case "READ_ADVANCED":
                    if (!caps.cursor || payload.size() != 2
                            || PremiumInboxWire.bigint(string(payload, "serverSequence")) == 0) return false;
                    id(payload, "throughMessageId");
                    break;
                case "DELIVERY_CONFIRMED":
                    if (!deliveryApproved || group || !caps.receipt || payload.size() != 2) return false;
                    id(payload, "messageId");
                    String at = string(payload, "deliveredAt");
                    if (!at.endsWith("Z")) return false;
                    Instant.parse(at);
                    break; // Invalidate only. Socket frames cannot establish delivery.
                default: return false;
            }
            String actual = string(frame, "visibilityRevision");
            PremiumInboxWire.bigint(actual);
            if (!visibility.equals(actual)) return true;
            if (!events.add(event)) return false;
            // Distinct reaction changes can share the actor revision. Only invalidate, never apply a delta.
            if ("SUMMARY_CHANGED".equals(kind) && caps.premiumWss && (group || caps.reaction)) return true;
            if (revision <= revisions.getOrDefault(kind, -1L)) return false;
            revisions.put(kind, revision);
            return true;
        } catch (RuntimeException malformed) { return false; }
    }
}
