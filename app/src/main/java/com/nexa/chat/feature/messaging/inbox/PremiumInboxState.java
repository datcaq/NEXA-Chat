package com.nexa.chat.feature.messaging.inbox;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Contract-neutral, immutable Premium V3 inbox projection reducer.
 * No REST/WSS parser, token, UI state or inferred unread/receipt information lives here.
 * The server must authorize every supplied projection before it reaches this reducer.
 */
public final class PremiumInboxState {
    public enum Type { DIRECT, GROUP }
    public enum Filter { ALL, UNREAD, GROUP }
    public enum Update { APPLIED, DUPLICATE, STALE, INVALIDATED }

    // Android project compatibility: ordinary immutable classes, not Java records.
    public static final class Scope {
        private final UUID account, epoch, sessionId;
        public Scope(UUID account, UUID epoch, UUID sessionId) {
            this.account = Objects.requireNonNull(account);
            this.epoch = Objects.requireNonNull(epoch);
            this.sessionId = Objects.requireNonNull(sessionId);
        }
        public UUID account() { return account; }
        public UUID epoch() { return epoch; }
        public UUID sessionId() { return sessionId; }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Scope)) return false;
            Scope that = (Scope) other;
            return account.equals(that.account) && epoch.equals(that.epoch)
                    && sessionId.equals(that.sessionId);
        }
        @Override public int hashCode() { return Objects.hash(account, epoch, sessionId); }
    }
    public static final class Preview {
        private final UUID messageId;
        private final String sequence, senderDisplayName, kind, excerpt;
        private final boolean own;
        public Preview(UUID messageId, String sequence, boolean own,
                       String senderDisplayName, String kind, String excerpt) {
            this.messageId = Objects.requireNonNull(messageId);
            requireRevision(sequence);
            this.sequence = sequence;
            this.own = own;
            this.senderDisplayName = senderDisplayName;
            this.kind = Objects.requireNonNull(kind);
            this.excerpt = excerpt;
        }
        public UUID messageId() { return messageId; }
        public String sequence() { return sequence; }
        public boolean own() { return own; }
        public String senderDisplayName() { return senderDisplayName; }
        public String kind() { return kind; }
        public String excerpt() { return excerpt; }
    }
    public static final class Summary {
        private final UUID conversationId, directAuthorityId, membershipPeriod;
        private final Type type;
        private final String title, avatarRef, revision, visibilityRevision, readThrough;
        private final Instant visibleUpdatedAt;
        private final Preview lastVisibleMessage;
        private final Integer unreadCount;
        public Summary(UUID conversationId, Type type, String title, String avatarRef,
                       Instant visibleUpdatedAt, String revision, String visibilityRevision,
                       UUID directAuthorityId, UUID membershipPeriod, Preview lastVisibleMessage,
                       Integer unreadCount, String readThrough) {
            this.conversationId = Objects.requireNonNull(conversationId);
            this.type = Objects.requireNonNull(type);
            this.title = title; // nullable until disclosure is permitted
            this.avatarRef = avatarRef;
            this.visibleUpdatedAt = Objects.requireNonNull(visibleUpdatedAt);
            requireRevision(revision);
            requireRevision(visibilityRevision);
            this.revision = revision;
            this.visibilityRevision = visibilityRevision;
            if (type == Type.GROUP && (membershipPeriod == null || directAuthorityId != null))
                throw new IllegalArgumentException("GROUP requires membership period only");
            if (type == Type.DIRECT && (directAuthorityId == null || membershipPeriod != null))
                throw new IllegalArgumentException("DIRECT requires direct authority only");
            this.directAuthorityId = directAuthorityId;
            this.membershipPeriod = membershipPeriod;
            this.lastVisibleMessage = lastVisibleMessage;
            if (unreadCount != null && unreadCount < 0)
                throw new IllegalArgumentException("Negative unread");
            this.unreadCount = unreadCount;
            if (readThrough != null) requireRevision(readThrough);
            this.readThrough = readThrough;
        }
        public UUID conversationId() { return conversationId; }
        public Type type() { return type; }
        public String title() { return title; }
        public String avatarRef() { return avatarRef; }
        public Instant visibleUpdatedAt() { return visibleUpdatedAt; }
        public String revision() { return revision; }
        public String visibilityRevision() { return visibilityRevision; }
        public UUID directAuthorityId() { return directAuthorityId; }
        public UUID membershipPeriod() { return membershipPeriod; }
        public Preview lastVisibleMessage() { return lastVisibleMessage; }
        public Integer unreadCount() { return unreadCount; }
        public String readThrough() { return readThrough; }
    }
    private static BigInteger requireRevision(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]*")) {
            throw new IllegalArgumentException("Invalid unsigned decimal revision");
        }
        return new BigInteger(value);
    }

    private final Scope scope;
    private final Map<UUID, Summary> items = new HashMap<>();
    private final Set<UUID> eventIds = new HashSet<>();
    private String snapshotRevision;
    private boolean valid;

    public PremiumInboxState(Scope scope) { this.scope = Objects.requireNonNull(scope); }
    /** Identity includes the current grant/period and visibility revision. */
    public synchronized boolean owns(Scope supplied, Summary row) {
        return valid && scope.equals(supplied) && items.get(row.conversationId()) == row;
    }
    public synchronized boolean valid() { return valid; }
    public synchronized String snapshotRevision() { return snapshotRevision; }

    /** A new authoritative snapshot starts a fresh event-deduplication window. */
    public synchronized boolean snapshot(Scope supplied, String revision, List<Summary> rows) {
        if (!scope.equals(supplied) || rows == null) return false;
        requireRevision(revision);
        Map<UUID, Summary> replacement = new HashMap<>();
        for (Summary row : rows) {
            Objects.requireNonNull(row);
            if (replacement.putIfAbsent(row.conversationId(), row) != null) {
                throw new IllegalArgumentException("Duplicate conversation in snapshot");
            }
        }
        items.clear();
        items.putAll(replacement);
        snapshotRevision = revision;
        eventIds.clear();
        valid = true;
        return true;
    }

    /**
     * Accept only an authorized, complete per-conversation delta. Gap detection and refetch
     * are the transport owner's responsibility; a known snapshotRevision gap invalidates here.
     */
    public synchronized Update delta(Scope supplied, UUID eventId,
                                     String baseSnapshotRevision, String newSnapshotRevision,
                                     Summary row) {
        if (!scope.equals(supplied) || !valid) return Update.INVALIDATED;
        Objects.requireNonNull(eventId);
        Objects.requireNonNull(row);
        requireRevision(baseSnapshotRevision);
        requireRevision(newSnapshotRevision);
        if (eventIds.contains(eventId)) return Update.DUPLICATE;
        if (!snapshotRevision.equals(baseSnapshotRevision)
                || requireRevision(newSnapshotRevision).compareTo(requireRevision(snapshotRevision)) <= 0) {
            invalidate();
            return Update.INVALIDATED;
        }
        Summary previous = items.get(row.conversationId());
        if (previous != null) {
            if (previous.type() != row.type()
                    || !Objects.equals(previous.directAuthorityId(), row.directAuthorityId())
                    || !Objects.equals(previous.membershipPeriod(), row.membershipPeriod())
                    || !previous.visibilityRevision().equals(row.visibilityRevision())) {
                invalidate();
                return Update.INVALIDATED;
            }
            if (requireRevision(row.revision()).compareTo(requireRevision(previous.revision())) <= 0) {
                return Update.STALE;
            }
        }
        items.put(row.conversationId(), row);
        snapshotRevision = newSnapshotRevision;
        eventIds.add(eventId);
        return Update.APPLIED;
    }

    /** Reconnect, logout, authority loss, unknown event or revision gap: remove all privileged rows. */
    public synchronized void invalidate() {
        items.clear();
        eventIds.clear();
        snapshotRevision = null;
        valid = false;
    }

    public synchronized List<Summary> rows(Filter filter) {
        Objects.requireNonNull(filter);
        if (!valid) return Collections.emptyList();
        List<Summary> result = new ArrayList<>();
        for (Summary row : items.values()) {
            if (filter == Filter.GROUP && row.type() != Type.GROUP) continue;
            // Unknown count is not zero and must not be asserted as unread.
            if (filter == Filter.UNREAD && (row.unreadCount() == null || row.unreadCount() <= 0)) continue;
            result.add(row);
        }
        result.sort(Comparator.comparing(Summary::visibleUpdatedAt).reversed()
                .thenComparing(row -> row.conversationId().toString()));
        return Collections.unmodifiableList(result);
    }
}
