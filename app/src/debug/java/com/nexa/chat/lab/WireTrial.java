package com.nexa.chat.lab;

import com.google.gson.*;
import java.util.*;
import java.util.function.Predicate;
import okhttp3.HttpUrl;
import static com.nexa.chat.lab.LabTransport.*;

/** Disposable reconciliation only. No dialer, persistent cursor or UI timeline. */
final class WireTrial implements AutoCloseable {
    static final String PROTOCOL = "nexa.premium.v1";
    private final LabTransport lab;
    private final Runnable invalidate;
    private UUID generation, subscription;
    private Predicate<String> send;
    private long after, liveSequence;
    // Scope-local identities only. Never cache quote text, coordinates or media.
    private final Map<UUID,Long> seen = new HashMap<>();
    private final Map<Long,UUID> sequences = new HashMap<>();

    static long sequence(JsonObject data, String name) {
        require(string(data, name).length() <= 19);
        var n = decimal(data, name);
        require(n.signum() > 0 && n.bitLength() <= 63);
        return n.longValue();
    }

    static boolean utc(JsonObject data) {
        String time = string(data, "createdAt");
        return (time.endsWith("Z") || time.endsWith("+00:00")) && timestamp(data, "createdAt") != null;
    }

    private boolean fresh(UUID message, long seq) {
        Long known = seen.get(message);
        UUID existing = sequences.get(seq);
        require((known == null || known == seq) && (existing == null || existing.equals(message)));
        return known == null;
    }

    synchronized void history(UUID message, long seq) {
        if (closed || !lab.current() || send == null) return;
        require(seq > 0 && message != null);
        if (fresh(message, seq)) {
            seen.put(message, seq);
            sequences.put(seq, message);
        }
    }

    private void live(JsonObject payload) {
        fields(payload, "messageId", "serverSequence", "createdAt", "kind", "replyToMessageId");
        UUID message = id(payload, "messageId");
        long seq = sequence(payload, "serverSequence");
        String kind = string(payload, "kind");
        require(utc(payload) && Arrays.asList("TEXT","MEDIA","VOICE","LOCATION").contains(kind));
        if (!payload.get("replyToMessageId").isJsonNull())
            require("TEXT".equals(kind) && !message.equals(id(payload, "replyToMessageId")));
        if (!fresh(message, seq)) return;
        require(seq > liveSequence);
        liveSequence = seq;
        history(message, seq);
        // The push is an invalidation. Protected detail is read on demand, never from this frame.
        if (!closed && lab.current()) invalidate.run();
    }
    private boolean waiting, closed;

    static boolean allowed(HttpUrl origin) {
        return environment(origin) == Environment.ISOLATED
                && (origin.port() == 33444 || origin.port() == 33445);
    }

    WireTrial(LabTransport lab, Runnable invalidate) {
        this.lab = lab;
        this.invalidate = invalidate;
        lab.onClose(this::close);
    }

    synchronized void bind(UUID generation, UUID subscription, Predicate<String> send) {
        require(!closed && lab.current() && generation != null && subscription != null);
        this.generation = generation;
        this.subscription = subscription;
        this.send = send;
        // Subscription follows a fresh authoritative HISTORY. Never carry a cursor across reconnects.
        seen.clear();
        sequences.clear();
        liveSequence = 0;
        after = 0;
        waiting = false;
        sync();
    }

    synchronized void sync() {
        if (closed || waiting || send == null || !lab.current()) return;
        JsonObject request = new JsonObject();
        request.addProperty("type", "timeline.sync");
        request.addProperty("conversationId", lab.scope.conversation.toString());
        request.addProperty("lineage", lab.scope.lineage.toString());
        request.addProperty("visibilityRevision", Long.toString(lab.scope.visibility));
        request.addProperty("afterSequence", Long.toString(after));
        waiting = true;
        if (!send.test(request.toString())) {
            waiting = false;
            throw new IllegalArgumentException("Trial subscription unavailable");
        }
    }

    // Read invalidations continue through the existing scoped parser. Never forward delivery evidence.
    synchronized boolean consume(String text) {
        if (closed || !lab.current() || send == null) return true;
        require(text.length() <= 65536);
        JsonObject frame = JsonParser.parseString(text).getAsJsonObject();
        if (!frame.has("type")) {
            String kind = string(frame, "kind");
            return !"READ_ADVANCED".equals(kind) && !"SUMMARY_CHANGED".equals(kind);
        }
        String type = string(frame, "type");
        boolean push = "timeline.live".equals(type);
        if (!push && (!waiting || !"timeline.page".equals(type))) return true;
        fields(frame, "type", "connectionGeneration", "subscriptionId", "conversationId",
                "lineage", "visibilityRevision", push ? "payload" : "items");
        if (!generation.equals(id(frame, "connectionGeneration"))
                || !subscription.equals(id(frame, "subscriptionId"))
                || !lab.scope.conversation.equals(id(frame, "conversationId"))
                || !lab.scope.lineage.equals(id(frame, "lineage"))
                || !Long.toString(lab.scope.visibility).equals(string(frame, "visibilityRevision"))) return true;
        if (push) {
            require(frame.get("payload").isJsonObject());
            live(frame.getAsJsonObject("payload"));
            return true;
        }
        require(frame.get("items").isJsonArray());
        JsonArray items = frame.getAsJsonArray("items");
        require(items.size() <= 16);
        Map<UUID,Long> ids = new LinkedHashMap<>();
        boolean changed = false;
        long last = after;
        for (JsonElement item : items) {
            require(item.isJsonObject());
            JsonObject row = item.getAsJsonObject();
            fields(row, "id", "sequence", "created_at", "kind", "own", "quote", "lane");
            UUID messageId = id(row, "id");
            String sequence = string(row, "sequence");
            require(sequence.length() <= 19);
            var number = decimal(row, "sequence");
            require(number.bitLength() <= 63);
            long serverSequence = number.longValue();
            require(serverSequence > last && ids.put(messageId, serverSequence) == null
                    && "canonical".equals(string(row, "lane"))
                    && timestamp(row, "created_at") != null && !string(row, "kind").isEmpty()
                    && row.get("own").isJsonPrimitive() && row.getAsJsonPrimitive("own").isBoolean());
            if (!row.get("quote").isJsonNull()) require(!messageId.equals(id(row, "quote")));
            changed |= fresh(messageId, serverSequence);
            last = serverSequence;
        }
        if (!lab.current() || closed) return true;
        waiting = false;
        after = last;
        ids.forEach(this::history);
        if (changed && !closed && lab.current()) invalidate.run();
        return true;
    }

    @Override public synchronized void close() {
        closed = true;
        generation = subscription = null;
        send = null;
        waiting = false;
        seen.clear();
        sequences.clear();
        liveSequence = 0;
        after = 0;
    }
}
