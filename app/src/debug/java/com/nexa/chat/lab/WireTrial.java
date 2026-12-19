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
    private long after;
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
        if (!waiting || !"timeline.page".equals(string(frame, "type"))) return true;
        fields(frame, "type", "connectionGeneration", "subscriptionId", "conversationId",
                "lineage", "visibilityRevision", "items");
        if (!generation.equals(id(frame, "connectionGeneration"))
                || !subscription.equals(id(frame, "subscriptionId"))
                || !lab.scope.conversation.equals(id(frame, "conversationId"))
                || !lab.scope.lineage.equals(id(frame, "lineage"))
                || !Long.toString(lab.scope.visibility).equals(string(frame, "visibilityRevision"))) return true;
        require(frame.get("items").isJsonArray());
        JsonArray items = frame.getAsJsonArray("items");
        require(items.size() <= 16);
        Set<UUID> ids = new HashSet<>();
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
            require(serverSequence > last && ids.add(messageId)
                    && "canonical".equals(string(row, "lane"))
                    && timestamp(row, "created_at") != null && !string(row, "kind").isEmpty()
                    && row.get("own").isJsonPrimitive() && row.getAsJsonPrimitive("own").isBoolean());
            if (!row.get("quote").isJsonNull()) require(!messageId.equals(id(row, "quote")));
            last = serverSequence;
        }
        if (!lab.current() || closed) return true;
        waiting = false;
        after = last;
        if (items.size() != 0) invalidate.run();
        return true;
    }

    @Override public synchronized void close() {
        closed = true;
        generation = subscription = null;
        send = null;
        waiting = false;
        after = 0;
    }
}
