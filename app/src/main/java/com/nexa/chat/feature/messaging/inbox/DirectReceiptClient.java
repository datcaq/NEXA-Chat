package com.nexa.chat.feature.messaging.inbox;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Summary;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Sender-side evidence for a single authorized DIRECT HISTORY. There is no public
 * receipt DTO yet. Only a future authenticated HISTORY adapter may call the merge methods.
 * Never feed persistence ACK, local cursor writes or socket payloads to this client.
 */
public final class DirectReceiptClient implements AutoCloseable {
    public enum State { UNKNOWN, DELIVERED, SEEN }

    /** Internal adapter inputs, not a new network schema. Only explicit recipient evidence is accepted. */
    public static final class Evidence {
        private final UUID message;
        private final Instant confirmed;
        private final Long cursor;

        private Evidence(UUID message, Instant confirmed, Long cursor) {
            this.message = message;
            this.confirmed = confirmed;
            this.cursor = cursor;
        }

        public static Evidence recipientAck(String messageId, String deliveredAt) {
            UUID message = UUID.fromString(messageId);
            if (!message.toString().equals(messageId) || !deliveredAt.endsWith("Z"))
                throw new IllegalArgumentException("Invalid delivery evidence");
            return new Evidence(message, Instant.parse(deliveredAt), null);
        }

        public static Evidence committedRead(String serverSequence) {
            long sequence = PremiumInboxWire.bigint(serverSequence);
            if (sequence == 0) throw new IllegalArgumentException("Invalid committed sequence");
            return new Evidence(null, null, sequence);
        }
    }

    private Runnable changed = () -> {};
    private final Scope expected;
    private final Supplier<Scope> current;
    private final UUID conversation, grant;
    private final String visibility;
    private final Map<UUID, Long> outgoing = new HashMap<>();
    private final Map<UUID, Instant> delivered = new HashMap<>();
    private Long seenThrough;
    private boolean closed;

    public DirectReceiptClient(Scope scope, Supplier<Scope> current, Summary row,
            PremiumInboxWire.Capabilities capabilities, Map<UUID, Long> authorizedOutgoing) {
        this.expected = scope;
        this.current = current;
        this.conversation = row.conversationId();
        this.grant = row.directAuthorityId();
        this.visibility = row.visibilityRevision();
        closed = !capabilities.receipt || row.type() != Type.DIRECT;
        if (active()) outgoing.putAll(authorizedOutgoing);
    }

    private boolean active() {
        if (!closed && !expected.equals(current.get())) close();
        return !closed;
    }

    public boolean belongsTo(com.nexa.chat.feature.messaging.advanced.ChatAdmission scope) {
        return active() && scope.type == Type.DIRECT && expected.equals(scope.session)
                && conversation.equals(scope.conversation) && grant.equals(scope.lineage)
                && visibility.equals(Long.toString(scope.visibility));
    }

    public void observe(Runnable observer) { changed = java.util.Objects.requireNonNull(observer); }

    public void merge(Scope source, Summary authority, Evidence evidence) {
        if (!expected.equals(source) || !matches(authority)) return;
        if (evidence.cursor != null) committedRecipientCursor(authority, evidence.cursor);
        else authenticatedRecipientAcknowledgment(authority, evidence.message, evidence.confirmed);
        changed.run();
    }

    private boolean matches(Summary authority) {
        if (!active() || !conversation.equals(authority.conversationId())) return false;
        if (!grant.equals(authority.directAuthorityId()) || !visibility.equals(authority.visibilityRevision()))
            close();
        return !closed;
    }

    void authenticatedRecipientAcknowledgment(Summary authority, UUID message, Instant timestamp) {
        if (matches(authority) && outgoing.containsKey(message) && timestamp != null)
            delivered.putIfAbsent(message, timestamp);
    }

    void committedRecipientCursor(Summary authority, long sequence) {
        if (matches(authority) && sequence > 0 && (seenThrough == null || sequence > seenThrough))
            seenThrough = sequence;
    }

    public Instant deliveredAt(UUID message) { return active() ? delivered.get(message) : null; }

    /** Null denotes unknown. Absence of evidence does not mean unseen. */
    public Boolean seen(UUID message) {
        if (!active() || seenThrough == null) return null;
        Long sequence = outgoing.get(message);
        return sequence != null && sequence > 0 && sequence <= seenThrough ? Boolean.TRUE : null;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        outgoing.clear();
        delivered.clear();
        seenThrough = null;
        Runnable notify = changed;
        changed = () -> {};
        notify.run();
    }
}
