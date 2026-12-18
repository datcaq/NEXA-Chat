package com.nexa.chat.lab;

import static com.nexa.chat.lab.LabTransport.*;
import com.google.gson.*;
import java.io.IOException;
import java.math.BigInteger;
import java.util.*;
import okhttp3.*;

/** Alternative lab owner of /realtime, never a second subscription beside the legacy client. */
public final class LabSocket extends WebSocketListener implements AutoCloseable {
    static final String PROTOCOL = "nexa.premium.lab.v1";
    private final LabTransport lab;
    private final Runnable refetch;
    private final Set<UUID> seen = new HashSet<>();
    private BigInteger read = BigInteger.ZERO, delivery = BigInteger.ZERO;
    private BigInteger advanced, summary;
    private WebSocket socket;
    private UUID boundGeneration, subscription;
    private boolean negotiated, subscribed, closed;
    private int batch;
    private java.util.function.Predicate<String> borrowed;

    synchronized void bindSubscribed(java.util.function.Predicate<String> send) {
        require(socket == null && !closed && lab.current());
        borrowed = send;
        negotiated = subscribed = true;
        batch = 0;
        sync();
    }

    synchronized void replay(String text) {
        if (!closed && borrowed != null && lab.current() && text.length() <= 65536)
            accept(JsonParser.parseString(text).getAsJsonObject());
    }

    LabSocket(LabTransport lab, Runnable refetch) {
        this.lab = lab;
        this.refetch = Objects.requireNonNull(refetch);
    }

    /** Explicit reconnect keeps only this admission's offsets. */
    public synchronized void connect() {
        require(!closed && borrowed == null && lab.current());
        if (socket != null) socket.cancel();
        negotiated = subscribed = false;
        batch = 0;
        socket = lab.client.newWebSocket(new Request.Builder().url(lab.origin + "realtime")
                .header("Sec-WebSocket-Protocol", PROTOCOL).build(), this);
    }

    @Override public synchronized void onOpen(WebSocket ws, Response response) {
        if (ws != socket || !lab.current()
                || !response.headers("Sec-WebSocket-Protocol").equals(Collections.singletonList(PROTOCOL))
                || !PROTOCOL.equals(ws.request().header("Sec-WebSocket-Protocol"))) {
            onFailure(ws, null, response);
            ws.cancel();
            return;
        }
        negotiated = true;
    }

    @Override public void onMessage(WebSocket ws, String text) {
        try {
            UUID generation;
            synchronized (this) {
                if (socket != ws) return;
                require(negotiated && lab.current() && text.length() <= 65536);
                JsonObject frame = JsonParser.parseString(text).getAsJsonObject();
                if (subscribed) {
                    accept(frame);
                    return;
                }
                require("connection.ready".equals(string(frame, "type"))
                        && lab.scope.session.account().equals(id(frame, "authenticatedUserId")));
                generation = id(frame, "connectionGeneration");
            }
            JsonObject body = new JsonObject();
            body.addProperty("conversationId", lab.scope.conversation.toString());
            JsonObject result = lab.result(new Request.Builder().url(lab.origin + "realtime/subscriptions")
                    .header("X-Realtime-Connection", generation.toString()).post(json(body)), 201)
                    .getAsJsonObject();
            synchronized (this) {
                if (socket != ws) return;
                require(generation.equals(id(result, "connectionGeneration")));
                subscription = id(result, "subscriptionId");
                boundGeneration = generation;
                subscribed = true;
                sync();
            }
        } catch (IOException | RuntimeException rejected) {
            onFailure(ws, rejected, null);
            ws.cancel();
        }
    }

    public synchronized void sync() {
        require(subscribed && negotiated && lab.current());
        JsonObject body = new JsonObject();
        body.addProperty("type", "premium.sync");
        body.addProperty("conversationId", lab.scope.conversation.toString());
        body.addProperty("lineage", lab.scope.lineage.toString());
        body.addProperty("visibilityRevision", Long.toString(lab.scope.visibility));
        body.addProperty("afterRead", read.toString());
        body.addProperty("afterDelivery", delivery.toString());
        require(borrowed == null ? socket.send(body.toString()) : borrowed.test(body.toString()));
    }

    // Events invalidate projections only. Never synthesize sender receipts here.
    private void accept(JsonObject frame) {
        if (frame.has("type")) {
            if (!boundGeneration.equals(id(frame, "connectionGeneration"))
                    || !subscription.equals(id(frame, "subscriptionId"))
                    || !lab.scope.conversation.equals(id(frame, "conversationId"))) return;
            String type = string(frame, "type");
            if ("subscription.retired".equals(type)) {
                if ("GROUP".equals(lab.scope.type.name())) {
                    if (!lab.scope.lineage.equals(id(frame, "membershipPeriodId"))
                            || !Long.toString(lab.scope.visibility).equals(string(frame, "visibilityRevision"))) return;
                }
                lab.close();
                return;
            }
            // Legacy LIVE is not receipt evidence. Only invalidate the existing projection.
            if (("GROUP".equals(lab.scope.type.name()) ? "group.message.live" : "message.live").equals(type))
                refetch.run();
            return;
        }
        fields(frame, "kind", "eventId", "conversationId", "conversationType", "lineage",
                "visibilityRevision", "revision", "payload");
        UUID event = id(frame, "eventId");
        require(lab.scope.type.name().equals(string(frame, "conversationType"))
                && lab.scope.conversation.equals(id(frame, "conversationId"))
                && lab.scope.lineage.equals(id(frame, "lineage"))
                && Long.toString(lab.scope.visibility).equals(string(frame, "visibilityRevision")));
        BigInteger revision = decimal(frame, "revision");
        JsonObject data = frame.getAsJsonObject("payload");
        if (seen.contains(event)) return;
        switch (string(frame, "kind")) {
            case "DELIVERY_CONFIRMED":
                fields(data, "messageId", "deliveredAt");
                id(data, "messageId");
                require("DIRECT".equals(lab.scope.type.name()) && timestamp(data, "deliveredAt") != null);
                if (revision.compareTo(delivery) <= 0) return;
                delivery = revision;
                if (++batch == 8) {
                    batch = 0;
                    sync();
                }
                break;
            case "READ_ADVANCED":
                fields(data, "throughMessageId", "serverSequence");
                id(data, "throughMessageId");
                decimal(data, "serverSequence");
                if (revision.compareTo(read) <= 0) return;
                advanced = advanced == null ? revision : advanced.max(revision);
                break;
            case "SUMMARY_CHANGED":
                fields(data);
                if (revision.compareTo(read) <= 0) return;
                require(lab.current());
                refetch.run();
                summary = summary == null ? revision : summary.max(revision);
                break;
            default: throw new IllegalArgumentException();
        }
        seen.add(event);
        if (advanced != null && advanced.equals(summary)) read = advanced;
    }

    @Override public synchronized void onFailure(WebSocket ws, Throwable error, Response response) {
        if (socket == ws) {
            socket = null;
            negotiated = subscribed = false;
        }
    }

    @Override public void onClosing(WebSocket ws, int code, String reason) {
        onFailure(ws, null, null);
        ws.close(1000, null);
    }

    @Override public synchronized void close() {
        closed = true;
        borrowed = null;
        if (socket != null) socket.cancel();
        socket = null;
        negotiated = subscribed = false;
        advanced = summary = null;
        read = delivery = BigInteger.ZERO;
        boundGeneration = subscription = null;
        seen.clear();
    }
}
