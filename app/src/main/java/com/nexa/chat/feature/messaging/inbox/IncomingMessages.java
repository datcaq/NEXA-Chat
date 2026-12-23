package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.math.BigInteger;
import java.util.*;
import java.util.function.Supplier;

/** Main-thread session owner. A transport hint never authorizes display or a read receipt. */
public final class IncomingMessages implements AutoCloseable {
    public interface Presenter {
        boolean suppressed(Scope owner, Summary row);
        void show(Scope owner, Summary row);
        void clear(Scope owner);
    }

    private final Scope owner;
    private final Supplier<Scope> current;
    private final Presenter presenter;
    private final Map<UUID, BigInteger> latest = new HashMap<>();
    private boolean closed;

    public IncomingMessages(Scope owner, Supplier<Scope> current, Presenter presenter) {
        this.owner = Objects.requireNonNull(owner);
        this.current = Objects.requireNonNull(current);
        this.presenter = Objects.requireNonNull(presenter);
    }

    private static UUID id(JsonObject frame, String key) {
        var field = frame.getAsJsonPrimitive(key);
        if (!field.isString()) throw new IllegalArgumentException();
        UUID value = UUID.fromString(field.getAsString());
        if (!value.toString().equals(field.getAsString())) throw new IllegalArgumentException();
        return value;
    }

    // TV3 account invalidation v1. Existing LIVE frames keep their room routing.
    public static UUID hint(JsonObject frame, UUID generation, UUID account) {
        try {
            if (generation == null || frame.size() != 6 || !frame.getAsJsonPrimitive("type").isString() || !"message.incoming".equals(frame.get("type").getAsString())
                    || !frame.getAsJsonPrimitive("schemaVersion").isNumber()
                    || !"1".equals(frame.get("schemaVersion").getAsString())
                    || !generation.equals(id(frame, "connectionGeneration"))
                    || !account.equals(id(frame, "recipientId"))
                    || account.equals(id(frame, "senderId"))) return null;
            return id(frame, "conversationId");
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** Only consume a fresh, scoped Inbox projection for a hinted conversation. */
    public void accept(Summary row) {
        if (closed) return;
        if (!owner.equals(current.get())) { close(); return; }
        Preview preview = row.lastVisibleMessage();
        if (preview == null) return;
        BigInteger sequence = new BigInteger(preview.sequence());
        UUID conversation = row.conversationId();
        if (sequence.compareTo(latest.getOrDefault(conversation, BigInteger.ZERO)) <= 0) return;
        latest.put(conversation, sequence);
        if (preview.own() || row.unreadCount() == null || row.unreadCount() <= 0
                || presenter.suppressed(owner, row)) return;
        if (!closed && owner.equals(current.get())) presenter.show(owner, row);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        latest.clear();
        presenter.clear(owner);
    }
}
